"""`-m pg` 어드민 사실 목록 계약 뷰(0203) 규모 시험 — 진격의 거인 규모 합성 작품.

94화 × 블록 10, 체인마다 판 3개(추출 → 교정 → 보강, 삽입곡은 추출 → 수집 → 교정), 활성 판 사실 약 2,900개.
뷰는 경계 94 × 블록 10 × 언어 2이고, 누적 블록 카드마다 그 접기 키가 나온 회차 전부를 출처로 싣는다(곁표 약
6만 행). 단서판은 41화부터 압축돼 카드 대응이 비고(곁표만 남음), 추리판은 곁표가 없다(출처 미기록). 같은 표를
쓰는 다른 작품(30화)도 함께 싣는다 — 작품 조건이 실제로 걸러야 하는 행이다.

조회 모양은 어드민 api SPEC의 것(Q1 가벼운 색인 · Q2 쪽 상세 · Q3a 사용처 요약 · Q3b 출처 미기록 뷰 · 근거 ·
다시 만들어질 뷰 수)이고 각 2초 안에 끝나야 한다. PR CI에는 DB가 없어 로컬에서만 돈다(`-m pg`,
YRIS_TEST_PG_DSN 미설정 시 skip). 적재에 수십 초가 든다.
"""

from __future__ import annotations

import hashlib
import json
import os
import time
import uuid
from datetime import UTC, datetime, timedelta

import pytest

from tests.support.recall_views import reset_and_apply

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")

WORK = 940001
NEIGHBOR = 940002
EPISODES = {WORK: 94, NEIGHBOR: 30}
BLOCKS = (
    "episode-summary", "character-graph", "season-summary", "clue-board", "timeline",
    "music-releases", "world-memo", "battle-record", "deduction-board", "ability-table",
)
FACTS_PER_VERSION = {
    "episode-summary": 1, "character-graph": 8, "season-summary": 1, "clue-board": 3, "timeline": 4,
    "music-releases": 2, "world-memo": 3, "battle-record": 2, "deduction-board": 2, "ability-table": 3,
}
# 카드 배열 이름 — 카드 자리(`view_path`)와 사실 안 항목 경로의 첫 마디.
ARRAY_OF = {
    "episode-summary": "summaryBase", "character-graph": "characters", "season-summary": "season",
    "clue-board": "clue", "timeline": "timeline", "music-releases": "music", "world-memo": "worldMemo",
    "battle-record": "battle", "deduction-board": "columns.fact", "ability-table": "rows",
}
CARD_CAP = 60
COMPACTED_FROM = 41  # 단서판은 이 경계부터 압축 카드가 항목 배열을 대체한다.
SUBTITLE_EVERY = 5  # 다섯 화에 한 번 자막 원천 회차
LIMIT_SECONDS = 2.0
REPEAT = 3
BASE_TIME = datetime(2026, 1, 1, tzinfo=UTC)
PAGE_KEYS = tuple(f"{WORK}:character:c{i:02d}" for i in range(20))

_PROSE = (
    "During the expedition beyond the wall the scouts regroup at the forest edge; {k} argues that the "
    "titan's movement pattern means the enemy already knows the route, and the squad changes formation."
)


def _key(anime: int, block: str, ep: int, i: int) -> str:
    if block == "character-graph":
        return f"{anime}:character:c{(ep * 3 + i * 7) % 60:02d}"
    if block == "ability-table":
        return f"{anime}:ability:a{(ep + i * 11) % 50:02d}"
    if block == "battle-record":
        return f"{anime}:battle:b{(ep // 3 + i) % 40:02d}"
    if block == "clue-board":
        return f"{anime}:clue-board:clue-{(ep * 3 + i) % 120}"
    if block == "timeline":
        return f"{anime}:timeline:event-{ep}-{i}"
    if block == "world-memo":
        return f"{anime}:world-memo:memo-{(ep + i * 5) % 70}"
    if block == "deduction-board":
        return f"{anime}:deduction-board:scope-{(ep + i) % 15}"
    if block == "music-releases":
        return f"{anime}:music-releases:song-{(ep + i) % 30}"
    return f"{anime}:{block}:summary"


