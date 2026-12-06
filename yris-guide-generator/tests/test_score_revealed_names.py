"""③′ score 미래 증거 — 이미 공개된 이름을 다시 부른 것뿐인 이름 공개 사실은 선별에서 빠진다.

대상: `pipeline.subtitle.score`(`_shared_future_evidence`·`_repeats_revealed_name`). 2화에 이미 불린
전체 이름이 7화 이름 공개 사실로 다시 실려, 심판이 「이 이름은 미래 증거에만 있다」며 4화 delta에 검역
플래그를 세운 사례의 재현과, 같은 표면이라도 새 정보를 실은 사실은 남는다는 반증, 상한 경로에서 빼기가
표집을 옮기지 않는다는 단정. 실 LLM 0.
"""

from __future__ import annotations

from llm.prompts_subtitle import SubtitlePromptStore
from orchestration.job import EpisodeRange
from pipeline.subtitle.score import ScoreNode
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.builders import config_snapshot, make_spec
from tests.support.subtitle_support import (
    FakeDeltaPort,
    FakeEpisodeAxis,
    FakeLlm,
    delta_ref,
    run_node_units,
    score_response,
    seed_subtitle_fact,
    subtitle_config,
)

_PROMPTS = SubtitlePromptStore()
_ANIME = 42
_NAME = "name_reveal"


def _node(store, delta_port, llm=None, *, cap=40):
    return ScoreNode(
        store=store,
        delta_port=delta_port,
        axis=FakeEpisodeAxis(aired=list(range(1, 9))),
        llm=llm or FakeLlm([score_response(confidence=0.9)]),
        prompts=_PROMPTS,
        subtitle_config=subtitle_config(
            derive_retry_k=0, buffer_k=0, score_future_evidence_cap=cap
        ),
    )


def _seed_full_name_reveal_at_two(store) -> None:
    """2화 — 전체 이름이 모델 사실(반각 가운뎃점 표기)로, 이름 일부가 대사 스캔으로 공개된다."""
    seed_subtitle_fact(
        store, _ANIME, 2, "루 샤오탕이라는 이름이 불렸다.",
        fact_type=_NAME, name_surface="ﾙｰ･ｼｬｵﾀﾝ", line_anchors=(3,),
    )
    seed_subtitle_fact(
        store, _ANIME, 2, "자막이 「シャオタン」 표기로 이름을 부른다",
        fact_type=_NAME, name_surface="シャオタン", line_anchors=(4,), evidence="scan_mention",
    )


def _seed_episode_seven(store) -> None:
    """7화 — 같은 이름을 다시 부른 사실 둘(모델·스캔) + 사건 + 사망."""
    seed_subtitle_fact(
        store, _ANIME, 7, "루샤오탕이라는 이름이 밝혀졌다.",
        fact_type=_NAME, name_surface="ﾙｰｼｬｵﾀﾝ", line_anchors=(5,),
    )
    seed_subtitle_fact(
        store, _ANIME, 7, "자막이 「シャオタン」 표기로 이름을 부른다",
        fact_type=_NAME, name_surface="シャオタン", line_anchors=(6,), evidence="scan_mention",
    )
    seed_subtitle_fact(store, _ANIME, 7, "루가 오비구로를 쓰러뜨린다", line_anchors=(7,))
    seed_subtitle_fact(store, _ANIME, 7, "오비구로가 죽는다", fact_type="death", line_anchors=(8,))


def _contents(node, episode):
    selected, _truncated, _exempt = node._shared_future_evidence(_ANIME, episode)
    return [f.content for f in selected]


def test_a_future_name_fact_repeating_an_already_revealed_name_is_left_out() -> None:
    """사례 재현 — 2화에 공개된 이름의 7화 재호출(모델·스캔)은 빠지고 사건·사망은 남는다.

    반각·전각 표기와 가운뎃점 유무는 매처 좌표로 같은 이름이다(「ﾙｰ･ｼｬｵﾀﾝ」≡「ﾙｰｼｬｵﾀﾝ」).
    """
    store = InMemorySubtitleStore()
    _seed_full_name_reveal_at_two(store)
    _seed_episode_seven(store)
    llm = FakeLlm([score_response(confidence=0.9)])
    node = _node(store, FakeDeltaPort([delta_ref("d4", _ANIME, 4, content="취한 루가 싸운다")]), llm)

    assert _contents(node, 4) == ["루가 오비구로를 쓰러뜨린다", "오비구로가 죽는다"]
    run_node_units(node, make_spec(episode_range=EpisodeRange(4, 4)), config_snapshot())
    user = llm.calls[0][2]
    assert "루샤오탕이라는 이름이 밝혀졌다" not in user  # 심판 앞에 실리지 않는다
    assert "「シャオタン」" not in user
    assert "[증거 1] [자막 미래 회차7] 루가 오비구로를 쓰러뜨린다" in user


