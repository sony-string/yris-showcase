"""승격 애칭 인물의 본명 — 공개 전 회차에는 [???] 대신 이미 공개된 애칭으로 대체한다.

츠가이 「Dera」는 출연 목록 「Ryuu Tadera」의 일반 별칭으로 본명 일치에 올랐지만, 본명 명단 행 「타데라 류」
(공개 3화)는 애칭 엔티티와 저장 연결이 없다(글로서리가 일부러 잇지 않는다). 그래서 공개된 짧은 이름 대체가
그 행을 몰라 1~2화의 「Ryuu Tadera」가 [???]가 됐다. 출연 목록이 같은 사람의 정체 아닌 별칭으로 적었고
애칭이 이미 공개됐으니, 그 자리를 애칭으로 쓴다 — 원어 뷰 게이트와 번역 뒤 게이트가 같은 결과다.
"""

from __future__ import annotations

import pytest
from pipeline.cast import CastMember, build_cast_gate
from pipeline.materialize.gates import apply_gate1, apply_gate2, grounded_surfaces, masked_name_surfaces
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import BLOCK_CLUE_BOARD, LANG_EN, LANG_KO, EntityNameRow, ViewKey
from pipeline.materialize.node import RenderPrompts, assemble_translated_view, assemble_view
from pipeline.process.models import NameSource

from tests.support.materialize import (
    FixtureLlm,
    InMemoryMaterializeRepo,
    delta,
    entity_name,
    glossary,
    name_policy,
)
from tests.test_materialize_node import _config

_ANIME = 102
_DERA = f"{_ANIME}:character:dera"
_MODEL_ID = (("generation", "gemini-3.5-flash"), ("scoring", "gemini-3.1-pro"))
_PROMPTS = RenderPrompts(localize="p1")


def _cast(*, spoiler: bool = False) -> list[CastMember]:
    ryuu = (
        CastMember(f"{_ANIME}:character:ryuu-tadera", "Ryuu Tadera", "SUPPORTING", (), ("Dera",))
        if spoiler
        else CastMember(f"{_ANIME}:character:ryuu-tadera", "Ryuu Tadera", "SUPPORTING", ("Dera (デラ)",))
    )
    return [ryuu, CastMember(f"{_ANIME}:character:ken-tadera", "Ken Tadera", "SUPPORTING")]


def _policy(*, dera_reveal: int = 1):
    return [
        name_policy(
            "타데라 류", "타데라 류", reveal_start=3, anime_id=_ANIME, source=NameSource.SUBTITLE,
            surfaces=("Ryuu Tadera", "Tadera Ryuu", "타데라 류"),
        ),
        name_policy(
            "타데라 켄", "타데라 켄", reveal_start=None, anime_id=_ANIME, source=NameSource.ROSTER,
            surfaces=("Ken Tadera", "Tadera Ken", "타데라 켄"),
        ),
        name_policy(_DERA, "Dera", reveal_start=dera_reveal, anime_id=_ANIME, surfaces=("Dera",)),
    ]


def _names(lang: str, *, dera_reveal: int = 1):
    if lang == LANG_EN:
        return [entity_name(_DERA, "Dera", reveal=dera_reveal, lang=LANG_EN, anime_id=_ANIME)]
    # 운영 이름 행은 한국어 표기 행에도 원어 표면을 싣는다(`surface_en` — 레지스트리 표시명).
    return [
        EntityNameRow(
            entity_id=_DERA, anime_id=_ANIME, lang=LANG_KO, surface="데라", reveal_episode=dera_reveal,
            surface_en="Dera",
        )
    ]


def _surfaces(n: int, lang: str, *, spoiler: bool = False, dera_reveal: int = 1):
    gate = build_cast_gate(_cast(spoiler=spoiler), {_DERA: ("Dera",)}, min_match_ratio=0.5)
    names = _names(lang, dera_reveal=dera_reveal)
    return masked_name_surfaces(_policy(dera_reveal=dera_reveal), n, entity_names=names, cast_gate=gate)


@pytest.mark.parametrize(
    "text",
    ["Ryuu Tadera opens the gate.", "Tadera Ryuu opens the gate.", "Ryuu Tadera's gate opens."],
    ids=["given-family", "family-given", "possessive"],
)
@pytest.mark.parametrize("n", [1, 2], ids=["ep1", "ep2"])
def test_real_name_before_its_reveal_becomes_the_revealed_nickname(text: str, n: int) -> None:
    for lang in (LANG_EN, LANG_KO):
        out = apply_gate1({"d": text}, masked_surfaces=_surfaces(n, lang)).payload["d"]
        assert "Tadera" not in out and "Ryuu" not in out and "[???]" not in out
        assert out.startswith("Dera")


def test_the_real_name_row_and_the_nickname_are_the_only_pair() -> None:
    """대체 표는 본명 명단 행의 표면 → 애칭뿐이다. 다른 가족(「Ken Tadera」)은 토큰 그대로다."""
    assert dict(_surfaces(1, LANG_EN).fallbacks) == {"Ryuu Tadera": "Dera", "Tadera Ryuu": "Dera"}
    assert dict(_surfaces(1, LANG_KO).fallbacks) == {
        "Ryuu Tadera": "Dera", "Tadera Ryuu": "Dera", "타데라 류": "데라",
    }
    out = apply_gate1({"d": "Ken Tadera and Ryuu Tadera."}, masked_surfaces=_surfaces(1, LANG_EN)).payload
    assert out["d"] == "[???] and Dera."


