"""작품 음악 카탈로그 수집 축 — 실 위키텍스트 골든 파싱 + 회차 전개.

대상: `adapters.http_fandom`(음악 표 파싱)·`adapters.fandom.fetch_music_catalog`·
`pipeline.collect.music`(범위 전개·정규화·병합). 네트워크 0 — 픽스처는 `onepiece.fandom.com`
실 응답 스냅샷(`tests/support/fandom_music_snapshot.json`)이다.

수제 픽스처로는 못 잡는 실물 형태가 이 표에 전부 있다: 영어가수 열 `rowspan="25"`(펼치지 않으면
06행부터 회차 범위가 가수 열에서 읽힌다) · ED 원가수 열 `rowspan="2"` · en dash 범위(`1005–1073`) ·
개방 범위(`1156-`) · 다구간(`1-47, 1000`) · 명명 파라미터 틀(`{{W|…|lang=ja}}`).
"""

from __future__ import annotations

from dataclasses import dataclass, replace

import pytest
from adapters.base import Backoff
from adapters.fandom import FandomAdapter
from adapters.http_fandom import FandomTransport
from pipeline.collect import music
from pipeline.collect.music import (
    MARKER_OFF_AXIS_RANGE,
    MARKER_UNKNOWN_KIND,
    MARKER_UNPARSED_RANGE,
    SONG_KIND_ENDING,
    SONG_KIND_INSERT,
    SONG_KIND_OPENING,
    SONG_SOURCE_COLLECTED,
    SONG_SOURCE_MANUAL,
    AnimeSong,
    EpisodeSpan,
    SongRegistrationRejected,
    build_manual_song,
    merge_song,
    normalize_catalog,
    parse_episode_range,
)

from tests.support.fandom_snapshots import (
    MUSIC_PAGE,
    MUSIC_SECTIONS,
    ONEPIECE_HOST,
    SnapshotWikiClient,
    snapshot_session,
)

ANIME = 7

# 원피스 1~1200화 축(전개 검증 모수 — 실측 축은 0~1172지만 개방 범위 곡까지 덮는다).
_AXIS = frozenset(range(1, 1201))


def _adapter() -> FandomAdapter:
    session = snapshot_session(SnapshotWikiClient())
    return FandomAdapter(
        FandomTransport(session=session, wiki_host=ONEPIECE_HOST), backoff=Backoff()
    )


def _catalog():
    return _adapter().fetch_music_catalog(MUSIC_PAGE, MUSIC_SECTIONS)


# ── 표 파싱(골든) ────────────────────────────────────────────────────
def test_catalog_reads_both_opening_and_ending_tv_tables() -> None:
    catalog = _catalog()
    assert catalog.page == MUSIC_PAGE
    assert catalog.missing_sections == ()
    kinds = {row.kind for row in catalog.rows}
    assert kinds == {SONG_KIND_OPENING, SONG_KIND_ENDING}
    # OP 29곡 · ED 23곡(실 표 행 수 — 절의 **첫 위키테이블**만 읽는다).
    assert sum(1 for r in catalog.rows if r.kind == SONG_KIND_OPENING) == 29
    assert sum(1 for r in catalog.rows if r.kind == SONG_KIND_ENDING) == 23


def test_catalog_first_rows_match_the_measured_answer_for_episodes_one_to_three() -> None:
    """실검수 정답 2곡 — 1~3화에 걸리는 곡은 OP01 `We Are!` · ED01 `Memories`뿐이다."""
    rows = {(r.kind, r.title): r for r in _catalog().rows}
    assert rows[(SONG_KIND_OPENING, "We Are!")].artist == "Hiroshi Kitadani"
    assert rows[(SONG_KIND_OPENING, "We Are!")].episodes == "1-47, 1000"
    assert rows[(SONG_KIND_ENDING, "Memories")].artist == "Maki Otsuki"
    assert rows[(SONG_KIND_ENDING, "Memories")].episodes == "1-30"


