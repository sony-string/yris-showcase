-- materialized_view — 물질화 소유 테이블(정본 DDL).
-- 소유: (materialize). 컬럼명은 픽스처 스키마(tests/support/pg_fixtures.py)와 정렬 —
-- 통합 시 publish의 -m pg 로컬 백킹 픽스처를 제거하고 이 테이블에 계약 뷰 6종을 얹는다.
--
-- ⚠️ 번호 정합(재조정 완료): develop(0001·0002) 뒤 병렬 슬라이스 대역을 통합 시 스파인 순서로
--    재정합했다 — 이 테이블은 0016(materialize 소유). 소유 매핑은 migrations/README.md.
--
-- enum류 = TEXT + CHECK + 코드 레이어 검증 병행(공통 규약).
-- ⚠️ 이 세션엔 로컬 PG가 없어 라이브 실행으로 검증되지 않았다(store_pg.py 선례 동형 — 보고 사항).

CREATE TABLE IF NOT EXISTS materialized_view (
    -- ── 식별자 4튜플(정규화: lang en|ko · block enum 10종 · 작품 ID 키 구분자 금지) ──
    anime_id    BIGINT  NOT NULL,
    boundary_n  INTEGER NOT NULL,                    -- 스포일러 경계(as-of-N 누적 뷰). episode_n 금지.
    lang        TEXT    NOT NULL CHECK (lang IN ('en', 'ko')),
    block_type  TEXT    NOT NULL CHECK (block_type IN (
        'episode-summary', 'character-graph', 'season-summary', 'clue-board', 'timeline',
        'music-releases', 'world-memo', 'battle-record', 'deduction-board', 'ability-table'
    )),

    -- ── 상태 — materialize는 draft만 산출(validated 이후 = 전이). ──
    status      TEXT    NOT NULL DEFAULT 'draft' CHECK (status IN (
        'draft', 'validated', 'approved', 'published', 'hidden'
    )),

    -- ── 입력 해시(완전성) · payload(FE view 계약·게시 스키마 필드만) ──
    input_hash  TEXT    NOT NULL,
    payload     JSONB   NOT NULL DEFAULT '{}'::jsonb,

    -- ── 위험 신호 6종(명칭 고정 — v_review_queue 노출. materialize 집계·스탬프) ──
    signal_forward_bleed    BOOLEAN NOT NULL DEFAULT false,
    signal_harness          BOOLEAN NOT NULL DEFAULT false,
    signal_enriched_auto    BOOLEAN NOT NULL DEFAULT false,
    signal_name_auto        BOOLEAN NOT NULL DEFAULT false,
    signal_masking_fallback BOOLEAN NOT NULL DEFAULT false,
    signal_isolation        BOOLEAN NOT NULL DEFAULT false,

    -- ── gate 통과 기록(검역 해제 재확인 가드 재료 — 전이 가드) ──
    -- fail-closed: 게이트 미실행 행이 통과를 주장하면 안 된다(검역 해제 WHERE gate1_passed
    -- AND gate2_passed가 신뢰하는 값 — 생산자 materialize는 어차피 명시 기록). DEFAULT false.
    -- ⚠️ pg_fixtures.py는 DEFAULT true로 선행 사용 중 — 정본은 이 DDL(fail-closed).
    -- 통합 시 픽스처를 이 값으로 정렬(라이브 DDL 재적용 검증 = 오케스트레이터).
    gate1_passed BOOLEAN NOT NULL DEFAULT false,
    gate2_passed BOOLEAN NOT NULL DEFAULT false,

    -- ── 격리/폴백 마커(publish 승격 배제 사유. NULL = 정상 대상) ──
    isolation_marker TEXT CHECK (isolation_marker IN (
        'materialize_fail', 'schema_reject', 'oversize_400kb', 'quarantine', 'translation_fail'
    )),

    -- ── 승인·승계·해제·검역-확인 이력(publish 기록분 — 오케스트레이터 확정 크로스 슬라이스) ──
    approved_at             TIMESTAMPTZ,
    published_at            TIMESTAMPTZ,
    is_succession           BOOLEAN NOT NULL DEFAULT false,
    released_by             BIGINT,       -- forward-bleed 검역 해제자(사람-필수 해제 감사)
    released_at             TIMESTAMPTZ,
    quarantine_confirmed_by BIGINT,       -- 검역 유지 확인자(confirm_quarantine_hold — 상태 전이 없음)
    quarantine_confirmed_at TIMESTAMPTZ,

    PRIMARY KEY (anime_id, boundary_n, lang, block_type)
);

-- 검수 큐(v_review_queue) 필터·승격 큐(v_promotion_queue) 스캔 지원 인덱스(소비측 뷰 원천).
CREATE INDEX IF NOT EXISTS idx_materialized_view_status
    ON materialized_view (anime_id, status);

-- 격리/신호 뷰 필터(어드민 검수 신호 필터 뷰 — 부분 인덱스로 clean 다수에서 신호분만 빠르게).
CREATE INDEX IF NOT EXISTS idx_materialized_view_isolation
    ON materialized_view (anime_id) WHERE isolation_marker IS NOT NULL;
