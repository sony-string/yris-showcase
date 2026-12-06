"""케이스 9·10·11 — 멱등 재개: 2단 스킵 / 드리프트 재실행 / 산출물 먼저·기록 나중.

대상: 러너의 2단 검증(① 작품 완료 기록 ② 산출물 존재)과 content-addressed 멱등 흡수. 재개
권위 = DB(PRD 재개 권위분).
"""

from __future__ import annotations

import uuid

from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.dag import COLLECT
from orchestration.hashing import input_hash
from orchestration.job import JobStatus
from orchestration.runner import DagRunner
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import (
    MutableClock,
    OutputStore,
    config_snapshot,
    full_registry,
    make_spec,
    place_running_job,
    seed_completed_unit,
)


def _run(store, nodes, spec):
    clock = MutableClock()
    place_running_job(store, spec, clock, snapshot=config_snapshot().as_snapshot())
    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)
    outcome = DagRunner(store=store, nodes=nodes, digesters={}, clock=clock).run(
        spec, config_snapshot(), observer
    )
    return outcome, sink


def test_resume_skips_completed_units_and_runs_only_incomplete_ones() -> None:
    # 케이스 9 — 재제출 잡, 완료 단위(기록+산출물) → 스킵(LLM 재지출 0), 미완 단위만 실행.
    store = InMemoryJobStore()
    outputs = OutputStore()
    nodes = full_registry(episodes=[1, 2, 3], outputs=outputs)
    # 과거 잡(job 9)이 collect n=1,2 완료 + 산출물 존재.
    for n in (1, 2):
        key = f"collect:episode:n={n}"
        seed_completed_unit(store, job_id=uuid.UUID(int=9), anime_id=42, node=COLLECT, key=key)
        outputs.write(COLLECT, key)

    outcome, _sink = _run(store, nodes, make_spec(job_id=uuid.UUID(int=1)))

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert nodes[COLLECT].run_calls == ["collect:episode:n=3"]  # 완료 단위 스킵, 미완만 실행


def test_drift_reruns_unit_and_emits_marker_when_record_present_but_output_absent() -> None:
    # 케이스 10 — 기록 done·산출물 부재(드리프트) → 그 단위 재실행 + 드리프트 마커.
    store = InMemoryJobStore()
    outputs = OutputStore()
    outputs.missing.add("collect:episode:n=1")  # 산출물 부재 강제(exists False)
    nodes = full_registry(episodes=[1, 2], outputs=outputs)
    seed_completed_unit(
        store, job_id=uuid.UUID(int=9), anime_id=42, node=COLLECT, key="collect:episode:n=1"
    )

    outcome, sink = _run(store, nodes, make_spec(job_id=uuid.UUID(int=1)))

    assert "collect:episode:n=1" in outcome.drift_units
    assert "collect:episode:n=1" in nodes[COLLECT].run_calls  # 재실행
    assert any(m.kind is MarkerKind.DRIFT for m in sink.markers)


def test_output_first_record_later_is_absorbed_by_content_addressing_without_duplication() -> None:
    # 케이스 11 — run 성공 직후 사망(산출물 있음·기록 없음) → 재제출 시 content-addressed 흡수(이중 산출 0).
    store = InMemoryJobStore()
    outputs = OutputStore()
    # 사망 전 run이 산출물만 썼고 step 기록은 없다(① 기록 부재).
    outputs.write(COLLECT, "collect:episode:n=1")
    nodes = full_registry(episodes=[1, 2], outputs=outputs)

    outcome, _sink = _run(store, nodes, make_spec(job_id=uuid.UUID(int=1)))

    assert outcome.final_status is JobStatus.SUCCEEDED
    # ① 기록 부재 → 재실행(멱등). content-addressed 키라 이중 산출 0(집합 무증가).
    assert "collect:episode:n=1" in nodes[COLLECT].run_calls
    assert outputs.count(COLLECT) == 2  # n=1(흡수), n=2 — 세 번째 유령 키 없음
    step = store.get_step(uuid.UUID(int=1), COLLECT, "collect:episode:n=1")
    assert step.output_hash == input_hash({"node": COLLECT, "unit": "collect:episode:n=1"})
