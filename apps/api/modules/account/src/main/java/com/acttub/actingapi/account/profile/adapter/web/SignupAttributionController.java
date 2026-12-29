package com.acttub.actingapi.account.profile.adapter.web;

import java.util.List;

import com.acttub.actingapi.account.profile.adapter.web.ProfileDtos.AirbridgeDeviceRequest;
import com.acttub.actingapi.account.profile.adapter.web.ProfileDtos.DiscoveryAnswerRequest;
import com.acttub.actingapi.account.profile.adapter.web.ProfileDtos.SignupAttributionRequest;
import com.acttub.actingapi.account.profile.app.SignupAttributionService;
import com.acttub.actingapi.account.profile.domain.AirbridgeDevice;
import com.acttub.actingapi.account.profile.domain.DiscoveryAnswer;
import com.acttub.actingapi.account.profile.domain.SignupAttribution;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.web.ApiValidationException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 가입한 회원이 어디서 왔는지의 기록. 앱만 부른다 — 웹은 가입 요청에 출처를 함께 싣는다. */
@RestController
@RequestMapping("/v2/me")
@Access(AccessLevel.PROTECTED)
class SignupAttributionController {

    private final SignupAttributionService attributions;
    private final AccessGate auth;

    SignupAttributionController(SignupAttributionService attributions, AccessGate auth) {
        this.attributions = attributions;
        this.auth = auth;
    }

