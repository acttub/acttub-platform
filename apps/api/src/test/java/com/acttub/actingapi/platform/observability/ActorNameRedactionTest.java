package com.acttub.actingapi.platform.observability;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ActorNameRedactionTest {

    @Test
    @DisplayName("account.profile: 기록에 실을 글에서 배우 이름은 프로필 칸이든 대화든 모두 가린다")
    void everyMentionOfTheNameIsMasked() {
        assertThat(ActorNameRedaction.mask("- 이름: 김배우\n코치: 김배우님, 끝을 봐요\n배우: 김배우라고 불러 주세요", "김배우"))
                .isEqualTo("- 이름: [redacted]\n코치: [redacted]님, 끝을 봐요\n배우: [redacted]라고 불러 주세요");
        assertThat(ActorNameRedaction.mask("Al, look at the end. also try al again", "Al"))
                .isEqualTo("[redacted], look at the end. also try [redacted] again");
        assertThat(ActorNameRedaction.mask("- 이름: 솔\n솔님, 솔직하게 해 봐요. 솔 씨", "솔"))
                .isEqualTo("- 이름: [redacted]\n[redacted]님, 솔직하게 해 봐요. [redacted] 씨");
        assertThat(ActorNameRedaction.mask("값은 $1 이고 a.b 는 그대로", "a.b")).isEqualTo("값은 $1 이고 [redacted] 는 그대로");
    }

    @Test
    @DisplayName("account.profile: 프로필이 실리지 않은 호출의 기록은 글자 하나 바뀌지 않는다")
    void withoutANameTheTextIsUntouched() {
        String text = "## 최근 대화\n배우: 안녕";
        assertThat(ActorNameRedaction.mask(text, null)).isSameAs(text);
        assertThat(ActorNameRedaction.mask(text, " ")).isSameAs(text);
        assertThat(ActorNameRedaction.mask(null, "김배우")).isNull();
    }
}
