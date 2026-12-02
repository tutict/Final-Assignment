package finalassignmentbackend.reliability;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

@ApplicationScoped
public class LedgerReconciliation {
    @Inject LedgerStore store;
    public int reconcileStaleProcessing() { return store.reconcile(); }
}
