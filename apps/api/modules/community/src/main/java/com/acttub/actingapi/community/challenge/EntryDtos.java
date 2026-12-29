package com.acttub.actingapi.community.challenge;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.community.challenge.ChallengeRepository.ChallengeParticipant;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

final class EntryDtos {
    private EntryDtos() {}

    record OwnVideo(UUID id, String objectKey, int declaredDurationMs, boolean purged) { }
    record NewEntry(UUID videoId, String caption, String visibility, boolean faceMosaic) { }
    /** 본인 참여작의 원본 주소 설명(SOMA-809). playback_url 이 모자이크본일 때만 채운다. */
    private static final String ORIGINAL_DESC = "본인 참여작이고 얼굴 모자이크본이 준비됐을 때만 원본 주소. 그때 playback_url 은 모자이크본이다. 그 밖에는 null";

    /** 모자이크 한 번. {@code attempts} 는 이번을 센 시도 수다. */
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
    record Replay(String fingerprint, MyChallengeEntry entry) { }
    record Creation(MyChallengeEntry entry, boolean created) { }
    /** 공유 미리보기에 싣는 장면. 작성자는 담지 않는다. */
    record ChallengeEntry(UUID id, UUID challengeId, ChallengeParticipant author,
            @Schema(nullable = true) String caption, long likeCount, long commentCount, long viewCount,
            @Schema(nullable = true, description = "전체 기준 공동 순위. 최신순이거나 좋아요가 모두 0이거나 집계 중이면 null") Integer rank,
            @Schema(nullable = true, description = "종료 뒤 저장된 좋아요 수") Long finalLikeCount,
            @Schema(nullable = true) Instant publishedAt, @Schema(nullable = true) String playbackUrl,
            @Schema(nullable = true, description = ORIGINAL_DESC) String originalPlaybackUrl, boolean liked,
            boolean saved, boolean isMine, @Schema(description = "최신순 첫 항목") boolean isNew) { }

    record ChallengeEntryPage(List<ChallengeEntry> entries, @Schema(nullable = true) String nextCursor,
            @Schema(nullable = true, allowableValues = {"pending", "final"}) String rankingState) { }

    record MyChallengeEntryParent(UUID id, String line, String work, @Schema(nullable = true) String character,
            Instant endsAt) { }

    record MyChallengeEntry(@Schema(requiredMode = REQUIRED) UUID id,
                   @Schema(requiredMode = REQUIRED) UUID challengeId,
                   @Schema(requiredMode = REQUIRED) ChallengeParticipant author,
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
                   @Schema(requiredMode = REQUIRED) MyChallengeEntryParent challenge,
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

    record MyChallengeEntryCounts(long all, @JsonProperty("public") long publicCount,
            @JsonProperty("private") long privateCount, long underReview) { }

    record MyChallengeEntries(MyChallengeEntryCounts counts, List<MyChallengeEntry> entries,
            @Schema(nullable = true) String nextCursor) { }
}