def test_rowspan_is_expanded_so_later_rows_keep_their_column_meaning() -> None:
    """OP 영어가수 `rowspan=25` — 펼치지 않으면 06행부터 회차 범위가 한 칸 밀린다."""
    rows = {(r.kind, r.title): r for r in _catalog().rows}
    assert rows[(SONG_KIND_OPENING, "Brand New World")].episodes == "264-278"
    assert rows[(SONG_KIND_OPENING, "Brand New World")].artist == "D-51"
    # ED 원가수 `rowspan=2` — 02행의 가수는 01행에서 이어진 값이다.
    assert rows[(SONG_KIND_ENDING, "RUN! RUN! RUN!")].artist == "Maki Otsuki"


def test_markup_is_unwrapped_into_plain_values() -> None:
    rows = {(r.kind, r.title): r for r in _catalog().rows}
    # 파이프 링크 + HTML 엔티티(`&nbsp;`).
    assert rows[(SONG_KIND_OPENING, "Hard Knock Days")].artist == "Generations from Exile Tribe"
    # 명명 파라미터 틀 — `lang=ja`가 가수 이름 자리에 오면 안 된다(위치 파라미터만 센다).
    assert rows[(SONG_KIND_ENDING, "Punks")].artist == "Chameleon Lime Whoopiepie"
    assert rows[(SONG_KIND_ENDING, "Sono Mirai")].artist == "速36km"
    # 외부 링크 + `{{Broken}}` 꼬리표.
    assert rows[(SONG_KIND_ENDING, "Watashi ga Iru Yo")].artist == "TOMATO CUBE"


def test_missing_section_is_reported_instead_of_yielding_zero_songs() -> None:
    """프로파일이 지정한 절이 없으면 **결손 사실**로 올린다(빈 성공 금지)."""
    catalog = _adapter().fetch_music_catalog(MUSIC_PAGE, {"OP": "Openings", "insert": "Inserts"})
    assert catalog.missing_sections == ("insert",)
    assert {r.kind for r in catalog.rows} == {SONG_KIND_OPENING}


def test_unknown_page_is_an_explicit_failure() -> None:
    """프로파일이 설정됐는데 페이지가 없으면 설정 오류지 '곡 0건'이 아니다."""
    with pytest.raises(Exception, match="fandom"):
        _adapter().fetch_music_catalog("No Such Music Page", MUSIC_SECTIONS)


# ── 회차 범위 전개 ───────────────────────────────────────────────────
@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("1-47", EpisodeSpan(1, 47)),
        ("1-47, 1000", EpisodeSpan(1, 1000)),
        ("935-999, 1001–1004", EpisodeSpan(935, 1004)),
        ("1005–1073", EpisodeSpan(1005, 1073)),
        ("1156-", EpisodeSpan(1156, None)),
        ("590", EpisodeSpan(590, 590)),
        ("1123-1136, 1138", EpisodeSpan(1123, 1138)),
    ],
    ids=["range", "multi", "endash-multi", "endash", "open", "single", "gap"],
)
def test_episode_range_is_folded_into_first_and_last_appearance(raw, expected) -> None:
    assert parse_episode_range(raw) == expected


@pytest.mark.parametrize(
    "raw", ["", "TBA", "1-47 and 1000", "제1화", "-"], ids=["empty", "tba", "prose", "ko", "dash"]
)
def test_unparsable_range_returns_none_instead_of_inventing_ordinals(raw) -> None:
    assert parse_episode_range(raw) is None


# ── 정규화·마커 ──────────────────────────────────────────────────────
class _Row:
    """어댑터 행 대역(카탈로그 형태만 재현 — 정규화 입력)."""

    def __init__(self, kind: str, title: str, artist: str, episodes: str) -> None:
        self.kind, self.title, self.artist, self.episodes = kind, title, artist, episodes


def test_normalize_catalog_expands_real_rows_onto_the_axis() -> None:
    result = normalize_catalog(ANIME, _catalog().rows, axis_ordinals=_AXIS)
    by_title = {song.title: song for song in result.songs}
    assert by_title["We Are!"].span == EpisodeSpan(1, 1000)
    assert by_title["We Are!"].kind == SONG_KIND_OPENING
    assert by_title["We Are!"].provenance == SONG_SOURCE_COLLECTED
    assert by_title["Memories"].span == EpisodeSpan(1, 30)
    assert by_title["Luminous"].span == EpisodeSpan(1156, None)  # 개방 범위(방영 중)
    assert result.markers == ()
    # 1~3화 경계에 걸리는 곡 = 정확히 2곡(실검수 정답).
    assert sorted(s.title for s in result.songs if s.span.start <= 3) == ["Memories", "We Are!"]


