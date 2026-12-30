package com.acttub.actingapi.account.consent;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.ConsentType;
import com.acttub.actingapi.platform.web.OutputLanguage;
import jakarta.persistence.Tuple;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;

interface ConsentDocumentJpaRepository
        extends JpaRepository<ConsentDocumentEntity, UUID> {
    /** 같은 판이라도 말이 다르면 다른 행이다 (SOMA-544). */
    Optional<ConsentDocumentEntity> findByTypeAndVersionAndLocale(
            ConsentType type, String version, String locale);

    /** 한국어 정본에서 버전을 먼저 고르고 그 버전의 요청 언어 번역을 찾아 없으면 정본을 쓴다.
     * DISTINCT ON의 순서와 화면에 내보낼 순서는 다르므로 마지막에 CASE로 다시 정렬한다. */
    @NativeQuery("""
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
                       c.id,d.type,d.version,d.title,
                       CASE WHEN :withBody THEN d.body END AS body,d.required,d.published_at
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
            """)
    List<Tuple> latest(String locale, boolean withBody);

    default List<ConsentDocument> listLatestDocuments() {
        return latestDocuments(true);
    }

    /** 보호 요청에서 동의를 판정할 때는 본문만 비운다. */
    default List<ConsentDocument> listLatestDocumentsWithoutBody() {
        return latestDocuments(false);
    }

    private List<ConsentDocument> latestDocuments(boolean withBody) {
        return latest(ConsentLocale.of(OutputLanguage.current()), withBody).stream()
                .map(ConsentDocumentJpaRepository::document).toList();
    }

    default ConsentDocument findDocument(UUID documentId) {
        return findById(documentId).map(ConsentDocumentJpaRepository::document).orElse(null);
    }

    private static ConsentDocument document(ConsentDocumentEntity entity) {
        return new ConsentDocument(
                entity.getId(),
                entity.type.dbValue(),
                entity.version,
                entity.title,
                entity.body,
                entity.required,
                entity.publishedAt);
    }

    private static ConsentDocument document(Tuple row) {
        return new ConsentDocument(
                row.get("id", UUID.class),
                ConsentType.valueOf(row.get("type", String.class).toUpperCase(Locale.ROOT)).dbValue(),
                row.get("version", String.class),
                row.get("title", String.class),
                row.get("body", String.class),
                row.get("required", Boolean.class),
                row.get("published_at", Instant.class));
    }
}
