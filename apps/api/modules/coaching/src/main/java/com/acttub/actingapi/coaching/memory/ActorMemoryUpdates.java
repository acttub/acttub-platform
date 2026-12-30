package com.acttub.actingapi.coaching.memory;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountFacts;
import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.coaching.coach.PracticeLoopRound;
import com.acttub.actingapi.library.video.SharedVideos;
import com.acttub.actingapi.platform.ledger.AiJobLedger;
import com.acttub.actingapi.platform.schema.AiJobKind;
import com.acttub.actingapi.platform.web.Hashing;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 회차가 끝나거나 대화가 끊기면 기억 갱신을 예약한다. 워커는 선점과 완료 사이에 트랜잭션 밖에서
 * 모델을 부른다. 완료할 때 계정과 기억 세대를 다시 확인하고 배우가 고친 칸은 건너뛴다.
 */
@Repository
public class ActorMemoryUpdates {
    public record Idle(UUID userId, UUID practiceId) { }

    /** memoryEpoch는 예약할 때의 기억 세대다. */
    public record Claimed(UUID jobId, UUID userId, UUID practiceId, Integer memoryEpoch) { }

    /** 회차 id 로 갱신 요청 id 를 만드는 이름공간 — 같은 회차는 언제나 같은 작업이다. */
    private static final UUID MEMORY_UPDATE_NAMESPACE =
            UUID.fromString("0f6b6f0a-2a56-5f1f-9a0e-2f0f8a5f5a11");

    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();

    private final ActorMemoryJpaRepository memories;
    private final ActorMemoryStore actorMemories;
    private final TransactionTemplate transaction;
    private final AiJobLedger jobs;
    private final SharedVideos videoTranscripts;
    private final AccountFacts accounts;
    private final AccountRowLock accountRows;

    ActorMemoryUpdates(ActorMemoryJpaRepository memories, ActorMemoryStore actorMemories,
            PlatformTransactionManager transactionManager, AiJobLedger jobs, SharedVideos videoTranscripts,
            AccountFacts accounts, AccountRowLock accountRows) {
        this.memories = memories;
        this.actorMemories = actorMemories;
        this.transaction = new TransactionTemplate(transactionManager);
        this.jobs = jobs;
        this.videoTranscripts = videoTranscripts;
        this.accounts = accounts;
        this.accountRows = accountRows;
    }

    public boolean schedule(UUID userId, UUID practiceId, Instant now) {
        return Boolean.TRUE.equals(transaction.execute(tx -> {
            // 연습 삭제와 줄을 세운다 — 지운 연습의 작업이 배우에게 남지 않게 한다.
            if (!accountRows.lockActive(userId)) {
                return false;
            }
            // 끝난 대화마다 예약한다(SOMA-795) — 노트가 남은 회차(record_only 제외)와, 열린 채 남았어도 배우가 두 번 이상 답한
            // 회차다. 예전의 1·3·6·9번째 규칙은 자주 연습하는 배우의 기억을 낡게 했다.
            Long answers = memories.answersToRemember(userId, practiceId);
            if (answers == null) {
                return false;
            }
            // 배우 답 수를 섞어, 겹쳐 온 예약은 같은 번호로 하나만 남고 대화가 더 이어진 뒤의 예약은 새 번호가 된다.
            UUID requestId = uuid5(MEMORY_UPDATE_NAMESPACE, practiceId + ":" + answers);
            return jobs.enqueueForActiveAccount(
                    userId, AiJobKind.MEMORY_UPDATE.dbValue(), practiceId, requestId,
                    Hashing.sha256Hex("memory_update:" + practiceId), now);
        }));
    }

    public Claimed claim(UUID leaseToken, Duration lease, Instant now) {
        AiJobLedger.Claimed claimed = jobs.claimNext("memory_update", leaseToken, lease, now, true);
        return claimed == null
                ? null
                : new Claimed(claimed.id(), claimed.userId(), claimed.targetId(), claimed.memoryEpoch());
    }

