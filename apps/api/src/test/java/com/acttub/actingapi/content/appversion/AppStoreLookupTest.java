package com.acttub.actingapi.content.appversion;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.acttub.actingapi.support.LocalHttp;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** 애플 공개 조회의 실제 응답 모양(11/25 확인 — 본문이 text/javascript)으로 본다. */
class AppStoreLookupTest {

    @RegisterExtension
    static final WireMockExtension server = LocalHttp.server();

    private AppStoreLookup lookup(int status, String reply) {
        server.stubFor(get("/lookup?id=6793056855&country=kr").willReturn(aResponse()
                .withStatus(status).withHeader("Content-Type", "text/javascript; charset=utf-8").withBody(reply)));
        return new AppStoreLookup(server.url("/lookup"), "6793056855", "com.acttub.app", AppStoreLookup.builder());
    }

    @Test
    void 한국_App_Store_에_보이는_판을_읽는다() {
        String reply = "\n\n\n{\n \"resultCount\":1,\n \"results\": [{\"bundleId\":\"com.acttub.app\",\"version\":\"1.1.2\","
                + "\"currentVersionReleaseDate\":\"2026-11-04T18:01:03Z\"}]\n}\n\n\n";

        assertThat(lookup(200, reply).live()).contains(new AppVersion(1, 1, 2));
        server.verify(1, getRequestedFor(urlEqualTo("/lookup?id=6793056855&country=kr")));
    }

    @Test
    void 다른_앱이거나_결과가_하나가_아니거나_판을_못_읽으면_모른다() {
        assertThat(lookup(200, "{\"resultCount\":1,\"results\":[{\"bundleId\":\"com.other.app\",\"version\":\"9.0.0\"}]}").live()).isEmpty();

        assertThat(lookup(200, "{\"resultCount\":0,\"results\":[]}").live()).isEmpty();

        assertThat(lookup(200, "{\"resultCount\":1,\"results\":[{\"bundleId\":\"com.acttub.app\",\"version\":\"1.2 beta\"}]}").live()).isEmpty();
    }

    @Test
    void 응답이_실패하거나_깨지면_모른다() {
        assertThat(lookup(503, "{}").live()).isEmpty();

        assertThat(lookup(200, "<html>").live()).isEmpty();
    }
}
