"""절단선 **뒤** 단계가 읽는 입력 ↔ 잔여 성분 대조 — 성분 축소가 커버리지 축소가 되지 않게.

새 설계의 가장 큰 위험은 절단선 뒤에 새 입력 채널이 조용히 배선되는 것이다. 프리픽스 산출이 흡수하지
못하는 축이 다섯 개뿐이라, **여섯 번째가 생기는 순간 그것이 곧 무증상 스테일**이다 — 게시본은 달라지는데
입력 해시가 안 움직여 재물질화 판별이 「입력 동일」이라고 답한다.

그래서 원천이 아니라 **소비 인자** 쪽에 완전성 검사를 세운다. 대조 표면은 절단선 뒤 단계가 값을 받는
자리 전부다: 레인 파이프라인 필드 · 프로젝션 함수 인자 · 심판 컨텍스트 키 · 뷰층 하네스 실행 인자.
새 인자가 늘면 아래 표에 대응을 적기 전까지 실패한다.

표에 적는 대응은 다섯 갈래다.
  · 성분 이름 — 그 인자의 변화를 담는 성분(⑤~⑨)
  · `PREFIX` — 프리픽스 산출(①~④)이 이미 흡수하는 값
  · `KEY` — 뷰 키 자체(작품·경계·언어·블록)라 해시 이전에 갈린다
  · `RECIPE` — **제조법**(번역기·심판·재수리 상한). 산출을 바꿀 수 있지만 해시 성분이 아니다 — 바뀌어도
    기존 뷰를 다시 만들지 않고(새로 만드는 뷰부터 적용) 뷰별 제조 기록에 남는다. 산출을 바꾸려는
    변경이면 그 축의 산출 세대(`output_generations`)를 올린다. 프롬프트가 바뀌었는데 장부에 세대 상향도
    비용 전용 표시도 없으면 `tests/test_recipe_ledger.py`가 실패한다(침묵 스테일 차단)
  · `NOT_INPUT` — 산출을 바꿀 수 없는 값(실행 환경 상태·수집기·되돌림 재료). 이유를 함께 적는다

`NOT_INPUT`을 새로 쓸 때는 「이 값이 바뀌어도 게시본 바이트가 그대로다」가 코드로 성립해야 한다.
성립하지 않는데 적으면 이 파일이 검사가 아니라 알리바이가 된다. `RECIPE`는 그 반대다 — 게시본이 달라질
수 있다는 것을 알고 **의도적으로** 해시 밖에 두는 값이라, 새로 쓸 때는 그 축이 세대 번호와 장부를 갖는지
먼저 본다.
"""

from __future__ import annotations

import dataclasses
import inspect

import pytest
from pipeline.materialize.node import (
    LanePipeline,
    _run_view_layer_harness,
)
from pipeline.materialize.project import project

PREFIX = "PREFIX"
KEY = "KEY"
RECIPE = "RECIPE"
NOT_INPUT = "NOT_INPUT"

