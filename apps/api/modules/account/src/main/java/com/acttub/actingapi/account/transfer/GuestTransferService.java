package com.acttub.actingapi.account.transfer;

import static com.acttub.actingapi.platform.web.ApiException.refuseIf;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.acttub.actingapi.account.auth.AccountRowLock;
import com.acttub.actingapi.account.auth.GuestAccounts;
import com.acttub.actingapi.account.auth.TransferredGuestActiveDays;
import com.acttub.actingapi.account.profile.DiscoveryAnswerOwnership;
import com.acttub.actingapi.account.profile.SignupAttributionOwnership;
import com.acttub.actingapi.platform.ledger.OperationOwnership;
import com.acttub.actingapi.platform.web.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 웹 게스트의 자료를 앱 회원에게 옮긴다 (account.guest, ADR-028).
 *
 * <p><b>복사가 아니라 주인 바꾸기다.</b> 자료 행의 {@code user_id} 만 회원으로 바꾸므로 영상·분석·대화·
 * 노트가 그대로 따라간다. 행의 주인은 각 기능이라 이관은 그것을 직접 고치지 않고 기능마다의 "주인
 * 바꾸기" Port 를 부른다. Port 는 이 패키지에 선언하고 각 주인이 구현한다 — 화살표는 각 도메인 → 계정 한 방향이다.
 *
 * <p><b>옮기기는 한 트랜잭션이다.</b> 도중에 실패하면 어느 행의 주인도 바뀌지 않고 코드는 살아 있다.
 * 끝나면 게스트 계정을 닫는다: 상태를 {@code deactivated} 로, 신원 행은 지우고, 리프레시 토큰은 폐기하되
 * 행은 남긴다. 쓰인 코드 행이 "이 게스트는 옮겨졌다"는 표식으로 남아, 그 게스트의 토큰으로 온 요청에
 * {@code guest_transferred} 를 답한다. 동의 기록은 게스트 행에 남긴다.
 */
@Service
public class GuestTransferService {

    /** 코드는 10분 산다. */
    public static final Duration CODE_TTL = Duration.ofMinutes(10);

    private static final String HASH_PURPOSE = "acttub/guest-transfer-code/v1";
    private static final int CODE_SPACE = 1_000_000;
    private static final int ISSUE_ATTEMPTS = 20;

    private final PostgresTransferCodeRepository codes;
    private final AccountRowLock accountRows;
    private final GuestAccounts guests;
    private final PracticeOwnership practices;
    private final OperationOwnership operations;
    private final MemoryOwnership memories;
    private final ReadingOwnership readings;
    private final VideoOwnership videos;
    private final ExitSurveyOwnership surveys;
    private final NoteRatingOwnership ratings;
    private final JournalOwnership journals;
    private final SignupAttributionOwnership attributions;
    private final TransferredGuestActiveDays activeDays;
    private final PushRecords pushRecords;
    private final DiscoveryAnswerOwnership discoveryAnswers;
    private final Clock clock;
    private final byte[] hashKey;
    private final SecureRandom random = new SecureRandom();

    /** 10분 동안 쓰는 이관 코드의 키는 JWT 비밀값에서 용도를 구분해 뽑는다. */
    GuestTransferService(
            PostgresTransferCodeRepository codes,
            AccountRowLock accountRows,
            GuestAccounts guests,
            PracticeOwnership practices,
            OperationOwnership operations,
            MemoryOwnership memories,
            ReadingOwnership readings,
            VideoOwnership videos,
            ExitSurveyOwnership surveys,
            NoteRatingOwnership ratings,
            JournalOwnership journals,
            SignupAttributionOwnership attributions,
            TransferredGuestActiveDays activeDays,
            PushRecords pushRecords,
            DiscoveryAnswerOwnership discoveryAnswers,
            Clock clock,
            @Value("${JWT_SECRET:}") String secret) {
        if (secret == null || secret.isEmpty()) {
            throw new IllegalArgumentException("transfer code secret must not be empty");
        }
        this.codes = codes;
        this.accountRows = accountRows;
        this.guests = guests;
        this.practices = practices;
        this.operations = operations;
        this.memories = memories;
        this.readings = readings;
        this.videos = videos;
        this.surveys = surveys;
        this.ratings = ratings;
        this.journals = journals;
        this.attributions = attributions;
        this.activeDays = activeDays;
        this.pushRecords = pushRecords;
        this.discoveryAnswers = discoveryAnswers;
        this.clock = clock;
        this.hashKey = hmac(secret.getBytes(StandardCharsets.UTF_8), HASH_PURPOSE);
    }

    /**
     * 웹이 보여 줄 여섯 자리 숫자. 10분 유효, 한 번 쓰면 끝, 새로 받으면 이전 코드는 무효다. 서버는 해시만
     * 저장하므로 코드는 이 응답에서만 보인다.
     */
    public IssuedCode issueCode(UUID guestId) {
        Instant now = clock.instant();
        Instant expiresAt = now.plus(CODE_TTL);
        for (int attempt = 0; attempt < ISSUE_ATTEMPTS; attempt++) {
            String code = "%06d".formatted(random.nextInt(CODE_SPACE));
            if (codes.issue(guestId, hash(code), now, expiresAt)) {
                return new IssuedCode(code, CODE_TTL.toSeconds(), expiresAt);
            }
        }
        throw new IllegalStateException("could not find a free transfer code");
    }

