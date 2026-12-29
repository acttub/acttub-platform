package com.acttub.actingapi.coaching.coach.domain;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 목적별 코칭(SOMA-719)의 단계와 이번 응답이 할 일을 정한다. 상태 JSON 은 app 의 PurposeLoop 이 한 번 읽어
 * {@link PurposeHistory} 로 넘긴다.
 */
public final class PurposeRouter {
    private PurposeRouter() {}

    // ---- 단계와 할 일 이름 ----
    // 목적별 코칭의 단계 이름과 이번 응답이 할 일의 이름은 여기서만 정한다. 단계로 넘어가는 응답의 할 일은 그 단계 이름과 같다.
    // 이 글자는 상태의 단계 답 키(purpose_loop.answers), 관측 기록 route 칸(purpose:<목적>:<할 일>), 지시문 파일 이름
    // (purpose/<목적 폴더>/<할 일>.txt, purpose/common/<할 일>.txt)에 그대로 쓰인다. 글자를 바꾸면 저장된 대화와 지시문이 어긋난다.

    /** 결과 카드(평가 받기). */
    public static final String CARD = "card";
    /** 방법 고르기. */
    public static final String METHOD = "method";
    /** 어떻게 막혔는지(막힌 곳 풀기). */
    public static final String REASON = "reason";
    /** 어느 대사인지. */
    public static final String LINE = "line";
    /** 그곳에서 본 것(영상 있는 막힌 곳 풀기). */
    public static final String SEEN = "seen";
    /** 어떤 사람으로 봤는지(인물 이해하기). */
    public static final String VIEW = "view";
    /** 인물 카드 채우기. */
    public static final String CELL = "cell";
    /** 어떤 고민인지(고민 상담). 목적 id 와 글자가 같아 이름 뒤에 STEP 을 붙였다. */
    public static final String CONCERN_STEP = "concern";
    /** 무엇이 필요한지(고민 상담). */
    public static final String NEED = "need";
    /** 녹음에서 들린 것(리딩 녹음). */
    public static final String HEAR = "hear";
    /** 그 대사에서 해 볼 것(리딩 녹음). */
    public static final String TRY = "try";
    /** 정리. 모든 목적의 마지막 단계다. */
    public static final String WRAP = "wrap";
    /** 하려던 것. 예전 평가 받기 단계로, 단계 이름표에만 남았다. */
    public static final String INTENT = "intent";
    /** 그만: 코치 AI 를 부르지 않고 닫는다. */
    static final String END = "end";
    /** 단계를 넘기지 않고 배우가 물은 것에 답한다. */
    public static final String ANSWER = "answer";
    /** 단계를 넘기지 않고 배우의 정정·반박을 받는다. */
    public static final String ACCEPT = "accept";
    /** 처음 막혔을 때 쉽게 다시 묻는다. */
    public static final String EASY = "easy";
    /** 또 막혔을 때 코치가 답 하나를 내놓는다. */
    public static final String PROPOSE = "propose";
    /** 평가 받기의 결과 카드에서 다른 곳을 한 번 보여 준다. */
    public static final String ANOTHER_CARD = "another";
    /** 한 단계에서 머문(물음에 답하기·정정 받기·쉽게 다시 묻기) 응답이 이만큼 쌓이면 다음 단계로 넘긴다. */
    static final int MAX_STAYS = 2;
    /** 인물 카드에서 빈 칸을 묻는 응답의 최대 수. */
    static final int MAX_CELLS = 3;
    /**
     * 막힌 곳·인물에서 배우가 직접 써서 답할 때 코치가 묻는 응답의 최대 수(시작 질문 포함). 넘으면 코치가 방향을 정해 주며 정리한다
     * (10/20 사용자 결정). 버튼으로 답하면 세지 않고 단계를 끝까지 간다 — 버튼은 누르기만 하면 되어 여러 번 물어도 부담이 작다.
     */
    static final int MAX_QUESTIONS = 2;
    /**
     * 영상 없이 말로 하는 회차(SOMA-745)의 목적 앞 표시. 저장소가 영상 없는 회차의 목적에 붙여 넘긴다({@code talk:stuck}).
     * API·화면의 목적 값은 붙이지 않은 그대로다({@link Purpose#id}).
     */
    public static final String TALK_PREFIX = "talk:";
    /**
     * 목적. 영상 없이 말로 하는 갈래(TALK_STUCK·TALK_CHARACTER·CONCERN, SOMA-745)는 같은 단계 기계를 쓰되, 영상을 보는 단계(그곳에서
     * 본 것)가 없고 프롬프트는 {@code purpose/talk/} 에서 읽는다. 공통 지시({@code turn}·{@code first-common})에는 영상 없는 모드
     * 지시({@code talk/mode})를 덧붙인다.
     */
    public enum Purpose {
        EVALUATE("evaluate", "evaluate", List.of(CARD, METHOD, WRAP)),
        STUCK("stuck", "stuck", List.of(REASON, LINE, SEEN, METHOD, WRAP)),
        CHARACTER("character", "character", List.of(VIEW, CELL, WRAP)),
        TALK_STUCK("stuck", "talk/stuck", List.of(REASON, LINE, METHOD, WRAP)),
        TALK_CHARACTER("character", "talk/character", List.of(VIEW, CELL, WRAP)),
        CONCERN("concern", "talk/concern", List.of(CONCERN_STEP, NEED, WRAP)),
        /**
         * 리딩 녹음으로 시작한 코칭(SOMA-791). 영상 대신 리딩 녹음을 이은 소리와 대본을 받는다. 짧게 시작한다: 들린 것 하나와 대본 질문 →
         * 배우 답으로 그 대사에서 해 볼 것 하나 → 정리하며 그 한 줄을 영상으로 찍어 더 깊게 받자고 권한다. 목적은 고르지 않는다.
         */
        READING("reading", "reading", List.of(HEAR, TRY, WRAP));

