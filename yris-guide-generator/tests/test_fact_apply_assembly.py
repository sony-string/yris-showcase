"""사실만 반영 잡 × 조립 기판 — 다시 만들어질 뷰 기록·다음 잡의 소비·지우기 지점·승인 승계.

대상: `pipeline.assembly.RematerializingMaterializeNode`(기록 단위·후보 소비·지문 메모)·
`pipeline.store_bridge.SuccessionApplyingViewStore`(뷰별 교정 원인)·번역 노드의 지우기 지점. 조립 기판은
`tests/support/assembly_support.py`(실 LLM 0 — 회차 요약 블록), 계약 표면은 인메모리 어댑터다.

회차 요약은 경계 회차 사실 하나로 접히는 블록이라, 2화 사실을 고치면 바뀌는 원어 뷰는 경계 2 하나다(경계 1
뷰는 1화 사실만 싣는다 — 「경계 < 그 회차」 뷰가 기록에 없는 근거).
"""

from __future__ import annotations

import uuid
from dataclasses import dataclass, replace

import pytest
from contracts.store import MaterializedViewRow
from contracts.store import ViewKey as ContractViewKey
from contracts.store_memory import InMemoryContractStore
from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.dag import MATERIALIZE, PROCESS
from orchestration.job import EpisodeRange, JobStatus, JobType
from orchestration.runner import DagRunner
from orchestration.store import ReviewCommand
from orchestration.store_memory import InMemoryJobStore
from pipeline.assembly import build_pipeline
from pipeline.materialize.models import LANG_EN, LANG_KO, ViewKey
from pipeline.materialize.node import prefix_hashes
from pipeline.process.models import UnitKind

from tests.support.assembly_support import (
    E2E_ANIME,
    E2E_BLOCK,
    E2E_FOLD_KEY,
    TAG_HARNESS_VIEW,
    TAG_LOCALIZE,
    build_e2e_deps,
)
from tests.support.builders import MutableClock, config_snapshot, make_spec, place_running_job

_CONFIG = config_snapshot(ratios={"default": 1.0})


@dataclass
class World:
    assembly: object
    handles: dict
    contract: InMemoryContractStore
    store: InMemoryJobStore
    clock: MutableClock

    @property
    def repo(self):
        return self.assembly.view_repository

    def run(self, job_type: JobType, episode_range: EpisodeRange, sink: CollectingAlertSink | None = None):
        # 운영은 잡마다 새 프로세스라 잡 메모리 장부가 비어서 시작한다 — 한 조립을 여러 잡에 쓰는 기판도
        # 맞춘다.
        self.assembly.ledger.clear()
        spec = make_spec(
            job_id=uuid.uuid4(), job_type=job_type, anime_id=E2E_ANIME, episode_range=episode_range
        )
        place_running_job(self.store, spec, self.clock)
        self.clock.advance(60)
        outcome = DagRunner(
            store=self.store, nodes=self.assembly.nodes, digesters=self.assembly.digesters, clock=self.clock
        ).run(spec, _CONFIG, RunObserver.for_job(spec.job_id, sink or CollectingAlertSink()))
        self.clock.advance(60)
        return spec, outcome

    def fact_apply(self, sink=None):
        return self.run(JobType.FACT_APPLY, EpisodeRange.empty(), sink)

    def incremental(self, episode_range: EpisodeRange | None = None, sink=None):
        return self.run(JobType.INCREMENTAL, episode_range or EpisodeRange.empty(), sink)

    def pending(self) -> dict[ViewKey, object]:
        return {row.key: row for row in self.repo.rebuild_pending(E2E_ANIME)}

    def versions(self, key: ViewKey) -> int:
        store = self.repo.view_store
        inner = getattr(store, "inner", store)
        return len(inner.version_log[(key.anime_id, key.boundary_n, key.lang, key.block_type)])

    def status(self, key: ViewKey):
        return self.contract.get_view(ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type))

    def approve(self, key: ViewKey, status: str = "approved") -> None:
        view = self.repo.get_view(key)
        self.contract.put_view(
            MaterializedViewRow(
                key=ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type),
                status=status,
                input_hash=view.input_hash,
                payload=dict(view.payload),
            )
        )

    def correct(self, episode: int, text: str) -> ReviewCommand:
        command = ReviewCommand(
            command_id=uuid.uuid4(),
            anime_id=E2E_ANIME,
            command_type="delta_correct",
            target_key=_key(episode).as_dict(),
            correction={"fold_key": E2E_FOLD_KEY, "episode_ordinal": episode,
                        "corrected_fields": {"synopsisText": text}},
            created_at=self.clock(),
        )
        self.store.put_command(command)
        return command

    def soft_hide(self, boundary: int) -> ReviewCommand:
        """무관한 사람 명령 한 건 — 소화되면 잡 원인에 사람 해소 명령 축이 하나 선다."""
        command = ReviewCommand(
            command_id=uuid.uuid4(),
            anime_id=E2E_ANIME,
            command_type="soft_hide",
            target_key=_key(boundary).as_dict(),
            correction=None,
            created_at=self.clock(),
        )
        self.store.put_command(command)
        return command

    def expected_hash(self, key: ViewKey) -> str:
        node = self.assembly.nodes[MATERIALIZE]
        return prefix_hashes(
            key, repo=self.repo, config=node._config, model_identity=node._model_identity,
            render_prompts=node._render_prompts,
        )[0]


