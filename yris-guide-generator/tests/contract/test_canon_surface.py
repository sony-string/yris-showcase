"""정본 신호 계약 표면 — 관측이 저장을 지나 어드민이 읽는 자리까지 닿는가(0105).

현지화 정본 규율은 관측 4종을 내고도 그것을 적을 자리가 없었다(산출 자리에서 소멸). 사유 표에
종류를 더해 관측을 앉히고 그 위에 읽기 표면을 얹었다. 여기 테스트는 ① DDL이 계약 속성(추가형·
비차단·닫힌 어휘)을 지키는가 ② 표면이 관측 있는 뷰만 싣는가 ③ 등재 모순이 등재 표면의 검수 표시를
켜는가 ④ PG 어댑터가 결정적 기판과 같은 의미론인가를 본다.
"""

from __future__ import annotations

import os
import pathlib
import re

import pytest
from contracts.store import ViewKey
from pipeline.materialize.models import ViewKey as MaterializeViewKey
from pipeline.materialize.review_reason import (
    CANON_MISS,
    CANON_REGISTRY_CONFLICT,
    REASON_CANON,
    CanonSignals,
    InMemoryViewReviewReasonSink,
    canon_reason,
)

from tests.support.publish_fixtures import glossary_row, make_contract_store, view_row

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_SURFACE = (_MIGRATIONS / "0105_publish_canon_signal_exposure.sql").read_text(encoding="utf-8")
_SURFACE_FLAT = re.sub(r"\s+", " ", _SURFACE)
# 등재 표면은 0114가 정의처다(0105의 큐 술어가 그 뷰의 검수 표시 열로 옮겨 갔다).
_GLOSSARY = (_MIGRATIONS / "0114_publish_contract_glossary_surface.sql").read_text(encoding="utf-8")
_GLOSSARY_FLAT = re.sub(r"\s+", " ", _GLOSSARY)

_ANIME = 42
_KEY = ViewKey(_ANIME, 5, "ko", "clue-board")
_CONFLICT = ("쉘즈 타운 해군 기지에서의 충돌", "셸즈 타운 해군 기지에서의 충돌")


def _sink_with(*reasons_by_key) -> InMemoryViewReviewReasonSink:
    sink = InMemoryViewReviewReasonSink()
    for key, signals in reasons_by_key:
        reason = canon_reason(MaterializeViewKey(*key), signals)
        sink.record_reasons(MaterializeViewKey(*key), [] if reason is None else [reason])
    return sink


# ── DDL 정적 단정(DSN 없이도 지켜져야 하는 속성) ──────────────────────
def test_the_reason_vocabulary_grows_instead_of_being_replaced() -> None:
    """추가형 — 기존 세 종류가 그대로 남아야 옛 사유 행이 제약에 걸려 죽지 않는다.

    종류 어휘의 정본은 코드(`review_reason`)이고 DDL CHECK는 이중 방어다 — 둘이 갈리면 적재가
    제약에 막히거나 어휘 밖 종류가 조용히 들어온다.
    """
    assert (
        "CHECK (reason_kind IN ('harness', 'forward_bleed', 'isolation', 'canon'))" in _SURFACE_FLAT
    )
    assert f"'{REASON_CANON}'" in _SURFACE_FLAT
    assert f"WHERE r.reason_kind = '{REASON_CANON}'" in _SURFACE_FLAT


def test_the_canon_surface_carries_no_gating_column() -> None:
    """참고(비차단) — 관측 표면에 게시 상태 머신·해소 상태가 붙으면 판정 권위가 둘이 된다."""
    queue = _SURFACE_FLAT[_SURFACE_FLAT.index("CREATE OR REPLACE VIEW contract.v_canon_review_queue") :]
    queue = queue[: queue.index(";")]
    for column in ("approved", "published", "resolved", "confirmed", "gate1", "gate2"):
        assert column not in queue


def test_the_canon_queue_carries_only_the_views_that_were_observed() -> None:
    """정본대로 나간 뷰까지 실으면 큐가 '번역된 뷰 목록'이 돼 관측이 묻힌다."""
    assert "WHERE r.reason_kind = 'canon'" in _SURFACE_FLAT


