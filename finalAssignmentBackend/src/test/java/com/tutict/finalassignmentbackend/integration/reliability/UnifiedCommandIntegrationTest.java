package com.tutict.finalassignmentbackend.integration.reliability;

import com.tutict.finalassignmentbackend.common.idempotency.IdempotentCommandExecutor;
import com.tutict.finalassignmentbackend.integration.BaseIntegrationTest;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import com.tutict.finalassignmentbackend.reliability.LedgerHistoryReserve;
import com.tutict.finalassignmentbackend.entity.system.SysRequestHistory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class UnifiedCommandIntegrationTest extends BaseIntegrationTest {
    @Autowired IdempotentCommandExecutor commands;
    @Autowired SysRequestHistoryMapper histories;
    @Autowired JdbcTemplate jdbc;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @MockitoSpyBean LedgerHistoryReserve ledger;
    @AfterEach void cleanup() { jdbc.update("DELETE FROM sys_request_history WHERE idempotency_key LIKE 'u-command-%'"); }

    @Test void sharedCommandRollsBackMutationAndClaimWhenSuccessMarkerFails() {
        String key = key(); String fixture = key();
        histories.insert(row(fixture));
        doThrow(new IllegalStateException("marker failure")).when(ledger).markSuccess(key, 42L);
        assertThatThrownBy(() -> commands.execute(key, "TEST_COMMAND", "/test", "sha256:fixture", () -> {
            jdbc.update("UPDATE sys_request_history SET business_status='CHANGED' WHERE idempotency_key=?", fixture);
            return 42L;
        }, value -> value, null)).isInstanceOf(IllegalStateException.class);
        assertThat(histories.selectByIdempotencyKey(key)).isNull();
        assertThat(histories.selectByIdempotencyKey(fixture).getBusinessStatus()).isEqualTo("FAILED");
    }

    @Test void concurrentRetriesCanClaimAnObservedFailedRowOnlyOnce() throws Exception {
        var history = row(key()); histories.insert(history);
        var observed = histories.selectByIdempotencyKey(history.getIdempotencyKey());
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Integer> retry = () -> {
                barrier.await(10, TimeUnit.SECONDS);
                return histories.claimProcessing(observed.getId(), "TEST_COMMAND", "POST", "/test", "sha256:fixture", null,
                        LocalDateTime.now(), observed.getBusinessStatus(), observed.getUpdatedAt());
            };
            var first = pool.submit(retry); var second = pool.submit(retry);
            assertThat(first.get(15, TimeUnit.SECONDS) + second.get(15, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(histories.selectByIdempotencyKey(history.getIdempotencyKey()).getBusinessStatus()).isEqualTo("PROCESSING");
        }
    }
    @Test void firstClaimRaceStillConflictsForDifferentPayloads() throws Exception {
        String key = key(); var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.function.Function<String, java.util.concurrent.Callable<String>> call = payload -> () -> {
                try {
                    return new org.springframework.transaction.support.TransactionTemplate(transactionManager).execute(status -> {
                        assertThat(histories.selectByIdempotencyKey(key)).isNull();
                        try { barrier.await(10, TimeUnit.SECONDS); }
                        catch (Exception failure) { throw new IllegalStateException(failure); }
                        commands.execute(key, "TEST_COMMAND", "/test", com.tutict.finalassignmentbackend.reliability.LedgerBodyFingerprint.sha256(payload),
                                () -> 42L, value -> value, null);
                        return "SUCCESS";
                    });
                } catch (com.tutict.finalassignmentbackend.reliability.IdempotencyConflictException expected) { return "CONFLICT"; }
            };
            var first = pool.submit(call.apply("first")); var second = pool.submit(call.apply("second"));
            assertThat(java.util.List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("SUCCESS", "CONFLICT");
        }
    }
    private String key() { return "u-command-" + UUID.randomUUID(); }
    private SysRequestHistory row(String key) {
        var row = new SysRequestHistory(); row.setIdempotencyKey(key); row.setBusinessStatus("FAILED");
        row.setCreatedAt(LocalDateTime.now()); row.setUpdatedAt(LocalDateTime.now()); return row;
    }
}
