package com.acttub.actingapi.community.challenge;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import com.acttub.actingapi.platform.web.ApiValidationException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.time.Clock;
import java.util.UUID;
import com.acttub.actingapi.community.challenge.ChallengeRepository.Draft;
import com.acttub.actingapi.platform.web.CanonicalJson;
import org.springframework.stereotype.Service;

@Service
public class ChallengeService {
    private final ChallengeRepository challenges;
    private final CanonicalJson canonical;
    private final Clock clock;

    ChallengeService(ChallengeRepository challenges, CanonicalJson canonical, Clock clock) {
        this.challenges = challenges;
        this.canonical = canonical;
        this.clock = clock;
    }

    public ChallengeRepository.Creation create(UUID owner, UUID requestId, Draft draft) {
        draft = checked(draft);
        refuseIf(!ChallengeRules.duration(draft.durationDays()), 422, "invalid_duration");
        return challenges.create(owner, requestId, canonical.fingerprint(draft), draft, clock.instant());
    }
    public ChallengeRepository.Creation createTeam(UUID requestId, Draft draft, LocalDate featuredOn) {
        draft = checked(draft);
        refuseIf(!ChallengeRules.duration(draft.durationDays()), 422, "invalid_duration");
        return challenges.createTeam(requestId, canonical.fingerprint(Arrays.asList(draft, featuredOn == null ? null : featuredOn.toString())),
                draft, featuredOn, clock.instant());
    }

    public ChallengeRepository.Challenge moderate(UUID id, String moderation) {
        if (!Set.of("visible", "review", "hidden").contains(moderation)) {
            throw ApiValidationException.valueError(
                    List.of("body", "moderation"), "Value error, invalid moderation", moderation);
        }
        var card = challenges.moderate(id, moderation, clock.instant());
        refuseIf(card == null, 404, "challenge_not_found");
        return card;
    }
    public ChallengeRepository.Challenge find(UUID viewer, UUID id) {
        var card = challenges.find(viewer, id);
        refuseIf(card == null, 404, "challenge_not_found");
        return card;
    }
    public void delete(UUID owner, UUID id) {
        refuseIf(!challenges.delete(owner, id, clock.instant()), 404, "challenge_not_found");
    }
    public ChallengeRepository.ChallengeList list(UUID viewer, String tab, String query, String rawCursor) {
        String normalized = ChallengeRules.normalize(query);
        if (normalized.codePointCount(0, normalized.length()) < 2) normalized = "";
        ChallengeRepository.Position cursor;
        try { cursor = ChallengeRepository.Position.decode(rawCursor, tab, viewer, normalized); }
        catch (IllegalArgumentException | java.time.format.DateTimeParseException invalid) {
            throw ApiValidationException.valueError(List.of("query", "cursor"), "Value error, invalid cursor", rawCursor);
        }
        return challenges.list(viewer, tab, normalized, clock.instant(), cursor);
    }
    private static Draft checked(Draft draft) {
        return new Draft(value(draft.line(), "line", 1, 200), value(draft.work(), "work", 1, 100),
                value(draft.character(), "character", 0, 100), value(draft.sceneNote(), "scene_note", 0, 500), draft.durationDays());
    }

    private static String value(String raw, String field, int min, int max) {
        String normalized = "line".equals(field) ? ChallengeRules.normalize(raw) : ChallengeRules.trim(raw);
        if (!ChallengeRules.length(normalized, min, max)) {
            throw ApiValidationException.valueError(
                    List.of("body", field), "Value error, invalid length", raw);
        }
        return min == 0 && normalized.isEmpty() ? null : normalized;
    }
}
