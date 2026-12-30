package com.acttub.actingapi.account.consent.adapter.db;

import static com.acttub.actingapi.platform.persistence.NativeTuples.list;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AgeConfirmation;
import com.acttub.actingapi.account.consent.app.ConsentRepository;
import com.acttub.actingapi.account.consent.domain.ConsentDocument;
import com.acttub.actingapi.account.consent.domain.ConsentEvent;
import com.acttub.actingapi.account.consent.domain.ConsentLocale;
import com.acttub.actingapi.account.consent.domain.CurrentConsent;
import com.acttub.actingapi.account.consent.schema.ConsentDocumentEntity;
import com.acttub.actingapi.account.consent.schema.UserConsentEntity;
import com.acttub.actingapi.platform.schema.ConsentAction;
import com.acttub.actingapi.platform.web.OutputLanguage;
import com.acttub.actingapi.platform.schema.ConsentType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 동의 문서와 그 이력의 저장소.
 *
 * <p>문서와 결정을 함께 해석하는 일(미결정 판정, 가입 결정의 확인)은 여기가 아니라
 * {@code ConsentService} 가 한다 — 바깥 포트도 그쪽이 구현한다. 여기는 읽고 쌓기만 한다.
 */
@Repository
class PostgresConsentRepository implements ConsentRepository {
    private final ConsentDocumentJpaRepository documents;
    private final UserConsentJpaRepository consents;
    private final EntityManager entityManager;
    private final TransactionTemplate transaction;
    private final AgeConfirmation ages;

