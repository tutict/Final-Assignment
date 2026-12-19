package finalassignmentbackend.service.offense;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.entity.DeductionRecord;
import finalassignmentbackend.mapper.DeductionRecordMapper;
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
public class DeductionRecordService {

    private static final Logger log = Logger.getLogger(DeductionRecordService.class.getName());

    @Inject
    DeductionRecordMapper deductionRecordMapper;

    @Transactional

    public DeductionRecord createDeductionRecord(DeductionRecord record) {
        validateRecord(record);
        deductionRecordMapper.insert(record);
        return record;
    }

    @Transactional

    public DeductionRecord updateDeductionRecord(DeductionRecord record) {
        validateRecordId(record);
        int rows = deductionRecordMapper.updateById(record);
        if (rows == 0) {
            throw new IllegalStateException("Deduction record not found: " + record.getDeductionId());
        }
        return record;
    }

    @Transactional

    public void deleteDeductionRecord(Long deductionId) {
        validateRecordId(deductionId);
        int rows = deductionRecordMapper.deleteById(deductionId);
        if (rows == 0) {
            throw new IllegalStateException("Deduction record not found: " + deductionId);
        }
    }

    public DeductionRecord findById(Long deductionId) {
        validateRecordId(deductionId);
        return deductionRecordMapper.selectById(deductionId);
    }

    public List<DeductionRecord> findAll() {
        return deductionRecordMapper.selectList(null);
    }

    public List<DeductionRecord> findByDriverId(Long driverId, int page, int size) {
        if (driverId == null || driverId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<DeductionRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("driver_id", driverId)
                .orderByDesc("deduction_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<DeductionRecord> findByOffenseId(Long offenseId, int page, int size) {
        if (offenseId == null || offenseId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<DeductionRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("offense_id", offenseId)
                .orderByDesc("deduction_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<DeductionRecord> searchByHandlerPrefix(String handler, int page, int size) {
        if (isBlank(handler)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<DeductionRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("handler", handler)
                .orderByDesc("deduction_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<DeductionRecord> searchByHandlerFuzzy(String handler, int page, int size) {
        if (isBlank(handler)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<DeductionRecord> wrapper = new QueryWrapper<>();
        wrapper.like("handler", handler)
                .orderByDesc("deduction_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<DeductionRecord> searchByStatus(String status, int page, int size) {
        if (isBlank(status)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<DeductionRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("status", status)
                .orderByDesc("deduction_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<DeductionRecord> searchByDeductionTimeRange(String startTime, String endTime, int page, int size) {
        validatePagination(page, size);
        LocalDateTime start = parseDateTime(startTime, "startTime");
        LocalDateTime end = parseDateTime(endTime, "endTime");
        if (start == null || end == null) {
            return List.of();
        }
        QueryWrapper<DeductionRecord> wrapper = new QueryWrapper<>();
        wrapper.between("deduction_time", start, end)
                .orderByDesc("deduction_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    private List<DeductionRecord> fetchFromDatabase(QueryWrapper<DeductionRecord> wrapper, int page, int size) {
        Page<DeductionRecord> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        deductionRecordMapper.selectPage(mpPage, wrapper);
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

    private void validateRecord(DeductionRecord record) {
        if (record == null) {
            throw new IllegalArgumentException("Deduction record must not be null");
        }
        if (record.getDeductionTime() == null) {
            record.setDeductionTime(LocalDateTime.now());
        }
        if (record.getStatus() == null || record.getStatus().isBlank()) {
            record.setStatus("Effective");
        }
        if (record.getScoringCycle() == null || record.getScoringCycle().isBlank()) {
            int year = record.getDeductionTime().getYear();
            record.setScoringCycle(year + "-" + (year + 1));
        }
        if (record.getHandler() == null || record.getHandler().isBlank()) {
            record.setHandler("system");
        }
    }

    private void validateRecordId(DeductionRecord record) {
        validateRecord(record);
        validateRecordId(record.getDeductionId());
    }

    private void validateRecordId(Long deductionId) {
        if (deductionId == null || deductionId <= 0) {
            throw new IllegalArgumentException("Invalid deduction ID: " + deductionId);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
