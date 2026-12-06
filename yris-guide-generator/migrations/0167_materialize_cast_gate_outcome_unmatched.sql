-- 0167 · materialize 소유 · cast_gate_outcome 확장 — unmatched(무매칭 인물 목록)
-- 무매칭 처분이 「등재 없음·노드 제외」에서 「등재 유지·검수 대상」으로 바뀌었다. 그래서 dropped
-- (게이트가 표출에서 뺀 인물 — 정체 별칭·단역)에는 더 이상 무매칭이 실리지 않는데, 「이 인물이
-- 왜 검수 큐에 있나 / 목록과 왜 못 이었나」에 답할 영속은 여전히 필요하다. 실측: 위키 철자
-- 「Mikasa Ackermann」·호칭 민팅 「Dr. Jaeger」가 AniList 「Mikasa Ackerman」·「Grisha Yeager」와
-- 못 이어져 확신 46명 중 17명이 조용히 사라졌다 — 그 목록이 이 표의 dropped에만 남아 있었다.
-- unmatched = 게이트가 켜진 채 목록과 못 이은 확신 인물 entity_id 목록(JSONB — 원문 비저장).
-- 재적용 멱등(ADD COLUMN IF NOT EXISTS).

ALTER TABLE cast_gate_outcome
    ADD COLUMN IF NOT EXISTS unmatched JSONB NOT NULL DEFAULT '[]';
