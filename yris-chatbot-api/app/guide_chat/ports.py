"""뒤 슬라이스가 채울 포트와 기본 구현(SPEC-FDH-12-chatbot-api §3.4).

- 쿼터 포트: SPEC-FDH-12-chatbot-quota가 구현한다(`quota/service.py`). 여기서는 「항상 통과」.
- 답변 엔진 포트: SPEC-FDH-12-chatbot-core가 구현한다. 여기서는 「준비 안 됨」.
- 요청자 · 비로그인 한도 포트: SPEC-FDH-12-visitor가 정본이고 구현한다(`visitor/`).

바꿔 끼우는 자리는 `api/services.py`의 `mount` 하나다.
"""

from __future__ import annotations

from collections.abc import AsyncIterator, Mapping
from dataclasses import dataclass, field
from datetime import datetime
from typing import Any, Literal, Protocol

from app.usage_event import NO_VISITOR, Visitor

# ── 쿼터 ─────────────────────────────────────────────────────────


@dataclass(frozen=True)
class Usage:
    remaining_ratio: float  # 0~1
    reset_at: datetime | None  # 쿼터가 없으면 None


@dataclass(frozen=True)
class Charged:
    usage: Usage
    charged: int  # 이 턴에 차감한 총량 — 다음 `charge`의 `already_charged`


class QuotaExhausted(Exception):
    """`used ≥ limit` → 429 `quota-exhausted`."""

    def __init__(self, reset_at: datetime) -> None:
        self.reset_at = reset_at
        super().__init__("quota exhausted")


class QuotaUnavailable(Exception):
    """한도를 확인할 수 없음 → 503 `quota-unavailable`(fail-closed)."""


class QuotaPort(Protocol):
    async def snapshot(self, user_uid: str) -> Usage: ...  # 읽기 전용 — 쿼터를 열지 않는다

    async def admit(self, user_uid: str) -> Usage: ...  # 없으면 연다 · QuotaExhausted · QuotaUnavailable

    async def charge(self, user_uid: str, turn_id: int, already_charged: int = 0) -> Charged: ...

    async def record_price(self, turn_id: int) -> None: ...  # 방문자 턴 — 단가 행 FK만 적고 차감하지 않는다


class AlwaysAdmitQuota:
    """기본 구현 — 항상 통과(`remainingRatio 1` · `resetAt null`), 차감 0."""

    async def snapshot(self, user_uid: str) -> Usage:
        return Usage(1.0, None)

    async def admit(self, user_uid: str) -> Usage:
        return Usage(1.0, None)

    async def charge(self, user_uid: str, turn_id: int, already_charged: int = 0) -> Charged:
        return Charged(Usage(1.0, None), already_charged)

    async def record_price(self, turn_id: int) -> None:
        return None


# ── 요청자 · 비로그인 한도(SPEC-FDH-12-visitor §3.2) ──────────────


@dataclass(frozen=True)
class Requester:
    """`/v1/chat/*` 요청자 — 대화 · 턴의 소유자다(LD-25 · LD-27).

    - member: `id` = uid, `visitor_id` = 같이 실려 온 방문자 번호(옮기기용, 없으면 None)
    - visitor: `id` = 방문자 번호, `visitor_id` = `id`
    번호와 uid는 소문자 UUID 문자열이다.

    `mark`는 이용 사건 줄의 방문자 칸이다 — 기록 거부면 번호가 비지만 소유 판정(`id` · `visitor_id`)은
    그대로다. 요청자 비교에는 들어가지 않는다.
    """

    kind: Literal["member", "visitor"]
    id: str
    visitor_id: str | None
    mark: Visitor = field(default=NO_VISITOR, compare=False)

    @property
    def is_visitor(self) -> bool:
        return self.kind == "visitor"


@dataclass(frozen=True)
class IpKeys:
    """접속 IP의 대역별 HMAC-SHA256(소문자 hex 64자) — 원문은 들고 다니지 않는다(LD-29)."""

    limit_key: str  # IPv4 /32 · IPv6 /64
    band_coarse: str  # IPv4 /16 · IPv6 /48
    band_fine: str | None  # IPv4 /24 · IPv6 없음


Outcome = Literal["answered", "guard_refused", "none"]


