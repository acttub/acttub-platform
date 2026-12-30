package com.acttub.actingapi.content.admissions;

import java.util.List;

import com.acttub.actingapi.content.admissions.Admissions.AdmissionsResponse;
import com.acttub.actingapi.platform.resource.AppResources;
import com.acttub.actingapi.platform.web.ApiException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/** 요강 파일이 있을 때만 컨트롤러와 함께 뜬다. 전체 자료와 앱의 목록·홈에 보낼 자료를 기동 때 한 번 만든다. */
@Service
@ConditionalOnResource(resources = AdmissionsService.RESOURCE)
class AdmissionsService {
    private static final String FILE = "admissions/notices.json";
    static final String RESOURCE = "classpath:" + FILE;

    private final AdmissionsResponse all;
    private final AdmissionsResponse list;

    AdmissionsService(ObjectMapper mapper) {
        try {
            all = mapper.readValue(AppResources.open("/" + FILE), AdmissionsResponse.class);
        } catch (JacksonException exception) {
            throw new IllegalStateException("cannot load " + FILE, exception);
        }
        AdmissionsRules.validate(all);
        list = all.listed();
    }

    AdmissionsResponse all() {
        return all;
    }

    AdmissionsResponse list() {
        return list;
    }

    /** 대학 하나와 그 대학의 요강만 담아 전체와 같은 모양으로 돌려준다. */
    AdmissionsResponse university(String universityId) {
        var university = all.universities().stream()
                .filter(value -> value.id().equals(universityId))
                .findFirst()
                .orElseThrow(() -> new ApiException(404, "university_not_found"));
        var notices = all.notices().stream()
                .filter(value -> value.universityId().equals(universityId))
                .toList();
        return new AdmissionsResponse(all.updatedAt(), all.disclaimer(), List.of(university), notices);
    }
}
