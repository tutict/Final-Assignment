package finalassignmentbackend.testutil;

import finalassignmentbackend.offense.governance.AfterCommitBoundary;
import io.agroal.api.AgroalDataSource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.*;
import java.util.concurrent.atomic.AtomicInteger;

@ApplicationScoped
public class TransactionProbeBean {
    @Inject TransactionProbeMapper mapper;
    @Inject AgroalDataSource dataSource;
    @Inject AfterCommitBoundary afterCommitBoundary;
    @Inject finalassignmentbackend.reliability.LedgerExecutor ledger;
    @Inject jakarta.transaction.TransactionSynchronizationRegistry registry;
    private final AtomicInteger commits = new AtomicInteger();

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public long[] commitPair(int id, boolean abort) throws SQLException {
        mapper.insert(id);
        long mapperConnection = mapper.connectionId();
        long jdbcConnection;
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO quarkus_tx_probe(id,value_text) VALUES(" + (id + 1) + ", 'jdbc')");
            try (ResultSet result = statement.executeQuery("SELECT CONNECTION_ID()")) { result.next(); jdbcConnection = result.getLong(1); }
        }
        afterCommitBoundary.afterCommit(commits::incrementAndGet);
        if (abort) throw new IllegalStateException("abort isolated transaction");
        return new long[]{mapperConnection, jdbcConnection};
    }
    public int committedCallbacks() { return commits.get(); }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void outerRollbackAfterLedgerCommit() {
        mapper.insert(30);
        ledger.execute("outer-rollback",new finalassignmentbackend.reliability.LedgerScope("TEST_OUTER","POST","test/outer"),java.util.Map.of("id",31),()->{mapper.insert(31);return 31;},id->id);
        throw new IllegalStateException("rollback outer transaction");
    }
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void callbackRegistrationFailure(int id) {
        mapper.insert(id);
        var broken=(jakarta.transaction.TransactionSynchronizationRegistry)java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{jakarta.transaction.TransactionSynchronizationRegistry.class},(proxy,method,args)->{
                    if(method.getName().equals("registerInterposedSynchronization"))throw new IllegalStateException("injected registry registration failure");
                    return method.invoke(registry,args);
                });
        new AfterCommitBoundary(broken).afterCommit(commits::incrementAndGet);
    }
}
