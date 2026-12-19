package finalassignmentbackend.testutil;

import jakarta.transaction.Status;
import jakarta.transaction.TransactionSynchronizationRegistry;
import java.lang.reflect.Proxy;

/** Explicit no-transaction dependency for isolated unit tests. */
public final class TransactionRegistries {
    private TransactionRegistries() { }
    public static TransactionSynchronizationRegistry noTransaction() {
        return (TransactionSynchronizationRegistry) Proxy.newProxyInstance(TransactionRegistries.class.getClassLoader(),
                new Class<?>[]{TransactionSynchronizationRegistry.class}, (proxy, method, arguments) -> switch (method.getName()) {
                    case "getTransactionKey" -> null;
                    case "getTransactionStatus" -> Status.STATUS_NO_TRANSACTION;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
