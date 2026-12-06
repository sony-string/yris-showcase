"""라운드 0 지적 대장 — 게시본에 무엇이 안 고쳐진 채 남았는가(문자열 대조).

실측 회귀(주술 10-07 반영 잡 Langfuse 재현): 수리 뒤 합격한 한국어 뷰 164장 중 16장이 실제로는
고쳐졌는데 미해소로 세어져 검수 신호가 켜졌다. 대조가 근접도 0.9였고, 짧은 대상의 한 음절 수정
(「고조 가 몰락에 따른 정치적 파장」→「고죠 가 …」 0.944)이 그 선을 넘었다. 판정을 「공백·문장부호를
지운 뒤 정확히 포함」으로 바꾼 뒤 16장은 풀리고, 대상이 게시본에 그대로 남은 9장은 그대로 남는다.

글자열만 보면 띄어쓰기 자체가 결함인 지적을 수리가 고쳐도 「남았다」로 읽힌다(엣지러너 「사이버
사이코」→「사이버사이코」). 그래서 라운드 0 판에서 지적받은 자리의 꼴을 찾아 게시본과 맞댄다.
"""

from __future__ import annotations

import pytest
from pipeline.materialize.finding_ledger import (
    repair_regressions,
    standing_findings,
    unresolved_findings,
)
from pipeline.materialize.harness_loop import ViewFinding


def _finding(target: str, *, section: str = "timeline") -> ViewFinding:
    return ViewFinding(criterion="translation_quality", section=section, target=target)


@pytest.mark.parametrize(
    ("target", "published"),
    [
        ("고조 가 몰락에 따른 정치적 파장", "고죠 가 몰락에 따른 정치적 파장"),
        ("고조와 죠고의 격돌", "고죠와 죠고의 격돌"),
        ("마호라가 소환과 시부야 황폐화", "마허라 소환과 시부야 황폐화"),
    ],
    ids=["clan_fall_one_syllable", "short_title_one_syllable", "summon_name_shortened"],
)
def test_unresolved_findings_one_syllable_fix_counts_as_resolved(target: str, published: str) -> None:
    view = {"timeline": [{"title": published, "description": "설명"}]}

    assert unresolved_findings([_finding(target)], view) == ()


def test_unresolved_findings_unchanged_target_stays_unresolved() -> None:
    item = _finding("고조 가 몰락에 따른 정치적 파장")
    view = {"timeline": [{"title": "고조 가 몰락에 따른 정치적 파장", "description": "설명"}]}

    assert unresolved_findings([item], view) == (item,)


@pytest.mark.parametrize(
    ("target", "published"),
    [
        ("메이메이는 고조에게서\n천만 엔을 받는다.", "메이메이는 고조에게서 천만 엔을 받는다."),
        ("메이메이는 고조에게서 천만 엔을 받는다", "메이메이는 고조에게서 천만 엔을 받는다."),
        ("메이메이는  고조에게서 천만엔을 받는다.", "메이메이는 고조에게서 천만 엔을 받는다."),
        ("허식 '자'과 그 여파", "허식 「자」과 그 여파"),
    ],
    ids=["newline_quoted_as_space", "trailing_period_dropped", "spacing_drift", "quote_marks_swapped"],
)
def test_unresolved_findings_whitespace_or_punctuation_drift_stays_unresolved(
    target: str, published: str
) -> None:
    item = _finding(target)
    view = {"timeline": [{"title": "제목", "description": published}]}

    # 노드는 라운드 0 판을 함께 넘긴다 — 수리가 손대지 않았으면 그 판이 곧 게시본이다.
    assert unresolved_findings([item], view) == (item,)
    assert unresolved_findings([item], view, original=view) == (item,)


@pytest.mark.parametrize(
    ("target", "round0", "published"),
    [
        ("사이버 사이코", "신원 미상의 사이버 사이코가 쏜다.", "신원 미상의 사이버사이코가 쏜다."),
        ("스토헤스구", "그는 스토헤스구에서 애니와 싸운다.", "그는 스토헤스 구에서 애니와 싸운다."),
        ("찢어 발겨 죽인다", "악마를 찢어 발겨 죽인다.", "악마를 찢어발겨 죽인다."),
        ("고죠 사토루", "고죠 사토루가 온다.", "고죠·사토루가 온다."),
    ],
    ids=["spacing_removed", "spacing_added", "verb_spacing_removed", "middle_dot_inserted"],
)
def test_unresolved_findings_spacing_or_punctuation_fix_counts_as_resolved(
    target: str, round0: str, published: str
) -> None:
    # 띄어쓰기·문장부호 자체가 결함인 지적 — 공백을 무시한 글자열은 같아도 지적받은 꼴이 바뀌었다.
    item = _finding(target)
    original = {"timeline": [{"title": "제목", "description": round0}]}
    view = {"timeline": [{"title": "제목", "description": published}]}

    assert unresolved_findings([item], view, original=original) == ()


