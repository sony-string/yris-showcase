"""카드 출처 — 누적 카드 한 장을 이룬 회차별 사실(어드민 원천 교정이 고를 대상).

누적 블록의 카드는 같은 접기 키의 여러 회차 사실이 접힌 것인데, 카드 지목(`CardTarget`)은 접힌
결과의 최신 회차 하나만 가리킨다. 4화 문단이 틀린 카드에서 그 지목으로 원천을 고치면 9화 사실이
바뀐다. 이 스위트가 지키는 것: **출처가 카드가 지금 보여 주는 값을 낸 사실 전부다** · **출처를 단
병합이 실제 병합과 같은 모양이다**(어긋나면 출처를 싣지 않는다) · **출처는 입력 해시·저장 대응
밖이다**(출처를 처음 싣는 배포가 전 뷰를 다시 만들지 않는다) · **스킵되는 뷰에도 곁표가 채워진다**.
"""

from __future__ import annotations

from dataclasses import replace as dc_replace

import pytest
from pipeline.materialize.card_target import (
    SOURCES_KEY,
    CardSource,
    CardTarget,
    source_payload,
    targets_payload,
    without_sources,
)
from pipeline.materialize.config import MaterializeConfig
from pipeline.materialize.fold import merge_run_payloads
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import (
    BLOCK_ABILITY_TABLE,
    BLOCK_BATTLE_RECORD,
    BLOCK_CHARACTER_GRAPH,
    BLOCK_TIMELINE,
    BLOCK_WORLD_MEMO,
    DELTA_KIND_DISSIPATE,
    DELTA_KIND_STRENGTHEN,
    ViewKey,
)
from pipeline.materialize.node import (
    MaterializeNode,
    RenderPrompts,
    _sourced_payload,
    assemble_view,
    build_prefix,
    view_unit,
)

from tests.support.materialize import FixtureLlm, InMemoryMaterializeRepo, delta

ANIME = 42
_MODEL_ID = (("generation", "gemini-3.5-flash"), ("scoring", "gemini-3.1-pro"))


def _config(**kw) -> MaterializeConfig:
    base = {
        "relevance_k": 10,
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


def _targets(repo: InMemoryMaterializeRepo, key: ViewKey) -> tuple[CardTarget, ...]:
    prefix = build_prefix(
        key,
        repo=repo,
        config=_config(),
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize="p1"),
    )
    return prefix.main_targets


def _memo(delta_id: str, *, n: int, title: str, description: str, kind: str = "new"):
    return delta(
        delta_id,
        block=BLOCK_WORLD_MEMO,
        n=n,
        fold_key="42:world-memo:devil-fruit",
        kind=kind,
        payload={"worldMemo": [{"title": title, "description": description}]},
    )


def _devil_fruit_memo() -> InMemoryMaterializeRepo:
    return InMemoryMaterializeRepo(
        deltas=[
            _memo("m1", n=1, title="Devil Fruit", description="A fruit that grants a power."),
            _memo(
                "m4",
                n=4,
                title="Devil Fruit weakness",
                description="Its users cannot swim.",
                kind=DELTA_KIND_STRENGTHEN,
            ),
        ]
    )


# ── 출처 = 지금 보여 주는 값을 낸 사실 ────────────────────────────────
def test_merged_card_lists_every_episode_fact_with_the_values_it_still_shows() -> None:
    """도입(1화)과 강화(4화)가 한 카드로 접히면 출처도 둘이다 — 4화 문단을 고치려면 4화 사실이어야 한다.

    이름 축은 도입분이 이기므로 4화 사실의 제목은 카드에 없다 — 고를 값에서 빠진다.
    """
    (target,) = _targets(_devil_fruit_memo(), ViewKey(ANIME, 5, "en", BLOCK_WORLD_MEMO))

    assert [(s.episode_ordinal, s.fact_path) for s in target.sources] == [
        (1, "worldMemo.0"),
        (4, "worldMemo.0"),
    ]
    assert target.sources[0].fields == {
        "title": "Devil Fruit",
        "description": "A fruit that grants a power.",
    }
    assert target.sources[1].fields == {"description": "Its users cannot swim."}
    # 카드 표지는 종전 그대로(최신 회차) — 출처가 새로 붙을 뿐 지목 좌표는 움직이지 않는다.
    assert (target.episode_ordinal, target.fact_path) == (4, "worldMemo.0")


