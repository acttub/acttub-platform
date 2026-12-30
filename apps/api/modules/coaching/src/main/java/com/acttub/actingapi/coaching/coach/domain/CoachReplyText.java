package com.acttub.actingapi.coaching.coach.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 모델 답에서 배우에게 보일 말만 남기는 글 규칙. 숨은 칸 떼기, 질문 하나만 남기기, 시간 표기·인정 말·되풀이 떼기, 깨진 출력 판정이다.
 * 상황마다 어느 규칙을 어떤 순서로 쓰는지는 부르는 쪽(코치 서비스)이 정한다.
 */
public final class CoachReplyText {
    private CoachReplyText() { }

    // 칸 안쪽의 앞뒤 공백은 꺼낸 뒤에 걷는다. 식 안에 공백 반복을 겹쳐 두면 닫지 않은 칸 뒤의 긴 공백에서 되짚느라 아주 느려진다.
    private static final Pattern DESIGN = Pattern.compile("(?s)<설계>(.*?)</설계>");
    private static final Pattern STATUS = Pattern.compile("(?s)<상태>(.*?)</상태>");
    private static final Pattern COACH = Pattern.compile("(?s)<코치>(.*?)(?:</코치>|$)");
    /** 목적별 코칭(SOMA-719)의 숨은 칸. 서버가 응답의 버튼·결과 카드·인물 카드·장면으로 따로 내보내고 코치 말에서는 뗀다. 닫지 않았으면 끝까지 칸이다. */
    public static final Pattern PURPOSE_BLOCK = Pattern.compile("(?s)<(보기|카드|인물 카드|장면)>.*?(?:</\\1>|$)");
    // 둘째 응답부터 코치가 말하기 전에 적는 숨은 메모. 배우 화면·저장 대화에 넣지 않는다.
    private static final Pattern THINKING = Pattern.compile("(?isu)<(" + HiddenBlocks.THINKING + ")>.*?</\\1>");
    private static final Pattern THINKING_OPEN = Pattern.compile("(?iu)<" + HiddenBlocks.THINKING + ">");
    /**
     * 꺾쇠를 닫지 않은 메모 태그만 있는 줄("<thought" 다음 줄바꿈). 그 아래가 배우에게 할 말이었다.
     * 2026-10-14~10-22 운영에서 8번, 배우 화면 맨 앞에 "<thought"가 그대로 나갔다(닫는 꺾쇠가 없어 위 태그 패턴에 안 걸렸다).
     */
    static final Pattern UNCLOSED_THINKING_LINE = Pattern.compile(
            "(?imu)^[ \\t]*</?" + HiddenBlocks.THINKING + "(?![\\p{L}\\p{N}_>-])[^>\\n]*$\\R?");
    // 닫는 태그를 빠뜨렸을 때 메모의 칸 줄만 걷어낸다.
    private static final Pattern THINKING_LINE = Pattern.compile(
            "(?imu)^\\s*(?:<" + HiddenBlocks.THINKING + ">\\s*$|" + HiddenBlocks.MEMO_HEAD + ".*$)\\R?");
    // 마무리2 에서 모델이 건넨 행동을 노트에 남기려고 쓰게 하는 숨은 줄. 배우에게는 보이지 않는다.
    private static final Pattern NEXT_TAKE_TAG = Pattern.compile("(?s)<다음 테이크>(.*?)</다음 테이크>");
    /** 닫는 꺾쇠가 빠진 숨은 줄 끝("</다음 테이크"). 2026-10-21 재생: 정리 말에 "~좋아요.</다음 테이크"가 그대로 보였다. */
    private static final Pattern NEXT_TAKE_OPEN_CLOSE = Pattern.compile("</다음 테이크(?!>)");

    private static String closedNextTake(String text) {
        return NEXT_TAKE_OPEN_CLOSE.matcher(text).replaceAll("</다음 테이크>");
    }
    // 모델이 줄 끝에 남기는 날 자모("알려 주세요.ㄴ" 같은). 실험에서 실제로 나왔고 다음 턴에 그대로 따라 한다.
    private static final Pattern TRAILING_JAMO = Pattern.compile("(?m)(?<=[^\\s\\u3131-\\u318E])[\\u3131-\\u318E]+[ \\t]*$");

    /** 모델 응답 하나를 숨은 칸과 배우에게 보일 본문으로 나눈 것. 없는 칸은 빈 문자열이다. */
    public record Parsed(String design, String status, String message) { }

