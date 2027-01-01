import { translate as t } from '../i18n.ts';

/** 차례 칩(화면의 지금 줄 위 작은 표시)의 아이콘과 글. bars 는 듣는 중 막대. */
export type TurnChip = { icon: 'volume-2' | 'pause' | 'book-open' | 'check' | 'mic-off' | 'bars' | 'mic' | 'clock'; label: string };

export function turnChip(input: {
  hold: 'tip' | 'mask_sheet' | 'guide' | null;
  paused: boolean;
  /** 전화·이어폰 뽑힘으로 소리가 끊겨 멈췄다(R9.18 변형). */
  interrupted: boolean;
  myTurn: boolean;
  textOnly: boolean;
  turnDone: boolean;
  turnNote: null | 'silence' | 'limit';
  listening: boolean;
  /** 핸즈프리(SOMA-954) — 내 차례에 마이크 없이 쉬고 넘어간다. */
  handsFree?: boolean;
  monologue?: boolean;
}): TurnChip {
  if (input.monologue) {
    // 독백은 한 번에 끝까지 녹음한다. 시작 전과 멈춘 동안에만 막대를 숨긴다.
    if (input.hold === 'tip') return { icon: input.paused ? 'pause' : 'mic', label: t('reading.chipBeforeStart') };
    if (input.paused) return { icon: 'pause', label: t('reading.pause') };
    return input.listening
      ? { icon: 'bars', label: t('reading.monologueRecording') }
      : { icon: 'mic', label: t('reading.chipMicOpening') };
  }
  if (input.hold === 'tip') return { icon: 'volume-2', label: t('reading.chipBeforeStart') };
  if (input.paused) return { icon: 'pause', label: t(input.interrupted ? 'reading.interruptedChip' : 'reading.pause') };
  if (!input.myTurn) {
    return input.textOnly ? { icon: 'book-open', label: t('reading.chipTextOnly') } : { icon: 'volume-2', label: t('reading.chipReading') };
  }
  if (input.turnDone && input.turnNote !== 'limit') return { icon: 'check', label: t('reading.spokenDone') };
  if (input.hold === 'mask_sheet' || input.hold === 'guide') return { icon: 'pause', label: t('reading.chipHold') };
  if (input.handsFree) return { icon: 'clock', label: t('reading.chipHandsFree') };
  if (input.turnNote === 'limit') return { icon: 'mic-off', label: t('reading.chipLimit') };
  if (input.listening) return { icon: 'bars', label: t('reading.listening') };
  return { icon: 'mic', label: t('reading.chipMicOpening') };
}
