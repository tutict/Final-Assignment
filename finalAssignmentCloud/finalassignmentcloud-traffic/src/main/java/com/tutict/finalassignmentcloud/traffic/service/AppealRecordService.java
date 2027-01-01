package com.tutict.finalassignmentcloud.traffic.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.tutict.finalassignmentcloud.common.transaction.AfterCommit;
import com.tutict.finalassignmentcloud.traffic.config.statemachine.states.AppealProcessState;
import com.tutict.finalassignmentcloud.config.websocket.WsAction;
import com.tutict.finalassignmentcloud.entity.AppealRecord;
import com.tutict.finalassignmentcloud.entity.SysRequestHistory;
import com.tutict.finalassignmentcloud.entity.elastic.AppealRecordDocument;
import com.tutict.finalassignmentcloud.traffic.mapper.AppealRecordMapper;
import com.tutict.finalassignmentcloud.traffic.mapper.SysRequestHistoryMapper;
import com.tutict.finalassignmentcloud.traffic.realtime.BusinessEventPublisher;
import com.tutict.finalassignmentcloud.reliability.HistoryReserve;
import com.tutict.finalassignmentcloud.traffic.repository.AppealRecordSearchRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import com.tutict.finalassignmentcloud.reliability.LedgerFingerprint;

@Service
public class AppealRecordService {

    private static final Logger log = Logger.getLogger(AppealRecordService.class.getName());
    private static final String CACHE = "appealRecordCache";

    private final AppealRecordMapper appealRecordMapper;
    private final SysRequestHistoryMapper sysRequestHistoryMapper;
    private final AppealRecordSearchRepository appealRecordSearchRepository;
    private final BusinessEventPublisher businessEventPublisher;

    @Autowired private com.tutict.finalassignmentcloud.traffic.mapper.OffenseRecordMapper offenseRecordMapper;
    @Autowired private com.tutict.finalassignmentcloud.traffic.mapper.DriverInformationMapper driverInformationMapper;
    @Autowired(required = false) private org.springframework.cache.CacheManager cacheManager;
    @Autowired private com.tutict.finalassignmentcloud.traffic.client.UserClient userClient;
    @Autowired private com.tutict.finalassignmentcloud.traffic.repository.OffenseInformationSearchRepository offenseIndex;