def test_a_same_surface_fact_carrying_new_information_stays_in_the_evidence() -> None:
    """반증 — 같은 표면이라도 정체 연결·본명·다른 이름을 실은 서술은 새 정보라 남는다."""
    store = InMemorySubtitleStore()
    _seed_full_name_reveal_at_two(store)
    kept = [
        "가면의 사내가 루샤오탕으로 밝혀진다.",
        "루샤오탕의 본명이 밝혀졌다.",
        "오비구로와 루샤오탕이라는 이름이 불렸다.",
        "보일이 루샤오탕의 이름을 부른다.",
    ]
    for line, content in enumerate(kept, start=10):
        seed_subtitle_fact(
            store, _ANIME, 7, content, fact_type=_NAME, name_surface="ﾙｰｼｬｵﾀﾝ", line_anchors=(line,)
        )
    node = _node(store, FakeDeltaPort([delta_ref("d4", _ANIME, 4)]))

    assert sorted(_contents(node, 4)) == sorted(kept)


def test_only_names_revealed_by_the_scored_episode_count_as_already_revealed() -> None:
    """공개 기준은 이번 회차 이하다 — 첫 공개가 미래면 남고, 예고 구간 공개는 다음 화로 센다.

    다른 스크립트 표기(「Lu Shaotang」↔「ﾙｰｼｬｵﾀﾝ」)는 잇지 않는다 — 못 이으면 남기는 쪽이다.
    """
    store = InMemorySubtitleStore()
    seed_subtitle_fact(
        store, _ANIME, 4, "보일이라는 이름이 불린다.",
        fact_type=_NAME, name_surface="ボイル", line_anchors=(90,), is_preview=True,
    )
    seed_subtitle_fact(
        store, _ANIME, 2, "Lu Shaotang이라는 이름이 불렸다.",
        fact_type=_NAME, name_surface="Lu Shaotang", line_anchors=(3,),
    )
    seed_subtitle_fact(
        store, _ANIME, 6, "나구모라는 이름이 불린다.",
        fact_type=_NAME, name_surface="南雲", line_anchors=(2,),
    )
    for line, (content, surface) in enumerate(
        [
            ("보일이라는 이름이 불렸다.", "ボイル"),
            ("루샤오탕이라는 이름이 밝혀졌다.", "ﾙｰｼｬｵﾀﾝ"),
            ("나구모라는 이름이 불렸다.", "南雲"),
        ],
        start=1,
    ):
        seed_subtitle_fact(
            store, _ANIME, 7, content, fact_type=_NAME, name_surface=surface, line_anchors=(line,)
        )
    node = _node(store, FakeDeltaPort([delta_ref("d4", _ANIME, 4)]))

    at_four = _contents(node, 4)
    assert "보일이라는 이름이 불렸다." in at_four  # 4화 예고 공개 = 5화 공개
    assert "루샤오탕이라는 이름이 밝혀졌다." in at_four  # 라틴 표기 공개와 잇지 않는다
    assert "나구모라는 이름이 불렸다." in at_four  # 첫 공개(6화)가 미래
    at_six = _contents(node, 6)
    assert "보일이라는 이름이 불렸다." not in at_six
    assert "나구모라는 이름이 불렸다." not in at_six


class _RevealLookupFails(InMemorySubtitleStore):
    """작품 전 회차 조회(공개 회차 계산)만 실패하는 스토어 — 회차 이후 조회는 정상."""

    def __init__(self) -> None:
        super().__init__()
        self.failing = True

    def facts_after(self, anime_id, after_ordinal):
        if self.failing and after_ordinal < 0:
            raise RuntimeError("조회 실패")
        return super().facts_after(anime_id, after_ordinal)


