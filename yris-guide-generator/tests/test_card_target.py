"""카드 ↔ 사실 대응 — 어드민 값 교정이 화면의 카드 하나를 지목하는 축.

뷰 본문에는 접기 키를 실을 수 없어(FE 뷰 계약 10종이 전부 미선언 필드를 거부한다) 대응을 payload
밖에 따로 낸다. 이 스위트가 지키는 것은 셋이다: **뷰 위치와 사실 위치가 갈린다**(병합이 여러 사실의
배열을 이어 붙이므로 뷰의 세 번째 카드가 어떤 사실의 첫 항목일 수 있다) · **표시가 게시본으로 새지
않는다** · **고칠 수 없는 필드는 목록에 없다**(코드가 채우는 값과 엔티티 참조).
"""

from __future__ import annotations

import pytest
from pipeline.materialize.card_target import (
    SOURCE_MARK,
    CardTarget,
    editable_fields,
    harvest,
    mark_payload,
    remap_targets,
    targets_of,
    targets_payload,
)
from pipeline.materialize.models import BLOCK_ABILITY_TABLE, BLOCK_CHARACTER_GRAPH, ViewKey
from pipeline.materialize.node import gate_prefix, merge_cores
from pipeline.materialize.resolve import Resolver

from tests.support.materialize import InMemoryMaterializeRepo, delta, entity_name

CLUE = "clue-board"
CHARACTER = "character-graph"


def _clue_fact(title: str) -> dict:
    return {"clue": [{"title": title, "description": f"{title} 본문", "episodeNumber": 1}]}


def test_view_path_and_fact_path_diverge_after_merging_several_facts() -> None:
    """병합이 배열을 이어 붙이므로 뷰의 두 번째 카드가 **다른 사실의 첫 항목**이다."""
    first = mark_payload(_clue_fact("첫 단서"), fold_key="a:clue-board:first", episode_ordinal=1)
    second = mark_payload(_clue_fact("둘째 단서"), fold_key="a:clue-board:second", episode_ordinal=2)

    core = merge_cores([first, second])
    targets = harvest(core, CLUE)

    assert [t.view_path for t in targets] == ["clue.0", "clue.1"]
    assert [t.fact_path for t in targets] == ["clue.0", "clue.0"]
    assert [t.fold_key for t in targets] == ["a:clue-board:first", "a:clue-board:second"]
    assert [t.episode_ordinal for t in targets] == [1, 2]


def test_harvest_removes_every_source_mark_from_the_core() -> None:
    """표시가 남으면 번역기·게이트를 타고 게시본까지 흘러간다 — 수거와 제거가 한 호출인 이유."""
    core = merge_cores([mark_payload(_clue_fact("단서"), fold_key="k", episode_ordinal=1)])

    harvest(core, CLUE)

    assert SOURCE_MARK not in str(core)


def test_marks_reach_nested_items_so_relations_can_be_targeted() -> None:
    """관계선은 별개 사실이 아니라 인물 항목 안에 중첩돼 있다 — 표시가 그 깊이까지 가야 지목된다."""
    payload = {
        "characters": [
            {
                "entityId": "e1",
                "description": "설명",
                "subDescription": "부연",
                "relations": [{"characterEntityId": "e2", "description": "관계 설명"}],
            }
        ]
    }
    core = merge_cores([mark_payload(payload, fold_key="a:character-graph:e1", episode_ordinal=3)])

    targets = harvest(core, CHARACTER)

    assert "characters.0.relations.0" in {t.fact_path for t in targets}


def test_editable_fields_exclude_code_owned_and_entity_reference_fields() -> None:
    """좌표·색은 코드가 채우고 참조는 신원이라 사람이 고칠 값이 아니다 — 다음 물질화가 다시 덮는다."""
    item = {
        "entityId": "e1",
        "description": "설명",
        "color": "#fff",
        "x": 1,
        "groupTag": "해적",
    }

    assert editable_fields(CHARACTER, "characters", item) == ("description", "groupTag")


def test_editable_fields_omit_names_that_the_fact_does_not_actually_carry() -> None:
    """계약에만 있고 사실에는 없는 필드를 실으면, 고른 필드가 아무것도 안 덮고 새 키만 는다.

    인물 이름 슬롯이 그 자리다 — 민팅이 참조로 치환해서 사실에는 남지 않는다.
    """
    relation = {"characterEntityId": "e2", "description": "관계 설명"}

    fields = editable_fields(CHARACTER, "characters.relations", relation)

    assert "characterName" not in fields
    assert fields == ("description",)


@pytest.mark.parametrize(
    "unknown_path",
    ["없는배열", "characters.없는필드"],
    ids=["unknown-array", "unknown-nested"],
)
def test_editable_fields_are_empty_for_a_path_outside_the_block_vocabulary(unknown_path) -> None:
    """어휘 밖 경로는 빈 목록이다 — 모르는 자리를 「전부 고칠 수 있다」로 읽지 않는다(보수 방향)."""
    assert editable_fields(CHARACTER, unknown_path, {"description": "값"}) == ()


