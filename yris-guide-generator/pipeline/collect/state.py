"""수집 상태 영속 + 재수집 워크리스트 + 빈-plot 임계.

회차별 수집 성공/실패/빈-plot을 DB에 기록하고 재수집 워크리스트를 결정적으로 산출한다(조용한 성공 금지).
빈-plot
비율이 임계를 **초과**하면 런 실패(프로파일 오학습 의심 경보 — 값은 운영 튜닝 🔴, settings.py).

멱등·재수집은 `store.write_source_chunk`의 content-addressed 쓰기가 담보한다 — 이
모듈은 상태
전이·워크리스트·빈-plot 판정만.
"""

from __future__ import annotations

from collections.abc import Collection
from dataclasses import dataclass

from pipeline.collect.store import (
    CollectionStatus,
    EpisodeCollectionState,
    InMemoryCollectStore,
)


def record_collection(
    store: InMemoryCollectStore,
    *,
    anime_id: int,
    ordinal: int,
    status: CollectionStatus,
    source_revision: str | None = None,
) -> None:
    """회차별 수집 상태를 영속한다(pending→collecting→success|failed|empty_plot)."""
    store.set_state(
        EpisodeCollectionState(
            anime_id=anime_id,
            episode_ordinal=ordinal,
            status=status,
            source_revision=source_revision,
        )
    )


def recollection_worklist(store: InMemoryCollectStore, anime_id: int) -> list[int]:
    """재수집 워크리스트(결정적) — `failed`·`empty_plot` 회차의 ordinal 오름차순.

    다음 수집·재수집 잡에서 재시도 대상(상태 전이). `success`는 멱등 스킵이 이중 작업을 막는다.
    """
    return sorted(
        state.episode_ordinal
        for state in store.get_states(anime_id)
        if state.status in (CollectionStatus.FAILED, CollectionStatus.EMPTY_PLOT)
    )


@dataclass(frozen=True)
class EmptyPlotVerdict:
    """빈-plot 비율 판정 — 임계 초과 시 런 실패(프로파일 오학습 의심 경보)."""

    total: int
    empty: int
    threshold: float
    exceeded: bool

    @property
    def ratio(self) -> float:
        return self.empty / self.total if self.total > 0 else 0.0


def empty_plot_verdict(
    store: InMemoryCollectStore,
    anime_id: int,
    *,
    threshold: float,
    excluded: Collection[int] = frozenset(),
) -> EmptyPlotVerdict:
    """빈-plot 비율 판정 — `empty_plot` 상태 회차 비율이 임계를 **초과**하면 런 실패(케이스 19).

    모수 = 수집 상태가 기록된 전 회차(성공+실패+빈-plot) 중 `excluded` 밖. 임계 값은 주입(운영 튜닝 🔴 —
    settings.py).

    `excluded`는 이번 잡이 판정 재료로 삼지 않는 회차다 — 위키 줄거리가 부실해 건너뛴 회차, 이번 잡
    범위 밖에서 앞선 잡이 남긴 상태, 그리고 **자막 원천 회차**. 이 게이트는 이번 잡이 위키 줄거리를
    추출 입력으로 읽는 회차가 비어 있는지를 본다(프로파일 오학습 의심). 앞선 잡의 상태를 누적해 세면 방영보다
    늦게 채워지는 위키(괴수 8호 13화부터 빈 줄거리)를 한 번 수집한 작품은 그 뒤 1~5화만 발주해도 막히고,
    자막 원천 회차의 위키 줄거리는 원래 비어 있거나 예고문뿐이라는 판정을 받은 회차라 세면 정상 판정을 받고도
    막힌다. 분자·분모에서 함께 뺀다(분자에서만 빼면 비율이 거꾸로 희석된다).
    """
    states = [s for s in store.get_states(anime_id) if s.episode_ordinal not in excluded]
    total = len(states)
    empty = sum(1 for s in states if s.status == CollectionStatus.EMPTY_PLOT)
    ratio = empty / total if total > 0 else 0.0
    return EmptyPlotVerdict(total=total, empty=empty, threshold=threshold, exceeded=ratio > threshold)
