-- 글 목록은 남의 보이는 글과 함께 본인의 가려진 글도 보여 준다. 색인이 보이는 글만 담고 있어 목록이 이 색인을 쓰지 못했다.
DROP INDEX idx_community_posts_created;
CREATE INDEX idx_community_posts_created ON community_posts (created_at DESC, id DESC) WHERE status <> 'deleted';
DROP INDEX idx_community_posts_category_created;
CREATE INDEX idx_community_posts_category_created ON community_posts (category_id, created_at DESC, id DESC) WHERE status <> 'deleted';
