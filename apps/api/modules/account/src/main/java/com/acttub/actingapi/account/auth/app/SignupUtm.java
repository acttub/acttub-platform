package com.acttub.actingapi.account.auth.app;

/**
 * 웹 가입 요청에 함께 온 광고 표시 값(주소의 {@code utm_*}). 클라이언트가 보고한 값이라 아직 확인하지 않은 글자다. 적어도 되는
 * 값인지는 유입 기록의 주인이 가린다({@link SignupUtmRecorder}).
 */
public record SignupUtm(String source, String medium, String campaign, String content, String term) {
}
