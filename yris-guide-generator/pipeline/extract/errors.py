"""추출·정합 예외 — 파싱/의미 검증 실패 계열(파싱·검증 실패 정책).

structured output이 못 잡는 의미 검증(라인 인용 실재·entity_id 네임스페이스·근거 없는 빈 delta)과
스키마 위반을 구분한다. 둘 다 결정적 재호출 K회 후에도 남으면 그 (회차×블록)만 격리(비차단·마커·
경보 — 빈 delta '성공' 금지). 예외 메시지는 진단 문자열만(원문 유입 금지).
"""

from __future__ import annotations


class ExtractionError(Exception):
    """추출 계열 기저 예외."""


class SchemaViolation(ExtractionError):
    """structured output 스키마 위반 — reasoning-후-답변 순서·닫힌 어휘·필수 필드·타입(QC-3).

    `problems` = 재시도 콜에 싣는 **모델이 읽을 거부 사유** 문장들(항목 이름·주제어·고치는 법). 비어
    있으면 재시도는 진단 메시지 한 줄을 싣는다. `delta_count` = 거부된 응답에 들어 있던 delta 수(모르면
    None) — 거부 사유를 받은 재시도가 사실을 버리고 「사건 없음」으로 빠지는지 가리는 재료다.
    """

    def __init__(self, message: str = "", problems: tuple[str, ...] = ()) -> None:
        super().__init__(message)
        self.problems = problems
        self.delta_count: int | None = None
        # 거부된 응답의 항목 요지(이름·종류) — 재시도가 지적 밖 사실까지 버리지 않게 목록으로 되돌려준다.
        self.rejected_items: tuple[str, ...] = ()


class ContinuationViolation(SchemaViolation):
    """지목↔종류 정합 위반(주제 키 블록) — 한 응답의 위반을 모두 모아 한 번에 알리려고 가른다."""


class GroundingViolation(ExtractionError):
    """의미 검증 실패 — 라인 인용 부재/불일치(모델 사전지식 의심)·근거 없는 delta."""


class LlmCallError(ExtractionError):
    """LLM 호출 실패(타임아웃·API 에러·빈 응답) — fake 경계로도 재현(실패 경로)."""
