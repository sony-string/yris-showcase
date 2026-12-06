"""작품·회차 메타 — 타이틀 3종+KO 수집·KO 미확보 비차단·수기 우선 보호·교정 저장/전이.

케이스 30(타이틀 3종+KO 수집)·31(KO 미확보 비차단)·32(수기 우선 재수집 보호) + 계약 ④의 저장
의미론(즉시 반영·manual provenance·교정 마커)·마커 클리어. · 0026 DDL.
"""

from __future__ import annotations

from datetime import UTC, datetime

import pytest
from adapters.anilist import AniListTitles
from adapters.base import Provenance
from adapters.tmdb import TmdbShowMeta
from pipeline.collect.assets import EpisodeTitle
from pipeline.collect.meta import (
    FIELD_EPISODE_TITLE_EN,
    FIELD_EPISODE_TITLE_KO,
    FIELD_TITLE_KO,
    PROVENANCE_COLLECTED,
    PROVENANCE_MANUAL,
    AnimeMeta,
    AnimeMetaEpisode,
    MetaCorrectionRejected,
    build_anime_meta,
    build_episode_meta,
    merge_anime_meta,
    merge_episode_meta,
)
from pipeline.collect.store import InMemoryCollectStore
from pipeline.collect.types import AxisEntry

ANIME = 7
# 교정 시각은 주입값이다(프로덕션 = 계약 함수의 now) — 테스트는 고정 시각으로 결정적으로 둔다.
T1 = datetime(2026, 7, 28, 10, 0, tzinfo=UTC)
T2 = datetime(2026, 7, 28, 11, 0, tzinfo=UTC)


def _entry(ordinal: int) -> AxisEntry:
    return AxisEntry(
        ordinal=ordinal,
        season=1,
        in_season_no=ordinal,
        title=f"Ep {ordinal}",
        provenance=Provenance("fandom", "r1"),
    )


def _titles() -> AniListTitles:
    return AniListTitles(
        native="呪術廻戦", romaji="Jujutsu Kaisen", english="Jujutsu Kaisen", revision="r1"
    )


def _store_with_axis(*ordinals: int) -> InMemoryCollectStore:
    store = InMemoryCollectStore()
    store.put_axis(ANIME, tuple(_entry(n) for n in ordinals))
    return store


# ── 케이스 30 — 타이틀 3종 + KO 수집 ──────────────────────────────────
def test_build_anime_meta_collects_three_anilist_titles_and_tmdb_ko() -> None:
    """케이스 30 — AniList 3종 + TMDB ko-KR을 provenance=collected로 영속한다."""
    meta = build_anime_meta(ANIME, titles=_titles(), show=TmdbShowMeta(title_ko="주술회전", revision="r1"))
    assert (meta.title_native, meta.title_romaji, meta.title_english) == (
        "呪術廻戦",
        "Jujutsu Kaisen",
        "Jujutsu Kaisen",
    )
    assert meta.title_ko == "주술회전"
    assert meta.title_ko_provenance == PROVENANCE_COLLECTED


def test_build_episode_meta_covers_every_axis_entry_including_unresolved() -> None:
    """회차 축은 **전 회차 1행** — 미확보 회차도 행을 남긴다(교정 대상 행·회차 목록 표면)."""
    titles = {1: EpisodeTitle(1, "Ep One", "1화", Provenance("tmdb", "r1"))}
    rows = build_episode_meta(ANIME, [_entry(1), _entry(2)], titles)
    assert [r.episode_ordinal for r in rows] == [1, 2]
    assert (rows[0].episode_title_en, rows[0].episode_title_ko) == ("Ep One", "1화")
    assert rows[0].episode_title_ko_provenance == PROVENANCE_COLLECTED
    assert rows[1].episode_title_en is None and rows[1].episode_title_ko is None
    assert rows[1].episode_title_ko_provenance is None  # 값 없으면 provenance도 없다(0026 CHECK)


