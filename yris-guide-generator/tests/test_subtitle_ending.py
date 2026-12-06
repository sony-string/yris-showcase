"""엔딩곡 위치 — 1단계는 줄 목록으로, 1단계가 못 잡으면 2단계가 자막 큐의 시각·스타일로 엔딩을 잡고, 예고
판별을 그 위치에 맞춘다.

대상: `pipeline.subtitle.ending`. 결정적(LLM 무관여). 자막 줄은 전부 합성이다 — SDH/CC 트랙의 ♪ 관례
(「♪～ … ～♪」로 감싼 곡·가사 줄마다 붙는 ♪)와 큐 시각·ASS 스타일·SRT 큐 묶음 관례만 흉내 낸다.
"""

from __future__ import annotations

import pytest
from adapters.http_subtitle import parse_subtitle
from pipeline.subtitle.ending import (
    ENDING_FROM_LINES,
    ENDING_FROM_TIMING,
    EndingSpan,
    body_lines,
    ending_from_cues,
    ending_span,
    episode_bounds,
    long_tail_ending,
)
from pipeline.subtitle.ports import SubtitleCue
from pipeline.subtitle.preview import preview_start_line

from tests.support.subtitle_support import dialogue_rows, timed_rows


def _body(first: int, last: int) -> list[str]:
    """본편 대사 줄(표지 낱말·♪ 없음) — 줄 번호 first..last 자리를 채운다."""
    return [f"本編の台詞その{n}" for n in range(first, last + 1)]


def _place(total: int, placed: dict[int, str]) -> list[str]:
    """total줄 자막 — placed(줄 번호 → 줄)만 그 자리에 두고 나머지는 본편 대사로 채운다."""
    return [placed.get(number, f"本編の台詞その{number}") for number in range(1, total + 1)]


# ── 엔딩 기준점 ─────────────────────────────────────────────────────
def test_a_wrapped_song_in_the_last_30_percent_is_the_ending() -> None:
    lines = _place(100, {81: "♪～", 83: "～♪"})

    span = ending_span(lines)

    assert span == EndingSpan(start=81, end=83, interrupted=False)
    assert span.tail_start == 84


def test_three_lyric_lines_make_an_ending_without_open_and_close_markers() -> None:
    lines = _place(100, {81: "♪ 空に歌う一行目", 82: "♪ 空に歌う二行目", 83: "♪ 空に歌う三行目"})

    assert ending_span(lines) == EndingSpan(start=81, end=83)


def test_two_lyric_lines_are_not_enough_for_an_ending() -> None:
    lines = _place(100, {81: "♪ 空に歌う一行目", 82: "♪ 空に歌う二行目"})

    assert ending_span(lines) is None


@pytest.mark.parametrize(
    "notes",
    [
        {80: "♪", 85: "♪", 90: "♪♪"},  # 배경음 표시로 쓰는 ♪ 홀로
        {80: "♪～", 85: "♪～", 90: "♪～", 95: "♪～"},  # 여는 표지만 연달아(닫는 표지 없음)
        {99: "♪～"},  # 끝에 붙은 ♪ 한 줄
    ],
    ids=["bare-notes", "open-markers-only", "lone-trailing-note"],
)
def test_notes_that_are_not_song_shaped_give_no_anchor(notes) -> None:
    assert ending_span(_place(100, notes)) is None


def test_notes_before_the_last_30_percent_are_ignored() -> None:
    lines = _place(100, {20: "♪～", 22: "～♪"})

    assert ending_span(lines) is None


def test_the_last_of_two_songs_more_than_40_lines_apart_is_the_ending() -> None:
    # 끝에 노래가 두 곡이면 마지막 곡이 기준이다 — 앞 곡(본편 삽입곡)은 40줄 넘게 떨어져 다른 묶음이다.
    lines = _place(200, {141: "♪～", 143: "～♪", 191: "♪～", 193: "～♪"})

    assert ending_span(lines) == EndingSpan(start=191, end=193)


def test_a_group_starting_with_a_close_marker_reaches_back_to_its_open_marker() -> None:
    # 엔딩이 마지막 장면 위로 깔려 곡 중에 대사가 길게 낀다 — 여는 표지가 마지막 30% 밖이어도 150줄 안이면
    # 잇는다.
    lines = _place(200, {140: "♪～", 190: "～♪"})

    span = ending_span(lines)

    assert span == EndingSpan(start=140, end=190)
    assert span.tail_start == 191  # 곡 중 대사는 본편으로 남고 닫는 표지 뒤만 엔딩 뒤 구간이다


