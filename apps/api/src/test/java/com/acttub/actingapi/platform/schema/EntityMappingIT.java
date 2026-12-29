package com.acttub.actingapi.platform.schema;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import tools.jackson.databind.node.JsonNodeFactory;
import com.acttub.actingapi.account.auth.AuthFixtures;
import com.acttub.actingapi.account.consent.ConsentFixtures;
import com.acttub.actingapi.account.portfolio.PortfolioFixtures;
import com.acttub.actingapi.account.profile.ProfileFixtures;
import com.acttub.actingapi.account.transfer.TransferFixtures;
import com.acttub.actingapi.billing.billing.BillingFixtures;
import com.acttub.actingapi.coaching.analysis.AnalysisFixtures;
import com.acttub.actingapi.coaching.coach.CoachFixtures;
import com.acttub.actingapi.coaching.feedback.FeedbackFixtures;
import com.acttub.actingapi.coaching.memory.MemoryFixtures;
import com.acttub.actingapi.coaching.practice.PracticeFixtures;

import com.acttub.actingapi.community.community.CommunityFixtures;

import com.acttub.actingapi.community.message.MessageFixtures;

import com.acttub.actingapi.content.ads.AdFixtures;

import com.acttub.actingapi.content.blog.BlogFixtures;

import com.acttub.actingapi.content.poster.PosterFixtures;

import com.acttub.actingapi.content.support.SupportFixtures;

import com.acttub.actingapi.library.video.VideoFixtures;

import com.acttub.actingapi.notification.push.PushFixtures;

import com.acttub.actingapi.operation.schema.AccountCleanupOperationEntity;
import com.acttub.actingapi.operation.schema.AiJobEntity;
import com.acttub.actingapi.operation.schema.ExternalOperationEntity;

import com.acttub.actingapi.reading.reading.ReadingFixtures;

import com.acttub.actingapi.support.SqlRecorder;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Table;
import org.hibernate.SessionFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.jpa.repository.support.JpaEntityInformationSupport;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

/**
 * 전체 Schema Entity 매핑과 Spring Data 신규 판정에 대한 검증.
 *
 * <p>여기서 확인하는 것:
 * <ul>
 *   <li>{@code ddl-auto: validate} 가 통과한다 — 컨텍스트가 뜨는 것 자체가 증거다.
 *       (부분 인덱스 3개와 CHECK 제약이 붙은 스키마에서도 validate 는 깨지지 않는다.
 *        Hibernate 는 인덱스·CHECK 를 검증 대상으로 보지 않는다.)</li>
 *   <li>값 목록이 CHECK 로 걸린 text 컬럼이 {@link jakarta.persistence.AttributeConverter} 로
 *       읽고 쓰인다 (SOMA-462 이전에는 네이티브 Postgres enum 컬럼이었다)</li>
 *   <li>{@code Persistable} 덕분에 신규 저장에 <b>SELECT 가 앞서지 않는다</b></li>
 * </ul>
 */
@SpringBootTest(properties = {"JWT_SECRET=test-secret", SqlRecorder.PROPERTY})
class EntityMappingIT {

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    SessionFactory sessionFactory;
    @PersistenceContext
    EntityManager entityManager;

    /**
     * 매핑을 은퇴시키고 DB 에는 남긴 테이블 (apps/api/CONTRACT.md §5-1). 예약 장부({@code upload_intents})는 보관함 저장소가
     * native SQL 로만 읽고 쓴다.
     */
    private static final Set<String> RETIRED_TABLES = Set.of("upload_intents");

    /**
     * 테이블이 먼저 서고 코드가 뒤에 서는 것들 (SOMA-546 연습 0.1.0, V14). 스키마는 넓히기로 한 번에 들어가고
     * 각 기능이 붙을 때 Schema Entity 가 생긴다 — 붙이는 티켓이 여기서 뺀다.
     *
     * <p>{@code videos} 는 여기 없다 — 보관함(PA1)이 이미 매핑을 갖는다.
     */
    private static final Set<String> AWAITING_MAPPING = Set.of(
            // 전환 대응표(V15)는 관리자 지표만 읽는다(쓰는 코드는 없다) — 도메인이 없어 매핑도 없다.
            "practice_migration_entries",
            // 리딩 녹음 코치(V48, 실험)는 리딩 저장소의 native SQL(재료 읽기·넣기·답 남기기)만 쓴다.
            // 푸시 탭 기록(V72, SOMA-926)은 푸시 탭 저장소의 native INSERT 와 탈퇴 파기만 쓴다.
            "push_opens");

