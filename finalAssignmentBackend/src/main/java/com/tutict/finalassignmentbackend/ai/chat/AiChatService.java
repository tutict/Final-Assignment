package com.tutict.finalassignmentbackend.ai.chat;

import com.tutict.finalassignmentbackend.ai.rag.dto.RetrievalResult;
import com.tutict.finalassignmentbackend.ai.rag.query.RagQueryRequest;
import com.tutict.finalassignmentbackend.ai.rag.query.ServerSideRagQueryRequest;
import com.tutict.finalassignmentbackend.ai.rag.query.RagQueryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.UUID;

@Service
public class AiChatService {

    private final ChatPipeline chatPipeline;
    private final RagQueryService ragQueryService;

    public AiChatService(ChatStreamService chatStreamService) {
        this(new ChatPipeline(chatStreamService), (RagQueryService) null);
    }

    @Autowired
    public AiChatService(ChatPipeline chatPipeline, ObjectProvider<RagQueryService> ragQueryService) {
        this(chatPipeline, ragQueryService == null ? null : ragQueryService.getIfAvailable());
    }

    AiChatService(ChatPipeline chatPipeline, RagQueryService ragQueryService) {
        this.chatPipeline = chatPipeline;
        this.ragQueryService = ragQueryService;
    }

    public Flux<ChatStreamEvent> stream(AiChatStreamRequest request) {
        return stream(request, AiCallerIdentity.anonymous());
    }

    public Flux<ChatStreamEvent> stream(AiChatStreamRequest request, AiCallerIdentity identity) {
        if (request == null || !request.hasMessage()) {
            return Flux.just(ChatStreamEvent.error(
                    null,
                    UUID.randomUUID().toString(),
                    "message is required", "invalid_request"
            ));
        }

        AiChatStreamRequest normalizedRequest = new AiChatStreamRequest(
                request.normalizedMessage(),
                request.sessionKey(),
                request.metadata()
        );
        return chatPipeline.stream(normalizedRequest, identity == null ? AiCallerIdentity.anonymous() : identity);
    }

    public List<RetrievalResult> retrieve(ServerSideRagQueryRequest request) {
        if (ragQueryService == null) {
            return List.of();
        }
        return ragQueryService.query(request);
    }
}