def _key(boundary: int, lang: str = LANG_EN) -> ViewKey:
    return ViewKey(anime_id=E2E_ANIME, boundary_n=boundary, lang=lang, block_type=E2E_BLOCK.value)


def _world(through: int = 2) -> World:
    deps, handles = build_e2e_deps()
    contract = InMemoryContractStore()
    deps = replace(deps, stores=replace(deps.stores, contract=contract))
    world = World(build_pipeline(deps), handles, contract, InMemoryJobStore(), MutableClock())
    world.run(JobType.ONBOARDING, EpisodeRange(start=1, end=through))
    return world


# ── 케이스 37·39 — 기록 작성(LLM 없음·뷰 쓰기 없음) ────────────────────
def test_fact_apply_records_the_changed_source_view_and_its_translation_only() -> None:
    world = _world()
    world.correct(2, "Corrected synopsis for episode two.")
    before_versions = {k: world.versions(k) for k in (_key(1), _key(2), _key(1, LANG_KO), _key(2, LANG_KO))}
    world.handles["llm"].calls.clear()

    spec, outcome = world.fact_apply()

    assert outcome.final_status is JobStatus.SUCCEEDED
    rows = world.pending()
    assert set(rows) == {_key(2), _key(2, LANG_KO)}  # 경계 1 뷰는 1화 사실만 실어 기록이 없다
    source, translated = rows[_key(2)], rows[_key(2, LANG_KO)]
    assert source.cause == "corrected"
    assert source.expected_input_hash == world.expected_hash(_key(2))
    assert (translated.cause, translated.expected_input_hash) == (None, None)
    assert source.recorded_job_id == spec.job_id
    # 뷰는 하나도 쓰이지 않았고 번역·심판 LLM 호출도 없다(채점·요약만 돈다).
    assert {k: world.versions(k) for k in before_versions} == before_versions
    systems = [system for _model, system, _user in world.handles["llm"].calls]
    assert not [s for s in systems if TAG_LOCALIZE in s or TAG_HARNESS_VIEW in s]


def test_fact_apply_runs_the_summary_only_when_an_episode_summary_chain_changed() -> None:
    """케이스 6 — 회차 요약 사실 교정이면 요약 단위가 계획된다(이 블록 교정이 곧 그 조건)."""
    world = _world()
    world.correct(2, "Corrected synopsis for episode two.")

    _spec, outcome = world.fact_apply()

    process = next(t for t in outcome.traces if t.node == PROCESS)
    assert process.planned == 2  # 요약 + 임베딩
    assert world.assembly.process_repository.summary_input_hash(E2E_ANIME) is not None


