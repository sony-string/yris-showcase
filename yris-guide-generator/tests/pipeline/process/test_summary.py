"""읽기요약 — 롤링·compaction·recap·누출 폐기·스테일.

전부 결정적 규칙(하 층) — 요약 충실성 judge는 하네스 소관, 이 슬라이스 자체 judge 없음.
"""

from __future__ import annotations

import pytest
from gates.name_exposure import NameExposurePolicyTable
from pipeline.process.config import ProcessConfig
from pipeline.process.models import CANON, FILLER, NamePolicyRow, NameSource, SummaryKind
from pipeline.process.name_policy import build_policy
from pipeline.process.summary import (
    DISCARD_CARD_SHAPE,
    DISCARD_LEAK,
    DISCARD_OVER_LENGTH,
    SeasonLengthLimits,
    build_recap,
    compact_block,
    decode_cards,
    is_stale,
    roll_season,
    roll_season_series,
)

from tests.support.process_builders import FakeSummaryLlm, make_delta, make_entity


def _empty_policy() -> NameExposurePolicyTable:
    return NameExposurePolicyTable.from_rows([])


def _cfg(**kw) -> ProcessConfig:
    base = dict(
        embedding_dimension=3072, embedding_char_cap=1000, ko_name_coverage_threshold=0.8,
        person_deterministic_stage_threshold=0.0,
        recap_window_k=12, rollup_interval_k=12, sweep_min_episodes=2, sweep_min_frequency=2,
        season_summary_max_sentences=3, season_summary_max_chars=600,
        season_summary_retry_k=2,
        topic_collision_threshold=0.7,
        cast_match_ratio_min=0.5,
    )
    base.update(kw)
    return ProcessConfig(**base)


def test_roll_season_appends_this_episode_delta_to_prior_version() -> None:
    # 직전 버전 + 이번 회차 delta → ≤N 반영 버전.
    llm = FakeSummaryLlm()
    first = roll_season(
        anime_id=42, unit_id="s1", previous=None,
        episode_delta=make_delta("d1", text="Ep1 happens.", n=1), boundary_n=1,
        llm=llm, name_policy=_empty_policy(),
    )
    assert first.summary is not None
    second = roll_season(
        anime_id=42, unit_id="s1", previous=first.summary,
        episode_delta=make_delta("d2", text="Ep2 happens.", n=2), boundary_n=2,
        llm=llm, name_policy=_empty_policy(),
    )
    assert second.summary is not None
    assert second.summary.boundary_n == 2
    assert "Ep1 happens." in second.summary.text and "Ep2 happens." in second.summary.text
    assert second.summary.source_delta_ids == ("d1", "d2")


def test_roll_season_filler_carries_prior_canon_version() -> None:
    # 캐논 delta만 투입 — 필러 회차 N 버전 = 직전 캐논 버전 그대로.
    llm = FakeSummaryLlm()
    canon = roll_season(
        anime_id=42, unit_id="s1", previous=None,
        episode_delta=make_delta("d1", text="Canon fact.", n=1), boundary_n=1,
        llm=llm, name_policy=_empty_policy(),
    )
    filler = roll_season(
        anime_id=42, unit_id="s1", previous=canon.summary,
        episode_delta=make_delta("d2", text="Filler fluff.", n=2, lane=FILLER), boundary_n=2,
        llm=llm, name_policy=_empty_policy(),
    )
    assert filler.summary is not None
    assert filler.summary.text == "Canon fact."  # 필러 미투입
    assert "Filler fluff." not in filler.summary.text


def test_roll_season_series_reintegrates_every_k_episodes() -> None:
    # 매 K화 map-reduce 재통합(드리프트 리셋).
    deltas = [make_delta(f"d{n}", text=f"E{n}.", n=n) for n in range(1, 5)]
    outcomes = roll_season_series(
        anime_id=42, unit_id="s1", episode_deltas=deltas,
        llm=FakeSummaryLlm(), name_policy=_empty_policy(), rollup_interval_k=2,
    )
    # index 2·4에서 재통합(캐논 전체 기준).
    reintegrated = outcomes[3].summary
    assert reintegrated is not None
    assert reintegrated.source_delta_ids == ("d1", "d2", "d3", "d4")


