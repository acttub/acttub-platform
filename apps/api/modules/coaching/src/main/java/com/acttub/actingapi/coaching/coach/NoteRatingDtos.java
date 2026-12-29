package com.acttub.actingapi.coaching.coach;

import java.time.Instant;
import java.util.UUID;

import com.acttub.actingapi.coaching.coach.NoteRatingJpaRepository.Rating;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** 연습 노트 평가의 요청·응답 (practice.note). 요청은 unknown key 를 거부한다. */
final class NoteRatingDtos {
    private NoteRatingDtos() {
    }

    /**
     * @param comment 한 줄(선택). 앞뒤 공백을 걷은 1~100자이고 비었으면 없는 것이다. 덮어쓸 때 빼면 한 줄도 비운다
     */
    record NoteRatingRequest(@NotNull UUID requestId,
            @NotNull @Pattern(regexp = "helpful|not_helpful")
            @Schema(allowableValues = {"helpful", "not_helpful"})
            String rating,
            @Schema(nullable = true, description = "앞뒤 공백을 걷은 1~100 유니코드 코드 포인트. 비었으면 없는 것이다.") String comment) {
    }

    /** 남긴 평가. 저장 응답이자 노트 조회의 {@code my_rating} 이다. */
    record NoteRating(@Schema(allowableValues = {"helpful", "not_helpful"}) String rating,
            @Schema(nullable = true) String comment, Instant updatedAt) {

        static NoteRating of(Rating rating) {
            return rating == null ? null : new NoteRating(rating.rating(), rating.comment(), rating.updatedAt());
        }
    }
}