def test_fact_apply_without_a_correction_plans_only_the_embedding() -> None:
    world = _world()

    _spec, outcome = world.fact_apply()

    process = next(t for t in outcome.traces if t.node == PROCESS)
    assert process.planned == 1
    plan = world.assembly.nodes[PROCESS].plan(
        make_spec(job_type=JobType.FACT_APPLY, anime_id=E2E_ANIME, episode_range=EpisodeRange.empty()),
        _CONFIG,
    )
    assert [u.coords["kind"] for u in plan] == [UnitKind.EMBED.value]  # 곡 링크 단위도 없다


# ── 케이스 38·14 — 재작성·연속 실행 ──────────────────────────────────
def test_rerunning_fact_apply_without_changes_keeps_the_same_rows_and_carries_the_cause() -> None:
    world = _world()
    world.correct(2, "Corrected synopsis for episode two.")
    world.fact_apply()
    first = world.pending()
    sink = CollectingAlertSink()

    _spec, outcome = world.fact_apply(sink)

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert {k: (r.cause, r.expected_input_hash) for k, r in world.pending().items()} == {
        k: (r.cause, r.expected_input_hash) for k, r in first.items()
    }
    record = next(t for t in outcome.traces if t.node == MATERIALIZE)
    assert (record.ran, record.skipped) == (1, 0)  # 앞 잡 기록을 건너뛰지 않는다
    assert not [m for m in sink.of_kind(MarkerKind.DRIFT) if m.subject.startswith("materialize:")]


def test_a_second_fact_apply_rewrites_the_record_for_its_own_correction() -> None:
    world = _world(through=3)
    world.correct(3, "Corrected synopsis for episode three.")
    world.fact_apply()
    world.correct(2, "Corrected synopsis for episode two.")
    sink = CollectingAlertSink()

    _spec, outcome = world.fact_apply(sink)

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert {k for k in world.pending() if k.lang == LANG_EN} == {_key(2), _key(3)}
    assert not [m for m in sink.of_kind(MarkerKind.DRIFT) if m.subject.startswith("materialize:")]


# ── 케이스 40·41 — 다음 잡의 소비와 승계 유지 ─────────────────────────
def test_a_new_episode_job_rebuilds_recorded_views_outside_its_range_and_clears_the_rows() -> None:
    world = _world(through=2)
    world.correct(2, "Corrected synopsis for episode two.")
    world.fact_apply()
    before = world.versions(_key(2))

    world.incremental(EpisodeRange(start=3, end=3))

    assert world.versions(_key(2)) == before + 1
    assert world.versions(_key(2, LANG_KO)) >= 2
    assert world.pending() == {}


def test_approved_views_rebuilt_from_a_recorded_correction_keep_their_approval() -> None:
    world = _world()
    world.approve(_key(2))
    world.approve(_key(2, LANG_KO))
    world.correct(2, "Corrected synopsis for episode two.")
    world.fact_apply()
    assert world.status(_key(2)).status == "approved"  # 사실만 반영은 뷰 상태를 건드리지 않는다

    world.incremental()

    source, translated = world.status(_key(2)), world.status(_key(2, LANG_KO))
    assert (source.status, source.is_succession) == ("approved", True)
    assert (translated.status, translated.succession_from_source) == ("approved", True)
    assert "Corrected synopsis" in str(world.repo.get_view(_key(2)).payload)
    assert world.pending() == {}


# ── 케이스 43·44 — 승계 차단·옛 정의 지문 ─────────────────────────────
def test_approval_is_released_when_the_input_drifted_since_the_record() -> None:
    world = _world()
    world.approve(_key(2))
    world.correct(2, "Corrected synopsis for episode two.")
    world.fact_apply()
    row = world.pending()[_key(2)]
    # 기록 뒤 다른 변화(레지스트리·표기)가 끼어 조립 전 지문이 예상과 달라진 상태.
    store = world.repo.view_store
    inner = getattr(store, "inner", store)
    inner.rebuild_pending_rows[(E2E_ANIME, 2, LANG_EN, E2E_BLOCK.value)] = replace(
        row, expected_input_hash="0" * 64
    )

    world.incremental()

    assert world.status(_key(2)).status != "approved"
    assert world.status(_key(2)).is_succession is False


_UNCARRIED_RECORDS = {
    "no-cause": lambda row: replace(row, cause=None),
    "drifted-hash": lambda row: replace(row, expected_input_hash="0" * 64),
}


