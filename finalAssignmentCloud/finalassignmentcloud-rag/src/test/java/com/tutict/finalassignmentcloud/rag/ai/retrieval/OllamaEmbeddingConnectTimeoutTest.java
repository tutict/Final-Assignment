package com.tutict.finalassignmentcloud.rag.ai.retrieval;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tutict.finalassignmentcloud.rag.ai.provider.AiProviderProperties;
import com.tutict.finalassignmentcloud.rag.config.RagProperties;
import java.time.Duration;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import org.junit.jupiter.api.Test;

class OllamaEmbeddingConnectTimeoutTest {

    @Test
    void deadModelDoesNotKeepTheProviderTimeout() throws Exception {
        AiProviderProperties ai = new AiProviderProperties();
        ai.getProvider().setTimeout(Duration.ofSeconds(60));
        ai.getOllama().setEnabled(true);
        RagProperties rag = new RagProperties();
        rag.getEmbedding().setModel("unused");
        rag.getEmbedding().setDimensions(1);

        // 外部 TEST-NET 地址可能被网络设备接受连接；本地端点主动断开，稳定模拟不可用模型。
        try (ServerSocket server = new ServerSocket()) {
            server.bind(new InetSocketAddress("127.0.0.1", 0));
            ai.getOllama().setBaseUrl("http://127.0.0.1:" + server.getLocalPort());
            Thread closer = Thread.ofVirtual().start(() -> {
                while (!server.isClosed()) {
                    try (var socket = server.accept()) {
                        socket.setSoLinger(true, 0);
                    } catch (java.io.IOException closed) {
                        break;
                    }
                }
            });
            OllamaEmbeddingProvider provider = new OllamaEmbeddingProvider(rag, ai, new ObjectMapper());
            try {
                assertTimeoutPreemptively(Duration.ofSeconds(3), () ->
                        assertThrows(IllegalStateException.class, () -> provider.embed("ping")));
            } finally {
                server.close();
                closer.join(1000);
            }
        }
    }
}
