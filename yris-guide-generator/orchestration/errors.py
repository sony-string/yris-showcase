"""오케스트레이션 예외 계층.

CLI 엔트리(종료 코드)와 러너가 구분하는 실패 축:
  - `JobRejected`      : 잡을 시작하지 않고 명시 거부(빈 실행 금지). anime_id 유효 →
                         `pipeline_job` `failed` 행 기록 대상. anime_id 무효 → 행 없이 경보+비0.
  - `ParameterInvalid`: argv/env 파싱·형식 검증 실패(계약). anime_id 무효/누락은
                         `anime_id_valid=False`로 구분(행 없이 경보+비0 종료).
  - `JobBlocked`       : 차단형 종료 조건 미달·격리율 전환으로 런 정지(잡 `failed` 마킹).
  - `IllegalTransition`: 불법 잡 상태 전이 시도(전이 가드 위반).
  - `Fenced`           : 자기 잡 행이 더는 `running`이 아님(자기 치유·취소) — 즉시 중단.
"""

from __future__ import annotations


class OrchestrationError(Exception):
    """이 슬라이스 예외의 루트."""


class ParameterInvalid(OrchestrationError):
    """RunTask 파라미터 파싱·형식 검증 실패."""

    def __init__(
        self,
        reason: str,
        *,
        anime_id_valid: bool,
        anime_id: int | None = None,
        job_type: object | None = None,
        requested_by: str | None = None,
    ) -> None:
        super().__init__(reason)
        self.reason = reason
        # anime_id가 형식상 유효(파싱 가능)한지 — 실패 기록 형태를 가른다.
        self.anime_id_valid = anime_id_valid
        # anime_id 유효 시 failed 행 기록에 쓰는 파싱된 컨텍스트(가능한 만큼).
        self.anime_id = anime_id
        self.job_type = job_type
        # 발주자 — 거부된 제출도 누가 냈는지가 감사 대상이다(잘못 낸 잡이 기록에서 익명이 되면
        # 「아무도 안 낸 실패」가 쌓인다). 파싱 전 단계라 형식 검증은 공백 접기까지다.
        self.requested_by = requested_by


class JobRejected(OrchestrationError):
    """잡을 시작하지 않고 명시 거부(config 결손·미온보딩·활성 잡 중복 등)."""

    def __init__(self, reason: str) -> None:
        super().__init__(reason)
        self.reason = reason


class JobBlocked(OrchestrationError):
    """차단형 종료 조건 미달·격리율 전환 임계 초과로 런 정지(잡 `failed`)."""

    def __init__(self, reason: str, *, node: str) -> None:
        super().__init__(reason)
        self.reason = reason
        self.node = node


class IllegalTransition(OrchestrationError):
    """불법 잡 상태 전이 시도."""


class Fenced(OrchestrationError):
    """자기 잡 행이 더는 `running`이 아님(fencing — 구 프로세스 부활 차단)."""
