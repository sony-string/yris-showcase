-- 0203 · publish(contract) 소유 · 어드민 사실 목록 계약 뷰 4종 + 검수 큐 다시 만들어질 뷰 두 열
--
-- 어드민이 블록 뷰가 아니라 그 뷰를 만든 **원천 사실**을 보고 고치는 표면이다. 백킹 raw는 읽기만 한다:
--   `delta_version`·`delta_fact`·`delta_active_pointer`(0010·0062·0199) · `entity`(0008·0171) ·
--   `glossary_entry`(0012·0121) · `reliability_score`(0018·0151·0160) · `materialized_view`·
--   `materialized_view_active`·`materialized_view_card_source`(0016·0109·0131·0134·0195) ·
--   `view_rebuild_pending`(0200) · `episode_plot_basis`(0189) · `source_chunk`(0006) · `episode_axis`(0003) ·
--   `subtitle_synopsis`·`subtitle_synopsis_sentence`(0191) · `enrichment_candidate`(0019) · `subtitle_fact`(0017).
--
-- ① 활성 사실 조인은 0184 형식(포인터 → 활성 판 → 사실)이다. 같은 판에 같은 접기 키가 둘 이상이면 판 안
--    `delta_fact_id` 순번(`fact_ordinal`)과 같은 키 수(`same_key_count`)로 가른다 — `delta_fact_id`는 교정·보강마다
--    새 판이 쌓이며 바뀌어 식별자로 쓰지 않는다.
-- ② delta id는 `pipeline/store_bridge.py`의 `delta_id_for`와 같은 식이다(0184와 같은 의존 — 규칙을 바꾸는 PR이
--    이 뷰도 함께 바꾼다). 본문 해시가 빈 판은 id가 없고 위험 상태가 `unknown`이다.
-- ③ 무거운 열은 하위 조회로 목록에 둔다. 뷰가 평탄화되므로 조회가 쓰지 않는 열은 계산되지 않고, 작품·회차·
--    블록·접기 키 조건이 원천 표 색인까지 내려간다(창 함수·DISTINCT를 쓰면 둘 다 막힌다). 사용처 뷰는 쓰임
--    종류마다 갈래를 나눠 종류를 상수로 둔다 — 종류 조건이 다른 갈래를 계획 때 지운다.
-- ④ 항목 지문은 `pipeline.materialize.fact_item.item_digests`와 같은 값이다: 배열 안 객체 전부(부모 먼저)를
--    경로(점 구분, 배열 원소는 번호) → {full: 원소 전체, own: 객체 배열 값을 뺀 자기 필드}의 `jsonb::text`
--    UTF-8 sha256으로 싣는다. 인용 문장 지문은 `pipeline.extract.delta.cited_digest_for`와 같은 값이다: 인용 줄
--    번호를 중복 없이 오름차순으로, 그 줄 원문을 줄바꿈으로 이어 sha256(줄 하나라도 범위 밖이면 NULL).
--    위키 줄은 살균 본문을 줄바꿈으로 나눈 것(`regexp_split_to_array` — 빈 본문도 빈 줄 하나다. `string_to_array`는
--    빈 배열을 내 파이썬과 갈린다), 자막 줄은 그 판의 채택 문장을 순번 순으로 1부터 다시 센 것이다.
-- ⑤ 뷰는 예외를 던지지 않는다 — 형변환은 형태를 확인한 뒤에만 하고, 어긋나면 NULL이다.
--
-- 권한: 새 뷰 넷은 어드민 계정(`admin_api`·`yris_admin_api`)에만 준다. 챗봇 계정은 근거 뷰 셋(0184)만 읽는다.
-- 멱등: `CREATE OR REPLACE VIEW` + `CREATE INDEX IF NOT EXISTS` + 조건부 부여라 다시 적용해도 결과가 같다.

-- 카드 출처 곁표를 작품·블록·언어로 읽는 사용처 조회의 색인(PK는 경계가 둘째 열이라 블록 조건을 못 탄다).
CREATE INDEX IF NOT EXISTS materialized_view_card_source_anime_block
    ON materialized_view_card_source (anime_id, block_type, lang);

