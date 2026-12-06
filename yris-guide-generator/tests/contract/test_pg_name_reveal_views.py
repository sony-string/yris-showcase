"""`-m pg` 공개 회차 계약 뷰 — 이름 줄·변경 기록·붙듦·다시 만들어질 뷰 합치기·검수 큐 두 열·권한·재적용.

대상: `contract.v_name_reveal`·`v_name_reveal_change`·`v_name_reveal_hold`(0211 신설)와 0211이 고쳐 쓴
`v_view_rebuild_pending`(끝에 `origin`)·`v_review_queue`(두 열의 원천만 두 기록으로). 원천 행은 superuser로
넣고 권한 시험만 운영과 같은 이름의 role로 본다(`tests/support/recall_views.py`). YRIS_TEST_PG_DSN
미설정 시 skip.
"""

from __future__ import annotations

import os
import pathlib
import uuid
from datetime import UTC, datetime, timedelta

import pytest

from tests.contract.test_pg_fact_list_views import _fact, _version
from tests.contract.test_pg_name_reveal import A, _call, _gloss, _policy, _row, _view
from tests.support.recall_views import reset_and_apply

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
_ROLES = ("admin_api", "chatbot_api", "yris_admin_api")
_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_REVEAL_MIGRATION = "0211_publish_contract_name_reveal.sql"

ZEKE = f"{A}:character:zeke"
ZEKE_MERGED = f"{A}:character:zeke-yeager"
T0 = datetime(2026, 10, 1, tzinfo=UTC)


@pytest.fixture
def cur():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as c:
        reset_and_apply(c, roles=_ROLES)
        yield c
        c.execute("RESET ROLE;")
    conn.close()


def _rows(cur, view: str, where: str = "TRUE", params: tuple = ()) -> list[dict]:
    cur.execute(f"SELECT * FROM contract.{view} WHERE anime_id = %s AND {where}", (A, *params))
    names = [d.name for d in cur.description]
    return [dict(zip(names, row, strict=True)) for row in cur.fetchall()]


def _by_key(cur) -> dict[str, dict]:
    return {row["name_key"]: row for row in _rows(cur, "v_name_reveal")}


def _change(cur, key: str, kind: str, *, before=None, after=None, before_basis=None, after_basis=None,
            added=(), actor="kim", reason="오공개", at: datetime = T0) -> None:
    cur.execute(
        "INSERT INTO name_reveal_change (anime_id, name_key, group_key, change_kind, before_reveal_start,"
        " after_reveal_start, before_basis, after_basis, added_surfaces, actor_name, reason, created_at)"
        " VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s::text[], %s, %s, %s)",
        (A, key, key, kind, before, after, before_basis, after_basis, list(added), actor,
         None if kind == "pin_released" else reason, at),
    )


def _entity(cur, entity_id: str, *, merged_into: str | None = None) -> None:
    cur.execute(
        "INSERT INTO entity (entity_id, anime_id, kind, origin_lane, merged_into)"
        " VALUES (%s, %s, 'character', 'canon', %s)",
        (entity_id, A, merged_into),
    )


def _fact_row(cur, boundary: int, block: str = "timeline", lang: str = "en", at: datetime = T0) -> None:
    cur.execute(
        "INSERT INTO view_rebuild_pending (anime_id, boundary_n, lang, block_type, recorded_job_id,"
        " recorded_at) VALUES (%s, %s, %s, %s, %s, %s)",
        (A, boundary, lang, block, str(uuid.uuid4()), at),
    )


def _reveal_row(cur, boundary: int, name: str, *, hit: bool, block: str = "timeline", lang: str = "en",
                at: datetime = T0) -> None:
    cur.execute(
        "INSERT INTO name_reveal_rebuild_pending (anime_id, boundary_n, lang, block_type, name_key,"
        " direction, baseline_reveal_start, surface_hit, change_id, recorded_at)"
        " VALUES (%s, %s, %s, %s, %s, 'mask', 1, %s, 1, %s)",
        (A, boundary, lang, block, name, hit, at),
    )


