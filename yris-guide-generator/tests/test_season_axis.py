"""시즌 로컬 번호 → 통산 회차 환산 규칙 + 회차별 소스 진입 엔트리 판정.

대상: `pipeline.subtitle.season_axis`(순수). 파일명만 보는 파서는 시즌 안에서 다시 센 번호를 통산으로
옮길 수 없다 — 옮길 축이 파일명에 없기 때문이다. 축을 쥔 자리에서 그 환산이 일어나되, 두 읽기가 모두
말이 되는 자리에서는 승자를 발명하지 않고 미확정으로 남긴다(오회차 결합은 아무도 모르는 채 지나간다).
"""

from __future__ import annotations

from pipeline.subtitle.ports import AxisPosition, MappingCandidate
from pipeline.subtitle.season_axis import (
    confirmed_ordinal,
    entry_for_episode,
    season_of,
    season_signal,
)


def _candidate(
    file: str = "Show - 05.ass",
    *,
    resolved: int | None = None,
    parser_ordinals: tuple[int, ...] = (),
    placement: tuple[int, ...] | None = None,
    entry_season: int | None = None,
    season_pair: tuple[int, int] | None = None,
    absolute_marked: bool = False,
    season_entry_count: int = 1,
    season_release_numbers: tuple[int, ...] = (),
) -> MappingCandidate:
    return MappingCandidate(
        source="subs",
        entry="s2",
        file=file,
        entry_url="https://subs.example/entry/s2",
        file_url=f"https://subs.example/file/s2/{file}",
        resolved_ordinal=resolved,
        parser_ordinals=parser_ordinals,
        placement_estimates=parser_ordinals if placement is None else placement,
        entry_season=entry_season,
        season_pair=season_pair,
        absolute_marked=absolute_marked,
        season_entry_count=season_entry_count,
        season_release_numbers=season_release_numbers,
    )


def _positions(*rows: tuple[int, int | None, int | None]) -> list[AxisPosition]:
    return [AxisPosition(ordinal=o, season=s, in_season_no=i) for o, s, i in rows]


# 2기가 통산 26~37화인 흔한 축(시즌내 1~12).
_TWO_SEASON_AXIS = _positions(
    *[(n, 1, n) for n in range(1, 26)],
    *[(n, 2, n - 25) for n in range(26, 38)],
)


def test_season_local_pair_is_converted_to_the_running_ordinal() -> None:
    """S02E05는 2기 5화다 — 축이 그 좌표를 통산 30화로 옮긴다(파서는 확정하지 못한 파일)."""
    cand = _candidate(
        "Show S02E05.ass", parser_ordinals=(5,), entry_season=2, season_pair=(2, 5)
    )
    assert confirmed_ordinal(cand, _TWO_SEASON_AXIS) == 30


def test_sequel_entry_release_number_is_read_inside_its_season() -> None:
    """시즌 폴더의 관례 번호는 그 시즌 안의 번호다(2기 - 01은 통산 26화)."""
    cand = _candidate("Show II - 01.ass", parser_ordinals=(1,), entry_season=2)
    assert confirmed_ordinal(cand, _TWO_SEASON_AXIS) == 26


def test_running_number_reading_wins_when_the_season_local_reading_is_impossible() -> None:
    """2기 폴더의 30번 파일 — 2기에 시즌내 30화가 없으니 통산 읽기만 남는다."""
    cand = _candidate("Show - 30.ass", resolved=30, parser_ordinals=(30,), entry_season=2)
    assert confirmed_ordinal(cand, _TWO_SEASON_AXIS) == 30


def test_running_number_reading_is_corrected_when_it_falls_outside_the_season() -> None:
    """파서가 통산 5화로 읽은 2기 폴더 파일 — 5화는 2기 회차가 아니므로 시즌 읽기가 이긴다.

    이 교정이 없으면 2기 5화 자막이 통산 5화에 붙는다(미래 내용이 초반 회차 근거가 되는 방향).
    """
    cand = _candidate("Show - 05.ass", resolved=5, parser_ordinals=(5,), entry_season=2)
    assert confirmed_ordinal(cand, _TWO_SEASON_AXIS) == 30


