package com.acttub.actingapi.reading.reading.app;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;

/**
 * 화면의 한 줄을 엔진에 보낼 조각으로 나눈다(cloud-voice.md 「규칙·제약」). 두 엔진이 같은 규칙을 쓴다. 조각이 짧아야 긴 줄도 앱의
 * 요청 제한 시간(30초) 안에 온다. 캐시·사용량은 줄 하나로 본다.
 */
final class VoiceChunks {
    /** 한 번에 보내는 길이. 2026-10-21 Gemini 실측: 200자 조각을 동시에 보내면 1,199자 줄이 10초, 370자 조각이면 743자 줄이 29~47초. */
    static final int CHARS = 200;
    private static final List<String> BREAKS = List.of(".!?…。！？\n", ",，、;", " ");

    private VoiceChunks() {}

    /** {@link #CHARS} 이하로 자른다. 문장 끝, 없으면 쉼표, 띄어쓰기 순으로 자를 곳을 찾고 그래도 없으면 한도에서 자른다. */
    static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        String rest = text;
        while (rest.length() > CHARS) {
            int cut = breakBefore(rest);
            out.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        out.add(rest);
        return out;
    }

    /** 조각마다 {@code make} 를 동시에 부르고 조각 순서대로 모은다. 실패한 조각이 있으면 앞 조각의 실패를 그대로 던진다. */
    static <T> List<T> each(String text, Function<String, T> make) {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<T>> parts = split(text).stream().map(part -> pool.submit(() -> make.apply(part))).toList();
            List<T> out = new ArrayList<>(parts.size());
            for (Future<T> part : parts) out.add(part.get());
            return out;
        } catch (ExecutionException error) {
            throw error.getCause() instanceof RuntimeException cause ? cause : new IllegalStateException(error.getCause());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(error);
        }
    }

    private static int breakBefore(String text) {
        for (String marks : BREAKS) {
            for (int at = CHARS; at > CHARS / 2; at--) {
                if (marks.indexOf(text.charAt(at - 1)) >= 0) return at;
            }
        }
        return Character.isHighSurrogate(text.charAt(CHARS - 1)) ? CHARS - 1 : CHARS;
    }
}