def test_the_backtrack_stops_at_another_close_marker() -> None:
    lines = _place(300, {200: "♪～", 230: "～♪", 280: "～♪"})

    assert ending_span(lines) is None  # 닫는 표지 앞의 곡은 다른 곡이다 — 묶음은 닫는 표지 하나뿐


def test_the_backtrack_reaches_no_further_than_150_lines() -> None:
    assert ending_span(_place(400, {240: "♪～", 390: "～♪"})) == EndingSpan(start=240, end=390)
    assert ending_span(_place(400, {239: "♪～", 390: "～♪"})) is None


def test_a_song_restarted_after_a_break_is_an_interrupted_ending() -> None:
    # 곡이 끊기고 다른 장면(다음 시즌 티저)이 끼었다가 여는 표지로 다시 시작한다 — 엔딩 뒤 구간은 엔딩
    # 시작부터다.
    lines = _place(200, {150: "♪～", 159: "♪～", 161: "～♪"})

    span = ending_span(lines)

    assert span == EndingSpan(start=150, end=161, interrupted=True)
    assert span.tail_start == 150


def test_an_open_marker_repeated_within_three_lines_is_not_a_break() -> None:
    lines = _place(200, {150: "♪～", 152: "♪～", 153: "～♪"})

    assert ending_span(lines) == EndingSpan(start=150, end=153, interrupted=False)


def test_repeated_open_markers_before_lyrics_are_background_music_not_a_break() -> None:
    # 여닫음 짝 없이 「♪～」가 되풀이되다 가사로 끝나는 묶음 — 배경음 표시라 끊긴 엔딩으로 읽지 않는다.
    lyrics = {180: "♪ 空に歌う一行目", 182: "♪ 空に歌う二行目", 184: "♪ 空に歌う三行目"}
    lines = _place(200, {150: "♪～", 160: "♪～", 170: "♪～", **lyrics})

    assert ending_span(lines) == EndingSpan(start=150, end=184, interrupted=False)


def test_ass_residue_spacing_and_parentheses_do_not_hide_the_markers() -> None:
    lines = _place(100, {81: "{\\an8}（♪～）", 83: "{\\an8} ～ ♪"})

    assert ending_span(lines) == EndingSpan(start=81, end=83)


# ── 트랙별 적용 ────────────────────────────────────────────────────
@pytest.mark.parametrize("track", ["sdh", "cc"], ids=["sdh", "cc"])
def test_sdh_cc_tracks_gate_the_preview_by_the_ending(track: str) -> None:
    lines = _place(400, {345: "犯人から予告状が届いた", 380: "♪～", 382: "～♪", 383: "次回予告"})

    bounds = episode_bounds(lines, track)

    assert bounds.ending == EndingSpan(start=380, end=382)
    assert bounds.preview_start == 383


def test_a_plain_track_keeps_the_tail_rule_even_with_a_song() -> None:
    lines = _place(400, {345: "犯人から予告状が届いた", 380: "♪～", 382: "～♪", 383: "次回予告"})

    bounds = episode_bounds(lines, "plain")

    assert bounds.ending is None
    assert bounds.preview_start == preview_start_line(lines) == 345


def test_an_sdh_cc_track_without_an_anchor_keeps_the_tail_rule() -> None:
    # 엔딩 없이 끝나는 회차(마지막 화의 진짜 예고) — 기준점이 없으면 종전 규칙이 꼬리 표지를 잡는다.
    lines = [*_body(1, 90), "次回予告", *_body(92, 100)]

    bounds = episode_bounds(lines, "cc")

    assert bounds.ending is None
    assert bounds.preview_start == preview_start_line(lines) == 91


def test_a_lone_note_after_the_preview_does_not_move_the_anchor_or_the_preview() -> None:
    # 예고 끝에 ♪ 한 줄이 붙어도 엔딩 묶음에 이어 붙을 뿐 기준점은 그대로고 예고도 그대로 잡힌다.
    lines = _place(200, {150: "♪～", 160: "～♪", 170: "次回予告", 200: "♪～"})

    bounds = episode_bounds(lines, "cc")

    assert bounds.ending == EndingSpan(start=150, end=160)
    assert bounds.preview_start == 170


def test_a_lone_note_far_after_the_ending_falls_back_to_the_tail_rule() -> None:
    # 묶음이 ♪ 한 줄뿐이면 곡 모양이 아니다 — 기준점 없이 종전 규칙이 꼬리 표지를 잡는다(예고를 놓치지
    # 않는다).
    lines = _place(300, {215: "♪～", 225: "～♪", 260: "次回予告", 300: "♪～"})

    bounds = episode_bounds(lines, "cc")

    assert bounds.ending is None
    assert bounds.preview_start == 260


