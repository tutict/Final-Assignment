package com.tutict.finalassignmentcloud.auth.config.login.jwt;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tutict.finalassignmentcloud.config.security.pqc.MlDsaKeyRing;
import com.tutict.finalassignmentcloud.config.security.pqc.PqcProviderInitializer;
import com.tutict.finalassignmentcloud.enums.DataScope;
import com.tutict.finalassignmentcloud.enums.RoleType;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;

import javax.crypto.SecretKey;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import org.bouncycastle.jce.provider.BouncyCastleProvider;

@Service
public class TokenProvider {

    private static final Logger LOG = Logger.getLogger(TokenProvider.class.getName());
    private static final String BC = BouncyCastleProvider.PROVIDER_NAME;
    private static final String ML_DSA_ALGORITHM = "ML-DSA-65";
    private static final String ML_DSA_JWT_ALG = "ML-DSA-65";

    @Value("${jwt.secret.key:${JWT_SECRET_KEY:}}")
    private String base64Secret;

    @Value("${jwt.algorithm:HS256}")
    private String configuredAlgorithm;

    @Value("${jwt.access-token-expiration:3600}")
    private long accessTokenExpirationSeconds;

    @Value("${jwt.clock-skew-seconds:0}")
    private long clockSkewSeconds;

    private final MlDsaKeyRing mlDsaKeyRing;
    private final Clock clock;
    private SecretKey secretKey;
    private JwtAlgorithm algorithm;
    private final ObjectMapper objectMapper = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    @Autowired
    public TokenProvider(MlDsaKeyRing mlDsaKeyRing) {
        this(mlDsaKeyRing, Clock.systemUTC());
    }

    public TokenProvider(MlDsaKeyRing mlDsaKeyRing, Clock clock) {
        this.mlDsaKeyRing = mlDsaKeyRing;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    private static final Map<String, RoleMetadata> ROLE_SCHEMA;

    static {
        Map<String, RoleMetadata> schema = new LinkedHashMap<>();
        schema.put("SUPER_ADMIN", new RoleMetadata(RoleType.SYSTEM, DataScope.ALL));
        schema.put("ADMIN", new RoleMetadata(RoleType.SYSTEM, DataScope.ALL));
        schema.put("TRAFFIC_POLICE", new RoleMetadata(RoleType.BUSINESS, DataScope.DEPARTMENT));
        schema.put("FINANCE", new RoleMetadata(RoleType.BUSINESS, DataScope.DEPARTMENT));
        schema.put("APPEAL_REVIEWER", new RoleMetadata(RoleType.BUSINESS, DataScope.DEPARTMENT));
        schema.put("USER", new RoleMetadata(RoleType.CUSTOM, DataScope.SELF));
        ROLE_SCHEMA = Collections.unmodifiableMap(schema);
    }

    @PostConstruct
    public void init() {
        PqcProviderInitializer.ensureBouncyCastle();
        if (accessTokenExpirationSeconds <= 0) {
            throw new IllegalStateException("jwt.access-token-expiration must be greater than 0 seconds");
        }
        if (clockSkewSeconds < 0 || clockSkewSeconds > Long.MAX_VALUE / 1000L) {
            throw new IllegalStateException("jwt.clock-skew-seconds must be non-negative and fit in milliseconds");
        }
        this.algorithm = JwtAlgorithm.from(configuredAlgorithm);
        if (algorithm == JwtAlgorithm.ML_DSA_65) {
            if (mlDsaKeyRing.activePrivateKey() == null) {
                throw new IllegalStateException("ML-DSA key ring has no active signing key; "
                        + "configure jwt.ml-dsa.keys or jwt.ml-dsa.private-key/public-key");
            }
        } else {
            initHmacSecret();
        }
        LOG.info("TokenProvider initialized with " + algorithm + " and access token ttl="
                + accessTokenExpirationSeconds + "s");
    }

    public String createToken(String username, String roles) {
        if (validateRoleCodes(roles)) {
            String normalizedRoles = String.join(",", normalizeRoleCodes(roles));
            return buildAccessToken(username, normalizedRoles, null, null);
        }
        throw new IllegalArgumentException("Invalid role codes provided for token creation");
    }

    public String createEnhancedToken(String username, String roleCodes, String roleTypes, String dataScope) {
        if (!validateRoleClaims(roleCodes, roleTypes, dataScope)) {
            throw new IllegalArgumentException("Role claims do not match the database schema");
        }
        String normalizedRoles = String.join(",", normalizeRoleCodes(roleCodes));
        return buildAccessToken(username, normalizedRoles, roleTypes, dataScope);
    }

    public boolean validateToken(String token) {
        try {
            claims(token);
            LOG.log(Level.FINE, "Token validated successfully");
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            LOG.log(Level.WARNING, "Invalid token: " + e.getMessage(), e);
            return false;
        }
    }

    public List<String> extractRoles(String token) {
        try {
            String roles = claimStr(claims(token), "roles");
            if (roles != null && !roles.isEmpty()) {
                return normalizeRoleCodes(roles).stream()
                        .filter(this::isRoleDefined)
                        .map(role -> "ROLE_" + role)
                        .collect(Collectors.toList());
            }
            return List.of();
        } catch (JwtException | IllegalArgumentException e) {
            LOG.log(Level.WARNING, "Failed to extract roles from token: " + e.getMessage(), e);
            return List.of();
        }
    }

    public String getUsernameFromToken(String token) {
        return claimStr(claims(token), "sub");
    }

    public List<RoleType> extractRoleTypes(String token) {
        try {
            String roleTypes = claimStr(claims(token), "roleTypes");
            if (roleTypes != null && !roleTypes.isEmpty()) {
                return Arrays.stream(roleTypes.split(","))
                        .map(String::trim)
                        .map(RoleType::fromCode)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toList());
            }
            return List.of();
        } catch (JwtException | IllegalArgumentException e) {
            LOG.log(Level.WARNING, "Failed to extract role types from token: " + e.getMessage(), e);
            return List.of();
        }
    }

