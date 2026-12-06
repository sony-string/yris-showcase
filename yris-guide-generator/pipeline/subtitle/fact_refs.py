"""보강(enrich) 사실 참조 — 파생 사실 목록의 정렬·번호 렌더·닫힌 목록 검증(결정적·비LLM).

보강 구조화의 입력은 자막 전문이 아니라 그 회차의 **파생 사실 목록**이다. 사실은 derive에서 이미
라인 인용 검증을 통과하고 앵커를 들고 영속된 값이라(그 자체가 그라운딩 증서), 수용 조건 ①은
「응답의 참조 번호가 프롬프트에 실린 목록 우주 안인가」라는 닫힌 목록 대조로 성립한다 — 발췌 대조
(옛 `citations.verify_grounded_citations`)가 필요 없고, 자막 원문이 보강 콜에 아예 실리지 않는다.

⚠️ 번호는 **이 모듈이 매긴 전순서가 계약**이다 — 저장소 어댑터는 순서를 보장하지 않으므로(PG는
uuid5 순, 인메모리는 삽입 순) 정렬을 위임하면 운영과 테스트가 같은 데이터에 다른 번호를 본다.
자막 줄 렌더(`citations.numbered_prompt`)와 이름을 나눈 이유: 사실 본문은 저장 가능한 파생분이라
관측 마스킹 대상이 아니고, 한 이름을 쓰면 마스킹 계열과 헷갈린다.
"""

from __future__ import annotations

from dataclasses import dataclass
from enum import Enum
from typing import TYPE_CHECKING

from orchestration.hashing import input_hash

from pipeline.subtitle.citations import content_matches, same_script

if TYPE_CHECKING:
    from collections.abc import Sequence

    from pipeline.subtitle.records import SubtitleFact

# 렌더의 유형 라벨 — 닫힌 enum(`SubtitleFactType`)의 표시형. 미지 값은 원문 그대로 노출한다
# (렌더가 죽는 것보다 낯선 라벨이 낫다 — fail-open 아님, 표시 축일 뿐이다).
_TYPE_LABELS = {"event": "사건", "name_reveal": "이름", "death": "사망"}


def eligible_facts(facts: Sequence[SubtitleFact]) -> tuple[SubtitleFact, ...]:
    """보강 입력이 될 그 회차 사실 — 예고 구간 제외 + 명시 전순서 정렬.

    예고(is_preview) 사실은 정의상 다음 화 내용이라 뺀다(다른 축이 이미 N+1로 센다) — 자막 전문
    입력 시절에는 예고 구간이 그대로 실려 보강이 다음 화 내용을 근거로 쓸 통로가 열려 있었으므로
    제외는 순수 개선이다. 정렬 키는 (첫 앵커, 유형, 본문) — 앵커 순이라 사람이 읽기에도 자막 진행
    순이고, 어댑터 순서에 의존하지 않는다.
    """
    usable = [f for f in facts if not f.is_preview]
    return tuple(sorted(usable, key=_sort_key))


def _sort_key(fact: SubtitleFact) -> tuple[int, str, str, str, str]:
    # 트랙·배치 지문까지 성분에 넣는다 — 두 트랙 배치가 동시 활성인 회차에서 같은 (앵커, 유형,
    # 본문) 동률이 남으면 어댑터 순서가 번호를 정한다(전순서 계약 파손).
    return (
        fact.line_anchors[0] if fact.line_anchors else 0,
        fact.fact_type,
        fact.content,
        fact.track,
        fact.version_hash,
    )


def numbered_facts(facts: Sequence[SubtitleFact]) -> str:
    """1-기반 번호 렌더 — `1: [사건] …` 꼴(전이 — LLM 입력용)."""
    return "\n".join(
        f"{no}: [{_TYPE_LABELS.get(f.fact_type, f.fact_type)}] {f.content}"
        for no, f in enumerate(facts, start=1)
    )


