"""살균 — 명시적 미래 회차 참조 문장의 결정적 드롭(LLM 판단 없음).

입력 = `(plot_prose, ordinal_M, axis_map)` → 출력 = `SanitizeResult(sentences, dropped)`. 절차:
  **문장 토크나이즈**(줄번호 앵커 부여) → 회차 참조 **광역 탐지** → 3튜플 환산 → **사전식 비교**
  (> M 드롭, 환산 불가·모호 보수 드롭) → 앵커 보존 + 드롭 마커. 결정적, LLM 없음.

**안전 원칙(방어 재정립)**: "문장에 시즌/회차 문맥(숫자·단어형·전치·후치 불문)이 있으면 반드시
3튜플 환산을 시도하고, **환산 불가·모호 = 보수 드롭**". 미탐 = KEEP이 아니라 **회차 참조 후보를 넓게
탐지, 불확실 = 드롭**이 기본 방향이다. 시즌 토큰이 붙은 회차 참조가 (시즌, 시즌내화)로 환산되지 않고
숫자만 절대 통산으로 비교되면 미래 참조가 통과하는 PoC 버그(리뷰 confirmed)가 재발한다.

탐지 범위:
  - 시즌+회차(어순 양방향·표기 변형): `S3E2` · `Season 3, Episode 2` · `Season Three Episode 2` ·
    `Episode 2 of Season 3` · `3x02`(SxEE 팬 표기). (시즌, 시즌내화) → axis_map 환산.
  - 시즌 토큰 없는 회차(방영 번호 = 통산): `Episode N` · `Ep. N` · `Eps N` · 복수/범위
    `Episodes 40 and 41` · `episodes 45 to 48` · `Episode 40-45`(**범위는 최댓값 기준 비교**).
  - 시즌-상대 모호(`in the next season`) → 구체 회차 없음 → 환산 불가 보수 드롭.

**forward-vocab 어휘 목록은 이 층에서 쓰지 않는다**(과차단 회피 — 은근한 복선 검역은 gate①=
소관). 드롭은 **문장 단위**(문단·섹션 광역 드롭 금지 — 실제 위키 문단은 한 물리 줄에 여러
문장이 있으므로 결정적 문장 토크나이저로 분할한다, 앵커는 원 줄번호 보존).
"""

from __future__ import annotations

import re
from collections.abc import Mapping
from dataclasses import dataclass

# 드롭 사유(관측 마커 — 조용한 드롭 금지, 수집 상태에 남긴다).
DROP_FUTURE_REF = "future_ref"  # 통산 환산 > M(명시적 미래 회차 참조)
DROP_UNCONVERTIBLE = "unconvertible"  # 시즌 모호·환산 불가 → ≤M 증명 불가 보수 드롭

# 단어형 시즌 숫자(one~twenty). 서술형 시즌 참조(Season Three)의 환산 근거.
_WORD_NUM: dict[str, int] = {
    "one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6, "seven": 7,
    "eight": 8, "nine": 9, "ten": 10, "eleven": 11, "twelve": 12, "thirteen": 13,
    "fourteen": 14, "fifteen": 15, "sixteen": 16, "seventeen": 17, "eighteen": 18,
    "nineteen": 19, "twenty": 20,
}
# 정규식 alternation은 긴 단어 우선(seventeen이 seven보다 먼저 매치되도록).
_NUM = r"(?:\d+|" + "|".join(sorted(_WORD_NUM, key=len, reverse=True)) + r")"

# 시즌+회차(어순 양방향·표기 변형) — (시즌, 시즌내화) 3튜플 환산 대상.
#   시즌-먼저: `S3E2` · `Season 3, Episode 2` · `Season Three Episode 2` · `S3 Ep. 2`
_S_THEN_E = re.compile(rf"\bS(?:eason)?\s*({_NUM})\s*[,·]?\s*(?:Episode|Ep\.?|E)\s*(\d+)\b", re.IGNORECASE)
#   회차-먼저: `Episode 2 of Season 3` · `Episode 2 of Season Three`
_E_THEN_S = re.compile(rf"\bEp(?:isode|\.)?\s*(\d+)\s+of\s+S(?:eason)?\s*({_NUM})\b", re.IGNORECASE)
#   SxEE 팬 표기: `3x02`(시즌 1~2자리 · 회차 2자리 zero-pad — 해상도 1920x1080류 오탐 회피)
_SxEE = re.compile(r"\b(\d{1,2})x(\d{2})\b")