def test_a_number_that_neither_reading_explains_stays_unconfirmed() -> None:
    """2기 폴더의 50번 — 시즌내 50화도 없고 통산 50화도 2기가 아니다. 확정하지 않는다."""
    cand = _candidate("Show - 50.ass", resolved=50, parser_ordinals=(50,), entry_season=2)
    assert confirmed_ordinal(cand, _TWO_SEASON_AXIS) is None


def test_both_readings_surviving_leaves_the_file_unconfirmed() -> None:
    """시즌이 연속이 아니면 두 읽기가 다 성립한다 — 그 자리에서는 승자를 발명하지 않는다."""
    axis = _positions((5, 2, 1), (30, 2, 5))
    cand = _candidate("Show - 05.ass", resolved=5, parser_ordinals=(5,), entry_season=2)
    assert confirmed_ordinal(cand, axis) is None


def test_absolute_marking_beats_a_conflicting_release_season() -> None:
    """파일 세트 시즌 번호는 우리 축과 다른 축이다 — 어긋나면 환산 신호가 없고 절대 표기가 남는다.

    실측 형태: 엔트리 하나가 작품 전체를 담는데 파일명은 S02E001이고 절대 표기는 第131話다.
    """
    cand = _candidate(
        "ワンピース.S02E001.第131話.srt",
        resolved=131,
        parser_ordinals=(131,),
        entry_season=1,
        season_pair=(2, 1),
        absolute_marked=True,
    )
    axis = _positions(*[(n, 1, n) for n in range(1, 200)])
    assert confirmed_ordinal(cand, axis) == 131


def test_absolute_marking_and_season_conversion_that_disagree_go_to_the_queue() -> None:
    """같은 시즌 축에서 두 표기가 다른 회차를 가리키면 어느 쪽이 참인지 기계가 못 정한다."""
    cand = _candidate(
        "Show S02E05.第31話.ass",
        resolved=31,
        parser_ordinals=(31,),
        entry_season=2,
        season_pair=(2, 5),
        absolute_marked=True,
    )
    assert confirmed_ordinal(cand, _TWO_SEASON_AXIS) is None


def test_absolute_marking_and_season_conversion_that_agree_confirm() -> None:
    cand = _candidate(
        "Show S01E05.第5話.ass",
        resolved=5,
        parser_ordinals=(5,),
        entry_season=1,
        season_pair=(1, 5),
        absolute_marked=True,
    )
    assert confirmed_ordinal(cand, _TWO_SEASON_AXIS) == 5


def test_axis_without_season_coordinates_changes_nothing() -> None:
    """시즌 보간이 실패한 축(폴백 큐 회차)에서는 옮길 좌표가 없다 — 파서 판단 그대로."""
    axis = _positions((1, None, None), (2, None, None), (30, None, None))
    cand = _candidate("Show S02E05.ass", parser_ordinals=(5,), entry_season=2, season_pair=(2, 5))
    assert confirmed_ordinal(cand, axis) is None
    plain = _candidate("Show - 30.ass", resolved=30, parser_ordinals=(30,), entry_season=2)
    assert confirmed_ordinal(plain, axis) is None


def test_duplicate_season_coordinates_are_ambiguous() -> None:
    """같은 (시즌, 시즌내 번호)가 두 회차에 붙어 있으면 환산 대상이 하나로 좁혀지지 않는다."""
    axis = _positions((26, 2, 1), (27, 2, 1))
    cand = _candidate("Show S02E01.ass", parser_ordinals=(1,), entry_season=2, season_pair=(2, 1))
    assert confirmed_ordinal(cand, axis) is None


