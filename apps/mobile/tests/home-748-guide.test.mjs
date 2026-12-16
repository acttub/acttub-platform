import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const src = (p) => readFileSync(new URL(`../${p}`, import.meta.url), 'utf8');

test('첫 연습 끝 홈 안내는 하단 연습 탭 한 곳만 비추고, 챌린지·프로필 탭을 순서대로 소개하지 않는다(SOMA-1292)', () => {
  const home = src('app/(tabs)/index.tsx');
  // 마친 기능(리딩·촬영·코칭)에 맞춘 한 단계 — lib/guide-spotlight firstDoneStep.
  assert.match(home, /firstDoneStep\(doneKind\)/);
  assert.doesNotMatch(home, /TARGET\.tabChallenge|TARGET\.tabProfile|spotChallengeTab|spotProfileTab/);

  const layout = src('app/(tabs)/_layout.tsx');
  assert.match(layout, /useSpotlightTarget\(TARGET\.tabReading\)/);
  assert.doesNotMatch(layout, /TARGET\.tabChallenge|TARGET\.tabProfile/);

  const ko = src('locales/ko.ts');
  assert.match(ko, /spotDoneReadBody: '방금 읽은 대본으로 촬영해 볼까요\? 아래 ‘연습’에서 이어갈 수 있어요\.'/);
  assert.match(ko, /spotDoneShootBody: '방금 찍은 영상으로 코칭도 받을 수 있어요\. 아래 ‘연습’에서 시작해 보세요\.'/);
  assert.match(ko, /spotDoneCoachBody: '코칭에서 찾은 점을 반영해 다시 연습해 볼까요\? 아래 ‘연습’에서 이어갈 수 있어요\.'/);
  assert.doesNotMatch(ko, /spotChallengeTab|spotProfileTab|spotReadingTab/);
});
