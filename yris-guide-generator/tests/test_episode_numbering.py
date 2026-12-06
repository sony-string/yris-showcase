"""위키 회차 번호 축 판별 — 시즌별 번호를 통산으로 환산한다.

대상: `adapters.episode_numbering`. 위키마다 번호를 매기는 축이 다르다 — 원피스 팬덤은 작품 전체를
1부터 세지만 진격의 거인·스파이 패밀리 팬덤은 시즌마다 1부터 다시 센다. 우리 축은 통산 하나뿐이라
후자를 그대로 쓰면 서로 다른 시즌의 같은 번호가 한 좌표를 다투고 하나만 살아남는다.

실측(진격의 거인 1기 발주)이 그 상태였다: 축 36행이 통산 1~35와 57에 흩어졌고 통산 1이 2기 1화였다.
"""

from __future__ import annotations

import pytest
from adapters.episode_numbering import (
    numbers_restart_each_season,
    resolve_absolute_numbers,
    season_offsets,
    titles_carry_the_axis,
)


def page(title: str, *, title_no: str | None = None, in_season: str | None = None, season=None):
    return {
        "title": title,
        "raw_number": title_no,
        "raw_in_season_number": in_season,
        "season": season,
    }


# 원피스형 — 제목이 곧 통산("Episode 1"), 번호가 작품 안에서 유일하다.
_CUMULATIVE = [
    page("Episode 1", title_no="1", in_season="1", season=1),
    page("Episode 2", title_no="2", in_season="2", season=1),
    page("Episode 62", title_no="62", in_season="62", season=2),
]

# 진격의 거인형 — 제목엔 번호가 없고 인포박스가 시즌 안에서 다시 센다.
_PER_SEASON = [
    page("Beast Titan (Episode)", in_season="1", season=2),
    page("I'm Home (Episode)", in_season="2", season=2),
    page("To You, 2000 Years From Now (Episode)", in_season="1", season=1),
    page("A Dim Light Amid Despair (Episode)", in_season="3", season=1),
]


def test_cumulative_wiki_is_not_detected_as_per_season() -> None:
    """번호가 작품 안에서 유일하면 통산 축이다 — 판별 근거가 없으면 바꾸지 않는다."""
    assert numbers_restart_each_season(_CUMULATIVE) is False


def test_a_number_appearing_in_two_seasons_marks_a_per_season_wiki() -> None:
    """같은 번호가 둘 이상의 시즌에 나타나는 건 통산 축에서 성립할 수 없다."""
    assert numbers_restart_each_season(_PER_SEASON) is True


@pytest.mark.parametrize(
    ("entries", "reason"),
    [
        pytest.param([page("A", in_season="1", season=1)], "single-season", id="one-season-only"),
        pytest.param([page("A", in_season="1"), page("B", in_season="1")], "no-season", id="season-missing"),
        pytest.param([], "empty", id="no-pages"),
    ],
)
def test_detection_needs_evidence_and_defaults_to_cumulative(entries, reason: str) -> None:
    """근거가 없으면 거짓이다 — 실패 방향을 「바꾸지 않음」으로 둔다."""
    assert numbers_restart_each_season(entries) is False


def test_cumulative_wiki_keeps_its_numbers_untouched() -> None:
    resolved = resolve_absolute_numbers(_CUMULATIVE)
    assert [r["raw_number"] for r in resolved] == ["1", "2", "62"]


def test_a_cumulative_wiki_falls_back_to_the_infobox_number_when_the_title_has_none() -> None:
    """제목에 번호가 없어도 통산 축이면 인포박스 번호가 그대로 통산이다(종전 거동)."""
    entries = [page("Prologue", in_season="1", season=1), page("Next", in_season="2", season=1)]
    assert [r["raw_number"] for r in resolve_absolute_numbers(entries)] == ["1", "2"]


def test_season_offsets_accumulate_observed_season_lengths() -> None:
    """시즌 길이는 그 시즌에서 관측된 최대 번호다 — 위키가 정본이라 외부 원천을 두지 않는다."""
    assert season_offsets(_PER_SEASON) == {1: 0, 2: 3}


