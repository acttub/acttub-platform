package com.acttub.actingapi.coaching.coach.app;

import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.CARD;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.METHOD;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.REASON;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.LINE;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.SEEN;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.VIEW;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.CELL;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.CONCERN_STEP;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.NEED;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.HEAR;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.TRY;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.WRAP;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.INTENT;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.ANSWER;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.ACCEPT;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.EASY;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.PROPOSE;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.ANOTHER_CARD;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.DONT_KNOW;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.FIX_TOGETHER;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.ANOTHER;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.answersAfterWrap;
import static com.acttub.actingapi.coaching.coach.domain.PurposeRouter.CELLS;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.platform.web.OutputLanguage;
import com.acttub.actingapi.coaching.coach.domain.CoachReplyText;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter;
import com.acttub.actingapi.coaching.coach.domain.PurposeHistory;
import com.acttub.actingapi.coaching.coach.domain.PurposeRouter;
import com.acttub.actingapi.coaching.coach.domain.PurposeRouter.Purpose;
import com.acttub.actingapi.coaching.coach.domain.PurposeRouter.Turn;

/**
 * 목적별 코칭(SOMA-719). 앱이 코칭을 시작할 때 고른 세션 목적(평가 받기·막힌 곳 풀기·인물 이해하기)마다 대화 단계와
 * 프롬프트가 다르다. 목적이 없는 회차(옛 앱)는 이 갈래를 타지 않고 지금 연습 루프 그대로다.
 *
 * <p>단계는 <b>코드가</b> 정한다. 배우가 직전 코치 답의 버튼을 그대로 눌렀으면 분류 AI 없이 단계 답으로 보고(속도·비용),
 * 직접 썼으면 지금 분류 AI({@link DirectVideoPracticeLoop#classified})가 나눈 종류로 정한다(정하는 일은 domain 의 {@link PurposeRouter}). 모델은 정해진 단계의 말과 숨은 칸만 쓴다.
 *
 * <p>모델 출력의 숨은 칸: {@code <보기>}(답 버튼, 최대 3개, 줄 머리에 영상 시간을 붙일 수 있다), {@code <카드>}(평가 결과),
 * {@code <인물 카드>}(인물 여섯 칸), {@code <장면>}(배우가 바로잡은 장면), {@code <다음 테이크>}(정리의 행동 한 줄).
 * 서버가 걷어 내 상태 {@code purpose_loop} 에 두고 응답의 {@code purpose} 로 내보낸다. 코치 말에는 남지 않는다.
 */
public final class PurposeLoop {
    private PurposeLoop() {}

    static final String STATE_KEY = "purpose_loop";

    /** 이 회차의 목적. 목적이 없으면 {@code null}. */
    static Purpose of(CoachSessionSnapshot session) {
        return session == null ? null : Purpose.of(session.sessionPurpose());
    }

    private static final Map<String, String> STEP_NAMES = Map.ofEntries(
            Map.entry(CARD, "결과 카드"), Map.entry(INTENT, "하려던 것"), Map.entry(METHOD, "방법 고르기"),
            Map.entry(REASON, "어떻게 막혔는지"), Map.entry(LINE, "어느 대사인지"), Map.entry(SEEN, "그곳에서 본 것"),
            Map.entry(VIEW, "어떤 사람으로 봤는지"), Map.entry(CELL, "인물 카드 채우기"), Map.entry(WRAP, "정리"),
            Map.entry(CONCERN_STEP, "어떤 고민인지"), Map.entry(NEED, "무엇이 필요한지"),
            Map.entry(HEAR, "녹음에서 들린 것"), Map.entry(TRY, "그 대사에서 해 볼 것"));

    /**
     * 직전 코치 답이 내준 버튼 중 배우 말과 글이 같은 것(줄 머리의 영상 시간은 빼고 비교한다). 없으면 {@code null}.
     * 고정 버튼은 화면에 어느 말로 보였든 서버가 읽는 값({@link PurposeRouter#DONT_KNOW} 등)으로 돌려준다.
     */
    static String pressed(JsonNode state, String actorText) {
        if (actorText == null) return null;
        String text = actorText.strip();
        if (text.isEmpty()) return null;
        for (JsonNode choice : loop(state).path("choices")) {
            String label = LenientJson.asText(choice.path("label"), "");
            if (!label.isEmpty() && (label.equals(text) || withoutTime(label).equals(withoutTime(text)))) return PurposeRouter.meaning(label);
        }
        return null;
    }

