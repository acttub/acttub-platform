package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import com.github.tomakehurst.wiremock.verification.LoggedRequest;

/** /score와 /measure에서 받는 파일과 글을 전송 순서와 바이트까지 비교한다. */
final class PronMultipart {
    /** 한글, 따옴표, 빗금, 역빗금, 줄바꿈, 탭, 제어 문자, 이모지. */
    static final String TRICKY = "따옴표\"와 빗금/와 역빗금\\ 줄\n탭\t제어\u001f 이모지😀";
    /** 널 바이트, 0xFF, CR LF, 대시 두 개가 든 가짜 소리 파일. */
    static final byte[] AUDIO = {0x00, (byte) 0xFF, '\r', '\n', '-', '-', 'R', 'I', 'F', 'F'};

    static void assertParts(LoggedRequest request, String filename, String type, String text) {
        assertThat(request.getHeader("Content-Type")).startsWith("multipart/form-data;").contains("boundary=");
        assertThat(request.getParts()).extracting(part -> part.getName()).containsExactly("audio", "text");
        var audio = request.getPart("audio");
        assertThat(audio.getFileName()).isEqualTo(filename);
        assertThat(audio.getHeader("Content-Type").firstValue()).isEqualTo(type);
        assertThat(audio.getBody().asBytes()).isEqualTo(AUDIO);
        var script = request.getPart("text");
        assertThat(script.getFileName()).isNull();
        assertThat(script.getBody().asBytes()).isEqualTo(text.getBytes(StandardCharsets.UTF_8));
    }
}
