-- 0184 · publish(contract) 소유 · 챗봇 전용 근거 뷰 3종 + `chatbot_api` 권한 + 계약 함수 PUBLIC 실행 회수
-- (FDH-254 — SPEC-FDH-112-read-view. 백킹 raw는 읽기만, DDL 비침범:
--  `embedding`·`glossary_entry` = FDH-92 · `delta_version`·`delta_fact`·`delta_active_pointer` = FDH-90 ·
--  `episode_axis`·`anime_meta` = FDH-89.)
--
-- 소비자: `yris-chatbot-api`(회차 추론 챗봇, FDH-112). DB 계정 `chatbot_api`로 이 세 뷰만 읽는다 —
-- 원천 테이블 권한 없음(ARCH-FDH-112 LD-6). 어드민과 같은 계약 표면이라 파이프라인 테이블이 바뀌면
-- 뷰가 쓰는 열의 삭제·타입 변경은 PG가 막아 그 마이그레이션이 먼저 실패한다(조용히 깨지지 않는다).
--
-- ① 진행도 경계 없음(ARCH §1): 사용자가 자기 진행도를 모르는 기능이라 as-of-N 필터를 두지 않는다.
--    `max_episode_touched`·lane·블록으로 거르지 않고, 응답을 회차 번호로만 한정하는 쪽이 대신 막는다
--    (C-1 예외, SD-1). 가이드 게이팅 축이 여기 들어오면 챗봇이 뒤 회차를 찾지 못한다.
-- ② 승인 필터 없음(SD-7): 근거는 활성 delta 전체다. 검수·게시 상태로 거르지 않고 물질화 뷰 표를
--    읽지 않는다 — 검수 전 회차도 근거가 된다(되돌릴 때는 SD-7 개정과 이 뷰 조건 한 곳, ARCH §7).
-- ③ delta id 정본은 `pipeline/store_bridge.py`의 `delta_id_for`다:
--      anime_id || ':' || episode_ordinal || ':' || block || ':' || fold_key || ':' || body_hash
--    `embedding.source_id`가 이 값이라 뷰가 같은 식으로 다시 만든다. PG는 이 규칙의 어긋남을 막지
--    못한다 — 규칙을 바꾸는 PR이 이 뷰도 함께 바꾼다(`migrations/README.md` 소유 표 행).
--    본문 해시가 빈 판은 id가 만들어지지 않으므로(`delta_id_for`가 거부) 그 판의 청크는 나오지 않는다.
-- ④ 청크와 판을 곱하지 않는다: 활성 판의 사실에서 delta id를 먼저 만들어 하나로 합친 뒤 임베딩에
--    붙인다. 한 판에 fold_key가 같은 사실이 둘이어도 청크 한 행이다. 새 색인은 없다 — 기존
--    `embedding_anime_source`·`delta_version_chain_idx`·`delta_fact_version_idx`와 각 기본 키로 읽는다
--    (규모 기준·인덱스 전환 조건은 SPEC-FDH-112-read-view §5.4).
--
-- 권한:
--   · `chatbot_api`에는 `contract` USAGE와 세 뷰 SELECT만 준다. role이 없으면 부여만 건너뛰고
--     NOTICE를 낸다 — 계정 생성은 infra(FDH-258)가 이 파일보다 먼저 한다. 늦게 만들어졌으면 새 연번
--     마이그레이션이 같은 부여 블록을 다시 낸다(0127·0136 선례).
--   · USAGE가 생기면 PUBLIC 실행이 남은 계약 함수(쓰기 계약, SECURITY DEFINER)를 챗봇 계정이 부를 수
--     있다. 그래서 적용 시점의 계약 함수 전부에서 PUBLIC 실행을 회수한다. 뒤에 계약 함수를 만드는
--     파일은 그 함수에 `REVOKE EXECUTE ON FUNCTION contract.<함수>(<인자 타입>) FROM PUBLIC;`을 둔다
--     (빠지면 PR CI `tests/contract/test_contract_grants.py`가 그 함수 이름으로 실패).
--   · `admin_api`의 권한(0136)은 바꾸지 않는다. 계약 함수마다 개별 부여가 있어 PUBLIC 회수 뒤에도
--     호출은 그대로이고, 새 뷰 SELECT는 0136의 기본 권한으로 받는다.
--   · 함수 소유자가 적용 계정과 다르면 그 함수의 회수는 경고만 내고 건너뛴다(운영은 배포 순서 4의
--     권한 확인이 잡는다).
--   · 뷰는 소유자 권한으로 원천을 읽는다(`security_invoker = false`) — 챗봇 계정에 원천 권한이 없다.
--
-- 멱등: `CREATE OR REPLACE VIEW` + 조건부 부여 + 회수라 같은 파일을 다시 적용해도 결과가 같다.
-- 트랜잭션: 파일 하나가 yoyo 트랜잭션 하나 — 뷰·회수·부여가 함께 적용되거나 함께 실패한다.

