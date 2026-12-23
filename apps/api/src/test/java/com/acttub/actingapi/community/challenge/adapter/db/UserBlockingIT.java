package com.acttub.actingapi.community.challenge.adapter.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.acttub.actingapi.community.challenge.app.ReactionRepository;
import com.acttub.actingapi.community.challenge.app.UserBlocking;
import com.acttub.actingapi.community.challenge.app.UserBlocking.Counterpart;
import com.acttub.actingapi.platform.web.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 사람 차단의 한 길({@code UserBlocking})을 고정한다. 챌린지({@code PUT /v2/me/blocks/{id}})와 게시판({@code POST
 * /v2/community/blocks})이 함께 쓰므로 상대를 가리는 두 방식을 모두 본다. HTTP 응답은 {@code ChallengeReactionIT} 와
 * {@code CommunityErrorContractIT} 가 본다. 여기서는 행에 적히는 값, 탈퇴한 계정, 차단과 좋아요가 겹칠 때, 나가는 문장을 본다.
 * 차단 목록 읽기는 {@code ReactionRepository#blocks} 에 있다.
 */
@ChallengeStoreTest
class UserBlockingIT {

    @Autowired
    ChallengeStoreFixture db;

    @Autowired
    UserBlocking blocking;

    @Autowired
    ReactionRepository reactions;

    private final Instant now = Instant.parse("2026-11-25T03:00:00Z");
    private UUID author;
    private UUID viewer;
    private UUID entry;

    @BeforeEach
    void setUp() {
        db.reset();
        author = db.member("작성자");
        viewer = db.member("보는 사람");
        UUID challenge = db.challenge(now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(6)));
        entry = db.entry(challenge, author, now.minus(Duration.ofHours(1)));
    }

    @ParameterizedTest
    @EnumSource(Counterpart.class)
    @DisplayName("block: 차단 행 하나. 다시 걸어도 그대로이고 풀면 지운다. 없는 상대는 404 다. 푸는 것은 상대를 따지지 않는다")
    void blockIsOneRow(Counterpart counterpart) {
        blocking.block(viewer, author, counterpart, now);
        UUID first = db.jdbc.queryForObject("SELECT id FROM user_blocks", UUID.class);
        assertThat(db.jdbc.queryForMap("SELECT blocker_id,blocked_id FROM user_blocks"))
                .containsEntry("blocker_id", viewer).containsEntry("blocked_id", author);
        assertThat(db.instant("SELECT created_at FROM user_blocks")).isEqualTo(now);

        blocking.block(viewer, author, counterpart, now.plusSeconds(1));
        assertThat(db.jdbc.queryForList("SELECT id FROM user_blocks", UUID.class)).containsExactly(first);
        blocking.block(author, viewer, counterpart, now);
        assertThat(db.count("user_blocks")).as("방향마다 한 행").isEqualTo(2);

        blocking.unblock(viewer, author);
        blocking.unblock(viewer, author);
        assertThat(db.jdbc.queryForList("SELECT blocker_id FROM user_blocks", UUID.class)).containsExactly(author);

        UUID missing = UUID.randomUUID();
        assertRefused(() -> blocking.block(viewer, missing, counterpart, now), 404, "user_not_found");
        blocking.unblock(viewer, missing);
        assertThat(db.count("user_blocks")).isEqualTo(1);
    }

    @Test
    @DisplayName("탈퇴한 상대: 챌린지의 차단은 404 이고 행이 없다. 게시판의 차단은 행을 넣는다. 푸는 것은 어느 쪽이든 된다")
    void aWithdrawnCounterpartIsBlockedOnlyFromTheBoard() {
        db.jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", author);

        assertRefused(() -> blocking.block(viewer, author, Counterpart.ACTIVE_ONLY, now), 404, "user_not_found");
        assertThat(db.count("user_blocks")).isZero();

        blocking.block(viewer, author, Counterpart.WITHDRAWN_TOO, now);
        assertThat(db.jdbc.queryForList("SELECT blocked_id FROM user_blocks WHERE blocker_id=?", UUID.class, viewer))
                .containsExactly(author);

        blocking.unblock(viewer, author);
        assertThat(db.count("user_blocks")).isZero();
    }

    @ParameterizedTest
    @EnumSource(Counterpart.class)
    @DisplayName("거는 사람이 활성이 아니면 걸기도 풀기도 403 account_deactivated 이고 행이 그대로다 — 탈퇴가 지운 차단이 되살아나지 않는다")
    void aClosedAccountCanNeitherBlockNorUnblock(Counterpart counterpart) {
        db.jdbc.update("UPDATE users SET status='deactivated' WHERE id=?", viewer);

        assertRefused(() -> blocking.block(viewer, author, counterpart, now), 403, "account_deactivated");
        assertRefused(() -> blocking.unblock(viewer, author), 403, "account_deactivated");
        assertThat(db.count("user_blocks")).isZero();
    }

    @Test
    @DisplayName("blockedEitherWay: 어느 쪽이 걸었든 참이고, 풀면 거짓이다")
    void blockedEitherWaySeesBothDirections() {
        assertThat(blocking.blockedEitherWay(viewer, author)).isFalse();

        blocking.block(author, viewer, Counterpart.ACTIVE_ONLY, now);
        assertThat(blocking.blockedEitherWay(viewer, author)).isTrue();
        assertThat(blocking.blockedEitherWay(author, viewer)).isTrue();

        blocking.unblock(author, viewer);
        assertThat(blocking.blockedEitherWay(viewer, author)).isFalse();
    }

    @ParameterizedTest
    @EnumSource(Counterpart.class)
    @DisplayName("작성자의 차단이 먼저 잡으면 그 사람의 좋아요는 사람 행에서 기다렸다가 404 entry_not_found 를 받는다 — 좋아요가 남지 않는다")
    void aLikeBehindABlockIsRefused(Counterpart counterpart) throws Exception {
        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> blockingCall = pool.submit(() -> db.inTransaction(() -> {
                blocking.block(author, viewer, counterpart, now);
                blocked.countDown();
                ChallengeStoreFixture.await(release);
            }));
            ChallengeStoreFixture.await(blocked);
            Future<Object> liking = pool.submit(() -> {
                try {
                    return reactions.like(viewer, entry, true, now);
                } catch (ApiException refused) {
                    return refused;
                }
            });
            db.awaitWaiting("from users");
            release.countDown();
            blockingCall.get(20, TimeUnit.SECONDS);

            assertThat(liking.get(20, TimeUnit.SECONDS)).isInstanceOfSatisfying(ApiException.class, refused -> {
                assertThat(refused.status()).isEqualTo(404);
                assertThat(refused.getMessage()).isEqualTo("entry_not_found");
            });
        } finally {
            pool.shutdownNow();
        }
        assertThat(db.count("entry_likes")).isZero();
        assertThat(db.count("notifications")).isZero();
    }

    @Test
    @DisplayName("나가는 문장: 두 사람 행을 잠근 뒤 넣거나 지운다. 활성 회원만 받는 차단은 상대가 활성인지 한 번 더 본다")
    void statements() {
        assertThat(db.statementsOf(() -> blocking.block(viewer, author, Counterpart.ACTIVE_ONLY, now))).containsExactly(
                "select users for update", "select users for update", "select users for update", "insert user_blocks on conflict");
        assertThat(db.statementsOf(() -> blocking.block(viewer, author, Counterpart.WITHDRAWN_TOO, now))).containsExactly(
                "select users for update", "select users for update", "insert user_blocks on conflict");
        assertThat(db.statementsOf(() -> blocking.unblock(viewer, author))).containsExactly(
                "select users for update", "select users for update", "delete user_blocks");
    }

    private static void assertRefused(Runnable call, int status, String detail) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApiException.class, refused -> {
            assertThat(refused.status()).isEqualTo(status);
            assertThat(refused.getMessage()).isEqualTo(detail);
        });
    }
}