def test_roll_season_series_rejects_two_deltas_for_the_same_episode() -> None:
    """「회차당 1」은 주석 전제가 아니라 입력 계약이다 — 코드가 확인하고 위반이면 즉시 알린다.

    한 회차가 여러 건으로 들어오면 K화 재통합 눈금이 회차가 아니라 건수를 세고, 같은 회차의 요약
    행끼리 서로를 덮어쓴다(실측 — 3회차 유닛에 23건이 투입됐다).
    """
    deltas = [
        make_delta("d1", text="E1.", n=1),
        make_delta("d2", text="E1 again.", n=1),
    ]
    with pytest.raises(ValueError, match="회차당 1건"):
        roll_season_series(
            anime_id=42, unit_id="s1", episode_deltas=deltas,
            llm=FakeSummaryLlm(), name_policy=_empty_policy(), rollup_interval_k=2,
        )


def test_roll_season_series_rejects_episodes_out_of_order() -> None:
    """오름차순도 같은 계약의 일부다 — 순서가 깨지면 요약 체인이 과거를 현재 위에 쌓는다."""
    deltas = [make_delta("d2", text="E2.", n=2), make_delta("d1", text="E1.", n=1)]
    with pytest.raises(ValueError, match="오름차순"):
        roll_season_series(
            anime_id=42, unit_id="s1", episode_deltas=deltas,
            llm=FakeSummaryLlm(), name_policy=_empty_policy(), rollup_interval_k=2,
        )


def test_roll_season_series_counts_the_reintegration_interval_in_episodes() -> None:
    """재통합 눈금은 회차를 센다 — 회차당 1건이 확인된 뒤라야 리스트 위치가 회차 순번이 된다."""
    deltas = [make_delta(f"d{n}", text=f"E{n}.", n=n) for n in range(1, 4)]
    outcomes = roll_season_series(
        anime_id=42, unit_id="s1", episode_deltas=deltas,
        llm=FakeSummaryLlm(), name_policy=_empty_policy(), rollup_interval_k=3,
    )
    assert [o.summary.boundary_n for o in outcomes] == [1, 2, 3]
    # 3회차에서 재통합 — 유닛 내 캐논 delta 전체가 근거가 된다.
    assert outcomes[2].summary.source_delta_ids == ("d1", "d2", "d3")


def test_compact_block_tells_the_llm_which_block_it_is_compacting() -> None:
    """압축이 블록 무관 편집자면 설정 항목이 사건 서사로 다듬어진다(실측) — 블록 성격을 콜에 싣는다."""
    llm = FakeSummaryLlm()
    compact_block(
        anime_id=42, block="world-memo", view_key="n=5", boundary_n=5,
        groups=[["setting a"], ["setting b"]],
        source_delta_ids=["d1"],
        llm=llm, name_policy=_empty_policy(), version="v-abc",
    )
    assert llm.compact_cards_blocks == ["world-memo"]


def test_roll_season_discards_on_future_name_leak() -> None:
    # 요약 누출(마스킹 미래 이름 1줄) → 요약 폐기, 원문 뷰 폴백.
    policy = NameExposurePolicyTable.from_rows(
        [NamePolicyRow(42, "a:historia", "Historia", reveal_start=52, source=NameSource.REGISTRY)]
    )
    llm = FakeSummaryLlm(roll_fn=lambda prev, delta: "Historia is revealed as queen.")
    outcome = roll_season(
        anime_id=42, unit_id="s1", previous=None,
        episode_delta=make_delta("d1", text="Something at ep 3.", n=3), boundary_n=3,
        llm=llm, name_policy=policy,
    )
    assert outcome.summary is None
    assert outcome.discarded is True
    assert outcome.leaked_names == ("Historia",)
    assert outcome.reason == DISCARD_LEAK


def test_compact_block_turns_item_groups_into_one_card_each() -> None:
    # 산출은 문단이 아니라 **카드 배열**이고, 그룹 하나가 카드 하나다(개수 1:1).
    outcome = compact_block(
        anime_id=42, block="world-memo", view_key="n=5", boundary_n=5,
        groups=[["World fact 1."], ["World fact 2.", "World fact 3."]],
        source_delta_ids=["d1", "d2"],
        llm=FakeSummaryLlm(), name_policy=_empty_policy(), version="v-abc",
    )
    assert outcome.summary is not None
    assert outcome.summary.kind is SummaryKind.BLOCK
    assert outcome.summary.version == "v-abc"  # 버전은 호출자(물질화)가 정한 값 그대로.
    cards = decode_cards(outcome.summary.text)
    assert cards is not None and len(cards) == 2
    # provenance는 delta id 그대로 — 스테일 판정이 활성 delta 집합과 대조한다.
    assert outcome.summary.source_delta_ids == ("d1", "d2")


