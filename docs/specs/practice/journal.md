# practice.journal 배우 일지
- 도입: 1.0 개편 (SOMA-720)
- 화면: pen ⑧ 「배우 일지(노트) · 완성 (요약형)」, 「배우 일지 · 편집」
- 테이블: actor_journals

## 기능
코칭을 마친 뒤 고정 질문 4개에 답해 만들던 일지다. 지금 앱은 새로 만들지 않고, 전에 만든 일지를 연습 기록에서 다시 보고 고치기만 한다.
완성 일지는 요약형(10/19 채택)이고, 전에 코칭 대화로 만든 자동 칸(오늘 한 연습·장면과 인물·받은 피드백과 영상 시간)과 배우의 답을 함께 보인다.
만들기 주소는 질문 화면이 있는 이미 나간 앱(1.1.2 이하)이 쓴다. 배우의 답만 저장하고 자동 칸은 만들지 않는다. 두 플랫폼의 최소 앱
버전이 1.1.3 이상이 되면 지운다.

## 입력·출력
- `POST /v2/practices/{practice_id}/journal` — `answers`(feeling{choice,text}·unknown{none,text}·next{undecided,text}·review, 건너뛴 질문은 null).
  새로 만들면 201, 이미 있으면 다시 만들지 않고 200.
- `GET /v2/practices/{practice_id}/journal` — 일지.
- `PUT /v2/practices/{practice_id}/journal` — 배우 답 전체 + 자동 칸 전체(practice·character·feedback). 글이 빈 줄은 지운다.
- 응답: answers, draft_status, practice[{text,basis}], character[{aspect,text}], feedback[{text,giver,at}], 머리 줄용 title·purpose·role_name.

## 상태
새 일지는 ready 다. 자동 칸을 만들던 때의 일지에는 failed(자동 칸을 만들지 못해 배우 답만)와 pending(만들다 멈춤)도 있다. 배우가 고치면
edited_at 이 찍히고, pending 이던 일지는 ready 가 된다.

## 규칙·제약
- 질문 문구와 순서는 늘 같다(해 보니 어땠어요? · 아직 헷갈리거나 궁금한 게 있어요? · 다음엔 뭘 해 볼래요? · 오늘 연습을 한 줄로 남긴다면?).
  영상이나 대화로 알 수 없는 것(느낌·아직 모르는 것·다음 선택·후기)만 묻고, 대화로 정리할 수 있는 것은 묻지 않는다. 배우가 쓴 글은
  AI가 바꾸지 않는다.
- 배우의 답과 자동 칸은 따로 저장한다. 자동 칸을 고쳐도 배우의 답을 덮지 않는다. 글은 앞뒤 공백만 걷는다.
- 한 회차에 일지 하나. 본인만 읽고 고친다.
- 완성 일지에서 빈 칸과 「없어요」·「아직 안 정했어요」는 숨긴다. 칸의 배치는 pen 「배우 일지(노트) · 완성 (요약형)」이 정본이다.
- 「다음에 해 볼 것」(질문 3에 직접 쓴 글)이 있으면 홈 숙제·코칭 탭·프로필의 다음 테이크 문장과 코칭 숙제 알림이 노트 제안보다 먼저 쓴다.
- 코칭 평가(도움 됐어요/아쉬웠어요)는 「오늘 코칭 끝」에서 받고 지금처럼 그 회차의 노트에 남긴다(practice.note).
- 탈퇴하면 일지를 지운다. 게스트의 연습을 회원에게 옮기면 일지도 회원 것이 된다([account.guest](../account/guest.md#규칙제약)).

## 예외
- 없는 회차·남의 회차의 생성: 404 practice_not_found. 일지가 없거나 남의 것: 404 journal_not_found.
- 글 길이(답 300자, 편집 줄 200자)·줄 수(종류마다 5개) 초과는 422.

## 검증 방법
`JournalServiceTest`(배우 답 그대로, 한 회차에 하나), `JournalIT`(만들기·읽기·고치기·소유권), `JournalRepositoryIT`(저장소 문장과 경합), 앱
`tests/practice-journal.test.mjs`, `tests/screens/journal.test.tsx`.

## 범위 밖
자동 칸 만들기, 기존 노트(practice.note) 대체, 웹 화면.
