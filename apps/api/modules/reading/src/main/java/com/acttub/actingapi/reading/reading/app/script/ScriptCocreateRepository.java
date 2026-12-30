package com.acttub.actingapi.reading.reading.app.script;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 찍을 대사 같이 만들기(SOMA-721)가 저장소에 요구하는 것 — {@code script_cocreations} 한 줄이 생성 요청 하나다.
 *
 * <p>조건과 버전은 JSON 글로 들고 다닌다(모양은 서비스가 정한다). 모든 읽기·쓰기는 그 사람의 줄만 본다 — 없는 것과
 * 남의 것을 가르지 않는다.
 */
public interface ScriptCocreateRepository {

    /** 없으면 {@code null}. */
    Row find(UUID userId, UUID id);

    /** 사용자·생성 행을 잠그고 저장 및 연결을 같은 트랜잭션에서 실행한다. 외부 호출 금지. */
    <T> T withSaveLock(UUID userId, UUID id, java.util.function.Function<Row, T> save);

    /** 같은 생성 요청 id 의 줄. 없으면 {@code null}. */
    Row findByRequest(UUID userId, UUID requestId);

    /**
     * 만드는 중인 줄을 먼저 넣는다(versions 없음) — 겹친 요청이 모델을 두 번 부르지 않게 한다. 계정 행을 잡고 {@code since} 뒤의
     * 수를 세므로 함께 온 요청이 한도를 넘지 못한다.
     */
    Started start(UUID id, UUID userId, UUID requestId, Instant now, Instant since, int limit, int failedLimit);

    /** {@code IN_PROGRESS} 는 같은 (사람, 요청 id) 의 줄이 이미 있다는 뜻이다. {@code YES} 가 아니면 아무것도 넣지 않았다. */
    enum Started {
        YES, IN_PROGRESS, OVER_LIMIT, OVER_FAILED_LIMIT, INACTIVE
    }

    /** 만드는 중인 줄을 실패로 바꾼다. 실패한 줄은 보이지 않고 요청 id 를 놓아 같은 요청 id 로 다시 시도할 수 있다. */
    void fail(UUID id);

    /** 고치기가 실패한 것을 적는다. */
    void addFailed(UUID userId, Instant now);

    /** {@code since} 뒤에 실패한 만들기와 고치기의 수. */
    int failedSince(UUID userId, Instant since);

    /** 만든 대본을 첫 버전으로 넣는다. 그사이 같은 요청이 다시 와서 이 줄을 실패로 바꿨으면 409 {@code sample_script_in_progress}. */
    void complete(UUID id, String conditions, String versions, String model, Instant now);

    /** {@code since} 뒤에 만든(만드는 중 포함, 실패 제외) 줄 수 — 하루 상한. */
    int countSince(UUID userId, Instant since);

    /** 최근에 다 만든 줄의 조건 JSON, 최근 순. 결말·소품이 겹치지 않게 고르는 데 쓴다. */
    List<String> recentConditions(UUID userId, int limit);

    /**
     * 수정을 시작한다 — 지금 버전이 {@code version} 이고, 확정 전이고, 무료 수정이 남았고, 다른 수정이 없거나
     * {@code staleBefore} 전에 멈춘 것일 때만 표시를 남기고 {@code true} 다. 표시는 {@code now} 이고, 끝낼 때 그 값을 함께 준다.
     */
    boolean claim(UUID userId, UUID id, int version, int revisionLimit, Instant now, Instant staleBefore);

    /** {@code since} 에 켠 수정 표시를 푼다(실패). 횟수는 그대로다. 그사이 다른 수정이 새로 켠 표시는 두고 간다. */
    void release(UUID id, Instant since);

    /**
     * 수정에 성공했다 — 버전을 더하고 지금 버전으로 삼고, 수정 횟수를 하나 늘리고, 표시를 푼다. {@code since} 에 켠 표시가 이미
     * 풀렸거나 다른 수정이 새로 켰으면 409 {@code sample_script_version_conflict} 이고 아무것도 바꾸지 않는다.
     */
    void appendVersion(UUID id, Instant since, String versions, int currentVersion, Instant now);

    /** 지난 버전을 지금 버전으로 되돌린다. 수정 중이거나 확정했으면 {@code false}. 횟수는 그대로다. */
    boolean restore(UUID userId, UUID id, int version, Instant now);

    /** 확정해 「내 대본」에 저장한 대본을 잇는다. */
    void linkScript(UUID userId, UUID id, UUID scriptId, Instant now);

    /**
     * @param versions 버전 배열 JSON. {@code null} 이면 아직 만드는 중이다
     * @param currentVersion 1부터 센 지금 버전
     * @param scriptId 확정해 저장한 대본. 대본이 지워지면 {@code null} 로 돌아간다
     */
    record Row(
            UUID id,
            UUID requestId,
            String conditions,
            String versions,
            int currentVersion,
            int revisionsUsed,
            String model,
            Instant busySince,
            UUID scriptId,
            Instant createdAt) {

        public boolean ready() {
            return versions != null;
        }
    }
}
