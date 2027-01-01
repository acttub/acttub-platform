package com.acttub.actingapi.library.video;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

final class VideoDtos {
    private VideoDtos() {
    }

    /** 올릴 자리 요청. 기기가 720px 로 줄인 업로드본의 메타를 보낸다(원본은 서버에 두지 않는다). */
    record VideoIntentRequest(
            @NotNull UUID requestId,
            @NotNull String contentType,
            @NotNull @PositiveOrZero Long byteSize,
            @NotNull @Positive Integer durationMs) {
    }

    /**
     * 올리기 마무리. 본문은 선택이다(예전처럼 본문 없이 보내도 된다). {@code face_mosaic} 이 true 면 이 영상의 첫 질문용 미리 올리기를
     * 시작하지 않는다 — 원본이 코치 AI 쪽으로 가지 않는다(practice.start 얼굴 가리기).
     */
    record VideoIntentCompleteRequest(
            @Schema(nullable = true, description = "얼굴 가리기. 기본 false. true 면 올리기가 끝나도 이 영상의 원본으로 첫 질문용 미리 올리기(코치 AI 쪽 업로드)를 시작하지 않는다. 이 영상으로 얼굴 가리기를 켜고 만든 회차는 가린 사본만 쓴다. 마무리 재전송(200)에는 영향이 없다.")
            Boolean faceMosaic) {
    }

    record VideoIntent(UUID intentId, String uploadUrl, Instant expiresAt) {
    }

    /** 이 영상을 쓰는 곳. 화면은 삭제가 막혔을 때 이것을 보여 준다. */
    record VideoUsage(int practiceCount, int entryCount) {
    }

    /**
     * 보관함의 영상 한 편. {@code purgedAt} 이 있으면 파일이 없어 재생할 수 없다. {@code playbackUrl} 은
     * 상세에서만 채운다 — 목록은 {@code null} 이다. {@code posterUrl} 은 목록·상세 모두 채우는 첫 장면 JPEG 의
     * 서명 주소이고(재생 주소와 같은 10분), 워커가 아직 만들지 않았거나 파기됐으면 {@code null} 이다.
     */
    record Video(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int durationMs,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long byteSize,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String contentType,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean favorite,
            @Schema(nullable = true) Instant purgedAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) VideoUsage usage,
            @Schema(nullable = true, description = "이 영상으로 한 가장 최근 연습의 이름. 대본을 보며 찍었으면 대본 이름이다. 연습이 없거나 이름이 없으면 null")
            String practiceTitle,
            @Schema(nullable = true) String playbackUrl,
            @Schema(nullable = true) Instant playbackExpiresAt,
            @Schema(nullable = true) String posterUrl) {

        static Video of(VideoView view) {
            return new Video(
                    view.id(),
                    view.durationMs(),
                    view.byteSize(),
                    view.contentType(),
                    view.favorite(),
                    view.purgedAt(),
                    view.createdAt(),
                    new VideoUsage(view.practiceCount(), view.entryCount()),
                    view.practiceTitle(),
                    view.playbackUrl(),
                    view.playbackExpiresAt(),
                    view.posterUrl());
        }
    }

    /** @param nextCursor 다음 쪽이 없으면 {@code null} */
    record VideoList(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Video> videos,
            @Schema(nullable = true) String nextCursor) {
    }

    /** 즐겨찾기 토글. 보낸 것만 바꾼다. */
    record VideoPatch(@NotNull Boolean favorite) {
    }
}
