"""③′ score 노드 — 자막∪Fandom union 대비 3축 채점(forward-bleed 검역 judge).

이 스토리 첫 실체 judge. forward-bleed = 게시 검역(차단 신호 — validated 조건 ②),
hallucination·coverage-gap = 자문. **판정 규칙 코드·프롬프트 이중 강제**:
  - forward-bleed 플래그 = 적극적 미래 증거 요건(미래 회차 자막 사실 일치 등). "이번 화 자막 부재"
    단독 근거 금지. 플래그에 미래 증거 인용 필수 — 심판은 프롬프트에 실린 **증거 목록의 일련번호만**
    인용하고, 좌표(회차·라인)는 코드가 번호를 해석해 파생한다(지어낼 좌표 자리 자체가 없다).
  - 인용 검증 실패 = **지적 꼬리 재호출 1회**(상수 — 파싱·전송 실패 예산과 분리) 후에도 실패면
    **플래그 유지 + 채점 품질 마커**(코드가 해제하지 않는다 — 과소검출=누출, 해제는 사람만,
    fail-safe). 재호출 응답의 플래그는 보수 합집합이다(재호출이 플래그를 내려도 해제 아님).
채점 실패(K 소진) delta = '채점 미완 격리' 마커 + fold 제외(검역 fail-open 차단 — 과차단 방향).
버퍼 확보 실패 시 구간 말단 delta에 검역 증거 축소 마커(ⓑ).
"""

from __future__ import annotations

import json
import re
import unicodedata
from typing import TYPE_CHECKING

from gates.name_exposure import surface_match_core
from llm.prompts_subtitle import SCORE_RECHECK_SCHEMA, SCORE_SCHEMA
from observability.trace import MarkerKind
from orchestration.dag import SCORE
from orchestration.hashing import input_hash, unit_key
from orchestration.nodes import RunResult, TerminationCharacter, Unit, Verdict

from pipeline.extract.vocab import DELTA_PROVENANCE_COLLECTED, EntityKind
from pipeline.subtitle.enums import StopReason, SubtitleFactEvidence, SubtitleFactType
from pipeline.subtitle.ranges import compute_episode_scope
from pipeline.subtitle.records import ForwardBleedEvidence, ReliabilityScore

if TYPE_CHECKING:
    from collections.abc import Callable, Sequence

    from llm.client_extract import StructuredExtractionClient
    from llm.prompts_subtitle import SubtitlePromptStore
    from orchestration.config import JobConfigSnapshot
    from orchestration.job import JobSpec
    from orchestration.nodes import NodeContext

    from pipeline.subtitle.config import SubtitleConfig
    from pipeline.subtitle.ports import DeltaPort, DeltaRef, EpisodeAxisPort, RegistryPort
    from pipeline.subtitle.records import SubtitleFact
    from pipeline.subtitle.store import SubtitleStore

MODEL_ROLE = "scoring"  # 상위 추론 티어(생성과 분리)


