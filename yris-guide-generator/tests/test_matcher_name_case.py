"""이름 꼴(대소문자) 검사·짧은 한국어 표기 충돌 라우팅 — 운영 오탐 재현과 진짜 이름 보존."""

from __future__ import annotations

import pytest
from gates.name_exposure import contains_surface, contains_surface_strict, mask_text, present_surfaces
from pipeline.materialize.gates import grounded_surfaces, masked_name_surfaces
from pipeline.materialize.models import GlossaryRow
from pipeline.process.models import NamePolicyRow, NameSource


@pytest.mark.parametrize(
    ("text", "surface"),
    [
        ("ignoring human targets entirely to brutally attack and slaughter other Titans", "Attack Titan"),
        ("combat abilities to attack and kill other Titans.", "Attack Titan"),
        ("Attack and kill other Titans, he said.", "Attack Titan"),
        ("blow open Reiner's jaw and defeat the Armored Titan", "Jaw Titan"),
        ("transform into the Female Titan, throwing the district into chaos.", "Titan Throwing"),
        ("A beam of light fell.", "Beam"),
        ("the power of the Titans", "Power"),
        ("a bond between them", "Bond"),
        ("She felt sad.", "Felt"),
        ("resonance of cursed energy", "Resonance"),
        ("in the nick of time", "Nick"),
    ],
)
def test_common_word_is_not_masked(text: str, surface: str) -> None:
    assert mask_text(text, [surface]) == (text, [])


@pytest.mark.parametrize(
    ("text", "surfaces", "expected"),
    [
        ("the Armored and Colossal Titans", ["Armored Titan", "Colossal Titan"], "the [???] and [???]"),
        ("the Armored and the Colossal Titans", ["Armored Titan"], "the [???] and the Colossal Titans"),
        ("Eren and Zeke Jaeger", ["Eren Jaeger"], "[???] and Zeke Jaeger"),
        ("ARMORED AND COLOSSAL TITANS", ["Armored Titan"], "[???] AND COLOSSAL TITANS"),
        ("The Armored Titan. armored titan", ["Armored Titan"], "The [???]. [???]"),
        ("Beam arrives. Power's blood", ["Beam", "Power"], "[???] arrives. [???] blood"),
        ("Historia가 웃었다", ["Historia"], "[???]가 웃었다"),
    ],
)
def test_real_names_stay_masked(text: str, surfaces: list[str], expected: str) -> None:
    assert mask_text(text, surfaces)[0] == expected


def test_detection_axis_and_reveal_evidence_are_unchanged() -> None:
    # 요약 누출 검사·공개 회차 근거는 종전 그대로(넓게) — 이 갈래는 게시 치환·번역 후 근거만 좁힌다.
    assert contains_surface("attack and kill other Titans", "Attack Titan")
    assert contains_surface_strict("attack and kill other Titans", "Attack Titan")
    assert present_surfaces("a beam of light", ["Beam"], strict=True) == ["Beam"]
    assert present_surfaces("a beam of light", ["Beam"], strict=True, cased=True) == []


def _row(key: str, reveal: int | None, source: NameSource, *surfaces: str) -> NamePolicyRow:
    return NamePolicyRow(
        anime_id=3, name_key=key, surface=surfaces[0], reveal_start=reveal, source=source, surfaces=surfaces
    )


def _gloss(entity_id: str, en: str, ko: str) -> GlossaryRow:
    return GlossaryRow(entity_id=entity_id, anime_id=3, lang="ko", surface_en=en, display_ko=ko)


def test_unique_short_korean_name_keeps_prose_masking() -> None:
    rows = [_row("3:character:zeke", 31, NameSource.REGISTRY, "Zeke")]
    masked = masked_name_surfaces(rows, 20, glossary_rows=[_gloss("3:character:zeke", "Zeke", "지크")])
    assert "지크" in masked.prose


def test_grounding_ignores_common_word_but_keeps_real_name() -> None:
    rows = [_row("127230:character:beam", None, NameSource.ROSTER, "Beam", "빔 악마")]
    masked = masked_name_surfaces(rows, 1)
    assert grounded_surfaces(masked, "a beam of light").prose == ()
    assert "빔 악마" in grounded_surfaces(masked, "Beam appears").prose


def test_detect_spans_cased_surfaces_skip_common_noun_occurrences():
    """`cased`에 든 표면은 이름 꼴 등장 구간만 — 캐시 재번역 판정이 「crave power」를 인물 Power의 자리로
    세지 않는다."""
    from gates.name_exposure import detect_spans

    text = "Humans crave power. Power's blood spills."

    assert [start for _, start, _ in detect_spans(text, ["Power"])] == [13, 20]
    assert [start for _, start, _ in detect_spans(text, ["Power"], cased={"Power"})] == [20]
