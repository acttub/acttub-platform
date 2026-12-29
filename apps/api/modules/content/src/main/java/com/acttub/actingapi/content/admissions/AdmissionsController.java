package com.acttub.actingapi.content.admissions;

import com.acttub.actingapi.content.admissions.Admissions.AdmissionsResponse;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.web.ValidationErrors;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "v2-admissions")
@RestController
@RequestMapping("/v2/admissions")
@ConditionalOnResource(resources = AdmissionsService.RESOURCE)
@Access(AccessLevel.OUTSIDE_GATE)
class AdmissionsController {
    private final AdmissionsService admissions;

    AdmissionsController(AdmissionsService admissions) {
        this.admissions = admissions;
    }

    @SecurityRequirements
    @GetMapping
    AdmissionsResponse listAdmissions(
            @Parameter(description = "list 를 보내면 목록 화면이 쓰는 칸만 채우고 나머지는 비운다. 모양은 같다")
            @RequestParam(name = "view", required = false) String view) {
        return "list".equals(view) ? admissions.list() : admissions.all();
    }

    @SecurityRequirements
    @ValidationErrors
    @GetMapping("/{university_id}")
    AdmissionsResponse getUniversity(@PathVariable("university_id") String universityId) {
        return admissions.university(universityId);
    }
}
