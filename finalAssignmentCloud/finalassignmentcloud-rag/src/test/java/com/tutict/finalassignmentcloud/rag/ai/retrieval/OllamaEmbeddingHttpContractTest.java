package com.tutict.finalassignmentcloud.rag.ai.retrieval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tutict.finalassignmentcloud.rag.ai.provider.AiProviderProperties;
import com.tutict.finalassignmentcloud.rag.config.RagProperties;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OllamaEmbeddingHttpContractTest {
    @Test
    void connectedModelStillHonorsConfiguredResponseTimeout() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (Endpoint endpoint = new Endpoint()) {
            endpoint.server.createContext("/api/embeddings", exchange -> {
                try {
                    release.await(5, TimeUnit.SECONDS);
                    reply(exchange, 200, "{\"embedding\":[1]}");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    exchange.close();
                }
            });
            try {
                IllegalStateException failure = assertTimeoutPreemptively(Duration.ofSeconds(3), () ->
                        assertThrows(IllegalStateException.class,
                                () -> endpoint.provider(Duration.ofMillis(250), 1).embed("ping")));
                assertInstanceOf(HttpTimeoutException.class, failure.getCause());
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void slowSuccessfulModelIsNotLimitedByConnectBudget() throws Exception {
        try (Endpoint endpoint = new Endpoint()) {
            endpoint.server.createContext("/api/embeddings", exchange -> {
                try {
                    Thread.sleep(1250);
                    reply(exchange, 200, "{\"embedding\":[3,4]}");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            float[] vector = assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
                    endpoint.provider(Duration.ofSeconds(3), 2).embed("ping"));
            assertArrayEquals(new float[]{0.6f, 0.8f}, vector, 0.0001f);
        }
    }

    @Test
    void legacy404FallsBackToEmbedEndpoint() throws Exception {
        AtomicInteger legacy = new AtomicInteger();
        AtomicInteger modern = new AtomicInteger();
        try (Endpoint endpoint = new Endpoint()) {
            endpoint.server.createContext("/api/embeddings", exchange -> {
                legacy.incrementAndGet();
                reply(exchange, 404, "{}");
            });
            endpoint.server.createContext("/api/embed", exchange -> {
                modern.incrementAndGet();
                reply(exchange, 200, "{\"embeddings\":[[1]]}");
            });
            assertArrayEquals(new float[]{1}, endpoint.provider(Duration.ofSeconds(2), 1).embed("ping"));
            assertEquals(1, legacy.get());
            assertEquals(1, modern.get());
        }
    }

    @Test
    void serviceFailureDoesNotRetryAlternateEndpoint() throws Exception {
        AtomicInteger modern = new AtomicInteger();
        try (Endpoint endpoint = new Endpoint()) {
            endpoint.server.createContext("/api/embeddings", exchange -> reply(exchange, 503, "{}"));
            endpoint.server.createContext("/api/embed", exchange -> {
                modern.incrementAndGet();
                reply(exchange, 200, "{\"embeddings\":[[1]]}");
            });
            RuntimeException failure = assertThrows(RuntimeException.class,
                    () -> endpoint.provider(Duration.ofSeconds(2), 1).embed("ping"));
            assertTrue(failure.getMessage().contains("HTTP 503"));
            assertEquals(0, modern.get());
        }
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static final class Endpoint implements AutoCloseable {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final java.util.concurrent.ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        Endpoint() throws IOException {
            server.setExecutor(executor);
            server.start();
        }
        OllamaEmbeddingProvider provider(Duration timeout, int dimensions) {
            AiProviderProperties ai = new AiProviderProperties();
            ai.getProvider().setTimeout(timeout);
            ai.getOllama().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            RagProperties rag = new RagProperties();
            rag.getEmbedding().setModel("test-model");
            rag.getEmbedding().setDimensions(dimensions);
            return new OllamaEmbeddingProvider(rag, ai, new ObjectMapper());
        }
        @Override public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }
}
