package com.acttub.actingapi.reading.reading;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.platform.json.LenientJson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 활성 예시를 읽어 대본으로 풀고, 복사할 때는 같은 계정의 저장과 순서를 맞춘다. */
@Service
class ReadingExamples {
    private static final Logger log = LoggerFactory.getLogger(ReadingExamples.class);

    private final ReadingExampleJpaRepository examples;
    private final ScriptJpaRepository scripts;
    private final TransactionTemplate transaction;
    private final ObjectMapper mapper;

    private final AccountRowLock accountRows;

    ReadingExamples(ReadingExampleJpaRepository examples, ScriptJpaRepository scripts,
            PlatformTransactionManager transactionManager, ObjectMapper mapper,
            AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.examples = examples;
        this.scripts = scripts;
        this.transaction = new TransactionTemplate(transactionManager);
        this.mapper = mapper;
    }

    List<ReadingExample> listActive() {
        return examples.active().stream().map(this::example).toList();
    }

    List<ReadingExample> listActive(String language) {
        return examples.active(language).stream().map(this::example).toList();
    }

    ReadingExample findActive(String id) {
        return examples.findActive(id).map(this::example).orElse(null);
    }

    UUID sameText(UUID userId, String rawHash) {
        List<UUID> oldest = scripts.sameText(userId, rawHash, Limit.of(1));
        return oldest.isEmpty() ? null : oldest.getFirst();
    }

    String rawHash(UUID userId, UUID scriptId) {
        return scripts.rawHash(userId, scriptId).orElse(null);
    }

    <T> T withOwnerLock(UUID userId, Supplier<T> work) {
        return transaction.execute(status -> {
            // Scripts·탈퇴와 같은 순서로 users 행을 먼저 잡는다. 활성 여부는 대본 저장이 본다.
            accountRows.lockRow(userId);
            return work.get();
        });
    }

    private ReadingExample example(ReadingExampleEntity row) {
        JsonNode draft;
        try {
            draft = mapper.readTree(row.draft);
        } catch (JacksonException e) {
            throw new IllegalStateException("reading_examples.draft is not JSON: " + row.id, e);
        }
        List<String> characters = new ArrayList<>();
        draft.path("characters").forEach(name -> characters.add(name.stringValue(null)));
        List<ReadingExample.Line> lines = new ArrayList<>();
        draft.path("lines").forEach(line -> lines.add(new ReadingExample.Line(
                line.path("kind").stringValue(null),
                line.path("character").isIntegralNumber() ? LenientJson.intValue(line.path("character")) : null,
                line.path("text").stringValue(null))));
        return new ReadingExample(row.id, row.title, row.summary, row.rawText, characters, lines, audio(row));
    }

    /** 깨진 audio 칸은 음성이 없는 것으로 다룬다 — 목록·복사까지 막지 않고, 앱은 예전처럼 모델로 읽는다. */
    private ReadingExampleAudio audio(ReadingExampleEntity row) {
        try {
            return ReadingExampleAudioJson.parse(mapper, row.audio);
        } catch (IllegalArgumentException e) {
            log.warn("reading_examples.audio is malformed: id={}", row.id, e);
            return null;
        }
    }
}