def test_cards_returned_out_of_order_are_sorted_back_onto_the_group_axis() -> None:
    # 순서는 프롬프트 약속이 아니라 산출 검증이다 — 카드가 밝힌 그룹 번호로 되짚어 다시 세운다.
    outcome = compact_block(
        anime_id=42, block="world-memo", view_key="n=5", boundary_n=5,
        groups=[["first"], ["second"], ["third"]],
        source_delta_ids=["d1"],
        llm=FakeSummaryLlm(
            compact_cards_fn=lambda groups: [
                {"group": 3, "title": "C", "description": "third"},
                {"group": 1, "title": "A", "description": "first"},
                {"group": 2, "title": "B", "description": "second"},
            ]
        ),
        name_policy=_empty_policy(), version="v-abc",
    )
    cards = decode_cards(outcome.summary.text)
    assert [card["title"] for card in cards] == ["A", "B", "C"]
    # 그룹 번호는 영속·뷰 payload로 새지 않는다(재정렬 후에는 배열 위치가 곧 그룹이다).
    assert all(set(card) == {"title", "description"} for card in cards)


@pytest.mark.parametrize(
    "cards",
    [
        [{"title": "A", "description": "a"}, {"title": "B", "description": "b"}],
        [
            {"group": 1, "title": "A", "description": "a"},
            {"group": 1, "title": "B", "description": "b"},
        ],
        [
            {"group": 0, "title": "A", "description": "a"},
            {"group": 2, "title": "B", "description": "b"},
        ],
    ],
    ids=["missing", "duplicate", "out-of-range"],
)
def test_cards_without_a_usable_group_number_are_discarded(cards) -> None:
    # 귀속을 말할 수 없는 산출은 폐기다 — 배열 순서를 믿고 좌표를 찍으면 회차 표기가 거짓이 된다.
    outcome = compact_block(
        anime_id=42, block="world-memo", view_key="n=5", boundary_n=5,
        groups=[["a"], ["b"]],
        source_delta_ids=["d1"],
        llm=FakeSummaryLlm(compact_cards_fn=lambda groups: cards),
        name_policy=_empty_policy(), version="v-abc",
    )
    assert outcome.summary is None
    assert outcome.discarded is True
    assert outcome.reason == DISCARD_CARD_SHAPE  # 누출도 길이도 아닌 세 번째 갈래다.


def test_card_count_mismatch_is_a_compaction_failure_not_a_partial_view() -> None:
    # 개수가 어긋나면 어느 카드가 어느 구간인지 말할 수 없다 — 좌표를 거짓으로 찍느니 폐기한다.
    outcome = compact_block(
        anime_id=42, block="world-memo", view_key="n=5", boundary_n=5,
        groups=[["a"], ["b"]],
        source_delta_ids=["d1"],
        llm=FakeSummaryLlm(compact_cards_fn=lambda groups: [{"title": "one", "description": "x"}]),
        name_policy=_empty_policy(), version="v-abc",
    )
    assert outcome.summary is None
    assert outcome.discarded is True


def test_leaked_card_prose_is_kept_and_only_reported() -> None:
    """블록 카드의 이름 누출은 폐기가 아니라 관측이다 — 카드는 원문 항목과 같은 배열에 실려 게시
    게이트의 마스킹을 똑같이 지나므로, 폐기해서 얻는 스포일러 차단이 0이다(실측: 폐기 27건 전부
    원문 항목에도 같은 이름이 있었고 폴백 원문은 그 이름을 토큰으로 가린 채 게시됐다)."""
    policy = NameExposurePolicyTable.from_rows(
        [NamePolicyRow(42, "a:historia", "Historia", reveal_start=52, source=NameSource.REGISTRY)]
    )
    outcome = compact_block(
        anime_id=42, block="clue-board", view_key="n=5", boundary_n=5,
        groups=[["clue a"]],
        source_delta_ids=["d1"],
        llm=FakeSummaryLlm(
            compact_cards_fn=lambda groups: [
                {"group": 1, "title": "T", "description": "Historia betrays."}
            ]
        ),
        name_policy=policy, version="v-abc",
    )
    assert outcome.summary is not None and outcome.discarded is False
    assert outcome.leaked_names == ("Historia",)  # 관측은 남는다(정책 과차단의 실측 재료)
    assert "Historia" in outcome.summary.text  # 본문은 그대로 — 가리는 것은 게시 게이트 몫


