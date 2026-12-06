"""제조법·산출 세대의 종단 거동 — 파이프라인을 실제로 두 번 돌려 LLM 콜과 승인 승계를 센다(실 LLM 0).

비용 전용 변경(프롬프트 손질·모델 교체)은 기존 뷰를 한 장도 다시 만들지 않아야 하고, 산출을 바꾸려는
변경(세대 상향)은 그 축을 쓰는 뷰를 다시 만들되 사람이 안 본 기계 산출이라 승인을 물려받지 않아야 한다.
"""

from __future__ import annotations

import uuid
from collections import Counter
from dataclasses import replace

from contracts.store import MaterializedViewRow
from contracts.store import ViewKey as ContractViewKey
from contracts.store_memory import InMemoryContractStore
from observability.trace import CollectingAlertSink, RunObserver
from orchestration.dag import MATERIALIZE, TRANSLATE
from orchestration.job import EpisodeRange, JobStatus
from orchestration.runner import DagRunner
from orchestration.store_memory import InMemoryJobStore
from pipeline.assembly import build_pipeline
from pipeline.materialize import recipe
from pipeline.materialize.models import ViewKey
from pipeline.store_bridge import InMemoryViewStore

from tests.support.assembly_support import (
    E2E_ANIME,
    TAG_HARNESS_VIEW,
    TAG_LOCALIZE,
    build_e2e_deps,
)
from tests.support.builders import MutableClock, config_snapshot, make_spec, place_running_job


def _job(assembly, store, clock, episodes):
    spec = make_spec(
        job_id=uuid.uuid4(),
        anime_id=E2E_ANIME,
        episode_range=(
            EpisodeRange(start=episodes[0], end=episodes[1]) if episodes else EpisodeRange.empty()
        ),
    )
    place_running_job(store, spec, clock)
    return DagRunner(
        store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock
    ).run(
        spec,
        config_snapshot(ratios={"default": 1.0}),
        RunObserver.for_job(spec.job_id, CollectingAlertSink()),
    )


def _tally(llm, start: int) -> Counter:
    out: Counter = Counter()
    for _model, system, _user in llm.calls[start:]:
        if TAG_LOCALIZE in system:
            out["localize"] += 1
        elif TAG_HARNESS_VIEW in system:
            out["judge"] += 1
        else:
            out["other"] += 1
    return out


def _keys(assembly) -> list[ViewKey]:
    return [
        ViewKey(anime_id=m[0], boundary_n=m[1], lang=m[2], block_type=m[3])
        for m in sorted(assembly.view_repository.view_markers())
    ]


def _published_world():
    """1~2화를 한 번 돌리고 전 뷰를 게시 상태로 올린 세계.

    반환 = (deps, handles, 계약 표면, 잡 저장소, 시계, 조립).
    """
    deps, handles = build_e2e_deps()
    contract = InMemoryContractStore()
    deps = replace(deps, stores=replace(deps.stores, contract=contract, view=InMemoryViewStore()))
    store = InMemoryJobStore()
    clock = MutableClock()
    first = build_pipeline(deps)
    assert _job(first, store, clock, (1, 2)).final_status is JobStatus.SUCCEEDED
    for key in _keys(first):
        view = first.view_repository.get_view(key)
        contract.put_view(
            MaterializedViewRow(
                key=ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type),
                status="published",
                input_hash=view.input_hash,
                payload=dict(view.payload),
            )
        )
    return deps, handles, contract, store, clock, first


def _succeeded(contract, keys, lang: str) -> list[bool]:
    rows = [
        contract.get_view(ContractViewKey(k.anime_id, k.boundary_n, k.lang, k.block_type))
        for k in keys
        if k.lang == lang
    ]
    return [row.is_succession for row in rows]


def test_a_rerun_with_nothing_changed_calls_no_llm() -> None:
    deps, handles = build_e2e_deps()
    assembly = build_pipeline(deps)
    store, clock = InMemoryJobStore(), MutableClock()
    assert _job(assembly, store, clock, (1, 2)).final_status is JobStatus.SUCCEEDED
    start = len(handles["llm"].calls)

    _job(assembly, store, clock, (1, 2))

    assert _tally(handles["llm"], start) == Counter()


def test_a_cost_only_recipe_change_rebuilds_nothing() -> None:
    """번역·압축·루브릭 프롬프트, 생성·채점 모델, 번역 모델을 전부 바꿔도(비용 전용) 재실행 LLM 콜이 0이다.

    제조법이 해시에 있던 시절에는 이 중 하나만 바꿔도 기존 작품 전 뷰가 다시 번역되고 다시 채점됐다.
    """
    deps, handles = build_e2e_deps()
    assembly = build_pipeline(deps)
    store, clock = InMemoryJobStore(), MutableClock()
    assert _job(assembly, store, clock, (1, 2)).final_status is JobStatus.SUCCEEDED
    mat, tr = assembly.nodes[MATERIALIZE], assembly.nodes[TRANSLATE]
    for node in (mat, mat._base, tr):
        node._render_prompts = replace(
            node._render_prompts,
            localize="loc-edited",
            compaction=("cmp-edited", "cat-edited"),
            judge="rubric-edited",
        )
        node._model_identity = (("generation", "gen-2"), ("scoring", "judge-2"))
    mat._base._localizer._model = "loc-model-2"
    tr._localizer._model = "loc-model-2"
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())
    assert mat.planned_keys(spec) == [] and tr.planned_keys(spec) == []
    start = len(handles["llm"].calls)

    _job(assembly, store, clock, (1, 2))

    assert _tally(handles["llm"], start) == Counter()


def test_a_translation_generation_bump_retranslates_and_closes_approval_succession(monkeypatch) -> None:
    """번역 세대를 올리면 번역 뷰 전량이 기계로 다시 옮겨진다 — 원어가 승인돼 있어도 물려받지 않는다."""
    deps, handles, contract, store, clock, first = _published_world()
    keys = _keys(first)
    monkeypatch.setitem(recipe.GENERATIONS, recipe.AXIS_TRANSLATION, 2)
    second = build_pipeline(deps)
    start = len(handles["llm"].calls)

    _job(second, store, clock, None)

    assert _tally(handles["llm"], start)["localize"] > 0
    assert recipe.RECIPE_RERUN in second.ledger.full_reprocess_reasons
    assert not any(_succeeded(contract, keys, "ko"))


def test_a_rubric_generation_bump_rescores_and_closes_approval_succession(monkeypatch) -> None:
    """루브릭 세대를 올리면(문면·모델 그대로여도) 다시 채점한다 — 세대가 심판 입력 지문에 들어 있다."""
    deps, handles, contract, store, clock, first = _published_world()
    keys = _keys(first)
    monkeypatch.setitem(recipe.GENERATIONS, recipe.AXIS_RUBRIC, 2)
    second = build_pipeline(deps)
    start = len(handles["llm"].calls)

    _job(second, store, clock, None)

    assert _tally(handles["llm"], start)["judge"] > 0
    assert recipe.RECIPE_RERUN in second.ledger.full_reprocess_reasons
    assert not any(_succeeded(contract, keys, "en"))
