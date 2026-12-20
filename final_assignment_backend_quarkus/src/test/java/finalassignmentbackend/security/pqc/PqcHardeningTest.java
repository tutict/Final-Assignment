package finalassignmentbackend.security.pqc;

import finalassignmentbackend.service.auth.PqcTokenCrypto;
import finalassignmentbackend.config.security.pqc.MlDsaKeyRing;
import finalassignmentbackend.config.security.pqc.MlDsaKeyRingProperties;
import finalassignmentbackend.config.security.pqc.MlDsaKeyProperties;
import finalassignmentbackend.config.security.pqc.PqcProviderInitializer;
import finalassignmentbackend.config.login.jwt.TokenProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.Cipher;
import javax.crypto.KEM;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import static org.junit.jupiter.api.Assertions.*;

/** Real-provider tests for configuration failure, legacy storage and hostile inputs. */
class PqcHardeningTest {
    @BeforeAll
    static void provider() {
        PqcProviderInitializer.ensureBouncyCastle();
    }

    @Test
    void providerFromAnotherClassLoaderPreservesParameterValidation() throws Exception {
        java.security.Provider original = java.security.Security.getProvider("BC");
        int position = java.util.Arrays.asList(java.security.Security.getProviders()).indexOf(original) + 1;
        var providerJar = original.getClass().getProtectionDomain().getCodeSource().getLocation();
        try (var isolated = new java.net.URLClassLoader(new java.net.URL[]{providerJar},
                ClassLoader.getPlatformClassLoader())) {
            var foreign = (java.security.Provider) isolated.loadClass(original.getClass().getName())
                    .getConstructor().newInstance();
            java.security.Security.removeProvider("BC");
            java.security.Security.insertProviderAt(foreign, position);
            try {
                MlDsaKeyRing ring = MlDsaKeyRing.from(new MlDsaKeyRingProperties(), "", "");
                TokenProvider tokens = new TokenProvider();
                field(tokens, "mlDsaKeyRing", ring);
                field(tokens, "configuredAlgorithm", "ML-DSA-65");
                field(tokens, "accessTokenExpirationSeconds", 3600L);
                tokens.init();
                assertTrue(tokens.validateToken(tokens.createToken("alice", "USER")));
                PqcTokenCrypto crypto = crypto(pair("ML-KEM-768"), true);
                assertEquals("cross-loader", crypto.decrypt(crypto.encrypt("cross-loader")));
                assertThrows(IllegalStateException.class, () -> crypto(pair("ML-KEM-512"), true));
                KeyPair wrong = pair("ML-DSA-44");
                assertThrows(IllegalArgumentException.class, () -> MlDsaKeyRing.from(new MlDsaKeyRingProperties(),
                        pem("PRIVATE KEY", wrong.getPrivate().getEncoded()), pem("PUBLIC KEY", wrong.getPublic().getEncoded())));
            } finally {
                java.security.Security.removeProvider("BC");
                java.security.Security.insertProviderAt(original, position);
            }
        }
    }

    @Test
    void partialKemConfigurationNeverFallsBackToEphemeral() {
        assertThrows(IllegalStateException.class, () -> crypto("invalid", "", false));
        assertThrows(IllegalStateException.class, () -> crypto("", "invalid", false));
    }

    @Test
    void persistentKemPolicyRejectsMissingKeys() {
        assertThrows(IllegalStateException.class, () -> crypto("", "", true));
    }

    @Test
    void mismatchedKemPairIsRejectedAtStartup() throws Exception {
        KeyPair first = pair("ML-KEM-768");
        KeyPair second = pair("ML-KEM-768");
        assertThrows(IllegalStateException.class, () ->
                crypto(pem("PRIVATE KEY", first.getPrivate().getEncoded()),
                        pem("PUBLIC KEY", second.getPublic().getEncoded()), true));
    }

    @Test
    void wrongKemParameterSetIsRejectedAtStartup() throws Exception {
        KeyPair wrong = pair("ML-KEM-512");
        assertThrows(IllegalStateException.class, () -> crypto(wrong, true));
    }

    @Test
    void persistentKeysDecryptLegacyEnvelopesAfterRestart() throws Exception {
        KeyPair keys = pair("ML-KEM-768");
        String raw = "refresh-token-交通-123";
        PqcTokenCrypto first = crypto(keys, true);
        String stored = first.encrypt(raw);
        PqcTokenCrypto restarted = crypto(keys, true);
        assertEquals(raw, restarted.decrypt(stored));
        assertEquals(raw, restarted.decrypt(legacyEnvelope(keys, raw)));
    }

