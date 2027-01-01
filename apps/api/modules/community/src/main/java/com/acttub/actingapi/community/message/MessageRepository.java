package com.acttub.actingapi.community.message;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.community.challenge.UserBlocking;
import com.acttub.actingapi.community.community.CommunityService;
import com.acttub.actingapi.platform.web.ApiException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 대화 시작과 메시지 쓰기의 순서를 정한다 (docs/specs/community/messages.md).
 *
 * <p><b>트랜잭션 경계가 이 클래스 안에 있다.</b> 대화 시작과 보내기는 두 사람의 계정 행을 id 순서로 잠그고(auth 의
 * {@link AccountRowLock}) 그 안에서 활성·차단·하루 한도를 본다. 같은 두 사람이 서로에게 동시에 대화를 열어도 둘째는
 * 첫째가 만든 대화를 찾고, 다른 기기의 탈퇴와 겹친 쓰기는 활성이 아님을 보고 그만둔다. 보내기는 같은 사람의 요청이
 * 계정 행에서 줄을 서므로 하루 한도를 세는 것과 넣는 것 사이에 끼어드는 것이 없다.
 *
 * <p>남의 표는 읽지 않는다 — 차단은 challenge 의 {@link UserBlocking} 과 게시판의 옛 차단(community)에 묻는다.
 */
@Repository
class MessageRepository {

    private final DirectConversations conversations;
    private final DirectMessages messages;
    private final TransactionTemplate transaction;
    private final AccountRowLock accounts;
    private final UserBlocking blocking;
    private final CommunityService community;
    private final Clock clock;

    MessageRepository(
            DirectConversations conversations,
            DirectMessages messages,
            PlatformTransactionManager transactionManager,
            AccountRowLock accounts,
            UserBlocking blocking,
            CommunityService community,
            Clock clock) {
        this.conversations = conversations;
        this.messages = messages;
        this.transaction = new TransactionTemplate(transactionManager);
        this.accounts = accounts;
        this.blocking = blocking;
        this.community = community;
        this.clock = clock;
    }

    public Started start(UUID me, UUID partner, UUID originPostId, Instant rawNow) {
        Instant now = micros(rawNow);
        return required(transaction.execute(status -> {
            Pair pair = lockPair(me, partner);
            refuseIf(!pair.active(me), 403, "account_deactivated");
            refuseIf(!pair.active(partner), 404, "user_not_found");
            requireNotBlocked(me, partner);
            var existing = conversations.between(me, partner);
            if (!existing.isEmpty()) {
                return new Started(conversation(existing.getFirst(), me), false);
            }
            long opened = conversations.openedSince(me, MessageRules.koreanMidnight(now));
            refuseIf(opened >= MessageRules.DAILY_CONVERSATIONS, 429, "daily_conversation_limit");
            DirectConversationEntity created = new DirectConversationEntity(UUID.randomUUID(), me, partner, originPostId, now);
            conversations.saveAndFlush(created);
            return new Started(conversation(created, me), true);
        }));
    }

    public Conversation conversation(UUID me, UUID conversationId) {
        return conversation(load(me, conversationId), me);
    }

    public PageOf<Summary> conversations(UUID me, String cursor, int size) {
        MessageCursor.Cursor after = cursor == null || cursor.isBlank() ? null : decode(cursor);
        Limit limit = Limit.of(size + 1);
        List<DirectConversationEntity> rows = after == null
                ? conversations.firstPage(me, limit)
                : conversations.before(me, after.at(), after.id(), limit);
        boolean more = rows.size() > size;
        List<DirectConversationEntity> page = more ? rows.subList(0, size) : rows;
        if (page.isEmpty()) {
            return new PageOf<>(List.of(), null);
        }
        List<UUID> ids = page.stream().map(DirectConversationEntity::getId).toList();
        Map<UUID, Long> unread = unreadBy(me, ids);
        Map<UUID, Message> last = lastMessages(ids);
        List<Summary> items = page.stream()
                .map(row -> new Summary(conversation(row, me), last.get(row.getId()), unread.getOrDefault(row.getId(), 0L)))
                .toList();
        DirectConversationEntity tail = page.getLast();
        return new PageOf<>(items, more ? MessageCursor.encode(tail.lastMessageAt, tail.getId()) : null);
    }

