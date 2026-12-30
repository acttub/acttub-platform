package com.acttub.actingapi.content.admissions;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.acttub.actingapi.content.admissions.Admissions.AdmissionNotice;
import com.acttub.actingapi.content.admissions.Admissions.AdmissionResult;
import com.acttub.actingapi.content.admissions.Admissions.AdmissionsResponse;

/** 요강이 잘못되면 입시생에게 보이기 전에 기동을 멈춘다. 문제는 원본 순서대로 모은다. */
final class AdmissionsRules {
    private static final Set<String> DISCIPLINES = Set.of("acting", "musical");
    private static final Set<String> UNIVERSITY_TYPES = Set.of("univ", "college");
    private static final Set<String> TIP_CATEGORIES = Set.of(
            "practice", "day_of", "place", "dress", "document", "strategy", "etc");
    private static final Set<String> SOURCE_TYPES = Set.of("official", "school", "academy", "personal");
    private static final Set<String> PRACTICAL_CATEGORIES = Set.of(
            "free_acting", "assigned_acting", "improv", "song", "dance",
            "movement", "special", "interview", "essay", "audition_etc");
    /** README 「입시결과를 채우는 규칙」의 {@code "N:1"}. 모르는 값은 null로 둔다. */
    private static final Pattern COMPETITION_RATE = Pattern.compile("\\d+(\\.\\d+)?:1");

    private AdmissionsRules() {
    }

    static void validate(AdmissionsResponse catalog) {
        List<String> problems = new ArrayList<>();
        Set<String> universityIds = validateUniversities(catalog, problems);
        int latestYear = catalog.notices().stream()
                .map(AdmissionNotice::admissionYear).filter(Objects::nonNull).max(Integer::compare).orElse(0);
        Set<String> noticeIds = new HashSet<>();
        for (var notice : catalog.notices()) {
            if (!noticeIds.add(notice.id())) {
                problems.add("notices[].id 중복: " + notice.id());
            }
            if (!universityIds.contains(notice.universityId())) {
                problems.add("universities에 없는 university_id: " + notice.universityId());
            }
            if (notice.discipline() != null && !DISCIPLINES.contains(notice.discipline())) {
                problems.add(notice.id() + ": discipline=" + notice.discipline());
            }
            validateDates(notice, latestYear, problems);
            validatePracticalItems(notice, problems);
            validateResults(notice, problems);
        }
        if (!problems.isEmpty()) {
            throw new IllegalStateException("invalid admissions data: " + String.join("; ", problems));
        }
    }

    private static Set<String> validateUniversities(AdmissionsResponse catalog, List<String> problems) {
        Set<String> ids = new HashSet<>();
        for (var university : catalog.universities()) {
            String id = university.id();
            if (!ids.add(id)) {
                problems.add("universities[].id 중복: " + id);
            }
            if (university.type() != null && !UNIVERSITY_TYPES.contains(university.type())) {
                problems.add(id + ": type=" + university.type());
            }
            for (var tip : university.tips()) {
                if (!TIP_CATEGORIES.contains(tip.category())) {
                    problems.add(id + ": tip category=" + tip.category());
                }
                if (!SOURCE_TYPES.contains(tip.sourceType())) {
                    problems.add(id + ": tip source_type=" + tip.sourceType());
                }
            }
            for (var resource : university.resources()) {
                if (!SOURCE_TYPES.contains(resource.sourceType())) {
                    problems.add(id + ": resource source_type=" + resource.sourceType());
                }
            }
        }
        return ids;
    }

    private static void validateDates(AdmissionNotice notice, int latestYear, List<String> problems) {
        String[] dates = {notice.applyStart(), notice.applyEnd(), notice.practicalDate(), notice.practicalDateEnd(),
                notice.announceDate()};
        for (String date : dates) {
            if (date == null) continue;
            try {
                LocalDate.parse(date);
            } catch (DateTimeParseException exception) {
                problems.add(notice.id() + ": 날짜가 YYYY-MM-DD 가 아님 " + date);
            }
        }
        // 지난 학년도 접수일이 남으면 아직 접수 전인 대학도 화면에 「접수 마감」으로 보인다.
        if (notice.admissionYear() != null && notice.admissionYear() < latestYear
                && (notice.applyStart() != null || notice.applyEnd() != null)) {
            problems.add(notice.id() + ": 지난 학년도(" + notice.admissionYear() + ") 공고에 접수일이 있음");
        }
    }

    private static void validatePracticalItems(AdmissionNotice notice, List<String> problems) {
        Set<Integer> orders = new HashSet<>();
        for (var stage : notice.stages()) {
            if (!orders.add(stage.order())) {
                problems.add(notice.id() + ": stages[].order 중복 " + stage.order());
            }
            Set<String> unknown = new HashSet<>(stage.evaluates());
            unknown.removeAll(PRACTICAL_CATEGORIES);
            if (!unknown.isEmpty()) {
                problems.add(notice.id() + ": stage " + stage.order() + " evaluates=" + unknown);
            }
        }
        for (var item : notice.practicalItems()) {
            if (!PRACTICAL_CATEGORIES.contains(item.category())) {
                problems.add(notice.id() + ": category=" + item.category());
            }
            if (item.stage() != null && !orders.isEmpty() && !orders.contains(item.stage())) {
                problems.add(notice.id() + ": practical_items[].stage=" + item.stage());
            }
        }
    }

    private static void validateResults(AdmissionNotice notice, List<String> problems) {
        var resultsPerYear = notice.results().stream()
                .collect(Collectors.groupingBy(AdmissionResult::year, Collectors.counting()));
        Set<String> segments = new HashSet<>();
        for (var result : notice.results()) {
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
        }
    }
}
