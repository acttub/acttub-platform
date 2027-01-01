package com.acttub.actingapi.account.consent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.AgeConfirmation;
import com.acttub.actingapi.account.auth.JwtService;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.CurrentUserService;
import com.acttub.actingapi.platform.security.FixedWindowRateLimiter;
import com.acttub.actingapi.platform.security.ProfileGate;
import com.acttub.actingapi.platform.web.ApiException;
import com.acttub.actingapi.support.AccountFixtures;
import com.acttub.actingapi.support.SqlRecorder;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 보호 기능의 요청마다 회원 게이트가 DB 에 얼마나 다녀오는지와, 줄인 뒤에도 막을 것을 막는지를 실제 PostgreSQL 에서 고정한다.
 * 문서 목록을 기억하는 시간은 테스트 설정이 꺼 두므로 여기서 운영과 같은 30초로 게이트를 따로 세운다.
 */
@SpringBootTest(properties = {
    "JWT_SECRET=test-secret",
    SqlRecorder.PROPERTY
})
class MemberGateReadsIT {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtService jwt;

    @Autowired
    CurrentUserService currentUsers;

    @Autowired
    ConsentDocumentJpaRepository repository;

    @Autowired
    UserConsentJpaRepository decisions;

    @Autowired
    AgeConfirmation ages;

    @Autowired
    ProfileGate profiles;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    MeterRegistry meters;

    private AccessGate gate;
    private UUID member;

    @BeforeEach
    void setUp() {
        jdbc.execute("TRUNCATE TABLE users,consent_documents RESTART IDENTITY CASCADE");
        document("terms", "v1", true);
        document("privacy", "v1", true);
        member = member();
        AccountFixtures.passGate(jdbc, member);
        Clock clock = Clock.systemUTC();
        ConsentService consents = new ConsentService(
                repository, decisions, ages,
                new RecentConsentDocuments(repository, clock, Duration.ofSeconds(30)),
                mock(DeployedConsentNotices.class), clock, mock(DeployedReconsentSchedule.class));
        gate = new AccessGate(currentUsers, new FixedWindowRateLimiter(() -> 1L), consents, profiles, transactions);
        gate.gatedUser(request(member));
    }

    @Test
    @DisplayName("통과하는 회원의 요청 하나는 문장 셋(계정, 내 동의, 프로필)을 연결 두 번으로 읽는다")
    void aPassingRequestReadsThreeStatementsOverTwoConnections() {
        MockHttpServletRequest request = request(member);
        SqlRecorder.STATEMENTS.get().clear();
        long borrowed = borrowed();

        gate.gatedUser(request);
        gate.gatedUser(request);

        assertThat(SqlRecorder.STATEMENTS.get()).hasSize(3);
        assertThat(borrowed() - borrowed).isEqualTo(2);
    }

    @Test
    @DisplayName("동의를 거두거나 탈퇴하면 바로 다음 요청부터 막는다. 기억하는 것은 문서 목록뿐이다")
    void aRefusalOrAClosedAccountBitesOnTheNextRequest() {
        jdbc.update("""
                INSERT INTO user_consents(id,user_id,document_id,action,occurred_at)
                SELECT gen_random_uuid(),?,id,'declined',now() + interval '1 second' FROM consent_documents WHERE type='privacy'
                """, member);
        assertThatThrownBy(() -> gate.gatedUser(request(member))).hasMessage("consent_required");

        jdbc.update("UPDATE users SET status='deactivated',deactivated_at=now() WHERE id=?", member);
        assertThatThrownBy(() -> gate.gatedUser(request(member))).hasMessage("account_deactivated");
    }

    @Test
    @DisplayName("동의를 먼저 보고 그다음 프로필을 본다. 프로필이 없거나 한 항목이라도 비면 막는다")
    void consentComesBeforeTheProfile() {
        UUID fresh = member();
        assertThatThrownBy(() -> gate.gatedUser(request(fresh)))
                .isInstanceOfSatisfying(ApiException.class, blocked -> {
                    assertThat(blocked).hasMessage("consent_required");
                    assertThat((List<?>) blocked.extras().get("pending_consents")).hasSize(2);
                });

        AccountFixtures.grantAllConsents(jdbc, fresh);
        assertThatThrownBy(() -> gate.gatedUser(request(fresh))).hasMessage("profile_required");

        AccountFixtures.completeProfile(jdbc, fresh);
        gate.gatedUser(request(fresh));
        for (String column : List.of("name", "gender", "birth_date", "experience", "goal")) {
            jdbc.update("UPDATE user_profiles SET " + column + "=NULL WHERE user_id=?", fresh);
            assertThatThrownBy(() -> gate.gatedUser(request(fresh))).as(column).hasMessage("profile_required");
            jdbc.update("DELETE FROM user_profiles WHERE user_id=?", fresh);
            AccountFixtures.completeProfile(jdbc, fresh);
        }
        jdbc.update("DELETE FROM user_profile_directions WHERE user_id=?", fresh);
        assertThatThrownBy(() -> gate.gatedUser(request(fresh))).as("directions").hasMessage("profile_required");
    }

    private long borrowed() {
        return meters.get("hikaricp.connections.acquire").timer().count();
    }

    private MockHttpServletRequest request(UUID user) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v2/practices");
        request.addHeader("Authorization", "Bearer " + jwt.issueAccessToken(user).value());
        return request;
    }

    private UUID member() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,status) VALUES (?,'active')", id);
        return id;
    }

    private void document(String type, String version, boolean required) {
        jdbc.update("""
                INSERT INTO consent_documents(id,type,version,title,body,required,published_at)
                VALUES (?,?,?,'제목','본문',?,now() - interval '60 days')
                """, UUID.randomUUID(), type, version, required);
    }
}
