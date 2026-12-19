package com.tutict.finalassignmentbackend.controller.business;

import com.tutict.finalassignmentbackend.config.statemachine.events.AppealProcessEvent;
import com.tutict.finalassignmentbackend.config.statemachine.events.OffenseProcessEvent;
import com.tutict.finalassignmentbackend.config.statemachine.events.PaymentEvent;
import com.tutict.finalassignmentbackend.config.statemachine.states.AppealProcessState;
import com.tutict.finalassignmentbackend.config.statemachine.states.OffenseProcessState;
import com.tutict.finalassignmentbackend.config.statemachine.states.PaymentState;
import com.tutict.finalassignmentbackend.dto.request.WorkflowAppealEventRequest;
import com.tutict.finalassignmentbackend.dto.response.ApiResponse;
import com.tutict.finalassignmentbackend.entity.appeal.AppealRecord;
import com.tutict.finalassignmentbackend.entity.offense.OffenseRecord;
import com.tutict.finalassignmentbackend.entity.payment.PaymentRecord;
import com.tutict.finalassignmentbackend.reliability.LedgerBodyFingerprint;
import com.tutict.finalassignmentbackend.reliability.LedgerHistoryReserve;
import com.tutict.finalassignmentbackend.payment.exception.PaymentOptimisticLockException;
import com.tutict.finalassignmentbackend.service.appeal.AppealRecordService;
import com.tutict.finalassignmentbackend.service.offense.OffenseRecordService;
import com.tutict.finalassignmentbackend.service.payment.PaymentRecordService;
import com.tutict.finalassignmentbackend.service.statemachine.StateMachineService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.logging.Level;
import java.util.logging.Logger;

@RestController
@RequestMapping("/api/workflow")
@Tag(name = "Workflow Engine", description = "基于状态机的业务流程控制接口")
@SecurityRequirement(name = "bearerAuth")
@RolesAllowed({"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE", "FINANCE", "APPEAL_REVIEWER"})
public class WorkflowController {

    private static final Logger LOG = Logger.getLogger(WorkflowController.class.getName());

    private final StateMachineService stateMachineService;
    private final OffenseRecordService offenseRecordService;
    private final PaymentRecordService paymentRecordService;
    private final AppealRecordService appealRecordService;
    private final LedgerHistoryReserve ledgerHistoryReserve;
    private final TransactionTemplate transaction;

