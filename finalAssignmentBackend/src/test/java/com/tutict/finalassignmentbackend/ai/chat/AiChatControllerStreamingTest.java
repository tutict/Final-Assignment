package com.tutict.finalassignmentbackend.ai.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tutict.finalassignmentbackend.ai.provider.AiChatPrompt;
import com.tutict.finalassignmentbackend.ai.provider.AiGenerationOptions;
import com.tutict.finalassignmentbackend.ai.provider.AiMessage;
import com.tutict.finalassignmentbackend.ai.provider.AiProvider;
import com.tutict.finalassignmentbackend.ai.provider.AiProviderProperties;
import com.tutict.finalassignmentbackend.ai.provider.AiProviderRegistry;
import com.tutict.finalassignmentbackend.ai.provider.AiToken;
import com.tutict.finalassignmentbackend.ai.provider.NoopAiProvider;
import com.tutict.finalassignmentbackend.ai.provider.ProviderHealth;
import com.tutict.finalassignmentbackend.dto.response.ApiResponse;
import com.tutict.finalassignmentbackend.reliability.ModelCallBulkhead;
import com.tutict.finalassignmentbackend.service.ai.ChatAgent;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AiChatControllerStreamingTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test void admittedQueuedWorkFailureIsNotQueueTimeout() throws Exception {
        var limiter = new AiUserStreamLimiter();
        var first = limiter.tryAdmit(AiCallerIdentity.anonymous().userKey());
        var service = mock(AiChatService.class);
        org.mockito.Mockito.when(service.stream(org.mockito.ArgumentMatchers.any(AiChatStreamRequest.class), org.mockito.ArgumentMatchers.any()))
                .thenReturn(Flux.error(new IllegalStateException("model failed after admission")));
        var controller = new AiChatController(service, new StreamEventWriter(objectMapper), mock(ChatAgent.class), true, null, limiter, null);
        var pending = responseStream(controller.stream(new AiChatStreamRequest("hello", "queued-work", Map.of()))).collectList().toFuture();
        first.release();
        var events = pending.get(3, TimeUnit.SECONDS);
        JsonNode last = objectMapper.readTree(events.getLast().data());
        assertThat(last.path("payload").path("reason").asText()).isEqualTo("model_unavailable");
    }

    @Test
    void streamsTypedSseTokenTokenDone() {
        AiProvider provider = provider("primary", Flux.just(
                new AiToken("你好", false, Map.of()),
                new AiToken("Mock", false, Map.of()),
                new AiToken("", true, Map.of())
        ));
        AiChatController controller = controller(provider, Duration.ofSeconds(5), Duration.ofSeconds(15), true);

        ResponseEntity<?> response = controller.stream(new AiChatStreamRequest("hello", "session-1", Map.of()));
        assertThat(response.getStatusCode().value()).isEqualTo(200);

        List<ServerSentEvent<String>> events = responseStream(response)
                .collectList()
                .block(Duration.ofSeconds(1));

        assertThat(events).hasSize(3);
        assertSse(events.get(0), "token", "你好");
        assertSse(events.get(1), "token", "Mock");
        assertSse(events.get(2), "done", null);
    }

    @Test
    void thirdStreamFromSameUserReturns429() {
        AiUserStreamLimiter limiter = new AiUserStreamLimiter();
        AiChatController controller = new AiChatController(
                new AiChatService(service(
                        provider("primary", Flux.never()),
                        Duration.ofSeconds(5),
                        Duration.ofSeconds(15)
                )),
                new StreamEventWriter(objectMapper),
                mock(ChatAgent.class),
                true,
                null,
                limiter,
                new com.tutict.finalassignmentbackend.ai.agent.InMemoryAgentDraftStore()
        );
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        "driver-a",
                        "n/a",
                        java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_USER"))
                )
        );
        try {
            ResponseEntity<?> first = controller.stream(new AiChatStreamRequest("hello", "s1", Map.of()));
            ResponseEntity<?> second = controller.stream(new AiChatStreamRequest("hello", "s2", Map.of()));
            ResponseEntity<?> third = controller.stream(new AiChatStreamRequest("hello", "s3", Map.of()));
            assertThat(first.getStatusCode().value()).isEqualTo(200);
            assertThat(second.getStatusCode().value()).isEqualTo(200);
            assertThat(third.getStatusCode().value()).isEqualTo(429);
            ApiResponse<?> body = (ApiResponse<?>) third.getBody();
            assertThat(body.getErrorCode()).isEqualTo("TOO_MANY_REQUESTS");
            assertThat(body.getMessage()).isEqualTo("请等待当前回答结束");
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void rejectsWhenStreamingFeatureFlagIsDisabled() {
        AiChatController controller = controller(
                provider("primary", Flux.empty()),
                Duration.ofSeconds(5),
                Duration.ofSeconds(15),
                false
        );

        ResponseEntity<?> response = controller.stream(new AiChatStreamRequest("hello", null, Map.of()));

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody()).isInstanceOf(ApiResponse.class);
        ApiResponse<?> body = (ApiResponse<?>) response.getBody();
        assertThat(body.isSuccess()).isFalse();
        assertThat(body.getErrorCode()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(body.getMessage()).isEqualTo("AI \u6d41\u5f0f\u670d\u52a1\u6682\u672a\u542f\u7528");
    }

    @Test
    void emitsKeepaliveWhenProviderIsIdle() {
        ChatStreamService service = service(
                provider("primary", Flux.never()),
                Duration.ofSeconds(5),
                Duration.ofMillis(10)
        );

        ChatStreamEvent event = service.stream(new AiChatStreamRequest("hello", "session-1", Map.of()))
                .blockFirst(Duration.ofMillis(200));

        assertThat(event).isNotNull();
        assertThat(event.type()).isEqualTo(ChatStreamEventType.KEEPALIVE.wireName());
    }

    @Test
    void fallsBackOnProviderTimeout() {
        AiProvider primary = provider("primary", Flux.never());
        AiProvider fallback = provider("fallback", Flux.just(
                new AiToken("fallback", false, Map.of()),
                new AiToken("", true, Map.of())
        ));
        ChatStreamService service = service(
                List.of(primary, fallback),
                "primary",
                "fallback",
                Duration.ofMillis(10),
                Duration.ofSeconds(60)
        );

        List<ChatStreamEvent> events = service.stream(new AiChatStreamRequest("hello", "session-1", Map.of()))
                .collectList()
                .block(Duration.ofMillis(500));

        assertThat(events).hasSize(2);
        assertThat(events.get(0).type()).isEqualTo(ChatStreamEventType.TOKEN.wireName());
        assertThat(events.get(0).token()).isEqualTo("fallback");
        assertThat(events.get(0).payload().toString()).contains("provider=fallback");
        assertThat(events.get(1).type()).isEqualTo(ChatStreamEventType.DONE.wireName());
    }

    @Test
    void cancellationPropagatesToProvider() throws InterruptedException {
        AtomicBoolean canceled = new AtomicBoolean(false);
        CountDownLatch firstEvent = new CountDownLatch(1);
        AiProvider primary = provider(
                "primary",
                Flux.interval(Duration.ofMillis(10))
                        .map(index -> new AiToken("token-" + index, false, Map.of()))
                        .doOnCancel(() -> canceled.set(true))
        );
        ChatStreamService service = service(primary, Duration.ofSeconds(5), Duration.ofSeconds(15));

        Disposable subscription = service.stream(new AiChatStreamRequest("hello", "session-1", Map.of()))
                .subscribe(event -> firstEvent.countDown());
        assertThat(firstEvent.await(500, TimeUnit.MILLISECONDS)).isTrue();
        subscription.dispose();

        assertThat(canceled).isTrue();
    }

    private AiChatController controller(
            AiProvider provider,
            Duration streamingTimeout,
            Duration keepAlive,
            boolean enabled
    ) {
        ChatStreamService streamService = service(provider, streamingTimeout, keepAlive);
        AiChatService chatService = new AiChatService(streamService);
        StreamEventWriter writer = new StreamEventWriter(objectMapper);
        return new AiChatController(chatService, writer, mock(ChatAgent.class), enabled);
    }

    @Test
    void streamDegradesImmediatelyWhenModelBulkheadIsFull() {
        AtomicBoolean called = new AtomicBoolean(false);
        AiProvider provider = new AiProvider() {
            @Override
            public String providerName() {
                return "primary";
            }

            @Override
            public boolean supportsStreaming() {
                return true;
            }

            @Override
            public Flux<AiToken> stream(AiChatPrompt prompt, AiGenerationOptions options) {
                called.set(true);
                return Flux.just(new AiToken("should-not-run", true, Map.of()));
            }

            @Override
            public Mono<AiMessage> complete(AiChatPrompt prompt, AiGenerationOptions options) {
                called.set(true);
                return Mono.just(new AiMessage("should-not-run", Map.of()));
            }

            @Override
            public Mono<ProviderHealth> health() {
                return Mono.just(ProviderHealth.up("primary"));
            }
        };
        ChatStreamService gated = new ChatStreamService(
                registry(List.of(provider), "primary", "noop"),
                Duration.ofSeconds(30),
                ModelCallBulkhead.exhausted(),
                (com.tutict.finalassignmentbackend.reliability.ReliabilityMetrics) null
        );

        List<ChatStreamEvent> events = gated.stream(new AiChatStreamRequest("hello", "session-full", Map.of()))
                .collectList()
                .block(Duration.ofSeconds(2));

        assertThat(called).isFalse();
        assertThat(events).isNotEmpty();
        assertThat(events).anyMatch(event -> event.payload() instanceof Map<?, ?> payload
                && Boolean.TRUE.equals(payload.get("isFallback")));
    }

    private AiProviderRegistry registry(List<AiProvider> providers, String primary, String fallback) {
        AiProviderProperties properties = new AiProviderProperties();
        properties.getProvider().setPrimary(primary);
        properties.getProvider().setFallback(fallback);
        properties.getProvider().setStreamingTimeout(Duration.ofSeconds(2));
        properties.getProvider().setRetryAttempts(0);
        return new AiProviderRegistry(
                Flux.concat(Flux.fromIterable(providers), Flux.just(new NoopAiProvider())).collectList().block(),
                properties
        );
    }

    private ChatStreamService service(AiProvider provider, Duration streamingTimeout, Duration keepAlive) {
        return service(List.of(provider), provider.providerName(), "noop", streamingTimeout, keepAlive);
    }

    private ChatStreamService service(
            List<AiProvider> providers,
            String primary,
            String fallback,
            Duration streamingTimeout,
            Duration keepAlive
    ) {
        AiProviderProperties properties = new AiProviderProperties();
        properties.getProvider().setPrimary(primary);
        properties.getProvider().setFallback(fallback);
        properties.getProvider().setStreamingTimeout(streamingTimeout);
        properties.getProvider().setRetryAttempts(0);
        AiProviderRegistry registry = new AiProviderRegistry(
                Flux.concat(Flux.fromIterable(providers), Flux.just(new NoopAiProvider())).collectList().block(),
                properties
        );
        return new ChatStreamService(registry, keepAlive);
    }

    private AiProvider provider(String name, Flux<AiToken> stream) {
        return new AiProvider() {
            @Override
            public String providerName() {
                return name;
            }

            @Override
            public boolean supportsStreaming() {
                return true;
            }

            @Override
            public Flux<AiToken> stream(AiChatPrompt prompt, AiGenerationOptions options) {
                return stream;
            }

            @Override
            public Mono<AiMessage> complete(AiChatPrompt prompt, AiGenerationOptions options) {
                return Mono.just(new AiMessage("", Map.of()));
            }

            @Override
            public Mono<ProviderHealth> health() {
                return Mono.just(ProviderHealth.up(name));
            }
        };
    }

    private void assertSse(ServerSentEvent<String> sse, String eventName, String token) {
        try {
            JsonNode data = objectMapper.readTree(sse.data());
            assertThat(sse.event()).isEqualTo(eventName);
            assertThat(data.get("type").asText()).isEqualTo(eventName);
            assertThat(data.get("sessionKey").asText()).isEqualTo("session-1");
            if (token == null) {
                assertThat(data.get("token").isNull()).isTrue();
            } else {
                assertThat(data.get("token").asText()).isEqualTo(token);
            }
        } catch (Exception ex) {
            throw new AssertionError("Invalid SSE data: " + sse.data(), ex);
        }
    }

    @SuppressWarnings("unchecked")
    private Flux<ServerSentEvent<String>> responseStream(ResponseEntity<?> response) {
        assertThat(response.getBody()).isInstanceOf(Flux.class);
        return (Flux<ServerSentEvent<String>>) response.getBody();
    }
}
