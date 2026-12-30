package com.acttub.actingapi.content.audition.adapter.source;

import static com.acttub.actingapi.content.audition.adapter.source.AuditionParsersTest.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import com.acttub.actingapi.content.audition.domain.AuditionPosting;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 출처마다 어느 주소를 몇 쪽 여는지와 요청 사이의 간격. 네트워크 대신 fixture 를 돌려준다. */
class HttpAuditionSourcesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 8);

    private final List<URI> fetched = new ArrayList<>();
    private final List<Duration> pauses = new ArrayList<>();

    private HttpAuditionSources sources(String fixtureName) {
        return new HttpAuditionSources(uri -> {
            fetched.add(uri);
            return fixture(fixtureName);
        }, pauses::add, new ObjectMapper());
    }

    @Test
    @DisplayName("OTR 은 1~3쪽을 2초 간격으로 열고, 쪽마다 되풀이되는 고정글은 한 번만 남긴다")
    void otrReadsThreePagesWithGaps() {
        List<AuditionPosting> postings = sources("otr.html").read("otr", TODAY).postings();

        assertThat(fetched).extracting(URI::toString).containsExactly(
                "https://otr.co.kr/audition/?mode=list&board_page=1",
                "https://otr.co.kr/audition/?mode=list&board_page=2",
                "https://otr.co.kr/audition/?mode=list&board_page=3");
        assertThat(pauses).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(2));
        assertThat(postings).extracting(AuditionPosting::sourceRef).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("플필은 목록 페이지만, 전체 쪽 수와 3쪽 중 작은 만큼 연다 — 상세(/casting/{id})는 열지 않는다")
    void plfilReadsListPagesOnly() {
        sources("plfil.html").read("plfil", TODAY);

        assertThat(fetched).extracting(URI::toString).containsExactly(
                "https://plfil.com/casting", "https://plfil.com/casting?page=2", "https://plfil.com/casting?page=3");
        assertThat(fetched).noneMatch(uri -> uri.getPath().matches("/casting/\\d+"));
        assertThat(pauses).hasSize(2);
    }

    @Test
    @DisplayName("공식 출처 셋은 목록 하나씩만 연다")
    void officialSourcesReadOnePage() {
        sources("shinsee.html").read("shinsee", TODAY);
        sources("emk.xml").read("emk", TODAY);
        sources("sejong.html").read("sejong", TODAY);

        assertThat(fetched).extracting(URI::toString).containsExactly(
                "https://www.iseensee.com/Home/Community/Audition.aspx",
                "https://emkmusical.com/wp-content/plugins/kboard/rss.php",
                "https://www.sejongpac.or.kr/portal/bbs/B0000065/list.do?menuNo=200571");
        assertThat(pauses).isEmpty();
    }

    @Test
    @DisplayName("User-Agent 는 ActtubBot 과 서비스 주소를 밝힌다")
    void userAgentNamesTheBot() {
        assertThat(HttpAuditionSources.USER_AGENT)
                .isEqualTo("Mozilla/5.0 (compatible; ActtubBot/1.0; +https://acttub.com)");
    }

    @Test
    @DisplayName("상한까지는 받고, 한 바이트라도 넘으면 그 출처의 실패다")
    void pagesOverTheLimitFail() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            int size = Integer.parseInt(exchange.getRequestURI().getQuery());
            exchange.sendResponseHeaders(200, 0);
            try (var body = exchange.getResponseBody()) {
                body.write("a".repeat(size).getBytes(StandardCharsets.US_ASCII));
            } catch (IOException closedByReader) {
                // 상한을 넘으면 받는 쪽이 먼저 끊는다.
            }
        });
        server.start();
        try {
            int limit = (int) HttpAuditionSources.MAX_BYTES;
            String page = "http://127.0.0.1:" + server.getAddress().getPort() + "/?";
            assertThat(HttpAuditionSources.jdkFetcher(Duration.ofSeconds(20)).fetch(URI.create(page + limit))).hasSize(limit);
            assertThatThrownBy(() -> HttpAuditionSources.jdkFetcher(Duration.ofSeconds(20)).fetch(URI.create(page + (limit + 1))))
                    .isInstanceOf(AuditionSourceFailure.class);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("본문을 끝내지 않는 출처는 정한 시간 뒤에 실패한다")
    void pagesThatNeverFinishFail() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write('a');
            exchange.getResponseBody().flush();
            try {
                done.await();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try {
            URI page = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
            assertThatThrownBy(() -> HttpAuditionSources.jdkFetcher(Duration.ofSeconds(1)).fetch(page))
                    .isInstanceOf(AuditionSourceFailure.class).hasMessageContaining("in time");
        } finally {
            done.countDown();
            server.stop(0);
        }
    }

    @Test
    @DisplayName("모르는 출처 코드는 거부한다")
    void unknownSource() {
        assertThatThrownBy(() -> sources("otr.html").read("filmmakers", TODAY))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(fetched).isEmpty();
    }
}