# ── 케이스 31 — KO 미확보 비차단 ──────────────────────────────────────
def test_missing_ko_title_stays_null_without_failing_collection() -> None:
    """케이스 31 — TMDB ko-KR 부재 작품은 title_ko=null로 비차단 진행(예외·격리 없음)."""
    meta = build_anime_meta(ANIME, titles=_titles(), show=TmdbShowMeta(title_ko=None, revision="r1"))
    assert meta.title_ko is None
    assert meta.title_ko_provenance is None  # 미확보 표시는 이 null 자체다(별도 마커 컬럼 없음)
    assert meta.title_romaji == "Jujutsu Kaisen"  # 나머지 축은 그대로 확보


def test_blank_ko_title_is_normalized_to_missing() -> None:
    """공백-only 응답은 '확보'가 아니다 — 미확보 잔량이 과소 보고되면 수기 입력 신호가 사라진다."""
    meta = build_anime_meta(ANIME, titles=None, show=TmdbShowMeta(title_ko="   ", revision="r1"))
    assert meta.title_ko is None and meta.title_ko_provenance is None


def test_absent_meta_adapters_yield_all_null_meta_row() -> None:
    """어댑터 부재(미배선)도 비차단 — 전 축 미확보 행을 만든다(잡 실패 아님)."""
    meta = build_anime_meta(ANIME)
    assert (meta.title_native, meta.title_romaji, meta.title_english, meta.title_ko) == (
        None,
        None,
        None,
        None,
    )


# ── 케이스 32 — 수기 우선(재수집 비덮어쓰기) ──────────────────────────
def test_recollection_does_not_overwrite_manual_title_ko() -> None:
    """케이스 32 — provenance=manual인 KO 타이틀은 재수집이 덮지 않는다(원 수집값 미복원)."""
    store = _store_with_axis(1)
    store.upsert_anime_meta(build_anime_meta(ANIME, show=TmdbShowMeta(title_ko="옛 제목", revision="r1")))
    store.correct_anime_meta(ANIME, FIELD_TITLE_KO, "사람이 고친 제목", at=T1)

    store.upsert_anime_meta(
        build_anime_meta(ANIME, titles=_titles(), show=TmdbShowMeta(title_ko="옛 제목", revision="r2"))
    )

    meta = store.get_anime_meta(ANIME)
    assert meta is not None
    assert meta.title_ko == "사람이 고친 제목"
    assert meta.title_ko_provenance == PROVENANCE_MANUAL
    assert meta.title_romaji == "Jujutsu Kaisen"  # collected 축은 정상 갱신


def test_recollection_does_not_overwrite_manual_episode_titles_on_either_axis() -> None:
    """케이스 32 — 회차명은 en/ko **각 축 독립**으로 수기 우선(en 교정분도 같은 보호)."""
    store = _store_with_axis(1)
    titles = {1: EpisodeTitle(1, "Ep One", "1화", Provenance("tmdb", "r1"))}
    for row in build_episode_meta(ANIME, [_entry(1)], titles):
        store.upsert_anime_meta_episode(row)
    store.correct_anime_meta(ANIME, FIELD_EPISODE_TITLE_KO, "사람이 고친 1화", episode_ordinal=1, at=T1)

    retitled = {1: EpisodeTitle(1, "Ep One v2", "재수집 1화", Provenance("tmdb", "r2"))}
    for row in build_episode_meta(ANIME, [_entry(1)], retitled):
        store.upsert_anime_meta_episode(row)

    row = store.get_anime_meta_episode(ANIME, 1)
    assert row is not None
    assert row.episode_title_ko == "사람이 고친 1화"
    assert row.episode_title_ko_provenance == PROVENANCE_MANUAL
    assert row.episode_title_en == "Ep One v2"  # 교정 안 된 축은 수집값으로 갱신


def test_collected_value_absent_in_recollection_does_not_erase_existing() -> None:
    """소스 일시 결측이 확보분을 지우지 않는다 — 재수집이 파괴적 연산이 되면 안 된다."""
    existing = AnimeMeta(
        anime_id=ANIME,
        title_romaji="Jujutsu Kaisen",
        title_ko="주술회전",
        title_ko_provenance=PROVENANCE_COLLECTED,
    )
    merged = merge_anime_meta(existing, AnimeMeta(anime_id=ANIME))
    assert merged.title_ko == "주술회전" and merged.title_romaji == "Jujutsu Kaisen"