-- ══════════════════════════════════════════════════════════════════════
-- 사실 목록 — 활성 사실 1행
-- ══════════════════════════════════════════════════════════════════════
CREATE OR REPLACE VIEW contract.v_delta_fact
WITH (security_invoker = false) AS
SELECT
    b.anime_id,
    b.episode_ordinal,
    b.block,
    b.lane,
    b.filler_arc_id,
    b.fold_key,
    b.canonical_fold_key,
    -- 대상 이름표 — 엔티티 키 블록은 대표 키의 글로서리 영어 표기, 주제형은 주제어 경로 첫 원소 값(없으면 키).
    CASE
        WHEN b.block IN ('character-graph', 'ability-table', 'battle-record') THEN COALESCE(
            (SELECT NULLIF(g.surface_en, '')
               FROM glossary_entry g
              WHERE g.anime_id = b.anime_id
                AND g.entity_id = b.canonical_fold_key
                AND g.withdrawn_at IS NULL),
            b.canonical_fold_key)
        WHEN b.block = 'clue-board' THEN COALESCE(NULLIF(b.payload -> 'clue' -> 0 ->> 'title', ''), b.fold_key)
        WHEN b.block = 'timeline' THEN COALESCE(NULLIF(b.payload -> 'timeline' -> 0 ->> 'title', ''), b.fold_key)
        WHEN b.block = 'world-memo' THEN COALESCE(NULLIF(b.payload -> 'worldMemo' -> 0 ->> 'title', ''), b.fold_key)
        WHEN b.block = 'music-releases' THEN COALESCE(NULLIF(b.payload -> 'music' -> 0 ->> 'title', ''), b.fold_key)
        WHEN b.block = 'deduction-board' THEN COALESCE(NULLIF(b.payload ->> 'scope', ''), b.fold_key)
        ELSE b.fold_key
    END AS subject_label,
    b.fact_ordinal,
    b.same_key_count,
    b.kind,
    b.payload,
    b.citations,
    (WITH RECURSIVE walk(path, node, in_array) AS (
         SELECT ''::text, b.payload, false
         UNION ALL
         SELECT CASE WHEN w.path = '' THEN c.name ELSE w.path || '.' || c.name END, c.node, c.in_array
           FROM walk w
           CROSS JOIN LATERAL (
               SELECT e.key AS name, e.value AS node, false AS in_array
                 FROM jsonb_each(CASE WHEN jsonb_typeof(w.node) = 'object' THEN w.node ELSE '{}'::jsonb END) e
               UNION ALL
               SELECT (a.ord - 1)::text, a.value, true
                 FROM jsonb_array_elements(CASE WHEN jsonb_typeof(w.node) = 'array' THEN w.node ELSE '[]'::jsonb END)
                      WITH ORDINALITY AS a(value, ord)
           ) c
     )
     SELECT COALESCE(jsonb_object_agg(w.path, jsonb_build_object(
                'full', encode(sha256(convert_to(w.node::text, 'UTF8')), 'hex'),
                'own', encode(sha256(convert_to((
                    SELECT COALESCE(jsonb_object_agg(o.key, o.value), '{}'::jsonb)
                      FROM jsonb_each(w.node) o
                     WHERE CASE WHEN jsonb_typeof(o.value) = 'array'
                                THEN EXISTS (SELECT 1 FROM jsonb_array_elements(o.value) x
                                              WHERE jsonb_typeof(x) <> 'object')
                                ELSE true END
                )::text, 'UTF8')), 'hex'))), '{}'::jsonb)
       FROM walk w
      WHERE w.in_array AND jsonb_typeof(w.node) = 'object') AS item_digests,
    (SELECT ov.provenance
       FROM delta_version ov
      WHERE ov.anime_id = b.anime_id AND ov.episode_ordinal = b.episode_ordinal AND ov.block = b.block
        AND ov.version = b.origin_version) AS fact_origin,
    b.origin_version,
    b.extracted_at,
    b.delta_id,
    CASE
        WHEN b.delta_id IS NULL THEN 'unknown'
        WHEN rs.delta_id IS NULL THEN 'not_scored'
        WHEN rs.scoring_incomplete_isolated THEN 'scoring_incomplete'
        ELSE 'scored'
    END AS risk_state,
    COALESCE(rs.forward_bleed, false) AS forward_bleed,
    COALESCE(rs.hallucination, false) AS hallucination,
    COALESCE(rs.hallucination_claims, '[]'::jsonb) AS hallucination_claims,
    COALESCE(rs.scoring_quality_marker, false) AS scoring_quality_marker,
    -- 수집 곡 사실만 읽기 전용이다 — 수집 묶음에 섞여 이어진 LLM 곡 사실은 기원이 추출이라 거짓이다.
    CASE WHEN b.block = 'music-releases' THEN COALESCE(
        (SELECT ov.provenance = 'collected'
           FROM delta_version ov
          WHERE ov.anime_id = b.anime_id AND ov.episode_ordinal = b.episode_ordinal AND ov.block = b.block
            AND ov.version = b.origin_version), false)
    ELSE false END AS read_only
