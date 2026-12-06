"""작품 표시명의 언어 축 — 코드 소유 필드도 뷰 언어를 타야 하는 자리(en 뷰 한글 오염 회귀)."""

from __future__ import annotations

import pytest
from pipeline.collect.meta import AnimeMeta
from pipeline.collect.store import InMemoryCollectStore
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.materialize.models import (
    BLOCK_CHARACTER_GRAPH,
    BLOCK_EPISODE_SUMMARY,
    LANG_EN,
    LANG_KO,
    ViewKey,
)
from pipeline.store_bridge import (
    MaterializeRepositoryBridge,
    ProcessTables,
    anime_display_title,
    require_anime_display_title,
)
from pipeline.subtitle.store_memory import InMemorySubtitleStore
from registry.store import InMemoryRegistryStore

_ANIME = 21


def _store(**titles) -> InMemoryCollectStore:
    store = InMemoryCollectStore()
    store.upsert_anime_meta(
        AnimeMeta(
            anime_id=_ANIME,
            title_ko_provenance="collected" if titles.get("title_ko") else None,
            **titles,
        )
    )
    return store


def _bridge(store: InMemoryCollectStore) -> MaterializeRepositoryBridge:
    return MaterializeRepositoryBridge(
        delta_store=InMemoryDeltaStore(),
        registry=InMemoryRegistryStore(),
        collect=store,
        process=ProcessTables(),
        subtitle=InMemorySubtitleStore(),
        ordinals=lambda _a: [1, 2, 3],
        blocks=(),
    )


def test_anime_display_title_english_axis_never_falls_back_to_the_korean_title():
    """실측 결함 — en 뷰 인물 관계도의 작품명이 '원피스'였다(en payload의 한글은 이 필드가 전부)."""
    store = _store(title_native="ワンピース", title_romaji="One Piece", title_ko="원피스")
    assert anime_display_title(store, _ANIME, lang=LANG_EN) == "One Piece"
    assert anime_display_title(store, _ANIME, lang=LANG_KO) == "원피스"


def test_anime_display_title_english_axis_prefers_english_over_romaji():
    """영어 축 우선순위는 영어 제목 → 로마자다(원제는 어느 축에서도 후보가 아니다)."""
    store = _store(title_native="ワンピース", title_romaji="One Piece", title_english="ONE PIECE")
    assert anime_display_title(store, _ANIME, lang=LANG_EN) == "ONE PIECE"


def test_anime_display_title_korean_axis_keeps_the_existing_candidate_chain():
    """한국어 축 체인은 그대로다 — 한국어 → 영어 → 로마자."""
    store = _store(title_native="呪術廻戦", title_romaji="Jujutsu Kaisen")
    assert anime_display_title(store, _ANIME, lang=LANG_KO) == "Jujutsu Kaisen"


def test_anime_display_title_defaults_to_the_korean_axis_for_non_view_callers():
    """뷰 밖 소비(삽입곡 앨범명 대조)는 한국어 서비스 축이라 기본값이 바뀌지 않는다."""
    store = _store(title_ko="원피스", title_romaji="One Piece")
    assert anime_display_title(store, _ANIME) == "원피스"


def test_require_anime_display_title_refuses_korean_fallback_on_the_english_axis():
    """영어 화면에 한국어 제목이 실린 채 승인되는 쪽이 되돌리기 어렵다 — 격리시킨다."""
    store = _store(title_ko="원피스")
    with pytest.raises(ValueError, match="lang=en"):
        require_anime_display_title(store, _ANIME, lang=LANG_EN)


def test_projection_context_stamps_the_work_title_of_the_view_language():
    """값이 번역기를 지나지 않으므로 여기서 언어를 안 보면 교정할 층이 뒤에 없다."""
    bridge = _bridge(_store(title_ko="원피스", title_romaji="One Piece"))
    en = bridge.projection_context(ViewKey(_ANIME, 3, LANG_EN, BLOCK_CHARACTER_GRAPH))
    ko = bridge.projection_context(ViewKey(_ANIME, 3, LANG_KO, BLOCK_CHARACTER_GRAPH))
    assert en.anime_title == "One Piece"
    assert ko.anime_title == "원피스"


def test_projection_context_language_free_axes_stay_identical_across_languages():
    """언어 축이 있는 코드 소유 필드는 작품명뿐이다 — 회차 좌표는 두 레인이 같은 값이어야 한다."""
    bridge = _bridge(_store(title_ko="원피스", title_romaji="One Piece"))
    en = bridge.projection_context(ViewKey(_ANIME, 3, LANG_EN, BLOCK_CHARACTER_GRAPH))
    ko = bridge.projection_context(ViewKey(_ANIME, 3, LANG_KO, BLOCK_CHARACTER_GRAPH))
    assert (en.season_id, en.episode_id) == (ko.season_id, ko.episode_id)


def test_projection_context_still_withholds_the_title_from_blocks_that_do_not_render_it():
    """언어 축을 넣어도 값을 받는 블록은 늘지 않는다 — 안 쓰는 값이 해시에 들면 헛돌이가 돈다."""
    bridge = _bridge(_store(title_ko="원피스", title_romaji="One Piece"))
    summary = bridge.projection_context(ViewKey(_ANIME, 3, LANG_EN, BLOCK_EPISODE_SUMMARY))
    assert summary.anime_title == ""
