package com.acttub.actingapi.community.community.adapter.db;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.community.community.schema.CommunityReportEntity;
import com.acttub.actingapi.platform.schema.ReportStatus;
import com.acttub.actingapi.platform.schema.ReportTargetType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface CommunityReportJpaRepository extends JpaRepository<CommunityReportEntity, UUID> {

    /** 그 대상에 그 상태의 신고를 넣은 서로 다른 사람들. */
    @Query("""
            select distinct report.reporterId from CommunityReportEntity report
            where report.targetType = :targetType and report.targetId = :targetId and report.status = :status
            """)
    List<UUID> findReporters(ReportTargetType targetType, UUID targetId, ReportStatus status);
}
