package com.acttub.actingapi.reading.reading.adapter.web;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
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

import com.acttub.actingapi.reading.reading.adapter.web.VoiceDtos.VoiceName;
import com.acttub.actingapi.reading.reading.adapter.web.VoiceDtos.VoiceSet;
import com.acttub.actingapi.reading.reading.adapter.web.VoiceDtos.VoiceSlot;
import com.acttub.actingapi.reading.reading.app.CloudVoiceService.Engine;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
class VoiceSetCatalog {
    static final String SAMPLE_PATH = "/v2/public/reading/voice-samples/";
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

    private final Map<Engine, VoiceSet> sets;
    private final Map<String, Sample> samples;

    @Autowired
    VoiceSetCatalog(ObjectMapper mapper) {
        VoiceSetCatalog parsed = read(mapper);
        this.sets = parsed.sets;
        this.samples = parsed.samples;
    }

    private VoiceSetCatalog(Map<Engine, VoiceSet> sets, Map<String, Sample> samples) {
        this.sets = sets;
        this.samples = samples;
    }

    VoiceSet set(Engine engine) {
        return sets.get(engine);
    }

    Sample sample(String file) {
        return samples.get(file);
    }

    private static VoiceSetCatalog read(ObjectMapper mapper) {
        try (InputStream input = new ClassPathResource(RESOURCE).getInputStream()) {
            return parse(mapper.readTree(input), VoiceSetCatalog::classpathSample);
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

    static VoiceSetCatalog parse(JsonNode root, Function<String, byte[]> readSample) {
        if (!root.isObject() || root.size() != Engine.values().length) {
            throw invalid("엔진은 cloud·device 둘이어야 한다");
        }
        Map<Engine, VoiceSet> sets = new EnumMap<>(Engine.class);
        Map<String, Sample> samples = new HashMap<>();
        for (Engine engine : Engine.values()) {
            String name = engine.name().toLowerCase(Locale.ROOT);
            JsonNode set = root.path(name);
            if (!set.isObject()) throw invalid(name + " 가 없다");
            sets.put(engine, new VoiceSet(name,
                    slots(name + ".female", set.path("female"), FEMALE, samples, readSample),
                    slots(name + ".male", set.path("male"), MALE, samples, readSample)));
        }
        Map<String, String> deviceStyles = new HashMap<>();
        for (VoiceSet set : sets.values()) {
            for (VoiceSlot slot : Stream.concat(set.female().stream(), set.male().stream()).toList()) {
                String other = deviceStyles.putIfAbsent(slot.preset(), slot.deviceStyle());
                if (other != null && !other.equals(slot.deviceStyle())) {
                    throw invalid(slot.preset() + " 의 device_style 이 엔진마다 다르다(" + other + "·" + slot.deviceStyle() + ")");
                }
            }
        }
        return new VoiceSetCatalog(Map.copyOf(sets), Map.copyOf(samples));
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
