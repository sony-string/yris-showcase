"""LLM 관측 차등 반출 — 본문 탑재 판정과 생산 지점 마스킹.

이 스위트가 지키는 것: ① 자막 계열·미등재·빈 purpose는 본문이 레코드에 실리지 않는다(fail-closed —
C-2의 관측 저장 금지) ② 전문 반출 계열은 본문이 실리되 해시·길이 축은 마스킹 콜과 동일하게 남는다
③ 판정은 `build_call_record`(생산 지점) 하나다 — sink가 무엇을 하든 마스킹 콜의 원문은 존재하지 않는다
④ 본문을 싣는 콜 안의 표시된 원문 구간은 사본에서만 가려지고 해시·길이는 발신 원문 기준으로 남는다
⑤ 응답을 못 받은 시도도 관측 레코드가 된다(청구 가능 구간의 무기록 금지).
"""

from __future__ import annotations

import pytest
from llm.observation import (
    CollectingLlmObserver,
    LlmAttemptRecord,
    ObservedRedaction,
    body_export_allowed,
    build_attempt_record,
    build_call_record,
    current_redactions,
    emit_attempt,
    observed_redactions,
    present_provider_message,
    prompt_digest,
)
from observability.trace import current_loop_round, set_current_loop_round, set_current_unit


@pytest.mark.parametrize(
    ("purpose", "allowed"),
    [
        ("subtitle:derive", False),
        ("subtitle:score", True),
        ("subtitle:score-recheck", True),
        ("subtitle:future-call", False),
        ("", False),
        ("unknown:call", False),
        ("extract:episode-summary", True),
        ("enrich:structure", True),
        ("glossary:judge", True),
        ("materialize:localize", True),
        ("harness:judge", True),
        ("summary:roll", True),
        ("process:something-else", False),
    ],
    ids=[
        "subtitle-derive",
        "subtitle-score",
        "subtitle-score-recheck",
        "subtitle-unregistered",
        "empty",
        "unregistered",
        "extract",
        "enrich",
        "glossary",
        "materialize",
        "harness",
        "summary",
        "process-unregistered",
    ],
)
def test_body_export_policy_is_an_explicit_table(purpose: str, allowed: bool) -> None:
    assert body_export_allowed(purpose) is allowed


def _record(purpose: str):
    return build_call_record(
        model="m",
        role="generation",
        latency_ms=10,
        ok=True,
        system="시스템 지시",
        user="입력 본문",
        response_text="응답 본문",
        purpose=purpose,
    )


def test_masked_purpose_drops_bodies_at_production() -> None:
    """자막 계열 레코드는 생산 시점부터 본문이 없다 — sink 층에 마스킹 책임이 남지 않는다."""
    call = _record("subtitle:derive")
    assert call.system_body == "" and call.user_body == "" and call.response_body == ""
    serialized = repr(call)
    assert "입력 본문" not in serialized
    assert "응답 본문" not in serialized


def test_masked_record_keeps_digest_and_length_axes() -> None:
    """마스킹이 관측 축(해시·길이)을 깎지 않는다 — 재현·중복 판별과 집계는 본문과 무관하다."""
    call = _record("subtitle:derive")
    assert call.prompt_digest == prompt_digest("시스템 지시", "입력 본문")
    assert call.prompt_chars == len("시스템 지시") + len("입력 본문")
    assert call.response_chars == len("응답 본문")


@pytest.mark.parametrize(
    "purpose",
    ["subtitle:synopsis", "subtitle:synopsis-rewrite", "subtitle:synopsis-verify"],
    ids=["synopsis", "rewrite", "verify"],
)
def test_subtitle_synopsis_calls_carry_no_bodies_but_keep_digest_and_length(purpose: str) -> None:
    """자막 줄거리 세 콜은 렌더한 자막 줄을 싣는다 — 본문은 레코드에 없고 해시·길이 축만 남는다.

    접두 표에 등재돼 있어야 한다(미등재 fail-closed에 기대지 않는다 — 전문 반출 표에 `subtitle:`이 넓게
    들어가는 순간 조용히 열린다).
    """
    from llm.observation import _MASKED_PURPOSE_PREFIXES
    from llm.prompts_synopsis import SYNOPSIS_PURPOSES

    assert purpose in SYNOPSIS_PURPOSES
    assert purpose.startswith(_MASKED_PURPOSE_PREFIXES)
    assert body_export_allowed(purpose) is False
    call = _record(purpose)
    assert call.system_body == "" and call.user_body == "" and call.response_body == ""
    assert call.prompt_digest == prompt_digest("시스템 지시", "입력 본문")
    assert call.prompt_chars == len("시스템 지시") + len("입력 본문")
    assert call.response_chars == len("응답 본문")


