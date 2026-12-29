package com.acttub.actingapi.reading.reading.adapter.db;

import static com.acttub.actingapi.reading.reading.adapter.db.JoinedColumn.SEPARATOR;
import static com.acttub.actingapi.reading.reading.adapter.db.JoinedColumn.split;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountRowLock;
import com.acttub.actingapi.platform.persistence.NativeTuples;
import com.acttub.actingapi.platform.schema.ReadingSessionStatus;
import com.acttub.actingapi.platform.schema.ScriptLineKind;
import com.acttub.actingapi.platform.schema.ScriptSource;
import com.acttub.actingapi.reading.reading.app.ReadingRecordingCleanup;
import com.acttub.actingapi.reading.reading.app.script.ScriptFileCleanup;
import com.acttub.actingapi.reading.reading.app.script.ScriptRepository;
import com.acttub.actingapi.reading.reading.app.script.ScriptViews.CharacterView;
import com.acttub.actingapi.reading.reading.app.script.ScriptViews.LastSessionView;
import com.acttub.actingapi.reading.reading.app.script.ScriptViews.LineView;
import com.acttub.actingapi.reading.reading.app.script.ScriptViews.ScriptCardView;
import com.acttub.actingapi.reading.reading.app.script.ScriptViews.ScriptListView;
import com.acttub.actingapi.reading.reading.app.script.ScriptViews.ScriptView;
import com.acttub.actingapi.reading.reading.domain.ReadingLayout;
import com.acttub.actingapi.reading.reading.domain.VoiceAssignment;
import com.acttub.actingapi.reading.reading.domain.script.CharacterTraits;
import com.acttub.actingapi.reading.reading.domain.script.ScriptDraft;
import com.acttub.actingapi.reading.reading.domain.script.ScriptRules;
import com.acttub.actingapi.reading.reading.domain.script.ScriptText;
import com.acttub.actingapi.reading.reading.schema.ScriptCharacterEntity;
import com.acttub.actingapi.reading.reading.schema.ScriptEntity;
import com.acttub.actingapi.reading.reading.schema.ScriptLineEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.hibernate.Session;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 대본의 쓰기는 <b>탈퇴·이관과 같은 {@code users} 행을 {@code FOR UPDATE} 로 잡은 채</b> 한다
 * (apps/api/CONTRACT.md §6-8, specs/reading 「리딩 자료의 이관·삭제·탈퇴」). 그 행이 활성이 아니면 아무것도
 * 쓰지 않는다 — 게이트를 지난 뒤에 끝난 탈퇴·이관 뒤로 옛 계정에 대본이 생기지 않는다. 같은 회원의 등록이
 * 겹쳐도 여기서 줄을 서므로 개수 한도가 정확하다.
 *
 * <p>집계(대사 수·녹음 수·마지막 회차·상태 칩)는 컬럼을 두지 않고 조회할 때 센다. 문장은 Spring Data 저장소에 있고, HQL 로
 * 같은 문장을 낼 수 없는 여섯 자리(사람 행 잠금, 유일 제약 미루기, 회차 행만 잠그는 조인, jsonb 안쪽 고치기, 대본을 지울 때의
 * DELETE … RETURNING 둘)만 native SQL 이다. 대본 목록·상세는 요청이 많은 경로라 요청 하나가 보내는 문장의 수를 {@code ScriptRepositoryIT}
 * 가 지킨다(apps/api/CONTRACT.md §5-9).
 */
@Repository
class PostgresScriptRepository implements ScriptRepository {

    private final EntityManager entityManager;
    private final ScriptJpaRepository scriptRows;
    private final ScriptCharacterJpaRepository characterRows;
    private final ScriptLineJpaRepository lineRows;
    private final ReadingSessionJpaRepository sessionRows;
    private final ReadingRecordingJpaRepository recordingRows;
    private final LineMemorizationJpaRepository memorizationRows;
    private final ReadingSessionRatingJpaRepository ratingRows;
    private final TransactionTemplate transaction;
    private final ReadingRecordingCleanup cleanup;
    private final ScriptFileCleanup sources;

