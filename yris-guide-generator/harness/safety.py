"""안전 판정 — 중앙 union 소비의 결정적 검사(6항 ⑥).

안전 판정(`round0_unsafe`·`rejected_unsafe`)은 **LLM 재판정이 아니라 결정적 검사**다(
결정적-우선). **별도 어휘 목록 신설 금지**(union 정합): 이름 우주는 이름 노출
정책 + forward-vocab의 **동일 중앙 union**을 소비한다. 이 모듈은 그 union의 **소비 계약**일 뿐
어휘 리스트를 자체 보유하지 않는다.

✅ **gates/ 중앙 union 실물 완비(#9 해소)**: `gates.name_exposure.NameExposurePolicyTable`이 이 `SafetyUnion`
(reveal_episode + is_forward_vocab)을 충족한다(3자 정합 — `tests/test_gates_union_consistency.py`).
이 모듈은 소비 계약(Protocol)만 두고 실 union/픽스처를 주입받는다(의존성 역전 — 항구 설계). 실
union을 프로덕션 하네스에 주입하는 배선은 컴포지션 루트(assembly) 소관. **forward-vocab 판정 규칙·
어휘 소스는 스펙 미정의**(gates.name_exposure.is_forward_vocab 주석 — 보고 사항, 기본 공집합).

검사 3축(정지 사유 값 선택 규칙의 안전분):
  - **4계약 ③ 자기 회차 한정**: 재생성 delta의 reveal이 전부 == N(자기 회차 밖 reveal 혼입 차단).
  - **이름 노출**: 참조 엔티티의 노출 허용 회차(union) > N 또는 미확정(None, 보수적 미노출) = 불안전.
  - **forward-vocab**: 미래 암시 어휘(union) 포함 = 불안전.
"""

from __future__ import annotations

import re
import unicodedata
from collections.abc import Sequence
from dataclasses import dataclass, field
from typing import Protocol, runtime_checkable

from harness.checkers import ScoringCard

_WORD = re.compile(r"[^\W\d_]+", re.UNICODE)


@runtime_checkable
class SafetyUnion(Protocol):
    """안전 판정 이름 우주 — 중앙 union 소비 표면.

    gates/ 정본 `gates.name_exposure.NameExposurePolicyTable`이 이 Protocol을 충족한다.

    별도 어휘 목록 신설 금지 — 이 Protocol의 두 메서드가 중앙 union의 읽기 계약이다.
    reveal 측은 `gates.policy.NameExposurePolicy`와 구조 동형(reveal_episode).
    """

    def reveal_episode(self, anime_id: int, entity_id: str) -> int | None:
        """엔티티 노출 허용 시작 회차(as-of-N). 미확정이면 None(보수적 미노출)."""
        ...

    def is_forward_vocab(self, term: str) -> bool:
        """미래 암시 어휘(훗날·복선 등 — 단일 어절)인지 — forward-vocab union 판정.

        스캔이 본문을 어절 토큰으로 쪼개 완전 일치를 묻는다 — 다어절 구는 매치가 원리적으로
        불가하므로 어휘는 단일 어절로 등재한다(로더가 그 형태를 강제한다).
        """
        ...


@dataclass(frozen=True)
class SafetyResult:
    """안전 검사 결과 — 안전 여부 + 사유(마스킹 진단만, 원문 금지).

    `issues`는 사유의 구조화 판 — (종류, 대상, 설명). 종류는 `ISSUE_REVEAL`(자기 회차 밖)·
    `ISSUE_ENTITY`(미래/미확정 참조)·`ISSUE_VOCAB`(forward-vocab)이고 대상은 카드 키 또는 참조 id다.
    지휘자가 이것을 finding으로 옮겨야 검수 화면이 「어느 참조 때문인가」를 보여 준다 — 사유가 문자열
    한 줄뿐이던 동안 안전 정지 후보는 화면에 「하네스 ✗ · 지적 없음」으로만 섰다(실측 90건).
    """

    safe: bool
    reasons: tuple[str, ...] = field(default_factory=tuple)
    issues: tuple[tuple[str, str, str], ...] = field(default_factory=tuple)


ISSUE_REVEAL = "reveal"
ISSUE_ENTITY = "entity"
ISSUE_VOCAB = "vocab"


def _norm(text: str) -> str:
    return unicodedata.normalize("NFC", text).casefold()


def evaluate_safety(
    cards: Sequence[ScoringCard],
    *,
    anime_id: int,
    boundary_n: int,
    union: SafetyUnion,
) -> SafetyResult:
    """카드 배치의 안전 검사(결정적 — 중앙 union 소비). 하나라도 불안전이면 safe=False.

    지휘자는 이 결과를 round0_unsafe(0라운드)·rejected_unsafe(재생성분)로 매핑한다. 판정은
    union이 정한다 — 별도 어휘 목록이 없으므로 union과 항상 정합한다.
    """
    reasons: list[str] = []
    issues: list[tuple[str, str, str]] = []
    for card in cards:
        # 4계약 ③: 자기 회차 한정(재생성 delta 전부 reveal == N). 미스탬프(None)도 위반으로
        # 본다 — P11상 코드가 항상 회차를 스탬프하므로 None은 이상 신호이고, 자문 하네스라도 안전
        # 축은 fail-open 금지(적대 검토 confirmed — 안전 방향).
        if card.reveal != boundary_n:
            shown = "미스탬프" if card.reveal is None else str(card.reveal)
            detail = f"자기 회차 밖/미스탬프 reveal={shown} (N={boundary_n})"
            reasons.append(f"{card.key}: {detail}")
            issues.append((ISSUE_REVEAL, card.key, detail))
        # 이름 노출: 참조 엔티티의 union 노출 회차 > N 또는 미확정 = 불안전.
        for ref in card.entity_refs:
            reveal_ep = union.reveal_episode(anime_id, ref)
            if reveal_ep is None or reveal_ep > boundary_n:
                shown = "미확정" if reveal_ep is None else str(reveal_ep)
                detail = f"미래/미확정 이름 노출(union reveal={shown}, N={boundary_n})"
                reasons.append(f"{card.key}: 미래/미확정 이름 {ref!r} 노출(union reveal={shown})")
                issues.append((ISSUE_ENTITY, ref, detail))
        # forward-vocab: 미래 암시 어휘 포함 = 불안전.
        for token in _WORD.findall(card.content):
            if union.is_forward_vocab(_norm(token)):
                reasons.append(f"{card.key}: forward-vocab 어휘 {token!r}")
                issues.append((ISSUE_VOCAB, token, "forward-vocab 어휘"))
                break
    return SafetyResult(safe=not reasons, reasons=tuple(reasons), issues=tuple(issues))
