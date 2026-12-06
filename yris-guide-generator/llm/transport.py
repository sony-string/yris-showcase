"""HTTP 전송 계층 — **provider 공용**. 재시도·콜 예산·호출 간격·시도 관측을 한 자리에 둔다.

provider가 둘 이상이 되면서 갈라진 것은 **요청 형태**(경로·헤더·본문 방언)뿐이고, 그 바깥의
운영 규율은 전부 같다: 시도마다 예산을 태운다 · 429/503과 타임아웃을 같은 어휘로 재시도한다 ·
호출 간격을 워커가 공유한다 · 응답을 못 받은 시도도 관측에 남긴다. 이 규율을 provider마다 베껴
두면 한쪽만 고쳐지고 그 차이가 청구서에서만 드러난다.

좌표(`url`·`headers`)만 provider가 정한다(`LlmEndpoint`). Vertex는 모델이 경로에 들어가고
OpenAI는 본문에 들어가는데, 그 차이는 좌표를 만드는 쪽이 흡수한다.
"""

from __future__ import annotations

import contextlib
import re
import threading
import time
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any, Protocol, runtime_checkable

from llm.observation import build_attempt_record, emit_attempt
from llm.provider_errors import read_provider_error

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping

    from llm.config import LlmClientConfig
    from llm.observation import LlmObserver

# 백오프 대상 status — 그 외 4xx/5xx는 재시도 없이 즉시 실패(재시도해도 같은 결과 + 과금).
# 429·503 = 용량(재시도 + **공유 냉각**), 500 = provider 내부 오류(재시도만 — 실측 Vertex INTERNAL은
# 한 번 더 쏘면 지나간다; 종전엔 즉시 실패로 접혀 그 뷰가 번역 실패 격리로 남았다).
#
# 529 = 과부하(Anthropic `overloaded_error` — 전 사용자 공유 용량). 503과 같은 뜻이라 같은 대우다:
# 빼 두면 과부하 한 번이 곧바로 실패로 접혀 그 뷰가 격리로 남는다.
RETRYABLE_STATUSES = frozenset({429, 500, 503, 529})
COOLDOWN_STATUSES = frozenset({429, 503, 529})

# provider가 「언제 다시 쏘라」고 적어 보낸 대기(`retry-after`, 초)를 백오프 **하한**으로 쓰되, 이 값을
# 넘겨 매달리지는 않는다 — 한 콜이 런을 붙잡는 시간은 우리 재시도 사다리가 정한다.
RETRY_AFTER_CAP_SECONDS = 300.0

# 다시 쏴도 **다음 달까지 같은 답**이 오는 계정 차단 — 재시도·격리로 흡수하지 않고 런을 멈춘다.
#   · 429 + `enforced_spend_limit_reached`: 티어 월 지출 상한(`retry-after` 없음).
#   · 402 `billing_error`: 결제 정보 문제.
#   · 400 + 아래 문구: 크레딧 잔액 부족, 우리가 직접 건 지출 한도 도달.
# 종전 경로라면 지출 상한 429를 일반 한도로 보고 5회 재시도(약 186초)에 공유 냉각까지 건 뒤 실패하고,
# 그다음 콜이 같은 일을 반복한다 — 런 전체가 몇 시간 동안 「번역 실패 격리」를 쌓는다.
_SPEND_CAP_CODE = "enforced_spend_limit_reached"
_BILLING_STATUS = 402
_ACCOUNT_BLOCK_PHRASES: tuple[str, ...] = (
    "credit balance is too low",
    "reached your specified api usage limits",
    "reached your specified workspace api usage limits",
)

# JSON 문자열 안의 NUL 이스케이프(`\u0000`) — 앞의 역슬래시가 짝수 개일 때만 이스케이프다(홀수면 그
# 역슬래시 자체가 이스케이프된 글자다). 짝수 개 역슬래시는 그대로 남긴다.
_JSON_NUL_ESCAPE = re.compile(r"(?<!\\)((?:\\\\)*)\\u0000")


