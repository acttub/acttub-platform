import { memoryStorage, stubModules } from './stub-modules.mjs';

/** 앱의 저장소와 서버, 계정, 파일만 바꾼다. 요청 id는 실행기 시험에서 실물을 쓴다. */
export function installLegacyRunnerFakes() {
  const memory = memoryStorage();
  const s = {
    storage: memory.values, setFails: false, created: [], memorized: [], deleted: [],
    owner: 'user-a',
    device: {
      ...memory,
      async setItem(key, value) {
        if (s.setFails) throw new Error('disk full');
        await memory.setItem(key, value);
      },
    },
    api: {
      async createReadingScript(body) {
        s.created.push(body);
        return { id: 'srv1', lines: body.lines.map((l) => ({ id: 'srv_l' + l.ordinal, ordinal: l.ordinal, kind: l.kind })) };
      },
      async setLineMemorization(lineId, status) { s.memorized.push([lineId, status]); },
    },
    async deleteFile(uri) { s.deleted.push(uri); },
  };
  globalThis.legacyPhone = s;
  stubModules({
    '@react-native-async-storage/async-storage': 'export default globalThis.legacyPhone.device;',
    '@/lib/token-store': 'export const getStoredUser = () => ({ id: globalThis.legacyPhone.owner });',
    '@/lib/account-files': 'export const deleteDeviceFile = uri => globalThis.legacyPhone.deleteFile(uri);',
    '@/lib/api': 'export const api = globalThis.legacyPhone.api;',
  });
  return s;
}

export const LEGACY_SCRIPT = {
  id: 'old1',
  title: '옥상, 밤',
  roles: ['윤서', '태오'],
  lines: [
    { type: 'dialogue', role: '윤서', text: '여기 있을 줄 알았어.' },
    { type: 'dialogue', role: '태오', text: '어떻게 알았어.' },
  ],
  memorized: [1],
  recordings: [{ uri: 'file:///old/rec1.m4a' }],
};