FROM (
    SELECT
        v.anime_id,
        v.episode_ordinal,
        v.block,
        v.lane,
        v.filler_arc_id,
        f.fold_key,
        f.kind,
        f.payload,
        f.citations,
        -- 대표 키 — 병합 간선을 따라 올라간 끝(0173과 같은 깊이 상한). 풀리지 않으면 병합되지 않은 것으로 읽는다.
        CASE WHEN v.block IN ('character-graph', 'ability-table', 'battle-record') THEN COALESCE(
            (WITH RECURSIVE up(id, next_id, depth) AS (
                 SELECT e.entity_id, e.merged_into, 0 FROM entity e WHERE e.entity_id = f.fold_key
                 UNION ALL
                 SELECT e.entity_id, e.merged_into, up.depth + 1
                   FROM entity e JOIN up ON e.entity_id = up.next_id
                  WHERE up.depth < 16
             )
             SELECT up.id FROM up WHERE up.next_id IS NULL LIMIT 1),
            f.fold_key)
        ELSE f.fold_key END AS canonical_fold_key,
        (SELECT count(*)::int FROM delta_fact s
          WHERE s.delta_version_id = f.delta_version_id AND s.fold_key = f.fold_key
            AND s.delta_fact_id <= f.delta_fact_id) AS fact_ordinal,
        (SELECT count(*)::int FROM delta_fact s
          WHERE s.delta_version_id = f.delta_version_id AND s.fold_key = f.fold_key) AS same_key_count,
        -- 사실 출처 판 — 활성 판 아래로 같은 (접기 키·종류·본문)이 끊김 없이 이어진 가장 이른 판. 그 사실이 없는
        -- 가장 가까운 앞 판 바로 다음이다(활성 판 이하만 본다 — 되돌린 포인터 위 판은 보지 않는다).
        (SELECT COALESCE(max(g.version), 0) + 1
           FROM delta_version g
          WHERE g.anime_id = v.anime_id AND g.episode_ordinal = v.episode_ordinal AND g.block = v.block
            AND g.version < v.version
            AND NOT EXISTS (SELECT 1 FROM delta_fact gf
                             WHERE gf.delta_version_id = g.delta_version_id
                               AND gf.fold_key = f.fold_key AND gf.kind = f.kind
                               AND gf.payload = f.payload)) AS origin_version,
        -- 추출 시각 — 활성 판 이하 최신 추출 판(교정·보강·수집 판의 시각을 쓰지 않는다).
        (SELECT x.created_at
           FROM delta_version x
          WHERE x.anime_id = v.anime_id AND x.episode_ordinal = v.episode_ordinal AND x.block = v.block
            AND x.version <= v.version AND x.provenance = 'extracted'
          ORDER BY x.version DESC
          LIMIT 1) AS extracted_at,
        CASE WHEN COALESCE(v.body_hash, '') = '' THEN NULL
             ELSE v.anime_id::text || ':' || v.episode_ordinal::text || ':' || v.block
                  || ':' || f.fold_key || ':' || v.body_hash
        END AS delta_id
    FROM delta_active_pointer p
    JOIN delta_version v
      ON v.anime_id = p.anime_id
     AND v.episode_ordinal = p.episode_ordinal
     AND v.block = p.block
     AND v.version = p.active_version
    JOIN delta_fact f ON f.delta_version_id = v.delta_version_id
) b
LEFT JOIN reliability_score rs
  ON rs.anime_id = b.anime_id
 AND rs.delta_id = b.delta_id
 AND rs.target_kind = 'delta';

COMMENT ON VIEW contract.v_delta_fact IS
    '어드민 사실 목록 — 활성 판 사실 1행(대표 키·대상 이름표·묶음 안 순번·항목 지문·사실 출처·위험 4상태·읽기 전용)';

-- ══════════════════════════════════════════════════════════════════════
-- 사실 → 뷰 사용처 — 사실 좌표 × 활성 판 뷰
-- ══════════════════════════════════════════════════════════════════════
-- 곁표(0195)는 조립이 낸 카드 출처 전부를 싣고(압축된 배열·떨어진 오버레이 포함), 뷰 행의 카드 대응(0131)은
-- 게시본이 실제로 보여 주는 카드만 싣는다. 그래서 곁표 행의 카드 좌표가 대응에 있으면 `card`, 없으면
-- `compacted`다. 시즌 카드는 코드가 묶어 출처가 없고 대응의 제목 사실이 곧 쓰임이다(`season_title`). 카드는
-- 있는데 그 판의 곁표 행이 하나도 없는 뷰는 출처를 알 수 없다(`unknown` — 사실 좌표 NULL). 대응 원소의 회차는
-- 숫자로 저장되므로(`card_target.CardTarget.as_dict`) 좌표 일치는 jsonb 포함으로 본다.
CREATE OR REPLACE VIEW contract.v_delta_fact_view_use
WITH (security_invoker = false) AS
SELECT
    mv.anime_id,
    mv.block_type AS block,
    s ->> 'fold_key' AS fold_key,
    CASE WHEN s ->> 'episode_ordinal' ~ '^[0-9]{1,9}$' THEN (s ->> 'episode_ordinal')::int END AS episode_ordinal,
    s ->> 'fact_path' AS fact_path,
    mv.block_type AS view_block_type,
    mv.boundary_n,
    mv.lang,
    mv.status AS view_status,
    mv.admin_edited,
    'card'::text AS use_kind
FROM materialized_view mv
JOIN materialized_view_active ap
  ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
 AND ap.lang = mv.lang AND ap.block_type = mv.block_type
 AND ap.active_version = mv.version
JOIN materialized_view_card_source cs
  ON cs.anime_id = mv.anime_id AND cs.boundary_n = mv.boundary_n
 AND cs.lang = mv.lang AND cs.block_type = mv.block_type
 AND cs.view_version = mv.version
CROSS JOIN LATERAL jsonb_array_elements(
    CASE WHEN jsonb_typeof(cs.sources) = 'array' THEN cs.sources ELSE '[]'::jsonb END) AS s
WHERE jsonb_typeof(s) = 'object'
  AND mv.card_target @> jsonb_build_array(jsonb_build_object(
      'view_path', cs.view_path, 'fold_key', cs.fold_key,
      'fact_path', cs.fact_path, 'episode_ordinal', cs.episode_ordinal))
UNION ALL
SELECT
    mv.anime_id,
    mv.block_type,
    s ->> 'fold_key',
    CASE WHEN s ->> 'episode_ordinal' ~ '^[0-9]{1,9}$' THEN (s ->> 'episode_ordinal')::int END,
    s ->> 'fact_path',
    mv.block_type,
    mv.boundary_n,
    mv.lang,
    mv.status,
    mv.admin_edited,
    'compacted'::text
FROM materialized_view mv
JOIN materialized_view_active ap
  ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
 AND ap.lang = mv.lang AND ap.block_type = mv.block_type
 AND ap.active_version = mv.version
JOIN materialized_view_card_source cs
  ON cs.anime_id = mv.anime_id AND cs.boundary_n = mv.boundary_n
 AND cs.lang = mv.lang AND cs.block_type = mv.block_type
 AND cs.view_version = mv.version
