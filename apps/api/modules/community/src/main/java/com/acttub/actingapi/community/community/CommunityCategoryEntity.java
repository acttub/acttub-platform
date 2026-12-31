package com.acttub.actingapi.community.community;

import java.time.Instant;
import java.util.UUID;
import jakarta.persistence.*;

import com.acttub.actingapi.platform.schema.AppGeneratedUuidEntity;

@Entity
@Table(name = "community_categories")
class CommunityCategoryEntity extends AppGeneratedUuidEntity {

    @Column(nullable = false)
    public String slug;

    @Column(nullable = false)
    public String name;

    public String description;

    @Column(nullable = false)
    int sortOrder;

    @Column(name = "is_active", nullable = false)
    boolean active = true;

    @Column(nullable = false, insertable = false, updatable = false)
    Instant createdAt;

    protected CommunityCategoryEntity() {
    }

    public CommunityCategoryEntity(UUID id, String slug, String name, String description,
            int sortOrder) {
        super(id);
        this.slug = slug;
        this.name = name;
        this.description = description;
        this.sortOrder = sortOrder;
    }

}