    private final AccountRowLock accountRows;

    PostgresScriptRepository(
            EntityManager entityManager,
            ScriptJpaRepository scriptRows,
            ScriptCharacterJpaRepository characterRows,
            ScriptLineJpaRepository lineRows,
            ReadingSessionJpaRepository sessionRows,
            ReadingRecordingJpaRepository recordingRows,
            LineMemorizationJpaRepository memorizationRows,
            ReadingSessionRatingJpaRepository ratingRows,
            PlatformTransactionManager transactionManager,
            ReadingRecordingCleanup cleanup,
            ScriptFileCleanup sources,
            AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.entityManager = entityManager;
        this.scriptRows = scriptRows;
        this.characterRows = characterRows;
        this.lineRows = lineRows;
        this.sessionRows = sessionRows;
        this.recordingRows = recordingRows;
        this.memorizationRows = memorizationRows;
        this.ratingRows = ratingRows;
        this.transaction = new TransactionTemplate(transactionManager);
        this.cleanup = cleanup;
        this.sources = sources;
    }

    /** 대본의 배역과 줄을 한 번에 몇 행씩 보내나. 한 행씩 보내면 수천 줄 대본이 DB 를 수천 번 오가고, 그동안 접수 요청이 기다린다. */
    private static final int INSERT_BATCH = 500;

    @Override
    public Creation create(UUID userId, UUID requestId, String fingerprint, ScriptDraft draft, int limit) {
        return transaction.execute(status -> {
            lockActive(userId);
            // 재전송은 개수 검사보다 먼저다 — 마지막 허용 대본의 재시도가 실패하지 않는다.
            var existing = scriptRows.byRequest(userId, requestId);
            if (existing.isPresent()) {
                boolean same = fingerprint.equals(existing.get().getRequestFingerprint());
                return same
                        ? new Creation(existing.get().getId(), false, Outcome.REPLAYED)
                        : new Creation(null, false, Outcome.FINGERPRINT_MISMATCH);
            }
            if (scriptRows.countOf(userId) >= limit) {
                return new Creation(null, false, Outcome.OVER_LIMIT);
            }
            entityManager.unwrap(Session.class).setJdbcBatchSize(INSERT_BATCH);
            UUID scriptId = UUID.randomUUID();
            entityManager.persist(new ScriptEntity(
                    scriptId, userId, draft.title(), draft.rawText(), ScriptText.hash(draft.rawText()), source(draft.source()),
                    requestId, fingerprint));
            List<UUID> characterIds = new ArrayList<>();
            for (int order = 0; order < draft.characterNames().size(); order++) {
                characterIds.add(UUID.randomUUID());
            }
            for (int order = 0; order < draft.characterNames().size(); order++) {
                CharacterTraits traits = draft.characterTraits().get(order);
                List<Integer> members = draft.characterMembers().get(order);
                entityManager.persist(new ScriptCharacterEntity(characterIds.get(order), scriptId, draft.characterNames().get(order), order, null,
                        traits.gender(), traits.ageBand(), members.isEmpty() ? null : members.stream().map(characterIds::get).toArray(UUID[]::new),
                        draft.unnamedCast()));
            }
            for (ScriptDraft.Line line : draft.lines()) {
                entityManager.persist(new ScriptLineEntity(
                        UUID.randomUUID(),
                        scriptId,
                        line.ordinal(),
                        kind(line.kind()),
                        line.characterIndex() == null ? null : characterIds.get(line.characterIndex()),
                        line.text(),
                        line.lang(),
                        line.speech()));
            }
            entityManager.flush();
            return new Creation(scriptId, true, Outcome.CREATED);
        });
    }

