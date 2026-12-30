import assert from 'node:assert/strict';
import test, { beforeEach } from 'node:test';

import { files, share } from './helpers/share-files.mjs';

const {
  canSaveVideo,
  DEFAULT_SHARE_FRAME,
  FRAME_POLL_MS,
  FRAME_WAIT_MS,
  frameLabel,
  isMosaicNotReady,
  prepareShareFile,
  SHARE_FRAMES,
  shareFailureMessage,
  ShareError,
  STORY_VIDEO_MAX_BYTES,
} = share;

const mine = { id: 'e1', is_mine: true, published_at: null, playback_url: 'https://v/1.mp4' };

let clock;
let waited;
beforeEach((t) => {
  clock = 0;
  t.mock.method(Date, 'now', () => clock);
  t.mock.method(globalThis, 'setTimeout', (run, ms) => {
    waited.push(ms);
    clock += ms;
    run();
  });
});

function fakeFrames(responses, { size = 10 } = {}) {
  waited = [];
  const calls = { requested: [], downloaded: [], removed: [], waited };
  files.requestShareFrame = async (entryId, frame) => {
    calls.requested.push(`${entryId}:${frame}`);
    const next = responses.shift();
    if (next instanceof Error) throw next;
    return next;
  };
  files.download = async (url) => {
    calls.downloaded.push(url);
    return { uri: `file://${url.split('/').pop()}`, size };
  };
  files.remove = (uri) => calls.removed.push(uri);
  return calls;
}

const isOpen = () => true;

test('프레임: 흰색·파랑·검정·없음 순서이고 기본은 흰색이다', () => {
  assert.deepEqual([...SHARE_FRAMES], ['white', 'blue', 'black', 'none']);
  assert.equal(DEFAULT_SHARE_FRAME, 'white');
  assert.deepEqual(SHARE_FRAMES.map(frameLabel), ['흰색', '파랑', '검정', '없음']);
});

test('프레임: 고르기는 영상이 나가는 길(내 참여작·재생 주소)이 있을 때만 보인다', () => {
  assert.equal(canSaveVideo(mine), true);
  assert.equal(canSaveVideo({ ...mine, is_mine: false }), false);
  assert.equal(canSaveVideo({ ...mine, playback_url: null }), false);
});

test('프레임: 없음이면 서버에 묻지 않고 재생 주소의 영상을 그대로 받는다', async () => {
  const calls = fakeFrames([]);
  assert.equal(await prepareShareFile(mine, 'none', isOpen), 'file://1.mp4');
  assert.deepEqual(calls.requested, []);
  assert.deepEqual(calls.downloaded, ['https://v/1.mp4']);
});

test('프레임: 만드는 동안 간격을 두고 다시 묻고, 준비되면 프레임 영상을 받는다', async () => {
  const calls = fakeFrames([
    { status: 'rendering', video_url: null },
    { status: 'rendering', video_url: null },
    { status: 'ready', video_url: 'https://f/framed.mp4' },
  ]);
  assert.equal(await prepareShareFile(mine, 'blue', isOpen), 'file://framed.mp4');
  assert.deepEqual(calls.requested, ['e1:blue', 'e1:blue', 'e1:blue']);
  assert.deepEqual(calls.waited, [FRAME_POLL_MS, FRAME_POLL_MS]);
  assert.deepEqual(calls.downloaded, ['https://f/framed.mp4']);
});

test('프레임: 서버가 failed 를 주면 frame_failed 이고 원본으로 대신 받지 않는다', async () => {
  const calls = fakeFrames([{ status: 'rendering', video_url: null }, { status: 'failed', video_url: null }]);
  await assert.rejects(prepareShareFile(mine, 'white', isOpen), (e) => e instanceof ShareError && e.kind === 'frame_failed');
  assert.deepEqual(calls.downloaded, []);
  assert.equal(shareFailureMessage('frame_failed'), '프레임을 넣지 못했어요. 다시 해 주세요.');
});

