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
                LedgerFingerprint.fingerprint(appealRecord.getOffenseId() + "|" + appealRecord.getDriverId() + "|"
                        + appealRecord.getAppealReason() + "|" + appealRecord.getAcceptanceStatus()));
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE, allEntries = true)
    public AppealRecord createAppeal(AppealRecord appealRecord) {
        validateAppeal(appealRecord);
        appealRecordMapper.insert(appealRecord);
        syncIndexAfterCommit(appealRecord);

        return appealRecord;
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE, allEntries = true)
    public AppealRecord updateAppeal(AppealRecord appealRecord) {
        validateAppealId(appealRecord);
        int rows = appealRecordMapper.updateById(appealRecord);
        if (rows == 0) {
            throw new IllegalStateException("Appeal not found: " + appealRecord.getAppealId());
        }
        syncIndexAfterCommit(appealRecord);
        return appealRecord;
    }

    /**
     * 供工作流调用的状态更新方法，只改 processStatus 字段
     */
    public AppealRecord updateProcessStatus(Long appealId, AppealProcessState newState) {
        return updateProcessStatus(appealId, newState, null);
    }

    public AppealRecord updateProcessStatus(Long appealId, AppealProcessState newState, String rejectionReason) {
        validateAppealId(appealId);
        AppealRecord existing = appealRecordMapper.selectById(appealId);
        if (existing == null) {
            throw new IllegalStateException("Appeal not found: " + appealId);
        }
        String previousStatus = existing.getProcessStatus();
        existing.setProcessStatus(newState != null ? newState.getCode() : existing.getProcessStatus());
        existing.setUpdatedAt(LocalDateTime.now());
        if (newState == AppealProcessState.REJECTED && StringUtils.hasText(rejectionReason)) {
            existing.setRejectionReason(rejectionReason.trim());
        }
        appealRecordMapper.updateById(existing);
        syncIndexAfterCommit(existing);
        if (!Objects.equals(previousStatus, existing.getProcessStatus())) {
            publishAppealStatusChanged(existing);
        }
        return existing;
    }

    private void publishAppealStatusChanged(AppealRecord record) {
        AfterCommit.execute(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sendAppealStatusChanged(record);
            }
        });
    }

    private void sendAppealStatusChanged(AppealRecord record) {
        String target = record.getCreatedBy();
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
        AfterCommit.execute(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                appealRecordSearchRepository.deleteById(appealId);
            }
        });
    }

    @Cacheable(cacheNames = CACHE, key = "#appealId", unless = "#result == null")
    public AppealRecord getAppealById(Long appealId) {
        validateAppealId(appealId);
        return appealRecordSearchRepository.findById(appealId)
                .map(AppealRecordDocument::toEntity)
                .orElseGet(() -> {
                    AppealRecord entity = appealRecordMapper.selectById(appealId);
                    if (entity != null) {
                        appealRecordSearchRepository.save(AppealRecordDocument.fromEntity(entity));
                    }
                    return entity;
                });
    }

    @Cacheable(cacheNames = CACHE, key = "'offense:' + #offenseId", unless = "#result.isEmpty()")
    public List<AppealRecord> findByOffenseId(Long offenseId, int page, int size) {
        validatePagination(page, size);
        List<AppealRecord> index = mapHits(appealRecordSearchRepository.findByOffenseId(offenseId, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("offense_id", offenseId)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE, key = "'driver:' + #driverId + ':' + #page + ':' + #size", unless = "#result == null || #result.isEmpty()")
    public List<AppealRecord> findByDriverId(Long driverId, int page, int size) {
        validateDriverId(driverId);
        validatePagination(page, size);
        List<AppealRecord> index = mapHits(appealRecordSearchRepository.findByDriverId(driverId, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("driver_id", driverId)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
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
            log.log(Level.WARNING, "Idempotency key {0} is not pending, success marking skipped", idempotencyKey);
        }
    }

    public void markHistoryFailure(String idempotencyKey, String reason) {
        log.log(Level.FINE, "Marking idempotency key {0} as failed: {1}", new Object[]{idempotencyKey, reason});
        if (!HistoryReserve.markFailure(sysRequestHistoryMapper, idempotencyKey)) {
            log.log(Level.WARNING, "Idempotency key {0} is not pending, failure marking skipped", idempotencyKey);
        }
    }

    private void syncIndexAfterCommit(AppealRecord appealRecord) {
        AfterCommit.execute(new TransactionSynchronization() {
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
        if (appealRecord.getAppealNumber() == null || appealRecord.getAppealNumber().isBlank()) {
            appealRecord.setAppealNumber("AP" + java.util.UUID.randomUUID().toString().replace("-", ""));
        }
        if (appealRecord.getAppealType() == null || appealRecord.getAppealType().isBlank()) {
            appealRecord.setAppealType("Other");
        }
        if (appealRecord.getAcceptanceStatus() == null || appealRecord.getAcceptanceStatus().isBlank()) {
            appealRecord.setAcceptanceStatus("Pending");
        }
        if (appealRecord.getProcessStatus() == null || appealRecord.getProcessStatus().isBlank()) {
            appealRecord.setProcessStatus("Unprocessed");
        }
        if (appealRecord.getAppealTime() == null) {
            appealRecord.setAppealTime(java.time.LocalDateTime.now());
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

