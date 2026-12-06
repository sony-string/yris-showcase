"""Fandom 어댑터 — 회차 발견 2패턴·폴백 채택·시즌 pageprops·필러 재귀 순회.

케이스 1(인라인)·2(제목명명+redirect)·3(redirect)·4(pageprops season)·10(폴백 채택)·14(재귀 순회).
"""

from __future__ import annotations

from adapters.fandom import FandomAdapter
from pipeline.collect.types import DISCOVERY_INLINE, DISCOVERY_TITLE_REDIRECT

from tests.support.wiki_fixtures import (
    FakeTransport,
    build_fandom_aot,
    build_fandom_bocchi,
    build_fandom_jjk,
    build_fandom_onepiece,
    no_sleep,
)


def _p(title: str, number: int) -> dict[str, object]:
    return {"title": title, "raw_number": number, "season": 1, "is_redirect": False, "revision": "r1"}


def test_discover_jjk_finds_episodes_via_inline_pattern() -> None:
    """케이스 1 — 주술회전 인라인 패턴(Episode N 직접 명명)으로 회차 발견."""
    pages = build_fandom_jjk().discover_episodes()
    assert [p.raw_number for p in pages] == ["1", "2", "3", "4", "5", "6"]
    assert all(p.discovery == DISCOVERY_INLINE for p in pages)


def test_discover_aot_follows_redirect_title_named_pages() -> None:
    """케이스 2 — 진격 제목명명+redirect 패턴(redirect 따라가기)으로 회차 목록 확정."""
    pages = build_fandom_aot().discover_episodes()
    assert [p.raw_number for p in pages] == ["1", "2", "3", "4"]
    assert all(p.discovery == DISCOVERY_TITLE_REDIRECT for p in pages)


def test_discover_bocchi_follows_redirect_pattern() -> None:
    """케이스 3 — 봇치 redirect 패턴으로 회차 발견."""
    pages = build_fandom_bocchi().discover_episodes()
    assert [p.raw_number for p in pages] == ["1", "2", "3"]
    assert all(p.discovery == DISCOVERY_TITLE_REDIRECT for p in pages)


def test_discover_onepiece_sources_season_from_rendered_pageprops() -> None:
    """케이스 4 — 원피스 EP196·EP400·EP900의 시즌을 렌더된 pageprops로 정확 확보(위키텍스트 아님)."""
    by_ordinal = {int(p.raw_number): p.season for p in build_fandom_onepiece().discover_episodes()}
    assert by_ordinal[196] == 7
    assert by_ordinal[400] == 11
    assert by_ordinal[900] == 20


def test_discover_adopts_allpages_fallback_only_when_it_yields_more() -> None:
    """케이스 10 — Category:Episodes < allpages일 때만 폴백 채택(더 많을 때만)."""
    category = [_p("Episode 1", 1)]
    allpages = [_p("Episode 1", 1), _p("Episode 2", 2), _p("Episode 3", 3)]
    adapter = FandomAdapter(
        FakeTransport(responses={"episodes_category": {"pages": category}, "allpages": {"pages": allpages}}),
        backoff=no_sleep(),
    )
    pages = adapter.discover_episodes()
    assert [p.raw_number for p in pages] == ["1", "2", "3"]  # allpages 채택(더 많음)


def test_discover_keeps_category_when_fallback_not_larger() -> None:
    """케이스 10(반대 경계) — allpages가 더 많지 않으면 카테고리 유지(폴백 미채택)."""
    category = [_p("Episode 1", 1), _p("Episode 2", 2)]
    allpages = category[:1]  # 더 적음 → 카테고리 유지
    adapter = FandomAdapter(
        FakeTransport(responses={"episodes_category": {"pages": category}, "allpages": {"pages": allpages}}),
        backoff=no_sleep(),
    )
    assert [p.raw_number for p in adapter.discover_episodes()] == ["1", "2"]


def test_filler_category_recursive_traversal_includes_subtree_ordinals() -> None:
    """케이스 14 — 필러 카테고리 재귀 순회로 하위트리(626~628) 포함(평면 조회 누락 방지)."""
    found = build_fandom_onepiece().filler_category_ordinals()
    assert 626 in found  # 하위 카테고리(Caesar Retrieval Arc) — 평면 조회는 놓친다
    assert {626, 627, 628, 747, 748, 749, 750} <= found


def test_filler_category_flat_query_would_miss_subtree() -> None:
    """케이스 14(대조) — 하위 카테고리를 순회하지 않는 루트가 없으면 626 미포함(재귀 필요성 실증)."""
    # roots가 하위트리만 가리키지 않는 트리: 루트 직속 episodes만 훑는 평면 시맨틱을 재귀 부재로 재현.
    transport = FakeTransport(
        responses={
            "filler_category": {
                "roots": ["Filler Episodes"],
                "tree": {"Filler Episodes": {"episodes": [747, 748], "subcategories": []}},
            }
        }
    )
    found = FandomAdapter(transport, backoff=no_sleep()).filler_category_ordinals()
    assert 626 not in found  # 하위트리를 트리에서 끊으면 재귀도 못 찾음(평면 누락 등가)
    assert found == frozenset({747, 748})
