"""압축 카드 대체 — 항목 단위 상한·카드 배열 교체·raw 폴백·해시 정합(개정).

사용자 실검수의 요구는 「요약 문단을 곁들여라」가 아니라 「**json list에 담기는 개수 자체가 압축된
개수여야 한다**」였다. 그래서 여기서 보는 계약은 배열 그 자체다 — 선택이 항목 단위로 잘리고, 임계를
넘으면 카드가 배열을 **대체**하며, 어느 실패 경로에서도 배열이 비지 않는다(raw 폴백).

카드 **생산**은 앞선 압축 단계 소관이라 이 스위트는 그 단계를 조립 앞에 한 번 돌려 놓고 뷰가 그
산출을 어떻게 싣는지를 본다(생산 단위 자체의 계약은 `test_materialize_compact_node.py`).

실 LLM 0 — compaction·번역·심판 전부 픽스처.
"""

from __future__ import annotations

import dataclasses

import pytest
from pipeline.materialize import recipe
from pipeline.materialize.config import MaterializeConfig
from pipeline.materialize.gates import count_mask_tokens
from pipeline.materialize.limits import COMPACTABLE_PROSE_BLOCKS, PROSE_ITEM_KEYS, ViewLimits
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import (
    BLOCK_ABILITY_TABLE,
    BLOCK_CLUE_BOARD,
    BLOCK_MUSIC_RELEASES,
    BLOCK_SEASON_SUMMARY,
    BLOCK_TIMELINE,
    BLOCK_WORLD_MEMO,
    ViewKey,
)
from pipeline.materialize.node import (
    CARD_DISCARD_RETRY_LIMIT,
    V120_CARD_SALT,
    RenderPrompts,
    _legacy_card_version,
    assemble_view,
    block_view_key,
    build_prefix,
    card_expected_but_absent,
    prefix_input_hash,
    prefix_pass1,
)
from pipeline.materialize.schema_registry import is_valid_view, validate_view
from pipeline.process.models import SummaryKind
from pipeline.process.summary import (
    block_summary_key,
    compaction_body_digest,
    decode_cards,
    decode_discard,
    encode_cards,
)

from tests.support.materialize import (
    FixtureLlm,
    FixtureSummaryLlm,
    InMemoryMaterializeRepo,
    arc,
    delta,
    entity_name,
    filler_delta,
    name_policy,
    produce_cards,
    song_link,
)

ANIME = 42
_MODEL_ID = (("generation", "gemini-3.5-flash"), ("scoring", "gemini-3.1-pro"))
_PROMPTS = RenderPrompts(localize="localize-v1", compaction=("compact-v1",))



def _config(**kw) -> MaterializeConfig:
    base = {
        "relevance_k": 10,
        "relevance_similarity_threshold": 0.0,
        "relevance_recent_window": 1,
        "relevance_item_cap": 12,
        "relevance_episode_item_cap": 2,
        "relevance_similarity_reserve": 4,
        # 회차 구간 카드 테스트가 타임라인 블록으로 옮겨 왔다 — 창을 넓혀 두어야 경계 이하 항목이 종전
        # 단서 블록(임계 0.0)처럼 전부 선택된다.
        "timeline_window_episodes": 99,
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


def _clue(delta_id: str, *, n: int, items: int = 1) -> object:
    """타임라인 delta 1건 — `items`개의 항목을 싣는다(delta 하나가 항목 여럿인 실측 형태).

    이름이 `_clue`인 것은 역사다: 회차 구간 카드 테스트가 단서 블록으로 쓰였는데, 단서정리가 의미
    클러스터 축으로 옮겨 가면서(검수 결정 — 후보 유지·유사 주제만 병합) 회차 구간 카드의 본보기는
    같은 항목 스키마를 가진 타임라인이 됐다.
    """
    return delta(
        delta_id,
        block=BLOCK_TIMELINE,
        n=n,
        text=f"timeline evidence {n}",
        payload={
            "timeline": [
                {"title": f"{delta_id}-단서{index}", "description": f"본문 {index}"}
                for index in range(items)
            ]
        },
    )


def _clue_item(delta_id: str, *, title: str, n: int, vec=None) -> object:
    """단서 delta 1건(항목 1개) — `vec` = 저장 임베딩(의미 클러스터 축 재료)."""
    return delta(
        delta_id,
        block=BLOCK_CLUE_BOARD,
        n=n,
        text=f"clue {title}",
        payload={"clue": [{"title": title, "description": f"{title} 본문"}]},
        embedding=vec,
    )


def _compact(repo, *, key, config=None, summary_llm=None, prompts=_PROMPTS):
    """조립 앞의 카드 생산 단계를 그 좌표 하나에 대해 돌린다 — 프로덕션과 같은 노드·같은 산식."""
    return produce_cards(
        repo,
        key=key,
        config=config or _config(),
        llm=summary_llm,
        model_identity=_MODEL_ID,
        render_prompts=prompts,
    )


def _assemble(repo, *, key, config=None, llm=None, summary_llm=None, prompts=_PROMPTS):
    """카드 생산 → 뷰 조립. 압축 클라이언트를 준 호출은 앞 단계를 함께 돌린 것과 같다."""
    if summary_llm is not None:
        _compact(repo, key=key, config=config, summary_llm=summary_llm, prompts=prompts)
    localizer = Localizer(llm or FixtureLlm(), model="gemini-3.5-flash")
    return assemble_view(
        key,
        repo=repo,
        config=config or _config(),
        localizer=localizer,
        model_identity=_MODEL_ID,
        render_prompts=prompts,
    )


def _assemble_direct(repo, *, key, config=None, llm=None, summary_llm=None, prompts=_PROMPTS):
    """생산을 조립 안 단계로 태우는 직접 호출 — 프로덕션 경로(assemble_view(summary_llm=...)) 그대로."""
    localizer = Localizer(llm or FixtureLlm(), model="gemini-3.5-flash")
    return assemble_view(
        key,
        repo=repo,
        config=config or _config(),
        localizer=localizer,
        model_identity=_MODEL_ID,
        render_prompts=prompts,
        summary_llm=summary_llm,
    )


def _built(repo, *, key, config=None, prompts=_PROMPTS):
    return build_prefix(
        key,
        repo=repo,
        config=config or _config(),
        model_identity=_MODEL_ID,
        render_prompts=prompts,
    )


def _prefix(repo, *, key, config=None, prompts=_PROMPTS) -> str:
    return prefix_input_hash(
        key,
        repo=repo,
        config=config or _config(),
        model_identity=_MODEL_ID,
        render_prompts=prompts,
    )


def _clue_view(outcome) -> list:
    return outcome.record.payload["view"]["timeline"]


# ── 항목 단위 상한(delta 수와 무관) ───────────────────────────────────
def test_item_cap_bounds_the_array_even_when_one_delta_carries_many_items() -> None:
    # 실측 원인 ①: 상한이 delta 단위라 delta 5건이 카드 9장을 실었다. 축을 항목으로 옮긴다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=9)])
    outcome = _assemble(
        repo,
        key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE),
        config=_config(relevance_item_cap=4, compaction_min_items=99),
    )
    assert len(_clue_view(outcome)) == 4


def test_item_cap_is_effective_at_the_boundary_where_every_candidate_is_recent() -> None:
    # 실측 원인 ②: 최근 창은 임계 무관 통과라 경계 초반에는 선별이 원리적으로 무력했다.
    # 창이 전 후보를 덮어도 항목 예산이 상한을 집행해야 한다.
    repo = InMemoryMaterializeRepo(deltas=[_clue(f"d{n}", n=n, items=2) for n in (1, 2, 3)])
    outcome = _assemble(
        repo,
        key=ViewKey(ANIME, 3, "en", BLOCK_TIMELINE),
        config=_config(relevance_item_cap=3, relevance_recent_window=99, compaction_min_items=99),
    )
    assert len(_clue_view(outcome)) == 3


def test_item_cap_never_empties_the_array_when_one_delta_exceeds_the_budget() -> None:
    # 정보 소실 금지 방향 — 예산보다 큰 후보 하나는 담고 초과분만 자른다(빈 배열이 아니다).
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=8)])
    outcome = _assemble(
        repo,
        key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE),
        config=_config(relevance_item_cap=3, compaction_min_items=99),
    )
    assert len(_clue_view(outcome)) == 3


def test_selected_items_keep_the_episode_ascending_order() -> None:
    # 배열 순서 규약은 항목 축에서도 같다 — 선택은 순위로, 배열 순서는 회차 오름차순으로.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1), _clue("d2", n=3), _clue("d3", n=5)])
    outcome = _assemble(
        repo,
        key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE),
        config=_config(compaction_min_items=99),
    )
    assert [item["episodeNumber"] for item in _clue_view(outcome)] == [1, 3, 5]


# ── 압축 카드 대체 ───────────────────────────────────────────────────
def test_fewer_items_than_the_threshold_stay_raw() -> None:
    # 6 미만 = raw 그대로(압축 콜 0). 짧은 뷰까지 LLM에 태우지 않는다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=5)])
    llm = FixtureSummaryLlm()
    outcome = _assemble(repo, key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE), summary_llm=llm)
    assert len(_clue_view(outcome)) == 5
    assert llm.calls == []
    assert outcome.compaction_applied is False


def test_items_at_the_threshold_are_replaced_by_compaction_cards() -> None:
    # 사용자 요구의 본체: 배열에 담기는 **개수 자체**가 압축된 개수가 된다(요약 문단 병기가 아니다).
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=9)])
    llm = FixtureSummaryLlm()
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    outcome = _assemble(repo, key=key, summary_llm=llm)
    view = outcome.record.payload["view"]
    assert len(view["timeline"]) == 2  # 1화 9항목 → 그 회차 몫 카드 2장(회차당 상한)
    assert "summary" not in view  # 요약 문단 슬롯은 철회됐다(계약 원복).
    assert is_valid_view(BLOCK_TIMELINE, view)
    assert len(llm.calls) == 1  # 뷰당 1콜
    assert outcome.compaction_applied is True


def test_compaction_groups_cover_every_selected_item_in_order() -> None:
    # 그룹은 코드가 회차 경계로 나눈다 — 카드 좌표를 코드가 찍기 위한 전제(회차 좌표는 코드 스탬프).
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=7)])
    llm = FixtureSummaryLlm()
    _assemble(repo, key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE), summary_llm=llm)
    groups = llm.calls[0]
    assert len(groups) == 2  # 회차가 하나뿐이라 그 회차 몫 카드 상한까지만 쪼갠다.
    assert sum(len(group) for group in groups) == 7  # 전 항목이 정확히 한 번씩 들어간다.