def _payload(anime: int, block: str, key: str, ep: int, variant: str) -> dict:
    text = _PROSE.format(k=key) + f" ({variant} {ep})"
    if block == "character-graph":
        others = [f"{anime}:character:c{(ep + j) % 60:02d}" for j in (1, 2, 3)]
        relations = [
            {"characterEntityId": o, "typeTag": "동료", "lineTag": "긍정", "description": text[:80]}
            for o in others
        ]
        return {"characters": [{
            "entityId": key, "description": text, "alias": ["Scout"], "groupTag": "Survey Corps",
            "relations": relations, "subDescription": [{"title": "Origin", "content": text[:120]}],
        }]}
    if block == "battle-record":
        sides = [{"name": "Scouts", "forces": [{"role": "vanguard", "members": [key]}]}]
        return {"battle": [{"title": key, "place": "Trost", "cause": text[:90], "result": "repelled",
                            "fought": True, "concluded": ep % 2 == 0, "sides": sides}]}
    if block == "ability-table":
        user = f"{anime}:character:c{ep % 60:02d}"
        return {"rows": [{"ability": key, "userEntityId": user, "description": text}]}
    if block == "deduction-board":
        return {"scope": key, "columns": {"fact": [{"title": "fact", "detail": text}],
                                          "evidence": [{"title": "e", "detail": text[:60]}]}}
    if block == "music-releases":
        return {"music": [{"title": key, "artist": "Linked Horizon", "type": "insert"}]}
    if block == "episode-summary":
        beats = [{"title": f"beat {j}", "description": text} for j in range(3)]
        return {"synopsisText": text * 3, "summaryBase": beats}
    if block == "season-summary":
        return {"summaryTitle": f"Season {1 + ep // 25}"}
    array = ARRAY_OF[block]
    return {array: [{"title": key, "description": text}]}


def _body_hash(*parts: object) -> str:
    return hashlib.sha256(":".join(map(str, parts)).encode()).hexdigest()


def _chains() -> tuple[dict[str, list[tuple]], dict[tuple[int, str], dict[str, list[int]]]]:
    """사실 체인 행(판·사실·포인터·채점)과 블록별 접기 키 → 나온 회차 목록."""
    rows: dict[str, list[tuple]] = {"versions": [], "facts": [], "pointers": [], "scores": []}
    occurrences: dict[tuple[int, str], dict[str, list[int]]] = {}
    for anime, episodes in EPISODES.items():
        for ep in range(1, episodes + 1):
            source = ("subtitle", None, 1) if ep % SUBTITLE_EVERY == 0 else ("wiki", f"r{ep}", None)
            for block in BLOCKS:
                keys = [_key(anime, block, ep, i) for i in range(FACTS_PER_VERSION[block])]
                for key in keys:
                    occurrences.setdefault((anime, block), {}).setdefault(key, []).append(ep)
                _chain(rows, anime, ep, block, keys, source)
    return rows, occurrences


def _chain(rows: dict[str, list[tuple]], anime: int, ep: int, block: str, keys: list[str], source) -> None:
    chain = (
        ("extracted", "collected", "corrected") if block == "music-releases"
        else ("extracted", "corrected", "enriched-auto")
    )
    current = [(k, _payload(anime, block, k, ep, "v1"), [3, 7, 11]) for k in keys]
    for v, provenance in enumerate(chain, start=1):
        if provenance == "corrected":
            k0, _, cites = current[0]
            current[0] = (k0, _payload(anime, block, k0, ep, "fixed"), cites)
        if provenance == "enriched-auto":
            current = [*current, (f"{anime}:{block}:enriched-{ep}", {"note": "enriched"}, [])]
        version_id = len(rows["versions"]) + 1
        body = _body_hash(anime, ep, block, v)
        created = BASE_TIME + timedelta(days=ep, hours=v)
        rows["versions"].append(
            (version_id, anime, ep, block, "canon", v, ep, provenance, body, *source, created)
        )
        for k, payload, cites in current:
            digest = _body_hash(k, ep) if cites else None
            rows["facts"].append(
                (version_id, k, "new", json.dumps(payload), json.dumps([{"line": n} for n in cites]), digest)
            )
    scored = {k for k, _, _ in current}
    for k in sorted(scored):
        flag = (ep + len(k)) % 17 == 0
        rows["scores"].append((anime, f"{anime}:{ep}:{block}:{k}:{body}", "delta", 0.9,
                               (ep + len(k)) % 13 == 0, flag, False, json.dumps(["claim"] if flag else [])))
    rows["pointers"].append((anime, ep, block, len(chain)))


