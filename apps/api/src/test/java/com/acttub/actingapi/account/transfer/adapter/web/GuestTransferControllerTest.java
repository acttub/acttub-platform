package com.acttub.actingapi.account.transfer.adapter.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.acttub.actingapi.account.transfer.adapter.web.GuestTransferDtos.GuestTransferRequest;
import com.acttub.actingapi.account.transfer.app.GuestTransferService;
import com.acttub.actingapi.account.transfer.app.GuestTransferService.Outcome;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.schema.UserStatus;
import com.acttub.actingapi.platform.security.AccessGate;
import com.acttub.actingapi.platform.security.AuthenticatedUser;
import com.acttub.actingapi.platform.security.ClientAddress;
import com.acttub.actingapi.platform.security.FixedWindowRateLimiter;
import com.acttub.actingapi.platform.web.ApiException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 합친 한도는 한 컨텍스트의 다른 테스트와 자리를 나눠 쓰므로 HTTP 없이 본다. 회원당·IP 당 한도는 {@code GuestTransferIT} 가 본다. */
class GuestTransferControllerTest {
    private final AtomicLong nanos = new AtomicLong();
    private final AtomicInteger addresses = new AtomicInteger();
    private final GuestTransferService transfers = mock(GuestTransferService.class);
    private final List<String> reported = new ArrayList<>();

    @Test
    @DisplayName("account.guest: 틀린 코드는 모두 합친 한도에서도 막고 오류로 보고한다. 맞은 코드는 세지 않는다")
    void wrongCodesAreLimitedInTotal() {
        GuestTransferController controller = controller();
        when(transfers.transfer(any(), any(), any())).thenReturn(Outcome.TRANSFERRED);
        for (int i = 0; i < 40; i++) {
            assertThat(controller.transfer(code(), null)).as("맞은 코드는 세지 않는다").isNotNull();
        }

        when(transfers.transfer(any(), any(), any())).thenReturn(Outcome.CODE_NOT_FOUND);
        for (int i = 0; i < 30; i++) {
            assertStatus(controller, 404);
        }
        assertThat(reported).isEmpty();

        when(transfers.transfer(any(), any(), any())).thenReturn(Outcome.TRANSFERRED);
        assertStatus(controller, 429);
        assertThat(reported).containsExactly("GuestTransferController.transfer");

        nanos.addAndGet(Duration.ofMinutes(1).toNanos());
        assertThat(controller.transfer(code(), null)).isNotNull();
    }

    private static void assertStatus(GuestTransferController controller, int status) {
        assertThatThrownBy(() -> controller.transfer(code(), null))
                .isInstanceOfSatisfying(ApiException.class, refused -> assertThat(refused.status()).isEqualTo(status));
    }

    private static GuestTransferRequest code() {
        return new GuestTransferRequest("000000", null);
    }

    /** 요청마다 다른 회원, 다른 주소에서 온다. */
    private GuestTransferController controller() {
        AccessGate gate = mock(AccessGate.class);
        when(gate.gatedUser(any())).thenAnswer(ignored -> new AuthenticatedUser(UUID.randomUUID(), null, UserStatus.ACTIVE));
        ClientAddress address = mock(ClientAddress.class);
        when(address.of(any())).thenAnswer(ignored -> "10.7.0." + addresses.incrementAndGet());
        return new GuestTransferController(transfers, gate, new FixedWindowRateLimiter(nanos::get), address,
                new FailureReporter() {
                    @Override
                    public void report(Throwable failure, FailureKind kind, FailureContext context) {
                        reported.add(context.location());
                    }
                });
    }
}
