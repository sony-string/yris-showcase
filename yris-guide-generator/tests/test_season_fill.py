"""시즌 채움 — 시즌 없는 위키의 축에 AniList 시즌별 회차 수로 시즌을 채우는 규칙(순수 판정).

조건이 하나라도 어긋나면 채우지 않는다: 회차 수 결손·합 불일치·축 빈틈·방영일 어긋남·자막 파일명 시즌 표기
어긋남은 멈춘다. 등록 시즌이 1기 하나뿐이면 같은 확인을 지날 때 축 전체를 1기로 채우고, 어긋나면 멈추지
않고 건너뛴다(종전 거동). 데이터는 전부 합성(실 소스 0).
"""

from __future__ import annotations

from dataclasses import replace
from datetime import date, timedelta

import pytest
from adapters.anilist import AniListSeasonMedia
from adapters.base import Provenance
from pipeline.collect import season_fill as sf
from pipeline.collect.types import (
    SEASON_SOURCE_ANILIST,
    SEASON_SOURCE_FANDOM,
    AxisEntry,
    AxisResult,
)
from pipeline.subtitle.ports import MappingCandidate

S1_START = date(2024, 4, 13)
S2_START = date(2025, 7, 19)


def _entry(ordinal: int, air: date | None) -> AxisEntry:
    return AxisEntry(
        ordinal=ordinal,
        season=None,
        in_season_no=None,
        title=f"Episode {ordinal}",
        provenance=Provenance(source="fandom", revision=f"r{ordinal}"),
        air_date=air.isoformat() if air is not None else None,
    )


def _weekly_axis(lengths: tuple[int, ...], starts: tuple[date, ...]) -> list[AxisEntry]:
    """시즌마다 시작일부터 주 1회 방영하는 시즌 없는 축(통산 1부터 연속)."""
    entries: list[AxisEntry] = []
    ordinal = 1
    for length, start in zip(lengths, starts, strict=True):
        for week in range(length):
            entries.append(_entry(ordinal, start + timedelta(days=7 * week)))
            ordinal += 1
    return entries


def _media(season: int, media_id: int, episodes: int | None, start: date | None) -> AniListSeasonMedia:
    return AniListSeasonMedia(
        season=season,
        media_id=media_id,
        episodes=episodes,
        start_date=start.isoformat() if start is not None else None,
    )


def _two_seasons() -> tuple[list[AxisEntry], list[AniListSeasonMedia]]:
    entries = _weekly_axis((12, 11), (S1_START, S2_START))
    media = [_media(1, 101, 12, S1_START), _media(2, 202, 11, S2_START)]
    return entries, media


def _cand(
    file: str,
    *,
    season: int | None,
    pair: tuple[int, int] | None = None,
    absolute: int | None = None,
    estimates: tuple[int, ...] = (1,),
    release_numbers: tuple[int, ...] = (),
) -> MappingCandidate:
    return MappingCandidate(
        source="subs",
        entry=f"entry-s{season}",
        file=file,
        entry_url="https://subs.test/entry/1",
        file_url=f"https://subs.test/{file}",
        resolved_ordinal=absolute,
        placement_estimates=estimates,
        absolute_marked=absolute is not None,
        entry_season=season,
        season_pair=pair,
        season_release_numbers=release_numbers,
    )


# ── 조건 ① ──────────────────────────────────────────────────────────
def test_fandom_gave_no_season_true_only_when_every_entry_lacks_a_season() -> None:
    entries, _ = _two_seasons()
    assert sf.fandom_gave_no_season(entries) is True
    seeded = [replace(entries[0], season=1), *entries[1:]]
    assert sf.fandom_gave_no_season(seeded) is False  # 하나라도 있으면 Fandom이 정본
    assert sf.fandom_gave_no_season([]) is False  # 빈 축은 채울 대상이 아니다


# ── 적용 ────────────────────────────────────────────────────────────
def test_plan_fill_two_seasons_cuts_the_axis_by_anilist_counts() -> None:
    entries, media = _two_seasons()

    fill = sf.plan_fill(entries, media)

    assert fill.status == sf.FILL_APPLIED
    assert fill.season_lengths == {1: 12, 2: 11}
    assert fill.assignment[1] == (1, 1)
    assert fill.assignment[12] == (1, 12)
    assert fill.assignment[13] == (2, 1)  # 2기 1화 = 통산 13
    assert fill.assignment[23] == (2, 11)


