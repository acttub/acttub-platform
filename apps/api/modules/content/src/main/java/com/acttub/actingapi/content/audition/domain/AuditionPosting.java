package com.acttub.actingapi.content.audition.domain;

import java.time.LocalDate;

/**
 * 출처 목록 페이지에서 읽은 공고 하나의 사실 항목(app.audition). 본문·포스터·작성자·담당자는 처음부터 칸이 없다.
 *
 * @param source     출처 코드({@link AuditionRules#SOURCES})
 * @param sourceRef  출처 안의 원문 번호. {@code (source, sourceRef)} 가 한 공고다
 * @param payText    출연료 문구 원문 그대로. 숫자로 바꾸지 않는다. 글자도 숫자도 없으면 null 이다
 * @param applyEnd   마감일. 게시일에서 1년을 넘으면 잘못 적은 날짜로 보고 null 이다
 * @param statusText 원문의 상태 문구(접수마감·모집중 등). 마감일을 못 읽었으면 마감 칸의 원문
 */
public record AuditionPosting(
        String source,
        String sourceRef,
        String title,
        String category,
        String payText,
        LocalDate applyStart,
        LocalDate applyEnd,
        String statusText,
        LocalDate postedOn,
        String sourceUrl) {

    public AuditionPosting {
        payText = hasContent(payText) ? payText : null;
        if (applyEnd != null && postedOn != null && applyEnd.isAfter(postedOn.plusYears(1))) {
            applyEnd = null;
        }
    }

    /** 글자나 숫자가 하나라도 있는가. 출처는 빈칸 대신 「.」·「-」 를 적기도 한다. */
    static boolean hasContent(String text) {
        return text != null && text.codePoints().anyMatch(Character::isLetterOrDigit);
    }

    /** 기기의 찜·봤음 저장 열쇠. */
    public String id() {
        return source + "-" + sourceRef;
    }
}
