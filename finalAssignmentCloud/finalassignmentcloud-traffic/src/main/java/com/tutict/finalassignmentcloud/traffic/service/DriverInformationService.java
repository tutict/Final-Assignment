package com.tutict.finalassignmentcloud.traffic.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.tutict.finalassignmentcloud.common.transaction.AfterCommit;
import com.tutict.finalassignmentcloud.config.websocket.WsAction;
import com.tutict.finalassignmentcloud.entity.DriverInformation;
import com.tutict.finalassignmentcloud.entity.SysRequestHistory;
import com.tutict.finalassignmentcloud.entity.SysUser;
import com.tutict.finalassignmentcloud.dto.internal.InternalUserProfile;
import com.tutict.finalassignmentcloud.entity.elastic.DriverInformationDocument;
import com.tutict.finalassignmentcloud.reliability.HistoryReserve;
import com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException;
import com.tutict.finalassignmentcloud.traffic.client.UserClient;
import com.tutict.finalassignmentcloud.traffic.mapper.DriverInformationMapper;
import com.tutict.finalassignmentcloud.traffic.mapper.SysRequestHistoryMapper;
import com.tutict.finalassignmentcloud.traffic.repository.DriverInformationSearchRepository;
import feign.FeignException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import com.tutict.finalassignmentcloud.reliability.LedgerFingerprint;

@Service
public class DriverInformationService {

    private static final Logger log = Logger.getLogger(DriverInformationService.class.getName());
    private static final String CACHE_NAME = "driverCache";

    private final DriverInformationMapper driverInformationMapper;
    private final UserClient userClient;
    private final SysRequestHistoryMapper sysRequestHistoryMapper;
    private final DriverInformationSearchRepository driverInformationSearchRepository;

