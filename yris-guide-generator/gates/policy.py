"""이름 노출 정책 union — 중앙 단일 소스 인터페이스 골격(프롬프트는 중앙 버전드 자산).

가이드·요약·recap·챗·하네스가 공통으로 참조하는 "이름별 노출 허용 시작 회차"의 union을
**한 곳에서** 산출한다는 계약의 자리만 확보한다. 실제 구현은 타 슬라이스
소유이므로 여기서는 Protocol만 노출하고, 구현체를 두지 않는다.

경계: 안전 판정(스포일러 차단)의 이름 우주는 이 union으로 통일한다 — 별도 어휘 목록 금지
("안전 판정의 이름 우주 통일", 게이팅 회귀 직결).
"""

from __future__ import annotations

from typing import Protocol, runtime_checkable


@runtime_checkable
class NameExposurePolicy(Protocol):
    """이름 노출 정책 union의 읽기 표면(자리 확보 — 구현은 타 슬라이스)."""

    def reveal_episode(self, anime_id: int, entity_id: str) -> int | None:
        """엔티티의 노출 허용 시작 회차(as-of-N). 미확정이면 None(보수적 미노출)."""
        ...
