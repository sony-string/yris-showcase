"""ko.wikipedia 인물 로스터 어댑터 — fetch·429/503 백오프·위임 union 오케스트레이션.

⚠️ **통합 시 치환 —**: 어댑터 공통 계약(ⓐ 원문 비저장 · ⓒ 에러 예외 승격 · ⓓ 토글)의
코드 정본은(collect)다. 이 슬라이스는 로스터 어댑터를 소유하나(ⓑ) 공용 base를 신설하지
않고 문서 계약에 맞춘 로컬 구현만 둔다 — 어댑터 base 머지 시 이 fetch 골격을 그 base로 치환.

순수 파싱은 `pipeline.process.roster`. 이 어댑터는 그 위에서 **작품 정체 확인 변형 시도 → 로스터
파싱 → `{{본문}}` 위임 1-hop union**을 오케스트레이션하고 **429/503 백오프 재시도**(ko.wikipedia가
버스트를 rate-limit — 재시도 없으면 온보딩 런이 통째로 죽는다). 그 외 오류는 우아한 강등.
"""

from __future__ import annotations

import time
from dataclasses import dataclass
from typing import TYPE_CHECKING, Protocol, runtime_checkable

from pipeline.process.ports import RosterResult
from pipeline.process.roster import (
    extract_roster,
    find_delegations,
    merge_roster_entries,
    passes_work_identity,
)

if TYPE_CHECKING:
    from collections.abc import Callable, Sequence

    from pipeline.process.ports import RosterEntry

# 일반명사 제목의 작품 문서 변형 시도 접미(로스터 나오는 첫 문서 채택).
_TITLE_VARIANTS = ("", " (만화)", " (애니메이션)")
_BACKOFF_STATUSES = frozenset({429, 503})


class RateLimited(Exception):
    """ko.wikipedia rate-limit(429/503) — 백오프 재시도 대상(조용한 성공 금지)."""

    def __init__(self, status: int) -> None:
        super().__init__(f"rate limited: {status}")
        self.status = status


@dataclass(frozen=True)
class Page:
    """위키 문서 fetch 결과 — 원문 위키텍스트(공개 인물명 소스, 자막 원문과 별개)."""

    title: str
    wikitext: str
    exists: bool = True


@runtime_checkable
class PageFetcher(Protocol):
    """ko.wikipedia 문서 fetch 경계(MediaWiki API — 크롤링 금지). 429/503은 `RateLimited`."""

    def fetch(self, title: str) -> Page: ...


@dataclass
class KoWikipediaRoster:
    """RosterSource 구현 — 정체 확인·위임 union·백오프. 테스트는 fake PageFetcher 주입."""

    fetcher: PageFetcher
    max_retries: int = 3
    base_backoff_seconds: float = 0.5
    sleep: Callable[[float], None] = time.sleep

    def fetch_roster(self, anime_id: int, entrypoint: str) -> RosterResult:
        """작품 로스터를 가져온다. 정체 확인 통과 + 로스터 존재하는 첫 변형 채택, 위임 union.

        미해결(로스터 부재) = `resolved=False`(파서 결함 아님 — 음차 유지 + 수기 사전).
        fetch 실패(429/503 재시도 소진·기타 오류) = 우아한 강등(resolved=False + detail).
        """
        page = self._resolve_work_page(entrypoint)
        if page is None:
            return RosterResult(entries=(), resolved=False, detail="작품 정체 확인 실패·로스터 부재")

        # 인라인 ∪ 위임을 **병기 보유 우선 합집합**으로 중복 제거. 표시명 first-wins는
        # 병기 없는 인라인 엔트리가 병기 보유 위임 엔트리를 밀어내 정확 키를 죽였다(실측).
        entries = merge_roster_entries(
            [*extract_roster(page.wikitext), *self._union_delegations(page.wikitext)]
        )
        if not entries:
            return RosterResult(
                entries=(), resolved=False, source_title=page.title, detail="로스터 부재(음차 유지)"
            )
        return RosterResult(entries=tuple(entries), resolved=True, source_title=page.title)

    def _resolve_work_page(self, entrypoint: str) -> Page | None:
        for suffix in _TITLE_VARIANTS:
            title = f"{entrypoint}{suffix}"
            page = self._fetch_graceful(title)
            if page is None or not page.exists:
                continue
            if not passes_work_identity(page.title, page.wikitext):
                continue
            if extract_roster(page.wikitext) or find_delegations(page.wikitext):
                return page
        return None

    def _union_delegations(self, wikitext: str) -> list[RosterEntry]:
        """위임 문서 1-hop 로스터를 그대로 모은다 — 중복 제거는 호출측 합집합(병기 보존)."""
        extra: list[RosterEntry] = []
        for target in find_delegations(wikitext):
            page = self._fetch_graceful(target)
            if page is None or not page.exists:
                continue
            extra.extend(extract_roster(page.wikitext))
        return extra

    def _fetch_graceful(self, title: str) -> Page | None:
        """백오프 재시도로 fetch. 재시도 소진·기타 오류 = None(우아한 강등, 마커는 호출측)."""
        for attempt in range(self.max_retries):
            try:
                return self.fetcher.fetch(title)
            except RateLimited:
                if attempt == self.max_retries - 1:
                    return None
                self.sleep(self.base_backoff_seconds * (2**attempt))
            except Exception:
                return None
        return None


def union_rosters(*results: RosterResult) -> Sequence[RosterEntry]:
    """여러 RosterResult의 인물을 표시명 기준 union — 병기·별칭 합집합(병기 보유 우선)."""
    return merge_roster_entries(entry for result in results for entry in result.entries)
