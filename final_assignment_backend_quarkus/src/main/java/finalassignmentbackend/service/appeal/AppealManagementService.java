package finalassignmentbackend.service.appeal;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.config.statemachine.states.AppealProcessState;
import finalassignmentbackend.config.websocket.WsAction;
import finalassignmentbackend.entity.AppealRecord;
import finalassignmentbackend.mapper.AppealRecordMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

@ApplicationScoped
@RegisterForReflection
public class AppealManagementService {

    private static final Logger log = Logger.getLogger(AppealManagementService.class.getName());

    @Inject
    AppealRecordMapper appealRecordMapper;

    @Inject
    finalassignmentbackend.service.statemachine.StateMachineService states;

    @Transactional

    public AppealRecord createAppeal(AppealRecord appealRecord) {
        validateAppeal(appealRecord);
        appealRecordMapper.insert(appealRecord);
        return appealRecord;
    }

    @Transactional

    public AppealRecord updateAppeal(AppealRecord appealRecord) {
        String requestedState = appealRecord == null ? null : appealRecord.getProcessStatus();
        validateAppealId(appealRecord);
        AppealRecord original = appealRecordMapper.selectById(appealRecord.getAppealId());
        if (original == null) throw new IllegalStateException("Appeal not found");
        if (requestedState == null) appealRecord.setProcessStatus(original.getProcessStatus());
        else if (AppealProcessState.fromCode(requestedState)==null)throw new IllegalArgumentException("Invalid appeal state");
        Integer expected=appealRecord.getVersion()==null?original.getVersion():appealRecord.getVersion();
        appealRecord.setVersion(Math.addExact(expected,1));
        int rows = appealRecordMapper.update(appealRecord, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<AppealRecord>()
                .eq("appeal_id", original.getAppealId()).eq("process_status", original.getProcessStatus()).eq("quarkus_edit_version",expected));
        if (rows == 0) {
            throw new finalassignmentbackend.reliability.PaymentOptimisticLockException("Appeal changed after the edit snapshot");
        }
        return appealRecord;
    }

    @Transactional

    public AppealRecord updateProcessStatus(Long appealId, AppealProcessState newState) {
        return updateProcessStatus(appealId, newState, null);
    }

    public AppealRecord updateProcessStatus(Long appealId, AppealProcessState newState, String rejectionReason) {
        validateAppealId(appealId);
        if (newState == null) {
            throw new IllegalArgumentException("Process state must not be null");
        }
        AppealRecord record = appealRecordMapper.selectById(appealId);
        if (record == null) {
            throw new IllegalStateException("Appeal not found: " + appealId);
        }
        return updateProcessStatusFrom(record, newState, rejectionReason);
    }

    static void applyAppealStatus(AppealRecord record, AppealProcessState newState, String rejectionReason) {
        Objects.requireNonNull(record, "Appeal record cannot be null");
        Objects.requireNonNull(newState, "Process state must not be null");
        record.setProcessStatus(newState.getCode());
        record.setUpdatedAt(LocalDateTime.now());
        if (newState == AppealProcessState.REJECTED
                && rejectionReason != null
                && !rejectionReason.isBlank()) {
            record.setRejectionReason(rejectionReason.trim());
        }
    }

    @Transactional
    public AppealRecord updateProcessStatusFrom(AppealRecord original, AppealProcessState state, String reason) {
        String expected = original.getProcessStatus();
        Integer version=original.getVersion();
        if (!states.canTransitionAppealTo(AppealProcessState.fromCode(expected), state))
            throw new finalassignmentbackend.reliability.PaymentOptimisticLockException("Appeal transition rejected");
        applyAppealStatus(original, state, reason);
        com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<AppealRecord> update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<AppealRecord>()
                .eq("appeal_id", original.getAppealId()).eq("process_status", expected)
                .eq("quarkus_edit_version",version).set("quarkus_edit_version",Math.addExact(version,1))
                .set("process_status", original.getProcessStatus()).set("updated_at", original.getUpdatedAt())
                .set(reason != null && !reason.isBlank() && state == AppealProcessState.REJECTED, "rejection_reason", original.getRejectionReason());
        if (appealRecordMapper.update(null, update) != 1) throw new finalassignmentbackend.reliability.PaymentOptimisticLockException("Appeal changed after the workflow snapshot");
        original.setVersion(version+1);
        return original;
    }

