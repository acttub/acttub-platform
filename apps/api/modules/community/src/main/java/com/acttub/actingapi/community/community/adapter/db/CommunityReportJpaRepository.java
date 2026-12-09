package com.acttub.actingapi.community.community.adapter.db;

import java.util.UUID;

import com.acttub.actingapi.community.community.schema.CommunityReportEntity;
import org.springframework.data.jpa.repository.JpaRepository;

interface CommunityReportJpaRepository extends JpaRepository<CommunityReportEntity, UUID> {
}
