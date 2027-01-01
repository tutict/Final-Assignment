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

    @Inject finalassignmentbackend.mapper.OffenseRecordMapper offenseRecordMapper;

    @Inject finalassignmentbackend.service.business.BusinessEvents businessEvents;
    @Inject AppealRecordViews views;
    @Inject finalassignmentbackend.service.offense.OffenseRecordService offenseCommands;

    public Page<AppealRecord> pageAppeals(int page, int size, String search) {
        if(page<1 || size<1 || size>200)throw new IllegalArgumentException("Page >= 1 and size 1..200 are required");
        QueryWrapper<AppealRecord> query=new QueryWrapper<>();
        if(!isBlank(search))query.and(q->q.like("appeal_number",search.trim()).or().like("appellant_name",search.trim()).or().like("appeal_reason",search.trim()).or().like("process_status",search.trim()));
        query.orderByDesc("appeal_time").orderByDesc("appeal_id");
        Page<AppealRecord> result=new Page<>(page,size);
        appealRecordMapper.selectPage(result,query);
        result.getRecords().forEach(views::enrich);
        return result;
    }

    /** Normalize caller-owned fields before fingerprinting; generated fields belong to the write. */
    public void prepareCreate(AppealRecord request,String actor,Long ownerDriverId,boolean elevated) {
        if(request==null)throw new IllegalArgumentException("Appeal request is required");
        if(isBlank(actor))throw new jakarta.ws.rs.NotAuthorizedException("Authentication is required");
        request.setAppealId(null);request.setVersion(null);request.setCreatedBy(actor);request.setUpdatedBy(actor);
        request.setAcceptanceStatus("Pending");request.setProcessStatus("Unprocessed");
        request.setAcceptanceHandler(null);request.setAcceptanceTime(null);request.setRejectionReason(null);request.setProcessTime(null);
        request.setCreatedAt(null);request.setUpdatedAt(null);request.setDeletedAt(null);
        request.setAppealType(normalizeAppealType(request.getAppealType()));
        if(!elevated) {
            if(ownerDriverId==null)throw new jakarta.ws.rs.ForbiddenException("Driver profile is not linked");
            request.setDriverId(ownerDriverId);
        }
    }

    private static String normalizeAppealType(String value) {
        if(value==null || value.isBlank())return "Other";
        return switch(value.trim()) {
            case "其他" -> "Other";case "信息错误" -> "Information_Error";case "设备错误" -> "Equipment_Error";
            case "判断错误" -> "Judgment_Error";case "不可抗力" -> "Force_Majeure";
            case "Other","Information_Error","Equipment_Error","Judgment_Error","Force_Majeure" -> value.trim();
            default -> throw new IllegalArgumentException("Invalid appeal type");
        };
    }

    @Transactional

    public AppealRecord createAppeal(AppealRecord appealRecord) {
        validateAppeal(appealRecord);
        var offense=offenseRecordMapper.selectById(appealRecord.getOffenseId());
        if(offense==null)throw new jakarta.ws.rs.NotFoundException("Offense not found");
        if(appealRecord.getDriverId()!=null && !Objects.equals(appealRecord.getDriverId(),offense.getDriverId()))
            throw new jakarta.ws.rs.ForbiddenException("Offense is owned by another driver");
        appealRecord.setDriverId(offense.getDriverId());
        appealRecord.setAcceptanceStatus("Pending");appealRecord.setProcessStatus("Unprocessed");
        appealRecordMapper.insert(appealRecord);
        offenseCommands.syncAppealOutcome(appealRecord.getOffenseId(),appealRecord.getProcessStatus());
        return views.enrich(appealRecord);
    }

    @Transactional

    public AppealRecord updateAppeal(AppealRecord appealRecord) {
        if(appealRecord==null)throw new IllegalArgumentException("Appeal patch is required");
        validateAppealId(appealRecord.getAppealId());
        AppealRecord original = appealRecordMapper.selectById(appealRecord.getAppealId());
        if (original == null) throw new jakarta.ws.rs.NotFoundException("Appeal not found");
        String requestedState=appealRecord.getProcessStatus();
        String priorState=original.getProcessStatus();
        if(requestedState!=null && !states.canTransitionAppealTo(AppealProcessState.fromCode(priorState),AppealProcessState.fromCode(requestedState)))
            throw new finalassignmentbackend.reliability.PaymentOptimisticLockException("Appeal transition rejected");
        if(appealRecord.getOffenseId()!=null && !Objects.equals(appealRecord.getOffenseId(),original.getOffenseId()))
            throw new IllegalArgumentException("An appeal cannot be reassigned to another offense");
        Integer expected=appealRecord.getVersion()==null?original.getVersion():appealRecord.getVersion();
        int nextVersion=Math.addExact(expected==null?0:expected,1);
        var update=new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<AppealRecord>()
                .eq("appeal_id",original.getAppealId()).eq("process_status",priorState)
                .eq(expected!=null,"quarkus_edit_version",expected).isNull(expected==null,"quarkus_edit_version")
                .set("quarkus_edit_version",nextVersion).set("updated_at",LocalDateTime.now());
        if (appealRecord.getAppellantName()!=null) { original.setAppellantName(appealRecord.getAppellantName()); update.set("appellant_name",appealRecord.getAppellantName()); }
        if (appealRecord.getAppellantIdCard()!=null) { original.setAppellantIdCard(appealRecord.getAppellantIdCard()); update.set("appellant_id_card",appealRecord.getAppellantIdCard()); }
        if (appealRecord.getAppellantContact()!=null) { original.setAppellantContact(appealRecord.getAppellantContact()); update.set("appellant_contact",appealRecord.getAppellantContact()); }
        if (appealRecord.getAppellantEmail()!=null) { original.setAppellantEmail(appealRecord.getAppellantEmail()); update.set("appellant_email",appealRecord.getAppellantEmail()); }
        if (appealRecord.getAppellantAddress()!=null) { original.setAppellantAddress(appealRecord.getAppellantAddress()); update.set("appellant_address",appealRecord.getAppellantAddress()); }
        if (appealRecord.getAppealReason()!=null) { original.setAppealReason(appealRecord.getAppealReason()); update.set("appeal_reason",appealRecord.getAppealReason()); }
        if (appealRecord.getEvidenceDescription()!=null) { original.setEvidenceDescription(appealRecord.getEvidenceDescription()); update.set("evidence_description",appealRecord.getEvidenceDescription()); }
        if (appealRecord.getEvidenceUrls()!=null) { original.setEvidenceUrls(appealRecord.getEvidenceUrls()); update.set("evidence_urls",appealRecord.getEvidenceUrls()); }
        if (appealRecord.getAppealTime()!=null) { original.setAppealTime(appealRecord.getAppealTime()); update.set("appeal_time",appealRecord.getAppealTime()); }
        if (appealRecord.getRemarks()!=null) { original.setRemarks(appealRecord.getRemarks()); update.set("remarks",appealRecord.getRemarks()); }
        if (appealRecord.getUpdatedBy()!=null) { original.setUpdatedBy(appealRecord.getUpdatedBy()); update.set("updated_by",appealRecord.getUpdatedBy()); }
        if(appealRecord.getAppealType()!=null)update.set("appeal_type",normalizeAppealType(appealRecord.getAppealType()));
        if(requestedState!=null)update.set("process_status",requestedState);
        int rows = appealRecordMapper.update(null,update);
        if (rows == 0) {
            throw new finalassignmentbackend.reliability.PaymentOptimisticLockException("Appeal changed after the edit snapshot");
        }
        AppealRecord saved=appealRecordMapper.selectById(original.getAppealId());
        offenseCommands.syncAppealOutcome(saved.getOffenseId(),saved.getProcessStatus());
        if(!Objects.equals(priorState,saved.getProcessStatus()))publishStatus(saved);
        return views.enrich(saved);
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
        if(reason!=null && reason.trim().codePointCount(0,reason.trim().length())>500)throw new IllegalArgumentException("Rejection reason exceeds 500 characters");
        if (!states.canTransitionAppealTo(AppealProcessState.fromCode(expected), state))
            throw new finalassignmentbackend.reliability.PaymentOptimisticLockException("Appeal transition rejected");
        applyAppealStatus(original, state, reason);
        com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<AppealRecord> update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<AppealRecord>()
                .eq("appeal_id", original.getAppealId()).eq("process_status", expected)
                .eq(version!=null,"quarkus_edit_version",version).isNull(version==null,"quarkus_edit_version").set("quarkus_edit_version",Math.addExact(version==null?0:version,1))
                .set("process_status", original.getProcessStatus()).set("updated_at", original.getUpdatedAt())
                .set(reason != null && !reason.isBlank() && state == AppealProcessState.REJECTED, "rejection_reason", original.getRejectionReason());
        if (appealRecordMapper.update(null, update) != 1) throw new finalassignmentbackend.reliability.PaymentOptimisticLockException("Appeal changed after the workflow snapshot");
        original.setVersion((version==null?0:version)+1);
        offenseCommands.syncAppealOutcome(original.getOffenseId(),original.getProcessStatus());
        publishStatus(original);
        return original;
    }

    private void publishStatus(AppealRecord record) {
        businessEvents.forDriver(record.getDriverId(),java.util.Map.of("type","APPEAL_STATUS_CHANGED","appealId",record.getAppealId(),
                "newStatus",record.getProcessStatus(),"updatedAt",LocalDateTime.now().toString()));
    }

    @Transactional
    public AppealRecord processEvent(Long id,finalassignmentbackend.config.statemachine.events.AppealProcessEvent event,String reason) {
        AppealRecord original=getAppealById(id);
        if(original==null)throw new jakarta.ws.rs.NotFoundException("Appeal not found");
        var current=AppealProcessState.fromCode(original.getProcessStatus());
        if(current==null || !states.canTransitionAppealState(current,event))throw new finalassignmentbackend.reliability.PaymentOptimisticLockException("Appeal transition rejected");
        return updateProcessStatusFrom(original,states.processAppealState(id,current,event),reason);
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
        return views.enrich(appealRecordMapper.selectById(appealId));
    }

    @WsAction(service = "AppealManagementService", action = "findByOffenseId", roles = {"SUPER_ADMIN", "ADMIN", "APPEAL_REVIEWER"})
    public List<AppealRecord> findByOffenseId(Long offenseId, int page, int size) {
        validatePagination(page, size);
        QueryWrapper<AppealRecord> wrapper = new QueryWrapper<>();
        wrapper.eq(offenseId!=null,"offense_id", offenseId)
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
        mpPage.getRecords().forEach(views::enrich);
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
