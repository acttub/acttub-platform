package com.acttub.actingapi.platform.security;

import java.util.Arrays;
import java.util.Optional;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 회원 게이트를 인자 해석 전에 세운다 — 막힌 요청의 본문을 검증할 이유가 없다.
 */
@Component
public final class ConsentGateInterceptor implements HandlerInterceptor {

    private final AccessGate auth;

    public ConsentGateInterceptor(AccessGate auth) {
        this.auth = auth;
    }

    @Override
    public boolean preHandle(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        switch (levelOf(method, request)) {
            case PROTECTED -> auth.gatedUser(request);
            case CONSENT_ONLY -> auth.consentedUser(request);
            case PRIVACY_ONLY -> auth.privacyConsentedUser(request);
            case GUEST_ONLY -> auth.guestUser(request);
            case OUTSIDE_GATE -> { }
        }
        return true;
    }

    /**
     * 표시는 핸들러가 받는다고 적은 메서드에만 적용한다. Spring 이 GET 핸들러에 맡기는 {@code HEAD} 와, 표시가 없는 프레임워크의
     * 핸들러({@code OPTIONS} 응답, 오류 응답, API 문서)는 {@code /v2} 아래면 보호 기능으로 닫아 둔다. 우리 핸들러에 표시가
     * 빠지지 않았는지는 {@code HandlerAccessLevelTest} 가 본다.
     */
    private static AccessLevel levelOf(HandlerMethod handler, HttpServletRequest request) {
        return declaredLevel(handler)
                .filter(level -> declares(handler, request.getMethod()))
                .orElseGet(() ->
                        request.getRequestURI().startsWith("/v2/") ? AccessLevel.PROTECTED : AccessLevel.OUTSIDE_GATE);
    }

    private static boolean declares(HandlerMethod handler, String method) {
        RequestMapping mapping = handler.getMethodAnnotation(RequestMapping.class);
        return mapping != null
                && (mapping.method().length == 0
                        || Arrays.stream(mapping.method()).anyMatch(declared -> declared.name().equals(method)));
    }

    static Optional<AccessLevel> declaredLevel(HandlerMethod handler) {
        Access access = handler.getMethodAnnotation(Access.class);
        if (access == null) {
            access = AnnotatedElementUtils.findMergedAnnotation(handler.getBeanType(), Access.class);
        }
        return Optional.ofNullable(access).map(Access::value);
    }
}
