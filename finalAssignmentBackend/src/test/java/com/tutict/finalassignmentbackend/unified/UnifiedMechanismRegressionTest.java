package com.tutict.finalassignmentbackend.unified;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.tutict.finalassignmentbackend.ai.chat.AiChatService;
import com.tutict.finalassignmentbackend.ai.chat.AiChatStreamRequest;
import com.tutict.finalassignmentbackend.ai.chat.ChatStreamService;
import com.tutict.finalassignmentbackend.ai.chat.OllamaSlotLimiter;
import com.tutict.finalassignmentbackend.ai.provider.*;
import com.tutict.finalassignmentbackend.appeal.cache.AppealCachePolicy;
import com.tutict.finalassignmentbackend.appeal.infrastructure.cache.AppealRecordCacheService;
import com.tutict.finalassignmentbackend.appeal.infrastructure.transaction.AfterCommitExecutor;
import com.tutict.finalassignmentbackend.common.idempotency.IdempotentKafkaMessageProcessor;
import com.tutict.finalassignmentbackend.entity.payment.PaymentRecord;
import com.tutict.finalassignmentbackend.kafkaListener.PaymentRecordKafkaListener;
import com.tutict.finalassignmentbackend.service.payment.PaymentRecordService;
import org.junit.jupiter.api.Test;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.cache.transaction.TransactionAwareCacheManagerProxy;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.support.DefaultMessageHandlerMethodFactory;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Flux;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class UnifiedMechanismRegressionTest {
    @Test void rollbackDoesNotInvalidateCache() {
        var manager = new ConcurrentMapCacheManager(AppealRecordCacheService.CACHE_NAME);
        var cache = manager.getCache(AppealRecordCacheService.CACHE_NAME);
        cache.put(1L, "Unprocessed");
        TransactionSynchronizationManager.initSynchronization();
        try {
            new AppealCachePolicy(new AppealRecordCacheService(manager)).onWrite();
            TransactionSynchronizationUtils.triggerAfterCompletion(org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);
            assertThat(cache.get(1L)).isNotNull();
        } finally { TransactionSynchronizationManager.clearSynchronization(); }
    }

    @Test void cacheFailureDoesNotTurnDurableCommitIntoBusinessFailure() {
        var cache = mock(org.springframework.cache.Cache.class);
        var manager = mock(org.springframework.cache.CacheManager.class);
        when(manager.getCache(AppealRecordCacheService.CACHE_NAME)).thenReturn(cache);
        doThrow(new IllegalStateException("cache unavailable")).when(cache).clear();
        TransactionSynchronizationManager.initSynchronization();
        try {
            new AppealCachePolicy(new AppealRecordCacheService(manager)).onWrite();
            org.assertj.core.api.Assertions.assertThatCode(TransactionSynchronizationUtils::triggerAfterCommit).doesNotThrowAnyException();
            verify(cache).clear();
        } finally { TransactionSynchronizationManager.clearSynchronization(); }
    }
    @Test void committedInvalidationClearsTransactionAwareCache() {
        var underlying = new ConcurrentMapCacheManager(AppealRecordCacheService.CACHE_NAME);
        var manager = new TransactionAwareCacheManagerProxy(underlying);
        var policy = new AppealCachePolicy(new AppealRecordCacheService(manager));
        underlying.getCache(AppealRecordCacheService.CACHE_NAME).put(1L, "Unprocessed");
        TransactionSynchronizationManager.initSynchronization();
        try {
            policy.onWrite();
            assertThat(underlying.getCache(AppealRecordCacheService.CACHE_NAME).get(1L)).isNotNull();
            TransactionSynchronizationUtils.triggerAfterCommit();
            assertThat(underlying.getCache(AppealRecordCacheService.CACHE_NAME).get(1L)).isNull();
        } finally { TransactionSynchronizationManager.clearSynchronization(); }
    }

    @Test void kafkaUuidHeaderBindsBeforeIdempotentReplay() throws Exception {
        var service = mock(PaymentRecordService.class);
        var processor = mock(IdempotentKafkaMessageProcessor.class);
        var payment = new PaymentRecord();
        when(processor.deserialize("{}", PaymentRecord.class)).thenReturn(payment);
        String key = "b2ed1dd4-f8b7-4ebd-95c6-bfce81e3b788";
        when(service.shouldSkipProcessing(key)).thenReturn(true);
        var listener = new PaymentRecordKafkaListener(service, processor);
        var factory = new DefaultMessageHandlerMethodFactory();
        factory.afterPropertiesSet();
        var method = Arrays.stream(PaymentRecordKafkaListener.class.getMethods())
                .filter(candidate -> candidate.getName().equals("onPaymentRecordCreate")).findFirst().orElseThrow();
        var ack = mock(Acknowledgment.class);
        factory.createInvocableHandlerMethod(listener, method).invoke(
                MessageBuilder.withPayload("{}").setHeader(KafkaHeaders.RECEIVED_KEY, key).build(), ack);
        verify(service).shouldSkipProcessing(key);
        verify(ack).acknowledge();
    }

    @Test void ollamaWireUsesObjectArgumentsAndPreservesToolCalls() throws Exception {
        var mapper = new ObjectMapper();
        var captured = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            captured.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"message\":{\"content\":\"\",\"tool_calls\":[{\"id\":\"call-1\",\"function\":{\"name\":\"query_rag_status\",\"arguments\":{}}}]},\"done\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response); exchange.close();
        });
        server.start();
        try {
            var properties = new AiProviderProperties();
            properties.getOllama().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            var limiter = new OllamaSlotLimiter(1, 2, Duration.ofSeconds(10));
            var blocker = limiter.protect(Flux.never()).subscribe();
            ObjectProvider<OllamaSlotLimiter> limiterProvider = mock(ObjectProvider.class);
            when(limiterProvider.getIfAvailable()).thenReturn(limiter);
            var provider = new OllamaAiProvider(properties, WebClient.builder(), mapper, limiterProvider);
            var function = Map.of("name", "query_rag_status", "arguments", "{}");
            var messages = List.of(Map.of("role", "assistant", "content", "", "tool_calls", List.of(Map.of("function", function))));
            var pending = provider.complete(new AiChatPrompt("test", Map.of("messages", messages)),
                    AiGenerationOptions.from(properties, Map.of())).toFuture();
            assertThat(captured.get()).isNull();
            blocker.dispose();
            var message = pending.get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(mapper.readTree(captured.get()).path("messages").get(0).path("tool_calls").get(0).path("function").path("arguments").isObject()).isTrue();
            assertThat(message.metadata().get("toolCalls")).isInstanceOf(List.class);
            assertThat(function.get("arguments")).isEqualTo("{}");
        } finally { server.stop(0); }
    }

    @Test void invalidInputIsNotModelFailure() {
        var service = new AiChatService(mock(ChatStreamService.class));
        var event = service.stream(new AiChatStreamRequest("", "test", Map.of())).blockFirst();
        assertThat(((Map<?, ?>) event.payload()).get("reason")).isEqualTo("invalid_request");
        assertThat(((Map<?, ?>) event.payload()).get("isFallback")).isEqualTo(false);
    }
}
