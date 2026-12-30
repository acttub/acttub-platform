import AsyncStorage from '@react-native-async-storage/async-storage';
import { Directory, Paths } from 'expo-file-system';
import * as FileSystem from 'expo-file-system/legacy';

import { ACCOUNT_CACHE_DIRECTORIES, RECORDING_DIRECTORIES, createDeviceFileLedger, isRecordingFileName, isVideoFileName } from './device-files';
import { isSpeechFileOfScript, voiceFilesToDrop } from './reading/tts/speech-file';

/**
 * 이 기기에 만든 계정 자료 파일(account.withdraw). 무엇을 언제 지우는지는 device-files 가 정하고,
 * 여기는 저장소와 실제 파일 삭제를 넣어 준다.
 */

/** 없는 파일이어도 던지지 않는다. 앱 밖의 파일이라 지울 수 없으면 던진다. */
export function deleteDeviceFile(uri: string): Promise<void> {
  return FileSystem.deleteAsync(uri, { idempotent: true });
}

const ledger = createDeviceFileLedger({
  storage: AsyncStorage,
  deleteFile: deleteDeviceFile,
  fileExists: async (uri) => (await FileSystem.getInfoAsync(uri)).exists,
});

/** 올리려고 만든 임시 파일(줄인 사진·영상). 다 쓰면 discardDeviceFiles 로 지운다. */
export const trackTemporaryDeviceFile = ledger.trackTemporary;
/** 고르거나 찍은 영상의 원본 복사본. 코치 화면이 다시 틀기 때문에 두었다가 탈퇴 때 지운다. */
export const keepDeviceFile = ledger.keep;
export const discardDeviceFiles = ledger.discard;
/** 앱을 켤 때 부른다 — 앞선 실행이 죽어 남긴 임시 파일을 지운다. */
export const sweepDeviceFiles = ledger.sweep;
/** 탈퇴 — 장부의 파일을 전부 지운다. */
export const purgeDeviceFiles = ledger.purge;

/** 캐시 폴더에서 이름이 맞는 파일과, `folders` 안의 파일 전부. 없거나 못 읽는 폴더는 빈 것으로 본다. */
async function listCacheFiles(matches: (name: string) => boolean, folders: readonly string[]): Promise<string[]> {
  const root = FileSystem.cacheDirectory;
  if (!root) return [];
  const namesIn = (directory: string) => FileSystem.readDirectoryAsync(directory).catch((): string[] => []);
  const inFolders = await Promise.all(folders.map(async (folder) => (await namesIn(`${root}${folder}/`)).map((name) => `${root}${folder}/${name}`)));
  return [...(await namesIn(root)).filter(matches).map((name) => root + name), ...inFolders.flat()];
}

/** 탈퇴 때 지울 캐시 파일 — 읽어 준 목소리, 내 대사 녹음, 찍거나 고른 영상·사진, 고른 대본. */
export function listAccountCacheFiles(): Promise<string[]> {
  return listCacheFiles((name) => name.startsWith('reading-') || isRecordingFileName(name) || isVideoFileName(name), ACCOUNT_CACHE_DIRECTORIES);
}

/** 내 대사 녹음 파일들. 아직 못 올린 것도 들어 있다. */
export function listRecordingFiles(): Promise<string[]> {
  return listCacheFiles(isRecordingFileName, RECORDING_DIRECTORIES);
}

/** 앱을 켤 때 부른다 — 리딩 목소리 파일이 상한을 넘으면 오래된 것부터 지운다. 실패하면 다음에 켤 때 다시 한다. */
export async function trimVoiceFiles(): Promise<void> {
  const directory = FileSystem.cacheDirectory;
  if (!directory) return;
  try {
    const names = (await FileSystem.readDirectoryAsync(directory)).filter((name) => name.startsWith('reading-'));
    const files = await Promise.all(
      names.map(async (name) => {
        const info = await FileSystem.getInfoAsync(directory + name);
        return { name, bytes: info.exists ? info.size : 0, madeAt: info.exists ? info.modificationTime : 0 };
      }),
    );
    for (const name of voiceFilesToDrop(files)) await deleteDeviceFile(directory + name);
  } catch {
    // 캐시라 못 지워도 앱은 그대로 돈다.
  }
}

/** 보관함의 기기 복사본 폴더. 촬영본을 여기에 복사해 두고 업로드 대기 큐가 올린다(practice.record). */
export const LIBRARY_DIRECTORY_NAME = 'archive';

export function libraryDirectory(): Directory {
  const dir = new Directory(Paths.document, LIBRARY_DIRECTORY_NAME);
  try {
    dir.create({ intermediates: true, idempotent: true });
  } catch {
    // 이미 있거나 못 만들면 그대로 — 복사가 실패하면 원본 uri 를 쓴다
  }
  return dir;
}

/** 탈퇴 — 보관함 폴더를 통째로 지운다. 없어도 던지지 않는다. */
export async function purgeLibraryFiles(): Promise<void> {
  try {
    const dir = new Directory(Paths.document, LIBRARY_DIRECTORY_NAME);
    if (dir.exists) dir.delete();
  } catch {
    // 최선 노력 — 탈퇴를 막지 않는다
  }
}

/** 대본 하나를 지울 때 그 대본의 음성도 같이 지운다 (SOMA-547). */
export async function deleteSpeechFilesOfScript(scriptId: string): Promise<void> {
  const directory = FileSystem.cacheDirectory;
  if (!directory) return;
  const names = await FileSystem.readDirectoryAsync(directory).catch(() => [] as string[]);
  await Promise.all(
    names
      .filter((name) => isSpeechFileOfScript(name, scriptId))
      .map((name) => deleteDeviceFile(directory + name).catch(() => undefined)),
  );
}
