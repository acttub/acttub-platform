import { errorCode, errorStatus, isOfflineError } from '../api-request.ts';
import { translate } from '../i18n.ts';

type Rule<Kind> = [kind: Kind, matches: (string | number)[], message: string];

/**
 * 챌린지에서는 상태와 오류 코드가 서로 다른 사유를 가리킬 때 표의 앞줄이 이긴다.
 * 예를 들어 422라도 자기 것을 신고했다면 입력 오류보다 자기 신고 안내가 먼저다.
 * 사유는 재시도와 계측에도 쓰고, 화면 문구는 보여 줄 때의 언어로 읽는다.
 */
export function challengeFailures<const Kind extends string>(
  rules: Rule<Kind>[],
  other: string,
  offline = 'challenges.offline',
) {
  type Failure = { kind: Kind | 'offline' | 'other' };
  const messages = new Map<string, string>(rules.map(([kind, , key]) => [kind, key]));
  messages.set('offline', offline);

  function classify(error: unknown): Failure {
    const code = errorCode(error);
    const status = errorStatus(error);
    for (const [kind, matches] of rules) {
      if (matches.some((value) => value === code || value === status)) return { kind };
    }
    return { kind: isOfflineError(error) ? 'offline' : 'other' };
  }

  return { classify, message: ({ kind }: Failure) => translate(messages.get(kind) ?? other) };
}