def test_compaction_cards_carry_a_code_stamped_representative_episode() -> None:
    # 좌표는 그룹의 **최신 항목**에서 온다(LLM 출력 회차 숫자 미사용).
    repo = InMemoryMaterializeRepo(deltas=[_clue(f"d{n}", n=n, items=2) for n in (1, 2, 3)])
    outcome = _assemble(
        repo,
        key=ViewKey(ANIME, 3, "en", BLOCK_TIMELINE),
        config=_config(compaction_max_cards=3),
        summary_llm=FixtureSummaryLlm(),
    )
    episodes = [item["episodeNumber"] for item in _clue_view(outcome)]
    assert episodes == [1, 2, 3]  # 카드 좌표가 오름차순이고 전부 실재 회차다.


def test_reordered_cards_are_restored_onto_their_own_group_axis() -> None:
    # 모델이 카드 순서를 바꿔 내도 좌표는 원 그룹 축(시간순)을 따른다. 개수 검증만 있던 때에는
    # 뒤집힌 산출이 그대로 통과해 3번 그룹 카드가 1화 좌표를 달았다(회차 표기가 거짓).
    repo = InMemoryMaterializeRepo(deltas=[_clue(f"d{n}", n=n, items=2) for n in (1, 2, 3)])
    outcome = _assemble(
        repo,
        key=ViewKey(ANIME, 3, "en", BLOCK_TIMELINE),
        config=_config(compaction_max_cards=3),
        summary_llm=FixtureSummaryLlm(
            fn=lambda groups: list(
                reversed(
                    [
                        {"group": index, "title": f"g{index}", "description": " / ".join(group)}
                        for index, group in enumerate(groups, start=1)
                    ]
                )
            )
        ),
    )
    cards = _clue_view(outcome)
    assert outcome.compaction_applied is True
    assert [card["title"] for card in cards] == ["g1", "g2", "g3"]
    assert [card["episodeNumber"] for card in cards] == [1, 2, 3]


@pytest.mark.parametrize(
    "fn",
    [
        lambda groups: [{"title": "t", "description": "d"} for _ in groups],
        lambda groups: [{"group": 1, "title": "t", "description": "d"} for _ in groups],
    ],
    ids=["no-group-number", "duplicate-group-number"],
)
def test_cards_whose_group_numbers_are_not_a_permutation_fall_back_to_raw_items(fn) -> None:
    # 번호가 1..N 순열이 아니면 어느 카드가 어느 구간인지 말할 수 없다 — 순서를 추측해 고치느니
    # 원문 항목 배열이 정직하다(실패 방향은 폐기·raw 폴백 그대로).
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    produced = _compact(repo, key=key, summary_llm=FixtureSummaryLlm(fn=fn))
    outcome = _assemble(repo, key=key)

    assert produced.isolated is True  # 폐기는 생산 단계의 격리로 드러난다(조용한 폴백 아님).
    assert outcome.summary_missing is True
    assert outcome.compaction_applied is False
    assert len(_clue_view(outcome)) == 6


def test_compaction_cards_satisfy_the_block_item_schema() -> None:
    # 카드도 그 블록의 항목이다 — 별도 형태를 신설하면 계약이 두 벌이 된다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    outcome = _assemble(
        repo, key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE), summary_llm=FixtureSummaryLlm()
    )
    view = outcome.record.payload["view"]
    assert validate_view(BLOCK_TIMELINE, view) == []
    expected = {"title", "description", "seasonNumber", "episodeNumber"}
    assert all(set(card) == expected for card in view["timeline"])


def test_world_memo_cards_carry_no_episode_axis() -> None:
    # 07 계약에는 항목 좌표가 없다 — 없는 축을 카드에 지어내면 스키마 불통과(격리)가 된다.
    repo = InMemoryMaterializeRepo(
        deltas=[
            delta(
                "w1",
                block=BLOCK_WORLD_MEMO,
                n=1,
                text="world evidence",
                payload={
                    "worldMemo": [
                        {"title": f"설정{index}", "description": "본문"} for index in range(6)
                    ]
                },
            )
        ]
    )
    outcome = _assemble(
        repo, key=ViewKey(ANIME, 5, "en", BLOCK_WORLD_MEMO), summary_llm=FixtureSummaryLlm()
    )
    view = outcome.record.payload["view"]
    assert validate_view(BLOCK_WORLD_MEMO, view) == []
    assert all(set(item) == {"title", "description"} for item in view["worldMemo"])


def _memo(delta_id: str, *, title: str, n: int = 1, vec=None) -> object:
    """세계관 메모 delta 1건(항목 1개 — 실측 형태). `vec` = 저장 임베딩(의미 클러스터 축 재료).

    회차를 흩는 이유: 같은 회차에 다 넣으면 회차당 항목 상한이 선별에서 항목을 떨궈 압축 임계
    미달이 된다 — 여기서 보려는 축은 선별이 아니라 클러스터다."""
    return delta(
        delta_id,
        block=BLOCK_WORLD_MEMO,
        n=n,
        text=f"memo {title}",
        payload={"worldMemo": [{"title": title, "description": f"{title} 본문"}]},
        embedding=vec,
    )


def test_worldmemo_semantic_clusters_replace_only_their_members() -> None:
    """07 압축은 의미 클러스터만 카드로 병합한다 — 카드가 첫 멤버 자리에 서고, 홀로 남은 항목은
    원문 그대로다(부분 대체). 카드에 회차 좌표는 붙지 않는다(없는 축을 지어내지 않는다)."""
    # 벡터는 전부 비음수 좌표다 — 관련도 선별의 앵커 유사도(최근 항목 기준)가 음수로 떨어지면
    # 여기서 보려는 축(클러스터) 밖에서 항목이 빠진다. near 3종은 쌍별 코사인 전부 ≥ 0.75.
    near = ([1.0, 0.0, 0.0, 0.0], [0.98, 0.1, 0.0, 0.0], [0.97, 0.05, 0.1, 0.0])
    repo = InMemoryMaterializeRepo(
        deltas=[
            _memo("a-solo", title="저주", n=1, vec=[0.0, 1.0, 0.0, 0.0]),
            _memo("b-near1", title="주술사", n=2, vec=near[0]),
            _memo("c-solo2", title="주물", n=3, vec=[0.0, 0.0, 1.0, 0.0]),
            _memo("d-near2", title="요구되는 정신 상태", n=4, vec=near[1]),
            _memo("e-near3", title="주술사 레어도", n=5, vec=near[2]),
            _memo("f-solo3", title="주술고전", n=6, vec=[0.0, 0.0, 0.0, 1.0]),
        ]
    )
    llm = FixtureSummaryLlm()
    outcome = _assemble(
        repo, key=ViewKey(ANIME, 6, "en", BLOCK_WORLD_MEMO), summary_llm=llm
    )
    view = outcome.record.payload["view"]["worldMemo"]
    assert outcome.compaction_applied is True
    assert len(view) == 4  # 6항목 → 클러스터 3장이 카드 1장으로, 솔로 3장은 원문
    assert view[0]["title"] == "저주"  # 카드는 첫 멤버 자리(둘째 칸)
    assert "주술사" in view[1]["description"] and "주술사 레어도" in view[1]["description"]
    assert [item["title"] for item in view[2:]] == ["주물", "주술고전"]  # 원문 무손상
    assert all(set(item) == {"title", "description"} for item in view)  # 좌표 무스탬프
    assert len(llm.calls) == 1 and len(llm.calls[0]) == 1  # 클러스터 1그룹만 콜에 실린다
    assert llm.length_rules[-1][0] == 480  # 길이 가드는 생성 목표를 요구한다(상한 600은 게이트가 본다)


def test_worldmemo_without_embeddings_never_merges() -> None:
    """임베딩 없는 항목은 어떤 클러스터에도 못 든다 — 근거 없이 안 묶는다(압축 콜 0·원문 전량)."""
    repo = InMemoryMaterializeRepo(
        deltas=[_memo(f"m{i}-item", title=f"메모{i}", n=i + 1) for i in range(6)]
    )
    llm = FixtureSummaryLlm()
    outcome = _assemble(repo, key=ViewKey(ANIME, 6, "en", BLOCK_WORLD_MEMO), summary_llm=llm)
    assert llm.calls == []
    assert outcome.compaction_applied is False
    assert len(outcome.record.payload["view"]["worldMemo"]) == 6


def test_worldmemo_adjacent_but_unrelated_items_never_merge() -> None:
    """사고 재현 박제 — 배열에서 인접해도 의미가 무관하면 절대 안 묶인다(「악마의 열매」+「위대한
    항로」가 위치 인접만으로 한 카드가 됐던 원인 변수는 이 축에 입력 자체가 아니다)."""
    # 상호 직교(코사인 0) — 음수 좌표를 안 쓰는 이유는 관련도 앵커 유사도가 음수로 떨어지면
    # 선별이 항목을 떨궈 이 테스트의 축(클러스터 불성립)이 가려지기 때문이다.
    axes = tuple([1.0 if j == i else 0.0 for j in range(6)] for i in range(6))
    repo = InMemoryMaterializeRepo(
        deltas=[
            _memo(f"m{i}-item", title=f"메모{i}", n=i + 1, vec=list(axes[i])) for i in range(6)
        ]
    )
    llm = FixtureSummaryLlm()
    outcome = _assemble(repo, key=ViewKey(ANIME, 6, "en", BLOCK_WORLD_MEMO), summary_llm=llm)
    assert llm.calls == []
    assert outcome.compaction_applied is False
    assert [item["title"] for item in outcome.record.payload["view"]["worldMemo"]] == [
        f"메모{i}" for i in range(6)
    ]