    /**
     * 모델에 넘길 재료 (practice.memory). <b>배우가 한 말만 담는다</b> — 코치가 한 말까지 넣으면 코치가
     * 제안한 표현이 배우 본인의 말로 굳어 기억에 남는다.
     */
    public MemoryUpdateMaterial material(UUID practiceId) {
        var row = memories.material(practiceId);
        if (row == null) {
            return null;
        }
        List<Round> rounds = rounds(practiceId);
        return new MemoryUpdateMaterial(
                row.userId(), practiceId, row.goal(), row.blockageKind(), row.subBranch(), row.blockageDetail(),
                transcripts(row.videoId()),
                rounds.stream().flatMap(round -> round.actorWords().stream()).toList(),
                quotations(row.record()),
                rounds.stream().map(Round::note).filter(java.util.Objects::nonNull).toList());
    }

    /** 한 대화의 배우 말(연습 루프면 분류를 붙여서)과 세션.md 한 줄. */
    private record Round(List<String> actorWords, String note, List<String> corrections) {
    }

    private List<Round> rounds(UUID practiceId) {
        List<Round> rounds = new ArrayList<>();
        for (var conversation : memories.conversations(practiceId)) {
            var turns = memories.turns(conversation.id());
            JsonNode state = json(conversation.state());
            Integer ordinal = conversation.ordinal();
            rounds.add(new Round(
                    PracticeLoopRound.classifiedActorWords(state, turns),
                    PracticeLoopRound.line(ordinal == null ? 1 : ordinal, conversation.title(), conversation.nextTake(),
                            state, turns),
                    PracticeLoopRound.corrections(state, turns)));
        }
        return rounds;
    }

    /** 다시 말하지 않을 것에 남기는 줄 수의 상한 — 넘치면 오래된 것부터 뺀다. */
    private static final int AVOID_MAX_LINES = 12;

    public boolean appendAvoid(UUID userId, UUID practiceId, Instant now) {
        // 이 칸의 마이그레이션이 없는 배포에서는 쓰지 않는다.
        if (!ActorMemoryFields.contains("avoid")) {
            return false;
        }
        return Boolean.TRUE.equals(transaction.execute(tx -> {
            List<String> corrections = rounds(practiceId).stream()
                    .flatMap(round -> round.corrections().stream()).toList();
            if (corrections.isEmpty()) {
                return false;
            }
            var current = memories.lockAvoid(userId, practiceId);
            // 배우가 이 장면에 썼거나 장면 없이 칸 전체를 맡았으면 덧붙이지 않는다.
            if (current == null || "actor".equals(current.writtenBy()) || current.actorOwned()) {
                return false;
            }
            String before = current.value();
            List<String> lines = new ArrayList<>(before == null ? List.of()
                    : before.lines().map(String::strip).filter(line -> !line.isEmpty()).toList());
            boolean added = false;
            for (String correction : corrections) {
                String line = "- " + correction;
                if (!lines.contains(line)) {
                    lines.add(line);
                    added = true;
                }
            }
            if (!added) {
                return false;
            }
            String text = String.join("\n", lines);
            while (lines.size() > AVOID_MAX_LINES || text.codePointCount(0, text.length()) > MemoryValue.MAX_LENGTH) {
                lines.removeFirst();
                text = String.join("\n", lines);
            }
            return !lines.isEmpty() && writeAsAgent(userId, "avoid", text, practiceId, now);
        }));
    }

    public List<Idle> idle(Instant now) {
        // 30분 넘게 말이 없는데 그 이야기를 담은 기억 작업이 없는 회차. 열린 채 두고 떠난 대화와, 닫은 직후 서버가 멈춰 예약을 놓친 대화다.
        // 기억할 것이 있는 조건은 schedule 과 같다. 하루가 넘은 것은 보지 않는다 — 배포 때 옛 회차를 한꺼번에 다시 읽지 않게 한다.
        return memories.idle(now.minus(Duration.ofHours(24)).atOffset(ZoneOffset.UTC),
                        now.minus(Duration.ofMinutes(30)).atOffset(ZoneOffset.UTC)).stream()
                .map(row -> new Idle(row.userId(), row.practiceId()))
                .toList();
    }

