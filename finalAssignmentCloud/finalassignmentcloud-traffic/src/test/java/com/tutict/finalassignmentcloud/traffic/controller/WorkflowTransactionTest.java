package com.tutict.finalassignmentcloud.traffic.controller;

import com.tutict.finalassignmentcloud.common.transaction.AfterCommit;
import com.tutict.finalassignmentcloud.entity.AppealRecord;
import com.tutict.finalassignmentcloud.entity.OffenseRecord;
import com.tutict.finalassignmentcloud.entity.PaymentRecord;
import com.tutict.finalassignmentcloud.traffic.config.statemachine.events.*;
import com.tutict.finalassignmentcloud.traffic.config.statemachine.states.*;
import com.tutict.finalassignmentcloud.traffic.reliability.TrafficReliabilityMetrics;
import com.tutict.finalassignmentcloud.traffic.reliability.WorkflowEventLedger;
import com.tutict.finalassignmentcloud.traffic.service.*;
import com.tutict.finalassignmentcloud.traffic.service.statemachine.StateMachineService;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorkflowTransactionTest {
    enum Flow { OFFENSE, PAYMENT, APPEAL }

    @ParameterizedTest
    @EnumSource(Flow.class)
    void ledgerFailureRollsBackBusinessChangeAndSuppressesAfterCommit(Flow flow) {
        Fixture fixture = new Fixture(flow);
        doThrow(new IllegalStateException("ledger write failed")).when(fixture.ledger).markSuccess("key", 1L);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, fixture.invoke().getStatusCode());

        assertEquals("ORIGINAL", fixture.tx.business);
        assertEquals("ABSENT", fixture.tx.ledger);
        assertEquals(1, fixture.tx.rollbacks);
        assertEquals(0, fixture.effects.get());
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }

    @ParameterizedTest
    @EnumSource(Flow.class)
    void successfulWorkflowCommitsLedgerAndThenPublishes(Flow flow) {
        Fixture fixture = new Fixture(flow);
        doAnswer(call -> { fixture.tx.ledger = "SUCCESS"; return null; })
                .when(fixture.ledger).markSuccess("key", 1L);

        assertEquals(HttpStatus.OK, fixture.invoke().getStatusCode());

        assertEquals("UPDATED", fixture.tx.business);
        assertEquals("SUCCESS", fixture.tx.ledger);
        assertEquals(1, fixture.tx.commits);
        assertEquals(0, fixture.tx.rollbacks);
        assertEquals(1, fixture.effects.get());
    }

    private static final class Fixture {
        final WorkflowEventLedger ledger = mock(WorkflowEventLedger.class);
        final SnapshotTransactionManager tx = new SnapshotTransactionManager();
        final AtomicInteger effects = new AtomicInteger();
        final Flow flow;
        final WorkflowController controller;

        Fixture(Flow flow) {
            this.flow = flow;
            StateMachineService machine = mock(StateMachineService.class);
            OffenseRecordService offenses = mock(OffenseRecordService.class);
            PaymentRecordService payments = mock(PaymentRecordService.class);
            AppealRecordService appeals = mock(AppealRecordService.class);
            OffenseRecord offense = new OffenseRecord();
            offense.setProcessStatus(OffenseProcessState.UNPROCESSED.getCode());
            PaymentRecord payment = new PaymentRecord();
            payment.setPaymentStatus("Pending");
            AppealRecord appeal = new AppealRecord();
            appeal.setProcessStatus(AppealProcessState.UNPROCESSED.getCode());
            when(offenses.findCurrentById(1L)).thenReturn(offense);
            when(payments.findWorkflowCurrent(1L)).thenReturn(payment);
            when(appeals.findCurrentById(1L)).thenReturn(appeal);
            when(machine.processOffenseState(anyLong(), any(), any())).thenReturn(OffenseProcessState.PROCESSING);
            when(machine.processPaymentState(anyLong(), any(), any())).thenReturn(PaymentState.PAID);
            when(machine.processAppealState(anyLong(), any(), any())).thenReturn(AppealProcessState.UNDER_REVIEW);
            when(offenses.updateProcessStatus(anyLong(), any())).thenAnswer(call -> { update(); return offense; });
            when(payments.updatePaymentStatus(anyLong(), any())).thenAnswer(call -> { update(); return payment; });
            when(appeals.updateProcessStatus(anyLong(), any(), any())).thenAnswer(call -> { update(); return appeal; });
            doAnswer(call -> { tx.ledger = "PROCESSING"; return null; }).when(ledger)
                    .reserve(anyString(), anyString(), anyString(), anyLong(), anyString());
            doAnswer(call -> { tx.ledger = "PROCESSING"; return null; }).when(ledger)
                    .reserve(anyString(), anyString(), anyString(), anyLong(), anyString(), nullable(String.class));
            doAnswer(call -> { tx.ledger = "FAILED"; return null; }).when(ledger).markFailed(anyString(), anyString());
            WorkflowCommandService target = new WorkflowCommandService(machine, offenses, payments, appeals, ledger,
                    mock(TrafficReliabilityMetrics.class));
            ProxyFactory proxy = new ProxyFactory(target);
            proxy.setProxyTargetClass(true);
            proxy.addAdvice(new TransactionInterceptor(tx, new AnnotationTransactionAttributeSource()));
            controller = new WorkflowController((WorkflowCommandService) proxy.getProxy());
        }

        void update() {
            tx.business = "UPDATED";
            AfterCommit.execute(new TransactionSynchronization() {
                @Override public void afterCommit() { effects.incrementAndGet(); }
            });
        }

        ResponseEntity<?> invoke() {
            return switch (flow) {
                case OFFENSE -> controller.triggerOffenseEvent(1L, OffenseProcessEvent.START_PROCESSING, "key");
                case PAYMENT -> controller.triggerPaymentEvent(1L, PaymentEvent.COMPLETE_PAYMENT, "key");
                case APPEAL -> controller.triggerAppealEvent(1L, AppealProcessEvent.START_REVIEW, "key", null);
            };
        }
    }

    /** Actual Spring transaction interception/synchronization; in-memory resource isolates DB prerequisites. */
    private static final class SnapshotTransactionManager extends AbstractPlatformTransactionManager {
        String business = "ORIGINAL";
        String ledger = "ABSENT";
        String businessBefore;
        String ledgerBefore;
        int commits;
        int rollbacks;
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, TransactionDefinition definition) {
            businessBefore = business;
            ledgerBefore = ledger;
        }
        @Override protected void doCommit(DefaultTransactionStatus status) { commits++; }
        @Override protected void doRollback(DefaultTransactionStatus status) {
            rollbacks++;
            business = businessBefore;
            ledger = ledgerBefore;
        }
    }
}
