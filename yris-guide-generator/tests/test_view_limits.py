"""구조화 블록 노출 상한 + 06 최신순·상한 — LLM 무관여 결정적 절단.

프로즈 3블록은 압축이 맡지만(`test_materialize_compaction`), 나머지 블록은 압축할 산문이 없다.
여기서 보는 것은 **값이 config에서 오고 절단이 결정적이라는 것** — 같은 입력이 같은 뷰를 낸다.
상한은 게이트 **앞**에서 걸린다: 실리지 않을 항목을 마스킹·번역까지 태우면 비용도 크고 게시본에
없는 문자열이 마스킹 관측 스탬프에 잡힌다.
"""

from __future__ import annotations

from pipeline.materialize.config import MaterializeConfig
from pipeline.materialize.limits import (
    card_axes,
    compaction_groups,
    semantic_groups,
    summary_fragment_advisory,
)
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import (
    BLOCK_ABILITY_TABLE,
    BLOCK_BATTLE_RECORD,
    BLOCK_CHARACTER_GRAPH,
    BLOCK_DEDUCTION_BOARD,
    BLOCK_EPISODE_SUMMARY,
    BLOCK_MUSIC_RELEASES,
    BLOCK_SEASON_SUMMARY,
    BLOCK_TIMELINE,
    ViewKey,
)
from pipeline.materialize.node import RenderPrompts, assemble_view
from pipeline.materialize.schema_registry import fe_view_schema, validate_view

from tests.support.materialize import (
    FixtureLlm,
    InMemoryMaterializeRepo,
    delta,
    entity_name,
    song_link,
)

ANIME = 42
_MODEL_ID = (("generation", "gemini-3.5-flash"), ("scoring", "gemini-3.1-pro"))


def _config(**kw) -> MaterializeConfig:
    base = {
        "relevance_k": 50,
        "relevance_similarity_threshold": 0.0,
        "relevance_recent_window": 1,
        "relevance_item_cap": 12,
        "relevance_episode_item_cap": 2,
        "relevance_similarity_reserve": 4,
        "timeline_window_episodes": 4,
        "strengthen_merge_cap": 4,
        "compaction_min_items": 6,
        "ability_description_max_chars": 400,
        "compaction_max_cards": 5,
        "compaction_cards_per_episode": 2,
        "battle_recent_limit": 3,
        "deduction_column_total": 12,
        "relation_node_target": 14,
        "music_release_limit": 20,
        "k_view": 2,
        "semantic_clean_sample_rate": 0.1,
        "semantic_enabled": False,
        "cast_match_ratio_min": 0.5,
        "compaction_semantic_threshold": 0.75,
        "compaction_semantic_max_group": 4,
        "compaction_semantic_max_chars": 1000,
        "compaction_card_max_chars": 600,
        "compaction_card_target_chars": 480,
        "ability_row_limit": 12,
        "battle_open_window_episodes": 4,
    }
    base.update(kw)
    return MaterializeConfig(**base)


def _view(repo, *, block, boundary_n=50, config=None, names=None):
    outcome = assemble_view(
        ViewKey(ANIME, boundary_n, "en", block),
        repo=repo,
        config=config or _config(),
        localizer=Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize="p1"),
    )
    assert outcome.record.isolation_marker is None, outcome.projection_errors
    return outcome.record.payload["view"]


# ── 08 전투 최신 N건 ─────────────────────────────────────────────────
def _battle(delta_id: str, *, n: int) -> object:
    return delta(
        delta_id,
        block=BLOCK_BATTLE_RECORD,
        n=n,
        fold_key=f"battle:{delta_id}",
        payload={
            "battle": [
                {
                    "title": f"전투{n}",
                    "titleSub": "",
                    "place": "",
                    "cause": "",
                    "sidesLabel": "",
                    "sides": [],
                    "result": "",
                    "aftermath": [],
                }
            ],
            "note": "",
        },
    )


def test_battle_record_keeps_only_the_most_recent_cards() -> None:
    repo = InMemoryMaterializeRepo(deltas=[_battle(f"b{n}", n=n) for n in (1, 3, 5, 7, 9)])
    view = _view(repo, block=BLOCK_BATTLE_RECORD)
    assert [card["title"] for card in view["battle"]] == ["전투5", "전투7", "전투9"]


def test_battle_limit_comes_from_config_not_from_code() -> None:
    repo = InMemoryMaterializeRepo(deltas=[_battle(f"b{n}", n=n) for n in (1, 3, 5, 7, 9)])
    view = _view(repo, block=BLOCK_BATTLE_RECORD, config=_config(battle_recent_limit=1))
    assert [card["title"] for card in view["battle"]] == ["전투9"]


