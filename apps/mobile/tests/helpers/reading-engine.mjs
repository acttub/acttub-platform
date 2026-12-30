import assert from 'node:assert/strict';
import { mock } from 'node:test';
import { setImmediate } from 'node:timers/promises';

import { stubModules } from './stub-modules.mjs';

/** 한 주소로 불러와 커버리지를 한 번만 센다. 화면을 모두 닫을 때처럼 재생과 모델을 정리한다. */
export function engineLoader(modules) {
  stubModules(modules);
  return async () => {
    const engine = await import('../../lib/reading/tts/engine.ts');
    engine.stop();
    if (!engine.isReady()) return engine;

    mock.timers.enable({ apis: ['setTimeout'] });
    try {
      const leave = engine.hold();
      leave();
      mock.timers.tick(engine.UNLOAD_AFTER_MS);
      await setImmediate();
      assert.equal(engine.isReady(), false, '앞 시험에서 쓴 목소리 모델이 남았다');
    } finally {
      mock.timers.reset();
    }
    return engine;
  };
}
