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
 * <p>도메인 기능의 엔티티는 해당 기능 패키지로 등록한다. 여러 도메인이 쓰는 어휘와 {@code PgEnum}은
 * {@code platform/schema}에, 작업 장부·옛 원장·정리 장부는 {@code operation/schema}에 둔다.
 * 등록 순서는 유지하고 모듈이 바뀌는 곳을 띄워 둔다. 빠진 엔티티는 클래스 이름으로 대조한다.
 */
@SpringBootApplication
@EntityScan({
    "com.acttub.actingapi.platform.schema",

    "com.acttub.actingapi.coaching.analysis",
    "com.acttub.actingapi.coaching.practice",

    "com.acttub.actingapi.community.community",

    "com.acttub.actingapi.coaching.coach",

    "com.acttub.actingapi.library.video",

    "com.acttub.actingapi.account.auth",
    "com.acttub.actingapi.account.consent",

    "com.acttub.actingapi.coaching.memory",

    "com.acttub.actingapi.notification.push",

    "com.acttub.actingapi.account.profile",
    "com.acttub.actingapi.account.portfolio",
    "com.acttub.actingapi.account.transfer",

    "com.acttub.actingapi.content.support",
    "com.acttub.actingapi.content.audition",
    "com.acttub.actingapi.content.appversion",
    "com.acttub.actingapi.content.blog",

    "com.acttub.actingapi.billing.billing",

    "com.acttub.actingapi.content.poster",

    "com.acttub.actingapi.reading.reading",

    "com.acttub.actingapi.community.challenge",

    "com.acttub.actingapi.content.ads",

    "com.acttub.actingapi.coaching.feedback",

    "com.acttub.actingapi.billing.invite",

    "com.acttub.actingapi.community.message",

    "com.acttub.actingapi.operation.schema"
})
public class ActingApiApplication {

    public static void main(String[] args) {
        new SpringApplicationBuilder(ActingApiApplication.class)
                .initializers(context -> CarrierPinLog.start())
                .run(args);
    }
}
