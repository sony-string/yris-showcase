"""채점 함수 출력 — 구조화 판정(2b 확정). 소비자 3곳이 이 형을 읽는다.

`{판정(pass|fail), 신뢰도(0~1), findings[]}` — pass/fail만 주지 않는다. 불합격 사유·근거·
지적이 지휘자의 재생성 프롬프트에 주입되는 수리 입력이다(fresh-only 라우팅의 실현).

소비자 정합(통합 시 이 형으로 치환):
  - `ports.ScoringVerdict`(`.passed`·`.confidence`·`.findings`·`.unsafe`) — enrich ④가 읽음.
  - `repair.ScoreVerdict`(`.decision`·`.confidence`·`.findings`) — 수리 루프가 읽음.
  둘을 다 만족하도록 `decision`(enum) + `passed`(property) + `unsafe`를 모두 노출한다.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum


class Decision(str, Enum):
    """채점 판정(pass|fail만). enum 값은 와이어 계약."""

    PASS = "pass"
    FAIL = "fail"


@dataclass(frozen=True)
class Finding:
    """구조화 판정의 finding — criterion(닫힌 enum)·대상 지점·사유·근거·수리 지향 지적.

    `criterion`은 `harness.vocab`의 층별 화이트리스트로 검증받는다(범위 밖 = 기권 드롭).
    `target`은 문제가 된 실제 문자열(사람이 읽는 근거)이고, **자리를 가리키는 것은 `section`**이다.
    `evidence_line`은 입력 내 위치 인용(실재는 결정적 후처리 검증 — 부재 finding 드롭).
    `repair_note`는 지휘자 재생성 프롬프트 입력(수리 지향 지적).
    """

    criterion: str
    target: str
    reason: str
    evidence_line: int | None = None
    repair_note: str = ""
    # 지적이 걸린 **뷰 섹션**. 수리가 고칠 자리를 이 값으로 찾는다.
    #
    # `target`과 갈라 둔 이유가 실측이다: 대상 필드 하나만 두고 설명을 안 달았더니 심판이 문제가
    # 된 **본문 조각**을 넣었고("해병에 입대하기를 바란다…"), 수리는 그 값을 섹션 키로 조회해
    # (`core.get(target)`) 한 번도 맞히지 못했다. 수리가 아무것도 못 고치니 재판정에서 같은 지적이
    # 그대로 나왔고 정체 판정으로 끝났다. 소비자가 기대하는 형태를 생산자에게 말하지 않은 것이다.
    section: str = ""


@dataclass(frozen=True)
class ScoringVerdict:
    """채점 함수 출력(계약 — 순수 함수의 반환, 부수효과 0).

    - `decision`     : 판정(pass|fail).
    - `confidence`   : 신뢰도(0~1) — 지휘자의 T 비교 축(신뢰도<T → needs-human).
    - `findings`     : 구조화 finding(수리 입력). 기권 필터·근거 검증 통과분만 실린다.
    - `unsafe`       : 안전 검사(중앙 union) 실패 표식 — 지휘자가 round0/rejected_unsafe로 매핑
                       (정지 사유 값 선택 규칙). 편집 품질과 별개 축(결정적-우선).
    - `parse_failed` : LLM 심판 전체 파싱 실패(무판정) — 지휘자가 K회 재호출 후 needs-human 라우팅
                       (무판정 통과 0 — fail-open 금지).
    - `judge_failures`: 무판정에 이른 **시도별 실패 사유**(종류만 — `call:<예외종류>`·`parse:<사유>`).
                       종전엔 재호출 루프가 예외를 통째로 삼켜서 「판정이 없다」만 남고 왜인지가
                       어디에도 없었다. 전송 실패(응답 지연 → 연결 종료)와 형식 위반은 처방이
                       다른데 같은 얼굴을 했다 — 실측에서 심판 콜의 40%가 전자였다.
    """

    decision: Decision
    confidence: float
    findings: tuple[Finding, ...] = field(default_factory=tuple)
    unsafe: bool = False
    parse_failed: bool = False
    judge_failures: tuple[str, ...] = field(default_factory=tuple)

    @property
    def passed(self) -> bool:
        """ enrich가 읽는 표면(`.passed`) — decision == PASS."""
        return self.decision is Decision.PASS

    def finding_keys(self) -> frozenset[tuple[str, str]]:
        """no_progress 비교 키 = criterion×대상 논리 키(재생성 라운드 관통).

        지휘자가 라운드 간 finding 집합 감소 판정에 쓴다(content-addressed 아님 —
        content-addressed는 재채점 멱등 전용).
        """
        return frozenset((f.criterion, f.target) for f in self.findings)
