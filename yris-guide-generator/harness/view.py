"""뷰층 심판 — whole_view 채점 + 교대 호출 소비자 계약(task 3).

뷰층 심판은 delta층과 **같은 순수 채점 함수**(`harness.scoring.HybridScorer`)의 `view`/`whole_view`
디스패치다. 뷰 criterion = **요약 충실성·번역 품질·조립 일관성·recap**(harness.vocab.ViewCriterion).
**충실성 = 입력 delta/원문 뷰 대비**(소스 대비 검사 — 소스 자체 진위는 범위 밖, 경계선):
소스-부재 필터(context `source_index`)가 소스에 없는 지적을 드롭한다.

**소비자 계약(materialize — 교대 호출, 확정)**:
  - materialize가 **심판 ↔ 자기 도구(localize 번역기·블록요약 compaction) 교대 호출을 지휘**한다.
    이 슬라이스는 순수 채점 함수만 제공(지휘는).
  - **재시도 상한 K_view = 잡 설정**(delta층 K=2 고정과 달리 잡 설정, 기본 보수).
  - **정지 어휘 = `pass`·`k_reached`·`no_progress` 3종**(안전 2종 발급 불가 — 편집 품질만, 안전은
    게이트 권위). 뷰층 채점에는 안전 union을 주입하지 않는다(unsafe 발생 경로 차단).
  - **상한(K_view) 도달 = `k_reached` + needs-human 신호**(→ `signal_harness`, 스탬프).
  - **판정 영속 =**(기록 헬퍼 `harness.quality_review` 사용 — 기록 실행은 지휘자).
"""

from __future__ import annotations

from collections.abc import Mapping
from typing import Any

from harness.scoring import HybridScorer
from harness.verdict import ScoringVerdict


def score_view(
    scorer: HybridScorer, *, target: Mapping[str, Any], context: Mapping[str, Any]
) -> ScoringVerdict:
    """뷰층 심판 1콜(whole_view — 뷰당 1콜 콜 예산). 안전 미주입 스코어러 전제(안전 발급 불가).

    `context["source_index"]`가 충실성 소스-부재 필터 재료다(충실성 = 소스 대비).
    """
    return scorer.score(layer="view", mode="whole_view", target=target, context=context)