CROSS JOIN LATERAL jsonb_array_elements(
    CASE WHEN jsonb_typeof(cs.sources) = 'array' THEN cs.sources ELSE '[]'::jsonb END) AS s
WHERE jsonb_typeof(s) = 'object'
  AND NOT mv.card_target @> jsonb_build_array(jsonb_build_object(
      'view_path', cs.view_path, 'fold_key', cs.fold_key,
      'fact_path', cs.fact_path, 'episode_ordinal', cs.episode_ordinal))
UNION ALL
SELECT
    mv.anime_id,
    mv.block_type,
    t ->> 'fold_key',
    CASE WHEN t ->> 'episode_ordinal' ~ '^[0-9]{1,9}$' THEN (t ->> 'episode_ordinal')::int END,
    t ->> 'fact_path',
    mv.block_type,
    mv.boundary_n,
    mv.lang,
    mv.status,
    mv.admin_edited,
    'season_title'::text
FROM materialized_view mv
JOIN materialized_view_active ap
  ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
 AND ap.lang = mv.lang AND ap.block_type = mv.block_type
 AND ap.active_version = mv.version
CROSS JOIN LATERAL jsonb_array_elements(
    CASE WHEN jsonb_typeof(mv.card_target) = 'array' THEN mv.card_target ELSE '[]'::jsonb END) AS t
WHERE mv.block_type = 'season-summary'
  AND jsonb_typeof(t) = 'object'
UNION ALL
SELECT
    mv.anime_id,
    NULL::text,
    NULL::text,
    NULL::int,
    NULL::text,
    mv.block_type,
    mv.boundary_n,
    mv.lang,
    mv.status,
    mv.admin_edited,
    'unknown'::text
FROM materialized_view mv
JOIN materialized_view_active ap
  ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
 AND ap.lang = mv.lang AND ap.block_type = mv.block_type
 AND ap.active_version = mv.version
WHERE mv.block_type <> 'season-summary'
  AND CASE WHEN jsonb_typeof(mv.card_target) = 'array' THEN jsonb_array_length(mv.card_target) > 0
           ELSE false END
  AND NOT EXISTS (
      SELECT 1 FROM materialized_view_card_source cs
       WHERE cs.anime_id = mv.anime_id AND cs.boundary_n = mv.boundary_n
         AND cs.lang = mv.lang AND cs.block_type = mv.block_type
         AND cs.view_version = mv.version);

COMMENT ON VIEW contract.v_delta_fact_view_use IS
    '사실 → 뷰 사용처(활성 판) — card·compacted·season_title·unknown(출처 미기록 뷰, 사실 좌표 NULL)';

-- ══════════════════════════════════════════════════════════════════════
-- 근거 — 활성 사실 1행
-- ══════════════════════════════════════════════════════════════════════
-- 판정 종류는 기록된 원천 판이 먼저이고, 지금 회차 판정은 판 기록이 없는 옛 사실에만 쓴다(판정 행도 없으면
-- 위키). 그래서 자막 원천 회차에 남은 위키 예고문은 기록 없는 사실의 근거로 쓰이지 않는다. 지금 줄거리 판 =
-- 활성이고 지금 판정이 자막이며 판을 만든 판정 시각이 지금 판정 시각과 같은 판(`subtitle/synopsis/store.py`
-- `current_synopsis`와 같은 조건 — 축 정리 뒤 재판정으로 낡은 판이 활성으로 남아도 지금 판이 아니다).
CREATE OR REPLACE VIEW contract.v_delta_fact_evidence
WITH (security_invoker = false) AS
SELECT
    b.anime_id,
    b.episode_ordinal,
    b.block,
    b.fold_key,
    b.fact_ordinal,
    k.evidence_kind,
    k.plot_basis,
    CASE k.evidence_kind
        WHEN 'wiki_lines' THEN
            (SELECT jsonb_agg(jsonb_build_object('line', n, 'text', wl.lines[n]) ORDER BY n)
               FROM unnest(b.cited) AS n
              WHERE n BETWEEN 1 AND cardinality(wl.lines))
        WHEN 'synopsis_sentences' THEN
            (SELECT jsonb_agg(jsonb_build_object('line', n, 'text', sl.lines[n]) ORDER BY n)
               FROM unnest(b.cited) AS n
              WHERE n BETWEEN 1 AND cardinality(sl.lines))
    END AS lines,
    CASE
        WHEN b.source_basis IS NOT NULL THEN CASE
            WHEN b.source_basis <> COALESCE(epb.basis, 'wiki') THEN 'source_changed'
            WHEN b.source_basis = 'subtitle' AND cur.version IS NULL THEN 'source_changed'
            WHEN b.source_basis = 'wiki'
                 AND (sc.anime_id IS NULL OR b.cited_digest IS DISTINCT FROM wl.cited_digest) THEN 'source_changed'
            WHEN b.source_basis = 'subtitle' AND b.source_synopsis_version <> cur.version THEN 'synopsis_replaced'
            ELSE 'unchanged'
        END
        -- 판 기록이 없는 옛 사실 — 지금 회차 판정보다 먼저 추출됐으면 그 판정 전 원천에서 나온 것이다.
        WHEN b.extracted_at < epb.decided_at THEN 'unrecorded_untrusted'
        WHEN COALESCE(epb.basis, 'wiki') = 'wiki' THEN
            CASE WHEN sc.needs_reextract IS FALSE THEN 'unrecorded_trusted' ELSE 'unrecorded_untrusted' END
        WHEN b.extracted_at >= cur.created_at THEN 'unrecorded_trusted'
        ELSE 'unrecorded_untrusted'
    END AS evidence_state,
    COALESCE(ov.provenance = 'corrected', false) AS pre_correction,
    CASE WHEN k.evidence_kind = 'wiki_lines' THEN ea.title END AS wiki_page_title,
    CASE WHEN k.evidence_kind = 'wiki_lines' THEN b.source_revision END AS wiki_revision_recorded,
    CASE WHEN k.evidence_kind = 'wiki_lines' THEN sc.source_revision END AS wiki_revision_current,
    ec.candidate_content,
    ec.ref_facts
