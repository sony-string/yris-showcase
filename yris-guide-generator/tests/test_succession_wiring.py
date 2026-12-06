"""재물질화 접점 — 승계 판정 호출자 배선 + 추출 변경의 구간 밖 경계 뷰 트리거.

판정기(`contracts.succession`)와 적용 어댑터(`contracts.store*.apply_succession`)는 이미 있었고
없던 것은 **파이프라인 호출자**다. 여기서 단정하는 것: ① 재물질화가 뷰 버전을 착지시킨 직후
승계 3결말이 계약 표면에 실제로 적용된다 ② 원인 귀속이 관대해지지 않는다(원인 미상·기계 원인은
승계를 열지 않는다) ③ 추출이 만든 delta 변경이 **생성 구간 밖** 경계 뷰를 재물질화 대상에
합류시킨다.

실 LLM 0 — 조립 기판은 `tests/support/assembly_support.py`, 계약 표면은 인메모리 어댑터.
"""

from __future__ import annotations

import uuid
from dataclasses import replace

import pytest
from contracts.store import MaterializedViewRow
from contracts.store import ViewKey as ContractViewKey
from contracts.store_memory import InMemoryContractStore
from observability.trace import CollectingAlertSink, RunObserver
from orchestration.dag import COLLECT, EXTRACT, MATERIALIZE, TRANSLATE
from orchestration.job import EpisodeRange
from orchestration.nodes import NodeContext
from orchestration.runner import DagRunner
from orchestration.store import ReviewCommand
from orchestration.store_memory import InMemoryJobStore
from pipeline.assembly import (
    GLOSSARY_DERIVED_CAUSE,
    RematerializeLedger,
    RematerializeTrackingDeltaStore,
    build_pipeline,
)
from pipeline.extract.delta import DeltaFact
from pipeline.extract.vocab import Block, DeltaKind, Lane
from pipeline.materialize.models import ViewKey
from pipeline.store_bridge import (
    PriorView,
    SuccessionCauses,
    succession_input_for,
)

from tests.support.assembly_support import E2E_ANIME, build_e2e_deps
from tests.support.builders import MutableClock, config_snapshot, make_spec, place_running_job


def _pipeline_with_contract():
    """계약 표면을 꽂은 조립 + 러너 1회 완주(회차 1~2 뷰 산출)."""
    deps, handles = build_e2e_deps()
    contract = InMemoryContractStore()
    deps = replace(deps, stores=replace(deps.stores, contract=contract))
    assembly = build_pipeline(deps)
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2))
    place_running_job(store, spec, clock)
    config = config_snapshot(ratios={"default": 1.0})
    observer = RunObserver.for_job(spec.job_id, CollectingAlertSink())
    runner = DagRunner(
        store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock
    )
    runner.run(spec, config, observer)
    return assembly, handles, contract, config


def _approve_in_contract(contract: InMemoryContractStore, assembly, key: ViewKey, *, status: str):
    """물질화 산출 뷰를 계약 표면에 **사람이 승인한 상태**로 세운다(어드민 승인 후 상태 재현)."""
    view = assembly.view_repository.get_view(key)
    contract.put_view(
        MaterializedViewRow(
            key=ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type),
            status=status,
            input_hash=view.input_hash,
            payload=dict(view.payload),
        )
    )


def _age_active_output(assembly, key: ViewKey) -> None:
    """활성 판 본문을 옛 산출로 바꿔 둔다 — 같은 산출은 새 판을 쌓지 않으므로(승계도 안 돈다), 재물질화가
    실제로 **다른** 산출을 내는 상황을 세워야 승계 갈래를 검사할 수 있다(계약 표면 상태는 건드리지 않음)."""
    store = assembly.view_repository.view_store
    inner = getattr(store, "inner", store)
    marker = (key.anime_id, key.boundary_n, key.lang, key.block_type)
    aged = replace(inner.views[marker], payload={**dict(inner.views[marker].payload), "aged": True})
    inner.views[marker] = aged
    inner.version_log[marker][-1] = aged


def _rematerialize(assembly, config, key: ViewKey) -> None:
    """그 뷰 하나를 파이프라인 노드로 재물질화한다(러너가 부르는 경로 그대로)."""
    _age_active_output(assembly, key)
    spec = make_spec(anime_id=key.anime_id, episode_range=EpisodeRange(start=1, end=2))
    ctx = NodeContext(
        job=spec, config=config, observer=RunObserver.for_job(spec.job_id, CollectingAlertSink())
    )
    node = assembly.nodes[MATERIALIZE]
    unit = next(u for u in node.plan(spec, config) if ViewKey(**u.coords) == key)
    node.run(unit, ctx)


def _first_view_key(assembly) -> ViewKey:
    marker = sorted(assembly.view_repository.view_markers())[0]
    return ViewKey(anime_id=marker[0], boundary_n=marker[1], lang=marker[2], block_type=marker[3])


def _run_materialize_unit(assembly, config, key: ViewKey) -> None:
    spec = make_spec(anime_id=key.anime_id, episode_range=EpisodeRange(start=1, end=2))
    ctx = NodeContext(
        job=spec, config=config, observer=RunObserver.for_job(spec.job_id, CollectingAlertSink())
    )
    node = assembly.nodes[MATERIALIZE]
    unit = next(u for u in node.plan(spec, config) if ViewKey(**u.coords) == key)
    node.run(unit, ctx)


