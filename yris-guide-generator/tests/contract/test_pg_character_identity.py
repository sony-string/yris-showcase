"""`-m pg` 등장인물 결정 계약 — 적재·취소 함수의 6종 판정과 계약 뷰 2종(0215, FDH-355).

원천 행(엔티티·이름·출연 목록·초상 행·인물별 대조 결과)은 superuser로 넣고, 조회 권한만 운영과 같은 이름의
role로 본다(`tests/support/recall_views.py`). 인물은 리제로 에밀리아 · 사테라 모양을 줄여 쓴다.
YRIS_TEST_PG_DSN 미설정 시 skip.
"""

from __future__ import annotations

import json
import os

import pytest

from tests.support.recall_views import point, reset_and_apply

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
_ROLES = ("admin_api", "chatbot_api", "yris_admin_api")

A = 18
EMILIA = "18:character:emilia"
SATELLA = "18:character:satella"
PUCK = "18:character:puck"
ISO = "18:character:iso:ab12cd34"
OTHER = "19:character:luffy"
REASON = "1~3화 「사테라」는 에밀리아의 가명이다"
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
        _seed(cur)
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


# ── 원천 행 ─────────────────────────────────────────────────────────
def _entity(
    cur, entity_id: str, *, anime: int = A, merged_into: str | None = None, origin: str | None = None
):
    cur.execute(
        "INSERT INTO entity (entity_id, anime_id, kind, origin_lane, merged_into, merge_origin)"
        " VALUES (%s, %s, 'character', 'canon', %s, %s)",
        (entity_id, anime, merged_into, origin),
    )


def _name(cur, entity_id: str, surface: str, reveal: int, *, real: bool = False, mask_of: str | None = None):
    cur.execute(
        "INSERT INTO entity_name (entity_id, display_name, reveal_episode, is_real_name, mask_of)"
        " VALUES (%s, %s, %s, %s, %s)",
        (entity_id, surface, reveal, real, mask_of),
    )


def _cast(cur, ref: str, name: str, cast_id: str, *, spoiler=(), image: bool = True, suspect: bool = False):
    cur.execute(
        "INSERT INTO character_cast (anime_id, entity_ref, name_full, name_native, role, alt_names,"
        " alt_spoiler_names, provenance_revision) VALUES (%s, %s, %s, NULL, 'MAIN', '[]', %s::jsonb, %s)",
        (A, ref, name, json.dumps(list(spoiler)), cast_id),
    )
    if image:
        cur.execute(
            "INSERT INTO asset_character_image (anime_id, entity_ref, s3_key, reveal, first_seen_ordinal,"
            " provenance_revision, identity_suspect, state)"
            " VALUES (%s, %s, %s, %s, NULL, %s, %s, 'collected')",
            (
                A,
                ref,
                f"character/18/{cast_id}.img",
                "inherit_realname" if suspect else "first_seen",
                cast_id,
                suspect,
            ),
        )


def _seed(cur) -> None:
    for entity_id in (EMILIA, SATELLA, PUCK, ISO):
        _entity(cur, entity_id)
    _entity(cur, OTHER, anime=19)
    _name(cur, EMILIA, "Emilia", 3, real=True)
    _name(cur, SATELLA, "Satella", 1)
    _cast(cur, "18:character:emilia", "Emilia", "88572", spoiler=("Witch's Daughter",), suspect=True)
    _cast(cur, "18:character:satella", "Satella", "88573")
    _cast(cur, "18:character:extra", "Extra", "r0", image=False)


def _enqueue(cur, command_type, target, correction=None, *, reason=REASON, actor="손의현"):
    cur.execute(
        "SELECT contract.enqueue_review_command(%s, %s::jsonb, %s::jsonb, %s, %s, NULL)",
        (
            command_type,
            json.dumps(target),
            None if correction is None else json.dumps(correction),
            reason,
            actor,
        ),
    )
    return cur.fetchone()[0]


def _refused(cur, command_type, target, correction=None, **kw) -> str:
    with pytest.raises(_errors().RaiseException) as caught:
        _enqueue(cur, command_type, target, correction, **kw)
    return caught.value.diag.message_primary


