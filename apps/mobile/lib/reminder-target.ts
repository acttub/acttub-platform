import { pushId } from './push-open.ts';

/** 연습 알림 가운데 앱이 대상 화면을 찾아 여는 종류(SOMA-862). 찾지 못하면 /reminder-open 이 홈으로 보낸다. */
export type ReminderOpenKind = 'homework' | 'pending_video' | 'unread_script' | 'script_ready';

function openPath(kind: ReminderOpenKind, id: unknown, fallback = '/(tabs)'): string {
  const target = pushId(id);
  return target ? `/reminder-open?kind=${kind}&id=${encodeURIComponent(target)}` : fallback;
}

/**
 * 누른 푸시가 열 화면. 마저 하기 알림과 분석 완료 알림은 서버가 권한을 확인하는 해당 회차로 간다.
 * 연습 알림은 알림이 말한 것을 바로 연다(SOMA-862): 숙제는 그 묶음의 다음 테이크, 안 쓴 영상은 그 영상으로
 * 새 연습, 안 읽은 대본은 그 대본의 리딩 준비, 첫 연습은 예시 대본 고르기. 대상 id 가 없거나 다른 종류면 홈이다.
 * 옛 앱 판은 kind=evening_reminder 만 보고 홈으로 가므로 서버는 kind 를 바꾸지 않는다.
 * 다른 푸시는 null(부르는 쪽이 따로 처리한다).
 */
export function reminderTarget(data: unknown): string | null {
  if (!data || typeof data !== 'object') return null;
  const d = data as Record<string, unknown>;
  if (d.kind === 'analysis_complete' || (d.kind === 'evening_reminder' && d.reminder_kind === 'resume')) {
    const id = pushId(d.practice_id);
    if (id) return '/coach?practiceId=' + encodeURIComponent(id);
    return d.kind === 'analysis_complete' ? null : '/(tabs)';
  }
  // 대본 나누기 완료(SOMA-960) — 나누는 중 화면을 떠났어도 그 대본의 목소리 정하기로 이어 간다.
  if (d.kind === 'script_split_complete') return openPath('script_ready', d.script_id, '/practice?mode=reading');
  // 발음 보고서 완료(SOMA-1169) — 긴 리딩은 채점이 몇 분 걸려 화면을 떠난 사람에게 그 회차의 보고서를 연다.
  if (d.kind === 'pronunciation_report_ready') {
    const sessionId = pushId(d.session_id);
    return sessionId ? '/reading/pronunciation?sessionId=' + encodeURIComponent(sessionId) : '/practice?mode=reading';
  }
  // 새 1:1 메시지(SOMA-1039) — 그 대화를 연다. 대화 id 를 못 읽으면 메시지 목록이다.
  if (d.kind === 'direct_message') {
    const conversationId = pushId(d.conversation_id);
    return conversationId ? '/messages/' + encodeURIComponent(conversationId) : '/messages';
  }
  if (d.kind !== 'evening_reminder') return null;
  switch (d.reminder_kind) {
    case 'homework':
      return openPath('homework', d.practice_id);
    case 'pending_video':
      return openPath('pending_video', d.video_id);
    case 'unread_script':
      return openPath('unread_script', d.script_id);
    case 'first_practice':
    case 'first_nudge':
      return '/reading/sample';
    default:
      return '/(tabs)';
  }
}

/** 연습 알림을 눌렀을 때 남길 계측 값. 연습 알림이 아니면 null. */
export function reminderOpenEvent(data: unknown): Record<string, string> | null {
  if (!data || typeof data !== 'object') return null;
  const d = data as Record<string, unknown>;
  if (d.kind !== 'evening_reminder') return null;
  const target = reminderTarget(data) ?? '';
  return {
    reminder_kind: typeof d.reminder_kind === 'string' ? d.reminder_kind.slice(0, 40) : 'unknown',
    template_id: typeof d.template_id === 'string' ? d.template_id.slice(0, 60) : '',
    target: target.startsWith('/reminder-open') ? 'resolve' : target === '/(tabs)' ? 'home' : target.split('?')[0],
  };
}

export function isReminderOpenKind(value: unknown): value is ReminderOpenKind {
  return value === 'homework' || value === 'pending_video' || value === 'unread_script' || value === 'script_ready';
}
