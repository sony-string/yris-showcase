-- 0195: 카드 출처 곁표 — 카드 한 장을 이룬 회차별 사실(원천 교정이 고를 대상).
--
-- 0131의 카드 대응은 카드마다 사실 **하나**를 가리킨다. 그런데 누적 블록의 카드는 같은 접기 키의
-- 여러 회차 사실이 접힌 것이다(인물 서술 = 도입 회차 문단 + 뒤 회차 문단, 능력표 행 = 회차마다
-- 붙은 설명). 대응은 접힌 결과의 최신 회차만 가리키므로, 4화 문단이 틀린 카드를 고치면 9화 사실이
-- 바뀐다. 이 표는 그 카드가 지금 보여 주는 값을 낸 회차 사실 전부를 싣는다.
--
-- 뷰 행(`materialized_view.card_target`)이 아니라 곁표인 이유: 출처는 읽기 보조라 뷰 입력 해시와
-- 번역 원천 지문 밖에 있어야 한다. 행 안에 실으면 출처를 처음 싣는 배포가 전 뷰를 다시 만들어 승인을
-- 전부 닫거나, 다시 만들지 않으면 이미 산출된 뷰에는 출처가 영영 없다. 곁표는 물질화가 뷰를 새로
-- 쓸 때뿐 아니라 같은 입력이라 건너뛸 때도 채운다 — 판을 새로 쓰지 않고 출처만 따라온다.
--
-- 행은 **뷰 판(언어·판 번호)에 묶인다.** 카드 좌표(자리·접기 키·사실 경로·회차)만으로는 카드 내용을 다
-- 가리지 못한다 — 앞 회차 사실을 고쳐 중첩 관계선의 순서가 바뀌면 같은 좌표에 다른 관계선이 앉는다.
-- 판에 묶어 두면 되돌리기로 옛 판이 활성이 되거나, 원어가 다시 만들어지고 번역이 아직 따라오지 않은
-- 동안에도 그 판에 맞지 않는 출처가 붙지 않는다. 원어 행은 물질화가 그 원어 판을 쓰거나 건너뛸 때
-- 싣고, 번역 행은 번역 판이 원어 판에서 만들어졌거나 그 원어 판과 같은 입력임이 확인될 때 원어
-- 행을 옮겨 싣는다(사실은 원어로만 저장되고 번역 판의 카드 대응은 원어 판을 그대로 상속한다).

CREATE TABLE IF NOT EXISTS materialized_view_card_source (
    anime_id        BIGINT      NOT NULL,
    boundary_n      INTEGER     NOT NULL,
    lang            TEXT        NOT NULL CHECK (lang IN ('en', 'ko')),
    block_type      TEXT        NOT NULL,
    -- 카드 자리 — 카드 대응(0131) 원소의 `view_path`와 같은 값.
    view_path       TEXT        NOT NULL,
    -- 이 출처가 맞는 그 언어 뷰의 판 번호. 읽기 표면은 활성 판과 같을 때만 붙인다.
    view_version    INTEGER     NOT NULL,
    -- 이 출처를 계산할 때의 카드 대응 좌표. 읽기 표면은 이 셋이 활성 판의 대응과 **같을 때만** 출처를
    -- 붙인다 — 뷰가 다시 만들어져 카드 자리가 바뀌었는데 곁표가 아직 옛 카드를 들고 있으면 엉뚱한
    -- 카드에 출처가 붙는다.
    fold_key        TEXT        NOT NULL,
    fact_path       TEXT        NOT NULL,
    episode_ordinal INTEGER     NOT NULL,
    -- [{fold_key, episode_ordinal, fact_path, fields: {필드: 원어 값}}] 회차 오름차순. 원소의 접기 키는
    -- 그 사실이 실린 체인의 저장 키다(같은 카드로 접힌 사실들이 저장 키가 다를 수 있다).
    sources         JSONB       NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (anime_id, boundary_n, lang, block_type, view_path)
);

COMMENT ON TABLE materialized_view_card_source IS
    '카드별 회차 사실 출처(원천 교정 지목 보조) — 뷰 판에 묶임, 원어는 물질화·번역은 원어 행을 옮겨 실음';

-- ── 어드민 읽기 표면 — 0131 정의에 `sources` 1열을 말미에 붙인다 ─────────────
-- 곁표 행이 없거나, 활성 판이 아닌 판의 행이거나, 좌표가 활성 판 대응과 다르면 NULL이다(어드민은 그
-- 카드의 원천 교정을 닫는다).
CREATE OR REPLACE VIEW contract.v_review_card_target AS
SELECT
    mv.anime_id,
    mv.boundary_n,
    mv.lang,
    mv.block_type,
    t->>'view_path'                        AS view_path,
    t->>'fold_key'                         AS fold_key,
    t->>'fact_path'                        AS fact_path,
    NULLIF(t->>'episode_ordinal', '')::int AS episode_ordinal,
    ARRAY(SELECT jsonb_array_elements_text(COALESCE(t->'editable_fields', '[]'::jsonb)))
                                           AS editable_fields,
    cs.sources                             AS sources
FROM materialized_view mv
JOIN materialized_view_active ap
  ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
 AND ap.lang = mv.lang AND ap.block_type = mv.block_type
 AND ap.active_version = mv.version
CROSS JOIN LATERAL jsonb_array_elements(mv.card_target) AS t
LEFT JOIN materialized_view_card_source cs
  ON cs.anime_id = mv.anime_id AND cs.boundary_n = mv.boundary_n
 AND cs.lang = mv.lang AND cs.block_type = mv.block_type
 AND cs.view_version = mv.version
 AND cs.view_path = t->>'view_path'
 AND cs.fold_key = t->>'fold_key'
 AND cs.fact_path = t->>'fact_path'
 AND cs.episode_ordinal = NULLIF(t->>'episode_ordinal', '')::int;

COMMENT ON VIEW contract.v_review_card_target IS
    '검수 화면 카드별 값 교정 지목 정보(활성 판) — 행 하나 = 카드 하나, sources = 회차별 사실(없으면 NULL)';

-- 어드민 롤 읽기 권한 — 뷰 재정의는 기존 부여를 유지하지만, 0131이 롤 없이 적용된 클러스터에서도
-- 이 파일이 같은 결과를 내도록 다시 부여한다(롤 존재 가드 안).
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_review_card_target TO yris_admin_api;
    END IF;
END
$$;
