package com.tutict.finalassignmentbackend.common.idempotency;

import com.tutict.finalassignmentbackend.reliability.IdempotencyReplayException;
import com.tutict.finalassignmentbackend.reliability.LedgerHistoryReserve;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.function.Function;
import java.util.function.Supplier;

/** Claim, business mutation and success marker share one database transaction. */
@Component
public class IdempotentCommandExecutor {
    private final LedgerHistoryReserve ledger;
    private final TransactionTemplate transaction;
    public IdempotentCommandExecutor(LedgerHistoryReserve ledger, PlatformTransactionManager manager) {
        this.ledger = ledger; this.transaction = new TransactionTemplate(manager);
    }
    public record Result<T>(T value, boolean replayed) {}
    public <T> Result<T> execute(String key, String operation, String url, String fingerprint,
                                 Supplier<T> action, Function<T, Long> id, Supplier<T> replay) {
        return execute(key, operation, "POST", url, fingerprint, action, id, replay);
    }
    public <T> Result<T> execute(String key, String operation, String method, String url, String fingerprint,
                                 Supplier<T> action, Function<T, Long> id, Supplier<T> replay) {
        return execute(key, operation, method, url, fingerprint, null, action, id, replay);
    }
    public <T> Result<T> execute(String key, String operation, String method, String url, String fingerprint,
                                 Supplier<LedgerHistoryReserve.LegacyRequest> legacyRequest,
                                 Supplier<T> action, Function<T, Long> id, Supplier<T> replay) {
        boolean keyed = key != null && !key.isBlank();
        try {
            T value = transaction.execute(status -> {
                if (keyed) {
                    if (legacyRequest == null) ledger.reserve(key, operation, method, url, fingerprint);
                    else ledger.reserve(key, operation, method, url, fingerprint, null, null, legacyRequest.get());
                }
                T result = action.get();
                if (keyed) ledger.markSuccess(key, id.apply(result));
                return result;
            });
            return new Result<>(value, false);
        } catch (IdempotencyReplayException duplicate) {
            if (replay == null) throw duplicate;
            return new Result<>(replay.get(), true);
        }
    }
}