    @Transactional

    @WsAction(service = "AppealManagementService", action = "deleteAppeal", roles = {"SUPER_ADMIN", "ADMIN", "APPEAL_REVIEWER"})
    public void deleteAppeal(Long appealId) {
        validateAppealId(appealId);
        int rows = appealRecordMapper.deleteById(appealId);
        if (rows == 0) {
            throw new IllegalStateException("Appeal not found: " + appealId);
        }
    }

    @WsAction(service = "AppealManagementService", action = "getAppealById", roles = {"SUPER_ADMIN", "ADMIN", "APPEAL_REVIEWER"})
    public AppealRecord getAppealById(Long appealId) {
        validateAppealId(appealId);
        return appealRecordMapper.selectById(appealId);
    }

    @WsAction(service = "AppealManagementService", action = "findByOffenseId", roles = {"SUPER_ADMIN", "ADMIN", "APPEAL_REVIEWER"})
    public List<AppealRecord> findByOffenseId(Long offenseId, int page, int size) {
        validatePagination(page, size);
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("offense_id", offenseId)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AppealRecord> searchByAppealNumberPrefix(String appealNumber, int page, int size) {
        if (isBlank(appealNumber)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("appeal_number", appealNumber)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AppealRecord> searchByAppealNumberFuzzy(String appealNumber, int page, int size) {
        if (isBlank(appealNumber)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.like("appeal_number", appealNumber)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AppealRecord> searchByAppellantNamePrefix(String appellantName, int page, int size) {
        if (isBlank(appellantName)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("appellant_name", appellantName)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AppealRecord> searchByAppellantNameFuzzy(String appellantName, int page, int size) {
        if (isBlank(appellantName)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.like("appellant_name", appellantName)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AppealRecord> searchByAppellantIdCard(String appellantIdCard, int page, int size) {
        if (isBlank(appellantIdCard)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("appellant_id_card", appellantIdCard)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AppealRecord> searchByAcceptanceStatus(String acceptanceStatus, int page, int size) {
        if (isBlank(acceptanceStatus)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("acceptance_status", acceptanceStatus)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AppealRecord> searchByProcessStatus(String processStatus, int page, int size) {
        if (isBlank(processStatus)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("process_status", processStatus)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AppealRecord> searchByAppealTimeRange(String startTime, String endTime, int page, int size) {
        validatePagination(page, size);
        LocalDateTime start = parseDateTime(startTime, "startTime");
        LocalDateTime end = parseDateTime(endTime, "endTime");
        if (start == null || end == null) {
            return List.of();
        }
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.between("appeal_time", start, end)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AppealRecord> searchByAcceptanceHandler(String acceptanceHandler, int page, int size) {
        if (isBlank(acceptanceHandler)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.likeRight("acceptance_handler", acceptanceHandler)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AppealRecord> findByDriverId(Long driverId, int page, int size) {
        if (driverId == null || driverId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("driver_id", driverId)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<AppealRecord> findByCreatedBy(String createdBy, int page, int size) {
        if (isBlank(createdBy)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.eq("created_by", createdBy)
                .orderByDesc("appeal_time");
        return fetchFromDatabase(wrapper, page, size);
    }

    private List<AppealRecord> fetchFromDatabase(QueryWrapper<AppealRecord> wrapper, int page, int size) {
        Page<AppealRecord> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        appealRecordMapper.selectPage(mpPage, wrapper);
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

}
