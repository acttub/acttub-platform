import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import test from 'node:test';

const appRoot = path.resolve(import.meta.dirname, '..');
const read = (rel) => readFileSync(path.join(appRoot, rel), 'utf8');

/**
 * 화면 배선 잠그기(challenge.react · challenge.report). 값·규칙은
 * lib/challenge 의 테스트가 보고, 여기서는 요구사항이 화면에 건 조건만 원본에서 확인한다.
 */

test('challenge.react: 댓글은 서버에서 읽고 500자·본인 삭제·확인 중 표시를 지킨다', () => {
  const sheet = read('components/challenge-comments-sheet.tsx');

  assert.match(sheet, /api\.listComments/);
  assert.match(sheet, /api\.createComment/);
  assert.match(sheet, /api\.deleteComment/);
  assert.match(sheet, /maxLength=\{COMMENT_MAX\}/);
  assert.match(sheet, /canDeleteComment/);
  assert.match(sheet, /commentText\(item\)/);
  assert.match(sheet, /commentAuthorName/);
  // 같은 댓글의 재전송은 같은 요청 id 다.
  assert.match(sheet, /attemptFor\(attempt, body\.body, newRequestId\)/);
  // 댓글 좋아요·답글은 0.1.0에 없다 — 하트 토글이 목록에 없다.
  assert.doesNotMatch(sheet, /name="heart"/);
});

test('challenge.report: 신고 시트는 사유 다섯(댓글은 중복 업로드 뺀 넷)과 기타 메모를 받는다', () => {
  const sheet = read('components/challenge-report-sheet.tsx');

  assert.match(sheet, /reasons=\{target === 'comment' \? REPORT_REASONS\.filter\(\(r\) => r !== 'duplicate'\) : REPORT_REASONS\}/);
  assert.match(sheet, /noteMax=\{REPORT_NOTE_MAX\}/);
  assert.match(read('locales/ko.ts'), /중복 업로드/);
  // 사유는 요구사항의 다섯이다.
  assert.doesNotMatch(read('lib/challenge/types.ts'), /'sexual'|'violence'/);
});

test('challenge.react: 저장한 영상에서 저장을 풀 수 있다', () => {
  const screen = read('app/saved-videos.tsx');

  assert.match(screen, /api\.saveEntry\(entry\.id, false\)/);
  assert.match(screen, /screenApi\.listSavedEntries/);
});

test('challenge.react: 공유는 참여작 딥링크다', () => {
  assert.match(read('app/challenge-play.tsx'), /entryShare\.open\(entry\)/);
  assert.match(read('lib/challenge/share.ts'), /entryShareUrl\(entry\.id\)/);
});
