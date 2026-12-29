package com.acttub.actingapi.account.consent.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.acttub.actingapi.account.consent.domain.ConsentDocument;
import com.acttub.actingapi.platform.web.OutputLanguage;
import com.acttub.actingapi.support.MutableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RecentConsentDocumentsTest {
    private static final Instant NOW = Instant.parse("2026-12-25T03:00:00Z");

    private final ConsentRepository repository = mock(ConsentRepository.class);
    private final MutableClock clock = new MutableClock(NOW);
    private final RecentConsentDocuments recent =
            new RecentConsentDocuments(repository, clock, Duration.ofSeconds(30));

    @Test
    @DisplayName("새로 나온 문서는 30초 안에 보이고, 그 사이에는 다시 읽지 않는다")
    void aNewVersionIsSeenWithinThirtySeconds() {
        List<ConsentDocument> old = List.of(terms("v1", "약관"));
        List<ConsentDocument> published = List.of(terms("v2", "약관"));
        when(repository.listLatestDocumentsWithoutBody()).thenReturn(old, published);

        assertThat(recent.withoutBody()).isEqualTo(old);
        clock.advance(Duration.ofSeconds(30).minusMillis(1));
        assertThat(recent.withoutBody()).isEqualTo(old);
        verify(repository).listLatestDocumentsWithoutBody();

        clock.advance(Duration.ofMillis(1));
        assertThat(recent.withoutBody()).isEqualTo(published);
        assertThat(recent.withoutBody()).isEqualTo(published);
        verify(repository, times(2)).listLatestDocumentsWithoutBody();
    }

    @Test
    @DisplayName("시계가 거꾸로 가면 기억한 목록을 쓰지 않고 다시 읽는다")
    void aClockThatWentBackReadsAgain() {
        List<ConsentDocument> old = List.of(terms("v1", "약관"));
        List<ConsentDocument> published = List.of(terms("v2", "약관"));
        when(repository.listLatestDocumentsWithoutBody()).thenReturn(old, published);
        assertThat(recent.withoutBody()).isEqualTo(old);

        clock.set(NOW.minus(Duration.ofHours(1)));

        assertThat(recent.withoutBody()).isEqualTo(published);
    }

    @Test
    @DisplayName("말이 다른 두 회원은 서로의 목록을 받지 않는다")
    void eachLanguageKeepsItsOwnList() {
        List<ConsentDocument> korean = List.of(terms("v1", "약관"));
        List<ConsentDocument> english = List.of(terms("v1", "Terms"));
        when(repository.listLatestDocumentsWithoutBody()).thenAnswer(call -> OutputLanguage.isKorean() ? korean : english);

        for (int round = 0; round < 2; round++) {
            OutputLanguage.runAs(Locale.KOREAN, () -> assertThat(recent.withoutBody()).isEqualTo(korean));
            OutputLanguage.runAs(Locale.ENGLISH, () -> assertThat(recent.withoutBody()).isEqualTo(english));
        }
        verify(repository, times(2)).listLatestDocumentsWithoutBody();
    }

    private static ConsentDocument terms(String version, String title) {
        return new ConsentDocument(UUID.randomUUID(), "terms", version, title, null, true, NOW);
    }
}