@pytest.mark.parametrize("tamper", list(_UNCARRIED_RECORDS), ids=list(_UNCARRIED_RECORDS))
def test_a_record_that_cannot_carry_the_correction_releases_approval_despite_human_only_job_causes(
    tamper: str,
) -> None:
    """기록된 바뀜은 이번 잡 원인에 없다 — 잡 원인이 무관한 사람 명령뿐이어도 그 뷰의 승계는 닫힌다."""
    world = _world()
    world.approve(_key(2))
    world.approve(_key(2, LANG_KO))
    world.correct(2, "Corrected synopsis for episode two.")
    world.fact_apply()
    store = world.repo.view_store
    inner = getattr(store, "inner", store)
    marker = (E2E_ANIME, 2, LANG_EN, E2E_BLOCK.value)
    inner.rebuild_pending_rows[marker] = _UNCARRIED_RECORDS[tamper](inner.rebuild_pending_rows[marker])
    world.soft_hide(1)

    world.incremental()

    source, translated = world.status(_key(2)), world.status(_key(2, LANG_KO))
    assert (source.status, source.is_succession) == ("validated", False)
    assert translated.status != "approved"  # 번역도 원어 기록으로 판정한다 — 원어와 갈리지 않는다
    assert world.pending() == {}


def test_a_failing_record_read_releases_approval() -> None:
    """기록을 읽지 못하면 그 바뀜을 누가 봤는지 모른다 — 승계를 닫는 쪽이다."""
    world = _world()
    world.approve(_key(2))
    world.correct(2, "Corrected synopsis for episode two.")
    world.fact_apply()
    world.soft_hide(1)
    store = world.repo.view_store

    def broken(_key):
        raise RuntimeError("record read failed")

    store.prefix_hash = broken
    world.incremental()

    assert world.status(_key(2)).status != "approved"


def test_a_carried_record_keeps_approval_alongside_an_unrelated_human_command() -> None:
    world = _world()
    world.approve(_key(2))
    world.approve(_key(2, LANG_KO))
    world.correct(2, "Corrected synopsis for episode two.")
    world.fact_apply()
    world.soft_hide(1)

    world.incremental()

    source, translated = world.status(_key(2)), world.status(_key(2, LANG_KO))
    assert (source.status, source.is_succession) == ("approved", True)
    assert translated.status == "approved"


def test_approval_is_released_when_the_rebuild_job_also_extracts_a_new_episode() -> None:
    world = _world()
    world.approve(_key(2))
    world.correct(2, "Corrected synopsis for episode two.")
    world.fact_apply()

    world.incremental(EpisodeRange(start=3, end=3))

    assert world.status(_key(2)).status != "approved"  # 같은 잡의 기계 원인(추출)이 승계를 닫는다


def test_a_view_stamped_with_the_legacy_definition_is_not_recorded_until_its_content_changes() -> None:
    world = _world()
    node = world.assembly.nodes[MATERIALIZE]
    hashes = prefix_hashes(_key(2), repo=world.repo, config=node._config,
                           model_identity=node._model_identity, render_prompts=node._render_prompts)
    assert len(hashes) == 2 and hashes[0] == world.repo.stored_input_hash(_key(2))
    store = world.repo.view_store
    inner = getattr(store, "inner", store)
    marker = (E2E_ANIME, 2, LANG_EN, E2E_BLOCK.value)
    inner.views[marker] = replace(inner.views[marker], input_hash=hashes[1])
    inner.version_log[marker][-1] = inner.views[marker]

    world.fact_apply()
    assert world.pending() == {}

    world.approve(_key(2))
    world.correct(2, "Corrected synopsis for episode two.")
    world.fact_apply()
    assert world.pending()[_key(2)].expected_input_hash == world.expected_hash(_key(2))
    world.incremental()
    assert world.status(_key(2)).status == "approved"


# ── 케이스 11·12 — 실패 뒤 재시도·증분 ───────────────────────────────
def _fail_embedding(world: World):
    embedding = world.handles["clients"].embedding
    original = embedding.embed
    embedding.embed = lambda texts, *, model, dimension: []
    return lambda: setattr(embedding, "embed", original)