# ── 엔딩 뒤 구간 ───────────────────────────────────────────────────
def test_the_body_ends_at_the_ending_end_and_keeps_line_numbers() -> None:
    lines = _place(100, {81: "♪～", 82: "本編の台詞その82", 83: "～♪"})

    bounds = episode_bounds(lines, "cc")
    body = body_lines(lines, bounds)

    assert bounds.post_ending_start == 84
    assert body == tuple(lines[:83])  # 뒤만 자르므로 남은 줄 번호는 그대로, 곡 중 대사도 남는다


def test_an_interrupted_ending_cuts_the_body_from_the_ending_start() -> None:
    lines = _place(200, {150: "♪～", 159: "♪～", 161: "～♪"})

    bounds = episode_bounds(lines, "cc")

    assert bounds.post_ending_start == 150
    assert body_lines(lines, bounds) == tuple(lines[:149])


def test_without_an_anchor_the_body_is_the_whole_file() -> None:
    lines = _place(100, {81: "♪～", 83: "～♪"})

    bounds = episode_bounds(lines, "plain")

    assert bounds.post_ending_start is None
    assert body_lines(lines, bounds) == tuple(lines)


def test_an_ending_on_the_last_line_leaves_an_empty_tail() -> None:
    lines = _place(100, {98: "♪～", 100: "～♪"})

    bounds = episode_bounds(lines, "sdh")

    assert bounds.post_ending_start == 101
    assert body_lines(lines, bounds) == tuple(lines)


# ── 2단계: 자막 큐의 시각·스타일 ──────────────────────────────────────
# 본편 대사 300줄은 0–1199초(4초 간격, 줄마다 3초)다. 엔딩 뒤 블록 행의 시각은 엔딩 끝 기준 상대값이다.
_BODY_LINES = 300


def _episode(tail_rows=(), *, gap: float = 90.0, body: int = _BODY_LINES, between=()):
    """본편 대사 + 대사 공백(gap초, `between` 행이 그 안에 놓인다) + 엔딩 뒤 블록."""
    rows = dialogue_rows(0.0, body)
    begin = rows[-1][1]
    rows += [(begin + a, begin + b, *rest) for a, b, *rest in between]
    finish = begin + gap
    rows += [(finish + a, finish + b, *rest) for a, b, *rest in tail_rows]
    return timed_rows(rows)


def _block(count: int = 8, *, step: float = 1.5, text: str = "予告の台詞"):
    return [(step * k, step * k + 1.0, f"{text}{k}") for k in range(count)]


def _timed(start: int, end: int) -> EndingSpan:
    return EndingSpan(start=start, end=end, source=ENDING_FROM_TIMING)


def _ass(events) -> str:
    """(시작, 끝, 스타일, 줄) 이벤트 → 합성 ASS 본문(파일 순서 = 목록 순서)."""

    def stamp(seconds: float) -> str:
        return f"{int(seconds // 3600)}:{int(seconds % 3600 // 60):02d}:{seconds % 60:05.2f}"

    head = "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
    body = "".join(
        f"Dialogue: 0,{stamp(a)},{stamp(b)},{style},,0,0,0,,{text}\n" for a, b, style, text in events
    )
    return head + body


def _ass_dialogue(start: float, count: int, *, step: float = 4.0, text: str = "本編の台詞"):
    return [(a, b, "Default", t) for a, b, t in dialogue_rows(start, count, step=step, text=text)]


def test_a_long_late_silence_is_a_timed_ending_whose_short_tail_goes_to_the_next_episode() -> None:
    lines, cues = _episode(_block())

    bounds = episode_bounds(lines, "plain", cues)

    assert bounds.ending == _timed(301, 300)  # 엔딩에 자막 줄이 없다 — 끝 = 시작 − 1, 뒤 블록은 301줄부터
    assert bounds.preview_start == 301  # 뒤 블록은 예고처럼 다음 화로 미룬다
    assert bounds.post_ending_start is None  # 잘라내지 않는다
    assert body_lines(lines, bounds) == tuple(lines)


def test_an_sdh_cc_track_without_a_song_anchor_falls_back_to_the_timed_ending() -> None:
    lines, cues = _episode(_block())

    assert ending_span(lines) is None
    assert episode_bounds(lines, "cc", cues).ending == _timed(301, 300)


