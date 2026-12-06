"""fold 2레인 결정적 테스트 — 캐논 베이스 ≤N·오염 0·필러 오버레이·격리 제외(D3)·소멸 처리 축.

(fold ≤N) ·(2레인·오버레이 드롭) ·(채점-미완 격리 제외)의 규칙 검증분.
"""

from __future__ import annotations

import pytest
from pipeline.materialize.fold import (
    BLOCK_POLICIES,
    DISSIPATE_CLOSE,
    DISSIPATE_KEEP,
    DISSIPATE_WITHDRAW,
    containing_arc,
    fold,
)
from pipeline.materialize.models import (
    BLOCK_ABILITY_TABLE,
    BLOCK_BATTLE_RECORD,
    BLOCK_CHARACTER_GRAPH,
    BLOCK_CLUE_BOARD,
    BLOCK_DEDUCTION_BOARD,
    BLOCK_EPISODE_SUMMARY,
    BLOCK_TIMELINE,
    BLOCK_WORLD_MEMO,
    CLOSED_AT_SLOT,
    DELTA_KIND_DISSIPATE,
    DELTA_KIND_NEW,
    DELTA_KIND_STRENGTHEN,
)

from tests.support.materialize import arc, delta, filler_delta


def test_fold_excludes_future_delta_beyond_boundary_n():
    """: max_episode_touched > N delta는 fold에서 제외(미래 delta 차단)."""
    candidates = [
        delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, fold_key="luffy"),
        delta("d2", block=BLOCK_CHARACTER_GRAPH, n=8, fold_key="zoro"),  # N=5 초과 → 제외
    ]
    result = fold(candidates, boundary_n=5, block=BLOCK_CHARACTER_GRAPH, strengthen_cap=99)
    folded_ids = {d.delta_id for d in result.canon}
    assert folded_ids == {"d1"}


def test_fold_keeps_latest_canon_delta_per_key():
    """같은 fold_key는 ≤N 중 최신(max_episode_touched)만 남는다(키별 최신)."""
    candidates = [
        delta("d1", block=BLOCK_CHARACTER_GRAPH, n=2, fold_key="luffy"),
        delta("d2", block=BLOCK_CHARACTER_GRAPH, n=4, fold_key="luffy"),  # 더 최신
        delta("d3", block=BLOCK_CHARACTER_GRAPH, n=6, fold_key="luffy"),  # N=5 초과
    ]
    result = fold(candidates, boundary_n=5, block=BLOCK_CHARACTER_GRAPH, strengthen_cap=99)
    assert [d.delta_id for d in result.canon] == ["d2"]


def test_fold_excludes_inactive_superseded_version():
    """비활성(superseded) 버전은 fold 대상에서 제외(활성 포인터)."""
    candidates = [
        delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, fold_key="luffy", active=False),
        delta("d2", block=BLOCK_CHARACTER_GRAPH, n=2, fold_key="luffy", active=True),
    ]
    result = fold(candidates, boundary_n=5, block=BLOCK_CHARACTER_GRAPH, strengthen_cap=99)
    assert [d.delta_id for d in result.canon] == ["d2"]


def test_fold_excludes_score_quarantined_delta_from_canon_base():
    """: '채점 미완 격리' 마커 delta는 캐논 베이스 미포함(무검사 통과 0, D3 ⓐ)."""
    candidates = [
        delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, fold_key="luffy"),
        delta("dq", block=BLOCK_CHARACTER_GRAPH, n=4, fold_key="zoro", score_quarantined=True),
    ]
    result = fold(candidates, boundary_n=5, block=BLOCK_CHARACTER_GRAPH, strengthen_cap=99)
    folded_ids = {d.delta_id for d in result.canon}
    assert "dq" not in folded_ids
    assert folded_ids == {"d1"}


def test_fold_quarantine_release_restores_delta_to_canon_base():
    """재채점 성공(마커 해제)분은 캐논 베이스로 복귀(후반 — 마커 해제 시 fold 참여)."""
    released = delta("dq", block=BLOCK_CHARACTER_GRAPH, n=4, fold_key="zoro", score_quarantined=False)
    result = fold([released], boundary_n=5, block=BLOCK_CHARACTER_GRAPH, strengthen_cap=99)
    assert [d.delta_id for d in result.canon] == ["dq"]


def test_fold_filler_delta_never_contaminates_canon_base():
    """: 필러 delta는 캐논 베이스에 오염 0 — 같은 fold_key라도 캐논 상태를 덮지 않는다."""
    candidates = [
        delta("c1", block=BLOCK_CHARACTER_GRAPH, n=3, fold_key="luffy"),
        # 필러 회차의 루피 delta — 통합 fold면 '키별 최신'으로 캐논을 덮을 오염 경로.
        filler_delta("f1", block=BLOCK_CHARACTER_GRAPH, n=4, arc_id="silvermine", fold_key="luffy"),
    ]
    arcs = [arc("silvermine", start=3, end=6)]
    result = fold(candidates, boundary_n=5, block=BLOCK_CHARACTER_GRAPH, filler_arcs=arcs, strengthen_cap=99)
    # 캐논 베이스의 luffy 상태 = 캐논 delta c1(필러 f1이 덮지 않음).
    canon_luffy = [d for d in result.canon if d.fold_key == "luffy"]
    assert [d.delta_id for d in canon_luffy] == ["c1"]


def test_fold_filler_overlay_present_when_boundary_inside_arc():
    """: N∈필러 구간(747~750)일 때 그 구간 필러 delta가 오버레이 레인으로 접힌다(배지)."""
    candidates = [
        delta("c1", block=BLOCK_CHARACTER_GRAPH, n=746, fold_key="luffy"),
        filler_delta("f1", block=BLOCK_CHARACTER_GRAPH, n=748, arc_id="silvermine", fold_key="mob"),
    ]
    arcs = [arc("silvermine", start=747, end=750)]
    result = fold(
        candidates,
        boundary_n=749,
        block=BLOCK_CHARACTER_GRAPH,
        filler_arcs=arcs,
        strengthen_cap=99,
    )
    assert result.arc_id == "silvermine"
    assert result.overlay is not None
    assert {d.delta_id for d in result.overlay} == {"f1"}


def test_fold_filler_overlay_dropped_when_boundary_past_arc_end():
    """: N > 구간 끝(750)이면 오버레이 즉시 드롭 — 본편 복귀 시점부터 캐논만."""
    candidates = [
        delta("c1", block=BLOCK_CHARACTER_GRAPH, n=746, fold_key="luffy"),
        filler_delta("f1", block=BLOCK_CHARACTER_GRAPH, n=748, arc_id="silvermine", fold_key="mob"),
    ]
    arcs = [arc("silvermine", start=747, end=750)]
    result = fold(
        candidates,
        boundary_n=800,
        block=BLOCK_CHARACTER_GRAPH,
        filler_arcs=arcs,
        strengthen_cap=99,
    )
    assert result.overlay is None
    assert result.dropped_overlay is True


