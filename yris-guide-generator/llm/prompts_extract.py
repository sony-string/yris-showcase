"""프롬프트 스토어 — 중앙 버전드 자산, **버전 = 콘텐츠 해시**.

수동 버전 상수 금지(침묵 스테일 차단) — 버전은 프롬프트 텍스트의 sha256에서 결정적으로 파생한다.
프롬프트 편집 시 버전이 자동 변경돼 물질화 입력 해시·Eval 회귀 재실행이 구조적으로 트리거된다.
스포일러 가드 문구·금지 어휘는 중앙 소스이며 호출 지점별 복사·변형 금지.

⚠️ **지시문 금기**: "목록에 없는 인물을 만들지 말 것"류 **재사용-압력 문구 금지**
— 재사용 압력이 소유자 오귀속의 기전이다. 옳은 지시는 "확신 없으면 격리 ID로". 이 원문 프롬프트는
PRD-a PM 초안을 출발점으로 고도화한 것이다('PM 초안 → 구체화' 추적 링크 유지).
"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass


@dataclass(frozen=True)
class Prompt:
    """버전드 프롬프트 자산 — 버전은 콘텐츠 해시(수동 상수 금지)."""

    name: str
    text: str

    @property
    def version(self) -> str:
        """콘텐츠 해시(sha256 hex) — 편집 시 자동 변경(옛 버전 표기로 새 내용이 도는 것 차단)."""
        return hashlib.sha256(self.text.encode("utf-8")).hexdigest()


# 사실 추출(delta) — PRD-a PM 초안의 구체화. structured output이 스키마·닫힌 어휘를 강제하므로
# 프롬프트는 역할·근거 규율·격리 규율만 담는다(가드 문구는 중앙 소스 — 여기 원문이 정본).
EXTRACTION_DELTA = Prompt(
    name="extract.delta",
    text="""[비공개] 회차 줄거리에서 이번 회차의 새 사실(delta)을 근거 인용과 함께 추출하는 지시. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""",
)
