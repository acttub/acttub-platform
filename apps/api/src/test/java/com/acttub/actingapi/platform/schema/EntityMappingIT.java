package com.acttub.actingapi.platform.schema;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import tools.jackson.databind.node.JsonNodeFactory;
import com.acttub.actingapi.feature.ads.schema.AdEntity;
import com.acttub.actingapi.feature.ads.schema.AdEventEntity;
import com.acttub.actingapi.feature.ads.schema.AdServeEntity;
import com.acttub.actingapi.feature.feedback.schema.PracticeFeedbackEntity;
import com.acttub.actingapi.platform.operation.schema.AiJobEntity;
import com.acttub.actingapi.platform.operation.schema.ExternalOperationEntity;
import com.acttub.actingapi.feature.practice.schema.PracticeDeletionMarkEntity;
import com.acttub.actingapi.feature.analysis.schema.AnalysisEntity;
import com.acttub.actingapi.feature.billing.schema.BillingCheckoutEntity;
import com.acttub.actingapi.feature.billing.schema.BillingPaymentEntity;
import com.acttub.actingapi.feature.billing.schema.BillingProGrantEntity;
import com.acttub.actingapi.feature.billing.schema.BillingSubscriptionEntity;
import com.acttub.actingapi.feature.analysis.schema.AnomalyEntity;
import com.acttub.actingapi.feature.analysis.schema.SummaryEntity;
import com.acttub.actingapi.feature.analysis.schema.TranscriptEntity;
import com.acttub.actingapi.feature.auth.schema.UserEntity;
import com.acttub.actingapi.feature.auth.schema.UserIdentityEntity;
import com.acttub.actingapi.feature.auth.schema.RefreshTokenEntity;
import com.acttub.actingapi.feature.blog.schema.BlogPostEntity;
import com.acttub.actingapi.feature.community.schema.CommunityPostImageEntity;
import com.acttub.actingapi.feature.coach.schema.CoachConversationEntity;
import com.acttub.actingapi.feature.coach.schema.CoachMessageEntity;
import com.acttub.actingapi.feature.coach.schema.CoachNoteEntity;
import com.acttub.actingapi.feature.coach.schema.NoteRatingEntity;
import com.acttub.actingapi.feature.coach.schema.ActorJournalEntity;
import com.acttub.actingapi.feature.memory.schema.ActorMemoryEntity;
import com.acttub.actingapi.feature.practice.schema.PracticeEntity;
import com.acttub.actingapi.feature.consent.schema.ConsentDocumentEntity;
import com.acttub.actingapi.feature.consent.schema.UserConsentEntity;
import com.acttub.actingapi.feature.memory.schema.ActorMemoryEntryEntity;
import com.acttub.actingapi.feature.message.schema.DirectConversationEntity;
import com.acttub.actingapi.feature.message.schema.DirectMessageEntity;
import com.acttub.actingapi.feature.poster.schema.AppPosterEntity;
import com.acttub.actingapi.feature.portfolio.schema.PortfolioCreditEntity;
import com.acttub.actingapi.feature.portfolio.schema.PortfolioEntity;
import com.acttub.actingapi.feature.portfolio.schema.PortfolioPhotoEntity;
import com.acttub.actingapi.feature.profile.schema.UserProfileDirectionEntity;
import com.acttub.actingapi.feature.profile.schema.UserProfileEntity;
import com.acttub.actingapi.feature.push.schema.PushTokenEntity;
import com.acttub.actingapi.platform.operation.schema.AccountCleanupOperationEntity;
import com.acttub.actingapi.feature.reading.schema.LineMemorizationEntity;
import com.acttub.actingapi.feature.reading.schema.ReadingPronunciationReportEntity;
import com.acttub.actingapi.feature.reading.schema.ReadingRecordingEntity;
import com.acttub.actingapi.feature.reading.schema.ReadingSessionEntity;
import com.acttub.actingapi.feature.reading.schema.ReadingSessionRatingEntity;
import com.acttub.actingapi.feature.reading.schema.ScriptCharacterEntity;
import com.acttub.actingapi.feature.reading.schema.ScriptCocreationEntity;
import com.acttub.actingapi.feature.reading.schema.ScriptEntity;
import com.acttub.actingapi.feature.reading.schema.ScriptImportEntity;
import com.acttub.actingapi.feature.reading.schema.ScriptUploadEntity;
import com.acttub.actingapi.feature.video.schema.VideoEntity;
import com.acttub.actingapi.feature.video.schema.VideoTranscriptEntity;
import com.acttub.actingapi.feature.reading.schema.ScriptLineEntity;
import com.acttub.actingapi.feature.transfer.schema.GuestTransferCodeEntity;
import com.acttub.actingapi.feature.support.schema.SupportInquiryEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Table;
import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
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
 *   <li>{@code Persistable} 덕분에 신규 저장에 <b>SELECT 가 앞서지 않는다</b> (apps/api/CONTRACT.md §5-3-2)</li>
 * </ul>
 */
