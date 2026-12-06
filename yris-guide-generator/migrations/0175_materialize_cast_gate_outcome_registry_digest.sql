-- 0175 · materialize 소유 · cast_gate_outcome.registry_digest — 병합·이름 분류의 뷰 반영 표식
--
-- 병합 간선(`entity.merged_into`)과 이름 분류(`entity.name_class`, 0171)는 원어 뷰의 노드·카드·가림을
-- 바꾸는데 delta 축이 없다. 같은 잡의 가공 단계 알림(정책·글로서리 변경)이 전면 재계획을 부르긴 하지만,
-- 잡이 물질화 도중 끊기면 그 알림이 사라지고, 어드민이 SQL로 고친 병합은 알림 자체가 없다. 그래서 작품
-- 축 1행에 「마지막으로 물질화를 끝까지 돈 시점의 병합·분류 지문」을 남긴다 — 다음 잡이 지금 지문과
-- 다르면 이미 산출된 원어 뷰 전량을 후보로 올리고, 입력 해시 비교(LLM 없음)가 실제로 바뀐 뷰만 거른다.
-- NULL = 아직 기록 없음(병합·분류가 없는 작품은 비교 없이 반영된 것으로 본다).

ALTER TABLE cast_gate_outcome
    ADD COLUMN IF NOT EXISTS registry_digest TEXT;
