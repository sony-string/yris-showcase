"""등장인물 결정이 실제 증분 잡에서 소화되고 물질화 뒤에 닫힌다 — 조립 배선 왕복(FDH-355).

소화기 단위(`test_identity_commands.py`)는 값 자리만 본다. 여기서는 프로덕션 조립이 6종을 등록했는지,
명령이 물질화 통과 뒤에 완료로 닫히는지, 물질화가 인물별 신호를 작품 단위로 다시 적는지를 본다.
"""

from __future__ import annotations

import uuid

from observability.trace import CollectingAlertSink, RunObserver
from orchestration.job import EpisodeRange, JobSpec, JobType
from orchestration.runner import DagRunner
from orchestration.store import ReviewCommand
from orchestration.store_memory import InMemoryJobStore
from pipeline.assembly import build_pipeline

from tests.support.assembly_support import E2E_ANIME, E2E_ENTITY, build_e2e_deps
from tests.support.builders import MutableClock, config_snapshot, make_spec, place_running_job

_CONFIG = {"ratios": {"default": 1.0}}


def _run(assembly, store, clock, spec) -> None:
    place_running_job(store, spec, clock)
    DagRunner(store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock).run(
        spec, config_snapshot(**_CONFIG), RunObserver.for_job(spec.job_id, CollectingAlertSink())
    )


def _signal_rows(assembly):
    view_store = assembly.view_repository.view_store
    return getattr(view_store, "inner", view_store).cast_entities.get(E2E_ANIME, ())


def test_identity_decision_is_digested_by_the_next_job_and_closed_after_materialize() -> None:
    deps, handles = build_e2e_deps()
    assembly = build_pipeline(deps)
    store, clock = InMemoryJobStore(), MutableClock()
    _run(assembly, store, clock, make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2)))
    assert [r.entity_id for r in _signal_rows(assembly)] == [E2E_ENTITY]  # 첫 물질화가 신호를 적는다

    command = ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=E2E_ANIME,
        command_type="cast_designate",
        target_key={"entity_id": E2E_ENTITY},
        correction={"cast_id": "none"},
    )
    store.put_command(command)
    _run(
        assembly,
        store,
        clock,
        JobSpec(
            job_id=uuid.uuid4(),
            job_type=JobType.INCREMENTAL,
            anime_id=E2E_ANIME,
            episode_range=EpisodeRange.empty(),
        ),
    )

    assert handles["stores"].registry.cast_designations(E2E_ANIME) == {E2E_ENTITY: "none"}
    assert store.get_command(command.command_id).fulfilled is True
    assert "identity_decision" in assembly.ledger.full_sweep_reasons
    [row] = _signal_rows(assembly)
    assert (row.entity_id, row.unmatched, row.cast_match) == (E2E_ENTITY, False, None)
