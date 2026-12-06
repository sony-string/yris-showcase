"""자막 줄거리 노드(격리-진행형) — 자막 원천 회차마다 검사·독립 검증을 통과한 영어 줄거리를 한 번 만든다.

자막 사용 작품의 자막 원천 회차(위키 줄거리가 예고문뿐이거나 빈 회차)는 추출 입력을 그 회차 자막에서 받는다.
이 노드가 회차마다 한 번:

  1. 1..N화 자막을 받아 회차 본문을 조립한다(`prepare.scan_next` → `inputs.assemble_body` — 꼬리·엔딩곡
     가사·오프닝 앞 복습·단독 화자 표시 줄을 뺀다. 복습 대조는 직전 3화 본문을 쓴다). 입력 준비 순서는
     A/B 하네스와 같은 함수(`prepare`)다.
  2. 1..N화 본편으로 N화 이름표를 만든다(`names.NameUniverse` — 이름 정책의 대사 근거와 같은 함수).
  3. 화자 표시를 이름표의 영문이나 회차 안 고정 불투명 표지로 렌더한다. TMDB 회차 개요는 싣지 않는다 — TMDB
     약관이 AI 입력 사용을 금지한다(표시 전용).
  4. 줄거리 콜 → 문장마다 코드 검사(`checks.check_sentence`) → 결함 없는 문장만 다른 회사 모델의 독립 검증 →
     걸린 문장만 재작성 콜로 고치거나 버린다. 재작성 라운드는 설정 상한까지이고, 한도 뒤에도 남은 문장은
     버린다(가리지 않는다 — 원천에 없는 이름은 가리는 대신 다시 쓰고, 그래도 안 되면 뺀다).
  5. 남은 문장이 최소 문장 수 미만이면 그 회차를 격리하고, 아니면 accepted 판으로 넣고 활성으로 전환한다.

한 번 만든 활성 판은 고정이다 — 프롬프트·규칙·자막 파일이 바뀌어도 다시 만들지 않는다(그 회차의 delta가
그 판에서 나온다). 입력 해시는 격리 판의 재시도 판단과 감사에 쓴다: 같은 입력으로 설정 상한만큼 실패한
회차는 콜 없이 직전 사유로 격리한다(같은 입력으로 같은 실패에 매 잡 돈을 쓰지 않게). 회차 원천 판정이 다시
내려진 좌표(판정 시각이 판의 `basis_decided_at`과 다르다)의 활성 판은 낡은 것으로 보고 새로 만든다.

실패 방향:
  - 대상 회차 자막이 없다 → `subtitle_missing`, 1..N화 자막 조회 에러 → `subtitle_fetch_failed`(일시적 —
    다음 잡이 다시 집는다). 둘 다 콜 0이다. 앞 회차 자막이 없으면 그 회차는 이름표 근거에서 빠진다(허용
    이름이 줄어드는 쪽이라 안전 방향이다 — 비경보 마커만 남긴다).
  - 줄거리 콜이 재호출 뒤에도 실패 → `synopsis_call_failed`.
  - 검증 콜이 재호출 뒤에도 실패 → `verifier_unavailable`. 검증 안 된 서술은 저장하지 않는다.
  - 검증기가 판정을 빠뜨린 문장은 뒷받침되지 않은 것으로 본다(fail-closed).
  - 재작성 콜이 재호출 뒤에도 실패하면 그 라운드에서 루프를 끝내고 남은 결함 문장은 버린다(버릴 문장이었다).

러너는 이 노드의 단위를 회차 오름차순으로 하나씩 돈다(병렬 단위 노드가 아니다). 그래서 받은 자막과 조립한
본문·이름 스캔을 노드 인스턴스의 회차별 메모에 두고 다음 회차가 다시 쓴다. 메모는 계획 시작과 판정에서
비운다(노드 경계). 원문은 이 메모와 콜 수명 안에서만 산다 — 저장·로깅 금지.
"""

from __future__ import annotations

import json
import re
from collections import Counter
from dataclasses import asdict, dataclass, field
from typing import TYPE_CHECKING, Any, Protocol, runtime_checkable

from adapters.subs import SubsSourceError
from llm.observation import ObservedRedaction, observed_redactions
from llm.prompts_synopsis import (
    DEFECT_UNSUPPORTED,
    FIX_DROP,
    FIX_REWRITE,
    PURPOSE_REWRITE,
    PURPOSE_SYNOPSIS,
    PURPOSE_VERIFY,
    REWRITE_SCHEMA,
    SYNOPSIS_SCHEMA,
    VERDICT_SCHEMA,
    VERDICT_SUPPORTED,
    VERDICT_UNSUPPORTED,
    SentenceToFix,
    SynopsisInput,
    VerifyItem,
    clip_verifier_reason,
    render_line,
    rewrite_user,
    user_message,
    verifier_user,
)
from observability.trace import MarkerKind
from orchestration.dag import SUBTITLE_SYNOPSIS
from orchestration.hashing import input_hash, unit_key
from orchestration.nodes import RunResult, TerminationCharacter, Unit, Verdict

