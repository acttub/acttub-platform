package com.acttub.actingapi.account.profile.app;

import java.util.UUID;

import com.acttub.actingapi.account.auth.app.PendingConsentDocuments;
import com.acttub.actingapi.account.profile.domain.AirbridgeDevice;
import com.acttub.actingapi.account.profile.domain.DiscoveryAnswer;
import com.acttub.actingapi.account.profile.domain.SignupAttribution;
import com.acttub.actingapi.integration.airbridge.AirbridgeAttributionClient;
import com.acttub.actingapi.platform.text.InputCharset;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** 가입한 회원이 어디서 왔는지를 적는 규칙. 값의 모양은 요청을 받는 자리(web)가 따진다. */
@Service
public class SignupAttributionService {

    private final SignupAttributionRepository attributions;
    private final ProfileService accounts;
    private final AirbridgeAttributionClient airbridge;
    private final PendingConsentDocuments consents;
    private final String airbridgeDeviceMinPrivacyVersion;

    public SignupAttributionService(
            SignupAttributionRepository attributions,
            ProfileService accounts,
            AirbridgeAttributionClient airbridge,
            PendingConsentDocuments consents,
            @Value("${AIRBRIDGE_DEVICE_MIN_PRIVACY_VERSION:v9}") String airbridgeDeviceMinPrivacyVersion) {
        this.attributions = attributions;
        this.accounts = accounts;
        this.airbridge = airbridge;
        this.consents = consents;
        this.airbridgeDeviceMinPrivacyVersion = airbridgeDeviceMinPrivacyVersion;
    }

    /**
     * 가입 계정의 유입 광고를 적는다(SOMA-588). 처음 온 값만 남고 다시 와도 204 다 — 앱이 재시도해도 안전하다.
     * 적을 수 없는 계정(없음·탈퇴)은 다른 회원 자료 쓰기와 같이 거절한다.
     */
    public void recordSignupAttribution(UUID userId, SignupAttribution attribution, String recordedVia) {
        if (!attributions.recordSignupAttribution(userId, attribution, recordedVia)) {
            throw accounts.refused(userId);
        }
    }

    /**
     * 앱이 SDK 콜백으로 귀속을 못 보낼 때를 대비해 Airbridge 기기 ID 를 잠깐 둔다(SOMA-643). 서버가 Airbridge 에서 귀속을
     * 가져오는 기능이 꺼져 있으면(API 토큰 없음) 기기 ID 를 받아 두지 않고 204 로 끝낸다. 적을 수 없는 계정은 거절한다.
     */
    public void recordAirbridgeDevice(UUID userId, String platform, String deviceUuid) {
        if (!airbridge.enabled() || !deviceConsentPublished()) {
            return;
        }
        if (!attributions.recordAirbridgeDevice(userId, platform, deviceUuid)) {
            throw accounts.refused(userId);
        }
    }

    /**
     * 기기 ID 를 받는다는 내용이 담긴 개인정보 수집·이용 동의 판이 현재 판인가. 현재 판은 동의 기능이 정한 것(종류별 가장 최근
     * 공개)을 그대로 쓴다. 이 판이 공개되기 전에는 게이트를 통과한 회원도 그 내용에 동의한 적이 없다.
     */
    private boolean deviceConsentPublished() {
        String version = consents.currentVersionOf("privacy");
        return version != null && AirbridgeDevice.privacyVersionAtLeast(version, airbridgeDeviceMinPrivacyVersion);
    }

    /**
     * 가입 직후 답한 "처음 어디서 알게 됐어요?"를 적는다(SOMA-649). 처음 답만 남고 다시 와도 204 다.
     * 적을 수 없는 계정(없음·탈퇴)은 유입 광고 기록과 같이 거절한다.
     */
    public void recordDiscoveryAnswer(UUID userId, DiscoveryAnswer answer) {
        InputCharset.require(answer.otherText());
        if (!attributions.recordDiscoveryAnswer(userId, answer)) {
            throw accounts.refused(userId);
        }
    }
}
