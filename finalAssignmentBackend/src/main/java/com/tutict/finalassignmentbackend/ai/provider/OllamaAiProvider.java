package com.tutict.finalassignmentbackend.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tutict.finalassignmentbackend.ai.chat.OllamaSlotLimiter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import io.netty.channel.ChannelOption;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class OllamaAiProvider implements AiProvider {

    private final AiProviderProperties properties;
    private final WebClient.Builder webClientBuilder;
    private final ObjectMapper objectMapper;
    private final OllamaSlotLimiter slotLimiter;

    public OllamaAiProvider(
            AiProviderProperties properties,
            WebClient.Builder webClientBuilder,
            ObjectMapper objectMapper
    ) {
        this(properties, webClientBuilder, objectMapper, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public OllamaAiProvider(
            AiProviderProperties properties,
            WebClient.Builder webClientBuilder,
            ObjectMapper objectMapper,
            ObjectProvider<OllamaSlotLimiter> slotLimiter
    ) {
        this.properties = properties;
        this.webClientBuilder = webClientBuilder;
        this.objectMapper = objectMapper;
        this.slotLimiter = slotLimiter == null ? null : slotLimiter.getIfAvailable();
    }

    @Override
    public String providerName() {
        return "ollama";
    }

    @Override
    public boolean supportsStreaming() {
        return true;
    }

    @Override
    public Flux<AiToken> stream(AiChatPrompt prompt, AiGenerationOptions options) {
        if (!properties.getOllama().isEnabled()) {
            return Flux.error(new IllegalStateException("Ollama provider is disabled"));
        }
        Flux<AiToken> tokens = client()
                .post()
                .uri("/api/chat")
                .bodyValue(requestBody(prompt, true, options))
                .retrieve()
                .bodyToFlux(String.class)
                .flatMapIterable(this::parseStreamChunk)
                .timeout(options.streamingTimeout())
                .doOnCancel(() -> {
                });
        return slotLimiter == null ? tokens : slotLimiter.protect(tokens);
    }

    @Override
    public Mono<AiMessage> complete(AiChatPrompt prompt, AiGenerationOptions options) {
        if (!properties.getOllama().isEnabled()) {
            return Mono.error(new IllegalStateException("Ollama provider is disabled"));
        }
        Mono<AiMessage> completion = client()
                .post()
                .uri("/api/chat")
                .bodyValue(requestBody(prompt, false, options))
                .retrieve()
                .bodyToMono(String.class)
                .timeout(options.timeout())
                .map(this::readJson)
                .map(node -> {
                    Map<String, Object> metadata = new java.util.LinkedHashMap<>();
                    metadata.put("provider", providerName());
                    var calls = AiProviderToolSupport.parseToolCalls(node);
                    if (!calls.isEmpty()) metadata.put("toolCalls", calls);
                    return new AiMessage(extractText(node), metadata);
                });
        if (slotLimiter == null) {
            return completion;
        }
        Flux<AiToken> protectedTokens = slotLimiter.protect(completion.map(message ->
                new AiToken(message.text(), true, message.metadata())
        ).flux());
        return protectedTokens
                .filter(AiToken::finished)
                .single()
                .map(token -> new AiMessage(token.text(), token.metadata()));
    }

    @Override
    public Mono<ProviderHealth> health() {
        if (!properties.getOllama().isEnabled()) {
            return Mono.just(ProviderHealth.down("ollama provider disabled"));
        }
        return client()
                .get()
                .uri("/api/tags")
                .retrieve()
                .toBodilessEntity()
                .timeout(properties.getProvider().getTimeout())
                .map(response -> ProviderHealth.up("ollama reachable"))
                .onErrorResume(error -> Mono.just(ProviderHealth.down(error.getMessage())));
    }

    private WebClient client() {
        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 500)
                .responseTimeout(properties.getProvider().getTimeout());
        return webClientBuilder.clone()
                .baseUrl(properties.getOllama().getBaseUrl())
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .build();
    }

    private Map<String, Object> requestBody(AiChatPrompt prompt, boolean stream, AiGenerationOptions options) {
        java.util.LinkedHashMap<String, Object> body = new java.util.LinkedHashMap<>();
        String model = options.model() == null || options.model().isBlank()
                ? properties.getOllama().getChatModel()
                : options.model().trim();
        body.put("model", model);
        body.put("stream", stream);
        if (options.responseFormat() != null && !options.responseFormat().isEmpty()) {
            body.put("format", options.responseFormat());
        }
        body.put("messages", ollamaMessages(prompt));
        java.util.List<java.util.Map<String, Object>> tools = AiProviderToolSupport.toolsFrom(prompt);
        if (!tools.isEmpty()) {
            body.put("tools", tools);
        }
        java.util.LinkedHashMap<String, Object> ollamaOptions = new java.util.LinkedHashMap<>();
        Double temperature = options.temperature() == null
                ? properties.getOllama().getTemperature()
                : options.temperature();
        if (temperature != null) {
            ollamaOptions.put("temperature", temperature);
        }
        if (options.maxTokens() != null) {
            ollamaOptions.put("num_predict", options.maxTokens());
        }
        if (!ollamaOptions.isEmpty()) {
            body.put("options", ollamaOptions);
        }
        return body;
    }

    private List<AiToken> parseStreamChunk(String chunk) {
        List<AiToken> tokens = new ArrayList<>();
        for (String line : chunk.split("\\R")) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode node = readJson(line);
            boolean finished = node.path("done").asBoolean(false);
            java.util.List<java.util.Map<String, Object>> toolCalls = AiProviderToolSupport.parseToolCalls(node);
            java.util.Map<String, Object> metadata = toolCalls.isEmpty()
                    ? Map.of()
                    : Map.of("toolCalls", toolCalls);
            tokens.add(new AiToken(extractText(node), finished, metadata));
        }
        return tokens;
    }

    private List<Map<String, Object>> ollamaMessages(AiChatPrompt prompt) {
        List<Map<String, Object>> messages = new ArrayList<>();
        for (Map<String, Object> original : AiProviderToolSupport.messagesFrom(prompt)) {
            Map<String, Object> message = new java.util.LinkedHashMap<>(original);
            if (original.get("tool_calls") instanceof List<?> calls) {
                List<Map<String, Object>> converted = new ArrayList<>();
                for (Object raw : calls) {
                    if (!(raw instanceof Map<?, ?> call)) throw new IllegalArgumentException("Invalid tool call");
                    Map<String, Object> copy = new java.util.LinkedHashMap<>();
                    call.forEach((key, value) -> copy.put(String.valueOf(key), value));
                    if (call.get("function") instanceof Map<?, ?> function) {
                        Map<String, Object> adapted = new java.util.LinkedHashMap<>();
                        function.forEach((key, value) -> adapted.put(String.valueOf(key), value));
                        if (function.get("arguments") instanceof String arguments) {
                            JsonNode parsed = readJson(arguments);
                            if (!parsed.isObject()) throw new IllegalArgumentException("Tool arguments must be an object");
                            adapted.put("arguments", objectMapper.convertValue(parsed, Map.class));
                        }
                        copy.put("function", adapted);
                    }
                    converted.add(copy);
                }
                message.put("tool_calls", converted);
            }
            messages.add(message);
        }
        return messages;
    }

    private JsonNode readJson(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse Ollama response", ex);
        }
    }

    private String extractText(JsonNode node) {
        JsonNode message = node.path("message");
        if (message.hasNonNull("content")) {
            return message.path("content").asText("");
        }
        return node.path("response").asText("");
    }
}
