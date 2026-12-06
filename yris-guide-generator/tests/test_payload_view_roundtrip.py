"""payload→뷰 왕복 — 유도 스키마 적합 payload가 **10블록 전량** 게시 뷰로 성립한다(항등).

추출이 강제하는 어휘(계약 유도) → 참조 주입 → 물질화 조립(병합·축 스탬프·resolve·gate·localize)
→ 뷰 계약 검증까지 실제 경로로 잇는다. 어느 한 블록이라도 격리되면 그 블록은 게시가 불가능하다는
뜻이므로(직전 스모크의 전량 `schema_reject`가 그 상태였다) 블록 축으로 전수 단정한다.

실 LLM 0(번역·심판 픽스처) — 검증 대상은 결정적 조립·투영 경로다.
"""

from __future__ import annotations

import pytest
from pipeline.extract.block_payload import (
    BLOCK_ENTITY_REFS,
    block_is_code_owned,
    inject_entity_refs,
)
from pipeline.extract.vocab import Block
from pipeline.materialize.config import MaterializeConfig
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import (
    BLOCK_BATTLE_RECORD,
    BLOCK_CHARACTER_GRAPH,
    BLOCK_CLUE_BOARD,
    BLOCK_DEDUCTION_BOARD,
    BLOCK_MUSIC_RELEASES,
    BLOCK_SEASON_SUMMARY,
    ViewKey,
)
from pipeline.materialize.node import RenderPrompts, assemble_view
from pipeline.materialize.project import ProjectionContext
from pipeline.materialize.schema_registry import validate_view
from pipeline.process.models import SummaryKind, season_unit_id

from tests.support.extract_builders import filled_payload
from tests.support.materialize import (
    FixtureLlm,
    InMemoryMaterializeRepo,
    delta,
    entity_name,
    summary,
)

ANIME = 42
BOUNDARY = 3
SUBJECT = f"{ANIME}:character:subject"
TARGET = f"{ANIME}:character:target"
SEASON_TEXT = "시즌 롤링 요약 본문"

# 회차 축 — 경계 3이 시즌 2의 첫 회차다(통산·시즌 내 회차가 갈려야 축 혼동이 드러난다).
AXIS: tuple[tuple[int, int, int], ...] = ((1, 1, 1), (2, 1, 2), (3, 2, 1))

_MODEL_ID = (("generation", "gemini-3.5-flash"),)
_BLOCK_IDS = [b.value for b in Block]
# 카드 전량을 코드가 만드는 블록은 추출 콜이 없다 — 추출 경로를 도는 표의 모수에서 뺀다.
EXTRACTED_BLOCKS = [b for b in Block if not block_is_code_owned(b)]
_EXTRACTED_IDS = [b.value for b in EXTRACTED_BLOCKS]


def _mint(_name: str) -> str:
    """이름 → 참조 id(추출 민팅의 자리) — 대상 인물은 하나로 모은다."""
    return TARGET


def _deltas(block: Block) -> list:
    """이 블록의 delta 집합 — 관계도만 **대상 인물 노드 delta**를 하나 더 둔다.

    관계 엣지는 그 뷰에 노드가 있는 인물로만 이어진다(없는 노드로의 엣지는 드롭 — 미노출 fail-safe).
    한 delta짜리 픽스처는 그 드롭이 정상 경로인지 결손인지 구분하지 못한다.

    카드 전량을 코드가 만드는 블록은 **delta가 하나도 없는 것이 정상 상태**다 — 픽스처도 비운다.
    """
    if block_is_code_owned(block):
        return []
    records = [
        delta(
            "d1",
            block=block.value,
            n=BOUNDARY,
            fold_key=SUBJECT,
            payload=inject_entity_refs(
                block, filled_payload(block), subject_id=SUBJECT, mint_name=_mint
            ),
            season=2,
            anime_id=ANIME,
        )
    ]
    if block is Block.CHARACTER_GRAPH:
        target_payload = filled_payload(block)
        target_payload["characters"][0]["relations"] = []
        records.append(
            delta(
                "d2",
                block=block.value,
                n=BOUNDARY,
                fold_key=TARGET,
                payload=inject_entity_refs(
                    block, target_payload, subject_id=TARGET, mint_name=_mint
                ),
                season=2,
                anime_id=ANIME,
            )
        )
    return records


def _repo(block: Block) -> InMemoryMaterializeRepo:
    return InMemoryMaterializeRepo(
        deltas=_deltas(block),
        names=[
            entity_name(SUBJECT, "주체 인물", reveal=1, lang="ko", anime_id=ANIME),
            entity_name(TARGET, "대상 인물", reveal=1, lang="ko", anime_id=ANIME),
        ],
        summary_rows=[
            summary(
                season_unit_id(ANIME, 2),
                kind=SummaryKind.SEASON.value,
                unit_id=season_unit_id(ANIME, 2),
                boundary_n=BOUNDARY,
                text=SEASON_TEXT,
                anime_id=ANIME,
            )
        ],
        context=ProjectionContext(
            anime_title="작품",
            season_id=2,
            episode_id=1,
            episode_title="3화 제목",
            episode_axis=AXIS,
        ),
    )


