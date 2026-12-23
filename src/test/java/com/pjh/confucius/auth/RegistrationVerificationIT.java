package com.pjh.confucius.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetup;
import com.pjh.confucius.auth.controller.dto.RegisterRequest;
import com.pjh.confucius.auth.controller.dto.ResendRequest;
import com.pjh.confucius.auth.controller.dto.VerifyRequest;
import com.pjh.confucius.test.LiquibaseSchema;
import jakarta.mail.internet.MimeMessage;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
 * Real-HTTP, real-Postgres, real-(fake)-SMTP proof of
 * contracts/auth-api.md's register/verify/resend endpoints — covers
 * spec.md US1's four acceptance scenarios. GreenMail stands in for Gmail
 * (004-auth research.md §9) so the test asserts against a real inbox without
 * touching a real mailbox.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RegistrationVerificationIT {

    private static final Pattern CODE_PATTERN = Pattern.compile("\\b(\\d{6})\\b");
    private static final GreenMail GREEN_MAIL = new GreenMail(ServerSetup.SMTP.dynamicPort());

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
        registry.add("spring.kafka.streams.application-id", () -> "registration-verification-it-" + UUID.randomUUID());
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.mail.host", () -> "localhost");
        registry.add("spring.mail.port", () -> GREEN_MAIL.getSmtp().getPort());
        // JavaMailSenderImpl always attempts an authenticated connect whenever
        // username is non-null (mail.smtp.auth alone doesn't suppress it) —
        // application.yaml's ${GMAIL_USERNAME} placeholder resolves to a
        // non-null literal with no env var set, so these must be overridden
        // to a value GreenMail actually accepts, not left unset.
        registry.add("spring.mail.username", () -> MAIL_USERNAME);
        registry.add("spring.mail.password", () -> MAIL_PASSWORD);
        registry.add("spring.mail.properties.mail.smtp.auth", () -> "true");
        registry.add("spring.mail.properties.mail.smtp.starttls.enable", () -> "false");
    }

    private static final String MAIL_USERNAME = "test@example.com";
    private static final String MAIL_PASSWORD = "test-password";

    @BeforeAll
    static void migrateAndStartMail() throws Exception {
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            LiquibaseSchema.apply(connection);
        }
        GREEN_MAIL.start();
        GREEN_MAIL.setUser(MAIL_USERNAME, MAIL_PASSWORD);
    }

    @AfterAll
    static void stopMail() {
        GREEN_MAIL.stop();
    }

    @LocalServerPort
    private int port;

    private RestClient restClient;

    @BeforeEach
    void setUpRestClient() throws Exception {
        restClient = RestClient.create("http://localhost:" + port);
        GREEN_MAIL.purgeEmailFromAllMailboxes();
    }

    @Test
    void registerSendsACodeAndVerifyEstablishesASession() {
        String email = "a-" + UUID.randomUUID() + "@example.com";

        register(email, "password123");
        String code = retrieveCodeSentTo(email);

        ResponseEntity<Void> response = restClient
                .post()
                .uri("/api/auth/verify")
                .body(new VerifyRequest(email, code))
                .retrieve()
                .toBodilessEntity();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNotEmpty();
    }

    @Test
    void wrongCodeIsRejectedWithoutInvalidatingTheRealOne() {
        String email = "b-" + UUID.randomUUID() + "@example.com";
        register(email, "password123");
        String realCode = retrieveCodeSentTo(email);

        ResponseEntity<Void> wrongAttempt = restClient
                .post()
                .uri("/api/auth/verify")
                .body(new VerifyRequest(email, "000000".equals(realCode) ? "111111" : "000000"))
                .retrieve()
                .onStatus(status -> true, (req, res) -> { })
                .toBodilessEntity();
        assertThat(wrongAttempt.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<Void> realAttempt = restClient
                .post()
                .uri("/api/auth/verify")
                .body(new VerifyRequest(email, realCode))
                .retrieve()
                .toBodilessEntity();
        assertThat(realAttempt.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void resendInvalidatesThePreviousCode() {
        String email = "c-" + UUID.randomUUID() + "@example.com";
        register(email, "password123");
        String oldCode = retrieveCodeSentTo(email);

        restClient.post().uri("/api/auth/resend").body(new ResendRequest(email)).retrieve().toBodilessEntity();
        String newCode = retrieveCodeSentTo(email);

        assertThat(newCode).isNotEqualTo(oldCode);

        ResponseEntity<Void> oldCodeAttempt = restClient
                .post()
                .uri("/api/auth/verify")
                .body(new VerifyRequest(email, oldCode))
                .retrieve()
                .onStatus(status -> true, (req, res) -> { })
                .toBodilessEntity();
        assertThat(oldCodeAttempt.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<Void> newCodeAttempt = restClient
                .post()
                .uri("/api/auth/verify")
                .body(new VerifyRequest(email, newCode))
                .retrieve()
                .toBodilessEntity();
        assertThat(newCodeAttempt.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void registeringAnAlreadyUsedEmailIsRejected() {
        String email = "d-" + UUID.randomUUID() + "@example.com";
        register(email, "password123");

        ResponseEntity<Void> response = restClient
                .post()
                .uri("/api/auth/register")
                .body(new RegisterRequest(email, "password123"))
                .retrieve()
                .onStatus(status -> true, (req, res) -> { })
                .toBodilessEntity();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    private void register(String email, String password) {
        ResponseEntity<Void> response = restClient
                .post()
                .uri("/api/auth/register")
                .body(new RegisterRequest(email, password))
                .retrieve()
                .toBodilessEntity();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    private String retrieveCodeSentTo(String email) {
        MimeMessage[] messages = GREEN_MAIL.getReceivedMessages();
        for (int i = messages.length - 1; i >= 0; i--) {
            try {
                if (messages[i].getAllRecipients()[0].toString().equalsIgnoreCase(email)) {
                    String body = GreenMailUtil.getBody(messages[i]);
                    Matcher matcher = CODE_PATTERN.matcher(body);
                    if (matcher.find()) {
                        return matcher.group(1);
                    }
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
        throw new AssertionError("No verification code email found for " + email);
    }
}
