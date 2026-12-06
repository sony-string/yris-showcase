"""용어 후보 자격 — 가장자리 기능어(구가 잘린 조각)는 행이 되지 않는다."""

from __future__ import annotations

import pytest
from pipeline.process.glossary import has_function_word_edge


@pytest.mark.parametrize(
    ("surface", "fragment"),
    [
        ("Titans of", True),  # 실측 — 「거인의」로 표기돼 정본 치환이 문장 전체의 조사를 깼다
        ("of Paradis", True),
        ("Walls of Paradis", False),  # 안쪽 기능어는 구를 잇는다
        ("The Rumbling", False),  # 머리의 관사는 명사구의 일부
        ("Mt. Fuji", False),  # 약어 조각은 이름의 머리에 온다
        ("Dr. Jaeger", False),
        ("Wall", False),
    ],
)
def test_function_word_edges_mark_truncated_phrases(surface: str, fragment: bool) -> None:
    assert has_function_word_edge(surface) is fragment
