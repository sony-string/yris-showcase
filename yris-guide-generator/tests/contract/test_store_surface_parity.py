"""계약 포트 어댑터 표면 일치 — 프로토콜의 모든 표면을 두 구현이 빠짐없이 갖는가.

존재 이유(실측 사고): 워커 병렬 작업에서 한쪽이 프로토콜에 읽기 표면 2종을 더했는데 같은 시기에
다른 쪽이 신설한 프로덕션 어댑터에는 그 표면이 없었다. 프로토콜이 구조 검사 대상이 아니고 표면
일치를 단정하는 테스트도 없어, 게이트 전량 초록인 채 프로덕션만 그 표면을 못 읽는 상태가 됐다 —
SQL 뷰는 있는데 부르는 메서드가 없으니 어드민 화면에는 영원히 빈 자리다. 이 테스트가 그 부류의
공백을 어댑터 추가·표면 추가 양방향에서 잡는다.

시그니처의 파라미터 이름까지 대조한다 — 이름이 갈리면 키워드 호출부가 한쪽 어댑터에서만 깨진다.

게시본 스토어 포트(`PromotionTarget`)도 같은 대조를 받는다. 그쪽은 결정적 대역과 실 어댑터가 서로
다른 저장소(프로세스 메모리 / DynamoDB)를 상대하므로 표면이 갈려도 결정적 게이트는 전량 초록인 채
프로덕션만 그 표면을 못 쓴다 — 삭제 채널처럼 **내림의 실효가 걸린 표면**에서는 그 발산이 곧
"내렸는데 계속 서빙된다"가 된다.
"""

from __future__ import annotations

import inspect

import pytest
from contracts.promotion import BotoDynamoTarget, InMemoryDynamoTarget, PromotionTarget
from contracts.store import ContractStore
from contracts.store_memory import InMemoryContractStore
from contracts.store_pg import PostgresContractStore
from pipeline.materialize.ports import ViewStore
from pipeline.materialize.store_pg import PostgresViewStore
from pipeline.store_bridge import InMemoryViewStore

# 하한은 **수집이 깨졌는지**를 잡는 값이라 표면 수와 함께 움직인다 — 늘 때 올리고, 표면을 의도적으로
# 내릴 때만 내린다. 옛 하한에 머물면 프로토콜 절반이 사라져도 대조가 통과한다(그 순간 이 파일은
# 아무것도 지키지 않는다).
_PORTS = (
    # 42 → 41: 곡 해설 축 폐기(0126)로 describe_song 표면이 의도적으로 내려갔다.
    (ContractStore, (InMemoryContractStore, PostgresContractStore), 41),
    (PromotionTarget, (InMemoryDynamoTarget, BotoDynamoTarget), 4),
    # 뷰 저장 슬롯도 같은 대조를 받는다. 이 포트의 표면은 **재물질화 판별이 읽는 값**이라, 한쪽
    # 어댑터에만 붙으면 결정적 게이트는 초록인 채 프로덕션에서만 재생성이 조용히 0이 된다
    # (어드민에게는 명령이 처리된 것으로 보이는데 뷰는 옛것 그대로다). 판 축이 붙은 뒤로는 같은
    # 발산이 "되돌릴 판이 프로덕션에만 안 남는다"로도 나온다.
    # 5 → 13: 카드 출처 곁표 세 표면(쓰기·번역 옮겨 싣기·진단 읽기)이 붙으며 하한을 실제 표면 수로 올린다.
    (ViewStore, (InMemoryViewStore, PostgresViewStore), 13),
)
_PORT_IDS = ["contract-store", "promotion-target", "view-store"]


def _protocol_surface(protocol: type) -> list[str]:
    return [
        name for name, member in vars(protocol).items() if not name.startswith("_") and callable(member)
    ]


def _surface_params(owner: type, name: str) -> list[str]:
    return [p for p in inspect.signature(getattr(owner, name)).parameters if p != "self"]


@pytest.mark.parametrize(("protocol", "adapters", "minimum"), _PORTS, ids=_PORT_IDS)
def test_the_protocol_surface_is_not_empty(
    protocol: type, adapters: tuple[type, ...], minimum: int
) -> None:
    # 수집 방식이 깨져 빈 목록이 되면 아래 대조가 공허하게 통과한다 — 그 경로를 막는다.
    assert len(_protocol_surface(protocol)) >= minimum
    assert adapters  # 대조 대상이 비면 같은 이유로 공허해진다.


@pytest.mark.parametrize(("protocol", "adapters", "minimum"), _PORTS, ids=_PORT_IDS)
def test_every_protocol_surface_exists_on_both_adapters(
    protocol: type, adapters: tuple[type, ...], minimum: int
) -> None:
    for adapter in adapters:
        missing = [
            name for name in _protocol_surface(protocol) if not callable(getattr(adapter, name, None))
        ]
        assert not missing, f"{adapter.__name__}에 없는 표면: {missing}"


@pytest.mark.parametrize(("protocol", "adapters", "minimum"), _PORTS, ids=_PORT_IDS)
def test_surface_parameter_names_match_the_protocol(
    protocol: type, adapters: tuple[type, ...], minimum: int
) -> None:
    for adapter in adapters:
        for name in _protocol_surface(protocol):
            assert _surface_params(adapter, name) == _surface_params(protocol, name), (
                f"{adapter.__name__}.{name} 시그니처가 프로토콜과 다르다"
            )
