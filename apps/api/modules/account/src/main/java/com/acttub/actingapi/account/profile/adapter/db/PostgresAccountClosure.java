package com.acttub.actingapi.account.profile.adapter.db;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.acttub.actingapi.account.auth.app.AccountErasureSequence;
import com.acttub.actingapi.account.auth.app.RetentionPurge;
import com.acttub.actingapi.account.profile.app.AccountClosure;
import com.acttub.actingapi.account.profile.app.EntryMediaPurge;
import com.acttub.actingapi.account.profile.app.RetainedRecordings;
import com.acttub.actingapi.account.profile.app.VideoRetention;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 계정을 닫고 파기하는 트랜잭션을 연다. 표는 각 주인이 고친다(ADR-040). */
@Repository
class PostgresAccountClosure implements AccountClosure {

    private final TransactionTemplate transaction;

    /** 계정을 닫는 순서. */
    private final AccountErasureSequence closing;

    /** 탈퇴 3년 뒤의 파기에서 계정 행과 신원 해시를 고치는 주인. */
    private final RetentionPurge retentionPurge;

    /** 탈퇴 3년 뒤, 보관 동의로 남겨 두었던 영상을 파기한 것으로 적는 주인. */
    private final VideoRetention retainedVideos;

    /** 탈퇴 3년 뒤, 보관 동의로 남겨 두었던 참여작의 모자이크본·공유 프레임 객체를 지우는 주인. */
    private final EntryMediaPurge retainedEntryMedia;

    /** 탈퇴 3년 뒤, 보관 동의로 남겨 두었던 리딩 녹음을 지우는 주인. */
    private final RetainedRecordings retainedRecordings;

    PostgresAccountClosure(
            PlatformTransactionManager transactionManager,
            AccountErasureSequence closing,
            RetentionPurge retentionPurge,
            VideoRetention retainedVideos,
            EntryMediaPurge retainedEntryMedia,
            RetainedRecordings retainedRecordings) {
        this.transaction = new TransactionTemplate(transactionManager);
        this.closing = closing;
        this.retentionPurge = retentionPurge;
        this.retainedVideos = retainedVideos;
        this.retainedEntryMedia = retainedEntryMedia;
        this.retainedRecordings = retainedRecordings;
    }

    /**
     * 탈퇴 트랜잭션 (account.withdraw, ADR-029).
     *
     * <p>행을 지우지 않는다 — 연습 기록과 남의 화면에 얽힌 행이 {@code user_id} 를 참조하므로 지우면
     * 남의 흐름이 깨진다. 대신 바로 알아보게 하는 것을 파기하고, 나머지는 사람과 끊어 남긴다.
     * <b>상태 전환과 파기가 한 트랜잭션이다</b> — 나누면 중간 실패 시 "탈퇴했는데 refresh 는 살아
     * 있는" 계정이 남는다. 여기서 트랜잭션을 열고, 순서는 {@link AccountErasureSequence#close} 가 정한다.
     *
     * <ul>
     *   <li>파기: 이메일, 프로필의 이름·사진·소개, 신원의 제공자 ID 와 토큰, 리프레시·푸시 토큰, 이관
     *       코드, 포트폴리오(행째).</li>
     *   <li>가명처리: 생년월일을 5세 단위 연령대로 뭉개고 원래 값은 지운다. 성별·방향·경력·목표와 배우
     *       기억은 남는다. 알림 토글은 끈다.</li>
     *   <li>신원은 서버 비밀키의 HMAC 만 {@code uid_hash} 에 남긴다. 해제에 쓸 값(애플 토큰, 카카오
     *       회원번호, 네이버 refresh token)은 <b>파기 전에</b> 정리 장부로 옮긴다.</li>
     *   <li>영상 객체는 "탈퇴 후 영상·녹음 보관·활용"에 동의한 사람 것만 남긴다. 현재 판에 답하지
     *       않았으면 거절로 본다. 사진 객체는 언제나 지운다. 객체 삭제도 장부로 간다.</li>
     *   <li>진행 중인 비동기 작업은 실패로 닫고 lease 를 뗀다 — 돌고 있던 워커의 완료는 lease 가
     *       맞지 않아 통째로 롤백되므로 결과가 저장되지 않는다.</li>
     * </ul>
     *
     * <p>표는 각 주인이 {@code AccountErasure} 를 구현해 고친다(ADR-040). 이 저장소는 남의 표를 모른다.
     *
     * <p>이미 탈퇴한 계정이면 <b>최초 탈퇴 시각을 유지</b>한다. 파기는 멱등하게 다시 돈다.
     */
    @Override
    public Withdrawn withdraw(UUID userId, Instant now, LocalDate today) {
        return transaction.execute(status -> {
            AccountErasureSequence.Closed closed = closing.close(userId, now, today);
            return closed == null ? null : new Withdrawn(closed.deactivatedAt(), closed.cleanupOperationIds());
        });
    }

    /** 만 14세 미만 계정 닫기. 여기서 트랜잭션을 열고, 순서는 {@link AccountErasureSequence#closeUnderage} 가 정한다. */
    @Override
    public List<UUID> closeUnderage(UUID userId, Instant now, LocalDate today) {
        return transaction.execute(status -> closing.closeUnderage(userId, now, today));
    }

    /**
     * 탈퇴 3년 뒤의 파기. 해시 행을 지우는 것과 영상·녹음 삭제를 장부에 올리는 것이 한 트랜잭션이어야 "해시는 지워졌는데 영상은
     * 남은" 계정이 생기지 않는다. 해시 보관 기간이 곧 영상 보관 기간이다(ADR-029). 여기서 트랜잭션을 열고, 표를 고치고 객체
     * 삭제를 장부에 올리는 것은 주인({@link RetentionPurge}, {@link VideoRetention}, {@link EntryMediaPurge},
     * {@link RetainedRecordings})이 한다.
     */
    @Override
    public List<UUID> purgeRetained(Instant deactivatedBefore, Instant now) {
        return transaction.execute(status -> {
            List<UUID> expired = retentionPurge.lockExpired(deactivatedBefore);
            List<UUID> cleanups = new ArrayList<>();
            for (UUID userId : expired) {
                // 보관 동의로 남겨 두었던 영상도 이제 파일이 없다 — 행과 최소 메타만 남긴다.
                cleanups.addAll(retainedVideos.purgeFilesOf(userId, now));
                cleanups.addAll(retainedEntryMedia.purgeOf(userId, now));
                // 보관 동의로 남겨 두었던 리딩 녹음(음성과 전사)은 행째 지우고 객체는 장부로 간다(specs/reading).
                cleanups.addAll(retainedRecordings.purgeOf(userId, now));
                retentionPurge.complete(userId, now);
            }
            return List.copyOf(cleanups);
        });
    }
}
