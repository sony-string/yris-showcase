"""관련도 공용 결정적 모듈 테스트 — 필러 제외·≤N·상한 k·동일 호출 재현.

산식(앵커 집합 평균·최근 창 고정·잔여 슬롯 유사도)은 **임베딩 보유 경로**에서만 갈라지므로
그 경로를 명시 커버한다 — 부재 경로(순수 최근성)만 보면 산식 회귀가 초록으로 통과한다.
"""

from __future__ import annotations

from pipeline.materialize.fold import fold
from pipeline.materialize.models import BLOCK_TIMELINE
from pipeline.materialize.relevance import SHARED_RELEVANCE, SharedRelevance

from tests.support.materialize import delta, filler_delta


def test_relevance_selects_only_canon_below_boundary():
    """캐논·≤N만 후보 — 미래·필러 delta는 결정적 제외(임베딩에 안 맡김)."""
    candidates = [
        delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1"),
        delta("d2", block=BLOCK_TIMELINE, n=9, fold_key="e2"),  # >N 제외
        filler_delta("f1", block=BLOCK_TIMELINE, n=3, arc_id="a", fold_key="e3"),  # 필러 제외
    ]
    selected = SHARED_RELEVANCE.select(candidates, boundary_n=5, k=10, similarity_threshold=0.0)
    assert [d.delta_id for d in selected] == ["d1"]


def test_relevance_excludes_score_quarantined_delta():
    """채점-미완 격리 delta는 관련도 후보에서도 제외(fold와 동일 D3 — 무검사 통과 0)."""
    candidates = [
        delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1"),
        delta("dq", block=BLOCK_TIMELINE, n=3, fold_key="e2", score_quarantined=True),
    ]
    selected = SHARED_RELEVANCE.select(candidates, boundary_n=5, k=10, similarity_threshold=0.0)
    assert [d.delta_id for d in selected] == ["d1"]


def test_relevance_recency_order_when_no_embeddings():
    """임베딩 부재 시 순수 최근성 정렬(max_episode_touched DESC, id) — 결정적."""
    candidates = [
        delta("d1", block=BLOCK_TIMELINE, n=1, fold_key="e1"),
        delta("d2", block=BLOCK_TIMELINE, n=4, fold_key="e2"),
        delta("d3", block=BLOCK_TIMELINE, n=3, fold_key="e3"),
    ]
    selected = SHARED_RELEVANCE.select(candidates, boundary_n=5, k=2, similarity_threshold=0.0)
    assert [d.delta_id for d in selected] == ["d2", "d3"]


def test_relevance_bounds_selection_to_k():
    """상한 k — bounded 선택(관련도 파라미터 k는 잡 설정 주입)."""
    candidates = [delta(f"d{i}", block=BLOCK_TIMELINE, n=i, fold_key=f"e{i}") for i in range(1, 6)]
    selected = SHARED_RELEVANCE.select(candidates, boundary_n=10, k=3, similarity_threshold=0.0)
    assert len(selected) == 3


def test_relevance_embedding_similarity_filters_below_threshold():
    """임베딩 있으면 앵커(최근) 대비 유사도 임계 미만 제외 + 유사도 정렬(임베딩 유사도 + 최근성)."""
    candidates = [
        delta("anchor", block=BLOCK_TIMELINE, n=5, fold_key="e0", embedding=[1.0, 0.0]),
        delta("near", block=BLOCK_TIMELINE, n=4, fold_key="e1", embedding=[0.9, 0.1]),
        delta("far", block=BLOCK_TIMELINE, n=3, fold_key="e2", embedding=[0.0, 1.0]),  # 직교 → 제외
    ]
    selected = SHARED_RELEVANCE.select(candidates, boundary_n=5, k=10, similarity_threshold=0.5)
    ids = [d.delta_id for d in selected]
    assert "far" not in ids
    assert ids[0] == "anchor"  # 자기 유사도 1.0 최상위
    assert set(ids) == {"anchor", "near"}


