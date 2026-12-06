""" + 노드 통합 — 추출 순서 불변식·격리 마커·영속·quality_review(task 1·2·4·6).

대상: `pipeline.extract.node.ExtractNode`. 러너↔노드 계약(plan/run/exists/verdict). 순수 추출을
DB 영속·마커로 감싼다. 실 LLM 0(fake).
"""

from __future__ import annotations

import pytest
from observability.trace import CollectingAlertSink, MarkerKind
from orchestration.nodes import TerminationCharacter, Unit
from pipeline.extract.delta import DeltaFact, LineCitation
from pipeline.extract.node import KNOWN_TOPICS_RECENT_WINDOW, ExtractNode
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block, DeltaKind, Lane
from registry.store import InMemoryRegistryStore

from tests.support.builders import make_spec
from tests.support.extract_builders import (
    SAMPLE_LINES,
    DictSourceProvider,
    FakeStructuredClient,
    ListAxisProvider,
    always_fails,
    always_safe,
    blocks_const,
    cite,
    episode_axis,
    extraction_json,
    filled_payload,
    node_context,
    pass_scorer,
    raw_delta,
)


def _char_response() -> str:
    return extraction_json(
        deltas=[raw_delta(entity_kind="character", name="Reg", citations=[cite(1, "guild leader")])],
        reasoning_citations=[cite(1, "northern gate")],
    )


def _node(responses, *, blocks=("character-graph",), scorer=None, recorder=None, retries=1):
    return ExtractNode(
        client=FakeStructuredClient(responses=responses),
        retries=retries,
        source=DictSourceProvider({(42, 1): SAMPLE_LINES}),
        axis=ListAxisProvider([episode_axis(1)]),
        delta_store=InMemoryDeltaStore(),
        registry=InMemoryRegistryStore(),
        selected_blocks=blocks_const(*blocks),
        scorer=scorer,
        safety_check=always_safe if scorer else None,
        recorder=recorder,
    )


def test_plan_orders_character_graph_before_ability_and_battle() -> None:
    # — 추출 순서 불변식: character-graph가 ability/battle보다 먼저(소유자 바인딩).
    node = _node([_char_response()], blocks=("ability-table", "battle-record", "character-graph"))
    job = make_spec(anime_id=42)
    order = [u.coords["block"] for u in node.plan(job, None)]
    assert order.index("character-graph") < order.index("ability-table")
    assert order.index("character-graph") < order.index("battle-record")


def test_run_persists_delta_version_and_registers_entity() -> None:
    node = _node([_char_response()])
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    unit = node.plan(job, None)[0]
    result = node.run(unit, ctx)
    assert result.isolated is False
    version = node.delta_store.active_version(42, 1, Block.CHARACTER_GRAPH)
    assert version.facts[0].fold_key == "42:character:reg"
    assert node.registry.get_entity("42:character:reg") is not None


def test_run_isolates_and_emits_marker_when_extraction_fails() -> None:
    # — 파싱/호출 실패 K 재호출 후 격리 + 마커·경보(빈 delta '성공' 금지).
    node = _node(None)
    node.client = always_fails()
    job = make_spec(anime_id=42)
    sink = CollectingAlertSink()
    ctx, _ = node_context(job, sink)
    unit = node.plan(job, None)[0]
    result = node.run(unit, ctx)
    assert result.isolated is True
    assert node.delta_store.active_version(42, 1, Block.CHARACTER_GRAPH) is None
    assert sink.of_kind(MarkerKind.ISOLATION)  # 격리 마커·경보 존재.


class _GateFor:
    """회차별 원천 부재 사유를 돌려주는 관문 대역 — 나머지 회차는 사유 없음(원천 공급 그대로)."""

    def __init__(self, reasons: dict[int, str]) -> None:
        self._reasons = reasons
        self.asked: list[tuple[int, int]] = []

    def unavailable_reason(self, anime_id: int, episode_ordinal: int) -> str | None:
        self.asked.append((anime_id, episode_ordinal))
        return self._reasons.get(episode_ordinal)


def test_run_isolates_an_episode_without_a_source_and_spends_no_call() -> None:
    """자막 원천 회차인데 읽을 서술이 없다 — 예고문을 줄거리로 추출하지 않고 콜 없이 격리한다."""
    node = _node([_char_response()])
    node.source_gate = _GateFor({1: "subtitle_synopsis_unavailable"})
    job = make_spec(anime_id=42)
    sink = CollectingAlertSink()
    ctx, _ = node_context(job, sink)

    result = node.run(node.plan(job, None)[0], ctx)

    assert result.isolated is True
    assert result.detail == {"reason": "subtitle_synopsis_unavailable"}
    assert node.client.call_count == 0
    assert node.delta_store.active_version(42, 1, Block.CHARACTER_GRAPH) is None
    assert [m.detail for m in sink.of_kind(MarkerKind.ISOLATION)] == ["subtitle_synopsis_unavailable"]
    assert node.verdict(job).isolated_count == 1  # 격리율 모수에 그대로 든다(조용한 제외 아님)


