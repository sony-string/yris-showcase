-- 0054 · extract 소유 · entity_suspicion — 정합 의심 surface 큐 백킹
--
-- 존재 이유: 정합 노드(가드)의 의심 surface는 「어드민 큐 신호·회귀 가시화」가 계약인데
-- 프로덕션 조립조차 `InMemorySuspicionSink`를 물고 있었다 — 프로세스가 끝나면 신호가 함께
-- 사라져 어드민이 볼 것이 없었다. 이 테이블이 그 큐의 백킹이다.
--
-- ⚠️ **행 수명 = 마지막 정합 실행**(해소 명령 없음). 정합은 상태 수렴 연산이라 DAG 노드로 매번
--    다시 돌고(`ReconcileNode.exists` → False), 그때마다 그 작품의 의심 집합을 **통째로 교체**한다.
--    원인이 교정되면(용어 교정·delta 교정·이름 정책) 다음 정합 실행에서 그 행이 안 나오고 큐에서
--    자연 소멸한다 — 그래서 `review_command` 어휘를 늘리지 않는다(해소 명령 신설 = 같은 상태를
--    두 축으로 관리하는 것이고, 사람이 닫은 의심이 다음 실행에 되살아나면 큐가 거짓말을 한다).
--    "언제 마지막으로 관측됐는가"는 `observed_at`이 진다.
--
-- 사유 어휘 = `reconcile.reconcile.Suspicion.reason` 4종(코드 정본 — TEXT+CHECK 병행 규약).

CREATE TABLE IF NOT EXISTS entity_suspicion (
    anime_id    BIGINT NOT NULL,                 -- yris_core.anime PK 논리 참조(4항)
    subject     TEXT   NOT NULL,                 -- entity_id 또는 토큰(원문 아님 — 식별자·표면)
    reason      TEXT   NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL DEFAULT now(),  -- 마지막 정합 실행 시각
    PRIMARY KEY (anime_id, subject, reason),
    CONSTRAINT entity_suspicion_reason_ck CHECK (reason IN (
        'ambiguous_merge', 'floating_reference', 'surname_family',
        'mask_reveal_blocked', 'ambiguous_name', 'filler_misclassification'
    ))
);

CREATE INDEX IF NOT EXISTS entity_suspicion_anime_reason
    ON entity_suspicion (anime_id, reason);
