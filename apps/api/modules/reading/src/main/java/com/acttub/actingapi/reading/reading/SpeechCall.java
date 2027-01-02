package com.acttub.actingapi.reading.reading;

import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

import com.acttub.actingapi.platform.observability.ExternalFailure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * S3 Pro 단계의 HTTP 공통 처리(cloud-voice.md 「엔진과 단계」). 요청을 보내 응답 몸통까지 시간 제한 안에 받고, 받은 mp3 를 PCM 으로
 * 푼다. 2xx 가 아니면 상태와 한도 초기화 시각을 담은 {@link Failure} 다 — 시각은 {@code X-RateLimit-Reset}(밀리초 시각),
 * 없으면 {@code Retry-After}(초)다. 시간 초과·연결 실패·빈 몸통·풀지 못한 소리는 상태 0 이다.
 *
 * <p>로그와 예외 메시지에는 단계 이름과 상태만 싣는다. 키를 담은 요청 머리는 어디에도 싣지 않는다.
 */
class SpeechCall {
    private final HttpClient http;
    private final Clock clock;
    private final Function<byte[], byte[]> decode;

    /**
     * @param decode mp3 를 24kHz·16bit·mono PCM 으로 푼다. 운영에서는 {@link FfmpegMp3#decode} 를 쓴다
     */
    SpeechCall(HttpClient http, Clock clock, Function<byte[], byte[]> decode) {
        this.http = http;
        this.clock = clock;
        this.decode = decode;
    }

    private static final Logger log = LoggerFactory.getLogger(SpeechCall.class);

    byte[] pcm(String stage, HttpRequest request, Duration timeout) {
        CompletableFuture<HttpResponse<byte[]>> pending = http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        HttpResponse<byte[]> response;
        try {
            response = pending.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException error) {
            pending.cancel(true);
            throw failed(stage, 0, null, error);
        } catch (ExecutionException error) {
            throw failed(stage, 0, null, error.getCause());
        } catch (InterruptedException error) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw failed(stage, 0, null, error);
        }
        int status = response.statusCode();
        if (status < 200 || status > 299) throw failed(stage, status, resetAt(response.headers()), null);
        byte[] mp3 = response.body();
        if (mp3 == null || mp3.length == 0) throw failed(stage, 0, null, null);
        try {
            byte[] pcm = decode.apply(mp3);
            if (pcm == null || pcm.length == 0) throw new IllegalStateException("decoded no audio");
            return pcm;
        } catch (RuntimeException error) {
            throw failed(stage, 0, null, error);
        }
    }

    private Instant resetAt(HttpHeaders headers) {
        Optional<Long> reset = number(headers, "X-RateLimit-Reset");
        // OpenRouter 는 밀리초 시각이다. 초 시각을 주는 곳의 값을 밀리초로 읽으면 1970년이 되어 단계를 닫지 못한다.
        if (reset.isPresent()) return reset.get() < 100_000_000_000L ? Instant.ofEpochSecond(reset.get()) : Instant.ofEpochMilli(reset.get());
        return number(headers, "Retry-After").map(seconds -> clock.instant().plusSeconds(seconds)).orElse(null);
    }

    /** 숫자가 아닌 값(Retry-After 의 날짜 모양 포함)은 없는 것으로 본다. */
    private static Optional<Long> number(HttpHeaders headers, String name) {
        try {
            return headers.firstValue(name).map(String::strip).map(Long::parseLong);
        } catch (NumberFormatException error) {
            return Optional.empty();
        }
    }

    private static Failure failed(String stage, int status, Instant resetAt, Throwable cause) {
        log.warn("S3 Pro stage {} failed with status {}", stage, status);
        return new Failure(stage, status, resetAt, cause);
    }

    /** 단계가 만들지 못했다. 다음 단계로 갈지와 이 단계를 얼마나 닫을지는 {@link VoiceEngine} 의 처리표가 정한다. */
    static final class Failure extends RuntimeException implements ExternalFailure {
        private final int status;
        private final Instant resetAt;

        /**
         * @param status 응답 상태. 시간 초과·연결 실패·빈 응답·풀 수 없는 소리는 0
         * @param resetAt 응답이 알려 준 한도 초기화 시각. 없으면 {@code null}
         */
        Failure(int status, Instant resetAt) {
            this("voice stage", status, resetAt, null);
        }

        /** 메시지에는 단계 이름과 상태만 싣는다 — 키·요청 머리는 싣지 않는다. */
        Failure(String stage, int status, Instant resetAt, Throwable cause) {
            super(stage + " failed with status " + status, cause);
            this.status = status;
            this.resetAt = resetAt;
        }

        int status() {
            return status;
        }

        Instant resetAt() {
            return resetAt;
        }
    }
}
