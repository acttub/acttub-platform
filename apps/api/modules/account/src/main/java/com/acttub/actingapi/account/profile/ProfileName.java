package com.acttub.actingapi.account.profile;

import java.util.regex.Pattern;

import com.acttub.actingapi.platform.web.PythonText;

/**
 * 사용자가 보낸 이름(실명 또는 활동명)과 그것에 걸리는 규칙. 0.1.0 이전의 닉네임 규칙 그대로다.
 *
 * <p>이름이 비었는지는 여기서 판정하고, 422 응답은 {@link ProfileController}에서 만든다.
 *
 * <p>📌 <b>길이는 원본으로 재고 저장은 정규화한 값으로 한다.</b> 길이(1~20자, 코드포인트)는 요청 DTO 의
 * {@code @Schema(minLength, maxLength)} 가 원본을 먼저 재고, 그 뒤 여기서 공백을 접는다 — 파이썬 pydantic 의
 * 순서와 같다. 순서를 바꾸면 스무 자를 넘겨 보낸 공백투성이 입력이 통과한다.
 *
 * <p>파이썬 {@code str.strip}과 같은 공백을 처리하도록 {@link PythonText}를 쓴다.
 */
record ProfileName(String raw) {

    private static final Pattern INTERNAL_WHITESPACE =
            Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    /** 내부 공백을 하나로 접고 앞뒤를 뗀 값. 전부 공백이었으면 빈 문자열이다. */
    public String normalized() {
        return PythonText.strip(INTERNAL_WHITESPACE.matcher(raw).replaceAll(" "));
    }

    /** 접고 나면 남는 것이 없는가. 길이 검사를 통과하고도 여기서 걸리는 입력이 있다. */
    public boolean blankAfterFolding() {
        return normalized().isEmpty();
    }
}
