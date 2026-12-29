package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.acttub.actingapi.integration.observation.DirectVideoModel;
import com.acttub.actingapi.platform.web.OutputLanguage;
import org.junit.jupiter.api.Test;
import com.acttub.actingapi.coaching.coach.domain.PracticeLoopRouter;

/** 영상 직접 코치 프롬프트 조각: 한국어 Locale 은 기본(null)과 같은 글을, 그 밖의 말은 그 말의 글을 고른다. */
class DirectVideoPromptsLanguageTest {
    @Test void anExplicitKoreanLocaleReadsTheSamePromptsAsTheDefault() {
        UUID practice = UUID.fromString("00000000-0000-0000-0000-000000000007");
        assertThat(DirectVideoPrompts.practiceLoop(practice, Locale.KOREAN)).isEqualTo(DirectVideoPrompts.practiceLoop(practice, null));
        assertThat(DirectVideoPrompts.practiceLoopTurn(Locale.KOREAN)).isEqualTo(DirectVideoPrompts.practiceLoopTurn());
        assertThat(DirectVideoPrompts.practiceLoopShorten(50, Locale.KOREAN)).isEqualTo(DirectVideoPrompts.practiceLoopShorten(50, null));
        assertThat(DirectVideoPrompts.practiceLoopTask(PracticeLoopRouter.GAP, Locale.KOREAN))
                .isEqualTo(DirectVideoPrompts.practiceLoopTask(PracticeLoopRouter.GAP, null));
        assertThat(DirectVideoPrompts.practiceLoopTask(PracticeLoopRouter.WANT, Locale.KOREAN))
                .isEqualTo(DirectVideoPrompts.practiceLoopTask(PracticeLoopRouter.WANT, null));
    }

    @Test void otherLanguagesGetTheirOwnTextOrALanguageDirective() {
        assertThat(DirectVideoPrompts.practiceLoopShorten(50, Locale.JAPANESE))
                .isEqualTo(DirectVideoPrompts.practiceLoopShorten(50, null) + OutputLanguage.directiveFor(Locale.JAPANESE));
        assertThat(DirectVideoPrompts.practiceLoopTask(PracticeLoopRouter.GAP, Locale.ENGLISH))
                .isNotEqualTo(DirectVideoPrompts.practiceLoopTask(PracticeLoopRouter.GAP, null));
    }

    /** 서버는 설계 칸을 한국어 이름으로 읽는다. 한쪽에만 칸을 더하면 그 말을 쓰는 배우의 다음 답부터 재료가 빈다. */
    @Test void bothLanguagesWriteTheSameDesignFields() {
        assertThat(designFields(DirectVideoPrompts.practiceLoopEnglish())).isEqualTo(designFields(DirectVideoPrompts.practiceLoop()))
                .contains("근본 문제", "확인할 대사", "말 거는 대상", "왜 이 배우의 문제인가", "첫 질문 모양");
    }

    private static List<String> designFields(String prompt) {
        String design = prompt.substring(prompt.lastIndexOf("\n<설계>\n"), prompt.lastIndexOf("\n</설계>"));
        return Pattern.compile("(?m)^([^:\\[\\n]+): \\[").matcher(design).results().map(found -> found.group(1)).toList();
    }

    @Test void theRootPathIsPickedByNumberOrNameAndUnknownValuesGetNothing() {
        assertThat(DirectVideoPrompts.practiceLoopRoot(null, null)).isEmpty();
        assertThat(DirectVideoPrompts.practiceLoopRoot(" ", null)).isEmpty();
        assertThat(DirectVideoPrompts.practiceLoopRoot("9 모름", null)).isEmpty();
        assertThat(DirectVideoPrompts.practiceLoopRoot("2", Locale.KOREAN)).isEqualTo(DirectVideoPrompts.practiceLoopRoot("목적이 흐림", null))
                .isNotEmpty();
        assertThat(DirectVideoPrompts.practiceLoopRoot("관계", Locale.ENGLISH)).isNotEqualTo(DirectVideoPrompts.practiceLoopRoot("관계", null));
    }

    @Test void theContinuationBlockNeedsAnEarlierConversation() {
        assertThat(DirectVideoPrompts.continuation(null, null)).isEmpty();
        assertThat(DirectVideoPrompts.continuation(new PriorContext(Map.of(), " ", true, List.of(), List.of()), null)).isEmpty();
        String withoutSummary = DirectVideoPrompts.continuation(
                new PriorContext(Map.of(), "배우: 다시 해 볼게", true, List.of(), List.of()), Locale.KOREAN);
        assertThat(withoutSummary).doesNotContain("### 지난 회차 요약").endsWith("### 지난 회차 마지막 대화\n배우: 다시 해 볼게");
    }

    @Test void unknownTasksAreHandledExplicitly() {
        assertThatThrownBy(() -> DirectVideoPrompts.practiceLoopTask("없는 일", null)).hasMessage("practice loop task is missing: 없는 일");
        assertThat(DirectVideoPrompts.withAudioFacts("지시", new DirectVideoModel.Video("f", "u", "video/mp4", true))).isEqualTo("지시");
        assertThat(DirectVideoPrompts.withAudioFacts("지시", null)).isEqualTo("지시");
        assertThat(DirectVideoPrompts.withAudioFacts("지시", new DirectVideoModel.Video("f", "u", "video/mp4", false)))
                .endsWith("\n\n지시").isNotEqualTo("지시");
    }
}
