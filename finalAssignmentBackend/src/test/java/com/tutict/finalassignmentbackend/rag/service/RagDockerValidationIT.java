package com.tutict.finalassignmentbackend.rag.service;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.tutict.finalassignmentbackend.ai.rag.config.RagChunkIndexMapping;
import com.tutict.finalassignmentbackend.ai.rag.retrieval.EmbeddingProvider;
import com.tutict.finalassignmentbackend.integration.BaseIntegrationTest;
import com.tutict.finalassignmentbackend.rag.chunk.ChineseTextChunker;
import com.tutict.finalassignmentbackend.rag.config.RagProperties;
import com.tutict.finalassignmentbackend.rag.dto.RagSourceDocument;
import com.tutict.finalassignmentbackend.rag.embedding.RagChunkVectorIndexService;
import com.tutict.finalassignmentbackend.rag.embedding.RagEmbeddingService;
import com.tutict.finalassignmentbackend.rag.entity.RagEmbeddingTask;
import com.tutict.finalassignmentbackend.rag.mapper.*;
import com.tutict.finalassignmentbackend.reliability.BlacklistAccessPolicy;
import com.tutict.finalassignmentbackend.service.auth.TokenBlacklistService;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import org.aopalliance.intercept.MethodInterceptor;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.elasticsearch.client.elc.ElasticsearchTemplate;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.*;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

/** Opt-in: select this IT explicitly and provide the isolated TEST_ES_URI/TEST_REDIS_PORT endpoints. */
class RagDockerValidationIT extends BaseIntegrationTest {
    @Autowired RagDocumentMapper documents;
    @Autowired RagChunkMapper chunks;
    @Autowired RagEmbeddingTaskMapper tasks;
    @Autowired PlatformTransactionManager transactions;
    @Autowired JdbcTemplate jdbc;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private ElasticsearchClient client;
    private ElasticsearchTemplate operations;
    private RagProperties properties;
    private RagIndexingService indexing;
    private RagChunkVectorIndexService vectors;
    private RagSourceDocument source;
    private URI endpoint;
    private String documentId;
    private String chunkId;
    private String taskId;

    @BeforeEach
    void createActualServiceFixture() {
        String configured = Objects.requireNonNull(System.getenv("TEST_ES_URI"), "TEST_ES_URI is required for Docker IT");
        endpoint = URI.create(configured);
        assertThat(endpoint.getHost()).isEqualTo("127.0.0.1");
        assertThat(endpoint.getScheme()).isEqualTo("http");
        client = ElasticsearchClient.of(configuration -> configuration.host(endpoint));
        operations = new ElasticsearchTemplate(client);
        properties = new RagProperties();
        properties.setEnabled(true);
        properties.getEmbedding().setEnabled(true);
        properties.getEmbedding().setDimensions(3);
        properties.getEmbedding().setProvider("fixture");
        properties.getEmbedding().setModel("fixture-vector-3");
        String suffix = UUID.randomUUID().toString().replace("-", "");
        properties.getIndex().setName("s18_docker_" + suffix);
        properties.getIndex().setAlias("s18_docker_" + suffix + "_current");
        var beans = new StaticListableBeanFactory(Map.of("actualOperations", operations));
        vectors = new RagChunkVectorIndexService(beans.getBeanProvider(org.springframework.data.elasticsearch.core.ElasticsearchOperations.class),
                new RagChunkIndexMapping(properties), objectMapper);
        var vectorBeans = new StaticListableBeanFactory(Map.of("actualVectors", vectors));
        indexing = new RagIndexingService(new RagDocumentService(documents), new RagChunkService(chunks),
                new RagEmbeddingTaskService(tasks, properties), new ChineseTextChunker(500, 100),
                vectorBeans.getBeanProvider(RagChunkVectorIndexService.class));
        source = source("initial content", "ROLE");
        var result = new TransactionTemplate(transactions).execute(status -> indexing.index(source));
        documentId = result.document().getId();
        chunkId = result.chunks().getFirst().getId();
        taskId = result.embeddingTasks().getFirst().getId();
    }