FROM (
    SELECT
        v.anime_id,
        v.episode_ordinal,
        v.block,
        v.source_basis,
        v.source_revision,
        v.source_synopsis_version,
        f.fold_key,
        f.cited_digest,
        (SELECT count(*)::int FROM delta_fact s
          WHERE s.delta_version_id = f.delta_version_id AND s.fold_key = f.fold_key
            AND s.delta_fact_id <= f.delta_fact_id) AS fact_ordinal,
        -- 인용 줄 번호 — 중복 없이 오름차순(정수가 아닌 원소는 버린다).
        ARRAY(SELECT DISTINCT (c ->> 'line')::int
                FROM jsonb_array_elements(
                     CASE WHEN jsonb_typeof(f.citations) = 'array' THEN f.citations ELSE '[]'::jsonb END) AS c
               WHERE jsonb_typeof(c) = 'object' AND c ->> 'line' ~ '^-?[0-9]{1,9}$'
               ORDER BY 1) AS cited,
        (SELECT COALESCE(max(g.version), 0) + 1
           FROM delta_version g
          WHERE g.anime_id = v.anime_id AND g.episode_ordinal = v.episode_ordinal AND g.block = v.block
            AND g.version < v.version
            AND NOT EXISTS (SELECT 1 FROM delta_fact gf
                             WHERE gf.delta_version_id = g.delta_version_id
                               AND gf.fold_key = f.fold_key AND gf.kind = f.kind
                               AND gf.payload = f.payload)) AS origin_version,
        (SELECT x.created_at
           FROM delta_version x
          WHERE x.anime_id = v.anime_id AND x.episode_ordinal = v.episode_ordinal AND x.block = v.block
            AND x.version <= v.version AND x.provenance = 'extracted'
          ORDER BY x.version DESC
          LIMIT 1) AS extracted_at
    FROM delta_active_pointer p
    JOIN delta_version v
      ON v.anime_id = p.anime_id
     AND v.episode_ordinal = p.episode_ordinal
     AND v.block = p.block
     AND v.version = p.active_version
    JOIN delta_fact f ON f.delta_version_id = v.delta_version_id
) b
LEFT JOIN delta_version ov
  ON ov.anime_id = b.anime_id AND ov.episode_ordinal = b.episode_ordinal AND ov.block = b.block
 AND ov.version = b.origin_version
LEFT JOIN episode_plot_basis epb
  ON epb.anime_id = b.anime_id AND epb.episode_ordinal = b.episode_ordinal
LEFT JOIN source_chunk sc
  ON sc.anime_id = b.anime_id AND sc.episode_ordinal = b.episode_ordinal
LEFT JOIN subtitle_synopsis cur
  ON cur.anime_id = b.anime_id AND cur.episode_ordinal = b.episode_ordinal
 AND cur.is_active
 AND epb.basis = 'subtitle'
 AND cur.basis_decided_at = epb.decided_at
LEFT JOIN episode_axis ea
  ON ea.anime_id = b.anime_id AND ea.episode_ordinal = b.episode_ordinal
