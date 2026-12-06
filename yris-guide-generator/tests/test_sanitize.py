"""살균 — 명시적 미래 회차 참조 결정적 드롭(문장 단위·앵커 보존·보수 드롭).

케이스 5(S×E× 3튜플 환산 사전식 비교)·6(환산 불가 보수 드롭)·11(과거 회상 유지). 회귀 방어
(숫자만 비교 아님) + forward-vocab 미사용.
"""

from __future__ import annotations

import pytest
from pipeline.collect.sanitize import (
    DROP_FUTURE_REF,
    DROP_UNCONVERTIBLE,
    sanitize,
)

# (season, in_season_no) → 통산 매핑. S3E2 = 통산 39, S1E1 = 통산 1 등(단조).
AXIS_MAP = {
    (1, 1): 1,
    (1, 12): 12,
    (2, 5): 29,
    (3, 1): 38,
    (3, 2): 39,
}


def test_sanitize_drops_season_local_future_reference_via_three_tuple() -> None:
    """케이스 5 — S3E2(통산 39 > M=30)는 3튜플 환산 후 사전식 비교로 드롭(숫자 2만 비교 아님)."""
    prose = "\n".join(
        [
            "Yuji trains hard this week.",  # 참조 없음 → 유지(line 1)
            "Later in S3E2, the truth is revealed.",  # 통산 39 > 30 → 드롭(line 2)
            "The mission continues.",  # 유지(line 3)
        ]
    )
    result = sanitize(prose, ordinal_m=30, axis_map=AXIS_MAP)
    assert [s.line for s in result.sentences] == [1, 3]  # 생존 문장 앵커 보존(2 드롭)
    assert len(result.dropped) == 1
    assert result.dropped[0].reason == DROP_FUTURE_REF
    assert result.dropped[0].line == 2


def test_sanitize_keeps_past_flashback_reference() -> None:
    """케이스 11 — Episode 12(통산 12 ≤ M=30)는 과거·현재 회상이라 유지(드롭 안 함)."""
    prose = "\n".join(
        [
            "As shown in Episode 12, the curse first appeared.",  # 통산 12 ≤ 30 → 유지
            "Now the battle escalates.",
        ]
    )
    result = sanitize(prose, ordinal_m=30, axis_map=AXIS_MAP)
    assert [s.line for s in result.sentences] == [1, 2]  # 둘 다 유지
    assert result.dropped == ()


def test_sanitize_conservatively_drops_unconvertible_future_phrase() -> None:
    """케이스 6 — "in the next season" 등 환산 불가 문장은 문장 단위 보수 드롭 + 마커(광역 드롭 아님)."""
    prose = "\n".join(
        [
            "The arc concludes here.",  # 유지
            "This thread will pay off in the next season.",  # 환산 불가 → 보수 드롭
            "Everyone celebrates.",  # 유지(같은 문단이어도 광역 드롭 안 함)
        ]
    )
    result = sanitize(prose, ordinal_m=30, axis_map=AXIS_MAP)
    assert [s.line for s in result.sentences] == [1, 3]  # 문장 단위 — 문단 광역 드롭 아님
    assert len(result.dropped) == 1
    assert result.dropped[0].reason == DROP_UNCONVERTIBLE


def test_sanitize_drops_unconvertible_when_season_episode_absent_from_axis() -> None:
    """케이스 6(경계) — S9E9처럼 축에 없는 시즌·화 조합은 환산 불가 → 보수 드롭(≤M 증명 불가)."""
    prose = "The finale ties into S9E9."
    result = sanitize(prose, ordinal_m=30, axis_map=AXIS_MAP)
    assert result.sentences == ()
    assert result.dropped[0].reason == DROP_UNCONVERTIBLE


def test_sanitize_bare_episode_ref_over_m_is_future_dropped() -> None:
    """케이스 5(경계) — Episode N은 방영 번호 직참조. N > M이면 미래 참조 드롭."""
    prose = "The war escalates in Episode 45."
    result = sanitize(prose, ordinal_m=30, axis_map=AXIS_MAP)
    assert result.sentences == ()
    assert result.dropped[0].reason == DROP_FUTURE_REF


@pytest.mark.parametrize(
    "sentence",
    [
        "This foreshadows Season 3, Episode 2.",
        "It all happens in Season 3 Episode 2.",
        "Revealed in S3 Episode 2 much later.",
        "Set up for Season 3 Ep. 2.",
        "Hinted at in S3E2.",
    ],
    ids=["season_comma_episode", "season_episode", "s_num_episode", "season_ep_dot", "compact"],
)
def test_sanitize_drops_spelled_out_season_local_future_reference(sentence: str) -> None:
    """케이스 5(회귀) — 서술형 시즌 참조(Season 3 Episode 2 등)도 3튜플 환산해 드롭.

    시즌 토큰을 버리고 숫자(2)만 절대 통산으로 비교하면 2 ≤ 30이라 살아남는다(PoC 버그). (3,2)→39 > 30
    환산으로 반드시 드롭돼야 한다 — 스포일러 누출 방어.
    """
    result = sanitize(sentence, ordinal_m=30, axis_map=AXIS_MAP)
    assert result.sentences == ()  # 미래 참조 → 드롭(숫자 2만 비교였다면 유지됐을 것)
    assert result.dropped[0].reason == DROP_FUTURE_REF


