"""필러 목록 2채널 자동 확정 + `canon|filler`·`filler_arc_id` 결정적 스탬프 + 큐 신호 3종.

입력 = Fandom 2채널 → 출력 = `FillerList`(회차별 `canon|filler`·`filler_arc_id`·provenance·큐 신호).
2채널:
  ⓐ **위키 필러類 카테고리**(이름 변형 대응 + **재귀 순회** — 평면 조회는 필러 아크 하위트리 누락,
     원피스 626 오판 사례). 재귀 순회 자체는 어댑터(fandom.py) 몫이고 여기선 그 결과 ordinal 집합을 받는다.
  ⓑ **회차 인포박스 원작-대응 파라미터**(chapters/adapted-from 공백 = 필러 후보).

판정:
  - 두 채널 일치(둘 다 필러 신호) → **자동 확정 filler**(provenance=auto).
  - 불일치·한쪽만 신호·방영중 태깅 지연 의심 → **어드민 큐(비차단)** + 기본 `canon` 선입.
  - 양 채널 무신호 → **'필러 없음' 자동 확정 + 마커**(조용한 무판정 금지).

스탬프는 확정 목록만 읽어 코드로 찍는다 — **캐논성 판정에 LLM·season 이상값을 쓰지 않는다**
(season 이상값 ≠ 필러 탐지기 — Ep780 season=18 정상, 실측 반례). 이 모듈 함수는 season을 인자로
받지 않는다(구조적 배제).
"""

from __future__ import annotations

from collections.abc import Iterable
from dataclasses import dataclass, field

CLASS_CANON = "canon"
CLASS_FILLER = "filler"

PROVENANCE_AUTO = "auto"  # 두 채널 일치 자동 확정
PROVENANCE_MANUAL = "manual"  # 어드민 확정(이 슬라이스는 auto만 산출 — manual은 큐 소화 후 하류)

# 어드민 큐(비차단) 신호 3종.
SIGNAL_MISMATCH = "channel_disagreement"  # ⑴ 두 채널 불일치 / ⑵ 한쪽만 신호(단일 회차 관점 동형)
SIGNAL_AIRING_DELAY = "airing_delay"  # ⑶ 방영 중 신규 회차의 태깅 지연 의심


@dataclass(frozen=True)
class ChannelSignals:
    """2채널 신호 — 각 채널이 필러로 지목한 통산 ordinal 집합.

    `category`는 **재귀 순회 결과**(fandom.py가 하위트리까지 훑은 집합 — 626~628 포함). `infobox`는
    원작-대응 파라미터 공백 회차. 두 집합만으로 판정한다(season 미유입).
    """

    category: frozenset[int]
    infobox: frozenset[int]


@dataclass(frozen=True)
class FillerVerdict:
    """회차별 필러 판정 1행 — `filler_list` 소유 테이블의 판정 표현."""

    ordinal: int
    classification: str  # CLASS_CANON | CLASS_FILLER
    filler_arc_id: str | None
    provenance: str  # PROVENANCE_AUTO | PROVENANCE_MANUAL
    queued: bool  # 어드민 큐(비차단)
    queue_signal: str | None  # SIGNAL_MISMATCH | SIGNAL_AIRING_DELAY


@dataclass(frozen=True)
class FillerList:
    """작품 필러 목록 — 판정 목록 + '필러 없음' 자동 확정 마커."""

    verdicts: tuple[FillerVerdict, ...]
    no_filler: bool = False  # 양 채널 무신호 → '필러 없음' 자동 확정(케이스 16)
    marker: str | None = None  # 무판정 금지 마커(조용한 성공 금지)
    by_ordinal: dict[int, FillerVerdict] = field(default_factory=dict)

    def classification_of(self, ordinal: int) -> str:
        verdict = self.by_ordinal.get(ordinal)
        return verdict.classification if verdict is not None else CLASS_CANON

    def arc_of(self, ordinal: int) -> str | None:
        verdict = self.by_ordinal.get(ordinal)
        return verdict.filler_arc_id if verdict is not None else None


def _arc_id(first: int, last: int) -> str:
    """필러 구간 id — 연속 필러 회차 묶음의 결정적 식별자(구간 시작~끝)."""
    return f"filler-arc-{first}-{last}"


