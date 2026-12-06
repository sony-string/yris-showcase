"""자막 슬라이스 배선 헬퍼 — 4개 노드 + 3개 소화기 조립 검증(통합 배선 표면).

대상: `pipeline.subtitle.assembly`. 소유 DAG 노드 4종·명령 소화기 3종을 주입 의존으로 조립하고,
노드가 러너↔노드 계약(Node Protocol)을 구현하는지 단정.
"""

from __future__ import annotations

from llm.prompts_subtitle import SubtitlePromptStore
from orchestration.dag import ENRICH, MAPPING_VALIDATE, SCORE, SUBTITLE_DERIVE
from orchestration.nodes import Node
from pipeline.subtitle.assembly import (
    ENRICH_PROMOTE,
    ENRICH_REJECT,
    SubtitleDeps,
    build_subtitle_digesters,
    build_subtitle_nodes,
)
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.subtitle_support import (
    FakeDeltaPort,
    FakeEpisodeAxis,
    FakeLlm,
    FakeRegistry,
    FakeSubtitleSource,
    FixedDeltaScorer,
    subtitle_config,
)


def _deps() -> SubtitleDeps:
    return SubtitleDeps(
        store=InMemorySubtitleStore(),
        adapter=FakeSubtitleSource(),
        axis=FakeEpisodeAxis(aired=[1]),
        delta_port=FakeDeltaPort(),
        registry=FakeRegistry(),
        scorer=FixedDeltaScorer(),
        llm=FakeLlm(["{}"]),
        prompts=SubtitlePromptStore(),
        subtitle_config=subtitle_config(),
    )


def test_build_subtitle_nodes_covers_all_four_owned_dag_nodes() -> None:
    nodes = build_subtitle_nodes(_deps())
    assert set(nodes) == {MAPPING_VALIDATE, SUBTITLE_DERIVE, SCORE, ENRICH}


def test_built_nodes_implement_runner_node_protocol() -> None:
    # 노드는 러너↔노드 계약(Node Protocol)만 구현한다.
    for node in build_subtitle_nodes(_deps()).values():
        assert isinstance(node, Node)


def test_build_subtitle_digesters_covers_owned_command_types() -> None:
    # 소화기 = 선행 소화 2종(매핑 교정·부재 확정) + enrich_promote · enrich_reject.
    digesters = build_subtitle_digesters(_deps())
    assert set(digesters) == {
        "mapping_correct", "subtitle_absence_confirm", ENRICH_PROMOTE, ENRICH_REJECT
    }
    assert all(callable(d) for d in digesters.values())


def test_name_surface_port_reaches_the_derive_node() -> None:
    """이름 표기 포트가 derive까지 닿는지 — 여기서 끊기면 결정적 노출 근거가 조용히 0이 된다.

    배선을 속성으로 들여다보지 않고 **산출로** 확인한다: 포트가 안 닿으면 스캔 사실이 안 나온다.
    """
    from dataclasses import replace

    from orchestration.job import EpisodeRange

    from tests.support.builders import config_snapshot, make_spec
    from tests.support.subtitle_support import (
        FakeNameSurfaces,
        derive_response,
        run_node_units,
        subtitle_doc,
    )

    store = InMemorySubtitleStore()
    deps = replace(
        _deps(),
        store=store,
        adapter=FakeSubtitleSource(docs={1: subtitle_doc(["로로노아 조로가 검을 뽑았다"])}),
        llm=FakeLlm([derive_response([])]),
        names=FakeNameSurfaces(["로로노아 조로"]),
    )
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    run_node_units(build_subtitle_nodes(deps)[SUBTITLE_DERIVE], spec, config_snapshot())

    assert [f.name_surface for f in store.active_facts(spec.anime_id, 1)] == ["로로노아 조로"]
