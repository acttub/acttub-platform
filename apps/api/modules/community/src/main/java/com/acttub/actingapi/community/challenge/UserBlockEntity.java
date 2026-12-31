package com.acttub.actingapi.community.challenge;
import java.time.Instant;
import java.util.UUID;
import com.acttub.actingapi.platform.schema.*;
import jakarta.persistence.*;

@Entity
@Table(name="user_blocks")
class UserBlockEntity extends AppGeneratedUuidEntity {
    @Column(nullable = false)
    public UUID blockerId;
    @Column(nullable = false)
    public UUID blockedId;
    @Column(nullable = false)
    public Instant createdAt;

    protected UserBlockEntity() { }
}