def _views(occurrences: dict[tuple[int, str], dict[str, list[int]]]) -> tuple[list[tuple], list[tuple]]:
    """뷰와 카드 출처 — 작품 본체만(이웃 작품은 사실 표 잡음만 싣는다)."""
    views, cards = [], []
    for n in range(1, EPISODES[WORK] + 1):
        for block in BLOCKS:
            targets, sources = _cards(occurrences, block, n)
            published = [] if block == "clue-board" and n >= COMPACTED_FROM else targets
            for lang in ("en", "ko"):
                status = "approved" if n < 60 else "draft"
                edited = n % 7 == 0
                views.append((WORK, n, lang, block, status, f"ih{n}{block}", json.dumps(published), edited))
                if block == "deduction-board":
                    continue  # 출처 미기록 뷰
                for target, src in sources:
                    cards.append((WORK, n, lang, block, target["view_path"], 1, target["fold_key"],
                                  target["fact_path"], target["episode_ordinal"], json.dumps(src)))
    return views, cards


def _cards(occurrences, block: str, n: int) -> tuple[list[dict], list[tuple[dict, list[dict]]]]:
    """경계 n 뷰의 카드 대응과 카드별 출처 — 그 접기 키가 n화까지 나온 회차 전부(최근 키 상한)."""
    array = ARRAY_OF[block]
    if block == "season-summary":
        title = {"view_path": "season.0", "fold_key": _key(WORK, block, 1, 0), "fact_path": "",
                 "episode_ordinal": 1, "editable_fields": ["summaryTitle"]}
        return [title], []
    seen = sorted(
        ((key, [e for e in eps if e <= n]) for key, eps in occurrences[(WORK, block)].items()),
        key=lambda item: (-max(item[1], default=0), item[0]),
    )
    live = [(key, eps) for key, eps in seen if eps][:CARD_CAP]
    targets, sources = [], []
    for index, (key, eps) in enumerate(sorted(live)):
        target = {"view_path": f"{array}.{index}", "fold_key": key, "fact_path": f"{array}.0",
                  "episode_ordinal": eps[-1], "editable_fields": ["description"]}
        targets.append(target)
        src = [
            {"fold_key": key, "episode_ordinal": e, "fact_path": f"{array}.0", "fields": {"description": "x"}}
            for e in eps
        ]
        sources.append((target, src))
    return targets, sources


def _load(cur) -> dict[str, int]:
    """원천 표 전부를 COPY로 적재한다. 돌려주는 값은 크기 점검용 행 수."""
    rows, occurrences = _chains()
    views, cards = _views(occurrences)
    _copy(cur, "delta_version (delta_version_id, anime_id, episode_ordinal, block, lane, version,"
          " max_episode_touched, provenance, body_hash, source_basis, source_revision,"
          " source_synopsis_version, created_at)", rows["versions"])
    cur.execute("SELECT setval('delta_version_delta_version_id_seq', %s)", (len(rows["versions"]),))
    _copy(cur, "delta_fact (delta_version_id, fold_key, kind, payload, citations, cited_digest)",
          rows["facts"])
    _copy(cur, "delta_active_pointer (anime_id, episode_ordinal, block, active_version)", rows["pointers"])
    _copy(cur, "reliability_score (anime_id, delta_id, target_kind, confidence_score, forward_bleed,"
          " hallucination, scoring_incomplete_isolated, hallucination_claims)", rows["scores"])
    _copy(cur, "materialized_view (anime_id, boundary_n, lang, block_type, status, input_hash, card_target,"
          " admin_edited)", views)
    _copy(cur, "materialized_view_card_source (anime_id, boundary_n, lang, block_type, view_path,"
          " view_version, fold_key, fact_path, episode_ordinal, sources)", cards)
    _load_identity(cur)
    _load_sources(cur)
    cur.execute(
        "INSERT INTO view_rebuild_pending (anime_id, boundary_n, lang, block_type, recorded_job_id)"
        " SELECT %s, n, l, b, %s FROM generate_series(80, 94) n, unnest(ARRAY['en', 'ko']) l,"
        " unnest(ARRAY['character-graph', 'clue-board', 'timeline', 'world-memo', 'ability-table']) b",
        (WORK, uuid.uuid4()),
    )
    cur.execute("ANALYZE;")
    return {"versions": len(rows["versions"]), "facts": len(rows["facts"]), "views": len(views),
            "card_sources": len(cards)}


