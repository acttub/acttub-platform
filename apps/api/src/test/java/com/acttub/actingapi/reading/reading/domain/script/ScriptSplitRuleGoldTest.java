package com.acttub.actingapi.reading.reading.domain.script;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import com.acttub.actingapi.platform.json.LenientJson;

/**
 * 규칙 나누기(SOMA-1090)를 SOMA-663 정답 셋(팀 위키, 모델 둘을 대조해 만든 정답 지점)으로 채점한다. 정답 지점은 대표·문제 구간만 골라 둔 것이라 줄 전체
 * 정확도가 아니다 — 규칙을 고치기 전과 후를 같은 지점에서 견준다.
 *
 * <p>입력(전부 로컬, 저장소 밖 — 정답 지점에 실사용자 대본 줄이 들어 있다): {@code ACTTUB_SPLIT_GOLD}(gold-reference.json, 옆에
 * reference-adjudications.json 이 있으면 정책 의존 지점을 뺀다), {@code ACTTUB_SPLIT_GOLD_MATCH}(정답 index → 운영 대본 id 앞
 * 8자리 JSON), {@code ACTTUB_SPLIT_CORPUS}(대본마다 JSON 한 줄 {@code id}·{@code raw} 원문을 뽑은 JSONL.gz). 글은 찍지 않는다.
 */
@EnabledIfEnvironmentVariable(named = "ACTTUB_SPLIT_GOLD", matches = ".+")
class ScriptSplitRuleGoldTest {
    private static final Set<String> NONE_KINDS = Set.of("ignore", "cast", "title");
    private static final Pattern NOISE = Pattern.compile("[\\s\\u0000\\u200B-\\u200D\\uFEFF\\u2060\\u3164\\uFFA0\\u115F\\u1160\\u00A0\\u2007\\u202F]+");

    /** 지점 수와 맞은 지점(종류+화자, 종류만). */
    private static final class Score {
        int anchors;
        int both;
        int kind;
    }

    @Test
    void scoreRulesAgainstTheGoldAnchors() throws IOException {
        ObjectMapper json = new ObjectMapper();
        Path goldPath = Path.of(System.getenv("ACTTUB_SPLIT_GOLD"));
        JsonNode gold = json.readTree(goldPath.toFile());
        JsonNode match = json.readTree(Path.of(System.getenv("ACTTUB_SPLIT_GOLD_MATCH")).toFile());
        Set<String> policy = new HashSet<>();
        Path adjudications = goldPath.resolveSibling("reference-adjudications.json");
        if (Files.exists(adjudications)) {
            json.readTree(adjudications.toFile()).path("policyDependentAnchors")
                    .forEach(a -> policy.add(LenientJson.asInt(a.path("index")) + ":" + LenientJson.asInt(a.path("sourceLine"))));
        }
        Map<String, JsonNode> corpus = corpus(json, match);

        Map<String, Score> scores = new TreeMap<>();
        int scripts = 0;
        for (JsonNode item : gold) {
            String id = LenientJson.asText(match.path(LenientJson.asText(item.path("index"))), null);
            JsonNode script = id == null ? null : corpus.get(id);
            if (script == null) continue;
            scripts++;
            RuleSplit.Result rule = RuleSplit.full(NumberedLine.of(LenientJson.asText(script.path("raw"), "")), true);
            for (JsonNode anchor : item.path("anchors")) {
                int no = LenientJson.asInt(anchor.path("sourceLine"));
                if (policy.contains(LenientJson.asInt(item.path("index")) + ":" + no)) continue;
                boolean[] ok = Gold.of(anchor).check(label(rule.rows().get(no)));
                for (String key : List.of(rule.format().name(), "전체")) {
                    Score s = scores.computeIfAbsent(key, k -> new Score());
                    s.anchors++;
                    if (ok[0]) s.both++;
                    if (ok[1]) s.kind++;
                }
            }
        }
        System.out.printf("[gold] 운영 대본과 이은 정답 대본 %d편%n", scripts);
        System.out.println("[gold] 형식  지점 | 종류+화자 | 종류");
        scores.forEach((key, s) -> System.out.printf("[gold] %-10s %4d | %5.1f | %5.1f%n", key, s.anchors, pct(s.both, s.anchors),
                pct(s.kind, s.anchors)));
    }

    /** 정답 지점 하나 — 종류(제목·소개·무시는 하나로)와, 대사면 화자(허용 표기 포함). 여러 발화·동시 말하기 지점은 종류만 본다. */
    private record Gold(String kind, List<String> speakers) {
        static Gold of(JsonNode anchor) {
            String kind = LenientJson.asText(anchor.path("expectedKind"));
            kind = NONE_KINDS.contains(kind) ? "none" : kind;
            List<String> speakers = new ArrayList<>();
            if (kind.equals("dialogue") && anchor.hasNonNull("expectedSpeaker") && !anchor.has("expectedSegments") && !anchor.has("mode")) {
                speakers.add(LenientJson.asText(anchor.path("expectedSpeaker")));
                anchor.path("sourceSpeakerAliases").forEach(a -> speakers.add(LenientJson.asText(a)));
            }
            return new Gold(kind, speakers);
        }

        /** [종류+화자 맞음, 종류 맞음]. */
        boolean[] check(String label) {
            String[] parts = label.split("\\|", -1);
            boolean kindOk = parts[0].equals(kind);
            return new boolean[] {kindOk && (speakers.isEmpty() || sameSpeaker(parts.length > 1 ? parts[1] : "")), kindOk};
        }

        /** 표기 차이는 봐준다 — 공백 무시 같음, 또는 두 글자 이상이 서로 포함(「은서」↔「강은서」). */
        private boolean sameSpeaker(String got) {
            String g = norm(got);
            if (g.isEmpty()) return false;
            for (String e : speakers) {
                String n = norm(e);
                if (n.equals(g) || n.length() >= 2 && g.length() >= 2 && (n.contains(g) || g.contains(n))) return true;
            }
            return false;
        }
    }

    private static String norm(String s) {
        return NOISE.matcher(Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFC)).replaceAll("");
    }

    private static String label(SplitRows.Row row) {
        return row == null ? "none" : switch (row.kind()) {
            case DIALOGUE -> "dialogue|" + norm(row.speaker());
            case DIRECTION -> "direction|";
            case SCENE -> "scene|";
            default -> "none";
        };
    }

    private static Map<String, JsonNode> corpus(ObjectMapper json, JsonNode match) throws IOException {
        Set<String> wanted = new HashSet<>();
        match.forEach(id -> wanted.add(LenientJson.asText(id)));
        Map<String, JsonNode> corpus = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(Path.of(System.getenv("ACTTUB_SPLIT_CORPUS")))), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("{")) continue;
                JsonNode script = json.readTree(line);
                if (wanted.contains(LenientJson.asText(script.path("id")))) corpus.put(LenientJson.asText(script.path("id")), script);
            }
        }
        return corpus;
    }

    private static double pct(long a, long b) {
        return b == 0 ? 0 : 100.0 * a / b;
    }
}
