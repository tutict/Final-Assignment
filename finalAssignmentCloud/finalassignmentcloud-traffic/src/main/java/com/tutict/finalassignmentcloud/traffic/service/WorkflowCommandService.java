package com.tutict.finalassignmentcloud.traffic.service;

import com.tutict.finalassignmentcloud.traffic.config.statemachine.events.AppealProcessEvent;
import com.tutict.finalassignmentcloud.traffic.config.statemachine.events.OffenseProcessEvent;
import com.tutict.finalassignmentcloud.traffic.config.statemachine.events.PaymentEvent;
import com.tutict.finalassignmentcloud.traffic.config.statemachine.states.AppealProcessState;
import com.tutict.finalassignmentcloud.traffic.config.statemachine.states.OffenseProcessState;
import com.tutict.finalassignmentcloud.traffic.config.statemachine.states.PaymentState;
import com.tutict.finalassignmentcloud.traffic.dto.WorkflowAppealEventRequest;
import com.tutict.finalassignmentcloud.entity.AppealRecord;
import com.tutict.finalassignmentcloud.entity.OffenseRecord;
import com.tutict.finalassignmentcloud.entity.PaymentRecord;
import com.tutict.finalassignmentcloud.reliability.IdempotencyConflictException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException;
import com.tutict.finalassignmentcloud.traffic.reliability.TrafficReliabilityMetrics;
import com.tutict.finalassignmentcloud.traffic.reliability.WorkflowEventLedger;
import com.tutict.finalassignmentcloud.traffic.service.AppealRecordService;
import com.tutict.finalassignmentcloud.traffic.service.OffenseRecordService;
import com.tutict.finalassignmentcloud.traffic.service.PaymentRecordService;
import com.tutict.finalassignmentcloud.traffic.service.statemachine.StateMachineService;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

@org.springframework.stereotype.Service
public class WorkflowCommandService {

    private static final Logger LOG = Logger.getLogger(WorkflowCommandService.class.getName());

    private final StateMachineService stateMachineService;
    private final OffenseRecordService offenseRecordService;
    private final PaymentRecordService paymentRecordService;
    private final AppealRecordService appealRecordService;
    private final WorkflowEventLedger workflowEventLedger;
    private final TrafficReliabilityMetrics metrics;

    public WorkflowCommandService(StateMachineService stateMachineService,
                              OffenseRecordService offenseRecordService,
                              PaymentRecordService paymentRecordService,
                              AppealRecordService appealRecordService,
                              WorkflowEventLedger workflowEventLedger,
                              TrafficReliabilityMetrics metrics) {
        this.stateMachineService = stateMachineService;
        this.offenseRecordService = offenseRecordService;
        this.paymentRecordService = paymentRecordService;
        this.appealRecordService = appealRecordService;
        this.workflowEventLedger = workflowEventLedger;
        this.metrics = metrics;
    }