def test_rematerialization_with_the_same_output_leaves_the_approved_view_untouched() -> None:
    """같은 산출이면 새 판도 승계 판정도 없다 — 승인·대표 판·승격 큐가 그대로(재승인 부담 폐색).

    10-13 체인소 맨 실측: 명령 전용 잡이 한국어 102장을 다시 조립했고 그중 85장은 본문·해시가 전부
    그대로였는데도 새 판이 쌓여 어드민이 다시 승인해야 했다.
    """
    assembly, _handles, contract, config = _pipeline_with_contract()
    key = _first_view_key(assembly)
    _approve_in_contract(contract, assembly, key, status="approved")
    store = assembly.view_repository.view_store
    inner = getattr(store, "inner", store)
    versions_before = inner.active_version(key)

    assembly.ledger.clear()
    assembly.ledger.record_cause("enriched-manual")
    _run_materialize_unit(assembly, config, key)

    row = contract.get_view(ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type))
    assert inner.active_version(key) == versions_before
    assert row.status == "approved"
    assert row.is_succession is False  # 승계 판정이 돌지 않았다
    assert contract.promotion_queue(key.anime_id) == []


# ── 승계 3결말(파이프라인 경유) ───────────────────────────────────────
def test_rematerialized_view_succeeds_approval_when_every_cause_is_human() -> None:
    """(a) 케이스 9 — 변경 원인 전부 사람 해소분 + 새 신호 0 → approved 자동 승계·승격 큐 노출."""
    assembly, _handles, contract, config = _pipeline_with_contract()
    key = _first_view_key(assembly)
    _approve_in_contract(contract, assembly, key, status="approved")

    assembly.ledger.clear()
    assembly.ledger.record_cause("enriched-manual")
    _rematerialize(assembly, config, key)

    row = contract.get_view(ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type))
    assert row.status == "approved"
    assert row.is_succession is True
    assert [r.is_succession for r in contract.promotion_queue(key.anime_id)] == [True]


def test_rematerialized_view_is_demoted_to_draft_when_a_new_risk_signal_appears() -> None:
    """(b) 케이스 10 — 원인이 전부 사람이어도 새 위험 신호가 붙으면 draft 강등(과차단 방향)."""
    assembly, _handles, contract, _config = _pipeline_with_contract()
    key = _first_view_key(assembly)
    _approve_in_contract(contract, assembly, key, status="approved")

    assembly.ledger.clear()
    assembly.ledger.record_cause("enriched-manual")
    # 새 신호가 실린 재물질화 산출을 노드와 같은 영속 경로(뷰 저장소 브리지)로 착지시킨다 —
    # 신호를 만드는 재료(자동 보강 delta 등)를 픽스처로 세우는 대신 산출 자체를 고정한다.
    stored = assembly.view_repository.get_view(key)
    assembly.view_repository.write_view(replace(stored, signal_harness=True))

    row = contract.get_view(ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type))
    assert row.status == "draft"
    assert row.is_succession is False
    assert contract.promotion_queue(key.anime_id) == []


def test_rematerialized_view_requires_reapproval_when_a_machine_cause_is_mixed_in() -> None:
    """(c) 케이스 11 — 사람 미검토 원인이 하나라도 섞이면 승계 불가(재승인 요구)."""
    assembly, _handles, contract, config = _pipeline_with_contract()
    key = _first_view_key(assembly)
    _approve_in_contract(contract, assembly, key, status="approved")

    assembly.ledger.clear()
    assembly.ledger.record_cause("enriched-manual")
    assembly.ledger.record_cause(GLOSSARY_DERIVED_CAUSE)  # 파생 산출 = 사람 미검토
    _rematerialize(assembly, config, key)

    row = contract.get_view(ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type))
    assert row.status == "validated"  # 깨끗한 재물질화 → 승인 대기(게이트 결손이면 draft)
    assert row.is_succession is False


def test_rematerialized_view_with_no_attributed_cause_does_not_succeed_approval() -> None:
    """원인 미상은 승계를 열지 않는다 — 빈 원인 목록이 "전부 사람"으로 읽히면 무단 자동 승인이다."""
    assembly, _handles, contract, config = _pipeline_with_contract()
    key = _first_view_key(assembly)
    _approve_in_contract(contract, assembly, key, status="approved")

    assembly.ledger.clear()  # 원인 0
    _rematerialize(assembly, config, key)

    row = contract.get_view(ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type))
    assert row.is_succession is False
    assert row.status != "approved"


def test_newly_materialized_view_is_left_to_the_normal_approval_flow() -> None:
    """직전 뷰가 없으면 판정을 부르지 않는다 — 없는 승인을 승계했다고 말하지 않는다."""
    assembly, _handles, _contract, _config = _pipeline_with_contract()
    applied = assembly.view_repository.view_store.applied
    assert applied == []  # 첫 잡의 뷰는 전부 신규 산출


def test_published_view_stays_succeedable_across_rematerialization() -> None:
    """게시 중인 뷰도 승계 대상 — 데이터-only 변경마다 전건 재승인을 부르지 않는다."""
    assembly, _handles, contract, config = _pipeline_with_contract()
    key = _first_view_key(assembly)
    _approve_in_contract(contract, assembly, key, status="published")

    assembly.ledger.clear()
    assembly.ledger.record_cause("meta-correction")
    _rematerialize(assembly, config, key)

    row = contract.get_view(ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type))
    assert row.status == "approved"  # 재게시 대기(승격 워커가 새 payload를 올린다)
    assert row.is_succession is True


