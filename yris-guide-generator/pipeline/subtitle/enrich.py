"""③″ enrich 노드 — coverage-gap 보강 후보 구조화(inert) + 수용 조건 5종 + 조건부 자동 promote.

LLM 출력이 사람 없이 delta로 삽입되는 **유일 경로** — 수용 조건 5종
**전부** 통과분만 자동 promote(`enriched-auto`). 자동화 논리 = "자막이라 신뢰"가 아니라 "파생 근거가
결정적으로 감사 가능해 신뢰".

구조화 입력은 자막 전문이 아니라 그 회차의 **파생 사실 목록**(1-기반 번호 — `fact_refs`)이다.
사실은 derive에서 이미 라인 인용 검증을 통과하고 앵커를 든 채 영속된 값이라 그 자체가 그라운딩
증서이고, 수용 조건 ①은 「응답의 참조 번호가 목록 우주 안인가」라는 **닫힌 목록 대조**(결정적)로
성립한다. 자막 원문이 보강 콜에 아예 실리지 않으므로 관측 마스킹도 필요 없다 — 사실 본문은 저장
가능한 파생분이라 트레이스에 나가도 원문 비저장 규율과 무저촉이다(그 사실을 테스트가 못 박는다).
후보에 남는 앵커는 참조 사실들의 line_anchors 합집합이라 계약 뷰의 「자막 줄 번호」 의미가 불변이다.

참조를 아예 안 낸 응답은 반려가 아니라 **생성 실패**로 가른다: 조작(목록 밖 번호)과 미산출(참조
없음)은 조치가 다른데 한 사유로 뭉개면 「전건 자동 반려」가 정상 동작처럼 보인다. 생성 실패는 그
자리에서 결정적으로 재호출하고, 그래도 못 내면 판정 대기(`inert`)로 남겨 다음 실행이 다시 집는다.

수용 조건 5종:
  ① 사실 참조 검증(결정적 — 닫힌 목록 대조) — 목록 밖 번호/서술 불일치 = 조작·사전지식 의심 →
     **자동 반려(rejected 직행, 사람 큐 미적재)**
  ② 채점 신뢰도 ≥ T — 5종 중 유일 비결정 조건(score judge). T 잠금(T≥1.0) = 자동화 잠금(auto 0)
  ③ forward-bleed 무플래그 — 플래그 시 자동 아님(검역 = 사람)
  ④ 하네스 delta층 통과 — revise면 수리 루프 K=2(채점 함수·정지 사유 enum, 로컬 Protocol)
  ⑤ 신규 엔티티 민팅 없음 — 기존 레지스트리 참조만
미통과(①은 반려, ②③④⑤ 일부 미통과)는 **사람 큐(비차단)** — 파이프라인 진행·게시 가능.
늦은 promote/기각 = `enrich_promote`/`enrich_reject` 명령 소화.
"""

from __future__ import annotations

import json
import re
import uuid
from dataclasses import dataclass
from typing import TYPE_CHECKING, Any
from uuid import UUID

from llm.prompts_subtitle import ENRICH_SCHEMA, ENTITY_REF_PATTERN, SCORE_SCHEMA
from observability.trace import MarkerKind
from orchestration.dag import ENRICH
from orchestration.hashing import input_hash, unit_key
from orchestration.nodes import RunResult, TerminationCharacter, Unit, Verdict

from pipeline.subtitle.enums import CandidateState, DeltaProvenance, StopReason
from pipeline.subtitle.fact_refs import (
    FactRef,
    FactRefCheck,
    FactRefDefect,
    eligible_facts,
    fact_key,
    numbered_facts,
    resolved_keys,
    verify_fact_refs,
)
from pipeline.subtitle.records import EnrichmentCandidate, HarnessFinding

if TYPE_CHECKING:
    from collections.abc import Callable, Collection, Mapping, Sequence

    from llm.client_extract import StructuredExtractionClient
    from llm.prompts_subtitle import SubtitlePromptStore
    from orchestration.config import JobConfigSnapshot
    from orchestration.job import JobSpec
    from orchestration.nodes import NodeContext
    from orchestration.store import ReviewCommand

    from pipeline.subtitle.config import SubtitleConfig
    from pipeline.subtitle.ports import (
        DeltaPort,
        DeltaScorer,
        EpisodeAxisPort,
        RegistryPort,
    )
    from pipeline.subtitle.records import ReliabilityScore
    from pipeline.subtitle.store import SubtitleStore

MODEL_ROLE = "scoring"  # score·enrich 채점 = 상위 추론 티어(생성과 분리)

# 후보 id는 (작품, 출처 delta)에서 결정적 파생(uuid5) — 재실행 시 동일 id로 덮어써 멱등.
_CANDIDATE_NS = uuid.UUID("a1b2c3d4-5e6f-4a1b-8c2d-3e4f5a6b7c8d")

# 심판 없이 끝난 안전 정지 — 판정이 아니라 「보지 못했다」라 재판정 후보다(union이 바뀌면).
_UNSAFE_STOP_REASONS: frozenset[str] = frozenset(
    {StopReason.ROUND0_UNSAFE.value, StopReason.REJECTED_UNSAFE.value}
)



def candidate_id_for(anime_id: int, delta_id: str) -> UUID:
    """coverage-gap delta → 결정적 후보 id(멱등 재판정 — 랜덤 UUID 금지)."""
    return uuid.uuid5(_CANDIDATE_NS, f"{anime_id}:{delta_id}")


# 정리 대상 상태 — 기계 판정만 거친 행. 나머지는 남긴다: 사람 큐 대기분은 어드민 명령이 그 후보 id로
# 찾아오고(행이 없으면 명령이 갈 곳을 잃는다), 승격분은 실제로 append된 delta의 감사 기록이자 재전달
# 소화가 재물질화 트리거를 되찾는 유일한 근거다.
_PRUNABLE_CANDIDATE_STATES = frozenset(
    {CandidateState.INERT.value, CandidateState.REJECTED.value}
)

_ENTITY_REF_RE = re.compile(ENTITY_REF_PATTERN)

# ── 판정 사유 어휘 ──────────────────────────────────────────────────
# 실패를 사유별로 갈라 적는다. 한 문장으로 뭉치면 「89건 자동 반려」가 설계대로인지 채널이 통째로
# 죽은 것인지 저장된 값만 봐서는 갈리지 않는다(실측이 그 상태였다). 값에 원문은 담지 않는다 —
# 결함 어휘와 건수, 줄 번호 앵커까지만이 영속 가능한 진단이다.
_GENERATION_FAILURE = "생성 실패"  # 접두 — 판정 대기로 남겨 다음 실행이 다시 집는 부류
_PARSE_FAILURE_HEAD = f"{_GENERATION_FAILURE} — 보강 구조화 출력 파싱 불가"
_REF_MISSING_HEAD = f"{_GENERATION_FAILURE} — 사실 참조 부재(참조 0건)"

_REJECT_HEADS: dict[FactRefDefect, str] = {
    FactRefDefect.FACT_ABSENT: "수용 조건 ① 참조 부재 — 인용한 번호가 사실 목록에 없다",
    FactRefDefect.FACT_ANCHORLESS: "수용 조건 ① 앵커 부재 — 참조 사실이 승계할 줄 앵커를 갖지 않는다",
    FactRefDefect.CLAIM_MISMATCH: "수용 조건 ① 서술 불일치 — 같은 문자 계열 서술이 참조 사실과 겹치지 않는다",
}


