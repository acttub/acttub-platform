package com.acttub.actingapi.account.transfer.app;

import java.util.UUID;

/**
 * 배우 일지의 주인 바꾸기 — 웹 게스트의 자료를 앱 회원에게 옮길 때 이관이 부른다 (account.guest).
 *
 * <p>일지는 회차마다 하나이고 읽기·고치기가 회차와 일지의 주인을 함께 본다. 회차만 옮기면 회원은 그 회차의 일지를 보지도 새로
 * 만들지도 못한다. 회원과 게스트는 서로의 회차를 가질 수 없어 같은 회차의 행이 부딪히지 않는다.
 *
 * <p><b>부르는 쪽의 트랜잭션에 참여한다.</b>
 */
public interface JournalOwnership {

    void reassign(UUID from, UUID to);
}