# ── 판정 입력 구성 ───────────────────────────────────────────────────
def test_succession_input_counts_only_signals_that_are_new_to_this_version() -> None:
    """이미 사람이 보고 승인한 신호는 재검토 사유가 아니다 — 새로 켜진 것만 새 신호다."""
    assembly, _handles, _contract, _config = _pipeline_with_contract()
    key = _first_view_key(assembly)
    view = replace(
        assembly.view_repository.get_view(key), signal_harness=True, signal_name_auto=True
    )
    prior = PriorView(status="approved", signals=frozenset({"signal_harness"}))

    inp = succession_input_for(prior, view, SuccessionCauses(causes=()))

    assert inp.new_signals == frozenset({"signal_name_auto"})


@pytest.mark.parametrize(
    ("field_name", "value"),
    [
        ("gate2_passed", False),
        ("signal_forward_bleed", True),
        ("isolation_marker", "schema_reject"),
    ],
    ids=["gate2_failed", "quarantine_flagged", "isolated"],
)
def test_succession_input_reports_gates_dirty_for_any_blocking_state(field_name, value) -> None:
    """게이트·검역·격리 중 하나라도 걸리면 clean이 아니다 — 승계 불가의 착지가 draft로 떨어진다."""
    assembly, _handles, _contract, _config = _pipeline_with_contract()
    key = _first_view_key(assembly)
    view = replace(assembly.view_repository.get_view(key), **{field_name: value})

    inp = succession_input_for(PriorView(status="approved"), view, SuccessionCauses())

    assert inp.gates_clean is False


def test_digested_human_command_is_recorded_as_a_human_resolved_cause() -> None:
    """소화 **성공**한 사람 명령이 원인 축에 남는다(승계 (a)의 명령 성분)."""
    assembly, handles, _contract, _config = _pipeline_with_contract()
    assembly.ledger.clear()
    entry = handles["stores"].process.glossary_entries(E2E_ANIME)[0]
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2))
    ctx = NodeContext(
        job=spec,
        config=config_snapshot(ratios={"default": 1.0}),
        observer=RunObserver.for_job(spec.job_id, CollectingAlertSink()),
    )

    command = ReviewCommand(
        command_id=uuid.UUID(int=1),
        anime_id=E2E_ANIME,
        command_type="glossary_correct",
        target_key={"entity_id": entry.entity_id, "lang": "ko"},
        correction={"display_ko": "교정된 표기"},
    )

    assert assembly.digesters["glossary_correct"](command, ctx) is True
    assert all(cause.human_resolved for cause in assembly.ledger.causes)
    assert assembly.ledger.succession_causes().causes


def test_failed_command_digestion_is_not_recorded_as_a_cause() -> None:
    """소화 실패(비차단 잔존)는 원인이 아니다 — 해소되지 않은 항목이 승계를 열면 안 된다."""
    assembly, _handles, _contract, _config = _pipeline_with_contract()
    assembly.ledger.clear()
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2))
    ctx = NodeContext(
        job=spec,
        config=config_snapshot(ratios={"default": 1.0}),
        observer=RunObserver.for_job(spec.job_id, CollectingAlertSink()),
    )

    command = ReviewCommand(
        command_id=uuid.UUID(int=2),
        anime_id=E2E_ANIME,
        command_type="glossary_correct",
        target_key={"entity_id": "없는-엔티티", "lang": "ko"},
        correction={"display_ko": "교정된 표기"},
    )

    assert assembly.digesters["glossary_correct"](command, ctx) is False
    assert assembly.ledger.causes == []


# ── 추출 변경 → 구간 밖 경계 뷰 ───────────────────────────────────────
def _append_extracted(store: RematerializeTrackingDeltaStore, *, episode: int, block: Block):
    return store.append_version(
        anime_id=E2E_ANIME,
        episode_ordinal=episode,
        block=block,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=(
            DeltaFact(
                block=block,
                kind=DeltaKind.NEW,
                fold_key="topic:재추출",
                payload={"content": "재추출 본문"},
                citations=(),
            ),
        ),
    )


def test_extract_append_registers_a_rematerialize_trigger() -> None:
    """추출 append가 장부에 남는다 — 보강 append만 잇던 비대칭을 없앤다."""
    ledger = RematerializeLedger()
    store = RematerializeTrackingDeltaStore(build_e2e_deps()[0].stores.delta, ledger)

    _append_extracted(store, episode=1, block=Block.EPISODE_SUMMARY)

    assert [(d.block, d.source_episode) for d in ledger.extracted] == [
        (Block.EPISODE_SUMMARY.value, 1)
    ]
    assert [c.human_resolved for c in ledger.causes] == [False]  # 추출은 사람 미검토분


def test_repeated_extract_appends_to_one_chain_stay_a_single_trigger() -> None:
    """같은 체인 재append는 같은 반경이다 — 버전마다 트리거를 늘리면 판별만 그 수만큼 반복된다."""
    ledger = RematerializeLedger()
    store = RematerializeTrackingDeltaStore(build_e2e_deps()[0].stores.delta, ledger)

    _append_extracted(store, episode=1, block=Block.EPISODE_SUMMARY)
    _append_extracted(store, episode=1, block=Block.EPISODE_SUMMARY)

    assert len(ledger.extracted) == 1


