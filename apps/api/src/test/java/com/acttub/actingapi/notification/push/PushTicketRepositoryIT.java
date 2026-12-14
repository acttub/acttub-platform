package com.acttub.actingapi.notification.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.notification.push.app.PushReceiptReader;
import com.acttub.actingapi.notification.push.app.PushReceiptReader.Outcome;
import com.acttub.actingapi.notification.push.app.PushReceiptReader.Receipt;
import com.acttub.actingapi.notification.push.app.PushReceiptService;
import com.acttub.actingapi.notification.push.app.PushTicketRepository;
import com.acttub.actingapi.notification.push.app.PushTicketRepository.PendingTicket;
import com.acttub.actingapi.notification.push.app.SentPushTickets;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 푸시 영수증 확인(SOMA-1238)을 실제 PostgreSQL 에서 본다 — ticket 남기기·잡기·지우기 문장과, 영수증마다 토큰 행이 어떻게 되는지.
 * 영수증을 읽는 쪽(Expo)만 가짜이고 장부는 실제 저장소다.
 */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
class PushTicketRepositoryIT {

    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    SentPushTickets sent;

    @Autowired
    PushTicketRepository tickets;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final RecordingFailureReporter failures = new RecordingFailureReporter();

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
    }

    @Test
    @DisplayName("남기기: 토큰 행에 묶여 남고, 없는 토큰은 남지 않고, 같은 ticket 은 한 줄이다. 부르는 쪽이 되돌려도 남는다")
    void recordBindsTicketsToTokenRowsInItsOwnTransaction() {
        UUID token = token("ExponentPushToken[a]", NOW.minus(Duration.ofDays(1)));

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            sent.record(List.of(
                    new SentPushTickets.Ticket("t-1", "ExponentPushToken[a]"),
                    new SentPushTickets.Ticket("t-2", "ExponentPushToken[gone]")));
            sent.record(List.of(new SentPushTickets.Ticket("t-1", "ExponentPushToken[a]")));
            status.setRollbackOnly();
        });

        List<Map<String, Object>> rows = jdbc.queryForList("SELECT ticket_id,push_token_id,sent_at,claimed_until FROM push_tickets");
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst()).containsEntry("ticket_id", "t-1").containsEntry("push_token_id", token)
                .containsEntry("claimed_until", null);
        assertThat(rows.getFirst().get("sent_at")).isNotNull();
    }

    @Test
    @DisplayName("잡기: 15분 지난 것만, 아무도 잡지 않았거나 잡은 시각이 끝난 것만, 오래된 순으로 상한까지 잡고, 잡은 것은 다시 잡히지 않는다")
    void claimTakesDueUnclaimedTicketsOldestFirstOnce() {
        UUID token = token("ExponentPushToken[a]", NOW.minus(Duration.ofDays(1)));
        ticket("young", token, NOW.minus(Duration.ofMinutes(5)), null);
        ticket("old", token, NOW.minus(Duration.ofHours(2)), null);
        ticket("older", token, NOW.minus(Duration.ofHours(3)), null);
        ticket("held", token, NOW.minus(Duration.ofHours(4)), NOW.plus(Duration.ofMinutes(5)));
        ticket("released", token, NOW.minus(Duration.ofHours(5)), NOW.minus(Duration.ofMinutes(1)));
        Instant cutoff = NOW.minus(Duration.ofMinutes(15));
        Instant until = NOW.plus(Duration.ofMinutes(10));

        List<PendingTicket> first = tickets.claimDue(cutoff, NOW, until, 2);
        List<PendingTicket> second = tickets.claimDue(cutoff, NOW, until, 10);

        assertThat(first).extracting(PendingTicket::ticketId).containsExactly("released", "older");
        assertThat(first.getFirst().pushTokenId()).isEqualTo(token);
        assertThat(first.getFirst().sentAt()).isEqualTo(NOW.minus(Duration.ofHours(5)));
        assertThat(second).extracting(PendingTicket::ticketId).containsExactly("old");
        assertThat(tickets.claimDue(cutoff, NOW, until, 10)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT claimed_until FROM push_tickets WHERE ticket_id='old'", Timestamp.class).toInstant())
                .isEqualTo(until);
    }

    @Test
    @DisplayName("확인: 등록되지 않은 기기면 토큰 행이 지워지고 ticket 도 함께 사라진다. 그 뒤 다시 등록된 토큰은 남는다")
    void deviceNotRegisteredRemovesTheTokenUnlessItWasRenewed() {
        UUID dead = token("ExponentPushToken[dead]", NOW.minus(Duration.ofDays(1)));
        UUID renewed = token("ExponentPushToken[renewed]", NOW.minus(Duration.ofMinutes(10)));
        ticket("t-dead", dead, NOW.minus(Duration.ofHours(1)), null);
        ticket("t-dead-2", dead, NOW.minus(Duration.ofMinutes(1)), null);
        ticket("t-renewed", renewed, NOW.minus(Duration.ofHours(1)), null);
        Receipt gone = new Receipt(Outcome.DEVICE_NOT_REGISTERED, "DeviceNotRegistered");

        int checked = service(ids -> Optional.of(Map.of("t-dead", gone, "t-renewed", gone))).checkDue();

        assertThat(checked).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT token FROM push_tokens", String.class)).containsExactly("ExponentPushToken[renewed]");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM push_tickets", Integer.class)).isZero();
        assertThat(failures.reports()).isEmpty();
    }

    @Test
    @DisplayName("확인: 전달된 영수증과 그 밖의 오류는 ticket 만 지우고 토큰은 둔다. 오류는 종류만 한 번 보고한다. 아직 안 나온 영수증은 남는다")
    void otherOutcomesKeepTheTokenAndReportOnlyErrorKinds() {
        UUID token = token("ExponentPushToken[a]", NOW.minus(Duration.ofDays(1)));
        ticket("t-ok", token, NOW.minus(Duration.ofHours(1)), null);
        ticket("t-rate", token, NOW.minus(Duration.ofHours(1)), null);
        ticket("t-big", token, NOW.minus(Duration.ofHours(1)), null);
        ticket("t-pending", token, NOW.minus(Duration.ofHours(1)), null);
        List<List<String>> asked = new ArrayList<>();

        int checked = service(ids -> {
            asked.add(ids);
            return Optional.of(Map.of(
                    "t-ok", Receipt.DELIVERED,
                    "t-rate", new Receipt(Outcome.FAILED, "MessageRateExceeded"),
                    "t-big", new Receipt(Outcome.FAILED, "MessageTooBig")));
        }).checkDue();

        assertThat(checked).isEqualTo(4);
        assertThat(asked).hasSize(1);
        assertThat(asked.getFirst()).containsExactlyInAnyOrder("t-ok", "t-rate", "t-big", "t-pending");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM push_tokens", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT ticket_id FROM push_tickets", String.class)).containsExactly("t-pending");
        assertThat(failures.reports()).singleElement().satisfies(report -> {
            assertThat(report.context()).isEqualTo("PushReceiptService.receipts");
            assertThat(report.kind()).isEqualTo(FailureKind.EXTERNAL);
            assertThat(report.failure().getMessage())
                    .isEqualTo("expo push receipts reported errors: [MessageRateExceeded, MessageTooBig]")
                    .doesNotContain("ExponentPushToken");
        });
    }

    @Test
    @DisplayName("확인: 조회가 실패하면 ticket 이 남아 잡은 시각이 끝난 뒤 다시 읽힌다. 24시간 지난 것은 읽지 않고 지운다")
    void failedReadsAreRetriedAndExpiredTicketsAreDropped() {
        UUID token = token("ExponentPushToken[a]", NOW.minus(Duration.ofDays(2)));
        ticket("t-retry", token, NOW.minus(Duration.ofHours(1)), null);
        ticket("t-expired", token, NOW.minus(Duration.ofHours(25)), null);
        List<List<String>> asked = new ArrayList<>();

        int failed = service(ids -> {
            asked.add(ids);
            return Optional.empty();
        }).checkDue();

        assertThat(failed).isZero();
        assertThat(asked).containsExactly(List.of("t-retry"));
        assertThat(jdbc.queryForList("SELECT ticket_id FROM push_tickets", String.class)).containsExactly("t-retry");
        assertThat(service(ids -> Optional.of(Map.of())).checkDue()).as("잡은 시각 안에서는 다시 잡지 않는다").isZero();

        PushReceiptService later = new PushReceiptService(tickets, ids -> Optional.of(Map.of("t-retry", Receipt.DELIVERED)),
                failures, Clock.fixed(NOW.plus(Duration.ofMinutes(11)), ZoneOffset.UTC));
        assertThat(later.checkDue()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM push_tickets", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM push_tokens", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("토큰 행이 지워지면(로그아웃·탈퇴·토글) 그 토큰의 ticket 도 함께 지워진다")
    void ticketsFollowTheirTokenRow() {
        UUID token = token("ExponentPushToken[a]", NOW.minus(Duration.ofDays(1)));
        ticket("t-1", token, NOW.minus(Duration.ofHours(1)), null);

        jdbc.update("DELETE FROM push_tokens WHERE id=?", token);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM push_tickets", Integer.class)).isZero();
    }

    private PushReceiptService service(PushReceiptReader reader) {
        return new PushReceiptService(tickets, reader, failures, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private UUID token(String token, Instant updatedAt) {
        UUID user = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", user);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO push_tokens(id,user_id,token,platform,created_at,updated_at) VALUES (?,?,?,'android',?,?)
                """, id, user, token, Timestamp.from(updatedAt), Timestamp.from(updatedAt));
        return id;
    }

    private void ticket(String id, UUID token, Instant sentAt, Instant claimedUntil) {
        jdbc.update("INSERT INTO push_tickets(ticket_id,push_token_id,sent_at,claimed_until) VALUES (?,?,?,?)",
                id, token, Timestamp.from(sentAt), claimedUntil == null ? null : Timestamp.from(claimedUntil));
    }
}
