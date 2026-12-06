"""글로서리 표기 힌트 일치 규칙(SPEC-FDH-112-engine §3.2, §4.3 케이스 19·28)."""

from __future__ import annotations

import pytest
from app.episode_recall.engine.glossary import GlossaryRow, glossary_hints, surface_in

ROWS = [
    GlossaryRow("7:character:mikasa", "Mikasa", "미카사"),
    GlossaryRow("7:character:levi", "Levi", "리바이"),
    GlossaryRow("7:character:eren", "Eren", "에렌"),
    GlossaryRow("7:character:armin", "Armin", "아르민"),
]


@pytest.mark.engine_case(19)
def test_hints_match_particle_ascii_and_previous_utterance_only() -> None:
    texts = ["리바이가 벽 위에 있었어", "미카사는 칼을 들었고 Mikasa was angry", "아미카사 같은 이름"]
    hints = glossary_hints(texts, ROWS)
    assert hints == [
        {"display_ko": "리바이", "surface_en": "Levi"},
        {"display_ko": "미카사", "surface_en": "Mikasa"},
    ]


@pytest.mark.engine_case(19)
@pytest.mark.parametrize(
    ("text", "surface", "expected"),
    [
        ("미카사는 싸웠다", "미카사", True),  # 조사
        ("미카사에게 칼을", "미카사", True),  # 두 글자 조사
        ("미카사, 그리고", "미카사", True),  # 구두점
        ("미카사", "미카사", True),  # 끝
        ("아미카사는", "미카사", False),  # 앞이 단어 문자
        ("미카사네 집", "미카사", False),  # 조사 밖 글자
        ("MIKASA's sword", "Mikasa", True),  # 대소문자 무시, 뒤가 영숫자 아님
        ("Mikasa가 왔어", "Mikasa", True),  # ASCII 끝 뒤 한글은 영숫자가 아님
        ("Mikasas", "Mikasa", False),  # 뒤가 영숫자
        ("xMikasa", "Mikasa", False),
        ("Levi2", "Levi", False),
        ("anything", "", False),  # 빈 표기
        ("anything", "   ", False),
    ],
    ids=[
        "ko-particle",
        "ko-two-char-particle",
        "ko-punct",
        "ko-end",
        "ko-prefix-word",
        "ko-non-particle",
        "en-case",
        "en-then-hangul",
        "en-alnum-after",
        "en-alnum-before",
        "en-digit-after",
        "empty",
        "blank",
    ],
)
def test_surface_in_rules(text, surface, expected) -> None:
    assert surface_in(text, surface) is expected


@pytest.mark.engine_case(28)
def test_row_with_empty_display_ko_matches_surface_en_only() -> None:
    rows = [GlossaryRow("7:term:wall", "Wall", ""), GlossaryRow("7:term:gate", "Gate", None)]
    assert glossary_hints(["the wall fell"], rows) == [{"display_ko": None, "surface_en": "Wall"}]
    assert glossary_hints(["벽이 무너졌어"], rows) == []


def test_same_pair_from_two_entities_is_listed_once() -> None:
    rows = [GlossaryRow("7:character:a", "Mira", "미라"), GlossaryRow("7:character:b", "Mira", "미라")]
    assert glossary_hints(["미라가"], rows) == [{"display_ko": "미라", "surface_en": "Mira"}]