    @Test
    @DisplayName("JPA metamodel의 활성 엔티티는 관계 매핑 없이 이름이 Entity 로 끝난다")
    void activeEntitiesHaveNoRelationMappings() {
        Set<Class<?>> entities = entityManager.getMetamodel().getEntities().stream()
                .map(jakarta.persistence.metamodel.Type::getJavaType)
                .collect(java.util.stream.Collectors.toSet());
        // 엔티티 수는 손으로 세지 않는다. 클래스 파일의 @Entity 와 JPA 가 관리하는 엔티티가 같은지는 ClasspathScanIT 가 본다.
        assertThat(entities).contains(PushFixtures.tokenType());
        assertThat(entities).allMatch(type -> type.getSimpleName().endsWith("Entity"));
        assertThat(entities).allMatch(type -> java.util.Arrays.stream(type.getDeclaredFields())
                .noneMatch(field -> java.util.Arrays.stream(field.getAnnotations())
                        .anyMatch(annotation -> Set.of("ManyToOne", "OneToMany", "OneToOne", "ManyToMany", "Enumerated")
                                .contains(annotation.annotationType().getSimpleName()))));
        var jsonFields = entities.stream().flatMap(type -> java.util.Arrays.stream(type.getDeclaredFields())
                .filter(field -> field.getType().equals(tools.jackson.databind.JsonNode.class))
                .map(field -> type.getAnnotation(Table.class).name() + "." + field.getName()));
        assertThat(jsonFields).as("기능별 JsonNode 필드").containsExactlyInAnyOrder(
                // coaching/analysis
                "analyses.record", "summaries.observationsJson", "summaries.raw", "summaries.uncertaintiesJson",
                // coaching/practice
                "practices.previousConversations", "practices.tags",
                // community/challenge
                "entry_ai_reports.result",
                // library/video
                "video_transcripts.segments",
                // operation
                "external_operations.responsePayload",
                // reading/reading
                "reading_sessions.lineResults", "reading_sessions.lineSaid");
    }

