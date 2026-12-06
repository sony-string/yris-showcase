"""비로그인 한도 창(SPEC-FDH-12-visitor §2 · §3.4, ARCH-FDH-12 LD-28) — `VisitorLimitPort` 구현.

행 = 방문자 번호 하나(`visitor`) 또는 접속 IP 해시 하나(`ip`), 24시간 창. 한도는 PRD FR-10의 값이라 상수다 —
방문자 정상 답변 · 가드 거절 · IP 정상 답변 세 가지([비공개] 운영 값은 공개 저장소에서 제외).

- 접수(`admit`): 두 행을 한 트랜잭션에서 UPSERT — 없거나 만료면 지금 새 창(셈 0)으로 덮어쓰고 RETURNING으로
  판정한다. 창은 접수 때 연다(패널 열기만으로는 열리지 않는다 — `snapshot`은 읽기만).
- 셈(`settle`): 턴이 끝난 뒤 한 번. 그 창이 만료됐으면 셈 시각에 새 창을 열고 셈을 1로 둔다 — 창 끝자락에
  접수된 답이 공짜가 되지 않게.
- 셈 저장소를 읽지 못하면 `QuotaUnavailable`(503 — 한도 없이 통과시키지 않는다).
"""

from __future__ import annotations

import logging

import psycopg
from psycopg import AsyncConnection
from psycopg_pool import AsyncConnectionPool

from app.guide_chat.ports import IpKeys, Outcome, QuotaUnavailable, VisitorLimitReached

logger = logging.getLogger(__name__)

VISITOR_ANSWERED_MAX = 0  # [비공개] 운영 값은 공개 저장소에서 제외
VISITOR_GUARD_REFUSED_MAX = 0  # [비공개] 운영 값은 공개 저장소에서 제외
IP_ANSWERED_MAX = 0  # [비공개] 운영 값은 공개 저장소에서 제외

_EXPIRED = "visitor_limit_window.expires_at <= now()"
_ADMIT = f"""
    INSERT INTO visitor_limit_window
        (key_kind, key, band_coarse, band_fine, opened_at, expires_at, answered, guard_refused)
    VALUES (%(kind)s, %(key)s, %(coarse)s, %(fine)s, now(), now() + interval '24 hours', 0, 0)
    ON CONFLICT (key_kind, key) DO UPDATE SET
        band_coarse = EXCLUDED.band_coarse, band_fine = EXCLUDED.band_fine,
        opened_at = CASE WHEN {_EXPIRED} THEN now() ELSE visitor_limit_window.opened_at END,
        expires_at = CASE WHEN {_EXPIRED} THEN now() + interval '24 hours'
            ELSE visitor_limit_window.expires_at END,
        answered = CASE WHEN {_EXPIRED} THEN 0 ELSE visitor_limit_window.answered END,
        guard_refused = CASE WHEN {_EXPIRED} THEN 0 ELSE visitor_limit_window.guard_refused END
    RETURNING answered, guard_refused
"""
# 셈 칸만 다르다 — 새 행이거나 만료면 EXCLUDED 값(이번 셈 1 · 다른 칸 0), 아니면 더하기.
# band_*는 건드리지 않는다.
_SETTLE = f"""
    INSERT INTO visitor_limit_window
        (key_kind, key, band_coarse, band_fine, opened_at, expires_at, answered, guard_refused)
    VALUES (%(kind)s, %(key)s, %(coarse)s, %(fine)s, now(), now() + interval '24 hours',
        %(answered)s, %(guard_refused)s)
    ON CONFLICT (key_kind, key) DO UPDATE SET
        opened_at = CASE WHEN {_EXPIRED} THEN now() ELSE visitor_limit_window.opened_at END,
        expires_at = CASE WHEN {_EXPIRED} THEN now() + interval '24 hours'
            ELSE visitor_limit_window.expires_at END,
        answered = CASE WHEN {_EXPIRED} THEN EXCLUDED.answered
            ELSE visitor_limit_window.answered + EXCLUDED.answered END,
        guard_refused = CASE WHEN {_EXPIRED} THEN EXCLUDED.guard_refused
            ELSE visitor_limit_window.guard_refused + EXCLUDED.guard_refused END
"""
_SNAPSHOT = """
    SELECT key_kind, answered, guard_refused FROM visitor_limit_window
    WHERE (key_kind, key) IN (('visitor', %(visitor)s), ('ip', %(ip)s)) AND expires_at > now()
"""


