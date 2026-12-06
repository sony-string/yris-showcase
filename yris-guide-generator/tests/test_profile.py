"""위키 프로파일 병합 보호 — 사람 검수분을 재수집이 파괴하지 못한다.

케이스 20(프로파일 병합 보호)..
"""

from __future__ import annotations

from pipeline.collect.profile import WikiProfile, learnable_plot_headings, merge_profile


def test_merge_creates_new_profile_when_absent() -> None:
    """기존 프로파일 없음 → 학습분으로 신규 생성(비검수)."""
    profile = merge_profile(None, ("Plot", "Summary"), anime_id=101)
    assert profile.plot_headings == ("Plot", "Summary")
    assert not profile.human_reviewed


def test_merge_preserves_human_reviewed_profile_and_appends_new_headings() -> None:
    """케이스 20 — 사람 검수 프로파일 재수집: 검수분 미파괴(병합 전용), 신규 헤딩만 추가."""
    existing = WikiProfile(anime_id=101, plot_headings=("Curated Plot",), human_reviewed=True)
    merged = merge_profile(existing, ("Curated Plot", "New Machine Heading"), anime_id=101)
    assert merged.human_reviewed  # 사람 검수 플래그 보존
    assert merged.plot_headings == ("Curated Plot", "New Machine Heading")  # 기존 보존 + 신규 추가


def test_merge_does_not_relearn_without_explicit_option() -> None:
    """케이스 20 — 재학습(덮어쓰기)은 명시 옵션 뒤에서만. 기본은 병합 전용(파괴 금지)."""
    existing = WikiProfile(anime_id=101, plot_headings=("Human Heading",), human_reviewed=True)
    merged = merge_profile(existing, ("Totally Different",), anime_id=101)
    assert "Human Heading" in merged.plot_headings  # 사람 검수분 미파괴


def test_relearn_option_overwrites_and_downgrades_review_flag() -> None:
    """케이스 20(경계) — 명시 재학습 옵션 시 덮어쓰기 + human_reviewed 강등(재검수 필요)."""
    existing = WikiProfile(anime_id=101, plot_headings=("Old",), human_reviewed=True)
    merged = merge_profile(existing, ("Fresh",), anime_id=101, relearn=True)
    assert merged.plot_headings == ("Fresh",)
    assert not merged.human_reviewed  # 재학습 → 재검수 전까지 비검수


def test_learnable_headings_keep_plot_family_and_drop_the_rest() -> None:
    """학습 필터 — 원피스 실측 표본: 줄거리 계열만 프로파일에 실린다(무필터 저장은
    프로파일 소비 시 비줄거리 섹션을 선택 후보로 끌어들인다)."""
    sample = (
        "Short Summary",
        "Long Summary",
        "Characters in Order of Appearance",
        "Anime Notes",
        "Site Navigation",
        "Long Summary",  # 중복 — 순서 안정 dedup
    )
    assert learnable_plot_headings(sample) == ("Short Summary", "Long Summary")


def test_learnable_headings_match_hints_case_insensitively_as_substrings() -> None:
    """부분 일치는 학습에만 관대하다 — 선택은 정확 일치를 유지한다(오폭 억제 축이 갈린다)."""
    assert learnable_plot_headings(("STORY SUMMARY", "Trivia", "  ")) == ("STORY SUMMARY",)
