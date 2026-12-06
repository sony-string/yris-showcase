"""정책 단계의 고정 풀림 기록과 잡 쓰기 가드 — 사람이 고정·저장한 공개 회차를 잡이 몰래 바꾸지 않는다.

고정 풀림은 늘어난 표면에 고정 회차가 이번 계산보다 이를 때 정책 병합이 고정을 버린 일이다 — 쓰기가 성립한
줄마다 기록 1행(행위자 pipeline·잡 번호·늘어난 표기)을 남긴다. 잡 쓰기 가드는 정책 단계가 읽은 값과 지금 값이
다른 줄(그 사이 사람이 저장·되돌림)을 건너뛰고, 알림·기록 없이 건너뛴 수만 비경보 표지로 남긴다.
"""

from __future__ import annotations

from dataclasses import dataclass, field, replace

from observability.trace import CollectingAlertSink, RunObserver
from orchestration.nodes import NodeContext
from pipeline.materialize.relevance import SharedRelevance
from pipeline.process.models import NamePolicyRow, NameSource, UnitKind
from pipeline.process.name_policy import BASIS_MANUAL
from pipeline.process.node import ProcessNode
from pipeline.process.ports import RosterEntry
from pipeline.store_bridge import ProcessRepositoryBridge, ProcessTables

from tests.pipeline.process.test_node import _cfg, _repo
from tests.support.builders import config_snapshot, make_spec
from tests.support.process_builders import (
    FakeEmbeddingClient,
    FakeGlossaryLlm,
    FakeRosterSource,
    FakeSummaryLlm,
    InMemoryProcessRepository,
    make_derive_fact,
    roster,
)


def _zolo_repo(cls=InMemoryProcessRepository, **kwargs) -> InMemoryProcessRepository:
    """조로 — 로스터가 로마자 병기 「Zolo」를 새로 싣고, 자막이 3화에 그 표기를 부른다(자동값 3)."""
    repo = cls(**kwargs) if kwargs else cls()
    base = _repo()
    repo.titles, repo.entities, repo.deltas = base.titles, base.entities, base.deltas
    repo.facts[42] = [make_derive_fact("Zolo", 3)]
    return repo


def _pinned(reveal_start: int | None) -> NamePolicyRow:
    return NamePolicyRow(
        anime_id=42,
        name_key="조로",
        surface="조로",
        reveal_start=reveal_start,
        source=NameSource.ROSTER,
        auto_activated=True,
        surfaces=("조로",),
        reveal_basis=BASIS_MANUAL,
        group_key="조로",
        name_role="roster",
    )


def _node(repo) -> ProcessNode:
    return ProcessNode(
        repository=repo,
        embedding_client=FakeEmbeddingClient(),
        glossary_llm=FakeGlossaryLlm(),
        summary_llm=FakeSummaryLlm(),
        roster_source=FakeRosterSource(
            rosters={42: roster(RosterEntry(display_ko="조로", original_readings=("Zolo",)))}
        ),
        relevance=SharedRelevance(),
        process_config=_cfg(),
    )


def _run_policy(repo) -> tuple[CollectingAlertSink, str, dict]:
    sink = CollectingAlertSink()
    spec = make_spec(anime_id=42)
    ctx = NodeContext(job=spec, config=config_snapshot(), observer=RunObserver.for_job(spec.job_id, sink))
    node = _node(repo)
    result = node.run(node._unit(UnitKind.NAME_POLICY, 42), ctx)
    return sink, str(spec.job_id), dict(result.detail)


def _policy(repo) -> dict[str, NamePolicyRow]:
    return {row.name_key: row for row in repo.name_policy_rows(42)}


def _marks(sink: CollectingAlertSink, subject_part: str) -> list:
    return [m for m in sink.markers if subject_part in m.subject]


def test_a_pin_released_by_the_policy_stage_is_recorded_once_with_the_added_surface() -> None:
    """1화로 고정한 줄에 「Zolo」가 늘었고 자동값은 3 — 줄은 3화·자동 근거, 기록 1행, 경보는 그대로
    (케이스 45)."""
    repo = _zolo_repo()
    repo.policies = [_pinned(1)]

    sink, job_id, _detail = _run_policy(repo)

    row = _policy(repo)["조로"]
    assert (row.reveal_start, row.reveal_basis) == (3, "subtitle")
    (change,) = repo.reveal_changes
    assert (change.change_kind, change.actor_name, change.job_id) == ("pin_released", "pipeline", job_id)
    assert (change.before_reveal_start, change.after_reveal_start) == (1, 3)
    assert (change.before_basis, change.after_basis) == ("manual", "subtitle")
    assert (change.added_surfaces, change.group_key) == (("Zolo",), "조로")
    assert [m.alerting for m in _marks(sink, "name_policy-pin")] == [True]