def _merged_into(cur, entity_id: str):
    cur.execute(
        "SELECT merged_into, merge_origin, merge_locked FROM entity WHERE entity_id = %s", (entity_id,)
    )
    return cur.fetchone()


# ── 적재: 통과 ───────────────────────────────────────────────────────
def test_merge_enqueue_resolves_the_anime_and_leaves_the_entity_untouched(cur) -> None:
    # 간선 검사는 적어 보고 되돌린다 — 적재만으로 묶이면 반영 실행 전에 가이드가 바뀐다.
    command_id = _enqueue(cur, "entity_merge", {"entity_id": SATELLA}, {"into": EMILIA})

    cur.execute(
        "SELECT anime_id, command_type, correction, prior FROM review_command WHERE command_id = %s",
        (command_id,),
    )
    anime_id, command_type, correction, prior = cur.fetchone()
    assert (anime_id, command_type, correction) == (A, "entity_merge", {"into": EMILIA})
    assert prior == {"merged_into": None, "merge_origin": None, "merge_locked": False}
    assert _merged_into(cur, SATELLA) == (None, None, False)


@pytest.mark.parametrize(
    ("command_type", "target", "correction"),
    [
        ("cast_designate", {"entity_id": EMILIA}, {"cast_id": "88572"}),
        ("cast_designate", {"entity_id": EMILIA}, {"cast_id": "none"}),
        ("portrait_reveal", {"anime_id": A, "cast_id": "88572"}, {"reveal_from": 1}),
        ("portrait_reveal", {"anime_id": A, "cast_id": "88572"}, {"hidden": True}),
    ],
    ids=["designate", "designate_none", "reveal_from", "reveal_hidden"],
)
def test_decision_enqueue_passes_against_the_current_state(cur, command_type, target, correction) -> None:
    assert _enqueue(cur, command_type, target, correction) is not None


def test_unmerge_and_clears_pass_once_there_is_something_to_clear(cur) -> None:
    cur.execute(
        "UPDATE entity SET merged_into = %s, merge_origin = 'admin' WHERE entity_id = %s", (EMILIA, SATELLA)
    )
    cur.execute("UPDATE entity SET cast_designation = '88572' WHERE entity_id = %s", (EMILIA,))
    cur.execute(
        "INSERT INTO portrait_reveal_override (anime_id, cast_id, reveal_from) VALUES (%s, '88572', 1)", (A,)
    )

    assert _enqueue(cur, "entity_unmerge", {"entity_id": SATELLA}) is not None
    assert _enqueue(cur, "cast_designate_clear", {"entity_id": EMILIA}) is not None
    assert _enqueue(cur, "portrait_reveal_clear", {"anime_id": A, "cast_id": "88572"}) is not None


# ── 적재: 거절 ───────────────────────────────────────────────────────
@pytest.mark.parametrize(
    ("command_type", "target", "correction", "reason"),
    [
        ("entity_merge", {"entity_id": SATELLA}, {"into": EMILIA}, "   "),
        ("entity_merge", {"entity_id": "satella"}, {"into": EMILIA}, REASON),
        ("entity_merge", {"entity_id": SATELLA}, {"into": EMILIA, "x": 1}, REASON),
        ("cast_designate", {"entity_id": EMILIA}, {"cast_id": "Emilia"}, REASON),
        ("portrait_reveal", {"anime_id": A, "cast_id": "88572"}, {"reveal_from": 0}, REASON),
        ("portrait_reveal", {"anime_id": A, "cast_id": "88572"}, {"reveal_from": 2, "hidden": True}, REASON),
        ("portrait_reveal_clear", {"anime_id": A, "cast_id": "88572"}, {"hidden": True}, REASON),
    ],
    ids=[
        "blank_reason",
        "bare_id",
        "extra_key",
        "named_cast",
        "zero_episode",
        "both_keys",
        "clear_correction",
    ],
)
def test_shape_violation_is_refused_with_the_shape_prefix(
    cur, command_type, target, correction, reason
) -> None:
    assert _refused(cur, command_type, target, correction, reason=reason).startswith(SHAPE)


