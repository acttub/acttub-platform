package com.acttub.actingapi.coaching.practice.app;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import com.acttub.actingapi.coaching.practice.domain.ObservationPack;
import com.acttub.actingapi.coaching.practice.domain.VideoRecordSummary;

/** 회차·묶음이 밖으로 보여 주는 모양 (practice.start, practice.resume, practice.library). */
public final class PracticeViews {

    private PracticeViews() {
    }

    /**
     * 회차 하나.
     *
     * @param stage {@code analyzing}·{@code conversing}·{@code closed}. 분석 결과의 상태와 다른 것이다
     * @param analysisStatus 관찰 기록의 상태({@code ready}·{@code partial}). 아직 없으면 {@code null}
     * @param noteTitle 그 회차 노트의 제목. 없거나 record_only 면 {@code null}
     * @param posterKey 그 회차 영상의 포스터 객체 키. 아직 없거나 영상 파일을 파기했으면 {@code null}
     * @param posterUrl 포스터의 서명 주소. 저장소는 {@code null} 로 내고 서비스가 채운다
     * @param videoDurationMs 그 회차 영상의 길이(밀리초, {@code videos.duration_ms}). 영상이 없거나 길이를 모르거나(0)
     *                        옛 자료면 {@code null}
     */
    public record PracticeView(
            UUID id,
            UUID rootId,
            int ordinal,
            UUID videoId,
            String posterKey,
            String posterUrl,
            String stage,
            String closeReason,
            String experienceVersion,
            String situation,
            String characterContext,
            String goal,
            String blockageKind,
            String subBranch,
            String blockageNote,
            Instant createdAt,
            String analysisStatus,
            UUID conversationId,
            String conversationStatus,
            int conversationCount,
            UUID noteId,
            String noteTitle,
            String noteKind,
            JobView job,
            List<PreviousConversation> previousConversations,
            // 코칭 세션 목적(SOMA-719). 목적 없이 시작한 회차·옛 자료는 null 이다.
            String sessionPurpose,
            Integer videoDurationMs) {

        public PracticeView withPrevious(List<PreviousConversation> previous) {
            return new PracticeView(id, rootId, ordinal, videoId, posterKey, posterUrl, stage, closeReason,
                    experienceVersion, situation, characterContext, goal, blockageKind, subBranch, blockageNote,
                    createdAt, analysisStatus, conversationId, conversationStatus, conversationCount, noteId,
                    noteTitle, noteKind, job, previous, sessionPurpose, videoDurationMs);
        }

        public PracticeView withPoster(String url) {
            return new PracticeView(id, rootId, ordinal, videoId, posterKey, url, stage, closeReason,
                    experienceVersion, situation, characterContext, goal, blockageKind, subBranch, blockageNote,
                    createdAt, analysisStatus, conversationId, conversationStatus, conversationCount, noteId,
                    noteTitle, noteKind, job, previousConversations, sessionPurpose, videoDurationMs);
        }
    }

    /**
     * 그 회차의 이전 대화 하나 (practice.coach).
     *
     * <p>새 표는 회차당 대화 하나라 <b>언제나 빈 목록</b>이다. 채워지는 것은 한 연습에 대화가 여럿인 옛 자료를
     * 호환 경로로 읽을 때뿐이다 — 최근 하나가 "대화" 이고 나머지가 여기 온다.
     */
    public record PreviousConversation(UUID id, String status, Instant createdAt) {
    }

    /**
     * 그 회차의 마지막 분석 작업.
     *
     * @param failureReason 실패했거나 다시 기다리게 된 까닭. 값 목록은 응답 {@code PracticeJob.failure_reason} 에 있다. 없으면 {@code null}
     */
    public record JobView(UUID id, String status, String failureReason, int attemptCount) {
    }

    /**
     * 묶음 하나 — {@code rootId} 가 같은 회차들이다. 속성(제목·태그·즐겨찾기·숨김)은 <b>첫 행</b>에 있다.
     *
     * @param title 첫 행의 제목. 없으면 화면이 마지막 회차 노트 제목 → 상황 문장 → "제목 없는 연습" 순으로 채운다
     * @param inProgressPracticeId 닫히지 않은 회차. 없으면 {@code null} — 409 뒤 복귀가 이 한 값으로 끝난다
     * @param practicedCount 묶음에서 노트가 생긴 회차 수(「연습 1회」 기준, SOMA-773). 필터와 무관하게 묶음 전체를
     *                       센다. 옛 자료 묶음은 {@code null}
     */
    public record GroupView(
            UUID rootId,
            String title,
            int ordinalCount,
            Instant lastConversationAt,
            List<String> tags,
            boolean favorite,
            Instant hiddenAt,
            UUID inProgressPracticeId,
            List<PracticeView> practices,
            Integer practicedCount) {

        public GroupView withPractices(List<PracticeView> replaced) {
            return new GroupView(rootId, title, ordinalCount, lastConversationAt, tags, favorite, hiddenAt,
                    inProgressPracticeId, replaced, practicedCount);
        }
    }

    /** 연습한 날 하루(한국 시간)와 그날 한 「연습 1회」의 종류별 횟수(SOMA-773). 셋 가운데 하나는 1 이상이다. */
    public record PracticeDayView(LocalDate day, int coaching, int reading, int challenge) {
    }

    /** 회차의 진행 상태만. 화면이 폴링한다(앱 4초·웹 10초). */
    public record StatusView(String stage, String closeReason, String analysisStatus, JobView job) {
    }

    /** 내부 원문 대신 화면에 필요한 관찰 요약만 전달한다. 두 형식을 이름만 바꿔 혼합하지 않는다. */
    public record AnalysisView(UUID id, String format, String status, ObservationPack observation,
                               VideoRecordSummary videoRecord) { }
}
