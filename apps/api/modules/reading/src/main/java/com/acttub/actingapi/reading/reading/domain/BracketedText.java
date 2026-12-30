package com.acttub.actingapi.reading.reading.domain;

/**
 * 괄호로 묶은 지시. 여는 괄호부터 그 뒤 첫 닫는 괄호까지이고, 그 사이의 여는 괄호는 묶음에 든 글자다(「(가(나)」는 통째로 한 묶음).
 * 닫는 괄호가 없는 여는 괄호는 묶음이 아니다.
 *
 * <p>정규식 {@code \\([^)]*\\)} 와 같은 뜻이다. 정규식은 닫는 괄호가 없으면 여는 괄호마다 글 끝까지 다시 읽으므로 한 번만 훑는다.
 */
public final class BracketedText {
    private BracketedText() {
    }

    /**
     * 묶음마다 {@code with} 로 바꾼 글. 여는 괄호는 제 짝으로만 닫힌다.
     *
     * @param pairs 볼 괄호. 여는 것과 닫는 것을 번갈아 적는다({@code "()[]"})
     */
    public static String replacePairs(String text, String with, String pairs) {
        StringBuilder out = null;
        int kept = 0;
        String open = pairs;
        for (int i = 0; i < text.length(); i++) {
            int pair = open.indexOf(text.charAt(i));
            if (pair < 0 || pair % 2 != 0) continue;
            int close = text.indexOf(open.charAt(pair + 1), i + 1);
            if (close < 0) {
                // 이 종류는 뒤에 닫는 괄호가 더 없다
                open = open.substring(0, pair) + open.substring(pair + 2);
                continue;
            }
            if (out == null) out = new StringBuilder(text.length());
            out.append(text, kept, i).append(with);
            kept = close + 1;
            i = close;
        }
        return out == null ? text : out.append(text, kept, text.length()).toString();
    }

    /** 묶음마다 {@code with} 로 바꾼 글. 괄호의 종류는 가리지 않는다. 묶음이 없으면 받은 글 그대로다. */
    public static String replace(String text, String with) {
        StringBuilder out = null;
        int kept = 0;
        for (int i = 0; i < text.length(); i++) {
            if (!opens(text.charAt(i))) continue;
            int close = nextClose(text, i + 1);
            if (close < 0) break;
            if (out == null) out = new StringBuilder(text.length());
            out.append(text, kept, i).append(with);
            kept = close + 1;
            i = close;
        }
        return out == null ? text : out.append(text, kept, text.length()).toString();
    }

    private static int nextClose(String text, int from) {
        for (int i = from; i < text.length(); i++) {
            if (closes(text.charAt(i))) return i;
        }
        return -1;
    }

    private static boolean opens(char c) {
        return c == '(' || c == '（' || c == '[' || c == '【';
    }

    private static boolean closes(char c) {
        return c == ')' || c == '）' || c == ']' || c == '】';
    }
}
