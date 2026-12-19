package com.tutict.finalassignmentcloud.traffic.reliability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tutict.finalassignmentcloud.entity.SysRequestHistory;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WorkflowEventLedgerTerminalTest {

    @Test
    void markSuccessDoesNotResurrectFailedRow() {
        MemoryStore store = new MemoryStore();
        WorkflowEventLedger ledger = new WorkflowEventLedger(store);
        ledger.reserve("pay-1", "PAYMENT_STATUS", "/api/workflow/payments/4/events/PAY", 4, "PAY");
        ledger.markFailed("pay-1", "workflow transition rejected");

        assertThrows(IllegalStateException.class, () -> ledger.markSuccess("pay-1", 4));

        assertEquals("FAILED", store.rows.get("pay-1").getBusinessStatus(),
                "a late success marker must not overwrite a terminal FAILED claim");
    }

    @Test
    void missingClaimCannotReportSuccess() {
        WorkflowEventLedger ledger = new WorkflowEventLedger(new MemoryStore());
        assertThrows(IllegalStateException.class, () -> ledger.markSuccess("missing", 4));
    }

    private static final class MemoryStore implements WorkflowEventLedger.Store {
        private final Map<String, SysRequestHistory> rows = new HashMap<>();

        @Override
        public SysRequestHistory find(String key) {
            return rows.get(key);
        }

        @Override
        public void insert(SysRequestHistory row) {
            if (rows.containsKey(row.getIdempotencyKey())) {
                throw new RuntimeException("duplicate");
            }
            rows.put(row.getIdempotencyKey(), row);
        }

        @Override
        public void update(SysRequestHistory row) {
            rows.put(row.getIdempotencyKey(), row);
        }
    }
}