def test_episode_merge_keeps_existing_when_recollection_is_empty() -> None:
    """회차 축도 같은 비파괴 규칙 — 결측 수집이 확보된 회차명을 지우지 않는다."""
    existing = AnimeMetaEpisode(
        anime_id=ANIME,
        episode_ordinal=1,
        episode_title_ko="1화",
        episode_title_ko_provenance=PROVENANCE_COLLECTED,
    )
    merged = merge_episode_meta(existing, AnimeMetaEpisode(anime_id=ANIME, episode_ordinal=1))
    assert merged.episode_title_ko == "1화"


def test_authoritative_recollection_clears_a_wrongly_bound_collected_title() -> None:
    """오결합 제목의 정정 경로 — 소스가 응답했고 결합할 항목이 없다면 그 값은 틀린 값이다.

    비파괴 규칙만 두면 방영일 중복 그룹에서 잘못 결합된 제목(통산 8화에 실린 6화 제목)이 재수집으로
    영원히 안 지워진다. 결손은 큐·빈칸으로 드러나지만 오제목은 마커조차 없다.
    """
    existing = AnimeMetaEpisode(
        anime_id=ANIME,
        episode_ordinal=8,
        episode_title_en="Desperate Situation! Beast Tamer Mohji vs. Luffy!",  # 실은 6화 제목
        episode_title_en_provenance=PROVENANCE_COLLECTED,
    )
    merged = merge_episode_meta(
        existing, AnimeMetaEpisode(anime_id=ANIME, episode_ordinal=8), authoritative=True
    )
    assert merged.episode_title_en is None
    assert merged.episode_title_en_provenance is None


def test_authoritative_recollection_still_protects_manual_titles() -> None:
    """권위적 결측도 사람 판정은 못 지운다 — 수기 우선은 모든 재수집 경로에 걸린다."""
    existing = AnimeMetaEpisode(
        anime_id=ANIME,
        episode_ordinal=8,
        episode_title_en="어드민 확정 제목",
        episode_title_en_provenance=PROVENANCE_MANUAL,
    )
    merged = merge_episode_meta(
        existing, AnimeMetaEpisode(anime_id=ANIME, episode_ordinal=8), authoritative=True
    )
    assert merged.episode_title_en == "어드민 확정 제목"


# ── 0026 CHECK의 코드 레이어 검증 ─────────────────────────────────────
def test_value_without_provenance_is_rejected() -> None:
    """provenance 없는 값은 거부 — 재수집 upsert가 수기 여부를 판별 못 해 보호가 뚫린다."""
    with pytest.raises(ValueError, match="provenance"):
        AnimeMeta(anime_id=ANIME, title_ko="주술회전")


def test_half_written_correction_marker_is_rejected() -> None:
    """교정 마커 두 컬럼은 함께 존재하거나 함께 빈다(클리어 = 둘 다 NULL)."""
    with pytest.raises(ValueError, match="교정 마커"):
        AnimeMeta(anime_id=ANIME, correction_field=FIELD_TITLE_KO)  # 시각 없는 마커


def test_episode_axis_field_is_not_a_valid_anime_axis_marker() -> None:
    """작품 축 마커에 회차 축 필드가 들어가지 않는다(0026 CHECK 어휘 분리)."""
    with pytest.raises(ValueError, match="어휘 밖"):
        AnimeMeta(anime_id=ANIME, correction_field=FIELD_EPISODE_TITLE_KO, corrected_at=T1)


# ── 계약 ④의 저장 의미론(즉시 반영·manual·마커) + 마커 소화 ───────────
def test_correction_applies_immediately_with_manual_provenance_and_pending_marker() -> None:
    """수기 교정은 잡 없이 즉시 반영되고, 파급용 마커를 남긴다."""
    store = _store_with_axis(1)
    store.upsert_anime_meta(build_anime_meta(ANIME, titles=_titles()))

    assert store.correct_anime_meta(ANIME, FIELD_TITLE_KO, "주술회전", at=T1) is True

    meta = store.get_anime_meta(ANIME)
    assert meta is not None
    assert (meta.title_ko, meta.title_ko_provenance) == ("주술회전", PROVENANCE_MANUAL)
    assert (meta.correction_field, meta.corrected_at) == (FIELD_TITLE_KO, T1)


