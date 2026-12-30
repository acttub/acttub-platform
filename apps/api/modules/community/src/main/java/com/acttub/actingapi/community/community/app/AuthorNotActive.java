package com.acttub.actingapi.community.community.app;

/**
 * 모집 글을 쓰는 트랜잭션이 글쓴이의 계정 행을 잡아 보니 활성이 아니었다 — 게이트를 지난 뒤에 다른 기기의 탈퇴가 끝났다
 * (docs/specs/common.md 「탈퇴와 겹친 쓰기」). 아무것도 쓰지 않았다.
 */
public class AuthorNotActive extends RuntimeException {
}