def test_non_prose_block_is_not_driven_for_compaction() -> None:
    # 프로즈 3블록 전부가 압축 대상이다 — 07도 든다. 다른 것은 그룹 축뿐이다: 04·05는 회차 경계,
    # 07은 의미 클러스터(회차 좌표가 없어 위치로 자르면 무관 주제가 붙는다 — 그 사고가 폐기 이유).
    assert {BLOCK_CLUE_BOARD, BLOCK_TIMELINE, BLOCK_WORLD_MEMO} == set(PROSE_ITEM_KEYS)
    assert set(PROSE_ITEM_KEYS) == COMPACTABLE_PROSE_BLOCKS
    music = delta(
        "m1",
        block=BLOCK_MUSIC_RELEASES,
        n=1,
        payload={"music": [{"title": "곡", "artist": "가수", "type": "OP", "description": "설명"}]},
    )
    repo = InMemoryMaterializeRepo(deltas=[music], song_rows=[song_link("s1", "곡")])
    llm = FixtureSummaryLlm()
    outcome = _assemble(repo, key=ViewKey(ANIME, 3, "en", BLOCK_MUSIC_RELEASES), summary_llm=llm)
    assert llm.calls == []
    assert outcome.compaction_applied is False


def test_filler_overlay_lane_is_not_compacted() -> None:
    # 압축 근거는 캐논 선별분이다 — 오버레이 레인에 같은 카드를 복제하면 근거와 표시가 어긋난다.
    repo = InMemoryMaterializeRepo(
        deltas=[
            delta(
                "c1",
                block=BLOCK_TIMELINE,
                n=1,
                payload={
                    "timeline": [
                        {"title": f"캐논{index}", "description": "본편"} for index in range(6)
                    ]
                },
            ),
            filler_delta(
                "f1",
                block=BLOCK_TIMELINE,
                n=3,
                arc_id="arc1",
                payload={
                    "timeline": [
                        {"title": f"필러{index}", "description": "번외"} for index in range(6)
                    ]
                },
            ),
        ],
        arcs=[arc("arc1", start=2, end=4)],
    )
    outcome = _assemble(
        repo, key=ViewKey(ANIME, 3, "en", BLOCK_TIMELINE), summary_llm=FixtureSummaryLlm()
    )
    payload = outcome.record.payload
    assert len(payload["view"]["timeline"]) == 2  # 캐논 레인은 1화 몫 카드 2장으로 압축됐다.
    assert len(payload["filler_overlay"]["view"]["timeline"]) == 6  # 오버레이는 원문 그대로.


# ── 폴백(정보 소실 금지 방향) ────────────────────────────────────────
def test_compaction_failure_falls_back_to_the_capped_raw_items() -> None:
    # 카드 개수 위반 = 압축 실패 → raw 폴백. 빈 배열이 아니라 상한까지 잘린 원문이다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=20)])
    llm = FixtureSummaryLlm(fn=lambda groups: [{"title": "one", "description": "x"}])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    _compact(repo, key=key, summary_llm=llm)
    outcome = _assemble(repo, key=key)

    assert len(_clue_view(outcome)) == 12  # relevance_item_cap
    assert outcome.summary_missing is True
    assert outcome.compaction_applied is False
    assert outcome.record.isolation_marker is None  # 뷰 폴백은 격리가 아니다(게시된다).


def test_leaked_cards_are_kept_and_masked_by_the_publish_gate() -> None:
    """누출은 폐기 사유가 아니다 — 카드는 원문 항목과 같은 배열로 gate①을 지나 같은 토큰으로
    가려진다. 실측(진격의 거인 1~37화): 누출 폐기 27건 전부 원문 항목에도 같은 이름이 있었고, 폴백
    원문은 그 이름을 마스킹한 채 게시됐다 — 폐기가 막은 스포일러는 0건, 잃은 것은 압축뿐이었다."""
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1, items=6)],
        policy_rows=[name_policy("a:historia", "Historia", reveal_start=52)],
    )
    llm = FixtureSummaryLlm(
        fn=lambda groups: [
            {"group": index, "title": "T", "description": "Historia betrays the party."}
            for index, _ in enumerate(groups, start=1)
        ]
    )
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    produced = _compact(repo, key=key, summary_llm=llm)
    outcome = _assemble(repo, key=key)

    assert produced.detail["discarded"] is False
    assert produced.detail["leaks"] == 1  # 관측은 남는다
    assert outcome.compaction_applied is True and outcome.summary_missing is False
    assert len(_clue_view(outcome)) < 6  # 카드가 원문 항목 배열을 대체했다
    published = outcome.record.payload
    assert "Historia" not in str(published)  # 게시본에는 이름이 없다 — 게이트가 가렸다
    assert count_mask_tokens(published) >= 1
    assert outcome.record.isolation_marker is None


def test_leaked_cards_are_persisted_for_reuse() -> None:
    """누출 카드도 저장된다 — 저장 본문은 원문 항목(delta)과 같은 이름을 품을 뿐이고, 게시 자리마다
    현행 정책으로 다시 가려진다. 저장하지 않으면 매 조립이 같은 카드를 다시 만든다."""
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1, items=6)],
        policy_rows=[name_policy("a:historia", "Historia", reveal_start=52)],
    )
    _assemble(
        repo,
        key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE),
        summary_llm=FixtureSummaryLlm(
            fn=lambda groups: [
                {"group": index, "title": "T", "description": "Historia betrays."}
                for index, _ in enumerate(groups, start=1)
            ]
        ),
    )
    assert len(repo.block_summaries) == 1


def test_a_shape_discard_is_recorded_but_never_carried_as_cards() -> None:
    # 폐기분이 카드로 실리면 폐기가 폐기가 아니게 된다. 남는 것은 폐기 기록(사유·횟수)뿐이고, 다음
    # 조립은 그 행을 카드로 풀지 못해 원문을 싣는다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    _assemble(
        repo,
        key=key,
        summary_llm=FixtureSummaryLlm(fn=lambda groups: [{"title": "T", "description": "x"}]),
    )
    stored = repo.block_summaries[block_summary_key(ANIME, BLOCK_TIMELINE, block_view_key(5))]
    assert decode_cards(stored.text) is None
    assert decode_discard(stored.text) == ("card-shape", 1)

    outcome = _assemble(repo, key=key)
    assert outcome.compaction_applied is False
    assert outcome.summary_missing is True
    assert len(_clue_view(outcome)) == 6


def _shape_breaker() -> FixtureSummaryLlm:
    return FixtureSummaryLlm(fn=lambda groups: [{"title": "T", "description": "x"}])