# ── 09 추론보드 열 합계 ──────────────────────────────────────────────
def test_deduction_board_bounds_the_total_across_columns_not_each_column() -> None:
    columns = {
        name: [{"title": f"{name}{index}", "detail": "d"} for index in range(6)]
        for name in ("fact", "evidence", "inference", "suspicion")
    }
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_DEDUCTION_BOARD, n=1, payload={"columns": columns})]
    )
    view = _view(repo, block=BLOCK_DEDUCTION_BOARD, config=_config(deduction_column_total=10))
    total = sum(len(items) for items in view["columns"].values())
    assert total == 10
    # 라운드로빈 배분 — 한 열이 다른 열을 굶기지 않는다(3·3·2·2).
    assert sorted(len(items) for items in view["columns"].values()) == [2, 2, 3, 3]
    assert view["meta"] == {name: len(items) for name, items in view["columns"].items()}


def test_deduction_board_keeps_the_newest_entries_of_each_column() -> None:
    columns = {
        name: [{"title": f"{name}{index}", "detail": "d"} for index in range(4)]
        for name in ("fact", "evidence", "inference", "suspicion")
    }
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_DEDUCTION_BOARD, n=1, payload={"columns": columns})]
    )
    view = _view(repo, block=BLOCK_DEDUCTION_BOARD, config=_config(deduction_column_total=4))
    assert [item["title"] for item in view["columns"]["fact"]] == ["fact3"]


def test_deduction_board_under_the_total_is_untouched() -> None:
    columns = {
        name: [{"title": name, "detail": "d"}] for name in ("fact", "evidence", "inference", "suspicion")
    }
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_DEDUCTION_BOARD, n=1, payload={"columns": columns})]
    )
    view = _view(repo, block=BLOCK_DEDUCTION_BOARD)
    assert sum(len(items) for items in view["columns"].values()) == 4


def test_deduction_board_drops_cards_without_detail_before_the_total() -> None:
    """본문 칸이 빈 카드는 합계 배분 전에 빠진다 — 제목만 있는 카드가 칸을 차지해 내용 카드를 밀지 않는다.

    체인소 맨 2화 추출 콜 하나가 제목뿐인 카드 8장을 냈고, 그 카드들이 12칸 중 8칸을 차지했다. 공백뿐인
    본문·본문 키 부재·문자열 아닌 본문 모두 빈 칸이다. 빠진 뒤 남은 카드는 합계 안이면 그대로 실린다.
    """
    columns = {
        "fact": [
            {"title": "Makima's True Nature"},
            {"title": "Disposal Threat", "detail": "   "},
            {"title": "Contract", "detail": "Denji agrees to work for Makima."},
        ],
        "evidence": [{"title": "Scent", "detail": None}],
        "inference": [{"title": "Plan", "detail": "Makima wants to use Denji."}],
        "suspicion": [{"title": "New Goal", "detail": ""}],
    }
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_DEDUCTION_BOARD, n=1, payload={"columns": columns})]
    )
    view = _view(repo, block=BLOCK_DEDUCTION_BOARD)
    assert {name: [item["title"] for item in items] for name, items in view["columns"].items()} == {
        "fact": ["Contract"],
        "evidence": [],
        "inference": ["Plan"],
        "suspicion": [],
    }
    assert view["meta"] == {"fact": 1, "evidence": 0, "inference": 1, "suspicion": 0}


def test_deduction_board_empty_cards_do_not_take_slots_from_cards_with_detail() -> None:
    """빈 카드가 최신 쪽에 몰려 있어도 상한이 그 자리를 내용 카드로 채운다(빈 카드가 칸을 먹지 않는다)."""
    full = [{"title": f"fact{index}", "detail": "d"} for index in range(3)]
    empty = [{"title": f"empty{index}"} for index in range(3)]
    repo = InMemoryMaterializeRepo(
        deltas=[
            delta(
                "d1",
                block=BLOCK_DEDUCTION_BOARD,
                n=1,
                payload={
                    "columns": {"fact": full + empty, "evidence": [], "inference": [], "suspicion": []}
                },
            )
        ]
    )
    view = _view(repo, block=BLOCK_DEDUCTION_BOARD, config=_config(deduction_column_total=2))
    assert [item["title"] for item in view["columns"]["fact"]] == ["fact1", "fact2"]


# ── 10 능력표 행 상한 ────────────────────────────────────────────────
def test_ability_table_rows_are_bounded_by_the_row_limit_not_the_relevance_delta_cap() -> None:
    """10 능력표의 행 수 통제는 행 상한(ability_row_limit) 하나다 — 관련도 delta 상한(relevance_k)은
    이 블록을 더 이상 통제하지 않는다(우선순위 선별이 행 예산을 직접 채운다). 등장 근거가 없으면
    최근 사용 회차 내림차순으로 채운다."""
    deltas = [
        delta(
            f"a{n}",
            block=BLOCK_ABILITY_TABLE,
            n=n,
            fold_key=f"ability:{n}",
            payload={"rows": [{"user": f"사용자{n}", "ability": f"능력{n}", "description": ""}]},
        )
        for n in range(1, 8)
    ]
    repo = InMemoryMaterializeRepo(deltas=deltas)
    view = _view(repo, block=BLOCK_ABILITY_TABLE, config=_config(relevance_k=3, ability_row_limit=4))
    assert [row["ability"] for row in view["rows"]] == ["능력7", "능력6", "능력5", "능력4"]


