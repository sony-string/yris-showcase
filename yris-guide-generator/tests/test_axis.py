"""회차 축 3튜플 정규화 + 갭 감지 + 정수 편입·제외.

케이스 1(3튜플 확정)·7(정수 편입 & 제외 목록)·8(null-season 보간/폴백)·9(갭 차단형)..
"""

from __future__ import annotations

import pytest
from pipeline.collect import axis as axis_mod
from pipeline.collect.types import (
    EXCLUDE_DECIMAL,
    EXCLUDE_NO_NUMBER,
    EXCLUDE_SPECIAL,
    DiscoveredPage,
)


def _page(title: str, raw_number, season, revision: str = "r1") -> DiscoveredPage:
    return DiscoveredPage(title=title, raw_number=raw_number, season=season, revision=revision)


def test_normalize_confirms_three_tuple_season_in_season_ordinal() -> None:
    """케이스 1 — 각 회차에 (season, in_season_no, ordinal) 3튜플 확정. in_season은 시즌 내 순위."""
    pages = [
        _page("Episode 1", "1", 1),
        _page("Episode 2", "2", 1),
        _page("Episode 3", "3", 2),  # 시즌 2 시작 → in_season_no 1
    ]
    result = axis_mod.normalize_axis(pages)
    triples = {e.ordinal: (e.season, e.in_season_no) for e in result.entries}
    assert triples == {1: (1, 1), 2: (1, 2), 3: (2, 1)}
    assert not result.has_gap


def test_normalize_includes_only_integer_pages_and_records_exclusions() -> None:
    """케이스 7 — 정수 방영 번호만 축 편입, 무번호(총집편·SP)·소수(13.5)는 제외 + 제외 목록 기록."""
    pages = [
        _page("Episode 13", "13", 1),
        _page("Recap Special", None, 1),  # 무번호 총집편
        _page("Episode 13.5", "13.5", 1),  # 소수 삽입
        _page("Episode 14", "14", 1),
        _page("OVA", "SP", 1),  # 비정수(스페셜)
    ]
    result = axis_mod.normalize_axis(pages)
    assert [e.ordinal for e in result.entries] == [13, 14]  # 정수만 편입
    reasons = {ex.title: ex.reason for ex in result.excluded}
    assert reasons == {
        "Recap Special": EXCLUDE_NO_NUMBER,
        "Episode 13.5": EXCLUDE_DECIMAL,
        "OVA": EXCLUDE_NO_NUMBER,
    }


def test_normalize_excludes_suffixed_specials_without_an_ordinal_coordinate() -> None:
    """번호에 특별편 접미(「23β」·「25-OVA」)가 붙은 문서는 특별편 제외 — 통산 좌표는 싣지 않는다.

    좌표를 실으면 특별편 소급 정리(purge)가 정규 23화의 산출을 지운다(「23β」의 23은 정규 회차 번호다).
    """
    pages = [
        _page("Ep.23", "23", 1),
        _page("Ep.23β", "23β", 1),
        _page("Ep.24", "24", 1),
        _page("Ep.25-SP", "25-SP", 1),
    ]
    result = axis_mod.normalize_axis(pages)
    assert [e.ordinal for e in result.entries] == [23, 24]
    assert [(x.title, x.reason, x.raw_number, x.ordinal) for x in result.excluded] == [
        ("Ep.23β", EXCLUDE_SPECIAL, "23β", None),
        ("Ep.25-SP", EXCLUDE_SPECIAL, "25-SP", None),
    ]


def test_normalize_prime_marked_replacement_episodes_excluded_without_an_ordinal_coordinate() -> None:
    """에반게리온 위키: 극장판 「Episode 25'」·「Episode 26'」가 TV 25·26화를 대신하는 다른 판이다.

    번호 뒤 작은따옴표·프라임을 특별편 접미로 읽지 않으면 방영일이 1년 넘게 먼 두 문서가 한 번호를 다투고,
    작품 칸이 없는 위키라 작품 선택이 멈춰 축이 0행이 된다.
    """
    pages = [
        _page("Episode 24", "24", 1),
        _page("Episode 25", "25", 1),
        _page("Episode 25'", "25'", 1),
        _page("Episode 26", "26", 1),
        _page("Episode 26′", "26\u2032", 1),
    ]
    result = axis_mod.normalize_axis(pages)
    assert [e.ordinal for e in result.entries] == [24, 25, 26]
    assert [(x.title, x.reason, x.raw_number, x.ordinal) for x in result.excluded] == [
        ("Episode 25'", EXCLUDE_SPECIAL, "25'", None),
        ("Episode 26′", EXCLUDE_SPECIAL, "26\u2032", None),
    ]


@pytest.mark.parametrize(
    ("raw", "expected"),
    [("23β", True), ("25-OVA", True), ("24-SP", True), ("25'", True), ("26\u2032", True), (" 25' ", True),
     ("12a", False), ("1-2", False), ("13.5", False), ("01", False), ("5's", False), ("25'a", False),
     (None, False)],
    ids=["greek", "dash_ova", "dash_sp", "apostrophe", "prime", "apostrophe_padded", "latin_letter",
         "dash_digit", "decimal", "plain", "possessive", "apostrophe_then_letter", "none"],
)
def test_is_suffixed_special_greek_dash_letter_or_prime_suffix_is_special(raw, expected) -> None:
    assert axis_mod.is_suffixed_special(raw) is expected