# 시즌 토큰 없는 회차(방영 번호 = 통산) — 복수·범위·축약 포함. group(1) = 번호(들) 표현.
_BARE_EP = re.compile(
    r"\bEp(?:isodes|isode|s|\.)?\s*(\d+(?:\s*(?:-|–|—|to|through|and|,|&)\s*\d+)*)\b", re.IGNORECASE
)

# 시즌-상대·모호 미래 표기(구체 회차 없음) → 환산 불가 보수 드롭.
_SEASON_RELATIVE = re.compile(
    r"\b(?:in|during|by|later)?\s*(?:the\s+)?(?:next|following|upcoming|a\s+(?:future|later))\s+"
    r"(?:season|episode|arc|cour)s?\b",
    re.IGNORECASE,
)

# 문장 경계 판정에서 보호할 약어(뒤 마침표를 문장 끝으로 오인 금지).
_ABBREV = frozenset(
    {"ep", "eps", "vol", "no", "mr", "mrs", "ms", "dr", "st", "vs", "etc", "e.g",
     "i.e", "jr", "sr", "gen", "capt", "sgt", "lt", "col", "prof", "fig", "al", "op", "ed"}
)


@dataclass(frozen=True)
class Sentence:
    """살아남은 문장 — 줄번호 앵커 보존(인용 앵커). 한 줄에 여러 문장이면 앵커 공유."""

    line: int
    text: str


@dataclass(frozen=True)
class DroppedSentence:
    """드롭된 문장의 마커 — 진단(원문 아님·사유+참조 토큰만, 조용한 드롭 금지)."""

    line: int
    reason: str  # DROP_FUTURE_REF | DROP_UNCONVERTIBLE
    ref: str  # 탐지된 참조 토큰(예: 'S3E2', 'Episodes 40 and 41', 'the next season')


@dataclass(frozen=True)
class SanitizeResult:
    """살균 산출 — 살아남은 문장(앵커 보존) + 드롭 마커."""

    sentences: tuple[Sentence, ...]
    dropped: tuple[DroppedSentence, ...]

    @property
    def text(self) -> str:
        """살균된 청크 본문 — **문장당 한 줄**(앵커 순서 유지).

        추출의 라인 인용 축이 이 줄 구조다(`lines` = 개행 분할 → 프롬프트 줄 번호 = 문장 번호).
        공백 결합으로 한 줄로 뭉치면 라인 앵커가 1로 붕괴한다 — 짧은 요약 입력에선 line=1 인용이
        자명해 잠복하다가, 줄거리 전문(1화 실측 8,710자·문장 70개)에서 모델이 문장 단위 라인을
        상정해 범위 밖 라인을 인용 → 그라운딩 전멸(barren 9/10 블록·격리율 차단)로 터졌다.
        """
        return "\n".join(s.text for s in self.sentences)

    @property
    def anchors(self) -> tuple[int, ...]:
        return tuple(s.line for s in self.sentences)


def _preceding_is_abbrev(line: str, dot_index: int) -> bool:
    """마침표 앞 토큰이 약어/이니셜인지 — 문장 경계 오판 방지(Ep. · e.g. · A. 등)."""
    j = dot_index - 1
    while j >= 0 and (line[j].isalnum() or line[j] == "."):
        j -= 1
    word = line[j + 1 : dot_index].lower()
    if word in _ABBREV:
        return True
    return len(word) == 1 and word.isalpha()  # 단일 이니셜(A. B.)


def _tokenize(line: str) -> list[str]:
    """결정적 규칙 기반 문장 토크나이저 — `[.!?]` + 공백 + 대문자/따옴표/숫자를 경계로, 약어는 보호.

    문단 광역 드롭 방지: 한 물리 줄에 여러 문장이 있으면 문장 단위로 나눠 미래 참조 1건이
    문단 전체를 드롭하지 않게 한다. 보수적 — 약어·이니셜의 마침표는 경계로 치지 않는다.
    """
    sentences: list[str] = []
    start = 0
    i = 0
    n = len(line)
    while i < n:
        if line[i] in ".!?":
            j = i + 1
            while j < n and line[j] in "\"')]":  # 닫는 따옴표/괄호 흡수
                j += 1
            k = j
            while k < n and line[k] in " \t":  # 공백 스킵
                k += 1
            boundary = j < n and line[j] in " \t" and k < n and (
                line[k].isupper() or line[k].isdigit() or line[k] in "\"'("
            )
            if boundary and not (line[i] == "." and _preceding_is_abbrev(line, i)):
                piece = line[start:j].strip()
                if piece:
                    sentences.append(piece)
                start = k
                i = k
                continue
        i += 1
    tail = line[start:].strip()
    if tail:
        sentences.append(tail)
    return sentences