    PostgresConsentRepository(
            ConsentDocumentJpaRepository documents,
            UserConsentJpaRepository consents,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager,
            AgeConfirmation ages) {
        this.ages = ages;
        this.documents = documents;
        this.consents = consents;
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * `db/store.py:PostgresStore.list_latest_consent_documents` 대응.
     *
     * <p><b>응답 순서는 약관 · 수집·이용 동의 · AI 분석 · 탈퇴 후 보관이다</b> — 동의 화면이 그
     * 순서로 그린다. {@code consent_type_t} 이던 시절에는 enum 정의 순서가 이 일을 대신했지만,
     * text 가 된 지금은 사전순({@code ai_analysis, privacy, terms})으로 뒤집힌다.
     * 그래서 바깥에서 {@code CASE} 로 못박는다 (SOMA-462).
     *
     * <p><b>안쪽 질의는 건드리지 않는다.</b> {@code DISTINCT ON} 은 {@code ORDER BY} 선행
     * 표현식이 자기와 같기를 요구해서, 안쪽에 {@code CASE} 를 넣으면
     * {@code SELECT DISTINCT ON expressions must match initial ORDER BY expressions} 로
     * 거부당한다. 안쪽의 정렬은 종류마다 <b>어느 판을 고를지</b>(가장 최근 것)를 정하는
     * 일이고, 바깥 정렬은 고른 것들을 보여줄 순서를 정하는 일이다 (apps/api/CONTRACT.md §5-8).
     */
    /**
     * <p><b>말은 요청에서 온다</b> (SOMA-544). 인자로 받지 않는 이유는 이 조회를 부르는
     * 자리가 넷이고 그 위로 게이트까지 이어져 있어서다 — 한 요청이 어느 말을 쓰는지는
     * 프롬프트와 같은 자리({@link OutputLanguage})에서 한 번만 읽는다. 요청 밖에서
     * 부르면 정본(한국어)이다.
     *
     * <p>현행 판은 <b>한국어 문서가 정한다.</b> 번역본은 그 판에 딸린 것이고, 없으면
     * 한국어를 보여준다 — 동의 화면이 비는 것보다 낫다.
     */
    @Override
    public List<ConsentDocument> listLatestDocuments() {
        return latestDocuments("d.body");
    }

    /** 같은 질의에서 본문 칸만 비운다. 판·필수 여부·순서가 {@link #listLatestDocuments} 와 같아야 판정이 같다. */
    @Override
    public List<ConsentDocument> listLatestDocumentsWithoutBody() {
        return latestDocuments("NULL::text AS body");
    }

    /** @param body {@code picked} 가 고르는 본문 칸. 이 클래스 안의 상수 두 가지 가운데 하나다 */
    private List<ConsentDocument> latestDocuments(String body) {
        return list(entityManager.createNativeQuery("""
                WITH canonical AS (
                    SELECT DISTINCT ON(consent_documents.type)
                           consent_documents.id,
                           consent_documents.type, consent_documents.version
                    FROM consent_documents
                    WHERE consent_documents.locale = 'ko'
                    ORDER BY consent_documents.type,
                             consent_documents.published_at DESC,
                             consent_documents.id DESC),
                picked AS (
                    SELECT DISTINCT ON(d.type)
                           c.id,d.type,d.version,d.title,%s,d.required,d.published_at
                    FROM consent_documents d
                    JOIN canonical c ON c.type = d.type AND c.version = d.version
                    WHERE d.locale IN (:locale, 'ko')
                    ORDER BY d.type, (d.locale = :locale) DESC, d.id DESC)
                SELECT id,type,version,title,body,required,published_at
                FROM picked
                ORDER BY CASE picked.type
                             WHEN 'terms' THEN 1
                             WHEN 'privacy' THEN 2
                             WHEN 'ai_analysis' THEN 3
                             WHEN 'retention' THEN 4
                             WHEN 'data_sharing' THEN 5
                             WHEN 'cloud_voice' THEN 6
                             WHEN 'script_split' THEN 7
                         END
                """.formatted(body), Tuple.class)
                .setParameter("locale", requestLocale())).stream()
                .map(PostgresConsentRepository::document)
                .toList();
    }

    /** 이 요청이 읽을 동의 문서의 말. 아는 말이 아니면 정본(한국어). */
    private static String requestLocale() {
        return ConsentLocale.of(OutputLanguage.current());
    }

    @Override
    public ConsentDocument findDocument(UUID documentId) {
        return documents.findById(documentId)
                .map(PostgresConsentRepository::document)
                .orElse(null);
    }

    /**
     * 판의 종류·필수 여부는 같은 질의로 읽는다. 행위마다 문서를 다시 읽으면 동의 기록 수만큼 질의가 는다.
     *
     * <p>보호 요청마다 도는 조회라 문서마다 마지막 결정 하나만 색인으로 찾는다. 결정은 지우지 않고 쌓이므로, 회원의 결정을 모두
     * 읽어 추리면 결정을 자주 바꾼 회원의 요청이 그만큼 느려진다.
     */
    @Override
    public List<CurrentConsent> currentConsentsOf(UUID userId) {
        return list(entityManager.createNativeQuery("""
                SELECT c.id,c.user_id,c.document_id,c.action,c.occurred_at,
                       d.type AS document_type,d.required AS document_required
                FROM consent_documents d
                CROSS JOIN LATERAL (
                    SELECT id,user_id,document_id,action,occurred_at
                    FROM user_consents
                    WHERE user_id=:userId AND document_id=d.id
                    ORDER BY occurred_at DESC,id DESC
                    LIMIT 1) c
                ORDER BY c.document_id
                """, Tuple.class)
                .setParameter("userId", userId)).stream()
                .map(row -> new CurrentConsent(
                        consent(row),
                        type(row.get("document_type", String.class)),
                        row.get("document_required", Boolean.class)))
                .toList();
    }

    /**
     * 돌려주는 값은 <b>저장된 값</b>이다. {@code timestamptz} 는 마이크로초까지만 담으므로 시계가 준
     * 나노초를 그대로 돌려주면, 같은 결정을 다시 보낸 응답(저장된 행을 읽은 것)과 1µs 가 갈릴 수 있다 —
     * 응답을 6자리로 자를 때 첫 값은 반올림되고 저장된 값은 내림되기 때문이다. 저장 전에 같은
     * 정밀도로 잘라 둘을 같게 한다.
     */
    @Override
    public ConsentEvent record(UUID userId, UUID documentId, String action, Instant occurredAt) {
        UUID id = UUID.randomUUID();
        Instant stored = occurredAt.truncatedTo(ChronoUnit.MICROS);
        consents.save(new UserConsentEntity(
                id,
                userId,
                documentId,
                ConsentAction.valueOf(action.toUpperCase(Locale.ROOT)),
                stored));
        return new ConsentEvent(id, userId, documentId, action, stored);
    }

    /** 계정 행의 칸이라 {@code auth} 가 읽고 쓴다. 게스트의 첫 동의에 실린 확인을 그 동의와 함께 남긴다. */
    @Override
    public boolean ageConfirmed(UUID userId) {
        return ages.confirmed(userId);
    }

    @Override
    public void confirmAge(UUID userId, Instant now) {
        ages.confirm(userId, now);
    }

    /**
     * 아는 어휘인지 확인하고 DB 값을 그대로 돌려준다.
     *
     * <p><b>Domain Model 이 문자열을 들되 느슨해지지는 않게 하는 자리다.</b> 열거형은
     * {@code jakarta.persistence} 를 끌고 있어 {@code domain} 으로 들일 수 없지만, 그렇다고
     * 어휘 밖 값을 통과시키면 재편이 실패 경로를 넓힌다 — 스키마를 먼저 넓히고 코드를 나중에
     * 좁히는 배포 순서에서 <b>DB 에 값이 먼저, 자바가 나중</b>은 실제로 일어난다. 종전처럼
     * 여기서 터지고 500 이 난다. ({@code practice} 가 검증 없이 문자열을 쓰는 것은 그쪽이
     * 재편 전부터 그랬기 때문이고, 이 넷은 열거형이었다.)
     */
    private static String type(String raw) {
        return ConsentType.valueOf(raw.toUpperCase(Locale.ROOT)).dbValue();
    }

    private static String action(String raw) {
        return ConsentAction.valueOf(raw.toUpperCase(Locale.ROOT)).dbValue();
    }

    private static ConsentDocument document(ConsentDocumentEntity entity) {
        return new ConsentDocument(
                entity.getId(),
                entity.getType().dbValue(),
                entity.getVersion(),
                entity.getTitle(),
                entity.getBody(),
                entity.isRequired(),
                entity.getPublishedAt());
    }

    private static ConsentDocument document(Tuple row) {
        return new ConsentDocument(
                row.get("id", UUID.class),
                type(row.get("type", String.class)),
                row.get("version", String.class),
                row.get("title", String.class),
                row.get("body", String.class),
                row.get("required", Boolean.class),
                row.get("published_at", Instant.class));
    }

    private static ConsentEvent consent(Tuple row) {
        return new ConsentEvent(
                row.get("id", UUID.class),
                row.get("user_id", UUID.class),
                row.get("document_id", UUID.class),
                action(row.get("action", String.class)),
                row.get("occurred_at", Instant.class));
    }

}
