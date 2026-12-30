# reading.memorization 암기

[공통 규칙](../common.md) · [영역 개요](README.md)

- 도입: 0.1.0
- 화면: 없음. 앱 암기 화면(옛 R04·R04.1)은 2026-10-05에, 웹 리딩 화면은 2026-11-28에 뺐다
- 테이블: line_memorization, script_lines

가리고 외우는 연습은 리딩 실행의 가리기·첫 단어·원문 보기와 말한 뒤 원문 펼치기(SOMA-785)가 맡는다([reading.session](session.md#규칙제약)).
이 API는 옛 앱이 쓰므로 남긴다. 지금 앱도 기기에만 있던 옛 대본을 서버로 옮길 때 외운 줄 표시를 함께 올린다([reading.script](script.md#규칙제약)).
새 화면을 이 API 위에 만들지 않는다.

## 기능
배우가 내 대사 한 줄에 남긴 "이 대사 외웠어요"나 "아직 헷갈려요"를 서버에 둔다. 표시는 이관 뒤에도 같다.

## 입력·출력
| 입구 | 입력 | 출력 | 오류 |
|---|---|---|---|
| `PUT /v2/reading/lines/{line_id}/memorization` | `line_id`, `ReadingMemorizationRequest`(status memorized·not_yet) | `ReadingLineMemorization` 200(만들든 바꾸든) | 없는 줄·남의 줄 `line_not_found` 404, 지문·장면 줄 `invalid_line` 422, 값·키 오류 422 배열 |
| `GET /v2/reading/scripts/{script_id}/memorization` | `script_id` | `ReadingLineMemorization` 배열 200(줄 순서, 표시 없는 줄은 빠짐) | `script_not_found` 404 |

## 상태
line_memorization.status가 이 기능의 정본이다.

| 상태 | 들어오는 전이(조건) | 일으키는 기능 |
|---|---|---|
| (행 없음) | 아직 표시하지 않은 줄 | — |
| memorized | "이 대사 외웠어요"(행 없음·not_yet에서) | reading.memorization |
| not_yet | "아직 헷갈려요"(행 없음·memorized에서) | reading.memorization |

불변 조건: (사람, 줄)마다 행 하나다(`uq_line_memorization_user_line`). 끝 상태는 없고 두 값 사이를 오간다. 행은
회차에 매이지 않아 회차를 지워도 남고, 줄 지우기·대본 삭제·탈퇴로 지워진다.

- 행은 updated_at을 둔다. 상태는 배우의 표시로만 바뀌고, 같은 상태 재전송은 updated_at을 바꾸지 않는다. 대조
  결과는 여기에 쓰지 않고 녹음의 matched와 회차의 line_results에만 남는다.

## 규칙·제약
- 갱신 판정은 없는 줄·남의 대본의 줄 404 line_not_found → 지문·장면 줄 422 invalid_line → 대사 줄이면 배역·회차와
  무관하게 받는다. 갱신에는 request_id가 없다. 같은 값을 다시 보내면 같은 결과라 재전송 구분이 필요 없다. 조회는
  표시가 없으면 `[]`이다.
- 옛 앱의 memorized 줄 번호는 0.1.0 첫 실행 이관 때 새 줄 id에 대응해 memorized로 올린다. (reading.script)

## 예외
- 두 기기에서 같은 줄을 다르게 갱신: 마지막 요청이 남는다.
- 다른 사람의 대본 줄 id로 갱신: 404.
- 이관이 대본을 옮긴 뒤 옛 게스트의 늦은 갱신: 보통 게이트가 403 guest_transferred로 막고, 지나와도 남의 줄이라
  404이며 닫힌 계정에 행이 남지 않는다.
- 지문·장면 줄 id로 갱신: 422 invalid_line. 상대역 줄은 대사 줄이므로 받는다.

## 검증 방법
- 줄 하나를 "이 대사 외웠어요": line_memorization 1행, status memorized. "아직 헷갈려요": not_yet. 같은 상태
  다시: updated_at 그대로.
- quiz 회차에서 통과한 줄: line_memorization은 바뀌지 않는다(행이 없으면 없는 채로).
- 게스트가 셋을 "외웠어요"로 표시하고 회원으로 옮김: 회원의 암기 조회에서 그 셋이 memorized다.
- 회차 삭제 뒤: line_memorization 행은 남는다. 대본 삭제 뒤: 없다.
- 지문 줄 id로 갱신: 422 invalid_line. 장면 줄 id: 422 invalid_line. 상대역 대사 줄 id: 200. 남의 줄 id: 404.
- 탈퇴: line_memorization 행이 없다.

## 범위 밖
- 암기 화면(위 머리말).
- 대조 통과를 "외웠어요"로 자동 표시하기.