# ── 이름 줄 뷰 ───────────────────────────────────────────────────────
def test_the_name_view_lists_person_ability_and_battle_rows_with_their_columns(cur) -> None:
    """인물·능력·전투·단서·설정·집단 지칭이 섞인 작품 — 앞 셋만, 열마다 기대값(고정·마지막 사람·재확인·첫
    등장·반영 대기 — 케이스 49)."""
    _policy(cur, ZEKE, 52, surface="Zeke", source="registry", basis="manual", role="registry")
    _policy(cur, "지크", 52, group=ZEKE, role="roster")
    _policy(cur, "Zolo", 3, source="subtitle", group=None)  # 묶음 키·역할이 채워지기 전 옛 줄
    _policy(cur, f"{A}:ability:coordinate", 90, surface="Coordinate", source="registry")
    _policy(cur, f"{A}:battle:shiganshina", 60, surface="Battle of Shiganshina", source="registry")
    _policy(cur, f"{A}:clue:basement", 50, surface="Basement", source="registry")
    _policy(cur, f"{A}:setting:walls", 1, surface="Walls", source="registry")
    _policy(cur, "병사들", None, masks=False)  # 집단 지칭 — 가리지 않는다
    _gloss(cur, ZEKE, "Zeke", "지크")
    _entity(cur, ZEKE)
    _entity(cur, ZEKE_MERGED, merged_into=ZEKE)
    _version(cur, 7, "timeline", 1, [_fact(ZEKE, {"t": "a"})], anime=A)
    _version(cur, 4, "timeline", 1, [_fact(ZEKE_MERGED, {"t": "b"})], anime=A)  # 병합 원천의 더 이른 등장
    _change(cur, ZEKE, "save", before=60, after=52, before_basis="registry", after_basis="manual",
            actor="kim")
    _change(cur, ZEKE, "pin_released", before=52, after=60, before_basis="manual", after_basis="registry",
            added=("Zeke Yeager",), actor="pipeline", at=T0 + timedelta(minutes=1))
    _change(cur, ZEKE, "save", before=60, after=52, before_basis="registry", after_basis="manual",
            actor="lee", at=T0 + timedelta(minutes=2))
    _change(cur, "지크", "pin_released", before=1, after=52, before_basis="manual", after_basis="subtitle",
            added=("지크 예거",), actor="pipeline")
    _reveal_row(cur, 55, "지크", hit=False)

    rows = _by_key(cur)

    assert set(rows) == {ZEKE, "지크", "Zolo", f"{A}:ability:coordinate", f"{A}:battle:shiganshina"}
    zeke, roster, zolo = rows[ZEKE], rows["지크"], rows["Zolo"]
    assert (zeke["kind"], zeke["group_key"], zeke["name_role"], zeke["display_ko"]) == (
        "person", ZEKE, "registry", "지크"
    )
    assert (zeke["pinned"], zeke["last_human_actor"], zeke["recheck"]) == (True, "lee", False)
    assert zeke["first_appearance_ordinal"] == 4
    assert (roster["group_key"], roster["display_ko"], roster["pinned"], roster["mask_pending"]) == (
        ZEKE, None, False, True
    )
    assert (roster["recheck"], roster["recheck_surfaces"], roster["recheck_released_reveal_start"]) == (
        True, ["지크 예거"], 1
    )
    assert roster["first_appearance_ordinal"] == 4  # 묶음 키가 레지스트리 엔티티다
    assert (zolo["group_key"], zolo["name_role"], zolo["surfaces"], zolo["first_appearance_ordinal"]) == (
        "Zolo", "subtitle", ["Zolo"], None
    )
    assert (zolo["recheck"], zolo["recheck_surfaces"], zolo["last_human_actor"]) == (False, [], None)
    assert rows[f"{A}:ability:coordinate"]["kind"] == "ability"
    assert rows[f"{A}:battle:shiganshina"]["kind"] == "battle"


def test_the_first_appearance_equals_the_glossary_surface_value(cur) -> None:
    """레지스트리 묶음의 첫 등장은 등재 표면(contract.v_glossary)과 같은 값이다(병합 무리 산식)."""
    _policy(cur, ZEKE, 52, surface="Zeke", source="registry")
    _gloss(cur, ZEKE, "Zeke", "지크")
    _entity(cur, ZEKE)
    _entity(cur, ZEKE_MERGED, merged_into=ZEKE)
    _version(cur, 9, "timeline", 1, [_fact(ZEKE_MERGED, {"t": "b"})], anime=A)

    cur.execute(
        "SELECT first_appearance_ordinal FROM contract.v_glossary WHERE anime_id = %s AND entity_id = %s",
        (A, ZEKE),
    )
    (glossary_value,) = cur.fetchone()

    assert _by_key(cur)[ZEKE]["first_appearance_ordinal"] == glossary_value == 9


