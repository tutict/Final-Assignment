package finalassignmentbackend.reliability;

import finalassignmentbackend.testutil.HardeningTestResource;
import java.nio.file.*;
import java.sql.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class RagSharedSchemaMigrationTest {
    @Test void absentAndCompleteSchemasWorkButPartialSchemasFailWithoutResettingTheCounter()throws Exception {
        Path root=HardeningTestResource.repositoryRoot();
        Path up=root.resolve("database/migrations/quarkus/000003_rag_shared_protocol.up.sql");
        Path down=root.resolve("database/migrations/quarkus/000003_rag_shared_protocol.down.sql");
        assertTrue(Files.isRegularFile(up),"shared RAG preflight migration missing");assertTrue(Files.isRegularFile(down));
        String base=System.getenv("QUARKUS_HARDENING_MYSQL_URL");assertEquals("jdbc:mysql://127.0.0.1:13316/",base);
        String db="quarkus_hardening_test_"+UUID.randomUUID().toString().replace("-","");
        String user=System.getenv("QUARKUS_HARDENING_MYSQL_USER"),password=System.getenv("QUARKUS_HARDENING_MYSQL_PASSWORD");
        try(Connection admin=DriverManager.getConnection(base+"?allowPublicKeyRetrieval=true&useSSL=false",user,password);Statement s=admin.createStatement()) {
            s.execute("CREATE DATABASE `"+db+"`");
            try(Connection c=DriverManager.getConnection(base+db+"?allowPublicKeyRetrieval=true&useSSL=false",user,password);Statement sql=c.createStatement()) {
                HardeningTestResource.executeSimpleMigration(c,root.resolve("finalAssignmentBackend/src/main/resources/rag/rag_schema.sql"));
                HardeningTestResource.executeDelimitedMigration(c,up);
                sql.execute("UPDATE rag_processing_counter SET generation=17 WHERE id=1");
                HardeningTestResource.executeDelimitedMigration(c,up);
                HardeningTestResource.executeSimpleMigration(c,down);
                try(ResultSet r=sql.executeQuery("SELECT generation FROM rag_processing_counter WHERE id=1")){r.next();assertEquals(17,r.getLong(1));}
                sql.execute("ALTER TABLE rag_embedding_task DROP COLUMN lease_until");
                assertThrows(SQLException.class,()->HardeningTestResource.executeDelimitedMigration(c,up));
                try(ResultSet r=sql.executeQuery("SELECT generation FROM rag_processing_counter WHERE id=1")){r.next();assertEquals(17,r.getLong(1));}
            } finally {s.execute("DROP DATABASE `"+db+"`");}
        }
    }
}
