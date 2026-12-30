package com.acttub.actingapi.content.audition.adapter.source;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.acttub.actingapi.content.audition.app.AuditionSources;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 출처의 목록 페이지·RSS 를 HTTP 로 받아 {@link AuditionParsers} 로 읽는다(app.audition 「규칙·제약」).
 *
 * <ul>
 *   <li>목록 페이지·RSS 만 연다. 상세 페이지는 열지 않는다.</li>
 *   <li>같은 출처에 보내는 요청 사이에 2초를 둔다. 출처당 요청은 {@value #MAX_PAGES} 쪽 이하다.</li>
 *   <li>목록 하나는 5MB 까지만 받는다.</li>
 *   <li>User-Agent 에 {@code ActtubBot} 과 서비스 주소를 밝힌다.</li>
 * </ul>
 */
@Component
class HttpAuditionSources implements AuditionSources {

    static final String USER_AGENT = "Mozilla/5.0 (compatible; ActtubBot/1.0; +https://acttub.com)";
    static final int MAX_PAGES = 3;
    static final Duration GAP = Duration.ofSeconds(2);
    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    /** 본문까지 다 받는 데 주는 시간. {@link HttpRequest#timeout} 은 응답 머리까지만 잰다. */
    private static final Duration WHOLE_TIMEOUT = Duration.ofSeconds(60);
    /** 목록 하나의 크기 상한. 지금 가장 큰 목록(OTR)이 160KB 다. 넘으면 그 출처만 실패한다. */
    static final long MAX_BYTES = 5L * 1024 * 1024;

    /** 목록 페이지 하나를 문자열로. 테스트는 네트워크 대신 이것을 바꿔 끼운다. */
    @FunctionalInterface
    interface PageFetcher {
        String fetch(URI uri);
    }

    @FunctionalInterface
    interface Pause {
        void sleep(Duration duration);
    }

    private final PageFetcher fetcher;
    private final Pause pause;
    private final ObjectMapper json;

    @Autowired
    HttpAuditionSources(ObjectMapper json) {
        this(jdkFetcher(WHOLE_TIMEOUT), HttpAuditionSources::sleep, json);
    }

    HttpAuditionSources(PageFetcher fetcher, Pause pause, ObjectMapper json) {
        this.fetcher = fetcher;
        this.pause = pause;
        this.json = json;
    }

    @Override
    public Reading read(String source, LocalDate today) {
        return switch (source) {
            case "shinsee" -> AuditionParsers.shinsee(
                    fetcher.fetch(URI.create("https://www.iseensee.com/Home/Community/Audition.aspx")));
            case "emk" -> AuditionParsers.emk(
                    fetcher.fetch(URI.create("https://emkmusical.com/wp-content/plugins/kboard/rss.php")));
            case "sejong" -> AuditionParsers.sejong(fetcher.fetch(
                    URI.create("https://www.sejongpac.or.kr/portal/bbs/B0000065/list.do?menuNo=200571")));
            case "plfil" -> plfil();
            case "otr" -> otr(today);
            default -> throw new IllegalArgumentException("unknown audition source: " + source);
        };
    }

    private Reading plfil() {
        AuditionParsers.PlfilPage first = AuditionParsers.plfil(
                fetcher.fetch(URI.create("https://plfil.com/casting")), json);
        List<Reading> all = new ArrayList<>(List.of(first.reading()));
        for (int page = 2; page <= Math.min(first.totalPages(), MAX_PAGES); page++) {
            pause.sleep(GAP);
            all.add(AuditionParsers.plfil(
                    fetcher.fetch(URI.create("https://plfil.com/casting?page=" + page)), json).reading());
        }
        return AuditionParsers.together(all);
    }

    private Reading otr(LocalDate today) {
        List<Reading> all = new ArrayList<>();
        for (int page = 1; page <= MAX_PAGES; page++) {
            if (page > 1) {
                pause.sleep(GAP);
            }
            all.add(AuditionParsers.otr(fetcher.fetch(
                    URI.create("https://otr.co.kr/audition/?mode=list&board_page=" + page)), today));
        }
        return AuditionParsers.together(all);
    }

    static PageFetcher jdkFetcher(Duration wholeTimeout) {
        HttpClient client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        return uri -> {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(TIMEOUT)
                    .header("User-Agent", USER_AGENT)
                    .GET()
                    .build();
            CompletableFuture<HttpResponse<String>> pending = client.sendAsync(request,
                    HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofString(), MAX_BYTES));
            try {
                HttpResponse<String> response = pending.get(wholeTimeout.toNanos(), TimeUnit.NANOSECONDS);
                if (response.statusCode() / 100 != 2) {
                    throw new AuditionSourceFailure(uri.getHost() + " answered HTTP " + response.statusCode());
                }
                return response.body();
            } catch (ExecutionException unreachable) {
                throw new AuditionSourceFailure(uri.getHost() + " did not answer or the page is too large",
                        unreachable.getCause());
            } catch (TimeoutException slow) {
                pending.cancel(true);
                throw new AuditionSourceFailure(uri.getHost() + " did not finish the page in time", slow);
            } catch (InterruptedException interrupted) {
                pending.cancel(true);
                Thread.currentThread().interrupt();
                throw new AuditionSourceFailure(uri.getHost() + " request was interrupted", interrupted);
            }
        };
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AuditionSourceFailure("audition collect was interrupted", interrupted);
        }
    }
}