# ── 02 관계도 노드 목표 ──────────────────────────────────────────────
def _character(entity_id: str, *, relations=()) -> dict:
    return {
        "entityId": entity_id,
        "alias": "",
        "groupTag": [],
        "description": "",
        "subDescription": [],
        "relations": [
            {"characterEntityId": t, "typeTag": ["동료"], "lineTag": "Neutral", "description": ""}
            for t in relations
        ],
    }


def _graph_repo(deltas) -> InMemoryMaterializeRepo:
    names = [entity_name(f"e{index}", f"인물{index}", reveal=1, lang="en") for index in range(30)]
    return InMemoryMaterializeRepo(deltas=deltas, names=names)


def test_relation_graph_seeds_the_recent_window_and_fills_with_one_hop() -> None:
    # 최근 창 인물 1명 + 그 인물의 1-hop 대상만 남는다(목표 3) — 무관한 과거 인물은 빠진다.
    recent = delta(
        "r1",
        block=BLOCK_CHARACTER_GRAPH,
        n=10,
        fold_key="char:e0",
        payload={"characters": [_character("e0", relations=("e1",))]},
    )
    old = [
        delta(
            f"o{index}",
            block=BLOCK_CHARACTER_GRAPH,
            n=1,
            fold_key=f"char:e{index}",
            payload={"characters": [_character(f"e{index}")]},
        )
        for index in range(1, 5)
    ]
    view = _view(
        _graph_repo([*old, recent]),
        block=BLOCK_CHARACTER_GRAPH,
        boundary_n=10,
        config=_config(relation_node_target=3, relevance_recent_window=2),
    )
    assert {char["name"] for char in view["characters"]} == {"인물0", "인물1"}


def test_relation_graph_target_is_not_a_hard_cap_for_recent_window_characters() -> None:
    # 목표 초과여도 **이번 회차에 나온 인물은 자르지 않는다** — 방금 본 인물이 화면에 없으면 안 된다.
    deltas = [
        delta(
            f"r{index}",
            block=BLOCK_CHARACTER_GRAPH,
            n=10,
            fold_key=f"char:e{index}",
            payload={"characters": [_character(f"e{index}")]},
        )
        for index in range(5)
    ]
    view = _view(
        _graph_repo(deltas),
        block=BLOCK_CHARACTER_GRAPH,
        boundary_n=10,
        config=_config(relation_node_target=2, relevance_recent_window=2),
    )
    assert len(view["characters"]) == 5


def test_relation_graph_falls_back_to_the_latest_episode_when_the_window_is_empty() -> None:
    # 경계 회차에 delta가 없는 흔한 경우 — 빈 관계도는 정보 소실이라 실패 방향이 아니다.
    deltas = [
        delta(
            f"o{index}",
            block=BLOCK_CHARACTER_GRAPH,
            n=1 if index else 3,
            fold_key=f"char:e{index}",
            payload={"characters": [_character(f"e{index}")]},
        )
        for index in range(4)
    ]
    view = _view(
        _graph_repo(deltas),
        block=BLOCK_CHARACTER_GRAPH,
        boundary_n=20,
        config=_config(relation_node_target=1, relevance_recent_window=1),
    )
    assert [char["name"] for char in view["characters"]] == ["인물0"]  # 최신 회차(3화) 인물


# ── 06 최신순 + 상한 M ────────────────────────────────────────
def _song(delta_id: str, *, n: int, title: str) -> object:
    return delta(
        delta_id,
        block=BLOCK_MUSIC_RELEASES,
        n=n,
        fold_key=f"song:{title}",
        payload={
            "music": [
                {"title": title, "type": "OP"}
            ]
        },
    )


def test_music_releases_are_ordered_newest_first_and_capped() -> None:
    deltas = [_song(f"s{n}", n=n, title=f"곡{n}") for n in (1, 5, 9, 13)]
    repo = InMemoryMaterializeRepo(
        deltas=deltas, song_rows=[song_link(f"k{n}", f"곡{n}") for n in (1, 5, 9, 13)]
    )
    view = _view(repo, block=BLOCK_MUSIC_RELEASES, config=_config(music_release_limit=3))
    assert [item["title"] for item in view["music"]] == ["곡13", "곡9", "곡5"]


def test_music_ordering_is_the_only_block_that_runs_newest_first() -> None:
    # 오름차순 조항은 관련도 적용 블록의 것이다 — 06 계약이 스스로 범위 기준·종류 순·내림차순을 명문화한다.
    music_clause = fe_view_schema(BLOCK_MUSIC_RELEASES)["properties"]["music"]["description"]
    timeline_clause = fe_view_schema(BLOCK_TIMELINE)["properties"]["timeline"]["description"]
    assert "내림차순" in music_clause
    assert "방영 범위" in music_clause
    assert "OP → ED" in music_clause
    assert "오름차순" in timeline_clause