def test_the_glossary_surface_flags_conflicting_rows_regardless_of_provenance() -> None:
    """사람이 등재한 표기도 모순을 만든다 — 자동 산출만 트리거로 두면 그 행에 표시가 안 켜진다.

    검수 표시의 정의처는 등재 표면(0114)이다 — 0105가 큐 술어로 쓰던 두 갈래가 그 열로 옮겨 갔다.
    """
    assert "OR cc.converged IS NOT NULL" in _GLOSSARY_FLAT
    assert "ge.provenance = 'llm-generated'" in _GLOSSARY_FLAT  # 종전 트리거는 그대로 남는다.
    assert "AS needs_review" in _GLOSSARY_FLAT


def test_the_admin_role_gets_read_access_to_the_new_surface() -> None:
    assert "GRANT SELECT ON contract.v_canon_review_queue TO yris_admin_api" in _SURFACE_FLAT


# ── 결정적 기판(인메모리 계약 스토어) ────────────────────────────────
def test_the_canon_queue_reports_the_axes_of_an_observed_view() -> None:
    sink = _sink_with(
        (
            (_ANIME, 5, "ko", "clue-board"),
            CanonSignals(
                misses=(("Gomu Gomu no Pistol", "고무고무 피스톨"),),
                style_endings=("습니다",),
            ),
        )
    )
    store, _ = make_contract_store(reason_source=sink)
    store.put_view(view_row(anime_id=_ANIME, boundary_n=5, block_type="clue-board"))

    rows = store.canon_review_queue(_ANIME)
    assert len(rows) == 1
    assert rows[0].canon_reason_code == CANON_MISS
    assert rows[0].canon_misses == [
        {"surface_en": "Gomu Gomu no Pistol", "canon": "고무고무 피스톨"}
    ]
    assert rows[0].canon_style_endings == ["습니다"]
    assert rows[0].status == "draft"  # 같은 관측이라도 게시된 뷰와 draft 뷰는 급한 정도가 다르다.


def test_a_view_without_observations_is_absent_from_the_canon_queue() -> None:
    store, _ = make_contract_store(reason_source=_sink_with())
    store.put_view(view_row(anime_id=_ANIME, boundary_n=5, block_type="clue-board"))
    assert store.canon_review_queue(_ANIME) == []


def test_an_unwired_reason_source_yields_an_empty_canon_queue() -> None:
    """미배선은 관측 0건과 같은 모양이다 — 없는 관측을 지어내지 않는다."""
    store, _ = make_contract_store()
    store.put_view(view_row(anime_id=_ANIME, boundary_n=5, block_type="clue-board"))
    assert store.canon_review_queue(_ANIME) == []


def test_the_registry_conflict_lands_on_the_glossary_row_that_must_be_fixed() -> None:
    """프로즈는 치환 패스가 수렴시키지만 등재 행은 남는다 — 고칠 자리가 등재 표면이다."""
    sink = _sink_with(
        ((_ANIME, 5, "ko", "clue-board"), CanonSignals(conflicts=(_CONFLICT,)))
    )
    store, _ = make_contract_store(reason_source=sink)
    store.put_view(view_row(anime_id=_ANIME, boundary_n=5, block_type="clue-board"))
    store.put_glossary(
        glossary_row(
            entity_id="42:battle:skirmish",
            surface_en="Skirmish at Shells Town",
            display_ko=_CONFLICT[0],
            provenance="exact-match",  # 사람이 등재한 표기 — 종전 모수 밖이었다.
            match_stage="manual-dict",
        )
    )

    rows = store.glossary_entries(_ANIME)
    assert [(r.display_ko, r.canon_conflict, r.needs_review) for r in rows] == [
        (_CONFLICT[0], _CONFLICT[1], True)  # 사람이 등재한 표기라도 모순이 있으면 봐야 한다.
    ]


def test_a_glossary_row_without_a_conflict_keeps_an_empty_conflict_column() -> None:
    """종전 행의 의미는 불변이다 — 새 열은 관측이 있을 때만 값을 갖는다."""
    sink = _sink_with(((_ANIME, 5, "ko", "clue-board"), CanonSignals(conflicts=(_CONFLICT,))))
    store, _ = make_contract_store(reason_source=sink)
    store.put_view(view_row(anime_id=_ANIME, boundary_n=5, block_type="clue-board"))
    store.put_glossary(glossary_row())  # llm-generated — 종전 트리거로 큐에 있던 행.

    rows = store.glossary_entries(_ANIME)
    assert [(r.entity_id, r.canon_conflict) for r in rows] == [("jjk:gojo", None)]


