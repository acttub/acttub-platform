package com.acttub.actingapi.billing.billing;

import com.acttub.actingapi.billing.billing.StoreGateways.RevenueCatGateway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 앱 스토어 구독 결제(SOMA-818 2단계, RevenueCat) 조립. 비밀 키({@code REVENUECAT_SECRET_API_KEY})가 있으면 RevenueCat 조회가 열리고,
 * 없으면 닫혀 있다(503 {@code store_unavailable}).
 * 앱 화면 노출은 따로 {@code BILLING_APP_ENABLED} 가 정한다. 샌드박스 구매는 {@code BILLING_REVENUECAT_ALLOW_SANDBOX}(기본 false, dev 만 true)일 때만 Pro 를 연다.
 */
@Configuration(proxyBeanMethods = false)
class StoreBillingConfiguration {
    @Bean
    @ConditionalOnMissingBean(RevenueCatGateway.class)
    RevenueCatGateway revenueCatGateway(@Value("${REVENUECAT_SECRET_API_KEY:}") String secretKey) {
        return secretKey.isBlank() ? StoreGateways.revenueCatDisabled() : new RevenueCatGatewayImpl(secretKey.strip());
    }
}
