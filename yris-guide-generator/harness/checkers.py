"""결정적 검사기 + 기권 필터 — LLM 무관여 검사분·범위 밖 finding 드롭(task 1).

**결정적 검사 우선**(LLM 불요): 빈 값·플레이스홀더·닫힌 어휘·근접 중복·자기완결성·자기참조 비문.
판정은 결정적 코드이며(LLM 무관여), 이 검사분은 워밍업 모드에서도 needs-human 라우팅
근거가 된다(결정적 검사 실패분만 라우팅).

**기권 필터**(기권 계약의 코드 강제):
  - criterion 닫힌 enum 밖 finding 드롭(생성기·기록 미전달).
  - 소스-부재 필터: 소스에 없는 사실 지적(진위 판정 미끄러짐) 차단.
  - 근거 인용 부재 finding 드롭(결정적 후처리, 나머지 유지).

**전 블록 러너**: 검사기는 블록을 하드코딩하지 않는다 — 닫힌 어휘·엔티티 참조는
카드가 선언한 스키마(`enum_fields`·`allowed_vocab`·`entity_refs`)를 인자로 받아 검사한다.
"""

from __future__ import annotations

import re
import unicodedata
from collections.abc import Iterable, Mapping, Sequence
from dataclasses import dataclass, field
from typing import Any

from harness.verdict import Finding
from harness.vocab import (
    DeltaCriterion,
    Layer,
    ViewCriterion,
    criteria_for,
)

_WS = re.compile(r"\s+")
_WORD_TOKEN = re.compile(r"[a-z0-9]+")
# 한글 실증(음절 + 자모 + 호환 자모 + 반각 자모) — en 본문 언어 위생 판정 축. 자모 단독 유입
# (반각 조합 잔재)도 편집 산물이지 영어 산문이 아니므로 함께 잡는다 — 반각 구간(U+FFA0-FFDC)을
# 빼면 같은 목적의 형제 술어(extract.grounding의 drift·subtitle.name_surface)와 우주가 갈린다.
_HANGUL = re.compile(r"[ᄀ-ᇿ㄰-㆏가-힯ﾠ-ￜ]+")

# 플레이스홀더 — 단어 토큰(정규화 후 **whole-word** 매칭)·구(phrase, 구별 가능한 부분 문자열).
# whole-word 매칭으로 오탐 방지: 부분 문자열 매칭이면 'xxx'가 실제 고유명사('xxxHOLiC')에, 'tk'가
# 일반 단어에 오매칭한다(적대 검토 confirmed). 순수 구두점 토큰(...·???)은 산문 생략표에 오탐이라 제외.
_PLACEHOLDER_WORDS: frozenset[str] = frozenset(
    {"todo", "tbd", "tba", "fixme", "wip", "placeholder", "xxx", "tk"}
)
_PLACEHOLDER_PHRASES: tuple[str, ...] = ("lorem ipsum", "n/a")


@dataclass(frozen=True)
class ScoringCard:
    """채점 대상 카드의 결정적 검사용 정규 뷰(전 블록 러너 — 블록 하드코딩 0).

    소비자 target dict(GroundingOutcome· `{key,payload}`)를 이 형으로 정규화해
    검사한다. `reveal`은 4계약 ③(자기 회차 한정) 축, `source_terms`는 소스-부재 필터 재료.
    """

    key: str  # 대상 논리 키(finding.target 축)
    content: str  # 사실 요지(원문 아님 — 파생분)
    reveal: int | None = None  # 회차 스탬프(reveal == N 검사, 4계약 ③)
    enum_fields: Mapping[str, str] = field(default_factory=dict)  # 닫힌 어휘 대상 필드→값
    allowed_vocab: Mapping[str, frozenset[str]] = field(default_factory=dict)  # 필드→허용값 집합
    entity_refs: tuple[str, ...] = ()  # 참조 엔티티(자기완결성 축)
    # 자기 회차 렌더로 해소 가능한 참조 집합. **None = 미선언**(해소 우주 미제공 → 자기완결성 판정
    # 스킵, 오탐 방지). frozenset(빈 집합) = "해소 가능 참조 없음"으로 명시 선언(위반 판정).
    resolvable_refs: frozenset[str] | None = None
    # 본문 언어 선언 — 언어 위생 판정 축. **None = 미선언**(판정 스킵 — resolvable_refs와 같은
    # fail-safe 방향: 소비자가 언어를 선언한 카드만 판정해 ko 산출물 오탐을 원리적으로 막는다).
    lang: str | None = None


