package com.pjh.confucius.platform.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import com.pjh.confucius.member.domain.Member;
import com.pjh.confucius.member.domain.MemberRepository;
import com.pjh.confucius.test.AuthTestSupport;
import com.pjh.confucius.test.LiquibaseSchema;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Real WebSocket/STOMP proof of 004-auth FR-012 (spec.md US3 Scenario 1,
 * 004-auth research.md §5): a second connection for the same member closes the
 * first, after it's told why; two different members don't interfere.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SingleSessionWebSocketIT {

    private static final String PASSWORD = "password123";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.16");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.1");

    @Container
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.kafka.streams.application-id", () -> "single-session-ws-it-" + UUID.randomUUID());
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @BeforeAll
    static void migrate() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            LiquibaseSchema.apply(connection);
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private MemberRepository memberRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private RestClient restClient;
    private WebSocketStompClient stompClient;

    @BeforeEach
    void setUp() {
        restClient = RestClient.create("http://localhost:" + port);
        stompClient = new WebSocketStompClient(new StandardWebSocketClient());
        // Default composite converter, not StringMessageConverter: that one
        // only accepts text/plain and silently returns null (dropping the
        // frame) for the server's application/json payload -- byte[] below
        // sidesteps content-type matching entirely.
    }

    @Test
    void secondConnectionForSameMemberClosesTheFirst() throws Exception {
        Member member = AuthTestSupport.createVerifiedMember(
                memberRepository, passwordEncoder, "ws-" + UUID.randomUUID() + "@example.com", PASSWORD);
        String cookie = AuthTestSupport.login(restClient, member.getEmail(), PASSWORD);

        BlockingQueue<Object> replacedNotices = new LinkedBlockingQueue<>();
        CompletableFuture<Throwable> firstTransportError = new CompletableFuture<>();
        connect(cookie, replacedNotices, firstTransportError);
        Thread.sleep(200); // let the first connection register before the second arrives

        StompSession second = connect(cookie, new LinkedBlockingQueue<>(), new CompletableFuture<>());

        assertThat(replacedNotices.poll(10, TimeUnit.SECONDS)).isNotNull();
        assertThat(firstTransportError.get(10, TimeUnit.SECONDS)).isNotNull();
        assertThat(second.isConnected()).isTrue();
    }

    @Test
    void differentMembersConnectionsDoNotInterfere() throws Exception {
        Member memberA = AuthTestSupport.createVerifiedMember(
                memberRepository, passwordEncoder, "ws-a-" + UUID.randomUUID() + "@example.com", PASSWORD);
        Member memberB = AuthTestSupport.createVerifiedMember(
                memberRepository, passwordEncoder, "ws-b-" + UUID.randomUUID() + "@example.com", PASSWORD);
        String cookieA = AuthTestSupport.login(restClient, memberA.getEmail(), PASSWORD);
        String cookieB = AuthTestSupport.login(restClient, memberB.getEmail(), PASSWORD);

        StompSession sessionA = connect(cookieA, new LinkedBlockingQueue<>(), new CompletableFuture<>());
        StompSession sessionB = connect(cookieB, new LinkedBlockingQueue<>(), new CompletableFuture<>());
        Thread.sleep(500);

        assertThat(sessionA.isConnected()).isTrue();
        assertThat(sessionB.isConnected()).isTrue();
    }

    private StompSession connect(
            String cookie, BlockingQueue<Object> replacedNotices, CompletableFuture<Throwable> transportError)
            throws Exception {
        WebSocketHttpHeaders handshakeHeaders = new WebSocketHttpHeaders();
        handshakeHeaders.add(HttpHeaders.COOKIE, cookie);
        StompSessionHandlerAdapter handler = new StompSessionHandlerAdapter() {
            @Override
            public void afterConnected(StompSession session, StompHeaders connectedHeaders) {
                session.subscribe("/user/queue/session-replaced", new StompFrameHandler() {
                    @Override
                    public Type getPayloadType(StompHeaders headers) {
                        return byte[].class;
                    }

                    @Override
                    public void handleFrame(StompHeaders headers, Object payload) {
                        replacedNotices.offer(new String((byte[]) payload, StandardCharsets.UTF_8));
                    }
                });
            }

            @Override
            public void handleTransportError(StompSession session, Throwable exception) {
                transportError.complete(exception);
            }
        };
        return stompClient
                .connectAsync("ws://localhost:" + port + "/ws", handshakeHeaders, handler)
                .get(10, TimeUnit.SECONDS);
    }
}
