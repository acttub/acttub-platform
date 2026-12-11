-- 기존 종료 사유는 그대로 두고 목적별 정리·입력 거절·분류 불가를 구분한다. 기존 행은 바꾸지 않는다.
ALTER TABLE public.coach_conversations DROP CONSTRAINT ck_coach_conversations_close_reason;
ALTER TABLE public.coach_conversations ADD CONSTRAINT ck_coach_conversations_close_reason
    CHECK ((close_reason = ANY (ARRAY['exhausted'::text, 'limit'::text, 'user_ended'::text, 'system_failure'::text,
        'purpose_closed'::text, 'input_rejected'::text, 'unknown'::text])));
