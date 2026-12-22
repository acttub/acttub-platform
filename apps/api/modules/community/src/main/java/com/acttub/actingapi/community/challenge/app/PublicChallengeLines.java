package com.acttub.actingapi.community.challenge.app;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * 공개 챌린지의 대사를 내준다 (community, SOMA-1308). 챌린지 표는 {@code challenge} 의 것이라, 게시판은 글에 묶인 대사를
 * 이 Port 로 읽는다(ADR-040). 가려졌거나 지워진 챌린지는 돌려주지 않는다. <b>트랜잭션을 열지 않는다.</b>
 */
public interface PublicChallengeLines {

    /** 공개 챌린지 하나의 대사·작품·인물(보여 주기용). */
    record Line(UUID id, String line, String work, String character) {
    }

    /** 주어진 id 중 공개 상태인 챌린지만, id 로 찾을 수 있게 돌려준다. 빈 입력은 빈 결과다. */
    Map<UUID, Line> publicLines(Collection<UUID> challengeIds);
}
