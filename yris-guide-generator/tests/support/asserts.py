"""테스트 모듈 밖 assert 헬퍼 — conftest에서 register_assert_rewrite 등록(값 있는 실패 메시지).

pytest bare assert 단일(unittest.TestCase·self.assert* 금지). 이 모듈은 테스트 모듈이 아니라
헬퍼라 rewriting 등록이 없으면 값 없는 맨 AssertionError가 된다.
"""

from __future__ import annotations

from typing import TYPE_CHECKING

from orchestration.store import StepStatus

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

    from orchestration.store import StageState


def assert_all_stages_done(stage_states: Mapping[str, StageState], nodes: Sequence[str]) -> None:
    """지정 노드들의 stage 상태가 전부 done인지 단정."""
    for node in nodes:
        state = stage_states[node]
        assert state.status is StepStatus.DONE, f"{node} 단계 미완: {state.status}"


def assert_order_before(order: Sequence[str], earlier: str, later: str) -> None:
    """실행 순서에서 earlier가 later보다 앞인지 단정(DAG 선행 준수)."""
    assert earlier in order, f"{earlier} 미실행"
    assert later in order, f"{later} 미실행"
    assert order.index(earlier) < order.index(later), (
        f"선행 위반: {earlier}(#{order.index(earlier)}) 가 {later}(#{order.index(later)}) 뒤"
    )