def test_a_failed_reveal_lookup_keeps_the_full_evidence_and_is_not_cached() -> None:
    """공개 회차를 못 읽으면 빼지 않는다(종전 뭉치 — 과차단 방향) — 열화 산출은 캐시하지 않는다."""
    store = _RevealLookupFails()
    _seed_full_name_reveal_at_two(store)
    _seed_episode_seven(store)
    node = _node(store, FakeDeltaPort([delta_ref("d4", _ANIME, 4)]))

    assert len(_contents(node, 4)) == 4  # 이름 재호출 둘까지 그대로
    store.failing = False
    assert len(_contents(node, 4)) == 2  # 회복 뒤 다시 계산된다(열화가 잡 끝까지 고정되지 않음)


def test_a_wiki_episode_uses_only_subtitle_reveals() -> None:
    """위키 원천 회차도 같은 경로다 — 이번 회차 이하에 자막 공개가 없으면 아무것도 빠지지 않는다.

    공개 근거는 자막 사실뿐이다(위키 산문의 이름 등장은 보지 않는다). 위키 회차라도 앞선 자막
    회차가 그 이름을 공개했으면 빠진다 — delta의 원천이 규칙을 바꾸지 않는다.
    """
    store = InMemorySubtitleStore()  # 1~4화는 자막 사실 없음(위키 원천 회차)
    _seed_episode_seven(store)
    node = _node(store, FakeDeltaPort([delta_ref("w4", _ANIME, 4, provenance="extracted")]))
    assert len(_contents(node, 4)) == 4

    _seed_full_name_reveal_at_two(store)
    renode = _node(store, FakeDeltaPort([delta_ref("w4", _ANIME, 4, provenance="extracted")]))
    assert len(_contents(renode, 4)) == 2


def _seed_capped_pool(store) -> None:
    """2화에 공개된 「坂本」을 3·5·7화가 다시 부르고(서술이 달라 접히지 않는다), 3~8화마다 사건 하나.

    풀 9건(이름 재호출 3 + 사건 6)이 상한 5를 넘는다.
    """
    seed_subtitle_fact(
        store, _ANIME, 2, "사카모토라는 이름이 불렸다.",
        fact_type=_NAME, name_surface="坂本", line_anchors=(1,),
    )
    for episode, verb in ((3, "불렸다"), (5, "밝혀졌다"), (7, "불린다")):
        seed_subtitle_fact(
            store, _ANIME, episode, f"사카모토라는 이름이 {verb}.",
            fact_type=_NAME, name_surface="坂本", line_anchors=(1,),
        )
    for episode in range(3, 9):
        seed_subtitle_fact(store, _ANIME, episode, f"{episode}화 사건", line_anchors=(2,))


def test_the_capped_selection_samples_the_full_pool_before_dropping_repeated_names() -> None:
    """상한 경로는 빼기 없는 풀에서 같은 규칙으로 표집한 뒤 그 결과에서만 뺀다 — 표집 위치가 안 밀린다.

    빼기를 표집 앞에 두면 풀이 사건 6건으로 줄어 균등 표집이 5·7화 사건으로 옮겨 가고, 빼기 없는
    표집이 고르던 6화 사건(결정적 증거 자리)이 선별 밖으로 나간다. 표집이 고른 이름 재호출 칸은 다시
    채우지 않는다 — 다른 사실의 선별 집합이 빼기 없는 선별과 같고 일련번호만 당겨진다.
    """
    store = InMemorySubtitleStore()
    _seed_capped_pool(store)
    node = _node(store, FakeDeltaPort([delta_ref("d2", _ANIME, 2)]), cap=5)

    selected, truncated, exempt = node._shared_future_evidence(_ANIME, 2)
    assert [f.content for f in selected] == ["3화 사건", "4화 사건", "6화 사건", "8화 사건"]
    assert truncated == 2  # 상한이 잘라낸 사건(5·7화) — 뺀 이름 재호출 3건은 절단이 아니다
    assert exempt == frozenset({1, 2, 3, 4})  # 면제 번호도 당겨진 일련번호를 따른다

    # 공개 회차를 못 읽은 노드는 빼지 않는다 = 빼기 없는 선별. 거기서 이름 재호출만 걷으면 같은 집합이다.
    unfiltered = _RevealLookupFails()
    _seed_capped_pool(unfiltered)
    base, base_truncated, _exempt = _node(
        unfiltered, FakeDeltaPort([delta_ref("d2", _ANIME, 2)]), cap=5
    )._shared_future_evidence(_ANIME, 2)
    assert len(base) == 5 and base_truncated == 4
    assert [f for f in base if f.fact_type != _NAME] == list(selected)
