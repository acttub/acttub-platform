import assert from 'node:assert/strict';
import test from 'node:test';

import { myCharactersLabel, scriptTitle } from '../lib/reading/script-cards.ts';
import { translate } from '../lib/i18n.ts';

test('reading.script: 카드의 내 배역은 마지막 회차의 배역이고 회차가 없으면 "배역 미선택"이다', () => {
  assert.equal(myCharactersLabel({ my_character_names: ['니나', '트레플레프'] }), '니나, 트레플레프');
  assert.equal(myCharactersLabel({ my_character_names: [] }), '배역 미선택');
});

test('reading.script: 서버의 한국어 기본 제목만 지금 언어의 「제목 없는 대본」으로 바꾸고 다른 제목은 그대로 둔다(SOMA-1080 B15)', () => {
  assert.equal(scriptTitle('제목 없는 대본'), translate('reading.untitled'));
  assert.equal(scriptTitle('갈매기'), '갈매기');
});
