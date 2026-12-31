# community.partner-recruit 연습 파트너 모집

[공통 규칙](../common.md) · [영역 개요](README.md)

- 도입: 1.2.0 (SOMA-1309)
- 화면:
- 테이블: community_partner_recruitments, community_posts, direct_conversations, user_blocks, community_blocks

## 기능
함께 연습할 사람을 찾는 회원이 필요한 역할·가능한 시간대·연습 방식을 적어 모집 글을 쓴다. 쓰는 길은 두 곳이다 — 리딩·챌린지 완료
화면의 「상대역 구하기」(SOMA-1054)와 게시판 글쓰기의 「상대역 모집」 선택. 둘 다 같은 글쓰기 화면이고 게시 전에 칸을 확인하고 고친다.
관심 있는 회원은 게시판에서 「모집 중만 보기」로 모집 중인 글만 모아 보고, 글쓴이 이름을 눌러 1:1 메시지로 묻는다. 글쓴이는 모집이
끝나면 마감하고, 마감한 글은 목록과 상세에 「마감」으로 보이며 모집 중 목록에서 빠진다.

## 입력·출력
| 입구 | 입력 | 출력 | 오류 |
|---|---|---|---|
| `POST /v2/community/partner-recruitments` | `PartnerRecruitmentWriteRequest`: `title`·`body`·`roles`(1~100자)·`time_slots`(1~100자)·`practice_mode`(`online`·`in_person`·`either`)·`request_id`(선택, [재전송](README.md#규칙제약)) | `PostPayload` 201, 재전송 200, `partner_recruitment` 칸이 찬다 | 연락처 422 `community_contact_info`, 읽을 수 없는 글자 400 `unreadable_text`, 모집 칸이 비었거나 연습 방식이 셋이 아니면 400 `invalid_recruitment`, 제목·본문이 비면 422 배열, 모르는 칸(익명 등) 422 배열, 쓰는 사이 탈퇴가 먼저 끝났으면 403 `account_deactivated`, 다른 본문의 재전송 422 `request_fingerprint_mismatch` |
| `GET /v2/community/posts?recruiting=true` | 글 목록과 같은 `category`·`cursor`·`limit` | `PostListResponse`, 모집 중인 모집 글만 | 글 목록과 같다 |
| `GET /v2/community/posts`, `GET /v2/community/posts/{post_id}` | | `PostPayload.partner_recruitment`: 모집 글이면 `{roles, time_slots, practice_mode, status, closed_at}`, 일반 글이면 `null` | |
| `POST /v2/community/posts/{post_id}/recruitment/close` | | `PartnerRecruitmentPayload` 200, `status: closed`, `closed_at` | 남의 글 403 `not_author`, 모집 글이 아니거나 없거나 지운 글, 차단·숨김으로 보이지 않는 남의 글 404 `post_not_found` |
| 문의 | 글쓴이 이름 → `POST /v2/messages/conversations`(`user_id`, `post_id`) | [community.messages](messages.md) | 차단 403 `message_blocked` 등 |

## 상태
모집 정보의 `status`:

| 상태 | 들어오는 전이(조건) | 일으키는 기능 |
|---|---|---|
| open | 모집 글을 쓴다 | community.partner-recruit |
| closed | open에서 글쓴이가 마감하거나 글쓴이가 탈퇴한다. `closed_at`은 마감한 시각이고 탈퇴면 계정을 닫은 시각이다 | community.partner-recruit, account.withdraw |

마감은 되돌리지 않는다. 다시 마감하거나 다시 탈퇴해도 200이고 `closed_at`은 처음 마감한 시각이다.

## 규칙·제약
- 모집 글인지는 글에 모집 정보 행(`community_partner_recruitments`)이 있는지로만 안다. 제목·본문의 「상대역」·「구해요」 같은 단어로
  가르지 않는다. 일반 글은 행이 없고 `partner_recruitment`가 `null`이다. 꺼 둔 분류 「상대역 구함」(`partner`)은 되살리지 않고
  모집 글은 자유(`free`) 칸에 쓴다.
- 모집 글은 제목이 꼭 있어야 한다. 일반 글과 달리 제목 없이 올릴 수 없고, 앱은 모집을 켜면 제목을 채워야 「올리기」를 켠다. 올린 뒤
  고칠 때는 일반 글처럼 제목을 비울 수 있고, 그러면 목록에 본문 첫 부분이 보인다.
- 모집 글은 실명만 쓴다. 익명 글로는 만들 수 없고 요청에 익명 칸이 없다. 공개 연락처는 제목·본문·역할·시간대 어디에도 쓸 수 없다
  (게시판 규칙 그대로 422 `community_contact_info`). 네 칸 모두 읽을 수 없는 글자는 400 `unreadable_text`다. 글과 모집 정보는 한 트랜잭션이라 한쪽만 남지 않는다.
- 모집 칸(역할·시간대·연습 방식)은 게시한 뒤 고치지 않는다. 바꾸려면 마감하고 새로 쓴다. 제목·본문은 일반 글처럼 고칠 수 있다.
- 모집 중 목록(`recruiting=true`)은 글 목록과 같은 보이기 규칙을 쓴다 — 지운 글·가려진 남의 글·어느 쪽이든 차단한 사람의 글은 빠진다.
  차단하면 모집 글도 서로 보이지 않고, 마감과 무관하게 글째 가려진다.
- 연락은 앱 안 1:1 메시지로만 한다. 시작할 때 상대에게 보이는 것은 공개 이름과 프로필 사진이다
  ([community.messages](messages.md#규칙제약)). 앱은 글을 게시하기 전에 이 범위를 알린다.
  마감한 글에서는 앱이 문의 줄을 숨기지만, 글쓴이 이름으로 여는 1:1 메시지 자체는 막지 않는다.
- 모집 글에도 좋아요·댓글·신고·글쓴이 차단이 일반 글과 같게 된다. 글을 지우면(삭제 표시) 모집 정보도 목록·상세에서 함께 사라진다.

- 글쓴이가 탈퇴하면 글은 "탈퇴한 사용자"의 글로 남고, 모집 중이던 모집은 탈퇴와 한 트랜잭션에서 마감되어 모집 중 목록에서 빠진다.
  문의를 받을 사람도 마감할 사람도 없기 때문이다. 쓰기와 탈퇴가 겹치면 [공통 규칙](../common.md#탈퇴와-겹친-쓰기)을 따라, 쓰기가
  먼저면 탈퇴가 마감하고 탈퇴가 먼저면 글도 모집 정보도 남지 않는다.

## 예외
- 글만 만들어지고 모집 정보가 실패하는 일은 없다(같은 트랜잭션). 실패하면 글도 남지 않는다.
- 모집 정보가 없는 옛 글에 마감을 부르면 404 `post_not_found`이고 아무것도 바꾸지 않는다.

## 검증 방법
- 「상대역 구해요」가 제목에 든 일반 글을 쓰면: `partner_recruitment: null`, `recruiting=true` 목록에 없다. (`PartnerRecruitmentIT`)
- 모집 글을 쓰면: 201, `status: open`, 모집 중 목록에 있다.
- 다른 회원이 마감하면 403 `not_author`, 글쓴이가 마감하면 200 `closed`. 마감한 글은 모집 중 목록에서 빠지고 전체 목록·상세에는 `closed`로 남는다.
- 역할·시간대·제목에 전화번호를 넣으면 422이고 글도 모집 행도 남지 않는다. 연습 방식이 모르는 값이면 400.
- 글쓴이를 차단하면 모집 중 목록에서 사라지고 상세는 404.
- 글쓴이가 탈퇴하면 그 글은 모집 중 목록에서 빠지고 상세에는 `closed`로 남는다. `closed_at`은 탈퇴 시각이고 다시 탈퇴해도 같다. 탈퇴 전에
  마감한 글의 시각은 바뀌지 않는다. 탈퇴가 먼저 끝난 뒤 도착한 모집 글 쓰기는 403이고 `open`이 새로 생기지 않는다.
- 관심 회원이 글쓴이에게 `post_id`와 함께 대화를 열면 대화방 머리에 모집 글 제목이 보인다.
- 개발 빌드에서 두 계정으로 모집 등록·조회·문의·마감·차단을 본다(실기기 필요).

## 범위 밖
- 모집 글 알림·추천, 정원·신청 수락 흐름, 모집 칸 고치기, 마감 되돌리기.
- 자동 마감(기간 만료).
- 익명 모집 글, 웹 화면.
