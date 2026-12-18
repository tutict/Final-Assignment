package com.tutict.finalassignmentbackend.integration.reliability;

import static org.assertj.core.api.Assertions.assertThat;

import com.tutict.finalassignmentbackend.entity.system.SysRequestHistory;
import com.tutict.finalassignmentbackend.integration.BaseIntegrationTest;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class SysRequestHistoryMapperProtocolIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private SysRequestHistoryMapper historyMapper;

    @Test
    void claimProcessingOnlySucceedsOnceForTheObservedSnapshot() {
        String key = "it-claim-" + UUID.randomUUID();
        SysRequestHistory inserted = newHistory(key, "FAILED", "sha256:payload");
        historyMapper.insert(inserted);
        SysRequestHistory observed = historyMapper.selectByIdempotencyKey(key);

        LocalDateTime now = LocalDateTime.now();
        assertThat(historyMapper.claimProcessing(
                observed.getId(), "PAYMENT_STATUS", "POST", "/api/workflow/payments/1/events/PAY",
                "sha256:payload", 1L, now, "SUCCESS", observed.getUpdatedAt())).isZero();
        assertThat(historyMapper.claimProcessing(
                observed.getId(), "PAYMENT_STATUS", "POST", "/api/workflow/payments/1/events/PAY",
                "sha256:payload", 1L, now, "FAILED", observed.getUpdatedAt().plusSeconds(1))).isZero();

        int first = historyMapper.claimProcessing(
                observed.getId(), "PAYMENT_STATUS", "POST", "/api/workflow/payments/1/events/PAY",
                "sha256:payload", 1L, now, "FAILED", observed.getUpdatedAt());
        int second = historyMapper.claimProcessing(
                observed.getId(), "PAYMENT_STATUS", "POST", "/api/workflow/payments/1/events/PAY",
                "sha256:payload", 1L, now, "FAILED", observed.getUpdatedAt());

        assertThat(first).isEqualTo(1);
        assertThat(second).isZero();
        SysRequestHistory after = historyMapper.selectByIdempotencyKey(key);
        assertThat(after.getBusinessStatus()).isEqualTo("PROCESSING");
        assertThat(after.getBusinessType()).isEqualTo("PAYMENT_STATUS");
        assertThat(after.getBusinessId()).isEqualTo(1L);
    }

    @Test
    void markFailedIfNotSuccessNeverOverwritesSuccessRow() {
        String successKey = "it-success-" + UUID.randomUUID();
        historyMapper.insert(newHistory(successKey, "SUCCESS", "sha256:done"));
        SysRequestHistory success = historyMapper.selectByIdempotencyKey(successKey);

        int successRows = historyMapper.markFailedIfNotSuccess(
                success.getId(), "late failure", LocalDateTime.now());
        SysRequestHistory unchanged = historyMapper.selectByIdempotencyKey(successKey);

        assertThat(successRows).isZero();
        assertThat(unchanged.getBusinessStatus()).isEqualTo("SUCCESS");
        assertThat(unchanged.getRequestParams()).isEqualTo("sha256:done");

        String processingKey = "it-processing-" + UUID.randomUUID();
        historyMapper.insert(newHistory(processingKey, "PROCESSING", "sha256:work"));
        SysRequestHistory processing = historyMapper.selectByIdempotencyKey(processingKey);

        int processingRows = historyMapper.markFailedIfNotSuccess(
                processing.getId(), "business failed", LocalDateTime.now());
        SysRequestHistory failed = historyMapper.selectByIdempotencyKey(processingKey);

        assertThat(processingRows).isEqualTo(1);
        assertThat(failed.getBusinessStatus()).isEqualTo("FAILED");
        assertThat(failed.getRequestParams()).isEqualTo("business failed");
    }

    private static SysRequestHistory newHistory(String key, String status, String params) {
        SysRequestHistory history = new SysRequestHistory();
        history.setIdempotencyKey(key);
        history.setBusinessStatus(status);
        history.setRequestParams(params);
        history.setRequestMethod("POST");
        history.setRequestUrl("/api/test/" + key);
        history.setCreatedAt(LocalDateTime.now());
        history.setUpdatedAt(LocalDateTime.now());
        return history;
    }
}