from pipeline.collect.plot_basis import PLOT_BASIS_SUBTITLE
from pipeline.subtitle.synopsis.checks import check_sentence
from pipeline.subtitle.synopsis.config import SYNOPSIS_MODEL_ROLE, VERIFY_MODEL_ROLE
from pipeline.subtitle.synopsis.names import VOICE_MARKER, NameUniverse
from pipeline.subtitle.synopsis.prepare import EpisodeScan, prepare_input, scan_next
from pipeline.subtitle.synopsis.store import (
    ISOLATION_SUBTITLE_FETCH_FAILED,
    ISOLATION_SUBTITLE_MISSING,
    ISOLATION_SYNOPSIS_CALL_FAILED,
    ISOLATION_TOO_FEW_SENTENCES,
    ISOLATION_VERIFIER_UNAVAILABLE,
    SENTENCE_ACCEPTED,
    SENTENCE_DROPPED,
    STATUS_ACCEPTED,
    STATUS_ISOLATED,
    SynopsisRecord,
    SynopsisSentence,
    current_synopsis,
    scrub_long_japanese,
)

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping, Sequence
    from datetime import datetime

    from llm.client_extract import StructuredExtractionClient
    from llm.prompts_synopsis import SynopsisPromptStore
    from orchestration.config import JobConfigSnapshot
    from orchestration.job import JobSpec
    from orchestration.nodes import NodeContext

    from pipeline.collect.assets import CharacterCast
    from pipeline.collect.plot_basis import PlotBasisDecision
    from pipeline.subtitle.ports import EpisodeAxisPort, SubtitleDoc, SubtitleSource
    from pipeline.subtitle.synopsis.checks import CheckContext
    from pipeline.subtitle.synopsis.config import SynopsisConfig
    from pipeline.subtitle.synopsis.inputs import EpisodeBody
    from pipeline.subtitle.synopsis.names import NameTable, RegisteredName
    from pipeline.subtitle.synopsis.store import SynopsisStore

# 입력 조립·이름표·검사 규칙의 세대. 그 규칙 코드를 고치면 올린다 — 입력 해시 성분이라, 올리면 같은 입력으로
# 상한까지 실패해 막혀 있던 격리 회차가 새 규칙으로 다시 시도된다(활성 판은 고정이라 영향이 없다).
RULE_VERSION = "synopsis-rules-3"

TERM_UNVERIFIED = "term_unverified"
# 검증기가 판정을 빠뜨린 문장의 사유(저장되는 영어 문구).
_MISSING_VERDICT_REASON = "no verdict was returned for this sentence"
_VOICE_RENDER = re.compile("^" + re.escape(VOICE_MARKER).replace(r"\{k\}", r"\d+") + "$")


# ── 포트 ──────────────────────────────────────────────────────────────
@runtime_checkable
class PlotBasisReader(Protocol):
    """회차 줄거리 원천 판정 읽기(collect `episode_plot_basis` — 행이 곧 고정)."""

    def get_plot_basis(self, anime_id: int, ordinal: int) -> PlotBasisDecision | None: ...

    def plot_basis(self, anime_id: int) -> dict[int, str]: ...


@runtime_checkable
class SynopsisNamePort(Protocol):
    """이름표·검사 재료 — 출연 목록, 레지스트리 이름(공개 회차·사람 여부·가면 연결), 이름 정책 표면,
    미래 어휘, 작품 제목. 배선 = `store_bridge.SynopsisNameSources`."""

    def character_cast(self, anime_id: int) -> Sequence[CharacterCast]: ...

    def registered_names(self, anime_id: int) -> Sequence[RegisteredName]: ...

    def policy_surfaces(self, anime_id: int) -> Sequence[tuple[str, int | None]]: ...

    def is_forward_vocab(self, term: str) -> bool: ...

    def work_title(self, anime_id: int) -> str: ...


# ── 문장 초안 ─────────────────────────────────────────────────────────
@dataclass
class _Draft:
    """루프 안의 문장 하나 — 표시 id·본문·모델이 단 인용·검사가 남긴 유효 인용·결함·확인할 용어·판정."""

    id: str
    text: str
    cited: tuple[int, ...]
    lines: tuple[int, ...] = ()
    defects: tuple[str, ...] = ()
    terms: tuple[str, ...] = ()
    verdict: str | None = None
    reason: str = ""
    rewritten: bool = False
    dropped: bool = False
    # 독립 검증이 부정한 문장 꼴(대조 키) — 재작성이 같은 문장을 돌려주면 검증을 다시 뽑지 않는다.
    rejected: set[str] = field(default_factory=set)


