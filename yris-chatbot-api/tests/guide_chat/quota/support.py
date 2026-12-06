"""쿼터 시험 도구 — 시계 대역 · 설정 행 · 단가 행 · 토큰이 적힌 턴. Redis · PostgreSQL은 실물이다."""

from __future__ import annotations

from datetime import UTC, datetime, timedelta
from typing import Any

from app.guide_chat.ports import Tokens

from tests.guide_chat.support import Harness

NOW = datetime(2026, 9, 11, 3, 12, tzinfo=UTC)
DAY_S = 86400
LOOP_MODEL = "loop-model"  # `tests.guide_chat.support.FINAL`이 턴 행에 적는 이름과 같다
EMBED_MODEL = "embed-model"


class Clock:
    """시계 대역 — `advance`로만 간다."""

    def __init__(self) -> None:
        self.now = NOW

    def __call__(self) -> datetime:
        return self.now

    def advance(self, seconds: float) -> None:
        self.now += timedelta(seconds=seconds)


def quota_key(uid: str) -> str:
    return f"chatbot:quota:{uid}"


async def elapse(redis: Any, clock: Clock, uid: str, seconds: int) -> None:
    """그 계정의 쿼터에서 `seconds`만큼 시간이 간 것으로 만든다 — 시계 대역을 밀고 키의 남은 만료를 줄인다."""
    key = quota_key(uid)
    await redis.pexpire(key, await redis.pttl(key) - seconds * 1000)
    clock.advance(seconds)


def seconds_until(moment: datetime, clock: Clock) -> float:
    return (moment - clock.now).total_seconds()


async def set_setting(h: Harness, key: str, value: str, *, age_s: float = 0) -> None:
    """어드민이 하듯 `setting`에 행을 더한다(`age_s` = `effective_from`이 지금보다 얼마나 앞인가)."""
    await h.rows(
        "INSERT INTO setting (key, value, effective_from, updated_by)"
        " VALUES (%s, %s, now() - make_interval(secs => %s), 'test')",
        key,
        value,
        age_s,
    )


async def add_price(h: Harness, model: str, *, age_s: float = 3600, **prices: int | None) -> int:
    """단가 행 하나(100만 토큰당 마이크로달러). `age_s`가 음수면 앞날부터 유효한 행이다."""
    columns = ("input", "cached_input", "output", "embedding")
    rows = await h.rows(
        f"INSERT INTO model_price (model, {', '.join(f'{c}_usd_micro_per_1m' for c in columns)},"
        " effective_from) VALUES (%s, %s, %s, %s, %s, now() - make_interval(secs => %s)) RETURNING id",
        model,
        *(prices.get(column) for column in columns),
        age_s,
    )
    return rows[0]["id"]


async def priced_turn(
    h: Harness,
    tokens: Tokens = Tokens(),  # noqa: B008 — 불변 값이다
    *,
    model: str | None = LOOP_MODEL,
    embedding_model: str | None = EMBED_MODEL,
    status: str = "done",
    visitor: str | None = None,
) -> int:
    """토큰 · 모델 이름이 적힌 끝난 턴 하나 — 턴 종료 UPDATE가 남긴 모양 그대로. `visitor`면 방문자 턴."""
    conversation = await h.seed_conversation(visitor=visitor)
    turn_id = await h.seed_turn(conversation, visitor=visitor, status=status)
    await set_tokens(h, turn_id, tokens)
    await h.rows(
        "UPDATE turn SET model = %s, embedding_model = %s WHERE id = %s", model, embedding_model, turn_id
    )
    return turn_id


async def set_tokens(h: Harness, turn_id: int, tokens: Tokens) -> None:
    await h.rows(
        "UPDATE turn SET prompt_tokens = %s, cached_tokens = %s, completion_tokens = %s,"
        " reasoning_tokens = %s, embedding_tokens = %s WHERE id = %s",
        tokens.prompt,
        tokens.cached,
        tokens.completion,
        tokens.reasoning,
        tokens.embedding,
        turn_id,
    )
