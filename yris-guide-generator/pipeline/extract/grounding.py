"""그라운딩 결정적 후처리 — 라인 인용 실재 검증·근거 없는 delta 격리(task 2).

structured output이 못 잡는 **의미 검증**을 결정적 코드가 담당한다:
  - **라인 인용 실재**: 각 인용의 `quote`가 실제로 그 `line`의 입력 내용에 있는가 —
    입력 밖 라인·부재/불일치 인용은 근거 없는 생성(모델 사전지식) 신호다.
  - **근거 없는 delta 격리**: 유효 인용이 하나도 없는 delta는 격리(드롭)한다(근거 없으면 비운다).
  - **출력 언어 고정**: payload 프로즈에 한글이 섞이면 격리한다 — 추출 언어는 입력 줄거리
    언어(영어)이고 한국어 표기는 물질화 localize 소관이다. 드리프트를 그냥 실으면 en 뷰에
    한국어가 섞이고(실측) 시즌 요약이 그 오염을 승계한다. 실패 방향은 품질(태워 없애지 않고 격리).
  - **이름·주제어 어휘 실재**: 모델이 짓는 슬롯(delta `name`·주제어 필드)의 고유명 토큰이 입력
    줄거리·이 작품이 지금까지 본 원문·레지스트리 어느 곳에도 없으면 사전지식 유입이다. 인용
    검사는 사실 본문만 보고 이름 슬롯은 안 봐서, 위키가 「the Walls」라고만 쓴 자리에 모델이
    보드 대상을 「The Walls of Paradis」로 지었고(3기 후반에야 나오는 지명) 그 이름이 주제 키·
    글로서리·번역까지 탔다(실측). 호출자가 어휘를 주면 검사하고, 안 주면 종전대로 건너뛴다.

⚠️ **원문 비저장**: 검증은 전이 상태(numbered_input·quote)로만 하고, 영속되는 건 라인 번호
(`LineCitation`)뿐이다 — quote는 검증 후 버려진다. **판정은 결정적**(LLM 무관여) — 이 후처리가
그라운딩(모델 사전지식 근거 금지) 감사 근거의 코드 강제다.
"""

from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from lexicon import is_common_word

from pipeline.extract.delta import LineCitation, RawCitation

if TYPE_CHECKING:
    from collections.abc import Sequence

    from pipeline.extract.schema import RawDelta, RawExtraction
    from pipeline.extract.vocab import Block

_WS = re.compile(r"\s+")
# 이름 슬롯 어휘 검사의 토큰 — 라틴 문자 연쇄(소유격 어미는 뗀다). 숫자·기호는 이름 근거가 아니다.
_NAME_TOKEN = re.compile(r"[A-Za-z]+(?:'[A-Za-z]+)?")
# 이름 안의 기능어 — 대문자여도 고유명이 아니다(제목 표기 「The Walls of Paradis」의 The·of).
_NAME_FUNCTION_WORDS = frozenset(
    {
        "a", "an", "the", "of", "and", "or", "in", "on", "at", "to", "for", "from", "by", "with",
        "as", "vs", "versus", "into", "over", "under", "between", "against", "about", "no",
    }
)
# 한글 검출 술어(결정적) — 음절(가~힣)·자모(조합용·호환용)·반각 자모. 히라가나·한자는 대상이 아니다:
# 원어 표기(작품 원제·고유명)는 정상 산출이고, 막으려는 것은 **한국어로 번역·병기한 프로즈**다.
_HANGUL = re.compile("[가-힣ᄀ-ᇿ㄰-㆏ﾠ-ￜ]")


def number_lines(text: str) -> list[str]:
    """살균된 줄거리를 줄 단위로 쪼갠다(1-기반 라인 = lines[N-1]). 빈 줄도 라인 번호를 차지한다.

    라인 번호는 그라운딩(모델 사전지식 근거 금지)의 영속 앵커다 — 인용은 이 번호를 가리킨다.
    """
    return text.split("\n")


def render_numbered(lines: Sequence[str]) -> str:
    """LLM 입력용 줄 번호 렌더 — `1: ...` 형식(1-기반). 모델이 이 번호로 인용한다(전처리)."""
    return "\n".join(f"{i}: {line}" for i, line in enumerate(lines, start=1))


