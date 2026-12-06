"""게시 상태 머신 — 전이 가드(WHERE 조건)의 단일 정본.

전이는 전부 **쓰기 계약(조건부 UPDATE)의 WHERE 가드**로 강제한다 — 불법 전이는 0행(거부).
이 모듈이 가드 로직의 단일 소스이며, in-memory 어댑터·PG 어댑터(raw SQL)·migrations DDL이
**같은 조건**을 구현한다(파이썬↔SQL 발산 방지). 전이 정본 + 가드 문면.

전이표:
  draft → validated        [파이프라인 — gate①·②+검역 통과. admin 검역 해제도 draft→validated]
  validated → approved     [admin — 사람 승인(회차 일괄), NOT signal_forward_bleed]
  approved → published     [admin — 승격 워커 PutItem 후 마킹]
  published → hidden        [admin — soft-hide]
  draft/validated/approved(게시 이력 보유) → hidden [admin — 재생성 경로를 지나는 게시본의 soft-hide]
  validated/approved → draft [반려 판정 → review_command]
"""

from __future__ import annotations

from collections.abc import Callable
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from contracts.store import MaterializedViewRow

# 어드민 쓰기 계약이 노출하는 전이 target_status(파이프라인 전담 draft→validated 자동 전이 제외).
#   'validated'  = **검역 해제**(draft→validated, 게이트 통과 재확인) — admin의 유일 validated 전이.
#   'approved'   = 회차 일괄 승인(validated→approved) — 전체 원자.
#   'published'  = 승격 워커 마킹(approved→published).
#   'hidden'     = soft-hide(published→hidden).
#   'draft'      = 반려 강등(validated/approved→draft) — reject_views가 review_command와 단일 txn.

# target_status → 허용 이전 상태(from). 현재 상태가 이 집합이 아니면 0행 거부.
FROM_STATUS: dict[str, frozenset[str]] = {
    "validated": frozenset({"draft"}),  # 검역 해제
    "approved": frozenset({"validated"}),  # 일괄 승인
    "published": frozenset({"approved"}),  # 승격 마킹
    # soft-hide는 **게시본이 실재하는 뷰**를 내리는 행위다. 그 판정을 실제로 주는 값은 상태 이름이
    # 아니라 게시 시각이다: 게시된 뷰가 재생성되면 상태는 draft로 내려앉았다가 게이트 통과로
    # validated, 재승인으로 approved까지 걸어 올라가는데 그동안 게시본은 계속 서빙된다. from-status를
    # 상태 이름으로 좁히면 그 두 칸에서만 내림이 0행이 되어, 스포일러를 발견해도 내릴 수단이 없다.
    # 재생성 경로 전체를 from-status에 넣고, **게시 이력 보유**는 추가 가드가 판별한다.
    "hidden": frozenset({"published", "draft", "validated", "approved"}),
    # 반려 강등(validated/approved만. published는 hidden(soft-hide)만, published→draft 없음).
    "draft": frozenset({"validated", "approved"}),
}

# 일괄 승인만 전체 원자(요청 수 ≠ 전이 수 → 전체 롤백·빈 배열). 그 외 target은 행별 전이.
BATCH_ATOMIC_TARGETS: frozenset[str] = frozenset({"approved"})


def _guard_approve(row: MaterializedViewRow) -> bool:
    """승인 추가 가드: `NOT signal_forward_bleed`(검역 뷰는 승인 불가 — 유일한 사람-필수 해제)."""
    return not row.signal_forward_bleed


def _guard_release(row: MaterializedViewRow) -> bool:
    """검역 해제 추가 가드: `signal_forward_bleed AND gate1_passed AND gate2_passed`.

    게이트 통과 기록을 결정적으로 재확인 — 그 사이 입력 변경 등으로 통과 기록이 무효면 전이 거부
    (케이스 4). 검역 플래그가 없으면(해제 대상 아님) 이 target 자체가 무효.
    """
    return row.signal_forward_bleed and row.gate1_passed and row.gate2_passed


def _guard_hide(row: MaterializedViewRow) -> bool:
    """soft-hide 추가 가드: 게시본이 실재하는 뷰만 내릴 수 있다.

    재물질화는 뷰 상태를 draft로 내리면서 게시 시각은 보존한다(승인·게시 이력은 감사 기록이라
    물질화가 지우지 않는다). 그 뒤 그 행은 게이트 통과로 validated, 재승인으로 approved까지 걸어
    올라가는데 게시본은 그 내내 서빙된다 — 재생성 뒤에 들어온 스포일러 반려가 그 구간에서 0행이 되면
    게시본은 여전히 나가는데 내릴 수단이 없다. 그래서 판정은 상태 이름이 아니라 **게시 시각**이 준다.

    **한 번도 게시된 적 없는 뷰는 여전히 대상이 아니다**(내릴 게시본이 없다 — 내림 표시만 붙어
    재검수 흐름에서 사라진다). 게시본을 올렸으나 마킹 전에 끊긴 구간(게시 시각 없는 approved)도
    여기서는 대상이 아닌데, 그 구간은 승격 큐가 재감지해 마킹을 마치면 곧 내릴 수 있게 된다.
    """
    return row.status == "published" or row.published_at is not None


def _guard_none(_row: MaterializedViewRow) -> bool:
    return True


# target_status → 추가 가드 술어(from-status 검사 이후 적용).
EXTRA_GUARD: dict[str, Callable[[MaterializedViewRow], bool]] = {
    "validated": _guard_release,
    "approved": _guard_approve,
    "published": _guard_none,
    "hidden": _guard_hide,
    "draft": _guard_none,
}


def can_transition(row: MaterializedViewRow, target_status: str) -> bool:
    """행이 target_status로 전이 가능한지 — from-status 가드 AND 추가 가드(WHERE). 불가 = 0행.

    ⚠️ target='validated'는 여기서 **검역 해제**(admin — forward_bleed AND gates)만 판정한다.
    파이프라인의 clean 전이(draft→validated, 검역 **무**플래그)는 `can_validate_clean`이 별도 판정한다
    (같은 target status, 반대 가드 — 진입점이 다르다: 케이스 1·2 vs 케이스 3·4).
    """
    if target_status not in FROM_STATUS:
        return False
    if row.status not in FROM_STATUS[target_status]:
        return False
    return EXTRA_GUARD[target_status](row)


def can_validate_clean(row: MaterializedViewRow) -> bool:
    """파이프라인 clean 전이 가드: draft→validated, gate①·② 통과 AND forward-bleed 무플래그(케이스 1·2).

    검역 플래그가 붙은 뷰는 여기서 거부(격리 유지) — 게시는 사람 해제(promote_views target='validated')
    전까지 불가(IF forward-bleed → validated 진입 차단, draft 격리 유지).
    """
    return (
        row.status == "draft"
        and row.gate1_passed
        and row.gate2_passed
        and not row.signal_forward_bleed
    )