def test_files_that_claim_no_episode_are_not_resurrected_by_the_season_axis() -> None:
    """묶음 아카이브·범위·특별편은 파서가 이미 배제한 형태다 — 환산이 되살리지 않는다."""
    cand = _candidate(
        "Show Season 2 01-12.zip", parser_ordinals=(1, 12), placement=(), entry_season=2
    )
    assert confirmed_ordinal(cand, _TWO_SEASON_AXIS) is None


def test_entry_season_is_required_for_conversion() -> None:
    """파일명 시즌 단독으로는 축을 뒤지지 않는다 — 파일 세트가 매긴 번호라 우리 축과 같지 않다."""
    cand = _candidate("Show S02E05.ass", parser_ordinals=(5,), season_pair=(2, 5))
    assert season_signal(cand) is None
    assert confirmed_ordinal(cand, _TWO_SEASON_AXIS) is None


def test_season_signal_rejects_a_release_season_that_contradicts_the_entry() -> None:
    cand = _candidate("Show S03E05.ass", parser_ordinals=(5,), entry_season=2, season_pair=(3, 5))
    assert season_signal(cand) is None


def test_season_signal_needs_a_single_release_number() -> None:
    """번호 후보가 여럿이면 시즌내 번호가 하나로 좁혀지지 않는다."""
    cand = _candidate("Show - 05 (v2 12).ass", parser_ordinals=(5, 12), entry_season=2)
    assert season_signal(cand) is None


# ── 파트 분할 시즌(한 시즌에 엔트리 둘) ─────────────────────────────
# 진격의 거인 3기는 Part 1(12화)·Part 2(10화)가 각각 별개 등록 항목이라 subs 폴더도 둘이다. 축은
# 시즌 3 하나로 22화를 센다(통산 38~59) — 파트 경계는 축 어디에도 없다.
_SPLIT_SEASON_AXIS = _positions(
    *[(n, 1, n) for n in range(1, 26)],
    *[(n, 2, n - 25) for n in range(26, 38)],
    *[(n, 3, n - 37) for n in range(38, 60)],
)


def test_a_bare_number_from_a_split_season_folder_is_not_read_as_season_local() -> None:
    """Part 2 폴더의 01은 시즌 13화지 시즌 1화가 아니다 — 파트 길이를 모르니 옮기지 않고 큐로 보낸다.

    이 규칙이 없으면 Part 2 첫 화 자막이 3기 1화(통산 38)에 붙는다(미래 내용이 앞 회차 근거가 되는
    방향). 엔트리가 하나뿐인 시즌에서는 종전대로 시즌 로컬로 읽는다.
    """
    part_two = _candidate(
        "Show - 01.ass", resolved=1, parser_ordinals=(1,), entry_season=3, season_entry_count=2
    )
    assert confirmed_ordinal(part_two, _SPLIT_SEASON_AXIS) is None

    sole_entry = _candidate("Show - 01.ass", resolved=1, parser_ordinals=(1,), entry_season=3)
    assert confirmed_ordinal(sole_entry, _SPLIT_SEASON_AXIS) == 38


def test_a_sequel_marked_part_file_goes_to_the_queue_too() -> None:
    """속편 표식으로 파서가 확정을 거둔 파일도 같다 — 시즌 로컬 환산이 그 번호를 되살리지 않는다."""
    cand = _candidate(
        "Show III - 01.ass", parser_ordinals=(1,), entry_season=3, season_entry_count=2
    )
    assert confirmed_ordinal(cand, _SPLIT_SEASON_AXIS) is None


def test_a_running_number_in_a_split_season_still_confirms_when_no_season_local_reading_exists() -> None:
    """Part 2 폴더의 50번 — 시즌내 50화가 없으니 파트 로컬 읽기도 없고 통산 읽기만 남는다."""
    cand = _candidate(
        "Show - 50.ass", resolved=50, parser_ordinals=(50,), entry_season=3, season_entry_count=2
    )
    assert confirmed_ordinal(cand, _SPLIT_SEASON_AXIS) == 50


