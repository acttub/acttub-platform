package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.platform.observability.LlmStep;
import com.acttub.actingapi.platform.observability.LlmTokens;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.platform.web.OutputLanguage;
import com.acttub.actingapi.reading.reading.CocreateRules.Experience;
import com.acttub.actingapi.reading.reading.ScriptCocreateService.Request;
import com.acttub.actingapi.reading.reading.ScriptCocreateService.Revision;
import com.acttub.actingapi.reading.reading.ScriptCocreateService.View;
import com.acttub.actingapi.reading.reading.ScriptCocreationJpaRepository.Row;
import com.acttub.actingapi.reading.reading.ScriptViews.ScriptView;
import com.acttub.actingapi.support.MutableClock;
import com.acttub.actingapi.support.RecordingLlmTelemetry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 찍을 대사 같이 만들기 — 2026-10-19 인계본 회귀 테스트(test_server.py)의 서버 동작을 메모리 저장소와 가짜 모델로 옮겼다.
 * 모델 호출 수·횟수 차감·원본 유지를 본다.
 */
class ScriptCocreateServiceTest {

    static final ObjectMapper MAPPER = new ObjectMapper();
    static final String LINE = "가".repeat(25);
    static final UUID USER = UUID.randomUUID();

    MemoryRepository repo;
    FakeModel model;
    RecordingLlmTelemetry telemetry;
    ScriptService scripts;
    MutableClock clock;
    ScriptCocreateService service;
    /** 결제 판정(ScriptPlan)이 이 사람에게 무료 한도를 거는가. 테스트 중에 바꿔 Pro 전환을 흉내 낸다. */
    boolean free;

    @BeforeEach
    void setUp() {
        repo = new MemoryRepository();
        model = new FakeModel();
        telemetry = new RecordingLlmTelemetry();
        scripts = mock(ScriptService.class);
        clock = new MutableClock(Instant.parse("2026-10-22T03:00:00Z"));
        free = false;
        service = new ScriptCocreateService(repo, model, scripts, MAPPER, telemetry, clock, n -> 0, userId -> free);
    }

    /** 오늘(한국 날짜) 이미 만든 대본 {@code count}개. */
    void madeToday(int count) {
        for (int i = 0; i < count; i++) {
            repo.pending(UUID.randomUUID(), clock.instant().minusSeconds(60));
        }
    }

    static Request request(int count, int minutes) {
        return new Request(Experience.BEGINNER, 24, "female", "hobby", "서운함", "오랜만의 재회", "끝까지 말을 돌리면 좋겠어요",
                count, minutes);
    }

    /** 배역 {@code count}명, 대사 {@code dialogue}줄 번갈아. 내 배역은 지수. */
    static String script(int count, int dialogue) {
        return script(count, dialogue, LINE, "지수", "f");
    }

    static String script(int count, int dialogue, String line, String mine, String gender) {
        ObjectNode node = MAPPER.createObjectNode();
        node.putObject("design").put("relation", "오래된 친구, 반말").put("incident", "생일을 잊었다").put("prop", "영수증")
                .put("my_objective", "사과를 받는다").put("other_reason", "자존심").put("turn_action", "영수증을 내민다")
                .put("ending_type", "떠난다").putArray("tactics").add("묻기");
        node.put("title", "잊어버린 생일");
        node.put("scene", "옥상, 밤");
        String[] names = {mine, "민호", "서연", "태오"};
        ArrayNode characters = node.putArray("characters");
        for (int i = 0; i < count; i++) {
            characters.addObject().put("name", names[i]).put("gender", i == 0 ? gender : "M").put("age_band", "young")
                    .put("mine", i == 0);
        }
        ArrayNode lines = node.putArray("lines");
        lines.addObject().put("kind", "scene").putNull("character").put("text", "옥상, 밤");
        for (int i = 0; i < dialogue; i++) {
            lines.addObject().put("kind", "dialogue").put("character", names[count == 1 ? 0 : i % count]).put("text", line);
        }
        return node.toString();
    }

    @Test
    @DisplayName("SOMA-1033 영어 기기 요청은 영어 지시문으로 만들고, 고른 게 없으면 영어 칩에서 고르며, 수정도 저장된 언어(영어)로 한다")
    void englishRequestsWriteEnglishScripts() {
        String line = "a".repeat(70);
        model.replies.add(p -> script(1, 12, line, "Mia", "f"));
        Request english = new Request(Experience.BEGINNER, 24, "female", "hobby", "Not sure", "Anything works", null, 1, 1);
        View[] made = new View[1];

        OutputLanguage.runAs(java.util.Locale.ENGLISH, () -> made[0] = service.generate(USER, UUID.randomUUID(), english));

        String prompt = model.prompts.getFirst();
        assertThat(prompt).startsWith("You are a writer who creates one-person monologues")
                .contains("20s female", "Excitement", "Breakup", "Enjoys acting as a hobby", "Extra direction: None",
                        "Write about 12 monologue lines", "40~80 characters", "\"name\":\"Name\"")
                .doesNotContainPattern("[가-힣]").doesNotContain("{my_lines}", "{actor}", "{length_rules}");
        assertThat(made[0].estimatedSeconds()).isEqualTo(60);
        assertThat(made[0].emotion()).isEqualTo("Excitement");
        assertThat(repo.rows.values()).singleElement().matches(r -> r.conditions().contains("\"language\":\"en\""));

        // 수정 요청에는 언어 헤더가 없어도(한국어 기본) 만들 때 저장한 언어를 따른다.
        model.replies.add(p -> script(1, 12, line, "Mia", "f"));
        service.revise(USER, made[0].id(), new Revision(1, "Make the last line calmer", null, null));
        assertThat(model.prompts.getLast()).startsWith("You are a writer revising a 1-person practice scene")
                .contains("Make the last line calmer", "about 12 monologue lines");
    }

