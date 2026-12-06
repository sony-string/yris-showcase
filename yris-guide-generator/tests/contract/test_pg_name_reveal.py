"""`-m pg` 공개 회차 교정 계약 함수 — 미리보기·저장·자동값 되돌리기와 다시 만들 뷰 기록 계산.

대상: `contract.preview_name_reveal`·`save_name_reveal`·`revert_name_reveal`(0211)과 그 아래 대상 뷰 계산
`name_reveal_plan`. 원천 행(정책 줄·글로서리·뷰 판)은 superuser로 넣고, 권한 시험만 운영과 같은 이름의 role로
본다(`tests/support/recall_views.py`). 경계 회차·표기는 진격의 거인 지크(52화 → 60화) 모양을 줄여 쓴다.
YRIS_TEST_PG_DSN 미설정 시 skip.
"""

from __future__ import annotations

import json
import os

import pytest

from tests.support.recall_views import reset_and_apply

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
_ROLES = ("admin_api", "chatbot_api", "yris_admin_api")

A = 940001
ZEKE = "aot:character:zeke"
_OWN = object()


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        reset_and_apply(cur, roles=_ROLES)
    yield conn
    with conn.cursor() as cur:
        cur.execute("RESET ROLE;")
    conn.close()


@pytest.fixture
def cur(pg_conn):
    with pg_conn.cursor() as c:
        yield c


def _errors():
    return pytest.importorskip("psycopg").errors


# ── 적재 도우미 ─────────────────────────────────────────────────────
def _policy(
    cur, key: str, reveal: int | None, *, surface: str | None = None, surfaces=None, source: str = "roster",
    masks: bool = True, basis: str | None = "subtitle", group=_OWN, role: str | None = None,
) -> None:
    """정책 줄 한 행 — 묶음 키를 주지 않으면 자기 이름 키다(`group=None`이면 배포 전 옛 줄)."""
    surface = surface or key
    cur.execute(
        "INSERT INTO name_exposure_policy (anime_id, name_key, surface, reveal_start, source, surfaces,"
        " masks_surfaces, reveal_basis, group_key, name_role)"
        " VALUES (%s, %s, %s, %s, %s, %s::text[], %s, %s, %s, %s)",
        (A, key, surface, reveal, source, list(surfaces if surfaces is not None else (surface,)), masks,
         basis, key if group is _OWN else group, role),
    )


def _gloss(cur, entity_id: str, surface_en: str, display_ko: str) -> None:
    cur.execute(
        "INSERT INTO glossary_entry (anime_id, entity_id, surface_en, display_ko, is_person, provenance,"
        " match_stage) VALUES (%s, %s, %s, %s, true, 'exact-match', 'exact-key')",
        (A, entity_id, surface_en, display_ko),
    )


def _view(
    cur, boundary: int, *, lang: str = "en", block: str = "timeline", text: str = "", tokens: int = 0,
    masked=(), status: str = "draft", admin_edited: bool = False,
) -> None:
    """뷰 한 판 — 판 번호·활성 포인터는 표의 트리거가 진다(0109)."""
    cur.execute(
        "INSERT INTO materialized_view (anime_id, boundary_n, lang, block_type, status, input_hash, payload,"
        " mask_token_count, masked_surfaces, admin_edited)"
        " VALUES (%s, %s, %s, %s, %s, 'h', %s::jsonb, %s, %s::text[], %s)",
        (A, boundary, lang, block, status, json.dumps({"items": [{"text": text}]}, ensure_ascii=False),
         tokens, list(masked), admin_edited),
    )


def _row(key: str, seen_reveal: int | None, seen_basis: str | None = "subtitle", **change) -> dict:
    """요청 원소 — `reveal_start=`를 주면 바꿀 줄(None = 끝까지 가림), `revert=True`면 되돌릴 줄."""
    return {"name_key": key, "seen": {"reveal_start": seen_reveal, "basis": seen_basis}, **change}


def _call(
    cur, fn: str, group: str, rows: list[dict], *, actor: str | None = "kim", reason: str | None = "오공개"
):
    payload = json.dumps(rows, ensure_ascii=False)
    if fn == "preview":
        cur.execute("SELECT contract.preview_name_reveal(%s, %s, %s::jsonb)", (A, group, payload))
    else:
        cur.execute(
            f"SELECT contract.{fn}_name_reveal(%s, %s, %s::jsonb, %s, %s)", (A, group, payload, actor, reason)
        )
    return cur.fetchone()[0]


def _state(cur, key: str) -> tuple:
    cur.execute(
        "SELECT reveal_start, reveal_basis FROM name_exposure_policy WHERE anime_id = %s AND name_key = %s",
        (A, key),
    )
    return cur.fetchone()


