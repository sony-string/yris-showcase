"""`song_link` 인메모리 어댑터 — 결정적 조립·테스트용(프로덕션 PG 어댑터로 치환되는 seam).

포트 의미론(`ports.SongLinkStore`)을 그대로 재현한다: `link_id` 키 upsert(content-addressed라
재수집이 후보를 부풀리지 않는다) · 사멸 행 보존(재수집·수기 후보 추적) · 작품 단위 전량 읽기.
정렬은 결정적으로 고정한다 — 수집·재검증·검수 큐가 같은 순서를 보게(재현 가능한 배치).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from uuid import UUID

    from pipeline.process.song_link import LinkPlatform, SongLink, SongSearchAttempt


@dataclass
class InMemorySongLinkStore:
    """`song_link`·`song_search_attempt` 테이블 인메모리 구현."""

    rows: dict[UUID, SongLink] = field(default_factory=dict)
    # 검색 시도 이력 — 키 = (작품, 곡, 플랫폼). 링크 행과 별개 축이다: 후보 0인 곡은 링크
    # 행 자체가 없어서 시도를 적을 자리가 없다.
    attempts: dict[tuple[int, str, str], SongSearchAttempt] = field(default_factory=dict)

    def links(self, anime_id: int) -> list[SongLink]:
        return sorted(
            (row for row in self.rows.values() if row.anime_id == anime_id),
            key=lambda row: (row.song_key, row.platform.value, str(row.link_id)),
        )

    def get_link(self, link_id: UUID) -> SongLink | None:
        return self.rows.get(link_id)

    def upsert_link(self, link: SongLink) -> None:
        self.rows[link.link_id] = link

    def search_attempts(self, anime_id: int) -> list[SongSearchAttempt]:
        return sorted(
            (row for row in self.attempts.values() if row.anime_id == anime_id),
            key=lambda row: (row.song_key, row.platform.value),
        )

    def upsert_search_attempt(self, attempt: SongSearchAttempt) -> None:
        self.attempts[(attempt.anime_id, attempt.song_key, attempt.platform.value)] = attempt

    def clear_search_attempt(self, anime_id: int, song_key: str, platform: LinkPlatform) -> None:
        self.attempts.pop((anime_id, song_key, platform.value), None)
