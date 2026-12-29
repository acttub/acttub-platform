-- users.email 을 소문자로 맞춘다(docs/specs/account/login.md).
--
-- 서버는 이메일을 소문자로 바꿔 저장한다(EmailAddress). 그 규칙이 생기기 전의 행에 대문자가 남아 있을 수 있어 지금까지는
-- lower(email) 로 찾았고, 그 조건은 users_email_key 색인을 쓰지 못해 로그인마다 표 전체를 훑었다.
-- 다음 코드는 email = 으로 찾으므로 먼저 맞춘다. 소문자로 바꾸면 다른 계정과 겹치는 행은 어느 쪽이 맞는지 정할 수 없어 그대로 둔다.
UPDATE public.users
SET email = lower(email)
WHERE email <> lower(email)
  AND NOT EXISTS (
      SELECT 1 FROM public.users other
      WHERE other.id <> users.id AND lower(other.email) = lower(users.email));
