package com.pjh.confucius.platform.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import com.pjh.confucius.member.domain.Member;
import com.pjh.confucius.member.domain.MemberRepository;
import com.pjh.confucius.test.AuthTestSupport;
import com.pjh.confucius.test.LiquibaseSchema;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.converter.StringMessageConverter;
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
 * Real proof of 004-auth FR-013/spec.md US3 Scenario 2: logging in
 * elsewhere ends the member's open WS connection even though that
 * *other* device never opened a WS connection of its own — exercising
 * the HttpSessionDestructionListener path (004-auth research.md §6), distinct from
 * SingleSessionWebSocketIT's same-principal-reconnect path.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class HttpSessionDestructionIT {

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
        registry.add("spring.kafka.streams.application-id", () -> "http-session-destruction-it-" + UUID.randomUUID());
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
        stompClient.setMessageConverter(new StringMessageConverter());
    }

    @Test
    void loggingInElsewhereClosesAnAlreadyOpenWsConnectionWithoutANewOneReplacingIt() throws Exception {
        Member member = AuthTestSupport.createVerifiedMember(
                memberRepository, passwordEncoder, "destroy-" + UUID.randomUUID() + "@example.com", PASSWORD);
        String firstCookie = AuthTestSupport.login(restClient, member.getEmail(), PASSWORD);

        CompletableFuture<Throwable> transportError = new CompletableFuture<>();
        connect(firstCookie, transportError);

        // Device B logs in as the same member — no WS connection of its own,
        // just a second HTTP login, which should delete device A's HTTP
        // session (SessionEstablisher) and, via HttpSessionDestructionListener,
        // close device A's still-open WS connection as a side effect.
        AuthTestSupport.login(restClient, member.getEmail(), PASSWORD);

        assertThat(transportError.get(10, TimeUnit.SECONDS)).isNotNull();
    }

    private StompSession connect(String cookie, CompletableFuture<Throwable> transportError) throws Exception {
        WebSocketHttpHeaders handshakeHeaders = new WebSocketHttpHeaders();
        handshakeHeaders.add(HttpHeaders.COOKIE, cookie);
        StompSessionHandlerAdapter handler = new StompSessionHandlerAdapter() {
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