def test_plan_fill_split_cour_entries_in_one_season_sum_into_that_season() -> None:
    """한 시즌에 AniList 항목 여럿(파트 분할) — 회차 수를 더해 한 시즌으로, 시즌내 번호는 이어 센다."""
    part2_start = S1_START + timedelta(days=7 * 12)
    entries = _weekly_axis((12, 12, 10), (S1_START, part2_start, S2_START))
    media = [
        _media(1, 101, 12, S1_START),
        _media(1, 102, 12, part2_start),
        _media(2, 202, 10, S2_START),
    ]

    fill = sf.plan_fill(entries, media)

    assert fill.status == sf.FILL_APPLIED
    assert fill.season_lengths == {1: 24, 2: 10}
    assert fill.assignment[13] == (1, 13)  # 파트 2 첫 화는 시즌 1의 13화
    assert fill.assignment[25] == (2, 1)


def test_plan_fill_one_day_timezone_drift_is_within_tolerance() -> None:
    """위키 방영일이 AniList보다 하루 이른 표기(해외 날짜) — 시차 몫이라 통과한다."""
    entries = _weekly_axis((12, 13), (date(2024, 1, 6), date(2025, 1, 4)))
    media = [_media(1, 1, 12, date(2024, 1, 7)), _media(2, 2, 13, date(2025, 1, 5))]

    assert sf.plan_fill(entries, media).status == sf.FILL_APPLIED


def test_apply_fill_stamps_anilist_source_and_clears_the_fallback_queue() -> None:
    entries, media = _two_seasons()
    result = AxisResult(
        entries=tuple(entries),
        season_fallback_ordinals=tuple(e.ordinal for e in entries),
    )

    filled = sf.apply_fill(result, sf.plan_fill(entries, media))

    assert [(e.season, e.in_season_no) for e in filled.entries][11:13] == [(1, 12), (2, 1)]
    assert {e.season_source for e in filled.entries} == {SEASON_SOURCE_ANILIST}
    assert filled.season_fallback_ordinals == ()
    assert filled.ordinals_by_season[2] == tuple(range(13, 24))
    # 축 권위(통산 번호·제목·리비전)는 그대로 Fandom 산출이다.
    assert [e.ordinal for e in filled.entries] == [e.ordinal for e in entries]
    assert filled.entries[0].provenance.source == "fandom"


# ── 단일 시즌 ─────────────────────────────────────────────────────────
def test_plan_fill_single_first_season_marks_every_episode_season_one() -> None:
    """등록 시즌이 1기 하나 — 회차 수가 축 길이와 같고 첫 화 방영일이 맞으면 축 전체가 1기다."""
    entries = _weekly_axis((12,), (S1_START,))

    fill = sf.plan_fill(entries, [_media(1, 101, 12, S1_START)])

    assert fill.status == sf.FILL_APPLIED
    assert fill.season_lengths == {1: 12}
    assert fill.assignment == {n: (1, n) for n in range(1, 13)}


def test_plan_fill_single_season_sums_split_cour_entries() -> None:
    """1기가 파트 둘(항목 둘)이어도 한 시즌이다 — 합이 축 길이와 같으면 이어 센다."""
    part2_start = S1_START + timedelta(days=7 * 12)
    entries = _weekly_axis((12, 12), (S1_START, part2_start))

    fill = sf.plan_fill(entries, [_media(1, 101, 12, S1_START), _media(1, 102, 12, part2_start)])

    assert fill.status == sf.FILL_APPLIED
    assert fill.assignment[13] == (1, 13)


