package finalassignmentbackend.rag.elasticsearch;

import finalassignmentbackend.testutil.*;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import jakarta.json.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class,restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class RagVersionIntegrationTest {
    @Inject finalassignmentbackend.rag.service.RagIndexingService indexing;
    @Inject finalassignmentbackend.rag.service.RagDocumentDeletionService deletion;
    @Inject finalassignmentbackend.rag.embedding.MyBatisRagEmbeddingTaskStore store;
    @Inject RagChunkSourceFactory sources;
    @Inject finalassignmentbackend.rag.service.MySqlRagCandidateStore candidates;
    @Inject finalassignmentbackend.rag.retrieval.ElasticsearchRagSearchBackend search;
    @Test void expiredDeleteTombstoneDoesNotMakeLateIndexOrOldQueryHitsVisible()throws Exception {
        var input=new finalassignmentbackend.rag.dto.RagSourceDocument("MANUAL","manual_rag_document","tombstone-source","v1","tombstone","tombstone protocol test","PUBLIC","/knowledge/tombstone","{}","content");
        var first=indexing.index(input);
        var old=first.embeddingTasks().getFirst();assertTrue(store.claim(old,old.getProvider(),old.getModel()));
        var chunk=store.findChunk(old.getChunkId());var document=store.findDocument(chunk.getDocumentId());
        float[] vector=new float[properties.getEmbeddingDimensions()];vector[0]=1;
        index.indexChunk(chunk.getId(),sources.build(document,chunk,vector,old.getProvider(),old.getModel()));
        store.markSucceeded(chunk,old,old.getModel(),"original");
        JsonObject original=client.getJson("/"+index.aliasName()+"/_doc/"+chunk.getId()).getJsonObject("_source");
        client.putJson("/"+index.indexName()+"/_settings",Json.createObjectBuilder().add("index.gc_deletes","100ms").build());
        deletion.delete(document.getId());assertTrue(client.findJson("/"+index.aliasName()+"/_doc/"+chunk.getId()).isEmpty());
        boolean accepted=false;
        for(int attempt=0;attempt<10&&!accepted;attempt++) {
            Thread.sleep(500);
            try {client.putJson("/"+index.aliasName()+"/_doc/"+chunk.getId()+"?require_alias=true&version_type=external&version="+old.getProcessingGeneration(),original);accepted=true;}
            catch(ElasticsearchException pendingGc){if(pendingGc.status()!=409)throw pendingGc;}
        }
        assertTrue(accepted,"test delete tombstone did not expire");
        client.postJson("/"+index.aliasName()+"/_refresh",null);
        var context=finalassignmentbackend.rag.access.RagAccessContext.of("test-user",java.util.Set.of("USER"));
        var lateHits=search.bm25Search("tombstone",context,10);assertFalse(lateHits.isEmpty());
        assertTrue(candidates.resolve(lateHits,context).isEmpty());
        var recreated=indexing.index(input);var current=recreated.embeddingTasks().getFirst();
        assertTrue(store.claim(current,current.getProvider(),current.getModel()));
        var freshChunk=store.findChunk(current.getChunkId());var freshDocument=store.findDocument(freshChunk.getDocumentId());
        index.indexChunk(freshChunk.getId(),sources.build(freshDocument,freshChunk,vector,current.getProvider(),current.getModel()));
        store.markSucceeded(freshChunk,current,current.getModel(),"recreated");
        assertTrue(candidates.resolve(lateHits,context).isEmpty(),"old query snapshot matched recreated data");
        index.deleteChunk(freshChunk.getId(),old.getProcessingGeneration()+1);
        assertEquals(current.getProcessingGeneration().longValue(),client.getJson("/"+index.aliasName()+"/_doc/"+freshChunk.getId()).getJsonNumber("_version").longValue());
        client.postJson("/"+index.aliasName()+"/_refresh",null);
        assertFalse(candidates.resolve(search.bm25Search("tombstone",context,10),context).isEmpty());
        System.out.println("Observed gc_deletes=100ms expiry; old generation="+old.getProcessingGeneration()+", recreated generation="+current.getProcessingGeneration());
    }
    @Inject RagIndexManager index;
    @Inject ElasticsearchClient client;
    @Inject RagIndexMapping mapping;
    @Inject finalassignmentbackend.rag.config.RagProperties properties;

    @Test void sameGenerationOnlyReplaysTheIdenticalOperation() {
        JsonObject original=source("version-identity",10,"original");
        index.indexChunk("version-identity",original);
        assertDoesNotThrow(()->index.indexChunk("version-identity",original));
        ElasticsearchException conflict=assertThrows(ElasticsearchException.class,()->index.indexChunk("version-identity",source("version-identity",10,"changed")));
        assertEquals(409,conflict.status());
    }
    @Test void delayedDeleteCannotRemoveNewerGeneration() {
        index.indexChunk("delayed-delete",source("delayed-delete",21,"newer"));
        assertDoesNotThrow(()->index.deleteChunk("delayed-delete",20));
        assertTrue(client.findJson("/"+index.aliasName()+"/_doc/delayed-delete").isPresent());
    }
    @Test void anotherInstancesCachedPhysicalIndexDoesNotControlWritesAfterCutover() {
        RagIndexManager another=new RagIndexManager();another.client=client;another.mapping=mapping;another.properties=properties;
        another.ensureReady();
        index.migrateToNewIndex(properties.getIndexName()+"_replacement");
        another.indexChunk("after-cutover",source("after-cutover",30,"current"));
        assertTrue(client.findJson("/"+index.aliasName()+"/_doc/after-cutover").isPresent());
    }
    static JsonObject source(String id,long generation,String content) {
        return Json.createObjectBuilder().add("chunk_id",id).add("processing_generation",generation).add("content",content).build();
    }
}
