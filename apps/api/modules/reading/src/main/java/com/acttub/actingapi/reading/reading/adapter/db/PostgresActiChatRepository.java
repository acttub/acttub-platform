package com.acttub.actingapi.reading.reading.adapter.db;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountRowLock;
import com.acttub.actingapi.reading.reading.app.ActiChatRepository;
import com.acttub.actingapi.reading.reading.schema.ActiChatMessageEntity;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 액티한테 질문하기의 Postgres 구현 — {@code acti_chat_messages} (V127). 문장은 {@link ActiChatMessageJpaRepository} 에 있다.
 *
 * <p>사람({@code users})에 ON DELETE CASCADE, 붙인 대본·답장한 줄에 ON DELETE SET NULL 로 매달린다. 질문은 사람 행을 잠근 트랜잭션에서
 * 한도를 세고 넣어 겹친 질문도 한도를 넘지 않는다. 답은 사람 행을 다시 잠그고 활성일 때만 넣는다(탈퇴가 먼저 끝났으면 넣지 않는다).
 */
@Repository
class PostgresActiChatRepository implements ActiChatRepository {

    private final ActiChatMessageJpaRepository rows;
    private final AccountRowLock accountRows;
    private final TransactionTemplate transaction;

    PostgresActiChatRepository(ActiChatMessageJpaRepository rows, AccountRowLock accountRows,
            PlatformTransactionManager transactionManager) {
        this.rows = rows;
        this.accountRows = accountRows;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    public List<Row> byRequest(UUID userId, UUID requestId) {
        return rows.byRequest(userId, requestId).stream().map(PostgresActiChatRepository::row).toList();
    }

    @Override
    public Row find(UUID userId, UUID id) {
        return rows.find(userId, id).stream().map(PostgresActiChatRepository::row).findFirst().orElse(null);
    }

    @Override
    public List<Row> page(UUID userId, Long beforeSeq, int limit) {
        List<Object[]> found = beforeSeq == null
                ? rows.latest(userId, Limit.of(limit))
                : rows.before(userId, beforeSeq, Limit.of(limit));
        return found.stream().map(PostgresActiChatRepository::row).toList();
    }

    @Override
    public int countQuestionsSince(UUID userId, Instant since) {
        return (int) rows.countQuestionsSince(userId, since);
    }

    @Override
    public Admission admit(UUID userId, NewMessage question, Instant since, int limit) {
        return transaction.execute(tx -> {
            if (!accountRows.lockActive(userId)) {
                return Admission.INACTIVE;
            }
            if (rows.countQuestionsSince(userId, since) >= limit) {
                return Admission.OVER_LIMIT;
            }
            return insert(userId, question) == 1 ? Admission.ADMITTED : Admission.CONFLICT;
        });
    }

    @Override
    public boolean insertAnswer(UUID userId, NewMessage answer) {
        return Boolean.TRUE.equals(transaction.execute(tx -> accountRows.lockActive(userId) && insert(userId, answer) == 1));
    }

    @Override
    public void deleteQuestion(UUID userId, UUID id) {
        transaction.execute(tx -> rows.deleteQuestion(userId, id));
    }

    /**
     * 사람 행을 잡은 뒤 붙인 대본 행을 읽기로 잡는다(대본 삭제와 같은 사람 → 대본 차례). 그사이 대본이나 줄이 지워졌으면 연결 없이
     * 넣는다 — 지워진 대본은 어차피 연결을 비운다(ON DELETE SET NULL).
     */
    private int insert(UUID userId, NewMessage message) {
        UUID scriptId = message.scriptId();
        UUID lineId = message.replyToLineId();
        if (scriptId != null && rows.lockScript(userId, scriptId).isEmpty()) {
            scriptId = null;
        }
        if (lineId != null && (scriptId == null || rows.countLine(scriptId, lineId) == 0)) {
            lineId = null;
        }
        return rows.insert(message.id(), userId, message.requestId(), message.role(), message.body(), message.reply(),
                scriptId, lineId, message.createdAt());
    }

    private static Row row(Object[] found) {
        ActiChatMessageEntity entity = (ActiChatMessageEntity) found[0];
        return new Row(entity.getId(), entity.getSeq(), entity.getRequestId(), entity.getRole(), entity.getBody(), entity.getReply(),
                entity.getScriptId(), (String) found[1], entity.getReplyToLineId(), entity.getCreatedAt());
    }
}
