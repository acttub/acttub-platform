package com.acttub.actingapi.flyway;

import static com.acttub.actingapi.flyway.FlywaySupport.connect;
import static com.acttub.actingapi.flyway.FlywaySupport.dataSource;
import static com.acttub.actingapi.flyway.FlywaySupport.scalar;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.acttub.actingapi.support.PostgresContainerSupport;
import com.acttub.actingapi.support.SchemaFingerprint;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * <b>되돌릴 수 있는가</b> — 0.1.0 스키마가 올라간 DB 에서 직전 태그의 서버가 그대로 뜨고 옛 자료를 읽는지를
 * 스키마로 못박는다 (specs/practice 「0.1.0 스키마 전환」, BRANCHING-STRATEGY 「DB와 배포 안전성」).
 *
 * <p>롤백은 <b>Flyway 를 되감는 것이 아니다.</b> 되감을 수 없으므로(내리기 마이그레이션이 없다) 대신
 * "새 것을 더하기만 한다" 를 지킨다. 그러면 옛 서버는 자기가 아는 표만 보고 새 표는 존재조차 모른다.
 *
 * <p>여기서 보는 것 둘:
 *
 * <ol>
 *   <li><b>옛 표의 모양이 한 칸도 바뀌지 않았다</b> — V13(0.1.0 직전)까지 적용한 DB 와 전부 적용한 DB 의
 *       fingerprint 를 옛 표만 추려 견준다. 하나라도 다르면 옛 서버의 {@code validate} 가 죽는다.</li>
 *   <li><b>새 표는 더해지기만 했다</b> — 표가 늘기만 하고 사라지지 않았다. Hibernate 의 {@code validate}
 *       는 <b>매핑이 없는 여분 표를 보지 않으므로</b>(이 저장소의 모든 @SpringBootTest 가 매 실행 증명한다 —
 *       {@code EntityMappingIT.AWAITING_MAPPING} 의 표들이 매핑 없이 존재한다) 그 여분은 부팅을 막지 못한다.</li>
 * </ol>
 *
 * <p>사람이 따로 밟아야 하는 절차(직전 태그 이미지를 띄워 옛 화면으로 읽기)는 보고서에 적는다 — 그것은
 * 배포 파이프라인의 일이고 여기서 재현할 수 있는 것은 스키마까지다.
 */
class PracticeRollbackCompatibilityTest {

    /** 0.1.0 이 넓히기를 시작하기 직전의 판. 이 뒤로는 <b>더하기만</b> 했다. */
    private static final String BEFORE_ONE_ZERO = "13";

    /**
     * 롤백한 옛 서버가 읽어야 하는 표들. 0.1.0 이 새로 만든 표와 {@code flyway_schema_history} 만 빼면
     * 나머지는 전부 여기 든다 — 굳이 이름을 적는 것은 "무엇이 옛 것인가" 가 이 검사의 전제이기 때문이다.
     */
    private static final List<String> NEW_IN_ONE_ZERO = List.of(
            "videos", "video_transcripts", "practices", "analyses", "coach_conversations",
            "coach_messages", "coach_notes", "actor_memories", "practice_feedback", "ai_jobs",
            "practice_migration_entries", "challenges", "challenge_entries", "entry_likes", "user_blocks",
            "entry_view_events", "entry_ranking_snapshots", "entry_saves", "entry_comments", "entry_reports",
            "entry_ai_reports", "notifications", "notification_pushes", "note_ratings",
            "reading_voice_cache", "reading_voice_usage", "user_signup_attributions",
            "app_posters", "script_imports", "script_uploads", "audition_postings", "user_discovery_answers",
            "reading_session_ratings", "user_active_days", "user_airbridge_device_lookups",
            "practice_reminder_sends", "reading_pronunciation_reports",
            "script_cocreations", "actor_journals", "reading_examples", "support_inquiries", "billing_subscriptions",
            "billing_checkouts", "billing_payments", "billing_pro_grants", "ads", "ad_events", "ad_serves", "ad_settings",
            "push_opens", "ad_slot_switches", "reading_recording_retranscripts", "blog_posts",
            "practice_deletion_marks", "deleted_practice_videos", "community_post_images", "app_min_versions",
            "coaching_rewards", "invite_codes", "invite_redemptions", "direct_conversations", "direct_messages",
            "push_tickets", "community_post_videos", "community_partner_recruitments");

