"""대화와 턴의 SQL(SPEC-FDH-12-chatbot-api §2 · §5, ARCH §4 · LD-17 · LD-18 · LD-21 · LD-27).

- 대화와 턴을 읽고 쓰는 모든 SQL에 요청자의 소유 조건(회원 `user_uid` · 방문자 `visitor_id`)을 건다 — 조건은
  `owner_clause` 하나가 만든다. 남의 것은 없는 것과 같다(FM-2). 회원과 방문자 사이도 같다.
- 답변 기준 회차는 컬럼이 없다 — 그 대화의 `max(turn.episode_cut_answer)`다(LD-18).
- 턴의 `anime_id`는 요청 값이 아니라 그 대화 행의 것이다 — 턴의 작품 = 대화의 작품(ARCH-FDH-356 §4).
- 턴 전이 `streaming → done | aborted`는 조건부 UPDATE 한 문이다 — 정상 종료와 죽은 턴 정리가 겹쳐도
  한쪽만 성공한다.
"""

from __future__ import annotations

from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from typing import Any

from psycopg.errors import UniqueViolation
from psycopg.types.json import Jsonb
from psycopg_pool import AsyncConnectionPool

from app.episode_recall.obs.context import log_trace_id
from app.guide_chat.ports import History, HistoryTurn, Requester, Tokens

RECENT_TURNS = 10  # 모델 입력에 원문으로 싣는 턴 수(LD-7)
TITLE_CHARS = 60

Row = dict[str, Any]


def owner_clause(requester: Requester, alias: str = "") -> tuple[str, dict[str, Any]]:
    """요청자의 소유 조건 — (SQL 조각, 파라미터). 파라미터 이름은 `owner`다."""
    column = "visitor_id" if requester.is_visitor else "user_uid"
    return f"{alias}{column} = %(owner)s", {"owner": requester.id}


def _owner_columns(requester: Requester) -> dict[str, Any]:
    """INSERT의 소유자 두 칸 — 하나만 채운다(CHECK `*_owner_ck`)."""
    return {
        "user_uid": None if requester.is_visitor else requester.id,
        "visitor_id": requester.id if requester.is_visitor else None,
    }


def _conversation_sql(owner: str) -> str:
    """대화 행과 답변 기준 회차(그 대화 턴의 `max(episode_cut_answer)` — LD-18). `owner`는 `t.` 조건."""
    return f"""
        SELECT c.id, c.anime_id, c.title, c.last_turn_at, (
            SELECT max(t.episode_cut_answer) FROM turn t WHERE t.conversation_id = c.id AND {owner}
        ) AS cut
        FROM conversation c
    """


_TURN = (
    "SELECT id, question, answer, evidence, result, status, episode_cut_answer, created_at FROM turn"
    " WHERE conversation_id = %(conversation_id)s AND {owner}"
)
_INSERT_TURN = """
    INSERT INTO turn (conversation_id, anime_id, user_uid, visitor_id, question, episode_cut_answer,
        episode_cut_basis, lang, request_id, trace_id)
    VALUES (
        %(conversation_id)s, (SELECT anime_id FROM conversation WHERE id = %(conversation_id)s),
        %(user_uid)s, %(visitor_id)s, %(question)s,
        GREATEST(%(cut)s, COALESCE((
            SELECT max(episode_cut_answer) FROM turn
            WHERE conversation_id = %(conversation_id)s AND {owner}
        ), 0)),
        %(kind)s, %(lang)s, %(request_id)s, %(trace_id)s
    )
    RETURNING id, episode_cut_answer
"""
_FINISH = """
    UPDATE turn SET status = %(status)s, result = %(result)s, answer = %(answer)s, evidence = %(evidence)s,
        prompt_tokens = %(prompt)s, cached_tokens = %(cached)s, completion_tokens = %(completion)s,
        reasoning_tokens = %(reasoning)s, embedding_tokens = %(embedding)s,
        model = %(model)s, embedding_model = %(embedding_model)s, prompt_version = %(prompt_version)s,
        first_sentence_ms = %(first_sentence_ms)s, duration_ms = %(duration_ms)s
    WHERE id = %(turn_id)s AND status = 'streaming'
"""


