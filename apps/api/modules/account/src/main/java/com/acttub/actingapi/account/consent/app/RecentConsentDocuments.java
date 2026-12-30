package com.acttub.actingapi.account.consent.app;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.acttub.actingapi.account.consent.domain.ConsentDocument;
import com.acttub.actingapi.account.consent.domain.ConsentLocale;
import com.acttub.actingapi.platform.web.OutputLanguage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 본문 없는 현재 판 목록을 말마다 잠깐 기억한다. 회원 게이트가 보호 요청마다 묻는데 답은 누가 물어도 같다.
 *
 * <p>문서는 서버가 뜰 때만 들어온다({@code ConsentDocumentPublisher}). 새 서버가 넣은 판을 먼저 떠 있던 서버는 이 시간만큼
 * 늦게 본다. 막는 시각은 여기 담지 않고 {@link ConsentService} 가 요청마다 계산한다. 회원의 결정과 계정 상태는 철회·탈퇴가
 * 바로 먹어야 하므로 기억하지 않는다.
 */
@Component
public class RecentConsentDocuments {

    private record Read(List<ConsentDocument> documents, Instant at) {
    }

    private final ConsentRepository consents;
    private final Clock clock;
    private final Duration keep;
    private final Map<String, Read> byLocale = new ConcurrentHashMap<>();

    /** @param keep 기억하는 시간. 테스트만 0 으로 끈다 — 테스트는 서버가 떠 있는 채로 문서를 갈아 끼운다 */
    public RecentConsentDocuments(
            ConsentRepository consents, Clock clock, @Value("${consent.recent-documents.keep:30s}") Duration keep) {
        this.consents = consents;
        this.clock = clock;
        this.keep = keep;
    }

    List<ConsentDocument> withoutBody() {
        String locale = ConsentLocale.of(OutputLanguage.current());
        Instant now = clock.instant();
        Read read = byLocale.get(locale);
        // 시계가 거꾸로 가면 읽은 시각이 앞날이 된다. 그때도 다시 읽어 기억이 keep 보다 오래 남지 않게 한다.
        if (read == null || now.isBefore(read.at()) || !now.isBefore(read.at().plus(keep))) {
            read = new Read(consents.listLatestDocumentsWithoutBody(), now);
            byLocale.put(locale, read);
        }
        return read.documents();
    }
}