@pytest.mark.parametrize(
    ("entries", "media", "reason"),
    [
        # 위키에는 2기까지 있는데 1기만 등록 — 축 전체를 1기로 부르면 2기 회차가 1기 13화가 된다.
        (
            _weekly_axis((12, 11), (S1_START, S2_START)),
            [_media(1, 101, 12, S1_START)],
            sf.REASON_COUNT_MISMATCH,
        ),
        (_weekly_axis((12,), (S1_START,)), [_media(1, 101, None, S1_START)], sf.REASON_EPISODES_UNKNOWN),
        (_weekly_axis((12,), (S2_START,)), [_media(1, 101, 12, S1_START)], sf.REASON_AIR_DATE_MISMATCH),
        (_weekly_axis((12,), (S1_START,)), [_media(1, 101, 12, None)], sf.REASON_START_UNKNOWN),
        ([_entry(n, None) for n in range(1, 13)], [_media(1, 101, 12, S1_START)], sf.REASON_AIR_DATE_UNKNOWN),
        (
            [_entry(n + 2, S1_START + timedelta(days=7 * n)) for n in range(12)],  # 통산 2~13
            [_media(1, 101, 12, S1_START)],
            sf.REASON_AXIS_NOT_CONTIGUOUS,
        ),
    ],
    ids=["wiki_wider_than_registration", "episodes_unknown", "air_date_off", "start_unknown",
         "air_date_missing", "axis_not_from_one"],
)
def test_plan_fill_single_season_check_failure_is_skipped_not_blocked(
    entries: list[AxisEntry], media: list[AniListSeasonMedia], reason: str
) -> None:
    """단일 시즌의 확인 실패는 멈춤이 아니라 건너뜀이다 — 사유는 남겨 왜 못 채웠는지 보인다."""
    fill = sf.plan_fill(entries, media)

    assert fill.status == sf.FILL_SKIPPED
    assert fill.blocked is False
    assert fill.reason == reason
    assert fill.detail.startswith("단일 시즌")
    assert fill.assignment == {}


def test_plan_fill_single_registered_season_other_than_first_is_skipped() -> None:
    entries = _weekly_axis((12,), (S2_START,))
    fill = sf.plan_fill(entries, [_media(2, 202, 12, S2_START)])
    assert fill.status == sf.FILL_SKIPPED
    assert fill.reason == sf.REASON_SINGLE_SEASON_NOT_FIRST


def test_plan_fill_without_registered_seasons_is_skipped() -> None:
    fill = sf.plan_fill(_weekly_axis((12,), (S1_START,)), [])
    assert fill.status == sf.FILL_SKIPPED
    assert fill.reason == sf.REASON_NO_REGISTERED_SEASON


def test_refuse_on_subtitles_skips_a_single_season_but_blocks_a_cut() -> None:
    single = sf.plan_fill(_weekly_axis((12,), (S1_START,)), [_media(1, 101, 12, S1_START)])
    entries, media = _two_seasons()
    cut = sf.plan_fill(entries, media)

    skipped = sf.refuse_on_subtitles(single, ("Show.S01E13.srt",))
    blocked = sf.refuse_on_subtitles(cut, ("Show.S01E13.srt",))

    assert (skipped.status, skipped.reason) == (sf.FILL_SKIPPED, sf.REASON_SUBTITLE_DISAGREE)
    assert "Show.S01E13.srt" in skipped.detail
    assert (blocked.status, blocked.reason) == (sf.FILL_BLOCKED, sf.REASON_SUBTITLE_DISAGREE)


# ── 멈춤 ────────────────────────────────────────────────────────────
@pytest.mark.parametrize(
    ("media_patch", "reason"),
    [
        ({"episodes": None}, sf.REASON_EPISODES_UNKNOWN),
        ({"episodes": 0}, sf.REASON_EPISODES_UNKNOWN),  # 길이 0 시즌은 경계를 못 세운다
        ({"episodes": 12}, sf.REASON_COUNT_MISMATCH),  # 2기를 12화로 — 합 24 ≠ 축 23
        ({"start_date": None}, sf.REASON_START_UNKNOWN),
    ],
    ids=["episodes_unknown", "episodes_zero", "count_mismatch", "start_unknown"],
)
def test_plan_fill_blocks_on_anilist_side_defects(media_patch: dict, reason: str) -> None:
    entries, media = _two_seasons()
    second = media[1]
    patched = AniListSeasonMedia(
        season=second.season,
        media_id=second.media_id,
        episodes=media_patch.get("episodes", second.episodes),
        start_date=media_patch.get("start_date", second.start_date),
    )

    fill = sf.plan_fill(entries, [media[0], patched])

    assert fill.status == sf.FILL_BLOCKED
    assert fill.reason == reason
    assert fill.assignment == {}