def test_discards_of_the_same_input_stop_at_the_retry_limit() -> None:
    """같은 입력으로 매번 폐기되는 카드를 잡마다 다시 만들지 않는다. 일시 폐기(표집 탓)는 상한 안에서
    다음 잡이 다시 만들 수 있어야 하므로 첫 폐기에서 멈추지도 않는다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    llm = _shape_breaker()
    for _ in range(CARD_DISCARD_RETRY_LIMIT + 2):
        _assemble_direct(repo, key=key, summary_llm=llm)

    # 조립 한 번 = 첫 콜 + 형태 재호출 1회 — 폐기 기록의 시도 횟수는 조립 단위로 센다.
    assert len(llm.calls) == 2 * CARD_DISCARD_RETRY_LIMIT
    stored = repo.block_summaries[block_summary_key(ANIME, BLOCK_TIMELINE, block_view_key(5))]
    assert decode_discard(stored.text) == ("card-shape", CARD_DISCARD_RETRY_LIMIT)


def test_a_view_at_the_retry_limit_is_not_reassembled_for_its_card() -> None:
    # 상한에 이른 뷰까지 「카드를 실어야 하는데 없다」로 읽으면 카드는 안 만들면서 조립만 매 잡 돈다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    llm = _shape_breaker()
    config = _config()
    _assemble_direct(repo, key=key, summary_llm=llm)
    assert card_expected_but_absent(key, _built(repo, key=key), config=config) is True
    for _ in range(CARD_DISCARD_RETRY_LIMIT - 1):
        _assemble_direct(repo, key=key, summary_llm=llm)
    assert card_expected_but_absent(key, _built(repo, key=key), config=config) is False


def test_a_new_input_retries_a_card_that_reached_the_retry_limit() -> None:
    # 폐기 횟수는 그 입력(버전)에만 걸린다 — 새 회차가 들어와 그룹이 바뀌면 처음부터 다시 센다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    llm = _shape_breaker()
    for _ in range(CARD_DISCARD_RETRY_LIMIT):
        _assemble_direct(repo, key=key, summary_llm=llm)
    repo.deltas.append(_clue("d2", n=3, items=2))
    ok = FixtureSummaryLlm()
    outcome = _assemble_direct(repo, key=key, summary_llm=ok)

    assert len(ok.calls) == 1
    assert outcome.compaction_applied is True


def test_a_transport_failure_during_card_production_falls_back_to_raw_items() -> None:
    # 전송 실패(타임아웃·쿼터)는 폐기와 같은 폴백 축이다 — 예외가 새면 러너가 뷰 유닛을 통째로
    # 실패·격리로 적어, 카드 한 장의 429가 그 좌표의 두 언어 게시본을 날린다(적대 검증 회귀 그물).
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=9)])

    class _TransportBoom:
        def compact_cards(self, *args, **kwargs):
            raise RuntimeError("quota")

    outcome = _assemble_direct(
        repo, key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE), summary_llm=_TransportBoom()
    )
    assert len(_clue_view(outcome)) == 9  # capped raw 폴백 — 게시는 유지된다
    assert outcome.summary_missing is True
    assert outcome.compaction_discard_reason == "transport:RuntimeError"
    assert outcome.record.isolation_marker is None
    assert repo.block_summaries == {}  # 입력 탓이 아니다 — 폐기 횟수를 쌓지 않고 다음 잡이 다시 시도한다


def test_a_run_abort_during_card_production_is_not_absorbed_as_a_raw_fallback() -> None:
    # 계정 차단·콜 예산 소진은 카드 한 장의 실패가 아니다 — 폴백으로 흡수하면 남은 뷰 전부가 같은 차단을
    # 맞으며 압축 없이 게시되고 런은 멈추지 않는다.
    from llm.transport import LlmAccountBlocked

    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=9)])

    class _Blocked:
        def compact_cards(self, *args, **kwargs):
            raise LlmAccountBlocked("m", 429, 1, provider_code="enforced_spend_limit_reached")

    with pytest.raises(LlmAccountBlocked):
        _assemble_direct(repo, key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE), summary_llm=_Blocked())


def test_view_without_a_summary_client_keeps_the_capped_raw_items() -> None:
    # 압축 경계 미주입 = 상한까지 잘린 원문 배열(fail-safe).
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=9)])
    outcome = _assemble(repo, key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE))
    assert len(_clue_view(outcome)) == 9
    assert is_valid_view(BLOCK_TIMELINE, outcome.record.payload["view"])


# ── 게이트 통과(카드도 원문과 같은 경로) ──────────────────────────────
def test_cards_are_masked_by_the_gate_the_compaction_gate_cannot_see() -> None:
    # 이중 게이트의 실측: 압축 누출 게이트는 **정책 행 표면**만 보고, gate①은 거기에 더해
    # 과차단 엔티티의 resolve 표시명까지 본다. 정책 표면 밖 표기로 새어 나온 미래 이름은
    # 압축을 통과하고 gate①에서 마스킹된다 — 카드가 문자열 리프 전수 경로를 타는 덕이다.
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1, items=6)],
        names=[entity_name("a:zeke", "Beast Titan", reveal=52, lang="en")],
        policy_rows=[name_policy("a:zeke", "Zeke", reveal_start=52)],
    )
    llm = FixtureSummaryLlm(
        fn=lambda groups: [
            {"group": index, "title": "T", "description": "The clue points at Beast Titan."}
            for index, _ in enumerate(groups, start=1)
        ]
    )
    outcome = _assemble(repo, key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE), summary_llm=llm)
    assert outcome.summary_discarded is False  # 압축 게이트는 못 본다(정책 표면 밖 표기).
    assert "Beast Titan" not in str(outcome.record.payload)
    assert count_mask_tokens(outcome.record.payload) > 0


def test_cards_are_translated_on_the_ko_view() -> None:
    # localize도 문자열 리프 전수 경로다 — 압축 전용 번역 배선 없이 ko 뷰 카드가 한국어가 된다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    outcome = _assemble(
        repo,
        key=ViewKey(ANIME, 5, "ko", BLOCK_TIMELINE),
        llm=FixtureLlm(default="번역"),
        summary_llm=FixtureSummaryLlm(
            fn=lambda groups: [
                {"group": index, "title": "T", "description": "compacted"}
                for index, _ in enumerate(groups, start=1)
            ]
        ),
    )
    assert all(item["description"] == "번역compacted" for item in _clue_view(outcome))


# ── 근거 항등(divergence 0) ──────────────────────────────────────────
def test_compaction_input_is_exactly_the_items_the_view_carries() -> None:
    # 압축 근거 = 뷰가 실을 항목. 재현이 아니라 **같은 값**이라 갈릴 여지가 없다.
    repo = InMemoryMaterializeRepo(deltas=[_clue(f"d{n}", n=n, items=2) for n in (1, 2, 3, 4)])
    llm = FixtureSummaryLlm()
    _assemble(
        repo,
        key=ViewKey(ANIME, 4, "en", BLOCK_TIMELINE),
        config=_config(relevance_item_cap=6),
        summary_llm=llm,
    )
    fed = [text for group in llm.calls[0] for text in group]
    assert len(fed) == 6  # 상한까지 잘린 선택분 전량이 근거다.
    stored = repo.block_summaries[block_summary_key(ANIME, BLOCK_TIMELINE, block_view_key(4))]
    assert stored.kind is SummaryKind.BLOCK
    assert decode_cards(stored.text) is not None


# ── 재사용(content-addressed) ────────────────────────────────────────
def test_cards_are_reused_when_the_content_version_matches() -> None:
    # 재물질화가 데이터-only 변경으로 돌 때 프로즈 뷰당 +1콜이 상수로 붙지 않게 하는 축.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    llm = FixtureSummaryLlm()
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    first = _assemble(repo, key=key, summary_llm=llm)
    again = _compact(repo, key=key, summary_llm=llm)
    second = _assemble(repo, key=key)

    assert len(llm.calls) == 1
    assert again.detail["produced"] is False
    assert _clue_view(second) == _clue_view(first)


def test_both_language_views_carry_the_one_card_the_stage_produced() -> None:
    # 요약 유닛 키에 언어 축이 없다 — 생산 단위도 언어가 없어 카드 한 장을 두 언어가 함께 싣는다.
    # 언어가 생산을 떠맡던 시절에는 먼저 도착한 쪽만 싣고 다른 쪽이 원문으로 굳는 조합이 있었다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    llm = FixtureSummaryLlm()
    _compact(repo, key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE), summary_llm=llm)
    en = _assemble(repo, key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE))
    ko = _assemble(
        repo, key=ViewKey(ANIME, 5, "ko", BLOCK_TIMELINE), llm=FixtureLlm(default="번역")
    )

    assert len(llm.calls) == 1
    assert en.compaction_applied is True
    assert ko.compaction_applied is True
    assert en.summary_missing is False
    assert ko.summary_missing is False


def test_cards_regenerate_when_the_item_cap_changes_the_selection() -> None:
    # 같은 delta 집합 위에서 항목 상한만 줄여도 압축 대상이 달라진다 — 옛 카드 재사용은 스테일이다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=12)])
    llm = FixtureSummaryLlm()
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    _assemble(repo, key=key, summary_llm=llm, config=_config(relevance_item_cap=12))
    _assemble(repo, key=key, summary_llm=llm, config=_config(relevance_item_cap=8))
    assert len(llm.calls) == 2


def test_cards_are_reused_when_only_the_compact_prompt_changes() -> None:
    """압축 프롬프트는 제조법이다 — 비용 때문에 손봐도 기존 카드를 그대로 싣는다(새 카드부터 적용).

    제조법이 카드 버전에 들어 있던 시절에는 프롬프트 한 줄 손질이 전 작품의 카드를 다시 만들었고, 카드
    문장이 바뀌니 원어 재채점 → 한국어 재번역 → 한국어 재채점이 줄줄이 따라왔다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    llm = FixtureSummaryLlm()
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    _assemble(repo, key=key, summary_llm=llm, prompts=_PROMPTS)
    _assemble(
        repo,
        key=key,
        summary_llm=llm,
        prompts=RenderPrompts(localize="localize-v1", compaction=("compact-v2",)),
    )
    assert len(llm.calls) == 1


def test_cards_regenerate_when_the_compaction_generation_rises(monkeypatch) -> None:
    """산출을 바꾸려는 변경은 압축 세대를 올린다 — 그러면 같은 선택이어도 카드를 다시 만든다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    llm = FixtureSummaryLlm()
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    _assemble(repo, key=key, summary_llm=llm)
    monkeypatch.setitem(recipe.GENERATIONS, recipe.AXIS_COMPACTION, 2)
    _assemble(repo, key=key, summary_llm=llm)
    assert len(llm.calls) == 2


def test_cards_stay_reused_when_only_the_name_policy_changes() -> None:
    """카드 프롬프트는 이름 정책을 싣지 않는다 — 정책이 바뀌어도 모델 입력이 한 글자도 안 바뀌므로
    다시 만들면 같은 입력으로 문장만 바뀐 카드가 나온다. 게시본은 게이트가 현행 정책으로 가린다.

    실측(진격의 거인 1~94화 반영 잡): 인물 병합 한 건이 1~47화 가림 목록을 바꿔 카드 82장을 같은
    프롬프트로 다시 썼고, 그중 세계관 3장은 재생산이 길이 상한을 넘어 폐기돼 원문 나열로 떨어졌다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    llm = FixtureSummaryLlm()
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    _assemble(repo, key=key, summary_llm=llm)
    repo.policy_rows.append(name_policy("a:historia", "Historia", reveal_start=52))
    again = _compact(repo, key=key, summary_llm=llm)
    second = _assemble(repo, key=key)

    assert len(llm.calls) == 1
    assert again.detail["produced"] is False
    assert second.compaction_applied is True


def _regrouped_memo_repo(c_vec) -> InMemoryMaterializeRepo:
    near = ([1.0, 0.0, 0.0, 0.0], [0.98, 0.1, 0.0, 0.0], [0.97, 0.05, 0.1, 0.0])
    return InMemoryMaterializeRepo(
        deltas=[
            _memo("a-solo", title="저주", n=1, vec=[0.0, 1.0, 0.0, 0.0]),
            _memo("b-near1", title="주술사", n=2, vec=near[0]),
            _memo("c-moves", title="주물", n=3, vec=c_vec),
            _memo("d-near2", title="요구되는 정신 상태", n=4, vec=near[1]),
            _memo("e-near3", title="주술사 레어도", n=5, vec=near[2]),
            _memo("f-solo3", title="주술고전", n=6, vec=[0.0, 0.0, 0.0, 1.0]),
        ]
    )


def test_cards_regenerate_when_the_groups_change_under_the_same_selection() -> None:
    """재임베딩으로 의미 클러스터가 다시 묶이면 선택이 같아도 카드 콜 입력이 바뀐다. 선택 서명으로만
    재사용을 판정하던 때는 옛 카드(다른 묶음의 요약)가 새 묶음 자리에 그대로 실렸다."""
    key = ViewKey(ANIME, 6, "en", BLOCK_WORLD_MEMO)
    first = _regrouped_memo_repo([0.0, 0.0, 1.0, 0.0])  # 주물은 홀로
    llm = FixtureSummaryLlm()
    _assemble(first, key=key, summary_llm=llm)
    second = _regrouped_memo_repo([0.96, 0.08, 0.05, 0.0])  # 주물이 주술사 묶음에 든다
    second.block_summaries = dict(first.block_summaries)
    assert _built(second, key=key).selection.signature == _built(first, key=key).selection.signature

    outcome = _assemble(second, key=key, summary_llm=llm)

    assert len(llm.calls) == 2
    assert len(llm.calls[1][0]) == 4
    assert outcome.compaction_applied is True
    assert "주물" in outcome.record.payload["view"]["worldMemo"][1]["description"]


def _long_cards(chars: int) -> FixtureSummaryLlm:
    return FixtureSummaryLlm(
        fn=lambda groups: [
            {"group": index, "title": "T", "description": "가" * chars}
            for index, _ in enumerate(groups, start=1)
        ]
    )


def test_semantic_block_cards_are_judged_against_their_own_cap() -> None:
    """같은 주제 항목의 사실을 합치는 세계관 카드는 첫 시도가 600자를 넘기 쉽다(실측 최대 782자) —
    의미 묶음 블록만 따로 둔 판정 상한 안이면 싣는다. 회차 구간 카드(타임라인)는 공용 상한 그대로다."""
    config = _config(compaction_semantic_card_max_chars=850)
    memo_key = ViewKey(ANIME, 6, "en", BLOCK_WORLD_MEMO)
    memo = _assemble(
        _regrouped_memo_repo([0.0, 0.0, 1.0, 0.0]), key=memo_key, config=config,
        summary_llm=_long_cards(700),
    )
    timeline_key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    timeline = _assemble(
        InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)]), key=timeline_key,
        config=config, summary_llm=_long_cards(700),
    )

    assert memo.compaction_applied is True
    assert timeline.compaction_applied is False
    assert timeline.summary_missing is True


