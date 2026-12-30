package com.acttub.actingapi.reading.reading.domain.script;

import java.util.concurrent.CancellationException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 멈추라는 신호(스레드 인터럽트)를 보는 글. 나누기는 시간이 다 되면 멈춰야 하는데(reading.script 「나누기 작업」) 정규식은 도는 동안 그 신호를
 * 보지 않는다. 그래서 나누기 코드는 {@link Pattern#matcher} 대신 {@link #matcher} 를 쓴다. 긴 글은 정규식이 글자를 읽는 동안에도, 짧은 글은
 * 정규식을 시작할 때 신호를 본다.
 */
final class StoppableText implements CharSequence {
    /** 이보다 짧은 줄은 정규식 하나가 오래 돌지 않아 감싸지 않는다. 시험용 대본의 가장 긴 줄은 156자다. */
    private static final int LONG = 500;
    /** 글자를 이만큼 읽을 때마다 신호를 본다(2의 거듭제곱). */
    private static final int EVERY = 1 << 12;

    private final String text;
    private int reads;

    private StoppableText(String text) {
        this.text = text;
    }

    static Matcher matcher(Pattern pattern, String text) {
        stopIfAsked();
        return pattern.matcher(text.length() < LONG ? text : new StoppableText(text));
    }

    /** 멈추라는 신호가 왔으면 나누기를 끝낸다. 신호는 지우지 않는다. */
    static void stopIfAsked() {
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("script split stopped");
        }
    }

    @Override
    public char charAt(int index) {
        if ((++reads & EVERY - 1) == 0) {
            stopIfAsked();
        }
        return text.charAt(index);
    }

    @Override
    public int length() {
        return text.length();
    }

    @Override
    public CharSequence subSequence(int start, int end) {
        return text.subSequence(start, end);
    }

    @Override
    public String toString() {
        return text;
    }
}
