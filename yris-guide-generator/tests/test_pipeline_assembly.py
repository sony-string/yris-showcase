"""컴포지션 루트(`pipeline.assembly`) — 조립 계약 + mini E2E(러너 경유 전 노드 완주).

이 스위트가 검증하는 것: ① 배선 seam이 실물로 해소됐는가(cli·evalset 계약 표면) ② DAG 노드 전량이
크로스 슬라이스 포트 정합으로 조립되는가 ③ 러너를 경유해 collect→…→materialize가 **완주**하는가
④ 안전 축 컨텍스트 계약이 조용한 미평가를 허용하지 않는가(마커 #5 기지 HIGH 해소).

실 LLM 0·실 HTTP 0·실 DB 0 — 기판은 `tests/support/assembly_support.py`.
"""

from __future__ import annotations

import uuid
from dataclasses import replace
from datetime import UTC, datetime

import pytest
from adapters.anilist import AniListTitles
from adapters.tmdb import TmdbShowMeta
from llm import prompts_process
from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.dag import (
    COLLECT,
    ENRICH,
    EXTRACT,
    MAPPING_VALIDATE,
    MATERIALIZE,
    PROCESS,
    RECONCILE,
    SCORE,
    SUBTITLE_DERIVE,
    SUBTITLE_SYNOPSIS,
    TRANSLATE,
    topological_order,
)
from orchestration.job import EpisodeRange, JobStatus
from orchestration.nodes import NodeContext
from orchestration.runner import DagRunner
from orchestration.store_memory import InMemoryJobStore
from pipeline.assembly import (
    GLOSSARY_CORRECTION,
    AssemblyIncomplete,
    PipelineAssembly,
    RematerializeLedger,
    build_pipeline,
    production_deps,
)
from pipeline.collect.plot_basis import (
    ISOLATION_SUBTITLE_SYNOPSIS_UNAVAILABLE,
    PLOT_BASIS_SUBTITLE,
    PlotBasisSourceGate,
)
from pipeline.collect.settings import CollectSettings
from pipeline.extract.vocab import Block
from pipeline.materialize.gates import apply_gate2
from pipeline.materialize.input_hash import (
    CHANGE_ENTITY,
    CHANGE_EPISODE_TITLE,
    SourceChange,
)
from pipeline.materialize.models import ViewKey
from pipeline.scoring_bridge import SafetyContextError, require_safety_context
from pipeline.store_bridge import FoldKeyCollision, FoldKeyUnresolved, delta_id_for
from pipeline.subtitle.enums import CandidateState, StopReason

from tests.support.assembly_support import (
    E2E_ANIME,
    E2E_BLOCK,
    E2E_ENTITY,
    E2E_FOLD_KEY,
    build_e2e_deps,
)
from tests.support.builders import MutableClock, config_snapshot, make_spec, place_running_job

_ALL_NODES = (
    COLLECT,
    MAPPING_VALIDATE,
    SUBTITLE_DERIVE,
    SUBTITLE_SYNOPSIS,
    EXTRACT,
    RECONCILE,
    SCORE,
    ENRICH,
    PROCESS,
    MATERIALIZE,
    TRANSLATE,
)


def _assembly() -> tuple[PipelineAssembly, dict]:
    deps, handles = build_e2e_deps()
    return build_pipeline(deps), handles


def _run_pipeline(*, episodes: tuple[int, int] = (1, 2)):
    """조립 파이프라인을 러너로 완주시킨다 — 반환 (RunOutcome, assembly, handles, sink)."""
    assembly, handles = _assembly()
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(
        anime_id=E2E_ANIME, episode_range=EpisodeRange(start=episodes[0], end=episodes[1])
    )
    place_running_job(store, spec, clock)
    config = config_snapshot(ratios={"default": 1.0})
    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)
    runner = DagRunner(
        store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock
    )
    return runner.run(spec, config, observer), assembly, handles, sink


# ── 배선 seam 해소 ───────────────────────────────────────────────────
def test_cli_node_registry_seam_imports_without_building_nodes() -> None:
    """`orchestration.cli`의 import 계약이 실물로 해소된다(지연 매핑 — import는 부작용 0)."""
    from orchestration.cli import _assemble_nodes

    nodes, digesters, run_modes = _assemble_nodes()
    assert nodes is not None
    assert digesters is not None
    assert run_modes is not None  # 증분 실행 모드 레지스트리(due 링크 재검증 — 케이스 35)


def test_node_registry_access_without_provider_fails_loud() -> None:
    """provider 미등록 접근은 빈 레지스트리로 위장하지 않고 명시 실패한다(조용한 성공 금지)."""
    with pytest.raises(AssemblyIncomplete):
        production_deps({})


def test_eval_scorers_seam_binds_pipeline_checkers_into_runner_registry() -> None:
    """`evalset.binding`이 파이프라인 검사기를 실제로 싣는다(이중 채점기 가드 통과)."""
    from evalset.binding import production_registry

    registry = production_registry()
    assert registry.rules  # 미머지 빈 레지스트리가 아니다.
    assert all(case_id.startswith("fdh-") for case_id in registry.rules)
    assert all(
        not type(checker).__module__.startswith("evalset")
        for checker in registry.rules.values()
    )


# ── 조립 계약 ────────────────────────────────────────────────────────
def test_build_pipeline_assembles_every_dag_node() -> None:
    assembly, _ = _assembly()
    assert sorted(assembly.nodes) == sorted(_ALL_NODES)
    for node_id in topological_order():
        assert assembly.nodes[node_id].node_id == node_id


def test_build_pipeline_registers_digesters_for_wired_command_types() -> None:
    """배선된 소화기 유형 — 명령 어휘 전량(적재만 되고 소화되지 않는 유형 0).

    자막 4종 + glossary·소스매핑 + 링크 2종 + 게시 판단 2종 + **뷰 4튜플 3종**(블록 재생성·재번역·
    delta 교정) + 등장인물 결정 8종. 어휘에 있는데 소화기가 없는 유형은 적재되는 순간 영구 미소화로 남는다.
    """
    assembly, _ = _assembly()
    assert sorted(assembly.digesters) == [
        "block_regen",  # 뷰 재생성 예약(물질화 소유)
        "cast_designate",  # 등장인물 결정 — 사람 값 자리에 적고 전체 재검사(FDH-355)
        "cast_designate_clear",
        "delta_correct",  # 교정판 delta append(append-only — 물리 수정 아님)
        "enrich_promote",
        "enrich_reject",
        "entity_merge",
        "entity_split",  # 회차 기준 나누기 — 규칙 + 새 인물(FDH-355)
        "entity_split_clear",
        "entity_unmerge",
        "glossary_correct",
        "mapping_correct",
        "portrait_reveal",
        "portrait_reveal_clear",
        "retranslate",  # 그 뷰 번역 무효화 + 재생성 예약
        "soft_hide",  # 집행은 쓰기 계약이 마쳤다 — 미등록이면 잡마다 소화 실패 마커가 쌓인다
        "soft_hide_release",  # 내림의 반대 방향(억제 해제)
        "song_link_confirm",
        "song_link_reject",
        "source_mapping_correct",  # — collect 소유(자막 mapping_correct와 별개 유형)
        "subtitle_absence_confirm",  # 회차 단위 부재 확정(파일 단위 매핑 교정과 별개 유형)
    ]


def test_reconcile_node_receives_both_reveal_axes_and_the_cross_script_link() -> None:
    """reveal 산정은 자막 표면 축과 원문 스캔 축이 함께 서야 성립한다 — 하나만 배선하면 그 축의 등장
    증거가 통째로 사라지고, 연결이 없으면 KO·JA 표면의 하향이 구조적으로 전부 불발이다."""
    from pipeline.store_bridge import (
        CombinedRevealEvidence,
        GlossarySurfaceLinks,
        SourceProseRevealEvidence,
        SubtitleRevealEvidence,
    )

    node = _assembly()[0].nodes[RECONCILE]
    assert isinstance(node.evidence, CombinedRevealEvidence)
    assert [type(source) for source in node.evidence.sources] == [
        SubtitleRevealEvidence,
        SourceProseRevealEvidence,
    ]
    assert isinstance(node.links, GlossarySurfaceLinks)


def test_process_node_receives_shared_relevance_module() -> None:
    """마커 #2 — 관련도 공용 결정적 모듈 정본 주입(로컬 프록시 치환·divergence 0 구조 보장)."""
    from pipeline.materialize.relevance import SHARED_RELEVANCE

    assembly, _ = _assembly()
    # 링크 수집 단위를 얹은 래퍼(SongLinkingProcessNode)가 감싸도 주입은 그대로여야 한다.
    assert assembly.nodes[PROCESS].base.relevance is SHARED_RELEVANCE


def test_extract_node_receives_armed_harness_binder() -> None:
    """마커 #3 — extract가 (작품×회차) 바인딩 채점기·안전 검사를 받는다(union 장착)."""
    node = _assembly()[0].nodes[EXTRACT]
    assert node.harness_binder is not None
    binding = node.harness_binder.bind(E2E_ANIME, 3)
    assert binding.scorer.boundary_n == 3
    assert callable(binding.safety_check)


# ── 자막 사용 작품의 줄거리 원천 배선 ─────────────────────────────────
def _run_subtitle_mode_pipeline(*, synopsis_stage: bool):
    """자막 사용을 켠 작품으로 러너를 완주시킨다. 픽스처 위키 줄거리는 전부 짧아 전 회차가 자막 원천이다."""
    deps, handles = build_e2e_deps()
    collect = CollectSettings(use_subtitle=True, subtitle_synopsis_stage=synopsis_stage)
    assembly = build_pipeline(replace(deps, settings=replace(deps.settings, collect=collect)))
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2))
    place_running_job(store, spec, clock)
    sink = CollectingAlertSink()
    runner = DagRunner(store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock)
    observer = RunObserver.for_job(spec.job_id, sink)
    outcome = runner.run(spec, config_snapshot(ratios={"default": 1.0}), observer)
    return outcome, handles, sink


class _BlockEpisodes:
    """블록별 활성 회차만 아는 delta 저장소 대역."""

    def __init__(self, by_block: dict[Block, set[int]]) -> None:
        self._by_block = by_block

    def active_episodes(self, anime_id: int, block: Block) -> list[int]:
        return sorted(self._by_block.get(block, set()))


def test_extraction_history_for_plot_basis_ignores_blocks_that_do_not_read_the_plot() -> None:
    """곡 delta만 있는 회차는 줄거리로 추출된 게 아니다 — 위키로 고정하면 예고문을 줄거리로 읽게 된다."""
    from pipeline.assembly import _plot_extracted_episodes

    history = _plot_extracted_episodes(
        _BlockEpisodes(
            {
                Block.EPISODE_SUMMARY: {1, 2},
                Block.CHARACTER_GRAPH: {3},
                Block.MUSIC_RELEASES: {4},
                Block.SEASON_SUMMARY: {5},
            }
        )
    )
    assert history(E2E_ANIME) == {1, 2, 3}


def test_collect_node_is_assembled_with_the_extraction_history() -> None:
    node = _assembly()[0].nodes[COLLECT].base
    assert callable(node.extracted_episodes)


def test_music_wrapped_collect_node_answers_drift_from_the_chunk() -> None:
    """래퍼가 드리프트 물음을 base에 넘기지 않으면 자막 사용을 켠 첫 잡에서 회차마다 드리프트 경보가 뜬다."""
    deps, _handles = build_e2e_deps()
    collect = CollectSettings(use_subtitle=True, subtitle_synopsis_stage=True)
    node = build_pipeline(replace(deps, settings=replace(deps.settings, collect=collect))).nodes[COLLECT]
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=1))
    sink = CollectingAlertSink()
    ctx = NodeContext(job=spec, config=config_snapshot(), observer=RunObserver.for_job(spec.job_id, sink))
    unit = next(u for u in node.plan(spec, ctx.config) if "n" in u.coords)
    assert node.artifact_missing(unit) is True
    node.run(unit, ctx)
    assert node.artifact_missing(unit) is False


def test_subtitle_mode_without_the_synopsis_stage_stops_the_job_at_collect() -> None:
    """자막 줄거리 단계가 없는 동안 자막 원천 회차가 범위에 있으면 LLM 한 콜 전에 수집이 세운다."""
    outcome, handles, _sink = _run_subtitle_mode_pipeline(synopsis_stage=False)

    assert outcome.final_status is JobStatus.FAILED
    assert outcome.blocked_node == COLLECT
    assert [trace.node for trace in outcome.traces] == [COLLECT]
    assert handles["stores"].collect.plot_basis(E2E_ANIME) == {1: PLOT_BASIS_SUBTITLE, 2: PLOT_BASIS_SUBTITLE}


# ── 자막 줄거리 단계 조립 ──────────────────────────────────────────────
def _synopsis_deps(*, store: bool = True, config: bool = True, verify_model: bool = True):
    from pipeline.subtitle.synopsis.config import SynopsisConfig
    from pipeline.subtitle.synopsis.store_memory import InMemorySynopsisStore

    deps, handles = build_e2e_deps()
    roles = [("subtitle_synopsis", "fake-sol")]
    if verify_model:
        roles.append(("subtitle_verify", "fake-flash"))
    settings = replace(
        deps.settings,
        model_identity=(*deps.settings.model_identity, *roles),
        synopsis=(
            SynopsisConfig(
                rewrite_rounds=2, min_sentences=5, drop_signal_ratio=0.3, max_attempts_per_input=2,
                call_retry_k=1, context_rows=2,
            )
            if config
            else None
        ),
    )
    stores = replace(deps.stores, synopsis=InMemorySynopsisStore() if store else None)
    return replace(deps, settings=settings, stores=stores), handles