# ── 결정적 검사기(층 공용 — LLM 무관여) ─────────────────────────
def _normalize(text: str) -> str:
    """NFC + 공백 정규화 + casefold(근접 중복·플레이스홀더 대조 — grounding._normalize 동형)."""
    return _WS.sub(" ", unicodedata.normalize("NFC", text)).strip().casefold()


def check_empty_value(layer: Layer, card: ScoringCard) -> list[Finding]:
    """빈 값 검사 — content가 비었으면 EMPTY_VALUE finding."""
    if not card.content or not card.content.strip():
        crit = _empty_criterion(layer)
        return [Finding(criterion=crit, target=card.key, reason="빈 값(content 없음)")]
    return []


def check_placeholder(layer: Layer, card: ScoringCard) -> list[Finding]:
    """플레이스홀더 검사 — 미완성 토큰(TODO·TBD 등 whole-word)·구(lorem ipsum·n/a) 포함 시 finding.

    단어 토큰은 정규화 후 whole-word로만 매칭한다(부분 문자열 오탐 방지 — 고유명사 오매칭 금지).
    """
    norm = _normalize(card.content)
    tokens = set(_WORD_TOKEN.findall(norm))
    word_hits = tokens & _PLACEHOLDER_WORDS
    phrase_hits = [phrase for phrase in _PLACEHOLDER_PHRASES if phrase in norm]
    if word_hits or phrase_hits:
        hit = sorted(word_hits)[0] if word_hits else phrase_hits[0]
        crit = _placeholder_criterion(layer)
        return [Finding(criterion=crit, target=card.key, reason=f"플레이스홀더 토큰: {hit!r}")]
    return []


def check_closed_vocab(card: ScoringCard) -> list[Finding]:
    """닫힌 어휘 검사(delta 전용) — enum 필드 값이 허용 집합 밖이면 CLOSED_VOCAB finding.

    허용값 집합은 카드가 선언(전 블록 러너 — 블록 스키마 하드코딩 금지).
    """
    out: list[Finding] = []
    for field_name, value in card.enum_fields.items():
        allowed = card.allowed_vocab.get(field_name)
        if allowed is not None and value not in allowed:
            out.append(
                Finding(
                    criterion=DeltaCriterion.CLOSED_VOCAB.value,
                    target=card.key,
                    reason=f"닫힌 어휘 위반 {field_name}={value!r} (허용 {sorted(allowed)})",
                )
            )
    return out


def check_self_containment(card: ScoringCard) -> list[Finding]:
    """자기완결성 검사(delta 전용 QC-3) — 자기 회차 렌더로 해소 안 되는 참조 = SELF_CONTAINMENT.

    fresh-only 렌더(자기 회차 카드)로 해소 가능한 참조 집합 밖을 가리키면 미해소.

    ⚠️ 해소 우주(`resolvable_refs`)가 **미선언(None)**이면 판정 불가 → 스킵한다. 소비자(enrich
    등)가 해소 우주를 주지 않았는데 entity_refs 존재만으로 위반 판정하면 정탐 후보를 전부 불합격시켜
    자동 promote를 무력화한다(적대 검토 confirmed — 오탐 방지). 위반 판정은 해소 우주를 명시 선언
    (빈 집합 포함)했을 때만.
    """
    if card.resolvable_refs is None:
        return []
    out: list[Finding] = []
    for ref in card.entity_refs:
        if ref not in card.resolvable_refs:
            out.append(
                Finding(
                    criterion=DeltaCriterion.SELF_CONTAINMENT.value,
                    target=card.key,
                    reason=f"미해소 참조: {ref!r}(자기 회차 렌더 밖)",
                )
            )
    return out


