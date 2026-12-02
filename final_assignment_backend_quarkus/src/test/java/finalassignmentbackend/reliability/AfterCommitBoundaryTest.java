package finalassignmentbackend.reliability;

import finalassignmentbackend.offense.governance.AfterCommitBoundary;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AfterCommitBoundaryTest {
    @Test void confirmedNoTransactionRunsTheEffectExactlyOnce() {
        AtomicInteger effects=new AtomicInteger();
        new AfterCommitBoundary(finalassignmentbackend.testutil.TransactionRegistries.noTransaction()).afterCommit(effects::incrementAndGet);
        assertEquals(1,effects.get());
    }
    @Test void unavailableRegistryCannotBeTreatedAsNoTransaction() {
        AtomicInteger effects=new AtomicInteger();
        assertThrows(RuntimeException.class,()->new AfterCommitBoundary().afterCommit(effects::incrementAndGet));
        assertEquals(0,effects.get());
    }
}
