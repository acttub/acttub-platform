package com.acttub.actingapi.coaching.memory.app;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.integration.llm.StructuredJson;
import com.acttub.actingapi.integration.llm.TextValidation;
import com.acttub.actingapi.integration.llm.TextValidator;
import com.acttub.actingapi.coaching.memory.domain.ActorMemoryFields;
import com.acttub.actingapi.coaching.memory.domain.MeaningfulMemoryValue;
import com.acttub.actingapi.coaching.memory.domain.MemoryValue;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.observability.LlmPrompt;
import com.acttub.actingapi.platform.web.PythonText;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import com.acttub.actingapi.platform.json.LenientJson;
import tools.jackson.databind.json.JsonMapper;

/**
 * 연습 하나에서 배우 기억(유저.md)의 칸을 뽑아낸다 — 목표·막히는 지점·코치에게 바라는 것·자주 짚인 버릇·말투
 * (SOMA-603). 다시 말하지 않을 것은 여기서 쓰지 않는다 — 회차가 끝날 때 코드가 덧붙인다.
 *
 * <p><b>성별·나이는 쓰지 않는다.</b> 영상이나 말투에서 추론하는 순간 틀릴 수 있고, 틀린
 * 채로 다음 연습의 전제가 된다.
 *
 * <p><b>뽑아낸 값도 대화와 같은 검사를 통과해야 한다.</b> 기억은 다음 요청의 입력이라
 * 여기가 뚫리면 코치 대화에 걸어둔 검사가 통째로 우회된다. 통과 못 한 칸은 버리고 이전
 * 값을 그대로 둔다 — 빈 값으로 밀어내면 배우가 쓴 것까지 사라진다.
 */
@Component
public final class MemoryExtractor {
    private static final Logger LOG = LoggerFactory.getLogger(MemoryExtractor.class);
    private static final ObjectMapper MAPPER = JsonMapper.builderWithJackson2Defaults().build();

    /** 목표 칸에서만 통과시키는 결과 어휘 (`acting-llm/forbidden.py:ACTOR_GOAL_ALLOWED`). */
    private static final List<String> ACTOR_GOAL_ALLOWED = List.of("합격");


    private static final LinkedHashMap<String, String> FIELD_LABELS = new LinkedHashMap<>();

    static {
        FIELD_LABELS.put("goal", "목표");
        FIELD_LABELS.put("blockage", "막히는 지점");
        FIELD_LABELS.put("wants", "코치에게 바라는 것");
        FIELD_LABELS.put("habits", "자주 짚인 버릇");
        FIELD_LABELS.put("avoid", "다시 말하지 않을 것");
        FIELD_LABELS.put("tone", "말투");
    }

    /** 저장하는 출처. 모델은 칸마다 그 내용이 어디서 왔는지 함께 적고, 배우에게서 나온 것만 남긴다. */
    private static final String ACTOR_WORDS = "actor_words";

