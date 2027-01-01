import { api } from '@/lib/api';
import { type KeptMode, readKept } from '@/lib/kept-reads';

/**
 * 화면에 그릴 답을 부르는 api. 남은 답이 있으면 먼저 주고 뒤에서 새로 받는다(lib/kept-reads). 화면은 useKeptChange 로 새 답을 받는다.
 * 답을 보고 무엇을 할지 정하는 자리와 고치는 화면에서는 `api` 를 쓴다.
 */
export const screenApi = keptApi('screen');

/** 방금(1.5초 안) 미리 받은 답만 쓰는 api. 답을 보고 무엇을 할지 정하는 자리에서 미리 받기를 함께 쓸 때다. */
export const aheadApi = keptApi('ahead');

function keptApi(how: KeptMode): typeof api {
  return new Proxy({} as typeof api, {
    get: (_, name) => (...args: unknown[]) => readKept(how, () => (api as Record<string | symbol, any>)[name](...args)),
  });
}
