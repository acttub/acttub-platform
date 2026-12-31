package com.acttub.actingapi.content.appconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import com.acttub.actingapi.community.challenge.ChallengeRules;
import com.acttub.actingapi.reading.reading.CocreateRules;
import com.acttub.actingapi.reading.reading.LineMatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** app.config(SOMA-939) — 기본 파일, 덮을 파일, 잘못된 칸의 기본값 돌림, 서버 규칙과 같은 값. */
class AppConfigConfigurationTest {

    @TempDir Path dir;

    private AppConfig load(String file) throws Exception {
        return new AppConfigConfiguration(file).appConfig();
    }

    @Test
    void 초대_조건은_덮을_파일과_무관하게_접수_설정을_따른다() throws Exception {
        var file = Files.writeString(dir.resolve("override.json"), """
                {"invite":{"enabled":true,"redeem_window_days":7}}
                """);
        record Policy(boolean enabled, Duration redeemWindow) implements InvitePolicy {}
        var controller = new AppConfigController(new AppConfigConfiguration(file.toString()),
                new Policy(false, Duration.ofDays(13)));
        assertThat(controller.getAppConfig().getBody().invite())
                .isEqualTo(new AppConfigController.AppConfigInvite(false, 13));
    }

    @Test
    void 기본값은_앱에_들어_있던_값과_같다() throws Exception {
        AppConfig c = load("");
        assertThat(c.rating()).isEqualTo(new AppConfig.Rating(2, 2, 7, 3));
        // 넘김 받아쓰기 비율은 0.9로 시작했다(SOMA-804). 11/2 0.7로 낮췄지만 앱 설정이 401이라 내려가지 않다가
        // 11/3 401을 고친 뒤 모든 앱이 0.7을 받자, 대사 중간의 사이에서 다음 줄로 넘어간다는 제보가 왔다(11/5).
        // 12/26 「다음 줄로 안 넘어가요」 평가로 말 끝 1.2초·보조 넘김 1.2초·비율 0.8로 줄였다(SOMA-1422). 이 세 칸은
        // 앱 기본값(1800·0.9·1800)과 다르다 — 앱 기본값은 서버 설정을 못 받을 때만 쓴다.
        assertThat(c.reading()).isEqualTo(new AppConfig.Reading(0.015, 1200, 400, 60000, 1300, 0.8, 0.72, 0.3, 0.8, 3, 1200));
        assertThat(c.cocreate().emotions()).containsExactly("서운함", "설렘", "분노", "슬픔", "긴장", "담담함");
        assertThat(c.cocreate().situations()).containsExactly("오랜만의 재회", "이별", "오디션 직전", "가족 다툼", "고백", "사과");
        // 한국어가 아닌 기기용 칩(SOMA-1033) — 보이는 순서는 한국어 칩과 같은 뜻 순서다.
        assertThat(c.cocreateEn().emotions()).containsExactly("Hurt", "Excitement", "Anger", "Sadness", "Nervousness", "Calm");
        assertThat(c.cocreateEn().situations())
                .containsExactly("Reunion after years", "Breakup", "Right before an audition", "Family fight", "Confession", "Apology");
        assertThat(c.challenge()).isEqualTo(new AppConfig.Challenge(3, 60, List.of(7, 14)));
    }

    @Test
    void 서버가_막는_규칙은_각_도메인_규칙과_같은_값이다() throws Exception {
        AppConfig c = load("");
        assertThat(c.reading().monologuePass()).isEqualTo(LineMatch.PASS_THRESHOLD);
        assertThat(c.challenge().entryMaxSeconds() * 1000).isEqualTo(ChallengeRules.ENTRY_VIDEO_MAX_MS);
        assertThat(c.challenge().durationsDays()).allMatch(ChallengeRules::duration);
        assertThat(ChallengeRules.duration(7) && ChallengeRules.duration(14) && !ChallengeRules.duration(30)).isTrue();
        assertThat(AppConfigConfiguration.RULES.allowedEmotions()).containsExactlyInAnyOrderElementsOf(CocreateRules.EMOTIONS);
        assertThat(AppConfigConfiguration.RULES.allowedEmotionsEn()).containsExactlyInAnyOrderElementsOf(CocreateRules.EMOTIONS_EN);
    }

