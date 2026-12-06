-- 같이보기 편성표 — 한 주(월 00:00 ~ 다음 월 00:00 KST)에 잡은 같이보기 시간 한 칸이 한 행이다(cowatch-api#47 · FDH-380 · 편성표 계약 v2).
-- 행은 지우지 않는다. 취소는 cancelled_at을 채우고, 지난 주에 시작한 편성은 조회가 거르기만 한다. 편성 실행(admin_api)이 기록으로 읽는다.
-- 상태(예정·열림·진행·끝)는 칸으로 두지 않는다 — 조회 때 시각과 이어진 방(room)으로 계산한다.
-- 회원 편성은 cowatch-api가, 운영 편성(scheduled_by NULL)은 admin-api가 이 표에 직접 넣고 취소한다(cowatch-api 내부 API는
-- 없다). 그래서 누가 넣든 지켜야 하는 규칙(겹침·회원 주 1개·30분 단위·길이·주 시작 값)은 DB 제약으로 둔다.
-- 취소된 행은 어디에도 없는 것으로 본다 — 겹침 제약·회원 주 유일 색인도 취소 안 된 행만 센다.
CREATE TABLE schedule_slot (
    -- 편성 ID. API slotId 그대로다. cowatch-api는 UUID v7, 어드민은 아무 UUID로 넣는다.
    id                       uuid        PRIMARY KEY,
    -- 시작 시각이 속한 주의 월 00:00 KST. 회원당 주 1개 색인의 키다.
    week_start               timestamptz NOT NULL,
    starts_at                timestamptz NOT NULL,
    -- 시작 + 범위 안 회차 러닝타임 합. 다음 주로 넘어가도 된다.
    ends_at                  timestamptz NOT NULL,
    cowatch_title_id         bigint      NOT NULL REFERENCES cowatch_title (id),
    start_cowatch_episode_id bigint      NOT NULL REFERENCES cowatch_episode (id),
    end_cowatch_episode_id   bigint      NOT NULL REFERENCES cowatch_episode (id),
    -- 편성한 회원 uid(AT sub). core 계정의 논리 참조다(외래키 없음). NULL이면 운영 편성이다.
    scheduled_by             uuid,
    -- 마지막으로 이어진 방(room.room_uid)의 논리 참조(외래키 없음). 봇이 같은 편성으로 방을 다시 열면 새 방으로 바뀐다. 어드민은 NULL로 넣는다.
    room_uid                 uuid,
    -- 취소한 시각. NULL이면 살아 있는 편성이다.
    cancelled_at             timestamptz,
    created_at               timestamptz NOT NULL DEFAULT now(),
    -- 방을 잇거나 취소할 때 바뀐다.
    updated_at               timestamptz NOT NULL DEFAULT now(),
    -- 끝은 시작보다 뒤, 길이는 3시간까지(cowatch-api 설정 yris.schedule.max-duration과 같은 값).
    CONSTRAINT ck_schedule_slot_time
        CHECK (ends_at > starts_at AND ends_at - starts_at <= interval '3 hours'),
    -- 시작은 30분 단위(UTC 에포크 초가 1,800의 배수, 초 아래도 0). KST 오프셋이 시간 단위라 KST :00·:30과 같다.
    CONSTRAINT ck_schedule_slot_half_hour
        CHECK (mod(extract(epoch FROM starts_at), 1800) = 0),
    -- 주 시작 값은 시작 시각의 KST 주 월 00:00이어야 한다.
    CONSTRAINT ck_schedule_slot_week_start
        CHECK (week_start = (date_trunc('week', starts_at AT TIME ZONE 'Asia/Seoul') AT TIME ZONE 'Asia/Seoul')),
    -- 취소 안 된 다른 편성과 1초라도 겹치면 막는다. 반열린 구간이라 끝과 다음 시작이 같으면 겹치지 않는다.
    -- 동시에 두 요청이 와도 하나만 들어간다. 범위 식 하나의 GiST라 btree_gist 확장이 필요 없다.
    CONSTRAINT ex_schedule_slot_overlap
        EXCLUDE USING gist (tstzrange(starts_at, ends_at, '[)') WITH &&) WHERE (cancelled_at IS NULL)
);

-- 회원당 주 1개 — 취소 안 된 회원 행만 센다. 취소하면 자리가 돌아오고, 운영 편성(NULL)은 이 색인에 들지 않는다.
-- cowatch-api는 위반(23505)을 slot-limit으로 답한다. 이름을 바꾸지 않는다.
CREATE UNIQUE INDEX uk_schedule_slot_member_week ON schedule_slot (scheduled_by, week_start)
    WHERE cancelled_at IS NULL AND scheduled_by IS NOT NULL;
-- 방 요약 복구가 방으로 이어진 편성을 찾는다.
CREATE INDEX idx_schedule_slot_room ON schedule_slot (room_uid) WHERE room_uid IS NOT NULL;
-- 이번 주 조회는 시작 시각 범위로 고른다.
CREATE INDEX idx_schedule_slot_starts_at ON schedule_slot (starts_at);

-- 어드민 권한 — 편성 실행 읽기, 운영 편성 넣기, 운영 편성 취소(cancelled_at·updated_at 두 칸만 고친다).
-- 역할이 없는 로컬·테스트에서는 건너뛴다(V12·V14와 같은 방식).
-- admin_api는 room 권한이 없다 — 방을 열지 말지는 starts_at·room_uid로 본다.
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT, INSERT ON schedule_slot TO admin_api;
        GRANT UPDATE (cancelled_at, updated_at) ON schedule_slot TO admin_api;
    ELSE
        RAISE NOTICE 'role admin_api 가 없어 편성표 GRANT 를 건너뛴다';
    END IF;
END $$;
