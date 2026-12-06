-- 티어표 주인을 계정으로도 가른다(ARCH-FDH-392 LD-17). 계정 칸이 차 있으면 계정만 보고, 비어 있으면 방문자 번호로 본다.
-- 한 사람이 여러 장 만들 수 있어 owner_visitor_id의 UNIQUE를 뺀다(V20이 이름 없이 만들어 Postgres 기본 이름이다).
-- deleted_at은 어드민 삭제다(LD-18). admin_api는 tier_board UPDATE 권한이 이미 있다.
ALTER TABLE tier_board
    ADD COLUMN owner_member_id uuid,
    ADD COLUMN deleted_at timestamptz,
    DROP CONSTRAINT tier_board_owner_visitor_id_key;

CREATE INDEX ix_tier_board_owner_member ON tier_board (owner_member_id)
    WHERE owner_member_id IS NOT NULL;
-- 계정 연동이 찾는 행 — 회원이 티어표를 열 때마다 돈다.
CREATE INDEX ix_tier_board_owner_visitor ON tier_board (owner_visitor_id)
    WHERE owner_member_id IS NULL;
