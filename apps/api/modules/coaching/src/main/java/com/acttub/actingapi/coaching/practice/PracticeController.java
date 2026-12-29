package com.acttub.actingapi.coaching.practice;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.coaching.practice.PracticeDtos.PracticeAnalyzeRequest;
import com.acttub.actingapi.coaching.practice.PracticeDtos.PracticeBlockage;
import com.acttub.actingapi.coaching.practice.PracticeDtos.PracticeContinueRequest;
import com.acttub.actingapi.coaching.practice.PracticeDtos.PracticeCreateRequest;
import com.acttub.actingapi.coaching.practice.PracticeDtos.PracticeGroupList;
import com.acttub.actingapi.coaching.practice.PracticeDtos.PracticeGroupPatch;
import com.acttub.actingapi.coaching.practice.PracticeDtos.PracticeGroup;
import com.acttub.actingapi.coaching.practice.PracticeDtos.PracticeDays;
import com.acttub.actingapi.coaching.practice.PracticeDtos.Practice;
import com.acttub.actingapi.coaching.practice.PracticeDtos.PracticeScene;
import com.acttub.actingapi.coaching.practice.PracticeDtos.PracticeStatus;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import com.acttub.actingapi.platform.web.ApiValidationException;
import com.acttub.actingapi.platform.web.RequestIdHeader;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 연습 회차·묶음 (practice.start, practice.resume, practice.analyze, practice.library). 전부 보호 기능이고 웹
 * 게스트도 쓴다(기능 표 {@code PRACTICE}, 문서 셋).
 *
 * <p>값의 모양(필수·길이·막힘 조합·필터 이름)은 여기서 422 <b>배열</b>로, 규칙(영상 상태·진행 중 회차·하루 한도)은
 * 서비스가 사유 코드 하나로 답한다(CONTRACT §6-2).
 */
@Tag(name = "v2-practices")
@RestController
@RequestMapping("/v2/practices")
@Access(AccessLevel.PROTECTED)
class PracticeController {
    private final PracticeService practices;
    private final AccessGate auth;
    /** 코칭 탭 진행 표시(SOMA-810). 꺼져 있으면 회차·묶음 응답이 예전과 같은 바이트다. */
    private final boolean coachingProgress;

    PracticeController(PracticeService practices, AccessGate auth,
            @Value("${ACTTUB_COACHING_TAB_PROGRESS_ENABLED:false}") boolean coachingProgress) {
        this.practices = practices;
        this.auth = auth;
        this.coachingProgress = coachingProgress;
    }

    private static final Set<String> FILTERS = Set.of("all", "favorite", "recent30", "hidden");

    @Operation(operationId = "analysis", summary = "Get Practice Analysis")
    @ApiResponse(responseCode = "200", description = "Public analysis summary")
    @GetMapping("/{practice_id}/analysis")
    PracticeDtos.PracticeAnalysis analysis(@PathVariable("practice_id") UUID practiceId, HttpServletRequest request) {
        return PracticeDtos.PracticeAnalysis.of(practices.analysis(auth.gatedUser(request).id(), practiceId));
    }

    @Operation(description = """
                    보관함의 영상으로 새 묶음의 첫 회차를 만든다 — 회차 하나와 분석 작업 하나가 한 트랜잭션이다.
                    상황·인물·목표와 막힘은 모두 선택이고 시작 뒤에는 바꾸지 않는다. 제목(선택, 200자)을 적으면 앞뒤
                    공백을 떼어 묶음 제목이 되고 공백뿐이면 없는 것이다 — 뒤에 바꾸는 길은 묶음 속성 수정이다. 영상이 없거나 남의 것이거나
                    파일이 파기됐으면 422 video_not_ready, 게스트가 하루 한도를 넘기면 429
                    guest_daily_analysis_limit, 같은 요청 id 에 다른 본문이면 422 request_fingerprint_mismatch 다.""")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Practice startPractice(
            @Valid @RequestBody PracticeCreateRequest body,
            @RequestHeader(name = "X-Request-Id", required = false) String requestIdHeader,
            HttpServletRequest request) {
        RequestIdHeader.requireMatching(requestIdHeader, body.requestId());
        requireBlockagePair(body.blockage());
        AuthenticatedUser user = auth.gatedUser(request);
        if (body.readingSessionId() != null) {
            return Practice.of(
                    practices.startFromReading(user.id(), body.requestId(), body.readingSessionId()), coachingProgress);
        }
        return Practice.of(practices.start(
                user.id(), user.guest(),
                draft(body.requestId(), body.videoId(), body.scene(), body.blockage(), body.title(), body.sessionPurpose(),
                        body.faceMosaic(), body.purgeVideoAfterCoaching())), coachingProgress);
    }