def test_extract_change_rematerializes_views_in_a_job_with_no_generation_range() -> None:
    """신규 회차 0 증분 잡 — 생성 구간이 비어 있어도 추출 변경이 닿는 뷰는 재물질화된다(전/후 대조).

    이 잡의 base plan은 0이라 트리거가 없으면 계획도 0이다. 추출이 남긴 버전이 접히는 뷰가 계획에
    합류하는 것이 종전에 비어 있던 자리다(그 뷰는 옛 delta 그대로 남았다).
    """
    assembly, _handles, _contract, config = _pipeline_with_contract()
    node = assembly.nodes[MATERIALIZE]
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())
    assert node.plan(spec, config) == []  # 전: 트리거 0 = 계획 0

    _append_extracted(assembly.nodes[EXTRACT].delta_store, episode=1, block=Block.EPISODE_SUMMARY)

    after = [ViewKey(**u.coords) for u in node.plan(spec, config)]
    # 후: 그 회차 경계의 **원어** 뷰가 합류한다(EN-first — 원어 확정 노드는 원어 축만 계획).
    assert [(key.boundary_n, key.lang) for key in after] == [(1, "en")]

    # 번역 동반은 translate 노드의 자체 스윕이 진다 — 원어가 재확정돼 스냅샷 지문이 바뀐 뒤에
    # 계획되므로(노드 순서 = materialize → translate), 원어 단위를 실행하고 나면 잡힌다.
    ctx = NodeContext(
        job=spec, config=config, observer=RunObserver.for_job(spec.job_id, CollectingAlertSink())
    )
    for unit in node.plan(spec, config):
        node.run(unit, ctx)
    ko_after = [ViewKey(**u.coords) for u in assembly.nodes[TRANSLATE].plan(spec, config)]
    assert (1, "ko") in [(key.boundary_n, key.lang) for key in ko_after]


def test_extract_change_rematerializes_boundary_views_outside_the_generation_range() -> None:
    """요청 구간이 기존 뷰보다 좁은 잡 — 구간 밖 경계 뷰가 재물질화 대상에 합류한다(전/후 대조).

    재추출·격리 회차 재시도처럼 구간이 좁은 잡에서, 새 버전이 접히는 구간 밖 경계 뷰는 base plan이
    잡지 않는다 — 종전에는 그 자리가 통째로 비어 옛 delta 그대로 남았다(어드민 화면에는 정상
    게시본으로 보이는 스테일이다).
    """
    assembly, _handles, _contract, config = _pipeline_with_contract()
    node = assembly.nodes[MATERIALIZE]
    narrow = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=1))
    before = [ViewKey(**u.coords) for u in node.plan(narrow, config)]
    assert [key for key in before if key.boundary_n > 1] == []  # 전: 구간 밖 경계는 계획 밖

    _append_extracted(assembly.nodes[EXTRACT].delta_store, episode=2, block=Block.EPISODE_SUMMARY)

    after = [ViewKey(**u.coords) for u in node.plan(narrow, config)]
    # 후: 구간 밖 경계의 **원어** 뷰가 합류(EN-first). 번역 동반은 translate 스윕 몫이다.
    assert [(key.boundary_n, key.lang) for key in after if key.boundary_n > 1] == [(2, "en")]


def test_deterministic_music_appends_also_ride_the_rematerialize_ledger() -> None:
    """결정론 06 append도 같은 장부를 탄다 — 곡 목록 변경의 반경도 요청 구간과 무관하다."""
    assembly, _handles, _contract, _config = _pipeline_with_contract()
    appender = assembly.nodes[COLLECT]._appender

    assert isinstance(appender.delta_store, RematerializeTrackingDeltaStore)
    assert appender.delta_store.ledger is assembly.ledger


def test_extract_trigger_does_not_create_views_that_were_never_materialized() -> None:
    """추출 트리거의 후보 모수는 **이미 산출된 뷰**다 — 신규 뷰 산출은 요청 구간 plan 몫이다."""
    assembly, _handles, _contract, _config = _pipeline_with_contract()
    node = assembly.nodes[MATERIALIZE]
    existing = set(assembly.view_repository.view_markers())
    empty = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())

    delta_store = assembly.nodes[EXTRACT].delta_store
    _append_extracted(delta_store, episode=1, block=Block.EPISODE_SUMMARY)

    for candidate in node.discriminated(empty):
        marker = (
            candidate.key.anime_id,
            candidate.key.boundary_n,
            candidate.key.lang,
            candidate.key.block_type,
        )
        assert marker in existing