def fact_key(fact: SubtitleFact) -> str:
    """참조 사실의 안정 키 — `회차:배치지문:앵커들:본문지문`(payload 감사 기록용).

    사실 표는 재파생으로 세대가 갈리므로, 승격·반려 후 「어느 파생 사실을 근거로 했나」는 이 키가
    아니면 복원되지 않는다. 본문 **지문**이 성분에 있어야 사실이 유일해진다 — 회차·배치 지문은
    배치 공유값이라 같은 줄에서 파생된 사건 사실과 이름 스캔 사실이 앵커까지 같아 키가 겹친다
    (겹치면 접기가 감사 건수를 삼킨다 — 반증 확인). 본문 원문은 싣지 않는다(지문 12자리만 —
    사실 본문은 저장 가능한 값이지만 payload 비대화를 피한다).
    """
    anchors = "-".join(str(a) for a in fact.line_anchors)
    digest = input_hash(fact.content)[:12]
    return f"{fact.episode_ordinal}:{fact.version_hash}:{anchors}:{digest}"


@dataclass(frozen=True)
class FactRef:
    """구조화 응답의 참조 1건 — 목록 번호 + 그 사실이 무엇을 뒷받침하는지의 서술.

    `claim`은 감사용 전이 값이다(게이트 입력 아님) — 사실 본문과 **같은 문자 계열**일 때만 토큰
    겹침 보조 대조에 쓴다(번역 경유 대조 금지).
    """

    ref: int
    claim: str = ""


class FactRefDefect(str, Enum):
    """참조가 왜 수용 조건 ①을 못 얻었는지의 어휘.

    `REF_MISSING`만 성격이 갈린다 — 검증할 참조 자체가 없다는 뜻이라 조작 판정이 아니라 **구조화가
    산출을 못 냈다**는 생성측 사건이고, 소비처는 이것만 재호출로 돌린다. 나머지는 자동 반려 사유다.
    """

    REF_MISSING = "ref_missing"  # 참조 0건 — 생성 실패(재호출 대상)
    FACT_ABSENT = "fact_absent"  # 목록 밖 번호(조작)
    FACT_ANCHORLESS = "fact_anchorless"  # 참조 사실이 승계할 앵커를 갖지 않는다(fail-safe 검사)
    CLAIM_MISMATCH = "claim_mismatch"  # 같은 문자 계열 서술이 사실 본문과 겹치지 않는다


# 대표 사유 기록 순서 — 앞쪽이 더 무겁다(번호를 지어낸 쪽이 서술이 어긋난 쪽보다 심각하다).
_DEFECT_SEVERITY: tuple[FactRefDefect, ...] = (
    FactRefDefect.REF_MISSING,
    FactRefDefect.FACT_ABSENT,
    FactRefDefect.FACT_ANCHORLESS,
    FactRefDefect.CLAIM_MISMATCH,
)


@dataclass(frozen=True)
class FactRefVerdict:
    """참조 1건의 판정 — 저장 가능(번호 + 판정 + 사유 어휘만)."""

    ref: int
    present: bool  # 번호가 목록 우주(1..N) 안
    matches: bool
    defect: FactRefDefect | None = None


@dataclass(frozen=True)
class FactRefCheck:
    """참조 검증 결과. `all_grounded`가 수용 조건 ① 게이트, `defects`가 반려 사유의 원천.

    payload 감사 기록(참조 안정 키)은 이 결과가 아니라 `resolved_keys`가 정본이다 — 같은 값을
    두 구현이 따로 만들면 규칙이 갈린다(드리프트 방지).
    """

    verdicts: tuple[FactRefVerdict, ...]
    all_grounded: bool
    line_anchors: tuple[int, ...]  # 참조 사실들의 앵커 합집합(정렬·중복 제거 — 저장 앵커)
    defects: tuple[FactRefDefect, ...]  # 발생 순서대로(중복 포함) — 집계·대표 사유 재료

    @property
    def ref_missing(self) -> bool:
        """참조가 0건 — 검증 대상 부재(반려가 아니라 생성 실패로 갈라야 하는 경우)."""
        return not self.verdicts

    def defect_counts(self) -> dict[FactRefDefect, int]:
        """사유별 건수(관측 기록용 — 어느 실패가 몇 건인지)."""
        counts: dict[FactRefDefect, int] = {}
        for defect in self.defects:
            counts[defect] = counts.get(defect, 0) + 1
        return counts

    def dominant_defect(self) -> FactRefDefect | None:
        """대표 사유(고정 severity 순 — 같은 입력이면 같은 사유가 기록된다)."""
        present = set(self.defects)
        return next((d for d in _DEFECT_SEVERITY if d in present), None)