def test_music_source_rows_are_preserved_so_raising_the_cap_shows_more() -> None:
    # 원천은 전량 보존 — 뷰 선택 규칙만이라 상한을 올리면 다음 물질화에서 더 실린다.
    deltas = [_song(f"s{n}", n=n, title=f"곡{n}") for n in (1, 5, 9)]
    repo = InMemoryMaterializeRepo(
        deltas=deltas, song_rows=[song_link(f"k{n}", f"곡{n}") for n in (1, 5, 9)]
    )
    assert len(_view(repo, block=BLOCK_MUSIC_RELEASES, config=_config(music_release_limit=1))["music"]) == 1
    assert len(_view(repo, block=BLOCK_MUSIC_RELEASES, config=_config(music_release_limit=9))["music"]) == 3


# ── 06 그 회차 방영 범위 ─────────────────────────────────────────────
def _ranged_song(delta_id: str, *, n: int, title: str, kind: str, last: int | None) -> object:
    return delta(
        delta_id,
        block=BLOCK_MUSIC_RELEASES,
        n=n,
        fold_key=f"song:{title}",
        payload={"music": [{"title": title, "type": kind, "artist": "", "lastEpisode": last}]},
    )


def _aot_like_songs() -> list[object]:
    return [
        _ranged_song("s1", n=1, title="Feuerroter Pfeil und Bogen", kind="OP", last=13),
        _ranged_song("s2", n=1, title="Utsukushiki Zankoku na Sekai", kind="ED", last=13),
        _ranged_song("s3", n=14, title="Jiyuu no Tsubasa", kind="OP", last=25),
        _ranged_song("s4", n=14, title="great escape", kind="ED", last=25),
        _ranged_song("s5", n=50, title="Shoukei to Shikabane no Michi", kind="OP", last=59),
        _ranged_song("s6", n=59, title="T-KT", kind="ED", last=59),
    ]


def _music_view(boundary_n: int, deltas: list[object]) -> dict:
    titles = [d.payload["music"][0]["title"] for d in deltas]
    repo = InMemoryMaterializeRepo(
        deltas=deltas, song_rows=[song_link(f"k{i}", t) for i, t in enumerate(titles)]
    )
    return _view(repo, block=BLOCK_MUSIC_RELEASES, boundary_n=boundary_n)


def test_music_view_keeps_only_songs_whose_range_contains_the_episode() -> None:
    view = _music_view(14, _aot_like_songs())
    assert [item["title"] for item in view["music"]] == ["Jiyuu no Tsubasa", "great escape"]


def test_music_view_lists_the_opening_before_the_ending() -> None:
    # 59화 — ED가 OP보다 늦게 시작했어도 화면 순서는 OP → ED.
    view = _music_view(59, _aot_like_songs())
    assert [item["title"] for item in view["music"]] == ["Shoukei to Shikabane no Michi", "T-KT"]


def test_music_range_skips_inside_a_range_are_not_distinguished() -> None:
    # 범위 기준 — 50~59 안에서 OP가 생략된 회차(55·57)에도 그 OP가 실린다.
    view = _music_view(55, _aot_like_songs())
    assert [item["title"] for item in view["music"]] == ["Shoukei to Shikabane no Michi"]


def test_music_view_is_empty_on_an_episode_no_song_range_covers() -> None:
    view = _music_view(87, _aot_like_songs())
    assert view["music"] == []
    assert validate_view(BLOCK_MUSIC_RELEASES, view) == []


def test_music_song_without_a_range_end_stays_listed() -> None:
    # 개방 범위·끝을 싣기 전 delta — 모르는 끝을 지난 것으로 읽어 조용히 빼지 않는다.
    deltas = [
        _ranged_song("s1", n=1, title="Open Ended", kind="OP", last=None),
        _song("s2", n=3, title="Legacy Delta"),
    ]
    view = _music_view(90, deltas)
    assert sorted(item["title"] for item in view["music"]) == ["Legacy Delta", "Open Ended"]


def test_music_range_field_does_not_leak_into_the_published_view() -> None:
    view = _music_view(14, _aot_like_songs())
    assert all("lastEpisode" not in item and "artist" not in item for item in view["music"])
    assert validate_view(BLOCK_MUSIC_RELEASES, view) == []


def test_music_cap_keeps_the_newest_songs_when_the_sources_cannot_be_aligned() -> None:
    """출처 정렬이 어긋나면 병합 순서(회차 오름차순)의 뒤쪽을 최신으로 보고 자른다.

    오래된 곡을 남기지 않는다(옛 단순 최신 절단과 같은 방향).
    """
    from pipeline.materialize.limits import _limit_music

    core = {"music": [{"title": t, "type": "OP"} for t in ("a", "b", "c")]}
    _limit_music(core, [], limit=2, first_ordinals={}, boundary_n=5)
    assert [item["title"] for item in core["music"]] == ["c", "b"]


