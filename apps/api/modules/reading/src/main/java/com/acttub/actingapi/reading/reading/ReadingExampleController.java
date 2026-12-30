package com.acttub.actingapi.reading.reading;

import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AccessLevel;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import com.acttub.actingapi.platform.web.OutputLanguage;
import com.acttub.actingapi.reading.reading.ReadingExampleDtos.ReadingExampleList;
import com.acttub.actingapi.reading.reading.ReadingExampleDtos.ReadingExampleStartRequest;
import com.acttub.actingapi.reading.reading.ReadingExampleDtos.ReadingExampleStarted;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 예시 대본 고르기 (reading.script 「예시 대본」). 서버에 미리 나눠 둔 예시를 보이고, 고르면 내 대본으로 복사한다. 리딩 경로라
 * 게스트도 지난다. 이름이 비슷한 {@code /v2/sample-scripts} 는 「대본 같이 만들기」다.
 */
@Tag(name = "v2-reading")
@RestController
@RequestMapping("/v2/reading/examples")
@Access(AccessLevel.PROTECTED)
class ReadingExampleController {
    private final ReadingExampleService examples;
    private final AccessGate auth;

    ReadingExampleController(ReadingExampleService examples, AccessGate auth) {
        this.examples = examples;
        this.auth = auth;
    }

    @Operation(description = "켜진 예시 대본을 정한 순서로. preview 는 앞 5줄까지이고 지문·장면은 speaker 가 null 이다.")
    @GetMapping
    ReadingExampleList listReadingExamples(HttpServletRequest request) {
        auth.gatedUser(request);
        return ReadingExampleList.of(examples.list(OutputLanguage.isKorean()));
    }

    @Operation(description = """
                    예시를 미리 나눈 그대로 내 대본(source sample, 제목은 예시 제목)으로 복사한다. 모델을 부르지 않아 script_split
                    동의·하루 나누기 한도를 보지 않는다(게스트도 된다). 새로 복사하면 201, 같은 글의 대본이 이미 있거나 같은
                    request_id 의 재전송이면 200 으로 그 대본을 준다(created false). 지운 뒤에는 다시 복사한다. 없거나 꺼진 예시
                    404 reading_example_not_found, 대본 수 한도 422 script_limit, 같은 request_id 에 다른 본문 422
                    request_fingerprint_mismatch.""")
    @ApiResponse(responseCode = "201", description = "복사했다")
    @ApiResponse(responseCode = "200", description = "같은 글의 대본이 이미 있음 또는 재전송")
    @PostMapping("/{example_id}/start")
    ResponseEntity<ReadingExampleStarted> startReadingExample(
            @PathVariable("example_id") String exampleId, @Valid @RequestBody ReadingExampleStartRequest body, HttpServletRequest request) {
        AuthenticatedUser user = auth.gatedUser(request);
        ReadingExampleService.Started started = examples.start(user.id(), user.guest(), body.requestId(), exampleId);
        return ResponseEntity.status(started.created() ? 201 : 200).body(new ReadingExampleStarted(started.scriptId(), started.created()));
    }
}