def _split_sentences(prose: str) -> list[Sentence]:
    """줄번호 앵커 + 문장 토크나이즈. 각 물리 줄을 문장으로 나누되 앵커는 원 줄번호(모델 사전지식 근거
    금지)."""
    result: list[Sentence] = []
    for line_no, raw in enumerate(prose.splitlines(), start=1):
        line = raw.strip()
        if not line:
            continue
        for sent in _tokenize(line):
            result.append(Sentence(line=line_no, text=sent))
    return result


def _to_int(token: str) -> int:
    token = token.strip().lower()
    return int(token) if token.isdigit() else _WORD_NUM[token]


def _classify(
    sentence: Sentence, ordinal_m: int, axis_map: Mapping[tuple[int, int], int]
) -> DroppedSentence | None:
    """문장 1개 판정 — 드롭이면 `DroppedSentence`, 유지면 None(안전 방향: 불확실 = 드롭).

    순서: 시즌-상대 모호(보수 드롭) → 시즌+회차 3튜플 환산(어순·표기 변형) → 시즌 토큰 없는 회차(통산).
    하나라도 미래(>M)·환산 불가면 드롭(문장 단위).
    """
    text = sentence.text

    # 1) 시즌-상대 모호 표기(구체 회차 없음) → 환산 불가 보수 드롭.
    relative = _SEASON_RELATIVE.search(text)
    if relative is not None:
        return DroppedSentence(sentence.line, DROP_UNCONVERTIBLE, relative.group(0).strip())

    # 2) 시즌+회차(어순 양방향·표기 변형) — (시즌, 시즌내화) 3튜플 환산 후 사전식 비교(방어).
    season_qualified_spans: list[tuple[int, int]] = []
    for pattern, season_grp, ep_grp in (
        (_S_THEN_E, 1, 2),  # Season M ... Episode N
        (_E_THEN_S, 2, 1),  # Episode N of Season M
        (_SxEE, 1, 2),  # MxNN
    ):
        for match in pattern.finditer(text):
            season_qualified_spans.append(match.span())
            season, in_season = _to_int(match.group(season_grp)), int(match.group(ep_grp))
            ordinal = axis_map.get((season, in_season))
            if ordinal is None:  # 시즌·화 조합이 축에 없음 → 환산 불가 보수 드롭(≤M 증명 불가)
                return DroppedSentence(sentence.line, DROP_UNCONVERTIBLE, match.group(0))
            if ordinal > ordinal_m:
                return DroppedSentence(sentence.line, DROP_FUTURE_REF, match.group(0))

    # 3) 시즌 토큰 없는 회차(방영 번호 = 통산). 복수/범위는 **최댓값** 기준. 시즌 참조에 소비된 부분은 제외.
    for match in _BARE_EP.finditer(text):
        if any(start <= match.start() < end for start, end in season_qualified_spans):
            continue
        numbers = [int(x) for x in re.findall(r"\d+", match.group(1))]
        if numbers and max(numbers) > ordinal_m:  # 범위 최댓값 > M → 미래 포함 → 드롭
            return DroppedSentence(sentence.line, DROP_FUTURE_REF, match.group(0))

    return None


def sanitize(prose: str, ordinal_m: int, axis_map: Mapping[tuple[int, int], int]) -> SanitizeResult:
    """회차 M의 줄거리 산문을 살균한다. 결정적 — LLM 없음, 문장 단위 드롭.

    ≤ M(과거·현재 회상)은 유지, 통산 > M(명시적 미래 참조)·환산 불가는 드롭. 앵커 보존 + 드롭 마커.
    """
    kept: list[Sentence] = []
    dropped: list[DroppedSentence] = []
    for sentence in _split_sentences(prose):
        marker = _classify(sentence, ordinal_m, axis_map)
        if marker is None:
            kept.append(sentence)
        else:
            dropped.append(marker)
    return SanitizeResult(sentences=tuple(kept), dropped=tuple(dropped))
