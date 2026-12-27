package com.acttub.actingapi.coaching.practice;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 내 연습 묶음별로 일지와 노트에서 가장 최근에 정한 「다음에 해 볼 것」을 한 번에 읽는다. */
public interface GroupNextTakes {
    Map<UUID, String> nextTakes(UUID userId, Set<UUID> rootIds);
}