    @Test
    @DisplayName("활성 Schema Entity는 명시적으로 은퇴한 컬럼 외 전체를 매핑한다")
    void mapsEveryActiveColumnOfEveryActiveTable() {
        Set<Class<?>> entities = entityManager.getMetamodel().getEntities().stream()
                .map(jakarta.persistence.metamodel.Type::getJavaType)
                .collect(java.util.stream.Collectors.toSet());

        Set<String> activeTables = new java.util.HashSet<>(jdbc.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema='public' AND table_type='BASE TABLE'
                  AND table_name <> 'flyway_schema_history'
                """, String.class));
        assertThat(activeTables)
                .as("은퇴한 매핑의 테이블은 DB 에 그대로 있다 — 코드만 내리고 자료는 보존한다")
                .containsAll(RETIRED_TABLES);
        assertThat(activeTables)
                .as("코드가 아직 붙지 않은 새 테이블은 DB 에 서 있다 — 넓히기가 먼저다")
                .containsAll(AWAITING_MAPPING);
        activeTables.removeAll(RETIRED_TABLES);
        activeTables.removeAll(AWAITING_MAPPING);
        assertThat(entities.stream().map(type -> type.getAnnotation(Table.class).name())
                .collect(java.util.stream.Collectors.toSet())).isEqualTo(activeTables);
        var retiredColumns = java.util.Map.of(
                // nickname: 이름은 `user_profiles.name` 이 정본이다. 결제·일지·운영 화면이 아직 읽고 탈퇴가 비운다(§5-1).
                // exit_survey_asked_at·sheet_*: 이탈 설문을 받지 않게 되어 쓰는 코드가 없다.
                "users", Set.of("nickname", "exit_survey_asked_at"),
                "practice_feedback", Set.of("sheet_seq", "sheet_synced_at"));
        var mappings = sessionFactory.unwrap(SessionFactoryImplementor.class).getMappingMetamodel();
        for (Class<?> entity : entities) {
            String table = entity.getAnnotation(Table.class).name();
            Set<String> databaseColumns = new java.util.HashSet<>(jdbc.queryForList("""
                    SELECT column_name
                    FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = ?
                    """, String.class, table));
            databaseColumns.removeAll(retiredColumns.getOrDefault(table, Set.of()));
            // 명시한 이름과 기본 이름 모두 Hibernate 가 실제로 읽고 쓰는 칸으로 대조한다.
            var mapping = mappings.getEntityDescriptor(entity);
            Set<String> mappedColumns = new java.util.HashSet<>();
            mapping.getIdentifierMapping().forEachSelectable((i, column) -> mappedColumns.add(column.getSelectionExpression()));
            mapping.forEachSelectable((i, column) -> mappedColumns.add(column.getSelectionExpression()));

            assertThat(mappedColumns)
                    .as("%s가 %s의 전체 컬럼을 나타내야 한다", entity.getSimpleName(), table)
                    .isEqualTo(databaseColumns);
        }
    }

    @Test
    @Transactional
    @DisplayName("users: 값 CHECK 가 걸린 text 컬럼을 컨버터로 읽고 쓴다")
    void userRoundTrip() {
        AuthFixtures.assertUserRoundTrip(entityManager, jdbc);
    }

    @Test
    @Transactional
    @DisplayName("user_profiles: 값 CHECK 컬럼과 생년월일을 읽고 쓰며 알림 토글은 켜진 채로 시작한다")
    void userProfileRoundTrip() {
        ProfileFixtures.assertProfileRoundTrip(entityManager, jdbc);
    }

    @Test
    @Transactional
    @DisplayName("Persistable 구현 덕분에 신규 INSERT 앞에 SELECT 가 붙지 않는다")
    void newEntityDoesNotSelectBeforeInsert() {
        SqlRecorder.STATEMENTS.get().clear();

        UUID id = UUID.randomUUID();
        // Spring Data 의 save() 경로를 흉내낸다: isNew()==true 면 persist, 아니면 merge.
        var entity = AuthFixtures.user(id, "b@example.test", UserStatus.DEACTIVATED);
        assertThat(entity.isNew()).isTrue();
        entityManager.persist(entity);
        entityManager.flush();

        List<String> statements = List.copyOf(SqlRecorder.STATEMENTS.get());
        assertThat(statements).anyMatch(sql -> sql.startsWith("insert into users"));
        assertThat(statements)
                .as("신규 저장에 SELECT 가 섞이면 merge() 경로로 샌 것이다: " + statements)
                .noneMatch(sql -> sql.toLowerCase().startsWith("select"));

        // 영속화 뒤에는 더 이상 신규가 아니다 → 재저장 시 merge 로 간다.
        assertThat(entity.isNew()).isFalse();
    }

    @Test
    @Transactional
    @DisplayName("앱 생성 UUID 엔티티를 실제 Spring Data save()로 저장하면 INSERT 전 SELECT를 내지 않는다")
    void allActiveAppGeneratedIdsUsePersistOnSave() {
        SqlRecorder.STATEMENTS.get().clear();
        UUID userId=UUID.randomUUID();
        UUID practiceId=UUID.randomUUID(), summaryId=UUID.randomUUID();
        var object=JsonNodeFactory.instance.objectNode().put("k","v");
        var array=JsonNodeFactory.instance.arrayNode().add("v");

        AuthFixtures.saveLogin(entityManager, userId);
        ConsentFixtures.saveConsent(entityManager, userId);
        MemoryFixtures.saveMemory(entityManager, userId);
        PracticeFixtures.savePractice(entityManager, practiceId, userId);
        entityManager.flush();
        AnalysisFixtures.saveTranscriptAndSummary(entityManager, practiceId, summaryId, object, array);
        entityManager.flush();

        save(ExternalOperationEntity.class,new ExternalOperationEntity(UUID.randomUUID(),practiceId,userId,UUID.randomUUID(),OperationKind.ANALYZE,OperationStatus.PENDING,"b".repeat(64)));
        ProfileFixtures.persistProfile(entityManager, userId);
        PortfolioFixtures.persistPortfolio(entityManager, userId);
        entityManager.flush();
        ProfileFixtures.saveDirection(entityManager, userId);
        PortfolioFixtures.saveCreditAndPhoto(entityManager, userId);
        TransferFixtures.saveCode(entityManager, userId);
        SupportFixtures.saveInquiry(entityManager, userId);
        BlogFixtures.savePost(entityManager, userId);
        PosterFixtures.savePoster(entityManager, userId);
        CommunityFixtures.savePostImage(entityManager, userId);
        save(AccountCleanupOperationEntity.class,new AccountCleanupOperationEntity(UUID.randomUUID(),userId,
                AccountCleanupKind.KAKAO_UNLINK,"d1:payload",java.time.Instant.now(),java.time.Instant.now().plusSeconds(600)));
        AnalysisFixtures.persistAnomaly(entityManager, summaryId);
        entityManager.flush();
        // 보관함(V14): 영상은 users 만 참조한다.
        UUID videoId=UUID.randomUUID(), newPracticeId=UUID.randomUUID();
        VideoFixtures.saveVideo(entityManager, videoId, userId);
        entityManager.flush();
        // 분석 기록(V14)은 0.1.0 회차(practices)를 가리킨다.
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,experience_version,blockage_kind,sub_branch)
                VALUES (?,?,?,?,1,'analyzing','legacy','그 외','그 외')
                """,newPracticeId,userId,videoId,newPracticeId);
        AnalysisFixtures.saveAnalysis(entityManager, newPracticeId, object);
        VideoFixtures.saveTranscript(entityManager, videoId, array);
        entityManager.flush();
        // 결제(V64): 구독 → 결제 순으로 FK 를 따른다.
        BillingFixtures.saveSubscriptionAndPayment(entityManager, userId);
        // 코치 대화(V14)는 회차를, 턴은 대화를 가리킨다.
        CoachFixtures.saveConversation(entityManager, newPracticeId, userId);
        // 리딩(V13): 대본 → 배역 → 줄 → 회차 → 녹음·암기 상태 순으로 FK 를 따른다.
        ReadingFixtures.saveReading(entityManager, userId, array);
        // 광고(V66·V78): 노출·클릭은 광고와 사용자를 가리킨다.
        AdFixtures.saveAdAndEvents(entityManager, userId);
        FeedbackFixtures.saveFeedback(entityManager, userId);
        save(AiJobEntity.class,new AiJobEntity(UUID.randomUUID(),userId,"analyze",UUID.randomUUID(),UUID.randomUUID(),"f".repeat(64),
                java.time.Instant.now()));
        PracticeFixtures.saveDeletionMark(entityManager, userId);
        entityManager.flush();
        // 1:1 메시지(V108)는 두 사람을 가리킨다.
        UUID partnerId=UUID.randomUUID(), directConversationId=UUID.randomUUID();
        AuthFixtures.saveUser(entityManager, partnerId, "partner-" + partnerId + "@example.test");
        MessageFixtures.saveMessages(entityManager, userId, partnerId, directConversationId);
        entityManager.flush();

        List<String> statements=List.copyOf(SqlRecorder.STATEMENTS.get());
        var inserted = statements.stream().filter(sql -> sql.startsWith("insert into "))
                .map(sql -> sql.substring("insert into ".length()).split(" ")[0]).distinct();
        assertThat(inserted).as("기능별로 실제 저장한 표").containsExactlyInAnyOrder(
                // account/auth
                "refresh_tokens", "user_identities", "users",
                // account/consent
                "consent_documents", "user_consents",
                // account/portfolio
                "portfolio_credits", "portfolio_photos", "portfolios",
                // account/profile
                "user_profile_directions", "user_profiles",
                // account/transfer
                "guest_transfer_codes",
                // billing/billing
                "billing_checkouts", "billing_payments", "billing_pro_grants", "billing_subscriptions",
                // coaching/analysis
                "analyses", "anomalies", "summaries", "transcripts",
                // coaching/coach
                "actor_journals", "coach_conversations", "coach_messages", "coach_notes", "note_ratings",
                // coaching/feedback
                "practice_feedback",
                // coaching/memory
                "actor_memories",
                // coaching/practice
                "practice_deletion_marks", "practices",
                // community/community
                "community_post_images",
                // community/message
                "direct_conversations", "direct_messages",
                // content/ads
                "ad_events", "ad_serves", "ads",
                // content/blog
                "blog_posts",
                // content/poster
                "app_posters",
                // content/support
                "support_inquiries",
                // library/video
                "video_transcripts", "videos",
                // operation
                "account_cleanup_operations", "ai_jobs", "external_operations",
                // reading/reading
                "line_memorization", "reading_pronunciation_reports", "reading_recordings",
                "reading_session_ratings", "reading_sessions", "script_characters", "script_cocreations",
                "script_imports", "script_lines", "script_uploads", "scripts");
        assertThat(statements).noneMatch(sql->sql.stripLeading().toLowerCase().startsWith("select"));
        assertThat(jdbc.queryForObject("SELECT intent_impact FROM anomalies WHERE summary_id=?",String.class,summaryId)).isEqualTo("반전");
    }

