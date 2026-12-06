"""승인 승계 판정 — 재물질화 뷰의 approved 자동 승계 / 강등 (a/b/c · 케이스 9~11).

판정 = 재물질화 뷰의 **변경 원인 provenance**(사람 해소분인가) + **위험 신호 6종 재평가**.
- 전부 사람 해소분(직접 promote delta·해제한 검역·승인한 반려 수정) AND 새 신호 0 → **자동 승계**.
- 새 위험 신호 1건+ → `draft` 강등(재검토 — 실패 방향 항상 과차단).
- 변경 원인에 사람 미검토분(프롬프트/모델 교체 등 전면 재물질화) → **승계 불가·재승인 요구**.
- 원인이 하나도 없음(원인 미상)·직전 대표 판이 사람 수정본인 기계 산출 → 같은 자리(승계 불가).
- 번역 뷰의 원천 상태 갈래(원어 승인 상속)는 원어 대표 판이 사람 수정본이면 닫힌다.

상류 산출(delta provenance·새 신호)은 **픽스처 주입**(실행 결합 금지). 이 모듈은
그 판정 입력 위의 결정적 로직만 소유한다.
"""

from __future__ import annotations

from dataclasses import dataclass
from enum import Enum

from contracts import enums

# 사람 해소분으로 인정되는 변경 원인: 직접 promote delta(enriched-manual)·
# 승인한 반려 수정(corrected)·해제한 검역(quarantine-release)·승인한 반려 수정 라우팅(rejection-fix)·
# **메타 수기 교정**(계약 ④ — 즉시 UPDATE라 명령 행이 없다. 교정 마커가 명령의 자리를 대신하며,
# 파급(로스터 재유도·재물질화 해당분)은 다음 증분 잡이 수행한다)·
# **공개 회차 앞당김**(reveal-unmask — 어드민이 저장으로 그 이름의 가림을 푼 것. 늦춤 reveal-mask는 게시본에
# 새 가림이 생기는 바뀜이라 사람 해소가 아니다).
HUMAN_RESOLVED_KINDS: frozenset[str] = frozenset(
    {
        "enriched-manual",
        "corrected",
        "quarantine-release",
        "rejection-fix",
        "meta-correction",
        "reveal-unmask",
    }
)

# 번역 뷰의 「원어 따라 승인」 갈래를 닫는 그 뷰 원인 — 공개 회차 늦춤(reveal-mask)은 게시본에 새 가림이
# 생기는 바뀜이라 한국어 판도 재승인이어야 한다. 한국어 표기만 가진 이름을 늦추면 원어는 그대로 승인을 잇고
# 번역에만 이 원인이 서므로, 원어 상태만 보는 갈래가 그것을 덮지 못하게 한다. 다른 기계 원인은 지금처럼 원어를
# 따른다.
SOURCE_BRANCH_CLOSING_KINDS: frozenset[str] = frozenset({"reveal-mask"})

# **소화된 사람 명령 축**(승계 절 · 케이스 31): 재물질화의 변경 원인이 `review_command` 유래일
# 때 그 성분을 `command:<command_type>`으로 적는다. 명령은 쓰기 계약 ②로만 생기고 actor_name가 필수라
# **전부 사람 판정분**이다 — 유형을 지우고 한 값으로 뭉개지 않는 이유는 승계 감사에서 "무엇이
# 승계를 정당화했나"가 남아야 하기 때문이다((a) 축의 명령 성분).
COMMAND_CAUSE_PREFIX = "command:"

# 승계 판정 대상이 되는 **재물질화 직전 상태**. 사람이 이미 승인한 뷰라는 것이 승계의 전제이므로
# 승인 이후 단계인 published도 포함한다 — 정상 운영에서 뷰 대다수는 approved가 아니라 published에
# 머물고, published를 빼면 링크 승인·회차명 교정 같은 데이터-only 변경마저 전건 재승인을 부른다
# (자동 승계가 없애려던 바로 그 부담이다). 재게시 대기 상태는 두 경우 모두 approved다: 게시본은
# 승격 워커가 새 payload를 올려야 갱신되고, 그때까지 직전 게시본이 계속 서빙된다.
# hidden·draft·validated는 대상이 아니다 — 내려진 뷰나 아직 승인받지 못한 뷰를 승계로 되살리면
# 사람 판정을 건너뛴 게시가 된다.
SUCCEEDABLE_PRIOR_STATUSES: frozenset[str] = frozenset({"approved", "published"})


