-- 0151 · subtitle 소유 · reliability_score (채점 당시 증거 상한 스탬프 — 재채점 축)
-- score_future_evidence_cap을 바꿔도 기존 채점 행은 영원히 재채점되지 않았다 — exists가 「행
-- 있음 + 미완 아님」만 보므로 상한 40이 모자라 재측정 후 올려도(값 🔴 예정) 옛 판정이 그대로
-- 남는다. 채점 당시 cap을 행에 스탬프하고 exists가 현재 설정과 비교한다: 다르면 그 delta만
-- 재진입(재채점). 반경이 예측 가능한 것이 이 좁은 축의 선택 이유다 — 증거 집합까지 축에 넣으면
-- 자막 수집이 늘 때마다 전 delta 재채점이 된다(LLM 비용 폭발).
-- NULL = 레거시 행(스탬프 도입 전) — 미지 통과가 아니라 1회 재진입으로 처리한다(출연 축
-- process._cast_axis_hash의 결손 재진입 선례 그대로: upsert·격리 위라 강등이 없고, 안 하면
-- 영영 발동하지 않는다).

ALTER TABLE reliability_score
    ADD COLUMN IF NOT EXISTS scored_evidence_cap INTEGER;
