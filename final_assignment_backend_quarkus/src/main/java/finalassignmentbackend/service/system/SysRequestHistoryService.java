package finalassignmentbackend.service.system;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.entity.SysRequestHistory;
import finalassignmentbackend.entity.SysUser;
import finalassignmentbackend.mapper.SysRequestHistoryMapper;
import finalassignmentbackend.mapper.SysUserMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

@ApplicationScoped
@RegisterForReflection
public class SysRequestHistoryService {

    private static final Logger log = Logger.getLogger(SysRequestHistoryService.class.getName());

    @Inject
    SysRequestHistoryMapper sysRequestHistoryMapper;

    @Inject
    SysUserMapper sysUserMapper;

    @Inject
    finalassignmentbackend.reliability.LedgerFingerprint fingerprints;

    @Transactional
    public Long resolveUserId(String username) {
        if (isBlank(username)) {
            return null;
        }
        SysUser user = sysUserMapper.selectOne(new QueryWrapper<SysUser>()
                .eq("username", username.trim())
                .last("LIMIT 1"));
        return user == null ? null : user.getUserId();
    }

    @Transactional

    public SysRequestHistory createGeneral(SysRequestHistory history, String creator) {
        validateHistory(history);
        if (isBlank(creator) || history.getUserId() == null) throw new IllegalArgumentException("Progress creator must be an existing account");
        String fingerprint = fingerprints.of(new finalassignmentbackend.reliability.LedgerScope("GENERAL", "POST", "/api/progress/creator/" + creator), history);
        SysRequestHistory existing = sysRequestHistoryMapper.selectForProgressClaim(history.getIdempotencyKey());
        if (existing != null) {
            if (existing.getDeletedAt() == null && "GENERAL".equals(existing.getRecordKind())
                    && fingerprint.equals(existing.getQuarkusFingerprint()))
                throw new finalassignmentbackend.reliability.IdempotencyReplayException();
            throw new finalassignmentbackend.reliability.IdempotencyConflictException();
        }
        history.setRecordKind("GENERAL");
        history.setQuarkusFingerprint(fingerprint);
        sysRequestHistoryMapper.insert(history);
        return history;
    }

    @Transactional

