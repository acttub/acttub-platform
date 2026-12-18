package com.acttub.actingapi.content.admissions.adapter.resource;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.acttub.actingapi.content.admissions.app.Admissions.AdmissionResult;
import com.acttub.actingapi.content.admissions.app.Admissions.AdmissionsResponse;
import com.acttub.actingapi.content.admissions.app.AdmissionsCatalog;
import tools.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

/**
 * 카탈로그를 classpath JSON 한 벌에서 읽는다.
 *
 * <p><b>무결성 검사가 여기 있는 이유</b> — 바깥에서 들어온 문서가 우리가 아는 형태인지 보는
 * 일이라 어댑터의 책임이다. 기동 때 한 번 돌고, 어긋나면 컨텍스트가 뜨지 않는다. 잘못된
 * 카탈로그로 서비스가 도는 것보다 안 뜨는 편이 낫다 — 입시생이 광고를 정보로 읽거나 없는
 * 대학을 가리키는 요강을 보게 된다.
 */
@Component
@ConditionalOnResource(resources = AdmissionsCatalog.RESOURCE)
class ClasspathAdmissionsCatalog implements AdmissionsCatalog {
    private static final Set<String> DISCIPLINES = Set.of("acting", "musical");
    private static final Set<String> UNIVERSITY_TYPES = Set.of("univ", "college");
    private static final Set<String> TIP_CATEGORIES = Set.of(
            "practice", "day_of", "place", "dress", "document", "strategy", "etc");
    private static final Set<String> SOURCE_TYPES = Set.of(
            "official", "school", "academy", "personal");
    private static final Set<String> PRACTICAL_CATEGORIES = Set.of(
            "free_acting",
            "assigned_acting",
            "improv",
            "song",
            "dance",
            "movement",
            "special",
            "interview",
            "essay",
            "audition_etc");
    /** README 「입시결과를 채우는 규칙」의 {@code "N:1"}. 모르는 값은 빈 글자가 아니라 null 로 둔다. */
    private static final Pattern COMPETITION_RATE = Pattern.compile("\\d+(\\.\\d+)?:1");

    private final AdmissionsResponse payload;

    ClasspathAdmissionsCatalog(ObjectMapper mapper) {
        ClassPathResource resource = new ClassPathResource("admissions/notices.json");
        try (InputStream input = resource.getInputStream()) {
            payload = mapper.readValue(input, AdmissionsResponse.class);
        } catch (IOException | JacksonException exception) {
            throw new IllegalStateException("cannot load admissions/notices.json", exception);
        }
        validate(payload);
    }

    @Override
    public AdmissionsResponse all() {
        return payload;
    }

    private static void validate(AdmissionsResponse value) {
        List<String> problems = new ArrayList<>();
        Set<String> universityIds = new HashSet<>();
        value.universities().forEach(university -> {
            if (!universityIds.add(university.id())) {
                problems.add("universities[].id 중복: " + university.id());
            }
            if (university.type() != null && !UNIVERSITY_TYPES.contains(university.type())) {
                problems.add(university.id() + ": type=" + university.type());
            }
            university.tips().forEach(tip -> {
                if (!TIP_CATEGORIES.contains(tip.category())) {
                    problems.add(university.id() + ": tip category=" + tip.category());
                }
                if (!SOURCE_TYPES.contains(tip.sourceType())) {
                    problems.add(university.id() + ": tip source_type=" + tip.sourceType());
                }
            });
            university.resources().forEach(resource -> {
                if (!SOURCE_TYPES.contains(resource.sourceType())) {
                    problems.add(university.id() + ": resource source_type=" + resource.sourceType());
                }
            });
        });

        Set<String> noticeIds = new HashSet<>();
        value.notices().forEach(notice -> {
            if (!noticeIds.add(notice.id())) {
                problems.add("notices[].id 중복: " + notice.id());
            }
            if (!universityIds.contains(notice.universityId())) {
                problems.add("universities에 없는 university_id: " + notice.universityId());
            }
            if (notice.discipline() != null && !DISCIPLINES.contains(notice.discipline())) {
                problems.add(notice.id() + ": discipline=" + notice.discipline());
            }
            Set<Integer> orders = new HashSet<>();
            notice.stages().forEach(stage -> {
                if (!orders.add(stage.order())) {
                    problems.add(notice.id() + ": stages[].order 중복 " + stage.order());
                }
                Set<String> unknown = new HashSet<>(stage.evaluates());
                unknown.removeAll(PRACTICAL_CATEGORIES);
                if (!unknown.isEmpty()) {
                    problems.add(notice.id() + ": stage " + stage.order() + " evaluates=" + unknown);
                }
            });
            notice.practicalItems().forEach(item -> {
                if (!PRACTICAL_CATEGORIES.contains(item.category())) {
                    problems.add(notice.id() + ": category=" + item.category());
                }
                if (item.stage() != null && !orders.isEmpty() && !orders.contains(item.stage())) {
                    problems.add(notice.id() + ": practical_items[].stage=" + item.stage());
                }
            });
            Map<Integer, Long> resultsPerYear = notice.results().stream()
                    .collect(Collectors.groupingBy(AdmissionResult::year, Collectors.counting()));
            Set<String> segments = new HashSet<>();
            notice.results().forEach(result -> {
                String at = notice.id() + ": results[" + result.year() + "]";
                String rate = result.competitionRate();
                if (rate != null && !COMPETITION_RATE.matcher(rate).matches()) {
                    problems.add(at + ".competition_rate=" + rate);
                }
                String segment = result.segment();
                if (segment != null && segment.isBlank()) {
                    problems.add(at + ".segment=" + segment);
                } else if (resultsPerYear.get(result.year()) > 1) {
                    if (segment == null) {
                        problems.add(at + " 같은 학년도 결과가 여럿인데 segment 없음");
                    } else if (!segments.add(result.year() + "/" + segment)) {
                        problems.add(at + ".segment 중복 " + segment);
                    }
                }
            });
        });
        if (!problems.isEmpty()) {
            throw new IllegalStateException("invalid admissions data: " + String.join("; ", problems));
        }
    }
}