    @Test
    @DisplayName("SOMA-1033 한국어 요청은 예전과 같다 — 「잘 모르겠어요」면 한국어 감정에서 고르고 언어 표시는 저장하지 않는다")
    void koreanRequestsStayKorean() {
        model.replies.add(p -> script(1, 12));
        Request any = new Request(Experience.BEGINNER, 24, "female", "hobby", "잘 모르겠어요", "아무거나 좋아요", null, 1, 1);

        View view = service.generate(USER, UUID.randomUUID(), any);

        assertThat(model.prompts.getFirst()).startsWith("너는 배우 연습용 1인 독백을").contains("설렘", "이별", "추가로 원하는 방향: 없음");
        assertThat(view.emotion()).isEqualTo("설렘");
        assertThat(repo.rows.values()).singleElement().matches(r -> !r.conditions().contains("language"));
    }

    @Test
    @DisplayName("1분 독백을 한 번에 만든다 — 프롬프트는 독백판이고 조건이 채워지며, 결과는 첫 버전·무료 수정 3회다")
    void generatesAMonologue() {
        model.replies.add(p -> script(1, 12));

        View view = service.generate(USER, UUID.randomUUID(), request(1, 1));

        assertThat(view.created()).isTrue();
        assertThat(view.version()).isEqualTo(1);
        assertThat(view.characterCount()).isEqualTo(1);
        assertThat(view.estimatedSeconds()).isEqualTo(60);
        assertThat(view.revisionsLeft()).isEqualTo(3);
        assertThat(view.script().characters()).singleElement().matches(r -> r.mine() && "f".equals(r.gender()));
        String prompt = model.prompts.getFirst();
        assertThat(prompt).startsWith("너는 배우 연습용 1인 독백을").contains("20대 여성", "서운함", "오랜만의 재회",
                "끝까지 말을 돌리면 좋겠어요", "독백 대사 12줄", "15~28자").doesNotContain("{my_lines}", "{actor}", "{length_rules}");
        assertThat(model.tokens.getFirst()).isEqualTo(8192);
        assertThat(repo.rows.values()).singleElement().matches(r -> r.ready() && r.model().equals("fake"));
    }

    @Test
    @DisplayName("2~4인 장면은 인계본 생성 프롬프트를 쓰고, 성별은 소문자로 읽는다")
    void generatesAMultiCastScene() {
        model.replies.add(p -> script(3, 12));

        View view = service.generate(USER, UUID.randomUUID(), request(3, 1));

        assertThat(model.prompts.getFirst()).startsWith("너는 배우 연습용 3인 장면을").contains("\"mine\":false");
        assertThat(view.script().characters()).extracting(c -> c.gender()).containsExactly("f", "m", "m");
    }

    @Test
    @DisplayName("같은 요청 id 는 모델을 다시 부르지 않고 먼저 만든 것을 준다 — 만드는 중이면 409")
    void replaysTheSameRequest() {
        model.replies.add(p -> script(1, 12));
        UUID requestId = UUID.randomUUID();
        View first = service.generate(USER, requestId, request(1, 1));

        View again = service.generate(USER, requestId, request(1, 1));

        assertThat(again.created()).isFalse();
        assertThat(again.id()).isEqualTo(first.id());
        assertThat(model.prompts).hasSize(1);

        UUID pending = UUID.randomUUID();
        repo.pending(pending, clock.instant());
        assertThatThrownBy(() -> service.generate(USER, pending, request(1, 1)))
                .isInstanceOf(ApiException.class).hasMessage("sample_script_in_progress");
    }

    @Test
    @DisplayName("오래 멈춘 만드는 중 줄은 실패로 돌리고 다시 만든다")
    void staleRequestIsRetried() {
        UUID requestId = UUID.randomUUID();
        repo.pending(requestId, clock.instant().minus(Duration.ofMinutes(10)));
        model.replies.add(p -> script(1, 12));

        assertThat(service.generate(USER, requestId, request(1, 1)).created()).isTrue();
        assertThat(repo.rows).hasSize(1);
    }

    @Test
    @DisplayName("잘못된 배역 수·분량과 하루 상한은 모델을 부르지 않는다")
    void rejectsBeforeCallingTheModel() {
        assertThatThrownBy(() -> service.generate(USER, UUID.randomUUID(), request(5, 1))).hasMessage("sample_script_invalid_options");
        assertThatThrownBy(() -> service.generate(USER, UUID.randomUUID(), request(1, 2))).hasMessage("sample_script_invalid_options");
        madeToday(20);
        assertThatThrownBy(() -> service.generate(USER, UUID.randomUUID(), request(1, 1)))
                .isInstanceOf(ApiException.class).hasMessage("sample_script_daily_limit");
        assertThat(model.prompts).isEmpty();
    }

