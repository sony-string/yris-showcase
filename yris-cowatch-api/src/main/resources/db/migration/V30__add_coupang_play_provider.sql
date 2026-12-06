-- 쿠팡플레이 OTT(yris-cowatch-extension#66). V27·V28의 OTT 값 CHECK를 넓히고 영상 코드 형식에 쿠팡 갈래를 더한다.
-- 영상 코드 형식은 V29(TVING 영화 코드 M + 1~9자리) 위에 쌓는다 — 넷플릭스·TVING 식은 V29 글자 그대로다.
-- 넓히기만 한다 — 데이터는 바꾸지 않아 이 칸을 모르는 옛 태스크도 그대로 돈다. 제약 이름은 V27·V28 그대로다.
-- 쿠팡 작품·회차 코드는 소문자 UUID다. 판(version)은 쓰지 않는다 — 더빙판은 따로인 작품이라
-- cowatch_ott_title_version_check(TVING만 판)를 그대로 두면 쿠팡 행은 version NULL이다.
ALTER TABLE cowatch_ott_title
    DROP CONSTRAINT cowatch_ott_title_provider_check,
    ADD CONSTRAINT cowatch_ott_title_provider_check
        CHECK (provider IN ('NETFLIX', 'TVING', 'COUPANG_PLAY'));

ALTER TABLE cowatch_episode_link
    DROP CONSTRAINT cowatch_episode_link_provider_check,
    ADD CONSTRAINT cowatch_episode_link_provider_check
        CHECK (provider IN ('NETFLIX', 'TVING', 'COUPANG_PLAY')),
    DROP CONSTRAINT cowatch_episode_link_video_format_check,
    ADD CONSTRAINT cowatch_episode_link_video_format_check CHECK (
        (provider = 'NETFLIX'
         AND (video_id IS NULL OR video_id ~ '^[0-9]{1,20}$')
         AND (gone_video_id IS NULL OR gone_video_id ~ '^[0-9]{1,20}$'))
        OR (provider = 'TVING'
            AND (video_id IS NULL OR video_id ~ '^(E[0-9]{9}|M[0-9]{1,9})$')
            AND (gone_video_id IS NULL OR gone_video_id ~ '^(E[0-9]{9}|M[0-9]{1,9})$'))
        OR (provider = 'COUPANG_PLAY'
            AND (video_id IS NULL
                 OR video_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$')
            AND (gone_video_id IS NULL
                 OR gone_video_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$')));

ALTER TABLE cowatch_title_ott_status
    DROP CONSTRAINT cowatch_title_ott_status_provider_check,
    ADD CONSTRAINT cowatch_title_ott_status_provider_check
        CHECK (provider IN ('NETFLIX', 'TVING', 'COUPANG_PLAY'));

ALTER TABLE room
    DROP CONSTRAINT ck_room_provider,
    ADD CONSTRAINT ck_room_provider CHECK (provider IN ('NETFLIX', 'TVING', 'COUPANG_PLAY'));

ALTER TABLE schedule_slot
    DROP CONSTRAINT ck_schedule_slot_provider,
    ADD CONSTRAINT ck_schedule_slot_provider
        CHECK (provider IN ('NETFLIX', 'TVING', 'COUPANG_PLAY'));
