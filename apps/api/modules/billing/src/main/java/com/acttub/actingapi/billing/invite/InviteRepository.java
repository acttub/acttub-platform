package com.acttub.actingapi.billing.invite;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.Tuple;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/** 초대 코드와 사용 기록을 다룬다. 행 잠금과 보상 지급 순서는 InviteLedger가 정한다. */
interface InviteRepository extends Repository<InviteRedemptionEntity, UUID> {

    @Query("select c.code from InviteCodeEntity c where c.userId = :userId")
    Optional<String> findCode(UUID userId);

    /**
     * 넣은 줄이 있으면 그 코드, 없으면 이미 있던 내 코드다. 같은 문장의 두 번째 SELECT 는 넣은 줄을 보지 못하므로(같은 스냅샷)
     * 둘 중 하나만 나온다. 둘 다 없으면 다른 사람이 쓰는 코드와 겹친 것이다.
     */
    @NativeQuery("""
            WITH attached AS (
                INSERT INTO invite_codes(user_id,code)
                VALUES (:userId,:code)
                ON CONFLICT DO NOTHING
                RETURNING code
            )
            SELECT code FROM attached
            UNION ALL
            SELECT code FROM invite_codes WHERE user_id=:userId
            """)
    Optional<String> attachCode(UUID userId, String code);

    /** 행이 없으면 미등록, 시각만 비어 있으면 등록 후 지급 전이다. */
    @Query("select r.rewardedAt from InviteRedemptionEntity r where r.inviteeId = :userId")
    List<Instant> rewardTimes(UUID userId);

    @Query("select r.inviteeId from InviteRedemptionEntity r where r.inviteeId = :invitee")
    Optional<UUID> redemption(UUID invitee);

    @Query("select c.userId from InviteCodeEntity c where c.code = :code")
    Optional<UUID> owner(String code);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            insert into InviteRedemptionEntity(inviteeId, inviterId, code, createdAt)
            values (:invitee, :inviter, :code, :now)
            on conflict (inviteeId) do nothing
            """)
    void redeem(UUID invitee, UUID inviter, String code, Instant now);

    /** 초대한 사람이 탈퇴하면 행은 남고 inviterId만 비어 있다. */
    @Query("select r.inviterId from InviteRedemptionEntity r where r.inviteeId = :invitee and r.rewardedAt is null")
    List<UUID> pendingInviters(UUID invitee);

    /** 초대자 ID가 null인 한 행과 이미 지급한 0행을 구분한다. */
    @NativeQuery("""
            WITH claimed AS (
                UPDATE invite_redemptions
                SET rewarded_at=CAST(:now AS timestamptz)
                WHERE invitee_id=:invitee
                  AND rewarded_at IS NULL
                RETURNING inviter_id
            )
            SELECT inviter_id FROM claimed
            """)
    Optional<Tuple> claimReward(UUID invitee, OffsetDateTime now);

    @Query("""
            select count(r) from InviteRedemptionEntity r
            where r.inviteeId = :inviter and r.rewardedAt >= :monthStart
            """)
    long receivedAsInvitee(UUID inviter, Instant monthStart);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update InviteRedemptionEntity r set r.inviterRewarded = true where r.inviteeId = :invitee")
    void markInviterRewarded(UUID invitee);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from InviteCodeEntity c where c.userId = :userId")
    void deleteCode(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from InviteRedemptionEntity r where r.inviteeId = :userId")
    void deleteRedemption(UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update InviteRedemptionEntity r set r.inviterId = null where r.inviterId = :userId")
    void detachInviter(UUID userId);
}
