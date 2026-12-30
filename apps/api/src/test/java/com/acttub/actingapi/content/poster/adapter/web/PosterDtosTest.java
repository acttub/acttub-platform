package com.acttub.actingapi.content.poster.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;

import com.acttub.actingapi.content.poster.domain.PosterRules;
import io.swagger.v3.oas.annotations.media.Schema;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PosterDtosTest {

    @Test
    @DisplayName("API 문서에 적은 빈도와 대상은 서버가 받는 값과 같다")
    void documentedValuesMatchTheRules() throws Exception {
        for (Class<?> dto : new Class<?>[] {PosterDtos.AppPosterItem.class, PosterDtos.PosterFields.class}) {
            assertThat(allowed(dto, "frequency")).as(dto.getSimpleName())
                    .containsExactlyInAnyOrderElementsOf(PosterRules.FREQUENCIES);
            assertThat(allowed(dto, "audience")).as(dto.getSimpleName())
                    .containsExactlyInAnyOrderElementsOf(PosterRules.AUDIENCES);
        }
    }

    private static String[] allowed(Class<?> dto, String component) {
        return Arrays.stream(dto.getRecordComponents())
                .filter(each -> each.getName().equals(component))
                .findFirst().orElseThrow()
                .getAccessor().getAnnotation(Schema.class).allowableValues();
    }
}
