package com.acttub.actingapi.content.admin;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 관리자가 보는 세션의 공개 스키마.
 *
 * <p>조회 결과를 응답으로 바로 쓴다. {@code coaching/report/PublicReport}와 {@code content/admissions/Admissions}도 같다.
 *
 * <p>지표 한 벌({@code AdminStats} 와 그 조각 셋)이 여기 있었고 {@code /v2/admin/stats} 와
 * 함께 은퇴했다 (SOMA-462).
 */
public final class AdminMetrics {
    private AdminMetrics() {
    }

    public record AdminTurn(int turnIndex, String role, String text) {
    }

    public record AdminSession(String coachSessionId, OffsetDateTime createdAt, @Schema(nullable = true) String status,
            @Schema(nullable = true) String closeReason, @Schema(nullable = true) String situation,
            @Schema(nullable = true) String characterContext, @Schema(nullable = true) String goal,
            List<AdminTurn> turns, @Schema(nullable = true) String videoUrl,
            @Schema(nullable = true,
                    allowableValues = {"a", "b"},
                    description = "코치 흐름 A/B(SOMA-636). 기록이 없는 예전 대화는 null")
            String coachFlow) {
    }

    public record AdminSessions(List<AdminSession> sessions, int playbackExpiresInSec) {
    }

    /**
     * 자문위원 계정의 코치 대화 한 건(SOMA-622). 사람은 가명(md5(user_id) 앞 8자리)과 자문위원 목록의 이메일
     * 해시로만 내고, 이메일·user id 는 싣지 않는다. 영상은 세션 목록과 같은 1시간
     * 재생 주소다(지워진 영상·서명 실패면 null). ops 는 이 해시로
     * 자기 쪽(비공개 저장소)에서 이름을 붙인다. persona 는 코치 성격 배정(a·b1)이고, 배정 기록이 없으면 null 이다.
     */
    public record AdminAdvisorSession(String coachSessionId, OffsetDateTime createdAt, String actor, String advisorHash,
            @Schema(nullable = true) String persona, @Schema(nullable = true) String status,
            @Schema(nullable = true) String closeReason, @Schema(nullable = true) String situation,
            @Schema(nullable = true) String characterContext, @Schema(nullable = true) String goal,
            List<AdminTurn> turns, @Schema(nullable = true) String videoUrl,
            @Schema(nullable = true,
                    allowableValues = {"a", "b"},
                    description = "코치 흐름 A/B(SOMA-636). 기록이 없는 예전 대화는 null")
            String coachFlow) {
    }

    /** ops 화면 검색용 가명(md5(user_id) 앞 8자리) → 프로필 이름. 이메일·user id 는 싣지 않는다. */
    public record AdminActorName(String actor, String name) {
    }

    public record AdminActorNames(List<AdminActorName> actors) {
    }

    /** 자문위원의 가명과 자문위원 목록의 이메일 해시. 해시의 뜻은 {@link AdminAdvisorSession} 과 같다. */
    public record AdminAdvisorActor(String actor, String advisorHash) {
    }

    public record AdminAdvisorActors(List<AdminAdvisorActor> actors) {
    }

    public record AdminAdvisorSessions(List<AdminAdvisorSession> sessions, int advisorAccounts,
            int playbackExpiresInSec) {
    }

    public record AdminFeedbackItem(
            UUID id,
            @Schema(allowableValues = {"exit_survey", "note_rating", "reading_rating"})
            String kind,
            OffsetDateTime createdAt,
            String actor,
            boolean isTeam,
            @Schema(nullable = true) String body,
            @Schema(nullable = true, allowableValues = {"helpful", "not_helpful", "good", "bad"})
            String rating,
            @Schema(nullable = true, allowableValues = {"answered", "dismissed"})
            String status,
            @Schema(allowableValues = {"coach", "report", "practice_note", "reading"})
            String source,
            @Schema(nullable = true, allowableValues = {"x", "leave", "back"})
            String trigger,
            @Schema(nullable = true) UUID practiceId,
            // 리딩 평가(reading_rating)만 채운다. 대본·대사는 회차 상세(/v2/admin/reading-sessions/{id})에서 읽는다.
            @Schema(nullable = true) UUID readingSessionId,
            @Schema(nullable = true, allowableValues = {"read", "quiz"})
            String readingMode,
            @Schema(nullable = true) Boolean readingRecord) {
    }

    public record AdminFeedbackPage(List<AdminFeedbackItem> items, @Schema(minimum = "1", maximum = "100") int limit,
            boolean hasMore) {
    }

