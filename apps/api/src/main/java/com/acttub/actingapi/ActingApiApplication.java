package com.acttub.actingapi;

import com.acttub.actingapi.platform.observability.CarrierPinLog;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.persistence.autoconfigure.EntityScan;

/**
 * {@code @EntityScan}은 Schema Entity가 어디 사는지를 선언으로 고정한다. 이 매핑은
 * {@code ddl-auto: validate}의 스키마 대조와 런타임 영속화에 함께 쓰이므로,
 * 위치가 흐려지면 검증과 읽기·쓰기 양쪽의 대상이 흐려진다.
 *
 * <p><b>주의 — 이 애노테이션은 스캔 범위를 넓히는 게 아니라 좁힌다.</b> 관례 스캔은
 * {@code com.acttub.actingapi} 전체를 본다. 여기 적힌 패키지 밖에 엔티티를 두면 조용히 검증에서
 * 빠지므로, {@code ClasspathScanIT}가 클래스 파일의 {@code @Entity}와 JPA 가 관리하는 엔티티를 견주어 그 침묵을 빨간불로 바꾼다.
 *
 * <p>도메인별 재편(SOMA-397)으로 각 도메인이 자기 {@code <도메인>/schema} 를 갖는다. 어느
 * 도메인의 것도 아닌 것 — 여러 도메인이 함께 쓰는 어휘, {@code PgEnum} 배관 — 은 {@code platform/schema} 에 남는다.
 * 도메인을 가로지르는 원장(작업 장부, 옛 원장, 정리 장부)은 주인인 {@code operation/schema} 에 있다.
 * <b>여기에 한 줄을 더하는 것을 잊으면 그 테이블만 검증에서 빠진다</b> — 개수 검사가 그것을 잡는다.
 */
@SpringBootApplication
@EntityScan({
    "com.acttub.actingapi.platform.schema",
    "com.acttub.actingapi.coaching.analysis.schema",
    "com.acttub.actingapi.coaching.practice.schema",
    "com.acttub.actingapi.community.community.schema",
    "com.acttub.actingapi.coaching.report.schema",
    "com.acttub.actingapi.coaching.coach.schema",
    "com.acttub.actingapi.library.video.schema",
    "com.acttub.actingapi.account.auth.schema",
    "com.acttub.actingapi.account.consent.schema",
    "com.acttub.actingapi.coaching.memory.schema",
    "com.acttub.actingapi.notification.push.schema",
    "com.acttub.actingapi.account.profile.schema",
    "com.acttub.actingapi.account.portfolio.schema",
    "com.acttub.actingapi.account.transfer.schema",
    "com.acttub.actingapi.content.support.schema",
    "com.acttub.actingapi.content.audition.schema",
    "com.acttub.actingapi.content.appversion.schema",
    "com.acttub.actingapi.content.blog.schema",
    "com.acttub.actingapi.billing.billing.schema",
    "com.acttub.actingapi.content.poster.schema",
    "com.acttub.actingapi.reading.reading.schema",
    "com.acttub.actingapi.community.challenge.schema",
    "com.acttub.actingapi.content.ads.schema",
    "com.acttub.actingapi.coaching.feedback.schema",
    "com.acttub.actingapi.billing.invite.schema",
    "com.acttub.actingapi.community.message.schema",
    "com.acttub.actingapi.operation.schema"
})
public class ActingApiApplication {

    public static void main(String[] args) {
        new SpringApplicationBuilder(ActingApiApplication.class)
                .initializers(context -> CarrierPinLog.start())
                .run(args);
    }
}