def _pending(cur) -> dict[tuple, tuple]:
    """기록표 — (경계, 언어, 이름 키) → (방향, 기준값, 글자 일치)."""
    cur.execute(
        "SELECT boundary_n, lang, name_key, direction, baseline_reveal_start, surface_hit"
        " FROM name_reveal_rebuild_pending WHERE anime_id = %s",
        (A,),
    )
    return {(n, lang, key): (d, b, hit) for n, lang, key, d, b, hit in cur.fetchall()}


def _changes(cur) -> list[dict]:
    cur.execute(
        "SELECT change_id, name_key, group_key, change_kind, before_reveal_start, after_reveal_start,"
        " before_basis, after_basis, actor_name, reason FROM name_reveal_change WHERE anime_id = %s"
        " ORDER BY change_id",
        (A,),
    )
    names = [d.name for d in cur.description]
    return [dict(zip(names, row, strict=True)) for row in cur.fetchall()]


def _snapshot(cur) -> tuple:
    cur.execute(
        "SELECT name_key, reveal_start, reveal_basis, updated_at FROM name_exposure_policy"
        " WHERE anime_id = %s ORDER BY name_key",
        (A,),
    )
    return cur.fetchall(), _changes(cur), _pending(cur)


def _result_view(n: int, lang: str, direction: str, *, status: str = "draft", edited: bool = False) -> dict:
    return {"boundary_n": n, "lang": lang, "block_type": "timeline", "view_status": status,
            "admin_edited": edited, "direction": direction}


def _result_row(key: str, before, after, direction: str, range_from, range_to) -> dict:
    return {"name_key": key, "before": before, "after": after, "direction": direction,
            "range_from": range_from, "range_to": range_to}


def _zeke(cur, reveal: int | None = 52, *, basis: str | None = "registry", surfaces=("Zeke",)) -> None:
    """레지스트리 인물 지크 — 영어 표면만 가진 줄, 한국어 표기는 글로서리가 준다."""
    _policy(cur, ZEKE, reveal, surface="Zeke", surfaces=surfaces, source="registry", basis=basis)
    _gloss(cur, ZEKE, "Zeke", "지크")


# ── 저장 — 줄 값·변경 기록·다시 만들 뷰 기록 ─────────────────────────────
def test_save_moves_both_spellings_and_records_unmask_rows_only_where_a_mask_lifts(cur) -> None:
    """나미·Nami 5화 → 3화 — 두 줄 3·manual, 기록 2, 3~4화 가운데 토큰이 있거나 가림 기록이 겹치는 판만 행,
    결과 뷰는 일치 행의 뷰(케이스 9)."""
    _policy(cur, "나미", 5, group="nami")
    _policy(cur, "Nami", 5, source="subtitle", group="nami")
    specials = {(3, "en"): {"tokens": 2, "masked": ("Nami",)}, (3, "ko"): {"tokens": 1},
                (4, "ko"): {"masked": ("나미",)}}
    for n in range(1, 7):
        for lang in ("en", "ko"):
            _view(cur, n, lang=lang, **specials.get((n, lang), {}))

    result = _call(cur, "save", "nami", [_row("Nami", 5, reveal_start=3), _row("나미", 5, reveal_start=3)])

    assert (_state(cur, "Nami"), _state(cur, "나미")) == ((3, "manual"), (3, "manual"))
    changes = _changes(cur)
    columns = ("name_key", "group_key", "change_kind", "before_reveal_start", "after_reveal_start",
               "before_basis", "after_basis", "actor_name")
    assert [tuple(c[k] for k in columns) for c in changes] == [
        ("Nami", "nami", "save", 5, 3, "subtitle", "manual", "kim"),
        ("나미", "nami", "save", 5, 3, "subtitle", "manual", "kim"),
    ]
    assert _pending(cur) == {
        (3, "en", "Nami"): ("unmask", 5, True),
        (3, "en", "나미"): ("unmask", 5, False),
        (3, "ko", "Nami"): ("unmask", 5, False),
        (3, "ko", "나미"): ("unmask", 5, False),
        (4, "ko", "나미"): ("unmask", 5, True),
    }
    assert result == {
        "rows": [
            _result_row("Nami", 5, 3, "unmask", 3, 4),
            _result_row("나미", 5, 3, "unmask", 3, 4),
        ],
        "views": [_result_view(3, "en", "unmask"), _result_view(4, "ko", "unmask")],
        "change_ids": [c["change_id"] for c in changes],
    }


def test_save_gives_each_spelling_its_own_value_and_its_own_rows(cur) -> None:
    """네 줄 가운데 셋은 1화·하나는 2화 — 줄마다 그 값, 줄마다 행(케이스 10)."""
    keys = ("Roronoa Zoro", "Zoro", "롤로노아 조로", "조로")
    for key in keys:
        _policy(cur, key, 5, group="zoro")
    for n in range(1, 6):
        _view(cur, n, tokens=1)

    _call(cur, "save", "zoro", [_row(k, 5, reveal_start=2 if k == "Zoro" else 1) for k in keys])

    assert {k: _state(cur, k) for k in keys} == {
        "Roronoa Zoro": (1, "manual"), "Zoro": (2, "manual"),
        "롤로노아 조로": (1, "manual"), "조로": (1, "manual"),
    }
    pending = _pending(cur)
    assert {k: sorted(n for n, _lang, name in pending if name == k) for k in keys} == {
        "Roronoa Zoro": [1, 2, 3, 4], "Zoro": [2, 3, 4], "롤로노아 조로": [1, 2, 3, 4], "조로": [1, 2, 3, 4],
    }
    assert [c["after_reveal_start"] for c in _changes(cur)] == [1, 2, 1, 1]