# 수동태 자기참조 — 「주어 X … by X」. 실측: 추론보드 delta에 "Zoro is freed by Zoro using his
# returned swords…"가 그대로 남았다(같은 delta의 옆 카드는 같은 사실을 제대로 썼다 — 사실을 몰라서가
# 아니라 문장이 망가진 것이다). 주제에도 맞고 구체적이기까지 해서 종전 축 여덟 개를 전부 통과했다.
#
# 범위를 **수동태 한 모양**으로 좁힌 것은 오탐을 0으로 두기 위해서다. 소유격이 붙으면 뜻이 갈리므로
# ('Nami is helped by Nami's friend' — 도운 것은 다른 사람이다) 뒤따르는 글자를 경계로 막는다.
# 주어 쪽은 대문자로 시작하는 토큰만 본다(고유명 축 — 'the crew is joined by the crew'류 일반명사
# 반복은 문장으로 성립할 수 있어 결정적 판정 대상이 아니다).
#
# ⚠️ 영어 수동태만이다. delta 본문은 원어(영어)로 나오는 것이 추출 계약이지만 줄거리가 한국어로
# 적재되는 작품이 있고, 능동태 자기참조·자기모순·끊긴 문장도 이 패턴 밖이다 — 그 몫은 심판 축
# (`prose_wellformed`)이 맡는다. 두 층 병행이 전제다.
_SELF_REFERENCE = re.compile(
    r"\b([A-Z][\w-]*)\s+(?:is|was|are|were|gets|got)\s+[\w-]+(?:ed|n)\s+by\s+\1(?![\w'’])"
)


def check_self_reference(card: ScoringCard) -> list[Finding]:
    """자기참조 비문 검사(delta 전용) — 주어와 행위자가 같은 수동태 문장 = SELF_REFERENCE finding."""
    hit = _SELF_REFERENCE.search(card.content)
    if hit is None:
        return []
    return [
        Finding(
            criterion=DeltaCriterion.SELF_REFERENCE.value,
            target=card.key,
            reason=f"자기참조 비문: {hit.group(0)!r}(주어와 행위자가 같다)",
        )
    ]


def check_language_purity(layer: Layer, card: ScoringCard) -> list[Finding]:
    """언어 위생 검사 — **en 선언 카드의 본문 한글 혼입** = LANGUAGE_PURITY finding(결정적).

    en 게시 본문에 한글이 섞이는 경로는 정상 산문이 아니라 편집 산물이다(실측: 본문 선두
    `"[갱신된 요약]"` 편집 라벨·택1 숙고 유출). 게이트로 숨기지 않고 지적 신호로 낸다 —
    숨김은 원인을 안 잡고, 핏한 문구 금지 규칙은 다음 라벨을 못 잡는다.

    `lang` 미선언(None)이면 스킵한다(해소 우주 미선언 스킵과 같은 오탐 방지 축). ko 본문의
    라틴 혼입은 정상 표기(작품명·플랫폼명)가 흔해 결정적 판정이 성립하지 않으므로 이 검사의
    축이 아니다 — en 방향만 결정적이다.
    """
    if card.lang != "en":
        return []
    hit = _HANGUL.search(card.content)
    if hit is None:
        return []
    crit = (
        DeltaCriterion.LANGUAGE_PURITY.value
        if layer is Layer.DELTA
        else ViewCriterion.LANGUAGE_PURITY.value
    )
    return [
        Finding(
            criterion=crit,
            target=card.key,
            reason=f"en 본문 한글 혼입: {hit.group(0)!r}(편집 라벨·숙고 유출 신호)",
        )
    ]


def check_near_duplicate(cards: Sequence[ScoringCard], *, threshold: float = 0.9) -> list[Finding]:
    """근접 중복 검사(배치 — delta per_card) — 정규화 토큰 Jaccard ≥ 임계면 NEAR_DUPLICATE.

    배치 내 뒤 카드에 finding을 단다(앞 카드가 기준). 결정적(토큰 집합 대조 — LLM 무관여).
    """
    out: list[Finding] = []
    token_sets = [frozenset(_normalize(c.content).split()) for c in cards]
    for i in range(len(cards)):
        for j in range(i):
            sim = _jaccard(token_sets[j], token_sets[i])
            if sim >= threshold:
                out.append(
                    Finding(
                        criterion=DeltaCriterion.NEAR_DUPLICATE.value,
                        target=cards[i].key,
                        reason=f"근접 중복(유사도 {sim:.2f}) — 기준 {cards[j].key!r}",
                    )
                )
                break  # 한 카드당 근접 중복 finding 1개(첫 매칭 기준).
    return out


