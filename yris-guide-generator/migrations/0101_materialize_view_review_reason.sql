-- 0101 · materialize 소유 · view_review_reason(신규) + semantic_review·quality_review 확장
--
-- 이 라운드가 이 워커에 배정한 연번은 하나(0101)다. 세 DDL이 한 파일에 든 이유는 셋이 **같은 결함
-- 하나**를 고치기 때문이다: 검수 신호는 켜지는데 「무엇 때문에」가 데이터에 없다.
--   · 하네스 신호 17행 전부 재수리 라운드 0 — 배지만 있고 무엇을 했는지가 없다
--   · 전방 누출로 draft에 묶인 6행 중 4행은 마스킹·마커·자문이 전부 비어 근거가 없다
--   · 격리 신호 한 칸이 스키마 거부·필러 배지 드롭·400KB 초과를 함께 담는다
--   · 자문 54행 전부 leak_suspected=false, 판정 대신 산문 보고서 전문이 note에 들어 있다
--   · 품질 판정 fail 10건의 지적 목록이 빈 배열이고 정지 사유는 전부 no_progress다
--
-- ⚠️ **비차단**: 여기 실리는 값은 전부 검수 신호의 **사유**이지 게이팅 근거가 아니다. 게시 판정
--    권위는 gate①·②(결정적)와 격리 마커에 그대로 있다.
-- ⚠️ **원문 비저장**: 근거는 위치·좌표(필드 경로·회차·줄 앵커)로만 적는다. 자막·프로즈 원문을
--    사유 테이블로 옮기지 않는다(관측 마스킹 규율과 같은 축).

-- ══════════════════════════════════════════════════════════════════════
-- ① view_review_reason — 뷰 행이 「무엇 때문에」를 말하는 자리
-- ══════════════════════════════════════════════════════════════════════
-- 행 = (뷰 4튜플 × 사유 종류). 재물질화는 그 뷰의 사유 전량을 교체한다(뷰 행과 같은 수명) —
-- 낡은 사유가 새 산출을 설명하는 상태를 만들지 않는다.
--
-- 왜 materialized_view의 열이 아닌가: 사유는 종류마다 개수가 다르고(누출 delta N건) 구조도 다르다.
-- 한 행에 우겨넣으면 종류가 늘 때마다 뷰 행의 폭이 늘고, 없는 사유가 빈 열로 남아 「사유 없음」과
-- 「그 종류가 해당 없음」이 다시 구분되지 않는다.
--
-- reason_code는 종류별 닫힌 어휘이고 코드 정본은 pipeline/materialize/review_reason.py다
-- (enum류 TEXT+CHECK + 코드 레이어 검증 병행 — 공통 타입 규약). CHECK를 종류별로 좁게 걸지 않는
-- 이유는 어휘가 코드 쪽에서 늘 때 DDL이 먼저 막아 서지 않게 하기 위함이다 — 대신 종류는 닫는다.
CREATE TABLE IF NOT EXISTS view_review_reason (
    anime_id    BIGINT  NOT NULL,               -- yris_core.anime PK 논리 참조
    boundary_n  INTEGER NOT NULL,               -- 뷰 경계 회차
    lang        TEXT    NOT NULL CHECK (lang IN ('en', 'ko')),
    block_type  TEXT    NOT NULL,               -- 가이드 10블록 enum(0016과 같은 어휘)
    reason_kind TEXT    NOT NULL
                CHECK (reason_kind IN ('harness', 'forward_bleed', 'isolation')),
    reason_code TEXT    NOT NULL CHECK (btrim(reason_code) <> ''),  -- 빈 사유 금지
    detail      JSONB   NOT NULL DEFAULT '{}'::jsonb,  -- 근거(라운드·회차·줄 앵커·필드 경로)
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),

    PRIMARY KEY (anime_id, boundary_n, lang, block_type, reason_kind),
    CONSTRAINT view_review_reason_block_ck CHECK (block_type IN (
        'episode-summary', 'character-graph', 'season-summary', 'clue-board', 'timeline',
        'music-releases', 'world-memo', 'battle-record', 'deduction-board', 'ability-table'
    ))
);

-- 검수 큐 조인 축(작품별 사유 종류 조회) — 뷰 4튜플 조인은 PK가 받는다.
CREATE INDEX IF NOT EXISTS view_review_reason_anime_kind
    ON view_review_reason (anime_id, reason_kind);

-- ══════════════════════════════════════════════════════════════════════
-- ② semantic_review 확장(0053) — 자문 판정의 등급·근거
-- ══════════════════════════════════════════════════════════════════════
-- 자문이 구조화 출력으로 바뀌면서 판정이 불리언 하나에서 (의심 여부 · 심각도 · 근거 위치)로 늘었다.
-- note는 응답 원문 보관으로 남기고(진단), 판정은 이 열들이 진다.
-- 기존 행은 기본값이다: 옛 행은 산문 채널의 산물이라 등급·근거를 지어내 채울 근거가 없다.
ALTER TABLE semantic_review
    ADD COLUMN IF NOT EXISTS severity TEXT NOT NULL DEFAULT 'none'
        CHECK (severity IN ('none', 'low', 'medium', 'high')),
    ADD COLUMN IF NOT EXISTS evidence JSONB NOT NULL DEFAULT '[]'::jsonb;

-- ══════════════════════════════════════════════════════════════════════
-- ③ quality_review 확장(0024) — 사유 없는 fail 기록 금지
-- ══════════════════════════════════════════════════════════════════════
-- 실측: delta층 fail 10건이 findings=[] · stop_reason='no_progress'다. 검수자가 왜 불합격인지 알
-- 수 있는 정보가 0이다. 품질 판정은 참고용이라 뷰 상태를 강등하지 않는데(설계 확정), 그렇다면
-- **읽을 수 있는 사유**가 그 판정의 유일한 산출물이다 — 그것이 비어 있으면 기록의 값이 0이다.
ALTER TABLE quality_review
    ADD COLUMN IF NOT EXISTS stop_detail TEXT NOT NULL DEFAULT '';

-- 기존 fail 행 백필: 사유를 지어내지 않고 「구 스키마 기록분」임을 명시한다(추측 금지·공백 금지).
UPDATE quality_review
   SET stop_detail = '사유 미기록(구 스키마 기록분) — 정지 사유 ' || stop_reason
 WHERE decision = 'fail'
   AND btrim(stop_detail) = ''
   AND COALESCE(jsonb_array_length(findings), 0) = 0;

-- 앞으로는 DB가 막는다: fail이면 지적 목록이나 사유 문구 중 하나는 반드시 있다.
ALTER TABLE quality_review
    DROP CONSTRAINT IF EXISTS quality_review_fail_reason_ck;
ALTER TABLE quality_review
    ADD CONSTRAINT quality_review_fail_reason_ck CHECK (
        decision <> 'fail'
        OR COALESCE(jsonb_array_length(findings), 0) > 0
        OR btrim(stop_detail) <> ''
    );