def test_saving_the_current_value_pins_it_without_rebuild_rows(cur) -> None:
    """지금 값 그대로 저장 — 근거 manual, 기록 before = after, 기록표 행 없음(케이스 11)."""
    _policy(cur, "Zolo", 5, source="subtitle")
    for n in range(1, 7):
        _view(cur, n, tokens=1)

    result = _call(cur, "save", "Zolo", [_row("Zolo", 5, reveal_start=5)])

    assert _state(cur, "Zolo") == (5, "manual")
    (change,) = _changes(cur)
    assert (change["before_reveal_start"], change["after_reveal_start"]) == (5, 5)
    assert (change["before_basis"], change["after_basis"]) == ("subtitle", "manual")
    assert _pending(cur) == {}
    assert result["rows"] == [_result_row("Zolo", 5, 5, "none", None, None)]
    assert result["views"] == []


def test_masking_to_the_end_records_every_view_from_the_old_reveal_to_the_last_boundary(cur) -> None:
    """5화 → 끝까지 가림 — mask 구간 5~마지막 경계, 구간 판 전부 두 언어 행(케이스 12)."""
    _policy(cur, "Zeke", 5)
    for n in range(1, 8):
        for lang in ("en", "ko"):
            _view(cur, n, lang=lang)

    result = _call(cur, "save", "Zeke", [_row("Zeke", 5, reveal_start=None)])

    assert _state(cur, "Zeke") == (None, "manual")
    assert _pending(cur) == {
        (n, lang, "Zeke"): ("mask", 5, False) for n in range(5, 8) for lang in ("en", "ko")
    }
    assert result["rows"] == [_result_row("Zeke", 5, None, "mask", 5, 7)]


def test_revealing_from_the_start_records_only_views_with_a_mask_to_lift(cur) -> None:
    """끝까지 가림 → 1화 — unmask 구간 1~마지막 경계, 토큰이 있거나 가림 기록이 겹치는 판만(케이스 13)."""
    _policy(cur, "Zeke", None, basis=None)
    _view(cur, 1)
    _view(cur, 2, tokens=1)
    _view(cur, 3, masked=("Zeke",))
    _view(cur, 4)

    result = _call(cur, "save", "Zeke", [_row("Zeke", None, None, reveal_start=1)])

    assert _pending(cur) == {
        (2, "en", "Zeke"): ("unmask", None, False), (3, "en", "Zeke"): ("unmask", None, True)
    }
    assert result["rows"] == [_result_row("Zeke", None, 1, "unmask", 1, 4)]
    assert result["views"] == [_result_view(3, "en", "unmask")]


# ── 충돌·거절 ─────────────────────────────────────────────────────────
def test_a_save_on_stale_values_is_a_conflict_until_reopened_on_the_latest(cur) -> None:
    """A가 연 뒤 B가 저장했다 — A의 저장은 reveal-conflict·쓰기 0, 최신 값으로 다시 열면 성립(케이스 14)."""
    _policy(cur, "Zeke", 5)
    _view(cur, 6, tokens=1)
    _call(cur, "save", "Zeke", [_row("Zeke", 5, reveal_start=7)], actor="B")

    with pytest.raises(_errors().RaiseException, match=r"^reveal-conflict:"):
        _call(cur, "save", "Zeke", [_row("Zeke", 5, reveal_start=3)], actor="A")
    assert _state(cur, "Zeke") == (7, "manual")
    assert [c["actor_name"] for c in _changes(cur)] == ["B"]

    _call(cur, "save", "Zeke", [_row("Zeke", 7, "manual", reveal_start=3)], actor="A")

    assert _state(cur, "Zeke") == (3, "manual")
    assert [c["actor_name"] for c in _changes(cur)] == ["B", "A"]


@pytest.mark.parametrize(
    "job_write",
    ["reveal_start = 6", "reveal_basis = 'link'"],
    ids=["job_moved_the_reveal", "job_changed_the_basis"],
)
def test_a_job_write_after_the_open_is_a_conflict(cur, job_write: str) -> None:
    """연 뒤 잡이 같은 묶음 줄의 값이나 근거를 바꿨다 — reveal-conflict(케이스 15)."""
    _policy(cur, "Zeke", 5, group="zeke")
    _policy(cur, "지크", 5, group="zeke")
    rows = [_row("Zeke", 5, reveal_start=3), _row("지크", 5)]
    cur.execute(
        f"UPDATE name_exposure_policy SET {job_write} WHERE anime_id = %s AND name_key = '지크'", (A,)
    )

    with pytest.raises(_errors().RaiseException, match=r"^reveal-conflict:"):
        _call(cur, "save", "zeke", rows)
    assert _state(cur, "Zeke") == (5, "subtitle")
    assert _changes(cur) == []


