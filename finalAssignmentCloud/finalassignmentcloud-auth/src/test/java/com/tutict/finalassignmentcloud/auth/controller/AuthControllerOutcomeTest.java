package com.tutict.finalassignmentcloud.auth.controller;

import com.tutict.finalassignmentcloud.auth.config.websocket.WsTicketService;
import com.tutict.finalassignmentcloud.auth.reliability.AuthReliabilityMetrics;
import com.tutict.finalassignmentcloud.auth.security.auth.LoginAttemptGuard;
import com.tutict.finalassignmentcloud.auth.service.AuthWsService;
import com.tutict.finalassignmentcloud.auth.service.TokenBlacklistService;
import com.tutict.finalassignmentcloud.exception.DependencyUnavailableException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.BadCredentialsException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AuthControllerOutcomeTest {
    private final AuthWsService auth = mock(AuthWsService.class);
    private final LoginAttemptGuard guard = mock(LoginAttemptGuard.class);
    private final TokenBlacklistService blacklist = mock(TokenBlacklistService.class);
    private final LoginAttemptGuard.LoginDecision decision =
            new LoginAttemptGuard.LoginDecision("account:alice", "ip:203.0.113.9", true, 0);
    private AuthController controller;

    @BeforeEach
    void setUp() {
        when(guard.inspect(any(), any())).thenReturn(decision);
        when(guard.recordFailure(decision)).thenReturn(Duration.ZERO);
        when(blacklist.reachable()).thenReturn(true);
        controller = new AuthController(auth, mock(WsTicketService.class), blacklist,
                mock(AuthReliabilityMetrics.class), guard);
    }

    @Test
    void successResetsAccountFailures() throws Exception {
        when(auth.login(any())).thenReturn(Map.of("username", "alice"));
        assertEquals(HttpStatus.OK, login().getStatusCode());
        verify(guard).recordSuccess(decision);
        verify(guard, never()).recordFailure(any());
    }

    @Test
    void badPasswordRecordsFailure() throws Exception {
        when(auth.login(any())).thenThrow(new BadCredentialsException("invalid"));
        assertEquals(HttpStatus.UNAUTHORIZED, login().getStatusCode());
        verify(guard).recordFailure(decision);
        verify(guard, never()).recordSuccess(any());
    }

    @Test
    void dependencyAndValidationFailuresDoNotCountAsBadPasswords() throws Exception {
        when(auth.login(any())).thenThrow(new DependencyUnavailableException("down", new RuntimeException()));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, login().getStatusCode());
        doThrow(new IllegalArgumentException("invalid request")).when(auth).login(any());
        assertEquals(HttpStatus.BAD_REQUEST, login().getStatusCode());
        verify(guard, never()).recordFailure(any());
        verify(guard, never()).recordSuccess(any());
    }

    @Test
    void nullRegistrationReturnsBadRequestInsteadOfExceptionalFuture() throws Exception {
        doThrow(new IllegalArgumentException("request is required")).when(auth).registerUser(null);
        var response = controller.registerUser(null).get();
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("BAD_REQUEST", response.getBody().get("errorCode"));
        verifyNoInteractions(auth);
    }

    private org.springframework.http.ResponseEntity<Map<String, Object>> login() throws Exception {
        AuthWsService.LoginRequest request = new AuthWsService.LoginRequest();
        request.setUsername("alice");
        request.setPassword("secret");
        return controller.login(request, new MockHttpServletRequest()).get();
    }
}
