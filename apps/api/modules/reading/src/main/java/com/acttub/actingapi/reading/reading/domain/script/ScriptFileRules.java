package com.acttub.actingapi.reading.reading.domain.script;

import java.time.Duration;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.ScriptImportFailure;

/**
 * 대본 원본 파일의 규칙 (reading.script 「원본 파일」). 기기가 S3 에 직접 올리고 서버가 받아 글자를 뽑는다.
 */
public final class ScriptFileRules {

    /** 파일 한도. 옛 기기 한도(20,000,000)와 같이 10진으로 센다 — iOS 가 파일 크기를 10진으로 보인다. */
    public static final long FILE_MAX_BYTES = 50_000_000L;

    /** 올릴 자리를 내주는 확장자. 내용은 읽을 때 파일 머리로 다시 가른다. */
    public static final Set<String> EXTENSIONS = Set.of("txt", "docx", "pdf", "hwp", "hwpx");

    /** 서명한 올리기 주소의 수명. */
    public static final Duration UPLOAD_TTL = Duration.ofMinutes(15);

    /** 어느 대본에도 연결되지 않은 원본은 이만큼 지나면 지운다. */
    public static final Duration UNLINKED_TTL = Duration.ofDays(1);

    /** 읽거나 나누지 못한 원본은 그 원인을 찾아 고치는 데 쓰려고 이만큼 둔다(script_split 동의가 granted 일 때만). */
    public static final Duration FAILED_TTL = Duration.ofDays(365);

    /** 한 사람이 24시간 동안 받을 수 있는 올릴 자리. 하루에 나눌 수 있는 글(20개)보다 넉넉해 파일을 여러 번 바꿔 올려도 닿지 않는다. */
    public static final int DAILY_UPLOADS = 50;

    /** 한 사람에게서 {@link #FAILED_TTL} 동안 두는 실패 원본의 수. 넘으면 하루 규칙으로 지운다 — 원인은 이만큼이면 찾는다. */
    public static final int FAILED_KEPT = 20;

    /**
     * 나눈 결과가 이 이유로 끝나면 원본을 {@link #FAILED_TTL} 동안 둔다. 대본 한도·대본 수 한도·지문 불일치는 원본 탓이 아니라 하루
     * 규칙 그대로다.
     */
    public static final Set<ScriptImportFailure> KEPT_SPLIT_FAILURES =
            EnumSet.of(ScriptImportFailure.FAILED, ScriptImportFailure.NOT_SCRIPT, ScriptImportFailure.NO_CHARACTERS);

    /**
     * 서버의 CPU 가 1.5 라 뽑기 둘이 겹치면 다른 요청이 쓸 몫이 남지 않는다(SOMA-1405). 50MB PDF 하나의 작업 집합이 128MB 아래였다
     * (SOMA-593 C2 측정).
     */
    public static final int READ_CONCURRENCY = 1;

    /** 읽기 자리를 기다리는 시간. 넘으면 429 로 다시 시도하게 한다. */
    public static final Duration READ_WAIT = Duration.ofSeconds(10);

    /** 받기와 뽑기를 합친 시간 상한. 50MB PDF 뽑기가 1.3초 안이었고 나머지는 S3 받기 몫이다. */
    public static final Duration READ_TIMEOUT = Duration.ofSeconds(45);

    /** 형식과 무관하게 한 가지로 올린다 — 기기마다 hwp 의 MIME 이 제각각이다. */
    public static final String CONTENT_TYPE = "application/octet-stream";

    private ScriptFileRules() {
    }

    public static boolean accepts(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot >= 0 && EXTENSIONS.contains(fileName.substring(dot + 1).strip().toLowerCase(Locale.ROOT));
    }

    public static String objectKey(UUID userId, UUID uploadId) {
        return "reading-source/" + userId + "/" + uploadId;
    }
}
