package finalassignmentbackend.reliability;

public final class LedgerDependencyException extends RuntimeException {
    public LedgerDependencyException(Throwable cause) {super("Operation ledger unavailable",cause);}
}
