package com.acttub.actingapi.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import com.acttub.actingapi.integration.oidc.AppleTokenClient;
import com.acttub.actingapi.integration.oidc.KakaoUserClient;
import com.acttub.actingapi.integration.oidc.NaverTokenClient;
import com.acttub.actingapi.integration.revenuecat.RevenueCatCustomerClient;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.operation.AccountCleanupRepository.CleanupOperation;
import com.acttub.actingapi.platform.security.AccountSecrets;
import com.acttub.actingapi.support.FakeObjectStorage;
import com.acttub.actingapi.support.RecordingFailureReporter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 정리 장부의 객체 삭제. 장부와 저장소는 가짜다. */
class AccountCleanupObjectDeleteTest {
    static final Instant NOW = Instant.parse("2026-11-01T00:00:00Z");
    static final UUID OP = UUID.fromString("99999999-2222-4333-8444-555555555555");

    final AccountCleanupRepository operations = mock(AccountCleanupRepository.class);
    final RecordingFailureReporter reporter = new RecordingFailureReporter();
    final AccountSecrets secrets = new AccountSecrets("jwt-secret", "hash-key", "encryption-key");

    private void attempt(ObjectStorage storage, List<String> keys) {
        String payload = secrets.encrypt(JsonMapper.shared().writeValueAsString(keys));
        when(operations.claim(eq(List.of(OP)), eq(NOW), any()))
                .thenReturn(List.of(new CleanupOperation(OP, UUID.randomUUID(), "object_delete", payload, 1)));
        new AccountCleanup(operations, Optional.of(storage), mock(AppleTokenClient.class), mock(KakaoUserClient.class),
                mock(NaverTokenClient.class), mock(RevenueCatCustomerClient.class), secrets, reporter,
                Clock.fixed(NOW, ZoneOffset.UTC)).attempt(List.of(OP));
    }

    @Test
    @DisplayName("객체 하나를 지우지 못해도 나머지는 지우고, 정리는 실패로 남아 다시 시도된다")
    void oneRefusedKeyDoesNotKeepTheOthers() {
        FakeObjectStorage storage = new FakeObjectStorage();
        List<String> keys = IntStream.range(0, 30).mapToObj(i -> "videos/" + i + ".mp4").toList();
        storage.put(keys.toArray(String[]::new));
        storage.failing.add("videos/0.mp4");

        attempt(storage, keys);

        assertThat(storage.objects.keySet()).containsExactly("videos/0.mp4");
        verify(operations, never()).succeeded(any());
        verify(operations).failed(eq(OP), eq("IllegalStateException"), eq(NOW.plus(AccountCleanup.retryDelay(1))), eq(NOW));
        assertThat(reporter.contexts()).containsExactly("AccountCleanup.object_delete operation_id=" + OP);
    }

    @Test
    @DisplayName("객체는 정해진 수만큼 함께 지우고, 다 지우면 성공을 적는다")
    void deletesSeveralAtOnce() {
        ObjectStorage storage = mock(ObjectStorage.class);
        // 정해진 수가 함께 들어와야 열린다 — 하나씩 지우면 시한이 지나 실패한다.
        CyclicBarrier together = new CyclicBarrier(AccountCleanup.DELETES);
        doAnswer(call -> together.await(10, TimeUnit.SECONDS)).when(storage).delete(any());

        attempt(storage, IntStream.range(0, AccountCleanup.DELETES * 2).mapToObj(i -> "k" + i).toList());

        assertThat(reporter.reports()).isEmpty();
        verify(operations).succeeded(OP);
    }
}