# 본문 언어 위반 반려 사유(같은 입력이면 같은 문자열 — 반려 무더기의 원인을 사유로 가른다).
_LANGUAGE_REJECT_REASON = "본문 언어 위반(영어 아닌 본문) — 자동 반려"
_HANGUL_CHAR = re.compile("[가-힣ᄀ-ᇿ㄰-㆏ﾠ-ￜ]")
_KANA_HAN_CHAR = re.compile("[\u3040-\u30ff\u31f0-\u31ff\u3400-\u4dbf\u4e00-\u9fff\uff66-\uff9f]")
_LATIN_CHAR = re.compile("[A-Za-z]")


def _body_language_violation(payload: Mapping[str, Any]) -> bool:
    """보강 후보 본문이 영어가 아닌가 — 한글이 한 글자라도 있거나, 가나·한자가 라틴 글자보다 많다.

    후보 본문은 영어 우선 delta에 그대로 실릴 문장인데, 생성기가 출력 언어 지시 없이 한국어 작업 메모를
    쓴다(로컬 사본 후보 진격거 84·주술 21·체인소 20건과 운영 체인소 10건이 전부 한국어, 그중 운영 3건은
    일본어까지 섞였다).
    하네스·채점은 충실성만 봐서 이 본문이 신뢰도 0.9 넘게 통과했다. 한글 판정은 추출의 언어 고정과
    같은 기준이다(영어 본문에 한국어 병기도 위반). 가나·한자는 영어 본문 안의 원어 병기(작품 용어·곡명)가
    정상일 수 있어 본문 대부분이 그 문자일 때만 위반으로 본다.
    """
    content = payload.get("content")
    if not isinstance(content, str):
        return False
    if _HANGUL_CHAR.search(content):
        return True
    return len(_KANA_HAN_CHAR.findall(content)) > len(_LATIN_CHAR.findall(content))


def _reject_reason(check: FactRefCheck, *, repaired: bool) -> str:
    """반려 사유 문자열 — 대표 결함 + 결함별 건수(같은 입력이면 같은 문자열)."""
    head = _REJECT_HEADS.get(check.dominant_defect(), "수용 조건 ① 사실 참조 불성립")
    tally = "·".join(
        f"{defect.value} {count}"
        for defect, count in sorted(check.defect_counts().items(), key=lambda kv: kv[0].value)
    )
    stage = "수리 후 " if repaired else ""
    return f"{stage}{head} — 자동 반려(참조 {len(check.verdicts)}건: {tally})"


def _generation_failure_reason(structured: _EnrichStructure, retries: int) -> str:
    """생성 실패 사유 — 파싱이 깨진 것과 참조를 안 낸 것을 가른다(조치가 같은 재호출이라도)."""
    head = _REF_MISSING_HEAD if structured.parse_ok else _PARSE_FAILURE_HEAD
    return f"{head} — 결정적 재호출 {retries}회 소진, 다음 실행 재시도 대상"


def is_generation_failure(candidate: EnrichmentCandidate) -> bool:
    """이 후보가 「모델이 산출을 못 냈다」로 남은 행인가(반려와 구분되는 재호출 대상)."""
    return candidate.state == CandidateState.INERT.value and candidate.reject_reason.startswith(
        _GENERATION_FAILURE
    )


@dataclass(frozen=True)
class _EnrichStructure:
    """보강 구조화 출력의 파싱 결과 — 「쓸 수 있는 산출인가」를 스스로 답한다.

    `parse_ok=False`는 JSON이 깨진 것이고, `refs`가 비면 사실 참조를 안 낸 것이다. 둘 다 판정
    이전의 생성측 사건이라 반려로 세면 안 된다.
    """

    block_type: str = ""
    content: str = ""
    refs: tuple[FactRef, ...] = ()
    entity_refs: tuple[str, ...] = ()
    parse_ok: bool = True

    @property
    def usable(self) -> bool:
        """판정에 넘길 수 있는 산출인가 — 파싱이 되고 사실 참조가 하나 이상 있다."""
        return self.parse_ok and bool(self.refs)


def split_entity_refs(refs: Sequence[str]) -> tuple[tuple[str, ...], tuple[str, ...]]:
    """참조 엔티티를 (형식 적합, 형식 위반)으로 가른다.

    형식 위반분을 조용히 버리지 않는 것이 요점이다: 버리면 실제로 신규 엔티티를 요구하는 후보가
    수용 조건 ⑤를 통과해 미등재 참조를 단 채 자동 삽입된다(과소검출 = 누출 방향). 대신 조건을
    떨어뜨리되 사유를 형식 위반으로 남겨, 「진짜 신규 엔티티라 걸렸다」와 구별되게 한다.
    """
    well_formed = tuple(r for r in refs if _ENTITY_REF_RE.match(r))
    malformed = tuple(r for r in refs if not _ENTITY_REF_RE.match(r))
    return well_formed, malformed


