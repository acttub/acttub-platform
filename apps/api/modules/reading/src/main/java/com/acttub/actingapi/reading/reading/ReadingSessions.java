package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.platform.schema.ReadingAdvance;
import com.acttub.actingapi.platform.schema.ReadingMode;
import com.acttub.actingapi.platform.schema.ReadingSessionStatus;
import com.acttub.actingapi.platform.schema.ScriptLineKind;
import com.acttub.actingapi.reading.reading.SessionViews.ProgressView;
import com.acttub.actingapi.reading.reading.SessionViews.RecordingView;
import com.acttub.actingapi.reading.reading.SessionViews.SessionCardView;
import com.acttub.actingapi.reading.reading.SessionViews.SessionDetailView;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 회차의 쓰기는 <b>회차 행(시작은 대본 행)을 {@code FOR UPDATE} 로 잡고 주인이 맞는지 다시 본다</b>. 이관은 게스트의
 * {@code users} 행을 잡은 뒤 리딩 행의 주인을 바꾸고 탈퇴·삭제는 행을 지우므로, 잠금을 기다린 뒤 다시 본 행이 없거나
 * 남의 것이면 그대로 404 다 — 옛 계정에 아무것도 남지 않는다(specs/reading 「리딩 자료의 이관·삭제·탈퇴」).
 *
 * <p>새 회차는 같은 대본의 진행 중 회차를 건드리지 않는다 — 한 대본에 진행 중 회차가 여럿일 수 있다.
 *
 * <p>회차 번호·구간의 대사 번호·내 대사 수·녹음된 줄 수는 저장하지 않고 조회할 때 센다. 대본 줄은 회차가 몇이든 한 번만 읽는다. 문장은 Spring Data 저장소에 있다.
 * 회차 시작과 진행 저장은 요청이 많은 경로라 요청 하나가 보내는 문장의 수를 {@code SessionRepositoryIT} 가 지킨다
 * (apps/api/CONTRACT.md §5-9).
 */
@Service
class ReadingSessions {
    record Start(UUID sessionId, StartOutcome outcome) {
    }

    enum StartOutcome {
        CREATED,
        REPLAYED,
        /** 같은 요청 id 에 다른 속성. */
        REQUEST_MISMATCH,
        /** 내 배역이 없거나, 겹치거나, 그 대본의 배역이 아니다. */
        INVALID_CHARACTERS,
        /** 구간의 줄이 그 대본의 대사 줄이 아니다. */
        INVALID_LINE,
        /** 시작 줄이 끝 줄 뒤이거나 구간 안에 내 대사가 없다. */
        EMPTY_RANGE,
        /** 그 대본의 회차가 이미 {@link SessionPlan#SESSIONS_MAX} 개다. */
        OVER_LIMIT
    }

    record Progress(ProgressView view, ProgressOutcome outcome) {
    }

    enum ProgressOutcome {
        APPLIED,
        IGNORED,
        CLOSED,
        INVALID_LINE
    }

    private static final TypeReference<List<StoredLineResult>> LINE_RESULTS = new TypeReference<>() { };
    private static final TypeReference<Map<UUID, String>> LINE_SAID = new TypeReference<>() { };

    private final ReadingSessionJpaRepository sessions;
    private final ScriptJpaRepository scripts;
    private final ScriptCharacterJpaRepository characters;
    private final ScriptLineJpaRepository scriptLines;
    private final ReadingRecordingJpaRepository recordings;
    private final ReadingSessionRatingJpaRepository ratings;
    private final TransactionTemplate transaction;
    private final ReadingRecordingCleanup cleanup;
    private final ObjectMapper json;
    private final AccountRowLock accountRows;

    ReadingSessions(
            ReadingSessionJpaRepository sessions,
            ScriptJpaRepository scripts,
            ScriptCharacterJpaRepository characters,
            ScriptLineJpaRepository scriptLines,
            ReadingRecordingJpaRepository recordings,
            ReadingSessionRatingJpaRepository ratings,
            PlatformTransactionManager transactionManager,
            ReadingRecordingCleanup cleanup,
            ObjectMapper json,
            AccountRowLock accountRows) {
        this.accountRows = accountRows;
        this.sessions = sessions;
        this.scripts = scripts;
        this.characters = characters;
        this.scriptLines = scriptLines;
        this.recordings = recordings;
        this.ratings = ratings;
        this.transaction = new TransactionTemplate(transactionManager);
        this.cleanup = cleanup;
        this.json = json;
    }