@pytest.mark.parametrize(
    ("command_type", "target", "correction", "fragment"),
    [
        ("entity_merge", {"entity_id": "18:character:nobody"}, {"into": EMILIA}, "인물 엔티티가 없다"),
        ("entity_merge", {"entity_id": SATELLA}, {"into": SATELLA}, "자기 자신"),
        (
            "entity_merge",
            {"entity_id": SATELLA},
            {"into": "18:character:nobody"},
            "묶을 대상 인물 엔티티가 없다",
        ),
        ("entity_merge", {"entity_id": SATELLA}, {"into": OTHER}, "같은 작품의 인물이 아니다"),
        ("entity_unmerge", {"entity_id": SATELLA}, None, "묶여 있지 않아"),
        ("cast_designate", {"entity_id": ISO}, {"cast_id": "88572"}, "임시 등록 인물"),
        (
            "cast_designate",
            {"entity_id": EMILIA},
            {"cast_id": "99999"},
            "출연 목록에 그 AniList 캐릭터가 없다",
        ),
        ("cast_designate_clear", {"entity_id": EMILIA}, None, "출연 목록 지정이 없어"),
        ("portrait_reveal", {"anime_id": A, "cast_id": "77777"}, {"reveal_from": 1}, "초상이 없다"),
        ("portrait_reveal_clear", {"anime_id": A, "cast_id": "88572"}, None, "정해 둔 초상 공개 회차가 없어"),
    ],
    ids=[
        "missing_entity",
        "self_merge",
        "missing_into",
        "other_anime",
        "unmerge_unmerged",
        "designate_iso",
        "designate_unknown_cast",
        "clear_without_designation",
        "reveal_without_portrait",
        "reveal_clear_without_override",
    ],
)
def test_state_violation_is_refused_with_the_reject_prefix(
    cur, command_type, target, correction, fragment
) -> None:
    message = _refused(cur, command_type, target, correction)

    assert message.startswith(REJECT)
    assert fragment in message


def test_merge_into_own_group_is_refused_as_a_cycle(cur) -> None:
    cur.execute("UPDATE entity SET merged_into = %s WHERE entity_id = %s", (SATELLA, EMILIA))

    message = _refused(cur, "entity_merge", {"entity_id": SATELLA}, {"into": EMILIA})

    assert message == f"{REJECT}이미 이 인물의 무리 안에 있는 인물로는 묶을 수 없다(순환)"
    assert _merged_into(cur, SATELLA)[0] is None


def test_merge_across_a_mask_link_is_refused_in_plain_words(cur) -> None:
    # 본명 이름 「Emilia」가 가면 엔티티 사테라를 가리킨다 — 묶으면 가면 노드에 본명이 드러난다.
    cur.execute("UPDATE entity_name SET mask_of = %s WHERE entity_id = %s", (SATELLA, EMILIA))

    message = _refused(cur, "entity_merge", {"entity_id": SATELLA}, {"into": EMILIA})

    assert message.startswith(f"{REJECT}한쪽이 다른 쪽의 가면 이름이라 묶을 수 없다")


def test_designation_on_a_merged_member_points_to_its_representative(cur) -> None:
    cur.execute("UPDATE entity SET merged_into = %s WHERE entity_id = %s", (SATELLA, PUCK))
    cur.execute("UPDATE entity SET merged_into = %s WHERE entity_id = %s", (EMILIA, SATELLA))

    message = _refused(cur, "cast_designate", {"entity_id": PUCK}, {"cast_id": "88572"})

    assert message.startswith(f"{REJECT}묶인 인물에는 출연 목록을 지정하지 않는다")
    assert f"({EMILIA})" in message


def test_same_family_pending_is_refused_with_its_command_id(cur) -> None:
    first = _enqueue(cur, "entity_merge", {"entity_id": SATELLA}, {"into": EMILIA})

    assert _refused(cur, "entity_merge", {"entity_id": SATELLA}, {"into": PUCK}) == f"{PENDING}{first}"
    # 계열이 다르거나 대상이 다르면 함께 대기한다.
    assert _enqueue(cur, "cast_designate", {"entity_id": SATELLA}, {"cast_id": "88573"}) is not None
    assert _enqueue(cur, "entity_merge", {"entity_id": PUCK}, {"into": EMILIA}) is not None