    /** 목적별 코칭 상태({@link #STATE_KEY} 아래)를 한 번 읽는다. 상태가 없으면 모든 칸이 처음 값이다. */
    static PurposeHistory history(JsonNode state) {
        ObjectNode loop = loop(state);
        var lines = new ArrayList<String>();
        JsonNode stored = loop.path("lines");
        if (stored.isArray()) for (JsonNode line : stored) lines.add(LenientJson.asText(line.path("text"), ""));
        return new PurposeHistory(LenientJson.asInt(loop.path("step"), 0), LenientJson.asInt(loop.path("stays"), 0),
                LenientJson.asInt(loop.path("dont_knows"), 0), LenientJson.asInt(loop.path("another"), 0),
                LenientJson.asInt(loop.path("questions"), 0), LenientJson.asInt(loop.path("cells"), 0),
                loop.path("character_card").path("cells").size(), lines, resumedAt(loop));
    }

    /** 대화를 다시 연 시점의 코치 응답 수. 다시 연 적이 없으면 -1. */
    static int resumedAt(JsonNode loop) {
        return loop == null ? -1 : LenientJson.asInt(loop.path(PracticeLoopRouter.RESUMED_AT), -1);
    }

    // ---- 모델 출력 ----

    private static final Pattern CHOICES = Pattern.compile("(?s)<보기>(.*?)(?:</보기>|$)");
    private static final Pattern CARD_TAG = Pattern.compile("(?s)<카드>(.*?)(?:</카드>|$)");
    private static final Pattern CHARACTER_CARD = Pattern.compile("(?s)<인물 카드>(.*?)(?:</인물 카드>|$)");
    private static final Pattern SCENE = Pattern.compile("(?s)<장면>(.*?)(?:</장면>|$)");
    private static final Pattern BULLET = Pattern.compile("^\\s*(?:[-•*·]|\\d+[.)])\\s*");
    private static final Pattern TIMED_LINE = Pattern.compile("(\\d{1,2}):(\\d{2})\\s*[\"“「『]([^\"”」』]{1,40})[\"”」』]");
    private static final int CHOICE_MAX = 3;
    private static final int CHOICE_LENGTH = 30;
    private static final int LINES_MAX = 8;

    /** 걷어 낸 숨은 칸. 없는 칸은 {@code null}(버튼은 빈 목록). */
    record Output(List<PurposeView.Choice> choices, ObjectNode card, ObjectNode characterCard, ObjectNode scene) { }

    /**
     * 보기 끝에 완성 글자 바로 뒤로 붙은 낱자모(ㄱ-ㅎ·ㅏ-ㅣ) — 모델이 남긴 오타다(10/28 dev 「객관적인 상태가 궁금해요ㄴ」).
     * 띄어 쓴 「ㅋㅋ」 같은 것은 건드리지 않는다.
     */
    private static final Pattern STRAY_JAMO = Pattern.compile("([\\uAC00-\\uD7A3])[\\u3131-\\u318E]+$");
    /** 버튼 글자에 모델이 붙인 이모지·기호(📂 ❤️ 등). 문장 부호(~ ? !)는 남는다. */
    private static final Pattern SYMBOL = Pattern.compile("[\\p{So}\\p{Sk}\\p{Cs}\\uFE0F\\u200D\\u20E3]");

    static Output extract(String raw) {
        String text = raw == null ? "" : raw;
        var choices = new ArrayList<PurposeView.Choice>();
        Matcher m = CHOICES.matcher(text);
        if (m.find()) {
            String body = m.group(1);
            int tag = body.indexOf('<'); // </보기> 없이 뒤 칸(<인물 카드> 등)이 이어지면 거기서 끊는다
            if (tag >= 0) body = body.substring(0, tag);
            for (String line : body.split("\\R")) {
                String label = BULLET.matcher(line).replaceFirst("").strip();
                Integer at = null;
                Lead lead = leadTime(label);
                if (lead != null) {
                    at = lead.seconds();
                    label = label.substring(lead.end()).strip();
                }
                label = SYMBOL.matcher(label).replaceAll("").strip();
                label = STRAY_JAMO.matcher(label).replaceFirst("$1").strip();
                if (label.isEmpty() || "직접 쓰기".equals(label) || DONT_KNOW.equals(PurposeRouter.meaning(label))) continue;
                if (label.length() > CHOICE_LENGTH) label = label.substring(0, CHOICE_LENGTH).strip();
                final String kept = label;
                if (choices.stream().noneMatch(c -> c.label().equals(kept))) choices.add(new PurposeView.Choice(kept, at));
                if (choices.size() == CHOICE_MAX) break;
            }
        }
        ObjectNode card = null;
        m = CARD_TAG.matcher(text);
        if (m.find()) card = cardOf(m.group(1).trim());
        ObjectNode character = null;
        m = CHARACTER_CARD.matcher(text);
        if (m.find()) character = characterCard(m.group(1).trim());
        ObjectNode scene = null;
        m = SCENE.matcher(text);
        if (m.find()) scene = sceneLine(m.group(1).trim());
        return new Output(List.copyOf(choices), card, character, scene);
    }

