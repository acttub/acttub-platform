package com.acttub.actingapi.account.consent.adapter.db;

import java.util.UUID;

import com.acttub.actingapi.account.consent.schema.UserConsentEntity;
import org.springframework.data.jpa.repository.JpaRepository;

interface UserConsentJpaRepository extends JpaRepository<UserConsentEntity, UUID> {
}
