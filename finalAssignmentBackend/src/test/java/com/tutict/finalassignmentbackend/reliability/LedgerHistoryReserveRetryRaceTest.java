package com.tutict.finalassignmentbackend.reliability;

import static org.assertj.core.api.Assertions.assertThat;

import com.tutict.finalassignmentbackend.entity.system.SysRequestHistory;
import com.tutict.finalassignmentbackend.mapper.system.SysRequestHistoryMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class LedgerHistoryReserveRetryRaceTest {

    @Test
    void concurrentRetriesOfFailedKeyHaveExactlyOneClaimWinner() throws Exception {
        SysRequestHistory initial = new SysRequestHistory();
        initial.setId(7L);
        initial.setIdempotencyKey("retry-key");
        initial.setBusinessStatus("FAILED");
        initial.setRequestParams("sha256:payload");
        initial.setUpdatedAt(LocalDateTime.now().minusSeconds(5));
        initial.setCreatedAt(LocalDateTime.now().minusSeconds(10));

        RacingMapper racing = new RacingMapper(initial, 8);
        LedgerHistoryReserve reserve = new LedgerHistoryReserve(
                racing.proxy(), new ReliabilityMetrics(new SimpleMeterRegistry()));

        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<Class<?>>> futures = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            futures.add(pool.submit(() -> {
                try {
                    reserve.reserve("retry-key", "PAYMENT_STATUS", "POST",
                            "/api/workflow/payments/1/events/PAY", "sha256:payload");
                    return null;
                } catch (RuntimeException ex) {
                    return ex.getClass();
                }
            }));
        }
        pool.shutdown();
        assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

        int winners = 0;
        int inProgress = 0;
        for (Future<Class<?>> future : futures) {
            Class<?> outcome = future.get();
            if (outcome == null) {
                winners++;
            } else if (outcome == IdempotencyInProgressException.class) {
                inProgress++;
            } else {
                throw new AssertionError("Unexpected failure type: " + outcome);
            }
        }

        assertThat(winners).isEqualTo(1);
        assertThat(inProgress).isEqualTo(7);
        assertThat(racing.claimSuccesses.get()).isEqualTo(1);
        assertThat(racing.saved.getBusinessStatus()).isEqualTo("PROCESSING");
    }

    private static final class RacingMapper implements InvocationHandler {
        private final Object lock = new Object();
        private final CyclicBarrier snapshotBarrier;
        private final AtomicInteger claimSuccesses = new AtomicInteger();
        private SysRequestHistory saved;

        private RacingMapper(SysRequestHistory initial, int readers) {
            this.saved = copy(initial);
            this.snapshotBarrier = new CyclicBarrier(readers);
        }

        private SysRequestHistoryMapper proxy() {
            return (SysRequestHistoryMapper) Proxy.newProxyInstance(
                    SysRequestHistoryMapper.class.getClassLoader(),
                    new Class<?>[] {SysRequestHistoryMapper.class},
                    this);
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            return switch (method.getName()) {
                case "selectByIdempotencyKey" -> {
                    SysRequestHistory snapshot;
                    synchronized (lock) {
                        snapshot = copy(saved);
                    }
                    try {
                        snapshotBarrier.await(5, TimeUnit.SECONDS);
                    } catch (Exception ex) {
                        throw new IllegalStateException(ex);
                    }
                    yield snapshot;
                }
                case "claimProcessing" -> claim(args);
                case "updateById" -> {
                    // Old unconditional retry path: every racing thread overwrites the row.
                    synchronized (lock) {
                        saved = copy((SysRequestHistory) args[0]);
                        yield 1;
                    }
                }
                case "markFailedIfNotSuccess" -> markFailed(args);
                case "toString" -> "racing-mapper";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> throw new UnsupportedOperationException(method.getName());
            };
        }

        private int claim(Object[] args) {
            synchronized (lock) {
                Long id = (Long) args[0];
                String expectedStatus = (String) args[7];
                LocalDateTime expectedUpdatedAt = (LocalDateTime) args[8];
                if (!Objects.equals(saved.getId(), id)
                        || !Objects.equals(saved.getBusinessStatus(), expectedStatus)
                        || !Objects.equals(saved.getUpdatedAt(), expectedUpdatedAt)) {
                    return 0;
                }
                saved.setBusinessType((String) args[1]);
                saved.setRequestMethod((String) args[2]);
                saved.setRequestUrl((String) args[3]);
                saved.setRequestParams((String) args[4]);
                saved.setBusinessId((Long) args[5]);
                saved.setUpdatedAt((LocalDateTime) args[6]);
                saved.setBusinessStatus("PROCESSING");
                claimSuccesses.incrementAndGet();
                return 1;
            }
        }

        private int markFailed(Object[] args) {
            synchronized (lock) {
                if (!Objects.equals(saved.getId(), (Long) args[0])
                        || "SUCCESS".equalsIgnoreCase(saved.getBusinessStatus())) {
                    return 0;
                }
                saved.setBusinessStatus("FAILED");
                saved.setRequestParams((String) args[1]);
                saved.setUpdatedAt((LocalDateTime) args[2]);
                return 1;
            }
        }
    }

    private static SysRequestHistory copy(SysRequestHistory source) {
        if (source == null) {
            return null;
        }
        SysRequestHistory copy = new SysRequestHistory();
        copy.setId(source.getId());
        copy.setIdempotencyKey(source.getIdempotencyKey());
        copy.setRequestMethod(source.getRequestMethod());
        copy.setRequestUrl(source.getRequestUrl());
        copy.setRequestParams(source.getRequestParams());
        copy.setBusinessType(source.getBusinessType());
        copy.setBusinessId(source.getBusinessId());
        copy.setBusinessStatus(source.getBusinessStatus());
        copy.setUserId(source.getUserId());
        copy.setRequestIp(source.getRequestIp());
        copy.setCreatedAt(source.getCreatedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        return copy;
    }
}