@pytest.mark.parametrize(
    "block",
    [BLOCK_CLUE_BOARD],
    ids=["clue-board"],
)
def test_fold_excluded_overlay_block_has_no_overlay_inside_arc(block):
    """: clue/deduction-board는 구간 안이어도 오버레이 제외(episode-summary가 커버)."""
    candidates = [
        filler_delta("f1", block=block, n=748, arc_id="silvermine", fold_key="clue1"),
    ]
    arcs = [arc("silvermine", start=747, end=750)]
    result = fold(candidates, boundary_n=749, block=block, filler_arcs=arcs, strengthen_cap=99)
    assert result.overlay is None


def test_fold_group_arc_scope_carries_prior_arc_filler():
    """필러 구간 그룹(크로스오버 연속성)은 스코프를 그룹 전 구간으로 확장한다(그룹)."""
    candidates = [
        filler_delta("fa", block=BLOCK_TIMELINE, n=407, arc_id="toriko-a", fold_key="e1"),
        filler_delta("fb", block=BLOCK_TIMELINE, n=492, arc_id="toriko-b", fold_key="e2"),
    ]
    arcs = [
        arc("toriko-a", start=407, end=407, group_id="toriko"),
        arc("toriko-b", start=492, end=492, group_id="toriko"),
    ]
    # N=492(두 번째 구간) — 그룹이라 앞 구간(407) 필러도 ≤N이면 스코프 포함.
    result = fold(candidates, boundary_n=492, block=BLOCK_TIMELINE, filler_arcs=arcs, strengthen_cap=99)
    assert result.overlay is not None
    assert {d.delta_id for d in result.overlay} == {"fa", "fb"}


def test_containing_arc_returns_none_for_canon_boundary():
    """캐논 회차(구간 밖) = 포함 구간 None."""
    arcs = [arc("silvermine", start=747, end=750)]
    assert containing_arc(arcs, 800) is None
    assert containing_arc(arcs, 748) is not None


# ── 소멸(dissipate) 처리 축 ──────────────────────────────────────────
def _battle(
    delta_id: str,
    *,
    n: int,
    kind: str,
    title: str,
    concluded: bool = False,
    version: int = 1,
    fought: bool | None = None,
):
    """전투 delta 1건 — 카드 본문(제목·장소)이 실린 payload로 본문 승계를 잰다.

    `fought`가 None이면 옛 규약 delta(교전 표시 없음 = 교전으로 본다)다."""
    item: dict = {"title": title, "place": "쉘즈 타운"}
    if concluded:
        item["concluded"] = True
    if fought is not None:
        item["fought"] = fought
    return delta(
        delta_id,
        block=BLOCK_BATTLE_RECORD,
        n=n,
        fold_key="21:battle:shells-town",
        kind=kind,
        text=title,
        version=version,
        payload={"battle": [item]},
    )


def test_fold_closes_the_key_when_the_latest_delta_dissipates_in_a_closing_block():
    """전투에서 소멸 = 종료 전이 — 카드는 남고 종료 회차가 소멸 delta의 회차로 확정된다."""
    candidates = [
        _battle("d2", n=2, kind=DELTA_KIND_NEW, title="쉘즈 타운 전투"),
        _battle("d3", n=3, kind=DELTA_KIND_DISSIPATE, title="전투 종결"),
    ]
    result = fold(candidates, boundary_n=3, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    assert [d.delta_id for d in result.canon] == ["d3"]
    assert result.canon[0].payload[CLOSED_AT_SLOT] == 3


def test_fold_closure_inherits_the_card_body_from_the_delta_before_the_dissipation():
    """종료 전이가 카드 본문을 덮지 않는다 — 시작 회차 payload가 본문으로 승계된다."""
    candidates = [
        _battle("d2", n=2, kind=DELTA_KIND_NEW, title="쉘즈 타운 전투"),
        _battle("d3", n=3, kind=DELTA_KIND_DISSIPATE, title="전투 종결"),
    ]
    closed = fold(candidates, boundary_n=3, block=BLOCK_BATTLE_RECORD, strengthen_cap=99).canon[0]
    assert closed.payload["battle"][0]["title"] == "쉘즈 타운 전투"
    assert closed.text == "쉘즈 타운 전투"


def test_fold_closure_inherits_the_latest_state_update_not_the_first_delta():
    """승계 기준은 '소멸 직전의 비소멸 delta'다 — 중간 갱신이 있었으면 그 갱신이 본문이다."""
    candidates = [
        _battle("d2", n=2, kind=DELTA_KIND_NEW, title="쉘즈 타운 전투"),
        _battle("d3", n=3, kind=DELTA_KIND_STRENGTHEN, title="모건 참전"),
        _battle("d4", n=4, kind=DELTA_KIND_DISSIPATE, title="전투 종결"),
    ]
    closed = fold(candidates, boundary_n=4, block=BLOCK_BATTLE_RECORD, strengthen_cap=99).canon[0]
    assert closed.payload["battle"][0]["title"] == "모건 참전"
    assert closed.payload[CLOSED_AT_SLOT] == 4


def test_fold_closure_keeps_the_dissipate_delta_payload_when_nothing_precedes_it():
    """승계할 앞선 delta가 없으면 소멸 delta 자신이 본문이다(없는 본문을 지어내지 않는다)."""
    only = [_battle("d3", n=3, kind=DELTA_KIND_DISSIPATE, title="전투 종결")]
    closed = fold(only, boundary_n=3, block=BLOCK_BATTLE_RECORD, strengthen_cap=99).canon[0]
    assert closed.payload["battle"][0]["title"] == "전투 종결"
    assert closed.payload[CLOSED_AT_SLOT] == 3


def test_fold_leaves_the_key_open_until_the_dissipation_is_inside_the_boundary():
    """소멸이 N을 넘으면 아직 진행 중이다 — 종료 슬롯이 붙지 않는다(미래 delta 차단과 같은 축)."""
    candidates = [
        _battle("d2", n=2, kind=DELTA_KIND_NEW, title="쉘즈 타운 전투"),
        _battle("d3", n=3, kind=DELTA_KIND_DISSIPATE, title="전투 종결"),
    ]
    result = fold(candidates, boundary_n=2, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    assert [d.delta_id for d in result.canon] == ["d2"]
    assert CLOSED_AT_SLOT not in result.canon[0].payload


@pytest.mark.parametrize("block", [BLOCK_CLUE_BOARD, BLOCK_TIMELINE], ids=["clue-board", "timeline"])
def test_fold_withdraws_the_key_when_the_latest_delta_dissipates_in_a_withdrawing_block(block):
    """단서·타임라인에서 소멸 = 항목 철회 — 무효화된 항목이 캐논에서 빠진다."""
    candidates = [
        delta("d1", block=block, n=2, fold_key="event-a"),
        delta("d2", block=block, n=3, fold_key="event-a", kind=DELTA_KIND_DISSIPATE),
        delta("d3", block=block, n=3, fold_key="event-b"),
    ]
    result = fold(candidates, boundary_n=3, block=block, strengthen_cap=99)
    assert [d.fold_key for d in result.canon] == ["event-b"]


def test_fold_withdrawal_is_boundary_scoped_so_earlier_views_still_show_the_item():
    """철회는 소멸이 접힌 N부터다 — 그 이전 경계 뷰에는 항목이 그대로 남는다(회차 축 정합)."""
    candidates = [
        delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="event-a"),
        delta("d2", block=BLOCK_TIMELINE, n=3, fold_key="event-a", kind=DELTA_KIND_DISSIPATE),
    ]
    folded_at_2 = fold(candidates, boundary_n=2, block=BLOCK_TIMELINE, strengthen_cap=99)
    assert [d.delta_id for d in folded_at_2.canon] == ["d1"]
    assert fold(candidates, boundary_n=3, block=BLOCK_TIMELINE, strengthen_cap=99).canon == ()


@pytest.mark.parametrize("block", [BLOCK_CLUE_BOARD, BLOCK_TIMELINE], ids=["clue-board", "timeline"])
def test_fold_keeps_an_item_whose_only_delta_dissipates_because_nothing_was_introduced(block):
    """도입 없는 소멸은 철회가 아니다 — 없앨 항목이 없으므로 그 delta 자신이 카드 내용이다."""
    only = [delta("d1", block=block, n=3, fold_key="event-a", kind=DELTA_KIND_DISSIPATE)]
    result = fold(only, boundary_n=3, block=block, strengthen_cap=99)
    assert [d.delta_id for d in result.canon] == ["d1"]


def test_fold_carries_the_boundary_episode_timeline_item_that_declared_itself_finished():
    """경계 회차 항목 결손 회귀 — 그 회차에 처음이자 마지막으로 나온 사건이 뷰에서 빠지지 않는다.

    실측: 3화 타임라인 delta가 '모건 격파와 출항'을 소멸로 내(그 회차 안에서 끝난 사건이라) 활성·
    채점 통과 상태 그대로 fold에서 철회됐고, 경계 3 뷰의 타임라인이 1·2화 항목만 남았다.
    """
    candidates = [
        delta("e1", block=BLOCK_TIMELINE, n=1, fold_key="21:timeline:luffy-s-victory-over-alvida"),
        delta("e2", block=BLOCK_TIMELINE, n=2, fold_key="21:timeline:destruction-of-the-statue"),
        delta(
            "e3",
            block=BLOCK_TIMELINE,
            n=3,
            fold_key="21:timeline:defeat-of-captain-morgan",
            kind=DELTA_KIND_DISSIPATE,
        ),
    ]
    result = fold(candidates, boundary_n=3, block=BLOCK_TIMELINE, strengthen_cap=99)
    assert [d.max_episode_touched for d in result.canon] == [1, 2, 3]


def test_fold_still_withdraws_an_item_that_was_introduced_before_it_dissipated():
    """도입이 있으면 철회는 그대로 집행된다 — 새 예외가 무효화된 항목을 되살리지 않는다."""
    candidates = [
        delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="event-a"),
        delta("d2", block=BLOCK_TIMELINE, n=3, fold_key="event-a", kind=DELTA_KIND_DISSIPATE),
    ]
    assert fold(candidates, boundary_n=3, block=BLOCK_TIMELINE, strengthen_cap=99).canon == ()