    Start start(UUID userId, UUID scriptId, UUID requestId, SessionPlan plan, Instant now) {
        return transaction.execute(status -> {
            // 계정 행 다음에 대본 행을 잡는다 — 같은 대본의 시작이 여기서 줄을 서고, 이관·삭제 뒤에는 남의 것이라 404 다.
            if (!accountRows.lockActive(userId) || scripts.lockOwned(scriptId, userId).isEmpty()) {
                return null;
            }
            ReadingSessionJpaRepository.Planned existing = sessions.byRequest(userId, requestId).orElse(null);
            if (existing != null) {
                boolean same = scriptId.equals(existing.scriptId())
                        && plan.myCharacterIds().equals(List.of(existing.myCharacterIds()))
                        && plan.mode().equals(existing.mode().dbValue())
                        && plan.startLineId().equals(existing.startLineId())
                        && plan.endLineId().equals(existing.endLineId())
                        && plan.advance().equals(existing.advance().dbValue())
                        && plan.record() == Boolean.TRUE.equals(existing.record());
                return same
                        ? new Start(existing.id(), StartOutcome.REPLAYED)
                        : new Start(null, StartOutcome.REQUEST_MISMATCH);
            }
            List<ScriptCharacterJpaRepository.Group> cast = characters.members(scriptId);
            Set<UUID> castIds = new HashSet<>(cast.stream().map(ScriptCharacterJpaRepository.Members::id).toList());
            // 내 배역이 비어 있으면 「전체 듣기」 회차다 — 모든 대사를 앱이 읽으므로 구간에 내 대사가 없어도 된다(앱 1.1.1).
            boolean listenAll = plan.myCharacterIds().isEmpty();
            if (new HashSet<>(plan.myCharacterIds()).size() != plan.myCharacterIds().size()
                    || !castIds.containsAll(plan.myCharacterIds())) {
                return new Start(null, StartOutcome.INVALID_CHARACTERS);
            }
            Set<UUID> turns = turns(plan.myCharacterIds(), cast);
            Map<UUID, ScriptLineJpaRepository.Outline> lines = new LinkedHashMap<>();
            for (ScriptLineJpaRepository.Outline line : scriptLines.outline(scriptId)) {
                lines.put(line.id(), line);
            }
            ScriptLineJpaRepository.Outline start = lines.get(plan.startLineId());
            ScriptLineJpaRepository.Outline end = lines.get(plan.endLineId());
            if (start == null || end == null || !dialogue(start) || !dialogue(end)) {
                return new Start(null, StartOutcome.INVALID_LINE);
            }
            int from = start.ordinal();
            int to = end.ordinal();
            boolean mine = from <= to && (listenAll || lines.values().stream().anyMatch(line ->
                    line.ordinal() >= from && line.ordinal() <= to && dialogue(line)
                            && turns.contains(line.characterId())));
            if (!mine) {
                return new Start(null, StartOutcome.EMPTY_RANGE);
            }
            if (sessions.countOf(scriptId) >= SessionPlan.SESSIONS_MAX) {
                return new Start(null, StartOutcome.OVER_LIMIT);
            }
            UUID sessionId = UUID.randomUUID();
            sessions.insert(sessionId, scriptId, userId, requestId, plan.myCharacterIds().toArray(UUID[]::new),
                    ReadingMode.valueOf(plan.mode().toUpperCase(Locale.ROOT)), plan.startLineId(), plan.endLineId(),
                    ReadingAdvance.valueOf(plan.advance().toUpperCase(Locale.ROOT)), plan.record(), json.createArrayNode(), now);
            return new Start(sessionId, StartOutcome.CREATED);
        });
    }

    SessionDetailView find(UUID userId, UUID sessionId) {
        ReadingSessionJpaRepository.Detail row = sessions.detail(sessionId, userId).orElse(null);
        if (row == null) {
            return null;
        }
        List<RecordingView> recorded = recordings(sessionId);
        List<LineResult> results = lineResults(row.lineResults(), row.lineSaid());
        var card = row.card();
        Range range = lines(row.scriptId(), card.startLineId(), card.endLineId());
        return new SessionDetailView(
                new Cards(range, characters.cast(row.scriptId()))
                        .card(card, row.ordinal(), recorded.stream().map(RecordingView::lineId).distinct().count()),
                row.scriptId(),
                row.mode().dbValue(),
                row.advance().dbValue(),
                Boolean.TRUE.equals(row.record()),
                card.startLineId(),
                card.endLineId(),
                card.currentLineId(),
                row.progressSeq(),
                results,
                recorded,
                DifferentLine.of(range.dialogues(), results));
    }

