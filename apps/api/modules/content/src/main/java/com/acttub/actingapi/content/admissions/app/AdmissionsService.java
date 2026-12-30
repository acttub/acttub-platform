package com.acttub.actingapi.content.admissions.app;

import java.util.List;

import com.acttub.actingapi.content.admissions.app.Admissions.AdmissionNotice;
import com.acttub.actingapi.content.admissions.app.Admissions.AdmissionPracticalItem;
import com.acttub.actingapi.content.admissions.app.Admissions.AdmissionUniversity;
import com.acttub.actingapi.content.admissions.app.Admissions.AdmissionsResponse;
import com.acttub.actingapi.platform.web.ApiException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.stereotype.Service;

/**
 * 카탈로그를 거르는 규칙. 대학 하나로 좁혀도 <b>응답의 모양은 전량과 같다</b> — 목록이
 * 하나로 줄 뿐이라 클라이언트가 두 형태를 다루지 않아도 된다.
 *
 * <p>⚠ <b>요강 파일이 없으면 이 기능은 통째로 없다.</b> 그래서 컨트롤러·카탈로그·서비스 셋이
 * 같은 {@code @ConditionalOnResource} 를 진다 — 하나라도 빠지면 그 빈이 없는 카탈로그를
 * 요구해 <b>컨텍스트가 기동하지 못한다.</b> 🔎 <b>이것을 보는 검사가 없다</b> — 요강 파일이
 * 없는 상태로 컨텍스트를 띄워 보는 테스트가 없기 때문이다.
 */
@Service
@ConditionalOnResource(resources = AdmissionsCatalog.RESOURCE)
public class AdmissionsService {
    private final AdmissionsCatalog catalog;
    private final AdmissionsResponse list;

    public AdmissionsService(AdmissionsCatalog catalog) {
        this.catalog = catalog;
        this.list = list(catalog.all());
    }

    public AdmissionsResponse all() {
        return catalog.all();
    }

    /**
     * 앱의 목록과 홈이 읽는 칸만 채운 전량. 전량은 1MB 에 가까워 목록이 그만큼 늦게 뜬다. 비운 칸은 대학 하나({@link #university})에서
     * 받는다.
     */
    public AdmissionsResponse list() {
        return list;
    }

    private static AdmissionsResponse list(AdmissionsResponse all) {
        return new AdmissionsResponse(
                all.updatedAt(),
                all.disclaimer(),
                all.universities().stream().map(AdmissionsService::listed).toList(),
                all.notices().stream().map(AdmissionsService::listed).toList());
    }

    private static AdmissionUniversity listed(AdmissionUniversity value) {
        return new AdmissionUniversity(value.id(), value.name(), value.admissionUrl(), value.region(), value.campus(), value.type(),
                null, null, null, null);
    }

    private static AdmissionNotice listed(AdmissionNotice value) {
        return new AdmissionNotice(value.id(), value.universityId(), value.department(), value.discipline(), value.admissionYear(),
                value.track(), value.screening(), value.applyStart(), value.applyEnd(), value.practicalDate(),
                null, null, null, null, null, value.csatMinimum(), null, null, null, null, null, null, null, null,
                value.practicalItems().stream().map(AdmissionsService::listed).toList(), null, null, null, null);
    }

    private static AdmissionPracticalItem listed(AdmissionPracticalItem value) {
        return new AdmissionPracticalItem(value.category(), null, null, null, null, null, null, null);
    }

    /** 그 대학과 그 대학의 요강만. 없으면 404. */
    public AdmissionsResponse university(String universityId) {
        AdmissionsResponse payload = catalog.all();
        var university = payload.universities().stream()
                .filter(value -> value.id().equals(universityId))
                .findFirst()
                .orElseThrow(() -> new ApiException(404, "university_not_found"));
        List<AdmissionNotice> notices = payload.notices().stream()
                .filter(value -> value.universityId().equals(universityId))
                .toList();
        return new AdmissionsResponse(
                payload.updatedAt(),
                payload.disclaimer(),
                List.of(university),
                notices);
    }
}