def test_relevance_shared_module_reproduces_same_selection():
    """: 같은 호출은 같은 선택(결정성) — 재실행·재물질화가 노출 집합을 흔들지 않는다.

    ⚠️ divergence 0의 보장 방식이 바뀌었다: 압축은 이제 관련도를 스스로 부르지 않고
    물질화가 **항목 단위로 고른 그 값**을 받는다(재현 → 항등). 이 모듈의 결정성은 여전히 그 선택이
    재실행마다 같음을 떠받치므로 남는다 — 근거 항등 자체는
    `test_materialize_compaction.py::test_compaction_input_is_exactly_the_items_the_view_carries`.
    """
    candidates = [
        delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1", embedding=[1.0, 0.0]),
        delta("d2", block=BLOCK_TIMELINE, n=4, fold_key="e2", embedding=[0.8, 0.2]),
        delta("d3", block=BLOCK_TIMELINE, n=3, fold_key="e3", embedding=[0.2, 0.8]),
    ]
    # 물질화 경로(fold된 캐논 후보) ↔ 블록요약 경로(동일 후보) — 같은 모듈 인스턴스.
    materialize_call = SHARED_RELEVANCE.select(candidates, boundary_n=5, k=2, similarity_threshold=0.0)
    summary_call = SHARED_RELEVANCE.select(candidates, boundary_n=5, k=2, similarity_threshold=0.0)
    assert [d.delta_id for d in materialize_call] == [d.delta_id for d in summary_call]


def test_relevance_selection_matches_fold_canon_candidates():
    """관련도는 fold된 캐논 후보군을 소비 — fold 캐논 ⊇ 관련도 선택(같은 필러 제외 규칙)."""
    candidates = [
        delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1"),
        delta("d2", block=BLOCK_TIMELINE, n=4, fold_key="e2"),
        filler_delta("f1", block=BLOCK_TIMELINE, n=3, arc_id="a", fold_key="e3"),
    ]
    folded = fold(candidates, boundary_n=5, block=BLOCK_TIMELINE, strengthen_cap=99)
    selected = SHARED_RELEVANCE.select(candidates, boundary_n=5, k=10, similarity_threshold=0.0)
    canon_ids = {d.delta_id for d in folded.canon}
    selected_ids = {d.delta_id for d in selected}
    assert selected_ids <= canon_ids


def test_relevance_pins_recent_window_over_higher_similarity():
    """: 최근 창(경계 인접 w화) 후보는 유사도와 무관하게 먼저 고정 — 「최근 타임라인」 회복."""
    candidates = [
        delta("boundary", block=BLOCK_TIMELINE, n=5, fold_key="e0", embedding=[1.0, 0.0]),
        delta("recent", block=BLOCK_TIMELINE, n=4, fold_key="e1", embedding=[0.0, 1.0]),  # 직교
        delta("old_similar", block=BLOCK_TIMELINE, n=1, fold_key="e2", embedding=[1.0, 0.0]),
    ]
    selected = SHARED_RELEVANCE.select(
        candidates, boundary_n=5, k=2, similarity_threshold=0.5, recent_window=2
    )
    # 창(4~5화) 2건이 슬롯을 채운다 — 유사도 1.0인 1화 후보가 밀린다(고정 우선).
    assert {d.delta_id for d in selected} == {"boundary", "recent"}


def test_relevance_recent_window_beyond_k_truncates_by_recency():
    """창 안 후보가 k를 넘으면 최근성 순 절단(결정적) — 창이 상한 k를 깨지 않는다."""
    candidates = [
        delta(f"d{n}", block=BLOCK_TIMELINE, n=n, fold_key=f"e{n}", embedding=[1.0, 0.0])
        for n in (1, 2, 3, 4, 5)
    ]
    selected = SHARED_RELEVANCE.select(
        candidates, boundary_n=5, k=2, similarity_threshold=0.0, recent_window=5
    )
    assert [d.delta_id for d in selected] == ["d5", "d4"]