# ── 계약 정합 ────────────────────────────────────────────────────────
def test_capped_views_still_satisfy_their_contracts() -> None:
    columns = {
        name: [{"title": f"{name}{index}", "detail": "d"} for index in range(6)]
        for name in ("fact", "evidence", "inference", "suspicion")
    }
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_DEDUCTION_BOARD, n=1, payload={"columns": columns})]
    )
    view = _view(repo, block=BLOCK_DEDUCTION_BOARD)
    assert validate_view(BLOCK_DEDUCTION_BOARD, view) == []


def test_timeline_has_no_category_axis_so_the_per_category_cap_is_not_applicable() -> None:
    """「타임라인 카테고리별 최신 3」은 **축이 실재할 때만**이다 — 계약에 없다.

    축을 신설하지 않고 미적용으로 둔다(스펙 부재 지점 임의 확장 금지). 이 단정이 깨지는 날
    (계약에 카테고리 필드가 생기는 날)이 그 상한을 구현할 시점이다.
    """
    item_props = fe_view_schema(BLOCK_TIMELINE)["properties"]["timeline"]["items"]["properties"]
    assert "category" not in item_props
    assert set(item_props) == {"title", "seasonNumber", "episodeNumber", "description"}


# ── 압축 그룹 분할 축(회차 경계) ─────────────────────────────────────
def _axis_items(episodes: list[int]) -> list[dict]:
    """회차 좌표가 찍힌 항목 배열(프로젝션 스탬프 이후 형태 — 회차 오름차순 조립)."""
    return [
        {"title": f"ep{ep}-{index}", "seasonNumber": 1, "episodeNumber": ep}
        for index, ep in enumerate(episodes)
    ]


def _group_episodes(items: list[dict], groups: list[tuple[int, ...]]) -> list[int]:
    return [card_axes(items, group)["episodeNumber"] for group in groups]


def test_compaction_groups_never_mix_two_episodes_in_one_card() -> None:
    """분할 축이 항목 개수에서 **회차 경계**로 옮겨졌다 — 한 그룹은 한 회차만 덮는다."""
    items = _axis_items([1, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3])
    groups = compaction_groups(items, max_cards=5, cards_per_episode=2)
    for group in groups:
        assert len({items[index]["episodeNumber"] for index in group}) == 1


def test_card_axis_matches_the_episode_the_card_actually_covers() -> None:
    """카드 좌표 ↔ 실제 회차 1:1. 균등 분할 때는 이전 회차 내용이 최신 좌표를 달았다."""
    items = _axis_items([1, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3])
    groups = compaction_groups(items, max_cards=5, cards_per_episode=2)
    assert _group_episodes(items, groups) == [1, 2, 2, 3, 3]
    assert sum(len(group) for group in groups) == len(items)  # 항목 소실 0.


def test_cards_per_episode_comes_from_config_not_from_code() -> None:
    """회차당 카드 수는 config 값이다 — 1로 낮추면 회차당 정확히 1장."""
    items = _axis_items([1, 1, 1, 2, 2, 2, 3, 3, 3])
    groups = compaction_groups(items, max_cards=5, cards_per_episode=1)
    assert _group_episodes(items, groups) == [1, 2, 3]


def test_total_card_budget_lowers_the_oldest_episodes_first() -> None:
    """총 상한 초과분은 **오래된 회차부터** 1장으로 낮춘다(최근 회차의 밀도를 먼저 지킨다)."""
    items = _axis_items([1, 1, 2, 2, 3, 3, 4, 4])
    groups = compaction_groups(items, max_cards=5, cards_per_episode=2)
    # 회차 4개 × 2장 = 8장이라 상한 5를 넘는다 → 1·2·3화가 1장으로 내려가고 최근 4화만 2장을 지킨다.
    assert _group_episodes(items, groups) == [1, 2, 3, 4, 4]


def test_episode_count_is_the_floor_even_when_it_exceeds_the_total_budget() -> None:
    """회차 수가 총 상한을 넘으면 총 상한이 양보한다 — 회차를 합치면 좌표가 거짓이 된다."""
    items = _axis_items([1, 2, 3, 4, 5, 6, 7])
    groups = compaction_groups(items, max_cards=5, cards_per_episode=2)
    assert len(groups) == 7
    assert _group_episodes(items, groups) == [1, 2, 3, 4, 5, 6, 7]


def test_blocks_without_an_episode_axis_are_not_compacted_at_all() -> None:
    """07 세계관처럼 회차 좌표가 없는 블록은 **묶지 않는다** — 위치로 자르면 무관한 주제가 붙는다.

    종전에는 이 블록만 균등 분할로 떨어졌는데, 균등 분할은 배열 위치로만 자르므로 주제가 전혀
    달라도 인접하면 한 카드가 됐다(실측: 「악마의 열매」와 「위대한 항로」가 한 카드로 붙었다).
    회차 경계로 자르는 규칙에는 카드 좌표를 코드가 찍는다는 근거가 있지만, 이 블록은 찍을 좌표가
    없어 그 근거도 얻는 것도 없다. 빈 목록 = 압축 미적용이고 원문 항목이 그대로 실린다.
    """
    items = [{"title": f"m{index}"} for index in range(9)]
    assert compaction_groups(items, max_cards=5, cards_per_episode=2) == []


