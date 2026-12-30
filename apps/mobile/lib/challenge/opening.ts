import type { EntryCard } from '@/lib/challenge/types';

type Opening = EntryCard & { received_at: number };

let tapped: Opening | null = null;

/** 재생 주소가 만들어진 때. 주소에 적힌 서명 시각을 읽고, 없으면 0(오래된 것으로 친다)이다. */
function signedAt(url: string | null): number {
  const at = /[?&]X-Amz-Date=(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})Z/.exec(url ?? '');
  return at ? Date.UTC(+at[1], +at[2] - 1, +at[3], +at[4], +at[5], +at[6]) : 0;
}

/** 카드를 누를 때 부른다. 재생 화면이 목록을 받기 전에 이 카드로 영상을 튼다. */
export function openEntry(entry: Omit<EntryCard, 'is_new'>): void {
  tapped = { is_new: false, ...entry, received_at: signedAt(entry.playback_url) };
}

/** 방금 누른 카드를 한 번만 꺼낸다. 재생 주소가 없거나 9분이 지났으면 쓰지 않는다(주소는 10분이면 닫힌다). */
export function takeOpeningEntry(id: string | undefined): Opening | null {
  const entry = tapped;
  tapped = null;
  return entry && entry.id === id && entry.playback_url && Date.now() - entry.received_at < 9 * 60_000 ? entry : null;
}
