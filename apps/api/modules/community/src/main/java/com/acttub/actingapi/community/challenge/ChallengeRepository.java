package com.acttub.actingapi.community.challenge;

import static com.acttub.actingapi.platform.time.SeoulTime.SEOUL;
import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.acttub.actingapi.platform.persistence.NativeTuples;
import com.acttub.actingapi.platform.schema.ChallengeModeration;
import com.acttub.actingapi.platform.schema.ChallengeOrigin;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;

@Repository
public class ChallengeRepository {
    private final EntityManager em;
    private final ChallengeJpaRepository challenges;
    private final ChallengeSettlement settlement;
    private final EntryLocks locks;
    private final EntryMedia media;

    ChallengeRepository(EntityManager em, ChallengeJpaRepository challenges, ChallengeSettlement settlement,
            EntryLocks locks, EntryMedia media) {
        this.em = em;
        this.challenges = challenges;
        this.settlement = settlement;
        this.locks = locks;
        this.media = media;
    }

    @Transactional
    public Creation create(UUID owner, UUID requestId, String fingerprint, Draft draft, Instant now) {
        locks.active(owner);
        var previous = challenges.memberRequest(owner, requestId);
        if (!previous.isEmpty()) {
            var existing = previous.getFirst();
            refuseIf(!fingerprint.equals(existing.requestFingerprint), 422, "request_fingerprint_mismatch");
            return new Creation(card(existing, owner), false);
        }
        long duplicates = challenges.duplicates(owner, draft.line(), now);
        refuseIf(duplicates > 0, 422, "duplicate_challenge");
        Instant midnight = ChallengeRules.koreanMidnight(now);
        long count = challenges.startedSince(owner, midnight);
        refuseIf(count >= ChallengeRules.DAILY_CREATIONS, 429, "daily_challenge_limit");
        var challenge = new ChallengeEntity(UUID.randomUUID(), draft.line(), draft.work(), draft.character(),
                draft.sceneNote(), draft.durationDays(), ChallengeOrigin.MEMBER, owner, requestId, fingerprint,
                null, now, now.plus(draft.durationDays(), ChronoUnit.DAYS));
        challenges.save(challenge);
        return new Creation(card(challenge, owner), true);
    }

    @Transactional(readOnly = true)
    public Challenge find(UUID viewer, UUID id) {
        return firstCard(challenges.visibleCard(id), viewer);
    }

    @Transactional
    public Creation createTeam(UUID requestId, String fingerprint, Draft draft, LocalDate featuredOn, Instant now) {
        // 주최자 없는 운영 개설도 요청 ID·선정일 검사를 한 트랜잭션에서 직렬화한다.
        challenges.lockTeamCreation();
        var previous = challenges.teamRequest(requestId);
        if (!previous.isEmpty()) {
            var existing = previous.getFirst();
            refuseIf(!fingerprint.equals(existing.requestFingerprint), 422, "request_fingerprint_mismatch");
            return new Creation(card(existing, null), false);
        }
        refuseIf(featuredOn != null && challenges.featuredOn(featuredOn) > 0,
                422, "featured_date_conflict");
        var c = new ChallengeEntity(UUID.randomUUID(), draft.line(), draft.work(), draft.character(), draft.sceneNote(),
                draft.durationDays(), ChallengeOrigin.TEAM, null, requestId, fingerprint, featuredOn, now,
                now.plus(draft.durationDays(), ChronoUnit.DAYS));
        challenges.save(c);
        return new Creation(card(c, null), true);
    }

    @Transactional
    public Challenge moderate(UUID id, String moderation, Instant now) {
        var c = challenges.lock(id);
        if (c == null || c.deletedAt != null) return null;
        c.moderate(ChallengeModeration.valueOf(moderation.toUpperCase(Locale.ROOT)));
        challenges.flush();
        // review 가 끝나면 마감 집계를 기다리던 순위를 확정할 수 있다(challenge.browse 종료 랭킹).
        settlement.settle(id, now);
        return card(c, null);
    }

    @Transactional
    public boolean delete(UUID owner, UUID id, Instant now) {
        locks.active(owner);
        var c = challenges.lock(id);
        if (c == null || !owner.equals(c.hostUserId)) return false;
        if (c.deletedAt != null) return true;
        if (c.moderation != ChallengeModeration.VISIBLE) return false;
        long entries = challenges.entryCount(id);
        refuseIf(entries > 0, 422, "challenge_has_entries");
        c.delete(now);
        return true;
    }