def test_relevance_fills_remaining_slots_by_similarity_after_the_window():
    """창 고정 후 **남은 슬롯만** 유사도 순 — 창 밖 후보는 임계·유사도 경쟁을 그대로 받는다."""
    candidates = [
        delta("boundary", block=BLOCK_TIMELINE, n=5, fold_key="e0", embedding=[1.0, 0.0]),
        delta("old_near", block=BLOCK_TIMELINE, n=2, fold_key="e1", embedding=[0.9, 0.1]),
        delta("old_far", block=BLOCK_TIMELINE, n=1, fold_key="e2", embedding=[0.0, 1.0]),
    ]
    selected = SHARED_RELEVANCE.select(
        candidates, boundary_n=5, k=3, similarity_threshold=0.5, recent_window=1
    )
    assert [d.delta_id for d in selected] == ["boundary", "old_near"]  # 직교 후보는 임계 탈락.


def test_relevance_anchor_is_the_boundary_episode_delta_set():
    """: 앵커 = 경계 회차 delta **집합의 평균 벡터**(사전순 최대 1건 폐기 — 임의 축 제거).

    구 산식이면 앵커 = 경계 회차 중 delta_id 최대인 `b_second`([0,1]) 하나라 [1,0] 후보의 유사도가
    0.0으로 떨어져 임계 탈락한다. 집합 평균이면 두 축의 중간이라 살아남는다.
    """
    candidates = [
        delta("b_first", block=BLOCK_TIMELINE, n=5, fold_key="e0", embedding=[1.0, 0.0]),
        delta("b_second", block=BLOCK_TIMELINE, n=5, fold_key="e1", embedding=[0.0, 1.0]),
        delta("past", block=BLOCK_TIMELINE, n=1, fold_key="e2", embedding=[1.0, 0.0]),
    ]
    selected = SHARED_RELEVANCE.select(
        candidates, boundary_n=5, k=3, similarity_threshold=0.5, recent_window=1
    )
    assert "past" in {d.delta_id for d in selected}


def test_relevance_anchor_falls_back_to_latest_episode_set_when_boundary_has_no_delta():
    """경계 회차 delta 부재(키별 최신 fold의 흔한 형태) = pool 내 **최신 회차 집합**으로 폴백."""
    candidates = [
        delta("l_first", block=BLOCK_TIMELINE, n=4, fold_key="e0", embedding=[1.0, 0.0]),
        delta("l_second", block=BLOCK_TIMELINE, n=4, fold_key="e1", embedding=[0.0, 1.0]),
        delta("past", block=BLOCK_TIMELINE, n=1, fold_key="e2", embedding=[1.0, 0.0]),
    ]
    selected = SHARED_RELEVANCE.select(
        candidates, boundary_n=9, k=3, similarity_threshold=0.5, recent_window=1
    )
    # 창(9화)에는 아무도 없고, 앵커는 4화 집합 평균 — [1,0] 후보가 0.707로 임계를 넘는다.
    assert {d.delta_id for d in selected} == {"l_first", "l_second", "past"}


def test_relevance_falls_back_to_recency_when_anchor_episode_has_no_embedding():
    """앵커 집합에 벡터가 없으면 순수 최근성(임베딩 부재 경로와 같은 취급 — 조용한 0 필터 금지)."""
    candidates = [
        delta("boundary", block=BLOCK_TIMELINE, n=5, fold_key="e0"),  # 벡터 없음
        delta("past_high", block=BLOCK_TIMELINE, n=1, fold_key="e1", embedding=[1.0, 0.0]),
        delta("past_low", block=BLOCK_TIMELINE, n=3, fold_key="e2", embedding=[0.0, 1.0]),
    ]
    selected = SHARED_RELEVANCE.select(
        candidates, boundary_n=5, k=3, similarity_threshold=0.9, recent_window=1
    )
    assert [d.delta_id for d in selected] == ["boundary", "past_low", "past_high"]


