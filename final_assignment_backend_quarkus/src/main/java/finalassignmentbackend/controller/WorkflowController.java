package finalassignmentbackend.controller;

import finalassignmentbackend.config.statemachine.events.*;
import finalassignmentbackend.config.statemachine.states.*;
import finalassignmentbackend.dto.WorkflowAppealEventRequest;
import finalassignmentbackend.entity.*;
import finalassignmentbackend.reliability.*;
import finalassignmentbackend.service.appeal.AppealManagementService;
import finalassignmentbackend.service.offense.OffenseRecordService;
import finalassignmentbackend.service.payment.PaymentRecordService;
import finalassignmentbackend.service.statemachine.StateMachineService;
import io.smallrye.common.annotation.RunOnVirtualThread;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.*;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import java.util.Map;

@Path("/api/workflow")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name="Workflow Engine",description="State machine driven workflow endpoints")
@RolesAllowed({"SUPER_ADMIN","ADMIN","TRAFFIC_POLICE","FINANCE","APPEAL_REVIEWER"})
public class WorkflowController {
    @Inject StateMachineService stateMachineService;
    @Inject OffenseRecordService offenseRecordService;
    @Inject PaymentRecordService paymentRecordService;
    @Inject AppealManagementService appealManagementService;
    @Inject LedgerHttp ledgerHttp;

    @POST
    @Path("/offenses/{offenseId}/events/{event}")
    @RunOnVirtualThread
    public Response triggerOffenseEvent(@PathParam("offenseId") Long offenseId,@PathParam("event") OffenseProcessEvent event) {
        return ledgerHttp.write(null,new LedgerScope("OFFENSE_STATUS","POST","/api/workflow/offenses/"+offenseId),event,()->{
            OffenseRecord original=offenseRecordService.findById(offenseId);
            if(original==null)return Response.status(404).build();
            OffenseProcessState current=OffenseProcessState.fromCode(original.getProcessStatus());
            if(current==null)return workflowConflict();
            OffenseProcessState next=stateMachineService.processOffenseState(offenseId,current,event);
            if(next==current)return workflowConflict();
            return Response.ok(offenseRecordService.updateProcessStatusFrom(original,next)).build();
        });
    }

    @POST
    @Path("/payments/{paymentId}/events/{event}")
    @RunOnVirtualThread
    public Response triggerPaymentEvent(@PathParam("paymentId") Long paymentId,@PathParam("event") PaymentEvent event,@HeaderParam("Idempotency-Key") String key) {
        if(key==null||key.isBlank())return missingKey();
        return ledgerHttp.write(key,new LedgerScope("PAYMENT_STATUS","POST","/api/workflow/payments/"+paymentId+"/events/"+event.name()),event,()->{
            PaymentRecord original=paymentRecordService.findById(paymentId);
            if(original==null)return Response.status(404).build();
            PaymentState current=resolvePaymentState(original.getPaymentStatus());
            if(current==null)return workflowConflict();
            PaymentState next=stateMachineService.processPaymentState(paymentId,current,event);
            if(next==current)return workflowConflict();
            return Response.ok(paymentRecordService.updatePaymentStatusFrom(original,next.getCode())).build();
        });
    }

    @POST
    @Path("/appeals/{appealId}/events/{event}")
    @RunOnVirtualThread
    public Response triggerAppealEvent(@PathParam("appealId") Long appealId,@PathParam("event") AppealProcessEvent event,@HeaderParam("Idempotency-Key") String key,WorkflowAppealEventRequest payload) {
        if(key==null||key.isBlank())return missingKey();
        String reason=payload==null?null:payload.getReason();
        if(reason!=null&&reason.trim().length()>500)return Response.status(400).entity(Map.of("errorCode","VALIDATION_ERROR","message","驳回原因不能超过 500 字")).build();
        return ledgerHttp.write(key,new LedgerScope("APPEAL_STATUS","POST","/api/workflow/appeals/"+appealId+"/events/"+event.name()),payload,()->{
            AppealRecord original=appealManagementService.getAppealById(appealId);
            if(original==null)return Response.status(404).build();
            AppealProcessState current=AppealProcessState.fromCode(original.getProcessStatus());
            if(current==null)return workflowConflict();
            AppealProcessState next=stateMachineService.processAppealState(appealId,current,event);
            if(next==current)return workflowConflict();
            return Response.ok(appealManagementService.updateProcessStatusFrom(original,next,reason)).build();
        });
    }

    private static PaymentState resolvePaymentState(String code) {
        PaymentState state=PaymentState.fromCode(code);
        if(state!=null)return state;
        if("Pending".equalsIgnoreCase(code))return PaymentState.UNPAID;
        if("Success".equalsIgnoreCase(code))return PaymentState.PAID;
        return null;
    }
    private static Response missingKey() {
        return Response.status(400).entity(Map.of("errorCode","MISSING_HEADER","message","Missing required header: Idempotency-Key")).build();
    }
    private static Response workflowConflict() {
        return Response.status(409).entity(Map.of("errorCode","WORKFLOW_CONFLICT","message","该记录已被处理，请刷新页面查看最新状态")).build();
    }
}