    @Test
    void 말끝_없는_보조_넘김은_0이면_끄고_빠졌거나_범위_밖이면_기본값이다() throws Exception {
        Path off = dir.resolve("off.json");
        Files.writeString(off, """
                { "reading": { "stable_advance_ms": 0 } }
                """);
        assertThat(load(off.toString()).reading().stableAdvanceMs()).as("0 은 끔").isEqualTo(0);
        Path nulled = dir.resolve("null.json");
        Files.writeString(nulled, """
                { "reading": { "stable_advance_ms": null } }
                """);
        assertThat(load(nulled.toString()).reading().stableAdvanceMs()).as("null 은 끔이 아니라 기본값").isEqualTo(1200);
        Path big = dir.resolve("big.json");
        Files.writeString(big, """
                { "reading": { "stable_advance_ms": 60001 } }
                """);
        assertThat(load(big.toString()).reading().stableAdvanceMs()).isEqualTo(1200);
        Path negative = dir.resolve("negative.json");
        Files.writeString(negative, """
                { "reading": { "stable_advance_ms": -1 } }
                """);
        assertThat(load(negative.toString()).reading().stableAdvanceMs()).isEqualTo(1200);
    }
    @Test
    void 덮을_파일은_칸마다_덮고_잘못된_칸은_기본값으로_돌린다() throws Exception {
        Path file = dir.resolve("app-config.json");
        Files.writeString(file, """
                {
                  "rating": { "coach_every": 5 },
                  "reading": { "silence_ms": -1, "advance_coverage": 0.85, "monologue_pass": 0.1 },
                  "cocreate": { "emotions": ["설렘", "없는 감정"], "situations": ["  ", "첫 만남"] },
                  "없앤_칸": { "ko": ["모르는 칸은 무시한다"] },
                  "challenge": { "entry_min_seconds": 5, "entry_max_seconds": 999, "durations_days": [30] }
                }
                """);
        AppConfig c = load(file.toString());
        assertThat(c.rating()).isEqualTo(new AppConfig.Rating(5, 2, 7, 3));
        assertThat(c.reading().silenceMs()).as("음수는 기본값").isEqualTo(1200);
        assertThat(c.reading().advanceCoverage()).isEqualTo(0.85);
        assertThat(c.reading().monologuePass()).as("서버 판정선은 파일로 못 바꾼다").isEqualTo(0.72);
        assertThat(c.cocreate().emotions()).as("서버가 받지 않는 감정은 뺀다").containsExactly("설렘");
        assertThat(c.cocreate().situations()).containsExactly("첫 만남");
        assertThat(c.challenge()).as("최대 길이·기간은 서버 규칙").isEqualTo(new AppConfig.Challenge(5, 60, List.of(7, 14)));
    }

    @Test
    void 덮을_파일을_못_읽거나_모양이_틀리면_기본값으로_선다() throws Exception {
        AppConfig defaults = load("");
        assertThat(load(dir.resolve("없는 파일.json").toString())).isEqualTo(defaults);
        Path broken = dir.resolve("broken.json");
        Files.writeString(broken, "{ \"rating\": { \"coach_every\": \"많이\" ");
        assertThat(load(broken.toString())).isEqualTo(defaults);
        Path wrongType = dir.resolve("wrong.json");
        Files.writeString(wrongType, "{ \"rating\": { \"coach_every\": \"많이\" } }");
        assertThat(load(wrongType.toString())).isEqualTo(defaults);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "null",
            "{\"cocreate\":{\"emotions\":[null]}}",
            "{\"cocreate_en\":{\"emotions\":[\"Hurt\",null]}}"})
    void 빈_파일과_최상위_null과_감정_목록의_null은_설정_검증에서_멈춘다(String body) throws Exception {
        Path file = Files.writeString(dir.resolve("override.json"), body);
        assertThatThrownBy(() -> load(file.toString())).isInstanceOf(NullPointerException.class);
    }

    @Test
    void 언어별로_허용된_감정과_공백을_걷은_상황을_남기고_빈_목록은_해당_언어의_기본값을_쓴다() throws Exception {
        Path file = Files.writeString(dir.resolve("chips.json"), """
                {
                  "cocreate": {"emotions":["Calm"], "situations":[null,"  "]},
                  "cocreate_en": {"emotions":["Calm","설렘","Calm","Hurt"], "situations":[null,"  Warmup  "]}
                }
                """);
        AppConfig c = load(file.toString());
        assertThat(c.cocreate()).isEqualTo(load("").cocreate());
        assertThat(c.cocreateEn().emotions()).containsExactly("Calm", "Hurt");
        assertThat(c.cocreateEn().situations()).containsExactly("Warmup");
    }
}