    public DataScope extractDataScope(String token) {
        try {
            String dataScope = claimStr(claims(token), "dataScope");
            return DataScope.fromCode(dataScope);
        } catch (JwtException | IllegalArgumentException e) {
            LOG.log(Level.WARNING, "Failed to extract data scope from token: " + e.getMessage(), e);
            return null;
        }
    }

    public boolean hasRoleType(String token, RoleType roleType) {
        return extractRoleTypes(token).contains(roleType);
    }

    public boolean hasSystemRole(String token) {
        return hasRoleType(token, RoleType.SYSTEM);
    }

    public boolean hasBusinessRole(String token) {
        return hasRoleType(token, RoleType.BUSINESS);
    }

    public boolean hasDataScopePermission(String token, DataScope requiredDataScope) {
        DataScope userDataScope = extractDataScope(token);
        if (userDataScope == null) {
            return false;
        }
        return userDataScope.includes(requiredDataScope);
    }

    public boolean validateRoleCodes(String roleCodes) {
        List<String> normalized = normalizeRoleCodes(roleCodes);
        if (normalized.isEmpty()) {
            return false;
        }
        boolean valid = normalized.stream().allMatch(this::isRoleDefined);
        if (!valid) {
            LOG.log(Level.WARNING, "Detected undefined role codes: {0}", normalized);
        }
        return valid;
    }

    public long getAccessTokenExpirationSeconds() {
        return accessTokenExpirationSeconds;
    }