def check_assembly_consistency(cards: Sequence[ScoringCard]) -> list[Finding]:
    """조립 일관성 검사(뷰 전용 결정적분) — 뷰 섹션(카드) 키 중복 = ASSEMBLY_CONSISTENCY.

    같은 논리 키 섹션이 두 번 조립되면 일관성 위반(결정적 — 조립 구조 검사, 뷰층).
    """
    out: list[Finding] = []
    seen: set[str] = set()
    for card in cards:
        if card.key in seen:
            out.append(
                Finding(
                    criterion=ViewCriterion.ASSEMBLY_CONSISTENCY.value,
                    target=card.key,
                    reason=f"섹션 키 중복 조립: {card.key!r}",
                )
            )
        seen.add(card.key)
    return out


def run_deterministic_checks(layer: Layer, cards: Sequence[ScoringCard]) -> list[Finding]:
    """층별 결정적 검사기 전량 실행(LLM 무관여). 전 블록 공용(하드코딩 분기 0)."""
    out: list[Finding] = []
    for card in cards:
        out.extend(check_empty_value(layer, card))
        out.extend(check_placeholder(layer, card))
        out.extend(check_language_purity(layer, card))
        if layer is Layer.DELTA:
            out.extend(check_closed_vocab(card))
            out.extend(check_self_containment(card))
            out.extend(check_self_reference(card))
    if layer is Layer.DELTA:
        out.extend(check_near_duplicate(cards))
    else:
        out.extend(check_assembly_consistency(cards))
    return out


# ── 기권 필터(기권 계약 — 코드 강제) ────────────────────────────
def drop_out_of_scope(
    layer: Layer | str, findings: Iterable[Finding], *, allowed: frozenset[str] | None = None
) -> list[Finding]:
    """criterion 닫힌 enum 밖 finding 드롭(생성기·기록 미전달).

    `allowed` 미지정 = 층 전체 화이트리스트. LLM 심판 산출분에는 **judge criterion만**을 넘겨
    (judge_criteria_for) 심판이 결정적 criterion을 참칭한 finding을 드롭한다(코드 강제).
    """
    whitelist = allowed if allowed is not None else criteria_for(layer)
    return [f for f in findings if f.criterion in whitelist]


def drop_source_absent(
    findings: Iterable[Finding], source_index: Mapping[int, str]
) -> list[Finding]:
    """소스-부재 필터 — 소스에 없는 사실 지적 차단(진위 판정 미끄러짐 0).

    finding이 `evidence_line`을 걸었으면 그 라인이 소스 인덱스에 실재해야 유지(부재 = 진위 지적
    의심 → 드롭). `evidence_line`이 없는 finding은 소스-부재 축과 무관하므로 유지(근거 부재
    필터는 별도 — drop_evidence_absent)."""
    out: list[Finding] = []
    for f in findings:
        if f.evidence_line is None:
            out.append(f)
            continue
        if f.evidence_line in source_index:
            out.append(f)
        # else: 소스에 없는 라인을 근거로 든 지적 = 진위 미끄러짐 → 드롭.
    return out


def drop_evidence_absent(findings: Iterable[Finding], evidence_lines: frozenset[int]) -> list[Finding]:
    """근거 인용 부재 finding 드롭(결정적 후처리, 나머지 유지 · 기권 계약의 연장).

    `evidence_line`을 걸었는데 그 라인이 입력 인용 집합에 없으면 드롭(근거 실재 검증). 라인을
    안 건 finding(결정적 검사기 산출 등)은 유지."""
    out: list[Finding] = []
    for f in findings:
        if f.evidence_line is None or f.evidence_line in evidence_lines:
            out.append(f)
    return out


