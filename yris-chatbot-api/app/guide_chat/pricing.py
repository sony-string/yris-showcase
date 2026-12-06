"""단가 행 선택과 턴 비용(SPEC-FDH-12-chatbot-quota §2 「단가와 비용」 · §3.3, ARCH §4 불변식 · LD-6).

턴에는 토큰 원값과 그 턴에 유효한 단가 행의 FK 둘만 있다 — 비용은 저장하지 않고 조회 때 계산한다.
비용 식은 `COST` 한 곳에만 둔다. 차감(`price`)과 사후 집계(MON-3)가 같은 식을 쓴다:
`SELECT {COST} FROM turn t {PRICE_JOIN} …`.
"""

from __future__ import annotations

from psycopg_pool import AsyncConnectionPool

# 턴 비용(마이크로달러) — 별칭 t = 턴, a = 답변 단가 행, e = 임베딩 단가 행. 단가 단위는 100만 토큰당
# 마이크로달러다. 단가 행이 없는 몫은 0이고 결과는 내림이다(사용자에게 유리한 쪽).
COST = """
    floor((
        COALESCE(
            (t.prompt_tokens - t.cached_tokens)::numeric * a.input_usd_micro_per_1m
            + t.cached_tokens::numeric * COALESCE(a.cached_input_usd_micro_per_1m, a.input_usd_micro_per_1m)
            + (t.completion_tokens::numeric + t.reasoning_tokens) * a.output_usd_micro_per_1m,
            0
        ) + COALESCE(t.embedding_tokens::numeric * e.embedding_usd_micro_per_1m, 0)
    ) / 1000000)::bigint
"""
PRICE_JOIN = """
    LEFT JOIN model_price a ON a.id = t.model_price_id
    LEFT JOIN model_price e ON e.id = t.embedding_model_price_id
"""

# 그 턴의 `model` · `embedding_model`마다 `effective_from ≤ 턴의 created_at`인 최신 단가 행을 골라 FK 둘에
# 적고 비용을 돌려준다 — 한 문이다. 맞는 행이 없으면 FK는 NULL이다.
_PRICE_TURN = f"""
    WITH picked AS (
        SELECT turn.id,
            (
                SELECT p.id FROM model_price p
                WHERE p.model = turn.model AND p.input_usd_micro_per_1m IS NOT NULL
                    AND p.effective_from <= turn.created_at
                ORDER BY p.effective_from DESC LIMIT 1
            ) AS answer_price_id,
            (
                SELECT p.id FROM model_price p
                WHERE p.model = turn.embedding_model AND p.embedding_usd_micro_per_1m IS NOT NULL
                    AND p.effective_from <= turn.created_at
                ORDER BY p.effective_from DESC LIMIT 1
            ) AS embedding_price_id
        FROM turn WHERE turn.id = %(turn_id)s
    ), priced AS (
        UPDATE turn SET model_price_id = picked.answer_price_id,
            embedding_model_price_id = picked.embedding_price_id
        FROM picked WHERE turn.id = picked.id
        RETURNING turn.*
    )
    SELECT {COST} AS cost FROM priced t {PRICE_JOIN}
"""


class Pricing:
    def __init__(self, pool: AsyncConnectionPool) -> None:
        self._pool = pool

    async def price(self, turn_id: int) -> int:
        """그 턴의 단가 행 FK 둘을 적고 비용(마이크로달러)을 돌려준다. 턴이 없으면 0.

        턴은 `turn.id`로만 찾는다 — 턴 id는 턴 실행이 넘기는 내부 값이고, 회원 턴(`charge`)과 방문자 턴
        (`record_price`)이 같은 SQL을 쓴다.
        """
        async with self._pool.connection() as conn:
            row = await (await conn.execute(_PRICE_TURN, {"turn_id": turn_id})).fetchone()
        return row["cost"] if row else 0
