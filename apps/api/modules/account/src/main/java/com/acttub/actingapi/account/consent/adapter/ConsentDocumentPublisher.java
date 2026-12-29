package com.acttub.actingapi.account.consent.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.acttub.actingapi.account.consent.adapter.db.ConsentDocumentJpaRepository;
import com.acttub.actingapi.account.consent.domain.ConsentLocale;
import com.acttub.actingapi.account.consent.schema.ConsentDocumentEntity;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.schema.ConsentType;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.exc.InvalidFormatException;
import org.postgresql.util.PSQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

/**
 * 기동할 때 manifest 에 적힌 동의 문서를 DB 에 올린다.
 *
 * <p><b>어느 하위 어댑터에도 속하지 않아 층의 루트에 둔다</b> — 파일에서 읽어 DB 에 넣는 일이
 * 한 몸이라 {@code resource} 도 {@code db} 도 아니고, 그 사이의 판정(같은 판인데 내용이 다르면
 * 경고만 남긴다)도 그 일의 일부다. 배선이 아닌데 루트에 있는 첫 파일이며, 루트를 "여럿을
 * 조립하는 것"이 아니라 <b>"어느 하위에도 속하지 않는 것"</b>의 자리로 읽는다.
 *
 * <p>여기서 난 실패는 기동을 막지 않는다. 문서 시딩이 안 됐다고 앱이 뜨지 않으면 그 편이 더 나쁘다. manifest 자체를 못
 * 읽을 때만 {@link DeployedReconsentSchedule} 이 먼저 기동을 멈춘다.
 */
