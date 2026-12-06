"""회차 줄거리 원천 판정 — 위키 줄거리가 얇은 회차를 자막 원천으로 돌리는 결정적 규칙.

추출의 기반 입력은 Fandom 영어 줄거리다. 그런데 어떤 위키는 회차 문서에 예고문이나 작품 소개문만 있고
(황천의 츠가이·사카모토 데이즈 — 실측 600~1,000자), 어떤 위키는 방영보다 늦게 채워진다(괴수 8호 6화부터
100자 안팎·13화부터 빈 줄거리). 그런 회차를 지금 규칙(줄거리 계열 절 중 가장 긴 것)으로 추출하면 예고문이
그대로 기반 입력이 되거나 빈 줄거리 비율 게이트에 막힌다.

그래서 **자막 사용이 켜진 작품만** 회차마다 한 번 판정한다:

  - 위키 줄거리에서 일본어(가나·한자·전각 기호)와 「To be added」류 자리표시 줄을 뺀 영어 글자 수가
    1,500자 미만이면 자막 원천, 아니면 위키 원천.
    근거: 예고문·소개문 최대 992자, 실제 줄거리 최소 2,813자(괴수 8호 1화). 운영 6작품 본문은
    3,000~15,000자라 이 규칙이 닿지 않는다.
  - 이미 추출된 회차는 분량과 무관하게 위키 원천이다 — 그 회차의 delta가 위키 줄거리에서 나왔으므로
    원천을 바꾸면 하류(검역 근거·이름 근거)가 delta와 다른 글을 근거로 읽게 된다.
  - 한 번 정하면 고정한다. 재수집이 위키 분량 변화를 보고 판정을 뒤집으면, 이미 자막 줄거리에서 나온
    delta가 위키 원천 회차로 둔갑한다(나중에 위키가 채워지는 경우는 덧붙이기 경로가 따로 맡는다).

판정이 없는 회차는 위키 원천이다(자막 사용이 꺼진 작품 전부 — 동작이 이 규칙 이전과 같다).

강제 자막 원천(`REASON_FORCED_SUBTITLE`): 사람이 회차를 지정해 위키 분량과 무관하게 자막 원천으로 정하는
길이다 — 같은 회차를 위키·자막 두 방식으로 뽑아 비교하는 파일럿(위키 줄거리가 충분한 괴수 8호 1~3화)처럼,
분량 규칙으로는 자막 원천이 될 수 없는 회차가 대상이다. 그래도 자막 사용 작품에서만, 판정이 아직 없고 이미
추출되지 않은 회차에만 건다(고정·추출 원칙은 그대로다). 사유가 따로 남아 분량 판정과 섞이지 않는다.
"""

from __future__ import annotations

import re
from collections.abc import Mapping
from dataclasses import dataclass
from datetime import datetime

PLOT_BASIS_WIKI = "wiki"
PLOT_BASIS_SUBTITLE = "subtitle"
PLOT_BASES = (PLOT_BASIS_WIKI, PLOT_BASIS_SUBTITLE)

# 판정 사유 — 0189·0193 CHECK 어휘와 같은 집합. 원천과 짝이 고정이다(자막 ⇔ 얇은 위키 줄거리·강제 지정).
REASON_THIN_WIKI_PLOT = "thin_wiki_plot"  # 영어 글자 수 < 기준 → 자막 원천
REASON_WIKI_PLOT_SUFFICIENT = "wiki_plot_sufficient"  # 기준 이상 → 위키 원천
REASON_ALREADY_EXTRACTED = "already_extracted"  # 판정 전에 이미 위키 줄거리로 추출됨 → 위키 고정
REASON_FORCED_SUBTITLE = "forced_subtitle"  # 사람이 지정한 회차 → 분량과 무관하게 자막 원천
DECISION_REASONS = (
    REASON_THIN_WIKI_PLOT,
    REASON_WIKI_PLOT_SUFFICIENT,
    REASON_ALREADY_EXTRACTED,
    REASON_FORCED_SUBTITLE,
)
SUBTITLE_REASONS = (REASON_THIN_WIKI_PLOT, REASON_FORCED_SUBTITLE)