def test_the_synopsis_stage_stands_after_mapping_validation_and_before_extract() -> None:
    from orchestration.dag import DAG
    from orchestration.nodes import TerminationCharacter

    order = topological_order()
    assert order.index(MAPPING_VALIDATE) < order.index(SUBTITLE_SYNOPSIS) < order.index(EXTRACT)
    assert DAG[EXTRACT].predecessors == (COLLECT, SUBTITLE_SYNOPSIS)
    assert DAG[SUBTITLE_SYNOPSIS].predecessors == (MAPPING_VALIDATE,)
    assert DAG[SUBTITLE_SYNOPSIS].character is TerminationCharacter.ISOLATE_PROCEED


def test_without_its_materials_the_synopsis_stage_is_a_placeholder_and_collect_keeps_blocking() -> None:
    from pipeline.subtitle.synopsis.node import InactiveSynopsisNode

    assembly, _ = _assembly()

    node = assembly.nodes[SUBTITLE_SYNOPSIS]
    assert isinstance(node, InactiveSynopsisNode)
    spec = make_spec(anime_id=E2E_ANIME)
    assert node.plan(spec, config_snapshot()) == []
    assert node.verdict(spec).isolation_denominator == 0
    assert assembly.nodes[COLLECT].base.settings.subtitle_synopsis_stage is False


@pytest.mark.parametrize(
    "missing",
    [{"store": False}, {"config": False}, {"verify_model": False}],
    ids=["store", "config", "model"],
)
def test_any_missing_synopsis_material_keeps_the_placeholder(missing) -> None:
    from pipeline.subtitle.synopsis.node import InactiveSynopsisNode

    deps, _ = _synopsis_deps(**missing)
    assembly = build_pipeline(deps)

    assert isinstance(assembly.nodes[SUBTITLE_SYNOPSIS], InactiveSynopsisNode)
    assert assembly.nodes[COLLECT].base.settings.subtitle_synopsis_stage is False


def test_with_its_materials_the_synopsis_node_is_assembled_and_lifts_the_collect_block() -> None:
    from pipeline.store_bridge import SynopsisNameSources
    from pipeline.subtitle.synopsis.node import SubtitleSynopsisNode

    deps, _ = _synopsis_deps()
    assembly = build_pipeline(deps)

    node = assembly.nodes[SUBTITLE_SYNOPSIS]
    assert isinstance(node, SubtitleSynopsisNode)
    assert node._store is deps.stores.synopsis
    assert node._plot_basis is deps.stores.collect
    assert isinstance(node._names, SynopsisNameSources) and node._names.safety is assembly.safety
    assert not hasattr(node, "_overview")  # TMDB 회차 개요는 AI 입력이 아니다(TMDB 약관) — 배선 자체가 없다
    assert assembly.nodes[COLLECT].base.settings.subtitle_synopsis_stage is True


def test_with_the_synopsis_stage_extract_isolates_only_episodes_without_a_synopsis() -> None:
    """단계가 서면 관문이 「활성 줄거리 없음」만 사유로 낸다(서지 않은 조립은 자막 원천 회차 전부)."""
    from pipeline.plot_source import SynopsisSourceGate

    deps, _ = _synopsis_deps()
    assembly = build_pipeline(deps)

    gate = assembly.nodes[EXTRACT].source_gate
    assert isinstance(gate, SynopsisSourceGate)
    assert gate.resolver.synopsis is deps.stores.synopsis


def test_every_plot_reader_is_assembled_with_the_plot_source_resolver() -> None:
    """위키 줄거리를 읽던 다섯 곳이 회차 원천 해석기를 거친다 — 하나라도 빠지면 그 축만 자막 원천 회차의
    줄거리를 못 보거나(이름이 원천 밖으로 걸린다) 예고문을 줄거리로 읽는다."""
    from pipeline.plot_source import PlotSourceResolver
    from pipeline.store_bridge import SourceProseRevealEvidence

    assembly, handles = _assembly()
    stores = handles["stores"]

    extract = assembly.nodes[EXTRACT]
    assert isinstance(extract.source, PlotSourceResolver) and extract.source.collect is stores.collect
    assert isinstance(assembly.process_repository.plot_source, PlotSourceResolver)
    assert isinstance(assembly.view_repository.plot_source, PlotSourceResolver)
    assert isinstance(assembly.nodes[SCORE]._axis.plot_source, PlotSourceResolver)
    readers = assembly.nodes[RECONCILE].evidence.sources
    prose = next(reader for reader in readers if isinstance(reader, SourceProseRevealEvidence))
    assert isinstance(prose.plot_source, PlotSourceResolver)


def test_score_node_is_assembled_with_the_synopsis_reader_for_the_hallucination_recheck() -> None:
    node = _assembly()[0].nodes[SCORE]
    assert node._synopsis is not None
    assert node._synopsis(E2E_ANIME, 1) is None  # 판정 행 없는 회차 = 위키 원천 — 재확인 없이 종전 그대로


def test_extract_node_is_assembled_with_the_plot_basis_source_gate() -> None:
    node = _assembly()[0].nodes[EXTRACT]
    assert isinstance(node.source_gate, PlotBasisSourceGate)


def test_subtitle_basis_episodes_are_isolated_at_extract_instead_of_reading_the_teaser() -> None:
    """자막 줄거리 단계가 선 뒤의 형태 — 줄거리가 없는 자막 원천 회차는 추출이 콜 없이 격리한다.

    이 시나리오는 격리율 임계를 1.0으로 둔다. 그래서 잡이 끝까지 가고, 내용 없는 경계 뷰가 만들어진다 —
    단계가 서기 전에 수집이 잡을 세우는 이유가 바로 이 반쪽 산출이다.
    """
    outcome, handles, sink = _run_subtitle_mode_pipeline(synopsis_stage=True)

    by_node = {trace.node: trace for trace in outcome.traces}
    assert by_node[EXTRACT].planned == 2
    isolation = [m.detail for m in sink.of_kind(MarkerKind.ISOLATION) if m.subject.startswith("extract:")]
    assert isolation == [ISOLATION_SUBTITLE_SYNOPSIS_UNAVAILABLE] * 2
    assert handles["stores"].delta.active_version(E2E_ANIME, 1, E2E_BLOCK) is None


# ── 안전 축 컨텍스트 계약(마커 #5 — 기지 HIGH 해소) ──────────────────
def test_safety_context_missing_axis_material_raises_instead_of_silent_skip() -> None:
    """union 장착 채점기는 컨텍스트 결손을 **명시 실패**로 끊는다(조용한 미평가 = 게이팅 회귀 방향)."""
    with pytest.raises(SafetyContextError):
        require_safety_context({"lines_count": 3})
    with pytest.raises(SafetyContextError):
        require_safety_context({"anime_id": 1})  # boundary_n 결손
    with pytest.raises(SafetyContextError):
        require_safety_context({"anime_id": True, "boundary_n": 2})  # bool은 회차가 아니다
    require_safety_context({"anime_id": 1, "boundary_n": 2})  # 완비 = 통과


def test_armed_scorer_rejects_enrich_call_without_safety_axis_context() -> None:
    """조립된 enrich 채점기가 안전 축 없는 호출을 통과시키지 않는다(무주입 no-op 해소 단정)."""
    assembly, _ = _assembly()
    scorer = assembly.nodes[ENRICH]._scorer
    assert scorer.armed
    with pytest.raises(SafetyContextError):
        scorer.score(
            layer="delta",
            mode="per_card",
            target={"key": "d1", "payload": {"content": "내용"}, "reveal": 1},
            context={"lines_count": 2},
        )


def test_enrich_node_supplies_safety_axis_context_to_scorer() -> None:
    """enrich 지휘가 컨텍스트에 작품·경계 회차를, target에 회차 스탬프를 싣는다(안전 축 재료 완비)."""
    recorded: list[tuple[dict, dict]] = []

    class _Recorder:
        armed = True

        def score(self, *, layer, mode, target, context):
            recorded.append((dict(target), dict(context)))
            require_safety_context(context)
            from pipeline.subtitle.ports import ScoringVerdict

            # 불합격 고정 — 이 테스트의 관심은 **채점 호출 인자**이지 promote 경로가 아니다.
            return ScoringVerdict(passed=False, confidence=0.9)

    _outcome, assembly, _handles, _sink = _run_pipeline()
    node = assembly.nodes[ENRICH]
    node._scorer = _Recorder()
    from tests.support.subtitle_support import node_context

    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2))
    ctx, _sink = node_context(spec, config_snapshot(ratios={"default": 1.0}))
    units = node.plan(spec, ctx.config)
    assert units  # coverage_gap 신호로 후보가 계획된다.
    node.run(units[0], ctx)
    target, context = recorded[0]
    assert context["anime_id"] == E2E_ANIME
    assert isinstance(context["boundary_n"], int)
    assert target["reveal"] == context["boundary_n"]


# ── mini E2E ─────────────────────────────────────────────────────────
def test_mini_e2e_runs_every_node_to_completion_through_the_runner() -> None:
    """조립 파이프라인이 러너 경유로 1작품 2회차를 완주한다(전 노드 실행·잡 succeeded)."""
    outcome, _assembly, _handles, _sink = _run_pipeline()
    assert outcome.final_status is JobStatus.SUCCEEDED, outcome.reason
    traced = [trace.node for trace in outcome.traces]
    assert traced == topological_order()
    assert all(trace.stage_status.value == "done" for trace in outcome.traces)
    # 각 노드가 단위를 실제로 계획·실행했다(빈 실행 아님).
    by_node = {trace.node: trace for trace in outcome.traces}
    for node_id in (COLLECT, EXTRACT, SUBTITLE_DERIVE, SCORE, PROCESS, MATERIALIZE):
        assert by_node[node_id].planned > 0, node_id
        assert by_node[node_id].ran > 0, node_id


def test_mini_e2e_persists_cross_slice_artifacts_in_dag_order() -> None:
    """완주 산출물 — 살균 청크·delta 버전·자막 사실·글로서리·이름정책·draft 뷰가 모두 남는다."""
    _outcome, assembly, handles, _sink = _run_pipeline()
    stores = handles["stores"]

    assert stores.collect.get_source_chunk(E2E_ANIME, 1) is not None
    assert stores.delta.active_version(E2E_ANIME, 1, E2E_BLOCK) is not None
    assert stores.subtitle.active_facts(E2E_ANIME, 1)
    assert stores.registry.get_entity(E2E_ENTITY) is not None
    assert stores.process.glossary_entries(E2E_ANIME)
    assert stores.process.name_policy_rows(E2E_ANIME)
    assert stores.process.embedded_source_ids(E2E_ANIME)

    view = assembly.view_repository.get_view(
        ViewKey(anime_id=E2E_ANIME, boundary_n=1, lang="en", block_type=E2E_BLOCK.value)
    )
    assert view is not None
    assert view.status == "draft"


def test_mini_e2e_view_payload_passes_fe_contract_without_isolation() -> None:
    """draft 뷰가 FE view 계약을 통과한다(격리 마커 0 — 프로젝션·gate 경로 정합)."""
    _outcome, assembly, _handles, _sink = _run_pipeline()
    view = assembly.view_repository.get_view(
        ViewKey(anime_id=E2E_ANIME, boundary_n=2, lang="en", block_type=E2E_BLOCK.value)
    )
    assert view is not None
    assert view.isolation_marker is None
    assert view.gate1_passed and view.gate2_passed
    payload_view = view.payload["view"]
    assert payload_view["epNum"] >= 1
    assert payload_view["synopsisText"]


def test_mini_e2e_enrich_reads_the_registry_reveal_before_the_policy_row_exists() -> None:
    """③″ 안전 축은 정책 행이 없는 참조를 **레지스트리 노출 회차**로 판정한다 — 심판이 실제로 돈다.

    보강은 이름 정책(process ④)보다 앞에 돌아 이번 잡이 민팅한 엔티티는 조회 시점에 정책 행이
    없다. 없음을 「미확정 = 불안전」으로 읽던 동안 그 참조를 실은 후보는 전부 첫 판정에서 멈춰
    심판을 한 번도 받지 못했다(실측 진격거 38~94: 대기 후보 90건, 지적 0). 정책의 레지스트리 행은
    레지스트리 값을 옮긴 것이라 폴백이 판정을 느슨하게 하지 않는다 — 등재되지 않은 id는 여전히
    미확정이다(아래 union 단정).
    """
    from pipeline.assembly import LiveNamePolicyUnion

    _outcome, _assembly, handles, _sink = _run_pipeline()
    stores = handles["stores"]
    candidates = stores.subtitle.candidates(E2E_ANIME)
    assert candidates
    assert all(c.harness_stop_reason != StopReason.ROUND0_UNSAFE.value for c in candidates)
    assert all(c.condition_harness for c in candidates)  # 심판이 돌아 통과했다.
    union = LiveNamePolicyUnion(stores.process, registry=stores.registry)
    ref = candidates[0].delta_payload["entity_refs"][0]
    assert union.reveal_episode(E2E_ANIME, ref) == 1
    assert union.reveal_episode(E2E_ANIME, f"{E2E_ANIME}:character:nobody") is None