    /**
     * 코드를 넣은 회원에게 그 코드의 게스트가 가진 자료를 옮긴다.
     *
     * @param memoryChoice {@code member}·{@code guest} 또는 {@code null}. 회원과 게스트 둘 다 배우 기억이
     *        있을 때만 본다 — 한쪽만 있으면 실려 와도 무시한다
     * @return 옮겼으면 {@link Outcome#TRANSFERRED}, 코드가 틀렸으면(만료·사용·무효 포함)
     *         {@link Outcome#CODE_NOT_FOUND}. 틀린 시도를 세는 일은 요청을 받는 자리의 몫이다
     * @throws ApiException 409 {@code memory_choice_required} — 아무것도 옮기지 않았고 코드도 살아 있다
     */
    public Outcome transfer(UUID memberId, String code, String memoryChoice) {
        Instant now = clock.instant();
        return codes.inTransaction(() -> {
            GuestTransferCodeJpaRepository.LiveCode live = codes.lockLive(hash(code), now);
            if (live == null || live.guestId().equals(memberId)) {
                return Outcome.CODE_NOT_FOUND;
            }
            UUID guestId = live.guestId();
            // 두 사람의 계정 행을 먼저 잡는다(id 순). 연습·리딩·영상을 쓰는 쪽도 그 행부터 잡으므로, 여기서 줄을 서야 겹쳐
            // 만들어진 자료를 놓치지 않는다(apps/api/CONTRACT.md §5-2).
            boolean guestFirst = guestId.compareTo(memberId) <= 0;
            accountRows.lockRow(guestFirst ? guestId : memberId);
            accountRows.lockRow(guestFirst ? memberId : guestId);
            // 닫힌 게스트의 코드는 없는 코드다. 회원의 코드는 발급되지 않으므로 여기 오지 않는다.
            if (!guests.activeGuest(guestId)) {
                return Outcome.CODE_NOT_FOUND;
            }
            videos.reassign(guestId, memberId);
            practices.reassign(guestId, memberId);
            operations.reassign(guestId, memberId);
            // 기억 갱신 워커도 작업의 지금 주인의 계정 행을 잡고 쓴다 — 저장 중이던 갱신은 끝난 뒤의 기억을 보고, 그 뒤의
            // 갱신은 회원에게 간다. 고르지 않았을 때의 409 는 어디서 나든 트랜잭션 전체를 되돌린다.
            moveMemory(guestId, memberId, memoryChoice);
            readings.reassign(guestId, memberId);
            // 설문 이력은 회원 것이 되고, 어느 쪽이든 물어봤으면 회원도 물어본 것이다(practice.feedback).
            surveys.reassign(guestId, memberId);
            // 노트 평가는 회차를 따라 회원 것이 된다 — 회원의 노트 조회에 남긴 평가가 그대로 보인다(practice.note).
            ratings.reassign(guestId, memberId);
            // 배우 일지도 회차를 따라간다(practice.journal).
            journals.reassign(guestId, memberId);
            // 이 회원이 게스트 뒤에 새로 가입했는지 증명할 신호가 없다. 과거 회원의 가입 출처로 추정 이관하지 않는다.
            attributions.discardTransferredGuest(guestId);
            // 접속일·푸시 기록·유입 경로 답도 게스트 쪽에서 지운다. 회원에게 옮기지 않는다.
            activeDays.discard(guestId);
            pushRecords.discardTransferredGuest(guestId);
            discoveryAnswers.discardTransferredGuestAnswer(guestId);
            guests.closeTransferredGuest(guestId, now);
            codes.markUsed(live.id(), now);
            return Outcome.TRANSFERRED;
        });
    }

    /**
     * 기억은 합치지 않는다. 회원에게 없으면 게스트의 것을 옮기고, 둘 다 있으면 배우가 고른 쪽만 남긴다.
     * 고르지 않았으면 <b>아무것도 옮기지 않고</b> 409 로 알린다 — 예외가 트랜잭션을 되돌린다.
     */
    private void moveMemory(UUID guestId, UUID memberId, String memoryChoice) {
        if (!memories.hasMemory(guestId)) {
            return;
        }
        if (memories.hasMemory(memberId)) {
            refuseIf(memoryChoice == null, 409, "memory_choice_required");
            // 고른 쪽만 남기고 세대를 올린다 — 버린 쪽에서 시작된 갱신 작업은 이관을 따라 회원에게
            // 오지만, 완료 때 세대가 달라 반영되지 않는다(practice.memory).
            memories.bumpEpoch(memberId);
            if ("member".equals(memoryChoice)) {
                memories.discard(guestId);
                return;
            }
            memories.discard(memberId);
        }
        memories.reassign(guestId, memberId);
    }

    private String hash(String code) {
        return HexFormat.of().formatHex(hmac(hashKey, code));
    }

    private static byte[] hmac(byte[] key, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", failure);
        }
    }

    public enum Outcome {
        TRANSFERRED,
        CODE_NOT_FOUND
    }

    /** @param expiresIn 초. 웹은 이것으로 남은 시간을 센다 */
    public record IssuedCode(String code, long expiresIn, Instant expiresAt) {
    }
}