def test_cards_ask_the_target_length_but_are_gated_at_the_cap() -> None:
    """생성 목표(프롬프트 요구치)와 상한(코드 판정)은 다른 값이다 — 생성기는 글자를 세지 않아
    요구치 중심으로 흔들리므로 목표를 상한 아래에 둔다. 판정은 여전히 상한이 한다."""
    llm = FakeSummaryLlm(
        compact_cards_fn=lambda groups: [{"group": 1, "title": "t", "description": "x" * 550}]
    )
    outcome = compact_block(
        anime_id=42, block="world-memo", view_key="n=5", boundary_n=5,
        groups=[["fact a"]], source_delta_ids=["d1"],
        llm=llm, name_policy=_empty_policy(), version="v-abc",
        card_max_chars=600, card_target_chars=480,
    )
    assert llm.compact_cards_max_chars == [480]  # 프롬프트는 목표를 요구한다
    assert outcome.summary is not None  # 550자는 목표 초과지만 상한 안 — 게이트는 상한만 본다
    assert llm.compact_cards_violations == [""]  # 재호출 없음


def test_season_summary_over_the_length_cap_is_isolated_after_retries() -> None:
    # 상한 초과 = 재호출 K회 → 격리. 잘라서 싣지 않는다(문장 중간 절단은 사실 왜곡).
    long_text = "One. Two. Three. Four. Five."
    llm = FakeSummaryLlm(roll_fn=lambda prev, delta: long_text)
    outcome = roll_season(
        anime_id=42, unit_id="s1", previous=None,
        episode_delta=make_delta("d1", text="fact.", n=1), boundary_n=1,
        llm=llm, name_policy=_empty_policy(),
        limits=SeasonLengthLimits(max_sentences=3, max_chars=600, retry_k=2),
    )
    assert outcome.summary is None
    assert outcome.discarded is True
    assert outcome.reason == DISCARD_OVER_LENGTH
    # 실측 위반을 격리 결과에 실어 보낸다 — 갈래만 남기면 「상한이 빡빡한가, 모델이 못 줄이는가」를
    # 되물을 때마다 실행을 다시 해야 한다.
    assert outcome.violation == "sentences 5 > 3"


def test_season_summary_retry_carries_the_previous_violation_into_the_call() -> None:
    """재호출은 **직전 위반 사유를 싣고** 돈다 — 같은 프롬프트를 그대로 다시 태우면 모델이 무엇을
    어겼는지 모른 채 답해, 실측에서 경계 1 요약이 매 잡 3콜을 태우고 한 번도 통과하지 못했다."""
    llm = FakeSummaryLlm(roll_fn=lambda prev, delta: "One. Two. Three. Four. Five.")
    roll_season(
        anime_id=42, unit_id="s1", previous=None,
        episode_delta=make_delta("d1", text="fact.", n=1), boundary_n=1,
        llm=llm, name_policy=_empty_policy(),
        limits=SeasonLengthLimits(max_sentences=3, max_chars=600, retry_k=2),
    )
    assert llm.roll_violations == ["", "sentences 5 > 3", "sentences 5 > 3"]


def test_season_summary_retry_accepts_the_first_compliant_output() -> None:
    # 재호출이 상한을 만족하면 그 산출을 쓴다 — 격리는 재호출을 소진한 뒤에만 일어난다.
    replies = iter(["One. Two. Three. Four.", "One. Two."])
    llm = FakeSummaryLlm(roll_fn=lambda prev, delta: next(replies))
    outcome = roll_season(
        anime_id=42, unit_id="s1", previous=None,
        episode_delta=make_delta("d1", text="fact.", n=1), boundary_n=1,
        llm=llm, name_policy=_empty_policy(),
        limits=SeasonLengthLimits(max_sentences=3, max_chars=600, retry_k=1),
    )
    assert outcome.summary is not None
    assert outcome.summary.text == "One. Two."


def test_season_summary_char_cap_is_enforced_independently_of_sentence_count() -> None:
    # 두 축이 따로 서야 "한 문장 장문"이 상한을 빠져나가지 않는다.
    llm = FakeSummaryLlm(roll_fn=lambda prev, delta: "x" * 40)
    outcome = roll_season(
        anime_id=42, unit_id="s1", previous=None,
        episode_delta=make_delta("d1", text="fact.", n=1), boundary_n=1,
        llm=llm, name_policy=_empty_policy(),
        limits=SeasonLengthLimits(max_sentences=3, max_chars=30, retry_k=0),
    )
    assert outcome.summary is None
    assert outcome.reason == DISCARD_OVER_LENGTH