def test_live_union_falls_back_to_the_registry_only_when_no_policy_row_exists() -> None:
    """정책 행이 있으면 행이 이긴다(sentinel 포함) — 폴백은 행 부재에만 연다."""
    from pipeline.assembly import LiveNamePolicyUnion
    from pipeline.extract.vocab import EntityKind
    from pipeline.extract.vocab import Lane as LaneEnum
    from pipeline.process.models import NamePolicyRow, NameSource
    from pipeline.store_bridge import ProcessTables
    from registry.entity import EntityRecord
    from registry.store import InMemoryRegistryStore

    from tests.support.extract_builders import entity_name

    registry = InMemoryRegistryStore()
    tables = ProcessTables()
    for slug, reveal in (("fresh", 7), ("masked", 3)):
        entity_id = f"{E2E_ANIME}:character:{slug}"
        registry.upsert_entity(
            EntityRecord(
                entity_id=entity_id,
                kind=EntityKind.CHARACTER,
                anime_id=E2E_ANIME,
                origin_lane=LaneEnum.CANON,
            )
        )
        registry.upsert_name(entity_name(entity_id, slug.title(), reveal))
    registry.upsert_name(entity_name(f"{E2E_ANIME}:character:fresh", "Fresh Alias", 12))
    tables.write_name_policy(
        NamePolicyRow(
            anime_id=E2E_ANIME,
            name_key=f"{E2E_ANIME}:character:masked",
            surface="Masked",
            reveal_start=None,  # sentinel — 어드민이 전 회차 마스킹으로 둔 행
            source=NameSource.REGISTRY,
        )
    )
    union = LiveNamePolicyUnion(tables, registry=registry)
    # 이름이 여럿이면 가장 늦은 이름 — 정책 행이 생기기 전 한 잡 동안 판정이 느슨해지지 않게.
    assert union.reveal_episode(E2E_ANIME, f"{E2E_ANIME}:character:fresh") == 12
    assert union.reveal_episode(E2E_ANIME, f"{E2E_ANIME}:character:masked") is None  # 행이 이긴다
    assert union.reveal_episode(E2E_ANIME, f"{E2E_ANIME}:character:ghost") is None
    # 레지스트리 미주입이면 종전 동작(행 부재 = 미확정).
    assert LiveNamePolicyUnion(tables).reveal_episode(E2E_ANIME, f"{E2E_ANIME}:character:fresh") is None


# ── 마커 #8: enriched delta append 멱등·병합 ─────────────────────────
_OTHER_ENTITY = f"{E2E_ANIME}:ability:domain-expansion"
# 죽은 잡이 남긴 승격 delta id의 본문 해시 자리 — 소화기 백스톱은 후보 레코드의 id를 **그대로** 장부에
# 옮기므로(재계산 없음) 이 값은 불투명하다. 실 본문에서 뜬 해시가 아니라는 뜻이 이름에 드러나게 둔다.
_DEAD_JOB_BODY_HASH = "dead-job-body"


def _register_uncovered_entity(handles: dict) -> str:
    """그 (회차×블록) 체인에 아직 사실이 없는 기존 엔티티(= 정상 coverage-gap 보강 대상)."""
    from pipeline.extract.vocab import EntityKind
    from pipeline.extract.vocab import Lane as LaneEnum
    from registry.entity import EntityRecord

    handles["stores"].registry.upsert_entity(
        EntityRecord(
            entity_id=_OTHER_ENTITY,
            kind=EntityKind.ABILITY,
            anime_id=E2E_ANIME,
            origin_lane=LaneEnum.CANON,
            origin_filler_arc_id=None,
            isolated=False,
        )
    )
    return _OTHER_ENTITY


def test_enriched_append_is_idempotent_and_merges_active_facts() -> None:
    """dedup_key 재append = 기존 delta_id(멱등) + 활성 버전 facts 병합(포인터 전환 안전)."""
    _outcome, assembly, handles, _sink = _run_pipeline()
    port = assembly.delta_port
    entity = _register_uncovered_entity(handles)
    before = handles["stores"].delta.active_version(E2E_ANIME, 1, E2E_BLOCK)
    assert before is not None

    payload = {
        "block_type": E2E_BLOCK.value,
        "entity_refs": [entity],
        # 블록 필드 어휘(FE view core) — 스냅샷 키만 담으면 뷰가 schema_reject로 격리된다.
        "summaryBase": [{"title": "영역 전개", "description": "보강된 사실."}],
    }
    first = port.append_enriched_delta(E2E_ANIME, payload, "enriched-manual", 1, dedup_key="cand-1")
    second = port.append_enriched_delta(E2E_ANIME, payload, "enriched-manual", 1, dedup_key="cand-1")

    after = handles["stores"].delta.active_version(E2E_ANIME, 1, E2E_BLOCK)
    assert after is not None
    # id는 승격이 만든 **그 버전**의 본문 해시를 성분으로 갖는다(보강분이 붙은 새 본문 = 새 키).
    assert first == second == delta_id_for(E2E_ANIME, 1, E2E_BLOCK.value, entity, after.body_hash)
    assert after.body_hash != before.body_hash
    assert after.version == before.version + 1  # 새 버전 append(과거 불변)
    assert after.provenance == "enriched-manual"
    assert len(after.facts) == len(before.facts) + 1  # 추출 사실 소실 0(병합)
    # fold가 보강분·추출분을 **둘 다** 본다(키가 다르므로 키별 최신 접기에서 소실 0).
    # 추출분 키는 주제 키(회차 요약은 비인물 블록), 보강분 키는 참조 엔티티 키다.
    folded = {d.fold_key for d in assembly.view_repository.active_deltas(E2E_ANIME, E2E_BLOCK.value)}
    assert {entity, E2E_FOLD_KEY} <= folded


def test_enriched_append_strips_fact_refs_from_the_delta_payload() -> None:
    """스냅샷 키(fact_refs 포함)는 delta payload로 새지 않는다 — 상수 누락 방어의 잠금.

    `fact_refs`가 `_CANDIDATE_ENVELOPE`에서 빠지면 참조 목록이 블록 delta 본문으로 적재돼 FE 뷰
    계약(additionalProperties:false)에서 그 회차 이상 전 뷰가 schema_reject 격리된다 — enrich의
    스냅샷 조립과 이 상수는 반드시 함께 움직인다.
    """
    _outcome, assembly, handles, _sink = _run_pipeline()
    entity = _register_uncovered_entity(handles)
    payload = {
        "block_type": E2E_BLOCK.value,
        "content": "보강 본문",
        "entity_refs": [entity],
        "fact_refs": ["1:seed:1"],  # 참조 사실 안정 키(감사 기록 — 후보 행 소관)
        "summaryBase": [{"title": "보강", "description": "사실."}],
    }
    assembly.delta_port.append_enriched_delta(
        E2E_ANIME, payload, "enriched-manual", 1, dedup_key="strip-1"
    )

    after = handles["stores"].delta.active_version(E2E_ANIME, 1, E2E_BLOCK)
    appended = next(f for f in after.facts if f.fold_key == entity)
    assert "fact_refs" not in appended.payload  # 스냅샷 키는 전량 벗겨진다
    assert set(appended.payload) == {"summaryBase"}  # 블록 필드 어휘만 delta로 간다


def test_enriched_append_colliding_with_existing_fold_key_fails_loud() -> None:
    """이미 다뤄진 엔티티에 대한 보강은 조용히 접히지 않고 명시 실패한다(fold 키별 최신 = 소실).

    `_latest_per_key`가 fold_key당 하나만 남기므로, 같은 키 사실이 한 버전에 둘이면 뷰에서 한 쪽이
    사라진다(어느 쪽이든 데이터 소실). 병합 규칙은 어느 문면에도 없다 — 설계 필요.
    """
    _outcome, assembly, _handles, _sink = _run_pipeline()
    payload = {
        "block_type": E2E_BLOCK.value,
        "entity_refs": [E2E_ENTITY],
        "summaryBase": [{"title": "중복 키", "description": "보강."}],
    }
    # 같은 엔티티 키의 첫 보강은 통과한다(그 체인에 아직 그 키가 없다).
    assembly.delta_port.append_enriched_delta(
        E2E_ANIME, payload, "enriched-manual", 1, dedup_key="cand-first"
    )
    with pytest.raises(FoldKeyCollision):
        assembly.delta_port.append_enriched_delta(
            E2E_ANIME, payload, "enriched-manual", 1, dedup_key="cand-collide"
        )


def test_enriched_append_without_registry_reference_fails_loud() -> None:
    """레지스트리 경유 키가 없으면 임의 민팅하지 않고 명시 실패한다(설계 필요 지점)."""
    _outcome, assembly, _handles, _sink = _run_pipeline()
    with pytest.raises(FoldKeyUnresolved):
        assembly.delta_port.append_enriched_delta(
            E2E_ANIME,
            {"block_type": E2E_BLOCK.value, "summaryBase": [{"title": "x", "description": "y"}]},
            "enriched-auto",
            1,
        )


# ── 마커 #10: digest → discriminate 글루 ─────────────────────────────
def test_policy_change_promotes_rematerialize_candidates_into_plan() -> None:
    """렌더 입력(글로서리 KO 표기) 교정이 판별을 거쳐 번역(translate) 단위로 승격된다.

    EN-first에서 KO 표기는 번역 뷰만의 입력이다 — 원어 확정 노드의 계획은 움직이지 않고,
    translate 노드의 자체 스윕(원천 지문 + 언어 상류 해시 비교)이 그 뷰를 잡는다.
    """
    _outcome, assembly, handles, _sink = _run_pipeline()
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())
    config = config_snapshot(ratios={"default": 1.0})

    assert assembly.nodes[MATERIALIZE].plan(spec, config) == []  # 트리거 0 = 후보 0
    assert assembly.nodes[TRANSLATE].plan(spec, config) == []  # 스윕도 무변경 = 0

    entry = handles["stores"].process.glossary_entries(E2E_ANIME)[0]
    handles["stores"].process.update_glossary_display_ko(
        E2E_ANIME, entry.entity_id, "ko", "교정된 표기"
    )
    assert assembly.nodes[MATERIALIZE].plan(spec, config) == []  # 원어 뷰는 KO 표기를 안 쓴다
    units = assembly.nodes[TRANSLATE].plan(spec, config)
    assert units  # 입력 해시 변경 번역 뷰가 승격
    assert all(unit.node == TRANSLATE for unit in units)
def test_rematerialize_units_are_counted_in_verdict_isolation_denominator() -> None:
    """verdict 분모 = 자기 계획 뷰 수 — 부분 재물질화 단위가 분모에서 빠지지 않는다.

    러너 순서(plan → 전 단위 run → verdict)를 그대로 태운다: 재물질화 후보는 **실행되면 저장 입력
    해시가 재계산 해시와 같아져 판별에서 빠지므로**, verdict가 분모를 재판별하면 신규 회차 0 잡
    (분모 전량이 재물질화 단위)에서 격리율이 0으로 붕괴한다. EN-first에서 이 스윕 노드는 번역이다.
    """
    _outcome, assembly, handles, _sink = _run_pipeline()
    node = assembly.nodes[TRANSLATE]
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())
    config = config_snapshot(ratios={"default": 1.0})

    assert node.verdict(spec).isolation_denominator == 0  # 트리거 0 = 계획 0

    entry = handles["stores"].process.glossary_entries(E2E_ANIME)[0]
    handles["stores"].process.update_glossary_display_ko(
        E2E_ANIME, entry.entity_id, "ko", "교정된 표기"
    )
    units = node.plan(spec, config)
    assert units  # 재물질화 단위가 계획에 올라온 상태

    ctx = NodeContext(
        job=spec, config=config, observer=RunObserver.for_job(spec.job_id, CollectingAlertSink())
    )
    for unit in units:
        node.run(unit, ctx)

    assert node.planned_keys(spec) == []  # 실행으로 판별에서 빠짐 — 재판별하면 분모 0
    verdict = node.verdict(spec)
    assert verdict.isolation_denominator == len(units)  # 계획 시점 집합이 분모

    # 계획 뷰가 전부 격리되면 격리율 1.0 — 분모가 살아 있어야 러너 전환 임계에 걸린다.
    for unit in units:
        key = ViewKey(**unit.coords)
        stored = assembly.view_repository.get_view(key)
        assembly.view_repository.write_view(replace(stored, isolation_marker="schema_reject"))
    assert node.verdict(spec).isolation_ratio == 1.0