-- ══════════════════════════════════════════════════════════════════════
-- 근거 청크 — 활성 판 사실의 delta 임베딩 + 시즌 축
-- ══════════════════════════════════════════════════════════════════════
CREATE OR REPLACE VIEW contract.v_recall_chunk
WITH (security_invoker = false) AS
SELECT
    e.anime_id,
    d.episode_ordinal,
    a.season,
    a.in_season_no,
    d.block,
    e.chunk_key,
    e.chunk_text,
    e.model,
    e.dimension,
    e.embedding
FROM (
    -- 활성 판 사실의 delta id(위 ③). 같은 id는 하나로 합친다(위 ④).
    SELECT DISTINCT
        v.anime_id,
        v.episode_ordinal,
        v.block,
        v.anime_id::text || ':' || v.episode_ordinal::text || ':' || v.block
            || ':' || f.fold_key || ':' || v.body_hash AS delta_id
    FROM delta_active_pointer p
    JOIN delta_version v
      ON v.anime_id = p.anime_id
     AND v.episode_ordinal = p.episode_ordinal
     AND v.block = p.block
     AND v.version = p.active_version
    JOIN delta_fact f ON f.delta_version_id = v.delta_version_id
    WHERE v.body_hash <> ''
) d
JOIN embedding e
  ON e.anime_id = d.anime_id
 AND e.source_id = d.delta_id
 AND e.source_kind = 'delta'
JOIN episode_axis a
  ON a.anime_id = d.anime_id
 AND a.episode_ordinal = d.episode_ordinal
WHERE a.season IS NOT NULL
  AND a.in_season_no IS NOT NULL;

-- ══════════════════════════════════════════════════════════════════════
-- 글로서리 — 철회되지 않은 등재(인물·용어 행 모두), 표기가 비었으면 빈 값 그대로
-- ══════════════════════════════════════════════════════════════════════
CREATE OR REPLACE VIEW contract.v_recall_glossary
WITH (security_invoker = false) AS
SELECT
    g.anime_id,
    g.entity_id,
    g.surface_en,
    g.display_ko
FROM glossary_entry g
WHERE g.withdrawn_at IS NULL;

-- ══════════════════════════════════════════════════════════════════════
-- 작품 — 작품마다 1행, 제목이 비었으면 빈 값 그대로
-- ══════════════════════════════════════════════════════════════════════
CREATE OR REPLACE VIEW contract.v_recall_anime
WITH (security_invoker = false) AS
SELECT
    m.anime_id,
    m.title_ko,
    m.title_english
FROM anime_meta m;

-- ══════════════════════════════════════════════════════════════════════
-- 계약 함수 PUBLIC 실행 회수 — role 존재와 관계없이 적용
-- ══════════════════════════════════════════════════════════════════════
REVOKE EXECUTE ON ALL FUNCTIONS IN SCHEMA contract FROM PUBLIC;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 챗봇 계정에 세 뷰만(원천 테이블·다른 계약 뷰·계약 함수 미부여)
-- ══════════════════════════════════════════════════════════════════════
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'chatbot_api') THEN
        GRANT USAGE ON SCHEMA contract TO chatbot_api;
        GRANT SELECT ON contract.v_recall_chunk TO chatbot_api;
        GRANT SELECT ON contract.v_recall_glossary TO chatbot_api;
        GRANT SELECT ON contract.v_recall_anime TO chatbot_api;
    ELSE
        -- 계정 없는 로컬에서도 적재가 끝까지 돌게 조건부로 두되, 스킵을 조용히 두지 않는다 —
        -- 운영에서 이 줄이 뜨면 계정이 아직 없거나 이름이 어긋난 것이다.
        RAISE NOTICE '0184: role chatbot_api 가 없어 챗봇 근거 뷰 GRANT 를 건너뛴다 — 챗봇은 근거를 읽지 못한다';
    END IF;
END $$;