def test_the_masked_count_counts_active_versions_with_tokens_per_row_spelling(cur) -> None:
    """한 판이 「Zeke」·「Zeke Yeager」를 둘 다 가렸다 — 줄마다 1(묶음 합 2). 토큰 0인 판·비활성 판은 안 센다.
    레지스트리 줄은 글로서리 한국어 표기 가림도 세고, 두 언어를 다 센다(케이스 50)."""
    _policy(cur, "Zeke", 60, group="zeke")
    _policy(cur, "Zeke Yeager", 60, group="zeke")
    _policy(cur, ZEKE, 60, surface="Zeke Freedom", source="registry", group="zeke")
    _gloss(cur, ZEKE, "Zeke Freedom", "지크")
    _view(cur, 10, tokens=2, masked=("Zeke", "Zeke Yeager"))
    _view(cur, 11, masked=("Zeke",))  # 토큰 없는 판
    _view(cur, 12, tokens=1, masked=("Zeke",))
    _view(cur, 12, tokens=0)  # 새 판이 활성 — 앞 판의 가림 기록은 세지 않는다
    _view(cur, 10, lang="ko", tokens=1, masked=("지크",))

    rows = _by_key(cur)

    assert (rows["Zeke"]["masked_count"], rows["Zeke Yeager"]["masked_count"]) == (1, 1)
    assert rows[ZEKE]["masked_count"] == 1
    assert sum(r["masked_count"] for r in rows.values() if r["group_key"] == "zeke") == 3


def test_the_name_view_never_raises_on_sparse_rows(cur) -> None:
    """원천이 비거나 어긋나도 뷰는 예외를 던지지 않는다 — 기록·글로서리·엔티티 없는 줄도 한 행이다."""
    _policy(cur, f"{A}:character:nobody", None, surface="Nobody", source="registry", basis=None, group=None)

    (row,) = _rows(cur, "v_name_reveal")

    assert (row["masked_count"], row["first_appearance_ordinal"], row["pinned"], row["mask_pending"]) == (
        0, None, False, False
    )


# ── 다시 만들어질 뷰 합치기 ────────────────────────────────────────────
def test_rebuild_pending_merges_fact_and_matching_reveal_rows(cur) -> None:
    """사실 행만 · 공개 회차 일치만 · 둘 다 · 공개 회차 비일치만 — origin fact·reveal·both·행 없음, 검수 큐
    rebuild_pending 참·참·참·거짓, 시각은 이른 쪽(케이스 51)."""
    for n in (1, 2, 3, 4):
        _view(cur, n, status="approved", admin_edited=n == 3)
    _fact_row(cur, 1, at=T0)
    _reveal_row(cur, 2, "Zeke", hit=True, at=T0 + timedelta(minutes=1))
    _reveal_row(cur, 2, "지크", hit=True, at=T0 + timedelta(minutes=3))
    _fact_row(cur, 3, at=T0 + timedelta(minutes=5))
    _reveal_row(cur, 3, "Zeke", hit=True, at=T0 + timedelta(minutes=2))
    _reveal_row(cur, 4, "Zeke", hit=False)

    pending = {r["boundary_n"]: r for r in _rows(cur, "v_view_rebuild_pending")}
    queue = {r["boundary_n"]: r for r in _rows(cur, "v_review_queue")}

    assert {n: r["origin"] for n, r in pending.items()} == {1: "fact", 2: "reveal", 3: "both"}
    assert pending[2]["recorded_at"] == T0 + timedelta(minutes=1)
    assert pending[3]["recorded_at"] == T0 + timedelta(minutes=2)
    assert (pending[3]["view_status"], pending[3]["admin_edited"]) == ("approved", True)
    assert {n: r["rebuild_pending"] for n, r in queue.items()} == {1: True, 2: True, 3: True, 4: False}
    assert queue[3]["rebuild_pending_at"] == T0 + timedelta(minutes=2)
    assert queue[4]["rebuild_pending_at"] is None