    public PageOf<Message> messages(UUID me, UUID conversationId, String cursor, int size) {
        // 대화를 먼저 찾고 커서를 나중에 읽는다 — "남의 대화 + 깨진 커서" 가 400 이 아니라 404 다(게시판 댓글과 같은 순서).
        load(me, conversationId);
        MessageCursor.Cursor after = cursor == null || cursor.isBlank() ? null : decode(cursor);
        Limit limit = Limit.of(size + 1);
        List<DirectMessageEntity> rows = after == null
                ? messages.firstPage(conversationId, limit)
                : messages.before(conversationId, after.at(), after.id(), limit);
        boolean more = rows.size() > size;
        List<DirectMessageEntity> page = more ? rows.subList(0, size) : rows;
        List<Message> items = page.stream().map(MessageRepository::message).toList();
        return new PageOf<>(items, more && !page.isEmpty()
                ? MessageCursor.encode(page.getLast().createdAt, page.getLast().getId())
                : null);
    }

    public Sent send(UUID me, UUID conversationId, UUID requestId, String fingerprint, String body) {
        return required(transaction.execute(status -> {
            // 재전송 확인이 다른 판정보다 먼저다 — 응답을 잃은 재전송이 두 번째 메시지나 429·403 이 되지 않는다. 계정 행을
            // 잠근 뒤 한 번 더 본다(같은 사람의 겹친 재전송).
            Sent replayed = replay(me, requestId, fingerprint);
            if (replayed != null) {
                return replayed;
            }
            DirectConversationEntity conversation = load(me, conversationId);
            boolean starter = conversation.starterUserId.equals(me);
            UUID partner = starter ? conversation.recipientUserId : conversation.starterUserId;
            Pair pair = lockPair(me, partner);
            Instant now = micros(clock.instant());
            replayed = replay(me, requestId, fingerprint);
            if (replayed != null) {
                return replayed;
            }
            refuseIf(!pair.active(me), 403, "account_deactivated");
            refuseIf(!pair.active(partner), 403, "partner_unavailable");
            requireNotBlocked(me, partner);
            long sentToday = messages.sentSince(me, MessageRules.koreanMidnight(now));
            refuseIf(sentToday >= MessageRules.DAILY_MESSAGES, 429, "daily_message_limit");
            DirectMessageEntity created = new DirectMessageEntity(
                    UUID.randomUUID(), conversationId, me, body, requestId, fingerprint, now);
            messages.saveAndFlush(created);
            // 보낸 사람은 자기 메시지까지 읽은 것으로 둔다. 읽은 메시지를 알려 주지 않는 옛 앱을 위한 것이고, 읽은 시각은 뒤로 가지 않는다.
            Instant before = now.minus(MessageRules.PUSH_GAP);
            // 받는 사람의 푸시 시각을 한 문장으로 당겨 겹친 두 보내기 중 하나만 푸시를 맡는다.
            int due;
            if (starter) {
                conversations.sentByStarter(conversationId, now);
                due = conversations.claimRecipientPush(conversationId, now, before);
            } else {
                conversations.sentByRecipient(conversationId, now);
                due = conversations.claimStarterPush(conversationId, now, before);
            }
            return new Sent(message(created), true, due == 1, partner);
        }));
    }

    public void markRead(UUID me, UUID conversationId, UUID upTo, Instant now) {
        transaction.executeWithoutResult(status -> {
            DirectConversationEntity conversation = load(me, conversationId);
            boolean starter = conversation.starterUserId.equals(me);
            Instant readAt = upTo == null ? micros(now) : sentAt(conversationId, upTo);
            // 읽은 시각은 뒤로 가지 않는다(늦게 도착한 읽음 표시가 앞선 것을 덮지 않는다).
            if (starter) {
                conversations.starterRead(conversationId, readAt);
            } else {
                conversations.recipientRead(conversationId, readAt);
            }
        });
    }

    /** 이 대화의 메시지가 온 시각. 다른 대화의 것이거나 없으면 404 다. */
    private Instant sentAt(UUID conversationId, UUID messageId) {
        return messages.sentAt(conversationId, messageId)
                .orElseThrow(() -> new ApiException(404, "message_not_found"));
    }

    public long unreadTotal(UUID me) {
        return messages.unreadTotal(me, Instant.EPOCH);
    }

    private Map<UUID, Long> unreadBy(UUID me, List<UUID> ids) {
        Map<UUID, Long> result = new HashMap<>();
        messages.unreadBy(me, ids, Instant.EPOCH).forEach(row -> result.put(row.conversationId(), row.unread()));
        return result;
    }

