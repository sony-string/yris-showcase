-- ---------------------------------------------------------------------------
-- event_list_item — 사용자 웹 이벤트 목록(/event) 카드 (core-web #179)
--
-- 카드 한 장 = 메인 공지 배너(main_banner)의 사진 배너 하나. 사진(PC 5:2 · 모바일 4:3)·링크·문구는 배너 것을 그대로
-- 쓰고, 이 표는 목록에 넣을 배너와 그 순서, 카드마다 NEW 표시만 갖는다.
--   - 사진 배너(kind 'IMAGE')만 넣는다 — 표 사이 검사는 쓰는 쪽(admin-api)이 한다.
--   - 배너의 게시 기간과 무관하다. 메인에서 내린(종료된) 배너도 목록에서 빼기 전까지 카드로 남는다.
--   - 배너를 지우면 카드도 함께 지운다(ON DELETE CASCADE).
--   - 저장은 목록을 통째로 지우고 다시 넣는다(admin-api) — position 유일 제약은 즉시 검사로 충분하다.
--
-- 쓰는 쪽은 admin-api(GET·PUT /v1/event-list), 읽는 쪽은 core-api(GET /v1/event-list).
--
-- 권한: admin-api(역할 admin_api)가 읽고 쓴다. 역할이 없는 로컬·테스트 DB 에서는 건너뛴다.
--
-- 되돌림 SQL: db/rollback/V35__rollback.sql
-- ---------------------------------------------------------------------------

CREATE TABLE event_list_item
(
    banner_id  BIGINT PRIMARY KEY REFERENCES main_banner (id) ON DELETE CASCADE,
    position   INTEGER                  NOT NULL,
    is_new     BOOLEAN                  NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    CONSTRAINT uq_event_list_item_position UNIQUE (position),
    CONSTRAINT ck_event_list_item_position CHECK (position >= 1)
);

COMMENT ON TABLE event_list_item IS '이벤트 목록(/event) 카드 — 메인 공지 배너의 사진 배너를 골라 순서대로 둔다';
COMMENT ON COLUMN event_list_item.position IS '목록 순서(1부터)';
COMMENT ON COLUMN event_list_item.is_new IS '카드에 NEW 배지 — 하나라도 켜져 있으면 사용자 웹 헤더 「이벤트」 칸에 N';

-- 어드민 서버의 쓰기 권한. 역할이 없는 로컬·테스트에서는 건너뛴다.
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT, INSERT, UPDATE, DELETE ON event_list_item TO admin_api;
    ELSE
        RAISE NOTICE 'role admin_api 가 없어 이벤트 목록 표 GRANT 를 건너뛴다';
    END IF;
END $$;
