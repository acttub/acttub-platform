import { stubModules } from './stub-modules.mjs';

// 공유 규칙과 기다리는 코드는 실제로 돌리고 서버와 파일 입출력만 대신한다.
export const files = {};
globalThis.__shareFiles = files;
stubModules({
  '@/lib/api': 'export const api = globalThis.__shareFiles;',
  './share-files.ts': `
    export const downloadShareVideo = url => globalThis.__shareFiles.download(url);
    export const removeShareFile = uri => globalThis.__shareFiles.remove(uri);
  `,
});

export const share = await import('../../lib/challenge/share.ts');
