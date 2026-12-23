/**
 * 연습 탭 맨 위 액티 권유 한 마디(SOMA-1299, 시안 SOMA-1250 D안).
 * 마지막으로 다룬 대본과 그 단계(lib/practice/scene-takes 의 practiceStepOf·lastHandledScript — 대본 줄의 상태·글자 버튼과 같은 판정)를
 * 받아 권하는 말과 버튼 글의 번역 키를 고른다. 대본이 없거나 다룬 대본이 없으면 새 대본으로 시작하자고 한다.
 */
import type { PracticeStep } from './scene-takes.ts';

export type SuggestKind = 'start' | PracticeStep;

export type SuggestInput = {
  title: string;
  step: PracticeStep;
  /** 리딩 중인 회차의 진행(받아 둔 회차가 있을 때만). */
  progress: { done: number; total: number } | null;
  /** 끝낸 리딩 회차 수(모르면 0). */
  readCount: number;
} | null;

export type Suggestion = {
  kind: SuggestKind;
  /** 권하는 말의 번역 키와 채울 값. */
  message: string;
  params: Record<string, string | number>;
  /** 첫 버튼 글의 번역 키 — 대본 줄의 글자 버튼과 같은 말을 쓴다(리딩 중만 「이어서 읽기」). */
  action: string;
};

export function practiceSuggestion(input: SuggestInput): Suggestion {
  if (!input) return { kind: 'start', message: 'practiceTab.suggestStart', params: {}, action: 'practiceTab.suggestStartGo' };
  const { title, step } = input;
  if (step === 'reading') {
    const { progress } = input;
    return progress
      ? { kind: step, message: 'practiceTab.suggestReadingProgress', params: { title, done: progress.done, total: progress.total }, action: 'practiceTab.suggestReadingGo' }
      : { kind: step, message: 'practiceTab.suggestReading', params: { title }, action: 'practiceTab.suggestReadingGo' };
  }
  if (step === 'read') {
    return input.readCount > 0
      ? { kind: step, message: 'practiceTab.suggestRead', params: { title, count: input.readCount }, action: 'practiceTab.rowGoShoot' }
      : { kind: step, message: 'practiceTab.suggestReadDone', params: { title }, action: 'practiceTab.rowGoShoot' };
  }
  if (step === 'shot') return { kind: step, message: 'practiceTab.suggestShot', params: { title }, action: 'practiceTab.rowGoCoach' };
  return { kind: step, message: 'practiceTab.suggestCoached', params: { title }, action: 'practiceTab.rowGoAgain' };
}
