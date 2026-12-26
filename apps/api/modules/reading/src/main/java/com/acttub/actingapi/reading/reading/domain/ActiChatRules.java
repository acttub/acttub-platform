package com.acttub.actingapi.reading.reading.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 액티한테 질문하기(reading.acti-chat, SOMA-1423)의 규칙 — 한도 숫자, 모델 답을 말풍선·보기로 읽기, 「대사」 인용을 붙인 대본과 대조하기.
 *
 * <p>모델은 {@code <말풍선>…</말풍선>} 1~3개와 {@code <보기>…</보기>} 로 답하라는 지시를 받지만 태그를 빼먹거나 깨뜨릴 때가 있다
 * (12/26 실험 7번 중 1번). 그러면 빈 줄로 나눈 문단을 말풍선으로 읽고 보기는 비운다. 인용은 대본에 없는 대사에 쪽수까지 붙인 적이
 * 있어, 붙인 대본 원문에 있는 인용만 위치를 주고 없는 인용의 쪽수 표시는 지운다.
 */
public final class ActiChatRules {

    /** 무료 한도가 걸리는 회원이 하루(한국 시간 자정부터) 보낼 수 있는 질문 수. 설정으로 바꿀 수 있다. */
    public static final int FREE_DAILY = 10;
    /** 그 밖의 회원(Pro·기존 회원 유예·무료 한도 꺼짐)의 하루 질문 수. 설정으로 바꿀 수 있다. */
    public static final int DAILY = 100;
    /** 질문 글의 최대 글자 수(앞뒤 공백을 뺀 뒤). */
    public static final int MAX_TEXT = 1000;
    /** 모델에 함께 보내는 지난 메시지 수. */
    public static final int HISTORY = 30;
    /** 기록 한 번에 주는 메시지 수의 기본과 최대. */
    public static final int PAGE = 30;
    public static final int PAGE_MAX = 50;
    public static final int MAX_BUBBLES = 3;
    public static final int MAX_CHOICES = 3;
    /** 같은 request_id 의 질문이 답을 기다리는 중이라고 보는 시간(분). 지나면 버려진 것으로 보고 지운다. */
    public static final int STALE_MINUTES = 5;

    private static final Pattern BUBBLE = Pattern.compile("<\\s*말풍선\\s*>(.*?)<\\s*/\\s*말풍선\\s*>", Pattern.DOTALL);
    private static final Pattern CHOICES = Pattern.compile("<\\s*보기\\s*>(.*?)(?:<\\s*/\\s*보기\\s*>|$)", Pattern.DOTALL);
    private static final Pattern TAG = Pattern.compile("<\\s*/?\\s*(?:말풍선|보기)\\s*>");
    private static final Pattern PARAGRAPH = Pattern.compile("\\n\\s*\\n");
    private static final Pattern BULLET = Pattern.compile("^(?:[-*•·]\\s*|\\d+\\s*[.)]\\s*)");
    private static final Pattern QUOTE = Pattern.compile(
            "「([^」]+)」(\\s*\\(\\s*[pP]\\s*\\.?\\s*\\d+(?:\\s*[-~]\\s*\\d+)?\\s*\\))?");
    private static final Pattern ELLIPSIS = Pattern.compile("(?:\\.{2,}|…+|‥+)");
    private static final Pattern SPACE = Pattern.compile("\\s+");

    private ActiChatRules() {
    }

    /** 모델 답을 읽은 것. 말풍선이 비었으면 쓸 수 없는 답이다. */
    public record Parsed(List<String> bubbles, List<String> choices) {
        public Parsed {
            bubbles = List.copyOf(bubbles);
            choices = List.copyOf(choices);
        }

        public boolean empty() {
            return bubbles.isEmpty();
        }
    }

    /** 붙인 대본의 줄 하나. {@code index} 는 대본 안 줄 순서(0부터)다. */
    public record ScriptLine(UUID id, int index, String text) {
    }

    /** 대본에서 찾은 인용. {@code bubble} 은 그 인용이 든 말풍선(0부터), {@code text} 는 「」 안 글이다. */
    public record Quote(int bubble, String text, UUID lineId, int lineIndex) {
    }

    /** 인용을 대조한 답 — 대본에 없는 인용의 쪽수 표시를 지운 말풍선과 찾은 인용. */
    public record Quoted(List<String> bubbles, List<Quote> quotes) {
        public Quoted {
            bubbles = List.copyOf(bubbles);
            quotes = List.copyOf(quotes);
        }
    }