CROSS JOIN LATERAL (
    SELECT
        CASE
            WHEN b.block = 'music-releases' AND ov.provenance = 'collected' THEN 'collected'
            WHEN ov.provenance IN ('enriched-auto', 'enriched-manual') AND cardinality(b.cited) = 0
                THEN 'enrichment'
            WHEN cardinality(b.cited) = 0 THEN 'none'
            WHEN COALESCE(b.source_basis, epb.basis, 'wiki') = 'subtitle' THEN 'synopsis_sentences'
            ELSE 'wiki_lines'
        END AS evidence_kind,
        COALESCE(b.source_basis, epb.basis, 'wiki') AS plot_basis
) k
-- 지금 위키 줄과 그 줄로 다시 계산한 인용 지문(청크가 없으면 둘 다 NULL).
LEFT JOIN LATERAL (
    SELECT
        z.lines,
        CASE WHEN cardinality(b.cited) = 0 OR b.cited[1] < 1 OR b.cited[cardinality(b.cited)] > cardinality(z.lines)
             THEN NULL
             ELSE encode(sha256(convert_to(array_to_string(
                      ARRAY(SELECT z.lines[n] FROM unnest(b.cited) AS n ORDER BY n), E'\n'), 'UTF8')), 'hex')
        END AS cited_digest
      FROM (SELECT regexp_split_to_array(sc.sanitized_text, E'\n') AS lines) z
     WHERE sc.anime_id IS NOT NULL
) wl ON true
-- 자막 줄 — 판을 기록한 사실은 그 판의 문장(판이 바뀌었어도 지워지지 않는다), 기록 없는 사실은 지금 판의 문장.
LEFT JOIN LATERAL (
    SELECT ARRAY(
        SELECT st.text
          FROM subtitle_synopsis_sentence st
         WHERE st.anime_id = b.anime_id AND st.episode_ordinal = b.episode_ordinal
           AND st.version = CASE WHEN b.source_basis = 'subtitle' THEN b.source_synopsis_version
                                 ELSE cur.version END
           AND st.state = 'accepted'
         ORDER BY st.seq) AS lines
) sl ON true
-- 보강 사실의 후보 — 기원 판의 delta id로 승격한 후보 중 가장 최근 것 하나.
LEFT JOIN LATERAL (
    SELECT
        COALESCE(e.delta_payload ->> 'content', '') AS candidate_content,
        COALESCE((
            SELECT jsonb_agg(jsonb_build_object(
                       'key', r.key, 'fact_type', sf.fact_type, 'content', sf.content,
                       'line_anchors', to_jsonb(sf.line_anchors)) ORDER BY r.ord)
              FROM jsonb_array_elements_text(
                   CASE WHEN jsonb_typeof(e.delta_payload -> 'fact_refs') = 'array'
                        THEN e.delta_payload -> 'fact_refs' ELSE '[]'::jsonb END) WITH ORDINALITY AS r(key, ord)
              -- 키 = 회차:판 지문:앵커:본문 지문 12자(`subtitle/fact_refs.py` `fact_key`). 안 이어지는 키는 버린다.
              JOIN LATERAL (
                  SELECT x.fact_type, x.content, x.line_anchors
                    FROM subtitle_fact x
                   WHERE x.anime_id = e.anime_id
                     AND x.episode_ordinal = CASE WHEN split_part(r.key, ':', 1) ~ '^[0-9]{1,9}$'
                                                  THEN split_part(r.key, ':', 1)::int END
                     AND x.version_hash = split_part(r.key, ':', 2)
                     AND left(encode(sha256(convert_to(x.content, 'UTF8')), 'hex'), 12) = split_part(r.key, ':', 4)
                   ORDER BY x.is_active DESC, x.created_at DESC
                   LIMIT 1
              ) sf ON true
        ), '[]'::jsonb) AS ref_facts
      FROM enrichment_candidate e
     WHERE ov.provenance IN ('enriched-auto', 'enriched-manual')
       AND e.anime_id = b.anime_id
       AND e.state IN ('auto_promoted', 'manual_promoted')
       AND e.promoted_delta_id = b.anime_id::text || ':' || b.episode_ordinal::text || ':' || b.block
                                 || ':' || b.fold_key || ':' || ov.body_hash
     ORDER BY e.updated_at DESC
     LIMIT 1
) ec ON true;

COMMENT ON VIEW contract.v_delta_fact_evidence IS
    '어드민 사실 근거 — 활성 사실 1행(근거 종류·인용 문장·근거 상태·위키 주소 재료·보강 후보와 참조 자막 사실)';

-- ══════════════════════════════════════════════════════════════════════
-- 다시 만들어질 뷰 — 기록 행 1(수 세기용 가벼운 표면)
-- ══════════════════════════════════════════════════════════════════════
-- 기록 뷰가 축 정리로 사라졌으면 상태·사람 수정이 NULL이다(다음 잡의 후보 구성이 그 행을 지운다).
CREATE OR REPLACE VIEW contract.v_view_rebuild_pending
WITH (security_invoker = false) AS
SELECT
    rp.anime_id,
    rp.boundary_n,
    rp.lang,
    rp.block_type,
    rp.recorded_at,
    mv.status AS view_status,
    mv.admin_edited
FROM view_rebuild_pending rp
LEFT JOIN materialized_view_active ap
  ON ap.anime_id = rp.anime_id AND ap.boundary_n = rp.boundary_n
 AND ap.lang = rp.lang AND ap.block_type = rp.block_type
LEFT JOIN materialized_view mv
  ON mv.anime_id = rp.anime_id AND mv.boundary_n = rp.boundary_n
 AND mv.lang = rp.lang AND mv.block_type = rp.block_type
 AND mv.version = ap.active_version;

COMMENT ON VIEW contract.v_view_rebuild_pending IS
    '다음 증분 잡에서 다시 만들어질 뷰(기록 행 1) — 기록 시각·지금 상태·사람 수정 여부';

