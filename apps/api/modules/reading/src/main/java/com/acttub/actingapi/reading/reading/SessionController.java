package com.acttub.actingapi.reading.reading;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingSessionCard;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingSessionCreateRequest;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingSession;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingDifferentLine;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingDifferentWord;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingLineResultInput;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingLineResult;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingSessionList;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingSessionProgressCount;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingSessionProgressRequest;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingSessionProgress;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingSessionRangeName;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingSessionRange;
import com.acttub.actingapi.reading.reading.SessionDtos.ReadingSessionRecording;
import com.acttub.actingapi.reading.reading.SessionRatingDtos.ReadingSessionRatingRequest;
import com.acttub.actingapi.reading.reading.SessionRatingDtos.ReadingSessionRating;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.web.ApiValidationException;
import com.acttub.actingapi.platform.web.RequestIdHeader;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 리딩 회차 — 시작·목록·상세·진행 저장·삭제·평가 (reading.cast · reading.session). 전부 보호 기능이고 웹 게스트도 쓴다
 * (게스트의 기능 표 {@code READING}).
 *
 * <p>회차 평가({@code PUT …/rating}, SOMA-661)도 같은 자리다 — 게이트·소유권이 회차 조회와 같아야 하기 때문이다.
 *
 * <p>값의 형태(필수 키·타입·값 목록)는 여기서 보고 422 배열로 답한다. 규칙(내 배역·구간·순번·닫힌 회차)은 서비스가 사유
 * 코드 하나로 답한다.
 */
@Tag(name = "v2-reading")
@RestController
@RequestMapping("/v2/reading")
@Access(AccessLevel.PROTECTED)
class SessionController {
    static final int DEFAULT_CHUNK_LINES = 10;

    private final SessionService sessions;
    private final SessionRatingService ratings;
    private final AccessGate auth;

    /** 말풍선 하나에 담는 대사 수(SOMA-938). 앱 출시 없이 바꾸려고 서버 설정으로 둔다. 1보다 작으면 기본 10. */
    private final int chunkLines;

    SessionController(SessionService sessions, SessionRatingService ratings, AccessGate auth,
            @Value("${READING_CHUNK_LINES:10}") int chunkLines) {
        this.chunkLines = chunkLines >= 1 ? chunkLines : DEFAULT_CHUNK_LINES;
        this.sessions = sessions;
        this.ratings = ratings;
        this.auth = auth;
    }

    @Operation(description = """
                    내 배역·방식·구간·넘김·녹음을 정해 회차를 시작한다. 같은 대본의 진행 중 회차는 그대로 남는다(여럿일 수
                    있다). 같은 request_id 가 다시 오면 먼저 만든 회차를 200 으로 돌려주고, 속성이 다르면
                    422 request_fingerprint_mismatch. 내 배역이 없거나 그 대본의 배역이 아니면 422 invalid_characters,
                    구간의 줄이 그 대본의 대사 줄이 아니면 422 invalid_line, 시작 줄이 끝 줄 뒤이거나 구간 안에 내 대사가
                    없으면 422 empty_range, 이 대본의 회차가 이미 1,000개면 422 session_limit. current_line_id 는 구간의 첫
                    대사 줄이다.""")
    @ApiResponse(responseCode = "201", description = "Successful Response")
    @ApiResponse(responseCode = "200", description = "같은 요청의 재전송 — 먼저 만든 회차")
    @PostMapping("/scripts/{script_id}/sessions")
    ResponseEntity<ReadingSession> startReadingSession(
            @PathVariable("script_id") UUID scriptId,
            @Parameter(description = "본문의 request_id 와 같은 값. 실으면 같아야 하고 다르면 422 다")
            @RequestHeader(name = RequestIdHeader.NAME, required = false) String requestIdHeader,
            @Valid @RequestBody ReadingSessionCreateRequest body,
            HttpServletRequest request) {
        UUID userId = auth.gatedUser(request).id();
        RequestIdHeader.requireMatching(requestIdHeader, body.requestId());
        SessionPlan plan = new SessionPlan(
                body.myCharacterIds(), body.mode().name(), body.startLineId(), body.endLineId(),
                body.advance().name(), body.record());
        SessionService.Started started = sessions.start(userId, scriptId, body.requestId(), plan);
        return ResponseEntity.status(started.created() ? 201 : 200)
                .body(detail(started.session(), ratings.mine(userId, started.session().card().id())));
    }