    @Test
    void corruptPrefixesAreRejectedBeforeAllocatingArrays() throws Exception {
        PqcTokenCrypto service = crypto(pair("ML-KEM-768"), true);
        for (int prefix : new int[]{Integer.MAX_VALUE, -1, 0, 1087, 1089}) {
            byte[] envelope = new byte[4 + 1088 + 12 + 16];
            ByteBuffer.wrap(envelope).putInt(prefix);
            assertThrows(IllegalStateException.class,
                    () -> service.decrypt(Base64.getEncoder().encodeToString(envelope)));
        }
        for (String truncated : List.of("", "AAAA", "not-base64", "A".repeat(24000))) {
            assertThrows(IllegalStateException.class, () -> service.decrypt(truncated));
        }
    }

    @Test
    void kemAndGcmTamperingBothFailAuthentication() throws Exception {
        PqcTokenCrypto service = crypto(pair("ML-KEM-768"), true);
        byte[] original = Base64.getDecoder().decode(service.encrypt("refresh-token"));
        for (int offset : new int[]{4, 4 + 1088, original.length - 1}) {
            byte[] changed = original.clone();
            changed[offset] ^= 1;
            assertThrows(IllegalStateException.class,
                    () -> service.decrypt(Base64.getEncoder().encodeToString(changed)));
        }
    }

    @Test
    void plaintextLimitCountsUtf8BytesAndPreservesEmptyValues() throws Exception {
        PqcTokenCrypto service = crypto(pair("ML-KEM-768"), true);
        assertEquals("", service.decrypt(service.encrypt("")));
        String allowed = "界".repeat(5461);
        assertEquals(allowed, service.decrypt(service.encrypt(allowed)));
        assertThrows(IllegalStateException.class, () -> service.encrypt("界".repeat(5462)));
    }

    @Test
    void invalidOrPartialDsaConfigurationNeverFallsBack() {
        assertThrows(IllegalArgumentException.class,
                () -> MlDsaKeyRing.from(new MlDsaKeyRingProperties(), "invalid", "invalid"));
        assertThrows(IllegalArgumentException.class,
                () -> MlDsaKeyRing.from(new MlDsaKeyRingProperties(), "invalid", ""));
        MlDsaKeyRingProperties props = new MlDsaKeyRingProperties();
        props.setKeys(List.of(key("broken", "invalid", "invalid")));
        assertThrows(IllegalArgumentException.class, () -> MlDsaKeyRing.from(props, "", ""));
    }

    @Test
    void mismatchedDsaPairAndWrongParameterSetAreRejected() throws Exception {
        KeyPair first = pair("ML-DSA-65");
        KeyPair second = pair("ML-DSA-65");
        assertThrows(IllegalArgumentException.class, () -> MlDsaKeyRing.from(new MlDsaKeyRingProperties(),
                pem("PRIVATE KEY", first.getPrivate().getEncoded()), pem("PUBLIC KEY", second.getPublic().getEncoded())));
        KeyPair wrong = pair("ML-DSA-44");
        assertThrows(IllegalArgumentException.class, () -> MlDsaKeyRing.from(new MlDsaKeyRingProperties(),
                pem("PRIVATE KEY", wrong.getPrivate().getEncoded()), pem("PUBLIC KEY", wrong.getPublic().getEncoded())));
    }

    @Test
    void duplicateAndUnknownKidsAreRejected() throws Exception {
        KeyPair keys = pair("ML-DSA-65");
        MlDsaKeyProperties entry = key("stable", pem("PRIVATE KEY", keys.getPrivate().getEncoded()),
                pem("PUBLIC KEY", keys.getPublic().getEncoded()));
        MlDsaKeyRingProperties props = new MlDsaKeyRingProperties();
        props.setKeys(List.of(entry, entry));
        assertThrows(IllegalArgumentException.class, () -> MlDsaKeyRing.from(props, "", ""));
        props.setKeys(List.of(entry));
        props.setActiveKid("unknown");
        assertThrows(IllegalArgumentException.class, () -> MlDsaKeyRing.from(props, "", ""));
    }

    @Test
    void publicOnlyVerifierHasNoSigningAuthority() throws Exception {
        KeyPair keys = pair("ML-DSA-65");
        MlDsaKeyRingProperties props = new MlDsaKeyRingProperties();
        props.setKeys(List.of(key("verify-only", "", pem("PUBLIC KEY", keys.getPublic().getEncoded()))));
        MlDsaKeyRing verifier = MlDsaKeyRing.from(props, "", "", true);
        assertNull(verifier.activePrivateKey());
        assertTrue(verifier.publicKeyFor("unknown").isEmpty());
        assertNotNull(verifier.publicKeyFor("verify-only").orElseThrow());
    }

