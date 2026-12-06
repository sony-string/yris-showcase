"""제조법 장부 — 프롬프트가 바뀌면 재생성 의도(세대 상향 또는 비용 전용)를 적기 전까지 실패한다.

번역 축은 system 프롬프트에 더해 user 쪽 고정 문구(등재 용어 규칙·수리 지적 슬롯·문단 노트)와 원천 밖
이름 재번역 노트를 본다. 심판 루브릭은 조립 프롬프트 전문 + 퓨샷의 해시, 압축은 카드 프롬프트 + 블록 의미
카탈로그다. 능력 설명 압축·절 재작성 수리·의미 누수 자문 프롬프트는 뷰 해시에 든 적이 없는 축이라 장부
밖이다(자문은 자기 식별 키가 프롬프트 버전을 담는다).

입력 해시에서 제조법을 뺐으므로, 프롬프트를 고쳐도 기존 뷰는 그대로 남는다. 그 변경이 산출을 바꾸려는
것이었는데 세대를 안 올렸다면 옛 산출이 조용히 게시된 채 남는다(침묵 스테일). 그래서 프롬프트 버전
(콘텐츠 해시)이 장부의 마지막 줄과 다르면 여기서 멈추고, 고친 사람이 둘 중 하나를 고르게 한다:

  · 산출을 바꾸려는 변경 → `RecipeStep(..., change=CHANGE_OUTPUT)` + 그 축의 세대 상수 +1
    (그 축을 쓰는 뷰 전량이 다시 만들어진다 — 비용 경고)
  · 비용만 줄이는 변경 → `RecipeStep(..., change=CHANGE_COST_ONLY)`, 세대 그대로(새 뷰부터 적용)
"""

from __future__ import annotations

import hashlib
import itertools

import pytest
from harness.vocab import Layer, Mode
from llm import prompts_process
from llm.block_catalog import CATALOG_VERSION
from llm.prompts_harness import HarnessPromptStore
from llm.prompts_materialize import LOCALIZE_PROMPT_VERSION, LOCALIZE_USER_PROMPT_VERSION
from pipeline.materialize.gates import UNSOURCED_KO_NOTE
from pipeline.materialize.recipe import (
    AXIS_COMPACTION,
    AXIS_RUBRIC,
    AXIS_TRANSLATION,
    CHANGE_BASELINE,
    CHANGE_COST_ONLY,
    CHANGE_OUTPUT,
    GENERATIONS,
    RECIPE_LEDGER,
    V120,
    CurrentRecipe,
    build_record,
    compaction_prompt_version,
    outdated_axes,
    recipe_origin,
    translation_prompt_version,
)

_AXES = (AXIS_TRANSLATION, AXIS_COMPACTION, AXIS_RUBRIC)


def _current_prompt_versions() -> dict[str, str]:
    """운영 조립이 쓰는 그대로의 프롬프트 버전(`pipeline.assembly`의 `RenderPrompts` 구성과 같은 값)."""
    return {
        AXIS_TRANSLATION: translation_prompt_version(
            LOCALIZE_PROMPT_VERSION,
            LOCALIZE_USER_PROMPT_VERSION,
            hashlib.sha256(UNSOURCED_KO_NOTE.encode("utf-8")).hexdigest()[:16],
        ),
        AXIS_COMPACTION: compaction_prompt_version(
            (prompts_process.SUMMARY_COMPACT_CARDS.version, CATALOG_VERSION)
        ),
        AXIS_RUBRIC: HarnessPromptStore().version(Layer.VIEW, Mode.WHOLE_VIEW),
    }


def _steps(axis: str):
    return [step for step in RECIPE_LEDGER if step.axis == axis]


