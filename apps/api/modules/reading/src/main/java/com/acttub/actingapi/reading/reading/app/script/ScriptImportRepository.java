package com.acttub.actingapi.reading.reading.app.script;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.acttub.actingapi.platform.schema.ScriptImportFailure;
import com.acttub.actingapi.reading.reading.domain.script.CharacterTraits;
import com.acttub.actingapi.reading.reading.domain.script.ScriptDraft;
import com.acttub.actingapi.reading.reading.domain.script.ScriptSplit;

/**
 * reading 이 저장소에 요구하는 것 — 나누기 요청 (reading.script 「나누기 작업」).
 *
 * <p>요청 하나가 {@code script_imports} 한 행이다. 나누기를 시작할 때 생기고, 나눈 결과(대본이나 못 나눈 까닭)를 적어 끝낸다. 새 대본이면 배역의 성별을 물을
 * 작업({@code ai_jobs})도 함께 넣는다. 쓰기는 대본과 같이 {@code users} 행을 잡고 계정이 활성인지 다시 본다
 * ({@link ScriptRepository.OwnerNotActive}).
 */
public interface ScriptImportRepository {

    /** 현재 판 {@code script_split} 문서에 대한 결정 — {@code granted}·{@code denied}·{@code undecided}. 문서가 없어도 {@code undecided}. */
    String consent(UUID userId);

    /**
     * 나누기를 시작한다. 한 트랜잭션에서 {@code users} 행을 잡고 차례로 같은 (user_id, request_id) 재전송 → 같은 글의 대본(중복) → 대본 수
     * 한도 → 하루 한도(예시 대본은 뺀다) → 저장한 다른 대본이 이미 쓴 요청 번호를 본다. 모두 지나면 요청을 만들고 {@link Outcome#ACCEPTED} 다.
     * 요청은 {@code failed} 로 생긴다 — 서버가 나누는 도중에 꺼져도 하루 한도에 세고, 앱이 끝없이 기다리지 않는다.
     *
     * @throws ScriptRepository.OwnerNotActive 계정이 활성이 아니다 — 아무것도 쓰지 않았다
     */
    Requested start(UUID userId, UUID requestId, String fingerprint, Submission submission, Limits limits, Instant now);

    /**
     * {@link #start} 가 만든 요청을 나눈 결과로 끝낸다. 한 트랜잭션에서 {@code users} 행을 잡고 그사이 같은 글의 대본이 생겼는지와 대본 수를 다시
     * 본 뒤 대본과 성별을 물을 작업을 만들어 요청에 적고 원본 파일을 대본에 잇는다. 나누지 못했으면 요청에 까닭을 남기고, 원본 파일 탓이면 그
     * 파일에도 남긴다. 다시 본 것에 걸리면 그 답을 내고 요청은 {@code failed} 로 둔다.
     *
     * @throws ScriptRepository.OwnerNotActive 계정이 활성이 아니다 — 아무것도 쓰지 않았다
     */
    Requested finish(UUID userId, UUID requestId, UUID importId, String fingerprint, Submission submission, ScriptSplit.Result split,
            Limits limits, Instant now);

    /**
     * @param allowDuplicate 같은 글의 대본을 보지 않는다(R2.7 「새로 넣기」)
     * @param skipScriptCheck 산문처럼 보여도 대본 아님으로 거르지 않는다(R2.8 「그래도 나누기」). 행에 남긴다
     * @param uploadId 원본 파일. 대본이 저장되면 그 대본에 연결한다. 글로 넣었으면 {@code null}
     * @param sample 예시 대본과 같은 글인가. 모델을 부르지 않으므로 하루 한도를 보지도 세지도 않고 성별도 묻지 않는다
     */
    record Submission(String title, String rawHash, String source, boolean allowDuplicate, boolean skipScriptCheck, UUID uploadId,
            boolean sample) {
    }

    /**
     * @param scripts 가질 수 있는 대본 수
     * @param daily 하루에 나눌 수 있는 글 수
     */
    record Limits(int scripts, int daily) {
    }

    /**
     * @param importId 만들었거나 먼저 만들어 둔 요청. 중복·거절이면 {@code null}
     * @param duplicateScriptId 같은 글인 기존 대본. 중복일 때만
     */
    record Requested(UUID importId, UUID duplicateScriptId, Outcome outcome) {
    }

    enum Outcome {
        ACCEPTED,
        REPLAYED,
        DUPLICATE,
        FINGERPRINT_MISMATCH,
        OVER_SCRIPT_LIMIT,
        OVER_DAILY_LIMIT
    }

    /** 없으면 {@code null}. 남의 것도 없는 것이다. */
    ImportView find(UUID userId, UUID importId);

    /**
     * @param status {@code succeeded}·{@code failed}. 접수만 하던 서버가 남긴 요청이면 {@code pending}·{@code running}
     * @param scriptId 성공했을 때 만든 대본. 아니면 {@code null}
     * @param failure 실패했을 때 그 이유. 아니면 {@code null}
     * @param percent 화면 진행률(0~100). 성공한 요청은 100
     */
    record ImportView(UUID id, String status, int doneLines, int totalLines, int percent, UUID scriptId, ScriptImportFailure failure) {
    }

    /** 성별을 물을 대본. 대본을 지웠거나 계정이 활성이 아니거나 대본 없이 끝난 요청이면 {@code null}. */
    Cast cast(UUID jobId, UUID importId);

    /**
     * @param characterIds {@code draft.characterNames()} 와 같은 자리의 배역
     * @param draft 저장된 배역과 줄. 제목과 원문은 싣지 않는다
     */
    record Cast(List<UUID> characterIds, ScriptDraft draft) {
    }

    /** 배역의 빈 성별·나이대만 채우고 작업을 성공으로 닫는다. 그사이 계정이 닫혔으면 채우지 않고 작업을 취소로 닫는다. */
    void fillTraits(UUID jobId, UUID leaseToken, UUID userId, Map<UUID, CharacterTraits> found, Instant now);

    /** 물을 것이 없는 작업을 취소로 닫는다. 대본 없이 남은 요청이면 {@code failed} 로 닫는다 — 앱이 끝없이 기다리지 않게. */
    void cancel(UUID jobId, UUID leaseToken, Instant now);

    /**
     * 집은 워커가 죽어 lease 가 지났고 시도 수도 소진한 작업을 {@code failed} 로 닫는다.
     *
     * @return 닫은 작업 가운데 대본 없이 남아 있던 요청의 수
     */
    int sweepExpired(Instant now);
}