@pytest.mark.parametrize(
    "drift",
    [
        "INSERT INTO name_exposure_policy (anime_id, name_key, surface, reveal_start, source, surfaces,"
        " group_key) VALUES (%s, 'Zeke Yeager', 'Zeke Yeager', 5, 'roster', '{Zeke Yeager}', 'zeke')",
        "UPDATE name_exposure_policy SET group_key = 'other' WHERE anime_id = %s AND name_key = '지크'",
        "DELETE FROM name_exposure_policy WHERE anime_id = %s AND name_key = '지크'",
        "UPDATE name_exposure_policy SET masks_surfaces = false WHERE anime_id = %s AND name_key = '지크'",
    ],
    ids=["row_joined", "row_moved_to_another_group", "row_deleted", "row_left_the_targets"],
)
def test_a_changed_row_set_of_the_group_is_a_conflict(cur, drift: str) -> None:
    """연 뒤 묶음에 새 줄이 들어오거나 빠졌다 — reveal-conflict·쓰기 0(케이스 16)."""
    _policy(cur, "Zeke", 5, group="zeke")
    _policy(cur, "지크", 5, group="zeke")
    rows = [_row("Zeke", 5, reveal_start=3), _row("지크", 5)]
    cur.execute(drift, (A,))

    with pytest.raises(_errors().RaiseException, match=r"^reveal-conflict:"):
        _call(cur, "save", "zeke", rows)
    assert _state(cur, "Zeke") == (5, "subtitle")
    assert _changes(cur) == []


@pytest.mark.parametrize("extra", ["Ghost", "Eren"], ids=["unknown_key", "key_of_another_group"])
def test_a_key_outside_the_group_is_a_conflict_not_an_edit_refusal(cur, extra: str) -> None:
    """없는 키·다른 묶음 키를 바꿀 줄로 보냈다 — 줄 집합 경합과 같은 reveal-conflict(케이스 17)."""
    _policy(cur, "Zeke", 5)
    _policy(cur, "Eren", 1)

    with pytest.raises(_errors().RaiseException, match=r"^reveal-conflict:"):
        _call(cur, "save", "Zeke", [_row("Zeke", 5), _row(extra, 1, reveal_start=2)])
    assert (_state(cur, "Zeke"), _state(cur, "Eren")) == ((5, "subtitle"), (1, "subtitle"))


@pytest.mark.parametrize(
    ("key", "source", "masks"),
    [
        ("aot:clue:coordinate", "registry", True),
        ("aot:setting:walls", "registry", True),
        ("진격", "roster", False),
    ],
    ids=["clue_key", "setting_key", "row_that_does_not_mask"],
)
def test_a_row_of_the_group_that_is_not_a_name_target_is_not_editable(
    cur, key: str, source: str, masks: bool
) -> None:
    """단서·설정 레지스트리 키, 가리지 않는 줄 — reveal-not-editable(케이스 17)."""
    _policy(cur, "Zeke", 5, group="zeke")
    _policy(cur, key, 5, source=source, masks=masks, group="zeke")

    with pytest.raises(_errors().RaiseException, match=r"^reveal-not-editable:"):
        _call(cur, "save", "zeke", [_row("Zeke", 5), _row(key, 5, reveal_start=2)])
    assert _state(cur, key) == (5, "subtitle")


@pytest.mark.parametrize(
    ("fn", "rows", "actor", "reason"),
    [
        ("save", [_row("Zeke", 5, reveal_start=3)], "kim", "  "),
        ("save", [_row("Zeke", 5, reveal_start=3)], " ", "오공개"),
        ("save", [_row("Zeke", 5, reveal_start=3)], None, "오공개"),
        ("save", [_row("Zeke", 5, reveal_start=0)], "kim", "오공개"),
        ("save", [_row("Zeke", 5, reveal_start=2.5)], "kim", "오공개"),
        ("save", [_row("Zeke", 5, reveal_start=2**31)], "kim", "오공개"),
        ("save", [_row("Zeke", 2**31, reveal_start=3)], "kim", "오공개"),
        ("save", [_row("Zeke", 5, reveal_start=3), _row("Zeke", 5, reveal_start=4)], "kim", "오공개"),
        ("save", [_row("Zeke", 5)], "kim", "오공개"),
        ("save", [{"name_key": "Zeke", "reveal_start": 3}], "kim", "오공개"),
        ("save", [], "kim", "오공개"),
        ("preview", [_row("Zeke", 5, reveal_start=0)], None, None),
        ("revert", [_row("Zeke", 5, "manual")], "kim", "오공개"),
        ("revert", [_row("Zeke", 5, "manual", revert=True)], "kim", ""),
    ],
    ids=[
        "blank_reason", "blank_actor", "missing_actor", "episode_zero", "fractional_episode",
        "episode_out_of_range", "seen_out_of_range", "same_key_twice",
        "no_row_to_change", "missing_seen", "empty_rows", "preview_episode_zero", "revert_without_a_target",
        "revert_blank_reason",
    ],
)
def test_malformed_requests_are_invalid_and_write_nothing(cur, fn: str, rows, actor, reason) -> None:
    """사유·행위자 빈칸·0화·같은 키 두 번·바꿀 줄 없음 — reveal-invalid·쓰기 0(케이스 18)."""
    _policy(cur, "Zeke", 5, basis="manual" if fn == "revert" else "subtitle")
    before = _snapshot(cur)

    with pytest.raises(_errors().RaiseException, match=r"^reveal-invalid:"):
        _call(cur, fn, "Zeke", rows, actor=actor, reason=reason)
    assert _snapshot(cur) == before


