package com.acttub.actingapi.community.challenge.domain;

import static com.acttub.actingapi.platform.time.SeoulTime.SEOUL;

import java.time.Duration;
import java.time.Instant;

/** 챌린지는 대사와 기간이다. 길이는 유니코드 코드 포인트로 센다. */
public final class ChallengeRules {
    public static final int DAILY_CREATIONS = 3;
    /** 챌린지 영상은 60초 이내다(촬영 상한과 같다). 서버가 실제 길이로 확인한다. */
    public static final int ENTRY_VIDEO_MAX_MS = 60_000;
    /** 하루에 살아 있는 참여작은 3개까지다. 지운 참여작은 이 수에 들지 않는다(마음에 안 들어 지우고 다시 찍는 배우가 막혔다, 11/27). */
    public static final int DAILY_ENTRIES = 3;
    /** 지운 것까지 센 하루 시도 상한. 올리고 지우기를 끝없이 되풀이해 AI 검사·모자이크 비용이 쌓이지 않게 한다. */
    public static final int DAILY_ENTRY_ATTEMPTS = 6;
    /**
     * 한 사람이 하루에 이미 공개한 적이 있는 참여작을 다시 검사하게 하는 횟수. 캡션을 바꿀 때마다 유료 AI 검사를 처음부터 다시
     * 부르므로 묶는다.
     */
    public static final int DAILY_RECHECKS = 20;
    public static final int CAPTION_MAX = 300;
    /** 참여작 목록·피드 한 쪽. */
    public static final int ENTRY_PAGE = 20;
    /** 좋아요순 첫 조회의 순서를 이만큼 굳혀 페이지 사이에 순위가 튀지 않게 한다. */
    public static final Duration RANKING_HOLD = Duration.ofMinutes(10);
    /** 조회수 사건의 중복 제거 기간. */
    public static final Duration VIEW_EVENT_RETENTION = Duration.ofDays(7);
    /** 처리 완료된 신고의 보관 기간. */
    public static final Duration REPORT_RETENTION = Duration.ofDays(90);
    public static final int DAILY_COMMENTS = 100;
    public static final int COMMENT_MAX = 500;
    public static final int DAILY_REPORTS = 20;
    public static final int REPORT_NOTE_MAX = 200;
    /** 챌린지는 처리되지 않은 신고가 서로 다른 이만큼의 사람에게서 모이면 검토(review)로 올린다. */
    public static final int CHALLENGE_REPORT_THRESHOLD = 3;
    /** 얼굴 모자이크본을 만들려고 한 참여작을 집는 횟수의 상한. 넘으면 실패로 닫는다(다른 사람에게 보이지 않는다). */
    public static final int MOSAIC_MAX_ATTEMPTS = 3;
    /** 공개 참여작 AI 검사를 집는 횟수의 상한. 넘으면 실패로 닫고 운영 확인으로 올린다(영상은 보이게 둔다). */
    public static final int MODERATION_MAX_ATTEMPTS = 3;
    /** 모자이크 만들기·AI 검사가 처음 실패한 뒤, 또 실패한 뒤 다시 집기까지 기다리는 시간. 집은 때부터 센다. */
    public static final java.time.Duration RETRY_SOON = java.time.Duration.ofMinutes(1);
    public static final java.time.Duration RETRY_LATER = java.time.Duration.ofMinutes(10);
    /** 만든 모자이크본·공유 프레임이 이 시간 안에 참여작에 붙지 않으면 지운다. 만들기에 걸리는 시간보다 넉넉히 길다. */
    public static final Duration RENDER_HOLD = Duration.ofHours(6);
    /**
     * AI 검사를 통과한 참여작은 처리되지 않은 사람 신고가 서로 다른 이만큼의 사람에게서 모여야 숨긴다. 검사 전·실패·애매
     * 판정의 참여작은 지금처럼 신고 하나에 숨긴다.
     */
    public static final int PASSED_ENTRY_REPORT_THRESHOLD = 2;
    private ChallengeRules() { }

    /** 하루 한도를 세기 시작하는 때 — 한국 시간으로 {@code now} 가 속한 날의 자정. */
    public static Instant koreanMidnight(Instant now) {
        return now.atZone(SEOUL).toLocalDate().atStartOfDay(SEOUL).toInstant();
    }

    public static String normalize(String value) {
        return value == null ? "" : value.replaceAll("(?U)[\\s\\uFEFF]+", " ").strip();
    }

    public static String trim(String value) {
        if (value == null) {
            return "";
        }
        int start = 0;
        int end = value.length();
        while (start < end && blank(value.charAt(start))) start++;
        while (end > start && blank(value.charAt(end - 1))) end--;
        return value.substring(start, end);
    }

    /** {@code (?U)\s} 와 U+FEFF. {@link String#strip} 과 달리 U+0085·U+00A0 은 떼고 U+001C~U+001F 는 떼지 않는다. */
    private static boolean blank(char c) {
        return Character.isSpaceChar(c) || c >= '\t' && c <= '\r' || c == '\u0085' || c == '\uFEFF';
    }

    public static boolean length(String value, int minimum, int maximum) {
        int size = value.codePointCount(0, value.length());
        return size >= minimum && size <= maximum;
    }

    public static boolean duration(int days) { return days == 7 || days == 14; }

    /**
     * 참여할 수 있는 길이인가. 초 단위로 반올림해 60초 이하다 — 60초 상한으로 찍은 파일은 컨테이너 기록 때문에 60.02초
     * 처럼 재어지기도 하므로 밀리초로 자르면 정확히 60초 촬영이 거절된다. 61초는 거절한다.
     */
    public static boolean withinEntryLength(int durationMs) {
        return durationMs < ENTRY_VIDEO_MAX_MS + 500;
    }

    /**
     * 얼굴 모자이크본은 원본 영상 옆이다 — {@code videos/{영상}.mosaic-{참여작}-{만들 때마다 새 id}.mp4}. 같은 영상으로 다른
     * 챌린지에 낸 참여작은 자기 사본을 갖는다(하나를 지워도 다른 것이 남는다). 껐다 켜면 앞 사본은 정리 장부가 늦게 지우므로,
     * 이름이 같으면 새로 만든 것까지 지운다.
     */
    public static String mosaicKey(String objectKey, java.util.UUID entryId, java.util.UUID made) {
        int dot = objectKey.lastIndexOf('.');
        int slash = objectKey.lastIndexOf('/');
        return (dot > slash ? objectKey.substring(0, dot) : objectKey) + ".mosaic-" + entryId + "-" + made + ".mp4";
    }
}