    /** 첫 응답에서 물음표로 끝나는 마지막 줄만 남긴다. 그런 줄이 없으면 그대로 둔다. */
    public static String onlyFirstQuestion(String message) {
        var lines = message.strip().lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
        if (lines.size() <= 1) return message.strip();
        String last = lines.get(lines.size() - 1);
        return last.endsWith("?") ? last : message.strip();
    }

    private static final Pattern AGREEMENT = Pattern.compile("^\\s*맞아요[,.!]?\\s*(?:그거예요[.!]?\\s*)?");

    /** 맨 앞의 "맞아요, 그거예요." 같은 인정 말을 뗀다. 뗀 뒤 비면 그대로 둔다. */
    public static String withoutAgreement(String message) {
        String rest = AGREEMENT.matcher(message).replaceFirst("").strip();
        return rest.isEmpty() ? message.strip() : rest;
    }

    /** 맨 앞의 인정 말이 앞선 코치 말에서 이미 쓴 것이면 뗀다({@link #withoutAgreement}). 처음 쓰는 인정 말이면 그대로 둔다. */
    public static String withoutRepeatedAgreement(String message, List<String> earlier) {
        Matcher lead = AGREEMENT.matcher(message);
        if (!lead.lookingAt()) return message;
        String said = lead.group().replaceAll("[\\s,.!]", "");
        boolean repeated = earlier.stream().anyMatch(text -> text != null && text.replaceAll("[\\s,.!]", "").contains(said));
        return repeated ? withoutAgreement(message) : message;
    }

    public static Parsed parse(String raw) {
        String text = raw == null ? "" : closedNextTake(raw.strip());
        String design = first(DESIGN, text);
        String status = first(STATUS, text);
        String rest = NEXT_TAKE_TAG.matcher(STATUS.matcher(DESIGN.matcher(text).replaceAll("")).replaceAll("")).replaceAll("");
        rest = THINKING.matcher(rest).replaceAll("");
        rest = PURPOSE_BLOCK.matcher(rest).replaceAll("");
        // 여는 태그 없이 </생각>만 남았으면 그 앞은 모두 메모다(실험에서 실제로 나왔다).
        Matcher close = HiddenBlocks.THINKING_CLOSE.matcher(rest);
        int strayClose = -1;
        while (close.find()) strayClose = close.end();
        if (strayClose >= 0) rest = rest.substring(strayClose);
        if (THINKING_OPEN.matcher(rest).find()) rest = THINKING_LINE.matcher(rest).replaceAll("");
        rest = UNCLOSED_THINKING_LINE.matcher(rest).replaceAll("");
        Matcher coach = COACH.matcher(rest);
        String message = coach.find() ? coach.group(1).trim() : rest;
        message = HiddenBlocks.STRAY_TAG.matcher(message).replaceAll("");
        return new Parsed(design, status, TRAILING_JAMO.matcher(message).replaceAll("").strip());
    }

    // 영상 시간으로 구간을 가리키는 말("0:23", "0:03부터 0:46까지", "3초에"). 배우는 시간을 보고 장면을 떠올리지 못한다.
    private static final String CLOCK = "(?<![\\d:])\\d{1,2}:\\d{2}(?::\\d{2})?(?![\\d:])";
    private static final Pattern TIMESTAMP = Pattern.compile(CLOCK
            + "|\\d+(?:\\.\\d+)?\\s*초\\s*(?:부터|에서|쯤에|께|경에|에)|(?i:\\b\\d+\\s*seconds?\\s+in\\b)");
    private static final List<Pattern> TIMESTAMP_PARTS = List.of(
            Pattern.compile("\\s*[(\\[]\\s*" + CLOCK + "(?:\\s*[~\\-–]\\s*" + CLOCK + ")?\\s*[)\\]]"),
            Pattern.compile(CLOCK + "\\s*(?:부터|~|-|–)\\s*" + CLOCK + "\\s*(?:까지)?\\s*(?:의|에서도|에서|에도|에)?\\s*"),
            Pattern.compile("(?i:(?:from\\s+)?" + CLOCK + "\\s*(?:to|-|–)\\s*" + CLOCK + "\\s*)"),
            Pattern.compile("(?i:(?:at|around)\\s+)" + CLOCK + "\\s*"),
            Pattern.compile(CLOCK + "\\s*(?:쯤|경)?\\s*(?:의|에서도|에서|에도|에)?\\s*"));