# ── 레인 파이프라인(resolve→gate①→localize→gate②→project 재실행 재료) ──────────
_LANE_PIPELINE: dict[str, str] = {
    "block": KEY,
    "boundary_n": KEY,
    "lang": KEY,
    # resolve 산출(표시명·이미지)은 gate① 이전 core에 앉아 프리픽스 payload 바이트가 된다.
    "resolver": PREFIX,
    "ctx": "projection_inputs",
    # 번역 주입 맵·gate② 표기 교체의 원천. 이 뷰에 닿는 규칙만 마스킹 성분이 담는다.
    "glossary": "prefix_masking",
    # 어드민이 무른 등재의 (원어, 표기). 철회는 **같은 글로서리 상태 변화의 뒷면**이라 주입 규칙이
    # 그 행만큼 줄어드는 것으로 이미 성분이 움직인다(행이 빠지면 그 규칙이 사라진다).
    "withdrawn_notations": "prefix_masking",
    # 인물 행의 은퇴 표기 — 원문이 그 짧은 이름을 부르는 뷰에서만 규칙이 마스킹 성분에 실린다.
    "retired_notations": "prefix_masking",
    "masked_surfaces": "prefix_masking",
    # 번역기(번역 프롬프트·모델) — 제조법. 산출 세대만 성분이다(번역 세대).
    "localizer": RECIPE,
    # 번역 캐시는 상류 입력이 아니라 **실행 환경 상태**다. 어느 설계로도 성분에 담을 수 없고
    # (캐시 적중 여부는 그 잡의 이력이다), 옳은 처치는 축출 명령이 그 뷰를 재물질화 후보로
    # 올리는 트리거다. 캐시가 적중하는 한 같은 원문에 같은 번역이 나오므로 게시본은 안 바뀐다.
    "cache": NOT_INPUT,
    # 수리 라운드가 실어 오는 직전 지적 — 첫 조립은 비어 있고, 값은 심판 산출에서 파생된다
    # (심판 정체성이 그 축을 담는다). 입력이 아니라 라운드 안의 되돌림 재료다.
    "repair_notes": NOT_INPUT,
    "song_links": "projection_inputs",
    # 검수자 수리 지침(재생성형 명령의 예약에 실린 값). 산출을 바꾸는 값이지만 **예약이 서 있는
    # 동안만 존재**하고, 예약이 곧 해시 판별을 우회하는 재생성 트리거다(저장 해시 미상 — 판별 ②도
    # 러너 2단 검증도 재생성으로 갈린다). 착지하면 값이 사라져 다음 판별의 입력이 아니고, 그때
    # 「입력 동일」이 참인 것이 SD-81 ②(일회성 소비·재사용 해시 축 미각인)의 뜻이다 — 번역 캐시
    # 축출 명령과 같은 트리거 계열이라 성분에 담지 않는다.
    "instruction": NOT_INPUT,
    # N 이하 원천 한 벌 — 번역 레인이 번역 산출(LLM)을 보고 서는 레인 안 수리(원천 밖 이름을 고유명으로
    # 옮긴 문자열만 재번역)의 재료다. 판별이 번역 산출을 미리 셀 수 없어 성분에 담지 않는다(번역 캐시·
    # 수리 지적과 같은 계열). 원천이 가림 집합을 움직이는 몫(능력·전투 행)은 `masked_surfaces` 쪽에서
    # 마스킹 성분으로 드러난다.
    "name_source": NOT_INPUT,
    # 뷰 빌드 한 번 동안의 재번역 메모 — 실행 상태(번역 캐시와 같은 계열)라 입력이 아니다.
    "retranslation_memo": NOT_INPUT,
}

# ── 프로젝션(gate② 뒤 — 코드가 payload에 얹는 값) ────────────────────────────
_PROJECT_ARGS: dict[str, str] = {
    "block_type": KEY,
    "core": PREFIX,
    "boundary_n": KEY,
    "ctx": "projection_inputs",
    # 조립 경로는 항상 None을 넘긴다(resolve는 gate 이전에 이미 끝났다) — 여기서 다시 resolve하지
    # 않는 것이 계약이고, 그래서 이 인자가 산출을 바꾸는 경로가 조립에는 없다.
    "resolver": NOT_INPUT,
    "song_links": "projection_inputs",
}

# ── 뷰층 하네스(심판↔수리 교대) 실행 인자 ────────────────────────────────────
_HARNESS_ARGS: dict[str, str] = {
    "key": KEY,
    "main": PREFIX,
    # 심판·수리 도구 — 제조법(루브릭 세대만 성분). 재채점 여부는 심판 입력 지문이 가른다.
    "judge": RECIPE,
    "repair_binder": RECIPE,
    # 재수리 상한(`k_view`)·자문 표본율이 여기 들어 있다. 상한은 제조법이다 — 올리면 뒤 라운드에서
    # 합격했을 수리본이 게시본이 될 수 있어, **올릴 때만** 상한 소진 판을 다시 태운다
    # (`node.k_view_raised`). 내리면 아무것도 다시 하지 않는다. 나머지 필드(`semantic_*`)는 자문 표본
    # 판정만 가르고 게시본 바이트를 안 바꾼다.
    "config": RECIPE,
    # 심판 루브릭 버전·심판 모델 — 심판 입력 지문의 성분(재채점 판단)이고 해시 성분은 아니다.
    "rubric": RECIPE,
    "judge_model": RECIPE,
    # 지문 없는 옛 판의 게시본 대조를 쓸지 — 승계 판정의 문(번역 판은 원천이 그대로일 때만)이지 산출의
    # 입력이 아니다.
    "legacy_fallback": NOT_INPUT,
    # 수리 채택분에 원어 색을 입히는 후처리 — 색 대응은 원천 스냅샷 안에 있다(번역 원천 지문).
    "recolor": "source_view_ref",
    "quality_sink": NOT_INPUT,  # 판정 적재 슬롯(기록만 — 게시본을 안 바꾼다)
    "prose_hash": NOT_INPUT,  # 자문 콘텐츠 버전(성분의 산출이지 입력이 아니다)
    # 직전 판 — 판정 승계의 기준(심판 입력 지문이 같을 때만 물려받는다)이지 산출의 입력이 아니다.
    "previous": NOT_INPUT,
    "lane": PREFIX,
    "companion": PREFIX,  # 오버레이 레인 산출
    "compaction": "compaction_ref",
    # 검수자 수리 지침 — 레인 파이프라인 표의 같은 항목과 같은 근거(예약 수명·트리거 계열).
    "instruction": NOT_INPUT,
}