@Component
@Order(0) // 웜업이 게이트를 미리 지나며 문서 목록을 기억하기 전에 올린다.
public class ConsentDocumentPublisher implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ConsentDocumentPublisher.class);

    private final ConsentDocumentJpaRepository documents;
    private final ObjectMapper mapper;
    private final ResourceLoader resources;
    private final String configuredDir;
    private final FailureReporter failureReporter;

    public ConsentDocumentPublisher(
            ConsentDocumentJpaRepository documents,
            ObjectMapper mapper,
            ResourceLoader resources,
            @Value("${CONSENT_DOCS_DIR:}") String configuredDir,
            FailureReporter failureReporter) {
        this.documents = documents;
        this.mapper = mapper;
        this.resources = resources;
        this.configuredDir = configuredDir;
        this.failureReporter = failureReporter;
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    record Entry(
            String file,
            String type,
            String version,
            /** 문서가 쓰인 말. 없으면 정본(한국어)이다 (SOMA-544). */
            String locale,
            String title,
            /** 기존 회원 재동의 시작 시각(ISO-8601, 오프셋 포함). 발행에는 쓰지 않고 형식만 검증한다. */
            String reconsentFrom,
            @JsonDeserialize(using = StrictBooleanDeserializer.class) Boolean required) {

        String localeOrCanonical() {
            return locale == null || locale.isBlank() ? ConsentLocale.CANONICAL : locale;
        }
    }

    private record Validated(Entry entry, ConsentType type, String body) {
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            publish();
        } catch (Exception exception) {
            log.error("Consent document startup seed failed", exception);
            failureReporter.report(
                    exception,
                    new FailureContext("ConsentDocumentPublisher.seed"));
        }
    }

    public int publish() throws Exception {
        Resource manifest = resource("manifest.json");
        if (!manifest.exists()) {
            // 조용히 넘기지 않는다. manifest 는 jar 에 실리므로 없다는 것은 포장이나 `CONSENT_DOCS_DIR` 설정이
            // 틀렸다는 뜻이고, 그러면 새 판이 발행되지 않아 API 가 옛 판을 현재 판으로 돌려준다 — 새 수집이
            // 옛 동의로 켜질 수 있다.
            throw new java.io.FileNotFoundException("consent documents manifest is missing: " + manifest);
        }

        List<Entry> entries = mapper.readValue(manifest.getInputStream(), new TypeReference<>() { });
        List<Validated> all = new ArrayList<>();
        for (Entry entry : entries) {
            ConsentType type = Arrays.stream(ConsentType.values())
                    .filter(value -> value.dbValue().equals(entry.type()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "invalid consent type: " + entry.type()));
            if (entry.file() == null || entry.file().isBlank()
                    || entry.version() == null || entry.version().isBlank()
                    || entry.title() == null || entry.title().isBlank()
                    || entry.required() == null) {
                throw new IllegalArgumentException("invalid consent manifest entry");
            }
            if (!ConsentLocale.isSupported(entry.localeOrCanonical())) {
                throw new IllegalArgumentException("invalid consent locale: " + entry.locale());
            }
            if (entry.reconsentFrom() != null && !entry.reconsentFrom().isBlank()) {
                try {
                    java.time.OffsetDateTime.parse(entry.reconsentFrom());
                } catch (java.time.format.DateTimeParseException invalid) {
                    throw new IllegalArgumentException(
                            "invalid consent reconsentFrom: " + entry.reconsentFrom(), invalid);
                }
            }
            Resource body = resource(entry.file());
            if (!body.exists()) {
                throw new java.io.FileNotFoundException(entry.file());
            }
            all.add(new Validated(
                    entry,
                    type,
                    new String(body.getInputStream().readAllBytes(), StandardCharsets.UTF_8)));
        }

        int published = 0;
        for (Validated value : all) {
            Entry entry = value.entry();
            var existing = documents.findByTypeAndVersionAndLocale(
                    value.type(), entry.version(), entry.localeOrCanonical());
            if (existing.isPresent()) {
                ConsentDocumentEntity document = existing.get();
                // 같은 판의 제목·본문이 달라졌으면 덮어쓴다. 오탈자를 고치는 길이고 재동의는 없다 —
                // 뜻이 바뀌는 수정은 판을 올려야 하며 그 판단은 사람이 한다(account.consent). 번역본도 같다.
                if (!Objects.equals(document.getTitle(), entry.title())
                        || !Objects.equals(document.getBody(), value.body())) {
                    document.rewrite(entry.title(), value.body());
                    documents.saveAndFlush(document);
                    log.info(
                            "Consent document {}:{}:{} text was rewritten in place",
                            value.type().dbValue(),
                            entry.version(),
                            entry.localeOrCanonical());
                }
                // 필수 여부는 뜻이다. 같은 판에서 바꾸지 않는다.
                if (!Objects.equals(document.isRequired(), entry.required())) {
                    log.warn(
                            "Consent document {}:{}:{} differs in required; publish a new version",
                            value.type().dbValue(),
                            entry.version(),
                            entry.localeOrCanonical());
                }
                continue;
            }
            try {
                documents.saveAndFlush(new ConsentDocumentEntity(
                        UUID.randomUUID(),
                        value.type(),
                        entry.version(),
                        entry.localeOrCanonical(),
                        entry.title(),
                        value.body(),
                        entry.required()));
                published++;
            } catch (DataIntegrityViolationException exception) {
                if (!isUniqueRace(exception)) {
                    throw exception;
                }
            }
        }
        log.info("Published {} consent documents during startup", published);
        return published;
    }

    private Resource resource(String name) {
        if (configuredDir != null && !configuredDir.isBlank()) {
            return new FileSystemResource(Path.of(configuredDir).resolve(name));
        }
        return resources.getResource("classpath:consent-docs/" + name);
    }

    static boolean isUniqueRace(Throwable value) {
        for (Throwable cause = value; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException postgres
                    && postgres.getServerErrorMessage() != null
                    && "23505".equals(postgres.getSQLState())
                    && "uq_consent_documents_type_version".equals(
                            postgres.getServerErrorMessage().getConstraint())) {
                return true;
            }
        }
        return false;
    }

    public static final class StrictBooleanDeserializer extends ValueDeserializer<Boolean> {
        @Override
        public Boolean deserialize(JsonParser parser, DeserializationContext context) {
            if (parser.currentToken() == JsonToken.VALUE_TRUE) {
                return true;
            }
            if (parser.currentToken() == JsonToken.VALUE_FALSE) {
                return false;
            }
            Object input = parser.readValueAs(Object.class);
            throw InvalidFormatException.from(
                    parser,
                    "required must be a JSON boolean",
                    input,
                    Boolean.class);
        }
    }
}
