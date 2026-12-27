package com.pjh.confucius.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.pjh.confucius.auth.web.dto.LoginRequest;
import com.pjh.confucius.member.domain.Member;
import com.pjh.confucius.member.domain.MemberRepository;
import com.pjh.confucius.platform.web.ErrorResponse;
import com.pjh.confucius.test.AuthTestSupport;
import com.pjh.confucius.test.LiquibaseSchema;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Real-HTTP, real-Postgres, real-Redis proof of login + single-active-
 * session enforcement (spec.md US2, 004-auth research.md §3/§4).
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class LoginSingleSessionIT {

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
        registry.add("spring.kafka.streams.application-id", () -> "login-single-session-it-" + UUID.randomUUID());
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

    @BeforeEach
    void setUpRestClient() {
        restClient = RestClient.create("http://localhost:" + port);
    }

    @Test
    void verifiedMemberCanLogIn() {
        Member member = AuthTestSupport.createVerifiedMember(
                memberRepository, passwordEncoder, "login-" + UUID.randomUUID() + "@example.com", PASSWORD);

        ResponseEntity<Void> response = login(member.getEmail(), PASSWORD);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNotEmpty();
    }

    @Test
    void unverifiedAccountIsRejectedWithADistinguishableReason() {
        String email = "unverified-" + UUID.randomUUID() + "@example.com";
        memberRepository.save(Member.register(email, passwordEncoder.encode(PASSWORD)));

        ResponseEntity<ErrorResponse> response = restClient
                .post()
                .uri("/api/auth/login")
                .body(new LoginRequest(email, PASSWORD))
                .retrieve()
                .onStatus(status -> true, (req, res) -> { })
                .toEntity(ErrorResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody().error()).isEqualTo("EMAIL_NOT_VERIFIED");
    }

    @Test
    void unknownEmailAndWrongPasswordBothGetAGenericRejection() {
        Member member = AuthTestSupport.createVerifiedMember(
                memberRepository, passwordEncoder, "known-" + UUID.randomUUID() + "@example.com", PASSWORD);

        ResponseEntity<Void> unknownEmail = login("nobody-" + UUID.randomUUID() + "@example.com", PASSWORD);
        ResponseEntity<Void> wrongPassword = login(member.getEmail(), "wrong-password");

        assertThat(unknownEmail.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(wrongPassword.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void loggingInAgainEndsTheFirstSession() {
        Member member = AuthTestSupport.createVerifiedMember(
                memberRepository, passwordEncoder, "dual-" + UUID.randomUUID() + "@example.com", PASSWORD);

        String firstCookie = AuthTestSupport.login(restClient, member.getEmail(), PASSWORD);
        String secondCookie = AuthTestSupport.login(restClient, member.getEmail(), PASSWORD);

        ResponseEntity<Void> usingFirstCookie = restClient
                .get()
                .uri("/api/trials/{trialId}", UUID.randomUUID())
                .header(HttpHeaders.COOKIE, firstCookie)
                .retrieve()
                .onStatus(status -> true, (req, res) -> { })
                .toBodilessEntity();
        ResponseEntity<Void> usingSecondCookie = restClient
                .get()
                .uri("/api/trials/{trialId}", UUID.randomUUID())
                .header(HttpHeaders.COOKIE, secondCookie)
                .retrieve()
                .onStatus(status -> true, (req, res) -> { })
                .toBodilessEntity();

        // First device's session no longer authenticates at all (SESSION_REPLACED,
        // SecurityConfig); second device's own session is still valid — it reaches
        // the controller and 404s on the random trialId instead.
        assertThat(usingFirstCookie.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(usingSecondCookie.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    private ResponseEntity<Void> login(String email, String password) {
        return restClient
                .post()
                .uri("/api/auth/login")
                .body(new LoginRequest(email, password))
                .retrieve()
                .onStatus(status -> true, (req, res) -> { })
                .toBodilessEntity();
    }
}