class VisitorLimitReached(Exception):
    """방문자 번호 창 · IP 창 · 가드 거절 중 하나라도 다 씀 → 429 `visitor-limit-reached`."""


class VisitorLimitPort(Protocol):
    async def snapshot(self, visitor_id: str, ip: IpKeys) -> bool: ...  # canAsk — 행을 만들지 않는다

    async def admit(self, visitor_id: str, ip: IpKeys) -> None: ...  # 창을 열거나 덮어쓰고 판정

    async def settle(self, visitor_id: str, ip: IpKeys, outcome: Outcome) -> bool: ...  # 셈 뒤 canAsk


# ── 답변 엔진 ────────────────────────────────────────────────────


@dataclass(frozen=True)
class Tokens:
    """토큰 5종(ARCH §4) — `cached` ⊂ `prompt`, `completion`은 가시 출력."""

    prompt: int = 0
    cached: int = 0
    completion: int = 0
    reasoning: int = 0
    embedding: int = 0

    def __add__(self, other: Tokens) -> Tokens:
        return Tokens(
            self.prompt + other.prompt,
            self.cached + other.cached,
            self.completion + other.completion,
            self.reasoning + other.reasoning,
            self.embedding + other.embedding,
        )


@dataclass(frozen=True)
class HistoryTurn:
    question: str
    answer: str


@dataclass(frozen=True)
class History:
    summary: str  # 없으면 빈 문자열
    turns: tuple[HistoryTurn, ...]  # 요약 뒤 최근 10턴(오래된 → 최신) · `done` 턴만


@dataclass(frozen=True)
class TurnInput:
    anime_id: int
    episode_cut: int  # 실효 N(통산)
    lang: str  # en | ko
    question: str
    history: History
    # 시즌 → 표시 번호 차이(SPEC-FDH-371-chatbot) — 지시문 · 도구 글 · 게이트가 회차를 시즌 안 번호 + 차이로
    # 적고 읽는다. 없는 시즌은 0.
    display_offset: Mapping[int, int] = field(default_factory=dict)


@dataclass(frozen=True)
class Sentence:
    text: str  # 게이트를 통과한 문장 그대로(뒤 공백 · 줄바꿈 포함)


@dataclass(frozen=True)
class Final:
    result: str  # answered | absent | refused_scope
    guard_refused: bool  # 입력 가드가 막은 턴만 true — 모델의 답 거부 · 게이트가 걷어낸 답은 false
    evidence: list[dict[str, Any]]
    tokens: Tokens
    model: str
    embedding_model: str
    prompt_version: str


@dataclass(frozen=True)
class SummaryInput:
    anime_id: int
    episode_cut: int  # 그 대화의 답변 기준 회차 — 요약문 게이트의 상한
    lang: str
    summary: str  # 지금까지의 요약(없으면 빈 문자열)
    turns: tuple[HistoryTurn, ...]  # 요약에 접을 초과분(오래된 → 최신)
    display_offset: Mapping[int, int] = field(default_factory=dict)  # 요약문 게이트용(`TurnInput`과 같다)


@dataclass(frozen=True)
class SummaryResult:
    summary: str
    tokens: Tokens


class EngineError(Exception):
    """엔진 실패 — 「일시 오류인가」와 그때까지의 토큰 · 아는 만큼의 모델 정보를 싣는다."""

    def __init__(
        self,
        *,
        transient: bool,
        tokens: Tokens | None = None,
        model: str | None = None,
        embedding_model: str | None = None,
        prompt_version: str | None = None,
    ) -> None:
        self.transient = transient
        self.tokens = tokens or Tokens()
        self.model = model
        self.embedding_model = embedding_model
        self.prompt_version = prompt_version
        super().__init__("engine failed")


class AnswerEngine(Protocol):
    def run(self, turn: TurnInput) -> AsyncIterator[Sentence | Final]: ...

    async def summarize(self, req: SummaryInput) -> SummaryResult: ...


class NotReadyEngine:
    """기본 구현 — 「준비 안 됨」(일시 오류가 아닌 실패). 턴은 `aborted`로 끝난다."""

    async def run(self, turn: TurnInput) -> AsyncIterator[Sentence | Final]:
        raise EngineError(transient=False)
        yield  # 비동기 제너레이터로 만든다

    async def summarize(self, req: SummaryInput) -> SummaryResult:
        raise EngineError(transient=False)