def test_run_extracts_as_before_when_the_gate_names_no_reason() -> None:
    """위키 원천 회차(판정 없음 포함)는 관문이 있어도 종전 그대로 추출된다."""
    node = _node([_char_response()])
    gate = _GateFor({})
    node.source_gate = gate
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)

    result = node.run(node.plan(job, None)[0], ctx)

    assert result.isolated is False
    assert gate.asked == [(42, 1)]
    assert node.delta_store.active_version(42, 1, Block.CHARACTER_GRAPH) is not None


# ── 자막 원천 회차 — 해석기·줄거리 관문 ───────────────────────────────
_TEASER = "Next time: Reg faces the guild alone."
_SYNOPSIS = (
    "Reg met the guild leader at the northern gate.",
    "The leader handed Reg a sealed contract.",
    "Reg learned that the contract bound his ability to the guild.",
)


def _resolved_node(*, synopsis: bool, basis: str = "subtitle", name_grounding: bool = False):
    """수집 청크·원천 판정·줄거리 저장소 위에 해석기와 줄거리 관문을 단 추출 노드(조립과 같은 짝)."""
    from dataclasses import replace

    from adapters.base import Provenance
    from pipeline.collect.plot_basis import (
        REASON_THIN_WIKI_PLOT,
        REASON_WIKI_PLOT_SUFFICIENT,
        PlotBasisDecision,
    )
    from pipeline.collect.store import InMemoryCollectStore, SourceChunk
    from pipeline.plot_source import PlotSourceResolver, SynopsisSourceGate
    from pipeline.subtitle.synopsis.store_memory import InMemorySynopsisStore

    from tests.support.synopsis_records import accepted_record

    collect = InMemoryCollectStore()
    text = _TEASER if basis == "subtitle" else "\n".join(SAMPLE_LINES)
    collect.write_source_chunk(
        SourceChunk(42, 1, "r1", text, (), (), Provenance(source="fandom", revision="r1"))
    )
    collect.record_plot_basis(
        PlotBasisDecision(
            42, 1, basis, REASON_THIN_WIKI_PLOT if basis == "subtitle" else REASON_WIKI_PLOT_SUFFICIENT,
            len(text), 1500,
        )
    )
    store = InMemorySynopsisStore()
    if synopsis:
        base = accepted_record(1, anime_id=42, basis_decided_at=collect.get_plot_basis(42, 1).decided_at)
        pairs = zip(base.sentences, _SYNOPSIS, strict=False)
        store.put_accepted(
            replace(base, sentences=tuple(replace(s, seq=i, text=t) for i, (s, t) in enumerate(pairs, 1)))
        )
    resolver = PlotSourceResolver(collect=collect, synopsis=store)
    node = _node([_char_response()])
    node.source = resolver
    node.source_gate = SynopsisSourceGate(resolver)
    node.name_grounding = name_grounding
    return node


def test_a_subtitle_episode_without_a_synopsis_is_isolated_with_no_call() -> None:
    """빈 입력·예고문으로 부르지 않는다 — 모델이 「사건 없음」을 내면 그 회차가 정상 0건으로 남는다."""
    node = _resolved_node(synopsis=False)
    job = make_spec(anime_id=42)
    sink = CollectingAlertSink()
    ctx, _ = node_context(job, sink)

    result = node.run(node.plan(job, None)[0], ctx)

    assert result.isolated is True and result.detail == {"reason": "subtitle_synopsis_missing"}
    assert node.client.call_count == 0
    assert [m.detail for m in sink.of_kind(MarkerKind.ISOLATION)] == ["subtitle_synopsis_missing"]
    assert node.verdict(job).isolated_count == 1


def test_a_subtitle_episode_extracts_from_its_synopsis_not_the_teaser() -> None:
    node = _resolved_node(synopsis=True)
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)

    result = node.run(node.plan(job, None)[0], ctx)

    assert result.isolated is False
    user = node.client.calls[0]["user"]
    assert all(sentence in user for sentence in _SYNOPSIS)
    assert _TEASER not in user
    assert node.delta_store.active_version(42, 1, Block.CHARACTER_GRAPH) is not None


def test_a_wiki_episode_prompt_is_byte_identical_through_the_resolver() -> None:
    resolved = _resolved_node(synopsis=False, basis="wiki")
    direct = _node([_char_response()])  # 종전 원천 공급(살균 줄거리 줄 그대로)
    job = make_spec(anime_id=42)
    for node in (resolved, direct):
        ctx, _ = node_context(job)
        node.run(node.plan(job, None)[0], ctx)

    assert resolved.client.calls[0]["user"] == direct.client.calls[0]["user"]
    assert resolved.client.calls[0]["system"] == direct.client.calls[0]["system"]


