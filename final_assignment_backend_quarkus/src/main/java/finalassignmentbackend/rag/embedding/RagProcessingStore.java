package finalassignmentbackend.rag.embedding;

import finalassignmentbackend.rag.RagHashSupport;
import finalassignmentbackend.rag.entity.*;
import io.agroal.api.AgroalDataSource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import java.sql.*;
import java.time.Duration;
import java.util.*;

/** Shared protocol: lock chunk, then its tasks, then the persistent counter. */
@ApplicationScoped
public class RagProcessingStore {
    @Inject AgroalDataSource dataSource;

    /** Bulk transactions acquire every existing chunk/task before their first counter lock. */
    @Transactional
    public void lockDocumentChunks(String documentId) {
        try(Connection c=dataSource.getConnection();PreparedStatement s=c.prepareStatement("SELECT id FROM rag_chunk WHERE document_id=? ORDER BY id FOR UPDATE")) {
            s.setString(1,documentId);s.setQueryTimeout(3);List<String> ids=new ArrayList<>();
            try(ResultSet r=s.executeQuery()){while(r.next())ids.add(r.getString(1));}
            for(String id:ids)lockTasks(c,id);
        }catch(SQLException failure){throw dependency(failure);}
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public boolean claim(RagEmbeddingTask candidate,String provider,String model,int maxAttempts,long leaseMillis) {
        if(candidate==null||candidate.getId()==null)return false;
        try(Connection c=dataSource.getConnection()) {
            Task snapshot=task(c,candidate.getId(),false);
            if(snapshot==null)return false;
            Long chunkGeneration=lockChunk(c,snapshot.chunkId);
            List<Task> tasks=lockTasks(c,snapshot.chunkId);
            Task current=tasks.stream().filter(t->t.id.equals(snapshot.id)).findFirst().orElse(null);
            if(current==null||!eligible(current))return false;
            if(tasks.stream().anyMatch(t->!t.id.equals(current.id)&&"RUNNING".equals(t.status)&&t.active))return false;
            if(current.attempts>=Math.max(1,maxAttempts)) {
                update(c,"UPDATE rag_embedding_task SET status='POISONED',lease_owner='',lease_until=NULL,last_error='Processing attempt limit exhausted',updated_at=CURRENT_TIMESTAMP(3) WHERE id=?",current.id);
                return false;
            }
            if(chunkGeneration==null) {
                update(c,"UPDATE rag_embedding_task SET status='POISONED',lease_owner='',lease_until=NULL,last_error='Chunk missing',updated_at=CURRENT_TIMESTAMP(3) WHERE id=?",current.id);
                return false;
            }
            long generation=nextGeneration(c);String owner="quarkus:"+UUID.randomUUID();
            update(c,"UPDATE rag_chunk SET processing_generation=?,status='PENDING_EMBEDDING',updated_at=CURRENT_TIMESTAMP(3) WHERE id=?",generation,current.chunkId);
            update(c,"UPDATE rag_embedding_task SET processing_generation=?,lease_owner=?,lease_until=TIMESTAMPADD(MICROSECOND,?,CURRENT_TIMESTAMP(3)),status='RUNNING',attempt_count=attempt_count+1,provider=?,model=?,next_retry_at=NULL,last_error=NULL,updated_at=CURRENT_TIMESTAMP(3) WHERE id=?",generation,owner,Math.multiplyExact(leaseMillis,1000),provider,model,current.id);
            candidate.setChunkId(current.chunkId);candidate.setProcessingGeneration(generation);candidate.setLeaseOwner(owner);
            candidate.setAttemptCount(current.attempts+1);candidate.setStatus("RUNNING");candidate.setProvider(provider);candidate.setModel(model);
            return true;
        }catch(SQLException e){throw dependency(e);}
    }

    @Transactional
    public boolean current(RagEmbeddingTask claim) {
        try(Connection c=dataSource.getConnection()) {
            Long generation=lockChunk(c,claim.getChunkId());Task current=task(c,claim.getId(),true);
            return owns(claim,current)&&generation!=null&&generation.equals(claim.getProcessingGeneration());
        }catch(SQLException e){throw dependency(e);}
    }

    @Transactional
    public void succeed(RagChunk chunk,RagEmbeddingTask claim,String model,String hash) {
        try(Connection c=dataSource.getConnection()) {
            Long generation=lockChunk(c,claim.getChunkId());Task current=task(c,claim.getId(),true);
            if(!owns(claim,current)||generation==null||!generation.equals(claim.getProcessingGeneration())||!Objects.equals(chunk.getId(),claim.getChunkId()))throw new RagClaimLostException();
            if(update(c,"UPDATE rag_chunk SET status='EMBEDDED',embedding_model=?,embedding_hash=?,updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND processing_generation=?",model,hash,claim.getChunkId(),claim.getProcessingGeneration())!=1)throw new RagClaimLostException();
            if(update(c,"UPDATE rag_embedding_task SET status='SUCCEEDED',lease_owner='',lease_until=NULL,next_retry_at=NULL,last_error=NULL,updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND lease_owner=? AND processing_generation=? AND status='RUNNING'",claim.getId(),claim.getLeaseOwner(),claim.getProcessingGeneration())!=1)throw new RagClaimLostException();
            chunk.setStatus("EMBEDDED");chunk.setEmbeddingModel(model);chunk.setEmbeddingHash(hash);
        }catch(SQLException e){throw dependency(e);}
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void fail(RagEmbeddingTask claim,String message,int maxAttempts,Duration delay,boolean poison) {
        if(claim==null)return;
        try(Connection c=dataSource.getConnection()) {
            Long generation=lockChunk(c,claim.getChunkId());Task current=task(c,claim.getId(),true);
            if(!owns(claim,current)||generation==null||!generation.equals(claim.getProcessingGeneration()))return;
            boolean terminal=poison||current.attempts>=Math.max(1,maxAttempts);
            update(c,"UPDATE rag_embedding_task SET status=?,lease_owner='',lease_until=NULL,last_error=?,next_retry_at=TIMESTAMPADD(MICROSECOND,?,CURRENT_TIMESTAMP(3)),updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND lease_owner=? AND processing_generation=?",terminal?"POISONED":"FAILED",clip(message),Math.multiplyExact(Math.max(0,delay.toMillis()),1000),claim.getId(),claim.getLeaseOwner(),claim.getProcessingGeneration());
            if(terminal)update(c,"UPDATE rag_embedding_task SET next_retry_at=NULL WHERE id=?",claim.getId());
        }catch(SQLException e){throw dependency(e);}
    }

    /** One transaction revokes all old owners and queues the current chunk. */
    @Transactional
    public int requeue(String chunkId,String provider,String model) {
        return requeueDetailed(chunkId,provider,model).chunks();
    }

    public record QueueCounts(int chunks,int tasks,int created) { }

    @Transactional
    public QueueCounts requeueDetailed(String chunkId,String provider,String model) {
        try(Connection c=dataSource.getConnection()) {
            Long old=lockChunk(c,chunkId);if(old==null)return new QueueCounts(0,0,0);
            List<Task> tasks=lockTasks(c,chunkId);long generation=nextGeneration(c);
            update(c,"UPDATE rag_chunk SET processing_generation=?,status='PENDING_EMBEDDING',embedding_model=?,embedding_hash=NULL,updated_at=CURRENT_TIMESTAMP(3) WHERE id=?",generation,model,chunkId);
            if(tasks.isEmpty()) {
                String id=RagHashSupport.stableId("emb",chunkId,provider,model);
                update(c,"INSERT INTO rag_embedding_task(id,chunk_id,task_key,provider,model,status,attempt_count,processing_generation,lease_owner,lease_until,created_at,updated_at) VALUES(?,?,?,?,?,'PENDING',0,?,'',NULL,CURRENT_TIMESTAMP(3),CURRENT_TIMESTAMP(3))",id,chunkId,id,provider,model,generation);
            }else {
                for(int i=1;i<tasks.size();i++)update(c,"DELETE FROM rag_embedding_task WHERE id=?",tasks.get(i).id);
                update(c,"UPDATE rag_embedding_task SET processing_generation=?,status='PENDING',attempt_count=0,lease_owner='',lease_until=NULL,provider=?,model=?,next_retry_at=NULL,last_error=NULL,updated_at=CURRENT_TIMESTAMP(3) WHERE id=?",generation,provider,model,tasks.get(0).id);
            }
            return new QueueCounts(1,tasks.isEmpty()?0:1,tasks.isEmpty()?1:0);
        }catch(SQLException e){throw dependency(e);}
    }

    public record Deletion(String chunkId,long generation,int tasks) { }

    @Transactional
    public Deletion deleteChunk(String chunkId) {
        try(Connection c=dataSource.getConnection()) {
            Long current=lockChunk(c,chunkId);
            if(current==null)return null;
            List<Task> tasks=lockTasks(c,chunkId);long generation=nextGeneration(c);
            update(c,"DELETE FROM rag_embedding_task WHERE chunk_id=?",chunkId);
            update(c,"DELETE FROM rag_chunk WHERE id=?",chunkId);
            return new Deletion(chunkId,generation,tasks.size());
        }catch(SQLException e){throw dependency(e);}
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public int reclaimExpired() {
        try(Connection c=dataSource.getConnection()) {
            return update(c,"UPDATE rag_embedding_task SET status='FAILED',lease_owner='',lease_until=NULL,next_retry_at=NULL,last_error='Processing lease expired',updated_at=CURRENT_TIMESTAMP(3) WHERE status='RUNNING' AND (lease_until IS NULL OR lease_until<=CURRENT_TIMESTAMP(3))");
        }catch(SQLException e){throw dependency(e);}
    }

    private boolean eligible(Task row) {
        return "PENDING".equals(row.status)||("FAILED".equals(row.status)&&row.due)||("RUNNING".equals(row.status)&&!row.active);
    }
    private boolean owns(RagEmbeddingTask claim,Task row) {
        return row!=null&&"RUNNING".equals(row.status)&&row.active&&row.generation>0&&Objects.equals(row.owner,claim.getLeaseOwner())&&Objects.equals(row.generation,claim.getProcessingGeneration());
    }
    private Long lockChunk(Connection c,String id)throws SQLException {
        try(PreparedStatement s=c.prepareStatement("SELECT processing_generation FROM rag_chunk WHERE id=? FOR UPDATE")){s.setString(1,id);s.setQueryTimeout(3);try(ResultSet r=s.executeQuery()){return r.next()?r.getLong(1):null;}}
    }
    private List<Task> lockTasks(Connection c,String chunk)throws SQLException {
        try(PreparedStatement s=c.prepareStatement(taskSelect()+" WHERE chunk_id=? ORDER BY id FOR UPDATE")){s.setString(1,chunk);s.setQueryTimeout(3);try(ResultSet r=s.executeQuery()){List<Task> tasks=new ArrayList<>();while(r.next())tasks.add(row(r));return tasks;}}
    }
    private Task task(Connection c,String id,boolean lock)throws SQLException {
        try(PreparedStatement s=c.prepareStatement(taskSelect()+" WHERE id=?"+(lock?" FOR UPDATE":""))){s.setString(1,id);s.setQueryTimeout(3);try(ResultSet r=s.executeQuery()){return r.next()?row(r):null;}}
    }
    private String taskSelect(){return "SELECT *,lease_until>CURRENT_TIMESTAMP(3) AS active_lease,(next_retry_at IS NULL OR next_retry_at<=CURRENT_TIMESTAMP(3)) AS retry_due FROM rag_embedding_task";}
    private Task row(ResultSet r)throws SQLException{return new Task(r.getString("id"),r.getString("chunk_id"),r.getString("status"),r.getString("lease_owner"),r.getLong("processing_generation"),r.getInt("attempt_count"),r.getBoolean("active_lease"),r.getBoolean("retry_due"));}
    private long nextGeneration(Connection c)throws SQLException {
        try(PreparedStatement s=c.prepareStatement("SELECT generation FROM rag_processing_counter WHERE id=1 FOR UPDATE")){s.setQueryTimeout(3);try(ResultSet r=s.executeQuery()){if(!r.next())throw new IllegalStateException("RAG processing counter is missing");long generation=Math.addExact(r.getLong(1),1);if(generation<=0)throw new IllegalStateException("Invalid RAG processing generation");update(c,"UPDATE rag_processing_counter SET generation=? WHERE id=1",generation);return generation;}}
    }
    private int update(Connection c,String sql,Object...values)throws SQLException {try(PreparedStatement s=c.prepareStatement(sql)){s.setQueryTimeout(3);for(int i=0;i<values.length;i++)s.setObject(i+1,values[i]);return s.executeUpdate();}}
    private String clip(String message){if(message==null)return "";return message.codePointCount(0,message.length())>500?message.substring(0,message.offsetByCodePoints(0,500)):message;}
    private RuntimeException dependency(SQLException cause){return new finalassignmentbackend.reliability.LedgerDependencyException(cause);}
    private record Task(String id,String chunkId,String status,String owner,long generation,int attempts,boolean active,boolean due) { }
}