def test_build_recap_applies_name_union_gate() -> None:
    # recap 생성 게이트도 이름 노출 정책 동일 union → 마스킹 이름 미출현(recap→챗 재발 방지).
    policy = NameExposurePolicyTable.from_rows(
        [NamePolicyRow(42, "a:historia", "Historia", reveal_start=52, source=NameSource.REGISTRY)]
    )
    llm = FakeSummaryLlm(compact_fn=lambda texts: "Historia appears here.")
    outcome = build_recap(
        anime_id=42, unit_id="arc1",
        unit_deltas=[make_delta("d1", text="Arc events.", n=10)], boundary_n=10,
        llm=llm, name_policy=policy,
    )
    assert outcome.summary is None  # 누출 → 폐기(union 적용)
    assert outcome.discarded is True


def test_build_recap_canon_only() -> None:
    deltas = [
        make_delta("d1", text="Canon.", n=10, lane=CANON),
        make_delta("d2", text="Filler.", n=11, lane=FILLER),
    ]
    outcome = build_recap(
        anime_id=42, unit_id="arc1", unit_deltas=deltas, boundary_n=11,
        llm=FakeSummaryLlm(), name_policy=_empty_policy(),
    )
    assert outcome.summary is not None
    assert outcome.summary.source_delta_ids == ("d1",)  # 캐논만


def test_is_stale_detects_superseded_source_delta() -> None:
    # 재추출·재임베딩 후 낡은 요약 → provenance(원본 delta id) 스테일 감지.
    outcome = roll_season(
        anime_id=42, unit_id="s1", previous=None,
        episode_delta=make_delta("d1", text="v1 fact.", n=1), boundary_n=1,
        llm=FakeSummaryLlm(), name_policy=_empty_policy(),
    )
    assert outcome.summary is not None
    # d1이 재추출로 비활성(d1-v2로 교체) → 활성 집합에 d1 없음 → stale.
    assert is_stale(outcome.summary, active_delta_ids=frozenset({"d1-v2"})) is True
    assert is_stale(outcome.summary, active_delta_ids=frozenset({"d1"})) is False


def test_build_policy_feeds_gate_union_end_to_end() -> None:
    # 이름 노출 정책 → union 테이블 → 요약 게이트 소비의 관통.
    entities = [make_entity("a:historia", "Historia", reveal_episode=52)]
    rows = build_policy(42, entity_names=entities, derive_facts=[])
    policy = NameExposurePolicyTable.from_rows(rows)
    assert policy.is_masked_at(42, "a:historia", 30) is True


# ── 경계별 재사용(뒤 회차가 앞 경계를 다시 쓰지 않는다) ────────────────
def test_a_later_episode_does_not_rewrite_the_summaries_of_earlier_boundaries() -> None:
    """경계 k의 시즌 요약은 k 이하 회차만 반영한다 — 뒤 회차가 들어와도 그 입력이 변하지 않는다.

    실측: 3~4화 증분이 경계 1·2 시즌 요약을 통째로 다시 써서 같은 사실이 다른 문장이 됐다. 이미
    검수·승인된 경계의 게시본이 이유 없이 흔들리고, 그 재생성이 뷰 재물질화까지 끌고 간다.
    """
    first = roll_season_series(
        anime_id=42, unit_id="s1",
        episode_deltas=[make_delta(f"d{n}", text=f"E{n}.", n=n) for n in (1, 2)],
        llm=FakeSummaryLlm(), name_policy=_empty_policy(), rollup_interval_k=99, salt="v1",
    )
    stored = {o.summary.version: o.summary for o in first if o.summary is not None}

    llm = FakeSummaryLlm()
    later = roll_season_series(
        anime_id=42, unit_id="s1",
        episode_deltas=[make_delta(f"d{n}", text=f"E{n}.", n=n) for n in (1, 2, 3)],
        llm=llm, name_policy=_empty_policy(), rollup_interval_k=99, salt="v1", reuse=stored,
    )

    assert [o.summary.text for o in later[:2]] == [o.summary.text for o in first]
    assert len(llm.roll_calls) == 1  # 새 경계 하나만 생성한다


def test_reuse_is_released_when_the_generation_identity_changes() -> None:
    """소금(정책·프롬프트·설정)이 바뀌면 재사용이 풀려야 한다 — 안 풀리면 프롬프트를 고쳐도 옛 요약이
    그대로 실려 스테일이 굳는다."""
    deltas = [make_delta("d1", text="E1.", n=1)]
    first = roll_season_series(
        anime_id=42, unit_id="s1", episode_deltas=deltas,
        llm=FakeSummaryLlm(), name_policy=_empty_policy(), rollup_interval_k=99, salt="v1",
    )
    stored = {o.summary.version: o.summary for o in first if o.summary is not None}

    llm = FakeSummaryLlm()
    roll_season_series(
        anime_id=42, unit_id="s1", episode_deltas=deltas,
        llm=llm, name_policy=_empty_policy(), rollup_interval_k=99, salt="v2", reuse=stored,
    )

    assert len(llm.roll_calls) == 1  # 소금이 달라 재사용 불가 — 다시 만든다