    /** 대화마다 마지막 메시지. 같은 시각이 둘이면 id 가 큰 쪽이다. */
    private Map<UUID, Message> lastMessages(List<UUID> ids) {
        Map<UUID, Message> result = new HashMap<>();
        messages.lastMessages(ids).forEach(row -> result.put(row.conversationId, message(row)));
        return result;
    }

    private Sent replay(UUID me, UUID requestId, String fingerprint) {
        var previous = messages.previous(me, requestId);
        if (previous.isEmpty()) {
            return null;
        }
        DirectMessageEntity row = previous.getFirst();
        refuseIf(!fingerprint.equals(row.requestFingerprint.strip()), 422, "request_fingerprint_mismatch");
        return new Sent(message(row), false, false, null);
    }

    /** 내가 참여한 대화. 아니면 없는 것과 같은 404 다. */
    private DirectConversationEntity load(UUID me, UUID conversationId) {
        var rows = conversations.participating(me, conversationId);
        refuseIf(rows.isEmpty(), 404, "conversation_not_found");
        return rows.getFirst();
    }

    /**
     * 차단이 어느 쪽으로든 있으면 403 {@code message_blocked}. 사람 차단({@code user_blocks})과 0.1.0 전 게시판 차단을 함께 본다.
     */
    private void requireNotBlocked(UUID me, UUID partner) {
        refuseIf(blocking.blockedEitherWay(me, partner) || community.legacyBlockedEitherWay(me, partner),
                403, "message_blocked");
    }

    /** 두 계정 행을 id 순서로 잠근다. 같은 두 사람의 겹친 요청이 서로를 기다리며 멈추지 않게 순서를 고정한다. */
    private Pair lockPair(UUID me, UUID partner) {
        boolean meFirst = me.compareTo(partner) < 0;
        boolean firstActive = accounts.lockActive(meFirst ? me : partner);
        boolean secondActive = accounts.lockActive(meFirst ? partner : me);
        return new Pair(me, meFirst ? firstActive : secondActive, meFirst ? secondActive : firstActive);
    }

    private record Pair(UUID me, boolean meActive, boolean partnerActive) {
        boolean active(UUID who) {
            return who.equals(me) ? meActive : partnerActive;
        }
    }

    private static Conversation conversation(DirectConversationEntity row, UUID me) {
        boolean starter = row.starterUserId.equals(me);
        return new Conversation(
                row.getId(),
                row.starterUserId,
                row.recipientUserId,
                row.originPostId,
                starter ? row.starterReadAt : row.recipientReadAt,
                row.lastMessageAt,
                row.createdAt);
    }

    private static Message message(DirectMessageEntity row) {
        return new Message(row.getId(), row.conversationId, row.senderUserId, row.body, row.createdAt);
    }

    private static MessageCursor.Cursor decode(String cursor) {
        try {
            return MessageCursor.decode(cursor);
        } catch (IllegalArgumentException exception) {
            throw new ApiException(400, "invalid_cursor", exception);
        }
    }

    /** DB 의 timestamptz 는 마이크로초까지다. 응답과 다시 읽은 값이 같도록 미리 자른다. */
    private static Instant micros(Instant now) {
        return now.truncatedTo(ChronoUnit.MICROS);
    }

    private static <T> T required(T value) {
        return Objects.requireNonNull(value, "transaction returned no value");
    }

    /**
     * @param starterId 먼저 연 사람
     * @param myReadAt 보는 사람이 마지막으로 읽은 시각(없으면 {@code null})
     */
    record Conversation(UUID id, UUID starterId, UUID recipientId, UUID originPostId, Instant myReadAt,
            Instant lastMessageAt, Instant createdAt) {

        public UUID partnerOf(UUID me) {
            return starterId.equals(me) ? recipientId : starterId;
        }
    }

    record Message(UUID id, UUID conversationId, UUID senderId, String body, Instant createdAt) {
    }

    /** 목록의 한 줄. {@code last} 는 마지막 메시지다. */
    record Summary(Conversation conversation, Message last, long unread) {
    }

    record Started(Conversation conversation, boolean created) {
    }

    /** @param pushDue 받는 사람에게 푸시를 보낼 차례인가(같은 대화는 1분에 한 번) */
    record Sent(Message message, boolean created, boolean pushDue, UUID recipientId) {
    }

    record PageOf<T>(List<T> items, String nextCursor) {
    }
}
