import assert from 'node:assert/strict';
import test from 'node:test';

import { runTask } from '../lib/run-task.ts';

test('끝까지 가면 true, 던지면 onError 를 기다린 뒤 false 로 풀리고 done 은 늘 마지막에 돈다', async () => {
  const steps = [];
  const done = () => steps.push('done');
  assert.equal(await runTask(async () => void steps.push('run'), () => steps.push('error'), done), true);
  assert.deepEqual(steps.splice(0), ['run', 'done']);

  const failure = new Error('x');
  const onError = async (error) => {
    assert.equal(error, failure);
    await Promise.resolve();
    steps.push('error');
  };
  assert.equal(await runTask(async () => { throw failure; }, onError, done), false);
  assert.deepEqual(steps, ['error', 'done']);
});

test('onError 가 던져도 done 은 돈다', async () => {
  let closed = false;
  await assert.rejects(runTask(async () => { throw new Error('a'); }, () => { throw new Error('b'); }, () => { closed = true; }), /b/);
  assert.equal(closed, true);
});
