"""로그인 뒤 대화 옮기기(SPEC-FDH-12-visitor §2 「대화 옮기기」 · §3.4, ARCH-FDH-12 LD-27).

한 트랜잭션, 세 문 — ① 그 번호의 대화를 `FOR UPDATE`로 잠근다 ② 잠근 **뒤에** 진행 중(`streaming`) 턴이 있는
대화를 뺀다 ③ 남은 대화와 그 턴의 소유자를 요청 uid로 바꾼다. 방문자 `send`는 대화 소유 검사부터 턴 INSERT까지
대화 행을 `FOR SHARE`로 잡으므로(`conversation.add_turn`) 대화와 턴의 소유자가 어긋나는 순서가 없다.

진행 중 턴이 있는 대화는 다음 회원 요청에서 옮긴다 — 회원에게 이미 진행 중 턴이 있으면 부분 유니크(LD-17)가
충돌한다. 실패하면 되돌리고 로그를 남긴 뒤 요청은 그대로 간다. 번호는 로그에 남기지 않는다.
"""

from __future__ import annotations

import logging

import psycopg
from psycopg_pool import AsyncConnectionPool

logger = logging.getLogger(__name__)


class Merge:
    def __init__(self, pool: AsyncConnectionPool) -> None:
        self._pool = pool

    async def run(self, uid: str, visitor_id: str) -> int:
        """옮긴 대화 수. 옮길 것이 없으면 0이고 아무것도 바꾸지 않는다. 실패해도 예외를 올리지 않는다."""
        try:
            return await self._move(uid, visitor_id)
        except (psycopg.Error, OSError) as exc:
            logger.warning(
                "대화 옮기기 실패 — 다음 회원 요청에서 다시", extra={"error_class": type(exc).__name__}
            )
            return 0

    async def _move(self, uid: str, visitor_id: str) -> int:
        params = {"uid": uid, "vid": visitor_id}
        async with self._pool.connection() as conn:  # 나갈 때 커밋 · 예외면 되돌림
            locked = await (
                await conn.execute(
                    "SELECT id FROM conversation WHERE visitor_id = %(vid)s FOR UPDATE", params
                )
            ).fetchall()
            if not locked:
                return 0
            ids = [row["id"] for row in locked]
            busy = await (
                await conn.execute(
                    "SELECT DISTINCT conversation_id FROM turn"
                    " WHERE conversation_id = ANY(%(ids)s) AND status = 'streaming'",
                    {"ids": ids},
                )
            ).fetchall()
            movable = [i for i in ids if i not in {row["conversation_id"] for row in busy}]
            if not movable:
                return 0
            params["ids"] = movable
            await conn.execute(
                "UPDATE turn SET user_uid = %(uid)s, visitor_id = NULL"
                " WHERE conversation_id = ANY(%(ids)s) AND visitor_id = %(vid)s",
                params,
            )
            await conn.execute(
                "UPDATE conversation SET user_uid = %(uid)s, visitor_id = NULL WHERE id = ANY(%(ids)s)",
                params,
            )
        logger.info("대화 옮기기", extra={"conversations": len(movable)})
        return len(movable)
