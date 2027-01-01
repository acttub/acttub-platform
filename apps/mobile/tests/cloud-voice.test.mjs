import assert from 'node:assert/strict';
import test from 'node:test';

import {
  shouldSkipCloudVoiceForLine,
  shouldStopCloudVoiceForSession,
  shouldUseCloudVoice,
} from '../lib/reading/cloud-voice.ts';
import { speechKey } from '../lib/reading/tts/speech-key.ts';

const status = { available: true, consent: 'granted', daily_limit: 300, daily_used: 12, free_until: '2026-11-30T23:59:59+09:00' };

test('고품질 목소리는 설정·가용성·동의·일일 잔여량이 모두 있을 때만 쓴다', () => {
  assert.equal(shouldUseCloudVoice({ enabled: true, status }), true);
  assert.equal(shouldUseCloudVoice({ enabled: false, status }), false);
  assert.equal(shouldUseCloudVoice({ enabled: true, status: { ...status, available: false } }), false);
  assert.equal(shouldUseCloudVoice({ enabled: true, status: { ...status, consent: 'undecided' } }), false);
  assert.equal(shouldUseCloudVoice({ enabled: true, status: { ...status, daily_used: 300 } }), false);
});

test('한도(429)와 쓸 수 없는 회차(503)만 남은 줄까지 막고, 엔진이 못 만든 줄과 거절한 줄은 그 줄만 다시 묻지 않는다', () => {
  const cases = [
    [{ status: 429, code: 'cloud_voice_daily_limit' }, { stop: true, skip: false }],
    [{ status: 503, code: 'cloud_voice_unavailable' }, { stop: true, skip: false }],
    [{ status: 503, code: 'cloud_voice_temporarily_unavailable' }, { stop: false, skip: true }],
    [{ status: 400, code: 'invalid_voice_request' }, { stop: false, skip: true }],
    // 배포 중 앞단이 내는 503처럼 코드가 없는 실패와 네트워크 실패는 다음에 다시 묻는다.
    [{ status: 503 }, { stop: false, skip: false }],
    [{ status: 500 }, { stop: false, skip: false }],
    [new Error('offline'), { stop: false, skip: false }],
  ];
  for (const [error, want] of cases) {
    assert.deepEqual({ stop: shouldStopCloudVoiceForSession(error), skip: shouldSkipCloudVoiceForLine(error) }, want, JSON.stringify(error));
  }
});

test('클라우드와 기기 음성 캐시 키는 같은 대사여도 섞이지 않는다', () => {
  const base = { text: '여기 있을 줄 알았어.', locale: 'ko', preset: 'F1', variant: 'fp32', steps: 8, speed: 1 };
  assert.notEqual(speechKey({ ...base, source: 'device' }), speechKey({ ...base, source: 'cloud' }));
});

test('고품질 목소리 키는 WAV를 두 번 싸던 0.1.2 첫 판의 파일을 다시 쓰지 않는다', () => {
  const base = { text: '여기 있을 줄 알았어.', locale: 'ko', preset: 'F1', variant: 'fp32', steps: 8, speed: 1 };
  // 그 판의 키는 원문 끝에 'cloud'를 붙여 지었다 — 기기 키 원문 끝에 ' cloud'를 덧대면 똑같이 나온다.
  const firstRelease = speechKey({ ...base, speed: '1 cloud', source: 'device' });
  assert.notEqual(speechKey({ ...base, source: 'cloud' }), firstRelease);
});

test('consentBodyWithoutTitle: 시트가 제목을 따로 보여 주므로 문서 첫 줄의 # 제목은 뗀다', async () => {
  const { consentBodyWithoutTitle } = await import('../lib/reading/cloud-voice.ts');
  assert.equal(consentBodyWithoutTitle('# 대본 리딩 고품질 목소리 동의 (선택)\n\n시행일: 오늘\n\n## 1. 무엇'), '시행일: 오늘\n\n## 1. 무엇');
  assert.equal(consentBodyWithoutTitle('시행일: 오늘'), '시행일: 오늘');
  assert.equal(consentBodyWithoutTitle('## 소제목은 남긴다'), '## 소제목은 남긴다');
});

test('남은 하루 한도로 이번 회차 상대 대사를 다 못 읽으면 서버 음성을 쓰지 않는다(SOMA-912)', () => {
  const status = { available: true, free_until: null, consent: 'granted', daily_limit: 300, daily_used: 100 };
  assert.equal(shouldUseCloudVoice({ enabled: true, status, lines: 200 }), true);
  assert.equal(shouldUseCloudVoice({ enabled: true, status, lines: 201 }), false);
});
