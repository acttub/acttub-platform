package com.acttub.actingapi.content.ads.adapter.web;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

import com.acttub.actingapi.content.admin.app.AdminPatch;
import com.acttub.actingapi.content.admin.app.AdminService;
import com.acttub.actingapi.content.ads.adapter.web.AdAdminDtos.AdFields;
import com.acttub.actingapi.content.ads.adapter.web.AdAdminDtos.AdminAd;
import com.acttub.actingapi.content.ads.adapter.web.AdAdminDtos.AdminAdList;
import com.acttub.actingapi.content.ads.adapter.web.AdAdminDtos.AdminAdSlot;
import com.acttub.actingapi.content.ads.adapter.web.AdAdminDtos.AdminAdStats;
import com.acttub.actingapi.content.ads.adapter.web.AdAdminDtos.ImageRequest;
import com.acttub.actingapi.content.ads.adapter.web.AdAdminDtos.ImageUpload;
import com.acttub.actingapi.content.ads.app.AdAdminService;
import com.acttub.actingapi.content.ads.app.AdService;
import com.acttub.actingapi.content.ads.domain.AdDraft;
import com.acttub.actingapi.content.ads.domain.AdSize;
import com.acttub.actingapi.platform.json.LenientJson;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.web.ApiValidationException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 광고 운영 경로(app.ads, SOMA-876). 포스터와 같이 {@code ADMIN_OPS_TOKEN} 을 Bearer 로 받고, 토큰이 없는 기동에는
 * 통째로 없다. 지우기는 없다 — 끄는 것은 {@code status} 다.
 */
@RestController
@RequestMapping("/v2/admin")
@ConditionalOnExpression(AdminService.ENABLED_WHEN)
@Access(AccessLevel.OPERATOR)
class AdAdminController {
    private final AdAdminService ads;
    private final AdService slots;
    private final AdminPatch<AdFields> patch;

    AdAdminController(AdAdminService ads, AdService slots, ObjectMapper mapper) {
        this.ads = ads;
        this.slots = slots;
        this.patch = new AdminPatch<>(mapper, AdFields.class);
    }

    @Operation(summary = "List Ads", operationId = "list_ads_v2_admin_ads_get", tags = "admin",
            description = """
                    ads 는 꺼진 것·끝난 것까지 전부, 지금까지 노출·클릭 합계와 함께. 켜진 것, 우선순위 큰 것, 최근 것 순.
                    slots 는 광고 칸 전부와 칸마다 지금 나가는 것의 몫이다.""")
    @ApiResponse(responseCode = "200", description = "Successful Response",
            content = @Content(schema = @Schema(implementation = AdminAdList.class)))
    @GetMapping("/ads")
    ResponseEntity<AdminAdList> list() {
        return ok(new AdminAdList(ads.all().stream().map(stored -> AdminAd.of(stored, ads::viewUrl)).toList(),
                slots.showing().stream().map(AdminAdSlot::of).toList()));
    }

    @Operation(summary = "Create Ad", operationId = "create_ad_v2_admin_ads_post", tags = "admin",
            description = """
                    광고를 만든다(기본 direct·active). direct 는 advertiser_name, http(s) link_url, 붙인 칸마다 그 칸 규격
                    이미지가 있어야 하고, house 는 /로 시작하는 app_path 와 이미지 또는 headline 이 있어야 한다. 아니면 422.""")
    @ApiResponse(responseCode = "201", description = "Created",
            content = @Content(schema = @Schema(implementation = AdminAd.class)))
    @PostMapping("/ads")
    ResponseEntity<AdminAd> create(
            @RequestBody JsonNode body) {
        ObjectNode changes = patch.changes(body);
        if (!changes.has("share_percent")) {
            // 비율을 안 보내면 종류마다 기본값이다 — 직접 광고는 칸을 다 쓰고, 우리 앱 광고는 AdMob 과 반씩.
            changes.put("share_percent", AdDraft.defaultSharePercent(LenientJson.asText(changes.path("kind"), AdDraft.blank().kind())));
        }
        AdDraft draft = patch.merge(AdFields.of(AdDraft.blank()), changes).toDraft();
        return ResponseEntity.status(201).header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .body(AdminAd.of(ads.create(draft), ads::viewUrl));
    }

