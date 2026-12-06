-- 0131: 카드 ↔ 사실 대응 — 어드민 값 교정이 「이 카드」를 지목하는 읽기 축.
--
-- 값 교정(`delta_correct`)은 대상 사실을 **접기 키**로 지목한다. 그런데 어드민이 화면에서 읽는 것은
-- 뷰 한 장과 그 안의 카드들이고, 뷰 본문에는 접기 키가 없다 — 있을 수도 없다. FE 뷰 계약 10종이
-- 전부 루트에 미선언 필드를 거부하도록 잠겨 있어 접기 키를 payload에 실으면 프로젝션 검증이 그 뷰를
-- 격리시키고, 실을 수 있다 해도 어드민 내부 식별자가 사용자 게시본까지 딸려 나간다.
--
-- 그래서 대응을 payload 밖에 따로 싣는다. 대응 자체는 새로 만드는 값이 아니다: 조립이 사실 payload를
-- 리스트 연결로 합치고 그 순서를 회차 오름차순으로 고정하므로, 뷰 배열의 i번째 항목이 어느 사실에서
-- 왔는지는 이미 결정적이었다. 물질화가 계산만 하고 버리던 것을 여기 영속한다.
--
-- 대응이 **판(version)마다 따로** 사는 이유는 카드 위치가 그 판의 payload에 매여 있기 때문이다.
-- 되돌리기로 옛 판이 다시 활성이 되면 그 판의 카드 배열이 돌아오므로 대응도 함께 돌아와야 한다.

-- ── 뷰 행에 카드 대응 ────────────────────────────────────────────────
-- 원소 하나 = 카드 한 장. `view_path`는 뷰 payload 안 위치(화면이 렌더한 카드와 짝짓는 축),
-- `fact_path`는 그 카드가 사실 payload 안에서 앉은 자리(교정이 실제로 덮을 곳)다. **둘이 다르다** —
-- 병합이 여러 사실의 배열을 이어 붙이므로 뷰의 세 번째 카드가 어떤 사실의 첫 항목일 수 있다.
-- `editable_fields`는 그 카드에서 사람이 고칠 수 있는 필드다(코드가 채우는 좌표·색·링크 주소와
-- 참조 필드는 빠진다 — 다음 물질화가 어차피 다시 덮는 값이다).
ALTER TABLE materialized_view ADD COLUMN IF NOT EXISTS card_target JSONB NOT NULL DEFAULT '[]'::jsonb;

COMMENT ON COLUMN materialized_view.card_target IS
    '카드 ↔ 사실 대응(어드민 값 교정 지목 축) — [{view_path,fold_key,fact_path,episode_ordinal,editable_fields}]';

-- ── 어드민 읽기 표면 ────────────────────────────────────────────────
-- 행 하나 = 검수 화면 카드 하나. `v_review_queue`에 컬럼으로 붙이지 않은 이유는 두 표면의 모수가
-- 다르기 때문이다 — 큐는 검수 대기 뷰 전량을 한 번에 읽는 목록이고, 카드 대응은 지금 펼쳐 본 뷰
-- 한 장에만 필요하다. 목록 질의에 카드 배열을 실으면 쓰지 않는 데이터를 매번 끌고 온다.
--
-- 활성 판만 낸다(다른 읽기 표면과 같은 술어): 어드민이 보는 것은 활성 판의 payload이므로 대응도
-- 같은 판이어야 화면과 어긋나지 않는다.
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
                                           AS editable_fields
FROM materialized_view mv
JOIN materialized_view_active ap
  ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
 AND ap.lang = mv.lang AND ap.block_type = mv.block_type
 AND ap.active_version = mv.version
CROSS JOIN LATERAL jsonb_array_elements(mv.card_target) AS t;

COMMENT ON VIEW contract.v_review_card_target IS
    '검수 화면 카드별 값 교정 지목 정보(활성 판) — 행 하나 = 카드 하나';

-- 어드민 롤 읽기 권한(롤 존재 가드 안 — 롤 없는 새 클러스터에서 이 파일이 죽으면 후속이 통째로 막힌다).
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_review_card_target TO yris_admin_api;
    END IF;
END
$$;