def test_relevance_window_absent_keeps_pure_similarity_selection():
    """`recent_window` 생략 = 창 고정 없음(가산 확장의 하위 호환 — 배선 전 process 경로)."""
    candidates = [
        delta("boundary", block=BLOCK_TIMELINE, n=5, fold_key="e0", embedding=[1.0, 0.0]),
        delta("recent_far", block=BLOCK_TIMELINE, n=4, fold_key="e1", embedding=[0.0, 1.0]),
    ]
    selected = SHARED_RELEVANCE.select(candidates, boundary_n=5, k=2, similarity_threshold=0.5)
    assert [d.delta_id for d in selected] == ["boundary"]


def test_relevance_selection_is_independent_of_candidate_input_order():
    """후보 입력 순서가 달라도 같은 선택(결정성 — 저장소 반환 순서에 기대지 않는다)."""
    candidates = [
        delta("d1", block=BLOCK_TIMELINE, n=1, fold_key="e1", embedding=[1.0, 0.0]),
        delta("d2", block=BLOCK_TIMELINE, n=3, fold_key="e2", embedding=[0.8, 0.2]),
        delta("d3", block=BLOCK_TIMELINE, n=5, fold_key="e3", embedding=[0.2, 0.8]),
    ]
    kwargs = {"boundary_n": 5, "k": 2, "similarity_threshold": 0.0, "recent_window": 2}
    forward = SHARED_RELEVANCE.select(candidates, **kwargs)
    backward = SHARED_RELEVANCE.select(list(reversed(candidates)), **kwargs)
    assert [d.delta_id for d in forward] == [d.delta_id for d in backward]


def test_relevance_is_stateless_instance_reusable():
    """무상태 인스턴스 — 재사용해도 동일 결과(동일 호출 구조 보장의 전제)."""
    rel = SharedRelevance()
    candidates = [delta("d1", block=BLOCK_TIMELINE, n=2, fold_key="e1")]
    first = rel.select(candidates, boundary_n=5, k=1, similarity_threshold=0.0)
    second = rel.select(candidates, boundary_n=5, k=1, similarity_threshold=0.0)
    assert [d.delta_id for d in first] == [d.delta_id for d in second]


# ── 항목(카드) 단위 예산 — 가산 확장 ─────────────────────────
def _sized(delta_id: str, *, n: int, items: int, **kw):
    """항목 `items`개를 싣는 후보 — 항목 예산의 계량 대상(프로즈 delta의 실측 형태)."""
    return delta(
        delta_id,
        block=BLOCK_TIMELINE,
        n=n,
        fold_key=delta_id,
        payload={"timeline": [{"title": f"{delta_id}-{i}"} for i in range(items)]},
        **kw,
    )


def _count(record) -> int:
    return len(record.payload["timeline"])


def test_item_budget_stops_pulling_candidates_once_the_items_are_covered():
    """상한 축이 항목으로 옮겨진다 — delta 하나가 항목 여럿을 실으면 후보를 덜 담는다."""
    candidates = [_sized(f"d{n}", n=n, items=4) for n in (1, 2, 3, 4)]
    selected = SHARED_RELEVANCE.select(
        candidates, boundary_n=4, k=4, similarity_threshold=0.0,
        recent_window=1, item_cap=6, item_count=_count,
    )
    assert len(selected) == 2  # 4항목 + 4항목이면 예산 6을 이미 넘긴다.


def test_item_budget_binds_the_recent_window_too():
    """최근 창은 임계 무관 통과지만 **예산 밖은 아니다** — 경계 초반 상한 무력화 경로를 닫는다."""
    candidates = [_sized(f"d{n}", n=n, items=2) for n in (1, 2, 3, 4, 5)]
    selected = SHARED_RELEVANCE.select(
        candidates, boundary_n=5, k=5, similarity_threshold=0.0,
        recent_window=99, item_cap=4, item_count=_count,
    )
    assert [d.delta_id for d in selected] == ["d5", "d4"]  # 창 전량 통과가 아니다.