@dataclass
class _Outcome:
    """줄거리 생성 결과 — 문장 초안·실제 재작성 라운드·콜 수·실패 사유(있으면 격리)."""

    drafts: list[_Draft] = field(default_factory=list)
    rounds: int = 0
    calls: Counter[str] = field(default_factory=Counter)
    failure: str | None = None
    rewrite_failed: bool = False
    initial_defects: Counter[str] = field(default_factory=Counter)
    unsupported_verdicts: int = 0
    resubmitted: int = 0  # 검증이 부정한 문장을 재작성이 그대로 돌려준 횟수(검증 재추첨 없이 남긴다)


@dataclass(frozen=True)
class _Prepared:
    """한 회차 콜 입력 묶음 — 조립 본문·이름표·화자 렌더·검사 문맥·입력 해시."""

    body: EpisodeBody
    table: NameTable
    speakers: Mapping[str, str]
    inp: SynopsisInput
    check: CheckContext
    input_hash: str
    missing_previous: tuple[int, ...]


class SubtitleSynopsisNode:
    """`subtitle_synopsis` 노드(ISOLATE_PROCEED). 매핑 검증 뒤·추출 앞에 선다."""

    node_id: str = SUBTITLE_SYNOPSIS

    def __init__(
        self,
        *,
        store: SynopsisStore,
        plot_basis: PlotBasisReader,
        adapter: SubtitleSource,
        axis: EpisodeAxisPort,
        names: SynopsisNamePort,
        llm: StructuredExtractionClient,
        prompts: SynopsisPromptStore,
        config: SynopsisConfig,
    ) -> None:
        self._store = store
        self._plot_basis = plot_basis
        self._adapter = adapter
        self._axis = axis
        self._names = names
        self._llm = llm
        self._prompts = prompts
        self._config = config
        self._review_only = False  # plan이 잡 설정에서 받아 둔다(판정도 같은 값을 본다)
        self._reset_memo()

    # ── 계약 ───────────────────────────────────────────────────────
    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> Sequence[Unit]:
        """잡 회차 구간(추출과 같은 회차 축) ∩ 자막 원천 판정 회차, 회차 오름차순.

        검수 전용 프로파일(OpenAI 대체)이면 0단위다 — 줄거리 모델(OpenAI)을 쓸 수 없고, 실패가 같은 입력 시도
        횟수를 써 버리면 크레딧이 돌아온 뒤에도 그 회차가 막힌다. 판정도 0회차로 본다.
        """
        self._reset_memo()
        self._review_only = config.review_only
        anime = job.anime_id
        return [
            Unit(
                node=self.node_id,
                key=unit_key(self.node_id, "synopsis", anime=anime, n=n),
                coords={"anime": anime, "n": n},
            )
            for n in self._planned_ordinals(job)
        ]

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        anime = ctx.job.anime_id
        n = int(unit.coords["n"])
        decision = self._plot_basis.get_plot_basis(anime, n)
        current = current_synopsis(self._store.active(anime, n), decision)
        if current is not None:
            # 활성 판은 고정이다 — 러너가 완료 기록 없이 다시 부른 경우(드리프트 재실행)에도 다시 쓰지 않는다.
            return RunResult(output_hash=current.input_hash, detail={"reused": True})
        decided_at = None if decision is None else decision.decided_at
        models = (ctx.config.models[SYNOPSIS_MODEL_ROLE], ctx.config.models[VERIFY_MODEL_ROLE])
        try:
            target = self._doc(anime, n)
        except SubsSourceError:
            return self._isolate_without_calls(ctx, n, models, decided_at, ISOLATION_SUBTITLE_FETCH_FAILED)
        if target is None:
            return self._isolate_without_calls(ctx, n, models, decided_at, ISOLATION_SUBTITLE_MISSING)
        try:
            prepared = self._prepare(ctx, anime, n, models)
        except SubsSourceError:
            return self._isolate_without_calls(ctx, n, models, decided_at, ISOLATION_SUBTITLE_FETCH_FAILED)

        latest = self._store.latest(anime, n)
        if (
            latest is not None
            and latest.status == STATUS_ISOLATED
            and latest.input_hash == prepared.input_hash
            and latest.attempt_count >= self._config.max_attempts_per_input
        ):
            # 같은 입력으로 상한만큼 실패했다 — 콜 없이 직전 사유로 격리한다(새 자막·출연 목록·문면이면
            # 해시가 바뀌어 다시 시도한다).
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=_subject(n),
                detail=f"같은 입력 재시도 차단({latest.attempt_count}회 실패 — {latest.isolation_reason})",
                alerting=False,
            )
            return RunResult(
                output_hash=prepared.input_hash,
                isolated=True,
                detail={"reason": latest.isolation_reason, "retry_blocked": True},
            )

        outcome = self._generate(prepared, models)
        return self._persist(ctx, n, models, decided_at, prepared, outcome)

    def exists(self, unit: Unit) -> bool:
        """그 회차에 지금 판정에 맞는 활성 판이 있다(한 번 만들면 고정 — 재개 시 재지출 0)."""
        anime, n = int(unit.coords["anime"]), int(unit.coords["n"])
        decision = self._plot_basis.get_plot_basis(anime, n)
        return current_synopsis(self._store.active(anime, n), decision) is not None

    def verdict(self, job: JobSpec) -> Verdict:
        """ISOLATE_PROCEED — 격리율 = 계획 회차 중 지금 판정에 맞는 활성 판이 없는 수 / 계획 회차 수."""
        self._reset_memo()  # 노드 경계 — 원문 메모를 놓는다.
        anime = job.anime_id
        planned = self._planned_ordinals(job)
        missing = [
            n
            for n in planned
            if current_synopsis(self._store.active(anime, n), self._plot_basis.get_plot_basis(anime, n))
            is None
        ]
        return Verdict(
            character=TerminationCharacter.ISOLATE_PROCEED,
            satisfied=True,
            isolated_count=len(missing),
            isolation_denominator=len(planned),
            detail={"planned_episodes": len(planned), "isolated_episodes": missing},
        )

    # ── 계획 ───────────────────────────────────────────────────────
    def _planned_ordinals(self, job: JobSpec) -> list[int]:
        if self._review_only:
            return []
        anime = job.anime_id
        bases = self._plot_basis.plot_basis(anime)
        return [
            n
            for n in sorted(self._axis.aired_ordinals(anime))
            if job.episode_range.covers(n) and bases.get(n) == PLOT_BASIS_SUBTITLE
        ]

    # ── 1..N 자막·본문·이름 스캔 메모 ─────────────────────────────────
    def _reset_memo(self) -> None:
        self._docs: dict[tuple[int, int], SubtitleDoc | None] = {}
        self._scans: dict[tuple[int, int], EpisodeScan] = {}
        self._universes: dict[int, NameUniverse] = {}

    def _doc(self, anime: int, k: int) -> SubtitleDoc | None:
        key = (anime, k)
        if key not in self._docs:
            # 조회 에러는 메모하지 않는다 — 다음 단위가 다시 시도한다(이번 단위는 격리된다).
            self._docs[key] = self._adapter.fetch_subtitle(anime, k)
        return self._docs[key]

    def _universe(self, anime: int) -> NameUniverse:
        if anime not in self._universes:
            self._universes[anime] = NameUniverse(self._names.character_cast(anime), anime_id=anime)
        return self._universes[anime]

    def _bodies_upto(self, anime: int, n: int) -> tuple[list[EpisodeScan], list[int]]:
        """1..N화 본문·이름 스캔(회차 오름차순) + 자막이 없어 빠진 앞 회차. 조회 에러는 그대로 올린다."""
        universe = self._universe(anime)
        scans: list[EpisodeScan] = []
        missing: list[int] = []
        for k in sorted(o for o in self._axis.aired_ordinals(anime) if o <= n):
            key = (anime, k)
            if key not in self._scans:
                doc = self._doc(anime, k)
                if doc is None:
                    missing.append(k)
                    continue
                self._scans[key] = scan_next(universe, k, doc, scans)
            scans.append(self._scans[key])
        return scans, missing

    # ── 입력 ───────────────────────────────────────────────────────
    def _prepare(self, ctx: NodeContext, anime: int, n: int, models: tuple[str, str]) -> _Prepared:
        scans, missing = self._bodies_upto(anime, n)
        universe = self._universe(anime)
        ready = prepare_input(
            universe,
            scans,
            work_title=self._names.work_title(anime),
            registered=self._names.registered_names(anime),
            policy_surfaces=self._names.policy_surfaces(anime),
            is_forward_vocab=self._names.is_forward_vocab,
        )
        body, table, speakers, check = ready.body, ready.table, ready.speakers, ready.check
        missing_previous = tuple(k for k in missing if k < n)
        if missing_previous:
            # 앞 회차 자막이 없으면 그 회차에서만 불린 이름이 이름표에 안 들어온다(좁아지는 쪽 — 안전 방향).
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=_subject(n),
                detail=f"앞 회차 자막 없음 — 이름표 근거에서 빠짐: {list(missing_previous)}",
                alerting=False,
            )
        if body.long_tail:
            # 경계 함수의 상한을 넘는 엔딩 뒤 블록을 줄거리 전용 조건으로 잘랐다 — 그 블록이 엔딩으로 잘못 본
            # 무대사 장면 뒤의 본편이었다면 줄거리 꼬리가 빠진다(파일럿 검수가 볼 수 있게 남긴다).
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=_subject(n),
                detail=f"엔딩 뒤 긴 블록 잘림 — {body.cut_line}줄부터",
                alerting=False,
            )
        if not universe.persons:
            ctx.observer.mark(
                MarkerKind.ISOLATION, subject=_subject(n), detail="출연 목록 비어 이름표 0", alerting=False
            )
        versions = self._prompts.versions()
        payload: dict[str, Any] = {
            "n": n,
            "rule": RULE_VERSION,
            "track": body.track,
            "digest": body.digest,
            "cut": body.cut_line,
            "ending": body.ending_source,
            "preview": body.preview_start,
            "dropped": [list(item) for item in body.dropped],
            "previous": [[scan.body.episode, scan.body.digest] for scan in scans[:-1]],
            "missing_previous": list(missing_previous),
            "speakers": sorted(speakers.items()),
            "table": [entry.as_json() for entry in table.entries()],
            "prompts": versions,
            "models": list(models),
            "config": asdict(self._config),
            # 검사 문맥 — 레지스트리·이름 정책이 바뀌면 같은 문장의 판정이 달라진다.
            "allowed": sorted(check.allowed_words),
            "phrases": sorted(check.allowed_phrases),
            "roster": sorted(check.roster_words),
            "future_people": sorted(check.future_person_words),
            "future_terms": sorted(check.future_terms),
            "unrevealed": list(check.unrevealed_surfaces),
        }
        return _Prepared(
            body=body,
            table=table,
            speakers=speakers,
            inp=ready.inp,
            check=check,
            input_hash=input_hash(payload),
            missing_previous=missing_previous,
        )

    # ── 생성 루프 ───────────────────────────────────────────────────
    def _generate(self, prepared: _Prepared, models: tuple[str, str]) -> _Outcome:
        outcome = _Outcome()
        inp = prepared.inp
        redactions = _redactions(inp)
        parsed = self._call(
            outcome,
            "synopsis",
            lambda: self._llm.complete_structured(
                model=models[0],
                system=self._prompts.synopsis_system().text,
                user=user_message(inp),
                schema=SYNOPSIS_SCHEMA,
                purpose=PURPOSE_SYNOPSIS,
            ),
            _parse_sentences,
            redactions,
        )
        if parsed is None:
            outcome.failure = ISOLATION_SYNOPSIS_CALL_FAILED
            return outcome
        outcome.drafts = [
            _Draft(id=f"s{index:02d}", text=text, cited=lines)
            for index, (text, lines) in enumerate(parsed, start=1)
        ]
        for draft in outcome.drafts:
            self._check(draft, prepared)
            outcome.initial_defects.update(draft.defects)
        if not self._verify(outcome, prepared, models[1], [d for d in outcome.drafts if not d.defects]):
            return outcome

        pending = [d for d in outcome.drafts if d.defects]
        while pending and outcome.rounds < self._config.rewrite_rounds:
            outcome.rounds += 1
            fixes = self._rewrite(outcome, prepared, models[0], pending)
            if fixes is None:
                outcome.rewrite_failed = True
                break
            changed: list[_Draft] = []
            for draft in pending:
                fix = fixes.get(draft.id)
                if fix is None:
                    continue  # 답이 없는 문장은 그대로 다음 라운드로(한도 뒤면 버린다)
                action, text, lines = fix
                if action == FIX_DROP or not text.strip():
                    draft.dropped = True
                    continue
                if _claim_key(text) in draft.rejected:
                    # 검증기가 이미 부정한 문장을 그대로 다시 냈다. 다시 검증하면 같은 주장에 판정을 한 번
                    # 더 뽑는 셈이라(적발률 74%면 두 번 더 뽑을 때 놓칠 확률이 26%에서 59%로 오른다) 부정
                    # 판정을 그대로 두고 다음 라운드로 넘긴다 — 한도 뒤에도 같으면 버린다.
                    draft.rewritten = True
                    outcome.resubmitted += 1
                    continue
                draft.text, draft.cited, draft.rewritten = text, lines, True
                draft.verdict, draft.reason = None, ""
                self._check(draft, prepared)
                changed.append(draft)
            if not self._verify(outcome, prepared, models[1], [d for d in changed if not d.defects]):
                return outcome
            pending = [d for d in pending if not d.dropped and d.defects]
        for draft in pending:
            draft.dropped = True  # 한도 뒤에도 남은 결함 문장 — 가리지 않고 뺀다
        return outcome

    def _check(self, draft: _Draft, prepared: _Prepared) -> None:
        result = check_sentence(draft.text, draft.cited, prepared.check)
        draft.lines = result.lines
        draft.defects = result.codes
        draft.terms = result.terms

    def _verify(self, outcome: _Outcome, prepared: _Prepared, model: str, drafts: Sequence[_Draft]) -> bool:
        """결함 없는 문장을 한 콜로 독립 검증한다. 콜이 끝내 실패하면 격리 사유를 남기고 거짓."""
        if not drafts:
            return True
        inp = prepared.inp
        items = [VerifyItem(id=d.id, text=d.text, lines=d.lines, terms=d.terms) for d in drafts]
        wanted = {d.id for d in drafts}
        verdicts = self._call(
            outcome,
            "verify",
            lambda: self._llm.complete_structured(
                model=model,
                system=self._prompts.verify_system().text,
                user=verifier_user(inp, items, context_rows=self._config.context_rows),
                schema=VERDICT_SCHEMA,
                purpose=PURPOSE_VERIFY,
            ),
            lambda raw: _parse_verdicts(raw, wanted),
            _redactions(inp),
        )
        if verdicts is None:
            outcome.failure = ISOLATION_VERIFIER_UNAVAILABLE
            return False
        for draft in drafts:
            verdict, reason = verdicts.get(draft.id, (VERDICT_UNSUPPORTED, _MISSING_VERDICT_REASON))
            draft.verdict, draft.reason = verdict, clip_verifier_reason(reason)
            if verdict != VERDICT_SUPPORTED:
                outcome.unsupported_verdicts += 1
                draft.rejected.add(_claim_key(draft.text))
                # 확인을 넘긴 고유명사가 있는 문장은 그 용어도 지적한다 — 재작성이 용어를 풀어 쓰거나 그
                # 표기가 있는 줄을 인용하게.
                draft.defects = (DEFECT_UNSUPPORTED, *((TERM_UNVERIFIED,) if draft.terms else ()))
        return True

    def _rewrite(
        self, outcome: _Outcome, prepared: _Prepared, model: str, pending: Sequence[_Draft]
    ) -> dict[str, tuple[str, str, tuple[int, ...]]] | None:
        inp = prepared.inp
        items = [
            SentenceToFix(id=d.id, text=d.text, lines=d.cited, problems=d.defects, verifier_reason=d.reason)
            for d in pending
        ]
        wanted = {d.id for d in pending}
        return self._call(
            outcome,
            "rewrite",
            lambda: self._llm.complete_structured(
                model=model,
                system=self._prompts.rewrite_system().text,
                user=rewrite_user(inp, items),
                schema=REWRITE_SCHEMA,
                purpose=PURPOSE_REWRITE,
            ),
            lambda raw: _parse_fixes(raw, wanted),
            _redactions(inp),
        )

    def _call(
        self,
        outcome: _Outcome,
        kind: str,
        send: Callable[[], str],
        parse: Callable[[str], Any],
        redactions: Sequence[ObservedRedaction],
    ) -> Any:
        """콜 1회 + 파싱·전송 실패 재호출(`call_retry_k`). 끝내 실패하면 None."""
        for _attempt in range(1 + self._config.call_retry_k):
            outcome.calls[kind] += 1
            try:
                with observed_redactions(*redactions):
                    raw = send()
            except AttributeError:
                # 산문 채널 회귀(구조화 메서드 부재)는 전송 실패가 아니다 — 격리로 접으면 채널 어긋남이
                # 결정적 스위트에서 숨는다.
                raise
            except Exception as exc:
                if getattr(exc, "aborts_run", False):
                    # 런 중단 사유(콜 예산 소진·provider 계정 차단)는 재호출로 흡수하지 않는다 — 흡수하면
                    # 검증 불가 격리로 기록되고 같은 입력 시도 횟수가 올라, 계정이 풀린 뒤에도 그 회차가
                    # 재시도 상한에 묶인다(앞서 낸 줄거리 콜 비용도 버려진다).
                    raise
                continue  # 전송 실패도 같은 재호출 예산을 쓴다
            parsed = parse(raw)
            if parsed is not None:
                return parsed
        return None

    # ── 저장 ───────────────────────────────────────────────────────
    def _record(
        self,
        n: int,
        models: tuple[str, str],
        decided_at: datetime | None,
        ctx: NodeContext,
        **fields: Any,
    ) -> SynopsisRecord:
        versions = self._prompts.versions()
        return SynopsisRecord(
            anime_id=ctx.job.anime_id,
            episode_ordinal=n,
            model=models[0],
            prompt_version=versions[PURPOSE_SYNOPSIS],
            rewrite_prompt_version=versions[PURPOSE_REWRITE],
            verifier_model=models[1],
            verifier_prompt_version=versions[PURPOSE_VERIFY],
            rule_version=RULE_VERSION,
            basis_decided_at=decided_at,
            generated_trace_id=ctx.observer.trace_id,
            **fields,
        )

    def _isolate_without_calls(
        self, ctx: NodeContext, n: int, models: tuple[str, str], decided_at: datetime | None, reason: str
    ) -> RunResult:
        """자막 부재·조회 에러 — 콜 0으로 격리한다(입력 해시는 사유·모델·문면만 — 자막을 못 읽었다)."""
        digest = input_hash(
            {"n": n, "rule": RULE_VERSION, "reason": reason, "models": list(models),
             "prompts": self._prompts.versions()}
        )
        record = self._record(
            n, models, decided_at, ctx, status=STATUS_ISOLATED, isolation_reason=reason, input_hash=digest
        )
        self._put_isolated(record)
        ctx.observer.mark(MarkerKind.ISOLATION, subject=_subject(n), detail=reason, alerting=True)
        return RunResult(output_hash=digest, isolated=True, detail={"reason": reason})

    def _put_isolated(self, record: SynopsisRecord) -> SynopsisRecord:
        """격리 판 — 직전 판이 같은 입력의 격리면 시도 수만 올린다(같은 실패를 판으로 쌓지 않는다)."""
        latest = self._store.latest(record.anime_id, record.episode_ordinal)
        if latest is not None and latest.status == STATUS_ISOLATED and latest.input_hash == record.input_hash:
            self._store.bump_attempt(record.anime_id, record.episode_ordinal, latest.version)
            return latest
        return self._store.put_isolated(record)

    def _persist(
        self,
        ctx: NodeContext,
        n: int,
        models: tuple[str, str],
        decided_at: datetime | None,
        prepared: _Prepared,
        outcome: _Outcome,
    ) -> RunResult:
        drafts = outcome.drafts
        accepted = {
            d.id
            for d in drafts
            if not d.dropped and not d.defects and d.verdict == VERDICT_SUPPORTED and d.lines
        }
        reason = outcome.failure
        if reason is None and len(accepted) < self._config.min_sentences:
            reason = ISOLATION_TOO_FEW_SENTENCES
        dropped = len(drafts) - len(accepted)
        drop_ratio = dropped / len(drafts) if drafts else 0.0
        thin = reason is None and drop_ratio > self._config.drop_signal_ratio
        body = prepared.body
        stats: dict[str, Any] = {
            "sentences": len(drafts),
            "accepted": len(accepted) if reason is None else 0,
            "dropped": dropped if reason is None else len(drafts),
            "rewritten": sum(1 for d in drafts if d.rewritten),
            "unsupported_verdicts": outcome.unsupported_verdicts,
            "resubmitted_unchanged": outcome.resubmitted,
            "initial_defects": dict(sorted(outcome.initial_defects.items())),
            "final_defects": dict(
                sorted(Counter(code for d in drafts if d.id not in accepted for code in d.defects).items())
            ),
            "terms_to_confirm": sum(1 for d in drafts if d.terms),
            "calls": dict(sorted(outcome.calls.items())),
            "rewrite_failed": outcome.rewrite_failed,
            "drop_ratio": round(drop_ratio, 4),
            "thin": thin,
            "rendered_lines": len(prepared.inp.lines),
            "long_tail": body.long_tail,
            "name_forms": len(prepared.table.forms),
            "missing_previous": list(prepared.missing_previous),
        }
        sentences = tuple(
            _sentence(index, draft, accepted=draft.id in accepted and reason is None)
            for index, draft in enumerate(drafts, start=1)
        )
        record = self._record(
            n,
            models,
            decided_at,
            ctx,
            status=STATUS_ISOLATED if reason is not None else STATUS_ACCEPTED,
            isolation_reason=reason,
            input_hash=prepared.input_hash,
            track=body.track,
            subtitle_digest=body.digest,
            line_count=body.line_count,
            cut_line=body.cut_line,
            ending_source=body.ending_source,
            preview_start=body.preview_start,
            recap_lines=body.recap_lines,
            opaque_speakers=sum(1 for value in prepared.speakers.values() if _VOICE_RENDER.match(value)),
            name_table=prepared.table.entries(),
            overview_digest=None,
            rewrite_rounds=outcome.rounds,
            stats=stats,
            sentences=sentences,
        )
        detail = {
            "sentences": len(drafts),
            "accepted": stats["accepted"],
            "rewrite_rounds": outcome.rounds,
            "calls": stats["calls"],
        }
        if reason is not None:
            self._put_isolated(record)
            ctx.observer.mark(MarkerKind.ISOLATION, subject=_subject(n), detail=reason, alerting=True)
            return RunResult(
                output_hash=prepared.input_hash, isolated=True, detail={**detail, "reason": reason}
            )
        stored = self._store.put_accepted(record)
        if thin:
            # 얇은 줄거리가 조용히 나가지 않게 — 게시를 막지 않는 검수 신호다.
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=_subject(n),
                detail=f"버린 문장 비율 {drop_ratio:.2f} > {self._config.drop_signal_ratio} — 얇은 줄거리",
                alerting=False,
            )
        return RunResult(
            output_hash=input_hash({"synopsis": prepared.input_hash, "version": stored.version}),
            isolated=False,
            detail={**detail, "version": stored.version, "thin": thin},
        )


