package com.acttub.actingapi.integration.oidc;

/**
 * 애플이 사용자 이전 요청 하나를 거절했다(4xx). 예상된 거절이라 보고하지 않고 사유별로 센다.
 *
 * <p>{@link #reason()} 은 애플이 준 {@code error} 코드(소문자·밑줄만)이고, 없으면 {@code http_<상태>} 다. 사용자 값은
 * 싣지 않는다.
 */
public class AppleMigrationRejected extends RuntimeException {
    private final String reason;

    public AppleMigrationRejected(String reason) {
        super("apple rejected the user migration request: " + reason);
        this.reason = reason;
    }

    public String reason() {
        return reason;
    }
}
