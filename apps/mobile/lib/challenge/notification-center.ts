import { translate } from '../i18n.ts';
import type { NotificationGroup } from './types.ts';

/**
 * 알림함(challenge.notification) — 한 줄은 묶음 하나다.
 *
 * 같은 10분 구간의 좋아요·댓글은 한 줄로 묶여 「윤서님 외 N명이 좋아요를 눌렀어요」처럼 보인다. 목록은
 * 묶음의 최신 사건 시각·id 역순이고 20개씩 받는다. 묶음을 누르면 포함된 사건 전부가 읽음이 되고
 * 대상으로 간다 — 대상이 보이지 않으면 "볼 수 없는 영상"(게시판 알림은 "볼 수 없는 글")만 알린다.
 * 읽지 않은 **묶음** 수가 탭 배지다. 토글을 꺼도 알림함에는 쌓인다.
 */

/** 서버가 탈퇴한 행동자에게 붙이는 이름 — 이름처럼 쓰지 않는다. */
const WITHDRAWN_NAME = '탈퇴한 사용자';

/**
 * 묶음 한 줄의 문구 — 인스타처럼 누가 했는지 말한다(11/2 QA). 「윤서님이 좋아요를 눌렀어요」,
 * 여러 명이면 「윤서님 외 2명이…」. 이름을 모르거나 탈퇴한 사람이면 「누군가」·「N명이」로 쓴다.
 * 댓글이면 최신 댓글 앞부분을 뒤에 붙인다(서버가 볼 수 있을 때만 준다).
 */
export function groupLabel(
  group: Pick<NotificationGroup, 'kind' | 'actor_count' | 'actor_name'> & { comment_excerpt?: string | null },
): string {
  const count = Math.max(1, group.actor_count);
  const name = group.actor_name?.trim();
  const named = !!name && name !== WITHDRAWN_NAME;
  const others = count - 1;
  switch (group.kind) {
    case 'entry_liked':
      if (!named) return others > 0 ? translate('notifications.liked', { count }) : translate('notifications.someoneLiked');
      return others > 0 ? translate('notifications.likedByMany', { name, count: others }) : translate('notifications.likedBy', { name });
    case 'entry_commented': {
      let head: string;
      if (!named) head = others > 0 ? translate('notifications.commented', { count }) : translate('notifications.someoneCommented');
      else head = others > 0 ? translate('notifications.commentedByMany', { name, count: others }) : translate('notifications.commentedBy', { name });
      const excerpt = group.comment_excerpt?.trim();
      return excerpt ? `${head}: ${excerpt}` : head;
    }
    case 'post_commented':
    case 'comment_replied': {
      // 익명으로 쓴 사람은 서버가 이름을 주지 않는다 — 「누군가」로만 말한다. 푸시와 같은 문구다.
      const reply = group.kind === 'comment_replied';
      let head: string;
      if (!named) {
        head = others > 0
          ? translate(reply ? 'notifications.repliedMany' : 'notifications.postCommentedMany', { count })
          : translate(reply ? 'notifications.someoneReplied' : 'notifications.someonePostCommented');
      } else {
        head = others > 0
          ? translate(reply ? 'notifications.repliedByMany' : 'notifications.postCommentedByMany', { name, count: others })
          : translate(reply ? 'notifications.repliedBy' : 'notifications.postCommentedBy', { name });
      }
      const excerpt = group.comment_excerpt?.trim();
      return excerpt ? `${head}: ${excerpt}` : head;
    }
    case 'challenge_ended':
      return translate('notifications.challengeEnded');
    default:
      return translate('notifications.challengeEnded');
  }
}

/**
 * 최신 사건이 위로. 같은 시각이면 group_key 로 갈라 안정적으로 둔다.
 * 없앤 AI 리포트 알림(entry_ai_report_ready)은 보일 곳이 없어 목록에서 뺀다(SOMA-820).
 */
export function sortGroups(groups: readonly NotificationGroup[]): NotificationGroup[] {
  return groups.filter((group) => group.kind !== 'entry_ai_report_ready').sort((a, b) => {
    const at = Date.parse(b.latest_at) - Date.parse(a.latest_at);
    return at !== 0 ? at : b.group_key.localeCompare(a.group_key);
  });
}

/** 배지 표시 문구 — 99를 넘으면 99+ 다. 0이면 배지를 달지 않는다. */
export function badgeText(count: number): string | null {
  if (count <= 0) return null;
  return count > 99 ? '99+' : String(count);
}

export type NotificationTarget =
  | { kind: 'entry'; challengeId: string; entryId: string }
  | { kind: 'challenge'; challengeId: string }
  | { kind: 'post'; postId: string; commentId: string | null }
  | { kind: 'home' }
  | { kind: 'unavailable'; hidden?: true; post?: true };

/**
 * 묶음을 눌렀을 때 갈 곳. 대상이 보이지 않으면 안내만 한다. 없앤 AI 리포트 알림(옛 알림이 남아 있을 수 있다)은
 * 그 챌린지 화면으로, 챌린지를 모르면 홈으로 보낸다(SOMA-820).
 */
