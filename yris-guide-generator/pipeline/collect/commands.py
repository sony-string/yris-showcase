"""collect 소유 명령 소화기 — `source_mapping_correct`(소스 매핑 미해소분의 통산화 확정).

자막 쪽 `mapping_correct`(`pipeline/subtitle/mapping.py`)와 **별개 유형**이다: 대상 테이블이
`episode_source_mapping`(collect 소유)이고 소스측 식별이 `source_key` 1값이다(TMDB는 `s{시즌}e{번호}`).
같은 유형으로 합치지 않는 이유는 자막 매핑 표면(`v_subtitle_mapping` 소비자 DTO)의 계약이 불변이어야
하기 때문이다.

소화 = 그 행의 `episode_ordinal` 확정 + `provenance=manual` 기록. 확정분은 재수집이 덮지 않고
(`put_source_mapping` 수기 우선), 다음 수집에서 매칭 0순위로 되실려 회차 제목이 그 통산에 결합된다 —
확정이 자산까지 닿는 경로가 여기서 완결된다(기록만 남기면 큐만 비고 회차명은 계속 NULL이다).

소화 실패는 **비차단**이다(계약 위반 페이로드·큐에 없는 키 = 그 명령만 미소화 잔존 + 관측 마커).
"""

from __future__ import annotations

from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from collections.abc import Callable

    from orchestration.nodes import NodeContext
    from orchestration.store import ReviewCommand

    from pipeline.collect.store import InMemoryCollectStore
    from pipeline.collect.store_pg import PostgresCollectStore

# review_command 유형 중 이 슬라이스가 소화하는 것(신설).
SOURCE_MAPPING_CORRECT = "source_mapping_correct"


def make_source_mapping_correct_digester(
    store: InMemoryCollectStore | PostgresCollectStore,
) -> Callable[[ReviewCommand, NodeContext], bool]:
    """`source_mapping_correct` 소화기 — target `{anime_id, source, source_key}` · correction `{ordinal}`.

    존재하지 않는 큐 행의 확정은 **False**(소화 실패)다: 조용히 새 행을 만들면 오타 키가 영구 매핑으로
    남고, 어드민은 확정이 반영됐다고 읽는다(교정 채널의 신뢰가 여기서 깨진다).
    """

    def _digest(command: ReviewCommand, _ctx: NodeContext) -> bool:
        target = command.target_key or {}
        correction = command.correction or {}
        anime = target.get("anime_id")
        source = target.get("source")
        source_key = target.get("source_key")
        ordinal = correction.get("ordinal")
        if anime is None or not source or not source_key or not isinstance(ordinal, int):
            return False  # 계약 위반 페이로드 = 소화 실패(비차단 잔존 — 러너가 마커)
        if isinstance(ordinal, bool):  # bool은 int의 서브클래스다 — 통산화 값이 아니다
            return False
        return store.confirm_source_mapping(int(anime), str(source), str(source_key), ordinal)

    return _digest