def drop_nul(text: str) -> str:
    r"""provider 응답 텍스트의 NUL을 뗀다 — 원문 바이트와 JSON 이스케이프 둘 다.

    NUL은 어떤 산출에도 내용이 아니고 PostgreSQL은 text·jsonb 어디에도 싣지 못한다. 원문 바이트만
    떼던 동안 구조화 응답의 `\u0000`(모델이 「Zoë」의 ë 자리에 낸 것)이 파싱 뒤 NUL로 살아나, 시즌
    요약 한 줄이 작품 전체 요약 교체를 롤백시켰다. 구조화 응답은 소비처마다 따로 파싱하므로, 파싱
    전 단일 경계인 여기서 이스케이프까지 뗀다.
    """
    if "\x00" in text:
        text = text.replace("\x00", "")
    if "\\u0000" in text:
        text = _JSON_NUL_ESCAPE.sub(r"\1", text)
    return text


@runtime_checkable
class LlmEndpoint(Protocol):
    """호출 좌표 — provider가 정하는 유일한 부분(경로·인증 헤더)."""

    def url(self, model: str, method: str) -> str: ...

    def headers(self) -> dict[str, str]: ...


class LlmCallFailed(RuntimeError):
    """LLM 호출 실패 — 빈 응답을 '성공'으로 넘기지 않는다(조용한 성공 금지).

    메시지에 **provider 설명을 싣지 않는다**(원문 비저장): status·모델·시도 횟수 + 닫힌 어휘인
    오류 코드까지다. 설명은 자유 문면이라 프롬프트가 되돌아 실려 오는 경우가 있어, 예외 메시지가
    로그로 새는 순간 원문 유출이다. 설명은 **속성으로만** 들고 있다가 관측 레코드 생산이 계열별
    반출 정책에 걸어 싣는다(`llm.observation`).
    """

    def __init__(
        self,
        model: str,
        status: int,
        attempts: int,
        reason: str = "",
        *,
        provider_code: str = "",
        provider_message: str = "",
    ) -> None:
        code = f" code={provider_code}" if provider_code else ""
        detail = f" reason={reason}" if reason else ""
        super().__init__(f"LLM 호출 실패: model={model} status={status} attempts={attempts}{code}{detail}")
        self.model = model
        self.status = status
        self.attempts = attempts
        self.reason = reason
        self.provider_code = provider_code
        self.provider_message = provider_message


class LlmAccountBlocked(LlmCallFailed):
    """provider 계정 단위 차단(지출 상한·결제·잔액) — **런 중단**이다(단위 격리로 흡수하지 않는다).

    재시도해도 같은 답이 오고, 다음 콜도 같은 답을 받는다. 격리로 흡수하면 차단 사실이 「번역이
    안 됐다」로 위장된 채 격리율 차단으로만 드러난다 — 콜 상한 초과(`LlmCallBudgetExceeded`)와 같은
    사고 형태라 같은 표식을 쓴다.
    """

    aborts_run = True


class LlmCallBudgetExceeded(RuntimeError):
    """런 단위 콜 상한 초과 — **명시 실패**(조용한 과금 금지).

    격리-진행으로 흡수하지 않는다: 상한을 넘겼다는 것은 이 런의 호출 규모 가정이 깨졌다는 뜻이고,
    그 상태로 계속 도는 것은 관측 없는 과금이다. 잡이 죽으면 재제출 멱등 재개가 이어받는다.
    """

    # 러너가 「단위 격리」가 아니라 **런 중단**으로 다루게 하는 표식. 속성으로 두는 이유는
    # `orchestration/`이 `llm/`을 import할 수 없기 때문이다(엣지 무LLM 규율 — 케이스 23).
    # 종전에는 이 예외도 단위 예외와 같은 자리에서 격리로 흡수돼, 예산 소진이 「번역 실패」로
    # 위장된 채 격리율 차단으로 나타났다(실측: 물질화 격리 168건의 정체가 예산 초과였다).
    aborts_run = True

    def __init__(self, spent: int, budget: int) -> None:
        super().__init__(f"LLM 런 콜 상한 초과: {spent}/{budget}콜")
        self.spent = spent
        self.budget = budget