# 무직전생형 — 시즌마다 다시 세는데 2기는 0화부터 센다(2기 0화 「Guardian Fitz」가 2기 첫 회차).
_ZERO_START_SECOND_SEASON = [
    page("Jobless Reincarnation", in_season="1", season=1),
    page("Wake Up, and One Step Forward", in_season="23", season=1),
    page("Guardian Fitz", in_season="0", season=2),
    page("The Mage Who Lost Her Power", in_season="1", season=2),
    page("Second Season Finale", in_season="12", season=2),
    page("Third Season Opener", in_season="1", season=3),
]


def test_season_offsets_zero_start_later_season_shifts_one_more() -> None:
    """0화부터 세는 2기는 0화가 첫 회차라 한 칸 더 밀리고, 길이도 하나 늘어 3기까지 밀린다."""
    assert season_offsets(_ZERO_START_SECOND_SEASON) == {1: 0, 2: 24, 3: 36}


def test_resolve_absolute_numbers_zero_start_second_season_does_not_collide_with_first_season_end() -> None:
    """무직전생 실측 — 2기 0화가 통산 23(1기 마지막 화)에 떨어져 두 문서가 한 번호를 다투던 결함.

    작품 칸이 없는 위키라 작품 선택이 고를 근거 없이 멈춰 축이 0행이 됐다. 2기 0화는 통산 24다.
    """
    resolved = {r["title"]: r["raw_number"] for r in resolve_absolute_numbers(_ZERO_START_SECOND_SEASON)}
    assert resolved == {
        "Jobless Reincarnation": "1",
        "Wake Up, and One Step Forward": "23",
        "Guardian Fitz": "24",
        "The Mage Who Lost Her Power": "25",
        "Second Season Finale": "36",
        "Third Season Opener": "37",
    }


def test_season_offsets_zero_start_first_season_keeps_zero_offset() -> None:
    """첫 시즌의 0화는 밀지 않는다 — 통산 0이 되어 축이 특별편으로 빼고, 다른 회차와 다투지 않는다."""
    entries = [
        page("Prologue", in_season="0", season=1),
        page("First", in_season="1", season=1),
        page("Second", in_season="2", season=1),
        page("Next First", in_season="1", season=2),
        page("Next Second", in_season="2", season=2),
    ]
    assert season_offsets(entries) == {1: 0, 2: 2}
    resolved = {r["title"]: r["raw_number"] for r in resolve_absolute_numbers(entries)}
    assert resolved == {"Prologue": "0", "First": "1", "Second": "2", "Next First": "3", "Next Second": "4"}


def test_per_season_numbers_become_absolute_by_season_offset() -> None:
    """이 스위트의 핵심 — 시즌 내 번호에 앞선 시즌 길이를 더해 통산으로 옮긴다."""
    resolved = {r["title"]: r["raw_number"] for r in resolve_absolute_numbers(_PER_SEASON)}
    assert resolved["To You, 2000 Years From Now (Episode)"] == "1"  # 1기 1화
    assert resolved["A Dim Light Amid Despair (Episode)"] == "3"  # 1기 3화
    assert resolved["Beast Titan (Episode)"] == "4"  # 2기 1화 = 1기 길이(3) + 1
    assert resolved["I'm Home (Episode)"] == "5"


def test_a_title_embedded_absolute_is_discarded_on_a_per_season_wiki() -> None:
    """한 작품 안에서 두 좌표계를 섞지 않는다.

    진격의 거인 위키에는 제목에 통산이 박힌 페이지가 딱 하나 있다(「That Day (Episode 57)」).
    그 번호를 그대로 쓰면 그 페이지만 다른 좌표계로 튀어, 실측에서 축 상한을 57로 끌어올려
    36~56 스물한 개를 갭으로 만들었다. 시즌별 위키에서는 인포박스 번호만 축으로 쓴다.
    """
    entries = [*_PER_SEASON, page("That Day (Episode 57)", title_no="57", in_season="1", season=3)]
    resolved = {r["title"]: r["raw_number"] for r in resolve_absolute_numbers(entries)}
    assert resolved["That Day (Episode 57)"] == "6"  # 1기 3 + 2기 2 + 그 시즌 1화


def test_a_page_without_a_season_gets_no_number_rather_than_a_guessed_slot() -> None:
    """놓을 자리를 모르면 비운다 — 추정 배치는 그 오배치가 스포일러 경계까지 밀고 간다.

    번호가 비면 상류(축 정규화)가 무번호로 제외하고 제외 목록에 사유를 남긴다.
    """
    entries = [*_PER_SEASON, page("Orphan (Episode)", in_season="9")]
    resolved = {r["title"]: r["raw_number"] for r in resolve_absolute_numbers(entries)}
    assert resolved["Orphan (Episode)"] is None


