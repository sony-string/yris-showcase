"""자막 줄거리 운영 설정 — `[profiles.<p>.subtitle_synopsis]` 절과 모델 배정 요구.

자막 사용이 켜진 작품에서만 쓰는 설정이라 절이 없어도 설정 로드는 거부하지 않는다(그 단계를 안 쓰는
모든 설정 파일이 한꺼번에 거부되지 않게). 대신 자막 사용 작품을 조립할 때 절과 두 모델 배정
(`subtitle_synopsis`·`subtitle_verify`)이 다 있어야 한다 — 하나라도 없으면 조립이 거부한다
(`missing_synopsis_assignment` → `pipeline.production`). 코드 기본값으로 대신 돌지 않는다.

절이 **있으면** 키 전량이 명시돼야 한다 — 일부만 적힌 절을 기본값으로 메우면 어떤 값으로 돌았는지가
설정 파일에서 안 보인다.
"""

from __future__ import annotations

from collections.abc import Mapping
from dataclasses import dataclass
from typing import Any

from orchestration.errors import JobRejected

SECTION = "subtitle_synopsis"
# 모델 배정 키(잡 설정 `models`·`providers`) — 줄거리·재작성은 줄거리 모델, 문장 검증은 검증 모델.
SYNOPSIS_MODEL_ROLE = "subtitle_synopsis"
VERIFY_MODEL_ROLE = "subtitle_verify"
SYNOPSIS_MODEL_ROLES = (SYNOPSIS_MODEL_ROLE, VERIFY_MODEL_ROLE)

_POSITIVE_INT_KEYS = ("rewrite_rounds", "min_sentences", "max_attempts_per_input", "call_retry_k")
_NON_NEGATIVE_INT_KEYS = ("context_rows",)
_RATIO_KEY = "drop_signal_ratio"


@dataclass(frozen=True)
class SynopsisConfig:
    """자막 줄거리 단계 운영 값(잡 설정 주입 — 감사).

    - `rewrite_rounds`         : 결함 문장 재작성 라운드 상한. 한도 뒤 남은 결함 문장은 버린다(가리지 않는다).
    - `min_sentences`          : 남은 문장이 이보다 적으면 그 회차를 격리한다(빈약한 줄거리로 추출하지 않게).
    - `drop_signal_ratio`      : 버린 문장 비율이 이를 넘으면 통과시키되 검수 신호를 남긴다(얇은 가이드가
                                 조용히 나가지 않게).
    - `max_attempts_per_input` : 같은 입력 해시로 실패한 시도 상한 — 넘으면 콜 없이 직전 사유로 격리한다
                                 (같은 입력으로 같은 실패에 매 잡 돈을 쓰지 않게).
    - `call_retry_k`           : 줄거리·검증 콜의 파싱·전송 실패 재호출 횟수.
    - `context_rows`           : 검증기에 보일 인용 줄 앞뒤 렌더 줄 수.
    """

    rewrite_rounds: int
    min_sentences: int
    drop_signal_ratio: float
    max_attempts_per_input: int
    call_retry_k: int
    context_rows: int


def build_synopsis_config(doc: Mapping[str, Any], profile: str) -> SynopsisConfig | None:
    """파싱된 config 문서의 활성 프로파일에서 절을 읽는다. 절이 없으면 None(자막 모드 미설정)."""
    profiles = doc.get("profiles")
    if not isinstance(profiles, dict) or profile not in profiles:
        raise JobRejected(f"활성 프로파일 부재: {profile!r}")
    body = profiles[profile]
    section = body.get(SECTION) if isinstance(body, dict) else None
    if section is None:
        return None
    if not isinstance(section, dict):
        raise JobRejected(f"프로파일 {profile!r} [{SECTION}] 형식 오류")

    values: dict[str, int] = {}
    for key in (*_POSITIVE_INT_KEYS, *_NON_NEGATIVE_INT_KEYS):
        value = section.get(key)
        floor = 1 if key in _POSITIVE_INT_KEYS else 0
        if not isinstance(value, int) or isinstance(value, bool) or value < floor:
            need = "양의 정수" if floor else "0 이상 정수"
            raise JobRejected(f"프로파일 {profile!r} {SECTION}.{key} 결손/무효({need} 필요)")
        values[key] = value
    ratio = section.get(_RATIO_KEY)
    if isinstance(ratio, bool) or not isinstance(ratio, (int, float)) or not 0 < ratio < 1:
        raise JobRejected(f"프로파일 {profile!r} {SECTION}.{_RATIO_KEY} 결손/무효(0 초과 1 미만 실수)")
    unknown = sorted(set(section) - set(values) - {_RATIO_KEY})
    if unknown:
        # 오타 키를 조용히 무시하면 의도한 값이 아니라 다른 값으로 돈다.
        raise JobRejected(f"프로파일 {profile!r} {SECTION} 모르는 키: {unknown}")
    return SynopsisConfig(drop_signal_ratio=float(ratio), **values)


def missing_synopsis_assignment(models: Mapping[str, str], config: SynopsisConfig | None) -> list[str]:
    """자막 사용 작품을 조립하기 전에 빠진 것 — 두 모델 배정과 운영 절. 빈 목록이면 조립 가능."""
    missing = [f"models.{role}" for role in SYNOPSIS_MODEL_ROLES if not models.get(role)]
    if config is None:
        missing.append(f"[{SECTION}]")
    return missing