def _judge_one(item: FactRef, facts: Sequence[SubtitleFact]) -> FactRefVerdict:
    """참조 1건 판정 — 첫 결함에서 멈춘다(대표 사유가 흔들리지 않게 검사 순서 고정)."""
    if not 1 <= item.ref <= len(facts):
        return FactRefVerdict(
            ref=item.ref, present=False, matches=False, defect=FactRefDefect.FACT_ABSENT
        )
    fact = facts[item.ref - 1]
    if not fact.line_anchors:
        return FactRefVerdict(
            ref=item.ref, present=True, matches=False, defect=FactRefDefect.FACT_ANCHORLESS
        )
    if (
        item.claim
        and same_script(item.claim, fact.content)
        and not content_matches(item.claim, fact.content)
    ):
        return FactRefVerdict(
            ref=item.ref, present=True, matches=False, defect=FactRefDefect.CLAIM_MISMATCH
        )
    return FactRefVerdict(ref=item.ref, present=True, matches=True)


def verify_fact_refs(
    refs: Sequence[FactRef], facts: Sequence[SubtitleFact]
) -> FactRefCheck:
    """참조를 닫힌 목록 대비 결정적 검증 — 수용 조건 ①의 술어.

    ⓐ 참조 1건 이상(0건은 반려가 아니라 생성 실패 — `REF_MISSING`) ⓑ 모든 번호가 목록 우주
    (1..N) 안(밖 = 조작 → 자동 반려. **중복 참조는 접어서 세되 조작으로 보지 않는다**) ⓒ 참조
    사실이 승계할 앵커 실보유(현 데이터에선 항상 참 — fail-safe) ⓓ 서술(claim)이 사실 본문과
    같은 문자 계열일 때만 토큰 겹침 보조 대조(다른 계열·빈 서술은 생략 — 번역 경유 대조 금지).

    중복 접기는 **순서 무관·보수 방향**이다 — 같은 번호의 여러 항목을 전부 판정하고 결함이 하나라도
    있으면 그 결함이 대표로 남는다(첫 항목만 보면 어긋난 서술이 배열 뒤에 있을 때 감사 없이
    통과한다 — 같은 응답이 순서만 달라도 판정이 갈리는 비결정). 앵커는 목록 안 참조의 합집합이다 —
    서술 불일치 참조도 목록 안이면 앵커는 남긴다(앵커가 빈 반려 행과 「참조는 실재했으나 서술이
    어긋난」 행이 저장값에서 구별돼야 한다).
    """
    judged: dict[int, FactRefVerdict] = {}
    order: list[int] = []
    anchors: set[int] = set()
    for item in refs:
        verdict = _judge_one(item, facts)
        if verdict.present:
            anchors.update(facts[item.ref - 1].line_anchors)
        if item.ref not in judged:
            judged[item.ref] = verdict
            order.append(item.ref)
        elif judged[item.ref].defect is None and verdict.defect is not None:
            judged[item.ref] = verdict  # 보수 접기 — 한 항목이라도 어긋나면 그 결함이 남는다.
    verdicts = [judged[ref] for ref in order]
    defects = [v.defect for v in verdicts if v.defect is not None]
    if not verdicts:
        # 참조 0건 = 검증 대상 부재. ①은 당연히 불성립이지만 사유는 「참조가 틀렸다」가 아니다.
        defects.append(FactRefDefect.REF_MISSING)
    return FactRefCheck(
        verdicts=tuple(verdicts),
        all_grounded=bool(verdicts) and all(v.present and v.matches for v in verdicts),
        line_anchors=tuple(sorted(anchors)),
        defects=tuple(defects),
    )


def resolved_keys(refs: Sequence[FactRef], facts: Sequence[SubtitleFact]) -> tuple[str, ...]:
    """목록 안 참조 사실들의 안정 키(응답 순서 유지·중복 접기) — payload 감사 기록용."""
    seen: set[str] = set()
    out: list[str] = []
    for item in refs:
        if not 1 <= item.ref <= len(facts):
            continue
        key = fact_key(facts[item.ref - 1])
        if key in seen:
            continue
        seen.add(key)
        out.append(key)
    return tuple(out)