# ── 01 회차 요약 조각 수 권고 ────────────────────────────────────────
def test_summary_fragment_advisory_passes_inside_the_recommended_range() -> None:
    for count in (2, 3):  # 권고 2~3 — 양 끝을 그대로 잰다.
        view = {"summaryBase": [{"title": f"t{index}"} for index in range(count)]}
        assert summary_fragment_advisory(BLOCK_EPISODE_SUMMARY, view) is False


def test_summary_fragment_advisory_flags_a_single_fragment() -> None:
    """조각 1개 = 회차 전체가 한 문단으로 눌린 산출. 계약이 개수를 안 재서 무증상 통과하던 자리."""
    assert summary_fragment_advisory(BLOCK_EPISODE_SUMMARY, {"summaryBase": [{"title": "t"}]}) is True


def test_summary_fragment_advisory_flags_an_empty_or_missing_array() -> None:
    assert summary_fragment_advisory(BLOCK_EPISODE_SUMMARY, {"summaryBase": []}) is True
    assert summary_fragment_advisory(BLOCK_EPISODE_SUMMARY, {}) is True


def test_summary_fragment_advisory_flags_over_fragmentation() -> None:
    view = {"summaryBase": [{"title": f"t{index}"} for index in range(4)]}
    assert summary_fragment_advisory(BLOCK_EPISODE_SUMMARY, view) is True


def test_summary_fragment_advisory_is_scoped_to_the_episode_summary_block() -> None:
    """권고는 01 블록의 것이다 — 다른 블록의 배열을 같은 잣대로 재지 않는다."""
    assert summary_fragment_advisory(BLOCK_TIMELINE, {"summaryBase": [{"title": "t"}]}) is False


def test_a_season_card_without_a_body_is_raised_for_review() -> None:
    """빈 본문 시즌 카드가 신호 없이 나가면 검수 화면이 정상 산출로 읽는다.

    실측: 롤링 요약 콜이 타임아웃으로 죽은 실행에서 시즌 뷰 4장이 전부 빈 본문인 채 `validated`로
    나갔고 신호는 하나도 없었다. 제목·구간은 코드가 채우므로 카드는 서 있고, 사람이 봐야 하는
    것은 본문의 부재다. 회차 요약 조각 판정과 같은 계열이다.
    """
    view = {"season": [{"seasonNum": 1, "summaryTitle": "제목", "summaryDescription": ""}]}

    assert summary_fragment_advisory(BLOCK_SEASON_SUMMARY, view) is True


def test_a_season_card_with_a_body_is_not_raised() -> None:
    """가드가 정상 산출을 올리면 안 된다 — 조건은 본문 부재 하나뿐이다."""
    view = {"season": [{"seasonNum": 1, "summaryTitle": "제목", "summaryDescription": "본문이다."}]}

    assert summary_fragment_advisory(BLOCK_SEASON_SUMMARY, view) is False


def test_a_season_view_with_no_cards_at_all_is_raised() -> None:
    """카드가 없으면 그 시즌을 말할 것이 아무것도 없다 — 빈 배열도 사람이 본다."""
    assert summary_fragment_advisory(BLOCK_SEASON_SUMMARY, {"season": []}) is True


def _timeline_delta(n: int) -> object:
    return delta(
        f"t{n}",
        block=BLOCK_TIMELINE,
        n=n,
        fold_key=f"{ANIME}:timeline:ep{n}",
        payload={
            "timeline": [
                {"title": f"{n}화 사건", "description": f"{n}화에서 벌어진 일.",
                 "seasonNumber": 1, "episodeNumber": n}
            ]
        },
    )


def test_timeline_carries_only_the_recent_episode_window() -> None:
    """타임라인은 경계 포함 최근 K화만 싣는다 — 누적 전량을 관련도로 고르면 회차가 요동친다.

    실측(원피스 run21): 경계 2는 1·2화였는데 경계 3은 1화만, 경계 4는 1·4화만 남고 2·3화가 사라졌다.
    「지금 흐름이 어디까지 왔나」를 보여 주는 자리라 실리는 회차가 경계마다 갈리면 안 된다.
    """
    from pipeline.materialize.fold import fold
    from pipeline.materialize.node import _select_ordered

    records = [_timeline_delta(n) for n in range(1, 7)]
    folded = fold(records, block=BLOCK_TIMELINE, boundary_n=6, strengthen_cap=10)
    selection = _select_ordered(
        folded, policy=None, block=BLOCK_TIMELINE, boundary_n=6, config=_config(timeline_window_episodes=4)
    )
    kept = sorted(d.max_episode_touched for d in selection.records)
    assert kept == [3, 4, 5, 6]  # 6화 뷰 → 3~6화(경계 포함 4화 창)