def test_the_name_vocabulary_skips_a_subtitle_episode_without_a_synopsis() -> None:
    """이름 어휘는 원문 없는 회차를 건너뛴다 — 줄거리 없는 자막 원천 회차가 어휘 계산을 죽이지 않는다."""
    node = _resolved_node(synopsis=False, name_grounding=True)
    job = make_spec(anime_id=42)
    from registry.snapshot import RegistrySnapshot

    words = node._name_vocabulary(42, 1, job, RegistrySnapshot(anime_id=42))

    assert "next" not in words and "faces" not in words  # 예고문은 이름 어휘가 아니다


def test_verdict_reports_isolate_proceed_coverage() -> None:
    node = _node([_char_response()])
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    verdict = node.verdict(job)
    assert verdict.character is TerminationCharacter.ISOLATE_PROCEED
    assert verdict.isolation_denominator == 1
    assert verdict.isolated_count == 0  # 커버리지 100%.


def test_verdict_counts_isolated_unit_as_missing_coverage() -> None:
    node = _node(None)
    node.client = always_fails()
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    verdict = node.verdict(job)
    assert verdict.isolated_count == 1
    assert verdict.isolation_denominator == 1


def test_run_records_quality_review_when_harness_loop_runs() -> None:
    from pipeline.extract.repair import InMemoryQualityReviewRecorder

    recorder = InMemoryQualityReviewRecorder()
    node = _node([_char_response()], scorer=pass_scorer(), recorder=recorder)
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    assert len(recorder.records) == 1
    assert recorder.records[0].layer == "delta"
    assert recorder.records[0].stop_reason.value == "pass"


def test_run_registers_entity_name_with_first_seen_reveal() -> None:
    # — extract가 boundary-versioned 표시명 등록(reveal = 첫 등장 회차 as-of-N).
    node = _node([_char_response()])  # 회차 1의 character-graph에서 'Reg'.
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    names = node.registry.names_of("42:character:reg")
    assert len(names) == 1
    assert names[0].display_name == "Reg"
    assert names[0].reveal_episode == 1


def test_run_cross_lane_collision_does_not_corrupt_filler_entity() -> None:
    # 회귀 — 캐논 회차에 필러 표면 동명 confident → 필러 엔티티 origin_lane 파손 0 + 의심 신호.
    from pipeline.extract.vocab import EntityKind
    from pipeline.extract.vocab import Lane as LaneEnum
    from registry.entity import EntityRecord

    node = ExtractNode(
        client=FakeStructuredClient(
            responses=[
                extraction_json(
                    deltas=[raw_delta(entity_kind="character", name="Sable", citations=[cite(4, "Sable")])],
                    reasoning_citations=[cite(4, "Sable watches")],
                )
            ]
        ),
        retries=0,
        source=DictSourceProvider({(42, 1): SAMPLE_LINES}),
        axis=ListAxisProvider([episode_axis(1, lane="canon")]),
        delta_store=InMemoryDeltaStore(),
        registry=InMemoryRegistryStore(),
        selected_blocks=blocks_const("character-graph"),
    )
    # 기존 필러 기원 'Sable' 등록.
    node.registry.upsert_entity(
        EntityRecord(
            entity_id="42:character:sable",
            kind=EntityKind.CHARACTER,
            anime_id=42,
            origin_lane=LaneEnum.FILLER,
            origin_filler_arc_id="silver-mine",
        )
    )
    job = make_spec(anime_id=42)
    sink = CollectingAlertSink()
    ctx, _ = node_context(job, sink)
    node.run(node.plan(job, None)[0], ctx)
    # 필러 엔티티가 캐논으로 덮이지 않았다(origin 보존).
    preserved = node.registry.get_entity("42:character:sable")
    assert preserved.origin_lane is LaneEnum.FILLER
    assert preserved.origin_filler_arc_id == "silver-mine"
    # 교차-레인 충돌 관측 신호(필러 분류 오류 의심).
    markers = sink.of_kind(MarkerKind.ISOLATION)
    assert any("cross-lane" in m.detail for m in markers)


def test_run_injects_config_model_into_client() -> None:
    # 모델 주입 확인(코드 기본값 금지) — ctx.config.models['generation']이 호출에 실린다.
    node = _node([_char_response()])
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    assert node.client.calls[0]["model"] == "gemini-3.5-flash"


# ── 사건 없음 선언 vs 추출 실패 ───────────────────────────────────────
def _absence_response() -> str:
    return extraction_json(
        deltas=[], no_events=True, note="이번 회차 줄거리에 전투 서술이 없다"
    )