def test_allowed_purpose_carries_bodies() -> None:
    call = _record("extract:clue-board")
    assert call.system_body == "시스템 지시"
    assert call.user_body == "입력 본문"
    assert call.response_body == "응답 본문"


def test_masked_and_allowed_records_share_the_same_meta() -> None:
    """차등은 본문 세 필드에만 있다 — 그 외 전 필드는 purpose와 무관하게 동일하다."""
    masked = _record("subtitle:derive")
    allowed = _record("extract:clue-board")
    for field_name in (
        "model",
        "role",
        "latency_ms",
        "ok",
        "prompt_digest",
        "prompt_chars",
        "response_chars",
        "attempts",
        "error",
    ):
        assert getattr(masked, field_name) == getattr(allowed, field_name)


def test_call_record_stamps_unit_and_loop_round_from_the_thread_channel() -> None:
    """유닛·라운드 좌표는 콜사이트 관통 없이 채널에서 — 러너(유닛)·하네스 루프(라운드)가 세팅한다."""
    set_current_unit("extract:block:block=timeline,n=3")
    set_current_loop_round(1)
    try:
        call = _record("extract:timeline")
    finally:
        set_current_unit(None)
    assert call.unit == "extract:block:block=timeline,n=3"
    assert call.loop_round == 1


def test_call_record_outside_the_channel_carries_no_coordinates() -> None:
    """채널 밖(단발 스크립트·테스트) 레코드는 좌표 없음 — 익스포터가 현행 단계 그룹핑을 유지한다."""
    set_current_unit(None)
    call = _record("extract:timeline")
    assert call.unit == ""
    assert call.loop_round is None


def test_setting_a_new_unit_resets_the_loop_round() -> None:
    """유닛 전환 시 라운드 잔존 금지 — 워커 스레드 재사용에서 이전 유닛 라운드가 새지 않는다."""
    set_current_unit("extract:block:block=timeline,n=3")
    set_current_loop_round(2)
    set_current_unit("extract:block:block=timeline,n=4")
    try:
        assert current_loop_round() is None
    finally:
        set_current_unit(None)


# ── 구간 마스킹(전문 반출 콜 안의 원문 블록) ────────────────────────
_SUBTITLE_BLOCK = "1: 그 이름을 말하지 마\n2: 이미 늦었어\n3: 도망쳐"
_MARK = ObservedRedaction(text=_SUBTITLE_BLOCK, label="자막", lines=3)


def _enrich_record(user: str, *, response: str = "응답 본문"):
    return build_call_record(
        model="m",
        role="scoring",
        latency_ms=10,
        ok=True,
        system="보강 지시",
        user=user,
        response_text=response,
        purpose="enrich:structure",
    )


def test_marked_block_is_replaced_by_a_diagnostic_placeholder_in_the_observed_body() -> None:
    """보강 콜은 본문을 내보내는 계열이다 — 표시된 자막 블록만 진단 표시로 바뀐다."""
    user = f"[coverage-gap]\n결손 서술\n\n[자막 — 줄 번호]\n{_SUBTITLE_BLOCK}"
    with observed_redactions(_MARK):
        call = _enrich_record(user)

    assert "그 이름을 말하지 마" not in call.user_body
    assert "결손 서술" in call.user_body  # 자막 아닌 진단 맥락은 그대로 보인다
    assert call.user_body.count(_MARK.placeholder) == 1
    assert call.redacted_blocks == 1


def test_placeholder_carries_line_count_chars_and_digest() -> None:
    """가린 자리에 남는 것 — 종류·줄 수·글자 수·콘텐츠 해시(같은 자막인지 되짚는 축)."""
    placeholder = _MARK.placeholder
    assert "자막 3줄 마스킹" in placeholder
    assert f"{len(_SUBTITLE_BLOCK)}자" in placeholder
    assert _MARK.digest[:12] in placeholder