def test_missing_snapshot_sweep_stays_inside_the_jobs_anime() -> None:
    """: 전환 자가치유 스윕(스냅샷 없는 원어 판)은 이 잡의 작품 안에서만 돈다.

    작품 대조 없이 돌면 작품 A의 첫 잡이 작품 B의 활성 판을 자기 계획·승계 판정으로 끌어온다 —
    요청 구간 계약 위반이자 사람 미검토분 게시 경로다(적대 검증에서 잡힌 결함의 회귀 그물).
    """
    from pipeline.materialize.models import MaterializedView

    _outcome, assembly, _handles, _sink = _run_pipeline()
    assembly.view_repository.write_view(
        MaterializedView(
            key=ViewKey(anime_id=999, boundary_n=1, lang="en", block_type=E2E_BLOCK.value),
            status="draft",
            input_hash="legacy",  # 스냅샷 없는 구판(전환 직후 상태)
        )
    )
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())
    keys = assembly.nodes[MATERIALIZE].planned_keys(spec)
    assert all(key.anime_id == E2E_ANIME for key in keys)


def test_unchanged_render_inputs_discriminate_to_zero_candidates() -> None:
    """sweep을 걸어도 입력 해시 불변 뷰는 재생성 대상이 아니다(②단계 무LLM 판별)."""
    _outcome, assembly, _handles, _sink = _run_pipeline()
    node = assembly.nodes[MATERIALIZE]
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())
    assembly.ledger.request_full_sweep("probe")
    regenerate = node.discriminated(spec)
    stored_keys = set(assembly.view_repository.view_markers())
    for candidate in regenerate:
        marker = (
            candidate.key.anime_id,
            candidate.key.boundary_n,
            candidate.key.lang,
            candidate.key.block_type,
        )
        assert marker not in stored_keys  # 이미 산출된 뷰는 해시 불변 → 스킵


def test_stale_view_is_not_treated_as_existing_output() -> None:
    """입력 해시가 바뀐 뷰는 '산출물 존재'가 아니다 — 러너 2단 검증이 스킵하면 교정이 영영 못 닿는다.

    적대 검토 confirmed 회귀: `exists`가 뷰 행 존재만 보면 재물질화 후보로 판별된 뷰가 러너에서
    스킵돼 마커 #10이 무효화된다(스테일 영구화 · 이름/정책 교정 미반영).
    """
    _outcome, assembly, handles, _sink = _run_pipeline()
    node = assembly.nodes[MATERIALIZE]
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2))
    config = config_snapshot(ratios={"default": 1.0})

    units = node.plan(spec, config)
    assert units and all(node.exists(unit) for unit in units)  # 무변경 = 전량 스킵(재개 멱등)

    # 이름 노출 정책 교정(reveal 하향) — 언어 무관 렌더 입력이라 전 뷰가 스테일이어야 한다(게이팅 회귀 금지
    # 축).
    tables = handles["stores"].process
    row = tables.name_policy_rows(E2E_ANIME)[0]
    tables.write_name_policy(replace(row, reveal_start=None))  # sentinel = 전 회차 마스킹
    node.plan(spec, config)  # 다음 잡 — 잡 정책 스냅숏은 계획 때 읽는다
    assert not any(node.exists(unit) for unit in units)


def test_glossary_correction_restages_only_localized_views() -> None:
    """KO 표기 교정은 번역(ko) 뷰만 스테일로 만든다 — 원어 뷰는 그 값을 렌더에 쓰지 않는다(언어 격리).

    EN-first에서 언어 축은 노드로 갈린다: 원어 확정(materialize)은 en만, 번역(translate)은 ko만
    계획한다. 교정 후 스테일 판정도 각 노드의 exists가 자기 축에서 낸다.
    """
    _outcome, assembly, handles, _sink = _run_pipeline()
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2))
    config = config_snapshot(ratios={"default": 1.0})
    en_units = assembly.nodes[MATERIALIZE].plan(spec, config)

    entry = handles["stores"].process.glossary_entries(E2E_ANIME)[0]
    handles["stores"].process.update_glossary_display_ko(
        E2E_ANIME, entry.entity_id, "ko", "교정된 표기"
    )
    stale_en = [u for u in en_units if not assembly.nodes[MATERIALIZE].exists(u)]
    assert stale_en == []  # 원어 뷰는 KO 표기를 렌더에 쓰지 않는다
    # 번역 노드는 계획 자체가 스테일 스윕이다 — 교정 후 계획에 번역 뷰가 올라온다.
    ko_units = assembly.nodes[TRANSLATE].plan(spec, config)
    assert ko_units != []  # 번역 뷰만 스테일 — 교정이 재번역 없이 gate② 교체로 도달한다
    assert all(unit.coords["lang"] != "en" for unit in ko_units)


def test_glossary_correction_routes_the_superseded_spelling_into_gate2_replacement() -> None:
    """표기 교정 반영 권위 = **gate② 결정적 교체**다(재번역·캐시 무효화 아님).

    교정 전에 렌더된 한국어 표기는 EN 원어가 아니라 gate②의 `surface_en → display_ko` 규칙에 안
    걸린다. 그 상태로 두면 교정이 렌더에 닿는 유일한 경로가 "번역 모델이 주입된 용어를 따랐는가"가
    되어 등재 표기의 권위가 LLM으로 넘어간다. 폐용 표기를 같은 채널에 실어 결정적 교체로 만든다.
    """
    _outcome, assembly, handles, _sink = _run_pipeline()
    tables = handles["stores"].process
    entry = next(e for e in tables.glossary_entries(E2E_ANIME) if e.display_ko)
    old_display = entry.display_ko

    tables.update_glossary_display_ko(E2E_ANIME, entry.entity_id, "ko", "교정된 표기")

    ko_rows = assembly.view_repository.glossary(E2E_ANIME, "ko")
    # 폐용 표기가 ko 채널에만 실린다(EN 뷰 본문 오염 금지 — 같은 파일의 언어 격리 단정과 짝).
    assert any(r.surface_en == old_display and r.display_ko == "교정된 표기" for r in ko_rows)
    assert all(r.surface_en != old_display for r in assembly.view_repository.glossary(E2E_ANIME, "en"))

    # 이미 번역된 프로즈(옛 표기 포함)에 gate②만 걸어도 등재 표기로 교체된다 — LLM 호출 0.
    before = len(handles["llm"].calls)
    result = apply_gate2(
        {"body": f"{old_display}에 등장한다."}, masked_surfaces=(), glossary_rows=ko_rows
    )
    assert result.payload["body"] == "교정된 표기에 등장한다."
    assert old_display in result.consistency_fixed
    assert len(handles["llm"].calls) == before  # 재번역 경로 없음(반영 권위는 gate②)


def test_repeated_corrections_keep_every_superseded_spelling_replaceable() -> None:
    """A→B→C 교정에서 A 표기가 실린 오래된 뷰도 교정된다 — 폐용 목록은 누적이다."""
    _outcome, assembly, handles, _sink = _run_pipeline()
    tables = handles["stores"].process
    entry = next(e for e in tables.glossary_entries(E2E_ANIME) if e.display_ko)
    first = entry.display_ko

    tables.update_glossary_display_ko(E2E_ANIME, entry.entity_id, "ko", "2차 표기")
    tables.update_glossary_display_ko(E2E_ANIME, entry.entity_id, "ko", "3차 표기")

    ko_rows = assembly.view_repository.glossary(E2E_ANIME, "ko")
    replaced = apply_gate2(
        {"body": f"{first} 그리고 2차 표기"}, masked_surfaces=(), glossary_rows=ko_rows
    )
    assert replaced.payload["body"] == "3차 표기 그리고 3차 표기"


def test_english_view_glossary_rows_carry_no_korean_display() -> None:
    """EN 뷰 글로서리 행에 KO 표기를 싣지 않는다 — gate② 표기 교체가 영문 본문을 오염시킨다.

    적대 검토 confirmed 회귀: lang을 스탬프로만 쓰면 `apply_gate2`의 등재 표기 일관성 교체와
    localize 강제 주입이 EN 뷰에서도 발동해 영문 본문이 한국어로 치환된다.
    """
    _outcome, assembly, _handles, _sink = _run_pipeline()
    en_rows = assembly.view_repository.glossary(E2E_ANIME, "en")
    ko_rows = assembly.view_repository.glossary(E2E_ANIME, "ko")
    assert en_rows and ko_rows
    assert all(row.display_ko is None for row in en_rows)
    assert any(row.display_ko for row in ko_rows)
    # 게시 본문에도 KO 표기가 새지 않는다.
    view = assembly.view_repository.get_view(
        ViewKey(anime_id=E2E_ANIME, boundary_n=2, lang="en", block_type=E2E_BLOCK.value)
    )
    ko_display = next(row.display_ko for row in ko_rows if row.display_ko)
    assert ko_display not in str(view.payload)


# ── ① enrich_promote 소화의 비차단 계약(A-2 검증 확정 HIGH) ───────────
def _promote_command(candidate_id) -> tuple:
    from orchestration.store import ReviewCommand

    command_id = uuid.uuid4()
    return command_id, ReviewCommand(
        command_id=command_id,
        anime_id=E2E_ANIME,
        command_type="enrich_promote",
        target_key={"candidate_id": str(candidate_id)},
    )


def _digest_only_incremental_job(assembly, store, clock) -> tuple:
    """신규 회차 0 증분 잡(케이스 18) 1회 실행 — 반환 (RunOutcome, sink, spec)."""
    from orchestration.job import JobSpec, JobType

    spec = JobSpec(
        job_id=uuid.uuid4(),
        job_type=JobType.INCREMENTAL,
        anime_id=E2E_ANIME,
        episode_range=EpisodeRange.empty(),
        command_scope=None,
    )
    place_running_job(store, spec, clock)
    sink = CollectingAlertSink()
    outcome = DagRunner(
        store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock
    ).run(
        spec,
        config_snapshot(ratios={"default": 1.0}),
        RunObserver.for_job(spec.job_id, sink),
    )
    return outcome, sink, spec


def _pending_promote_scenario() -> tuple:
    """온보딩 1회 완주 후 그 후보에 대한 `enrich_promote` 명령을 큐에 넣는다.

    반환 (assembly, handles, store, clock, candidate, command_id).
    """
    assembly, handles = _assembly()
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2))
    place_running_job(store, spec, clock)
    DagRunner(store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock).run(
        spec,
        config_snapshot(ratios={"default": 1.0}),
        RunObserver.for_job(spec.job_id, CollectingAlertSink()),
    )
    candidate = handles["stores"].subtitle.candidates(E2E_ANIME)[0]
    command_id, command = _promote_command(candidate.candidate_id)
    store.put_command(command)
    return assembly, handles, store, clock, candidate, command_id


def test_enrich_promote_digest_failure_stays_nonblocking_for_the_job() -> None:
    """소화기가 설계 공백에서 명시 실패해도 **그 명령만** 미소화 잔존한다(비차단).

    적대 검토 confirmed 회귀: 실 생산자(`EnrichNode`)의 후보 payload는 항상 스냅샷 키뿐
    (`block_type`·`content`·`entity_refs`·`fact_refs`)이라 `append_enriched_delta`가
    `EnrichedPayloadShapeUnmapped`를 던진다. 그 예외가 러너 밖으로 관통하면 잡이 `running`에
    고착하고(failure_reason None·마커 0), 작품당 활성 잡 1 부분 유니크 때문에 stale-heal 창까지
    후속 잡이 전부 거부된다.
    """
    assembly, _handles, store, clock, candidate, command_id = _pending_promote_scenario()
    # 생산자가 실제로 내는 형태 — 스냅샷 4키뿐(수기 payload가 아니다).
    assert set(candidate.delta_payload) == {"block_type", "content", "entity_refs", "fact_refs"}

    outcome, sink, spec2 = _digest_only_incremental_job(assembly, store, clock)

    assert outcome.final_status is JobStatus.SUCCEEDED  # 잡 계속 진행(비차단)
    assert store.get_job(spec2.job_id).status is JobStatus.SUCCEEDED  # running 고착 아님
    assert len(sink.of_kind(MarkerKind.COMMAND_DIGEST_FAILED)) == 1  # 관측 마커 1
    unfulfilled = [c.command_id for c in store.unfulfilled_commands(E2E_ANIME)]
    assert unfulfilled == [command_id]  # 미소화 잔존(다음 증분 잡 재시도)
    assert command_id not in [uuid.UUID(c) for c in outcome.digested_commands]


def test_enrich_promote_digest_failure_names_the_design_gap_in_a_marker() -> None:
    """비차단 환산이 사유를 지우지 않는다 — 어느 설계 공백에 걸렸는지(예외 종류)를 남긴다(조용한 성공
    금지)."""
    assembly, _handles, store, clock, _candidate, _command_id = _pending_promote_scenario()

    _outcome, sink, _spec2 = _digest_only_incremental_job(assembly, store, clock)

    details = [m.detail for m in sink.of_kind(MarkerKind.ISOLATION)]
    assert any("EnrichedPayloadShapeUnmapped" in d and "enrich_promote" in d for d in details)


def test_enrich_promote_failure_leaves_candidate_retryable() -> None:
    """실패한 promote는 후보를 pending_human으로 남긴다(다음 잡 재시도 — 상태 소실 0)."""
    assembly, handles, store, clock, candidate, _command_id = _pending_promote_scenario()

    _digest_only_incremental_job(assembly, store, clock)

    after = handles["stores"].subtitle.get_candidate(candidate.candidate_id)
    assert after.state == CandidateState.PENDING_HUMAN.value
    assert not after.promoted_delta_id