def test_post_translation_gate_uses_the_same_nickname() -> None:
    """번역 뒤 게이트 — 번역 산출에 남은 본명 한국어 표기도 애칭 표기로 바뀌고 조사는 새 이름에 맞춘다."""
    source = "Ryuu Tadera opens the gate."
    surfaces = _surfaces(1, LANG_KO)
    gated = apply_gate1({"d": source}, masked_surfaces=surfaces)
    g2 = apply_gate2(
        {"d": "타데라 류는 문을 연다."},
        masked_surfaces=grounded_surfaces(surfaces, source),
        glossary_rows=[],
        gate1_masked_surfaces=gated.masked_surfaces,
    )
    assert g2.payload["d"] == "데라는 문을 연다."


def test_from_the_real_name_reveal_the_text_stays() -> None:
    for lang in (LANG_EN, LANG_KO):
        surfaces = _surfaces(3, lang)
        assert surfaces.fallbacks == ()
        out = apply_gate1({"d": "Ryuu Tadera opens the gate."}, masked_surfaces=surfaces).payload["d"]
        assert out == "Ryuu Tadera opens the gate."


def test_a_nickname_not_yet_revealed_keeps_the_mask_token() -> None:
    """애칭 자신이 아직 공개 전(2화 공개)이면 1화에는 쓸 이름이 없다 — 토큰 그대로."""
    surfaces = _surfaces(1, LANG_EN, dera_reveal=2)
    assert surfaces.fallbacks == ()
    out = apply_gate1({"d": "Ryuu Tadera opens the gate."}, masked_surfaces=surfaces).payload["d"]
    assert out == "[???] opens the gate."


def test_an_identity_alias_is_never_used_in_place_of_the_real_name() -> None:
    """출연 목록이 「Dera」를 정체 별칭으로 적었으면 승격되지 않는다 — 가면과 본명을 잇는 대체가 없다."""
    for lang in (LANG_EN, LANG_KO):
        surfaces = _surfaces(1, lang, spoiler=True)
        assert surfaces.fallbacks == ()
        out = apply_gate1({"d": "Ryuu Tadera opens the gate."}, masked_surfaces=surfaces).payload["d"]
        assert out == "[???] opens the gate."


def test_an_identity_alias_beside_the_real_name_blocks_the_nickname() -> None:
    """같은 항목에 그 인물의 정체 별칭이 함께 나오면 애칭으로 바꾸지 않는다 — 가면과 애칭이 이어진다."""
    members = [
        CastMember(
            f"{_ANIME}:character:ryuu-tadera", "Ryuu Tadera", "SUPPORTING", ("Dera (デラ)",), ("Hooded Man",)
        ),
        CastMember(f"{_ANIME}:character:ken-tadera", "Ken Tadera", "SUPPORTING"),
    ]
    gate = build_cast_gate(members, {_DERA: ("Dera",)}, min_match_ratio=0.5)
    surfaces = masked_name_surfaces(_policy(), 1, entity_names=_names(LANG_EN), cast_gate=gate)
    assert dict(surfaces.fallback_guards) == {"Ryuu Tadera": ("Hooded Man",), "Tadera Ryuu": ("Hooded Man",)}
    out = apply_gate1(
        {"items": [{"title": "Hooded Man", "description": "Ryuu Tadera."}, {"description": "Ryuu Tadera."}]},
        masked_surfaces=surfaces,
    ).payload["items"]
    assert [item["description"] for item in out] == ["[???].", "Dera."]


def test_a_partial_parallel_mention_of_the_real_name_stays_masked() -> None:
    """병렬 구문이 이름 낱말만 잡은 구간(「Ryuu and Ken Tadera」의 「Ryuu」)은 애칭이 아니라 토큰이다."""
    out = apply_gate1({"d": "Ryuu and Ken Tadera argue."}, masked_surfaces=_surfaces(1, LANG_EN)).payload["d"]
    assert "Ryuu" not in out and "Tadera" not in out and "Dera" not in out


def _repo(text: str, n: int) -> InMemoryMaterializeRepo:
    return InMemoryMaterializeRepo(
        deltas=[
            delta(
                "d1", block=BLOCK_CLUE_BOARD, n=n, anime_id=_ANIME,
                payload={"clue": [{"title": "Key", "description": text}]},
            )
        ],
        names=[*_names(LANG_EN), *_names(LANG_KO)],
        cast_rows=_cast(),
        glossary_rows=[
            glossary(_DERA, "Dera", display_ko="데라", anime_id=_ANIME, match_stage="transliteration")
        ],
        policy_rows=_policy(),
    )


def test_assembled_original_and_translated_views_agree_on_the_nickname() -> None:
    """조립 경로 그대로 — 원어 뷰는 「Dera」, 번역기는 「Dera」만 받고, 번역 뷰는 「데라」다."""
    text = "Ryuu Tadera opens the gate."
    repo = _repo(text, 1)
    en = assemble_view(
        ViewKey(_ANIME, 1, LANG_EN, BLOCK_CLUE_BOARD), repo=repo, config=_config(),
        localizer=Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        model_identity=_MODEL_ID, render_prompts=_PROMPTS,
    )
    assert en.record.payload["view"]["clue"][0]["description"] == "Dera opens the gate."
    llm = FixtureLlm(table={"Dera opens the gate.": "데라가 문을 연다."}, default="번역:")
    ko = assemble_translated_view(
        ViewKey(_ANIME, 1, LANG_KO, BLOCK_CLUE_BOARD), repo=repo, config=_config(),
        localizer=Localizer(llm, model="gemini-3.5-flash"),
        model_identity=_MODEL_ID, render_prompts=_PROMPTS,
    )
    assert ko.record.payload["view"]["clue"][0]["description"] == "데라가 문을 연다."
    assert not any("Tadera" in call or "Ryuu" in call for call in llm.calls)
