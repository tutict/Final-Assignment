package finalassignmentbackend.service.audit;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.entity.AuditLoginLog;
import finalassignmentbackend.mapper.AuditLoginLogMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

@ApplicationScoped
@RegisterForReflection
public class AuditLoginLogService {

    private static final Logger log = Logger.getLogger(AuditLoginLogService.class.getName());

    @Inject
    AuditLoginLogMapper auditLoginLogMapper;

    @Transactional

    public AuditLoginLog createAuditLoginLog(AuditLoginLog logRecord) {
        validateLog(logRecord);
        auditLoginLogMapper.insert(logRecord);
        return logRecord;
    }

    @Transactional

    public AuditLoginLog updateAuditLoginLog(AuditLoginLog logRecord) {
        validateLogId(logRecord);
        int rows = auditLoginLogMapper.updateById(logRecord);
        if (rows == 0) {
            throw new IllegalStateException("Login log not found: " + logRecord.getLogId());
        }
        return logRecord;
    }

    @Transactional

    public void deleteAuditLoginLog(Long logId) {
        validateLogId(logId);
        int rows = auditLoginLogMapper.deleteById(logId);
        if (rows == 0) {
            throw new IllegalStateException("Login log not found: " + logId);
        }
    }

    public AuditLoginLog findById(Long logId) {
        validateLogId(logId);
        return auditLoginLogMapper.selectById(logId);
    }

    public List<AuditLoginLog> findAll() {
        return auditLoginLogMapper.selectList(null);
    }

    public List<AuditLoginLog> searchByUsername(String username, int page, int size) {
        if (isBlank(username)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AuditLoginLog> wrapper = new QueryWrapper<>();
        wrapper.likeRight("username", username)
                .orderByDesc("login_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AuditLoginLog> searchByLoginResult(String result, int page, int size) {
        if (isBlank(result)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AuditLoginLog> wrapper = new QueryWrapper<>();
        wrapper.eq("login_result", result)
                .orderByDesc("login_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AuditLoginLog> searchByLoginTimeRange(String startTime, String endTime, int page, int size) {
        validatePagination(page, size);
        LocalDateTime start = parseDateTime(startTime, "startTime");
        LocalDateTime end = parseDateTime(endTime, "endTime");
        if (start == null || end == null) {
            return List.of();
        }
        QueryWrapper<AuditLoginLog> wrapper = new QueryWrapper<>();
        wrapper.between("login_time", start, end)
                .orderByDesc("login_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AuditLoginLog> searchByLoginIp(String ip, int page, int size) {
        if (isBlank(ip)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AuditLoginLog> wrapper = new QueryWrapper<>();
        wrapper.likeRight("login_ip", ip)
                .orderByDesc("login_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AuditLoginLog> searchByLoginLocation(String loginLocation, int page, int size) {
        if (isBlank(loginLocation)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AuditLoginLog> wrapper = new QueryWrapper<>();
        wrapper.likeRight("login_location", loginLocation)
                .orderByDesc("login_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AuditLoginLog> searchByDeviceType(String deviceType, int page, int size) {
        if (isBlank(deviceType)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AuditLoginLog> wrapper = new QueryWrapper<>();
        wrapper.eq("device_type", deviceType)
                .orderByDesc("login_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AuditLoginLog> searchByBrowserType(String browserType, int page, int size) {
        if (isBlank(browserType)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AuditLoginLog> wrapper = new QueryWrapper<>();
        wrapper.eq("browser_type", browserType)
                .orderByDesc("login_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AuditLoginLog> searchByLogoutTimeRange(String startTime, String endTime, int page, int size) {
        validatePagination(page, size);
        LocalDateTime start = parseDateTime(startTime, "startTime");
        LocalDateTime end = parseDateTime(endTime, "endTime");
        if (start == null || end == null) {
            return List.of();
        }
        QueryWrapper<AuditLoginLog> wrapper = new QueryWrapper<>();
        wrapper.between("logout_time", start, end)
                .orderByDesc("logout_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    private List<AuditLoginLog> fetchFromDatabase(QueryWrapper<AuditLoginLog> wrapper, int page, int size) {
        Page<AuditLoginLog> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        auditLoginLogMapper.selectPage(mpPage, wrapper);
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

    private void validateLog(AuditLoginLog logRecord) {
        if (logRecord == null) {
            throw new IllegalArgumentException("AuditLoginLog must not be null");
        }
        if (isBlank(logRecord.getUsername())) {
            throw new IllegalArgumentException("Username must not be blank");
        }
    }

    private void validateLogId(AuditLoginLog logRecord) {
        validateLog(logRecord);
        validateLogId(logRecord.getLogId());
    }

    private void validateLogId(Long logId) {
        if (logId == null || logId <= 0) {
            throw new IllegalArgumentException("Invalid log ID: " + logId);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