    @Operation(description = "그 대본의 회차를 최근순으로. 없는 대본과 남의 대본은 같은 404 script_not_found 다.")
    @GetMapping("/scripts/{script_id}/sessions")
    ReadingSessionList listReadingSessions(@PathVariable("script_id") UUID scriptId, HttpServletRequest request) {
        return new ReadingSessionList(sessions.list(auth.gatedUser(request).id(), scriptId).stream()
                .map(SessionController::card)
                .toList());
    }

    @Operation(description = """
                    없는 것과 남의 것은 같은 404 session_not_found 다. my_rating 은 이 사람이 이 회차에 남긴 평가이고
                    없으면 null 이다.""")
    @GetMapping("/sessions/{session_id}")
    ReadingSession getReadingSession(@PathVariable("session_id") UUID sessionId, HttpServletRequest request) {
        UUID userId = auth.gatedUser(request).id();
        return detail(sessions.find(userId, sessionId), ratings.mine(userId, sessionId));
    }

    @Operation(description = """
                    회차에 "좋았어요(good)·아쉬웠어요(bad)" 와 한 줄(선택)을 남긴다. 회차 하나에 한 행이고 다시 보내면
                    덮어쓴다 — comment 를 빼면 한 줄도 비운다. 한 줄은 앞뒤 공백을 걷은 1~100자이고 넘으면 422
                    comment_too_long 이다. 진행 중 회차도 받고, 평가는 회차 상태를 바꾸지 않는다.

                    같은 request_id·같은 본문의 재전송은 200 같은 응답이고, 같은 id 에 다른 본문이면 422
                    request_fingerprint_mismatch 다. 없는 회차·남의 회차는 같은 404 session_not_found 다(회차 조회와
                    같다).""")
    @PutMapping("/sessions/{session_id}/rating")
    ReadingSessionRating rateReadingSession(
            @PathVariable("session_id") UUID sessionId,
            @Valid @RequestBody ReadingSessionRatingRequest body,
            HttpServletRequest request) {
        return ReadingSessionRating.of(ratings.rate(
                auth.gatedUser(request).id(), sessionId, body.requestId(), body.rating(), body.comment()));
    }

    @Operation(description = """
                    진행 위치·흐른 시간·줄 결과를 저장한다. progress_seq 가 저장된 값보다 클 때만 반영하고, 작거나 같으면
                    무시하고 200 으로 현재 값을 돌려준다. 위치와 줄 결과는 구간 안 대사 줄만 받는다(아니면 422 invalid_line).
                    시간은 줄지 않는다. complete=true 면 completed 가 되고 ended_at 이 찍히며 current_line_id 는 null 이다.
                    completed 회차에는 409 session_closed. 줄 결과에 said 를 실으면 서버가 원문과 비교해 outcome·misses 를
                    정한다(통과 passed·0, 미달 unmatched·1, 무발화·1,000자 초과는 남기지 않음). said 가 없으면 outcome·misses 가
                    필수다. different_lines 는 원문과 다르게 말한 대사의 현재 값이다.""")
    @PatchMapping("/sessions/{session_id}/progress")
    ReadingSessionProgress saveReadingProgress(
            @PathVariable("session_id") UUID sessionId,
            @Valid @RequestBody ReadingSessionProgressRequest body,
            HttpServletRequest request) {
        UUID userId = auth.gatedUser(request).id();
        List<LineReport> results = new ArrayList<>();
        List<ReadingLineResultInput> inputs = body.lineResults() == null ? List.of() : body.lineResults();
        for (int index = 0; index < inputs.size(); index++) {
            results.add(report(inputs.get(index), index));
        }
        SessionViews.ProgressView progress = sessions.saveProgress(userId, sessionId, new ProgressChange(
                body.progressSeq(),
                body.currentLineId(),
                body.elapsedSeconds(),
                results,
                Boolean.TRUE.equals(body.complete())));
        return new ReadingSessionProgress(
                progress.currentLineId(), progress.elapsedSeconds(), progress.progressSeq(), progress.status(),
                differentLines(progress.differentLines()));
    }

