"""`-m pg` 회차 기준 나누기 계약 — 규칙 표(0216)와 적재·취소 함수·인물 뷰 나누기 열(0217, FDH-355).

원천 행은 superuser로 넣고, 뷰 조회만 운영과 같은 이름의 role로 본다(`tests/support/recall_views.py`).
인물은 리제로 에밀리아(대표) 무리의 사테라를 14화 기준으로 나누는 모양이다. YRIS_TEST_PG_DSN 미설정 시 skip.
"""

from __future__ import annotations

import json
import os

import pytest

from tests.support.recall_views import reset_and_apply

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
_ROLES = ("admin_api", "chatbot_api", "yris_admin_api")

A = 18
EMILIA = "18:character:emilia"
SATELLA = "18:character:satella"
SPLIT = "18:character:satella~14"
REASON = "14화부터 「사테라」는 질투의 마녀다"
SHAPE = "등장인물 결정 형태 위반: "
PENDING = "등장인물 결정 대기 중: "
REJECT = "등장인물 결정 거부: "


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        reset_and_apply(cur, roles=_ROLES)
        for entity_id in (EMILIA, SATELLA):
            cur.execute(
                "INSERT INTO entity (entity_id, anime_id, kind, origin_lane)"
                " VALUES (%s, %s, 'character', 'canon')",
                (entity_id, A),
            )
        cur.execute(
            "UPDATE entity SET merged_into = %s, merge_origin = 'admin', merge_locked = true"
            " WHERE entity_id = %s",
            (EMILIA, SATELLA),
        )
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


def _enqueue(cur, command_type, correction=None, *, entity_id=SATELLA):
    cur.execute(
        "SELECT contract.enqueue_review_command(%s, %s::jsonb, %s::jsonb, %s, %s, NULL)",
        (
            command_type,
            json.dumps({"entity_id": entity_id}),
            None if correction is None else json.dumps(correction),
            REASON,
            "손의현",
        ),
    )
    return cur.fetchone()[0]


def _refused(cur, command_type, correction=None, **kw) -> str:
    with pytest.raises(_errors().RaiseException) as caught:
        _enqueue(cur, command_type, correction, **kw)
    return caught.value.diag.message_primary


def _split_rule(cur) -> None:
    """소화기가 남기는 모양(새 인물 · 이름 복사 · 규칙)을 superuser로 바로 적는다."""
    cur.execute(
        "INSERT INTO entity (entity_id, anime_id, kind, origin_lane, merge_locked)"
        " VALUES (%s, %s, 'character', 'canon', true)",
        (SPLIT, A),
    )
    cur.execute(
        "INSERT INTO entity_split (anime_id, entity_id, from_episode, split_entity_id)"
        " VALUES (%s, %s, 14, %s)",
        (A, SATELLA, SPLIT),
    )


# ── 적재(케이스 1·2·3) ──────────────────────────────────────────────
def test_split_enqueue_records_the_episode_and_no_prior_rule(cur) -> None:
    command_id = _enqueue(cur, "entity_split", {"from_episode": 14})

    cur.execute(
        "SELECT anime_id, command_type, correction, prior FROM review_command WHERE command_id = %s",
        (command_id,),
    )
    assert cur.fetchone() == (A, "entity_split", {"from_episode": 14}, None)
    cur.execute("SELECT count(*) FROM entity_split")
    assert cur.fetchone()[0] == 0  # 적재만으로는 나뉘지 않는다 — 반영 실행이 소화한다


@pytest.mark.parametrize(
    ("command_type", "correction"),
    [
        ("entity_split", {"from_episode": 1}),
        ("entity_split", {"from_episode": 0}),
        ("entity_split", {"from_episode": "14"}),
        ("entity_split", {"from_episode": 14.5}),
        ("entity_split", {"from_episode": 14, "into": EMILIA}),
        ("entity_split", None),
        ("entity_split_clear", {"from_episode": 14}),
    ],
    ids=["first_episode", "zero", "string", "fraction", "extra_key", "missing", "clear_with_correction"],
)
def test_split_shape_violation_is_refused_with_the_shape_prefix(cur, command_type, correction) -> None:
    assert _refused(cur, command_type, correction).startswith(SHAPE)