test('프레임: 기다리는 동안 연결이 끊기거나 서버가 잠깐 막혀도 한도 안에서 다시 묻는다', async () => {
  const calls = fakeFrames([
    { status: 'rendering', video_url: null },
    Object.assign(new Error('offline'), { name: 'NetworkError' }),
    Object.assign(new Error('bad gateway'), { status: 502 }),
    { status: 'ready', video_url: 'https://f/framed.mp4' },
  ]);
  assert.equal(await prepareShareFile(mine, 'white', isOpen), 'file://framed.mp4');
  assert.deepEqual(calls.waited, [FRAME_POLL_MS, FRAME_POLL_MS, FRAME_POLL_MS]);

  const down = fakeFrames(Array.from({ length: FRAME_WAIT_MS / FRAME_POLL_MS + 5 }, () => Object.assign(new Error('offline'), { name: 'NetworkError' })));
  await assert.rejects(prepareShareFile(mine, 'white', isOpen), (e) => e instanceof ShareError && e.kind === 'frame_failed');
  assert.equal(down.waited.length, FRAME_WAIT_MS / FRAME_POLL_MS);
});

test('프레임: 서버가 거절하면 다시 묻지 않고 frame_failed 다', async () => {
  const calls = fakeFrames([Object.assign(new Error('gone'), { status: 404 })]);
  await assert.rejects(prepareShareFile(mine, 'black', isOpen), (e) => e instanceof ShareError && e.kind === 'frame_failed');
  assert.deepEqual(calls.waited, []);
  assert.deepEqual(calls.downloaded, []);
});

test('프레임: 얼굴 가림이 준비되지 않았으면(422 mosaic_not_ready) mosaic_not_ready 이고 원본을 받지 않는다', async () => {
  const notReady = Object.assign(new Error('mosaic'), { status: 422, code: 'mosaic_not_ready' });
  const calls = fakeFrames([notReady]);
  await assert.rejects(prepareShareFile(mine, 'white', isOpen), (e) => e instanceof ShareError && e.kind === 'mosaic_not_ready');
  assert.deepEqual(calls.downloaded, []);
  assert.equal(isMosaicNotReady(notReady), true);
  assert.equal(isMosaicNotReady(new Error('404')), false);
  assert.equal(shareFailureMessage('mosaic_not_ready'), '얼굴을 가린 영상이 아직 없어요. 챌린지 기록에서 확인해 주세요.');
});

test('프레임: 기다리는 한도를 넘기면 frame_failed 다', async () => {
  const forever = Array.from({ length: FRAME_WAIT_MS / FRAME_POLL_MS + 5 }, () => ({ status: 'rendering', video_url: null }));
  const calls = fakeFrames(forever);
  await assert.rejects(prepareShareFile(mine, 'white', isOpen), (e) => e instanceof ShareError && e.kind === 'frame_failed');
  assert.equal(calls.waited.length, FRAME_WAIT_MS / FRAME_POLL_MS);
  assert.deepEqual(calls.downloaded, []);
});

test('프레임: 재생 주소가 없으면 묻지 않고 no_video, 받은 프레임 영상이 너무 크면 지우고 too_large', async () => {
  const empty = fakeFrames([]);
  await assert.rejects(
    prepareShareFile({ ...mine, playback_url: null }, 'white', isOpen),
    (e) => e instanceof ShareError && e.kind === 'no_video',
  );
  assert.deepEqual(empty.requested, []);

  const big = fakeFrames([{ status: 'ready', video_url: 'https://f/big.mp4' }], { size: STORY_VIDEO_MAX_BYTES + 1 });
  await assert.rejects(prepareShareFile(mine, 'white', isOpen), (e) => e instanceof ShareError && e.kind === 'too_large');
  assert.deepEqual(big.removed, ['file://big.mp4']);
});

test('프레임을 기다리다 공유창이 닫히면 한 번만 묻고 중단한다', async () => {
  const calls = fakeFrames([{ status: 'rendering', video_url: null }]);
  await assert.rejects(prepareShareFile(mine, 'white', () => clock < FRAME_POLL_MS), /closed/);
  assert.deepEqual(calls.requested, ['e1:white']);
  assert.deepEqual(calls.waited, [FRAME_POLL_MS]);
  assert.deepEqual(calls.downloaded, []);
});
