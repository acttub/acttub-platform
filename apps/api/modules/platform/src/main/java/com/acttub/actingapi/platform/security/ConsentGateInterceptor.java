package com.acttub.actingapi.platform.security;

import java.util.Arrays;
import java.util.Optional;

import com.acttub.actingapi.platform.web.RequestBodyCachingFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * 회원 게이트와 운영 토큰 검사를 인자 해석 전에 세운다 — 막힌 요청의 본문을 읽고 검증할 이유가 없다.
 */
@Component
public final class ConsentGateInterceptor implements HandlerInterceptor {

    private final AccessGate auth;
    private final OperatorGate operators;

    ConsentGateInterceptor(AccessGate auth, OperatorGate operators) {
        this.auth = auth;
        this.operators = operators;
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
            case GUEST_ONLY -> auth.guestUser(request);
            case OPERATOR -> operators.require(request, response);
            case OUTSIDE_GATE -> RequestBodyCachingFilter.refuseLargeAnonymousBody(request);
        }
        return true;
    }

    /**
     * 표시는 핸들러가 받는다고 적은 메서드에만 적용한다. Spring 이 GET 핸들러에 맡기는 {@code HEAD} 와, 표시가 없는 프레임워크의
     * 핸들러({@code OPTIONS} 응답, 오류 응답, API 문서)는 {@code /v2} 아래면 보호 기능으로 닫아 둔다. 운영자 핸들러는 어떤
     * 메서드로 와도 운영 토큰을 본다 — 보호 기능은 회원에게 열린다. 우리 핸들러에 표시가 빠지지 않았는지는
     * {@code HandlerAccessLevelTest} 가 본다.
     */
    private static AccessLevel levelOf(HandlerMethod handler, HttpServletRequest request) {
        return declaredLevel(handler)
                .filter(level -> level == AccessLevel.OPERATOR || declares(handler, request.getMethod()))
                .orElseGet(() -> matchedPath(request).startsWith("/v2/") ? AccessLevel.PROTECTED : AccessLevel.OUTSIDE_GATE);
    }

    /** 핸들러를 고른 경로 패턴. 요청의 글자는 같은 경로를 여러 꼴(퍼센트 인코딩)로 적을 수 있어 판정에 쓰지 않는다. */
    private static String matchedPath(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return pattern == null ? request.getRequestURI() : pattern.toString();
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