    public record AdminChallengeVideo(UUID id, @Schema(pattern = "^[0-9a-f]{8}$") String actor,
            OffsetDateTime createdAt, @Schema(allowableValues = {"public", "private"}) String visibility,
            @Schema(allowableValues = {"visible", "hidden_by_report"}) String status,
            @Schema(allowableValues = {"team", "member"}) String challengeKind,
            @Schema(pattern = "^[0-9a-f]{8}$") String challengeRef, boolean hasVideo,
            @Schema(minimum = "0", description = "이 참여작이 받은 좋아요 수(팀 계정이 누른 것 포함)") int likes,
            @Schema(minimum = "0", description = "그중 팀 밖 배우가 누른 좋아요 수") int outsideLikes) {
    }

    /**
     * 운영 화면의 챌린지 목록 한 줄. 챌린지는 앱에 공개되는 글이라 대사·작품·인물을 싣는다.
     * 주최자는 원본 user id 대신 가명(md5 앞 8자리)이고, 팀 계정이 연 것인지는 {@code hostIsTeam} 으로만 알린다.
     * 이 응답은 live 운영 조회 전용이다 — 저장본(ops-core)에는 대사를 넣지 않는다.
     */
    public record AdminChallenge(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String line,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String work,
            @Schema(nullable = true) String character,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"team", "member"}) String origin,
            @Schema(nullable = true, pattern = "^[0-9a-f]{8}$") String hostActor,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean hostIsTeam,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int durationDays,
            @Schema(nullable = true, type = "string", format = "date") String featuredOn,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime startsAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) OffsetDateTime endsAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"scheduled", "active", "ended"})
            String state,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"visible", "review", "hidden"})
            String moderation,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int entries,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int publicEntries,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0") int outsideEntries,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0",
                    description = "삭제되지 않은 참여작이 받은 좋아요 수(팀 계정이 누른 것 포함)") int likes,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0",
                    description = "그중 팀 밖 배우가 누른 좋아요 수") int outsideLikes) {
    }

    public record AdminChallengePage(List<AdminChallenge> challenges, @Schema(minimum = "0") int count) {
    }

    public record AdminChallengeVideoPage(List<AdminChallengeVideo> entries, @Schema(minimum = "0") int count) {
    }

    /**
     * 운영 화면의 챌린지 참여작 댓글 한 줄. 댓글은 앱에서 다른 배우에게 보이는 글이라 본문을 싣는다.
     * 작성자·참여작 주인은 가명(md5 앞 8자리)뿐이고 팀 여부는 플래그로만 알린다. 지워진 댓글은 싣지 않는다.
     * live 운영 조회 전용이다 — 저장본(ops-core)에는 본문을 넣지 않는다.
     */
    public record AdminChallengeComment(UUID id, UUID entryId, @Schema(pattern = "^[0-9a-f]{8}$") String entryActor,
            boolean entryIsTeam, @Schema(allowableValues = {"public", "private"}) String entryVisibility,
            @Schema(pattern = "^[0-9a-f]{8}$") String challengeRef, @Schema(pattern = "^[0-9a-f]{8}$") String actor,
            boolean actorIsTeam, String body, @Schema(allowableValues = {"visible", "hidden"}) String status,
            OffsetDateTime createdAt) {
    }

    public record AdminChallengeCommentPage(List<AdminChallengeComment> comments, @Schema(minimum = "0") int count) {
    }

    public record AdminChallengePlayback(String playbackUrl, @Schema(allowableValues = {"600"}) int expiresIn) {
    }

    public record AdminUploadPlayback(String playbackUrl, @Schema(allowableValues = {"600"}) int expiresIn) {
    }

    public record AdminReadingSession(UUID id, @Schema(pattern = "^[0-9a-f]{8}$") String actor, String scriptTitle,
            OffsetDateTime startedAt, @Schema(nullable = true) OffsetDateTime endedAt,
            @Schema(allowableValues = {"in_progress", "completed"}) String status,
            @Schema(allowableValues = {"read", "quiz"}) String mode, @Schema(minimum = "0") int elapsedSeconds,
            @Schema(minimum = "0") int recordingCount) {
    }

    public record AdminReadingSessionPage(List<AdminReadingSession> sessions, @Schema(minimum = "0") int count) {
    }

    public record AdminReadingLine(UUID id, @Schema(minimum = "1") int ordinal,
            @Schema(allowableValues = {"dialogue", "direction", "scene"}) String kind,
            @Schema(nullable = true) String characterName, String text, boolean inRange, boolean isMine) {
    }

    public record AdminReadingRecording(UUID id, UUID lineId, @Schema(minimum = "1") int attemptNo,
            @Schema(minimum = "0") int durationMs, OffsetDateTime createdAt,
            @Schema(allowableValues = {"stt", "none"}) String transcriptSource,
            @Schema(nullable = true) String transcript, @Schema(nullable = true) Boolean matched) {
    }

    public record AdminReadingSessionDetail(AdminReadingSession session, List<AdminReadingLine> lines,
            List<AdminReadingRecording> recordings) {
    }

    public record AdminReadingPlayback(String playbackUrl, @Schema(allowableValues = {"600"}) int expiresIn) {
    }
}
