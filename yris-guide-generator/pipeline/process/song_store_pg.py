"""`song_link`·`song_search_attempt`의 PostgreSQL 어댑터 — DDL 정본 = migrations/0027·0030·0035.

포트 의미론(`ports.SongLinkStore`) 그대로다: `link_id` 키 upsert(재수집이 후보를 부풀리지 않는다)·
사멸 행 보존(재수집·수기 후보 추적)·작품 단위 전량 읽기. 정렬도 인메모리와 같은 결정적 키
(`song_key`, `platform`, `link_id`)를 쓴다 — 수집·재검증·검수 큐가 같은 배치 순서를 봐야 재현이 된다.

0030의 **승인 부분 유니크**(`(anime_id, song_key, platform) WHERE status IN ('approved','manual')`)가
여기서 처음 실효한다: 인메모리는 그 제약을 재현하지 않으므로, 같은 곡·같은 플랫폼에 승인 행을 둘 만드는
버그는 PG에서만 `UniqueViolation`으로 드러난다. 예외를 삼키지 않는다 — 승인 2행은 게시 URL이 둘이라는
뜻이고, 조용히 하나를 고르면 어느 쪽이 실릴지가 정렬 운에 달린다.
"""

from __future__ import annotations

from typing import TYPE_CHECKING, Any
from uuid import UUID

from pipeline.process.song_link import LinkPlatform, LinkStatus, SongLink, SongSearchAttempt
from pipeline.store_pg_base import PgDatabase, as_float

if TYPE_CHECKING:
    pass


class PostgresSongLinkStore:
    """`SongLinkStore` 포트의 PostgreSQL 구현."""

    def __init__(self, db: PgDatabase) -> None:
        self._db = db

    # ── song_link ────────────────────────────────────────────────────
    def links(self, anime_id: int) -> list[SongLink]:
        rows = self._db.fetchall(
            """
            SELECT * FROM song_link WHERE anime_id = %s
             ORDER BY song_key, platform, link_id
            """,
            (anime_id,),
        )
        return [_link_of(r) for r in rows]

    def get_link(self, link_id: UUID) -> SongLink | None:
        row = self._db.fetchone("SELECT * FROM song_link WHERE link_id = %s", (str(link_id),))
        return None if row is None else _link_of(row)

    def upsert_link(self, link: SongLink) -> None:
        self._db.execute(
            """
            INSERT INTO song_link (
                link_id, anime_id, song_key, song_title, artist, platform, external_id, url,
                match_score, status, last_verified_at, verify_due_at, verify_failed,
                removed_reason, platform_degraded, updated_at
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s, now())
            ON CONFLICT (link_id) DO UPDATE SET
                song_key = EXCLUDED.song_key,
                song_title = EXCLUDED.song_title,
                artist = EXCLUDED.artist,
                platform = EXCLUDED.platform,
                external_id = EXCLUDED.external_id,
                url = EXCLUDED.url,
                match_score = EXCLUDED.match_score,
                status = EXCLUDED.status,
                last_verified_at = EXCLUDED.last_verified_at,
                verify_due_at = EXCLUDED.verify_due_at,
                verify_failed = EXCLUDED.verify_failed,
                removed_reason = EXCLUDED.removed_reason,
                platform_degraded = EXCLUDED.platform_degraded,
                updated_at = now()
            """,
            (
                str(link.link_id),
                link.anime_id,
                link.song_key,
                link.song_title,
                link.artist,
                link.platform.value,
                link.external_id,
                link.url,
                link.match_score,
                link.status.value,
                link.last_verified_at,
                link.verify_due_at,
                link.verify_failed,
                link.removed_reason,
                link.platform_degraded,
            ),
        )

    # ── song_search_attempt ───────────────────────────────────
    def search_attempts(self, anime_id: int) -> list[SongSearchAttempt]:
        rows = self._db.fetchall(
            """
            SELECT * FROM song_search_attempt WHERE anime_id = %s ORDER BY song_key, platform
            """,
            (anime_id,),
        )
        return [
            SongSearchAttempt(
                anime_id=r["anime_id"],
                song_key=r["song_key"],
                platform=LinkPlatform(r["platform"]),
                failure_count=r["failure_count"],
                last_attempt_at=r["last_attempt_at"],
                next_attempt_at=r["next_attempt_at"],
            )
            for r in rows
        ]

    def upsert_search_attempt(self, attempt: SongSearchAttempt) -> None:
        self._db.execute(
            """
            INSERT INTO song_search_attempt (
                anime_id, song_key, platform, failure_count, last_attempt_at, next_attempt_at
            ) VALUES (%s,%s,%s,%s,%s,%s)
            ON CONFLICT (anime_id, song_key, platform) DO UPDATE SET
                failure_count = EXCLUDED.failure_count,
                last_attempt_at = EXCLUDED.last_attempt_at,
                next_attempt_at = EXCLUDED.next_attempt_at
            """,
            (
                attempt.anime_id,
                attempt.song_key,
                attempt.platform.value,
                attempt.failure_count,
                attempt.last_attempt_at,
                attempt.next_attempt_at,
            ),
        )

    def clear_search_attempt(self, anime_id: int, song_key: str, platform: LinkPlatform) -> None:
        self._db.execute(
            """
            DELETE FROM song_search_attempt
             WHERE anime_id = %s AND song_key = %s AND platform = %s
            """,
            (anime_id, song_key, platform.value),
        )


def _link_of(row: dict[str, Any]) -> SongLink:
    return SongLink(
        link_id=UUID(str(row["link_id"])),
        anime_id=row["anime_id"],
        song_key=row["song_key"],
        song_title=row["song_title"],
        platform=LinkPlatform(row["platform"]),
        last_verified_at=row["last_verified_at"],
        verify_due_at=row["verify_due_at"],
        artist=row["artist"],
        external_id=row["external_id"],
        url=row["url"],
        match_score=as_float(row["match_score"]),
        status=LinkStatus(row["status"]),
        verify_failed=row["verify_failed"],
        removed_reason=row["removed_reason"],
        platform_degraded=row["platform_degraded"],
    )
