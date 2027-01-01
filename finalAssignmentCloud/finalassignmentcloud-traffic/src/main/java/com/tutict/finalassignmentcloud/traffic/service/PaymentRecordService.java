package com.tutict.finalassignmentcloud.traffic.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tutict.finalassignmentcloud.common.transaction.AfterCommit;
import com.tutict.finalassignmentcloud.reliability.HistoryReserve;
import com.tutict.finalassignmentcloud.traffic.config.statemachine.states.PaymentState;
import com.tutict.finalassignmentcloud.config.websocket.WsAction;
import com.tutict.finalassignmentcloud.entity.PaymentRecord;
import com.tutict.finalassignmentcloud.entity.SysRequestHistory;
import com.tutict.finalassignmentcloud.entity.elastic.PaymentRecordDocument;
import com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException;
import com.tutict.finalassignmentcloud.traffic.mapper.PaymentRecordMapper;
import com.tutict.finalassignmentcloud.traffic.reliability.PaymentOptimisticLockException;
import com.tutict.finalassignmentcloud.reliability.LedgerIdempotencyDecider;
import com.tutict.finalassignmentcloud.traffic.reliability.PaymentKafkaPublish;
import com.tutict.finalassignmentcloud.traffic.mapper.SysRequestHistoryMapper;
import com.tutict.finalassignmentcloud.traffic.realtime.BusinessEventPublisher;
import com.tutict.finalassignmentcloud.traffic.repository.PaymentRecordSearchRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

@Service
public class PaymentRecordService {

    private static final Logger log = Logger.getLogger(PaymentRecordService.class.getName());
    private static final String CACHE_NAME = "paymentRecordCache";

    private final PaymentRecordMapper paymentRecordMapper;
    private final SysRequestHistoryMapper sysRequestHistoryMapper;
    private final PaymentRecordSearchRepository paymentRecordSearchRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final BusinessEventPublisher businessEventPublisher;
    private final Counter kafkaPublishFailed;

    @Autowired private com.tutict.finalassignmentcloud.traffic.mapper.FineRecordMapper fineRecordMapper;
    @Autowired private com.tutict.finalassignmentcloud.traffic.mapper.DriverInformationMapper driverInformationMapper;
    @Autowired private com.tutict.finalassignmentcloud.traffic.client.UserClient userClient;
    @Autowired(required = false) private org.springframework.cache.CacheManager cacheManager;
    @Autowired private com.tutict.finalassignmentcloud.traffic.repository.FineRecordSearchRepository fineSearchRepository;

