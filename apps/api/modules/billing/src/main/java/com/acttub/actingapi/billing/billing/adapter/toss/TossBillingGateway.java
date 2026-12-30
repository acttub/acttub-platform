package com.acttub.actingapi.billing.billing.adapter.toss;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.function.Supplier;

import com.acttub.actingapi.billing.billing.app.PgReviewGateway;
import com.acttub.actingapi.billing.billing.app.PgReviewSettings;
import com.acttub.actingapi.platform.http.RestClients;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import com.acttub.actingapi.platform.json.LenientJson;
import tools.jackson.databind.json.JsonMapper;

/**
 * 토스페이먼츠 자동결제(빌링) API 의 실물. 기본은 개별 연동 <b>테스트</b> 시크릿 키({@code test_sk_})만 쓰고, 호출 직전에도
 * 다시 검사한다(PG 심사용). ACTTUB Pro 웹 결제(SOMA-818)만 {@link #allowingLive} 로 라이브 키({@code live_sk_})도 쓴다 —
 * 그 경우에도 키 모양은 호출 직전에 다시 본다. 일반 결제 승인({@code /v1/payments/confirm})은 쓰지 않는다.
 *
 * <p><b>비밀 값 규칙</b>: authKey·billingKey·시크릿 키는 예외 메시지·로그에 싣지 않는다. 승인 URL 에 빌링키가 들어
 * 있어 {@link RestClientException} 의 메시지가 URL 을 싣기 때문에, 그 예외는 원인을 붙이지 않고 코드만 가진
 * {@link GatewayException} 으로 바꿔 던진다.
 */
public class TossBillingGateway implements PgReviewGateway {
    public static final String BASE_URL = "https://api.tosspayments.com";
    /** 공식 문서가 승인 API 의 최소 응답 대기를 60초로 안내한다. */
    static final Duration APPROVE_TIMEOUT = Duration.ofSeconds(65);
    static final Duration ISSUE_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();
    private static final Pattern CODE = Pattern.compile("[A-Z0-9_]{1,64}");
    /** 토스가 "처리 결과를 모른다/처리 중"이라고 말하는 코드 — 실패로 단정하지 않는다. */
    private static final Set<String> UNKNOWN_CODES = Set.of(
            "FAILED_INTERNAL_SYSTEM_PROCESSING",
            "FAILED_PAYMENT_INTERNAL_SYSTEM_PROCESSING",
            "UNKNOWN_PAYMENT_ERROR",
            "PROVIDER_ERROR",
            "IDEMPOTENT_REQUEST_PROCESSING");

    private static final Pattern LIVE_SECRET = Pattern.compile("live_sk_[A-Za-z0-9_-]{8,}");

    private final Supplier<String> secretKey;
    private final RestClient issueHttp;
    private final RestClient approveHttp;
    private final boolean liveAllowed;

    /** 테스트 키만 쓰는 실물(PG 심사용). */
    public TossBillingGateway(Supplier<String> secretKey) {
        this(secretKey, client(BASE_URL, ISSUE_TIMEOUT), client(BASE_URL, APPROVE_TIMEOUT), false);
    }

    /** 라이브 키도 쓰는 실물(ACTTUB Pro 웹 결제). 키 종류는 {@code BillingSettings} 가 이미 맞춰 본 값이다. */
    public static TossBillingGateway allowingLive(Supplier<String> secretKey) {
        return new TossBillingGateway(secretKey, client(BASE_URL, ISSUE_TIMEOUT), client(BASE_URL, APPROVE_TIMEOUT), true);
    }

    /** 테스트가 가짜 서버가 묶인 클라이언트를 끼운다. */
    public TossBillingGateway(Supplier<String> secretKey, RestClient issueHttp, RestClient approveHttp, boolean liveAllowed) {
        this.secretKey = secretKey;
        this.issueHttp = issueHttp;
        this.approveHttp = approveHttp;
        this.liveAllowed = liveAllowed;
    }

