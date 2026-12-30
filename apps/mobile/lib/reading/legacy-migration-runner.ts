import AsyncStorage from '@react-native-async-storage/async-storage';

import { deleteDeviceFile } from '@/lib/account-files';
import { api } from '@/lib/api';
import { migrateLegacyScripts, type LegacyMigrationResult } from '@/lib/reading/legacy-migration';
import { newRequestId } from '@/lib/request-id';
import { getStoredUser } from '@/lib/token-store';

/**
 * 옛 대본 옮기기의 실행 배선(reading.script). 무엇을 어떤 순서로 옮기는지는 legacy-migration 이 정하고,
 * 여기는 저장소·API·파일 삭제를 넣어 준다.
 *
 * 로그인·게이트를 지난 뒤 앱 실행마다 한 번 시도한다. 실패한 대본은 기기에 남아 다음 실행에 다시 한다.
 * 옛 대본에는 주인이 적혀 있지 않아 처음 게이트를 지난 계정의 것으로 본다.
 */
let started = false;
let running: Promise<LegacyMigrationResult> | null = null;

export function runLegacyScriptMigrationOnce(): Promise<LegacyMigrationResult> | null {
  if (started) return running;
  started = true;
  running = migrateLegacyScripts({
    storage: AsyncStorage,
    createScript: (body) => api.createReadingScript(body),
    setMemorization: (lineId, status) => api.setLineMemorization(lineId, status),
    deleteFile: deleteDeviceFile,
    owner: () => getStoredUser()?.id ?? null,
    newRequestId,
  }).catch(() => ({ moved: 0, memorized: 0, limited: 0, failed: 0 }));
  return running;
}
