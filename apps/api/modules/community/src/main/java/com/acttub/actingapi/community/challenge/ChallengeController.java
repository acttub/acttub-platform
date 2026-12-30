package com.acttub.actingapi.community.challenge;

import java.util.List;
import java.util.UUID;
import com.acttub.actingapi.community.challenge.ChallengeRepository.Challenge;
import com.acttub.actingapi.community.challenge.ChallengeRepository.ChallengeList;
import com.acttub.actingapi.community.challenge.ChallengeRepository.Draft;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.web.ApiValidationException;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Tag(name = "v2-challenges")
@RestController
@RequestMapping("/v2/challenges")
@Access(AccessLevel.PROTECTED)
class ChallengeController {
    private final ChallengeService challenges;
    private final ChallengeMembers members;

    ChallengeController(ChallengeService challenges, ChallengeMembers members) {
        this.challenges = challenges;
        this.members = members;
    }

    record ChallengeCreateRequest(@NotNull UUID requestId, @NotNull String line, @NotNull String work,
                  @Schema(nullable = true) String character, @Schema(nullable = true) String sceneNote,
                  @NotNull Integer durationDays) { }

    @PostMapping
    @ApiResponse(responseCode = "201", description = "Created")
    @ApiResponse(responseCode = "200", description = "Replay")
    ResponseEntity<Challenge> createChallenge(
            @Valid @RequestBody ChallengeCreateRequest body,
            HttpServletRequest request) {
        UUID owner = member(request);
        Draft draft = new Draft(body.line(), body.work(), body.character(), body.sceneNote(), body.durationDays());
        var result = challenges.create(owner, body.requestId(), draft);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.card());
    }

    @GetMapping("/{id}")
    Challenge getChallenge(@PathVariable UUID id, HttpServletRequest request) {
        return challenges.find(member(request), id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete Empty Challenge")
    void deleteChallenge(@PathVariable UUID id, HttpServletRequest request) { challenges.delete(member(request), id); }

    @GetMapping
    ChallengeList listChallenges(@RequestParam(defaultValue = "popular") String tab,
            @RequestParam(name = "q", defaultValue = "") String query,
            @RequestParam(name = "cursor", required = false) String cursor, HttpServletRequest request) {
        UUID viewer = member(request);
        if (!java.util.Set.of("popular", "latest", "ended", "mine").contains(tab)) {
            throw ApiValidationException.valueError(List.of("query", "tab"), "Value error, invalid tab", tab);
        }
        var result = challenges.list(viewer, tab, query, cursor);
        return result;
    }

    private UUID member(HttpServletRequest request) { return members.member(request); }

}