# ── ① (c) 자동 promote ↔ 수기 promote 장부 대칭 ───────────────────────
def test_enrich_node_and_promote_digester_share_the_ledger_backed_delta_port() -> None:
    """자동 promote가 맨 포트로 장부를 우회하지 않는다 — 두 promote 경로가 같은 표면을 쓴다.

    적대 검토 confirmed: 소화기 쪽만 장부에 이으면 `EnrichNode._auto_promote`가 삽입한 delta가
    재물질화 판별 입력에 안 잡혀, 그 회차 이상 뷰가 옛 delta로 남는다(현재는 payload 전량 거부로
    잠복이나 스냅샷→블록 어휘 변환이 확정되면 살아난다).
    """
    assembly, _handles = _assembly()
    assert assembly.nodes[ENRICH]._delta_port is assembly.delta_port
    assert assembly.delta_port.ledger is assembly.ledger


def test_enriched_delta_append_records_a_rematerialize_trigger() -> None:
    """포트를 통과한 보강 delta append는 **append된 값 그대로** 장부에 트리거로 남는다."""
    _outcome, assembly, handles, _sink = _run_pipeline()
    entity = _register_uncovered_entity(handles)
    assembly.ledger.clear()
    delta_id = assembly.delta_port.append_enriched_delta(
        E2E_ANIME,
        {
            "block_type": E2E_BLOCK.value,
            "entity_refs": [entity],
            "summaryBase": [{"title": "보강", "description": "자동 promote 경로."}],
        },
        "enriched-auto",
        2,
        dedup_key="auto-1",
    )
    assert [(c.delta_id, c.block, c.source_episode) for c in assembly.ledger.changed] == [
        (delta_id, E2E_BLOCK.value, 2)
    ]


def test_enriched_delta_trigger_block_matches_the_stored_block() -> None:
    """트리거 블록은 **적재 블록과 같은 정규화**를 쓴다 — 갈라지면 재물질화가 조용히 0이 된다.

    후보 뷰 키의 `block_type`이 실제 뷰 키와 어긋나면 `discriminate`가 저장 해시를 못 찾아 전량
    '재생성'으로 보이거나(허위 뷰 생성) 실제 스테일 뷰를 못 집는다 — 어느 쪽도 무증상이다.
    """
    _outcome, assembly, handles, _sink = _run_pipeline()
    entity = _register_uncovered_entity(handles)
    assembly.ledger.clear()
    assembly.delta_port.append_enriched_delta(
        E2E_ANIME,
        {
            # LLM 선언값에 공백이 섞인 형태 — `_resolve_block`은 strip 후 수용한다.
            "block_type": f"  {E2E_BLOCK.value} ",
            "entity_refs": [entity],
            "summaryBase": [{"title": "보강", "description": "공백 포함 선언."}],
        },
        "enriched-manual",
        2,
        dedup_key="whitespace-1",
    )
    stored_blocks = {key[3] for key in assembly.view_repository.view_markers()}
    assert {c.block for c in assembly.ledger.changed} <= stored_blocks


def test_redelivered_promote_command_still_records_a_rematerialize_trigger() -> None:
    """append를 건너뛴 소화 성공(재전달 no-op)도 승격 delta를 장부에 남긴다.

    적대 검토 confirmed 회귀: at-least-once 소화의 "append-후·마킹-전 크래시" 창에서 명령이 재전달되면
    소화기는 상태 가드 no-op으로 True를 돌려준다(포트 미경유). 트리거 기록이 포트 표면에만 있으면
    그 잡은 트리거 0으로 끝나고 명령은 fulfilled로 소멸해, 삽입된 delta가 그 구간 뷰에 영영 반영되지
    않는다(재시도 근거까지 소멸).
    """
    assembly, handles, store, clock, candidate, _command_id = _pending_promote_scenario()
    # 잡 A가 append·상태 전이까지 마치고 마킹 전에 죽은 상태를 재현.
    promoted_id = delta_id_for(
        E2E_ANIME, candidate.episode_ordinal, candidate.block_type, "prev", _DEAD_JOB_BODY_HASH
    )
    candidate.state = CandidateState.MANUAL_PROMOTED.value
    candidate.promoted_delta_id = promoted_id
    handles["stores"].subtitle.update_candidate(candidate)
    assembly.ledger.clear()

    outcome, _sink, _spec2 = _digest_only_incremental_job(assembly, store, clock)

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert [c.delta_id for c in assembly.ledger.changed] == [promoted_id]


def test_promote_trigger_recorded_once_when_port_and_digester_both_see_it() -> None:
    """포트와 소화기 백스톱이 같은 승격을 둘 다 봐도 트리거는 하나다(후보 부풀림 0)."""
    _outcome, assembly, handles, _sink = _run_pipeline()
    entity = _register_uncovered_entity(handles)
    assembly.ledger.clear()
    payload = {
        "block_type": E2E_BLOCK.value,
        "entity_refs": [entity],
        "summaryBase": [{"title": "보강", "description": "중복 기록 방지."}],
    }
    assembly.delta_port.append_enriched_delta(E2E_ANIME, payload, "enriched-manual", 1, dedup_key="dup")
    assembly.delta_port.append_enriched_delta(E2E_ANIME, payload, "enriched-manual", 1, dedup_key="dup")
    assert len(assembly.ledger.changed) == 1


def _redeliver_promoted(candidate, handles, *, snapshot_block: str, payload_block: str) -> str:
    """잡 A가 append·상태 전이까지 마치고 마킹 전에 죽은 상태(재전달 no-op 경로)를 만든다.

    `snapshot_block` = 후보 레코드 스냅샷(`block_type`), `payload_block` = 실제 적재에 쓰인
    `delta_payload["block_type"]`. 둘이 갈리는 것이 수리 라운드(`_restructure`) 이후의 실제 형태다 —
    그 함수는 payload만 다시 쓰고 레코드 필드는 옛 값으로 남긴다.
    """
    promoted_id = delta_id_for(
        E2E_ANIME, candidate.episode_ordinal, payload_block.strip(), "prev", _DEAD_JOB_BODY_HASH
    )
    candidate.state = CandidateState.MANUAL_PROMOTED.value
    candidate.promoted_delta_id = promoted_id
    candidate.block_type = snapshot_block
    candidate.delta_payload = dict(candidate.delta_payload, block_type=payload_block)
    handles["stores"].subtitle.update_candidate(candidate)
    return promoted_id


def test_redelivered_promote_with_untrimmed_candidate_block_keeps_the_next_plan_alive() -> None:
    """백스톱 트리거도 **적재·포트와 같은 정규화**를 쓴다 — 미정규화 값은 러너를 관통해 죽인다.

    장부 블록은 ① 후보 산술이 그대로 뷰 키(`ViewKey.block_type`)로 옮기고 ②가
    `prefix_input_hash` → `BLOCK_POLICIES[block]`으로 소비한다. 끝공백이 섞인 후보 스냅샷 값이 한 번
    들어가면 다음 `plan`이 KeyError로 죽는데, 러너의 `plan` 호출은 try 밖이라 예외가 관통해 잡이
    `running`에 고착한다(failure_reason None·마커 0) — 명령은 이미 fulfilled라 재시도 근거도 없다.
    """
    assembly, handles, store, clock, candidate, _command_id = _pending_promote_scenario()
    untrimmed = f"{E2E_BLOCK.value} "
    promoted_id = _redeliver_promoted(
        candidate, handles, snapshot_block=untrimmed, payload_block=untrimmed
    )
    assembly.ledger.clear()

    outcome, _sink, spec2 = _digest_only_incremental_job(assembly, store, clock)

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert store.get_job(spec2.job_id).status is JobStatus.SUCCEEDED  # running 고착 아님
    assert [(c.delta_id, c.block) for c in assembly.ledger.changed] == [(promoted_id, E2E_BLOCK.value)]
    # 장부가 실제로 ①후보 산술 경로(sweep 아님)로 다음 판별을 통과한다.
    assembly.ledger.full_sweep_reasons.clear()
    assembly.nodes[MATERIALIZE].plan(
        make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty()),
        config_snapshot(ratios={"default": 1.0}),
    )


def test_redelivered_promote_trigger_uses_the_payload_block_not_the_candidate_snapshot() -> None:
    """수리 라운드로 갈린 후보에서는 **payload 블록**이 트리거다 — 스냅샷은 스테일이다.

    `_restructure`는 `delta_payload['block_type']`만 다시 쓰고 `candidate.block_type`은 옛 값
    그대로 남긴다. 백스톱이 스냅샷을 쓰면 실 승격 블록의 트리거가 0이 되고(옛 블록 뷰만 후보로 오른다),
    삽입된 delta가 그 회차 이상 뷰에 영영 반영되지 않는다 — "재물질화 조용히 0"이 그대로 발생한다.
    """
    assembly, handles, store, clock, candidate, _command_id = _pending_promote_scenario()
    stale = Block.CHARACTER_GRAPH.value
    assert stale != E2E_BLOCK.value
    promoted_id = _redeliver_promoted(
        candidate, handles, snapshot_block=stale, payload_block=E2E_BLOCK.value
    )
    assembly.ledger.clear()

    outcome, _sink, _spec2 = _digest_only_incremental_job(assembly, store, clock)

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert [(c.delta_id, c.block) for c in assembly.ledger.changed] == [(promoted_id, E2E_BLOCK.value)]


def test_out_of_vocabulary_trigger_block_is_rejected_without_penetrating_the_runner() -> None:
    """어휘 밖 블록은 **장부 기록 시점**에 끊고, 소화기 표면에서 비차단(False+마커)으로 환산한다.

    정규화만으로는 오타·미지 슬러그를 막지 못한다 — 장부에 들어가는 순간 다음 잡 `plan`이
    `BLOCK_POLICIES[block]` KeyError로 러너를 관통한다. 장부 표면에서 명시 실패로 끊되 비차단
    계약(그 명령만 미소화 잔존 + 관측 마커)은 `nonblocking_digester`가 유지한다.
    """
    assembly, handles, store, clock, candidate, command_id = _pending_promote_scenario()
    typo = "episode-summry"
    _redeliver_promoted(candidate, handles, snapshot_block=typo, payload_block=typo)
    assembly.ledger.clear()

    outcome, sink, spec2 = _digest_only_incremental_job(assembly, store, clock)

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert store.get_job(spec2.job_id).status is JobStatus.SUCCEEDED  # running 고착 아님
    assert not assembly.ledger.changed  # 오염 트리거 0(러너 관통 0)
    assert [c.command_id for c in store.unfulfilled_commands(E2E_ANIME)] == [command_id]
    details = [m.detail for m in sink.of_kind(MarkerKind.ISOLATION)]
    assert any("RematerializeTriggerRejected" in d and "enrich_promote" in d for d in details)


def test_resolved_range_skips_boundaries_missing_from_the_episode_axis() -> None:
    """단위 = 구간 껍질이 아니라 **회차 축과의 교집합** — 결번 경계의 허위 뷰를 만들지 않는다.

    적대 검토 confirmed: `[min, max]` 껍질을 그대로 단위화하면 축에 없는 회차의 뷰가 산출되고,
    `epNum`·`epTitle` 근거가 없어 FE view 계약에서 `schema_reject`로 격리된다 — 격리 행도 적재되므로
    이후 full_sweep 후보에 영구히 남아 매 잡 해시 재계산·검수 큐를 오염시킨다.
    """
    _outcome, assembly, handles, _sink = _run_pipeline()
    axis = handles["stores"].collect.get_axis(E2E_ANIME)
    assert len(axis) > 3
    gap = axis[2].ordinal
    handles["stores"].collect._axis.pop((E2E_ANIME, gap))  # 소스 발견 집합이 갈라진 축(결번)

    node = assembly.nodes[MATERIALIZE]
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=None, end=None))
    boundaries = {u.coords["boundary_n"] for u in node.plan(spec, config_snapshot(ratios={"default": 1.0}))}
    assert gap not in boundaries
    assert boundaries == {entry.ordinal for entry in handles["stores"].collect.get_axis(E2E_ANIME)}


# ── ② 열린 구간 요청(범위 생략)의 실 데이터 경계 해소 ─────────────────
def _run_with_range(episode_range: EpisodeRange):
    assembly, handles = _assembly()
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(anime_id=E2E_ANIME, episode_range=episode_range)
    place_running_job(store, spec, clock)
    outcome = DagRunner(
        store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock
    ).run(
        spec,
        config_snapshot(ratios={"default": 1.0}),
        RunObserver.for_job(spec.job_id, CollectingAlertSink()),
    )
    return outcome, assembly, handles


@pytest.mark.parametrize(
    "episode_range",
    [EpisodeRange(start=None, end=None), EpisodeRange(start=1, end=None)],
    ids=["onboarding_default_full", "incremental_auto_start"],
)
def test_open_ended_range_job_materializes_views_from_data_boundaries(episode_range) -> None:
    """열린 끝점(생략=전체)에서도 뷰가 산출된다 — 0행인 채 succeeded로 끝나지 않는다.

    적대 검토 confirmed 회귀: `lifecycle._resolve_range`가 온보딩 미지정 = `(None, None)`, 증분 미지정
    = `(auto_start, None)`을 만드는데 materialize base plan만 순수 구간 산술이라 0단위였다. delta·정책·
    임베딩이 다 적재됐는데 뷰 0행·exit 0이면 실효 구간만 전진해 그 작품은 영원히 뷰 없이 '성공'한다.
    """
    outcome, assembly, _handles = _run_with_range(episode_range)
    assert outcome.final_status is JobStatus.SUCCEEDED
    ordinals = sorted({key[1] for key in assembly.view_repository.view_markers()})
    assert ordinals  # 뷰 0행 금지
    assert ordinals == [e.ordinal for e in assembly.view_repository.collect.get_axis(E2E_ANIME)]


