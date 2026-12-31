package com.acttub.actingapi.account.portfolio;

import java.math.BigInteger;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.PortfolioCreditKind;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

final class PortfolioDtos {
    private PortfolioDtos() {
    }

    /** {@code null} 이나 빈 글이면 지운다. */
    record PortfolioIntroRequest(@Schema(nullable = true) String intro) {
    }

    record PortfolioCreditRequest(
            @NotNull String title,
            @NotNull String role,
            @NotNull Integer year,
            @NotNull PortfolioCreditKindInput kind) {
    }

    /** 보낸 항목만 바꾼다. */
    record PortfolioCreditPatch(String title, String role, Integer year, PortfolioCreditKindInput kind) {
    }

    /** 값 이름은 DB CHECK 값이자 API 값이다({@link PortfolioCreditKind}). */
    enum PortfolioCreditKindInput {
        film,
        drama,
        play,
        musical,
        ad,
        other
    }

    /** 지금 있는 id 를 원하는 순서로 <b>전부</b> 보낸다. */
    record PortfolioOrderRequest(@NotNull List<@NotNull UUID> ids) {
    }

    record PortfolioPhotoUploadRequest(
            @NotNull String contentType,
            @NotNull @PositiveOrZero BigInteger sizeBytes) {
    }

    record PortfolioShareRequest(@NotNull Boolean enabled) {
    }

    /** 받은 링크를 로그인 없이 여는 사람이 보는 것. 추구하는 방향·경력 구간·목표와 연습·분석은 없다. */
    @Schema(name = "PublicPortfolio")
    record PublicPortfolioResponse(
            String name,
            @Schema(nullable = true) String photoUrl,
            // 저장 값이 "선택 안 함"이면 null 이다 — 공개 페이지는 그때 성별 칸을 뺀다.
            @Schema(nullable = true, allowableValues = {"female", "male"})
            String gender,
            int age,
            @Schema(nullable = true) String intro,
            List<PublicPortfolioCredit> credits,
            List<PublicPortfolioPhoto> photos) {
    }

    record PublicPortfolioCredit(String title, String role, int year,
            @Schema(implementation = PortfolioCreditKind.class) String kind) {
    }

    record PublicPortfolioPhoto(@Schema(nullable = true) String url) {
    }
}
