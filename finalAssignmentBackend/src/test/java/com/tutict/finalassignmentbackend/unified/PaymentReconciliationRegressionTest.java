package com.tutict.finalassignmentbackend.unified;

import com.tutict.finalassignmentbackend.entity.offense.FineRecord;
import com.tutict.finalassignmentbackend.entity.payment.PaymentRecord;
import com.tutict.finalassignmentbackend.mapper.offense.FineRecordMapper;
import com.tutict.finalassignmentbackend.mapper.payment.PaymentRecordMapper;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import com.tutict.finalassignmentbackend.reliability.ReliabilityMetrics;
import com.tutict.finalassignmentbackend.repository.PaymentRecordSearchRepository;
import com.tutict.finalassignmentbackend.security.crypto.SensitiveDataPersistenceService;
import com.tutict.finalassignmentbackend.service.payment.PaymentRecordService;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import java.math.BigDecimal;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PaymentReconciliationRegressionTest {
    private final PaymentRecordMapper payments = mock(PaymentRecordMapper.class);
    private final FineRecordMapper fines = mock(FineRecordMapper.class);
    private final SysRequestHistoryMapper histories = mock(SysRequestHistoryMapper.class);
    private final PaymentRecordService service = new PaymentRecordService(payments, fines,
            histories, mock(PaymentRecordSearchRepository.class),
            mock(ApplicationEventPublisher.class), mock(SensitiveDataPersistenceService.class), mock(ReliabilityMetrics.class));
    private FineRecord fine() {
        var fine = new FineRecord(); fine.setFineId(1L); fine.setDriverId(1L);
        fine.setTotalAmount(new BigDecimal("100")); fine.setPaymentStatus("Paid"); fine.setPaidAmount(new BigDecimal("100"));
        when(fines.selectById(1L)).thenReturn(fine);
        when(fines.updateById(any(FineRecord.class))).thenReturn(1);
        when(fines.selectForReconciliation(1L)).thenReturn(fine); return fine;
    }
    private PaymentRecord payment() {
        var payment = new PaymentRecord(); payment.setPaymentId(1L); payment.setFineId(1L);
        payment.setPaymentAmount(new BigDecimal("100")); payment.setRefundAmount(new BigDecimal("60"));
        payment.setPaymentStatus("Success"); payment.setPayerName("Synthetic payer"); payment.setPaymentMethod("Other");
        return payment;
    }
    @Test void successfulPaymentCountsNetAfterPartialRefund() {
        var fine = fine(); var payment = payment();
        when(payments.selectList(any())).thenReturn(List.of(payment));
        service.createPaymentRecord(payment);
        assertThat(fine.getPaidAmount()).isEqualByComparingTo("40");
        assertThat(fine.getUnpaidAmount()).isEqualByComparingTo("60");
        assertThat(fine.getPaymentStatus()).isEqualTo("Partial");
    }
    @Test void updatingToRefundedReconcilesFine() {
        var fine = fine(); var payment = payment(); payment.setPaymentStatus("Refunded"); payment.setRefundAmount(new BigDecimal("100"));
        when(payments.selectById(1L)).thenReturn(payment);
        when(payments.updateById(any(PaymentRecord.class))).thenReturn(1);
        when(payments.selectList(any())).thenReturn(List.of());
        service.updatePaymentRecord(payment);
        verify(fines).updateById(fine);
        assertThat(fine.getPaidAmount()).isEqualByComparingTo("0");
        assertThat(fine.getUnpaidAmount()).isEqualByComparingTo("100");
    }
    @Test void deletingPaymentReconcilesFine() {
        var fine = fine(); var payment = payment();
        when(payments.selectById(1L)).thenReturn(payment);
        when(payments.deleteObservedPayment(payment)).thenReturn(1);
        when(payments.selectList(any())).thenReturn(List.of());
        service.deletePaymentRecord(1L);
        verify(fines).updateById(fine);
        assertThat(fine.getPaidAmount()).isEqualByComparingTo("0");
    }
    @Test void serviceRejectsRefundGreaterThanPaymentBeforeWriting() {
        fine(); var payment = payment(); payment.setRefundAmount(new BigDecimal("101"));
        assertThatThrownBy(() -> service.createPaymentRecord(payment)).isInstanceOf(IllegalArgumentException.class);
        verify(payments, never()).insert(any(PaymentRecord.class));
    }
    @Test void serviceRejectsNegativePaymentBeforeWriting() {
        fine(); var payment = payment(); payment.setPaymentAmount(new BigDecimal("-1"));
        assertThatThrownBy(() -> service.createPaymentRecord(payment)).isInstanceOf(IllegalArgumentException.class);
        verify(payments, never()).insert(any(PaymentRecord.class));
    }
    @Test void legacyPaidCommandCannotWriteSuccessAgain() {
        fine();
        var payment = payment(); when(payments.selectById(1L)).thenReturn(payment);
        when(payments.updateById(any(PaymentRecord.class))).thenReturn(1);
        assertThatThrownBy(() -> service.updatePaymentStatus(1L,
                com.tutict.finalassignmentbackend.config.statemachine.states.PaymentState.PAID))
                .isInstanceOf(com.tutict.finalassignmentbackend.payment.exception.PaymentOptimisticLockException.class);
        verify(payments, never()).updateById(any(PaymentRecord.class));
    }
    @Test void legacyFingerprintCannotReplayChangedRefund() {
        fine(); var request = payment(); request.setPaymentId(null);
        var stored = payment(); stored.setRefundAmount(BigDecimal.ZERO);
        var history = new com.tutict.finalassignmentbackend.entity.system.SysRequestHistory();
        history.setBusinessId(1L); history.setBusinessStatus("SUCCESS");
        history.setRequestParams(com.tutict.finalassignmentbackend.reliability.LedgerBodyFingerprint.sha256("1|100|Other|Synthetic payer|Success"));
        when(histories.selectByIdempotencyKey("legacy")).thenReturn(history);
        when(payments.selectById(1L)).thenReturn(stored);
        assertThatThrownBy(() -> service.createPaymentRecord(request, "legacy"))
                .isInstanceOf(com.tutict.finalassignmentbackend.reliability.IdempotencyConflictException.class);
        verify(payments, never()).insert(any(PaymentRecord.class));
    }
    @Test void legacyFingerprintReplaysUnchangedPersistedRequest() {
        fine(); var request = payment(); request.setPaymentId(null); request.setRefundAmount(BigDecimal.ZERO);
        var stored = payment(); stored.setRefundAmount(BigDecimal.ZERO);
        var history = new com.tutict.finalassignmentbackend.entity.system.SysRequestHistory();
        history.setBusinessId(1L); history.setBusinessStatus("SUCCESS");
        history.setRequestParams(com.tutict.finalassignmentbackend.reliability.LedgerBodyFingerprint.sha256("1|100|Other|Synthetic payer|Success"));
        when(histories.selectByIdempotencyKey("legacy")).thenReturn(history);
        when(payments.selectById(1L)).thenReturn(stored);
        assertThatThrownBy(() -> service.createPaymentRecord(request, "legacy"))
                .isInstanceOf(com.tutict.finalassignmentbackend.reliability.IdempotencyReplayException.class);
        verify(payments, never()).insert(any(PaymentRecord.class));
    }
    @Test void missingFineCannotAcceptPayment() {
        assertThatThrownBy(() -> service.createPaymentRecord(payment()))
                .isInstanceOf(com.tutict.finalassignmentbackend.exception.EntityNotFoundException.class);
        verify(payments, never()).insert(any(PaymentRecord.class));
    }
    @Test void refundedFineUpdatesItsSearchProjection() {
        var index = mock(com.tutict.finalassignmentbackend.repository.FineRecordSearchRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "fineRecordSearchRepository", index);
        fine(); var payment = payment(); payment.setRefundAmount(new BigDecimal("100")); payment.setPaymentStatus("Refunded");
        when(payments.selectById(1L)).thenReturn(payment);
        when(payments.updateById(any(PaymentRecord.class))).thenReturn(1);
        when(payments.selectList(any())).thenReturn(List.of(payment));
        service.updatePaymentRecord(payment);
        var document = org.mockito.ArgumentCaptor.forClass(com.tutict.finalassignmentbackend.entity.elastic.FineRecordDocument.class);
        verify(index).save(document.capture());
        assertThat(document.getValue().getPaidAmount()).isEqualByComparingTo("0");
        assertThat(document.getValue().getUnpaidAmount()).isEqualByComparingTo("100");
    }
    @Test void waivedFineStillReconcilesNetRefundAmount() {
        var fine = fine(); fine.setPaymentStatus("Waived"); fine.setUnpaidAmount(BigDecimal.ZERO);
        var payment = payment();
        when(payments.selectById(1L)).thenReturn(payment);
        when(payments.updateById(any(PaymentRecord.class))).thenReturn(1);
        when(payments.selectList(any())).thenReturn(List.of(payment));
        service.updatePaymentRecord(payment);
        assertThat(fine.getPaidAmount()).isEqualByComparingTo("40");
        assertThat(fine.getUnpaidAmount()).isEqualByComparingTo("0");
        assertThat(fine.getPaymentStatus()).isEqualTo("Waived");
    }
    @Test void deletionCannotIgnoreChangedFineOrVersion() {
        fine(); var observed = payment(); observed.setVersion(0);
        when(payments.selectById(1L)).thenReturn(observed);
        // The old unconditional delete would delete a reassigned row instead of rejecting it.
        when(payments.deleteById(1L)).thenReturn(1);
        when(payments.selectList(any())).thenReturn(List.of());
        assertThatThrownBy(() -> service.deletePaymentRecord(1L))
                .isInstanceOf(com.tutict.finalassignmentbackend.payment.exception.PaymentOptimisticLockException.class);
        verify(payments, never()).deleteById(1L);
    }
}
