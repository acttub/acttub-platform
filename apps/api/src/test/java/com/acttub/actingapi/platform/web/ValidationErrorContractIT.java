package com.acttub.actingapi.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.acttub.actingapi.account.auth.app.JwtService;
import com.acttub.actingapi.support.AccountFixtures;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
@Import(ValidationErrorContractIT.ContractController.class)
class ValidationErrorContractIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String INTEGER = "/__test/validation/integer";
    private static final String LIMITED = "/__test/validation/limited";
    private static final String ITEMS = "/__test/validation/items";
    private static final String SIZED = "/__test/validation/sized";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtService jwt;

    /**
     * 실물 엔드포인트가 내는 도메인 검증 오류. 위의 케이스들은 합성 컨트롤러로 <b>형상</b>만
     * 보지만, 이것은 {@code ActorMemoryController} 가 {@code ApiValidationException} 을 직접 만드는
     * 자리다 — {@code ctx.error} 가 사유 문자열이 아니라 <b>빈 객체</b>인 것까지가 계약이다.
     *
     * <p><b>계약 하네스에서 옮겨 온 기대값이다</b>(SOMA-403 2단계). 인벤토리 검사기는
     * {@code ApiException} 만 세므로 이 부류를 보지 못한다 — 그래서 손으로 옮긴다.
     */
    @Test
    void blankMemoryValueIsAFieldScopedValueError() throws Exception {
        UUID userId = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", userId);
        AccountFixtures.passGate(jdbc, userId);

        MvcResult result = mvc.perform(put("/v2/me/memory/{field}", "goal")
                        .header("Authorization", "Bearer " + jwt.issueAccessToken(userId).value())
                        .contentType("application/json")
                        .content("{\"value\":\"   \"}"))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(422);
        assertThat(JSON.readTree(result.getResponse().getContentAsString()))
                .isEqualTo(JSON.readTree("""
                        {"detail":[{
                          "type":"value_error",
                          "loc":["body","value"],
                          "msg":"Value error, value must not be blank",
                          "input":"   ",
                          "ctx":{"error":{}}
                        }]}
                        """));
    }

    @Test
    void integralFloatIsAccepted() throws Exception {
        MvcResult result = postJson("/__test/validation/integer", "{\"size_bytes\":12.0}");
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
    }

    /** 상한은 게이트 밖 경로의 것이다. 같은 크기를 로그인한 회원이 보내면 본문을 읽고 그 칸의 오류를 낸다. */
    @Test
    void aLargeBodyIsRefusedOnlyWhereTheSenderIsUnknown() throws Exception {
        String large = "{\"value\":\"" + "a".repeat(RequestBodyCachingFilter.MAX_ANONYMOUS_BODY_BYTES) + "\"}";
        UUID userId = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", userId);
        AccountFixtures.passGate(jdbc, userId);

        MvcResult anonymous = postJson("/v2/auth/login", large);
        MvcResult member = mvc.perform(put("/v2/me/memory/{field}", "goal")
                        .header("Authorization", "Bearer " + jwt.issueAccessToken(userId).value())
                        .contentType("application/json").content(large))
                .andReturn();

        assertThat(anonymous.getResponse().getStatus()).isEqualTo(413);
        assertThat(JSON.readTree(anonymous.getResponse().getContentAsString()))
                .isEqualTo(JSON.readTree("{\"detail\":\"upload_too_large\"}"));
        assertThat(member.getResponse().getStatus()).isEqualTo(422);
    }

    /** 푼 JSON 과 항목마다의 오류는 받은 글자의 수십 배다. 값이 너무 많은 본문은 바이트 상한 안이어도 풀지 않는다. */
    @Test
    void aBodyWithTooManyValuesIsRefusedBeforeItIsParsed() throws Exception {
        for (String body : List.of(
                signup(15_001),
                "{\"unknown\":[" + list("null", 15_001) + "]}",
                nested(5))) {
            MvcResult result = postJson("/v2/auth/signup", body);

            assertThat(result.getResponse().getStatus()).as(body.substring(0, 40)).isEqualTo(413);
            assertThat(JSON.readTree(result.getResponse().getContentAsString()))
                    .isEqualTo(JSON.readTree("{\"detail\":\"upload_too_large\"}"));
        }
        assertThat(postJson("/v2/auth/signup", nested(4)).getResponse().getStatus()).as("토큰 120,014개").isEqualTo(422);
    }

    @Test
    void onlyTheFirstHundredErrorsAreReturnedInOrder() throws Exception {
        List<List<Object>> firstHundred = new ArrayList<>();
        for (int index = 0; index < 50; index++) {
            firstHundred.add(List.of("body", "items", index, "name"));
            firstHundred.add(List.of("body", "items", index, "kind"));
        }
        for (int items : List.of(50, 51, 2_000)) {
            assertThat(errorLocations(ITEMS, "{\"items\":[" + list("{}", items) + "]}")).as("항목 %d개", items).isEqualTo(firstHundred);
        }

        StringBuilder unknown = new StringBuilder("{\"k0\":0");
        for (int index = 1; index < 150; index++) {
            unknown.append(",\"k").append(index).append("\":0");
        }
        List<List<Object>> locations = errorLocations("/__test/validation/shape", unknown.append('}').toString());
        assertThat(locations).hasSize(100).startsWith(List.of("body", "child"), List.of("body", "k0"))
                .endsWith(List.of("body", "k98"));
    }

    /** 상한을 넘은 목록은 항목을 검사하지 않고 개수만 말한다. 상한까지는 항목마다의 오류가 그대로다. */
    @Test
    void aListOverItsLimitIsRefusedWithoutLookingAtItsItems() throws Exception {
        assertThat(errorLocations("/v2/auth/signup", signup(50))).hasSize(100).startsWith(List.of("body", "decisions", 0, "document_id"));

        MvcResult result = postJson("/v2/auth/signup", signup(51));
        assertThat(result.getResponse().getStatus()).isEqualTo(422);
        JsonNode detail = JSON.readTree(result.getResponse().getContentAsString()).path("detail");
        assertThat(detail).hasSize(1);
        ((ObjectNode) detail.get(0)).remove("input");
        assertThat(detail).isEqualTo(JSON.readTree("""
                [{"type":"too_long","loc":["body","decisions"],"msg":"List should have at most 50 items after validation, not 51",
                  "ctx":{"field_type":"List","max_length":50,"actual_length":51}}]
                """));
    }

    /** 글자 수는 본문을 풀기 전에도 푼 뒤에도 코드 포인트로 센다. 이모지는 한 글자다. */
    @Test
    void textLengthIsCountedInCodePointsAndSaysWhichSideWasCrossed() throws Exception {
        String emoji = "\uD83D\uDE00";
        for (String field : List.of("both", "size_only")) {
            assertThat(postJson(SIZED, "{\"" + field + "\":\"" + emoji.repeat(3) + "\"}").getResponse().getStatus()).as(field).isEqualTo(201);
            for (String text : List.of("가나다라", emoji.repeat(4))) {
                assertError(SIZED, "{\"" + field + "\":\"" + text + "\"}", """
                        {"detail":[{"type":"string_too_long","loc":["body","%s"],"msg":"String should have at most 3 characters",
                          "input":"%s","ctx":{"max_length":3}}]}
                        """.formatted(field, text));
            }
        }
        assertError(SIZED, "{\"inner\":{\"items\":[1,2,3]}}", """
                {"detail":[{"type":"too_long","loc":["body","inner","items"],"msg":"List should have at most 2 items after validation, not 3",
                  "input":[1,2,3],"ctx":{"field_type":"List","max_length":2,"actual_length":3}}]}
                """);
        assertError(SIZED, "{\"at_least_two\":\"" + emoji + "\"}", """
                {"detail":[{"type":"string_too_short","loc":["body","at_least_two"],"msg":"two or more","input":"%s",
                  "ctx":{"min_length":2}}]}
                """.formatted(emoji));
    }

    private static String signup(int decisions) {
        return "{\"signup_token\":\"x\",\"decisions\":[" + list("{}", decisions) + "]}";
    }

    /** 항목이 15,000개인 목록 여럿. 하나가 토큰 30,003개다. */
    private static String nested(int lists) {
        return "{" + IntStream.range(0, lists).mapToObj(index -> "\"x" + index + "\":[" + list("[]", 15_000) + "]")
                .collect(Collectors.joining(",")) + "}";
    }

    private static String list(String item, int count) {
        return String.join(",", Collections.nCopies(count, item));
    }

    private List<List<Object>> errorLocations(String path, String request) throws Exception {
        MvcResult result = postJson(path, request);
        assertThat(result.getResponse().getStatus()).isEqualTo(422);
        List<List<Object>> locations = new ArrayList<>();
        for (JsonNode error : JSON.readTree(result.getResponse().getContentAsString()).path("detail")) {
            locations.add(List.of(JSON.convertValue(error.path("loc"), Object[].class)));
        }
        return locations;
    }

    /** 검사기와 변환기가 본문을 서로 다르게 읽을 수 있으면 검사하지 않고 거절한다. */
    @Test
    void aBodyThatIsNotPlainUtf8IsRefused() throws Exception {
        String body = "{\"size_bytes\":12}";
        for (MockHttpServletRequestBuilder request : List.of(
                post(INTEGER).contentType("application/json").content(body.getBytes(StandardCharsets.UTF_16)),
                post(INTEGER).contentType("application/json").content(body.getBytes(StandardCharsets.UTF_16LE)),
                post(INTEGER).contentType("application/json").content("\uFEFF" + body),
                post(INTEGER).contentType("application/json;charset=ISO-8859-1").content(body))) {
            MvcResult result = mvc.perform(request).andReturn();

            assertThat(result.getResponse().getStatus()).isEqualTo(422);
            assertThat(JSON.readTree(result.getResponse().getContentAsString()).at("/detail/0/type").asString())
                    .isEqualTo("json_invalid");
        }
        assertThat(mvc.perform(post(INTEGER).contentType("application/json; charset=utf-8").content(body)).andReturn()
                .getResponse().getStatus()).isEqualTo(201);
    }

    /** 한도를 넘긴 글은 어떤 인코딩으로 보내도 컨트롤러에 닿지 않는다. */
    @Test
    void aLimitCannotBeSkippedByAnotherEncoding() throws Exception {
        String body = "{\"text\":\"가나다라\"}";
        for (byte[] bytes : List.of(
                body.getBytes(StandardCharsets.UTF_8),
                ("\uFEFF" + body).getBytes(StandardCharsets.UTF_8),
                body.getBytes(StandardCharsets.UTF_16),
                body.getBytes(StandardCharsets.UTF_16LE))) {
            assertThat(mvc.perform(post(LIMITED).contentType("application/json").content(bytes)).andReturn()
                    .getResponse().getStatus()).isEqualTo(422);
        }
        assertThat(postJson(LIMITED, "{\"text\":\"가나다\"}").getResponse().getStatus()).isEqualTo(201);
    }

    @Test
    void nonNumericStringHasIntParsingError() throws Exception {
        assertError(
                "/__test/validation/integer",
                "{\"size_bytes\":\"abc\"}",
                """
                {"detail":[{"type":"int_parsing","loc":["body","size_bytes"],
                  "msg":"Input should be a valid integer, unable to parse string as an integer",
                  "input":"abc"}]}
                """);
    }

    @Test
    void fractionalFloatHasIntFromFloatError() throws Exception {
        assertError(
                "/__test/validation/integer",
                "{\"size_bytes\":12.5}",
                """
                {"detail":[{"type":"int_from_float","loc":["body","size_bytes"],
                  "msg":"Input should be a valid integer, got a number with a fractional part",
                  "input":12.5}]}
                """);
    }

    @Test
    void integersThatCannotFitAreRefusedWithoutBeingExpanded() {
        for (String value : List.of("1e999999999", "\"1e999999999\"", "1e-999999999", "\"1e-999999999\"")) {
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
                MvcResult result = postJson("/__test/validation/integer", "{\"size_bytes\":" + value + "}");
                assertThat(result.getResponse().getStatus()).as(value).isEqualTo(422);
                assertThat(JSON.readTree(result.getResponse().getContentAsString()).at("/detail/0/loc/1").asString())
                        .isEqualTo("size_bytes");
            });
        }
    }

    @Test
    void unknownRootPropertyHasExtraForbiddenError() throws Exception {
        assertError(
                "/__test/validation/shape",
                "{\"child\":{\"inner_name\":\"ok\"},\"surprise\":1}",
                """
                {"detail":[{"type":"extra_forbidden","loc":["body","surprise"],
                  "msg":"Extra inputs are not permitted","input":1}]}
                """);
    }

    @Test
    void nestedFieldUsesFullWirePathAndRejectedInput() throws Exception {
        assertError(
                "/__test/validation/shape",
                "{\"child\":{\"inner_name\":5}}",
                """
                {"detail":[{"type":"string_type","loc":["body","child","inner_name"],
                  "msg":"Input should be a valid string","input":5}]}
                """);
    }

    @Test
    void nestedUnknownPropertyUsesFullPath() throws Exception {
        assertError(
                "/__test/validation/shape",
                "{\"child\":{\"inner_name\":\"ok\",\"extra\":1}}",
                """
                {"detail":[{"type":"extra_forbidden","loc":["body","child","extra"],
                  "msg":"Extra inputs are not permitted","input":1}]}
                """);
    }

    @Test
    void arrayElementUsesNumericIndexAndRejectedInput() throws Exception {
        assertError(
                "/__test/validation/shape",
                "{\"child\":{\"inner_name\":\"ok\"},\"tags\":[\"ok\",9]}",
                """
                {"detail":[{"type":"string_type","loc":["body","tags",1],
                  "msg":"Input should be a valid string","input":9}]}
                """);
    }

    @Test
    void badUuidHasUuidParsingErrorAndContext() throws Exception {
        assertError(
                "/__test/validation/shape",
                "{\"child\":{\"inner_name\":\"ok\"},\"doc_id\":\"not-a-uuid\"}",
                """
                {"detail":[{"type":"uuid_parsing","loc":["body","doc_id"],
                  "msg":"Input should be a valid UUID, invalid character: found `n` at 1",
                  "input":"not-a-uuid","ctx":{"error":"invalid character: found `n` at 1"}}]}
                """);
    }

    @Test
    void badEnumHasExpectedValuesInMessageAndContext() throws Exception {
        assertError(
                "/__test/validation/shape",
                "{\"child\":{\"inner_name\":\"ok\"},\"kind\":\"zzz\"}",
                """
                {"detail":[{"type":"enum","loc":["body","kind"],
                  "msg":"Input should be 'a' or 'b'","input":"zzz",
                  "ctx":{"expected":"'a' or 'b'"}}]}
                """);
    }

    @Test
    void missingNestedObjectEchoesEnclosingParentObject() throws Exception {
        assertError(
                "/__test/validation/shape",
                "{\"tags\":[\"ok\"]}",
                """
                {"detail":[{"type":"missing","loc":["body","child"],
                  "msg":"Field required","input":{"tags":["ok"]}}]}
                """);
    }

    private void assertError(String path, String request, String expected) throws Exception {
        MvcResult result = postJson(path, request);
        assertThat(result.getResponse().getStatus()).isEqualTo(422);
        JsonNode actual = JSON.readTree(result.getResponse().getContentAsString());
        assertThat(actual).isEqualTo(JSON.readTree(expected));
    }

    private MvcResult postJson(String path, String request) throws Exception {
        return mvc.perform(post(path).contentType("application/json").content(request)).andReturn();
    }

    @TestConfiguration(proxyBeanMethods = false)
    @RestController
    static class ContractController {
        @PostMapping("/__test/validation/integer")
        ResponseEntity<Void> integer(@RequestBody IntegerBody body) {
            return ResponseEntity.status(201).build();
        }

        @PostMapping(LIMITED)
        ResponseEntity<Void> limited(@RequestBody LimitedBody body) {
            return ResponseEntity.status(201).build();
        }

        @PostMapping(ITEMS)
        ResponseEntity<Void> items(@Valid @RequestBody ItemsBody body) {
            return ResponseEntity.status(201).build();
        }

        @PostMapping(SIZED)
        ResponseEntity<Void> sized(@Valid @RequestBody SizedBody body) {
            return ResponseEntity.status(201).build();
        }

        @PostMapping("/__test/validation/shape")
        ResponseEntity<Void> shape(@Valid @RequestBody ShapeBody body) {
            return ResponseEntity.status(201).build();
        }
    }

    record IntegerBody(@JsonProperty("size_bytes") Long sizeBytes) {
    }

    record LimitedBody(@Schema(maxLength = 3) String text) {
    }

    record ItemsBody(@NotNull List<@NotNull @Valid Item> items) {
    }

    record Item(@NotNull String name, @NotNull Kind kind) {
    }

    record SizedBody(
            @Schema(maxLength = 3) @Size(max = 3) String both,
            @JsonProperty("size_only") @Size(max = 3) String sizeOnly,
            @JsonProperty("at_least_two") @Size(min = 2, message = "two or more") String atLeastTwo,
            @Valid SizedInner inner) {
    }

    record SizedInner(@Size(max = 2) List<Integer> items) {
    }

    record ShapeBody(
            @Valid @NotNull Child child,
            List<String> tags,
            @JsonProperty("doc_id") UUID docId,
            Kind kind) {
    }

    record Child(@NotNull @JsonProperty("inner_name") String innerName) {
    }

    enum Kind {
        a,
        b
    }
}