def test_changed_delta_trigger_does_not_create_views_beyond_the_materialized_boundaries() -> None:
    """바뀐 delta 축의 후보 모수도 **이미 산출된 뷰**다 — 곡 append가 범위 밖 경계에 뷰를 새로 못 만든다.

    곡 자산은 등록 회차 끝까지의 OP·ED라, 1기만 발주해도 뒷 시즌 회차의 곡 delta가 장부에 오른다. 종전에는
    그 회차부터 회차축 끝까지 아직 없는 경계마다 삽입곡 뷰만 생겼다.
    """
    from pipeline.materialize.input_hash import ChangedDelta

    assembly, _handles, _contract, _config = _pipeline_with_contract()
    node = assembly.nodes[MATERIALIZE]
    existing = set(assembly.view_repository.view_markers())
    produced = max(marker[1] for marker in existing)
    axis_end = max(assembly.view_repository.ordinals(E2E_ANIME))
    assert axis_end > produced  # 전제: 회차축이 산출 경계보다 길다(뒤 회차가 등록만 된 상태)

    assembly.ledger.record_changed(
        ChangedDelta(delta_id="song:later", block=Block.MUSIC_RELEASES.value, source_episode=produced + 1)
    )
    empty = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())

    for candidate in node.discriminated(empty):
        marker = (
            candidate.key.anime_id,
            candidate.key.boundary_n,
            candidate.key.lang,
            candidate.key.block_type,
        )
        assert marker in existing


def test_the_tracking_wrapper_mirrors_every_delta_store_method() -> None:
    """래퍼가 포트의 한 메서드라도 빠뜨리면 그 경로는 조립된 실행에서만 AttributeError로 죽는다.

    실측 — 주제어 목록의 모수가 작품 축으로 옮겨가며 포트에 `active_episodes`가 늘었는데 래퍼가
    그대로여서, 주제어를 쓰는 블록 4종이 실 파이프라인에서 전부 예외로 떨어졌다. 결정적 스위트는
    노드에 저장소를 직접 물려 도니 구조적으로 못 잡는 자리라, 표면 일치를 문면으로 못박는다.
    """
    from pipeline.extract.store import DeltaStore

    port = {
        name
        for name in vars(DeltaStore)
        if not name.startswith("_") and callable(getattr(DeltaStore, name, None))
    }
    missing = {name for name in port if not hasattr(RematerializeTrackingDeltaStore, name)}
    assert missing == set(), f"래퍼에 없는 포트 메서드: {sorted(missing)}"


def test_the_tracking_wrapper_passes_the_work_axis_through_to_the_inner_store() -> None:
    """주제어 목록의 모수는 작품 축이라 래퍼를 그냥 통과해야 한다(잡 축으로 좁히지 않는다)."""
    ledger = RematerializeLedger()
    inner = build_e2e_deps()[0].stores.delta
    store = RematerializeTrackingDeltaStore(inner, ledger)
    _append_extracted(store, episode=2, block=Block.CLUE_BOARD)
    _append_extracted(store, episode=5, block=Block.CLUE_BOARD)
    assert store.active_episodes(E2E_ANIME, Block.CLUE_BOARD) == [2, 5]


def test_a_view_patch_keeps_the_approval_it_already_had() -> None:
    """어드민 직접 교정은 **사람이 쓴 값**이라 재승인을 요구하지 않는다 — 그것이 「바로 반영」의 뜻이다.

    교정본은 새 판으로 쌓이고 물질화 규칙대로 draft로 내려가지만, 승계 판정이 그 자리에서 돌아
    approved를 되돌려 준다(원인이 사람 미검토분이 아니고 새 위험 신호도 붙지 않으므로). 이 경로가
    끊기면 어드민은 자기가 방금 쓴 문장을 다시 승인해야 한다.
    """
    import uuid

    from orchestration.increment import digest_commands
    from orchestration.job import JobSpec, JobType
    from orchestration.store import ReviewCommand
    from orchestration.store_memory import InMemoryJobStore

    assembly, _handles, contract, config = _pipeline_with_contract()
    key = _first_view_key(assembly)
    _approve_in_contract(contract, assembly, key, status="approved")
    view = assembly.view_repository.get_view(key)
    path = view.card_targets[0].view_path if view.card_targets else ""

    assembly.ledger.clear()
    command = ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=key.anime_id,
        command_type="delta_correct",
        target_key=key.as_dict(),
        correction={"view_path": path, "corrected_fields": {"title": "사람이 고친 제목"}},
    )
    job_store = InMemoryJobStore()
    job_store.put_command(command)
    spec = JobSpec(
        job_id=uuid.uuid4(),
        job_type=JobType.INCREMENTAL,
        anime_id=key.anime_id,
        episode_range=EpisodeRange.empty(),
        command_scope=(command.command_id,),
    )
    observer = RunObserver.for_job(spec.job_id, CollectingAlertSink())
    ctx = NodeContext(job=spec, config=config, observer=observer)
    digest_commands(
        job_store, ctx, assembly.digesters, observer, MutableClock()(),
        scope=(command.command_id,),
    )

    row = contract.get_view(ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type))
    assert row.status == "approved"  # 재승인 요구 없음
    assert "사람이 고친 제목" in str(assembly.view_repository.get_view(key).payload)


def _digest_now(assembly, config, command: ReviewCommand) -> None:
    """명령 1건을 조립의 소화기(원인 기록 래퍼 포함)로 바로 소화한다."""
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())
    ctx = NodeContext(
        job=spec, config=config, observer=RunObserver.for_job(spec.job_id, CollectingAlertSink())
    )
    assert assembly.digesters[command.command_type](command, ctx) is True


