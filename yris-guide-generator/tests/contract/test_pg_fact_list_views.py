"""`-m pg` 어드민 사실 목록 계약 표면 — 지문 짝·필드 규칙 뷰·사실·사용처·근거·다시 만들어질 뷰.

대상: `contract.v_delta_field_rule`(0201)과 `v_delta_fact`·`v_delta_fact_view_use`·`v_delta_fact_evidence`·
`v_view_rebuild_pending`·`v_review_queue` 두 열(0203). 원천 행은 superuser로 넣고, 기대값은 파이썬 정본
(`delta_id_for`·`fact_item.item_digests`·`cited_digest_for`)으로 만든다 — SQL과 파이썬 산식이 갈리면 여기서
드러난다. 권한 시험은 운영과 같은 이름의 role로 본다(`tests/support/recall_views.py`). YRIS_TEST_PG_DSN 미설정
시 skip.
"""

from __future__ import annotations

import hashlib
import json
import os
import pathlib
import uuid

import pytest
from pipeline.extract.delta import LineCitation, cited_digest_for
from pipeline.materialize.fact_item import item_digest, item_digests, jsonb_text, own_digest
from pipeline.materialize.field_rule import field_rules
from pipeline.store_bridge import delta_id_for

from tests.support.recall_views import RECALL_VIEWS, point, reset_and_apply

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_FACT_LIST_MIGRATION = "0203_publish_contract_fact_list_views.sql"

A = 930001
FACT_LIST_VIEWS = (
    "v_delta_field_rule", "v_delta_fact", "v_delta_fact_view_use", "v_delta_fact_evidence",
    "v_view_rebuild_pending",
)
T0 = "2026-01-01T00:00:00Z"
T1 = "2026-02-01T00:00:00Z"
T2 = "2026-03-01T00:00:00Z"
T3 = "2026-04-01T00:00:00Z"


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        reset_and_apply(cur)
    yield conn
    with conn.cursor() as cur:
        cur.execute("RESET ROLE;")
    conn.close()


# ── 적재 도우미 ─────────────────────────────────────────────────────
def _fact(fold_key: str, payload: dict | None = None, *, kind: str = "new", lines=(), digest=None) -> dict:
    return {
        "fold_key": fold_key,
        "kind": kind,
        "payload": payload if payload is not None else {},
        "citations": [{"line": n} for n in lines],
        "digest": digest,
    }


def _version(
    cur, episode: int, block: str, version: int, facts, *, provenance: str = "extracted",
    body_hash: str | None = "bh", source=(None, None, None), created_at: str = T0, activate: bool = True,
    anime: int = A,
) -> None:
    basis, revision, synopsis = source
    cur.execute(
        "INSERT INTO delta_version (anime_id, episode_ordinal, block, lane, version, max_episode_touched,"
        " provenance, body_hash, source_basis, source_revision, source_synopsis_version, created_at)"
        " VALUES (%s, %s, %s, 'canon', %s, %s, %s, %s, %s, %s, %s, %s) RETURNING delta_version_id",
        (anime, episode, block, version, episode, provenance, body_hash, basis, revision, synopsis,
         created_at),
    )
    version_id = cur.fetchone()[0]
    for f in facts:
        cur.execute(
            "INSERT INTO delta_fact (delta_version_id, fold_key, kind, payload, citations, cited_digest)"
            " VALUES (%s, %s, %s, %s::jsonb, %s::jsonb, %s)",
            (version_id, f["fold_key"], f["kind"], json.dumps(f["payload"]), json.dumps(f["citations"]),
             f["digest"]),
        )
    if activate:
        point(cur, anime, episode, block, version)


def _facts(cur, where: str = "TRUE", params: tuple = ()) -> list[dict]:
    cur.execute(f"SELECT * FROM contract.v_delta_fact WHERE anime_id = %s AND {where}"
                " ORDER BY episode_ordinal, block, fold_key, fact_ordinal", (A, *params))
    names = [d.name for d in cur.description]
    return [dict(zip(names, row, strict=True)) for row in cur.fetchall()]


def _score(cur, episode: int, block: str, fold_key: str, body_hash: str, **flags) -> None:
    cur.execute(
        "INSERT INTO reliability_score (anime_id, delta_id, target_kind, confidence_score, forward_bleed,"
        " hallucination, scoring_incomplete_isolated, scoring_quality_marker, hallucination_claims)"
        " VALUES (%s, %s, 'delta', 0.9, %s, %s, %s, %s, %s::jsonb)",
        (A, delta_id_for(A, episode, block, fold_key, body_hash), flags.get("forward_bleed", False),
         flags.get("hallucination", False), flags.get("incomplete", False), flags.get("marker", False),
         json.dumps(flags.get("claims", []))),
    )


def _view(cur, boundary: int, block: str, *, lang: str = "en", card_target=(), status: str = "draft",
          admin_edited: bool = False, input_hash: str = "h") -> int:
    """뷰 한 판 — 판 번호·활성 포인터는 표의 트리거가 진다(0109). 쓴 판 번호를 돌려준다."""
    cur.execute(
        "INSERT INTO materialized_view(anime_id, boundary_n, lang, block_type, status, input_hash,"
        " card_target, admin_edited) VALUES (%s, %s, %s, %s, %s, %s, %s::jsonb, %s)",
        (A, boundary, lang, block, status, input_hash, json.dumps(list(card_target)), admin_edited),
    )
    cur.execute(
        "SELECT active_version FROM materialized_view_active"
        " WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s",
        (A, boundary, lang, block),
    )
    return cur.fetchone()[0]


