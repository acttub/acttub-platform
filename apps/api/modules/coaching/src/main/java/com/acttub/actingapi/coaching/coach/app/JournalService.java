package com.acttub.actingapi.coaching.coach.app;

import java.time.Clock;
import java.util.UUID;
import java.util.function.Supplier;

import com.acttub.actingapi.coaching.coach.app.ActorJournal.Answers;
import com.acttub.actingapi.coaching.coach.app.ActorJournal.Draft;
import com.acttub.actingapi.coaching.coach.app.ActorJournal.View;
import com.acttub.actingapi.platform.text.InputCharset;
import com.acttub.actingapi.platform.web.ApiException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 배우 일지(practice.journal, SOMA-720) — 고정 질문 4개의 답을 받아 남기고, 읽고, 고친다.
 *
 * <p>만들기는 질문 화면이 있던 앱(1.1.2 이하)만 부른다. 배우의 답만 저장하고 자동 칸은 비워 둔다. 한 회차에 일지는 하나이고 다시
 * 만들지 않는다 — 같은 회차의 두 번째 요청은 이미 있는 일지를 돌려준다.
 */
public class JournalService {

    private final JournalRepository journals;
    private final ConversationRepository conversations;
    private final ObjectMapper json;
    private final Clock clock;
    private final Supplier<UUID> ids;

    public JournalService(JournalRepository journals, ConversationRepository conversations, ObjectMapper json, Clock clock,
            Supplier<UUID> ids) {
        this.journals = journals;
        this.conversations = conversations;
        this.json = json;
        this.clock = clock;
        this.ids = ids;
    }

    /** @param created 이번 요청이 새로 만들었다 */
    public record Created(View view, boolean created) {
    }

    /** 고친 일지. 배우의 답 전체와 자동 칸 전체를 받아 바꾼다 — 빈 글의 항목은 지운다. */
    public record Edit(Answers answers, Draft draft) {
    }

    public Created create(UUID userId, UUID practiceId, Answers answers) {
        ConversationRepository.Loaded loaded = conversations.loadByPractice(userId, practiceId);
        if (loaded == null) {
            throw new ApiException(404, "practice_not_found");
        }
        boolean created = journals.insert(ids.get(), userId, practiceId, loaded.conversationId(),
                write(ActorJournal.answersJson(json, clean(answers))), clock.instant());
        return new Created(view(journals.find(userId, practiceId)), created);
    }

    public View find(UUID userId, UUID practiceId) {
        JournalRepository.Row row = journals.find(userId, practiceId);
        if (row == null) {
            throw new ApiException(404, "journal_not_found");
        }
        return view(row);
    }

    public View update(UUID userId, UUID practiceId, Edit edit) {
        Draft draft = clean(edit.draft());
        JournalRepository.Row row = journals.update(userId, practiceId, write(ActorJournal.answersJson(json, clean(edit.answers()))),
                write(ActorJournal.draftJson(json, draft)), clock.instant());
        if (row == null) {
            throw new ApiException(404, "journal_not_found");
        }
        return view(row);
    }

    /** 앞뒤 공백만 걷는다 — 배우의 글은 고쳐 쓰지 않는다. 빈 글은 null 이고, 아무것도 없는 질문은 건너뛴 것(null)이다. */
    static Answers clean(Answers answers) {
        if (answers == null) return Answers.empty();
        ActorJournal.Feeling feeling = answers.feeling() == null ? null
                : new ActorJournal.Feeling(strip(answers.feeling().choice()), strip(answers.feeling().text()));
        if (feeling != null && feeling.choice() == null && feeling.text() == null) feeling = null;
        ActorJournal.Unknown unknown = answers.unknown() == null ? null
                : new ActorJournal.Unknown(answers.unknown().none(), strip(answers.unknown().text()));
        if (unknown != null && !unknown.none() && unknown.text() == null) unknown = null;
        ActorJournal.Next next = answers.next() == null ? null
                : new ActorJournal.Next(answers.next().undecided(), strip(answers.next().text()));
        if (next != null && !next.undecided() && next.text() == null) next = null;
        return new Answers(feeling, unknown, next, strip(answers.review()));
    }

    static Draft clean(Draft draft) {
        if (draft == null) return Draft.empty();
        return new Draft(
                draft.practice().stream().filter(item -> strip(item.text()) != null)
                        .map(item -> new ActorJournal.PracticeItem(strip(item.text()), item.basis() == null ? "discussed" : item.basis())).toList(),
                draft.character().stream().filter(item -> strip(item.text()) != null)
                        .map(item -> new ActorJournal.CharacterItem(item.aspect(), strip(item.text()))).toList(),
                draft.feedback().stream().filter(item -> strip(item.text()) != null)
                        .map(item -> new ActorJournal.FeedbackItem(strip(item.text()), item.giver() == null ? "coach" : item.giver(), item.at())).toList());
    }

    private static String strip(String value) {
        if (value == null) return null;
        InputCharset.require(value);
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    private View view(JournalRepository.Row row) {
        return new View(row.id(), row.practiceId(), row.conversationId(), ActorJournal.answersOf(read(row.answers())),
                row.draftStatus(), ActorJournal.draftOf(read(row.draft())), row.editedAt(), row.createdAt(), row.updatedAt(),
                row.title(), row.purpose(), row.roleName());
    }

    private JsonNode read(String text) {
        if (text == null) return null;
        try {
            return json.readTree(text);
        } catch (JacksonException malformed) {
            throw new IllegalStateException("stored journal is not JSON", malformed);
        }
    }

    private String write(JsonNode node) {
        try {
            return json.writeValueAsString(node);
        } catch (JacksonException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