    List<SessionCardView> list(UUID userId, UUID scriptId) {
        if (scripts.owned(scriptId, userId).isEmpty()) {
            return null;
        }
        List<ReadingSessionJpaRepository.Card> rows = sessions.cards(scriptId, userId);
        if (rows.isEmpty()) {
            return List.of();
        }
        Cards cards = new Cards(lines(scriptId, null, null), characters.cast(scriptId));
        Map<UUID, Long> recorded = new HashMap<>();
        recordings.recordedLines(scriptId).forEach(row -> recorded.put(row.sessionId(), row.lineCount()));
        List<SessionCardView> views = new ArrayList<>(rows.size());
        for (ReadingSessionJpaRepository.Card row : rows) {
            views.add(cards.card(row, views.size() + 1, recorded.getOrDefault(row.id(), 0L)));
        }
        return views.reversed();
    }

    Progress saveProgress(UUID userId, UUID sessionId, ProgressChange change, Instant now) {
        Map<LineResult.Pair, LineMatch.Result> compared = compare(userId, sessionId, change);
        Locked saved = transaction.execute(status -> {
            ReadingSessionJpaRepository.ProgressState row = sessions.lockProgress(sessionId, userId).orElse(null);
            if (row == null) {
                return null;
            }
            UUID currentLine = row.currentLineId();
            int currentElapsed = row.elapsedSeconds();
            long currentSeq = row.progressSeq();
            String currentStatus = row.status().dbValue();
            if (row.status() != ReadingSessionStatus.IN_PROGRESS) {
                return new Locked(currentLine, currentElapsed, currentSeq, currentStatus, List.of(), List.of(), ProgressOutcome.CLOSED);
            }
            List<LineResult> stored = lineResults(row.lineResults(), row.lineSaid());
            List<DifferentLine.Dialogue> range = lines(row.scriptId(), row.startLineId(), row.endLineId()).dialogues();
            if (change.progressSeq() <= currentSeq) {
                return new Locked(currentLine, currentElapsed, currentSeq, currentStatus, range, stored, ProgressOutcome.IGNORED);
            }
            // 위치와 줄 결과는 구간 안 대사 줄만 받는다. 결과는 줄마다 하나라 구간의 대사 수를 넘지 못한다.
            Map<UUID, String> texts = new HashMap<>();
            range.forEach(line -> texts.put(line.lineId(), line.text()));
            if (change.currentLineId() != null && !texts.containsKey(change.currentLineId())
                    || change.lineResults().stream().anyMatch(result -> !texts.containsKey(result.lineId()))) {
                return Locked.INVALID_LINE;
            }
            List<LineResult> merged = LineResult.merge(stored, change.lineResults(), texts, compared);
            UUID position = change.complete()
                    ? null
                    : change.currentLineId() == null ? currentLine : change.currentLineId();
            int elapsed = change.elapsedSeconds() == null
                    ? currentElapsed
                    : Math.max(currentElapsed, change.elapsedSeconds());
            ReadingSessionStatus state = change.complete() ? ReadingSessionStatus.COMPLETED : ReadingSessionStatus.IN_PROGRESS;
            if (!change.complete()) {
                // 진행 저장은 가장 잦은 쓰기라 디스크 확정이 느려지는 순간 DB 연결 전체가 COMMIT 에 묶였다(SOMA-701).
                // 서버가 갑자기 꺼지면 마지막 약 0.6초의 위치 저장만 잃고(데이터는 깨지지 않는다) 다음 저장이 덮는다.
                // SET LOCAL 이라 이 트랜잭션에만 걸린다. 완료 저장은 지금처럼 확정을 기다린다. HQL 에 없는 문장이라 native SQL 이다.
                sessions.deferCommit();
            }
            sessions.saveProgress(sessionId, position, elapsed, change.progressSeq(), lineResultsJson(merged), lineSaidJson(merged),
                    state, change.complete(), now);
            return new Locked(position, elapsed, change.progressSeq(), state.dbValue(), range, merged, ProgressOutcome.APPLIED);
        });
        return saved == null ? null : saved.progress();
    }