# 위키 줄거리 영어 글자 수 기준(이 값 **미만**이 자막 원천). 근거는 모듈 문면.
THIN_WIKI_PLOT_CHARS = 1500

# 자막 원천 회차를 추출이 읽을 원천이 아직 없을 때의 격리 사유. 자막 줄거리 단계가 서기 전에는 모든
# 자막 원천 회차가 여기에 해당한다 — 예고문을 위키 줄거리처럼 추출하면 그게 조용한 반쪽 산출이다.
ISOLATION_SUBTITLE_SYNOPSIS_UNAVAILABLE = "subtitle_synopsis_unavailable"

# 일본어(와 영어가 아닌 동아시아 문자) — 가나·한자·CJK 기호(「」・、。〜)·전각/반각 형태·한글.
# 예고문은 원문 일본어와 영어 번역을 함께 싣는 경우가 많아, 이걸 세면 같은 예고문이 두 배로 잡힌다.
_NON_ENGLISH_CJK = re.compile(
    "["
    "　-〿"  # CJK 기호·구두점
    "぀-ゟ"  # 히라가나
    "゠-ヿ"  # 가타카나
    "ㇰ-ㇿ"  # 가타카나 음성 확장
    "㐀-䶿"  # CJK 확장 A
    "一-鿿"  # CJK 통합 한자
    "가-힯"  # 한글 음절
    "豈-﫿"  # CJK 호환 한자
    "＀-￯"  # 전각·반각 형태(전각 괄호·반각 가나)
    "]+"
)
# 일본어를 걷어 낸 자리만 담고 있던 괄호·따옴표(「Yomi no Tsugai (黄泉のツガイ)」의 「()」). 걷어 낸
# 자리를 표지로 남겨 두고 그 표지만 든 짝을 지운다 — 원래부터 이어 붙은 따옴표 두 개(「"A" "B"」의
# 가운데)를 빈 짝으로 오인하지 않게.
_REMOVED = "\x00"
_EMPTY_PAIR = re.compile(
    r"\(\s*(?:\x00\s*)+\)|\[\s*(?:\x00\s*)+\]|\"\s*(?:\x00\s*)+\"|'\s*(?:\x00\s*)+'"
)
_SPACES = re.compile(r"\s+")

# 자리표시 문구 — 위키가 절만 만들어 두고 채우지 않은 자리. 낱말 경계로 잡는다(「stubborn」은 아님).
_PLACEHOLDER = re.compile(
    r"\b(?:to be (?:added|announced|written)|coming soon|tba|tbd|stub|under construction"
    r"|no (?:summary|synopsis|plot)(?: yet)?|(?:summary|synopsis|plot) (?:needed|wanted|missing)"
    r"|needs? (?:a )?(?:summary|synopsis|plot)|work in progress|expand this section)\b",
    re.IGNORECASE,
)
# 자리표시로 볼 줄의 상한 — 긴 줄은 문구가 섞여 있어도 본문이다(「…the plan to be added later…」).
_PLACEHOLDER_LINE_MAX = 80


def is_placeholder_line(line: str) -> bool:
    """그 줄이 자리표시(「To be added.」·「Coming soon」)인가 — 짧은 줄에 문구가 있을 때만."""
    text = line.strip()
    return bool(text) and len(text) < _PLACEHOLDER_LINE_MAX and _PLACEHOLDER.search(text) is not None


def english_text(prose: str) -> str:
    """위키 줄거리에서 자리표시 줄과 일본어를 뺀 영어 본문(줄 구조 유지, 줄마다 공백 접기).

    예고문 회차에서는 이것이 곧 「예고문 영문부」다 — 자막 줄거리 단계가 공식 개요 참고 입력으로 쓸
    재료이고, 판정의 글자 수도 이 문자열로 잰다(두 쓰임이 같은 정의를 봐야 판정과 입력이 갈리지 않는다).
    """
    kept: list[str] = []
    for line in prose.splitlines():
        if is_placeholder_line(line):
            continue
        text = _NON_ENGLISH_CJK.sub(_REMOVED, line)
        text = _EMPTY_PAIR.sub(" ", text).replace(_REMOVED, " ")
        text = _SPACES.sub(" ", text).strip()
        if text:
            kept.append(text)
    return "\n".join(kept)