def test_timeline_window_size_comes_from_config_not_from_code() -> None:
    from pipeline.materialize.fold import fold
    from pipeline.materialize.node import _select_ordered

    records = [_timeline_delta(n) for n in range(1, 7)]
    folded = fold(records, block=BLOCK_TIMELINE, boundary_n=6, strengthen_cap=10)
    selection = _select_ordered(
        folded, policy=None, block=BLOCK_TIMELINE, boundary_n=6, config=_config(timeline_window_episodes=2)
    )
    assert sorted(d.max_episode_touched for d in selection.records) == [5, 6]


def test_every_episode_in_the_timeline_window_survives_the_similarity_filter() -> None:
    """창 안 회차는 유사도와 무관하게 다 실린다 — 창을 열어 놓고 관련도가 다시 거르면 뜻이 없다.

    종전 고정 포함 창은 2화(`relevance_recent_window`)뿐이라, 타임라인 창을 4화로 열어도 뒤 2화는
    유사도 임계를 넘어야 했다. 임베딩이 없거나 유사도가 낮은 구간에서 「최근 4화」라고 해 놓고
    화면엔 2화만 뜨는 자리가 그것이다.
    """
    from pipeline.materialize.fold import fold
    from pipeline.materialize.node import _select_ordered

    records = [_timeline_delta(n) for n in range(1, 9)]
    folded = fold(records, block=BLOCK_TIMELINE, boundary_n=8, strengthen_cap=10)
    # 임계를 1.0으로 세워 유사도로는 아무것도 통과할 수 없게 만든다(임베딩 부재와 같은 자리).
    selection = _select_ordered(
        folded,
        policy=None,
        block=BLOCK_TIMELINE,
        boundary_n=8,
        config=_config(timeline_window_episodes=4, relevance_similarity_threshold=1.0),
    )
    assert sorted(d.max_episode_touched for d in selection.records) == [5, 6, 7, 8]


def test_the_timeline_window_fits_inside_the_item_budget() -> None:
    """창 × 회차당 상한이 항목 예산 안에 든다 — 예산이 모자라면 창 뒤쪽이 조용히 잘린다.

    4화 × 회차당 2항목 = 8 ≤ 12(`relevance_item_cap`). 이 부등식이 깨지면 창을 넓힌 만큼 앞 회차가
    밀려나므로, 창·회차당 상한·예산 셋을 함께 움직여야 한다는 것을 여기서 고정한다.
    """
    config = _config(timeline_window_episodes=4)
    assert config.timeline_window_episodes * config.relevance_episode_item_cap <= config.relevance_item_cap


# ── 07 의미 클러스터 그룹 축(semantic_groups) — 회차 좌표 없는 블록의 압축 근거 ──
def test_semantic_groups_require_full_connectivity() -> None:
    """완전연결만 성립한다 — A≈B, B≈C여도 A≁C면 셋이 안 묶인다(전이 드리프트 차단).

    위치 인접 병합 사고의 의미 축 재래가 정확히 이 형태다: 체인을 허용하면 느슨한 다리 하나로
    무관 주제가 같은 카드에 눌린다."""
    a, b, c = [1.0, 0.0], [0.8, 0.6], [0.0, 1.0]  # a·b=0.8, b·c=0.6, a·c=0.0
    assert semantic_groups([a, b, c], threshold=0.5, max_size=4) == [(0, 1)]
    assert semantic_groups([a, b, c], threshold=0.75, max_size=4) == [(0, 1)]
    assert semantic_groups([a, b, c], threshold=0.9, max_size=4) == []  # 쌍조차 미달 — 그룹 0


def test_semantic_groups_cap_size_and_skip_missing_vectors() -> None:
    """크기 상한은 대량 눌림을 막고, 임베딩 없는 항목은 근거가 없어 어떤 클러스터에도 못 든다.
    홀로 남은 항목은 그룹이 아니다(카드 없이 원문). 같은 입력은 같은 그룹이다(결정성)."""
    same = [1.0, 0.0]
    vectors = [same, same, None, same, same, same]  # 2번 항목만 결측
    groups = semantic_groups(vectors, threshold=0.9, max_size=4)
    assert groups == [(0, 1, 3, 4)]  # 인덱스 오름차순 greedy — 상한 4에서 절단, 5번은 홀로(그룹 아님)
    assert groups == semantic_groups(vectors, threshold=0.9, max_size=4)


