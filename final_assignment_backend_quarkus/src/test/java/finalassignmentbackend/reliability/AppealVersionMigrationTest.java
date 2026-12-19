package finalassignmentbackend.reliability;

import finalassignmentbackend.testutil.HardeningTestResource;
import java.sql.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class AppealVersionMigrationTest {
    @Test void quarkusEditVersionUpAndDownPreserveBusinessRowsAndOtherRuntimeFields()throws Exception {
        String base=System.getenv("QUARKUS_HARDENING_MYSQL_URL");assertEquals("jdbc:mysql://127.0.0.1:13316/",base);
        String db="quarkus_hardening_test_"+UUID.randomUUID().toString().replace("-","");
        String user=System.getenv("QUARKUS_HARDENING_MYSQL_USER"),password=System.getenv("QUARKUS_HARDENING_MYSQL_PASSWORD");
        try(Connection admin=DriverManager.getConnection(base+"?allowPublicKeyRetrieval=true&useSSL=false",user,password);Statement s=admin.createStatement()) {
            s.execute("CREATE DATABASE `"+db+"`");
            try(Connection c=DriverManager.getConnection(base+db+"?allowPublicKeyRetrieval=true&useSSL=false",user,password);Statement sql=c.createStatement()) {
                sql.execute("CREATE TABLE appeal_record(appeal_id BIGINT UNSIGNED PRIMARY KEY,process_status VARCHAR(32),other_runtime_field INT DEFAULT 9)");
                sql.execute("INSERT INTO appeal_record VALUES(1,'Approved',9)");
                var root=HardeningTestResource.repositoryRoot();
                HardeningTestResource.executeSimpleMigration(c,root.resolve("database/migrations/quarkus/000004_appeal_edit_version.up.sql"));
                try(ResultSet r=sql.executeQuery("SELECT quarkus_edit_version FROM appeal_record WHERE appeal_id=1")){r.next();assertEquals(0,r.getInt(1));}
                HardeningTestResource.executeSimpleMigration(c,root.resolve("database/migrations/quarkus/000004_appeal_edit_version.down.sql"));
                try(ResultSet r=sql.executeQuery("SELECT process_status,other_runtime_field FROM appeal_record WHERE appeal_id=1")){r.next();assertEquals("Approved",r.getString(1));assertEquals(9,r.getInt(2));}
            }finally{s.execute("DROP DATABASE `"+db+"`");}
        }
    }
}