        public final String id;
        /** 프롬프트 폴더({@code coaching/direct-video/purpose/<dir>}). */
        public final String dir;
        public final List<String> steps;

        Purpose(String id, String dir, List<String> steps) {
            this.id = id;
            this.dir = dir;
            this.steps = steps;
        }

        /** 영상 없이 말로 하는 갈래인가. */
        public boolean talk() {
            return dir.startsWith("talk/");
        }

        /** 리딩 녹음(소리)만 듣는 갈래인가(SOMA-791). 영상은 없고 소리는 있다. */
        public boolean listen() {
            return this == READING;
        }

        /** 영상 없이 이어 가는 대화(말로·리딩 녹음). 정리 뒤 물음에 답하고, 질문 상한이어도 배우 물음에는 답한다. */
        boolean conversational() {
            return talk() || listen();
        }

        /** 인물 이해하기(영상 있음·없음). 인물 카드를 채운다. */
        public boolean character() {
            return this == CHARACTER || this == TALK_CHARACTER;
        }

        /** 코치가 읽는 목적 값으로 찾는다. 말 표시({@link #TALK_PREFIX})가 있으면 말로 하는 갈래에서만 찾는다. */
        public static Purpose of(String value) {
            if (value == null) return null;
            String key = value.strip();
            boolean talk = key.startsWith(TALK_PREFIX);
            if (talk) key = key.substring(TALK_PREFIX.length());
            for (Purpose purpose : values()) if (purpose.talk() == talk && purpose.id.equals(key)) return purpose;
            return null;
        }
    }
    /** 서버가 늘 같은 뜻으로 읽는 버튼. 단계는 이 값으로 정하고, 화면에 보일 글은 {@link #shown}, 되돌리기는 {@link #meaning}. */
    public static final String DONT_KNOW = "잘 모르겠어요";
    public static final String FIX_TOGETHER = "코치와 같이 고치기";
    public static final String ANOTHER = "다른 것도 봐 주세요";
    private static final Map<String, String> ENGLISH_BUTTONS = Map.of(DONT_KNOW, "Not sure",
            FIX_TOGETHER, "Fix it with the coach", ANOTHER, "Show me something else");

    /** 고정 버튼을 화면에 보일 글. 한국어가 아닌 대화에는 영어로 보인다. */
    public static String shown(String button, boolean korean) {
        return korean ? button : ENGLISH_BUTTONS.get(button);
    }

