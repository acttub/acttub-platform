import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { readOptionalPracticeNote } from '../lib/practice/note.ts';
import {
  buildUpdate,
  editOf,
  journalMeta,
  journalNext,
  journalSummary,
  journalTitle,
  preview,
  readOptionalJournal,
  timeLabel,
} from '../lib/practice/journal.ts';

const read = (rel) => readFileSync(new URL(`../${rel}`, import.meta.url), 'utf8');
const fixture = JSON.parse(read('tests/fixtures/journal-v4-video.input.json'));

/** 10/19 v4 가상 대화(fixtures/v4-video)의 배우 답과 서버 결과(results/v4)로 만든 일지. */
function journal(overrides = {}) {
  return {
    id: 'j1',
    practice_id: 'p1',
    conversation_id: 'c1',
    answers: fixture.answers.feeling
      ? {
          feeling: fixture.answers.feeling,
          unknown: fixture.answers.unknown,
          next: fixture.answers.next,
          review: fixture.answers.review,
        }
      : null,
    draft_status: 'ready',
    practice: [{ text: '「가지 마」 대사를 소리 지르지 않고 상대 눈을 보며 낮게 말해 봤어요', basis: 'actor_report' }],
    character: [
      { aspect: 'wants', text: '상대가 떠나지 않고 이야기를 끝까지 들어주기' },
      { aspect: 'partner', text: '연인' },
    ],
    feedback: [{ text: '「가지 마」 직전에 상대를 2초 정도 바라보는 모습이에요', giver: 'coach', at: 42 }],
    edited_at: null,
    created_at: '2026-10-23T03:00:00Z',
    updated_at: '2026-10-23T03:00:00Z',
    title: '「가지 마」 장면',
    purpose: 'evaluate',
    role_name: '은서',
    ...overrides,
  };
}

test('요약형: 위 상자(후기·느낌·모르는 것 개수), 다음에 해 볼 것, 한 줄 미리보기 목록 — 배우 답은 그대로', () => {
  const summary = journalSummary(journal());
  assert.equal(summary.review, fixture.answers.review);
  assert.equal(summary.feelingTag, '떨렸어요');
  assert.equal(summary.unknownCount, 1);
  assert.equal(summary.next, fixture.answers.next.text);
  assert.deepEqual(summary.rows.map((r) => r.label), ['액티가 본 장면', '오늘 한 연습', '해 보니', '장면과 인물', '아직 모르는 것']);
  assert.equal(summary.rows[0].lines[0].prefix, '▶ 0:42');
  assert.match(summary.rows[0].preview, /^▶ 0:42 · /);
  assert.equal(summary.rows[2].lines[0].text, '떨렸어요 · 낮게 하니까 오히려 더 떨렸어요');
  assert.equal(summary.rows[4].lines[0].text, fixture.answers.unknown.text);
});

test('빈 칸은 숨긴다 — 건너뛴 질문, 「없어요」·「아직 안 정했어요」, 근거 없어 빈 AI 칸', () => {
  const summary = journalSummary(journal({
    answers: { feeling: null, unknown: { none: true, text: null }, next: { undecided: true, text: null }, review: null },
    practice: [],
    character: [],
    feedback: [],
    draft_status: 'failed',
  }));
  assert.deepEqual(summary, { review: null, feelingTag: null, unknownCount: 0, next: null, rows: [] });
});

test('빈 줄을 뺀 뒤 번호를 붙이고 영상 시각만 미리보기에 넣는다', () => {
  const text = '아주 조용한 밤 거리에 소나기가 내린 뒤';
  const { rows } = journalSummary(journal({
    purpose: 'character',
    feedback: [{ text: '  ', at: 8 }, { text, at: 0 }, { text: '다음', at: null }],
    practice: [{ text: '  ' }],
    character: [{ text: ' ', aspect: 'partner' }, { text, aspect: 'wants' }],
    answers: { feeling: { choice: null, text }, unknown: { text }, next: null },
  }));
  assert.deepEqual(rows.map((row) => row.key), ['character', 'feedback', 'feeling', 'unknown']);
  assert.equal(rows[0].lines[0].id, 'character-0');
  assert.equal(rows[0].preview, preview(text));
  assert.equal(rows[1].preview, preview('▶ 0:00 · ' + text, 20));
  assert.deepEqual(rows[1].lines, [
    { id: 'feedback-0', text, at: 0, prefix: '▶ 0:00' },
    { id: 'feedback-1', text: '다음', at: null, prefix: undefined },
  ]);
  assert.equal(rows[2].preview, preview(text, 18));
  assert.equal(rows[3].preview, preview(text));
});