    @Autowired
    public AppealRecordService(AppealRecordMapper appealRecordMapper,
                               SysRequestHistoryMapper sysRequestHistoryMapper,
                               AppealRecordSearchRepository appealRecordSearchRepository,
                               BusinessEventPublisher businessEventPublisher) {
        this.appealRecordMapper = appealRecordMapper;
        this.sysRequestHistoryMapper = sysRequestHistoryMapper;
        this.appealRecordSearchRepository = appealRecordSearchRepository;
        this.businessEventPublisher = businessEventPublisher;
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE, allEntries = true)
    @WsAction(service = "AppealRecordService", action = "checkAndInsertIdempotency")
    public void checkAndInsertIdempotency(String idempotencyKey, AppealRecord appealRecord, String action) {
        Objects.requireNonNull(appealRecord, "Appeal record cannot be null");
        HistoryReserve.reserve(sysRequestHistoryMapper, idempotencyKey, "APPEAL_" + action.toUpperCase(),
                com.tutict.finalassignmentcloud.reliability.CommandFingerprint.of(action, appealRecord.getAppealId(),
                        appealRecord.getOffenseId(), appealRecord.getDriverId(), appealRecord.getAppellantName(),
                        appealRecord.getAppellantIdCard(), appealRecord.getAppellantContact(), appealRecord.getAppellantEmail(),
                        appealRecord.getAppellantAddress(), appealRecord.getAppealType(), appealRecord.getAppealReason(),
                        appealRecord.getEvidenceDescription(), appealRecord.getEvidenceUrls(), appealRecord.getRemarks(),
                        "create".equalsIgnoreCase(action) ? appealRecord.getAppealNumber() : null,
                        "create".equalsIgnoreCase(action) ? appealRecord.getAppealTime() : null));
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE, allEntries = true)
    public AppealRecord createAppeal(AppealRecord appealRecord) {
        return createAppeal(appealRecord, null);
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE, allEntries = true)
    public AppealRecord createAppeal(AppealRecord appealRecord, String key) {
        validateAppeal(appealRecord);
        var offense = bindOffenseOwner(appealRecord);
        appealRecord.setAppealId(null);
        appealRecord.setAcceptanceStatus("Pending"); appealRecord.setProcessStatus("Unprocessed");
        appealRecord.setAcceptanceHandler(null); appealRecord.setAcceptanceTime(null);
        appealRecord.setRejectionReason(null); appealRecord.setProcessHandler(null);
        appealRecord.setProcessTime(null); appealRecord.setProcessResult(null);
        appealRecord.setDeletedAt(null); appealRecord.setCreatedAt(LocalDateTime.now());
        appealRecord.setUpdatedAt(LocalDateTime.now());
        if (hasKey(key)) checkAndInsertIdempotency(key, appealRecord, "create");
        if ("Cancelled".equals(offense.getProcessStatus()) || "Appeal_Approved".equals(offense.getProcessStatus()))
            throw new com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException("Offense is closed for appeals");
        if (appealRecord.getAppealNumber() == null || appealRecord.getAppealNumber().isBlank())
            appealRecord.setAppealNumber("AP" + java.util.UUID.randomUUID().toString().replace("-", ""));
        if (appealRecord.getAppealTime() == null) appealRecord.setAppealTime(LocalDateTime.now());
        appealRecordMapper.insert(appealRecord);
        if (hasKey(key)) markHistorySuccess(key, appealRecord.getAppealId());
        syncLinkedOffenseStatus(appealRecord);
        syncIndexAfterCommit(appealRecord);
        return appealRecord;
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE, allEntries = true)
    public AppealRecord updateAppeal(AppealRecord patch) {
        return updateAppeal(patch, null);
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE, allEntries = true)
    public AppealRecord updateAppeal(AppealRecord patch, String key) {
        validateAppealId(patch.getAppealId());
        AppealRecord current = findCurrentById(patch.getAppealId());
        if (current == null) throw new IllegalStateException("Appeal not found");
        if (patch.getOffenseId() != null && !Objects.equals(patch.getOffenseId(), current.getOffenseId())
                || patch.getDriverId() != null && !Objects.equals(patch.getDriverId(), current.getDriverId()))
            throw new IllegalArgumentException("Appeal association cannot be changed");
        if (patch.getProcessStatus() != null && !Objects.equals(patch.getProcessStatus(), current.getProcessStatus()))
            throw new com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException("Use workflow to change appeal state");
        if (hasKey(key)) checkAndInsertIdempotency(key, patch, "update");
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<AppealRecord>()
                .eq("appeal_id", current.getAppealId());
        if (patch.getAppellantName() != null) { current.setAppellantName(patch.getAppellantName()); update.set("appellant_name", patch.getAppellantName()); }
        if (patch.getAppellantIdCard() != null) { current.setAppellantIdCard(patch.getAppellantIdCard()); update.set("appellant_id_card", patch.getAppellantIdCard()); }
        if (patch.getAppellantContact() != null) { current.setAppellantContact(patch.getAppellantContact()); update.set("appellant_contact", patch.getAppellantContact()); }
        if (patch.getAppellantEmail() != null) { current.setAppellantEmail(patch.getAppellantEmail()); update.set("appellant_email", patch.getAppellantEmail()); }
        if (patch.getAppellantAddress() != null) { current.setAppellantAddress(patch.getAppellantAddress()); update.set("appellant_address", patch.getAppellantAddress()); }
        if (patch.getAppealType() != null) { current.setAppealType(patch.getAppealType()); update.set("appeal_type", patch.getAppealType()); }
        if (patch.getAppealReason() != null) { current.setAppealReason(patch.getAppealReason()); update.set("appeal_reason", patch.getAppealReason()); }
        if (patch.getEvidenceDescription() != null) { current.setEvidenceDescription(patch.getEvidenceDescription()); update.set("evidence_description", patch.getEvidenceDescription()); }
        if (patch.getEvidenceUrls() != null) { current.setEvidenceUrls(patch.getEvidenceUrls()); update.set("evidence_urls", patch.getEvidenceUrls()); }
        if (patch.getRemarks() != null) { current.setRemarks(patch.getRemarks()); update.set("remarks", patch.getRemarks()); }
        current.setUpdatedAt(LocalDateTime.now()); update.set("updated_at", current.getUpdatedAt());
        if (appealRecordMapper.update(null, update) != 1) throw new IllegalStateException("Appeal no longer exists");
        if (hasKey(key)) markHistorySuccess(key, current.getAppealId());
        syncIndexAfterCommit(current);
        return current;
    }