@dataclass
class LlmCallBudget:
    """런 단위 청구 호출 카운터 — 생성·structured·임베딩을 **합산**한다.

    합산인 이유는 상한의 목적이 "이 런이 태울 수 있는 총량"이기 때문이다. 역할별 분해는 관측
    레코드(`LlmCallRecord.role`)가 이미 제공하므로 설정 축을 늘릴 이유가 없다. provider가 둘이어도
    카운터는 하나다 — 상한이 묻는 것은 "이 런이 얼마를 태웠나"이지 "어느 provider에서"가 아니다.

    **검사와 증가는 한 원자 구간**이다: 카운터는 런 단위 단일 객체인데 호출자는 여러 스레드
    (러너 유닛 워커)라, 검사·증가가 갈리면 상한 근처에서 여러 스레드가 같은 잔량을 보고 전부
    통과한다 — 상한을 넘는 청구가 조용히 나간다(이 카운터가 막으려던 바로 그 사고).
    """

    budget: int
    spent: int = 0
    _lock: Any = field(default_factory=threading.Lock, repr=False, compare=False)

    def spend(self) -> None:
        with self._lock:
            if self.spent >= self.budget:
                raise LlmCallBudgetExceeded(self.spent, self.budget)
            self.spent += 1

    def raise_to(self, budget: int) -> None:
        """상한 단조 상향 — collect가 확정한 실효 회차 수 같은 **실측 축**으로만 커진다.

        감소는 무시한다: 조립 시점 산정(요청 구간)이 실측보다 크면 그 여유를 런 중에 빼앗지
        않는다 — 줄이면 같은 런에서 검사 시점에 따라 통과·거부가 갈리는 비결정이 생긴다
        (상한은 과금 가드지 계획표가 아니다).
        """
        with self._lock:
            self.budget = max(self.budget, budget)

    @property
    def left(self) -> int:
        return max(0, self.budget - self.spent)