def test_a_view_patch_cause_is_attached_to_that_view_only() -> None:
    """뷰 직접 교정의 원인은 그 뷰에만 붙고 잡 원인에는 남지 않는다 — 같은 잡의 다른 뷰가 그 원인으로
    「전부 사람 해소분」이 되면 사람이 본 적 없는 산출이 승인을 잇는다."""
    assembly, _handles, _contract, config = _pipeline_with_contract()
    key = _first_view_key(assembly)
    path = assembly.view_repository.get_view(key).card_targets[0].view_path
    assembly.ledger.clear()

    _digest_now(
        assembly,
        config,
        ReviewCommand(
            command_id=uuid.uuid4(),
            anime_id=key.anime_id,
            command_type="delta_correct",
            target_key=key.as_dict(),
            correction={"view_path": path, "corrected_fields": {"title": "사람이 고친 제목"}},
        ),
    )

    assert assembly.ledger.succession_causes().causes == ()
    assert [c.kind for c in assembly.ledger.view_causes_for(key)] == ["command:delta_correct"]
    other = ViewKey(key.anime_id, key.boundary_n, "ko", key.block_type)
    assert assembly.ledger.view_causes_for(other) == ()


def test_a_root_fact_correction_stays_a_job_cause() -> None:
    """근원 사실 교정은 같은 사실이 실린 여러 경계·두 언어 뷰를 바꾸므로 종전대로 잡 원인이다."""
    assembly, handles, _contract, config = _pipeline_with_contract()
    key = _first_view_key(assembly)
    fact = handles["stores"].delta.active_version(E2E_ANIME, key.boundary_n, Block.EPISODE_SUMMARY)
    assembly.ledger.clear()

    _digest_now(
        assembly,
        config,
        ReviewCommand(
            command_id=uuid.uuid4(),
            anime_id=key.anime_id,
            command_type="delta_correct",
            target_key=key.as_dict(),
            correction={
                "fold_key": fact.facts[0].fold_key,
                "corrected_fields": {"synopsisText": "어드민이 고친 줄거리."},
            },
        ),
    )

    kinds = {c.kind for c in assembly.ledger.succession_causes().causes}
    assert {"command:delta_correct", "corrected"} <= kinds
    assert assembly.ledger.view_causes == {}


def test_a_machine_retranslation_over_a_translation_edit_stacks_without_touching_its_approval() -> None:
    """번역 대표 판이 사람 수정본이면 원어가 승인 계열이어도 기계 재번역은 판으로만 쌓인다(원천 갈래 폐쇄)."""
    assembly, _handles, contract, _config = _pipeline_with_contract()
    en_key = _first_view_key(assembly)
    ko_key = ViewKey(en_key.anime_id, en_key.boundary_n, "ko", en_key.block_type)
    store = assembly.view_repository.view_store
    inner = getattr(store, "inner", store)
    machine = assembly.view_repository.get_view(ko_key)
    inner.write_view(
        replace(machine, payload={**dict(machine.payload), "edited": "사람"}, admin_edited=True)
    )
    _approve_in_contract(contract, assembly, en_key, status="approved")
    _approve_in_contract(contract, assembly, ko_key, status="published")
    applied_before = len(store.applied)

    assembly.ledger.clear()
    assembly.ledger.record_cause(GLOSSARY_DERIVED_CAUSE)
    assembly.view_repository.write_view(replace(machine, payload={**dict(machine.payload), "rev": 2}))

    row = contract.get_view(
        ContractViewKey(ko_key.anime_id, ko_key.boundary_n, ko_key.lang, ko_key.block_type)
    )
    assert row.status == "published"  # 대표(교정본)의 게시 상태는 그대로
    assert store.applied[applied_before:] == []
    assert store.stacked == [ko_key]
    assert assembly.view_repository.get_view(ko_key).admin_edited is True
    marker = (ko_key.anime_id, ko_key.boundary_n, ko_key.lang, ko_key.block_type)
    assert inner.version_log[marker][-1].status in ("validated", "draft")


def test_a_machine_retranslation_succeeds_from_the_approved_source_view() -> None:
    """A-2 — 원어 형제가 승인 계열이면 기계 재번역도 자동 승계되고 기계 승계 표식(raw)이 남는다.

    번역은 내용 판단 권한이 0이라(항목 집합·내용은 원어 확정분) 원어에 대한 사람 판정이 그대로
    유효하다 — 이 갈래가 없으면 글로서리 파생 재번역마다 전 번역 뷰가 재승인 대기로 떨어진다.
    """
    assembly, _handles, contract, _config = _pipeline_with_contract()
    en_key = _first_view_key(assembly)  # 정렬상 en이 먼저다
    ko_key = ViewKey(en_key.anime_id, en_key.boundary_n, "ko", en_key.block_type)
    _approve_in_contract(contract, assembly, en_key, status="approved")
    _approve_in_contract(contract, assembly, ko_key, status="approved")

    assembly.ledger.clear()
    assembly.ledger.record_cause(GLOSSARY_DERIVED_CAUSE)  # 기계 원인 — A-2 없이는 재승인 요구
    stored = assembly.view_repository.get_view(ko_key)
    # 재번역 착지 — 노드가 부르는 영속 경로 그대로(본문이 달라진 산출이어야 새 판·승계가 돈다)
    assembly.view_repository.write_view(replace(stored, payload={**dict(stored.payload), "rev": 2}))

    row = contract.get_view(
        ContractViewKey(ko_key.anime_id, ko_key.boundary_n, ko_key.lang, ko_key.block_type)
    )
    assert row.status == "approved"
    assert row.is_succession is True
    assert row.succession_from_source is True  # 사람 해소분 승계와 감사에서 갈리는 표식


