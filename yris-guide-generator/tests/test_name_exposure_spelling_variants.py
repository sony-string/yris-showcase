"""이름 가림의 철자 변형 축 — 정책 표면과 낱말마다 철자 키가 같은 본문 구간을 같은 이름으로 가린다.

정책은 한 소스의 철자만 싣는다(출연 목록 「Ryuu Tadera」). 본문이 「Ryu Tadera」로 부르면 매처가 그 이름을
못 봐 공개 전 회차에 게시됐다. 과차단 안전장치(짧은 한 낱말 제외·공개 표면과 키 겹침 제외·이름 꼴)를 함께
단정한다.
"""

from __future__ import annotations

import pytest
from gates.name_exposure import (
    MASK_TOKEN,
    NameExposurePolicyTable,
    spelling_key,
    spelling_variant_hits,
    spelling_variant_index,
)
from pipeline.materialize.gates import apply_gate1, injectable_glossary, masked_name_surfaces
from pipeline.materialize.models import GlossaryRow
from pipeline.process.models import NamePolicyRow, NameSource

_ANIME = 102


def _tadera_rows(*extra: NamePolicyRow) -> list[NamePolicyRow]:
    return [
        NamePolicyRow(
            _ANIME, "타데라 류", "타데라 류", reveal_start=3, source=NameSource.SUBTITLE,
            surfaces=("Ryuu Tadera", "Tadera Ryuu", "타데라 류"),
        ),
        NamePolicyRow(
            _ANIME, f"{_ANIME}:character:dera", "Dera", reveal_start=1, source=NameSource.REGISTRY,
            surfaces=("Dera",),
        ),
        *extra,
    ]


def _gate1(text: str, rows: list[NamePolicyRow], boundary_n: int) -> str:
    return apply_gate1({"d": text}, masked_surfaces=masked_name_surfaces(rows, boundary_n)).payload["d"]


@pytest.mark.parametrize(
    ("word", "variant"),
    [
        ("Ryuu", "Ryu"),
        ("Ryū", "Ryu"),
        ("Souichirou", "Soichiro"),
        ("Ackermann", "Ackerman"),
        ("Reno", "Leno"),
    ],
    ids=["double-u", "macron", "ou-long-vowels", "double-consonant", "l-r"],
)
def test_spelling_key_folds_long_vowels_double_consonants_and_l_r(word: str, variant: str) -> None:
    assert spelling_key(word) == spelling_key(variant)


def test_spelling_key_keeps_different_sounds_apart() -> None:
    assert spelling_key("Tadera") != spelling_key("Dera")
    assert spelling_key("Yeager") != spelling_key("Jaeger")


def test_gate1_masks_a_spelling_variant_of_a_masked_name_before_its_reveal() -> None:
    """정책 표면은 「Ryuu Tadera」뿐인데 본문이 「Ryu Tadera」로 부른다 — 공개 전(2화)엔 가리고 3화엔 둔다.
    공개된 애칭 「Dera」와 소유격·마크론 변형도 함께 본다."""
    text = "Ryu Tadera guides Yuru. Dera follows Ryū Tadera's lead."
    assert _gate1(text, _tadera_rows(), 2) == f"{MASK_TOKEN} guides Yuru. Dera follows {MASK_TOKEN} lead."
    assert _gate1(text, _tadera_rows(), 3) == text


def test_gate1_reports_the_variant_it_masked() -> None:
    masked = masked_name_surfaces(_tadera_rows(), 2)
    result = apply_gate1({"d": "Ryu Tadera arrives."}, masked_surfaces=masked)
    assert result.masked_surfaces == ("Ryu Tadera",)


def test_variant_is_not_masked_when_its_key_matches_a_surface_revealed_for_another_person() -> None:
    """공개된 다른 인물의 표면이 같은 철자 키를 가지면(「Ryu Tadera」) 그 키는 쓰지 않는다 — 공개된 사람을
    부른 것일 수 있다. 가린 표면 그대로의 등장은 기존 매처가 계속 가린다."""
    other = NamePolicyRow(
        _ANIME, "타데라 류우", "타데라 류우", reveal_start=1, source=NameSource.ROSTER,
        surfaces=("Ryu Tadera", "타데라 류우"),
    )
    masked = masked_name_surfaces(_tadera_rows(other), 2)
    assert ("ryu", "tadera") not in {key for key, _ in masked.spelling_variants}
    assert _gate1("Ryu Tadera arrives.", _tadera_rows(other), 2) == "Ryu Tadera arrives."
    assert _gate1("Ryuu Tadera arrives.", _tadera_rows(other), 2) == f"{MASK_TOKEN} arrives."


