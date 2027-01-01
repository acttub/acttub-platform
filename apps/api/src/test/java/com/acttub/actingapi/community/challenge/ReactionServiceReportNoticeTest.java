package com.acttub.actingapi.community.challenge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.community.challenge.ReportRepository.Filed;
import com.acttub.actingapi.community.challenge.ReportRepository.ReportReceipt;
import com.acttub.actingapi.platform.web.CanonicalJson;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** 새 사람 신고만 팀에 알리고, 같은 신고의 재전송은 알리지 않는다(SOMA-1042). */
class ReactionServiceReportNoticeTest {
    private static final UUID REPORTER = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID TARGET = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID REPORT = UUID.fromString("00000000-0000-0000-0000-00000000000c");

    private static ReportRepository repository(Filed result) {
        ReportRepository reports = mock(ReportRepository.class);
        when(reports.file(any(), any(), any(), any(), any())).thenReturn(result);
        return reports;
    }

    private static List<ReportNotifier.Notice> file(Filed result, String note) {
        List<ReportNotifier.Notice> sent = new ArrayList<>();
        ReportRepository reports = repository(result);
        ReactionService service = new ReactionService(null, reports, null, new CanonicalJson(new ObjectMapper()),
                Clock.fixed(Instant.parse("2026-11-04T07:00:00Z"), ZoneOffset.UTC), sent::add);
        service.report(REPORTER, UUID.randomUUID(), "challenge", TARGET, "copyright", note);
        verify(reports).file(eq(REPORTER), any(), any(), any(), any());
        verifyNoMoreInteractions(reports);
        return sent;
    }

    @Test
    void newReportIsSentWithTargetTextAndWithoutReporter() {
        List<ReportNotifier.Notice> sent = file(new Filed(new ReportReceipt(REPORT, "received"), true, "대사 한 줄"), "  드라마 대사예요 ");
        assertThat(sent).singleElement().satisfies(n -> {
            assertThat(n.id()).isEqualTo(REPORT);
            assertThat(n.targetType()).isEqualTo("challenge");
            assertThat(n.targetId()).isEqualTo(TARGET);
            assertThat(n.reason()).isEqualTo("copyright");
            assertThat(n.note()).isEqualTo("드라마 대사예요");
            assertThat(n.targetText()).isEqualTo("대사 한 줄");
        });
    }

    @Test
    void replayIsNotSentAgain() {
        assertThat(file(new Filed(new ReportReceipt(REPORT, "received"), false), null)).isEmpty();
    }
}