class EnrichNode:
    """`enrich` 노드(ISOLATE_PROCEED — 미통과 비차단 사람 큐). 러너가 score 후 집행."""

    node_id: str = ENRICH

    def __init__(
        self,
        *,
        store: SubtitleStore,
        delta_port: DeltaPort,
        axis: EpisodeAxisPort,
        registry: RegistryPort,
        scorer: DeltaScorer,
        llm: StructuredExtractionClient,
        prompts: SubtitlePromptStore,
        subtitle_config: SubtitleConfig,
        subtitle_basis: Callable[[int], Collection[int]] | None = None,
    ) -> None:
        # 자막 소스 어댑터 의존이 없다 — 입력이 자막 전문이 아니라 store의 파생 사실 목록이라
        # 재조회 자체가 소멸했다(자막 확보는 mapping/derive 축 소관).
        self._store = store
        self._delta_port = delta_port
        self._axis = axis
        self._registry = registry
        self._scorer = scorer
        self._llm = llm
        self._prompts = prompts
        self._config = subtitle_config
        # 직전 계획에서 정리한 옛 후보 행 수 — 판정 detail로 나가 단계 상태에 남는다(조용한 삭제 금지).
        self._pruned_candidates = 0
        # 반려율 경보의 발행 조건 — 계획 단위 수만큼 판정이 쌓였을 때 한 번만 띄운다(경보 홍수 금지).
        self._planned_units = 0
        self._ratio_alerted = False
        # 작품 → 자막 원천 회차 집합(판정 장부 한 번 읽기). 그 회차 delta의 coverage-gap은 보강하지 않는다
        # (`plan`). None = 판정 미배선(전 회차 위키 원천 — 종전 동작).
        self._subtitle_basis = subtitle_basis
        # 직전 계획에서 자막 원천 회차라 건너뛴 coverage-gap 수 — 판정 detail로 남는다(조용한 제외 금지).
        self._subtitle_basis_skipped = 0

    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> Sequence[Unit]:
        # coverage-gap 신호가 붙은 delta마다 보강 후보 구조화.
        if config.review_only:
            # 검수 전용 잡은 보강을 돌리지 않는다 — 보강은 자막에서 새 사실을 지어 넣는 생성 단계라
            # (자막 derive·줄거리와 같다), 이미 있는 사실을 다시 접는 검수 잡의 몫이 아니다. 다음 기본
            # 프로파일 잡이 잇는다.
            self._pruned_candidates = self._planned_units = self._subtitle_basis_skipped = 0
            self._ratio_alerted = False
            return []
        anime = job.anime_id
        scores = self._store.reliability_scores(anime)
        self._pruned_candidates = self._prune_stale_candidates(anime, scores)
        gaps = self._without_subtitle_basis(anime, [s for s in scores if s.coverage_gap])
        units = [
            Unit(
                node=self.node_id,
                key=unit_key(self.node_id, "candidate", anime=anime, delta=s.delta_id),
                coords={"anime": anime, "delta": s.delta_id},
            )
            for s in gaps
        ]
        self._planned_units = len(units)
        self._ratio_alerted = False
        return units

    def _without_subtitle_basis(
        self, anime: int, gaps: Sequence[ReliabilityScore]
    ) -> list[ReliabilityScore]:
        """자막 원천 회차 delta의 coverage-gap을 뺀다 — 건너뛴 수는 판정 detail에 남긴다.

        보강 후보는 그 회차의 파생 사실로 만들고 같은 파생 사실이 든 근거로 채점받는다. 위키 원천 회차라면
        delta는 위키 줄거리에서 나와 파생 사실이 독립 원천이지만, 자막 원천 회차의 delta는 같은 자막에서 만든
        줄거리에서 나왔다 — 같은 자막이 후보를 만들고 그 후보를 확인하는 자기 확인이 되고, 이 경로가 사람
        없이 delta를 넣는 유일한 길이다. 위키가 나중에 채워진 뒤의 보강은 위키 글로 덧붙이는 경로(역보강)의
        몫이다.
        """
        self._subtitle_basis_skipped = 0
        if self._subtitle_basis is None or not gaps:
            return list(gaps)
        subtitle = frozenset(self._subtitle_basis(anime))
        if not subtitle:
            return list(gaps)  # 자막 원천 회차가 없는 작품 — delta를 읽지 않는다(자막 사용이 꺼진 작품 전부)
        episode_of = {d.delta_id: d.episode_ordinal for d in self._delta_port.deltas(anime)}
        kept: list[ReliabilityScore] = []
        for score in gaps:
            ordinal = episode_of.get(score.delta_id)
            if ordinal is not None and ordinal in subtitle:
                self._subtitle_basis_skipped += 1
                continue
            kept.append(score)
        return kept

    def _prune_stale_candidates(self, anime: int, scores: Sequence[ReliabilityScore]) -> int:
        """실재하지 않는 delta를 가리키는 기계 판정 후보 제거 — 반환 = 제거 행 수.

        후보 id는 출처 delta id에서 파생되는데 그 id가 본문 해시를 성분으로 가지므로, 재추출로 본문이
        바뀌면 같은 보강 대상에 후보 행이 하나 더 생긴다. 옛 행은 이제 없는 delta를 가리키면서 비통과
        모수만 부풀린다.

        살아 있는 delta 집합은 **채점 행**에서 세운다 — 채점이 이 노드의 선행이고, 그 표가 방금 같은
        규칙으로 정리됐다. 채점 행이 0이면 아무것도 지우지 않는다(상류가 아직 비어 있는 구간을 "전부
        스테일"로 오판하지 않게).
        """
        live = {s.delta_id for s in scores if s.target_kind == "delta"}
        if not live:
            return 0
        keep = {candidate_id_for(anime, delta_id) for delta_id in live}
        keep |= {
            c.candidate_id
            for c in self._store.candidates(anime)
            if c.state not in _PRUNABLE_CANDIDATE_STATES
        }
        return self._store.prune_candidates(anime, keep)

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        result = self._run_unit(unit, ctx)
        self._alert_on_reject_ratio(ctx)
        return result

    def _alert_on_reject_ratio(self, ctx: NodeContext) -> None:
        """반려율이 경보선을 넘으면 실행당 한 번 경보를 띄운다.

        개별 반려는 정상 동작일 수 있어 후보마다 경보를 띄우면 채널이 잡음으로 덮인다 — 반대로
        아무것도 안 띄우면 레인이 통째로 죽어도 실측 전까지 아무도 모른다(실측이 그 상태였다).
        그래서 **계획 단위 수만큼 판정이 쌓인 뒤** 비율로 한 번 판단한다. 판정 모수는 저장 행에서
        세므로 재실행 스킵으로 이번에 안 돈 단위도 분모에 들어온다(비율이 표본 크기에 안 흔들린다).
        """
        if self._ratio_alerted or self._planned_units <= 0:
            return
        detail = self._outcome_detail(self._store.candidates(ctx.job.anime_id))
        judged = detail["candidates"] - detail["generation_failed"]
        if judged < self._planned_units or not detail["reject_ratio_alert"]:
            return
        self._ratio_alerted = True
        ctx.observer.mark(
            MarkerKind.ISOLATION,
            subject=self.node_id,
            detail=(
                f"보강 후보 반려율 {detail['reject_ratio']:.3f} > 경보선 "
                f"{self._config.enrich_reject_alert_ratio:.3f} "
                f"(반려 {detail['rejected']}/판정 {judged} · 생성 실패 {detail['generation_failed']})"
            ),
            alerting=True,
        )

    def _run_unit(self, unit: Unit, ctx: NodeContext) -> RunResult:
        anime = ctx.job.anime_id
        delta_id = str(unit.coords["delta"])
        delta = self._delta_port.get_delta(anime, delta_id)
        if delta is None:
            return RunResult(output_hash=input_hash({"enrich": "missing", "d": delta_id}), isolated=False)

        # 보강 근거 = 그 회차의 파생 사실(예고 제외·명시 전순서). 사실 0건 = 후보 생성 불능 —
        # 수용 조건 ①(사실 참조)이 원리적으로 불통과라 LLM 콜은 낭비이고, 모델은 placeholder
        # 후보를 지어낸다(실측: 계약 밖 block_type까지 발명). 결정적으로 건너뛰고 마커만 남긴다
        # (비차단·비격리). 마커는 그 회차 derive 기록의 status·fact_count를 인용해 원인을 가린다
        # — 무자막 폴백(자막 확보)·격리(재실행)·ok인데 0건(프롬프트)은 조치가 전부 다른데 한
        # 문장으로 뭉치면 「보강이 전건 안 도는」 상태의 원인이 실측 없이 안 갈린다. 배지·비율을
        # 새로 찍지는 않는다(산출량 신호는 derive 축의 recall_signal 소관 — 같은 원인을 두 번
        # 말하지 않는다).
        active = self._store.active_facts(anime, delta.episode_ordinal)
        facts = eligible_facts(active)
        if not facts:
            record = self._store.episode_derive(anime, delta.episode_ordinal)
            status = record.status if record is not None else "기록 없음"
            derived = record.fact_count if record is not None else 0
            preview_only = sum(1 for f in active if f.is_preview)
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"enrich:candidate:{delta_id}",
                detail=(
                    f"보강 근거 부재(파생 사실 0) — derive {status}·파생 {derived}건·"
                    f"예고 제외 {preview_only}건, 후보 미생성(LLM 콜 0)"
                ),
            )
            return RunResult(
                output_hash=input_hash({"enrich": "no-evidence", "d": delta_id}), isolated=False
            )
        model = ctx.config.models[MODEL_ROLE]
        # 번호 블록은 단위당 **한 번만** 만든다 — 수리 재작성이 같은 블록을 재사용해야 수리 응답의
        # 참조가 첫 응답과 같은 번호 우주를 가리킨다(재계산 금지). 사실 본문은 저장 가능한 파생분이라
        # 관측 마스킹이 없다(자막 원문은 이 콜에 아예 실리지 않는다).
        numbered = numbered_facts(facts)
        stored = self._store.get_candidate(candidate_id_for(anime, delta_id))
        refs = self._rejudge_refs(stored) if stored is not None else None
        if stored is not None and refs is not None:
            return self._rejudge_stored(ctx, delta, stored, refs, facts, numbered, model)
        return self._structure_and_route(ctx, unit, delta, numbered, facts, model)

    def _rejudge_stored(self, ctx, delta, stored, refs, facts, numbered, model) -> RunResult:
        """저장된 후보를 다시 판정 — payload·참조는 그대로, 판정 상태만 새로(구조화 콜 0).

        사람 큐에 앉은 후보라 **다시 쓰지도, 대신 결정하지도 않는다**. 수리 루프를 돌리면 어드민이 본
        적 없는 재작성본이 저장되고, 대기 중인 승격 명령(후보 id만 싣는다)이 그 내용 위에서 소화된다.
        자동 승격하면 같은 창에 어드민이 눌러 둔 기각이 상태 가드에서 조용한 무동작이 되어, 기각한
        내용이 delta 사슬에 남는다. 그래서 채점 한 번으로 조건·지적만 새로 채우고 사람 큐에 둔다 —
        안전 정지로 비어 있던 검수 재료가 채워지는 것이 재판정의 몫이다.
        """
        listing = tuple(
            self._registry.entity_listing(ctx.job.anime_id, reveal_ordinal=delta.episode_ordinal)
        )
        candidate = EnrichmentCandidate(
            candidate_id=stored.candidate_id,
            anime_id=stored.anime_id,
            episode_ordinal=stored.episode_ordinal,
            block_type=stored.block_type,
            delta_payload=dict(stored.delta_payload),
            state=CandidateState.INERT.value,
            t_snapshot=ctx.config.enrich_threshold_t,
        )
        return self._judge_and_route(
            ctx, delta, candidate, refs, facts, numbered, model, entities=listing, rejudge=True
        )

    def _structure_and_route(self, ctx, unit, delta, numbered, facts, model) -> RunResult:
        """구조화 → 판정 라우팅."""
        anime = ctx.job.anime_id
        delta_id = str(unit.coords["delta"])
        # 참조 어휘(id — 표시명, reveal ≤ 출처 회차) — 이 목록 없이 id 형식만 강제하면 모델의
        # 유일한 순응 답이 빈 배열이고, 그 후보는 fold 키를 못 세워 승격이 원리적으로 막힌다
        # (실측: 후보 165건 전량 참조 0개 → 자동 승격 0). 수리 재작성도 같은 목록을 받는다.
        listing = tuple(
            self._registry.entity_listing(anime, reveal_ordinal=delta.episode_ordinal)
        )
        structured, retries = self._structure_with_retry(
            delta.content, numbered, model, "enrich:structure", entities=listing
        )
        candidate = EnrichmentCandidate(
            candidate_id=candidate_id_for(anime, delta_id),
            anime_id=anime,
            episode_ordinal=delta.episode_ordinal,
            # 블록은 **대상 delta의 것이 정본** — 모델 반환값을 신뢰하면 계약(10종) 밖 어휘가
            # 저장 경로까지 내려와 CHECK가 최후 방어선이 된다(실측: coverage_gap_delta·paragraph).
            block_type=delta.block_type,
            delta_payload=self._candidate_payload(delta.block_type, structured, facts),
            state=CandidateState.INERT.value,
            t_snapshot=ctx.config.enrich_threshold_t,
        )
        if not structured.usable:
            return self._record_generation_failure(ctx, candidate, structured, retries)
        return self._judge_and_route(
            ctx, delta, candidate, structured.refs, facts, numbered, model, entities=listing
        )

    @staticmethod
    def _candidate_payload(block_type: str, structured: _EnrichStructure, facts) -> dict:
        """후보 payload 봉투 — 닫힌 4키(block_type·content·entity_refs·fact_refs).

        `fact_refs`(참조 사실의 안정 키)는 감사 기록이다 — 사실 표는 재파생으로 세대가 갈리므로
        승격·반려 후 「어느 파생 사실을 근거로 했나」는 여기 남지 않으면 복원되지 않는다. 봉투
        키는 store_bridge의 `_CANDIDATE_ENVELOPE` 상수와 **반드시 함께** 움직인다 — 빠뜨리면
        참조 목록이 블록 delta 본문으로 적재돼 뷰 계약을 오염시킨다(테스트가 잠근다).
        """
        return {
            "block_type": block_type,
            "content": structured.content,
            "entity_refs": list(structured.entity_refs),
            "fact_refs": list(resolved_keys(structured.refs, facts)),
        }

    def _record_generation_failure(
        self, ctx: NodeContext, candidate: EnrichmentCandidate, structured: _EnrichStructure, retries: int
    ) -> RunResult:
        """모델이 앵커를 못 낸 후보 — 반려가 아니라 판정 대기로 남긴다(다음 실행 재호출 대상).

        `rejected`로 박으면 그라운딩 가드가 걸려 사람 promote도 막히고, 재판정 스킵(`exists`)에도
        걸려 영영 다시 시도되지 않는다 — 모델의 일시적 미산출이 영구 폐기가 된다. 판정 대기 상태는
        재판정 스킵이 걸리지 않는 유일한 상태라 그 자체가 재호출 관례다. 사람 큐(`pending_human`)도
        아니다: 검수할 산출물이 없는 행을 큐에 올리면 검수자가 볼 것 없는 항목만 쌓인다.
        """
        candidate.state = CandidateState.INERT.value
        candidate.reject_reason = _generation_failure_reason(structured, retries)
        self._store.put_candidate(candidate)
        return RunResult(
            output_hash=input_hash({"enrich": "generation_failed", "c": str(candidate.candidate_id)}),
            isolated=False,
        )

    def _judge_and_route(
        self, ctx, delta, candidate, refs, facts, numbered, model, *, entities=(), rejudge=False
    ) -> RunResult:
        """판정 → 반려·자동 승격·사람 큐. `rejudge`(사람 큐 후보의 재판정)는 수리 0회이고, 반려·승격 없이
        사람 큐에 남긴다(`_rejudge_stored`)."""
        t = ctx.config.enrich_threshold_t

        # ⓪ 본문 언어(결정적) — 영어 우선 delta에 실릴 본문이 한국어·일본어면 어떤 판정을 거쳐도 쓸 수
        # 없다. 하네스·채점 콜을 쓰기 전에 끊는다. 재판정은 대상이 아니다: 이미 사람 큐에 앉은 후보라
        # 반려할 수 없고(결정은 어드민 몫), 판정을 채우지 않고 큐에 되돌리면 그 후보가 매 잡 다시 계획된다.
        if not rejudge and _body_language_violation(candidate.delta_payload):
            return self._reject(candidate, _LANGUAGE_REJECT_REASON)

        # ① 초기 사실 참조 검증(결정적 — 닫힌 목록 대조) — 조작(목록 밖 번호) 즉시 자동 반려
        # (harness/score 낭비 방지).
        initial_check = verify_fact_refs(refs, facts)
        if not initial_check.all_grounded:
            candidate.condition_line_cite = False
            # 목록 안 참조의 앵커는 남긴다 — 앵커가 빈 행과 「참조는 실재했으나 서술이 어긋난」 행이
            # 저장값에서 구별돼야 반려 무더기의 원인을 나중에 되짚을 수 있다(실측에선 전건 공백이었다).
            candidate.line_anchors = initial_check.line_anchors
            if rejudge:
                return self._queue(candidate)
            return self._reject(candidate, _reject_reason(initial_check, repaired=False))

        # ④ 하네스 delta층 수리 루프(K=2) — 재작성 시 payload/refs/entity_refs 갱신(최종 후보 확정).
        refs, passed, stop_reason, findings = self._harness_loop(
            candidate, delta, refs, facts, numbered, model, entities=entities,
            repair_k=0 if rejudge else self._config.enrich_repair_k,
        )
        candidate.condition_harness = passed
        candidate.harness_stop_reason = stop_reason.value
        candidate.harness_findings = findings

        # 최종 후보(수리 후)로 ① 재검증 — 같은 번호 우주로 돈다(수리가 grounding 깨뜨렸으면 자동
        # 반려, promote 금지·채점 콜 지출 전 정지). 통과분은 저장 payload와 판정 기록이 정합한다.
        final_check = verify_fact_refs(refs, facts)
        candidate.condition_line_cite = final_check.all_grounded
        candidate.line_anchors = final_check.line_anchors  # 줄 번호 앵커만 영속(원문 비저장)
        if not candidate.condition_line_cite:
            if rejudge:
                return self._queue(candidate)
            return self._reject(candidate, _reject_reason(final_check, repaired=True))

        # ②③⑤ 최종 payload로 재평가 — 저장 payload와 판정 기록 정합(수리가 payload를 바꿔도).
        confidence, forward_bleed = self._score_candidate(candidate, delta, model)
        candidate.confidence_score = confidence
        candidate.condition_confidence = (t < 1.0) and (confidence >= t)  # T 잠금(T≥1.0)=auto 0
        candidate.condition_no_forward_bleed = not forward_bleed
        self._judge_entity_refs(candidate)

        all_pass = (
            candidate.condition_line_cite
            and candidate.condition_confidence
            and candidate.condition_no_forward_bleed
            and candidate.condition_harness
            and candidate.condition_no_new_entity
        )
        if all_pass and not rejudge:
            return self._auto_promote(ctx, candidate)
        # 미통과 = 사람 큐(비차단 — 파이프라인 진행·게시 가능).
        return self._queue(candidate)

    def _queue(self, candidate: EnrichmentCandidate) -> RunResult:
        """사람 큐(`pending_human`)에 둔다 — 조건 미통과분, 그리고 재판정한 대기 후보 전부."""
        candidate.state = CandidateState.PENDING_HUMAN.value
        self._store.put_candidate(candidate)
        return RunResult(
            output_hash=input_hash({"enrich": "pending", "c": str(candidate.candidate_id)}),
            isolated=False,
        )

    def _judge_entity_refs(self, candidate: EnrichmentCandidate) -> None:
        """⑤ 레지스트리 참조 실재 — 참조가 있고, 형식 적합이며, 전부 등재돼 있어야 통과.

        형식 위반과 미등재를 같은 실패로 두되 관측에서는 가른다: 실측처럼 모델이 표면 문자열을
        내면 조건이 내용과 무관하게 상시 실패하는데, 그 상태가 「이 보강은 신규 엔티티를 요구한다」와
        구별되지 않으면 큐에 쌓인 미통과분의 원인을 되짚을 수 없다. 형식 위반 건수는 판정 detail이
        싣는다(참조 문자열 자체는 표면 표기라 진단에 담지 않는다).
        """
        refs = candidate.delta_payload.get("entity_refs", [])
        well_formed, malformed = split_entity_refs(refs)
        # 빈 참조는 공진리 통과가 아니라 탈락이다 — 참조 없는 후보는 fold 키를 세울 수 없어
        # 승격이 원리적으로 불가한데(모든 fold 키는 레지스트리 경유), 종전엔 `all([])`이 참이 되어
        # 5종 전부 통과인 채 append에서 터지고 사람 큐로 강등됐다(실측 159건 전량 — 조건 미통과
        # 유입과 append 실패 유입이 큐에서 구별되지 않는 위장). 여기서 떨어뜨리면 그 후보는
        # 정직하게 「참조 문제」로 큐에 선다.
        candidate.condition_no_new_entity = bool(well_formed) and not malformed and all(
            self._registry.entity_exists(candidate.anime_id, r) for r in well_formed
        )

    def _reject(self, candidate: EnrichmentCandidate, reason: str) -> RunResult:
        """자동 반려(rejected 직행 — 사람 큐 미적재). 수용 조건 ① 실패의 결정적 경로.

        반려분은 사람 큐에 안 올라가므로 이 행의 `reject_reason`이 사유의 유일한 도달 경로다 —
        사유를 뭉개면 채널이 죽은 것과 설계대로 동작하는 것이 실측 없이 구별되지 않는다.
        """
        candidate.state = CandidateState.REJECTED.value
        candidate.reject_reason = reason
        self._store.put_candidate(candidate)
        return RunResult(
            output_hash=input_hash({"enrich": "rejected", "c": str(candidate.candidate_id)}),
            isolated=False,
        )

    def _auto_promote(self, ctx: NodeContext, candidate: EnrichmentCandidate) -> RunResult:
        """수용 조건 5종 전부 통과 → enriched-auto delta append(직접 삽입 유일 경로).

        ⚠️ **후보·판정 기록의 선영속이 append 시도의 전제**다(편입 계약). append를 먼저 하면 제약
        위반·트랜잭션 실패에서 후보가 저장소에도 사람 큐에도 안 남아 **무상태로 증발**한다.

        선영속 상태는 판정 대기(`inert`)다 — 사람 큐 상태로 박으면 append 성공 뒤 상태 갱신 전에
        죽었을 때 **이미 삽입된 delta를 가진 후보가 검수 큐에 앉아** 사람 기각을 받을 수 있다(기각
        소화기의 상태 가드가 그 어긋남을 막으려던 것이다). `inert`면 두 소화기 모두 상태 가드에서
        no-op이고, 재실행이 `dedup_key` 멱등으로 같은 delta_id에 수렴한다. append 실패는 여기서
        `pending_human` 강등으로 확정한다(상태 전이의 유입 3종 중 하나).
        """
        candidate.state = CandidateState.INERT.value
        self._store.put_candidate(candidate)  # 선영속 — append 시도의 전제
        try:
            delta_id = self._delta_port.append_enriched_delta(
                candidate.anime_id,
                candidate.delta_payload,
                DeltaProvenance.ENRICHED_AUTO.value,
                candidate.episode_ordinal,  # reveal = 출처 회차
                dedup_key=str(candidate.candidate_id),  # 멱등(재실행 시 중복 append 0)
            )
        except Exception as exc:
            # append 실패 = pending_human 강등 + 관측 마커. 큐에서는 5종 판정이 전부 통과인 채
            # 남은 후보가 이 경로의 식별자다(수용 조건 미통과 유입과 구별). 원문 금지(원문 비저장) —
            # 예외 종류만 남긴다. 비차단이라 격리로 세지 않는다(verdict 계약).
            candidate.state = CandidateState.PENDING_HUMAN.value
            self._store.update_candidate(candidate)
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=str(candidate.candidate_id),
                detail=f"enriched-auto append 실패 — pending_human 강등({type(exc).__name__})",
                alerting=True,
            )
            return RunResult(
                output_hash=input_hash({"enrich": "append_failed", "c": str(candidate.candidate_id)}),
                isolated=False,
            )
        candidate.state = CandidateState.AUTO_PROMOTED.value
        candidate.promoted_delta_id = delta_id
        self._store.update_candidate(candidate)
        return RunResult(
            output_hash=input_hash({"enrich": "auto", "c": str(candidate.candidate_id)}),
            isolated=False,
        )

    # ── LLM·하네스 ──────────────────────────────────────────────────
    def _structure_once(
        self, gap_context: str, numbered: str, model: str, purpose: str, *, entities=()
    ) -> _EnrichStructure:
        """enrich 구조화기(LLM) 1콜 — coverage-gap 보강 후보 delta 구조 산출.

        채널은 structured output(`ENRICH_SCHEMA` 강제)이다 — 형식 강제를 프롬프트 문면(정본 =
        ai/ 레포)에 맡기면 참조 없는 응답이 기본이 되고, 그것이 수용 조건 ①에서 전량 반려로 떨어져
        채널이 죽은 것과 설계대로 동작하는 것이 구별되지 않는다.
        """
        raw = self._llm.complete_structured(
            model=model,
            system=self._prompts.enrich_system().text,
            user=self._prompts.enrich_user(gap_context, numbered, entities=entities),
            schema=ENRICH_SCHEMA,
            purpose=purpose,
        )
        return _parse_enrich(raw)

    def _structure_with_retry(
        self, gap_context: str, numbered: str, model: str, purpose: str, *, entities=()
    ) -> tuple[_EnrichStructure, int]:
        """쓸 수 있는 산출이 나올 때까지 결정적 재호출(상한 K). 반환 = (산출, 재호출 횟수).

        파생 트랙의 「전체 실패 = K회 재호출」과 같은 관례다 — 모델이 형식을 못 맞춘 것은 후보의
        내용 문제가 아니라 호출의 문제라, 판정에 넘기기 전에 같은 입력으로 다시 부른다.
        """
        structured = self._structure_once(gap_context, numbered, model, purpose, entities=entities)
        retries = 0
        while not structured.usable and retries < self._config.enrich_retry_k:
            retries += 1
            structured = self._structure_once(gap_context, numbered, model, purpose, entities=entities)
        return structured, retries

    def _score_candidate(self, candidate, delta, model) -> tuple[float, bool]:
        """후보를 score judge로 채점 — 신뢰도(②)·forward-bleed(③).

        문면은 검역 채점과 분리된 후보용이다(`candidate_score_*`) — 검역 문면은 [증거 N] 목록
        번호 인용을 요구하는데 후보 union에는 그 목록이 실리지 않는다(없는 목록의 번호를 대라는
        지시가 된다).
        """
        system = self._prompts.candidate_score_system().text
        union = self._union_evidence(candidate.anime_id, candidate.episode_ordinal)
        user = self._prompts.candidate_score_user(
            str(candidate.delta_payload.get("content", "")), union
        )
        raw = self._llm.complete_structured(
            model=model, system=system, user=user, schema=SCORE_SCHEMA, purpose="enrich:score"
        )
        parsed = _parse_score_min(raw)
        return parsed[0], parsed[1]

    def _harness_loop(
        self, candidate, delta, refs, facts, numbered, model, *, entities=(), repair_k: int
    ):
        """ delta층 채점 + 수리 루프(`repair_k`회). 정지 사유(5종) 산출(지휘는 이 노드 몫 — E3 확정).

        `repair_k=0`이면 채점 한 번이고, 불합격은 상한 소진(`k_reached`)으로 끝난다.

        ⚠️ target을 매 라운드 **현재 payload로 재구성**한다 — 한 번만 만들면 재작성이 payload를 rebind
        해도 채점기는 옛 payload를 계속 봐(순수 함수라 동일 판정) 수리가 무효화된다. 반환에 최신
        refs도 실어 호출측이 최종 후보로 ①을 재검증하게 한다.
        """
        key = delta.delta_id
        # 안전 축 재료(작품·경계 회차)를 **반드시** 싣는다 — 채점기는 이 둘이 없으면 중앙 union
        # 안전 검사를 조용히 건너뛴다(미평가가 통과처럼 보이는 게이팅 회귀 방향 사고). 경계 N = 후보 delta의
        # 출처 회차(= reveal, 코드 스탬프). 통합 배선의 채점기는 결손 시 명시 실패한다
        # (`pipeline.scoring_bridge.require_safety_context`).
        context = {
            "facts_count": len(facts),
            "delta": delta.content,
            "anime_id": candidate.anime_id,
            "boundary_n": candidate.episode_ordinal,
        }
        verdict = self._score_card(key, candidate, context, entities=entities)
        if verdict.unsafe:
            return refs, False, StopReason.ROUND0_UNSAFE, verdict.findings
        if verdict.passed:
            return refs, True, StopReason.PASS, ()

        prev = _finding_keys(verdict.findings)
        for _ in range(repair_k):
            # 재작성(enrich 구조화기) → 재채점(교대 호출 — extract 서브그래프와 동형).
            refs = self._restructure(
                candidate, verdict.findings, numbered, facts, model, refs, entities=entities
            )
            # 갱신된 payload로 재채점(해소 우주는 같은 목록 — 번호 우주와 같은 고정 규율).
            verdict = self._score_card(key, candidate, context, entities=entities)
            if verdict.unsafe:
                return refs, False, StopReason.REJECTED_UNSAFE, verdict.findings
            if verdict.passed:
                return refs, True, StopReason.PASS, ()
            current = _finding_keys(verdict.findings)
            if not (current < prev):  # 부분집합으로도 감소 안 함 = 진전 없음(상한 전 조기 정지)
                return refs, False, StopReason.NO_PROGRESS, verdict.findings
            prev = current
        return refs, False, StopReason.K_REACHED, verdict.findings

    def _score_card(self, key, candidate, context, *, entities=None):
        """현재 candidate.delta_payload로 채점기 호출(target 매번 재구성 — stale payload 방지).

        `reveal`은 4계약 ③(자기 회차 한정) 검사 재료다 — 후보 delta의 회차 스탬프(= 출처 회차, 코드
        스탬프). 미탑재 시 안전 검사가 '미스탬프'로 보므로 target에 명시한다.

        `resolvable_refs`는 자기완결성 검사의 해소 우주 — 프롬프트 참조 어휘와 **같은 목록**
        (reveal ≤ 출처 회차)에서 파생한다: 모델이 그 목록에서 id를 고르므로 정상 후보는 자명
        통과하고, 목록 밖(등재됐지만 reveal이 미래인) id를 실은 후보만 걸린다(조기 누설 방향
        차단). 대조 축(`entity_refs`)은 **형식 적합 참조만** 싣는다 — 표면 문자열(형식 위반)은
        ⑤의 소관이라, 여기서도 잡으면 같은 원인이 두 조건을 동시에 꺼 큐의 원인 진단이 흐려지고
        수리 루프가 고칠 수 없는 지적으로 라운드를 태운다. 둘 다 payload가 아니라 target
        top-level에 싣는다(봉투는 닫힌 키 집합·top-level만이 코드 선언 경로). `entities=None`은
        미선언(판정 스킵 — fail-safe 기본값)이다: 빈 튜플 기본값이면 인자를 빠뜨린 호출자가
        「빈 우주 명시 선언」이 되어 전건 오탐을 만든다.
        """
        target = self._card_target(key, candidate)
        if entities is not None:
            target["resolvable_refs"] = [entity_id for entity_id, _display in entities]
        return self._scorer.score(layer="delta", mode="per_card", target=target, context=context)

    @staticmethod
    def _card_target(key: str, candidate: EnrichmentCandidate) -> dict:
        """채점·안전 재검사가 함께 쓰는 카드 target — 두 자리가 같은 봉투를 봐야 판정이 갈리지 않는다."""
        well_formed, _malformed = split_entity_refs(
            candidate.delta_payload.get("entity_refs", [])
        )
        return {
            "key": key,
            "payload": candidate.delta_payload,
            "reveal": candidate.episode_ordinal,
            "entity_refs": list(well_formed),
        }

    def _restructure(
        self, candidate, findings: Sequence[HarnessFinding], numbered, facts, model, previous,
        *, entities=(),
    ):
        """수리 재작성(enrich 구조화기 재호출). payload·entity_refs 갱신 + 최신 refs 반환.

        번호 블록은 (가)에서 한 번 만든 것을 **그대로 재사용**한다(같은 단위 안 재계산 금지 —
        번호가 흔들리면 수리 응답의 참조가 첫 응답과 다른 우주를 가리킨다). 재작성이 참조 없는
        응답으로 돌아오면 **직전 후보를 그대로 둔다** — 갈아끼우면 통과 가능한 후보가 수리 시도
        한 번으로 참조 0건이 되어 「수리 후 참조 불성립」 반려로 떨어진다. 모델의 미산출이 후보를
        파괴하지 않게 하고, 진전 없음은 하네스의 정지 규칙이 판정한다.
        """
        reasons = "; ".join(f"{f.criterion}:{f.reason}" for f in findings)
        structured, _retries = self._structure_with_retry(
            f"[수리 지향 지적] {reasons}", numbered, model, "enrich:restructure",
            entities=entities,
        )
        if not structured.usable:
            return previous
        candidate.delta_payload = self._candidate_payload(candidate.block_type, structured, facts)
        return structured.refs  # 재작성 후 참조(호출측이 최종 ① 재검증)

    def _union_evidence(self, anime: int, ordinal: int) -> str:
        # 예고(is_preview) 사실은 뺀다 — 예고 대사는 정의상 다음 화 내용이라 「이번 회차 자막
        # 근거」로 실리면 후보 심판(②③)이 다음 화 내용을 정당 근거로 읽어, 구조화 입력에서 닫은
        # 누설 통로가 채점 입력에서 다시 열린다.
        subtitle = [
            f.content for f in self._store.active_facts(anime, ordinal) if not f.is_preview
        ]
        fandom = self._axis.fandom_evidence(anime, ordinal)
        return "\n".join([f"[자막] {s}" for s in subtitle] + [f"[Fandom] {s}" for s in fandom])

    def exists(self, unit: Unit) -> bool:
        # 멱등 스킵 — 이 coverage-gap delta의 후보가 이미 판정됨(inert 아님 = 완료).
        cid = candidate_id_for(int(unit.coords["anime"]), str(unit.coords["delta"]))
        cand = self._store.get_candidate(cid)
        if cand is None or cand.state == CandidateState.INERT.value:
            return False
        return self._rejudge_refs(cand) is None

    def artifact_missing(self, unit: Unit) -> bool:
        """산출물(후보 행)이 아예 없는가 — 재판정으로 다시 도는 후보는 드리프트가 아니다(러너 경보 축)."""
        cid = candidate_id_for(int(unit.coords["anime"]), str(unit.coords["delta"]))
        return self._store.get_candidate(cid) is None

    def _rejudge_refs(self, candidate: EnrichmentCandidate) -> tuple[FactRef, ...] | None:
        """안전 사유로 멈춘 대기 후보를 **저장된 payload 그대로** 다시 판정할 참조 — 못 하면 None.

        재판정은 새 구조화 콜을 부르지 않는다. 어드민은 저장된 후보를 보고 승격·기각을 누르는데, 다시
        생성하면 그 결정이 아무도 안 본 내용에 적용된다. 저장 payload의 사실 안정 키(`fact_refs`)가
        지금 파생 사실에 전부 있을 때만 연다 — 재파생으로 사실 세대가 갈렸으면 근거를 다시 댈 수 없어
        대기로 둔다(매 잡 같은 재계획이 반복되지 않게).
        """
        if not self._unsafe_but_now_clear(candidate):
            return None
        keys = [str(k) for k in (candidate.delta_payload or {}).get("fact_refs") or []]
        if not keys:
            return None
        facts = eligible_facts(self._store.active_facts(candidate.anime_id, candidate.episode_ordinal))
        index = {fact_key(fact): i + 1 for i, fact in enumerate(facts)}
        if any(key not in index for key in keys):
            return None
        return tuple(FactRef(ref=index[key]) for key in keys)

    def _unsafe_but_now_clear(self, candidate: EnrichmentCandidate) -> bool:
        """안전 사유로 멈춘 대기 후보가 지금 union으로는 안전한가 — 그러면 산출물이 아니다(재판정).

        안전 정지는 심판을 한 번도 안 부른 상태라 판정이 아니다. 실측(진격거 38~94): 이번 잡이 민팅한
        인물을 참조한 후보 90건이 정책 행 부재(보강이 이름 정책보다 앞)로 첫 판정에서 멈췄고, 대기
        상태는 재실행 스킵에 걸려 그 뒤 어느 잡도 다시 보지 않았다. 재판정은 **지금 안전한 것만**
        연다(LLM 0의 결정적 재검사) — 진짜 미래 참조는 그대로 대기라 매 잡 같은 실패를 되풀이하지
        않는다. 채점기에 안전 축이 없으면(None) 종전대로 산출물이다.
        """
        if (
            candidate.state != CandidateState.PENDING_HUMAN.value
            or candidate.harness_stop_reason not in _UNSAFE_STOP_REASONS
            or candidate.condition_harness
        ):
            return False
        check = getattr(self._scorer, "safety_verdict", None)
        if check is None:
            return False
        verdict = check(
            target=self._card_target(str(candidate.candidate_id), candidate),
            context={"anime_id": candidate.anime_id, "boundary_n": candidate.episode_ordinal},
        )
        return verdict is True

    def verdict(self, job: JobSpec) -> Verdict:
        # 미통과 = 비차단 사람 큐(격리 아님) — enrich는 파이프라인을 막지 않는다.
        candidates = self._store.candidates(job.anime_id)
        return Verdict(
            character=TerminationCharacter.ISOLATE_PROCEED,
            satisfied=True,
            isolated_count=0,  # enrich 비차단(미통과는 사람 큐지 격리 아님)
            isolation_denominator=len(candidates),
            detail={
                **self._outcome_detail(candidates),
                "subtitle_basis_skipped": self._subtitle_basis_skipped,
            },
        )

    def _outcome_detail(self, candidates: Sequence[EnrichmentCandidate]) -> dict:
        """후보 처리 결과 분포 — 「보강 레인이 뭘 내놨는가」를 단계 상태에 남긴다.

        총계만 남기면 전건 반려와 전건 승격이 같은 숫자로 보인다. 실측에서 채널이 통째로 죽은 것을
        아무도 못 알아챈 지점이 여기다 — 반려율이 경보선을 넘으면 표식을 함께 싣는다(차단·강등이
        아니라 관측 표식이다: 반려 자체는 정상 동작일 수 있고, 정상인지 아닌지는 사람이 본다).

        비율의 분모는 **판정에 이른 후보**다. 생성 실패분은 아직 판정을 받지 않았고 다음 실행에서
        다시 시도되므로 반려율에 섞으면 비율이 실제 반려 강도를 과소·과대 어느 쪽으로도 흔든다.
        """
        by_state: dict[str, int] = {}
        for candidate in candidates:
            by_state[candidate.state] = by_state.get(candidate.state, 0) + 1
        generation_failed = sum(1 for c in candidates if is_generation_failure(c))
        # 수용 조건 ⑤ 미통과가 「진짜 신규 엔티티」 때문인지 「참조 표기 형식」 때문인지 가르는 값.
        # 참조 문자열 자체는 표면 표기라 담지 않는다 — 건수만으로 두 원인이 갈린다.
        ref_format_violations = sum(
            1 for c in candidates if split_entity_refs(c.delta_payload.get("entity_refs", []))[1]
        )
        rejected = by_state.get(CandidateState.REJECTED.value, 0)
        judged = len(candidates) - generation_failed
        ratio = (rejected / judged) if judged > 0 else 0.0
        return {
            "candidates": len(candidates),
            "pruned_candidates": self._pruned_candidates,
            "generation_failed": generation_failed,
            "rejected": rejected,
            "pending_human": by_state.get(CandidateState.PENDING_HUMAN.value, 0),
            "auto_promoted": by_state.get(CandidateState.AUTO_PROMOTED.value, 0),
            "manual_promoted": by_state.get(CandidateState.MANUAL_PROMOTED.value, 0),
            "entity_ref_format_violations": ref_format_violations,
            "reject_ratio": round(ratio, 3),
            "reject_ratio_alert": judged > 0 and ratio > self._config.enrich_reject_alert_ratio,
        }


