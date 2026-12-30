package com.acttub.actingapi.notification.push;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Logger;

import com.acttub.actingapi.notification.push.PushReceiptReader.Receipt;
import com.acttub.actingapi.notification.push.PushTicketRepository.PendingTicket;
import com.acttub.actingapi.platform.observability.FailureContext;
import com.acttub.actingapi.platform.observability.FailureKind;
import com.acttub.actingapi.platform.observability.FailureReporter;
import org.springframework.stereotype.Service;

/**
 * 보낸 푸시의 영수증을 읽어 죽은 토큰을 지운다(SOMA-1238). ticket 의 {@code ok} 는 Expo 가 받았다는 뜻일 뿐이고, 애플·구글이
 * 버린 토큰은 영수증에서야 드러난다. Expo 는 보낸 뒤 15분쯤 지나 영수증을 읽으라고 하고, 영수증은 24시간 뒤 지운다.
 *
 * <p>영수증이 "등록되지 않은 기기"면 그 토큰 행을 지운다. 그 밖의 실패는 토큰을 두고 종류만 보고한다(본문·토큰은 싣지 않는다).
 * 영수증이 나온 ticket 은 지우고, 아직 안 나온 것과 조회에 실패한 것은 남겨 다음 회차에 다시 읽는다. 24시간 넘게 남은 것은 지운다.
 */
@Service
class PushReceiptService {
    private final PushTicketRepository tickets;
    private final PushReceiptReader receipts;
    private final FailureReporter failures;
    private final Clock clock;

    PushReceiptService(PushTicketRepository tickets, PushReceiptReader receipts, FailureReporter failures,
            Clock clock) {
        this.tickets = tickets;
        this.receipts = receipts;
        this.failures = failures;
        this.clock = clock;
    }

    static final Duration WAIT = Duration.ofMinutes(15);
    static final Duration EXPIRY = Duration.ofHours(24);
    /** 잡은 ticket 을 다른 회차가 다시 잡지 않는 시간. 기본 주기(15분)보다 짧아 다음 회차는 다시 읽는다. */
    static final Duration CLAIM = Duration.ofMinutes(10);
    /** getReceipts 가 한 번에 받는 id 의 상한. */
    static final int BATCH = 1000;

    private static final Logger LOGGER = Logger.getLogger(PushReceiptService.class.getName());

    /**
     * 때가 된 ticket 을 한 묶음 읽는다.
     *
     * @return 읽은 ticket 수. 읽을 것이 없거나 조회에 실패하면 0 — 부르는 쪽은 0 이 나올 때까지 이어 부른다
     */
    public int checkDue() {
        Instant now = clock.instant();
        tickets.forgetSentBefore(now.minus(EXPIRY));
        List<PendingTicket> due = tickets.claimDue(now.minus(WAIT), now, now.plus(CLAIM), BATCH);
        if (due.isEmpty()) {
            return 0;
        }
        Optional<Map<String, Receipt>> read = receipts.read(due.stream().map(PendingTicket::ticketId).toList());
        if (read.isEmpty()) {
            return 0;
        }
        List<String> done = new ArrayList<>();
        Set<String> errors = new TreeSet<>();
        for (PendingTicket ticket : due) {
            Receipt receipt = read.get().get(ticket.ticketId());
            if (receipt == null) {
                continue;
            }
            switch (receipt.outcome()) {
                case DELIVERED -> { }
                case DEVICE_NOT_REGISTERED -> tickets.unregisterUnlessRenewed(ticket.pushTokenId(), ticket.sentAt());
                case FAILED -> errors.add(receipt.error());
            }
            done.add(ticket.ticketId());
        }
        if (!done.isEmpty()) {
            tickets.forget(done);
        }
        if (!errors.isEmpty()) {
            String what = "expo push receipts reported errors: " + errors;
            LOGGER.warning(what);
            failures.report(new IllegalStateException(what), FailureKind.EXTERNAL,
                    new FailureContext("PushReceiptService.receipts"));
        }
        return due.size();
    }
}