def test_the_line_list_anchor_wins_on_sdh_cc_tracks_and_the_cues_are_ignored() -> None:
    lines, cues = _episode(_block())
    lines[289], lines[291] = "♪～", "～♪"

    official = episode_bounds(lines, "cc", cues)
    plain = episode_bounds(lines, "plain", cues)

    assert official == episode_bounds(lines, "cc")
    assert official.ending == EndingSpan(start=290, end=292, source=ENDING_FROM_LINES)
    assert official.post_ending_start == 293  # 1단계는 엔딩 뒤를 잘라낸다
    assert plain.ending == _timed(301, 300)  # plain은 1단계를 쓰지 않는다


def test_without_cues_nothing_changes() -> None:
    lines, _ = _episode(_block())

    assert episode_bounds(lines, "plain") == episode_bounds(lines, "plain", None)
    assert episode_bounds(lines, "plain").ending is None


@pytest.mark.parametrize(
    ("gap", "anchored"),
    [(69.0, False), (70.0, True), (135.0, True), (136.0, False)],
    ids=["69s-rejected", "70s-accepted", "135s-accepted", "136s-rejected"],
)
def test_the_dialogue_silence_must_last_70_to_135_seconds(gap: float, anchored: bool) -> None:
    lines, cues = _episode(_block(), gap=gap)

    assert (ending_from_cues(lines, cues) is not None) is anchored


@pytest.mark.parametrize(
    ("duration", "anchored"),
    [(998.0, True), (1013.0, False)],
    ids=["starts-at-72-percent", "starts-at-71-percent"],
)
def test_the_ending_must_start_in_the_last_28_percent_of_the_file(duration: float, anchored: bool) -> None:
    # 본편 대사가 719초에 끝나고 90초 공백 뒤 엔딩 뒤 블록 5줄 — 그 뒤 화면 표기 줄(대사 아님)이 파일 끝이다.
    rows = [*dialogue_rows(0.0, 180), *[(809.0 + 2 * k, 810.5 + 2 * k, f"予告の台詞{k}") for k in range(5)]]
    rows.append((duration - 5.0, duration, "スタッフ表記", "Staff"))
    lines, cues = timed_rows(rows)

    expected = _timed(181, 180) if anchored else None
    assert ending_from_cues(lines, cues) == expected


@pytest.mark.parametrize(
    ("tail", "anchored"),
    [
        ([(0.0, 1.0, "a"), (2.0, 3.0, "b"), (29.0, 30.0, "c")], True),
        ([(0.0, 1.0, "a"), (2.0, 3.0, "b"), (30.0, 31.0, "c")], False),
        (_block(15, step=1.0), True),
        (_block(16, step=1.0), False),
    ],
    ids=["30s-accepted", "31s-rejected", "15-lines-accepted", "16-lines-rejected"],
)
def test_the_post_ending_block_is_capped_at_30_seconds_and_15_lines(tail, anchored: bool) -> None:
    lines, cues = _episode(tail)

    assert (ending_from_cues(lines, cues) is not None) is anchored


def test_a_dramatic_silence_followed_by_more_story_is_not_an_ending() -> None:
    # 90초 무대사 장면(파일의 80%) 뒤로 본편 60줄·169초가 이어진다 — 엔딩으로 보면 본편이 엔딩 뒤로 빠진다.
    lines, cues = _episode(_block(60, step=2.85, text="本編の続き"), body=260)

    assert ending_from_cues(lines, cues) is None
    assert episode_bounds(lines, "plain", cues) == episode_bounds(lines, "plain")


def test_a_silence_shorter_than_70_seconds_before_the_closing_lines_of_a_finale_is_not_an_ending() -> None:
    # 마지막 화의 66초 침묵 뒤 본편 마지막 대사 10줄(실측 진격거 87화 꼴) — 엔딩이 없는 회차다.
    lines, cues = _episode(_block(10, step=2.0, text="最後の台詞"), gap=66.0)

    assert ending_from_cues(lines, cues) is None


def test_a_finale_without_a_silence_has_no_timed_ending() -> None:
    lines, cues = timed_rows(dialogue_rows(0.0, 320))

    assert ending_from_cues(lines, cues) is None


def test_a_silent_ending_at_the_end_of_the_file_leaves_nothing_to_defer() -> None:
    lines, cues = _episode((), between=[(10.0, 100.0, "スタッフ表記", "Staff")])

    bounds = episode_bounds(lines, "plain", cues)

    assert bounds.ending == _timed(301, 301)  # 엔딩 뒤 대사가 없다 — 뒤 블록은 파일 밖(302줄)
    assert bounds.preview_start is None
    assert body_lines(lines, bounds) == tuple(lines)


