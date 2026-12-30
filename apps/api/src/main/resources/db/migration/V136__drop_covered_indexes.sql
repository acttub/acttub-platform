-- 다른 색인이 앞부분을 그대로 덮는 색인 여섯을 지운다. 쓰기마다 고치기만 하고, 찾기는 남는 색인이 대신한다.
--
--   idx_reading_recordings_user            → uq_reading_recordings_user_request (user_id, request_id)
--   idx_reading_sessions_user              → uq_reading_sessions_user_request (user_id, request_id)
--   idx_practices_root                     → uq_practices_root_ordinal (root_id, ordinal)
--   idx_community_alias_post               → uq_community_alias_post_ordinal (post_id, ordinal)
--   idx_community_blocks_blocker           → uq_community_blocks_pair (blocker_id, blocked_id)
--   community_partner_recruitments_open_idx → community_partner_recruitments_pkey (post_id)
--
-- 자료는 바뀌지 않아 직전 서버로 되돌려도 뜬다.
DROP INDEX public.idx_reading_recordings_user;
DROP INDEX public.idx_reading_sessions_user;
DROP INDEX public.idx_practices_root;
DROP INDEX public.idx_community_alias_post;
DROP INDEX public.idx_community_blocks_blocker;
DROP INDEX public.community_partner_recruitments_open_idx;