def test_variant_axis_ignores_short_single_words_but_takes_long_ones() -> None:
    """키 6자 미만 한 낱말(「Yuuki」→「Yuki」)은 다른 이름·보통 낱말과 겹치기 쉬워 쓰지 않는다. 긴 한 낱말
    (「Soushirou」→「Soshiro」)은 쓴다."""
    index = spelling_variant_index(["Yuuki", "Soushirou"], ())
    assert [surface for _, surface in index] == ["Soushirou"]
    assert spelling_variant_hits("Yuki and Soshiro meet.", index) == [("Soshiro", "Soushirou")]


def test_variant_axis_needs_name_shaped_words_and_skips_the_surface_itself() -> None:
    """표면 낱말이 대문자면 본문도 대문자여야 하고, 숫자가 붙은 낱말·줄을 넘는 구간은 이름이 아니다. 표면과
    접힘까지 같은 구간은 기존 매처의 몫이라 더하지 않는다."""
    index = spelling_variant_index(["Ryuu Tadera"], ())
    assert spelling_variant_hits("the ryu tadera style", index) == []
    assert spelling_variant_hits("Ryu2 Tadera", index) == []
    assert spelling_variant_hits("Ryu\nTadera", index) == []
    assert spelling_variant_hits("RYUU TADERA and Ryuu Tadera", index) == []
    assert spelling_variant_hits("Ryu-Tadera", index) == [("Ryu-Tadera", "Ryuu Tadera")]


def test_two_masked_people_sharing_a_key_still_mask_the_variant() -> None:
    """가려진 사람끼리 키가 같으면 막지 않는다 — 어느 쪽 이름이든 이 회차에 가려야 한다."""
    index = spelling_variant_index(["Ryuu Tadera", "Ryu Taderra"], ())
    assert spelling_variant_hits("Ryu Tadera", index) == [("Ryu Tadera", "Ryu Taderra")]


def test_prose_leaks_counts_a_spelling_variant_as_a_leak() -> None:
    """요약 게이트의 검출 축도 같은 구간을 누출로 센다 — 치환이 가리는 것은 검출도 잡는다."""
    table = NameExposurePolicyTable.from_rows(_tadera_rows())
    assert table.prose_leaks("Ryu Tadera guides Yuru.", _ANIME, boundary_n=2) == ["Ryuu Tadera"]
    assert table.prose_leaks("Ryu Tadera guides Yuru.", _ANIME, boundary_n=3) == []
    assert table.prose_leaks("Dera guides Yuru.", _ANIME, boundary_n=2) == []


def test_injection_drops_a_glossary_row_spelled_as_a_variant_of_a_masked_name() -> None:
    """가리는 이름의 다른 철자로 등재된 원어 행도 번역 주입에서 뺀다 — 같은 이름의 한국어 표기를 일러 준다."""
    rows = [
        GlossaryRow(entity_id="x:ryu", anime_id=_ANIME, lang="ko", surface_en="Ryu Tadera", display_ko="류"),
        GlossaryRow(entity_id="x:dera", anime_id=_ANIME, lang="ko", surface_en="Dera", display_ko="데라"),
    ]
    kept = injectable_glossary(rows, masked_name_surfaces(_tadera_rows(), 2))
    assert [row.entity_id for row in kept] == ["x:dera"]
    assert len(injectable_glossary(rows, masked_name_surfaces(_tadera_rows(), 3))) == 2


def test_grounding_keeps_a_name_group_whose_variant_spelling_is_in_the_source() -> None:
    """번역 뒤 게이트의 원문 근거 판정 — 원문이 다른 철자로 불러도 그 이름 묶음(한국어 표기 포함)이 남는다."""
    masked = masked_name_surfaces(_tadera_rows(), 2)
    assert "타데라 류" in masked.grounded_in("Ryu Tadera guides Yuru.").prose
    assert "타데라 류" not in masked.grounded_in("Dera guides Yuru.").prose


_OSHI = 7


