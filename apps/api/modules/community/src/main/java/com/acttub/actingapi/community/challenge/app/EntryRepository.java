package com.acttub.actingapi.community.challenge.app;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.acttub.actingapi.community.challenge.app.ChallengeRepository.Participant;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 참여작의 저장소 (challenge.entry, challenge.browse). 검사와 쓰기는 사용자 → 챌린지 → 영상 순서로 행을 잠근 한
 * 트랜잭션에서 한다. 마감 뒤 챌린지에 처음 닿는 변경은 쓰기 전에 마감 집계를 먼저 한다.
 */
public interface EntryRepository {
    /** 본인의 확정된 영상. 없거나 남의 것이면 {@code null}. */
    OwnVideo video(UUID owner, UUID videoId);
    /** 이 id 가 본인의 아직 확정되지 않은 업로드 예약인가. */
    boolean pendingUpload(UUID owner, UUID id);
    /** 같은 요청 id 로 이미 만든 참여작(삭제된 것 포함). 없으면 {@code null}. */
    Replay replay(UUID owner, UUID requestId);
    Creation create(UUID owner, UUID challengeId, UUID requestId, String fingerprint, NewEntry entry, Instant now);
    /**
     * @param caption {@code null} 이면 그대로, 빈 문자열이면 지운다 @param visibility {@code null} 이면 그대로
     * @param faceMosaic {@code null} 이면 그대로. 켜면 모자이크본을 새로 만들고(실패했던 것은 다시 시도), 끄면 만든 사본을 지운다
     */
    MyEntry update(UUID owner, UUID entryId, String caption, String visibility, Boolean faceMosaic, Instant now);
    void delete(UUID owner, UUID entryId, Instant now);
    /** @return 조회수를 올렸으면 {@code true}(본인 재생과 같은 사람의 같은 날(한국 날짜) 재생은 {@code false}) */
    boolean view(UUID viewer, UUID entryId, Instant now);
    EntryPage list(UUID viewer, UUID challengeId, String sort, String cursor, UUID fromEntry, Instant now);
    EntryCard find(UUID viewer, UUID entryId);
    /**
     * 공유 링크의 공개 조회(challenge.share) — 보는 사람 없이 공개 조건만 본다(차단은 보는 사람이 있어야 따진다).
     * 공개 조건을 벗어났거나 없으면 {@code null}.
     */
    PublicEntry publicEntry(UUID entryId);
    MyEntries mine(UUID owner, String category, String cursor);
    /**
     * 모자이크본을 만들 참여작 하나를 집는다 — 시도 횟수를 올려 커밋한다. 상한에 닿은 채 남은 것은 실패로 닫는다.
     * 없으면 {@code null}.
     */
    MosaicJob claimMosaic(int maxAttempts, Instant now);
    /**
     * 만들 모자이크본·공유 프레임의 키를 올리기 전에 정리 장부에 적는다. 붙이면 거두고, 붙이지 못한 채 남으면
     * {@link ChallengeRules#RENDER_HOLD} 뒤에 지운다. @return 장부 id
     */
    UUID holdRendered(UUID owner, String key, Instant now);
    /**
     * 만든 모자이크본을 붙이고 {@link #holdRendered} 가 적은 {@code hold} 를 거둔다. 이미 지우는 중이면 붙이지 않는다. 그 사이 참여작이 지워졌거나 모자이크를 껐거나 영상·계정이 사라졌으면 붙이지 않고 올린
     * 객체를 정리 장부에 올린다. @return 장부 id(커밋 뒤에 한 번 시도할 것)
     */
    List<UUID> attachMosaic(MosaicJob job, String mosaicKey, UUID hold, Instant now);
    /** 모자이크본을 만들 수 없다 — 실패로 닫는다(다른 사람에게 보이지 않는다). 이미 바뀐 참여작은 두지 않는다. */
    void failMosaic(MosaicJob job, Instant now);
    /**
     * 영상에서 얼굴을 찾지 못했다. AI 검사도 얼굴이 없다고 봤으면 모자이크를 끄고 원본으로 공개하고, 얼굴을 봤거나 아직 모르면
     * 공개하지 않고 본인에게 묻는 상태로 둔다. 이미 바뀐 참여작은 두지 않는다.
     */
    void missFace(MosaicJob job, Instant now);
    /** 매시 도는 일: 마감이 지난 챌린지의 집계·확정과 기한 지난 조회수 사건·커서 정리. */
    int settle(Instant now);
    /**
     * 공유 프레임(SOMA-1156)을 만들 본인 참여작. 남의 것·삭제된 것·없는 것은 404 entry_not_found, 영상 파일이 파기됐으면 422
     * video_not_ready 다. 원본은 본인 재생과 같은 규칙으로 고른다 — 모자이크본이 준비됐으면 모자이크본, 아니면 원본.
     */
    ShareFrameSource shareFrameSource(UUID owner, UUID entryId);
    /**
     * 만든 프레임 영상·미리보기 키를 참여작에 적고 {@code hold} 를 거둔다. 이미 지우는 중이면 적지 않는다. 그 사이 참여작이 지워졌거나, 영상·계정이 사라졌거나, 원본 고르기가
     * 바뀌었으면(모자이크를 켜고 끔) 적지 않고 올린 객체를 정리 장부에 올린다. @return 장부 id(커밋 뒤에 한 번 시도할 것)
     */
    List<UUID> attachShareFrame(ShareFrameSource source, String key, UUID hold, Instant now);