def test_changing_the_semantic_card_cap_regenerates_no_stored_card() -> None:
    # 판정 상한은 카드 버전 밖이다 — 올리거나 내려도 이미 실린 카드의 뷰 해시가 그대로다.
    key = ViewKey(ANIME, 6, "en", BLOCK_WORLD_MEMO)
    repo = _regrouped_memo_repo([0.0, 0.0, 1.0, 0.0])
    llm = FixtureSummaryLlm()
    outcome = _assemble(repo, key=key, summary_llm=llm)
    assert outcome.compaction_applied is True

    raised = _config(compaction_semantic_card_max_chars=850)
    assert _prefix(repo, key=key, config=raised) == outcome.record.input_hash
    _assemble_direct(repo, key=key, config=raised, summary_llm=llm)
    assert len(llm.calls) == 1


def test_timeline_cards_are_judged_against_their_own_cap() -> None:
    """자막 기반 회차는 한 회차를 접은 타임라인 카드가 600자를 넘기 쉽다 — 타임라인 판정 상한 안이면
    싣고, 그 상한도 넘으면 종전처럼 원문 나열로 떨어진다."""
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    config = _config(compaction_timeline_card_max_chars=750)

    within = _assemble(
        InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)]), key=key,
        config=config, summary_llm=_long_cards(700),
    )
    beyond = _assemble(
        InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)]), key=key,
        config=config, summary_llm=_long_cards(800),
    )

    assert within.compaction_applied is True
    assert beyond.compaction_applied is False
    assert beyond.summary_missing is True


def test_changing_the_timeline_card_cap_regenerates_no_stored_card() -> None:
    # 판정 상한은 카드 버전 밖이다 — 올려도 이미 실린 타임라인 카드의 뷰 해시가 그대로다.
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    llm = FixtureSummaryLlm()
    outcome = _assemble(repo, key=key, summary_llm=llm)
    assert outcome.compaction_applied is True

    raised = _config(compaction_timeline_card_max_chars=750)
    assert _prefix(repo, key=key, config=raised) == outcome.record.input_hash
    _assemble_direct(repo, key=key, config=raised, summary_llm=llm)
    assert len(llm.calls) == 1


def _stamp_as_old_formula(repo, *, key) -> str:
    """저장 카드 행을 옛 산식(선택 서명 + 이 경계의 이름 정책 + v1.2.0 운영 salt) 버전으로 되돌려 놓는다."""
    prefix = _built(repo, key=key)
    legacy = _legacy_card_version(
        key,
        prefix.selection,
        limits=ViewLimits.from_config(_config()),
        salt=V120_CARD_SALT,
        policy_rows=repo.name_policy(ANIME),
    )
    stored_key = block_summary_key(ANIME, key.block_type, block_view_key(key.boundary_n))
    repo.block_summaries[stored_key] = dataclasses.replace(
        repo.block_summaries[stored_key], version=legacy
    )
    return legacy


def test_a_card_stamped_by_the_old_formula_is_carried_without_a_new_call() -> None:
    """산식 교체가 배포 직후 카드 전량을 한 번 더 재생산시키지 않는다. 옛 산식으로 찍힌 행은 현행
    정책으로 옛 산식을 다시 계산해 같으면 싣고, 참조에는 그 버전을 그대로 담는다 — 새 버전을 담으면
    카드가 실린 뷰 전량의 입력 해시가 한 번 흔들려 전부 심판을 다시 탄다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    llm = FixtureSummaryLlm()
    _assemble(repo, key=key, summary_llm=llm)
    legacy = _stamp_as_old_formula(repo, key=key)
    stored_key = block_summary_key(ANIME, BLOCK_TIMELINE, block_view_key(5))
    body = compaction_body_digest(repo.block_summaries[stored_key].text)

    assert _built(repo, key=key).compaction_ref == (stored_key, legacy, body)  # 옛 판의 참조와 같은 값
    carried = _assemble_direct(repo, key=key, summary_llm=llm)

    assert carried.compaction_applied is True
    assert len(llm.calls) == 1
    # 옛 행을 새 버전으로 바꿔 적지 않는다 — 참조가 바뀌면 카드·게시본이 그대로인 판이 심판을 다시 탄다.
    assert repo.block_summaries[stored_key].version == legacy
    assert _built(repo, key=key).compaction_ref == (stored_key, legacy, body)


def _stamp_as_v120_recipe(repo, *, key) -> str:
    """저장 카드 행을 v1.2.0 운영 제조법(그룹 텍스트 + 옛 salt) 버전으로 되돌려 놓는다 — 정의 교체 전 행."""
    stored_key = block_summary_key(ANIME, key.block_type, block_view_key(key.boundary_n))
    row = repo.block_summaries[stored_key]
    current = row.version
    prefix = _built(repo, key=key)
    assert prefix.compaction_ref[1] == current
    old = _card_version_with_salt(repo, key=key, salt=V120_CARD_SALT)
    repo.block_summaries[stored_key] = dataclasses.replace(row, version=old)
    return old


def _card_version_with_salt(repo, *, key, salt: str) -> str:
    from pipeline.materialize.limits import item_text
    from pipeline.materialize.node import _compaction_item_groups
    from pipeline.process.summary import card_version

    prefix = _built(repo, key=key)
    limits = ViewLimits.from_config(_config())
    items = prefix.main_core[PROSE_ITEM_KEYS[key.block_type]]
    groups = _compaction_item_groups(key.block_type, items, selection=prefix.selection, limits=limits)
    return card_version(
        block=key.block_type,
        view_key=block_view_key(key.boundary_n),
        boundary_n=key.boundary_n,
        groups=[[item_text(items[i]) for i in group] for group in groups],
        salt=f"{salt}|chars={limits.compaction_card_max_chars}",
    )


def test_a_card_made_under_the_v120_recipe_is_carried_even_after_the_prompt_changes() -> None:
    """정의 교체 전 운영 제조법으로 찍힌 카드는 1세대 동안 그대로 실린다 — 그 뒤 프롬프트를 손봐도.

    옛 salt를 지금 제조법으로 다시 계산해 맞대면 제조법이 한 번 바뀐 순간 카드 전량이 다시 만들어진다.
    그래서 옛 salt는 v1.2.0 운영 값으로 못 박혀 있다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    llm = FixtureSummaryLlm()
    _assemble(repo, key=key, summary_llm=llm)
    old = _stamp_as_v120_recipe(repo, key=key)
    edited = RenderPrompts(localize="localize-v1", compaction=("compact-v9",))

    carried = _assemble_direct(repo, key=key, summary_llm=llm, prompts=edited)

    assert carried.compaction_applied is True
    assert len(llm.calls) == 1
    stored_key = block_summary_key(ANIME, BLOCK_TIMELINE, block_view_key(5))
    assert repo.block_summaries[stored_key].version == old


