"""능력 사용 기록 — 새 사실 없이 이번 회차에 쓰인 기존 능력이 「이번 회차 능력」으로 능력표에 실린다.

추출은 새 사실이 있을 때만 delta를 낸다. 그래서 이미 아는 능력이 이번 회차에 또 쓰였는데 새로
적을 것이 없으면 어디에도 「이번 회차에 나왔다」가 남지 않았고, 물질화의 최근 창은 delta가 나온
능력만 담아 그 회차 능력표에 그 회차 능력이 빠졌다(실측: 능력 조각 0건 회차). 네 고리를 잰다 —
응답 채널(스키마·파서) → 노드 영속(사용 기록) → 관련도 최근성 축 → 뷰 조립.
"""

from __future__ import annotations

import json

import pytest
from pipeline.extract.errors import SchemaViolation
from pipeline.extract.node import ExtractNode
from pipeline.extract.schema import delta_output_schema, parse_extraction
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block
from pipeline.materialize.models import BLOCK_ABILITY_TABLE
from pipeline.materialize.relevance import SHARED_RELEVANCE
from registry.store import InMemoryRegistryStore

from tests.support.builders import make_spec
from tests.support.extract_builders import (
    SAMPLE_LINES,
    DictSourceProvider,
    FakeStructuredClient,
    ListAxisProvider,
    blocks_const,
    cite,
    episode_axis,
    extraction_json,
    filled_payload,
    node_context,
    raw_delta,
)
from tests.support.materialize import delta
from tests.test_view_limits import _ability, _config, _graph_repo, _view

ANIME = 42


# ── 응답 채널 ─────────────────────────────────────────────────────────
def test_schema_opens_a_closed_used_known_channel_only_when_known_names_exist() -> None:
    """자유 문자열이면 목록 밖 이름이 섞여 어느 키로도 해소되지 않는다.

    열거로 닫고, 목록이 없으면 채널도 없다."""
    with_names = delta_output_schema(Block.ABILITY_TABLE, known_names=("Nue", "Nue", " ", "Cursed Speech"))
    used = with_names["properties"]["used_known"]
    assert used["items"]["enum"] == ["Nue", "Cursed Speech"]
    assert "used_known" in with_names["required"]
    assert "used_known" not in delta_output_schema(Block.ABILITY_TABLE)["properties"]


def test_parse_keeps_only_listed_names_and_rejects_a_malformed_channel() -> None:
    """목록 밖 이름은 버리고(순서 보존·중복 제거), 배열이 아닌 값은 응답 형식 위반이다."""
    raw = {
        "reasoning": {"citations": [], "note": "no new facts"},
        "deltas": [],
        "no_events": True,
        "used_known": ["Nue", "Ghost", "Nue", "Cursed Speech"],
    }
    parsed = parse_extraction(raw, Block.ABILITY_TABLE, known_names=("Nue", "Cursed Speech"))
    assert parsed.used_known == ("Nue", "Cursed Speech")
    assert parse_extraction(raw, Block.ABILITY_TABLE).used_known == ()  # 목록 없음 = 채널 없음
    with pytest.raises(SchemaViolation, match="used_known"):
        parse_extraction({**raw, "used_known": "Nue"}, Block.ABILITY_TABLE, known_names=("Nue",))


# ── 노드 영속 ─────────────────────────────────────────────────────────
def _ability_delta(name: str) -> str:
    delta_raw = raw_delta(
        kind="new",
        entity_kind="ability",
        name=name,
        citations=[cite(1, "guild leader")],
        block="ability-table",
    )
    # 이미 적은 항목 목록은 행의 능력 이름에서 나온다 — 행이 비면 목록도 비어 사용 채널이 안 열린다.
    delta_raw["payload"] = filled_payload("ability-table")
    for row in delta_raw["payload"]["rows"]:
        row["ability"] = name
    return extraction_json(deltas=[delta_raw], reasoning_citations=[cite(1, "northern gate")])


def _used_only_response(*names: str) -> str:
    return json.dumps(
        {
            "reasoning": {"citations": [{"line": 1, "quote": "guild leader"}], "note": "used again"},
            "deltas": [],
            "no_events": True,
            "used_known": list(names),
        }
    )


def _ability_node(responses, *, episodes=(1, 2)) -> ExtractNode:
    return ExtractNode(
        client=FakeStructuredClient(responses=responses),
        retries=1,
        source=DictSourceProvider({(ANIME, n): SAMPLE_LINES for n in episodes}),
        axis=ListAxisProvider([episode_axis(n) for n in episodes]),
        delta_store=InMemoryDeltaStore(),
        registry=InMemoryRegistryStore(),
        selected_blocks=blocks_const("ability-table"),
    )


