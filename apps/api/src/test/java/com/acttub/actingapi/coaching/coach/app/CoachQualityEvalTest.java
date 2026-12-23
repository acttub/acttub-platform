package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import com.acttub.actingapi.integration.ai.AiGateway;
import com.acttub.actingapi.coaching.coach.domain.CoachTurnSnapshot;
import com.acttub.actingapi.coaching.report.app.ReportEngine;
import com.acttub.actingapi.integration.llm.OpenAiResponsesClient;
import com.acttub.actingapi.integration.llm.TextGenerator;
import com.acttub.actingapi.support.RecordingFailureReporter;
import com.acttub.actingapi.support.RecordingLlmTelemetry;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import com.acttub.actingapi.platform.json.LenientJson;

/** 명시적으로 켤 때만 유료 실호출. 합성 사례와 응답만 build/coach-quality-eval에 남긴다. */
@EnabledIfEnvironmentVariable(named = "ACTTUB_COACH_EVAL", matches = "1")
@EnabledIfEnvironmentVariable(named = "OPENAI_API_KEY", matches = ".+")
class CoachQualityEvalTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TestFactory
    Stream<DynamicTest> syntheticScenarios() throws Exception {
        JsonNode scenarios;
        try (var input = getClass().getResourceAsStream("/coach/quality-scenarios.json")) {
            scenarios = MAPPER.readTree(input);
        }
        String selection = System.getenv("ACTTUB_COACH_EVAL_CASES");
        Set<String> selected = selection == null || selection.isBlank()
                ? Set.of() : Set.copyOf(Arrays.asList(selection.split(",")));
        List<JsonNode> cases = new ArrayList<>();
        scenarios.forEach(cases::add);
        if (!selected.isEmpty()) {
            assertThat(cases.stream().map(item -> LenientJson.asText(item.path("id"))).toList()).containsAll(selected);
        }
        return cases.stream().filter(item -> selected.isEmpty() || selected.contains(LenientJson.asText(item.path("id"))))
                .map(item -> DynamicTest.dynamicTest(LenientJson.asText(item.path("id")), () -> evaluate(item)));
    }

    private static void evaluate(JsonNode scenario) throws Exception {
        String id = LenientJson.asText(scenario.path("id"));
        ObjectNode output = MAPPER.createObjectNode();
        output.put("id", id);
        output.put("started_at", Instant.now().toString());
        output.set("scenario", scenario);
        ArrayNode calls = output.putArray("calls");
        String[] phase = {"coach"};
        TextGenerator client = new OpenAiResponsesClient(MAPPER, new AiGateway());
        TextGenerator recording = (system, input) -> {
            long started = System.nanoTime();
            var generated = client.generate(system, input);
            ObjectNode call = calls.addObject();
            call.put("phase", phase[0]);
            call.put("elapsed_ms", (System.nanoTime() - started) / 1_000_000);
            call.put("input", input);
            call.put("response", generated.text());
            call.set("usage", MAPPER.valueToTree(generated.usage()));
            return generated;
        };
        try {
            CoachSessionSnapshot session = session(scenario);
            CoachReply reply = new CoachEngine(recording, new RecordingFailureReporter(), new RecordingLlmTelemetry(), java.util.Optional.empty())
                    .reply(session, LenientJson.asText(scenario.path("latest")), UUID.randomUUID()).reply();
            output.set("reply", MAPPER.valueToTree(reply));
            assertThat(reply.message()).isNotBlank();
            if (LenientJson.asBoolean(scenario.path("close"))) {
                assertThat(reply.status()).isEqualTo("complete");
                assertThat(LenientJson.asText(reply.handoff().path("completion_level"))).isNotEqualTo("unavailable");
            }
            if (scenario.has("tested")) {
                assertThat(reply.handoff().at("/experiment/tested").isBoolean()).isTrue();
                assertThat(LenientJson.asBoolean(reply.handoff().at("/experiment/tested")))
                        .isEqualTo(LenientJson.asBoolean(scenario.path("tested")));
                if (!LenientJson.asBoolean(scenario.path("tested"))) {
                    assertThat(reply.handoff().path("observed_change").isNull()).isTrue();
                }
            }
            if (LenientJson.asBoolean(scenario.path("report"))) {
                phase[0] = "report";
                ActorProfile actor = session.actorProfile();
                UUID reader = UUID.randomUUID();
                output.set("report", new ReportEngine(recording, MAPPER, new RecordingLlmTelemetry(),
                        userId -> actor == null ? null : new com.acttub.actingapi.coaching.report.app.ReportProfile.ActorProfile(
                                actor.name(), actor.gender(), actor.age(), actor.directions(), actor.experience(), actor.goal()))
                        .generateReport(
                        "표현".equals(session.blockageKind()) ? "expression" : "analysis",
                        session.observationPack(), reply.handoff(), true, "synthetic-handoff", null, null, null, reader));
            }
            output.put("contract_checks", "passed");
            // 해석 정확성·직접 답변·근거성은 저장된 출력과 review 기준을 별도로 대조해야 한다.
            output.put("semantic_review", "pending");
        } catch (Exception | AssertionError failure) {
            output.put("failure_type", failure.getClass().getSimpleName());
            output.put("failure", failure.getMessage());
            throw failure;
        } finally {
            output.put("finished_at", Instant.now().toString());
            Path directory = Path.of("build", "coach-quality-eval");
            Files.createDirectories(directory);
            MAPPER.writerWithDefaultPrettyPrinter().writeValue(directory.resolve(id + ".json").toFile(), output);
        }
    }

    private static CoachSessionSnapshot session(JsonNode scenario) {
        List<CoachTurnSnapshot> turns = new ArrayList<>();
        for (JsonNode text : scenario.path("turns")) {
            turns.add(new CoachTurnSnapshot(turns.size() % 2 == 0 ? "actor" : "ai", LenientJson.asText(text)));
        }
        List<String> transcripts = new ArrayList<>();
        scenario.path("transcripts").forEach(text -> transcripts.add(LenientJson.asText(text)));
        ObjectNode pack = MAPPER.createObjectNode();
        for (String field : List.of("scene_summary", "timeline", "speech")) {
            if (scenario.has(field)) pack.set(field, scenario.get(field));
        }
        pack.set("observations", scenario.path("observations"));
        pack.set("uncertainties", scenario.path("uncertainties"));
        CoachSessionSnapshot session = new CoachSessionSnapshot(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                pack, LenientJson.asText(scenario.path("situation")), LenientJson.asText(scenario.path("character"), "동료"),
                LenientJson.asText(scenario.path("goal")), 12000, LenientJson.asText(scenario.path("branch")),
                LenientJson.asText(scenario.path("sub_branch"), "그 외"), LenientJson.asText(scenario.path("detail")), "open", "", turns, PriorContext.EMPTY, "legacy", 0, null, null);
        // 프로필과 기억은 handoff 밖에서 온다 — 실물에서는 턴마다 포트로 읽어 싣는 입력이다.
        if (scenario.has("memory")) {
            Map<String, String> memory = new java.util.LinkedHashMap<>();
            scenario.path("memory").properties().forEach(entry -> memory.put(entry.getKey(), LenientJson.asText(entry.getValue())));
            session = session.withPrior(new PriorContext(memory, null, true, List.of(), List.of()));
        }
        return session.withActorProfile(profile(scenario));
    }

    /** 시나리오의 {@code profile} 은 포트가 내주는 모양 그대로다(표시말과 만 나이). 없으면 {@code null}. */
    private static ActorProfile profile(JsonNode scenario) {
        JsonNode profile = scenario.path("profile");
        if (!profile.isObject()) return null;
        List<String> directions = new ArrayList<>();
        profile.path("directions").forEach(direction -> directions.add(LenientJson.asText(direction)));
        return new ActorProfile(LenientJson.asText(profile.path("name")), LenientJson.asText(profile.path("gender")),
                LenientJson.asInt(profile.path("age")), directions, LenientJson.asText(profile.path("experience")),
                LenientJson.asText(profile.path("goal")));
    }
}