def test_a_season_pair_in_a_split_season_still_converts() -> None:
    """S03E13은 시즌 안에서 이어 센 번호다 — 파트 폴더에서 왔어도 축 좌표가 그대로 답이다."""
    cand = _candidate(
        "Show S03E13.ass",
        parser_ordinals=(13,),
        entry_season=3,
        season_pair=(3, 13),
        season_entry_count=2,
    )
    assert confirmed_ordinal(cand, _SPLIT_SEASON_AXIS) == 50


def test_absolute_marking_in_a_split_season_keeps_its_verdict() -> None:
    """절대 통산 표기는 파트와 무관하게 작품 전체의 축이다."""
    cand = _candidate(
        "Show S03E13.第50話.ass",
        resolved=50,
        parser_ordinals=(50,),
        entry_season=3,
        season_pair=(3, 13),
        absolute_marked=True,
        season_entry_count=2,
    )
    assert confirmed_ordinal(cand, _SPLIT_SEASON_AXIS) == 50


# ── 시즌 표기 뒤의 통산 번호 ──────────────────
def test_a_season_marked_running_number_confirms_when_it_cannot_be_season_local() -> None:
    """S03E38은 3기 38번째 화가 아니라 통산 38화다 — 3기는 22화뿐이라 시즌 로컬 읽기가 없다.

    실측 형태: 3기 폴더 `S03E38`~`S03E49`, Part 2 폴더는 시즌을 4로 세어
    `S04E50`~`S04E59`. 파일 세트 시즌이 우리 축과 달라도 번호가 시즌 길이를 넘는다는 사실은 같다.
    """
    same_season = _candidate(
        "Show.S03E38.ja[cc].srt",
        parser_ordinals=(38,),
        entry_season=3,
        season_pair=(3, 38),
        season_entry_count=2,
    )
    assert confirmed_ordinal(same_season, _SPLIT_SEASON_AXIS) == 38

    release_season_differs = _candidate(
        "Show.S04E50.ja[cc].srt",
        parser_ordinals=(50,),
        entry_season=3,
        season_pair=(4, 50),
        season_entry_count=2,
    )
    assert confirmed_ordinal(release_season_differs, _SPLIT_SEASON_AXIS) == 50


def test_a_season_marked_number_inside_the_season_length_is_not_read_as_running() -> None:
    """시즌 길이 이하의 번호는 시즌 로컬일 수 있다 — 통산 읽기로 살리지 않는다.

    파일 세트 시즌이 어긋난 `S03E05`(2기 폴더)는 종전대로 미확정이고, 폴더 하나가 전편을 담는 작품의
    `S02E001`도 1화로 붙지 않는다.
    """
    mismatched = _candidate("Show S03E05.ass", parser_ordinals=(5,), entry_season=2, season_pair=(3, 5))
    assert confirmed_ordinal(mismatched, _TWO_SEASON_AXIS) is None

    whole_show_entry = _candidate(
        "ワンピース.S02E001.srt", parser_ordinals=(1,), entry_season=1, season_pair=(2, 1)
    )
    assert confirmed_ordinal(whole_show_entry, _ONE_PIECE_AXIS) is None


def test_a_season_marked_running_number_outside_the_entry_season_stays_unconfirmed() -> None:
    """번호가 시즌 길이를 넘어도 그 시즌의 통산 범위 밖이면 이 폴더의 회차일 수 없다."""
    cand = _candidate("Show S02E13.ass", parser_ordinals=(13,), entry_season=2, season_pair=(2, 13))
    assert confirmed_ordinal(cand, _TWO_SEASON_AXIS) is None  # 2기 통산은 26~37

    far = _candidate(
        "ワンピース.S22E1100.srt", parser_ordinals=(1100,), entry_season=1, season_pair=(22, 1100)
    )
    assert confirmed_ordinal(far, _ONE_PIECE_AXIS) is None


# ── 0화부터 세는 파일 세트(무직전생 2기 S02E00~E24) ─────────────
# 2기 = 통산 23~47(25화, 0화 「수호술사 피츠」가 시즌내 1번).
_ZERO_BASED_NUMBERS = tuple(range(0, 25))