def test_fact_apply_failing_on_embedding_then_retried_records_the_correction_cause() -> None:
    world = _world()
    world.approve(_key(2))
    command = world.correct(2, "Corrected synopsis for episode two.")
    restore = _fail_embedding(world)
    _spec, failed = world.fact_apply()
    restore()
    assert failed.final_status is JobStatus.FAILED
    assert world.store.get_command(command.command_id).fulfilled is False

    _spec, retried = world.fact_apply()  # 무변화 재소화 — 장부엔 체인이 남는다

    assert retried.final_status is JobStatus.SUCCEEDED
    assert world.pending()[_key(2)].cause == "corrected"
    assert world.store.get_command(command.command_id).fulfilled is True
    world.incremental()
    assert world.status(_key(2)).status == "approved"


def test_an_incremental_job_after_a_failed_fact_apply_rebuilds_the_corrected_view() -> None:
    world = _world()
    command = world.correct(2, "Corrected synopsis for episode two.")
    restore = _fail_embedding(world)
    world.fact_apply()
    restore()
    before = world.versions(_key(2))

    _spec, outcome = world.incremental()

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert world.versions(_key(2)) == before + 1
    assert world.store.get_command(command.command_id).fulfilled is True


# ── 케이스 10 — 기록 단위 실패 ───────────────────────────────────────
def test_a_failing_record_replacement_fails_the_job_and_leaves_the_record_and_commands() -> None:
    world = _world()
    world.correct(2, "Corrected synopsis for episode two.")
    world.fact_apply()
    rows_before = world.pending()
    command = world.correct(1, "Corrected synopsis for episode one.")
    store = world.repo.view_store
    inner = getattr(store, "inner", store)

    def _boom(*_a, **_k):
        raise RuntimeError("record write failed")

    inner.replace_rebuild_pending = _boom

    _spec, outcome = world.fact_apply()

    assert outcome.final_status is JobStatus.FAILED
    assert outcome.blocked_node == MATERIALIZE
    assert world.store.get_command(command.command_id).fulfilled is False
    assert world.pending() == rows_before


def test_a_record_replacement_by_a_job_no_longer_running_is_refused() -> None:
    from pipeline.materialize.models import RebuildPendingRow, RebuildRecordGuardFailed

    world = _world()
    store = world.repo.view_store
    inner = getattr(store, "inner", store)
    inner.job_running = lambda _job_id: False

    try:
        inner.replace_rebuild_pending(
            E2E_ANIME, [RebuildPendingRow(key=_key(1))], job_id=uuid.uuid4(), at=None
        )
    except RebuildRecordGuardFailed:
        pass
    else:
        raise AssertionError("실행 중이 아닌 잡의 기록 교체가 통과했다")
    assert world.pending() == {}


# ── 케이스 45·46 — 지우기 지점 ──────────────────────────────────────
def _plant(world: World, *keys: ViewKey, cause: str | None = None) -> None:
    from pipeline.materialize.models import RebuildPendingRow

    store = world.repo.view_store
    inner = getattr(store, "inner", store)
    for key in keys:
        marker = (key.anime_id, key.boundary_n, key.lang, key.block_type)
        inner.rebuild_pending_rows[marker] = RebuildPendingRow(
            key=key, cause=cause if key.lang == LANG_EN else None
        )


def test_rows_for_views_whose_inputs_are_unchanged_are_cleared_by_the_comparison() -> None:
    world = _world()
    _plant(world, _key(2), _key(2, LANG_KO))
    before = (world.versions(_key(2)), world.versions(_key(2, LANG_KO)))

    world.incremental()

    assert world.pending() == {}  # 원어는 비교 같음, 번역은 원어 행이 지워진 뒤 같음
    assert (world.versions(_key(2)), world.versions(_key(2, LANG_KO))) == before


