-- 0147 · extract 소유 · entity_suspicion (0054 CHECK 교체 — 가면 대응 후보 사유 편입)
-- 정합이 출연 정체 별칭(alternativeSpoiler)으로 대조된 엔티티를 의심 큐에 보고하면서 사유가
-- 하나 새로 실린다(코드 정본 = `pipeline.reconcile.node`):
--   mask_link_candidate — 이 엔티티는 어느 출연 인물의 정체 별칭이다(가면↔본명 대응 후보).
--                         레지스트리 링크 스탬프는 유보 상태라(하향 제외 효력·방향 정본·해제
--                         영속 축이 함께 정해져야 안전) 대응은 이 관측으로만 흐른다. 매 정합이
--                         현재 상태 전량을 재보고한다 — 큐가 집합 교체라 신규만 내면 증발한다.
-- TEXT+CHECK 병행 규약대로 어휘를 CHECK에도 반영한다(코드만 늘리면 운영 insert가 죽는다).

ALTER TABLE entity_suspicion
    DROP CONSTRAINT IF EXISTS entity_suspicion_reason_ck;
ALTER TABLE entity_suspicion
    ADD CONSTRAINT entity_suspicion_reason_ck CHECK (reason IN (
        'ambiguous_merge', 'floating_reference', 'surname_family',
        'mask_reveal_blocked', 'ambiguous_name', 'filler_misclassification',
        'mask_link_candidate'
    ));