    @Override
    public ScriptView find(UUID userId, UUID scriptId) {
        ScriptJpaRepository.Overview row = scriptRows.overview(scriptId, userId, SEPARATOR).orElse(null);
        if (row == null) {
            return null;
        }
        List<LineView> lines = lines(scriptId);
        return new ScriptView(
                scriptId,
                row.getTitle(),
                row.getSource().dbValue(),
                characters(scriptId),
                lines,
                ReadingLayout.of(lines.stream()
                        .map(line -> new ReadingLayout.Line(line.id(), line.kind(), line.text()))
                        .toList()).scenes(),
                (int) row.getRecordingCount(),
                row.getOpenSessionId(),
                lastSession(row),
                row.getCreatedAt(),
                row.getUpdatedAt());
    }

    @Override
    public ScriptListView list(UUID userId, String query) {
        String pattern = query.isEmpty() ? null : "%" + escapeLike(query) + "%";
        List<ScriptCardView> cards = new ArrayList<>();
        for (ScriptJpaRepository.Card row : scriptRows.cards(userId, pattern, SEPARATOR)) {
            Instant lastPracticedAt = row.getLastPracticedAt();
            cards.add(new ScriptCardView(
                    row.getId(),
                    row.getTitle(),
                    split(row.getMyCharacterNames()),
                    (int) row.getDialogueCount(),
                    (int) row.getRecordingCount(),
                    lastPracticedAt,
                    lastPracticedAt == null ? row.getCreatedAt() : lastPracticedAt,
                    chip(Boolean.TRUE.equals(row.getHasOpenSession()), row.getLastStatus()),
                    row.getCreatedAt(),
                    row.getUpdatedAt()));
        }
        ScriptJpaRepository.Totals totals = scriptRows.totals(userId);
        return new ScriptListView(cards, (int) totals.getTotal(), (int) totals.getInProgress());
    }

    @Override
    public UpdateOutcome update(UUID userId, UUID scriptId, String title, List<CharacterPatch> characters) {
        return transaction.execute(status -> {
            lockActive(userId);
            if (scriptRows.lockOwned(scriptId, userId).isEmpty()) {
                return null;
            }
            Map<UUID, String> names = new LinkedHashMap<>();
            for (ScriptCharacterJpaRepository.Named row : characterRows.names(scriptId)) {
                names.put(row.getId(), row.getName());
            }
            Set<UUID> patched = new HashSet<>();
            for (CharacterPatch patch : characters) {
                if (!names.containsKey(patch.id()) || !patched.add(patch.id())) {
                    return UpdateOutcome.INVALID_CHARACTERS;
                }
                if (patch.name() != null) {
                    names.put(patch.id(), patch.name());
                }
            }
            if (!ScriptRules.namesAllowed(names.values())) {
                return UpdateOutcome.INVALID_CHARACTERS;
            }
            // 두 배역의 이름을 맞바꾸면 문장 사이에서 잠시 겹친다 — 유일 제약을 커밋까지 미룬다. HQL 에 없는 문장이라 native SQL 이다.
            entityManager.createNativeQuery("SET CONSTRAINTS uq_script_characters_script_name DEFERRED").executeUpdate();
            for (CharacterPatch patch : characters) {
                characterRows.patch(patch.id(), scriptId, patch.name(), patch.voicePresetSet(), patch.voicePreset());
            }
            scriptRows.retitle(scriptId, title);
            return UpdateOutcome.UPDATED;
        });
    }

