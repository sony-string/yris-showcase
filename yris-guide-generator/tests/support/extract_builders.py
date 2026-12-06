"""extract 슬라이스 테스트 기판 — 고정 응답 LLM fake + delta 원응답 빌더(픽스처 규율).

LLM은 경계 인터페이스(`StructuredExtractionClient`) 뒤 fake로 고정한다 — 실 LLM 0(결정적 재현).
파싱 실패·타임아웃·에러 경로도 fake로 재현한다. 인용 원문·자막 원문의 관측 로그·픽스처
영속은 금지(라인 번호가 영속 앵커): 빌더는 quote를 검증용 전이로만 만든다.
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from pipeline.extract.errors import LlmCallError
from pipeline.extract.vocab import Block

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence


# ── 고정 응답 structured client fake ────────────────────────────────
@dataclass
class FakeStructuredClient:
    """`StructuredExtractionClient` fake — 응답 큐(순차 소비)·에러 주입·호출 추적(결정적).

    `responses`: str(JSON 응답) 또는 Exception(호출 실패 재현)의 순차 큐. 큐보다 호출이 많으면
    마지막 항목을 반복(예: [error] = 항상 실패). `calls`가 호출 예산(콜 수) 검증의 축이다.
    """

    responses: Sequence[str | Exception]
    calls: list[dict[str, Any]] = field(default_factory=list)

    def complete_structured(
        self, *, model: str, system: str, user: str, schema: Mapping[str, Any], purpose: str = ""
    ) -> str:
        self.calls.append(
            {"model": model, "system": system, "user": user, "schema": schema, "purpose": purpose}
        )
        idx = len(self.calls) - 1
        item = self.responses[idx] if idx < len(self.responses) else self.responses[-1]
        if isinstance(item, Exception):
            raise item
        return item

    @property
    def call_count(self) -> int:
        return len(self.calls)


def always_fails() -> FakeStructuredClient:
    """항상 호출 실패하는 fake(K 재호출 소진 → 격리 경로 재현)."""
    return FakeStructuredClient(responses=[LlmCallError("주입된 호출 실패(fake)")])


# ── 원응답(JSON 문자열) 빌더 ─────────────────────────────────────────
def cite(line: int, quote: str) -> dict[str, Any]:
    return {"line": line, "quote": quote}


def minimal_payload(block: Block | str) -> dict[str, Any]:
    """블록 계약 유도 스키마에 적합한 **최소 payload**(필수 필드만·배열은 하한만큼).

    픽스처 payload를 손으로 짜면 자유 어휘가 스위트를 통과해 실 추출의 계약 불일치를 은폐한다
    (뷰 전량 격리의 기전). 최소 payload는 유도 스키마에서 만들어지므로 계약이 개정되면 픽스처도
    같이 움직인다 — 어휘가 픽스처에 박히지 않는다.
    """
    from pipeline.extract.block_payload import payload_schema

    return _sample(payload_schema(Block(block) if isinstance(block, str) else block))


def filled_payload(block: Block | str, *, text: str = "fixture") -> dict[str, Any]:
    """최소 payload와 같은 유도지만 **배열마다 항목 1건**을 채운다(항목 경로가 실제로 도는 픽스처)."""
    from pipeline.extract.block_payload import payload_schema

    schema = payload_schema(Block(block) if isinstance(block, str) else block)
    return _sample(schema, floor=1, text=text)


def _sample(schema: Mapping[str, Any], *, floor: int = 0, text: str = "fixture") -> Any:
    # 열거 필드는 자리 채움 문자열이 곧 위반이다 — 첫 값을 쓴다(유도 스키마를 통과하는 픽스처).
    enum = schema.get("enum")
    if enum:
        return enum[0]
    kind = schema.get("type")
    if kind == "object":
        required = set(schema.get("required", ()))
        return {
            k: _sample(v, floor=floor, text=text)
            for k, v in schema["properties"].items()
            if k in required
        }
    if kind == "array":
        count = max(schema.get("minItems", 0), floor)
        if "maxItems" in schema:
            count = min(count, schema["maxItems"])
        return [_sample(schema["items"], floor=floor, text=text) for _ in range(count)]
    if kind == "integer":
        return 1
    if kind == "number":
        return 1.0
    if kind == "boolean":
        return True
    return text


def raw_delta(
    *,
    kind: str = "new",
    entity_kind: str = "character",
    name: str,
    confident: bool = True,
    payload: Mapping[str, Any] | None = None,
    citations: Sequence[dict[str, Any]],
    block: Block | str = "character-graph",
    continues: str | None = None,
) -> dict[str, Any]:
    """delta 1건의 원응답 조각. `payload` 미지정 = 그 블록의 계약 유도 최소 payload.

    `continues`는 주제 키 블록의 **이어받을 항목 지목**이다. None이면 필드를 아예 싣지 않는다 —
    파서가 부재를 '지목 없음'으로 읽으므로 기존 픽스처(신규 산출)는 그대로 통과한다.
    """
    delta = {
        "kind": kind,
        "entity_kind": entity_kind,
        "name": name,
        "confident": confident,
        "payload": dict(payload) if payload is not None else minimal_payload(block),
        "citations": list(citations),
    }
    if continues is not None:
        delta["continues"] = continues
    return delta


def extraction_json(
    *,
    deltas: Sequence[dict[str, Any]],
    reasoning_citations: Sequence[dict[str, Any]] | None = None,
    note: str = "근거 라인 인용",
    reasoning_first: bool = True,
    no_events: bool = False,
) -> str:
    """delta 원응답 JSON 문자열 — reasoning 최상단(추론-후-답변) 기본.

    `reasoning_first=False`면 deltas를 먼저 배치(순서 위반 재현 — 파서가 거부).
    dict 삽입 순서가 json.dumps/loads를 관통하므로 최상단 키 순서가 보존된다.
    `no_events=True`는 「이번 회차에 이 블록 사건 없음」 명시 선언(정상 0건 종료 재현).
    """
    reasoning = {"citations": list(reasoning_citations or []), "note": note}
    if reasoning_first:
        obj: dict[str, Any] = {"reasoning": reasoning, "deltas": list(deltas)}
    else:
        obj = {"deltas": list(deltas), "reasoning": reasoning}
    obj["no_events"] = no_events
    return json.dumps(obj, ensure_ascii=False)


# 재사용 픽스처 줄거리(줄 번호 1-기반). 라인 인용 대조의 결정적 앵커.
SAMPLE_LINES: tuple[str, ...] = (
    "Reg meets the guild leader at the northern gate.",  # 1
    "The leader hands Reg a sealed contract.",  # 2
    "Reg discovers the contract binds his ability to the guild.",  # 3
    "A rival named Sable watches from the shadows.",  # 4
)


# ── 레지스트리 엔티티·스냅샷 빌더 ─────────────────────────────────────
def entity_record(
    entity_id: str,
    *,
    kind: str = "character",
    anime_id: int = 42,
    origin_lane: str = "canon",
    origin_filler_arc_id: str | None = None,
    isolated: bool = False,
):
    from pipeline.extract.vocab import EntityKind, Lane
    from registry.entity import EntityRecord

    return EntityRecord(
        entity_id=entity_id,
        kind=EntityKind(kind),
        anime_id=anime_id,
        origin_lane=Lane(origin_lane),
        origin_filler_arc_id=origin_filler_arc_id,
        isolated=isolated,
    )


def snapshot(*records, anime_id: int = 42):
    from registry.snapshot import RegistrySnapshot

    return RegistrySnapshot(anime_id=anime_id, entities={r.entity_id: r for r in records})


def entity_name(
    entity_id: str,
    display_name: str,
    reveal_episode: int,
    *,
    is_real_name: bool = False,
    mask_of: str | None = None,
):
    from registry.entity import EntityName

    return EntityName(
        entity_id=entity_id,
        display_name=display_name,
        reveal_episode=reveal_episode,
        is_real_name=is_real_name,
        mask_of=mask_of,
    )


# ── delta층 채점 함수 fake(계약 — 통합 시 치환) ───────────────
@dataclass
class SequencedScorer:
    """고정 판정 픽스처 scorer(`DeltaLayerScorer` 계약). 판정 큐 순차 소비·마지막 반복."""

    verdicts: Sequence[Any]  # ScoreVerdict 큐
    calls: int = 0

    def score(self, outcome):
        idx = self.calls
        self.calls += 1
        return self.verdicts[idx] if idx < len(self.verdicts) else self.verdicts[-1]


def verdict(decision: str = "pass", *, confidence: float = 0.9, findings=()):
    from pipeline.extract.repair import Decision, ScoreVerdict

    return ScoreVerdict(decision=Decision(decision), confidence=confidence, findings=tuple(findings))


def unjudged_verdict(*failures: str):
    """심판 무판정 — 불합격이되 지적이 **정상적으로** 빈 판정(호출·파싱 전부 실패).

    실물이 내는 모양 그대로다: `HybridScorer`가 재호출 상한까지 판정을 못 받으면 결정적 검사분만
    들고 decision=fail·confidence=0.0으로 접는다.
    """
    from pipeline.extract.repair import Decision, ScoreVerdict

    return ScoreVerdict(
        decision=Decision.FAIL,
        confidence=0.0,
        findings=(),
        judge_unavailable=True,
        judge_failures=failures or ("call:LlmCallFailed",),
    )


def finding(criterion: str, target: str, *, repair_note: str = ""):
    from pipeline.extract.repair import Finding

    return Finding(criterion=criterion, target=target, reason="fixture", repair_note=repair_note)


def pass_scorer(confidence: float = 0.9) -> SequencedScorer:
    return SequencedScorer(verdicts=[verdict("pass", confidence=confidence)])


def always_safe(_outcome) -> bool:
    return True


def always_unsafe(_outcome) -> bool:
    return False


# ── 노드 통합 픽스처(SourceProvider·AxisProvider·NodeContext) ─────────
@dataclass
class DictSourceProvider:
    """(작품, 회차) → 줄거리 줄 픽스처(collect source_chunk 주입 대체)."""

    lines_by: Mapping[tuple[int, int], Sequence[str]]

    def lines(self, anime_id: int, episode_ordinal: int) -> Sequence[str]:
        return self.lines_by.get((anime_id, episode_ordinal), ())


@dataclass
class ListAxisProvider:
    """고정 회차축 픽스처(episode_axis 주입 대체)."""

    axes: Sequence[Any]  # EpisodeAxis

    def episodes(self, _job) -> Sequence[Any]:
        return self.axes


def episode_axis(episode_ordinal: int, *, lane: str = "canon", filler_arc_id: str | None = None):
    from pipeline.extract.node import EpisodeAxis
    from pipeline.extract.vocab import Lane

    return EpisodeAxis(
        episode_ordinal=episode_ordinal, lane=Lane(lane), filler_arc_id=filler_arc_id
    )


def blocks_const(*block_values: str):
    from pipeline.extract.vocab import Block

    blocks = [Block(b) for b in block_values]
    return lambda _job: blocks


def node_context(job, sink=None):
    """추출·정합 노드용 NodeContext — config 주입·trace 관찰자(스캐폴드 배선)."""
    from observability.trace import CollectingAlertSink, RunObserver
    from orchestration.nodes import NodeContext

    from tests.support.builders import config_snapshot

    sink = sink or CollectingAlertSink()
    return NodeContext(
        job=job,
        config=config_snapshot(),
        observer=RunObserver.for_job(job.job_id, sink),
    ), sink
