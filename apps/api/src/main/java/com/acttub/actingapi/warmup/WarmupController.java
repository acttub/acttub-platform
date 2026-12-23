package com.acttub.actingapi.warmup;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.platform.observability.HttpMonitoringConfiguration;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@link WarmupRunner} 만 부르는 자리. 필터·게이트·JSON 읽기와 쓰기·오류 응답을 지나게 하려고 있다.
 *
 * <p>{@code /v2} 밖이라 밖에서 온 요청은 nginx 와 웹이 넘기지 않는다. 그 규칙을 비껴 닿아도 해가 없도록 보낸 값만 되돌려 준다.
 */
@Hidden
@RestController
@Access(AccessLevel.OUTSIDE_GATE)
class WarmupController {
    static final String PATH = HttpMonitoringConfiguration.WARMUP_PATH;
    static final String GATED_PATH = PATH + "/gated";

    record Sample(@NotNull UUID id, @NotNull String text, Instant at, List<String> items) {
    }

    @GetMapping(PATH)
    Sample read() {
        return new Sample(new UUID(0, 0), "warmup", Instant.EPOCH, List.of("warmup"));
    }

    @PostMapping(PATH)
    Sample write(@RequestBody Sample sample) {
        return sample;
    }

    @GetMapping(GATED_PATH)
    @Access(AccessLevel.PROTECTED)
    Sample gated() {
        return read();
    }
}