def _normalize(text: str) -> str:
    """NFC + 공백 정규화 + casefold — 인용 대조를 결정적·강건하게(원문 앵커는 라인, 대조는 관대).

    ⚠️ NFC 필수: NFD 입력 라인 + NFC 인용(또는 그 반대)이 시각적으로 같아도 바이트열이 달라
    실재 인용이 '부재'로 오판되면 delta가 허위 격리되고 블록 barren 시 (회차×블록) 전체가 격리된다
    (모델 사전지식 근거 금지 위반). reconcile._norm·entity._canonical과 동형(macOS/CJK NFD 파손 방지).
    """
    return _WS.sub(" ", unicodedata.normalize("NFC", text)).strip().casefold()


def citation_supported(citation: RawCitation, lines: Sequence[str]) -> bool:
    """인용이 실재하는가 — 라인이 입력 범위 안이고 `quote`가 그 라인에 있는가(결정적)."""
    if citation.line < 1 or citation.line > len(lines):
        return False
    quote_norm = _normalize(citation.quote)
    if not quote_norm:  # 빈 인용 = 근거 없음.
        return False
    return quote_norm in _normalize(lines[citation.line - 1])


def _name_words(text: str) -> list[str]:
    """텍스트의 이름 토큰(원형 그대로) — 소유격 「Jaeger's」는 「Jaeger」."""
    out: list[str] = []
    for m in _NAME_TOKEN.finditer(text):
        token = m.group(0)
        if token.lower().endswith("'s"):
            token = token[:-2]
        if token:
            out.append(token)
    return out


def name_vocabulary(*texts: str) -> frozenset[str]:
    """이름 슬롯 어휘 — 텍스트들의 토큰을 casefold한 집합(입력 줄거리·기존 원문·레지스트리 이름)."""
    words: set[str] = set()
    for text in texts:
        for token in _name_words(text):
            words.add(token.casefold())
    return frozenset(words)


def _plural_stems(word: str) -> tuple[str, ...]:
    """굴절 접기 — 「Walls」가 어휘의 「wall」로, 「Titans」가 「titan」으로 닿게(과병합 방지 하한 3자)."""
    stems = [word]
    if word.endswith("ies") and len(word) > 4:
        stems.append(word[:-3] + "y")
    if word.endswith("es") and len(word) > 4:
        stems.append(word[:-2])
    if word.endswith("s") and len(word) > 3:
        stems.append(word[:-1])
    return tuple(stems)


def unsupported_name_tokens(text: str, vocabulary: frozenset[str]) -> tuple[str, ...]:
    """이름 슬롯의 **고유명 토큰** 중 어휘에 없는 것 — 사전지식 유입 신호(결정적).

    고유명 토큰 = 대문자로 시작하고 3자 이상이며 기능어가 아니고 **영어 일반어 사전에도 없는** 토큰.
    소문자 토큰은 보지 않는다 — 모델이 사실을 요약하며 고르는 일반어(「secrets」·「composition」)는
    원문에 그 낱말이 없어도 사전지식이 아니다. 사전을 보는 이유는 제목 표기다: 카드 제목은
    「Siege of Utgard Castle」처럼 낱말마다 대문자라, 어휘만으로 판정하면 회차 산문에 안 나온 일반어
    (Siege·Tribunal·Identity)가 전부 고유명으로 읽혔다(프로드 1~37화 실측 오탐 23%). 어휘의 원형·
    굴절 어간 어느 쪽으로든 닿으면 실재로 본다.
    """
    missing: list[str] = []
    for token in _name_words(text):
        if len(token) < 3 or not token[0].isupper():
            continue
        word = token.casefold()
        if word in _NAME_FUNCTION_WORDS:
            continue
        if any(stem in vocabulary for stem in _plural_stems(word)):
            continue
        if is_common_word(token):
            continue
        if token not in missing:
            missing.append(token)
    return tuple(missing)