    public AppealRecord findCurrentById(Long id) {
        return appealRecordMapper.selectOne(new QueryWrapper<AppealRecord>().eq("appeal_id", id).last("FOR UPDATE"));
    }

    private com.tutict.finalassignmentcloud.entity.OffenseRecord bindOffenseOwner(AppealRecord record) {
        var offense = offenseRecordMapper.selectOne(new QueryWrapper<com.tutict.finalassignmentcloud.entity.OffenseRecord>()
                .eq("offense_id", record.getOffenseId()).last("FOR UPDATE"));
        if (offense == null || offense.getDriverId() == null) throw new IllegalArgumentException("Offense has no driver");
        if (record.getDriverId() != null && !Objects.equals(record.getDriverId(), offense.getDriverId()))
            throw new org.springframework.security.access.AccessDeniedException("Offense does not belong to driver");
        record.setDriverId(offense.getDriverId());
        return offense;
    }

    private boolean hasKey(String key) { return key != null && !key.isBlank(); }

    public Page<AppealRecord> pageAppeals(int page, int size, Long offenseId, Long driverId, String status) {
        return pageAppeals(page, size, offenseId, driverId, status, null);
    }
    public Page<AppealRecord> pageAppeals(int page, int size, Long offenseId, Long driverId, String status, String search) {
        validatePagination(page, size);
        if (size > 1000) throw new IllegalArgumentException("Page size exceeds 1000");
        QueryWrapper<AppealRecord> query = new QueryWrapper<>();
        if (offenseId != null) query.eq("offense_id", offenseId);
        if (driverId != null) query.eq("driver_id", driverId);
        if (status != null && !status.isBlank()) query.eq("process_status", status);
        if (search != null && !search.isBlank()) query.and(q -> q.like("appeal_number", search.trim())
                .or().like("appellant_name", search.trim()).or().like("appeal_reason", search.trim()));
        query.orderByDesc("appeal_id");
        return appealRecordMapper.selectPage(new Page<>(page, size), query);
    }

    private void syncLinkedOffenseStatus(AppealRecord appeal) {
        if (appeal.getOffenseId() == null) return;
        var offense = offenseRecordMapper.selectOne(new QueryWrapper<com.tutict.finalassignmentcloud.entity.OffenseRecord>()
                .eq("offense_id", appeal.getOffenseId()).last("FOR UPDATE"));
        if (offense == null) throw new IllegalStateException("Linked offense no longer exists");
        String next = switch (appeal.getProcessStatus()) {
            case "Approved" -> "Appeal_Approved";
            case "Rejected" -> "Appeal_Rejected";
            case "Withdrawn" -> "Processed";
            default -> "Appealing";
        };
        String current = offense.getProcessStatus();
        if (Objects.equals(current, next)) return;
        if ("Cancelled".equals(current) || "Appeal_Approved".equals(current)
                || (!"Appealing".equals(next) && !"Appealing".equals(current))) {
            throw new com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException("Linked offense state conflicts");
        }
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<com.tutict.finalassignmentcloud.entity.OffenseRecord>()
                .eq("offense_id", appeal.getOffenseId()).set("process_status", next).set("updated_at", LocalDateTime.now());
        if (current == null) update.isNull("process_status"); else update.eq("process_status", current);
        if (offenseRecordMapper.update(null, update) != 1)
            throw new com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException("Linked offense changed");
        offense.setProcessStatus(next); offense.setUpdatedAt(LocalDateTime.now());
        AfterCommit.executeBestEffort(new TransactionSynchronization() {
            @Override public void afterCommit() {
                offenseIndex.save(com.tutict.finalassignmentcloud.entity.elastic.OffenseRecordDocument.fromEntity(offense));
                if (cacheManager != null) {
                    var cache = cacheManager.getCache("offenseRecordCache"); if (cache != null) cache.clear();
                }
            }
        });
    }