    /** 평가 결과 카드: 「잘 된 곳: 0:12 …」「아쉬운 곳: 0:31 …」「다음 테이크: …」. 없는 칸은 빠진다. */
    static ObjectNode cardOf(String body) {
        ObjectNode card = JsonNodeFactory.instance.objectNode();
        for (String[] pair : new String[][] {{"잘 된 곳", "good"}, {"아쉬운 곳", "issue"}, {"다음 테이크", "next"}}) {
            String value = PracticeLoopRouter.statusField(body, pair[0]);
            if (value.isBlank() || value.startsWith("없음")) continue;
            ObjectNode item = card.putObject(pair[1]);
            Lead lead = leadTime(value);
            if (lead != null) {
                item.put("at", lead.seconds());
                value = value.substring(lead.end()).strip();
            } else {
                item.putNull("at");
            }
            item.put("text", value);
        }
        return card.isEmpty() ? null : card;
    }

    /**
     * 새 결과 카드를 앞 카드에 합친다. 모델이 같은 줄을 시간 없이 다시 쓰면 앞 시간을 살린다. 정리에서는 잘 된 곳·아쉬운 곳을
     * 앞 카드 그대로 두고(정리가 고친 곳을 바꾸지 않는다) 다음 테이크만 받는다.
     */
    static ObjectNode mergeCard(JsonNode previous, ObjectNode fresh, boolean wrap) {
        if (!(previous instanceof ObjectNode old)) return fresh;
        ObjectNode merged = old.deepCopy();
        for (String key : List.of("good", "issue", "next")) {
            if (!fresh.has(key)) continue;
            ObjectNode item = ((ObjectNode) fresh.get(key)).deepCopy();
            JsonNode before = old.path(key);
            // 정리는 대화에서 배우가 바로잡은 것을 반영해 줄을 고쳐 쓸 수 있다. 같은 곳이므로 시간이 빠졌으면 앞 시간을 살린다.
            if (item.path("at").isNull() && before.path("at").isNumber()
                    && (wrap || LenientJson.asText(before.path("text"), "").equals(LenientJson.asText(item.path("text"), "")))) {
                item.put("at", LenientJson.asInt(before.path("at")));
            }
            merged.set(key, item);
        }
        return merged;
    }
    private static final List<String> SOURCES = List.of("내 말", "대본", "같이 찾음", "영상");

    /** 인물 카드: 「누구: 상처 줄까 봐 망설이는 사람 (내 말)」 같은 줄. 빈 칸·없음·모름은 빠진다. */
    static ObjectNode characterCard(String body) {
        ObjectNode card = JsonNodeFactory.instance.objectNode();
        ArrayNode cells = card.putArray("cells");
        for (String[] cell : CELLS) {
            String value = PracticeLoopRouter.statusField(body, cell[0]);
            if (value.isBlank() || value.startsWith("없음") || value.startsWith("모름") || value.startsWith("빈 칸")) continue;
            String[] split = splitSource(value);
            value = split[0];
            String source = split[1];
            if (value.isBlank()) continue;
            ObjectNode item = cells.addObject();
            item.put("key", cell[1]);
            item.put("label", cell[0]);
            item.put("value", value);
            item.put("source", source);
        }
        return cells.isEmpty() ? null : card;
    }

    /** 첫 응답 설계의 「장면: 상황 | 인물 | 상대」. 줄이 없으면 {@code null}. */
    static ObjectNode scene(String design) {
        String line = PracticeLoopRouter.statusField(design, "장면");
        return line.isBlank() || line.startsWith("없음") ? null : sceneLine(line);
    }

    private static ObjectNode sceneLine(String line) {
        String[] parts = line.strip().split("\\|", -1);
        if (parts.length < 2) return null;
        ObjectNode scene = JsonNodeFactory.instance.objectNode();
        scene.put("situation", part(parts, 0));
        scene.put("character", part(parts, 1));
        scene.put("partner", part(parts, 2));
        return scene;
    }

    private static String part(String[] parts, int index) {
        if (index >= parts.length) return "";
        String value = unbracket(parts[index]);
        return value.startsWith("모름") || value.startsWith("없음") || value.startsWith("알 수 없") ? "" : value;
    }