def test_normalize_catalog_isolates_bad_rows_with_markers_and_keeps_the_rest() -> None:
    rows = [
        _Row(SONG_KIND_OPENING, "Good", "A", "1-10"),
        _Row("theme", "Unknown Kind", "B", "1-5"),
        _Row(SONG_KIND_ENDING, "Bad Range", "C", "TBA"),
        _Row(SONG_KIND_ENDING, "Off Axis", "D", "9000-9100"),
    ]
    result = normalize_catalog(ANIME, rows, axis_ordinals=frozenset(range(1, 100)))
    assert [s.title for s in result.songs] == ["Good"]
    assert sorted(reason for reason, _ in result.markers) == sorted(
        [MARKER_OFF_AXIS_RANGE, MARKER_UNKNOWN_KIND, MARKER_UNPARSED_RANGE]
    )


def test_same_title_in_both_tables_collapses_to_the_earlier_first_appearance() -> None:
    rows = [
        _Row(SONG_KIND_OPENING, "We Go!", "Kitadani", "517-590"),
        _Row(SONG_KIND_ENDING, "We Go!", "Kitadani", "590"),
    ]
    result = normalize_catalog(ANIME, rows, axis_ordinals=_AXIS)
    assert len(result.songs) == 1
    assert result.songs[0].span.start == 517  # 처음 들린 회차가 이 블록의 답이다
    assert [reason for reason, _ in result.markers] == ["music_song_key_collision"]


# ── 수기 우선 병합 ───────────────────────────────────────────────────
def _song(title: str, provenance: str, start: int) -> AnimeSong:
    return AnimeSong(
        anime_id=ANIME,
        kind=SONG_KIND_INSERT,
        title=title,
        artist="",
        span=EpisodeSpan(start, start),
        episode_range=str(start),
        provenance=provenance,
    )


def test_manual_song_is_not_overwritten_by_recollection() -> None:
    manual = _song("Bink's Sake", SONG_SOURCE_MANUAL, 377)
    collected = _song("Bink's Sake", SONG_SOURCE_COLLECTED, 400)
    assert merge_song(manual, collected) is manual  # 사람 판정 보존(동형)
    assert merge_song(collected, manual) is manual  # 등록은 수집분을 덮는다


def test_manual_registration_validates_like_the_contract_function() -> None:
    song = build_manual_song(
        ANIME, title=" Bink's Sake ", artist=" Brook ", kind=SONG_KIND_INSERT,
        episode_range="377-378", actor_name="김검수",
    )
    assert song.title == "Bink's Sake"
    assert song.artist == "Brook"
    assert song.span == EpisodeSpan(377, 378)
    assert song.provenance == SONG_SOURCE_MANUAL
    assert song.actor_name == "김검수"

    with pytest.raises(SongRegistrationRejected):
        build_manual_song(ANIME, title="  ", artist="", kind=SONG_KIND_INSERT,
                          episode_range="1", actor_name="김검수")
    with pytest.raises(SongRegistrationRejected):
        build_manual_song(ANIME, title="X", artist="", kind="theme",
                          episode_range="1", actor_name="김검수")
    with pytest.raises(SongRegistrationRejected):
        build_manual_song(ANIME, title="X", artist="", kind=SONG_KIND_INSERT,
                          episode_range="TBA", actor_name="김검수")


# ── 표 구조 경계(반증 라운드 회귀) ───────────────────────────────────
def _rows_of(table_body: str):
    """절 하나짜리 위키텍스트 → 음악 표 행 목록(파싱 층 직접 호출)."""
    from adapters.http_fandom import _first_wikitable, _music_table_rows, _section_body

    body = _section_body(f"===Openings===\n{table_body}\n==Next==\n", "Openings")
    return _music_table_rows(_first_wikitable(body))


_HEADER = '{|class="wikitable"\n|-\n!#\n!Title\n!Original Artist\n!Episodes\n'