    @Test
    @Transactional
    @DisplayName("JsonNode는 객체·배열·SQL NULL·JSON null을 실제 jsonb 왕복에서 구분한다")
    void jsonbPreservesFourCases() {
        UUID user=UUID.randomUUID();
        UUID sqlNullPractice=UUID.randomUUID(),jsonNullPractice=UUID.randomUUID();
        entityManager.persist(AuthFixtures.user(user,"json-"+user+"@example.test",UserStatus.ACTIVE));
        PracticeFixtures.persistLegacyPractice(entityManager, jsonNullPractice, user);
        entityManager.flush();
        UUID sqlNull=UUID.randomUUID(),jsonNull=UUID.randomUUID();
        ExternalOperationEntity first = new ExternalOperationEntity(sqlNull, sqlNullPractice, user,
                UUID.randomUUID(), OperationKind.ANALYZE, OperationStatus.PENDING, "a".repeat(64));
        ExternalOperationEntity second = new ExternalOperationEntity(jsonNull, jsonNullPractice, user,
                UUID.randomUUID(), OperationKind.ANALYZE, OperationStatus.PENDING, "b".repeat(64));
        // 이 매핑은 표의 주인(operation) 안에 있어 칸을 이 패키지에서 바로 읽고 쓰지 못한다.
        ReflectionTestUtils.setField(second, "responsePayload", JsonNodeFactory.instance.nullNode());
        entityManager.persist(first);
        entityManager.persist(second);
        UUID summaryId = UUID.randomUUID();
        AnalysisFixtures.persistSummary(entityManager, summaryId, jsonNullPractice);
        entityManager.flush();
        entityManager.clear();
        assertThat(jdbc.queryForObject("SELECT response_payload IS NULL FROM external_operations WHERE id=?",
                Boolean.class, sqlNull)).isTrue();
        assertThat(jdbc.queryForObject("SELECT response_payload='null'::jsonb FROM external_operations WHERE id=?",
                Boolean.class, jsonNull)).isTrue();
        assertThat(ReflectionTestUtils.getField(entityManager.find(ExternalOperationEntity.class, sqlNull), "responsePayload"))
                .isNull();
        assertThat(ReflectionTestUtils.getField(entityManager.find(ExternalOperationEntity.class, jsonNull), "responsePayload"))
                .isEqualTo(JsonNodeFactory.instance.nullNode());
        AnalysisFixtures.assertSummary(entityManager, summaryId);
    }

    private <T> T save(Class<T> type,T entity){
        var information=JpaEntityInformationSupport.getEntityInformation(type,entityManager);
        return new SimpleJpaRepository<T,UUID>(information,entityManager).save(entity);
    }
}
