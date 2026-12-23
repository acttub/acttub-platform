package com.acttub.actingapi.community.community.app;

/**
 * 글을 묶으려는 챌린지가 없거나 공개 상태가 아니다(가려졌거나 지워졌다). 서비스가 404 {@code challenge_not_found} 로 옮긴다.
 */
public class ChallengeNotFound extends RuntimeException {
}
