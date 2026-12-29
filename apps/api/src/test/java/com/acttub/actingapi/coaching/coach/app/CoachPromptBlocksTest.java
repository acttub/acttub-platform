package com.acttub.actingapi.coaching.coach.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** 코치 프롬프트 칸: 비어 있으면 칸을 만들지 않고, 있으면 정해진 제목과 줄로 싣는다. */
class CoachPromptBlocksTest {
    @Test void theRecordedPromptHidesTheActorNameAndKeepsTheRestOfTheProfile() {
        ActorProfile profile = new ActorProfile("김배우", "선택 안 함", 25, List.of("매체(TV·영화)"), "5년 이상", "전문 배우");
        String prompt = CoachPrompt.actorProfileBlock(profile) + "## 최근 대화\n코치: 김배우님, 끝을 봐요";
        assertThat(CoachPrompt.withoutActorName(prompt, profile)).isEqualTo(prompt.replace("김배우", "[redacted]"));
        assertThat(CoachPrompt.withoutActorName("그대로", null)).isEqualTo("그대로");
    }

    @Test void noPriorMeansNoPriorSection() {
        assertThat(CoachPrompt.priorContextBlock(null)).isEmpty();
        assertThat(CoachPrompt.priorContextBlock(PriorContext.EMPTY)).isEmpty();
    }

    @Test void priorSectionNamesWhereTheEarlierTalkCameFromAndSkipsEmptyMemory() {
        Map<String, String> memory = new LinkedHashMap<>();
        memory.put("goal", "입시 합격");
        memory.put("tone", "");
        String same = CoachPrompt.priorContextBlock(new PriorContext(memory, "배우: 끝을 짧게 해 봤어", true, List.of(), List.of()));
        assertThat(same).contains("- 배우가 말한 목표: 입시 합격", "### 같은 연습에서 지난번에 나눈 이야기\n배우: 끝을 짧게 해 봤어")
                .doesNotContain("배우의 말투");
        String earlier = CoachPrompt.priorContextBlock(new PriorContext(Map.of(), "배우: 지난주 이야기", false, List.of(), List.of()));
        assertThat(earlier).contains("### 지난 연습에서 나눈 이야기\n배우: 지난주 이야기").doesNotContain("배우가 말한 목표");
        String history = CoachPrompt.priorContextBlock(new PriorContext(Map.of(), null, true, List.of(), List.of("1차: 말끝")));
        assertThat(history).contains("### 이 장면에서 지금까지\n- 1차: 말끝");
    }

    /** 배우가 지금 저장해 둔 값이라, 지난 것이 길어 잘려도 프로필은 온전히 실린다. 성별도 옛 기억으로 채우지 않는다. */
    @Test void aLongPriorIsClippedWhileTheProfileStaysWhole() {
        ActorProfile profile = new ActorProfile("김배우", "선택 안 함", 25, List.of("매체(TV·영화)", "연극"), "5년 이상", "전문 배우");
        assertThat(CoachPrompt.actorProfileBlock(null)).isEmpty();
        assertThat(CoachPrompt.actorProfileBlock(profile)).startsWith("## 배우 프로필\n").endsWith("""
                - 이름: 김배우
                - 성별: 선택 안 함
                - 만 나이: 25세
                - 추구하는 방향: 매체(TV·영화), 연극
                - 연기 경력: 5년 이상
                - 최종 목표: 전문 배우

                """);
        String block = CoachPrompt.priorContextBlock(new PriorContext(Map.of("goal", "긴 목표 ".repeat(400)), null, true, List.of(), List.of()));
        assertThat(block.codePointCount(0, block.length())).isLessThanOrEqualTo(1202);
        assertThat(block).endsWith("…\n\n");
    }
}
