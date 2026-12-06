"""곡 자산·delta·링크 질의의 실효 범위 준수.

실측: 1화만 요청한 잡이 카탈로그 53곡을 전부 영속하고 첫 등장 회차마다 결정론 delta를 깔아 1156화까지
체인이 생겼다. 링크 질의도 범위 밖 51곡까지 돌았다.

이 스위트가 못 박는 경계는 둘이다:
  ① 범위 밖 곡은 **자산으로도 delta로도 앉지 않는다** — 수기 등록분도 같은 상한을 받는다.
  ② 범위 밖 곡은 "삭제된 곡"이 **아니다** — 자산 거울 갱신(fix6)이 범위 밖 체인을 비우면
     좁은 범위 재실행이 넓은 범위 잡의 게시를 지운다(경계 회귀 = 게시 소실).
"""

from __future__ import annotations

from adapters.fandom import MusicCatalogRow
from pipeline.collect.music import (
    MARKER_OUT_OF_SCOPE,
    SONG_KIND_ENDING,
    SONG_KIND_OPENING,
    SONG_SOURCE_MANUAL,
    AnimeSong,
    EpisodeSpan,
    normalize_catalog,
)
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block
from pipeline.store_bridge import DeltaSongCatalog, MusicDeltaAppender

ANIME = 7
_AXIS = frozenset(range(1, 1201))


def _rows() -> list[MusicCatalogRow]:
    """실물 형태 — 첫 등장이 1화인 곡과 한참 뒤인 곡이 같은 표에 있다."""
    return [
        MusicCatalogRow(SONG_KIND_OPENING, "We Are!", "Hiroshi Kitadani", "1-47"),
        MusicCatalogRow(SONG_KIND_ENDING, "Memories", "Maki Otsuki", "1-30"),
        MusicCatalogRow(SONG_KIND_OPENING, "Believe", "Folder5", "48-115"),
        MusicCatalogRow(SONG_KIND_OPENING, "OVER THE TOP", "Hiroshi Kitadani", "1156-"),
    ]


def _song(title: str, *, start: int) -> AnimeSong:
    return AnimeSong(
        anime_id=ANIME,
        kind=SONG_KIND_OPENING,
        title=title,
        artist="",
        span=EpisodeSpan(start, start),
        episode_range=str(start),
        provenance=SONG_SOURCE_MANUAL,
    )


def _ordinals(_anime_id: int) -> list[int]:
    return sorted(_AXIS)


def test_catalog_persists_only_songs_first_seen_within_the_effective_range() -> None:
    """표는 전량 파싱하되 첫 등장이 실효 끝 회차보다 뒤인 곡은 자산이 되지 않는다."""
    result = normalize_catalog(ANIME, _rows(), axis_ordinals=_AXIS, scope_end=1)
    assert sorted(s.title for s in result.songs) == ["Memories", "We Are!"]


def test_out_of_range_songs_are_reported_as_one_count_marker() -> None:
    """조용한 드롭 금지(조용한 성공 금지) — 다만 곡별 마커는 신호를 희석하므로 건수 한 줄로 접는다."""
    result = normalize_catalog(ANIME, _rows(), axis_ordinals=_AXIS, scope_end=1)
    assert [m for m in result.markers if m[0] == MARKER_OUT_OF_SCOPE] == [
        (MARKER_OUT_OF_SCOPE, "2곡 — 첫 등장 > 실효 끝 회차 1")
    ]


def test_out_of_range_songs_are_not_recorded_as_lines_to_fix() -> None:
    """범위 밖은 「틀린 값」이 아니라 「아직 이르다」다 — 검수 표면에 고칠 줄로 올리면 오보다."""
    result = normalize_catalog(ANIME, _rows(), axis_ordinals=_AXIS, scope_end=1)
    assert result.issues == ()


def test_widening_the_range_picks_up_the_deferred_songs() -> None:
    """범위가 늘면 같은 표에서 그대로 이어붙는다 — 미룬 것이지 버린 것이 아니다."""
    result = normalize_catalog(ANIME, _rows(), axis_ordinals=_AXIS, scope_end=200)
    assert sorted(s.title for s in result.songs) == ["Believe", "Memories", "We Are!"]


def test_no_scope_end_keeps_the_whole_catalog() -> None:
    """상한 미지정(전 범위 잡)은 종전대로 전량 — 범위 준수가 기본 축소가 되면 안 된다."""
    result = normalize_catalog(ANIME, _rows(), axis_ordinals=_AXIS)
    assert len(result.songs) == 4


# ── delta append 상한(수기 등록분 포함) ────────────────────────────────
def test_delta_append_respects_the_scope_even_for_manually_registered_songs() -> None:
    """수기 등록은 어드민 계약 함수가 자산 표에 직접 쓴다 — 범위 상한은 append가 집행한다."""
    store = InMemoryDeltaStore()
    appender = MusicDeltaAppender(delta_store=store, ordinals=_ordinals, scope=lambda _a: 3)
    appender.append(ANIME, [_song("in range", start=2), _song("way ahead", start=900)])

    assert store.active_version(ANIME, 2, Block.MUSIC_RELEASES) is not None
    assert store.active_version(ANIME, 900, Block.MUSIC_RELEASES) is None


def test_exists_and_append_share_the_same_scope() -> None:
    """같은 상한을 봐야 재실행이 「기록 done·산출물 부재」 드리프트 마커를 내지 않는다."""
    store = InMemoryDeltaStore()
    appender = MusicDeltaAppender(delta_store=store, ordinals=_ordinals, scope=lambda _a: 3)
    songs = [_song("in range", start=2), _song("way ahead", start=900)]
    appender.append(ANIME, songs)
    assert appender.is_current(ANIME, songs)


def test_narrowing_the_scope_never_blanks_deltas_of_a_wider_job() -> None:
    """자산 거울 갱신은 상한까지만 돈다 — 범위 밖 곡은 삭제된 곡이 아니라 아직 범위 밖인 곡이다."""
    store = InMemoryDeltaStore()
    songs = [_song("early", start=2), _song("later", start=90)]
    MusicDeltaAppender(delta_store=store, ordinals=_ordinals, scope=lambda _a: 100).append(
        ANIME, songs
    )
    assert store.active_version(ANIME, 90, Block.MUSIC_RELEASES) is not None

    # 좁은 범위 재실행 — 자산 표는 그대로지만 상한이 내려간다.
    narrow = MusicDeltaAppender(delta_store=store, ordinals=_ordinals, scope=lambda _a: 3)
    outcome = narrow.append(ANIME, songs)
    assert 90 not in outcome.appended
    version = store.active_version(ANIME, 90, Block.MUSIC_RELEASES)
    assert version is not None and [f.fold_key for f in version.facts]


def test_link_catalog_only_sees_songs_that_actually_have_deltas() -> None:
    """링크 질의 입력은 **게시되는 곡**이다 — 범위 밖 곡은 delta가 없어 질의도 돌지 않는다."""
    store = InMemoryDeltaStore()
    MusicDeltaAppender(delta_store=store, ordinals=_ordinals, scope=lambda _a: 3).append(
        ANIME, [_song("in range", start=2), _song("way ahead", start=900)]
    )
    catalog = DeltaSongCatalog(delta_store=store, ordinals=_ordinals)
    assert [ref.title for ref in catalog.songs(ANIME)] == ["in range"]
