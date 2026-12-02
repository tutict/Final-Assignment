package finalassignmentbackend.reliability;

public final class LedgerOwnershipLostException extends RuntimeException {
    public LedgerOwnershipLostException() { super("Operation ownership changed; refresh and retry"); }
}
