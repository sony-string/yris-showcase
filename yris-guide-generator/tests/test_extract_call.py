"""(재호출 소진분) — 추출 호출: (회차×블록)당 1콜·파싱/검증 실패 결정적 재호출.

대상: `pipeline.extract.call`. 성공 콜은 정확히 1콜(콜 예산). 파싱/호출/barren 실패는 결정적
재호출 K회 후 소진 → 예외(노드가 격리+마커·경보로 승격 — test_extract_node). 실 LLM 0(fake).
"""

from __future__ import annotations

import pytest
from llm.prompts_extract import EXTRACTION_DELTA
from pipeline.extract.call import ExtractionInput, generate_grounded
from pipeline.extract.errors import GroundingViolation, LlmCallError, SchemaViolation
from pipeline.extract.pure import KNOWN_ENTRY_SUMMARY_CHARS, KnownEntry, render_known_entries
from pipeline.extract.vocab import Block

from tests.support.extract_builders import (
    SAMPLE_LINES,
    FakeStructuredClient,
    always_fails,
    cite,
    extraction_json,
    raw_delta,
)


def _good_response() -> str:
    return extraction_json(
        deltas=[raw_delta(name="Reg", citations=[cite(1, "guild leader")])],
        reasoning_citations=[cite(1, "northern gate")],
    )


def _inp() -> ExtractionInput:
    return ExtractionInput(block=Block.CHARACTER_GRAPH, lines=SAMPLE_LINES)


def test_generate_grounded_uses_single_call_when_first_succeeds() -> None:
    # — 성공 콜은 (회차×블록)당 정확히 1콜(콜 예산).
    client = FakeStructuredClient(responses=[_good_response()])
    outcome = generate_grounded(client, model="gemini-3.5-flash", inp=_inp(), retries=2)
    assert client.call_count == 1
    assert len(outcome.grounded) == 1


def test_generate_grounded_injects_model_into_call() -> None:
    # 모델 주입 확인(코드 기본값 금지) — 잡 설정 주입값이 호출에 실린다.
    client = FakeStructuredClient(responses=[_good_response()])
    generate_grounded(client, model="candidate-model-x", inp=_inp(), retries=0)
    assert client.calls[0]["model"] == "candidate-model-x"


def test_generate_grounded_retries_then_succeeds_within_budget() -> None:
    # 두 번 실패 후 성공 — 결정적 재호출. 총 콜 = 실패2 + 성공1 = 3.
    client = FakeStructuredClient(
        responses=[LlmCallError("timeout"), "{ broken json", _good_response()]
    )
    outcome = generate_grounded(client, model="m", inp=_inp(), retries=2)
    assert client.call_count == 3
    assert len(outcome.grounded) == 1


def test_generate_grounded_raises_after_retries_exhausted_on_call_error() -> None:
    #(재호출 소진분) — 항상 실패 → K회 재호출 후에도 실패 → 예외(격리는 노드).
    client = always_fails()
    with pytest.raises(LlmCallError):
        generate_grounded(client, model="m", inp=_inp(), retries=2)
    assert client.call_count == 3  # 최초 1 + 재호출 2.


def test_generate_grounded_call_failure_names_the_reason_and_provider_code() -> None:
    """빈 응답(프롬프트 차단)의 사유·provider 코드가 격리 사유 문면에 남는다 — 종류명만이면 용량 거부 소진과
    구별이 안 된다. provider 설명(자유 문면)은 싣지 않는다."""
    from llm.transport import LlmCallFailed

    blocked = LlmCallFailed(
        "m",
        200,
        1,
        reason="empty_candidate",
        provider_code="PROHIBITED_CONTENT",
        provider_message="prompt text echoed back",
    )
    client = FakeStructuredClient(responses=[blocked])
    with pytest.raises(LlmCallError) as raised:
        generate_grounded(client, model="m", inp=_inp(), retries=0)
    message = str(raised.value)
    assert message == (
        "structured output 호출 실패: LlmCallFailed reason=empty_candidate code=PROHIBITED_CONTENT"
    )


def test_generate_grounded_call_failure_without_attributes_keeps_the_type_name_only() -> None:
    """사유 속성이 없는 예외(전송 타임아웃 등)는 종전처럼 종류명만 남긴다."""

    class ReadTimeout(Exception):
        pass

    client = FakeStructuredClient(responses=[ReadTimeout("read timeout")])
    with pytest.raises(LlmCallError) as raised:
        generate_grounded(client, model="m", inp=_inp(), retries=0)
    assert str(raised.value) == "structured output 호출 실패: ReadTimeout"


def test_generate_grounded_raises_grounding_violation_when_barren() -> None:
    # 근거 있는 delta 0(barren)이 계속되면 재호출 소진 후 GroundingViolation(빈 delta '성공' 금지).
    barren = extraction_json(deltas=[raw_delta(name="Phantom", citations=[cite(1, "no match")])])
    client = FakeStructuredClient(responses=[barren])
    with pytest.raises(GroundingViolation):
        generate_grounded(client, model="m", inp=_inp(), retries=1)
    assert client.call_count == 2


def test_generate_grounded_raises_schema_violation_when_parse_fails_persistently() -> None:
    client = FakeStructuredClient(responses=["not json at all"])
    with pytest.raises(SchemaViolation):
        generate_grounded(client, model="m", inp=_inp(), retries=1)


