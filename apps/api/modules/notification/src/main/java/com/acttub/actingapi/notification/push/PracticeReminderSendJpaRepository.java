package com.acttub.actingapi.notification.push;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.profile.YearOldRecords;
import jakarta.persistence.Tuple;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** {@code practice_reminder_sends} 를 읽고 쓰는 문장. 선점은 한 문장이다(apps/api/CONTRACT.md §5-9). */
interface PracticeReminderSendJpaRepository
        extends Repository<PracticeReminderSendEntity, PracticeReminderSendId>, YearOldRecords {

    record KindCount(String kind, Long sent) {}

    record TemplateDay(String templateId, LocalDate day) {}

    /**
     * 대상 없는 {@code ON CONFLICT DO NOTHING} — 기본 키(회원·날·칸)와 대화 부분 유니크 인덱스 어느 쪽과 겹쳐도 0행이다. 영향 행
     * 수가 1 이면 선점한 것이다. {@code sent_at} 은 싣지 않아 DB 기본값(now())이 들어간다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into PracticeReminderSendEntity (userId, day, slot, kind, skippedDays, templateId, conversationId)
            values (:userId, :day, :slot, :kind, :skippedDays, :templateId, :conversationId)
            on conflict do nothing
            """)
    int claim(UUID userId, LocalDate day, String slot, String kind, int skippedDays, String templateId,
            UUID conversationId);

    @Query("""
            select new com.acttub.actingapi.notification.push.PracticeReminderSendJpaRepository$KindCount(
                s.kind, count(s))
            from PracticeReminderSendEntity s
            where s.userId = :userId and s.day >= :since
            group by s.kind
            """)
    List<KindCount> countByKindSince(UUID userId, LocalDate since);

    @Query("""
            select new com.acttub.actingapi.notification.push.PracticeReminderSendJpaRepository$TemplateDay(
                s.templateId, max(s.day))
            from PracticeReminderSendEntity s
            where s.userId = :userId and s.day >= :since
            group by s.templateId
            """)
    List<TemplateDay> lastDayByTemplateSince(UUID userId, LocalDate since);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PracticeReminderSendEntity s where s.day < :before and s.conversationId is null")
    int deleteUnlinkedBefore(LocalDate before);

    /** 이어 하기를 권한 기록은 남긴다 — 한 대화에 한 번만 권한다({@code uq_practice_reminder_resume_conversation}). */
    @Override
    @Transactional
    default int deleteBefore(Instant before) {
        return deleteUnlinkedBefore(PracticeReminderPolicy.kstDate(before));
    }

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from PracticeReminderSendEntity s where s.userId = :userId")
    void deleteForUser(UUID userId);

    @NativeQuery("""
            WITH events AS NOT MATERIALIZED (
                SELECT user_id, created_at AS at, 'coaching' AS kind FROM videos
                UNION ALL SELECT user_id, created_at, 'coaching' FROM practices
                UNION ALL SELECT p.user_id, m.created_at, 'coaching' FROM coach_messages m
                  JOIN coach_conversations c ON c.id=m.conversation_id
                  JOIN practices p ON p.id=c.practice_id
                UNION ALL SELECT user_id, started_at, 'reading' FROM reading_sessions
                UNION ALL SELECT user_id, updated_at, 'reading' FROM reading_sessions
                UNION ALL SELECT user_id, created_at, 'reading' FROM reading_recordings
                UNION ALL SELECT user_id, updated_at, 'reading' FROM line_memorization
            ),
            eligible AS (
                SELECT u.id AS user_id, u.created_at AS signup_at
                FROM users u
                JOIN user_profiles profile ON profile.user_id=u.id
                WHERE u.status='active' AND profile.notify_evening_reminder
                  AND EXISTS (SELECT 1 FROM push_tokens t WHERE t.user_id=u.id)
            ),
            recent AS MATERIALIZED (
                SELECT e.user_id, e.at, e.kind
                FROM events e JOIN eligible el ON el.user_id=e.user_id
                WHERE e.at>=:windowStart
            ),
            practiced AS (
                SELECT DISTINCT ON (r.user_id) r.user_id, (r.at AT TIME ZONE 'Asia/Seoul')::date AS last_day,
                       min(r.at) OVER (PARTITION BY r.user_id, (r.at AT TIME ZONE 'Asia/Seoul')::date) AS first_at,
                       r.kind AS last_kind
                FROM recent r
                ORDER BY r.user_id, r.at DESC
            ),
            never AS (
                SELECT el.user_id, (el.signup_at AT TIME ZONE 'Asia/Seoul')::date AS last_day,
                       el.signup_at AS first_at, CAST(NULL AS text) AS last_kind
                FROM eligible el
                WHERE el.signup_at>=:windowStart
                  AND NOT EXISTS (SELECT 1 FROM events e WHERE e.user_id=el.user_id)
            ),
            pick AS (SELECT * FROM practiced UNION ALL SELECT * FROM never)
            SELECT pick.user_id, to_char(pick.last_day,'YYYY-MM-DD') AS last_day, pick.first_at, pick.last_kind,
                   (pick.last_kind IS NULL) AS never_practiced,
                   (pick.last_kind IS NOT NULL AND pick.last_day=CAST(:today AS date)) AS practiced_today,
                   COALESCE((SELECT string_agg(s.slot,',') FROM practice_reminder_sends s
                             WHERE s.user_id=pick.user_id AND s.day=CAST(:today AS date)),'') AS sent_slots
            FROM pick
            ORDER BY pick.user_id
            """)
    List<Tuple> candidates(String today, OffsetDateTime windowStart);

    @NativeQuery("""
            SELECT DISTINCT to_char(x.d,'YYYY-MM-DD') AS day FROM (
                SELECT (p.created_at AT TIME ZONE 'Asia/Seoul')::date AS d FROM practices p
                WHERE p.user_id=:userId AND p.created_at>=:since
                  AND EXISTS (SELECT 1 FROM coach_conversations c JOIN coach_notes n ON n.conversation_id=c.id
                              WHERE c.practice_id=p.id)
                UNION ALL
                SELECT (s.started_at AT TIME ZONE 'Asia/Seoul')::date FROM reading_sessions s
                WHERE s.user_id=:userId AND s.status='completed' AND s.started_at>=:since
                UNION ALL
                SELECT (e.created_at AT TIME ZONE 'Asia/Seoul')::date FROM challenge_entries e
                WHERE e.user_id=:userId AND e.created_at>=:since AND e.deleted_at IS NULL AND e.status<>'deleted'
            ) x
            """)
    List<String> countedPracticeDays(UUID userId, OffsetDateTime since);

    @NativeQuery("""
            SELECT c.id AS conversation_id, p.id AS practice_id, c.status, p.title AS practice_title,
                   EXISTS (SELECT 1 FROM practice_reminder_sends r WHERE r.conversation_id=c.id) AS reminded,
                   last.role AS last_role, last.text AS last_text,
                   EXISTS (SELECT 1 FROM coach_messages a WHERE a.conversation_id=c.id AND a.role='actor') AS answered
            FROM coach_conversations c
            JOIN practices p ON p.id=c.practice_id
            JOIN practices root ON root.id=p.root_id
            CROSS JOIN LATERAL (
                SELECT m.role, m.text FROM coach_messages m
                WHERE m.conversation_id=c.id ORDER BY m.turn_index DESC LIMIT 1
            ) last
            WHERE p.user_id=:userId AND root.hidden_at IS NULL AND p.legacy_hidden_at IS NULL
            ORDER BY c.created_at DESC
            LIMIT 1
            """)
    List<Tuple> latestOpenQuestion(UUID userId);

    @NativeQuery("""
            SELECT p.id AS practice_id, p.title AS practice_title, n.kind, n.next_take,
                   NULLIF(btrim(CAST(j.answers AS jsonb)->'next'->>'text'), '') AS journal_next
            FROM coach_notes n
            JOIN coach_conversations c ON c.id=n.conversation_id
            JOIN practices p ON p.id=c.practice_id
            JOIN practices root ON root.id=p.root_id
            LEFT JOIN actor_journals j ON j.practice_id=p.id
            WHERE p.user_id=:userId AND root.hidden_at IS NULL AND p.legacy_hidden_at IS NULL
              AND n.fallback=false
            ORDER BY n.created_at DESC
            LIMIT 1
            """)
    List<Tuple> latestHomework(UUID userId);

    @NativeQuery("""
            SELECT v.id FROM videos v
            WHERE v.user_id=:userId AND v.purged_at IS NULL AND v.created_at>=:since
              AND NOT EXISTS (SELECT 1 FROM practices p WHERE p.video_id=v.id)
              AND NOT EXISTS (SELECT 1 FROM challenge_entries e WHERE e.video_id=v.id)
            ORDER BY v.created_at DESC, v.id DESC
            LIMIT 1
            """)
    UUID latestPendingVideo(UUID userId, OffsetDateTime since);

    @NativeQuery("""
            SELECT s.id FROM scripts s
            WHERE s.user_id=:userId AND s.created_at>=:since AND s.source<>'sample'
              AND NOT EXISTS (SELECT 1 FROM reading_sessions r WHERE r.script_id=s.id)
            ORDER BY s.created_at DESC, s.id DESC
            LIMIT 1
            """)
    UUID latestUnreadScript(UUID userId, OffsetDateTime since);
}