    /** 첫 응답 설계의 「대사 시간: 0:03 "가르쳐 줘" / 0:12 "취소해"」. 대사가 확인되지 않았으면 빈 목록. */
    static ArrayNode lines(String design) {
        ArrayNode lines = JsonNodeFactory.instance.arrayNode();
        if (PracticeLoopRouter.statusField(design, "대사 확인").startsWith("확인 안 됨")) return lines;
        String field = PracticeLoopRouter.statusField(design, "대사 시간");
        Matcher m = TIMED_LINE.matcher(field);
        while (m.find() && lines.size() < LINES_MAX) {
            String text = m.group(3).strip();
            if (text.isEmpty()) continue;
            lines.addObject().put("at", Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2))).put("text", text);
        }
        return lines;
    }

    private static String withoutTime(String label) {
        if (label == null) return "";
        Lead lead = leadTime(label);
        return (lead == null ? label : label.substring(lead.end())).strip();
    }

    /** 줄 머리 영상 시간의 초와 그 뒤 위치. */
    record Lead(int seconds, int end) { }

    /**
     * 줄 머리의 영상 시간("0:12", "[0:12]", "(1:05)", "0:11-0:35")을 읽는다. 구간이면 시작 시간만 쓴다. 없으면 {@code null}.
     * 정규식 대신 앞에서부터 한 번만 읽는다(되짚기 없음).
     */
    static Lead leadTime(String text) {
        if (text == null) return null;
        int i = spaces(text, 0);
        if (i < text.length() && (text.charAt(i) == '[' || text.charAt(i) == '(')) i = spaces(text, i + 1);
        int[] first = clock(text, i);
        if (first == null) return null;
        i = first[1];
        int dash = spaces(text, i);
        if (dash < text.length() && "-~–".indexOf(text.charAt(dash)) >= 0) {
            int[] second = clock(text, spaces(text, dash + 1));
            if (second != null) i = second[1];
        }
        i = spaces(text, i);
        if (i < text.length() && (text.charAt(i) == ']' || text.charAt(i) == ')')) i++;
        return new Lead(first[0], spaces(text, i));
    }

    /** {@code at} 부터 "m:ss"·"mm:ss" 를 읽는다: {초, 끝 위치}. 없으면 {@code null}. */
    private static int[] clock(String text, int at) {
        int i = at;
        int minutes = 0;
        while (i < text.length() && i - at < 2 && digit(text.charAt(i))) minutes = minutes * 10 + (text.charAt(i++) - '0');
        if (i == at || i + 2 >= text.length() || text.charAt(i) != ':') return null;
        if (!digit(text.charAt(i + 1)) || !digit(text.charAt(i + 2))) return null;
        int end = i + 3;
        if (end < text.length() && digit(text.charAt(end))) return null;
        return new int[] {minutes * 60 + (text.charAt(i + 1) - '0') * 10 + (text.charAt(i + 2) - '0'), end};
    }

    private static boolean digit(char c) {
        return c >= '0' && c <= '9';
    }

    private static int spaces(String text, int at) {
        int i = at;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) i++;
        return i;
    }

    /** "한 구절 (내 말)" → {한 구절, 내 말}. 출처가 없거나 모르는 말이면 {그대로, 같이 찾음}. */
    static String[] splitSource(String value) {
        String text = value.strip();
        if (text.endsWith(")") || text.endsWith("）")) {
            int open = Math.max(text.lastIndexOf('('), text.lastIndexOf('（'));
            if (open >= 0) {
                String inner = text.substring(open + 1, text.length() - 1).strip();
                if (SOURCES.contains(inner)) return new String[] {text.substring(0, open).strip(), inner};
            }
        }
        return new String[] {text, "같이 찾음"};
    }

    /** 양식의 대괄호를 남겼으면 벗긴다. */
    private static String unbracket(String value) {
        String text = value.strip();
        if (text.startsWith("[")) text = text.substring(1);
        if (text.endsWith("]")) text = text.substring(0, text.length() - 1);
        return text.strip();
    }

    // ---- 상태 ----

    static ObjectNode loop(JsonNode state) {
        if (state instanceof ObjectNode object && object.get(STATE_KEY) instanceof ObjectNode loop) return loop;
        return JsonNodeFactory.instance.objectNode();
    }

    private static ObjectNode writable(ObjectNode state) {
        if (state.get(STATE_KEY) instanceof ObjectNode loop) return loop;
        return state.putObject(STATE_KEY);
    }

    /** 첫 응답 뒤: 목적·첫 단계·장면·대사·버튼·카드를 둔다. */
    static void rememberOpening(ObjectNode state, Purpose purpose, Output output, String design, boolean korean) {
        ObjectNode loop = writable(state);
        loop.put("purpose", purpose.id);
        loop.put("step", 0);
        loop.put("stays", 0);
        loop.put("cells", 0);
        loop.put("questions", purpose == Purpose.EVALUATE ? 0 : 1);
        ObjectNode scene = scene(design);
        if (scene != null) loop.set("scene", scene);
        loop.set("lines", lines(design));
        if (output.card() != null) loop.set("card", output.card());
        if (output.characterCard() != null) loop.set("character_card", named(output.characterCard(), korean));
        putChoices(loop, purpose == Purpose.EVALUATE ? cardChoices(loop, korean) : withDontKnow(output.choices(), korean));
    }

    /** 둘째 응답부터: 단계를 옮기고 이번 답의 버튼·카드·장면을 둔다. 정리의 행동 한 줄은 결과 카드의 다음 테이크가 된다. */
    static void remember(ObjectNode state, Turn turn, Output output, String take, boolean korean) {
        remember(state, turn, output, korean);
        if (!turn.wrap() || take == null || take.isBlank() || turn.purpose().character()) return;
        ObjectNode loop = writable(state);
        ObjectNode card = loop.get("card") instanceof ObjectNode existing ? existing : loop.putObject("card");
        card.putObject("next").putNull("at").put("text", take.strip());
    }

    static void remember(ObjectNode state, Turn turn, Output output, boolean korean) {
        ObjectNode loop = writable(state);
        int index = turn.purpose().steps.indexOf(turn.step());
        if (index >= 0) loop.put("step", index);
        loop.put("stays", turn.advanced() ? 0 : LenientJson.asInt(loop.path("stays"), 0) + 1);
        if (CELL.equals(turn.doing())) loop.put("cells", LenientJson.asInt(loop.path("cells"), 0) + 1);
        if (turn.dontKnow()) loop.put("dont_knows", LenientJson.asInt(loop.path("dont_knows"), 0) + 1);
        if (!turn.wrap() && !turn.end()) loop.put("questions", LenientJson.asInt(loop.path("questions"), 0) + 1);
        if (ANOTHER_CARD.equals(turn.doing())) loop.put("another", LenientJson.asInt(loop.path("another"), 0) + 1);
        if (output.card() != null) loop.set("card", mergeCard(loop.get("card"), output.card(), turn.wrap()));
        if (output.characterCard() != null) loop.set("character_card", named(output.characterCard(), korean));
        if (output.scene() != null) loop.set("scene", output.scene());
        // 영상 없이 말로 정리 뒤 답(answerAfterWrap)은 묻지 않는 답이라 「잘 모르겠어요」도 붙이지 않는다(10/27 dev 재생).
        if (turn.wrap() || turn.end() || answersAfterWrap(turn)) putChoices(loop, List.of());
        else if (CARD.equals(turn.step())) putChoices(loop, cardChoices(loop, korean));
        else if (METHOD.equals(turn.step())) putChoices(loop, withDontKnow(untimed(output.choices()), korean));
        else putChoices(loop, withDontKnow(output.choices(), korean));
    }

    /** 배우가 단계 질문에 답한 말을 그 단계 이름으로 남긴다(다음 응답의 재료). */
    static void rememberAnswer(ObjectNode state, String step, String actorText) {
        if (step == null || actorText == null || actorText.isBlank()) return;
        ObjectNode loop = writable(state);
        ObjectNode answers = loop.get("answers") instanceof ObjectNode existing ? existing : loop.putObject("answers");
        answers.put(step, actorText.strip().replaceAll("\\s+", " "));
    }

    // ---- 노트 ----

    /** 노트 요약에 먼저 올리는 인물 카드 칸. 바라는 것·막는 것이 장면에 가장 쓸모 있다. 나머지는 화면 순서. */
    private static final List<String> NOTE_CELLS = List.of("want", "obstacle", "who", "before", "relation", "action");
    /** 배우가 말했거나 같이 찾은 칸만 배우 말로 인용한다. 대본·영상에서 온 칸은 배우 말이 아니다. */
    private static final List<String> ACTOR_SOURCES = List.of("내 말", "같이 찾음");

    /**
     * 목적별 코칭 노트의 요약 인용을 {@code max} 개까지 채운다(SOMA-1051). 연습 루프 분류의 인용이 이미 있으면 그 뒤에 붙는다.
     * 인물 이해하기는 배우가 채운 인물 카드 칸(「바라는 것: …」), 다른 목적은 단계별 배우 답(「잘 모르겠어요」 같은 짧은 답·정리 뒤 물음 제외).
     * {@code source_ref} 는 그 말이 든 배우 턴, 없으면 마지막 코치 턴.
     */
    static void addNoteQuotes(CoachSessionSnapshot session, ArrayNode quotes, int max) {
        JsonNode loop = loop(session.coachingState());
        var picked = new ArrayList<String[]>(); // {인용, 배우 턴에서 찾을 말}
        for (String key : NOTE_CELLS) {
            for (JsonNode cell : loop.path("character_card").path("cells")) {
                if (!key.equals(LenientJson.asText(cell.path("key"))) || !ACTOR_SOURCES.contains(LenientJson.asText(cell.path("source")))) continue;
                String value = LenientJson.asText(cell.path("value"));
                picked.add(new String[] {LenientJson.asText(cell.path("label")) + ": " + value, value});
            }
        }
        for (var answer : loop.path("answers").properties()) {
            String text = LenientJson.asText(answer.getValue(), "").strip();
            if (WRAP.equals(answer.getKey()) || text.isEmpty() || PracticeLoopRouter.isVague(text)) continue;
            picked.add(new String[] {text, text});
        }
        var turns = session.turns();
        for (String[] quote : picked) {
            if (quotes.size() >= max) return;
            int at = -1;
            for (int i = turns.size() - 1; i >= 0 && at < 0; i--) {
                var turn = turns.get(i);
                if ("actor".equals(turn.role()) && turn.text() != null && CoachReplyText.compact(turn.text()).contains(CoachReplyText.compact(quote[1]))) at = i;
            }
            for (int i = turns.size() - 1; i >= 0 && at < 0; i--) if (turns.get(i).byCoach()) at = i;
            quotes.addObject().put("quote", quote[0]).put("kind", "actor")
                    .put("source_ref", CoachTurns.turnId(session, Math.max(at, 0)));
        }
    }

    /** 인물 카드의 칸 이름은 화면이 그대로 그린다. 한국어가 아닌 대화에는 영어 이름을 둔다. */
    private static ObjectNode named(ObjectNode card, boolean korean) {
        if (korean) return card;
        for (JsonNode cell : card.path("cells")) {
            CELLS.stream().filter(names -> names[1].equals(LenientJson.asText(cell.path("key")))).findFirst()
                    .ifPresent(names -> ((ObjectNode) cell).put("label", names[2]));
        }
        return card;
    }

    private static List<PurposeView.Choice> cardChoices(JsonNode loop, boolean korean) {
        var choices = new ArrayList<PurposeView.Choice>();
        choices.add(new PurposeView.Choice(PurposeRouter.shown(FIX_TOGETHER, korean), null));
        if (LenientJson.asInt(loop.path("another"), 0) < 1) choices.add(new PurposeView.Choice(PurposeRouter.shown(ANOTHER, korean), null));
        return choices;
    }

    /** 방법 버튼은 대사가 아니라 하는 일이라 영상 시간이 없다. */
    private static List<PurposeView.Choice> untimed(List<PurposeView.Choice> choices) {
        return choices.stream().map(choice -> new PurposeView.Choice(choice.label(), null)).toList();
    }

    private static List<PurposeView.Choice> withDontKnow(List<PurposeView.Choice> choices, boolean korean) {
        var all = new ArrayList<>(choices);
        all.add(new PurposeView.Choice(PurposeRouter.shown(DONT_KNOW, korean), null));
        return all;
    }

    private static void putChoices(ObjectNode loop, List<PurposeView.Choice> choices) {
        ArrayNode array = loop.putArray("choices");
        for (PurposeView.Choice choice : choices) {
            ObjectNode item = array.addObject();
            item.put("label", choice.label());
            if (choice.at() == null) item.putNull("at");
            else item.put("at", choice.at());
        }
    }

    /** 화면이 그리는 값을 저장된 목적과 대화 상태에서 만든다. 목적이 없으면 {@code null}. */
    public static PurposeView view(String sessionPurpose, JsonNode state) {
        Purpose purpose = Purpose.of(sessionPurpose);
        if (purpose == null) return null;
        JsonNode loop = state == null ? null : state.path(STATE_KEY);
        if (loop == null || !loop.isObject()) {
            return new PurposeView(purpose.id, purpose.steps.getFirst(), List.of(), null, List.of(), null, null);
        }
        int index = Math.max(0, Math.min(purpose.steps.size() - 1, LenientJson.asInt(loop.path("step"), 0)));
        var choices = new ArrayList<PurposeView.Choice>();
        for (JsonNode choice : loop.path("choices")) {
            choices.add(new PurposeView.Choice(LenientJson.asText(choice.path("label"), ""), secondsAt(choice.path("at"))));
        }
        PurposeView.Scene scene = null;
        if (loop.path("scene").isObject()) {
            JsonNode s = loop.path("scene");
            scene = new PurposeView.Scene(LenientJson.asText(s.path("situation"), ""), LenientJson.asText(s.path("character"), ""), LenientJson.asText(s.path("partner"), ""));
        }
        var lines = new ArrayList<PurposeView.Line>();
        for (JsonNode line : loop.path("lines")) {
            lines.add(new PurposeView.Line(LenientJson.asInt(line.path("at"), 0), LenientJson.asText(line.path("text"), "")));
        }
        PurposeView.Card card = null;
        if (loop.path("card").isObject()) {
            JsonNode c = loop.path("card");
            card = new PurposeView.Card(cardItem(c.path("good")), cardItem(c.path("issue")), cardItem(c.path("next")));
        }
        PurposeView.CharacterCard characterCard = null;
        if (loop.path("character_card").path("cells").isArray()) {
            var cells = new ArrayList<PurposeView.Cell>();
            for (JsonNode cell : loop.path("character_card").path("cells")) {
                cells.add(new PurposeView.Cell(LenientJson.asText(cell.path("key"), ""), LenientJson.asText(cell.path("label"), ""),
                        LenientJson.asText(cell.path("value"), ""), LenientJson.asText(cell.path("source"), "")));
            }
            characterCard = new PurposeView.CharacterCard(List.copyOf(cells));
        }
        return new PurposeView(purpose.id, purpose.steps.get(index), List.copyOf(choices), scene, List.copyOf(lines),
                card, characterCard);
    }

    private static PurposeView.CardItem cardItem(JsonNode node) {
        if (node == null || !node.isObject()) return null;
        return new PurposeView.CardItem(secondsAt(node.path("at")), LenientJson.asText(node.path("text"), ""));
    }

    private static Integer secondsAt(JsonNode node) {
        return node != null && node.isNumber() ? LenientJson.asInt(node) : null;
    }

    /** 상태 칸. 노트·응답 상한이 읽는 「배우의 말」「할 일」「다음 테이크」 칸 이름은 연습 루프와 같다. */
    static String status(Turn turn, String nextTake) {
        var lines = new ArrayList<String>();
        lines.add("목적: " + turn.purpose().id);
        lines.add("배우의 말: " + turn.kindLabel());
        lines.add("단계: " + turn.step());
        lines.add("할 일: " + (turn.wrap() ? PracticeLoopRouter.WRAP_UP : turn.end() ? PracticeLoopRouter.END : turn.doing()));
        lines.add("다음 테이크: " + (nextTake == null || nextTake.isBlank() ? "없음" : nextTake));
        return String.join("\n", lines);
    }

    // ---- 프롬프트 ----

    /**
     * 목적별 코칭의 지시문은 한국어 하나다. 한국어가 아닌 대화에는 맨 끝에 답할 말({@link OutputLanguage})과, 서버가 읽는
     * 숨은 칸 이름은 한국어로 두라는 말을 붙인다.
     */
    private static String answerIn(Locale language) {
        String directive = OutputLanguage.directiveFor(language);
        return directive.isEmpty() ? "" : directive + DirectVideoPrompts.purposeResource("output-language");
    }

    static String firstPrompt(Purpose purpose, Locale language) {
        return DirectVideoPrompts.purposeResource("first-common") + talkMode(purpose)
                + "\n\n" + DirectVideoPrompts.purposeResource(purpose.dir + "/first") + answerIn(language);
    }

    static String turnPrompt() {
        return DirectVideoPrompts.purposeResource("turn");
    }

    /** 목적에 맞는 둘째 응답부터의 공통 지시. 영상 없이 말로 하는 갈래면 영상 없는 모드 지시를 덧붙인다. */
    static String turnPrompt(Purpose purpose) {
        return turnPrompt() + talkMode(purpose);
    }

    /** 말로 하는 회차의 정해 둔 첫 응답. 모델이 쓰는 첫 응답과 같은 모양(설계·코치 말·보기)이다. */
    static String fixedOpening(Purpose purpose) {
        return DirectVideoPrompts.purposeResource(purpose.dir + "/opening");
    }

    /** 말로 하는 회차의 모델 입력 맨 앞 한 줄(SOMA-745). 저장하지 않는다. */
    static String talkOpening(Purpose purpose) {
        return "(영상 없이 말로 코칭을 시작했어요. 고른 목적: " + label(purpose) + ")";
    }

    /** 영상 없는 모드 지시(SOMA-745). 영상이 있는 갈래면 빈 문자열이다 — 영상 있는 코치의 지시는 한 글자도 바뀌지 않는다. */
    private static String talkMode(Purpose purpose) {
        if (purpose != null && purpose.listen()) return "\n\n" + DirectVideoPrompts.purposeResource("reading/mode");
        return purpose != null && purpose.talk() ? "\n\n" + DirectVideoPrompts.purposeResource("talk/mode") : "";
    }

    /** 이번 응답의 지시: 할 일, 목적의 길, 배우가 단계마다 한 말, 카드, 직전 버튼, 방금 한 말. 한국어가 아니면 끝에 답할 말. */
    static String instruction(Turn turn, JsonNode state, String actorText, Locale language) {
        ObjectNode loop = loop(state);
        var lines = new ArrayList<String>();
        lines.add("[이번 응답]");
        lines.add("목적: " + label(turn.purpose()));
        lines.add("이번 응답이 하는 단계: " + stepName(turn.purpose(), turn.step()));
        lines.add(DirectVideoPrompts.purposeResource(taskFile(turn)));
        lines.add("");
        lines.add(DirectVideoPrompts.purposeResource(turn.purpose().dir + "/path"));
        lines.add("");
        lines.add("재료");
        JsonNode answers = loop.path("answers");
        answers.propertyNames().iterator().forEachRemaining(step -> lines.add("- 배우가 「" + stepName(turn.purpose(), step)
                + "」 질문에 한 답: " + LenientJson.asText(answers.path(step))));
        if (loop.path("scene").isObject()) {
            JsonNode scene = loop.path("scene");
            lines.add("- 장면(AI가 본 것, 배우가 고쳤으면 고친 것): " + LenientJson.asText(scene.path("situation"), "") + " | "
                    + LenientJson.asText(scene.path("character"), "") + " | " + LenientJson.asText(scene.path("partner"), ""));
        }
        if (loop.path("card").isObject()) lines.add("- 지금 결과 카드: " + loop.path("card"));
        if (loop.path("character_card").isObject()) lines.add("- 지금 인물 카드: " + loop.path("character_card"));
        if (loop.path("choices").size() > 0) lines.add("- 직전에 내준 버튼: " + loop.path("choices"));
        // 상황마다 붙는 지시 문장은 다른 지시문처럼 파일에 둔다(purpose/…). 어느 응답에 붙는지만 여기서 정한다.
        if (turn.direct()) {
            // 배우가 방향을 달라고 했다 — 더 묻지 않고 코치가 직접 정해 준다. 무엇으로 정하는지가 영상·말·리딩 녹음마다 다르다.
            lines.add(DirectVideoPrompts.purposeResource(directFile(turn.purpose())));
        }
        if (answersAfterWrap(turn)) lines.add(DirectVideoPrompts.purposeResource("answer-after-wrap"));
        if (turn.asked()) lines.add(DirectVideoPrompts.purposeResource("asked"));
        if (actorText != null && !actorText.isBlank()) {
            lines.add("- 배우가 방금 한 말: " + actorText.strip().replaceAll("\\s+", " ") + (turn.chip() ? " (버튼을 눌렀다)" : ""));
        }
        return String.join("\n", lines) + answerIn(language);
    }

    /** 단계 이름. 영상 없이 말로 하는 인물 이해하기의 첫 질문은 해석이 아니라 작품과 인물을 묻는다(SOMA-1291). */
    private static String stepName(Purpose purpose, String step) {
        if (purpose == Purpose.TALK_CHARACTER && VIEW.equals(step)) return "어떤 작품의 누구인지";
        return STEP_NAMES.getOrDefault(step, step);
    }

    private static String directFile(Purpose purpose) {
        return purpose.listen() ? "reading/direct" : purpose.talk() ? "talk/direct" : "direct";
    }

    private static String taskFile(Turn turn) {
        // 묻지 않는 목적에는 질문을 시키는 공통 할 일을 붙이지 않는다. 단계에 머무는 말은 모두 답만 한다.
        boolean asks = !asksNothing(turn.purpose());
        return switch (turn.doing()) {
            case ANSWER, ACCEPT, EASY, PROPOSE -> asks ? "common/" + turn.doing() : turn.purpose().dir + "/" + ANSWER;
            case METHOD -> (asks ? "common" : turn.purpose().dir) + "/" + METHOD;
            default -> turn.purpose().dir + "/" + turn.doing();
        };
    }

    static String label(Purpose purpose) {
        return switch (purpose) {
            case EVALUATE -> "평가 받기";
            case STUCK -> "막힌 곳 풀기";
            case CHARACTER -> "인물 이해하기";
            case TALK_STUCK -> "막힌 곳 풀기 (영상 없이 말로)";
            case TALK_CHARACTER -> "인물 이해하기 (영상 없이 말로)";
            case CONCERN -> "고민 상담 (영상 없이 말로)";
            case READING -> "리딩 녹음 코칭";
        };
    }

    /** 이번 응답의 길이. 할 일에 더해 함께 붙는 지시(함께 물은 것에 먼저 답하기, 코치가 정해 주기)가 시킨 길이까지 쓴다. */
    static ReplyLength replyLength(Purpose purpose, Turn turn) {
        if (turn == null) return ReplyLength.in(DirectVideoPrompts.purposeResource(purpose.dir + "/first"));
        ReplyLength length = ReplyLength.in(DirectVideoPrompts.purposeResource(taskFile(turn)));
        if (turn.asked()) length = length.longer(ReplyLength.in(DirectVideoPrompts.purposeResource("common/" + ANSWER)));
        if (turn.direct()) length = length.longer(ReplyLength.in(DirectVideoPrompts.purposeResource(directFile(turn.purpose()))));
        return length;
    }

    /** 코치가 묻지 않는 목적. 평가 받기는 답을 먼저 준다(10/20 사용자 결정): 결과 카드 → 방법 버튼 → 정리. */
    static boolean asksNothing(Purpose purpose) {
        return purpose == Purpose.EVALUATE;
    }

    /** 첫 응답을 질문 한 줄로 줄이지 않는 목적. 평가 첫 답은 결과를 짧게 말한다. */
    static boolean keepsWholeOpening(Purpose purpose) {
        // 리딩 녹음(SOMA-791)의 첫 답은 들린 것 한 문장과 질문 한 문장이다. 질문 줄만 남기면 들린 것이 사라진다(10/27 dev 실제 녹음).
        return purpose == Purpose.EVALUATE || purpose == Purpose.READING;
    }
}