def _battle_node(responses, *, episodes=(1,), retries=1) -> ExtractNode:
    return ExtractNode(
        client=FakeStructuredClient(responses=responses),
        retries=retries,
        source=DictSourceProvider({(42, n): SAMPLE_LINES for n in episodes}),
        axis=ListAxisProvider([episode_axis(n) for n in episodes]),
        delta_store=InMemoryDeltaStore(),
        registry=InMemoryRegistryStore(),
        selected_blocks=blocks_const("battle-record"),
    )


def test_declared_absence_finishes_the_unit_without_isolating_it() -> None:
    """'사건 없음'은 정상 종료다 — 격리로 기록하면 진짜 누락이 격리율 뒤에 숨는다(실측)."""
    node = _battle_node([_absence_response()])
    job = make_spec(anime_id=42)
    ctx, sink = node_context(job)
    result = node.run(node.plan(job, None)[0], ctx)
    assert result.isolated is False
    assert result.detail == {"absent": True}
    assert sink.of_kind(MarkerKind.ISOLATION) == []


def test_declared_absence_records_an_empty_version_so_the_unit_counts_as_covered() -> None:
    """빈 버전이 남아야 그 (회차×블록)이 '돌았고 없었다'가 된다 — 미실행과 구분되는 유일한 흔적이다."""
    node = _battle_node([_absence_response()])
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    unit = node.plan(job, None)[0]
    node.run(unit, ctx)
    version = node.delta_store.active_version(42, 1, Block.BATTLE_RECORD)
    assert version is not None
    assert version.facts == ()
    assert node.exists(unit) is True
    assert node.verdict(job).isolated_count == 0


def test_undeclared_empty_extraction_still_isolates_the_unit() -> None:
    """선언 없는 0건은 종전대로 격리다 — 선언이 없으면 '없음'이라고 읽을 근거가 없다."""
    node = _battle_node([extraction_json(deltas=[])])
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    result = node.run(node.plan(job, None)[0], ctx)
    assert result.isolated is True


# ── 빈 회차 요약은 산출물이 아니다 ────────────────────────────────────
_SUMMARY_PIECES = [{"title": "Grief", "description": "Rudeus mourns Paul."}]


def _node_with_active(block: Block, payload: dict) -> tuple[ExtractNode, Unit]:
    """그 블록의 활성 판 하나를 미리 넣은 노드와 그 (회차×블록) 단위 — 하한 전에 저장된 판을 흉내 낸다."""
    node = _node([], blocks=(block.value,))
    node.delta_store.append_version(
        anime_id=42,
        episode_ordinal=1,
        block=block,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[
            DeltaFact(
                block=block,
                kind=DeltaKind.NEW,
                fold_key=f"42:{block.value}:fixture",
                payload=payload,
                citations=(LineCitation(line=1),),
            )
        ],
    )
    return node, node.plan(make_spec(anime_id=42), None)[0]


@pytest.mark.parametrize(
    "payload",
    [
        {"synopsisText": "", "summaryBase": []},
        {"synopsisText": "   ", "summaryBase": _SUMMARY_PIECES},
        {"synopsisText": "Rudeus mourns Paul.", "summaryBase": []},
    ],
    ids=["both-empty", "blank-synopsis", "no-pieces"],
)
def test_exists_treats_an_episode_summary_without_body_as_missing(payload: dict) -> None:
    """빈 본문 판이 활성이면 어느 잡도 그 회차를 다시 뽑지 않았다(실측 — 작품 17 47화 v1).

    산출물 없음으로 보면 러너가 그 단위만 다시 돌린다(완료 기록 + 산출물 부재 = 재실행).
    """
    node, unit = _node_with_active(Block.EPISODE_SUMMARY, payload)
    assert node.exists(unit) is False


def test_exists_keeps_a_filled_episode_summary() -> None:
    node, unit = _node_with_active(
        Block.EPISODE_SUMMARY, {"synopsisText": "Rudeus mourns Paul.", "summaryBase": _SUMMARY_PIECES}
    )
    assert node.exists(unit) is True


def test_exists_ignores_the_summary_body_rule_on_other_blocks() -> None:
    """다른 블록 payload엔 리드 문단·조각 칸이 없다 — 규칙이 번지면 전 블록이 매 잡 다시 뽑힌다."""
    node, unit = _node_with_active(Block.CHARACTER_GRAPH, filled_payload(Block.CHARACTER_GRAPH))
    assert node.exists(unit) is True


# ── 진행 중인 사건 컨텍스트 ───────────────────────────────────────────
def _battle_delta_response(name: str, kind: str = "new", *, concluded: bool | None = None) -> str:
    delta = raw_delta(
        kind=kind,
        entity_kind="battle",
        name=name,
        citations=[cite(1, "guild leader")],
        block="battle-record",
    )
    if concluded is not None:
        delta["payload"] = filled_payload("battle-record")
        for item in delta["payload"]["battle"]:
            item["concluded"] = concluded
    return extraction_json(deltas=[delta], reasoning_citations=[cite(1, "northern gate")])


