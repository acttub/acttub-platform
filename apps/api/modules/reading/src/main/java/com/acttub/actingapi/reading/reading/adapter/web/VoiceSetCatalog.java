package com.acttub.actingapi.reading.reading.adapter.web;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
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

import com.acttub.actingapi.reading.reading.adapter.web.VoiceDtos.VoiceName;
import com.acttub.actingapi.reading.reading.adapter.web.VoiceDtos.VoiceSet;
import com.acttub.actingapi.reading.reading.adapter.web.VoiceDtos.VoiceSlot;
import com.acttub.actingapi.reading.reading.app.CloudVoiceService.Engine;
import com.acttub.actingapi.reading.reading.app.GeminiVoiceEngine;
import com.acttub.actingapi.reading.reading.app.S3ProVoiceEngine;
import com.acttub.actingapi.reading.reading.app.VoiceEngine;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 목소리 목록(reading.cast 「목소리 목록」, cloud-voice.md). voice-sets.json 에는 고품질 엔진마다 목록 하나({@code gemini}·
 * {@code s3-pro})와 기기 목록({@code device})이 있다. 기동 때 셋 다 검사하고, 고품질({@link Engine#CLOUD})로는 이 서버의 엔진
 * 목록을 준다. 응답의 {@code engine} 값은 목록 이름이 아니라 {@code cloud}·{@code device} 다.
 */
@Component
class VoiceSetCatalog {
    static final String SAMPLE_PATH = "/v2/public/reading/voice-samples/";
    private static final String DEVICE = "device";
    private static final List<String> LISTS = List.of(GeminiVoiceEngine.ID, S3ProVoiceEngine.ID, DEVICE);
    private static final String RESOURCE = "reading/voice-sets.json";
    private static final String SAMPLE_FOLDER = "reading/voice-samples/";
    private static final List<String> FEMALE = List.of("F1", "F2", "F3", "F4", "F5");
    private static final List<String> MALE = List.of("M1", "M2", "M3", "M4", "M5");
    private static final Set<String> DEVICE_STYLES = Set.of("F1", "F2", "F3", "F4", "F5", "M1", "M2", "M3", "M4", "M5");
    private static final Pattern SAMPLE_FILE = Pattern.compile("[A-Za-z0-9-]+\\.(m4a|mp3)");
    private static final MediaType AUDIO_MP4 = MediaType.parseMediaType("audio/mp4");
    private static final MediaType AUDIO_MPEG = MediaType.parseMediaType("audio/mpeg");

    record Sample(ByteArrayResource body, MediaType type) {
    }

    private final VoiceSet cloud;
    private final VoiceSet device;
    private final Map<String, Sample> samples;

    @Autowired
    VoiceSetCatalog(ObjectMapper mapper, VoiceEngine engine) {
        this(mapper, engine.id());
    }

    /** @param cloudList 고품질로 줄 목록 — 이 서버 엔진의 {@link VoiceEngine#id()} */
    VoiceSetCatalog(ObjectMapper mapper, String cloudList) {
        this(read(mapper, cloudList));
    }

    private VoiceSetCatalog(VoiceSetCatalog parsed) {
        this(parsed.cloud, parsed.device, parsed.samples);
    }

    private VoiceSetCatalog(VoiceSet cloud, VoiceSet device, Map<String, Sample> samples) {
        this.cloud = cloud;
        this.device = device;
        this.samples = samples;
    }

    VoiceSet set(Engine engine) {
        return engine == Engine.CLOUD ? cloud : device;
    }

    Sample sample(String file) {
        return samples.get(file);
    }

    private static VoiceSetCatalog read(ObjectMapper mapper, String cloudList) {
        try (InputStream input = new ClassPathResource(RESOURCE).getInputStream()) {
            return parse(mapper.readTree(input), VoiceSetCatalog::classpathSample, cloudList);
        } catch (IOException | JacksonException error) {
            throw new IllegalStateException("cannot load " + RESOURCE, error);
        }
    }

    private static byte[] classpathSample(String file) {
        ClassPathResource resource = new ClassPathResource(SAMPLE_FOLDER + file);
        if (!resource.exists()) return null;
        try (InputStream input = resource.getInputStream()) {
            return input.readAllBytes();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    static VoiceSetCatalog parse(JsonNode root, Function<String, byte[]> readSample, String cloudList) {
        if (!root.isObject() || root.size() != LISTS.size()) {
            throw invalid("목록은 " + String.join("·", LISTS) + " 셋이어야 한다");
        }
        if (DEVICE.equals(cloudList) || !LISTS.contains(cloudList)) throw invalid("엔진 " + cloudList + " 의 고품질 목록이 없다");
        Map<String, VoiceSet> sets = new HashMap<>();
        Map<String, Sample> samples = new HashMap<>();
        for (String list : LISTS) {
            JsonNode set = root.path(list);
            if (!set.isObject()) throw invalid(list + " 가 없다");
            String engine = (DEVICE.equals(list) ? Engine.DEVICE : Engine.CLOUD).name().toLowerCase(Locale.ROOT);
            sets.put(list, new VoiceSet(engine,
                    slots(list + ".female", set.path("female"), FEMALE, samples, readSample),
                    slots(list + ".male", set.path("male"), MALE, samples, readSample)));
        }
        Map<String, String> deviceStyles = new HashMap<>();
        for (String list : LISTS) {
            VoiceSet set = sets.get(list);
            for (VoiceSlot slot : Stream.concat(set.female().stream(), set.male().stream()).toList()) {
                String other = deviceStyles.putIfAbsent(slot.preset(), slot.deviceStyle());
                if (other != null && !other.equals(slot.deviceStyle())) {
                    throw invalid(slot.preset() + " 의 device_style 이 목록마다 다르다(" + other + "·" + slot.deviceStyle() + ")");
                }
            }
        }
        return new VoiceSetCatalog(sets.get(cloudList), sets.get(DEVICE), Map.copyOf(samples));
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
            if (!samples.containsKey(file.group())) {
                byte[] bytes = readSample.apply(file.group());
                if (bytes == null || bytes.length == 0) throw invalid(at + ": 샘플 파일이 없다 " + SAMPLE_FOLDER + file.group());
                samples.put(file.group(), new Sample(new ByteArrayResource(bytes), "m4a".equals(file.group(1)) ? AUDIO_MP4 : AUDIO_MPEG));
            }
            String style = text(slot, "device_style");
            if (!DEVICE_STYLES.contains(style)) throw invalid(at + ".device_style=" + style);
            slots.add(new VoiceSlot(preset, new VoiceName(ko, en), url, style));
        }
        return List.copyOf(slots);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.stringValue() : "";
    }

    private static IllegalStateException invalid(String problem) {
        return new IllegalStateException("invalid " + RESOURCE + ": " + problem);
    }
}
