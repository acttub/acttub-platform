package com.acttub.actingapi.platform.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.acttub.actingapi.platform.http.RestClients;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

/** 매일 28일이 지난 Langfuse 기록을 관찰 목록에서 찾아 한 번에 지운다. 실패는 보고만 하고 다음 날 다시 한다. */
@ExtendWith(OutputCaptureExtension.class)
class LangfuseRetentionSchedulerTest {
    private static final Instant NOW = Instant.parse("2026-12-01T19:50:00Z");
    /** NOW 에서 28일 전. 쿼리 문자열에서는 {@code :} 가 {@code %3A} 가 된다. */
    private static final String OBSERVATIONS = "http://langfuse-web:3000/api/public/v2/observations"
            + "?fields=core&limit=1000&toStartTime=2026-11-03T19%3A50%3A00Z";
    private static final String TRACES = "http://langfuse-web:3000/api/public/traces";
    private static final List<LlmFeature> METERED = Arrays.stream(LlmFeature.values())
            .filter(feature -> !feature.recordsContent()).toList();
    private static final Map<String, String> ENABLED = Map.of(
            "LANGFUSE_HOST", "http://langfuse-web:3000",
            "LANGFUSE_PUBLIC_KEY", "pk",
            "LANGFUSE_SECRET_KEY", "sk");

    private final RestClient.Builder builder = RestClients.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final RecordingFailureReporter failures = new RecordingFailureReporter();

    @Test
    void deletesEveryTraceWithAnObservationOlderThan28DaysInOneRequest() {
        expectMeterLookups();
        server.expect(requestTo(OBSERVATIONS))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Basic cGs6c2s="))
                .andRespond(json("""
                        {"data":[{"id":"o1","traceId":"t1"},{"id":"o2","traceId":"t2"},{"id":"o3","traceId":"t1"}],
                         "meta":{"cursor":"c+/="}}
                        """));
        // 커서는 base64 라 쿼리에 그대로 넣으면 +·/·= 가 깨진다.
        server.expect(requestTo(OBSERVATIONS + "&cursor=c%2B%2F%3D"))
                .andRespond(json("""
                        {"data":[{"id":"o4","traceId":"t3"},{"id":"o5","traceId":"t2"}],"meta":{}}
                        """));
        server.expect(requestTo(TRACES))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(header("Authorization", "Basic cGs6c2s="))
                .andExpect(content().json("""
                        {"traceIds":["t1","t2","t3"]}
                        """, JsonCompareMode.STRICT))
                .andRespond(json("{\"message\":\"Traces deleted\"}"));

        scheduler(ENABLED).run();

        server.verify();
        assertThat(failures.reports()).isEmpty();
    }

    @Test
    void sendsNoDeleteWhenNothingIsOldEnough() {
        expectMeterLookups();
        server.expect(requestTo(OBSERVATIONS)).andRespond(json("{\"data\":[],\"meta\":{}}"));

        scheduler(ENABLED).run();

        server.verify();
        assertThat(failures.reports()).isEmpty();
    }

    /** 무료 요금제는 지우기 요청이 하루 50번이고 한 번에 1,000개다. 넘치는 것은 다음 날 지운다. */
    @Test
    void deletesAtMostOneBatchPerRunAndLeavesTheRestForTheNextRun(CapturedOutput output) {
        String thousandAndOne = IntStream.rangeClosed(1, LangfuseTelemetry.DELETE_LIMIT + 1)
                .mapToObj(i -> "{\"id\":\"o" + i + "\",\"traceId\":\"t" + i + "\"}")
                .collect(Collectors.joining(",", "{\"data\":[", "],\"meta\":{}}"));
        expectMeterLookups();
        server.expect(requestTo(OBSERVATIONS)).andRespond(json(thousandAndOne));
        server.expect(requestTo(TRACES))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(jsonPath("$.traceIds.length()").value(LangfuseTelemetry.DELETE_LIMIT))
                .andExpect(jsonPath("$.traceIds[0]").value("t1"))
                .andExpect(jsonPath("$.traceIds", Matchers.not(Matchers.hasItem("t1001"))))
                .andRespond(json("{}"));

        scheduler(ENABLED).run();

        server.verify();
        assertThat(output).contains("다음 회차에 지운다");
    }