def test_an_ending_sung_over_the_last_scene_leaves_no_silence_and_keeps_the_tail_rule() -> None:
    # 엔딩 가사(♪) 사이로 대사가 계속 낀다 — 70초 넘는 공백이 없어 기준점이 없고, 꼬리 표지 규칙이 그대로다.
    over = []
    for k in range(22):
        over.append((1.0 + 4.0 * k, 2.0 + 4.0 * k, f"♪ 空に歌う{k}"))
        over.append((2.5 + 4.0 * k, 4.0 + 4.0 * k, f"見送る台詞{k}"))
    lines, cues = _episode([(1.0, 2.0, "次回予告"), *_block(5)], gap=90.0, between=over)

    bounds = episode_bounds(lines, "plain", cues)

    assert bounds.ending is None
    assert bounds == episode_bounds(lines, "plain")
    assert bounds.preview_start == lines.index("次回予告") + 1


def test_of_two_late_silences_the_later_one_is_the_ending() -> None:
    # 삽입곡(♪ 가사만 흐르는 80초) 뒤 본편 10줄, 그 뒤 엔딩(♪ 가사만 흐르는 90초)과 예고 8줄.
    song = [(10.0 + 20.0 * k, 15.0 + 20.0 * k, f"♪ 歌う{k}") for k in range(3)]
    rows = [*dialogue_rows(0.0, 260)]
    rows += [(1039.0 + a, 1039.0 + b, t) for a, b, t in song]
    rows += dialogue_rows(1119.0, 10, text="本編の続き")
    rows += [(1158.0 + a, 1158.0 + b, t) for a, b, t in song]
    rows += [(1248.0 + a, 1248.0 + b, t) for a, b, t in _block()]
    lines, cues = timed_rows(rows)

    bounds = episode_bounds(lines, "plain", cues)

    assert bounds.ending == _timed(274, 276)  # 엔딩 가사 3줄(274–276) 뒤 예고는 277줄부터
    assert bounds.preview_start == 277


def test_an_interrupted_ending_with_a_43_second_teaser_after_it_is_left_alone() -> None:
    # 엔딩 첫 토막과 침묵 88초 뒤 티저 10줄·43초(실측 진격거 49화 꼴) — 상한에 걸려 종전 동작이다.
    lines, cues = _episode(
        _block(10, step=4.5, text="ティザー"), gap=88.0, between=[(5.0, 30.0, "♪ 空に歌う")]
    )

    assert ending_from_cues(lines, cues) is None
    assert episode_bounds(lines, "plain", cues) == episode_bounds(lines, "plain")


def test_ass_ending_events_listed_before_the_dialogue_are_read_in_time_order() -> None:
    # 노래 이벤트를 파일 앞에 몰아 둔 plain ASS — 대사 블록 자체는 시간순이라 줄 번호로 가를 수 있다.
    ending = [(1205.0 + 9 * k, 1213.0 + 9 * k, "ED-JP", f"空に歌う{k}") for k in range(10)]
    tail = _ass_dialogue(1296.0, 4, step=2.0, text="予告の台詞")
    lines, cues = parse_subtitle(_ass([*ending, *_ass_dialogue(0.0, 300), *tail]))

    bounds = episode_bounds(lines, "plain", cues)

    assert bounds.ending == _timed(311, 310)  # 엔딩 이벤트(1–10줄) 뒤 본편 300줄 다음, 311줄부터 예고
    assert bounds.preview_start == 311


def _credits_first(count: int, *, at: float = 1300.0):
    """제작 크레딧 줄을 파일 앞에 두고 시각은 파일 끝(예고 무렵)에 매긴 합성 SRT 행 — 스타일 없음."""
    return [(at + 2.0 * k, at + 2.0 * k + 1.5, f"字幕制作クレジット{k}") for k in range(count)]


def test_credit_lines_listed_first_but_shown_at_the_end_do_not_block_the_timed_ending() -> None:
    # 실측 강철의 연금술사 14–64화 꼴 — 크레딧 3줄이 엔딩 뒤 대사로 읽혀 줄 번호로 가를 수 없다고 판정됐고,
    # 「次回」 앞 예고 낭독이 본편에 남았다. 크레딧 줄은 대사로 세지 않고 줄 번호는 그대로 둔다.
    body = dialogue_rows(0.0, 300)
    finish = body[-1][1] + 90.0
    tail = [(finish + a, finish + b, text) for a, b, text in _block()]
    lines, cues = timed_rows([*_credits_first(3), *body, *tail])

    bounds = episode_bounds(lines, "plain", cues)

    assert bounds.ending == _timed(304, 303)  # 크레딧 3줄 + 본편 300줄 다음, 304줄부터 예고
    assert bounds.preview_start == 304
    assert body_lines(lines, bounds) == tuple(lines)  # 잘라내지 않는다 — 크레딧 줄도 제자리