    public long getExpirationMs(String token) {
        Map<String, Object> claims = claims(token);
        Object expObj = claims.get("exp");
        if (expObj instanceof Number n) {
            BigDecimal expMillis = new BigDecimal(n.toString()).scaleByPowerOfTen(3);
            long expirationMillis = expMillis.longValue();
            if (expMillis.compareTo(BigDecimal.valueOf(expirationMillis)) > 0) {
                expirationMillis = Math.addExact(expirationMillis, 1L);
            }
            long acceptedUntilMillis = Math.addExact(expirationMillis, clockSkewSeconds * 1000L);
            // Round the acceptance cutoff up without expanding untrusted decimal exponents.
            return Math.max(Math.subtractExact(acceptedUntilMillis, clock.millis()), 1L);
        }
        return 0L;
    }

    public boolean validateRoleClaims(String roleCodes, String roleTypes, String dataScope) {
        if (!validateRoleCodes(roleCodes)) {
            return false;
        }
        if (!validateRoleTypes(roleTypes) || !validateDataScope(dataScope)) {
            return false;
        }

        DataScope requestedScope = DataScope.fromCode(dataScope);
        if (requestedScope == null) {
            return false;
        }

        Set<RoleType> requestedTypes = Arrays.stream(roleTypes.split(","))
                .map(String::trim)
                .map(RoleType::fromCode)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        for (String roleCode : normalizeRoleCodes(roleCodes)) {
            RoleMetadata metadata = ROLE_SCHEMA.get(roleCode);
            if (metadata == null) {
                LOG.log(Level.WARNING, "Role {0} not defined in schema", roleCode);
                return false;
            }
            if (!requestedTypes.contains(metadata.getRoleType())) {
                LOG.log(Level.WARNING,
                        "Role type {0} missing from claim for role {1}",
                        new Object[]{metadata.getRoleType().getCode(), roleCode});
                return false;
            }
            if (!requestedScope.includes(metadata.getDataScope())) {
                LOG.log(Level.WARNING,
                        "Data scope {0} does not cover required scope {1} for role {2}",
                        new Object[]{requestedScope.getCode(), metadata.getDataScope().getCode(), roleCode});
                return false;
            }
        }

        return true;
    }

    public boolean validateRoleTypes(String roleTypes) {
        if (roleTypes == null || roleTypes.trim().isEmpty()) {
            return false;
        }
        return Arrays.stream(roleTypes.split(","))
                .map(String::trim)
                .allMatch(RoleType::isValid);
    }

    public boolean validateDataScope(String dataScope) {
        return DataScope.isValid(dataScope);
    }

    // ---- token build / parse ----

    private String buildAccessToken(String username, String roles, String roleTypes, String dataScope) {
        long now = clock.millis();
        if (algorithm == JwtAlgorithm.ML_DSA_65) {
            return buildMlDsaAccessToken(username, roles, roleTypes, dataScope, now);
        }
        Date expirationDate = new Date(now + accessTokenExpirationSeconds * 1000L);
        JwtBuilder builder = Jwts.builder()
                .subject(username)
                .id(UUID.randomUUID().toString())
                .claim("roles", roles)
                .issuedAt(new Date(now))
                .expiration(expirationDate);
        if (roleTypes != null) {
            builder.claim("roleTypes", roleTypes);
        }
        if (dataScope != null) {
            builder.claim("dataScope", dataScope);
        }
        return builder.signWith(secretKey).compact();
    }

    private String buildMlDsaAccessToken(String username, String roles, String roleTypes, String dataScope, long nowMs) {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", ML_DSA_JWT_ALG);
        header.put("typ", "JWT");
        MlDsaKeyRing.MlDsaKeyEntry signingKey = mlDsaKeyRing.activeEntry();
        if (signingKey == null) {
            throw new IllegalStateException("No active ML-DSA signing key available");
        }
        header.put("kid", signingKey.kid());

        long iat = nowMs / 1000L;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sub", username);
        payload.put("jti", UUID.randomUUID().toString());
        payload.put("roles", roles);
        payload.put("iat", iat);
        payload.put("exp", iat + accessTokenExpirationSeconds);
        if (roleTypes != null) {
            payload.put("roleTypes", roleTypes);
        }
        if (dataScope != null) {
            payload.put("dataScope", dataScope);
        }

        try {
            String headerB64 = base64UrlEncode(objectMapper.writeValueAsBytes(header));
            String payloadB64 = base64UrlEncode(objectMapper.writeValueAsBytes(payload));
            String signingInput = headerB64 + "." + payloadB64;
            byte[] signature = mlDsaSign(signingInput.getBytes(StandardCharsets.US_ASCII), signingKey.privateKey());
            return signingInput + "." + base64UrlEncode(signature);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to build ML-DSA token", ex);
        }
    }

