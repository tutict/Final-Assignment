package com.tutict.finalassignmentcloud.user.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.tutict.finalassignmentcloud.common.transaction.AfterCommit;
import com.tutict.finalassignmentcloud.config.websocket.WsAction;
import com.tutict.finalassignmentcloud.entity.SysRequestHistory;
import com.tutict.finalassignmentcloud.entity.SysUser;
import com.tutict.finalassignmentcloud.entity.elastic.SysUserDocument;
import com.tutict.finalassignmentcloud.reliability.HistoryReserve;
import com.tutict.finalassignmentcloud.user.mapper.SysRequestHistoryMapper;
import com.tutict.finalassignmentcloud.user.mapper.SysUserMapper;
import com.tutict.finalassignmentcloud.user.repository.SysUserSearchRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import com.tutict.finalassignmentcloud.reliability.LedgerFingerprint;

@Service
public class SysUserService {

    private static final Logger LOG = Logger.getLogger(SysUserService.class.getName());
    private static final String CACHE_NAME = "sysUserCache";
    private static final int MAX_AUTOCOMPLETE_SUGGESTIONS = 50;
    private static final Pattern BCRYPT_PATTERN =
            Pattern.compile("\\A\\$2[aby]\\$\\d{2}\\$[./A-Za-z0-9]{53}\\z");

    private final SysUserMapper sysUserMapper;
    private final SysRequestHistoryMapper sysRequestHistoryMapper;
    private final SysUserSearchRepository sysUserSearchRepository;
    private final PasswordEncoder passwordEncoder;