def test_a_template_with_a_trailing_empty_parameter_does_not_end_the_table() -> None:
    """`{{W|X|}}`는 문자열로 보면 `|}`를 품는다 — 표 종료로 세면 뒤 행이 **마커 없이** 사라진다."""
    table = (
        _HEADER
        + '|-\n|01\n|"[[A]]"\n|{{W|Tackey & Tsubasa|}}\n|1-10\n'
        + '|-\n|02\n|"[[B]]"\n|{{W|C}}\n|11-20\n|}'
    )
    rows = _rows_of(table)
    assert [r["title"] for r in rows] == ["A", "B"]


def test_a_nested_table_does_not_leak_rows_into_the_outer_grid() -> None:
    """안쪽 표의 셀이 바깥 행으로 새면 곡명 자리에 회차 문자열이 들어온다(결손이 아니라 오값)."""
    table = (
        _HEADER
        + '|-\n|01\n|"[[A]]"\n|Artist\n|1-10\n'
        + '|-\n|02\n| {|class="wikitable"\n|-\n|999-1000\n|}\n|Artist2\n|11-20\n|}'
    )
    rows = _rows_of(table)
    assert [r["title"] for r in rows] == ["A"]
    assert all("999-1000" not in r["episodes"] for r in rows)


def test_an_empty_row_does_not_shift_the_following_row_by_one_column() -> None:
    """미소진 rowspan 캐리가 한 행 더 살아남으면 다음 행 전체가 오른쪽으로 밀린다(조용한 오값)."""
    table = (
        _HEADER
        + '|-\n|01\n|"[[A]]"\n| rowspan="3" |Shared\n|1-10\n'
        + "|-\n"  # 빈 행
        + '|-\n|03\n|"[[C]]"\n|21-30\n|}'
    )
    rows = {r["title"]: r for r in _rows_of(table)}
    assert rows["C"]["episodes"] == "21-30"
    assert rows["C"]["artist"] == "Shared"


def test_display_text_templates_keep_the_first_positional_parameter() -> None:
    """`{{nihongo|표기|원어|로마자}}`의 렌더 표기는 첫 파라미터다(링크류 틀과 반대 관례)."""
    table = (
        _HEADER
        + '|-\n|01\n|{{nihongo|"Song Name"|曲名|Kyokumei}}\n|{{W|Artist Page|Artist}}\n|1-10\n|}'
    )
    rows = _rows_of(table)
    assert rows[0]["title"] == "Song Name"
    assert rows[0]["artist"] == "Artist"


@pytest.mark.parametrize(
    "raw", ["10-1", "0-5", "0", "1,000", "2147483648", "1-2147483648"],
    ids=["reversed", "zero-start", "zero", "thousands", "overflow", "overflow-end"],
)
def test_degenerate_ranges_are_rejected_instead_of_reaching_the_asset_table(raw) -> None:
    """자산 표 CHECK까지 흘러가면 그 예외가 **작품 수집 전체**를 멈춘다(마커까지 함께 소실)."""
    assert parse_episode_range(raw) is None


def test_merge_song_is_commutative() -> None:
    """`normalize_catalog`(표 순서)과 저장소 upsert(정렬 순서)가 같은 함수를 다른 순서로 부른다."""
    op = AnimeSong(
        anime_id=ANIME, kind=SONG_KIND_OPENING, title="We Go!", artist="K",
        span=EpisodeSpan(10, 20), episode_range="10-20", provenance=SONG_SOURCE_COLLECTED,
    )
    ed = AnimeSong(
        anime_id=ANIME, kind=SONG_KIND_ENDING, title="We Go!", artist="K",
        span=EpisodeSpan(5, 8), episode_range="5-8", provenance=SONG_SOURCE_COLLECTED,
    )
    forward, backward = merge_song(op, ed), merge_song(ed, op)
    assert forward.span == backward.span == EpisodeSpan(5, 20)  # 합집합 구간
    assert forward.episode_range == backward.episode_range == "10-20 / 5-8"