def _run_all(node: ExtractNode, job) -> list:
    ctx, _ = node_context(job)
    return [node.run(unit, ctx) for unit in node.plan(job, None)]


def test_open_battle_from_an_earlier_episode_is_carried_into_the_next_call() -> None:
    """다음 회차 콜이 열린 전투를 봐야 같은 사건으로 판단하고 종결 delta를 낼 수 있다."""
    node = _battle_node(
        [_battle_delta_response("Skirmish at Shells Town"), _absence_response()], episodes=(1, 2)
    )
    job = make_spec(anime_id=42)
    _run_all(node, job)
    assert "Skirmish at Shells Town (1화 시작 · 마지막 교전 1화)" in node.client.calls[1]["user"]


def test_an_ended_battle_stays_listed_inside_the_window_with_its_closure_marked() -> None:
    """종료로 기록된 전투도 창 안이면 목록에 실린다 — 이르게 찍힌 종료를 다음 회차가 같은 이름으로
    잇는 자리가 이 목록뿐이라, 빼면 같은 전투가 새 카드가 된다. 종료 사실은 표기로 알린다."""
    node = _battle_node(
        [
            _battle_delta_response("Skirmish at Shells Town", concluded=True),
            _absence_response(),
        ],
        episodes=(1, 2),
    )
    job = make_spec(anime_id=42)
    _run_all(node, job)
    assert "Skirmish at Shells Town (1화 시작 · 마지막 교전 1화 · 종료로 기록됨)" in (
        node.client.calls[1]["user"]
    )


def test_open_thread_carries_the_minted_key_without_putting_it_in_the_prompt() -> None:
    """목록의 신원은 민팅된 키지만 프롬프트에는 이름만 간다 — 키 문자열을 보여 주면 모델이 짓는다."""
    node = _battle_node([_battle_delta_response("Skirmish at Shells Town")], episodes=(1, 2))
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    threads = node._open_threads(42, Block.BATTLE_RECORD, 2, job)
    assert [(t.fold_key, t.start_episode) for t in threads] == [
        ("42:battle:skirmish-at-shells-town", 1)
    ]
    assert "42:battle" not in node.client.calls[0]["user"]


# ── 이미 다룬 항목 컨텍스트(주제 키 블록) ─────────────────────────────
def _topic_node(responses, *, block: str, episodes=(1, 2), retries=1) -> ExtractNode:
    return ExtractNode(
        client=FakeStructuredClient(responses=responses),
        retries=retries,
        source=DictSourceProvider({(42, n): SAMPLE_LINES for n in episodes}),
        axis=ListAxisProvider([episode_axis(n) for n in episodes]),
        delta_store=InMemoryDeltaStore(),
        registry=InMemoryRegistryStore(),
        selected_blocks=blocks_const(block),
    )


def _topic_response(title: str, *, block: str) -> str:
    payload = filled_payload(block)
    items = next(iter(payload.values()))
    items[0]["title"] = title
    return extraction_json(
        deltas=[
            raw_delta(
                entity_kind="clue",
                name=title,
                payload=payload,
                citations=[cite(1, "guild leader")],
                block=block,
            )
        ],
        reasoning_citations=[cite(1, "northern gate")],
    )


def test_known_topics_are_scoped_to_the_block_that_produced_them() -> None:
    """과병합 방어 — 다른 블록 항목이 섞이면 단서 자리에 설정 제목이 재사용 후보로 들어온다."""
    node = _topic_node(
        [
            _topic_response("Grand Line", block="world-memo"),
            _topic_response("The One Piece treasure", block="clue-board"),
            _topic_response("Grand Line", block="world-memo"),
            _topic_response("The One Piece treasure", block="clue-board"),
        ],
        block="world-memo",
        episodes=(1, 2),
    )
    node.selected_blocks = blocks_const("world-memo", "clue-board")
    _run_all(node, make_spec(anime_id=42))
    second_round = [c["user"] for c in node.client.calls[2:]]
    world_call = next(c for c in second_round if "world-memo" in c.split("\n")[0])
    clue_call = next(c for c in second_round if "clue-board" in c.split("\n")[0])
    assert "Grand Line (1화)" in world_call
    assert "The One Piece treasure" not in world_call
    assert "The One Piece treasure (1화)" in clue_call
    assert "Grand Line" not in clue_call


def test_known_topic_carries_the_minted_key_without_putting_it_in_the_prompt() -> None:
    """목록의 신원은 민팅된 주제 키지만 프롬프트에는 제목만 간다 — 키를 보여 주면 모델이 짓는다."""
    node = _topic_node(
        [_topic_response("The One Piece treasure", block="clue-board")], block="clue-board"
    )
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    topics = node._known_topics(42, Block.CLUE_BOARD, 2)
    assert [(t.fold_key, t.first_episode) for t in topics] == [
        ("42:clue-board:the-one-piece-treasure", 1)
    ]
    assert "42:clue-board" not in node.client.calls[0]["user"]