    private Challenge firstCard(List<Tuple> rows, UUID viewer) {
        return rows.isEmpty() ? null : cards(rows, viewer).getFirst();
    }

    private Challenge card(ChallengeEntity c, UUID viewer) {
        challenges.flush();
        return firstCard(challenges.card(c.getId()), viewer);
    }

    private static final int PAGE_SIZE = 20;

    @Transactional(readOnly = true)
    public ChallengeList list(UUID viewer, String tab, String search, Instant now, Position cursor) {
        List<Tuple> featured = List.of();
        if (search.isEmpty() && ("popular".equals(tab) || "latest".equals(tab))) {
            featured = challenges.featured(now.atOffset(ZoneOffset.UTC), now.atZone(SEOUL).toLocalDate());
        }
        String period = switch (tab) {
            case "ended" -> "AND c.ends_at<=:now ";
            case "mine" -> "AND EXISTS(SELECT 1 FROM challenge_entries mine WHERE mine.challenge_id=c.id "
                    + "AND mine.user_id=:viewer AND mine.status<>'deleted') ";
            default -> "AND c.ends_at>:now ";
        };
        String order = switch (tab) {
            case "popular" -> "stats.like_sum DESC,stats.entry_count DESC,c.starts_at DESC,c.id DESC";
            case "ended" -> "c.ends_at DESC,c.id DESC";
            default -> "c.starts_at DESC,c.id DESC";
        };
        String searchWhere = """
                AND (:query='' OR strpos(lower(c.line),:query)>0 OR strpos(lower(c.work),:query)>0
                  OR EXISTS(SELECT 1 %s WHERE e.challenge_id=c.id AND %s AND %s
                            AND strpos(lower(ep.name),:query)>0))
                """.formatted(ChallengeVisibility.ENTRY_FROM, ChallengeVisibility.PUBLIC_ENTRY, ChallengeVisibility.UNBLOCKED);
        String boundary = cursor == null ? "" : switch (tab) {
            case "popular" -> " AND (stats.like_sum,stats.entry_count,c.starts_at,c.id)<(:likes,:entries,:at,:id) ";
            case "ended" -> " AND (c.ends_at,c.id)<(:at,:id) ";
            default -> " AND (c.starts_at,c.id)<(:at,:id) ";
        };
        var statement = em.createNativeQuery(ChallengeJpaRepository.CARD + " WHERE " + ChallengeJpaRepository.VISIBLE + period + searchWhere + boundary
                + (featured.isEmpty() ? "" : " AND c.id<>:featured ") + " ORDER BY " + order, Tuple.class)
                .setParameter("now", now.atOffset(ZoneOffset.UTC)).setParameter("viewer", viewer)
                .setParameter("query", search.toLowerCase(Locale.ROOT)).setMaxResults(PAGE_SIZE + 1);
        if (cursor != null) {
            statement.setParameter("at", cursor.at().atOffset(ZoneOffset.UTC)).setParameter("id", cursor.id());
            if ("popular".equals(tab)) statement.setParameter("likes", cursor.likes()).setParameter("entries", cursor.entries());
        }
        if (!featured.isEmpty()) statement.setParameter("featured", featured.getFirst().get("id", UUID.class));
        List<Tuple> page = NativeTuples.list(statement);
        boolean more = page.size() > PAGE_SIZE;
        var rows = new ArrayList<>(featured);
        rows.addAll(page.subList(0, Math.min(PAGE_SIZE, page.size())));
        var result = cards(rows, viewer);
        return new ChallengeList(featured.isEmpty() ? null : result.getFirst(),
                featured.isEmpty() ? result : result.subList(1, result.size()),
                more ? Position.after(tab, viewer, search, result.getLast()) : null);
    }