    private byte[] mlDsaSign(byte[] signingInput, java.security.PrivateKey key) throws Exception {
        Signature signer = Signature.getInstance(ML_DSA_ALGORITHM, BC);
        signer.initSign(key);
        signer.update(signingInput);
        return signer.sign();
    }

    private Map<String, Object> claims(String token) {
        if (algorithm == JwtAlgorithm.ML_DSA_65) {
            return parseMlDsaClaims(token);
        }
        return parseClaims(token);
    }

    private Map<String, Object> parseMlDsaClaims(String token) {
        int firstDot = token.indexOf('.');
        int secondDot = token.indexOf('.', firstDot + 1);
        if (firstDot < 0 || secondDot < 0) {
            throw new IllegalArgumentException("Invalid ML-DSA token structure");
        }

        String kid = null;
        // Parse and verify header algorithm
        try {
            byte[] headerBytes = base64UrlDecode(token.substring(0, firstDot));
            Map<String, Object> header = objectMapper.readValue(headerBytes, new TypeReference<Map<String, Object>>() {});
            Object alg = header.get("alg");
            if (alg == null || !ML_DSA_JWT_ALG.equals(alg.toString())) {
                throw new IllegalArgumentException("Invalid ML-DSA token algorithm: expected " + ML_DSA_JWT_ALG + " but got " + alg);
            }
            Object kidObj = header.get("kid");
            if (kidObj != null) {
                kid = String.valueOf(kidObj);
            }
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Failed to parse ML-DSA token header", ex);
        }

        String signingInput = token.substring(0, secondDot);
        byte[] signature = base64UrlDecode(token.substring(secondDot + 1));
        try {
            final String effectiveKid = kid;
            PublicKey verifyKey = mlDsaKeyRing.publicKeyFor(effectiveKid)
                    .orElseThrow(() -> new IllegalArgumentException(
                            "No verification key for ML-DSA kid=" + effectiveKid));
            Signature verifier = Signature.getInstance(ML_DSA_ALGORITHM, BC);
            verifier.initVerify(verifyKey);
            verifier.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            if (!verifier.verify(signature)) {
                throw new IllegalArgumentException("Invalid ML-DSA signature");
            }
            byte[] payload = base64UrlDecode(token.substring(firstDot + 1, secondDot));
            Map<String, Object> parsedPayload = objectMapper.readValue(payload, new TypeReference<Map<String, Object>>() {
            });

            Instant now = clock.instant();
            BigDecimal nowSeconds = BigDecimal.valueOf(now.getEpochSecond())
                    .add(BigDecimal.valueOf(now.getNano(), 9));
            BigDecimal skewSeconds = BigDecimal.valueOf(clockSkewSeconds);
            BigDecimal expSeconds = numericDateClaim(parsedPayload, "exp", true);
            // Blacklist TTLs use long milliseconds; unsupported expiration dates must fail before authentication.
            BigDecimal latestExpirationSeconds = BigDecimal.valueOf(Long.MAX_VALUE, 3).subtract(skewSeconds);
            if (expSeconds.compareTo(latestExpirationSeconds) > 0) {
                throw new IllegalArgumentException("ML-DSA token expiration exceeds the supported millisecond range");
            }
            // RFC 7519: now < exp + skew, and nbf <= now + skew.
            if (nowSeconds.subtract(skewSeconds).compareTo(expSeconds) >= 0) {
                throw new IllegalArgumentException("ML-DSA token has expired");
            }
            BigDecimal nbfSeconds = numericDateClaim(parsedPayload, "nbf", false);
            if (nbfSeconds != null && nowSeconds.add(skewSeconds).compareTo(nbfSeconds) < 0) {
                throw new IllegalArgumentException("ML-DSA token is not yet valid");
            }

            // Validate subject
            Object subObj = parsedPayload.get("sub");
            if (subObj == null || subObj.toString().isBlank()) {
                throw new IllegalArgumentException("ML-DSA token missing or empty sub claim");
            }

            // Validate iat (must not be significantly in the future)
            BigDecimal iatSeconds = numericDateClaim(parsedPayload, "iat", false);
            if (iatSeconds != null && iatSeconds.compareTo(nowSeconds.add(BigDecimal.valueOf(300))) > 0) {
                throw new IllegalArgumentException("ML-DSA token has iat in the future");
            }

            return parsedPayload;
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("Failed to parse ML-DSA token: " + ex.getMessage(), ex);
        }
    }