    /** 말한 것을 회차를 잠그기 전에 견준다. 반영되지 않을 요청(닫힌 회차, 지난 순번, 대본에 없는 줄)은 견주지 않는다. */
    private Map<LineResult.Pair, LineMatch.Result> compare(UUID userId, UUID sessionId, ProgressChange change) {
        if (change.lineResults().stream().noneMatch(LineReport.Said.class::isInstance)) {
            return Map.of();
        }
        Map<UUID, String> texts = new HashMap<>();
        scriptLines.spokenOf(sessionId, userId, change.progressSeq()).forEach(line -> texts.put(line.id(), line.text()));
        return change.lineResults().stream().allMatch(result -> texts.containsKey(result.lineId()))
                ? LineResult.compare(change.lineResults(), texts)
                : Map.of();
    }

    /** 잠금 안에서 정한 것. 다르게 말한 어절은 잠금을 놓은 뒤에 고른다. */
    private record Locked(
            UUID currentLineId, int elapsedSeconds, long progressSeq, String status, List<DifferentLine.Dialogue> range,
            List<LineResult> results, ProgressOutcome outcome) {
        static final Locked INVALID_LINE = new Locked(null, 0, 0, null, List.of(), List.of(), ProgressOutcome.INVALID_LINE);

        Progress progress() {
            return new Progress(
                    outcome == ProgressOutcome.INVALID_LINE
                            ? null
                            : new ProgressView(currentLineId, elapsedSeconds, progressSeq, status, DifferentLine.of(range, results)),
                    outcome);
        }
    }

    List<UUID> delete(UUID userId, UUID sessionId, Instant now) {
        return transaction.execute(status -> {
            if (!accountRows.lockActive(userId) || sessions.lockOwned(sessionId, userId).isEmpty()) {
                return null;
            }
            // 녹음 행을 지우면서 객체 키를 같은 트랜잭션에서 장부에 남긴다. 암기 상태는 줄에 매달려 있어 그대로다.
            // 회차 행을 잡고 있어 새 녹음이 들어오지 못하므로, 잠가 읽은 행이 지울 행의 전부다(§5-9).
            List<ReadingRecordingJpaRepository.Stored> stored = recordings.lockOfSession(sessionId);
            List<String> objectKeys = stored.stream().map(ReadingRecordingJpaRepository.Stored::objectKey).toList();
            if (!stored.isEmpty()) {
                recordings.deleteAll(stored.stream().map(ReadingRecordingJpaRepository.Stored::id).toList());
            }
            // 회차 평가(V40)는 회차에 매달려 함께 지운다. 평가의 쓰기도 이 회차 행을 잡으므로 겹쳐도 남지 않는다.
            ratings.deleteOfSession(sessionId);
            sessions.delete(sessionId);
            return objectKeys.isEmpty()
                    ? List.of()
                    : List.of(cleanup.schedule(userId, objectKeys, now));
        });
    }

    /** 내 차례인 배역 — 고른 배역과, 고른 배역이 멤버로 든 함께 말하는 줄의 묶음 배역(SOMA-709·785). */
    private static Set<UUID> turns(List<UUID> mine, List<? extends ScriptCharacterJpaRepository.Members> cast) {
        Set<UUID> turns = new HashSet<>(mine);
        for (ScriptCharacterJpaRepository.Members row : cast) {
            if (row.memberIds() != null && List.of(row.memberIds()).stream().anyMatch(mine::contains)) {
                turns.add(row.id());
            }
        }
        return turns;
    }

    /** 한 대본의 회차 카드 — 대본 줄과 배역을 한 번 읽어 회차마다 구간의 대사 번호와 내 대사 수를 센다. */
    private static final class Cards {
        private final Range range;
        private final List<ScriptCharacterJpaRepository.Cast> cast;
        private final Map<UUID, Integer> positions = new HashMap<>();
        /** 내 배역 → 줄마다 그 줄까지의 내 대사 수. 같은 배역으로 읽은 회차가 나눠 쓴다. */
        private final Map<List<UUID>, int[]> spoken = new HashMap<>();

        private Cards(Range range, List<ScriptCharacterJpaRepository.Cast> cast) {
            this.range = range;
            this.cast = cast;
            for (ScriptLineJpaRepository.Reading line : range.lines()) {
                positions.put(line.id(), positions.size());
            }
        }