    static final String SYSTEM_PROMPT = """
            너는 배우의 연습 기록을 정리하는 사람이다.

            방금 끝난 연습 하나를 읽고, 배우에 대해 **다음 연습까지 가져갈 만한 것**만 골라
            적는다. 아래를 지킨다.

            - **근거가 있는 칸만 적는다.** 이번 연습에서 새로 알게 된 것이 없는 칸은 아예 빼라.
              빈 문자열도 적지 마라. 칸을 빼는 것이 정상이다.
            - **한 줄로 요약해 적는다.** 대사나 배우의 발화를 통째로 옮겨 적지 않는다 — 기억은
              녹취록이 아니다. 차이나 근거를 보여줄 때만 핵심 구절을 짧게 따옴표로 붙인다.
            - **판정하지 않는다.** "말이 빠르다", "뻣뻣하다" 처럼 네가 내린 평가, 약점·개선점,
              마음 상태를 단정하는 말은 적지 않는다. 배우가 스스로 말한 것과 실제로 드러난 것,
              그 관찰 가능한 사실만 남긴다.
            - 칸별로 이렇게 적는다:
              - goal: 이 장면에서 배우가 정리한 목표(인물이 이 장면에서 하려는 것 포함)를 문장 하나로 (배우의
                표현을 살리되 다듬어서). 배우가 목표 칸을 비웠어도 대화에서 **배우가 자기 말로** 이 장면에서 하려는 것을
                말했으면 그것이 목표다. 코치가 낸 말에 배우가 "맞아요"라고만 했으면 적지 않는다. **이 칸은 이 장면에만
                붙는다** — 같은 장면을 이어 찍을 때만 코치가 읽는다
              - blockage: 배우가 스스로 말한 어려움에서, 어디서 반복해서 막히는지를 문장 하나로. 배우가 화면에서
                고른 항목 이름을 옮기지 않는다 — 그건 배우가 누른 버튼이지 배우에 대한 말이 아니다. 코치의 진단은
                옮기지 않는다. 배우가 직접 말한 어려움이 없으면 칸을 뺀다
              - wants: 배우가 코치에게 바란 것(평가해 달라, 방법을 알려 달라, 표정을 봐 달라 등)을
                문장 하나로. 배우의 말을 짧게 따옴표로 붙인다. "(평가 요청)", "(방법 요청)" 으로 분류된 말이 근거다
              - habits: 배우가 맞다고 받아들였거나 스스로 본 버릇만 한두 문장으로 쓴다. 지금까지 쌓인
                기억에 이미 있으면 합쳐서 다시 쓰고, 배우의 한 줄이나 이유가 있으면 짧게 따옴표로 붙인다.
                코치가 짚었지만 배우가 받아들이지 않은 것, 배우가 아니라고 한 것은 적지 않는다.
                "코치는 ~짚었다", "~가 관찰됐다", "코치가 제안했다"처럼 코치의 판단이나 제안을 옮기지 않는다 —
                코치의 짐작은 틀릴 수 있고, 여기 적히면 다음 연습의 코치가 그 짐작을 사실로 읽는다.
                배우가 일부러 한 선택이라고 설명한 것은 버릇이 아니다. "일부러 한 선택: ~"으로 따로 적는다
              - tone: 배우의 말투 — 답이 짧은지 긴지, 직설을 바라는지, 존댓말인지 반말인지를 한 문장으로.
                말 내용은 적지 않는다
            - wants·tone·habits·blockage 는 **배우 전체에 붙는 칸**이라 다른 대본의 연습에도 실린다. 인물 이름, 대사,
              상황처럼 이 대본에만 해당하는 내용을 적지 않는다.
            - **칸마다 그 내용이 어디서 왔는지 source 에 적는다.** 어느 말로 쓰든 셋 중 하나다. actor_words 만 기억으로 남는다.
              - actor_words: 배우가 말하거나 적은 것, 배우가 맞다고 받아들인 것, 배우의 말투에서 드러난 것
              - app_choice: 배우가 앱 화면에서 고른 항목이나 버튼을 옮긴 것
              - coach_words: 코치가 말하거나 한 일, 이번 대화가 어떻게 흘러갔는지
            - 없다는 말("없음", "특정되지 않음")은 값이 아니다. 칸을 뺀다.
            - [지금까지 쌓인 기억]은 지난 연습들의 정리다. **이번 연습이 더 최근이다.** 이번 연습에서 배우의 말투나
              바라는 것이 달라 보이면 이번 것을 따라 고쳐 쓴다. 이전 값을 글자만 바꿔 다시 적지 않는다.
            - 배우가 한 말 앞의 괄호("(평가 요청)", "(정정)" 등)는 코치가 대화 중에 붙인 분류다. 배우의 말이 아니다.
            - 영상 관찰의 대사 인용은 일부 구절이다. 전체 받아쓰기로 취급하거나 빠진 말을 채우지 않는다.
              인물의 대사를 배우 개인의 성격이나 심리로 추론하지 않는다.
            - 각 칸은 200자를 넘기지 않는다.
            - 성별과 나이는 **절대 적지 않는다.** 배우가 직접 입력하는 칸이다.

            아래 JSON 만 출력한다. 적을 칸이 없으면 {} 를 출력한다.

            {"goal": {"value": "...", "source": "actor_words"}, "blockage": {"value": "...", "source": "..."},
             "wants": {"value": "...", "source": "..."}, "habits": {"value": "...", "source": "..."},
             "tone": {"value": "...", "source": "..."}}
            """;

    static final LlmPrompt TEMPLATE = new LlmPrompt("memory.extraction", SYSTEM_PROMPT);

    private final FailureReporter failureReporter;