@dataclass(frozen=True)
class ChangeCause:
    """재물질화 변경 원인 1건. `kind` = delta provenance · 사람 행위 · 소화된 명령(`command:<유형>`)."""

    kind: str
    human_resolved: bool

    @classmethod
    def from_kind(cls, kind: str) -> ChangeCause:
        """kind 문자열에서 사람 해소 여부를 분류(HUMAN_RESOLVED_KINDS + 명령 축 접두).

        명령 축은 **어휘 안의 유형일 때만** 사람 해소분이다 — 접두만 보고 통과시키면 `command:` 를
        붙인 임의 문자열이 승계를 열어버린다.
        """
        if kind.startswith(COMMAND_CAUSE_PREFIX):
            command_type = kind[len(COMMAND_CAUSE_PREFIX) :]
            return cls(kind=kind, human_resolved=command_type in enums.COMMAND_TYPES)
        return cls(kind=kind, human_resolved=kind in HUMAN_RESOLVED_KINDS)


def command_cause(command_type: str) -> ChangeCause:
    """소화된 사람 명령 1건을 변경 원인으로 환산한다(귀속 — 케이스 31).

    어휘 밖 유형은 거부한다: 알 수 없는 문자열을 사람 해소분으로 통과시키면 승계 판정이 열린다
    (게이팅 회귀 방향 — 사람 미검토분 게시 0이 이 슬라이스의 단정이다).
    """
    enums.require(command_type, enums.COMMAND_TYPES, "command_cause.command_type")
    return ChangeCause(kind=f"{COMMAND_CAUSE_PREFIX}{command_type}", human_resolved=True)


@dataclass(frozen=True)
class SuccessionInput:
    """승계 판정 입력(픽스처 주입)."""

    prior_status: str  # 재물질화 전 상태(사람 승인을 통과한 approved·published만 승계 대상)
    change_causes: tuple[ChangeCause, ...]
    new_signals: frozenset[str]  # 재물질화로 새로 발생한 위험 신호명(0이면 무신호)
    is_full_reprocess: bool = False  # 프롬프트/모델 교체 전면 재물질화(케이스 11 — 사람 미검토 원인)
    gates_clean: bool = True  # 재물질화 뷰가 gate①·②+검역 통과(재승인 착지 상태 결정)
    # **번역 뷰 전용** — 원천(원어) 뷰의 현재 상태(None = 원어 뷰·원천 미상 — 갈래 미발동).
    # DAG가 원어 확정 → 번역 순서라, 번역 판이 쓰일 때 원어 행의 승계 결과는 이미 확정돼 있다.
    # 원어가 승인 계열이라는 것은 그 내용에 대한 사람 판정이 살아 있다는 뜻이고, 번역은 내용
    # 판단 권한이 0(항목 집합·내용은 원어 확정분)이라 기계 재번역이어도 그 판정을 상속할 수 있다.
    source_status: str | None = None
    # 직전 대표 판이 사람 수정본이고 이번 판은 기계 산출인가. 승인은 사람이 쓴 문장에 내려진 것이라
    # 그 자리를 대신하는 기계 문장이 이어받을 근거가 없다 — 원천 상태 갈래도 같은 이유로 닫힌다.
    prior_admin_edited: bool = False
    # **번역 뷰 전용** — 원천(원어) 대표 판이 사람 수정본이고 이번 번역 판은 기계 산출인가. 번역은 원어의
    # 기계 스냅샷을 옮긴 것이라, 원어 승인이 내려진 사람 문장과 내용이 다를 수 있다 — 원천 상태 갈래만 닫고
    # 나머지 판정(원인·신호)은 그대로 둔다.
    source_admin_edited: bool = False


class SuccessionOutcome(str, Enum):
    SUCCEED = "succeed"  # approved 자동 승계(케이스 9 · a)
    DEMOTE = "demote"  # 새 신호 → draft 강등 재검토(케이스 10 · b)
    NO_SUCCESSION = "no_succession"  # 전면 재물질화 → 재승인 요구(케이스 11 · c)
    NOT_APPLICABLE = "not_applicable"  # prior가 사람 승인 통과분 아님 — 정상 승인 흐름(draft→validated)