def test_a_v120_card_is_regenerated_once_the_compaction_generation_rises(monkeypatch) -> None:
    """옛 운영 제조법 카드는 1세대 산출이다 — 세대를 올리면 더는 받아들이지 않는다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    llm = FixtureSummaryLlm()
    _assemble(repo, key=key, summary_llm=llm)
    _stamp_as_v120_recipe(repo, key=key)
    monkeypatch.setitem(recipe.GENERATIONS, recipe.AXIS_COMPACTION, 2)
    _assemble_direct(repo, key=key, summary_llm=llm)
    assert len(llm.calls) == 2


def test_an_old_formula_card_is_regenerated_once_the_policy_at_its_boundary_changes() -> None:
    # 옛 산식은 정책을 담고 있어 옛 행은 정책 변경에 한 번 다시 만들어진다. 그 뒤로는 새 버전이라
    # 같은 종류의 변경에 더는 흔들리지 않는다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    llm = FixtureSummaryLlm()
    _assemble(repo, key=key, summary_llm=llm)
    _stamp_as_old_formula(repo, key=key)
    repo.policy_rows.append(name_policy("a:historia", "Historia", reveal_start=52))
    _assemble_direct(repo, key=key, summary_llm=llm)
    repo.policy_rows.append(name_policy("a:zeke", "Zeke", reveal_start=60))
    _assemble_direct(repo, key=key, summary_llm=llm)

    assert len(llm.calls) == 2


def test_cards_regenerate_when_an_item_text_is_corrected_in_place() -> None:
    """교정은 같은 delta의 새 판이라 선택 서명(delta#항목)이 그대로다. 카드 버전이 카드 콜 입력의
    함수라 교정된 문장이 들어가면 버전이 바뀌어 카드를 다시 만든다 — 교정 전 문장으로 만든 카드가
    교정 후 판에 실리지 않는다."""
    original = _clue("d1", n=1, items=6)
    repo = InMemoryMaterializeRepo(deltas=[original])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    llm = FixtureSummaryLlm()
    _assemble(repo, key=key, summary_llm=llm)
    items = [dict(item) for item in original.payload["timeline"]]
    items[0]["description"] = "교정된 본문"
    repo.deltas = [
        dataclasses.replace(original, payload={"timeline": items}, version=original.version + 1)
    ]
    outcome = _assemble_direct(repo, key=key, summary_llm=llm)

    assert len(llm.calls) == 2
    assert any("교정된 본문" in text for group in llm.calls[1] for text in group)
    assert outcome.compaction_applied is True


@pytest.mark.parametrize("path", ["produced", "discarded", "old-formula"])
def test_the_first_pass_digest_matches_what_the_assembly_stamped(path) -> None:
    """조립 안에서 카드 행이 바뀐 판(생산·폐기 기록)과 옛 산식 카드를 실은 판도 판별 1패스가 같은
    지문을 낸다 — 갈리면 그 뷰는 다음 잡마다 1패스 불일치로 재생성된다(산출은 맞아서 아무도 모른다)."""
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    if path == "old-formula":
        _assemble(repo, key=key, summary_llm=FixtureSummaryLlm())
        _stamp_as_old_formula(repo, key=key)
    llm = _shape_breaker() if path == "discarded" else FixtureSummaryLlm()
    outcome = _assemble_direct(repo, key=key, summary_llm=llm)

    recomputed = prefix_pass1(
        key, repo=repo, config=_config(), model_identity=_MODEL_ID, render_prompts=_PROMPTS
    )
    assert outcome.record.prefix_pass1_digest == recomputed.digest
    assert _prefix(repo, key=key) == outcome.record.input_hash


def test_an_old_formula_card_that_no_longer_fits_the_groups_is_regenerated() -> None:
    # 옛 산식은 그룹 축을 못 본다 — 카드 수가 지금 그룹 수와 다른 옛 행을 싣기로 하면, 조립은 개수가
    # 안 맞아 원문을 싣고 생산은 「있다」로 건너뛰어 그 뷰가 원문 나열로 굳는다.
    key = ViewKey(ANIME, 6, "en", BLOCK_WORLD_MEMO)
    repo = _regrouped_memo_repo([0.0, 0.0, 1.0, 0.0])
    llm = FixtureSummaryLlm()
    _assemble(repo, key=key, summary_llm=llm)
    _stamp_as_old_formula(repo, key=key)
    stored_key = block_summary_key(ANIME, BLOCK_WORLD_MEMO, block_view_key(6))
    repo.block_summaries[stored_key] = dataclasses.replace(
        repo.block_summaries[stored_key],
        text=encode_cards([{"title": "a", "description": "b"}] * 2),
    )

    outcome = _assemble(repo, key=key, summary_llm=llm)

    assert len(llm.calls) == 2
    assert outcome.compaction_applied is True


def test_the_view_records_the_digest_of_the_card_body_it_actually_carried() -> None:
    # 압축 성분은 (행 키, 콘텐츠 버전)뿐이라 「같은 키·같은 버전에 다른 본문」을 못 본다(카드 행이
    # 지워지면 실제로 서는 상태다 — 재생성 산출이 LLM이라 직전 본문과 같지 않다). 그 상태를 다음 잡의
    # 후보 산출이 보려면 이 판이 무엇을 실었는지가 판에 남아야 한다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    outcome = _assemble(repo, key=key, summary_llm=FixtureSummaryLlm())
    stored = repo.block_summaries[block_summary_key(ANIME, BLOCK_TIMELINE, block_view_key(5))]
    assert outcome.record.compaction_body_digest == compaction_body_digest(stored.text)


def test_the_reusing_language_view_records_the_same_body_digest() -> None:
    # 두 언어가 카드 행 하나를 공유한다 — 지문이 갈리면 한쪽이 매 잡 낡음으로 잡힌다(헛 재생성).
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    llm = FixtureSummaryLlm()
    en = _assemble(repo, key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE), summary_llm=llm)
    ko = _assemble(
        repo,
        key=ViewKey(ANIME, 5, "ko", BLOCK_TIMELINE),
        llm=FixtureLlm(default="번역"),
        summary_llm=llm,
    )
    assert ko.record.compaction_body_digest == en.record.compaction_body_digest


@pytest.mark.parametrize(
    ("items", "summary_llm"),
    [(3, FixtureSummaryLlm()), (9, None)],
    ids=["below-threshold", "no-compaction-client"],
)
def test_a_view_that_carries_no_card_records_an_empty_body_digest(items, summary_llm) -> None:
    # 빈 값이 「이 판은 카드를 싣지 않는다」의 표식이다 — 채우면 카드 행의 부재가 정상인 뷰가 매 잡
    # 낡음으로 잡혀 재생성된다(없애려던 헛 재물질화가 다른 이름으로 돌아온다).
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=items)])
    outcome = _assemble(
        repo, key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE), summary_llm=summary_llm
    )
    assert outcome.record.compaction_body_digest == ""


# ── 입력 해시 정합 ───────────────────────────────────────────────
def test_prefix_hash_matches_the_assembled_hash_for_a_compacted_view() -> None:
    # 프리픽스가 담는 카드 id는 **생산 없이** 계산한 기대 버전이다 — 조립 해시와 갈리면 그 뷰는
    # 매 잡 재물질화된다(exists 영구 False).
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6), _clue("d2", n=3)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    outcome = _assemble(repo, key=key, summary_llm=FixtureSummaryLlm())
    assert _prefix(repo, key=key) == outcome.record.input_hash


def test_prefix_hash_matches_for_a_view_below_the_compaction_threshold() -> None:
    # 임계 미만 뷰는 실을 요약 행이 없다 — 프리픽스가 유령 요약 id를 담으면 해시가 영구히 갈린다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=2)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    outcome = _assemble(repo, key=key, summary_llm=FixtureSummaryLlm())
    assert _prefix(repo, key=key) == outcome.record.input_hash


def test_a_view_assembled_without_its_card_goes_stale_once_the_card_exists() -> None:
    """카드 부재로 원문을 실은 판과 카드를 실은 판이 **같은 해시**이면 그 뷰는 영원히 안 풀린다.

    실측으로 그렇게 굳은 뷰가 20장이었다 — 같은 경계에서 한국어는 카드를 실었는데 영어는 못 실었고,
    영어 판의 저장 해시가 「카드 있음」과 구별되지 않아 재물질화 판별이 매번 「이미 있음」으로 스킵했다.
    참조에 실재 본문 지문이 들어간 뒤로는 카드가 서는 순간 그 판이 낡음으로 잡힌다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    without_card = _assemble(repo, key=key)  # 앞 단계가 카드를 못 만든 상태로 조립된 판
    assert without_card.summary_missing is True
    assert _prefix(repo, key=key) == without_card.record.input_hash  # 그 시점엔 정합

    _compact(repo, key=key, summary_llm=FixtureSummaryLlm())

    assert _prefix(repo, key=key) != without_card.record.input_hash


def test_a_card_rewritten_at_the_same_version_also_goes_stale() -> None:
    """콘텐츠 버전은 「무엇으로 만들 것인가」의 함수라 같은 버전의 본문 교체를 못 본다.

    카드 행이 지워졌다 다시 서면 산출이 LLM이라 직전 본문과 같지 않은데, 참조가 버전까지였을 때는
    그 교체가 해시에 안 보여 뷰가 옛 본문을 실은 채 남았다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    outcome = _assemble(repo, key=key, summary_llm=FixtureSummaryLlm())
    stored_key = block_summary_key(ANIME, BLOCK_TIMELINE, block_view_key(5))
    repo.block_summaries.pop(stored_key)
    _compact(repo, key=key, summary_llm=FixtureSummaryLlm(text="다른 본문"))

    assert _prefix(repo, key=key) != outcome.record.input_hash


def test_item_cap_change_is_a_rematerialize_trigger() -> None:
    # 상한 재튜닝이 해시 밖이면 노출량이 줄어도 게시본은 그대로다.
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=12)])
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    assert _prefix(repo, key=key, config=_config(relevance_item_cap=12)) != _prefix(
        repo, key=key, config=_config(relevance_item_cap=6)
    )


def test_other_views_cards_do_not_disturb_this_view_hash() -> None:
    # 성분↔후보 규칙 1:1(RULE_SUMMARY_UNIT = 「해당 뷰 자신」). 작품 전량을 담으면 어느 뷰가 카드를
    # 생산할 때마다 나머지 전 뷰가 재물질화 후보가 되어 매 라운드 전량 재생성이 반복된다.
    repo = InMemoryMaterializeRepo(
        deltas=[
            *[_clue_item(f"c{i}", title=f"단서{i}", n=1) for i in range(6)],
            delta(
                "t1",
                block=BLOCK_TIMELINE,
                n=1,
                text="timeline evidence",
                payload={
                    "timeline": [
                        {"title": f"사건{index}", "description": "본문"} for index in range(6)
                    ]
                },
            ),
        ]
    )
    clue_key = ViewKey(ANIME, 5, "en", BLOCK_CLUE_BOARD)
    before = _assemble(repo, key=clue_key, summary_llm=FixtureSummaryLlm()).record.input_hash
    _assemble(repo, key=ViewKey(ANIME, 5, "en", BLOCK_TIMELINE), summary_llm=FixtureSummaryLlm())
    assert _prefix(repo, key=clue_key) == before


# ── 계약 원복 ────────────────────────────────────────────────────────
def test_prose_contracts_reject_the_withdrawn_summary_slot() -> None:
    # 종전 요약 문단 슬롯은 철회됐다 — 남아 있으면 additionalProperties:false로 격리.
    # 타임라인은 항목 하한 1이 걸린 필수 블록이라 빈 배열로는 이 축을 못 본다 — 항목을 채워 둔다.
    item = {"title": "사건", "seasonNumber": 1, "episodeNumber": 1, "description": "내용"}
    for block, array_key, items in (
        (BLOCK_CLUE_BOARD, "clue", []),
        (BLOCK_TIMELINE, "timeline", [item]),
        (BLOCK_WORLD_MEMO, "worldMemo", []),
    ):
        view = {"seasonId": 1, "episodeId": 1, "episodeAbsolute": 1, array_key: items}
        assert validate_view(block, view) == []
        assert validate_view(block, {**view, "summary": "요약 문단"}) != []


# ── 회차 축 종단(실측 분포 재현) ─────────────────────────────────────
# 실측(원피스 1~3화) 단서 delta 분포: 1화 6·2화 7·3화 8건(각 1항목). 경계 3 뷰가 2·3화만 싣고 1화를
# 통째로 잃었고, 압축 카드 좌표도 [2,3,3,3,3]이라 2화 내용이 3화 카드에 섞여 있었다.
_LIVE_CLUE = {1: 6, 2: 7, 3: 8}


def _live_repo() -> InMemoryMaterializeRepo:
    return InMemoryMaterializeRepo(
        deltas=[
            delta(
                f"{ep}-{index:02d}",
                block=BLOCK_TIMELINE,
                n=ep,
                fold_key=f"21:timeline:k{ep}-{index}",
                text=f"clue {ep}-{index}",
                payload={"timeline": [{"title": f"ep{ep}-{index}", "description": "본문"}]},
                embedding=[1.0, 0.15 * ((ep + index) % 5)],
            )
            for ep, count in _LIVE_CLUE.items()
            for index in range(count)
        ]
    )


def _live_config() -> MaterializeConfig:
    return _config(relevance_recent_window=2, relevance_similarity_threshold=0.6)


def test_boundary_cutoff_view_carries_every_episode_up_to_the_boundary() -> None:
    """실측 회귀 — 경계 3 단서 보드에 1·2·3화가 전부 실린다(1화 소실 폐기)."""
    outcome = _assemble(
        _live_repo(),
        key=ViewKey(ANIME, 3, "en", BLOCK_TIMELINE),
        config=_live_config(),
        summary_llm=FixtureSummaryLlm(),
    )
    assert sorted({card["episodeNumber"] for card in _clue_view(outcome)}) == [1, 2, 3]


def test_every_compaction_card_names_the_episode_it_actually_covers() -> None:
    """카드 좌표 ↔ 실제 회차 1:1 — 회차당 카드는 config 상한 이하다."""
    outcome = _assemble(
        _live_repo(),
        key=ViewKey(ANIME, 3, "en", BLOCK_TIMELINE),
        config=_live_config(),
        summary_llm=FixtureSummaryLlm(),
    )
    cards = _clue_view(outcome)
    episodes = [card["episodeNumber"] for card in cards]
    assert episodes == sorted(episodes)  # 회차 오름차순(경계 밖으로 튀는 좌표 없음).
    for episode in set(episodes):
        assert episodes.count(episode) <= 2  # compaction_cards_per_episode
    assert is_valid_view(BLOCK_TIMELINE, outcome.record.payload["view"])


# ── 재물질화 판별 반경(과거 경계 뷰 보호) ──────────────────────────────
def _season_summary(boundary: int, *, version: str):
    """시즌 요약 한 행. **버전은 콘텐츠 해시**라 본문과 함께 움직인다 — 두 값을 갈라 두면 실물에
    없는 상태(버전만 바뀌고 본문은 같음)를 만들어, 성분이 렌더될 본문을 보는지 id를 보는지 구별할 수
    없는 픽스처가 된다."""
    from pipeline.process.models import season_unit_id

    from tests.support.materialize import summary

    return summary(
        f"season:{ANIME}:1:n={boundary}",
        kind="season-summary",
        # 유닛 id 규약은 생산·소비가 공유한다(`project._season_summary_text`) — 여기서만 다르게
        # 적으면 그 요약은 카드에 실리지 않고, 성분이 렌더 여부를 본다는 사실이 가려진다.
        unit_id=season_unit_id(ANIME, 1),
        boundary_n=boundary,
        text=f"{boundary}화까지의 시즌 요약({version})",
        anime_id=ANIME,
        version=version,
    )


def test_a_new_episode_summary_does_not_flip_a_past_boundary_hash() -> None:
    """새 회차 요약이 서면 **그 회차 이하 뷰만** 다시 만들어져야 한다.

    실측(3~4화 증분): 요약 키가 경계별인데 해시 성분은 작품 전량이라, 3·4화 시즌요약이 서는 순간
    경계 1 뷰의 해시까지 뒤집혔다 — 그 뷰가 원리적으로 쓸 수 없는 요약인데도. 과거 경계 뷰 40장이
    다시 만들어졌고 그중 31장은 payload가 바이트 단위로 같았다. 회차가 늘수록 증분 비용이 회차²로
    자라는 자리다.
    """
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1, items=1)],
        summary_rows=[_season_summary(1, version="v1")],
    )
    key = ViewKey(anime_id=ANIME, boundary_n=1, lang="ko", block_type=BLOCK_TIMELINE)
    before = _prefix(repo, key=key)

    # 새 회차가 들어와 그 회차 요약이 선다(경계 1 뷰는 이 요약을 쓸 수 없다).
    repo.summary_rows.append(_season_summary(3, version="v1"))

    assert _prefix(repo, key=key) == before


def test_a_summary_at_or_below_the_boundary_still_flips_the_hash() -> None:
    """좁히기가 과하면 반대 병이 난다 — 그 경계가 실제로 쓰는 요약이 갱신되면 다시 만들어져야 한다."""
    # 상류 요약이 core에 실리는 곳은 시즌요약 블록 하나뿐이다(`project.build_season_cards`) —
    # 그 블록에서 봐야 「실제로 쓰는 요약」이 갱신되는 경우를 재는 것이다. 카드는 그 블록 delta로
    # 시즌을 묶어 서므로 delta도 같은 블록이어야 한다.
    repo = InMemoryMaterializeRepo(
        deltas=[
            delta(
                "s1",
                block=BLOCK_SEASON_SUMMARY,
                n=1,
                payload={"summaryTitle": "동쪽 바다 편"},
            )
        ],
        summary_rows=[_season_summary(1, version="v1")],
    )
    key = ViewKey(anime_id=ANIME, boundary_n=3, lang="ko", block_type=BLOCK_SEASON_SUMMARY)
    before = _prefix(repo, key=key)

    repo.summary_rows[0] = _season_summary(1, version="v2")  # 같은 요약의 내용이 바뀌었다

    assert _prefix(repo, key=key) != before


def test_an_unrelated_new_character_does_not_flip_a_past_boundary_hash() -> None:
    """1000화짜리 작품에서 500화 인물이 등재됐다고 1화 뷰가 다시 만들어질 이유가 없다.

    이름 노출 정책은 작품 전역이라 새 인물 한 명이 전 경계 뷰의 해시를 뒤집었다. 그 인물의 표기가
    이 뷰 본문에 없으면 마스킹은 문자열 치환이라 산출을 바꿀 수 없다 — 성분에서 빼는 근거다.
    """
    from tests.support.materialize import name_policy

    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1, items=1)],
        policy_rows=[name_policy("luffy", "루피", reveal_start=1, anime_id=ANIME)],
    )
    key = ViewKey(anime_id=ANIME, boundary_n=1, lang="ko", block_type=BLOCK_TIMELINE)
    before = _prefix(repo, key=key)

    # 한참 뒤 회차에 처음 나오는 인물이 등재된다(이 뷰 본문에는 흔적이 없다).
    repo.policy_rows.append(name_policy("robin", "니코 로빈", reveal_start=500, anime_id=ANIME))

    assert _prefix(repo, key=key) == before


def test_a_policy_change_on_a_name_this_view_actually_carries_still_flips_the_hash() -> None:
    """좁히기가 과하면 교정이 안 닿는 뷰가 조용히 생긴다 — 본문에 있는 이름은 반드시 잡혀야 한다."""
    from tests.support.materialize import name_policy

    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1, items=1)],
        # 단서 카드 본문이 그 이름을 싣는다(`_clue`의 description = "단서 발견 …").
        policy_rows=[name_policy("clue", "단서", reveal_start=None, anime_id=ANIME)],
    )
    key = ViewKey(anime_id=ANIME, boundary_n=1, lang="ko", block_type=BLOCK_TIMELINE)
    before = _prefix(repo, key=key)

    repo.policy_rows[0] = name_policy("clue", "단서", reveal_start=1, anime_id=ANIME)  # 노출 확정

    assert _prefix(repo, key=key) != before


# ── 프롬프트 반경(재물질화 폭) ────────────────────────────────────────
def test_translation_prompt_edit_leaves_every_view_hash_alone() -> None:
    """번역 프롬프트는 제조법이다 — 손봐도 어느 뷰의 입력 해시도 움직이지 않는다(새 뷰부터 적용).

    종전에는 번역 프롬프트가 번역 뷰의 성분이라, 비용을 줄이려는 문구 손질 하나가 기존 작품의 번역 뷰
    전량을 다시 번역하고 다시 채점했다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=2)])
    en = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    ko = ViewKey(ANIME, 5, "ko", BLOCK_TIMELINE)
    edited = RenderPrompts(localize="localize-v2", compaction=_PROMPTS.compaction)

    assert _prefix(repo, key=en, prompts=edited) == _prefix(repo, key=en, prompts=_PROMPTS)
    assert _prefix(repo, key=ko, prompts=edited) == _prefix(repo, key=ko, prompts=_PROMPTS)


