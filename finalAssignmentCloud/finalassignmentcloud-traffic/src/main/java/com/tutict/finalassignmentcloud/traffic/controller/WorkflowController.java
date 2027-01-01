package com.tutict.finalassignmentcloud.traffic.controller;

import com.tutict.finalassignmentcloud.traffic.service.*;
import com.tutict.finalassignmentcloud.traffic.service.statemachine.StateMachineService;
import com.tutict.finalassignmentcloud.traffic.config.statemachine.events.*;
import com.tutict.finalassignmentcloud.traffic.dto.WorkflowAppealEventRequest;
import com.tutict.finalassignmentcloud.traffic.reliability.*;
import jakarta.annotation.security.RolesAllowed;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/workflow")
@RolesAllowed({"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE", "FINANCE", "APPEAL_REVIEWER"})
public class WorkflowController {
    private final WorkflowCommandService commands;
    @Autowired public WorkflowController(WorkflowCommandService commands) { this.commands = commands; }
    /** Compatibility construction for isolated transaction fixtures. */
    public WorkflowController(StateMachineService states, OffenseRecordService offenses, PaymentRecordService payments,
                              AppealRecordService appeals, WorkflowEventLedger ledger, TrafficReliabilityMetrics metrics) {
        this(new WorkflowCommandService(states, offenses, payments, appeals, ledger, metrics));
    }
    @PostMapping("/offenses/{offenseId}/events/{event}")
    public ResponseEntity<?> triggerOffenseEvent(@PathVariable Long offenseId, @PathVariable OffenseProcessEvent event,
            @RequestHeader(value="Idempotency-Key", required=false) String key) {
        return response(commands.triggerOffenseEvent(offenseId, event, key));
    }
    @PostMapping("/payments/{paymentId}/events/{event}")
    public ResponseEntity<?> triggerPaymentEvent(@PathVariable Long paymentId, @PathVariable PaymentEvent event,
            @RequestHeader(value="Idempotency-Key", required=false) String key) {
        return response(commands.triggerPaymentEvent(paymentId, event, key));
    }
    @PostMapping("/appeals/{appealId}/events/{event}")
    public ResponseEntity<?> triggerAppealEvent(@PathVariable Long appealId, @PathVariable AppealProcessEvent event,
            @RequestHeader(value="Idempotency-Key", required=false) String key,
            @Valid @RequestBody(required=false) WorkflowAppealEventRequest payload) {
        return response(commands.triggerAppealEvent(appealId, event, key, payload));
    }
    private ResponseEntity<?> response(WorkflowCommandService.Result result) {
        return switch (result.outcome()) {
            case APPLIED -> ResponseEntity.ok(result.value());
            case REPLAY -> ResponseEntity.status(208).build();
            case NOT_FOUND -> ResponseEntity.notFound().build();
            case FAILED -> ResponseEntity.internalServerError().build();
            case MISSING_KEY -> ResponseEntity.badRequest().body(Map.of("errorCode", "MISSING_HEADER",
                    "message", "Missing required header: Idempotency-Key"));
            case IN_PROGRESS -> ResponseEntity.status(409).header("Retry-After", "1").build();
            case CONFLICT -> ResponseEntity.status(409).body(Map.of("errorCode", "WORKFLOW_CONFLICT",
                    "message", "该记录已被处理，请刷新页面查看最新状态"));
        };
    }
}