    @Transactional
    public Result triggerOffenseEvent(Long offenseId,
                                                 OffenseProcessEvent event,
                                                 String idempotencyKey) {
        if (isBlank(idempotencyKey)) {
            return missingKey();
        }
        OffenseRecord record = offenseRecordService.findCurrentById(offenseId);
        if (record == null) {
            return Result.of(Outcome.NOT_FOUND);
        }
        String eventName = event.name();
        try {
            workflowEventLedger.reserve(idempotencyKey, "OFFENSE_STATUS",
                    "/api/workflow/offenses/" + offenseId + "/events/" + eventName, offenseId, eventName);
        } catch (IdempotencyReplayException ex) {
            return Result.of(Outcome.REPLAY);
        } catch (IdempotencyConflictException ex) {
            metrics.idempotencyConflict();
            return Result.of(Outcome.CONFLICT);
        } catch (IdempotencyInProgressException ex) {
            return Result.of(Outcome.IN_PROGRESS);
        }
        OffenseProcessState currentState = resolveOffenseState(record.getProcessStatus());
        OffenseProcessState newState = stateMachineService.processOffenseState(offenseId, currentState, event);
        if (newState == currentState) {
            LOG.log(Level.WARNING, "Offense {0} event {1} rejected at state {2}", new Object[]{offenseId, event, currentState});
            workflowEventLedger.markFailed(idempotencyKey, "workflow transition rejected");
            return workflowConflict();
        }
        try {
            OffenseRecord updated = offenseRecordService.updateProcessStatus(offenseId, newState);
            workflowEventLedger.markSuccess(idempotencyKey, offenseId);
            return new Result(Outcome.APPLIED, updated);
        } catch (IdempotencyConflictException ex) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return Result.of(Outcome.CONFLICT);
        } catch (RuntimeException ex) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            LOG.log(Level.WARNING, "Offense workflow update failed", ex);
            return Result.of(Outcome.FAILED);
        }
    }

    @Transactional
    public Result triggerPaymentEvent(Long paymentId,
                                                 PaymentEvent event,
                                                 String idempotencyKey) {
        if (isBlank(idempotencyKey)) {
            return missingKey();
        }
        PaymentRecord record = paymentRecordService.findWorkflowCurrent(paymentId);
        if (record == null) {
            return Result.of(Outcome.NOT_FOUND);
        }
        String eventName = event.name();
        try {
            workflowEventLedger.reserve(idempotencyKey, "PAYMENT_STATUS",
                    "/api/workflow/payments/" + paymentId + "/events/" + eventName, paymentId, eventName);
        } catch (IdempotencyReplayException ex) {
            return Result.of(Outcome.REPLAY);
        } catch (IdempotencyConflictException ex) {
            metrics.idempotencyConflict();
            return Result.of(Outcome.CONFLICT);
        } catch (IdempotencyInProgressException ex) {
            return Result.of(Outcome.IN_PROGRESS);
        }
        PaymentState currentState = switch (record.getPaymentStatus()) {
            case "Pending", "Failed", "Cancelled" -> PaymentState.UNPAID;
            case "Success" -> PaymentState.PAID;
            case "Refunded" -> PaymentState.UNPAID;
            default -> throw new IllegalArgumentException("Invalid payment attempt status");
        };
        PaymentState newState = stateMachineService.processPaymentState(paymentId, currentState, event);
        if (newState == currentState) {
            LOG.log(Level.WARNING, "Payment {0} event {1} rejected at state {2}", new Object[]{paymentId, event, currentState});
            workflowEventLedger.markFailed(idempotencyKey, "workflow transition rejected");
            return workflowConflict();
        }
        try {
            PaymentRecord updated = paymentRecordService.updatePaymentStatus(paymentId, newState);
            workflowEventLedger.markSuccess(idempotencyKey, paymentId);
            return new Result(Outcome.APPLIED, updated);
        } catch (IdempotencyConflictException ex) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return Result.of(Outcome.CONFLICT);
        } catch (RuntimeException ex) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            LOG.log(Level.WARNING, "Payment workflow update failed", ex);
            return Result.of(Outcome.FAILED);
        }
    }

    @Transactional
    public Result triggerAppealEvent(Long appealId,
                                                AppealProcessEvent event,
                                                String idempotencyKey,
                                                WorkflowAppealEventRequest payload) {
        if (isBlank(idempotencyKey)) {
            return missingKey();
        }
        AppealRecord record = appealRecordService.findCurrentById(appealId);
        if (record == null) {
            return Result.of(Outcome.NOT_FOUND);
        }
        String eventName = event.name();
        try {
            workflowEventLedger.reserve(idempotencyKey, "APPEAL_STATUS",
                    "/api/workflow/appeals/" + appealId + "/events/" + eventName, appealId, eventName,
                    event == AppealProcessEvent.REJECT && payload != null ? payload.getReason() : null);
        } catch (IdempotencyReplayException ex) {
            return Result.of(Outcome.REPLAY);
        } catch (IdempotencyConflictException ex) {
            metrics.idempotencyConflict();
            return Result.of(Outcome.CONFLICT);
        } catch (IdempotencyInProgressException ex) {
            return Result.of(Outcome.IN_PROGRESS);
        }
        AppealProcessState currentState = resolveAppealState(record.getProcessStatus());
        AppealProcessState newState = stateMachineService.processAppealState(appealId, currentState, event);
        if (newState == currentState) {
            LOG.log(Level.WARNING, "Appeal {0} event {1} rejected at state {2}", new Object[]{appealId, event, currentState});
            workflowEventLedger.markFailed(idempotencyKey, "workflow transition rejected");
            return workflowConflict();
        }
        try {
            AppealRecord updated = appealRecordService.updateProcessStatus(
                    appealId, newState, payload == null ? null : payload.getReason());
            workflowEventLedger.markSuccess(idempotencyKey, appealId);
            return new Result(Outcome.APPLIED, updated);
        } catch (IdempotencyConflictException ex) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return Result.of(Outcome.CONFLICT);
        } catch (RuntimeException ex) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            LOG.log(Level.WARNING, "Appeal workflow update failed", ex);
            return Result.of(Outcome.FAILED);
        }
    }

    public enum Outcome { APPLIED, REPLAY, CONFLICT, IN_PROGRESS, NOT_FOUND, MISSING_KEY, FAILED }
    public record Result(Outcome outcome, Object value) {
        public static Result of(Outcome outcome) { return new Result(outcome, null); }
    }
    private static Result missingKey() { return Result.of(Outcome.MISSING_KEY); }
    private static Result workflowConflict() { return Result.of(Outcome.CONFLICT); }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private OffenseProcessState resolveOffenseState(String code) {
        OffenseProcessState state = OffenseProcessState.fromCode(code);
        if (state == null) throw new IllegalStateException("Unknown offense state");
        return state;
    }

    private AppealProcessState resolveAppealState(String code) {
        AppealProcessState state = AppealProcessState.fromCode(code);
        if (state == null) throw new IllegalStateException("Unknown appeal state");
        return state;
    }
}
