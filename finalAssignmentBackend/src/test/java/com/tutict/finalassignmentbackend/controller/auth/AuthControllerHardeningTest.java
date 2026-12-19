package com.tutict.finalassignmentbackend.controller.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tutict.finalassignmentbackend.security.auth.LoginAttemptGuard;
import com.tutict.finalassignmentbackend.service.auth.AuthWsService;
import com.tutict.finalassignmentbackend.service.auth.AuthDependencyUnavailableException;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.BadCredentialsException;

class AuthControllerHardeningTest {

    private AuthWsService authWsService;
    private LoginAttemptGuard loginAttemptGuard;
    private AuthController controller;
    private LoginAttemptGuard.LoginDecision decision;

    @BeforeEach
    void setUp() {
        authWsService = mock(AuthWsService.class);
        loginAttemptGuard = mock(LoginAttemptGuard.class);
        decision = new LoginAttemptGuard.LoginDecision("account:alice", "ip:203.0.113.7", true, 0);
        when(loginAttemptGuard.inspect(eq("alice"), any())).thenReturn(decision);
        controller = new AuthController(authWsService, loginAttemptGuard);
    }

    @Test
    void databaseFailureDuringLoginReturns503WithoutCountingCredentialFailure() throws Exception {
        when(authWsService.login(any()))
                .thenThrow(new DataAccessResourceFailureException("database down"));

        ResponseEntity<Map<String, Object>> response = controller.login(loginRequest(), new MockHttpServletRequest()).get();

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("1");
        assertThat(response.getBody()).containsEntry("errorCode", "AUTH_DEPENDENCY_UNAVAILABLE");
        verify(loginAttemptGuard, never()).recordFailure(any());
        verify(loginAttemptGuard, never()).recordSuccess(any());
    }

    @Test
    void invalidLoginInputReturns400WithoutCountingCredentialFailure() throws Exception {
        when(authWsService.login(any())).thenThrow(new IllegalArgumentException("Invalid username"));

        ResponseEntity<Map<String, Object>> response = controller.login(loginRequest(), new MockHttpServletRequest()).get();

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).containsEntry("errorCode", "INVALID_ARGUMENT");
        verify(loginAttemptGuard, never()).recordFailure(any());
    }

    @Test
    void badCredentialsStillReturn401AndRecordFailure() throws Exception {
        when(authWsService.login(any())).thenThrow(new BadCredentialsException("Invalid username or password."));

        ResponseEntity<Map<String, Object>> response = controller.login(loginRequest(), new MockHttpServletRequest()).get();

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(response.getBody()).containsEntry("errorCode", "UNAUTHORIZED");
        verify(loginAttemptGuard).recordFailure(decision);
        verify(loginAttemptGuard, never()).recordSuccess(any());
    }

    private static AuthWsService.LoginRequest loginRequest() {
        AuthWsService.LoginRequest request = new AuthWsService.LoginRequest();
        request.setUsername("alice");
        request.setPassword("Secret1!");
        return request;
    }

    @Test
    void logoutDependencyFailureReturnsSanitized503() {
        org.mockito.Mockito.doThrow(new AuthDependencyUnavailableException("secret redis address", new RuntimeException()))
                .when(authWsService).logout("alice", "Bearer access");
        var response = controller.logout("Bearer access", "alice");
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("1");
        assertThat(response.getBody().getErrorCode()).isEqualTo("AUTH_DEPENDENCY_UNAVAILABLE");
        assertThat(response.getBody().getMessage()).doesNotContain("secret redis address");
    }
}
