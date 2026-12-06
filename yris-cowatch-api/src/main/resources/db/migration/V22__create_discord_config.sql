-- 디스코드 서버 연동 설정 — 서비스 전체 한 행(SPEC-FDH-404 §5). 네비 「디스코드」 칸의 초대 링크와 편성 이벤트 스위치다.
-- 어드민이 이 행을 바꾸고, cowatch-api는 공개 조회와 1분 맞추기 작업이 읽기만 한다. 처음엔 링크 없음·스위치 꺼짐이다.
CREATE TABLE discord_config (
    id             smallint    PRIMARY KEY CHECK (id = 1),
    -- 디스코드 초대 주소. NULL이면 네비에 칸이 없다. 모양 검사는 어드민이 쓸 때 한다.
    invite_url     text,
    -- 켜면 맞추기 작업이 앞으로 열릴 편성마다 디스코드 서버 이벤트를 만든다. 꺼도 취소된 편성의 이벤트는 지운다.
    events_enabled boolean     NOT NULL,
    updated_at     timestamptz NOT NULL DEFAULT now()
);

INSERT INTO discord_config (id, invite_url, events_enabled) VALUES (1, NULL, false);

-- 편성마다 만든 디스코드 이벤트 ID. NULL이면 아직 없다(또는 지웠다). cowatch-api 맞추기 작업만 쓴다 — admin_api 권한에 넣지 않는다.
ALTER TABLE schedule_slot ADD COLUMN discord_event_id text;
-- 맞추기 작업의 지우기 단계가 취소됐는데 이벤트가 남은 편성을 찾는다.
CREATE INDEX idx_schedule_slot_discord_cancelled ON schedule_slot (id)
    WHERE cancelled_at IS NOT NULL AND discord_event_id IS NOT NULL;

-- 어드민 읽기·쓰기 권한. 역할이 없는 로컬·테스트에서는 건너뛴다(V12와 같은 방식).
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT, UPDATE ON discord_config TO admin_api;
    ELSE
        RAISE NOTICE 'role admin_api 가 없어 디스코드 설정 표 GRANT 를 건너뛴다';
    END IF;
END $$;
