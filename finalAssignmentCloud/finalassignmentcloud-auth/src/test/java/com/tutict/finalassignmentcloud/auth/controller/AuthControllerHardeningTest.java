package com.tutict.finalassignmentcloud.auth.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tutict.finalassignmentcloud.auth.config.websocket.WsTicketService;
import com.tutict.finalassignmentcloud.auth.reliability.AuthReliabilityMetrics;
import com.tutict.finalassignmentcloud.auth.security.auth.LoginAttemptGuard;
import com.tutict.finalassignmentcloud.auth.service.AuthWsService;
import com.tutict.finalassignmentcloud.auth.service.TokenBlacklistService;
import com.tutict.finalassignmentcloud.exception.DependencyUnavailableException;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.BadCredentialsException;

class AuthControllerHardeningTest {

    private AuthWsService authWsService;
    private TokenBlacklistService tokenBlacklistService;
    private AuthReliabilityMetrics metrics;
    private AuthController controller;

    @BeforeEach
    void setUp() {
        authWsService = mock(AuthWsService.class);
        tokenBlacklistService = mock(TokenBlacklistService.class);
        metrics = mock(AuthReliabilityMetrics.class);
        LoginAttemptGuard guard = mock(LoginAttemptGuard.class);
        when(tokenBlacklistService.reachable()).thenReturn(true);
        when(guard.inspect(any(), any())).thenReturn(new LoginAttemptGuard.LoginDecision("account:alice", null, true, 0));
        controller = new AuthController(authWsService, mock(WsTicketService.class), tokenBlacklistService,
                metrics, guard);
    }

    @Test
    void dependencyFailureReturns503WithRetryAfter() throws Exception {
        when(authWsService.login(any()))
                .thenThrow(new DependencyUnavailableException("user-service down", new RuntimeException()));

        ResponseEntity<Map<String, Object>> response = login(null, "alice", "secret");

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals("1", response.getHeaders().getFirst("Retry-After"));
        assertEquals("DEPENDENCY_TIMEOUT", response.getBody().get("errorCode"));
        verify(metrics).dependencyTimeout();
    }

    @Test
    void blankUsernameReturns400() throws Exception {
        when(authWsService.login(any())).thenThrow(new IllegalArgumentException("Username must not be blank"));

        ResponseEntity<Map<String, Object>> response = login(null, "   ", "secret");

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("BAD_REQUEST", response.getBody().get("errorCode"));
        assertNull(response.getHeaders().getFirst("Retry-After"));
    }

    @Test
    void invalidCredentialsStillReturn401() throws Exception {
        when(authWsService.login(any())).thenThrow(new BadCredentialsException("Invalid username or password."));

        ResponseEntity<Map<String, Object>> response = login(null, "alice", "wrong");

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
    }

    @Test
    void missingFieldStillReturns400() throws Exception {
        ResponseEntity<Map<String, Object>> response = login(null, null, "secret");

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
    }

    private ResponseEntity<Map<String, Object>> login(String ignored, String username, String password)
            throws Exception {
        AuthWsService.LoginRequest request = new AuthWsService.LoginRequest();
        request.setUsername(username);
        request.setPassword(password);
        return controller.login(request, new MockHttpServletRequest()).get();
    }
}