    @Autowired
    public PaymentRecordService(PaymentRecordMapper paymentRecordMapper,
                                SysRequestHistoryMapper sysRequestHistoryMapper,
                                PaymentRecordSearchRepository paymentRecordSearchRepository,
                                KafkaTemplate<String, String> kafkaTemplate,
                                ObjectMapper objectMapper,
                                BusinessEventPublisher businessEventPublisher,
                                ObjectProvider<MeterRegistry> meterRegistry) {
        this.paymentRecordMapper = paymentRecordMapper;
        this.sysRequestHistoryMapper = sysRequestHistoryMapper;
        this.paymentRecordSearchRepository = paymentRecordSearchRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.businessEventPublisher = businessEventPublisher;
        MeterRegistry registry = meterRegistry.getIfAvailable();
        this.kafkaPublishFailed = registry == null
                ? null
                : Counter.builder("kafka_publish_failed_total").register(registry);
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    @WsAction(service = "PaymentRecordService", action = "checkAndInsertIdempotency")
    public void checkAndInsertIdempotency(String idempotencyKey, PaymentRecord paymentRecord, String action) {
        Objects.requireNonNull(paymentRecord, "PaymentRecord must not be null");
        HistoryReserve.reserve(sysRequestHistoryMapper, idempotencyKey,
                "PAYMENT_" + action.toUpperCase(java.util.Locale.ROOT), fingerprint(paymentRecord, action));
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public PaymentRecord createPaymentRecord(PaymentRecord paymentRecord) {
        return createPaymentRecord(paymentRecord, null);
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public PaymentRecord createPaymentRecord(PaymentRecord paymentRecord, String idempotencyKey) {
        validatePaymentRecord(paymentRecord);
        lockFines(paymentRecord.getFineId());
        bindFineOwner(paymentRecord);
        paymentRecord.setPaymentId(null); paymentRecord.setVersion(0); paymentRecord.setDeletedAt(null);
        paymentRecord.setCreatedAt(LocalDateTime.now()); paymentRecord.setUpdatedAt(LocalDateTime.now());
        if (idempotencyKey != null && !idempotencyKey.isBlank())
            checkAndInsertIdempotency(idempotencyKey, paymentRecord, "create");
        if (paymentRecord.getPaymentTime() == null) paymentRecord.setPaymentTime(LocalDateTime.now());
        if (paymentRecord.getPaymentNumber() == null || paymentRecord.getPaymentNumber().isBlank())
            paymentRecord.setPaymentNumber("PAY" + java.util.UUID.randomUUID().toString().replace("-", ""));
        paymentRecordMapper.insert(paymentRecord);
        settleFine(paymentRecord.getFineId());
        // The marker must be SUCCESS before the event leaves the transaction: the local
        // consumer of payment_record_create skips keys that are already applied.
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            markHistorySuccess(idempotencyKey, paymentRecord.getPaymentId());
        }
        syncToIndexAfterCommit(paymentRecord);
        publishPaymentEvent(idempotencyKey, paymentRecord);
        publishPaymentStatusChanged(paymentRecord);
        return paymentRecord;
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public PaymentRecord updatePaymentRecord(PaymentRecord patch) { return updatePaymentRecord(patch, null); }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public PaymentRecord updatePaymentRecord(PaymentRecord patch, String key) {
        requirePositive(patch.getPaymentId(), "Payment ID");
        PaymentRecord snapshot = paymentRecordMapper.selectById(patch.getPaymentId());
        if (snapshot == null) throw new IllegalStateException("Payment not found");
        lockFines(snapshot.getFineId(), patch.getFineId());
        PaymentRecord current = findCurrentById(patch.getPaymentId());
        if (current == null || !Objects.equals(snapshot.getFineId(), current.getFineId()))
            throw new PaymentOptimisticLockException("Payment association changed concurrently");
        if (key != null && !key.isBlank()) checkAndInsertIdempotency(key, patch, "update");
        Integer expected = patch.getVersion();
        if (expected != null && !Objects.equals(expected, current.getVersion()))
            throw new PaymentOptimisticLockException("Payment version changed");
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<PaymentRecord>()
                .eq("payment_id", current.getPaymentId());
        if (patch.getFineId() != null) { current.setFineId(patch.getFineId()); update.set("fine_id", patch.getFineId()); }
        if (patch.getDriverId() != null) { current.setDriverId(patch.getDriverId()); update.set("driver_id", patch.getDriverId()); }
        if (patch.getPaymentNumber() != null) { current.setPaymentNumber(patch.getPaymentNumber()); update.set("payment_number", patch.getPaymentNumber()); }
        if (patch.getPaymentAmount() != null) { current.setPaymentAmount(patch.getPaymentAmount()); update.set("payment_amount", patch.getPaymentAmount()); }
        if (patch.getPaymentMethod() != null) { current.setPaymentMethod(patch.getPaymentMethod()); update.set("payment_method", patch.getPaymentMethod()); }
        if (patch.getPaymentTime() != null) { current.setPaymentTime(patch.getPaymentTime()); update.set("payment_time", patch.getPaymentTime()); }
        if (patch.getPaymentChannel() != null) { current.setPaymentChannel(patch.getPaymentChannel()); update.set("payment_channel", patch.getPaymentChannel()); }
        if (patch.getPayerName() != null) { current.setPayerName(patch.getPayerName()); update.set("payer_name", patch.getPayerName()); }
        if (patch.getPayerIdCard() != null) { current.setPayerIdCard(patch.getPayerIdCard()); update.set("payer_id_card", patch.getPayerIdCard()); }
        if (patch.getPayerContact() != null) { current.setPayerContact(patch.getPayerContact()); update.set("payer_contact", patch.getPayerContact()); }
        if (patch.getBankName() != null) { current.setBankName(patch.getBankName()); update.set("bank_name", patch.getBankName()); }
        if (patch.getBankAccount() != null) { current.setBankAccount(patch.getBankAccount()); update.set("bank_account", patch.getBankAccount()); }
        if (patch.getTransactionId() != null) { current.setTransactionId(patch.getTransactionId()); update.set("transaction_id", patch.getTransactionId()); }
        if (patch.getReceiptNumber() != null) { current.setReceiptNumber(patch.getReceiptNumber()); update.set("receipt_number", patch.getReceiptNumber()); }
        if (patch.getReceiptUrl() != null) { current.setReceiptUrl(patch.getReceiptUrl()); update.set("receipt_url", patch.getReceiptUrl()); }
        if (patch.getPaymentStatus() != null) { current.setPaymentStatus(patch.getPaymentStatus()); update.set("payment_status", patch.getPaymentStatus()); }
        if (patch.getRefundAmount() != null) { current.setRefundAmount(patch.getRefundAmount()); update.set("refund_amount", patch.getRefundAmount()); }
        if (patch.getRefundTime() != null) { current.setRefundTime(patch.getRefundTime()); update.set("refund_time", patch.getRefundTime()); }
        if (patch.getRemarks() != null) { current.setRemarks(patch.getRemarks()); update.set("remarks", patch.getRemarks()); }
        validatePaymentRecord(current);
        if (!Objects.equals(snapshot.getFineId(), current.getFineId()) && patch.getDriverId() == null) current.setDriverId(null);
        bindFineOwner(current);
        update.set("driver_id", current.getDriverId()).set("payment_status", current.getPaymentStatus())
                .set("payment_method", current.getPaymentMethod()).set("updated_at", LocalDateTime.now());
        Integer version = current.getVersion();
        if (version == null) update.isNull("version"); else update.eq("version", version);
        current.setVersion(version == null ? 1 : version + 1); update.set("version", current.getVersion());
        if (paymentRecordMapper.update(null, update) != 1) throw new PaymentOptimisticLockException("Payment changed concurrently");
        settleFine(snapshot.getFineId());
        if (!Objects.equals(snapshot.getFineId(), current.getFineId())) settleFine(current.getFineId());
        if (key != null && !key.isBlank()) markHistorySuccess(key, current.getPaymentId());
        syncToIndexAfterCommit(current); publishPaymentStatusChanged(current);
        return current;
    }

    public PaymentRecord findWorkflowCurrent(Long id) {
        PaymentRecord snapshot = paymentRecordMapper.selectById(id);
        if (snapshot == null) return null;
        lockFines(snapshot.getFineId());
        PaymentRecord current = findCurrentById(id);
        if (current == null || !Objects.equals(snapshot.getFineId(), current.getFineId()))
            throw new PaymentOptimisticLockException("Payment association changed concurrently");
        return current;
    }

    public PaymentRecord findCurrentById(Long id) {
        return paymentRecordMapper.selectOne(new QueryWrapper<PaymentRecord>().eq("payment_id", id).last("FOR UPDATE"));
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public PaymentRecord updatePaymentStatus(Long paymentId, PaymentState newState) {
        PaymentRecord patch = new PaymentRecord(); patch.setPaymentId(paymentId);
        patch.setPaymentStatus(switch (newState) {
            case PAID, PARTIAL -> "Success"; case UNPAID, OVERDUE -> "Pending";
            default -> throw new IllegalArgumentException("Settlement state cannot be written to a payment attempt");
        });
        return updatePaymentRecord(patch);
    }

    private void lockFines(Long... ids) {
        java.util.stream.Stream.of(ids).filter(Objects::nonNull).distinct().sorted().forEach(id -> {
            var fine = fineRecordMapper.selectOne(
                    new QueryWrapper<com.tutict.finalassignmentcloud.entity.FineRecord>().eq("fine_id", id).last("FOR UPDATE"));
            if (fine == null) throw new IllegalArgumentException("Fine not found: " + id);
        });
    }

    private void bindFineOwner(PaymentRecord payment) {
        var fine = fineRecordMapper.selectOne(new QueryWrapper<com.tutict.finalassignmentcloud.entity.FineRecord>().eq("fine_id", payment.getFineId()).last("FOR UPDATE"));
        if (fine == null || fine.getDriverId() == null) throw new IllegalArgumentException("Fine has no driver");
        if (payment.getDriverId() != null && !Objects.equals(payment.getDriverId(), fine.getDriverId()))
            throw new org.springframework.security.access.AccessDeniedException("Fine does not belong to driver");
        payment.setDriverId(fine.getDriverId());
    }

    private void settleFine(Long id) {
        var fine = fineRecordMapper.selectOne(new QueryWrapper<com.tutict.finalassignmentcloud.entity.FineRecord>().eq("fine_id", id).last("FOR UPDATE"));
        if (fine == null) throw new IllegalStateException("Fine no longer exists");
        java.math.BigDecimal paid = java.math.BigDecimal.ZERO;
        for (PaymentRecord payment : paymentRecordMapper.selectList(new QueryWrapper<PaymentRecord>().eq("fine_id", id).last("FOR UPDATE"))) {
            if ("Success".equals(payment.getPaymentStatus()) || "Refunded".equals(payment.getPaymentStatus())) {
                java.math.BigDecimal gross = payment.getPaymentAmount();
                java.math.BigDecimal refund = payment.getRefundAmount() == null ? java.math.BigDecimal.ZERO : payment.getRefundAmount();
                if ("Refunded".equals(payment.getPaymentStatus()) && refund.signum() == 0) refund = gross;
                paid = paid.add(gross.subtract(refund));
            }
        }
        java.math.BigDecimal total = fine.getTotalAmount();
        if (total == null) throw new IllegalStateException("Fine total amount is missing");
        if (paid.signum() < 0 || paid.compareTo(total) > 0) throw new IllegalArgumentException("Paid net exceeds fine total");
        fine.setPaidAmount(paid); fine.setUnpaidAmount(total.subtract(paid));
        fine.setPaymentStatus(paid.signum() == 0 ? "Unpaid" : paid.compareTo(total) == 0 ? "Paid" : "Partial");
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<com.tutict.finalassignmentcloud.entity.FineRecord>()
                .eq("fine_id", id).set("paid_amount", paid).set("unpaid_amount", fine.getUnpaidAmount())
                .set("payment_status", fine.getPaymentStatus()).set("updated_at", LocalDateTime.now());
        if (fineRecordMapper.update(null, update) != 1) throw new IllegalStateException("Fine no longer exists");
        AfterCommit.executeBestEffort(new TransactionSynchronization() {
            @Override public void afterCommit() {
                var cache = cacheManager == null ? null : cacheManager.getCache("fineRecordCache"); if (cache != null) cache.clear();
                fineSearchRepository.save(com.tutict.finalassignmentcloud.entity.elastic.FineRecordDocument.fromEntity(fine));
            }
        });
    }

    private void publishPaymentStatusChanged(PaymentRecord record) {
        AfterCommit.executeBestEffort(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sendPaymentStatusChanged(record);
            }
        });
    }

    private void sendPaymentStatusChanged(PaymentRecord record) {
        String target = null;
        if (record.getDriverId() != null) {
            var driver = driverInformationMapper.selectById(record.getDriverId());
            if (driver != null && driver.getAuthUserId() != null) {
                try {
                    var owner = userClient.getById(driver.getAuthUserId());
                    target = owner == null ? null : owner.getUsername();
                } catch (feign.FeignException ex) { log.log(Level.WARNING, "Payment owner notification lookup failed", ex); return; }
            }
        }
        if (!StringUtils.hasText(target)) {
            // 没有归属用户时广播会泄露支付状态给所有在线会话。
            log.warning(() -> String.format(
                    "Skip PAYMENT_STATUS_CHANGED event without owner: paymentId=%s", record.getPaymentId()));
            return;
        }
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "PAYMENT_STATUS_CHANGED");
        event.put("paymentId", record.getPaymentId());
        event.put("fineId", record.getFineId());
        event.put("newStatus", record.getPaymentStatus());
        event.put("updatedAt", record.getUpdatedAt() == null
                ? LocalDateTime.now().toString()
                : record.getUpdatedAt().toString());
        businessEventPublisher.publish(target, event);
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public void deletePaymentRecord(Long paymentId) {
        requirePositive(paymentId, "Payment ID");
        PaymentRecord snapshot = paymentRecordMapper.selectById(paymentId);
        if (snapshot == null) throw new IllegalStateException("Payment not found");
        lockFines(snapshot.getFineId());
        PaymentRecord current = findCurrentById(paymentId);
        if (current == null || !Objects.equals(snapshot.getFineId(), current.getFineId()))
            throw new PaymentOptimisticLockException("Payment association changed concurrently");
        int rows = paymentRecordMapper.deleteById(paymentId);
        settleFine(snapshot.getFineId());
        if (rows == 0) {
            throw new IllegalStateException("No PaymentRecord deleted for id=" + paymentId);
        }        AfterCommit.executeBestEffort(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                paymentRecordSearchRepository.deleteById(paymentId);
            }
        });
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = CACHE_NAME, key = "#paymentId", unless = "#result == null")
    public PaymentRecord findById(Long paymentId) {
        requirePositive(paymentId, "Payment ID");
        return paymentRecordSearchRepository.findById(paymentId)
                .map(PaymentRecordDocument::toEntity)
                .orElseGet(() -> {
                    PaymentRecord entity = paymentRecordMapper.selectById(paymentId);
                    if (entity != null) {
                        paymentRecordSearchRepository.save(PaymentRecordDocument.fromEntity(entity));
                    }
                    return entity;
                });
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = CACHE_NAME, key = "'all'", unless = "#result == null || #result.isEmpty()")
    public List<PaymentRecord> findAll() {
        List<PaymentRecord> fromIndex = StreamSupport.stream(paymentRecordSearchRepository.findAll().spliterator(), false)
                .map(PaymentRecordDocument::toEntity)
                .collect(Collectors.toList());
        if (!fromIndex.isEmpty()) {
            return fromIndex;
        }
        List<PaymentRecord> fromDb = paymentRecordMapper.selectList(null);
        fromDb.stream()
                .map(PaymentRecordDocument::fromEntity)
                .filter(Objects::nonNull)
                .forEach(paymentRecordSearchRepository::save);
        return fromDb;
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'fine:' + #fineId + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<PaymentRecord> findByFineId(Long fineId, int page, int size) {
        requirePositive(fineId, "Fine ID");
        validatePagination(page, size);
        List<PaymentRecord> index = mapHits(paymentRecordSearchRepository.findByFineId(fineId, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("fine_id", fineId)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'driver:' + #driverId + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<PaymentRecord> findByDriverId(Long driverId, int page, int size) {
        requirePositive(driverId, "Driver ID");
        validatePagination(page, size);
        List<PaymentRecord> index = mapHits(paymentRecordSearchRepository.findByDriverId(driverId, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("driver_id", driverId)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'payer:' + #payerIdCard + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<PaymentRecord> searchByPayerIdCard(String payerIdCard, int page, int size) {
        if (isBlank(payerIdCard)) {
            return List.of();
        }
        validatePagination(page, size);
        List<PaymentRecord> index = mapHits(paymentRecordSearchRepository.searchByPayerIdCard(payerIdCard, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("payer_id_card", payerIdCard)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'status:' + #paymentStatus + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<PaymentRecord> searchByPaymentStatus(String paymentStatus, int page, int size) {
        if (isBlank(paymentStatus)) {
            return List.of();
        }
        validatePagination(page, size);
        List<PaymentRecord> index = mapHits(paymentRecordSearchRepository.searchByPaymentStatus(paymentStatus, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("payment_status", paymentStatus)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'txn:' + #transactionId + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<PaymentRecord> searchByTransactionId(String transactionId, int page, int size) {
        if (isBlank(transactionId)) {
            return List.of();
        }
        validatePagination(page, size);
        List<PaymentRecord> index = mapHits(paymentRecordSearchRepository.searchByTransactionId(transactionId, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.like("transaction_id", transactionId)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'number:' + #paymentNumber + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<PaymentRecord> searchByPaymentNumber(String paymentNumber, int page, int size) {
        if (isBlank(paymentNumber)) {
            return List.of();
        }
        validatePagination(page, size);
        List<PaymentRecord> index = mapHits(paymentRecordSearchRepository.searchByPaymentNumber(paymentNumber, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("payment_number", paymentNumber)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'payerName:' + #payerName + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<PaymentRecord> searchByPayerName(String payerName, int page, int size) {
        if (isBlank(payerName)) {
            return List.of();
        }
        validatePagination(page, size);
        List<PaymentRecord> index = mapHits(paymentRecordSearchRepository.searchByPayerName(payerName, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("payer_name", payerName)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'method:' + #paymentMethod + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<PaymentRecord> searchByPaymentMethod(String paymentMethod, int page, int size) {
        if (isBlank(paymentMethod)) {
            return List.of();
        }
        validatePagination(page, size);
        List<PaymentRecord> index = mapHits(paymentRecordSearchRepository.searchByPaymentMethod(paymentMethod, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("payment_method", paymentMethod)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'channel:' + #paymentChannel + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<PaymentRecord> searchByPaymentChannel(String paymentChannel, int page, int size) {
        if (isBlank(paymentChannel)) {
            return List.of();
        }
        validatePagination(page, size);
        List<PaymentRecord> index = mapHits(paymentRecordSearchRepository.searchByPaymentChannel(paymentChannel, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("payment_channel", paymentChannel)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'timeRange:' + #startTime + ':' + #endTime + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<PaymentRecord> searchByPaymentTimeRange(String startTime, String endTime, int page, int size) {
        validatePagination(page, size);
        LocalDateTime start = parseDateTime(startTime, "startTime");
        LocalDateTime end = parseDateTime(endTime, "endTime");
        if (start == null || end == null) {
            return List.of();
        }
        List<PaymentRecord> index = mapHits(paymentRecordSearchRepository.searchByPaymentTimeRange(startTime, endTime, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.between("payment_time", start, end)
                .orderByDesc("payment_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public boolean shouldSkipProcessing(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return false;
        }
        SysRequestHistory history = sysRequestHistoryMapper.selectByIdempotencyKey(idempotencyKey);
        return history != null && "SUCCESS".equalsIgnoreCase(history.getBusinessStatus());
    }

    public void markHistorySuccess(String idempotencyKey, Long paymentId) {
        Long businessId = paymentId;
        if (!HistoryReserve.markSuccess(sysRequestHistoryMapper, idempotencyKey, businessId)) {
            throw new IllegalStateException("Payment ledger success marker lost");
        }
    }

    public void markHistoryFailure(String idempotencyKey, String reason) {
        log.log(Level.FINE, "Marking idempotency key {0} as failed: {1}", new Object[]{idempotencyKey, reason});
        if (!HistoryReserve.markFailure(sysRequestHistoryMapper, idempotencyKey)) {
            log.log(Level.WARNING, "Idempotency key {0} is not pending, failure marking skipped", idempotencyKey);
        }
    }

    // 通过事务回调，确保只有数据库提交成功后才刷新 ES，避免脏数据
    private void syncToIndexAfterCommit(PaymentRecord paymentRecord) {
        if (paymentRecord == null) {
            return;
        }        AfterCommit.executeBestEffort(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                PaymentRecordDocument doc = PaymentRecordDocument.fromEntity(paymentRecord);
                if (doc != null) {
                    paymentRecordSearchRepository.save(doc);
                }
            }
        });
    }

    private List<PaymentRecord> fetchFromDatabase(QueryWrapper<PaymentRecord> wrapper, int page, int size) {
        Page<PaymentRecord> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        paymentRecordMapper.selectPage(mpPage, wrapper);
        List<PaymentRecord> records = mpPage.getRecords();
        syncBatchToIndexAfterCommit(records);
        return records;
    }

    private static String fingerprint(PaymentRecord p, String action) {
        boolean patch = "update".equalsIgnoreCase(action);
        return com.tutict.finalassignmentcloud.reliability.CommandFingerprint.of(p.getPaymentId(), p.getFineId(),
                p.getDriverId(), p.getPaymentNumber(), p.getPaymentAmount() == null ? null : p.getPaymentAmount().stripTrailingZeros(),
                patch && p.getPaymentMethod() == null ? null : normalizeMethod(p.getPaymentMethod()),
                p.getPaymentChannel(), p.getPayerName(), p.getPayerIdCard(), p.getPayerContact(), p.getBankName(),
                p.getBankAccount(), p.getTransactionId(), p.getReceiptNumber(), p.getReceiptUrl(),
                patch && p.getPaymentStatus() == null ? null : normalizeStatus(p.getPaymentStatus()),
                p.getRefundAmount() == null ? null : p.getRefundAmount().stripTrailingZeros(), p.getRefundTime(),
                p.getRemarks(), p.getPaymentTime(), patch ? p.getVersion() : null);
    }

    private static String normalizeMethod(String method) {
        if (method == null || method.isBlank()) return "Other";
        return switch (method) {
            case "现金" -> "Cash"; case "银行卡" -> "BankCard"; case "银行转账" -> "BankTransfer"; case "支付宝" -> "Alipay";
            case "微信" -> "WeChat"; case "其他" -> "Other"; default -> java.util.stream.Stream.of("Cash", "BankCard", "Alipay", "WeChat", "BankTransfer", "Other")
                    .filter(v -> v.equalsIgnoreCase(method)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Invalid payment method"));
        };
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.isBlank()) return "Pending";
        return switch (status) { case "Paid", "已支付", "支付成功" -> "Success"; case "Unpaid", "未支付" -> "Pending"; case "Partial", "部分支付" -> "Success";
            default -> java.util.stream.Stream.of("Pending", "Success", "Failed", "Refunded", "Cancelled")
                    .filter(v -> v.equalsIgnoreCase(status)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Invalid payment attempt status")); };
    }

    private void publishPaymentEvent(String idempotencyKey, PaymentRecord paymentRecord) {
        AfterCommit.executeBestEffort(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sendKafkaMessage("payment_record_create", idempotencyKey, paymentRecord);
            }
        });
    }

    private void sendKafkaMessage(String topic, String idempotencyKey, PaymentRecord paymentRecord) {
        PaymentKafkaPublish.send(kafkaTemplate, objectMapper, kafkaPublishFailed, topic, idempotencyKey, paymentRecord, log);
    }

    private void validatePaymentRecord(PaymentRecord paymentRecord) {
        Objects.requireNonNull(paymentRecord, "PaymentRecord must not be null");
        java.math.BigDecimal amount = paymentRecord.getPaymentAmount();
        java.math.BigDecimal refund = paymentRecord.getRefundAmount();
        if (amount == null || amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2)
            throw new IllegalArgumentException("Payment amount must be positive with at most 2 decimal places");
        if (refund != null && (refund.signum() < 0 || refund.compareTo(amount) > 0 || refund.stripTrailingZeros().scale() > 2))
            throw new IllegalArgumentException("Refund must be between zero and payment amount");
        paymentRecord.setPaymentStatus(normalizeStatus(paymentRecord.getPaymentStatus()));
        paymentRecord.setPaymentMethod(normalizeMethod(paymentRecord.getPaymentMethod()));
        if (!java.util.Set.of("Pending", "Success", "Failed", "Refunded", "Cancelled").contains(paymentRecord.getPaymentStatus()))
            throw new IllegalArgumentException("Invalid payment attempt status");
        if (paymentRecord.getFineId() == null) {
            throw new IllegalArgumentException("Fine ID must not be null");
        }
        if (paymentRecord.getPaymentStatus() == null || paymentRecord.getPaymentStatus().isBlank()) {
            paymentRecord.setPaymentStatus("Pending");
        }
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    private void requirePositive(Number number, String fieldName) {
        if (number == null || number.longValue() <= 0) {
            throw new IllegalArgumentException(fieldName + " must be greater than zero");
        }
    }

    private LocalDateTime parseDateTime(String value, String fieldName) {
        if (isBlank(value)) {
            return null;
        }
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException ex) {
            log.log(Level.WARNING, "Failed to parse " + fieldName + ": " + value, ex);
            return null;
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    
    // 批量操作时同样复用 afterCommit 钩子，降低对 ES 的写入频率
    private void syncBatchToIndexAfterCommit(List<PaymentRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }        AfterCommit.executeBestEffort(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                List<PaymentRecordDocument> documents = records.stream()
                        .filter(Objects::nonNull)
                        .map(PaymentRecordDocument::fromEntity)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toList());
                if (!documents.isEmpty()) {
                    paymentRecordSearchRepository.saveAll(documents);
                }
            }
        });
    }

    private List<PaymentRecord> mapHits(org.springframework.data.elasticsearch.core.SearchHits<PaymentRecordDocument> hits) {
        if (hits == null || !hits.hasSearchHits()) {
            return List.of();
        }
        return hits.getSearchHits().stream()
                .map(org.springframework.data.elasticsearch.core.SearchHit::getContent)
                .map(PaymentRecordDocument::toEntity)
                .collect(Collectors.toList());
    }

    private org.springframework.data.domain.Pageable pageable(int page, int size) {
        return org.springframework.data.domain.PageRequest.of(Math.max(page - 1, 0), Math.max(size, 1));
    }
}

