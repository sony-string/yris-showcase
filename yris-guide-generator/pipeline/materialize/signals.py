"""위험 신호 6종 집계 — fold 시점 뷰 delta 집합 + gate②·프로젝션·하네스 산출 스탬프.

위험 신호는 delta별로 매겨지지 않는다 — **물질화가 뷰를 fold할 때 그 뷰에 들어간 delta 집합의
provenance·플래그를 집계**해 뷰 행에 스탬프한다(publish는 노출만). 명칭·집계 시점은 고정:
- delta-provenance 유래(`signal_forward_bleed`·`signal_enriched_auto`·`signal_name_auto`) = **fold
  시점** 뷰 delta 집합 집계.
- `signal_masking_fallback` = gate②에서 **gate①이 이미 적용했던 표면이 잔존**할 때(재정의 —
  「gate② 치환 발생 = 참」 폐기. 그 정의는 ko 뷰 상시 참·en 뷰 상시 거짓이라 판별력이 0이었다.
  정상 경로의 마스킹량은 뷰 행 관측 스탬프 `mask_token_count`·`masked_surfaces`가 답한다).
- `signal_isolation` = projection/검증 불통과 시.
- `signal_harness` = 뷰층 하네스 산출 + fold 시점 delta 하네스 마커 집계(needs-human·k_reached).
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING

from pipeline.materialize.models import GLOSSARY_LLM_GENERATED, PROV_ENRICHED_AUTO

if TYPE_CHECKING:
    from collections.abc import Sequence

    from pipeline.materialize.models import DeltaRecord, GlossaryRow, NamePolicyRow


@dataclass(frozen=True)
class RiskSignals:
    """위험 신호 6종(전부 False = clean, 회차 일괄 승인 대상). v_review_queue 노출."""

    signal_forward_bleed: bool = False
    signal_harness: bool = False
    signal_enriched_auto: bool = False
    signal_name_auto: bool = False
    signal_masking_fallback: bool = False
    signal_isolation: bool = False

    @property
    def is_clean(self) -> bool:
        return not any(
            (
                self.signal_forward_bleed,
                self.signal_harness,
                self.signal_enriched_auto,
                self.signal_name_auto,
                self.signal_masking_fallback,
                self.signal_isolation,
            )
        )


def _delta_content(folded_deltas: Sequence[DeltaRecord]) -> str:
    """뷰 delta 집합의 렌더 원천 텍스트 블롭 — 표면 밖(레지스트리 밖) 이름 등장 판별용(결정적)."""
    import json

    parts: list[str] = []
    for d in folded_deltas:
        if d.text:
            parts.append(d.text)
        if d.payload:
            parts.append(json.dumps(d.payload, ensure_ascii=False, sort_keys=True))
    return "\n".join(parts)


def _name_auto(
    entity_ids: frozenset[str],
    content: str,
    policy_rows: Sequence[NamePolicyRow],
    glossary_rows: Sequence[GlossaryRow],
) -> bool:
    """위험 신호 ④ — 이름 자동 활성 ∨ 글로서리 LLM-표기.

    자동 활성 이름의 `name_key`는 레지스트리 엔티티(→ entity_ids 대조) 또는 **표면 밖 이름**
    (name_key=표면 문자열 — 그 경우 entity_ids에 없으므로 delta 콘텐츠에 표면이 등장하는지 대조).
    표면 밖 자동 활성분을 놓치면 gate가 마스킹해도 검수 라우팅이 누락된다(fail-safe = 과검수).
    """
    auto_activated = any(
        row.auto_activated and (row.name_key in entity_ids or (row.surface and row.surface in content))
        for row in policy_rows
    )
    # 표기가 실릴 수 있는 행(display_ko 보유)만 발화 — EN 뷰(브리지가 표기를 비움)에는
    # LLM 생성 표기가 구조적으로 실리지 않으므로 그 신호는 허위 양성이다(렌더 진실 정렬).
    llm_glossary = any(
        bool(row.display_ko)
        and row.provenance == GLOSSARY_LLM_GENERATED
        and row.entity_id in entity_ids
        for row in glossary_rows
    )
    return auto_activated or llm_glossary


def delta_harness_marker(folded_deltas: Sequence[DeltaRecord]) -> bool:
    """fold 시점 delta 하네스 마커(needs-human·k_reached) 집계 — `signal_harness`의 뷰 밖 성분.

    산식이 `aggregate_signals` 안에만 있으면 신호가 켜진 뒤 **그 이유**를 되물을 수 없다. 사유
    기록이 「뷰층에서 무엇을 했는가」와 「delta에서 이미 켜져 있었는가」를 갈라 적으려면 같은 산식을
    한 곳에서 두 번 부를 수 있어야 한다(신호와 사유가 다른 산식을 보면 서로를 반박한다).
    """
    return any(d.harness_needs_human or d.harness_k_reached for d in folded_deltas)


def aggregate_signals(
    folded_deltas: Sequence[DeltaRecord],
    *,
    policy_rows: Sequence[NamePolicyRow] = (),
    glossary_rows: Sequence[GlossaryRow] = (),
    masking_fallback: bool = False,
    isolation: bool = False,
    harness_needs_human: bool = False,
) -> RiskSignals:
    """뷰 delta 집합 + 단계 산출을 6종 신호로 결정적 집계(명칭·시점 고정).

    `folded_deltas` = fold된 뷰 delta 집합(canon + overlay). `harness_needs_human` = 뷰층 하네스
    산출(카드 단위 판정 needs-human 포함). `masking_fallback` = gate② 판별식 산출(치환 발생
    여부가 아니라 gate① 적용분의 잔존. 이 함수는 판별을 하지 않고 스탬프만 한다).
    """
    entity_ids = frozenset(eid for d in folded_deltas for eid in d.entity_ids)
    content = _delta_content(folded_deltas)

    forward_bleed = any(d.forward_bleed for d in folded_deltas)
    enriched_auto = any(d.provenance == PROV_ENRICHED_AUTO for d in folded_deltas)
    name_auto = _name_auto(entity_ids, content, policy_rows, glossary_rows)
    delta_harness = delta_harness_marker(folded_deltas)

    return RiskSignals(
        signal_forward_bleed=forward_bleed,
        signal_harness=delta_harness or harness_needs_human,
        signal_enriched_auto=enriched_auto,
        signal_name_auto=name_auto,
        signal_masking_fallback=masking_fallback,
        signal_isolation=isolation,
    )