def test_item_budget_still_takes_a_candidate_larger_than_the_whole_budget():
    """예산보다 큰 후보 하나는 담는다 — 빈 배열은 정보 소실이고 절단은 호출자 몫이다."""
    selected = SHARED_RELEVANCE.select(
        [_sized("d1", n=1, items=50)], boundary_n=5, k=5, similarity_threshold=0.0,
        recent_window=1, item_cap=3, item_count=_count,
    )
    assert [d.delta_id for d in selected] == ["d1"]


def test_item_budget_absent_keeps_the_delta_cap_behaviour():
    """`item_cap` 생략 = 항목 축 없음(가산 확장의 하위 호환 — 02·10 경로가 그대로 돈다)."""
    candidates = [_sized(f"d{n}", n=n, items=4) for n in (1, 2, 3)]
    selected = SHARED_RELEVANCE.select(
        candidates, boundary_n=3, k=3, similarity_threshold=0.0, recent_window=1
    )
    assert len(selected) == 3


# ── 회차 배분 축(라운드로빈·예약·회차 내 순위) ─────────────────
# 실측 delta 분포(원피스 1~3화, 타임라인): 1화 5건·2화 7건·3화 12건(각 1항목). 이 분포에서 경계 3의
# 뷰가 3화 12건만 실어 1·2화가 전멸했다 — 아래 케이스들이 그 지점을 고정한다.
_LIVE_TIMELINE = {1: 5, 2: 7, 3: 12}
_LIVE_ARGS = {
    "k": 12,
    "similarity_threshold": 0.6,
    "recent_window": 2,
    "item_cap": 12,
    "episode_item_cap": 2,
    "similarity_reserve": 4,
}


def _live_pool(dist=None):
    """실측 분포 픽스처 — 회차마다 조금씩 다른 방향의 벡터(회차 내 순위가 갈리도록)."""
    dist = dist or _LIVE_TIMELINE
    return [
        delta(
            f"{ep}-{i:02d}",
            block=BLOCK_TIMELINE,
            n=ep,
            fold_key=f"21:timeline:k{ep}-{i}",
            payload={"timeline": [{"title": f"ep{ep}-{i}"}]},
            embedding=[1.0, 0.15 * ((ep + i) % 5)],
        )
        for ep, count in dist.items()
        for i in range(count)
    ]


def _episode_histogram(selected):
    return {ep: [d.max_episode_touched for d in selected].count(ep) for ep in {
        d.max_episode_touched for d in selected
    }}


def test_boundary_cutoff_shows_every_episode_not_just_the_densest_one():
    """실측 회귀의 본체 — 경계 3에서 1·2·3화가 **전부** 실린다(3화 12건 독식 폐기)."""
    selected = SHARED_RELEVANCE.select(
        _live_pool(), boundary_n=3, item_count=_count, **_LIVE_ARGS
    )
    histogram = _episode_histogram(selected)
    assert set(histogram) == {1, 2, 3}
    assert sum(histogram.values()) == 12  # 예산은 그대로 다 쓴다(노출량 손실 없음).


def test_episode_item_cap_bounds_each_episode_before_the_residual_pass():
    """회차당 상한이 라운드로빈의 한 바퀴를 정한다 — 잔여 우선권은 **현재 회차에만** 준다."""
    selected = SHARED_RELEVANCE.select(
        _live_pool(), boundary_n=3, item_count=_count, **_LIVE_ARGS
    )
    histogram = _episode_histogram(selected)
    assert histogram[1] == 2 and histogram[2] == 2  # 이전 회차는 상한에서 멈춘다.
    assert histogram[3] > 2  # 남은 예산은 경계 회차가 되찾는다.


def test_similarity_path_runs_instead_of_being_starved_by_the_window():
    """창 밖(1화)이 실린다 = 유사도 단계가 실제로 실행됐다(예산 소진으로 미실행이던 경로)."""
    selected = SHARED_RELEVANCE.select(
        _live_pool(), boundary_n=3, item_count=_count, **_LIVE_ARGS
    )
    # 창은 2·3화(recent_window=2)라, 1화가 실렸다는 것은 유사도 경로를 통과했다는 뜻이다.
    assert 1 in _episode_histogram(selected)