# ── 응답 파싱 ─────────────────────────────────────────────────────────
def _lines_of(value: Any) -> tuple[int, ...] | None:
    if not isinstance(value, list):
        return None
    return tuple(n for n in value if isinstance(n, int) and not isinstance(n, bool))


def _parse_sentences(raw: str) -> list[tuple[str, tuple[int, ...]]] | None:
    """줄거리 응답 → (문장, 인용) 목록. JSON 깨짐·`sentences` 부재는 None(전체 실패 — 재호출)."""
    try:
        data = json.loads(raw)
        items = data["sentences"]
    except (json.JSONDecodeError, KeyError, TypeError):
        return None
    if not isinstance(items, list):
        return None
    out: list[tuple[str, tuple[int, ...]]] = []
    for item in items:
        if not isinstance(item, dict) or not isinstance(item.get("text"), str):
            continue  # 개별 항목 형식 깨짐 — 그 문장만 뺀다
        text = item["text"].strip()
        lines = _lines_of(item.get("lines"))
        if text:
            out.append((text, lines or ()))
    return out


def _parse_fixes(raw: str, wanted: set[str]) -> dict[str, tuple[str, str, tuple[int, ...]]] | None:
    """재작성 응답 → id → (동작, 문장, 인용). 요청하지 않은 id는 버린다."""
    try:
        data = json.loads(raw)
        items = data["fixes"]
    except (json.JSONDecodeError, KeyError, TypeError):
        return None
    if not isinstance(items, list):
        return None
    out: dict[str, tuple[str, str, tuple[int, ...]]] = {}
    for item in items:
        if not isinstance(item, dict):
            continue
        fid, action = item.get("id"), item.get("action")
        if fid not in wanted or action not in (FIX_REWRITE, FIX_DROP) or fid in out:
            continue
        text = item.get("text") if isinstance(item.get("text"), str) else ""
        out[fid] = (action, text.strip(), _lines_of(item.get("lines")) or ())
    return out


