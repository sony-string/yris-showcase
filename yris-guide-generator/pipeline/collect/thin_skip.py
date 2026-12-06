"""위키 줄거리가 부실한 회차부터 요청 구간 끝까지 건너뛰기 — 수집이 정하는 결정적 규칙.

추출의 기반 입력은 Fandom 영어 줄거리다. 어떤 위키는 회차 문서에 예고문·작품 소개문만 있고(황천의
츠가이·사카모토 데이즈), 어떤 위키는 방영보다 늦게 채워진다(괴수 8호 6화부터 100자 안팎·13화부터 빈
줄거리). 그런 회차를 그대로 추출하면 예고문이 줄거리로 둔갑한 delta가 정상 산출로 남는다.

그래서 요청 구간을 회차 순서대로 보며 **처음 부실한 회차부터 구간 끝까지** 이번 잡에서 뺀다:

  - 부실 = 위키 줄거리에서 일본어(가나·한자·전각 기호·한글)와 「To be added」류 자리표시 줄을 뺀 영어
    글자 수가 1,500자 미만(척도는 `plot_basis.english_chars` — 자막 원천 판정과 같은 정의를 봐야 두 규칙이
    같은 회차를 부실로 본다).
  - 처음 부실한 회차 뒤는 재지 않고 전부 뺀다. 가운데 회차만 빼면 그 뒤 회차의 경계 뷰가 빠진 회차의
    사건 없이 만들어지고, 잡이 기록하는 실효 끝이 뒤 회차로 잡혀 다음 증분이 빠진 회차를 다시 보지 않는다.
  - 이미 추출된 회차(줄거리를 읽는 블록의 활성 delta가 있다)는 재지도 빼지도 않는다 — 부실해도 건너뛰기를
    일으키지 않고, 처음 부실한 회차 **뒤**에 있어도 이번 잡에 남는다(`kept`). 운영 재발주(1~94 반영 잡)가
    이미 만든 회차를 잃으면 안 된다. 그 회차들은 앞선 잡이 이미 이 구멍을 지나 만든 것이라, 남겨도 위의
    「경계 뷰가 빠진 회차 없이 만들어진다」가 새로 생기지 않는다.
  - 줄거리를 못 읽은 회차(소스 오류)는 판정하지 않는다 — 수집 단위가 종전대로 실패를 올린다.

건너뛴 회차는 이번 잡의 실효 범위 밖이다(수집 단위·메타·자산·콜 예산·하류 노드 전부). 다음 잡이 같은
회차를 다시 재므로, 위키가 채워지면 그때 들어온다.
"""

from __future__ import annotations

from collections.abc import Callable, Collection, Sequence
from dataclasses import dataclass

from pipeline.collect.plot_basis import THIN_WIKI_PLOT_CHARS, english_chars

# 건너뛰기 기준(영어 글자 수가 이 값 **미만**이면 부실). 자막 원천 판정과 같은 값·같은 근거다.
THIN_PLOT_SKIP_CHARS = THIN_WIKI_PLOT_CHARS


@dataclass(frozen=True)
class ThinPlotSkip:
    """이번 잡이 건너뛴 회차 — 처음 부실한 회차부터 요청 구간 끝까지에서 이미 추출된 회차를 뺀 것."""

    first: int  # 처음 부실한 회차(건너뛰기 시작)
    ordinals: tuple[int, ...]  # 건너뛴 축 회차 전부(오름차순 — 처음 부실한 회차가 맨 앞)
    first_chars: int  # 처음 부실한 회차의 영어 글자 수(판정 근거)
    # 처음 부실한 회차의 줄거리 본문이 아예 비었나(줄거리 절을 못 찾았거나 절이 비었다 — 수집 상태의
    # 빈-plot과 같은 술어). 짧은 글(예고문)과 갈라 둔다: 헤딩 학습·파싱이 깨져 모든 줄거리가 비어도 이
    # 규칙은 「부실」로 읽어 잡을 멈추지 않으므로, 판정 상세에서 둘을 구별할 수 있어야 한다.
    first_plot_empty: bool
    threshold: int
    # 처음 부실한 회차 뒤인데 이미 추출돼 이번 잡에 남는 회차(오름차순). 건너뛴 회차가 아니다.
    kept: tuple[int, ...] = ()

    @property
    def last(self) -> int:
        """건너뛴 마지막 회차."""
        return self.ordinals[-1]

    def spans(self) -> tuple[tuple[int, int], ...]:
        """건너뛴 회차를 이어진 덩어리로 — 사이에 남은(추출된) 회차가 끼면 덩어리가 끊긴다.

        정수 인접이 아니라 남은 회차로 끊는 이유: 축 번호에 구멍이 있어도 그 사이에 이번 잡이 처리하는
        회차가 없으면 사람이 읽기에 한 덩어리다.
        """
        runs: list[list[int]] = []
        for ordinal in self.ordinals:
            if runs and not any(runs[-1][1] < k < ordinal for k in self.kept):
                runs[-1][1] = ordinal
            else:
                runs.append([ordinal, ordinal])
        return tuple((lo, hi) for lo, hi in runs)

    @property
    def notice(self) -> str:
        """사람이 읽는 안내문 — 잡 메시지 칸과 수집 판정 상세에 같은 문장이 실린다."""
        span = ", ".join(f"{lo}화" if lo == hi else f"{lo}~{hi}화" for lo, hi in self.spans())
        return f"Fandom 내용이 부실해 {span}를 건너뛰었다"

    def as_detail(self) -> dict[str, object]:
        return {
            "from": self.first,
            "to": self.last,
            "count": len(self.ordinals),
            "kept_extracted": list(self.kept),
            "first_english_chars": self.first_chars,
            "first_plot_empty": self.first_plot_empty,
            "threshold_chars": self.threshold,
            "notice": self.notice,
        }


def find_thin_skip(
    candidates: Sequence[int],
    *,
    extracted: Collection[int],
    read: Callable[[int], str | None],
    threshold: int = THIN_PLOT_SKIP_CHARS,
) -> ThinPlotSkip | None:
    """요청 구간 회차(오름차순)에서 처음 부실한 회차를 찾아 그 회차부터 끝까지를 낸다. 없으면 None.

    `read`는 회차 → 위키 줄거리 본문(못 읽으면 None — 판정하지 않고 다음 회차로 간다). 이미 추출된
    회차는 `read`를 부르지도 않는다(재지 않으면 위키 조회도 없다). 처음 부실한 회차 뒤의 추출된 회차는
    건너뛰지 않고 `kept`로 남긴다. 기준이 0 이하면 규칙을 끈다.
    """
    if threshold <= 0:
        return None
    for index, ordinal in enumerate(candidates):
        if ordinal in extracted:
            continue
        prose = read(ordinal)
        if prose is None:
            continue
        chars = english_chars(prose)
        if chars >= threshold:
            continue
        tail = candidates[index:]
        return ThinPlotSkip(
            first=ordinal,
            ordinals=tuple(n for n in tail if n not in extracted),
            first_chars=chars,
            first_plot_empty=not prose.strip(),
            threshold=threshold,
            kept=tuple(n for n in tail if n in extracted),
        )
    return None