    /** 원문 기록이 한 회차 상한을 채워도 그날 계량 기록은 빠지지 않는다. 빠지면 다음 날부터 관찰 목록에서만 찾힌다. */
    @Test
    void meteringDayTracesKeepTheirPlaceWhenContentFillsTheBatch() {
        String thousandAndOne = IntStream.rangeClosed(1, LangfuseTelemetry.DELETE_LIMIT + 1)
                .mapToObj(i -> "{\"id\":\"o" + i + "\",\"traceId\":\"t" + i + "\"}")
                .collect(Collectors.joining(",", "{\"data\":[", "],\"meta\":{}}"));
        expectMeterLookups(LlmFeature.READING_CLOUD_VOICE);
        server.expect(requestTo(OBSERVATIONS)).andRespond(json(thousandAndOne));
        server.expect(requestTo(TRACES))
                .andExpect(jsonPath("$.traceIds.length()").value(LangfuseTelemetry.DELETE_LIMIT))
                .andExpect(jsonPath("$.traceIds[0]").value(meterTrace(LlmFeature.READING_CLOUD_VOICE)))
                .andRespond(json("{}"));

        scheduler(ENABLED).run();

        server.verify();
    }

    /** 커서가 있는 빈 쪽이 이어져도 한 회차의 읽기는 상한에서 멈춘다. 읽기 API 는 분당 30번이다. */
    @Test
    void stopsReadingAtThePageCap() {
        expectMeterLookups();
        server.expect(times(LangfuseTelemetry.MAX_OBSERVATION_PAGES),
                        requestTo(Matchers.startsWith("http://langfuse-web:3000/api/public/v2/observations")))
                .andRespond(json("{\"data\":[{\"id\":\"o1\",\"traceId\":\"t1\"}],\"meta\":{\"cursor\":\"next\"}}"));
        server.expect(requestTo(TRACES)).andExpect(jsonPath("$.traceIds").value(Matchers.contains("t1")))
                .andRespond(json("{}"));

        scheduler(ENABLED).run();

        server.verify();
    }

    /**
     * 계량 기록은 기능·날짜마다 기록 하나에 하루치 관찰이 모인다. 관찰 목록에서 찾으면 그 관찰이 읽기 상한을 먹어 원문 기록을 못 찾는다.
     * 그래서 기록 id 를 계산해 있는지만 묻고, 28일 창에 들어오기 하루 전(27일 전 날짜)에 원문 기록과 같은 요청으로 지운다.
     */
    @Test
    void meteringDayTracesAreDeletedADayBeforeTheyReachTheScan() {
        expectMeterLookups(LlmFeature.READING_COCREATE, LlmFeature.READING_CLOUD_VOICE);
        server.expect(requestTo(OBSERVATIONS))
                .andRespond(json("{\"data\":[{\"id\":\"o1\",\"traceId\":\"t1\"}],\"meta\":{}}"));
        server.expect(requestTo(TRACES))
                .andExpect(method(HttpMethod.DELETE))
                .andExpect(jsonPath("$.traceIds").value(Matchers.contains(
                        meterTrace(LlmFeature.READING_COCREATE), meterTrace(LlmFeature.READING_CLOUD_VOICE), "t1")))
                .andRespond(json("{}"));

        scheduler(ENABLED).run();

        server.verify();
        assertThat(failures.reports()).isEmpty();
    }

