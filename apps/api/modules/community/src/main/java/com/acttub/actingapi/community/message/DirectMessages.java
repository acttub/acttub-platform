package com.acttub.actingapi.community.message;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface DirectMessages extends Repository<DirectMessageEntity, UUID> {
    DirectMessageEntity saveAndFlush(DirectMessageEntity message);

    String IN_CONVERSATION = "select m from DirectMessageEntity m where m.conversationId = :conversation";
    String RECENT_FIRST = " order by m.createdAt desc, m.id desc";

    @Query(IN_CONVERSATION + RECENT_FIRST)
    List<DirectMessageEntity> firstPage(UUID conversation, Limit limit);

    @Query(IN_CONVERSATION + " and (m.createdAt < :at or (m.createdAt = :at and m.id < :after))" + RECENT_FIRST)
    List<DirectMessageEntity> before(UUID conversation, Instant at, UUID after, Limit limit);

    @Query("select count(m) from DirectMessageEntity m where m.senderUserId = :me and m.createdAt >= :since")
    long sentSince(UUID me, Instant since);

    @Query("select m.createdAt from DirectMessageEntity m where m.id = :id and m.conversationId = :conversation")
    Optional<Instant> sentAt(UUID conversation, UUID id);

    @Query("select m from DirectMessageEntity m where m.senderUserId = :me and m.requestId = :request")
    List<DirectMessageEntity> previous(UUID me, UUID request);

    /**
     * 대화 {@code c} 에서 내가 아직 읽지 않은 상대의 메시지 {@code m}. 내가 읽은 시각을 값 하나로 만들어 메시지 시각과 견준다 — 두 자리를
     * {@code or} 로 견주면 색인으로 새 메시지만 찾지 못하고 대화의 메시지를 모두 읽는다.
     */
    String UNREAD = """
            m.conversationId = c.id and m.senderUserId <> :me
            and m.createdAt > coalesce(case when c.starterUserId = :me then c.starterReadAt else c.recipientReadAt end, :beginning)
            """;

    @Query("""
            select count(m) from DirectConversationEntity c, DirectMessageEntity m
            where (c.starterUserId = :me or c.recipientUserId = :me) and
            """ + UNREAD)
    long unreadTotal(UUID me, Instant beginning);

    record Count(UUID conversationId, long unread) {}

    @Query("""
            select new com.acttub.actingapi.community.message.DirectMessages$Count(m.conversationId, count(m))
            from DirectConversationEntity c, DirectMessageEntity m
            where c.id in :ids and
            """ + UNREAD + " group by m.conversationId")
    List<Count> unreadBy(UUID me, List<UUID> ids, Instant beginning);

    @Query("""
            select m from DirectConversationEntity c, DirectMessageEntity m
            where c.id in :ids
              and m.id = (select x.id from DirectMessageEntity x where x.conversationId = c.id
                          order by x.createdAt desc, x.id desc limit 1)
            """)
    List<DirectMessageEntity> lastMessages(List<UUID> ids);
}
