package com.acttub.actingapi.platform.observability;

import static java.util.Map.entry;
import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.acttub.actingapi.platform.http.RestClients;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import tools.jackson.databind.ObjectMapper;

/**
 * 처리방침 7-1항·8항과 발행 중인 필수 동의 문서(개인정보 수집·이용, AI 분석)가 적은 Langfuse 기록 항목이 서버가 실제로 보내는
 * 속성과 같다(SOMA-1368). 이용자에게 알리지 않은 항목이 바깥 수탁사로 나가지 않게, 속성을 더하면 문서부터 고치게 한다. 자리마다
 * 말이 다른 항목은 {@code |} 로 나란히 적는다.
 * 부르는 곳이 저마다 붙이는 metadata 와 점수의 이름은 여기서 보지 않는다. 처리방침은 그것을 「처리한 과정과 점검한 결과」로 묶어 적는다.
 */
class LangfusePolicyParityTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String HOW_TO_FIX = "처리방침(privacy_policy.md) 7-1항의 「기록하는 항목」과 8항 Langfuse 표의 「이전 항목」에 "
            + "새 항목을 적고, 「개인정보 수집·이용 동의」와 「AI 분석 동의」에도 적어 새 버전으로 낸다(consent-docs/README.md). "
            + "그다음 POLICY_PHRASES 표에 더한다";

    private static final Map<String, String> POLICY_PHRASES = Map.ofEntries(
            entry("langfuse.user.id", "회원 식별 번호"),
            entry("langfuse.session.id", "연습 세션과 코치 대화의 식별 번호"),
            entry("langfuse.trace.name", "기능 이름"),
            entry("langfuse.observation.metadata.feature", "기능 이름"),
            entry("langfuse.observation.metadata.pro", "Pro 구독 여부"),
            entry("langfuse.observation.model.name", "모델 이름"),
            entry("gen_ai.request.model", "모델 이름"),
            entry("langfuse.observation.input", "AI 모델에 보낸 입력"),
            entry("langfuse.observation.output", "AI 모델이 낸 답|받은 답"),
            entry("langfuse.observation.usage_details", "처리한 글의 양"),
            entry("langfuse.observation.cost_details", "비용"),
            entry("langfuse.observation.level", "성공"),
            entry("langfuse.observation.status_message", "성공"),
            entry("langfuse.observation.metadata.step", "처리한 과정"),
            entry("langfuse.observation.metadata.turn", "처리한 과정"),
            entry("langfuse.observation.metadata.prompt", "처리한 과정"),
            entry("langfuse.observation.prompt.name", "처리한 과정"),
            entry("langfuse.observation.prompt.version", "처리한 과정"));

    private static final Set<String> NOT_ABOUT_USER_OR_CALL =
            Set.of("service.name", "langfuse.environment", "langfuse.observation.type");

    @Test
    @DisplayName("Langfuse 로 보내는 속성은 모두 처리방침의 어느 항목인지 정해져 있다")
    void everySentAttributeBelongsToAPolicyItem() throws Exception {
        Set<String> known = new TreeSet<>(POLICY_PHRASES.keySet());
        known.addAll(NOT_ABOUT_USER_OR_CALL);

        assertThat(sentAttributeKeys()).as("Langfuse 로 보내는 속성과 표가 다르다. 새로 보내는 속성이면 " + HOW_TO_FIX)
                .containsExactlyInAnyOrderElementsOf(known);
    }

    @Test
    @DisplayName("표의 항목은 처리방침 7-1항과 8항에 모두 적혀 있다")
    void policyNamesEveryItemInBothPlaces() throws Exception {
        List<String> policy = lines("privacy_policy.md");
        String recorded = policy.stream()
                .dropWhile(line -> !line.startsWith("## 7-1."))
                .dropWhile(line -> !line.startsWith("- 기록하는 항목"))
                .skip(1)
                .takeWhile(line -> line.startsWith("  - "))
                .collect(joining("\n"));
        String transferred = policy.stream()
                .dropWhile(line -> !line.startsWith("**AI 호출 기록 — Langfuse Cloud"))
                .filter(line -> line.startsWith("| 이전 항목 |"))
                .findFirst().orElse("");

        Set<String> phrases = Set.copyOf(POLICY_PHRASES.values());
        assertThat(phrases).as("7-1항 「기록하는 항목」에 빠진 말이 있다. " + HOW_TO_FIX)
                .allSatisfy(phrase -> assertThat(recorded).containsPattern(phrase));
        assertThat(phrases).as("8항 Langfuse 표 「이전 항목」에 빠진 말이 있다. " + HOW_TO_FIX)
                .allSatisfy(phrase -> assertThat(transferred).containsPattern(phrase));
    }

    @ParameterizedTest
    @ValueSource(strings = {"privacy", "ai_analysis"})
    @DisplayName("표의 항목은 발행 중인 필수 동의 문서의 Langfuse 항목에 모두 적혀 있다")
    void publishedConsentNamesEveryItem(String type) throws Exception {
        String file = MAPPER.readTree(String.join("\n", lines("manifest.json"))).valueStream()
                .filter(item -> item.path("type").asString().equals(type) && item.path("locale").asString().equals("ko"))
                .map(item -> item.path("file").asString())
                .findFirst().orElseThrow();
        String recorded = lines(file).stream()
                .takeWhile(line -> !line.startsWith("**개정 이력**"))
                .filter(line -> line.startsWith("- ") && line.contains("Langfuse"))
                .findFirst().orElse("");

        assertThat(Set.copyOf(POLICY_PHRASES.values())).as(file + " 의 Langfuse 항목에 빠진 말이 있다. " + HOW_TO_FIX)
                .allSatisfy(phrase -> assertThat(recorded).containsPattern(phrase));
    }

    private static Set<String> sentAttributeKeys() throws Exception {
        var builder = RestClients.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var body = new StringBuilder();
        server.expect(requestTo("http://langfuse/api/public/v2/prompts/coach.turn?label=production"))
                .andRespond(withSuccess("{\"version\":4,\"prompt\":\"지시문\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://langfuse/api/public/otel/v1/traces"))
                .andExpect(request -> body.append(((MockClientHttpRequest) request).getBodyAsString()))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        var telemetry = new LangfuseTelemetry(MAPPER, Map.of(
                "LANGFUSE_HOST", "http://langfuse",
                "LANGFUSE_PUBLIC_KEY", "pk",
                "LANGFUSE_SECRET_KEY", "sk",
                "LANGFUSE_TRACING_ENVIRONMENT", "production")::get, Runnable::run, builder::build, userId -> true);

        telemetry.record(new LlmCall(LlmStep.COACH_TURN, UUID.randomUUID(), UUID.randomUUID(), "gpt-6-luna", "입력", "답",
                LlmTokens.of(11, 22, 33, 5), Instant.EPOCH, Duration.ofSeconds(2), "TimeoutException",
                Map.of("turn", "3"), new LlmPrompt("coach.turn", "지시문"), 0.01));

        server.verify();
        return new TreeSet<>(MAPPER.readTree(body.toString()).findValuesAsString("key"));
    }

    private static List<String> lines(String file) throws Exception {
        try (InputStream in = LangfusePolicyParityTest.class.getResourceAsStream("/consent-docs/" + file)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
    }
}
