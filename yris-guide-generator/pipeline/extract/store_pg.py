"""delta 버전 저장소의 PostgreSQL 어댑터 — append-only + 활성 포인터(1).

DDL 정본 = migrations/0010(`delta_version`·`delta_fact`·`delta_active_pointer`). 그 DDL은 P2를
**트리거로** 강제한다(`delta_version`·`delta_fact`에 UPDATE/DELETE 금지). 그래서 이 어댑터에는
과거 버전을 고치는 경로가 아예 없다 — 재추출은 새 버전 INSERT + 포인터 행 UPDATE뿐이다.

**버전 번호는 DB에서 센다**: 인메모리는 `len(chain) + 1`이지만, 두 잡이 같은 체인에 동시에 append하면
파이썬 계산은 같은 번호를 두 번 낸다(UNIQUE 위반 또는 조용한 덮어쓰기). 체인 잠금(포인터 행
`FOR UPDATE`) 아래에서 `MAX(version) + 1`을 읽어 계산 주체를 DB로 옮긴다 — 포인터 전환과 같은
트랜잭션이라 "버전은 늘었는데 포인터는 옛 버전"인 상태가 없다.

`max_episode_touched`는 코드 스탬프(회차 좌표는 코드 스탬프)다. 이 슬라이스의 도메인 타입(`DeltaVersion`)에는
그 필드가
없고 회차 스탬프가 곧 경계라, DDL CHECK(`max_episode_touched >= episode_ordinal`)를 만족하도록
회차 값을 그대로 적는다(경계를 LLM 산출로 넓히는 경로가 없다는 뜻이기도 하다).
"""

from __future__ import annotations

from typing import TYPE_CHECKING, Any

from observability.trace import current_run_trace

from pipeline.extract.delta import (
    SOURCE_BASIS_SUBTITLE,
    SOURCE_BASIS_WIKI,
    DeltaFact,
    DeltaVersion,
    LineCitation,
    SourceRef,
    body_hash_for,
)
from pipeline.extract.vocab import Block, DeltaKind, Lane
from pipeline.store_pg_base import PgDatabase, json_value

if TYPE_CHECKING:
    from collections.abc import Sequence
    from uuid import UUID


