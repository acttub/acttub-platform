package com.acttub.actingapi.notification.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.profile.app.ProfileService;
import com.acttub.actingapi.notification.push.app.PushTarget;
import com.acttub.actingapi.notification.push.app.PushTokenRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 토큰의 생애 전체 — 등록(upsert)·소유자 교체·세션 주인 조회·해제, 그리고 탈퇴 시 파기.
 *
 * <p>탈퇴 검사가 여기 있는 이유: 파기는 {@code profile} 의 트랜잭션 안에서 일어나지만,
 * 그것이 지키는 약속("탈퇴했는데 알림이 오는 계정은 없다")의 주어는 푸시다.
 */
@SpringBootTest(properties = "JWT_SECRET=test-secret")
class PushTokenLifecycleIT {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PushTokenRepository tokens;

    @Autowired
    ProfileService profiles;

    @Test
    void registerIsIdempotentAndRebindsTheDeviceToItsLatestUser() {
        UUID first = insertUser("push-first@example.com");
        UUID second = insertUser("push-second@example.com");
        String token = "ExponentPushToken[lifecycle]";

        tokens.register(first, token, "ios", "0.1.2");
        UUID id = tokenId(token);
        tokens.register(first, token, "ios", "0.1.2");
        assertThat(countTokens(first)).isEqualTo(1);
        assertThat(tokenId(token)).isEqualTo(id);

        // 같은 폰에 다른 계정이 로그인하면 단말의 주인이 바뀐다.
        tokens.register(second, token, "android", "0.1.2");
        assertThat(countTokens(first)).isZero();
        assertThat(countTokens(second)).isEqualTo(1);
        assertThat(tokenId(token)).isEqualTo(id);
        assertThat(jdbc.queryForMap(
                "SELECT user_id,platform FROM push_tokens WHERE token=?", token))
                .containsEntry("user_id", second)
                .containsEntry("platform", "android");

        // 삭제는 주인을 따지지 않는다 — 토큰을 갖고 있다는 것이 본인 확인이다. 없어도 조용히 지나간다.
        tokens.unregister(token);
        tokens.unregister(token);
        assertThat(countTokens(second)).isZero();
    }

    @Test
    void onlyTheLatestTwentyTokensOfAMemberAreKept() {
        UUID owner = insertUser("push-many@example.com");
        UUID bystander = insertUser("push-many-bystander@example.com");
        tokens.register(bystander, "ExponentPushToken[many-bystander]", "ios", "0.1.2");
        for (int i = 1; i <= 20; i++) {
            tokens.register(owner, "ExponentPushToken[many-" + i + "]", "ios", "0.1.2");
        }
        // 가장 먼저 맡긴 토큰도 다시 맡기면 최근 것이 된다.
        tokens.register(owner, "ExponentPushToken[many-1]", "ios", "0.1.2");
        tokens.register(owner, "ExponentPushToken[many-21]", "ios", "0.1.2");

        assertThat(jdbc.queryForList("SELECT token FROM push_tokens WHERE user_id=?", String.class, owner))
                .hasSize(20)
                .contains("ExponentPushToken[many-1]", "ExponentPushToken[many-21]")
                .doesNotContain("ExponentPushToken[many-2]");
        assertThat(countTokens(bystander)).isEqualTo(1);
    }

    @Test
    void sessionOwnerLookupFindsEveryDeviceOfTheOwnerOnly() {
        UUID owner = insertUser("push-owner@example.com");
        UUID bystander = insertUser("push-bystander@example.com");
        tokens.register(owner, "ExponentPushToken[owner-phone]", "ios", "0.1.2");
        tokens.register(owner, "ExponentPushToken[owner-tablet]", "android", "0.1.2");
        tokens.register(bystander, "ExponentPushToken[bystander]", "ios", "0.1.2");
        UUID sessionId = insertPracticeSession(owner);

        List<String> found = tokens.analysisDoneTargets(sessionId).stream()
                .map(PushTarget::token)
                .toList();

        assertThat(found).containsExactly(
                "ExponentPushToken[owner-phone]", "ExponentPushToken[owner-tablet]");
        assertThat(tokens.analysisDoneTargets(UUID.randomUUID())).isEmpty();

        // 주인이 분석 완료 알림을 꺼 두었으면 보낼 곳이 없다. 토큰은 남는다(챌린지 알림은 켜져 있다).
        jdbc.update("INSERT INTO user_profiles(user_id,notify_analysis_done) VALUES (?,false)", owner);
        assertThat(tokens.analysisDoneTargets(sessionId)).isEmpty();
        assertThat(countTokens(owner)).isEqualTo(2);
    }

    @Test
    void inviteRewardLookupFindsEveryDeviceOfTheUserAndFollowsTheAnalysisToggle() {
        UUID owner = insertUser("push-invite-owner@example.com");
        UUID bystander = insertUser("push-invite-bystander@example.com");
        tokens.register(owner, "ExponentPushToken[invite-phone]", "ios", "1.1.0");
        tokens.register(owner, "ExponentPushToken[invite-tablet]", "android", "1.1.0");
        tokens.register(bystander, "ExponentPushToken[invite-bystander]", "ios", "1.1.0");

        assertThat(tokens.inviteRewardTargets(owner)).extracting(PushTarget::token)
                .containsExactly("ExponentPushToken[invite-phone]", "ExponentPushToken[invite-tablet]");
        assertThat(tokens.inviteRewardTargets(UUID.randomUUID())).isEmpty();

        // 새 토글을 만들지 않고 분석 완료 토글을 같이 따른다(SOMA-865).
        jdbc.update("INSERT INTO user_profiles(user_id,notify_analysis_done) VALUES (?,false)", owner);
        assertThat(tokens.inviteRewardTargets(owner)).isEmpty();
    }

    @Test
    void deactivationDestroysEveryPushToken() {
        UUID user = insertUser("push-deactivate@example.com");
        tokens.register(user, "ExponentPushToken[to-destroy]", "ios", "0.1.2");

        profiles.withdraw(user);

        assertThat(countTokens(user)).isZero();
    }

    private UUID insertUser(String email) {
        return jdbc.queryForObject("""
                INSERT INTO users (email, nickname, status)
                VALUES (?, 'push-테스트', 'active')
                RETURNING id
                """, UUID.class, email);
    }

    private UUID insertPracticeSession(UUID userId) {
        UUID video = jdbc.queryForObject("""
                INSERT INTO videos (id, user_id, object_key, content_type, byte_size, duration_ms)
                VALUES (gen_random_uuid(), ?, 'push-it/' || gen_random_uuid(), 'video/mp4', 1024, 1000)
                RETURNING id
                """, UUID.class, userId);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO practices
                    (id, user_id, video_id, root_id, ordinal, stage, experience_version, blockage_kind, sub_branch, created_at)
                VALUES (?, ?, ?, ?, 1, 'analyzing', 'three_layers_v1', '그 외', '그 외', now() - interval '10 seconds')
                """, id, userId, video, id);
        return id;
    }

    private int countTokens(UUID userId) {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM push_tokens WHERE user_id = ?", Integer.class, userId);
        return count == null ? 0 : count;
    }

    private UUID tokenId(String token) {
        return jdbc.queryForObject(
                "SELECT id FROM push_tokens WHERE token = ?", UUID.class, token);
    }
}
