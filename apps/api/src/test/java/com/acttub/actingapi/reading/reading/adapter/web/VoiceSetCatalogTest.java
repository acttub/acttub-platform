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
        VoiceSet device = new VoiceSetCatalog(MAPPER).set(Engine.DEVICE);
        assertThat(device.engine()).isEqualTo("device");
        assertThat(device.female()).extracting(slot -> slot.name().ko()).containsExactly("부드러운", "명랑한", "단정한", "밝은", "차분한");
        assertThat(device.male()).extracting(slot -> slot.name().ko()).containsExactly("따뜻한", "밝은", "묵직한", "담백한", "활기찬");
        VoiceSlot female = device.female().getFirst();
        assertThat(female.preset() + "|" + female.name().en() + "|" + female.deviceStyle()).isEqualTo("F1|Gentle|F1");
        VoiceSlot male = device.male().getFirst();
        assertThat(male.preset() + "|" + male.name().en() + "|" + male.deviceStyle()).isEqualTo("M1|Warm|M4");
    }

    @Test
    @DisplayName("reading.cloud-voice: 고품질 목록은 「10대」~「50대」이고 메뉴가 여자 F2·F4·F1·F3·F5, 남자 M1·M4·M3·M2·M5 순서다")
    void theRealFileHasTheCloudMenu() {
        VoiceSet cloud = new VoiceSetCatalog(MAPPER).set(Engine.CLOUD);
        assertThat(cloud.engine()).isEqualTo("cloud");
        assertThat(cloud.female()).extracting(VoiceSlot::preset).containsExactly("F2", "F4", "F1", "F3", "F5");
        assertThat(cloud.male()).extracting(VoiceSlot::preset).containsExactly("M1", "M4", "M3", "M2", "M5");
        assertThat(cloud.female()).extracting(slot -> slot.name().ko()).containsExactly("10대", "20대", "30대", "40대", "50대");
    }

    @Test
    @DisplayName("reading.cast: 목록의 sample_url 은 모두 그 파일의 소리를 주고, 목록에 없는 이름은 없다")
    void everyListedSampleIsServedAndNothingElse() throws IOException {
        VoiceSetCatalog catalog = new VoiceSetCatalog(MAPPER);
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

    @Test
    @DisplayName("SOMA-1265: 자리가 다섯이 아니거나, 겹치거나, 모르는 스타일·엔진마다 다른 스타일·빈 이름·목록 밖 주소·없는 샘플·엔진이 빠진 자료는 부팅을 막는다")
    void brokenFilesFailTheBoot() throws IOException {
        assertBroken(root -> ((tools.jackson.databind.node.ArrayNode) root.path("device").path("female")).remove(4), "device.female");
        assertBroken(root -> slot(root, "cloud", "male", 1).put("preset", "M1"), "cloud.male[1].preset=M1");
        assertBroken(root -> slot(root, "device", "female", 0).put("preset", "M1"), "device.female[0].preset=M1");
        assertBroken(root -> slot(root, "device", "male", 2).put("device_style", "M6"), "device.male[2].device_style=M6");
        assertBroken(root -> ((ObjectNode) slot(root, "device", "female", 3).path("name")).put("en", " "), "device.female[3].name");
        assertBroken(root -> slot(root, "device", "female", 0).put("sample_url", "/v2/public/reading/voice-samples/../voice-sets.json"),
                "device.female[0].sample_url");
        assertBroken(root -> slot(root, "device", "female", 0).put("sample_url", "https://example.test/supertonic-F1.mp3"),
                "device.female[0].sample_url");
        assertBroken(root -> root.remove("cloud"), "cloud");
        assertBroken(root -> slot(root, "cloud", "male", 0).put("device_style", "M1"), "M1 의 device_style 이 엔진마다 다르다");
        assertThatThrownBy(() -> VoiceSetCatalog.parse(realFile(), file -> file.equals("supertonic-M2.mp3") ? null : new byte[] {1}))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("supertonic-M2.mp3");
        assertThat(VoiceSetCatalog.parse(realFile(), ANY_SAMPLE).set(Engine.DEVICE).female()).as("고치지 않은 자료는 통과한다").hasSize(5);
    }

    private interface Breakage {
        void apply(ObjectNode root);
    }

    private static void assertBroken(Breakage breakage, String problem) throws IOException {
        ObjectNode root = realFile();
        breakage.apply(root);
        assertThatThrownBy(() -> VoiceSetCatalog.parse(root, ANY_SAMPLE))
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