    @Test
    @DisplayName("0.1.0 은 옛 표를 한 칸도 바꾸지 않았다 — 은퇴한 옛 구조를 지운 V96·V99·V110, 예약 장부에 더한 NULL 허용 컬럼 셋과 users 의 둘, "
            + "리딩 회차의 멈춤을 없앤 V31·말한 것을 더한 V32·대본의 NULL 허용 같은 글 해시(V33)·배역의 NULL 허용 성별·나이대(V42)·대사 줄의 NULL 허용 말·소리 낼 글(V45)·배역의 NULL 허용 묶음(V50)·배역의 기본값 있는 이름 없음 표시(V51)·동의 결정 값에서 revoked 를 뺀 V93·외래 키의 삭제 동작과 장부의 NULL 허용 계정(V104)·신원의 NULL 허용 애플 이전 칸(V113)·로그인 토큰의 NULL 허용 버린 시각(V130)·색인 더하기와 지우기(V136·V143·V153·V157)·대사 차례의 유일 제약이 검사되는 때(V154) 말고는 V13 의 모양 그대로다")
    void expandingToOneZeroLeavesEveryLegacyTableUntouched() throws Exception {
        List<String> before = fingerprintAt(BEFORE_ONE_ZERO);
        List<String> after = fingerprintAt(null);

        List<String> legacyBefore = legacyLines(before);
        List<String> legacyAfter = legacyLines(after);

        assertThat(legacyAfter.stream().map(PracticeRollbackCompatibilityTest::withoutOrder).sorted().toList())
                .as("옛 표의 모양이 바뀌면 롤백한 서버의 ddl-auto: validate 가 죽는다")
                .containsExactlyElementsOf(withExpectedAdditions(legacyBefore).stream()
                        .map(PracticeRollbackCompatibilityTest::withoutOrder).sorted().toList());
    }

    @Test
    @DisplayName("0.1.0 은 표를 더하기만 했다 — V13 에 있던 표는 은퇴해 지운 것 말고 하나도 사라지지 않았고 새 표는 "
            + "매핑 없이 남아 옛 서버의 validate 가 무시한다")
    void expandingToOneZeroOnlyAddsTables() throws Exception {
        List<String> before = tableNames(fingerprintAt(BEFORE_ONE_ZERO));
        List<String> after = tableNames(fingerprintAt(null));

        assertThat(before).containsAll(DROPPED_LEGACY_TABLES);
        assertThat(after).doesNotContainAnyElementsOf(DROPPED_LEGACY_TABLES);
        assertThat(after).containsAll(before.stream().filter(table -> !DROPPED_LEGACY_TABLES.contains(table)).toList());
        assertThat(after).containsAll(NEW_IN_ONE_ZERO);
        assertThat(after).hasSize(before.size() - DROPPED_LEGACY_TABLES.size() + NEW_IN_ONE_ZERO.size());
    }

    @Test
    @DisplayName("V13 까지만 적용한 DB 에도 0.1.0 마이그레이션을 이어 붙일 수 있다 — 되돌렸다가 다시 올리는 "
            + "길이 막히지 않는다")
    void theOneZeroMigrationsApplyOnTopOfTheVersionBeforeThem() throws Exception {
        String jdbcUrl = PostgresContainerSupport.createDatabase("rollback_forward");
        Flyway.configure().dataSource(dataSource(jdbcUrl))
                .locations("classpath:db/migration")
                .target(BEFORE_ONE_ZERO)
                .load()
                .migrate();

        Flyway rest = FlywaySupport.flywayFor(jdbcUrl);
        int pending = rest.info().pending().length;

        assertThat(rest.migrate().migrationsExecuted).as("남은 것을 빠짐없이 적용한다").isEqualTo(pending).isPositive();
        try (Connection connection = connect(jdbcUrl)) {
            assertThat(scalar(connection,
                    "SELECT count(*) FROM information_schema.tables "
                            + "WHERE table_schema='public' AND table_name='practice_migration_entries'"))
                    .isEqualTo(1L);
        }
    }