def test_reuse_survives_a_growing_name_policy() -> None:
    """이름 정책은 회차가 늘 때마다 커진다 — 그것을 재사용 키에 넣으면 키가 매 잡 바뀌어 재사용이
    전건 미스된다(실측: 정책 351행 · 롤링 콜이 경계 수만큼 그대로 났다).

    정책은 키가 아니라 **검사**로 다룬다: 승계 시점에 게이트를 다시 건다.
    """
    deltas = [make_delta("d1", text="E1.", n=1)]
    first = roll_season_series(
        anime_id=42, unit_id="s1", episode_deltas=deltas,
        llm=FakeSummaryLlm(), name_policy=_empty_policy(), rollup_interval_k=99, salt="v1",
    )
    stored = {o.summary.version: o.summary for o in first if o.summary is not None}

    # 새 회차가 이름을 등재해 정책이 커졌다 — 이 요약과는 무관한 이름이다.
    grown = build_policy(
        42, entity_names=[make_entity("a:zoro", "Zoro", reveal_episode=None)], derive_facts=[]
    )
    llm = FakeSummaryLlm()
    roll_season_series(
        anime_id=42, unit_id="s1", episode_deltas=deltas,
        llm=llm, name_policy=NameExposurePolicyTable.from_rows(grown),
        rollup_interval_k=99, salt="v1", reuse=stored,
    )

    assert llm.roll_calls == []  # 정책이 커져도 이 경계의 입력은 그대로다


def test_a_carried_summary_that_now_leaks_is_regenerated() -> None:
    """승계분이 지금 정책에서 미공개 이름을 품고 있으면 그대로 실을 수 없다 — 게이트가 그 자리다."""
    deltas = [make_delta("d1", text="Zoro appears.", n=1)]
    first = roll_season_series(
        anime_id=42, unit_id="s1", episode_deltas=deltas,
        llm=FakeSummaryLlm(), name_policy=_empty_policy(), rollup_interval_k=99, salt="v1",
    )
    stored = {o.summary.version: o.summary for o in first if o.summary is not None}
    assert "Zoro" in next(iter(stored.values())).text

    masked = build_policy(
        42, entity_names=[make_entity("a:zoro", "Zoro", reveal_episode=None)], derive_facts=[]
    )
    llm = FakeSummaryLlm()
    roll_season_series(
        anime_id=42, unit_id="s1", episode_deltas=deltas,
        llm=llm, name_policy=NameExposurePolicyTable.from_rows(masked),
        rollup_interval_k=99, salt="v1", reuse=stored,
    )

    assert len(llm.roll_calls) == 1  # 승계 불가 — 다시 만든다


def test_over_length_cards_retry_once_with_the_violation_then_discard() -> None:
    """카드 길이 게이트 — 위반이면 문구를 실어 1회 재호출, 그래도 남으면 폐기 → raw 폴백.
    프롬프트 약속만으로 두지 않는 결정적 강제다(시즌 요약 length_violation과 같은 규율)."""
    from pipeline.process.summary import DISCARD_OVER_LENGTH

    llm = FakeSummaryLlm(
        compact_cards_fn=lambda groups: [{"group": 1, "title": "t", "description": "x" * 700}]
    )
    outcome = compact_block(
        anime_id=42, block="world-memo", view_key="n=5", boundary_n=5,
        groups=[["fact a", "fact b"]], source_delta_ids=["d1"],
        llm=llm, name_policy=_empty_policy(), version="v-abc", card_max_chars=600,
    )
    assert outcome.summary is None and outcome.discarded is True
    assert outcome.reason == DISCARD_OVER_LENGTH
    assert len(llm.compact_cards_violations) == 2  # 첫 콜 + 위반 문구 실은 재호출 1회
    assert llm.compact_cards_violations[0] == ""
    assert "700" in llm.compact_cards_violations[1]