def test_masking_leaves_the_digest_and_length_axes_on_the_sent_prompt() -> None:
    """마스킹은 사본에만 작용한다 — 해시·길이는 발신 원문 기준으로 남는다(재현 키 불변)."""
    user = f"[자막]\n{_SUBTITLE_BLOCK}"
    with observed_redactions(_MARK):
        masked = _enrich_record(user)
    unmasked = _enrich_record(user)

    assert masked.prompt_digest == unmasked.prompt_digest == prompt_digest("보강 지시", user)
    assert masked.prompt_chars == unmasked.prompt_chars == len("보강 지시") + len(user)
    assert masked.response_chars == unmasked.response_chars


def test_a_response_that_echoes_the_block_is_masked_too() -> None:
    """모델이 블록을 되풀이해도 사본에는 안 남는다(입력만 가리면 출력으로 돌아 나온다)."""
    with observed_redactions(_MARK):
        call = _enrich_record("입력", response=f"인용: {_SUBTITLE_BLOCK}")

    assert "도망쳐" not in call.response_body
    assert _MARK.placeholder in call.response_body


def test_a_prompt_without_the_marked_block_is_untouched() -> None:
    """표시가 프롬프트와 안 맞으면 아무것도 안 바뀐다 — 관측 층이 모양을 추측하지 않는다."""
    with observed_redactions(_MARK):
        call = _enrich_record("자막 없는 채점 입력")

    assert call.user_body == "자막 없는 채점 입력"
    assert call.redacted_blocks == 0


def test_masked_purpose_stays_bodyless_even_with_a_mark() -> None:
    """표시는 반출 표를 열지 않는다 — 자막 계열은 여전히 본문 0(fail-closed 유지)."""
    with observed_redactions(_MARK):
        call = build_call_record(
            model="m",
            role="subtitle_derive",
            latency_ms=1,
            ok=True,
            system="파생 지시",
            user=_SUBTITLE_BLOCK,
            purpose="subtitle:derive",
        )

    assert call.user_body == ""
    assert call.redacted_blocks == 0


def test_redaction_scope_is_released_when_the_block_ends() -> None:
    """표시가 구간 밖으로 새면 다음 유닛의 콜이 남의 표시를 들고 돈다."""
    assert current_redactions() == ()
    with observed_redactions(_MARK):
        assert current_redactions() == (_MARK,)
        with observed_redactions(ObservedRedaction(text="다른 블록", lines=1)):
            assert len(current_redactions()) == 2
        assert current_redactions() == (_MARK,)
    assert current_redactions() == ()


def test_an_empty_mark_never_becomes_a_scope() -> None:
    """빈 구간을 대조하면 프롬프트 전체가 표시로 덮인다 — 표시 자체를 받지 않는다."""
    with observed_redactions(ObservedRedaction(text="", lines=0)):
        assert current_redactions() == ()
        call = _enrich_record("보이는 입력")
    assert call.user_body == "보이는 입력"


# ── 시도 실패 축 ─────────────────────────────────────────────────────
def test_attempt_record_stamps_the_same_coordinates_as_a_call() -> None:
    """실패도 유닛·라운드를 안다 — 어느 유닛이 몇 번 튕겼는지가 트레이스에서 되접힌다."""
    set_current_unit("enrich:candidate:anime=1,delta=d1")
    set_current_loop_round(2)
    try:
        attempt = build_attempt_record(
            model="m", method="generateContent", attempt=2, status=429, error="http_429", retrying=True
        )
    finally:
        set_current_unit(None)

    assert attempt.unit == "enrich:candidate:anime=1,delta=d1"
    assert attempt.loop_round == 2


def test_collecting_observer_keeps_call_and_attempt_axes_apart() -> None:
    """시도 실패는 콜 수·토큰 집계에 섞이지 않는다(다른 축이다)."""
    observer = CollectingLlmObserver()
    observer.record(_enrich_record("입력"))
    emit_attempt(
        observer,
        LlmAttemptRecord(
            model="m", method="predict", attempt=1, status=0, error="ReadTimeout", retrying=False
        ),
    )

    assert observer.total_calls() == 1
    assert observer.failed_attempts() == 1


def test_a_sink_without_the_attempt_axis_is_left_alone() -> None:
    """시도 축은 선택 확장이다 — 구현 안 한 sink에 관측 확장이 예외를 안긴다면 관측이 호출을 죽인다."""

    class _CallsOnly:
        def __init__(self) -> None:
            self.calls: list[object] = []

        def record(self, call: object) -> None:
            self.calls.append(call)

    sink = _CallsOnly()
    emit_attempt(
        sink,
        LlmAttemptRecord(model="m", method="predict", attempt=1, status=0, error="X", retrying=False),
    )
    assert sink.calls == []