    @Operation(
            summary = "Record Signup Attribution",
            description = """
                    이 기기에서 새로 가입한 계정의 유입 광고(Airbridge 설치 귀속 결과)를 적는다. 계정마다 처음 온
                    값만 남고, 다시 보내도 바꾸지 않은 채 204 다 — 재시도에 안전하다. 보호 기능이라 동의와 프로필이
                    끝난 회원만 부를 수 있다. 게스트는 403 member_only.""",
            operationId = "record_signup_attribution_v2_me_signup_attribution_put",
            tags = "v2-me",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Successful Response"),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @PutMapping("/signup-attribution")
    ResponseEntity<Void> recordSignupAttribution(
            @Valid @RequestBody SignupAttributionRequest body, HttpServletRequest request) {
        var user = auth.gatedUser(request);
        attributions.recordSignupAttribution(user.id(), signupAttribution(body), SignupAttribution.RECORDED_VIA_APP);
        return ResponseEntity.noContent().build();
    }

    @Operation(
            summary = "Record Airbridge Device",
            description = """
                    앱이 SDK 콜백으로 유입 광고를 못 보낼 때를 대비해, 서버가 Airbridge 에서 설치 귀속을 다시 가져오도록 Airbridge
                    기기 ID(안드로이드 GAID, iOS IDFA/IDFV)를 한 번 넘긴다. 서버는 귀속을 적거나 24시간이 지나면 이 ID 를
                    지운다. 이미 유입 기록이 있거나 서버 기능이 꺼져 있으면 아무것도 하지 않고 204 다 — 재시도에 안전하다.
                    device_uuid 가 36자 UUID 가 아니거나 모두 0 이면(광고 추적 제한) 422. 동의와 프로필이 끝난 회원만 부를 수
                    있다. 게스트는 403 member_only.""",
            operationId = "record_airbridge_device_v2_me_airbridge_device_put",
            tags = "v2-me",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Successful Response"),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @PutMapping("/airbridge-device")
    ResponseEntity<Void> recordAirbridgeDevice(
            @Valid @RequestBody AirbridgeDeviceRequest body, HttpServletRequest request) {
        var user = auth.gatedUser(request);
        if (!SignupAttribution.AIRBRIDGE_PLATFORMS.contains(body.platform())) {
            throw ApiValidationException.valueError(
                    List.of("body", "platform"), "platform must be one of: ios, android", body.platform());
        }
        // 값은 기기 ID 라 오류 입력에 되돌려 싣지 않는다.
        if (!AirbridgeDevice.isUsable(body.deviceUuid())) {
            throw ApiValidationException.valueError(
                    List.of("body", "device_uuid"), "device_uuid must be a non-zero 36-character UUID", null);
        }
        attributions.recordAirbridgeDevice(user.id(), body.platform(), body.deviceUuid());
        return ResponseEntity.noContent().build();
    }

    @Operation(
            summary = "Record Discovery Answer",
            description = """
                    가입 직후 배우가 답한 "액터브를 처음 어디서 알게 됐어요?"를 적는다(SOMA-649). source 가 null 이면
                    건너뛴 것이다. detail 은 source=instagram 일 때만, other_text 는 source=other 일 때만(30자 이하)
                    받는다. 계정마다 처음 온 값만 남고, 다시 보내도 바꾸지 않은 채 204 다. 동의와 프로필이 끝난 회원만
                    부를 수 있다. 게스트는 403 member_only. 이 값은 자기 응답이며 광고 플랫폼 귀속과 별개다.""",
            operationId = "record_discovery_answer_v2_me_discovery_put",
            tags = "v2-me",
            security = @SecurityRequirement(name = "HTTPBearer"))
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Successful Response"),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @PutMapping("/discovery")
    ResponseEntity<Void> recordDiscoveryAnswer(
            @RequestBody DiscoveryAnswerRequest body, HttpServletRequest request) {
        var user = auth.gatedUser(request);
        attributions.recordDiscoveryAnswer(user.id(), discoveryAnswer(body));
        return ResponseEntity.noContent().build();
    }

    private static SignupAttribution signupAttribution(SignupAttributionRequest body) {
        if (!SignupAttribution.AIRBRIDGE_SOURCE.equals(body.source())) {
            throw ApiValidationException.valueError(
                    List.of("body", "source"), "source must be one of: airbridge", body.source());
        }
        if (!SignupAttribution.AIRBRIDGE_PLATFORMS.contains(body.platform())) {
            throw ApiValidationException.valueError(
                    List.of("body", "platform"), "platform must be one of: ios, android", body.platform());
        }
        String channel = attributionValue("channel", body.channel());
        if (channel == null) {
            throw ApiValidationException.valueError(
                    List.of("body", "channel"), "channel must be a non-empty string", body.channel());
        }
        return new SignupAttribution(
                body.source(),
                body.platform(),
                channel,
                null,
                attributionValue("campaign", body.campaign()),
                attributionValue("ad_group", body.adGroup()),
                attributionValue("ad_creative", body.adCreative()),
                attributionValue("content", body.content()),
                attributionValue("term", body.term()),
                attributionValue("sub_publisher", body.subPublisher()));
    }

    private static DiscoveryAnswer discoveryAnswer(DiscoveryAnswerRequest body) {
        String source = body.source();
        if (source != null && !DiscoveryAnswer.SOURCES.contains(source)) {
            throw ApiValidationException.valueError(
                    List.of("body", "source"),
                    "source must be one of: " + String.join(", ", DiscoveryAnswer.SOURCES),
                    source);
        }
        String detail = body.detail();
        if (detail != null) {
            if (!DiscoveryAnswer.INSTAGRAM.equals(source)) {
                throw ApiValidationException.valueError(
                        List.of("body", "detail"), "detail is only allowed when source is instagram", detail);
            }
            if (!DiscoveryAnswer.INSTAGRAM_DETAILS.contains(detail)) {
                throw ApiValidationException.valueError(
                        List.of("body", "detail"),
                        "detail must be one of: " + String.join(", ", DiscoveryAnswer.INSTAGRAM_DETAILS),
                        detail);
            }
        }
        String otherText = body.otherText() == null ? null : body.otherText().strip();
        if (otherText != null && otherText.isEmpty()) {
            otherText = null;
        }
        if (otherText != null) {
            if (!DiscoveryAnswer.OTHER.equals(source)) {
                throw ApiValidationException.valueError(
                        List.of("body", "other_text"), "other_text is only allowed when source is other", body.otherText());
            }
            if (otherText.codePointCount(0, otherText.length()) > DiscoveryAnswer.OTHER_TEXT_MAX_LENGTH) {
                throw ApiValidationException.valueError(
                        List.of("body", "other_text"),
                        "other_text must be at most " + DiscoveryAnswer.OTHER_TEXT_MAX_LENGTH + " characters",
                        body.otherText());
            }
        }
        return new DiscoveryAnswer(source, detail, otherText);
    }

    /** 앞뒤 공백을 걷고, 비었으면 {@code null}. {@link SignupAttribution#MAX_LENGTH} 를 넘으면 422 다. */
    private static String attributionValue(String field, String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.strip();
        if (value.isEmpty()) {
            return null;
        }
        if (value.codePointCount(0, value.length()) > SignupAttribution.MAX_LENGTH) {
            throw ApiValidationException.valueError(
                    List.of("body", field),
                    field + " must be at most " + SignupAttribution.MAX_LENGTH + " characters",
                    raw);
        }
        return value;
    }
}