    @AfterEach
    void deleteOwnedDatabaseAndIndexFixtures() throws Exception {
        try {
            if (documentId != null) {
                jdbc.update("DELETE FROM rag_embedding_task WHERE chunk_id IN (SELECT id FROM rag_chunk WHERE document_id=?)", documentId);
                jdbc.update("DELETE FROM rag_chunk WHERE document_id=?", documentId);
                jdbc.update("DELETE FROM rag_document WHERE id=?", documentId);
            }
            if (operations != null) {
                var ownIndex = operations.indexOps(IndexCoordinates.of(properties.getIndex().getName()));
                if (ownIndex.exists()) ownIndex.delete();
            }
        } finally {
            if (client != null) client._transport().close();
        }
    }

    @Test
    void actualVectorIndexStoresRestrictiveAclAndDenseVector() throws Exception {
        assertThat(worker(new FixtureEmbedding(new float[]{0, 1, 0})).processPendingBatch(1).succeededTasks()).isEqualTo(1);
        var stored = response("GET", "/" + properties.getIndex().getAlias() + "/_doc/" + chunkId, null);
        assertThat(stored.statusCode()).isEqualTo(200);
        var json = objectMapper.readTree(stored.body());
        assertThat(json.path("_source").path("acl_scope").asText()).isEqualTo("ROLE");
        assertThat(json.path("_source").path("acl_roles").get(0).asText()).isEqualTo("ADMIN");
        assertThat(json.path("_source").path("content").asText()).isEqualTo("initial content");
        assertThat(similarityToNewVector()).isCloseTo(2, within(0.001));
        assertThat(tasks.selectById(taskId).getStatus()).isEqualTo("SUCCEEDED");
    }

