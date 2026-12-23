package com.acttub.actingapi.reading.reading.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

import com.acttub.actingapi.reading.reading.adapter.web.VoiceDtos.VoiceSet;
import com.acttub.actingapi.reading.reading.adapter.web.VoiceDtos.VoiceSlot;
import com.acttub.actingapi.reading.reading.app.CloudVoiceService.Engine;
import com.acttub.actingapi.reading.reading.app.GeminiVoiceEngine;
import com.acttub.actingapi.reading.reading.app.S3ProVoiceEngine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class VoiceSetCatalogTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Function<String, byte[]> ANY_SAMPLE = file -> new byte[] {1};

    @Test
    @DisplayName("reading.cast: 기기 목록은 여자 「부드러운·명랑한·단정한·밝은·차분한」, 남자 「따뜻한·밝은·묵직한·담백한·활기찬」이고 남자 자리 1은 스타일 M4다")
    void theRealFileHasTheDeviceMenu() {
        VoiceSet device = new VoiceSetCatalog(MAPPER, S3ProVoiceEngine.ID).set(Engine.DEVICE);
        assertThat(device.engine()).isEqualTo("device");
        assertThat(device.female()).extracting(slot -> slot.name().ko()).containsExactly("부드러운", "명랑한", "단정한", "밝은", "차분한");
        assertThat(device.male()).extracting(slot -> slot.name().ko()).containsExactly("따뜻한", "밝은", "묵직한", "담백한", "활기찬");
        VoiceSlot female = device.female().getFirst();
        assertThat(female.preset() + "|" + female.name().en() + "|" + female.deviceStyle()).isEqualTo("F1|Gentle|F1");
        VoiceSlot male = device.male().getFirst();
        assertThat(male.preset() + "|" + male.name().en() + "|" + male.deviceStyle()).isEqualTo("M1|Warm|M4");
    }

    @Test
    @DisplayName("reading.cloud-voice: Gemini 서버의 고품질 목록은 「10대」~「50대」이고 메뉴가 여자 F2·F4·F1·F3·F5, 남자 M1·M4·M3·M2·M5 순서다")
    void theRealFileHasTheGeminiMenu() {
        VoiceSet cloud = new VoiceSetCatalog(MAPPER, GeminiVoiceEngine.ID).set(Engine.CLOUD);
        assertThat(cloud.engine()).isEqualTo("cloud");
        assertThat(cloud.female()).extracting(VoiceSlot::preset).containsExactly("F2", "F4", "F1", "F3", "F5");
        assertThat(cloud.male()).extracting(VoiceSlot::preset).containsExactly("M1", "M4", "M3", "M2", "M5");
        assertThat(cloud.female()).extracting(slot -> slot.name().ko()).containsExactly("10대", "20대", "30대", "40대", "50대");
    }

    @Test
    @DisplayName("reading.cloud-voice: S3 Pro 서버의 고품질 목록은 기기 목록과 이름·순서·스타일이 같고 샘플만 Fish 목소리다")
    void theRealFileHasTheS3ProMenu() {
        VoiceSetCatalog catalog = new VoiceSetCatalog(MAPPER, S3ProVoiceEngine.ID);
        VoiceSet cloud = catalog.set(Engine.CLOUD);
        VoiceSet device = catalog.set(Engine.DEVICE);
        assertThat(cloud.engine()).as("응답의 엔진 값은 목록 이름이 아니라 cloud 다").isEqualTo("cloud");
        for (var gender : java.util.List.of(java.util.List.of(cloud.female(), device.female()), java.util.List.of(cloud.male(), device.male()))) {
            assertThat(gender.get(0)).extracting(VoiceSlot::preset, slot -> slot.name(), VoiceSlot::deviceStyle)
                    .containsExactlyElementsOf(gender.get(1).stream()
                            .map(slot -> org.assertj.core.groups.Tuple.tuple(slot.preset(), slot.name(), slot.deviceStyle())).toList());
        }
        assertThat(java.util.stream.Stream.concat(cloud.female().stream(), cloud.male().stream()).map(VoiceSlot::sampleUrl))
                .containsExactlyElementsOf(java.util.stream.Stream.of("yuna", "seoyun", "seoyeon", "hyesu", "mikyeong", "dohyeon", "doyun",
                        "minsu", "taeo", "jihoon").map(name -> VoiceSetCatalog.SAMPLE_PATH + "fish-" + name + ".mp3").toList());
    }

    @Test
    @DisplayName("reading.cast: 목록의 sample_url 은 모두 그 파일의 소리를 주고, 목록에 없는 이름은 없다")
    void everyListedSampleIsServedAndNothingElse() throws IOException {
        for (String list : java.util.List.of(GeminiVoiceEngine.ID, S3ProVoiceEngine.ID)) {
            VoiceSetCatalog catalog = new VoiceSetCatalog(MAPPER, list);
            for (Engine engine : Engine.values()) {
                VoiceSet set = catalog.set(engine);
                for (VoiceSlot slot : java.util.stream.Stream.concat(set.female().stream(), set.male().stream()).toList()) {
                    String file = slot.sampleUrl().substring(VoiceSetCatalog.SAMPLE_PATH.length());
                    VoiceSetCatalog.Sample sample = catalog.sample(file);
                    assertThat(sample).as(file).isNotNull();
                    assertThat(sample.body().getByteArray()).as(file).isEqualTo(classpath("reading/voice-samples/" + file));
                    assertThat(sample.type().toString()).as(file).isEqualTo(file.endsWith(".m4a") ? "audio/mp4" : "audio/mpeg");
                }
            }
            assertThat(catalog.sample("voice-sets.json")).isNull();
            assertThat(catalog.sample("../voice-sets.json")).isNull();
        }
    }

    @Test
    @DisplayName("SOMA-1265·1266: 자리가 다섯이 아니거나, 겹치거나, 모르는 스타일·목록마다 다른 스타일·빈 이름·목록 밖 주소·없는 샘플·목록이 빠진 자료, 서버 엔진의 목록이 없는 경우는 부팅을 막는다")
    void brokenFilesFailTheBoot() throws IOException {
        assertBroken(root -> ((tools.jackson.databind.node.ArrayNode) root.path("device").path("female")).remove(4), "device.female");
        assertBroken(root -> slot(root, "gemini", "male", 1).put("preset", "M1"), "gemini.male[1].preset=M1");
        assertBroken(root -> slot(root, "device", "female", 0).put("preset", "M1"), "device.female[0].preset=M1");
        assertBroken(root -> slot(root, "device", "male", 2).put("device_style", "M6"), "device.male[2].device_style=M6");
        assertBroken(root -> ((ObjectNode) slot(root, "device", "female", 3).path("name")).put("en", " "), "device.female[3].name");
        assertBroken(root -> slot(root, "device", "female", 0).put("sample_url", "/v2/public/reading/voice-samples/../voice-sets.json"),
                "device.female[0].sample_url");
        assertBroken(root -> slot(root, "device", "female", 0).put("sample_url", "https://example.test/supertonic-F1.mp3"),
                "device.female[0].sample_url");
        assertBroken(root -> root.remove("gemini"), "gemini");
        assertBroken(root -> root.remove("s3-pro"), "s3-pro");
        assertBroken(root -> slot(root, "gemini", "male", 0).put("device_style", "M1"), "M1 의 device_style 이 목록마다 다르다");
        assertBroken(root -> slot(root, "s3-pro", "female", 2).put("device_style", "F3"), "F3 의 device_style 이 목록마다 다르다");
        assertThatThrownBy(() -> VoiceSetCatalog.parse(realFile(), ANY_SAMPLE, "device"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("device");
        assertThatThrownBy(() -> VoiceSetCatalog.parse(realFile(), ANY_SAMPLE, "s4"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("s4");
        assertThatThrownBy(() -> VoiceSetCatalog.parse(realFile(), file -> file.equals("supertonic-M2.mp3") ? null : new byte[] {1}, GeminiVoiceEngine.ID))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("supertonic-M2.mp3");
        assertThat(VoiceSetCatalog.parse(realFile(), ANY_SAMPLE, S3ProVoiceEngine.ID).set(Engine.DEVICE).female()).as("고치지 않은 자료는 통과한다").hasSize(5);
    }

    private interface Breakage {
        void apply(ObjectNode root);
    }

    private static void assertBroken(Breakage breakage, String problem) throws IOException {
        ObjectNode root = realFile();
        breakage.apply(root);
        assertThatThrownBy(() -> VoiceSetCatalog.parse(root, ANY_SAMPLE, GeminiVoiceEngine.ID))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(problem);
    }

    private static ObjectNode slot(ObjectNode root, String engine, String gender, int index) {
        return (ObjectNode) root.path(engine).path(gender).get(index);
    }

    private static ObjectNode realFile() throws IOException {
        return (ObjectNode) MAPPER.readTree(new String(classpath("reading/voice-sets.json"), StandardCharsets.UTF_8));
    }

    private static byte[] classpath(String path) throws IOException {
        try (InputStream input = VoiceSetCatalogTest.class.getClassLoader().getResourceAsStream(path)) {
            assertThat(input).as(path).isNotNull();
            return input.readAllBytes();
        }
    }
}