    public Map<String, String> current(UUID userId, UUID practiceId) {
        Map<String, String> values = new LinkedHashMap<>(actorMemories.forPractice(userId, practiceId));
        // 맞춤 코칭은 칸 갱신의 입력이 아니다 — 따로 다시 쓴다({@link #profileMaterial}).
        values.remove(ActorMemoryFields.COACHING_PROFILE);
        return values;
    }

    /** 맞춤 코칭이 읽는 기간. 그보다 오래된 대화는 지금의 배우를 말해 주지 않는다. */
    private static final Duration PROFILE_WINDOW = Duration.ofDays(60);

    public ProfileMaterial profileMaterial(UUID userId, Instant now) {
        if (!accounts.active(userId)) {
            return null;
        }
        var rows = memories.profile(userId, now.minus(PROFILE_WINDOW).atOffset(ZoneOffset.UTC),
                CoachingProfileWriter.MAX_CONVERSATIONS);
        List<ProfileMaterial.Conversation> conversations = new ArrayList<>();
        List<String> sceneTexts = new ArrayList<>();
        for (var row : rows) {
            var turns = memories.turns(row.id());
            JsonNode state = json(row.state());
            conversations.add(new ProfileMaterial.Conversation(
                    row.day(), row.closeReason(), (int) row.replies(), profileTurns(state, turns),
                    row.rating(), row.comment(), PracticeLoopRound.corrections(state, turns)));
            // 노트 제목과 다음 테이크에도 인물과 상대가 들어 있어 장면 내용 검사에 함께 쓴다.
            for (String text : new String[] {
                    row.goal(), row.situation(), row.characterContext(), row.noteTitle(), row.nextTake()}) {
                if (text != null && !text.isBlank()) sceneTexts.add(text);
            }
        }
        Map<String, String> actorLevel = new LinkedHashMap<>();
        Map<String, String> memory = actorMemories.forPractice(userId, null);
        for (String field : List.of("wants", "tone")) {
            if (memory.containsKey(field)) actorLevel.put(field, memory.get(field));
        }
        return new ProfileMaterial(userId, conversations, actorLevel,
                memory.get(ActorMemoryFields.COACHING_PROFILE), sceneTexts);
    }

    /** 코치 말은 그대로, 배우 말은 대화 중에 붙인 분류("(정정) …")를 앞에 붙여 담는다. */
    private static List<ProfileMaterial.Turn> profileTurns(JsonNode state, List<PracticeLoopRound.Turn> turns) {
        List<String> classified = PracticeLoopRound.classifiedActorWords(state, turns);
        List<ProfileMaterial.Turn> out = new ArrayList<>();
        int actor = 0;
        for (PracticeLoopRound.Turn turn : turns) {
            String text = turn.text() == null ? "" : turn.text().strip();
            if (text.isEmpty()) continue;
            if ("ai".equals(turn.role())) {
                out.add(new ProfileMaterial.Turn("ai", text));
            } else {
                out.add(new ProfileMaterial.Turn("actor", actor < classified.size() ? classified.get(actor) : text));
                actor++;
            }
        }
        return out;
    }

    /**
     * 작업의 지금 주인을 잠가 읽는다. 이관은 계정 행을 먼저 잡고 작업의 주인을 바꾸므로, 그 뒤에서 기다렸다면 옛 주인(닫힌
     * 게스트)을 잡은 것이다 — 주인이 그대로일 때까지 다시 읽는다.
     */
    private ActorMemoryJpaRepository.LockedOwner lockOwner(UUID jobId) {
        while (true) {
            var locked = memories.lockOwner(jobId);
            if (locked == null) {
                throw new IllegalStateException("ai job not found: " + jobId);
            }
            if (locked.userId().equals(memories.currentOwner(jobId).getFirst())) {
                return locked;
            }
        }
    }