def _assign_arcs(confirmed_filler: list[int]) -> dict[int, str]:
    """확정 filler ordinal을 연속 구간(필러 아크)으로 묶어 arc_id 부여(단발 = 1회차 구간)."""
    arcs: dict[int, str] = {}
    if not confirmed_filler:
        return arcs
    ordered = sorted(confirmed_filler)
    run_start = ordered[0]
    prev = ordered[0]
    run: list[int] = [ordered[0]]
    for ordinal in ordered[1:]:
        if ordinal == prev + 1:
            run.append(ordinal)
        else:
            arc = _arc_id(run_start, prev)
            for n in run:
                arcs[n] = arc
            run_start, run = ordinal, [ordinal]
        prev = ordinal
    arc = _arc_id(run_start, prev)
    for n in run:
        arcs[n] = arc
    return arcs


def build_filler_list(
    all_ordinals: Iterable[int],
    signals: ChannelSignals,
    *,
    airing_ordinals: frozenset[int] = frozenset(),
) -> FillerList:
    """2채널 신호 → 필러 목록. season 미유입(구조적 배제 — 필러 탐지기 ≠ season 이상값).

    `airing_ordinals`는 방영 중 신규 회차(태깅 지연 의심 대상). 카테고리 채널의 재귀 순회는 fandom.py가
    이미 수행해 `signals.category`에 하위트리 ordinal을 담아 온다(케이스 14의 626 포함 전제).
    """
    ordinals = sorted(set(all_ordinals))
    verdicts: list[FillerVerdict] = []
    confirmed_filler = [o for o in ordinals if o in signals.category and o in signals.infobox]
    arcs = _assign_arcs(confirmed_filler)

    for ordinal in ordinals:
        cat = ordinal in signals.category
        inf = ordinal in signals.infobox
        if cat and inf:
            verdicts.append(
                FillerVerdict(
                    ordinal=ordinal,
                    classification=CLASS_FILLER,
                    filler_arc_id=arcs[ordinal],
                    provenance=PROVENANCE_AUTO,
                    queued=False,
                    queue_signal=None,
                )
            )
        elif cat or inf:  # 불일치·한쪽만 신호 → canon 선입 + 큐
            signal = SIGNAL_AIRING_DELAY if ordinal in airing_ordinals else SIGNAL_MISMATCH
            verdicts.append(
                FillerVerdict(
                    ordinal=ordinal,
                    classification=CLASS_CANON,  # 기본 canon 선입(태깅 시 자동 재분류로 흡수)
                    filler_arc_id=None,
                    provenance=PROVENANCE_AUTO,
                    queued=True,
                    queue_signal=signal,
                )
            )
        else:  # 양 채널 무신호(이 회차) → canon
            verdicts.append(
                FillerVerdict(
                    ordinal=ordinal,
                    classification=CLASS_CANON,
                    filler_arc_id=None,
                    provenance=PROVENANCE_AUTO,
                    queued=False,
                    queue_signal=None,
                )
            )

    # 양 채널 전 회차 무신호 → '필러 없음' 자동 확정 + 마커(조용한 무판정 금지, 케이스 16).
    no_filler = not signals.category and not signals.infobox
    marker = "no_filler_confirmed" if no_filler else None

    return FillerList(
        verdicts=tuple(verdicts),
        no_filler=no_filler,
        marker=marker,
        by_ordinal={v.ordinal: v for v in verdicts},
    )


def stamp_axis(entries, filler_list: FillerList):
    """확정 필러 목록만 읽어 축 엔트리에 `canon|filler`·`filler_arc_id`를 결정적으로 스탬프한다.

    캐논성 판정에 LLM·season 이상값 미사용 — 목록의 classification/arc를 그대로 전파(delta가 상속).
    `entries`는 `AxisEntry` 시퀀스, 반환은 스탬프된 새 튜플(불변 유지).
    """
    from dataclasses import replace

    stamped = []
    for entry in entries:
        stamped.append(
            replace(
                entry,
                classification=filler_list.classification_of(entry.ordinal),
                filler_arc_id=filler_list.arc_of(entry.ordinal),
            )
        )
    return tuple(stamped)