def test_semantic_groups_respect_the_cluster_character_budget():
    """글자 예산 — 카드 한 장이 접을 텍스트 총량을 넘기는 후보는 그 클러스터에 들지 않는다.
    항목 수 상한만으로는 압축률을 통제하지 못한다(실측: 1,200자대 클러스터가 생성 목표를 내린
    뒤에도 상한을 넘겼다). 예산 밖 후보는 뒤의 다른 클러스터에 들 수 있고, 홀로 남으면 원문이다."""
    same = [1.0, 0.0]
    vectors = [same, same, same, same]
    weights = [400, 400, 400, 400]
    # 예산 없음 — 넷 다 한 클러스터.
    assert semantic_groups(vectors, threshold=0.9, max_size=4) == [(0, 1, 2, 3)]
    # 예산 1,000 — 앞 둘(800)까지, 셋째는 넘겨서 빠지고 뒤에서 넷째와 새 클러스터를 이룬다.
    assert semantic_groups(
        vectors, threshold=0.9, max_size=4, weights=weights, max_weight=1000
    ) == [(0, 1), (2, 3)]
    # 예산 500 — 어느 쌍도 못 묶는다(전부 원문).
    assert semantic_groups(
        vectors, threshold=0.9, max_size=4, weights=weights, max_weight=500
    ) == []


def _hop_graph(*, embed_recent=(1.0, 0.0), embed_old=(0.0, 1.0)):
    """최근 창 인물 e0(10화, e1·e2와 관계) + 과거 인물 e1~e5(각 1~5화). 임베딩은 서로 직교라
    유사도 단계가 과거 인물을 하나도 담지 못한다 — 보충이 없으면 관계도는 e0 혼자다."""
    recent = delta(
        "r1",
        block=BLOCK_CHARACTER_GRAPH,
        n=10,
        fold_key="char:e0",
        payload={"characters": [_character("e0", relations=("e1", "e2"))]},
        embedding=list(embed_recent),
    )
    old = [
        delta(
            f"o{index}",
            block=BLOCK_CHARACTER_GRAPH,
            n=index,
            fold_key=f"char:e{index}",
            payload={"characters": [_character(f"e{index}")]},
            embedding=list(embed_old),
        )
        for index in range(1, 6)
    ]
    return [*old, recent]


def test_relation_graph_fills_one_hop_targets_when_relevance_selects_few() -> None:
    # 관련도가 최근 창 인물 하나만 골라도 그 인물의 관계 대상은 목표까지 보충된다 — 선의 반대쪽
    # 노드가 있어야 선이 그려진다. 관계가 없는 과거 인물(e3~e5)은 보충 대상이 아니다.
    view = _view(
        _graph_repo(_hop_graph()),
        block=BLOCK_CHARACTER_GRAPH,
        boundary_n=10,
        config=_config(
            relation_node_target=14,
            relevance_k=8,
            relevance_recent_window=2,
            relevance_similarity_threshold=0.5,
        ),
    )
    assert {char["name"] for char in view["characters"]} == {"인물0", "인물1", "인물2"}


def test_relation_graph_hop_fill_stops_at_the_target_most_recent_first() -> None:
    # 목표 2 = 창 인물 1 + 보충 1 — 관계 대상 중 최신 회차 인물(e2, 2화)이 먼저다.
    view = _view(
        _graph_repo(_hop_graph()),
        block=BLOCK_CHARACTER_GRAPH,
        boundary_n=10,
        config=_config(
            relation_node_target=2,
            relevance_k=8,
            relevance_recent_window=2,
            relevance_similarity_threshold=0.5,
        ),
    )
    assert {char["name"] for char in view["characters"]} == {"인물0", "인물2"}


# ── 10 능력표 행 상한(최신 우선) ────────────────────────────────────
def _ability(delta_id: str, *, n: int, users: tuple[str, ...]) -> object:
    return delta(
        delta_id,
        block=BLOCK_ABILITY_TABLE,
        n=n,
        fold_key=f"ability:{delta_id}",
        payload={
            "block": "ability",
            "rangeLabel": "",
            "caption": "",
            "rows": [
                {"userEntityId": user, "ability": f"능력{delta_id}", "description": f"{user}의 설명"}
                for user in users
            ],
        },
    )


def test_ability_table_caps_rows_keeping_the_most_recently_touched_abilities() -> None:
    # delta 하나가 사용자 수만큼 행을 실으므로 delta 상한만으로는 행 수가 잡히지 않는다 — 행 예산은
    # 이번 회차 delta부터, 그다음 최근에 갱신된 능력 순으로 찬다(이번 회차가 맨 위).
    repo = _graph_repo(
        [
            _ability("a1", n=1, users=("e1", "e2", "e3")),
            _ability("a2", n=2, users=("e4", "e5")),
            _ability("a3", n=3, users=("e6",)),
        ]
    )
    view = _view(
        repo,
        block=BLOCK_ABILITY_TABLE,
        boundary_n=3,
        config=_config(ability_row_limit=3, relevance_recent_window=5),
    )
    assert [row["ability"] for row in view["rows"]] == ["능력a3", "능력a2", "능력a2"]
    assert len(view["rows"]) == 3
    uncapped = _view(
        repo,
        block=BLOCK_ABILITY_TABLE,
        boundary_n=3,
        config=_config(ability_row_limit=12, relevance_recent_window=5),
    )
    assert len(uncapped["rows"]) == 6