    /** 응답의 기록 id 가 물은 것과 다르면(조건이 무시되면) 그 기록은 아직 28일이 안 됐을 수 있어 지우지 않는다. */
    @Test
    void aLookupAnsweredWithAnotherTraceDeletesNothingMore() {
        for (LlmFeature feature : METERED) {
            server.expect(requestTo(meterLookup(feature)))
                    .andRespond(json("{\"data\":[{\"id\":\"x\",\"traceId\":\"fresh\"}],\"meta\":{}}"));
        }
        server.expect(requestTo(OBSERVATIONS))
                .andRespond(json("{\"data\":[{\"id\":\"o1\",\"traceId\":\"t1\"}],\"meta\":{}}"));
        server.expect(requestTo(TRACES))
                .andExpect(content().json("{\"traceIds\":[\"t1\"]}", JsonCompareMode.STRICT))
                .andRespond(json("{}"));

        scheduler(ENABLED).run();

        server.verify();
    }

    /** 계량 기록을 묻다 실패해도 원문 기록은 지운다. 못 지운 계량 기록은 다음 날 관찰 목록에서 찾힌다. */
    @Test
    void aFailedLookupStillDeletesTheContentTraces() {
        server.expect(requestTo(meterLookup(METERED.getFirst()))).andRespond(withServerError());
        for (LlmFeature feature : METERED.subList(1, METERED.size())) {
            server.expect(requestTo(meterLookup(feature))).andRespond(json("{\"data\":[],\"meta\":{}}"));
        }
        server.expect(requestTo(OBSERVATIONS))
                .andRespond(json("{\"data\":[{\"id\":\"o1\",\"traceId\":\"t1\"}],\"meta\":{}}"));
        server.expect(requestTo(TRACES))
                .andExpect(content().json("{\"traceIds\":[\"t1\"]}", JsonCompareMode.STRICT))
                .andRespond(json("{}"));

        scheduler(ENABLED).run();

        server.verify();
        assertThat(failures.reports()).isEmpty();
    }

    @Test
    void aFailedReadIsReportedAndDeletesNothing() {
        expectMeterLookups(LlmFeature.READING_COCREATE);
        server.expect(requestTo(OBSERVATIONS)).andRespond(withServerError());

        scheduler(ENABLED).run();

        server.verify();
        assertThat(failures.contexts()).containsExactly("LangfuseRetentionScheduler.run");
    }

    @Test
    void doesNothingWhenLangfuseIsNotConfigured() {
        scheduler(Map.of()).run();

        server.verify();
        assertThat(failures.reports()).isEmpty();
    }

    /** 27일 전 날짜의 계량 기록 id. 시험 설정에는 환경이 없어 빈 환경이다. */
    private static String meterTrace(LlmFeature feature) {
        return LangfuseTelemetry.traceId(LangfuseTelemetry.meterTrace("", feature, NOW.minus(Duration.ofDays(27))));
    }

    private static String meterLookup(LlmFeature feature) {
        return "http://langfuse-web:3000/api/public/v2/observations?fields=core&limit=1&traceId=" + meterTrace(feature);
    }

    /** 계량 기능마다 그날 기록이 있는지 묻는다. {@code present} 만 있다고 답한다. */
    private void expectMeterLookups(LlmFeature... present) {
        List<LlmFeature> found = List.of(present);
        for (LlmFeature feature : METERED) {
            String data = found.contains(feature)
                    ? "{\"id\":\"m\",\"traceId\":\"" + meterTrace(feature) + "\"}" : "";
            server.expect(requestTo(meterLookup(feature))).andRespond(json("{\"data\":[" + data + "],\"meta\":{}}"));
        }
    }

    private LangfuseRetentionScheduler scheduler(Map<String, String> environment) {
        var telemetry = new LangfuseTelemetry(new ObjectMapper(), environment::get, Runnable::run, builder::build);
        return new LangfuseRetentionScheduler(telemetry, Clock.fixed(NOW, ZoneOffset.UTC), failures);
    }

    private static ResponseCreator json(String body) {
        return withSuccess(body, MediaType.APPLICATION_JSON);
    }
}