def test_normalize_interpolates_missing_season_from_adjacent_monotonicity() -> None:
    """케이스 8 — 개별 회차 season 결측은 인접 단조성으로 보간(양쪽 known 동일 → 채움)."""
    pages = [
        _page("Episode 1", "1", 1),
        _page("Episode 2", "2", None),  # 결측 — 양쪽 시즌 1 → 보간 1
        _page("Episode 3", "3", 1),
    ]
    result = axis_mod.normalize_axis(pages)
    seasons = {e.ordinal: e.season for e in result.entries}
    assert seasons[2] == 1  # 인접 보간
    assert result.season_fallback_ordinals == ()  # 폴백 큐 비어 있음


def test_normalize_queues_uninterpolatable_season_to_onboarding_fallback() -> None:
    """케이스 8 — 보간 불가(시즌 known 전무 — 다중시즌 pageprops 부재)면 온보딩 설정 폴백 큐."""
    pages = [_page("Episode 1", "1", None), _page("Episode 2", "2", None)]
    result = axis_mod.normalize_axis(pages)
    assert result.season_fallback_ordinals == (1, 2)  # 폴백 큐
    seasons = {e.ordinal: e.season for e in result.entries}
    assert seasons == {1: None, 2: None}  # 시즌 미확정(ordinal은 확정 — 축 연속성 별개)


def test_normalize_queues_boundary_ambiguous_missing_season() -> None:
    """케이스 8 — 결측 시즌의 양쪽 known이 불일치(경계 모호)면 그 회차만 폴백 큐(시즌 None)."""
    pages = [_page("Episode 1", "1", 1), _page("Episode 2", "2", None), _page("Episode 3", "3", 2)]
    result = axis_mod.normalize_axis(pages)
    assert result.season_fallback_ordinals == (2,)  # prev=1 != next=2 → 경계 모호 폴백
    seasons = {e.ordinal: e.season for e in result.entries}
    assert seasons[2] is None  # 임의 채움 안 함(잘못된 시즌 배정 방지 — 살균 축 오염 차단)
    assert seasons[1] == 1 and seasons[3] == 2


def test_normalize_extends_trailing_missing_season_forward() -> None:
    """케이스 8 — 후미 결측(한쪽 known만)은 직전 시즌으로 단조 확장."""
    pages = [_page("Episode 1", "1", 2), _page("Episode 2", "2", 2), _page("Episode 3", "3", None)]
    result = axis_mod.normalize_axis(pages)
    assert {e.ordinal: e.season for e in result.entries}[3] == 2  # 직전 시즌 확장
    assert result.season_fallback_ordinals == ()


def test_normalize_extends_leading_missing_season_backward() -> None:
    """케이스 8 — 선두 결측(한쪽 known만)은 직후 시즌으로 단조 확장."""
    pages = [_page("Episode 1", "1", None), _page("Episode 2", "2", 3), _page("Episode 3", "3", 3)]
    result = axis_mod.normalize_axis(pages)
    assert {e.ordinal: e.season for e in result.entries}[1] == 3  # 직후 시즌 확장
    assert result.season_fallback_ordinals == ()


def test_normalize_flags_gap_when_ordinal_continuity_violated() -> None:
    """케이스 9 — 통산 축 연속성 위반(누락 ordinal)이면 갭 플래그(차단형 종료 조건 미달)."""
    pages = [_page("Episode 1", "1", 1), _page("Episode 2", "2", 1), _page("Episode 4", "4", 1)]
    result = axis_mod.normalize_axis(pages)
    assert result.gaps == (3,)  # 통산 3 누락
    assert result.has_gap


def test_normalize_reports_no_gap_for_contiguous_axis() -> None:
    """케이스 9(반대 경계) — 연속 통산 축은 갭 없음(종료 조건 충족)."""
    pages = [_page(f"Episode {n}", str(n), 1) for n in (1, 2, 3, 4)]
    result = axis_mod.normalize_axis(pages)
    assert result.gaps == ()
    assert not result.has_gap


def test_build_sanitize_axis_maps_season_in_season_to_ordinal() -> None:
    """살균 3튜플 환산 근거 — (season, in_season_no) → ordinal. 시즌 미확정 항은 제외(환산 불가)."""
    pages = [
        _page("Episode 1", "1", 1),
        _page("Episode 2", "2", 1),
        _page("Episode 30", "30", 3, revision="r2"),  # 단일 회차 시즌 3
    ]
    result = axis_mod.normalize_axis(pages)
    axis_map = axis_mod.build_sanitize_axis(result)
    assert axis_map[(1, 1)] == 1
    assert axis_map[(3, 1)] == 30  # 시즌 3 첫 회차 = 통산 30


def test_detect_gaps_ignores_single_or_empty_ordinal_sets() -> None:
    """갭 감지 경계 — 0/1개 ordinal은 갭 없음(범위 미정의)."""
    assert axis_mod.detect_gaps([]) == ()
    assert axis_mod.detect_gaps([5]) == ()