-- ══════════════════════════════════════════════════════════════════════
-- 검수 큐 — 0161 정의 전문 + 말미 두 열(다시 만들어질 예정·기록 시각)
-- ══════════════════════════════════════════════════════════════════════
CREATE OR REPLACE VIEW contract.v_review_queue
WITH (security_invoker = false) AS
SELECT
    mv.anime_id,
    mv.boundary_n,
    mv.lang,
    mv.block_type,
    mv.status,
    mv.signal_forward_bleed,
    mv.signal_harness,
    mv.signal_enriched_auto,
    mv.signal_name_auto,
    mv.signal_masking_fallback,
    mv.signal_isolation,
    mv.payload AS payload_preview,         -- 스포일러-세이프 미리보기(진단 필드 부재)
    mv.mask_token_count,                   -- 게시본에 남은 마스킹 토큰 수(과차단 실측)
    mv.masked_surfaces,                    -- 그 마스킹을 일으킨 표면 목록(gate①·② 합집합)
    mv.released_by,                        -- 검역 해제자(사람-필수 해제 감사 — 어드민 이름)
    mv.released_at,
    mv.quarantine_confirmed_by,            -- 검역 유지 확인자(정탐 라벨 수확 채널)
    mv.quarantine_confirmed_at,
    CASE                                   -- 하네스 뷰층 판정 — 원천은 행 스탬프(조인 아님)
        WHEN mv.harness_stop_reason = '' THEN NULL
        -- 무판정은 판정이 아니다(0143 규율 — 모르는 것을 판정으로 읽지 않는다). 인프라 장애
        -- 구간의 뷰를 fail로 라벨하면 검수자가 품질 불합격으로 오독한다. 사유 열은
        -- judge_unavailable을 그대로 실어 「왜 판정이 없는가」를 말한다.
        WHEN mv.harness_stop_reason = 'judge_unavailable' THEN NULL
        WHEN mv.harness_stop_reason = 'pass' THEN 'pass'
        ELSE 'fail'
    END AS quality_decision,
    NULLIF(mv.harness_stop_reason, '') AS quality_stop_reason,
    -- 지적 목록은 **내용 축**(그 프로즈 해시의 최신 채점)이고 판정·사유는 **판 축**(활성 판의
    -- 스탬프)이다. 판 되돌리기 뒤에는 둘이 다른 채점 세대를 말할 수 있다 — 지적은 참고 축이라
    -- 이 갈림을 허용한다(판정의 정본은 언제나 스탬프).
    qr.findings    AS quality_findings,    -- criterion별 지적(fail의 사유 — 참고 축, 조인 유래)
    hr.reason_code AS harness_reason_code,          -- 하네스 신호 사유(repaired·k_reached…)
    hr.detail      AS harness_reason_detail,        -- 시도 라운드·채택 여부·지적 목록
    fb.reason_code AS forward_bleed_reason_code,    -- 전방 누출 신호 사유
    fb.detail      AS forward_bleed_reason_detail,  -- delta별 (회차·줄 앵커·인용 검증)
    iso.reason_code AS isolation_reason_code,       -- 격리 사유(schema_reject·oversize…)
    iso.detail      AS isolation_reason_detail,
    mv.generated_trace_id,                          -- 이 행을 낸 런의 관측 좌표(NULL = 배선 전 산출)
    length(mv.payload::text)::int AS payload_len,   -- 게시본 본문 길이(문자 수 — 서버 산출)
    mv.version,                                     -- 지금 유효한 판 번호(되돌리기 화면 입구)
    mv.admin_edited,                                -- 이 판이 사람 직접 교정본인가
    -- 누출 근거 번역(자막 원문 비저장 대응): 증거의 (미래 회차, 줄)을 그 줄에서 파생된 저장
    -- 사실로 바꿔 보여준다 — 검수자는 줄 번호가 아니라 「미래의 어떤 사실이 앞질러 실렸나」를
    -- 읽는다. 파생 사실은 저장 가능 분류라 원문 비저장 규율과 무저촉. source는 현재 자막 축뿐
    -- (누출 증거 자체가 미래 자막 대조 산출)이며 위키 유래 근거 축이 생기면 값이 늘어난다.
    fbe.facts      AS forward_bleed_evidence_facts,
    -- 원어(EN) 형제의 판정·지적(번역 행 전용 — 원어 행은 NULL). KO 승인이 EN을 동반 승인하는
    -- 구조에서 KO 화면만 보는 검수자가 원어 전용 지적(사실 충실성 축 — 원어 심판 소관)을 못
    -- 보면, 지적 미확인 승인이 성립한다. 형제 활성 판의 스탬프·지적을 이 행에 함께 싣는다.
    CASE
        WHEN sib.harness_stop_reason IS NULL OR sib.harness_stop_reason = '' THEN NULL
        WHEN sib.harness_stop_reason = 'judge_unavailable' THEN NULL
        WHEN sib.harness_stop_reason = 'pass' THEN 'pass'
        ELSE 'fail'
    END AS source_quality_decision,
    NULLIF(sib.harness_stop_reason, '') AS source_quality_stop_reason,
    sqr.findings AS source_quality_findings,
    -- 환각 자문(비차단) — 사유 열 관례 그대로 {kind}_reason_code/detail 한 쌍. 짝이 되는
    -- signal_* 불리언은 **의도적으로 없다**(자문은 게시를 막지 않는다 — 차단 신호와 같은 무게로
    -- 읽지 말라는 뜻을 열 의미로 새긴다). detail의 deltas[].claims = 심판이 무근거라 지목해 코드
    -- 검산을 통과한 delta 발췌(파생문 — 자막 원문 비저장 무저촉, 0160 영속분).
    adv.reason_code AS advisory_score_reason_code,
    adv.detail      AS advisory_score_reason_detail,
    -- 다음 증분 잡에서 다시 만들어질 뷰(0200 기록 행 — 사실만 반영 잡이 남긴다). 행이 없으면 거짓이다.
    rp.anime_id IS NOT NULL AS rebuild_pending,
    rp.recorded_at          AS rebuild_pending_at

FROM materialized_view mv
JOIN materialized_view_active ap
    ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
   AND ap.lang = mv.lang AND ap.block_type = mv.block_type
   AND ap.active_version = mv.version                  -- 활성 판만(지나간 판은 검수 대상이 아니다)