def test_more_than_ten_late_lines_at_the_head_are_not_taken_for_credits() -> None:
    # 머리에 엔딩 무렵 줄이 10줄을 넘으면 크레딧으로 보지 않는다 — 종전대로 줄 번호로 가를 수 없다.
    body = dialogue_rows(0.0, 300)
    finish = body[-1][1] + 90.0
    tail = [(finish + a, finish + b, text) for a, b, text in _block()]
    lines, cues = timed_rows([*_credits_first(11, at=1250.0), *body, *tail])

    assert ending_from_cues(lines, cues) is None


def test_late_lines_count_as_credits_only_when_they_lead_the_file() -> None:
    # 같은 크레딧 줄이 본편 첫 줄 뒤에 끼어 있으면 머리 크레딧이 아니다 — 종전대로 대사로 남아 줄 번호로
    # 못 가른다.
    body = dialogue_rows(0.0, 300)
    finish = body[-1][1] + 90.0
    tail = [(finish + a, finish + b, text) for a, b, text in _block()]
    lines, cues = timed_rows([body[0], *_credits_first(3), *body[1:], *tail])

    assert ending_from_cues(lines, cues) is None


def test_body_time_signs_listed_after_the_tail_leave_the_timed_ending_out() -> None:
    # 화면 표기 이벤트를 파일 끝에 몰아 둔 ASS — 엔딩 뒤 블록 첫 줄부터 파일 끝까지 미루면 본편 시각의 인물
    # 소개 자막까지 다음 화로 밀린다. 그런 줄이 있으면 뒤만 갈라 낼 수 없다.
    tail = _ass_dialogue(1296.0, 4, step=2.0, text="予告の台詞")
    body_signs = [(100.0, 103.0, "Sign", "人物紹介"), (500.0, 503.0, "Sign", "地名")]
    lines, cues = parse_subtitle(_ass([*_ass_dialogue(0.0, 300), *tail, *body_signs]))

    assert ending_from_cues(lines, cues) is None


def test_signs_listed_after_the_tail_but_shown_after_the_ending_keep_the_timed_ending() -> None:
    tail = _ass_dialogue(1296.0, 4, step=2.0, text="予告の台詞")
    late_signs = [(1300.0, 1303.0, "Sign", "次回題名")]
    lines, cues = parse_subtitle(_ass([*_ass_dialogue(0.0, 300), *tail, *late_signs]))

    bounds = episode_bounds(lines, "plain", cues)

    assert bounds.ending == _timed(301, 300)
    assert bounds.preview_start == 301


def test_a_bilingual_ass_with_one_dialogue_block_per_language_cannot_be_cut_by_line_number() -> None:
    japanese = [*_ass_dialogue(0.0, 150, step=8.0), *_ass_dialogue(1296.0, 4, step=2.0, text="予告")]
    chinese = [*_ass_dialogue(0.0, 150, step=8.0, text="中文台词"), *_ass_dialogue(1296.0, 4, step=2.0)]
    lines, cues = parse_subtitle(_ass([*japanese, *chinese]))

    assert ending_from_cues(lines, cues) is None


def test_an_ending_styled_cluster_wins_over_a_later_silence() -> None:
    ending = [(1205.0 + 9 * k, 1213.0 + 9 * k, "ED", f"空に歌う{k}") for k in range(10)]
    tail = _ass_dialogue(1296.0, 5, step=2.0, text="予告の台詞")
    credit = [(1380.0, 1390.0, "Staff", "スタッフ表記")]  # 마지막 대사 뒤 85초 공백도 후보가 된다
    lines, cues = parse_subtitle(_ass([*_ass_dialogue(0.0, 300), *ending, *tail, *credit]))

    bounds = episode_bounds(lines, "plain", cues)

    assert bounds.ending == _timed(301, 310)  # 엔딩 묶음 쪽 — 공백 쪽이면 뒤 블록이 없다
    assert bounds.preview_start == 311


