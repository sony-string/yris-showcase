"""ko.wikipedia 로스터 어댑터 — 정체 확인 변형·위임 union·429/503 백오프.

라이브 API 0(fake PageFetcher). 백오프 sleep은 no-op 주입(결정적).
"""

from __future__ import annotations

from dataclasses import dataclass, field

from adapters.ko_wikipedia import KoWikipediaRoster, Page, RateLimited, union_rosters
from pipeline.process.ports import RosterEntry, RosterResult


@dataclass
class FakePageFetcher:
    """고정 문서 fetch — 제목→위키텍스트. `rate_limit_until`로 429 재시도 재현."""

    pages: dict[str, str] = field(default_factory=dict)
    rate_limit_counts: dict[str, int] = field(default_factory=dict)  # 제목별 남은 429 횟수
    fetched: list[str] = field(default_factory=list)

    def fetch(self, title: str) -> Page:
        self.fetched.append(title)
        remaining = self.rate_limit_counts.get(title, 0)
        if remaining > 0:
            self.rate_limit_counts[title] = remaining - 1
            raise RateLimited(429)
        if title in self.pages:
            return Page(title=title, wikitext=self.pages[title], exists=True)
        return Page(title=title, wikitext="", exists=False)


def _no_sleep(_seconds: float) -> None:
    return None


def test_fetch_roster_resolves_and_parses_inline() -> None:
    fetcher = FakePageFetcher(pages={"진격의 거인": "== 등장인물 ==\n* [[에렌 예거]]\n"})
    adapter = KoWikipediaRoster(fetcher=fetcher, sleep=_no_sleep)
    result = adapter.fetch_roster(42, "진격의 거인")
    assert result.resolved is True
    assert [e.display_ko for e in result.entries] == ["에렌 예거"]


def test_fetch_roster_backs_off_on_rate_limit_then_succeeds() -> None:
    # 429 2회 후 성공 — 재시도 없으면 온보딩 런 사망(조용한 성공 금지).
    fetcher = FakePageFetcher(
        pages={"작품": "== 등장인물 ==\n* [[캐릭터]]\n"},
        rate_limit_counts={"작품": 2},
    )
    adapter = KoWikipediaRoster(fetcher=fetcher, max_retries=3, sleep=_no_sleep)
    result = adapter.fetch_roster(42, "작품")
    assert result.resolved is True
    assert [e.display_ko for e in result.entries] == ["캐릭터"]


def test_fetch_roster_graceful_when_rate_limit_exhausts() -> None:
    fetcher = FakePageFetcher(
        pages={"작품": "== 등장인물 ==\n* [[캐릭터]]\n"},
        rate_limit_counts={"작품": 9},
    )
    adapter = KoWikipediaRoster(fetcher=fetcher, max_retries=2, sleep=_no_sleep)
    result = adapter.fetch_roster(42, "작품")
    assert result.resolved is False  # 우아한 강등(음차 유지 폴백)


def test_fetch_roster_unions_delegation() -> None:
    fetcher = FakePageFetcher(
        pages={
            "스파이 패밀리": "== 등장인물 ==\n{{본문|스파이 패밀리의 등장인물}}\n; 로이드 포저\n",
            "스파이 패밀리의 등장인물": "== 포저 일가 ==\n; 아냐 포저\n; 요르 포저\n",
        }
    )
    adapter = KoWikipediaRoster(fetcher=fetcher, sleep=_no_sleep)
    result = adapter.fetch_roster(42, "스파이 패밀리")
    names = {e.display_ko for e in result.entries}
    assert names == {"로이드 포저", "아냐 포저", "요르 포저"}  # 인라인 ∪ 위임


def test_fetch_roster_unresolved_when_no_roster() -> None:
    # 로스터 부재 작품 → resolved=False(파서 결함 아님, 음차 유지 + 수기 사전).
    fetcher = FakePageFetcher(pages={"작품": "== 줄거리 ==\n줄거리만 있고 로스터 없음.\n"})
    adapter = KoWikipediaRoster(fetcher=fetcher, sleep=_no_sleep)
    result = adapter.fetch_roster(42, "작품")
    assert result.resolved is False


def test_fetch_roster_tries_title_variants_for_common_noun() -> None:
    # 일반명사 제목 → (만화)/(애니메이션) 변형 시도로 로스터 문서 채택.
    fetcher = FakePageFetcher(
        pages={
            "원피스": "옷을 뜻하는 일반명사 문서(로스터 없음).",
            "원피스 (만화)": "== 등장인물 ==\n[[분류:일본의 만화]]\n* [[루피]]\n",
        }
    )
    adapter = KoWikipediaRoster(fetcher=fetcher, sleep=_no_sleep)
    result = adapter.fetch_roster(42, "원피스")
    assert result.resolved is True
    assert result.source_title == "원피스 (만화)"
    assert [e.display_ko for e in result.entries] == ["루피"]


# ── union 병기 보유 우선(실 위키텍스트 골든) ────────────────────


def test_union_rosters_merges_readings_across_results() -> None:
    inline = RosterResult(entries=(RosterEntry(display_ko="나미"),), resolved=True)
    delegated = RosterResult(
        entries=(RosterEntry(display_ko="나미", original_readings=("Nami",)),), resolved=True
    )
    merged = union_rosters(inline, delegated)
    assert [e.display_ko for e in merged] == ["나미"]
    assert merged[0].original_readings == ("Nami",)

