package finalassignmentbackend.reliability;

import java.util.Locale;

public record LedgerScope(String businessType, String method, String target) {
    public LedgerScope {
        if (businessType == null || businessType.isBlank() || method == null || method.isBlank() || target == null || target.isBlank()) {
            throw new IllegalArgumentException("Ledger operation scope is required");
        }
        businessType = businessType.trim().toUpperCase(Locale.ROOT);
        method = method.trim().toUpperCase(Locale.ROOT);
        target = target.trim();
    }
}