@pytest.mark.parametrize(
    "sentence",
    [
        "It happens in Episode 2 of Season 3.",  # 어순 역전(회차-먼저) — 결함 1
        "Foreshadowed in Episode 2 of Season Three.",  # 어순 역전 + 단어형 시즌 — 결함 1·3
        "Marked as 3x02 by fans.",  # SxEE 팬 표기 — 결함 3
        "This is Season Three, Episode 2.",  # 단어형 시즌 — 결함 3
    ],
    ids=["episode_of_season", "episode_of_season_word", "sxee_3x02", "season_word_episode"],
)
def test_sanitize_drops_reversed_and_variant_season_forms(sentence: str) -> None:
    """결함 1·3 — 어순 역전(Episode N of Season M)·단어형 시즌·SxEE(3x02) 전부 3튜플 환산해 드롭.

    미탐 시 _EPISODE_N이 숫자 2만 절대 통산으로 해석해 2 ≤ 30으로 살아남는다(게이팅 회귀 누출). (3,2)→39 > 30.
    """
    result = sanitize(sentence, ordinal_m=30, axis_map=AXIS_MAP)
    assert result.sentences == ()
    assert result.dropped[0].reason == DROP_FUTURE_REF


@pytest.mark.parametrize(
    "sentence",
    [
        "This pays off in Episodes 40 and 41.",  # 복수·나열 — 결함 2
        "Covered across episodes 45 to 48.",  # 범위(to) — 결함 2
        "See Episode 40-45 for the arc.",  # 범위(하이픈) — 결함 2
        "Detailed in Eps 45.",  # 축약(Eps) — 결함 2
    ],
    ids=["plural_and", "range_to", "range_hyphen", "abbrev_eps"],
)
def test_sanitize_drops_plural_range_abbreviated_bare_episodes(sentence: str) -> None:
    """결함 2 — 복수·범위·축약형 회차 참조도 탐지·드롭(범위는 최댓값 기준 — 40~48 전부 > M=30)."""
    result = sanitize(sentence, ordinal_m=30, axis_map=AXIS_MAP)
    assert result.sentences == ()
    assert result.dropped[0].reason == DROP_FUTURE_REF


def test_sanitize_range_crossing_m_drops_on_max() -> None:
    """결함 2 — 범위가 M을 걸치면(28~32, M=30) 최댓값 32 > 30 기준으로 보수 드롭."""
    result = sanitize("Spanning Episodes 28 to 32.", ordinal_m=30, axis_map=AXIS_MAP)
    assert result.sentences == ()
    assert result.dropped[0].reason == DROP_FUTURE_REF


def test_sanitize_tokenizes_sentences_and_drops_only_the_future_one_in_a_line() -> None:
    """결함 4 — 한 물리 줄에 여러 문장이면 미래 참조 1문장만 드롭(문단 광역 드롭 금지)."""
    line = "The present battle rages on. In Episode 99 the hero dies. Everyone regroups afterward."
    result = sanitize(line, ordinal_m=30, axis_map=AXIS_MAP)
    assert result.text == "The present battle rages on.\nEveryone regroups afterward."  # 중간 문장만 드롭
    assert len(result.dropped) == 1
    assert result.anchors == (1, 1)  # 두 생존 문장은 같은 물리 줄(앵커 보존)


def test_sanitize_tokenizer_protects_abbreviation_period() -> None:
    """결함 4(경계) — 'Ep. 45' 같은 약어 마침표를 문장 경계로 오인하지 않는다(참조 온전 유지)."""
    # Ep. 45(통산 45 > 30) 미래 참조가 온전히 한 문장으로 판정돼 드롭돼야 한다(경계 오판 시 참조 파손).
    result = sanitize("The villain returns in Ep. 45. The town celebrates.", ordinal_m=30, axis_map=AXIS_MAP)
    assert result.text == "The town celebrates."  # 미래 문장만 드롭
    assert len(result.dropped) == 1


def test_sanitize_bare_episode_number_without_season_stays_absolute() -> None:
    """케이스 11(경계) — 시즌 토큰 없는 'Episode 12'는 통산 직참조(12 ≤ 30) 유지 — 서술형 수정이 회귀 없음."""
    result = sanitize("As shown in Episode 12, ...", ordinal_m=30, axis_map=AXIS_MAP)
    assert len(result.sentences) == 1
    assert result.dropped == ()


def test_sanitize_keeps_past_season_local_reference() -> None:
    """살균 — 과거 S×E×(S1E1=통산 1 ≤ M)는 유지(사전식 비교의 과거 방향)."""
    prose = "Back in S1E1, the story began."
    result = sanitize(prose, ordinal_m=30, axis_map=AXIS_MAP)
    assert len(result.sentences) == 1
    assert result.dropped == ()


def test_sanitize_preserves_original_line_anchors_of_survivors() -> None:
    """살균 — 생존 문장의 줄번호 앵커는 원래 줄번호 그대로 보존(인용 앵커)."""
    prose = "\n".join(["keep one", "In Episode 99 the villain wins.", "keep three", "keep four"])
    result = sanitize(prose, ordinal_m=30, axis_map=AXIS_MAP)
    assert result.anchors == (1, 3, 4)  # 2번 줄 드롭, 나머지 원래 앵커 유지