def _sugano_row(source: NameSource = NameSource.ROSTER) -> NamePolicyRow:
    """운영 최애의 아이 명단 행 그대로 — 공개 근거를 못 찾은 sentinel(원천은 1화부터 「Ryosuke Sugano」)."""
    return NamePolicyRow(
        _OSHI, "스가노 료스케", "스가노 료스케", reveal_start=None, source=source,
        auto_activated=True, surfaces=("Ryousuke Sugano", "Sugano Ryousuke", "스가노 료스케"),
        reveal_basis=None,
    )


@pytest.mark.parametrize("source", [NameSource.ROSTER, NameSource.SUBTITLE], ids=["roster", "subtitle"])
def test_unevidenced_sentinel_row_does_not_mask_spelling_variants_but_keeps_its_exact_surface(
    source: NameSource,
) -> None:
    """근거 없는 sentinel 명단·자막 행은 변형 색인에 들지 않는다 — 원천이 공개한 다른 철자
    (「Ryosuke Sugano」)를 전 회차 가리지 않고, 명단 표면 그대로(「Ryousuke Sugano」)는 종전대로 가린다.
    검출 축도 같은 정의를 쓴다."""
    rows = [_sugano_row(source)]
    masked = masked_name_surfaces(rows, 5)
    assert masked.spelling_variants == ()
    text = "Ryosuke Sugano threatens Ai."
    assert apply_gate1({"d": text}, masked_surfaces=masked).payload["d"] == text
    exact = apply_gate1({"d": "Ryousuke Sugano threatens Ai."}, masked_surfaces=masked).payload["d"]
    assert exact == f"{MASK_TOKEN} threatens Ai."
    table = NameExposurePolicyTable.from_rows(rows)
    assert table.spelling_variants_at(_OSHI, 5) == ()
    assert table.prose_leaks(text, _OSHI, boundary_n=5) == []
    assert table.prose_leaks("Ryousuke Sugano threatens Ai.", _OSHI, boundary_n=5) == ["Ryousuke Sugano"]


@pytest.mark.parametrize(
    ("source", "basis", "name_key"),
    [
        (NameSource.REGISTRY, "registry", "7:character:sugano"),
        (NameSource.REGISTRY, None, "7:character:sugano"),
        (NameSource.MANUAL, "manual", "Ryousuke Sugano"),
        (NameSource.ROSTER, "link", "스가노 료스케"),
    ],
    ids=["registry-real-name", "registry-legacy-basis", "manual", "roster-with-basis"],
)
def test_sentinel_rows_with_authority_keep_masking_spelling_variants(
    source: NameSource, basis: str | None, name_key: str
) -> None:
    """레지스트리 행(가면↔본명의 본명처럼 엔티티 공개 회차가 비어 있는 이름)·어드민 수동 행·근거 열이 있는
    행의 sentinel은 의도한 가림이라 변형까지 가린다."""
    row = NamePolicyRow(
        _OSHI, name_key, "Ryousuke Sugano", reveal_start=None, source=source,
        surfaces=("Ryousuke Sugano",), reveal_basis=basis,
    )
    masked = masked_name_surfaces([row], 5)
    assert apply_gate1({"d": "Ryosuke Sugano waits."}, masked_surfaces=masked).payload["d"] == (
        f"{MASK_TOKEN} waits."
    )


def test_revealed_later_row_still_masks_its_variant_before_the_reveal() -> None:
    """공개 회차가 있는 행(츠가이 「Ryuu Tadera」 3화 공개)은 종전대로 — 2화 본문 「Ryu Tadera」를 가린다."""
    assert _gate1("Ryu Tadera arrives.", _tadera_rows(), 2) == f"{MASK_TOKEN} arrives."
    assert _gate1("Ryu Tadera arrives.", _tadera_rows(), 3) == "Ryu Tadera arrives."


def test_unevidenced_sentinel_row_does_not_block_another_rows_variant() -> None:
    """빠진 sentinel 행은 막는 쪽에도 들지 않는다 — 키가 같은 다른 미공개 행의 변형 가림을 막지 않는다."""
    sentinel = NamePolicyRow(
        _ANIME, "타데라 류우", "타데라 류우", reveal_start=None, source=NameSource.ROSTER,
        auto_activated=True, surfaces=("Ryu Taderra",),
    )
    assert _gate1("Ryu Tadera arrives.", _tadera_rows(sentinel), 2) == f"{MASK_TOKEN} arrives."