def test_command_only_incremental_job_still_plans_zero_view_units() -> None:
    """공집합(케이스 18)은 경계를 추정하지 않는다 — 열린 구간 해소가 케이스 18을 삼키면 안 된다."""
    outcome, assembly, _handles = _run_with_range(EpisodeRange.empty())
    assert outcome.final_status is JobStatus.SUCCEEDED
    node = assembly.nodes[MATERIALIZE]
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())
    assert node.plan(spec, config_snapshot(ratios={"default": 1.0})) == []


def test_open_ended_range_beyond_last_episode_plans_nothing() -> None:
    """증분 시작점이 소스 최신을 넘어서면(신규 회차 없음) 해소 후에도 0단위다(허위 뷰 생성 금지)."""
    _outcome, assembly, _handles = _run_with_range(EpisodeRange(start=1, end=2))
    node = assembly.nodes[MATERIALIZE]
    last = max(e.ordinal for e in assembly.view_repository.collect.get_axis(E2E_ANIME))
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=last + 1, end=None))
    assembly.ledger.clear()
    assert node.plan(spec, config_snapshot(ratios={"default": 1.0})) == []


# ── ③ 이름 노출 정책 강화 → 이미 물질화된 뷰 도달 ───────────
def _policy_deps():
    """로스터 진입점이 배선된 E2E 의존 — process ④가 실제로 로스터를 조회한다.

    진입점은 운영자 등록 문자열이 아니라 **수집된 작품 타이틀에서 유도**된다.
    그래서 배선은 메타 소스(TMDB KO 작품명 + AniList 3종)로 한다 — collect가 `anime_meta`를 채우고
    process가 그 타이틀을 후보 체인으로 소비하는 실경로가 이 E2E에서 그대로 돈다. TMDB 회차 목록은
    비워 둔다(회차 매핑은 이 축의 관심사가 아니고, 빈 목록은 미매핑 큐를 만들지 않는다).
    """
    from tests.support.wiki_fixtures import anilist_transport, tmdb_transport

    deps, handles = build_e2e_deps()
    deps = replace(
        deps,
        sources=replace(
            deps.sources,
            tmdb=tmdb_transport([], title_ko="주술회전"),
            anilist=anilist_transport(
                [], titles={"native": "呪術廻戦", "romaji": "Jujutsu Kaisen", "english": "Jujutsu Kaisen"}
            ),
        ),
    )
    return deps, handles


def _run_job(assembly, store, clock, spec):
    place_running_job(store, spec, clock)
    return assembly, DagRunner(
        store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock
    ).run(
        spec,
        config_snapshot(ratios={"default": 1.0}),
        RunObserver.for_job(spec.job_id, CollectingAlertSink()),
    )


def test_name_policy_strengthening_reaches_already_materialized_views() -> None:
    """로스터가 2차 잡에서 처음 해결되면 **기존 뷰**의 이름 누출이 마스킹으로 갱신된다.

    적대 검토 confirmed 회귀: `request_full_sweep` 호출처가 glossary_correct 소화기 하나뿐이라
    process ④의 `name_policy` upsert는 트리거 0이었다. 입력 해시에 정책 축이 있어 **스테일 판정은
    성립**하나, 그 뷰가 `plan` 단위로 승격되지 않아 `exists`의 content-addressed 스킵 해제가
    발동할 기회 자체가 없었다 — 이미 게시된 뷰에 이름 정책 강화가 영원히 도달하지 못한다.
    """
    from orchestration.job import JobType

    from tests.support.process_builders import RosterEntry, roster

    deps, handles = _policy_deps()
    store = InMemoryJobStore()
    clock = MutableClock()
    key1 = ViewKey(anime_id=E2E_ANIME, boundary_n=1, lang="en", block_type=E2E_BLOCK.value)

    # 잡1 — 온보딩 1~2화. 로스터 미해결(ko.wikipedia 문서 부재/일시 실패)이라 'Yuji'는 정책 밖.
    first, outcome1 = _run_job(
        build_pipeline(deps),
        store,
        clock,
        make_spec(job_id=uuid.uuid4(), anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2)),
    )
    assert outcome1.final_status is JobStatus.SUCCEEDED
    assert "Yuji" in str(first.view_repository.get_view(key1).payload["view"])  # 대조군(누출 상태)

    # 로스터 2차 확보 — 'Yuji'는 레지스트리 표면 밖 이름이라 sentinel(전 회차 마스킹)로 강화된다.
    deps.sources.roster.rosters[E2E_ANIME] = roster(
        RosterEntry(display_ko="유지", original_readings=("Yuji",))
    )

    # 잡2 — 증분 3~4화. 새 조립(잡당 프로세스)이되 저장소·물질화 뷰는 공유 영속.
    second = build_pipeline(deps)
    second.view_repository.view_store.views.update(first.view_repository.view_store.views)
    second, outcome2 = _run_job(
        second,
        store,
        clock,
        make_spec(
            job_id=uuid.uuid4(),
            job_type=JobType.INCREMENTAL,
            anime_id=E2E_ANIME,
            episode_range=EpisodeRange(start=3, end=4),
        ),
    )
    assert outcome2.final_status is JobStatus.SUCCEEDED
    assert second.ledger.full_sweep  # 정책 실 변경이 재물질화 트리거를 남겼다
    assert any(
        row.name_key == "유지" for row in handles["stores"].process.name_policy_rows(E2E_ANIME)
    )
    assert "Yuji" not in str(second.view_repository.get_view(key1).payload["view"])


def test_surface_expansion_under_an_existing_name_key_reaches_materialized_views() -> None:
    """같은 name_key로 **표면만 확장**된 정책 강화도 기존 뷰에 도달한다(다표면 부류).

    적대 검토 confirmed: 신규 name_key 부류는 ③ 배선으로 닫혔지만, 로스터 재fetch로 로마자 병기가
    붙는 부류는 process ④ `exists`가 키 집합만 보고 완결로 판정해 upsert 자체가 스킵됐다 —
    저장 union도 트리거도 옛 상태 그대로라 EN 프로즈의 로마자 형태가 영영 마스킹되지 않았다.
    """
    from orchestration.job import JobType

    from tests.support.process_builders import RosterEntry, roster

    deps, handles = _policy_deps()
    store = InMemoryJobStore()
    clock = MutableClock()
    key1 = ViewKey(anime_id=E2E_ANIME, boundary_n=1, lang="en", block_type=E2E_BLOCK.value)

    # 잡1 — 로스터는 해결됐으나 KO 표기만(로마자 병기 없음) → 'Yuji'는 마스킹 표면 밖.
    deps.sources.roster.rosters[E2E_ANIME] = roster(RosterEntry(display_ko="유지"))
    first, _outcome1 = _run_job(
        build_pipeline(deps),
        store,
        clock,
        make_spec(job_id=uuid.uuid4(), anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2)),
    )
    row = next(r for r in handles["stores"].process.name_policy_rows(E2E_ANIME) if r.name_key == "유지")
    assert row.all_surfaces() == ("유지",)
    assert "Yuji" in str(first.view_repository.get_view(key1).payload["view"])  # 대조군(누출)

    # 잡2 — 같은 이름에 로마자 병기가 붙는다(name_key 불변·표면만 확장).
    deps.sources.roster.rosters[E2E_ANIME] = roster(
        RosterEntry(display_ko="유지", original_readings=("Yuji",))
    )
    second = build_pipeline(deps)
    second.view_repository.view_store.views.update(first.view_repository.view_store.views)
    second, outcome2 = _run_job(
        second,
        store,
        clock,
        make_spec(
            job_id=uuid.uuid4(),
            job_type=JobType.INCREMENTAL,
            anime_id=E2E_ANIME,
            episode_range=EpisodeRange(start=3, end=4),
        ),
    )
    assert outcome2.final_status is JobStatus.SUCCEEDED
    widened = next(r for r in handles["stores"].process.name_policy_rows(E2E_ANIME) if r.name_key == "유지")
    assert "Yuji" in widened.all_surfaces()  # 저장 union이 새 표면을 안다
    assert second.ledger.full_sweep
    assert "Yuji" not in str(second.view_repository.get_view(key1).payload["view"])


def test_unchanged_name_policy_rewrite_leaves_no_rematerialize_trigger() -> None:
    """멱등 upsert(무변경 재실행)는 트리거를 만들지 않는다 — 매 잡 전량 재물질화는 비용 폭발이다.

    process ④는 삭제 없는 upsert로 매번 전 행을 다시 쓴다(fail-safe). 쓰기 자체를 트리거로 삼으면
    변경 0인 잡도 그 작품 전 뷰를 재물질화 후보로 올린다.
    """
    from orchestration.nodes import NodeContext
    from pipeline.process.models import UnitKind

    deps, _handles = _policy_deps()
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2))
    assembly, outcome = _run_job(build_pipeline(deps), store, clock, spec)
    assert outcome.final_status is JobStatus.SUCCEEDED

    config = config_snapshot(ratios={"default": 1.0})
    unit = next(
        u
        for u in assembly.nodes[PROCESS].plan(spec, config)
        if u.coords.get("kind") == UnitKind.NAME_POLICY.value
    )
    observer = RunObserver.for_job(spec.job_id, CollectingAlertSink())
    assembly.ledger.clear()
    assembly.nodes[PROCESS].run(unit, NodeContext(job=spec, config=config, observer=observer))
    assert not assembly.ledger.full_sweep and not assembly.ledger.changed_sources
    assert assembly.nodes[MATERIALIZE].plan(
        make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty()), config
    ) == []


def test_a_stale_roster_row_a_registry_name_now_covers_is_deleted_by_the_next_policy_run() -> None:
    """레지스트리 이름이 맡게 된 표기의 옛 로스터 행은 다음 정책 실행이 지운다.

    완결 판정도 그 행이 남아 있으면 미완결이다 — 「이번 계산 ⊆ 저장분」만 보면 저장분에 남은 옛 행이
    흡수돼 정책 단계가 통째로 건너뛰어지고, 행은 영영 남아 공개된 이름을 계속 가린다(프리렌 「비어벨」).
    """
    from pipeline.process.models import NamePolicyRow, NameSource, UnitKind

    deps, handles = _policy_deps()
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2))
    assembly, outcome = _run_job(build_pipeline(deps), store, clock, spec)
    assert outcome.final_status is JobStatus.SUCCEEDED

    process = handles["stores"].process
    surface = next(e.surface_en for e in assembly.process_repository.entity_names(E2E_ANIME))
    assembly.process_repository.write_name_policy(
        NamePolicyRow(
            anime_id=E2E_ANIME,
            name_key=surface,
            surface=surface,
            reveal_start=None,
            source=NameSource.ROSTER,
            auto_activated=True,
            surfaces=(surface,),
        )
    )
    config = config_snapshot(ratios={"default": 1.0})
    node = assembly.nodes[PROCESS]
    unit = next(u for u in node.plan(spec, config) if u.coords.get("kind") == UnitKind.NAME_POLICY.value)
    assert not node.exists(unit)

    observer = RunObserver.for_job(spec.job_id, CollectingAlertSink())
    node.run(unit, NodeContext(job=spec, config=config, observer=observer))

    assert surface not in {r.name_key for r in process.name_policy_rows(E2E_ANIME)}
    assert node.exists(unit)


def test_name_policy_change_triggers_on_every_consumed_axis_but_not_on_an_idempotent_rewrite() -> (
    None
):
    """트리거 판정 축 = **소비처가 있는 값 전부**. 무변경 재기록만 트리거가 아니다.

    출처(`source`)는 물질화 게이트의 짧은 표면 필터가 읽어 2음절 이하 표면의 마스킹을 프로즈 축과
    구조 필드 축 중 어디로 보낼지 가르고, 자동 활성(`auto_activated`)은 뷰 행의 검수 라우팅 신호가
    된다 — 둘 다 입력 해시 성분에 실리는 값이라, 트리거가 없으면 그 변경이 이미 물질화된 뷰에 영영
    닿지 않는다. 반대로 process ④가 매 잡 같은 행을 다시 쓰는 멱등 경로는 알리면 안 된다(무조건
    알리면 매 잡 전량 재물질화다).
    """
    from pipeline.process.models import NameSource

    deps, handles = _policy_deps()
    store = InMemoryJobStore()
    clock = MutableClock()
    assembly, _outcome = _run_job(
        build_pipeline(deps),
        store,
        clock,
        make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2)),
    )
    row = handles["stores"].process.name_policy_rows(E2E_ANIME)[0]

    assembly.ledger.clear()
    assembly.process_repository.write_name_policy(row)  # 같은 값 재기록(process ④의 매 잡 경로)
    assert not assembly.ledger.full_sweep

    for changed in (
        replace(row, source=NameSource.MANUAL),
        replace(row, auto_activated=not row.auto_activated),
        replace(row, reveal_start=None),  # sentinel 강화(과차단 방향)
    ):
        assembly.ledger.clear()
        assembly.process_repository.write_name_policy(changed)
        assert assembly.ledger.full_sweep, changed
        assembly.process_repository.write_name_policy(row)  # 다음 축을 재는 기준으로 되돌린다


