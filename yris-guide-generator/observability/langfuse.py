"""Langfuse export — LLM 호출 트레이스 + Eval 점수. **차등 반출이 이 층의 전제다**.

무엇이 나가는가: 모델·용도·지연·토큰·성패·시도 횟수·프롬프트 해시는 항상, 프롬프트·응답 **본문은
전문 반출이 허용된 콜만**(자막 원문이 실릴 수 있는 자막 계열·미등재 purpose는 해시·길이뿐이다 —
원문 비저장). 본문을 싣는 콜이라도 조립 지점이 표시한 원문 구간은 진단 표시로 가려져 온다. 판정은
레코드 생산 지점(`llm.observation.build_call_record`)이 하고 이 층은 레코드가 가진 것만 옮기므로,
자막 원문이 관측 스토어에 실리지 않는 보장은 규율이 아니라 **생산 시점 구조**로 선다.

계량은 청구서 기준으로 맞춘다: 산출 토큰에 사고(thinking) 토큰을 합산하고, 응답을 못 받은 시도
(재시도·타임아웃)는 트레이스 안 이벤트로 남긴다 — 청구는 나갔는데 관측에는 없는 구간을 없앤다.

전송은 공개 ingestion API(`POST /api/public/ingestion`) + Basic 인증(pk:sk — 프로브 검증)이다.
SDK를 쓰지 않는 이유는 두 가지다: ① 사용자 env가 `LANGFUSE_BASE_URL`인데 SDK 표준은 `LANGFUSE_HOST`라
어차피 양쪽 수용 배선이 필요하고 ② 마스킹을 SDK 내부 규칙에 위임하면 원문 비저장 보장의 근거가 그쪽 구현으로
넘어간다. **양쪽 env 이름을 모두 받는다.**

⚠️ 관측 실패는 파이프라인을 죽이지 않는다 — `record`·`flush`는 예외를 삼키고 실패 건수만 남긴다.
관측 때문에 게시가 멈추는 것이 더 나쁘고, 실패 자체는 `failed_batches` 진단으로 드러난다.

트레이스 id는 **job_id 유래**다: 라이프사이클이 잡 시작에 런 트레이스 채널을 세팅하고
(`observability.trace.trace_id_for(job_id)` — 잡 행 `trace_id`와 같은 값), 프로덕션 조립이 그
값으로 `bind_trace`를 부른다. 관측 스토어와 DB가 같은 id로 이어져야 어드민 딥링크가 성립한다.

자체 발급 폴백은 **채널 밖 실행에만** 남는다(단발 스크립트·테스트·잡 없이 도는 러너). 그 id는 잡
행과 이어지지 않으므로 조용히 넘어가지 않는다 — 트레이스 메타에 발급 출처를 싣고 진단 플래그
(`self_issued_trace`)를 세운다.
"""

from __future__ import annotations

import threading
import uuid
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta
from typing import TYPE_CHECKING, Any

from observability.trace import current_run_trace

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping

    from adapters.http import HttpSession
    from llm.observation import LlmAttemptRecord, LlmCallRecord

INGESTION_PATH = "/api/public/ingestion"

# env 이름 2종 — 사용자 설정(`LANGFUSE_BASE_URL`)과 SDK 표준(`LANGFUSE_HOST`)을 모두 받는다.
BASE_URL_ENV_KEYS: tuple[str, ...] = ("LANGFUSE_BASE_URL", "LANGFUSE_HOST")
PUBLIC_KEY_ENV = "LANGFUSE_PUBLIC_KEY"
SECRET_KEY_ENV = "LANGFUSE_SECRET_KEY"

# 배치 자동 전송 임계(이벤트 수). 런 종료 시 `flush`가 잔량을 보낸다.
DEFAULT_BATCH_SIZE = 20


