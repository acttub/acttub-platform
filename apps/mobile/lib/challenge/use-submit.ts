import { useCallback, useRef, useState } from 'react';

import { attemptFor, newRequestId, type RequestAttempt } from '@/lib/request-id';
import { runTask } from '@/lib/run-task';

/**
 * 대사 등록과 참여작 올리기. 영상 확정을 기다릴 때는 잠그지 않고, 실제로 보낼 때만 잠근다.
 * 404도 같은 본문이면 같은 번호로 다시 보낸다. 서버가 다른 본문에 쓴 번호라고 할 때만 버린다.
 */
export function useChallengeSubmit<Body extends { request_id: string }, Failure extends { kind: string }>(
  fingerprint: (body: Body) => string,
  classify: (error: unknown) => Failure,
  message: (failure: Failure) => string,
  onFailure?: (failure: Failure) => void,
) {
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const attempt = useRef<RequestAttempt | null>(null);
  const lock = useRef(false);
  // 같은 화면을 두 번 누르면 다시 그리기 전에도 잠겨 있어야 한다.
  const locked = useCallback(() => lock.current || submitting, [submitting]);
  const send = useCallback((build: () => Body, submit: (body: Body) => Promise<void>) => {
    lock.current = true;
    setSubmitting(true);
    setError(null);
    return runTask(
      () => {
        const body = build();
        attempt.current = attemptFor(attempt.current, fingerprint(body), newRequestId);
        return submit({ ...body, request_id: attempt.current.requestId });
      },
      (e) => {
        const failure = classify(e);
        onFailure?.(failure);
        if (failure.kind === 'fingerprint_mismatch') attempt.current = null;
        setError(message(failure));
      },
      () => {
        lock.current = false;
        setSubmitting(false);
      },
    );
  }, [fingerprint, classify, message, onFailure]);

  return { submitting, locked, send, error, setError };
}
