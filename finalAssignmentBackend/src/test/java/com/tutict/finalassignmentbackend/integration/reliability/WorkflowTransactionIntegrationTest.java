package com.tutict.finalassignmentbackend.integration.reliability;

import com.tutict.finalassignmentbackend.controller.business.WorkflowController;
import com.tutict.finalassignmentbackend.config.statemachine.events.*;
import com.tutict.finalassignmentbackend.config.statemachine.states.*;
import com.tutict.finalassignmentbackend.dto.request.WorkflowAppealEventRequest;
import com.tutict.finalassignmentbackend.entity.appeal.AppealRecord;
import com.tutict.finalassignmentbackend.entity.payment.PaymentRecord;
import com.tutict.finalassignmentbackend.entity.system.SysRequestHistory;
import com.tutict.finalassignmentbackend.integration.BaseIntegrationTest;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import com.tutict.finalassignmentbackend.reliability.*;
import com.tutict.finalassignmentbackend.service.appeal.AppealRecordService;
import com.tutict.finalassignmentbackend.service.payment.PaymentRecordService;
import com.tutict.finalassignmentbackend.service.statemachine.StateMachineService;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.security.test.context.support.WithMockUser;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@WithMockUser(roles = "ADMIN")
class WorkflowTransactionIntegrationTest extends BaseIntegrationTest {
    @Autowired WorkflowController controller;
    @Autowired SysRequestHistoryMapper histories;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean PaymentRecordService payments;
    @MockitoBean AppealRecordService appeals;
    @MockitoBean StateMachineService machines;
    @MockitoSpyBean LedgerHistoryReserve reserve;

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM sys_request_history WHERE idempotency_key LIKE 's18-workflow-%'");
    }

    @Test
    void successMarkerFailureRollsBackBothBusinessMutationAndReservation() {
        String key = key();
        String businessKey = fixture();
        stubPayment(businessKey);
        doThrow(new IllegalStateException("marker unavailable")).when(reserve).markSuccess(key, 42L);

        assertThatThrownBy(() -> controller.triggerPaymentEvent(42L, PaymentEvent.COMPLETE_PAYMENT, key))
                .isInstanceOf(IllegalStateException.class);
        assertThat(histories.selectByIdempotencyKey(businessKey).getBusinessStatus()).isEqualTo("BASELINE");
        assertThat(histories.selectByIdempotencyKey(key)).isNull();
    }

    @Test
    void successfulBusinessMutationAndLedgerCommitTogetherAndReplaySkipsStateMachine() {
        String key = key();
        String businessKey = fixture();
        stubPayment(businessKey);
        assertThat(controller.triggerPaymentEvent(42L, PaymentEvent.COMPLETE_PAYMENT, key).getStatusCode().value()).isEqualTo(200);
        assertThat(histories.selectByIdempotencyKey(businessKey).getBusinessStatus()).isEqualTo("CHANGED");
        assertThat(histories.selectByIdempotencyKey(key).getBusinessStatus()).isEqualTo("SUCCESS");
        clearInvocations(machines, payments);
        assertThatThrownBy(() -> controller.triggerPaymentEvent(42L, PaymentEvent.COMPLETE_PAYMENT, key))
                .isInstanceOf(IdempotencyReplayException.class);
        verify(machines, never()).processPaymentState(anyLong(), any(), any());
        verify(payments, never()).updatePaymentStatus(anyLong(), any(PaymentState.class));
    }

    @Test
    void changedAppealReasonWithSameKeyIsPayloadConflict() {
        String key = key();
        AppealRecord record = new AppealRecord();
        record.setAppealId(42L);
        record.setProcessStatus("Under_Review");
        when(appeals.loadForWorkflow(42L)).thenReturn(record);
        when(machines.processAppealState(42L, AppealProcessState.UNDER_REVIEW, AppealProcessEvent.REJECT))
                .thenReturn(AppealProcessState.REJECTED);
        when(appeals.updateProcessStatus(eq(42L), eq(AppealProcessState.REJECTED), anyString())).thenReturn(record);
        WorkflowAppealEventRequest first = new WorkflowAppealEventRequest();
        first.setReason("first reason");
        assertThat(controller.triggerAppealEvent(42L, AppealProcessEvent.REJECT, key, first).getStatusCode().value()).isEqualTo(200);
        WorkflowAppealEventRequest changed = new WorkflowAppealEventRequest();
        changed.setReason("changed reason");
        assertThatThrownBy(() -> controller.triggerAppealEvent(42L, AppealProcessEvent.REJECT, key, changed))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    private void stubPayment(String businessKey) {
        PaymentRecord record = new PaymentRecord();
        record.setPaymentId(42L);
        record.setPaymentStatus("Unpaid");
        when(payments.loadForWorkflow(42L)).thenReturn(record);
        when(payments.loadLegacyWorkflowState(record)).thenReturn(PaymentState.UNPAID);
        when(machines.processPaymentState(42L, PaymentState.UNPAID, PaymentEvent.COMPLETE_PAYMENT)).thenReturn(PaymentState.PAID);
        when(payments.updatePaymentStatus(42L, PaymentState.PAID)).thenAnswer(invocation -> {
            jdbc.update("UPDATE sys_request_history SET business_status='CHANGED' WHERE idempotency_key=?", businessKey);
            return record;
        });
    }

    @Test
    void rejectedTransitionRecordsFailureWithoutChangingBusinessState() {
        String key = key();
        String businessKey = fixture();
        stubPayment(businessKey);
        when(machines.processPaymentState(42L, PaymentState.UNPAID, PaymentEvent.COMPLETE_PAYMENT)).thenReturn(PaymentState.UNPAID);
        assertThat(controller.triggerPaymentEvent(42L, PaymentEvent.COMPLETE_PAYMENT, key).getStatusCode().value()).isEqualTo(409);
        assertThat(histories.selectByIdempotencyKey(businessKey).getBusinessStatus()).isEqualTo("BASELINE");
        assertThat(histories.selectByIdempotencyKey(key).getBusinessStatus()).isEqualTo("FAILED");
    }

    @Test
    void optimisticConflictIsTranslatedOnlyAfterRollback() {
        String key = key();
        String businessKey = fixture();
        stubPayment(businessKey);
        doAnswer(call -> {
            jdbc.update("UPDATE sys_request_history SET business_status='CHANGED' WHERE idempotency_key=?", businessKey);
            throw new com.tutict.finalassignmentbackend.payment.exception.PaymentOptimisticLockException("conflict");
        }).when(payments).updatePaymentStatus(42L, PaymentState.PAID);
        assertThat(controller.triggerPaymentEvent(42L, PaymentEvent.COMPLETE_PAYMENT, key).getStatusCode().value()).isEqualTo(409);
        assertThat(histories.selectByIdempotencyKey(businessKey).getBusinessStatus()).isEqualTo("BASELINE");
        assertThat(histories.selectByIdempotencyKey(key)).isNull();
    }

    @Test
    void appealMarkerFailureRollsBackBusinessAndReservation() {
        String key = key();
        String businessKey = fixture();
        AppealRecord record = new AppealRecord();
        record.setAppealId(42L);
        record.setProcessStatus("Unprocessed");
        when(appeals.loadForWorkflow(42L)).thenReturn(record);
        when(machines.processAppealState(42L, AppealProcessState.UNPROCESSED, AppealProcessEvent.START_REVIEW))
                .thenReturn(AppealProcessState.UNDER_REVIEW);
        when(appeals.updateProcessStatus(42L, AppealProcessState.UNDER_REVIEW, null)).thenAnswer(call -> {
            jdbc.update("UPDATE sys_request_history SET business_status='CHANGED' WHERE idempotency_key=?", businessKey);
            return record;
        });
        doThrow(new IllegalStateException("marker unavailable")).when(reserve).markSuccess(key, 42L);
        assertThatThrownBy(() -> controller.triggerAppealEvent(42L, AppealProcessEvent.START_REVIEW, key, null))
                .isInstanceOf(IllegalStateException.class);
        assertThat(histories.selectByIdempotencyKey(businessKey).getBusinessStatus()).isEqualTo("BASELINE");
        assertThat(histories.selectByIdempotencyKey(key)).isNull();
    }

    @Test
    void historicalNoReasonAppealFingerprintStillReplays() {
        String key = fixture();
        SysRequestHistory history = histories.selectByIdempotencyKey(key);
        history.setBusinessStatus("SUCCESS");
        history.setRequestParams(LedgerBodyFingerprint.sha256("42|START_REVIEW"));
        histories.updateById(history);
        AppealRecord record = new AppealRecord();
        record.setProcessStatus("Under_Review");
        when(appeals.loadForWorkflow(42L)).thenReturn(record);
        assertThatThrownBy(() -> controller.triggerAppealEvent(42L, AppealProcessEvent.START_REVIEW, key, null))
                .isInstanceOf(IdempotencyReplayException.class);
        verify(machines, never()).processAppealState(anyLong(), any(), any());
    }

    private String fixture() {
        String key = key();
        SysRequestHistory history = new SysRequestHistory();
        history.setIdempotencyKey(key);
        history.setBusinessStatus("BASELINE");
        history.setCreatedAt(LocalDateTime.now());
        history.setUpdatedAt(LocalDateTime.now());
        histories.insert(history);
        return key;
    }

    private String key() { return "s18-workflow-" + UUID.randomUUID(); }
}
