import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const src = (p) => readFileSync(new URL(`../${p}`, import.meta.url), 'utf8');

test('challenge-play: 영상 갈아끼우기는 replaceAsync — replace 는 iOS 에서 주 스레드로 불러와 화면이 멈출 수 있다(SOMA-713)', () => {
  const players = src('hooks/use-feed-players.ts');
  for (const text of [src('app/challenge-play.tsx'), players]) assert.doesNotMatch(text, /\b(?:player|into|spare|each|one|two)\.replace\(/);
  assert.match(players, /into\.replaceAsync\(uri\)/);
  assert.match(players, /put\(each, null\)/);
});