def test_an_in_place_refresh_clears_the_source_row_and_the_translation_row() -> None:
    world = _world()
    store = world.repo.view_store
    inner = getattr(store, "inner", store)
    marker = (E2E_ANIME, 2, LANG_EN, E2E_BLOCK.value)
    inner.views[marker] = replace(inner.views[marker], input_hash="stale-hash")
    inner.version_log[marker][-1] = inner.views[marker]
    _plant(world, _key(2), _key(2, LANG_KO))
    before = world.versions(_key(2))

    world.incremental()

    assert world.versions(_key(2)) == before  # 같은 산출 — 새 판 없이 제자리 갱신
    assert world.pending() == {}


def test_a_requested_range_job_clears_rows_of_views_that_already_exist_with_this_input() -> None:
    world = _world()
    _plant(world, _key(1))

    world.incremental(EpisodeRange(start=1, end=2))

    assert world.pending() == {}


def test_a_view_patch_does_not_clear_the_row() -> None:
    world = _world()
    _plant(world, _key(2))
    command = ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=E2E_ANIME,
        command_type="delta_correct",
        target_key=_key(2).as_dict(),
        correction={"view_path": "", "corrected_fields": {"synopsisText": "Patched by hand."}},
        created_at=world.clock(),
    )
    from orchestration.increment import digest_commands
    from orchestration.nodes import NodeContext

    world.store.put_command(command)
    spec = make_spec(job_type=JobType.INCREMENTAL, anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())
    observer = RunObserver.for_job(spec.job_id, CollectingAlertSink())
    ctx = NodeContext(job=spec, config=_CONFIG, observer=observer)
    digest_commands(world.store, ctx, world.assembly.digesters, ctx.observer, world.clock(), scope=None)

    assert world.repo.get_view(_key(2)).admin_edited is True
    assert _key(2) in world.pending()


def test_a_translation_row_survives_while_its_source_row_is_still_pending() -> None:
    world = _world()
    _plant(world, _key(2), _key(2, LANG_KO))
    node = world.assembly.nodes["translate"]
    spec = make_spec(job_type=JobType.INCREMENTAL, anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())

    planned = node.planned_keys(spec)  # 원어가 이번 잡에 실패해 원어 행이 남은 상태에서 번역은 같음

    assert _key(2, LANG_KO) not in planned
    assert set(world.pending()) == {_key(2), _key(2, LANG_KO)}


# ── 케이스 42 — 압축 블록 승계 ──────────────────────────────────────
def _clue_world() -> World:
    from pipeline.extract.vocab import Block

    from tests.support.extract_builders import FakeStructuredClient, cite, extraction_json, raw_delta

    def response(n: int) -> str:
        return extraction_json(
            deltas=[
                raw_delta(entity_kind="character", name=f"Clue {n}{tag}", block=Block.CLUE_BOARD,
                          payload={"clue": [{"title": f"Clue {n}{tag}",
                                             "description": f"Sukuna clue {n} {tag}."}]},
                          citations=[cite(2, "Nothing spoilery here")])
                for tag in ("a", "b")
            ],
            reasoning_citations=[cite(2, "Nothing spoilery here")],
        )

    deps, handles = build_e2e_deps(
        blocks=(Block.CLUE_BOARD,),
        extraction=FakeStructuredClient(responses=[response(n) for n in range(1, 7)]),
    )
    contract = InMemoryContractStore()
    deps = replace(deps, stores=replace(deps.stores, contract=contract))
    world = World(build_pipeline(deps), handles, contract, InMemoryJobStore(), MutableClock())
    world.run(JobType.ONBOARDING, EpisodeRange(start=1, end=6))
    return world


def _clue_key(boundary: int, lang: str = LANG_EN) -> ViewKey:
    return ViewKey(anime_id=E2E_ANIME, boundary_n=boundary, lang=lang, block_type="clue-board")


