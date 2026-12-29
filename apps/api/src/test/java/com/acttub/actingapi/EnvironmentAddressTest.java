package com.acttub.actingapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.acttub.actingapi.support.MainSources;
import org.junit.jupiter.api.Test;

/**
 * 코드가 자기 주소를 보고 dev 에서만 다르게 움직이지 않는다. 그러면 dev 에서 확인한 것이 운영과 다른 코드가 된다. 배포 워크플로의
 * 환경별 값은 {@code deploy/env-parity.sh}가 따로 막는다.
 */
class EnvironmentAddressTest {

    /** 고칠 때까지 남겨 둔 파일과 까닭. 새로 더하지 않는다. */
    private static final Map<String, String> LEFT = Map.of(
            "billing/billing/adapter/BillingCoachPro.java", "dev 에서만 Pro 를 켜는 스위치. 만료 2027-01-31",
            "reading/reading/adapter/ReadingVoiceConfiguration.java", "리딩 녹음 코칭을 dev 에서만 켜는 스위치. 보류한 기능이라 켤지 정할 때 함께 없앤다. 만료 2027-01-31");

    @Test
    void mainCodeDoesNotNameTheDevAddress() throws Exception {
        Set<String> found = new TreeSet<>();
        for (Map.Entry<String, Path> file : MainSources.appFiles().entrySet()) {
            if (Files.readString(file.getValue()).contains("https://dev.acttub.com")) {
                found.add(file.getKey());
            }
        }

        assertThat(found)
                .as("주소로 가르지 말고 dev 와 운영이 같은 값을 쓴다. 꼭 나눠야 하면 두 환경이 모두 적는 설정값으로 받는다")
                .isSubsetOf(LEFT.keySet());
    }
}