def english_chars(prose: str) -> int:
    """판정 척도 — `english_text`의 글자 수(줄 바꿈은 한 글자, 공백 연속은 한 글자)."""
    return len(english_text(prose))


def decide(
    prose: str,
    *,
    already_extracted: bool,
    threshold: int = THIN_WIKI_PLOT_CHARS,
    forced: bool = False,
) -> tuple[str, str, int]:
    """회차 하나의 (원천, 사유, 영어 글자 수). 결정적 — 같은 입력이면 같은 판정.

    `forced`는 사람이 자막 원천으로 지정한 회차다 — 이미 추출된 회차는 지정해도 위키 원천이다.
    """
    chars = english_chars(prose)
    if already_extracted:
        return PLOT_BASIS_WIKI, REASON_ALREADY_EXTRACTED, chars
    if forced:
        return PLOT_BASIS_SUBTITLE, REASON_FORCED_SUBTITLE, chars
    if chars < threshold:
        return PLOT_BASIS_SUBTITLE, REASON_THIN_WIKI_PLOT, chars
    return PLOT_BASIS_WIKI, REASON_WIKI_PLOT_SUFFICIENT, chars


@dataclass(frozen=True)
class PlotBasisDecision:
    """회차 줄거리 원천 판정 1건 — `episode_plot_basis` 행(collect 소유, 0189).

    판정 당시의 재료(영어 글자 수·기준·위키 리비전)와 스탬프(판정 잡·시각)를 함께 남긴다. 기준을
    나중에 바꿔도 이미 정한 회차가 왜 그렇게 정해졌는지 행만 보고 알 수 있어야 한다.
    """

    anime_id: int
    episode_ordinal: int
    basis: str
    reason: str
    wiki_english_chars: int
    threshold_chars: int
    source_revision: str = ""
    decided_job_id: str | None = None
    decided_at: datetime | None = None  # 저장소가 찍는다(PG = 서버 now)

    def __post_init__(self) -> None:
        if self.basis not in PLOT_BASES:
            raise ValueError(f"줄거리 원천 어휘 밖: {self.basis!r}")
        if self.reason not in DECISION_REASONS:
            raise ValueError(f"판정 사유 어휘 밖: {self.reason!r}")
        if (self.basis == PLOT_BASIS_SUBTITLE) != (self.reason in SUBTITLE_REASONS):
            raise ValueError(f"원천·사유 짝 위반: {self.basis}/{self.reason}")
        if self.wiki_english_chars < 0 or self.threshold_chars < 0:
            raise ValueError("글자 수·기준은 0 이상이다")


def subtitle_ordinals(bases: Mapping[int, str]) -> frozenset[int]:
    """판정 지도(회차 → 원천)에서 자막 원천 회차만."""
    return frozenset(ordinal for ordinal, basis in bases.items() if basis == PLOT_BASIS_SUBTITLE)


class PlotBasisSourceGate:
    """추출 원천 관문 — 회차를 추출할 원천이 없으면 그 사유를 돌려준다(추출 노드가 격리한다).

    자막 원천 회차는 자막 줄거리 단계가 만든 서술을 읽어야 하는데 그 단계가 아직 없다. 관문 없이
    두면 추출은 수집이 남긴 위키 글(예고문·소개문)을 줄거리로 읽어 그럴듯한 delta를 만들고, 그 회차는
    정상 산출로 남는다. 위키 원천 회차(판정 없음 포함)는 지금과 같다 — 사유 없음.
    """

    def __init__(self, store) -> None:
        self._store = store

    def unavailable_reason(self, anime_id: int, episode_ordinal: int) -> str | None:
        decision = self._store.get_plot_basis(anime_id, episode_ordinal)
        if decision is not None and decision.basis == PLOT_BASIS_SUBTITLE:
            return ISOLATION_SUBTITLE_SYNOPSIS_UNAVAILABLE
        return None