def test_translation_generation_moves_only_views_that_translate(monkeypatch) -> None:
    """번역 세대를 올리면 번역 뷰만 다시 만들어진다 — 원어 뷰는 번역 콜이 아예 없다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=2)])
    en = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    ko = ViewKey(ANIME, 5, "ko", BLOCK_TIMELINE)
    before_en, before_ko = _prefix(repo, key=en), _prefix(repo, key=ko)
    monkeypatch.setitem(recipe.GENERATIONS, recipe.AXIS_TRANSLATION, 2)

    assert _prefix(repo, key=en) == before_en
    assert _prefix(repo, key=ko) != before_ko


def test_compaction_prompt_edit_leaves_every_view_hash_alone() -> None:
    """압축 프롬프트도 제조법이다 — 손봐도 해시가 안 움직이고, 기존 카드가 그대로 실린다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=8)])
    prose = ViewKey(ANIME, 5, "ko", BLOCK_TIMELINE)
    structured = ViewKey(ANIME, 5, "ko", BLOCK_ABILITY_TABLE)
    edited = RenderPrompts(localize=_PROMPTS.localize, compaction=("compact-v2",))

    assert _prefix(repo, key=structured, prompts=edited) == _prefix(
        repo, key=structured, prompts=_PROMPTS
    )
    assert _prefix(repo, key=prose, prompts=edited) == _prefix(repo, key=prose, prompts=_PROMPTS)


