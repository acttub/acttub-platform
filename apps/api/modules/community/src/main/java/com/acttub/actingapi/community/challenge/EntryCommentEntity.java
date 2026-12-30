package com.acttub.actingapi.community.challenge;
import java.time.Instant;
import java.util.UUID;
import com.acttub.actingapi.platform.schema.*;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name="entry_comments")
class EntryCommentEntity extends AppGeneratedUuidEntity {
    @Column(nullable = false)
    public UUID entryId;
    @Column(nullable = false)
    public UUID userId;
    @Column(nullable = true)
    public String body;
    @Convert(converter=EntryCommentStatus.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public EntryCommentStatus status;
    @Column(nullable = false)
    public UUID requestId;
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(nullable = false, columnDefinition = "char(64)")
    public String requestFingerprint;
    @Column(nullable = false)
    public Instant createdAt;
    @Column(nullable = true)
    public Instant deletedAt;

    protected EntryCommentEntity() { }
}