@pytest.mark.parametrize("axis", _AXES, ids=list(_AXES))
def test_a_prompt_change_must_declare_its_regeneration_intent(axis) -> None:
    """프롬프트 버전이 장부 마지막 줄과 다르면 실패한다 — 세대 상향인지 비용 전용인지 적어야 지나간다."""
    latest = _steps(axis)[-1]
    current = _current_prompt_versions()[axis]
    assert current == latest.prompt_version, (
        f"{axis} 프롬프트가 바뀌었다({latest.prompt_version[:16]} → {current[:16]}). "
        "`pipeline/materialize/recipe.py`의 RECIPE_LEDGER에 한 줄을 더하라 — 산출을 바꾸려는 변경이면 "
        "CHANGE_OUTPUT + 그 축 세대 상수 +1(그 축을 쓰는 뷰 전량 재생성), 비용만 줄이는 변경이면 "
        "CHANGE_COST_ONLY(세대 그대로 — 새 뷰부터 적용)."
    )


@pytest.mark.parametrize("axis", _AXES, ids=list(_AXES))
def test_the_ledger_generations_follow_the_declared_intent(axis) -> None:
    """출발점은 baseline, 산출 변경은 세대 +1, 비용 전용은 세대 그대로 — 마지막 줄이 지금 세대다."""
    steps = _steps(axis)
    assert steps and steps[0].change == CHANGE_BASELINE
    for before, after in itertools.pairwise(steps):
        assert after.change in (CHANGE_OUTPUT, CHANGE_COST_ONLY), after
        expected = before.generation + 1 if after.change == CHANGE_OUTPUT else before.generation
        assert after.generation == expected, after
        assert after.note, after  # 무엇을 왜 바꿨는지 한 줄
    assert steps[-1].generation == GENERATIONS[axis]


def test_the_v120_recipe_is_the_ledger_baseline() -> None:
    """정의 교체 이전 행을 알아보는 v1.2.0 운영 제조법 = 장부의 출발점(같은 값이 두 곳에서 갈리지 않게)."""
    baseline = {step.axis: step.prompt_version for step in RECIPE_LEDGER if step.change == CHANGE_BASELINE}
    # 번역 축 장부는 system에 user 고정 문구·재번역 노트까지 본다 — 옛 산식이 담던 것은 그중 system 버전이다.
    assert baseline[AXIS_TRANSLATION].split("|")[0] == V120.localize
    assert baseline[AXIS_COMPACTION] == compaction_prompt_version(V120.compaction)
    assert baseline[AXIS_RUBRIC] == V120.judge


def test_outdated_axes_name_what_was_built_with_another_recipe() -> None:
    current = CurrentRecipe(translation="m2|p2", compaction="m|c", rubric="j|r")
    record = build_record(
        translation=["m2|p2", "m1|p1"], compaction="m|c", rubric="j|r-old", k_view=2
    )
    assert outdated_axes(record, current) == (AXIS_TRANSLATION, AXIS_RUBRIC)
    fresh = build_record(translation=["m2|p2"], compaction="m|c", rubric="j|r", k_view=2)
    assert outdated_axes(fresh, current) == ()


def test_a_repair_tier_translation_made_with_the_current_prompt_is_not_an_old_recipe() -> None:
    """수리 번역 보존분은 수리 티어 출처로 적힌다 — 지금 제조법의 두 티어 중 하나면 옛 제조법이 아니다."""
    current = CurrentRecipe(
        translation="flash|p2", compaction="m|c", rubric="j|r", translation_repair="terra|p2"
    )
    repaired = build_record(translation=["flash|p2", "terra|p2"], compaction="m|c", rubric="j|r")
    assert outdated_axes(repaired, current) == ()
    stale_repair = build_record(translation=["flash|p2", "terra|p1"], compaction="m|c", rubric="j|r")
    assert outdated_axes(stale_repair, current) == (AXIS_TRANSLATION,)


def test_a_record_less_row_reads_as_built_with_the_v120_recipe() -> None:
    """제조 기록이 없는 옛 판은 v1.2.0 운영 제조법으로 만든 판이다 — 그 뒤 제조법이 바뀌었으면 옛 제조법."""
    same = CurrentRecipe(
        translation=V120.translation_origin,
        compaction=V120.compaction_origin,
        rubric=V120.rubric_origin,
    )
    assert outdated_axes({}, same) == ()
    moved = CurrentRecipe(
        translation=recipe_origin(V120.generation_model, "new-localize"),
        compaction=V120.compaction_origin,
        rubric=V120.rubric_origin,
    )
    assert outdated_axes({}, moved) == (AXIS_TRANSLATION,)