def test_minting_sees_the_topic_keys_already_used_by_earlier_episodes() -> None:
    """주제 키도 스냅샷 경유다 — 저장소가 엔티티만 알아 이 합류가 없으면 재사용 관측이 상시 거짓이다."""
    node = _topic_node(
        [_topic_response("The One Piece treasure", block="clue-board")], block="clue-board"
    )
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    topics = node._known_topics(42, Block.CLUE_BOARD, 2)
    assert node._snapshot(42, topics, 2).has_topic_key("42:clue-board:the-one-piece-treasure") is True
    assert node._snapshot(42, (), 2).has_topic_key("42:clue-board:the-one-piece-treasure") is False


def test_known_topics_span_the_store_axis_beyond_the_job_window() -> None:
    """증분 재현 갭 차단 — 목록 모수는 잡 회차 범위가 아니라 저장소의 작품 축이다."""
    store = InMemoryDeltaStore()
    registry = InMemoryRegistryStore()
    onboarding = ExtractNode(
        client=FakeStructuredClient(
            responses=[_topic_response("The One Piece treasure", block="clue-board")]
        ),
        retries=1,
        source=DictSourceProvider({(42, 1): SAMPLE_LINES}),
        axis=ListAxisProvider([episode_axis(1)]),
        delta_store=store,
        registry=registry,
        selected_blocks=blocks_const("clue-board"),
    )
    _run_all(onboarding, make_spec(anime_id=42))
    increment = ExtractNode(
        client=FakeStructuredClient(
            responses=[_topic_response("The stolen map", block="clue-board")]
        ),
        retries=1,
        source=DictSourceProvider({(42, 2): SAMPLE_LINES}),
        axis=ListAxisProvider([episode_axis(2)]),  # 증분 창 — 1화는 잡 축 밖
        delta_store=store,
        registry=registry,
        selected_blocks=blocks_const("clue-board"),
    )
    _run_all(increment, make_spec(anime_id=42))
    assert "The One Piece treasure (1화)" in increment.client.calls[0]["user"]


def _topic_delta(title: str, *, kind: str = "new", continues: str | None = None) -> dict:
    payload = filled_payload("clue-board")
    items = next(iter(payload.values()))
    items[0]["title"] = title
    return raw_delta(
        kind=kind,
        entity_kind="clue",
        name=title,
        payload=payload,
        citations=[cite(1, "guild leader")],
        block="clue-board",
        continues=continues,
    )


def test_known_topics_over_the_limit_keep_the_most_recent(monkeypatch) -> None:
    """상한 초과 시 **최근에 다뤄진** 주제부터 남는다(백스톱 — 정상 경로에선 상한에 안 닿는다).

    종전에는 등장 회차 수(빈도)로 잘랐는데, 그 축은 작품 축 전량을 모수로 삼아야 성립하고
    회차가 쌓일수록 옛 주제를 상한 밖으로 밀어낸다. 지금 후보는 「최근 창 + 이번 회차 언급분」이라
    모수가 이미 좁고, 이 상한은 병리적 폭주를 막는 안전망일 뿐이다.
    """
    responses = [
        extraction_json(
            deltas=[_topic_delta("Alpha Relic"), _topic_delta("Beta Relic"), _topic_delta("Gamma Relic")],
            reasoning_citations=[cite(1, "northern gate")],
        ),
        extraction_json(
            deltas=[_topic_delta("Alpha Relic"), _topic_delta("Beta Relic")],
            reasoning_citations=[cite(1, "northern gate")],
        ),
        extraction_json(
            deltas=[_topic_delta("Alpha Relic")],
            reasoning_citations=[cite(1, "northern gate")],
        ),
    ]
    node = _topic_node(responses, block="clue-board", episodes=(1, 2, 3))
    _run_all(node, make_spec(anime_id=42))
    assert len(node._known_topics(42, Block.CLUE_BOARD, 4)) == 3  # 상한 전엔 전량
    monkeypatch.setattr("pipeline.extract.node.KNOWN_TOPICS_LIMIT", 2)
    topics = node._known_topics(42, Block.CLUE_BOARD, 4)
    assert [t.topic for t in topics] == ["Alpha Relic", "Beta Relic"]  # Gamma(1화가 마지막) 탈락


