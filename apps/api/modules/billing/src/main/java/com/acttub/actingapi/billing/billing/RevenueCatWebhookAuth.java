package com.acttub.actingapi.billing.billing;

import java.security.MessageDigest;

import com.acttub.actingapi.platform.web.Hashing;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * RevenueCat 웹훅의 Authorization 헤더 확인(SOMA-818 2단계). 대시보드에 넣은 값({@code REVENUECAT_WEBHOOK_AUTH})과 헤더 전체가
 * 같아야 한다. 길이가 새지 않게 양쪽을 SHA-256 으로 줄인 뒤 상수 시간으로 비교한다. 설정이 비어 있으면 모두 거부한다.
 */
@Component
class RevenueCatWebhookAuth {
    private final byte[] expected;

    RevenueCatWebhookAuth(@Value("${REVENUECAT_WEBHOOK_AUTH:}") String secret) {
        String value = secret == null ? "" : secret.strip();
        this.expected = value.isEmpty() ? null : Hashing.sha256(value);
    }

    public boolean accepts(String authorization) {
        if (expected == null || authorization == null || authorization.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(expected, Hashing.sha256(authorization.strip()));
    }
}
