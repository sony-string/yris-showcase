"""이름 표면 계약 — 서술문 거부·표기 보존·언어 코드 스탬프.

대상: `pipeline.subtitle.name_surface`. 실검수에서 정책 표면 자리에 들어와 있던 실측 문자열을 그대로
재현 입력으로 쓴다(회차마다 형식·언어가 갈린 서술문 5종). 결정적(LLM 무관여).
"""

from __future__ import annotations

import pytest
from pipeline.subtitle.name_surface import (
    LANG_EN,
    LANG_JA,
    LANG_KO,
    accept_surface,
    is_narration,
    normalize_surface,
    surface_language,
)


@pytest.mark.parametrize(
    "surface",
    [
        "海賊狩りのロロノア・ゾロの名前が言及される",
        "롤로노아 조로 이름 노출",
        "롤로노아 조로의 이름이 등장한다.",
        "'로로노아 조로'가 등장하여 나미를 위기에서 구출한다.",
        "コビーの名前が判明する",
        "나미의 이름이 화자 태그를 통해 노출된다.",
    ],
    ids=["ja-sentence", "ko-suffix", "ko-sentence", "ko-quoted", "ja-suffix", "ko-tag"],
)
def test_narration_in_the_surface_slot_is_rejected(surface: str) -> None:
    """서술이 표면 자리에 오면 받지 않는다 — 문장 키는 어떤 본문 표면과도 매칭되지 않는다."""
    assert is_narration(surface) is True
    assert accept_surface(surface) == ""


@pytest.mark.parametrize(
    "surface",
    ["ロロナ・ゾロ", "롤로노아 조로", "Roronoa Zoro", "나미", "ナミ", "Nami"],
    ids=["ja-dot", "ko-two-token", "en-two-token", "ko-short", "ja-short", "en-short"],
)
def test_plain_name_surfaces_pass_the_contract(surface: str) -> None:
    assert is_narration(surface) is False
    assert accept_surface(surface) == surface


def test_accepted_surface_keeps_the_original_script_and_spelling() -> None:
    """표기를 바꾸면 게이트 매처가 본문에서 그 이름을 못 찾는다 — 접는 것은 공백뿐이다."""
    assert accept_surface("  롤로노아   조로 ") == "롤로노아 조로"
    assert normalize_surface("Roronoa\tZoro") == "Roronoa Zoro"


def test_empty_surface_is_rejected_so_the_fact_carries_no_evidence() -> None:
    assert accept_surface("") == ""
    assert accept_surface("   ") == ""


@pytest.mark.parametrize(
    ("surface", "lang"),
    [("롤로노아 조로", LANG_KO), ("ロロノア・ゾロ", LANG_JA), ("Roronoa Zoro", LANG_EN)],
    ids=["ko", "ja", "en"],
)
def test_language_tag_is_stamped_from_the_script(surface: str, lang: str) -> None:
    """언어 태그는 코드 스탬프 — 모델이 말한 언어를 믿지 않는다(회차 좌표와 같은 규율)."""
    assert surface_language(surface) == lang


def test_language_tag_prefers_hangul_when_scripts_are_mixed() -> None:
    """한자 병기가 붙어도 한국어 뷰의 표면이다 — 섞이면 한글이 표기 축을 정한다."""
    assert surface_language("조로 ゾロ") == LANG_KO
