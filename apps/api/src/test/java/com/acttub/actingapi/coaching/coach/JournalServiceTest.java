package com.acttub.actingapi.coaching.coach;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.platform.web.ApiException;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** 배우 일지 서비스(practice.journal, SOMA-720) — 배우 답은 그대로, 한 회차에 하나. */
class JournalServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ActorJournal.Answers ANSWERS = new ActorJournal.Answers(
            new ActorJournal.Feeling("떨렸어요", "  낮게 하니까 오히려 더 떨렸어요 "),
            new ActorJournal.Unknown(false, "앞 대사가 화난 건지 무서운 건지 모르겠어요"),
            new ActorJournal.Next(false, "앞 대사를 화난 버전이랑 무서운 버전으로 찍어 보기"),
            "소리 안 질러도 붙잡을 수 있다는 걸 처음 느꼈다");

    private final UUID userId = UUID.randomUUID();
    private final UUID practiceId = UUID.randomUUID();
    private final UUID conversationId = UUID.randomUUID();
    private final JournalRepository journals = mock(JournalRepository.class);
    private JournalRepository.Row saved;
    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final JournalService service = new JournalService(journals, conversations, JSON,
            Clock.fixed(Instant.parse("2026-10-23T03:00:00Z"), ZoneOffset.UTC), UUID::randomUUID);

    private void practiceWithConversation() {
        when(conversations.loadByPractice(any(), any()))
                .thenReturn(new ConversationRepository.Loaded(practiceId, conversationId, "closed", null));
        when(journals.find(userId, practiceId)).thenAnswer(call -> saved);
        when(journals.insert(any(), eq(userId), eq(practiceId), eq(conversationId), any(), any())).thenAnswer(call -> {
            if (saved != null) return false;
            Instant now = call.getArgument(5);
            saved = new JournalRepository.Row(call.getArgument(0), practiceId, conversationId, call.getArgument(4),
                    null, "ready", null, now, now, null, "evaluate", "서연");
            return true;
        });
        when(journals.update(eq(userId), eq(practiceId), any(), any(), any())).thenAnswer(call -> {
            if (saved == null) return null;
            Instant now = call.getArgument(4);
            saved = new JournalRepository.Row(saved.id(), practiceId, conversationId, call.getArgument(2),
                    call.getArgument(3), saved.draftStatus(), now, saved.createdAt(), now, saved.title(),
                    saved.purpose(), saved.roleName());
            return saved;
        });
    }

    @Test
    void createKeepsTheAnswersVerbatimAndLeavesTheDraftEmpty() {
        practiceWithConversation();

        JournalService.Created created = service.create(userId, practiceId, ANSWERS);

        assertThat(created.created()).isTrue();
        ActorJournal.View view = created.view();
        assertThat(view.draftStatus()).isEqualTo("ready");
        assertThat(view.draft()).isEqualTo(ActorJournal.Draft.empty());
        // 앞뒤 공백만 걷고 글은 그대로다.
        assertThat(view.answers().feeling().text()).isEqualTo("낮게 하니까 오히려 더 떨렸어요");
        assertThat(view.answers().unknown()).isEqualTo(ANSWERS.unknown());
        assertThat(view.answers().next()).isEqualTo(ANSWERS.next());
        assertThat(view.answers().review()).isEqualTo(ANSWERS.review());
        assertThat(view.conversationId()).isEqualTo(conversationId);
    }

    @Test
    void secondCreateReturnsTheFirstJournal() {
        practiceWithConversation();
        service.create(userId, practiceId, ANSWERS);

        JournalService.Created again = service.create(userId, practiceId, ActorJournal.Answers.empty());

        assertThat(again.created()).isFalse();
        assertThat(again.view().answers().review()).isEqualTo(ANSWERS.review());
    }

    @Test
    void skippedQuestionsStayEmpty() {
        practiceWithConversation();
        ActorJournal.View view = service.create(userId, practiceId, new ActorJournal.Answers(
                new ActorJournal.Feeling(" ", ""), new ActorJournal.Unknown(true, null), new ActorJournal.Next(false, " "), "")).view();

        assertThat(view.answers().feeling()).isNull();
        assertThat(view.answers().unknown()).isEqualTo(new ActorJournal.Unknown(true, null));
        assertThat(view.answers().next()).isNull();
        assertThat(view.answers().review()).isNull();
    }

    @Test
    void unknownPracticeAndMissingJournalAre404() {
        assertThatThrownBy(() -> service.create(userId, practiceId, ANSWERS))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("practice_not_found"));
        assertThatThrownBy(() -> service.find(userId, practiceId))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("journal_not_found"));
        assertThatThrownBy(() -> service.update(userId, practiceId, new JournalService.Edit(ANSWERS, ActorJournal.Draft.empty())))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getMessage()).contains("journal_not_found"));
    }

    @Test
    void editReplacesAnswersAndDropsBlankLines() {
        practiceWithConversation();
        service.create(userId, practiceId, ANSWERS);
        ActorJournal.View edited = service.update(userId, practiceId, new JournalService.Edit(
                new ActorJournal.Answers(ANSWERS.feeling(), ANSWERS.unknown(), new ActorJournal.Next(false, "준호를 보며 말하기"), "고친 후기"),
                new ActorJournal.Draft(List.of(new ActorJournal.PracticeItem("  ", "discussed"), new ActorJournal.PracticeItem("고친 연습", null)),
                        List.of(), List.of(new ActorJournal.FeedbackItem("고친 피드백", null, 31)))));

        assertThat(edited.answers().next().text()).isEqualTo("준호를 보며 말하기");
        assertThat(edited.answers().review()).isEqualTo("고친 후기");
        assertThat(edited.draft().practice()).containsExactly(new ActorJournal.PracticeItem("고친 연습", "discussed"));
        assertThat(edited.draft().feedback()).containsExactly(new ActorJournal.FeedbackItem("고친 피드백", "coach", 31));
        assertThat(edited.editedAt()).isNotNull();
    }

    @Test
    void cleanRejectsStackedCombiningMarks() {
        var answers = new ActorJournal.Answers(null, new ActorJournal.Unknown(false, "Z\u0325\u031c\u0318\u0316\u0323x"), null, null);
        assertThatThrownBy(() -> JournalService.clean(answers))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("unreadable_text");
    }
}
