package com.acttub.actingapi.community.challenge;

import java.util.UUID;
import com.acttub.actingapi.community.challenge.EntryShareFrameService.ChallengeEntryShareFramePreview;
import com.acttub.actingapi.community.challenge.EntryShareFrameService.ChallengeEntryShareFrameVideo;
import com.acttub.actingapi.platform.security.Access;
import com.acttub.actingapi.platform.security.AccessLevel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 인스타 공유·영상 저장에 씌우는 프레임 (challenge.entry 공유 프레임, SOMA-1156). 본인 참여작에만 만든다. */
@Tag(name = "v2-challenges")
@RestController
@RequestMapping("/v2")
@Access(AccessLevel.PROTECTED)
class EntryShareFrameController {
    private final EntryShareFrameService frames;
    private final ChallengeMembers members;

    EntryShareFrameController(EntryShareFrameService frames, ChallengeMembers members) {
        this.frames = frames;
        this.members = members;
    }

    record ChallengeEntryShareFrameRequest(@NotNull @Schema(allowableValues = {"white", "blue", "black"}) String frame) { }

    @PostMapping("/entries/{id}/share-frames")
    @Operation(summary = "Request Challenge Entry Share Frame",
            description = """
                    본인 참여작 영상에 공유 프레임(1080×1920)을 씌운다. 만들어 둔 것이 있으면 ready(200)와 받을 주소, 만드는
                    중이면 rendering(202)이라 같은 요청을 다시 보낸다. 실패는 failed(200)로 한 번 알리고 다음 요청이 다시 만든다.
                    영상은 본인 재생과 같다(모자이크본이 준비됐으면 모자이크본). 남의·삭제된 참여작 404 entry_not_found, 파일
                    파기 422 video_not_ready, 얼굴 가림을 켰는데 모자이크본이 아직 없음 422 mosaic_not_ready(원본에 씌우지 않는다),
                    저장소 없음 503 storage_not_configured.""")
    @ApiResponse(responseCode = "200", description = "Ready or failed")
    @ApiResponse(responseCode = "202", description = "Rendering")
    ResponseEntity<ChallengeEntryShareFrameVideo> requestShareFrame(
            @PathVariable UUID id, @Valid @RequestBody ChallengeEntryShareFrameRequest body,
            HttpServletRequest request) {
        ChallengeEntryShareFrameVideo video = frames.video(members.member(request), id, body.frame());
        return ResponseEntity.status("rendering".equals(video.status()) ? HttpStatus.ACCEPTED : HttpStatus.OK).body(video);
    }

    @GetMapping("/entries/{id}/share-frames/{frame}/preview")
    @Operation(summary = "Get Challenge Entry Share Frame Preview",
            description = """
                    공유 프레임 미리보기 JPEG(폭 540)의 주소. 영상 한 장면에 서버 영상과 같은 틀을 씌운다. frame 은 white·blue·black
                    이고 none 은 틀 없이 장면만이다. 오류는 프레임 요청과 같다. 단 none 은 mosaic_not_ready 없이 본인 재생과 같은
                    장면을 보인다.""")
    ChallengeEntryShareFramePreview getShareFramePreview(@PathVariable UUID id,
                         @PathVariable @Schema(allowableValues = {"white", "blue", "black", "none"}) String frame,
                         HttpServletRequest request) {
        return frames.preview(members.member(request), id, frame);
    }
}