@dataclass
class HttpLlmTransport:
    """HTTP 전송 + 429/503·타임아웃 지수 백오프 재시도 — 실패는 예외로 승격한다.

    **재시도는 멱등 요청에만** 건다: 생성·임베딩은 서버 상태를 바꾸지 않는 단발 호출이라 같은
    요청의 재전송이 안전하다. 다만 재시도 1회도 청구 대상이라 **카운터는 시도마다** 돈다 —
    "예산은 성공만 센다"로 두면 재시도 폭주가 상한을 우회한다.

    **과부하는 status로도 오고 응답 지연으로도 온다**. 재시도 대상이 status뿐이면 뒤쪽은 예외로
    루프를 그대로 빠져나가, 「느린 한 번」이 곧 「죽은 호출」이 된다 — 심판 재호출 3회가 타임아웃
    3연속으로 소진되고 그 유닛은 무판정으로 남았다(실측). 자격은 status와 **같은 조건**(잔여
    횟수)이다. 추론 모델일수록 응답이 느려 이 구멍이 자주 열린다.

    같은 이유로 **시도 실패는 관측에도 남는다**: 예산이 시도를 세는데 관측이 호출만 세면 두 축이
    갈리고, 그 차이(재시도분·타임아웃분)가 청구서에는 있는데 트레이스에는 없는 구간이 된다. 서버가
    완료한 응답을 우리가 못 받은 경우(읽기 타임아웃)가 특히 그렇다 — 우리 쪽엔 아무 기록이 없다.
    """

    endpoint: LlmEndpoint
    config: LlmClientConfig
    budget: LlmCallBudget
    sleeper: Callable[[float], None] = time.sleep
    observer: LlmObserver | None = None
    # 호출 간 최소 간격(초). **워커 여럿이 공유하는 전송 하나**가 들고 있어 호출측이 잊어도 지켜진다.
    #
    # 없던 동안 실측이 이랬다: 외부 소스 어댑터에는 속도 제한기가 있는데 LLM 전송에는 없어서, 러너
    # 워커 4개가 제한 없이 쏘고 429가 78건 났다(수리 라운드가 실제로 돌기 시작하자 동시 호출이 늘어
    # 46 → 78로 배가). 그 압박이 서버 쪽 지연으로 돌아와 단일 요청이 상한까지 매달리는 일이 생겼다.
    # 재시도 백오프는 이미 맞은 뒤의 처방이라, 애초에 덜 쏘는 축이 따로 필요하다. 0 = 무제한(종전).
    min_interval_seconds: float = 0.0
    monotonic: Callable[[], float] = time.monotonic
    # 재시도 대상 전송 예외(httpx 타임아웃 계열) — 클라이언트와 함께 지연 해소한다. 기본값은
    # **아무것도 잡지 않는 형태**라, 클라이언트를 만들기 전 경로에서 조용히 넓게 삼키지 않는다.
    _timeout_error: Any = field(default=(), repr=False)
    _client: Any = field(default=None, repr=False)
    _client_lock: Any = field(default_factory=threading.Lock, repr=False, compare=False)
    _pace_lock: Any = field(default_factory=threading.Lock, repr=False, compare=False)
    _last_sent: float | None = field(default=None, repr=False, compare=False)
    # 용량 거부(429/503) 뒤 **모든 워커**가 기다리는 시각 — 워커마다 따로 백오프하면 한 워커가 쉬는
    # 동안 나머지 셋이 같은 포화 구간에 계속 쏜다(실측: 진격거 38~94 번역 구간 429 354건).
    _cooldown_until: float = field(default=0.0, repr=False, compare=False)

    def _pace(self) -> None:
        """직전 전송으로부터 최소 간격이 지날 때까지 기다린다(워커 공유 — 락 아래 갱신).

        간격 계산과 스탬프 갱신을 한 락 구간에 둔다: 갈라 두면 워커 넷이 동시에 "지났다"를 읽고
        한꺼번에 나가서 제한이 없는 것과 같아진다.
        """
        with self._pace_lock:
            now = self.monotonic()
            wait = self._cooldown_until - now  # 공유 냉각(용량 거부 뒤) — 간격과 별개 축.
            if self.min_interval_seconds > 0 and self._last_sent is not None:
                wait = max(wait, self.min_interval_seconds - (now - self._last_sent))
            if wait > 0:
                self.sleeper(wait)
                now = self.monotonic()
            self._last_sent = now

    def _cool_down(self, seconds: float) -> None:
        """용량 거부 뒤 공유 냉각 시각을 늘린다(줄이지 않는다 — 나중 거부가 앞선 냉각을 당기지 않게)."""
        with self._pace_lock:
            self._cooldown_until = max(self._cooldown_until, self.monotonic() + seconds)

    def post(
        self,
        model: str,
        method: str,
        body: Mapping[str, Any],
        *,
        purpose: str = "",
    ) -> tuple[dict[str, Any], int]:
        """단일 요청 — (응답 본문, 시도 횟수). 실패는 `LlmCallFailed`.

        `purpose`는 발신에 쓰이지 않는다 — 실패 설명의 **반출 판정 축**이다(콜 레코드와 같은 규칙).
        기본값이 빈 문자열이라 넘기지 않은 경로는 fail-closed로 닫힌 어휘만 남긴다.
        """
        client = self._http()
        url = self.endpoint.url(model, method)
        attempt = 0
        while True:
            self._pace()  # 시도마다 — 재시도도 같은 한도를 쓴다(백오프와 별개 축).
            self.budget.spend()  # 시도 = 청구 — 재시도가 상한을 우회하지 않는다.
            attempt += 1
            started = time.monotonic()
            try:
                response = client.post(
                    url,
                    headers=self.endpoint.headers(),
                    json=dict(body),
                    timeout=self.config.timeout_for(purpose),
                )
            except Exception as exc:
                # 전송 예외(타임아웃·연결 실패) — 상태 코드가 없다. 서버는 응답을 만들었을 수 있고
                # 그렇다면 청구도 나갔다. 그래서 재시도 여부와 무관하게 시도 자체를 관측에 남긴다.
                #
                # 상한을 넘긴 것은 「이 시도가 느렸다」이지 「서버가 안 받았다」가 아니다 — 잔여
                # 횟수가 있으면 status와 같은 어휘로 다시 쏜다. 소진하면 그때 승격한다(삼키면 빈
                # 축이 성공으로 보고된다). 타임아웃이 아닌 전송 예외는 종전대로 즉시 전파한다.
                retrying = isinstance(exc, self._timeout_error) and attempt <= self.config.max_retries
                self._observe_attempt(
                    model,
                    method,
                    attempt,
                    0,
                    type(exc).__name__,
                    retrying=retrying,
                    started=started,
                    purpose=purpose,
                )
                if not retrying:
                    # 원래 예외를 그대로 올리되 실제로 태운 시도 수를 붙인다 — 클라이언트 관측은
                    # 예외가 든 시도 수를 읽고, 없으면 1로 적는다(타임아웃 6번·636초를 쓴 실패가 1회로
                    # 찍혔다). 속성을 못 붙이는 예외 타입이면 종전대로 둔다.
                    with contextlib.suppress(AttributeError):
                        exc.attempts = attempt  # type: ignore[attr-defined]
                    raise
                self.sleeper(self.config.retry_base_seconds * (2 ** (attempt - 1)))
                continue
            if response.status_code == 200:
                return response.json(), attempt
            # provider가 적어 보낸 이유를 여기서 건진다 — 응답 객체는 이 줄 아래로 살아 나가지
            # 않으므로, 지금 안 읽으면 「왜 죽었는지」가 영영 없다.
            provider_code, provider_message = _provider_error(response)
            blocked = _account_blocked(response.status_code, provider_code, provider_message)
            retrying = (
                not blocked
                and response.status_code in RETRYABLE_STATUSES
                and attempt <= self.config.max_retries
            )
            self._observe_attempt(
                model,
                method,
                attempt,
                response.status_code,
                f"http_{response.status_code}",
                retrying=retrying,
                started=started,
                purpose=purpose,
                provider_code=provider_code,
                provider_message=provider_message,
            )
            if retrying:
                backoff = max(
                    self.config.retry_base_seconds * (2 ** (attempt - 1)), _retry_after(response)
                )
                if response.status_code in COOLDOWN_STATUSES:
                    self._cool_down(backoff)
                self.sleeper(backoff)
                continue
            if blocked:
                raise LlmAccountBlocked(
                    model,
                    response.status_code,
                    attempt,
                    reason="account_blocked",
                    provider_code=provider_code,
                    provider_message=provider_message,
                )
            raise LlmCallFailed(
                model,
                response.status_code,
                attempt,
                provider_code=provider_code,
                provider_message=provider_message,
            )

    def _observe_attempt(
        self,
        model: str,
        method: str,
        attempt: int,
        status: int,
        error: str,
        *,
        retrying: bool,
        started: float,
        purpose: str = "",
        provider_code: str = "",
        provider_message: str = "",
    ) -> None:
        emit_attempt(
            self.observer,
            build_attempt_record(
                model=model,
                method=method,
                attempt=attempt,
                status=status,
                error=error,
                retrying=retrying,
                latency_ms=int((time.monotonic() - started) * 1000),
                purpose=purpose,
                provider_code=provider_code,
                provider_message=provider_message,
            ),
        )

    def _http(self) -> Any:
        # 지연 생성은 락 아래에 둔다 — 유닛 워커가 동시에 첫 호출을 내면 클라이언트가 둘 생기고
        # `close`가 그중 하나만 닫는다(연결 풀 누수). 생성 이후의 요청은 httpx가 스레드-안전하다.
        with self._client_lock:
            if self._client is None:
                import httpx  # 지연 import — optional extra `http`(결정적 스위트는 페이크 전송).

                self._client = httpx.Client()
                # 타임아웃 계열의 **기저 클래스**를 잡아 둔다(연결·읽기·쓰기·풀). 이름으로 거르면
                # httpx가 계열을 늘릴 때 조용히 새는데, 새는 방향이 「재시도 없이 무판정」이다.
                self._timeout_error = httpx.TimeoutException
            return self._client

    def close(self) -> None:
        if self._client is not None:
            self._client.close()
            self._client = None