export function targetOf(group: NotificationGroup): NotificationTarget {
  if (group.kind === 'entry_ai_report_ready') {
    return group.challenge_id ? { kind: 'challenge', challengeId: group.challenge_id } : { kind: 'home' };
  }
  if (group.kind === 'post_commented' || group.kind === 'comment_replied') {
    // 삭제·숨김·차단으로 볼 수 없으면 서버가 target_available=false 를 준다 — 내용 없이 안내만 한다.
    return group.target_available && group.post_id
      ? { kind: 'post', postId: group.post_id, commentId: group.community_comment_id ?? null }
      : { kind: 'unavailable', post: true };
  }
  if (!group.target_available) return group.target_hidden ? { kind: 'unavailable', hidden: true } : { kind: 'unavailable' };
  if (group.kind === 'challenge_ended') {
    return group.challenge_id ? { kind: 'challenge', challengeId: group.challenge_id } : { kind: 'unavailable' };
  }
  return group.challenge_id && group.entry_id
    ? { kind: 'entry', challengeId: group.challenge_id, entryId: group.entry_id }
    : { kind: 'unavailable' };
}

/** 알림 대상을 열 수 없을 때의 안내. 게시판 알림이면 글이라고, 내 참여작이 운영 확인 중이라 숨겨졌으면 그 이유를 말한다. */
export function unavailableMessage(target?: { hidden?: true; post?: true }): string {
  if (target?.post) return translate('notifications.unavailablePost');
  return translate(target?.hidden ? 'notifications.unavailableHidden' : 'notifications.unavailable');
}

/** 묶음을 읽음으로 표시한 목록(화면이 바로 반영한다). */
export function markGroupRead(
  groups: readonly NotificationGroup[],
  groupKey: string,
): NotificationGroup[] {
  return groups.map((group) => (group.group_key === groupKey ? { ...group, read: true } : group));
}

/**
 * "모두 읽음"은 요청 시각까지의 것만 읽음으로 바꾼다 — 그 뒤 도착한 알림은 읽지 않음으로 남는다.
 */
export function markAllRead(
  groups: readonly NotificationGroup[],
  before: { at: string; groupKey: string },
): NotificationGroup[] {
  const cutoff = Date.parse(before.at);
  return groups.map((group) => {
    const at = Date.parse(group.latest_at);
    const older = at < cutoff || (at === cutoff && group.group_key <= before.groupKey);
    return older ? { ...group, read: true } : group;
  });
}

/** 챌린지·게시판 알림 토글이 꺼져 있으면 알림함 머리에 그렇게 알린다(알림함에는 쌓인다). */
export function toggleOffNotice(enabled: boolean): string | null {
  return enabled ? null : translate('notifications.pushOff');
}

export type ChallengePushTarget = { groupKey: string } | { notificationId: string };

/**
 * 푸시를 눌렀을 때 — 잠금 화면 문구에는 이름·본문이 없고 알림 식별자만 있다. 그 식별자로
 * 알림함을 열어 대상으로 간다.
 */
export function challengePushTarget(data: unknown): ChallengePushTarget | null {
  if (data === null || typeof data !== 'object') return null;
  const payload = data as { kind?: unknown; type?: unknown; group_key?: unknown; notification_id?: unknown };
  const kind = typeof payload.kind === 'string' ? payload.kind : payload.type;
  if (kind !== 'challenge_notification') return null;
  if (typeof payload.group_key === 'string' && payload.group_key) return { groupKey: payload.group_key };
  if (typeof payload.notification_id === 'string' && payload.notification_id) {
    return { notificationId: payload.notification_id };
  }
  return null;
}

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/**
 * 하루 조회 요약 푸시(SOMA-958, kind=entry_views_daily)를 눌렀을 때 열 화면 — 그날 가장 많은 사람이 본 참여작.
 * /entry/{id} 가 노출 조건을 다시 확인하고 그 참여작부터 피드를 연다. 참여작이 없으면 챌린지 탭이다. 다른 푸시는 null.
 */
export function viewDigestTarget(data: unknown): string | null {
  if (data === null || typeof data !== 'object') return null;
  const payload = data as { kind?: unknown; type?: unknown; entry_id?: unknown };
  const kind = typeof payload.kind === 'string' ? payload.kind : payload.type;
  if (kind !== 'entry_views_daily') return null;
  const entry = typeof payload.entry_id === 'string' && UUID_RE.test(payload.entry_id) ? payload.entry_id : null;
  return entry ? '/entry/' + encodeURIComponent(entry) : '/challenges';
}

/**
 * 게시판 댓글·답글 푸시(SOMA-1304)를 눌렀을 때 열 화면 — 그 글을 열고 새 댓글로 간다. 글·댓글이 지워졌거나 가려졌으면 글 화면이 그렇게
 * 알린다(내용은 서버가 주지 않는다). 챌린지 푸시와 같은 type 으로 오므로 kind 로 가른다. 다른 푸시는 null.
 */
export function communityPushPath(data: unknown): string | null {
  if (data === null || typeof data !== 'object') return null;
  const payload = data as { kind?: unknown; post_id?: unknown; community_comment_id?: unknown };
  if (payload.kind !== 'post_commented' && payload.kind !== 'comment_replied') return null;
  if (typeof payload.post_id !== 'string' || !UUID_RE.test(payload.post_id)) return null;
  const comment =
    typeof payload.community_comment_id === 'string' && UUID_RE.test(payload.community_comment_id) ? payload.community_comment_id : null;
  return `/community-post?id=${encodeURIComponent(payload.post_id)}${comment ? `&commentId=${encodeURIComponent(comment)}` : ''}`;
}