# ── 취소 ─────────────────────────────────────────────────────────────
def _cancel(cur, command_id, reason, actor="손의현"):
    cur.execute("SELECT contract.cancel_review_command(%s, %s, %s)", (command_id, reason, actor))
    return cur.fetchone()[0]


def test_cancel_requires_a_reason_then_frees_the_family_slot(cur) -> None:
    first = _enqueue(cur, "cast_designate", {"entity_id": EMILIA}, {"cast_id": "88572"})

    with pytest.raises(_errors().RaiseException) as caught:
        _cancel(cur, first, " ")
    assert caught.value.diag.message_primary.startswith(SHAPE)

    assert _cancel(cur, first, "잘못 고름") is True
    assert _cancel(cur, first, None) is True  # 재취소는 멱등 — 사유를 다시 묻지 않는다
    assert _enqueue(cur, "cast_designate", {"entity_id": EMILIA}, {"cast_id": "88573"}) != first


def test_cancel_after_fulfillment_points_to_the_opposite_decision(cur) -> None:
    command_id = _enqueue(cur, "entity_merge", {"entity_id": SATELLA}, {"into": EMILIA})
    cur.execute(
        "UPDATE review_command SET fulfilled = true, fulfilled_at = now() WHERE command_id = %s",
        (command_id,),
    )

    with pytest.raises(_errors().RaiseException) as caught:
        _cancel(cur, command_id, "늦음")

    message = caught.value.diag.message_primary
    assert message.startswith(REJECT)
    assert "반대 결정" in message


# ── 계약 뷰 ─────────────────────────────────────────────────────────
def _identity(cur) -> dict[str, dict]:
    cur.execute("SET ROLE admin_api;")
    cur.execute("SELECT * FROM contract.v_character_identity WHERE anime_id = %s", (A,))
    names = [d.name for d in cur.description]
    rows = {r[names.index("entity_id")]: dict(zip(names, r, strict=True)) for r in cur.fetchall()}
    cur.execute("RESET ROLE;")
    return rows


def _fact(cur, episode: int, fold_keys: list[str]) -> None:
    cur.execute(
        "INSERT INTO delta_version (anime_id, episode_ordinal, block, lane, version, max_episode_touched,"
        " provenance) VALUES (%s, %s, 'character-graph', 'canon', 1, %s, 'extracted')"
        " RETURNING delta_version_id",
        (A, episode, episode),
    )
    version_id = cur.fetchone()[0]
    for fold_key in fold_keys:
        cur.execute(
            "INSERT INTO delta_fact (delta_version_id, fold_key, kind, payload, citations)"
            " VALUES (%s, %s, 'new', '{}'::jsonb, '[]'::jsonb)",
            (version_id, fold_key),
        )
    point(cur, A, episode, "character-graph", 1)


def test_identity_view_resolves_the_representative_through_a_chain(cur) -> None:
    cur.execute("UPDATE entity SET merged_into = %s WHERE entity_id = %s", (SATELLA, PUCK))
    cur.execute(
        "UPDATE entity SET merged_into = %s, merge_origin = 'admin', merge_locked = true"
        " WHERE entity_id = %s",
        (EMILIA, SATELLA),
    )

    rows = _identity(cur)

    assert {e: rows[e]["root_entity_id"] for e in (EMILIA, SATELLA, PUCK)} == dict.fromkeys(
        (EMILIA, SATELLA, PUCK), EMILIA
    )
    assert (rows[SATELLA]["merge_origin"], rows[SATELLA]["merge_locked"]) == ("admin", True)
    assert OTHER not in rows  # 작품 조건