def payload_language_drift(payload: Any) -> bool:
    """payload 문자열 리프에 한글이 섞였는가(결정적 술어, LLM 무관여).

    검사 대상은 **payload 프로즈뿐**이다: reasoning은 게시 스키마 밖(사용자에게 닿는 모든 바이트가 게이팅
    대상)이고 프롬프트가 한국어라
    한국어 추론은 정상이다. 오탐 여지는 "영어 본문인데 한글 병기가 붙은" 경우인데(예: 원어 이름
    옆 괄호 한국어 표기) 그것이 바로 막으려는 드리프트다 — 입력 줄거리가 영어라 한글 인용은
    그라운딩을 통과할 수도 없다(오탐이 되려면 입력에 한글이 있어야 하고, 그때는 추출 언어가 곧
    한국어라 이 술어를 켤 조건 자체가 다르다).
    """
    if isinstance(payload, str):
        return _HANGUL.search(payload) is not None
    if isinstance(payload, dict):
        return any(payload_language_drift(v) for v in payload.values())
    if isinstance(payload, (list, tuple)):
        return any(payload_language_drift(v) for v in payload)
    return False


@dataclass(frozen=True)
class GroundedDelta:
    """그라운딩 통과 delta — 영속 라인 인용만 보유(quote 버림)."""

    delta: RawDelta
    citations: tuple[LineCitation, ...]


@dataclass(frozen=True)
class UnsupportedName:
    """이름·주제어 어휘 검사에 걸린 delta — 사실 인용은 실재하나 이름 슬롯에 어휘 밖 고유명이 있다.

    인용은 함께 보관한다: 수리 콜의 「직전 산출」 섹션에 이 항목을 근거 라인째 실어야 모델이 사실은
    유지한 채 이름만 고칠 수 있다(사실째 지우면 백지 재추출이 된다).
    """

    delta: RawDelta
    citations: tuple[LineCitation, ...]
    tokens: tuple[str, ...]  # 어휘에 없는 고유명 토큰(원형)
    slot: str  # "name" | "topic" — 어느 슬롯이 걸렸나(지적 문면·관측)


@dataclass(frozen=True)
class GroundingOutcome:
    """그라운딩 후처리 결과 — 통과분·격리분·회차 reasoning 인용(관측 로그용)."""

    grounded: tuple[GroundedDelta, ...]
    ungrounded: tuple[RawDelta, ...] = field(default_factory=tuple)  # 근거 없어 격리된 delta
    reasoning_citations: tuple[LineCitation, ...] = field(default_factory=tuple)
    # 출력 언어 고정 위반으로 격리된 delta — 근거 부재와 **다른 사유**라 통계를 섞지 않는다.
    language_drift: tuple[RawDelta, ...] = field(default_factory=tuple)
    # 이름·주제어 어휘 밖 고유명으로 격리된 delta — 역시 **다른 사유**(수리 콜 1회의 대상).
    unsupported_names: tuple[UnsupportedName, ...] = field(default_factory=tuple)
    # 「이번 회차에 이 블록이 담을 사실이 없다」는 명시 선언(파서가 정합을 이미 검증했다).
    # 근거 부재와 **다른 종료**다: 재호출·격리가 아니라 정상 0건이다.
    absence_declared: bool = False
    # 이번 회차에 쓰인 기존 항목 이름(능력표 사용 보고) — 그라운딩 대상이 아니다(사실이 아니라
    # 목록 이름의 재사용 선언). 호출자가 키로 되돌려 사용 기록으로 남긴다.
    used_known: tuple[str, ...] = ()

    @property
    def is_barren(self) -> bool:
        """근거 있는 delta가 하나도 없음 — 빈 delta '성공' 금지(재호출/격리 트리거)."""
        return len(self.grounded) == 0