    @Operation(description = """
                    같은 묶음의 다음 회차. 영상을 보내지 않으면 이어받을 회차의 영상을 그대로 쓴다(그 영상이 파기됐으면
                    422 video_not_ready 이고 새 영상으로는 된다). 묶음에 닫히지 않은 회차가 있으면 409
                    practice_in_progress 이고, 그 회차 id 는 묶음 조회의 in_progress_practice_id 로 얻는다.""")
    @PostMapping("/{practice_id}/continue")
    @ResponseStatus(HttpStatus.CREATED)
    Practice continuePractice(
            @PathVariable("practice_id") UUID practiceId,
            @Valid @RequestBody PracticeContinueRequest body,
            @RequestHeader(name = "X-Request-Id", required = false) String requestIdHeader,
            HttpServletRequest request) {
        RequestIdHeader.requireMatching(requestIdHeader, body.requestId());
        requireBlockagePair(body.blockage());
        AuthenticatedUser user = auth.gatedUser(request);
        return Practice.of(practices.continueGroup(
                user.id(), user.guest(), practiceId,
                draft(body.requestId(), body.videoId(), body.scene(), body.blockage(), null, null, body.faceMosaic(),
                        body.purgeVideoAfterCoaching())), coachingProgress);
    }

    @Operation(description = """
                    실패로 닫힌 회차의 분석을 다시 건다 — 새 작업과 함께 analyzing 으로 돌아간다. 묶음에 다른 진행 중
                    회차가 있으면 409 practice_in_progress 이고, 아직 실패하지 않은 회차면 409 analysis_not_failed,
                    영상 파일이 파기됐으면 422 video_not_ready 다. 게스트의 하루 한도를 한 번 쓰고(429
                    guest_daily_analysis_limit), 무료 코칭 한도도 한 번 쓴다(429 free_daily_coaching_limit). 실패한 회차는
                    세지 않으므로 오늘 다른 회차로 한도를 다 쓰지 않았으면 된다.""")
    @PostMapping("/{practice_id}/analyze")
    @ResponseStatus(HttpStatus.CREATED)
    Practice retryPracticeAnalysis(
            @PathVariable("practice_id") UUID practiceId,
            @Valid @RequestBody PracticeAnalyzeRequest body,
            @RequestHeader(name = "X-Request-Id", required = false) String requestIdHeader,
            HttpServletRequest request) {
        RequestIdHeader.requireMatching(requestIdHeader, body.requestId());
        AuthenticatedUser user = auth.gatedUser(request);
        return Practice.of(
                practices.retryAnalysis(user.id(), user.guest(), practiceId, body.requestId()), coachingProgress);
    }

    @Operation(description = """
                    연습 기록 — 묶음 단위다. hidden은 숨긴 묶음만, all·favorite·recent30은 숨기지 않은 묶음만 준다.
                    옛 앱에서 숨긴 회차는 어느 목록에도 나오지 않는다. 묶음마다 회차 요약과 진행 중 회차 id가 함께 온다.""")
    @GetMapping
    PracticeGroupList listPracticeGroups(
            @RequestParam(name = "filter", required = false, defaultValue = "all") String filter,
            HttpServletRequest request) {
        if (!FILTERS.contains(filter)) {
            throw ApiValidationException.valueError(
                    List.of("query", "filter"), "Value error, filter must be all, favorite, recent30 or hidden", filter);
        }
        return new PracticeGroupList(practices.groups(auth.gatedUser(request).id(), filter).stream()
                .map(group -> PracticeGroup.of(group, coachingProgress))
                .toList());
    }

    @Operation(description = """
                    연습한 날짜(한국 시간 YYYY-MM-DD, 오래된 순). 노트가 생긴 코칭 회차·끝까지 읽은 리딩 회차·올린 참여작을 \
                    센다. 숨긴 기록도 센다. `counts` 는 같은 날들의 종류별 횟수다. 홈의 연속일·주간 원·누적 연습일과 프로필의 \
                    이번 달 연습이 쓴다(SOMA-1003).""")
    @GetMapping("/days")
    PracticeDays listPracticeDays(HttpServletRequest request) {
        return PracticeDays.of(practices.practiceDays(auth.gatedUser(request).id()));
    }

    @Operation(description = "회차 하나 — 장면·막힘과 분석·대화·노트의 현재 상태. 없는 것과 남의 것은 같은 404 practice_not_found.")
    @GetMapping("/{practice_id}")
    Practice getPractice(@PathVariable("practice_id") UUID practiceId, HttpServletRequest request) {
        return Practice.of(practices.find(auth.gatedUser(request).id(), practiceId), coachingProgress);
    }

    @Operation(description = "폴링이 읽는 것 — 회차의 진행(stage)과 작업 상태·실패 분류, 관찰 기록의 상태. 앱은 4초, 웹은 10초 간격이다.")
    @GetMapping("/{practice_id}/status")
    PracticeStatus getPracticeStatus(@PathVariable("practice_id") UUID practiceId, HttpServletRequest request) {
        return PracticeStatus.of(practices.status(auth.gatedUser(request).id(), practiceId));
    }

