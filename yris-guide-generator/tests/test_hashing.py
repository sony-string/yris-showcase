"""content-addressed 해시 유틸 불변식 — 멱등 단위 키·입력 해시(재개 2단 검증·이중 산출 0의 축).

번호 케이스는 아니나 케이스 9·10·11(재개·드리프트·멱등)의 결정성 전제를 단정한다.
"""

from __future__ import annotations

from orchestration.hashing import input_hash, unit_key


def test_unit_key_is_deterministic_and_coord_order_independent() -> None:
    a = unit_key("materialize", "view", anime=42, n=12, lang="ko", block="episode-summary")
    b = unit_key("materialize", "view", block="episode-summary", lang="ko", n=12, anime=42)
    assert a == b  # 좌표 키 사전순 정규화 → 인자 순서 무관
    assert a == "materialize:view:anime=42,block=episode-summary,lang=ko,n=12"


def test_unit_key_differs_when_any_coordinate_differs() -> None:
    assert unit_key("subtitle_derive", "episode", n=12) != unit_key(
        "subtitle_derive", "episode", n=13
    )


def test_input_hash_is_deterministic_and_key_order_independent() -> None:
    assert input_hash({"node": "collect", "unit": "collect:episode:n=1"}) == input_hash(
        {"unit": "collect:episode:n=1", "node": "collect"}
    )


def test_input_hash_differs_for_different_content() -> None:
    assert input_hash({"unit": "a"}) != input_hash({"unit": "b"})
