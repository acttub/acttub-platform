package com.acttub.actingapi.account.portfolio;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.account.portfolio.PortfolioDtos.PortfolioCreditPatch;
import com.acttub.actingapi.account.portfolio.PortfolioDtos.PortfolioCreditRequest;
import com.acttub.actingapi.account.portfolio.PortfolioDtos.PortfolioIntroRequest;
import com.acttub.actingapi.account.portfolio.PortfolioDtos.PortfolioOrderRequest;
import com.acttub.actingapi.account.portfolio.PortfolioDtos.PortfolioPhotoUploadRequest;
import com.acttub.actingapi.account.portfolio.PortfolioDtos.PortfolioShareRequest;
import com.acttub.actingapi.account.portfolio.PortfolioService.NewPhotoUpload;
import com.acttub.actingapi.account.portfolio.PortfolioService.PortfolioView;
import com.acttub.actingapi.account.portfolio.PortfolioService.ShareView;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.web.ApiValidationException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 내 포트폴리오. 전부 보호 기능이고 <b>회원만</b> 쓴다 — 게스트에게는 포트폴리오가 없어 403
 * {@code member_only} 다(게스트의 기능 표에 이 경로가 없다). 항목마다 따로 저장한다.
 *
 * <p>값의 형태(길이·연도 범위)는 여기서 보고 422 배열로 답한다. 값 목록({@code kind})과 타입은 Jackson 이
 * 같은 모양으로 거른다.
 */
@Tag(name = "v2-portfolio")
@RestController
@RequestMapping("/v2/portfolio")
@Access(AccessLevel.PROTECTED)
class PortfolioController {
    private final PortfolioService portfolios;
    private final AccessGate auth;

    PortfolioController(PortfolioService portfolios, AccessGate auth) {
        this.portfolios = portfolios;
        this.auth = auth;
    }

    @Operation(description = "한 번도 편집하지 않았어도 빈 모양으로 200 이다. 행은 처음 저장할 때 생긴다. 배열은 저장된 순서다.")
    @GetMapping
    PortfolioView getPortfolio(HttpServletRequest request) {
        return portfolios.find(auth.gatedUser(request).id());
    }

    @Operation(description = "소개글을 저장한다. 2,000자까지이고 null 이나 빈 글이면 지운다.")
    @ApiResponse(responseCode = "200", description = "포트폴리오 본문")
    @PutMapping("/intro")
    PortfolioView saveIntro(@Valid @RequestBody PortfolioIntroRequest body, HttpServletRequest request) {
        var user = auth.gatedUser(request);
        if (body.intro() != null && CreditRules.length(body.intro()) > CreditRules.INTRO_MAX) {
            throw tooLong("intro", body.intro(), CreditRules.INTRO_MAX);
        }
        return portfolios.saveIntro(user.id(), body.intro());
    }

    @Operation(description = "경력을 맨 끝에 붙인다. 50개까지다.")
    @ApiResponse(responseCode = "201", description = "Successful Response")
    @PostMapping("/credits")
    ResponseEntity<Portfolio.Credit> addCredit(
            @Valid @RequestBody PortfolioCreditRequest body,
            HttpServletRequest request) {
        var user = auth.gatedUser(request);
        requireText("title", body.title());
        requireText("role", body.role());
        requireYear(body.year());
        return ResponseEntity.status(201).body(portfolios.addCredit(
                user.id(), body.title(), body.role(), body.year(), body.kind().name()));
    }

    @Operation(description = "보낸 항목만 바꾼다.")
    @ApiResponse(responseCode = "200", description = "경력 하나")
    @PatchMapping("/credits/{credit_id}")
    Portfolio.Credit updateCredit(
            @PathVariable("credit_id") UUID creditId,
            @Valid @RequestBody PortfolioCreditPatch body,
            HttpServletRequest request) {
        var user = auth.gatedUser(request);
        if (body.title() != null) {
            requireText("title", body.title());
        }
        if (body.role() != null) {
            requireText("role", body.role());
        }
        if (body.year() != null) {
            requireYear(body.year());
        }
        return portfolios.updateCredit(
                user.id(), creditId, body.title(), body.role(), body.year(),
                body.kind() == null ? null : body.kind().name());
    }

    @Operation(description = "이미 지운 것을 다시 지우면 404 다. 없는 것과 남의 것을 구분하지 않는다.")
    @ApiResponse(responseCode = "204", description = "Successful Response")
    @DeleteMapping("/credits/{credit_id}")
    ResponseEntity<Void> deleteCredit(@PathVariable("credit_id") UUID creditId, HttpServletRequest request) {
        portfolios.deleteCredit(auth.gatedUser(request).id(), creditId);
        return ResponseEntity.noContent().build();
    }

