"""사실 항목 — `jsonb::text` 거울 지문·경로 순회·지문 찾기·재전달 판정(순수 계층).

대상: `pipeline.materialize.fact_item`. PG 출력과의 짝은 `-m pg`
(`tests/contract/test_pg_fact_list_views.py`)가 본다.
"""

from __future__ import annotations

import hashlib

import pytest
from pipeline.materialize.card_target import source_payload
from pipeline.materialize.fact_item import (
    correction_already_applied,
    is_primary_last,
    item_digest,
    item_digests,
    iter_items,
    jsonb_text,
    locate,
    own_digest,
    removal_already_applied,
    remove_at,
    schema_path,
)
from pipeline.materialize.fold import _identity_of

_RELATIONS = [
    {"characterEntityId": "1:character:reiner", "description": "rival", "typeTag": ["colleague"],
     "lineTag": "Hostility"},
    {"characterEntityId": "1:character:mikasa", "description": "family", "typeTag": ["family"],
     "lineTag": "Affinity"},
    {"characterEntityId": "1:character:armin", "description": "friend", "typeTag": ["friend"],
     "lineTag": "Affinity"},
]


def _graph() -> dict:
    return {
        "characters": [
            {"entityId": "1:character:eren", "alias": "", "groupTag": ["Scouts"], "description": "angry",
             "subDescription": [], "relations": [dict(r) for r in _RELATIONS]}
        ]
    }


# ── jsonb::text 거울 ────────────────────────────────────────────────
@pytest.mark.parametrize(
    ("value", "text"),
    [
        ({"bb": 1, "a": 2, "ccc": 3}, '{"a": 2, "bb": 1, "ccc": 3}'),
        ({"é": 1, "ab": 2}, '{"ab": 2, "é": 1}'),  # 바이트 길이 둘 — 'ab' < 'é'(0x61 < 0xc3)
        ({"b": [1, True, None]}, '{"b": [1, true, null]}'),
        ({"s": 'q"uo\\te\n\t\x01한글'}, '{"s": "q\\"uo\\\\te\\n\\t\\u0001한글"}'),
        ({}, "{}"),
        ([], "[]"),
    ],
    ids=["length-then-bytes", "utf8-length", "scalars", "escapes-korean", "empty-object", "empty-array"],
)
def test_jsonb_text_mirrors_the_postgres_output(value, text) -> None:
    assert jsonb_text(value) == text


def test_jsonb_text_rejects_floats() -> None:
    with pytest.raises(TypeError, match="실수"):
        jsonb_text({"x": 1.5})


def test_item_digest_is_sha256_of_the_jsonb_text() -> None:
    element = {"title": "Wall", "description": "벽"}

    assert item_digest(element) == hashlib.sha256(jsonb_text(element).encode("utf-8")).hexdigest()


def test_own_digest_ignores_object_arrays_but_not_string_lists() -> None:
    a = _graph()["characters"][0]
    b = {**a, "relations": []}
    c = {**a, "groupTag": ["Garrison"]}

    assert own_digest(a) == own_digest(b)
    assert own_digest(a) != own_digest(c)
    assert item_digest(a) != item_digest(b)


# ── 경로 ───────────────────────────────────────────────────────────
def test_iter_items_paths_equal_card_target_fact_paths() -> None:
    payload = {
        "battle": [
            {"title": "Raid", "sides": [{"name": "A", "forces": [{"role": "x", "members": ["m"]}]}]}
        ],
        "note": "",
    }
    marked = source_payload(payload, fold_key="k", episode_ordinal=1, ledger=(ledger := []))

    # 경로 표기는 카드 출처와 같고, 순서는 카드 지목 표시(`_mark_into`)처럼 부모 먼저다.
    assert sorted(p for p, _ in iter_items(payload)) == sorted(row["fact_path"] for row in ledger)
    assert [p for p, _ in iter_items(payload)] == [
        "battle.0", "battle.0.sides.0", "battle.0.sides.0.forces.0"
    ]
    assert marked is not None


def test_schema_path_drops_numeric_segments() -> None:
    assert schema_path("characters.0.relations.2") == "characters.relations"
    assert schema_path("") == ""


def test_item_digests_cover_every_item_with_full_and_own() -> None:
    digests = item_digests(_graph())

    assert sorted(digests) == ["characters.0", "characters.0.relations.0", "characters.0.relations.1",
                               "characters.0.relations.2"]
    assert all(set(d) == {"full", "own"} for d in digests.values())


def test_remove_at_drops_only_that_element() -> None:
    payload = _graph()
    out = remove_at(payload, "characters.0.relations.1")

    assert [r["characterEntityId"] for r in out["characters"][0]["relations"]] == [
        "1:character:reiner", "1:character:armin"
    ]
    assert len(payload["characters"][0]["relations"]) == 3  # 원본 불변


def test_is_primary_last_only_for_top_level_item_arrays() -> None:
    payload = _graph()

    assert is_primary_last(payload, "characters.0") is True
    trimmed = remove_at(payload, "characters.0.relations.0")
    assert is_primary_last(trimmed, "characters.0.relations.0") is False


# ── 지문 찾기 ──────────────────────────────────────────────────────
def test_locate_finds_the_element_at_its_path() -> None:
    payload = _graph()
    digest = item_digest(_RELATIONS[2])

    assert locate(payload, "characters.0.relations.2", digest, []).path == "characters.0.relations.2"


def test_locate_follows_a_shifted_index_by_digest() -> None:
    shifted = remove_at(_graph(), "characters.0.relations.1")
    digest = item_digest(_RELATIONS[2])

    assert locate(shifted, "characters.0.relations.2", digest, []).path == "characters.0.relations.1"


def test_locate_finds_an_ancestor_whose_descendants_changed() -> None:
    before = _graph()
    after = remove_at(before, "characters.0.relations.0")
    parent_digest = item_digest(before["characters"][0])

    found = locate(after, "characters.0", parent_digest, [before])

    assert found.path == "characters.0"


def test_locate_returns_none_for_an_unknown_digest() -> None:
    assert locate(_graph(), "characters.0.relations.0", "0" * 64, []) is None


# ── 재전달 판정 ────────────────────────────────────────────────────
def test_a_repeated_correction_is_recognised_as_already_applied() -> None:
    before = _graph()
    digest = item_digest(before["characters"][0]["relations"][0])
    after = _graph()
    after["characters"][0]["relations"][0]["lineTag"] = "Mixed"

    assert correction_already_applied(after, "characters.0.relations.0", digest, {"lineTag": "Mixed"},
                                      [before]) is True
    assert correction_already_applied(after, "characters.0.relations.0", digest, {"lineTag": "Neutral"},
                                      [before]) is False
    assert correction_already_applied(after, "characters.0.relations.0", "1" * 64, {"lineTag": "Mixed"},
                                      [before]) is False


def test_a_repeated_removal_is_recognised_when_no_element_shares_the_identity() -> None:
    before = _graph()
    digest = item_digest(before["characters"][0]["relations"][0])
    after = remove_at(before, "characters.0.relations.0")

    assert removal_already_applied(after, "characters.0.relations.0", digest, [before], _identity_of)
    # 같은 정체(같은 상대 인물)의 원소가 지금 있으면(값만 바뀜) 재전달이 아니라 낡은 지문이다.
    changed = _graph()
    changed["characters"][0]["relations"][0]["description"] = "nemesis"
    assert not removal_already_applied(changed, "characters.0.relations.0", digest, [before], _identity_of)
