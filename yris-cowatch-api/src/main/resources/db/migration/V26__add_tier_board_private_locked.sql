-- 비공개는 목록에 주소를 내지 않는다 — 주소가 곧 초대장이라 아는 사람은 그대로 들어온다. 잠금은 주인까지 모두의 이동을 막는다.
ALTER TABLE tier_board
    ADD COLUMN is_private boolean NOT NULL DEFAULT false,
    ADD COLUMN is_locked boolean NOT NULL DEFAULT false;