# ── 자동값 되돌리기 ───────────────────────────────────────────────────
def test_revert_clears_only_the_basis_and_keeps_the_value_and_the_rebuild_rows(cur) -> None:
    """manual 줄 되돌리기 — 근거 NULL·값 유지·revert 기록·기록표 불변(케이스 19)."""
    _policy(cur, "Zeke", 5)
    for n in range(4, 9):
        _view(cur, n, tokens=1)
    _call(cur, "save", "Zeke", [_row("Zeke", 5, reveal_start=7)])
    pending = _pending(cur)

    result = _call(
        cur, "revert", "Zeke", [_row("Zeke", 7, "manual", revert=True)], actor="lee", reason="자동값"
    )

    assert _state(cur, "Zeke") == (7, None)
    revert = _changes(cur)[-1]
    assert (revert["change_kind"], revert["before_reveal_start"]) == ("revert", 7)
    assert revert["after_reveal_start"] == 7
    assert (revert["before_basis"], revert["after_basis"], revert["actor_name"]) == ("manual", None, "lee")
    assert _pending(cur) == pending
    assert result == {
        "rows": [_result_row("Zeke", 7, 7, "none", None, None)],
        "views": [],
        "change_ids": [revert["change_id"]],
    }


@pytest.mark.parametrize("basis", ["subtitle", None], ids=["subtitle_basis", "no_basis"])
def test_reverting_a_row_that_is_not_pinned_is_refused(cur, basis) -> None:
    """근거가 manual이 아닌 줄 — reveal-not-pinned(케이스 20)."""
    _policy(cur, "Zeke", 5, basis=basis)

    with pytest.raises(_errors().RaiseException, match=r"^reveal-not-pinned:"):
        _call(cur, "revert", "Zeke", [_row("Zeke", 5, basis, revert=True)])
    assert _changes(cur) == []


# ── 미리보기 ─────────────────────────────────────────────────────────
def test_preview_writes_nothing_and_matches_the_save_of_the_same_input(pg_conn, cur) -> None:
    """미리보기는 표·기록·기록표를 바꾸지 않고, 읽기 전용 트랜잭션에서도 돌고, 같은 입력의 저장 결과와 같다
    (`change_ids` 제외 — 케이스 21)."""
    _zeke(cur)
    for n in range(50, 63):
        _view(cur, n, text="Zeke" if n % 2 == 0 else "", tokens=n % 3)
        _view(cur, n, lang="ko", text="지크" if n % 4 == 0 else "", masked=("지크",) if n == 53 else ())
    rows = [_row(ZEKE, 52, "registry", reveal_start=60)]
    before = _snapshot(cur)

    preview = _call(cur, "preview", ZEKE, rows)
    with pg_conn.transaction():
        cur.execute("SET TRANSACTION READ ONLY")
        read_only = _call(cur, "preview", ZEKE, rows)

    assert _snapshot(cur) == before
    saved = _call(cur, "save", ZEKE, rows)
    assert preview == read_only
    assert preview["change_ids"] == [] and len(saved["change_ids"]) == 1
    assert {**preview, "change_ids": saved["change_ids"]} == saved
    assert preview["views"]


# ── 권한·챗봇 즉시 ───────────────────────────────────────────────────
@pytest.mark.parametrize("role", ["yris_admin_api", "admin_api"])
def test_admin_roles_can_call_the_three_functions(cur, role: str) -> None:
    """어드민 계정(관례명·운영명)은 세 함수를 부른다 — 소유자 권한에서 정책 줄·기록을 쓴다(케이스 22)."""
    _policy(cur, "Zeke", 5)
    _view(cur, 6, tokens=1)
    cur.execute(f"SET ROLE {role}")
    try:
        _call(cur, "preview", "Zeke", [_row("Zeke", 5, reveal_start=3)])
        _call(cur, "save", "Zeke", [_row("Zeke", 5, reveal_start=3)])
        _call(cur, "revert", "Zeke", [_row("Zeke", 3, "manual", revert=True)])
    finally:
        cur.execute("RESET ROLE")

    assert _state(cur, "Zeke") == (3, None)
    assert [c["change_kind"] for c in _changes(cur)] == ["save", "revert"]