    private Claims parseClaims(String token) {
        return Jwts.parser()
                .verifyWith(secretKey)
                .clock(() -> Date.from(clock.instant()))
                .clockSkewSeconds(clockSkewSeconds)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    // ---- key init ----

    private void initHmacSecret() {
        validateSecret(base64Secret);
        byte[] keyBytes = Base64.getDecoder().decode(base64Secret);
        this.secretKey = Keys.hmacShaKeyFor(keyBytes);
    }

    // ---- helpers ----

    private static BigDecimal numericDateClaim(Map<String, Object> claims, String name, boolean required) {
        if (!claims.containsKey(name)) {
            if (required) {
                throw new IllegalArgumentException("ML-DSA token missing " + name + " claim");
            }
            return null;
        }
        Object value = claims.get(name);
        if (!(value instanceof Number number)) {
            throw new IllegalArgumentException("ML-DSA token " + name + " claim is not a number");
        }
        return new BigDecimal(number.toString());
    }

    private static String base64UrlEncode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] base64UrlDecode(String s) {
        return Base64.getUrlDecoder().decode(s);
    }

    private static String claimStr(Map<String, Object> claims, String key) {
        Object value = claims.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private List<String> normalizeRoleCodes(String roleCodes) {
        if (roleCodes == null) {
            return List.of();
        }
        return Arrays.stream(roleCodes.split(","))
                .map(code -> code.trim().toUpperCase(Locale.ROOT))
                .filter(code -> !code.isEmpty())
                .collect(Collectors.toList());
    }

    private boolean isRoleDefined(String roleCode) {
        return ROLE_SCHEMA.containsKey(roleCode);
    }

    private void validateSecret(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("jwt.secret.key must be provided through JWT_SECRET_KEY or configuration");
        }
        String normalized = secret.trim().toLowerCase(Locale.ROOT);
        if (Set.of("secret", "changeme", "change-me", "default", "root", "password").contains(normalized)) {
            throw new IllegalStateException("jwt.secret.key must not use a default or weak value");
        }
    }

    private enum JwtAlgorithm {
        HS256,
        ML_DSA_65;

        static JwtAlgorithm from(String value) {
            if (value == null || value.isBlank()) {
                return HS256;
            }
            String normalized = value.trim().toUpperCase(Locale.ROOT).replace('-', '_');
            return JwtAlgorithm.valueOf(normalized);
        }
    }

    @Getter
    private static final class RoleMetadata {
        private final RoleType roleType;
        private final DataScope dataScope;

        private RoleMetadata(RoleType roleType, DataScope dataScope) {
            this.roleType = roleType;
            this.dataScope = dataScope;
        }

    }
}
