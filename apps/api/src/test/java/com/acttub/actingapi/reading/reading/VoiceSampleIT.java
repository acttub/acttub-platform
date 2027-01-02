package com.acttub.actingapi.reading.reading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "JWT_SECRET=test-secret",
        "ADMIN_OPS_TOKEN=ops-token",
        "acttub.test.default-client-header=false"})
@AutoConfigureMockMvc
class VoiceSampleIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Test
    @DisplayName("reading.cast: 목록의 sample_url 과 옛 앱이 부르는 샘플을 로그인·앱 판 헤더 없이 받으면 200 오디오(m4a 는 audio/mp4, mp3 는 audio/mpeg)이고 하루 캐시한다")
    void everyListedSampleIsServedWithoutHeaders() throws Exception {
        List<String> urls = new ArrayList<>();
        JsonNode sets = mapper.readTree(classpath("reading/voice-sets.json"));
        for (String list : List.of("cloud", "device")) {
            for (String gender : List.of("female", "male")) {
                sets.path(list).path(gender).forEach(slot -> urls.add(slot.path("sample_url").stringValue(null)));
            }
        }
        VoiceSetCatalog.OLD_APP_SAMPLES.forEach(file -> urls.add(VoiceSetCatalog.SAMPLE_PATH + file));
        assertThat(urls).hasSize(30);
        for (String url : urls) {
            var response = mvc.perform(get(url)).andReturn().getResponse();
            assertThat(response.getStatus()).as(url).isEqualTo(200);
            assertThat(response.getContentType()).as(url).isEqualTo(url.endsWith(".m4a") ? "audio/mp4" : "audio/mpeg");
            assertThat(response.getHeader("Cache-Control")).as(url).isEqualTo("public, max-age=86400");
            assertThat(response.getContentAsByteArray()).as(url)
                    .isEqualTo(classpath("reading/voice-samples/" + url.substring(url.lastIndexOf('/') + 1)));
        }
    }

    @Test
    @DisplayName("reading.cast: 목록에 없는 파일 이름은 404 voice_sample_not_found 다")
    void unlistedFilesAreNotFound() throws Exception {
        for (String file : List.of("nope.mp3", "voice-sets.json")) {
            var response = mvc.perform(get("/v2/public/reading/voice-samples/" + file)).andReturn().getResponse();
            assertThat(response.getStatus()).as(file).isEqualTo(404);
            assertThat(mapper.readTree(response.getContentAsString()).path("detail").stringValue(null)).as(file)
                    .isEqualTo("voice_sample_not_found");
        }
        assertThat(mvc.perform(get("/v2/public/reading/voice-samples/..%2Fvoice-sets.json")).andReturn().getResponse().getStatus())
                .as("인코딩한 / 는 컨트롤러 앞에서 거절된다").isEqualTo(400);
    }

    @Test
    @DisplayName("iOS 재생기처럼 앞 두 바이트만 물으면 206 으로 그만큼 준다")
    void rangeRequestsGetPartialContent() throws Exception {
        var response = mvc.perform(get("/v2/public/reading/voice-samples/supertonic-F1.mp3").header("Range", "bytes=0-1"))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(206);
        assertThat(response.getContentAsByteArray()).hasSize(2);
        assertThat(response.getHeader("Content-Range")).startsWith("bytes 0-1/");
    }

    private static byte[] classpath(String path) throws Exception {
        try (InputStream input = VoiceSampleIT.class.getClassLoader().getResourceAsStream(path)) {
            assertThat(input).as(path).isNotNull();
            return input.readAllBytes();
        }
    }
}