LEFT JOIN LATERAL (
    SELECT jsonb_agg(DISTINCT jsonb_build_object(
               'future_ordinal', sf.episode_ordinal,
               'line', ev.line,
               'source', 'subtitle',
               'fact_type', sf.fact_type,
               'content', sf.content,
               -- 심판이 무근거라 지목한 delta 발췌(가산 감사 — 구 행은 빈 문자열). 좌표·사실
               -- 문면만으로는 「delta의 어느 서술이 걸렸는가」를 검수자가 볼 수 없었다.
               'delta_claim', COALESCE(ev.delta_claim, ''))) AS facts
      FROM view_review_reason rr
      CROSS JOIN LATERAL jsonb_array_elements(COALESCE(rr.detail -> 'deltas', '[]'::jsonb)) d
      CROSS JOIN LATERAL (SELECT (e ->> 'future_ordinal')::int AS future_ordinal,
                                 (e ->> 'line')::int AS line,
                                 (e ->> 'delta_claim') AS delta_claim
                            FROM jsonb_array_elements(COALESCE(d -> 'evidence', '[]'::jsonb)) e) ev
      JOIN subtitle_fact sf
        ON sf.anime_id = rr.anime_id AND sf.episode_ordinal = ev.future_ordinal
       AND sf.is_active AND ev.line = ANY (sf.line_anchors)
     WHERE rr.anime_id = mv.anime_id AND rr.boundary_n = mv.boundary_n
       AND rr.lang = mv.lang AND rr.block_type = mv.block_type
       AND rr.view_version = mv.version AND rr.reason_kind = 'forward_bleed'
) fbe ON TRUE
LEFT JOIN materialized_view sib
    ON mv.lang <> 'en'
   AND sib.anime_id = mv.anime_id AND sib.boundary_n = mv.boundary_n
   AND sib.lang = 'en' AND sib.block_type = mv.block_type
   AND sib.version = (SELECT sap.active_version FROM materialized_view_active sap
                       WHERE sap.anime_id = mv.anime_id AND sap.boundary_n = mv.boundary_n
                         AND sap.lang = 'en' AND sap.block_type = mv.block_type)
LEFT JOIN LATERAL (
    SELECT q.findings
      FROM quality_review q
     WHERE q.layer = 'view'
       AND sib.anime_id IS NOT NULL
       AND q.anime_id = sib.anime_id
       AND sib.prose_input_hash <> ''
       AND q.target_content_id = sib.anime_id || ':' || sib.boundary_n || ':' || sib.lang
                                 || ':' || sib.block_type || '#' || sib.prose_input_hash
     ORDER BY q.created_at DESC
     LIMIT 1
) sqr ON true
LEFT JOIN LATERAL (
    SELECT q.findings
      FROM quality_review q
     WHERE q.layer = 'view'
       AND q.anime_id = mv.anime_id
       AND mv.prose_input_hash <> ''
       -- 결합 키 = 기록 측 `harness.quality_review.view_content_id`와 같은 조립(정본은 그 함수).
       AND q.target_content_id = mv.anime_id || ':' || mv.boundary_n || ':' || mv.lang
                                 || ':' || mv.block_type || '#' || mv.prose_input_hash
     ORDER BY q.created_at DESC
     LIMIT 1
) qr ON true
LEFT JOIN view_review_reason hr
    ON hr.anime_id = mv.anime_id AND hr.boundary_n = mv.boundary_n
   AND hr.lang = mv.lang AND hr.block_type = mv.block_type
   AND hr.reason_kind = 'harness'
   AND hr.view_version = mv.version    -- 지금 나가는 판의 사유만(옛 판 사유는 이 칸을 채우지 않는다)
LEFT JOIN view_review_reason fb
    ON fb.anime_id = mv.anime_id AND fb.boundary_n = mv.boundary_n
   AND fb.lang = mv.lang AND fb.block_type = mv.block_type
   AND fb.reason_kind = 'forward_bleed'
   AND fb.view_version = mv.version
LEFT JOIN view_review_reason iso
    ON iso.anime_id = mv.anime_id AND iso.boundary_n = mv.boundary_n
   AND iso.lang = mv.lang AND iso.block_type = mv.block_type
   AND iso.reason_kind = 'isolation'
   AND iso.view_version = mv.version
LEFT JOIN view_review_reason adv
    ON adv.anime_id = mv.anime_id AND adv.boundary_n = mv.boundary_n
   AND adv.lang = mv.lang AND adv.block_type = mv.block_type
   AND adv.reason_kind = 'advisory_score'
   AND adv.view_version = mv.version
LEFT JOIN view_rebuild_pending rp
    ON rp.anime_id = mv.anime_id AND rp.boundary_n = mv.boundary_n
   AND rp.lang = mv.lang AND rp.block_type = mv.block_type;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 어드민 계정만(롤 존재 가드 안). 검수 큐는 0161 부여 블록을 다시 낸다.
-- ══════════════════════════════════════════════════════════════════════
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT ON contract.v_delta_fact TO admin_api;
        GRANT SELECT ON contract.v_delta_fact_view_use TO admin_api;
        GRANT SELECT ON contract.v_delta_fact_evidence TO admin_api;
        GRANT SELECT ON contract.v_view_rebuild_pending TO admin_api;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_delta_fact TO yris_admin_api;
        GRANT SELECT ON contract.v_delta_fact_view_use TO yris_admin_api;
        GRANT SELECT ON contract.v_delta_fact_evidence TO yris_admin_api;
        GRANT SELECT ON contract.v_view_rebuild_pending TO yris_admin_api;
        GRANT SELECT ON contract.v_review_queue TO yris_admin_api;
    END IF;
END $$;