def test_over_length_cards_recover_on_the_retry() -> None:
    """재호출이 상한 안으로 들어오면 그 산출을 쓴다 — 게이트는 폐기가 목적이 아니라 상한이 목적."""
    calls = {"count": 0}

    def fn(groups):
        calls["count"] += 1
        description = "x" * 700 if calls["count"] == 1 else "A short folded body."
        return [{"group": 1, "title": "t", "description": description}]

    llm = FakeSummaryLlm(compact_cards_fn=fn)
    outcome = compact_block(
        anime_id=42, block="world-memo", view_key="n=5", boundary_n=5,
        groups=[["fact a"]], source_delta_ids=["d1"],
        llm=llm, name_policy=_empty_policy(), version="v-abc", card_max_chars=600,
    )
    assert outcome.summary is not None
    cards = decode_cards(outcome.summary.text)
    assert cards is not None and cards[0]["description"] == "A short folded body."


def _korean_then(*later: str):
    """첫 콜은 한글이 섞인 카드, 그다음 콜부터는 `later`를 차례로 낸다(모자라면 마지막 값)."""
    calls = {"count": 0}

    def fn(groups):
        calls["count"] += 1
        bodies = ("The scouts retreat. 정찰병이 후퇴한다.", *later)
        body = bodies[min(calls["count"] - 1, len(bodies) - 1)]
        return [{"group": 1, "title": "Retreat", "description": body}]

    return fn


def _compact_one(llm):
    return compact_block(
        anime_id=42, block="world-memo", view_key="n=5", boundary_n=5,
        groups=[["The scouts retreat."]], source_delta_ids=["d1"],
        llm=llm, name_policy=_empty_policy(), version="v-abc", card_max_chars=600,
    )


def test_korean_in_english_cards_is_retried_once_with_a_language_note_and_recovers() -> None:
    """영어 카드에 한글이 섞이면(지시문 언어를 따라간 산출 — 실측 9행) 위반 카드를 짚어 1회 재호출한다."""
    llm = FakeSummaryLlm(compact_cards_fn=_korean_then("The scouts retreat."))

    outcome = _compact_one(llm)

    assert outcome.summary is not None
    assert decode_cards(outcome.summary.text)[0]["description"] == "The scouts retreat."
    assert llm.compact_cards_language_violations == ["", "카드 1"]
    assert llm.compact_cards_violations == ["", ""]  # 길이 위반은 없었다


def test_korean_that_survives_the_retry_discards_the_cards() -> None:
    """재호출 뒤에도 한글이 남으면 폐기 → raw 폴백(길이 게이트와 같은 실패 방향)."""
    from pipeline.process.summary import DISCARD_CARD_LANGUAGE

    llm = FakeSummaryLlm(compact_cards_fn=_korean_then("Still 한국어."))

    outcome = _compact_one(llm)

    assert outcome.summary is None and outcome.discarded is True
    assert outcome.reason == DISCARD_CARD_LANGUAGE
    assert len(llm.compact_cards_language_violations) == 2


def test_clean_english_cards_are_not_retried() -> None:
    llm = FakeSummaryLlm(
        compact_cards_fn=lambda groups: [{"group": 1, "title": "Retreat", "description": "They leave."}]
    )

    outcome = _compact_one(llm)

    assert outcome.summary is not None
    assert llm.compact_cards_language_violations == [""]


def test_korean_already_in_the_input_items_is_not_a_language_violation() -> None:
    """입력 항목에 이미 있던 한글은 모델의 언어 이탈이 아니다 — 재호출해도 영어 카드가 나올 근거가 없다."""
    llm = FakeSummaryLlm()  # 입력 에코
    compact_block(
        anime_id=42, block="world-memo", view_key="n=5", boundary_n=5,
        groups=[["설정 항목"]], source_delta_ids=["d1"],
        llm=llm, name_policy=_empty_policy(), version="v-abc",
    )

    assert llm.compact_cards_language_violations == [""]


def _cards_then(*bodies: str):
    """콜마다 `bodies`를 차례로 설명으로 낸다(모자라면 마지막 값) — 빈 문자열은 형태 위반 카드다."""
    calls = {"count": 0}

    def fn(groups):
        calls["count"] += 1
        body = bodies[min(calls["count"] - 1, len(bodies) - 1)]
        return [{"group": 1, "title": "Retreat", "description": body}]

    return fn


def test_an_empty_card_is_retried_once_with_a_shape_note_and_recovers() -> None:
    """형태 위반(빈 설명)도 길이·언어와 같은 재호출 1회를 받는다 — 무엇이 어긋났는지 짚어서."""
    llm = FakeSummaryLlm(compact_cards_fn=_cards_then("", "The scouts retreat."))

    outcome = _compact_one(llm)

    assert outcome.summary is not None
    assert decode_cards(outcome.summary.text)[0]["description"] == "The scouts retreat."
    assert llm.compact_cards_shape_violations == ["", "그룹 1: 설명 빔"]