def _parse_verdicts(raw: str, wanted: set[str]) -> dict[str, tuple[str, str]] | None:
    """검증 응답 → id → (판정, 사유). 어휘 밖 판정은 뒷받침 안 됨으로 읽는다(fail-closed)."""
    try:
        data = json.loads(raw)
        items = data["verdicts"]
    except (json.JSONDecodeError, KeyError, TypeError):
        return None
    if not isinstance(items, list):
        return None
    out: dict[str, tuple[str, str]] = {}
    for item in items:
        if not isinstance(item, dict) or item.get("id") not in wanted or item["id"] in out:
            continue
        verdict = item.get("verdict")
        reason = item.get("reason") if isinstance(item.get("reason"), str) else ""
        out[item["id"]] = (verdict if verdict == VERDICT_SUPPORTED else VERDICT_UNSUPPORTED, reason)
    return out


# ── 보조 ─────────────────────────────────────────────────────────────
def _sentence(seq: int, draft: _Draft, *, accepted: bool) -> SynopsisSentence:
    if accepted:
        return SynopsisSentence(
            seq=seq,
            text=draft.text,
            line_anchors=draft.lines,
            state=SENTENCE_ACCEPTED,
            rewritten=draft.rewritten,
            verdict=draft.verdict,
            verifier_reason=draft.reason or None,
        )
    anchors = draft.lines or tuple(n for n in draft.cited if n >= 1)
    return SynopsisSentence(
        seq=seq,
        text=scrub_long_japanese(draft.text),
        line_anchors=anchors,
        state=SENTENCE_DROPPED,
        rewritten=draft.rewritten,
        defects=draft.defects,
        verdict=draft.verdict,
        verifier_reason=scrub_long_japanese(draft.reason) or None,
    )