def test_the_rebuild_pending_view_keeps_the_0203_columns_and_appends_origin(cur) -> None:
    cur.execute(
        "SELECT column_name FROM information_schema.columns"
        " WHERE table_schema = 'contract' AND table_name = 'v_view_rebuild_pending' ORDER BY ordinal_position"
    )
    assert [r[0] for r in cur.fetchall()] == [
        "anime_id", "boundary_n", "lang", "block_type", "recorded_at", "view_status", "admin_edited",
        "origin",
    ]


def test_a_save_shows_its_matching_views_as_pending_with_the_human_edit_flag(cur) -> None:
    """저장이 쓴 기록 행이 다시 만들어질 뷰에 그대로 보인다 — 사람 수정본 대표면 admin_edited 참(케이스 43의
    표면 쪽)."""
    _policy(cur, "Zeke", 5)
    _view(cur, 6, text="Zeke", admin_edited=True)
    _call(cur, "save", "Zeke", [_row("Zeke", 5, reveal_start=7)])

    (row,) = _rows(cur, "v_view_rebuild_pending")

    assert (row["boundary_n"], row["origin"], row["admin_edited"]) == (6, "reveal", True)


def _hold(cur, boundary: int, version: int, *, at: datetime = T0) -> None:
    """그 경계 기록 행을 사람 확인 대기로 붙든다(잡의 정리가 하는 일 — 대표 판 번호를 남긴다)."""
    cur.execute(
        "UPDATE name_reveal_rebuild_pending SET held_version = %s, held_at = %s"
        " WHERE anime_id = %s AND boundary_n = %s",
        (version, at, A, boundary),
    )


def test_held_rows_leave_the_rebuild_counts_and_the_pending_flag_and_show_on_the_hold_view(cur) -> None:
    """사람 확인 대기로 붙든 행은 반영 대기가 아니다 — 다시 만들어질 뷰·검수 큐 두 열·이름 줄의 반영 대기에서
    빠지고, 붙듦 뷰에 붙든 대표 판·지금 대표 판·사람 수정본 여부·이름 키·변경 번호로 드러난다."""
    _policy(cur, "Zeke", 5)
    _view(cur, 5, status="approved")
    _view(cur, 6, status="published", admin_edited=True)
    _reveal_row(cur, 5, "Zeke", hit=True)
    _reveal_row(cur, 6, "Zeke", hit=True)
    _reveal_row(cur, 6, "지크", hit=True)
    _hold(cur, 6, 1)

    pending = {r["boundary_n"]: r for r in _rows(cur, "v_view_rebuild_pending")}
    queue = {r["boundary_n"]: r["rebuild_pending"] for r in _rows(cur, "v_review_queue")}
    (hold,) = _rows(cur, "v_name_reveal_hold")

    assert set(pending) == {5}
    assert queue == {5: True, 6: False}
    assert _by_key(cur)["Zeke"]["mask_pending"] is True  # 경계 5 행은 반영 대기
    assert (hold["boundary_n"], hold["lang"], hold["block_type"]) == (6, "en", "timeline")
    assert (hold["held_version"], hold["active_version"], hold["admin_edited"]) == (1, 1, True)
    assert (hold["name_keys"], hold["change_ids"], hold["held_at"]) == (["Zeke", "지크"], [1, 1], T0)

    cur.execute("DELETE FROM name_reveal_rebuild_pending WHERE anime_id = %s AND boundary_n = 5", (A,))

    assert _by_key(cur)["Zeke"]["mask_pending"] is False
    assert _rows(cur, "v_view_rebuild_pending") == []


def test_the_hold_view_carries_the_current_representative_so_a_moved_pointer_reads_as_stale(cur) -> None:
    """붙든 뒤 어드민이 다른 판을 대표로 골랐다 — 붙듦 뷰의 지금 대표 판이 붙든 판과 달라 소비자가 거른다."""
    _view(cur, 6, admin_edited=True)
    _view(cur, 6)
    cur.execute(
        "UPDATE materialized_view_active SET active_version = 1 WHERE anime_id = %s AND boundary_n = 6", (A,)
    )
    _reveal_row(cur, 6, "Zeke", hit=True)
    _hold(cur, 6, 1)
    cur.execute(
        "UPDATE materialized_view_active SET active_version = 2 WHERE anime_id = %s AND boundary_n = 6", (A,)
    )

    (hold,) = _rows(cur, "v_name_reveal_hold")

    assert (hold["held_version"], hold["active_version"], hold["admin_edited"]) == (1, 2, False)