@pytest.mark.parametrize(
    ("style", "anchored"),
    [
        ("ED", True),
        ("ED1", True),
        ("ED-JP", True),
        ("ED_JP", True),
        ("Ending", True),
        ("Speed", False),
        ("Edward", False),
        ("Default", False),
    ],
    ids=["ED", "ED1", "ED-JP", "ED_JP", "Ending", "Speed", "Edward", "Default"],
)
def test_only_an_ending_style_name_makes_an_ending_cluster(style: str, anchored: bool) -> None:
    # 엔딩 위로 대사가 드문드문 낀다(공백이 70초에 못 미친다) — 스타일 이름만이 엔딩을 알려 준다.
    ending = [(1205.0 + 9 * k, 1213.0 + 9 * k, style, f"空に歌う{k}") for k in range(10)]
    over = [(1210.0 + 30 * k, 1212.0 + 30 * k, "Default", f"見送る台詞{k}") for k in range(3)]
    tail = _ass_dialogue(1296.0, 4, step=2.0, text="予告の台詞")
    lines, cues = parse_subtitle(_ass([*_ass_dialogue(0.0, 300), *ending, *over, *tail]))

    assert (ending_from_cues(lines, cues) is not None) is anchored


def test_a_character_named_like_an_ending_style_in_the_name_field_is_still_dialogue() -> None:
    # 화자(Name) 칸은 보지 않는다 — 등장인물 「Ed」의 120초 대사를 엔딩 묶음으로 읽으면 뒤 본편 8줄이 엔딩 뒤
    # 블록이 되어 다음 화로 밀린다.
    def stamp(seconds: float) -> str:
        return f"{int(seconds // 3600)}:{int(seconds % 3600 // 60):02d}:{seconds % 60:05.2f}"

    events = [
        *((a, b, "", t) for a, b, t in dialogue_rows(0.0, 300)),
        *((1200.0 + 8 * k, 1206.0 + 8 * k, "Ed", f"エドの台詞{k}") for k in range(16)),
        *((a, b, "", t) for a, b, t in dialogue_rows(1330.0, 8, step=3.0, text="続く本編")),
    ]
    head = "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
    body = "".join(
        f"Dialogue: 0,{stamp(a)},{stamp(b)},Default,{name},0,0,0,,{text}\n" for a, b, name, text in events
    )
    lines, cues = parse_subtitle(head + body)

    assert ending_from_cues(lines, cues) is None
    assert episode_bounds(lines, "plain", cues).preview_start is None


@pytest.mark.parametrize(
    ("over_lines", "anchored"), [(19, True), (20, False)], ids=["23-of-93-after", "24-of-94-after"]
)
def test_an_ending_candidate_needs_at_most_a_quarter_of_the_dialogue_after_its_start(
    over_lines: int, anchored: bool
) -> None:
    # 엔딩 스타일 묶음(975–1164초) 위로 대사가 이어지고 뒤에 예고 4줄 — 시작 뒤 대사가 전체의 25%를 넘으면
    # 엔딩이 아니라 본편 한가운데로 본다. 본편 70줄 + 엔딩 위 19줄 + 예고 4줄 = 93줄 중 23줄은 25% 이하,
    # 엔딩 위가 20줄이면 94줄 중 24줄이라 넘는다.
    ending = [(975.0 + 10 * k, 984.0 + 10 * k, "ED", f"空に歌う{k}") for k in range(19)]
    over = _ass_dialogue(976.0, over_lines, step=7.0, text="見送る台詞")
    tail = _ass_dialogue(1170.0, 4, step=2.0, text="予告の台詞")
    events = sorted([*_ass_dialogue(0.0, 70, step=14.0), *ending, *over, *tail])
    lines, cues = parse_subtitle(_ass(events))

    assert (ending_from_cues(lines, cues) is not None) is anchored


def test_karaoke_lyrics_and_credit_signs_inside_the_ending_do_not_break_the_silence() -> None:
    lyric = "{\\k20}空に{\\k30}歌う"
    karaoke = [(1205.0 + 9 * k, 1213.0 + 9 * k, "Default", f"{lyric}{k}") for k in range(10)]
    credits = [(1206.0 + 9 * k, 1212.0 + 9 * k, "Staff", f"スタッフ{k}") for k in range(10)]
    tail = _ass_dialogue(1296.0, 4, step=2.0, text="予告の台詞")
    lines, cues = parse_subtitle(_ass([*_ass_dialogue(0.0, 300), *karaoke, *credits, *tail]))

    bounds = episode_bounds(lines, "plain", cues)

    assert bounds.ending == _timed(301, 320)
    assert bounds.preview_start == 321


