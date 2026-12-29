package com.acttub.actingapi.community.challenge.adapter.db;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.community.challenge.schema.EntryAiReportEntity;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 지운 AI 리포트 기능이 남긴 {@code entry_ai_reports} 를 파기하는 문장. 새 행은 생기지 않는다. */
interface EntryAiReportJpaRepository extends Repository<EntryAiReportEntity, UUID> {

    /** 참여작을 지웠다 — 본문·비교 자료를 파기하고 행은 이력으로 남긴다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update EntryAiReportEntity r set r.result = null, r.purgedAt = :now where r.entryId = :entryId")
    int purge(UUID entryId, Instant now);

    /** 파기한 지 보관 기간이 지난 리포트의 이력을 지운다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from EntryAiReportEntity r where r.purgedAt < :before")
    int deletePurgedBefore(Instant before);
}
