"""Langfuse export — 차등 반출·env 이름 2종 수용·비차단 실패(실 네트워크 0).

이 스위트가 지키는 것: ① 본문 없는 레코드(자막 계열·미등재 purpose — 생산 지점 마스킹)는 해시·
길이·메타만 나가고, 본문 보유 레코드(전문 반출 콜)는 Input/Output에 실물이 실린다 ② 사용자
env(`LANGFUSE_BASE_URL`)와 SDK 표준(`LANGFUSE_HOST`)을 모두 받는다 ③ 관측 실패가 파이프라인을 죽이지
않는다(삼키되 건수는 남긴다) ④ 계량이 청구서 기준이다 — 사고 토큰이 산출에 합산되고, 임베딩 계량이
실려 나가며, 응답을 못 받은 시도가 트레이스 안 이벤트로 남는다.
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from datetime import UTC, datetime
from typing import Any

from adapters.http import HttpSession, RateLimiter
from llm.observation import LlmAttemptRecord, LlmCallRecord
from observability.langfuse import LangfuseConfig, LangfuseExporter, config_from_env

_MOMENT = datetime(2026, 7, 29, 12, 0, tzinfo=UTC)


@dataclass
class _Response:
    status_code: int
    payload: dict[str, Any] = field(default_factory=dict)

    def json(self) -> dict[str, Any]:
        return self.payload


@dataclass
class _FakeClient:
    status: int = 200
    requests: list[dict[str, Any]] = field(default_factory=list)
    boom: bool = False

    def request(self, method, url, *, params=None, json=None, data=None, headers=None, timeout=None):
        if self.boom:
            msg = "network down"
            raise RuntimeError(msg)
        self.requests.append({"url": url, "json": json, "headers": headers})
        return _Response(self.status)

    def close(self) -> None:
        return None


def _exporter(client: _FakeClient, **kw) -> LangfuseExporter:
    ids = iter(f"id-{n}" for n in range(1, 500))
    return LangfuseExporter(
        config=LangfuseConfig(base_url="https://lf.test", public_key="pk", secret_key="sk"),
        session=HttpSession(rate_limiter=RateLimiter(), sleeper=lambda _s: None, _client=client),
        clock=lambda: _MOMENT,
        id_gen=lambda: next(ids),
        **kw,
    )


def _call(**kw) -> LlmCallRecord:
    base = {
        "model": "gemini-3.5-flash",
        "role": "generation",
        "latency_ms": 812,
        "ok": True,
        "prompt_digest": "abc123",
        "prompt_chars": 4096,
        "response_chars": 512,
        "prompt_tokens": 1000,
        "completion_tokens": 200,
        "total_tokens": 1200,
    }
    base.update(kw)
    return LlmCallRecord(**base)


def test_config_accepts_both_base_url_env_names() -> None:
    """사용자 설정과 SDK 표준 이름이 다르다 — 양쪽을 받는다."""
    user = config_from_env(
        {"LANGFUSE_BASE_URL": "https://a", "LANGFUSE_PUBLIC_KEY": "p", "LANGFUSE_SECRET_KEY": "s"}
    )
    sdk = config_from_env(
        {"LANGFUSE_HOST": "https://b", "LANGFUSE_PUBLIC_KEY": "p", "LANGFUSE_SECRET_KEY": "s"}
    )
    assert user is not None and user.base_url == "https://a"
    assert sdk is not None and sdk.base_url == "https://b"


def test_missing_credentials_mean_unwired_not_failure() -> None:
    """관측은 선택 자산이다 — 미설정이 잡을 거부하지 않는다."""
    assert config_from_env({"LANGFUSE_BASE_URL": "https://a"}) is None


def test_exported_payload_carries_no_prompt_or_response_text() -> None:
    """본문 없는 레코드(자막 계열 — 생산 지점 마스킹)는 해시·길이·토큰만 나간다(원문 비저장)."""
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record(_call(purpose="subtitle:derive"))
    exporter.flush()

    payload = json.dumps(client.requests[0]["json"], ensure_ascii=False)
    generation = next(
        event for event in client.requests[0]["json"]["batch"] if event["type"] == "generation-create"
    )
    assert generation["body"]["metadata"]["prompt_digest"] == "abc123"
    assert generation["body"]["usage"]["input"] == 1000
    assert "prompt" not in payload.replace("prompt_digest", "").replace("prompt_chars", "")
    assert "text" not in payload


def test_basic_auth_header_is_sent() -> None:
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record(_call())
    exporter.flush()
    assert client.requests[0]["headers"]["Authorization"].startswith("Basic ")
    assert client.requests[0]["url"] == "https://lf.test/api/public/ingestion"


def test_generation_carries_purpose_name_and_masked_input_output() -> None:
    """마스킹 레코드는 콜 목적이 generation 이름이 되고 Input/Output이 비원문 구조 정보로 채워진다.

    자막 계열 본문은 실을 수 없다 — null/undefined 공백(실측 지적)을 목적·해시·길이·판정으로
    대체하고, 시작 시각은 종료 − latency 역산이라 UI Latency가 0으로 뭉개지지 않는다.
    """
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record(_call(purpose="subtitle:derive"))
    exporter.flush()
    body = next(
        event for event in client.requests[0]["json"]["batch"] if event["type"] == "generation-create"
    )["body"]
    assert body["name"] == "subtitle:derive"
    assert body["input"] == {"purpose": "subtitle:derive", "prompt_chars": 4096, "prompt_digest": "abc123"}
    assert body["output"] == {"ok": True, "response_chars": 512, "error": None}
    assert body["startTime"] != body["endTime"]  # 시작 = 종료 − latency_ms(812)


def test_full_export_record_puts_bodies_in_input_and_output() -> None:
    """본문 보유 레코드(전문 반출 콜)는 Input에 system/user 실물, Output에 응답 실물이 실린다.

    판정은 레코드 생산이 이미 끝냈다 — 이 층은 레코드가 가진 것만 옮긴다. 메타(해시·길이)는
    마스킹 레코드와 같은 축으로 남는다(집계 연속성).
    """
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record(
        _call(
            purpose="materialize:localize",
            system_body="번역 지시",
            user_body="뷰 프로즈 원문",
            response_body='{"ok": true}',
        )
    )
    exporter.flush()
    body = next(
        event for event in client.requests[0]["json"]["batch"] if event["type"] == "generation-create"
    )["body"]
    assert body["input"] == {"system": "번역 지시", "user": "뷰 프로즈 원문"}
    assert body["output"] == '{"ok": true}'
    assert body["metadata"]["prompt_digest"] == "abc123"  # 메타 축은 본문과 무관하게 유지


def test_failed_call_is_exported_as_an_error_level_generation() -> None:
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record(_call(ok=False, error="LlmCallFailed"))
    exporter.flush()
    generation = next(
        event for event in client.requests[0]["json"]["batch"] if event["type"] == "generation-create"
    )
    assert generation["body"]["level"] == "ERROR"
    assert generation["body"]["statusMessage"] == "LlmCallFailed"


def test_eval_scores_are_exported_with_the_trace(tmp_path=None) -> None:
    """ — Eval 점수도 같은 트레이스에 붙는다(이름·수치·진단 라벨만)."""
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record_score("grounding", 0.92, comment="baseline")
    exporter.flush()
    score = next(
        event for event in client.requests[0]["json"]["batch"] if event["type"] == "score-create"
    )
    assert score["body"]["name"] == "grounding"
    assert score["body"]["value"] == 0.92


def test_generations_are_grouped_under_stage_spans() -> None:
    """단계(purpose 접두사)별 스팬 아래로 generation이 묶인다 — 시간순 평면 나열 해소(실측 지적)."""
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record(_call(purpose="extract:character-graph"))
    exporter.record(_call(purpose="extract:timeline"))
    exporter.record(_call(purpose="harness:judge"))
    exporter.flush()

    batch = client.requests[0]["json"]["batch"]
    spans = [e for e in batch if e["type"] == "span-create"]
    assert [s["body"]["name"] for s in spans] == ["extract", "harness"]
    generations = [e for e in batch if e["type"] == "generation-create"]
    extract_span, harness_span = spans[0]["body"]["id"], spans[1]["body"]["id"]
    assert [g["body"]["parentObservationId"] for g in generations] == [
        extract_span,
        extract_span,
        harness_span,
    ]
    updates = [e for e in batch if e["type"] == "span-update"]
    assert {u["body"]["id"] for u in updates} == {extract_span, harness_span}
    assert all(u["body"]["endTime"] for u in updates)


def test_harness_loop_calls_nest_under_one_unit_span_with_round_names() -> None:
    """유닛 좌표 레코드는 단계 스팬 아래 **유닛 스팬**으로 되접힌다 — 생성·심판·재생성이 한
    컨테이너에서 r0→r0→r1→r1 순으로 읽힌다(병렬 디스패치에서 시간 인접 판독이 죽는 것의 대체)."""
    client = _FakeClient()
    exporter = _exporter(client)
    unit = "extract:block:block=episode-summary,n=5"
    exporter.record(_call(purpose="extract:episode-summary", unit=unit, loop_round=0))
    exporter.record(_call(purpose="harness:judge", unit=unit, loop_round=0))
    exporter.record(_call(purpose="extract:episode-summary", unit=unit, loop_round=1))
    exporter.record(_call(purpose="harness:judge", unit=unit, loop_round=1))
    exporter.flush()

    batch = client.requests[0]["json"]["batch"]
    spans = [e for e in batch if e["type"] == "span-create"]
    # 단계 스팬(extract·harness) + 유닛 스팬 1개 — 심판 콜도 자기 purpose 단계가 아니라 유닛에 담긴다.
    by_name = {s["body"]["name"]: s["body"] for s in spans}
    assert set(by_name) == {"extract", "harness", unit}
    assert by_name[unit]["parentObservationId"] == by_name["extract"]["id"]
    generations = [e for e in batch if e["type"] == "generation-create"]
    assert [g["body"]["parentObservationId"] for g in generations] == [by_name[unit]["id"]] * 4
    assert [g["body"]["name"] for g in generations] == [
        "extract:episode-summary r0",
        "harness:judge r0",
        "extract:episode-summary r1",
        "harness:judge r1",
    ]


def test_records_without_unit_scope_keep_the_flat_stage_grouping() -> None:
    """유닛 좌표가 없는 레코드(채널 밖 — 단발 스크립트·층 바깥 콜)는 현행 단계 스팬 그대로다."""
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record(_call(purpose="glossary:translate"))
    exporter.flush()

    batch = client.requests[0]["json"]["batch"]
    spans = [e for e in batch if e["type"] == "span-create"]
    assert [s["body"]["name"] for s in spans] == ["glossary"]
    generation = next(e for e in batch if e["type"] == "generation-create")
    assert generation["body"]["name"] == "glossary:translate"  # 라운드 접미사 없음
    assert generation["body"]["parentObservationId"] == spans[0]["body"]["id"]


def test_unchanged_stage_ends_are_not_resent_on_a_second_flush() -> None:
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record(_call(purpose="extract:timeline"))
    exporter.flush()
    exporter.flush()  # 콜 없음 — 스팬 끝 시각 불변이라 재전송할 이벤트가 없다
    assert len(client.requests) == 1


def test_trace_id_prefers_the_run_trace_channel() -> None:
    """라이프사이클이 세팅한 런 채널 trace id를 쓴다 — `pipeline_job.trace_id`와 1:1(어드민 딥링크 전제)."""
    from observability.trace import set_current_run_trace

    client = _FakeClient()
    exporter = _exporter(client)
    set_current_run_trace("run-fixed-trace")
    try:
        exporter.record(_call(purpose="extract:timeline"))
        exporter.flush()
    finally:
        set_current_run_trace(None)
    trace = next(e for e in client.requests[0]["json"]["batch"] if e["type"] == "trace-create")
    assert trace["body"]["id"] == "run-fixed-trace"
    assert trace["body"]["metadata"]["trace_source"] == "run-channel"
    assert exporter.self_issued_trace is False


def test_a_trace_born_outside_any_run_says_it_is_not_job_derived() -> None:
    """채널 밖 실행(단발 스크립트·테스트)의 자체 발급은 잡 행과 이어지지 않는다 — 조용히 서지 않는다."""
    from observability.trace import set_current_run_trace

    client = _FakeClient()
    exporter = _exporter(client)
    set_current_run_trace(None)
    exporter.record(_call(purpose="extract:timeline"))
    exporter.flush()

    trace = next(e for e in client.requests[0]["json"]["batch"] if e["type"] == "trace-create")
    assert trace["body"]["metadata"]["trace_source"] == "self-issued"
    assert exporter.self_issued_trace is True


def test_an_explicitly_bound_trace_is_never_replaced_by_the_channel() -> None:
    """조립이 잡 유래 id로 못 박은 뒤에는 그 값이 그 런의 트레이스다(중간에 갈리면 한 런이 둘로 쪼개진다)."""
    from observability.trace import set_current_run_trace

    client = _FakeClient()
    exporter = _exporter(client)
    exporter.bind_trace("run-bound-at-assembly", metadata={"trace_source": "run-channel"})
    set_current_run_trace("run-something-else")
    try:
        exporter.record(_call(purpose="extract:timeline"))
    finally:
        set_current_run_trace(None)
    exporter.flush()

    generation = next(
        e for e in client.requests[0]["json"]["batch"] if e["type"] == "generation-create"
    )
    assert generation["body"]["traceId"] == "run-bound-at-assembly"


def test_batch_is_flushed_when_it_reaches_the_threshold() -> None:
    client = _FakeClient()
    exporter = _exporter(client, batch_size=3)
    for _ in range(3):
        exporter.record(_call())
    assert client.requests  # 임계 도달 시 자동 전송(런 종료까지 쌓아 두지 않는다)


def test_transport_failure_never_kills_the_pipeline_but_is_counted() -> None:
    """관측 때문에 게시가 멈추는 것이 더 나쁘다 — 삼키되 실패 건수는 남긴다(조용한 성공 금지)."""
    exporter = _exporter(_FakeClient(boom=True))
    exporter.record(_call())
    exporter.flush()
    assert exporter.failed_batches == 1
    assert exporter.sent_events == 0


def test_rejected_batch_is_counted_as_failure() -> None:
    exporter = _exporter(_FakeClient(status=401))
    exporter.record(_call())
    exporter.flush()
    assert exporter.failed_batches == 1


def test_partial_success_status_is_not_treated_as_failure() -> None:
    """207 = 개별 이벤트 거부 — 관측 손실이지 파이프라인 실패가 아니다."""
    exporter = _exporter(_FakeClient(status=207))
    exporter.record(_call())
    exporter.flush()
    assert exporter.failed_batches == 0
    assert exporter.sent_events > 0


# ── 계량(청구서 기준) ────────────────────────────────────────────────
def test_thinking_tokens_are_billed_as_output_and_still_readable_apart() -> None:
    """사고 토큰을 빼고 보내면 이 화면의 비용이 청구서보다 작고 input+output이 total과 어긋난다."""
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record(_call(completion_tokens=200, thinking_tokens=450, total_tokens=1650))
    exporter.flush()

    body = next(
        event for event in client.requests[0]["json"]["batch"] if event["type"] == "generation-create"
    )["body"]
    assert body["usage"] == {"input": 1000, "output": 650, "total": 1650, "unit": "TOKENS"}
    # 합산이 갈라 보는 축을 지우지 않는다 — 응답·사고가 메타에 각각 남는다.
    assert body["metadata"]["completion_tokens"] == 200
    assert body["metadata"]["thinking_tokens"] == 450


def test_a_call_without_any_output_measure_reports_none_not_zero() -> None:
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record(_call(completion_tokens=None, thinking_tokens=None))
    exporter.flush()

    body = next(
        event for event in client.requests[0]["json"]["batch"] if event["type"] == "generation-create"
    )["body"]
    assert body["usage"]["output"] is None


def test_embedding_usage_reaches_the_export() -> None:
    """임베딩이 0토큰·0원으로 잡히던 자리 — 레코드가 실어 온 계량이 그대로 usage로 나간다."""
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record(
        _call(
            model="gemini-embedding-001",
            role="embedding",
            purpose="embedding:predict",
            prompt_tokens=4096,
            completion_tokens=None,
            total_tokens=4096,
        )
    )
    exporter.flush()

    body = next(
        event for event in client.requests[0]["json"]["batch"] if event["type"] == "generation-create"
    )["body"]
    assert body["model"] == "gemini-embedding-001"
    assert body["usage"]["input"] == 4096
    assert body["usage"]["total"] == 4096


def test_redacted_block_count_travels_with_the_masked_body() -> None:
    """마스킹이 실제로 걸렸는지가 관측에서 확인된다 — 0인데 자막 콜이면 표시 배선이 끊긴 것이다."""
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record(
        _call(
            purpose="enrich:structure",
            system_body="보강 지시",
            user_body="[자막 320줄 마스킹 · 9000자 · sha256:abc123abc123]",
            redacted_blocks=1,
        )
    )
    exporter.flush()

    payload = json.dumps(client.requests[0]["json"], ensure_ascii=False)
    body = next(
        event for event in client.requests[0]["json"]["batch"] if event["type"] == "generation-create"
    )["body"]
    assert body["metadata"]["redacted_blocks"] == 1
    assert "마스킹" in payload


# ── 시도 실패 이벤트 ─────────────────────────────────────────────────
def _attempt(**kw) -> LlmAttemptRecord:
    base = {
        "model": "gemini-3.5-flash",
        "method": "generateContent",
        "attempt": 2,
        "status": 429,
        "error": "http_429",
        "retrying": True,
        "latency_ms": 120,
    }
    base.update(kw)
    return LlmAttemptRecord(**base)


def test_attempt_failure_is_exported_as_a_trace_event_not_a_generation() -> None:
    """시도 실패를 generation으로 올리면 호출 수·토큰 집계에 콜처럼 섞인다 — 다른 축으로 둔다."""
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record_attempt(_attempt())
    exporter.flush()

    batch = client.requests[0]["json"]["batch"]
    assert not [e for e in batch if e["type"] == "generation-create"]
    event = next(e for e in batch if e["type"] == "event-create")
    assert event["body"]["level"] == "WARNING"  # 재시도로 이어진 실패는 경고
    assert event["body"]["metadata"]["status"] == 429
    assert event["body"]["metadata"]["attempt"] == 2


def test_a_terminal_attempt_is_exported_at_error_level() -> None:
    """응답 없음(status 0) = 서버 완료분이 과금됐을 수 있는 구간 — 오류로 눈에 띈다."""
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record_attempt(_attempt(status=0, error="ReadTimeout", retrying=False))
    exporter.flush()

    event = next(
        e for e in client.requests[0]["json"]["batch"] if e["type"] == "event-create"
    )
    assert event["body"]["level"] == "ERROR"
    assert event["body"]["statusMessage"] == "ReadTimeout"


def test_attempt_events_nest_under_the_unit_span_that_burned_them() -> None:
    """어느 유닛이 몇 번 튕겼는지가 그 유닛 컨테이너 안에서 읽힌다."""
    client = _FakeClient()
    exporter = _exporter(client)
    unit = "extract:block:block=episode-summary,n=5"
    exporter.record(_call(purpose="extract:episode-summary", unit=unit, loop_round=0))
    exporter.record_attempt(_attempt(unit=unit))
    exporter.flush()

    batch = client.requests[0]["json"]["batch"]
    by_name = {e["body"]["name"]: e["body"] for e in batch if e["type"] == "span-create"}
    event = next(e for e in batch if e["type"] == "event-create")
    assert event["body"]["parentObservationId"] == by_name[unit]["id"]


def test_an_attempt_outside_any_unit_hangs_off_the_trace() -> None:
    client = _FakeClient()
    exporter = _exporter(client)
    exporter.record_attempt(_attempt(unit=""))
    exporter.flush()

    event = next(
        e for e in client.requests[0]["json"]["batch"] if e["type"] == "event-create"
    )
    assert event["body"]["parentObservationId"] is None
    assert event["body"]["traceId"]