def test_a_machine_retranslation_over_an_edited_source_awaits_reapproval() -> None:
    """원어 대표 판이 사람 수정본이면 원천 상태 갈래가 닫힌다 — 번역 새 판은 대표가 되되 승인 대기."""
    assembly, _handles, contract, _config = _pipeline_with_contract()
    en_key = _first_view_key(assembly)
    ko_key = ViewKey(en_key.anime_id, en_key.boundary_n, "ko", en_key.block_type)
    store = assembly.view_repository.view_store
    inner = getattr(store, "inner", store)
    source = assembly.view_repository.get_view(en_key)
    inner.write_view(
        replace(source, payload={**dict(source.payload), "edited": "사람"}, admin_edited=True)
    )
    _approve_in_contract(contract, assembly, en_key, status="approved")
    _approve_in_contract(contract, assembly, ko_key, status="approved")
    versions_before = inner.active_version(ko_key)

    assembly.ledger.clear()
    assembly.ledger.record_cause(GLOSSARY_DERIVED_CAUSE)  # 기계 원인 — 갈래가 닫히면 재승인 요구
    stored = assembly.view_repository.get_view(ko_key)
    assembly.view_repository.write_view(replace(stored, payload={**dict(stored.payload), "rev": 2}))

    row = contract.get_view(
        ContractViewKey(ko_key.anime_id, ko_key.boundary_n, ko_key.lang, ko_key.block_type)
    )
    assert inner.active_version(ko_key) == versions_before + 1  # 번역은 교정본이 아니라 새 판이 대표
    assert row.status == "validated"
    assert row.is_succession is False
    assert row.succession_from_source is False


def test_a_machine_retranslation_without_an_approved_source_awaits_reapproval() -> None:
    """A-2 폐쇄 갈래 — 원어가 재승인 대기면 그 번역도 기계 승계로 열리지 않는다(과차단 방향)."""
    assembly, _handles, contract, _config = _pipeline_with_contract()
    en_key = _first_view_key(assembly)
    ko_key = ViewKey(en_key.anime_id, en_key.boundary_n, "ko", en_key.block_type)
    _approve_in_contract(contract, assembly, en_key, status="validated")  # 원어 = 재승인 대기
    _approve_in_contract(contract, assembly, ko_key, status="approved")

    assembly.ledger.clear()
    assembly.ledger.record_cause(GLOSSARY_DERIVED_CAUSE)
    stored = assembly.view_repository.get_view(ko_key)
    assembly.view_repository.write_view(replace(stored, payload={**dict(stored.payload), "rev": 2}))

    row = contract.get_view(
        ContractViewKey(ko_key.anime_id, ko_key.boundary_n, ko_key.lang, ko_key.block_type)
    )
    assert row.status == "validated"  # 재승인 대기(자동 승계 없음)
    assert row.is_succession is False
    assert row.succession_from_source is False


def test_a_draft_view_rewritten_with_the_same_output_returns_to_the_validation_queue() -> None:
    """승인 취소 뒤 재생성이 같은 산출이어도 draft에 갇히지 않는다 — 판은 그대로, 클린 전이만 다시.

    어드민 승인은 승인 대기만, 검역 해제는 검역 draft만 받는다. 무판이 클린 전이까지 건너뛰면 승인 취소
    → 재생성 동선(취소 직후 재생성 적재 폼)과 강등·끊긴 잡이 남긴 draft가 빠져나올 길이 없다.
    """
    assembly, _handles, contract, config = _pipeline_with_contract()
    key = _first_view_key(assembly)
    _approve_in_contract(contract, assembly, key, status="draft")  # 승인 취소 상태
    store = assembly.view_repository.view_store
    inner = getattr(store, "inner", store)
    versions_before = inner.active_version(key)

    assembly.ledger.clear()
    _run_materialize_unit(assembly, config, key)

    row = contract.get_view(ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type))
    assert inner.active_version(key) == versions_before  # 새 판은 없다
    assert row.status == "validated"


def test_an_unchanged_translation_over_a_demoted_source_still_awaits_reapproval() -> None:
    """원어가 승인 대기로 떨어졌는데 번역 산출이 그대로면, 번역도 새 판으로 재검수에 온다.

    무판이면 번역만 승인 상태로 남아 원어가 승인 대기에 묻힌다 — 번역 승인이 원어를 함께 올리는
    동반 승인 동선이 끊긴다.
    """
    assembly, _handles, contract, _config = _pipeline_with_contract()
    en_key = _first_view_key(assembly)
    ko_key = ViewKey(en_key.anime_id, en_key.boundary_n, "ko", en_key.block_type)
    _approve_in_contract(contract, assembly, en_key, status="validated")  # 원어 = 재승인 대기
    _approve_in_contract(contract, assembly, ko_key, status="approved")
    store = assembly.view_repository.view_store
    inner = getattr(store, "inner", store)
    versions_before = inner.active_version(ko_key)

    assembly.ledger.clear()
    assembly.ledger.record_cause(GLOSSARY_DERIVED_CAUSE)
    stored = assembly.view_repository.get_view(ko_key)
    assembly.view_repository.write_view(replace(stored, judge_input_digest="re-judged"))  # 같은 산출

    row = contract.get_view(
        ContractViewKey(ko_key.anime_id, ko_key.boundary_n, ko_key.lang, ko_key.block_type)
    )
    assert inner.active_version(ko_key) == versions_before + 1
    assert row.status == "validated"
    assert row.is_succession is False