@pytest.mark.parametrize("fn", ["preview", "save", "revert"])
def test_the_chatbot_role_cannot_call_the_functions(cur, fn: str) -> None:
    """챗봇 계정은 읽기 전용 — 세 함수 모두 실행 거부(케이스 22)."""
    _policy(cur, "Zeke", 5, basis="manual")
    cur.execute("SET ROLE chatbot_api")
    try:
        with pytest.raises(_errors().InsufficientPrivilege):
            _call(cur, fn, "Zeke", [_row("Zeke", 5, "manual", reveal_start=3, revert=True)])
    finally:
        cur.execute("RESET ROLE")
    assert _changes(cur) == []


@pytest.mark.parametrize(
    "signature",
    [
        "contract.preview_name_reveal(bigint, text, jsonb)",
        "contract.save_name_reveal(bigint, text, jsonb, text, text)",
        "contract.revert_name_reveal(bigint, text, jsonb, text, text)",
        "name_reveal_plan(bigint, text, integer, integer)",
        "name_reveal_rows(bigint, text, jsonb, text, boolean)",
        "name_reveal_row_result(bigint, text, integer, integer)",
        "name_reveal_views(jsonb)",
    ],
    ids=["preview", "save", "revert", "plan", "rows", "row_result", "views"],
)
def test_public_and_the_chatbot_have_no_execute_on_the_reveal_functions(cur, signature: str) -> None:
    """PUBLIC 실행을 거뒀다 — 계약 함수 셋도 내부 함수 넷도 PUBLIC·챗봇 계정에 실행 권한이 없다(케이스 22)."""
    cur.execute(
        "SELECT has_function_privilege('public', %s, 'EXECUTE'), has_function_privilege('chatbot_api', %s,"
        " 'EXECUTE')",
        (signature, signature),
    )
    assert cur.fetchone() == (False, False)


def test_the_chatbot_policy_read_sees_a_saved_reveal_right_after_commit(cur) -> None:
    """저장 커밋 직후 다른 연결에서 챗봇의 글로서리 읽기(정책 줄 공개 회차로 거름)가 새 값을 본다 — 뷰
    재생성을 기다리지 않는다(케이스 23)."""
    psycopg = pytest.importorskip("psycopg")
    _zeke(cur)
    _view(cur, 55, tokens=1)
    chatbot_read = (
        "SELECT g.display_ko FROM glossary_entry g"
        " LEFT JOIN name_exposure_policy p ON p.anime_id = g.anime_id AND p.name_key = g.entity_id"
        " WHERE g.anime_id = %s AND g.display_ko IS NOT NULL"
        " AND (p.reveal_start IS NULL OR p.reveal_start <= %s)"
    )
    with psycopg.connect(_DSN, autocommit=True) as chatbot, chatbot.cursor() as other:
        other.execute(chatbot_read, (A, 55))
        assert other.fetchall() == [("지크",)]

        _call(cur, "save", ZEKE, [_row(ZEKE, 52, "registry", reveal_start=60)])

        other.execute(chatbot_read, (A, 55))
        assert other.fetchall() == []


# ── 대상 뷰 계산 — 늦춤·앞당김·재저장 ───────────────────────────────────
def test_a_later_reveal_records_every_active_view_of_the_range_and_matches_by_text(cur) -> None:
    """지크 52 → 60 — 52~59화 활성 판 전부 두 언어 행, 「Zeke」·「지크」가 나오는 판만 일치, 「지·크」 변형
    판도 행(비일치 — 케이스 24)."""
    _zeke(cur)
    for n in range(50, 63):
        _view(cur, n, text="Zeke appears" if n % 2 == 0 else "nobody")
        _view(cur, n, lang="ko", text="지크 등장" if n % 2 == 0 else ("지·크" if n == 53 else "아무도"))

    result = _call(cur, "save", ZEKE, [_row(ZEKE, 52, "registry", reveal_start=60)])

    hit = {n for n in range(52, 60) if n % 2 == 0}
    assert _pending(cur) == {
        (n, lang, ZEKE): ("mask", 52, n in hit) for n in range(52, 60) for lang in ("en", "ko")
    }
    assert result["views"] == [_result_view(n, lang, "mask") for n in sorted(hit) for lang in ("en", "ko")]


