import type { DeviceStorage } from '../device-storage.ts';
import { isPermanentFailure, sendStored, storedList } from '../stored-queue.ts';
import type { NoteRatingBody } from './types.ts';

/**
 * 연습 노트 평가(practice.note) — "도움 됐어요·아쉬웠어요" 를 누르는 순간 서버에 노트 단위로 남긴다.
 * 한 줄은 선택이고 같은 평가에 덧붙는다(같은 노트에 다시 보내면 서버가 덮어쓴다).
 *
 * 누를 때마다 새 요청 id 를 만들고, 못 보낸 요청은 기기가 그 id 그대로 들고 있다가 다시 보낸다 —
 * 서버는 같은 id·같은 본문을 같은 답으로 받는다. 대기열은 노트(회차)마다 마지막 요청 하나만 들고 있다:
 * 옛 요청이 나중에 도착해 새 평가를 덮지 않게 하려는 것이다. 평가마다 누른 계정(owner)을 적어, 다른 계정으로 로그인한
 * 동안에는 보내지 않고 그대로 둔다. owner 가 없는 옛 항목은 지금 사람의 것으로 본다.
 */
const PENDING_KEY = 'acttub.noteRating.pending';

export const NOTE_RATING_COMMENT_MAX = 100;
export const NOTE_RATING_PENDING_KEY = PENDING_KEY;

/** 앞뒤 공백을 걷은 한 줄. 비었으면 null(보내지 않는다). */
export function noteRatingCommentText(text: string | null | undefined): string | null {
  const trimmed = text?.trim() ?? '';
  return trimmed.length > 0 ? trimmed : null;
}

/**
 * 고른 이유 문구를 한 줄 앞에 붙인다(「느려요, 다음 줄로 안 넘어가요 / 글」). 이유만 골라도 보낼 수 있다.
 * max 를 넘으면 뒤를 자르고, 자른 자리가 이모지 반쪽이면 그 반쪽도 뺀다. 남는 글이 없으면 null.
 */
export function ratingCommentWithReasons(reasons: readonly string[], text: string | null | undefined, max: number): string | null {
  const head = reasons.join(', ');
  const tail = noteRatingCommentText(text);
  let joined = head && tail ? `${head} / ${tail}` : head || tail || '';
  if (joined.length > max) {
    joined = joined.slice(0, max);
    const last = joined.charCodeAt(joined.length - 1);
    if (last >= 0xd800 && last <= 0xdbff) joined = joined.slice(0, -1);
  }
  return noteRatingCommentText(joined);
}

export function buildNoteRatingBody(input: {
  requestId: string;
  rating: NoteRatingBody['rating'];
  /** 빼거나 비우면 서버가 한 줄을 비운다. */
  comment?: string | null;
}): NoteRatingBody {
  const body: NoteRatingBody = { request_id: input.requestId, rating: input.rating };
  const comment = noteRatingCommentText(input.comment);
  if (comment !== null) body.comment = comment;
  return body;
}

// ─── 밀린 평가 ────────────────────────────────────────────────────────────────

export type NoteRatingQueueDeps<Body = NoteRatingBody> = {
  storage: DeviceStorage;
  submit: (practiceId: string, body: Body) => Promise<unknown>;
  /** 지금 로그인한 계정. */
  owner?: () => string | null;
  /** 밀린 요청을 적어 두는 자리. 리딩 평가(reading.session)가 같은 대기열을 다른 자리로 쓴다. */
  pendingKey?: string;
};

type PendingRating<Body> = { practice_id: string; body: Body; owner?: string };

/**
 * 보내고, 네트워크·서버 실패면 들고 있다가 다음에 다시 보낸다. 다시 보내도 답이 같은 실패(노트 없음·지문 불일치·형식 오류·
 * 탈퇴)는 버린다. 기기에 못 적어도 화면을 막지 않는다.
 */
export function createNoteRatingQueue<Body extends { request_id: string } = NoteRatingBody>(dependencies: NoteRatingQueueDeps<Body>) {
  const { storage, submit, owner } = dependencies;
  const list = storedList<PendingRating<Body>>(storage, dependencies.pendingKey ?? PENDING_KEY);

  /** 그 노트에 밀린 요청을 이것으로 바꾼다. 없으면 빼기만 한다. */
  async function keepOnly(practiceId: string, next: PendingRating<Body>[]): Promise<void> {
    await list
      .change((items) => {
        const rest = items.filter((item) => item.practice_id !== practiceId);
        return rest.length === items.length && next.length === 0 ? items : [...rest, ...next];
      })
      .catch(() => undefined);
  }

  async function send(practiceId: string, body: Body): Promise<'sent' | 'queued' | 'dropped'> {
    const by = owner?.();
    try {
      await submit(practiceId, body);
      // 새 평가가 반영됐으니 그 노트에 밀려 있던 옛 요청은 보내면 안 된다.
      await keepOnly(practiceId, []);
      return 'sent';
    } catch (error) {
      if (isPermanentFailure(error)) {
        await keepOnly(practiceId, []);
        return 'dropped';
      }
      await keepOnly(practiceId, [{ practice_id: practiceId, body, ...(by ? { owner: by } : {}) }]);
      return 'queued';
    }
  }

  async function flush(): Promise<{ sent: number; kept: number }> {
    const { sent, kept } = await sendStored(list, {
      id: (item) => item.body.request_id,
      mine: (item) => !item.owner || item.owner === owner?.(),
      send: (item) => submit(item.practice_id, item.body),
    });
    return { sent, kept };
  }

  return { send, flush };
}
