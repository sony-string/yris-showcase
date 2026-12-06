"""회차 줄거리 원천 판정 규칙(`pipeline.collect.plot_basis`) — 순수 함수·레코드·추출 관문.

판정 척도는 위키 줄거리에서 일본어와 자리표시 줄을 뺀 영어 글자 수이고, 1,500자 미만이 자막 원천이다.
예고문은 원문 일본어와 영어 번역을 함께 싣는 경우가 많아 일본어를 세면 같은 예고문이 두 배로 잡히고,
자리표시(「To be added」)를 세면 빈 절이 본문처럼 보인다.
"""

from __future__ import annotations

import pytest
from pipeline.collect.plot_basis import (
    ISOLATION_SUBTITLE_SYNOPSIS_UNAVAILABLE,
    PLOT_BASIS_SUBTITLE,
    PLOT_BASIS_WIKI,
    REASON_ALREADY_EXTRACTED,
    REASON_FORCED_SUBTITLE,
    REASON_THIN_WIKI_PLOT,
    REASON_WIKI_PLOT_SUFFICIENT,
    THIN_WIKI_PLOT_CHARS,
    PlotBasisDecision,
    PlotBasisSourceGate,
    decide,
    english_chars,
    english_text,
    is_placeholder_line,
    subtitle_ordinals,
)
from pipeline.collect.store import InMemoryCollectStore

def _decision(**overrides) -> PlotBasisDecision:
    values = {
        "anime_id": 7,
        "episode_ordinal": 3,
        "basis": PLOT_BASIS_SUBTITLE,
        "reason": REASON_THIN_WIKI_PLOT,
        "wiki_english_chars": 120,
        "threshold_chars": THIN_WIKI_PLOT_CHARS,
    }
    values.update(overrides)
    return PlotBasisDecision(**values)


# ── 척도 ─────────────────────────────────────────────────────────────
def test_english_text_drops_japanese_and_the_brackets_it_leaves_empty() -> None:
    text = english_text("Yomi no Tsugai (黄泉のツガイ) begins.\n次回予告「テスト」\n「Next」 time")
    assert text == "Yomi no Tsugai begins.\nNext time"


def test_english_text_keeps_quotes_that_were_already_adjacent() -> None:
    """일본어를 걷어 낸 자리만 담던 짝을 지운다 — 원래 이어 붙은 따옴표 둘은 빈 짝이 아니다."""
    assert english_text('He said "Go" "Now".') == 'He said "Go" "Now".'


def test_english_text_drops_hangul_and_fullwidth_forms_too() -> None:
    assert english_text("Denji 덴지 ＡＢＣ fights.") == "Denji fights."


@pytest.mark.parametrize(
    "line",
    ["To be added.", "TBA", "Coming soon!", "No summary yet.", "Plot needed", "This is a stub."],
    ids=["to-be-added", "tba", "coming-soon", "no-summary-yet", "plot-needed", "stub"],
)
def test_short_placeholder_lines_are_not_counted(line: str) -> None:
    assert is_placeholder_line(line)
    assert english_chars(f"{line}\nKafka wakes up.") == len("Kafka wakes up.")


@pytest.mark.parametrize(
    "line",
    [
        "Denji is stubborn about the plan.",
        "The ceremony that was to be added to the festival schedule turns into a massacre of kaiju.",
    ],
    ids=["word-inside-another-word", "long-line-with-the-phrase"],
)
def test_prose_that_merely_contains_a_placeholder_word_is_counted(line: str) -> None:
    assert not is_placeholder_line(line)
    assert english_chars(line) == len(line)


def test_english_chars_counts_a_line_break_as_one_and_folds_space_runs() -> None:
    assert english_chars("  A   b \n\n c  ") == len("A b\nc")


# ── 판정 ─────────────────────────────────────────────────────────────
def test_decide_puts_the_threshold_on_the_wiki_side() -> None:
    """기준 **미만**이 자막 원천이다 — 정확히 1,500자는 위키."""
    assert decide("x" * (THIN_WIKI_PLOT_CHARS - 1), already_extracted=False) == (
        PLOT_BASIS_SUBTITLE,
        REASON_THIN_WIKI_PLOT,
        THIN_WIKI_PLOT_CHARS - 1,
    )
    assert decide("x" * THIN_WIKI_PLOT_CHARS, already_extracted=False)[:2] == (
        PLOT_BASIS_WIKI,
        REASON_WIKI_PLOT_SUFFICIENT,
    )


def test_decide_sends_an_empty_wiki_plot_to_subtitles() -> None:
    assert decide("", already_extracted=False) == (PLOT_BASIS_SUBTITLE, REASON_THIN_WIKI_PLOT, 0)


def test_decide_keeps_an_already_extracted_episode_on_the_wiki_however_thin() -> None:
    """그 회차의 delta가 위키 글에서 나왔다 — 원천을 바꾸면 하류가 delta와 다른 글을 근거로 읽는다."""
    assert decide("", already_extracted=True) == (PLOT_BASIS_WIKI, REASON_ALREADY_EXTRACTED, 0)


