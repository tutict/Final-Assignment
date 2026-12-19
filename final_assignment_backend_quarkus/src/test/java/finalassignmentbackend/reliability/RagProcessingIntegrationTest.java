package finalassignmentbackend.reliability;

import finalassignmentbackend.testutil.*;
import finalassignmentbackend.rag.embedding.MyBatisRagEmbeddingTaskStore;
import finalassignmentbackend.rag.entity.*;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.*;
import jakarta.inject.Inject;
import java.sql.*;
import java.time.Duration;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest @TestProfile(HardeningTestProfile.class)
@QuarkusTestResource(value=HardeningTestResource.class,restrictToAnnotatedClass=true)
@EnabledIfEnvironmentVariable(named="QUARKUS_HARDENING_MYSQL_URL",matches=".+")
class RagProcessingIntegrationTest {
    @Test void mysqlJsonFormattingDoesNotRevokeAnUnchangedClaim() {
        var source=new finalassignmentbackend.rag.dto.RagSourceDocument("MANUAL","manual_rag_document","metadata-source","v1","Metadata","Stable content","PUBLIC","/knowledge/meta","{\"suite\":\"same\",\"aclRoles\":[\"USER\"]}","content");
        var initial=indexing.index(source);var claim=initial.embeddingTasks().getFirst();assertTrue(store.claim(claim,claim.getProvider(),claim.getModel()));
        indexing.index(source);
        assertEquals("RUNNING",store.reload(claim.getId()).getStatus());
        assertEquals(claim.getProcessingGeneration(),store.reload(claim.getId()).getProcessingGeneration());
    }
    @Test void invalidAclScopeCannotBeSilentlyPublishedAsPublic()throws Exception {
        var source=new finalassignmentbackend.rag.dto.RagSourceDocument("MANUAL","manual_rag_document","invalid-acl","v1","Private content","Private content","PRIVTE","/knowledge/private","{}","content");
        assertThrows(IllegalArgumentException.class,()->indexing.index(source));
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT COUNT(*) FROM rag_document WHERE source_id='invalid-acl'")){r.next();assertEquals(0,r.getInt(1));}
    }
    @Test void multiChunkDeletionDoesNotInvertTheWorkerCounterLockOrder()throws Exception {
        try(Connection worker=HardeningTestResource.connection();Statement sql=worker.createStatement()) {
            sql.execute("INSERT INTO rag_chunk(id,document_id,chunk_no,content,content_hash,token_count,char_count,source_field,status,processing_generation,created_at,updated_at) VALUES('chunk2','doc',2,'Test','hash',1,4,'content','PENDING_EMBEDDING',0,NOW(),NOW())");
            sql.execute("INSERT INTO rag_embedding_task(id,chunk_id,task_key,provider,model,status,attempt_count,created_at,updated_at) VALUES('task2','chunk2','task2','test','test','PENDING',0,NOW(),NOW())");
            String marker=worker.getCatalog()+"_gate";
            sql.execute("CREATE TRIGGER pause_multi_delete BEFORE DELETE ON rag_chunk FOR EACH ROW BEGIN IF OLD.id='chunk' THEN DO GET_LOCK('"+marker+"',0); DO SLEEP(1); DO RELEASE_LOCK('"+marker+"'); END IF; END");
            worker.setAutoCommit(false);long connectionId;
            try(ResultSet r=sql.executeQuery("SELECT CONNECTION_ID()")){r.next();connectionId=r.getLong(1);}
            try(ResultSet r=sql.executeQuery("SELECT id FROM rag_chunk WHERE id='chunk2' FOR UPDATE")){assertTrue(r.next());}
            var deletionAttempt=java.util.concurrent.CompletableFuture.supplyAsync(()->{try{deletion.delete("doc");return (Throwable)null;}catch(RuntimeException failure){return failure;}});
            Throwable workerFailure=null;Throwable deletionFailure;
            try {
                boolean entered=false;long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
                while(!entered&&System.nanoTime()<deadline) {
                    try(ResultSet r=sql.executeQuery("SELECT IS_USED_LOCK('"+marker+"')")){r.next();entered=r.getLong(1)>0;}
                    if(!entered)try(ResultSet r=sql.executeQuery("SELECT COUNT(*) FROM performance_schema.data_lock_waits w JOIN performance_schema.threads t ON t.THREAD_ID=w.BLOCKING_THREAD_ID WHERE t.PROCESSLIST_ID="+connectionId)){r.next();entered=r.getLong(1)>0;}
                    if(!entered)Thread.sleep(10);
                }
                assertTrue(entered,"deletion did not reach its lock phase");
                sql.setQueryTimeout(3);
                try(ResultSet r=sql.executeQuery("SELECT generation FROM rag_processing_counter WHERE id=1 FOR UPDATE")){assertTrue(r.next());}
                catch(SQLException failure){workerFailure=failure;}
            }finally{worker.rollback();}
            deletionFailure=deletionAttempt.get(10,java.util.concurrent.TimeUnit.SECONDS);
            sql.execute("DROP TRIGGER pause_multi_delete");
            assertNull(workerFailure,"worker counter acquisition deadlocked");assertNull(deletionFailure,"multi-chunk deletion deadlocked");
        }
    }
    @Inject finalassignmentbackend.rag.embedding.RagSchemaPreflight preflight;
    @Test void schemaPreflightRejectsAnIncompatibleSharedCounterWithoutResettingIt()throws Exception {
        preflight.requireReady();
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("ALTER TABLE rag_processing_counter MODIFY generation INT NOT NULL");
            try {assertThrows(IllegalStateException.class,()->preflight.requireReady());}
            finally {s.execute("ALTER TABLE rag_processing_counter MODIFY generation BIGINT NOT NULL");}
        }
        preflight.requireReady();
    }
    @Test void titleChangesRevokeAnActiveClaim() { assertIndexChangeRevokes("Changed title","content"); }
    @Test void sourceFieldChangesRevokeAnActiveClaim() { assertIndexChangeRevokes("Test","summary"); }
    private void assertIndexChangeRevokes(String title,String field) {
        var source=new finalassignmentbackend.rag.dto.RagSourceDocument("MANUAL","knowledge_document","change-source","v1","Test","Stable content","PUBLIC","/knowledge/change","{}","content");
        var initial=indexing.index(source);RagEmbeddingTask old=initial.embeddingTasks().getFirst();
        assertTrue(store.claim(old,old.getProvider(),old.getModel()));
        var changed=new finalassignmentbackend.rag.dto.RagSourceDocument("MANUAL","knowledge_document","change-source","v1",title,"Stable content","PUBLIC","/knowledge/change","{}",field);
        indexing.index(changed);
        assertEquals("PENDING",store.reload(old.getId()).getStatus());
        assertTrue(store.reload(old.getId()).getProcessingGeneration()>old.getProcessingGeneration());
    }
    @Test void pendingSelectionUsesTheDatabaseRetryClock()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {s.execute("UPDATE rag_embedding_task SET status='FAILED',next_retry_at=DATE_ADD(CURRENT_TIMESTAMP,INTERVAL 1 MINUTE)");}
        assertTrue(store.selectPending(10).isEmpty());
    }
    @Test void brokenChunkSelectionCannotExceedTheRequestedBatch()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            for(int i=2;i<=5;i++) {
                s.execute("INSERT INTO rag_chunk(id,document_id,chunk_no,content,content_hash,token_count,char_count,source_field,status,processing_generation,created_at,updated_at) VALUES('chunk"+i+"','doc',"+i+",'Test','hash',1,4,'content','EMBEDDED',0,NOW(),NOW())");
                s.execute("INSERT INTO rag_embedding_task(id,chunk_id,task_key,provider,model,status,attempt_count,created_at,updated_at) VALUES('task"+i+"','chunk"+i+"','task"+i+"','test','test','FAILED',1,NOW(),NOW())");
            }
        }
        assertEquals(2,store.selectChunksNeedingEmbedding(2).size());
    }
    @Test void twoWorkersHaveOnlyOneOwner()throws Exception {
        RagEmbeddingTask first=store.reload("task"),second=store.reload("task");
        java.util.concurrent.CountDownLatch start=new java.util.concurrent.CountDownLatch(1);
        var a=java.util.concurrent.CompletableFuture.supplyAsync(()->{await(start);return store.claim(first,"test","test");});
        var b=java.util.concurrent.CompletableFuture.supplyAsync(()->{await(start);return store.claim(second,"test","test");});
        start.countDown();
        assertEquals(1,(a.get(10,java.util.concurrent.TimeUnit.SECONDS)?1:0)+(b.get(10,java.util.concurrent.TimeUnit.SECONDS)?1:0));
    }
    private static void await(java.util.concurrent.CountDownLatch latch) {
        try{assertTrue(latch.await(5,java.util.concurrent.TimeUnit.SECONDS));}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
    }
    @Inject MyBatisRagEmbeddingTaskStore store;
    @Inject finalassignmentbackend.rag.service.RagIndexingService indexing;
    @Inject finalassignmentbackend.rag.service.RagDocumentDeletionService deletion;
    @Inject finalassignmentbackend.rag.embedding.RagEmbeddingWorker worker;
    @Test void fullRequeueVisitsEveryChunkInBoundedPages()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("INSERT INTO rag_chunk(id,document_id,chunk_no,content,content_hash,token_count,char_count,source_field,status,processing_generation,created_at,updated_at) VALUES('chunk2','doc',2,'Test','hash',1,4,'content','EMBEDDED',0,NOW(),NOW())");
        }
        assertEquals(2,worker.requeueAll(1).requeuedChunks());
    }
    @Test void documentDeletionRevokesItsClaimAndKeepsTheCounter()throws Exception {
        RagEmbeddingTask old=store.reload("task");assertTrue(store.claim(old,"test","test"));
        RagChunk chunk=store.findChunk("chunk");
        var result=deletion.delete("doc");
        assertEquals(1,result.documents());assertEquals(1,result.chunks());assertEquals(1,result.tasks());
        assertThrows(finalassignmentbackend.rag.embedding.RagClaimLostException.class,()->store.markSucceeded(chunk,old,"test","late"));
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT generation FROM rag_processing_counter WHERE id=1")){r.next();assertTrue(r.getLong(1)>old.getProcessingGeneration());}
    }
    @Test void repeatedIndexingKeepsAnUnchangedActiveClaim() {
        finalassignmentbackend.rag.dto.RagSourceDocument source=new finalassignmentbackend.rag.dto.RagSourceDocument("MANUAL","knowledge_document","claim-source","v1","Test","Stable content","PUBLIC","/knowledge/claim","{}","content");
        var first=indexing.index(source);
        RagEmbeddingTask claim=first.embeddingTasks().get(0);
        assertTrue(store.claim(claim,claim.getProvider(),claim.getModel()));
        var repeated=indexing.index(source);
        assertEquals("RUNNING",store.reload(claim.getId()).getStatus());
        assertEquals(claim.getProcessingGeneration(),store.reload(claim.getId()).getProcessingGeneration());
    }
    @BeforeEach void seed()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()) {
            s.execute("DELETE FROM rag_embedding_task");s.execute("DELETE FROM rag_chunk");s.execute("DELETE FROM rag_document");
            s.execute("INSERT INTO rag_document(id,source_type,source_table,source_id,source_version,title,content_hash,status,acl_scope,created_at,updated_at) VALUES('doc','LAW','laws','1','1','Test','hash','READY','PUBLIC',NOW(),NOW())");
            s.execute("INSERT INTO rag_chunk(id,document_id,chunk_no,content,content_hash,token_count,char_count,source_field,status,processing_generation,created_at,updated_at) VALUES('chunk','doc',1,'Test content','hash',2,12,'content','PENDING_EMBEDDING',0,NOW(),NOW())");
            s.execute("INSERT INTO rag_embedding_task(id,chunk_id,task_key,provider,model,status,attempt_count,created_at,updated_at) VALUES('task','chunk','task','test','test','PENDING',0,NOW(),NOW())");
        }
    }
    @Test void oldOwnerCannotFailOrCompleteItsReplacement()throws Exception {
        RagEmbeddingTask old=store.reload("task");assertTrue(store.claim(old,"test","test"));old=store.reload("task");
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement()){s.execute("UPDATE rag_embedding_task SET lease_until=DATE_SUB(NOW(),INTERVAL 1 MINUTE),updated_at=DATE_SUB(NOW(),INTERVAL 1 MINUTE) WHERE id='task'");}
        store.reclaimStaleRunning(Duration.ZERO);
        RagEmbeddingTask replacement=store.reload("task");assertTrue(store.claim(replacement,"test","test"));
        store.markFailed(old,"late failure",5,Duration.ZERO);
        assertEquals("RUNNING",status());
        RagChunk chunk=store.findChunk("chunk");
        RagEmbeddingTask stale=old;
        assertThrows(RuntimeException.class,()->store.markSucceeded(chunk,stale,"test","old embedding"));
        assertEquals("RUNNING",status());
    }
    @Test void atomicRequeueRevokesAnActiveOwner()throws Exception {
        RagEmbeddingTask old=store.reload("task");assertTrue(store.claim(old,"test","test"));old=store.reload("task");
        RagChunk chunk=store.findChunk("chunk");
        store.requeueChunk(chunk,"test","new-model");
        store.markFailed(old,"late failure",5,Duration.ZERO);
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT t.status,t.lease_owner,c.processing_generation,t.processing_generation FROM rag_embedding_task t JOIN rag_chunk c ON c.id=t.chunk_id WHERE t.id='task'")) {
            r.next();assertEquals("PENDING",r.getString(1));assertEquals("",r.getString(2));assertTrue(r.getLong(3)>0);assertEquals(r.getLong(3),r.getLong(4));
        }
    }
    private String status()throws Exception {
        try(Connection c=HardeningTestResource.connection();Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT status FROM rag_embedding_task WHERE id='task'")){r.next();return r.getString(1);}
    }
}
