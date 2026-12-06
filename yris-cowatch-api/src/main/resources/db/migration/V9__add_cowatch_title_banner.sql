-- 같이보기 작품의 메인 배너용 포스터(5:2) S3 키. 기존 cover_asset_key는 목록용 포스터(16:9)로 그대로 쓴다.
-- 어드민이 올리고 지운다. 비어 있으면 방·로비 응답이 목록용 포스터 주소로 대신하고, 작품 조회는 키를 채우지 않고 NULL로 준다.
-- 기존 행은 NULL이고, 어드민 역할의 권한은 V3의 표 단위 GRANT가 새 열까지 덮는다.
ALTER TABLE cowatch_title ADD COLUMN banner_asset_key TEXT;
