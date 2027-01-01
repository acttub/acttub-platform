/**
 * 대화방마다 쓰던 글과 아직 서버에 닿지 않은 말풍선. 화면을 나갔다 와도 남도록 화면 밖에 둔다.
 * 메시지 본문이 기기에 남지 않게 메모리에만 두고, 로그아웃과 탈퇴 때 비운다(local-account-wipe).
 */
import type { PendingMessage } from './messages.ts';

export type MessageBox = { readonly draft: string; readonly pending: readonly PendingMessage[] };

const EMPTY: MessageBox = { draft: '', pending: [] };
const boxes = new Map<string, MessageBox>();
const listeners = new Set<() => void>();

export function messageBox(conversationId: string | null): MessageBox {
  return (conversationId && boxes.get(conversationId)) || EMPTY;
}

export function changeMessageBox(conversationId: string, change: (box: MessageBox) => Partial<MessageBox>): void {
  const box = messageBox(conversationId);
  boxes.set(conversationId, { ...box, ...change(box) });
  listeners.forEach((listener) => listener());
}

export function subscribeMessageBoxes(listener: () => void): () => void {
  listeners.add(listener);
  return () => void listeners.delete(listener);
}

export function resetMessageBoxes(): void {
  boxes.clear();
  listeners.forEach((listener) => listener());
}