def test_catalog_recollection_replaces_the_stored_range_so_it_can_close_or_narrow() -> None:
    """위키 음악 표는 한 번의 수집이 곡의 전체 범위를 안다 — 저장된 수집 행을 갈아 끼운다.

    범위 끝이 06 뷰의 노출 기준이라, 합집합으로만 접으면 방영 중(`1156-`)이던 곡에 끝이 적혀도
    닫히지 않고 범위를 좁히는 교정도 반영되지 않는다.
    """
    base = AnimeSong(
        anime_id=ANIME, kind=SONG_KIND_OPENING, title="Luminous", artist="",
        span=EpisodeSpan(1156, None), episode_range="1156-", provenance=SONG_SOURCE_COLLECTED,
    )
    closed = replace(base, span=EpisodeSpan(1156, 1180), episode_range="1156-1180")
    assert merge_song(base, closed, authoritative=True).span == EpisodeSpan(1156, 1180)
    narrowed = replace(base, span=EpisodeSpan(1156, 1170), episode_range="1156-1170")
    assert merge_song(closed, narrowed, authoritative=True).span == EpisodeSpan(1156, 1170)
    # 잡마다 그 범위만 읽는 채널(회차 인포박스)은 종전대로 합집합이다.
    assert merge_song(base, closed).span == EpisodeSpan(1156, None)


def test_authoritative_recollection_still_does_not_overwrite_a_manual_song() -> None:
    manual = _song("Bink's Sake", SONG_SOURCE_MANUAL, 377)
    collected = _song("Bink's Sake", SONG_SOURCE_COLLECTED, 400)
    assert merge_song(manual, collected, authoritative=True) is manual


def test_open_range_dominates_the_merged_end() -> None:
    base = AnimeSong(
        anime_id=ANIME, kind=SONG_KIND_OPENING, title="X", artist="",
        span=EpisodeSpan(10, 20), episode_range="10-20", provenance=SONG_SOURCE_COLLECTED,
    )
    open_ended = replace(base, kind=SONG_KIND_ENDING, span=EpisodeSpan(30, None), episode_range="30-")
    assert merge_song(base, open_ended).span == EpisodeSpan(10, None)
    assert merge_song(open_ended, base).span == EpisodeSpan(10, None)


# ── 회차 인포박스 원천 — 선행 설정 없는 곡 채널 ───────────────────────
@dataclass(frozen=True)
class _Song:
    """회차 인포박스 산출 대역(어댑터 `EpisodeSong`과 같은 모양)."""

    kind: str
    title: str


def test_episode_infobox_songs_fold_consecutive_episodes_into_one_span() -> None:
    """회차마다 행을 앉히면 오프닝 하나가 회차 수만큼 행이 되고 뷰가 같은 곡을 반복한다.

    작품 음악 표는 범위 표기를 읽어 축에 전개했는데, 인포박스는 그 반대로 회차별 정답이 온다.
    같은 (종류·곡명)이 이어지면 접어서 표에서 오던 것과 같은 모양으로 만든다.
    """
    per = {
        1: (_Song("OP", "We Are!"), _Song("ED", "Memories")),
        2: (_Song("OP", "We Are!"), _Song("ED", "Memories")),
    }

    songs = music.songs_from_episode_infobox(21, per)

    assert {(s.kind, s.title, s.episode_range) for s in songs} == {
        ("OP", "We Are!", "1-2"),
        ("ED", "Memories", "1-2"),
    }


def test_a_gap_between_episodes_breaks_the_span() -> None:
    """빈 자리를 메우면 확인하지 않은 회차까지 그 곡이 흘렀다고 말하게 된다."""
    per = {1: (_Song("OP", "We Are!"),), 3: (_Song("OP", "We Are!"),)}

    assert sorted(s.episode_range for s in music.songs_from_episode_infobox(21, per)) == ["1", "3"]


def test_an_episode_with_no_song_slot_yields_nothing() -> None:
    """곡 칸이 없는 위키는 빈 산출이 정상이다(실측 귀멸) — 그 작품은 수기 채널이 받는다."""
    assert music.songs_from_episode_infobox(21, {1: (), 2: ()}) == ()


def test_a_song_kind_outside_the_vocabulary_is_dropped() -> None:
    """어휘 밖 종류를 자산으로 앉히면 계약 검증이 뒤에서 터진다 — 읽는 자리에서 거른다."""
    assert music.songs_from_episode_infobox(21, {1: (_Song("theme", "X"),)}) == ()
