import assert from 'node:assert/strict';
import test from 'node:test';

import {
  BLOCKAGE_NOTE_MAX,
  SCENE_MAX,
  blockageNoteOverflow,
  buildContinueBody,
  buildStartBody,
  emptyBlockageDraft,
  emptySceneDraft,
  sceneOverflow,
} from '../lib/practice/start.ts';

test('practice.start: 영상만 고르고 시작하면 장면은 빈 문자열, 막힘은 그 외/그 외다', () => {
  const body = buildStartBody({
    requestId: 'req-1',
    videoId: 'video-1',
    scene: emptySceneDraft,
    blockage: emptyBlockageDraft,
  });

  assert.deepEqual(body, {
    request_id: 'req-1',
    video_id: 'video-1',
    scene: { situation: '', character: '', goal: '' },
    blockage: { category: '그 외', detail: '그 외', note: null },
  });
});

test('practice.start: 상황과 막힘(표현 › 감정)을 적으면 저장값이 그대로다', () => {
  const body = buildStartBody({
    requestId: 'req-2',
    videoId: 'video-2',
    scene: { situation: ' 이별 직후 카페 ', character: '참는 사람', goal: '' },
    blockage: { category: '표현', detail: '감정', note: '  마지막 대사가 붕 떠요  ' },
  });

  assert.equal(body.scene.situation, '이별 직후 카페');
  assert.equal(body.scene.goal, '');
  assert.deepEqual(body.blockage, { category: '표현', detail: '감정', note: '마지막 대사가 붕 떠요' });
});

test('practice.start: 상황 300자는 보내고 301자는 화면이 먼저 막는다', () => {
  const ok = { ...emptySceneDraft, situation: '가'.repeat(SCENE_MAX) };
  const over = { ...emptySceneDraft, situation: '가'.repeat(SCENE_MAX + 1) };

  assert.equal(sceneOverflow(ok), null);
  assert.equal(sceneOverflow(over), 'situation');
  assert.equal(sceneOverflow({ ...emptySceneDraft, goal: '나'.repeat(SCENE_MAX + 1) }), 'goal');
});

test('practice.start: 막힘 서술 500자는 보내고 501자는 화면이 먼저 막는다', () => {
  assert.equal(blockageNoteOverflow({ ...emptyBlockageDraft, note: '가'.repeat(BLOCKAGE_NOTE_MAX) }), false);
  assert.equal(blockageNoteOverflow({ ...emptyBlockageDraft, note: '가'.repeat(BLOCKAGE_NOTE_MAX + 1) }), true);
});

test('practice.start: 올리기 옵션은 켠 것만 싣는다 — 새 연습과 다음 테이크가 같다', () => {
  const base = { requestId: 'r', videoId: 'v', scene: emptySceneDraft, blockage: emptyBlockageDraft };
  const optionsOf = ({ face_mosaic, purge_video_after_coaching }) => ({ face_mosaic, purge_video_after_coaching });
  for (const build of [buildStartBody, buildContinueBody]) {
    assert.deepEqual(optionsOf(build({ ...base, options: { faceMosaic: true, purgeAfterAnalysis: true } })), { face_mosaic: true, purge_video_after_coaching: true });
    for (const options of [undefined, null, { faceMosaic: false, purgeAfterAnalysis: false }]) {
      const body = build({ ...base, options });
      assert.equal('face_mosaic' in body || 'purge_video_after_coaching' in body, false);
    }
  }
});

test('practice.resume: 다음 테이크 본문은 늘 새로 고른 video_id를 싣는다(SOMA-672)', () => {
  const base = { requestId: 'req-4', scene: emptySceneDraft, blockage: emptyBlockageDraft };

  const fresh = buildContinueBody({ ...base, videoId: 'video-new' });
  assert.equal(fresh.video_id, 'video-new');
  assert.equal(fresh.request_id, 'req-4');
  // 서버는 video_id를 빼면 이전 회차 영상을 쓰지만, 앱은 그 길을 쓰지 않는다.
  assert.equal('video_id' in buildContinueBody({ ...base, videoId: 'video-2' }), true);
});