def test_sources_drop_the_episode_fact_whose_paragraph_retention_cut() -> None:
    """관계도 서술은 도입 + 최근 1문단만 남는다 — 잘린 2화 문단의 사실을 고쳐도 화면은 그대로다."""
    rows = [
        delta(
            f"c{n}",
            block=BLOCK_CHARACTER_GRAPH,
            n=n,
            fold_key="42:character-graph:e1",
            kind="new" if n == 1 else DELTA_KIND_STRENGTHEN,
            entity_ids=("e1",),
            payload={
                "characters": [{"entityId": "e1", "description": f"Paragraph from episode {n}."}]
            },
        )
        for n in (1, 2, 3)
    ]
    targets = _targets(
        InMemoryMaterializeRepo(deltas=rows), ViewKey(ANIME, 3, "en", BLOCK_CHARACTER_GRAPH)
    )

    (card,) = [t for t in targets if t.view_path == "characters.0"]
    assert [s.episode_ordinal for s in card.sources] == [1, 3]


def test_each_source_carries_the_stored_key_of_its_own_chain() -> None:
    """표기별로 갈린 인물이 대표 하나로 접히면 사실마다 저장 키가 다르다 — 교정은 그 키로 체인을 찾는다."""
    first = dc_replace(
        _memo("m1", n=1, title="Devil Fruit", description="A fruit that grants a power."),
        raw_fold_key="42:world-memo:akuma-no-mi",
    )
    second = dc_replace(
        _memo(
            "m4",
            n=4,
            title="Devil Fruit",
            description="Its users cannot swim.",
            kind=DELTA_KIND_STRENGTHEN,
        ),
        raw_fold_key="42:world-memo:devil-fruit",
    )

    (target,) = _targets(
        InMemoryMaterializeRepo(deltas=[first, second]), ViewKey(ANIME, 5, "en", BLOCK_WORLD_MEMO)
    )

    assert [s.fold_key for s in target.sources] == [
        "42:world-memo:akuma-no-mi",
        "42:world-memo:devil-fruit",
    ]


def test_closed_battle_source_points_at_the_body_fact_not_the_closing_signal() -> None:
    """종료 신호(3화 소멸)는 본문이 아니다 — 카드 글자는 2화 사실이 냈으니 고칠 곳도 2화다."""
    body = {
        "title": "Fight at the Port",
        "place": "The port",
        "result": "Pirates fled.",
        "fought": True,
    }
    rows = [
        delta(
            "b2",
            block=BLOCK_BATTLE_RECORD,
            n=2,
            fold_key="42:battle-record:port",
            payload={"battle": [body]},
        ),
        delta(
            "b3",
            block=BLOCK_BATTLE_RECORD,
            n=3,
            fold_key="42:battle-record:port",
            kind=DELTA_KIND_DISSIPATE,
            payload={"battle": [{"title": "Fight at the Port", "result": "Over."}]},
        ),
    ]

    (card,) = _targets(
        InMemoryMaterializeRepo(deltas=rows), ViewKey(ANIME, 3, "en", BLOCK_BATTLE_RECORD)
    )

    assert [s.episode_ordinal for s in card.sources] == [2]
    assert card.sources[0].fields["place"] == "The port"


def test_identical_item_carried_by_two_episodes_keeps_both_sources() -> None:
    """같은 문장이 두 회차 사실에 똑같이 실려 한 카드가 되면 둘 다 출처다.

    한쪽만 고치면 다른 쪽이 옛 값을 계속 낸다 — 어드민이 둘 다 보고 골라야 한다.
    """
    row = {"description": "Hardens the body."}
    rows = [
        delta(
            f"a{n}",
            block=BLOCK_ABILITY_TABLE,
            n=n,
            fold_key="42:ability-table:harden",
            payload={"rows": [row]},
        )
        for n in (1, 2)
    ]

    targets = _targets(
        InMemoryMaterializeRepo(deltas=rows), ViewKey(ANIME, 2, "en", BLOCK_ABILITY_TABLE)
    )

    (card,) = targets
    assert [s.episode_ordinal for s in card.sources] == [1, 2]


