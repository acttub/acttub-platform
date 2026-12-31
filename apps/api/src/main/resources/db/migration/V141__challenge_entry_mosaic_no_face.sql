-- 얼굴 가림을 켰는데 영상에서 얼굴을 찾지 못한 참여작의 상태 no_face 를 더한다(docs/specs/challenge/entry.md 얼굴 모자이크).
-- AI 검사도 얼굴이 없다고 본 것만 원본으로 공개하고, 아니면 이 상태로 두고 본인에게 묻는다. 다른 사람에게는 보이지 않는다.
-- 허용 값을 하나 늘리기만 한다: 있는 행은 모두 통과하고, 직전 서버는 이 값을 준비되지 않은 것으로 읽어 공개하지 않는다.
ALTER TABLE public.challenge_entries
    DROP CONSTRAINT ck_challenge_entries_mosaic_status,
    ADD CONSTRAINT ck_challenge_entries_mosaic_status
        CHECK (mosaic_status IN ('pending', 'ready', 'failed', 'no_face'));
