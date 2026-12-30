/**
 * 진행 저장 큐(reading.session). 줄이 바뀔 때·일시정지·나가기·완료 때 기기가 마지막 위치를 보낸다.
 * 저장이 실패해도(오프라인) 기기는 계속 진행하고 마지막 위치를 들고 있다가 다음 저장 때 보낸다 — 밀린
 * 저장은 하나로 합친다(서버는 순번이 큰 요청만 반영하므로 마지막 값만 의미가 있다).
 *
 * 순번(progress_seq)은 보낼 때마다 1씩 늘려 단조 증가한다. 서버가 더 큰 순번을 이미 알면(다른 기기에서 이어 함) 저장을
 * 무시하고 그 순번을 돌려주므로, 그보다 큰 번호로 한 번 더 보낸다. completed 회차의 409 session_closed 와 없어진 회차의
 * 404 는 다시 보내지 않는다.
 *
 * 말한 것(line_results)은 받은 쪽이 줄마다 들고 있으므로, 이미 저장된 줄은 빼고 보낸다.
 */
import { errorCode } from '../api-request.ts';
import { isPermanentFailure } from '../stored-queue.ts';
import type { ProgressBody, ProgressResponse } from './types.ts';

export type ProgressPayload = Omit<ProgressBody, 'progress_seq'>;

export type ProgressQueueDependencies = {
  send: (body: ProgressBody) => Promise<ProgressResponse>;
  /** 서버가 이미 아는 순번. 이어하기는 회차의 progress_seq 부터 잇는다. */
  initialSeq?: number;
  retryDelayMs?: number;
  /** 마지막으로 보낸 뒤 이만큼은 모았다가 한 번에 보낸다. 완료와 flush·나가기는 기다리지 않는다. */
  holdMs?: () => number;
  maxRetryDelayMs?: number;
  /** 409 session_closed — 회차가 끝났다. 화면이 안내한다. */
  onClosed?: () => void;
  /** 첫 저장 전에 기다린다 — 같은 회차의 앞 큐가 보내던 요청이 끝난 뒤에 보낸다. */
  after?: Promise<void>;
  /** 완료 저장을 기기에 적어 두는 자리(completion-saves) — 못 보낸 채 앱이 꺼져도 다음에 보낸다. 닿거나 버리면 비운다. */
  completion?: { keep: (body: ProgressBody) => void; clear: () => void };
};

/** 화면을 떠난 뒤 남은 저장(끊긴 채 끝낸 완료 저장)을 보내 보는 횟수(첫 시도 포함). 백오프로 약 4분이다. */
export const RETIRED_SEND_ATTEMPTS = 12;

