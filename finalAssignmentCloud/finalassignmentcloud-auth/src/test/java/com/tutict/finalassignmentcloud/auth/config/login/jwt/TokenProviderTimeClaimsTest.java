package com.tutict.finalassignmentcloud.auth.config.login.jwt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tutict.finalassignmentcloud.auth.client.UserClient;
import com.tutict.finalassignmentcloud.auth.service.AuthWsService;
import com.tutict.finalassignmentcloud.auth.service.RefreshTokenService;
import com.tutict.finalassignmentcloud.auth.service.TokenBlacklistService;
import com.tutict.finalassignmentcloud.dto.internal.InternalUserView;
import com.tutict.finalassignmentcloud.config.security.pqc.MlDsaKeyRing;
import com.tutict.finalassignmentcloud.config.security.pqc.MlDsaKeyRingProperties;
import com.tutict.finalassignmentcloud.config.security.pqc.PqcProviderInitializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TokenProviderTimeClaimsTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-12-03T08:00:00Z");
    private static final long NOW_SECONDS = NOW.getEpochSecond();
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static MlDsaKeyRing keyRing;
    private TokenProvider provider;

    @BeforeAll
    static void createKeyRing() {
        PqcProviderInitializer.ensureBouncyCastle();
        keyRing = MlDsaKeyRing.from(new MlDsaKeyRingProperties(), null, null);
    }

    @BeforeEach
    void initializeProvider() {
        provider = new TokenProvider(keyRing, FIXED_CLOCK);
        ReflectionTestUtils.setField(provider, "configuredAlgorithm", "ML-DSA-65");
        ReflectionTestUtils.setField(provider, "accessTokenExpirationSeconds", 3600L);
        provider.init();
    }

    @Test
    void rejectsCorrectlySignedTokenBeforeNotBefore() throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("nbf", NOW_SECONDS + 1800);
        assertFalse(provider.validateToken(sign(claims)));
    }

    @Test
    void acceptsCorrectlySignedCurrentlyValidToken() throws Exception {
        assertTrue(provider.validateToken(sign(validClaims())));
    }

    @Test
    void rejectsCorrectlySignedExpiredToken() throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("exp", NOW_SECONDS - 1);
        assertFalse(provider.validateToken(sign(claims)));
    }

    @ParameterizedTest
    @CsvSource({"-1,false", "0,false", "1,true"})
    void expirationBoundaryIsExclusive(long offset, boolean expected) throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("exp", NOW_SECONDS + offset);
        assertEquals(expected, provider.validateToken(sign(claims)));
    }

    @ParameterizedTest
    @CsvSource({"-1,true", "0,true", "1,false"})
    void notBeforeBoundaryIsInclusive(long offset, boolean expected) throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("nbf", NOW_SECONDS + offset);
        assertEquals(expected, provider.validateToken(sign(claims)));
    }

    @ParameterizedTest
    @CsvSource({"-30,false", "-29,true", "0,true"})
    void expirationSkewBoundaryRemainsExclusive(long offset, boolean expected) throws Exception {
        ReflectionTestUtils.setField(provider, "clockSkewSeconds", 30L);
        provider.init();
        Map<String, Object> claims = validClaims();
        claims.put("exp", NOW_SECONDS + offset);
        assertEquals(expected, provider.validateToken(sign(claims)));
    }

    @ParameterizedTest
    @CsvSource({"29,true", "30,true", "31,false"})
    void notBeforeSkewBoundaryIsInclusive(long offset, boolean expected) throws Exception {
        ReflectionTestUtils.setField(provider, "clockSkewSeconds", 30L);
        provider.init();
        Map<String, Object> claims = validClaims();
        claims.put("nbf", NOW_SECONDS + offset);
        assertEquals(expected, provider.validateToken(sign(claims)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"exp", "nbf", "iat"})
    void rejectsPresentNonNumericTimeClaims(String name) throws Exception {
        for (Object malformed : new Object[]{null, "1764748800", true, Map.of("seconds", NOW_SECONDS)}) {
            Map<String, Object> claims = validClaims();
            claims.put(name, malformed);
            assertFalse(provider.validateToken(sign(claims)), name + "=" + malformed);
        }
    }

    @Test
    void expirationIsRequiredButNotBeforeAndIssuedAtAreOptional() throws Exception {
        Map<String, Object> claims = validClaims();
        claims.remove("exp");
        assertFalse(provider.validateToken(sign(claims)));
        claims = validClaims();
        claims.remove("iat");
        assertTrue(provider.validateToken(sign(claims)));
    }

    @Test
    void fractionalDatesAreComparedWithoutTruncation() throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("nbf", BigDecimal.valueOf(NOW_SECONDS).add(new BigDecimal("0.5")));
        assertFalse(provider.validateToken(sign(claims)));
        claims.put("nbf", BigDecimal.valueOf(NOW_SECONDS));
        claims.put("exp", BigDecimal.valueOf(NOW_SECONDS).add(new BigDecimal("0.5")));
        assertTrue(provider.validateToken(sign(claims)));
        provider = new TokenProvider(keyRing, Clock.fixed(NOW.plusMillis(500), ZoneOffset.UTC));
        ReflectionTestUtils.setField(provider, "configuredAlgorithm", "ML-DSA-65");
        ReflectionTestUtils.setField(provider, "accessTokenExpirationSeconds", 3600L);
        provider.init();
        assertFalse(provider.validateToken(sign(claims)));
    }

    @ParameterizedTest
    @MethodSource("largeFutureDates")
    void largeNumericDatesCannotWrapIntoPastDates(Number futureDate) throws Exception {
        for (String name : new String[]{"nbf", "iat"}) {
            Map<String, Object> claims = validClaims();
            claims.put(name, futureDate);
            assertFalse(provider.validateToken(sign(claims)), name);
        }
    }

    static Stream<Number> largeFutureDates() {
        return Stream.of(BigInteger.ONE.shiftLeft(64).add(BigInteger.valueOf(NOW_SECONDS - 1)),
                new BigDecimal("1e100"), new BigDecimal("1e2147483647"));
    }

    @ParameterizedTest
    @CsvSource({"300,true", "301,false"})
    void issuedAtRetainsExistingFutureAllowance(long offset, boolean expected) throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("iat", NOW_SECONDS + offset);
        assertEquals(expected, provider.validateToken(sign(claims)));
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, Long.MAX_VALUE})
    void rejectsInvalidSkewConfiguration(long skew) {
        ReflectionTestUtils.setField(provider, "clockSkewSeconds", skew);
        assertThrows(IllegalStateException.class, provider::init);
    }

    @Test
    void allClaimReadersRejectNotYetValidTokens() throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("nbf", NOW_SECONDS + 1);
        String token = sign(claims);
        assertThrows(IllegalArgumentException.class, () -> provider.getUsernameFromToken(token));
        assertThrows(IllegalArgumentException.class, () -> provider.getExpirationMs(token));
        assertEquals(java.util.List.of(), provider.extractRoles(token));
        assertEquals(java.util.List.of(), provider.extractRoleTypes(token));
        assertNull(provider.extractDataScope(token));
    }

    @Test
    void authenticationFilterDoesNotAuthenticateNotYetValidToken() throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("nbf", NOW_SECONDS + 1);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/me");
        request.addHeader("Authorization", "Bearer " + sign(claims));
        AtomicBoolean chainInvoked = new AtomicBoolean();
        SecurityContextHolder.clearContext();
        try {
            new JwtAuthenticationFilter(provider).doFilter(request, new MockHttpServletResponse(),
                    (req, response) -> chainInvoked.set(true));
            assertTrue(chainInvoked.get());
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ML-DSA-65", "HS256"})
    void generatedTokensAndRemainingLifetimeUseInjectedClock(String algorithm) {
        ReflectionTestUtils.setField(provider, "configuredAlgorithm", algorithm);
        ReflectionTestUtils.setField(provider, "base64Secret",
                Base64.getEncoder().encodeToString("time-claim-test-secret-key-32-bytes".getBytes(StandardCharsets.UTF_8)));
        provider.init();
        String token = provider.createToken("driver", "USER");
        assertTrue(provider.validateToken(token));
        assertEquals("driver", provider.getUsernameFromToken(token));
        assertEquals(java.util.List.of("ROLE_USER"), provider.extractRoles(token));
        assertEquals(3_600_000L, provider.getExpirationMs(token));
        ReflectionTestUtils.setField(provider, "clockSkewSeconds", 30L);
        provider.init();
        assertTrue(provider.validateToken(token));
    }

    private Map<String, Object> validClaims() {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", "driver");
        claims.put("roles", "USER");
        claims.put("iat", NOW_SECONDS - 60);
        claims.put("exp", NOW_SECONDS + 3600);
        return claims;
    }

    @ParameterizedTest
    @CsvSource({"-1,29000", "1,31000", "3600,3630000"})
    void blacklistLifetimeCoversEntireClockSkewWindow(long expirationOffset, long expectedLifetime) throws Exception {
        ReflectionTestUtils.setField(provider, "clockSkewSeconds", 30L);
        provider.init();
        Map<String, Object> claims = validClaims();
        claims.put("exp", NOW_SECONDS + expirationOffset);
        String token = sign(claims);
        assertTrue(provider.validateToken(token));
        assertEquals(expectedLifetime, provider.getExpirationMs(token));
    }

    @Test
    void fractionalExpirationRetainsPositiveBlacklistLifetime() throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("exp", BigDecimal.valueOf(NOW_SECONDS).add(new BigDecimal("0.5")));
        assertEquals(500L, provider.getExpirationMs(sign(claims)));
    }

    @Test
    void subMillisecondExpirationDoesNotRoundBlacklistLifetimeDownToZero() throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("exp", BigDecimal.valueOf(NOW_SECONDS).add(new BigDecimal("0.000000001")));
        assertEquals(1L, provider.getExpirationMs(sign(claims)));
    }

    @Test
    void tinyExponentStillProducesConservativeBlacklistLifetimeWhenWithinSkew() throws Exception {
        ReflectionTestUtils.setField(provider, "clockSkewSeconds", NOW_SECONDS + 1);
        provider.init();
        Map<String, Object> claims = validClaims();
        claims.put("exp", new BigDecimal("1e-2147483647"));
        String token = sign(claims);
        assertTrue(provider.validateToken(token));
        assertEquals(1001L, provider.getExpirationMs(token));
    }

    @ParameterizedTest
    @MethodSource("largeFutureDates")
    void rejectsExpirationOutsideSupportedBlacklistMillisecondRange(Number expiration) throws Exception {
        Map<String, Object> claims = validClaims();
        claims.put("exp", expiration);
        assertFalse(provider.validateToken(sign(claims)));
    }

    @Test
    @SuppressWarnings("unchecked")
    void logoutDuringSkewRevokesRefreshTokensAndBlocksAccessToken() throws Exception {
        ReflectionTestUtils.setField(provider, "clockSkewSeconds", 30L);
        provider.init();
        Map<String, Object> claims = validClaims();
        claims.put("exp", NOW_SECONDS - 1);
        String token = sign(claims);
        assertTrue(provider.validateToken(token));

        UserClient users = mock(UserClient.class);
        InternalUserView driver = new InternalUserView();
        driver.setUserId(7L);
        driver.setUsername("driver");
        when(users.getAuthenticationView("driver")).thenReturn(driver);
        RefreshTokenService refreshTokens = mock(RefreshTokenService.class);
        RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
        ValueOperations<String, Object> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        TokenBlacklistService blacklist = new TokenBlacklistService(redis, false);
        AuthWsService service = new AuthWsService(provider, null, users, null, null, null,
                refreshTokens, blacklist, null);
        service.logout("driver", "Bearer " + token);
        verify(refreshTokens).revokeUserTokens(7L);
        verify(values).set(anyString(), eq("revoked"), eq(29_000L), eq(TimeUnit.MILLISECONDS));
        assertTrue(blacklist.isBlacklisted(token));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/users/me");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chainInvoked = new AtomicBoolean();
        SecurityContextHolder.clearContext();
        try {
            new JwtAuthenticationFilter(provider, blacklist).doFilter(request, response,
                    (req, res) -> chainInvoked.set(true));
            assertEquals(401, response.getStatus());
            assertFalse(chainInvoked.get());
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private String sign(Map<String, Object> claims) throws Exception {
        Map<String, Object> header = Map.of("alg", "ML-DSA-65", "typ", "JWT", "kid", keyRing.activeKid());
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String input = encoder.encodeToString(JSON.writeValueAsBytes(header)) + "."
                + encoder.encodeToString(JSON.writeValueAsBytes(claims));
        Signature signer = Signature.getInstance("ML-DSA-65", "BC");
        signer.initSign(keyRing.activePrivateKey());
        signer.update(input.getBytes(StandardCharsets.US_ASCII));
        return input + "." + encoder.encodeToString(signer.sign());
    }
}
