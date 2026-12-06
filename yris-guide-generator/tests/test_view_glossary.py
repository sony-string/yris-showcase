"""뷰 글로서리 — 승격 애칭 인물의 본명 표기 행이 번역 입력에 그 이름 행의 공개 회차부터 실린다.

츠가이 「Dera」는 출연 목록 「Ryuu Tadera」의 애칭 별칭으로 본명 일치에 올라, 글로서리 단계가 그 인물을
로스터와 잇지 않는다(잇으면 「타데라 류」 행이 애칭의 1화를 물려받는다). 그래서 글로서리에 「Dera → 데라」만
있어 번역기가 「Ryu Tadera」의 「Tadera」에 「데라」를 대어 「류 데라」로 옮겼다. 본명 표기 행은 그 이름 행
자신의 공개 회차(3화)를 따라 주입되고, 주입 목록은 긴 원어부터 싣는다.
"""

from __future__ import annotations

from pipeline.cast import CastMember, build_cast_gate
from pipeline.materialize.localize import Localizer, TranslationCache, promoted_real_name_rows
from pipeline.materialize.models import BLOCK_CLUE_BOARD, LANG_EN, LANG_KO, ViewKey
from pipeline.materialize.node import RenderPrompts, assemble_translated_view, assemble_view, view_glossary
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


def _cast() -> list[CastMember]:
    return [
        CastMember(f"{_ANIME}:character:ryuu-tadera", "Ryuu Tadera", "SUPPORTING", ("Dera (デラ)",)),
        CastMember(f"{_ANIME}:character:ken-tadera", "Ken Tadera", "SUPPORTING"),
    ]


def _policy():
    return [
        name_policy(
            "타데라 류", "타데라 류", reveal_start=3, anime_id=_ANIME, source=NameSource.SUBTITLE,
            surfaces=("Ryuu Tadera", "Tadera Ryuu", "타데라 류"),
        ),
        name_policy(
            "타데라 켄", "타데라 켄", reveal_start=None, anime_id=_ANIME, source=NameSource.ROSTER,
            surfaces=("Ken Tadera", "Tadera Ken", "타데라 켄"),
        ),
        name_policy(_DERA, "Dera", reveal_start=1, anime_id=_ANIME, surfaces=("Dera",)),
    ]


def _repo(text: str, n: int) -> InMemoryMaterializeRepo:
    return InMemoryMaterializeRepo(
        deltas=[
            delta(
                "d1", block=BLOCK_CLUE_BOARD, n=n, anime_id=_ANIME,
                payload={"clue": [{"title": "Key", "description": text}]},
            )
        ],
        names=[
            entity_name(_DERA, "Dera", reveal=1, lang=LANG_EN, anime_id=_ANIME),
            entity_name(_DERA, "데라", reveal=1, lang=LANG_KO, anime_id=_ANIME),
        ],
        cast_rows=_cast(),
        glossary_rows=[
            glossary(_DERA, "Dera", display_ko="데라", anime_id=_ANIME, match_stage="transliteration")
        ],
        policy_rows=_policy(),
    )


def _translation_prompts(text: str, n: int, cache: TranslationCache | None = None) -> list[str]:
    """원어 판을 조립한 뒤 번역 판을 조립해 번역기가 받은 user 메시지들을 돌려준다."""
    repo = _repo(text, n)
    key = ViewKey(_ANIME, n, LANG_KO, BLOCK_CLUE_BOARD)
    assemble_view(
        ViewKey(_ANIME, n, LANG_EN, BLOCK_CLUE_BOARD), repo=repo, config=_config(),
        localizer=Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        model_identity=_MODEL_ID, render_prompts=_PROMPTS,
    )
    llm = FixtureLlm(default="번역:")
    assemble_translated_view(
        key, repo=repo, config=_config(), localizer=Localizer(llm, model="gemini-3.5-flash"),
        model_identity=_MODEL_ID, render_prompts=_PROMPTS, translation_cache=cache,
    )
    return llm.calls


def test_translation_input_carries_the_real_name_row_from_its_own_reveal_episode() -> None:
    """3화 번역 입력에는 「Ryuu Tadera => 타데라 류」가 애칭 행보다 먼저 실린다. 1~2화에는 없다 — 그 이름 행이
    3화에 열리고, 애칭 행의 1화를 물려받지 않는다."""
    text = "Dera opens the gate of the Tadera house."
    third = [call for call in _translation_prompts(text, 3) if text in call]
    assert third and "Ryuu Tadera => 타데라 류" in third[0]
    assert third[0].index("Ryuu Tadera => 타데라 류") < third[0].index("Dera => 데라")
    for n in (1, 2):
        calls = [call for call in _translation_prompts(text, n) if text in call]
        assert calls and "Dera => 데라" in calls[0]
        assert all("타데라 류" not in call for call in calls)


def test_a_cached_translation_that_misses_the_real_name_is_translated_again() -> None:
    """이미 「류 데라」로 옮겨져 캐시에 든 「Ryu Tadera」 — 장음을 접은 철자도 본명 표기 행의 원어라, 3화
    조립은 그 캐시를 등재 이전 번역으로 보고 본명 표기를 실어 다시 옮긴다."""
    text = "Dera follows Ryu Tadera."
    cache = TranslationCache()
    cache.put(text, "데라가 류 데라를 따른다.")
    calls = [call for call in _translation_prompts(text, 3, cache) if text in call]
    assert calls and "Ryu Tadera => 타데라 류" in calls[0]


