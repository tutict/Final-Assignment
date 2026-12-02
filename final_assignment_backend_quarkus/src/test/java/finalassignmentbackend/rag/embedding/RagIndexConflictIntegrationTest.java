package finalassignmentbackend.rag.embedding;

import finalassignmentbackend.rag.config.RagProperties;
import finalassignmentbackend.rag.elasticsearch.*;
import finalassignmentbackend.rag.service.RagIndexingService;
import finalassignmentbackend.rag.dto.RagSourceDocument;
import finalassignmentbackend.testutil.*;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import jakarta.json.Json;
import java.sql.*;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class,restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class RagIndexConflictIntegrationTest {
    @Inject MyBatisRagEmbeddingTaskStore store;
    @Inject RagIndexingService indexing;
    @Inject RagIndexManager index;
    @Inject ElasticsearchClient client;
    @Inject RagChunkSourceFactory sources;
    @Inject RagProperties properties;

    @Test void anOwnedIndexConflictIsRecordedImmediatelyAndCanRetry()throws Exception {
        var queued=indexing.index(new RagSourceDocument("MANUAL","manual_rag_document","owned-index-conflict","v1","Conflict","Stable content","PUBLIC","/knowledge/conflict","{}","content"));
        var task=queued.embeddingTasks().getFirst();
        RagProperties workerProperties=new RagProperties();
        workerProperties.setEmbeddingEnabled(true);workerProperties.setEmbeddingRetryDelay(Duration.ZERO);
        RagEmbeddingWorker worker=new RagEmbeddingWorker();
        worker.store=store;worker.indexManager=index;worker.sourceFactory=sources;worker.properties=workerProperties;
        worker.provider=new RagEmbeddingProvider() {
            private boolean injectConflict=true;
            public String providerName(){return task.getProvider();}
            public String modelName(){return task.getModel();}
            public int dimensions(){return properties.getEmbeddingDimensions();}
            public float[] embed(String text) {
                if(injectConflict) {
                    injectConflict=false;
                    var claim=store.reload(task.getId());
                    index.indexChunk(task.getChunkId(),Json.createObjectBuilder().add("chunk_id",task.getChunkId()).add("processing_generation",claim.getProcessingGeneration()).add("content","conflicting-index-operation").build());
                }
                float[] vector=new float[dimensions()];vector[0]=1;return vector;
            }
        };
        assertEquals(1,worker.processPendingBatch(1).failedTasks());
        var failed=store.reload(task.getId());
        assertEquals("FAILED",failed.getStatus());
        assertTrue(failed.getLastError().contains("409"),failed.getLastError());
        try(Connection c=HardeningTestResource.connection();PreparedStatement s=c.prepareStatement("SELECT lease_owner,lease_until FROM rag_embedding_task WHERE id=?")) {
            s.setString(1,task.getId());try(ResultSet r=s.executeQuery()){assertTrue(r.next());assertEquals("",r.getString(1));assertNull(r.getTimestamp(2));}
        }
        long retryDeadline=System.nanoTime()+Duration.ofSeconds(3).toNanos();
        while(store.selectPending(1).isEmpty()&&System.nanoTime()<retryDeadline)Thread.sleep(25);
        assertFalse(store.selectPending(1).isEmpty(),"retry did not become eligible by the database clock");
        var retry=worker.processPendingBatch(1);
        assertEquals(1,retry.succeededTasks(),()->"retry="+retry+", status="+store.reload(task.getId()).getStatus()+", error="+store.reload(task.getId()).getLastError());
        var succeeded=store.reload(task.getId());
        assertEquals("SUCCEEDED",succeeded.getStatus());
        assertTrue(succeeded.getProcessingGeneration()>failed.getProcessingGeneration());
        assertEquals("Stable content",client.getJson("/"+index.aliasName()+"/_doc/"+task.getChunkId()).getJsonObject("_source").getString("content"));
    }
}