_TABLES = (
    ("LanePipeline", _LANE_PIPELINE),
    ("project", _PROJECT_ARGS),
    ("_run_view_layer_harness", _HARNESS_ARGS),
)


def _lane_pipeline_fields() -> set[str]:
    return {f.name for f in dataclasses.fields(LanePipeline)}


def _params(func) -> set[str]:
    return {name for name in inspect.signature(func).parameters if name != "self"}


@pytest.mark.parametrize(
    ("surface", "actual", "declared"),
    [
        ("LanePipeline", _lane_pipeline_fields, _LANE_PIPELINE),
        ("project", lambda: _params(project), _PROJECT_ARGS),
        ("_run_view_layer_harness", lambda: _params(_run_view_layer_harness), _HARNESS_ARGS),
    ],
    ids=["lane_pipeline", "project", "view_harness"],
)
def test_every_input_after_the_cut_line_maps_to_a_component(surface, actual, declared):
    """절단선 뒤 인자가 늘면 **성분 대응을 적기 전까지 실패한다**.

    이 단정이 없으면 성분 축소가 곧 커버리지 축소다 — 오늘의 번역 캐시가 정확히 그 형태였다(어느
    해시에도 없었고 아무도 그 사실을 몰랐다). 원천이 아니라 소비 쪽에 세우는 이유는, 원천 목록은
    빠진 것을 스스로 알려 주지 못하기 때문이다.
    """
    names = actual()
    unmapped = sorted(names - set(declared))
    stale = sorted(set(declared) - names)
    assert not unmapped, f"{surface}에 성분 대응 없는 인자: {unmapped}"
    assert not stale, f"{surface}에서 사라진 인자가 표에 남아 있다: {stale}"


def test_declared_component_names_are_real_components():
    """표가 가리키는 성분 이름이 실재해야 한다 — 오타 하나가 검사를 통째로 무력화한다."""
    from pipeline.materialize.input_hash import HASH_COMPONENT_KEYS

    allowed = set(HASH_COMPONENT_KEYS) | {PREFIX, KEY, RECIPE, NOT_INPUT}
    for surface, table in _TABLES:
        unknown = sorted(set(table.values()) - allowed)
        assert not unknown, f"{surface} 표에 없는 성분 이름: {unknown}"


def test_the_cut_line_stays_free_of_llm_calls():
    """프리픽스가 무LLM·부수효과 0이라는 것이 판별 ②단계의 계약이다.

    절단선이 압축 **앞**이어야 그 계약이 산다 — 압축은 LLM 콜이고 요약 행 쓰기라는 부수효과까지 있다.
    문자열 검색이 아니라 **호출 이름**으로 본다: 주석·docstring이 그 단계를 설명만 해도 걸리면 검사가
    아니라 문면 잠금이 된다(실제로 gate① 함수의 주석이 번역 보호를 설명한다).
    """
    import ast

    from pipeline.materialize import node

    forbidden = {
        "_compact_view_items",  # 압축(LLM 콜 + 요약 행 쓰기)
        "write_block_summary",  # 요약 행 쓰기(부수효과)
        "localize_payload",  # 번역
        "run_view_harness",  # 심판·수리
        "apply_gate2",  # 번역 후 게이트 — 절단선 뒤다
        "project",  # 프로젝션 — 절단선 뒤다
    }
    called: set[str] = set()
    for func in (node.build_prefix, node.gate_prefix, node._lane_core):
        tree = ast.parse(inspect.cleandoc(inspect.getsource(func)))
        for call in (n for n in ast.walk(tree) if isinstance(n, ast.Call)):
            target = call.func
            name = getattr(target, "id", None) or getattr(target, "attr", None)
            if name:
                called.add(name)
    assert not (called & forbidden), f"프리픽스가 절단선 뒤 단계를 부른다: {sorted(called & forbidden)}"
