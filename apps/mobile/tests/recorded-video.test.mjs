import assert from 'node:assert/strict';
import test from 'node:test';

import { peekRecordedVideo, setRecordedVideo, takeRecordedVideo } from '../lib/recorded-video.ts';
import { initialPickedVideo, setPickedVideo, takePickedVideo } from '../lib/practice/picked-video.ts';
import { setRecordScript, takeRecordScript } from '../lib/practice/record-script.ts';
import { setContinueOrigin, takeContinueOrigin } from '../lib/practice/session-state.ts';

test('SOMA-477: 넣은 촬영 결과를 그대로 꺼낸다', () => {
  setRecordedVideo({ uri: 'file:///take1.mov', durationMs: 42000, name: 'take1.mov' });
  const v = takeRecordedVideo();
  assert.equal(v?.uri, 'file:///take1.mov');
  assert.equal(v?.durationMs, 42000);
});

test('SOMA-477: 한 번 꺼내면 비워진다(두 번 소비 금지)', () => {
  setRecordedVideo({ uri: 'file:///take2.mov', durationMs: null, name: 'take2.mov' });
  assert.ok(takeRecordedVideo());
  assert.equal(takeRecordedVideo(), null);
});

test('SOMA-477: 넣은 적 없으면 null', () => {
  // 앞 테스트에서 이미 비워진 상태
  assert.equal(takeRecordedVideo(), null);
});

test('촬영 미리보기와 연습 준비는 서로의 영상·대본·이어하기 출처를 꺼내지 않는다', () => {
  const recorded = { uri: 'file:///camera.mov', durationMs: 3000, name: 'camera.mov' };
  const picked = { videoId: 'v', pendingId: null, uri: null, playbackUrl: null, durationMs: 5000 };
  const script = { title: '창가', lines: [{ kind: 'direction', speaker: null, text: '돌아선다', mine: false }] };
  const origin = { kind: 'group', rootId: 'r', practiceId: 'p' };
  setRecordedVideo({ ...recorded, uri: 'file:///old.mov' });
  setPickedVideo(picked);
  setRecordScript(script);
  setContinueOrigin(origin);
  setRecordedVideo(recorded);

  assert.equal(peekRecordedVideo(), recorded);
  assert.equal(initialPickedVideo(false), picked);
  assert.equal(takeRecordScript(), script);
  assert.equal(takeContinueOrigin(), origin);
  assert.equal(takeRecordedVideo(), recorded);
  assert.equal(takePickedVideo(), picked);
  assert.equal(takeRecordScript(), null);
  assert.equal(takeContinueOrigin(), null);
  assert.equal(peekRecordedVideo(), null);
  assert.equal(takePickedVideo(), null);
});

test('빈 대본이나 선택 취소 뒤에는 앞서 고른 대본을 촬영 화면에 주지 않는다', () => {
  const script = { title: '봄', lines: [{ kind: 'scene', speaker: null, text: '아침', mine: false }] };
  for (const next of [null, { title: '가을', lines: [] }]) {
    setRecordScript(script);
    setRecordScript(next);
    assert.equal(takeRecordScript(), null);
  }
});