    @Test
    void persistentDsaPolicyRejectsEphemeralAndInMemoryRotation() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> MlDsaKeyRing.from(new MlDsaKeyRingProperties(), "", "", true));
        KeyPair keys = pair("ML-DSA-65");
        MlDsaKeyRing ring = MlDsaKeyRing.from(new MlDsaKeyRingProperties(),
                pem("PRIVATE KEY", keys.getPrivate().getEncoded()), pem("PUBLIC KEY", keys.getPublic().getEncoded()), true);
        assertThrows(IllegalStateException.class, () -> ring.activate("new", keys.getPrivate(), keys.getPublic()));
        MlDsaKeyRingProperties props = new MlDsaKeyRingProperties();
        props.setRotationEnabled(true);
        assertThrows(IllegalArgumentException.class, () -> MlDsaKeyRing.from(props,
                pem("PRIVATE KEY", keys.getPrivate().getEncoded()), pem("PUBLIC KEY", keys.getPublic().getEncoded()), true));
    }

    @Test
    void reusedKidDoesNotReplaceVerificationHistory() throws Exception {
        MlDsaKeyRing ring = MlDsaKeyRing.from(new MlDsaKeyRingProperties(), "", "");
        KeyPair another = pair("ML-DSA-65");
        String previousKid = ring.activeKid();
        var previousPublic = ring.activePublicKey();
        assertThrows(IllegalArgumentException.class,
                () -> ring.activate(previousKid, another.getPrivate(), another.getPublic()));
        assertEquals(previousPublic, ring.publicKeyFor(previousKid).orElseThrow());
    }

    @Test
    void signingUsesOneKeySnapshotDuringConcurrentRotation() throws Exception {
        MlDsaKeyRing ring = MlDsaKeyRing.from(new MlDsaKeyRingProperties(), "", "");
        TokenProvider tokens = new TokenProvider();
        field(tokens, "mlDsaKeyRing", ring);
        field(tokens, "configuredAlgorithm", "ML-DSA-65");
        field(tokens, "accessTokenExpirationSeconds", 3600L);
        tokens.init();
        try (var workers = Executors.newFixedThreadPool(2)) {
            var issued = workers.submit(() -> {
                List<String> results = new ArrayList<>();
                for (int i = 0; i < 128; i++) {
                    results.add(tokens.createToken("alice", "USER"));
                }
                return results;
            });
            var rotated = workers.submit(() -> {
                for (int i = 0; i < 24; i++) {
                    KeyPair next = pair("ML-DSA-65");
                    ring.activate("rotation-" + i, next.getPrivate(), next.getPublic());
                }
                return null;
            });
            rotated.get(15, TimeUnit.SECONDS);
            for (String token : issued.get(15, TimeUnit.SECONDS)) {
                assertTrue(tokens.validateToken(token), "kid must match the key that signed each token");
            }
        }
    }

    private static KeyPair pair(String algorithm) throws Exception {
        return KeyPairGenerator.getInstance(algorithm, "BC").generateKeyPair();
    }

    private static PqcTokenCrypto crypto(KeyPair keys, boolean persistent) throws Exception {
        return crypto(pem("PRIVATE KEY", keys.getPrivate().getEncoded()),
                pem("PUBLIC KEY", keys.getPublic().getEncoded()), persistent);
    }

    private static PqcTokenCrypto crypto(String privatePem, String publicPem, boolean persistent) throws Exception {
        PqcTokenCrypto crypto = new PqcTokenCrypto();
        field(crypto, "privateKeyPem", privatePem);
        field(crypto, "publicKeyPem", publicPem);
        field(crypto, "requirePersistentKeys", persistent);
        crypto.init();
        return crypto;
    }

    private static MlDsaKeyProperties key(String kid, String privatePem, String publicPem) {
        MlDsaKeyProperties key = new MlDsaKeyProperties();
        key.setKid(kid);
        key.setPrivateKey(privatePem);
        key.setPublicKey(publicPem);
        return key;
    }

    private static String pem(String label, byte[] bytes) {
        return "-----BEGIN " + label + "-----\n"
                + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(bytes)
                + "\n-----END " + label + "-----\n";
    }

    private static void field(Object target, String name, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static String legacyEnvelope(KeyPair keys, String plaintext) throws Exception {
        KEM.Encapsulated enc = KEM.getInstance("ML-KEM", "BC").newEncapsulator(keys.getPublic()).encapsulate();
        byte[] nonce = new byte[12];
        new java.security.SecureRandom().nextBytes(nonce);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(enc.key().getEncoded(), "AES"),
                new GCMParameterSpec(128, nonce));
        byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(ByteBuffer.allocate(4 + enc.encapsulation().length + 12 + ciphertext.length)
                .putInt(enc.encapsulation().length).put(enc.encapsulation()).put(nonce).put(ciphertext).array());
    }
}