def _assemble(block: Block):
    repo = _repo(block)
    return repo, assemble_view(
        ViewKey(ANIME, BOUNDARY, "ko", block.value),
        repo=repo,
        config=MaterializeConfig(
            relevance_k=10,
            relevance_similarity_threshold=0.0,
            relevance_recent_window=1,
            relevance_item_cap=12,
            relevance_episode_item_cap=2,
            relevance_similarity_reserve=4,
            timeline_window_episodes=4,
            strengthen_merge_cap=4,
            compaction_min_items=6,
            ability_description_max_chars=400,
            compaction_max_cards=5,
            compaction_cards_per_episode=2,
            battle_recent_limit=3,
            deduction_column_total=12,
            relation_node_target=14,
            music_release_limit=20,
            k_view=2,
            semantic_clean_sample_rate=0.1,
            semantic_enabled=False,
            cast_match_ratio_min=0.5,
            compaction_semantic_threshold=0.75,
            compaction_semantic_max_group=4,
            compaction_semantic_max_chars=1000,
            compaction_card_max_chars=600,
            compaction_card_target_chars=480,
            ability_row_limit=12,
            battle_open_window_episodes=4,
        ),
        localizer=Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize="p1"),
    )


@pytest.mark.parametrize("block", EXTRACTED_BLOCKS, ids=_EXTRACTED_IDS)
def test_derived_payload_materializes_into_a_valid_view(block: Block) -> None:
    """유도 스키마 적합 payload → 조립 → 뷰 계약 통과(격리 0)."""
    _, outcome = _assemble(block)
    view = outcome.record.payload.get("view")
    assert outcome.record.isolation_marker is None, outcome.projection_errors
    assert validate_view(block.value, view) == []


@pytest.mark.parametrize("block", EXTRACTED_BLOCKS, ids=_EXTRACTED_IDS)
def test_view_carries_no_internal_entity_reference(block: Block) -> None:
    """내부 참조 필드는 게시 뷰에 남지 않는다(resolve 산출로 치환)."""
    _, outcome = _assemble(block)
    rendered = str(outcome.record.payload)
    for ref in ("entityId", "characterEntityId", "userEntityId"):
        assert ref not in rendered


def test_empty_fold_still_yields_a_deterministic_empty_view() -> None:
    """delta 0인 경계도 **빈 카드**로 성립한다 — 필수 컨테이너 부재로 격리하지 않는다."""
    repo = InMemoryMaterializeRepo(context=ProjectionContext(episode_axis=AXIS))
    outcome = assemble_view(
        ViewKey(ANIME, BOUNDARY, "ko", BLOCK_CLUE_BOARD),
        repo=repo,
        config=MaterializeConfig(
            relevance_k=10,
            relevance_similarity_threshold=0.0,
            relevance_recent_window=1,
            relevance_item_cap=12,
            relevance_episode_item_cap=2,
            relevance_similarity_reserve=4,
            timeline_window_episodes=4,
            strengthen_merge_cap=4,
            compaction_min_items=6,
            ability_description_max_chars=400,
            compaction_max_cards=5,
            compaction_cards_per_episode=2,
            battle_recent_limit=3,
            deduction_column_total=12,
            relation_node_target=14,
            music_release_limit=20,
            k_view=2,
            semantic_clean_sample_rate=0.1,
            semantic_enabled=False,
            cast_match_ratio_min=0.5,
            compaction_semantic_threshold=0.75,
            compaction_semantic_max_group=4,
            compaction_semantic_max_chars=1000,
            compaction_card_max_chars=600,
            compaction_card_target_chars=480,
            ability_row_limit=12,
            battle_open_window_episodes=4,
        ),
        localizer=Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize="p1"),
    )
    assert outcome.record.isolation_marker is None
    assert outcome.record.payload["view"]["clue"] == []


def test_clue_item_axis_is_stamped_from_the_delta_coordinates() -> None:
    """항목 회차 좌표는 delta 좌표 + 회차 축 매핑에서 온다(payload가 아니라 코드)."""
    _, outcome = _assemble(Block.CLUE_BOARD)
    item = outcome.record.payload["view"]["clue"][0]
    assert (item["seasonNumber"], item["episodeNumber"]) == (2, 1)  # 통산 3 = 시즌 2의 1화


