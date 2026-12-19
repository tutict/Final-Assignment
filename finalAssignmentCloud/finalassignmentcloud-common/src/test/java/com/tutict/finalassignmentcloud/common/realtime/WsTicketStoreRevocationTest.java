package com.tutict.finalassignmentcloud.common.realtime;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WsTicketStoreRevocationTest {
    @Test
    void revocationIsUserScopedAndTicketsRemainSingleUse() {
        try (Fixture fixture = new Fixture()) {
            String alice = fixture.user();
            String bob = fixture.user();
            String aliceTicket = fixture.issue(alice);
            String bobTicket = fixture.issue(bob);
            fixture.store.revokeUserTickets(alice);
            assertNull(fixture.store.consume(aliceTicket));
            assertEquals(bob, fixture.store.consume(bobTicket).username());
            assertNull(fixture.store.consume(bobTicket));
        }
    }

    @Test
    void concurrentFirstIssuanceSharesTheSameGeneration() throws Exception {
        try (Fixture fixture = new Fixture(); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            String user = fixture.user();
            var futures = java.util.stream.IntStream.range(0, 8)
                    .mapToObj(index -> executor.submit(() -> fixture.issue(user))).toList();
            for (var future : futures) {
                assertNotNull(fixture.store.consume(future.get(5, TimeUnit.SECONDS)));
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void ticketWrittenAfterLogoutWithAnOldGenerationIsRejected() throws Exception {
        try (Fixture fixture = new Fixture(); var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            String user = fixture.user();
            fixture.issue(user);
            String key = BusinessEventBus.ticketGenerationKey(user);
            CountDownLatch generationRead = new CountDownLatch(1);
            CountDownLatch writeAllowed = new CountDownLatch(1);
            ValueOperations<String, String> values = mock(ValueOperations.class,
                    org.mockito.AdditionalAnswers.delegatesTo(fixture.template.opsForValue()));
            doAnswer(invocation -> {
                String old = fixture.template.opsForValue().get(key);
                generationRead.countDown();
                if (!writeAllowed.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("test did not release issuance");
                }
                return old;
            }).when(values).get(key);
            StringRedisTemplate delayed = mock(StringRedisTemplate.class);
            when(delayed.opsForValue()).thenReturn(values);
            var issued = executor.submit(() -> new WsTicketStore(delayed).issue(user, List.of("ROLE_USER")));
            try {
                assertTrue(generationRead.await(5, TimeUnit.SECONDS));
                fixture.store.revokeUserTickets(user);
            } finally {
                writeAllowed.countDown();
            }
            String ticket = issued.get(5, TimeUnit.SECONDS).value();
            fixture.ticketKeys.add(BusinessEventBus.ticketKey(ticket));
            assertNull(fixture.store.consume(ticket));
        }
    }

    @Test
    void legacyPayloadWithoutGenerationFailsClosed() {
        try (Fixture fixture = new Fixture()) {
            String user = fixture.user();
            String ticket = fixture.issue(user);
            fixture.template.opsForValue().set(BusinessEventBus.ticketKey(ticket),
                    new WsTicketPayload(user, List.of("ROLE_USER")).toJson(), BusinessEventBus.TICKET_TTL);
            assertNull(fixture.store.consume(ticket));
        }
    }

    @Test
    void forgedTicketCannotDeleteTheUserGenerationKey() throws Exception {
        try (Fixture fixture = new Fixture()) {
            String user = fixture.user();
            String validTicket = fixture.issue(user);
            String digest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(user.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            assertNull(fixture.store.consume("generation:" + digest));
            assertNotNull(fixture.store.consume(validTicket), "invalid ticket input must not alter generation state");
        }
    }

    private static final class Fixture implements AutoCloseable {
        final LettuceConnectionFactory connection;
        final StringRedisTemplate template;
        final WsTicketStore store;
        final Set<String> ticketKeys = ConcurrentHashMap.newKeySet();
        Fixture() {
            int port = Integer.parseInt(System.getenv().getOrDefault("TEST_REDIS_PORT", "6379"));
            connection = new LettuceConnectionFactory("127.0.0.1", port);
            connection.afterPropertiesSet();
            connection.start();
            template = new StringRedisTemplate(connection);
            store = new WsTicketStore(template);
        }
        String user() {
            String user = "ws-store-test-" + UUID.randomUUID();
            ticketKeys.add(BusinessEventBus.ticketGenerationKey(user));
            return user;
        }
        String issue(String user) {
            String ticket = store.issue(user, List.of("ROLE_USER")).value();
            ticketKeys.add(BusinessEventBus.ticketKey(ticket));
            return ticket;
        }
        @Override public void close() {
            try {
                template.delete(ticketKeys);
            } finally {
                connection.destroy();
            }
        }
    }
}
