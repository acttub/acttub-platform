package com.acttub.actingapi.content.appconfig;

import java.time.Duration;

/** 가입 전에 보여 줄 초대 조건. 실제 코드 접수에 쓰는 설정을 그대로 읽는다. */
public interface InvitePolicy {
    boolean enabled();

    Duration redeemWindow();
}
