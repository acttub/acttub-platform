package com.acttub.actingapi.reading.reading.domain;

import java.util.UUID;

/**
 * 녹음의 규칙 — 한도와 객체 키 (reading.recording). 프레임워크를 모른다.
 *
 * <p>숫자는 성능·사용량 근거 없는 초기 한도다. 파일 한도는 올린 원본 기준이고 총량은 저장된(변환 뒤) 바이트 합이다.
 */
public final class RecordingRules {

    /** 올린 원본 파일의 상한(바이트). 넘으면 {@code recording_too_long}. */
    public static final long FILE_MAX_BYTES = 10_000_000L;

    /** 한 줄 녹음 길이의 상한(밀리초). 넘으면 {@code recording_too_long}. */
    public static final int DURATION_MAX_MS = 180_000;
    /** 서버가 파일에서 잰 길이의 상한(밀리초). 기기는 자기 시계로 180초를 재므로 녹음기를 여닫는 시간만큼 파일이 더 길 수 있다. */
    public static final int MEASURED_MAX_MS = DURATION_MAX_MS + 5_000;
    /** 기기가 받아쓴 글의 상한. 길이 한도까지 쉬지 않고 말해도 이 글자 수에 닿지 않는다. */
    public static final int TRANSCRIPT_MAX = 5_000;
    /**
     * 저장할 m4a 의 최소 크기. 이보다 작으면 소리가 들어 있을 수 없다 — 0.1.2 운영 녹음의 대부분이 머리만 있는
     * 258바이트 m4a 였다(인식기가 소리를 남기지 못한 기기).
     */
    public static final long STORED_MIN_BYTES = 1_000;

    /** 회원 계정의 저장 총량(바이트). 넘으면 기존은 보존하고 새 저장만 {@code recording_quota}. */
    public static final long MEMBER_QUOTA_BYTES = 1_000_000_000L;

    /** 게스트 계정의 저장 총량(바이트). */
    public static final long GUEST_QUOTA_BYTES = 100_000_000L;

    /** 재생 서명 주소의 수명(초). 만료 뒤에는 기기가 목록을 다시 조회한다. */
    public static final int PLAYBACK_TTL_SECONDS = 600;

    /** 저장 형식은 하나다 — 이관 뒤 앱에서 웹 녹음을 들을 수 있어야 한다. */
    public static final String STORED_CONTENT_TYPE = "audio/mp4";

    private RecordingRules() {
    }

    /**
     * 녹음 행의 대조 결과. 전사가 원문을 통과하면 {@code true}, 미달이면 {@code false}, 전사가 없거나(음성 인식을 하지
     * 못함) 비교하지 않는 말(무발화·한도 초과)이면 {@code null} 이다.
     */
    public static Boolean matched(String transcript, String line) {
        if (transcript == null) {
            return null;
        }
        return switch (LineMatch.compare(transcript, line)) {
            case PASS -> true;
            case MISS -> false;
            case NO_SPEECH, TOO_LONG -> null;
        };
    }

    public static long quotaBytes(boolean guest) {
        return guest ? GUEST_QUOTA_BYTES : MEMBER_QUOTA_BYTES;
    }

    /** m4a(AAC)라고 보냈는가 — 파일에서 길이를 읽을 수 있으면 변환하지 않는다. 그 밖(webm/opus, wav, 인식기가 남긴 파일)은 변환한다. */
    public static boolean alreadyM4a(String contentType) {
        if (contentType == null) {
            return false;
        }
        String type = contentType.split(";")[0].strip().toLowerCase(java.util.Locale.ROOT);
        return type.equals("audio/mp4") || type.equals("audio/m4a") || type.equals("audio/x-m4a") || type.equals("audio/aac");
    }

    /** 사용자·회차·줄·요청 id 로 만드는 객체 키 — 요청마다 달라 재사용하지 않는다. */
    public static String objectKey(UUID userId, UUID sessionId, UUID lineId, UUID requestId) {
        return "reading/" + userId + "/" + sessionId + "/" + lineId + "/" + requestId + ".m4a";
    }
}