    /** 화면에 보이는 글자 수. 줄바꿈과 이어진 공백은 한 칸으로 센다. */
    public static int displayLength(String text) {
        if (text == null) return 0;
        String flat = text.strip().replaceAll("\\s+", " ");
        return flat.codePointCount(0, flat.length());
    }

    /** 배우에게 보일 말에 영상 시간 표기가 있는지. */
    public static boolean hasTimestamp(String text) {
        return text != null && TIMESTAMP.matcher(text).find();
    }

    /** 다시 써도 시간이 남았을 때의 마지막 정리. 시간 부분만 걷어낸다. */
    public static String stripTimestamps(String text) {
        String value = text;
        for (Pattern part : TIMESTAMP_PARTS) value = part.matcher(value).replaceAll("");
        return value.replaceAll("[ \\t]{2,}", " ").replaceAll("(?m)^[ \\t]+", "").strip();
    }

    // 모델이 생각을 다 쓰고 한도에 걸리면 대화와 상관없는 웹페이지·코드·자모를 뱉는다(2026-10-09 운영 3건).
    private static final Pattern MARKUP_OR_CODE = Pattern.compile(
            "(?i)<!DOCTYPE|</?(?:html|head|body|div|article|footer|section|span|script|style|meta|table)\\b|\\busing System\\b"
                    + "|\\bnamespace\\s+\\w|\\bpublic\\s+(?:class|static|void)\\b|```|\\{\\s*\"[a-z_]+\"\\s*:");

    private static final Pattern LEFTOVER_TAG = Pattern.compile("</?[A-Za-z][A-Za-z0-9_-]*\\s*/?>");
    // 글머리에 남은 한글 이름 태그(<추가> 같은). 영상 없는 내려놓기 답에서 나왔다(2026-10-21). 대본 지문(<웃음>)을 말 중간에 인용할 수 있어 맨 앞에 있을 때만 본다.
    private static final Pattern LEADING_TAG = Pattern.compile("^\\s*</?\\p{L}[\\p{L}\\p{N}_-]*\\s*/?>");