    record OwnVideo(UUID id, String objectKey, int declaredDurationMs, boolean purged) { }
    record NewEntry(UUID videoId, String caption, String visibility, boolean faceMosaic) { }
    /** 모자이크 한 번. {@code attempts} 는 이번을 센 시도 수다. */
    /** 본인 참여작의 원본 주소 설명(SOMA-809). playback_url 이 모자이크본일 때만 채운다. */
    String ORIGINAL_DESC = "본인 참여작이고 얼굴 모자이크본이 준비됐을 때만 원본 주소. 그때 playback_url 은 모자이크본이다. 그 밖에는 null";

    record MosaicJob(UUID entryId, UUID userId, String objectKey, int attempts) { }
    /**
     * 공유 프레임의 재료. {@code sourceKey} 는 프레임을 씌울 영상(모자이크본 또는 원본)이고 {@code renderedKeys} 는 이미 만든
     * 프레임 영상·미리보기의 키다. {@code faceMosaic} 는 얼굴 가림을 켰는지, {@code mosaic} 는 모자이크본이 준비돼 그것에
     * 씌우는지다. {@code number} 는 기획팀 챌린지의 회차 번호(시작 순서)이고 회원이 연 챌린지는 null 이다.
     */
    record ShareFrameSource(UUID entryId, UUID userId, String objectKey, String sourceKey, boolean faceMosaic, boolean mosaic,
                            String line, Integer number, String authorName, Instant createdAt, List<String> renderedKeys) {
        /** 얼굴 가림을 켰는데 모자이크본이 아직 없다 — 원본에 프레임을 씌우지 않는다. */
        public boolean mosaicPending() { return faceMosaic && !mosaic; }
    }
    record Replay(String fingerprint, MyEntry entry) { }
    record Creation(MyEntry entry, boolean created) { }
    /** 공유 미리보기에 싣는 장면. 작성자는 담지 않는다. */
    record PublicEntry(String work, String line, String character) { }