    @Operation(description = "지금 있는 경력 id 를 원하는 순서로 전부 보낸다. 지금 목록과 다르면 422 order_mismatch.")
    @ApiResponse(responseCode = "200", description = "포트폴리오 본문")
    @PutMapping("/credits/order")
    PortfolioView orderCredits(@Valid @RequestBody PortfolioOrderRequest body, HttpServletRequest request) {
        return portfolios.orderCredits(auth.gatedUser(request).id(), body.ids());
    }

    @Operation(summary = "Begin Portfolio Photo Upload",
            description = """
                    포트폴리오 사진을 올릴 주소를 받는다. 10장까지, 이미지 파일만. 프로필 사진과 같이 앱이 긴 변
                    2048px 의 JPEG 로 항상 줄여서 올리므로 413·415 는 안전망이다.""")
    @ApiResponse(responseCode = "201", description = "Successful Response")
    @PostMapping("/photos")
    ResponseEntity<NewPhotoUpload> beginPortfolioPhoto(
            @Valid @RequestBody PortfolioPhotoUploadRequest body, HttpServletRequest request) {
        var user = auth.gatedUser(request);
        return ResponseEntity.status(201)
                .body(portfolios.beginPhotoUpload(user.id(), body.contentType(), body.sizeBytes()));
    }

    @Operation(summary = "Complete Portfolio Photo Upload", description = "서버가 올라온 객체를 확인하고 목록 맨 끝에 붙인다.")
    @ApiResponse(responseCode = "200", description = "포트폴리오 본문")
    @PostMapping("/photos/{photo_id}/complete")
    PortfolioView completePortfolioPhoto(@PathVariable("photo_id") UUID photoId, HttpServletRequest request) {
        return portfolios.completePhotoUpload(auth.gatedUser(request).id(), photoId);
    }

    @Operation(description = "행과 사진 객체를 함께 지운다. 이미 지운 것을 다시 지우면 404 다.")
    @ApiResponse(responseCode = "204", description = "Successful Response")
    @DeleteMapping("/photos/{photo_id}")
    ResponseEntity<Void> deletePortfolioPhoto(@PathVariable("photo_id") UUID photoId, HttpServletRequest request) {
        portfolios.deletePhoto(auth.gatedUser(request).id(), photoId);
        return ResponseEntity.noContent().build();
    }

    @Operation(description = "경력 순서 바꾸기와 같다.")
    @ApiResponse(responseCode = "200", description = "포트폴리오 본문")
    @PutMapping("/photos/order")
    PortfolioView orderPortfolioPhotos(@Valid @RequestBody PortfolioOrderRequest body, HttpServletRequest request) {
        return portfolios.orderPhotos(auth.gatedUser(request).id(), body.ids());
    }

    @Operation(description = """
                    공유 링크를 켜거나 끈다. 기본은 꺼짐이다. 처음 켤 때 추측할 수 없는 난수 slug 가 생기고, 꺼도
                    남아서 다시 켜면 같은 주소가 열린다. 같은 값을 다시 보내도 200 이다.""")
    @PutMapping("/share")
    ShareView setPortfolioShare(@Valid @RequestBody PortfolioShareRequest body, HttpServletRequest request) {
        return portfolios.share(auth.gatedUser(request).id(), body.enabled());
    }

    private void requireYear(int year) {
        if (!CreditRules.yearAllowed(year, portfolios.today())) {
            throw ApiValidationException.valueError(
                    List.of("body", "year"),
                    "Value error, year must be between 1900 and next year",
                    year);
        }
    }

    private static void requireText(String field, String value) {
        if (value.isBlank()) {
            throw ApiValidationException.valueError(
                    List.of("body", field), "Value error, " + field + " must not be blank", value);
        }
        if (CreditRules.length(value.strip()) > CreditRules.TEXT_MAX) {
            throw tooLong(field, value, CreditRules.TEXT_MAX);
        }
    }

    private static ApiValidationException tooLong(String field, String input, int maxLength) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("type", "string_too_long");
        error.put("loc", List.of("body", field));
        error.put("msg", "String should have at most " + maxLength + " characters");
        error.put("input", input);
        error.put("ctx", Map.of("max_length", maxLength));
        return new ApiValidationException(List.of(error));
    }
}