def test_similarity_reserve_is_returned_to_the_window_when_nothing_passes_the_threshold():
    """임계를 넘는 이전 회차가 없으면 예약분은 놀지 않고 창이 되찾는다(예산 공회전 금지)."""
    pool = [
        _sized("cur", n=3, items=1, embedding=[1.0, 0.0]),
        _sized("cur2", n=3, items=1, embedding=[1.0, 0.0]),
        _sized("cur3", n=3, items=1, embedding=[1.0, 0.0]),
        _sized("old", n=1, items=1, embedding=[0.0, 1.0]),  # 직교 — 임계 탈락
    ]
    selected = SHARED_RELEVANCE.select(
        pool, boundary_n=3, k=4, similarity_threshold=0.5, recent_window=2,
        item_cap=4, item_count=_count, episode_item_cap=2, similarity_reserve=2,
    )
    assert [d.delta_id for d in selected] == ["cur", "cur2", "cur3"]


def test_narrow_budget_gives_every_window_episode_one_item_before_any_gets_two():
    """예산이 한 바퀴만 도는 폭이면 회차마다 1건씩 — 절단이 회차를 통째로 지우지 않는다."""
    pool = [_sized(f"e{ep}-{i}", n=ep, items=1) for ep in (2, 3) for i in range(4)]
    selected = SHARED_RELEVANCE.select(
        pool, boundary_n=3, k=2, similarity_threshold=0.0, recent_window=2,
        item_cap=2, item_count=_count, episode_item_cap=2, similarity_reserve=1,
    )
    assert sorted(d.max_episode_touched for d in selected) == [2, 3]


def test_intra_episode_order_is_relevance_not_the_fold_key_alphabet():
    """같은 회차 안 순위는 앵커 유사도 축 — 슬러그 사전순이 아니다(실측 결함의 선별 축)."""
    pool = [
        _sized("a-first-by-alphabet", n=2, items=1, embedding=[0.0, 1.0]),  # 앵커와 직교
        _sized("z-last-by-alphabet", n=2, items=1, embedding=[1.0, 0.0]),  # 앵커와 동축
        _sized("anchor", n=3, items=1, embedding=[1.0, 0.0]),
    ]
    selected = SHARED_RELEVANCE.select(
        pool, boundary_n=3, k=3, similarity_threshold=0.0, recent_window=2,
        item_cap=2, item_count=_count, episode_item_cap=1, similarity_reserve=1,
    )
    assert [d.delta_id for d in selected] == ["anchor", "z-last-by-alphabet"]


def test_intra_episode_order_falls_back_to_entity_reach_without_embeddings():
    """벡터가 없으면 연결 엔티티 수가 순위를 잇는다 — 사전순은 최후의 동률 파쇄로만 남는다."""
    pool = [
        delta("a-alpha", block=BLOCK_TIMELINE, n=2, fold_key="a", payload={"timeline": [{}]}),
        delta(
            "z-omega",
            block=BLOCK_TIMELINE,
            n=2,
            fold_key="z",
            payload={"timeline": [{}]},
            entity_ids=("e1", "e2"),
        ),
    ]
    selected = SHARED_RELEVANCE.select(
        pool, boundary_n=2, k=2, similarity_threshold=0.0, recent_window=2,
        item_cap=1, item_count=_count, episode_item_cap=1, similarity_reserve=1,
    )
    assert [d.delta_id for d in selected] == ["z-omega"]


def test_episode_axis_absent_keeps_the_previous_selection():
    """회차 축 인자 생략 = 구 거동(가산 확장 — 02·10과 배선 전 경로가 그대로 돈다)."""
    pool = _live_pool()
    without = SHARED_RELEVANCE.select(
        pool, boundary_n=3, k=12, similarity_threshold=0.6, recent_window=2,
        item_cap=12, item_count=_count,
    )
    assert set(_episode_histogram(without)) == {3}  # 종전대로 최신 회차가 예산을 독식한다.
