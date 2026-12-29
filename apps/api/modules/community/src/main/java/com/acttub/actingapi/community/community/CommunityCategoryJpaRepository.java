package com.acttub.actingapi.community.community;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface CommunityCategoryJpaRepository extends JpaRepository<CommunityCategoryEntity, UUID> {

    List<CommunityCategoryEntity> findByActiveTrueOrderBySortOrderAscSlugAsc();

    Optional<CommunityCategoryEntity> findBySlugAndActiveTrue(String slug);
}
