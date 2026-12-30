package com.acttub.actingapi.reading.reading;

import static com.acttub.actingapi.reading.reading.JoinedColumn.SEPARATOR;
import static com.acttub.actingapi.reading.reading.JoinedColumn.split;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.platform.schema.ReadingSessionStatus;
import com.acttub.actingapi.platform.schema.ScriptLineKind;
import com.acttub.actingapi.platform.schema.ScriptSource;
import com.acttub.actingapi.reading.reading.ScriptViews.CharacterView;
import com.acttub.actingapi.reading.reading.ScriptViews.LastSessionView;
import com.acttub.actingapi.reading.reading.ScriptViews.LineView;
import com.acttub.actingapi.reading.reading.ScriptViews.ScriptCardView;
import com.acttub.actingapi.reading.reading.ScriptViews.ScriptListView;
import com.acttub.actingapi.reading.reading.ScriptViews.ScriptView;
import jakarta.persistence.EntityManager;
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
 * <p>등록은 EntityManager로 묶어 쓰므로 저장 실패도 Spring의 데이터 접근 예외로 변환하도록 {@code @Repository}를 둔다.
 * 집계는 조회할 때 한 문장에 계산한다. 목록·상세 요청마다 보내는 문장 수는 {@code ScriptRepositoryIT} 가 확인한다.
 */
@Repository
class Scripts {
    record Creation(UUID scriptId, boolean created, Outcome outcome) {
    }

    enum Outcome {
        CREATED,
        REPLAYED,
        FINGERPRINT_MISMATCH,
        OVER_LIMIT
    }

    record CharacterPatch(UUID id, String name, boolean voicePresetSet, String voicePreset) {
    }

    enum UpdateOutcome {
        UPDATED,
        /** 이 대본에 없는 배역 id, 같은 id 둘, 비거나 겹치는 이름. 프리셋 길이는 서비스가 먼저 거른다. */
        INVALID_CHARACTERS
    }

    record LinePatch(String kind, UUID characterId, String characterName, String text) {
    }

    enum LineEditOutcome {
        UPDATED,
        /** 이 대본에 없는 줄. */
        LINE_NOT_FOUND,
        /** 대사인데 배역이 없음, 이 대본에 없는 배역, 지문·장면에 배역. 지우기에서는 대본의 마지막 줄. */
        INVALID_LINE,
        INVALID_CHARACTERS,
        /** 지우면 대사가 하나도 남지 않는 회차 구간이 있다(그 줄 하나뿐인 구간). */
        EMPTY_RANGE,
        /** 고치면 대본이 한 편의 한도를 넘으면서 더 커진다({@link ScriptRules.Size#growsTooLong}). */
        TOO_LONG
    }

    record LineRemoval(LineEditOutcome outcome, UUID scheduled) {
    }

    static final class OwnerNotActive extends RuntimeException {
        public OwnerNotActive() {
            super("the script owner is not an active account");
        }
    }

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
    private final ScriptUploads uploads;

    private final AccountRowLock accountRows;

    Scripts(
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
            ScriptUploads uploads,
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
        this.uploads = uploads;
    }

    /** 대본의 배역과 줄을 한 번에 몇 행씩 보내나. 한 행씩 보내면 수천 줄 대본이 DB 를 수천 번 오가고, 그동안 접수 요청이 기다린다. */
    private static final int INSERT_BATCH = 500;

