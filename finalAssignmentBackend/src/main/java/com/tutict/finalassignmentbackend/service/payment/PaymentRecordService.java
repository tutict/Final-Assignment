package com.tutict.finalassignmentbackend.service.payment;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.tutict.finalassignmentbackend.config.statemachine.states.PaymentState;
import com.tutict.finalassignmentbackend.payment.domain.LegacyPaymentStateAdapter;
import com.tutict.finalassignmentbackend.entity.offense.FineRecord;
import com.tutict.finalassignmentbackend.config.websocket.WsAction;
import com.tutict.finalassignmentbackend.entity.payment.PaymentRecord;
import com.tutict.finalassignmentbackend.entity.system.SysRequestHistory;
import com.tutict.finalassignmentbackend.entity.elastic.PaymentRecordDocument;
import com.tutict.finalassignmentbackend.exception.EntityNotFoundException;
import com.tutict.finalassignmentbackend.mapper.offense.FineRecordMapper;
import com.tutict.finalassignmentbackend.mapper.payment.PaymentRecordMapper;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import com.tutict.finalassignmentbackend.payment.governance.PaymentGovernanceClassifier;
import com.tutict.finalassignmentbackend.payment.governance.PaymentGovernanceLogFactory;
import com.tutict.finalassignmentbackend.payment.exception.PaymentDuplicateRequestException;
import com.tutict.finalassignmentbackend.reliability.IdempotencyConflictException;
import com.tutict.finalassignmentbackend.reliability.IdempotencyInProgressException;
import com.tutict.finalassignmentbackend.reliability.LedgerBodyFingerprint;
import com.tutict.finalassignmentbackend.reliability.LedgerIdempotencyDecider;
import com.tutict.finalassignmentbackend.reliability.ReliabilityMetrics;
import java.math.BigDecimal;
import java.time.Duration;
import com.tutict.finalassignmentbackend.payment.exception.PaymentOptimisticLockException;
import com.tutict.finalassignmentbackend.payment.messaging.PaymentRecordKafkaEvent;
import com.tutict.finalassignmentbackend.service.events.PaymentStatusChangedEvent;
import com.tutict.finalassignmentbackend.repository.PaymentRecordSearchRepository;
import com.tutict.finalassignmentbackend.security.crypto.SensitiveDataPersistenceService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

@Service
public class PaymentRecordService {

    private static final Logger log = Logger.getLogger(PaymentRecordService.class.getName());
    private static final String CACHE_NAME = "paymentRecordCache";
    @Autowired private com.tutict.finalassignmentbackend.repository.FineRecordSearchRepository fineRecordSearchRepository;

    private final PaymentRecordMapper paymentRecordMapper;
    private final FineRecordMapper fineRecordMapper;
    private final SysRequestHistoryMapper sysRequestHistoryMapper;
    private final PaymentRecordSearchRepository paymentRecordSearchRepository;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final PaymentGovernanceClassifier paymentGovernanceClassifier;
    private final SensitiveDataPersistenceService sensitiveDataPersistenceService;
    private final ReliabilityMetrics reliabilityMetrics;
    private final com.tutict.finalassignmentbackend.reliability.LedgerHistoryReserve ledger;

