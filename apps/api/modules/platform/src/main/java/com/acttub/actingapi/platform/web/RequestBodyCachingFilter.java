package com.acttub.actingapi.platform.web;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.io.ByteArrayInputStream; import java.io.IOException; import java.io.InputStreamReader;
import java.io.BufferedReader; import java.nio.charset.StandardCharsets;
import jakarta.servlet.*; import jakarta.servlet.http.*;
import org.springframework.core.Ordered; import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

/**
 * 오류 응답의 `input` 필드는 원래 요청 값을 그대로 되돌려줘야 한다(FastAPI 계약).
 * 그래서 바디를 advice 가 다시 읽을 수 있어야 하는데, Spring 의 ContentCachingRequestWrapper 는
 * **lazy** 라 소비된 만큼만 캐시한다 — Jackson 이 첫 필드에서 타입 오류로 멈추면 뒤쪽 바디가
 * 캐시에 없어 재파싱이 깨지고 `input` 이 null 로 나간다. 여기서는 전량을 미리 읽어 둔다.
 *
 * <p><b>multipart 는 캐시하지 않는다.</b> 컨테이너의 파트 파싱은 래퍼가 아니라 원 요청의 스트림을 읽으므로, 여기서
 * 먼저 읽어 버리면 파트가 비어 "audio 파트가 없다"가 된다(리딩 녹음 올리기). 그 본문은 JSON 이 아니라 `input`
 * 으로 되돌려 줄 것도 없다.
 *
 * <p><b>통째로 메모리에 올리므로 상한이 있다.</b> {@link #MAX_BODY_BYTES} 를 넘으면 더 읽지 않고 413 {@code upload_too_large} 다
 * (multipart 가 컨테이너 상한을 넘었을 때와 같은 답). 거절한 요청도 요청 기록에 남도록 {@link TraceIdFilter} 바로 뒤에 선다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class RequestBodyCachingFilter extends OncePerRequestFilter {

    /** multipart 가 아닌 본문의 상한. */
    static final int MAX_BODY_BYTES = 4 * 1024 * 1024;

    /** 게이트 밖 경로의 상한. 보낸 쪽을 모르는 채로 본문을 풀고, 푼 JSON 은 받은 글자보다 몇 배 크므로 더 작게 막는다. */
    static final int MAX_ANONYMOUS_BODY_BYTES = 256 * 1024;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String contentType = request.getContentType();
        return contentType != null && contentType.toLowerCase(java.util.Locale.ROOT).startsWith("multipart/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // 길이를 적어 온 큰 본문은 읽지 않고 거절한다. 길이를 적지 않은 본문은 상한보다 한 바이트까지만 읽어 본다.
        byte[] body = request.getContentLengthLong() > MAX_BODY_BYTES
                ? null
                : request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body == null || body.length > MAX_BODY_BYTES) {
            response.setStatus(413);
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write("{\"detail\":\"upload_too_large\"}");
            return;
        }
        chain.doFilter(new CachedBodyRequest(request, body), response);
    }

    /** 게이트 밖 경로의 핸들러를 부르기 전에 {@link #MAX_ANONYMOUS_BODY_BYTES} 를 넘는 본문을 거절한다. */
    public static void refuseLargeAnonymousBody(HttpServletRequest request) {
        CachedBodyRequest cached = WebUtils.getNativeRequest(request, CachedBodyRequest.class);
        refuseIf(cached != null && cached.body.length > MAX_ANONYMOUS_BODY_BYTES, 413, "upload_too_large");
    }

    /** 읽어 둔 바디 사본을 몇 번이든 다시 내준다. */
    static final class CachedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        byte[] body() {
            return body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream source = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public int read() { return source.read(); }
                @Override public boolean isFinished() { return source.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