@pytest.mark.parametrize(
    ("command_type", "correction", "entity_id", "fragment"),
    [
        ("entity_split", {"from_episode": 14}, "18:character:nobody", "인물 엔티티가 없다"),
        ("entity_split_clear", None, SATELLA, "나누기 규칙이 없어"),
    ],
    ids=["missing_entity", "clear_without_rule"],
)
def test_split_state_violation_is_refused_with_the_reject_prefix(
    cur, command_type, correction, entity_id, fragment
) -> None:
    message = _refused(cur, command_type, correction, entity_id=entity_id)

    assert message.startswith(REJECT)
    assert fragment in message


def test_split_on_an_already_split_entity_is_refused(cur) -> None:
    _split_rule(cur)

    message = _refused(cur, "entity_split", {"from_episode": 20})

    assert message.startswith(f"{REJECT}이미 나뉘어 있다")


def test_split_pending_blocks_its_family_but_not_the_merge_family(cur) -> None:
    first = _enqueue(cur, "entity_split", {"from_episode": 14})

    assert _refused(cur, "entity_split", {"from_episode": 20}) == f"{PENDING}{first}"
    assert _enqueue(cur, "entity_unmerge") is not None


def test_split_clear_records_the_rule_it_removes_as_prior(cur) -> None:
    _split_rule(cur)

    command_id = _enqueue(cur, "entity_split_clear")

    cur.execute("SELECT correction, prior FROM review_command WHERE command_id = %s", (command_id,))
    assert cur.fetchone() == (None, {"from_episode": 14, "split_entity_id": SPLIT})


# ── 취소 ─────────────────────────────────────────────────────────────
def test_split_cancel_requires_a_reason_and_a_fulfilled_split_points_to_its_clear(cur) -> None:
    command_id = _enqueue(cur, "entity_split", {"from_episode": 14})
    with pytest.raises(_errors().RaiseException) as blank:
        cur.execute("SELECT contract.cancel_review_command(%s, %s, %s)", (command_id, " ", "손의현"))
    cur.execute(
        "UPDATE review_command SET fulfilled = true, fulfilled_at = now() WHERE command_id = %s",
        (command_id,),
    )
    with pytest.raises(_errors().RaiseException) as late:
        cur.execute("SELECT contract.cancel_review_command(%s, %s, %s)", (command_id, "늦음", "손의현"))

    assert blank.value.diag.message_primary.startswith(SHAPE)
    assert late.value.diag.message_primary.startswith(REJECT)
    assert "나누기 해제" in late.value.diag.message_primary


# ── 규칙 표 ─────────────────────────────────────────────────────────
@pytest.mark.parametrize(
    ("from_episode", "split_entity_id"),
    [(1, "18:character:satella~1"), (14, SATELLA), (14, "19:character:satella~14")],
    ids=["first_episode", "self", "other_anime"],
)
def test_split_table_refuses_a_rule_the_digester_never_writes(cur, from_episode, split_entity_id) -> None:
    cur.execute(
        "INSERT INTO entity (entity_id, anime_id, kind, origin_lane) VALUES (%s, %s, 'character', 'canon')"
        " ON CONFLICT (entity_id) DO NOTHING",
        (split_entity_id, int(split_entity_id.split(":", 1)[0])),
    )

    with pytest.raises(_errors().CheckViolation):
        cur.execute(
            "INSERT INTO entity_split (anime_id, entity_id, from_episode, split_entity_id)"
            " VALUES (%s, %s, %s, %s)",
            (A, SATELLA, from_episode, split_entity_id),
        )


# ── 인물 뷰(케이스 12의 원천) ───────────────────────────────────────
def test_identity_view_marks_the_split_entity_and_the_new_person(cur) -> None:
    _split_rule(cur)
    cur.execute("SET ROLE admin_api;")
    cur.execute(
        "SELECT entity_id, split_from_episode, split_into, split_source FROM contract.v_character_identity"
        " WHERE anime_id = %s ORDER BY entity_id",
        (A,),
    )
    rows = cur.fetchall()
    cur.execute("RESET ROLE;")

    assert rows == [
        (EMILIA, None, None, None),
        (SATELLA, 14, SPLIT, None),
        (SPLIT, None, None, SATELLA),
    ]