def test_a_zero_based_release_season_is_shifted_by_one() -> None:
    """S02E01은 2기 두 번째 회차(통산 24)다 — 0화가 정규 회차라 파일 세트 번호 = 순위 − 1.

    이 보정이 없으면 시즌 전체가 한 칸 앞 회차에 붙는다(실측: S02E13 「꿈의 마이홈」이 통산 35에).
    파트 2 폴더의 파일도 시즌 단위 판정을 따라 같은 보정을 받는다.
    """
    axis = _positions(*[(n, 1, n) for n in range(1, 23)], *[(n, 2, n - 22) for n in range(23, 48)])
    first = _candidate(
        "無職転生.S02E00.守護術師フィッツ.srt",
        parser_ordinals=(0,),
        placement=(0,),
        entry_season=2,
        season_pair=(2, 0),
        season_release_numbers=_ZERO_BASED_NUMBERS,
    )
    assert confirmed_ordinal(first, axis) == 23
    second = _candidate(
        "無職転生.S02E01.失意の魔術師.srt",
        parser_ordinals=(1,),
        entry_season=2,
        season_pair=(2, 1),
        season_release_numbers=_ZERO_BASED_NUMBERS,
    )
    assert confirmed_ordinal(second, axis) == 24
    part_two = _candidate(
        "Mushoku Tensei S02E13 retimed.srt",
        parser_ordinals=(13,),
        entry_season=2,
        season_pair=(2, 13),
        season_entry_count=2,
        season_release_numbers=_ZERO_BASED_NUMBERS,
    )
    assert confirmed_ordinal(part_two, axis) == 36


def test_an_episode_zero_special_next_to_one_based_numbering_does_not_shift() -> None:
    """1부터 센 세트에 특별편 E00이 섞이면 최댓값이 시즌 회차 수와 같다 — 보정하지 않는다."""
    cand = _candidate(
        "Show S02E01.ass",
        parser_ordinals=(1,),
        entry_season=2,
        season_pair=(2, 1),
        season_release_numbers=tuple(range(0, 13)),  # 0 + 1..12, 2기는 12화
    )
    assert confirmed_ordinal(cand, _TWO_SEASON_AXIS) == 26


def test_an_incomplete_zero_based_set_is_left_as_before() -> None:
    """0화는 있는데 세트가 덜 올라와 최댓값이 작으면 판단하지 않는다(종전과 같은 결과)."""
    cand = _candidate(
        "Show S02E01.ass",
        parser_ordinals=(1,),
        entry_season=2,
        season_pair=(2, 1),
        season_release_numbers=(0, 1, 2, 3),
    )
    assert confirmed_ordinal(cand, _TWO_SEASON_AXIS) == 26


def test_season_of_reads_the_axis_row() -> None:
    assert season_of(_TWO_SEASON_AXIS, 30) == 2
    assert season_of(_TWO_SEASON_AXIS, 3) == 1
    assert season_of(_TWO_SEASON_AXIS, 999) is None


def test_entry_for_episode_picks_the_season_folder() -> None:
    entries = [("s1", 1), ("s2", 2)]
    assert entry_for_episode(entries, 2) == "s2"


def test_entry_for_episode_uses_the_sole_entry_regardless_of_season() -> None:
    """전 시즌을 한 폴더에 담는 작품 — 회차의 시즌과 무관하게 열 곳은 하나다."""
    assert entry_for_episode([("all", 1)], 7) == "all"


def test_entry_for_episode_declines_when_the_season_folder_is_not_determined() -> None:
    """엉뚱한 시즌 폴더로 보내는 링크는 없는 것만 못하다 — 고르지 않는다."""
    entries = [("s1", 1), ("s2", 2)]
    assert entry_for_episode(entries, 3) == ""
    assert entry_for_episode(entries, None) == ""
    assert entry_for_episode([("a", 2), ("b", 2)], 2) == ""
