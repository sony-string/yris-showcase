"""루브릭 버전 = 해시(심판 프롬프트 전체 + 퓨샷) + 퓨샷 적층.

느린 루프 가드레일:
  - 퓨샷 적층: **블록당 최대 3개·순서 고정** + 퓨샷 가드 문구.
  - **루브릭 버전 = 해시(심판 프롬프트 전체 + 퓨샷)** → 편집 시 옛 채점 자동 무효화.

해시는 스캐폴드 `orchestration.hashing.input_hash`(정규 직렬화 sha256)를 재사용한다 — 별도 해시
유틸 신설 금지(공통 모듈 신설 금지). 심판 프롬프트 **원문·퓨샷 데이터는 ai/ 레포 소유** —
이 모듈은 해시·적층 **규약**만 강제한다(위치·버전 규약).
"""

from __future__ import annotations

from collections.abc import Sequence

from orchestration.hashing import input_hash

# 퓨샷 가드 문구(프롬프트에 반드시 포함, 과적합 방지). 해시에도 포함돼 규약 이탈을 감지.
FEWSHOT_GUARDRAIL = """[비공개] 심판 퓨샷 예시의 해석 범위를 정하는 가드 문구. 공개 저장소에서는 프롬프트 본문을 제외했습니다."""

# 블록당 퓨샷 상한(순서 고정).
MAX_FEWSHOT_PER_BLOCK = 3


def stack_fewshot(
    examples: Sequence[str], *, max_count: int = MAX_FEWSHOT_PER_BLOCK
) -> tuple[str, ...]:
    """퓨샷 적층 — 블록당 최대 N개·순서 고정. 초과분은 앞에서 자른다(순서 보존)."""
    return tuple(examples[:max_count])


def rubric_hash(prompt_text: str, fewshot: Sequence[str]) -> str:
    """루브릭 버전 = 해시(심판 프롬프트 전체 + 퓨샷 + 가드 문구) — 프롬프트는 중앙 버전드 자산.

    프롬프트나 퓨샷 한 글자라도 바뀌면 해시가 바뀌어 옛 채점이 자동 무효화된다(홀드아웃 재채점
    트리거의 권위 — 회귀 게이트). 가드 문구를 해시에 포함해 문구 누락도 버전 변경으로 감지.
    """
    return input_hash(
        {
            "prompt": prompt_text,
            "fewshot": list(fewshot),
            "guardrail": FEWSHOT_GUARDRAIL,
        }
    )