def test_battle_start_episode_is_stamped_and_conclusion_closes_it() -> None:
    """전투 시작 회차 = 그 fold 키의 첫 등장 회차. 픽스처는 결판 선언(required 불리언 자동
    참)을 담으므로 같은 회차로 닫힌다 — 선언 없는 열림 경로는 종료 판정 스위트가 고정한다."""
    _, outcome = _assemble(Block.BATTLE_RECORD)
    item = outcome.record.payload["view"]["battle"][0]
    assert (item["startEp"], item["endEp"]) == (BOUNDARY, BOUNDARY)
    assert "concluded" not in item  # 추출 전용 필드는 뷰에 나가지 않는다


def test_season_cards_come_from_the_axis_with_no_delta_at_all() -> None:
    """시즌 카드는 delta가 **0건이어도** 나온다 — 목록·구간이 회차 축에서 오기 때문이다.

    이 블록은 추출 콜이 없어 delta 0건이 정상 상태다. 그 상태에서 카드가 비면 격리로 떨어지고
    (빈 payload는 계약 스키마에 걸린다) 항상 나와야 하는 블록이 통째로 사라진다 — 실제로 종전
    구조에서 그 일이 났다. 축이 아는 시즌은 전부 나온다는 것을 여기서 못 박는다.
    """
    repo, outcome = _assemble(Block.SEASON_SUMMARY)
    assert repo.deltas == []  # 픽스처가 아니라 계약이다 — 이 블록엔 delta가 없다
    assert outcome.record.isolation_marker is None, outcome.projection_errors
    cards = outcome.record.payload["view"]["season"]
    assert [(c["seasonNum"], c["startEpNum"], c["endEpNum"]) for c in cards] == [(1, 1, 2), (2, 3, 3)]


def test_season_title_is_made_from_the_number_in_the_view_language() -> None:
    """제목은 시즌 번호에서 만든다 — 원천 표를 믿지 않는다(분할이 우리 축과 다른 표가 있다)."""
    _, outcome = _assemble(Block.SEASON_SUMMARY)
    assert [c["summaryTitle"] for c in outcome.record.payload["view"]["season"]] == [
        "시즌 1",
        "시즌 2",
    ]


def test_season_card_takes_its_body_from_the_rolling_summary() -> None:
    """시즌 카드 본문 = process 롤링 요약. 요약 미확보 시즌은 빈 본문으로 두고 카드는 남긴다."""
    _, outcome = _assemble(Block.SEASON_SUMMARY)
    bodies = {c["seasonNum"]: c["summaryDescription"] for c in outcome.record.payload["view"]["season"]}
    assert bodies[2] == SEASON_TEXT
    assert bodies[1] == ""  # 없는 요약을 지어내지 않는다


def test_music_artist_feeds_the_fallback_query_and_leaves_the_view() -> None:
    """추출 가수는 fallback 검색 질의 재료다 — 질의에 실리고 뷰 계약에는 남지 않는다."""
    from tests.support.extract_builders import filled_payload as _payload

    artist = _payload(Block.MUSIC_RELEASES, text="가수")["music"][0]["artist"]
    _, outcome = _assemble(Block.MUSIC_RELEASES)
    item = outcome.record.payload["view"]["music"][0]
    assert "artist" not in item
    assert "fixture+fixture" in item["youtubeLink"]  # `<가수> <곡명>` 질의(공백 `+` 결합)
    assert artist == "가수"


def test_deduction_meta_counts_are_aggregated_by_code() -> None:
    """열별 카운트는 코드 집계다 — LLM 어휘에 없고 뷰에는 있다."""
    _, outcome = _assemble(Block.DEDUCTION_BOARD)
    view = outcome.record.payload["view"]
    assert view["meta"] == {name: len(items) for name, items in view["columns"].items()}


def test_character_relation_target_is_rendered_as_a_resolved_name() -> None:
    """관계 대상은 참조로 저장되고 뷰에서 resolve 표시명이 된다(raw 이름 경로 부재)."""
    _, outcome = _assemble(Block.CHARACTER_GRAPH)
    character = outcome.record.payload["view"]["characters"][0]
    assert character["name"] == "주체 인물"
    assert [rel["characterName"] for rel in character["relations"]] == ["대상 인물"]


def test_every_block_with_entity_slots_is_covered_by_the_roundtrip() -> None:
    """참조 배선이 있는 블록이 늘면 왕복 검증도 같이 늘어야 한다(빠진 블록의 무증상 통과 방지)."""
    assert set(BLOCK_ENTITY_REFS) <= set(Block)
    assert {b.value for b in BLOCK_ENTITY_REFS} == {BLOCK_CHARACTER_GRAPH, "ability-table"}


_ = (BLOCK_BATTLE_RECORD, BLOCK_MUSIC_RELEASES, BLOCK_SEASON_SUMMARY, BLOCK_DEDUCTION_BOARD)
