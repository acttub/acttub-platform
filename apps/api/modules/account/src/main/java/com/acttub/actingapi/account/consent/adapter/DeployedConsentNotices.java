package com.acttub.actingapi.account.consent.adapter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.acttub.actingapi.account.consent.app.ConsentNoticeSource;
import com.acttub.actingapi.account.consent.domain.ConsentNotice;
import com.acttub.actingapi.platform.resource.AppResources;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 고지 문서를 배포에 든 파일에서 읽는다 — 동의 문서의 발행 정본과 같은 디렉토리
 * ({@code consent-docs/}, {@code CONSENT_DOCS_DIR} 로 바꿀 수 있다)다.
 *
 * <p>⚠ <b>파일 이름이 고정이다.</b> 배포 가드({@code deploy/consent-gate.sh})가 계측 키를 넣기 전에
 * 이 파일에 수탁사 고지가 있는지 본다. 이름을 바꾸면 가드도 함께 고쳐야 한다.
 *
 * <p>켜질 때 한 번 읽는다. 파일이 없으면 서버가 뜨지 않는다. 요청 중에는 jar 를 읽지 않는다({@link AppResources}).
 */
@Component
class DeployedConsentNotices implements ConsentNoticeSource {

    /** 개인정보 처리방침. 동의 문서 {@code privacy}(수집·이용 동의)와 다른 문서다. */
    static final String PRIVACY_POLICY_FILE = "privacy_policy.md";

    private final List<ConsentNotice> notices;

    DeployedConsentNotices(@Value("${CONSENT_DOCS_DIR:}") String configuredDir) {
        this.notices = List.of(new ConsentNotice("privacy_policy", "개인정보 처리방침", read(configuredDir, PRIVACY_POLICY_FILE)));
    }

    @Override
    public List<ConsentNotice> notices() {
        return notices;
    }

    private static String read(String configuredDir, String name) {
        if (configuredDir == null || configuredDir.isBlank()) {
            return AppResources.text("/consent-docs/" + name);
        }
        try {
            return Files.readString(Path.of(configuredDir).resolve(name));
        } catch (IOException missing) {
            throw new UncheckedIOException("consent notice is missing: " + name, missing);
        }
    }
}
