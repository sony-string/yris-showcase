"""자막 줄거리 저장소 — 인메모리 어댑터(결정적 테스트·조립 기판). PG 어댑터와 같은 의미론."""

from __future__ import annotations

import threading
from dataclasses import replace
from datetime import UTC, datetime

from pipeline.subtitle.synopsis.store import STATUS_ACCEPTED, STATUS_ISOLATED, SynopsisRecord


class InMemorySynopsisStore:
    """(작품, 회차) → 판 목록(판 번호 오름차순). 러너 워커가 병렬로 쓰므로 잠금으로 직렬화한다."""

    def __init__(self) -> None:
        self._versions: dict[tuple[int, int], list[SynopsisRecord]] = {}
        self._lock = threading.Lock()

    def active(self, anime_id: int, episode_ordinal: int) -> SynopsisRecord | None:
        with self._lock:
            return next((r for r in self._versions.get((anime_id, episode_ordinal), ()) if r.is_active), None)

    def actives(self, anime_id: int) -> dict[int, SynopsisRecord]:
        with self._lock:
            return {
                ordinal: record
                for (aid, ordinal), rows in sorted(self._versions.items())
                if aid == anime_id
                for record in rows
                if record.is_active
            }

    def latest(self, anime_id: int, episode_ordinal: int) -> SynopsisRecord | None:
        with self._lock:
            rows = self._versions.get((anime_id, episode_ordinal), ())
            return rows[-1] if rows else None

    def put_accepted(self, record: SynopsisRecord) -> SynopsisRecord:
        if record.status != STATUS_ACCEPTED:
            raise ValueError(f"put_accepted에 {record.status} 판")
        return self._append(record, active=True)

    def put_isolated(self, record: SynopsisRecord) -> SynopsisRecord:
        if record.status != STATUS_ISOLATED:
            raise ValueError(f"put_isolated에 {record.status} 판")
        return self._append(record, active=False)

    def bump_attempt(self, anime_id: int, episode_ordinal: int, version: int) -> int:
        with self._lock:
            rows = self._versions.get((anime_id, episode_ordinal), [])
            for index, row in enumerate(rows):
                if row.version == version:
                    rows[index] = replace(row, attempt_count=row.attempt_count + 1)
                    return rows[index].attempt_count
        raise LookupError(f"판 없음: {anime_id}/{episode_ordinal}/v{version}")

    def deactivate(self, anime_id: int, episode_ordinal: int, version: int) -> bool:
        with self._lock:
            rows = self._versions.get((anime_id, episode_ordinal), [])
            for index, row in enumerate(rows):
                if row.version == version and row.is_active:
                    rows[index] = replace(row, is_active=False)
                    return True
            return False

    def _append(self, record: SynopsisRecord, *, active: bool) -> SynopsisRecord:
        with self._lock:
            rows = self._versions.setdefault((record.anime_id, record.episode_ordinal), [])
            if active:
                rows[:] = [replace(r, is_active=False) if r.is_active else r for r in rows]
            stored = replace(
                record,
                version=(rows[-1].version + 1) if rows else 1,
                attempt_count=1,
                is_active=active,
                created_at=datetime.now(UTC),
            )
            rows.append(stored)
            return stored
