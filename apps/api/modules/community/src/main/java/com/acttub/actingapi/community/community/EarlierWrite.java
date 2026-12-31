package com.acttub.actingapi.community.community;

import java.util.UUID;

/** 앞서 같은 요청 id로 쓴 글·댓글의 id와 그때의 지문. */
record EarlierWrite(UUID id, String fingerprint) {}