    @Autowired
    public PaymentRecordService(PaymentRecordMapper paymentRecordMapper,
                                FineRecordMapper fineRecordMapper,
                                SysRequestHistoryMapper sysRequestHistoryMapper,
                                PaymentRecordSearchRepository paymentRecordSearchRepository,
                                ApplicationEventPublisher applicationEventPublisher,
                                SensitiveDataPersistenceService sensitiveDataPersistenceService,
                                ReliabilityMetrics reliabilityMetrics) {
        this.paymentRecordMapper = paymentRecordMapper;
        this.fineRecordMapper = fineRecordMapper;
        this.sysRequestHistoryMapper = sysRequestHistoryMapper;
        this.paymentRecordSearchRepository = paymentRecordSearchRepository;
        this.applicationEventPublisher = applicationEventPublisher;
        this.paymentGovernanceClassifier = new PaymentGovernanceClassifier();
        this.sensitiveDataPersistenceService = sensitiveDataPersistenceService;
        this.reliabilityMetrics = reliabilityMetrics;
        this.ledger = new com.tutict.finalassignmentbackend.reliability.LedgerHistoryReserve(sysRequestHistoryMapper,reliabilityMetrics);
    }

    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    @WsAction(service = "PaymentRecordService", action = "checkAndInsertIdempotency", roles = {"SUPER_ADMIN", "ADMIN", "FINANCE"})
    public void checkAndInsertIdempotency(String idempotencyKey, PaymentRecord paymentRecord, String action) {
        Objects.requireNonNull(paymentRecord, "PaymentRecord must not be null");
        insertProcessingHistory(
                idempotencyKey,
                "PAYMENT_" + normalizeAction(action),
                "POST",
                "/api/payments",
                paymentRecord.getPaymentId(),
                paymentFingerprint(paymentRecord)
        );
    }

    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public PaymentRecord createPaymentRecord(PaymentRecord paymentRecord) {
        validatePaymentRecord(paymentRecord);
        lockFines(paymentRecord.getFineId());
        sensitiveDataPersistenceService.prepare(paymentRecord);
        paymentRecordMapper.insert(paymentRecord);
        reconcileFinePayment(paymentRecord.getFineId());
        syncToIndexAfterCommit(paymentRecord);
        return paymentRecord;
    }

    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public PaymentRecord createPaymentRecord(PaymentRecord paymentRecord, String idempotencyKey) {
        String fingerprint=paymentFingerprint(paymentRecord);
        String legacyFingerprint=verifiedLegacyFingerprint(paymentRecord, idempotencyKey);
        validatePaymentRecord(paymentRecord);
        SysRequestHistory history = insertProcessingHistory(
                idempotencyKey,
                "PAYMENT_CREATE",
                "POST",
                "/api/payments",
                paymentRecord.getPaymentId(),
                fingerprint, legacyFingerprint
        );
        lockFines(paymentRecord.getFineId());
        sensitiveDataPersistenceService.prepare(paymentRecord);
        paymentRecordMapper.insert(paymentRecord);
        reconcileFinePayment(paymentRecord.getFineId());
        applicationEventPublisher.publishEvent(
                new PaymentRecordKafkaEvent("payment_record_create", idempotencyKey, paymentRecord)
        );
        markHistorySuccess(history, paymentRecord.getPaymentId());
        syncToIndexAfterCommit(paymentRecord);
        return paymentRecord;
    }

    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public PaymentRecord updatePaymentRecord(PaymentRecord paymentRecord) {
        validatePaymentRecord(paymentRecord);
        requirePositive(paymentRecord.getPaymentId(), "Payment ID");
        PaymentRecord previous = paymentRecordMapper.selectById(paymentRecord.getPaymentId());
        lockFines(previous == null ? null : previous.getFineId(), paymentRecord.getFineId());
        sensitiveDataPersistenceService.prepare(paymentRecord);
        int rows = paymentRecordMapper.updateById(paymentRecord);
        if (rows == 0) {
            throw new PaymentOptimisticLockException("Payment record was updated concurrently; refresh and retry");
        }
        reconcileAffectedFines(previous, paymentRecord);
        syncToIndexAfterCommit(paymentRecord);
        publishPaymentStatusChanged(paymentRecord);
        return paymentRecord;
    }

    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public PaymentRecord updatePaymentRecord(PaymentRecord paymentRecord, String idempotencyKey) {
        String fingerprint=paymentFingerprint(paymentRecord);
        String legacyFingerprint=verifiedLegacyFingerprint(paymentRecord, idempotencyKey);
        validatePaymentRecord(paymentRecord);
        requirePositive(paymentRecord.getPaymentId(), "Payment ID");
        PaymentRecord previous = paymentRecordMapper.selectById(paymentRecord.getPaymentId());
        SysRequestHistory history = insertProcessingHistory(
                idempotencyKey,
                "PAYMENT_UPDATE",
                "PUT",
                "/api/payments/" + paymentRecord.getPaymentId(),
                paymentRecord.getPaymentId(),
                fingerprint, legacyFingerprint
        );
        lockFines(previous == null ? null : previous.getFineId(), paymentRecord.getFineId());
        sensitiveDataPersistenceService.prepare(paymentRecord);
        int rows = paymentRecordMapper.updateById(paymentRecord);
        if (rows == 0) {
            throw new PaymentOptimisticLockException("Payment record was updated concurrently; refresh and retry");
        }
        reconcileAffectedFines(previous, paymentRecord);
        applicationEventPublisher.publishEvent(
                new PaymentRecordKafkaEvent("payment_record_update", idempotencyKey, paymentRecord)
        );
        markHistorySuccess(history, paymentRecord.getPaymentId());
        syncToIndexAfterCommit(paymentRecord);
        publishPaymentStatusChanged(paymentRecord);
        return paymentRecord;
    }

    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public PaymentRecord updatePaymentStatus(Long paymentId, PaymentState newState) {
        return updatePaymentStatusInCurrentTransaction(paymentId, newState);
    }