    @Autowired
    public DriverInformationService(DriverInformationMapper driverInformationMapper,
                                    UserClient userClient,
                                    SysRequestHistoryMapper sysRequestHistoryMapper,
                                    DriverInformationSearchRepository driverInformationSearchRepository) {
        this.driverInformationMapper = driverInformationMapper;
        this.userClient = userClient;
        this.sysRequestHistoryMapper = sysRequestHistoryMapper;
        this.driverInformationSearchRepository = driverInformationSearchRepository;
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    @WsAction(service = "DriverInformationService", action = "checkAndInsertIdempotency")
    public void checkAndInsertIdempotency(String idempotencyKey, DriverInformation driverInformation, String action) {
        HistoryReserve.reserve(sysRequestHistoryMapper, idempotencyKey, "DRIVER_" + action.toUpperCase(),
                com.tutict.finalassignmentcloud.reliability.CommandFingerprint.of(action, driverInformation.getDriverId(),
                        driverInformation.getAuthUserId(), driverInformation.getName(), driverInformation.getIdCardNumber(),
                        driverInformation.getContactNumber(), driverInformation.getEmail(), driverInformation.getAddress(),
                        driverInformation.getDriverLicenseNumber(), driverInformation.getLicenseType(),
                        driverInformation.getBirthdate(), driverInformation.getFirstLicenseDate(),
                        driverInformation.getIssueDate(), driverInformation.getExpiryDate(),
                        driverInformation.getCurrentPoints(), driverInformation.getTotalDeductedPoints(),
                        driverInformation.getGender(), driverInformation.getIssuingAuthority(), driverInformation.getStatus(), driverInformation.getRemarks()));
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public DriverInformation createDriver(DriverInformation driverInformation) {
        validateDriver(driverInformation);
        log.log(Level.INFO, "Creating driver: {0}", driverInformation);
        driverInformationMapper.insert(driverInformation);
        syncToIndexAfterCommit(driverInformation);
        return driverInformation;
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    @WsAction(service = "DriverInformationService", action = "updateDriver")
    @jakarta.annotation.security.RolesAllowed({"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public DriverInformation updateDriver(DriverInformation patch) {
        return updateDriverCommand(patch, false, null, null);
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public DriverInformation updateDriverCommand(DriverInformation patch, boolean own, Long ownerId, String key) {
        validateDriverId(patch);
        DriverInformation current = driverInformationMapper.selectOne(
                new QueryWrapper<DriverInformation>().eq("driver_id", patch.getDriverId()).last("FOR UPDATE"));
        if (current == null) throw new IllegalStateException("Driver not found");
        if (own && !Objects.equals(ownerId, current.getAuthUserId()))
            throw new org.springframework.security.access.AccessDeniedException("Forbidden");
        DriverInformation effective = own ? ownPatch(patch) : patch;
        effective.setDriverId(current.getDriverId());
        if (key != null && !key.isBlank()) checkAndInsertIdempotency(key, effective, "update");
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<DriverInformation>()
                .eq("driver_id", current.getDriverId());
        mergeDriver(current, effective, update);
        current.setUpdatedAt(LocalDateTime.now());
        update.set("updated_at", current.getUpdatedAt());
        if (driverInformationMapper.update(null, update) != 1) throw new IllegalStateException("Driver no longer exists");
        syncLinkedUserProfile(current, effective);
        syncToIndexAfterCommit(current);
        if (key != null && !key.isBlank()) markHistorySuccess(key, current.getDriverId());
        return current;
    }

    private DriverInformation ownPatch(DriverInformation patch) {
        DriverInformation allowed = new DriverInformation();
        allowed.setName(patch.getName()); allowed.setContactNumber(patch.getContactNumber());
        allowed.setEmail(patch.getEmail()); allowed.setAddress(patch.getAddress()); allowed.setRemarks(patch.getRemarks());
        return allowed;
    }

    private void mergeDriver(DriverInformation current, DriverInformation patch,
                            com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<DriverInformation> update) {
        if (patch.getName() != null) { current.setName(patch.getName()); update.set("name", patch.getName()); }
        if (patch.getIdCardNumber() != null) { current.setIdCardNumber(patch.getIdCardNumber()); update.set("id_card_number", patch.getIdCardNumber()); }
        if (patch.getGender() != null) { current.setGender(patch.getGender()); update.set("gender", patch.getGender()); }
        if (patch.getBirthdate() != null) { current.setBirthdate(patch.getBirthdate()); update.set("birthdate", patch.getBirthdate()); }
        if (patch.getContactNumber() != null) { current.setContactNumber(patch.getContactNumber()); update.set("contact_number", patch.getContactNumber()); }
        if (patch.getEmail() != null) { current.setEmail(patch.getEmail()); update.set("email", patch.getEmail()); }
        if (patch.getAddress() != null) { current.setAddress(patch.getAddress()); update.set("address", patch.getAddress()); }
        if (patch.getDriverLicenseNumber() != null) { current.setDriverLicenseNumber(patch.getDriverLicenseNumber()); update.set("driver_license_number", patch.getDriverLicenseNumber()); }
        if (patch.getLicenseType() != null) { current.setLicenseType(patch.getLicenseType()); update.set("license_type", patch.getLicenseType()); }
        if (patch.getFirstLicenseDate() != null) { current.setFirstLicenseDate(patch.getFirstLicenseDate()); update.set("first_license_date", patch.getFirstLicenseDate()); }
        if (patch.getIssueDate() != null) { current.setIssueDate(patch.getIssueDate()); update.set("issue_date", patch.getIssueDate()); }
        if (patch.getExpiryDate() != null) { current.setExpiryDate(patch.getExpiryDate()); update.set("expiry_date", patch.getExpiryDate()); }
        if (patch.getIssuingAuthority() != null) { current.setIssuingAuthority(patch.getIssuingAuthority()); update.set("issuing_authority", patch.getIssuingAuthority()); }
        if (patch.getCurrentPoints() != null) { current.setCurrentPoints(patch.getCurrentPoints()); update.set("current_points", patch.getCurrentPoints()); }
        if (patch.getTotalDeductedPoints() != null) { current.setTotalDeductedPoints(patch.getTotalDeductedPoints()); update.set("total_deducted_points", patch.getTotalDeductedPoints()); }
        if (patch.getStatus() != null) { current.setStatus(patch.getStatus()); update.set("status", patch.getStatus()); }
        if (patch.getRemarks() != null) { current.setRemarks(patch.getRemarks()); update.set("remarks", patch.getRemarks()); }
        if (patch.getAuthUserId() != null && !Objects.equals(patch.getAuthUserId(), current.getAuthUserId()))
            throw new IllegalArgumentException("Account association cannot be changed by profile editing");
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    @WsAction(service = "DriverInformationService", action = "deleteDriver")
    public void deleteDriver(Long driverId) {
        validateDriverId(driverId);
        int rows = driverInformationMapper.deleteById(driverId);
        if (rows == 0) {
            throw new IllegalStateException("Driver not found: " + driverId);
        }
        AfterCommit.executeBestEffort(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                driverInformationSearchRepository.deleteById(driverId);
            }
        });
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "#driverId", unless = "#result == null")
    @WsAction(service = "DriverInformationService", action = "getDriverById")
    public DriverInformation getDriverById(Long driverId) {
        validateDriverId(driverId);
        return driverInformationSearchRepository.findById(driverId)
                .map(DriverInformationDocument::toEntity)
                .orElseGet(() -> {
                    DriverInformation dbEntity = driverInformationMapper.selectById(driverId);
                    if (dbEntity != null) {
                        driverInformationSearchRepository.save(DriverInformationDocument.fromEntity(dbEntity));
                    }
                    return dbEntity;
                });
    }

    public DriverInformation findLinkedDriver(SysUser user) {
        if (user == null) {
            return null;
        }

        // Self-reported contact details cannot establish ownership of historical records.
        return findByAuthUserId(user.getUserId());
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public DriverInformation findOrCreateLinkedDriver(SysUser user) {
        if (user == null || user.getUserId() == null) {
            throw new IllegalArgumentException("User is required to link driver profile");
        }
        DriverInformation linked = findLinkedDriver(user);
        if (linked != null) {
            return linked;
        }

        DriverInformation driver = new DriverInformation();
        driver.setAuthUserId(user.getUserId());
        driver.setName(resolveDriverName(user));
        driver.setIdCardNumber(trimToNull(user.getIdCardNumber()));
        driver.setContactNumber(trimToNull(user.getContactNumber()));
        driver.setEmail(trimToNull(user.getEmail()));
        driver.setCurrentPoints(12);
        driver.setTotalDeductedPoints(0);
        driver.setStatus("Active");
        driver.setCreatedAt(LocalDateTime.now());
        driver.setUpdatedAt(LocalDateTime.now());
        driver.setCreatedBy("AuthWsService");
        try {
            driverInformationMapper.insert(driver);
        } catch (DuplicateKeyException ex) {
            DriverInformation concurrent = driverInformationMapper.selectOne(new QueryWrapper<DriverInformation>()
                    .eq("auth_user_id", user.getUserId()).last("FOR UPDATE"));
            if (concurrent != null) {
                return concurrent;
            }
            throw ex;
        }
        syncToIndexAfterCommit(driver);
        return driver;
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'all'", unless = "#result == null || #result.isEmpty()")
    @WsAction(service = "DriverInformationService", action = "getAllDrivers")
    public List<DriverInformation> getAllDrivers() {
        List<DriverInformation> fromIndex = StreamSupport.stream(
                        driverInformationSearchRepository.findAll().spliterator(), false)
                .map(DriverInformationDocument::toEntity)
                .collect(Collectors.toList());
        if (!fromIndex.isEmpty()) {
            return fromIndex;
        }
        List<DriverInformation> db = driverInformationMapper.selectList(null);
        db.stream()
                .map(DriverInformationDocument::fromEntity)
                .filter(Objects::nonNull)
                .forEach(driverInformationSearchRepository::save);
        return db;
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'idCard:' + #query + ':' + #page + ':' + #size")
    @WsAction(service = "DriverInformationService", action = "searchByIdCardNumber")
    public List<DriverInformation> searchByIdCardNumber(String query, int page, int size) {
        return aggregatedSearch(query, page, size,
                q -> driverInformationSearchRepository.searchByIdCardNumber(q, pageable(page, size)),
                q -> driverInformationSearchRepository.searchByIdCardNumberFuzzy(q, pageable(page, size)),
                DriverInformationDocument::getIdCardNumber);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'license:' + #query + ':' + #page + ':' + #size")
    @WsAction(service = "DriverInformationService", action = "searchByDriverLicenseNumber")
    public List<DriverInformation> searchByDriverLicenseNumber(String query, int page, int size) {
        return aggregatedSearch(query, page, size,
                q -> driverInformationSearchRepository.searchByDriverLicenseNumber(q, pageable(page, size)),
                q -> driverInformationSearchRepository.searchByDriverLicenseNumberFuzzy(q, pageable(page, size)),
                DriverInformationDocument::getDriverLicenseNumber);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'name:' + #query + ':' + #page + ':' + #size")
    @WsAction(service = "DriverInformationService", action = "searchByName")
    public List<DriverInformation> searchByName(String query, int page, int size) {
        return aggregatedSearch(query, page, size,
                q -> driverInformationSearchRepository.searchByNamePrefix(q, pageable(page, size)),
                q -> driverInformationSearchRepository.searchByNameFuzzy(q, pageable(page, size)),
                DriverInformationDocument::getName);
    }

    private List<DriverInformation> aggregatedSearch(String query,
                                                     int page,
                                                     int size,
                                                     FunctionWithException<String, SearchHits<DriverInformationDocument>> prefixQuery,
                                                     FunctionWithException<String, SearchHits<DriverInformationDocument>> fuzzyQuery,
                                                     FunctionWithException<DriverInformationDocument, String> fieldSelector) {
        validatePagination(page, size);
        if (query == null || query.trim().isEmpty()) {
            return List.of();
        }

        Set<DriverInformation> buffer = new HashSet<>();
        searchAndCollect(query, prefixQuery, fieldSelector, buffer);
        if (buffer.size() < size) {
            searchAndCollect(query, fuzzyQuery, fieldSelector, buffer);
        }
        return buffer.stream()
                .skip((long) (page - 1) * size)
                .limit(size)
                .collect(Collectors.toList());
    }

    public boolean shouldSkipProcessing(String idempotencyKey) {
        SysRequestHistory history = sysRequestHistoryMapper.selectByIdempotencyKey(idempotencyKey);
        return history != null
                && "SUCCESS".equalsIgnoreCase(history.getBusinessStatus())
                && "DONE".equalsIgnoreCase(history.getRequestParams());
    }

    public void markHistorySuccess(String idempotencyKey, Long driverId) {
        Long businessId = driverId;
        if (!HistoryReserve.markSuccess(sysRequestHistoryMapper, idempotencyKey, businessId)) {
            throw new IllegalStateException("Driver ledger success marker lost");
        }
    }

    public void markHistoryFailure(String idempotencyKey, String reason) {
        log.log(Level.FINE, "Marking idempotency key {0} as failed: {1}", new Object[]{idempotencyKey, reason});
        if (!HistoryReserve.markFailure(sysRequestHistoryMapper, idempotencyKey)) {
            log.log(Level.WARNING, "Idempotency key {0} is not pending, failure marking skipped", idempotencyKey);
        }
    }

    private void searchAndCollect(String query,
                                  FunctionWithException<String, SearchHits<DriverInformationDocument>> executor,
                                  FunctionWithException<DriverInformationDocument, String> fieldSelector,
                                  Set<DriverInformation> sink) {
        try {
            SearchHits<DriverInformationDocument> hits = executor.apply(query);
            if (hits == null || !hits.hasSearchHits()) {
                return;
            }
            for (SearchHit<DriverInformationDocument> hit : hits) {
                DriverInformationDocument doc = hit.getContent();
                if (fieldSelector.apply(doc) != null) {
                    sink.add(doc.toEntity());
                }
            }
        } catch (Exception e) {
            log.log(Level.WARNING, "Error executing driver search", e);
        }
    }

    private Pageable pageable(int page, int size) {
        return PageRequest.of(Math.max(page - 1, 0), Math.max(size, 1));
    }

    private void syncToIndexAfterCommit(DriverInformation driverInformation) {
        AfterCommit.executeBestEffort(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                DriverInformationDocument doc = DriverInformationDocument.fromEntity(driverInformation);
                if (doc != null) {
                    driverInformationSearchRepository.save(doc);
                }
            }
        });
    }

    

    private DriverInformation findByAuthUserId(Long authUserId) {
        if (authUserId == null || authUserId <= 0) {
            return null;
        }
        QueryWrapper<DriverInformation> wrapper = new QueryWrapper<>();
        wrapper.eq("auth_user_id", authUserId)
                .isNull("deleted_at")
                .last("LIMIT 1");
        return driverInformationMapper.selectOne(wrapper);
    }

    private void syncLinkedUserProfile(DriverInformation driver, DriverInformation patch) {
        if (driver.getAuthUserId() == null) return;
        SysUser userPatch = new SysUser(); userPatch.setUserId(driver.getAuthUserId());
        userPatch.setRealName(patch.getName()); userPatch.setIdCardNumber(patch.getIdCardNumber());
        userPatch.setContactNumber(patch.getContactNumber()); userPatch.setEmail(patch.getEmail());
        if (userPatch.getRealName() == null && userPatch.getIdCardNumber() == null
                && userPatch.getContactNumber() == null && userPatch.getEmail() == null) return;
        try {
            userClient.update(driver.getAuthUserId(), InternalUserProfile.fromEntity(userPatch));
        } catch (FeignException ex) {
            throw new com.tutict.finalassignmentcloud.exception.DependencyUnavailableException(
                    "Linked user profile update failed", ex);
        }
    }

    private String resolveDriverName(SysUser user) {
        if (user == null) {
            return "Driver";
        }
        if (StringUtils.hasText(user.getRealName())) {
            return user.getRealName().trim();
        }
        if (StringUtils.hasText(user.getUsername())) {
            return user.getUsername().trim();
        }
        return "Driver";
    }

    private String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }

    private void validateDriver(DriverInformation driverInformation) {
        if (driverInformation == null) {
            throw new IllegalArgumentException("Driver information cannot be null");
        }
    }

    private void validateDriverId(DriverInformation driverInformation) {
        validateDriver(driverInformation);
        validateDriverId(driverInformation.getDriverId());
    }

    private void validateDriverId(Long driverId) {
        if (driverId == null || driverId <= 0) {
            throw new IllegalArgumentException("Invalid driver ID: " + driverId);
        }
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    
    @FunctionalInterface
    private interface FunctionWithException<T, R> {
        R apply(T t) throws Exception;
    }
}
