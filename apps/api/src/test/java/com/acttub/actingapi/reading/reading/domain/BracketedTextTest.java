package com.acttub.actingapi.reading.reading.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.Random;
import java.util.regex.Pattern;

import com.acttub.actingapi.reading.reading.domain.script.LineLanguage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BracketedTextTest {
    /** 앱(lib/reading/bracketed.ts)과 같은 뜻의 정규식. 이 글로 저장본을 찾으므로 한 글자도 달라지면 안 된다. */
    private static final Pattern APP = Pattern.compile("[(（\\[【][^)）\\]】]*[)）\\]】]");

    @Test
    @DisplayName("괄호 묶음은 여는 괄호부터 첫 닫는 괄호까지다 — 종류가 달라도, 안에 여는 괄호가 또 있어도 하나다. 짝이 없으면 그대로 둔다")
    void aBracketedPartEndsAtTheFirstClosingBracket() {
        assertThat(BracketedText.replace("(가(나) 다) 라", "_")).isEqualTo("_ 다) 라");
        assertThat(BracketedText.replace("[가）나", "_")).isEqualTo("_나");
        assertThat(BracketedText.replace("()가", "_")).isEqualTo("_가");
        assertThat(BracketedText.replace("가) 나 (다", "_")).isEqualTo("가) 나 (다");
        assertThat(BracketedText.replace("", "_")).isEmpty();
    }

    @Test
    @DisplayName("짝을 적어 부르면 여는 괄호는 제 짝으로만 닫힌다 — 적지 않은 괄호와 짝이 없는 괄호는 그대로 둔다")
    void aPairClosesOnlyWithItsOwnBracket() {
        assertThat(BracketedText.replacePairs("(가] 나) 다 [라", "_", "()[]")).isEqualTo("_ 다 [라");
        assertThat(BracketedText.replacePairs("[가 (나) 다", "_", "()[]")).isEqualTo("[가 _ 다");
        assertThat(BracketedText.replacePairs("（가） (나)", "_", "()[]")).isEqualTo("（가） _");
    }

    @Test
    @DisplayName("무작위 글에서 앱의 정규식과 한 글자도 다르지 않다. 짝을 적어 부른 것도 같은 뜻의 정규식과 다르지 않다")
    void equalsTheAppPattern() {
        Random random = new Random(1449);
        String letters = "()[]（）【】가나 a\n\"$\\";
        for (int round = 0; round < 20_000; round++) {
            StringBuilder text = new StringBuilder();
            for (int length = random.nextInt(40); length > 0; length--) {
                text.append(letters.charAt(random.nextInt(letters.length())));
            }
            for (String with : new String[] {" ", ""}) {
                assertThat(BracketedText.replace(text.toString(), with)).as(text.toString()).isEqualTo(APP.matcher(text).replaceAll(with));
                assertThat(BracketedText.replacePairs(text.toString(), with, "()（）[]")).as(text.toString())
                        .isEqualTo(text.toString().replaceAll("\\([^)]*\\)|（[^）]*）|\\[[^]]*]", with));
            }
        }
    }

    @Test
    @DisplayName("시간은 글 길이에 비례한다")
    void takesTimeInProportionToTheLength() {
        for (String unit : new String[] {"(", "(가", ")(", "()"}) {
            String text = unit.repeat(500_000);
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> BracketedText.replace(text, " "), unit);
            assertTimeoutPreemptively(Duration.ofSeconds(5), () -> LineLanguage.hasForeign(text), unit);
        }
    }
}
