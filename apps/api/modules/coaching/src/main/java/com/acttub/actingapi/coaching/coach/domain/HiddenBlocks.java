package com.acttub.actingapi.coaching.coach.domain;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 모델 답에서 배우에게 보이지 않는 칸의 이름. 다 쓴 답({@link CoachReplyText})과 흘려보내는 답이 같은 이름을 본다 — 이름을
 * 더할 때 한쪽만 고치면 화면에 흘러간 글과 저장한 글이 달라진다.
 */
public final class HiddenBlocks {
    private HiddenBlocks() { }

    /** 코치가 말하기 전에 적는 메모. 모델이 〈생각〉 대신 영어로 쓰는 일이 있다(2026-10-11 00:59 운영, 배우 화면에 "&lt;thought&gt;"가 나갔다). */
    public static final String THINKING = "(?:생각|thought|think|thinking)";

    /** 통째로 숨기는 칸. 본문을 감싸는 〈코치〉는 태그만 걷으므로 여기 없다. */
    public static final List<String> NAMES = List.of("설계", "상태", "다음 테이크", "보기", "카드", "인물 카드", "장면",
            "생각", "thought", "think", "thinking");

    /** {@link #NAMES} 가운데 하나. */
    public static final String ANY = "(?:" + String.join("|", NAMES) + ")";

    /** 짝을 잃고 남은 태그. 태그만 걷고 안의 글은 둔다. */
    public static final Pattern STRAY_TAG = Pattern.compile("(?iu)</?(?:코치|" + ANY + ")>");

    public static final Pattern THINKING_CLOSE = Pattern.compile("(?iu)</" + THINKING + ">");

    /** 메모 안에서 한 줄씩 적는 칸의 머리. 닫는 태그를 빠뜨렸을 때 이 줄만 걷는다. */
    public static final List<String> MEMO_LABELS = List.of("배우가 한 말", "배우가 지금 원하는 것", "이번 목표", "내 대답", "끝 질문", "글자 수");

    /** {@link #MEMO_LABELS} 로 시작하는 줄의 머리(콜론까지). */
    public static final String MEMO_HEAD = "(?:" + String.join("|", MEMO_LABELS) + ")\\s*:";
}
