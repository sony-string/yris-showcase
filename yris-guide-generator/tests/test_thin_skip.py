"""위키 줄거리 부실 건너뛰기 규칙(`pipeline.collect.thin_skip`) — 순수 함수.

척도는 자막 원천 판정과 같은 `plot_basis.english_chars`(일본어·자리표시 줄을 뺀 영어 글자 수)이고,
1,500자 미만이 부실이다. 처음 부실한 회차부터 후보 끝까지를 내되, 이미 추출된 회차는 빼지 않는다.
"""

from __future__ import annotations

from pipeline.collect.plot_basis import english_chars
from pipeline.collect.thin_skip import THIN_PLOT_SKIP_CHARS, ThinPlotSkip, find_thin_skip


def _read(plots: dict[int, str | None]):
    """회차 → 줄거리 본문(지정 없으면 기준을 넉넉히 넘는 본문). 불린 회차를 순서대로 적는다."""
    asked: list[int] = []

    def read(ordinal: int) -> str | None:
        asked.append(ordinal)
        return plots.get(ordinal, "a" * 3000)

    return read, asked


def test_the_first_thin_episode_starts_a_skip_that_runs_to_the_last_candidate() -> None:
    read, asked = _read({4: "a" * 120, 5: "a" * 3000})
    skip = find_thin_skip([1, 2, 3, 4, 5, 6], extracted=frozenset(), read=read)
    assert skip == ThinPlotSkip(
        first=4, ordinals=(4, 5, 6), first_chars=120, first_plot_empty=False, threshold=1500
    )
    assert skip.last == 6
    assert asked == [1, 2, 3, 4]  # 처음 부실한 회차 뒤는 재지 않는다


def test_extracted_episodes_are_neither_measured_nor_skip_starters() -> None:
    read, asked = _read({2: "", 3: ""})
    skip = find_thin_skip([1, 2, 3, 4], extracted={1, 2}, read=read)
    assert skip is not None
    assert (skip.first, skip.last) == (3, 4)
    assert asked == [3]


def test_extracted_episodes_after_the_first_thin_one_are_kept_not_skipped() -> None:
    read, asked = _read({3: "a" * 200})
    skip = find_thin_skip([1, 2, 3, 4, 5, 6, 7, 8], extracted={1, 2, 4, 5, 6}, read=read)
    assert skip is not None
    assert skip.ordinals == (3, 7, 8)
    assert skip.kept == (4, 5, 6)
    assert asked == [3]  # 처음 부실한 회차 뒤는 추출 여부와 무관하게 재지 않는다
    assert skip.notice == "Fandom 내용이 부실해 3화, 7~8화를 건너뛰었다"
    assert skip.as_detail()["count"] == 3
    assert skip.as_detail()["kept_extracted"] == [4, 5, 6]


def test_an_empty_plot_is_told_apart_from_a_short_one() -> None:
    read, _ = _read({2: "  \n"})
    empty = find_thin_skip([1, 2, 3], extracted=frozenset(), read=read)
    read, _ = _read({2: "To be added."})
    placeholder = find_thin_skip([1, 2, 3], extracted=frozenset(), read=read)
    assert empty is not None and placeholder is not None
    assert (empty.first_chars, empty.first_plot_empty) == (0, True)
    # 자리표시 줄만 있어도 영어 글자 수는 0이지만, 줄거리 절은 있다(파싱이 깨진 것과 다르다).
    assert (placeholder.first_chars, placeholder.first_plot_empty) == (0, False)
    assert empty.as_detail()["first_plot_empty"] is True


def test_an_unreadable_episode_is_not_judged() -> None:
    read, _ = _read({2: None})
    assert find_thin_skip([1, 2, 3], extracted=frozenset(), read=read) is None


def test_the_threshold_is_exclusive() -> None:
    read, _ = _read({2: "a" * THIN_PLOT_SKIP_CHARS})
    assert find_thin_skip([1, 2, 3], extracted=frozenset(), read=read) is None
    read, _ = _read({2: "a" * (THIN_PLOT_SKIP_CHARS - 1)})
    assert find_thin_skip([1, 2, 3], extracted=frozenset(), read=read) is not None


def test_a_non_positive_threshold_turns_the_rule_off() -> None:
    read, asked = _read({1: ""})
    assert find_thin_skip([1, 2], extracted=frozenset(), read=read, threshold=0) is None
    assert asked == []


def test_the_notice_names_a_span_or_a_single_episode() -> None:
    span = ThinPlotSkip(
        first=6, ordinals=tuple(range(6, 24)), first_chars=104, first_plot_empty=False, threshold=1500
    )
    single = ThinPlotSkip(first=12, ordinals=(12,), first_chars=0, first_plot_empty=True, threshold=1500)
    assert span.notice == "Fandom 내용이 부실해 6~23화를 건너뛰었다"
    assert single.notice == "Fandom 내용이 부실해 12화를 건너뛰었다"
    assert span.as_detail()["count"] == 18


def test_the_notice_breaks_a_span_only_where_a_kept_episode_sits() -> None:
    # 축 번호의 구멍(9 없음)은 덩어리를 끊지 않는다 — 그 사이에 이번 잡이 처리하는 회차가 없다.
    skip = ThinPlotSkip(
        first=5,
        ordinals=(5, 8, 10, 11),
        first_chars=0,
        first_plot_empty=True,
        threshold=1500,
        kept=(6, 7),
    )
    assert skip.spans() == ((5, 5), (8, 11))
    assert skip.notice == "Fandom 내용이 부실해 5화, 8~11화를 건너뛰었다"


def test_placeholder_lines_and_japanese_text_do_not_count_toward_the_measure() -> None:
    placeholder = "\n".join(["To be added.", "TBA", "Coming soon"] * 100)
    assert english_chars(placeholder) == 0
    teaser = "怪獣8号、ついに防衛隊の入隊試験へ！" * 120 + "\nKafka faces the exam."
    assert len(teaser) > THIN_PLOT_SKIP_CHARS
    assert english_chars(teaser) < 300
