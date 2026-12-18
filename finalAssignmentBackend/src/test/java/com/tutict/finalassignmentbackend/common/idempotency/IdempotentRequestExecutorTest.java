package com.tutict.finalassignmentbackend.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tutict.finalassignmentbackend.reliability.IdempotencyReplayException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class IdempotentRequestExecutorTest {

    private final IdempotentRequestExecutor executor = new IdempotentRequestExecutor();

    @Test
    void failureToClaimDoesNotMarkBusinessResultFailed() {
        AtomicBoolean failureMarked = new AtomicBoolean();
        AtomicBoolean successMarked = new AtomicBoolean();

        assertThatThrownBy(() -> executor.execute(
                "key-1",
                () -> false,
                () -> {
                    throw new IdempotencyReplayException("duplicate claim");
                },
                () -> "result",
                result -> successMarked.set(true),
                error -> failureMarked.set(true)))
                .isInstanceOf(IdempotencyReplayException.class);

        assertThat(failureMarked).isFalse();
        assertThat(successMarked).isFalse();
    }

    @Test
    void failureAfterActionStillMarksFailure() {
        AtomicBoolean failureMarked = new AtomicBoolean();

        assertThatThrownBy(() -> executor.execute(
                "key-2",
                () -> false,
                () -> { },
                () -> {
                    throw new IllegalStateException("business failure");
                },
                result -> { },
                error -> failureMarked.set(true)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(failureMarked).isTrue();
    }

    @Test
    void failureToRecordSuccessDoesNotMarkTheCompletedActionFailed() {
        AtomicBoolean failureMarked = new AtomicBoolean();

        assertThatThrownBy(() -> executor.execute(
                "key-3",
                () -> false,
                () -> { },
                () -> "result",
                result -> {
                    throw new IllegalStateException("history write failed");
                },
                error -> failureMarked.set(true)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(failureMarked).isFalse();
    }

    @Test
    void duplicateIsSkipped() {
        AtomicBoolean actionCalled = new AtomicBoolean();

        IdempotentExecution<String> execution = executor.execute(
                "key-4",
                () -> true,
                () -> { },
                () -> {
                    actionCalled.set(true);
                    return "result";
                },
                result -> { },
                error -> { });

        assertThat(execution.duplicate()).isTrue();
        assertThat(actionCalled).isFalse();
    }
}