# ── 라이브 적합성(`-m pg`) ───────────────────────────────────────────
_DSN = os.environ.get("YRIS_TEST_PG_DSN")


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    from tests.support.pg_fixtures import DROP_TABLES, MIGRATION_FILES

    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        cur.execute("DROP SCHEMA IF EXISTS contract CASCADE;")
        cur.execute(f"DROP TABLE IF EXISTS {', '.join(DROP_TABLES)} CASCADE;")
        for name in MIGRATION_FILES:
            cur.execute((_MIGRATIONS / name).read_text(encoding="utf-8"))
    yield conn
    conn.close()


def _seed_canon(cur, *, detail: str, boundary_n: int = 5, code: str = CANON_MISS) -> None:
    cur.execute(
        "INSERT INTO materialized_view(anime_id, boundary_n, lang, block_type, status, input_hash)"
        " VALUES (%s, %s, 'ko', 'clue-board', 'draft', %s);",
        (_ANIME, boundary_n, f"h{boundary_n}"),
    )
    # 판 번호는 방금 넣은 뷰 행의 판(첫 판 = 1)이다 — 사유는 그 판을 설명할 때만 표면에 실린다.
    cur.execute(
        "INSERT INTO view_review_reason(anime_id, boundary_n, lang, block_type, reason_kind,"
        " reason_code, detail, view_version)"
        " VALUES (%s, %s, 'ko', 'clue-board', 'canon', %s, %s::jsonb, 1);",
        (_ANIME, boundary_n, code, detail),
    )


@pytest.mark.pg
def test_sql_canon_queue_carries_every_axis_of_the_recorded_observation(pg_conn) -> None:
    detail = (
        '{"misses":[{"surface_en":"Gomu Gomu no Pistol","canon":"고무고무 피스톨"}],'
        '"ambiguous":["헤르메포"],"style_endings":["습니다"],'
        '"conflicts":[{"canon":"쉘즈 타운","converged":"셸즈 타운"}],'
        '"lines":["미수렴 Gomu Gomu no Pistol → 고무고무 피스톨"]}'
    )
    with pg_conn.cursor() as cur:
        _seed_canon(cur, detail=detail)
        cur.execute(
            "SELECT status, canon_reason_code, canon_misses, canon_ambiguous, canon_style_endings,"
            " canon_conflicts, canon_lines FROM contract.v_canon_review_queue WHERE anime_id = %s;",
            (_ANIME,),
        )
        row = cur.fetchone()
    assert row[:2] == ("draft", CANON_MISS)
    assert row[2] == [{"surface_en": "Gomu Gomu no Pistol", "canon": "고무고무 피스톨"}]
    assert (row[3], row[4]) == (["헤르메포"], ["습니다"])
    assert row[5] == [{"canon": "쉘즈 타운", "converged": "셸즈 타운"}]
    assert row[6] == ["미수렴 Gomu Gomu no Pistol → 고무고무 피스톨"]


@pytest.mark.pg
def test_sql_canon_queue_skips_the_other_reason_kinds(pg_conn) -> None:
    """사유 표는 종류가 섞여 있다 — 정본 표면이 하네스·격리 사유까지 실으면 모수가 거짓말을 한다."""
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO materialized_view(anime_id, boundary_n, lang, block_type, status,"
            " input_hash) VALUES (%s, 1, 'ko', 'clue-board', 'draft', 'h1');",
            (_ANIME,),
        )
        # 판 번호는 활성 판 그대로다 — 이 행이 빠지는 이유가 종류 필터임을 분명히 한다(신선도 아님).
        cur.execute(
            "INSERT INTO view_review_reason(anime_id, boundary_n, lang, block_type, reason_kind,"
            " reason_code, detail, view_version) VALUES (%s, 1, 'ko', 'clue-board', 'harness',"
            " 'repaired', '{}'::jsonb, 1);",
            (_ANIME,),
        )
        cur.execute("SELECT count(*) FROM contract.v_canon_review_queue WHERE anime_id = %s;", (_ANIME,))
        assert cur.fetchone()[0] == 0