def _provider_error(response: Any) -> tuple[str, str]:
    """비200 응답 → (오류 코드, 설명). 읽을 수 없는 본문은 빈 값이다.

    오류 응답이 항상 JSON인 것은 아니다(게이트웨이 HTML·빈 본문·잘린 응답). 진단 축을 건지려다
    호출 실패 경로가 **다른 예외로 바뀌면** 원래의 실패가 가려지므로 여기서는 아무것도 던지지 않는다.
    """
    try:
        return read_provider_error(response.json())
    except Exception:  # 본문 파싱 실패는 진단이 없다는 뜻일 뿐, 새 실패가 아니다.
        return "", ""


def _account_blocked(status: int, code: str, message: str) -> bool:
    """다시 쏴도 소용없는 계정 단위 차단인가 — 코드가 있으면 코드로, 없으면 provider 문구로 가른다."""
    if status == 429 and code == _SPEND_CAP_CODE:
        return True
    if status == _BILLING_STATUS:
        return True
    lowered = message.lower()
    return status == 400 and any(phrase in lowered for phrase in _ACCOUNT_BLOCK_PHRASES)


def _retry_after(response: Any) -> float:
    """`retry-after` 헤더(초) — 없거나 못 읽으면 0(우리 백오프만 쓴다). 상한을 넘기지 않는다."""
    headers = getattr(response, "headers", None)
    if headers is None:
        return 0.0
    try:
        raw = headers.get("retry-after")
    except Exception:  # 헤더 객체 형태가 다르면 대기 힌트가 없다는 뜻일 뿐이다.
        return 0.0
    try:
        seconds = float(raw) if raw is not None else 0.0
    except (TypeError, ValueError):
        return 0.0
    return min(max(seconds, 0.0), RETRY_AFTER_CAP_SECONDS)
