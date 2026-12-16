package com.acttub.actingapi.integration.oidc;

/**
 * 애플 사용자 이전 API(SOMA-1245). 앱을 다른 Apple 개발자 팀으로 옮기면 같은 사람의 애플 sub 가 팀마다 다르다. 보내는 팀이
 * sub 마다 이전용 ID(transfer_sub)를 받고, 받는 팀이 그것을 자기 팀의 sub 로 바꾼다. 앱 이전을 수락한 날부터 60일 동안만
 * 쓸 수 있다. 요청 형식은 애플 문서 「Transferring your apps and users to another team」이다.
 *
 * <p>두 호출 모두 그 팀의 키로 받은 access token({@code client_credentials}, {@code scope=user.migration})이 필요하다.
 * 구현이 받아 두고 만료 전에 다시 받는다.
 */
public interface AppleUserMigrationClient {

    /** 받는 팀(우영). 이전용 ID 를 이 팀 앞으로 만든다. */
    String TARGET_TEAM_ID = "D5M7KW6PDR";

    /**
     * 보내는 팀의 키로 sub 의 이전용 ID 를 받는다.
     *
     * @param clientId 옮긴 앱의 Client ID
     * @throws AppleMigrationRejected 애플이 이 사용자에 대해 거절했다
     * @throws ProviderConfigurationError 보내는 팀 키가 없거나 애플이 우리 자격을 거절했다 — 회차를 멈춘다
     * @throws ProviderUnavailable 애플이 답하지 않는다
     */
    String transferSub(String sub, String clientId);

    /**
     * 받는 팀의 키({@code APPLE_TEAM_ID} 셋)로 이전용 ID 를 받는 팀의 sub 로 바꾼다.
     *
     * @throws AppleMigrationRejected 애플이 이 이전용 ID 를 거절했다
     * @throws ProviderConfigurationError 받는 팀 키가 없거나 애플이 우리 자격을 거절했다 — 회차를 멈춘다
     * @throws ProviderUnavailable 애플이 답하지 않는다
     */
    String newSub(String transferSub, String clientId);
}
