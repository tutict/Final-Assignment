package com.tutict.finalassignmentbackend.integration.pqc;

import com.tutict.finalassignmentbackend.config.security.pqc.MlDsaKeyRing;
import com.tutict.finalassignmentbackend.config.security.pqc.PqcProviderInitializer;
import com.tutict.finalassignmentbackend.integration.BaseIntegrationTest;
import com.tutict.finalassignmentbackend.service.auth.PqcTokenCrypto;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Map;

import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.*;

/** Boots the actual app with strict configured keys; uses an isolated test database. */
class PqcPersistentAuthIntegrationTest extends BaseIntegrationTest {
    @Autowired MlDsaKeyRing signingKeys;
    @Autowired PqcTokenCrypto crypto;
    @Autowired JdbcTemplate database;

    @DynamicPropertySource
    static void configuredKeys(DynamicPropertyRegistry properties) {
        try {
            PqcProviderInitializer.ensureBouncyCastle();
            var signing = KeyPairGenerator.getInstance("ML-DSA-65", "BC").generateKeyPair();
            var encryption = KeyPairGenerator.getInstance("ML-KEM-768", "BC").generateKeyPair();
            properties.add("jwt.algorithm", () -> "ML-DSA-65");
            properties.add("jwt.pqc.require-persistent-keys", () -> true);
            properties.add("jwt.ml-dsa.rotation.enabled", () -> false);
            properties.add("jwt.ml-dsa.private-key", () -> pem("PRIVATE KEY", signing.getPrivate().getEncoded()));
            properties.add("jwt.ml-dsa.public-key", () -> pem("PUBLIC KEY", signing.getPublic().getEncoded()));
            properties.add("jwt.ml-kem.private-key", () -> pem("PRIVATE KEY", encryption.getPrivate().getEncoded()));
            properties.add("jwt.ml-kem.public-key", () -> pem("PUBLIC KEY", encryption.getPublic().getEncoded()));
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot provision isolated test keys", failure);
        }
    }

    @Test
    void configuredPqcLoginAuthenticatesAndStoresEncryptedRefreshToken() {
        assertEquals("current", signingKeys.activeKid());
        Map<String, Object> login = baseSpec().body(Map.of("username", "admin", "password", "Admin@123456"))
                .post("/api/auth/login").then().statusCode(200).extract().jsonPath().getMap("");
        String access = (String) login.get("accessToken");
        String refresh = (String) login.get("refreshToken");
        String header = new String(Base64.getUrlDecoder().decode(access.split("\\.")[0]), StandardCharsets.UTF_8);
        assertTrue(header.contains("ML-DSA-65"));
        authSpec(access).get("/api/auth/me").then().statusCode(200).body("success", equalTo(true));
        String stored = database.queryForObject("SELECT token FROM refresh_tokens ORDER BY id DESC LIMIT 1", String.class);
        assertNotEquals(refresh, stored);
        assertEquals(refresh, crypto.decrypt(stored));
    }

    @Test
    void strictKeysPreserveOneTimeRefreshAndSignatureRejection() {
        Map<String, Object> login = baseSpec().body(Map.of("username", "admin", "password", "Admin@123456"))
                .post("/api/auth/login").then().statusCode(200).extract().jsonPath().getMap("");
        String refresh = (String) login.get("refreshToken");
        baseSpec().body(Map.of("refreshToken", refresh)).post("/api/auth/refresh").then().statusCode(200);
        baseSpec().body(Map.of("refreshToken", refresh)).post("/api/auth/refresh").then().statusCode(401);
        authSpec("eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJhZG1pbiJ9.invalid")
                .get("/api/auth/me").then().statusCode(401);
    }

    private static String pem(String label, byte[] bytes) {
        return "-----BEGIN " + label + "-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(bytes)
                + "\n-----END " + label + "-----\n";
    }
}
