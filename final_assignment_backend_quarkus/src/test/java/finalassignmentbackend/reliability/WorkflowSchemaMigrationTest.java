package finalassignmentbackend.reliability;

import finalassignmentbackend.testutil.HardeningTestResource;
import java.nio.file.*;
import java.sql.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class WorkflowSchemaMigrationTest {
    @Test void paymentEnumsPreserveLegacyValuesAndRollbackRefusesDataLoss()throws Exception {
        Path root=HardeningTestResource.repositoryRoot();
        Path up=root.resolve("database/migrations/quarkus/000002_payment_workflow_status.up.sql");
        Path down=root.resolve("database/migrations/quarkus/000002_payment_workflow_status.down.sql");
        assertTrue(Files.isRegularFile(up),"payment workflow compatibility migration is missing");
        assertTrue(Files.isRegularFile(down));
        String base=System.getenv("QUARKUS_HARDENING_MYSQL_URL");
        assertEquals("jdbc:mysql://127.0.0.1:13316/",base);
        String db="quarkus_hardening_test_"+UUID.randomUUID().toString().replace("-","");
        String user=System.getenv("QUARKUS_HARDENING_MYSQL_USER"),password=System.getenv("QUARKUS_HARDENING_MYSQL_PASSWORD");
        try(Connection admin=DriverManager.getConnection(base+"?allowPublicKeyRetrieval=true&useSSL=false",user,password);Statement s=admin.createStatement()) {
            s.execute("CREATE DATABASE `"+db+"`");
            try(Connection c=DriverManager.getConnection(base+db+"?allowPublicKeyRetrieval=true&useSSL=false",user,password);Statement sql=c.createStatement()) {
                sql.execute("CREATE TABLE payment_record(id INT PRIMARY KEY,payment_status ENUM('Pending','Success','Failed','Refunded','Cancelled') DEFAULT 'Success')");
                sql.execute("INSERT INTO payment_record VALUES(1,'Success')");
                HardeningTestResource.executeSimpleMigration(c,up);
                sql.execute("INSERT INTO payment_record VALUES(2,'Waived')");
                assertThrows(SQLException.class,()->HardeningTestResource.executeSimpleMigration(c,down));
                try(ResultSet r=sql.executeQuery("SELECT payment_status FROM payment_record WHERE id=2")){r.next();assertEquals("Waived",r.getString(1));}
                sql.execute("DELETE FROM payment_record WHERE id=2");
                HardeningTestResource.executeSimpleMigration(c,down);
                try(ResultSet r=sql.executeQuery("SELECT payment_status FROM payment_record WHERE id=1")){r.next();assertEquals("Success",r.getString(1));}
            } finally {s.execute("DROP DATABASE `"+db+"`");}
        }
    }
}
