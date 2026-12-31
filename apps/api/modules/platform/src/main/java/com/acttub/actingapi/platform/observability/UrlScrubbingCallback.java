package com.acttub.actingapi.platform.observability;

import io.sentry.Breadcrumb;
import io.sentry.Hint;
import io.sentry.SentryEvent;
import io.sentry.SentryOptions.BeforeSendCallback;
import io.sentry.protocol.Request;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 이벤트를 보내기 직전에 주소가 실릴 수 있는 자리를 훑는다. 파이썬 원본은
 * {@code observability.py:_scrub_event} 다.
 *
 * <p>{@code send-default-pii: false} 가 쿠키와 SDK 가 아는 몇 머리({@code Authorization}·{@code X-Forwarded-For})를
 * 막지만 <b>주소와 나머지 머리는 그 대상이 아니다.</b> 연습 세션·업로드 식별자가 경로와 쿼리에, 방문자 IP 가 Cloudflare 가 붙인
 * 머리에, 앞 화면 주소가 {@code Referer} 에 그대로 실려 오므로 여기서 직접 지운다.
 *
 * <p>Sentry Spring Boot starter 가 {@code BeforeSendCallback} 타입 빈을 자동으로 물어 간다.
 * DSN 이 없어 SDK 가 꺼져 있으면 이 빈은 등록만 되고 호출되지 않는다.
 */
@Component
public class UrlScrubbingCallback implements BeforeSendCallback {

    /** 남기는 머리. 기기 종류와 앱 버전만 본다(소문자). */
    private static final Set<String> KEPT_HEADERS = Set.of("user-agent", "x-acttub-client");

    @Override
    public SentryEvent execute(SentryEvent event, Hint hint) {
        Request request = event.getRequest();
        if (request != null) {
            if (request.getUrl() != null) {
                request.setUrl(UrlScrubber.scrub(request.getUrl()));
            }
            // 쿼리는 남겨서 얻을 것이 없다.
            request.setQueryString(null);
            if (request.getHeaders() != null) {
                Map<String, String> kept = new HashMap<>(request.getHeaders());
                kept.keySet().removeIf(name -> !KEPT_HEADERS.contains(name.toLowerCase(Locale.ROOT)));
                request.setHeaders(kept);
            }
        }

        List<Breadcrumb> breadcrumbs = event.getBreadcrumbs();
        if (breadcrumbs != null) {
            for (Breadcrumb crumb : breadcrumbs) {
                Map<String, Object> data = crumb.getData();
                if (data != null && data.get("url") instanceof String url) {
                    crumb.setData("url", UrlScrubber.scrub(url));
                }
            }
        }

        return event;
    }
}