def test_stored_targets_survive_a_round_trip_through_the_storage_shape() -> None:
    """저장 형태를 거쳐도 지목이 같아야 한다 — 어드민이 읽는 값이 이 왕복의 끝이다."""
    target = CardTarget(
        view_path="clue.1",
        fold_key="a:clue-board:second",
        fact_path="clue.0",
        episode_ordinal=2,
        editable_fields=("title", "description"),
    )

    assert targets_of(targets_payload([target])) == (target,)


def test_stored_targets_sort_numeric_path_segments_as_numbers() -> None:
    """문자열 정렬이면 10번 카드가 2번 앞에 선다 — 화면 순서와 어긋난다."""
    made = [
        CardTarget(view_path=f"clue.{n}", fold_key=f"k{n}", fact_path="clue.0", episode_ordinal=1,
                   editable_fields=())
        for n in (10, 2, 1)
    ]

    assert [row["view_path"] for row in targets_payload(made)] == ["clue.1", "clue.2", "clue.10"]


def test_stored_targets_drop_rows_that_lost_their_fold_key() -> None:
    """접기 키 없는 원소는 지목이 아니다 — 옛 행·형태 위반을 조용히 통과시키지 않는다."""
    assert targets_of([{"view_path": "clue.0"}, "문자열", None]) == ()


# ── resolve 드롭 뒤의 게시본 좌표 ─────────────────────────────────────
def _target(view_path: str) -> CardTarget:
    return CardTarget(
        view_path=view_path, fold_key=view_path, fact_path="", episode_ordinal=1, editable_fields=()
    )


def test_remap_targets_follows_moves_and_drops_targets_of_dropped_items() -> None:
    """가장 긴 접두로 맞춘다 — 관계선 자리는 노드 이동을 이미 담고, 적히지 않은 깊이는 부모를 따른다."""
    moves = {
        "characters.0": "characters.0",
        "characters.1": None,
        "characters.2": "characters.1",
        "characters.2.relations.0": None,
        "characters.2.relations.1": "characters.1.relations.0",
    }
    targets = [
        _target(p)
        for p in (
            "characters.0",
            "characters.1",
            "characters.1.relations.0",
            "characters.2",
            "characters.2.relations.0",
            "characters.2.relations.1",
            "characters.3",
        )
    ]

    moved = remap_targets(targets, moves)

    assert [(t.fold_key, t.view_path) for t in moved] == [
        ("characters.0", "characters.0"),
        ("characters.2", "characters.1"),
        ("characters.2.relations.1", "characters.1.relations.0"),
        ("characters.3", "characters.3"),  # 이동 기록 밖 경로는 그대로
    ]


def test_remap_targets_only_touches_targets_under_the_lane_prefix() -> None:
    """오버레이 레인 대응은 그 레인 카드에만 — 메인 카드가 오버레이 드롭에 끌려가지 않는다."""
    moves = {"characters.0": None, "characters.1": "characters.0"}
    targets = [_target("characters.1"), _target("filler_overlay.view.characters.1")]

    moved = remap_targets(targets, moves, prefix="filler_overlay.view.")

    assert [t.view_path for t in moved] == ["characters.1", "filler_overlay.view.characters.0"]


def _graph_fact(entity_id: str, *relations: str) -> dict:
    return {
        "characters": [
            {
                "entityId": entity_id,
                "description": f"About {entity_id}.",
                "relations": [
                    {"characterEntityId": t, "description": f"{entity_id} and {t}"} for t in relations
                ],
            }
        ]
    }


def _gated_targets(block: str, facts: list[tuple[str, dict]], revealed: tuple[str, ...]):
    """사실 → 표시 → 병합 → 수거 → resolve(gate_prefix) → 게시본 좌표 지목. (게시 core, 지목)."""
    core = merge_cores(
        [mark_payload(payload, fold_key=key, episode_ordinal=1) for key, payload in facts]
    )
    targets = harvest(core, block)
    resolver = Resolver(
        boundary_n=5,
        lang="en",
        names=[entity_name(e, e.title(), reveal=1, lang="en") for e in revealed],
    )
    gated = gate_prefix(core, block=block, resolver=resolver, masked_surfaces=())
    return gated.core, remap_targets(targets, gated.moves)


def test_card_after_an_unrevealed_node_points_at_the_node_with_the_same_content() -> None:
    """미공개 노드 하나가 빠지면 뒤 노드가 당겨진다 — 카드도 같이 옮겨 가야 이웃 노드를 안 가리킨다.

    실측: 노드 10개 관계도에 카드 11장, 격리 노드 뒤 카드가 전부 한 칸씩 밀려 있었다.
    """
    facts = [(e, _graph_fact(e)) for e in ("alpha", "beta", "gamma", "delta")]

    core, targets = _gated_targets(CHARACTER, facts, revealed=("alpha", "gamma", "delta"))

    nodes = core["characters"]
    assert [t.fold_key for t in targets] == ["alpha", "gamma", "delta"]
    for target in targets:
        index = int(target.view_path.split(".")[1])
        assert nodes[index]["name"] == target.fold_key.title()
        assert nodes[index]["description"] == f"About {target.fold_key}."


