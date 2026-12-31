package com.acttub.actingapi.community.message;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface DirectConversations extends Repository<DirectConversationEntity, UUID> {
    DirectConversationEntity saveAndFlush(DirectConversationEntity conversation);

    @Query("""
            select c from DirectConversationEntity c
            where (c.starterUserId = :me and c.recipientUserId = :partner)
               or (c.starterUserId = :partner and c.recipientUserId = :me)
            """)
    List<DirectConversationEntity> between(UUID me, UUID partner);

    @Query("select count(c) from DirectConversationEntity c where c.starterUserId = :me and c.createdAt >= :since")
    long openedSince(UUID me, Instant since);

    @Query("""
            select c from DirectConversationEntity c
            where c.id = :id and (c.starterUserId = :me or c.recipientUserId = :me)
            """)
    List<DirectConversationEntity> participating(UUID me, UUID id);

    String MINE = """
            select c from DirectConversationEntity c
            where (c.starterUserId = :me or c.recipientUserId = :me) and c.lastMessageAt is not null
            """;
    String RECENT_FIRST = " order by c.lastMessageAt desc, c.id desc";

    @Query(MINE + RECENT_FIRST)
    List<DirectConversationEntity> firstPage(UUID me, Limit limit);

    @Query(MINE + " and (c.lastMessageAt < :at or (c.lastMessageAt = :at and c.id < :after))" + RECENT_FIRST)
    List<DirectConversationEntity> before(UUID me, Instant at, UUID after, Limit limit);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DirectConversationEntity c set c.lastMessageAt = :now,
                c.starterReadAt = greatest(coalesce(c.starterReadAt, :now), :now)
            where c.id = :id
            """)
    void sentByStarter(UUID id, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DirectConversationEntity c set c.lastMessageAt = :now,
                c.recipientReadAt = greatest(coalesce(c.recipientReadAt, :now), :now)
            where c.id = :id
            """)
    void sentByRecipient(UUID id, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DirectConversationEntity c set c.recipientPushedAt = :now
            where c.id = :id and (c.recipientPushedAt is null or c.recipientPushedAt <= :before)
            """)
    int claimRecipientPush(UUID id, Instant now, Instant before);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DirectConversationEntity c set c.starterPushedAt = :now
            where c.id = :id and (c.starterPushedAt is null or c.starterPushedAt <= :before)
            """)
    int claimStarterPush(UUID id, Instant now, Instant before);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DirectConversationEntity c set c.starterReadAt = :readAt
            where c.id = :id and (c.starterReadAt is null or c.starterReadAt < :readAt)
            """)
    void starterRead(UUID id, Instant readAt);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update DirectConversationEntity c set c.recipientReadAt = :readAt
            where c.id = :id and (c.recipientReadAt is null or c.recipientReadAt < :readAt)
            """)
    void recipientRead(UUID id, Instant readAt);
}
