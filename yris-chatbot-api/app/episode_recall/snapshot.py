"""스냅샷 조립(SPEC §3.3, ARCH §5) — POST 202·GET 200 공통 본문.

- 키: `chatId`·`nextSeq`·`deadlineAt`·`pollAfterMs`·`last`·`quota`. 상태별로 실리는 키만 담고, null은
  `deadlineAt`·`resetsAt`만.
- 시각은 ISO-8601 UTC 초 단위. `deadlineAt`은 밀리초를 버리고, `resetsAt`은 어느 응답이든 올린다.
- 한도: `remaining` = max(0, 한도 − `used`). 예약은 세지 않는다. 창이 없으면 한도와 `null`.
"""

from __future__ import annotations

import json
from dataclasses import dataclass
from datetime import UTC, datetime
from typing import Any

from app.episode_recall.settings import QUOTA_LIMIT

IN_PROGRESS = frozenset({"queued", "running"})
FINAL = frozenset({"succeeded", "failed", "timed_out"})
OVERFLOW_POLL_AFTER_MS = 2000


def iso_floor(ms: int) -> str:
    return datetime.fromtimestamp(ms // 1000, UTC).strftime("%Y-%m-%dT%H:%M:%SZ")


def iso_ceil(ms: int) -> str:
    return datetime.fromtimestamp(-(-ms // 1000), UTC).strftime("%Y-%m-%dT%H:%M:%SZ")


def ceil_seconds_until(target_ms: int, now_ms: int) -> int:
    """`Retry-After` 초 — 올림, 최소 1(SPEC §3.2)."""
    return max(1, -(-(target_ms - now_ms) // 1000))


@dataclass(frozen=True)
class QuotaCounts:
    used: int | None  # 창이 없으면 None
    window_start_ms: int | None

    @classmethod
    def from_reply(cls, used: Any, window_start: Any) -> QuotaCounts:
        if used is None or window_start is None:
            return cls(None, None)
        return cls(int(used), int(window_start))

    def remaining(self) -> int:
        if self.used is None:
            return QUOTA_LIMIT
        return max(0, QUOTA_LIMIT - self.used)

    def resets_at_ms(self, window_ms: int) -> int | None:
        return None if self.window_start_ms is None else self.window_start_ms + window_ms

    def body(self, window_ms: int, *, with_limit: bool) -> dict[str, Any]:
        resets = self.resets_at_ms(window_ms)
        out: dict[str, Any] = {"remaining": self.remaining()}
        if with_limit:
            out["limit"] = QUOTA_LIMIT
        out["resetsAt"] = None if resets is None else iso_ceil(resets)
        return out


@dataclass(frozen=True)
class ChatView:
    """대화 해시에서 스냅샷·작업에 필요한 값만 뽑은 것."""

    last_seq: int
    status: str
    deadline_at_ms: int | None
    result_json: str | None
    error: str | None
    trace_id: str | None
    turns: int
    utterances: list[str]

    @property
    def in_progress(self) -> bool:
        return self.status in IN_PROGRESS

    @classmethod
    def from_hash(cls, fields: dict[str, str]) -> ChatView | None:
        """HGETALL 결과 → 보기. 해시가 없으면 None."""
        if not fields or "lastSeq" not in fields:
            return None
        last = fields["lastSeq"]
        prefix = f"msg:{last}:"
        return cls._build(
            last=last,
            status=fields.get(prefix + "status"),
            deadline=fields.get(prefix + "deadlineAt"),
            result=fields.get(prefix + "result"),
            error=fields.get(prefix + "error"),
            trace_id=fields.get(prefix + "traceId"),
            turns=fields.get("turns"),
            utterances=fields.get("utterances"),
        )

    @classmethod
    def from_accept(cls, reply: list[Any]) -> ChatView | None:
        """`accept` 반환 {code, lastSeq, status, deadlineAt, result, error, traceId, turns, utterances, …}."""
        if reply[1] is None:
            return None
        return cls._build(
            last=reply[1],
            status=reply[2],
            deadline=reply[3],
            result=reply[4],
            error=reply[5],
            trace_id=reply[6],
            turns=reply[7],
            utterances=reply[8],
        )

    @classmethod
    def _build(
        cls,
        *,
        last: str,
        status: str | None,
        deadline: str | None,
        result: str | None,
        error: str | None,
        trace_id: str | None,
        turns: str | None,
        utterances: str | None,
    ) -> ChatView:
        return cls(
            last_seq=int(last),
            status=status or "queued",
            deadline_at_ms=int(deadline) if deadline is not None else None,
            result_json=result,
            error=error,
            trace_id=trace_id,
            turns=int(turns or 0),
            utterances=list(json.loads(utterances)) if utterances else [],
        )


def build_snapshot(
    chat_id: str, view: ChatView, quota: QuotaCounts, *, window_ms: int, overflow: bool = False
) -> dict[str, Any]:
    last: dict[str, Any] = {"seq": view.last_seq, "status": view.status}
    if view.status == "succeeded" and view.result_json is not None:
        last["result"] = json.loads(view.result_json)
    elif view.status in ("failed", "timed_out"):
        last["error"] = {"code": view.error}
    in_progress = view.in_progress
    deadline = iso_floor(view.deadline_at_ms) if in_progress and view.deadline_at_ms is not None else None
    return {
        "chatId": chat_id,
        "nextSeq": view.last_seq + 1,
        "deadlineAt": deadline,
        "pollAfterMs": OVERFLOW_POLL_AFTER_MS if (overflow and in_progress) else 0,
        "last": last,
        "quota": quota.body(window_ms, with_limit=False),
    }
