package com.tutict.finalassignmentbackend.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tutict.finalassignmentbackend.config.login.jwt.TokenProvider;
import com.tutict.finalassignmentbackend.config.websocket.*;
import com.tutict.finalassignmentbackend.security.auth.LoginAttemptGuard;
import com.tutict.finalassignmentbackend.service.auth.*;
import io.vertx.core.Future;
import io.vertx.core.Handler;
import io.vertx.core.http.*;
import io.vertx.core.net.SocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class NetWorkHandlerLoginGuardTest {
    @Test
    void websocketFailuresConsumeTheSameAccountBudgetAsHttp() throws Exception {
        Fixture fixture = new Fixture(100);
        fixture.send("alice");
        fixture.send("alice");
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.setRemoteAddr("198.51.100.8");
        assertThat(fixture.guard.inspect("alice", http).allowed()).isFalse();
        fixture.send("alice");
        verify(fixture.auth, times(2)).login(any());
        assertThat(fixture.responses.getLast()).contains("LOGIN_RATE_LIMITED", "retryAfterSeconds", "probe");
    }

    @Test
    void differentAccountNamesStillShareTheActualSocketPeerBudget() throws Exception {
        Fixture fixture = new Fixture(2);
        fixture.send("alice");
        fixture.send("bob");
        fixture.send("carol");
        verify(fixture.auth, times(2)).login(any());
        assertThat(fixture.responses.getLast()).contains("LOGIN_RATE_LIMITED");
    }

    @Test
    void httpBudgetBlocksWsAndDependencyFailureDoesNotCountAsBadCredentials() throws Exception {
        Fixture fixture = new Fixture(100);
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.setRemoteAddr("198.51.100.9");
        fixture.guard.inspect("alice", http);
        fixture.guard.inspect("alice", http);
        fixture.send("alice");
        verify(fixture.auth, never()).login(any());
        assertThat(fixture.responses.getLast()).contains("LOGIN_RATE_LIMITED");
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("secret database address"))
                .when(fixture.auth).login(any());
        fixture.send("fresh");
        assertThat(fixture.responses.getLast()).contains("AUTH_DEPENDENCY_UNAVAILABLE").doesNotContain("secret database address");
        verify(fixture.guard, never()).recordFailure(any());
    }

    private static class Fixture {
        final AuthWsService auth = mock(AuthWsService.class);
        final LoginAttemptGuard guard;
        final List<String> responses = new ArrayList<>();
        final Handler<WebSocketFrame> frames;
        Fixture(int maxIp) throws Exception {
            guard = spy(new LoginAttemptGuard(Duration.ofMinutes(1), Duration.ofMinutes(2), Duration.ofMillis(1),
                    Duration.ofMillis(10), 2, maxIp, 50, 50, List.of()));
            WsActionRegistry registry = mock(WsActionRegistry.class);
            var method = AuthWsService.class.getMethod("login", AuthWsService.LoginRequest.class);
            when(registry.getHandler("AuthWsService", "login"))
                    .thenReturn(new WsActionRegistry.HandlerMethod(auth, method, method.getAnnotation(WsAction.class)));
            when(auth.login(any())).thenThrow(new BadCredentialsException("wrong password"));
            NetWorkHandler network = new NetWorkHandler(mock(TokenProvider.class), registry, mock(WsTicketService.class),
                    mock(TokenBlacklistService.class), new ObjectMapper(), mock(CorsProperties.class), guard);
            ServerWebSocket socket = mock(ServerWebSocket.class);
            when(socket.remoteAddress()).thenReturn(SocketAddress.inetSocketAddress(12345, "198.51.100.8"));
            when(socket.writeTextMessage(anyString())).thenAnswer(call -> {
                responses.add(call.getArgument(0));
                return Future.succeededFuture();
            });
            ReflectionTestUtils.invokeMethod(network, "handleWebSocketConnection", socket, "authenticated-user", List.of("USER"));
            ArgumentCaptor<Handler<WebSocketFrame>> callback = ArgumentCaptor.forClass(Handler.class);
            verify(socket).frameHandler(callback.capture());
            frames = callback.getValue();
        }
        void send(String username) {
            frames.handle(WebSocketFrame.textFrame("{\"requestId\":\"probe\",\"service\":\"AuthWsService\",\"action\":\"login\",\"args\":[{\"username\":\""
                    + username + "\",\"password\":\"wrong\"}]}", true));
        }
    }
}