    /**
     * 供工作流调用的状态更新方法，只改 processStatus 字段
     */
    public AppealRecord updateProcessStatus(Long appealId, AppealProcessState newState) {
        return updateProcessStatus(appealId, newState, null);
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE, allEntries = true)
    public AppealRecord updateProcessStatus(Long appealId, AppealProcessState newState, String rejectionReason) {
        validateAppealId(appealId);
        AppealRecord existing = findCurrentById(appealId);
        if (existing == null) {
            throw new IllegalStateException("Appeal not found: " + appealId);
        }
        String previousStatus = existing.getProcessStatus();
        existing.setProcessStatus(newState != null ? newState.getCode() : existing.getProcessStatus());
        existing.setUpdatedAt(LocalDateTime.now());
        if (newState == AppealProcessState.REJECTED && StringUtils.hasText(rejectionReason)) {
            existing.setRejectionReason(rejectionReason.trim());
        }
        if (rejectionReason != null && rejectionReason.codePointCount(0, rejectionReason.length()) > 500)
            throw new IllegalArgumentException("Rejection reason exceeds 500 characters");
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<AppealRecord>()
                .eq("appeal_id", appealId).set("process_status", existing.getProcessStatus())
                .set("updated_at", existing.getUpdatedAt()).set("rejection_reason", existing.getRejectionReason());
        if (previousStatus == null) update.isNull("process_status"); else update.eq("process_status", previousStatus);
        if (appealRecordMapper.update(null, update) != 1)
            throw new com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException("Appeal changed concurrently");
        syncLinkedOffenseStatus(existing);
        syncIndexAfterCommit(existing);
        if (!Objects.equals(previousStatus, existing.getProcessStatus())) {
            publishAppealStatusChanged(existing);
        }
        return existing;
    }

