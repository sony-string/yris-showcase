"""정지 사유 enum — delta층 6종·뷰층 5종(소유 · 문면 그대로).

이 슬라이스가 정지 사유 enum의 **정본**이다. 소비자(repair· enrich)는 로컬
Protocol에 동일 값을 쓰고 통합 시 이 모듈로 치환한다(각 슬라이스 "통합 시 치환 —" 마커).

**값 선택 규칙은 여기(계약 고정), 지휘는 소비자 소관**:
  - `pass`          = 심판 합격
  - `round0_unsafe` = 0라운드 원본이 안전 검사(중앙 union) 실패 — 수리 없이 즉시 정지
  - `rejected_unsafe` = 재생성분이 안전 검사 실패 — 그 라운드에서 정지
  - `no_progress`   = 직전 라운드 finding 집합이 부분집합으로도 감소하지 않음 — 상한 전 조기 정지
  - `k_reached`     = 재작성 상한(K·K_view) 소진에도 불합격
  - `judge_unavailable` = **심판이 판정을 내지 못했다**(재호출 상한까지 호출·파싱 전부 실패) — 즉시 정지

`judge_unavailable`이 따로 서는 이유는 나머지 넷과 **원인의 종류가 다르기** 때문이다. 넷은 전부
「산출을 봤고 이런 판단을 했다」인데 이것은 「보지 못했다」다. 종전에는 이 상태가 무판정 불합격 →
빈 지적 → 빈 지적끼리 비교 → `no_progress`로 접혀, **인프라 장애가 내용 판정으로 위장**됐다
(실측: 채점 티어 모델이 429로 막힌 런에서 delta 판정 8건 전부 `no_progress`·findings=[]·
confidence=0. 검수자가 기록만 보고는 「지적이 안 줄었다」로 읽는다). 운영에서 서버 로그를 붙들고
보지 않아도 원인이 갈리려면, 그 사실이 **판정 기록의 값**으로 남아야 한다.

**뷰층은 안전 2종(round0_unsafe·rejected_unsafe) 발급 불가**(뷰층 심판은
편집 품질만, 안전은 게이트 권위). 무판정은 두 층 모두 발급한다 — 심판이 죽는 것은 층을 가리지 않는다.
enum = TEXT+CHECK + 코드 검증 병행(전역 확정).
"""

from __future__ import annotations

from enum import Enum

from harness.vocab import Layer


class StopReason(str, Enum):
    """delta층 정지 사유 6종(문면 그대로 — 로컬 Protocol 정합)."""

    PASS = "pass"  # 심판 합격
    K_REACHED = "k_reached"  # 재작성 상한 소진에도 불합격
    REJECTED_UNSAFE = "rejected_unsafe"  # 재생성분 안전 검사 실패 — 그 라운드 정지
    NO_PROGRESS = "no_progress"  # finding 집합 미감소 — 상한 전 조기 정지
    ROUND0_UNSAFE = "round0_unsafe"  # 0라운드 원본 안전 검사 실패 — 즉시 정지
    JUDGE_UNAVAILABLE = "judge_unavailable"  # 심판 무판정(호출·파싱 전부 실패) — 즉시 정지


class ViewStopReason(str, Enum):
    """뷰층 정지 사유 5종(안전 2종 제외). K_view 소진 = k_reached + needs-human 신호."""

    PASS = "pass"  # 심판 합격
    K_REACHED = "k_reached"  # 재시도 상한(K_view) 소진에도 불합격
    NO_PROGRESS = "no_progress"  # finding 집합 미감소 — 상한 전 조기 정지
    JUDGE_UNAVAILABLE = "judge_unavailable"  # 심판 무판정(호출·파싱 전부 실패) — 즉시 정지
    # 잔여 지적 전부가 **수리 도구가 원리적으로 못 받는 것**뿐 — 사람 몫으로 남기고 종결한다.
    # no_progress(고쳤는데 안 줄었다)·k_reached(상한 소진)와 원인의 종류가 다르다: 이 정지는
    # 「수리 대상이 아니다」라는 판정이고, 그 라운드에 성공한 다른 수리는 채택된다(수리 불가
    # 지적 하나가 성공한 수리까지 폐기시키던 자리를 닫는다). needs-human은 참이다.
    UNREPAIRABLE = "unrepairable"


# 심판이 **산출을 보지 못한** 정지 사유 — 내용 판정 4종과 원인의 종류가 다르다.
# 검수·운영 질의가 「품질 문제」와 「인프라 장애」를 가르는 축이라 이름을 하나 둔다.
JUDGE_UNAVAILABLE: str = StopReason.JUDGE_UNAVAILABLE.value


# ── 안전 판정 정지 사유(중앙 union 소비의 결정적 검사분 — 뷰층 발급 불가) ──
SAFETY_STOP_REASONS: frozenset[str] = frozenset(
    {StopReason.ROUND0_UNSAFE.value, StopReason.REJECTED_UNSAFE.value}
)

# ── 층별 허용 정지 사유 집합(CHECK·코드 검증 병행) ──────────
DELTA_STOP_REASONS: frozenset[str] = frozenset(r.value for r in StopReason)
VIEW_STOP_REASONS: frozenset[str] = frozenset(r.value for r in ViewStopReason)

# quality_review.stop_reason CHECK 제약의 값 우주(delta ∪ view — unrepairable은 뷰층 전용이라
# 어느 쪽도 상대의 상위집합이 아니다).
ALL_STOP_REASONS: frozenset[str] = DELTA_STOP_REASONS | VIEW_STOP_REASONS


def allowed_stop_reasons(layer: Layer | str) -> frozenset[str]:
    """층에서 발급 가능한 정지 사유 집합(뷰층은 안전 2종 배제)."""
    return DELTA_STOP_REASONS if Layer(layer) is Layer.DELTA else VIEW_STOP_REASONS


def ensure_stop_reason(layer: Layer | str, value: str) -> str:
    """정지 사유가 그 층에서 발급 가능한지 검증(뷰층 안전 2종 발급 = 계약 위반 차단).

    반환 = 정규 값 문자열. 위반 = ValueError(무판정·계약 위반 유입 방어 — CHECK 병행).
    """
    allowed = allowed_stop_reasons(layer)
    if value not in allowed:
        layer_name = Layer(layer).value
        msg = f"{layer_name}층 발급 불가 정지 사유: {value!r} (허용 {sorted(allowed)})"
        raise ValueError(msg)
    return value