def apply_abstention(
    layer: Layer | str,
    findings: Iterable[Finding],
    *,
    source_index: Mapping[int, str] | None = None,
    evidence_lines: frozenset[int] | None = None,
    allowed_criteria: frozenset[str] | None = None,
) -> list[Finding]:
    """기권 계약 3필터 순차 적용(범위 밖 → 소스-부재 → 근거-부재). 순수·결정적.

    LLM 심판 산출 finding에 적용한다(결정적 검사기 산출은 이미 화이트리스트 안). `allowed_criteria`
    를 주면 그 집합(예: judge criterion만)으로 범위 밖 드롭 — 심판이 결정적 criterion을 참칭한
    finding을 드롭한다(코드 강제). 소스 인덱스·인용 집합 미주입 시 그 필터는 통과."""
    result = drop_out_of_scope(layer, findings, allowed=allowed_criteria)
    if source_index is not None:
        result = drop_source_absent(result, source_index)
    if evidence_lines is not None:
        result = drop_evidence_absent(result, evidence_lines)
    return result


# ── 내부 헬퍼 ────────────────────────────────────────────────────────
def _jaccard(a: frozenset[str], b: frozenset[str]) -> float:
    if not a and not b:
        return 1.0
    union = a | b
    return len(a & b) / len(union) if union else 0.0


def _empty_criterion(layer: Layer) -> str:
    return (
        DeltaCriterion.EMPTY_VALUE.value if layer is Layer.DELTA else ViewCriterion.EMPTY_VALUE.value
    )


def _placeholder_criterion(layer: Layer) -> str:
    return (
        DeltaCriterion.PLACEHOLDER.value
        if layer is Layer.DELTA
        else ViewCriterion.PLACEHOLDER.value
    )


def parse_cards(layer: Layer, mode: Any, target: Mapping[str, Any]) -> list[ScoringCard]:
    """소비자 target dict를 ScoringCard 배치로 정규화(전 블록 러너 — 관용 파서).

    허용 형태:
      - `{"cards": [card, ...]}`            — 명시 배치(extract per_card·materialize whole_view)
      - `{"key": ..., "payload": {...}}`    — 단일 카드(enrich `{key,payload}`)
      - `{"key": ..., "content": ...}`      — 단일 카드(평문)
    각 card dict는 key·content(또는 payload.content)·reveal·enum_fields·allowed_vocab·
    entity_refs·resolvable_refs를 관용적으로 읽는다(누락 = 기본값). 블록 타입 분기 없음."""
    raw_cards = target.get("cards")
    if raw_cards is None:
        raw_cards = [target]  # 단일 카드 형 — 1-카드 배치로 취급.
    return [_card_from(dict(c)) for c in raw_cards]


def _card_from(c: Mapping[str, Any]) -> ScoringCard:
    payload = c.get("payload") if isinstance(c.get("payload"), Mapping) else {}

    def pick(key: str, default: Any = None) -> Any:
        # top-level 우선, 없으면 payload fallback — 모든 필드에 대칭 적용(적대 검토 confirmed:
        # entity_refs만 fallback하고 resolvable_refs/reveal은 안 하던 비대칭이 오탐을 낳았다).
        value = c.get(key)
        if value is None:
            value = payload.get(key, default)
        return value

    resolvable_raw = pick("resolvable_refs")  # None = 미선언(자기완결성 판정 스킵)
    enum_raw = pick("enum_fields", {}) or {}
    allowed_raw = pick("allowed_vocab", {}) or {}
    # 언어는 **top-level 선언만** 인정한다(payload fallback 제외) — payload는 모델 산출이라
    # fallback을 열면 모델이 lang 키를 실어 검사를 스스로 끌 수 있다(언어 태그는 코드가 찍는
    # 규율 — 회차 좌표·표면 스크립트 태그와 같은 갈래). None = 미선언(언어 위생 판정 스킵).
    lang_raw = c.get("lang")
    return ScoringCard(
        key=str(pick("key", "")),
        content=str(pick("content", "") or ""),
        reveal=pick("reveal"),
        enum_fields={str(k): str(v) for k, v in dict(enum_raw).items()},
        allowed_vocab={str(k): frozenset(map(str, v)) for k, v in dict(allowed_raw).items()},
        entity_refs=tuple(str(r) for r in pick("entity_refs", ()) or ()),
        resolvable_refs=None if resolvable_raw is None else frozenset(str(r) for r in resolvable_raw),
        lang=None if lang_raw is None else str(lang_raw),
    )