def _load_identity(cur) -> None:
    for kind, count in (("character", 60), ("ability", 50), ("battle", 40)):
        cur.execute(
            "INSERT INTO entity (entity_id, anime_id, kind, origin_lane)"
            " SELECT %s || ':' || %s || ':' || prefix || lpad(i::text, 2, '0'), %s, %s, 'canon'"
            " FROM generate_series(0, %s - 1) i, (SELECT left(%s, 1) AS prefix) p",
            (str(WORK), kind, WORK, kind, count, kind),
        )
    for i in range(50, 60):  # 표기별로 갈린 인물 열 명 — 앞 열 명으로 병합
        cur.execute(
            "UPDATE entity SET merged_into = %s WHERE entity_id = %s",
            (f"{WORK}:character:c{i - 50:02d}", f"{WORK}:character:c{i:02d}"),
        )
    cur.execute(
        "INSERT INTO glossary_entry (anime_id, entity_id, surface_en, is_person, provenance, match_stage)"
        " SELECT anime_id, entity_id, 'Name ' || entity_id, true, 'exact-match', 'exact-key'"
        " FROM entity WHERE anime_id = %s AND kind = 'character'",
        (WORK,),
    )


def _load_sources(cur) -> None:
    """근거 뷰 원천 — 회차 판정·위키 청크·자막 줄거리·보강 후보·자막 파생 사실."""
    for anime, episodes in EPISODES.items():
        for ep in range(1, episodes + 1):
            subtitle = ep % SUBTITLE_EVERY == 0
            decided = BASE_TIME
            basis, reason = ("subtitle", "thin_wiki_plot") if subtitle else ("wiki", "wiki_plot_sufficient")
            cur.execute(
                "INSERT INTO episode_plot_basis (anime_id, episode_ordinal, basis, reason,"
                " wiki_english_chars, threshold_chars, decided_at) VALUES (%s, %s, %s, %s, 0, 0, %s)",
                (anime, ep, basis, reason, decided),
            )
            cur.execute(
                "INSERT INTO source_chunk (anime_id, episode_ordinal, source_revision, sanitized_text)"
                " VALUES (%s, %s, %s, %s)",
                (anime, ep, f"r{ep}", "\n".join(_PROSE.format(k=f"line {i}") for i in range(60))),
            )
            cur.execute(
                "INSERT INTO episode_axis (anime_id, episode_ordinal, title, source_revision)"
                " VALUES (%s, %s, %s, %s)",
                (anime, ep, f"Episode {ep}", f"r{ep}"),
            )
            if subtitle:
                cur.execute(
                    "INSERT INTO subtitle_synopsis (anime_id, episode_ordinal, version, status, is_active,"
                    " input_hash, track, subtitle_digest, basis_decided_at, model, prompt_version,"
                    " rewrite_prompt_version, verifier_model, verifier_prompt_version, rule_version)"
                    " VALUES (%s, %s, 1, 'accepted', true, 'ih', 'plain', 'sd', %s,"
                    " 'm', 'p', 'rp', 'vm', 'vp', 'rv')",
                    (anime, ep, decided),
                )
                cur.execute(
                    "INSERT INTO subtitle_synopsis_sentence (anime_id, episode_ordinal, version, seq, text,"
                    " line_anchors, state, verdict)"
                    " SELECT %s, %s, 1, s, 'Sentence ' || s, ARRAY[s], CASE WHEN s %% 4 = 0 THEN 'dropped'"
                    " ELSE 'accepted' END, CASE WHEN s %% 4 = 0 THEN NULL ELSE 'supported' END"
                    " FROM generate_series(1, 40) s",
                    (anime, ep),
                )
            cur.execute(
                "INSERT INTO subtitle_fact (fact_id, anime_id, episode_ordinal, track, fact_type, content,"
                " max_episode_touched, version_hash, line_anchors)"
                " SELECT gen_random_uuid(), %s, %s, 'plain', 'event', 'fact ' || i, %s, 'vh' || %s, ARRAY[i]"
                " FROM generate_series(1, 20) i",
                (anime, ep, ep, ep),
            )
    # 보강 판(3판)의 새 사실마다 승격 후보 하나 — 기원 판 delta id로 잇는다.
    cur.execute(
        "INSERT INTO enrichment_candidate (candidate_id, anime_id, episode_ordinal, block_type,"
        " delta_payload, state, promoted_delta_id)"
        " SELECT gen_random_uuid(), v.anime_id, v.episode_ordinal, v.block,"
        "        jsonb_build_object('content', 'candidate', 'fact_refs', jsonb_build_array("
        "            v.episode_ordinal || ':vh' || v.episode_ordinal || ':1:'"
        "            || left(encode(sha256(convert_to('fact 1', 'UTF8')), 'hex'), 12))),"
        "        'auto_promoted',"
        "        v.anime_id || ':' || v.episode_ordinal || ':' || v.block || ':' || f.fold_key"
        "        || ':' || v.body_hash"
        "   FROM delta_version v JOIN delta_fact f ON f.delta_version_id = v.delta_version_id"
        "  WHERE v.provenance = 'enriched-auto' AND f.fold_key LIKE '%:enriched-%'"
    )


