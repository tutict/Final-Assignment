package com.tutict.finalassignmentcloud.auth.controller;

import com.tutict.finalassignmentcloud.auth.config.websocket.WsTicketService;
import com.tutict.finalassignmentcloud.auth.reliability.AuthReliabilityMetrics;
import com.tutict.finalassignmentcloud.auth.security.auth.LoginAttemptGuard;
import com.tutict.finalassignmentcloud.auth.service.AuthWsService;
import com.tutict.finalassignmentcloud.auth.service.TokenBlacklistService;
import com.tutict.finalassignmentcloud.common.realtime.WsTicketStore;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class WsTicketLogoutTest {
    @Test
    void logoutInvalidatesPreviouslyIssuedTicketAcrossRedisClients() {
        int port = Integer.parseInt(System.getenv().getOrDefault("TEST_REDIS_PORT", "6379"));
        LettuceConnectionFactory authConnection = connection(port);
        LettuceConnectionFactory gatewayConnection = connection(port);
        try {
            WsTicketStore issuer = new WsTicketStore(new StringRedisTemplate(authConnection));
            WsTicketStore consumer = new WsTicketStore(new StringRedisTemplate(gatewayConnection));
            String user = "ws-logout-test-" + UUID.randomUUID();
            String oldTicket = issuer.issue(user, List.of("ROLE_USER")).value();
            AuthController controller = controller(new WsTicketService(issuer));

            assertEquals(HttpStatus.OK, controller.logout("Bearer test-token", authentication(user)).getStatusCode());

            assertNull(consumer.consume(oldTicket), "logout must invalidate outstanding tickets on another client");
            String freshTicket = issuer.issue(user, List.of("ROLE_USER")).value();
            assertNotNull(consumer.consume(freshTicket), "new authentication may obtain a new ticket");
            assertNull(consumer.consume(freshTicket), "ticket remains single-use");
        } finally {
            gatewayConnection.destroy();
            authConnection.destroy();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void unavailableTicketRevocationDoesNotReportSuccessfulLogout() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(values);
        doThrow(new RedisConnectionFailureException("injected outage")).when(values).set(anyString(), anyString());
        var response = controller(new WsTicketService(new WsTicketStore(template)))
                .logout("Bearer test-token", authentication("alice"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
        assertEquals("1", response.getHeaders().getFirst("Retry-After"));
    }

    private static AuthController controller(WsTicketService tickets) {
        return new AuthController(mock(AuthWsService.class), tickets, mock(TokenBlacklistService.class),
                mock(AuthReliabilityMetrics.class), mock(LoginAttemptGuard.class));
    }
    private static UsernamePasswordAuthenticationToken authentication(String user) {
        return UsernamePasswordAuthenticationToken.authenticated(user, "", List.of(new SimpleGrantedAuthority("ROLE_USER")));
    }
    private static LettuceConnectionFactory connection(int port) {
        LettuceConnectionFactory factory = new LettuceConnectionFactory("127.0.0.1", port);
        factory.afterPropertiesSet();
        factory.start();
        return factory;
    }
}