def test_plan_fill_blocks_when_the_axis_does_not_start_at_one() -> None:
    entries, media = _two_seasons()
    shifted = [_entry(e.ordinal + 1, date.fromisoformat(e.air_date or "")) for e in entries]
    fill = sf.plan_fill(shifted, media)
    assert fill.reason == sf.REASON_AXIS_NOT_CONTIGUOUS


def test_plan_fill_blocks_when_the_boundary_is_one_episode_off() -> None:
    """AniList 1기가 13화로 적혀 있으면(실제 12화) 2기 첫 화 자리에 1기 마지막 화가 앉는다 — 7일 어긋남."""
    entries = _weekly_axis((13, 10), (S1_START, S2_START))  # 위키 축: 1기 13화
    media = [_media(1, 101, 12, S1_START), _media(2, 202, 11, S2_START)]  # 합은 23으로 같다

    fill = sf.plan_fill(entries, media)

    assert fill.status == sf.FILL_BLOCKED
    assert fill.reason == sf.REASON_AIR_DATE_MISMATCH


def test_plan_fill_blocks_when_the_previous_episode_aired_with_the_new_season() -> None:
    """일괄 공개(같은 날 전편) — 첫 화 날짜가 맞아도 앞 시즌 마지막 화가 시작일에 붙으면 경계를 못 믿는다."""
    entries = [_entry(n, S1_START) for n in range(1, 24)]
    media = [_media(1, 101, 12, S1_START), _media(2, 202, 11, S1_START)]

    fill = sf.plan_fill(entries, media)

    assert fill.reason == sf.REASON_AIR_DATE_MISMATCH


def test_plan_fill_blocks_when_a_boundary_air_date_is_missing() -> None:
    entries, media = _two_seasons()
    entries[12] = _entry(13, None)  # 2기 첫 화 방영일 결손
    fill = sf.plan_fill(entries, media)
    assert fill.reason == sf.REASON_AIR_DATE_UNKNOWN


# ── 자막 파일명 대조 ────────────────────────────────────────────────
def test_subtitle_disagreements_accept_matching_season_markers() -> None:
    entries, media = _two_seasons()
    fill = sf.plan_fill(entries, media)
    cands = [
        _cand("Show.S01E12.srt", season=1, pair=(1, 12)),
        _cand("Show.S02E11.srt", season=2, pair=(2, 11)),
        # 시즌 표기 뒤 통산 번호(파일 세트 관례) — 이 시즌 통산 범위 안이면 맞다.
        _cand("Show.S02E20.srt", season=2, pair=(2, 20)),
        # 절대 표기 — 이 시즌 통산 범위 안이거나 시즌마다 다시 센 번호면 맞다.
        _cand("Show 第13話.srt", season=2, absolute=13),
        _cand("Show 第1話.srt", season=2, absolute=1),
    ]
    assert sf.subtitle_disagreements(fill, cands) == ()


def test_subtitle_disagreements_list_markers_outside_the_cut_season() -> None:
    entries, media = _two_seasons()
    fill = sf.plan_fill(entries, media)
    cands = [
        _cand("Show.S01E13.srt", season=1, pair=(1, 13)),  # 파일 세트는 1기에 13화가 있다고 말한다
        _cand("Show 第24話.srt", season=2, absolute=24),  # 2기 폴더인데 통산 24(축 밖)
    ]
    assert sf.subtitle_disagreements(fill, cands) == ("Show 第24話.srt", "Show.S01E13.srt")


def test_subtitle_disagreements_ignore_files_without_an_explicit_claim() -> None:
    entries, media = _two_seasons()
    fill = sf.plan_fill(entries, media)
    cands = [
        _cand("Show - 30.srt", season=2),  # 맨 번호 — 이 규칙이 읽게 해 주는 대상이지 근거가 아니다
        _cand("Show.S03E40.srt", season=2, pair=(3, 40)),  # 파일 세트 시즌이 등록 시즌과 다른 축
        _cand("Show.S02E40.zip", season=2, pair=(2, 40), estimates=()),  # 회차를 주장하지 않는 묶음
        _cand("Show.S02E40.srt", season=None, pair=(2, 40)),  # 출처 시즌 미상
    ]
    assert sf.subtitle_disagreements(fill, cands) == ()