    /**
     * 배우에게 보낼 수 없는 출력인지. HTML·코드가 섞였거나, 한국어 대화에서 한글이 글자의 절반이 안 되거나,
     * 날 자모가 반복되면 깨진 출력으로 본다. 빈 말은 여기서 보지 않는다(빈 답 다시 쓰기가 따로 있다).
     */
    public static boolean looksBroken(String text, java.util.Locale language) {
        if (text == null || text.isBlank()) return false;
        // 제로폭 공백(U+200B) 같은 보이지 않는 글자만 있으면 isBlank()를 통과해 빈 말풍선이 나간다(10/9 22:46 운영).
        if (text.replaceAll("[\\p{Cf}\\s]+", "").isEmpty()) return true;
        if (MARKUP_OR_CODE.matcher(text).find()) return true;
        // 숨은 칸을 걷어낸 뒤에도 꺾쇠 태그(<thought>, <answer> 같은)가 남았으면 배우에게 보내지 않는다.
        if (LEFTOVER_TAG.matcher(text).find() || LEADING_TAG.matcher(text).find()) return true;
        boolean korean = language == null || "ko".equals(language.getLanguage());
        if (!korean) return false;
        int hangul = 0, jamo = 0, letters = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\uAC00' && c <= '\uD7A3') { hangul++; letters++; }
            else if (c >= '\u3131' && c <= '\u318E') { jamo++; letters++; }
            else if (Character.isLetter(c)) letters++;
        }
        return letters > 0 && (hangul * 2 < letters || jamo >= 6);
    }

    /**
     * 스트리밍 도중 아직 다 쓰지 않은 보일 글이 이미 깨졌는지. 앞부분만으로도 확실한 신호(날 자모 6자 이상, HTML·코드)만 본다.
     * 한글 비율은 영어 대사 인용으로 시작하는 정상 답("\"Who knows\"에서…")을 앞부분에서 잘못 잡으므로 다 쓴 뒤 {@link #looksBroken} 에서만 본다.
     */
    public static boolean looksBrokenSoFar(String text, java.util.Locale language) {
        if (text == null || text.isBlank()) return false;
        if (MARKUP_OR_CODE.matcher(text).find()) return true;
        // 남은 태그(<th-thought>, <추가>)는 화면에 한 글자도 흘리지 않고 끊는다. 부르는 쪽이 다시 쓰게 한다.
        if (LEFTOVER_TAG.matcher(text).find() || LEADING_TAG.matcher(text).find()) return true;
        boolean korean = language == null || "ko".equals(language.getLanguage());
        if (!korean) return false;
        long jamo = text.chars().filter(c -> c >= '\u3131' && c <= '\u318E').count();
        return jamo >= 6;
    }

    // 문장 끝(마침표·물음표·느낌표 뒤 공백)과 줄바꿈에서 나눈다. 따옴표 안 대사 끝의 물음표 뒤에는 공백이 아니라 따옴표가 오므로 나뉘지 않는다.
    private static final Pattern SENTENCE_BREAK = Pattern.compile("(?<=[.?!])[ \\t]+");
    private static final Pattern LINE_BREAK = Pattern.compile("\\R+");

    /**
     * 문장으로 나눈다. 줄바꿈에서는 늘 나누고, 줄 안에서는 따옴표 안의 문장 끝(「"너 진짜 이럴 거야? 알았어."」의 「? 」)에서
     * 나누지 않는다(SOMA-1291). 질문 떼기가 대사 앞 반쪽을 질문으로 보고 「연습용」째 지웠다(#1766 리뷰).
     * 줄 끝까지 닫히지 않은 따옴표는 따옴표로 보지 않고 예전처럼 나눈다 — 뒤를 한 문장으로 묶으면 그 끝이 물음표일 때
     * 해 볼 일까지 통째로 떨어진다.
     */
    private static List<String> sentences(String text) {
        var out = new ArrayList<String>();
        for (String line : LINE_BREAK.split(text.strip())) {
            String[] parts = SENTENCE_BREAK.split(line);
            int i = 0;
            while (i < parts.length) {
                int end = i;
                StringBuilder joined = new StringBuilder(parts[i]);
                while (!quotesBalanced(joined) && end + 1 < parts.length) joined.append(' ').append(parts[++end]);
                if (quotesBalanced(joined)) {
                    out.add(joined.toString());
                    i = end + 1;
                } else {
                    out.add(parts[i]);
                    i++;
                }
            }
        }
        return out.stream().map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    /**
     * 배우에게 쓰면 안 되는 비유·꾸밈말. 운영과 재생에서 실제로 나온 말이다(2026-10-17~21: "또렷하게 꽂혀요", "튕겨 나갈 거예요",
     * "깊게 눌러주는 무게감", "발음의 날이 무너지지 않고", "에너지 있게 밀고 가는 힘"). 배우가 먼저 쓴 낱말이면 그대로 받아도 된다.
     */
    private static final Pattern METAPHOR = Pattern.compile(
            "화살|꽂(?:혀|히|는|아|힌)|튕겨|뚫어지|에너지|무게|공기가|결이|결을|온도|힘을 실|힘이 실|실려 있|가 닿|묵직|날이 (?:서|무너|살아)|날카로운 힘"
                    + "|살아 있어요|살아나|살아날|불꽃|칼날|파도|가려져요|녹아들|스며들|터져 나오는 힘|꽉 찬|뱉(?:는|어|었|기|고)|튀어나온");

    /** 코치 말에 든 비유 낱말. 배우가 대화에서 먼저 쓴 낱말은 뺀다. 없으면 빈 목록. */
    public static List<String> metaphors(String text, String actorWords) {
        if (text == null || text.isBlank()) return List.of();
        String said = actorWords == null ? "" : actorWords;
        var found = new java.util.LinkedHashSet<String>();
        Matcher m = METAPHOR.matcher(text);
        while (m.find()) {
            String word = m.group();
            String stem = word.length() > 2 ? word.substring(0, 2) : word;
            if (!said.contains(stem)) found.add(word);
        }
        return List.copyOf(found);
    }

    /** 코치 말의 마지막 질문 문장. 없으면 빈 문자열. */
    public static String lastQuestion(String text) {
        if (text == null) return "";
        var all = sentences(text);
        for (int i = all.size() - 1; i >= 0; i--) if (all.get(i).endsWith("?")) return all.get(i);
        return "";
    }

    private static final Pattern LEAD_WORD = Pattern.compile("^(?:아|네|그럼|그러면|그렇다면)[,.\\s]++");

    private static String normalizedQuestion(String q) {
        String rest = q.strip();
        // 앞의 "아, 그럼"처럼 받는 말을 하나씩 뗀다(중첩 반복 정규식은 긴 입력에서 스택을 넘칠 수 있다).
        for (int i = 0; i < 4; i++) {
            String next = LEAD_WORD.matcher(rest).replaceFirst("");
            if (next.equals(rest)) break;
            rest = next;
        }
        return rest.replaceAll("(?:그|이) 장면에(?:서는|선|서)?", "").replaceAll("[\\s\\p{Punct}“”‘’…·]++", "");
    }

    /** 두 질문이 같은 뜻으로 보이는지. 앞의 "아, 그럼", "그 장면에서" 같은 말과 띄어쓰기를 빼고 두 글자 묶음이 60% 이상 겹치면 같다고 본다. */
    static boolean sameQuestion(String a, String b) {
        String x = normalizedQuestion(a), y = normalizedQuestion(b);
        if (x.length() < 6 || y.length() < 6) return false;
        if (x.equals(y) || x.contains(y) || y.contains(x)) return true;
        var bx = new java.util.HashSet<String>();
        for (int i = 0; i + 2 <= x.length(); i++) bx.add(x.substring(i, i + 2));
        var by = new java.util.HashSet<String>();
        for (int i = 0; i + 2 <= y.length(); i++) by.add(y.substring(i, i + 2));
        long common = bx.stream().filter(by::contains).count();
        return 2.0 * common / (bx.size() + by.size()) >= 0.6;
    }

    /**
     * 이번 코치 말의 마지막 질문이 같은 대화의 앞선 코치 말(전부, 최근 것부터) 질문과 같으면 그 앞 질문을, 아니면 빈 문자열.
     * 2026-10-21 운영: 정리 단계에서 다섯 말 앞의 질문을 글자 그대로 다시 물었다. 최근 넷만 보던 범위라 놓쳤다.
     */
    public static String repeatedQuestion(String text, List<String> earlierCoach) {
        String now = lastQuestion(text);
        if (now.isEmpty() || earlierCoach == null) return "";
        for (int i = earlierCoach.size() - 1; i >= 0; i--) {
            for (String sentence : sentences(earlierCoach.get(i))) {
                if (sentence.endsWith("?") && sameQuestion(now, sentence)) return sentence;
            }
        }
        return "";
    }

    private static double overlap(String a, String b) {
        String x = normalizedQuestion(a), y = normalizedQuestion(b);
        if (x.length() < 10 || y.length() < 10) return 0;
        var bx = new java.util.HashSet<String>();
        for (int i = 0; i + 2 <= x.length(); i++) bx.add(x.substring(i, i + 2));
        var by = new java.util.HashSet<String>();
        for (int i = 0; i + 2 <= y.length(); i++) by.add(y.substring(i, i + 2));
        long common = bx.stream().filter(by::contains).count();
        return 2.0 * common / (bx.size() + by.size());
    }

    /**
     * 이번 코치 말에서 바로 앞 코치 말 둘의 문장을 거의 그대로 되풀이한 문장(질문 제외). 둘 이상이거나 말 전체가 되풀이면 그 문장들을,
     * 아니면 빈 목록. 2026-10-21 재생: 반박이 이어지자 같은 피드백 세 문장이 거의 글자 그대로 다시 나갔다.
     */
    public static List<String> repeatedLines(String text, List<String> earlierCoach) {
        if (text == null || earlierCoach == null || earlierCoach.isEmpty()) return List.of();
        var before = new ArrayList<String>();
        for (int i = Math.max(0, earlierCoach.size() - 2); i < earlierCoach.size(); i++) before.addAll(sentences(earlierCoach.get(i)));
        var mine = sentences(text).stream().filter(s -> !s.endsWith("?")).toList();
        var repeated = mine.stream().filter(s -> before.stream().anyMatch(b -> overlap(s, b) >= 0.8)).toList();
        return repeated.size() >= 2 || !repeated.isEmpty() && repeated.size() == mine.size() ? repeated : List.of();
    }

    /** 물음표로 끝나는 문장을 뗀다. 다 떼어지면 원래 말을 그대로 둔다. */
    public static String withoutQuestions(String text) {
        var kept = sentences(text).stream().filter(s -> !s.endsWith("?")).toList();
        return kept.isEmpty() ? text.strip() : String.join("\n", kept);
    }

    /**
     * 질문 문장이 둘 이상이면 첫 질문까지만 남긴다. 뒤 질문은 대개 앞 질문을 바꿔 묻거나 덧붙인 것이다
     * ("…뭘 해 볼래요? 또는 따지기, 달래기 중 고른다면요?").
     */
    public static String firstQuestionOnly(String text) {
        var all = sentences(text);
        if (all.stream().filter(s -> s.endsWith("?")).count() < 2) return text.strip();
        var kept = new ArrayList<String>();
        for (String sentence : all) {
            kept.add(sentence);
            if (sentence.endsWith("?")) break;
        }
        return String.join("\n", kept);
    }

    /** 첫 문장이 배우가 방금 한 말을 10자 넘게 그대로 따라 하면 그 문장을 뗀다. 남는 문장이 없으면 그대로 둔다. */
    public static String withoutEcho(String text, String actorText) {
        var all = sentences(text);
        if (all.size() < 2 || actorText == null) return text.strip();
        String first = all.get(0).replaceAll("[\\s\\p{Punct}…]", "");
        String actor = actorText.replaceAll("[\\s\\p{Punct}…]", "");
        if (longestCommon(first, actor) <= 10) return text.strip();
        return String.join("\n", all.subList(1, all.size()));
    }

    /** 두 글에 함께 있는 가장 긴 연속 글자 수. */
    public static int longestCommon(String a, String b) {
        int best = 0;
        int[] prev = new int[b.length() + 1];
        for (int i = 1; i <= a.length(); i++) {
            int[] cur = new int[b.length() + 1];
            for (int j = 1; j <= b.length(); j++) {
                if (a.charAt(i - 1) == b.charAt(j - 1)) { cur[j] = prev[j - 1] + 1; best = Math.max(best, cur[j]); }
            }
            prev = cur;
        }
        return best;
    }

    /** 마무리2 응답의 숨은 다음 테이크 줄. 없으면 빈 문자열. */
    public static String nextTake(String raw) {
        return raw == null ? "" : first(NEXT_TAKE_TAG, closedNextTake(raw));
    }

    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?。])\\s+|\\n+");
    private static final Pattern ACTION_SENTENCE = Pattern.compile("(?:봐도 좋아요|보세요|봐요)[.!]?$");

    /**
     * 숨은 {@code <다음 테이크>} 줄이 없을 때 정리 말에서 다음 테이크 행동 문장("~해 봐도 좋아요")을 뽑는다(SOMA-657).
     * 3.8 Flash는 정리 14번 중 3번 숨은 줄을 빠뜨렸다. 그대로 두면 노트에 처음 설계의 다음 테이크가 남아 코치가 한 말과 달라진다.
     * "다음 테이크에서 확인해 봐요" 같은 맺음말은 행동이 아니라 고르지 않는다. 없으면 빈 문자열.
     */
    public static String actionLine(String shown) {
        if (shown == null || shown.isBlank()) return "";
        for (String sentence : SENTENCE_END.split(shown.strip())) {
            String line = sentence.strip();
            if (line.isEmpty() || line.contains("다음 테이크에서") || line.startsWith("특히")) continue;
            if (ACTION_SENTENCE.matcher(line).find()) return line.replaceFirst("[.!]$", "");
        }
        return "";
    }

    private static final java.util.Map<String, String> PLACEHOLDERS = java.util.Map.of("상대", "상대", "인물", "이 인물",
            "partner", "the other person", "character", "this person");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\[(상대|인물|partner|character)\\]");

    /** 첫 질문 모양의 자리표시가 그대로 남았으면 말로 바꾼다. "[상대]" → "상대", "[인물]" → "이 인물"(영어 지시문은 partner·character). */
    public static String withoutPlaceholders(String text) {
        if (text == null || text.indexOf('[') < 0) return text;
        return PLACEHOLDER.matcher(text).replaceAll(m -> PLACEHOLDERS.get(m.group(1)));
    }

    public static final java.util.Locale UNDECIDED = java.util.Locale.ROOT;

    /** 글자 수로 가린다. 한글이 있으면 한국어(null), 가나가 있으면 일본어, 로마자 단어가 충분하면 영어. */
    public static java.util.Locale languageOf(String text) {
        long hangul = text.codePoints().filter(c -> c >= 0xAC00 && c <= 0xD7A3).count();
        long kana = text.codePoints().filter(c -> c >= 0x3040 && c <= 0x30FF).count();
        long latin = text.codePoints().filter(c -> (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')).count();
        if (hangul > 0 && hangul * 3 >= latin) return null;
        if (kana >= 2) return java.util.Locale.JAPANESE;
        if (latin >= 8 && hangul == 0) return java.util.Locale.ENGLISH;
        return UNDECIDED;
    }

    private static final Pattern SENTENCE = Pattern.compile("[^.!?\\n]+[.!?~]*");

    /**
     * 결과를 장담하는 문장("꽁트의 재미가 훨씬 더 잘 느껴질 거예요.")을 뗀다. 영상 없이 말로 하는 회차 규칙(talk/mode)이 금지하는데
     * 모델이 정리 뒤 답 끝에 붙였다(10/27 dev 재생). 물음은 두고, 문장이 하나뿐이거나 모두 장담이면 그대로 둔다.
     */
    public static String withoutPromises(String text) {
        if (text == null || text.isBlank()) return text;
        Matcher m = SENTENCE.matcher(text);
        var kept = new StringBuilder();
        int last = 0;
        int total = 0;
        int dropped = 0;
        while (m.find()) {
            String sentence = m.group();
            if (sentence.isBlank()) continue;
            total++;
            String gap = text.substring(last, m.start());
            last = m.end();
            if (promises(sentence)) {
                dropped++;
                continue;
            }
            kept.append(gap).append(sentence);
        }
        kept.append(text.substring(last));
        if (dropped == 0 || dropped == total) return text;
        return kept.toString().replaceAll("\\n{3,}", "\n\n").strip();
    }

    /** "~ㄹ 거예요."로 끝나는 평서문(앞 글자에 ㄹ 받침). 물음과 따옴표로 끝나는 대사는 아니다. */
    static boolean promises(String sentence) {
        String s = sentence.strip();
        if (s.endsWith("?")) return false;
        s = s.replaceAll("[.!~]+$", "");
        if (!s.endsWith("거예요")) return false;
        String before = s.substring(0, s.length() - 3).stripTrailing();
        if (before.isEmpty()) return false;
        char c = before.charAt(before.length() - 1);
        return c >= 0xAC00 && c <= 0xD7A3 && (c - 0xAC00) % 28 == 8;
    }

    /** 공백·따옴표·문장 부호를 뺀 글. */
    public static String compact(String text) {
        return text.replaceAll("[\\s\"“”「」『』'‘’.,!?~…·]", "");
    }

    private static final Pattern QUOTE = Pattern.compile("[\"“”「『]([^\"“”」』]{1,60})[\"“”」』]");

    /**
     * 배우가 이 대화에서 적지 않은 말을 큰따옴표로 따온 문장을 뗀다(SOMA-745, 영상 없이 말로). 영상도 받아 적은 대사도 없으니
     * 그 따옴표는 모델이 작품 기억이나 짐작으로 지어낸 대사다. 띄어쓰기는 보지 않는다. 전부 근거 밖이면 판단할 수 없다고 알린다.
     */
    public static String withoutUngroundedQuotes(String shown, String actorWords) {
        if (shown == null || shown.isBlank()) return shown;
        String said = actorWords == null ? "" : actorWords.replaceAll("\\s+", "");
        var kept = new ArrayList<String>();
        boolean dropped = false;
        for (String sentence : quoteSafeSentences(shown.strip())) {
            if (sentence.isBlank()) continue;
            Matcher quote = QUOTE.matcher(sentence);
            boolean grounded = true;
            while (quote.find()) {
                String inner = quote.group(1).replaceAll("\\s+", "");
                if (!inner.isEmpty() && !said.contains(inner)) grounded = false;
            }
            if (grounded) kept.add(sentence.strip());
            else dropped = true;
        }
        if (!dropped) return shown;
        return kept.isEmpty() ? "이 부분은 말해 준 내용만으로는 판단하기 어려워요." : String.join("\n", kept);
    }

    /**
     * 문장으로 나누되 따옴표 안에서는 나누지 않는다(SOMA-1291). "너 진짜 이럴 거야? 알았어."처럼 따옴표 안에 물음표·마침표가
     * 있으면 문장 나누기가 따옴표를 쪼개 대사 반쪽만 남겼다(12/14 실제 모델 재생).
     */
    static java.util.List<String> quoteSafeSentences(String text) {
        var out = new ArrayList<String>();
        StringBuilder open = null;
        for (String part : SENTENCE_END.split(text)) {
            if (open != null) {
                open.append(' ').append(part);
                if (quotesBalanced(open)) { out.add(open.toString()); open = null; }
            } else if (quotesBalanced(part)) {
                out.add(part);
            } else {
                open = new StringBuilder(part);
            }
        }
        if (open != null) out.add(open.toString());
        return out;
    }

    private static boolean quotesBalanced(CharSequence text) {
        int straight = 0, curly = 0, corner = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') straight++;
            else if (c == '\u201C') curly++;
            else if (c == '\u201D') curly--;
            else if (c == '\u300C' || c == '\u300E') corner++;
            else if (c == '\u300D' || c == '\u300F') corner--;
        }
        return straight % 2 == 0 && curly <= 0 && corner <= 0;
    }

    /**
     * 코치가 지은 연습용 대사라고 밝힌 따옴표 대사(SOMA-1291, talk/direct). 「연습용」(영어 답은 practice line) 바로 뒤(60자 안)에서 시작하는
     * 따옴표만, 두 개까지 돌려준다. 이것만 {@link #withoutUngroundedQuotes} 의 근거에 더하고, 응답의 다른 따옴표(기억으로 꺼낸
     * 작품 대사 등)는 그대로 뗀다. 없으면 빈 목록.
     */
    public static java.util.List<String> practiceLines(String shown) {
        if (shown == null) return java.util.List.of();
        Matcher said = PRACTICE_LINE.matcher(shown);
        if (!said.find()) return java.util.List.of();
        int at = said.start();
        var lines = new ArrayList<String>();
        Matcher quote = QUOTE.matcher(shown);
        int from = at;
        while (lines.size() < 2 && quote.find(from)) {
            if (quote.start() - at > 60) break;
            lines.add(quote.group(1));
            from = quote.end();
        }
        return java.util.List.copyOf(lines);
    }

    private static final Pattern PRACTICE_LINE = Pattern.compile("연습용|(?i:practice lines?)");
    private static final Pattern READING_LINE = Pattern.compile("(?m)^- 녹음 \\d+: \\S+ \"(.+)\"$");
    private static final Pattern TAKE_ACTION = Pattern.compile("[\"”」]\\s*에서\\s*(.+)$", Pattern.DOTALL);

    /**
     * 리딩 녹음 코칭(SOMA-791) 정리의 다음 테이크를 {@code "대본 그 줄 그대로"에서 해 볼 것} 으로 바로잡는다. 앱은 따옴표 안을 촬영 화면에
     * 띄운다. 10/27 dev 실제 녹음: 모델이 두 문장짜리 대사를 줄을 나눠 써서, 행동 문장만 뽑으니 여는 따옴표와 앞 문장이 빠졌다.
     * 내 대사 줄(재료 글의 줄별 시간 목록) 가운데 다음 테이크와 가장 길게 겹치는 줄을 고른다. 못 고르면 그대로 둔다.
     */
    public static String readingTake(String take, String material) {
        if (take == null || take.isBlank() || material == null) return take;
        String flat = take.replaceAll("\\s+", " ").strip();
        String bare = compact(flat);
        String best = null;
        int bestOverlap = 0;
        Matcher line = READING_LINE.matcher(material);
        while (line.find()) {
            String text = line.group(1).strip();
            int overlap = longestCommon(compact(text), bare);
            if (overlap > bestOverlap) {
                best = text;
                bestOverlap = overlap;
            }
        }
        if (best == null || bestOverlap < Math.min(6, compact(best).length())) return take;
        Matcher action = TAKE_ACTION.matcher(flat);
        String rest = action.find() ? action.group(1).strip() : "";
        return rest.isEmpty() ? "\"" + best + "\"" : "\"" + best + "\"에서 " + rest;
    }

    private static final Pattern POLITE_END = Pattern.compile("요[.!?~…]*[\"”」』]?$");

    /**
     * 리딩 녹음 코칭(SOMA-791) 정리 끝에 붙은 해요체가 아닌 문장을 뗀다. 10/27 dev 합성 음성 시험: 두 문장 정리 뒤에
     * "\"나 혼자서도 잘 지내\"까지 웃으며 보내 주기." 같은 다음 테이크 메모가 배우에게 보였다. 다 떼면 원래 말을 둔다.
     */
    public static String withoutPlainTail(String shown) {
        if (shown == null || shown.isBlank()) return shown;
        var lines = new ArrayList<>(shown.strip().lines().map(String::strip).filter(line -> !line.isEmpty()).toList());
        while (lines.size() > 1 && !POLITE_END.matcher(lines.getLast()).find()) lines.removeLast();
        return lines.size() == shown.strip().lines().filter(line -> !line.isBlank()).count() ? shown : String.join("\n", lines);
    }

    private static String first(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1).strip() : "";
    }
}