def test_a_later_pin_survives_a_new_surface_without_a_record() -> None:
    """공개를 늦춘 고정(10화, 자동 3화)은 표면이 늘어도 그대로 서고 기록도 없다(케이스 46)."""
    repo = _zolo_repo()
    repo.policies = [_pinned(10)]

    _run_policy(repo)

    row = _policy(repo)["조로"]
    assert (row.reveal_start, row.reveal_basis) == (10, "manual")
    assert repo.reveal_changes == []


@dataclass
class _HumanSavesDuringTheJob(InMemoryProcessRepository):
    """정책 단계가 저장 행을 읽은 뒤, 그 줄을 쓰기 직전에 사람이 저장한다(시험 훅)."""

    saved: dict[str, tuple[int | None, str]] = field(default_factory=dict)
    _done: set[str] = field(default_factory=set)

    def write_name_policy(self, row, expected=None) -> bool:
        if row.name_key in self.saved and row.name_key not in self._done:
            self._done.add(row.name_key)
            reveal, basis = self.saved[row.name_key]
            current = next(p for p in self.policies if p.name_key == row.name_key)
            self.policies = [p for p in self.policies if p.name_key != row.name_key]
            self.policies.append(replace(current, reveal_start=reveal, reveal_basis=basis))
        return super().write_name_policy(row, expected)


def test_a_human_save_between_read_and_write_wins_and_the_next_job_keeps_it() -> None:
    """잡이 읽은 뒤 사람이 2화로 고정했다 — 그 줄은 건너뛰고 사람 값이 남고, 다음 잡도 고정을 지킨다
    (케이스 47)."""
    repo = _zolo_repo(_HumanSavesDuringTheJob, saved={"조로": (2, BASIS_MANUAL)})
    repo.policies = [replace(_pinned(3), reveal_basis="subtitle", surfaces=("Zolo", "조로"))]

    sink, _job, detail = _run_policy(repo)

    assert (_policy(repo)["조로"].reveal_start, _policy(repo)["조로"].reveal_basis) == (2, "manual")
    assert detail["skipped_rows"] == 1  # 비경보 — 경보 채널로는 나가지 않는다
    assert _marks(sink, "name_policy-skipped") == []
    assert repo.reveal_changes == []

    _run_policy(repo)  # 다음 잡 — 고정을 읽고 지킨다

    assert (_policy(repo)["조로"].reveal_start, _policy(repo)["조로"].reveal_basis) == (2, "manual")


def test_a_pin_the_merge_would_release_is_left_alone_when_a_human_saved_in_between() -> None:
    """병합이 고정을 버리려던 줄에 그 사이 사람이 다시 저장했다 — 건너뛰고, 풀림 기록도 없다(케이스 48)."""
    repo = _zolo_repo(_HumanSavesDuringTheJob, saved={"조로": (1, BASIS_MANUAL)})
    repo.policies = [_pinned(5)]

    _run_policy(repo)

    assert (_policy(repo)["조로"].reveal_start, _policy(repo)["조로"].reveal_basis) == (1, "manual")
    assert repo.reveal_changes == []


def test_the_bridge_does_not_write_or_notify_a_row_that_changed_after_the_read() -> None:
    """저장소 다리는 읽은 값과 지금 값이 다르면 쓰지도 정책 변경을 알리지도 않는다(케이스 47)."""
    notified: list = []
    tables = ProcessTables()
    bridge = ProcessRepositoryBridge(
        tables=tables, delta_store=None, registry=None, policy_change_sink=lambda *a: notified.append(a)
    )
    human = _pinned(2)
    tables.write_name_policy(human)
    computed = replace(human, reveal_start=3, reveal_basis="subtitle")

    assert bridge.write_name_policy(computed, expected=(3, "subtitle")) is False
    assert tables.name_policy_row(42, "조로") == human
    assert notified == []

    assert bridge.write_name_policy(computed, expected=(2, BASIS_MANUAL)) is True
    assert tables.name_policy_row(42, "조로") == computed
    assert len(notified) == 1


def test_a_reverted_row_takes_the_next_jobs_automatic_value_through_the_policy_change_path() -> None:
    """자동값 되돌리기는 근거만 비운다 — 다음 잡이 자동값 3을 쓰고, 그 변화는 정책 변경으로 판정돼 재물질화
    경로를 탄다. 고정이 아니었으니 풀림 기록은 없다(케이스 19)."""
    repo = _zolo_repo()
    reverted = replace(_pinned(1), reveal_basis=None)
    repo.policies = [reverted]

    _run_policy(repo)

    written = _policy(repo)["조로"]
    assert (written.reveal_start, written.reveal_basis) == (3, "subtitle")
    assert ProcessRepositoryBridge._name_policy_changed(reverted, written) is True
    assert repo.reveal_changes == []