    private static List<String> fingerprintAt(String target) throws Exception {
        String jdbcUrl = PostgresContainerSupport.createDatabase(
                "rollback_" + (target == null ? "latest" : "v" + target));
        var configuration = Flyway.configure()
                .dataSource(dataSource(jdbcUrl))
                .locations("classpath:db/migration");
        if (target != null) {
            configuration = configuration.target(target);
        }
        configuration.load().migrate();
        try (Connection connection = connect(jdbcUrl)) {
            return SchemaFingerprint.of(connection);
        }
    }

    /**
     * 은퇴해 지운 옛 표와 칸(SOMA-1142, SOMA-1197). 코드가 읽고 쓰지 않게 된 뒤 V96·V99·V110 이 지웠다. V31 처럼 이 앞의
     * 이미지로는 되돌리지 않는다 — 그 이미지의 서버는 이 표·칸을 읽던 때의 것이다. V110 이 지운 표를 가리키던 외래 키(요약·
     * 받아쓰기·옛 작업 장부)도 함께 사라진다.
     */
    private static final List<String> DROPPED_LEGACY_TABLES = List.of("reports", "handoff_confirmations",
            "practice_sessions", "coach_sessions", "coach_turns", "coaching_handoffs", "practice_reports", "actor_memory_entries");

    private static final List<String> DROPPED_LEGACY_COLUMNS = List.of(
            "summaries.observation", "summaries.summary", "summaries.intent_alignment", "summaries.key_moment",
            "summaries.key_dimension", "practice_sessions.subtext", "users.role",
            "coaching_handoffs.branch_kind", "coaching_handoffs.handoff_json", "coach_sessions.conversation_summary");

    /** 지문의 {@code ord} 는 나열 순서라 앞 칸을 지우면 뒤 칸 번호가 당겨진다. validate 는 칸 순서를 보지 않는다. */
    private static String withoutOrder(String line) {
        return line.replaceFirst(" ord=\\d+ ", " ");
    }

    /** 0.1.0 이 새로 만든 표의 줄을 뺀 나머지 — 롤백한 서버가 보는 것이다. */
    private static List<String> legacyLines(List<String> fingerprint) {
        return fingerprint.stream()
                .filter(line -> NEW_IN_ONE_ZERO.stream().noneMatch(table -> mentions(line, table)))
                .toList();
    }