class CursorInvalid(Exception):
    """커서 id가 그 계정의 그 작품(목록) · 그 대화(로딩)에 없다."""


class ConversationBusy(Exception):
    """그 요청자에게 다른 `requestId`의 진행 중 턴이 있다(부분 유니크, LD-17)."""


class ConversationGone(Exception):
    """방문자 `send` — `FOR SHARE`로 다시 본 대화가 요청자의 것이 아니다(그새 옮겨졌다)."""


@dataclass(frozen=True)
class TurnRef:
    conversation_id: str
    turn_id: int


class Conversations:
    def __init__(self, pool: AsyncConnectionPool) -> None:
        self._pool = pool

    async def _all(self, sql: str, params: dict[str, Any]) -> list[Row]:
        async with self._pool.connection() as conn:
            return await (await conn.execute(sql, params)).fetchall()

    async def _one(self, sql: str, params: dict[str, Any]) -> Row | None:
        rows = await self._all(sql, params)
        return rows[0] if rows else None

    # ── 조회 ────────────────────────────────────────────────────

    async def get(self, owner: Requester, conversation_id: str) -> Row | None:
        turn_owner, params = owner_clause(owner, "t.")
        return await self._one(
            f"{_conversation_sql(turn_owner)} WHERE c.id = %(id)s AND {owner_clause(owner, 'c.')[0]}",
            params | {"id": conversation_id},
        )

    async def page(
        self, owner: Requester, anime_id: int, cursor: str | None, limit: int
    ) -> tuple[list[Row], bool]:
        """그 요청자 × 작품의 대화 — 최근순 `limit`개와 「더 있는가」."""
        clause, params = owner_clause(owner, "c.")
        params |= {"anime_id": anime_id, "limit": limit + 1}
        where = f"{clause} AND c.anime_id = %(anime_id)s"
        if cursor is not None:
            anchor = await self._one(
                f"SELECT c.last_turn_at FROM conversation c WHERE {where} AND c.id = %(cursor)s",
                params | {"cursor": cursor},
            )
            if anchor is None:
                raise CursorInvalid
            params |= {"cursor": cursor, "at": anchor["last_turn_at"]}
            where += " AND (c.last_turn_at, c.id) < (%(at)s, %(cursor)s)"
        rows = await self._all(
            f"{_conversation_sql(owner_clause(owner, 't.')[0])} WHERE {where}"
            " ORDER BY c.last_turn_at DESC, c.id DESC LIMIT %(limit)s",
            params,
        )
        return rows[:limit], len(rows) > limit

    async def turns(
        self, owner: Requester, conversation_id: str, cursor: int | None, limit: int
    ) -> tuple[list[Row], bool]:
        """최신부터(`cursor`가 있으면 그보다 앞선 턴부터) `limit`개를 오래된 → 최신 순으로, 「더 있는가」."""
        clause, params = owner_clause(owner)
        params |= {"conversation_id": conversation_id, "limit": limit + 1}
        sql = _TURN.format(owner=clause)
        if cursor is not None:
            if not await self.has_turn(owner, conversation_id, cursor):
                raise CursorInvalid
            params["cursor"] = cursor
            sql += " AND id < %(cursor)s"
        rows = await self._all(f"{sql} ORDER BY id DESC LIMIT %(limit)s", params)
        return rows[:limit][::-1], len(rows) > limit

    async def has_turn(self, owner: Requester, conversation_id: str, turn_id: int) -> bool:
        clause, params = owner_clause(owner)
        row = await self._one(
            f"SELECT 1 FROM turn WHERE id = %(id)s AND conversation_id = %(conversation_id)s AND {clause}",
            params | {"id": turn_id, "conversation_id": conversation_id},
        )
        return row is not None

    async def find_by_request(self, owner: Requester, request_id: str) -> TurnRef | None:
        clause, params = owner_clause(owner)
        row = await self._one(
            f"SELECT conversation_id, id FROM turn WHERE {clause} AND request_id = %(request_id)s",
            params | {"request_id": request_id},
        )
        return None if row is None else TurnRef(str(row["conversation_id"]), row["id"])

    # ── 접수 ────────────────────────────────────────────────────

    async def add_turn(
        self,
        owner: Requester,
        *,
        conversation_id: str | None,
        anime_id: int,
        question: str,
        lang: str,
        cut: int,
        kind: str,
        request_id: str,
        before_commit: Callable[[int], Awaitable[None]],
    ) -> tuple[TurnRef, int | None]:
        """턴 INSERT(`conversation_id`가 None이면 대화 행도 같은 트랜잭션으로).

        돌려주는 것은 (턴, 실효 N). 같은 `(user_uid, request_id)` 턴이 이미 있으면 (그 턴, None)이고
        아무것도 만들지 않는다. 다른 `requestId`의 진행 중 턴이 있으면 `ConversationBusy`.
        `before_commit`은 커밋 직전에 불린다 — 같은 `requestId`의 동시 요청이 유일 제약에서 풀려날 때
        버퍼가 이미 열려 있게 한다.

        방문자의 기존 대화는 소유 검사부터 턴 INSERT까지 대화 행을 `FOR SHARE`로 잡는다 — 옮기기
        (`visitor/merge.py`의 `FOR UPDATE`)와 순서가 정해져 대화와 턴의 소유자가 어긋나지 않는다.
        그새 옮겨졌으면 `ConversationGone`. 이 경로의 `last_turn_at` 갱신은 커밋 뒤에 따로 한다 — 같은 대화에
        동시에 온 두 질문이 `FOR SHARE`를 쥔 채 서로의 UPDATE를 기다리는 교착을 피한다(진 쪽은 유일
        제약에서 `ConversationBusy`).
        """
        clause, owner_params = owner_clause(owner)
        params = (
            owner_params
            | _owner_columns(owner)
            | {
                "question": question,
                "lang": lang,
                "cut": cut,
                "kind": kind,
                "request_id": request_id,
                "trace_id": log_trace_id.get(),  # 요청 밖 호출이면 None
            }
        )
        touch_after_commit = False
        try:
            async with self._pool.connection() as conn:
                if conversation_id is None:
                    created = await conn.execute(
                        "INSERT INTO conversation (user_uid, visitor_id, anime_id, title)"
                        " VALUES (%(user_uid)s, %(visitor_id)s, %(anime_id)s, %(title)s) RETURNING id",
                        _owner_columns(owner) | {"anime_id": anime_id, "title": question[:TITLE_CHARS]},
                    )
                    conversation_id = str((await created.fetchone())["id"])
                elif owner.is_visitor:
                    held = await conn.execute(
                        f"SELECT 1 FROM conversation WHERE id = %(id)s AND {clause} FOR SHARE",
                        owner_params | {"id": conversation_id},
                    )
                    if await held.fetchone() is None:
                        raise ConversationGone
                    touch_after_commit = True
                else:
                    await conn.execute(
                        f"UPDATE conversation SET last_turn_at = now() WHERE id = %(id)s AND {clause}",
                        owner_params | {"id": conversation_id},
                    )
                inserted = await conn.execute(
                    _INSERT_TURN.format(owner=clause), params | {"conversation_id": conversation_id}
                )
                row = await inserted.fetchone()
                await before_commit(row["id"])
                ref, cut = TurnRef(conversation_id, row["id"]), row["episode_cut_answer"]
        except UniqueViolation:
            existing = await self.find_by_request(owner, request_id)
            if existing is None:
                raise ConversationBusy from None
            return existing, None
        if touch_after_commit:
            async with self._pool.connection() as conn:
                await conn.execute(
                    f"UPDATE conversation SET last_turn_at = now() WHERE id = %(id)s AND {clause}",
                    owner_params | {"id": conversation_id},
                )
        return ref, cut

    # ── 턴 종료 · 진행 중 턴 ────────────────────────────────────

    async def finish(
        self,
        turn_id: int,
        *,
        status: str,
        result: str,
        answer: str,
        evidence: list[dict[str, Any]] | None = None,
        tokens: Tokens | None = None,
        model: str | None = None,
        embedding_model: str | None = None,
        prompt_version: str | None = None,
        first_sentence_ms: int | None = None,
        duration_ms: int | None = None,
    ) -> bool:
        """`streaming`인 턴을 끝낸다. 이미 끝난 턴이면 False(아무것도 바꾸지 않는다)."""
        tokens = tokens or Tokens()
        params = {
            "turn_id": turn_id,
            "status": status,
            "result": result,
            "answer": answer,
            "evidence": Jsonb(evidence or []),
            "prompt": tokens.prompt,
            "cached": tokens.cached,
            "completion": tokens.completion,
            "reasoning": tokens.reasoning,
            "embedding": tokens.embedding,
            "model": model,
            "embedding_model": embedding_model,
            "prompt_version": prompt_version,
            "first_sentence_ms": first_sentence_ms,
            "duration_ms": duration_ms,
        }
        async with self._pool.connection() as conn:
            return (await conn.execute(_FINISH, params)).rowcount == 1

    async def streaming(self, owner: Requester) -> list[int]:
        """그 요청자의 `streaming` 턴 — 부분 유일 제약 때문에 많아야 하나다."""
        clause, params = owner_clause(owner)
        rows = await self._all(f"SELECT id FROM turn WHERE {clause} AND status = 'streaming'", params)
        return [row["id"] for row in rows]

    # ── 이력 · 롤링 요약(LD-7) ──────────────────────────────────

    async def unsummarized(self, owner: Requester, conversation_id: str) -> tuple[str, int | None, list[Row]]:
        """(요약, 요약이 덮은 마지막 턴 id, 요약 밖 `done` 턴 — 오래된 → 최신)."""
        clause, params = owner_clause(owner)
        params |= {"id": conversation_id}
        async with self._pool.connection() as conn:
            head = await (
                await conn.execute(
                    "SELECT summary, summary_through_turn_id FROM conversation"
                    f" WHERE id = %(id)s AND {clause}",
                    params,
                )
            ).fetchone()
            if head is None:
                return "", None, []
            through = head["summary_through_turn_id"]
            rows = await (
                await conn.execute(
                    f"SELECT id, question, answer FROM turn WHERE conversation_id = %(id)s AND {clause}"
                    " AND status = 'done' AND id > %(through)s ORDER BY id",
                    params | {"through": through or 0},
                )
            ).fetchall()
        return head["summary"] or "", through, rows

    async def history(self, owner: Requester, conversation_id: str) -> History:
        summary, _, rows = await self.unsummarized(owner, conversation_id)
        return History(summary, tuple(HistoryTurn(r["question"], r["answer"]) for r in rows[-RECENT_TURNS:]))

    async def save_summary(
        self,
        owner: Requester,
        conversation_id: str,
        *,
        summary: str,
        through: int,
        previous_through: int | None,
        turn_id: int,
        tokens: Tokens,
    ) -> bool:
        """요약을 옮기고 그 토큰을 턴 행에 더한다. 그새 다른 요약이 먼저 옮겼으면 False."""
        clause, params = owner_clause(owner)
        async with self._pool.connection() as conn:
            moved = await conn.execute(
                "UPDATE conversation SET summary = %(summary)s, summary_through_turn_id = %(through)s"
                f" WHERE id = %(id)s AND {clause}"
                " AND summary_through_turn_id IS NOT DISTINCT FROM %(previous)s",
                params
                | {
                    "summary": summary,
                    "through": through,
                    "id": conversation_id,
                    "previous": previous_through,
                },
            )
            if moved.rowcount != 1:
                return False
            await conn.execute(
                "UPDATE turn SET prompt_tokens = prompt_tokens + %(prompt)s,"
                " cached_tokens = cached_tokens + %(cached)s,"
                " completion_tokens = completion_tokens + %(completion)s,"
                " reasoning_tokens = reasoning_tokens + %(reasoning)s,"
                " embedding_tokens = embedding_tokens + %(embedding)s WHERE id = %(turn_id)s",
                {
                    "prompt": tokens.prompt,
                    "cached": tokens.cached,
                    "completion": tokens.completion,
                    "reasoning": tokens.reasoning,
                    "embedding": tokens.embedding,
                    "turn_id": turn_id,
                },
            )
            return True