@dataclass(frozen=True)
class LangfuseConfig:
    """접속 좌표 — env에서 조립한다. 하나라도 비면 export 미배선(None)이다."""

    base_url: str
    public_key: str
    secret_key: str

    @property
    def ingestion_url(self) -> str:
        return f"{self.base_url.rstrip('/')}{INGESTION_PATH}"


def config_from_env(env: Mapping[str, str]) -> LangfuseConfig | None:
    """env → 설정. **미설정은 실패가 아니라 미배선**이다(관측은 선택 자산).

    base_url은 두 이름 중 먼저 채워진 쪽을 쓴다 — 사용자 설정이 SDK 표준과 달라도, 반대로 표준
    이름만 있어도 돈다.
    """
    base_url = next((env[key] for key in BASE_URL_ENV_KEYS if env.get(key)), "")
    public_key = env.get(PUBLIC_KEY_ENV, "")
    secret_key = env.get(SECRET_KEY_ENV, "")
    if not (base_url and public_key and secret_key):
        return None
    return LangfuseConfig(base_url=base_url, public_key=public_key, secret_key=secret_key)


def _utcnow() -> datetime:
    return datetime.now(UTC)


@dataclass
class LangfuseExporter:
    """`llm.observation.LlmObserver` 구현 + Eval 점수 export.

    이벤트를 모았다가 배치로 보낸다(호출마다 왕복하면 지연이 그대로 파이프라인 지연이다).

    **반출 상태 전체가 한 락 아래에 있다**(재진입 락 — `trace_id`가 `bind_trace`→`_append`로
    되들어온다): 대기열·단계 스팬 진행 상태·전송이 여러 스레드(러너 유닛 워커)에서 동시에
    만져진다. 락 없이 두면 같은 단계의 스팬이 두 번 생성되거나 배치가 절반만 실려 나간다.
    전송(POST)도 같은 구간에 둔다 — 배치를 꺼낸 뒤 락을 놓으면 두 스레드의 배치 전송 순서가
    이벤트 순서와 어긋난다. 관측 지연은 LLM 호출 지연에 비해 무시할 크기다.
    """

    config: LangfuseConfig
    session: HttpSession
    clock: Callable[[], datetime] = _utcnow
    id_gen: Callable[[], str] = lambda: str(uuid.uuid4())
    batch_size: int = DEFAULT_BATCH_SIZE
    trace_name: str = "yris-guide-generator"
    _trace_id: str | None = field(default=None, repr=False)
    _lock: Any = field(default_factory=threading.RLock, repr=False)
    _pending: list[dict[str, Any]] = field(default_factory=list, repr=False)
    # 단계(purpose 접두사) → 스팬 진행 상태. 트레이스가 시간순 평면 나열로 읽히지 않게 콜을
    # 단계 스팬 아래로 묶는다(사용자 실측 지적 — extract·harness가 교차 나열).
    _stage_spans: dict[str, dict[str, Any]] = field(default_factory=dict, repr=False)
    # 진단 축 — 관측 실패를 조용히 삼키지 않는다(실패 사실은 남는다).
    sent_events: int = 0
    failed_batches: int = 0
    # 잡 유래가 아닌 id로 트레이스가 섰는가(채널 밖 실행). 참이면 이 트레이스는 `pipeline_job`
    # 어느 행과도 이어지지 않는다 — 어드민 딥링크가 닿지 않는 런이다.
    self_issued_trace: bool = False

    # ── 트레이스 ───────────────────────────────────────────────────
    def bind_trace(self, trace_id: str, *, metadata: Mapping[str, Any] | None = None) -> None:
        """run-level trace_id 주입 — 프로덕션 조립이 잡 유래 id로 부르는 자리."""
        with self._lock:
            self._trace_id = trace_id
            self._append(
                "trace-create",
                {"id": trace_id, "name": self.trace_name, "metadata": dict(metadata or {})},
            )

    def trace_id(self) -> str:
        """이 export가 쓰는 run-level trace id — 미바인드면 여기서 정해진다.

        프로덕션에서는 조립이 이미 잡 유래 id를 바인드해 뒀다. 여기까지 미바인드로 오는 것은 런
        채널 밖 실행이다(단발 스크립트·테스트·잡 없이 도는 러너) — 채널이 살아 있으면 그 값을
        쓰고, 없으면 자체 발급하되 **잡 유래가 아니라는 사실을 남긴다**. 트레이스가 조용히 서면
        어드민이 잡 행에서 관측으로 넘어가지 못하는 이유를 화면 어디서도 알 수 없다.
        """
        with self._lock:
            if self._trace_id is None:
                run_trace = current_run_trace()
                if run_trace:
                    self.bind_trace(run_trace, metadata={"trace_source": "run-channel"})
                else:
                    self.self_issued_trace = True
                    self.bind_trace(
                        f"run-{self.id_gen()}", metadata={"trace_source": "self-issued"}
                    )
            return str(self._trace_id)

    # ── LlmObserver ────────────────────────────────────────────────
    def record(self, call: LlmCallRecord) -> None:
        """호출 1건 → generation 이벤트. **레코드가 가진 것만 옮긴다** — 차등 반출의 경계는
        레코드 생산(`llm.observation.build_call_record`)이고, 이 층은 판정하지 않는다.
        """
        end = self.clock()
        # 시작 = 종료 − latency_ms(같은 측정치의 역산 — 별도 축 아님). start=end로 보내면 UI가
        # Latency 0.00s로 표시돼 실지연이 메타에 숨는다(실측 지적).
        start = end - timedelta(milliseconds=call.latency_ms)
        has_body = bool(call.system_body or call.user_body)
        self._append(
            "generation-create",
            {
                "id": self.id_gen(),
                "traceId": self.trace_id(),
                # 단계(·유닛) 스팬 아래로 묶는다 — 트레이스가 시간순 평면 나열로 읽히지 않게.
                "parentObservationId": self._stage_span_id(call, start=start, end=end),
                # 이름 = 콜 목적(비원문 식별자) 우선 — role만으로는 "무슨 콜인지"가 안 보인다(실측).
                # 하네스 루프 라운드가 있으면 병기(r0 = 첫 생성) — 유닛 컨테이너 안에서 왕복이 읽힌다.
                "name": (call.purpose or call.role)
                + (f" r{call.loop_round}" if call.loop_round is not None else ""),
                "model": call.model,
                # 본문 보유 레코드(전문 반출 콜)는 실물을 싣고, 마스킹 레코드(자막 계열·미등재)는
                # 비원문 구조 정보로 채운다(null/undefined 방지 — 추적은 digest ↔ 버전드 자산).
                "input": {"system": call.system_body, "user": call.user_body}
                if has_body
                else {
                    "purpose": call.purpose or call.role,
                    "prompt_chars": call.prompt_chars,
                    "prompt_digest": call.prompt_digest,
                },
                "output": call.response_body
                if call.response_body
                else {
                    "ok": call.ok,
                    "response_chars": call.response_chars,
                    "error": call.error or None,
                },
                "startTime": _iso(start),
                "endTime": _iso(end),
                # 산출 토큰은 **응답 + 사고**다. 사고 토큰은 응답 본문에 안 보이지만 산출 단가로
                # 청구되고 provider 총계에도 들어가 있어서, 응답 토큰만 실으면 이 화면의 비용이
                # 청구서보다 작고 input+output이 total과도 어긋난다(추론 모델일수록 크게 벌어진다).
                # 갈라 보는 축은 메타(응답·사고 각각)가 유지한다.
                "usage": {
                    "input": call.prompt_tokens,
                    "output": _billed_output_tokens(call),
                    "total": call.total_tokens,
                    "unit": "TOKENS",
                },
                "level": "DEFAULT" if call.ok else "ERROR",
                # 실패 줄에 원인이 바로 보이게 코드를 붙인다(닫힌 어휘 — 요청 내용이 섞이지 않는다).
                "statusMessage": " ".join(x for x in (call.error, call.provider_code) if x) or None,
                # 마스킹된 메타만 — 프롬프트는 해시·길이로만 표현된다.
                "metadata": {
                    "prompt_digest": call.prompt_digest,
                    "prompt_chars": call.prompt_chars,
                    "response_chars": call.response_chars,
                    "latency_ms": call.latency_ms,
                    "attempts": call.attempts,
                    "ok": call.ok,
                    # 배정 역할 — 같은 용도가 거절 대체 모델로 다시 나간 콜은 이 값으로 갈린다.
                    "role": call.role,
                    # 실패의 원인 축 — 상태 코드만으로는 400이 왜 400인지가 안 보인다. 설명은
                    # 반출 허용 계열에서만 채워져 온다(닫힌 어휘인 코드는 계열과 무관).
                    "http_status": call.http_status,
                    "provider_code": call.provider_code or None,
                    "provider_message": call.provider_message or None,
                    "completion_tokens": call.completion_tokens,
                    "thinking_tokens": call.thinking_tokens,
                    # 캐시 적중분 — 입력 중 저장된 접두에서 재사용된 몫. 이 값 없이는 프롬프트
                    # 순서를 고쳐 캐시가 걸렸는지를 지표에서 말할 수 없다.
                    "cached_tokens": call.cached_tokens,
                    # 본문에서 가린 원문 구간 수 — 0인데 자막 콜이면 표시 배선이 끊긴 것이다.
                    "redacted_blocks": call.redacted_blocks,
                },
            },
        )
        self._flush_if_due()

    def record_attempt(self, attempt: LlmAttemptRecord) -> None:
        """시도 실패 1건 → 트레이스 내 이벤트. 콜 이벤트와 **다른 축**이다.

        생성 이벤트로 올리면 실패 시도가 호출 수·토큰 집계에 콜처럼 섞이고, 상태 마커(P9 축)로
        올리면 파이프라인 사건과 전송 사건이 한 채널에서 뭉친다. 이벤트로 두면 트레이스 안에서
        "이 호출이 몇 번 튕겼나"가 그 자리에 붙는다.
        """
        moment = self.clock()
        self._append(
            "event-create",
            {
                "id": self.id_gen(),
                "traceId": self.trace_id(),
                "parentObservationId": self._attempt_parent(attempt, moment=moment),
                "name": f"{attempt.method} 시도 실패",
                # 재시도로 이어진 실패는 경고(호출은 살아 있다), 소진·비재시도는 오류다.
                "level": "WARNING" if attempt.retrying else "ERROR",
                "statusMessage": " ".join(x for x in (attempt.error, attempt.provider_code) if x),
                "startTime": _iso(moment),
                "metadata": {
                    "model": attempt.model,
                    "method": attempt.method,
                    "attempt": attempt.attempt,
                    # 0 = 응답 없음(타임아웃·연결 실패) — 서버 완료분이 과금됐을 수 있는 구간.
                    "status": attempt.status,
                    "error": attempt.error,
                    # provider가 적어 보낸 이유 — 상태 코드만으로는 400이 왜 400인지가 안 보인다.
                    "provider_code": attempt.provider_code or None,
                    "provider_message": attempt.provider_message or None,
                    "retrying": attempt.retrying,
                    "latency_ms": attempt.latency_ms,
                    "unit": attempt.unit or None,
                    "purpose": attempt.purpose or None,
                    "loop_round": attempt.loop_round,
                },
            },
        )
        self._flush_if_due()

    # ── Eval 점수 ─────────────────────────────────────────────
    def record_score(
        self,
        name: str,
        value: float,
        *,
        trace_id: str | None = None,
        comment: str = "",
    ) -> None:
        """Eval 점수 export — 이름·수치·짧은 진단만(케이스 원문·모델 산출 금지).

        `comment`는 **진단 문자열 전용**이다: 판정 사유를 요약한 코드·라벨을 넣고 케이스 본문이나
        모델 응답을 넣지 않는다(관측 스토어 원문 금지의 같은 규칙).
        """
        self._append(
            "score-create",
            {
                "id": self.id_gen(),
                "traceId": trace_id or self.trace_id(),
                "name": name,
                "value": value,
                "comment": comment or None,
            },
        )
        self._flush_if_due()

    # ── 단계·유닛 스팬 ─────────────────────────────────────────────
    def _stage_span_id(self, call: LlmCallRecord, *, start: datetime, end: datetime) -> str:
        """콜의 부모 스팬 id — 단계 스팬 아래 **유닛 스팬**을 중첩한다(레코드에 유닛 좌표가 있을 때).

        단계 = purpose 접두사(`extract:delta` → `extract`), 없으면 role. 유닛 좌표(러너 채널 스탬프)가
        있으면 단계 스팬의 자식으로 유닛 스팬을 만들어 그 유닛의 콜 전부(하네스 루프의 생성·심판·
        재생성 — 심판은 purpose가 `harness:judge`라도 유닛이 같다)를 한 컨테이너에 되접는다: 병렬
        디스패치에서 시간 인접으로 루프를 읽는 방식이 죽기 때문이다. 스팬은 첫 콜에서 만들어지고
        (시작 = 그 콜 시작), 끝 시각은 콜마다 갱신돼 flush 시점에 `span-update`로 나간다.

        ⚠️ 심판 콜의 유닛 스팬은 **콜 purpose의 단계가 아니라 유닛 좌표의 스팬**에 붙는다 —
        `harness` 단계 스팬은 유닛 좌표가 없는 콜(층 바깥 채점 등)만 담게 된다(의도 — 루프 우선).
        """
        stage = call.purpose.split(":", 1)[0] if call.purpose else (call.role or "llm")
        with self._lock:
            stage_id = self._span_entry(stage, name=stage, parent=None, start=start, end=end)
            if not call.unit:
                return stage_id
            # 유닛 스팬의 부모 = **유닛 키의 노드** 단계 스팬(콜 purpose의 단계가 아니다) — 추출
            # 유닛 안의 심판 콜(`harness:judge`)도 그 추출 유닛 컨테이너에 담기게.
            unit_stage = call.unit.split(":", 1)[0]
            owner_id = (
                stage_id
                if unit_stage == stage
                else self._span_entry(unit_stage, name=unit_stage, parent=None, start=start, end=end)
            )
            return self._span_entry(
                ("unit", call.unit), name=call.unit, parent=owner_id, start=start, end=end
            )

    def _attempt_parent(self, attempt: LlmAttemptRecord, *, moment: datetime) -> str | None:
        """시도 실패 이벤트의 부모 — 유닛 좌표가 있으면 그 유닛 스팬, 없으면 트레이스 직속.

        실패는 콜 purpose를 모른다(응답을 못 받았으니 어느 단계인지는 유닛 좌표로만 안다). 유닛
        컨테이너에 붙여야 "이 유닛에서 몇 번 튕기고 얼마나 걸렸나"가 한자리에서 읽힌다.
        """
        if not attempt.unit:
            return None
        with self._lock:
            stage = attempt.unit.split(":", 1)[0]
            stage_id = self._span_entry(stage, name=stage, parent=None, start=moment, end=moment)
            return self._span_entry(
                ("unit", attempt.unit), name=attempt.unit, parent=stage_id, start=moment, end=moment
            )

    def _span_entry(
        self, key: Any, *, name: str, parent: str | None, start: datetime, end: datetime
    ) -> str:
        """스팬 진행 상태 조회/생성(락 안에서만 호출) — 끝 시각 갱신 포함, 반환 = 스팬 id."""
        entry = self._stage_spans.get(key)
        if entry is None:
            entry = {"id": str(self.id_gen()), "end": None, "sent_end": None}
            self._stage_spans[key] = entry
            body: dict[str, Any] = {
                "id": entry["id"],
                "traceId": self.trace_id(),
                "name": name,
                "startTime": _iso(start),
            }
            if parent:
                body["parentObservationId"] = parent
            self._append("span-create", body)
        if entry["end"] is None or end > entry["end"]:
            entry["end"] = end
        return str(entry["id"])

    def _append_stage_ends(self) -> None:
        """갱신된 단계 끝 시각을 `span-update`로 대기열에 싣는다(flush 직전 — 미변경 스팬은 침묵)."""
        for entry in self._stage_spans.values():
            end = entry["end"]
            if end is None or entry["sent_end"] == end:
                continue
            entry["sent_end"] = end
            self._pending.append(
                {
                    "id": str(self.id_gen()),
                    "timestamp": _iso(self.clock()),
                    "type": "span-update",
                    "body": {"id": entry["id"], "traceId": self.trace_id(), "endTime": _iso(end)},
                }
            )

    # ── 전송 ───────────────────────────────────────────────────────
    def _append(self, event_type: str, body: Mapping[str, Any]) -> None:
        """이벤트 대기열 적재만 — 임계 도달 flush는 공개 진입점(`_flush_if_due`)이 락 밖에서 한다.

        여기서 flush를 부르면 호출자가 락을 쥔 채(RLock 재진입 — `bind_trace` 경유) HTTP 전송까지
        끌고 들어가, 배치가 찰 때마다 record 중인 워커 전체가 왕복 시간만큼 멈춘다.
        """
        with self._lock:
            self._pending.append(
                {
                    "id": self.id_gen(),
                    "timestamp": _iso(self.clock()),
                    "type": event_type,
                    "body": dict(body),
                }
            )

    def _flush_if_due(self) -> None:
        with self._lock:
            due = len(self._pending) >= self.batch_size
        if due:
            self.flush()

    def flush(self) -> None:
        """잔여 이벤트 전송 — 실패는 삼키고 건수만 남긴다(관측이 파이프라인을 죽이지 않는다).

        락은 배치 스왑·카운터 갱신에만 쓴다 — **전송은 락 밖**이다. 전송을 락 아래 두면 병렬 유닛
        워커의 record가 전부 그 왕복(최대 타임아웃 30초)에 직렬화된다. 스왑이 원자라 동시 flush는
        서로 다른 배치를 들고 나가며, 이벤트가 타임스탬프를 품고 있어 전송 순서는 의미가 없다.
        """
        with self._lock:
            self._append_stage_ends()
            if not self._pending:
                return
            batch, self._pending = self._pending, []
        try:
            response = self.session.post(
                self.config.ingestion_url,
                json_body={"batch": batch},
                headers={
                    "Authorization": f"Basic {_basic_auth(self.config)}",
                    "Content-Type": "application/json",
                },
            )
        except Exception:
            with self._lock:
                self.failed_batches += 1
            return
        # 207(부분 성공)도 성공 계열로 본다 — 개별 이벤트 거부는 관측 손실이지 파이프라인
        # 실패가 아니다.
        with self._lock:
            if response.status in (200, 201, 207):
                self.sent_events += len(batch)
            else:
                self.failed_batches += 1


def _billed_output_tokens(call: LlmCallRecord) -> int | None:
    """청구 기준 산출 토큰 — 응답 토큰 + 사고 토큰. 둘 다 없으면 None(0 위장 금지)."""
    if call.completion_tokens is None and call.thinking_tokens is None:
        return None
    return (call.completion_tokens or 0) + (call.thinking_tokens or 0)


def _basic_auth(config: LangfuseConfig) -> str:
    import base64

    return base64.b64encode(f"{config.public_key}:{config.secret_key}".encode()).decode()


def _iso(moment: datetime) -> str:
    return moment.astimezone(UTC).isoformat().replace("+00:00", "Z")