def test_compaction_generation_moves_only_blocks_that_compact(monkeypatch) -> None:
    """압축 세대를 올리면 압축 콜을 태우는 원어 뷰만 움직인다 — 압축이 없는 블록은 그대로다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=8)])
    prose = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    structured = ViewKey(ANIME, 5, "en", BLOCK_ABILITY_TABLE)
    before_prose, before_structured = _prefix(repo, key=prose), _prefix(repo, key=structured)
    monkeypatch.setitem(recipe.GENERATIONS, recipe.AXIS_COMPACTION, 2)

    assert _prefix(repo, key=structured) == before_structured
    assert _prefix(repo, key=prose) != before_prose


def test_overlong_ability_descriptions_are_compressed_and_short_ones_kept() -> None:
    """능력 설명이 임계를 넘는 행만 압축기를 태운다 — 실패·무단축 산출·미주입은 원문 유지."""
    from pipeline.materialize.models import BLOCK_ABILITY_TABLE, ViewKey
    from pipeline.materialize.node import _compress_ability_descriptions

    class _Prefix:
        def __init__(self, rows):
            self.main_core = {"rows": rows}

    class _Config:
        ability_description_max_chars = 20

    long_text = "가" * 40
    rows = [
        {"user": "u", "ability": "a", "description": long_text},
        {"user": "u", "ability": "b", "description": "짧다"},
    ]
    key = ViewKey(42, 3, "en", BLOCK_ABILITY_TABLE)
    calls: list[str] = []

    def compressor(text: str) -> str:
        calls.append(text)
        return "핵심만"

    _compress_ability_descriptions(key, _Prefix(rows), config=_Config(), compressor=compressor)
    assert calls == [long_text]  # 임계 초과 행만
    assert rows[0]["description"] == "핵심만" and rows[1]["description"] == "짧다"

    # 실패(None)·무단축(더 긴 산출)은 원문 유지.
    rows2 = [{"description": long_text}]
    _compress_ability_descriptions(
        key, _Prefix(rows2), config=_Config(), compressor=lambda _t: None
    )
    assert rows2[0]["description"] == long_text
    _compress_ability_descriptions(
        key, _Prefix(rows2), config=_Config(), compressor=lambda _t: "나" * 100
    )
    assert rows2[0]["description"] == long_text


def test_ability_compress_prompt_joins_only_ability_view_hash_components() -> None:
    """압축 프롬프트 성분은 능력표 뷰에만 실린다 — 다른 블록이 프롬프트 편집에 재물질화되지 않게."""
    from pipeline.materialize.node import RenderPrompts

    prompts = RenderPrompts(localize="L", ability_compress="A")
    assert "A" in prompts.for_view(block="ability-table", lang="en")
    assert "A" not in prompts.for_view(block="clue-board", lang="en")


def test_items_within_an_episode_follow_the_citation_line_order() -> None:
    """회차 안 항목은 인용 줄 순(서사 순서)이다 — 슬러그 알파벳순이면 사건이 서술 순서와 무관하게
    섞인다(실측: 타임라인 1화). 인용 없는 delta는 회차 내 맨 뒤."""
    from pipeline.materialize.limits import select_prose_items

    from tests.support.materialize import delta as make_delta

    def rec(delta_id, fold_key, lines):
        d = make_delta(delta_id, block="timeline", n=1,
                       payload={"timeline": [{"title": delta_id}]})
        return d.__class__(**{**d.__dict__, "fold_key": fold_key, "citation_lines": tuple(lines)})

    ranked = [
        rec("a-late", "113415:timeline:a-late", (40,)),
        rec("z-early", "113415:timeline:z-early", (3, 55)),
        rec("m-nocite", "113415:timeline:m-nocite", ()),
        rec("k-mid", "113415:timeline:k-mid", (20,)),
    ]
    selection = select_prose_items(ranked, block="timeline", item_cap=10)
    order = [r.delta_id for r in selection.records]
    assert order == ["z-early", "k-mid", "a-late", "m-nocite"]


def test_restore_raw_items_reverts_a_mixed_card_array_wholesale() -> None:
    """혼합 배열(카드+원문 — 07 부분 대체)도 심판 복원은 배열 전체를 원문으로 되돌린다 —
    복원 재료(raw_items)가 대체 전 전량이라 오병합이 나도 정보 무손실로 한 번에 풀린다."""
    from pipeline.materialize.view_repair import _restore_raw_items

    raw = (
        {"title": "주술사", "description": "a"},
        {"title": "요구되는 정신 상태", "description": "b"},
        {"title": "주물", "description": "c"},
    )
    core = {
        "worldMemo": [
            {"title": "통합 카드", "description": "a b"},
            {"title": "주물", "description": "c"},
        ]
    }
    assert _restore_raw_items(core, "worldMemo", ("worldMemo", raw)) is True
    assert core["worldMemo"] == list(raw)
    # 이미 원문이면 수리로 안 친다(같은 값 재기입은 진행이 아니다 — 정체 판정 보호).
    assert _restore_raw_items(core, "worldMemo", ("worldMemo", raw)) is False


def test_battles_within_an_episode_follow_the_citation_line_order() -> None:
    """같은 회차에 끝난 전투도 인용 줄 순(서사 순서)이다 — 종전 슬러그 알파벳순은 2화에서
    「면접」을 「10초 테스트」보다 먼저 실었다(서사 역순). 무인용 전투는 회차 안 맨 뒤이고,
    다른 블록은 종전 키 그대로다(순서는 입력 해시 성분 — 반경을 전투로 한정)."""
    from pipeline.materialize.models import BLOCK_BATTLE_RECORD, BLOCK_WORLD_MEMO
    from pipeline.materialize.node import _fold_order_key

    from tests.support.materialize import delta as make_delta

    def rec(delta_id, fold_key, n, lines):
        d = make_delta(delta_id, block=BLOCK_BATTLE_RECORD, n=n)
        return d.__class__(**{**d.__dict__, "fold_key": fold_key, "citation_lines": tuple(lines)})

    interview = rec("d1", "113415:battle:masamichi-interview", 2, (40,))
    spar = rec("d2", "113415:battle:sukuna-ten-second-spar", 2, (7, 12))
    uncited = rec("d3", "113415:battle:aaa-no-citation", 2, ())
    first_ep = rec("d0", "113415:battle:zzz-first-episode", 1, (90,))

    ordered = sorted(
        [interview, uncited, spar, first_ep],
        key=lambda d: _fold_order_key(BLOCK_BATTLE_RECORD, d),
    )
    assert [d.delta_id for d in ordered] == ["d0", "d2", "d1", "d3"]
    # 1차 키는 여전히 회차 오름차순(d0), 같은 회차 안은 최소 인용 줄(d2→d1), 무인용은 맨 뒤(d3).
    assert _fold_order_key(BLOCK_WORLD_MEMO, interview) == (
        2, "113415:battle:masamichi-interview", "d1",
    )


# ── 04 단서정리: 회차 구간 카드가 아니라 의미 클러스터(검수 결정) ─────────────────
def test_clueboard_unrelated_items_stay_raw_even_above_the_threshold() -> None:
    """단서정리는 임계 이상이어도 회차 구간으로 카드에 눌러 담지 않는다 — 후보는 그대로 두고 유사 주제만
    합친다(검수 결정). 서로 무관한 항목 6개 = 카드 0·콜 0·원문 6."""
    axes = tuple([1.0 if j == i else 0.0 for j in range(6)] for i in range(6))
    repo = InMemoryMaterializeRepo(
        deltas=[_clue_item(f"c{i}", title=f"단서{i}", n=i + 1, vec=list(axes[i])) for i in range(6)]
    )
    llm = FixtureSummaryLlm()
    outcome = _assemble(repo, key=ViewKey(ANIME, 6, "en", BLOCK_CLUE_BOARD), summary_llm=llm)
    assert llm.calls == []
    assert outcome.compaction_applied is False
    assert [item["title"] for item in outcome.record.payload["view"]["clue"]] == [
        f"단서{i}" for i in range(6)
    ]


def test_clueboard_semantic_clusters_only_merge_within_one_episode() -> None:
    """의미가 가까워도 회차가 다르면 한 카드로 묶지 않는다 — 카드 좌표는 최신 항목 것이라 섞이면 이전
    회차 내용이 최신 회차로 표기된다. 같은 회차의 근접 항목만 카드 1장이 된다."""
    near = ([1.0, 0.0, 0.0, 0.0], [0.98, 0.1, 0.0, 0.0], [0.97, 0.05, 0.1, 0.0])
    repo = InMemoryMaterializeRepo(
        deltas=[
            _clue_item("a", title="정체 A", n=3, vec=near[0]),
            _clue_item("b", title="정체 B", n=3, vec=near[1]),
            _clue_item("c", title="정체 C", n=5, vec=near[2]),  # 근접하지만 다른 회차
            _clue_item("d", title="지하실", n=1, vec=[0.0, 1.0, 0.0, 0.0]),
            _clue_item("e", title="주사", n=2, vec=[0.0, 0.0, 1.0, 0.0]),
            _clue_item("f", title="좌표", n=4, vec=[0.0, 0.0, 0.0, 1.0]),
        ]
    )
    llm = FixtureSummaryLlm()
    outcome = _assemble(repo, key=ViewKey(ANIME, 5, "en", BLOCK_CLUE_BOARD), summary_llm=llm)
    assert len(llm.calls) == 1 and len(llm.calls[0]) == 1  # 3화의 A·B만 한 그룹
    view = outcome.record.payload["view"]["clue"]
    assert len(view) == 5  # 6항목 → A·B 카드 1장 + 원문 4
    card = next(item for item in view if "정체 A" in item["description"])
    assert "정체 B" in card["description"] and "정체 C" not in card["description"]
    assert card["episodeNumber"] == 3  # 카드 좌표 = 그 회차


def test_a_card_length_cap_change_keeps_the_stored_cards_and_is_recorded() -> None:
    """카드 길이 상한은 제조법이다 — 바꿔도 기존 카드를 다시 만들지 않고(새 카드부터), 제조 기록에 남는다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=6)])
    llm = FixtureSummaryLlm()
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    first = _assemble_direct(repo, key=key, summary_llm=llm, config=_config(compaction_card_max_chars=600))
    second = _assemble_direct(repo, key=key, summary_llm=llm, config=_config(compaction_card_max_chars=700))

    assert len(llm.calls) == 1
    assert first.record.input_hash == second.record.input_hash
    # 카드를 만든 판은 그때 상한을, 재사용한 판은 직전 판의 기록을 물려받는다.
    assert first.record.build_recipe["compaction"].endswith("|chars=600")
    assert second.record.build_recipe["compaction"] == first.record.build_recipe["compaction"]


def test_a_compaction_generation_bump_does_not_reach_views_below_the_card_threshold(monkeypatch) -> None:
    """임계 미만 뷰는 카드도 압축 콜도 없다 — 압축 세대를 올려도 뒤처진 판이 아니고 해시도 그대로다."""
    from pipeline.materialize.node import generation_behind, prefix_hashes

    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, items=2)])
    llm = FixtureSummaryLlm()
    key = ViewKey(ANIME, 5, "en", BLOCK_TIMELINE)
    out = _assemble(repo, key=key, summary_llm=llm)
    assert not llm.calls and not out.record.compaction_body_digest
    monkeypatch.setitem(recipe.GENERATIONS, recipe.AXIS_COMPACTION, 2)

    assert not generation_behind(out.record, render_prompts=_PROMPTS, model_identity=_MODEL_ID)
    assert out.record.input_hash in prefix_hashes(
        key, repo=repo, config=_config(), model_identity=_MODEL_ID, render_prompts=_PROMPTS
    )