def test_an_old_topic_stays_reachable_so_it_can_still_be_dissipated() -> None:
    """창 밖·미언급이어도 **아직 소멸되지 않은** 주제는 후보로 남는다 — 소멸의 대상이기 때문이다.

    강화와 소멸이 후보에 요구하는 것이 다르다. 강화는 「이번 회차와 관련 있는 것」이면 되지만,
    소멸(철회·종결)의 대상은 「아직 열려 있는 것」 전부다 — 20화에서 해소되는 2화 단서의 제목이
    20화 줄거리에 문구 그대로 재등장할 이유가 없다. 관련도로만 좁히면 그 단서를 종결시킬 문법이
    사라져(후보 공집합이면 kind가 new뿐이다) 해소된 떡밥이 영영 보드에 남는다.
    """
    node = _topic_node(
        [
            extraction_json(
                deltas=[_topic_delta("Northern Gate")],
                reasoning_citations=[cite(1, "guild leader")],
            )
        ],
        block="clue-board",
        episodes=(1,),
    )
    _run_all(node, make_spec(anime_id=42))
    far = 1 + KNOWN_TOPICS_RECENT_WINDOW + 5  # 최근 창 밖으로 충분히 떨어진 회차
    node.source = DictSourceProvider({(42, far): ["A quiet day with nothing familiar."]})
    assert [t.topic for t in node._known_topics(42, Block.CLUE_BOARD, far)] == ["Northern Gate"]


def test_a_dissipated_topic_drops_out_of_the_candidates() -> None:
    """이미 소멸된 주제는 후보에서 빠진다 — 다시 종결시킬 것도, 이어받을 것도 없다."""
    node = _topic_node(
        [
            extraction_json(
                deltas=[_topic_delta("Northern Gate")],
                reasoning_citations=[cite(1, "guild leader")],
            ),
            extraction_json(
                deltas=[_topic_delta("Northern Gate", kind="dissipate", continues="Northern Gate")],
                reasoning_citations=[cite(1, "guild leader")],
            ),
        ],
        block="clue-board",
        episodes=(1, 2),
    )
    _run_all(node, make_spec(anime_id=42))
    far = 2 + KNOWN_TOPICS_RECENT_WINDOW + 5
    node.source = DictSourceProvider({(42, far): ["A quiet day with nothing familiar."]})
    assert node._known_topics(42, Block.CLUE_BOARD, far) == ()


def _ability_store(anime_id: int = 42) -> InMemoryDeltaStore:
    """1화 도입 + 2화 강화(개명·새 요지)의 능력 delta 체인 — 이미 적은 항목 목록의 재료."""
    from pipeline.extract.delta import DeltaFact
    from pipeline.extract.vocab import DeltaKind, Lane

    def _fact(name: str, desc: str, *, kind: DeltaKind) -> DeltaFact:
        return DeltaFact(
            block=Block.ABILITY_TABLE,
            kind=kind,
            fold_key=f"{anime_id}:ability:nue",
            payload={"rows": [{"ability": name, "description": desc}]},
            citations=(),
        )

    store = InMemoryDeltaStore()
    store.append_version(
        anime_id=anime_id, episode_ordinal=1, block=Block.ABILITY_TABLE,
        lane=Lane.CANON, filler_arc_id=None,
        facts=[_fact("Nue", "A shikigami Megumi summons.", kind=DeltaKind.NEW)],
    )
    store.append_version(
        anime_id=anime_id, episode_ordinal=2, block=Block.ABILITY_TABLE,
        lane=Lane.CANON, filler_arc_id=None,
        facts=[_fact("The Nue", "Now fully summoned in battle.", kind=DeltaKind.STRENGTHEN)],
    )
    return store


def test_known_entries_keep_the_minting_name_and_the_latest_gist() -> None:
    """이름은 키를 민팅한 첫 표기, 요지는 최신 서술이다 — 개명 강화가 이름을 덮으면 키가 갈린다."""
    from pipeline.extract.pure import KnownEntry

    node = ExtractNode(
        client=FakeStructuredClient(responses=[]),
        retries=0,
        source=DictSourceProvider({}),
        axis=ListAxisProvider([]),
        delta_store=_ability_store(),
        registry=InMemoryRegistryStore(),
        selected_blocks=blocks_const("ability-table"),
    )
    entries = node._known_entries(42, Block.ABILITY_TABLE, 3)
    assert entries == (
        KnownEntry(name="Nue", summary="Now fully summoned in battle.", fold_key="42:ability:nue"),
    )
    # 앞선 회차 산출이 없으면 목록도 없다(첫 회차) — 미래 회차 산출은 모수 밖이다.
    assert node._known_entries(42, Block.ABILITY_TABLE, 1) == ()
    # 대상 블록이 아니면 빈 목록이다(능력표 전용 — 전투·인물은 각자 다른 권위).
    assert node._known_entries(42, Block.CLUE_BOARD, 3) == ()