class PostgresDeltaStore:
    """`DeltaStore` 포트의 PostgreSQL 구현(append-only 체인 + 활성 포인터 1)."""

    def __init__(self, db: PgDatabase) -> None:
        self._db = db

    def append_version(
        self,
        *,
        anime_id: int,
        episode_ordinal: int,
        block: Block,
        lane: Lane,
        filler_arc_id: str | None,
        facts: Sequence[DeltaFact],
        reasoning_citations: Sequence[LineCitation] = (),
        provenance: str = "extracted",
        source_ref: SourceRef | None = None,
        source_command_id: UUID | None = None,
    ) -> DeltaVersion:
        with self._db.transaction():
            self._lock_chain(anime_id, episode_ordinal, block)
            row = self._db.fetchone(
                """
                SELECT COALESCE(MAX(version), 0) AS last FROM delta_version
                 WHERE anime_id = %s AND episode_ordinal = %s AND block = %s
                """,
                (anime_id, episode_ordinal, block.value),
            )
            version = int(row["last"]) + 1
            # 쓰기 지점이 런 채널을 읽어 trace를 찍는다 — 추출 로직은 관측 id를 모른다.
            trace_id = current_run_trace()
            # 본문 해시는 **행이 서는 이 시점에** 민팅한다 — delta 쓰기 경로가 하나라서 여기가 유일
            # 민팅 지점이고, 뒤늦게 채우면 그 사이 파생물이 해시 없는 본문을 가리킨다.
            body_hash = body_hash_for(facts)
            inserted = self._db.fetchone(
                """
                INSERT INTO delta_version (
                    anime_id, episode_ordinal, block, lane, filler_arc_id, version,
                    max_episode_touched, provenance, reasoning_citations, generated_trace_id,
                    body_hash, source_basis, source_revision, source_synopsis_version,
                    source_command_id
                ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
                RETURNING delta_version_id
                """,
                (
                    anime_id,
                    episode_ordinal,
                    block.value,
                    lane.value,
                    filler_arc_id,
                    version,
                    episode_ordinal,  # 경계 = 회차 스탬프(코드가 찍는다)
                    provenance,
                    json_value([{"line": c.line} for c in reasoning_citations]),
                    trace_id,
                    body_hash,
                    source_ref.basis if source_ref is not None else None,
                    source_ref.revision if source_ref is not None else None,
                    source_ref.synopsis_version if source_ref is not None else None,
                    source_command_id,
                ),
            )
            version_id = inserted["delta_version_id"]
            self._db.executemany(
                """
                INSERT INTO delta_fact (delta_version_id, fold_key, kind, payload, citations, cited_digest)
                VALUES (%s,%s,%s,%s,%s,%s)
                """,
                [
                    (
                        version_id,
                        f.fold_key,
                        f.kind.value,
                        json_value(dict(f.payload)),
                        json_value([{"line": c.line} for c in f.citations]),
                        f.cited_digest,
                    )
                    for f in facts
                ],
            )
            self._db.execute(
                """
                INSERT INTO delta_active_pointer (anime_id, episode_ordinal, block, active_version)
                VALUES (%s,%s,%s,%s)
                ON CONFLICT (anime_id, episode_ordinal, block) DO UPDATE SET
                    active_version = EXCLUDED.active_version, updated_at = now()
                """,
                (anime_id, episode_ordinal, block.value, version),
            )
        return DeltaVersion(
            anime_id=anime_id,
            episode_ordinal=episode_ordinal,
            block=block,
            lane=lane,
            filler_arc_id=filler_arc_id,
            version=version,
            facts=tuple(facts),
            provenance=provenance,
            reasoning_citations=tuple(reasoning_citations),
            generated_trace_id=trace_id,
            body_hash=body_hash,
            source_ref=source_ref,
            source_command_id=source_command_id,
        )

    def active_version(
        self, anime_id: int, episode_ordinal: int, block: Block
    ) -> DeltaVersion | None:
        pointer = self._db.fetchone(
            """
            SELECT active_version FROM delta_active_pointer
             WHERE anime_id = %s AND episode_ordinal = %s AND block = %s
            """,
            (anime_id, episode_ordinal, block.value),
        )
        if pointer is None:
            return None
        rows = self._db.fetchall(
            """
            SELECT * FROM delta_version
             WHERE anime_id = %s AND episode_ordinal = %s AND block = %s AND version = %s
            """,
            (anime_id, episode_ordinal, block.value, pointer["active_version"]),
        )
        return self._version_of(rows[0]) if rows else None

    def all_versions(
        self, anime_id: int, episode_ordinal: int, block: Block
    ) -> list[DeltaVersion]:
        rows = self._db.fetchall(
            """
            SELECT * FROM delta_version
             WHERE anime_id = %s AND episode_ordinal = %s AND block = %s
             ORDER BY version
            """,
            (anime_id, episode_ordinal, block.value),
        )
        return [self._version_of(r) for r in rows]

    def active_episodes(self, anime_id: int, block: Block) -> list[int]:
        rows = self._db.fetchall(
            """
            SELECT episode_ordinal FROM delta_active_pointer
             WHERE anime_id = %s AND block = %s AND active_version > 0
             ORDER BY episode_ordinal
            """,
            (anime_id, block.value),
        )
        # active_version > 0: 체인 잠금이 세우는 placeholder 행(0)은 append 트랜잭션 안에서만
        # 존재하지만, 격리 수준 밖 관측·수동 조작 잔재까지 방어한다(0 = 활성 버전 없음).
        return [int(r["episode_ordinal"]) for r in rows]

    def record_usage_marks(
        self, anime_id: int, episode_ordinal: int, block: Block, fold_keys: Sequence[str]
    ) -> None:
        keys = tuple(dict.fromkeys(k for k in fold_keys if k))
        with self._db.transaction():
            self._db.execute(
                """
                DELETE FROM delta_usage_mark
                 WHERE anime_id = %s AND episode_ordinal = %s AND block = %s
                """,
                (anime_id, episode_ordinal, block.value),
            )
            for fold_key in keys:
                self._db.execute(
                    """
                    INSERT INTO delta_usage_mark (anime_id, episode_ordinal, block, fold_key)
                    VALUES (%s, %s, %s, %s)
                    ON CONFLICT (anime_id, episode_ordinal, block, fold_key) DO NOTHING
                    """,
                    (anime_id, episode_ordinal, block.value, fold_key),
                )

    def usage_marks(self, anime_id: int, block: Block) -> dict[str, tuple[int, ...]]:
        rows = self._db.fetchall(
            """
            SELECT fold_key, episode_ordinal FROM delta_usage_mark
             WHERE anime_id = %s AND block = %s
             ORDER BY fold_key, episode_ordinal
            """,
            (anime_id, block.value),
        )
        out: dict[str, list[int]] = {}
        for r in rows:
            out.setdefault(str(r["fold_key"]), []).append(int(r["episode_ordinal"]))
        return {k: tuple(v) for k, v in out.items()}

    # ── 내부 ─────────────────────────────────────────────────────────
    def _lock_chain(self, anime_id: int, episode_ordinal: int, block: Block) -> None:
        """체인 직렬화 — 포인터 행을 먼저 만들고 잠근다(없으면 만들고, 있으면 잠근다).

        포인터 행이 체인의 잠금 대상인 이유는 `delta_version`이 append-only(트리거)라 잠글 기존 행이
        신규 체인에는 없기 때문이다. 포인터는 체인당 정확히 1행이라 잠금 단위가 곧 체인이다.
        """
        self._db.execute(
            """
            INSERT INTO delta_active_pointer (anime_id, episode_ordinal, block, active_version)
            VALUES (%s,%s,%s,0)
            ON CONFLICT (anime_id, episode_ordinal, block) DO NOTHING
            """,
            (anime_id, episode_ordinal, block.value),
        )
        self._db.execute(
            """
            SELECT 1 FROM delta_active_pointer
             WHERE anime_id = %s AND episode_ordinal = %s AND block = %s FOR UPDATE
            """,
            (anime_id, episode_ordinal, block.value),
        )

    def _version_of(self, row: dict[str, Any]) -> DeltaVersion:
        facts = self._db.fetchall(
            """
            SELECT fold_key, kind, payload, citations, cited_digest FROM delta_fact
             WHERE delta_version_id = %s ORDER BY delta_fact_id
            """,
            (row["delta_version_id"],),
        )
        block = Block(row["block"])
        return DeltaVersion(
            anime_id=row["anime_id"],
            episode_ordinal=row["episode_ordinal"],
            block=block,
            lane=Lane(row["lane"]),
            filler_arc_id=row["filler_arc_id"],
            version=row["version"],
            facts=tuple(
                DeltaFact(
                    block=block,
                    kind=DeltaKind(f["kind"]),
                    fold_key=f["fold_key"],
                    payload=f["payload"] or {},
                    citations=tuple(LineCitation(line=int(c["line"])) for c in f["citations"] or ()),
                    cited_digest=f["cited_digest"],
                )
                for f in facts
            ),
            provenance=row["provenance"],
            reasoning_citations=tuple(
                LineCitation(line=int(c["line"])) for c in row["reasoning_citations"] or ()
            ),
            generated_trace_id=row["generated_trace_id"],
            # 행에 적힌 해시가 권위다 — JSONB 왕복이 payload 표기를 흔들어도(수치 표현 등) 저장 시점
            # 값이 유지돼야 하류 파생 키가 저장 전후로 갈리지 않는다. 컬럼 도입 전 행은 비어 있으므로
            # 그 경우에만 facts에서 다시 뜬다(도메인 타입 기본값 경로).
            body_hash=row["body_hash"] or "",
            source_ref=_source_ref_of(row),
            source_command_id=row.get("source_command_id"),
        )


def _source_ref_of(row: dict[str, Any]) -> SourceRef | None:
    """버전 행의 원천 판 열 → 도메인 값(기록 전 행·짝이 어긋난 행은 None — CHECK가 짝을 지킨다)."""
    basis = row.get("source_basis")
    if basis == SOURCE_BASIS_WIKI and row.get("source_revision") is not None:
        return SourceRef(basis=basis, revision=row["source_revision"])
    if basis == SOURCE_BASIS_SUBTITLE and row.get("source_synopsis_version") is not None:
        return SourceRef(basis=basis, synopsis_version=int(row["source_synopsis_version"]))
    return None