        private SessionCardView card(ReadingSessionJpaRepository.Card row, long ordinal, long recordedLines) {
            ReadingLayout layout = range.layout();
            List<UUID> mine = List.of(row.myCharacterIds());
            int startNo = layout.dialogueNoAt(row.startLineId());
            int endNo = layout.dialogueNoAt(row.endLineId());
            int[] mySpoken = spoken.computeIfAbsent(mine, this::spoken);
            int start = positions.get(row.startLineId());
            return new SessionCardView(
                    row.id(),
                    (int) ordinal,
                    row.status().dbValue(),
                    mine,
                    cast.stream().filter(character -> mine.contains(character.id()))
                            .map(ScriptCharacterJpaRepository.Cast::name).toList(),
                    startNo,
                    endNo,
                    layout.rangeName(startNo, endNo),
                    row.status() == ReadingSessionStatus.IN_PROGRESS
                            ? layout.progress(startNo, endNo, row.currentLineId())
                            : null,
                    mySpoken[positions.get(row.endLineId())] - (start == 0 ? 0 : mySpoken[start - 1]),
                    (int) recordedLines,
                    row.elapsedSeconds(),
                    row.startedAt(),
                    row.endedAt());
        }

        private int[] spoken(List<UUID> mine) {
            Set<UUID> turns = turns(mine, cast);
            int[] counts = new int[range.lines().size()];
            int count = 0;
            for (int i = 0; i < counts.length; i++) {
                ScriptLineJpaRepository.Reading line = range.lines().get(i);
                counts[i] = line.kind() == ScriptLineKind.DIALOGUE && turns.contains(line.characterId()) ? ++count : count;
            }
            return counts;
        }
    }

    /** 줄 순서의 녹음. */
    private List<RecordingView> recordings(UUID sessionId) {
        return recordings.ofSession(sessionId).stream().map(Recordings::view).toList();
    }

    private static boolean dialogue(ScriptLineJpaRepository.Outline line) {
        return line.kind() == ScriptLineKind.DIALOGUE;
    }

    /** 대본의 줄과 표시값(대사 번호·장면), 회차 구간 안 대사 줄의 원문, 줄 순서. */
    private record Range(List<ScriptLineJpaRepository.Reading> lines, ReadingLayout layout, List<DifferentLine.Dialogue> dialogues) {
    }

    /**
     * 대본 줄을 한 번 읽어 표시값과 구간 대사를 함께 만든다. 글은 장면 머리(장면 이름)와 구간 안 대사(비교)만 읽고, 구간이
     * 없으면({@code null}) 구간 대사도 없다. 대사 번호는 {@link ReadingLayout} 이 센다 — 대본·회차 응답과 같은 번호다.
     */
    private Range lines(UUID scriptId, UUID startLineId, UUID endLineId) {
        List<ScriptLineJpaRepository.Reading> lines = scriptLines.reading(scriptId, startLineId, endLineId);
        ReadingLayout layout = ReadingLayout.of(lines.stream()
                .map(line -> new ReadingLayout.Line(line.id(), line.kind().dbValue(), line.heading()))
                .toList());
        List<DifferentLine.Dialogue> dialogues = lines.stream()
                .filter(line -> line.spoken() != null)
                .map(line -> new DifferentLine.Dialogue(line.id(), layout.dialogueNo(line.id()), line.spoken()))
                .toList();
        return new Range(lines, layout, dialogues);
    }

    /** {@code line_results} 에 {@code line_said} 의 말한 것을 붙인다. */
    private List<LineResult> lineResults(JsonNode lineResults, JsonNode lineSaid) {
        try {
            Map<UUID, String> said = json.readerFor(LINE_SAID).readValue(lineSaid);
            List<StoredLineResult> stored = json.readerFor(LINE_RESULTS).readValue(lineResults);
            return stored.stream()
                    .map(result -> new LineResult(result.line_id(), result.outcome(), result.misses(), said.get(result.line_id())))
                    .toList();
        } catch (Exception unreadable) {
            throw new IllegalStateException("reading_sessions.line_results is not a result list", unreadable);
        }
    }

    private JsonNode lineResultsJson(List<LineResult> results) {
        return json.valueToTree(results.stream()
                .map(result -> new StoredLineResult(result.lineId(), result.outcome(), result.misses()))
                .toList());
    }

    private JsonNode lineSaidJson(List<LineResult> results) {
        Map<UUID, String> said = new LinkedHashMap<>();
        results.stream().filter(result -> result.said() != null).forEach(result -> said.put(result.lineId(), result.said()));
        return json.valueToTree(said);
    }

    /** jsonb 에 저장하는 모양 — 키 이름이 API 값과 같다({@code line_id}·{@code outcome}·{@code misses}). */
    private record StoredLineResult(UUID line_id, String outcome, int misses) {
    }
}
