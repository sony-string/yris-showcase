"""엔티티/이름 저장소의 PostgreSQL 어댑터 — 소유 테이블 `entity`·`entity_name`(DDL 정본 0008·0009·0171).

병합은 **행을 지우지 않는 간선**이다(`entity.merged_into` — 0171). 종전 병합은 원천 이름을 대상으로
옮기고 원천 행을 지웠는데, 추출 사실은 추가만 되는 표라 그 사실이 가리키던 id가 고아가 됐다. 이제
원천 행·이름 행은 그대로 두고 간선만 적으며, 읽는 쪽이 `registry.identity`로 대표 id를 푼다. 간선
열(`merged_into`·`merge_origin`·`merge_locked`)은 엔티티 upsert의 SET 목록에 없다 — 추출이 같은 id를
다시 등록해도 병합이 풀리지 않는다.
"""

from __future__ import annotations

from pipeline.extract.vocab import EntityKind, Lane
from pipeline.store_pg_base import PgDatabase

from registry.entity import EntityName, EntityRecord, split_entity_id
from registry.identity import (
    MAX_REDIRECT_DEPTH,
    IdentityMap,
    crosses_mask_link,
    identity_from_edges,
)
from registry.snapshot import RegistrySnapshot


class PostgresRegistryStore:
    """`RegistryStore` 포트의 PostgreSQL 구현."""

    def __init__(self, db: PgDatabase) -> None:
        self._db = db

    def upsert_entity(self, record: EntityRecord) -> None:
        self._db.execute(
            """
            INSERT INTO entity (
                entity_id, anime_id, kind, origin_lane, origin_filler_arc_id, isolated
            ) VALUES (%s,%s,%s,%s,%s,%s)
            ON CONFLICT (entity_id) DO UPDATE SET
                anime_id = EXCLUDED.anime_id,
                kind = EXCLUDED.kind,
                origin_lane = EXCLUDED.origin_lane,
                origin_filler_arc_id = EXCLUDED.origin_filler_arc_id,
                isolated = EXCLUDED.isolated
            """,
            (
                record.entity_id,
                record.anime_id,
                record.kind.value,
                record.origin_lane.value,
                record.origin_filler_arc_id,
                record.isolated,
            ),
        )

    def get_entity(self, entity_id: str) -> EntityRecord | None:
        row = self._db.fetchone("SELECT * FROM entity WHERE entity_id = %s", (entity_id,))
        return None if row is None else _entity_of(row)

    def all_entities(self, anime_id: int) -> list[EntityRecord]:
        rows = self._db.fetchall(
            "SELECT * FROM entity WHERE anime_id = %s ORDER BY entity_id", (anime_id,)
        )
        return [_entity_of(r) for r in rows]

    def snapshot(self, anime_id: int) -> RegistrySnapshot:
        return RegistrySnapshot(
            anime_id=anime_id,
            entities={r.entity_id: r for r in self.all_entities(anime_id)},
            identity=self.identity(anime_id),
        )

    def upsert_name(self, name: EntityName) -> None:
        self._db.execute(
            """
            INSERT INTO entity_name (entity_id, display_name, reveal_episode, is_real_name, mask_of)
            VALUES (%s,%s,%s,%s,%s)
            ON CONFLICT (entity_id, display_name) DO UPDATE SET
                reveal_episode = EXCLUDED.reveal_episode,
                is_real_name = EXCLUDED.is_real_name,
                mask_of = EXCLUDED.mask_of
            """,
            (
                name.entity_id,
                name.display_name,
                name.reveal_episode,
                name.is_real_name,
                name.mask_of,
            ),
        )

    def names_of(self, entity_id: str) -> list[EntityName]:
        rows = self._db.fetchall(
            "SELECT * FROM entity_name WHERE entity_id = %s ORDER BY display_name", (entity_id,)
        )
        return [_name_of(r) for r in rows]

    def all_names(self, anime_id: int) -> list[EntityName]:
        rows = self._db.fetchall(
            """
            SELECT n.* FROM entity_name n JOIN entity e ON e.entity_id = n.entity_id
             WHERE e.anime_id = %s ORDER BY n.entity_id, n.display_name
            """,
            (anime_id,),
        )
        return [_name_of(r) for r in rows]

    def insert_name_if_absent(self, name: EntityName) -> None:
        self._db.execute(
            """
            INSERT INTO entity_name (entity_id, display_name, reveal_episode, is_real_name, mask_of)
            VALUES (%s,%s,%s,%s,%s)
            ON CONFLICT (entity_id, display_name) DO NOTHING
            """,
            (
                name.entity_id,
                name.display_name,
                name.reveal_episode,
                name.is_real_name,
                name.mask_of,
            ),
        )

    def redirects(self, anime_id: int) -> dict[str, str]:
        rows = self._db.fetchall(
            """
            SELECT entity_id, merged_into FROM entity
             WHERE anime_id = %s AND merged_into IS NOT NULL
            """,
            (anime_id,),
        )
        return {r["entity_id"]: r["merged_into"] for r in rows}

    def identity(self, anime_id: int) -> IdentityMap:
        return identity_from_edges(self.redirects(anime_id))

    def set_redirect(self, source_id: str, target_id: str, *, origin: str) -> bool:
        """간선 한 줄 — 비어 있고 잠기지 않은 원천만. 순환·종류·작품 위반은 트리거·CHECK가 막는다."""
        with self._db.transaction():
            target = self._db.fetchone(
                "SELECT anime_id, kind FROM entity WHERE entity_id = %s", (target_id,)
            )
            if target is None:
                return False
            # 순환은 트리거가 예외로 막는다 — 정합이 잡 전체를 멈추지 않게 여기서 먼저 걸러 False로 답한다.
            edges = self.redirects(target["anime_id"])
            cursor, depth = target_id, 0
            while cursor is not None:
                if cursor == source_id or depth > MAX_REDIRECT_DEPTH:
                    return False
                cursor, depth = edges.get(cursor), depth + 1
            if crosses_mask_link(
                self.all_names(target["anime_id"]),
                identity_from_edges(edges),
                source_id,
                target_id,
            ):
                return False  # 가면↔본명 무리 — 트리거도 막지만 정합이 예외로 멈추지 않게 먼저 답한다.
            updated = self._db.execute(
                """
                UPDATE entity
                   SET merged_into = %s, merge_origin = %s, merged_at = now()
                 WHERE entity_id = %s AND anime_id = %s AND kind = %s
                   AND merged_into IS NULL AND NOT merge_locked AND entity_id <> %s
                """,
                (target_id, origin, source_id, target["anime_id"], target["kind"], target_id),
            )
        return bool(updated)

    def admin_merge(self, source_id: str, target_id: str) -> bool:
        """어드민 묶기 — 기존 간선·잠금과 무관하게 고쳐 쓰고 잠근다. 위반이면 트리거 전에 걸러 False."""
        with self._db.transaction():
            rows = self._db.fetchall(
                "SELECT entity_id, anime_id, kind FROM entity WHERE entity_id IN (%s, %s)",
                (source_id, target_id),
            )
            found = {r["entity_id"]: r for r in rows}
            source, target = found.get(source_id), found.get(target_id)
            if (
                source is None
                or target is None
                or source_id == target_id
                or (source["anime_id"], source["kind"]) != (target["anime_id"], target["kind"])
            ):
                return False
            # 지금 간선은 빼고 본다 — 어드민 묶기는 그 간선을 고쳐 쓴다(트리거와 같은 판정).
            edges = {
                src: dst for src, dst in self.redirects(target["anime_id"]).items() if src != source_id
            }
            cursor, depth = target_id, 0
            while cursor is not None:
                if cursor == source_id or depth > MAX_REDIRECT_DEPTH:
                    return False
                cursor, depth = edges.get(cursor), depth + 1
            if crosses_mask_link(
                self.all_names(target["anime_id"]), identity_from_edges(edges), source_id, target_id
            ):
                return False
            updated = self._db.execute(
                """
                UPDATE entity
                   SET merged_into = %s, merge_origin = 'admin', merge_locked = true, merged_at = now()
                 WHERE entity_id = %s
                """,
                (target_id, source_id),
            )
        return bool(updated)

    def admin_unmerge(self, source_id: str) -> bool:
        updated = self._db.execute(
            """
            UPDATE entity
               SET merged_into = NULL, merge_origin = NULL, merge_locked = true, merged_at = NULL
             WHERE entity_id = %s
            """,
            (source_id,),
        )
        return bool(updated)

    def cast_designations(self, anime_id: int) -> dict[str, str]:
        rows = self._db.fetchall(
            """
            SELECT entity_id, cast_designation FROM entity
             WHERE anime_id = %s AND cast_designation IS NOT NULL
            """,
            (anime_id,),
        )
        return {r["entity_id"]: r["cast_designation"] for r in rows}

    def set_cast_designation(self, entity_id: str, value: str | None) -> bool:
        updated = self._db.execute(
            "UPDATE entity SET cast_designation = %s WHERE entity_id = %s AND kind = 'character'",
            (value, entity_id),
        )
        return bool(updated)

    def splits(self, anime_id: int) -> dict[str, tuple[int, str]]:
        rows = self._db.fetchall(
            "SELECT entity_id, from_episode, split_entity_id FROM entity_split WHERE anime_id = %s",
            (anime_id,),
        )
        return {r["entity_id"]: (r["from_episode"], r["split_entity_id"]) for r in rows}

    def split_entity(self, entity_id: str, from_episode: int) -> str | None:
        """새 인물·이름 복사·규칙을 한 트랜잭션에 적는다(0216) — 읽는 쪽이 반쯤 나뉜 상태를 보지 않는다."""
        new_id = split_entity_id(entity_id, from_episode)
        with self._db.transaction():
            source = self._db.fetchone("SELECT * FROM entity WHERE entity_id = %s", (entity_id,))
            if source is None:
                return None
            rule = self._db.fetchone(
                "SELECT from_episode, split_entity_id FROM entity_split WHERE entity_id = %s FOR UPDATE",
                (entity_id,),
            )
            if rule is not None:
                same = (rule["from_episode"], rule["split_entity_id"]) == (from_episode, new_id)
                return new_id if same else None
            self._db.execute(
                """
                INSERT INTO entity (entity_id, anime_id, kind, origin_lane, origin_filler_arc_id, isolated)
                VALUES (%s, %s, %s, %s, %s, false)
                ON CONFLICT (entity_id) DO NOTHING
                """,
                (
                    new_id,
                    source["anime_id"],
                    source["kind"],
                    source["origin_lane"],
                    source["origin_filler_arc_id"],
                ),
            )
            self._db.execute(
                """
                UPDATE entity
                   SET merged_into = NULL, merge_origin = NULL, merge_locked = true, merged_at = NULL
                 WHERE entity_id = %s
                """,
                (new_id,),
            )
            self._db.execute(
                """
                INSERT INTO entity_name (entity_id, display_name, reveal_episode, is_real_name, mask_of)
                SELECT %s, n.display_name, GREATEST(n.reveal_episode, %s), n.is_real_name, NULL
                  FROM entity_name n
                 WHERE n.entity_id = %s
                ON CONFLICT (entity_id, display_name) DO NOTHING
                """,
                (new_id, from_episode, entity_id),
            )
            self._db.execute(
                "INSERT INTO entity_split (anime_id, entity_id, from_episode, split_entity_id)"
                " VALUES (%s, %s, %s, %s)",
                (source["anime_id"], entity_id, from_episode, new_id),
            )
        return new_id

    def unsplit(self, entity_id: str) -> bool:
        with self._db.transaction():
            rule = self._db.fetchone(
                "SELECT split_entity_id FROM entity_split WHERE entity_id = %s FOR UPDATE", (entity_id,)
            )
            if rule is None:
                return True
            if not self.admin_merge(rule["split_entity_id"], entity_id):
                return False
            self._db.execute("DELETE FROM entity_split WHERE entity_id = %s", (entity_id,))
        return True

    def locked_entities(self, anime_id: int) -> frozenset[str]:
        rows = self._db.fetchall(
            "SELECT entity_id FROM entity WHERE anime_id = %s AND merge_locked", (anime_id,)
        )
        return frozenset(r["entity_id"] for r in rows)

    def name_classes(self, anime_id: int) -> dict[str, tuple[str, str]]:
        rows = self._db.fetchall(
            """
            SELECT entity_id, name_class, name_class_origin FROM entity
             WHERE anime_id = %s AND name_class IS NOT NULL
            """,
            (anime_id,),
        )
        return {
            r["entity_id"]: (r["name_class"], r["name_class_origin"] or "reconcile") for r in rows
        }

    def set_name_class(self, entity_id: str, name_class: str | None) -> bool:
        updated = self._db.execute(
            """
            UPDATE entity
               SET name_class = %s,
                   name_class_origin = CASE WHEN %s::text IS NULL THEN NULL ELSE 'reconcile' END
             WHERE entity_id = %s AND name_class_origin IS DISTINCT FROM 'admin'
               AND name_class IS DISTINCT FROM %s
            """,
            (name_class, name_class, entity_id, name_class),
        )
        return bool(updated)


def _entity_of(row: dict) -> EntityRecord:
    return EntityRecord(
        entity_id=row["entity_id"],
        kind=EntityKind(row["kind"]),
        anime_id=row["anime_id"],
        origin_lane=Lane(row["origin_lane"]),
        origin_filler_arc_id=row["origin_filler_arc_id"],
        isolated=row["isolated"],
    )


def _name_of(row: dict) -> EntityName:
    return EntityName(
        entity_id=row["entity_id"],
        display_name=row["display_name"],
        reveal_episode=row["reveal_episode"],
        is_real_name=row["is_real_name"],
        mask_of=row["mask_of"],
    )