def test_fold_restores_a_withdrawn_key_when_a_later_delta_restates_it():
    """다시 제시된 항목은 되돌아온다 — 판정 축이 '그 키의 마지막 종류' 하나이기 때문이다."""
    candidates = [
        delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="event-a"),
        delta("d2", block=BLOCK_TIMELINE, n=3, fold_key="event-a", kind=DELTA_KIND_DISSIPATE),
        delta("d3", block=BLOCK_TIMELINE, n=4, fold_key="event-a"),
    ]
    folded_at_4 = fold(candidates, boundary_n=4, block=BLOCK_TIMELINE, strengthen_cap=99)
    assert [d.delta_id for d in folded_at_4.canon] == ["d3"]


@pytest.mark.parametrize(
    "block",
    [BLOCK_CHARACTER_GRAPH, BLOCK_ABILITY_TABLE, BLOCK_EPISODE_SUMMARY],
    ids=["character-graph", "ability-table", "episode-summary"],
)
def test_fold_keeps_the_key_for_blocks_without_a_destructive_dissipate_axis(block):
    """소멸 축 미지정 블록은 종전대로 최신 내용으로 접힌다 — 누적 표에서 행을 지우지 않는다."""
    n = 3
    candidates = [
        delta("d1", block=block, n=2, fold_key="k1"),
        delta("d2", block=block, n=n, fold_key="k1", kind=DELTA_KIND_DISSIPATE),
    ]
    result = fold(candidates, boundary_n=n, block=block, strengthen_cap=99)
    assert [d.delta_id for d in result.canon] == ["d2"]
    assert CLOSED_AT_SLOT not in result.canon[0].payload


def test_fold_overlay_lane_applies_the_same_dissipate_axis():
    """필러 오버레이도 같은 표를 탄다 — 레인마다 소멸 해석이 갈리면 배지가 캐논과 다른 말을 한다."""
    candidates = [
        filler_delta("f1", block=BLOCK_TIMELINE, n=748, arc_id="silvermine", fold_key="e1"),
        filler_delta(
            "f2",
            block=BLOCK_TIMELINE,
            n=749,
            arc_id="silvermine",
            fold_key="e1",
            kind=DELTA_KIND_DISSIPATE,
        ),
    ]
    arcs = [arc("silvermine", start=747, end=750)]
    result = fold(candidates, boundary_n=749, block=BLOCK_TIMELINE, filler_arcs=arcs, strengthen_cap=99)
    assert result.overlay == ()


