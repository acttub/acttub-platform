package com.acttub.actingapi.reading.reading;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.acttub.actingapi.platform.resource.AppResources;
import com.acttub.actingapi.reading.reading.VoiceDtos.VoiceName;
import com.acttub.actingapi.reading.reading.VoiceDtos.VoiceSet;
import com.acttub.actingapi.reading.reading.VoiceDtos.VoiceSlot;
import com.acttub.actingapi.reading.reading.CloudVoiceService.Engine;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 목소리 목록(reading.cast 「목소리 목록」, cloud-voice.md). voice-sets.json 에 {@link Engine} 마다 목록이 하나씩 있다. 기동 때 모두
 * 검사한다.
 */
@Component
class VoiceSetCatalog {
    static final String SAMPLE_PATH = "/v2/public/reading/voice-samples/";
    private static final String RESOURCE = "/reading/voice-sets.json";
    private static final String SAMPLE_FOLDER = "/reading/voice-samples/";
    /**
     * 목록에 없어도 주는 샘플. 1.2.0·1.2.1 앱은 상태 응답의 목록이 없을 때 앱에 넣어 둔 목록으로 이 주소를 부른다. 그 버전을 쓰는 사람이
     * 없어지면 파일과 함께 지운다.
     */
    static final List<String> OLD_APP_SAMPLES = Stream.of("aoede", "leda", "kore", "zephyr", "callirrhoe", "enceladus", "puck", "orus",
            "charon", "fenrir").map(name -> "gemini-" + name + ".m4a").toList();
    private static final List<String> FEMALE = List.of("F1", "F2", "F3", "F4", "F5");
    private static final List<String> MALE = List.of("M1", "M2", "M3", "M4", "M5");
    private static final Set<String> DEVICE_STYLES = Set.of("F1", "F2", "F3", "F4", "F5", "M1", "M2", "M3", "M4", "M5");
    private static final Pattern SAMPLE_FILE = Pattern.compile("[A-Za-z0-9-]+\\.mp3");
    private static final MediaType AUDIO_MP4 = MediaType.parseMediaType("audio/mp4");
    private static final MediaType AUDIO_MPEG = MediaType.parseMediaType("audio/mpeg");

    record Sample(ByteArrayResource body, MediaType type) {
    }

    private final Map<Engine, VoiceSet> sets;
    private final Map<String, Sample> samples;

    @Autowired
    VoiceSetCatalog(ObjectMapper mapper) {
        this(read(mapper), VoiceSetCatalog::sampleBytes);
    }

    VoiceSetCatalog(JsonNode root, Function<String, byte[]> readSample) {
        if (!root.isObject() || root.size() != Engine.values().length) {
            throw invalid("목록은 " + String.join("·", Stream.of(Engine.values()).map(VoiceSetCatalog::listName).toList()) + " 둘이어야 한다");
        }
        Map<Engine, VoiceSet> sets = new EnumMap<>(Engine.class);
        Map<String, Sample> samples = new HashMap<>();
        for (Engine engine : Engine.values()) {
            String list = listName(engine);
            JsonNode set = root.path(list);
            if (!set.isObject()) throw invalid(list + " 가 없다");
            sets.put(engine, new VoiceSet(list,
                    slots(list + ".female", set.path("female"), FEMALE, samples, readSample),
                    slots(list + ".male", set.path("male"), MALE, samples, readSample)));
        }
        Map<String, String> deviceStyles = new HashMap<>();
        for (VoiceSet set : sets.values()) {
            for (VoiceSlot slot : Stream.concat(set.female().stream(), set.male().stream()).toList()) {
                String other = deviceStyles.putIfAbsent(slot.preset(), slot.deviceStyle());
                if (other != null && !other.equals(slot.deviceStyle())) {
                    throw invalid(slot.preset() + " 의 device_style 이 목록마다 다르다(" + other + "·" + slot.deviceStyle() + ")");
                }
            }
        }
        for (String file : OLD_APP_SAMPLES) addSample("옛 앱 샘플", file, samples, readSample);
        this.sets = sets;
        this.samples = samples;
    }

    VoiceSet set(Engine engine) {
        return sets.get(engine);
    }

    Sample sample(String file) {
        return samples.get(file);
    }

    private static JsonNode read(ObjectMapper mapper) {
        try {
            return mapper.readTree(AppResources.open(RESOURCE));
        } catch (JacksonException error) {
            throw new IllegalStateException("cannot load " + RESOURCE, error);
        }
    }

    /** 자료의 목록 이름이자 응답의 {@code engine} 값. */
    private static String listName(Engine engine) {
        return engine.name().toLowerCase(Locale.ROOT);
    }

    private static byte[] sampleBytes(String file) {
        String path = SAMPLE_FOLDER + file;
        return AppResources.exists(path) ? AppResources.bytes(path) : null;
    }

    private static List<VoiceSlot> slots(String where, JsonNode array, List<String> presets, Map<String, Sample> samples,
            Function<String, byte[]> readSample) {
        if (!array.isArray() || array.size() != presets.size()) {
            throw invalid(where + " 는 자리 " + presets.size() + "개여야 한다");
        }
        List<VoiceSlot> slots = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < array.size(); i++) {
            JsonNode slot = array.get(i);
            String at = where + "[" + i + "]";
            String preset = text(slot, "preset");
            if (!presets.contains(preset) || !seen.add(preset)) throw invalid(at + ".preset=" + preset);
            String ko = text(slot.path("name"), "ko");
            String en = text(slot.path("name"), "en");
            if (ko.isBlank() || en.isBlank()) throw invalid(at + ".name 의 ko·en 이 비었다");
            String url = text(slot, "sample_url");
            Matcher file = SAMPLE_FILE.matcher(url.startsWith(SAMPLE_PATH) ? url.substring(SAMPLE_PATH.length()) : "");
            if (!file.matches()) throw invalid(at + ".sample_url=" + url);
            addSample(at, file.group(), samples, readSample);
            String style = text(slot, "device_style");
            if (!DEVICE_STYLES.contains(style)) throw invalid(at + ".device_style=" + style);
            slots.add(new VoiceSlot(preset, new VoiceName(ko, en), url, style));
        }
        return List.copyOf(slots);
    }

    private static void addSample(String at, String file, Map<String, Sample> samples, Function<String, byte[]> readSample) {
        if (samples.containsKey(file)) return;
        byte[] bytes = readSample.apply(file);
        if (bytes == null || bytes.length == 0) throw invalid(at + ": 샘플 파일이 없다 " + SAMPLE_FOLDER + file);
        samples.put(file, new Sample(new ByteArrayResource(bytes), file.endsWith(".m4a") ? AUDIO_MP4 : AUDIO_MPEG));
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.stringValue() : "";
    }

    private static IllegalStateException invalid(String problem) {
        return new IllegalStateException("invalid " + RESOURCE + ": " + problem);
    }
}