def _copy(cur, target: str, rows: list[tuple]) -> None:
    with cur.copy(f"COPY {target} FROM STDIN") as copy:
        for row in rows:
            copy.write_row(row)


# api SPEC 조회 모양 — (이름, SQL, 매개변수).
SCALE_QUERIES = (
    ("Q1", "SELECT block, fold_key, canonical_fold_key, subject_label, episode_ordinal, fact_ordinal,"
           " risk_state, forward_bleed, hallucination, read_only"
           " FROM contract.v_delta_fact WHERE anime_id = %s",
     (WORK,)),
    ("Q2", "SELECT anime_id, episode_ordinal, block, lane, filler_arc_id, fold_key, canonical_fold_key,"
           " subject_label, fact_ordinal, same_key_count, kind, payload::text, citations::text,"
           " item_digests::text, fact_origin, origin_version, extracted_at, delta_id, risk_state,"
           " forward_bleed, hallucination, hallucination_claims::text, scoring_quality_marker, read_only"
           " FROM contract.v_delta_fact WHERE anime_id = %s AND fold_key = ANY(%s) AND NOT read_only",
     (WORK, list(PAGE_KEYS))),
    ("Q3a", "SELECT block, fold_key, episode_ordinal, count(DISTINCT (boundary_n, lang)), min(boundary_n),"
            " array_to_json(array_agg(DISTINCT use_kind))::text FROM contract.v_delta_fact_view_use"
            " WHERE anime_id = %s AND fold_key = ANY(%s) AND use_kind <> 'unknown'"
            " GROUP BY block, fold_key, episode_ordinal",
     (WORK, list(PAGE_KEYS))),
    ("Q3b", "SELECT DISTINCT view_block_type, boundary_n, lang FROM contract.v_delta_fact_view_use"
            " WHERE anime_id = %s AND use_kind = 'unknown'",
     (WORK,)),
    ("evidence", "SELECT * FROM contract.v_delta_fact_evidence WHERE anime_id = %s AND episode_ordinal = %s"
                 " AND block = %s AND fold_key = %s AND fact_ordinal = %s",
     (WORK, 90, "character-graph", _key(WORK, "character-graph", 90, 0), 1)),
    ("rebuild_count", "SELECT view_status, count(*) FROM contract.v_view_rebuild_pending WHERE anime_id = %s"
                      " GROUP BY view_status",
     (WORK,)),
)


@pytest.fixture(scope="module")
def scale_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 사실 목록 규모 시험 skip")
    psycopg = pytest.importorskip("psycopg")
    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        reset_and_apply(cur)
        counts = _load(cur)
    yield conn, counts
    conn.close()


def _timed(cur, sql: str, params: tuple) -> tuple[float, list[tuple]]:
    """같은 조회를 몇 번 돌려 가장 빠른 시간 — 첫 회의 캐시 데우기를 재지 않는다."""
    best = float("inf")
    rows: list[tuple] = []
    for _ in range(REPEAT):
        started = time.perf_counter()
        cur.execute(sql, params)
        rows = cur.fetchall()
        best = min(best, time.perf_counter() - started)
    return best, rows


def test_scale_fixture_has_the_intended_size(scale_conn) -> None:
    conn, counts = scale_conn
    with conn.cursor() as cur:
        cur.execute("SELECT count(*) FROM contract.v_delta_fact WHERE anime_id = %s", (WORK,))
        active = cur.fetchone()[0]

    per_episode = sum(FACTS_PER_VERSION.values()) + (len(BLOCKS) - 1)  # 보강 판이 블록마다 사실 하나를 더한다
    assert active == EPISODES[WORK] * per_episode
    assert counts["views"] == EPISODES[WORK] * len(BLOCKS) * 2
    assert counts["card_sources"] > 50_000


@pytest.mark.parametrize("name", [q[0] for q in SCALE_QUERIES], ids=[q[0] for q in SCALE_QUERIES])
def test_scale_read_shapes_finish_within_two_seconds(scale_conn, name) -> None:
    conn, _ = scale_conn
    _, sql, params = next(q for q in SCALE_QUERIES if q[0] == name)
    with conn.cursor() as cur:
        elapsed, rows = _timed(cur, sql, params)

    assert rows, name
    assert elapsed < LIMIT_SECONDS, f"{name} {elapsed:.3f}s"