    @Operation(summary = "Update Ad", operationId = "update_ad_v2_admin_ads__id__patch", tags = "admin",
            description = "보낸 칸만 바꾼다(null 을 보내면 비운다). status 로 켜기(active)·멈추기(paused)·종료(ended). 없으면 404 ad_not_found.")
    @ApiResponse(responseCode = "200", description = "Successful Response",
            content = @Content(schema = @Schema(implementation = AdminAd.class)))
    @PatchMapping("/ads/{id}")
    ResponseEntity<AdminAd> update(
            @PathVariable UUID id,
            @RequestBody JsonNode body) {
        ObjectNode changes = patch.changes(body);
        UnaryOperator<AdDraft> change = current -> patch.merge(AdFields.of(current), changes).toDraft();
        return ok(AdminAd.of(ads.update(id, change), ads::viewUrl));
    }

    @Operation(summary = "Get Ad Stats", operationId = "get_ad_stats_v2_admin_ads__id__stats_get", tags = "admin",
            description = """
                    날짜별 노출·클릭과 기간 합계. from·to 는 한국 날짜 YYYY-MM-DD(양 끝 포함), 비우면 오늘까지 30일, 최대 366일.
                    노출은 한 사람·광고·날짜에 한 번, 클릭은 누른 횟수다.""")
    @ApiResponse(responseCode = "200", description = "Successful Response",
            content = @Content(schema = @Schema(implementation = AdminAdStats.class)))
    @GetMapping("/ads/{id}/stats")
    ResponseEntity<AdminAdStats> stats(
            @PathVariable UUID id,
            @RequestParam(name = "from", required = false) String from,
            @RequestParam(name = "to", required = false) String to) {
        return ok(AdminAdStats.of(ads.stats(id, date("from", from), date("to", to))));
    }

    @Operation(summary = "Create Ad Image Upload", operationId = "create_ad_image_v2_admin_ad_images_post",
            tags = "admin", description = """
                    광고 이미지를 올릴 10분짜리 PUT 주소와 객체 키. size(LARGE_BANNER 320x100·BANNER 320x50·MEDIUM_RECTANGLE 300x250)
                    와 읽어 둔 width·height 를 보낸다(규격 또는 2~4배, 아니면 422). 같은 Content-Type 과 size_bytes 로 PUT 한
                    뒤 key 를 그 규격 image_* 에 넣는다. PNG·JPEG·WebP 만(아니면 415), 2MB 까지(넘으면 413).""")
    @ApiResponse(responseCode = "200", description = "Successful Response",
            content = @Content(schema = @Schema(implementation = ImageUpload.class)))
    @PostMapping("/ad-images")
    ResponseEntity<ImageUpload> imageUpload(
            @Valid @RequestBody ImageRequest body) {
        AdSize size;
        try {
            size = AdSize.valueOf(body.size());
        } catch (IllegalArgumentException unknown) {
            throw ApiValidationException.valueError(List.<Object>of("body", "size"),
                    "Value error, size must be LARGE_BANNER, BANNER or MEDIUM_RECTANGLE", body.size());
        }
        AdAdminService.ImageUpload upload = ads.beginImageUpload(size, body.width(), body.height(), body.contentType(),
                body.sizeBytes());
        return ok(new ImageUpload(upload.key(), upload.uploadUrl(), upload.expiresIn()));
    }

    private static LocalDate date(String name, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException invalid) {
            throw ApiValidationException.valueError(List.<Object>of("query", name),
                    "Value error, " + name + " must be YYYY-MM-DD", value);
        }
    }

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "private, no-store").body(body);
    }
}
