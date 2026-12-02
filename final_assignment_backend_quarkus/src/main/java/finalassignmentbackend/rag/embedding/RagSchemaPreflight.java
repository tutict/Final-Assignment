package finalassignmentbackend.rag.embedding;

import finalassignmentbackend.rag.config.RagProperties;
import io.agroal.api.AgroalDataSource;
import io.quarkus.runtime.StartupEvent;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.sql.*;

/** Migration is an explicit operator action; startup never creates or repairs schema. */
@ApplicationScoped
public class RagSchemaPreflight {
    @Inject AgroalDataSource dataSource;
    @Inject RagProperties properties;
    void startup(@Observes @Priority(2) StartupEvent event) {
        if(properties.isEnabled())requireReady();
    }
    public void requireReady() {
        try(Connection c=dataSource.getConnection();Statement s=c.createStatement()) {
            s.setQueryTimeout(3);
            try(ResultSet r=s.executeQuery("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND ((table_name='rag_chunk' AND column_name='processing_generation' AND data_type='bigint' AND is_nullable='NO') OR (table_name='rag_embedding_task' AND column_name='processing_generation' AND data_type='bigint' AND is_nullable='NO') OR (table_name='rag_embedding_task' AND column_name='lease_owner' AND data_type='varchar' AND character_maximum_length>=64 AND is_nullable='NO') OR (table_name='rag_embedding_task' AND column_name='lease_until' AND data_type='datetime' AND datetime_precision=3 AND is_nullable='YES'))")) {
                r.next();if(r.getInt(1)!=4)throw new IllegalStateException("RAG shared protocol missing, partial or incompatible; run Quarkus 000003 preflight migration");
            }
            try(ResultSet r=s.executeQuery("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='rag_processing_counter' AND ((column_name='id' AND data_type='tinyint' AND column_type LIKE '%unsigned%' AND column_key='PRI') OR (column_name='generation' AND data_type='bigint' AND is_nullable='NO'))")) {
                r.next();if(r.getInt(1)!=2)throw new IllegalStateException("RAG processing counter schema is incompatible");
            }
            try(ResultSet r=s.executeQuery("SELECT generation FROM rag_processing_counter WHERE id=1 AND generation >= GREATEST((SELECT COALESCE(MAX(processing_generation),0) FROM rag_chunk),(SELECT COALESCE(MAX(processing_generation),0) FROM rag_embedding_task))")) {
                if(!r.next())throw new IllegalStateException("RAG processing counter missing or regressed; never reset it");
            }
        }catch(SQLException failure){throw new IllegalStateException("RAG schema preflight failed",failure);}
    }
}
