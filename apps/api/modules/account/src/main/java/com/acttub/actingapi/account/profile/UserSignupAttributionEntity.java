package com.acttub.actingapi.account.profile;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * {@code user_signup_attributions}(V26·V28·V44) — 가입 유입 출처. 계정마다 한 줄이고 처음 온 값만 남는다. 출처·플랫폼·적은 쪽의
 * 값 목록은 컨트롤러와 가입 규칙의 상수가 거르고 DB CHECK 가 지킨다(Java enum 이 없어 문자열로 매핑한다).
 *
 * <p>넣기는 HQL {@code insert … on conflict (userId) do nothing}, 지우기는 HQL 이다({@code SignupAttributionRepository}).
 */
@Entity
@Table(name = "user_signup_attributions")
class UserSignupAttributionEntity {

    @Id
    @Column(nullable = false)
    private UUID userId;

    @Column(nullable = false)
    private String source;

    @Column(nullable = false)
    private String platform;

    @Column(nullable = false)
    private String channel;

    private String medium;

    private String campaign;

    private String adGroup;

    private String adCreative;

    private String content;

    private String term;

    private String subPublisher;

    @Column(nullable = false, insertable = false, updatable = false)
    private Instant recordedAt;

    @Column(nullable = false)
    private String recordedVia;

}
