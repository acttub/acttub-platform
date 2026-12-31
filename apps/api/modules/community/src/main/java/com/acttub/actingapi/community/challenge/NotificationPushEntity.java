package com.acttub.actingapi.community.challenge;
import java.time.Instant;
import java.util.UUID;
import com.acttub.actingapi.platform.schema.*;
import jakarta.persistence.*;

@Entity
@Table(name="notification_pushes")
class NotificationPushEntity extends AppGeneratedUuidEntity {
    @Column(nullable = false)
    public String groupKey;
    @Convert(converter=NotificationPushStage.JpaConverter.class)
    @Column(nullable = false, columnDefinition = "text")
    public NotificationPushStage stage;
    @Column(nullable = false)
    public UUID userId;
    @Column(nullable = false)
    public Instant createdAt;

    protected NotificationPushEntity() { }
}