# ── 파싱 ────────────────────────────────────────────────────────────
def _parse_enrich(raw: str) -> _EnrichStructure:
    """enrich structured output 파싱. 파싱 실패와 참조 미산출을 **결과 값에서 구별**한다.

    옛 구현은 둘 다 빈 구조로 접어 수용 조건 ① 실패로 흘려보냈다 — 호출측이 재호출할지 반려할지
    판단할 재료가 남지 않아, 모델이 형식을 못 맞춘 실행이 「조작 반려」로 기록됐다.
    """
    try:
        data = json.loads(raw)
    except (json.JSONDecodeError, TypeError):
        return _EnrichStructure(parse_ok=False)
    if not isinstance(data, dict):
        return _EnrichStructure(parse_ok=False)
    return _EnrichStructure(
        block_type=str(data.get("block_type", "")),
        content=str(data.get("content", "")),
        refs=tuple(_refs_of(data)),
        entity_refs=tuple(str(r) for r in data.get("entity_refs", [])),
    )


def _refs_of(data: dict) -> list[FactRef]:
    """참조 배열 파싱 — 번호가 정수로 안 읽히는 항목은 그 항목만 버린다.

    전부 버려져 0건이 되면 호출측이 참조 부재(생성 실패)로 본다 — 형식 불량과 미산출의 조치가
    같은 재호출이라 여기서 더 가르지 않는다.
    """
    out: list[FactRef] = []
    for item in data.get("fact_refs", []) or []:
        if not isinstance(item, dict):
            continue
        try:
            ref = int(item["ref"])
        except (KeyError, TypeError, ValueError):
            continue
        out.append(FactRef(ref=ref, claim=str(item.get("claim", ""))))
    return out


