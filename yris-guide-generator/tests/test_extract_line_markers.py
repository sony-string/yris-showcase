"""본문 속 줄 번호 표기 걷어내기 — 「(line 7)」 류만 지우고 일반 산문은 건드리지 않는다.

대상: `pipeline.extract.line_markers.strip_line_markers`. 추출 파서와 물질화 읽기 표면이 함께 쓴다 —
깨끗한 값은 같은 객체로 돌아와야 물질화 입력 해시가 움직이지 않는다.
"""

from __future__ import annotations

import pytest
from pipeline.extract.line_markers import strip_line_markers


@pytest.mark.parametrize(
    ("text", "expected"),
    [
        (
            "Gabby's group had killed the villagers (line 7), and Asa threatened to kill everyone"
            " except Yuru (line 6).",
            "Gabby's group had killed the villagers, and Asa threatened to kill everyone except Yuru.",
        ),
        (
            "The guardians insisted that they answered to Yuru rather than Dera (line 4).",
            "The guardians insisted that they answered to Yuru rather than Dera.",
        ),
        ("Asa lied (Line 7).", "Asa lied."),
        ("Asa lied (LINE 7).", "Asa lied."),
        ("Asa lied (lines 14, 15).", "Asa lied."),
        ("Asa lied (lines 14-15).", "Asa lied."),
        ("Asa lied (lines 14–15).", "Asa lied."),
        ("Asa lied (lines 14—15).", "Asa lied."),
        ("Asa lied (line 7; line 9).", "Asa lied."),
        ("Asa lied (lines 3 and 5).", "Asa lied."),
        ("Asa lied (lines 14, 15, and 17).", "Asa lied."),
        ("Asa lied (lines 38-39, 48).", "Asa lied."),
        ("Asa lied (line7).", "Asa lied."),
        ("Asa lied [line 7].", "Asa lied."),
        ("Asa lied ( line 7 ) to Yuru.", "Asa lied to Yuru."),
        ("(line 7) Asa lied.", "Asa lied."),
        ("Asa lied.\n(line 7) Yuru ran (line 8).\nDera hid.", "Asa lied.\nYuru ran.\nDera hid."),
        ("Asa lied (line 6) (line 7).", "Asa lied."),
        ("Asa lied (line 7)to Yuru.", "Asa lied to Yuru."),
    ],
    ids=[
        "battle-cause-two-markers",
        "board-detail-end",
        "title-case",
        "upper-case",
        "comma-list",
        "hyphen-range",
        "en-dash-range",
        "em-dash-range",
        "semicolon-repeat",
        "and-list",
        "oxford-and",
        "range-then-number",
        "no-space",
        "square-bracket",
        "inner-padding",
        "string-start",
        "line-starts-keep-newlines",
        "adjacent-markers",
        "glued-word-keeps-space",
    ],
)
def test_strip_line_markers_removes_bracketed_line_citations(text: str, expected: str) -> None:
    assert strip_line_markers(text) == expected


@pytest.mark.parametrize(
    "text",
    [
        "Yuru kept the bandits in his line of sight (line of sight).",
        "Asa held the gate (the front line).",
        "The scroll was short (lines of text).",
        "Line 3 of the poem names the shrine.",
        "The clue sits in the margin (line 3 of the poem).",
        "Asa wrote down a reminder (see line 7).",
        "The unit's codename was printed on the badge (L7).",
        "Episode 7 (2024) aired late.",
        "The outline (outline 7) was lost.",
    ],
    ids=[
        "line-of-sight",
        "front-line",
        "lines-of-text",
        "line-outside-parens",
        "line-with-other-words",
        "see-line",
        "short-l-form",
        "year-in-parens",
        "outline-word",
    ],
)
def test_strip_line_markers_keeps_prose_that_is_not_a_bare_line_citation(text: str) -> None:
    assert strip_line_markers(text) is text


def test_strip_line_markers_cleans_every_string_leaf_of_a_nested_payload() -> None:
    payload = {
        "note": "Two fights (line 2).",
        "battle": [
            {
                "title": "Village Raid",
                "cause": "Gabby's group had killed the villagers (line 7), and Asa threatened Yuru (line 6).",
                "aftermath": ["Dera fled (lines 3, 4).", "The shrine burned."],
                "sides": [{"name": "Yuru (line 5)", "forces": [{"role": "lead", "members": ["Asa"]}]}],
                "fought": True,
                "concluded": False,
            }
        ],
    }

    cleaned = strip_line_markers(payload)

    assert cleaned == {
        "note": "Two fights.",
        "battle": [
            {
                "title": "Village Raid",
                "cause": "Gabby's group had killed the villagers, and Asa threatened Yuru.",
                "aftermath": ["Dera fled.", "The shrine burned."],
                "sides": [{"name": "Yuru", "forces": [{"role": "lead", "members": ["Asa"]}]}],
                "fought": True,
                "concluded": False,
            }
        ],
    }
    assert payload["note"] == "Two fights (line 2)."  # 입력은 고치지 않는다(사본을 돌려준다)


def test_strip_line_markers_leaves_mapping_keys_alone() -> None:
    assert strip_line_markers({"(line 7)": "Asa lied (line 7)."}) == {"(line 7)": "Asa lied."}


def test_strip_line_markers_returns_the_same_object_for_a_clean_payload() -> None:
    payload = {
        "scope": "Village",
        "columns": {
            "fact": [{"title": "Guardians", "detail": "They answer to Yuru (the elder twin)."}],
            "evidence": [],
            "suspicion": [{"title": "Dera", "detail": "Line 3 of the oath is missing."}],
        },
        "tags": ("a", "b"),
        "count": 2,
    }

    cleaned = strip_line_markers(payload)

    assert cleaned is payload
    assert cleaned["columns"] is payload["columns"]


def test_strip_line_markers_returns_the_same_tuple_shape_when_it_cleans_a_tuple() -> None:
    assert strip_line_markers(("Asa lied (line 7).", "Yuru ran.")) == ("Asa lied.", "Yuru ran.")


def test_strip_line_markers_leaves_korean_text_intact_except_the_marker() -> None:
    korean = "수호자들은 데라가 아니라 유루를 따른다고 했다."

    assert strip_line_markers(korean) is korean
    assert strip_line_markers(f"{korean[:-1]} (line 4).") == korean
    assert strip_line_markers({"detail": f"{korean} (lines 14, 15)"}) == {"detail": korean}