# ── 출처를 단 병합 = 실제 병합 ─────────────────────────────────────────
_EQUIVALENCE_RUNS = [
    (
        BLOCK_WORLD_MEMO,
        [
            {"worldMemo": [{"title": "Fruit", "description": "Intro."}]},
            {"worldMemo": [{"title": "Fruit weakness", "description": "Cannot swim."}]},
            {"worldMemo": [{"description": "Untitled follow-up."}]},
        ],
    ),
    (
        BLOCK_CHARACTER_GRAPH,
        [
            {
                "characters": [
                    {
                        "entityId": "e1",
                        "description": "Intro.",
                        "subDescription": [{"title": "Goal", "content": "Wants to be king."}],
                        "relations": [{"characterEntityId": "e2", "description": "Rival."}],
                    }
                ]
            },
            {
                "characters": [
                    {
                        "entityId": "e1",
                        "description": "Middle.",
                        "subDescription": [{"title": "Past", "content": "Grew up at sea."}],
                        "relations": [{"characterEntityId": "e2", "description": "Now an ally."}],
                    }
                ]
            },
            {
                "characters": [
                    {
                        "entityId": "e1",
                        "description": "Latest.",
                        "subDescription": [
                            {"title": "Goal", "content": "Wants to be king."},
                            {"title": "Now", "content": "Sails on."},
                            {"title": "Later", "content": "Finds the map."},
                            {"title": "Last", "content": "Reaches the island."},
                        ],
                        "relations": [{"characterEntityId": "e3", "description": "Mentor."}],
                    }
                ]
            },
        ],
    ),
    (
        BLOCK_ABILITY_TABLE,
        [
            {
                "rows": [
                    {"ability": "Harden", "userEntityId": "u1", "description": "Hardens."},
                    {"description": "Same."},
                ]
            },
            {
                "rows": [
                    {"ability": "Harden", "userEntityId": "u2", "description": "Also hardens."},
                    {"description": "Same."},
                ]
            },
        ],
    ),
    (
        BLOCK_TIMELINE,
        [
            {"timeline": [{"title": "Arrival", "description": "They land."}]},
            {"timeline": [{"title": "Arrival", "description": "They land."}]},
        ],
    ),
]


@pytest.mark.parametrize(
    ("block", "payloads"),
    _EQUIVALENCE_RUNS,
    ids=["world-memo-key-scoped", "character-graph-retention", "ability-identity", "timeline-duplicate"],
)
def test_sourced_merge_matches_the_plain_merge(block, payloads) -> None:
    """출처 키가 병합 결과를 한 글자도 바꾸면 안 된다.

    카드 자리가 갈리면 출처가 엉뚱한 카드에 붙는다.
    """
    ledger: list[dict] = []
    sourced = merge_run_payloads(
        [
            source_payload(p, fold_key=f"k{i}", episode_ordinal=i + 1, ledger=ledger)
            for i, p in enumerate(payloads)
        ],
        block=block,
    )

    assert without_sources(sourced) == merge_run_payloads(payloads, block=block)
    assert SOURCES_KEY in str(sourced)


def test_sourced_payload_falls_back_when_the_sourced_merge_diverges_from_the_fold() -> None:
    """출처를 단 병합이 접힌 payload와 다르면 출처를 싣지 않는다.

    어긋난 출처로 엉뚱한 회차 사실을 고치게 하느니 출처가 없는 편이 낫다(어드민이 원천 교정을 닫는다).
    """
    record = _memo("m4", n=4, title="Devil Fruit", description="Something the run never said.")
    run = [_memo("m1", n=1, title="Devil Fruit", description="A fruit that grants a power.")]

    assert _sourced_payload(record, run, block=BLOCK_WORLD_MEMO, ledger=[]) == record.payload


# ── 출처는 해시·저장 대응 밖 ──────────────────────────────────────────
def test_sources_stay_out_of_stored_targets_and_target_equality() -> None:
    """뷰 행의 카드 대응·번역 원천 스냅샷·입력 해시 성분은 출처를 모른다 — 출처를 처음 싣는 배포가
    전 뷰를 다시 만들어 승인을 닫지 않게 한다."""
    plain = CardTarget(
        view_path="worldMemo.0",
        fold_key="k",
        fact_path="worldMemo.0",
        episode_ordinal=4,
        editable_fields=("title", "description"),
    )
    sourced = dc_replace(
        plain,
        sources=(
            CardSource(
                fold_key="k", episode_ordinal=1, fact_path="worldMemo.0", fields={"description": "x"}
            ),
        ),
    )

    assert sourced == plain
    assert targets_payload([sourced]) == targets_payload([plain])