def _target(view_path: str, fold_key: str, fact_path: str, episode: int) -> dict:
    return {"view_path": view_path, "fold_key": fold_key, "fact_path": fact_path, "episode_ordinal": episode,
            "editable_fields": ["description"]}


def _card_source(
    cur, boundary: int, block: str, version: int, target: dict, sources, *, lang: str = "en"
) -> None:
    payload = [{"fold_key": k, "episode_ordinal": n, "fact_path": p, "fields": {}} for k, n, p in sources]
    cur.execute(
        "INSERT INTO materialized_view_card_source (anime_id, boundary_n, lang, block_type, view_path,"
        " view_version, fold_key, fact_path, episode_ordinal, sources)"
        " VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s::jsonb)",
        (A, boundary, lang, block, target["view_path"], version, target["fold_key"], target["fact_path"],
         target["episode_ordinal"], json.dumps(payload)),
    )


def _plot_basis(cur, episode: int, basis: str, decided_at: str) -> None:
    reason = "thin_wiki_plot" if basis == "subtitle" else "wiki_plot_sufficient"
    cur.execute(
        "INSERT INTO episode_plot_basis (anime_id, episode_ordinal, basis, reason, wiki_english_chars,"
        " threshold_chars, decided_at) VALUES (%s, %s, %s, %s, 0, 0, %s)",
        (A, episode, basis, reason, decided_at),
    )


def _chunk(cur, episode: int, text: str, *, revision: str = "r1", needs_reextract: bool = False) -> None:
    cur.execute(
        "INSERT INTO source_chunk (anime_id, episode_ordinal, source_revision, sanitized_text,"
        " needs_reextract) VALUES (%s, %s, %s, %s, %s)",
        (A, episode, revision, text, needs_reextract),
    )


def _synopsis(cur, episode: int, version: int, sentences, *, active: bool, decided_at: str | None,
              created_at: str = T1) -> None:
    """줄거리 판 + 문장 — `sentences` = [(순번, 글, 채택?)]."""
    cur.execute(
        "INSERT INTO subtitle_synopsis (anime_id, episode_ordinal, version, status, is_active, input_hash,"
        " track, subtitle_digest, basis_decided_at, model, prompt_version, rewrite_prompt_version,"
        " verifier_model, verifier_prompt_version, rule_version, created_at)"
        " VALUES (%s, %s, %s, 'accepted', %s, 'ih', 'plain', 'sd', %s, 'm', 'p', 'rp', 'vm', 'vp', 'rv', %s)",
        (A, episode, version, active, decided_at, created_at),
    )
    for seq, text, accepted in sentences:
        cur.execute(
            "INSERT INTO subtitle_synopsis_sentence (anime_id, episode_ordinal, version, seq, text,"
            " line_anchors, state, verdict) VALUES (%s, %s, %s, %s, %s, %s, %s, %s)",
            (A, episode, version, seq, text, [seq], "accepted" if accepted else "dropped",
             "supported" if accepted else None),
        )


def _evidence(cur, episode: int, block: str, fold_key: str, ordinal: int = 1) -> dict:
    cur.execute(
        "SELECT * FROM contract.v_delta_fact_evidence WHERE anime_id = %s AND episode_ordinal = %s"
        " AND block = %s AND fold_key = %s AND fact_ordinal = %s",
        (A, episode, block, fold_key, ordinal),
    )
    rows = cur.fetchall()
    assert len(rows) == 1, rows
    names = [d.name for d in cur.description]
    return dict(zip(names, rows[0], strict=True))


def _python_digest(lines, cited) -> str | None:
    return cited_digest_for(tuple(LineCitation(line=n) for n in cited), tuple(lines))


# ── 케이스 48 — 항목 지문 짝 ─────────────────────────────────────────
_ELEMENTS = [
    {"title": "벽 너머", "description": "한국어 설명"},
    {"description": 'quote " and back\\slash', "title": "esc\n\t\r\b\f\x01"},
    {"a": 1, "bb": 2, "ccc": 3, "é": 4, "z": 5},
    {"relations": [{"x": [1, 2]}, {"y": {"k": None}}], "flag": True, "off": False, "n": None},
    {"empty": [], "nested": {"deep": ["s", "t"]}},
]


@pytest.mark.parametrize("element", _ELEMENTS, ids=["korean", "escapes", "key-length", "nested", "empty"])
def test_python_item_digest_equals_the_sql_jsonb_text_digest(pg_conn, element) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT e::text, encode(sha256(convert_to(e::text, 'UTF8')), 'hex')"
            " FROM (SELECT %s::jsonb AS e) s",
            (json.dumps(element),),
        )
        text, digest = cur.fetchone()

    assert text == jsonb_text(element)
    assert digest == item_digest(element)
    assert own_digest(element)  # 자기 필드 지문은 아래 계약 뷰 시험이 같은 SQL로 대조한다