def _parse_score_min(raw: str) -> tuple[float, bool]:
    """후보 채점 파싱 — 신뢰도·forward-bleed만. 파싱 실패 = 보수(신뢰도 0·flag True → 자동 아님)."""
    try:
        data = json.loads(raw)
        return max(0.0, min(1.0, float(data["confidence_score"]))), bool(data.get("forward_bleed", False))
    except (json.JSONDecodeError, TypeError, KeyError, ValueError):
        return 0.0, True  # 채점 실패 = 자동 promote 방향으로 관대 금지(과차단)


def _finding_keys(findings: Sequence[HarnessFinding]) -> frozenset[tuple[str, str]]:
    """finding 논리 키(criterion×대상 — no_progress 비교, 재작성 라운드 관통)."""
    return frozenset((f.criterion, f.target) for f in findings)


# ── 명령 소화(늦은 promote/기각) ─────────────────────────────────────
def make_enrich_promote_digester(store: SubtitleStore, delta_port: DeltaPort):
    """`enrich_promote` 소화기 — enriched-manual delta append(reveal=출처 회차 k) + 후속 트리거.

    후속(임베딩 → 부분 재물질화 → 승계 재게시)은 delta provenance·마커로 트리거.
    target_key `{candidate_id}`.
    """

    def _digest(command: ReviewCommand, ctx: NodeContext) -> bool:
        candidate = _lookup_candidate(store, command)
        if candidate is None:
            return False
        # 상태 가드(상태 머신): promote는 pending_human에서만. 그 외(이미 처리·자동 반려 등)는 멱등
        # no-op(중복 append 0 — at-least-once 재소화 안전). rejected(그라운딩 가드) 후보 promote 차단.
        if candidate.state != CandidateState.PENDING_HUMAN.value:
            _mark_noop(ctx, candidate, "enrich_promote")
            return True
        delta_id = delta_port.append_enriched_delta(
            candidate.anime_id,
            candidate.delta_payload,
            DeltaProvenance.ENRICHED_MANUAL.value,
            candidate.episode_ordinal,  # reveal = max = 출처 회차 k
            dedup_key=str(candidate.candidate_id),  # append-후·마킹-전 크래시 창 멱등
        )
        candidate.state = CandidateState.MANUAL_PROMOTED.value
        candidate.promoted_delta_id = delta_id
        store.update_candidate(candidate)
        ctx.observer.mark(
            MarkerKind.ISOLATION,
            subject=str(candidate.candidate_id),
            detail="enriched-manual promote — 후속 임베딩·재물질화 트리거",
            alerting=True,
        )
        return True

    return _digest


