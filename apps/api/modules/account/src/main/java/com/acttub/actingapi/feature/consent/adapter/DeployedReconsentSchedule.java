package com.acttub.actingapi.feature.consent.adapter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.acttub.actingapi.feature.consent.app.ReconsentSchedule;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

/**
 * manifest 의 {@code reconsentFrom}(DB 에 둘 열이 없다). 처음 부를 때 한 번 읽어 둔다 — 게이트가 요청마다 문서
 * 종류 수만큼 묻는다.
 *
 * <p>읽어 둬도 되는 까닭: 서버는 jar 안의 파일을 쓰고, {@code CONSENT_DOCS_DIR}(바깥 폴더)는 로컬과 배포 가드만 쓴다.
 * 바깥 파일이 실행 중에 바뀌어도 새 판 발행은 기동 때만 일어나므로({@code ConsentDocumentPublisher}), 일정도 기동 때
 * 것을 따르는 편이 발행과 맞는다.
 *
 * <p>못 읽으면 그 요청을 실패시키고 아무것도 두지 않는다 — 다음 요청이 다시 읽는다.
 *
 * <p>{@code consent.reconsent-schedule.disabled=true}(테스트 전용)이면 일정이 없는 것으로 본다. 통합 테스트가 판 이름(v2 등)을
 * 임의의 새 판으로 쓰기 때문에 실제 manifest 의 terms 일정과 겹칠 수 있다.
 */
@Component
class DeployedReconsentSchedule implements ReconsentSchedule {
    private record Item(String type, String version, String locale, String reconsentFrom) {
    }

    private record Version(String type, String version) {
    }

    private final ObjectMapper mapper;
    private final ResourceLoader resources;
    private final String configuredDir;
    private final boolean disabled;
    /** 읽기 전에는 {@code null}. 두 요청이 처음에 함께 읽어도 결과가 같아 잠그지 않는다. */
    private volatile Map<Version, Instant> schedule;

    DeployedReconsentSchedule(
            ObjectMapper mapper,
            ResourceLoader resources,
            @Value("${CONSENT_DOCS_DIR:}") String configuredDir,
            @Value("${consent.reconsent-schedule.disabled:false}") boolean disabled) {
        this.disabled = disabled;
        this.mapper = mapper.rebuild().configure(
                tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false).build();
        this.resources = resources;
        this.configuredDir = configuredDir;
    }

    @Override
    public Instant reconsentFrom(String type, String version) {
        if (disabled) {
            return null;
        }
        Map<Version, Instant> loaded = schedule;
        if (loaded == null) {
            loaded = read();
            schedule = loaded;
        }
        return loaded.get(new Version(type, version));
    }

    private Map<Version, Instant> read() {
        Resource manifest = configuredDir != null && !configuredDir.isBlank()
                ? new FileSystemResource(Path.of(configuredDir).resolve("manifest.json"))
                : resources.getResource("classpath:consent-docs/manifest.json");
        List<Item> items;
        try (var in = manifest.getInputStream()) {
            items = mapper.readValue(in, new TypeReference<>() { });
        } catch (IOException unreadable) {
            // 일정을 못 읽으면 미루지 않는다 — 재동의를 빠뜨리는 쪽이 더 나쁘다.
            throw new UncheckedIOException("consent manifest is unreadable", unreadable);
        } catch (JacksonException malformed) {
            throw new UncheckedIOException("consent manifest is unreadable", new IOException(malformed));
        }
        // 같은 판의 번역본도 일정을 적는다. 앞의 항목(정본)이 정한다.
        Map<Version, Instant> loaded = new HashMap<>();
        for (Item item : items) {
            if (item.reconsentFrom() != null && !item.reconsentFrom().isBlank()) {
                loaded.putIfAbsent(
                        new Version(item.type(), item.version()),
                        OffsetDateTime.parse(item.reconsentFrom()).toInstant());
            }
        }
        return Map.copyOf(loaded);
    }
}
