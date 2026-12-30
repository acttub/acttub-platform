package com.acttub.actingapi.content.admissions.adapter.resource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * 카탈로그 무결성 검사 — 어긋난 문서로는 기동하지 않는다. 실제 classpath 문서 대신 읽어 들인 결과를 바꿔 끼워
 * 위반마다 어떤 문제 줄이 나오는지 본다.
 */
class ClasspathAdmissionsCatalogTest {

    /** classpath 문서를 읽는 자리에서 주어진 JSON 을 대신 읽는 매퍼. */
    private static ObjectMapper reading(String json) {
        return new ObjectMapper() {
            @Override
            public <T> T readValue(InputStream ignored, Class<T> type) {
                return new ObjectMapper().readValue(json, type);
            }
        };
    }

    @Test
    void theShippedCatalogLoads() {
        ClasspathAdmissionsCatalog catalog = new ClasspathAdmissionsCatalog(new ObjectMapper());

        assertThat(catalog.all().universities()).isNotEmpty();
        assertThat(catalog.all().notices()).allSatisfy(notice -> assertThat(catalog.all().universities())
                .anySatisfy(university -> assertThat(university.id()).isEqualTo(notice.universityId())));
    }

    @Test
    void everyKindOfViolationIsListedInOneStartupFailure() {
        String broken = """
                {"universities":[
                  {"id":"u1","type":"academy",
                   "tips":[{"text":"t","category":"gossip","source_type":"rumor"}],
                   "resources":[{"title":"r","source_type":"ad"}]},
                  {"id":"u1","type":"univ"}],
                 "notices":[
                  {"id":"n1","university_id":"u1","discipline":"dance",
                   "stages":[{"order":1,"evaluates":["free_acting","juggling"]},{"order":1,"evaluates":[]}],
                   "practical_items":[{"category":"magic","stage":2},{"category":"song","stage":1}],
                   "results":[{"year":2026,"competition_rate":"남 9:1 / 여 8:1"}]},
                  {"id":"n1","university_id":"nowhere","discipline":"acting"}]}
                """;

        assertThatThrownBy(() -> new ClasspathAdmissionsCatalog(reading(broken)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("invalid admissions data: "
                        + "u1: type=academy; "
                        + "u1: tip category=gossip; "
                        + "u1: tip source_type=rumor; "
                        + "u1: resource source_type=ad; "
                        + "universities[].id 중복: u1; "
                        + "n1: discipline=dance; "
                        + "n1: stage 1 evaluates=[juggling]; "
                        + "n1: stages[].order 중복 1; "
                        + "n1: category=magic; "
                        + "n1: practical_items[].stage=2; "
                        + "n1: results[2026].competition_rate=남 9:1 / 여 8:1; "
                        + "notices[].id 중복: n1; "
                        + "universities에 없는 university_id: nowhere");
    }

    @Test
    void competitionRateIsNToOneOrNull() {
        String rates = """
                {"universities":[{"id":"u1"}],
                 "notices":[{"id":"n1","university_id":"u1","results":[
                   {"year":2026,"competition_rate":"82.15:1"},
                   {"year":2025,"competition_rate":"41:1"},
                   {"year":2024,"competition_rate":null},
                   {"year":2023,"competition_rate":"40.86 : 1"},
                   {"year":2022,"competition_rate":"82.15"},
                   {"year":2021,"competition_rate":""}]}]}
                """;

        assertThatThrownBy(() -> new ClasspathAdmissionsCatalog(reading(rates)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("invalid admissions data: "
                        + "n1: results[2023].competition_rate=40.86 : 1; "
                        + "n1: results[2022].competition_rate=82.15; "
                        + "n1: results[2021].competition_rate=");
    }

    @Test
    void lastYearsNoticeCarriesNoApplyDatesAndDatesAreReal() {
        String dates = """
                {"universities":[{"id":"u1"}],
                 "notices":[
                   {"id":"now","university_id":"u1","admission_year":2027,"apply_start":"2027-01-04","apply_end":"2027-01-07"},
                   {"id":"old","university_id":"u1","admission_year":2026,"apply_end":"2025-12-31"},
                   {"id":"old-cleared","university_id":"u1","admission_year":2026,"practical_date":"2026-01-20"},
                   {"id":"typo","university_id":"u1","admission_year":2027,"apply_start":"2027.01.04","announce_date":"2027-02-30"}]}
                """;

        assertThatThrownBy(() -> new ClasspathAdmissionsCatalog(reading(dates)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("invalid admissions data: "
                        + "old: 지난 학년도(2026) 공고에 접수일이 있음; "
                        + "typo: 날짜가 YYYY-MM-DD 가 아님 2027.01.04; "
                        + "typo: 날짜가 YYYY-MM-DD 가 아님 2027-02-30");
    }

    @Test
    void sameYearResultsAreToldApartBySegment() {
        String results = """
                {"universities":[{"id":"u1"}],
                 "notices":[{"id":"n1","university_id":"u1","results":[
                   {"year":2026,"segment":"연기-남"},
                   {"year":2026,"segment":"연기-여"},
                   {"year":2025,"segment":"남자"},
                   {"year":2025},
                   {"year":2024,"segment":"보컬"},
                   {"year":2024,"segment":"보컬"},
                   {"year":2023,"segment":"실기우수자"},
                   {"year":2022,"segment":" "}]}]}
                """;

        assertThatThrownBy(() -> new ClasspathAdmissionsCatalog(reading(results)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("invalid admissions data: "
                        + "n1: results[2025] 같은 학년도 결과가 여럿인데 segment 없음; "
                        + "n1: results[2024].segment 중복 보컬; "
                        + "n1: results[2022].segment= ");
    }

    @Test
    void unreadableDocumentStopsStartup() {
        ObjectMapper failing = new ObjectMapper() {
            @Override
            public <T> T readValue(InputStream ignored, Class<T> type) {
                throw tools.jackson.core.exc.JacksonIOException.construct(new IOException("truncated"));
            }
        };

        assertThatThrownBy(() -> new ClasspathAdmissionsCatalog(failing))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("cannot load admissions/notices.json")
                .hasRootCauseMessage("truncated");
    }
}