    Creation create(UUID userId, UUID requestId, String fingerprint, ScriptDraft draft, int limit) {
        return transaction.execute(status -> {
            lockActive(userId);
            // 재전송은 개수 검사보다 먼저다 — 마지막 허용 대본의 재시도가 실패하지 않는다.
            var existing = scriptRows.byRequest(userId, requestId);
            if (existing.isPresent()) {
                boolean same = fingerprint.equals(existing.get().requestFingerprint());
                return same
                        ? new Creation(existing.get().id(), false, Outcome.REPLAYED)
                        : new Creation(null, false, Outcome.FINGERPRINT_MISMATCH);
            }
            if (scriptRows.countOf(userId) >= limit) {
                return new Creation(null, false, Outcome.OVER_LIMIT);
            }
            // 이 트랜잭션의 등록만 묶어서 보낸다. 한 줄마다 별도 INSERT 문장을 실행하면 한도를 기다리는 시간도 늘어난다.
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

    ScriptView find(UUID userId, UUID scriptId) {
        ScriptJpaRepository.Overview row = scriptRows.overview(scriptId, userId, SEPARATOR).orElse(null);
        if (row == null) {
            return null;
        }
        List<LineView> lines = lines(scriptId);
        return new ScriptView(
                scriptId,
                row.title(),
                row.source().dbValue(),
                characters(scriptId),
                lines,
                ReadingLayout.of(lines.stream()
                        .map(line -> new ReadingLayout.Line(line.id(), line.kind(), line.text()))
                        .toList()).scenes(),
                (int) row.recordingCount(),
                row.openSessionId(),
                lastSession(row),
                row.createdAt(),
                row.updatedAt());
    }

    ScriptListView list(UUID userId, String query) {
        String pattern = query.isEmpty() ? null : "%" + escapeLike(query) + "%";
        List<ScriptCardView> cards = new ArrayList<>();
        for (ScriptJpaRepository.Card row : scriptRows.cards(userId, pattern, SEPARATOR)) {
            Instant lastPracticedAt = row.lastPracticedAt();
            cards.add(new ScriptCardView(
                    row.id(),
                    row.title(),
                    split(row.myCharacterNames()),
                    (int) row.dialogueCount(),
                    (int) row.recordingCount(),
                    lastPracticedAt,
                    lastPracticedAt == null ? row.createdAt() : lastPracticedAt,
                    chip(Boolean.TRUE.equals(row.hasOpenSession()), row.lastStatus()),
                    row.createdAt(),
                    row.updatedAt()));
        }
        ScriptJpaRepository.Totals totals = scriptRows.totals(userId);
        return new ScriptListView(cards, (int) totals.total(), (int) totals.inProgress());
    }

    UpdateOutcome update(UUID userId, UUID scriptId, String title, List<CharacterPatch> characters) {
        return transaction.execute(status -> {
            lockActive(userId);
            if (scriptRows.lockOwned(scriptId, userId).isEmpty()) {
                return null;
            }
            Map<UUID, String> names = new LinkedHashMap<>();
            for (ScriptCharacterJpaRepository.Named row : characterRows.names(scriptId)) {
                names.put(row.id(), row.name());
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
            characterRows.deferNames();
            for (CharacterPatch patch : characters) {
                characterRows.patch(patch.id(), scriptId, patch.name(), patch.voicePresetSet(), patch.voicePreset());
            }
            scriptRows.retitle(scriptId, title);
            return UpdateOutcome.UPDATED;
        });
    }

    LineEditOutcome editLine(UUID userId, UUID scriptId, UUID lineId, LinePatch patch) {
        return writeLine(userId, scriptId, lineId, patch, false);
    }

    LineEditOutcome insertLineAfter(UUID userId, UUID scriptId, UUID lineId, LinePatch line) {
        return writeLine(userId, scriptId, lineId, line, true);
    }

    private LineEditOutcome writeLine(UUID userId, UUID scriptId, UUID lineId, LinePatch patch, boolean insertAfter) {
        return transaction.execute(status -> {
            lockActive(userId);
            if (scriptRows.lockOwned(scriptId, userId).isEmpty()) {
                return null;
            }
            ScriptLineJpaRepository.Locked line = lineRows.lock(lineId, scriptId).orElse(null);
            if (line == null) {
                return LineEditOutcome.LINE_NOT_FOUND;
            }
            ScriptLineKind kind = patch.kind() == null ? line.kind() : kind(patch.kind());
            boolean dialogue = kind == ScriptLineKind.DIALOGUE;
            UUID character = patch.characterId();
            String name = patch.characterName();
            if ((!dialogue && (name != null || character != null)) || (name != null && character != null)) {
                return LineEditOutcome.INVALID_LINE;
            }
            if (dialogue && name == null) {
                if (character == null && !insertAfter) {
                    character = line.characterId();
                }
                if (character == null || characterRows.inScript(character, scriptId).isEmpty()) {
                    return LineEditOutcome.INVALID_LINE;
                }
            }
            if (patch.text() != null && growsTooLong(
                    scriptId, lineId, insertAfter ? 1 : 0, ScriptRules.length(patch.text()), !insertAfter)) {
                return LineEditOutcome.TOO_LONG;
            }
            // 대본을 잠근 뒤 중복과 한도를 보고, 줄과 함께 저장한다. 재전송도 앞 요청이 만든 이름을 본다.
            if (name != null) {
                var cast = characterRows.names(scriptId);
                if (cast.stream().anyMatch(role -> role.name().equals(name))) {
                    return LineEditOutcome.INVALID_CHARACTERS;
                }
                if (cast.size() >= ScriptRules.CHARACTERS_MAX) {
                    return LineEditOutcome.TOO_LONG;
                }
                character = UUID.randomUUID();
                int order = cast.isEmpty() ? 0 : cast.getLast().sortOrder() + 1;
                entityManager.persist(new ScriptCharacterEntity(character, scriptId, name, order, null));
            }
            if (insertAfter) {
                lineRows.shift(scriptId, line.ordinal());
                lineRows.insert(UUID.randomUUID(), scriptId, line.ordinal() + 1, kind, character, patch.text());
            } else {
                if (!dialogue && line.kind() == ScriptLineKind.DIALOGUE && !moveSessionsOff(scriptId, lineId, line.ordinal())) {
                    return LineEditOutcome.EMPTY_RANGE;
                }
                lineRows.edit(lineId, kind, character, patch.text());
            }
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
        ScriptRules.Size now = new ScriptRules.Size(row.lines(), row.chars());
        return now.growsTooLong(new ScriptRules.Size(now.lines() + added, now.chars() + written - (replaces ? row.own() : 0)));
    }

    LineRemoval deleteLine(UUID userId, UUID scriptId, UUID lineId, Instant now) {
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
            if (!moveSessionsOff(scriptId, lineId, target.ordinal())) {
                return new LineRemoval(LineEditOutcome.EMPTY_RANGE, null);
            }
            sessionRows.removeResults(scriptId, lineId);
            // 녹음 행을 지우면서 객체 키를 같은 트랜잭션에서 장부에 남긴다(대본 지우기와 같다). 줄 행을 잡고 있어 그 줄의 새
            // 녹음이 들어오지 못하므로, 잠가 읽은 행이 지울 행의 전부다(§5-9).
            List<ReadingRecordingJpaRepository.Stored> stored = recordingRows.lockOfLine(lineId);
            List<String> objectKeys = stored.stream().map(ReadingRecordingJpaRepository.Stored::objectKey).toList();
            if (!stored.isEmpty()) {
                recordingRows.deleteAll(stored.stream().map(ReadingRecordingJpaRepository.Stored::id).toList());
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
        var sessions = sessionRows.lockReferencing(scriptId, lineId);
        if (sessions.isEmpty()) {
            return true;
        }
        List<ScriptLineJpaRepository.Numbered> neighbors = lineRows.dialoguesBeside(scriptId, ordinal);
        if (!sessions.stream().allMatch(session -> neighbors.stream().anyMatch(line ->
                line.ordinal() >= session.startOrdinal()
                        && line.ordinal() <= session.endOrdinal()))) {
            return false;
        }
        // 뒤 대사부터 옮긴다. 구간이 거기까지 닿지 않아 남은 회차가 앞 대사로 간다.
        for (ScriptLineJpaRepository.Numbered line : neighbors) {
            sessionRows.repoint(scriptId, lineId, line.id(), line.ordinal());
        }
        return true;
    }

    LineEditOutcome splitLine(UUID userId, UUID scriptId, UUID lineId, String first, String second) {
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
            int ordinal = line.ordinal();
            ScriptLineKind kind = line.kind();
            UUID characterId = line.characterId();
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

    List<UUID> delete(UUID userId, UUID scriptId, Instant now) {
        return transaction.execute(status -> {
            if (!accountRows.lockActive(userId) || scriptRows.lockOwned(scriptId, userId).isEmpty()) {
                return null;
            }
            // 대본 행 잠금만으로는 새 녹음과 원본 연결을 막을 수 없다. 지우는 문장에서 객체 키를 함께 받는다.
            List<String> objectKeys = recordingRows.deleteOfScript(scriptId);
            List<UUID> scheduled = new ArrayList<>(uploads.removeOfScript(userId, scriptId, now));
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
        if (!accountRows.lockActive(userId)) {
            throw new OwnerNotActive();
        }
    }

    private List<CharacterView> characters(UUID scriptId) {
        List<ScriptCharacterJpaRepository.Profile> rows = characterRows.profiles(scriptId);
        List<String> voices = VoiceAssignment.assign(rows.stream()
                .map(row -> new VoiceAssignment.Cast(row.voicePreset(), row.gender())).toList());
        List<CharacterView> characters = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            ScriptCharacterJpaRepository.Profile row = rows.get(i);
            characters.add(new CharacterView(
                    row.id(),
                    row.name(),
                    row.sortOrder(),
                    row.voicePreset(),
                    voices.get(i),
                    row.gender() == null ? null : row.gender().dbValue(),
                    row.ageBand() == null ? null : row.ageBand().dbValue(),
                    (int) row.dialogueCount(),
                    row.memberIds() == null ? List.of() : List.of(row.memberIds()),
                    Boolean.TRUE.equals(row.unnamed())));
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
        if (row.lastSessionId() == null) {
            return null;
        }
        return new LastSessionView(
                row.lastSessionId(),
                row.lastStatus().dbValue(),
                split(row.myCharacterIds()).stream().map(UUID::fromString).toList(),
                split(row.myCharacterNames()),
                row.lastStartedAt(),
                row.lastEndedAt());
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
