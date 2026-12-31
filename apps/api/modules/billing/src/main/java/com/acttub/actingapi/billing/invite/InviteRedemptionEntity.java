package com.acttub.actingapi.billing.invite;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * {@code invite_redemptions}(V107, SOMA-865) — 초대받은 사람이 코드를 넣은 기록. 사람당 한 줄이다. {@code rewarded_at} 은 첫 연습을
 * 끝내 Pro 1개월이 지급된 시각(지급의 멱등 키), {@code inviter_rewarded} 는 그때 초대한 사람도 받았는지다.
 *
 * <p>지급 시각 채우기({@code UPDATE … RETURNING})만 native이고, 넣기·읽기·초대한 사람 표시·탈퇴 파기는 HQL이다(CONTRACT §5-2).
 */
@Entity
@Table(name = "invite_redemptions")
class InviteRedemptionEntity {

    @Id
    @Column(nullable = false)
    private UUID inviteeId;

    private UUID inviterId;

    @Column(nullable = false)
    private String code;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    private Instant rewardedAt;

    @Column(nullable = false)
    private boolean inviterRewarded;

}