    private static LineReport report(ReadingLineResultInput input, int index) {
        if (input.said() != null) {
            return new LineReport.Said(input.lineId(), input.said());
        }
        String missing = input.outcome() == null ? "outcome" : input.misses() == null ? "misses" : null;
        if (missing != null) {
            Map<String, Object> given = new LinkedHashMap<>();
            given.put("line_id", input.lineId().toString());
            if (input.outcome() != null) {
                given.put("outcome", input.outcome().name());
            }
            if (input.misses() != null) {
                given.put("misses", input.misses());
            }
            throw ApiValidationException.missing(List.of("body", "line_results", index, missing), given);
        }
        return new LineReport.Reported(input.lineId(), input.outcome().name(), input.misses());
    }

    private static List<ReadingDifferentLine> differentLines(List<DifferentLine> lines) {
        return lines.stream()
                .map(line -> new ReadingDifferentLine(line.lineId(), line.dialogueNo(), line.said(), line.words().stream()
                        .map(word -> new ReadingDifferentWord(word.text(), word.differs()))
                        .toList()))
                .toList();
    }

    @Operation(description = "회차와 그 녹음(파일 포함)을 지운다. 암기 상태는 남는다. 없는 것과 남의 것은 같은 404 다.")
    @ApiResponse(responseCode = "204", description = "Successful Response")
    @DeleteMapping("/sessions/{session_id}")
    ResponseEntity<Void> deleteReadingSession(@PathVariable("session_id") UUID sessionId, HttpServletRequest request) {
        sessions.delete(auth.gatedUser(request).id(), sessionId);
        return ResponseEntity.noContent().build();
    }

    private static ReadingSessionCard card(SessionViews.SessionCardView card) {
        return new ReadingSessionCard(
                card.id(),
                card.ordinal(),
                card.status(),
                card.myCharacterIds(),
                card.myCharacterNames(),
                new ReadingSessionRange(card.startDialogueNo(), card.endDialogueNo()),
                rangeName(card),
                progress(card),
                card.myDialogueCount(),
                card.recordedLineCount(),
                card.elapsedSeconds(),
                card.startedAt(),
                card.endedAt());
    }

    private static ReadingSessionRangeName rangeName(SessionViews.SessionCardView card) {
        var name = card.rangeName();
        return new ReadingSessionRangeName(name.kind(), name.sceneNo(), name.sceneTitle(), name.start(), name.end());
    }

    private static ReadingSessionProgressCount progress(SessionViews.SessionCardView card) {
        return card.progress() == null ? null : new ReadingSessionProgressCount(card.progress().done(), card.progress().total());
    }

    private ReadingSession detail(SessionViews.SessionDetailView view, SessionRatingService.Rating rating) {
        SessionViews.SessionCardView card = view.card();
        return new ReadingSession(
                card.id(),
                card.ordinal(),
                card.status(),
                card.myCharacterIds(),
                card.myCharacterNames(),
                new ReadingSessionRange(card.startDialogueNo(), card.endDialogueNo()),
                rangeName(card),
                progress(card),
                card.myDialogueCount(),
                card.recordedLineCount(),
                card.elapsedSeconds(),
                card.startedAt(),
                card.endedAt(),
                view.scriptId(),
                view.mode(),
                view.advance(),
                view.record(),
                view.startLineId(),
                view.endLineId(),
                view.currentLineId(),
                view.progressSeq(),
                view.lineResults().stream()
                        .map(result -> new ReadingLineResult(result.lineId(), result.outcome(), result.misses()))
                        .toList(),
                view.recordings().stream()
                        .map(recording -> new ReadingSessionRecording(
                                recording.id(), recording.lineId(), recording.attemptNo(), recording.durationMs(),
                                recording.contentType(), recording.byteSize(), recording.transcript(),
                                recording.transcriptSource(), recording.matched(), recording.playbackUrl(),
                                recording.playbackExpiresAt()))
                        .toList(),
                differentLines(view.differentLines()),
                ReadingSessionRating.of(rating),
                chunkLines);
    }
}