def test_resolution_does_not_mutate_the_input_entries() -> None:
    entries = [dict(e) for e in _PER_SEASON]
    before = [dict(e) for e in entries]
    resolve_absolute_numbers(entries)
    assert entries == before


# ── 축 선택 — 제목이 축인 위키 vs 인포박스가 축인 위키 ────────────────
# 스파이 패밀리형 — 제목이 통산("Episode 13" = 13화)이고 인포박스는 시즌 안에서 다시 센다.
_TITLED_BUT_PER_SEASON_BOX = [
    page("Episode 1", title_no="1", in_season="1", season=1),
    page("Episode 12", title_no="12", in_season="12", season=1),
    page("Episode 13", title_no="13", in_season="1", season=2),
    page("Episode 14", title_no="14", in_season="2", season=2),
]


def test_a_wiki_that_names_pages_by_number_uses_the_title_axis() -> None:
    assert titles_carry_the_axis(_TITLED_BUT_PER_SEASON_BOX) is True
    assert titles_carry_the_axis(_PER_SEASON) is False  # 진격 — 제목에 번호가 없다


def test_the_title_axis_wins_even_when_the_infobox_restarts_each_season() -> None:
    """이 스위트의 두 번째 핵심 — 뒤집으면 "Episode 1"과 "Episode 13"이 통산 1을 다툰다(실측).

    스파이 패밀리 위키는 제목이 통산인데 인포박스는 시즌 내 번호를 싣는다. 인포박스를 축으로 삼으면
    시즌 2의 1화가 통산 1이 되어 시즌 1의 1화와 같은 좌표를 놓고 싸우고, 하나가 축에서 밀려난다.
    """
    assert numbers_restart_each_season(_TITLED_BUT_PER_SEASON_BOX) is True  # 인포박스는 시즌별이 맞다
    resolved = {r["title"]: r["raw_number"] for r in resolve_absolute_numbers(_TITLED_BUT_PER_SEASON_BOX)}
    assert resolved == {
        "Episode 1": "1",
        "Episode 12": "12",
        "Episode 13": "13",  # 인포박스(시즌2 1화)가 아니라 제목이 이긴다
        "Episode 14": "14",
    }


def test_a_titled_wiki_does_not_borrow_the_infobox_when_axes_would_mix() -> None:
    """제목이 축인 위키에서 제목 번호가 없는 페이지는, 인포박스가 시즌별이면 비운다(섞지 않는다)."""
    entries = [*_TITLED_BUT_PER_SEASON_BOX, page("OVA (Episode)", in_season="1", season=3)]
    resolved = {r["title"]: r["raw_number"] for r in resolve_absolute_numbers(entries)}
    assert resolved["OVA (Episode)"] is None


def test_a_single_season_wiki_without_season_values_keeps_the_infobox_numbers() -> None:
    """시즌 축이 아예 없는 단일 시즌 위키 — 인포박스 번호가 그대로 통산이다.

    실측(봇치 더 락 13페이지): 제목 번호 0건·인포박스 번호 12건이고 시즌 값이 한 장도 없다. 시즌별
    판별의 근거가 없으니 환산하지 않고 그대로 둔다 — 근거 없는 환산이 오히려 축을 흔든다.
    """
    entries = [
        page("Lonely Rolling Bocchi", in_season="1"),
        page("See You Tomorrow", in_season="2"),
        page("Morning Light Falls on You", in_season="12"),
    ]
    resolved = {r["title"]: r["raw_number"] for r in resolve_absolute_numbers(entries)}
    assert resolved == {
        "Lonely Rolling Bocchi": "1",
        "See You Tomorrow": "2",
        "Morning Light Falls on You": "12",
    }


def test_a_titled_wiki_still_borrows_the_infobox_when_both_axes_are_cumulative() -> None:
    """두 축이 같은 좌표계면 폴백이 안전하다 — 원피스처럼 제목 결손 페이지를 살린다."""
    entries = [
        page("Episode 1", title_no="1", in_season="1", season=1),
        page("Episode 2", title_no="2", in_season="2", season=1),
        page("Untitled Special", in_season="3", season=1),
    ]
    resolved = {r["title"]: r["raw_number"] for r in resolve_absolute_numbers(entries)}
    assert resolved["Untitled Special"] == "3"