    private List<Challenge> cards(List<Tuple> rows, UUID viewer) {
        if (rows.isEmpty()) return List.of();
        var people = new HashMap<UUID, List<ChallengeParticipant>>();
        var counts = new HashMap<UUID, Long>();
        var ids = rows.stream().map(row -> row.get("id", UUID.class)).toList();
        challenges.participants(ids, viewer)
                .forEach(row -> {
                    UUID id = row.get("challenge_id", UUID.class);
                    people.computeIfAbsent(id, ignored -> new ArrayList<>()).add(
                            new ChallengeParticipant(row.get("user_id", UUID.class), row.get("actor_name", String.class),
                                    media.photoUrl(row.get("actor_photo_key", String.class))));
                    counts.put(id, ((Number) row.get("actor_count")).longValue());
                });
        return rows.stream().map(row -> {
            UUID id = row.get("id", UUID.class);
            var participantsForCard = List.copyOf(people.getOrDefault(id, List.of()));
            return new Challenge(id, row.get("line", String.class), row.get("work", String.class), row.get("character", String.class),
                    row.get("scene_note", String.class), row.get("origin", String.class), row.get("host_name", String.class),
                    viewer != null && viewer.equals(row.get("host_user_id", UUID.class)),
                    row.get("starts_at", Instant.class), row.get("ends_at", Instant.class),
                    row.get("featured_on") == null ? null : row.get("featured_on").toString(), row.get("moderation", String.class),
                    ((Number) row.get("entry_count")).longValue(), ((Number) row.get("like_sum")).longValue(),
                    participantsForCard, Math.max(0, counts.getOrDefault(id, 0L) - participantsForCard.size()),
                    row.get("ranking_state", String.class));
        }).toList();
    }

    @JsonNaming(PropertyNamingStrategies.LowerCamelCaseStrategy.class)
    public record Draft(String line, String work, String character, String sceneNote, int durationDays) { }

    /** 대사 목록의 마지막 정렬 값. 탭·요청자·검색이 달라지면 다시 쓸 수 없다. */
    public record Position(Instant at, UUID id, long likes, long entries) {
        static Position decode(String raw, String tab, UUID viewer, String query) {
            if (raw == null || raw.isBlank()) return null;
            if (raw.length() > 4096) throw new IllegalArgumentException("cursor too long");
            String[] parts = new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length != 8 || !parts[0].equals("1") || !parts[1].equals(tab)
                    || !parts[2].equals(viewer.toString())) throw new IllegalArgumentException("cursor scope changed");
            String search = new String(Base64.getUrlDecoder().decode(parts[3]), StandardCharsets.UTF_8);
            if (!search.equals(query.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException("cursor search changed");
            long likes = Long.parseLong(parts[6]);
            long entries = Long.parseLong(parts[7]);
            if (likes < 0 || entries < 0) throw new IllegalArgumentException("invalid cursor counts");
            Instant at = Instant.parse(parts[4]);
            if (at.isBefore(Instant.parse("0001-01-01T00:00:00Z"))
                    || at.isAfter(Instant.parse("9999-12-31T23:59:59.999999Z"))) throw new IllegalArgumentException("invalid cursor date");
            return new Position(at, UUID.fromString(parts[5]), likes, entries);
        }

        static String after(String tab, UUID viewer, String query, Challenge card) {
            String search = Base64.getUrlEncoder().withoutPadding().encodeToString(query.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            String value = String.join("|", "1", tab, viewer.toString(), search,
                    ("ended".equals(tab) ? card.endsAt() : card.startsAt()).toString(), card.id().toString(),
                    Long.toString(card.likeSum()), Long.toString(card.entryCount()));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
        }
    }
    public record Creation(Challenge card, boolean created) { }
    public record ChallengeList(@Schema(nullable = true) Challenge featured, List<Challenge> challenges,
            @Schema(nullable = true) String nextCursor) { }

    public record ChallengeParticipant(UUID userId, String name,
            @Schema(nullable = true, description = "프로필 사진을 볼 짧은 주소. 사진이 없거나, 탈퇴했거나, 얼굴 가림을 켠 참여작의 작성자이면 null")
            String photoUrl) { }
    public record Challenge(UUID id, String line, String work, @Schema(nullable = true) String character,
            @Schema(nullable = true) String sceneNote, @Schema(allowableValues = {"team", "member"}) String origin,
            @Schema(nullable = true) String hostName, boolean isHost, Instant startsAt, Instant endsAt,
            @Schema(nullable = true, type = "string", format = "date") String featuredOn,
            @Schema(allowableValues = {"visible", "review", "hidden"}) String moderation, long entryCount, long likeSum,
            List<ChallengeParticipant> participants, long moreCount,
            @Schema(nullable = true, allowableValues = {"pending", "final"}) String rankingState) { }
}