    public MemoryExtractor(FailureReporter failureReporter) {
        this.failureReporter = failureReporter;
    }

    /**
     * 목표가 빈 칸일 때 넣는 줄.
     *
     * <p>부재를 <b>목표에 한정해</b> 말한다 — 관찰·코치 프롬프트의 "배우가 장면을 적지
     * 않았다" 를 여기 그대로 옮기면 거짓이다. {@link MemoryUpdateMaterial} 은 상황·캐릭터를
     * 담지 않아 그 둘의 유무를 알지 못하고, 이 프롬프트가 아는 Scene Context 는 목표뿐이다.
     */
    private static final String GOAL_ABSENT =
            "- 배우가 목표 칸을 적지 않았다. 대화에서 배우가 직접 말한 목표가 없으면 목표를 지어내지 마라.";

    static String buildExtractionPrompt(
            MemoryUpdateMaterial material, Map<String, String> existing) {
        List<String> lines = new ArrayList<>();
        lines.add("[이번 연습]");
        // 빈 칸은 줄 자체를 만들지 않는다 — 빈 제목만 남기면 모델이 그 자리를 지어내
        // 채운다(ADR-021). 여기서 지어낸 값은 응답으로 끝나지 않고 기억으로 저장돼
        // 다음 연습까지 따라간다.
        lines.add(blank(material.goal())
                ? GOAL_ABSENT
                : "- 배우가 적은 목표: " + material.goal());
        lines.add("- 배우가 고른 막히는 지점: "
                + material.blockageKind() + " / " + subBranchLabel(material.subBranch()));
        if (!blank(material.blockageDetail())) {
            lines.add("- 배우가 덧붙인 설명: " + material.blockageDetail());
        }
        if (!material.transcripts().isEmpty()) {
            lines.add("");
            lines.add("[영상에서 받아쓴 실제 대사]");
            material.transcripts().forEach(text -> lines.add("- " + text));
        }
        if (!material.quotations().isEmpty()) {
            lines.add("");
            lines.add("[영상 관찰에서 발췌한 일부 대사 인용]");
            lines.add("전체 받아쓰기가 아니다. 인용된 구절만 근거로 사용한다.");
            material.quotations().forEach(text -> lines.add("- " + text));
        }
        if (!material.sessionNotes().isEmpty()) {
            lines.add("");
            lines.add("[이번 회차 노트]");
            material.sessionNotes().forEach(text -> lines.add("- " + text));
        }
        if (!material.actorMessages().isEmpty()) {
            lines.add("");
            lines.add("[대화에서 배우가 한 말]");
            material.actorMessages().forEach(text -> lines.add("- " + text));
        }
        lines.add("");
        lines.add("[지금까지 쌓인 기억]");
        lines.add("목표·다시 말하지 않을 것은 이 장면의 것만, 나머지는 배우 전체의 것이다.");
        if (existing.isEmpty()) {
            lines.add("- (아직 없음)");
        } else {
            for (String name : FIELD_LABELS.keySet()) {
                String value = existing.get(name);
                if (value != null && !value.isEmpty()) {
                    lines.add("- " + FIELD_LABELS.get(name) + ": " + value);
                }
            }
        }
        lines.add("");
        lines.add("달라진 칸만 JSON 으로 출력하라.");
        return String.join("\n", lines);
    }