def test_decide_sends_a_forced_episode_to_subtitles_however_long_its_wiki_plot() -> None:
    """파일럿 비교 — 위키 줄거리가 충분한 회차도 사람이 지정하면 자막 원천이고, 사유가 따로 남는다."""
    full = "Kafka " * 400

    assert decide(full, already_extracted=False, forced=True) == (
        PLOT_BASIS_SUBTITLE, REASON_FORCED_SUBTITLE, len(full.strip())
    )
    # 이미 추출된 회차는 지정해도 위키다 — 그 delta가 위키 글에서 나왔다.
    extracted = decide(full, already_extracted=True, forced=True)
    assert extracted[:2] == (PLOT_BASIS_WIKI, REASON_ALREADY_EXTRACTED)


def test_a_forced_decision_is_a_valid_subtitle_record_and_not_a_wiki_one() -> None:
    assert _decision(reason=REASON_FORCED_SUBTITLE, wiki_english_chars=3000).basis == PLOT_BASIS_SUBTITLE
    with pytest.raises(ValueError):
        _decision(basis=PLOT_BASIS_WIKI, reason=REASON_FORCED_SUBTITLE)


def test_decide_does_not_let_japanese_push_a_teaser_over_the_threshold() -> None:
    """영어 900자 + 일본어 원문 900자 — 일본어까지 세면 기준을 넘어 예고문이 위키 원천이 된다."""
    teaser = ("Kafka " * 150).strip() + "\n" + "怪獣" * 450
    assert len(teaser) >= THIN_WIKI_PLOT_CHARS
    assert decide(teaser, already_extracted=False)[0] == PLOT_BASIS_SUBTITLE


# ── 레코드 ───────────────────────────────────────────────────────────
@pytest.mark.parametrize(
    "overrides",
    [
        {"basis": "fandom"},
        {"reason": "manual"},
        {"basis": PLOT_BASIS_WIKI, "reason": REASON_THIN_WIKI_PLOT},
        {"basis": PLOT_BASIS_SUBTITLE, "reason": REASON_ALREADY_EXTRACTED},
        {"wiki_english_chars": -1},
    ],
    ids=["basis-outside-vocabulary", "reason-outside-vocabulary", "wiki-with-thin-reason",
         "subtitle-with-extracted-reason", "negative-count"],
)
def test_decision_record_rejects_what_the_schema_would_reject(overrides: dict) -> None:
    with pytest.raises(ValueError):
        _decision(**overrides)


def test_subtitle_ordinals_picks_only_subtitle_episodes() -> None:
    assert subtitle_ordinals({1: PLOT_BASIS_WIKI, 2: PLOT_BASIS_SUBTITLE, 5: PLOT_BASIS_SUBTITLE}) == {2, 5}


# ── 저장(인메모리 기판) ───────────────────────────────────────────────
def test_record_plot_basis_keeps_the_first_decision_and_returns_it() -> None:
    """두 번째 판정은 앉지 않는다 — 호출자는 저장된 쪽(첫 판정)을 받아 그대로 진행한다."""
    store = InMemoryCollectStore()
    first = store.record_plot_basis(_decision())
    second = store.record_plot_basis(
        _decision(basis=PLOT_BASIS_WIKI, reason=REASON_WIKI_PLOT_SUFFICIENT, wiki_english_chars=4000)
    )
    assert second == first
    assert first.decided_at is not None  # 저장소가 스탬프를 찍는다
    assert store.plot_basis(7) == {3: PLOT_BASIS_SUBTITLE}


def test_purging_an_episode_drops_its_decision_with_the_other_outputs() -> None:
    """특별편 소급 정리 — 없어진 좌표의 판정이 남으면 나중에 그 번호에 앉은 회차가 남의 판정을 받는다."""
    store = InMemoryCollectStore()
    store.record_plot_basis(_decision(episode_ordinal=0))
    store.purge_episode(7, 0)
    assert store.get_plot_basis(7, 0) is None


# ── 추출 관문 ─────────────────────────────────────────────────────────
def test_source_gate_names_the_reason_only_for_subtitle_episodes() -> None:
    store = InMemoryCollectStore()
    store.record_plot_basis(_decision(episode_ordinal=2))
    store.record_plot_basis(
        _decision(episode_ordinal=1, basis=PLOT_BASIS_WIKI, reason=REASON_WIKI_PLOT_SUFFICIENT)
    )
    gate = PlotBasisSourceGate(store)
    assert gate.unavailable_reason(7, 2) == ISOLATION_SUBTITLE_SYNOPSIS_UNAVAILABLE
    assert gate.unavailable_reason(7, 1) is None
    assert gate.unavailable_reason(7, 9) is None  # 판정 없음 = 위키 원천
