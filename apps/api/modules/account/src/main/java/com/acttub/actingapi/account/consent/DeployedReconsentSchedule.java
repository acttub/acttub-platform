package com.acttub.actingapi.account.consent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * manifest 의 {@code reconsentFrom}(DB 에 둘 열이 없다). 서버가 켜질 때 한 번 읽어 둔다 — 게이트가 요청마다 문서
 * 종류 수만큼 묻는다. 요청 중에 읽지 않는 까닭은 배포 직후 몰린 첫 요청들이 jar 락에서 서로를 기다려 API 전체가 멈춘 적이
 * 있어서다(SOMA-1312).
 *
 * <p>읽어 둬도 되는 까닭: 서버는 jar 안의 파일을 쓰고, {@code CONSENT_DOCS_DIR}(바깥 폴더)는 로컬과 배포 가드만 쓴다.
 * 바깥 파일이 실행 중에 바뀌어도 새 판 발행은 기동 때만 일어나므로({@code ConsentDocumentPublisher}), 일정도 기동 때
 * 것을 따르는 편이 발행과 맞는다.
 *
 * <p>못 읽으면 서버가 뜨지 않는다. 일정이 빈 채로 뜨면 재동의가 발행 시각으로 앞당겨진다. 배포가 멈추고 옛 컨테이너가 계속
 * 받는 편이 낫다.
 *
 * <p>{@code consent.reconsent-schedule.disabled=true}(테스트 전용)이면 일정이 없는 것으로 본다. 통합 테스트가 판 이름(v2 등)을
 * 임의의 새 판으로 쓰기 때문에 실제 manifest 의 terms 일정과 겹칠 수 있다.
 */
@Component
class DeployedReconsentSchedule {
    @JsonNaming(PropertyNamingStrategies.LowerCamelCaseStrategy.class)
    private record Item(String type, String version, String locale, String reconsentFrom) {
    }

    private record Version(String type, String version) {
    }

    private final Map<Version, Instant> schedule;

    DeployedReconsentSchedule(
            ObjectMapper mapper,
            ResourceLoader resources,
            @Value("${CONSENT_DOCS_DIR:}") String configuredDir,
            @Value("${consent.reconsent-schedule.disabled:false}") boolean disabled) {
        this.schedule = disabled ? Map.of() : read(mapper, resources, configuredDir);
    }

    Instant reconsentFrom(String type, String version) {
        return schedule.get(new Version(type, version));
    }

    private static Map<Version, Instant> read(ObjectMapper mapper, ResourceLoader resources, String configuredDir) {
        Resource manifest = configuredDir != null && !configuredDir.isBlank()
                ? new FileSystemResource(Path.of(configuredDir).resolve("manifest.json"))
                : resources.getResource("classpath:consent-docs/manifest.json");
        List<Item> items;
        try (var in = manifest.getInputStream()) {
            items = mapper.rebuild().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false).build()
                    .readValue(in, new TypeReference<>() { });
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