def test_a_shape_violation_that_survives_the_retry_discards_the_cards() -> None:
    from pipeline.process.summary import DISCARD_CARD_SHAPE

    llm = FakeSummaryLlm(compact_cards_fn=_cards_then(""))

    outcome = _compact_one(llm)

    assert outcome.summary is None and outcome.reason == DISCARD_CARD_SHAPE
    assert len(llm.compact_cards_shape_violations) == 2  # 콜당 최대 2회


def test_the_retry_is_judged_again_in_shape_length_language_order() -> None:
    """재호출 산출은 형태 → 길이 → 언어 순으로 다시 본다 — 형태를 고쳤어도 길이가 넘으면 길이 사유로 폐기."""
    from pipeline.process.summary import DISCARD_OVER_LENGTH

    llm = FakeSummaryLlm(compact_cards_fn=_cards_then("", "x" * 700))

    outcome = _compact_one(llm)

    assert outcome.reason == DISCARD_OVER_LENGTH
    assert llm.compact_cards_violations == ["", ""]  # 첫 산출엔 길이를 잴 카드가 없었다


def test_a_wrong_card_count_is_described_in_the_shape_note() -> None:
    llm = FakeSummaryLlm(compact_cards_fn=lambda groups: [])
    compact_block(
        anime_id=42, block="world-memo", view_key="n=5", boundary_n=5,
        groups=[["a"], ["b"]], source_delta_ids=["d1"],
        llm=llm, name_policy=_empty_policy(), version="v-abc",
    )
    assert llm.compact_cards_shape_violations == ["", "카드 없음"]


def test_roll_season_series_closes_a_finished_unit_with_a_reintegration() -> None:
    """완결 시즌의 마지막 캐논 회차는 롤링이 아니라 재통합이다.

    롤링 산출은 이번 회차 사실이 중심이라 시즌 끝이 롤링이면 완결 시즌 요약이 마지막 회차 이야기가
    된다(실측: 25화짜리 1기 요약 = 25화 내용). K의 배수가 아닌 시즌 길이에서도 끝 경계는 전 회차 기준.
    """
    deltas = [make_delta(f"d{n}", text=f"E{n}.", n=n) for n in range(1, 6)]
    llm = FakeSummaryLlm(
        roll_fn=lambda _prev, delta: delta, reintegrate_fn=" | ".join
    )
    outcomes = roll_season_series(
        anime_id=42, unit_id="s1", episode_deltas=deltas,
        llm=llm, name_policy=_empty_policy(), rollup_interval_k=12, close_unit=True,
    )
    assert outcomes[-2].summary.text == "E4."  # 중간 경계는 종전대로 롤링
    assert outcomes[-1].summary.text == "E1. | E2. | E3. | E4. | E5."
    assert outcomes[-1].summary.source_delta_ids == ("d1", "d2", "d3", "d4", "d5")

    # 진행 중인 시즌(닫지 않음)은 끝 경계도 롤링이다.
    open_llm = FakeSummaryLlm(roll_fn=lambda _prev, delta: delta)
    open_outcomes = roll_season_series(
        anime_id=42, unit_id="s1", episode_deltas=deltas,
        llm=open_llm, name_policy=_empty_policy(), rollup_interval_k=12,
    )
    assert open_outcomes[-1].summary.text == "E5."


def test_roll_season_series_closes_on_the_last_canon_episode_when_the_unit_ends_with_filler() -> None:
    """마지막 회차가 필러면 그 앞 캐논 회차가 닫는 자리고, 필러 경계는 그 재통합본을 캐리한다."""
    deltas = [
        *(make_delta(f"d{n}", text=f"E{n}.", n=n) for n in range(1, 4)),
        make_delta("d4", text="Filler.", n=4, lane=FILLER),
    ]
    llm = FakeSummaryLlm(
        roll_fn=lambda _prev, delta: delta, reintegrate_fn=" | ".join
    )
    outcomes = roll_season_series(
        anime_id=42, unit_id="s1", episode_deltas=deltas,
        llm=llm, name_policy=_empty_policy(), rollup_interval_k=12, close_unit=True,
    )
    assert outcomes[2].summary.text == "E1. | E2. | E3."
    assert outcomes[3].summary.text == "E1. | E2. | E3."
    assert outcomes[3].summary.boundary_n == 4