@dataclass(frozen=True)
class SuccessionDecision:
    outcome: SuccessionOutcome
    result_status: str  # 적용될 상태
    # 원천 상태 갈래(기계 승계)로 성립한 승계인가 — raw 영속용 표식(노출 컬럼은 연기).
    # 사람 해소분 승계와 원천 상속 승계는 감사에서 갈려야 한다: 후자는 사람이 이 번역 문장을
    # 직접 본 적이 없다는 뜻이다.
    from_source: bool = False


def judge_succession(inp: SuccessionInput) -> SuccessionDecision:
    """재물질화 뷰의 승계 판정(결정적). 사람 미검토분 게시 0을 구조적으로 보장(목표)."""
    if inp.prior_status not in SUCCEEDABLE_PRIOR_STATUSES:
        # 승계 대상 아님 — 신규 뷰는 정상 승인 흐름(파이프라인 draft→validated→사람 승인).
        return SuccessionDecision(SuccessionOutcome.NOT_APPLICABLE, inp.prior_status)

    if (
        inp.source_status in SUCCEEDABLE_PRIOR_STATUSES
        and not inp.is_full_reprocess
        and not inp.prior_admin_edited
        and not inp.source_admin_edited
        and not inp.new_signals
        and inp.gates_clean
        and not any(c.kind in SOURCE_BRANCH_CLOSING_KINDS for c in inp.change_causes)
    ):
        # **번역 뷰 갈래(A-2)** — 원천(원어)이 승인 계열이고 새 신호가 0이면 기계 재번역도 승계한다.
        # 원어 내용이 실질 변경된 잡에서는 원어가 먼저 자기 판정(기계 원인 → 재승인 대기)으로
        # 떨어져 source_status가 승인 계열이 아니게 되므로 이 갈래가 자연히 닫힌다(DAG 순서가
        # 값의 신뢰 근거다). 전면 재물질화도 같은 이유로 이중 차단이다(원어가 먼저 떨어진다 —
        # 명시 가드는 belt-and-braces). `gates_clean`은 신호 축이 못 보는 실패를 막는 필수
        # 조건이다: 번역 실패(격리 마커 translation_fail·payload 비움·gate② 미통과)는 위험 신호
        # 6종 어디에도 실리지 않아 new_signals가 공집합이 된다 — 이 가드가 없으면 본문이 빈 실패
        # 판이 원어 승인을 상속해 approved로 올라간다(반증 확인). 마스킹 폴백·심판 지적은
        # 자기 신호라 new_signals로도 잡힌다(이중 그물).
        return SuccessionDecision(SuccessionOutcome.SUCCEED, "approved", from_source=True)

    # 원인이 하나도 없으면 사람 해소분이 아니다 — 빈 목록을 「전부 사람」으로 읽으면 장부에 남지 않는
    # 입력 변화(초상·공개 회차)로 바뀐 산출이 승인을 잇는다. 직전 대표 판이 사람 수정본인 기계 산출도
    # 같은 자리로 떨어진다.
    non_human = (
        inp.is_full_reprocess
        or inp.prior_admin_edited
        or not inp.change_causes
        or any(not c.human_resolved for c in inp.change_causes)
    )
    if non_human:
        # 승계 불가 — 재승인 요구(릴리즈 이벤트). 깨끗한 재물질화면 validated(승인 대기), 아니면 draft.
        landing = reapproval_landing(gates_clean=inp.gates_clean, new_signals=inp.new_signals)
        return SuccessionDecision(SuccessionOutcome.NO_SUCCESSION, landing)

    if inp.new_signals:
        # 새 위험 신호 1건+ → draft 강등(과차단 방향).
        return SuccessionDecision(SuccessionOutcome.DEMOTE, "draft")

    # 전부 사람 해소분 AND 새 신호 0 → approved 자동 승계(재승인 없이 게시 승격 대상).
    return SuccessionDecision(SuccessionOutcome.SUCCEED, "approved")


def reapproval_landing(*, gates_clean: bool, new_signals: frozenset[str]) -> str:
    """사람 판정을 이어받지 못한 기계 판의 착지 상태 — 깨끗하면 승인 대기(validated), 아니면 draft.

    승계 불가 판정과 **사람 수정본 위에 쌓이는 판**이 같은 식을 쓴다. 후자는 대표 자리를 교정본에 두고
    검수자가 비교해 고를 후보라, 사람이 그 문장을 본 적이 없다는 점에서 재승인 대기와 같다 — 식이 두
    벌이면 한쪽만 바뀌는 순간 쌓인 판이 다른 기준으로 승인 대기에 오른다.
    """
    return "validated" if gates_clean and not new_signals else "draft"