    /** 질문 글이 보낼 수 있는 모양인가 — 앞뒤 공백을 뺀 뒤 1~{@link #MAX_TEXT}자. */
    public static boolean validText(String text) {
        if (text == null) {
            return false;
        }
        String body = text.strip();
        return !body.isEmpty() && body.codePointCount(0, body.length()) <= MAX_TEXT;
    }

    /**
     * 모델 답을 말풍선과 보기로 읽는다. 내용이 있는 {@code <말풍선>} 짝이 하나라도 있으면 태그대로 읽고, 없으면 보기 부분을 떼고
     * 남은 글을 빈 줄로 나눈 문단을 말풍선으로 삼는다(보기는 비운다). 말풍선이 셋을 넘으면 셋째에 뒤를 합친다. 남은 태그 조각은 지운다.
     */
    public static Parsed parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return new Parsed(List.of(), List.of());
        }
        String text = raw.replace("\r\n", "\n");
        List<String> bubbles = new ArrayList<>();
        Matcher bubble = BUBBLE.matcher(text);
        while (bubble.find()) {
            String body = clean(bubble.group(1));
            if (!body.isEmpty()) {
                bubbles.add(body);
            }
        }
        if (!bubbles.isEmpty()) {
            return new Parsed(fold(bubbles), choices(text));
        }
        String rest = CHOICES.matcher(text).replaceAll("");
        for (String paragraph : PARAGRAPH.split(rest)) {
            String body = clean(paragraph);
            if (!body.isEmpty()) {
                bubbles.add(body);
            }
        }
        return new Parsed(fold(bubbles), List.of());
    }

    private static List<String> choices(String text) {
        Matcher matcher = CHOICES.matcher(text);
        if (!matcher.find()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String line : matcher.group(1).split("\n")) {
            String choice = BULLET.matcher(clean(line)).replaceFirst("").strip();
            if (!choice.isEmpty() && out.size() < MAX_CHOICES) {
                out.add(choice);
            }
        }
        return out;
    }

    private static String clean(String text) {
        return TAG.matcher(text).replaceAll("").strip();
    }

    private static List<String> fold(List<String> bubbles) {
        if (bubbles.size() <= MAX_BUBBLES) {
            return bubbles;
        }
        List<String> out = new ArrayList<>(bubbles.subList(0, MAX_BUBBLES - 1));
        out.add(String.join("\n", bubbles.subList(MAX_BUBBLES - 1, bubbles.size())));
        return out;
    }

    /**
     * 말풍선 안 「인용」(p.N) 을 붙인 대본과 대조한다. 인용이 대본의 한 줄 안에 있으면(공백과 말줄임표 차이는 무시) 첫 줄의 위치를
     * 인용 목록에 넣고 말풍선 글은 그대로 둔다. 없으면 그 인용 뒤의 쪽수 표시만 지운다. {@code lines} 가 {@code null}(대본 없음)이면
     * 모든 쪽수 표시를 지운다.
     */
    public static Quoted quote(List<String> bubbles, List<ScriptLine> lines) {
        List<String> out = new ArrayList<>();
        List<Quote> quotes = new ArrayList<>();
        List<String> normalized = lines == null ? List.of() : lines.stream().map(line -> normalize(line.text())).toList();
        for (int i = 0; i < bubbles.size(); i++) {
            Matcher matcher = QUOTE.matcher(bubbles.get(i));
            StringBuilder rebuilt = new StringBuilder();
            while (matcher.find()) {
                String said = matcher.group(1).strip();
                ScriptLine found = find(said, lines, normalized);
                String replacement = matcher.group(0);
                if (found != null) {
                    quotes.add(new Quote(i, said, found.id(), found.index()));
                } else if (matcher.group(2) != null) {
                    replacement = "「" + matcher.group(1) + "」";
                }
                matcher.appendReplacement(rebuilt, Matcher.quoteReplacement(replacement));
            }
            matcher.appendTail(rebuilt);
            out.add(rebuilt.toString());
        }
        return new Quoted(out, quotes);
    }

    private static ScriptLine find(String said, List<ScriptLine> lines, List<String> normalized) {
        if (lines == null) {
            return null;
        }
        String needle = normalize(said);
        if (needle.isEmpty()) {
            return null;
        }
        for (int i = 0; i < lines.size(); i++) {
            if (normalized.get(i).contains(needle)) {
                return lines.get(i);
            }
        }
        return null;
    }

    /** 대조용 — 말줄임표(…·‥·점 둘 이상)를 하나로 맞추고 공백을 모두 뺀다. */
    static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return SPACE.matcher(ELLIPSIS.matcher(text).replaceAll("…")).replaceAll("");
    }
}