def test_pending_corrections_list_both_axes_until_cleared() -> None:
    """미소화 마커는 두 축 모두 감지 대상이고, 소화 완료 클리어 후 사라진다(영구 재감지 방지)."""
    store = _store_with_axis(1)
    store.correct_anime_meta(ANIME, FIELD_TITLE_KO, "주술회전", at=T1)
    store.correct_anime_meta(ANIME, FIELD_EPISODE_TITLE_KO, "1화 제목", episode_ordinal=1, at=T1)

    pending = store.pending_meta_corrections(ANIME)
    assert [(c.field, c.episode_ordinal, c.corrected_at) for c in pending] == [
        (FIELD_TITLE_KO, None, T1),
        (FIELD_EPISODE_TITLE_KO, 1, T1),
    ]

    assert store.clear_meta_correction(ANIME, None, T1) is True
    assert store.clear_meta_correction(ANIME, 1, T1) is True
    assert store.pending_meta_corrections(ANIME) == []
    # 클리어는 마커만 지운다 — 교정값·provenance는 그대로다(재감지 없이 값이 유지돼야 한다).
    assert store.get_anime_meta(ANIME).title_ko == "주술회전"
    assert store.get_anime_meta_episode(ANIME, 1).episode_title_ko == "1화 제목"


def test_clear_without_pending_marker_reports_false() -> None:
    """소화할 마커가 없으면 False — 조용한 성공은 소화 여부 관측을 무의미하게 만든다."""
    store = _store_with_axis(1)
    assert store.clear_meta_correction(ANIME, None, T1) is False


@pytest.mark.parametrize(
    ("field", "value", "ordinal"),
    [
        (FIELD_TITLE_KO, "  ", None),
        ("title_native", "呪術廻戦", None),
        (FIELD_EPISODE_TITLE_EN, "Ep One", None),
        (FIELD_EPISODE_TITLE_KO, "1화", 99),
    ],
    ids=["blank-value", "field-outside-enum", "episode-field-without-ordinal", "ordinal-not-in-axis"],
)
def test_correction_rejects_contract_violations(field: str, value: str, ordinal: int | None) -> None:
    """계약 ④ 검증 — 비공백·field enum·episode_ordinal 실재 위반은 명시 거부(조용한 무시 0)."""
    store = _store_with_axis(1)
    with pytest.raises(MetaCorrectionRejected):
        store.correct_anime_meta(ANIME, field, value, episode_ordinal=ordinal, at=T1)


def test_roster_resolution_is_stored_as_written_by_process() -> None:
    """유도 기록은 크로스 슬라이스 쓰기 접점 — 작품 행이 없어도 기록을 남긴다(진단 소실 0)."""
    store = InMemoryCollectStore()
    assert store.set_roster_resolution(ANIME, {"resolved": True, "candidate_field": "title_ko"}) is True
    meta = store.get_anime_meta(ANIME)
    assert meta is not None and meta.roster_resolution == {
        "resolved": True,
        "candidate_field": "title_ko",
    }