    /**
     * V14 가 옛 표에 더한 것 — 예약 장부의 NULL 허용 컬럼 셋과 그 FK·부분 인덱스, 그리고 {@code users} 의
     * 둘이다. <b>더한 것뿐이고 바꾼 것은 없다</b>: 옛 서버는 모르는 컬럼을 select 하지 않고, NULL 허용이라
     * 옛 서버의 INSERT 도 그대로 통한다.
     */
    private static List<String> withExpectedAdditions(List<String> legacyBefore) throws Exception {
        List<String> expected = new java.util.ArrayList<>(legacyBefore);
        // V24 가 동의 문서 종류에 cloud_voice 를 더했다(ADR-033). CHECK 는 옛 서버의 validate 가 보지 않고,
        // 넓히기만 했으므로 옛 값은 그대로 통한다.
        String consentTypesBefore = "CONSTRAINT consent_documents ck_consent_documents_type CHECK ((type = ANY "
                + "(ARRAY['terms'::text, 'privacy'::text, 'ai_analysis'::text, 'retention'::text])))";
        if (expected.remove(consentTypesBefore)) {
            expected.add("CONSTRAINT consent_documents ck_consent_documents_type CHECK ((type = ANY "
                    + "(ARRAY['terms'::text, 'privacy'::text, 'ai_analysis'::text, 'retention'::text, "
                    + "'data_sharing'::text, 'cloud_voice'::text, 'script_split'::text, 'marketing_email'::text, 'marketing_push'::text])))");
        }
        // V31 은 넓히기가 아니라 좁히기다. validate 는 CHECK·인덱스를 보지 않아 옛 서버가 뜨기는 하지만, 옛 서버는 새 연습을
        // 시작할 때 'stopped' 를 써서 이 CHECK 에 걸린다. 그래서 V31 앞의 이미지로는 되돌리지 않는다(V31 머리 주석).
        String readingStatusBefore = "CONSTRAINT reading_sessions ck_reading_sessions_status CHECK ((status = ANY "
                + "(ARRAY['in_progress'::text, 'completed'::text, 'stopped'::text])))";
        if (expected.remove(readingStatusBefore)) {
            expected.add("CONSTRAINT reading_sessions ck_reading_sessions_status CHECK ((status = ANY "
                    + "(ARRAY['in_progress'::text, 'completed'::text])))");
        }
        // V65 가 정리 장부의 종류에 revenuecat_delete 를 더했다(SOMA-818). 넓히기만 했으므로 옛 서버가 쓰는 값은 그대로 통한다.
        String cleanupKindsBefore = "CONSTRAINT account_cleanup_operations ck_account_cleanup_operations_kind CHECK ((kind = ANY "
                + "(ARRAY['object_delete'::text, 'apple_revoke'::text, 'kakao_unlink'::text, 'naver_revoke'::text, "
                + "'reading_recording_delete'::text])))";
        if (expected.remove(cleanupKindsBefore)) {
            expected.add("CONSTRAINT account_cleanup_operations ck_account_cleanup_operations_kind CHECK ((kind = ANY "
                    + "(ARRAY['object_delete'::text, 'apple_revoke'::text, 'kakao_unlink'::text, 'naver_revoke'::text, "
                    + "'reading_recording_delete'::text, 'revenuecat_delete'::text])))");
        }
        // V82 가 리딩 회차의 넘김 방식에 timed(핸즈프리)를 더하고, 내 배역 1개 이상 CHECK 를 없앴다(전체 듣기, 앱 1.1.1).
        // 넓히기만 했으므로 옛 서버가 쓰는 값은 그대로 통한다.
        String readingAdvanceBefore = "CONSTRAINT reading_sessions ck_reading_sessions_advance CHECK ((advance = ANY "
                + "(ARRAY['silence'::text, 'manual'::text])))";
        if (expected.remove(readingAdvanceBefore)) {
            expected.add("CONSTRAINT reading_sessions ck_reading_sessions_advance CHECK ((advance = ANY "
                    + "(ARRAY['silence'::text, 'manual'::text, 'timed'::text])))");
        }
        // V86 이 게시판 신고 사유에 챌린지의 셋(copyright·inappropriate·duplicate)을 더했다(SOMA-873). 넓히기만 했다.
        String communityReasonsBefore = "CONSTRAINT community_reports ck_community_reports_reason CHECK ((reason = ANY "
                + "(ARRAY['spam'::text, 'abuse'::text, 'sexual'::text, 'privacy'::text, 'other'::text])))";
        if (expected.remove(communityReasonsBefore)) {
            expected.add("CONSTRAINT community_reports ck_community_reports_reason CHECK ((reason = ANY "
                    + "(ARRAY['spam'::text, 'abuse'::text, 'sexual'::text, 'privacy'::text, 'other'::text, "
                    + "'copyright'::text, 'inappropriate'::text, 'duplicate'::text])))");
        }
        // V108 이 게시판 신고 대상에 1:1 대화(conversation)를 더했다(SOMA-1039). 넓히기만 했고 옛 서버는 그 행을 읽지 않는다.
        String communityTargetsBefore = "CONSTRAINT community_reports ck_community_reports_target_type CHECK ((target_type = ANY "
                + "(ARRAY['post'::text, 'comment'::text])))";
        if (expected.remove(communityTargetsBefore)) {
            expected.add("CONSTRAINT community_reports ck_community_reports_target_type CHECK ((target_type = ANY "
                    + "(ARRAY['post'::text, 'comment'::text, 'conversation'::text])))");
        }
        // V93 이 동의 결정 값에서 revoked 를 뺐다(SOMA-1130). 좁히기지만 옛 서버도 이 값을 쓰지 않는다(입력은 granted·declined).
        String consentActionsBefore = "CONSTRAINT user_consents ck_user_consents_action CHECK ((action = ANY "
                + "(ARRAY['granted'::text, 'declined'::text, 'revoked'::text])))";
        if (expected.remove(consentActionsBefore)) {
            expected.add("CONSTRAINT user_consents ck_user_consents_action CHECK ((action = ANY "
                    + "(ARRAY['granted'::text, 'declined'::text])))");
        }
        // V96·V99 가 은퇴한 옛 구조를 지웠다(DROPPED_LEGACY_TABLES·DROPPED_LEGACY_COLUMNS). 칸에 걸린 NOT NULL·CHECK 도 함께 사라졌다.
        expected.removeIf(line -> DROPPED_LEGACY_TABLES.stream().anyMatch(table -> mentions(line, table))
                || DROPPED_LEGACY_COLUMNS.stream().anyMatch(column -> dropsWith(line, column)));
        expected.remove("CONSTRAINT reading_sessions ck_reading_sessions_my_characters_not_empty CHECK "
                + "((cardinality(my_character_ids) >= 1))");
        expected.remove("INDEX CREATE UNIQUE INDEX uq_reading_sessions_open_script ON public.reading_sessions "
                + "USING btree (script_id) WHERE (status = 'in_progress'::text)");
        // V136 이 다른 색인이 앞부분을 그대로 덮는 색인을 지웠다. validate 는 색인을 보지 않는다.
        expected.removeAll(List.of(
                "INDEX CREATE INDEX idx_community_alias_post ON public.community_anonymous_aliases USING btree (post_id, ordinal)",
                "INDEX CREATE INDEX idx_community_blocks_blocker ON public.community_blocks USING btree (blocker_id)",
                "INDEX CREATE INDEX idx_reading_recordings_user ON public.reading_recordings USING btree (user_id)",
                "INDEX CREATE INDEX idx_reading_sessions_user ON public.reading_sessions USING btree (user_id)"));
        expected.addAll(List.of(
                "COLUMN upload_intents.request_id ord=13 type=uuid len=- null=YES default=-",
                "COLUMN upload_intents.request_fingerprint ord=14 type=bpchar len=64 null=YES default=-",
                "COLUMN upload_intents.video_id ord=15 type=uuid len=- null=YES default=-",
                "COLUMN push_tokens.app_version ord=8 type=text len=- null=YES default=-",
                "COLUMN users.exit_survey_asked_at ord=11 type=timestamptz len=- null=YES default=-",
                "COLUMN users.memory_epoch ord=12 type=int4 len=- null=NO default=0",
                "CONSTRAINT users users_memory_epoch_not_null NOT NULL memory_epoch",
                // V27 의 마지막 로그인 시각. NOT NULL 이지만 DB 기본값이 있어 이 칸을 모르는 옛 서버의 INSERT 도 통한다.
                "COLUMN user_identities.last_used_at ord=9 type=timestamptz len=- null=NO default=now()",
                "CONSTRAINT user_identities user_identities_last_used_at_not_null NOT NULL last_used_at",
                // V32 의 회차별 말한 것. NOT NULL 이지만 DB 기본값이 있어 이 칸을 모르는 옛 서버의 INSERT 도 통한다.
                "COLUMN reading_sessions.line_said ord=19 type=jsonb len=- null=NO default='{}'::jsonb",
                "CONSTRAINT reading_sessions reading_sessions_line_said_not_null NOT NULL line_said",
                "INDEX CREATE UNIQUE INDEX uq_upload_intents_user_request ON public.upload_intents "
                        + "USING btree (user_id, request_id) WHERE (request_id IS NOT NULL)",
                // V33 의 같은 글 해시. NULL 허용이라 이 칸을 모르는 옛 서버의 INSERT 도 통한다.
                "COLUMN scripts.raw_hash ord=10 type=bpchar len=64 null=YES default=-",
                "INDEX CREATE INDEX idx_scripts_user_raw_hash ON public.scripts USING btree (user_id, raw_hash)",
                // V42 의 배역 성별·나이대(SOMA-670). NULL 허용이라 이 칸을 모르는 옛 서버의 INSERT 도 통한다.
                "COLUMN script_characters.gender ord=8 type=text len=- null=YES default=-",
                "COLUMN script_characters.age_band ord=9 type=text len=- null=YES default=-",
                "CONSTRAINT script_characters ck_script_characters_gender CHECK ((gender = ANY (ARRAY['m'::text, 'f'::text])))",
                "CONSTRAINT script_characters ck_script_characters_age_band CHECK ((age_band = ANY "
                        + "(ARRAY['child'::text, 'young'::text, 'adult'::text, 'senior'::text])))",
                // V44 의 가입한 클라이언트 판(SOMA-643). NULL 허용이라 이 칸을 모르는 옛 서버의 INSERT 도 통한다.
                "COLUMN user_profiles.signup_client ord=19 type=text len=- null=YES default=-",
                // V45 의 대사 줄의 말과 소리 낼 글(SOMA-751). NULL 허용이라 이 칸을 모르는 옛 서버의 INSERT 도 통한다.
                "COLUMN script_lines.lang ord=8 type=text len=- null=YES default=-",
                "COLUMN script_lines.speech ord=9 type=text len=- null=YES default=-",
                // V50 의 묶음 배역(SOMA-709). NULL 허용이라 이 칸을 모르는 옛 서버의 INSERT 도 통한다.
                "COLUMN script_characters.member_ids ord=10 type=_uuid len=- null=YES default=-",
                "CONSTRAINT script_characters ck_script_characters_member_ids CHECK (((member_ids IS NULL) OR (cardinality(member_ids) >= 2)))",
                // V51 의 이름 없는 독백 배역 표시(SOMA-597). 기본값이 있어 이 칸을 모르는 옛 서버의 INSERT 도 통한다.
                "COLUMN script_characters.unnamed ord=11 type=bool len=- null=NO default=false",
                "CONSTRAINT script_characters script_characters_unnamed_not_null NOT NULL unnamed",
                // V113 의 애플 팀 이전 칸(SOMA-1245). NULL 허용이라 이 칸을 모르는 옛 서버의 INSERT 도 통한다.
                "COLUMN user_identities.apple_transfer_sub ord=10 type=text len=- null=YES default=-",
                "COLUMN user_identities.apple_transferred_at ord=11 type=timestamptz len=- null=YES default=-",
                "INDEX CREATE UNIQUE INDEX uq_user_identities_apple_transfer_sub ON public.user_identities "
                        + "USING btree (apple_transfer_sub) WHERE (apple_transfer_sub IS NOT NULL)",
                // V120 의 게시판 댓글 상위 댓글(SOMA-1314). NULL 허용이라 이 칸을 모르는 옛 서버의 INSERT 도 통한다.
                "COLUMN community_comments.parent_comment_id ord=9 type=uuid len=- null=YES default=-",
                "CONSTRAINT community_comments community_comments_parent_comment_id_fkey FOREIGN KEY (parent_comment_id) "
                        + "REFERENCES community_comments(id) ON DELETE SET NULL",
                "INDEX CREATE INDEX idx_community_comments_parent ON public.community_comments USING btree (parent_comment_id) "
                        + "WHERE (parent_comment_id IS NOT NULL)",
                // V125 의 게시판 글 챌린지 연결(SOMA-1308). NULL 허용이라 이 칸을 모르는 옛 서버의 INSERT 도 통한다.
                "COLUMN community_posts.challenge_id ord=13 type=uuid len=- null=YES default=-",
                // 외래 키(challenges 로)는 0.1.0 이 새로 만든 표를 가리키는 줄이라 위 legacyLines 가 양쪽에서 이미 뺀다.
                "INDEX CREATE INDEX ix_community_posts_challenge_created ON public.community_posts "
                        + "USING btree (challenge_id, created_at DESC, id DESC)",
                // V130 의 버린 로그인 토큰 표시. NULL 허용이라 이 칸을 모르는 옛 서버의 INSERT 도 통한다.
                "COLUMN refresh_tokens.discarded_at ord=9 type=timestamptz len=- null=YES default=-",
                "INDEX CREATE INDEX idx_refresh_tokens_replaced_by ON public.refresh_tokens USING btree (replaced_by_id) "
                        + "WHERE (replaced_by_id IS NOT NULL)",
                // V153 의 줄로 녹음과 회차를 찾는 색인.
                "INDEX CREATE INDEX idx_reading_recordings_line ON public.reading_recordings USING btree (line_id)",
                "INDEX CREATE INDEX idx_reading_sessions_start_line ON public.reading_sessions USING btree (start_line_id)",
                "INDEX CREATE INDEX idx_reading_sessions_end_line ON public.reading_sessions USING btree (end_line_id)",
                "INDEX CREATE INDEX idx_reading_sessions_current_line ON public.reading_sessions USING btree (current_line_id)",
                // V157 의 영상으로 올리기 예약을 찾는 색인.
                "INDEX CREATE INDEX idx_upload_intents_video ON public.upload_intents USING btree (video_id) WHERE (video_id IS NOT NULL)",
                // V140 의 게시판 글·댓글 재전송 칸. NULL 허용이라 이 칸을 모르는 옛 서버의 INSERT 도 통한다.
                "COLUMN community_comments.request_fingerprint ord=11 type=bpchar len=64 null=YES default=-",
                "COLUMN community_comments.request_id ord=10 type=uuid len=- null=YES default=-",
                "COLUMN community_posts.request_fingerprint ord=15 type=bpchar len=64 null=YES default=-",
                "COLUMN community_posts.request_id ord=14 type=uuid len=- null=YES default=-",
                "CONSTRAINT community_comments ck_community_comments_request CHECK (((request_id IS NULL) = (request_fingerprint IS NULL)))",
                "CONSTRAINT community_posts ck_community_posts_request CHECK (((request_id IS NULL) = (request_fingerprint IS NULL)))",
                "INDEX CREATE UNIQUE INDEX uq_community_comments_author_request ON public.community_comments USING btree (author_id, request_id) WHERE (request_id IS NOT NULL)",
                "INDEX CREATE UNIQUE INDEX uq_community_posts_author_request ON public.community_posts USING btree (author_id, request_id) WHERE (request_id IS NOT NULL)"));
        // V154 가 대사 차례의 유일 제약을 줄마다가 아니라 문장 끝에서 검사하게 했다. 막는 값은 같고, 옛 서버는 이 제약을 ON CONFLICT 에
        // 쓰지 않는다.
        expected.replaceAll(line -> line.equals("CONSTRAINT script_lines uq_script_lines_script_ordinal UNIQUE (script_id, ordinal)")
                ? line + " DEFERRABLE" : line);
        // V143 이 글 목록 색인 둘의 조건을 「보이는 글」에서 「지우지 않은 글」로 넓혔다. validate 는 색인을 보지 않는다.
        expected.replaceAll(line -> line.startsWith("INDEX CREATE INDEX idx_community_posts_created ")
                || line.startsWith("INDEX CREATE INDEX idx_community_posts_category_created ")
                ? line.replace("WHERE (status = 'visible'::text)", "WHERE (status <> 'deleted'::text)") : line);
        // V104 가 users 에서 닿는 외래 키를 ON DELETE CASCADE(남길 칸은 SET NULL)로 다시 만들고 정리 장부의 user_id 에 NULL 을
        // 허용했다(SOMA-1166). validate 는 외래 키의 삭제 동작과 NULL 허용을 보지 않고, 옛 서버는 장부에 늘 값을 넣는다.
        Map<String, String> deleteActions = deleteActionsOfV104();
        expected.replaceAll(line -> {
            for (Map.Entry<String, String> change : deleteActions.entrySet()) {
                if (line.startsWith("CONSTRAINT ") && line.contains(" " + change.getKey() + " FOREIGN KEY ")) {
                    return line.replace(" ON DELETE RESTRICT", "") + " ON DELETE " + change.getValue();
                }
            }
            return line.startsWith("COLUMN account_cleanup_operations.user_id ") ? line.replace(" null=NO ", " null=YES ") : line;
        });
        expected.remove("CONSTRAINT account_cleanup_operations account_cleanup_operations_user_id_not_null NOT NULL user_id");
        return expected.stream().sorted().toList();
    }

