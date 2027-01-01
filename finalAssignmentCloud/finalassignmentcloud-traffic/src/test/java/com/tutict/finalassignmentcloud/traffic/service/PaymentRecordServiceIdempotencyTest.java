package com.tutict.finalassignmentcloud.traffic.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tutict.finalassignmentcloud.entity.PaymentRecord;
import com.tutict.finalassignmentcloud.entity.SysRequestHistory;
import com.tutict.finalassignmentcloud.reliability.IdempotencyInProgressException;
import com.tutict.finalassignmentcloud.reliability.IdempotencyReplayException;
import com.tutict.finalassignmentcloud.reliability.LedgerFingerprint;
import com.tutict.finalassignmentcloud.traffic.mapper.PaymentRecordMapper;
import com.tutict.finalassignmentcloud.traffic.mapper.SysRequestHistoryMapper;
import com.tutict.finalassignmentcloud.traffic.realtime.BusinessEventPublisher;
import com.tutict.finalassignmentcloud.traffic.repository.PaymentRecordSearchRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.kafka.core.KafkaTemplate;

class PaymentRecordServiceIdempotencyTest {

    private SysRequestHistoryMapper historyMapper;
    private PaymentRecordService service;

    @BeforeEach
    void setUp() {
        historyMapper = mock(SysRequestHistoryMapper.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<io.micrometer.core.instrument.MeterRegistry> meterProvider = mock(ObjectProvider.class);
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        service = new PaymentRecordService(mock(PaymentRecordMapper.class), historyMapper,
                mock(PaymentRecordSearchRepository.class), kafkaTemplate, new ObjectMapper(),
                mock(BusinessEventPublisher.class), meterProvider);
    }

    @Test
    void retryClaimsRowWithCompareAndSetInsteadOfBlindUpdateById() {
        SysRequestHistory existing = history("FAILED", fingerprint(), LocalDateTime.now());
        when(historyMapper.selectOne(any(Wrapper.class))).thenReturn(existing);
        when(historyMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        service.checkAndInsertIdempotency("pay-key", record(), "create");

        verify(historyMapper).update(isNull(), any(Wrapper.class));
    }

    @Test
    void retryThatLosesCompareAndSetReportsInProgress() {
        SysRequestHistory existing = history("FAILED", fingerprint(), LocalDateTime.now());
        when(historyMapper.selectOne(any(Wrapper.class))).thenReturn(existing);
        when(historyMapper.update(isNull(), any(Wrapper.class))).thenReturn(0);

        assertThrows(IdempotencyInProgressException.class,
                () -> service.checkAndInsertIdempotency("pay-key", record(), "create"));
    }

    @Test
    void concurrentInsertIsAbsorbedByCurrentRead() {
        SysRequestHistory processing = history("PROCESSING", fingerprint(), LocalDateTime.now());
        when(historyMapper.selectOne(any(Wrapper.class))).thenReturn(null, processing);
        when(historyMapper.insert(any(SysRequestHistory.class)))
                .thenThrow(new DuplicateKeyException("uk_idempotency_key"));

        assertThrows(IdempotencyInProgressException.class,
                () -> service.checkAndInsertIdempotency("pay-key", record(), "create"));
    }

    @Test
    void sameFingerprintReplays() {
        SysRequestHistory done = history("SUCCESS", fingerprint(), LocalDateTime.now());
        when(historyMapper.selectOne(any(Wrapper.class))).thenReturn(done);

        assertThrows(IdempotencyReplayException.class,
                () -> service.checkAndInsertIdempotency("pay-key", record(), "create"));
    }

    private static SysRequestHistory history(String status, String fingerprint, LocalDateTime updatedAt) {
        SysRequestHistory history = new SysRequestHistory();
        history.setIdempotencyKey("pay-key");
        history.setBusinessType("PAYMENT_CREATE");
        history.setBusinessStatus(status);
        history.setRequestParams(fingerprint);
        history.setCreatedAt(updatedAt.minusSeconds(5));
        history.setUpdatedAt(updatedAt);
        return history;
    }

    private static PaymentRecord record() {
        PaymentRecord record = new PaymentRecord();
        record.setFineId(10L);
        record.setPaymentAmount(new BigDecimal("100.00"));
        record.setPaymentMethod("CASH");
        record.setPayerName("Alice");
        record.setPaymentStatus("PENDING");
        return record;
    }

    private static String fingerprint() {
        return com.tutict.finalassignmentcloud.reliability.CommandFingerprint.of(null, 10L, null, null,
                new BigDecimal("1E+2"), "Cash", null, "Alice", null, null, null, null, null, null, null,
                "Pending", null, null, null, null, null);
    }
}
