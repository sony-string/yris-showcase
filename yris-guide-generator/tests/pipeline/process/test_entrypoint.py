"""로스터 진입점 후보 체인 — KO→romaji→english 순서·native 제외·결측/중복 정리."""

from __future__ import annotations

from pipeline.process.entrypoint import entrypoint_candidates
from pipeline.process.ports import AnimeTitles


def test_candidates_follow_ko_then_romaji_then_english_order() -> None:
    """체인 순서 고정 — KO 문서명이 1순위고 romaji·english가 그 폴백이다."""
    titles = AnimeTitles(title_ko="주술회전", title_romaji="Jujutsu Kaisen", title_english="JJK")
    assert [(c.field, c.value) for c in entrypoint_candidates(titles)] == [
        ("title_ko", "주술회전"),
        ("title_romaji", "Jujutsu Kaisen"),
        ("title_english", "JJK"),
    ]


def test_native_title_never_enters_the_chain() -> None:
    """native(일어 원제)는 후보가 아니다 — ko.wikipedia 리다이렉트 실효가 낮아 호출만 는다.

    포트가 native를 아예 노출하지 않으므로 필드를 추가로 넘겨도 후보가 되지 않는다.
    """
    candidates = entrypoint_candidates(AnimeTitles(title_romaji="Jujutsu Kaisen"))
    assert [c.value for c in candidates] == ["Jujutsu Kaisen"]
    assert all(c.field != "title_native" for c in candidates)


def test_missing_titles_shrink_the_chain_without_error() -> None:
    """KO 미확보 작품은 romaji부터 시작한다(미확보는 후보 결손이지 실패가 아니다)."""
    titles = AnimeTitles(title_ko=None, title_romaji="Jujutsu Kaisen", title_english=None)
    assert [c.field for c in entrypoint_candidates(titles)] == ["title_romaji"]


def test_blank_and_duplicate_values_are_dropped() -> None:
    """공백 후보·같은 문자열 중복은 뺀다 — 같은 조회를 두 번 하면 결과는 같고 외부 호출만 배가 된다."""
    titles = AnimeTitles(title_ko="   ", title_romaji="Jujutsu Kaisen", title_english="Jujutsu Kaisen")
    assert [(c.field, c.value) for c in entrypoint_candidates(titles)] == [
        ("title_romaji", "Jujutsu Kaisen")
    ]


def test_absent_meta_yields_no_candidates() -> None:
    """메타 미수집(작품 행 없음) = 후보 0 — 유도 불가(음차 유지 + 수기 강등 경로)."""
    assert entrypoint_candidates(None) == ()
    assert entrypoint_candidates(AnimeTitles()) == ()


def test_native_axis_is_not_reachable_from_the_chain() -> None:
    """native 제외는 **구조로** 보장된다 — 순서 상수에도, 포트 표면에도 native가 없다.

    native 값을 주지 않는 입력만으로는 "제외"가 검증되지 않는다(필드를 추가하고 체인 맨 앞에 놓아도
    그 입력에서는 결과가 같다). 두 축을 직접 단정해 그 변조를 붙잡는다.
    """
    from pipeline.process.entrypoint import CANDIDATE_ORDER

    assert CANDIDATE_ORDER == ("title_ko", "title_romaji", "title_english")
    assert not hasattr(AnimeTitles(), "title_native")