_PAYLOADS = [
    {"characters": [
        {"entityId": "e1", "description": "벽 안의 소년", "alias": ["에렌"],
         "relations": [{"characterEntityId": "e2", "typeTag": "가족", "description": 'q " \\ \n'},
                       {"characterEntityId": "e3", "typeTag": "동료", "description": "é"}],
         "subDescription": []},
        {"entityId": "e2", "description": "", "relations": []},
    ]},
    {"battle": [{"title": "트로스트 구 공방전", "fought": True, "concluded": False, "note": None,
                 "sides": [{"name": "조사병단", "forces": [{"role": "주력", "members": ["e1", "e2"]}]}]}]},
    {"columns": {"fact": [{"title": "t", "detail": "d"}], "evidence": []}, "scope": "벽"},
    {"grid": [[{"a": 1}, {"b": [2, 3]}], [], "s"], "rows": [{"ability": "x", "userEntityId": "e1"}]},
    {"synopsisText": "줄거리", "summaryBase": []},
]


@pytest.mark.parametrize(
    "payload", _PAYLOADS,
    ids=["character-graph", "battle-flags", "nested-object", "nested-arrays", "no-items"],
)
def test_item_digests_column_equals_the_python_item_digests(pg_conn, payload) -> None:
    """케이스 48 — 배열 안 객체 전부(부모 먼저)·자기 필드 지문이 파이썬 산식과 같다."""
    with pg_conn.cursor() as cur:
        _version(cur, 1, "character-graph", 1, [_fact("k", payload)])
        (row,) = _facts(cur)

    assert row["item_digests"] == item_digests(payload)


# ── 케이스 53 — 필드 규칙 뷰 ────────────────────────────────────────
def test_field_rule_view_rows_equal_the_generated_rules(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT block_type, item_path, field, value_kind, allowed_values, allowed_labels_ko, allow_empty,"
            " min_items, max_items, topic, label_ko, sort_order, editable"
            " FROM contract.v_delta_field_rule ORDER BY block_type, sort_order"
        )
        rows = cur.fetchall()

    expected = sorted(
        (
            r.block.value, r.item_path, r.field, r.value_kind.value, list(r.allowed_values),
            list(r.allowed_labels_ko), r.allow_empty, r.min_items, r.max_items, r.topic, r.label_ko,
            r.sort_order, r.editable,
        )
        for r in field_rules()
    )
    assert sorted(tuple(row) for row in rows) == [tuple(e) for e in expected]


