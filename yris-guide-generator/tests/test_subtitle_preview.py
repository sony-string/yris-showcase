"""차회 예고 구간 식별 — 꼬리 구간 표지·앵커 판정.

대상: `pipeline.subtitle.preview`. 실검수에서 3화 자막 마지막 구간의 예고 대사가 3화 사실로 적재된
실측이 재현 기준이다(그 라인의 이름이 3화 컷오프 안의 근거가 됐다). 결정적(LLM 무관여).
"""

from __future__ import annotations

from pipeline.subtitle.preview import anchors_in_preview, preview_start_line


def _episode_lines(*, tail: str) -> list[str]:
    """본편 대사 40줄 + 꼬리 1줄(예고 표지 자리)."""
    return [f"본편 대사 {i}" for i in range(1, 41)] + [tail]


def _place(total: int, placed: dict[int, str]) -> list[str]:
    """total줄 자막 — placed(줄 번호 → 줄)만 그 자리에 두고 나머지는 본편 대사로 채운다."""
    return [placed.get(number, f"本編の台詞その{number}") for number in range(1, total + 1)]


def test_preview_marker_in_the_tail_opens_the_preview_range() -> None:
    lines = _episode_lines(tail="次回予告 다음 이야기")
    assert preview_start_line(lines) == 41


def test_preview_marker_in_the_body_is_ordinary_dialogue() -> None:
    """등장인물이 '예고'를 입에 담는 것과 예고 구간은 다르다 — 위치가 함께 서야 한다."""
    lines = ["예고편을 봤어?", *[f"본편 대사 {i}" for i in range(1, 41)]]
    assert preview_start_line(lines) is None


def test_no_marker_means_no_preview_range() -> None:
    """표지를 못 찾으면 자르지 않는다 — 임의 절단은 본편 사실을 잃는다."""
    assert preview_start_line(_episode_lines(tail="본편 마지막 대사")) is None
    assert preview_start_line([]) is None


def test_marker_matching_ignores_spacing_and_punctuation() -> None:
    assert preview_start_line(_episode_lines(tail="다음 화!")) == 41
    assert preview_start_line(_episode_lines(tail="Next Episode:")) == 41


def test_any_anchor_inside_the_preview_marks_the_fact() -> None:
    """근거 일부가 예고면 그 사실은 이미 다음 화 것이다 — 넓게 잡는 쪽이 과차단 방향이다."""
    assert anchors_in_preview((509,), 500) is True
    assert anchors_in_preview((12, 509), 500) is True
    assert anchors_in_preview((12, 40), 500) is False


def test_anchors_are_not_preview_when_no_range_was_found() -> None:
    assert anchors_in_preview((509,), None) is False
    assert anchors_in_preview((), 500) is False


# ── 예고 시작(엔딩 기준점이 있을 때) ────────────────────────────────
def test_a_marker_after_the_ending_start_opens_the_preview_even_outside_the_tail() -> None:
    lines = _place(100, {80: "次回予告"})

    assert preview_start_line(lines) is None  # 꼬리 15% 밖이라 종전 규칙은 못 잡는다
    assert preview_start_line(lines, ending_start=72) == 80


def test_a_tail_marker_shortly_before_the_ending_is_a_preview() -> None:
    # 예고를 엔딩 앞에 두는 작품 — 엔딩 시작보다 max(15줄, 5%) 이내로 앞선 꼬리 표지는 예고로 받는다.
    lines = _place(100, {86: "次回予告"})

    assert preview_start_line(lines, ending_start=95) == 86


def test_a_tail_marker_far_before_the_ending_is_dialogue_not_a_preview() -> None:
    # 본편 마지막 장면의 대사가 표지 낱말을 품는다 — 꼬리 안이라도 엔딩보다 한참 앞이면 본편이다.
    lines = _place(400, {345: "犯人から予告状が届いた"})

    assert preview_start_line(lines) == 345  # 종전 규칙은 예고로 잘랐다
    assert preview_start_line(lines, ending_start=380) is None


def test_the_first_qualifying_marker_wins_over_an_earlier_dialogue_marker() -> None:
    lines = _place(400, {345: "犯人から予告状が届いた", 385: "次回予告"})

    assert preview_start_line(lines, ending_start=380) == 385


def test_a_marker_before_the_tail_is_not_a_preview_even_close_to_the_ending() -> None:
    lines = _place(100, {75: "次回予告"})

    assert preview_start_line(lines, ending_start=80) is None


def test_the_near_ending_reach_grows_with_the_file_length() -> None:
    # 폭은 max(15줄, 전체의 5%) — 1000줄이면 50줄이다.
    lines = _place(1000, {900: "次回予告"})

    assert preview_start_line(lines, ending_start=950) == 900
    assert preview_start_line(lines, ending_start=951) is None