    private static RestClient client(String baseUrl, Duration read) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(CONNECT_TIMEOUT)
                .build());
        factory.setReadTimeout(read);
        return RestClients.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Override
    public String issueBillingKey(String authKey, String customerKey) {
        return issue(authKey, customerKey).billingKey();
    }

    /** 응답의 {@code cardCompany}·{@code cardNumber}(가린 번호)를 함께 읽는다. 없으면 {@code null}. */
    @Override
    public IssuedKey issue(String authKey, String customerKey) {
        String authorization = authorization();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("authKey", authKey);
        body.put("customerKey", customerKey);
        Reply reply = send(issueHttp, "/v1/billing/authorizations/issue", authorization, body, null);
        if (reply.status() / 100 != 2) {
            throw rejected(reply, "billing_key_failed");
        }
        String billingKey = LenientJson.asText(reply.json().path("billingKey"), "");
        if (billingKey.isBlank()) {
            throw new GatewayException(GatewayException.Outcome.REJECTED, "billing_key_missing");
        }
        JsonNode json = reply.json();
        String company = json.path("cardCompany").isString() ? LenientJson.asText(json.path("cardCompany")) : null;
        String number = json.path("cardNumber").isString()
                ? LenientJson.asText(json.path("cardNumber"))
                : (json.path("card").path("number").isString() ? LenientJson.asText(json.path("card").path("number")) : null);
        return new IssuedKey(billingKey, shortText(company), shortText(number));
    }

    @Override
    public Approval approve(String billingKey, String customerKey, String orderId, long amount, String orderName,
            String idempotencyKey) {
        return approve(billingKey, customerKey, orderId, amount, orderName, null, idempotencyKey);
    }

    /**
     * {@code customerEmail} 을 넣으면 토스가 결제 승인·취소 때 그 주소로 결제내역 메일을 보낸다(전자상거래법 제13조 제2항의
     * 계약내용 전자문서 교부). 비었거나 토스 한도(100자)를 넘거나 메일 모양이 아니면 보내지 않고 결제만 진행한다.
     */
    public Approval approve(String billingKey, String customerKey, String orderId, long amount, String orderName,
            String customerEmail, String idempotencyKey) {
        String authorization = authorization();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("customerKey", customerKey);
        body.put("amount", amount);
        body.put("orderId", orderId);
        body.put("orderName", orderName);
        String email = receiptEmail(customerEmail);
        if (email != null) {
            body.put("customerEmail", email);
        }
        Reply reply = send(approveHttp, "/v1/billing/" + billingKey, authorization, body, idempotencyKey);
        if (reply.status() / 100 == 5) {
            throw new GatewayException(GatewayException.Outcome.UNKNOWN, "gateway_server_error");
        }
        if (reply.status() / 100 != 2) {
            throw rejected(reply, "approval_failed");
        }
        return payment(reply.json());
    }

    /**
     * 주문 ID 로 결제를 조회한다({@code GET /v1/payments/orders/{orderId}}). 승인하지 않는다. 2xx 면 토스의 결제 상태·주문 ID·
     * 금액·승인 시각을 돌려준다. 그 밖의 응답(주문 없음 404 포함)과 연결 실패는 모두 결과 모름 예외다. 조회의 실패는 결제의 실패가
     * 아니기 때문이다. 조회는 짧은 호출이라 발급과 같은 15초 클라이언트를 쓴다.
     */
    public Approval lookup(String orderId) {
        String authorization = authorization();
        Reply reply;
        try {
            reply = issueHttp.get()
                    .uri("/v1/payments/orders/{orderId}", orderId)
                    .header("Authorization", authorization)
                    .exchange((sent, response) -> new Reply(
                            response.getStatusCode().value(),
                            new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
        } catch (RestClientException failure) {
            throw new GatewayException(GatewayException.Outcome.UNKNOWN, "gateway_unreachable");
        }
        if (reply.status() / 100 != 2) {
            String code = LenientJson.asText(reply.json().path("code"), "");
            throw new GatewayException(GatewayException.Outcome.UNKNOWN, CODE.matcher(code).matches() ? code : "lookup_failed");
        }
        return payment(reply.json());
    }

    /** 승인·조회 응답의 결제 객체에서 상태·주문 ID·금액·승인 시각을 읽는다. */
    private static Approval payment(JsonNode json) {
        JsonNode total = json.has("totalAmount") ? json.get("totalAmount") : json.path("amount");
        return new Approval(
                LenientJson.asText(json.path("status"), ""),
                LenientJson.asText(json.path("orderId"), ""),
                total.isNumber() ? LenientJson.asLong(total) : -1L,
                json.path("approvedAt").isString() ? LenientJson.asText(json.path("approvedAt")) : null);
    }

    private String authorization() {
        String key = secretKey.get();
        // 설정 검사를 통과했더라도 호출 직전에 다시 본다 — 라이브를 허락하지 않은 실물은 라이브 키로 어떤 요청도 보내지 않는다.
        boolean live = liveAllowed && key != null && LIVE_SECRET.matcher(key).matches();
        if (!live && !PgReviewSettings.isTestSecretKey(key)) {
            throw new GatewayException(GatewayException.Outcome.REJECTED, "secret_key_not_test");
        }
        return "Basic " + Base64.getEncoder().encodeToString((key + ":").getBytes(StandardCharsets.UTF_8));
    }

    private Reply send(RestClient http, String path, String authorization, Map<String, Object> body,
            String idempotencyKey) {
        try {
            RestClient.RequestBodySpec request = http.post()
                    .uri(path)
                    .header("Authorization", authorization)
                    .contentType(MediaType.APPLICATION_JSON);
            if (idempotencyKey != null) {
                request = request.header("Idempotency-Key", idempotencyKey);
            }
            return request.body(JSON.writeValueAsString(body)).exchange((sent, response) -> new Reply(
                    response.getStatusCode().value(),
                    new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
        } catch (RestClientException | tools.jackson.core.JacksonException failure) {
            // 원인을 붙이지 않는다: 메시지에 빌링키가 든 URL 이 실린다.
            throw new GatewayException(GatewayException.Outcome.UNKNOWN, "gateway_unreachable");
        }
    }

    /** 표시용 짧은 글만 받는다(카드사 이름·가린 번호). 그 밖에는 버린다. */
    private static String shortText(String value) {
        if (value == null || value.isBlank() || value.length() > 40) {
            return null;
        }
        return value.matches("[\\p{L}0-9*\\- ]+") ? value : null;
    }

    private static GatewayException rejected(Reply reply, String fallbackCode) {
        String code = LenientJson.asText(reply.json().path("code"), "");
        if (!CODE.matcher(code).matches()) {
            code = fallbackCode;
        }
        GatewayException.Outcome outcome =
                UNKNOWN_CODES.contains(code) ? GatewayException.Outcome.UNKNOWN : GatewayException.Outcome.REJECTED;
        return new GatewayException(outcome, code);
    }

    static String receiptEmail(String email) {
        if (email == null) {
            return null;
        }
        String trimmed = email.trim();
        if (trimmed.isEmpty() || trimmed.length() > 100 || !trimmed.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            return null;
        }
        return trimmed;
    }

    private record Reply(int status, String body) {
        JsonNode json() {
            try {
                return JSON.readTree(body == null || body.isBlank() ? "{}" : body);
            } catch (Exception notJson) {
                return JSON.createObjectNode();
            }
        }
    }
}