def test_subtitle_disagreements_flag_parts_that_restart_their_season_numbers() -> None:
    """한 시즌 두 엔트리(파트)가 같은 S02E01을 주장 — 뒤 파트가 번호를 다시 셌다(옮기면 앞 파트와 겹친다)."""
    part2_start = S2_START + timedelta(days=7 * 6)
    entries = _weekly_axis((12, 6, 5), (S1_START, S2_START, part2_start))
    media = [_media(1, 101, 12, S1_START), _media(2, 201, 6, S2_START), _media(2, 202, 5, part2_start)]
    fill = sf.plan_fill(entries, media)
    first = _cand("Show.S02E01.part1.srt", season=2, pair=(2, 1))
    restarted = replace(_cand("Show.S02E01.part2.srt", season=2, pair=(2, 1)), entry_url="https://e/2")
    same_entry_track = _cand("Show.S02E01.part1.ass", season=2, pair=(2, 1))  # 같은 엔트리의 다른 트랙

    assert sf.subtitle_disagreements(fill, [first, same_entry_track]) == ()
    assert sf.subtitle_disagreements(fill, [first, restarted, same_entry_track]) == (
        "Show.S02E01.part1.ass",
        "Show.S02E01.part1.srt",
        "Show.S02E01.part2.srt",
    )


def test_subtitle_disagreements_shift_zero_based_release_numbers() -> None:
    """0화부터 세는 파일 세트(E00~E10 = 11화) — 축 환산 규칙과 같이 한 칸 보정해 맞다고 본다."""
    entries, media = _two_seasons()
    fill = sf.plan_fill(entries, media)
    numbers = tuple(range(0, 11))
    cands = [_cand(f"Show.S02E{n:02d}.srt", season=2, pair=(2, n), release_numbers=numbers) for n in numbers]
    assert sf.subtitle_disagreements(fill, cands) == ()


def test_subtitle_disagreements_ignore_an_episode_zero_special_outside_a_zero_based_release() -> None:
    """S01E00~E12 파일 세트(13개 — 0부터 세는 파일 세트가 아니다)의 0화는 축 밖 특별편이라 경계를 말하지 않는다.
    같은 파일 세트의 1~12화는 그대로 대조하고, 시즌 길이를 넘는 번호는 여전히 어긋남이다."""
    entries, media = _two_seasons()
    fill = sf.plan_fill(entries, media)
    numbers = tuple(range(0, 13))
    cands = [_cand(f"Show.S01E{n:02d}.srt", season=1, pair=(1, n), release_numbers=numbers) for n in numbers]
    assert sf.subtitle_disagreements(fill, cands) == ()

    beyond = _cand("Show.S01E13.srt", season=1, pair=(1, 13), release_numbers=(*numbers, 13))
    assert sf.subtitle_disagreements(fill, [*cands, beyond]) == ("Show.S01E13.srt",)


def test_subtitle_blocked_names_a_few_files_and_counts_the_rest() -> None:
    files = tuple(f"f{n}.srt" for n in range(7))
    fill = sf.subtitle_blocked(files)
    assert fill.status == sf.FILL_BLOCKED
    assert fill.reason == sf.REASON_SUBTITLE_DISAGREE
    assert "f4.srt" in fill.detail and "f5.srt" not in fill.detail
    assert "외 2건" in fill.detail


def test_as_detail_carries_season_lengths_only_when_applied() -> None:
    entries, media = _two_seasons()
    applied = sf.plan_fill(entries, media).as_detail()
    assert applied == {"status": "applied", "season_lengths": {"1": 12, "2": 11}}
    blocked = sf.plan_fill(entries, [media[0]]).as_detail()
    assert blocked["status"] == "skipped" and "season_lengths" not in blocked