def test_known_topics_inside_the_recent_window_return_even_when_unnamed_in_the_plot() -> None:
    """직전 k화 산출은 줄거리가 이름을 안 써도 후보로 올린다 — 대명사·지시어로 받는 회차가 있다."""
    node = _topic_node(
        [
            extraction_json(
                deltas=[_topic_delta("Northern Gate")],
                reasoning_citations=[cite(1, "guild leader")],
            )
        ],
        block="clue-board",
        episodes=(1,),
    )
    _run_all(node, make_spec(anime_id=42))
    node.source = DictSourceProvider({(42, 2): ["She returned there once more."]})
    assert [t.topic for t in node._known_topics(42, Block.CLUE_BOARD, 2)] == ["Northern Gate"]


def test_a_renamed_entity_keeps_later_mentions_of_its_visible_name() -> None:
    """표시명을 바꾼 엔티티의 이름을 모델이 옮겨 적어도 같은 엔티티로 접힌다. 이름 공개가 늦은 동명
    엔티티는 이 회차에 부를 수 없는 이름이라 후보가 아니다(실측: 「Grisha Yeager」가 공개 회차 48인 새
    키로 접혀 앞 회차의 그리샤를 가렸다)."""
    from registry.entity import EntityName

    from tests.support.extract_builders import entity_record

    response = extraction_json(
        deltas=[
            raw_delta(entity_kind="character", name="Grisha Yeager", citations=[cite(1, "guild leader")])
        ],
        reasoning_citations=[cite(1, "northern gate")],
    )
    node = _node([response])
    for slug, reveal in (("dr-jaeger", 1), ("grisha-yeager", 48)):
        node.registry.upsert_entity(entity_record(f"42:character:{slug}"))
        node.registry.upsert_name(EntityName(f"42:character:{slug}", "Grisha Yeager", reveal))
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)

    version = node.delta_store.active_version(42, 1, Block.CHARACTER_GRAPH)
    assert version.facts[0].fold_key == "42:character:dr-jaeger"
    assert node.client.calls[0]["user"].count("- Grisha Yeager (character)") == 1


def test_a_registry_name_shown_in_the_prompt_passes_the_name_check() -> None:
    """프롬프트에 실린 기존 이름을 옮겨 적은 주체는 원문에 그 토큰이 없어도 이름 검사를 지난다 —
    어휘가 저장소 스냅샷(이름 없음)을 읽던 동안 「기존 항목을 이어받으라」는 지시를 따른 주체가 격리됐다."""
    from registry.entity import EntityName

    from tests.support.extract_builders import entity_record

    response = extraction_json(
        deltas=[
            raw_delta(entity_kind="character", name="Grisha Yeager", citations=[cite(1, "guild leader")])
        ],
        reasoning_citations=[cite(1, "northern gate")],
    )
    node = _node([response])
    node.name_grounding = True
    node.registry.upsert_entity(entity_record("42:character:dr-jaeger"))
    node.registry.upsert_name(EntityName("42:character:dr-jaeger", "Grisha Yeager", 1))
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)

    version = node.delta_store.active_version(42, 1, Block.CHARACTER_GRAPH)
    assert [fact.fold_key for fact in version.facts] == ["42:character:dr-jaeger"]


def test_run_stores_the_delta_without_inline_line_markers_and_keeps_its_citations() -> None:
    """자막 줄거리 입력에서 모델이 인용 줄 번호를 본문(전투 원인·후일담)과 이름에 괄호로 붙여 냈다(황천의
    츠가이 2·3화 실측). 저장되는 사실은 표기를 지운 본문이고, 근거 줄 번호는 인용으로 그대로 남는다."""
    from pipeline.extract.delta import LineCitation

    payload = filled_payload(Block.BATTLE_RECORD)
    payload["battle"][0]["cause"] = (
        "Sable had watched the guild (line 4), and the contract bound Reg's ability (line 3)."
    )
    payload["battle"][0]["aftermath"] = ["Reg left the gate (lines 1-2)."]
    response = extraction_json(
        deltas=[
            raw_delta(
                kind="new",
                entity_kind="battle",
                name="Fire Duel (line 3)",
                payload=payload,
                citations=[cite(3, "binds his ability"), cite(4, "watches from the shadows")],
                block=Block.BATTLE_RECORD,
            )
        ],
        reasoning_citations=[cite(3, "contract binds")],
    )
    node = _node([response], blocks=("battle-record",))
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)

    result = node.run(node.plan(job, None)[0], ctx)

    assert result.isolated is False
    fact = node.delta_store.active_version(42, 1, Block.BATTLE_RECORD).facts[0]
    battle = fact.payload["battle"][0]
    assert battle["cause"] == "Sable had watched the guild, and the contract bound Reg's ability."
    assert battle["aftermath"] == ["Reg left the gate."]
    assert fact.fold_key == "42:battle:fire-duel"  # 이름도 지운 값으로 민팅된다
    assert tuple(fact.citations) == (LineCitation(line=3), LineCitation(line=4))
