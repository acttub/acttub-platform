package com.acttub.actingapi.content.admissions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = "JWT_SECRET=test-secret")
@AutoConfigureMockMvc
class AdmissionsEndpointIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Test
    void publicListAndUniversityDetailReturnTheValidatedCatalog() throws Exception {
        JsonNode all = getJson("/v2/admissions", 200);
        assertThat(all.path("universities").isArray()).isTrue();
        assertThat(all.path("universities").isEmpty()).isFalse();
        assertThat(all.path("notices").isArray()).isTrue();

        JsonNode cau = getJson("/v2/admissions/cau", 200);
        assertThat(cau.path("universities")).hasSize(1);
        assertThat(cau.at("/universities/0/id").stringValue(null)).isEqualTo("cau");
        cau.path("notices").forEach(notice ->
                assertThat(notice.path("university_id").stringValue(null)).isEqualTo("cau"));

        JsonNode missing = getJson("/v2/admissions/no-such-university", 404);
        assertThat(missing).isEqualTo(
                mapper.readTree("{\"detail\":\"university_not_found\"}"));
    }

    @Test
    void omittedValuesBecomePresentNullsWhileDefaultsRemainNonNullable() throws Exception {
        JsonNode all = getJson("/v2/admissions", 200);
        JsonNode university = all.path("universities").get(0);
        assertThat(university.has("region")).isTrue();
        assertThat(university.has("campus")).isTrue();
        assertThat(university.has("resources")).isTrue();
        assertThat(university.has("tips")).isTrue();

        JsonNode notice = all.path("notices").get(0);
        for (String field : List.of(
                "department", "discipline", "admission_year", "track", "weights", "note")) {
            assertThat(notice.has(field)).as(field).isTrue();
        }
        for (String field : List.of(
                "designated_works", "essay_questions", "stages", "practical_items", "results")) {
            assertThat(notice.path(field).isArray()).as(field).isTrue();
        }
    }

    @Test
    void listViewKeepsTheShapeAndFillsOnlyWhatTheListReads() throws Exception {
        JsonNode all = getJson("/v2/admissions", 200);
        JsonNode list = getJson("/v2/admissions?view=list", 200);

        assertThat(list.path("updated_at")).isEqualTo(all.path("updated_at"));
        assertThat(list.path("disclaimer")).isEqualTo(all.path("disclaimer"));
        assertFilledOnly(list.path("universities"), all.path("universities"),
                Set.of("id", "name", "admission_url", "region", "campus", "type"));
        assertFilledOnly(list.path("notices"), all.path("notices"),
                Set.of("id", "university_id", "department", "discipline", "admission_year", "track", "screening",
                        "apply_start", "apply_end", "practical_date", "csat_minimum", "practical_items"));
        for (int i = 0; i < all.path("notices").size(); i++) {
            assertFilledOnly(list.path("notices").get(i).path("practical_items"),
                    all.path("notices").get(i).path("practical_items"), Set.of("category"));
        }
        assertThat(getJson("/v2/admissions?view=other", 200)).isEqualTo(all);
    }

    /** 같은 줄이 같은 순서로 있고, {@code filled} 는 전량과 같고, 나머지 칸은 있되 비어 있다. 딸린 줄은 부르는 쪽이 따로 본다. */
    private static void assertFilledOnly(JsonNode listed, JsonNode full, Set<String> filled) {
        assertThat(listed).hasSize(full.size());
        for (int i = 0; i < full.size(); i++) {
            JsonNode row = listed.get(i);
            JsonNode source = full.get(i);
            assertThat(row.propertyNames()).containsExactlyElementsOf(source.propertyNames());
            for (String field : source.propertyNames()) {
                if ("practical_items".equals(field)) {
                    continue;
                }
                if (filled.contains(field)) {
                    assertThat(row.path(field)).as(field).isEqualTo(source.path(field));
                } else {
                    assertThat(row.path(field).isNull() || row.path(field).isArray() && row.path(field).isEmpty()).as(field).isTrue();
                }
            }
        }
    }

    @Test
    void sameYearResultsOfOneNoticeCarryDistinctSegments() throws Exception {
        JsonNode all = getJson("/v2/admissions", 200);
        int split = 0;
        for (JsonNode notice : all.path("notices")) {
            Map<Integer, List<JsonNode>> byYear = new HashMap<>();
            for (JsonNode result : notice.path("results")) {
                assertThat(result.has("segment")).as(notice.path("id").stringValue(null)).isTrue();
                byYear.computeIfAbsent(result.path("year").intValue(), year -> new ArrayList<>()).add(result);
            }
            for (List<JsonNode> sameYear : byYear.values()) {
                if (sameYear.size() < 2) {
                    continue;
                }
                split += sameYear.size();
                assertThat(sameYear.stream().map(result -> result.path("segment").stringValue(null)))
                        .as(notice.path("id").stringValue(null))
                        .doesNotContainNull()
                        .doesNotHaveDuplicates();
            }
        }
        assertThat(split).isPositive();
    }

    private JsonNode getJson(String path, int status) throws Exception {
        var response = mvc.perform(get(path)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(status);
        return mapper.readTree(response.getContentAsString());
    }
}