# ── 출력 언어 고정 문구(프롬프트가 정본, 콘텐츠 해시 버전) ─
def test_more_than_one_episode_summary_delta_is_retried_then_isolated() -> None:
    """회차 요약 다건은 기존 실패 정책 경로로 간다 — 결정적 재호출 K회 후 예외(노드가 격리).

    잘라 싣지 않는다: 실측 파손이 정확히 "말없이 한 건만 남기기"였고, 그 자리에서 92%가 사라졌다.
    """
    two = extraction_json(
        deltas=[
            raw_delta(
                entity_kind="setting",
                name=f"topic {index}",
                citations=[cite(1, "guild leader")],
                block=Block.EPISODE_SUMMARY,
            )
            for index in range(2)
        ],
        reasoning_citations=[cite(1, "northern gate")],
    )
    client = FakeStructuredClient(responses=[two])
    inp = ExtractionInput(block=Block.EPISODE_SUMMARY, lines=SAMPLE_LINES)
    with pytest.raises(SchemaViolation):
        generate_grounded(client, model="m", inp=inp, retries=2)
    assert client.call_count == 3  # 최초 1콜 + 재호출 2회 소진.


def test_extraction_prompt_is_the_system_message_of_the_call() -> None:
    # 문구가 프롬프트 스토어에만 있고 콜에 안 실리면 지시가 죽는다(호출 지점 복사·변형 금지).
    client = FakeStructuredClient(responses=[_good_response()])
    generate_grounded(client, model="gemini-3.5-flash", inp=_inp(), retries=0)
    assert client.calls[0]["system"] == EXTRACTION_DELTA.text


# ── 사건 없음 선언 vs 추출 실패 ───────────────────────────────────────
def _absence_response(note: str = "이번 회차 줄거리에 전투 서술이 없다") -> str:
    return extraction_json(deltas=[], no_events=True, note=note)


def test_declared_absence_returns_zero_deltas_without_burning_retries() -> None:
    """명시된 '사건 없음'은 barren이 아니다 — 재호출을 태우지 않고 정상 0건으로 끝난다."""
    client = FakeStructuredClient(responses=[_absence_response()])
    inp = ExtractionInput(block=Block.BATTLE_RECORD, lines=SAMPLE_LINES)
    outcome = generate_grounded(client, model="m", inp=inp, retries=2)
    assert client.call_count == 1
    assert outcome.grounded == ()
    assert outcome.absence_declared is True


def test_undeclared_zero_output_still_exhausts_retries_and_raises() -> None:
    """선언 없는 0건은 종전대로 실패다 — 두 종료를 나누는 축이 선언 하나여야 지표가 성립한다."""
    silent = extraction_json(deltas=[])
    client = FakeStructuredClient(responses=[silent])
    inp = ExtractionInput(block=Block.BATTLE_RECORD, lines=SAMPLE_LINES)
    with pytest.raises(GroundingViolation):
        generate_grounded(client, model="m", inp=inp, retries=1)
    assert client.call_count == 2


# ── 진행 중인 사건 컨텍스트 ───────────────────────────────────────────
# ── 이미 다룬 항목 컨텍스트(주제 키 블록) ─────────────────────────────
# ── 이미 적은 항목 컨텍스트(엔티티 키 카드 블록) ─────────────────────
def test_render_known_entries_caps_the_gist_and_keeps_bare_names() -> None:
    """요지는 상한까지만 싣는다(목록이 프롬프트를 먹지 않게) — 요지 없는 항목은 이름만 남는다."""
    long = KnownEntry(name="Nue", summary="s" * (KNOWN_ENTRY_SUMMARY_CHARS + 40))
    bare = KnownEntry(name="Divine Dogs", summary="")
    rendered = render_known_entries([long, bare])
    assert f"- Nue: {'s' * KNOWN_ENTRY_SUMMARY_CHARS}…" in rendered
    assert "- Divine Dogs" in rendered
    assert "- Divine Dogs:" not in rendered


# ── 이름 어휘 검사 실패 → 수리 콜 1회 ─────────────────────────────────────────────────────
def _vocab_input(**kwargs) -> ExtractionInput:
    from pipeline.extract.grounding import name_vocabulary

    return ExtractionInput(
        block=Block.CHARACTER_GRAPH,
        lines=SAMPLE_LINES,
        name_vocabulary=name_vocabulary("Reg"),
        **kwargs,
    )


def test_the_repair_call_keeps_the_original_when_it_does_not_improve() -> None:
    """수리분도 같은 항목이 걸리면 원 산출 유지 — 걸린 항목은 격리분으로 남는다(두 번째 콜 없음)."""
    bad = extraction_json(
        deltas=[raw_delta(name="Reg of Paradis", citations=[cite(1, "guild leader")])]
    )
    client = FakeStructuredClient(responses=[bad, bad])

    with pytest.raises(GroundingViolation):  # 통과분 0 = barren → 재호출 없이(retries=0) 예외
        generate_grounded(client, model="m", inp=_vocab_input(), retries=0)
    assert client.call_count == 2


def test_supported_names_do_not_trigger_a_repair_call() -> None:
    client = FakeStructuredClient(responses=[_good_response()])
    outcome = generate_grounded(client, model="m", inp=_vocab_input(), retries=0)
    assert client.call_count == 1
    assert [g.delta.name for g in outcome.grounded] == ["Reg"]


def test_a_run_abort_from_the_client_is_not_wrapped_into_a_retried_call_failure() -> None:
    """계정 차단·콜 예산 소진은 호출 실패로 감싸지 않는다 — 감싸면 재호출 K회가 같은 차단을 맞고 격리된다."""
    from llm.transport import LlmAccountBlocked

    blocked = LlmAccountBlocked("m", 429, 1, provider_code="enforced_spend_limit_reached")
    client = FakeStructuredClient(responses=[blocked, _good_response()])
    with pytest.raises(LlmAccountBlocked) as raised:
        generate_grounded(client, model="m", inp=_inp(), retries=2)
    assert raised.value.aborts_run is True
    assert client.call_count == 1
