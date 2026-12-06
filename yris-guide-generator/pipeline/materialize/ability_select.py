"""능력표 행 선별 — 「이번 회차」 우선순위로 행 예산을 채운다(관련도 delta 상한 대신).

종전에는 관련도가 delta 8건을 고르고 행 상한이 뒤쪽(최신)만 남겨서, 이번 회차에 쓰인 능력이 밀리고
(실측 35화: 입체기동장치가 빠짐) 한 능력이 사용자 수만큼 행을 차지해 능력 수가 들쭉날쭉했다. 검수
방향(2026-09-18 확정)은 「이번 회차에 나온 능력과 그 회차 등장 인물의 능력」이다.

우선순위(전부 결정적, LLM 0):
  ① 이번 회차 delta(신규·강화)의 행 전량 — 그 행의 사용자는 그 회차에 능력을 썼으니 등장이 자명하다.
  ② 이번 회차 사용 기록(새 사실 없이 쓰인 능력)의 행 중 **등장 인물**의 행.
  ③ 남는 예산은 등장 인물이 가장 최근에 쓴 능력의 행(최근 사용 회차 내림차순).
등장 인물은 자막 근거(화자 표기·이름 언급)를 출연 대조로 레지스트리 인물에 이은 집합이다. 그 회차의
근거가 없으면(자막 부재·plain 트랙) ②·③은 인물 필터 없이 최근성으로만 채운다 — 근거가 없다고
표가 비지는 않는다.
세 순위 전부에 앞서 **사용자 게이트**가 있다: 출연 대조가 켜진 작품에서는 목록의 인물(본명·별칭 매칭)이
사용자인 행만 후보다. 능력 delta의 사용자는 LLM 자유 문자열이 인물로 민팅된 것이라 조직·당국·무명
지칭이 사용자로 선다(실측 진격거 — 「Scout Regiment」의 입체기동장치·「authorities」의 거인화 주사).
정의 문면으로 개별 인물을 요구해도 모델은 집단을 그대로 냈으므로(1화·35화 재추출 6/6) 결정적 게이트만
막는다. 정체 별칭(「여성형 거인」·「짐승 거인」)은 목록 인물의 다른 이름이라 통과한다. 사실은 그대로
남는다(챗봇 재료) — 화면 행만 거른다. 게이트 비활성(목록 부재·대조율 미달)이면 종전대로 무필터다.
"""

from __future__ import annotations

from typing import TYPE_CHECKING, Any

from pipeline.materialize.limits import ItemSelection
from pipeline.materialize.models import CANON

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

    from pipeline.materialize.models import DeltaRecord

ROWS_KEY = "rows"
USER_REF_KEY = "userEntityId"


def _rows(record: DeltaRecord) -> list[Any]:
    items = record.payload.get(ROWS_KEY)
    return items if isinstance(items, list) else []


def _user_of(row: Any) -> str:
    return str(row.get(USER_REF_KEY) or "") if isinstance(row, dict) else ""


def _eligible(record: DeltaRecord, boundary_n: int) -> bool:
    return (
        getattr(record, "lane", CANON) == CANON
        and getattr(record, "active", True)
        and not getattr(record, "score_quarantined", False)
        and record.max_episode_touched <= boundary_n
    )


def select_ability_rows(
    candidates: Sequence[DeltaRecord],
    *,
    boundary_n: int,
    usage: Mapping[str, tuple[int, ...]] | None,
    present: frozenset[str] | None,
    row_limit: int,
    known: frozenset[str] | None = None,
) -> ItemSelection:
    """경계 N 능력표의 행 선택 — 위 우선순위대로 `row_limit`까지, 결정적(같은 입력 = 같은 서명).

    반환 순서는 우선순위 순(이번 회차 → 이번 회차 사용 → 등장 인물의 최근 능력)이고 같은 순위 안에서는
    최근 사용 회차 내림차순·fold 키다. 화면 배열이 곧 이 순서다 — 이번 회차 능력이 맨 위에 선다.

    `known`은 출연 대조에 이어진 사용자 집합(사용자 게이트)이다 — None이면 게이트 비활성(무필터).
    참조 없는 행(표시명만 실린 옛 행)은 게이트 대상이 아니라 그대로 지난다.
    """
    marks = usage or {}
    pool = [d for d in candidates if _eligible(d, boundary_n)]

    def gated_rows(record: DeltaRecord) -> list[int]:
        rows = _rows(record)
        if known is None:
            return list(range(len(rows)))
        return [i for i, row in enumerate(rows) if not _user_of(row) or _user_of(row) in known]

    def used_at(record: DeltaRecord) -> tuple[int, ...]:
        return tuple(e for e in marks.get(record.fold_key, ()) if e <= boundary_n)

    def last_use(record: DeltaRecord) -> int:
        return max([record.max_episode_touched, *used_at(record)])

    def present_rows(record: DeltaRecord) -> list[int]:
        rows = _rows(record)
        if present is None:
            return gated_rows(record)
        return [i for i in gated_rows(record) if _user_of(rows[i]) in present]

    kept: dict[str, list[int]] = {}
    order: list[DeltaRecord] = []
    remaining = max(0, row_limit)

    def take(record: DeltaRecord, indices: list[int]) -> None:
        nonlocal remaining
        chosen = [i for i in indices if i not in kept.get(record.delta_id, [])][:remaining]
        if not chosen:
            return
        if record.delta_id not in kept:
            kept[record.delta_id] = []
            order.append(record)
        kept[record.delta_id].extend(chosen)
        remaining -= len(chosen)

    # ① 이번 회차 delta — 행 전량.
    for record in sorted(
        (d for d in pool if d.max_episode_touched == boundary_n),
        key=lambda d: (d.fold_key, d.delta_id),
    ):
        take(record, gated_rows(record))
    # ② 이번 회차 사용 기록 — 등장 인물의 행.
    for record in sorted(
        (d for d in pool if boundary_n in used_at(d) and d.max_episode_touched < boundary_n),
        key=lambda d: (d.fold_key, d.delta_id),
    ):
        take(record, present_rows(record))
    # ③ 등장 인물의 최근 능력 — 최근 사용 회차 내림차순.
    for record in sorted(
        (d for d in pool if d.delta_id not in kept),
        key=lambda d: (-last_use(d), d.fold_key, d.delta_id),
    ):
        if remaining <= 0:
            break
        take(record, present_rows(record))

    signature = tuple(f"{d.delta_id}#{i}" for d in order for i in kept[d.delta_id])
    return ItemSelection(
        records=tuple(order),
        kept={delta_id: tuple(sorted(indices)) for delta_id, indices in kept.items()},
        total_items=sum(len(indices) for indices in kept.values()),
        signature=signature,
    )


def gated_users(
    candidates: Sequence[DeltaRecord], *, boundary_n: int, known: frozenset[str] | None
) -> tuple[str, ...]:
    """사용자 게이트가 이 경계에서 떨어뜨린 사용자(정렬·중복 없음) — 관측 재료(조용한 드롭 금지).

    선택과 같은 후보 풀(≤N·캐논·미격리)을 본다. 게이트 비활성이면 빈 값이다.
    """
    if known is None:
        return ()
    dropped = {
        _user_of(row)
        for record in candidates
        if _eligible(record, boundary_n)
        for row in _rows(record)
        if _user_of(row) and _user_of(row) not in known
    }
    return tuple(sorted(dropped))