def _can_ask(visitor: dict[str, int] | None, ip: dict[str, int] | None) -> bool:
    """없거나 만료된 행은 셈 0이다."""
    visitor = visitor or {"answered": 0, "guard_refused": 0}
    ip = ip or {"answered": 0}
    return (
        visitor["answered"] < VISITOR_ANSWERED_MAX
        and visitor["guard_refused"] < VISITOR_GUARD_REFUSED_MAX
        and ip["answered"] < IP_ANSWERED_MAX
    )


def _rows(visitor_id: str, ip: IpKeys) -> dict[str, dict[str, str | None]]:
    return {
        "visitor": {"kind": "visitor", "key": visitor_id, "coarse": None, "fine": None},
        "ip": {"kind": "ip", "key": ip.limit_key, "coarse": ip.band_coarse, "fine": ip.band_fine},
    }


class VisitorLimit:
    def __init__(self, pool: AsyncConnectionPool) -> None:
        self._pool = pool

    async def _read(self, conn: AsyncConnection, visitor_id: str, ip: IpKeys) -> bool:
        cursor = await conn.execute(_SNAPSHOT, {"visitor": visitor_id, "ip": ip.limit_key})
        rows = {row["key_kind"]: row for row in await cursor.fetchall()}
        return _can_ask(rows.get("visitor"), rows.get("ip"))

    async def snapshot(self, visitor_id: str, ip: IpKeys) -> bool:
        """`canAsk` — 행을 만들거나 덮어쓰지 않는다."""
        try:
            async with self._pool.connection() as conn:
                return await self._read(conn, visitor_id, ip)
        except (psycopg.Error, OSError) as exc:
            raise _unavailable(exc) from None

    async def admit(self, visitor_id: str, ip: IpKeys) -> None:
        """두 창을 열거나(만료면 덮어쓰고) 판정한다. 다 썼으면 `VisitorLimitReached`."""
        try:
            async with self._pool.connection() as conn:
                counts = {}
                for kind, params in _rows(visitor_id, ip).items():
                    counts[kind] = await (await conn.execute(_ADMIT, params)).fetchone()
        except (psycopg.Error, OSError) as exc:
            raise _unavailable(exc) from None
        if not _can_ask(counts["visitor"], counts["ip"]):
            raise VisitorLimitReached

    async def settle(self, visitor_id: str, ip: IpKeys, outcome: Outcome) -> bool:
        """턴 종료 셈 — `answered`면 두 행, `guard_refused`면 방문자 행만. 돌려주는 것은 셈 뒤 `canAsk`.

        `none`(실패 턴)은 세지 않는다. 실패하면 예외를 올린다 — 부르는 쪽(턴 실행)이 로그에 남긴다.
        """
        if outcome == "none":
            return await self.snapshot(visitor_id, ip)
        counts = {"answered": int(outcome == "answered"), "guard_refused": int(outcome == "guard_refused")}
        async with self._pool.connection() as conn:
            for kind, params in _rows(visitor_id, ip).items():
                if kind == "visitor" or outcome == "answered":
                    await conn.execute(_SETTLE, params | counts)
            return await self._read(conn, visitor_id, ip)


def _unavailable(exc: Exception) -> QuotaUnavailable:
    logger.warning("비로그인 한도 확인 불가", extra={"error_class": type(exc).__name__})
    return QuotaUnavailable()
