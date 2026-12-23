package com.pjh.confucius.trial;

import static org.assertj.core.api.Assertions.assertThat;

import com.pjh.confucius.member.Member;
import com.pjh.confucius.member.MemberRepository;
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
import org.springframework.http.MediaType;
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
 * Real-HTTP proof that /api/trials now requires an authenticated session
 * and derives memberId from it instead of trusting a client-supplied
 * field (004-auth research.md §10, contracts/auth-api.md, quickstart.md step 8).
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TrialControllerAuthIT {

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
        registry.add("spring.kafka.streams.application-id", () -> "trial-controller-auth-it-" + UUID.randomUUID());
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
    void creatingATrialWithoutASessionIsRejected() {
        ResponseEntity<Void> response = restClient
                .post()
                .uri("/api/trials")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"issueTitle\":\"x\",\"nickname\":\"y\"}")
                .retrieve()
                .onStatus(status -> true, (req, res) -> { })
                .toBodilessEntity();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void trialIsAttributedToTheAuthenticatedMemberEvenIfABogusMemberIdIsSentInTheBody() {
        Member member = AuthTestSupport.createVerifiedMember(
                memberRepository, passwordEncoder, "creator-" + UUID.randomUUID() + "@example.com", PASSWORD);
        String cookie = AuthTestSupport.login(restClient, member.getEmail(), PASSWORD);
        UUID bogusMemberId = UUID.randomUUID();

        TrialController.CreateTrialResponse createResponse = restClient
                .post()
                .uri("/api/trials")
                .header(HttpHeaders.COOKIE, cookie)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"issueTitle\":\"x\",\"nickname\":\"y\",\"memberId\":\"" + bogusMemberId + "\"}")
                .retrieve()
                .body(TrialController.CreateTrialResponse.class);

        TrialController.TrialStateResponse state = restClient
                .get()
                .uri("/api/trials/{trialId}", createResponse.trialId())
                .header(HttpHeaders.COOKIE, cookie)
                .retrieve()
                .body(TrialController.TrialStateResponse.class);

        assertThat(state.members()).hasSize(1);
        assertThat(state.members().get(0).memberId()).isEqualTo(member.getId()).isNotEqualTo(bogusMemberId);
    }
}