    /** V104 가 다시 만든 외래 키의 이름과 삭제 동작. */
    private static Map<String, String> deleteActionsOfV104() throws Exception {
        String sql;
        try (var in = PracticeRollbackCompatibilityTest.class.getClassLoader()
                .getResourceAsStream("db/migration/V104__underage_closure_deletes_account_row.sql")) {
            sql = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        Map<String, String> actions = new java.util.HashMap<>();
        Matcher added = Pattern.compile("ADD CONSTRAINT (\\w+) FOREIGN KEY .* ON DELETE (CASCADE|SET NULL)").matcher(sql);
        while (added.find()) {
            actions.put(added.group(1), added.group(2));
        }
        assertThat(actions).as("V104 를 읽지 못하면 아래 비교가 조용히 빗나간다").hasSizeGreaterThan(80);
        return actions;
    }

    /** 그 칸을 지우면 함께 사라지는 줄인가: 칸 줄, 그 칸만 거는 NOT NULL, 그 칸만 보는 값 CHECK. */
    private static boolean dropsWith(String line, String column) {
        String table = column.substring(0, column.indexOf('.'));
        String name = column.substring(column.indexOf('.') + 1);
        return line.startsWith("COLUMN " + column + " ")
                || line.equals("CONSTRAINT " + table + " " + table + "_" + name + "_not_null NOT NULL " + name)
                || line.startsWith("CONSTRAINT " + table + " ck_" + table + "_" + name + " CHECK ((" + name + " ");
    }

    private static List<String> tableNames(List<String> fingerprint) {
        return fingerprint.stream()
                .filter(line -> line.startsWith("TABLE "))
                .map(line -> line.substring("TABLE ".length()).trim())
                .toList();
    }

    /**
     * 그 줄이 그 표를 말하는가. fingerprint 의 다섯 갈래를 모두 본다 —
     * {@code COLUMN <표>.<칸>}, {@code CONSTRAINT <표> …}(FK 의 {@code REFERENCES <표>(} 포함),
     * {@code INDEX … ON public.<표> …}, {@code TABLE <표>}, {@code SEQUENCE <표>_…}.
     */
    private static boolean mentions(String line, String table) {
        return line.startsWith("COLUMN " + table + ".")
                || line.startsWith("CONSTRAINT " + table + " ")
                || line.contains("REFERENCES " + table + "(")
                || line.contains(" ON public." + table + " ")
                || line.equals("TABLE " + table)
                || line.startsWith("SEQUENCE " + table + "_");
    }
}