    @Override
    public LineEditOutcome editLine(UUID userId, UUID scriptId, UUID lineId, LinePatch patch) {
        return transaction.execute(status -> {
            lockActive(userId);
            if (scriptRows.lockOwned(scriptId, userId).isEmpty()) {
                return null;
            }
            ScriptLineJpaRepository.Locked line = lineRows.lock(lineId, scriptId).orElse(null);
            if (line == null) {
                return LineEditOutcome.LINE_NOT_FOUND;
            }
            String kind = patch.kind() == null ? line.getKind().dbValue() : patch.kind();
            boolean dialogue = ScriptLineKind.DIALOGUE.dbValue().equals(kind);
            UUID character;
            if (!dialogue) {
                if (patch.characterId() != null) {
                    return LineEditOutcome.INVALID_LINE;
                }
                character = null;
            } else {
                character = patch.characterId() != null ? patch.characterId() : line.getCharacterId();
                if (character == null || characterRows.inScript(character, scriptId).isEmpty()) {
                    return LineEditOutcome.INVALID_LINE;
                }
            }
            if (patch.text() != null && growsTooLong(scriptId, lineId, 0, ScriptRules.length(patch.text()), true)) {
                return LineEditOutcome.TOO_LONG;
            }
            if (!dialogue && line.getKind() == ScriptLineKind.DIALOGUE && !moveSessionsOff(scriptId, lineId, line.getOrdinal())) {
                return LineEditOutcome.EMPTY_RANGE;
            }
            lineRows.edit(lineId, kind(kind), character, patch.text());
            scriptRows.touch(scriptId);
            return LineEditOutcome.UPDATED;
        });
    }

    /**
     * 줄 {@code added}개와 글 {@code written}자를 더하면 대본이 한도를 넘는지. {@code replaces} 면 새 글이 {@code lineId} 줄의 글을
     * 대신한다. 대본 행을 잡은 뒤에 세므로 겹친 고치기가 함께 한도를 넘지 못한다.
     */
    private boolean growsTooLong(UUID scriptId, UUID lineId, int added, int written, boolean replaces) {
        ScriptLineJpaRepository.Size row = lineRows.size(scriptId, lineId);
        ScriptRules.Size now = new ScriptRules.Size(row.getLines(), row.getChars());
        return now.growsTooLong(new ScriptRules.Size(now.lines() + added, now.chars() + written - (replaces ? row.getOwn() : 0)));
    }

    @Override
    public LineRemoval deleteLine(UUID userId, UUID scriptId, UUID lineId, Instant now) {
        return transaction.execute(status -> {
            lockActive(userId);
            if (scriptRows.lockOwned(scriptId, userId).isEmpty()) {
                return null;
            }
            ScriptLineJpaRepository.Locked target = lineRows.lock(lineId, scriptId).orElse(null);
            if (target == null) {
                return new LineRemoval(LineEditOutcome.LINE_NOT_FOUND, null);
            }
            if (lineRows.countOthers(scriptId, lineId) == 0) {
                return new LineRemoval(LineEditOutcome.INVALID_LINE, null);
            }
            if (!moveSessionsOff(scriptId, lineId, target.getOrdinal())) {
                return new LineRemoval(LineEditOutcome.EMPTY_RANGE, null);
            }
            // jsonb 안쪽을 고치는 연산(배열 원소 거르기, 키 지우기)이라 native SQL 로 둔다(§5-9).
            entityManager.createNativeQuery("""
                    UPDATE reading_sessions
                    SET line_results=COALESCE((SELECT jsonb_agg(e) FROM jsonb_array_elements(line_results) e
                                               WHERE e->>'line_id'<>CAST(:lineId AS text)), '[]'::jsonb),
                        line_said=line_said-CAST(:lineId AS text)
                    WHERE script_id=:scriptId
                      AND (line_said->CAST(:lineId AS text) IS NOT NULL
                           OR line_results @> jsonb_build_array(jsonb_build_object('line_id',CAST(:lineId AS text))))
                    """)
                    .setParameter("scriptId", scriptId)
                    .setParameter("lineId", lineId)
                    .executeUpdate();
            // 녹음 행을 지우면서 객체 키를 같은 트랜잭션에서 장부에 남긴다(대본 지우기와 같다). 줄 행을 잡고 있어 그 줄의 새
            // 녹음이 들어오지 못하므로, 잠가 읽은 행이 지울 행의 전부다(§5-9).
            List<ReadingRecordingJpaRepository.Stored> stored = recordingRows.lockOfLine(lineId);
            List<String> objectKeys = stored.stream().map(ReadingRecordingJpaRepository.Stored::getObjectKey).toList();
            if (!stored.isEmpty()) {
                recordingRows.deleteAll(stored.stream().map(ReadingRecordingJpaRepository.Stored::getId).toList());
            }
            memorizationRows.deleteOfLine(lineId);
            lineRows.delete(lineId);
            scriptRows.touch(scriptId);
            return new LineRemoval(LineEditOutcome.UPDATED, objectKeys.isEmpty() ? null : cleanup.schedule(userId, objectKeys, now));
        });
    }