def test_relation_cards_follow_the_relations_dropped_inside_a_kept_node() -> None:
    """남은 노드 안에서도 미노출 대상으로의 관계선이 빠진다 — 뒤 관계선 카드가 그 자리를 따라간다."""
    facts = [
        ("alpha", _graph_fact("alpha")),
        ("beta", _graph_fact("beta")),
        ("gamma", _graph_fact("gamma", "beta", "alpha")),
    ]

    core, targets = _gated_targets(CHARACTER, facts, revealed=("alpha", "gamma"))

    relation_cards = [t for t in targets if ".relations." in t.view_path]
    assert [t.view_path for t in relation_cards] == ["characters.1.relations.0"]
    (edge,) = core["characters"][1]["relations"]
    assert edge == {"description": "gamma and alpha", "characterName": "Alpha"}


def test_ability_cards_follow_the_rows_dropped_for_an_unrevealed_user() -> None:
    """능력표도 미노출 사용자의 행이 빠지면 뒤 행이 당겨진다 — 같은 대응으로 옮긴다."""
    facts = [
        (e, {"rows": [{"userEntityId": e, "ability": f"{e} power", "description": ""}]})
        for e in ("alpha", "beta", "gamma")
    ]

    core, targets = _gated_targets(BLOCK_ABILITY_TABLE, facts, revealed=("alpha", "gamma"))

    assert [(t.fold_key, t.view_path) for t in targets] == [("alpha", "rows.0"), ("gamma", "rows.1")]
    assert core["rows"][1]["ability"] == "gamma power"


def _graph_repo(names) -> InMemoryMaterializeRepo:
    rows = [
        delta(
            f"d-{e}",
            block=BLOCK_CHARACTER_GRAPH,
            n=1,
            fold_key=f"42:character-graph:{e}",
            entity_ids=(e,),
            payload={
                "characters": [
                    {
                        "entityId": e,
                        "description": f"About {e}.",
                        "subDescription": [],
                        "alias": "",
                        "groupTag": [],
                        "relations": [],
                    }
                ]
            },
        )
        for e in ("alpha", "beta", "gamma", "delta")
    ]
    return InMemoryMaterializeRepo(deltas=rows, names=list(names))


def _assembled_graph(revealed: tuple[str, ...]):
    from tests.test_card_sources import _assemble

    repo = _graph_repo(entity_name(e, e.title(), reveal=1, lang="en") for e in revealed)
    return _assemble(repo, ViewKey(42, 3, "en", BLOCK_CHARACTER_GRAPH)).record


def test_published_node_count_matches_the_mapped_character_cards() -> None:
    """불변식 — 다른 차이가 없으면 게시본 노드 수 = 노드 카드 수, 카드 i는 노드 i의 사실을 가리킨다.

    원천 스냅샷은 resolve 앞 좌표 그대로다 — 번역 판이 자기 언어의 resolve 대응으로 다시 옮긴다.
    """
    record = _assembled_graph(revealed=("alpha", "gamma", "delta"))

    nodes = record.payload["view"]["characters"]
    node_cards = [t for t in record.card_targets if t.view_path.count(".") == 1]
    assert len(node_cards) == len(nodes) == 3
    for target in node_cards:
        node = nodes[int(target.view_path.split(".")[1])]
        assert target.fold_key == f"42:character-graph:{node['name'].lower()}"
    snapshot_paths = [t["view_path"] for t in record.source_snapshot["card_targets"]]
    assert snapshot_paths == [f"characters.{i}" for i in range(4)]


def test_translated_view_maps_cards_through_its_own_language_drops() -> None:
    """번역 판은 스냅샷(resolve 앞 좌표)을 자기 언어 resolve 대응으로 옮긴다 — 언어마다 빠지는 노드가
    다르다."""
    from pipeline.materialize.localize import Localizer
    from pipeline.materialize.node import RenderPrompts, assemble_translated_view

    from tests.support.materialize import FixtureLlm
    from tests.test_card_sources import _MODEL_ID, _assemble, _config

    everyone = ("alpha", "beta", "gamma", "delta")
    repo = _graph_repo(
        [entity_name(e, e.title(), reveal=1, lang="en") for e in everyone]
        + [entity_name(e, f"{e}-ko", reveal=1, lang="ko") for e in ("alpha", "gamma", "delta")]
    )
    _assemble(repo, ViewKey(42, 3, "en", BLOCK_CHARACTER_GRAPH))
    localizer = Localizer(FixtureLlm(default="번역:"), model="gemini-3.5-flash")

    record = assemble_translated_view(
        ViewKey(42, 3, "ko", BLOCK_CHARACTER_GRAPH),
        repo=repo,
        config=_config(),
        localizer=localizer,
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
    ).record

    nodes = record.payload["view"]["characters"]
    assert [(t.view_path, t.fold_key.rsplit(":", 1)[1]) for t in record.card_targets] == [
        (f"characters.{i}", node["name"].removesuffix("-ko")) for i, node in enumerate(nodes)
    ]
    assert len(nodes) == 3
