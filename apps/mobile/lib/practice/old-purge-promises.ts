import AsyncStorage from '@react-native-async-storage/async-storage';

import { api } from '@/lib/api';
import { DAY_MS } from '@/lib/kst';

/**
 * 옛 앱이 기기에만 적어 둔 「분석 끝나면 영상 바로 지우기」 약속(회차 id → 영상 id)을 지킨다. 지금 앱은 시작할 때 서버에
 * 맡긴다(practice.start `purge_video_after_coaching`). 서버와 같이 대화가 닫혔거나 하루가 지나면 파일을 파기한다.
 * 실패하면 적어 둔 채로 남겨 다음에 다시 시도한다. 기기 사본은 forgetRemovedVideos 가 지운다.
 */
const KEY = 'acttub.practice.purgeAfterAnalysis';

export async function keepOldPurgePromises(): Promise<void> {
  const raw = await AsyncStorage.getItem(KEY);
  if (!raw) return;
  const left = { ...(JSON.parse(raw) as Record<string, string>) };
  for (const [practiceId, videoId] of Object.entries(left)) {
    try {
      const practice = await api.getPractice(practiceId);
      const due = practice.conversation_status === 'closed' || Date.parse(practice.created_at) < Date.now() - DAY_MS;
      if (!due) continue;
      await api.purgeVideoFile(videoId);
      delete left[practiceId];
    } catch {
      // 404 도 남긴다 — 이 폰에서 전에 쓰던 다른 계정의 약속일 수 있다. 그 계정으로 돌아오면 지킨다.
    }
  }
  if (Object.keys(left).length === 0) await AsyncStorage.removeItem(KEY);
  else await AsyncStorage.setItem(KEY, JSON.stringify(left));
}