    @Test
    @DisplayName("요청하는 사이 닫힌 계정은 403 account_deactivated 이고 모델을 부르지 않는다")
    void closedAccountDoesNotCallTheModel() {
        repo.closed = true;

        assertThatThrownBy(() -> service.generate(USER, UUID.randomUUID(), request(1, 1)))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).status()).isEqualTo(403))
                .hasMessage("account_deactivated");
        assertThat(model.prompts).isEmpty();
    }

    @Test
    @DisplayName("무료 한도가 걸리는 회원은 하루 3개째까지 만들고 4개째는 429 free_sample_script_daily_limit 이며 모델을 부르지 않는다")
    void freeMemberMakesThreeADay() {
        free = true;
        madeToday(2);
        model.replies.add(p -> script(1, 12));

        assertThat(service.generate(USER, UUID.randomUUID(), request(1, 1)).created()).isTrue();
        int calls = model.prompts.size();

        assertThatThrownBy(() -> service.generate(USER, UUID.randomUUID(), request(1, 1)))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).status()).isEqualTo(429))
                .hasMessage("free_sample_script_daily_limit");
        assertThat(model.prompts).hasSize(calls);
    }

    @Test
    @DisplayName("Pro(무료 한도가 걸리지 않는 회원)는 하루 20개째까지 만들고 21개째는 429 sample_script_daily_limit")
    void proMemberMakesTwentyADay() {
        madeToday(19);
        model.replies.add(p -> script(1, 12));

        assertThat(service.generate(USER, UUID.randomUUID(), request(1, 1)).created()).isTrue();
        assertThatThrownBy(() -> service.generate(USER, UUID.randomUUID(), request(1, 1)))
                .isInstanceOf(ApiException.class).hasMessage("sample_script_daily_limit");
    }

    @Test
    @DisplayName("SOMA-1412 응답의 오늘 남은 수는 방금 만든 것까지 센다 — 무료는 2·1·0, 재전송·조회·수정·되돌리기도 지금 값이고 실패한 만들기는 세지 않는다")
    void viewsCarryWhatIsLeftToday() {
        free = true;
        UUID requestId = UUID.randomUUID();
        model.replies.add(p -> script(1, 12));
        View first = service.generate(USER, requestId, request(1, 1));
        assertThat(first.dailyLeft()).isEqualTo(2);
        assertThat(first.freeLimited()).isTrue();

        for (int i = 0; i < 2; i++) {
            model.replies.add(p -> {
                throw new IllegalStateException("SAFETY");
            });
        }
        assertThatThrownBy(() -> service.generate(USER, UUID.randomUUID(), request(1, 1))).hasMessage("sample_script_failed");
        assertThat(service.find(USER, first.id()).dailyLeft()).isEqualTo(2);

        for (int left : new int[] {1, 0}) {
            model.replies.add(p -> script(1, 12));
            assertThat(service.generate(USER, UUID.randomUUID(), request(1, 1)).dailyLeft()).isEqualTo(left);
        }

        assertThat(service.generate(USER, requestId, request(1, 1)).dailyLeft()).isZero();
        assertThat(service.find(USER, first.id()).dailyLeft()).isZero();
        model.replies.add(p -> script(1, 12));
        assertThat(service.revise(USER, first.id(), new Revision(1, "더 담담하게", null, null)).dailyLeft()).isZero();
        assertThat(service.restore(USER, first.id(), 1).dailyLeft()).isZero();

        // Pro 가 되면 오늘 만든 3개를 뺀 Pro 한도로 보인다.
        free = false;
        View pro = service.find(USER, first.id());
        assertThat(pro.dailyLeft()).isEqualTo(17);
        assertThat(pro.freeLimited()).isFalse();
        // Pro 가 끝나 오늘 만든 수가 무료 한도보다 많아도 0 밑으로 가지 않는다.
        madeToday(5);
        free = true;
        assertThat(service.find(USER, first.id()).dailyLeft()).isZero();
    }

    @Test
    @DisplayName("SOMA-1412 오늘 남은 수는 한국 시간 자정에 처음으로 돌아간다 — 만드는 사이 자정을 넘기면 새 날의 값이다")
    void whatIsLeftResetsAtSeoulMidnight() {
        free = true;
        clock.set(Instant.parse("2026-10-22T14:59:59Z")); // 23:59:59 KST
        madeToday(2);
        model.replies.add(p -> script(1, 12));
        View last = service.generate(USER, UUID.randomUUID(), request(1, 1));
        assertThat(last.dailyLeft()).isZero();

        clock.set(Instant.parse("2026-10-22T15:00:00Z")); // 다음 날 00:00 KST
        assertThat(service.find(USER, last.id()).dailyLeft()).isEqualTo(3);

        clock.set(Instant.parse("2026-10-23T14:59:59Z"));
        model.replies.add(p -> {
            clock.set(Instant.parse("2026-10-23T15:00:01Z"));
            return script(1, 12);
        });
        assertThat(service.generate(USER, UUID.randomUUID(), request(1, 1)).dailyLeft()).isEqualTo(3);
    }

    @Test
    @DisplayName("무료 한도에 막힌 회원이 Pro 가 되면 다음 요청부터 Pro 한도로 만든다 — 오늘 만든 수는 그대로 센다")
    void becomingProLiftsTheFreeLimitAtOnce() {
        free = true;
        madeToday(3);
        assertThatThrownBy(() -> service.generate(USER, UUID.randomUUID(), request(1, 1)))
                .hasMessage("free_sample_script_daily_limit");

        free = false;
        model.replies.add(p -> script(1, 12));
        assertThat(service.generate(USER, UUID.randomUUID(), request(1, 1)).created()).isTrue();
        assertThat(repo.rows).hasSize(4);
    }

    @ParameterizedTest(name = "무료 {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("한국 시간 자정 직전에 하루 한도를 다 쓰면 그날은 막히고 자정이 되면 다시 만든다")
    void theDailyLimitResetsAtSeoulMidnight(boolean freeMember) {
        free = freeMember;
        String code = freeMember ? "free_sample_script_daily_limit" : "sample_script_daily_limit";
        clock.set(Instant.parse("2026-10-22T14:59:00Z")); // 23:59 KST
        madeToday(freeMember ? 3 : 20);
        clock.set(Instant.parse("2026-10-22T14:59:59Z"));
        assertThatThrownBy(() -> service.generate(USER, UUID.randomUUID(), request(1, 1))).hasMessage(code);

        clock.set(Instant.parse("2026-10-22T15:00:00Z")); // 다음 날 00:00 KST
        model.replies.add(p -> script(1, 12));
        assertThat(service.generate(USER, UUID.randomUUID(), request(1, 1)).created()).isTrue();
    }

    @ParameterizedTest(name = "무료 {0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("하루는 UTC 날짜로 갈리지 않는다 — 한국 아침 8시 반에 다 쓰면 UTC 날짜가 바뀐 9시 반에도 막힌다")
    void theUtcDateDoesNotResetTheLimit(boolean freeMember) {
        free = freeMember;
        clock.set(Instant.parse("2026-10-21T23:30:00Z")); // 10월 22일 08:30 KST
        madeToday(freeMember ? 3 : 20);

        clock.set(Instant.parse("2026-10-22T00:30:00Z")); // 10월 22일 09:30 KST
        assertThatThrownBy(() -> service.generate(USER, UUID.randomUUID(), request(1, 1)))
                .hasMessage(freeMember ? "free_sample_script_daily_limit" : "sample_script_daily_limit");
        assertThat(model.prompts).isEmpty();
    }

    @Test
    @DisplayName("같은 request_id 의 재전송은 하루 한도보다 먼저라 무료 한도에 닿아도 먼저 만든 것을 준다")
    void resendBeforeTheFreeLimit() {
        free = true;
        madeToday(2);
        UUID requestId = UUID.randomUUID();
        model.replies.add(p -> script(1, 12));
        View first = service.generate(USER, requestId, request(1, 1));

        View again = service.generate(USER, requestId, request(1, 1));
        assertThat(again.created()).isFalse();
        assertThat(again.id()).isEqualTo(first.id());
    }

    @Test
    @DisplayName("모델이 막히면 다른 결말·소품으로 한 번 더 만든다")
    void retriesWithAnotherSlotWhenBlocked() {
        model.replies.add(p -> {
            throw new IllegalStateException("SAFETY");
        });
        model.replies.add(p -> script(1, 12));

        View view = service.generate(USER, UUID.randomUUID(), request(1, 1));

        assertThat(view.created()).isTrue();
        assertThat(model.prompts).hasSize(2);
        assertThat(model.prompts.get(0)).isNotEqualTo(model.prompts.get(1));
    }

    @Test
    @DisplayName("SOMA-1331 만들기·수정의 모델 호출은 실패까지 하나씩 계량 기록으로 남고 원문은 싣지 않는다")
    void everyModelCallIsMeteredWithoutContent() {
        model.replies.add(p -> {
            throw new IllegalStateException("SAFETY");
        });
        model.replies.add(p -> script(1, 12));
        View made = service.generate(USER, UUID.randomUUID(), request(1, 1));
        model.replies.add(p -> script(1, 12));
        service.revise(USER, made.id(), new Revision(1, "마지막 대사만 담담하게", null, null));

        assertThat(telemetry.steps()).containsOnly(LlmStep.SCRIPT_COCREATE).hasSize(model.prompts.size());
        assertThat(telemetry.calls()).allSatisfy(call -> {
            assertThat(call.userId()).isEqualTo(USER);
            assertThat(call.practiceSessionId()).isNull();
            assertThat(call.input()).isEmpty();
            assertThat(call.output()).isEmpty();
        });
        assertThat(telemetry.calls().getFirst().errorMessage()).isEqualTo("IllegalStateException");
        assertThat(telemetry.calls().get(1).model()).isEqualTo("fake");
        assertThat(telemetry.calls().get(1).tokens()).isEqualTo(LlmTokens.of(1200, 800, 2000));
    }

    @Test
    @DisplayName("두 번 다 막히거나 구조가 깨지면 502 이고 보이는 것은 남지 않는다 — 같은 요청 id 로 다시 시도할 수 있다")
    void failsCleanly() {
        model.replies.add(p -> {
            throw new IllegalStateException("down");
        });
        model.replies.add(p -> "not json");
        UUID requestId = UUID.randomUUID();
        assertThatThrownBy(() -> service.generate(USER, requestId, request(1, 1)))
                .isInstanceOf(ApiException.class).hasMessage("sample_script_failed")
                .extracting(e -> ((ApiException) e).status()).isEqualTo(502);
        assertThat(repo.rows).isEmpty();

        model.replies.add(p -> "```json\n" + script(1, 4) + "\n```");
        model.replies.add(p -> script(2, 12));
        assertThatThrownBy(() -> service.generate(USER, requestId, request(1, 1))).hasMessage("sample_script_failed");
        assertThat(repo.rows).isEmpty();
    }

    @Test
    @DisplayName("만들기와 고치기의 실패는 만든 수에 들지 않고 따로 센다 — 하루 실패 한도에 닿으면 모델을 부르지 않고 429 이며 자정에 풀린다")
    void failuresHaveTheirOwnDailyLimit() {
        free = true;
        model.replies.add(p -> script(1, 12));
        View view = service.generate(USER, UUID.randomUUID(), request(1, 1));
        for (int i = 0; i < CocreateRules.FAILED_DAILY - 1; i++) {
            assertThatThrownBy(() -> service.generate(USER, UUID.randomUUID(), request(1, 1))).hasMessage("sample_script_failed");
        }
        assertThatThrownBy(() -> service.revise(USER, view.id(), new Revision(1, "고쳐 줘", null, null)))
                .hasMessage("sample_script_revision_failed");
        assertThat(service.find(USER, view.id()).dailyLeft()).isEqualTo(2);
        int calls = model.prompts.size();

        assertThatThrownBy(() -> service.generate(USER, UUID.randomUUID(), request(1, 1))).hasMessage("sample_script_daily_limit");
        assertThatThrownBy(() -> service.revise(USER, view.id(), new Revision(1, "고쳐 줘", null, null)))
                .isInstanceOf(ApiException.class).hasMessage("sample_script_daily_limit")
                .extracting(e -> ((ApiException) e).status()).isEqualTo(429);
        assertThat(model.prompts).hasSize(calls);

        clock.set(Instant.parse("2026-10-22T15:00:00Z"));
        model.replies.add(p -> script(1, 12));
        assertThat(service.revise(USER, view.id(), new Revision(1, "고쳐 줘", null, null)).revisionsUsed()).isEqualTo(1);
    }

    @Test
    @DisplayName("사용자가 적은 글 속의 자리표시자는 채우지 않고 글자 그대로 싣는다 — 만들기와 고치기 모두")
    void userTextIsNeverATemplate() {
        model.replies.add(p -> script(1, 12));
        View view = service.generate(USER, UUID.randomUUID(), new Request(Experience.BEGINNER, 24, "female", "hobby",
                "{situation}", "{direction}", "{length_rules} $1", 1, 1));
        model.replies.add(p -> script(1, 12));
        service.revise(USER, view.id(), new Revision(1, "{script}", null, null));

        assertThat(model.prompts.getFirst()).contains("{situation}", "{direction}", "{length_rules} $1");
        assertThat(model.prompts.getLast()).contains("{script}");
        assertThat(model.prompts.getLast().split("잊어버린 생일", -1)).as("대본은 한 번만 실린다").hasSize(2);
    }

    @Test
    @DisplayName("분량이 벗어나 막히면 다음 시도 프롬프트에 실제 글자 수와 허용 범위를 붙여 다시 만든다")
    void retriesWithLengthFeedback() {
        model.replies.add(p -> script(1, 20, "가".repeat(22), "지수", "f"));
        model.replies.add(p -> script(1, 12));

        View view = service.generate(USER, UUID.randomUUID(), request(1, 1));

        assertThat(view.script().lines()).isNotEmpty();
        assertThat(model.prompts.get(0)).doesNotContain("[직전 시도 결과]");
        assertThat(model.prompts.get(1)).contains("[직전 시도 결과]").contains("440자").contains("225~375자").contains("더 짧게");
    }

    @Test
    @DisplayName("걸린 줄만 고치기 프롬프트로 고친다 — 걸리지 않은 줄 번호는 무시하고, 안전 문제가 남으면 보이지 않는다")
    void fixesOnlyFlaggedLines() {
        ObjectNode bad = (ObjectNode) read(script(1, 12));
        ((ObjectNode) bad.withArray("lines").get(3)).put("text", "짧아");
        model.replies.add(p -> bad.toString());
        model.replies.add(p -> "{\"fixes\":[{\"index\":3,\"text\":\"" + LINE + "\"},{\"index\":5,\"text\":\"바꾸면 안 됨\"}]}");

        View view = service.generate(USER, UUID.randomUUID(), request(1, 1));

        assertThat(model.prompts.get(1)).contains("- 3번 줄: 길이 2자").contains("15~28");
        assertThat(view.script().lines().get(3).text()).isEqualTo(LINE);
        assertThat(view.script().lines().get(5).text()).isEqualTo(LINE);

        ObjectNode unsafe = (ObjectNode) read(script(1, 12));
        ((ObjectNode) unsafe.withArray("lines").get(2)).put("text", "오늘 밤 한강에 같이 가 줄 수 있겠어");
        model.replies.add(p -> unsafe.toString());
        model.replies.add(p -> "{\"fixes\":[]}");
        model.replies.add(p -> unsafe.toString());
        model.replies.add(p -> {
            throw new IllegalStateException("fix down");
        });
        assertThatThrownBy(() -> service.generate(USER, UUID.randomUUID(), request(1, 1))).hasMessage("sample_script_failed");
    }

    @Test
    @DisplayName("수정에 성공하면 버전이 하나 늘고 한 번 센다 — 세 번 쓰면 429 이고 모델을 부르지 않는다")
    void revisionsAreCountedOnSuccess() {
        model.replies.add(p -> script(1, 12));
        View view = service.generate(USER, UUID.randomUUID(), request(1, 1));
        for (int i = 1; i <= 3; i++) {
            ObjectNode next = (ObjectNode) read(script(1, 12));
            next.put("title", "수정 " + i).put("note", "마지막 대사를 담담하게 바꿨어요.");
            model.replies.add(p -> next.toString());
            view = service.revise(USER, view.id(), new Revision(view.version(), "마지막 대사만 담담하게", null, null));
            assertThat(view.revisionsUsed()).isEqualTo(i);
            assertThat(view.version()).isEqualTo(i + 1);
            assertThat(view.note()).isEqualTo("마지막 대사를 담담하게 바꿨어요.");
        }
        String revisePrompt = model.prompts.get(1);
        assertThat(revisePrompt).contains("[배우의 수정 요청]\n마지막 대사만 담담하게", "1인 독백(상대 대사 없음", "\"title\":\"잊어버린 생일\"")
                .doesNotContain("{cast_rule}", "{script}");
        int calls = model.prompts.size();
        UUID id = view.id();
        int version = view.version();
        assertThatThrownBy(() -> service.revise(USER, id, new Revision(version, "또", null, null)))
                .hasMessage("sample_script_revision_limit");
        assertThat(model.prompts).hasSize(calls);
    }

    @Test
    @DisplayName("수정이 실패하면 원본과 횟수가 그대로다 — 모델 오류, 내 배역이 바뀜, 구조 오류 모두")
    void failedRevisionKeepsTheOriginal() {
        model.replies.add(p -> script(1, 12));
        View view = service.generate(USER, UUID.randomUUID(), request(1, 1));
        UUID id = view.id();

        model.replies.add(p -> {
            throw new IllegalStateException("down");
        });
        model.replies.add(p -> script(1, 12, LINE, "다른이", "f"));
        model.replies.add(p -> script(1, 3));
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> service.revise(USER, id, new Revision(1, "고쳐 줘", null, null)))
                    .hasMessage("sample_script_revision_failed");
        }

        View after = service.find(USER, id);
        assertThat(after.revisionsUsed()).isZero();
        assertThat(after.version()).isEqualTo(1);
        assertThat(repo.rows.get(id).busySince()).isNull();
    }

    @Test
    @DisplayName("바꿀 것이 없거나 범위 밖 설정이면 모델을 부르지 않는다 — 버전이 다르면 409, 수정 중이면 409")
    void rejectsRevisionsWithoutCalling() {
        model.replies.add(p -> script(1, 12));
        UUID id = service.generate(USER, UUID.randomUUID(), request(1, 1)).id();
        int calls = model.prompts.size();

        assertThatThrownBy(() -> service.revise(USER, id, new Revision(1, "  ", 1, 1))).hasMessage("sample_script_no_change");
        assertThatThrownBy(() -> service.revise(USER, id, new Revision(1, null, 5, null))).hasMessage("sample_script_invalid_options");
        assertThatThrownBy(() -> service.revise(USER, id, new Revision(2, "x", null, null))).hasMessage("sample_script_version_conflict");
        repo.claim(USER, id, 1, 3, clock.instant(), clock.instant().minusSeconds(1));
        assertThatThrownBy(() -> service.revise(USER, id, new Revision(1, "x", null, null))).hasMessage("sample_script_busy");
        assertThatThrownBy(() -> service.save(USER, false, id)).hasMessage("sample_script_busy");
        assertThat(model.prompts).hasSize(calls);
        assertThatThrownBy(() -> service.find(USER, UUID.randomUUID())).hasMessage("sample_script_not_found");
        assertThatThrownBy(() -> service.find(UUID.randomUUID(), id)).hasMessage("sample_script_not_found");
    }

    @Test
    @DisplayName("배역 수와 분량을 함께 바꾸면 한 번의 수정이다 — 독백을 3분 2인 장면으로")
    void resizesInOneRevision() {
        model.replies.add(p -> script(1, 12));
        View view = service.generate(USER, UUID.randomUUID(), request(1, 1));
        model.replies.add(p -> script(2, 36));

        View next = service.revise(USER, view.id(), new Revision(1, "새 배역은 친구면 좋겠어요", 2, 3));

        assertThat(next.characterCount()).isEqualTo(2);
        assertThat(next.minutes()).isEqualTo(3);
        assertThat(next.revisionsUsed()).isEqualTo(1);
        assertThat(model.prompts.get(1)).contains("[설정 변경] 등장인물을 정확히 2명", "약 3분", "분량을 바꾸는 요청이므로",
                "추가 요청: 새 배역은 친구면 좋겠어요", "같은 사람의 대사 연속 금지");
        assertThat(ScriptCocreateService.request(null, null, "그대로", false)).isEqualTo("그대로");
    }

    @Test
    @DisplayName("10분은 큰 출력 상한을 쓰고, 2인 장면을 독백으로 줄이는 수정은 독백 지시를 싣는다")
    void tenMinutesAndShrinkToMonologue() {
        model.replies.add(p -> script(2, 120));
        View view = service.generate(USER, UUID.randomUUID(), request(2, 10));
        assertThat(model.tokens.getFirst()).isEqualTo(24_576);
        model.replies.add(p -> script(1, 120));

        View next = service.revise(USER, view.id(), new Revision(1, null, 1, null));

        assertThat(next.characterCount()).isEqualTo(1);
        assertThat(model.prompts.get(1)).contains("독백으로 바꾼다").doesNotContain("추가 요청");
    }

    @Test
    @DisplayName("지난 버전으로 되돌려도 수정 횟수는 그대로다 — 없는 버전은 422")
    void restoreKeepsTheCount() {
        model.replies.add(p -> script(1, 12));
        View view = service.generate(USER, UUID.randomUUID(), request(1, 1));
        model.replies.add(p -> script(1, 12));
        service.revise(USER, view.id(), new Revision(1, "고쳐 줘", null, null));

        View restored = service.restore(USER, view.id(), 1);

        assertThat(restored.version()).isEqualTo(1);
        assertThat(restored.versionCount()).isEqualTo(2);
        assertThat(restored.revisionsUsed()).isEqualTo(1);
        assertThatThrownBy(() -> service.restore(USER, view.id(), 3)).hasMessage("sample_script_version_not_found");
    }

    @Test
    void saveChecksTheLockedRowAndNeverCreatesWhileRevisionIsClaimed() {
        model.replies.add(p -> script(1, 12));
        View view = service.generate(USER, UUID.randomUUID(), request(1, 1));
        repo.beforeSave = () -> repo.claim(USER, view.id(), 1, 3, clock.instant(), clock.instant().minusSeconds(300));
        assertThatThrownBy(() -> service.save(USER, false, view.id())).hasMessage("sample_script_busy");
        verify(scripts, never()).create(any(), anyBoolean(), any(), any());
    }

    @Test
    @DisplayName("확정하면 기존 대본 저장에 생성 기록 id 를 요청 id 로 넣고 잇는다 — 다시 확정하면 같은 대본, 확정 뒤 수정·되돌리기는 409")
    void saveUsesTheExistingScriptStore() {
        model.replies.add(p -> script(2, 12));
        View view = service.generate(USER, UUID.randomUUID(), request(2, 1));
        UUID scriptId = UUID.randomUUID();
        ScriptView saved = mock(ScriptView.class);
        when(saved.id()).thenReturn(scriptId);
        when(scripts.create(eq(USER), anyBoolean(), eq(view.id()), any(ScriptDraft.class)))
                .thenReturn(new ScriptService.Created(saved, true));

        ScriptCocreateService.Saved first = service.save(USER, false, view.id());
        ScriptCocreateService.Saved again = service.save(USER, false, view.id());

        assertThat(first.scriptId()).isEqualTo(scriptId);
        assertThat(first.created()).isTrue();
        assertThat(again.scriptId()).isEqualTo(scriptId);
        assertThat(again.created()).isFalse();
        verify(scripts).create(eq(USER), eq(false), eq(view.id()), any(ScriptDraft.class));
        assertThat(service.find(USER, view.id()).scriptId()).isEqualTo(scriptId);
        assertThatThrownBy(() -> service.revise(USER, view.id(), new Revision(1, "x", null, null))).hasMessage("sample_script_saved");
        assertThatThrownBy(() -> service.restore(USER, view.id(), 1)).hasMessage("sample_script_saved");
    }

    @Test
    @DisplayName("감정·상황을 고르지 않으면 서버가 고르고, 최근 결말·소품은 피하며, 10대에게는 10대용만 쓴다")
    void serverPicksWhenNotChosen() {
        model.replies.add(p -> script(1, 12));
        service.generate(USER, UUID.randomUUID(), new Request(null, 15, "male", "audition", "잘 모르겠어요", "", " ", 1, 1));
        String prompt = model.prompts.getFirst();
        assertThat(prompt).contains("고른 감정: 설렘", "고른 상황: 이별", "추가로 원하는 방향: 없음", "10대 남성",
                "오디션·입시를 준비한다", "입문");
        model.replies.add(p -> script(1, 12));
        service.generate(USER, UUID.randomUUID(), request(1, 1));
        assertThat(model.prompts.get(1)).doesNotContain("스스로 자리를 뜬다");
        verify(scripts, never()).create(any(), anyBoolean(), any(), any());
        assertThat(ScriptCocreateService.actor(null, null)).startsWith("정하지 않음");
        assertThat(ScriptCocreateService.purpose("professional")).contains("작품");
    }

    // ---------------------------------------------------------------- 가짜

    static tools.jackson.databind.JsonNode read(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    static class FakeModel implements ScriptCocreateModel {
        final Deque<Function<String, String>> replies = new ArrayDeque<>();
        final List<String> prompts = new ArrayList<>();
        final List<Integer> tokens = new ArrayList<>();

        @Override
        public Reply generate(String prompt, int maxOutputTokens) {
            prompts.add(prompt);
            tokens.add(maxOutputTokens);
            Function<String, String> next = replies.poll();
            if (next == null) {
                throw new IllegalStateException("no reply queued");
            }
            return new Reply(next.apply(prompt), "fake", LlmTokens.of(1200, 800, 2000));
        }
    }

    static final class MemoryRepository extends ScriptCocreations {
        MemoryRepository() {
            super(mock(ScriptCocreationJpaRepository.class), mock(PlatformTransactionManager.class), mock(AccountRowLock.class));
        }

        Runnable beforeSave = () -> {};
        final Map<UUID, Row> rows = new LinkedHashMap<>();
        final Map<UUID, UUID> owners = new LinkedHashMap<>();
        final List<Instant> failures = new ArrayList<>();

        @Override
        public Row find(UUID userId, UUID id) {
            return userId.equals(owners.get(id)) ? rows.get(id) : null;
        }

        @Override
        public <T> T withSaveLock(UUID userId, UUID id, java.util.function.Function<Row, T> save) {
            beforeSave.run();
            return save.apply(find(userId, id));
        }

        @Override
        public Row findByRequest(UUID userId, UUID requestId) {
            return rows.values().stream().filter(r -> r.requestId().equals(requestId) && userId.equals(owners.get(r.id())))
                    .findFirst().orElse(null);
        }

        /** 계정이 닫혔다. */
        boolean closed;

        void pending(UUID requestId, Instant at) {
            put(UUID.randomUUID(), USER, requestId, at);
        }

        private void put(UUID id, UUID userId, UUID requestId, Instant at) {
            rows.put(id, new Row(id, requestId, null, null, 0, 0, null, null, null, at));
            owners.put(id, userId);
        }

        @Override
        public Started start(UUID id, UUID userId, UUID requestId, Instant now, Instant since, int limit, int failedLimit) {
            if (closed) {
                return Started.INACTIVE;
            }
            if (countSince(userId, since) >= limit) {
                return Started.OVER_LIMIT;
            }
            if (failedSince(userId, since) >= failedLimit) {
                return Started.OVER_FAILED_LIMIT;
            }
            if (findByRequest(userId, requestId) != null) {
                return Started.IN_PROGRESS;
            }
            put(id, userId, requestId, now);
            return Started.YES;
        }

        @Override
        public void fail(UUID id) {
            Row row = rows.get(id);
            if (row != null && !row.ready()) {
                rows.remove(id);
                failures.add(row.createdAt());
            }
        }

        @Override
        public void addFailed(UUID userId, Instant now) {
            failures.add(now);
        }

        @Override
        public int failedSince(UUID userId, Instant since) {
            return (int) failures.stream().filter(at -> !at.isBefore(since)).count();
        }

        @Override
        public void complete(UUID id, String conditions, String versions, String model, Instant now) {
            Row r = rows.get(id);
            if (r == null || r.ready()) {
                throw new ApiException(409, "sample_script_in_progress");
            }
            rows.put(id, new Row(id, r.requestId(), conditions, versions, 1, 0, model, null, null, r.createdAt()));
        }

        @Override
        public int countSince(UUID userId, Instant since) {
            return (int) rows.values().stream().filter(r -> userId.equals(owners.get(r.id())) && !r.createdAt().isBefore(since)).count();
        }

        @Override
        public List<String> recentConditions(UUID userId, int limit) {
            List<String> out = new ArrayList<>();
            List<Row> all = new ArrayList<>(rows.values());
            for (int i = all.size() - 1; i >= 0 && out.size() < limit; i--) {
                if (all.get(i).conditions() != null) {
                    out.add(all.get(i).conditions());
                }
            }
            return out;
        }

        @Override
        public boolean claim(UUID userId, UUID id, int version, int revisionLimit, Instant now, Instant staleBefore) {
            Row r = find(userId, id);
            if (r == null || !r.ready() || r.currentVersion() != version || r.scriptId() != null || r.revisionsUsed() >= revisionLimit
                    || (r.busySince() != null && !r.busySince().isBefore(staleBefore))) {
                return false;
            }
            rows.put(id, new Row(id, r.requestId(), r.conditions(), r.versions(), r.currentVersion(), r.revisionsUsed(), r.model(),
                    now, r.scriptId(), r.createdAt()));
            return true;
        }

        @Override
        public void release(UUID id, Instant since) {
            Row r = rows.get(id);
            if (!since.equals(r.busySince())) {
                return;
            }
            rows.put(id, new Row(id, r.requestId(), r.conditions(), r.versions(), r.currentVersion(), r.revisionsUsed(), r.model(),
                    null, r.scriptId(), r.createdAt()));
        }

        @Override
        public void appendVersion(UUID id, Instant since, String versions, int currentVersion, Instant now) {
            Row r = rows.get(id);
            if (!since.equals(r.busySince())) {
                throw new ApiException(409, "sample_script_version_conflict");
            }
            rows.put(id, new Row(id, r.requestId(), r.conditions(), versions, currentVersion, r.revisionsUsed() + 1, r.model(),
                    null, r.scriptId(), r.createdAt()));
        }

        @Override
        public boolean restore(UUID userId, UUID id, int version, Instant now) {
            Row r = find(userId, id);
            if (r == null || r.scriptId() != null || r.busySince() != null) {
                return false;
            }
            rows.put(id, new Row(id, r.requestId(), r.conditions(), r.versions(), version, r.revisionsUsed(), r.model(),
                    null, r.scriptId(), r.createdAt()));
            return true;
        }

        @Override
        public void linkScript(UUID userId, UUID id, UUID scriptId, Instant now) {
            Row r = rows.get(id);
            rows.put(id, new Row(id, r.requestId(), r.conditions(), r.versions(), r.currentVersion(), r.revisionsUsed(), r.model(),
                    r.busySince(), scriptId, r.createdAt()));
        }
    }
}