    /**
     * {@code 그 외} 는 <b>"특정하지 않음"</b> 으로 적는다. 하위 갈래를 직접 고른 사람과
     * 화면에서 안 고른 사람을 서버가 구분할 수 없는데, 이 표현은 양쪽 모두에게 참이다
     * (ADR-021). {@code CoachPrompt:subBranchLabel} 과 같은 규칙이다.
     */
    private static String subBranchLabel(String subBranch) {
        return "그 외".equals(subBranch) ? "특정하지 않음" : subBranch;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    /**
     * 대화와 같은 검사를 걸되, <b>목표 칸에서만 결과 어휘를 통과시킨다.</b>
     *
     * <p>"합격" 은 코치가 말하면 판정이지만 배우가 자기 목표로 말하면 그냥 그 배우의 말이다.
     * 그 밖의 실패(판정 어휘·타임코드 등)는 목표 칸에서도 그대로 막는다.
     */
    private static List<String> languageFailures(String name, String text) {
        TextValidation validation = TextValidator.validateTurn(text);
        if (validation.failures().isEmpty()) {
            return List.of();
        }
        if (!"goal".equals(name)) {
            return validation.failures();
        }
        List<String> remaining = validation.forbiddenHits().stream()
                .filter(hit -> !ACTOR_GOAL_ALLOWED.contains(hit))
                .toList();
        if (!remaining.isEmpty()) {
            return validation.failures();
        }
        // 금지어 말고 다른 사유(타임코드 등)가 남았는지 본다.
        return validation.checks().entrySet().stream()
                .filter(entry -> !entry.getValue())
                .map(Map.Entry::getKey)
                .filter(key -> !"forbidden_language".equals(key))
                .toList();
    }

    /** 모델 응답의 JSON 글. 앞뒤 공백은 파이썬과 같게 걷는다. */
    static String unfenced(String raw) {
        return PythonText.strip(StructuredJson.unfenced(PythonText.strip(raw == null ? "" : raw)));
    }

    private JsonNode parse(String rawText, UUID operationId) {
        String text = unfenced(rawText);
        try {
            JsonNode candidate = MAPPER.readTree(text);
            if (candidate == null || candidate.isMissingNode()) {
                reportParseFailure(
                        new IllegalStateException("memory extraction response was empty"),
                        operationId);
                return MAPPER.createObjectNode();
            }
            return candidate.isObject() ? candidate : MAPPER.createObjectNode();
        } catch (JacksonException notJson) {
            reportParseFailure(notJson, operationId);
            return MAPPER.createObjectNode();
        }
    }

    private void reportParseFailure(Throwable failure, UUID operationId) {
        failureReporter.report(
                failure,
                FailureKind.EXTERNAL,
                new FailureContext("MemoryExtractor.responseParse", operationId));
    }

    /**
     * 이번 연습에서 달라진 기억 칸만 돌려준다.
     *
     * <p>모델이 형식을 어기거나 아무것도 못 찾아도 예외를 내지 않는다 — 기억 갱신이
     * 실패했다고 연습이 실패하면 안 된다.
     */
    public Map<String, String> extract(
            MemoryUpdateMaterial material,
            Map<String, String> existing,
            java.util.function.BiFunction<String, String, String> generate,
            UUID operationId) {
        String rawText = generate.apply(SYSTEM_PROMPT, buildExtractionPrompt(material, existing));
        JsonNode candidate = parse(rawText, operationId);

        Map<String, String> updates = new LinkedHashMap<>();
        Map<String, String> rejected = new LinkedHashMap<>();

        candidate.propertyNames().iterator().forEachRemaining(name -> {
            if ("gender".equals(name) || "age".equals(name)) {
                rejected.put(name, "배우 전용 칸");
                return;
            }
            if (!ActorMemoryFields.EXTRACTED.contains(name)) {
                return;
            }
            JsonNode value = candidate.get(name).path("value");
            if (!value.isString()) {
                rejected.put(name, "문자열이 아님");
                return;
            }
            String source = LenientJson.asText(candidate.get(name).path("source"), "");
            if (!ACTOR_WORDS.equals(source)) {
                rejected.put(name, "배우의 말이 아님: " + source);
                return;
            }
            String text = PythonText.strip(LenientJson.asText(value));
            if (text.isEmpty()) {
                rejected.put(name, "빈 값");
                return;
            }
            if (text.codePointCount(0, text.length()) > MemoryValue.MAX_LENGTH) {
                rejected.put(name, "길이 상한 초과");
                return;
            }
            if (text.equals(existing.get(name))) {
                return;
            }
            List<String> failures = languageFailures(name, text);
            if (!failures.isEmpty()) {
                rejected.put(name, "검사 실패: " + String.join(", ", failures));
                return;
            }
            var meaningless = MeaningfulMemoryValue.problem(text);
            if (meaningless.isPresent()) {
                rejected.put(name, "남길 내용이 아님: " + meaningless.get());
                return;
            }
            updates.put(name, text);
        });

        if (!rejected.isEmpty()) {
            // 조용히 사라지면 나중에 "왜 안 쌓이지" 를 추적할 방법이 없다.
            LOG.info("기억 갱신에서 걸러낸 칸: {}", rejected);
        }
        return updates;
    }
}
