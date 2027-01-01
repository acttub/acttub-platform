package com.acttub.actingapi.platform.security;

/**
 * 핸들러가 회원 게이트의 어느 단계 뒤에 있는가. 단계는 {@code docs/specs/common.md} 「게이트와 보호 기능」의 표와 같고,
 * {@link ConsentGateInterceptor} 가 컨트롤러 앞에서 그 단계의 {@link AccessGate} 를 부른다.
 */
public enum AccessLevel {

    /**
     * 게이트 밖. 로그인과 동의 제출처럼 게이트를 지나기 전에 쓰는 자리, 로그인 없이 여는 공개 경로, 제공자의 서명처럼
     * 앱 계정이 아닌 것으로 여는 경로가 여기다. 누가 부를 수 있는지는 컨트롤러가 정한다.
     */
    OUTSIDE_GATE,

    /** 운영자. 앱 계정이 아니라 운영 토큰({@code ADMIN_OPS_TOKEN})을 {@code Authorization} 으로 받는다. */
    OPERATOR,

    /** 게스트만 쓰는 자리. 필요한 동의 문서가 없고, 회원이 부르면 403 {@code guest_only} 다. */
    GUEST_ONLY,

    /** 동의까지만 본다. 프로필이 비어 있는 사람이 프로필을 채우는 자리다. */
    CONSENT_ONLY,

    /** 보호 기능. 회원은 동의와 프로필을, 게스트는 그 기능의 문서를 지나야 한다. */
    PROTECTED
}