def test_node_records_a_usage_mark_for_a_known_ability_reported_without_new_facts() -> None:
    """2화 응답이 delta 없이 「Nue를 썼다」고만 보고하면 그 키의 사용 기록에 2화가 남는다."""
    node = _ability_node([_ability_delta("Nue"), _used_only_response("Nue")])
    job = make_spec(anime_id=ANIME)
    ctx, _ = node_context(job)
    for unit in node.plan(job, None):
        node.run(unit, ctx)
    assert node.delta_store.usage_marks(ANIME, Block.ABILITY_TABLE) == {f"{ANIME}:ability:nue": (2,)}
    # 프롬프트는 사용 보고 지시를 싣고 키는 싣지 않는다.
    user = node.client.calls[1]["user"]
    assert "used_known" in user
    assert f"{ANIME}:ability" not in user


def test_node_replaces_the_usage_marks_of_an_episode_on_re_extraction() -> None:
    """같은 회차를 다시 뽑으면 그 회차 기록은 통째로 교체된다 — 옛 보고가 남지 않는다."""
    store = InMemoryDeltaStore()
    store.record_usage_marks(ANIME, 2, Block.ABILITY_TABLE, ["a:x", "a:y"])
    store.record_usage_marks(ANIME, 3, Block.ABILITY_TABLE, ["a:x"])
    store.record_usage_marks(ANIME, 2, Block.ABILITY_TABLE, ["a:y"])
    assert store.usage_marks(ANIME, Block.ABILITY_TABLE) == {"a:x": (3,), "a:y": (2,)}
    store.record_usage_marks(ANIME, 2, Block.ABILITY_TABLE, [])
    assert store.usage_marks(ANIME, Block.ABILITY_TABLE) == {"a:x": (3,)}


# ── 관련도 최근성 축 ──────────────────────────────────────────────────
def test_relevance_pins_a_candidate_whose_usage_mark_falls_in_the_recent_window() -> None:
    """delta 좌표는 1화지만 5화에 쓰인 능력은 최근 창(5화)에 든다 — 축을 안 주면 좌표대로 밀린다."""
    current = delta("cur", block=BLOCK_ABILITY_TABLE, n=5)
    used = delta("old-used", block=BLOCK_ABILITY_TABLE, n=1)
    other = delta("old-other", block=BLOCK_ABILITY_TABLE, n=4)
    marks = {"old-used": (5,)}

    def recency_of(d):
        return max([d.max_episode_touched, *marks.get(d.fold_key, ())])

    plain = SHARED_RELEVANCE.select(
        [current, used, other], boundary_n=5, k=2, similarity_threshold=0.0, recent_window=1
    )
    assert [d.delta_id for d in plain] == ["cur", "old-other"]
    with_marks = SHARED_RELEVANCE.select(
        [current, used, other],
        boundary_n=5,
        k=2,
        similarity_threshold=0.0,
        recent_window=1,
        recency_of=recency_of,
    )
    assert {d.delta_id for d in with_marks} == {"cur", "old-used"}


# ── 뷰 조립 ───────────────────────────────────────────────────────────
def test_ability_view_carries_an_ability_used_this_episode_without_a_new_delta() -> None:
    """1화 능력이 5화에 새 사실 없이 쓰였으면 5화 능력표에 실린다 — 사용 기록이 최근 창을 세운다."""
    repo = _graph_repo(
        [
            _ability("a1", n=1, users=("e1",)),
            _ability("a2", n=2, users=("e2",)),
            _ability("a5", n=5, users=("e5",)),
        ]
    )
    config = _config(relevance_k=2, relevance_recent_window=1, relevance_similarity_threshold=1.01)
    without = _view(repo, block=BLOCK_ABILITY_TABLE, boundary_n=5, config=config)
    # 이번 회차 delta(a5)가 맨 위, 나머지는 최근 사용 회차 내림차순 — 관련도 delta 상한은 더 이상
    # 능력표를 통제하지 않는다(행 예산은 ability_row_limit).
    assert [row["ability"] for row in without["rows"]] == ["능력a5", "능력a2", "능력a1"]
    repo.usage_rows[(ANIME, BLOCK_ABILITY_TABLE)] = {"ability:a1": (5,)}
    with_marks = _view(repo, block=BLOCK_ABILITY_TABLE, boundary_n=5, config=config)
    # 5화에 쓰인 a1이 「이번 회차 사용」으로 a2보다 앞선다.
    assert [row["ability"] for row in with_marks["rows"]] == ["능력a5", "능력a1", "능력a2"]
    # 미래 회차 기록은 as-of-N 밖이다 — 4화 뷰는 5화 사용 기록을 못 보고 최근 사용 회차 순 그대로다.
    at_4 = _view(repo, block=BLOCK_ABILITY_TABLE, boundary_n=4, config=config)
    assert [row["ability"] for row in at_4["rows"]] == ["능력a2", "능력a1"]