def test_a_save_reopens_a_held_row_of_the_same_view_and_name(cur) -> None:
    """같은 (뷰, 이름)에 새 저장이 오면 업서트가 붙듦을 풀어 다시 반영 대기로 둔다."""
    _policy(cur, "Zeke", 5)
    _view(cur, 6, text="Zeke", admin_edited=True)
    _call(cur, "save", "Zeke", [_row("Zeke", 5, reveal_start=7)])
    _hold(cur, 6, 1)
    assert _rows(cur, "v_view_rebuild_pending") == []

    _call(cur, "save", "Zeke", [_row("Zeke", 7, "manual", reveal_start=8)])

    cur.execute(
        "SELECT held_version, held_at, surface_hit FROM name_reveal_rebuild_pending WHERE anime_id = %s", (A,)
    )
    assert cur.fetchall() == [(None, None, True)]
    assert [r["boundary_n"] for r in _rows(cur, "v_view_rebuild_pending")] == [6]
    assert _rows(cur, "v_name_reveal_hold") == []


def test_held_version_and_held_at_stand_or_fall_together(cur) -> None:
    psycopg = pytest.importorskip("psycopg")
    _reveal_row(cur, 6, "Zeke", hit=True)
    with pytest.raises(psycopg.errors.CheckViolation):
        cur.execute("UPDATE name_reveal_rebuild_pending SET held_version = 1 WHERE anime_id = %s", (A,))


# ── 변경 기록 뷰 ─────────────────────────────────────────────────────
def test_the_change_view_lists_every_change_and_keeps_those_of_a_deleted_row(cur) -> None:
    """저장·되돌리기·고정 풀림이 각 행, 정책 줄을 지워도 기록은 남고 대표 표면은 NULL(케이스 52)."""
    _policy(cur, "Zeke", 5)
    _policy(cur, f"{A}:ability:coordinate", 90, surface="Coordinate", source="registry")
    _view(cur, 6, tokens=1)
    _call(cur, "save", "Zeke", [_row("Zeke", 5, reveal_start=7)], actor="kim")
    _call(cur, "revert", "Zeke", [_row("Zeke", 7, "manual", revert=True)], actor="lee")
    _change(cur, f"{A}:ability:coordinate", "pin_released", before=1, after=90, before_basis="manual",
            after_basis="registry", added=("Coordinate Power",), actor="pipeline")

    rows = sorted(_rows(cur, "v_name_reveal_change"), key=lambda r: r["change_id"])
    assert [(r["name_key"], r["change_kind"], r["kind"], r["surface"], r["actor_name"]) for r in rows] == [
        ("Zeke", "save", "person", "Zeke", "kim"),
        ("Zeke", "revert", "person", "Zeke", "lee"),
        (f"{A}:ability:coordinate", "pin_released", "ability", "Coordinate", "pipeline"),
    ]
    assert rows[2]["added_surfaces"] == ["Coordinate Power"] and rows[2]["reason"] is None

    cur.execute("DELETE FROM name_exposure_policy WHERE anime_id = %s", (A,))

    after = sorted(_rows(cur, "v_name_reveal_change"), key=lambda r: r["change_id"])
    assert [(r["change_kind"], r["kind"], r["surface"]) for r in after] == [
        ("save", "person", None), ("revert", "person", None), ("pin_released", "ability", None),
    ]


# ── 권한·재적용 ──────────────────────────────────────────────────────
@pytest.mark.parametrize("role", ["admin_api", "yris_admin_api"])
def test_the_new_views_are_readable_by_the_admin_accounts(cur, role: str) -> None:
    _policy(cur, "Zeke", 5)
    cur.execute(f"SET ROLE {role}")
    try:
        for view in ("v_name_reveal", "v_name_reveal_change", "v_name_reveal_hold", "v_view_rebuild_pending",
                     "v_review_queue"):
            cur.execute(f"SELECT count(*) FROM contract.{view}")
            cur.fetchone()
    finally:
        cur.execute("RESET ROLE")


