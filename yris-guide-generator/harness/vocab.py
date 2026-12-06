"""심판 어휘 — 층·모드 + criterion 닫힌 화이트리스트(harness/ 코드 정본).

이 슬라이스가 criterion enum의 **정본**이다("최종 enum 값은 harness/ 코드 정본·닫힌
화이트리스트"). 소비자는 `criterion: str`을 쓰고 이 화이트리스트로 검증받는다 —
범위 밖 criterion finding은 기권 계약에 따라 코드가 드롭한다.

층×모드 2모드 디스패처:
  - `per_card`   : 카드 배치 채점(delta층 — 블록 단위 묶음, 콜 예산 = 카드 배치)
  - `whole_view` : 뷰당 1콜(뷰층 — PRD 비용 지점)

criterion은 **결정적 검사분**과 **LLM 심판분**으로 갈린다(결정적-우선):
  - 결정적: 빈 값·플레이스홀더·닫힌 어휘·근접 중복·자기완결성(LLM 불요)
  - LLM  : 토픽성·구체성(delta) / 충실성·번역 품질·조립 일관성·recap(view) — 판단 필요분만
"""

from __future__ import annotations

from enum import Enum


class Layer(str, Enum):
    """채점 층 — delta층(추출 직후 카드)·뷰층(물질화 직후 뷰). enum 값은 와이어 계약."""

    DELTA = "delta"
    VIEW = "view"


class Mode(str, Enum):
    """디스패처 모드 — per_card(카드 배치)·whole_view(뷰당 1콜)."""

    PER_CARD = "per_card"
    WHOLE_VIEW = "whole_view"


class DeltaCriterion(str, Enum):
    """delta층 criterion 닫힌 enum(PRD-c 행 · delta 표)."""

    # ── 결정적 검사분(LLM 무관여) ──
    EMPTY_VALUE = "empty_value"  # 빈 값
    PLACEHOLDER = "placeholder"  # 플레이스홀더(TODO·TBD·... 등)
    CLOSED_VOCAB = "closed_vocab"  # 닫힌 어휘 위반(forward-vocab 등 금지 어휘)
    NEAR_DUPLICATE = "near_duplicate"  # 근접 중복(배치 내 유사 카드)
    SELF_CONTAINMENT = "self_containment"  # 자기완결성(QC-3 — 미해소 참조)
    LANGUAGE_PURITY = "language_purity"  # 언어 위생(en 본문 한글 혼입 — 편집 라벨·숙고 유출 신호)
    SELF_REFERENCE = "self_reference"  # 자기참조 비문(주어와 행위자가 같은 문장)
    # ── LLM 심판분(판단 필요) ──
    TOPICALITY = "topicality"  # 토픽성(블록 주제 부합)
    SPECIFICITY = "specificity"  # 구체성(모호·공허 서술)
    PROSE_WELLFORMED = "prose_wellformed"  # 문장 성립(자기참조·자기모순·끊긴 서술)


class ViewCriterion(str, Enum):
    """뷰층 criterion 닫힌 enum(뷰 표 — recap 포함)."""

    # ── 결정적 검사분 ──
    EMPTY_VALUE = "empty_value"  # 빈 값
    PLACEHOLDER = "placeholder"  # 플레이스홀더
    ASSEMBLY_CONSISTENCY = "assembly_consistency"  # 조립 일관성(섹션 구조·중복 — 결정적 우선)
    LANGUAGE_PURITY = "language_purity"  # 언어 위생(en 본문 한글 혼입 — 편집 라벨·숙고 유출 신호)
    # ── LLM 심판분 ──
    SUMMARY_FAITHFULNESS = "summary_faithfulness"  # 충실성 = 입력 delta/원문 뷰 대비(경계선)
    TRANSLATION_QUALITY = "translation_quality"  # 번역 품질
    RECAP_FAITHFULNESS = "recap_faithfulness"  # recap 충실성(뷰층 recap 포함)


# ── criterion 화이트리스트(기권 계약의 코드 정본 — 층별) ────────────────
_DELTA_DETERMINISTIC: frozenset[str] = frozenset(
    {
        DeltaCriterion.EMPTY_VALUE.value,
        DeltaCriterion.PLACEHOLDER.value,
        DeltaCriterion.CLOSED_VOCAB.value,
        DeltaCriterion.NEAR_DUPLICATE.value,
        DeltaCriterion.SELF_CONTAINMENT.value,
        DeltaCriterion.LANGUAGE_PURITY.value,
        DeltaCriterion.SELF_REFERENCE.value,
    }
)
_DELTA_JUDGE: frozenset[str] = frozenset(
    {
        DeltaCriterion.TOPICALITY.value,
        DeltaCriterion.SPECIFICITY.value,
        DeltaCriterion.PROSE_WELLFORMED.value,
    }
)
_VIEW_DETERMINISTIC: frozenset[str] = frozenset(
    {
        ViewCriterion.EMPTY_VALUE.value,
        ViewCriterion.PLACEHOLDER.value,
        ViewCriterion.ASSEMBLY_CONSISTENCY.value,
        ViewCriterion.LANGUAGE_PURITY.value,
    }
)
_VIEW_JUDGE: frozenset[str] = frozenset(
    {
        ViewCriterion.SUMMARY_FAITHFULNESS.value,
        ViewCriterion.TRANSLATION_QUALITY.value,
        ViewCriterion.RECAP_FAITHFULNESS.value,
    }
)

DELTA_CRITERIA: frozenset[str] = _DELTA_DETERMINISTIC | _DELTA_JUDGE
VIEW_CRITERIA: frozenset[str] = _VIEW_DETERMINISTIC | _VIEW_JUDGE


def criteria_for(layer: Layer | str) -> frozenset[str]:
    """층의 criterion 닫힌 화이트리스트(기권 필터의 판정 축)."""
    return DELTA_CRITERIA if Layer(layer) is Layer.DELTA else VIEW_CRITERIA


def judge_criteria_for(layer: Layer | str) -> frozenset[str]:
    """층의 LLM 심판분 criterion(결정적 검사분과 분리 — 결정적-우선)."""
    return _DELTA_JUDGE if Layer(layer) is Layer.DELTA else _VIEW_JUDGE


def deterministic_criteria_for(layer: Layer | str) -> frozenset[str]:
    """층의 결정적 검사분 criterion(LLM 무관여)."""
    return _DELTA_DETERMINISTIC if Layer(layer) is Layer.DELTA else _VIEW_DETERMINISTIC