    /** 화면에 보인 버튼 글이 고정 버튼의 영어 글이면 서버가 읽는 값, 그 밖에는 받은 글 그대로. */
    public static String meaning(String label) {
        return ENGLISH_BUTTONS.entrySet().stream().filter(entry -> entry.getValue().equalsIgnoreCase(label))
                .map(Map.Entry::getKey).findFirst().orElse(label);
    }
    // ---- 이번 응답 정하기 ----

    /**
     * 이번 응답. {@code step} 은 응답 뒤의 단계, {@code doing} 은 이번 응답이 할 일(단계 이름, 또는 머무는 말
     * answer·accept·easy·propose·another)이다. {@code end} 면 모델을 부르지 않고 닫는다. {@code answeredStep} 은 배우의
     * 이번 말이 답한 단계(재료로 남긴다), 없으면 {@code null}.
     */
    public record Turn(Purpose purpose, String step, String doing, boolean advanced, boolean end, String kindLabel,
            boolean chip, String answeredStep, boolean asked, boolean direct, boolean dontKnow) {
        /** 다음 단계로 넘어가는 응답. 할 일은 그 단계 이름이다. */
        public static Turn moving(Purpose purpose, String step, String kindLabel, boolean chip, String answeredStep) {
            return new Turn(purpose, step, step, true, false, kindLabel, chip, answeredStep, false, false, false);
        }

        /** 단계를 넘기지 않고 그 단계에 머무는 응답(물음에 답하기·정정 받기·쉽게 다시 묻기·코치 생각 내놓기·다른 곳 보기). */
        static Turn staying(Purpose purpose, String step, String doing, String kindLabel, boolean chip) {
            return new Turn(purpose, step, doing, false, false, kindLabel, chip, null, false, false, false);
        }

        /** 그만: 코치 AI 를 부르지 않고 닫는다. 단계는 그대로다. */
        static Turn ending(Purpose purpose, String step, String kindLabel) {
            return new Turn(purpose, step, END, false, true, kindLabel, false, null, false, false, false);
        }

        Turn asking() {
            return new Turn(purpose, step, doing, advanced, end, kindLabel, chip, answeredStep, true, direct, dontKnow);
        }

        Turn notKnowing() {
            return new Turn(purpose, step, doing, advanced, end, kindLabel, chip, answeredStep, asked, direct, true);
        }

        /** 배우가 방향을 원한다 — 더 묻지 않고 코치가 직접 정해 주는 정리. */
        public static Turn directing(Purpose purpose, String label, boolean chip, String answeredStep, boolean dontKnow) {
            return new Turn(purpose, WRAP, WRAP, true, false, label, chip, answeredStep, false, true, dontKnow);
        }

        public boolean wrap() {
            return WRAP.equals(doing);
        }
    }
    /** 배우가 그만하겠다고 했을 때. */
    public static Turn ended(Purpose purpose, PurposeHistory history) {
        return Turn.ending(purpose, current(purpose, history), PracticeLoopRouter.Kind.STOP.label);
    }
    /**
     * 다음 응답을 정한다. {@code classified} 는 버튼을 누르지 않았을 때만 있는 분류 결과다. {@code replies} 는 지금까지의
     * 코치 응답 수(시작 응답 포함)다.
     */
    public static Turn decide(Purpose purpose, PurposeHistory history, String actorText, String pressed,
            PracticeLoopRouter.Classified classified, int replies) {
        return decide(purpose, history, actorText, pressed, classified, replies, ReplyBudget.threeLayers(0));
    }
    /**
     * @param budget 이 대화의 응답 상한. 무료 코칭(SOMA-1131)이면 무료 상한이 걸린다
     */
    public static Turn decide(Purpose purpose, PurposeHistory history, String actorText, String pressed,
            PracticeLoopRouter.Classified classified, int replies, ReplyBudget budget) {
        int index = index(purpose, history);
        String current = purpose.steps.get(index);
        int stays = history.stays();
        boolean chip = pressed != null;
        PracticeLoopRouter.Kind kind = classified == null ? PracticeLoopRouter.Kind.ANSWER : classified.kind();
        String label = chip ? "버튼" : kind.label;
        if (!chip && kind == PracticeLoopRouter.Kind.STOP) {
            return Turn.ending(purpose, current, label);
        }
        boolean answerLike = chip ? !DONT_KNOW.equals(pressed) && !FIX_TOGETHER.equals(pressed) && !ANOTHER.equals(pressed)
                : switch (kind) {
                    case ANSWER, SELF_LINE, CHOICE, INSIGHT -> true;
                    default -> false;
                };
        // 상한을 채우는 응답은 무엇을 말했든 정리다. 다시 연 대화(SOMA-782)는 그때부터 센다 — 상한이 이어 가는 말마다 곧바로
        // 정리를 만들지 않게 한다.
        if (budget.purposeWraps(replies, history.resumedAt())) {
            return Turn.moving(purpose, WRAP, label, chip, answerLike ? current : null);
        }
        // 영상 없이 말로: 정리한 뒤 이어 간 대화에서 배우가 물으면 정리를 다시 하지 않고 물음에만 답한다. 대화는 열어 둔다.
        // 2026-10-25·26 운영: 정리 뒤 "예시로 읽어줄 수 있어?", "드라마 연기를 따라 하고 싶으면 어떻게 하나요?"에 정리를 한 번 더 하고 닫았다.
        if (purpose.conversational() && !chip && WRAP.equals(current) && asksAfterWrap(kind, actorText)) {
            return Turn.staying(purpose, current, ANSWER, label, false);
        }
        // 스무고개 막기(10/20 페르소나 시험): "잘 모르겠어요"가 대화에서 두 번째이거나, 배우가 "그래서 어떻게 해요?"처럼
        // 방법을 달라고 하면 더 묻지 않고 코치가 영상에서 본 것으로 직접 방향을 정해 주며 끝낸다.
        boolean dontKnow = chip ? DONT_KNOW.equals(pressed)
                : (kind == PracticeLoopRouter.Kind.MISSED || kind == PracticeLoopRouter.Kind.SHORT)
                        && actorText != null && actorText.contains("모르");
        boolean wantsMethod = !chip && (kind == PracticeLoopRouter.Kind.METHOD
                || classified != null && "method".equals(classified.respond()));
        if (dontKnow && history.dontKnows() >= 1 || wantsMethod) {
            return Turn.directing(purpose, label, chip, answerLike ? current : null, dontKnow);
        }
        // 영상 없이 말로(SOMA-1291): 「모르겠어요」는 처음부터, 「대본이 없어요」는 언제든 더 묻지 않고 코치가 해 볼 일을 정해 준다.
        // 11/4~12/14 운영: 말로 한 첫 코칭 174건 중 48건이 코치 질문에서 멈췄고, 「모르겠어요」에 다시 물었다.
        // 분류가 「잘 모르겠어요」만 쓴 말을 답으로 봐도 모르겠다로 읽는다.
        boolean talkDontKnow = dontKnow || !chip && actorText != null && BARE_DONT_KNOW.matcher(actorText).matches();
        if (purpose.talk() && (talkDontKnow || noScript(actorText))) {
            Turn turn = Turn.directing(purpose, label, chip, answerLike && !talkDontKnow ? current : null, talkDontKnow);
            boolean asks = !chip && (classified != null && classified.alsoAsked() || asksSomething(actorText));
            return asks ? turn.asking() : turn;
        }
        if (chip) {
            // "잘 모르겠어요" 버튼 처음: 코치가 자기 생각을 내놓는다.
            if (DONT_KNOW.equals(pressed)) {
                return Turn.staying(purpose, current, PROPOSE, label, true).notKnowing();
            }
            if (ANOTHER.equals(pressed) && CARD.equals(current) && history.another() < 1) {
                return Turn.staying(purpose, current, ANOTHER_CARD, label, true);
            }
            return advance(purpose, history, index, label, true, answerLike ? current : null, actorText);
        }
        Turn turn = switch (kind) {
            case QUESTION, EVALUATION -> stays >= MAX_STAYS ? advance(purpose, history, index, label, false, null, actorText).asking()
                    : Turn.staying(purpose, current, ANSWER, label, false);
            case CORRECTION, PUSHBACK -> stays >= MAX_STAYS ? advance(purpose, history, index, label, false, null, actorText)
                    : Turn.staying(purpose, current, ACCEPT, label, false);
            case MISSED, SHORT -> stays >= MAX_STAYS ? advance(purpose, history, index, label, false, null, actorText)
                    : stay(purpose, current, stays, label, false);
            default -> advance(purpose, history, index, label, false, current, actorText);
        };
        // 답하면서 함께 물은 것이 있으면(왜요? 그래서 어떻게 해요?) 단계 일을 하기 전에 먼저 답하게 한다.
        boolean answering = ANSWER.equals(turn.doing()) || turn.end();
        // 질문 상한: 막힌 곳·인물은 코치가 두 번 물었으면 더 묻지 않고 정해 준다. 배우가 물은 것은 정리 첫 문장에서 답한다.
        // 영상 없이 말로는 배우가 물은 말이면 상한이어도 정리로 덮지 않고 답한다 — 영상이 없어 배우 물음이 코칭의 재료다. 응답 상한(ReplyBudget.PURPOSE)은 그대로 정리한다.
        boolean talkAnswer = purpose.conversational() && ANSWER.equals(turn.doing());
        if (purpose != Purpose.EVALUATE && !turn.wrap() && !turn.end() && !talkAnswer && history.questions() >= MAX_QUESTIONS) {
            turn = Turn.directing(purpose, label, false, turn.answeredStep(), dontKnow);
            if (kind == PracticeLoopRouter.Kind.QUESTION || kind == PracticeLoopRouter.Kind.EVALUATION) turn = turn.asking();
        }
        if (dontKnow) turn = turn.notKnowing();
        // 분류가 놓쳐도 배우 말에 물음("왜요?", "무슨 뜻이에요?")이 있으면 먼저 답하게 한다.
        boolean asks = classified != null && classified.alsoAsked() || asksSomething(actorText);
        return asks && !answering ? turn.asking() : turn;
    }
    /** 영상 없이 말로: 정리한 뒤 배우가 물어 답만 하는 응답. */
    public static boolean answersAfterWrap(Turn turn) {
        return turn != null && turn.purpose().conversational() && WRAP.equals(turn.step()) && ANSWER.equals(turn.doing());
    }
    /** 정리 뒤 배우 말이 코치에게 묻는 말인가(물음·평가 요청·방법 요청, 또는 물음표·"어떻게 해요"). */
    static boolean asksAfterWrap(PracticeLoopRouter.Kind kind, String actorText) {
        return kind == PracticeLoopRouter.Kind.QUESTION || kind == PracticeLoopRouter.Kind.EVALUATION
                || kind == PracticeLoopRouter.Kind.METHOD || asksSomething(actorText);
    }
    /** 배우 말에 코치에게 묻는 말이 있는가. */
    public static boolean asksSomething(String actorText) {
        if (actorText == null) return false;
        String text = actorText.replaceAll("\\s+", "");
        return text.contains("?") || text.contains("왜요") || text.contains("왜그래") || text.contains("무슨뜻") || text.contains("뭔뜻")
                || text.contains("어떻게해요") || text.contains("어떻게하는") || text.contains("어케");
    }
    /** 처음 막히면 쉽게 다시 묻고, 또 막히면 코치가 답 하나를 내놓는다. */
    private static Turn stay(Purpose purpose, String current, int stays, String label, boolean chip) {
        return Turn.staying(purpose, current, stays >= 1 ? PROPOSE : EASY, label, chip);
    }
    private static Turn advance(Purpose purpose, PurposeHistory history, int index, String label, boolean chip,
            String answeredStep, String actorText) {
        String current = purpose.steps.get(index);
        if (purpose.character() && (VIEW.equals(current) || CELL.equals(current))) {
            if (history.cells() < MAX_CELLS && history.filledCells() < CELLS.size()) {
                return Turn.moving(purpose, CELL, label, chip, answeredStep);
            }
            return Turn.moving(purpose, WRAP, label, chip, answeredStep);
        }
        // 막힌 곳을 말하면서 대사까지 짚었으면 어느 대사인지 다시 묻지 않는다.
        if (purpose == Purpose.STUCK && REASON.equals(current) && mentionsLine(history.lines(), actorText)) {
            return Turn.moving(purpose, SEEN, label, chip, answeredStep);
        }
        // 영상 없이: 막힌 곳을 말하면서 대사를 따왔으면 어느 대사인지 다시 묻지 않고 방법으로 간다.
        if (purpose == Purpose.TALK_STUCK && REASON.equals(current) && QUOTED_BY_ACTOR.matcher(actorText == null ? "" : actorText).find()) {
            return Turn.moving(purpose, METHOD, label, chip, answeredStep);
        }
        String next = purpose.steps.get(Math.min(index + 1, purpose.steps.size() - 1));
        return Turn.moving(purpose, next, label, chip, answeredStep);
    }
    private static int index(Purpose purpose, PurposeHistory history) {
        return Math.max(0, Math.min(purpose.steps.size() - 1, history.step()));
    }
    private static String current(Purpose purpose, PurposeHistory history) {
        return purpose.steps.get(index(purpose, history));
    }
    /** 배우가 따옴표로 대사를 따왔거나(받아 적은 대사에 없어도) 받아 적은 대사를 그대로 말했는가. */
    static boolean mentionsLine(List<String> lines, String actorText) {
        if (actorText == null) return false;
        if (QUOTED_BY_ACTOR.matcher(actorText).find()) return true;
        String said = CoachReplyText.compact(actorText);
        for (String line : lines) {
            String text = CoachReplyText.compact(line);
            // 받아 적은 대사와 배우가 쓴 말이 조금 달라도("좀 가르쳐 줘" / "가르쳐 줘 비결이 뭐야") 네 글자 이상 겹치면 짚은 것이다.
            if (text.length() >= 2 && (said.contains(text) || CoachReplyText.longestCommon(text, said) >= Math.min(4, text.length()))) return true;
        }
        return false;
    }
    private static final Pattern QUOTED_BY_ACTOR = Pattern.compile("[\"“'‘「『][^\"”'’」』]{2,}[\"”'’」』]");
    /** 「잘 모르겠어요」만 쓴 말. 무엇을 모르는지 말했으면(「뭘 원하는지 모르겠어요」) 답이다. */
    private static final Pattern BARE_DONT_KNOW = Pattern.compile("\\s*(잘|전혀|아직|글쎄요?|음+)?\\s*모르겠(어요|어|다|네요|습니다)?[\\s.~!…ㅠㅜ]*");
    /**
     * 연습할 대본·대사가 없다는 말(띄어쓰기를 지우고 본다). 상대 대사가 없다는 말, 대사 없는 장면·연기, 대사가 없어지는 느낌은
     * 대본이 없다는 뜻이 아니다.
     */
    private static final Pattern NO_SCRIPT = Pattern.compile(
            "(?<!상대|상대방|상대역)(대본|대사)(이|가|은|는|도)?(아직|하나도|전혀|따로)?없(?!이|어지|어졌|는장면|는부분|는연기|는역|는인물|는게아니|는건아니)"
            + "|(대본|대사|작품)(을|를|은|는|도)?(아직)?(어디서|어디에서|어떻게|뭘로|뭐로)(골라|고르|고를|구해|구하|구할|찾|정해|정하|정할)"
            + "|(대본|대사)(을|를|은|는|도)?(아직)?(못|안)(구했|구해|골랐|골라|정했|정해)");

    /** 배우 말이 연습할 대본·대사가 아직 없다는 뜻인가(SOMA-1291). */
    static boolean noScript(String actorText) {
        return actorText != null && NO_SCRIPT.matcher(actorText.replaceAll("\\s+", "")).find();
    }
    /** 인물 카드 여섯 칸(우타 하겐의 질문 축): {모델이 쓰는 이름, key, 영어 화면의 이름}. 순서가 화면 순서다. */
    public static final List<String[]> CELLS = List.of(new String[] {"누구", "who", "Who"},
            new String[] {"직전 상황", "before", "Just before"}, new String[] {"관계", "relation", "Relationship"},
            new String[] {"바라는 것", "want", "Wants"}, new String[] {"막는 것", "obstacle", "In the way"},
            new String[] {"하는 일", "action", "Does"});
}