@pytest.mark.pg
def test_sql_glossary_surface_flags_a_conflicting_row_and_names_the_converged_form(pg_conn) -> None:
    """모순이 관측된 행은 유래 불문 검수 표시가 켜진다(사람 등재도 포함) + 수렴본이 함께 읽힌다."""
    detail = (
        '{"misses":[],"ambiguous":[],"style_endings":[],'
        '"conflicts":[{"canon":"쉘즈 타운 해군 기지에서의 충돌",'
        '"converged":"셸즈 타운 해군 기지에서의 충돌"}],"lines":[]}'
    )
    with pg_conn.cursor() as cur:
        _seed_canon(cur, detail=detail, code=CANON_REGISTRY_CONFLICT)
        cur.execute(
            "INSERT INTO glossary_entry(anime_id, entity_id, surface_en, display_ko, is_person,"
            " provenance, match_stage, exposure_count) VALUES"
            " (%s, '42:battle:skirmish', 'Skirmish at Shells Town', '쉘즈 타운 해군 기지에서의 충돌',"
            " false, 'exact-match', 'manual-dict', 4),"
            " (%s, '42:term:shellstown', 'Shells Town', '셸즈 타운', false, 'exact-match',"
            " 'exact-key', 9);",
            (_ANIME, _ANIME),
        )
        cur.execute(
            "SELECT entity_id, canon_conflict, needs_review FROM contract.v_glossary"
            " WHERE anime_id = %s ORDER BY entity_id;",
            (_ANIME,),
        )
        rows = cur.fetchall()
    assert rows == [
        ("42:battle:skirmish", "셸즈 타운 해군 기지에서의 충돌", True),
        ("42:term:shellstown", None, False),  # 모순 없는 사람 등재 — 표면엔 남고 표시만 꺼진다.
    ]


@pytest.mark.pg
def test_sql_glossary_surface_keeps_flagging_the_previous_population(pg_conn) -> None:
    """관측이 없어도 자동 산출 행의 검수 표시는 켜진 채다(종전 큐 모수의 이전 자리)."""
    with pg_conn.cursor() as cur:
        cur.execute(
            "INSERT INTO glossary_entry(anime_id, entity_id, surface_en, display_ko, is_person,"
            " provenance, match_stage, exposure_count) VALUES"
            " (%s, '42:character:gojo', 'Gojo Satoru', '고죠 사토루', true, 'llm-generated',"
            " 'llm-judge', 10);",
            (_ANIME,),
        )
        cur.execute(
            "SELECT entity_id, canon_conflict, needs_review FROM contract.v_glossary"
            " WHERE anime_id = %s;",
            (_ANIME,),
        )
        assert cur.fetchall() == [("42:character:gojo", None, True)]


@pytest.mark.pg
def test_sql_canon_queue_round_trips_through_the_production_adapter(pg_conn) -> None:
    """어댑터가 뷰를 그대로 읽는가(raw 재조합 0) — 표면이 있는데 부르는 메서드가 없던 부류의 공백."""
    from contracts.store_pg import PostgresContractStore

    from tests.contract.test_advisory_surface import _db

    detail = (
        '{"misses":[],"ambiguous":["헤르메포","헬메포"],"style_endings":[],'
        '"conflicts":[],"lines":["복수 후보 헤르메포"]}'
    )
    with pg_conn.cursor() as cur:
        _seed_canon(cur, detail=detail, code="canon_ambiguous")
    rows = PostgresContractStore(_db(pg_conn)).canon_review_queue(_ANIME)
    assert len(rows) == 1
    assert (rows[0].boundary_n, rows[0].lang, rows[0].block_type) == (5, "ko", "clue-board")
    assert rows[0].canon_ambiguous == ["헤르메포", "헬메포"]
    assert rows[0].canon_lines == ["복수 후보 헤르메포"]
    assert rows[0].observed_at is not None  # 회귀 가시화 축(언제부터 남아 있는가).


@pytest.mark.pg
def test_sql_reason_table_still_refuses_a_kind_outside_the_vocabulary(pg_conn) -> None:
    """어휘를 넓혔지 열지 않았다 — 종류는 여전히 닫혀 있다."""
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.CheckViolation):
        cur.execute(
            "INSERT INTO view_review_reason(anime_id, boundary_n, lang, block_type, reason_kind,"
            " reason_code, detail) VALUES (%s, 1, 'ko', 'clue-board', 'vibes', 'x', '{}'::jsonb);",
            (_ANIME,),
        )