def test_subtitle_disagreements_tolerate_a_season_without_cut_episodes() -> None:
    """경계 산출에 회차가 없는 시즌(길이 0)이 섞여도 대조가 터지지 않고 그 파일을 어긋남으로 낸다."""
    fill = sf.SeasonFill(sf.FILL_APPLIED, assignment={1: (1, 1)}, season_lengths={1: 1, 2: 0})
    cands = [_cand("Show 第2話.srt", season=2, absolute=2)]
    assert sf.subtitle_disagreements(fill, cands) == ("Show 第2話.srt",)


# ── 앞서 채운 AniList 시즌 보존 ─────────────────────────────────────────
def _stored_anilist_axis() -> list[AxisEntry]:
    entries, media = _two_seasons()
    return list(sf.apply_fill(_result(entries), sf.plan_fill(entries, media)).entries)


def _result(entries: list[AxisEntry]) -> AxisResult:
    return AxisResult(entries=tuple(entries))


def test_keep_stored_seasons_restores_anilist_seasons_when_the_fill_blocks() -> None:
    """방영 중 시즌을 새로 등록해 회차 수가 비면 멈춘다 — 그래도 앞서 채운 시즌은 지우지 않는다."""
    entries, media = _two_seasons()
    stored = _stored_anilist_axis()
    blocked = sf.plan_fill(entries, [media[0], replace(media[1], episodes=None)])

    kept, fill = sf.keep_stored_anilist_seasons(_result(entries), blocked, stored)

    assert [(e.season, e.in_season_no) for e in kept.entries] == [
        (e.season, e.in_season_no) for e in stored
    ]
    assert {e.season_source for e in kept.entries} == {SEASON_SOURCE_ANILIST}
    assert kept.ordinals_by_season == {1: tuple(range(1, 13)), 2: tuple(range(13, 24))}
    assert fill.status == sf.FILL_BLOCKED
    assert fill.reason == sf.REASON_EPISODES_UNKNOWN  # 원래 멈춘 이유는 그대로
    assert "그대로 둔다" in fill.detail


def test_keep_stored_seasons_turns_a_skip_into_a_block() -> None:
    """채움이 건너뛰어지는 판정(등록 시즌이 1기 하나로 줄어 회차 수가 안 맞음)도 채운 시즌을 지우면 멈춘다."""
    entries, media = _two_seasons()
    stored = _stored_anilist_axis()
    skipped = sf.plan_fill(entries, [media[0]])
    assert skipped.status == sf.FILL_SKIPPED

    kept, fill = sf.keep_stored_anilist_seasons(_result(entries), skipped, stored)

    assert fill.status == sf.FILL_BLOCKED
    assert fill.reason == sf.REASON_ANILIST_SEASONS_LOST
    assert sf.REASON_COUNT_MISMATCH in fill.detail
    assert all(e.season is not None for e in kept.entries)


def test_keep_stored_seasons_lets_fandom_take_over_when_it_labels_every_episode() -> None:
    """Fandom이 전 회차에 시즌을 주면 Fandom이 정본이다 — 저장본과 달라도 덮지 않는다."""
    stored = _stored_anilist_axis()
    fandom = [
        replace(e, season=1, in_season_no=e.ordinal, season_source=SEASON_SOURCE_FANDOM) for e in stored
    ]

    kept, fill = sf.keep_stored_anilist_seasons(_result(fandom), sf.NOT_NEEDED, stored)

    assert kept.entries == tuple(fandom)
    assert fill is sf.NOT_NEEDED


def test_keep_stored_seasons_ignores_axes_never_filled_from_anilist() -> None:
    entries, media = _two_seasons()
    blocked = sf.plan_fill(entries, [media[0], replace(media[1], episodes=None)])

    kept, fill = sf.keep_stored_anilist_seasons(_result(entries), blocked, entries)

    assert kept.entries == tuple(entries)
    assert fill == blocked


def test_keep_stored_seasons_leaves_an_applied_fill_alone() -> None:
    """조건을 다시 다 지난 적용 판정은 새 경계다 — 저장본과 달라도 그 판정 그대로."""
    entries, media = _two_seasons()
    stored = _stored_anilist_axis()
    applied = sf.plan_fill(entries, media)

    kept, fill = sf.keep_stored_anilist_seasons(_result(entries), applied, stored)

    assert kept.entries == tuple(entries)
    assert fill is applied
