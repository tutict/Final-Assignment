package finalassignmentbackend.reliability;

import finalassignmentbackend.rag.embedding.RagSchemaPreflight;
import finalassignmentbackend.testutil.*;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import java.sql.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class,restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class RagLeaseSchemaIntegrationTest {
    @Inject RagSchemaPreflight preflight;

    @Test void nonNullableLeasesAreRejectedWithoutRepairingTheSchemaOrCounter()throws Exception {
        var migration=HardeningTestResource.repositoryRoot().resolve("database/migrations/quarkus/000003_rag_shared_protocol.up.sql");
        preflight.requireReady();
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("UPDATE rag_processing_counter SET generation=17 WHERE id=1");
            s.execute("ALTER TABLE rag_embedding_task MODIFY lease_until DATETIME(3) NOT NULL");
            try {
                assertAll(
                    ()->assertThrows(IllegalStateException.class,preflight::requireReady),
                    ()->assertThrows(SQLException.class,()->HardeningTestResource.executeDelimitedMigration(c,migration)),
                    ()->{try(ResultSet r=s.executeQuery("SELECT is_nullable FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='rag_embedding_task' AND column_name='lease_until'")){assertTrue(r.next());assertEquals("NO",r.getString(1));}},
                    ()->{try(ResultSet r=s.executeQuery("SELECT generation FROM rag_processing_counter WHERE id=1")){assertTrue(r.next());assertEquals(17,r.getLong(1));}}
                );
            } finally {s.execute("ALTER TABLE rag_embedding_task MODIFY lease_until DATETIME(3) NULL");}
            preflight.requireReady();
            HardeningTestResource.executeDelimitedMigration(c,migration);
            try(ResultSet r=s.executeQuery("SELECT generation FROM rag_processing_counter WHERE id=1")){assertTrue(r.next());assertEquals(17,r.getLong(1));}
        }
    }
}