def make_enrich_reject_digester(store: SubtitleStore):
    """`enrich_reject` 소화기 — 후보 rejected 전이 + 신뢰도 축 부정 라벨 수확(T 단계적 개방 근거).

    이 채널 없이는 T 단계적 개방의 부정 라벨이 축적 불가. target_key `{candidate_id}`.
    """

    def _digest(command: ReviewCommand, ctx: NodeContext) -> bool:
        candidate = _lookup_candidate(store, command)
        if candidate is None:
            return False
        # 상태 가드: 기각은 pending_human에서만(사람 큐 대기분). 이미 promote/rejected면 멱등 no-op —
        # 특히 manual_promoted를 기각으로 되돌려 삽입된 delta와 어긋나게 만들지 않는다.
        if candidate.state != CandidateState.PENDING_HUMAN.value:
            _mark_noop(ctx, candidate, "enrich_reject")
            return True
        candidate.state = CandidateState.REJECTED.value
        candidate.reject_reason = "사람 기각(enrich_reject) — 신뢰도 축 부정 라벨"
        store.update_candidate(candidate)
        return True

    return _digest


def _mark_noop(ctx: NodeContext, candidate: EnrichmentCandidate, command_type: str) -> None:
    """상태 가드 no-op 관측 마커(멱등 재소화 가시화 — 비경보)."""
    ctx.observer.mark(
        MarkerKind.ISOLATION,
        subject=str(candidate.candidate_id),
        detail=f"{command_type} no-op — 상태 {candidate.state}(멱등)",
        alerting=False,
    )


def _lookup_candidate(store: SubtitleStore, command: ReviewCommand):
    raw = (command.target_key or {}).get("candidate_id")
    if raw is None:
        return None
    try:
        return store.get_candidate(raw if isinstance(raw, UUID) else UUID(str(raw)))
    except (ValueError, AttributeError):
        return None
