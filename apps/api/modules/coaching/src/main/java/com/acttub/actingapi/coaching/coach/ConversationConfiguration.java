package com.acttub.actingapi.coaching.coach;

import java.time.Clock;
import java.util.UUID;

import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.observability.LlmTelemetry;
import com.google.genai.Client;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import tools.jackson.databind.ObjectMapper;

/**
 * 코치 대화의 조립. 코치({@link Coach})를 대화 저장소와 잇는다.
 */
@Configuration
class ConversationConfiguration {

    /** 객체 저장소가 없는 곳(로컬·시험 기본 설정)에는 코치가 없다. dev·운영은 늘 있다. */
    private static final Coach NO_COACH = (session, actorText, operationId, stream) -> {
        throw new IllegalStateException("coaching needs the direct video coach; object storage is not configured");
    };

    @Bean
    JournalService journalService(
            JournalRepository journals,
            ConversationRepository conversations,
            ObjectMapper json,
            Clock clock) {
        return new JournalService(journals, conversations, json, clock, UUID::randomUUID);
    }

    /** Pro 「대사별로 본 것」(SOMA-900). 끄면(ACTTUB_COACH_NOTE_DETAIL=false) 아무것도 쓰지 않는다. */
    @Bean(destroyMethod = "close")
    LineNoteWriter lineNoteWriter(
            ConversationRepository conversations,
            Client client,
            ObjectProvider<CoachPro> pro,
            FailureReporter failureReporter,
            LlmTelemetry telemetry,
            @Value("${ACTTUB_COACH_NOTE_DETAIL:true}") boolean enabled,
            @Value("${ACTTUB_COACH_NOTE_DETAIL_MODEL:gemini-3.1-pro-preview}") String model) {
        return LineNoteWriter.withOwnExecutor(
                enabled,
                pro.getIfAvailable(() -> CoachPro.NONE),
                new GeminiLineNoteModel(client, model),
                conversations,
                failureReporter,
                telemetry);
    }

    /**
     * 종료 알림은 선택이다 — {@code memory} 가 구현을 내지만, 없어도 대화는 돌아야 한다
     * ({@code AnalysisCompletionListener} 와 같은 형태).
     */
    @Bean
    ConversationService conversationService(
            ConversationRepository conversations,
            ObjectProvider<Coach> coach,
            Clock clock,
            ObjectProvider<ConversationClosedListener> closedListener,
            CoachProfile profiles,
            CoachMemory memory,
            FailureReporter failureReporter,
            LineNoteWriter lineNotes,
            ObjectProvider<CoachFreeReplies> freeReplies) {
        // 듣는 쪽이 둘이다 — memory(배우 기억)와 invite(친구 초대 첫 연습, SOMA-865).
        return new ConversationService(conversations, coach.getIfAvailable(() -> NO_COACH), clock,
                ConversationClosedListener.all(closedListener.orderedStream().toList()),
                profiles, memory, failureReporter, lineNotes, freeReplies.getIfAvailable(() -> CoachFreeReplies.NONE));
    }

    /**
     * 분석이 끝나면 첫 질문을 미리 쓴다(SOMA-780). false 면 예전처럼 앱의 시작 요청이 올 때 쓴다(롤백). 분석이 끝난 것을 듣는
     * 것 가운데 맨 먼저 부른다 — 완료 알림은 바깥(Expo)의 답을 기다려서, 뒤에 두면 그만큼 첫 질문이 늦다.
     */
    @Bean(destroyMethod = "close")
    @Order(0)
    @ConditionalOnProperty(
            name = "ACTTUB_COACH_FIRST_QUESTION_PREWRITE", havingValue = "true", matchIfMissing = true)
    CoachFirstQuestionPrewriter coachFirstQuestionPrewriter(
            ConversationService conversations) {
        return new CoachFirstQuestionPrewriter(conversations);
    }
}
