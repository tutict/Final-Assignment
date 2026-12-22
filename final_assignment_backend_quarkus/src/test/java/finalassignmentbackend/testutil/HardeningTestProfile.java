package finalassignmentbackend.testutil;

import io.quarkus.test.junit.QuarkusTestProfile;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class HardeningTestProfile implements QuarkusTestProfile {
    @Override public Map<String,String> getConfigOverrides() {
        Map<String,String> config = new HashMap<>();
        config.put("quarkus.datasource.db-kind", "mysql");
        config.put("quarkus.devservices.enabled", "false");
        config.put("quarkus.kafka.devservices.enabled", "false");
        config.put("quarkus.scheduler.enabled", "false");
        config.put("quarkus.http.test-port", "18091");
        config.put("quarkus.http.port", "18091");
        config.put("network.server.port", "18092");
        config.put("backend.url", "http://127.0.0.1");
        config.put("backend.port", "18091");
        String redisUrl = System.getenv().getOrDefault("QUARKUS_HARDENING_REDIS_URL", "redis://127.0.0.1:16379");
        config.put("quarkus.redis.hosts", redisUrl);
        config.put("quarkus.redis.blacklist.hosts", redisUrl);
        config.put("kafka.bootstrap.servers", "127.0.0.1:19092");
        config.put("quarkus.langchain4j.ollama.base-url", "http://127.0.0.1:19434");
        config.put("quarkus.langchain4j.ollama.devservices.enabled", "false");
        config.put("rag.enabled", "false");
        config.put("ai.agent.enabled", "false");
        config.put("ai.rag.enabled", "false");
        // SmallRye treats an explicitly empty String as absent. A blank value
        // exercises the existing ephemeral-key path without modifying crypto policy.
        config.put("jwt.ml-kem.private-key", " "); config.put("jwt.ml-kem.public-key", " ");
        config.put("jwt.ml-dsa.private-key", " "); config.put("jwt.ml-dsa.public-key", " ");
        String secret = "quarkus-hardening-test-jwt-secret-for-isolated-tests-with-64-characters";
        config.put("jwt.secret.key", secret);
        config.put("smallrye.jwt.sign.key", secret);
        config.put("smallrye.jwt.verify.secretkey", "{\"kty\":\"oct\",\"alg\":\"HS256\",\"k\":\"" + Base64.getUrlEncoder().withoutPadding().encodeToString(secret.getBytes(StandardCharsets.UTF_8)) + "\"}");
        config.put("mp.jwt.verify.publickey.algorithm", "HS256");
        config.put("mp.jwt.verify.issuer", "https://quarkus.io/issuer");
        config.put("smallrye.jwt.path.groups", "roles"); config.put("smallrye.jwt.groups-separator", ",");
        for (String channel : List.of("appeal", "backup_restore", "deduction", "driver", "fine", "login", "offense", "operation", "permission", "role", "system", "system_settings", "user", "vehicle")) {
            for (String operation : List.of("create", "update")) config.put("mp.messaging.incoming." + channel + "_" + operation + ".enabled", "false");
        }
        for (String channel : List.of("offense-create-out", "offense-update-out", "payment-create-out")) {
            config.put("mp.messaging.outgoing." + channel + ".lazy-client", "true");
            config.put("mp.messaging.outgoing." + channel + ".bootstrap.servers", "127.0.0.1:19092");
        }
        return config;
    }
}