@SpringBootTest(properties = {"spring.jpa.properties.hibernate.session_factory.statement_inspector="
        + "com.acttub.actingapi.platform.schema.EntityMappingIT$RecordingInspector", "JWT_SECRET=test-secret"})
class EntityMappingIT {

    /** 실행된 SQL 을 모은다. "INSERT 앞에 SELECT 가 없다"를 주장하려면 실제 SQL 을 봐야 한다. */
    public static class RecordingInspector implements StatementInspector {
        static final List<String> STATEMENTS = java.util.Collections.synchronizedList(
                new java.util.ArrayList<>());

        @Override
        public String inspect(String sql) {
            STATEMENTS.add(sql);
            return sql;
        }
    }

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    SessionFactory sessionFactory;
    @PersistenceContext
    EntityManager entityManager;

    /**
     * 매핑을 은퇴시키고 DB 에는 남긴 테이블 (apps/api/CONTRACT.md §5-1). 옛 연습 흐름의 다섯과
     * 예약 장부({@code upload_intents})다. 옛 연습 다섯은 게스트 이관·탈퇴·호환 읽기가, 예약 장부는 보관함 저장소가
     * native SQL 로만 읽고 쓴다.
     */
    private static final Set<String> RETIRED_TABLES = Set.of(
            "practice_sessions", "coach_sessions", "coach_turns", "coaching_handoffs",
            "practice_reports", "upload_intents");

