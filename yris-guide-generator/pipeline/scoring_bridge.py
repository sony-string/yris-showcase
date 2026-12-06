"""채점 Protocol 어댑터 — 하네스 순수 채점 함수 ↔ 소비자 3곳 로컬 Protocol(마커 #3·#5).

`harness.scoring.HybridScorer.score(*, layer, mode, target, context)`가 채점 정본이고(러너·소비자가
자기 채점 로직을 두지 않는다 — 이중 채점기 금지), 소비자 3곳은 각자 다른 로컬 표면을 쓴다:

  - `pipeline.subtitle.ports.DeltaScorer` — 시그니처 동형(`ScoringVerdict.passed`)이라
    **기계적 위임**. finding 형만 슬라이스 레코드로 환산한다(저장 레코드 타입 정합).
  - `pipeline.extract.repair.DeltaLayerScorer` — `score(outcome: GroundingOutcome)`.
    GroundingOutcome을 카드 배치로 정규화해 `per_card`로 채점하고 `ScoreVerdict`로 환산한다.
  - `pipeline.materialize.ports.ViewJudge` — `judge_view(view, *, context)`.
    완성 뷰를 섹션 카드로 정규화해 `whole_view`로 채점하고 `ViewJudgment`로 환산한다.

**안전 축 컨텍스트 계약 강제(마커 #5 — 기지 HIGH 해소)**: `HybridScorer._is_unsafe`는 union이
주입돼 있어도 컨텍스트에 `anime_id`·`boundary_n`이 없으면 **조용히 False**(= 안전 검사 미평가)를
돌려준다. 자문 하네스라도 안전 축이 조용히 통과로 보이는 것은 게이팅 회귀 방향이라, 이 모듈은 union이
장착된 채점기에 한해 컨텍스트 계약을 **명시 실패**(`SafetyContextError`)로 강제한다 — 미주입이
"통과"가 아니라 "실패"로 드러나게(fail-safe 방향: 노드 예외 → 러너가 그 단위를 실패·격리 기록).

**뷰층은 union을 장착하지 않는다**(2b 확정): 뷰층 판정은 편집 품질만이고
안전 2종(`round0_unsafe`·`rejected_unsafe`)은 뷰층에서 발화 불가하다(안전 권위 = gate). 그래서
`build_view_judge`는 safety를 받지 않는다.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING, Any

from harness.checkers import ScoringCard, parse_cards
from harness.safety import evaluate_safety
from harness.scoring import HybridScorer
from harness.verdict import Decision as HarnessDecision
from harness.vocab import Layer, Mode

from pipeline.extract import repair as extract_repair
from pipeline.materialize.harness_loop import (
    STOP_PASS,
    ViewFinding,
    ViewJudgment,
    has_prose_leaf,
    judge_view_body,
)
from pipeline.materialize.models import LANG_EN
from pipeline.subtitle.ports import ScoringVerdict as SubtitleScoringVerdict
from pipeline.subtitle.records import HarnessFinding as SubtitleFinding

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping, Sequence

    from harness.safety import SafetyUnion
    from harness.verdict import Finding, ScoringVerdict
    from llm.client_extract import StructuredExtractionClient
    from llm.prompts_harness import HarnessPromptStore

    from pipeline.extract.grounding import GroundingOutcome

# 안전 검사(중앙 union) 재료 — `HybridScorer._is_unsafe`가 이 둘을 컨텍스트에서 읽는다.
SAFETY_CONTEXT_KEYS: tuple[str, ...] = ("anime_id", "boundary_n")

# 뷰층 심판 판정 어휘(pass|fail만. 안전 2종 발화 불가는 harness_loop가 가드).
VIEW_VERDICT_PASS = STOP_PASS
VIEW_VERDICT_FAIL = "fail"


class SafetyContextError(RuntimeError):
    """안전 union이 장착됐는데 채점 컨텍스트에 안전 축 재료가 없다(조용한 미평가 차단 — 마커 #5).

    `HybridScorer`는 이 상황에서 `unsafe=False`를 돌려주므로 호출측이 "안전 검사 통과"와 "안전 검사
    미실행"을 구별할 수 없다. 안전 축은 fail-open을 허용하지 않으므로(게이팅 회귀 방향) 어댑터가 여기서
    끊는다 — 지휘자는 예외를 받아 그 단위를 실패·격리로 기록한다(러너 `_dispatch_unit`).
    """


def require_safety_context(context: Mapping[str, Any]) -> None:
    """안전 축 재료(`anime_id`·`boundary_n` 정수) 존재를 강제한다. 결손 = `SafetyContextError`.

    판정 조건은 `HybridScorer._is_unsafe`의 조용한 스킵 조건과 동형이다(그쪽이 미평가로 빠지는
    입력 전부가 여기서 예외가 된다 — 검출 ⊇ 스킵). `bool`은 정수 서브타입이라 명시 배제한다.
    """
    missing = [
        key
        for key in SAFETY_CONTEXT_KEYS
        if not isinstance(context.get(key), int) or isinstance(context.get(key), bool)
    ]
    if missing:
        msg = (
            f"안전 검사 재료 결손 {missing} — union 장착 채점기는 컨텍스트에 정수 "
            f"{list(SAFETY_CONTEXT_KEYS)}를 요구한다(조용한 미평가 금지 — C-1)"
        )
        raise SafetyContextError(msg)


# ── finding 환산(형 정합 — 저장 레코드 타입은 각 슬라이스 소유) ─────────
def _to_subtitle_findings(findings: Sequence[Finding]) -> tuple[SubtitleFinding, ...]:
    return tuple(
        SubtitleFinding(
            criterion=f.criterion, target=f.target, reason=f.reason, evidence_line=f.evidence_line
        )
        for f in findings
    )


def _to_extract_findings(findings: Sequence[Finding]) -> tuple[extract_repair.Finding, ...]:
    return tuple(
        extract_repair.Finding(
            criterion=f.criterion,
            target=f.target,
            reason=f.reason,
            evidence_line=f.evidence_line,
            repair_note=f.repair_note,
        )
        for f in findings
    )


def _to_view_findings(findings: Sequence[Finding]) -> tuple[ViewFinding, ...]:
    return tuple(
        ViewFinding(
            criterion=f.criterion,
            target=f.target,
            reason=f.reason,
            evidence="" if f.evidence_line is None else str(f.evidence_line),
            repair_hint=f.repair_note,
            section=f.section,
        )
        for f in findings
    )


# ── enrich 표면(기계적 위임 + 안전 컨텍스트 강제) ────────────────
@dataclass(frozen=True)
class SafetyArmedDeltaScorer:
    """ `DeltaScorer` 표면 — 하네스 채점 위임 + 안전 축 컨텍스트 계약 강제(마커 #3·#5).

    `armed=True`(union 장착)면 매 호출 컨텍스트에 안전 축 재료가 있어야 한다 — 없으면 예외로 끊어
    "안전 검사를 안 돌렸는데 통과처럼 보이는" 상태를 만들지 않는다.
    """

    scorer: HybridScorer
    armed: bool

    def score(
        self, *, layer: str, mode: str, target: Mapping[str, Any], context: Mapping[str, Any]
    ) -> SubtitleScoringVerdict:
        if self.armed:
            require_safety_context(context)
        verdict = self.scorer.score(layer=layer, mode=mode, target=target, context=context)
        return SubtitleScoringVerdict(
            passed=verdict.passed,
            confidence=verdict.confidence,
            findings=_to_subtitle_findings(verdict.findings),
            unsafe=verdict.unsafe,
        )

    def safety_verdict(
        self, *, target: Mapping[str, Any], context: Mapping[str, Any]
    ) -> bool | None:
        """안전 검사만(LLM 0) — True=안전·False=불안전·None=union 미장착(판정 없음).

        안전 사유로 멈춘 대기 후보를 다음 잡이 **심판을 부르기 전에** 다시 볼 자리다 — 채점기와 같은
        union·같은 카드 파싱을 쓰므로 재판정이 채점과 갈리지 않는다.
        """
        if not self.armed:
            return None
        require_safety_context(context)
        cards = parse_cards(Layer.DELTA, Mode.PER_CARD, target)
        result = self.scorer.safety_result(cards, context)
        return None if result is None else result.safe


def build_delta_scorer(
    *,
    llm: StructuredExtractionClient,
    prompts: HarnessPromptStore,
    model: str,
    safety: SafetyUnion | None,
    retry_k: int = 2,
) -> SafetyArmedDeltaScorer:
    """ enrich용 delta층 채점기 조립(union 장착 시 컨텍스트 계약 강제)."""
    scorer = HybridScorer(llm=llm, prompts=prompts, model=model, safety=safety, retry_k=retry_k)
    return SafetyArmedDeltaScorer(scorer=scorer, armed=safety is not None)


# ── extract 표면(GroundingOutcome 어댑터) ────────────────────────
def payload_text(value: Any) -> str:
    """delta payload에서 결정적으로 프로즈를 모은다(블록 필드 어휘 하드코딩 금지).

    문자열 리프만 키 정렬 순으로 이어 붙인다 — 채점기의 빈 값·플레이스홀더·근접 중복 검사와
    forward-vocab 스캔이 보는 표면이다(원문 유입 금지 — payload는 이미 파생분).
    """
    if isinstance(value, str):
        return value
    if isinstance(value, dict):
        return " ".join(payload_text(value[k]) for k in sorted(value, key=str)).strip()
    if isinstance(value, (list, tuple)):
        return " ".join(payload_text(v) for v in value).strip()
    return ""


def collect_entity_refs(value: Any) -> tuple[str, ...]:
    """payload에서 참조 엔티티 id를 결정적으로 수집(안전 검사 이름 축 재료).

    두 생산자의 키가 다르다: delta payload는 뷰 어휘의 `entityId`·`characterEntityId`·
    `userEntityId`(능력표의 사용자 참조 — `BLOCK_ENTITY_REFS`가 주입하는 세 필드 전부)를 쓰고
    (materialize `_collect_entity_refs`가 같은 키로 수집한다), enrich 후보는 `entity_refs`
    리스트를 쓴다. 한쪽 키만 읽으면 **이름 노출 축이 통째로 미평가**가 된다(적대 검토 confirmed) —
    두 형태를 모두 훑는다.
    """
    found: set[str] = set()

    def _walk(node: Any) -> None:
        if isinstance(node, dict):
            for key, sub in node.items():
                if key in ("entityId", "characterEntityId", "userEntityId") and isinstance(sub, str):
                    found.add(sub)
                elif key == "entity_refs" and isinstance(sub, (list, tuple)):
                    found.update(str(r) for r in sub)
                else:
                    _walk(sub)
        elif isinstance(node, (list, tuple)):
            for item in node:
                _walk(item)

    _walk(value)
    return tuple(sorted(found))


def grounding_cards(outcome: GroundingOutcome, *, reveal: int) -> list[dict[str, Any]]:
    """GroundingOutcome → 카드 배치 dict(하네스 `parse_cards` 관용 형태). 회차 스탬프는 코드(회차 좌표는 코드
    스탬프).

    `key`는 대상 논리 키(no_progress 비교 축) — 민팅 전이라 fold_key가 없으므로 (엔티티 종류, 이름)
    으로 구성한다(같은 라운드·같은 대상이 관통하는 결정적 키).

    `content`에는 payload 프로즈 **와 함께 엔티티 이름**을 싣는다 — forward-vocab 스캔 표면에서
    이름이 빠지면 안 된다(`or`로 갈음하면 payload가 있는 delta의 이름이 스캔에서 사라진다).

    `lang`은 en 고정 코드 스탬프다 — delta 본문 원어는 전역 EN이고(EN-first 원어 조립 — 대상이
    전부 일본 애니라 작품별 원어 축은 도메인 확장 시 재론), 한글 혼입 지적은 delta 재생성기(범용
    재작성)가 실제로 고칠 수 있어 수리 루프를 소진시키지 않는다. payload 프로즈 한글은 상류
    (`grounding.validate_grounding`의 language_drift 격리)가 먼저 잡으므로 이 검사의 실효 표면은
    payload 밖 필드(`delta.name`)다.

    ⚠️ **자기완결성(resolvable_refs)은 이 경로에 싣지 않는다** — 채점되는 payload는 민팅 전 모델
    원산출이라 참조 id(`entityId`류)가 구조적으로 없다(주입은 채점 뒤 `inject_entity_refs`). 우주를
    실어도 대조할 참조가 0개라 공진리이고, 참조가 실리는 날이 와도 같은 단위에서 민팅될 엔티티가
    우주에 없어 정상 delta가 오탐된다(민팅 전 바인딩). 그 검사의 실효 자리는 참조가 레지스트리
    id로 실재하는 enrich 후보 카드다(`enrich._score_card`).

    ⚠️ **자기 회차 축(4계약 ③)은 extract 경로에서 자명 참**이다: 회차 스탬프를 코드가 찍으므로
    (회차 좌표는 코드 스탬프) 카드 reveal과 비교 대상 boundary_n이 같은 값이다. 이 경로에서 실효
    발화하는 축은 이름 노출(아래 refs)·언어 위생(name 표면)·forward-vocab(어휘 주입 시)이다.
    """
    cards: list[dict[str, Any]] = []
    for grounded in outcome.grounded:
        delta = grounded.delta
        payload = dict(delta.payload)
        prose = payload_text(payload)
        cards.append(
            {
                "key": f"{delta.entity_kind.value}:{delta.name}",
                "content": f"{delta.name} {prose}".strip(),
                "reveal": reveal,  # 4계약 ③ 자기 회차 한정 — 코드 스탬프(회차 좌표는 코드 스탬프)
                "entity_refs": collect_entity_refs(payload),
                "lang": LANG_EN,  # 코드 스탬프(모델 산출 아님 — top-level만 검사에 실린다)
            }
        )
    return cards


def _grounding_context(outcome: GroundingOutcome, *, anime_id: int, boundary_n: int) -> dict[str, Any]:
    """fresh-only 채점 컨텍스트 — 안전 축 재료 + 근거 인용 라인(근거-부재 필터 재료).

    `source_index`(소스-부재 필터)는 이 경계에 원문 라인이 없어 주입하지 않는다 — 그 필터는
    미주입 시 통과이며, 근거 실재 검증은 `evidence_lines`가 담당한다.
    """
    lines = {c.line for g in outcome.grounded for c in g.citations}
    lines |= {c.line for c in outcome.reasoning_citations}
    return {"anime_id": anime_id, "boundary_n": boundary_n, "evidence_lines": frozenset(lines)}


@dataclass(frozen=True)
class GroundingDeltaScorer:
    """ `DeltaLayerScorer` 어댑터 — (작품×회차)에 바인딩된 GroundingOutcome 채점기.

    extract의 로컬 Protocol은 `score(outcome)` 단항이라 안전 축 재료(작품·회차)를 인자로 못 받는다 —
    그래서 **인스턴스가 컨텍스트를 보유**한다(노드가 단위마다 바인딩 — `HarnessBinder`).
    """

    scorer: HybridScorer
    anime_id: int
    boundary_n: int

    def score(self, outcome: GroundingOutcome) -> extract_repair.ScoreVerdict:
        target = {"cards": grounding_cards(outcome, reveal=self.boundary_n)}
        context = _grounding_context(outcome, anime_id=self.anime_id, boundary_n=self.boundary_n)
        verdict: ScoringVerdict = self.scorer.score(
            layer="delta", mode="per_card", target=target, context=context
        )
        decision = (
            extract_repair.Decision.PASS
            if verdict.decision is HarnessDecision.PASS
            else extract_repair.Decision.FAIL
        )
        return extract_repair.ScoreVerdict(
            decision=decision,
            confidence=verdict.confidence,
            findings=_to_extract_findings(verdict.findings),
            # **무판정 사실을 버리지 않는다.** 이 두 값을 떨어뜨리면 추출층은 「심판이 죽었다」와
            # 「심판이 지적 0건으로 불합격시켰다」를 구별할 수 없고, 수리 루프가 앞의 것을 뒤의 것으로
            # 읽어 인프라 장애가 내용 판정(no_progress)으로 기록된다.
            judge_unavailable=verdict.parse_failed,
            judge_failures=tuple(verdict.judge_failures),
        )


def grounding_safety_check(
    union: SafetyUnion, *, anime_id: int, boundary_n: int
) -> Callable[[GroundingOutcome], bool]:
    """ `safety_check` 콜러블 — 중앙 union 소비의 결정적 안전 검사(별도 어휘 목록 금지).

    `run_delta_repair_loop`가 round0·재생성분마다 호출해 `round0_unsafe`/`rejected_unsafe`를 가른다.
    안전하면 True. 카드 정규화는 채점 경로와 동일 함수를 쓴다(판정 발산 0).
    """

    def _check(outcome: GroundingOutcome) -> bool:
        cards = [
            ScoringCard(
                key=str(c["key"]),
                content=str(c["content"]),
                reveal=c["reveal"],
                entity_refs=tuple(c["entity_refs"]),
            )
            for c in grounding_cards(outcome, reveal=boundary_n)
        ]
        return evaluate_safety(cards, anime_id=anime_id, boundary_n=boundary_n, union=union).safe

    return _check


@dataclass(frozen=True)
class HarnessBinding:
    """(작품×회차)에 바인딩된 delta층 채점기 + 안전 검사 쌍(extract 노드 주입 표면)."""

    scorer: GroundingDeltaScorer
    safety_check: Callable[[GroundingOutcome], bool]


@dataclass(frozen=True)
class ExtractHarnessBinder:
    """extract 노드용 `HarnessBinder` 구현 — 단위(작품×회차)마다 채점기·안전 검사를 바인딩한다.

    안전 union은 **필수**다: 미주입이면 조립 시점에 거부한다(자문 채점만 돌고 안전 축은 조용히
    빠지는 상태를 만들지 않는다 — 마커 #5와 동일 규율).
    """

    scorer: HybridScorer
    safety: SafetyUnion

    def bind(self, anime_id: int, episode_ordinal: int) -> HarnessBinding:
        return HarnessBinding(
            scorer=GroundingDeltaScorer(
                scorer=self.scorer, anime_id=anime_id, boundary_n=episode_ordinal
            ),
            safety_check=grounding_safety_check(
                self.safety, anime_id=anime_id, boundary_n=episode_ordinal
            ),
        )


def build_extract_harness_binder(
    *,
    llm: StructuredExtractionClient,
    prompts: HarnessPromptStore,
    model: str,
    safety: SafetyUnion,
    retry_k: int = 2,
) -> ExtractHarnessBinder:
    """ extract용 delta층 하네스 바인더 조립(union 필수 — 안전 축 미장착 금지)."""
    if safety is None:  # pragma: no cover - 조립 실수 방어(타입상 도달 불가)
        msg = "extract 하네스 바인더는 안전 union 필수(조용한 미평가 금지 — C-1)"
        raise SafetyContextError(msg)
    scorer = HybridScorer(llm=llm, prompts=prompts, model=model, safety=safety, retry_k=retry_k)
    return ExtractHarnessBinder(scorer=scorer, safety=safety)


# ── materialize 표면(ViewJudge 어댑터) ───────────────────────────
def view_cards(view: Mapping[str, Any]) -> list[dict[str, Any]]:
    """완성 뷰 → 섹션 카드 배치(뷰층 결정적 검사 = 섹션 키 중복 조립 일관성 + 빈 값·플레이스홀더).

    뷰 최상단 키 = 섹션 논리 키(finding.target 축). 값은 프로즈로 접어 심판 입력에 싣는다.

    ⚠️ **프로즈 리프가 없는 최상단 키는 카드로 만들지 않는다**. `payload_text`는 문자열 리프만
    모으므로 프로젝션이 찍는 **코드 스탬프 정수**(`episodeAbsolute`·`seasonId`·`episodeId`·`epNum`,
    09의 `meta`)는 내용이 빈 문자열이 되고, 그러면 결정적 `empty_value` 검사가 **구조적으로 올바른
    뷰마다** 지적을 낸다 — 10블록 중 축 스탬프가 실리는 7블록은 심판이 무엇을 내놓든 항상 불합격이고
    (실측: 뷰 20건 중 19건 needs-human, 통과한 1건은 축 스탬프가 없는 en 능력표였다), 그 지적은
    수리 대상도 아니다(코드 스탬프, 심판 권한 밖). 편집 품질 심판의 대상은 프로즈다.

    빈 **문자열** 필드는 그대로 카드가 된다(`{"summary": ""}` → 빈 값 지적) — 내용의 부재를
    필터로 감추지 않는다. 걸러내는 것은 애초에 프로즈가 아닌 값뿐이다.

    프로젝션이 심는 데이터-only 문자열(작품 표시명·회차명·곡 링크)은 카드로 만들지 않는다
    (`judge_view_body`) — TMDB·YouTube·Spotify에서 온 값이라 AI 입력으로 쓰지 않는다.
    """
    return [
        {"key": str(key), "content": _section_text(value)}
        for key, value in sorted(judge_view_body(view).items(), key=lambda kv: str(kv[0]))
        if has_prose_leaf(value)
    ]


def _section_text(value: Any) -> str:
    """섹션 값 → 심판이 읽을 본문. **항목·필드 경계를 남긴다**.

    모든 문자열 리프를 공백으로 이어 붙이면 카드의 제목과 설명이 한 문장처럼 보인다. 실측에서
    심판이 그걸 보고 「소제목이 본문에 구분 없이 병합돼 있다」를 지적했는데, 실제 뷰에서는 두
    필드가 별개다 — 없는 문제를 지적한 것이고, 수리가 고칠 것이 없으니 정체로 끝난다.

    항목은 줄로 가르고 항목 안의 필드는 줄표로 가른다. 판정 대상은 그대로 프로즈다(구조 자체를
    판정하라는 뜻이 아니라, 심판이 본 것과 게시본이 같아야 한다는 뜻이다).
    """
    if isinstance(value, list):
        lines = [_section_text(item) for item in value]
        return "\n".join(line for line in lines if line)
    if isinstance(value, dict):
        parts = [_section_text(value[k]) for k in sorted(value, key=str)]
        return " — ".join(part for part in parts if part)
    return payload_text(value)


@dataclass(frozen=True)
class HarnessViewJudge:
    """ `ViewJudge` 어댑터 — 하네스 `whole_view` 채점(뷰당 1콜)을 `ViewJudgment`로 환산.

    뷰층은 안전 union을 장착하지 않는다(편집 품질 전용 — 안전 권위는 gate). 판정 어휘도 pass|fail
    뿐이라 `run_view_harness`의 계약 가드(안전 2종 발화 차단)를 자연 통과한다.
    """

    scorer: HybridScorer

    def judge_view(self, view: dict, *, context: dict) -> ViewJudgment:
        # 뷰 카드의 언어는 **context의 뷰 좌표(key.lang — 코드 스탬프)**에서 찍는다. 검사는 en
        # 카드만 판정하므로(ko 방향 축 없음) 실효 점등은 원어(EN) 뷰의 한글 혼입이고, 그 지적은
        # 수리 도구가 없어 unrouted → unrepairable 라우팅으로 루프 밖(검수 사유)에 남는다 —
        # 종전 유보(못 고치는 지적이 성공한 수리까지 폐기)의 전제가 라우팅 신설로 해소됐다.
        lang = context.get("lang") if context else None
        cards = view_cards(view)
        if lang is not None:
            cards = [{**card, "lang": str(lang)} for card in cards]
        target = {"cards": cards}
        verdict: ScoringVerdict = self.scorer.score(
            layer="view", mode="whole_view", target=target, context=dict(context or {})
        )
        return ViewJudgment(
            verdict=VIEW_VERDICT_PASS if verdict.passed else VIEW_VERDICT_FAIL,
            confidence=verdict.confidence,
            findings=_to_view_findings(verdict.findings),
            # 추출층과 같은 이유로 무판정 사실을 함께 넘긴다 — 심판이 죽는 것은 층을 가리지 않는다.
            judge_unavailable=verdict.parse_failed,
            judge_failures=tuple(verdict.judge_failures),
        )


def build_view_judge(
    *, llm: StructuredExtractionClient, prompts: HarnessPromptStore, model: str, retry_k: int = 2
) -> HarnessViewJudge:
    """ 뷰층 심판 조립 — safety 미장착(뷰층 안전 2종 발화 불가, 2b 확정)."""
    return HarnessViewJudge(
        HybridScorer(llm=llm, prompts=prompts, model=model, safety=None, retry_k=retry_k)
    )