def _name_slots(delta: RawDelta, block: Block | None) -> tuple[tuple[str, str], ...]:
    """어휘 검사 대상 슬롯 — (슬롯 이름, 문자열). delta 이름 + 그 블록의 주제어 필드.

    주제 키 블록(회차 요약·단서·타임라인 등 비인물 7블록)은 이름 칸을 보지 않는다. 그 블록의 키는
    주제어나 지목에서 나오고 delta 이름은 키에도 저장에도 쓰이지 않으니, 이름 칸 검사는 잃을 것 없이
    오탐만 낸다. 주술회전 29화 회차 요약이 그 실례다: 모델이 쓰이지도 않는 이름을 「Jujutsu Kaisen
    Season 2 Episode 5 Synopsis」로 지었고, 'Kaisen'이 줄거리에 없어 유일한 delta가 버려진 끝에 항상
    나와야 하는 회차 요약이 격리됐다. 주제어 필드가 있는 블록은 그 필드를 계속 검사한다(이름과 같은
    문자열이어도 — 종전에는 이름 칸이 대신 봤다). 본문 언어·인용 실재 검사는 이 함수 밖이라 그대로다.
    """
    from pipeline.extract.block_payload import has_topic_field, topic_word
    from pipeline.extract.vocab import uses_topic_key

    if block is None or not uses_topic_key(block):
        return (("name", delta.name),)
    topic = topic_word(block, delta.payload) if has_topic_field(block) else None
    return (("topic", topic),) if topic else ()


def validate_grounding(
    extraction: RawExtraction,
    lines: Sequence[str],
    *,
    name_vocabulary: frozenset[str] | None = None,
    block: Block | None = None,
) -> GroundingOutcome:
    """라인 인용 실재·출력 언어·이름 어휘를 검증하고 통과 못 한 delta를 격리한다(task 2).

    각 delta는 유효 인용이 ≥1개면 통과(그 유효 인용의 라인 번호만 영속). 유효 인용 0개면 격리.
    인용이 있어도 payload에 한글이 섞였으면 언어 드리프트로 격리한다(사유를 근거 부재와 나눠 센다).
    `name_vocabulary`가 주어지면 이름·주제어 슬롯의 고유명 토큰이 그 어휘 ∪ 입력 줄에 있어야
    한다 — 없으면 세 번째 사유(`unsupported_names`)로 격리한다(호출자가 수리 콜 1회를 돈다).
    전부 격리되면 barren이 되어 재호출 K회 → 격리로 이어진다(기존 실패 정책 경로).
    회차 reasoning 인용도 실재분만 영속(관측 로그 — 게시 스키마 밖).
    """
    vocabulary = (
        None if name_vocabulary is None else name_vocabulary | name_vocabulary_of_lines(lines)
    )
    grounded: list[GroundedDelta] = []
    ungrounded: list[RawDelta] = []
    drifted: list[RawDelta] = []
    unsupported: list[UnsupportedName] = []
    for delta in extraction.deltas:
        valid = tuple(
            LineCitation(line=c.line) for c in delta.citations if citation_supported(c, lines)
        )
        if not valid:
            ungrounded.append(delta)  # 근거 없는 생성 — 격리.
            continue
        if payload_language_drift(delta.payload):
            drifted.append(delta)  # 출력 언어 고정 위반 — 격리.
            continue
        if vocabulary is not None:
            hit = next(
                (
                    (slot, tokens)
                    for slot, text in _name_slots(delta, block)
                    if (tokens := unsupported_name_tokens(text, vocabulary))
                ),
                None,
            )
            if hit is not None:
                unsupported.append(
                    UnsupportedName(delta=delta, citations=valid, tokens=hit[1], slot=hit[0])
                )
                continue
        grounded.append(GroundedDelta(delta=delta, citations=valid))
    reasoning_valid = tuple(
        LineCitation(line=c.line)
        for c in extraction.reasoning.citations
        if citation_supported(c, lines)
    )
    return GroundingOutcome(
        grounded=tuple(grounded),
        ungrounded=tuple(ungrounded),
        reasoning_citations=reasoning_valid,
        language_drift=tuple(drifted),
        unsupported_names=tuple(unsupported),
        absence_declared=extraction.no_events,
        used_known=tuple(extraction.used_known),
    )


def name_vocabulary_of_lines(lines: Sequence[str]) -> frozenset[str]:
    """입력 줄거리 줄들의 이름 어휘 — 호출자 어휘와 합쳐 검사 모수가 된다."""
    return name_vocabulary(*lines)
