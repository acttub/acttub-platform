package com.acttub.actingapi.feature.consent.domain;

/**
 * 문서 하나에 대한 이 사람의 <b>마지막</b> 행위와, 그 행위가 가리킨 판의 종류·필수 여부. 본문은 싣지 않는다.
 *
 * <p>재동의를 미룰지 정하려면 "이 회원이 그 종류에 결정한 가장 최근 판"을 알아야 한다. 행위마다 문서를 따로
 * 읽지 않도록 행위를 읽을 때 판의 종류와 필수 여부를 함께 읽는다.
 */
public record CurrentConsent(ConsentEvent event, String documentType, boolean documentRequired) {

    /** 이 행위가 그 판의 결정인가. {@link ConsentDocument#decidedBy} 와 같은 규칙이다. */
    public boolean decided() {
        return ConsentDocument.decides(documentRequired, event.action());
    }
}