def test_unresolved_findings_correct_form_elsewhere_does_not_hold_a_fixed_target() -> None:
    # 바른 꼴이 라운드 0 판의 다른 자리에 이미 있어도, 지적받은 자리의 꼴이 바뀌었으면 고쳐진 것이다.
    item = _finding("사이버 사이코")
    original = {"timeline": [{"title": "사이버사이코 습격", "description": "사이버 사이코가 쏜다."}]}
    view = {"timeline": [{"title": "사이버사이코 습격", "description": "사이버사이코가 쏜다."}]}

    assert unresolved_findings([item], view, original=original) == ()


@pytest.mark.parametrize(
    ("published", "expected_unresolved"),
    [
        ("Knight Commander [???] the Bloodred", True),
        ("Knight Commander Igris the Bloodred", False),
    ],
    ids=["leaf_untouched", "leaf_repaired"],
)
def test_unresolved_findings_misquoted_target_follows_the_leaf_it_pointed_at(
    published: str, expected_unresolved: bool
) -> None:
    # 심판이 가림 표지를 다른 낱말로 옮겨 인용했다 — 글자열로는 라운드 0 판에서도 못 찾는다.
    item = _finding("Knight Commander 및 the Bloodred", section="cast")
    original = {"cast": [{"name": "Knight Commander [???] the Bloodred", "description": "x"}]}
    view = {"cast": [{"name": published, "description": "x"}]}

    assert bool(unresolved_findings([item], view, original=original)) is expected_unresolved


def test_unresolved_findings_quote_spanning_render_fields_stays_unresolved_when_unchanged() -> None:
    # 심판 렌더는 항목 안 필드를 줄표로 잇는다 — 게시본 리프는 필드 하나씩이라 통째로는 어디에도 없다.
    item = _finding("시게모 하루타 — 우타히메에게 몰래 접근해 습격하는 주저사.", section="cast")
    view = {"cast": [{"name": "시게모 하루타", "description": "우타히메에게 몰래 접근해 습격하는 주저사."}]}

    assert unresolved_findings([item], view) == (item,)


def test_unresolved_findings_quote_spanning_render_fields_resolves_when_one_field_is_fixed() -> None:
    item = _finding("고조 사토루 — 고조 가의 당주로 최강의 주술사.", section="cast")
    view = {"cast": [{"name": "고조 사토루", "description": "고죠 가의 당주로 최강의 주술사."}]}

    assert unresolved_findings([item], view) == ()


@pytest.mark.parametrize(
    ("published", "expected_unresolved"),
    [("이야기는 계속된다…", True), ("이야기는 계속된다.", False)],
    ids=["ellipsis_left", "ellipsis_gone"],
)
def test_unresolved_findings_punctuation_only_target_uses_raw_containment(
    published: str, expected_unresolved: bool
) -> None:
    item = _finding("…")
    view = {"timeline": [{"title": "제목", "description": published}]}

    assert bool(unresolved_findings([item], view)) is expected_unresolved


def test_unresolved_findings_near_identical_keeps_the_adoption_threshold() -> None:
    # 채택 판정은 종전 근접도를 그대로 쓴다 — 바꾸면 게시본이 바뀌므로 신호 판정과 분리해 둔다.
    item = _finding("고조 가 몰락에 따른 정치적 파장")
    view = {"timeline": [{"title": "고죠 가 몰락에 따른 정치적 파장", "description": "설명"}]}

    assert unresolved_findings([item], view, near_identical=True) == (item,)


def test_unresolved_findings_restated_in_final_round_stays_unresolved_after_a_fix() -> None:
    item = _finding("고조 가 몰락에 따른 정치적 파장")
    restated = _finding("고죠 가 몰락에 따른 정치적 파장")
    view = {"timeline": [{"title": "고죠 가 몰락에 따른 정치적 파장", "description": "설명"}]}

    assert unresolved_findings([item], view, final=[restated]) == (item,)


def test_standing_findings_target_absent_from_the_published_view_is_not_standing() -> None:
    gone = _finding("고조를 기다리는 저주들의 긴 행렬과 그 끝")
    left = _finding("주술고전의 교장", section="world")
    view = {
        "timeline": [{"title": "시부야에 내려앉은 장막", "description": "설명"}],
        "world": "도쿄 주술고전의 교장",
    }

    assert standing_findings([gone, left], view) == (left,)


@pytest.mark.parametrize(
    "target",
    ["주술고전의\n교장", "주술 고전의 교장", "도쿄 주술고전에 교장 야가 마사미치"],
    ids=["newline_drift", "spacing_drift", "one_letter_misquote"],
)
def test_standing_findings_drifted_quote_of_the_published_view_is_standing(target: str) -> None:
    # 마지막 라운드는 게시본 자체를 보고 지적했다 — 인용이 흔들려도 그 판의 글이다.
    item = _finding(target, section="world")
    view = {"world": "도쿄 주술고전의 교장 야가 마사미치"}

    assert standing_findings([item], view) == (item,)


def test_repair_regressions_one_syllable_variant_of_the_original_is_not_planted() -> None:
    # 회귀 판별자(채택 축)는 종전 근접도 그대로다 — 원본 문장의 한 음절 변형은 수리가 심은 것이 아니다.
    original = {"timeline": [{"title": "고조 가 몰락에 따른 정치적 파장", "description": "설명"}]}
    variant = _finding("고죠 가 몰락에 따른 정치적 파장")

    assert repair_regressions([variant], original) == ()