    /**
     * 테이블이 먼저 서고 코드가 뒤에 서는 것들 (SOMA-546 연습 0.1.0, V14). 스키마는 넓히기로 한 번에 들어가고
     * 각 기능이 붙을 때 Schema Entity 가 생긴다 — 붙이는 티켓이 여기서 빼고 위의 수를 올린다.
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
    @DisplayName("JPA metamodel은 관계 매핑 없이 정확히 91개 활성 엔티티를 포함한다")
    void mapsExactlyThirtyEightActiveEntities() {
        Set<Class<?>> entities = entityManager.getMetamodel().getEntities().stream()
                .map(jakarta.persistence.metamodel.Type::getJavaType)
                .collect(java.util.stream.Collectors.toSet());
        // 게시판 일곱(SOMA-873)이 돌아와 47개였고, 저녁 고정 알림 장부의 매핑을 내려 46개, 웹 문의·오디션 공고를 매핑해 48개, 블로그 글·앱 공지 포스터를 매핑해 50개, 리딩 회차 평가를 매핑해 51개, 분석 기록을 매핑해 52개, 대본 원본 파일·나누기 요청·예시 대본을 매핑해 55개, 게시판 글 사진을 매핑해 56개, 영상 받아쓰기 묶음을 매핑해 57개, 리딩의 같이 만들기·발음 보고서·다시 받아쓰기를 매핑해 60개, 배우 기억을 매핑해 61개, 연습 회차를 매핑해 62개, 결제 표 넷을 매핑해 66개, 코치 대화와 턴을 매핑해 68개, 조회수 사건·좋아요순의 굳힌 순서를 매핑해 70개, 연습 노트를 매핑해 71개, 노트 평가를 매핑해 72개, 배우 일지를 매핑해 73개, 광고 표 다섯을 매핑해 78개, 이탈 설문을 매핑해 79개, 작업 장부를 매핑해 80개, 연습 삭제의 두 장부를 매핑해 82개, 가입 유입 출처·Airbridge 기기 ID·유입 경로 답을 매핑해 85개, 스토어를 보고 올리는 최소 앱 판(SOMA-1150)을 매핑해 86개, 보상형 광고로 받은 코칭 1회를 매핑해 87개, 친구 초대 표 둘을 매핑해 89개, 1:1 메시지의 대화·메시지를 매핑해 91개다.
        assertThat(entities).hasSize(91);
        assertThat(entities).contains(ActorMemoryEntryEntity.class, PushTokenEntity.class);
        assertThat(entities).allMatch(type -> type.getSimpleName().endsWith("Entity"));
        assertThat(entities).allMatch(type -> java.util.Arrays.stream(type.getDeclaredFields())
                .noneMatch(field -> java.util.Arrays.stream(field.getAnnotations())
                        .anyMatch(annotation -> Set.of("ManyToOne", "OneToMany", "OneToOne", "ManyToMany", "Enumerated")
                                .contains(annotation.annotationType().getSimpleName()))));
        long jsonNodes = entities.stream().flatMap(type -> java.util.Arrays.stream(type.getDeclaredFields()))
                .filter(field -> field.getType().equals(tools.jackson.databind.JsonNode.class))
                .count();
        // 리딩 회차의 line_results(V13)·line_said(V32), 챌린지 AI 리포트의 result(V20), 분석 기록의 record(V14), 영상 받아쓰기
        // 묶음의 segments(V14), 연습 회차의 tags(V14)가 여기 든다.
        assertThat(jsonNodes).isEqualTo(10);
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
                "users", Set.of("nickname"));
        for (Class<?> entity : entities) {
            String table = entity.getAnnotation(Table.class).name();
            Set<String> databaseColumns = new java.util.HashSet<>(jdbc.queryForList("""
                    SELECT column_name
                    FROM information_schema.columns
                    WHERE table_schema = 'public' AND table_name = ?
                    """, String.class, table));
            databaseColumns.removeAll(retiredColumns.getOrDefault(table, Set.of()));
            Set<String> mappedColumns = hierarchy(entity)
                    .flatMap(type -> java.util.Arrays.stream(type.getDeclaredFields()))
                    .map(field -> field.getAnnotation(jakarta.persistence.Column.class))
                    .filter(java.util.Objects::nonNull)
                    .map(jakarta.persistence.Column::name)
                    .collect(java.util.stream.Collectors.toSet());

            assertThat(mappedColumns)
                    .as("%s가 %s의 전체 컬럼을 나타내야 한다", entity.getSimpleName(), table)
                    .isEqualTo(databaseColumns);
        }
    }

    @Test
    @Transactional
    @DisplayName("users: 값 CHECK 가 걸린 text 컬럼을 컨버터로 읽고 쓴다")
    void userRoundTrip() {
        UUID id = UUID.randomUUID();
        entityManager.persist(new UserEntity(id, "a@example.test", UserStatus.ACTIVE));
        entityManager.flush();
        entityManager.clear();

        UserEntity loaded = entityManager.find(UserEntity.class, id);
        assertThat(loaded.getStatus()).isEqualTo(UserStatus.ACTIVE);
        assertThat(loaded.getEmail()).isEqualTo("a@example.test");
        assertThat(loaded.getAgeConfirmedAt()).isNull();
        assertThat(loaded.getDeactivatedAt()).isNull();
        // server_default 가 발동했다 — 필드 초기화값을 주지 않은 결과다 (apps/api/CONTRACT.md §5-3-3).
        assertThat(loaded.getCreatedAt()).isNotNull();

        // DB 에 실제로 들어간 값은 Python enum 의 .value 다.
        assertThat(jdbc.queryForObject("SELECT status FROM users WHERE id = ?", String.class, id))
                .isEqualTo("active");
    }

    @Test
    @Transactional
    @DisplayName("user_profiles: 값 CHECK 컬럼과 생년월일을 읽고 쓰며 알림 토글은 켜진 채로 시작한다")
    void userProfileRoundTrip() {
        UUID userId = UUID.randomUUID();
        entityManager.persist(new UserEntity(userId, null, UserStatus.ACTIVE));
        entityManager.persist(new UserProfileEntity(userId, "김배우", ProfileGender.FEMALE,
                java.time.LocalDate.of(2001, 3, 14), ActingExperience.EXAM_PREP, ActingGoal.PROFESSIONAL));
        entityManager.flush();
        entityManager.persist(new UserProfileDirectionEntity(UUID.randomUUID(), userId, ActingDirection.MEDIA));
        entityManager.flush();
        entityManager.clear();

        UserProfileEntity loaded = entityManager.find(UserProfileEntity.class, userId);
        assertThat(loaded.getName()).isEqualTo("김배우");
        assertThat(loaded.getGender()).isEqualTo(ProfileGender.FEMALE);
        assertThat(loaded.getBirthDate()).isEqualTo(java.time.LocalDate.of(2001, 3, 14));
        assertThat(loaded.getExperience()).isEqualTo(ActingExperience.EXAM_PREP);
        assertThat(loaded.getGoal()).isEqualTo(ActingGoal.PROFESSIONAL);
        assertThat(loaded.getPhotoKey()).isNull();
        assertThat(loaded.getBio()).isNull();
        assertThat(loaded.getAgeBand()).isNull();
        // 토글 셋의 기본값은 모두 켜짐이다 (account.notification).
        assertThat(loaded.isNotifyAnalysisDone()).isTrue();
        assertThat(loaded.isNotifyChallenge()).isTrue();
        assertThat(loaded.isNotifyEveningReminder()).isTrue();
        assertThat(loaded.getCreatedAt()).isNotNull();

        // DB 에 실제로 들어간 값은 결정 12 의 값 이름이다.
        assertThat(jdbc.queryForMap(
                "SELECT gender, experience, goal FROM user_profiles WHERE user_id = ?", userId))
                .containsEntry("gender", "female")
                .containsEntry("experience", "exam_prep")
                .containsEntry("goal", "professional");
        assertThat(jdbc.queryForList(
                "SELECT direction FROM user_profile_directions WHERE user_id = ?", String.class, userId))
                .containsExactly("media");
    }

    @Test
    @Transactional
    @DisplayName("actor_memory_entries: 앱 생성 UUID·text converter·server default를 함께 보존한다")
    void actorMemoryRoundTrip() {
        UUID userId = UUID.randomUUID();
        entityManager.persist(new UserEntity(userId, "memory@example.test", UserStatus.ACTIVE));

        UUID id = UUID.randomUUID();
        entityManager.persist(new ActorMemoryEntryEntity(
                id, userId, ActorMemoryField.GOAL, "오디션 합격",
                ActorMemoryAuthor.ACTOR, null));
        entityManager.flush();
        entityManager.clear();

        ActorMemoryEntryEntity loaded = entityManager.find(ActorMemoryEntryEntity.class, id);
        assertThat(loaded.getUserId()).isEqualTo(userId);
        assertThat(loaded.getField()).isEqualTo(ActorMemoryField.GOAL);
        assertThat(loaded.getWrittenBy()).isEqualTo(ActorMemoryAuthor.ACTOR);
        assertThat(loaded.getValue()).isEqualTo("오디션 합격");
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.getUpdatedAt()).isNotNull();
        assertThat(jdbc.queryForMap(
                "SELECT field, written_by FROM actor_memory_entries WHERE id = ?", id))
                .containsEntry("field", "goal")
                .containsEntry("written_by", "actor");
    }

    @Test
    @Transactional
    @DisplayName("Persistable 구현 덕분에 신규 INSERT 앞에 SELECT 가 붙지 않는다 (apps/api/CONTRACT.md §5-3-2)")
    void newEntityDoesNotSelectBeforeInsert() {
        RecordingInspector.STATEMENTS.clear();

        UUID id = UUID.randomUUID();
        // Spring Data 의 save() 경로를 흉내낸다: isNew()==true 면 persist, 아니면 merge.
        UserEntity entity = new UserEntity(id, "b@example.test", UserStatus.DEACTIVATED);
        assertThat(entity.isNew()).isTrue();
        entityManager.persist(entity);
        entityManager.flush();

        List<String> statements = List.copyOf(RecordingInspector.STATEMENTS);
        assertThat(statements).anyMatch(sql -> sql.startsWith("insert into users"));
        assertThat(statements)
                .as("신규 저장에 SELECT 가 섞이면 merge() 경로로 샌 것이다: " + statements)
                .noneMatch(sql -> sql.toLowerCase().startsWith("select"));

        // 영속화 뒤에는 더 이상 신규가 아니다 → 재저장 시 merge 로 간다.
        assertThat(entity.isNew()).isFalse();
    }

    @Test
    @Transactional
    @DisplayName("앱 생성 UUID 활성 엔티티 20종의 실제 Spring Data save()가 INSERT 전 SELECT를 내지 않는다")
    void allActiveAppGeneratedIdsUsePersistOnSave() {
        RecordingInspector.STATEMENTS.clear();
        UUID userId=UUID.randomUUID(), documentId=UUID.randomUUID();
        UUID uploadId=UUID.randomUUID(), practiceId=UUID.randomUUID(), summaryId=UUID.randomUUID();
        var object=JsonNodeFactory.instance.objectNode().put("k","v");
        var array=JsonNodeFactory.instance.arrayNode().add("v");

        save(UserEntity.class,new UserEntity(userId,"all-"+userId+"@example.test",UserStatus.ACTIVE));
        save(UserIdentityEntity.class,new UserIdentityEntity(UUID.randomUUID(),userId,IdentityProvider.GOOGLE,"uid-"+userId));
        save(RefreshTokenEntity.class,new RefreshTokenEntity(UUID.randomUUID(),userId,"a".repeat(64),null,
                java.time.Instant.now(),java.time.Instant.now().plusSeconds(60)));
        save(ConsentDocumentEntity.class,new ConsentDocumentEntity(documentId,ConsentType.TERMS,"v-"+userId,"t","b",true));
        save(UserConsentEntity.class,new UserConsentEntity(UUID.randomUUID(),userId,documentId,ConsentAction.GRANTED,java.time.Instant.now()));
        save(ActorMemoryEntryEntity.class,new ActorMemoryEntryEntity(UUID.randomUUID(),userId,
                ActorMemoryField.GOAL,"목표",ActorMemoryAuthor.ACTOR,null));
        save(ActorMemoryEntity.class,new ActorMemoryEntity(UUID.randomUUID(),userId,"wants","원하는 것","actor"));
        save(PracticeEntity.class,new PracticeEntity(UUID.randomUUID(),userId,"conversing","three_layers_v1","분석","캐릭터 분석",
                java.time.Instant.now()));
        entityManager.flush();
        jdbc.update("INSERT INTO upload_intents(id,user_id,status,storage_provider,object_key,mime_type,size_bytes,expires_at) VALUES (?,?,'pending','s3',?,'video/mp4',1,now())",uploadId,userId,"key-"+userId);
        insertLegacyPractice(practiceId,userId,uploadId);
        save(TranscriptEntity.class,new TranscriptEntity(UUID.randomUUID(),practiceId,0,"text"));
        save(SummaryEntity.class,new SummaryEntity(summaryId,practiceId,"model",object,array,array));
        entityManager.flush();

        save(ExternalOperationEntity.class,new ExternalOperationEntity(UUID.randomUUID(),practiceId,userId,UUID.randomUUID(),OperationKind.ANALYZE,OperationStatus.PENDING,"b".repeat(64)));
        entityManager.persist(new UserProfileEntity(userId,"이름",ProfileGender.UNSPECIFIED,
                java.time.LocalDate.of(2001,3,14),ActingExperience.Y1_TO_3,ActingGoal.AUDITION));
        entityManager.persist(new PortfolioEntity(userId,"소개글")); entityManager.flush();
        save(UserProfileDirectionEntity.class,new UserProfileDirectionEntity(UUID.randomUUID(),userId,ActingDirection.STAGE));
        save(PortfolioCreditEntity.class,new PortfolioCreditEntity(UUID.randomUUID(),userId,"작품","역할",2025,PortfolioCreditKind.MUSICAL,0));
        save(PortfolioPhotoEntity.class,new PortfolioPhotoEntity(UUID.randomUUID(),userId,"portfolio/"+userId+".jpg","image/jpeg",1,
                java.time.Instant.now().plusSeconds(60)));
        save(GuestTransferCodeEntity.class,new GuestTransferCodeEntity(UUID.randomUUID(),userId,"c".repeat(64),
                java.time.Instant.now().plusSeconds(600)));
        save(SupportInquiryEntity.class,new SupportInquiryEntity(UUID.randomUUID(),"bug","a@example.test","문의 본문입니다",
                userId,null,"open",java.time.Instant.now()));
        save(BlogPostEntity.class,new BlogPostEntity(UUID.randomUUID(),"save-"+userId,"제목","요약","news","본문",null,"none",
                "draft",null,java.time.Instant.now(),java.time.Instant.now()));
        save(AppPosterEntity.class,new AppPosterEntity(UUID.randomUUID(),"save-"+userId,new String[]{"ios"},"제목",
                java.time.Instant.now()));
        save(CommunityPostImageEntity.class,new CommunityPostImageEntity(UUID.randomUUID(),userId,"community/"+userId+".jpg",
                "image/jpeg",1,java.time.Instant.now(),java.time.Instant.now().plusSeconds(60)));
        save(AccountCleanupOperationEntity.class,new AccountCleanupOperationEntity(UUID.randomUUID(),userId,
                AccountCleanupKind.KAKAO_UNLINK,"d1:payload",java.time.Instant.now(),java.time.Instant.now().plusSeconds(600)));
        entityManager.persist(new AnomalyEntity(summaryId,IntentImpact.REVERSAL,Severity.HIGH));
        entityManager.flush();
        // 보관함(V14): 영상은 users 만 참조한다.
        UUID videoId=UUID.randomUUID(), newPracticeId=UUID.randomUUID();
        save(VideoEntity.class,new VideoEntity(videoId,userId,"videos/"+userId+".mp4","video/mp4",1,1));
        entityManager.flush();
        // 분석 기록(V14)은 0.1.0 회차(practices)를 가리킨다.
        jdbc.update("""
                INSERT INTO practices(id,user_id,video_id,root_id,ordinal,stage,experience_version,blockage_kind,sub_branch)
                VALUES (?,?,?,?,1,'analyzing','legacy','그 외','그 외')
                """,newPracticeId,userId,videoId,newPracticeId);
        save(AnalysisEntity.class,new AnalysisEntity(UUID.randomUUID(),newPracticeId,"legacy","ready","model",object,
                java.time.Instant.now(),java.time.Instant.now()));
        save(VideoTranscriptEntity.class,new VideoTranscriptEntity(UUID.randomUUID(),videoId,"ready","stt",array,
                java.time.Instant.now()));
        entityManager.flush();
        // 결제(V64): 구독 → 결제 순으로 FK 를 따른다.
        UUID subscriptionId=UUID.randomUUID();
        save(BillingSubscriptionEntity.class,new BillingSubscriptionEntity(subscriptionId,userId,"expired","toss",3900,"monthly"));
        save(BillingCheckoutEntity.class,new BillingCheckoutEntity(UUID.randomUUID(),userId,"state-"+userId,"subscribe",
                "ck-"+userId,"order-"+userId,"open",java.time.Instant.now().plusSeconds(600),"monthly"));
        save(BillingProGrantEntity.class,new BillingProGrantEntity(UUID.randomUUID(),userId,java.time.Instant.now(),
                java.time.Instant.now().plusSeconds(60),"test"));
        entityManager.flush();
        save(BillingPaymentEntity.class,new BillingPaymentEntity(UUID.randomUUID(),subscriptionId,userId,"pay-"+userId,"first",
                3900,"done",java.time.Instant.now(),java.time.Instant.now().plusSeconds(60),1));
        entityManager.flush();
        // 코치 대화(V14)는 회차를, 턴은 대화를 가리킨다.
        UUID conversationId=UUID.randomUUID();
        save(CoachConversationEntity.class,new CoachConversationEntity(conversationId,newPracticeId,UUID.randomUUID(),
                java.time.Instant.now()));
        entityManager.flush();
        save(CoachMessageEntity.class,new CoachMessageEntity(UUID.randomUUID(),conversationId,0,"ai","첫 질문",
                java.time.Instant.now()));
        entityManager.flush();
        UUID coachNoteId=UUID.randomUUID();
        save(CoachNoteEntity.class,new CoachNoteEntity(coachNoteId,conversationId,"v2","action",1,java.time.Instant.now()));
        entityManager.flush();
        save(NoteRatingEntity.class,new NoteRatingEntity(UUID.randomUUID(),newPracticeId,coachNoteId,userId,"helpful",
                UUID.randomUUID(),java.time.Instant.now()));
        entityManager.flush();
        save(ActorJournalEntity.class,new ActorJournalEntity(UUID.randomUUID(),userId,newPracticeId,"{}",java.time.Instant.now()));
        entityManager.flush();
        // 리딩(V13): 대본 → 배역 → 줄 → 회차 → 녹음·암기 상태 순으로 FK 를 따른다.
        UUID scriptId=UUID.randomUUID(), characterId=UUID.randomUUID(), lineId=UUID.randomUUID(), readingId=UUID.randomUUID();
        save(ScriptEntity.class,new ScriptEntity(scriptId,userId,"대본","원문","d".repeat(64),ScriptSource.PASTE,UUID.randomUUID(),"c".repeat(64)));
        entityManager.flush();
        save(ScriptCharacterEntity.class,new ScriptCharacterEntity(characterId,scriptId,"니나",0,null));
        entityManager.flush();
        save(ScriptLineEntity.class,new ScriptLineEntity(lineId,scriptId,1,ScriptLineKind.DIALOGUE,characterId,"안녕"));
        entityManager.flush();
        save(ReadingSessionEntity.class,new ReadingSessionEntity(readingId,scriptId,userId,UUID.randomUUID(),new UUID[]{characterId},
                ReadingMode.READ,lineId,lineId,ReadingAdvance.SILENCE,true,ReadingSessionStatus.IN_PROGRESS,lineId,array));
        entityManager.flush();
        save(ReadingRecordingEntity.class,new ReadingRecordingEntity(UUID.randomUUID(),userId,readingId,lineId,UUID.randomUUID(),1,
                "reading/"+userId+".m4a","audio/mp4",1,1,null,TranscriptSource.NONE,null));
        save(LineMemorizationEntity.class,new LineMemorizationEntity(UUID.randomUUID(),userId,lineId,MemorizationStatus.MEMORIZED));
        UUID sourceId=UUID.randomUUID();
        save(ScriptUploadEntity.class,new ScriptUploadEntity(sourceId,userId,"scripts/"+userId+".pdf","대본.pdf",1,java.time.Instant.now()));
        entityManager.flush();
        save(ScriptImportEntity.class,new ScriptImportEntity(UUID.randomUUID(),userId,UUID.randomUUID(),"e".repeat(64),"대본","file","원문",
                "f".repeat(64)));
        save(ScriptCocreationEntity.class,new ScriptCocreationEntity(UUID.randomUUID(),userId,UUID.randomUUID()));
        save(ReadingPronunciationReportEntity.class,new ReadingPronunciationReportEntity(UUID.randomUUID(),readingId,userId,"queued"));
        save(ReadingSessionRatingEntity.class,new ReadingSessionRatingEntity(UUID.randomUUID(),readingId,userId,"good",null,
                UUID.randomUUID(),java.time.Instant.now(),java.time.Instant.now()));
        entityManager.flush();
        // 광고(V66·V78): 노출·클릭은 광고와 사용자를 가리킨다.
        UUID adId=UUID.randomUUID();
        save(AdEntity.class,new AdEntity(adId,"direct","active",new String[]{"home_top"},"all",0,"광고주",null,null,null,null,
                null,"https://example.com",null,100,null,null,java.time.Instant.now()));
        entityManager.flush();
        save(AdEventEntity.class,new AdEventEntity(UUID.randomUUID(),adId,userId,"home_top","click",java.time.LocalDate.now(),
                java.time.Instant.now()));
        save(AdServeEntity.class,new AdServeEntity(UUID.randomUUID(),userId,java.time.Instant.now()));
        save(PracticeFeedbackEntity.class,new PracticeFeedbackEntity(UUID.randomUUID(),userId,"coach","leave",UUID.randomUUID(),
                java.time.Instant.now()));
        save(AiJobEntity.class,new AiJobEntity(UUID.randomUUID(),userId,"analyze",UUID.randomUUID(),UUID.randomUUID(),"f".repeat(64),
                java.time.Instant.now()));
        save(PracticeDeletionMarkEntity.class,new PracticeDeletionMarkEntity(UUID.randomUUID(),userId,java.time.Instant.now(),false,
                java.time.Instant.now()));
        entityManager.flush();
        // 1:1 메시지(V108)는 두 사람을 가리킨다.
        UUID partnerId=UUID.randomUUID(), directConversationId=UUID.randomUUID();
        save(UserEntity.class,new UserEntity(partnerId,"partner-"+partnerId+"@example.test",UserStatus.ACTIVE));
        save(DirectConversationEntity.class,new DirectConversationEntity(directConversationId,userId,partnerId,null,java.time.Instant.now()));
        entityManager.flush();
        save(DirectMessageEntity.class,new DirectMessageEntity(UUID.randomUUID(),directConversationId,userId,"안녕하세요",UUID.randomUUID(),
                "e".repeat(64),java.time.Instant.now()));
        entityManager.flush();

        List<String> statements=List.copyOf(RecordingInspector.STATEMENTS);
        assertThat(statements.stream().filter(sql->sql.startsWith("insert into "))
                .map(sql->sql.substring("insert into ".length()).split(" ")[0]).distinct()).hasSize(54);
        assertThat(statements).noneMatch(sql->sql.stripLeading().toLowerCase().startsWith("select"));
        assertThat(jdbc.queryForObject("SELECT intent_impact FROM anomalies WHERE summary_id=?",String.class,summaryId)).isEqualTo("반전");
    }

    @Test
    @Transactional
    @DisplayName("JsonNode는 객체·배열·SQL NULL·JSON null을 실제 jsonb 왕복에서 구분한다")
    void jsonbPreservesFourCases() {
        UUID user=UUID.randomUUID(),sqlNullUpload=UUID.randomUUID(),jsonNullUpload=UUID.randomUUID();
        UUID sqlNullPractice=UUID.randomUUID(),jsonNullPractice=UUID.randomUUID();
        entityManager.persist(new UserEntity(user,"json-"+user+"@example.test",UserStatus.ACTIVE)); entityManager.flush();
        jdbc.update("INSERT INTO upload_intents(id,user_id,status,storage_provider,object_key,mime_type,size_bytes,expires_at) VALUES (?,?, 'pending','s3',?,'video/mp4',1,now()), (?,?, 'pending','s3',?,'video/mp4',1,now())",sqlNullUpload,user,"json-sql-null-"+user,jsonNullUpload,user,"json-null-"+user);
        insertLegacyPractice(sqlNullPractice,user,sqlNullUpload);
        insertLegacyPractice(jsonNullPractice,user,jsonNullUpload);
        UUID sqlNull=UUID.randomUUID(),jsonNull=UUID.randomUUID();
        ExternalOperationEntity first = new ExternalOperationEntity(sqlNull, sqlNullPractice, user,
                UUID.randomUUID(), OperationKind.ANALYZE, OperationStatus.PENDING, "a".repeat(64));
        ExternalOperationEntity second = new ExternalOperationEntity(jsonNull, jsonNullPractice, user,
                UUID.randomUUID(), OperationKind.ANALYZE, OperationStatus.PENDING, "b".repeat(64));
        // 이 매핑은 표의 주인(platform/operation) 안에 있어 칸을 이 패키지에서 바로 읽고 쓰지 못한다.
        ReflectionTestUtils.setField(second, "responsePayload", JsonNodeFactory.instance.nullNode());
        entityManager.persist(first);
        entityManager.persist(second);
        UUID summaryId = UUID.randomUUID();
        entityManager.persist(new SummaryEntity(summaryId, jsonNullPractice, "m",
                JsonNodeFactory.instance.objectNode().put("scene_summary", "장면"),
                JsonNodeFactory.instance.arrayNode().add("관찰"), JsonNodeFactory.instance.arrayNode()));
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
        assertThat(entityManager.find(SummaryEntity.class, summaryId).getRaw())
                .isEqualTo(JsonNodeFactory.instance.objectNode().put("scene_summary", "장면"));
        assertThat(entityManager.find(SummaryEntity.class, summaryId).getObservationsJson())
                .isEqualTo(JsonNodeFactory.instance.arrayNode().add("관찰"));
    }

    /** 옛 연습은 매핑이 없다 — 그 행에 매달리는 활성 엔티티를 위해 SQL 로 심는다. */
    private void insertLegacyPractice(UUID id, UUID userId, UUID uploadId) {
        jdbc.update("""
                INSERT INTO practice_sessions (id,user_id,upload_intent_id,status,situation,character_context,goal,
                    blockage_kind,sub_branch)
                VALUES (?,?,?,'analyzing','s','c','g','분석','캐릭터 분석')
                """, id, userId, uploadId);
    }

    private <T> T save(Class<T> type,T entity){
        var information=JpaEntityInformationSupport.getEntityInformation(type,entityManager);
        return new SimpleJpaRepository<T,UUID>(information,entityManager).save(entity);
    }

    private static Stream<Class<?>> hierarchy(Class<?> type) {
        Stream.Builder<Class<?>> classes = Stream.builder();
        for (Class<?> current = type; current != null && current != Object.class;
                current = current.getSuperclass()) {
            classes.add(current);
        }
        return classes.build();
    }
}