    @Test
    void rejectedAclCannotWidenActualStoredVector() throws Exception {
        worker(new FixtureEmbedding(new float[]{1, 0, 0})).processPendingBatch(1);
        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(status -> indexing.index(source("initial content", "USRE"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(documents.selectById(documentId).getAclScope()).isEqualTo("ROLE");
        var stored = response("GET", "/" + properties.getIndex().getAlias() + "/_doc/" + chunkId, null);
        assertThat(objectMapper.readTree(stored.body()).path("_source").path("acl_scope").asText()).isEqualTo("ROLE");
    }

    @Test
    void rollbackKeepsActualVectorAndCommitDeletesIt() throws Exception {
        worker(new FixtureEmbedding(new float[]{1, 0, 0})).processPendingBatch(1);
        var replacement = source("replacement content", "ROLE");
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            indexing.index(replacement);
            throw new IllegalStateException("rollback fixture");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(chunks.selectById(chunkId)).isNotNull();
        assertThat(response("GET", "/" + properties.getIndex().getAlias() + "/_doc/" + chunkId, null).statusCode()).isEqualTo(200);
        new TransactionTemplate(transactions).executeWithoutResult(status -> indexing.index(replacement));
        assertThat(chunks.selectById(chunkId)).isNull();
        assertThat(response("GET", "/" + properties.getIndex().getAlias() + "/_doc/" + chunkId, null).statusCode()).isEqualTo(404);
    }

    @Test
    void recoveredOwnerIsTheOnlyActualVectorPublisher() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FixtureEmbedding old = new FixtureEmbedding(new float[]{1, 0, 0}) {
            @Override public float[] embed(String content) {
                started.countDown();
                try {
                    if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("fixture wait timed out");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
                return super.embed(content);
            }
        };
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            var oldResult = pool.submit(() -> worker(old).processPendingBatch(1));
            try {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                jdbc.update("UPDATE rag_embedding_task SET updated_at=? WHERE id=?", LocalDateTime.now().minusMinutes(20), taskId);
                assertThat(worker(new FixtureEmbedding(new float[]{0, 1, 0})).processPendingBatch(1).succeededTasks()).isEqualTo(1);
            } finally { release.countDown(); }
            assertThat(oldResult.get(10, TimeUnit.SECONDS).succeededTasks()).isZero();
        }
        assertThat(tasks.selectById(taskId).getAttemptCount()).isEqualTo(2);
        assertThat(similarityToNewVector()).isCloseTo(2, within(0.001));
    }

    @Test
    void realElasticsearchRejectionRollsBackSuccessAndRecordsRetry() throws Exception {
        assertThat(worker(new FixtureEmbedding(new float[]{1, 0})).processPendingBatch(1).failedTasks()).isEqualTo(1);
        var stored = tasks.selectById(taskId);
        assertThat(stored.getStatus()).isEqualTo("FAILED");
        assertThat(stored.getLastError()).isNotBlank();
        assertThat(stored.getNextRetryAt()).isAfter(LocalDateTime.now());
        assertThat(chunks.selectById(chunkId).getStatus()).isEqualTo("PENDING_EMBEDDING");
        assertThat(response("GET", "/" + properties.getIndex().getAlias() + "/_doc/" + chunkId, null).statusCode()).isEqualTo(404);
    }

    @Test
    void actualRedisSharesRevocationBetweenInstancesAndExpiresTheKey() throws Exception {
        int port = Integer.parseInt(Objects.requireNonNull(System.getenv("TEST_REDIS_PORT"), "TEST_REDIS_PORT is required"));
        try (RedisFixture redis = new RedisFixture(port)) {
            String token = "docker-fixture-" + UUID.randomUUID();
            String key = "blacklist:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
            var first = new TokenBlacklistService(redis.template, false);
            var second = new TokenBlacklistService(redis.template, false);
            try {
                first.blacklist(token, 1000);
                assertThat(second.inspect(token)).isEqualTo(BlacklistAccessPolicy.Verdict.REVOKED);
                assertThat(redis.template.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 1000L);
                await().atMost(Duration.ofSeconds(4)).pollInterval(Duration.ofMillis(100))
                        .until(() -> !Boolean.TRUE.equals(redis.template.hasKey(key)));
                assertThat(new TokenBlacklistService(redis.template, false).inspect(token)).isEqualTo(BlacklistAccessPolicy.Verdict.CLEAR);
            } finally { redis.template.delete(key); }
        }
    }

    @Test
    void unreachableRedisCannotEraseLocalRevocationKnowledge() throws Exception {
        int unusedPort;
        try (ServerSocket reservation = new ServerSocket(0)) { unusedPort = reservation.getLocalPort(); }
        try (RedisFixture unavailable = new RedisFixture(unusedPort)) {
            var service = new TokenBlacklistService(unavailable.template, false);
            String token = "offline-fixture-" + UUID.randomUUID();
            assertThatThrownBy(() -> service.blacklist(token, 60000)).isInstanceOf(RuntimeException.class);
            assertThat(service.inspect(token)).isEqualTo(BlacklistAccessPolicy.Verdict.REVOKED);
            assertThat(service.inspect("unknown-fixture")).isEqualTo(BlacklistAccessPolicy.Verdict.UNAVAILABLE);
        }
    }

    @Test
    void actualBrokerRoundTripsAnOwnedTestRecord() throws Exception {
        String brokers = Objects.requireNonNull(System.getenv("TEST_KAFKA_SERVERS"), "TEST_KAFKA_SERVERS is required");
        String topic = "s18-docker-" + UUID.randomUUID();
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", brokers,
                "request.timeout.ms", "5000", "default.api.timeout.ms", "10000"))) {
            admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1))).all().get(10, TimeUnit.SECONDS);
            try {
                Map<String, Object> producerConfig = Map.of("bootstrap.servers", brokers,
                        "key.serializer", "org.apache.kafka.common.serialization.StringSerializer",
                        "value.serializer", "org.apache.kafka.common.serialization.StringSerializer",
                        "acks", "all", "retries", 0, "request.timeout.ms", 5000, "delivery.timeout.ms", 10000);
                try (KafkaProducer<String, String> producer = new KafkaProducer<>(producerConfig)) {
                    producer.send(new ProducerRecord<>(topic, "fixture-key", "docker-roundtrip")).get(10, TimeUnit.SECONDS);
                }
                Map<String, Object> consumerConfig = Map.of("bootstrap.servers", brokers, "group.id", topic,
                        "key.deserializer", "org.apache.kafka.common.serialization.StringDeserializer",
                        "value.deserializer", "org.apache.kafka.common.serialization.StringDeserializer",
                        "auto.offset.reset", "earliest", "enable.auto.commit", false,
                        "request.timeout.ms", 5000, "default.api.timeout.ms", 10000);
                boolean received = false;
                try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(consumerConfig)) {
                    consumer.subscribe(List.of(topic));
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                    while (!received && System.nanoTime() < deadline) {
                        for (var record : consumer.poll(Duration.ofMillis(500))) {
                            if ("fixture-key".equals(record.key()) && "docker-roundtrip".equals(record.value())) received = true;
                        }
                    }
                }
                assertThat(received).isTrue();
            } finally { admin.deleteTopics(List.of(topic)).all().get(10, TimeUnit.SECONDS); }
        }
    }

    private RagEmbeddingService worker(EmbeddingProvider provider) {
        ProxyFactory scoped = new ProxyFactory(tasks);
        scoped.addAdvice((MethodInterceptor) invocation -> {
            if (invocation.getMethod().getName().equals("selectList") && invocation.getArguments()[0] instanceof QueryWrapper<?> query) {
                query.eq("id", taskId);
            }
            return invocation.proceed();
        });
        return new RagEmbeddingService((RagEmbeddingTaskMapper) scoped.getProxy(), chunks, documents, provider, vectors, properties, transactions);
    }

    private RagSourceDocument source(String content, String scope) {
        return new RagSourceDocument("MANUAL", "s18_docker_validation", properties.getIndex().getName(), "v1", "fixture",
                content, scope, "", "{\"acl_roles\":[\"ADMIN\"]}", "content");
    }

    private double similarityToNewVector() throws Exception {
        operations.indexOps(IndexCoordinates.of(properties.getIndex().getName())).refresh();
        Map<String, Object> query = Map.of("size", 1, "query", Map.of("script_score", Map.of(
                "query", Map.of("ids", Map.of("values", List.of(chunkId))),
                "script", Map.of("source", "cosineSimilarity(params.q, 'embedding') + 1.0", "params", Map.of("q", List.of(0, 1, 0))))));
        var result = response("POST", "/" + properties.getIndex().getAlias() + "/_search", objectMapper.writeValueAsString(query));
        assertThat(result.statusCode()).isEqualTo(200);
        var hits = objectMapper.readTree(result.body()).path("hits").path("hits");
        assertThat(hits.size()).isEqualTo(1);
        return hits.get(0).path("_score").asDouble();
    }

    private HttpResponse<String> response(String method, String path, String body) throws Exception {
        var request = HttpRequest.newBuilder(endpoint.resolve(path)).timeout(Duration.ofSeconds(10));
        if (body == null) request.method(method, HttpRequest.BodyPublishers.noBody());
        else request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static class FixtureEmbedding implements EmbeddingProvider {
        private final float[] vector;
        FixtureEmbedding(float[] vector) { this.vector = vector; }
        public String providerName() { return "fixture"; }
        public String modelName() { return "fixture-vector-3"; }
        public int dimensions() { return vector.length; }
        public float[] embed(String content) { return vector.clone(); }
    }

    private static class RedisFixture implements AutoCloseable {
        final LettuceConnectionFactory factory;
        final RedisTemplate<String, Object> template = new RedisTemplate<>();
        RedisFixture(int port) {
            factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", port),
                    LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(500)).build());
            factory.afterPropertiesSet();
            factory.start();
            template.setConnectionFactory(factory);
            template.setKeySerializer(new StringRedisSerializer());
            template.setValueSerializer(new StringRedisSerializer());
            template.afterPropertiesSet();
        }
        public void close() { factory.destroy(); }
    }
}