def test_an_earlier_reveal_records_only_views_with_a_mask_and_matches_by_the_mask_record(cur) -> None:
    """지크 60 → 52 — 52~59화 가운데 토큰이 있거나 가림 기록이 겹치는 판만 행(짧은 이름 대체 판 포함), 일치는
    가림 기록 겹침만(케이스 25)."""
    _zeke(cur, 60)
    specials = {
        (52, "en"): {"tokens": 2, "masked": ("Zeke",)},
        (53, "ko"): {"tokens": 1, "masked": ("지크",)},
        (54, "en"): {"masked": ("Zeke",)},  # 짧은 이름 대체 — 토큰 없이 가렸다
        (55, "en"): {"tokens": 3, "masked": ("Eren",), "text": "Zeke"},
    }
    for n in range(50, 63):
        for lang in ("en", "ko"):
            _view(cur, n, lang=lang, **specials.get((n, lang), {}))

    _call(cur, "save", ZEKE, [_row(ZEKE, 60, "registry", reveal_start=52)])

    assert _pending(cur) == {
        (52, "en", ZEKE): ("unmask", 60, True),
        (53, "ko", ZEKE): ("unmask", 60, True),
        (54, "en", ZEKE): ("unmask", 60, True),
        (55, "en", ZEKE): ("unmask", 60, False),
    }


def _zeke_views(cur) -> None:
    for n in range(50, 63):
        _view(cur, n, tokens=1, masked=("Zeke",), text="Zeke")


def test_a_resave_keeps_the_first_baseline_and_keeps_views_back_at_it_as_non_matching(cur) -> None:
    """52 → 60 저장 뒤 60 → 55 — 52~54는 mask(기준 52), 55~59는 지우지 않고 비일치 행으로 남긴다(기준 52 유지·
    새 방향 — 지우는 것은 지문을 비교한 잡뿐이다, 케이스 26)."""
    _zeke(cur)
    _zeke_views(cur)
    _call(cur, "save", ZEKE, [_row(ZEKE, 52, "registry", reveal_start=60)])

    _call(cur, "save", ZEKE, [_row(ZEKE, 60, "manual", reveal_start=55)])

    assert _pending(cur) == {
        **{(n, "en", ZEKE): ("mask", 52, True) for n in (52, 53, 54)},
        **{(n, "en", ZEKE): ("unmask", 52, False) for n in range(55, 60)},
    }


def test_a_resave_after_a_partial_rebuild_uses_the_rebuilt_views_new_baseline(cur) -> None:
    """52 → 60 저장, 잡이 52~55만 다시 써 행을 지움, 60 → 55 저장 — 55 unmask(기준 60), 56~59는 비일치 행으로
    남고(기준 52), 52~54는 행 없음(케이스 27)."""
    _zeke(cur)
    _zeke_views(cur)
    _call(cur, "save", ZEKE, [_row(ZEKE, 52, "registry", reveal_start=60)])
    cur.execute("DELETE FROM name_reveal_rebuild_pending WHERE anime_id = %s AND boundary_n <= 55", (A,))

    _call(cur, "save", ZEKE, [_row(ZEKE, 60, "manual", reveal_start=55)])

    assert _pending(cur) == {
        (55, "en", ZEKE): ("unmask", 60, True),
        **{(n, "en", ZEKE): ("unmask", 52, False) for n in range(56, 60)},
    }


def test_returning_to_the_baseline_keeps_every_row_as_non_matching(cur) -> None:
    """52 → 60 저장 뒤 60 → 52 — 행을 지우지 않고 전부 비일치로 남긴다(표시·수에서 빠지고, 다음 잡이 지문을
    비교해 지운다 — 케이스 28)."""
    _zeke(cur)
    _zeke_views(cur)
    _call(cur, "save", ZEKE, [_row(ZEKE, 52, "registry", reveal_start=60)])
    assert _pending(cur)

    result = _call(cur, "save", ZEKE, [_row(ZEKE, 60, "manual", reveal_start=52)])

    assert _pending(cur) == {(n, "en", ZEKE): ("unmask", 52, False) for n in range(52, 60)}
    assert result["views"] == []


@pytest.mark.parametrize(
    ("before", "after", "ko_view", "direction"),
    [(52, 60, {"text": "지크가 웃었다"}, "mask"), (60, 52, {"masked": ("지크",)}, "unmask")],
    ids=["later_matches_the_korean_text", "earlier_matches_the_korean_mask_record"],
)
def test_a_registry_row_matches_korean_views_by_its_glossary_spelling(
    cur, before: int, after: int, ko_view: dict, direction: str
) -> None:
    """영어 표면만 가진 레지스트리 줄 — 한국어 판의 글로서리 표기(지크) 본문 등장·가림 기록이 일치
    (케이스 29)."""
    _zeke(cur, before)
    _view(cur, 55, text="Eren")
    _view(cur, 55, lang="ko", **ko_view)
    _view(cur, 62)

    result = _call(cur, "save", ZEKE, [_row(ZEKE, before, "registry", reveal_start=after)])

    assert _pending(cur)[(55, "ko", ZEKE)] == (direction, before, True)
    assert result["views"] == [_result_view(55, "ko", direction)]