export function createProgressQueue(deps: ProgressQueueDependencies) {
  let seq = deps.initialSeq ?? 0;
  let pending: ProgressPayload | null = null;
  let inFlight = false;
  let attempt = 0;
  let timer: ReturnType<typeof setTimeout> | null = null;
  let disposed = false;
  let retired = false;
  let sentAt = Number.NEGATIVE_INFINITY;
  let gate: Promise<void> | null = deps.after ?? null;
  /** 이 큐가 저장에 성공한 줄의 말한 것. */
  const saved = new Map<string, string>();
  const waiters: (() => void)[] = [];
  const baseDelay = deps.retryDelayMs ?? 2_000;
  const maxDelay = deps.maxRetryDelayMs ?? 30_000;

  function settleWaiters() {
    if (pending !== null || inFlight) return;
    const list = waiters.splice(0);
    for (const w of list) w();
  }

  function cancelTimer(): void {
    if (timer !== null) clearTimeout(timer);
    timer = null;
  }

  function drainAfter(delay: number): void {
    cancelTimer();
    timer = setTimeout(() => {
      timer = null;
      void drain();
    }, delay);
  }

  /** 모으는 시간이 남았으면 그 뒤에, 아니면 지금 보낸다. 완료와 나가기는 모으지 않는다. */
  function drainWhenDue(): void {
    const left = pending?.complete || retired || waiters.length > 0 ? 0 : sentAt + (deps.holdMs?.() ?? 0) - Date.now();
    if (left > 0) return drainAfter(left);
    cancelTimer();
    void drain();
  }

  async function drain(): Promise<void> {
    if (disposed || inFlight || pending === null) return;
    inFlight = true;
    if (gate) {
      await gate;
      gate = null;
    }
    if (disposed || pending === null) {
      inFlight = false;
      settleWaiters();
      return;
    }
    const payload = pending;
    pending = null;
    sentAt = Date.now();
    const body: ProgressBody = { progress_seq: ++seq, ...payload };
    if (payload.line_results) body.line_results = payload.line_results.filter((r) => saved.get(r.line_id) !== r.said);
    try {
      const response = await deps.send(body);
      attempt = 0;
      if (response.progress_seq > body.progress_seq) {
        seq = response.progress_seq;
        if (!disposed) pending ??= payload;
      } else {
        for (const r of body.line_results ?? []) saved.set(r.line_id, r.said);
        if (body.complete) deps.completion?.clear();
      }
    } catch (error) {
      if (isPermanentFailure(error)) {
        if (body.complete) deps.completion?.clear();
        if (errorCode(error) === 'session_closed') deps.onClosed?.();
      } else if (!disposed && !(retired && attempt + 1 >= RETIRED_SEND_ATTEMPTS)) {
        // 다시 시도 — 그사이 새 위치가 들어왔으면 그것이 이긴다.
        pending ??= payload;
        attempt += 1;
        drainAfter(Math.min(maxDelay, baseDelay * 2 ** (attempt - 1)));
      }
    } finally {
      inFlight = false;
      if (pending !== null && timer === null) drainWhenDue();
      settleWaiters();
    }
  }

  return {
    /** 마지막 위치를 들고 있다가 보낸다. 앞선 것이 아직 안 나갔으면 합친다. */
    push(payload: ProgressPayload): void {
      if (disposed || retired) return;
      pending = { ...(pending ?? {}), ...payload };
      if (pending.complete) deps.completion?.keep({ progress_seq: seq + 1, ...pending });
      drainWhenDue();
    },
    /** 모으던 것을 지금 보낸다 — 멈출 때와 앱을 내릴 때. */
    flush(): void {
      if (pending === null || inFlight) return;
      cancelTimer();
      void drain();
    },
    /** 밀린 저장이 다 나갈 때까지(버린 뒤라면 보내던 요청이 끝날 때까지). 테스트와 나가기가 기다린다. */
    flushed(): Promise<void> {
      if (pending === null && !inFlight) return Promise.resolve();
      if (attempt === 0) this.flush();
      return new Promise((resolve) => waiters.push(resolve));
    },
    /** 지금까지 쓴 순번. 같은 회차의 다음 큐가 이보다 큰 순번부터 보낸다. */
    seq(): number {
      return seq;
    },
    /** 새 저장은 받지 않고 남은 것만 보낸다. 끊긴 채면 모두 RETIRED_SEND_ATTEMPTS 번 보내 보고 그만둔다. */
    retire(): void {
      retired = true;
      if (attempt === 0) this.flush();
    },
    dispose(): void {
      disposed = true;
      cancelTimer();
      pending = null;
      settleWaiters();
    },
  };
}

export type ProgressQueue = ReturnType<typeof createProgressQueue>;

/**
 * 회차마다 큐 하나. 끊긴 채 끝낸 회차는 화면을 떠나도 완료 저장을 다시 보내는데(closeProgressQueue), 그 회차를
 * 다시 열면 남은 완료 저장은 기기에 적어 둔 것까지 버린다 — 서버가 아직 진행 중이라 이어서 연습하는 쪽이 배우의 마지막 뜻이다. 새 큐는 앞 큐가
 * 보내던 요청이 끝난 뒤, 앞 큐보다 큰 순번부터 보낸다.
 */
const open = new Map<string, ProgressQueue>();

export function openProgressQueue(sessionId: string, deps: ProgressQueueDependencies): ProgressQueue {
  const previous = open.get(sessionId);
  previous?.dispose();
  deps.completion?.clear();
  const queue = createProgressQueue({
    ...deps,
    initialSeq: Math.max(deps.initialSeq ?? 0, previous?.seq() ?? 0),
    after: previous?.flushed(),
  });
  open.set(sessionId, queue);
  return queue;
}

/** 화면을 떠난다 — 남은 저장은 화면 밖에서 마저 보낸다. */
export function closeProgressQueue(sessionId: string, queue: ProgressQueue): void {
  if (open.get(sessionId) !== queue) return;
  queue.retire();
  void queue.flushed().then(() => {
    if (open.get(sessionId) === queue) open.delete(sessionId);
  });
}

/**
 * 화면을 떠난 뒤에도 보내는 저장(나가기·그만하기 뒤 진행 저장, [시작] 전 회차 지우기). 나가기는 이걸 기다리지 않고 바로
 * 넘어가고, 회차 상세가 다 나간 뒤 목록을 한 번 더 불러온다.
 */
const leaving = new Set<Promise<unknown>>();

export function trackLeavingSave(work: Promise<unknown>): void {
  const p = work.catch(() => undefined).finally(() => leaving.delete(p));
  leaving.add(p);
}

/** 아직 나가는 중인 저장이 있으면 그것들이 끝날 때(최대 capMs), 없으면 null. */
export function leavingSavesSettled(capMs = 8_000): Promise<void> | null {
  if (leaving.size === 0) return null;
  return Promise.race([Promise.all([...leaving]).then(() => undefined), new Promise<void>((r) => setTimeout(r, capMs))]);
}