    /**
     * 이 줄을 구간 시작·끝·진행 위치로 가리키는 회차마다 그 자리를 구간 안에 남는 대사로 옮긴다. 회차의 구간 끝과 위치는 늘 대사라서,
     * 줄을 지울 때도 대사를 지문·장면으로 바꿀 때도 먼저 부른다. 위치가 늘 구간 안이라 옮길 자리는 이 줄의 바로 뒤 대사이고, 그것이
     * 구간 밖이면 바로 앞 대사다. 그래서 대사는 회차 수와 상관없이 한 번만 읽는다.
     *
     * @return 남는 대사가 없는 회차가 하나라도 있으면 {@code false} 이고 아무것도 옮기지 않는다
     */
    private boolean moveSessionsOff(UUID scriptId, UUID lineId, int ordinal) {
        // 회차 행만 잠그고(FOR UPDATE OF rs) 조인한 줄의 순번을 함께 읽는 문장이라 native SQL 로 둔다 — HQL 은 select 절에 칸이 나온
        // 표(줄)까지 잠근다(§5-9).
        List<Tuple> sessions = NativeTuples.list(entityManager.createNativeQuery("""
                SELECT s.ordinal AS start_ordinal,e.ordinal AS end_ordinal
                FROM reading_sessions rs
                JOIN script_lines s ON s.id=rs.start_line_id
                JOIN script_lines e ON e.id=rs.end_line_id
                WHERE rs.script_id=:scriptId
                  AND :lineId IN (rs.start_line_id,rs.end_line_id,rs.current_line_id)
                FOR UPDATE OF rs
                """, Tuple.class)
                .setParameter("scriptId", scriptId)
                .setParameter("lineId", lineId));
        if (sessions.isEmpty()) {
            return true;
        }
        List<ScriptLineJpaRepository.Numbered> neighbors = lineRows.dialoguesBeside(scriptId, ordinal);
        if (!sessions.stream().allMatch(session -> neighbors.stream().anyMatch(line ->
                line.getOrdinal() >= session.get("start_ordinal", Integer.class)
                        && line.getOrdinal() <= session.get("end_ordinal", Integer.class)))) {
            return false;
        }
        // 뒤 대사부터 옮긴다. 구간이 거기까지 닿지 않아 남은 회차가 앞 대사로 간다.
        for (ScriptLineJpaRepository.Numbered line : neighbors) {
            sessionRows.repoint(scriptId, lineId, line.getId(), line.getOrdinal());
        }
        return true;
    }

    @Override
    public LineEditOutcome splitLine(UUID userId, UUID scriptId, UUID lineId, String first, String second) {
        return transaction.execute(status -> {
            lockActive(userId);
            if (scriptRows.lockOwned(scriptId, userId).isEmpty()) {
                return null;
            }
            ScriptLineJpaRepository.Locked line = lineRows.lock(lineId, scriptId).orElse(null);
            if (line == null) {
                return LineEditOutcome.LINE_NOT_FOUND;
            }
            if (growsTooLong(scriptId, lineId, 1, ScriptRules.length(first) + ScriptRules.length(second), true)) {
                return LineEditOutcome.TOO_LONG;
            }
            int ordinal = line.getOrdinal();
            ScriptLineKind kind = line.getKind();
            UUID characterId = line.getCharacterId();
            lineRows.shift(scriptId, ordinal);
            UUID secondId = UUID.randomUUID();
            lineRows.insert(secondId, scriptId, ordinal + 1, kind, characterId, second);
            lineRows.retext(lineId, first);
            // 구간이 그 줄로 끝나던 회차는 나눈 뒤 조각까지 품는다 — 구간에 있던 글이 빠지지 않게.
            sessionRows.extendEnd(scriptId, lineId, secondId);
            scriptRows.touch(scriptId);
            return LineEditOutcome.UPDATED;
        });
    }

