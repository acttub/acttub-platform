package com.acttub.actingapi.coaching.coach;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.CoachStoreFixture.Sent;
import com.acttub.actingapi.coaching.practice.PracticeOwners;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@CoachStoreTest
class CoachQueriesIT {
    @Autowired
    CoachStoreFixture.Tools tools;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    CoachProMemory past;
    @Autowired
    CoachVideoSource videos;
    @Autowired
    NotedPractices notes;
    @Autowired
    PracticeOwners owners;

    private UUID user;
    private UUID practice;

    @BeforeEach
    void setUp() {
        tools.reset();
        user = tools.member();
        practice = tools.practice(user);
    }

    @Test
    void ownerAndNoteAreSeparateQuestions() {
        assertThat(owners.owns(user, practice)).isTrue();
        assertThat(owners.owns(tools.member(), practice)).isFalse();
        assertThat(owners.owns(user, UUID.randomUUID())).isFalse();
        assertThat(notes.noted(practice)).isFalse();
        tools.note(tools.conversation(practice));
        assertThat(notes.noted(practice)).isTrue();
        assertThat(tools.sent(() -> notes.noted(practice)))
                .isEqualTo(new Sent(0, List.of("select coach_conversations,coach_notes")));
    }

    @Test
    void theVideoMustStillBelongToThePracticeOwner() {
        UUID video = UUID.randomUUID();
        assertThat(videos.find(user, practice)).isNull();
        jdbc.update("""
                INSERT INTO videos(id,user_id,object_key,content_type,byte_size,duration_ms)
                VALUES (?,?,'test/t.mp4','video/mp4',123,4000)
                """, video, user);
        jdbc.update("UPDATE practices SET video_id=?,face_mosaic=true WHERE id=?", video, practice);
        assertThat(videos.find(user, practice)).isEqualTo(new CoachVideoSource.Video("test/t.mp4", "video/mp4", null, true));
        assertThat(videos.find(tools.member(), practice)).isNull();
        assertThat(videos.find(user, UUID.randomUUID())).isNull();
        assertThat(tools.sent(() -> videos.find(user, practice)))
                .isEqualTo(new Sent(1, List.of("select practices,upload_intents,videos")));
        jdbc.update("UPDATE videos SET purged_at=now() WHERE id=?", video);
        assertThat(videos.find(user, practice)).isNull();
    }

    @Test
    void proReadsOnlyOtherRecentClosedRoundsAndKeepsTheLatestRating() {
        UUID older = tools.conversation(tools.practice(user));
        UUID visible = tools.conversation(tools.practice(user));
        UUID expired = tools.conversation(tools.practice(user));
        tools.note(tools.conversation(practice));
        tools.note(tools.conversation(tools.practice(tools.member())));
        tools.note(older);
        tools.note(expired);
        UUID note = tools.note(visible);
        jdbc.update("UPDATE coach_conversations SET closed_at=now()-interval '61 days' WHERE id=?", expired);
        jdbc.update("UPDATE coach_conversations SET closed_at=now()-interval '2 days' WHERE id=?", older);
        jdbc.update("UPDATE coach_notes SET corrections='[12,\"  \",\"고개\",\"손\"]' WHERE id=?", note);
        jdbc.update("""
                INSERT INTO note_ratings(id,user_id,practice_id,note_id,rating,request_id)
                SELECT ?,?,practice_id,?,'helpful',? FROM coach_conversations WHERE id=?
                """, UUID.randomUUID(), user, note, UUID.randomUUID(), visible);
        Instant at = jdbc.queryForObject("SELECT closed_at FROM coach_conversations WHERE id=?",
                OffsetDateTime.class, visible).toInstant();
        assertThat(past.recent(user, practice, 1)).containsExactly(new CoachProMemory.Past(
                at, "문 앞에서 돌아선다", "붙잡는 순간",
                "시선을 두고 찍어보세요", List.of("고개", "손"), "helpful"));
        assertThat(past.recent(user, practice, 10)).hasSize(2);
        assertThat(past.recent(tools.member(), practice, 1)).isEmpty();
        assertThat(tools.sent(() -> past.recent(user, practice, 1)))
                .isEqualTo(new Sent(0, List.of("select coach_conversations,coach_notes,note_ratings,practices")));
        assertThat(tools.sent(() -> past.recent(user, practice, 0))).isEqualTo(new Sent(0, List.of()));
    }
}