    @Operation(description = """
                    "그만두기" — 작업을 failed/cancelled 로 닫고 lease 를 지워 늦은 완료와 재큐를 막는다. 회차는 closed 다.
                    화면을 떠나는 것은 취소가 아니다. 이미 끝난 분석에는 409 analysis_already_finished.""")
    @PostMapping("/{practice_id}/cancel")
    PracticeStatus cancelPracticeAnalysis(@PathVariable("practice_id") UUID practiceId, HttpServletRequest request) {
        return PracticeStatus.of(practices.cancel(auth.gatedUser(request).id(), practiceId));
    }

    @Operation(description = """
                    묶음 하나 — 모양은 목록의 한 묶음과 같다. 목록과 달리 숨긴 묶음도 준다. 없는 것과 남의 것, 첫 회차 id 가 아닌 것은
                    같은 404 practice_not_found.""")
    @GetMapping("/{root_id}/group")
    PracticeGroup getPracticeGroup(@PathVariable("root_id") UUID rootId, HttpServletRequest request) {
        return PracticeGroup.of(practices.group(auth.gatedUser(request).id(), rootId), coachingProgress);
    }

    @Operation(description = """
                    묶음 속성 — 즐겨찾기·숨김·제목. 보낸 것만 바꾼다. 숨김은 묶음 전체이고(개별 회차 숨김은 없다) 노트·대화·
                    기억은 지우지 않으며 영상은 보관함에 남는다.""")
    @PatchMapping("/{root_id}/group")
    PracticeGroup updatePracticeGroup(
            @PathVariable("root_id") UUID rootId,
            @Valid @RequestBody PracticeGroupPatch body,
            HttpServletRequest request) {
        return PracticeGroup.of(practices.updateGroup(
                auth.gatedUser(request).id(), rootId, body.favorite(), body.hidden(), body.title()), coachingProgress);
    }

    @Operation(description = """
                    연습 삭제(SOMA-985) — 묶음 전체를 배우에게서 지운다. 되돌릴 수 없고 숨김과 다르다. 회차·노트·대화는 사람과
                    끊어 남기고, 배우가 쓴 일지·노트 평가의 한 줄은 지우며, 그 묶음에서 나온 기억을 지운다. 다른 묶음·챌린지
                    참여작이 쓰지 않는 영상은 보관함에서 빠지고, 「영상·녹음 보관·활용」 현재 판에 동의했으면 지운 날부터 3년 남고
                    아니면 파일을 파기한다. 지운 회차도 그날 쓴 무료 코칭 횟수에 든다. 없거나 남의 것이거나 이미 지웠으면 404
                    practice_not_found, 게스트는 403 member_only.""")
    @DeleteMapping("/{root_id}/group")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deletePracticeGroup(@PathVariable("root_id") UUID rootId, HttpServletRequest request) {
        AuthenticatedUser user = auth.gatedUser(request);
        practices.deleteGroup(user.id(), user.guest(), rootId);
    }

    private static PracticeService.Draft draft(
            UUID requestId, UUID videoId, PracticeScene scene, PracticeBlockage blockage, String title, String sessionPurpose,
            Boolean faceMosaic, Boolean purgeVideo) {
        return new PracticeService.Draft(
                requestId,
                videoId,
                scene == null ? null : scene.situation(),
                scene == null ? null : scene.character(),
                scene == null ? null : scene.goal(),
                blockage == null ? null : blockage.category(),
                blockage == null ? null : blockage.detail(),
                blockage == null ? null : blockage.note(),
                title,
                sessionPurpose,
                faceMosaic,
                purgeVideo);
    }

    /** 막힘의 큰 갈래와 세부는 조합이 맞아야 한다 — DB 가 거부할 값을 먼저 422 배열로 답한다. */
    private static void requireBlockagePair(PracticeBlockage blockage) {
        if (blockage == null) {
            return;
        }
        String category = blockage.category();
        String detail = blockage.detail();
        if (category != null && !BlockageBranch.KINDS.contains(category)) {
            throw ApiValidationException.valueError(
                    List.of("body", "blockage", "category"),
                    "Value error, category must be one of " + String.join(", ", BlockageBranch.KINDS),
                    category);
        }
        if (detail != null && !BlockageBranch.SUB_BRANCHES.contains(detail)) {
            throw ApiValidationException.valueError(
                    List.of("body", "blockage", "detail"),
                    "Value error, detail must be one of " + String.join(", ", BlockageBranch.SUB_BRANCHES),
                    detail);
        }
        if (!BlockageBranch.pairs(category, detail)) {
            throw ApiValidationException.valueError(
                    List.of("body", "blockage", "detail"),
                    "Value error, detail does not belong to category " + category,
                    detail);
        }
    }
}
