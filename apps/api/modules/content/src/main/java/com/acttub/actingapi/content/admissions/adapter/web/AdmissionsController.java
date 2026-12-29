package com.acttub.actingapi.content.admissions.adapter.web;

import com.acttub.actingapi.content.admissions.app.Admissions.AdmissionsResponse;
import com.acttub.actingapi.content.admissions.app.AdmissionsCatalog;
import com.acttub.actingapi.content.admissions.app.AdmissionsService;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v2/admissions")
@ConditionalOnResource(resources = AdmissionsCatalog.RESOURCE)
@Access(AccessLevel.OUTSIDE_GATE)
class AdmissionsController {
    private final AdmissionsService admissions;

    AdmissionsController(AdmissionsService admissions) {
        this.admissions = admissions;
    }

    @Operation(
            summary = "List Admissions",
            operationId = "list_admissions_v2_admissions_get",
            tags = "v2-admissions")
    @ApiResponse(
            responseCode = "200",
            description = "Successful Response",
            content = @Content(schema = @Schema(implementation = AdmissionsResponse.class)))
    @GetMapping
    AdmissionsResponse list(
            @Parameter(description = "list 를 보내면 목록 화면이 쓰는 칸만 채우고 나머지는 비운다. 모양은 같다")
            @RequestParam(name = "view", required = false) String view) {
        return "list".equals(view) ? admissions.list() : admissions.all();
    }

    @Operation(
            summary = "Get University",
            operationId = "get_university_v2_admissions__university_id__get",
            tags = "v2-admissions")
    @ApiResponses({
        @ApiResponse(
                responseCode = "200",
                description = "Successful Response",
                content = @Content(schema = @Schema(implementation = AdmissionsResponse.class))),
        @ApiResponse(
                responseCode = "422",
                description = "Validation Error",
                content = @Content(schema = @Schema(ref = "#/components/schemas/HTTPValidationError")))
    })
    @GetMapping("/{university_id}")
    AdmissionsResponse university(@PathVariable("university_id") String universityId) {
        return admissions.university(universityId);
    }
}
