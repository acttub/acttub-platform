package com.acttub.actingapi.content.audition;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.acttub.actingapi.content.audition.AuditionService.AuditionList;
import io.swagger.v3.oas.annotations.media.Schema;

final class AuditionDtos {
    private AuditionDtos() {
    }

    record AuditionPostingList(@Schema(description = "지금 지원할 수 있는 공고. 마감이 가까운 순") List<AuditionPostingItem> items,
            @Schema(nullable = true, description = "마지막으로 공고를 모은 시각. 한 번도 모으지 못했으면 null") Instant collectedAt) {

        static AuditionPostingList of(AuditionList list) {
            return new AuditionPostingList(list.items().stream().map(AuditionPostingItem::of).toList(),
                    list.collectedAt());
        }
    }

    @Schema(name = "AuditionPosting", description = "공고의 사실 항목. 지원은 항상 source_url 의 원문에서 한다.")
    record AuditionPostingItem(@Schema(description = "<source>-<원문 번호>. 기기의 찜·봤음 저장 열쇠") String id,
            @Schema(description = "원문 제목 그대로") String title,
            @Schema(allowableValues = { "film", "short_film", "drama", "web_drama", "short_form", "commercial", "music_video", "theater", "musical", "agency_open", "other"})
            String category,
            @Schema(allowableValues = {"shinsee", "emk", "sejong", "plfil", "otr"}) String source,
            @Schema(description = "화면에 쓰는 출처 이름") String sourceName,
            @Schema(nullable = true, description = "출연료 문구 원문 그대로. 글자도 숫자도 없으면 null") String payText,
            @Schema(nullable = true, type = "string", format = "date") String applyStart,
            @Schema(nullable = true, type = "string", format = "date") String applyEnd,
            @Schema(nullable = true, description = "원문의 상태 문구") String statusText,
            @Schema(type = "string", format = "date") String postedOn,
            @Schema(description = "원문 주소") String sourceUrl) {

        static AuditionPostingItem of(AuditionPosting p) {
            return new AuditionPostingItem(p.id(), p.title(), p.category(), p.source(),
                    AuditionRules.sourceName(p.source()), p.payText(), text(p.applyStart()), text(p.applyEnd()),
                    p.statusText(), text(p.postedOn()), p.sourceUrl());
        }

        private static String text(LocalDate date) {
            return date == null ? null : date.toString();
        }
    }
}