def test_identity_view_carries_names_facts_glossary_suspicion_and_confidence(cur) -> None:
    _name(cur, EMILIA, "Lia", 1)
    _fact(cur, 1, [EMILIA, EMILIA, SATELLA])
    _fact(cur, 2, [EMILIA])
    cur.execute(
        "INSERT INTO glossary_entry (anime_id, entity_id, surface_en, display_ko, is_person, provenance,"
        " match_stage) VALUES (%s, %s, 'Emilia', '에밀리아', true, 'exact-match', 'exact-key')",
        (A, EMILIA),
    )
    cur.execute(
        "INSERT INTO entity_suspicion (anime_id, subject, reason) VALUES (%s, %s, 'ambiguous_merge')",
        (A, EMILIA),
    )

    rows = _identity(cur)

    assert rows[EMILIA]["names"] == [
        {"surface": "Lia", "reveal_episode": 1, "is_real_name": False, "mask_of": None},
        {"surface": "Emilia", "reveal_episode": 3, "is_real_name": True, "mask_of": None},
    ]
    assert (rows[EMILIA]["fact_count"], rows[SATELLA]["fact_count"], rows[PUCK]["fact_count"]) == (3, 1, 0)
    assert rows[EMILIA]["display_ko"] == "에밀리아"
    assert rows[EMILIA]["suspicion_reasons"] == ["ambiguous_merge"]
    assert (rows[EMILIA]["confident"], rows[ISO]["confident"]) == (True, False)


def test_identity_view_joins_the_signal_row_of_the_representative(cur) -> None:
    cur.execute(
        "INSERT INTO cast_gate_entity (anime_id, entity_id, cast_match, match_kind, candidates, unmatched,"
        " dropped, portrait_cast, portrait_reveal, portrait_gap, observed_at)"
        " VALUES (%s, %s, NULL, NULL, '[\"88572\", \"88573\"]'::jsonb, true, false, '88572', NULL, true,"
        " now())",
        (A, EMILIA),
    )

    rows = _identity(cur)

    emilia = rows[EMILIA]
    assert (emilia["cast_match"], emilia["cast_candidates"], emilia["cast_unmatched"]) == (
        None,
        ["88572", "88573"],
        True,
    )
    assert (emilia["portrait_cast"], emilia["portrait_reveal"], emilia["portrait_gap"]) == (
        "88572",
        None,
        True,
    )
    assert emilia["observed_at"] is not None
    assert (rows[PUCK]["cast_unmatched"], rows[PUCK]["cast_candidates"], rows[PUCK]["observed_at"]) == (
        False,
        [],
        None,
    )


def test_cast_view_carries_portrait_suspicion_and_the_human_reveal(cur) -> None:
    cur.execute(
        "INSERT INTO portrait_reveal_override (anime_id, cast_id, reveal_from) VALUES (%s, '88572', 1)", (A,)
    )
    cur.execute("SET ROLE admin_api;")
    cur.execute(
        "SELECT cast_id, portrait_key, portrait_enabled, identity_suspect, reveal_from, hidden"
        " FROM contract.v_character_cast WHERE anime_id = %s ORDER BY cast_id",
        (A,),
    )
    rows = cur.fetchall()
    cur.execute("RESET ROLE;")

    assert rows == [
        ("88572", "character/18/88572.img", True, True, 1, False),
        ("88573", "character/18/88573.img", True, False, None, False),
        ("r0", None, False, False, None, False),
    ]


def test_chatbot_role_cannot_read_the_identity_views(cur) -> None:
    cur.execute("SET ROLE chatbot_api;")
    for view in ("v_character_identity", "v_character_cast"):
        with pytest.raises(_errors().InsufficientPrivilege):
            cur.execute(f"SELECT 1 FROM contract.{view} LIMIT 1")
    cur.execute("RESET ROLE;")


def test_activity_view_lists_identity_decisions_with_their_state(cur) -> None:
    # 활동 기록 탭은 기존 `v_admin_activity`를 읽는다 — 새 유형도 같은 열·상태로 실린다(PRD FR-10).
    command_id = _enqueue(cur, "portrait_reveal", {"anime_id": A, "cast_id": "88572"}, {"reveal_from": 1})
    cur.execute("SET ROLE admin_api;")
    cur.execute(
        "SELECT command_type, correction, reason, actor_name, activity_state FROM contract.v_admin_activity"
        " WHERE command_id = %s",
        (command_id,),
    )
    opened = cur.fetchone()
    cur.execute("RESET ROLE;")
    _cancel(cur, command_id, "잘못 고름")
    cur.execute(
        "SELECT activity_state, cancel_reason FROM contract.v_admin_activity WHERE command_id = %s",
        (command_id,),
    )

    assert opened == ("portrait_reveal", {"reveal_from": 1}, REASON, "손의현", "open")
    assert cur.fetchone() == ("canceled", "잘못 고름")