    @Autowired
    public SysUserService(SysUserMapper sysUserMapper,
                          SysRequestHistoryMapper sysRequestHistoryMapper,
                          SysUserSearchRepository sysUserSearchRepository,
                          PasswordEncoder passwordEncoder) {
        this.sysUserMapper = sysUserMapper;
        this.sysRequestHistoryMapper = sysRequestHistoryMapper;
        this.sysUserSearchRepository = sysUserSearchRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    @WsAction(service = "SysUserService", action = "checkAndInsertIdempotency")
    public void checkAndInsertIdempotency(String idempotencyKey, SysUser sysUser, String action) {
        Objects.requireNonNull(sysUser, "SysUser must not be null");
        // 只预留 PROCESSING，SUCCESS 必须等业务落库后由 markHistorySuccess 写入。
        HistoryReserve.reserve(sysRequestHistoryMapper, idempotencyKey, "SYS_USER_" + action.toUpperCase(),
                LedgerFingerprint.fingerprint(userFingerprint(sysUser, action)));
    }

    private String userFingerprint(SysUser user, String action) {
        return com.tutict.finalassignmentcloud.reliability.CommandFingerprint.of(action, user.getUserId(),
                user.getUsername(), user.getPassword(), user.getRealName(), user.getIdCardNumber(),
                user.getContactNumber(), user.getEmail(), user.getGender(), user.getStatus(),
                user.getDepartment(), user.getPosition(), user.getEmployeeNumber(), user.getAccountExpiryDate(),
                user.getRemarks());
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public SysUser createSysUser(SysUser sysUser) {
        validateSysUser(sysUser);
        com.tutict.finalassignmentcloud.config.security.PasswordRules.requireNew(sysUser.getPassword());
        sysUser.setPassword(passwordEncoder.encode(sysUser.getPassword()));
        sysUser.setSalt(null);
        sysUserMapper.insert(sysUser);
        syncToIndexAfterCommit(sysUser);
        return sysUser;
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public SysUser createInternalUser(SysUser user) {
        validateSysUser(user);
        if (!BCRYPT_PATTERN.matcher(user.getPassword()).matches())
            throw new IllegalArgumentException("Internal credential must be BCrypt encoded");
        sysUserMapper.insert(user);
        syncToIndexAfterCommit(user);
        return user;
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public SysUser updateSysUser(SysUser sysUser) {
        if (sysUser == null) {
            throw new IllegalArgumentException("SysUser must not be null");
        }
        requirePositive(sysUser.getUserId());
        SysUser existing = sysUserMapper.selectById(sysUser.getUserId());
        if (existing == null) {
            throw new IllegalStateException("SysUser not found for id=" + sysUser.getUserId());
        }
        if (sysUser.getPassword() != null && !sysUser.getPassword().isBlank()) {
            com.tutict.finalassignmentcloud.config.security.PasswordRules.requireNew(sysUser.getPassword());
            sysUser.setPassword(passwordEncoder.encode(sysUser.getPassword()));
            sysUser.setSalt(null);
            sysUser.setPasswordUpdateTime(LocalDateTime.now());
        }
        mergeForUpdate(existing, sysUser);
        validateSysUser(existing);
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<SysUser>().eq("user_id", existing.getUserId());
        writeUserPatch(update, sysUser);
        update.set("updated_at", LocalDateTime.now());
        if (sysUser.getPassword() != null && !sysUser.getPassword().isBlank()) {
            existing.setSalt(null); existing.setPasswordUpdateTime(sysUser.getPasswordUpdateTime());
            update.set("salt", null).set("password_update_time", existing.getPasswordUpdateTime());
        }
        int rows = sysUserMapper.update(null, update);
        if (rows == 0) {
            throw new IllegalStateException("SysUser not found for id=" + sysUser.getUserId());
        }
        syncToIndexAfterCommit(existing);
        return existing;
    }


    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public SysUser updateOwnProfile(String username, SysUser patch) {
        SysUser existing = requireByUsername(username);
        if (patch != null) {
            if (!isBlank(patch.getRealName())) {
                existing.setRealName(patch.getRealName().trim());
            }
            if (!isBlank(patch.getEmail())) {
                existing.setEmail(patch.getEmail().trim());
            }
            if (isUsableContactNumber(patch.getContactNumber())) {
                existing.setContactNumber(patch.getContactNumber().trim());
            }
            if (!isBlank(patch.getGender())) {
                existing.setGender(patch.getGender().trim());
            }
            if (patch.getRemarks() != null && !patch.getRemarks().isBlank()) {
                existing.setRemarks(patch.getRemarks());
            }
        }
        existing.setUpdatedAt(LocalDateTime.now());
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<SysUser>()
                .eq("user_id", existing.getUserId()).set("updated_at", existing.getUpdatedAt());
        if (patch != null) {
            if (!isBlank(patch.getRealName())) update.set("real_name", existing.getRealName());
            if (!isBlank(patch.getEmail())) update.set("email", existing.getEmail());
            if (isUsableContactNumber(patch.getContactNumber())) update.set("contact_number", existing.getContactNumber());
            if (!isBlank(patch.getGender())) update.set("gender", existing.getGender());
            if (patch.getRemarks() != null && !patch.getRemarks().isBlank()) update.set("remarks", existing.getRemarks());
        }
        if (sysUserMapper.update(null, update) != 1) throw new IllegalStateException("User no longer exists");
        syncToIndexAfterCommit(existing);
        return existing;
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public void updateOwnPassword(String username, String rawPassword) {
        com.tutict.finalassignmentcloud.config.security.PasswordRules.requireNew(rawPassword);
        String password = rawPassword;
        SysUser existing = requireByUsername(username);
        existing.setPassword(passwordEncoder.encode(password));
        existing.setSalt(null);
        existing.setPasswordUpdateTime(LocalDateTime.now());
        existing.setUpdatedAt(LocalDateTime.now());
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<SysUser>()
                .eq("user_id", existing.getUserId()).set("password", existing.getPassword())
                .set("salt", null).set("password_update_time", existing.getPasswordUpdateTime())
                .set("updated_at", existing.getUpdatedAt());
        if (sysUserMapper.update(null, update) != 1) throw new IllegalStateException("User no longer exists");
        syncToIndexAfterCommit(existing);
    }

    private SysUser requireByUsername(String username) {
        SysUser existing = findByUsername(username);
        if (existing == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        return existing;
    }

    private boolean isUsableContactNumber(String value) {
        return !isBlank(value) && !value.contains("*");
    }

    @Transactional
    @CacheEvict(cacheNames = CACHE_NAME, allEntries = true)
    public void deleteSysUser(Long userId) {
        requirePositive(userId);
        int rows = sysUserMapper.deleteById(userId);
        if (rows == 0) {
            throw new IllegalStateException("SysUser not found for id=" + userId);
        }
        AfterCommit.execute(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sysUserSearchRepository.deleteById(userId);
            }
        });
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = CACHE_NAME, key = "#userId", unless = "#result == null")
    public SysUser findById(Long userId) {
        requirePositive(userId);
        return sysUserSearchRepository.findById(userId)
                .map(SysUserDocument::toEntity)
                .orElseGet(() -> {
                    SysUser entity = sysUserMapper.selectById(userId);
                    if (entity != null) {
                        sysUserSearchRepository.save(SysUserDocument.fromEntity(entity));
                    }
                    return entity;
                });
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = CACHE_NAME, key = "'all'", unless = "#result == null || #result.isEmpty()")
    public List<SysUser> findAll() {
        List<SysUser> fromIndex = StreamSupport.stream(
                        sysUserSearchRepository.findAll().spliterator(), false)
                .map(SysUserDocument::toEntity)
                .collect(Collectors.toList());
        if (!fromIndex.isEmpty()) {
            return fromIndex;
        }
        List<SysUser> fromDb = sysUserMapper.selectList(null);
        syncBatchToIndexAfterCommit(fromDb);
        return fromDb;
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'usernamePrefix:' + #username + ':' + #page + ':' + #size",
            unless = "#result == null || #result.isEmpty()")
    public List<SysUser> searchByUsernamePrefix(String username, int page, int size) {
        if (isBlank(username)) {
            return List.of();
        }
        validatePagination(page, size);
        List<SysUser> index = mapHits(sysUserSearchRepository.searchByUsernamePrefix(username, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.likeRight("username", username);
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'usernameFuzzy:' + #username + ':' + #page + ':' + #size",
            unless = "#result == null || #result.isEmpty()")
    public List<SysUser> searchByUsernameFuzzy(String username, int page, int size) {
        if (isBlank(username)) {
            return List.of();
        }
        validatePagination(page, size);
        List<SysUser> index = mapHits(sysUserSearchRepository.searchByUsernameFuzzy(username, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.like("username", username);
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'usernameAutocomplete:' + #prefix + ':' + #maxSuggestions",
            unless = "#result == null || #result.isEmpty()")
    public List<String> getUsernameAutocompleteSuggestions(String prefix, int maxSuggestions) {
        if (isBlank(prefix)) {
            return List.of();
        }
        int limit = Math.min(Math.max(maxSuggestions, 1), MAX_AUTOCOMPLETE_SUGGESTIONS);
        List<SysUser> index = mapHits(sysUserSearchRepository.searchByUsernamePrefix(prefix, PageRequest.of(0, limit)));
        if (index.isEmpty()) {
            QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
            wrapper.select("username")
                    .likeRight("username", prefix)
                    .last("LIMIT " + limit);
            index = sysUserMapper.selectList(wrapper);
        }
        return index.stream()
                .map(SysUser::getUsername)
                .filter(Objects::nonNull)
                .filter(username -> !username.isBlank())
                .distinct()
                .limit(limit)
                .collect(Collectors.toList());
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'realNamePrefix:' + #realName + ':' + #page + ':' + #size",
            unless = "#result == null || #result.isEmpty()")
    public List<SysUser> searchByRealNamePrefix(String realName, int page, int size) {
        if (isBlank(realName)) {
            return List.of();
        }
        validatePagination(page, size);
        List<SysUser> index = mapHits(sysUserSearchRepository.searchByRealNamePrefix(realName, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.likeRight("real_name", realName);
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'realNameFuzzy:' + #realName + ':' + #page + ':' + #size",
            unless = "#result == null || #result.isEmpty()")
    public List<SysUser> searchByRealNameFuzzy(String realName, int page, int size) {
        if (isBlank(realName)) {
            return List.of();
        }
        validatePagination(page, size);
        List<SysUser> index = mapHits(sysUserSearchRepository.searchByRealNameFuzzy(realName, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.like("real_name", realName);
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'idCard:' + #idCardNumber + ':' + #page + ':' + #size",
            unless = "#result == null || #result.isEmpty()")
    public List<SysUser> searchByIdCardNumber(String idCardNumber, int page, int size) {
        if (isBlank(idCardNumber)) {
            return List.of();
        }
        validatePagination(page, size);
        List<SysUser> index = mapHits(sysUserSearchRepository.searchByIdCardNumber(idCardNumber, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.likeRight("id_card_number", idCardNumber);
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'contact:' + #contactNumber + ':' + #page + ':' + #size",
            unless = "#result == null || #result.isEmpty()")
    public List<SysUser> searchByContactNumber(String contactNumber, int page, int size) {
        if (isBlank(contactNumber)) {
            return List.of();
        }
        validatePagination(page, size);
        List<SysUser> index = mapHits(sysUserSearchRepository.searchByContactNumber(contactNumber, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.likeRight("contact_number", contactNumber);
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'deptPrefix:' + #department + ':' + #page + ':' + #size",
            unless = "#result == null || #result.isEmpty()")
    public List<SysUser> searchByDepartmentPrefix(String department, int page, int size) {
        if (isBlank(department)) {
            return List.of();
        }
        validatePagination(page, size);
        List<SysUser> index = mapHits(sysUserSearchRepository.searchByDepartment(department, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.likeRight("department", department);
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'employee:' + #employeeNumber + ':' + #page + ':' + #size",
            unless = "#result == null || #result.isEmpty()")
    public List<SysUser> searchByEmployeeNumber(String employeeNumber, int page, int size) {
        if (isBlank(employeeNumber)) {
            return List.of();
        }
        validatePagination(page, size);
        List<SysUser> index = mapHits(sysUserSearchRepository.searchByEmployeeNumber(employeeNumber, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.likeRight("employee_number", employeeNumber);
        return fetchFromDatabase(wrapper, page, size);
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = CACHE_NAME, key = "'username:' + #username", unless = "#result == null")
    public SysUser findByUsername(String username) {
        if (isBlank(username)) {
            return null;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.eq("username", username);
        SysUser entity = sysUserMapper.selectOne(wrapper);
        if (entity != null) {
            syncToIndexAfterCommit(entity);
        }
        return entity;
    }

    /**
     * 登录校验必须绕过 Redis 缓存：缓存的 SysUser 经 Jackson 序列化时会因 password 的
     * WRITE_ONLY 被剥离，回读后密码为空，导致所有登录都失败。
     */
    @Transactional(readOnly = true)
    public SysUser findByUsernameForAuthentication(String username) {
        if (isBlank(username)) {
            return null;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.eq("username", username);
        return sysUserMapper.selectOne(wrapper);
    }

    public boolean isUsernameExists(String username) {
        if (isBlank(username)) {
            return false;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.eq("username", username);
        return sysUserMapper.selectCount(wrapper) > 0;
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = CACHE_NAME, key = "'status:' + #status + ':' + #page + ':' + #size",
            unless = "#result == null || #result.isEmpty()")
    public List<SysUser> findByStatus(String status, int page, int size) {
        validatePagination(page, size);
        if (isBlank(status)) {
            return Collections.emptyList();
        }
        List<SysUser> index = mapHits(sysUserSearchRepository.searchByStatus(status, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.eq("status", status);
        return fetchFromDatabase(wrapper, page, size);
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = CACHE_NAME, key = "'dept:' + #department + ':' + #page + ':' + #size",
            unless = "#result == null || #result.isEmpty()")
    public List<SysUser> findByDepartment(String department, int page, int size) {
        validatePagination(page, size);
        if (isBlank(department)) {
            return Collections.emptyList();
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.eq("department", department);
        return fetchFromDatabase(wrapper, page, size);
    }

    @Cacheable(cacheNames = CACHE_NAME, key = "'lastLogin:' + #startTime + ':' + #endTime + ':' + #page + ':' + #size",
            unless = "#result == null || #result.isEmpty()")
    public List<SysUser> searchByLastLoginTimeRange(String startTime, String endTime, int page, int size) {
        validatePagination(page, size);
        LocalDateTime start = parseDateTime(startTime, "startTime");
        LocalDateTime end = parseDateTime(endTime, "endTime");
        if (start == null || end == null) {
            return List.of();
        }
        List<SysUser> index = mapHits(sysUserSearchRepository.searchByLastLoginTimeRange(startTime, endTime, pageable(page, size)));
        if (!index.isEmpty()) {
            return index;
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.between("last_login_time", start, end);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysUser> getAllUsers() {
        return findAll();
    }

    public boolean shouldSkipProcessing(String idempotencyKey) {
        SysRequestHistory history = sysRequestHistoryMapper.selectByIdempotencyKey(idempotencyKey);
        return history != null
                && "SUCCESS".equalsIgnoreCase(history.getBusinessStatus())
                && "DONE".equalsIgnoreCase(history.getRequestParams());
    }

    public void markHistorySuccess(String idempotencyKey, Long userId) {
        Long businessId = userId;
        if (!HistoryReserve.markSuccess(sysRequestHistoryMapper, idempotencyKey, businessId)) {
            LOG.log(Level.WARNING, "Idempotency key {0} is not pending, success marking skipped", idempotencyKey);
        }
    }

    public void markHistoryFailure(String idempotencyKey, String reason) {
        LOG.log(Level.FINE, "Marking idempotency key {0} as failed: {1}", new Object[]{idempotencyKey, reason});
        if (!HistoryReserve.markFailure(sysRequestHistoryMapper, idempotencyKey)) {
            LOG.log(Level.WARNING, "Idempotency key {0} is not pending, failure marking skipped", idempotencyKey);
        }
    }

    

    private void syncToIndexAfterCommit(SysUser sysUser) {
        if (sysUser == null) {
            return;
        }
        AfterCommit.execute(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                SysUserDocument doc = SysUserDocument.fromEntity(sysUser);
                if (doc != null) {
                    sysUserSearchRepository.save(doc);
                }
            }
        });
    }

    private void syncBatchToIndexAfterCommit(List<SysUser> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        AfterCommit.execute(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                List<SysUserDocument> documents = records.stream()
                        .filter(Objects::nonNull)
                        .map(SysUserDocument::fromEntity)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toList());
                if (!documents.isEmpty()) {
                    sysUserSearchRepository.saveAll(documents);
                }
            }
        });
    }

    private void validateSysUser(SysUser sysUser) {
        if (sysUser == null) {
            throw new IllegalArgumentException("SysUser must not be null");
        }
        if (isBlank(sysUser.getUsername())) {
            throw new IllegalArgumentException("Username must not be blank");
        }
        if (isBlank(sysUser.getPassword())) {
            throw new IllegalArgumentException("Password must not be blank");
        }
        if (sysUser.getCreatedAt() == null) {
            sysUser.setCreatedAt(LocalDateTime.now());
        }
        if (sysUser.getUpdatedAt() == null) {
            sysUser.setUpdatedAt(LocalDateTime.now());
        }
        if (isBlank(sysUser.getStatus())) {
            sysUser.setStatus("Active");
        }
    }

    private void writeUserPatch(com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<SysUser> update, SysUser patch) {
        if (patch.getUsername() != null && !patch.getUsername().isBlank()) update.set("username", patch.getUsername());
        if (patch.getPassword() != null && !patch.getPassword().isBlank()) update.set("password", patch.getPassword());
        if (patch.getRealName() != null) update.set("real_name", patch.getRealName());
        if (patch.getIdCardNumber() != null) update.set("id_card_number", patch.getIdCardNumber());
        if (patch.getGender() != null) update.set("gender", patch.getGender());
        if (patch.getContactNumber() != null) update.set("contact_number", patch.getContactNumber());
        if (patch.getEmail() != null) update.set("email", patch.getEmail());
        if (patch.getDepartment() != null) update.set("department", patch.getDepartment());
        if (patch.getPosition() != null) update.set("position", patch.getPosition());
        if (patch.getEmployeeNumber() != null) update.set("employee_number", patch.getEmployeeNumber());
        if (patch.getStatus() != null && !patch.getStatus().isBlank()) update.set("status", patch.getStatus());
        if (patch.getAccountExpiryDate() != null) update.set("account_expiry_date", patch.getAccountExpiryDate());
        if (patch.getRemarks() != null) update.set("remarks", patch.getRemarks());
    }

    private void mergeForUpdate(SysUser existing, SysUser request) {
        if (!isBlank(request.getUsername())) {
            existing.setUsername(request.getUsername());
        }
        if (!isBlank(request.getPassword())) {
            existing.setPassword(request.getPassword());
        }
        if (request.getRealName() != null) {
            existing.setRealName(request.getRealName());
        }
        if (request.getIdCardNumber() != null) {
            existing.setIdCardNumber(request.getIdCardNumber());
        }
        if (request.getGender() != null) {
            existing.setGender(request.getGender());
        }
        if (request.getContactNumber() != null) {
            existing.setContactNumber(request.getContactNumber());
        }
        if (request.getEmail() != null) {
            existing.setEmail(request.getEmail());
        }
        if (request.getDepartment() != null) {
            existing.setDepartment(request.getDepartment());
        }
        if (request.getPosition() != null) {
            existing.setPosition(request.getPosition());
        }
        if (request.getEmployeeNumber() != null) {
            existing.setEmployeeNumber(request.getEmployeeNumber());
        }
        if (!isBlank(request.getStatus())) {
            existing.setStatus(request.getStatus());
        }
        if (request.getAccountExpiryDate() != null) {
            existing.setAccountExpiryDate(request.getAccountExpiryDate());
        }
        existing.setUpdatedAt(LocalDateTime.now());
        if (!isBlank(request.getUpdatedBy())) {
            existing.setUpdatedBy(request.getUpdatedBy());
        }
        if (request.getRemarks() != null) {
            existing.setRemarks(request.getRemarks());
        }
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    private List<SysUser> fetchFromDatabase(QueryWrapper<SysUser> wrapper, int page, int size) {
        Page<SysUser> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        sysUserMapper.selectPage(mpPage, wrapper);
        List<SysUser> records = mpPage.getRecords();
        syncBatchToIndexAfterCommit(records);
        return records;
    }

    private List<SysUser> mapHits(org.springframework.data.elasticsearch.core.SearchHits<SysUserDocument> hits) {
        if (hits == null || !hits.hasSearchHits()) {
            return List.of();
        }
        return hits.getSearchHits().stream()
                .map(org.springframework.data.elasticsearch.core.SearchHit::getContent)
                .map(SysUserDocument::toEntity)
                .collect(Collectors.toList());
    }

    private org.springframework.data.domain.Pageable pageable(int page, int size) {
        return org.springframework.data.domain.PageRequest.of(Math.max(page - 1, 0), Math.max(size, 1));
    }

    private LocalDateTime parseDateTime(String value, String fieldName) {
        if (isBlank(value)) {
            return null;
        }
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException ex) {
            LOG.log(Level.WARNING, "Failed to parse " + fieldName + ": " + value, ex);
            return null;
        }
    }

    private void requirePositive(Number number) {
        if (number == null || number.longValue() <= 0) {
            throw new IllegalArgumentException("User ID" + " must be greater than zero");
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    }