def test_an_unchanged_translation_keeps_its_approval_when_succession_would_keep_it() -> None:
    """원어가 승인 대기여도 사람 해소 원인만 있는 잡이면 승계가 승인을 잇는다 — 새 판을 쌓지 않는다.

    새 판을 쌓아도 대표 판·재게시만 바뀌고 다음 잡에 같은 조건이 또 참이라 판이 잡마다 쌓인다.
    """
    assembly, _handles, contract, _config = _pipeline_with_contract()
    en_key = _first_view_key(assembly)
    ko_key = ViewKey(en_key.anime_id, en_key.boundary_n, "ko", en_key.block_type)
    _approve_in_contract(contract, assembly, en_key, status="validated")
    _approve_in_contract(contract, assembly, ko_key, status="published")
    store = assembly.view_repository.view_store
    inner = getattr(store, "inner", store)
    versions_before = inner.active_version(ko_key)

    assembly.ledger.clear()
    assembly.ledger.record_cause("enriched-manual")  # 사람 해소 원인만
    stored = assembly.view_repository.get_view(ko_key)
    for n in range(3):
        assembly.view_repository.write_view(replace(stored, judge_input_digest=f"re-judged-{n}"))

    row = contract.get_view(
        ContractViewKey(ko_key.anime_id, ko_key.boundary_n, ko_key.lang, ko_key.block_type)
    )
    assert inner.active_version(ko_key) == versions_before
    assert row.status == "published"


def test_an_unchanged_translation_over_a_demoted_source_keeps_a_human_edit() -> None:
    """원어 비승인으로 번역을 재판정에 보낼 때도 교정본 유지는 그대로다 — 사람 문장을 기계 문장으로
    덮지 않는다(교정 바탕과 같은 산출)."""
    assembly, _handles, contract, _config = _pipeline_with_contract()
    en_key = _first_view_key(assembly)
    ko_key = ViewKey(en_key.anime_id, en_key.boundary_n, "ko", en_key.block_type)
    store = assembly.view_repository.view_store
    inner = getattr(store, "inner", store)
    machine = assembly.view_repository.get_view(ko_key)
    inner.write_view(
        replace(machine, payload={**dict(machine.payload), "edited": "사람"}, admin_edited=True)
    )
    _approve_in_contract(contract, assembly, en_key, status="validated")
    _approve_in_contract(contract, assembly, ko_key, status="published")
    versions_before = inner.active_version(ko_key)

    assembly.ledger.clear()
    assembly.ledger.record_cause(GLOSSARY_DERIVED_CAUSE)  # 기계 원인 — 승계가 번역을 내릴 잡
    assembly.view_repository.write_view(replace(machine, judge_input_digest="re-judged"))

    assert inner.active_version(ko_key) == versions_before
    assert assembly.view_repository.get_view(ko_key).admin_edited is True


def test_an_unchanged_translation_that_serves_a_regenerated_summary_still_awaits_reapproval() -> None:
    """원어가 승인 대기이고 잡 원인은 사람 해소뿐인데, 그 번역 뷰가 이번 잡에 다시 만든 요약을 싣는다 — 그
    원인은 뷰에만 붙으므로 미리 재기도 그것을 봐야 한다. 새 판으로 재검수에 온다(무판 승인 유지 없음)."""
    from pipeline.assembly import RegeneratedSummary
    from pipeline.materialize.node import block_view_key
    from pipeline.process.summary import block_summary_key

    assembly, _handles, contract, _config = _pipeline_with_contract()
    en_key = _first_view_key(assembly)
    ko_key = ViewKey(en_key.anime_id, en_key.boundary_n, "ko", en_key.block_type)
    _approve_in_contract(contract, assembly, en_key, status="validated")
    _approve_in_contract(contract, assembly, ko_key, status="published")
    store = assembly.view_repository.view_store
    inner = getattr(store, "inner", store)
    versions_before = inner.active_version(ko_key)

    assembly.ledger.clear()
    assembly.ledger.record_cause("enriched-manual")  # 잡 원인은 사람 해소만
    assembly.ledger.regenerated_summaries.append(
        RegeneratedSummary(
            anime_id=ko_key.anime_id, kind="block-summary", unit_id=block_view_key(ko_key.boundary_n),
            boundary_n=ko_key.boundary_n,
            summary_key=block_summary_key(
                ko_key.anime_id, ko_key.block_type, block_view_key(ko_key.boundary_n)
            ),
        )
    )
    stored = assembly.view_repository.get_view(ko_key)
    assembly.view_repository.write_view(replace(stored, judge_input_digest="re-judged"))  # 같은 산출

    row = contract.get_view(
        ContractViewKey(ko_key.anime_id, ko_key.boundary_n, ko_key.lang, ko_key.block_type)
    )
    assert inner.active_version(ko_key) == versions_before + 1
    assert row.status == "validated"
