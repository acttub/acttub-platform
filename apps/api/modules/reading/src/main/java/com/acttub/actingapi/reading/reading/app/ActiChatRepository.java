package com.acttub.actingapi.reading.reading.app;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 액티한테 질문하기(reading.acti-chat, SOMA-1423)가 저장소에 요구하는 것 — {@code acti_chat_messages} 한 줄이 메시지 하나다.
 *
 * <p>질문(actor)을 먼저 넣고 모델이 답하면 같은 request_id 로 답(acti)을 넣는다. 답이 없는 질문은 아직 기다리는 중이다. 모든 읽기·쓰기는
 * 그 사람의 줄만 본다.
 */
public interface ActiChatRepository {

    String ACTOR = "actor";
    String ACTI = "acti";

    /** 같은 request_id 의 줄(질문, 있으면 답). 없으면 비어 있다. */
    List<Row> byRequest(UUID userId, UUID requestId);

    /** 없으면 {@code null}. */
    Row find(UUID userId, UUID id);

    /**
     * 답이 있는 질문과 답만, 새것부터 {@code limit} 개. {@code beforeSeq} 가 있으면 그보다 앞의 것만이다. 답을 기다리는 질문은 뺀다.
     */
    List<Row> page(UUID userId, Long beforeSeq, int limit);

    /** {@code since} 뒤에 넣은 질문 수(기다리는 중 포함) — 하루 한도. */
    int countQuestionsSince(UUID userId, Instant since);

    enum Admission {
        ADMITTED,
        /** 오늘 질문이 한도에 닿았다. 넣지 않았다. */
        OVER_LIMIT,
        /** 같은 request_id 의 질문이 이미 있다. 넣지 않았다. */
        CONFLICT,
        /** 계정이 활성이 아니다(탈퇴와 겹쳤다). 넣지 않았다. */
        INACTIVE
    }

    /**
     * 사람 행을 잠그고 한도를 센 뒤 질문을 넣는다 — 한 트랜잭션이라 같은 사람의 겹친 질문도 한도를 넘지 않는다.
     *
     * @param since 오늘이 시작한 시각(한국 시간 자정)
     */
    Admission admit(UUID userId, NewMessage question, Instant since, int limit);

    /** 답을 넣는다. 사람 행을 잠그고 활성인지 다시 본다 — 활성이 아니면 넣지 않고 {@code false}. */
    boolean insertAnswer(UUID userId, NewMessage answer);

    /** 답이 없는 질문을 지운다(모델 실패, 버려진 질문). 답이 있으면 지우지 않는다. */
    void deleteQuestion(UUID userId, UUID id);

    /**
     * @param reply 답의 구조 JSON(말풍선·보기·인용). 질문은 {@code null}
     */
    record NewMessage(
            UUID id,
            UUID requestId,
            String role,
            String body,
            String reply,
            UUID scriptId,
            UUID replyToLineId,
            Instant createdAt) {
    }

    /**
     * @param seq 넣은 차례 — 기록의 순서와 커서
     * @param scriptTitle 붙인 대본의 제목. 대본이 없거나 지워졌으면 {@code null}
     */
    record Row(
            UUID id,
            long seq,
            UUID requestId,
            String role,
            String body,
            String reply,
            UUID scriptId,
            String scriptTitle,
            UUID replyToLineId,
            Instant createdAt) {

        public boolean actor() {
            return ACTOR.equals(role);
        }
    }
}