    public SysRequestHistory updateSysRequestHistory(SysRequestHistory history) {
        if (history == null) {
            throw new IllegalArgumentException("SysRequestHistory must not be null");
        }
        requirePositive(history.getId());
        SysRequestHistory existing = sysRequestHistoryMapper.selectById(history.getId());
        if (existing == null) {
            throw new IllegalStateException("SysRequestHistory not found for id=" + history.getId());
        }
        if (!"GENERAL".equals(existing.getRecordKind())) throw new finalassignmentbackend.reliability.IdempotencyConflictException();
        // 幂等键与创建时间描述的是“创建”这一事实，更新改写它们会让原始创建请求的重放检测失效。
        history.setIdempotencyKey(existing.getIdempotencyKey());
        history.setCreatedAt(existing.getCreatedAt());
        history.setUpdatedAt(LocalDateTime.now());
        if (isBlank(history.getBusinessType())) {
            history.setBusinessType(existing.getBusinessType());
        }
        if (isBlank(history.getBusinessStatus())) {
            history.setBusinessStatus(existing.getBusinessStatus());
        }
        int rows = sysRequestHistoryMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<SysRequestHistory>()
                .eq("id", history.getId()).eq("record_kind", "GENERAL")
                .set(history.getRequestMethod() != null, "request_method", history.getRequestMethod())
                .set(history.getRequestUrl() != null, "request_url", history.getRequestUrl())
                .set(history.getRequestParams() != null, "request_params", history.getRequestParams())
                .set(history.getBusinessId() != null, "business_id", history.getBusinessId())
                .set("business_type", history.getBusinessType())
                .set("business_status", history.getBusinessStatus()).set("updated_at", LocalDateTime.now()));
        if (rows == 0) {
            throw new IllegalStateException("SysRequestHistory not found for id=" + history.getId());
        }
        SysRequestHistory merged = sysRequestHistoryMapper.selectById(history.getId());
        return merged;
    }

    public boolean isOwnedBy(Long id, String username) {
        if (id == null || id <= 0 || isBlank(username)) {
            return false;
        }
        SysRequestHistory history = sysRequestHistoryMapper.selectById(id);
        if (history == null || history.getUserId() == null) {
            return false;
        }
        return history.getUserId().equals(resolveUserId(username));
    }

    @Transactional

    public void deleteSysRequestHistory(Long id) {
        requirePositive(id);
        SysRequestHistory existing = sysRequestHistoryMapper.selectById(id);
        if (existing != null && !"GENERAL".equals(existing.getRecordKind())) throw new finalassignmentbackend.reliability.IdempotencyConflictException();
        int rows = sysRequestHistoryMapper.delete(new QueryWrapper<SysRequestHistory>().eq("id", id).eq("record_kind", "GENERAL"));
        if (rows == 0) {
            throw new IllegalStateException("SysRequestHistory not found for id=" + id);
        }
    }

    public SysRequestHistory findById(Long id) {
        requirePositive(id);
        return sysRequestHistoryMapper.selectById(id);
    }

    public List<SysRequestHistory> findAll() {
        return sysRequestHistoryMapper.selectList(null);
    }

    public List<SysRequestHistory> findByUsername(String username) {
        if (isBlank(username)) {
            return List.of();
        }
        return sysRequestHistoryMapper.selectByUsername(username.trim());
    }

    public List<SysRequestHistory> findByBusinessStatus(String status, int page, int size) {
        if (isBlank(status)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRequestHistory> wrapper = new QueryWrapper<>();
        wrapper.eq("business_status", status)
                .orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRequestHistory> searchByIdempotencyKey(String key, int page, int size) {
        if (isBlank(key)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRequestHistory> wrapper = new QueryWrapper<>();
        wrapper.likeRight("idempotency_key", key)
                .orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRequestHistory> searchByRequestMethod(String requestMethod, int page, int size) {
        if (isBlank(requestMethod)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRequestHistory> wrapper = new QueryWrapper<>();
        wrapper.eq("request_method", requestMethod)
                .orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRequestHistory> searchByRequestUrlPrefix(String requestUrl, int page, int size) {
        if (isBlank(requestUrl)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRequestHistory> wrapper = new QueryWrapper<>();
        wrapper.likeRight("request_url", requestUrl)
                .orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRequestHistory> searchByBusinessType(String businessType, int page, int size) {
        if (isBlank(businessType)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRequestHistory> wrapper = new QueryWrapper<>();
        wrapper.eq("business_type", businessType)
                .orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRequestHistory> findByBusinessId(Long businessId, int page, int size) {
        if (businessId == null || businessId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRequestHistory> wrapper = new QueryWrapper<>();
        wrapper.eq("business_id", businessId)
                .orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRequestHistory> findByUserId(Long userId, int page, int size) {
        if (userId == null || userId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRequestHistory> wrapper = new QueryWrapper<>();
        wrapper.eq("user_id", userId)
                .orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRequestHistory> searchByRequestIp(String requestIp, int page, int size) {
        if (isBlank(requestIp)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRequestHistory> wrapper = new QueryWrapper<>();
        wrapper.likeRight("request_ip", requestIp)
                .orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRequestHistory> searchByCreatedAtRange(String startTime, String endTime, int page, int size) {
        validatePagination(page, size);
        LocalDateTime start = parseDateTime(startTime, "startTime");
        LocalDateTime end = parseDateTime(endTime, "endTime");
        if (start == null || end == null) {
            return List.of();
        }
        QueryWrapper<SysRequestHistory> wrapper = new QueryWrapper<>();
        wrapper.between("created_at", start, end)
                .orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public Optional<SysRequestHistory> findByIdempotencyKey(String key) {
        if (isBlank(key)) {
            return Optional.empty();
        }
        return Optional.ofNullable(sysRequestHistoryMapper.selectByIdempotencyKey(key));
    }

    private void validateHistory(SysRequestHistory history) {
        if (history == null) {
            throw new IllegalArgumentException("SysRequestHistory must not be null");
        }
        if (isBlank(history.getIdempotencyKey())) {
            history.setIdempotencyKey(java.util.UUID.randomUUID().toString().replace("-", ""));
        }
        if (isBlank(history.getBusinessType())) {
            history.setBusinessType("GENERAL");
        }
        if(history.getBusinessType().length()>50||history.getBusinessType().toUpperCase(java.util.Locale.ROOT).matches(".*_(CREATE|UPDATE|DELETE|STATUS|REGISTER)"))
            throw new IllegalArgumentException("Operation businessType is not ordinary progress");
        if (history.getIdempotencyKey().length() > 100) throw new IllegalArgumentException("Idempotency-Key exceeds 100 characters");
        history.setId(null);
        history.setCreatedAt(null);
        history.setUpdatedAt(null);
        if (isBlank(history.getRequestMethod())) {
            history.setRequestMethod("POST");
        }
        if (history.getRequestUrl() == null) {
            history.setRequestUrl("/api/progress");
        }
        // 共享表的时间列是秒精度，MySQL 会四舍五入纳秒；先截断可让创建响应与落库值一致。
        if (history.getCreatedAt() == null) {
            history.setCreatedAt(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS));
        }
        if (history.getUpdatedAt() == null) {
            history.setUpdatedAt(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS));
        }
        if (isBlank(history.getBusinessStatus())) {
            history.setBusinessStatus("PENDING");
        }
    }

    private List<SysRequestHistory> fetchFromDatabase(QueryWrapper<SysRequestHistory> wrapper, int page, int size) {
        Page<SysRequestHistory> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        sysRequestHistoryMapper.selectPage(mpPage, wrapper);
        return mpPage.getRecords();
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

    private void requirePositive(Number number) {
        if (number == null || number.longValue() <= 0) {
            throw new IllegalArgumentException("History ID must be greater than zero");
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
