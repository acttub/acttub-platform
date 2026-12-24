import assert from 'node:assert/strict';
import test from 'node:test';

import { showsHomeAdmissions } from '../lib/home-sections.ts';

test('입시생이면 나이와 상관없이 홈에 연기 입시 칸을 보인다', () => {
  for (const birth_date of ['2010-03-01', '1999-01-01', null]) {
    assert.equal(showsHomeAdmissions({ experience: 'exam_prep', birth_date }), true);
  }
});

test('입시생이 아니거나 프로필이 없으면 홈에 연기 입시 칸이 없다', () => {
  for (const experience of ['before_start', 'under_1y', 'y1_to_3', 'y3_to_5', 'over_5y', null]) {
    assert.equal(showsHomeAdmissions({ experience }), false);
  }
  assert.equal(showsHomeAdmissions(null), false);
  assert.equal(showsHomeAdmissions(undefined), false);
});
