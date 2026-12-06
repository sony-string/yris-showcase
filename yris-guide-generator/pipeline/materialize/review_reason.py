"""뷰 검수 사유 — 신호가 켜진 행이 「무엇 때문에」를 말하게 하는 기록 축(비차단).

## 왜 별도 축인가

위험 신호 6종은 **불리언**이다. 실검수에서 그 한계가 그대로 드러났다:
  · `signal_harness`가 켜진 17행 전부 `harness_repair_rounds=0` — 배지는 떴는데 몇 라운드
    무엇을 했는지가 어디에도 없다(수리본이 채택됐을 때만 라운드가 스탬프되기 때문이다).
  · `signal_forward_bleed`로 draft에 묶인 clue-board 6행 중 4행은 마스킹 표면·마커·자문까지
    전부 비어 있다 — 게시가 막혔는데 무엇이 유출인지 가리키는 데이터가 없다.
  · `signal_isolation`은 스키마 거부·필러 오버레이 드롭·400KB 초과를 **한 칸에** 담는다.
    어드민 화면에서 셋이 같은 배지로 보인다.

세 결손의 모양이 같다: **판정은 남고 사유는 사라진다.** 이 모듈은 그 사유를 뷰 4튜플에 붙여
남기는 자리다. 신호·마커의 의미는 그대로 두고(계약 어휘 불변), 옆에 사유 행을 붙인다.

## 계약

- **행 = (뷰 4튜플 × 사유 종류)**. 재물질화는 그 뷰의 사유 전량을 **교체**한다(뷰 행과 같은
  수명 — 낡은 사유가 새 산출을 설명하는 일이 없게).
- **비차단**: 사유 기록은 게시 판정에 들어가지 않는다. 게이팅 권위는 gate①·②와 격리 마커다.
- **원문 비저장**: 근거는 위치·좌표(필드 경로·회차·줄 앵커)로 적는다. 자막·프로즈 원문을 사유
  테이블로 옮기지 않는다.
- 노출(계약 뷰·FE)은 이 모듈의 범위 밖이다 — 여기는 **적재까지**다.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any, Protocol, runtime_checkable

from pipeline.materialize.localize_canon import canon_signal_lines

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

    from pipeline.materialize.models import ViewKey

# ── 사유 종류(닫힘) ────────────────────────────────────────────────
REASON_HARNESS = "harness"  # 하네스 신호가 켜진 이유(검출-미수리 포함)
REASON_FORWARD_BLEED = "forward_bleed"  # 전방 누출 검역 근거(어느 delta·어느 회차)
REASON_ISOLATION = "isolation"  # 격리 마커의 갈래(스키마 거부 ≠ 필러 드롭 ≠ 초과)
REASON_CANON = "canon"  # 한국어 정본 표기·문체 규율이 그 뷰에서 관측한 것(참고 — 게시 무영향)
REASON_ADVISORY = "advisory_score"  # 채점 자문 축(환각 등 — 비차단, 검역과 지위가 다르다)
REASON_KINDS: frozenset[str] = frozenset(
    {REASON_HARNESS, REASON_FORWARD_BLEED, REASON_ISOLATION, REASON_CANON, REASON_ADVISORY}
)

# ── 하네스 사유 코드 ───────────────────────────────────────────────
# 「신호만 켜지고 무엇을 했는지 없음」을 없애는 축. 수리 라운드 수와 짝을 이룬다.
HARNESS_REPAIRED = "repaired"  # 수리본 채택(게시본이 수리 산물)
HARNESS_K_REACHED = "k_reached"  # 상한 소진 — 수리본 반려·원본 유지
HARNESS_NO_PROGRESS = "no_progress"  # 정체 — 수리본 반려·원본 유지
HARNESS_UNREPAIRABLE = "unrepairable"  # 잔여 지적 전부 수리 도구 밖 — 사람 몫(detail.unrouted가 목록)
HARNESS_DELTA_MARKER = "delta_marker"  # delta층 하네스 마커 유래(뷰층 수리 대상 아님)
HARNESS_FRAGMENT_ADVISORY = "fragment_advisory"  # 회차 요약 조각 수 권고 밖
HARNESS_INHERITED = "inherited"  # 프로즈 불변 승계(재채점 0 — 직전 신호를 물려받음)
HARNESS_JUDGE_ABSENT = "judge_absent"  # 심판 미주입인데 신호가 섰다(배선 결손 관측)

# ── 전방 누출 사유 코드 ────────────────────────────────────────────
BLEED_EVIDENCE = "delta_evidence"  # 근거 인용 있음(회차·줄 앵커)
BLEED_EVIDENCE_MISSING = "evidence_missing"  # 검역 delta는 있는데 인용 0건(채점 품질 마커 축)
BLEED_EVIDENCE_UNAVAILABLE = "evidence_unavailable"  # 근거 판독 경로 미배선(조용한 공백 금지)

# ── 격리 사유 코드(마커 어휘 + 갈래) ────────────────────────────────
# `isolation_reason`은 마커를 그대로 코드로 흘리므로 여기 목록이 실제 기록 어휘의 문서다 —
# 마커를 새로 세우면 여기 병기해야 어드민 라벨 매핑이 어휘를 놓치지 않는다.
ISOLATION_SCHEMA_REJECT = "schema_reject"  # 게시본 레인이 FE 계약 불통과
ISOLATION_OVERLAY_SCHEMA_REJECT = "overlay_schema_reject"  # 필러 배지 레인만 불통과(본문은 유효)
ISOLATION_OVERSIZE = "oversize_400kb"
ISOLATION_TRANSLATION_FAIL = "translation_fail"
ISOLATION_SOURCE_UNAVAILABLE = "source_unavailable"  # 번역 원천(원어 판) 부재 — EN-first 격리

# ── 정본 사유 코드 ─────────────────────────────────────────────────
# 현지화 정본 규율은 신호를 내고도 그것을 적을 자리가 없었다 — 치환하지 못한 표기도, 정본이 아예
# 없는 등재도, 존댓말 종결도 산출 순간 사라졌다. 사유 표에 실어 어드민 표면까지 잇는다.
# **비차단**이다: 표기 흔들림·문체는 안전 축이 아니라 편집 품질 축이라 게시를 막지 않는다.
CANON_MISS = "canon_miss"  # 정본이 있는데 번역본이 그 표기로 수렴하지 않았다
CANON_UNRESOLVED = "canon_unresolved"  # 등재는 있는데 정본(KO 표기) 자체가 없다
CANON_AMBIGUOUS = "canon_ambiguous"  # 음차 골격이 겹쳐 치환 자격을 잃은 정본(복수 후보)
CANON_REGISTRY_CONFLICT = "canon_registry_conflict"  # 등재끼리의 모순(파생 등재가 품은 비정본 표기)
CANON_STYLE = "style_polite"  # 존댓말 종결 어미

# ── 채점 자문 사유 코드 ────────────────────────────────────────────
# 환각 판정(union 무근거)은 채점 행에 쌓이기만 하고 읽는 곳이 0이었다 — 뷰↔delta 대응이 DB에
# 영속되지 않아 순수 SQL로는 큐에 붙일 수 없고, fold 시점에 뷰 단위로 접어 사유 행으로 남기는
# 것이 유일한 표면화 경로다. 비차단(자문) — 검역과 달리 게시를 막지 않는다.
ADVISORY_HALLUCINATION = "hallucination"  # 이 뷰에 접힌 delta 중 환각 판정분이 있다


@dataclass(frozen=True)
class ViewReviewReason:
    """뷰 1행의 사유 1건 — 종류·코드·상세(구조화).

    `code`는 종류별 닫힌 어휘이고, `detail`은 그 코드가 참인 **근거**다(회차·좌표·라운드 수 등).
    상세는 JSON 직렬화 가능한 값만 담는다(영속 표면이 JSONB 한 칸이다).
    """

    key: ViewKey
    kind: str
    code: str
    detail: Mapping[str, Any] = field(default_factory=dict)

    def marker(self) -> tuple[int, int, str, str]:
        return (self.key.anime_id, self.key.boundary_n, self.key.lang, self.key.block_type)


@runtime_checkable
class ViewReviewReasonSink(Protocol):
    """사유 영속 경계 — 뷰 4튜플 단위 **전량 교체**(뷰 행과 같은 수명)."""

    def record_reasons(self, key: ViewKey, reasons: Sequence[ViewReviewReason]) -> None: ...


@dataclass
class InMemoryViewReviewReasonSink:
    """결정적 구현(테스트·미주입 슬롯) — 뷰 키별 사유 목록. 실 DB 0.

    ⚠️ **한계(보고)**: 판 축이 없다 — 여기 사유는 마지막 적재분 하나뿐이라, 되돌리기로 옛 판이
    다시 활성이 된 뒤에도 새 판 시절 사유가 그대로 읽힌다. PG 어댑터는 쓰는 행마다 판 번호를
    찍고 표면이 활성 판의 사유만 싣는다(그쪽이 어드민이 보는 자리다). 이 슬롯이 같은 축을 갖게
    하려면 사유 적재가 뷰 저장 슬롯의 판 번호를 알아야 하는데, 그 결합은 이 결정적 기판이 값을
    치르고 살 것이 아니다 — 여기서 도는 잡은 판 하나를 쓰고 그 사유를 곧바로 읽는다.
    """

    reasons: dict[tuple[int, int, str, str], list[ViewReviewReason]] = field(default_factory=dict)

    def record_reasons(self, key: ViewKey, reasons: Sequence[ViewReviewReason]) -> None:
        marker = (key.anime_id, key.boundary_n, key.lang, key.block_type)
        if not reasons:
            self.reasons.pop(marker, None)  # 사유 소멸도 교체다(낡은 사유 잔존 금지).
            return
        self.reasons[marker] = list(reasons)

    def reasons_for(self, key: ViewKey) -> list[ViewReviewReason]:
        return list(self.reasons.get((key.anime_id, key.boundary_n, key.lang, key.block_type), ()))

    def reason_of(self, key: ViewKey, kind: str) -> ViewReviewReason | None:
        for reason in self.reasons_for(key):
            if reason.kind == kind:
                return reason
        return None


# ── 사유 조립(순수) ────────────────────────────────────────────────
@dataclass(frozen=True)
class HarnessTrace:
    """하네스 신호의 발원 — 뷰층 실행분 + 뷰 밖 성분(승계·delta 마커·조각 권고).

    라운드 수를 두 개 들고 다니는 이유: `rounds_attempted`는 **실제로 돈 재수리 라운드**이고
    뷰 행의 `harness_repair_rounds`는 **채택된 수리본의** 라운드다. 실검수의 「신호 17행 전부
    라운드 0」은 두 값이 같은 이름으로 뭉개진 결과였다 — 수리는 돌았고 채택만 안 됐다.
    """

    signal_on: bool
    rounds_attempted: int = 0
    repair_adopted: bool = False
    view_stop_reason: str = ""
    judge_ran: bool = False
    inherited: bool = False
    delta_marker: bool = False
    fragment_advisory: bool = False
    # 심판 지적 — (criterion, 섹션, 대상 문자열, 사유, 수리 지침).
    #
    # 종전엔 (criterion, target) 둘만 실었다. 「원문 아님」을 지키려던 것인데, **사유와 수리 지침은
    # 원문이 아니라 심판이 쓴 판정문**이다. 그걸 버리는 바람에 검수 화면이 「기준·대상은 있는데
    # 왜인지는 없는」 사유만 받았고, 화면은 그 빈자리를 「원천이 사유를 싣지 않았다」로 표시했다 —
    # 원천은 싣고 있었고 여기서 버리고 있었다.
    findings: tuple[tuple[str, str, str, str, str], ...] = ()
    # **수리 도구가 없어 손도 못 댄 지적**. 「고쳤는데 안 줄었다」와 다른 사건이라 갈라 적는다.
    # 차회 예고 파생 문장이 그 자리다: 내용을 빼야 하는 지적인데 뷰 수리 도구는 재번역과 압축
    # 되돌림뿐이라 원리적으로 못 고친다. 둘을 한 사유로 뭉치면 다음 사람이 「수리가 약하다」와
    # 「수리 대상이 아니다」를 구별할 수 없고, 후자는 사람이 봐야 하는 신호다.
    unrouted: tuple[str, ...] = ()
    # **수리본이 만들어졌는데 반려된 사유**. 도구 없음(`unrouted`)·정체와 또 다른 사건이다:
    # 도구가 실제로 고쳤는데 그 산출이 게이트·계약·상한에 걸려 되돌려졌다는 뜻이라, 처방이
    # 수리 쪽이 아니라 걸린 그 게이트 쪽에 있다. 쌓기만 하고 읽는 곳이 없으면 수리 채택률이
    # 낮은 이유를 「수리가 약하다」로만 읽게 된다.
    rejected: tuple[str, ...] = ()
    # 게시될 판에 번역기가 다시 옮기고도 남긴 외국 문자 섞임이 있다(검수 지적으로 `findings`에 실린다).
    # 심판이 합격시켰어도 사람이 값을 고쳐야 한다 — 사유 코드는 「수리 불가」로 선다.
    script_leak: bool = False
    # 검수자 지침의 전부 또는 일부가 게시본에 안 들어갔다 — 같은 사람 몫이다(어느 칸이 왜 빠졌는지는
    # `unrouted`·`rejected` 표지가 말한다).
    instruction_dropped: bool = False


def harness_reason(key: ViewKey, trace: HarnessTrace) -> ViewReviewReason | None:
    """하네스 신호·수리 라운드의 사유 1건. 신호도 수리도 없으면 None(사유 없음이 사실이다).

    코드 선정 우선순위 = **게시본을 설명하는 순서**다: 수리본이 채택됐으면 그것이 게시본의 정체이고,
    아니면 뷰층 정지 사유가 왜 안 고쳐졌는지를 말한다. 뷰층이 아예 돌지 않았으면(승계·미주입)
    신호의 출처가 뷰 밖이라는 사실 자체가 사유다.
    """
    if not trace.signal_on and not trace.repair_adopted:
        return None
    detail: dict[str, Any] = {
        "rounds_attempted": trace.rounds_attempted,
        "repair_adopted": trace.repair_adopted,
        "view_stop_reason": trace.view_stop_reason,
        "delta_marker": trace.delta_marker,
        "fragment_advisory": trace.fragment_advisory,
        "findings": [
            {"criterion": c, "section": sec, "target": t, "reason": r, "repair_note": note}
            for c, sec, t, r, note in trace.findings
        ],
        "unrouted": list(trace.unrouted),
        "rejected": list(trace.rejected),
    }
    if (
        (trace.judge_ran and trace.view_stop_reason == HARNESS_UNREPAIRABLE)
        or trace.script_leak
        or trace.instruction_dropped
    ):
        # 수리 불가가 채택보다 먼저다 — unrepairable 종결은 수리본 채택과 공존하는 유일한
        # needs-human 종결이라, repaired로 접으면 「신호 켜진 repaired 행」이 생겨 코드 하나로
        # 거르는 검수 화면·경보에서 사람 몫이 정상 수리 건과 섞인다(채택 여부는 detail이 말한다).
        # 남은 외국 문자 섞임도 같은 사람 몫이다 — 심판이 없거나 합격시켜도 「심판 없음」·「수리됨」으로
        # 접히면 검수자가 할 일을 잘못 읽는다(`unrouted`에 표지가 있다). 반영되지 못한 검수자 지침도 같다.
        code = HARNESS_UNREPAIRABLE
    elif trace.repair_adopted:
        code = HARNESS_REPAIRED
    elif trace.judge_ran and trace.view_stop_reason in {HARNESS_K_REACHED, HARNESS_NO_PROGRESS}:
        code = trace.view_stop_reason
    elif trace.inherited:
        code = HARNESS_INHERITED
    elif trace.delta_marker:
        code = HARNESS_DELTA_MARKER
    elif trace.fragment_advisory:
        code = HARNESS_FRAGMENT_ADVISORY
    else:
        code = HARNESS_JUDGE_ABSENT
    return ViewReviewReason(key=key, kind=REASON_HARNESS, code=code, detail=detail)


@dataclass(frozen=True)
class BleedingDelta:
    """검역 delta 1건의 사유 재료 — delta 식별·회차 + 인용 앵커(원문 아님)."""

    delta_id: str
    episode_ordinal: int
    evidence: tuple[tuple[int, int, str], ...] = ()  # (future_ordinal, line, 무근거 지목 인용)
    evidence_valid: bool = True  # 인용 검증 통과 여부(채점 품질 마커의 반대)
    # 증거 축소 채점 여부(버퍼 확보 실패 또는 상한 절단) — 「검역이 미래 증거 일부를 못 보고
    # 판정했다」는 검수 판단 재료. 채점 행에 영속돼 있었지만 다운스트림이 0이던 값이다.
    evidence_reduced: bool = False

    def as_dict(self) -> dict[str, Any]:
        return {
            "delta_id": self.delta_id,
            "episode_ordinal": self.episode_ordinal,
            "evidence": [
                {"future_ordinal": n, "line": ln, "delta_claim": claim}
                for n, ln, claim in self.evidence
            ],
            "evidence_valid": self.evidence_valid,
            "evidence_reduced": self.evidence_reduced,
        }


def forward_bleed_reason(
    key: ViewKey, *, deltas: Sequence[BleedingDelta], reader_wired: bool = True
) -> ViewReviewReason | None:
    """전방 누출 검역의 사유 — 어느 delta가 어느 회차를 앞질러 인용했는가.

    근거가 0건이어도 **행은 남긴다**: 「근거 없이 draft에 묶였다」는 사실 자체가 검수자가 알아야 할
    상태이고(실측 clue-board 4행), 사유 행이 없으면 그 상태와 '아직 안 봤다'가 구분되지 않는다.
    """
    if not deltas:
        return None
    if not reader_wired:
        code = BLEED_EVIDENCE_UNAVAILABLE
    elif any(d.evidence for d in deltas):
        code = BLEED_EVIDENCE
    else:
        code = BLEED_EVIDENCE_MISSING
    return ViewReviewReason(
        key=key,
        kind=REASON_FORWARD_BLEED,
        code=code,
        detail={"deltas": [d.as_dict() for d in deltas]},
    )


def isolation_reason(
    key: ViewKey,
    *,
    marker: str | None,
    contract_errors: Sequence[str] = (),
    overlay_failed: bool = False,
    errors: Sequence[str] = (),
    localize_failures: Sequence[str] = (),
) -> ViewReviewReason | None:
    """격리 마커의 갈래 — 스키마 거부(게시본)·필러 배지 드롭·초과·번역 실패를 코드로 가른다.

    필러 격리와 스키마 거부가 `signal_isolation` 한 칸을 공유하던 것이 실검수 지적이다. 마커
    어휘(계약)는 그대로 두고 갈래를 코드로 낸다 — 게시본 레인이 계약을 어긴 경우와 배지 레인만
    떨어진 경우는 어드민이 할 일이 다르다(전자는 미게시, 후자는 배지 없이 게시된 본문 확인).
    """
    if marker is None:
        return None
    if contract_errors:
        code = ISOLATION_SCHEMA_REJECT
    elif marker == ISOLATION_SCHEMA_REJECT and overlay_failed:
        code = ISOLATION_OVERLAY_SCHEMA_REJECT
    else:
        code = marker
    return ViewReviewReason(
        key=key,
        kind=REASON_ISOLATION,
        code=code,
        detail={
            "marker": marker,
            "contract_errors": list(contract_errors),
            "errors": list(errors),
            "overlay_failed": overlay_failed,
            # 번역 실패의 사유(예외 종류·머리말). 종전에는 이 자리가 비어 있어, 번역 실패 격리가
            # 무엇 때문인지 어드민 화면에도 로그에도 남지 않았다.
            "localize_failures": list(localize_failures),
        },
    )


@dataclass(frozen=True)
class CanonSignals:
    """현지화 정본 규율의 관측 4축 — 미수렴·복수 후보·문체·등재 모순.

    넷을 한 묶음으로 나르는 이유는 사유 행이 뷰 4튜플당 종류 하나이기 때문이다. 코드는 「검수자가
    먼저 손댈 곳」을 가리키고, 관측 자체는 상세에 전량 남는다 — 코드 하나로 접느라 나머지 축을
    버리면 화면에서 그 축이 통째로 사라진다.

    `misses`는 (등재 원어, 정본)이고 정본 자리가 비면 정본 미확보다. `conflicts`는 (정본, 수렴본)
    으로 등재 집합만 보고 나오는 값이라 같은 작품의 모든 뷰에서 같다.
    """

    misses: tuple[tuple[str, str], ...] = ()
    ambiguous: tuple[str, ...] = ()
    style_endings: tuple[str, ...] = ()
    conflicts: tuple[tuple[str, str], ...] = ()

    @property
    def is_empty(self) -> bool:
        return not (self.misses or self.ambiguous or self.style_endings or self.conflicts)


def canon_reason(key: ViewKey, signals: CanonSignals) -> ViewReviewReason | None:
    """정본 규율 관측의 사유 1건. 관측이 없으면 None(정본대로 나갔다는 사실이다).

    코드 선정은 **고칠 자리 순서**다: 정본을 안 따른 표기가 먼저고(프로즈 교정), 정본이 없는 등재와
    복수 후보가 그다음이며(등재 교정), 등재끼리의 모순, 문체가 뒤를 잇는다. 문체가 마지막인 이유는
    그것만으로는 표기가 흔들리지 않아서다 — 읽기 품질이지 이름 정합 축이 아니다.
    """
    if signals.is_empty:
        return None
    if any(canon for _, canon in signals.misses):
        code = CANON_MISS
    elif signals.misses:
        code = CANON_UNRESOLVED
    elif signals.ambiguous:
        code = CANON_AMBIGUOUS
    elif signals.conflicts:
        code = CANON_REGISTRY_CONFLICT
    else:
        code = CANON_STYLE
    return ViewReviewReason(
        key=key,
        kind=REASON_CANON,
        code=code,
        detail={
            "misses": [{"surface_en": s, "canon": c} for s, c in signals.misses],
            "ambiguous": list(signals.ambiguous),
            # 종결 어미 조각만 남긴다(문장 원문 아님) — 사유 표에 프로즈를 옮기지 않는다.
            "style_endings": list(signals.style_endings),
            "conflicts": [{"canon": c, "converged": v} for c, v in signals.conflicts],
            # 사람이 읽을 줄은 기록 시점에 한 번 만든다 — 화면마다 다시 조립하면 같은 관측이
            # 표면마다 다른 문면으로 읽힌다.
            "lines": list(canon_signal_lines(signals.misses, signals.ambiguous)),
        },
    )


def advisory_reason(
    key: ViewKey, *, hallucinated: Sequence[Mapping[str, Any]]
) -> ViewReviewReason | None:
    """채점 자문 사유(비차단) — 이 뷰에 접힌 delta 중 환각 판정분과 그 검산 통과 인용.

    canon과 같은 규율로 **신호 없이도** 선다: 자문은 위험 신호 6종에 대응하는 칸이 없고(게시를
    막지 않으므로 그래야 맞다) 사유 행이 이 관측의 유일한 표면이다. detail의 인용(claims)은
    자막 원문이 아니라 delta 파생문의 발췌라 원문 비저장 규율과 무관하다(전방 누출 delta_claim과
    같은 논거) — 식별자만 싣던 동안은 검수자가 무엇이 무근거라는 것인지 볼 수 없었다.
    """
    if not hallucinated:
        return None
    by_id: dict[str, list[str]] = {}
    for item in hallucinated:
        delta_id = str(item.get("delta_id", ""))
        claims = by_id.setdefault(delta_id, [])
        claims.extend(str(c) for c in item.get("claims", ()) if str(c) not in claims)
    ids = sorted(by_id)
    return ViewReviewReason(
        key=key,
        kind=REASON_ADVISORY,
        code=ADVISORY_HALLUCINATION,
        detail={
            "hallucination_delta_ids": ids,
            "hallucination_count": len(ids),
            "deltas": [{"delta_id": d, "claims": by_id[d]} for d in ids],
        },
    )
