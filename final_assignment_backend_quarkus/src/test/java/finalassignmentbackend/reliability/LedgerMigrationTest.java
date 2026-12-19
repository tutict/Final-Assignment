package finalassignmentbackend.reliability;

import finalassignmentbackend.testutil.HardeningTestResource;
import java.nio.file.*;
import java.sql.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL", matches=".+")
class LedgerMigrationTest {
    @Test void upAndDownPreserveLegacyRowsAndKeepNewOwnershipDefaultsSafe() throws Exception {
        Path root=HardeningTestResource.repositoryRoot();
        Path up=root.resolve("database/migrations/quarkus/000001_ledger_claims.up.sql");
        Path down=root.resolve("database/migrations/quarkus/000001_ledger_claims.down.sql");
        assertTrue(Files.isRegularFile(up),"forward ownership migration missing");
        assertTrue(Files.isRegularFile(down),"rollback ownership migration missing");
        String base=System.getenv("QUARKUS_HARDENING_MYSQL_URL");
        assertEquals("jdbc:mysql://127.0.0.1:13316/",base);
        String db="quarkus_hardening_test_"+UUID.randomUUID().toString().replace("-","");
        String user=System.getenv("QUARKUS_HARDENING_MYSQL_USER"),password=System.getenv("QUARKUS_HARDENING_MYSQL_PASSWORD");
        try(Connection admin=DriverManager.getConnection(base+"?allowPublicKeyRetrieval=true&useSSL=false",user,password); Statement s=admin.createStatement()) {
            s.execute("CREATE DATABASE `"+db+"`");
            try(Connection c=DriverManager.getConnection(base+db+"?allowPublicKeyRetrieval=true&useSSL=false",user,password); Statement sql=c.createStatement()) {
                sql.execute("CREATE TABLE sys_request_history(id BIGINT PRIMARY KEY,idempotency_key VARCHAR(100),business_status VARCHAR(20),request_params TEXT,go_generation BIGINT DEFAULT 0,go_owner VARCHAR(64) DEFAULT '') ENGINE=InnoDB");
                sql.executeUpdate("INSERT INTO sys_request_history VALUES(1,'legacy','SUCCESS','original',9,'other-runtime')");
                HardeningTestResource.executeSimpleMigration(c,up);
                try(ResultSet r=sql.executeQuery("SELECT record_kind,quarkus_generation,quarkus_owner,quarkus_fingerprint,request_params,go_generation,go_owner FROM sys_request_history WHERE id=1")) {
                    assertTrue(r.next()); assertEquals("LEGACY",r.getString(1)); assertEquals(0,r.getLong(2));
                    assertEquals("",r.getString(3)); assertEquals("",r.getString(4)); assertEquals("original",r.getString(5));
                    assertEquals(9,r.getLong(6)); assertEquals("other-runtime",r.getString(7));
                }
                HardeningTestResource.executeSimpleMigration(c,down);
                try(ResultSet r=sql.executeQuery("SELECT request_params,go_generation,go_owner FROM sys_request_history WHERE id=1")) {
                    assertTrue(r.next()); assertEquals("original",r.getString(1)); assertEquals(9,r.getLong(2)); assertEquals("other-runtime",r.getString(3));
                }
            } finally {s.execute("DROP DATABASE `"+db+"`");}
        }
    }
}