@pytest.mark.parametrize("view", ["v_name_reveal", "v_name_reveal_change", "v_name_reveal_hold"])
def test_the_new_views_are_hidden_from_the_chatbot_and_public(cur, view: str) -> None:
    """챗봇 계정·PUBLIC은 새 뷰를 못 읽는다(케이스 53)."""
    cur.execute(
        "SELECT has_table_privilege('chatbot_api', %s, 'SELECT'),"
        " has_table_privilege('public', %s, 'SELECT')",
        (f"contract.{view}", f"contract.{view}"),
    )
    assert cur.fetchone() == (False, False)
    psycopg = pytest.importorskip("psycopg")
    cur.execute("SET ROLE chatbot_api")
    try:
        with pytest.raises(psycopg.errors.InsufficientPrivilege):
            cur.execute(f"SELECT 1 FROM contract.{view} LIMIT 1")
    finally:
        cur.execute("RESET ROLE")


def test_reapplying_the_reveal_migration_changes_nothing(cur) -> None:
    """0211 두 번 적용 — 뷰 정의·권한, 함수 정의·권한이 그대로다(케이스 55)."""
    def snapshot() -> list[tuple]:
        cur.execute(
            "SELECT c.relname, pg_get_viewdef(c.oid), c.relacl::text FROM pg_class c"
            " JOIN pg_namespace n ON n.oid = c.relnamespace"
            " WHERE n.nspname = 'contract' AND c.relname = ANY(%s) ORDER BY c.relname",
            (["v_name_reveal", "v_name_reveal_change", "v_name_reveal_hold", "v_view_rebuild_pending",
              "v_review_queue"],),
        )
        views = cur.fetchall()
        cur.execute(
            "SELECT p.proname, pg_get_functiondef(p.oid), p.proacl::text FROM pg_proc p"
            " WHERE p.proname LIKE '%%name_reveal%%' ORDER BY p.proname"
        )
        return views + cur.fetchall()

    before = snapshot()
    cur.execute((_MIGRATIONS / _REVEAL_MIGRATION).read_text(encoding="utf-8"))
    after = snapshot()

    assert len(before) == 5 + 7  # 뷰 다섯 + 함수 일곱(내부 넷·계약 셋)
    assert after == before


def test_the_group_masked_count_counts_each_view_and_spelling_once_per_group(cur) -> None:
    """로스터 표시명 줄과 레지스트리 줄이 같은 표기(글로서리 한국어 표기)를 나눠 가진다 — 줄별 수의 합은 한
    판 한 표기를 두 번 세지만, 묶음 수는 서로 다른 (판, 표기) 쌍이라 한 번이다. 철회된 표기는 어디서도 세지
    않는다."""
    _policy(cur, ZEKE, 60, surface="Zeke", source="registry", group=ZEKE)
    _policy(cur, "지크", 60, group=ZEKE)
    _gloss(cur, ZEKE, "Zeke", "지크")
    _view(cur, 10, lang="ko", tokens=1, masked=("지크",))
    _view(cur, 11, tokens=1, masked=("Zeke",))

    rows = _by_key(cur)

    assert (rows[ZEKE]["masked_count"], rows["지크"]["masked_count"]) == (2, 1)
    assert rows[ZEKE]["group_masked_count"] == rows["지크"]["group_masked_count"] == 2

    cur.execute(
        "UPDATE glossary_entry SET withdrawn_at = now(), withdrawn_by = 'kim', withdraw_reason = '오표기'"
        " WHERE anime_id = %s AND entity_id = %s",
        (A, ZEKE),
    )
    rows = _by_key(cur)
    zeke = rows[ZEKE]
    assert (zeke["display_ko"], zeke["masked_count"], zeke["group_masked_count"]) == (None, 1, 2)


def test_the_group_index_covers_the_group_key_expression(cur) -> None:
    """묶음 조건은 전부 「묶음 키가 비면 이름 키」라 색인도 그 식이다."""
    cur.execute("SELECT indexdef FROM pg_indexes WHERE indexname = 'name_exposure_policy_group_idx'")
    (definition,) = cur.fetchone()
    assert "COALESCE(group_key, name_key)" in definition