# ── ④ 지연 레지스트리 진단 표기 ──────────────────────────────────────
def test_lazy_registry_repr_reports_state_without_building_the_assembly() -> None:
    """진단 표기가 존재하지 않는 인스턴스 상태를 읽어 터지지 않는다(해소 여부는 모듈 캐시가 권위)."""
    import pipeline.assembly as assembly_module

    saved_provider = assembly_module._PROVIDER
    saved_assembly = assembly_module._ASSEMBLY
    try:
        assembly_module._PROVIDER = None
        assembly_module._ASSEMBLY = None
        assert repr(assembly_module.NODE_REGISTRY) == "<LazyRegistry nodes (deferred)>"
        assembly_module.register_production_provider(lambda _env: build_e2e_deps()[0])
        assembly_module.production_assembly()
        assert repr(assembly_module.DIGESTERS) == "<LazyRegistry digesters (resolved)>"
    finally:
        assembly_module._PROVIDER = saved_provider
        assembly_module._ASSEMBLY = saved_assembly


def test_node_and_digester_registries_share_one_assembly() -> None:
    """`NODE_REGISTRY`·`DIGESTERS`가 **같은** 조립을 본다(각자 조립하면 소화 트리거가 유실된다).

    적대 검토 confirmed 회귀: 두 레지스트리가 각각 `build_pipeline`을 돌리면 노드와 소화기가 다른
    저장소·다른 재물질화 장부를 보게 돼, 소화기가 남긴 트리거를 materialize가 영영 못 읽는다.
    """
    import pipeline.assembly as assembly_module

    saved_provider = assembly_module._PROVIDER
    saved_assembly = assembly_module._ASSEMBLY
    try:
        assembly_module.register_production_provider(lambda _env: build_e2e_deps()[0])
        node = assembly_module.NODE_REGISTRY[MATERIALIZE]
        digester = assembly_module.DIGESTERS["glossary_correct"]
        shared = assembly_module.production_assembly()
        assert node is shared.nodes[MATERIALIZE]
        assert digester is shared.digesters["glossary_correct"]
        assert node._ledger is shared.ledger
    finally:
        assembly_module._PROVIDER = saved_provider
        assembly_module._ASSEMBLY = saved_assembly


def test_rematerialize_ledger_tracks_and_clears_triggers() -> None:
    ledger = RematerializeLedger()
    assert not ledger.full_sweep
    ledger.request_full_sweep("glossary_correct")
    ledger.request_full_sweep("glossary_correct")  # 중복 억제
    assert ledger.full_sweep_reasons == ["glossary_correct"]
    change = SourceChange(kind=CHANGE_ENTITY, entity_id="e1")
    ledger.record_source_change(change)
    ledger.record_source_change(change)  # 원천 트리거도 멱등(후보 판별 중복 비용 방지)
    assert ledger.changed_sources == [change]
    ledger.clear()
    assert not ledger.full_sweep and not ledger.changed and not ledger.changed_sources


# ── ⑤ 메타 교정 파급·타이틀 접점 배선 ──────────────
def test_bridge_maps_anime_meta_titles_onto_the_entrypoint_chain_axes() -> None:
    """collect→process 접점의 축 매핑 — 한 칸 밀리면 영문 제목이 KO 후보로 먼저 조회된다.

    체인 순서 성질을 노드 테스트의 손수 채운 픽스처로만 검증하면 이 매핑이 뒤바뀌어도 초록이다.
    """
    from pipeline.collect.meta import build_anime_meta

    deps, handles = _policy_deps()
    assembly = build_pipeline(deps)
    handles["stores"].collect.upsert_anime_meta(
        build_anime_meta(
            E2E_ANIME,
            titles=AniListTitles(native="native", romaji="romaji", english="english", revision="r1"),
            show=TmdbShowMeta(title_ko="한국어", revision="r1"),
        )
    )

    titles = assembly.process_repository.anime_titles(E2E_ANIME)

    assert (titles.title_ko, titles.title_romaji, titles.title_english) == (
        "한국어",
        "romaji",
        "english",
    )
    assert titles.title_ko_provenance == "collected"
    assert not hasattr(titles, "title_native")  # native는 체인에 오를 수 없다


def test_episode_title_correction_reaches_the_rematerialize_ledger_through_assembly() -> None:
    """회차명 수기 교정 → (collect 저장) → process 소화 → **재물질화 장부 트리거**의 전 구간 배선.

    구간 어느 한 곳(sink 미배선·bridge 마커 변환)이 끊겨도 노드 단위 테스트는 초록이라, 통합
    수준에서 한 번 관통해 둔다.
    """
    from orchestration.job import JobType

    deps, handles = _policy_deps()
    store = InMemoryJobStore()
    clock = MutableClock()
    first, outcome1 = _run_job(
        build_pipeline(deps),
        store,
        clock,
        make_spec(job_id=uuid.uuid4(), anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2)),
    )
    assert outcome1.final_status is JobStatus.SUCCEEDED

    # 어드민 수기 교정(계약 ④의 저장 의미론) — 즉시 반영 + 마커, 파급은 다음 증분 잡 몫.
    handles["stores"].collect.correct_anime_meta(
        E2E_ANIME,
        "episode_title_ko",
        "고친 3화 제목",
        episode_ordinal=3,
        at=datetime(2026, 7, 28, 10, 0, tzinfo=UTC),
    )

    second = build_pipeline(deps)
    second.view_repository.view_store.views.update(first.view_repository.view_store.views)
    second, outcome2 = _run_job(
        second,
        store,
        clock,
        make_spec(
            job_id=uuid.uuid4(),
            job_type=JobType.INCREMENTAL,
            anime_id=E2E_ANIME,
            episode_range=EpisodeRange(start=3, end=4),
        ),
    )

    assert outcome2.final_status is JobStatus.SUCCEEDED
    # 회차 축 교정은 **회차 반경 종류**로 장부에 실린다(episode-summary × N ≥ 3).
    # 같은 잡의 요약 재생성 트리거와 섞이므로 회차명 축만 뽑아 단정한다.
    assert [
        (c.kind, c.episode)
        for c in second.ledger.changed_sources
        if c.kind == CHANGE_EPISODE_TITLE
    ] == [(CHANGE_EPISODE_TITLE, 3)]
    assert not second.ledger.full_sweep  # 작품 축이 아니므로 전 뷰 sweep으로 떨어지지 않는다
    assert handles["stores"].collect.pending_meta_corrections(E2E_ANIME) == []  # 소화 완료·클리어
    row = handles["stores"].collect.get_anime_meta_episode(E2E_ANIME, 3)
    assert (row.episode_title_ko, row.episode_title_ko_provenance) == ("고친 3화 제목", "manual")


# ── 삽입곡 링크 트랙 배선(FR-19) ──────────────────────
def test_process_stage_collects_song_link_candidates_through_the_runner() -> None:
    """가공 단계가 링크 수집 단위를 실제로 돈다 — 조립되지 않으면 후보가 영영 0이다."""
    outcome, _assembly, handles, _sink = _run_pipeline()
    assert outcome.final_status is JobStatus.SUCCEEDED
    rows = handles["song_store"].links(E2E_ANIME)
    assert [row.external_id for row in rows] == ["vid-e2e"]
    assert rows[0].status.value == "candidate"
    assert handles["youtube"].video_batches == [("vid-e2e",)]  # 보강 콜 배선


def test_song_link_collection_is_skipped_once_every_song_is_covered() -> None:
    """완결도 판정(exists) 배선 — 재실행이 검색 콜을 다시 태우지 않는다(쿼터 보호)."""
    _outcome, assembly, handles, _sink = _run_pipeline()
    calls = len(handles["youtube"].search_calls)
    unit = next(
        u
        for u in assembly.nodes[PROCESS].plan(
            make_spec(anime_id=E2E_ANIME), config_snapshot(ratios={"default": 1.0})
        )
        if u.coords.get("kind") == "song_link"
    )
    assert assembly.nodes[PROCESS].exists(unit) is True
    assert len(handles["youtube"].search_calls) == calls


def test_harness_verdicts_land_in_the_recorder_for_both_layers() -> None:
    """ — 실 심판 경로가 추출·뷰 두 층의 판정을 실제로 영속한다(종전 어디에도 안 남았다)."""
    _outcome, assembly, _handles, _sink = _run_pipeline()
    records = assembly.quality_recorder.records
    assert {r.layer for r in records} == {"delta", "view"}
    assert all(r.target_content_id for r in records)  # 멱등 축이 비어 있지 않다.


def test_a_structurally_sound_view_is_not_failed_by_its_code_stamped_axes() -> None:
    """축 스탬프(정수)가 심판 카드가 되면 전 뷰가 항상 불합격한다 — 신호가 상수가 된 실제 원인.

    실측(원피스 1화 온보딩)에서 뷰 20건 중 19건이 needs-human이었고 통과한 1건은 축 스탬프가 없는
    en 능력표였다. 이 단정이 깨지면 재수리·판정 영속을 아무리 배선해도 신호 판별력이 0으로 돌아간다.
    """
    _outcome, assembly, _handles, _sink = _run_pipeline()
    views = [r for r in assembly.quality_recorder.records if r.layer == "view"]
    assert views
    assert all(r.decision == "pass" for r in views), [
        (r.target_key, [f.criterion for f in r.findings]) for r in views if r.decision != "pass"
    ]


def test_revalidation_run_mode_is_registered_for_the_incremental_job() -> None:
    """케이스 35 진입 채널 — 컴포지션 루트가 due 재검증을 실행 모드로 등록한다."""
    assembly, _handles = _assembly()
    assert sorted(assembly.run_modes) == ["harness_slow_loop", "song_link_revalidate"]


def test_registered_run_mode_removes_dead_links_and_restages_the_music_view() -> None:
    """재검증 실행 모드가 사멸 링크를 파기하고 그 곡의 뷰를 재물질화 장부에 올린다."""
    from dataclasses import replace as _replace

    from pipeline.process.song_link import LinkStatus

    from tests.support.assembly_support import E2E_SONG

    _outcome, assembly, handles, _sink = _run_pipeline()
    store = handles["song_store"]
    row = store.links(E2E_ANIME)[0]
    # 기한을 지난 승인 링크(due 판정은 `now >= verify_due_at` 한 식).
    store.upsert_link(
        _replace(row, status=LinkStatus.APPROVED, verify_due_at=row.last_verified_at)
    )
    handles["youtube"].details.clear()  # 영상 삭제·비공개
    assembly.ledger.clear()

    spec = make_spec(anime_id=E2E_ANIME)
    sink = CollectingAlertSink()
    ctx = NodeContext(
        job=spec,
        config=config_snapshot(ratios={"default": 1.0}),
        observer=RunObserver.for_job(spec.job_id, sink),
    )
    assembly.run_modes["song_link_revalidate"](ctx)

    dead = store.links(E2E_ANIME)[0]
    assert dead.status is LinkStatus.REMOVED
    assert dead.external_id is None and dead.url is None
    assert [(c.delta_id, c.block) for c in assembly.ledger.changed] == [
        (E2E_SONG.delta_id, "music-releases")
    ]


def test_link_confirm_digester_records_a_rematerialize_trigger() -> None:
    """검수 승인이 입력 해시를 바꾼다 — 그 곡의 뷰만 재물질화 후보로 오른다."""
    from tests.support.assembly_support import E2E_SONG

    _outcome, assembly, handles, _sink = _run_pipeline()
    assembly.ledger.clear()
    row = handles["song_store"].links(E2E_ANIME)[0]
    spec = make_spec(anime_id=E2E_ANIME)
    sink = CollectingAlertSink()
    ctx = NodeContext(
        job=spec,
        config=config_snapshot(ratios={"default": 1.0}),
        observer=RunObserver.for_job(spec.job_id, sink),
    )
    command = _review_command("song_link_confirm", {"link_id": str(row.link_id)})
    assert assembly.digesters["song_link_confirm"](command, ctx) is True
    assert handles["song_store"].get_link(row.link_id).status.value == "approved"
    assert [c.block for c in assembly.ledger.changed] == ["music-releases"]
    assert [c.source_episode for c in assembly.ledger.changed] == [E2E_SONG.episode]


def _review_command(command_type: str, target: dict):
    from orchestration.store import ReviewCommand

    return ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=E2E_ANIME,
        command_type=command_type,
        target_key=target,
    )

# ──: EN-first 물질화·번역 배선 ─────────────────────────────
def test_materialize_receives_the_summary_client_from_the_root() -> None:
    """압축 카드 생산 경계가 원어 조립에 꽂힌다 — EN-first에서 생산 주체는 원어 조립 하나다."""
    deps, _handles = build_e2e_deps()
    assembly = build_pipeline(deps)
    assert assembly.nodes[MATERIALIZE]._base._summary_llm is deps.clients.summary_llm


def test_materialize_plans_only_the_source_language() -> None:
    """물질화 노드는 원어 축만 계획한다 — 번역 뷰는 translate 노드가 원천 스냅샷에서 만든다."""
    deps, _handles = build_e2e_deps()
    assembly = build_pipeline(deps)
    assert assembly.nodes[MATERIALIZE]._base._langs == ("en",)
    assert "en" not in assembly.nodes[TRANSLATE]._langs


