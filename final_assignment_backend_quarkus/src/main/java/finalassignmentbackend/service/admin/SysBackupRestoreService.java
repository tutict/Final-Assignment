package finalassignmentbackend.service.admin;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.entity.SysBackupRestore;
import finalassignmentbackend.mapper.SysBackupRestoreMapper;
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
public class SysBackupRestoreService {

    private static final Logger log = Logger.getLogger(SysBackupRestoreService.class.getName());

    @Inject
    SysBackupRestoreMapper sysBackupRestoreMapper;

    @Transactional

    public SysBackupRestore createSysBackupRestore(SysBackupRestore record) {
        validateRecord(record);
        sysBackupRestoreMapper.insert(record);
        return record;
    }

    @Transactional

    public SysBackupRestore updateSysBackupRestore(SysBackupRestore record) {
        validateRecordId(record);
        int rows = sysBackupRestoreMapper.updateById(record);
        if (rows == 0) {
            throw new IllegalStateException("Backup task not found: " + record.getBackupId());
        }
        return record;
    }

    @Transactional

    public void deleteSysBackupRestore(Long backupId) {
        validateRecordId(backupId);
        int rows = sysBackupRestoreMapper.deleteById(backupId);
        if (rows == 0) {
            throw new IllegalStateException("Backup task not found: " + backupId);
        }
    }

    public SysBackupRestore findById(Long backupId) {
        validateRecordId(backupId);
        return sysBackupRestoreMapper.selectById(backupId);
    }

    public List<SysBackupRestore> findAll() {
        return sysBackupRestoreMapper.selectList(null);
    }

    public List<SysBackupRestore> searchByBackupType(String backupType, int page, int size) {
        if (isBlank(backupType)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysBackupRestore> wrapper = new QueryWrapper<>();
        wrapper.eq("backup_type", backupType);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysBackupRestore> searchByBackupFileNamePrefix(String backupFileName, int page, int size) {
        if (isBlank(backupFileName)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysBackupRestore> wrapper = new QueryWrapper<>();
        wrapper.likeRight("backup_file_name", backupFileName);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysBackupRestore> searchByBackupHandler(String backupHandler, int page, int size) {
        if (isBlank(backupHandler)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysBackupRestore> wrapper = new QueryWrapper<>();
        wrapper.likeRight("backup_handler", backupHandler);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysBackupRestore> searchByRestoreStatus(String restoreStatus, int page, int size) {
        if (isBlank(restoreStatus)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysBackupRestore> wrapper = new QueryWrapper<>();
        wrapper.eq("restore_status", restoreStatus);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysBackupRestore> searchByStatus(String status, int page, int size) {
        if (isBlank(status)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysBackupRestore> wrapper = new QueryWrapper<>();
        wrapper.eq("status", status);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysBackupRestore> searchByBackupTimeRange(String startTime, String endTime, int page, int size) {
        validatePagination(page, size);
        LocalDateTime start = parseDateTime(startTime, "startTime");
        LocalDateTime end = parseDateTime(endTime, "endTime");
        if (start == null || end == null) {
            return List.of();
        }
        QueryWrapper<SysBackupRestore> wrapper = new QueryWrapper<>();
        wrapper.between("backup_time", start, end);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysBackupRestore> searchByRestoreTimeRange(String startTime, String endTime, int page, int size) {
        validatePagination(page, size);
        LocalDateTime start = parseDateTime(startTime, "startTime");
        LocalDateTime end = parseDateTime(endTime, "endTime");
        if (start == null || end == null) {
            return List.of();
        }
        QueryWrapper<SysBackupRestore> wrapper = new QueryWrapper<>();
        wrapper.between("restore_time", start, end);
        return fetchFromDatabase(wrapper, page, size);
    }

    private List<SysBackupRestore> fetchFromDatabase(QueryWrapper<SysBackupRestore> wrapper, int page, int size) {
        Page<SysBackupRestore> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        sysBackupRestoreMapper.selectPage(mpPage, wrapper);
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

    private void validateRecord(SysBackupRestore record) {
        if (record == null) {
            throw new IllegalArgumentException("SysBackupRestore must not be null");
        }
        if (isBlank(record.getBackupType())) {
            throw new IllegalArgumentException("Backup type must not be blank");
        }
    }

    private void validateRecordId(SysBackupRestore record) {
        validateRecord(record);
        validateRecordId(record.getBackupId());
    }

    private void validateRecordId(Long backupId) {
        if (backupId == null || backupId <= 0) {
            throw new IllegalArgumentException("Invalid backup ID: " + backupId);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
