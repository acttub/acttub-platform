package com.acttub.actingapi.reading.reading.domain;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 글자 대조 (reading.session · reading.recording) — 기기가 말한 것을 글자로 바꾼 결과를 대본 원문과만 맞춰 본다.
 * 괄호 안 지시와 낱자모 추임새를 빼고 문자·숫자만 소문자로 남긴 뒤 자모 단위 편집 거리로 잰 가까움이 통과선 이상이면 통과다. 가까움은
 * 저장하지도 응답에 싣지도 않는다(README 「판정 금지」).
 *
 * <p>대사를 끝까지 말하고 뒤에 말을 덧붙였으면(「방 더러워...」를 「방 더러워 안 쳤어」로) 말한 것의 앞부분만 대본과 견준다 —
 * 대사는 다 말했으니 맞게 읽은 것이다(SOMA-727). 앞에 덧붙인 말은 그대로 견준다.
 *
 * <p>기기가 대조하던 때의 결과와 같도록 글자를 JavaScript 문자열처럼 다룬다 — 편집 거리는 UTF-16 단위로, 한도는 코드 포인트로 잰다.
 */
public final class LineMatch {
    public static final double PASS_THRESHOLD = 0.72;

    /**
     * 원문·말한 것 각각의 상한(코드 포인트). 넘으면 비교하지 않는다. 편집 거리는 자모 길이 m·⌈n/64⌉, 다르게 말한 어절은
     * 두 글자 수의 곱에 비례한다.
     */
    static final int INPUT_MAX = 1000;

    /** 문자·숫자가 아닌 것과 「ㅋㅋ·ㅎㅎ·ㅠㅠ」 같은 낱자모(한글 호환 자모) — 소리 내 읽는 글자가 아니다(SOMA-646). */
    private static final Pattern NOT_SPOKEN = Pattern.compile("[^\\p{L}\\p{N}]+|[\\u3131-\\u318E]+");
    private static final String CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    private static final String JUNG = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ";
    private static final String[] JONG = {"", "ㄱ", "ㄲ", "ㄳ", "ㄴ", "ㄵ", "ㄶ", "ㄷ", "ㄹ", "ㄺ", "ㄻ", "ㄼ", "ㄽ", "ㄾ", "ㄿ",
        "ㅀ", "ㅁ", "ㅂ", "ㅄ", "ㅅ", "ㅆ", "ㅇ", "ㅈ", "ㅊ", "ㅋ", "ㅌ", "ㅍ", "ㅎ"};

    private LineMatch() {
    }

    public enum Result {
        PASS,
        MISS,
        /** 인식 불가·무발화. 미달로 세지 않는다. */
        NO_SPEECH,
        /** 한도 초과. 대조하지 않고 미달로 세지 않는다. */
        TOO_LONG
    }

    public static Result compare(String said, String target) {
        if (said.codePointCount(0, said.length()) > INPUT_MAX || target.codePointCount(0, target.length()) > INPUT_MAX) {
            return Result.TOO_LONG;
        }
        if (normalize(said).isEmpty()) {
            return Result.NO_SPEECH;
        }
        return similarity(said, target) >= PASS_THRESHOLD || saidThenMore(said, target) >= PASS_THRESHOLD ? Result.PASS : Result.MISS;
    }

    /**
     * 말한 것의 앞부분 가운데 대본과 가장 가까운 것의 가까움 — 대사 뒤에 덧붙인 말은 세지 않는다(SOMA-727). 가까움은 같은 자모
     * 편집 거리로 재고, 앞부분이 대본보다 짧거나 길면 긴 쪽 길이로 나눈다. 말한 것이 대본보다 길지 않으면 {@link #similarity} 와 같다.
     */
    static double saidThenMore(String said, String target) {
        String a = toJamo(normalize(said));
        String b = toJamo(normalize(target));
        int m = b.length();
        if (a.length() <= m || m == 0) {
            return similarity(said, target);
        }
        int[] distances = distances(b, a);
        double best = 0;
        for (int j = 1; j < distances.length; j++) {
            best = Math.max(best, 1 - (double) distances[j] / Math.max(m, j));
        }
        return best;
    }

    static String normalize(String text) {
        return NOT_SPOKEN.matcher(BracketedText.replace(text, "")).replaceAll("").toLowerCase(Locale.ROOT);
    }

    static double similarity(String said, String target) {
        String a = toJamo(normalize(said));
        String b = toJamo(normalize(target));
        if (a.isEmpty() && b.isEmpty()) {
            return 1;
        }
        return 1 - (double) levenshtein(a, b) / Math.max(a.length(), b.length());
    }

    private static String toJamo(String text) {
        StringBuilder out = new StringBuilder(text.length() * 3);
        text.codePoints().forEach(code -> {
            if (code < 0xac00 || code > 0xd7a3) {
                out.appendCodePoint(code);
                return;
            }
            int index = code - 0xac00;
            out.append(CHO.charAt(index / 588)).append(JUNG.charAt(index % 588 / 28)).append(JONG[index % 28]);
        });
        return out.toString();
    }

    /** 편집 거리(UTF-16 단위). */
    static int levenshtein(String a, String b) {
        return a.isEmpty() ? b.length() : distances(a, b)[b.length()];
    }

    /**
     * {@code a} 와 「{@code b} 의 앞 j 단위」의 편집 거리를 j 마다(0부터). 진행 저장 한 번에 300줄 넘게 비교하므로 표를 채우지 않고
     * 비트 병렬(Myers·Hyyrö)로 센다 — 열 하나를 64행씩 한 번에 넘긴다. {@code a} 는 비어 있지 않다.
     */
    private static int[] distances(String a, String b) {
        int rows = a.length();
        int blocks = (rows + 63) / 64;
        Map<Character, long[]> equal = new HashMap<>();
        for (int i = 0; i < rows; i++) {
            equal.computeIfAbsent(a.charAt(i), key -> new long[blocks])[i / 64] |= 1L << (i % 64);
        }
        long[] plus = new long[blocks];
        long[] minus = new long[blocks];
        Arrays.fill(plus, -1L);
        long lastRow = 1L << ((rows - 1) % 64);
        long[] none = new long[blocks];
        int[] scores = new int[b.length() + 1];
        scores[0] = rows;
        for (int j = 0; j < b.length(); j++) {
            long[] eq = equal.getOrDefault(b.charAt(j), none);
            int carry = 1;
            for (int block = 0; block < blocks; block++) {
                long pv = plus[block];
                long mv = minus[block];
                long e = eq[block];
                long xv = e | mv;
                if (carry < 0) {
                    e |= 1L;
                }
                long xh = (((e & pv) + pv) ^ pv) | e;
                long ph = mv | ~(xh | pv);
                long mh = pv & xh;
                long high = block == blocks - 1 ? lastRow : Long.MIN_VALUE;
                int out = (ph & high) != 0 ? 1 : (mh & high) != 0 ? -1 : 0;
                ph <<= 1;
                mh <<= 1;
                if (carry < 0) {
                    mh |= 1L;
                } else if (carry > 0) {
                    ph |= 1L;
                }
                plus[block] = mh | ~(xv | ph);
                minus[block] = ph & xv;
                carry = out;
            }
            scores[j + 1] = scores[j] + carry;
        }
        return scores;
    }
}