    @Schema(name = "ChallengeEntry", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record EntryCard(@Schema(requiredMode = REQUIRED) UUID id,
                     @Schema(requiredMode = REQUIRED) UUID challengeId,
                     @Schema(requiredMode = REQUIRED) Participant author,
                     @Schema(requiredMode = REQUIRED, nullable = true) String caption,
                     @Schema(requiredMode = REQUIRED) long likeCount,
                     @Schema(requiredMode = REQUIRED) long commentCount,
                     @Schema(requiredMode = REQUIRED) long viewCount,
                     @Schema(requiredMode = REQUIRED, nullable = true,
                             description = "전체 기준 공동 순위. 최신순이거나 좋아요가 모두 0이거나 집계 중이면 null") Integer rank,
                     @Schema(requiredMode = REQUIRED, nullable = true, description = "종료 뒤 저장된 좋아요 수") Long finalLikeCount,
                     @Schema(requiredMode = REQUIRED, nullable = true) Instant publishedAt,
                     @Schema(requiredMode = REQUIRED, nullable = true) String playbackUrl,
                     @Schema(requiredMode = REQUIRED, nullable = true, description = ORIGINAL_DESC) String originalPlaybackUrl,
                     @Schema(requiredMode = REQUIRED) boolean liked,
                     @Schema(requiredMode = REQUIRED) boolean saved,
                     @Schema(requiredMode = REQUIRED) boolean isMine,
                     @Schema(requiredMode = REQUIRED, description = "최신순 첫 항목") boolean isNew) { }

    @Schema(name = "ChallengeEntryPage", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record EntryPage(@Schema(requiredMode = REQUIRED) List<EntryCard> entries,
                     @Schema(requiredMode = REQUIRED, nullable = true) String nextCursor,
                     @Schema(requiredMode = REQUIRED, nullable = true, allowableValues = {"pending", "final"}) String rankingState) { }

    @Schema(name = "MyChallengeEntryParent", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Parent(@Schema(requiredMode = REQUIRED) UUID id, @Schema(requiredMode = REQUIRED) String line,
                  @Schema(requiredMode = REQUIRED) String work, @Schema(requiredMode = REQUIRED, nullable = true) String character,
                  @Schema(requiredMode = REQUIRED) Instant endsAt) { }

    @Schema(name = "MyChallengeEntry", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record MyEntry(@Schema(requiredMode = REQUIRED) UUID id,
                   @Schema(requiredMode = REQUIRED) UUID challengeId,
                   @Schema(requiredMode = REQUIRED) Participant author,
                   @Schema(requiredMode = REQUIRED, nullable = true) String caption,
                   @Schema(requiredMode = REQUIRED) int contentVersion,
                   @Schema(requiredMode = REQUIRED) long likeCount,
                   @Schema(requiredMode = REQUIRED) long commentCount,
                   @Schema(requiredMode = REQUIRED) long viewCount,
                   @Schema(requiredMode = REQUIRED, nullable = true) Integer rank,
                   @Schema(requiredMode = REQUIRED, nullable = true) Long finalLikeCount,
                   @Schema(requiredMode = REQUIRED, nullable = true) Instant publishedAt,
                   @Schema(requiredMode = REQUIRED, nullable = true) String playbackUrl,
                   @Schema(requiredMode = REQUIRED, nullable = true, description = ORIGINAL_DESC) String originalPlaybackUrl,
                   @Schema(requiredMode = REQUIRED) boolean liked,
                   @Schema(requiredMode = REQUIRED) boolean saved,
                   @Schema(requiredMode = REQUIRED) boolean isMine,
                   @Schema(requiredMode = REQUIRED, allowableValues = {"public", "private"}) String visibility,
                   @Schema(requiredMode = REQUIRED, allowableValues = {"visible", "hidden_by_report", "deleted"}) String status,
                   @Schema(requiredMode = REQUIRED, allowableValues = {"public", "private", "under_review"},
                           description = "P03 분류. 확인 중 → 비공개 → 공개 순으로 한 곳에만 든다") String category,
                   @Schema(requiredMode = REQUIRED) boolean challengeHidden,
                   @Schema(requiredMode = REQUIRED) Parent challenge,
                   @Schema(requiredMode = REQUIRED) Instant createdAt,
                   @Schema(requiredMode = REQUIRED, description = "얼굴 모자이크를 켰는가. 켜면 다른 사람은 모자이크본만 본다")
                   boolean faceMosaic,
                   @Schema(requiredMode = REQUIRED, nullable = true, allowableValues = {"pending", "ready", "failed"},
                           description = "모자이크본 상태. 끈 참여작은 null. ready 전에는 공개여도 다른 사람에게 보이지 않는다")
                   String mosaicStatus,
                   @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED, nullable = true, allowableValues = {"no_face"},
                           description = "mosaic_status 가 failed 인 까닭. no_face 면 얼굴을 찾지 못했고 AI 검사가 얼굴이 없다고 확인하지도 않아 "
                                   + "공개하지 않고 본인의 답을 기다린다 — face_mosaic false 로 고치면 원본으로 공개한다. 그 밖에는 null")
                   String mosaicFailure,
                   @Schema(requiredMode = REQUIRED, nullable = true,
                           description = "영상 첫 장면 JPEG 의 서명 주소(원본에서 뜬다). 아직 없거나 파기된 영상은 null")
                   String posterUrl) { }

    @Schema(name = "MyChallengeEntryCounts", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Counts(@Schema(requiredMode = REQUIRED) long all, @JsonProperty("public") @Schema(requiredMode = REQUIRED) long publicCount,
                  @JsonProperty("private") @Schema(requiredMode = REQUIRED) long privateCount,
                  @Schema(requiredMode = REQUIRED) long underReview) { }

    @Schema(name = "MyChallengeEntries", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record MyEntries(@Schema(requiredMode = REQUIRED) Counts counts,
                     @Schema(requiredMode = REQUIRED) List<MyEntry> entries,
                     @Schema(requiredMode = REQUIRED, nullable = true) String nextCursor) { }
}
