package com.tutict.finalassignmentbackend.common.idempotency;

import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.function.Consumer;
import java.util.function.Supplier;

@Component
public class IdempotentRequestExecutor {

    public <T> IdempotentExecution<T> execute(
            String idempotencyKey,
            Supplier<Boolean> duplicateCheck,
            Runnable registerProcessing,
            ThrowingSupplier<T> action,
            Consumer<T> markSuccess,
            Consumer<Exception> markFailure
    ) {
        boolean keyed = StringUtils.hasText(idempotencyKey);
        if (keyed) {
            if (duplicateCheck != null && Boolean.TRUE.equals(duplicateCheck.get())) {
                return IdempotentExecution.skipped();
            }
            if (registerProcessing != null) {
                // Claim failures are not business failures: the row belongs to someone else
                // or still being processed, so do not mark it FAILED here.
                registerProcessing.run();
            }
        }
        T result;
        try {
            result = action.get();
        } catch (Exception ex) {
            if (keyed && markFailure != null) {
                markFailure.accept(ex);
            }
            throw propagate(ex);
        }
        if (keyed && markSuccess != null) {
            // Recording success happens after the action catch: a failure while storing the
            // SUCCESS marker must not convert an already executed mutation into FAILED.
            markSuccess.accept(result);
        }
        return IdempotentExecution.completed(result);
    }

    private RuntimeException propagate(Exception ex) {
        return ex instanceof RuntimeException runtime ? runtime : new RuntimeException(ex);
    }

    @FunctionalInterface
    public interface ThrowingSupplier<T> {
        T get() throws Exception;
    }
}
