package com.acttub.actingapi.account.auth.app;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.domain.RefreshToken;
import com.acttub.actingapi.platform.security.AuthenticatedUser;

/**
 * auth 가 저장소에 요구하는 것 — 계정·신원·refresh 토큰.
 *
 * <p>없음을 {@code null} 로 알린다(ADR-018). 이 포트에서 갈래가 가장 많은 연산은
 * {@link #rotate} 인데, 그것은 실패의 종류를 {@link Rotation} 으로 <b>돌려주지</b> 예외로
 * 던지지 않는다 — 재사용 탐지는 "실패"가 아니라 그 계정의 토큰을 전부 끊어야 하는 사건이라,
 * 부르는 쪽이 두 갈래를 모두 다뤄야 한다.
 *
 * <p>교환 타입 {@link AuthenticatedUser} 가 배관({@code platform/security})의 것인 이유는
 * 7단계에 있다 — 요청 주체를 받는 여덟 도메인이 전부 {@code auth} 를 import 하지 않게 하려면
 * 그 타입이 auth 밖에 있어야 한다(ADR-017).
 */
public interface AuthRepository {

    AuthenticatedUser find(UUID id);

    /** @param email {@code EmailAddress#normalize} 를 지난 값. 저장된 이메일도 같은 꼴이라 글자 그대로 찾는다 */
    AuthenticatedUser findByEmail(String email);

    AuthenticatedUser findByIdentity(String provider, String providerUid);

    /**
     * 애플 팀 이전(SOMA-1245) 뒤의 로그인. 보내는 팀이 받아 둔 이전용 ID 로 아직 옮기지 않은 애플 신원을 찾아 제공자 ID 를
     * 받는 팀의 sub 로 바꾸고 그 계정을 돌려준다. 그런 신원이 없으면 {@code null} 이고 아무것도 바꾸지 않는다.
     */
    AuthenticatedUser adoptTransferredAppleIdentity(String transferSub, String newSub, Instant now);

    /**
     * 계정·신원·동의 결정을 <b>한 트랜잭션에서</b> 만든다 — 가입 제출이 통과한 순간이다.
     *
     * <p>셋이 함께여야 한다. 계정만 생기고 동의가 빠지면 "동의 없이 개인정보를 갖고 있는" 계정이
     * 남는다. 웹 가입에 광고 표시 값이 있으면 그 출처도 같은 트랜잭션에서 남긴다.
     *
     * @throws org.springframework.dao.DataIntegrityViolationException 같은 신원이나 같은 이메일의
     *         계정이 그 사이 생겼을 때. 어느 쪽인지는 부르는 쪽이 다시 조회해 가른다
     */
    AuthenticatedUser createAccount(NewAccount account, Instant now);

    /**
     * 웹 게스트 — 보통의 {@code users} 행과 {@code provider=guest} 신원 하나. 이메일도 프로필도 없다.
     *
     * @param guestUid 서버가 만든 추측할 수 없는 난수
     */
    AuthenticatedUser createGuest(String guestUid);

    /**
     * 이 계정에 붙어 있는 제공자 이름들, 최근에 로그인한 것 먼저. 이메일 겹침 안내("이 이메일은 OO로 가입돼
     * 있어요")가 첫 번째를 쓴다.
     */
    List<String> providersOf(UUID userId);

    /** 그 신원으로 로그인했다 — {@link #providersOf} 의 순서를 정하는 시각을 남긴다. */
    void markIdentityUsed(String provider, String providerUid, Instant now);

    /**
     * 제공자가 준 검증된 이메일로 {@code users.email} 을 맞춘다. 다른 계정이 이미 쓰는 주소거나 탈퇴한
     * 계정이면 그대로 둔다 — 오류가 아니다.
     */
    void updateEmailIfFree(UUID userId, String email);

    /**
     * 이미 있는 계정에 신원을 붙인다.
     *
     * @param providerTokenEncrypted {@link NewAccount} 의 것과 같다
     * @throws IdentityAlreadyLinkedError 그 신원이 다른 계정에 물려 있을 때
     * @throws com.acttub.actingapi.platform.web.ApiException 403 {@code account_deactivated} — 그 사이 탈퇴했을 때
     */
    void linkIdentity(UUID userId, String provider, String providerUid, String providerTokenEncrypted);

    /** 애플·네이버 신원인데 연결을 끊는 데 쓸 토큰이 아직 없는가. 다른 제공자는 언제나 {@code false}. */
    boolean lacksProviderToken(String provider, String providerUid);

    /** 그 신원의 토큰 암호문을 새 값으로 바꾼다. 애플·네이버 말고는 아무 일도 하지 않는다. */
    void storeProviderToken(String provider, String providerUid, String providerTokenEncrypted);

    /**
     * 제공자 쪽에서 연결이 끊긴 신원 행을 지운다. 계정과 다른 신원은 그대로다. 모르는 신원이면 아무
     * 일도 없다.
     */
    void removeIdentity(String provider, String providerUid);

    void issueRefresh(UUID userId, String tokenHash, Instant expiresAt, String device, Instant issuedAt);

    /** 없으면 {@code null}. */
    RefreshToken getRefresh(String tokenHash);

    /**
     * 옛 토큰을 새 토큰으로 회전한다. 판정과 교체가 한 트랜잭션·한 잠금 안에서 나야
     * 두 요청이 같은 토큰을 함께 회전시키지 못한다.
     *
     * <p>이미 바뀐 토큰이 다시 왔는데 그 다음 토큰이 한 번도 안 쓰였으면, 응답을 받지 못한 앱으로 보고 다음 토큰을 버린 뒤
     * 새로 준다. 다음 토큰이 이미 쓰였거나 버린 토큰이 왔으면, 그 세션이 살아 있을 때만 {@link Rotation#reused} 다.
     */
    Rotation rotate(
            String oldHash,
            String newHash,
            Instant expiresAt,
            String device,
            Instant now);

    /**
     * 토큰 하나를 폐기한다. 이미 새 토큰으로 바뀐 토큰이면 지금 살아 있는 뒤 토큰을 폐기한다 — 액세스 토큰이 만료된 채
     * 로그아웃하면 앱이 갱신한 뒤 바뀌기 전 토큰을 실어 다시 보낸다.
     *
     * @return 폐기한 것이 있는가
     */
    boolean revoke(String tokenHash, Instant now);

    /**
     * 회전의 결과.
     *
     * @param id 새로 발급된 토큰의 식별자. 회전하지 못했으면 {@code null}
     * @param reused 두 곳이 같은 세션을 쥐고 있는가 — 그때 그 계정의 살아 있는 토큰은 전부 끊기고 푸시 토큰도 지워진다
     */
    record Rotation(UUID id, boolean reused) {
    }
}