def _redactions(inp: SynopsisInput) -> tuple[ObservedRedaction, ...]:
    """관측 사본에서 가릴 자막 줄 — 렌더된 줄마다(검증 발췌는 줄 단위로 흩어져 실린다)."""
    return tuple(ObservedRedaction(text=render_line(line), label="자막", lines=1) for line in inp.lines)


def _subject(n: int) -> str:
    return f"synopsis:n={n}"


_CLAIM_NOISE = re.compile(r"[^0-9a-z]+")


def _claim_key(text: str) -> str:
    """같은 주장인지 가르는 대조 키 — 대소문자·공백·문장 부호만 다른 문장은 같은 문장이다."""
    return _CLAIM_NOISE.sub(" ", text.casefold()).strip()


class InactiveSynopsisNode:
    """자막 줄거리 단계가 조립되지 않은 파이프라인의 자리 — 단위 0, 격리율 0/0.

    DAG는 노드 전량 조립을 요구한다. 줄거리 저장소·운영 절·두 모델 배정 가운데 하나라도 없으면(자막 사용이
    꺼진 작품의 조립 대부분) 이 자리가 선다. 그 상태에서 자막 원천 회차가 실효 범위에 있으면 수집이 잡을
    세운다(`CollectSettings.subtitle_synopsis_stage`가 꺼져 있다) — 줄거리 없이 추출이 격리만 쌓고 잡이 계속
    가는 반쪽 산출을 막는 것은 수집 쪽이다.
    """

    node_id: str = SUBTITLE_SYNOPSIS

    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> Sequence[Unit]:
        return []

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:  # pragma: no cover - 계획 0이라 불리지 않는다
        raise RuntimeError("조립되지 않은 자막 줄거리 단계에 단위가 왔다")

    def exists(self, unit: Unit) -> bool:
        return False

    def verdict(self, job: JobSpec) -> Verdict:
        return Verdict(
            character=TerminationCharacter.ISOLATE_PROCEED,
            satisfied=True,
            detail={"assembled": False},
        )