class ScoreNode:
    """`score` 노드(ISOLATE_PROCEED — 채점 미완 delta 격리). 러너가 reconcile 후 집행."""

    node_id: str = SCORE

    def __init__(
        self,
        *,
        store: SubtitleStore,
        delta_port: DeltaPort,
        axis: EpisodeAxisPort,
        llm: StructuredExtractionClient,
        prompts: SubtitlePromptStore,
        subtitle_config: SubtitleConfig,
        registry: RegistryPort | None = None,
        synopsis: Callable[[int, int], Sequence[str] | None] | None = None,
    ) -> None:
        self._store = store
        self._delta_port = delta_port
        self._axis = axis
        self._llm = llm
        self._prompts = prompts
        self._config = subtitle_config
        # 검역의 엔티티 대조 어휘(delta 엔티티 → 표시명) — 미배선(None)이면 대조 축 없이 좌표
        # 실재 검증만으로 후퇴한다(종전 동작 — 축이 없다고 판정이 느슨해지지는 않는다).
        self._registry = registry
        # (작품, 회차) → 자막 원천 회차의 검증 통과 줄거리 문장(위키 원천 회차·줄거리 없음 = None). 채점
        # 근거와 환각 지목 재확인이 함께 쓴다 — 미배선(None)이면 줄거리 없는 근거·재확인 없음(위키 원천 회차와
        # 같은 갈래).
        self._synopsis = synopsis
        # 회차 공용 미래 증거 뭉치 캐시 — (선별분, 절단 수, 면제 일련번호). 값이 같은 입력의
        # 결정적 산출이라 병렬 유닛 경합이 무해하다(열화 산출은 캐시에 넣지 않는다).
        self._episode_evidence_cache: dict[
            tuple[int, int], tuple[tuple[SubtitleFact, ...], int, frozenset[int]]
        ] = {}
        # 작품별 이름 표면 첫 공개 회차(대조 키 → 컷오프 회차). 채점 단계 안에서는 자막 사실이 안
        # 바뀌므로(파생이 앞 단계) 잡 동안 한 번 읽는다 — 조회 실패는 캐시에 넣지 않는다.
        self._first_reveal_cache: dict[int, dict[str, int]] = {}
        # 직전 계획에서 정리한 옛 채점 행 수 — 판정 detail로 나가 단계 상태에 남는다(조용한 삭제 금지).
        self._pruned_scores = 0

    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> Sequence[Unit]:
        anime = job.anime_id
        deltas = self._delta_port.deltas(anime)
        self._pruned_scores = self._prune_stale_scores(anime, deltas)
        return [
            Unit(
                node=self.node_id,
                key=unit_key(self.node_id, "delta", anime=anime, delta=d.delta_id),
                coords={"anime": anime, "delta": d.delta_id},
            )
            for d in deltas
        ]

    def _prune_stale_scores(self, anime: int, deltas: Sequence[DeltaRef]) -> int:
        """이번에 채점할 delta 집합 밖의 옛 채점 행 제거 — 반환 = 제거 행 수.

        delta 단위 id가 본문 해시를 성분으로 가지므로 재추출로 본문이 바뀌면 옛 키의 행이 남는다.
        소멸 경로가 없으면 그 행들이 격리율 분모와 보강 후보 모수를 실재하지 않는 delta로 부풀린다.
        정리 기준을 **방금 계획한 그 집합**으로 두는 것이 요점이다 — 다른 경로로 유효 집합을 다시
        세우면 계획과 정리가 갈리고, 갈린 만큼이 곧 오삭제다.

        계획이 공집합이면 아무것도 지우지 않는다. 상류(회차축·추출)가 아직 비어 있는 구간과 "전부
        스테일"이 겉보기로 같은데, 후자로 오판하면 검역 플래그(게시 차단 신호)까지 통째로 사라진다 —
        그 뒤 그 delta를 다시 채점할 계획도 없으므로 검역이 조용히 풀린 상태가 된다.
        """
        if not deltas:
            return 0
        return self._store.prune_reliability_scores(anime, {d.delta_id for d in deltas})

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        anime = ctx.job.anime_id
        delta_id = str(unit.coords["delta"])
        delta = self._delta_port.get_delta(anime, delta_id)
        if delta is None:
            return RunResult(output_hash=input_hash({"score": "missing", "d": delta_id}), isolated=False)

        if delta.provenance == DELTA_PROVENANCE_COLLECTED:
            # **수집 유래는 채점 축이 원리적으로 성립하지 않는다.** 카탈로그에서 결정적으로 받아
            # 적은 메타데이터(주제가 제목·아티스트 같은 것)라 자막에도 원작 산문에도 서사 근거가
            # 없고, 회차 스탬프도 수집의 결정적 매핑이라 LLM 추론이 한 번도 안 걸린다. 그런데
            # 환각 판정의 기준이 「양 소스 무근거」라 이 갈래는 **무근거가 보장된다** — 실측으로
            # live5·7·8·9 네 런 전부에서 예외 없이 켜졌고, 검수 표면 20행 중 6행이 이것이었다.
            # 검역(미래 누출)도 마찬가지로 성립하지 않는다(회차를 모델이 고른 것이 아니다).
            #
            # 유닛을 계획에서 빼지 않고 **결정적 통과 행을 쓴다** — 행이 없으면 접기가 그 delta를
            # 무검사로 통과시키는 fail-open이 되살아나고, 완결 판정이 채점 행 수 일치를 요구하므로
            # 매 잡 재진입 루프가 된다.
            return self._persist_score(
                ctx,
                delta,
                {
                    "confidence_score": 1.0,
                    "forward_bleed": False,
                    "hallucination": False,
                    "coverage_gap": False,
                },
                evidence=(),
                evidence_valid=True,
                truncated=0,
                citation_recalls=0,
            )

        model = ctx.config.models[MODEL_ROLE]
        # 선별 뭉치를 여기서 **한 번만** 떠서 렌더·해석·검증에 같은 객체로 관통시킨다 — 렌더와
        # 해석이 각각 캐시를 재조회하면 병렬 유닛의 첫 계산 경합·열화 재계산 창에서 프롬프트의
        # 번호와 해석의 번호가 다른 우주를 볼 수 있다(본 적 없는 사실의 좌표가 영속되는 방향).
        try:
            selected, truncated, exempt = self._shared_future_evidence(
                anime, delta.episode_ordinal
            )
            synopsis = self._episode_synopsis(delta)
            union = self._union_evidence(delta, selected, synopsis)
        except Exception:
            # 채점 입력 조립(증거 선별·줄거리 읽기·union 렌더의 저장/축 조회) 실패도 「채점을 못 받았다」다 —
            # 예외가 노드 밖으로 나가면 행이 안 남고, fold는 행 없음을 격리로 읽지 않는다(fail-open).
            return self._record_scoring_incomplete(ctx, delta)
        # 줄거리가 실린 채점만 그 근거를 읽는 법을 덧붙인 문면을 받는다 — 위키 원천 회차의 문면은 그대로다.
        system = self._prompts.score_system(synopsis=bool(synopsis)).text
        parsed = self._score_with_retries(model, system, delta, union)
        if parsed is None:
            return self._record_scoring_incomplete(ctx, delta, truncated=truncated)

        evidence, valid, feedback, dropped = self._resolve_and_validate(
            delta, parsed, selected, exempt
        )
        recalls = 0
        if bool(parsed["forward_bleed"]) and not valid and selected:
            # 인용 지적 재호출 — 정확히 1회(상수). 파싱·전송 실패 예산(derive_retry_k)과 분리된
            # 성격의 실패(형식은 맞고 내용이 틀림)라 그 예산을 갉아먹지 않는다. 선별 우주가
            # 공집합이면 재호출하지 않는다 — 인용할 번호 자체가 없어 회복 확률이 0인 콜이다.
            recalls = 1
            retry = self._score_citation_feedback(model, system, delta, union, feedback)
            if retry is not None:
                merged = _merge_flags_conservative(parsed, retry)
                evidence, valid, _feedback, dropped = self._resolve_and_validate(
                    delta, merged, selected, exempt
                )
                parsed = merged
            if valid:
                ctx.observer.mark(
                    MarkerKind.ISOLATION,
                    subject=f"score:{delta.delta_id}",
                    detail="인용 지적 재호출 — 유효 인용 회복",
                    alerting=False,
                )
        parsed, hallucination_claims = self._hallucination_gated(ctx, delta, parsed)
        if hallucination_claims:
            parsed, hallucination_claims = self._synopsis_recheck(
                ctx, delta, model, parsed, hallucination_claims
            )
        if dropped and not bool(parsed["forward_bleed"]):
            # 플래그가 꺼진 응답의 해석 불가 번호는 판정에 안 쓰이지만 흔적 없이 버리면 심판의
            # 인용 위생 신호가 그 표본만큼 빈다 — 비경보 관측만 남긴다.
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"score:{delta.delta_id}",
                detail=f"비플래그 응답의 해석 불가 인용 {dropped}건 폐기(판정 무영향)",
                alerting=False,
            )
        return self._persist_score(
            ctx, delta, parsed,
            evidence=evidence, evidence_valid=valid,
            hallucination_claims=hallucination_claims,
            truncated=truncated, citation_recalls=recalls,
        )

    def _hallucination_gated(
        self, ctx: NodeContext, delta: DeltaRef, parsed: dict
    ) -> tuple[dict, tuple[str, ...]]:
        """환각 플래그의 인용 관문 — delta 본문에 실재하는 인용이 하나도 없으면 플래그를 내린다.

        통과한 유효 인용은 함께 돌려줘 채점 행에 영속된다(자문 사유 상세의 재료 — 식별자만으로는
        검수자가 무엇이 걸렸는지 볼 수 없었다).

        전방 누출과 같은 인용 규율이되 실패 방향이 반대다: 저쪽은 차단 축이라 검산 실패 시 플래그
        유지 + 마커(과소검출=누출)지만, 이쪽은 자문 축이라 과차단 논거가 없다 — 인용을 못 만드는
        판정은 「delta의 무엇이 무근거인지 말하지 못한 것」이라 세우지 않는다(강하 사실은 비경보
        관측으로 남긴다 — 조용한 소실 금지).
        """
        if not bool(parsed.get("hallucination")):
            return parsed, ()
        raw = parsed.get("hallucination_claims")
        items = raw if isinstance(raw, list) else []
        valid = [
            item["claim"]
            for item in items
            if isinstance(item, dict)
            and isinstance(item.get("claim"), str)
            and _claim_in_delta(item["claim"], delta.content)
        ]
        if valid:
            return parsed, tuple(valid)
        ctx.observer.mark(
            MarkerKind.ISOLATION,
            subject=f"score:{delta.delta_id}",
            detail=f"환각 플래그 강하 — 유효 인용 0건(인용 {len(items)}건 중 delta 본문 실재 0)",
            alerting=False,
        )
        return {**parsed, "hallucination": False}, ()

    def _synopsis_recheck(
        self, ctx: NodeContext, delta: DeltaRef, model: str, parsed: dict, claims: tuple[str, ...]
    ) -> tuple[dict, tuple[str, ...]]:
        """자막 원천 회차의 환각 지목을 그 회차의 검증 통과 줄거리로 다시 본다 — 뒷받침된 지목만 내린다.

        채점도 줄거리를 근거로 받지만(`_union_evidence`) delta를 통째로 보고 무근거 구절을 고르는 판정이라,
        줄거리 문장의 재서술을 여전히 짚는 일이 있다. 이 콜은 지목마다 근거 줄거리 문장 번호를 대게 하고
        코드가 그 번호와 고유명을 검산한다 — 줄거리 문장은 문장마다 자막과 대조해 검증을 통과한 것이라, 그
        문장이 뒷받침하는 지목은 자막 근거가 있는 서술이다. 전방 누출 플래그는 건드리지 않는다.

        실패 방향은 지목 유지다: 재확인 콜이 실패하거나 응답이 깨지면 채점 판정 그대로 둔다(내린 사실과 실패는
        비경보 관측으로 남긴다 — 조용한 소실 금지).
        """
        if self._synopsis is None:
            return parsed, claims
        try:
            sentences = tuple(self._synopsis(delta.anime_id, delta.episode_ordinal) or ())
            facts = self._current_fact_lines(delta) if sentences else []
        except Exception:
            # 이미 받은 채점 판정이 재확인 재료 조회 실패로 유실되면 행이 안 남는다(fold 무검사 통과) —
            # 재확인 없이 채점 판정을 그대로 남긴다.
            sentences, facts = (), []
        if not sentences:
            return parsed, claims
        system = self._prompts.score_recheck_system().text
        user = self._prompts.score_recheck_user(sentences, facts, delta.content, claims)
        reply: dict | None = None
        for _ in range(1 + self._config.derive_retry_k):
            try:
                raw = self._llm.complete_structured(
                    model=model, system=system, user=user, schema=SCORE_RECHECK_SCHEMA,
                    purpose="subtitle:score-recheck",
                )
            except Exception:
                continue
            reply = _parse_recheck(raw)
            if reply is not None:
                break
        if reply is None:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"score:{delta.delta_id}",
                detail=f"환각 지목 재확인 실패 — 지목 {len(claims)}건 유지",
                alerting=False,
            )
            return parsed, claims
        supported = _recheck_supported(
            reply, claims, sentences, character_names=self._character_name_words(delta.anime_id)
        )
        remaining = tuple(claim for no, claim in enumerate(claims, start=1) if no not in supported)
        if supported:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"score:{delta.delta_id}",
                detail=(
                    f"환각 지목 {len(supported)}건 해제 — 자막 줄거리 문장이 뒷받침"
                    f"(남은 지목 {len(remaining)}건)"
                ),
                alerting=False,
            )
        if not remaining:
            return {**parsed, "hallucination": False}, ()
        return parsed, remaining

    def _character_name_words(self, anime: int) -> frozenset[str]:
        """작품 레지스트리 인물 표시명의 라틴 낱말(접은 형태) — 재확인 이름 관문이 글머리 낱말도 보게 한다.

        공개 회차로 거르지 않는다 — 뒤 회차에야 나오는 이름이 이 회차 서술에 들어온 것이 관문이 막을
        모양이다. 인물만 싣는 이유: 능력·전투 표시명은 「Powers」·「Attack」 같은 보통 낱말로 지은 것이 많아,
        실으면 글머리 보통 낱말이 이름으로 잡혀 정당한 해제를 막는다. 미배선·조회 실패는 빈 집합이다(관문이
        글머리 낱말을 안 보는 종전 동작으로 후퇴 — 재확인 판정을 없애지는 않는다).
        """
        if self._registry is None:
            return frozenset()
        try:
            listing = self._registry.entity_listing(anime, reveal_ordinal=_ANY_REVEAL)
        except Exception:
            return frozenset()
        return frozenset(
            _bare(word)
            for entity_id, display in listing
            if _entity_kind(entity_id) == EntityKind.CHARACTER.value
            for word in _WORD.findall(display)
        )

    def _score_with_retries(self, model: str, system: str, delta: DeltaRef, union: str) -> dict | None:
        """K회 재호출까지 채점 시도. 전체 실패(파싱 깨짐·전송 실패) 잔여면 None(채점 미완).

        채널은 structured output(`SCORE_SCHEMA` 강제)이다 — 산문 채널로 두면 프롬프트 문면이 JSON을
        요구하지 않는 한 실 모델이 산문을 돌려주고, 여기 재호출 예산이 전량 파싱 실패로 소진돼
        **전 delta가 채점 미완 격리**로 떨어진다(격리율 1.00 → 러너 차단 전환. 스모크 실측).
        """
        user = self._prompts.score_user(delta.content, union)
        attempts = 1 + self._config.derive_retry_k
        for _ in range(attempts):
            try:
                raw = self._llm.complete_structured(
                    model=model, system=system, user=user, schema=SCORE_SCHEMA,
                    purpose="subtitle:score",
                )
            except Exception:
                # **전송 실패도 채점 실패다**. 종전엔 예외가 그대로 위로 나가 노드 예외로 끝났고,
                # 그 delta에는 채점 행이 아예 안 생겼다 — fold는 「행 없음」을 격리로 읽지 않으므로
                # 채점을 못 받은 delta가 무검사로 뷰까지 갔다(실측: 추출 26건 중 4건이 채점 없이
                # 격리 표시도 없는 채로 통과). 파싱 실패는 격리하는데 전송 실패는 통과시키는,
                # 같은 실패 계열의 정반대 처리였고 통과 쪽이 fail-open 방향이다.
                continue
            parsed = _parse_score(raw)
            if parsed is not None:
                return parsed
        return None

    def _score_citation_feedback(
        self, model: str, system: str, delta: DeltaRef, union: str, feedback: str
    ) -> dict | None:
        """인용 지적 재호출 1콜 — 지적 문면은 `score_user` **꼬리**에 붙는다(공유 접두 보존).

        전송·파싱 실패면 None(원 판정 유지) — 재호출은 회복 기회지 새 실패 축이 아니다. 문면은 첫 채점과
        같은 것을 받는다(줄거리 실린 채점의 재호출이 위키 문면으로 바뀌면 같은 근거를 다르게 읽는다).
        """
        user = self._prompts.score_user(delta.content, union, feedback=feedback)
        try:
            raw = self._llm.complete_structured(
                model=model, system=system, user=user, schema=SCORE_SCHEMA,
                purpose="subtitle:score",
            )
        except Exception:
            return None
        return _parse_score(raw)

    def _resolve_and_validate(
        self,
        delta: DeltaRef,
        parsed: dict,
        selected: tuple[SubtitleFact, ...],
        exempt: frozenset[int],
    ) -> tuple[tuple[ForwardBleedEvidence, ...], bool, str, int]:
        """번호 인용 해석 + 검증 — (해석된 증거, 유효 여부, 지적 문면, 해석 불가 건수).

        인용 우주 = 호출측이 렌더에 쓴 **바로 그** 선별분(인자로 관통 — 캐시 재조회 금지). 번호가
        우주 밖(범위 밖·정수 아님·중복)이거나 해석 사실에 승계할 앵커가 없으면 무효 인용이다 —
        judge가 좌표를 지어낼 자리 자체가 없고, 앵커 없는 사실에 좌표를 지어 붙이는 폴백도 두지
        않는다(보강의 FACT_ANCHORLESS와 같은 fail-safe). 좌표(회차·첫 앵커)는 해석된 사실에서
        코드가 파생한다.

        엔티티 대조는 해석된 사실에 그대로 적용한다: 면제 집합(`exempt` — 엔티티 축 빈 사실의
        **선별 일련번호**, 보라고 넣은 증거)은 건너뛰고, 스크립트가 갈려 판정 불가인 매처는 제외,
        판정 가능한 대조가 전무하면 번호 실재만으로 유효(축 부재가 판정을 느슨하게도 엄격하게도
        만들지 않는다). 플래그가 꺼져 있으면 검증 없이 해석분만 돌려준다(해석 불가 건수는 관측용).
        지적 문면은 실패 종류별 결정적 문장이다(원문 비저장 — 번호·건수만).
        """
        raw = parsed.get("forward_bleed_evidence", [])
        # 스칼라·비배열 응답 방어 — 여기서 던지면 채점 행이 안 남아 fold 무검사 통과(fail-open)로
        # 되돌아간다(전송 실패를 막은 것과 같은 계열). provider 스키마 강제는 코드 쪽 계약이 아니다.
        raw_items = raw if isinstance(raw, list) else []
        evidence: list[ForwardBleedEvidence] = []
        problems: list[str] = []
        seen: set[int] = set()
        for item in raw_items:
            no = item.get("evidence_no") if isinstance(item, dict) else None
            if isinstance(no, bool) or not isinstance(no, int) or not 1 <= no <= len(selected):
                problems.append(f"인용 번호가 증거 목록 범위(1..{len(selected)}) 밖이다")
                continue
            if no in seen:
                problems.append(f"번호 {no}를 중복 인용했다")
                continue
            seen.add(no)
            claim = item.get("delta_claim") if isinstance(item, dict) else None
            if claim is not None and not _claim_in_delta(claim, delta.content):
                # **무근거라고 지목한 서술이 delta에 실재해야** 한다. 번호만 받던 동안은 「이
                # delta에 관련된 미래 증거가 있다」는 답이 곧 게시 차단이었고, 그 답은 등장인물이
                # 이어지는 작품에서 거의 항상 참이라 판정이 정보를 담지 못했다. 인용이 본문에 없으면
                # 그 플래그는 delta의 무엇을 가리키는지 말하지 못한 것이라 근거로 세우지 않는다.
                problems.append(f"번호 {no}의 무근거 서술 인용이 delta 본문에 없다")
                continue
            fact = selected[no - 1]
            if not fact.line_anchors:
                problems.append(f"번호 {no}의 사실은 승계할 줄 앵커가 없다")
                continue
            evidence.append(
                ForwardBleedEvidence(
                    future_ordinal=fact.episode_ordinal,
                    line=fact.line_anchors[0],
                    evidence_no=no,
                    version_hash=fact.version_hash,
                    delta_claim=claim if isinstance(claim, str) else "",
                )
            )
        resolved = tuple(evidence)
        if not bool(parsed["forward_bleed"]):
            return resolved, True, "", len(problems)
        if not raw_items:
            return (), False, """[비공개] 인용 없는 forward-bleed 판정의 재호출 지적. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""", 0
        if problems:
            return resolved, False, "; ".join(problems), len(problems)
        checks: list[bool] = []
        for ev in resolved:
            if ev.evidence_no in exempt:
                continue  # 예약 축 — 엔티티 축 빈 증거로 넣은 것이라 대조 면제(판정 불가).
            fact = selected[ev.evidence_no - 1]
            matchers = self._entity_matchers(
                delta.anime_id, delta.entity_ids, reveal_ordinal=fact.episode_ordinal
            )
            usable = _compatible_matchers(matchers, fact)
            if usable:
                checks.append(_fact_mentions_any(fact, usable))
        if checks and not any(checks):
            return resolved, False, """[비공개] 무관 증거 인용의 재호출 지적. 공개 저장소에서는 프롬프트 본문을 제외했습니다.""", 0
        return resolved, True, "", 0

    def _persist_score(
        self,
        ctx: NodeContext,
        delta: DeltaRef,
        parsed: dict,
        *,
        evidence: tuple[ForwardBleedEvidence, ...],
        evidence_valid: bool,
        hallucination_claims: tuple[str, ...] = (),
        truncated: int = 0,
        citation_recalls: int = 0,
    ) -> RunResult:
        anime = ctx.job.anime_id
        forward_bleed = bool(parsed["forward_bleed"])
        # 판정 규칙(코드 강제): forward-bleed 플래그는 적극적 미래 증거 인용 실재를 요구. 인용 검증
        # 실패면(재호출 후에도) 플래그 유지 + 채점 품질 마커(코드가 해제하지 않는다 — fail-safe,
        # 과소검출=누출).
        quality_marker = False
        if forward_bleed and not evidence_valid:
            quality_marker = True
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"score:{delta.delta_id}",
                detail="forward-bleed 증거 인용 검증 실패 — 플래그 유지",
                alerting=True,
            )

        # 검역 증거 축소 = 버퍼 확보 실패 **또는 상한 절단** — 절단도 「검역이 미래 증거 일부를
        # 못 보고 판정했다」는 같은 의미 축이고, 이 플래그가 채점 행에 영속되는 축소 관측이다
        # (RunResult.detail도 스텝 행에 영속되지만 채점 행 자체의 축은 이 플래그다).
        reduced = self._buffer_evidence_reduced(ctx.job, delta) or truncated > 0
        self._store.put_reliability_score(
            ReliabilityScore(
                anime_id=anime,
                delta_id=delta.delta_id,
                target_kind="delta",
                confidence_score=_clamp_unit(float(parsed["confidence_score"])),
                forward_bleed=forward_bleed,
                hallucination=bool(parsed["hallucination"]),
                coverage_gap=bool(parsed["coverage_gap"]),
                evidence=evidence,
                hallucination_claims=hallucination_claims,
                scoring_quality_marker=quality_marker,
                quarantine_evidence_reduced=reduced,
                stop_reason=StopReason.PASS.value,
                scored_evidence_cap=self._config.score_future_evidence_cap,
            )
        )
        # forward-bleed delta는 검역(게시 차단 — publish 소관)이지 score 노드 격리가 아니다(비격리 진행).
        digest = input_hash({"score": delta.delta_id, "fb": forward_bleed})
        # 상한 절단 수 — 선별이 실제로 잘라낸 값(재계산 아님). detail은 러너가 스텝 행에
        # 영속한다(pipeline_step_state.detail — 회차 좌표 단위 사후 진단).
        return RunResult(
            output_hash=digest,
            isolated=False,
            detail={"future_evidence_truncated": truncated, "citation_recalls": citation_recalls},
        )

    def _record_scoring_incomplete(
        self, ctx: NodeContext, delta: DeltaRef, *, truncated: int = 0
    ) -> RunResult:
        """채점 실패(K 소진 — 파싱 깨짐이든 전송 실패든) = '채점 미완 격리' 마커 + fold 제외 대상.

        두 실패를 같은 자리로 보내는 것이 fail-open 차단의 전부다: 어느 쪽이든 **이 delta는 채점을
        못 받았다**가 사실이고, 행을 남기지 않으면 fold가 그 사실을 알 방법이 없다.

        증거 축소 관측은 성공 경로와 같은 산식으로 남긴다 — 종전에는 이 경로가 절단 수를 버려,
        「증거가 줄어든 채로 채점을 시도했는가」가 격리 행에서 영구 미상이었다(재판정 시 우선순위
        판단 재료 소실).

        **완료 행은 덮지 않는다**: cap 재진입 재채점이 K 소진으로 끝났을 때 미완 행으로 덮으면
        직전의 정당한 판정(검역 플래그 포함)이 지워지고 그 delta가 fold에서 통째로 사라진다 —
        직전 판정 유지가 과차단 방향이고, exists가 여전히 재진입을 요구하므로 다음 잡이 재시도한다.
        """
        existing = self._store.reliability_score(ctx.job.anime_id, delta.delta_id)
        if existing is not None and not existing.scoring_incomplete_isolated:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"score:{delta.delta_id}",
                detail="재채점 실패(K 소진) — 직전 완료 판정 유지",
                alerting=True,
            )
            return RunResult(
                output_hash=input_hash({"score": "recheck-failed", "d": delta.delta_id}),
                isolated=True,
            )
        try:
            reduced = self._buffer_evidence_reduced(ctx.job, delta) or truncated > 0
        except Exception:
            # 격리 행 기록이 관측 계산보다 우선이다 — 축 조회가 여기서도 던지면 「채점 미완」이라는
            # 사실 자체가 유실된다. 축소 여부는 미상(False)으로 접고 행은 반드시 남긴다.
            reduced = truncated > 0
        self._store.put_reliability_score(
            ReliabilityScore(
                anime_id=ctx.job.anime_id,
                delta_id=delta.delta_id,
                target_kind="delta",
                confidence_score=0.0,
                quarantine_evidence_reduced=reduced,
                scoring_incomplete_isolated=True,  # fold 제외 대상(무플래그 무검사 통과 0)
                stop_reason=StopReason.K_REACHED.value,
                scored_evidence_cap=self._config.score_future_evidence_cap,
            )
        )
        ctx.observer.mark(
            MarkerKind.ISOLATION,
            subject=f"score:{delta.delta_id}",
            detail="채점 미완 격리(fold 제외)",
            alerting=True,
        )
        return RunResult(
            output_hash=input_hash({"score": "incomplete", "d": delta.delta_id}), isolated=True
        )

    # ── union·증거 검증 ─────────────────────────────────────────────
    def _union_evidence(
        self, delta: DeltaRef, selected: Sequence[SubtitleFact], synopsis: Sequence[str] = ()
    ) -> str:
        """자막∪Fandom union 근거 — 이번 회차 자막 + (자막 원천 회차면) 줄거리 + 선별 미래 사실 + Fandom.

        검역(forward-bleed) 판정 대상에 미래 회차 자막 사실을 judge 입력으로 공급해야 forward_bleed
        플래그의 미래 증거 인용이 정보상 가능하다(리뷰 C — 누락 시 검역 품질 무력화). 미래 사실은 회차
        번호를 병기해 judge가 좌표 맥락을 읽을 수 있게 한다. 자막 단독 SSOT 금지(union).

        선별분은 호출측(run)이 `_shared_future_evidence`로 한 번 떠서 넘긴다 — 여기서 캐시를 다시
        읽으면 렌더와 해석이 다른 우주를 볼 수 있다. 이번 회차 줄에서 예고(is_preview) 사실은 뺀다:
        예고 대사는 정의상 다음 화 내용이라 「이번 회차 자막 근거」로 실리면 심판이 다음 화 내용을
        이번 회차의 정당 근거로 읽는 누설 통로가 된다(미래 증거 축으로는 facts_after 유래로 정상
        공급된다).

        자막 원천 회차의 줄거리(`synopsis` — 검증 통과 문장, 추출 입력과 같은 글)는 위키 원천 회차의 위키
        줄거리와 같은 자리의 근거다. 위키 원천 회차의 채점은 추출 입력인 위키 글을 근거로 보는데, 자막 원천
        회차에서 추출 입력을 빼 두면 채점이 줄거리를 옮긴 서술을 「근거 없음」으로 짚는다 — 파일럿에서 자막
        원천 회차 delta의 29~58%가 환각으로 켜졌고(위키 원천 2~10%), 줄거리에 있는 4화 사건이 5화 자막에만
        있다며 전방 누출로 게시 차단된 일도 있었다. 줄거리 문장은 문장마다 같은 회차 자막 줄과 대조해 검증을
        통과했고 입력에서 엔딩 뒤·예고 꼬리와 복습 줄을 뺀 글이라, 이번 회차 근거로 읽어도 미래 회차 내용이
        근거로 들어오지 않는다. 그 대신 「줄거리를 옮긴 서술은 다 근거가 있다」로 느슨해지지 않게 문면이
        줄거리에 없는 구체화·규칙·전제·이름을 환각으로 못박는다(`score_system(synopsis=True)`). 위키 원천
        회차는 `synopsis`가 비어 종전과 바이트까지 같다. 이번 회차 근거끼리 모이도록 파생 사실 바로 뒤, 미래
        증거 앞에 둔다.
        """
        anime, ep = delta.anime_id, delta.episode_ordinal
        current = self._current_fact_lines(delta)
        plot = [f"[자막 줄거리 {no}] {text}" for no, text in enumerate(synopsis, start=1)]
        # 일련번호는 **회차 단위**로 매긴다(delta별이 아니라) — 같은 회차 모든 delta가 같은 접두를
        # 받아야 provider 접두 캐시가 성립하고, 번호→사실 해석도 같은 우주에서 결정적이다.
        future = [
            f"[증거 {no}] [자막 미래 회차{f.episode_ordinal}] {f.content}"
            for no, f in enumerate(selected, start=1)
        ]
        fandom = [f"[Fandom] {s}" for s in self._axis.fandom_evidence(anime, ep)]
        return "\n".join(current + plot + future + fandom)

    def _episode_synopsis(self, delta: DeltaRef) -> tuple[str, ...]:
        """그 회차의 검증 통과 줄거리 문장 — 위키 원천 회차·줄거리 없는 회차·미배선은 빈 값(종전 근거 그대로).

        읽기 실패는 던진다 — 호출측이 채점 입력 조립 실패로 받아 채점 미완 격리로 남긴다. 빈 값으로 삼키면
        자막 원천 회차가 줄거리 없이 채점돼 줄거리를 옮긴 서술이 다시 환각·전방 누출로 짚힌다.
        """
        if self._synopsis is None:
            return ()
        return tuple(self._synopsis(delta.anime_id, delta.episode_ordinal) or ())

    def _current_fact_lines(self, delta: DeltaRef) -> list[str]:
        """이번 회차 자막 파생 사실 줄(예고 사실 제외) — 채점 근거와 환각 재확인이 같은 줄을 받는다."""
        ep = delta.episode_ordinal
        return [
            f"[자막 회차{ep}] {f.content}"
            for f in self._store.active_facts(delta.anime_id, ep)
            if not f.is_preview
        ]

    def _shared_future_evidence(
        self, anime: int, episode_ordinal: int
    ) -> tuple[tuple[SubtitleFact, ...], int, frozenset[int]]:
        """회차 공용 미래 증거 뭉치 — (선별분, 절단 수, 면제 일련번호). 회차 단위 캐시.

        회차 공용인 이유는 채점 프롬프트의 접두 공유(비용) 계약이다 — 근거 뭉치는 그 회차의 모든
        delta가 똑같이 받아야 provider 접두 캐시가 성립한다(`score_user`). 선별분의 순서가 곧
        일련번호 우주라 정렬은 **명시 전순서**(회차·배치 지문·앵커·본문)다 — 스토어 순서에 위임하면
        어댑터마다 번호가 갈려 운영과 테스트가 다른 번호를 본다. 선별은 4단이다:

        ① **보수적 중복 접기** — 정규화 완전 일치만 접는다(부분 유사 금지). 같은 말의 중복 제거지
          증거 축소가 아니므로 절단 수에 세지 않는다(상한 미발동 경로에도 적용).
        ② **fact_type 티어 선점** — 이름 공개·사망은 delta 관련성과 무관한 전역 결정적 증거라
          우선 슬롯(cap//3 상한 — 무제한이면 후반부 사망 대량 작품에서 라운드로빈이 통째로 굶는다).
        ③ **delta별 관련 슬롯 라운드로빈** — 회차 합집합 어휘 하나로 고르면 한 delta의 대량 관련
          사실이 다른 delta의 소수 결정적 증거를 밀어내 그 delta의 누출이 원리적으로 미검출이 된다
          (반증 재현). 관련성 어휘의 공개 축은 열어 둔다(reveal ≤ 미래 최대 회차) — 후발 공개 표기
          (「Traitor Queen」류 정체 공개형)가 정확히 검역의 핵심 증거다. 내부 관련성 계산일 뿐
          표시명 목록이 프롬프트로 나가지 않아 조기 누설이 아니다.
        ④ **잔여 예약 상시화 = 회차 분산 표집** — 엔티티 축이 빈 사실(사건 서술)이 있는 한 상한의
          1/4을 항상 예약하고 구간 균등으로 뽑는다(가까운 순이면 원거리 회차의 누출 증거가
          구조적으로 0이 된다). 관련 사실이 상한을 채워도 예약 슬롯은 유지된다.

        예약분의 **선별 일련번호**를 함께 돌려주는 이유는 인용 검증과의 정합이다 — 예약분은
        「보라고 넣은」 엔티티 축 빈 증거라, 인용됐다고 무관 판정(품질 마커)하면 예약 슬롯과 대조가
        서로를 무효화한다. 면제 입자는 반드시 **사실(선별 위치) 단위**다 — (회차, 배치 지문) 키는
        version_hash가 배치 공유값이라 배치에 빈 사실 1건만 있어도 그 회차 인용 전체가 면제되는
        fail-open이 된다(반증 확인). 상한 미발동 경로에서도 같은 면제를 계산한다(전량 통과 시 예약
        면제를 못 받던 비대칭 해소). 관련 축 조회가 실패한 열화 산출은 면제 없음으로 세우고 **캐시에
        넣지 않는다** — 일시 오류 한 번이 그 회차의 대조 면제를 잡 끝까지 고정하면 안 된다.
        cap ≤ 0은 상한 미적용(로더는 양의 정수 강제 — 직접 구성 경로 방어). 캐시 값은 같은 입력의
        결정적 산출이라 병렬 유닛의 경합 덮어쓰기가 무해하다(동일 값).

        선별 **뒤에서** 이미 공개된 이름을 다시 부른 것뿐인 이름 공개 사실을 뺀다
        (`_repeats_revealed_name`). 이름 공개 사실은 이름이 불릴 때마다 회차마다 다시 서는데(대사 스캔·
        화자 표기는 결정적으로, 모델도 자기 회차만 보니 거듭), 2화에 이미 불린 이름의 7화 사실이 미래
        증거로 실리면 심판은 이번 회차 근거에 그 이름이 없다는 이유로 「이 이름은 미래 증거에만 있다」며
        검역 플래그를 세웠다. 빼기를 선별 앞에 두면 상한 경로의 구간 균등 표집 위치가 통째로 밀려,
        표집이 고르던 원거리 사건 증거가 선별 밖으로 나가 진짜 사건 누출을 놓친다(실호출 재현). 그래서
        표집은 빼기와 무관하게 같은 풀·같은 규칙으로 하고 그 결과에서만 빼며, 빈 칸을 다시 채우지
        않는다 — 다른 사실의 선별 집합은 빼기가 없을 때와 같고 일련번호만 당겨진다. 뺀 사실은 접기와
        같은 성격(새 정보 없는 중복 제거)이라 절단 수에 세지 않는다 — 절단 수는 상한이 잘라낸 나머지
        사실 수다. 공개 회차 조회가 실패하면 빼지 않고(종전 뭉치 — 과차단 방향) 캐시하지 않는다.
        """
        key = (anime, episode_ordinal)
        cached = self._episode_evidence_cache.get(key)
        if cached is not None:
            return cached
        first_reveals = self._first_name_reveals(anime)
        facts = self._store.facts_after(anime, episode_ordinal)
        ordered = _fold_duplicates(sorted(facts, key=_fact_sort_key))
        cap = self._config.score_future_evidence_cap
        groups, entityless, relevance_ok = self._relevance_groups(anime, episode_ordinal, ordered)
        repeats = _repeated_name_positions(ordered, first_reveals, episode_ordinal)
        cacheable = relevance_ok and first_reveals is not None

        if cap <= 0 or len(ordered) <= cap:
            kept = [i for i in range(len(ordered)) if i not in repeats]
            selected = tuple(ordered[i] for i in kept)
            exempt = _exempt_numbers(kept, entityless)
            result = (selected, 0, exempt)
            if cacheable:
                self._episode_evidence_cache[key] = result
            return result

        # 티어 슬롯도 구간 균등 표집이다 — 접두 절단이면 근거리 회차의 이름 스캔 사실이 티어를
        # 포화시켜, 티어의 존재 이유(원거리 결정적 증거의 생존 보장)가 정확히 원거리에서 죽는다
        # (예약 레인과 같은 논거).
        tier_candidates = [
            i
            for i, f in enumerate(ordered)
            if f.fact_type in (SubtitleFactType.NAME_REVEAL.value, SubtitleFactType.DEATH.value)
        ]
        picked: dict[int, None] = dict.fromkeys(_spread_sample(tier_candidates, cap // 3))
        reserve = cap // 4 if entityless else 0
        rr_groups = [[i for i in group if i not in picked] for group in groups]
        for i in _round_robin(rr_groups, max(0, cap - reserve - len(picked))):
            picked.setdefault(i, None)
        # 예약 슬롯은 엔티티 축 빈 잔여에서 **전용으로** 채운다 — 전체 잔여에 섞어 표집하면 관련
        # 사실이 예약 칸까지 차지해 예약이 사문화된다(상시화의 요점이 이 슬롯의 보장이다).
        entityless_remaining = [i for i in sorted(entityless) if i not in picked]
        for i in _spread_sample(entityless_remaining, min(reserve, cap - len(picked))):
            picked.setdefault(i, None)
        remaining = [i for i in range(len(ordered)) if i not in picked]
        for i in _spread_sample(remaining, cap - len(picked)):
            picked.setdefault(i, None)
        # 이미 공개된 이름의 재호출은 표집이 끝난 뒤에 뺀다 — 표집 위치를 옮기지 않는다.
        selected_idx = [i for i in sorted(picked)[:cap] if i not in repeats]
        selected = tuple(ordered[i] for i in selected_idx)
        exempt = _exempt_numbers(selected_idx, entityless)
        # 절단 수 = 상한이 실제로 잘라낸 값(접기·이름 재호출 빼기로 줄어든 수는 미계상 — 새 정보
        # 없는 중복 제거는 「검역이 증거 일부를 못 봤다」가 아니다).
        result = (selected, len(ordered) - len(repeats) - len(selected), exempt)
        if cacheable:
            self._episode_evidence_cache[key] = result
        return result

    def _first_name_reveals(self, anime: int) -> dict[str, int] | None:
        """이름 표면 대조 키 → 그 표면의 첫 공개 회차(작품 전 회차 자막 사실 기준). 조회 실패 = None.

        이름 정책의 자막 축과 같은 규칙으로 센다 — 표면이 있는 이름 공개 사실 전부(근거 축 무관),
        예고 구간 사실은 다음 화. 정책이 그 회차에 그 이름을 열어 두는데 검역만 미래 사건으로 읽으면
        두 판정이 서로를 반박한다. 대조 키는 파생이 한 회차 안의 같은 이름을 접을 때 쓰는 매처 좌표다
        (가운뎃점 폭·대소문자 흔들림 흡수 — 스크립트가 다른 표기는 잇지 않는다: 잇지 못하면 안 빼는
        쪽이라 과차단 방향).
        """
        cached = self._first_reveal_cache.get(anime)
        if cached is not None:
            return cached
        try:
            facts = self._store.facts_after(anime, _BEFORE_ANY_EPISODE)
        except Exception:
            return None
        first: dict[str, int] = {}
        for fact in facts:
            if fact.fact_type != SubtitleFactType.NAME_REVEAL.value or not fact.name_surface:
                continue
            surface_key = _name_key(fact.name_surface)
            if not surface_key:
                continue
            cutoff = fact.episode_ordinal + 1 if fact.is_preview else fact.episode_ordinal
            if cutoff < first.get(surface_key, cutoff + 1):
                first[surface_key] = cutoff
        self._first_reveal_cache[anime] = first
        return first

    def _relevance_groups(
        self, anime: int, episode_ordinal: int, ordered: Sequence[SubtitleFact]
    ) -> tuple[list[list[int]], set[int], bool]:
        """delta별 관련 사실 인덱스 그룹 + 엔티티 축 빈 인덱스 집합 + 조회 성공 여부.

        외부 의존(delta 목록·레지스트리) 실패는 관련 축 없이 진행한다 — 이 조회가 던져 채점 행
        자체가 안 남으면 fold가 무검사 통과시키는 fail-open이 된다(전송 실패를 막은 것과 같은
        계열). 실패 시 entityless는 **공집합**이다 — 전량으로 되돌리면 그 회차의 인용 대조가
        통째로 면제(과소검출 = 누출 방향)되므로, 열화는 면제 없음(과차단 방향)으로 세운다. 검증
        쪽 매처 조회는 자체 후퇴가 있어 이 실패가 판정을 조이지도 못한다(번호 실재 검증으로 후퇴).
        """
        entityless: set[int] = set(range(len(ordered)))
        groups: list[list[int]] = []
        if not ordered:
            return groups, entityless, True
        max_reveal = max(f.episode_ordinal for f in ordered)
        try:
            episode_deltas = [
                d for d in self._delta_port.deltas(anime) if d.episode_ordinal == episode_ordinal
            ]
            for d in episode_deltas:
                matchers = self._entity_matchers(
                    anime, d.entity_ids, reveal_ordinal=max_reveal, exclude_editor_named=False
                )
                if not matchers:
                    continue
                hits = [i for i, f in enumerate(ordered) if _fact_mentions_any(f, matchers)]
                if hits:
                    groups.append(hits)
                    entityless.difference_update(hits)
        except Exception:
            return [], set(), False
        return groups, entityless, True

    def _entity_matchers(
        self,
        anime: int,
        entity_ids: Sequence[str] | set[str],
        *,
        reveal_ordinal: int,
        exclude_editor_named: bool = True,
    ) -> tuple[_SurfaceMatcher, ...]:
        """엔티티들의 표시명 매처 — 레지스트리 등재분만, reveal ≤ 기준 회차, 쓸 수 없는 표면 제외.

        매처를 못 세우는 표시명(빈 문자열·정규화 후 잔여 0·1자 비라틴)은 **축 재료로 세지 않는다**
        — 세면 「재료는 있는데 대조는 원리적으로 불가」가 되어 정당한 인용마다 품질 마커가 뜬다
        (반증 확인 — CJK 표시명은 라틴 토큰이 0이다). 레지스트리 조회 실패는 축 부재 후퇴다 —
        여기가 던지면 채점 행이 안 남아 fold가 무검사 통과시킨다(fail-open 재개방 차단).

        같은 이유로 **자막이 이름을 부르지 않는 종류**(`_EDITOR_NAMED_KINDS`)도 재료로 세지 않는다
        — 표시명이 있어 매처는 서지만 대사에 그 이름이 나올 수 없어 대조가 원리적으로 불가하다.
        이 제외는 **인용 대조 전용**이다(`exclude_editor_named`) — 증거 선별(`_relevance_groups`)은
        전 종류를 그대로 쓴다: 선별에서도 빼면 그 매처가 붙들던 사실이 면제 축(대조 생략)으로
        넘어가 차단 축이 물러진다(fail-open 방향).
        """
        if self._registry is None or not entity_ids:
            return ()
        wanted = {
            e
            for e in entity_ids
            if not exclude_editor_named or _entity_kind(e) not in _EDITOR_NAMED_KINDS
        }
        if not wanted:
            return ()
        try:
            listing = self._registry.entity_listing(anime, reveal_ordinal=reveal_ordinal)
        except Exception:
            return ()
        matchers: list[_SurfaceMatcher] = []
        for entity_id, display in listing:
            if entity_id not in wanted:
                continue
            matcher = _surface_matcher(display)
            if matcher is not None:
                matchers.append(matcher)
        return tuple(matchers)

    def _buffer_evidence_reduced(self, job: JobSpec, delta: DeltaRef) -> bool:
        """ ⓑ — 버퍼 대상 존재하나 확보 실패 시 **생성 구간 실제 말단 delta**에 검역 증거 축소 마커.

        말단 키잉을 gen_end(요청 공간 값)가 아니라 생성 구간 내 **실제 최대 회차 delta**로 한다 —
        불연속 방영으로 gen_end에 delta가 없어도 마커가 반드시 발화하게(조용한 소실 금지, 리뷰 E).
        """
        scope = compute_episode_scope(job, self._axis, self._config.buffer_k)
        if not scope.buffer:
            return False  # 버퍼 대상 부재(정합적 공백 ⓐ)
        if len(self._store.facts_after(delta.anime_id, scope.gen_end)) > 0:
            return False  # 버퍼 증거 공급됨(ⓒ)
        # 버퍼 대상 존재 + 확보 실패 → 생성 구간 실제 말단 delta에 마킹.
        gen_ordinals = [
            d.episode_ordinal
            for d in self._delta_port.deltas(delta.anime_id)
            if scope.gen_start <= d.episode_ordinal <= scope.gen_end
        ]
        if not gen_ordinals:
            return False  # 생성 구간 delta 0건 — 보호 대상 없음
        return delta.episode_ordinal == max(gen_ordinals)

    def exists(self, unit: Unit) -> bool:
        """완결 = 행 있음 + 미완 아님 + **채점 당시 증거 상한이 현재 설정과 같음**.

        cap이 바뀌면(재측정 예정 값 🔴) 그 delta만 재진입해 재채점된다 — 반경이 cap 변경 순간으로
        예측 가능하다(증거 집합을 축에 넣으면 자막 수집마다 전량 재채점 — LLM 비용 폭발이라 배제).
        레거시 행(None)은 미지 통과가 아니라 1회 재진입이다(출연 축 결손 재진입 선례 — 격리·수기
        보호가 없는 upsert 자리라 강등이 없고, 안 하면 영영 발동하지 않는다).
        """
        score = self._store.reliability_score(int(unit.coords["anime"]), str(unit.coords["delta"]))
        return (
            score is not None
            and not score.scoring_incomplete_isolated
            and score.scored_evidence_cap == self._config.score_future_evidence_cap
        )

    def verdict(self, job: JobSpec) -> Verdict:
        """ISOLATE_PROCEED — 격리 = 채점 미완 delta(fold 제외). 미완율 > 임계 → 러너 차단 전환."""
        scores = [s for s in self._store.reliability_scores(job.anime_id) if s.target_kind == "delta"]
        denominator = len(scores)
        isolated = sum(1 for s in scores if s.scoring_incomplete_isolated)
        return Verdict(
            character=TerminationCharacter.ISOLATE_PROCEED,
            satisfied=True,
            isolated_count=isolated,
            isolation_denominator=denominator,
            detail={
                "scoring_incomplete": isolated,
                "deltas": denominator,
                "pruned_scores": self._pruned_scores,
            },
        )


_TOKEN = re.compile(r"[0-9a-z]+")
_NONASCII = re.compile(r"[^\x00-\x7f]")

# 표면 매처 — ("tokens", 라틴 토큰 시퀀스) 또는 ("substr", 정규화 부분 문자열). 라틴 이름은 토큰
# 경계 대조(「Ann」⊂「Anniversary」 오탐 방지), 비라틴(한글·가나·한자)은 부분 문자열 대조다 —
# 라틴 토큰화만 쓰면 CJK 표시명이 조용히 무토큰이 되어 대조가 원리적으로 불가한데 「축 재료
# 있음」으로 세어져, 비라틴 표시명 인물의 정당한 인용마다 품질 마커가 뜬다(반증 확인).
_SurfaceMatcher = tuple[str, object]

# 자막이 이름을 부르지 않는 엔티티 종류. 전투·사건의 이름(「Sugisawa High Curse Incident」)은 편집자가
# 붙인 것이라 대사에 나오지 않는다 — 그 표시명으로 매처를 세우면 「재료는 있는데 대조는 원리적으로
# 불가」가 되어(live9: 전투 delta 셋이 판정가능 증거 전량 무적중) 정당한 인용마다 지적 재호출·품질
# 마커·게시 차단이 뜬다. 이 종류의 delta는 엔티티 축 부재와 같은 좌표 실재 검증으로 후퇴한다.
_EDITOR_NAMED_KINDS: frozenset[str] = frozenset({EntityKind.BATTLE.value})
# 라틴 **글자** — 본문이 라틴 스크립트인지는 글자로 판정한다. `_TOKEN`은 숫자도 토큰으로 세므로 그것으로
# 판정하면 「10초 안에」 같은 한글 서술이 라틴 매처의 판정 대상이 되고, 그 매처는 원리적으로 안 잡혀
# 무관 판정이 선다(한국어 등재가 없는 능력처럼 라틴 표시명뿐인 엔티티에서 실제로 그랬다).
_LATIN_LETTER = re.compile(r"[a-z]")


# 작품 전 회차를 읽는 `facts_after` 하한 — 통산화 좌표는 이보다 작아질 수 없다.
_BEFORE_ANY_EPISODE = -(2**31)
# 서술이 이름 표면 하나뿐인 근거 축 — 결정적 스캔이 고정 문구에 표기만 담아 만든다.
_SURFACE_ONLY_EVIDENCE: frozenset[str] = frozenset(
    {SubtitleFactEvidence.SCAN_MENTION.value, SubtitleFactEvidence.SCAN_SPEAKER.value}
)
# 모델 파생 이름 공개 사실 중 서술이 「이름 하나 + 그 이름이 불렸다」뿐인 문형. 모델 서술은 자유문이라
# 같은 표면이어도 정체 연결(「본명이 밝혀졌다」「코드네임을 붙였다」)·다른 인물 이름(「A와 B라는 이름」)·
# 관계(「A가 B를 C라고 부른다」)를 싣는다 — 이 문형에 들지 않으면 새 정보로 보고 남긴다. 「본명」「정체」
# 「진짜 이름」은 명사 자리에 없으니 걸리지 않는다.
_BARE_NAME_CALL = re.compile(
    r"^(?P<name>\S+(?: \S+){0,2}?)(?:이라는|라는|의) (?:전체 )?(?:이름|호칭|명칭)(?:이|을) "
    r"(?:불린다|불렸다|부른다|불렀다|호명된다|호명됐다|언급된다|언급됐다|언급되었다|"
    r"드러난다|드러났다|밝혀진다|밝혀졌다|밝힌다|밝혔다|노출된다|노출됐다|노출되었다|"
    r"공개된다|공개됐다|공개되었다|표기된다|표기됐다|표기되었다|표시된다|표시됐다|표시되었다)\.?$"
)
# 이름 자리의 앞 어절이 이 글자로 끝나면 조사로 읽는다(「아시로와 호시나」「카프카가 레노」「점장의 아내」).
# 「이치카와 레노」처럼 이름이 이 글자로 끝나도 남기는 쪽으로 읽힌다 — 남기는 쪽이 과차단 방향이다.
# 이 자리에 오지 않는 조사(로·에·도)는 넣지 않는다 — 「아시로」「콘도」 같은 성을 괜히 남기게 된다.
_PARTICLE_ENDINGS = ("가", "이", "는", "은", "를", "을", "와", "과", "의")
_PRONOUN_TOKENS = frozenset({"자신", "자기", "자신의", "자기의", "그", "그녀", "그의", "그녀의"})


def _name_key(surface: str) -> str:
    """이름 표면 대조 키 — 매처가 실제로 세는 글자(접힘 후 분리자 제거 코어)."""
    return surface_match_core(surface)[1]


def _is_bare_name_call(content: str) -> bool:
    """서술이 「이름 하나 + 그 이름이 불렸다」뿐인가 — 그 밖의 정보가 실린 서술은 False."""
    match = _BARE_NAME_CALL.match(" ".join(content.split()))
    if match is None:
        return False
    tokens = match.group("name").split(" ")
    if any(t in _PRONOUN_TOKENS for t in tokens):
        return False
    return not any(t.endswith(_PARTICLE_ENDINGS) for t in tokens[:-1])


def _repeats_revealed_name(
    fact: SubtitleFact, first_reveals: dict[str, int], episode_ordinal: int
) -> bool:
    """미래 사실이 **이번 회차 이하에서 이미 공개된 이름을 다시 부른 것뿐**인가 — 선별에서 뺄 대상.

    「뿐」을 서술로 확인한다: 스캔 사실(`_SURFACE_ONLY_EVIDENCE`)은 고정 문구에 표기 하나만 담으니
    그 자체로 참이고, 모델 파생 사실은 서술이 「이름 하나 + 불렸다」 문형(`_is_bare_name_call`)일 때만
    참이다. 같은 표면이라도 정체 연결·다른 이름·관계를 실은 서술은 새 정보라 남는다. 사건·사망 사실은
    대상이 아니다. 대조는 표면 키로 한다 — 그 키가 이번 회차 이하에서 공개된 적이 없으면(첫 공개가
    미래이거나, 다른 스크립트 표기라 이어지지 않으면) 남는다.
    """
    if fact.fact_type != SubtitleFactType.NAME_REVEAL.value or not fact.name_surface:
        return False
    if fact.evidence not in _SURFACE_ONLY_EVIDENCE and not _is_bare_name_call(fact.content):
        return False
    surface_key = _name_key(fact.name_surface)
    return bool(surface_key) and first_reveals.get(surface_key, episode_ordinal + 1) <= episode_ordinal


def _repeated_name_positions(
    ordered: Sequence[SubtitleFact], first_reveals: dict[str, int] | None, episode_ordinal: int
) -> frozenset[int]:
    """풀 안에서 뺄 이름 재호출 사실의 위치 — 공개 회차를 못 읽었으면(None) 공집합(빼지 않는다)."""
    if not first_reveals:
        return frozenset()
    return frozenset(
        i for i, f in enumerate(ordered) if _repeats_revealed_name(f, first_reveals, episode_ordinal)
    )


def _entity_kind(entity_id: str) -> str:
    """엔티티 id의 종류 성분(`{작품}:{종류}:{슬러그}`) — 규약 밖 id는 빈 문자열."""
    parts = entity_id.split(":", 2)
    return parts[1] if len(parts) == 3 else ""


def _surface_matcher(surface: str) -> _SurfaceMatcher | None:
    """표시명 → 매처. 쓸 수 없는 표면(정규화 잔여 0·1자 비라틴)은 None(축 재료로 세지 않는다).

    1자 비라틴을 빼는 이유: 경계 없는 부분 문자열 대조라 「命」·「아」류 한 글자는 무관한 서술에
    우연히 들어가 무관 인용을 유효로 통과시킨다(오탐 방향 — 하한 미달은 좌표 후퇴가 안전하다).
    """
    folded = _fold(surface).strip()
    tokens = tuple(_TOKEN.findall(folded))
    if tokens:
        return ("tokens", tokens)
    if len(folded) >= 2:
        return ("substr", folded)
    return None


def _compatible_matchers(
    matchers: Sequence[_SurfaceMatcher], fact: SubtitleFact
) -> tuple[_SurfaceMatcher, ...]:
    """이 사실의 본문 스크립트로 판정 가능한 매처만 — 스크립트가 갈리면 판정 불가(제외).

    라틴 이름 매처는 본문에 라틴 글자가 없으면 원리적으로 안 잡히고(한글 서술 속 「미나」를
    「Mina」 매처는 못 본다), 비라틴 매처는 순 ASCII 본문에서 같다. 대조 불가를 무관 판정으로
    읽으면 정당한 인용마다 품질 마커가 뜬다 — 판정 불가는 좌표 검증 후퇴가 맞다. 라틴 판정은
    **글자**로 한다 — 숫자만 든 한글 서술은 라틴 본문이 아니다.
    """
    folded = [_fold(t) for t in (fact.content, fact.name_surface) if t]
    has_latin = any(_LATIN_LETTER.search(t) for t in folded)
    has_nonlatin = any(_NONASCII.search(t) for t in folded)
    return tuple(
        m
        for m in matchers
        if (m[0] == "tokens" and has_latin) or (m[0] == "substr" and has_nonlatin)
    )


def _fact_sort_key(fact: SubtitleFact) -> tuple[int, str, tuple[int, ...], str, str, str]:
    """선별·번호 부여의 명시 전순서 — (회차, 배치 지문, 앵커, 유형, 본문, 표면).

    번호가 인용 계약이 된 순간 동회차 내부 순서를 스토어에 위임할 수 없다(PG는 uuid5 순,
    인메모리는 삽입 순 — 같은 데이터에 다른 번호가 선다). 유형·표면까지 성분에 넣는 이유는
    같은 줄·같은 본문의 사실이 유형만 다르게 설 수 있어서다 — 남은 동률은 전 필드 동일 사실뿐이라
    어느 쪽이 앞이어도 번호 의미가 같다.
    """
    return (
        fact.episode_ordinal,
        fact.version_hash,
        fact.line_anchors,
        fact.fact_type,
        fact.content,
        fact.name_surface,
    )


_DEDUP_PUNCT = re.compile(r"[^\w\s]|_")
_DEDUP_WS = re.compile(r"\s+")


def _dedup_key(text: str) -> str:
    """접기 키 — NFC·casefold 후 문장부호 제거 + 공백 **축약**(제거 아님 — 완전 일치 대조용).

    공백을 통째로 지우면 띄어쓰기가 의미를 가르는 문장(「아버지가 방에」/「아버지 가방에」)이
    한 건으로 오접기된다 — 축약(연속 공백 → 한 칸)은 표기 흔들림만 흡수하고 어절 경계는 지킨다.
    """
    return _DEDUP_WS.sub(" ", _DEDUP_PUNCT.sub("", _fold(text))).strip()


def _fold_duplicates(ordered: Sequence[SubtitleFact]) -> list[SubtitleFact]:
    """보수적 중복 접기 — 정규화 **완전 일치만** 접는다(부분 유사·부분 문자열 금지).

    대표는 정렬 순서의 첫 등장 1건(가장 이른 회차). 정규화 잔여가 빈 본문은 접지 않는다 —
    문장부호뿐인 서로 다른 본문이 한 건으로 합쳐지는 오접기를 막는다. 예고(is_preview) 사실은
    본편 사실과 접지 않는다 — 동문이면 회차가 이른 예고분이 대표로 남아, 코드가 파생하는 인용
    좌표가 실제 장면이 아니라 예고편 줄을 가리키게 된다.
    """
    seen: set[tuple[bool, str]] = set()
    out: list[SubtitleFact] = []
    for fact in ordered:
        normalized = _dedup_key(fact.content)
        if normalized:
            key = (fact.is_preview, normalized)
            if key in seen:
                continue
            seen.add(key)
        out.append(fact)
    return out


def _exempt_numbers(
    selected_indices: Sequence[int] | range, entityless: set[int]
) -> frozenset[int]:
    """엔티티 축 빈 선별분의 **1-기반 일련번호** — 인용 대조 면제 집합.

    입자는 반드시 선별 위치(사실) 단위다 — (회차, 배치 지문) 키는 배치 공유값이라 빈 사실 1건이
    배치 전체를 면제시킨다(fail-open — 반증 확인).
    """
    return frozenset(
        no for no, i in enumerate(selected_indices, start=1) if i in entityless
    )


def _merge_flags_conservative(first: dict, second: dict) -> dict:
    """재호출 응답 병합 — 검역 플래그는 보수 합집합, 그 외(자문 축·증거·신뢰도)는 최종 응답 값.

    코드는 검역 플래그를 해제하지 않는다(fail-safe) — 재호출이 플래그를 내려도 한 번이라도 켜진
    forward_bleed는 유지된다. 자문 축(hallucination·coverage_gap)까지 합집합하면 인용이 틀렸던
    delta만 자문 판정 추첨을 두 번 받아 보강 유닛 모수가 인용 위생에 조건부로 부푼다 — fail-safe
    논거는 차단 축에만 성립한다.
    """
    merged = dict(second)
    merged["forward_bleed"] = bool(first.get("forward_bleed", False)) or bool(
        second.get("forward_bleed", False)
    )
    return merged


def _round_robin(groups: Sequence[Sequence[int]], budget: int) -> list[int]:
    """그룹별 한 칸씩 돌아가며 배정(중복 흡수) — 한 그룹의 대량이 다른 그룹을 밀어내지 않게."""
    picked: dict[int, None] = {}
    cursors = [0] * len(groups)
    progressed = True
    while len(picked) < budget and progressed:
        progressed = False
        for gi, group in enumerate(groups):
            while cursors[gi] < len(group) and group[cursors[gi]] in picked:
                cursors[gi] += 1
            if cursors[gi] < len(group):
                picked[group[cursors[gi]]] = None
                cursors[gi] += 1
                progressed = True
                if len(picked) >= budget:
                    break
    return list(picked)


def _spread_sample(items: Sequence[int], count: int) -> list[int]:
    """구간 균등 표집(결정적·양끝 포함) — 가까운 순 절단이 원거리 회차를 구조적으로 0으로 만들지
    않게.

    양끝 포함이 요점이다 — 시작 고정 보폭(`int(k * len/count)`)은 목록 말단을 구조적으로 배제해,
    「원거리 증거 생존」이라는 이 함수의 존재 이유가 정확히 최원거리 항목에서 죽는다(티어·예약
    레인 공용이라 둘 다 같은 편향을 받았다).
    """
    if count <= 0 or not items:
        return []
    if count >= len(items):
        return list(items)
    out: dict[int, None] = {}
    if count == 1:
        out[items[0]] = None
    else:
        last = len(items) - 1
        for k in range(count):
            out[items[round(k * last / (count - 1))]] = None
    for item in items:  # 반올림 중복분 보충 — 표집 수를 정확히 맞춘다.
        if len(out) >= count:
            break
        out.setdefault(item, None)
    return list(out)


def _claim_in_delta(claim: str, content: str) -> bool:
    """지목 인용이 delta 본문에 실재하는가 — 공백 접기 + NFC·casefold 부분 문자열.

    표기 정규화(_fold)를 함께 태운다 — 심판이 대소문자·유니코드 정규형을 흔들면 실재하는 인용이
    불일치로 떨어져, 차단 축(전방 누출)은 무효 인용 마커가, 자문 축(환각)은 플래그 강하가 억울하게
    선다. 부분 문자열 방향은 종전 그대로다(심판은 앞뒤를 잘라 옮긴다).
    """
    folded_claim = " ".join(_fold(claim).split())
    folded_content = " ".join(_fold(content).split())
    return bool(folded_claim) and folded_claim in folded_content

def _fact_mentions_any(fact: SubtitleFact, matchers: Sequence[_SurfaceMatcher]) -> bool:
    """사실이 표시명 하나라도 언급하는가.

    이름 노출 사실은 `name_surface`가 정본 표면이라 함께 대조한다(content는 서술이라 형식이 갈린다).
    """
    haystacks = [t for t in (fact.content, fact.name_surface) if t]
    folded = [_fold(t) for t in haystacks]
    token_seqs = [tuple(_TOKEN.findall(t)) for t in folded]
    for kind, value in matchers:
        if kind == "tokens":
            if any(_contains_sequence(seq, value) for seq in token_seqs):  # type: ignore[arg-type]
                return True
        elif any(str(value) in text for text in folded):
            return True
    return False


def _fold(text: str) -> str:
    return unicodedata.normalize("NFC", text).casefold()


def _contains_sequence(tokens: tuple[str, ...], needle: tuple[str, ...]) -> bool:
    """토큰 연속 부분열 포함 — 「Ann」⊂「Anniversary」류 부분 문자열 오탐을 토큰 경계로 막는다."""
    size = len(needle)
    return any(tokens[i : i + size] == needle for i in range(len(tokens) - size + 1))


def _parse_score(raw: str) -> dict | None:
    """score structured output 파싱. 필수 필드 결손·JSON 깨짐 = None(채점 미완 판별)."""
    try:
        data = json.loads(raw)
        for key in ("confidence_score", "forward_bleed", "hallucination", "coverage_gap"):
            if key not in data:
                return None
    except (json.JSONDecodeError, TypeError):
        return None
    return data


def _parse_recheck(raw: str) -> dict | None:
    """환각 재확인 응답 파싱 — JSON 깨짐·지목 목록 결손 = None(재확인 실패 — 지목 유지)."""
    try:
        data = json.loads(raw)
    except (json.JSONDecodeError, TypeError):
        return None
    if not isinstance(data, dict) or not isinstance(data.get("claims"), list):
        return None
    return data


def _recheck_supported(
    reply: dict,
    claims: Sequence[str],
    sentences: Sequence[str],
    *,
    character_names: frozenset[str] = frozenset(),
) -> frozenset[int]:
    """재확인 응답에서 받아들일 「뒷받침」 지목 번호(1-기반).

    받는 조건: 지목 번호가 범위 안이고, supported가 참이고, 근거 문장 번호가 하나 이상이면서 전부 목록 안이고,
    지목 서술의 고유명이 전부 그 회차 줄거리에 있다. 마지막 조건은 이 콜의 가장 나쁜 실패 — 줄거리에 없는
    이름(모델 세계 지식)을 「의역」으로 덮는 것 — 을 코드가 막는 자리다. 인용한 문장이 아니라 회차 줄거리
    전체에서 찾는 이유: 인물 카드의 역할 요약은 그 카드의 인물을 주어로 쓰는데 근거 문장은 그 인물을 이름
    대신 대명사로 받는 일이 흔해(파일럿 라벨 집합에서 인용 문장 한정이면 오경보 19건이 남았다), 인용 문장
    한정은 세계 지식 이름을 막는 몫보다 정당한 해제를 막는 몫이 컸다. 한 번호를 두 번 답하면 어느 쪽도 받지
    않는다(어느 답이 판정인지 정할 수 없다). 못 받은 지목은 그대로 남는다.

    글머리·문장 부호 뒤 낱말은 대문자가 문법이라 고유명으로 세지 않지만, 작품 레지스트리 인물 이름 낱말
    (`character_names`)과 같으면 이름으로 센다. 지목은 「Kafka …」처럼 인물을 주어로 여는 일이 많아(파일럿
    지목 71건 중 약 3분의 1), 이 자리를 비우면 줄거리에 없는 인물에게 행동을 돌린 서술이 관문을 그대로 지난다.
    """
    known = {_bare(word) for text in sentences for word in _WORD.findall(text)}
    seen: set[int] = set()
    repeated: set[int] = set()
    accepted: set[int] = set()
    for item in reply["claims"]:
        if not isinstance(item, dict):
            continue
        no = item.get("claim_no")
        if isinstance(no, bool) or not isinstance(no, int) or not 1 <= no <= len(claims):
            continue
        if no in seen:
            repeated.add(no)
            continue
        seen.add(no)
        refs = item.get("sentence_nos")
        if item.get("supported") is not True or not isinstance(refs, list) or not refs:
            continue
        if any(isinstance(r, bool) or not isinstance(r, int) or not 1 <= r <= len(sentences) for r in refs):
            continue
        if _claim_names(claims[no - 1], character_names) <= known:
            accepted.add(no)
    return frozenset(accepted - repeated)


_WORD = re.compile(r"[A-Za-z][A-Za-z'’-]*")
_SENTENCE_STOP = ".!?"
# 레지스트리 이름 낱말 조회의 공개 회차 상한 — 전 회차(포트가 「공개 회차 ≤ 기준」으로 거르므로 충분히 큰 수).
_ANY_REVEAL = 2**31 - 1


def _claim_names(text: str, character_names: frozenset[str]) -> set[str]:
    """지목에서 줄거리에 있어야 할 이름 낱말 — 문장 중간 대문자 낱말 + 자리 무관 레지스트리 인물 이름 낱말."""
    named = {
        bare
        for word in _WORD.findall(text)
        if word[0].isupper() and (bare := _bare(word)) in character_names
    }
    return _capitalized_inside(text) | named


def _capitalized_inside(text: str) -> set[str]:
    """글 첫머리·문장 부호 바로 뒤가 아닌 자리의 대문자 시작 낱말(접은 형태 — 소유격 꼬리는 뗀다).

    첫 낱말은 대문자가 문법이라 고유명인지 가릴 수 없어 세지 않는다 — delta 본문으로 가리려 해도 본문은 필드
    문자열을 공백으로 이은 것이라 필드 첫 낱말(「Scolds …」)이 문장 중간처럼 보인다.
    """
    found: set[str] = set()
    for match in _WORD.finditer(text):
        word = match.group()
        if not word[0].isupper():
            continue
        before = text[: match.start()].rstrip()
        if not before or before[-1] in _SENTENCE_STOP:
            continue
        found.add(_bare(word))
    return found


def _bare(word: str) -> str:
    folded = _fold(word).replace("’", "'")
    return folded[:-2] if folded.endswith("'s") else folded.rstrip("'")


def _clamp_unit(value: object) -> float:
    """confidence_score를 [0,1]로 클램프(NUMERIC(4,3) 정합·CHECK 위반 방어).

    비수치는 최저 신뢰로 접는다 — 스키마가 number를 강제하지만 여기서 던지면 채점 행 자체가
    유실된다(행 없음 = fold 무검사 통과 방향이라, 값 이상은 행 유실보다 싸다).
    """
    try:
        parsed = float(value)  # type: ignore[arg-type]
    except (TypeError, ValueError):
        return 0.0
    return max(0.0, min(1.0, parsed))