@pytest.mark.parametrize("requested", [None, EpisodeRange(start=1, end=6)], ids=["command-only", "range-1-6"])
def test_approved_compacted_clue_views_keep_approval_after_a_recorded_correction(requested) -> None:
    from pipeline.extract.vocab import Block

    world = _clue_world()
    assert world.repo.get_view(_clue_key(6)).compaction_body_digest  # 경계 6은 압축 카드를 싣는다
    world.approve(_clue_key(6))
    world.approve(_clue_key(6, LANG_KO))
    active = world.handles["stores"].delta.active_version(E2E_ANIME, 2, Block.CLUE_BOARD)
    fold_key = next(f.fold_key for f in active.facts if f.payload["clue"][0]["title"] == "Clue 2a")
    world.store.put_command(
        ReviewCommand(
            command_id=uuid.uuid4(), anime_id=E2E_ANIME, command_type="delta_correct",
            target_key=_clue_key(6).as_dict(),
            correction={"fold_key": fold_key, "episode_ordinal": 2, "fact_path": "clue.0",
                        "corrected_fields": {"description": "Corrected clue two a."}},
            created_at=world.clock(),
        )
    )
    world.fact_apply()
    rows = world.pending()
    assert {k.boundary_n for k in rows if k.lang == LANG_EN} == {2, 3, 4, 5, 6}
    assert all(rows[k].cause == "corrected" for k in rows if k.lang == LANG_EN)
    cards_before = len(world.handles["clients"].summary_llm.compact_cards_blocks)

    world.incremental(requested)

    assert len(world.handles["clients"].summary_llm.compact_cards_blocks) > cards_before  # 카드 재생성
    assert "Corrected clue two a." in str(world.repo.get_view(_clue_key(6)).payload)
    assert (world.status(_clue_key(6)).status, world.status(_clue_key(6)).is_succession) == ("approved", True)
    assert world.status(_clue_key(6, LANG_KO)).status == "approved"
    assert world.pending() == {}


# ── 요약 재생성의 기계 원인 — 회고 요약은 승계를 닫지 않는다 ─────────────
@pytest.mark.parametrize(
    ("kind", "recorded"),
    [("recap", False), ("season-summary", True), ("block-summary", True)],
    ids=["recap", "season-summary", "block-summary"],
)
def test_only_summaries_consumed_by_guide_views_are_recorded_and_never_as_a_job_cause(kind, recorded) -> None:
    """가이드 뷰가 싣는 요약만 기록하고, 원인은 잡 단위가 아니라 그 요약을 싣는 뷰에만 붙는다."""
    from pipeline.assembly import RematerializeLedger, _record_summary_change
    from pipeline.process.models import ReadingSummary, SummaryKind

    ledger = RematerializeLedger()
    summary = ReadingSummary(
        summary_key=f"{kind}:k", anime_id=E2E_ANIME, kind=SummaryKind(kind), unit_id="u", boundary_n=2,
        text="t",
    )

    _record_summary_change(ledger, summary)

    assert ledger.causes == []
    expected = [summary.summary_key] if recorded else []
    assert [s.summary_key for s in ledger.regenerated_summaries] == expected
    assert len(ledger.changed_sources) == 1  # 재물질화 트리거는 종류와 무관하게 남는다


def test_a_plain_incremental_job_whose_only_summary_change_is_a_recap_keeps_approval() -> None:
    """사실만 반영 없이 블록 뷰 원천 사실 고치기 → 반영 실행(증분) — 같은 잡의 회고 요약 재생성이 승인을
    풀지 않는다."""
    from pipeline.extract.vocab import Block

    world = _clue_world()
    world.approve(_clue_key(6))
    active = world.handles["stores"].delta.active_version(E2E_ANIME, 2, Block.CLUE_BOARD)
    fold_key = next(f.fold_key for f in active.facts if f.payload["clue"][0]["title"] == "Clue 2a")
    world.store.put_command(
        ReviewCommand(
            command_id=uuid.uuid4(), anime_id=E2E_ANIME, command_type="delta_correct",
            target_key=_clue_key(6).as_dict(),
            correction={"fold_key": fold_key, "episode_ordinal": 2, "fact_path": "clue.0",
                        "corrected_fields": {"description": "Corrected clue two a."}},
            created_at=world.clock(),
        )
    )

    world.incremental()

    ledger = world.assembly.ledger
    assert any(c.summary_kind == "recap" for c in ledger.changed_sources)  # 회고 요약이 이 잡에서 바뀌었다
    assert "summary-regenerated" not in [c.kind for c in ledger.causes]
    assert (world.status(_clue_key(6)).status, world.status(_clue_key(6)).is_succession) == ("approved", True)
