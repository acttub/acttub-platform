package com.acttub.actingapi.content.ads;

import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

final class AdDtos {
    private AdDtos() {
    }

    @Schema(description = "칸 하나에 띄울 것. kind 가 DIRECT·HOUSE 일 때만 ad 가 있다. NETWORK 면 앱이 AdMob 으로 채우고, NONE 이면 칸을 비운다. "
                    + "fallback 은 NETWORK 일 때만 있을 수 있고, AdMob 이 안 채워지면 칸을 접지 않고 대신 그릴 우리 앱 광고다.")
    record AdSlotPick(@Schema(allowableValues = {"DIRECT", "HOUSE", "NETWORK", "NONE"}) String kind, String slot,
            @Schema(allowableValues = {"LARGE_BANNER", "BANNER", "MEDIUM_RECTANGLE"}) String size, int width,
            int height, @Schema(nullable = true) AdCreative ad, @Schema(nullable = true) AdCreative fallback) {

        static AdSlotPick of(AdPicker.Pick pick, AdImages images) {
            var size = pick.slot().size();
            return new AdSlotPick(pick.kind().name(), pick.slot().key(), size.name(), size.width(), size.height(),
                    pick.ad() == null ? null : AdCreative.of(pick.ad(), size, images),
                    pick.fallback() == null ? null : AdCreative.of(pick.fallback(), size, images));
        }
    }

    @Schema(description = "직접·자체 광고 한 건. DIRECT 는 image_url·link_url 이 늘 있고 누르면 link_url 을 앱 밖 브라우저로 연다. HOUSE 는 app_path 로 간다.")
    record AdCreative(UUID id, @Schema(nullable = true, description = "칸 규격의 이미지") String imageUrl,
            @Schema(nullable = true) String headline, @Schema(nullable = true) String body,
            @Schema(nullable = true, description = "HOUSE 의 앱 안 경로") String appPath,
            @Schema(nullable = true) String advertiserName,
            @Schema(nullable = true, description = "DIRECT 의 광고주 링크(http/https)") String linkUrl) {

        static AdCreative of(Ad ad, com.acttub.actingapi.content.ads.AdSize size, AdImages images) {
            return new AdCreative(ad.id(), images.urlFor(ad.imageFor(size)), ad.headline(), ad.body(),
                    Ad.HOUSE.equals(ad.kind()) ? ad.appPath() : null, ad.advertiserName(),
                    Ad.DIRECT.equals(ad.kind()) ? ad.linkUrl() : null);
        }
    }

    record AdEventRequest(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "광고가 보인 칸 키") String slot,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"impression", "click"}) String event) {
    }
}