# ── 전투 카드 경계와 끝 회차(교전 관찰 방식) ─────────────────────────
# 카드가 새로 생기는 경우는 뒤 회차의 **new**뿐이고, 끝 회차는 **마지막 교전 회차**다. 결판 표시는 그
# 회차 뷰의 종료 배지를 정할 뿐 경계를 만들지 않는다 — 종전에는 결판 뒤 회차의 delta가 곧 새 전투였고,
# 모델이 국면 정리마다 결판을 찍어 한 전투가 여러 장으로 갈렸다(실측 진격거 전투 5개).
def test_fold_keeps_a_battle_whole_when_the_next_episode_continues_fighting_after_a_conclusion():
    """36화 결판 표시 뒤 37화에 교전이 이어지면 한 카드다 — 끝 회차는 37화로 옮겨 가고 새 카드는 없다."""
    candidates = [
        _battle("d1", n=36, kind=DELTA_KIND_NEW, title="평원의 격돌", concluded=True),
        _battle("d2", n=37, kind=DELTA_KIND_STRENGTHEN, title="좌표를 둘러싼 전투", fought=True),
    ]
    at_36 = fold(candidates, boundary_n=36, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    assert at_36.canon[0].payload[CLOSED_AT_SLOT] == 36  # 36화 뷰의 잠정 배지

    at_37 = fold(candidates, boundary_n=37, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    assert [d.fold_key for d in at_37.canon] == ["21:battle:shells-town"]
    assert CLOSED_AT_SLOT not in at_37.canon[0].payload  # 37화가 결판을 안 찍었으면 진행 중
    assert at_37.canon_first["21:battle:shells-town"] == 36

    concluded_37 = [
        candidates[0],
        _battle("d2", n=37, kind=DELTA_KIND_STRENGTHEN, title="퇴각", fought=True, concluded=True),
    ]
    closed = fold(concluded_37, boundary_n=37, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    assert closed.canon[0].payload[CLOSED_AT_SLOT] == 37


def test_fold_keeps_the_conclusion_when_the_next_episode_only_reports_aftermath():
    """1화 안에서 끝난 습격전에 2화가 뒷정리(교전 없음)를 덧붙여도 종료는 1화 그대로다.

    실측(원피스): 같은 키의 2화 delta가 종료를 [1~2]로 번복했다. 종전에는 그 delta를 새 카드로
    갈라 막았는데, 교전 유무를 보면 카드도 하나이고 끝 회차도 그대로다.
    """
    candidates = [
        _battle("d1", n=1, kind=DELTA_KIND_NEW, title="습격전", concluded=True),
        _battle("d2", n=2, kind=DELTA_KIND_STRENGTHEN, title="뒷정리", fought=False),
    ]
    result = fold(candidates, boundary_n=2, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    assert [d.fold_key for d in result.canon] == ["21:battle:shells-town"]
    assert result.canon[0].payload[CLOSED_AT_SLOT] == 1


def test_fold_end_episode_is_the_last_fought_episode_not_the_last_delta():
    """3화 delta가 「교전 없음·끝남」이면 끝 회차는 마지막 교전 회차(2화)다."""
    candidates = [
        _battle("d1", n=1, kind=DELTA_KIND_NEW, title="전투 시작", fought=True),
        _battle("d2", n=2, kind=DELTA_KIND_STRENGTHEN, title="전투 계속", fought=True),
        _battle("d3", n=3, kind=DELTA_KIND_STRENGTHEN, title="끝났다", fought=False, concluded=True),
    ]
    result = fold(candidates, boundary_n=3, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    assert result.canon[0].payload[CLOSED_AT_SLOT] == 2


def test_fold_starts_a_new_card_only_when_a_later_new_delta_arrives():
    """같은 이름의 뒤 회차 new = 모델이 별개 전투라고 말한 것 — 그때만 접미 키의 새 카드다."""
    candidates = [
        _battle("d1", n=1, kind=DELTA_KIND_NEW, title="1차전", concluded=True),
        _battle("d2", n=3, kind=DELTA_KIND_NEW, title="2차전"),
    ]
    result = fold(candidates, boundary_n=3, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    by_key = {d.fold_key: d for d in result.canon}
    assert set(by_key) == {"21:battle:shells-town", "21:battle:shells-town#2"}
    assert by_key["21:battle:shells-town"].payload[CLOSED_AT_SLOT] == 1
    assert CLOSED_AT_SLOT not in by_key["21:battle:shells-town#2"].payload
    assert result.canon_first["21:battle:shells-town#2"] == 3


def test_fold_absorbs_a_legacy_dissipate_into_the_same_card():
    """옛 규약의 종결 delta는 신호일 뿐 카드를 만들지 않는다 — 결판 뒤에 와도 유령 카드가 없다.

    이미 닫힌 전투에 다시 온 소멸은 교전이 아니라 끝 회차를 밀지 않는다(실측 진격거 10화·26화의 소멸이
    5화·25화에 끝난 전투를 그 회차까지 늘렸다). 열린 전투에 처음 온 소멸은 종전대로 그 회차가 끝이다.
    """
    candidates = [
        _battle("d1", n=1, kind=DELTA_KIND_NEW, title="쉘즈 타운 전투", concluded=True),
        _battle("d2", n=2, kind=DELTA_KIND_DISSIPATE, title="전투 종결"),
    ]
    result = fold(candidates, boundary_n=2, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    assert [d.fold_key for d in result.canon] == ["21:battle:shells-town"]
    assert result.canon[0].payload["battle"][0]["title"] == "쉘즈 타운 전투"
    assert result.canon[0].payload[CLOSED_AT_SLOT] == 1

    open_then_closed = [
        _battle("d1", n=1, kind=DELTA_KIND_NEW, title="쉘즈 타운 전투"),
        _battle("d2", n=2, kind=DELTA_KIND_DISSIPATE, title="전투 종결"),
        _battle("d3", n=7, kind=DELTA_KIND_DISSIPATE, title="다시 종결"),
    ]
    result = fold(open_then_closed, boundary_n=7, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    assert [d.fold_key for d in result.canon] == ["21:battle:shells-town"]
    assert result.canon[0].payload[CLOSED_AT_SLOT] == 2


def test_fold_closes_a_battle_by_aging_when_no_fighting_follows():
    """결판 표시가 없어도 창(회차 수)만큼 교전 없이 지나면 마지막 교전 회차로 닫힌다 — 영원한 진행 중 금지."""
    candidates = [_battle("d1", n=1, kind=DELTA_KIND_NEW, title="쉘즈 타운 전투", fought=True)]
    still_open = fold(
        candidates, boundary_n=3, block=BLOCK_BATTLE_RECORD, strengthen_cap=99, battle_open_window=4
    )
    assert CLOSED_AT_SLOT not in still_open.canon[0].payload
    aged = fold(
        candidates, boundary_n=5, block=BLOCK_BATTLE_RECORD, strengthen_cap=99, battle_open_window=4
    )
    assert aged.canon[0].payload[CLOSED_AT_SLOT] == 1
    legacy = fold(candidates, boundary_n=50, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    assert CLOSED_AT_SLOT not in legacy.canon[0].payload  # 창 미주입 = 자동 종료 없음(종전 거동)


def test_fold_split_leaves_same_episode_material_with_the_concluded_battle():
    """종료점과 같은 회차의 후속 delta는 가르지 않는다 — 그 회차 안 재료는 같은 교전의 마무리다."""
    candidates = [
        _battle("d1", n=1, kind=DELTA_KIND_NEW, title="습격전", concluded=True),
        _battle("d2", n=1, kind=DELTA_KIND_STRENGTHEN, title="같은 회차 마무리", version=2),
    ]
    result = fold(candidates, boundary_n=1, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    assert [d.fold_key for d in result.canon] == ["21:battle:shells-town"]


def test_fold_numbers_each_new_battle_deterministically():
    """같은 이름의 new가 거듭되면 접미 순번이 2, 3으로 커진다 — 같은 입력이면 항상 같은 키다."""
    candidates = [
        _battle("d1", n=1, kind=DELTA_KIND_NEW, title="1차전", concluded=True),
        _battle("d2", n=2, kind=DELTA_KIND_NEW, title="2차전", concluded=True),
        _battle("d3", n=3, kind=DELTA_KIND_NEW, title="3차전"),
    ]
    result = fold(candidates, boundary_n=3, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)
    by_key = {d.fold_key: d for d in result.canon}
    assert set(by_key) == {
        "21:battle:shells-town",
        "21:battle:shells-town#2",
        "21:battle:shells-town#3",
    }
    assert by_key["21:battle:shells-town"].payload[CLOSED_AT_SLOT] == 1
    assert by_key["21:battle:shells-town#2"].payload[CLOSED_AT_SLOT] == 2
    assert CLOSED_AT_SLOT not in by_key["21:battle:shells-town#3"].payload


def test_block_policies_declare_a_dissipate_axis_for_every_block():
    """소멸 축은 10블록 전부에 값이 있다(표 완전성 — 미지정 블록이 침묵으로 남지 않게)."""
    axes = {DISSIPATE_KEEP, DISSIPATE_WITHDRAW, DISSIPATE_CLOSE}
    assert {p.dissipate for p in BLOCK_POLICIES.values()} <= axes
    assert BLOCK_POLICIES[BLOCK_BATTLE_RECORD].dissipate == DISSIPATE_CLOSE
    assert BLOCK_POLICIES[BLOCK_CLUE_BOARD].dissipate == DISSIPATE_WITHDRAW
    assert BLOCK_POLICIES[BLOCK_TIMELINE].dissipate == DISSIPATE_WITHDRAW


def test_block_policies_cover_all_ten_blocks():
    """블록별 정책 표는 10종 전부 등재(표 완전성)."""
    from pipeline.materialize.models import BLOCK_TYPES

    # season-summary는 rolling(delta 미투입)이라 정책 표에 있으나 base=rolling.
    covered = set(BLOCK_POLICIES)
    assert covered == set(BLOCK_TYPES)


# ── 강화(strengthen) 누적 축 ─────────────────────────────────────────
def test_fold_accumulates_a_strengthened_item_instead_of_replacing_it():
    """추출은 증분만 낸다("누적은 물질화 fold 몫" — 프롬프트 계약). 최신 1건만 남기면 도입 delta가 쓴
    「그게 무엇인가」가 사라진다 — 실측: 1화 「고무 성질을 부여하는 악마의 열매」가 2화 「총알을
    튕겨낸다」로 갈아끼워져, 경계 2 사용자에게 그 열매의 정체를 설명하는 문장이 없었다."""
    base = {"rows": [{"ability": "Gomu Gomu no Mi", "userEntityId": "21:c:luffy",
                      "description": "A Devil Fruit that grants rubber-like properties."}]}
    more = {"rows": [{"ability": "Gomu Gomu no Mi", "userEntityId": "21:c:luffy",
                      "description": "Deflects incoming bullets."}]}
    candidates = [
        delta("d1", block=BLOCK_ABILITY_TABLE, n=1, fold_key="gomu", payload=base),
        delta("d2", block=BLOCK_ABILITY_TABLE, n=2, fold_key="gomu", payload=more,
              kind=DELTA_KIND_STRENGTHEN),
    ]

    result = fold(candidates, boundary_n=2, block=BLOCK_ABILITY_TABLE, strengthen_cap=99)

    (folded,) = result.canon
    assert folded.delta_id == "d2"  # 레코드 좌표는 최신 그대로 — 정렬·관련도·신호가 안 흔들린다
    (row,) = folded.payload["rows"]
    assert row["description"] == (
        "A Devil Fruit that grants rubber-like properties.\n\nDeflects incoming bullets."
    )


def test_fold_keeps_differently_titled_strengthen_items_side_by_side():
    """같은 키 아래 제목이 다른 항목은 서로 다른 카드다 — 추론보드의 강화가 그렇게 온다. 합치면 두 카드가
    한 장으로 뭉개지고, 최신만 남기면 앞 회차 카드가 통째로 사라진다."""
    first = {"columns": {"fact": [{"title": "Rubber-like body", "detail": "Alvida's club fails."}]}}
    second = {"columns": {"fact": [{"title": "Origin of the power", "detail": "He ate the fruit."}]}}
    candidates = [
        delta("d1", block=BLOCK_DEDUCTION_BOARD, n=1, fold_key="luffy-power", payload=first),
        delta("d2", block=BLOCK_DEDUCTION_BOARD, n=4, fold_key="luffy-power", payload=second,
              kind=DELTA_KIND_STRENGTHEN),
    ]

    result = fold(candidates, boundary_n=4, block=BLOCK_DEDUCTION_BOARD, strengthen_cap=99)

    (folded,) = result.canon
    assert [item["title"] for item in folded.payload["columns"]["fact"]] == [
        "Rubber-like body",
        "Origin of the power",
    ]


def test_fold_does_not_merge_rows_of_the_same_ability_held_by_different_users():
    """동일성은 식별 필드 전량이다 — 능력명만 보면 같은 능력을 쓰는 두 인물이 한 행으로 뭉개져 없던
    사실이 만들어진다."""
    first = {"rows": [{"ability": "Haki", "userEntityId": "21:c:luffy", "description": "A."}]}
    second = {"rows": [{"ability": "Haki", "userEntityId": "21:c:zoro", "description": "B."}]}
    candidates = [
        delta("d1", block=BLOCK_ABILITY_TABLE, n=1, fold_key="haki", payload=first),
        delta("d2", block=BLOCK_ABILITY_TABLE, n=2, fold_key="haki", payload=second,
              kind=DELTA_KIND_STRENGTHEN),
    ]

    result = fold(candidates, boundary_n=2, block=BLOCK_ABILITY_TABLE, strengthen_cap=99)

    (folded,) = result.canon
    assert [row["userEntityId"] for row in folded.payload["rows"]] == ["21:c:luffy", "21:c:zoro"]


def test_fold_replaces_the_whole_card_where_strengthen_rewrites_it():
    """전투 기록의 강화는 장소·발단·진영을 통째로 다시 쓴다 — 누적으로 이으면 같은 전투에 세력이
    중복으로 쌓인다. 이 블록만 강화 축이 교체다."""
    first = {"battle": [{"title": "Shells Town", "place": "Base",
                         "sides": [{"name": "Luffy's Group"}]}]}
    second = {"battle": [{"title": "Shells Town", "place": "Base",
                          "sides": [{"name": "Luffy and Zoro"}]}]}
    candidates = [
        delta("d1", block=BLOCK_BATTLE_RECORD, n=2, fold_key="shells", payload=first),
        delta("d2", block=BLOCK_BATTLE_RECORD, n=3, fold_key="shells", payload=second,
              kind=DELTA_KIND_STRENGTHEN),
    ]

    result = fold(candidates, boundary_n=3, block=BLOCK_BATTLE_RECORD, strengthen_cap=99)

    (folded,) = result.canon
    assert folded.payload["battle"][0]["sides"] == [{"name": "Luffy and Zoro"}]


def test_fold_caps_accumulated_strengthens_but_never_the_introducing_delta():
    """긴 시리즈에서 한 키에 강화가 쌓이면 카드가 한없이 길어진다 — 항목 **안쪽**을 묶는 축은 이것뿐이다.
    잘리는 것은 언제나 오래된 강화지 「그게 무엇인가」를 쓴 도입분이 아니다."""
    def memo(text: str) -> dict:
        return {"worldMemo": [{"title": "Devil Fruit", "description": text}]}

    candidates = [delta("d0", block=BLOCK_WORLD_MEMO, n=1, fold_key="df", payload=memo("Intro."))]
    candidates += [
        delta(f"d{i}", block=BLOCK_WORLD_MEMO, n=1 + i, fold_key="df", payload=memo(f"S{i}."),
              kind=DELTA_KIND_STRENGTHEN)
        for i in range(1, 5)
    ]

    result = fold(candidates, boundary_n=5, block=BLOCK_WORLD_MEMO, strengthen_cap=2)

    (folded,) = result.canon
    assert folded.payload["worldMemo"][0]["description"] == "Intro.\n\nS3.\n\nS4."


def test_fold_keeps_every_ability_user_row_regardless_of_the_merge_cap():
    """능력표 행은 (능력×사용자) 동일성이라 상한이 자르는 것은 길이가 아니라 오래된 사용자 행이다 —
    실측 진격거: 입체기동장치 강화 8건 중 최근 4건만 병합돼 3화의 에렌·아르민이 표에서 사라졌다.
    세계관 카드의 상한(도입분 + 최근 강화 cap)은 그대로다."""
    def rows(*users: str) -> dict:
        return {"rows": [{"userEntityId": u, "ability": "ODM", "description": f"{u} 설명"} for u in users]}

    candidates = [delta("d0", block=BLOCK_ABILITY_TABLE, n=1, fold_key="odm", payload=rows("scouts"))]
    candidates += [
        delta(f"d{i}", block=BLOCK_ABILITY_TABLE, n=1 + i, fold_key="odm", payload=rows(f"u{i}"),
              kind=DELTA_KIND_STRENGTHEN)
        for i in range(1, 7)
    ]

    result = fold(candidates, boundary_n=8, block=BLOCK_ABILITY_TABLE, strengthen_cap=2)

    (folded,) = result.canon
    assert [r["userEntityId"] for r in folded.payload["rows"]] == ["scouts", *[f"u{i}" for i in range(1, 7)]]


def test_fold_restarts_accumulation_after_a_withdrawal():
    """철회 블록에서 소멸은 앞선 내용을 캐논에서 뺀다 — 재도입분에 무효화된 서술이 얹히면 뷰가 거짓을
    말한다."""
    def clue(text: str) -> dict:
        return {"clue": [{"title": "The map", "description": text}]}

    candidates = [
        delta("d1", block=BLOCK_CLUE_BOARD, n=1, fold_key="map", payload=clue("Withdrawn fact.")),
        delta("d2", block=BLOCK_CLUE_BOARD, n=2, fold_key="map", payload=clue("Dissolved."),
              kind=DELTA_KIND_DISSIPATE),
        delta("d3", block=BLOCK_CLUE_BOARD, n=3, fold_key="map", payload=clue("Reopened.")),
    ]

    result = fold(candidates, boundary_n=3, block=BLOCK_CLUE_BOARD, strengthen_cap=99)

    (folded,) = result.canon
    assert folded.payload["clue"][0]["description"] == "Reopened."


def test_fold_does_not_repeat_prose_the_strengthen_delta_restates():
    """강화가 앞 회차 서술을 되풀이해 오는 경우가 있다(모델이 계약과 달리 누적본을 다시 쓴 판) — 그대로
    이으면 같은 문장이 카드에 두 번 실린다."""
    def memo(text: str) -> dict:
        return {"worldMemo": [{"title": "Grand Line", "description": text}]}

    candidates = [
        delta("d1", block=BLOCK_WORLD_MEMO, n=1, fold_key="gl", payload=memo("A sea route.")),
        delta("d2", block=BLOCK_WORLD_MEMO, n=3, fold_key="gl",
              payload=memo("A sea route. Roger hid his treasure there."),
              kind=DELTA_KIND_STRENGTHEN),
    ]

    result = fold(candidates, boundary_n=3, block=BLOCK_WORLD_MEMO, strengthen_cap=99)

    (folded,) = result.canon
    assert folded.payload["worldMemo"][0]["description"] == (
        "A sea route. Roger hid his treasure there."
    )


def test_fold_merges_a_character_by_its_minted_reference_not_its_display_name():
    """실측 회귀 — 인물 항목은 fold 시점에 표시명(`name`)이 **없다**. 표시명은 resolve가 프로젝션에서
    심고, 그때까지 항목이 들고 있는 것은 코드가 민팅한 `entityId`뿐이다. 계약만 읽고 `name`으로
    동일성을 잡았더니 같은 인물이 경계 뷰에 카드 두 장으로 나왔다."""
    def card(desc: str, relation: str) -> dict:
        return {
            "characters": [
                {
                    "entityId": "21:character:luffy",
                    "alias": "Luffy",
                    "description": desc,
                    "relations": [
                        {"characterEntityId": relation, "description": "함께 움직인다"}
                    ],
                }
            ]
        }

    candidates = [
        delta("d1", block=BLOCK_CHARACTER_GRAPH, n=1, fold_key="luffy",
              payload=card("항해를 시작한 해적.", "21:character:koby")),
        delta("d2", block=BLOCK_CHARACTER_GRAPH, n=2, fold_key="luffy",
              payload=card("해군 수뇌부와 맞선다.", "21:character:zoro"),
              kind=DELTA_KIND_STRENGTHEN),
    ]

    result = fold(candidates, boundary_n=2, block=BLOCK_CHARACTER_GRAPH, strengthen_cap=99)

    (folded,) = result.canon
    (character,) = folded.payload["characters"]  # 카드는 한 장이어야 한다
    assert character["description"] == "항해를 시작한 해적.\n\n해군 수뇌부와 맞선다."
    # 관계는 대상이 다르므로 나란히 쌓인다(같은 대상이면 서술이 이어진다).
    assert [r["characterEntityId"] for r in character["relations"]] == [
        "21:character:koby",
        "21:character:zoro",
    ]


# ── 레인별 첫 등장 회차(카드 시작 회차의 원천) ────────────────────────
def test_canon_first_ordinals_ignore_filler_episodes_of_the_same_key():
    """필러 회차의 delta가 캐논 카드의 시작 회차를 앞당기면 안 된다.

    키별 최신 하나만 접히므로 시작 회차는 이력에서 오는데, 그 이력의 모수가 레인 자격과 다르면
    독자에게 **보여준 적 없는 회차를 시작으로 가리키는 카드**가 나간다 — 필러 delta는 캐논 레인에
    실리지 않으므로 그 회차의 사건은 캐논 뷰 어디에도 없다.
    """
    candidates = [
        filler_delta("f1", block=BLOCK_TIMELINE, n=2, arc_id="a1", fold_key="battle"),
        delta("d1", block=BLOCK_TIMELINE, n=4, fold_key="battle"),
    ]
    result = fold(
        candidates,
        boundary_n=5,
        block=BLOCK_TIMELINE,
        strengthen_cap=99,
        filler_arcs=[arc("a1", start=2, end=3)],
    )
    assert result.canon_first == {"battle": 4}  # 필러 2화가 시작을 앞당기지 않는다


def test_overlay_first_ordinals_come_from_the_filler_lane_not_the_canon_one():
    """오버레이는 필러 delta로 서는 레인이라 그 시작 회차도 필러 이력에서 와야 한다.

    캐논 모수를 쓰면 배지 카드의 시작 회차가 비거나(그 키가 캐논에 없다) 캐논 회차를 가리킨다 —
    두 레인이 자격이 다르므로 집합도 둘이어야 하는 이유다.
    """
    candidates = [
        filler_delta("f1", block=BLOCK_TIMELINE, n=2, arc_id="a1", fold_key="omake"),
        filler_delta("f2", block=BLOCK_TIMELINE, n=3, arc_id="a1", fold_key="omake"),
        delta("d1", block=BLOCK_TIMELINE, n=1, fold_key="canon-only"),
    ]
    result = fold(
        candidates,
        boundary_n=3,
        block=BLOCK_TIMELINE,
        strengthen_cap=99,
        filler_arcs=[arc("a1", start=2, end=3)],
    )
    assert result.overlay_first == {"omake": 2}
    assert "omake" not in result.canon_first  # 필러 키는 캐논 집합에 없다


def test_first_ordinals_still_exclude_the_deltas_fold_itself_refuses():
    """모수는 fold 자격 그대로다 — 채점 미완 격리·경계 초과는 시작 회차에도 들어오지 않는다."""
    candidates = [
        delta("q1", block=BLOCK_TIMELINE, n=1, fold_key="k", score_quarantined=True),
        delta("d2", block=BLOCK_TIMELINE, n=2, fold_key="k"),
        delta("d9", block=BLOCK_TIMELINE, n=9, fold_key="k"),
    ]
    result = fold(candidates, boundary_n=5, block=BLOCK_TIMELINE, strengthen_cap=99)
    assert result.canon_first == {"k": 2}


def test_fold_joins_a_prose_card_whose_title_drifted_under_the_same_key():
    """지목 채널이 제목을 자유롭게 풀었으므로, 같은 키의 산문 카드는 제목이 달라도 한 장이다.

    종전에는 제목이 흔들리면 **다른 키**로 갈려 이 함수에 함께 오지도 않았다. 지금은 같은 키로
    접히므로 제목 축만 남겨 두면 분열이 카드 밖에서 카드 안으로 옮겨올 뿐이다(실측: 고무고무
    열매 한 키가 제목 3개로 3행).
    """
    first = {"worldMemo": [{"title": "Devil Fruit", "description": "A fruit that grants powers."}]}
    second = {
        "worldMemo": [
            {"title": "The Price of the Devil Fruit", "description": "Eaters cannot swim."}
        ]
    }
    candidates = [
        delta("d1", block=BLOCK_WORLD_MEMO, n=1, fold_key="devil-fruit", payload=first),
        delta("d2", block=BLOCK_WORLD_MEMO, n=2, fold_key="devil-fruit", payload=second,
              kind=DELTA_KIND_STRENGTHEN),
    ]

    result = fold(candidates, boundary_n=2, block=BLOCK_WORLD_MEMO, strengthen_cap=99)

    (folded,) = result.canon
    (card,) = folded.payload["worldMemo"]  # 두 장이 아니라 한 장
    assert "grants powers" in card["description"]
    assert "cannot swim" in card["description"]
    # 주제를 이름 짓는 것은 도입분이다 — 강화분 제목은 그 회차 증분을 가리킬 뿐이라 덮지 않는다.
    assert card["title"] == "Devil Fruit"


def test_fold_keeps_a_multi_item_prose_delta_split():
    """한 delta가 항목 여럿을 실었으면 그 안에서는 서로 다른 항목이다 — 뭉개지 않는다."""
    first = {"worldMemo": [{"title": "Devil Fruit", "description": "A."}]}
    second = {
        "worldMemo": [
            {"title": "Red Line", "description": "B."},
            {"title": "Grand Line", "description": "C."},
        ]
    }
    candidates = [
        delta("d1", block=BLOCK_WORLD_MEMO, n=1, fold_key="devil-fruit", payload=first),
        delta("d2", block=BLOCK_WORLD_MEMO, n=2, fold_key="devil-fruit", payload=second,
              kind=DELTA_KIND_STRENGTHEN),
    ]

    result = fold(candidates, boundary_n=2, block=BLOCK_WORLD_MEMO, strengthen_cap=99)

    (folded,) = result.canon
    assert [c["title"] for c in folded.payload["worldMemo"]] == [
        "Devil Fruit",
        "Red Line",
        "Grand Line",
    ]


# ── 관계도 서술 보존(도입 + 최신)과 강화 상한 해제 ─────────────────────
_AKI = "4:character:aki"


def _aki(n: int, desc: str, *, rels: dict[str, str] | None = None, sub: list[dict] | None = None,
         kind: str = DELTA_KIND_STRENGTHEN, **extra):
    character: dict = {"entityId": _AKI, "description": desc}
    if rels is not None:
        character["relations"] = [
            {"characterEntityId": target, "description": text} for target, text in rels.items()
        ]
    if sub is not None:
        character["subDescription"] = sub
    return delta(f"aki{n}", block=BLOCK_CHARACTER_GRAPH, n=n, fold_key=_AKI,
                 payload={"characters": [character]}, kind=kind, **extra)


def _aki_card(candidates, *, boundary_n: int, cap: int = 4) -> dict:
    result = fold(candidates, boundary_n=boundary_n, block=BLOCK_CHARACTER_GRAPH, strengthen_cap=cap)
    (folded,) = result.canon
    (character,) = folded.payload["characters"]
    return character


def test_fold_character_graph_description_keeps_intro_and_latest_strengthen_only():
    """실측 체인소 맨: 추출이 회차마다 인물을 다시 소개해 카드가 5문단까지 쌓였다(덴지 목표 4번 반복).
    관계도는 도입 문단과 가장 최근 강화 하나만 남긴다."""
    candidates = [
        _aki(2, "A Devil Hunter.", kind=DELTA_KIND_NEW),
        _aki(5, "A disciplined devil hunter who takes Denji in."),
        _aki(8, "A Public Safety Devil Hunter who mourns Himeno."),
        _aki(11, "A Public Safety devil hunter who makes a contract with the Future Devil."),
    ]

    character = _aki_card(candidates, boundary_n=11)

    assert character["description"] == (
        "A Devil Hunter.\n\nA Public Safety devil hunter who makes a contract with the Future Devil."
    )


def test_fold_character_graph_relations_survive_past_the_strengthen_cap():
    """실측 체인소 맨 12화: 상한 창이 밀리면서 아키 카드의 5화 delta가 통째로 빠져 「아키→파워」 관계가
    끊겼고, 1-hop 보충이 파워를 다시 부르지 못했다. 관계도는 상한을 끄고 모든 delta가 관계에 기여한다."""
    candidates = [
        _aki(2, "A Devil Hunter.", rels={"4:character:denji": "Senior."}, kind=DELTA_KIND_NEW),
        _aki(5, "Takes custody.", rels={"4:character:power": "Takes Power under his custody."}),
        _aki(6, "Blocks Kobeni.", rels={"4:character:denji": "Protects him."}),
        _aki(8, "Mourns.", rels={"4:character:himeno": "Former partner."}),
        _aki(11, "Grieves.", rels={}),
        _aki(12, "Recovers.", rels={"4:character:kobeni": "Junior."}),
    ]

    character = _aki_card(candidates, boundary_n=12, cap=4)

    assert [r["characterEntityId"] for r in character["relations"]] == [
        "4:character:denji",
        "4:character:power",
        "4:character:himeno",
        "4:character:kobeni",
    ]


def test_fold_character_graph_relation_description_keeps_intro_and_latest():
    """같은 대상과의 관계 설명도 인물 설명과 같은 축이다 — 회차마다 잇지 않고 도입 + 최신만."""
    target = "4:character:denji"
    candidates = [
        _aki(2, "A Devil Hunter.", rels={target: "His senior."}, kind=DELTA_KIND_NEW),
        _aki(5, "B.", rels={target: "Lives with him."}),
        _aki(8, "C.", rels={target: "Fights beside him."}),
    ]

    character = _aki_card(candidates, boundary_n=8)

    (relation,) = character["relations"]
    assert relation["description"] == "His senior.\n\nFights beside him."


def test_fold_character_graph_sub_description_keeps_intro_and_recent_three_items():
    """상한을 끄면 항목별 보충 설명이 회차마다 늘어난다 — 도입 항목 + 최근 3개로 묶는다."""
    candidates = [_aki(1, "A Devil Hunter.", sub=[{"title": "T1", "content": "c1"}], kind=DELTA_KIND_NEW)]
    candidates += [
        _aki(i, f"S{i}.", sub=[{"title": f"T{i}", "content": f"c{i}"}]) for i in range(2, 7)
    ]

    character = _aki_card(candidates, boundary_n=6)

    assert [s["title"] for s in character["subDescription"]] == ["T1", "T4", "T5", "T6"]


def test_fold_character_graph_two_paragraph_card_matches_the_legacy_join_byte_for_byte():
    """남는 문단이 2개 이하인 카드는 종전 잇기와 같은 문자열이어야 한다 — 그런 뷰는 입력 해시가 안
    움직인다(경계 1·2처럼 강화가 한 번뿐인 뷰가 헛 재물질화되지 않는다). 포함 판정도 종전과 같다."""
    candidates = [
        _aki(1, "  A Devil Hunter.  ", kind=DELTA_KIND_NEW),
        _aki(2, "A Devil Hunter."),  # 도입분을 되풀이한 판 — 한 번만
        _aki(3, "Lives with Denji."),
    ]

    character = _aki_card(candidates, boundary_n=3)

    assert character["description"] == "A Devil Hunter.\n\nLives with Denji."


def test_fold_character_graph_drops_hallucination_claims_of_trimmed_paragraphs():
    """잘려 나간 중간 문단의 환각 인용이 자문에 계속 따라오면 게시본에 없는 문장을 무근거라 지목한다.
    남은 문단의 인용과 인용 없는 옛 판정은 그대로 남는다."""
    trimmed = [
        _aki(1, "A Devil Hunter.", kind=DELTA_KIND_NEW),
        _aki(2, "A teenage hunter.", hallucination=True, hallucination_claims=("teenage hunter",)),
        _aki(3, "Lives with Denji."),
    ]
    result = fold(trimmed, boundary_n=3, block=BLOCK_CHARACTER_GRAPH, strengthen_cap=4)
    (folded,) = result.canon
    assert (folded.hallucination, folded.hallucination_claims) == (False, ())

    kept = [
        _aki(1, "A teenage Devil Hunter.", kind=DELTA_KIND_NEW, hallucination=True,
             hallucination_claims=("Teenage  devil hunter",)),
        _aki(2, "B.", hallucination=True),  # 인용 없는 옛 판정
        _aki(3, "Lives with Denji."),
    ]
    result = fold(kept, boundary_n=3, block=BLOCK_CHARACTER_GRAPH, strengthen_cap=4)
    (folded,) = result.canon
    assert (folded.hallucination, folded.hallucination_claims) == (True, ("Teenage  devil hunter",))


def test_fold_world_memo_still_joins_every_paragraph_within_the_cap():
    """서술 보존 축은 관계도 한정이다 — 세계관 카드는 종전대로 상한 안의 강화를 전부 잇는다."""
    def memo(text: str) -> dict:
        return {"worldMemo": [{"title": "Public Safety", "description": text}]}

    candidates = [delta("m1", block=BLOCK_WORLD_MEMO, n=1, fold_key="ps", payload=memo("A."))]
    candidates += [
        delta(f"m{i}", block=BLOCK_WORLD_MEMO, n=i, fold_key="ps", payload=memo(f"S{i}."),
              kind=DELTA_KIND_STRENGTHEN)
        for i in range(2, 5)
    ]

    result = fold(candidates, boundary_n=4, block=BLOCK_WORLD_MEMO, strengthen_cap=4)

    (folded,) = result.canon
    assert folded.payload["worldMemo"][0]["description"] == "A.\n\nS2.\n\nS3.\n\nS4."
    assert BLOCK_POLICIES[BLOCK_WORLD_MEMO].prose_keep_recent is None