def test_a_failing_attempt_sink_does_not_break_the_call_path() -> None:
    class _Boom:
        def record_attempt(self, attempt: object) -> None:
            msg = "sink down"
            raise RuntimeError(msg)

    emit_attempt(
        _Boom(),
        LlmAttemptRecord(model="m", method="predict", attempt=1, status=0, error="X", retrying=False),
    )


def test_token_totals_count_thinking_tokens_as_output() -> None:
    """사고 토큰은 응답에 안 보여도 산출 단가로 청구된다 — 집계가 청구서보다 작으면 안 된다."""
    observer = CollectingLlmObserver()
    observer.record(
        build_call_record(
            model="gemini-3.5-pro",
            role="scoring",
            latency_ms=5,
            ok=True,
            system="s",
            user="u",
            prompt_tokens=100,
            completion_tokens=20,
            thinking_tokens=300,
            purpose="harness:judge",
        )
    )
    assert observer.tokens_by_model()["gemini-3.5-pro"] == (100, 320)


# ── provider 실패 설명(400이 왜 400인지) ────────────────────────────
def test_a_multiline_provider_message_is_folded_into_one_readable_line() -> None:
    """스키마 검증 실패는 여러 줄로 온다 — 로그·jsonl 한 행에서 읽혀야 한다."""
    assert present_provider_message("Invalid payload.\n  Unknown name \"foo\"\n") == (
        'Invalid payload. Unknown name "foo"'
    )


def test_a_runaway_provider_message_is_clipped_instead_of_burying_the_record() -> None:
    """요청 스키마를 통째로 되읊는 실패가 있다 — 자르지 않으면 진단 한 줄이 레코드를 밀어낸다."""
    clipped = present_provider_message("x" * 900)
    assert len(clipped) == 400
    assert clipped.endswith("…")


def test_the_provider_message_is_masked_before_it_is_folded() -> None:
    """접기가 마스킹보다 앞서면 표시된 구간과 문자열이 달라져 정확 일치 대조가 헛돈다."""
    block = "01:12 첫 줄\n01:15 둘째 줄"
    with observed_redactions(ObservedRedaction(text=block, lines=2)):
        record = build_call_record(
            model="m",
            role="generation",
            latency_ms=1,
            ok=False,
            system="s",
            user=f"보강하라\n{block}",
            purpose="enrich:structure",
            provider_message=f"rejected near: {block}",
        )
    assert block not in record.provider_message
    assert "마스킹" in record.provider_message


def test_a_masked_call_keeps_the_provider_code_but_drops_its_free_text() -> None:
    """코드는 provider가 정한 닫힌 어휘라 요청 내용이 섞일 수 없다 — 설명만 반출 정책을 받는다."""
    record = build_call_record(
        model="m",
        role="subtitle_derive",
        latency_ms=1,
        ok=False,
        system="s",
        user="자막 원문 라인",
        purpose="subtitle:derive",
        provider_code="INVALID_ARGUMENT",
        provider_message="invalid content: 자막 원문 라인",
    )
    assert record.provider_code == "INVALID_ARGUMENT"
    assert record.provider_message == ""


def test_an_attempt_record_follows_the_same_export_policy_as_the_call() -> None:
    """시도 축만 정책 밖에 있으면 막은 문면이 그 축으로 그대로 새어 나간다."""
    masked = build_attempt_record(
        model="m",
        method="generateContent",
        attempt=1,
        status=400,
        error="http_400",
        retrying=False,
        purpose="subtitle:derive",
        provider_code="INVALID_ARGUMENT",
        provider_message="invalid content: 자막 원문 라인",
    )
    allowed = build_attempt_record(
        model="m",
        method="generateContent",
        attempt=1,
        status=400,
        error="http_400",
        retrying=False,
        purpose="harness:score",
        provider_code="INVALID_ARGUMENT",
        provider_message="thinking_level is not supported by this model",
    )
    assert (masked.provider_code, masked.provider_message) == ("INVALID_ARGUMENT", "")
    assert allowed.provider_message == "thinking_level is not supported by this model"
