"""정합 의심 surface 큐의 PostgreSQL 어댑터 — 어드민 큐 백킹(DDL 정본 0054).

종전 프로덕션 조립은 `InMemorySuspicionSink`를 물고 있었다 — 가드가 낸 신호가 프로세스
종료와 함께 사라져 어드민이 볼 것이 없었다(설계상 "어드민 큐 신호·회귀 가시화"인데 큐가 없었다).

**쓰기 의미론 = 작품 단위 집합 교체**(`replace`). 정합은 상태 수렴 연산이라 매 실행이 그 작품의
의심 집합 전체를 다시 낸다 — append하면 원인이 교정돼 더는 나오지 않는 의심이 큐에 영구히 남는다.
교체는 한 트랜잭션이다: 지우고 넣는 사이에 어드민이 조회하면 큐가 잠깐 비어 보이기 때문이다.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING

from pipeline.store_pg_base import PgDatabase

if TYPE_CHECKING:
    from collections.abc import Sequence

    from pipeline.reconcile.reconcile import Suspicion


@dataclass
class PostgresSuspicionSink:
    """`SuspicionSink`의 PostgreSQL 구현 — `entity_suspicion` 작품 단위 교체."""

    db: PgDatabase

    def replace(self, anime_id: int, suspicions: Sequence[Suspicion]) -> None:
        rows = sorted({(s.subject, s.reason) for s in suspicions})
        with self.db.transaction():
            self.db.execute("DELETE FROM entity_suspicion WHERE anime_id = %s", (anime_id,))
            self.db.executemany(
                """
                INSERT INTO entity_suspicion (anime_id, subject, reason)
                VALUES (%s, %s, %s)
                ON CONFLICT (anime_id, subject, reason)
                DO UPDATE SET observed_at = now()
                """,
                [(anime_id, subject, reason) for subject, reason in rows],
            )

    def of_anime(self, anime_id: int) -> list[tuple[str, str]]:
        """작품의 현행 의심 (대상, 사유) 목록(진단·테스트 — 정렬 고정)."""
        rows = self.db.fetchall(
            "SELECT subject, reason FROM entity_suspicion WHERE anime_id = %s"
            " ORDER BY reason, subject",
            (anime_id,),
        )
        return [(r["subject"], r["reason"]) for r in rows]
