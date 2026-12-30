import { saveSetting, type SettingsStore } from '../device-settings.ts';
import { deviceStorage } from '../device-storage.ts';

/**
 * 자동 넘김 안내 팝업(R9.8 「말이 끝나면 저절로 넘어가요」, reading.session)은 회차를 시작할 때마다 뜨고
 * [다시 보지 않기]를 누르면 이 기기에서 다시 뜨지 않는다. 설정의 「가이드 다시 보기」가 이 표시를 지운다(guide-state).
 */
export const AUTO_ADVANCE_TIP_KEY = 'acttub.reading.autoAdvanceTipHidden';

/** 첫 리딩 안내(pen 「리딩 실행 · 처음」, SOMA-748) — 한 번 다 보거나 리딩을 끝까지 하면 다시 띄우지 않는다. */
export const FIRST_READING_GUIDE_KEY = 'acttub.reading.firstGuideSeen';

// 표시가 없으면 보여 주되 기기에서 읽지 못한 경우에는 매번 띄우지 않도록 본 것으로 친다.
async function seen(key: string, storage: SettingsStore): Promise<boolean> {
  try {
    return (await storage.getItem(key)) === '1';
  } catch {
    return true;
  }
}

export const isAutoAdvanceTipHidden = (storage: SettingsStore = deviceStorage()) => seen(AUTO_ADVANCE_TIP_KEY, storage);
export const hideAutoAdvanceTip = (storage: SettingsStore = deviceStorage()) => saveSetting(AUTO_ADVANCE_TIP_KEY, '1', storage);
export const hasSeenFirstReadingGuide = () => seen(FIRST_READING_GUIDE_KEY, deviceStorage());
export const markFirstReadingGuideSeen = () => saveSetting(FIRST_READING_GUIDE_KEY, '1');