def test_a_latin_spelling_matches_only_on_a_word_boundary(cur) -> None:
    """「Greed」 늦춤 — 「Greedy」만 있는 판은 행 있음·비일치, 대소문자만 다른 낱말은 일치(케이스 30)."""
    _policy(cur, "Greed", 3)
    _view(cur, 3, text="a Greedy man")
    _view(cur, 4, text="GREED. smiled")
    _view(cur, 6)

    _call(cur, "save", "Greed", [_row("Greed", 3, reveal_start=5)])

    assert _pending(cur) == {(3, "en", "Greed"): ("mask", 3, False), (4, "en", "Greed"): ("mask", 3, True)}


# ── 잠금·옛 줄 ───────────────────────────────────────────────────────
def test_a_save_locks_every_row_of_the_group_including_non_targets(pg_conn, cur) -> None:
    """저장은 묶음 줄 전부(대상 아닌 줄 포함)를 잠근다 — 커밋 전 다른 연결의 같은 줄 잠금은 기다린다."""
    psycopg = pytest.importorskip("psycopg")
    _policy(cur, "Zeke", 5, group="zeke")
    _policy(cur, "진격", 5, masks=False, group="zeke")
    lock_other_row = (
        "SELECT 1 FROM name_exposure_policy WHERE anime_id = %s AND name_key = '진격' FOR UPDATE NOWAIT"
    )
    with psycopg.connect(_DSN, autocommit=True) as other_conn, other_conn.cursor() as other:
        with pg_conn.transaction():
            _call(cur, "save", "zeke", [_row("Zeke", 5, reveal_start=3)])
            with pytest.raises(psycopg.errors.LockNotAvailable):
                other.execute(lock_other_row, (A,))
        other.execute(lock_other_row, (A,))


def test_an_old_row_without_a_group_key_is_its_own_group(cur) -> None:
    """묶음 키가 비어 있는 옛 줄은 이름 키로 묶인다 — 한 줄 한 묶음, 잠금·저장 정상(케이스 56)."""
    _policy(cur, "Zolo", 5, source="subtitle", group=None)
    _policy(cur, "Zoro", 5, group=None)
    _view(cur, 6, tokens=1)

    _call(cur, "save", "Zolo", [_row("Zolo", 5, reveal_start=3)])

    assert (_state(cur, "Zolo"), _state(cur, "Zoro")) == ((3, "manual"), (5, "subtitle"))
    assert _changes(cur)[0]["group_key"] == "Zolo"
    with pytest.raises(_errors().RaiseException, match=r"^reveal-conflict:"):
        _call(cur, "save", "Zolo", [_row("Zolo", 3, "manual"), _row("Zoro", 5, reveal_start=2)])


# ── 결과 구간·방향(마지막 경계를 넘는 값) ─────────────────────────────────
@pytest.mark.parametrize(
    ("before", "after", "direction", "range_"),
    [
        (None, 15, "unmask", (None, None)),  # 방영 중 — 끝까지 가림을 마지막 경계 뒤 회차로 앞당김
        (5, 15, "mask", (5, 12)),
        (15, 5, "unmask", (5, 12)),
        (13, 15, "mask", (None, None)),  # 둘 다 마지막 경계 뒤 — 바뀌는 판이 없다
        (5, None, "mask", (5, 12)),
    ],
    ids=["null_to_beyond", "inside_to_beyond", "beyond_to_inside", "beyond_to_beyond", "inside_to_null"],
)
def test_the_row_result_compares_raw_values_and_clips_the_range_at_the_last_boundary(
    cur, before, after, direction: str, range_: tuple
) -> None:
    """마지막 경계(12)보다 큰 값도 방향이 뒤집히지 않고, 구간은 마지막 경계 + 1로 자른 뒤 비면 null이다."""
    _policy(cur, "Zeke", before, basis=None)
    for n in range(1, 13):
        _view(cur, n, tokens=1, masked=("Zeke",))

    (row,) = _call(cur, "preview", "Zeke", [_row("Zeke", before, None, reveal_start=after)])["rows"]

    assert (row["direction"], row["range_from"], row["range_to"]) == (direction, *range_)


# ── 철회된 글로서리 표기 ─────────────────────────────────────────────
def test_a_withdrawn_glossary_spelling_is_not_a_name_spelling(cur) -> None:
    """철회된 한국어 표기는 대상 뷰 계산의 표기 집합에 들지 않는다 — 이름 줄 뷰의 표기·가린 곳 수와 같다."""
    _zeke(cur, 60)
    cur.execute(
        "UPDATE glossary_entry SET withdrawn_at = now(), withdrawn_by = 'kim', withdraw_reason = '오표기'"
        " WHERE anime_id = %s AND entity_id = %s",
        (A, ZEKE),
    )
    _view(cur, 55, lang="ko", masked=("지크",))  # 철회된 표기로만 가린 판 — 풀 것이 아니다

    _call(cur, "save", ZEKE, [_row(ZEKE, 60, "registry", reveal_start=52)])

    assert _pending(cur) == {}
