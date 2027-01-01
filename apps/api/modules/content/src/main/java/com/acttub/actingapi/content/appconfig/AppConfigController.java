package com.acttub.actingapi.content.appconfig;

import java.util.List;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.web.OutputLanguage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 앱 설정(SOMA-939). 로그인 전(가입 화면)에도 쓰므로 인증 없이 준다 — 운영 값뿐이라 사람마다 다르지 않다. */
@Tag(name = "v2-app")
@RestController
@RequestMapping("/v2/app")
@Access(AccessLevel.OUTSIDE_GATE)
class AppConfigController {
    private final AppConfig config;
    private final AppConfigInvite invite;

    AppConfigController(AppConfigConfiguration configuration, InvitePolicy policy) {
        this.invite = new AppConfigInvite(policy.enabled(), policy.redeemWindow().toDays());
        this.config = configuration.appConfig();
    }

    @Operation(description = """
                    앱 출시 없이 바꾸는 운영 값 — 평가 요청 빈도, 리딩 자동 넘김·독백 판정 기준, 대본 같이 만들기 칩, 챌린지 영상 길이·기간, 친구 초대 조건. 초대 조건은 APP_CONFIG_FILE 로 바꿀 수 없다. 앱은 못 받으면
                    마지막으로 받은 값(없으면 앱에 든 값)을 쓴다.""")
    @SecurityRequirements
    @GetMapping("/config")
    ResponseEntity<AppConfigResponse> getAppConfig() {
        // 감정·상황 칩은 기기 언어(Accept-Language)를 따른다. 한국어가 아니면 영어 칩(SOMA-1033).
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).varyBy("Accept-Language")
                .body(AppConfigResponse.of(config, invite, OutputLanguage.isKorean()));
    }

    @Schema(name = "AppConfig")
    record AppConfigResponse(AppConfigRating rating, AppConfigReading reading, AppConfigCocreate cocreate,
            AppConfigChallenge challenge, AppConfigInvite invite) {

        static AppConfigResponse of(AppConfig c, AppConfigInvite invite, boolean korean) {
            var cc = korean ? c.cocreate() : c.cocreateEn();
            var r = c.rating();
            var x = c.reading();
            var ch = c.challenge();
            return new AppConfigResponse(
                    new AppConfigRating(r.coachEvery(), r.readingEvery(), r.minGapDays(), r.maxAsks()),
                    new AppConfigReading(x.vadThreshold(), x.silenceMs(), x.minSpeechMs(), x.maxListenMs(),
                            x.speechEndGraceMs(), x.advanceCoverage(), x.monologuePass(), x.monologueMissedBelow(),
                            x.monologueNextAt(), x.monologueTouchMin(), x.stableAdvanceMs()),
                    new AppConfigCocreate(cc.emotions(), cc.situations()),
                    new AppConfigChallenge(ch.entryMinSeconds(), ch.entryMaxSeconds(), ch.durationsDays()), invite);
        }
    }

    @Schema(description = "친구 초대 사용 여부와 가입 뒤 코드를 넣을 수 있는 기간(일)")
    record AppConfigInvite(boolean enabled, long redeemWindowDays) {
    }

    @Schema(description = "앱 평가 요청 — 코칭·리딩 몇 번마다 묻는지, 최소 간격(일), 최대 횟수")
    record AppConfigRating(int coachEvery, int readingEvery, int minGapDays, int maxAsks) {
    }

    @Schema(description = "리딩 자동 넘김(침묵 감지·말 끝 여유·말한 비율)과 독백 판정. monologue_pass 는 서버 판정과 같은 값")
    record AppConfigReading(double vadThreshold, int silenceMs, int minSpeechMs, int maxListenMs, int speechEndGraceMs,
            double advanceCoverage, double monologuePass, double monologueMissedBelow, double monologueNextAt,
            int monologueTouchMin, int stableAdvanceMs) {
    }

    @Schema(description = "대본 같이 만들기 칩. 감정은 서버가 받는 목록 안의 값만, 보이는 순서대로")
    record AppConfigCocreate(List<String> emotions, List<String> situations) {
    }

    @Schema(description = "챌린지 참여 영상 길이(초)와 기간(일). 최대 길이·기간은 서버 규칙과 같은 값")
    record AppConfigChallenge(int entryMinSeconds, int entryMaxSeconds, List<Integer> durationsDays) {
    }
}
