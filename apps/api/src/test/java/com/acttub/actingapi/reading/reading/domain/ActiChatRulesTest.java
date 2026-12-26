package com.acttub.actingapi.reading.reading.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.domain.ActiChatRules.Parsed;
import com.acttub.actingapi.reading.reading.domain.ActiChatRules.Quote;
import com.acttub.actingapi.reading.reading.domain.ActiChatRules.Quoted;
import com.acttub.actingapi.reading.reading.domain.ActiChatRules.ScriptLine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 액티한테 질문하기(reading.acti-chat)의 답 읽기와 인용 대조. */
class ActiChatRulesTest {

    static final UUID FIRST = UUID.randomUUID();
    static final UUID SECOND = UUID.randomUUID();
    static final List<ScriptLine> SCRIPT = List.of(
            new ScriptLine(FIRST, 0, "냄새는   남았는데..."),
            new ScriptLine(SECOND, 1, "제 집입니다. 들어오세요."));

    @Test
    @DisplayName("태그 답은 말풍선과 보기로 읽고, 보기 앞의 「- 」·번호와 빈 줄은 뗀다")
    void parsesTaggedReply() {
        Parsed parsed = ActiChatRules.parse("""
                <말풍선>떨림은 숨부터 잡아요.</말풍선>
                <말풍선>문 앞에서 4초 들이쉬고 6초 내쉬어 보세요.</말풍선>
                <보기>- 해 볼게요
                2. 다른 방법은요?

                대본으로 볼래요
                넷째는 버려요</보기>
                """);

        assertThat(parsed.bubbles()).containsExactly("떨림은 숨부터 잡아요.", "문 앞에서 4초 들이쉬고 6초 내쉬어 보세요.");
        assertThat(parsed.choices()).containsExactly("해 볼게요", "다른 방법은요?", "대본으로 볼래요");
        assertThat(parsed.empty()).isFalse();
    }

    @Test
    @DisplayName("태그가 없으면 빈 줄로 나눈 문단을 말풍선으로 읽고 보기는 비운다")
    void fallsBackToParagraphs() {
        Parsed parsed = ActiChatRules.parse("첫 문단이에요.\n\n둘째 문단이에요.\n이어지는 줄.\n\n\n셋째예요.");

        assertThat(parsed.bubbles()).containsExactly("첫 문단이에요.", "둘째 문단이에요.\n이어지는 줄.", "셋째예요.");
        assertThat(parsed.choices()).isEmpty();
    }

    @Test
    @DisplayName("말풍선이 셋을 넘으면 셋째에 뒤를 합친다")
    void foldsExtraBubbles() {
        Parsed parsed = ActiChatRules.parse("<말풍선>하나</말풍선><말풍선>둘</말풍선><말풍선>셋</말풍선><말풍선>넷</말풍선>");

        assertThat(parsed.bubbles()).containsExactly("하나", "둘", "셋\n넷");
    }

    @Test
    @DisplayName("닫히지 않은 태그 조각은 지우고, 보기만 있는 답은 문단으로 읽는다")
    void removesBrokenTags() {
        Parsed broken = ActiChatRules.parse("<말풍선>닫히지 않은 말\n\n<보기>네\n아니요");
        assertThat(broken.bubbles()).containsExactly("닫히지 않은 말");
        assertThat(broken.choices()).isEmpty();

        assertThat(ActiChatRules.parse("  ").empty()).isTrue();
        assertThat(ActiChatRules.parse("<말풍선> </말풍선><보기>네</보기>").empty()).isTrue();
    }

    @Test
    @DisplayName("대본에 있는 인용은 공백·말줄임표 차이를 무시하고 첫 줄의 위치를 주며 글은 그대로 둔다")
    void matchesQuotesInScript() {
        Quoted quoted = ActiChatRules.quote(List.of(
                "「냄새는 남았는데…」(p.1) 앞에서 멈춰요.",
                "「제 집입니다.」는 당연하게, 「들어오세요」(p. 2)는 작게요."), SCRIPT);

        assertThat(quoted.bubbles()).containsExactly(
                "「냄새는 남았는데…」(p.1) 앞에서 멈춰요.",
                "「제 집입니다.」는 당연하게, 「들어오세요」(p. 2)는 작게요.");
        assertThat(quoted.quotes()).containsExactly(
                new Quote(0, "냄새는 남았는데…", FIRST, 0),
                new Quote(1, "제 집입니다.", SECOND, 1),
                new Quote(1, "들어오세요", SECOND, 1));
    }

    @Test
    @DisplayName("대본에 없는 인용은 쪽수 표시만 지우고 인용 목록에 넣지 않는다")
    void stripsPagesOfUnknownQuotes() {
        Quoted quoted = ActiChatRules.quote(List.of("「눈물을 핥는다」(p.3)는 지문에 없어요. 「제 집입니다」(p.1)"), SCRIPT);

        assertThat(quoted.bubbles()).containsExactly("「눈물을 핥는다」는 지문에 없어요. 「제 집입니다」(p.1)");
        assertThat(quoted.quotes()).containsExactly(new Quote(0, "제 집입니다", SECOND, 1));
    }

    @Test
    @DisplayName("대본을 붙이지 않았으면 모든 쪽수 표시를 지운다")
    void stripsEveryPageWithoutScript() {
        Quoted quoted = ActiChatRules.quote(List.of("「제 집입니다」(p.1) 말고 「가요」(P.12~13)"), null);

        assertThat(quoted.bubbles()).containsExactly("「제 집입니다」 말고 「가요」");
        assertThat(quoted.quotes()).isEmpty();
    }

    @Test
    @DisplayName("질문 글은 앞뒤 공백을 뺀 1~1000자다")
    void validatesText() {
        assertThat(ActiChatRules.validText(" 가 ")).isTrue();
        assertThat(ActiChatRules.validText("가".repeat(ActiChatRules.MAX_TEXT))).isTrue();
        assertThat(ActiChatRules.validText("가".repeat(ActiChatRules.MAX_TEXT + 1))).isFalse();
        assertThat(ActiChatRules.validText("   ")).isFalse();
        assertThat(ActiChatRules.validText(null)).isFalse();
    }
}