    @Override
    public LineEditOutcome insertLineAfter(UUID userId, UUID scriptId, UUID lineId, String kind, UUID characterId, String text) {
        return transaction.execute(status -> {
            lockActive(userId);
            if (scriptRows.lockOwned(scriptId, userId).isEmpty()) {
                return null;
            }
            ScriptLineJpaRepository.Locked target = lineRows.lock(lineId, scriptId).orElse(null);
            if (target == null) {
                return LineEditOutcome.LINE_NOT_FOUND;
            }
            boolean dialogue = ScriptLineKind.DIALOGUE.dbValue().equals(kind);
            if (!dialogue && characterId != null) {
                return LineEditOutcome.INVALID_LINE;
            }
            if (dialogue && (characterId == null || characterRows.inScript(characterId, scriptId).isEmpty())) {
                return LineEditOutcome.INVALID_LINE;
            }
            if (growsTooLong(scriptId, lineId, 1, ScriptRules.length(text), false)) {
                return LineEditOutcome.TOO_LONG;
            }
            int ordinal = target.getOrdinal();
            lineRows.shift(scriptId, ordinal);
            lineRows.insert(UUID.randomUUID(), scriptId, ordinal + 1, kind(kind), characterId, text);
            scriptRows.touch(scriptId);
            return LineEditOutcome.UPDATED;
        });
    }

    @Override
    public List<UUID> delete(UUID userId, UUID scriptId, Instant now) {
        return transaction.execute(status -> {
            if (!accountRows.lockActive(userId) || scriptRows.lockOwned(scriptId, userId).isEmpty()) {
                return null;
            }
            // 녹음 행을 지우면서 객체 키를 같은 트랜잭션에서 장부에 남긴다 — 커밋 뒤 저장소가 실패해도 키를 잃지 않는다.
            // 대본 행의 잠금은 그 대본 회차의 새 녹음을 막지 못한다(녹음 올리기는 회차 행을 잡는다). 읽고 나서 지우는 두 문장으로
            // 나누면 사이에 들어온 녹음의 키를 놓치므로 DELETE … RETURNING 한 문장을 native SQL 로 둔다(§5-9).
            List<String> objectKeys = NativeTuples.list(entityManager.createNativeQuery("""
                    WITH removed AS (
                        DELETE FROM reading_recordings r
                        USING reading_sessions rs
                        WHERE rs.id=r.reading_session_id
                          AND rs.script_id=:scriptId
                        RETURNING r.object_key
                    )
                    SELECT object_key FROM removed
                    """, Tuple.class)
                    .setParameter("scriptId", scriptId)).stream()
                    .map(row -> row.get("object_key", String.class))
                    .toList();
            // 원본 파일도 대본과 같은 수명이다(reading.script 「원본 파일」). 같은 요청의 재전송이 이 대본에 원본 파일을 더 이을 수
            // 있어(대본 행의 잠금이 막지 못한다) 이것도 DELETE … RETURNING 한 문장으로 둔다.
            List<UUID> scheduled = new ArrayList<>();
            List<Tuple> removedSources = NativeTuples.list(entityManager.createNativeQuery("""
                    WITH removed AS (DELETE FROM script_uploads WHERE script_id=:scriptId RETURNING object_key,expires_at)
                    SELECT object_key,expires_at FROM removed
                    """, Tuple.class)
                    .setParameter("scriptId", scriptId));
            if (!removedSources.isEmpty()) {
                scheduled.add(sources.schedule(userId, removedSources.stream().map(row -> row.get("object_key", String.class)).toList(),
                        now, removedSources.stream().map(row -> row.get("expires_at", Instant.class)).max(Instant::compareTo).orElseThrow()));
            }
            memorizationRows.deleteOfScript(scriptId);
            // 회차 평가(V40)는 회차보다 먼저 지운다. 평가의 쓰기도 이 대본 행을 잡으므로 겹쳐도 남지 않는다.
            ratingRows.deleteOfScript(scriptId);
            sessionRows.deleteOfScript(scriptId);
            lineRows.deleteOfScript(scriptId);
            characterRows.deleteOfScript(scriptId);
            scriptRows.delete(scriptId);
            if (!objectKeys.isEmpty()) scheduled.add(cleanup.schedule(userId, objectKeys, now));
            return scheduled;
        });
    }

