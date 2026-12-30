package com.acttub.actingapi.account.consent.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import com.acttub.actingapi.account.consent.domain.ConsentLocale;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * 발행 중인 한국어 동의 문서(manifest 의 locale ko)의 제목과 본문에 「판」을 쓰지 않는다. 사용자에게 버전은 시행일로 말한다.
 *
 * <p>동의 문서 일곱 개의 「이 판이 발행된 날」을 지운 뒤(#1374)에도 새 문서(#1541)가 「새 판으로 올리고」를 다시 썼다.
 * 「판매·판단·게시판」처럼 낱말 안에 든 「판」은 세지 않는다. 앱 문구는 {@code apps/mobile/tests/i18n.test.mjs} 가 같은 규칙을 본다.
 *
 * <p>번역본까지 모든 발행 문서에 마크다운 표도 쓰지 않는다. 앱의 해석 코드({@code apps/mobile/lib/markdown.ts})가 표를 몰라
 * {@code privacy} 의 「프로필 필수 항목」이 {@code |} 글자로 나왔다(SOMA-1368).
 */
class ConsentDocumentWordingTest {

    /** 앞에 한글이 없고, 뒤가 끝·한글 아닌 글자·조사인 「판」. */
    static final Pattern EDITION_WORD = Pattern.compile("(?<![가-힣])판(?=$|[^가-힣]|[이가을를은는에의으와과도만부로까마])");

    /** 표의 줄({@code | 항목 | 이유 |})이나, 양끝의 {@code |} 를 뺀 표의 구분선({@code --- | ---}). */
    static final Pattern TABLE_LINE = Pattern.compile("^\\s*(\\|.*|:?-+:?\\s*\\|[\\s|:-]*)$");

    /** 발행된 본문이라 고치려면 새 버전을 내야 하는 문서. 다음 개정 때 고치고 지운다. */
    private static final Map<String, Allowed> EXCEPTIONS = Map.of(
            "data_sharing_v1.md", new Allowed(LocalDate.parse("2027-03-31"),
                    "발행된 본문이라 고치면 새 버전 발행과 재동의가 따른다. 제공받는 곳을 적는 다음 개정 때 함께 고친다."));

    private record Allowed(LocalDate expires, String reason) {}

    private record Entry(String file, String locale, String title) {}

    @Test
    void publishedKoreanDocumentsDoNotSayEdition() throws IOException {
        Map<String, List<String>> found = new TreeMap<>();
        for (Entry entry : koreanEntries()) {
            List<String> lines = new ArrayList<>();
            if (EDITION_WORD.matcher(entry.title()).find()) {
                lines.add("제목: " + entry.title());
            }
            String[] body = read(entry.file()).split("\n");
            for (int i = 0; i < body.length; i++) {
                if (EDITION_WORD.matcher(body[i]).find()) {
                    lines.add((i + 1) + ": " + body[i]);
                }
            }
            if (!lines.isEmpty() && !EXCEPTIONS.containsKey(entry.file())) {
                found.put(entry.file(), lines);
            }
        }

        assertThat(found)
                .as("동의 문서에 「판」이 있다. 사용자에게는 「새 버전」·「바뀐 문서」·시행일로 말한다")
                .isEmpty();
    }

    @Test
    void publishedDocumentsHaveNoTable() throws IOException {
        Map<String, List<String>> found = new TreeMap<>();
        for (Entry entry : entries()) {
            List<String> lines = read(entry.file()).lines()
                    .filter(line -> TABLE_LINE.matcher(line).matches())
                    .toList();
            if (!lines.isEmpty()) {
                found.put(entry.file(), lines);
            }
        }

        assertThat(found)
                .as("동의 문서에 마크다운 표가 있다. 앱이 표를 그리지 못하므로 「- 항목 — 설명」 목록으로 적는다")
                .isEmpty();
    }

    @Test
    void exceptionsAreStillNeeded() throws IOException {
        Map<String, String> bodies = new TreeMap<>();
        for (Entry entry : koreanEntries()) {
            bodies.put(entry.file(), read(entry.file()));
        }
        EXCEPTIONS.forEach((file, allowed) -> {
            assertThat(allowed.reason()).isNotBlank();
            assertThat(bodies).as("%s 는 이제 발행 중이 아니다 — EXCEPTIONS 에서 지운다", file).containsKey(file);
            assertThat(EDITION_WORD.matcher(bodies.get(file)).find())
                    .as("%s 에 「판」이 없다 — EXCEPTIONS 에서 지운다", file).isTrue();
            assertThat(allowed.expires()).as("%s 의 예외가 만료됐다 — 고치거나 날짜를 미룬다", file)
                    .isAfterOrEqualTo(LocalDate.now());
        });
    }

    @Test
    void findsOnlyTheStandaloneWord() {
        assertThat(EDITION_WORD.matcher("시행일: 이 판이 발행된 날").find()).isTrue();
        assertThat(EDITION_WORD.matcher("새 판으로 올리고").find()).isTrue();
        assertThat(EDITION_WORD.matcher("두 번째 판부터").find()).isTrue();
        assertThat(EDITION_WORD.matcher("상품 판매와 판단, 게시판, 판정").find()).isFalse();
    }

    @Test
    void findsTableLines() {
        assertThat("| 항목 | 이유 |").matches(TABLE_LINE);
        assertThat("| --- | :---: |").matches(TABLE_LINE);
        assertThat("--- | ---").matches(TABLE_LINE);
        assertThat("- 이름 — 코치가 부르는 호칭입니다.").doesNotMatch(TABLE_LINE);
        assertThat("---").doesNotMatch(TABLE_LINE);
    }

    private static List<Entry> koreanEntries() throws IOException {
        List<Entry> korean = entries().stream()
                .filter(entry -> entry.locale() == null || entry.locale().isBlank()
                        || ConsentLocale.CANONICAL.equals(entry.locale()))
                .toList();
        assertThat(korean).as("manifest 에서 한국어 문서를 찾지 못했다").isNotEmpty();
        return korean;
    }

    private static List<Entry> entries() throws IOException {
        try (InputStream in = ConsentDocumentWordingTest.class.getResourceAsStream("/consent-docs/manifest.json")) {
            assertThat(in).as("consent-docs/manifest.json 이 클래스패스에 있어야 한다").isNotNull();
            List<Entry> entries = new ObjectMapper()
                    .readerFor(new TypeReference<List<Entry>>() { })
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(in);
            assertThat(entries).as("manifest 에서 문서를 찾지 못했다").isNotEmpty();
            return entries;
        }
    }

    private static String read(String file) throws IOException {
        try (InputStream in = ConsentDocumentWordingTest.class.getResourceAsStream("/consent-docs/" + file)) {
            assertThat(in).as("manifest 가 가리키는 %s 가 클래스패스에 있어야 한다", file).isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