# ── 곁표 ──────────────────────────────────────────────────────────────
def _assemble(repo: InMemoryMaterializeRepo, key: ViewKey):
    localizer = Localizer(FixtureLlm(), model="gemini-3.5-flash")
    return assemble_view(
        key,
        repo=repo,
        config=_config(),
        localizer=localizer,
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
    )


def test_assembling_a_view_writes_its_card_sources_to_the_side_table() -> None:
    repo = _devil_fruit_memo()

    _assemble(repo, ViewKey(ANIME, 5, "en", BLOCK_WORLD_MEMO))

    (row,) = repo.card_source_rows[(ANIME, 5, "en", BLOCK_WORLD_MEMO)]
    assert (row["view_path"], row["fold_key"], row["episode_ordinal"]) == (
        "worldMemo.0",
        "42:world-memo:devil-fruit",
        4,
    )
    assert [s["episode_ordinal"] for s in row["sources"]] == [1, 4]


def test_a_view_skipped_for_an_unchanged_input_still_gets_its_card_sources() -> None:
    """출처를 처음 싣는 배포 전에 만든 뷰는 입력이 그대로라 다시 만들어지지 않는다.

    스킵 경로가 곁표를 채우지 않으면 그 뷰들은 다른 이유로 다시 만들어질 때까지 출처가 없다.
    """
    repo = _devil_fruit_memo()
    key = ViewKey(ANIME, 5, "en", BLOCK_WORLD_MEMO)
    localizer = Localizer(FixtureLlm(), model="gemini-3.5-flash")
    node = MaterializeNode(
        repo,
        _config(),
        localizer,
        blocks=[BLOCK_WORLD_MEMO],
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
        langs=("en",),
    )
    _assemble(repo, key)
    repo.card_source_rows.clear()  # 출처 곁표가 없던 시절에 산출된 뷰

    assert node.exists(view_unit(key)) is True
    (row,) = repo.card_source_rows[(ANIME, 5, "en", BLOCK_WORLD_MEMO)]
    assert [s["episode_ordinal"] for s in row["sources"]] == [1, 4]


# ── 값을 내는 사실만 ──────────────────────────────────────────────────
def test_a_name_won_by_the_intro_credits_only_the_intro_fact() -> None:
    """주제를 정하는 배열의 이름은 도입분이 이긴다 — 뒤 회차 사실이 같은 이름을 실었어도 그 사실을
    고치면 화면 이름은 그대로라 고를 대상이 아니다."""
    repo = InMemoryMaterializeRepo(
        deltas=[
            _memo("m1", n=1, title="Devil Fruit", description="A fruit that grants a power."),
            _memo(
                "m4",
                n=4,
                title="Devil Fruit",
                description="Its users cannot swim.",
                kind=DELTA_KIND_STRENGTHEN,
            ),
        ]
    )

    (target,) = _targets(repo, ViewKey(ANIME, 5, "en", BLOCK_WORLD_MEMO))

    assert [dict(s.fields) for s in target.sources] == [
        {"title": "Devil Fruit", "description": "A fruit that grants a power."},
        {"description": "Its users cannot swim."},
    ]


def test_a_latest_wins_field_credits_only_the_last_fact_carrying_it() -> None:
    """최신이 이기는 값은 그 필드를 마지막으로 실은 사실 하나가 낸다 — 앞 사실의 같은 값은 고쳐도 묻힌다."""
    rows = [
        delta(
            f"c{n}",
            block=BLOCK_CHARACTER_GRAPH,
            n=n,
            fold_key="42:character-graph:e1",
            kind="new" if n == 1 else DELTA_KIND_STRENGTHEN,
            entity_ids=("e1",),
            payload={
                "characters": [
                    {"entityId": "e1", "alias": "Straw Hat", "description": f"Paragraph {n}."}
                ]
            },
        )
        for n in (1, 3)
    ]

    targets = _targets(
        InMemoryMaterializeRepo(deltas=rows), ViewKey(ANIME, 3, "en", BLOCK_CHARACTER_GRAPH)
    )

    (card,) = [t for t in targets if t.view_path == "characters.0"]
    assert [(s.episode_ordinal, sorted(s.fields)) for s in card.sources] == [
        (1, ["description"]),
        (3, ["alias", "description"]),
    ]


# ── 곁표 쓰기는 산출을 막지 않는다 ─────────────────────────────────────
class _BrokenSideTable(InMemoryMaterializeRepo):
    def put_card_sources(self, key, rows) -> None:
        raise RuntimeError("relation materialized_view_card_source does not exist")