def test_the_translate_stage_reads_where_materialize_writes() -> None:
    """두 노드가 같은 저장소를 봐야 원어 판의 원천 스냅샷이 번역 조립에 실린다."""
    deps, _handles = build_e2e_deps()
    assembly = build_pipeline(deps)
    assert assembly.nodes[TRANSLATE]._repo is assembly.nodes[MATERIALIZE]._base._repo


def test_the_translate_stage_runs_after_materialize() -> None:
    """번역이 원어 확정 **뒤에** 서는 것이 EN-first의 실행 순서 계약이다 — 뒤집히면 옛 원어를 번역한다."""
    order = topological_order()
    assert order.index(PROCESS) < order.index(MATERIALIZE) < order.index(TRANSLATE)


def test_materialize_prompt_versions_include_the_compaction_prompt() -> None:
    """compaction 프롬프트 문면 교체가 재물질화 트리거(전면 성분)로 잡힌다 — 스테일 요약 차단."""
    deps, _handles = build_e2e_deps()
    assembly = build_pipeline(deps)
    materialize = assembly.nodes[MATERIALIZE]._base
    assert prompts_process.SUMMARY_COMPACT_CARDS.version in materialize._render_prompts.compaction


def test_materialize_prompt_versions_include_the_block_meaning_catalog() -> None:
    """블록 정의는 압축 콜에 렌더돼 실리지만 프롬프트 템플릿 밖(주입값)이라 프롬프트 해시가 못 잡는다.

    카탈로그 버전을 같은 성분으로 함께 실어야 정의 개정이 전 뷰 재물질화 + 카드 재사용 캐시 미스로
    이어진다(고친 정의가 옛 카드 위에서 도는 방향 차단).
    """
    from llm.block_catalog import CATALOG_VERSION

    deps, _handles = build_e2e_deps()
    assembly = build_pipeline(deps)
    materialize = assembly.nodes[MATERIALIZE]._base
    assert CATALOG_VERSION in materialize._render_prompts.compaction
def test_manual_dictionary_registration_reaches_gate2_and_triggers_rematerialization() -> None:
    """수기 사전 등재가 등재 표기 채널 끝(gate② 결정적 교체)까지 닿는다 — 배선 전량 확인.

    확인 지점 3개: ⓐ 사전 등재가 다음 글로서리 실행에서 소비된다(완결도 마커의 사전 축이 움직인다)
    ⓑ 밀려난 옛 표기가 gate② 교체 대상 행으로 실린다(0034 채널 — 사전 유래분도 같은 길)
    ⓒ 표기 실 변경이 재물질화 트리거를 남긴다(트리거 0이면 이미 물질화된 뷰에 옛 표기가 잔존).

    대상은 **비인물 엔티티**다 — 사전 소비 경로가 비인물 KO 소스 계층이다(인물은 3단 매칭 소관).
    """
    from pipeline.extract.vocab import Lane
    from pipeline.process.models import MatchStage, UnitKind
    from registry.entity import EntityKind, EntityRecord
    from registry.entity import EntityName as RegistryEntityName

    _outcome, assembly, handles, _sink = _run_pipeline()
    tables = handles["stores"].process
    registry = handles["stores"].registry
    term_id = f"{E2E_ANIME}:ability:domain-expansion"
    registry.upsert_entity(
        EntityRecord(
            entity_id=term_id, kind=EntityKind.ABILITY, anime_id=E2E_ANIME, origin_lane=Lane.CANON
        )
    )
    registry.upsert_name(
        RegistryEntityName(entity_id=term_id, display_name="Domain Expansion", reveal_episode=1)
    )
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())
    config = config_snapshot(ratios={"default": 1.0})
    ctx = NodeContext(
        job=spec,
        config=config,
        observer=RunObserver.for_job(spec.job_id, CollectingAlertSink()),
    )
    process_node = assembly.nodes[PROCESS]
    _run_stale_units(process_node, spec, ctx)  # 신규 비인물 엔티티의 첫 표기 산출(LLM 음차·의미역)
    seeded = tables.glossary_entry_row(E2E_ANIME, term_id)
    old_display = seeded.display_ko

    tables.register_manual_term(E2E_ANIME, "Domain Expansion", "영역전개", actor_name="김검수")
    assembly.ledger.clear()

    stale_kinds = _run_stale_units(process_node, spec, ctx)

    assert UnitKind.GLOSSARY.value in stale_kinds  # ⓐ
    updated = tables.glossary_entry_row(E2E_ANIME, term_id)
    assert updated.display_ko == "영역전개"
    assert updated.match_stage is MatchStage.MANUAL_DICT
    ko_rows = assembly.view_repository.glossary(E2E_ANIME, "ko")
    body = f"{old_display}이(가) 펼쳐진다." if old_display else "Domain Expansion이(가) 펼쳐진다."
    replaced = apply_gate2({"body": body}, masked_surfaces=(), glossary_rows=ko_rows)
    assert replaced.payload["body"] == "영역전개이(가) 펼쳐진다."  # ⓑ
    assert GLOSSARY_CORRECTION in assembly.ledger.full_sweep_reasons  # ⓒ


def _run_stale_units(node, spec, ctx) -> list[str]:
    """미완결 단위만 실행하고 그 종류를 돌려준다(러너 2단 검증 의미론 — exists 통과분은 스킵)."""
    stale = [u for u in node.plan(spec, ctx.config) if not node.exists(u)]
    for unit in stale:
        node.run(unit, ctx)
    return [u.coords["kind"] for u in stale]


# ── 곡 목록 원천 배선 ────────────────────────────────────────────────
def _music_spec():
    return make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=2))


def test_music_unit_and_extract_exclusion_move_together() -> None:
    """결정론 append가 도는 작품과 06을 LLM 추출에서 빼는 작품은 **정확히 같아야** 한다.

    갈리면 한쪽에서 그 블록이 통째로 비거나(둘 다 안 돎) 추출 버전이 결정론 delta를 활성 포인터에서
    밀어낸다(둘 다 돎). 판별식을 한 술어로 두고 그 동기화를 여기서 못 박는다.
    """
    from orchestration.block_prereq import MUSIC_SOURCE_NONE, MUSIC_SOURCE_WIKI_CATALOG

    config = config_snapshot(ratios={"default": 1.0})
    spec = _music_spec()

    def _assembly(music_source: str):
        deps, _handles = build_e2e_deps(blocks=(E2E_BLOCK, Block.MUSIC_RELEASES))
        return build_pipeline(replace(deps, settings=replace(deps.settings, music_source=music_source)))

    def _music_units(assembly) -> list:
        return [u for u in assembly.nodes[COLLECT].plan(spec, config) if u.coords.get("kind")]

    def _extract_blocks(assembly) -> list[str]:
        return sorted({str(u.coords["block"]) for u in assembly.nodes[EXTRACT].plan(spec, config)})

    off = _assembly(MUSIC_SOURCE_NONE)
    assert _music_units(off) == []
    assert Block.MUSIC_RELEASES.value in _extract_blocks(off)

    on = _assembly(MUSIC_SOURCE_WIKI_CATALOG)
    assert len(_music_units(on)) == 1
    assert Block.MUSIC_RELEASES.value not in _extract_blocks(on)


# ── 출연 목록 변경 추적(전면 스윕 트리거) ─────────────────────────
def test_cast_change_tracking_store_requests_one_full_sweep_per_real_change() -> None:
    """출연 실 변경(신규·값 변경·회수)은 전 뷰 sweep 1회 — 무변경 재수집은 트리거 0.

    반경이 전 뷰인 이유: 대조 사전·대조율·발동이 목록 전체의 함수라 한 행의 변경이 다른 인물의
    매칭(별칭 충돌)·작품 전체의 발동을 뒤집는다. 엔티티 반경으로 좁히면 그 교차 효과가 걸린
    뷰가 후보에서 빠진다(적대 검증 발견 — 과포함 비용은 판별 ②의 무LLM 해시 비교가 흡수).
    """
    from adapters.base import Provenance
    from pipeline.assembly import CAST_CHANGE, CastChangeTrackingCollectStore
    from pipeline.collect.assets import CharacterCast
    from pipeline.collect.store import InMemoryCollectStore

    def _cast(ref: str, *, role: str = "MAIN") -> CharacterCast:
        return CharacterCast(
            entity_ref=ref,
            name_full="Annie Leonhart",
            name_native=None,
            role=role,
            alt_names=(),
            alt_spoiler_names=("Female Titan",),
            provenance=Provenance(source="anilist", revision="r1"),
        )

    ledger = RematerializeLedger()
    store = CastChangeTrackingCollectStore(InMemoryCollectStore(), ledger)

    store.put_character_cast(42, _cast("42:character:annie-leonhart"))
    assert CAST_CHANGE in ledger.full_sweep_reasons  # 신규 행 = 실 변경

    ledger.full_sweep_reasons.clear()
    store.put_character_cast(42, _cast("42:character:annie-leonhart"))
    assert ledger.full_sweep_reasons == []  # 무변경 재수집(멱등) — 헛 스윕 없음

    tracker = CastChangeTrackingCollectStore(InMemoryCollectStore(), RematerializeLedger())
    tracker.put_character_cast(42, _cast("42:character:annie-leonhart"))
    tracker.put_character_cast(42, _cast("42:character:old-typo"))
    tracker.ledger.full_sweep_reasons.clear()
    tracker._swept.clear()
    removed = tracker.prune_character_cast(42, ["42:character:annie-leonhart"])
    assert [c.entity_ref for c in removed] == ["42:character:old-typo"]
    assert CAST_CHANGE in tracker.ledger.full_sweep_reasons  # 회수도 실 변경이다
    assert [c.entity_ref for c in tracker.inner.get_character_cast(42)] == [
        "42:character:annie-leonhart"
    ]


def test_cast_change_tracking_ignores_name_parts_filled_by_a_recollection() -> None:
    """이름·성 조각은 렌더 입력이 아니다 — 처음 채워지는 재수집이 전 작품 재물질화 스윕을 일으키지 않는다."""
    from dataclasses import replace as dc_replace

    from adapters.base import Provenance
    from pipeline.assembly import CastChangeTrackingCollectStore
    from pipeline.collect.assets import CharacterCast
    from pipeline.collect.store import InMemoryCollectStore

    cast = CharacterCast(
        entity_ref="42:character:kafka-hibino",
        name_full="Kafka Hibino",
        name_native=None,
        role="MAIN",
        alt_names=(),
        alt_spoiler_names=(),
        provenance=Provenance(source="anilist", revision="r1"),
    )
    ledger = RematerializeLedger()
    store = CastChangeTrackingCollectStore(InMemoryCollectStore(), ledger)
    store.put_character_cast(42, cast)
    ledger.full_sweep_reasons.clear()

    store.put_character_cast(42, dc_replace(cast, name_first="Kafka", name_last="Hibino"))

    assert ledger.full_sweep_reasons == []
    (stored,) = store.inner.get_character_cast(42)
    assert (stored.name_first, stored.name_last) == ("Kafka", "Hibino")


# ── 제조 축 재실행(재수리 상한·산출 세대) ────────────────────────────────
def test_a_raised_output_generation_replans_old_generation_source_views(monkeypatch) -> None:
    """세대를 올리면 그 축을 쓰는 원어 판이 트리거 없이도 계획에 오른다 — 요청 구간 밖 판까지.

    세대는 해시에 있어 판별이 닿는 판은 저절로 다시 만들어지지만, 트리거가 없는 판에는 판별이 닿지
    않는다. 그 재생성은 사람이 안 본 기계 산출이라 이 잡의 승인 승계를 닫는다.
    """
    from pipeline.assembly import RECIPE_RERUN
    from pipeline.materialize import recipe

    _outcome, assembly, _handles, _sink = _run_pipeline()
    node = assembly.nodes[MATERIALIZE]
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())
    assert node.planned_keys(spec) == []
    assert not assembly.ledger.full_reprocess_reasons

    monkeypatch.setitem(recipe.GENERATIONS, recipe.AXIS_RUBRIC, 2)
    keys = node.planned_keys(spec)

    assert keys and all(key.lang == "en" for key in keys)
    assert RECIPE_RERUN in assembly.ledger.full_reprocess_reasons


def test_a_raised_repair_cap_replans_only_views_that_stopped_at_the_old_cap() -> None:
    """재수리 상한은 해시 밖이다 — 올리면 그 전 상한에 막혀 멈춘 판만 계획에 오르고, 그대로면 0이다."""
    _outcome, assembly, _handles, _sink = _run_pipeline()
    node = assembly.nodes[MATERIALIZE]
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())
    marker = next(m for m in sorted(assembly.view_repository.view_markers()) if m[2] == "en")
    key = ViewKey(anime_id=marker[0], boundary_n=marker[1], lang=marker[2], block_type=marker[3])
    stored = assembly.view_repository.get_view(key)
    assembly.view_repository.write_view(replace(stored, harness_stop_reason="k_reached"))
    assert node.planned_keys(spec) == []

    node._config = replace(node._config, k_view=node._config.k_view + 1)

    assert node.planned_keys(spec) == [key]
