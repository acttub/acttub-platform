package com.acttub.actingapi.reading.reading.adapter.db;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.reading.reading.schema.ActiChatMessageEntity;
import com.acttub.actingapi.reading.reading.schema.ScriptEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * {@code acti_chat_messages} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). 읽기는 붙인 대본의 제목을 함께 읽는다(대본이 지워졌으면
 * {@code script_id} 가 이미 비어 제목도 없다). 겹친 질문은 (사람, 요청 id, 역할) 유일 제약이 가른다.
 */
interface ActiChatMessageJpaRepository extends Repository<ActiChatMessageEntity, UUID> {

    @Query("""
            select m, s.title from ActiChatMessageEntity m left join ScriptEntity s on s.id = m.scriptId
            where m.userId = :userId and m.requestId = :requestId
            order by m.seq
            """)
    List<Object[]> byRequest(UUID userId, UUID requestId);

    @Query("""
            select m, s.title from ActiChatMessageEntity m left join ScriptEntity s on s.id = m.scriptId
            where m.userId = :userId and m.id = :id
            """)
    List<Object[]> find(UUID userId, UUID id);

    /** 답이 있는 질문과 답만, 새것부터. */
    @Query("""
            select m, s.title from ActiChatMessageEntity m left join ScriptEntity s on s.id = m.scriptId
            where m.userId = :userId
              and (m.role = 'acti' or exists (
                    select 1 from ActiChatMessageEntity a
                    where a.userId = m.userId and a.requestId = m.requestId and a.role = 'acti'))
            order by m.seq desc
            """)
    List<Object[]> latest(UUID userId, Limit limit);

    @Query("""
            select m, s.title from ActiChatMessageEntity m left join ScriptEntity s on s.id = m.scriptId
            where m.userId = :userId and m.seq < :beforeSeq
              and (m.role = 'acti' or exists (
                    select 1 from ActiChatMessageEntity a
                    where a.userId = m.userId and a.requestId = m.requestId and a.role = 'acti'))
            order by m.seq desc
            """)
    List<Object[]> before(UUID userId, long beforeSeq, Limit limit);

    @Query("""
            select count(*) from ActiChatMessageEntity m
            where m.userId = :userId and m.role = 'actor' and m.createdAt >= :since
            """)
    long countQuestionsSince(UUID userId, Instant since);

    /**
     * 대본 행을 읽기로 잠근다({@code for share}). 대본 삭제·줄 지우기는 대본 행을 쓰기로 잡으므로 이 트랜잭션이 끝날 때까지 기다린다.
     * 비었으면 대본이 이미 지워졌다.
     */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select s from ScriptEntity s where s.id = :scriptId and s.userId = :userId")
    List<ScriptEntity> lockScript(UUID userId, UUID scriptId);

    @Query("select count(*) from ScriptLineEntity l where l.id = :lineId and l.scriptId = :scriptId")
    long countLine(UUID scriptId, UUID lineId);

    /** 같은 (사람, 요청 id, 역할) 이 있으면 0행이다. 함께 넣는 다른 트랜잭션이 있으면 그 커밋을 기다렸다가 판정한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ActiChatMessageEntity (id, userId, requestId, role, body, reply, scriptId, replyToLineId, createdAt)
            values (:id, :userId, :requestId, :role, :body, :reply, :scriptId, :replyToLineId, :createdAt)
            on conflict (userId, requestId, role) do nothing
            """)
    int insert(UUID id, UUID userId, UUID requestId, String role, String body, String reply, UUID scriptId, UUID replyToLineId,
            Instant createdAt);

    /** 답이 없는 질문만 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            delete from ActiChatMessageEntity m
            where m.userId = :userId and m.id = :id and m.role = 'actor'
              and not exists (
                    select 1 from ActiChatMessageEntity a
                    where a.userId = m.userId and a.requestId = m.requestId and a.role = 'acti')
            """)
    int deleteQuestion(UUID userId, UUID id);
}