def test_a_failing_side_table_write_neither_fails_the_view_nor_reruns_it() -> None:
    """출처는 읽기 보조다 — 쓰기가 죽어도 판은 정상으로 남고, 같은 입력의 뷰는 계속 건너뛴다."""
    repo = _BrokenSideTable(deltas=_devil_fruit_memo().deltas)
    key = ViewKey(ANIME, 5, "en", BLOCK_WORLD_MEMO)
    localizer = Localizer(FixtureLlm(), model="gemini-3.5-flash")
    node = MaterializeNode(
        repo,
        _config(),
        localizer,
        blocks=[BLOCK_WORLD_MEMO],
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
        langs=("en",),
    )

    outcome = _assemble(repo, key)

    assert outcome.record.isolation_marker is None
    assert node.exists(view_unit(key)) is True


# ── 번역 뷰는 원어 출처를 옮겨 싣는다 ─────────────────────────────────
def _translate_node(repo):
    from pipeline.materialize.translate_node import TranslateNode

    return TranslateNode(
        repo,
        _config(),
        Localizer(FixtureLlm(default="번역:"), model="gemini-3.5-flash"),
        blocks=(BLOCK_WORLD_MEMO,),
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize="p1"),
    )


def test_translating_a_view_copies_the_source_card_sources_to_it() -> None:
    from orchestration.job import EpisodeRange

    from tests.support.builders import make_spec

    repo = _devil_fruit_memo()
    _assemble(repo, ViewKey(ANIME, 5, "en", BLOCK_WORLD_MEMO))
    node = _translate_node(repo)
    (unit,) = node.plan(make_spec(anime_id=ANIME, episode_range=EpisodeRange(start=5, end=5)), None)

    node.run(unit, None)

    (row,) = repo.card_source_rows[(ANIME, 5, "ko", BLOCK_WORLD_MEMO)]
    assert [s["episode_ordinal"] for s in row["sources"]] == [1, 4]


def test_an_up_to_date_translation_gets_the_source_card_sources_while_planning() -> None:
    """번역이 그대로라 다시 만들지 않는 뷰도 출처는 따라온다 — 출처를 처음 싣는 배포 전에 만든 번역 뷰."""
    from orchestration.job import EpisodeRange

    from tests.support.builders import make_spec

    repo = _devil_fruit_memo()
    _assemble(repo, ViewKey(ANIME, 5, "en", BLOCK_WORLD_MEMO))
    node = _translate_node(repo)
    spec = make_spec(anime_id=ANIME, episode_range=EpisodeRange(start=5, end=5))
    (unit,) = node.plan(spec, None)
    node.run(unit, None)
    repo.card_source_rows.pop((ANIME, 5, "ko", BLOCK_WORLD_MEMO))  # 출처 곁표가 없던 시절의 번역 뷰

    assert node.planned_keys(spec) == []
    assert (ANIME, 5, "ko", BLOCK_WORLD_MEMO) in repo.card_source_rows


def test_a_repeated_item_lists_both_facts_even_for_a_latest_wins_field() -> None:
    """같은 내용이라 병합이 건너뛴 항목의 사실도 출처다 — 한쪽만 고치면 두 항목이 갈라져 옛 값이 다른
    카드로 남는다. 최신이 이기는 값에서도 건너뛴 쪽만 고르지 않고 둘 다 낸다(어드민이 「모두 고쳐야
    바뀝니다」를 띄우는 재료)."""
    note = {"title": " ", "content": "Grew up at sea."}
    rows = [
        delta(
            f"c{n}",
            block=BLOCK_CHARACTER_GRAPH,
            n=n,
            fold_key="42:character-graph:e1",
            kind="new" if n == 1 else DELTA_KIND_STRENGTHEN,
            entity_ids=("e1",),
            payload={
                "characters": [
                    {"entityId": "e1", "description": f"Paragraph {n}.", "subDescription": [note]}
                ]
            },
        )
        for n in (1, 2)
    ]

    targets = _targets(
        InMemoryMaterializeRepo(deltas=rows), ViewKey(ANIME, 2, "en", BLOCK_CHARACTER_GRAPH)
    )

    (card,) = [t for t in targets if t.view_path == "characters.0.subDescription.0"]
    assert [(s.episode_ordinal, dict(s.fields)) for s in card.sources] == [
        (1, {"content": "Grew up at sea."}),
        (2, {"content": "Grew up at sea."}),
    ]
