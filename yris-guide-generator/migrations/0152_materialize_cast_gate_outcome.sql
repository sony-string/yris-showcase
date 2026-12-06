-- 0152 · materialize 소유 · cast_gate_outcome (출연 표출 게이트의 작품 축 관측 행)
-- 게이트 산출(발동·대조율·드롭 목록)의 실효 표면이 0이었다 — 조립 산출에 실려도 RunResult.detail
-- 개수 2칸이 전부였고 그마저 최근까지 러너가 버렸다. 「왜 이 인물이 관계도에 없나」(0146이
-- BACKGROUND 행을 남긴 이유로 든 그 질문)에 답할 영속이 이 표다: 작품당 1행 upsert, 잡 판정
-- 시점에 materialize 노드가 쓴다. 직전 상태가 남으므로 게이트 전이(발동↔해제) 관측과 향후
-- 히스테리시스(이중 임계)의 저장 전제를 겸한다 — 전이 1회 = 그 작품 전 뷰 재물질화(LLM 비용)라
-- 진동 빈도의 실측이 임계 폭 결정에 선행한다(값 🔴 방침).
-- dropped = 드롭된 인물 entity_id 목록(JSONB — 원문 비저장: 표시명은 레지스트리가 정본).
-- 계약 뷰 노출은 세우지 않는다(내부 영속까지 — 화면이 필요로 할 때 뷰 한 파일).

CREATE TABLE IF NOT EXISTS cast_gate_outcome (
    anime_id        BIGINT PRIMARY KEY,
    active          BOOLEAN NOT NULL,
    match_ratio     DOUBLE PRECISION NOT NULL,
    confident_total INTEGER NOT NULL,
    matched         INTEGER NOT NULL,
    dropped         JSONB NOT NULL DEFAULT '[]',
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
