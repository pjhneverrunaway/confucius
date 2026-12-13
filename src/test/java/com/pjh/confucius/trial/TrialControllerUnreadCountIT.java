package com.pjh.confucius.trial;

import static org.assertj.core.api.Assertions.assertThat;

import com.pjh.confucius.member.TrialMember;
import com.pjh.confucius.member.TrialMemberRepository;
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
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Real-HTTP, real-Postgres proof of contracts/unread-tracking-api.md's
 * GET /api/trials/{trialId}?memberId=... — exercises the controller
 * directly (not just the repository/Kafka plumbing), covering spec.md
 * US2's four acceptance scenarios and SC-002/SC-003/SC-004.
 */
/** @DirtiesContext — see ReadSeqFlushIT's Javadoc for why this matters when run alongside other such classes. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TrialControllerUnreadCountIT {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16.16");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.1");

    @DynamicPropertySource
    static void dynamicProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.kafka.streams.application-id", () -> "trial-controller-unread-it-" + UUID.randomUUID());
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
    private TrialRepository trialRepository;

    @Autowired
    private TrialMemberRepository trialMemberRepository;

    private RestClient restClient;

    @BeforeEach
    void setUpRestClient() {
        restClient = RestClient.create("http://localhost:" + port);
    }

    @Test
    void unreadCountIsZeroRightAfterReadSeqIsAdvancedToMatchLastSeq() {
        UUID memberId = UUID.randomUUID();
        Trial trial = seedTrial(5L, memberId, 5L);

        assertThat(getUnreadCount(trial.getId(), memberId)).isZero();
    }

    @Test
    void unreadCountIsPositiveWhenAnotherMembersEventHasntBeenAcknowledged() {
        UUID memberId = UUID.randomUUID();
        Trial trial = seedTrial(7L, memberId, 5L);

        assertThat(getUnreadCount(trial.getId(), memberId)).isEqualTo(2L);
    }

    @Test
    void unreadCountIsUnaffectedByTheMembersOwnProducedEvent() {
        // Seeded as if the member's own action already advanced both lastSeq
        // and readSeq equally (research.md §7) — their own action was never
        // counted unread in the first place, so there's nothing to "clear".
        UUID memberId = UUID.randomUUID();
        Trial trial = seedTrial(3L, memberId, 3L);

        assertThat(getUnreadCount(trial.getId(), memberId)).isZero();
    }

    @Test
    void disconnectReconnectCycleAloneNeitherClearsNorInflatesUnreadCount() {
        UUID memberId = UUID.randomUUID();
        Trial trial = seedTrial(4L, memberId, 1L);

        long firstRead = getUnreadCount(trial.getId(), memberId);
        // No read-ack sent in between — simulating a disconnect/reconnect with
        // no server-side state change (research.md §6).
        long secondRead = getUnreadCount(trial.getId(), memberId);

        assertThat(firstRead).isEqualTo(3L);
        assertThat(secondRead).isEqualTo(3L);
    }

    @Test
    void unknownMemberIdReturnsNotFound() {
        Trial trial = seedTrial(1L, UUID.randomUUID(), 0L);

        ResponseEntity<Void> response = restClient
                .get()
                .uri("/api/trials/{trialId}?memberId={memberId}", trial.getId(), UUID.randomUUID())
                .retrieve()
                .onStatus(status -> true, (req, res) -> { })
                .toBodilessEntity();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    private Trial seedTrial(long lastSeq, UUID memberId, long readSeq) {
        Trial trial = trialRepository.save(Trial.create("issue", UUID.randomUUID().toString()));
        trialMemberRepository.save(TrialMember.creator(trial, memberId, "nick"));
        trialRepository.advanceLastSeqIfGreater(trial.getId(), lastSeq);
        trialMemberRepository.advanceReadSeqIfGreater(trial.getId(), memberId, readSeq);
        return trial;
    }

    private long getUnreadCount(UUID trialId, UUID memberId) {
        TrialController.TrialStateResponse body = restClient
                .get()
                .uri("/api/trials/{trialId}?memberId={memberId}", trialId, memberId)
                .retrieve()
                .body(TrialController.TrialStateResponse.class);
        return body.unreadCount();
    }
}
