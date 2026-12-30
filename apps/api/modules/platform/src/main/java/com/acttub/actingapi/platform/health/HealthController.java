package com.acttub.actingapi.platform.health;

import java.util.List;

import com.acttub.actingapi.platform.config.GeminiModel;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Access(AccessLevel.OUTSIDE_GATE)
public class HealthController {

    /** 코칭과 영상 분석이 쓰는 Gemini 모델명. */
    private final String model;
    /** {@code RENDER_GIT_COMMIT} 의 앞 7자, 미설정 시 {@code "unknown"}. */
    private final String commit;
    private final ApplicationAvailability availability;

    public HealthController(
            @Value(GeminiModel.VALUE) String model,
            @Value("${RENDER_GIT_COMMIT:unknown}") String renderGitCommit,
            ApplicationAvailability availability) {
        this.model = model;
        this.availability = availability;
        this.commit = renderGitCommit.length() > 7 ? renderGitCommit.substring(0, 7) : renderGitCommit;
    }

    // summary·operationId·description·미디어타입을 기존 spec 과 글자까지 맞춘다.
    // FastAPI 가 낸 것: summary "Health", operationId "health_health_get",
    // 200 description "Successful Response", content "application/json".
    @Operation(summary = "Health", operationId = "health_health_get")
    @ApiResponse(responseCode = "200", description = "Successful Response",
            content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                    schema = @Schema(implementation = HealthResponse.class)))
    @GetMapping(value = "/health", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<HealthResponse> health() {
        // 배포는 200 을 답한 컨테이너로만 트래픽을 넘긴다. 켜질 때는 웜업(warmup.WarmupRunner)이 끝나야 준비 완료다.
        if (availability.getReadinessState() != ReadinessState.ACCEPTING_TRAFFIC) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        // keep_alive 는 자기 주소를 부르던 핑이 사라져 늘 false 다. 응답 모양은 openapi·웹 타입·Grafana 점검이 읽어 남긴다.
        return ResponseEntity.ok(new HealthResponse("ok", List.of("summary", "coach", "report"), model, false, commit));
    }
}
