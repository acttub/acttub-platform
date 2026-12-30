package com.acttub.actingapi.account.profile.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.profile.app.AirbridgeLookupStore.Lookup;
import com.acttub.actingapi.account.profile.domain.SignupAttribution;
import com.acttub.actingapi.integration.airbridge.AirbridgeAttribution;
import com.acttub.actingapi.integration.airbridge.AirbridgeAttributionClient;
import com.acttub.actingapi.integration.airbridge.AirbridgeUnavailable;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AirbridgeAttributionSyncTest {
    private static final Instant NOW = Instant.parse("2026-10-15T03:00:00Z");

    private final Map<UUID, Lookup> rows = new HashMap<>();
    private final Map<UUID, Instant> nextAt = new HashMap<>();
    private final Set<UUID> attributed = new java.util.HashSet<>();
    private final List<String> calls = new ArrayList<>();
    private AirbridgeAttributionClient airbridge;
    private SignupAttributionRepository attributions;
    private final RecordingFailureReporter failures = new RecordingFailureReporter();
    private AirbridgeAttributionSync sync;

    @BeforeEach
    void setUp() {
        airbridge = mock(AirbridgeAttributionClient.class);
        attributions = mock(SignupAttributionRepository.class);
        when(attributions.recordSignupAttribution(any(), any(), any())).thenReturn(true);
        AirbridgeLookupStore store = new AirbridgeLookupStore() {
            @Override
            public List<Lookup> due(Instant now, int limit) {
                return rows.values().stream().limit(limit).toList();
            }

            @Override
            public boolean hasAttribution(UUID userId) {
                return attributed.contains(userId);
            }

            @Override
            public void delete(UUID userId) {
                rows.remove(userId);
            }

            @Override
            public void retryAt(UUID userId, Instant next) {
                nextAt.put(userId, next);
            }
        };
        sync = new AirbridgeAttributionSync(store, airbridge, attributions, failures, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private UUID row(Instant createdAt, int attempts) {
        UUID user = UUID.randomUUID();
        rows.put(user, new Lookup(user, "android", "11111111-2222-3333-4444-555555555555", createdAt, attempts));
        return user;
    }

    @Test
    @DisplayName("귀속이 있으면 airbridge 출처로 적고 기기 ID 줄을 지운다")
    void recordsAndDeletes() {
        UUID user = row(NOW.minusSeconds(60), 0);
        when(airbridge.lookup(any())).thenReturn(Optional.of(new AirbridgeAttribution(
                "  facebook.business ", "캠페인", null, "소재", "c", "t", "s")));

        AirbridgeAttributionSync.Result result = sync.runOnce();

        ArgumentCaptor<SignupAttribution> saved = ArgumentCaptor.forClass(SignupAttribution.class);
        verify(attributions).recordSignupAttribution(eq(user), saved.capture(), eq("server"));
        assertThat(saved.getValue()).isEqualTo(new SignupAttribution(
                "airbridge", "android", "facebook.business", null, "캠페인", null, "소재", "c", "t", "s"));
        assertThat(rows).isEmpty();
        assertThat(result).isEqualTo(new AirbridgeAttributionSync.Result(1, 0, 0));
    }

    @Test
    @DisplayName("긴 값은 코드 포인트 200자로 자른다")
    void truncatesByCodePoints() {
        row(NOW, 0);
        String emoji = "\uD83D\uDE00".repeat(250);
        when(airbridge.lookup(any())).thenReturn(Optional.of(
                new AirbridgeAttribution("x", emoji, null, null, null, null, null)));

        sync.runOnce();

        ArgumentCaptor<SignupAttribution> saved = ArgumentCaptor.forClass(SignupAttribution.class);
        verify(attributions).recordSignupAttribution(any(), saved.capture(), eq("server"));
        assertThat(saved.getValue().campaign().codePointCount(0, saved.getValue().campaign().length()))
                .isEqualTo(SignupAttribution.MAX_LENGTH);
    }

    @Test
    @DisplayName("저장할 수 없는 제어 문자는 빼고 적는다")
    void dropsControlCharacters() {
        row(NOW, 0);
        when(airbridge.lookup(any())).thenReturn(Optional.of(
                new AirbridgeAttribution("face\u0000book", "\u0000", null, null, null, null, null)));

        sync.runOnce();

        ArgumentCaptor<SignupAttribution> saved = ArgumentCaptor.forClass(SignupAttribution.class);
        verify(attributions).recordSignupAttribution(any(), saved.capture(), eq("server"));
        assertThat(saved.getValue().channel()).isEqualTo("facebook");
        assertThat(saved.getValue().campaign()).isNull();
    }

    @Test
    @DisplayName("한 계정을 적지 못해도 나머지 계정은 적는다. 그 계정은 간격을 두고 다시 보고 실패를 보고한다")
    void oneRowThatCannotBeRecordedDoesNotStopTheRest() {
        UUID broken = row(NOW, 0);
        UUID fine = row(NOW, 0);
        when(airbridge.lookup(any())).thenReturn(Optional.of(
                new AirbridgeAttribution("x", null, null, null, null, null, null)));
        when(attributions.recordSignupAttribution(eq(broken), any(), any())).thenThrow(new IllegalStateException("db"));

        AirbridgeAttributionSync.Result result = sync.runOnce();

        assertThat(result).isEqualTo(new AirbridgeAttributionSync.Result(1, 1, 0));
        assertThat(rows).containsOnlyKeys(broken);
        assertThat(nextAt).containsOnly(Map.entry(broken, NOW.plus(Duration.ofMinutes(5))));
        verify(attributions).recordSignupAttribution(eq(fine), any(), any());
        assertThat(failures.contexts()).containsExactly("AirbridgeAttributionSync.settle");
    }

    @Test
    @DisplayName("이미 유입 기록이 있으면 Airbridge 를 부르지 않고 줄만 지운다")
    void existingAttributionDropsTheRow() {
        UUID user = row(NOW, 0);
        attributed.add(user);

        AirbridgeAttributionSync.Result result = sync.runOnce();

        verify(airbridge, never()).lookup(any());
        assertThat(rows).isEmpty();
        assertThat(result).isEqualTo(new AirbridgeAttributionSync.Result(0, 0, 1));
    }

    @Test
    @DisplayName("결과가 없거나 오류면 줄을 남기고 간격을 늘려 다시 본다")
    void emptyOrErrorBacksOff() {
        UUID first = row(NOW.minusSeconds(60), 0);
        UUID later = row(NOW.minusSeconds(60), 3);
        when(airbridge.lookup(any())).thenReturn(Optional.empty()).thenThrow(new AirbridgeUnavailable("down"));

        AirbridgeAttributionSync.Result result = sync.runOnce();

        assertThat(rows).containsKeys(first, later);
        assertThat(result.pending()).isEqualTo(2);
        assertThat(nextAt.values()).containsExactlyInAnyOrder(
                NOW.plus(Duration.ofMinutes(5)), NOW.plus(Duration.ofHours(3)));
        verify(attributions, never()).recordSignupAttribution(any(), any(), any());
    }

    @Test
    @DisplayName("대기 간격은 5분 15분 1시간 3시간 6시간에서 멈춘다")
    void backoffSchedule() {
        assertThat(List.of(0, 1, 2, 3, 4, 5, 20).stream().map(AirbridgeAttributionSync::backoff).toList())
                .containsExactly(Duration.ofMinutes(5), Duration.ofMinutes(15), Duration.ofHours(1),
                        Duration.ofHours(3), Duration.ofHours(6), Duration.ofHours(6), Duration.ofHours(6));
    }

    @Test
    @DisplayName("24시간이 지난 줄은 조회 없이 지운다")
    void expiredRowsAreDropped() {
        row(NOW.minus(Duration.ofHours(24)).minusSeconds(1), 4);

        AirbridgeAttributionSync.Result result = sync.runOnce();

        verify(airbridge, never()).lookup(any());
        assertThat(rows).isEmpty();
        assertThat(result.dropped()).isEqualTo(1);
    }

    @Test
    @DisplayName("적을 수 없는 계정(탈퇴)이어도 기기 ID 줄은 지운다")
    void inactiveAccountStillDeletes() {
        row(NOW, 0);
        when(airbridge.lookup(any())).thenReturn(Optional.of(
                new AirbridgeAttribution("x", null, null, null, null, null, null)));
        when(attributions.recordSignupAttribution(any(), any(), any())).thenReturn(false);

        AirbridgeAttributionSync.Result result = sync.runOnce();

        assertThat(rows).isEmpty();
        assertThat(result).isEqualTo(new AirbridgeAttributionSync.Result(0, 0, 1));
    }
}
