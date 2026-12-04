package finalassignmentbackend.reliability;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.util.function.*;

@ApplicationScoped
public class LedgerExecutor {
    @Inject LedgerStore store;
    @Inject LedgerFingerprint fingerprints;
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public <T> T execute(String key,LedgerScope scope,Object payload,Supplier<T> write,Function<T,? extends Number> id) {
        if(key==null||key.isBlank()) return store.unkeyed(write);
        LedgerClaim claim=store.acquire(key,scope,fingerprints.of(scope,payload));
        try {return store.business(claim,write,id);}
        catch(RuntimeException failure) {
            try {store.fail(claim,failure);} catch(RuntimeException ledgerFailure) {failure.addSuppressed(ledgerFailure);}
            throw failure;
        }
    }
}