def test_a_lyric_continuation_line_is_song_but_a_speaker_label_before_the_note_stays_dialogue() -> None:
    # SRT 한 큐 = 「♪ 가사」 + 「♪ 없는 둘째 가사 줄」(엔딩 중) / 「(화자)」 + 「♪ 노래 콩트」(엔딩 뒤).
    sung = [(30.0, 35.0, "♪ 空に歌う", "", 901), (30.0, 35.0, "続きの歌詞", "", 901)]
    skit = [(0.0, 3.0, "（タロウ）", "", 902), (0.0, 3.0, "♪ 歌うぞ", "", 902), *_block(3)[1:]]
    lines, cues = _episode(skit, between=sung)

    bounds = episode_bounds(lines, "plain", cues)

    assert bounds.ending == _timed(301, 302)  # 둘째 가사 줄이 대사였다면 공백이 두 토막으로 갈린다
    assert bounds.preview_start == 303  # 노래 콩트를 여는 화자 표기 줄부터 다음 화로


@pytest.mark.parametrize(
    "case",
    ["short-file", "short-duration", "missing-time", "length-mismatch"],
    ids=["short-file", "short-duration", "missing-time", "length-mismatch"],
)
def test_files_the_timed_rule_cannot_judge_get_no_timed_ending(case: str) -> None:
    lines, cues = _episode(_block())
    if case == "short-file":
        lines, cues = _episode(_block(5), body=90)  # 98줄
    elif case == "short-duration":
        # 같은 모양(300줄·90초 공백·예고 8줄)을 581초 파일로 — 길이 조건 하나로만 걸린다.
        body = dialogue_rows(0.0, 300, step=1.6, length=1.0)
        lines, cues = timed_rows([*body, *[(569.4 + a, 569.4 + b, t) for a, b, t in _block()]])
    elif case == "missing-time":
        cues[10] = SubtitleCue(start=None, end=None)
    else:
        cues = cues[:-1]

    assert ending_from_cues(lines, cues) is None


@pytest.mark.parametrize(
    ("marker_line", "expected"),
    [(305, 301), (296, 296), (270, 301)],
    ids=["marker-inside-the-tail", "marker-just-before-the-ending", "marker-far-before-the-ending"],
)
def test_the_deferred_tail_and_a_preview_marker_take_the_earlier_start(marker_line: int, expected: int):
    lines, cues = _episode(_block())
    lines[marker_line - 1] = "次回予告"

    assert episode_bounds(lines, "plain", cues).preview_start == expected


# ── 줄거리 입력 전용: 상한을 넘는 엔딩 뒤 블록 ─────────────────────────────
def test_long_tail_ending_takes_a_song_length_silence_whose_c_part_is_beyond_the_cap() -> None:
    # 90초 공백(엔딩곡) 뒤 C파트 40줄·약 98초 — 2단계는 상한으로 버리지만 줄거리 입력은 그 뒤를 뺀다.
    lines, cues = _episode(_block(40, step=2.5, text="後日談の台詞"))

    assert ending_from_cues(lines, cues) is None
    assert long_tail_ending(lines, cues) == _timed(301, 300)
    assert long_tail_ending(lines, cues).tail_start == 301


@pytest.mark.parametrize(
    ("gap", "anchored"),
    [(79.0, False), (80.0, True)],
    ids=["79s-rejected", "80s-accepted"],
)
def test_long_tail_ending_needs_a_silence_as_long_as_an_ending_song(gap: float, anchored: bool) -> None:
    # 70초대 무대사 장면 뒤로 본편이 이어지는 거짓 기준점(실측 70–72초)을 거른다.
    lines, cues = _episode(_block(40, step=2.5, text="本編の続き"), gap=gap)

    assert (long_tail_ending(lines, cues) is not None) is anchored


def test_long_tail_ending_needs_the_ending_in_the_last_fifth_of_the_file() -> None:
    # 공백이 파일의 79% 지점에서 시작한다 — 2단계 위치 조건(72%)은 지나도 줄거리 전용 조건(80%)은 못 지난다.
    lines, cues = _episode(_block(60, step=4.0, text="本編の続き"))

    assert long_tail_ending(lines, cues) is None


def test_long_tail_ending_leaves_files_the_capped_rule_already_anchors_to_episode_bounds() -> None:
    lines, cues = _episode(_block())

    assert ending_from_cues(lines, cues) == _timed(301, 300)
    assert long_tail_ending(lines, cues) is None


def test_long_tail_ending_without_cues_or_a_candidate_is_none() -> None:
    lines, cues = timed_rows(dialogue_rows(0.0, 320))

    assert long_tail_ending(lines, cues) is None
