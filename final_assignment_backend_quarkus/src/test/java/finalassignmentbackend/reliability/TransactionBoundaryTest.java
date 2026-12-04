package finalassignmentbackend.reliability;

import finalassignmentbackend.testutil.*;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.sql.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
@TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class, restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL", matches=".+")
class TransactionBoundaryTest {
    @Inject TransactionProbeBean probe;
    @Test void ledgerCoordinationSuspendsAndSurvivesTheOuterRollback()throws Exception {
        assertThrows(IllegalStateException.class,()->probe.outerRollbackAfterLedgerCommit());
        assertEquals(0,count(30,30));assertEquals(1,count(31,31));
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT business_status FROM sys_request_history WHERE idempotency_key='outer-rollback'")){r.next();assertEquals("SUCCESS",r.getString(1));}
    }
    @Test void callbackRegistrationFaultRollsBackTheRealTransaction()throws Exception {
        int before=probe.committedCallbacks();
        assertThrows(IllegalStateException.class,()->probe.callbackRegistrationFailure(40));
        assertEquals(0,count(40,40));assertEquals(before,probe.committedCallbacks());
    }

    @Test void mybatisAndJdbcCommitOnOnePhysicalConnection() throws Exception {
        int before = probe.committedCallbacks();
        long[] ids = probe.commitPair(10, false);
        assertEquals(ids[0], ids[1], "MyBatis and JDBC must share the enlisted connection");
        assertEquals(2, count(10, 11));
        assertEquals(before + 1, probe.committedCallbacks());
    }
    @Test void rollbackRemovesBothWritesAndDoesNotPublishCommitCallback() throws Exception {
        int before = probe.committedCallbacks();
        assertThrows(IllegalStateException.class, () -> probe.commitPair(20, true));
        assertEquals(0, count(20, 21));
        assertEquals(before, probe.committedCallbacks());
    }
    private int count(int first, int second) throws SQLException {
        try (Connection connection = HardeningTestResource.connection(); PreparedStatement statement = connection.prepareStatement("SELECT COUNT(*) FROM quarkus_tx_probe WHERE id IN (?,?)")) {
            statement.setInt(1, first); statement.setInt(2, second);
            try (ResultSet result = statement.executeQuery()) { result.next(); return result.getInt(1); }
        }
    }
}
