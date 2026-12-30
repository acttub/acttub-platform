-- 갱신 응답을 받지 못한 앱을 로그아웃시키지 않는다(docs/specs/account/login.md 「상태」).
--
-- discarded_at 은 "앱이 받지 못했다고 보고 버린" 새 토큰의 표시다. 이미 바뀐 토큰이 다시 왔는데 그 다음 토큰이 아직 한 번도
-- 쓰이지 않았으면, 다음 토큰을 버리고 새로 준다. 버린 토큰이 나중에 나타나면 두 곳이 같은 세션을 쥔 것이라 모두 끊는다.
--
-- 색인은 매일 도는 토큰 정리의 것이다. 토큰을 지울 때마다 자기 자신을 가리키는 외래 키를 확인하느라 표 전체를 훑었다.
--
-- 더하기만 하는 변경이다: NULL 을 허용하는 칸 하나와 부분 색인 하나. 직전 서버는 이 칸을 읽지도 쓰지도 않아 되돌려도 뜬다.
ALTER TABLE public.refresh_tokens ADD COLUMN discarded_at timestamp with time zone;

CREATE INDEX idx_refresh_tokens_replaced_by ON public.refresh_tokens USING btree (replaced_by_id) WHERE (replaced_by_id IS NOT NULL);
