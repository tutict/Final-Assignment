package com.tutict.finalassignmentbackend.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.tutict.finalassignmentbackend.common.idempotency.IdempotentCommandExecutor;
import com.tutict.finalassignmentbackend.rag.dto.RagSourceDocument;
import com.tutict.finalassignmentbackend.rag.entity.*;
import com.tutict.finalassignmentbackend.rag.mapper.*;
import com.tutict.finalassignmentbackend.reliability.CommandFingerprint;
import com.tutict.finalassignmentbackend.reliability.LedgerBodyFingerprint;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Service
@ConditionalOnProperty(prefix="rag", name="enabled", havingValue="true")
public class RagDocumentCommands {
    public record Manual(String sourceId, String version, String title, String content, String acl, String route, String metadata) {}
    private final RagIndexingService indexing;
    private final RagDocumentMapper documents;
    private final RagChunkMapper chunks;
    private final RagEmbeddingTaskMapper tasks;
    private final IdempotentCommandExecutor commands;
    public RagDocumentCommands(RagIndexingService indexing, RagDocumentMapper documents, RagChunkMapper chunks,
                               RagEmbeddingTaskMapper tasks, IdempotentCommandExecutor commands) {
        this.indexing=indexing; this.documents=documents; this.chunks=chunks; this.tasks=tasks; this.commands=commands;
    }
    public IdempotentCommandExecutor.Result<RagIndexingService.RagIndexingResult> createManual(Manual request, String key, String caller) {
        String fingerprint=CommandFingerprint.of(Arrays.asList(caller, request.sourceId(), request.version(), request.title(),
                request.content(), request.acl(), request.route(), request.metadata()));
        boolean keyed=key!=null&&!key.isBlank();
        String sourceId=blank(request.sourceId()) ? "manual-"+(keyed?LedgerBodyFingerprint.sha256(caller+"|"+key).replace("sha256:", ""):UUID.randomUUID()) : request.sourceId();
        String version=blank(request.version())?(keyed?"v1":"v"+System.currentTimeMillis()):request.version();
        var source=new RagSourceDocument("MANUAL","manual_rag_document",sourceId,version,request.title(),request.content(),
                blank(request.acl())?"PUBLIC":request.acl(),blank(request.route())?"":request.route(),request.metadata(),"content");
        return commands.execute(key,"RAG_MANUAL_CREATE","/api/rag/admin/documents/manual",fingerprint,
                ()->indexing.index(source),ignored->null,()->read(sourceId,version));
    }
    private RagIndexingService.RagIndexingResult read(String sourceId,String version) {
        var document=documents.selectById(RagHashSupport.stableId("doc","manual_rag_document",sourceId,version));
        if(document==null) throw new IllegalStateException("The recorded RAG document no longer exists");
        List<RagChunk> result=chunks.selectList(new QueryWrapper<RagChunk>().eq("document_id",document.getId()).orderByAsc("chunk_no"));
        List<RagEmbeddingTask> embedding=result.isEmpty()?List.of():tasks.selectList(new QueryWrapper<RagEmbeddingTask>().in("chunk_id",result.stream().map(RagChunk::getId).toList()));
        return new RagIndexingService.RagIndexingResult(document,result,embedding);
    }
    private static boolean blank(String value) { return value==null||value.isBlank(); }
}