    /**
     * 탈퇴·이관과 같은 {@code users} 행을 잡고 활성인지 본다. {@code users} 는 {@code auth} 의 테이블이라 잠금은
     * {@code AccountRowLock} 이 잡는다. 이 확인은 쓰는 트랜잭션 안에 있어야 뜻이 있다.
     */
    private void lockActive(UUID userId) {
        boolean active = accountRows.lockActive(userId);
        if (!active) {
            throw new OwnerNotActive();
        }
    }

    private List<CharacterView> characters(UUID scriptId) {
        List<ScriptCharacterJpaRepository.Profile> rows = characterRows.profiles(scriptId);
        List<String> voices = VoiceAssignment.assign(rows.stream()
                .map(row -> new VoiceAssignment.Cast(row.getVoicePreset(), row.getGender())).toList());
        List<CharacterView> characters = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            ScriptCharacterJpaRepository.Profile row = rows.get(i);
            characters.add(new CharacterView(
                    row.getId(),
                    row.getName(),
                    row.getSortOrder(),
                    row.getVoicePreset(),
                    voices.get(i),
                    row.getGender() == null ? null : row.getGender().dbValue(),
                    row.getAgeBand() == null ? null : row.getAgeBand().dbValue(),
                    (int) row.getDialogueCount(),
                    row.getMemberIds() == null ? List.of() : List.of(row.getMemberIds()),
                    Boolean.TRUE.equals(row.getUnnamed())));
        }
        return characters;
    }

    /** 대사 번호는 저장하지 않고 순서에서 센다 — 대사 줄만, 1부터. */
    private List<LineView> lines(UUID scriptId) {
        List<LineView> lines = new ArrayList<>();
        int dialogueNo = 0;
        for (ScriptLineJpaRepository.Content row : lineRows.content(scriptId)) {
            boolean dialogue = row.kind() == ScriptLineKind.DIALOGUE;
            lines.add(new LineView(
                    row.id(),
                    row.ordinal(),
                    row.kind().dbValue(),
                    row.characterId(),
                    row.text(),
                    dialogue ? ++dialogueNo : null,
                    row.lang(),
                    row.speech()));
        }
        return lines;
    }

    private static LastSessionView lastSession(ScriptJpaRepository.Overview row) {
        if (row.getLastSessionId() == null) {
            return null;
        }
        return new LastSessionView(
                row.getLastSessionId(),
                row.getLastStatus().dbValue(),
                split(row.getMyCharacterIds()).stream().map(UUID::fromString).toList(),
                split(row.getMyCharacterNames()),
                row.getLastStartedAt(),
                row.getLastEndedAt());
    }

    /** 진행 중 회차가 하나라도 있으면 연습 중, 없고 마지막 회차가 완료면 연습 완료, 회차가 없으면 배역 선택. */
    private static String chip(boolean open, ReadingSessionStatus lastStatus) {
        if (open) {
            return "reading";
        }
        if (lastStatus == ReadingSessionStatus.COMPLETED) {
            return "completed";
        }
        return "no_cast";
    }


    /** {@code %}·{@code _}·{@code \} 를 글자 그대로 찾는다. */
    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static ScriptSource source(String value) {
        return ScriptSource.valueOf(value.toUpperCase(Locale.ROOT));
    }

    private static ScriptLineKind kind(String value) {
        return ScriptLineKind.valueOf(value.toUpperCase(Locale.ROOT));
    }
}