    public List<String> complete(Claimed claimed, UUID leaseToken, Map<String, String> updates, Instant now) {
        return transaction.execute(tx -> {
            var row = lockOwner(claimed.jobId());
            // 모델을 기다리는 사이에 이관이 주인을 회원으로 바꿨을 수 있다 — 지금의 주인에게 쓴다.
            UUID owner = row.userId();
            if (!"active".equals(row.status())) {
                jobs.fail(claimed.jobId(), leaseToken, "account_deactivated", now);
                return List.of();
            }
            // 삭제·이관 선택이 세대를 올렸으면 이 결과는 지난 기억이다. 되살리지 않는다.
            if (claimed.memoryEpoch() != null && claimed.memoryEpoch() != row.memoryEpoch()) {
                jobs.fail(claimed.jobId(), leaseToken, "memory_epoch_stale", now);
                return List.of();
            }
            // 연습 삭제가 대기로 돌렸거나 이미 닫힌 작업이면 쓰지 않는다.
            if (!jobs.succeed(claimed.jobId(), leaseToken, now)) {
                return List.of();
            }
            List<String> written = new ArrayList<>();
            // 여러 연습이 같은 배우를 갱신해도 기억 행의 잠금을 같은 순서로 얻는다.
            for (String field : AgentMemoryWrites.FIELDS) {
                String value = updates.get(field);
                if (value != null && writeAsAgent(owner, field, value, claimed.practiceId(), now)) {
                    written.add(field);
                }
            }
            // 원장 응답은 저장 순서가 아니라 모델 응답의 필드 순서를 보존한다.
            return updates.keySet().stream().filter(written::contains).toList();
        });
    }

    public void release(UUID jobId, UUID leaseToken, String reason, Instant now) {
        jobs.release(jobId, leaseToken, reason, now);
    }

    public int closeAbandoned(Instant now) {
        return jobs.failExhausted("memory_update", now).size();
    }

    private boolean writeAsAgent(UUID userId, String field, String value, UUID practiceId, Instant now) {
        return !memories.writeAsAgent(UUID.randomUUID(), userId, field, value, practiceId,
                ActorMemoryFields.sceneScoped(field), now.atOffset(ZoneOffset.UTC)).isEmpty();
    }

    /** 받아쓰기는 영상당 묶음 하나다. 같은 영상의 다음 회차가 그대로 읽는다. */
    private List<String> transcripts(UUID videoId) {
        if (videoId == null) return List.of();
        return videoTranscripts.readySegments(videoId).map(segments -> texts(segments, "text")).orElseGet(List::of);
    }

    /** 신형 기록의 발화는 받아쓰기로 들어오므로 옛 관찰의 대사만 담는다. */
    private static List<String> quotations(String record) {
        return texts(json(record).path("observations"), "quote");
    }

    private static List<String> texts(JsonNode rows, String field) {
        List<String> texts = new ArrayList<>();
        for (JsonNode row : rows) {
            JsonNode text = row.path(field);
            if (text.isString() && !text.stringValue(null).isBlank()) {
                texts.add(text.stringValue(null));
            }
        }
        return List.copyOf(texts);
    }

    private static JsonNode json(String raw) {
        if (raw == null || raw.isBlank()) {
            return JSON.createObjectNode();
        }
        try {
            return JSON.readTree(raw);
        } catch (tools.jackson.core.JacksonException unreadable) {
            throw new IllegalStateException("stored practice JSON could not be parsed", unreadable);
        }
    }

    /**
     * RFC 4122 v5 (SHA-1). 같은 회차가 언제나 같은 요청 id 를 갖는다. {@code UUID.nameUUIDFromBytes} 는
     * v3(MD5)라 쓰지 않는다.
     */
    static UUID uuid5(UUID namespace, String name) {
        byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        ByteBuffer buffer = ByteBuffer.allocate(16 + nameBytes.length);
        buffer.putLong(namespace.getMostSignificantBits());
        buffer.putLong(namespace.getLeastSignificantBits());
        buffer.put(nameBytes);
        byte[] hash = digest("SHA-1").digest(buffer.array());
        hash[6] = (byte) ((hash[6] & 0x0f) | 0x50);
        hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
        ByteBuffer out = ByteBuffer.wrap(hash, 0, 16);
        return new UUID(out.getLong(), out.getLong());
    }

    private static MessageDigest digest(String algorithm) {
        try {
            return MessageDigest.getInstance(algorithm);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(algorithm + " 을 쓸 수 없다", impossible);
        }
    }
}
