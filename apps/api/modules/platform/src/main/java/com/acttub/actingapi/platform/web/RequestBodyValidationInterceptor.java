package com.acttub.actingapi.platform.web;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import com.acttub.actingapi.platform.web.RequestBodyCachingFilter.CachedBodyRequest;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.TokenStreamContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.MethodParameter;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.WebUtils;

/** 캐시된 JSON 트리를 DTO로 바인딩하기 전에 검증해 필드 오류를 누적한다. 값이 너무 많은 본문은 트리로도 만들지 않는다. */
@Component
final class RequestBodyValidationInterceptor implements HandlerInterceptor {

    /**
     * 목록 하나의 항목 수 상한. 푼 JSON 과 항목마다의 검증 오류는 받은 글자의 수십 배라 본문의 바이트 상한으로는 막지 못한다. 가장 큰 정상
     * 목록은 대본의 줄 10,000개({@code ScriptRules.LINES_MAX})이고, 그 한도를 조금 넘긴 대본은 여기를 지나 제 사유 코드를 받는다.
     */
    static final int MAX_ITEMS = 15_000;

    /** 본문 전체의 토큰(괄호·이름·값) 수 상한. 줄 10,000개에 배역 1,000개인 대본이 약 104,000개다. */
    static final int MAX_TOKENS = 150_000;

    private final ObjectMapper mapper;
    private final RequestBodyTreeValidator validator;

    RequestBodyValidationInterceptor(ObjectMapper mapper, RequestBodyTreeValidator validator) {
        this.mapper = mapper;
        this.validator = validator;
    }

    @Override
    public boolean preHandle(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler) {
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }
        MethodParameter bodyParameter = requestBodyParameter(method);
        if (bodyParameter == null || bodyParameter.getParameterType() == byte[].class) {
            return true;
        }

        CachedBodyRequest cached = WebUtils.getNativeRequest(request, CachedBodyRequest.class);
        if (cached == null || cached.body().length == 0) {
            return true;
        }
        String json = utf8(request, cached.body());
        if (json.length() > MAX_ITEMS && hasTooManyValues(json)) {
            throw new ApiException(413, "upload_too_large");
        }
        if (!bodyParameter.getParameterType().isRecord()) {
            return true;
        }
        JsonNode tree;
        try {
            tree = mapper.readTree(json);
        } catch (JacksonException ignored) {
            // JSON 파싱 오류의 byte offset·ctx 형상은 기존 advice/Jackson 경로가 정본이다.
            return true;
        }
        if (tree == null || !tree.isObject()) {
            return true;
        }

        var errors = validator.validate(bodyParameter.getParameterType(), tree);
        if (!errors.isEmpty()) {
            throw new ApiValidationException(errors);
        }
        return true;
    }

    /**
     * 본문을 UTF-8 로 읽는다. 변환기(Jackson)는 BOM 과 UTF-16 을 스스로 알아보고 머리에 적힌 문자 집합도 따르므로, 여기서 UTF-8 로만
     * 읽으면 같은 본문을 서로 다르게 보아 길이 검사를 건너뛴다. 그래서 다르게 읽힐 수 있는 본문은 받지 않는다. JSON 글에는 날 NUL 이
     * 올 수 없어, NUL 바이트가 있으면 UTF-16·UTF-32 다.
     */
    private static String utf8(HttpServletRequest request, byte[] body) {
        ServletServerHttpRequest message = new ServletServerHttpRequest(request);
        try {
            MediaType type = message.getHeaders().getContentType();
            Charset declared = type == null ? null : type.getCharset();
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(body)).toString();
            if ((declared == null || declared.equals(StandardCharsets.UTF_8))
                    && text.charAt(0) != '\uFEFF' && text.indexOf('\0') < 0) {
                return text;
            }
        } catch (CharacterCodingException | InvalidMediaTypeException notUtf8) {
            // 아래에서 거절한다.
        }
        throw new HttpMessageNotReadableException("Request body must be UTF-8", message);
    }

    /** 값을 만들지 않고 토큰만 훑어 센다. */
    private boolean hasTooManyValues(String json) {
        try (JsonParser parser = mapper.createParser(json)) {
            for (int tokens = 1; parser.nextToken() != null; tokens++) {
                TokenStreamContext context = parser.streamReadContext();
                if (tokens > MAX_TOKENS || context.inArray() && context.getEntryCount() > MAX_ITEMS) {
                    return true;
                }
            }
        } catch (JacksonException ignored) {
            // 여기까지는 상한 안이다. 구문 오류는 본문을 푸는 자리가 같은 곳에서 만나 답한다.
        }
        return false;
    }

    private static MethodParameter requestBodyParameter(HandlerMethod method) {
        for (MethodParameter parameter : method.getMethodParameters()) {
            if (parameter.hasParameterAnnotation(RequestBody.class)) {
                return parameter;
            }
        }
        return null;
    }
}
