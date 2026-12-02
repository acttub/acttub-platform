import assert from 'node:assert/strict';
import test from 'node:test';

import { ApiError, NetworkError, RequestAbortError } from '../lib/api-request.ts';
import { maintenanceLifted, maintenanceUntilLabel } from '../lib/maintenance.ts';

test('서버가 답하면(성공·4xx) 점검이 풀렸다', async () => {
  assert.equal(await maintenanceLifted(async () => ({ providers: [] })), true);
  assert.equal(await maintenanceLifted(async () => { throw new ApiError(426, '업데이트', 'update_required'); }), true);
  assert.equal(await maintenanceLifted(async () => { throw new ApiError(401, '만료', 'unauthorized'); }), true);
});

test('점검 응답·끊김·시간 초과·다른 5xx 면 아직이다', async () => {
  const failures = [
    new ApiError(503, '불안정', 'maintenance'),
    new ApiError(502, '불안정', 'unknown_error'),
    new ApiError(530, '오류', 'unknown_error'),
    new NetworkError(),
    new RequestAbortError('timeout'),
    new Error('알 수 없음'),
  ];
  for (const failure of failures) {
    assert.equal(await maintenanceLifted(async () => { throw failure; }), false, failure.message);
  }
});

test('끝나는 예정 시각을 한국 시각으로 적는다', () => {
  assert.equal(maintenanceUntilLabel('2026-12-01T18:00:00Z', 'ko-KR'), '12월 2일 오전 3:00');
  assert.equal(maintenanceUntilLabel('2026-12-02T03:30+09:00', 'en-US'), 'December 2 at 3:30 AM');
  assert.equal(maintenanceUntilLabel(null, 'ko-KR'), null);
  assert.equal(maintenanceUntilLabel('곧', 'ko-KR'), null);
});
