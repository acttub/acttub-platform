package com.acttub.actingapi.library.video;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/** 다른 기능에 내주는 보관함 창구. 쓰기와 잠금은 부르는 쪽의 트랜잭션에 참여한다. */
public interface SharedVideos {
    /** 아직 영상으로 확정되지 않은 이 사람의 예약인가. */
    boolean pending(UUID ownerId, UUID intentId);

    /** 영상당 하나인 받아쓰기를 먼저 끝낸 회차가 남긴다. 다음 회차는 그 값을 읽는다. */
    void keepTranscript(UUID videoId, JsonNode segments, Instant now);

    Optional<JsonNode> readySegments(UUID videoId);

    /** 길이가 0인 영상에만 분석으로 알아낸 길이를 적는다. */
    void recordDuration(UUID videoId, int durationMs, Instant now);

    /** 연습 삭제는 회차보다 먼저 이 사람의 영상들을 id 순서로 잠근다. */
    List<GroupVideo> lockOf(UUID userId, UUID rootId);

    /** 받아쓰기를 지우고 파일 파기 시각을 적는다. 파일 삭제는 부르는 쪽이 장부에 올린다. */
    void purgeFile(UUID videoId, Instant now);

    /** 지운 연습의 영상을 보관 계정에 넘기고 즐겨찾기를 푼다. */
    void handOver(UUID videoId, UUID keeper, Instant now);
}