    @Transactional(rollbackFor = Exception.class)
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public PaymentRecord updatePaymentStatus(Long paymentId, PaymentState newState, String idempotencyKey) {
        SysRequestHistory history = insertProcessingHistory(
                idempotencyKey,
                "PAYMENT_STATUS_UPDATE",
                "PUT",
                "/api/payments/" + paymentId + "/status/" + (newState == null ? "" : newState.getCode()),
                paymentId,
                statusFingerprint(paymentId, newState)
        );
        PaymentRecord updated = updatePaymentStatusInCurrentTransaction(paymentId, newState);
        markHistorySuccess(history, paymentId);
        return updated;
    }

    private PaymentRecord updatePaymentStatusInCurrentTransaction(Long paymentId, PaymentState newState) {
        requirePositive(paymentId, "Payment ID");
        PaymentRecord existing = paymentRecordMapper.selectById(paymentId);
        if (existing == null) {
            throw new EntityNotFoundException("PaymentRecord not found for id=" + paymentId);
        }
        lockFines(existing.getFineId());
        logPaymentGovernance(PaymentGovernanceLogFactory.workflowStatus(
                paymentGovernanceClassifier.classifyWorkflowStatus(newState),
                existing,
                newState == null ? null : newState.getCode()
        ));
        if (newState == PaymentState.WAIVED || newState == PaymentState.OVERDUE) {
            FineRecord fine = fineRecordMapper.selectForReconciliation(existing.getFineId());
            if (fine == null) throw new EntityNotFoundException("Fine not found");
            if (newState.getCode().equals(fine.getPaymentStatus()) || "Waived".equals(fine.getPaymentStatus())
                    || newState == PaymentState.OVERDUE && "Paid".equals(fine.getPaymentStatus())) {
                throw new PaymentOptimisticLockException("Fine settlement transition rejected");
            }
            fine.setPaymentStatus(newState.getCode());
            if (newState == PaymentState.WAIVED) fine.setUnpaidAmount(BigDecimal.ZERO);
            if (fineRecordMapper.updateById(fine) != 1) throw new PaymentOptimisticLockException("Fine changed concurrently");
            syncFineProjectionAfterCommit(fine);
            evictFineCachesAfterCommit();
            publishPaymentStatusChanged(existing);
            return existing;
        }
        String target = LegacyPaymentStateAdapter.attemptStatus(newState).getCode();
        if (Objects.equals(LegacyPaymentStateAdapter.normalizeAttempt(existing.getPaymentStatus()), target)) {
            throw new PaymentOptimisticLockException("Payment status is already " + newState.getCode());
        }
        existing.setPaymentStatus(target);
        existing.setUpdatedAt(LocalDateTime.now());
        int updated = paymentRecordMapper.updateById(existing);
        if (updated == 0) {
            throw new PaymentOptimisticLockException("Payment status was updated concurrently; refresh and retry");
        }
        syncToIndexAfterCommit(existing);
        reconcileFinePayment(existing.getFineId());
        publishPaymentStatusChanged(existing);
        return existing;
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public void deletePaymentRecord(Long paymentId) {
        requirePositive(paymentId, "Payment ID");
        PaymentRecord previous = paymentRecordMapper.selectById(paymentId);
        if (previous == null) throw new EntityNotFoundException("PaymentRecord not found for id=" + paymentId);
        lockFines(previous.getFineId());
        int rows = paymentRecordMapper.deleteObservedPayment(previous);
        if (rows == 0) {
            throw new PaymentOptimisticLockException("Payment record changed before deletion; refresh and retry");
        }
        if (previous != null) reconcileFinePayment(previous.getFineId());
        runAfterCommitOrNow(() -> paymentRecordSearchRepository.deleteById(paymentId));
    }

    private void runAfterCommitOrNow(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try { action.run(); }
                catch (RuntimeException failure) { log.log(Level.SEVERE, "Payment committed; projection update failed", failure); }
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
                        logReadRepairGovernance(entity.getPaymentId(), 1);
                        paymentRecordSearchRepository.save(PaymentRecordDocument.fromEntity(entity));
                    }
                    return entity;
                });
    }

    public PaymentRecord loadForWorkflow(Long paymentId) {
        requirePositive(paymentId, "Payment ID");
        return paymentRecordMapper.selectById(paymentId);
    }

    public PaymentState loadLegacyWorkflowState(PaymentRecord payment) {
        FineRecord fine = fineRecordMapper.selectById(payment.getFineId());
        if (fine == null) throw new EntityNotFoundException("Fine not found: " + payment.getFineId());
        PaymentState state = PaymentState.fromCode(fine.getPaymentStatus());
        if (state == null) throw new IllegalStateException("Unknown fine settlement status");
        return state;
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
        logReadRepairGovernance(null, fromDb == null ? 0 : fromDb.size());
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
        String blindIndex = sensitiveDataPersistenceService.blindIndex(payerIdCard);
        if (!isBlank(blindIndex)) {
            QueryWrapper<PaymentRecord> blindWrapper = new QueryWrapper<>();
            blindWrapper.eq("payer_id_card_blind_index", blindIndex)
                    .orderByDesc("payment_time");
            List<PaymentRecord> exact = fetchFromDatabase(blindWrapper, page, size);
            if (!exact.isEmpty()) {
                return exact;
            }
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
        SysRequestHistory history = sysRequestHistoryMapper.selectByIdempotencyKey(idempotencyKey);
        return history != null && "SUCCESS".equalsIgnoreCase(history.getBusinessStatus());
    }

    public boolean isDuplicateIdempotencyKey(String idempotencyKey) {
        return !isBlank(idempotencyKey) && sysRequestHistoryMapper.selectByIdempotencyKey(idempotencyKey) != null;
    }

    public void markHistorySuccess(String key,Long paymentId) { ledger.markSuccess(key,paymentId); }

    public void markHistoryFailure(String key,String reason) { ledger.markFailed(key,reason); }

    private void syncToIndexAfterCommit(PaymentRecord paymentRecord) {
        if (paymentRecord == null) {
            return;
        }
        runAfterCommitOrNow(() -> {
            try {
                PaymentRecordDocument doc = PaymentRecordDocument.fromEntity(paymentRecord);
                if (doc != null) {
                    paymentRecordSearchRepository.save(doc);
                }
            } catch (RuntimeException ex) {
                reliabilityMetrics.dependencyTimeout();
                log.log(Level.WARNING, "Payment search index update failed after commit", ex);
            }
        });
    }

    private List<PaymentRecord> fetchFromDatabase(QueryWrapper<PaymentRecord> wrapper, int page, int size) {
        Page<PaymentRecord> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        paymentRecordMapper.selectPage(mpPage, wrapper);
        List<PaymentRecord> records = mpPage.getRecords();
        logReadRepairGovernance(null, records == null ? 0 : records.size());
        syncBatchToIndexAfterCommit(records);
        return records;
    }

    private SysRequestHistory insertProcessingHistory(String key,String type,String method,String url,Long id,String fingerprint) {
        return insertProcessingHistory(key,type,method,url,id,fingerprint,null);
    }
    private SysRequestHistory insertProcessingHistory(String key,String type,String method,String url,Long id,String fingerprint,String legacy) {
        ledger.reserve(key,type,method,url,fingerprint,id,legacy);
        SysRequestHistory history=sysRequestHistoryMapper.selectByIdempotencyKey(key);
        if(history==null) throw new IllegalStateException("Reserved payment history is missing");
        return history;
    }
    private static String paymentFingerprint(PaymentRecord payment) {
        return com.tutict.finalassignmentbackend.reliability.CommandFingerprint.of(java.util.Arrays.asList(
            payment.getPaymentId(),payment.getFineId(),payment.getDriverId(),payment.getPaymentNumber(),payment.getPaymentAmount(),
            normalizePaymentMethod(payment.getPaymentMethod()),payment.getPayerName(),LegacyPaymentStateAdapter.normalizeAttempt(payment.getPaymentStatus()),
            payment.getRefundAmount()==null?BigDecimal.ZERO:payment.getRefundAmount(),payment.getPaymentTime()==null?null:payment.getPaymentTime().toString(),
            payment.getPaymentChannel(),payment.getPayerContact(),payment.getPayerIdCard(),payment.getBankName(),payment.getBankAccount(),
            payment.getTransactionId(),payment.getReceiptNumber(),payment.getReceiptUrl(),payment.getRefundTime()==null?null:payment.getRefundTime().toString(),
            payment.getCreatedBy(),payment.getUpdatedBy(),payment.getRemarks()));
    }
    private static String legacyPaymentFingerprint(PaymentRecord payment) {
        return LedgerBodyFingerprint.sha256(String.join("|",String.valueOf(payment.getFineId()),String.valueOf(payment.getPaymentAmount()),
            String.valueOf(payment.getPaymentMethod()),String.valueOf(payment.getPayerName()),payment.getPaymentStatus()==null?"Pending":payment.getPaymentStatus()));
    }
    private String verifiedLegacyFingerprint(PaymentRecord request, String key) {
        var history = sysRequestHistoryMapper.selectByIdempotencyKey(key);
        String legacy = legacyPaymentFingerprint(request);
        if (history == null || !legacy.equals(history.getRequestParams()) || history.getBusinessId() == null) return null;
        var stored = paymentRecordMapper.selectById(history.getBusinessId());
        if (stored == null) return null;
        var comparable = new PaymentRecord();
        org.springframework.beans.BeanUtils.copyProperties(stored, comparable);
        if (request.getPaymentId() == null) comparable.setPaymentId(null);
        if (request.getPaymentNumber() == null) comparable.setPaymentNumber(null);
        if (request.getPaymentTime() == null) comparable.setPaymentTime(null);
        if (request.getDriverId() == null) comparable.setDriverId(null);
        if (request.getCreatedBy() == null) comparable.setCreatedBy(null);
        if (request.getUpdatedBy() == null) comparable.setUpdatedBy(null);
        return paymentFingerprint(request).equals(paymentFingerprint(comparable)) ? legacy : null;
    }
    private static String statusFingerprint(Long paymentId, PaymentState newState) {
        return LedgerBodyFingerprint.sha256("status|" + paymentId + "|" + (newState == null ? "" : newState.getCode()));
    }

    private void markHistorySuccess(SysRequestHistory history,Long paymentId) { ledger.markSuccess(history.getIdempotencyKey(),paymentId); }

    private void validatePaymentRecord(PaymentRecord paymentRecord) {
        Objects.requireNonNull(paymentRecord, "PaymentRecord must not be null");
        if (paymentRecord.getFineId() == null) {
            throw new IllegalArgumentException("Fine ID must not be null");
        }
        BigDecimal amount = paymentRecord.getPaymentAmount();
        BigDecimal refund = paymentRecord.getRefundAmount();
        if (amount == null || amount.signum() < 0 || amount.compareTo(new BigDecimal("100000")) > 0) {
            throw new IllegalArgumentException("Payment amount must be between 0 and 100000");
        }
        if (refund != null && (refund.signum() < 0 || refund.compareTo(amount) > 0)) {
            throw new IllegalArgumentException("Refund amount must be between 0 and the payment amount");
        }
        paymentRecord.setPaymentStatus(LegacyPaymentStateAdapter.normalizeAttempt(paymentRecord.getPaymentStatus()));
        if (paymentRecord.getVersion() == null) {
            paymentRecord.setVersion(0);
        }
        if (paymentRecord.getPaymentTime() == null) {
            paymentRecord.setPaymentTime(LocalDateTime.now());
        }
        if (paymentRecord.getPaymentStatus() == null || paymentRecord.getPaymentStatus().isBlank()) {
            paymentRecord.setPaymentStatus("Pending");
        }
        if (isBlank(paymentRecord.getPaymentNumber())) {
            paymentRecord.setPaymentNumber("PM" + System.currentTimeMillis());
        }
        if (isBlank(paymentRecord.getPayerName())) {
            throw new IllegalArgumentException("请填写缴费人姓名");
        }
        if (isBlank(paymentRecord.getPaymentMethod())) {
            throw new IllegalArgumentException("请选择缴费方式");
        }
        paymentRecord.setPaymentMethod(normalizePaymentMethod(paymentRecord.getPaymentMethod()));
        if (paymentRecord.getFineId() != null) {
            FineRecord fine = fineRecordMapper.selectById(paymentRecord.getFineId());
            if (fine == null) throw new EntityNotFoundException("Fine not found: " + paymentRecord.getFineId());
            {
                if (paymentRecord.getDriverId() == null) {
                    paymentRecord.setDriverId(fine.getDriverId());
                } else if (fine.getDriverId() != null && !Objects.equals(paymentRecord.getDriverId(), fine.getDriverId())) {
                    throw new IllegalArgumentException("Payment driver does not match fine owner");
                }
            }
        }
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    private static String normalizePaymentMethod(String method) {
        if (method == null) return null;
        return switch (method.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "cash", "现金" -> "Cash";
            case "bankcard", "银行卡" -> "BankCard";
            case "alipay", "支付宝", "支付宝支付" -> "Alipay";
            case "wechat", "微信", "微信支付" -> "WeChat";
            case "banktransfer", "银行转账" -> "BankTransfer";
            case "other", "其他" -> "Other";
            default -> throw new IllegalArgumentException("不支持的缴费方式");
        };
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

    private String normalizeAction(String action) {
        return isBlank(action) ? "UNKNOWN" : action.trim().toUpperCase();
    }

    private String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= 500 ? value : value.substring(0, 500);
    }

    private void logReadRepairGovernance(Long paymentId, int recordCount) {
        if (recordCount <= 0) {
            return;
        }
        logPaymentGovernance(PaymentGovernanceLogFactory.readRepair(
                paymentGovernanceClassifier.classifyReadRepair(),
                paymentId,
                recordCount
        ));
    }

    private void logPaymentGovernance(String payload) {
        log.log(Level.INFO, payload);
    }

    private void syncBatchToIndexAfterCommit(List<PaymentRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        runAfterCommitOrNow(() -> {
            List<PaymentRecordDocument> documents = records.stream()
                    .filter(Objects::nonNull)
                    .map(PaymentRecordDocument::fromEntity)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toList());
            if (!documents.isEmpty()) {
                paymentRecordSearchRepository.saveAll(documents);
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


    private void reconcileFinePayment(Long fineId) {
        if (fineId == null) {
            return;
        }
        FineRecord fine = fineRecordMapper.selectForReconciliation(fineId);
        if (fine == null) {
            return;
        }
        boolean waived = "Waived".equalsIgnoreCase(fine.getPaymentStatus());
        QueryWrapper<PaymentRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("fine_id", fineId).in("payment_status", List.of("Success", "Refunded", "Paid", "Partial"));
        // A locking read sees committed attempts even under MySQL REPEATABLE READ.
        wrapper.last("FOR UPDATE");
        BigDecimal paid = paymentRecordMapper.selectList(wrapper).stream()
                .map(payment -> {
                    BigDecimal amount = payment.getPaymentAmount() == null ? BigDecimal.ZERO : payment.getPaymentAmount();
                    BigDecimal refund = payment.getRefundAmount() == null ? BigDecimal.ZERO : payment.getRefundAmount();
                    if ("Refunded".equals(payment.getPaymentStatus()) && refund.signum()==0) return BigDecimal.ZERO;
                    return amount.subtract(refund).max(BigDecimal.ZERO);
                })
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal total = fine.getTotalAmount() != null ? fine.getTotalAmount() : fine.getFineAmount();
        if (total == null) {
            total = BigDecimal.ZERO;
        }
        if (fine.getTotalAmount() == null) {
            fine.setTotalAmount(total);
        }
        BigDecimal unpaid = total.subtract(paid);
        if (unpaid.signum() < 0) {
            unpaid = BigDecimal.ZERO;
        }
        fine.setPaidAmount(paid);
        fine.setUnpaidAmount(waived ? BigDecimal.ZERO : unpaid);
        if (waived) {
            fine.setPaymentStatus("Waived");
        } else if (paid.signum() <= 0) {
            fine.setPaymentStatus("Unpaid");
        } else if (unpaid.signum() == 0) {
            fine.setPaymentStatus("Paid");
        } else {
            fine.setPaymentStatus("Partial");
        }
        if (fineRecordMapper.updateById(fine) != 1) throw new PaymentOptimisticLockException("Fine settlement could not be recorded");
        syncFineProjectionAfterCommit(fine);
        evictFineCachesAfterCommit();
    }

    private void reconcileAffectedFines(PaymentRecord previous, PaymentRecord current) {
        if (previous != null && !Objects.equals(previous.getFineId(), current.getFineId())) {
            reconcileFinePayment(previous.getFineId());
        }
        reconcileFinePayment(current.getFineId());
    }

    private void lockFines(Long... fineIds) {
        java.util.Arrays.stream(fineIds).filter(Objects::nonNull).distinct().sorted().forEach(id -> {
            if (fineRecordMapper.selectForReconciliation(id) == null) throw new EntityNotFoundException("Fine not found: " + id);
        });
    }

    private void syncFineProjectionAfterCommit(FineRecord fine) {
        if (fineRecordSearchRepository != null) {
            var document = com.tutict.finalassignmentbackend.entity.elastic.FineRecordDocument.fromEntity(fine);
            runAfterCommitOrNow(() -> fineRecordSearchRepository.save(document));
        }
    }

    private com.tutict.finalassignmentbackend.common.cache.CommittedCacheInvalidator fineCacheInvalidator;

    @Autowired
    public void setFineCacheManager(org.springframework.cache.CacheManager manager) {
        this.fineCacheInvalidator = new com.tutict.finalassignmentbackend.common.cache.CommittedCacheInvalidator(manager);
    }

    private void evictFineCachesAfterCommit() {
        if (fineCacheInvalidator != null) fineCacheInvalidator.invalidate("fineRecordCache");
    }

    @Autowired
    private com.tutict.finalassignmentbackend.service.driver.DriverAccountLookup paymentOwnerLookup;
    private void publishPaymentStatusChanged(PaymentRecord record) {
        if (record == null || isBlank(record.getPaymentStatus())) {
            return;
        }
        FineRecord fine = fineRecordMapper.selectById(record.getFineId());
        String recipient = paymentOwnerLookup == null || fine == null ? null : paymentOwnerLookup.username(fine.getDriverId());
        if (recipient == null) return;
        applicationEventPublisher.publishEvent(new PaymentStatusChangedEvent(
                recipient,
                record.getPaymentId(),
                record.getFineId(),
                record.getPaymentStatus(),
                record.getUpdatedAt(),
                fine.getPaymentStatus()
        ));
    }
}