    private void publishAppealStatusChanged(AppealRecord record) {
        AfterCommit.executeBestEffort(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sendAppealStatusChanged(record);
            }
        });
    }

    private void sendAppealStatusChanged(AppealRecord record) {
        String target = null;
        if (record.getDriverId() != null) {
            var driver = driverInformationMapper.selectById(record.getDriverId());
            if (driver != null && driver.getAuthUserId() != null) {
                try {
                    var owner = userClient.getById(driver.getAuthUserId());
                    target = owner == null ? null : owner.getUsername();
                } catch (feign.FeignException ex) {
                    log.log(Level.WARNING, "Appeal owner notification lookup failed", ex);
                    return;
                }
            }
        }
        if (!StringUtils.hasText(target)) {
            // 没有归属用户时广播会把申诉状态泄露给所有在线会话。
            log.warning(() -> String.format(
                    "Skip APPEAL_STATUS_CHANGED event without owner: appealId=%s", record.getAppealId()));
            return;
        }
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "APPEAL_STATUS_CHANGED");
        event.put("appealId", record.getAppealId());
        event.put("newStatus", record.getProcessStatus());
        event.put("updatedAt", record.getUpdatedAt() == null
                ? LocalDateTime.now().toString()
                : record.getUpdatedAt().toString());
        businessEventPublisher.publish(target, event);
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE, allEntries = true)
    public void deleteAppeal(Long appealId) {
        validateAppealId(appealId);
        int rows = appealRecordMapper.deleteById(appealId);
        if (rows == 0) {
            throw new IllegalStateException("Appeal not found: " + appealId);
        }
        AfterCommit.executeBestEffort(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                appealRecordSearchRepository.deleteById(appealId);
            }
        });
    }

    @Cacheable(cacheNames = CACHE, key = "#appealId", unless = "#result == null")
    public AppealRecord getAppealById(Long appealId) {
        validateAppealId(appealId);
        return appealRecordMapper.selectById(appealId);
    }

    @Cacheable(cacheNames = CACHE, key = "'offense:' + #offenseId + ':' + #page + ':' + #size", unless = "#result.isEmpty()")
    public List<AppealRecord> findByOffenseId(Long offenseId, int page, int size) {
        return pageAppeals(page, size, offenseId, null, null).getRecords();
    }

    @Cacheable(cacheNames = CACHE, key = "'driver:' + #driverId + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<AppealRecord> findByDriverId(Long driverId, int page, int size) {
        return pageAppeals(page, size, null, driverId, null).getRecords();
    }

    @Cacheable(cacheNames = CACHE, key = "'appealNumberPrefix:' + #appealNumber + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<AppealRecord> searchByAppealNumberPrefix(String appealNumber, int page, int size) {
        if (isBlank(appealNumber)) {
            return List.of();
        }
        validatePagination(page, size);
        List<AppealRecord> index = mapHits(appealRecordSearchRepository.searchByAppealNumberPrefix(appealNumber, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("appeal_number", appealNumber)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE, key = "'appealNumberFuzzy:' + #appealNumber + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<AppealRecord> searchByAppealNumberFuzzy(String appealNumber, int page, int size) {
        if (isBlank(appealNumber)) {
            return List.of();
        }
        validatePagination(page, size);
        List<AppealRecord> index = mapHits(appealRecordSearchRepository.searchByAppealNumberFuzzy(appealNumber, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.like("appeal_number", appealNumber)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE, key = "'appellantNamePrefix:' + #appellantName + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<AppealRecord> searchByAppellantNamePrefix(String appellantName, int page, int size) {
        if (isBlank(appellantName)) {
            return List.of();
        }
        validatePagination(page, size);
        List<AppealRecord> index = mapHits(appealRecordSearchRepository.searchByAppellantNamePrefix(appellantName, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("appellant_name", appellantName)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE, key = "'appellantNameFuzzy:' + #appellantName + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<AppealRecord> searchByAppellantNameFuzzy(String appellantName, int page, int size) {
        if (isBlank(appellantName)) {
            return List.of();
        }
        validatePagination(page, size);
        List<AppealRecord> index = mapHits(appealRecordSearchRepository.searchByAppellantNameFuzzy(appellantName, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.like("appellant_name", appellantName)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE, key = "'appellantIdCard:' + #appellantIdCard + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<AppealRecord> searchByAppellantIdCard(String appellantIdCard, int page, int size) {
        if (isBlank(appellantIdCard)) {
            return List.of();
        }
        validatePagination(page, size);
        List<AppealRecord> index = mapHits(appealRecordSearchRepository.searchByAppellantIdCard(appellantIdCard, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("appellant_id_card", appellantIdCard)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE, key = "'acceptanceStatus:' + #acceptanceStatus + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<AppealRecord> searchByAcceptanceStatus(String acceptanceStatus, int page, int size) {
        if (isBlank(acceptanceStatus)) {
            return List.of();
        }
        validatePagination(page, size);
        List<AppealRecord> index = mapHits(appealRecordSearchRepository.searchByAcceptanceStatus(acceptanceStatus, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("acceptance_status", acceptanceStatus)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE, key = "'processStatus:' + #processStatus + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<AppealRecord> searchByProcessStatus(String processStatus, int page, int size) {
        if (isBlank(processStatus)) {
            return List.of();
        }
        validatePagination(page, size);
        List<AppealRecord> index = mapHits(appealRecordSearchRepository.searchByProcessStatus(processStatus, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("process_status", processStatus)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE, key = "'appealTimeRange:' + #startTime + ':' + #endTime + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<AppealRecord> searchByAppealTimeRange(String startTime, String endTime, int page, int size) {
        validatePagination(page, size);
        LocalDateTime start = parseDateTime(startTime, "startTime");
        LocalDateTime end = parseDateTime(endTime, "endTime");
        if (start == null || end == null) {
            return List.of();
        }
        List<AppealRecord> index = mapHits(appealRecordSearchRepository.searchByAppealTimeRange(startTime, endTime, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.between("appeal_time", start, end)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE, key = "'acceptanceHandler:' + #acceptanceHandler + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<AppealRecord> searchByAcceptanceHandler(String acceptanceHandler, int page, int size) {
        if (isBlank(acceptanceHandler)) {
            return List.of();
        }
        validatePagination(page, size);
        List<AppealRecord> index = mapHits(appealRecordSearchRepository.searchByAcceptanceHandler(acceptanceHandler, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("acceptance_handler", acceptanceHandler)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    private SysRequestHistory buildHistory(String key) {
        SysRequestHistory history = new SysRequestHistory();
        history.setIdempotencyKey(key);
        history.setBusinessStatus("PROCESSING");
        history.setCreatedAt(LocalDateTime.now());
        history.setUpdatedAt(LocalDateTime.now());
        return history;
    }

    public boolean shouldSkipProcessing(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return false;
        }
        SysRequestHistory history = sysRequestHistoryMapper.selectByIdempotencyKey(idempotencyKey);
        return history != null && "SUCCESS".equalsIgnoreCase(history.getBusinessStatus());
    }

    public void markHistorySuccess(String idempotencyKey, Long appealId) {
        Long businessId = appealId;
        if (!HistoryReserve.markSuccess(sysRequestHistoryMapper, idempotencyKey, businessId)) {
            throw new IllegalStateException("Appeal ledger success marker lost");
        }
    }

    public void markHistoryFailure(String idempotencyKey, String reason) {
        log.log(Level.FINE, "Marking idempotency key {0} as failed: {1}", new Object[]{idempotencyKey, reason});
        if (!HistoryReserve.markFailure(sysRequestHistoryMapper, idempotencyKey)) {
            log.log(Level.WARNING, "Idempotency key {0} is not pending, failure marking skipped", idempotencyKey);
        }
    }

    private void syncIndexAfterCommit(AppealRecord appealRecord) {
        AfterCommit.executeBestEffort(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                AppealRecordDocument doc = AppealRecordDocument.fromEntity(appealRecord);
                if (doc != null) {
                    appealRecordSearchRepository.save(doc);
                }
            }
        });
    }

    private List<AppealRecord> fetchFromDatabase(QueryWrapper<AppealRecord> wrapper, int page, int size) {
        Page<AppealRecord> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        appealRecordMapper.selectPage(mpPage, wrapper);
        List<AppealRecord> records = mpPage.getRecords();
        records.stream()
                .map(AppealRecordDocument::fromEntity)
                .filter(Objects::nonNull)
                .forEach(appealRecordSearchRepository::save);
        return records;
    }

    private List<AppealRecord> mapHits(SearchHits<AppealRecordDocument> hits) {
        if (hits == null || !hits.hasSearchHits()) {
            return List.of();
        }
        return hits.getSearchHits().stream()
                .map(SearchHit::getContent)
                .map(AppealRecordDocument::toEntity)
                .collect(Collectors.toList());
    }

    private Pageable pageable(int page, int size) {
        return PageRequest.of(Math.max(page - 1, 0), Math.max(size, 1));
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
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

    private void validateAppeal(AppealRecord appealRecord) {
        if (appealRecord == null) {
            throw new IllegalArgumentException("Appeal record cannot be null");
        }
        if (appealRecord.getOffenseId() == null) {
            throw new IllegalArgumentException("Offense ID is required");
        }
        if (appealRecord.getAppealType() == null || appealRecord.getAppealType().isBlank()) {
            appealRecord.setAppealType("Other");
        }
        appealRecord.setAppealType(switch (appealRecord.getAppealType()) {
            case "其他" -> "Other"; case "信息错误" -> "Information_Error"; case "设备错误" -> "Equipment_Error";
            case "判断错误" -> "Judgment_Error"; case "不可抗力" -> "Force_Majeure"; default -> appealRecord.getAppealType();
        });
        if (!java.util.Set.of("Other","Information_Error","Equipment_Error","Judgment_Error","Force_Majeure")
                .contains(appealRecord.getAppealType())) throw new IllegalArgumentException("Invalid appeal type");
        if (appealRecord.getAcceptanceStatus() == null || appealRecord.getAcceptanceStatus().isBlank()) {
            appealRecord.setAcceptanceStatus("Pending");
        }
        if (appealRecord.getProcessStatus() == null || appealRecord.getProcessStatus().isBlank()) {
            appealRecord.setProcessStatus("Unprocessed");
        }
        if (appealRecord.getEvidenceUrls() != null && appealRecord.getEvidenceUrls().isBlank()) {
            appealRecord.setEvidenceUrls(null);
        }
    }

    private void validateAppealId(AppealRecord appealRecord) {
        validateAppeal(appealRecord);
        validateAppealId(appealRecord.getAppealId());
    }

    private void validateAppealId(Long appealId) {
        if (appealId == null || appealId <= 0) {
            throw new IllegalArgumentException("Invalid appeal ID: " + appealId);
        }
    }

    private void validateDriverId(Long driverId) {
        if (driverId == null || driverId <= 0) {
            throw new IllegalArgumentException("Invalid driver ID: " + driverId);
        }
    }

    }