# ── 케이스 47 — 사실 뷰 ─────────────────────────────────────────────
def test_fact_view_lists_only_the_active_version_and_follows_a_rolled_back_pointer(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        _version(cur, 1, "timeline", 1, [_fact("t:a", {"timeline": [{"title": "옛"}]})], created_at=T0)
        _version(cur, 1, "timeline", 2, [_fact("t:a", {"timeline": [{"title": "새"}]})],
                 provenance="corrected", created_at=T1)
        _version(cur, 1, "timeline", 3, [_fact("t:a", {"timeline": [{"title": "더 새"}]})],
                 provenance="corrected", created_at=T2)
        point(cur, A, 1, "timeline", 2)  # 되돌리기 — 3판은 활성 판 위라 출처 계산에서도 보지 않는다.
        (row,) = _facts(cur)

    assert row["payload"] == {"timeline": [{"title": "새"}]}
    assert (row["fact_origin"], row["origin_version"]) == ("corrected", 2)
    assert row["subject_label"] == "새"


def test_fact_view_numbers_duplicate_keys_within_a_version(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        _version(cur, 2, "clue-board", 1, [
            _fact("c:dup", {"clue": [{"title": "첫째"}]}),
            _fact("c:one", {"clue": [{"title": "하나"}]}),
            _fact("c:dup", {"clue": [{"title": "둘째"}]}),
        ])
        rows = _facts(cur)

    assert [(r["fold_key"], r["fact_ordinal"], r["same_key_count"], r["subject_label"]) for r in rows] == [
        ("c:dup", 1, 2, "첫째"), ("c:dup", 2, 2, "둘째"), ("c:one", 1, 1, "하나"),
    ]


def test_fact_view_origin_survives_a_later_sibling_correction(pg_conn) -> None:
    """뒤 형제 교정 — 바뀐 사실만 교정 출처가 되고, 그대로 이어진 사실은 첫 추출 판을 가리킨다."""
    a1, b = {"worldMemo": [{"title": "벽", "description": "옛"}]}, {"worldMemo": [{"title": "왕정"}]}
    a2 = {"worldMemo": [{"title": "벽", "description": "고침"}]}
    with pg_conn.cursor() as cur:
        _version(cur, 3, "world-memo", 1, [_fact("w:a", a1), _fact("w:b", b)], created_at=T0)
        _version(cur, 3, "world-memo", 2, [_fact("w:a", a2), _fact("w:b", b)], provenance="corrected",
                 created_at=T1)
        rows = {r["fold_key"]: r for r in _facts(cur)}

    assert (rows["w:a"]["fact_origin"], rows["w:a"]["origin_version"]) == ("corrected", 2)
    assert (rows["w:b"]["fact_origin"], rows["w:b"]["origin_version"]) == ("extracted", 1)
    # 추출 시각은 교정 판이 아니라 활성 판 이하 최신 추출 판의 것이다.
    assert {r["extracted_at"].isoformat() for r in rows.values()} == {"2026-01-01T00:00:00+00:00"}


def test_fact_view_risk_state_has_four_states_and_the_python_delta_id(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        _version(cur, 4, "timeline", 1, [_fact("t:unknown")], body_hash="")
        _version(cur, 5, "timeline", 1, [_fact("t:not")], body_hash="h5")
        _version(cur, 6, "timeline", 1, [_fact("t:inc")], body_hash="h6")
        _version(cur, 7, "timeline", 1, [_fact("t:ok")], body_hash="h7")
        _score(cur, 6, "timeline", "t:inc", "h6", incomplete=True)
        _score(cur, 7, "timeline", "t:ok", "h7", forward_bleed=True, hallucination=True, marker=True,
               claims=["무근거"])
        rows = {r["fold_key"]: r for r in _facts(cur)}

    assert {k: r["risk_state"] for k, r in rows.items()} == {
        "t:unknown": "unknown", "t:not": "not_scored", "t:inc": "scoring_incomplete", "t:ok": "scored",
    }
    assert rows["t:unknown"]["delta_id"] is None
    assert rows["t:ok"]["delta_id"] == delta_id_for(A, 7, "timeline", "t:ok", "h7")
    ok = rows["t:ok"]
    assert (ok["forward_bleed"], ok["hallucination"], ok["scoring_quality_marker"]) == (True, True, True)
    assert ok["hallucination_claims"] == ["무근거"]
    assert (rows["t:not"]["forward_bleed"], rows["t:not"]["hallucination_claims"]) == (False, [])


def test_fact_view_marks_only_collected_songs_read_only(pg_conn) -> None:
    """수집 묶음에 이어진 LLM 곡은 기원이 추출이라 거짓, 교정 판 위로 그대로 이어진 수집 곡은 참."""
    llm = {"music": [{"title": "LLM Song", "type": "insert"}]}
    collected = {"music": [{"title": "Collected Song", "type": "op"}]}
    with pg_conn.cursor() as cur:
        _version(cur, 8, "music-releases", 1, [_fact("m:llm", llm)], created_at=T0)
        _version(cur, 8, "music-releases", 2, [_fact("m:llm", llm), _fact("m:col", collected)],
                 provenance="collected", created_at=T1)
        _version(cur, 8, "music-releases", 3, [_fact("m:llm", llm), _fact("m:col", collected)],
                 provenance="corrected", created_at=T2)
        rows = {r["fold_key"]: r for r in _facts(cur)}

    assert (rows["m:llm"]["fact_origin"], rows["m:llm"]["read_only"]) == ("extracted", False)
    assert (rows["m:col"]["fact_origin"], rows["m:col"]["read_only"]) == ("collected", True)
    assert rows["m:col"]["subject_label"] == "Collected Song"


def test_fact_view_resolves_the_merged_entity_and_its_glossary_label(pg_conn) -> None:
    old, mid, root = f"{A}:character:eren-y", f"{A}:character:eren-j", f"{A}:character:eren"
    with pg_conn.cursor() as cur:
        for eid in (root, mid, old):
            cur.execute(
                "INSERT INTO entity (entity_id, anime_id, kind, origin_lane)"
                " VALUES (%s, %s, 'character', 'canon')",
                (eid, A),
            )
        cur.execute("UPDATE entity SET merged_into = %s WHERE entity_id = %s", (root, mid))
        cur.execute("UPDATE entity SET merged_into = %s WHERE entity_id = %s", (mid, old))
        cur.execute(
            "INSERT INTO glossary_entry (anime_id, entity_id, surface_en, is_person, provenance, match_stage)"
            " VALUES (%s, %s, 'Eren Yeager', true, 'exact-match', 'exact-key')",
            (A, root),
        )
        _version(cur, 9, "character-graph", 1, [_fact(old), _fact(f"{A}:character:armin")])
        _version(cur, 9, "deduction-board", 1, [_fact("d:1", {"scope": "벽의 비밀"})])
        _version(cur, 9, "episode-summary", 1, [_fact("s:1", {"synopsisText": "x"})])
        rows = {r["fold_key"]: r for r in _facts(cur)}

    assert (rows[old]["canonical_fold_key"], rows[old]["subject_label"]) == (root, "Eren Yeager")
    armin = rows[f"{A}:character:armin"]
    assert (armin["canonical_fold_key"], armin["subject_label"]) == (f"{A}:character:armin",) * 2
    assert rows["d:1"]["subject_label"] == "벽의 비밀"
    assert rows["s:1"]["subject_label"] == "s:1"


# ── 케이스 49 — 사용처 뷰 ───────────────────────────────────────────
def _uses(cur) -> list[tuple]:
    cur.execute(
        "SELECT use_kind, block, fold_key, episode_ordinal, fact_path, view_block_type, boundary_n, lang,"
        " view_status, admin_edited FROM contract.v_delta_fact_view_use WHERE anime_id = %s"
        " ORDER BY use_kind, boundary_n, lang, fold_key NULLS FIRST, episode_ordinal, fact_path",
        (A,),
    )
    return cur.fetchall()


def test_view_use_reports_each_use_kind_and_ignores_inactive_side_rows(pg_conn) -> None:
    card = _target("characters.0", "eren", "characters.0", 3)
    squashed = _target("clue.0", "c:wall", "clue.0", 2)
    with pg_conn.cursor() as cur:
        # 인물 관계도 5화 — 카드 대응 1장(4·3화 사실이 접힘). 출처 곁표가 대응과 같은 좌표다.
        v = _view(cur, 5, "character-graph", card_target=[card], status="approved", admin_edited=True)
        _card_source(cur, 5, "character-graph", v, card,
                     [("eren", 1, "characters.0"), ("eren", 3, "characters.0")])
        # 단서판 5화 — 압축이 항목 배열을 대체해 대응에는 없고 곁표에만 있다.
        v = _view(cur, 5, "clue-board", card_target=[])
        _card_source(cur, 5, "clue-board", v, squashed, [("c:wall", 2, "clue.0")])
        # 시즌 요약 — 제목 사실이 대응에 실린다(출처 없음).
        _view(cur, 5, "season-summary", card_target=[_target("season.0", "s:1", "", 1)])
        # 타임라인 — 카드는 있는데 그 판의 곁표가 없다(옛 판 곁표만 남았다 = 비활성 판 곁표).
        line = _target("timeline.0", "t:a", "timeline.0", 4)
        old = _view(cur, 5, "timeline", card_target=[line])
        _card_source(cur, 5, "timeline", old, line, [("t:a", 4, "timeline.0")])
        _view(cur, 5, "timeline", card_target=[line], input_hash="h2")
        rows = _uses(cur)

    assert rows == [
        ("card", "character-graph", "eren", 1, "characters.0", "character-graph", 5, "en", "approved", True),
        ("card", "character-graph", "eren", 3, "characters.0", "character-graph", 5, "en", "approved", True),
        ("compacted", "clue-board", "c:wall", 2, "clue.0", "clue-board", 5, "en", "draft", False),
        ("season_title", "season-summary", "s:1", 1, "", "season-summary", 5, "en", "draft", False),
        ("unknown", None, None, None, None, "timeline", 5, "en", "draft", False),
    ]


def test_view_use_counts_a_dropped_card_coordinate_as_compacted(pg_conn) -> None:
    """곁표 좌표가 지금 대응과 다르면(다시 만들어져 카드 자리가 바뀜) 카드로 세지 않는다."""
    stale = _target("characters.0", "eren", "characters.0", 3)
    with pg_conn.cursor() as cur:
        now = _target("characters.0", "mikasa", "characters.0", 6)
        v = _view(cur, 6, "character-graph", card_target=[now])
        _card_source(cur, 6, "character-graph", v, stale, [("eren", 3, "characters.0")])
        rows = _uses(cur)

    assert [r[:5] for r in rows] == [("compacted", "character-graph", "eren", 3, "characters.0")]


# ── 케이스 18·50 — 근거 뷰 ──────────────────────────────────────────
_WIKI_PARITY = [
    ("blank-lines", "Eren screams.\n\nMikasa follows.\n", (3, 1)),
    ("korean", "에렌이 소리친다.\n미카사가 뒤따른다.\n아르민이 생각한다.", (2, 3)),
    ("quotes", 'He said "go".\nBack\\slash\tand tab.\nend', (1, 2)),
    ("duplicate-cites", "one\ntwo\nthree", (3, 3, 1)),
    ("empty-wiki", "", (1,)),
]


@pytest.mark.parametrize(("text", "cited"), [c[1:] for c in _WIKI_PARITY], ids=[c[0] for c in _WIKI_PARITY])
def test_wiki_cited_digest_and_lines_equal_python(pg_conn, text, cited) -> None:
    """케이스 18 — 파이썬이 기록한 지문을 SQL이 같은 값으로 다시 계산한다(같으면 `unchanged`)."""
    lines = text.split("\n")
    digest = _python_digest(lines, cited)
    assert digest is not None
    with pg_conn.cursor() as cur:
        _chunk(cur, 10, text)
        _version(cur, 10, "timeline", 1, [_fact("t:a", lines=cited, digest=digest)],
                 source=("wiki", "r1", None))
        ev = _evidence(cur, 10, "timeline", "t:a")

    assert (ev["evidence_kind"], ev["plot_basis"], ev["evidence_state"]) == (
        "wiki_lines", "wiki", "unchanged",
    )
    assert ev["lines"] == [{"line": n, "text": lines[n - 1]} for n in sorted(set(cited))]


def test_subtitle_lines_renumber_accepted_sentences_like_python(pg_conn) -> None:
    """케이스 18 — 버린 문장이 순번을 비워도 채택 문장을 1부터 다시 센다(파이썬 `accepted_texts`)."""
    sentences = [(1, "First.", True), (2, "dropped", False), (3, "세 번째 \"인용\".", True),
                 (4, "dropped too", False), (5, "", True), (6, "Last.", True)]
    accepted = [t for _, t, ok in sentences if ok]
    cited = (3, 3, 1)
    with pg_conn.cursor() as cur:
        _plot_basis(cur, 11, "subtitle", T0)
        _synopsis(cur, 11, 1, sentences, active=True, decided_at=T0)
        _version(cur, 11, "timeline", 1, [_fact("t:a", lines=cited, digest=_python_digest(accepted, cited))],
                 source=("subtitle", None, 1), created_at=T2)
        ev = _evidence(cur, 11, "timeline", "t:a")

    assert (ev["evidence_kind"], ev["plot_basis"], ev["evidence_state"]) == (
        "synopsis_sentences", "subtitle", "unchanged",
    )
    assert ev["lines"] == [{"line": 1, "text": "First."}, {"line": 3, "text": ""}]
    sql_texts = "\n".join(line["text"] for line in ev["lines"])
    assert hashlib.sha256(sql_texts.encode("utf-8")).hexdigest() == _python_digest(accepted, cited)
    assert ev["wiki_page_title"] is None


def test_wiki_recorded_evidence_states(pg_conn) -> None:
    text = "a\nb\nc"
    digest = _python_digest(text.split("\n"), (2,))
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO episode_axis (anime_id, episode_ordinal, title, source_revision)"
            " VALUES (%s, 20, 'Episode 20 (Anime)', 'r9')",
            (A,),
        )
        _chunk(cur, 20, "a\nB changed\nc", revision="r9")  # 줄 원문이 바뀌었다
        _chunk(cur, 22, "a")  # 인용 줄이 범위 밖이 됐다
        _chunk(cur, 23, text)
        _plot_basis(cur, 23, "subtitle", T0)  # 지금 판정이 자막으로 갈렸다
        for ep in (20, 21, 22, 23):  # 21화는 청크가 없다
            _version(cur, ep, "timeline", 1, [_fact("t:a", lines=(2,), digest=digest)],
                     source=("wiki", "r1", None), created_at=T1)
        states = {ep: _evidence(cur, ep, "timeline", "t:a") for ep in (20, 21, 22, 23)}

    assert {ep: ev["evidence_state"] for ep, ev in states.items()} == dict.fromkeys(
        (20, 21, 22, 23), "source_changed"
    )
    ev = states[20]
    assert (ev["wiki_page_title"], ev["wiki_revision_recorded"], ev["wiki_revision_current"]) == (
        "Episode 20 (Anime)", "r1", "r9",
    )
    assert ev["lines"] == [{"line": 2, "text": "B changed"}]
    assert states[23]["plot_basis"] == "wiki"  # 기록된 판정이 지금 판정보다 먼저다


def test_subtitle_recorded_evidence_states(pg_conn) -> None:
    one = [(1, "v1 first.", True), (2, "v1 second.", True)]
    two = [(1, "v2 first.", True), (2, "v2 second.", True)]
    with pg_conn.cursor() as cur:
        # 30화 — 기록 판 = 지금 판.
        _plot_basis(cur, 30, "subtitle", T0)
        _synopsis(cur, 30, 1, one, active=True, decided_at=T0)
        # 31화 — 줄거리 판이 바뀌었다(기록 판 문장을 싣는다).
        _plot_basis(cur, 31, "subtitle", T0)
        _synopsis(cur, 31, 1, one, active=False, decided_at=T0)
        _synopsis(cur, 31, 2, two, active=True, decided_at=T0)
        # 32화 — 축 정리 뒤 재판정: 낡은 판이 활성으로 남았지만 판정 시각이 달라 지금 판이 아니다.
        _plot_basis(cur, 32, "subtitle", T1)
        _synopsis(cur, 32, 1, one, active=True, decided_at=T0)
        # 33화 — 위키로 뒤집혔다.
        _plot_basis(cur, 33, "wiki", T1)
        _synopsis(cur, 33, 1, one, active=True, decided_at=T0)
        for ep in (30, 31, 32, 33):
            _version(cur, ep, "timeline", 1, [_fact("t:a", lines=(2,), digest="x")],
                     source=("subtitle", None, 1), created_at=T2)
        states = {ep: _evidence(cur, ep, "timeline", "t:a") for ep in (30, 31, 32, 33)}

    assert {ep: ev["evidence_state"] for ep, ev in states.items()} == {
        30: "unchanged", 31: "synopsis_replaced", 32: "source_changed", 33: "source_changed",
    }
    assert states[31]["lines"] == [{"line": 2, "text": "v1 second."}]
    assert states[33]["plot_basis"] == "subtitle"


def test_unrecorded_evidence_states_use_the_current_decision(pg_conn) -> None:
    sentences = [(1, "Synopsis one.", True)]
    with pg_conn.cursor() as cur:
        _chunk(cur, 40, "wiki line")  # 판정 행 없음 → 위키, 다시 추출 표시 없음
        _chunk(cur, 41, "wiki line", needs_reextract=True)
        _chunk(cur, 42, "wiki line")
        _plot_basis(cur, 42, "wiki", T3)  # 판정이 추출(T2)보다 뒤
        _plot_basis(cur, 43, "subtitle", T0)
        _synopsis(cur, 43, 1, sentences, active=True, decided_at=T0, created_at=T1)  # 추출(T2)이 판보다 뒤
        _plot_basis(cur, 44, "subtitle", T0)
        _synopsis(cur, 44, 1, sentences, active=True, decided_at=T0, created_at=T3)  # 추출(T2)이 판보다 앞
        # 45화 — 자막 원천 회차에 남은 위키 예고문은 기록 없는 사실의 근거가 아니다.
        _chunk(cur, 45, "Next time: preview text")
        _plot_basis(cur, 45, "subtitle", T0)
        _synopsis(cur, 45, 1, sentences, active=True, decided_at=T0, created_at=T1)
        for ep in (40, 41, 42, 43, 44, 45):
            _version(cur, ep, "timeline", 1, [_fact("t:a", lines=(1,))], created_at=T2)
        states = {ep: _evidence(cur, ep, "timeline", "t:a") for ep in (40, 41, 42, 43, 44, 45)}

    assert {ep: ev["evidence_state"] for ep, ev in states.items()} == {
        40: "unrecorded_trusted", 41: "unrecorded_untrusted", 42: "unrecorded_untrusted",
        43: "unrecorded_trusted", 44: "unrecorded_untrusted", 45: "unrecorded_trusted",
    }
    assert (states[45]["evidence_kind"], states[45]["lines"]) == (
        "synopsis_sentences", [{"line": 1, "text": "Synopsis one."}],
    )
    assert states[40]["lines"] == [{"line": 1, "text": "wiki line"}]


def test_evidence_after_a_correction_marks_only_the_corrected_fact(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        _chunk(cur, 50, "x\ny")
        sibling = _fact("t:b", {"t": 1}, lines=(2,))
        before = [_fact("t:a", {"timeline": [{"title": "옛"}]}, lines=(1,)), sibling]
        after = [_fact("t:a", {"timeline": [{"title": "고침"}]}, lines=(1,)), sibling]
        _version(cur, 50, "timeline", 1, before, created_at=T0)
        _version(cur, 50, "timeline", 2, after, provenance="corrected", created_at=T1)
        corrected, untouched = _evidence(cur, 50, "timeline", "t:a"), _evidence(cur, 50, "timeline", "t:b")

    assert (corrected["pre_correction"], untouched["pre_correction"]) == (True, False)
    assert corrected["lines"] == [{"line": 1, "text": "x"}]


def test_evidence_of_an_enriched_fact_uses_the_latest_promoted_candidate(pg_conn) -> None:
    content = "Levi는 거인을 벤다"
    digest = hashlib.sha256(content.encode("utf-8")).hexdigest()[:12]
    with pg_conn.cursor() as cur:
        _version(cur, 60, "timeline", 1, [_fact("t:a", lines=(1,))], body_hash="b1", created_at=T0)
        _version(cur, 60, "timeline", 2, [_fact("t:a", lines=(1,)), _fact("t:new", {"t": "보강"})],
                 provenance="enriched-auto", body_hash="b2", created_at=T1)
        promoted = delta_id_for(A, 60, "timeline", "t:new", "b2")
        cur.execute(
            "INSERT INTO subtitle_fact (fact_id, anime_id, episode_ordinal, track, fact_type, content,"
            " max_episode_touched, version_hash, line_anchors)"
            " VALUES (%s, %s, 60, 'plain', 'event', %s, 60, 'vh', %s)",
            (uuid.uuid4(), A, content, [7, 8]),
        )
        for updated, text, refs in (
            (T0, "older", [f"60:vh:7-8:{digest}"]),
            (T1, "newer", [f"60:vh:7-8:{digest}", "60:vh:9:000000000000", "bad-key"]),
        ):
            cur.execute(
                "INSERT INTO enrichment_candidate (candidate_id, anime_id, episode_ordinal, block_type,"
                " delta_payload, state, promoted_delta_id, updated_at)"
                " VALUES (%s, %s, 60, 'timeline', %s::jsonb, 'auto_promoted', %s, %s)",
                (uuid.uuid4(), A, json.dumps({"content": text, "fact_refs": refs}), promoted, updated),
            )
        ev = _evidence(cur, 60, "timeline", "t:new")
        extracted = _evidence(cur, 60, "timeline", "t:a")

    assert (ev["evidence_kind"], ev["lines"], ev["candidate_content"]) == ("enrichment", None, "newer")
    assert ev["ref_facts"] == [
        {"key": f"60:vh:7-8:{digest}", "fact_type": "event", "content": content, "line_anchors": [7, 8]},
    ]
    assert (extracted["candidate_content"], extracted["ref_facts"]) == (None, None)


def test_evidence_has_one_row_per_fact_and_marks_collected_songs(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        _version(cur, 70, "music-releases", 1, [_fact("m:col", {"music": [{"title": "OP"}]})],
                 provenance="collected")
        _version(cur, 70, "timeline", 1, [_fact("t:a"), _fact("t:a"), _fact("t:b")])
        cur.execute("SELECT count(*) FROM contract.v_delta_fact_evidence WHERE anime_id = %s", (A,))
        evidence_rows = cur.fetchone()[0]
        cur.execute("SELECT count(*) FROM contract.v_delta_fact WHERE anime_id = %s", (A,))
        fact_rows = cur.fetchone()[0]
        song = _evidence(cur, 70, "music-releases", "m:col")
        second = _evidence(cur, 70, "timeline", "t:a", 2)

    assert evidence_rows == fact_rows == 4
    assert (song["evidence_kind"], song["lines"]) == ("collected", None)
    assert second["evidence_kind"] == "none"


# ── 케이스 51 — 다시 만들어질 뷰 표면 ───────────────────────────────
def test_rebuild_pending_surfaces_flag_the_recorded_views(pg_conn) -> None:
    from contracts.store_pg import PostgresContractStore
    from pipeline.store_pg_base import PgDatabase

    with pg_conn.cursor() as cur:
        _view(cur, 7, "timeline", status="approved", admin_edited=True)
        _view(cur, 7, "timeline", lang="ko")
        _view(cur, 7, "clue-board")
        job = uuid.uuid4()
        for lang, cause in (("en", "corrected"), ("ko", None)):
            cur.execute(
                "INSERT INTO view_rebuild_pending (anime_id, boundary_n, lang, block_type, cause,"
                " recorded_job_id, recorded_at) VALUES (%s, 7, %s, 'timeline', %s, %s, %s)",
                (A, lang, cause, job, T1),
            )
        cur.execute(  # 축 정리로 뷰가 사라진 기록 — 상태·사람 수정이 비어 있다.
            "INSERT INTO view_rebuild_pending (anime_id, boundary_n, lang, block_type, recorded_job_id)"
            " VALUES (%s, 9, 'en', 'timeline', %s)",
            (A, job),
        )
        cur.execute(
            "SELECT lang, block_type, rebuild_pending, rebuild_pending_at FROM contract.v_review_queue"
            " WHERE anime_id = %s ORDER BY block_type, lang",
            (A,),
        )
        queue = [(lang, block, flag, at and at.isoformat()) for lang, block, flag, at in cur.fetchall()]
        cur.execute(
            "SELECT boundary_n, lang, block_type, view_status, admin_edited"
            " FROM contract.v_view_rebuild_pending WHERE anime_id = %s ORDER BY boundary_n, lang",
            (A,),
        )
        pending = cur.fetchall()

    assert queue == [
        ("en", "clue-board", False, None),
        ("en", "timeline", True, "2026-02-01T00:00:00+00:00"),
        ("ko", "timeline", True, "2026-02-01T00:00:00+00:00"),
    ]
    assert pending == [(7, "en", "timeline", "approved", True), (7, "ko", "timeline", "draft", False),
                       (9, "en", "timeline", None, None)]
    db = PgDatabase(dsn=_DSN)
    db._local.conn = pg_conn
    rows = PostgresContractStore(db).review_queue(A)
    assert [(r.block_type, r.lang, r.rebuild_pending, r.rebuild_pending_at is not None) for r in rows] == [
        ("clue-board", "en", False, False), ("timeline", "en", True, True), ("timeline", "ko", True, True),
    ]


# ── 케이스 52 — 권한 ────────────────────────────────────────────────
def test_new_views_are_readable_by_the_admin_account_only(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT v, has_table_privilege('admin_api', 'contract.' || v, 'SELECT'),"
            " has_table_privilege('chatbot_api', 'contract.' || v, 'SELECT')"
            " FROM unnest(%s::text[]) AS v ORDER BY v",
            (list(FACT_LIST_VIEWS),),
        )
        privileges = cur.fetchall()
        cur.execute(
            "SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace"
            " WHERE n.nspname = 'contract' AND c.relkind = 'v'"
            " AND has_table_privilege('chatbot_api', c.oid, 'SELECT') ORDER BY c.relname"
        )
        chatbot_views = [r[0] for r in cur.fetchall()]
        cur.execute("SET ROLE admin_api;")
        for view in FACT_LIST_VIEWS:  # 원천 표 권한 없이도 뷰 소유자 권한으로 읽힌다.
            cur.execute(f"SELECT count(*) FROM contract.{view}")
        cur.execute("RESET ROLE;")
        cur.execute("SET ROLE chatbot_api;")
        psycopg = pytest.importorskip("psycopg")
        with pytest.raises(psycopg.errors.InsufficientPrivilege):
            cur.execute("SELECT count(*) FROM contract.v_delta_fact")
        cur.execute("RESET ROLE;")

    assert privileges == [(v, True, False) for v in sorted(FACT_LIST_VIEWS)]
    assert chatbot_views == sorted(RECALL_VIEWS)


# ── 케이스 55 — 재적용 ──────────────────────────────────────────────
def test_reapplying_the_fact_list_migration_changes_nothing(pg_conn) -> None:
    def snapshot(cur) -> list[tuple]:
        cur.execute(
            "SELECT c.relname, pg_get_viewdef(c.oid), c.relacl::text FROM pg_class c"
            " JOIN pg_namespace n ON n.oid = c.relnamespace"
            " WHERE n.nspname = 'contract' AND c.relname = ANY(%s) ORDER BY c.relname",
            ([*FACT_LIST_VIEWS, "v_review_queue"],),
        )
        views = cur.fetchall()
        cur.execute(
            "SELECT indexdef FROM pg_indexes WHERE tablename = 'materialized_view_card_source' ORDER BY 1"
        )
        return views + cur.fetchall()

    with pg_conn.cursor() as cur:
        # 0203까지만 적용한 스키마에서 본다 — 뒤 연번(0211)이 두 뷰에 열을 더해 고쳐 쓰면, 그 위에 0203을 다시
        # 적용하는 일은 PG가 뷰 열을 빼지 못해 거절한다(운영 적용기는 연번마다 한 번만 적용한다).
        reset_and_apply(cur, through=_FACT_LIST_MIGRATION)
        before = snapshot(cur)
        cur.execute((_MIGRATIONS / _FACT_LIST_MIGRATION).read_text(encoding="utf-8"))
        after = snapshot(cur)

    assert len(before) == 6 + 2  # 뷰 여섯 + 곁표 기본 키·새 색인
    assert after == before
