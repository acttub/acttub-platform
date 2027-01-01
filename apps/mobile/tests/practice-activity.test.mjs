import assert from 'node:assert/strict';
import test from 'node:test';

import { buildRecentActivity, kstNoon, practiceTotal, withPracticeCounts } from '../lib/practice-activity.ts';

/** 한국 시각으로 Date를 만든다. */
function kst(y, m, d, h = 12) {
  return new Date(Date.UTC(y, m - 1, d, h - 9));
}

test('홈 최근 7일: 오늘이 맨 오른쪽이고 앞 6일이 왼쪽으로 이어지며 요일 이름은 날짜를 따른다', () => {
  // 2026-07-29는 수요일
  const { days } = buildRecentActivity(
    [{ created_at: kst(2026, 7, 24).toISOString() }, { created_at: kst(2026, 7, 29, 9).toISOString() }, { created_at: kst(2026, 7, 22).toISOString() }],
    kst(2026, 7, 29),
  );

  assert.deepEqual(days.map((d) => d.label), ['목', '금', '토', '일', '월', '화', '수']);
  assert.deepEqual(days.map((d) => d.key), ['2026-07-23', '2026-07-24', '2026-07-25', '2026-07-26', '2026-07-27', '2026-07-28', '2026-07-29']);
  assert.deepEqual(days.map((d) => d.count), [0, 1, 0, 0, 0, 0, 1]);
  assert.deepEqual(days.map((d) => d.isToday), [false, false, false, false, false, false, true]);
  assert.ok(days.every((d) => !d.isFuture));
});

test('홈 최근 7일: 같은 날 여러 번 연습하면 그 날의 count로 합산된다', () => {
  const { days } = buildRecentActivity(
    [
      { created_at: kst(2026, 7, 27, 9).toISOString() },
      { created_at: kst(2026, 7, 27, 21).toISOString() },
      { created_at: kst(2026, 7, 29, 10).toISOString() },
    ],
    kst(2026, 7, 29),
  );

  assert.deepEqual(days.map((d) => d.count), [0, 0, 0, 0, 2, 0, 1]);
});

test('홈 최근 7일: 달이 바뀌는 날도 하루씩 이어진다', () => {
  const { days } = buildRecentActivity([], kst(2026, 8, 2));

  assert.deepEqual(days.map((d) => d.key), ['2026-07-27', '2026-07-28', '2026-07-29', '2026-07-30', '2026-07-31', '2026-08-01', '2026-08-02']);
});

test('홈 최근 7일: 잘못된 created_at은 무시한다', () => {
  const { days } = buildRecentActivity(
    [{ created_at: 'not-a-date' }, { created_at: kst(2026, 7, 29).toISOString() }],
    kst(2026, 7, 29),
  );

  assert.deepEqual(days.map((d) => d.count), [0, 0, 0, 0, 0, 0, 1]);
});

test('홈 최근 7일: 기기가 어느 시간대여도 오늘과 연습한 날을 한국 날짜로 센다', () => {
  const was = process.env.TZ;
  try {
    for (const zone of ['UTC', 'America/Los_Angeles', 'Pacific/Kiritimati']) {
      process.env.TZ = zone;
      for (const [now, today, label] of [
        ['2027-01-05T18:00:00Z', '2027-01-06', '수'],
        ['2027-01-05T12:00:00Z', '2027-01-05', '화'],
        ['2026-12-31T14:59:00Z', '2026-12-31', '목'],
        ['2026-12-31T15:00:00Z', '2027-01-01', '금'],
      ]) {
        const { days } = buildRecentActivity([{ created_at: kstNoon(today) }], new Date(now));
        assert.deepEqual(days.at(-1), { key: today, label, count: 1, isToday: true, isFuture: false }, `${zone} ${now}`);
        assert.equal(withPracticeCounts(days, [counted(today, 3)]).at(-1).count, 3, `${zone} ${now}`);
      }
    }
  } finally {
    if (was === undefined) delete process.env.TZ;
    else process.env.TZ = was;
  }
});

/** 서버가 센 하루. */
const counted = (day, coaching, reading = 0, challenge = 0) => ({ day, coaching, reading, challenge });

test('날마다 횟수: 연습한 날이면 최소 1, 서버가 센 횟수가 더 많으면 그 수', () => {
  // 하루 하나로 합친 날짜 — 7/24(서버 횟수 없음, 기기에 남은 날), 7/27, 오늘 7/29.
  const records = ['2026-07-24', '2026-07-27', '2026-07-29'].map((day) => ({ created_at: kstNoon(day) }));
  const { days } = buildRecentActivity(records, new Date(kstNoon('2026-07-29')));

  const shown = withPracticeCounts(days, [counted('2026-07-20', 9), counted('2026-07-27', 1, 1, 1), counted('2026-07-29', 0, 2)]);

  assert.deepEqual(shown.map((d) => d.count), [0, 1, 0, 0, 3, 0, 2]);
  assert.deepEqual(shown.map((d) => d.key), days.map((d) => d.key));
  assert.equal(shown[6].isToday, true);
});

test('날마다 횟수: 연습 없는 오늘과 빈 날은 0이고, 날짜 목록에 없어도 서버가 센 날은 센다', () => {
  const { days } = buildRecentActivity([], new Date(kstNoon('2026-07-29')));

  assert.deepEqual(withPracticeCounts(days, []).map((d) => d.count), [0, 0, 0, 0, 0, 0, 0]);
  assert.deepEqual(withPracticeCounts(days, [counted('2026-07-28', 1)]).map((d) => d.count), [0, 0, 0, 0, 0, 1, 0]);
});

test('모두 몇 번 했는지는 종류를 가리지 않고 더한다', () => {
  assert.equal(practiceTotal([]), 0);
  assert.equal(practiceTotal([counted('2026-07-28', 1, 2, 3), counted('2026-07-29', 1)]), 7);
});