test('인물 이해하기는 장면과 인물이 맨 위다(pen ⓒ3 메모)', () => {
  assert.equal(journalSummary(journal({ purpose: 'character' })).rows[0].key, 'character');
});

test('머리 줄·제목 — 장면 이름이 없으면 목적·날짜', () => {
  assert.equal(journalMeta(journal()), '10월 23일 · 은서 역 · 평가 받기');
  assert.equal(journalMeta(journal({ role_name: null, purpose: null })), '10월 23일');
  assert.equal(journalTitle(journal()), '「가지 마」 장면');
  assert.equal(journalTitle(journal({ title: null, purpose: 'stuck' })), '막힌 곳 풀기 · 10월 23일');
});

test('미리보기는 앞 글자 뒤 말줄임, 영상 시간은 ▶ m:ss', () => {
  assert.equal(preview('짧은 글'), '짧은 글');
  assert.equal(preview('가나다라마바사아자차카타파하거너', 5), '가나다라마…');
  assert.equal(timeLabel(31), '▶ 0:31');
  assert.equal(timeLabel(125.9), '▶ 2:05');
});

test('편집 — 고친 글만 바꾸고 고른 칩은 둔다, 질문 3에 글을 쓰면 「아직 안 정했어요」가 풀린다', () => {
  const base = journal({ answers: { ...journal().answers, next: { undecided: true, text: null } } });
  const edit = { ...editOf(base), review: ' 고친 후기 ', next: '준호를 보며 말하기', practice: ['고친 연습'], feedback: [''] };
  const body = buildUpdate(base, edit);
  assert.deepEqual(body.answers.feeling, { choice: '떨렸어요', text: '낮게 하니까 오히려 더 떨렸어요' });
  assert.deepEqual(body.answers.next, { undecided: false, text: '준호를 보며 말하기' });
  assert.equal(body.answers.review, '고친 후기');
  assert.deepEqual(body.practice, [{ text: '고친 연습', basis: 'actor_report' }]);
  assert.equal(body.feedback[0].text, '');
  assert.equal(body.feedback[0].at, 42);
  assert.equal(body.character.length, 2);
});

test('다음에 해 볼 것은 질문 3에 직접 쓴 글만 — 홈 숙제가 노트보다 먼저 쓴다', () => {
  assert.equal(journalNext(journal()), fixture.answers.next.text);
  assert.equal(journalNext(journal({ answers: { ...journal().answers, next: { undecided: true, text: null } } })), null);
  assert.equal(journalNext(null), null);
  const hook = read('hooks/use-next-takes.ts');
  assert.match(hook, /fromJournal \?\? fromNote/);
});

test('일지가 없으면(404 journal_not_found) null, 다른 실패는 던진다', async () => {
  assert.equal(await readOptionalJournal(async () => { throw Object.assign(new Error('x'), { code: 'journal_not_found' }); }, 'p1'), null);
  await assert.rejects(readOptionalJournal(async () => { throw Object.assign(new Error('x'), { code: 'network' }); }, 'p1'));
});

test('느낌 칩은 키(easy)로 저장돼 있고, 일지에는 고른 말(편했어요)로 보인다(SOMA-822)', () => {
  // 폰 확인(10/24): 「편했어요」를 고르면 일지 위 상자와 「해 보니」 줄에 easy 가 그대로 떴다.
  const saved = journalSummary(journal({ answers: { ...fixture.answers, feeling: { choice: 'easy', text: null } } }));
  assert.equal(saved.feelingTag, '편했어요');
  assert.equal(saved.rows.find((r) => r.key === 'feeling').lines[0].text, '편했어요');
});

test('일지와 노트는 자기 자료가 없다는 답만 비우고 다른 404나 권한 오류를 그대로 전한다', async () => {
  for (const [read, own, other] of [
    [readOptionalJournal, 'journal_not_found', 'note_not_found'],
    [readOptionalPracticeNote, 'note_not_found', 'journal_not_found'],
  ]) {
    assert.equal(await read(() => { throw { code: own }; }, 'p'), null);
    for (const error of [{ status: 404, code: other }, { status: 404 }, { status: 403, code: 'forbidden' }]) {
      await assert.rejects(read(async () => { throw error; }, 'p'), (caught) => caught === error);
    }
  }
});
