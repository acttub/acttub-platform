-- 애플 팀 이전(SOMA-1245). iOS 앱을 다른 Apple 개발자 팀으로 옮기면 같은 사람의 애플 sub 가 팀마다 달라진다.
-- 보내는 팀이 sub 마다 transfer_sub 를 받아 두고(apple_transfer_sub), 받는 팀이 그것을 새 sub 로 바꿔 provider_uid 를
-- 갈아 끼운다(apple_transferred_at). 이전 뒤 로그인한 id_token 의 transfer_sub 클레임도 이 칸으로 기존 신원을 찾는다.
-- 더하기만 하는 변경이다: 비어 있는 칸 둘과 부분 유니크 인덱스 하나, 옛 서버는 모르고도 그대로 돈다.
-- 탈퇴는 provider_uid 와 함께 apple_transfer_sub 도 비운다(사람을 가리키는 값이다).
ALTER TABLE public.user_identities
    ADD COLUMN apple_transfer_sub text,
    ADD COLUMN apple_transferred_at timestamptz;
CREATE UNIQUE INDEX uq_user_identities_apple_transfer_sub
    ON public.user_identities (apple_transfer_sub)
    WHERE apple_transfer_sub IS NOT NULL;
