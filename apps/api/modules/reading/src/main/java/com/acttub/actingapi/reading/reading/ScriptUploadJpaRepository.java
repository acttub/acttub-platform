package com.acttub.actingapi.reading.reading;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** {@code script_uploads} 를 읽고 쓰는 문장(apps/api/CONTRACT.md §5-9). */
interface ScriptUploadJpaRepository extends Repository<ScriptUploadEntity, UUID> {

    /**
     * @param fileName 올린 사람이 붙인 이름
     * @param rawText 뽑은 글. 대본에 연결돼 원본 행에서 비웠으면 그 대본의 원문이다(같은 글). 아직 읽지 않았으면 {@code null}
     * @param failure 읽거나 나누지 못한 이유. 없으면 {@code null}
     * @param linked 대본에 연결됐다
     * @param linkedRequestId 연결한 나누기 요청의 request_id. 연결 전이면 {@code null}
     */
    record Upload(UUID id, String objectKey, String fileName, long byteSize, String rawText, String failure, boolean linked,
            UUID linkedRequestId) {
    }

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into ScriptUploadEntity (id, userId, objectKey, fileName, byteSize, expiresAt, createdAt, updatedAt)
            values (:id, :userId, :objectKey, :fileName, :byteSize, :expiresAt, :now, :now)
            """)
    int insert(UUID id, UUID userId, String objectKey, String fileName, long byteSize, Instant expiresAt, Instant now);

    /** 그 사람이 {@code since} 뒤에 받은 올릴 자리의 수. */
    @Query("select count(u) from ScriptUploadEntity u where u.userId = :userId and u.createdAt > :since")
    long countSince(UUID userId, Instant since);

    /**
     * 연결 때 원본 행의 글은 비우므로 연결된 원본의 글은 그 대본의 원문에서 읽는다 — 대본은 이 글로 만들었다. 연결한 요청은 그
     * 대본으로 이어진 나누기 요청 가운데 가장 먼저 만든 것이다.
     */
    @Query("""
            select new com.acttub.actingapi.reading.reading.ScriptUploadJpaRepository$Upload(
                   u.id, u.objectKey, u.fileName, u.byteSize, coalesce(u.rawText, s.rawText), u.failure, u.scriptId is not null,
                   (select i.requestId from ScriptImportEntity i
                    where i.uploadId = u.id and i.scriptId = u.scriptId
                    order by i.createdAt limit 1))
            from ScriptUploadEntity u left join ScriptEntity s on s.id = u.scriptId
            where u.id = :id and u.userId = :userId
            """)
    Upload find(UUID id, UUID userId);

    /**
     * 그 나누기 요청이 원본 파일로 넣은 것이면 그 파일을 대본에 잇고 뽑은 글을 비운다 — 글은 대본에 있고 원본은 대본과 함께
     * 지워진다. 이미 이어진 파일은 0행이다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptUploadEntity u set u.scriptId = :scriptId, u.rawText = null, u.updatedAt = :now
            where u.scriptId is null
              and u.id = (select i.uploadId from ScriptImportEntity i where i.id = :importId)
            """)
    int linkToScript(UUID importId, UUID scriptId, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ScriptUploadEntity u
            set u.rawText = :rawText, u.updatedAt = :now
            where u.id = :id
            """)
    int saveText(UUID id, String rawText, Instant now);

    // v9부터 개인정보 동의에 리딩이 포함된다. 같은 판의 마지막 결정만 본다(ScriptUploadConsentParityIT).
    String PRIVACY_COVERS_READING = """
            EXISTS (SELECT 1 FROM consent_documents pd
                    WHERE pd.type='privacy'
                      AND (CASE WHEN pd.version ~ '^v[0-9]+$' THEN CAST(substring(pd.version FROM 2) AS integer) ELSE 0 END) >= 9
                      AND (SELECT pc.action FROM user_consents pc
                           WHERE pc.user_id=u.user_id AND pc.document_id=pd.id
                           ORDER BY pc.occurred_at DESC,pc.id DESC LIMIT 1)='granted')
            """;

    // 보관을 시작할 때는 현재 문서(한국어 행)에 대한 동의를 확인한다.
    String CURRENT_SPLIT_DECISION = "(CASE WHEN " + PRIVACY_COVERS_READING + """
            THEN 'granted' ELSE
            (SELECT c.action FROM user_consents c
             WHERE c.user_id=u.user_id
               AND c.document_id=(SELECT d.id FROM consent_documents d WHERE d.type='script_split' AND d.locale='ko'
                                  ORDER BY d.published_at DESC,d.id DESC LIMIT 1)
             ORDER BY c.occurred_at DESC,c.id DESC LIMIT 1) END)
            """;

    // 이미 보관 중인 원본은 새 문서만 나왔다고 지우지 않는다. 판에 관계없이 마지막 결정을 본다.
    String LATEST_SPLIT_DECISION = "(CASE WHEN " + PRIVACY_COVERS_READING + """
            THEN 'granted' ELSE
            (SELECT c.action FROM user_consents c JOIN consent_documents d ON d.id=c.document_id
             WHERE c.user_id=u.user_id AND d.type='script_split'
             ORDER BY c.occurred_at DESC,c.id DESC LIMIT 1) END)
            """;

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            UPDATE script_uploads u
            SET failure=:failure,
                kept_until=CASE WHEN
                """ + CURRENT_SPLIT_DECISION + """
                                ='granted'
                                 AND (SELECT count(*) FROM script_uploads k WHERE k.user_id=u.user_id AND k.kept_until IS NOT NULL)<:kept
                                THEN CAST(:keptUntil AS timestamptz) END,
                updated_at=:now
            WHERE u.id=:id AND u.script_id IS NULL
            """)
    int recordFailure(UUID id, String failure, int kept, Instant keptUntil, Instant now);

    record Removed(UUID userId, String objectKey, Instant expiresAt) {
    }

    @NativeQuery("""
            WITH stale AS (
                SELECT u.id FROM script_uploads u
                WHERE u.script_id IS NULL
                  AND ((u.kept_until IS NULL AND u.created_at<:before)
                       OR u.kept_until<:now
                       OR (u.kept_until IS NOT NULL AND
                       """ + LATEST_SPLIT_DECISION + """
                            IS DISTINCT FROM 'granted'))
                ORDER BY u.created_at
                LIMIT 500
                FOR UPDATE OF u SKIP LOCKED
            ), removed AS (
                DELETE FROM script_uploads u USING stale WHERE u.id=stale.id
                RETURNING u.user_id,u.object_key,u.expires_at
            )
            SELECT user_id,object_key,expires_at FROM removed
            """)
    List<Removed> sweepUnlinked(Instant before, Instant now);

    record Source(String objectKey, Instant expiresAt) {
    }

    /** 지우는 행과 돌려주는 키가 일치해야 한다. 읽은 뒤 지우면 그 사이에 연결된 파일의 키가 빠질 수 있다. */
    @NativeQuery("""
            WITH removed AS (DELETE FROM script_uploads WHERE user_id=:userId RETURNING object_key,expires_at)
            SELECT object_key,expires_at FROM removed
            """)
    List<Source> removeOfUser(UUID userId);

    @NativeQuery("""
            WITH removed AS (DELETE FROM script_uploads WHERE script_id=:scriptId RETURNING object_key,expires_at)
            SELECT object_key,expires_at FROM removed
            """)
    List<Source> removeOfScript(UUID scriptId);
}