def test_recollection_preserves_pending_correction_marker_and_roster_resolution() -> None:
    """재수집이 **미소화 마커·유도 기록**을 지우지 않는다.

    collect는 DAG상 process보다 먼저 돈다 — upsert가 마커를 지우면 그 잡의 process가 감지할 것이
    없어져 파급(재유도·재물질화)이 영영 일어나지 않고, 교정값만 남아 "반영됨"처럼 보인다.
    """
    store = _store_with_axis(1)
    store.upsert_anime_meta(build_anime_meta(ANIME, show=TmdbShowMeta(title_ko="옛 제목", revision="r1")))
    store.correct_anime_meta(ANIME, FIELD_TITLE_KO, "사람이 고친 제목", at=T1)
    store.correct_anime_meta(ANIME, FIELD_EPISODE_TITLE_KO, "고친 1화", episode_ordinal=1, at=T1)
    store.set_roster_resolution(ANIME, {"resolved": True, "candidate_field": "title_ko"})

    store.upsert_anime_meta(build_anime_meta(ANIME, titles=_titles(), show=TmdbShowMeta("재수집", "r2")))
    recollected = {1: EpisodeTitle(1, "En", "재수집 1화", Provenance("tmdb", "r2"))}
    for row in build_episode_meta(ANIME, [_entry(1)], recollected):
        store.upsert_anime_meta_episode(row)

    meta = store.get_anime_meta(ANIME)
    assert (meta.correction_field, meta.corrected_at) == (FIELD_TITLE_KO, T1)
    assert meta.roster_resolution == {"resolved": True, "candidate_field": "title_ko"}
    episode = store.get_anime_meta_episode(ANIME, 1)
    assert (episode.correction_field, episode.corrected_at) == (FIELD_EPISODE_TITLE_KO, T1)
    assert [(c.field, c.episode_ordinal) for c in store.pending_meta_corrections(ANIME)] == [
        (FIELD_TITLE_KO, None),
        (FIELD_EPISODE_TITLE_KO, 1),
    ]


# ── compare-and-clear ───────────────────────────────────────────
def test_clear_skips_when_a_newer_correction_arrived_during_digestion() -> None:
    """소화 중 도착한 신규 교정은 **지워지지 않는다**(compare-and-clear).

    무조건 클리어는 잡 실행 시간만큼의 유실 창을 남긴다 — 잡이 읽은 시각과 현재 값이 다르면
    그 교정은 아직 아무도 소화하지 않은 것이라 마커가 남아야 한다.
    """
    store = _store_with_axis(1)
    store.correct_anime_meta(ANIME, FIELD_TITLE_KO, "1차 교정", at=T1)
    read_at = store.pending_meta_corrections(ANIME)[0].corrected_at  # 잡이 소화 시작 시 읽은 시각

    store.correct_anime_meta(ANIME, FIELD_TITLE_KO, "소화 중 도착한 2차 교정", at=T2)  # 잡 실행 중

    assert store.clear_meta_correction(ANIME, None, read_at) is False  # 내 것이 아니다 → 미클리어
    pending = store.pending_meta_corrections(ANIME)
    assert [(c.field, c.corrected_at) for c in pending] == [(FIELD_TITLE_KO, T2)]  # 다음 잡이 재처리
    assert store.get_anime_meta(ANIME).title_ko == "소화 중 도착한 2차 교정"


def test_clear_applies_when_the_marker_is_the_one_the_job_read() -> None:
    """대조군 — 읽은 시각과 같으면 지운다(영구 재감지 방지)."""
    store = _store_with_axis(1)
    store.correct_anime_meta(ANIME, FIELD_EPISODE_TITLE_KO, "고친 1화", episode_ordinal=1, at=T1)

    assert store.clear_meta_correction(ANIME, 1, T1) is True
    assert store.pending_meta_corrections(ANIME) == []
    row = store.get_anime_meta_episode(ANIME, 1)
    assert row.episode_title_ko == "고친 1화"  # 값·provenance는 남고 마커만 지워진다
    assert row.episode_title_ko_provenance == PROVENANCE_MANUAL


def test_repeated_correction_on_the_same_target_advances_the_marker_time() -> None:
    """같은 대상 연속 교정은 시각을 덮는다 — 파급 반경이 같아 무손실(근거)."""
    store = _store_with_axis(1)
    store.correct_anime_meta(ANIME, FIELD_TITLE_KO, "1차", at=T1)
    store.correct_anime_meta(ANIME, FIELD_TITLE_KO, "2차", at=T2)

    pending = store.pending_meta_corrections(ANIME)
    assert len(pending) == 1 and pending[0].corrected_at == T2
    assert store.clear_meta_correction(ANIME, None, T1) is False  # 옛 시각으로는 못 지운다
