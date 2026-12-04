package finalassignmentbackend.reliability;

public record LedgerClaim(long id, String key, long generation, String owner, String fingerprint, LedgerScope scope) { }