    public WorkflowController(StateMachineService stateMachineService,
                              OffenseRecordService offenseRecordService,
                              PaymentRecordService paymentRecordService,
                              AppealRecordService appealRecordService,
                              LedgerHistoryReserve ledgerHistoryReserve,
                              PlatformTransactionManager transactionManager) {
        this.stateMachineService = stateMachineService;
        this.offenseRecordService = offenseRecordService;
        this.paymentRecordService = paymentRecordService;
        this.appealRecordService = appealRecordService;
        this.ledgerHistoryReserve = ledgerHistoryReserve;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @PostMapping("/offenses/{offenseId}/events/{event}")
    @Operation(summary = "触发违法记录状态事件")
    public ResponseEntity<?> triggerOffenseEvent(@PathVariable Long offenseId,
                                                 @PathVariable OffenseProcessEvent event) {
        OffenseRecord record = offenseRecordService.findById(offenseId);
        if (record == null) {
            return ResponseEntity.notFound().build();
        }
        OffenseProcessState currentState = resolveOffenseState(record.getProcessStatus());
        OffenseProcessState newState = stateMachineService.processOffenseState(offenseId, currentState, event);
        if (newState == currentState) {
            LOG.log(Level.WARNING, "Offense {0} event {1} rejected at state {2}", new Object[]{offenseId, event, currentState});
            return workflowConflict();
        }
        OffenseRecord updated = offenseRecordService.updateProcessStatus(offenseId, newState);
        return ResponseEntity.ok(updated);
    }

    @PostMapping("/payments/{paymentId}/events/{event}")
    @Operation(summary = "触发支付状态事件")
    public ResponseEntity<?> triggerPaymentEvent(@PathVariable Long paymentId,
                                                 @PathVariable PaymentEvent event,
                                                 @RequestHeader(value = "Idempotency-Key", required = true)
                                                 String idempotencyKey) {
        try {
            return transaction.execute(status -> paymentEventInTransaction(paymentId, event, idempotencyKey));
        } catch (PaymentOptimisticLockException ex) {
            return workflowConflict();
        }
    }

    private ResponseEntity<?> paymentEventInTransaction(Long paymentId, PaymentEvent event, String idempotencyKey) {
        PaymentRecord record = paymentRecordService.findById(paymentId);
        if (record == null) {
            return ResponseEntity.notFound().build();
        }
        String eventName = event.name();
        reserveWorkflow(idempotencyKey, "PAYMENT_STATUS",
                "/api/workflow/payments/" + paymentId + "/events/" + eventName, paymentId, eventName);
        PaymentState currentState = resolvePaymentState(record.getPaymentStatus());
        PaymentState newState = stateMachineService.processPaymentState(paymentId, currentState, event);
        if (newState == currentState) {
            LOG.log(Level.WARNING, "Payment {0} event {1} rejected at state {2}", new Object[]{paymentId, event, currentState});
            ledgerHistoryReserve.markFailed(idempotencyKey, "workflow transition rejected");
            return workflowConflict();
        }
        PaymentRecord updated = paymentRecordService.updatePaymentStatus(paymentId, newState);
        ledgerHistoryReserve.markSuccess(idempotencyKey, paymentId);
        return ResponseEntity.ok(updated);
    }

    @PostMapping("/appeals/{appealId}/events/{event}")
    @Operation(summary = "触发申诉状态事件")
    public ResponseEntity<?> triggerAppealEvent(@PathVariable Long appealId,
                                                @PathVariable AppealProcessEvent event,
                                                @RequestHeader(value = "Idempotency-Key", required = true)
                                                String idempotencyKey,
                                                @Valid @RequestBody(required = false)
                                                WorkflowAppealEventRequest payload) {
        return transaction.execute(status -> appealEventInTransaction(appealId, event, idempotencyKey, payload));
    }

    private ResponseEntity<?> appealEventInTransaction(Long appealId, AppealProcessEvent event,
                                                       String idempotencyKey, WorkflowAppealEventRequest payload) {
        AppealRecord record = appealRecordService.getAppealById(appealId);
        if (record == null) {
            return ResponseEntity.notFound().build();
        }
        String eventName = event.name();
        String reason = payload == null ? null : payload.getReason();
        String eventFingerprint = reason == null ? eventName
                : eventName + "|reason:" + LedgerBodyFingerprint.sha256(reason);
        reserveWorkflow(idempotencyKey, "APPEAL_STATUS",
                "/api/workflow/appeals/" + appealId + "/events/" + eventName, appealId,
                eventFingerprint);
        AppealProcessState currentState = resolveAppealState(record.getProcessStatus());
        AppealProcessState newState = stateMachineService.processAppealState(appealId, currentState, event);
        if (newState == currentState) {
            LOG.log(Level.WARNING, "Appeal {0} event {1} rejected at state {2}", new Object[]{appealId, event, currentState});
            ledgerHistoryReserve.markFailed(idempotencyKey, "workflow transition rejected");
            return workflowConflict();
        }
        AppealRecord updated = appealRecordService.updateProcessStatus(
                appealId, newState, reason);
        ledgerHistoryReserve.markSuccess(idempotencyKey, appealId);
        return ResponseEntity.ok(updated);
    }

    private void reserveWorkflow(String idempotencyKey, String businessType, String url, Long businessId, String eventName) {
        ledgerHistoryReserve.reserve(
                idempotencyKey,
                businessType,
                "POST",
                url,
                LedgerBodyFingerprint.sha256(businessId + "|" + eventName),
                businessId);
    }

    private OffenseProcessState resolveOffenseState(String code) {
        OffenseProcessState state = OffenseProcessState.fromCode(code);
        return state != null ? state : OffenseProcessState.UNPROCESSED;
    }

    private ResponseEntity<ApiResponse<Void>> workflowConflict() {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.error("WORKFLOW_CONFLICT", "该记录已被处理，请刷新页面查看最新状态"));
    }

    private PaymentState resolvePaymentState(String code) {
        PaymentState state = PaymentState.fromCode(code);
        return state != null ? state : PaymentState.UNPAID;
    }

    private AppealProcessState resolveAppealState(String code) {
        AppealProcessState state = AppealProcessState.fromCode(code);
        return state != null ? state : AppealProcessState.UNPROCESSED;
    }
}