def test_view_glossary_adds_the_real_name_rows_only_for_translated_lanes() -> None:
    """명단 이름 행의 라틴 표면과 그 장음을 접은 철자(「Ryu Tadera」)가 그 행의 한국어 표시명으로 실린다."""
    repo = _repo("Dera.", 3)
    added = [row for row in view_glossary(repo, _config(), _ANIME, LANG_KO) if row.entity_id == "타데라 류"]
    assert [(row.surface_en, row.display_ko) for row in added] == [
        ("Ryuu Tadera", "타데라 류"),
        ("Tadera Ryuu", "타데라 류"),
        ("Ryu Tadera", "타데라 류"),
        ("Tadera Ryu", "타데라 류"),
    ]
    assert all(row.entity_id != "타데라 류" for row in view_glossary(repo, _config(), _ANIME, LANG_EN))


def _gate(surfaces):
    return build_cast_gate(_cast(), surfaces, min_match_ratio=0.5)


def test_real_name_rows_need_a_promoted_alias_and_exactly_one_roster_name_row() -> None:
    """별칭이 본명으로 올라오지 않았거나(본명 엔티티가 따로 있다), 출연 목록 본명과 맞는 명단 이름 행이 없거나
    둘이면 만들지 않는다. 같은 원어를 이미 가진 글로서리 행이 있으면 그 행이 권위다."""
    promoted = _gate({_DERA: ("Dera",)})
    assert promoted_real_name_rows([], _policy(), promoted, anime_id=_ANIME, lang=LANG_KO)

    real_too = _gate({_DERA: ("Dera",), f"{_ANIME}:character:ryuu": ("Ryuu Tadera",)})
    assert promoted_real_name_rows([], _policy(), real_too, anime_id=_ANIME, lang=LANG_KO) == ()
    assert promoted_real_name_rows([], _policy(), None, anime_id=_ANIME, lang=LANG_KO) == ()

    no_row = [row for row in _policy() if row.name_key != "타데라 류"]
    assert promoted_real_name_rows([], no_row, promoted, anime_id=_ANIME, lang=LANG_KO) == ()
    twin = name_policy(
        "타데라 류우", "타데라 류우", reveal_start=1, anime_id=_ANIME, source=NameSource.ROSTER,
        surfaces=("Ryuu Tadera", "타데라 류우"),
    )
    assert promoted_real_name_rows([], [*_policy(), twin], promoted, anime_id=_ANIME, lang=LANG_KO) == ()

    owned = [glossary("x:ryuu", "Ryuu Tadera", display_ko="타데라 류", anime_id=_ANIME)]
    rows = promoted_real_name_rows(owned, _policy(), promoted, anime_id=_ANIME, lang=LANG_KO)
    assert [row.surface_en for row in rows] == ["Tadera Ryuu", "Ryu Tadera", "Tadera Ryu"]


def test_localize_prompt_lists_longer_glossary_sources_first() -> None:
    from llm.prompts_materialize import localize_user_prompt

    terms = {"Dera": "데라", "Ryuu Tadera": "타데라 류", "Ken": "켄"}
    user = localize_user_prompt("Dera and Ryu Tadera", terms)
    assert "[glossary] Ryuu Tadera => 타데라 류; Dera => 데라; Ken => 켄" in user


def _inject_rows(text: str, n: int) -> list[tuple[str, ...]]:
    """원어 판을 조립한 뒤 번역 판 입력 해시 성분 가운데 주입 규칙 행만 돌려준다(LLM 0)."""
    from pipeline.materialize.node import translated_components

    repo = _repo(text, n)
    assemble_view(
        ViewKey(_ANIME, n, LANG_EN, BLOCK_CLUE_BOARD), repo=repo, config=_config(),
        localizer=Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        model_identity=_MODEL_ID, render_prompts=_PROMPTS,
    )
    components = translated_components(
        ViewKey(_ANIME, n, LANG_KO, BLOCK_CLUE_BOARD), repo=repo, config=_config(),
        model_identity=_MODEL_ID, render_prompts=_PROMPTS,
    )
    assert components is not None
    return [row for row in components.prefix_masking if row[0] == "inject"]


def test_the_real_name_row_moves_the_translated_view_hash_from_its_reveal_episode() -> None:
    """본명 표기 행은 결정적이라 한국어 뷰 해시의 주입 성분에 실린다 — 그 행이 생기면 이미 「류 데라」로
    옮겨진 3화 이후 뷰가 다음 잡에서 다시 만들어진다. 같은 원문의 애칭 행(LLM 음차)은 계속 빠진다. 1~2화는
    번역 콜이 그 행을 주입하지 않으므로(공개 전 이름) 원문에 본명이 있어도 성분에 없다."""
    text = "Dera follows Ryu Tadera to the Ryuu Tadera house."
    assert _inject_rows(text, 3) == [
        ("inject", "Ryu Tadera", "타데라 류"),
        ("inject", "Ryuu Tadera", "타데라 류"),
    ]
    for n in (1, 2):
        assert _inject_rows(text, n) == []
    # 원문이 본명을 안 부르는 뷰는 등재가 무엇이든 산출이 같다 — 성분도 비어 있다.
    assert _inject_rows("Dera opens the gate.", 3) == []
