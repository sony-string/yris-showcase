"""곡 자산 → 06 결정론 delta → 링크 트랙 — LLM 비경유 경로 전 구간.

대상: `pipeline.store_bridge.MusicDeltaAppender`(주제 키 민팅·회차 좌표·멱등 append·provenance)와
`pipeline.store_bridge.DeltaSongCatalog`(링크 매칭 입력). 이 경로에 LLM 호출은 없다 — 입력은 위키
표(또는 수기 등록)이고 산출은 결정적이다.

접속 실측: 원피스 1~3화 = `We Are!`·`Memories` 2곡이 delta로 앉고, 그 (곡명·가수)가 그대로 링크
매칭 질의로 흘러 `song_link` 행이 생긴다(실검수의 "삽입곡 0건"이 닫히는 지점).
"""

from __future__ import annotations

from datetime import UTC, datetime

from adapters.base import Backoff
from adapters.fandom import FandomAdapter
from adapters.http_fandom import FandomTransport
from adapters.youtube import YoutubeCandidate, YoutubeVideoDetail
from observability.trace import CollectingAlertSink, RunObserver
from orchestration.nodes import NodeContext
from pipeline.collect.music import (
    SONG_KIND_INSERT,
    SONG_KIND_OPENING,
    SONG_SOURCE_MANUAL,
    AnimeSong,
    EpisodeSpan,
    normalize_catalog,
)
from pipeline.extract.delta import DeltaFact
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import DELTA_PROVENANCE_COLLECTED, Block, DeltaKind, Lane
from pipeline.process.song_matching import SongLinkDeps, collect_song_links
from pipeline.process.song_store import InMemorySongLinkStore
from pipeline.store_bridge import DeltaSongCatalog, MusicDeltaAppender
from registry.entity import normalize_slug

from tests.support.builders import config_snapshot, make_spec
from tests.support.fandom_snapshots import (
    MUSIC_PAGE,
    MUSIC_SECTIONS,
    ONEPIECE_HOST,
    SnapshotWikiClient,
    snapshot_session,
)
from tests.support.process_builders import FakeYoutubeSource, song_link_config

ANIME = 7
NOW = datetime(2026, 7, 30, 12, 0, tzinfo=UTC)
_AXIS = frozenset(range(1, 1201))


def _real_songs() -> tuple[AnimeSong, ...]:
    session = snapshot_session(SnapshotWikiClient())
    adapter = FandomAdapter(
        FandomTransport(session=session, wiki_host=ONEPIECE_HOST), backoff=Backoff()
    )
    catalog = adapter.fetch_music_catalog(MUSIC_PAGE, MUSIC_SECTIONS)
    return normalize_catalog(ANIME, catalog.rows, axis_ordinals=_AXIS).songs


def _song(title: str, *, start: int, kind: str = SONG_KIND_OPENING, artist: str = "") -> AnimeSong:
    return AnimeSong(
        anime_id=ANIME,
        kind=kind,
        title=title,
        artist=artist,
        span=EpisodeSpan(start, start),
        episode_range=str(start),
        provenance=SONG_SOURCE_MANUAL,
    )


def _active(store: InMemoryDeltaStore, ordinal: int):
    return store.active_version(ANIME, ordinal, Block.MUSIC_RELEASES)


# ── 결정론 delta append ──────────────────────────────────────────────
def test_song_delta_lands_on_the_first_appearance_episode_with_a_topic_key() -> None:
    store = InMemoryDeltaStore()
    MusicDeltaAppender(delta_store=store).append(ANIME, _real_songs())

    version = _active(store, 1)
    assert version is not None
    assert version.provenance == DELTA_PROVENANCE_COLLECTED  # LLM 비경유 결정론 유래(0049)
    assert version.lane is Lane.CANON
    assert version.max_episode_touched == 1  # 코드 스탬프(회차 좌표는 코드 스탬프) — 첫 등장 회차
    keys = sorted(fact.fold_key for fact in version.facts)
    assert keys == [
        f"{ANIME}:music-releases:{normalize_slug('Memories')}",
        f"{ANIME}:music-releases:{normalize_slug('We Are!')}",
    ]
    assert all(fact.kind is DeltaKind.NEW for fact in version.facts)


def test_each_delta_fact_carries_exactly_one_song_with_contract_slots() -> None:
    """06 `array_bounds` 상한 1 = 주제어 단일성 — payload 항목이 곡 하나여야 키가 안 갈린다."""
    store = InMemoryDeltaStore()
    MusicDeltaAppender(delta_store=store).append(ANIME, _real_songs())
    facts = {fact.fold_key: fact for fact in _active(store, 1).facts}
    item = facts[f"{ANIME}:music-releases:{normalize_slug('We Are!')}"].payload["music"]
    assert len(item) == 1
    assert item[0]["title"] == "We Are!"
    assert item[0]["artist"] == "Hiroshi Kitadani"
    assert item[0]["type"] == SONG_KIND_OPENING
    # 곡 해설은 수집 원천에 없다 — 발명하지 않고 빈 슬롯으로 둔다(계약 필수 필드).
    # 해설 계열은 payload에 실리지 않는다 — 검수 표면 전용(뷰 계약에서 폐지).
    assert "description" not in item[0]
    assert "summaryDescription" not in item[0]
    # 인용 없음 — 근거가 줄거리 라인이 아니라 작품 음악 표다(라인 앵커 축 자체가 없다).
    assert facts[f"{ANIME}:music-releases:{normalize_slug('We Are!')}"].citations == ()


def test_song_fact_carries_the_range_end_so_the_view_can_drop_finished_songs() -> None:
    """범위 끝은 사실에 실린다 — 범위가 바뀌면 delta가 바뀌어 그 곡의 뷰가 다시 만들어진다."""
    ranged = AnimeSong(
        anime_id=ANIME,
        kind=SONG_KIND_OPENING,
        title="Shinzou wo Sasageyo!",
        artist="Linked Horizon",
        span=EpisodeSpan(26, 37),
        episode_range="26-37",
        provenance=SONG_SOURCE_MANUAL,
    )
    open_ended = _song("Still Airing", start=40)
    open_ended = AnimeSong(**{**open_ended.__dict__, "span": EpisodeSpan(40, None)})
    store = InMemoryDeltaStore()
    MusicDeltaAppender(delta_store=store).append(ANIME, [ranged, open_ended])

    assert _active(store, 26).facts[0].payload["music"][0]["lastEpisode"] == 37
    assert _active(store, 40).facts[0].payload["music"][0]["lastEpisode"] is None


def test_changing_only_the_range_end_appends_a_new_version() -> None:
    store = InMemoryDeltaStore()
    appender = MusicDeltaAppender(delta_store=store)
    song = AnimeSong(
        anime_id=ANIME,
        kind=SONG_KIND_OPENING,
        title="Red Swan",
        artist="",
        span=EpisodeSpan(38, 48),
        episode_range="38-48",
        provenance=SONG_SOURCE_MANUAL,
    )
    appender.append(ANIME, [song])
    first = _active(store, 38)
    appender.append(ANIME, [AnimeSong(**{**song.__dict__, "span": EpisodeSpan(38, 49)})])
    second = _active(store, 38)
    assert second.version > first.version
    assert second.facts[0].payload["music"][0]["lastEpisode"] == 49


def test_reappending_the_same_songs_is_idempotent() -> None:
    """증분 잡이 매번 도는 경로다 — 재실행이 버전 체인을 부풀리면 안 된다."""
    store = InMemoryDeltaStore()
    appender = MusicDeltaAppender(delta_store=store)
    songs = _real_songs()
    first = appender.append(ANIME, songs)
    second = appender.append(ANIME, songs)

    assert first.appended and not first.skipped
    assert second.skipped == first.appended and not second.appended
    assert len(store.all_versions(ANIME, 1, Block.MUSIC_RELEASES)) == 1


def test_changed_song_appends_a_new_version_and_keeps_the_other_facts() -> None:
    store = InMemoryDeltaStore()
    appender = MusicDeltaAppender(delta_store=store)
    appender.append(ANIME, (_song("A", start=1), _song("B", start=1)))
    appender.append(ANIME, (_song("A", start=1, artist="Fixed"), _song("B", start=1)))

    versions = store.all_versions(ANIME, 1, Block.MUSIC_RELEASES)
    assert len(versions) == 2  # append-only(델타는 추가 전용·과거 불변) — 과거 버전 불변
    active = _active(store, 1)
    payloads = {f.fold_key: f.payload["music"][0] for f in active.facts}
    assert len(payloads) == 2  # 안 바뀐 곡이 활성 버전에서 사라지지 않는다
    assert payloads[f"{ANIME}:music-releases:a"]["artist"] == "Fixed"


def test_songs_sharing_a_fold_key_are_reported_instead_of_silently_dropped() -> None:
    """자산 행은 둘인데 주제 키가 같은 경우(대소문자만 다른 곡명) — 조용한 소실 금지(조용한 성공 금지)."""
    store = InMemoryDeltaStore()
    outcome = MusicDeltaAppender(delta_store=store).append(
        ANIME, (_song("We Are!", start=1), _song("we are!", start=5))
    )
    assert outcome.collisions == (("We Are!", "we are!"),)
    assert _active(store, 5) is None  # 두 번째 곡은 실리지 않았고 그 사실이 올라온다


def test_manual_and_collected_songs_share_the_same_delta_path() -> None:
    """ — 등록 채널의 곡도 같은 결정론 경로로 06 delta가 된다(insert 종류 포함)."""
    store = InMemoryDeltaStore()
    MusicDeltaAppender(delta_store=store).append(
        ANIME, (_song("Bink's Sake", start=377, kind=SONG_KIND_INSERT, artist="Brook"),)
    )
    version = _active(store, 377)
    assert version.provenance == DELTA_PROVENANCE_COLLECTED
    assert version.facts[0].payload["music"][0]["type"] == SONG_KIND_INSERT


def test_lane_stamp_comes_from_the_axis_not_from_the_song() -> None:
    store = InMemoryDeltaStore()
    appender = MusicDeltaAppender(
        delta_store=store, lanes=lambda _a, _n: (Lane.FILLER, "arc-1")
    )
    appender.append(ANIME, (_song("Filler Theme", start=100),))
    version = _active(store, 100)
    assert version.lane is Lane.FILLER
    assert version.filler_arc_id == "arc-1"


# ── 링크 트랙 접속 ───────────────────────────────────────────────────
def test_delta_song_catalog_feeds_the_link_track_for_episodes_one_to_three() -> None:
    """실측 접속 — 1~3화 2곡이 카탈로그로 나오고 그대로 링크 매칭 질의가 된다."""
    store = InMemoryDeltaStore()
    MusicDeltaAppender(delta_store=store).append(ANIME, _real_songs())
    catalog = DeltaSongCatalog(delta_store=store, ordinals=lambda _a: [1, 2, 3])

    songs = catalog.songs(ANIME)
    assert [(s.title, s.artist, s.episode) for s in songs] == [
        ("Memories", "Maki Otsuki", 1),
        ("We Are!", "Hiroshi Kitadani", 1),
    ]
    assert [s.song_key for s in songs] == [
        f"{ANIME}:music-releases:{normalize_slug('Memories')}",
        f"{ANIME}:music-releases:{normalize_slug('We Are!')}",
    ]
    # 재물질화 트리거의 축 — delta 단위 id가 그 곡 delta를 정확히 가리킨다(본문 해시까지 그 버전의 것).
    version = store.active_version(ANIME, 1, Block.MUSIC_RELEASES)
    assert version is not None
    assert songs[0].delta_id == f"{ANIME}:1:music-releases:{songs[0].song_key}:{version.body_hash}"
    assert [s.query for s in songs] == ["Maki Otsuki Memories", "Hiroshi Kitadani We Are!"]


def test_song_link_rows_are_created_from_the_deterministic_catalog() -> None:
    """`song_link` 행 생성까지 — 입력이 0이던 링크 트랙이 실제로 후보를 적재한다."""
    delta_store = InMemoryDeltaStore()
    MusicDeltaAppender(delta_store=delta_store).append(ANIME, _real_songs())
    catalog = DeltaSongCatalog(delta_store=delta_store, ordinals=lambda _a: [1, 2, 3])

    refs = catalog.songs(ANIME)
    youtube = FakeYoutubeSource(
        responses={
            ref.query: [
                YoutubeCandidate(
                    video_id=f"vid-{index}", title=ref.title, channel_title=f"{ref.artist} - Topic"
                )
            ]
            for index, ref in enumerate(refs)
        },
        details={
            f"vid-{index}": YoutubeVideoDetail(
                video_id=f"vid-{index}",
                category_id="10",
                licensed_content=True,
                channel_title=f"{ref.artist} - Topic",
            )
            for index, ref in enumerate(refs)
        },
    )
    link_store = InMemorySongLinkStore()
    deps = SongLinkDeps(
        store=link_store,
        catalog=catalog,
        config=song_link_config(),
        clock=lambda: NOW,
        youtube=youtube,
        anime_title_of=lambda _anime_id: "One Piece",
    )
    spec = make_spec(anime_id=ANIME)
    ctx = NodeContext(
        job=spec,
        config=config_snapshot(),
        observer=RunObserver.for_job(spec.job_id, CollectingAlertSink()),
    )
    outcome = collect_song_links(ANIME, deps, ctx)

    assert outcome.persisted == 2  # 곡 2건 × YouTube 1플랫폼
    rows = link_store.links(ANIME)
    assert sorted({row.song_title for row in rows}) == ["Memories", "We Are!"]
    assert sorted(youtube.search_calls) == ["Hiroshi Kitadani We Are!", "Maki Otsuki Memories"]


def test_link_track_sees_nothing_when_no_song_source_is_wired() -> None:
    """원천 미배선 작품은 카탈로그가 빈다 — 링크 수집이 0콜로 조용히 지나간다(정상)."""
    catalog = DeltaSongCatalog(delta_store=InMemoryDeltaStore(), ordinals=lambda _a: [1, 2, 3])
    assert catalog.songs(ANIME) == []


def test_existence_check_uses_the_same_axis_as_append() -> None:
    """러너 2단 검증 ② — 존재 검사가 append와 다른 축을 보면 재실행마다 드리프트 마커가 뜬다."""
    store = InMemoryDeltaStore()
    appender = MusicDeltaAppender(delta_store=store)
    songs = _real_songs()

    assert appender.is_current(ANIME, songs) is False  # 아직 아무것도 없다
    appender.append(ANIME, songs)
    assert appender.is_current(ANIME, songs) is True  # append 직후 = 무동작 상태
    assert appender.append(ANIME, songs).appended == ()  # 실제로 무동작

    changed = (*songs[1:], _song(songs[0].title, start=songs[0].span.start, artist="Changed"))
    assert appender.is_current(ANIME, changed) is False  # 값이 바뀌면 다시 실행 대상


# ── 자산 축소·개명·좌표 이동 반영(반증 라운드 회귀) ──────────────────
def _appender(store: InMemoryDeltaStore, *, axis: tuple[int, ...] = tuple(range(1, 1201))):
    return MusicDeltaAppender(delta_store=store, ordinals=lambda _a: list(axis))


def test_song_removed_from_the_catalog_leaves_the_view() -> None:
    """위키 표 개정·오등록 철회가 뷰에 반영된다 — 옛 사실이 남으면 뷰가 영구히 스테일해진다."""
    store = InMemoryDeltaStore()
    appender = _appender(store)
    appender.append(ANIME, (_song("A", start=1), _song("B", start=1)))

    outcome = appender.append(ANIME, (_song("A", start=1),))

    assert outcome.appended == (1,)
    keys = {fact.fold_key for fact in _active(store, 1).facts}
    assert keys == {f"{ANIME}:music-releases:a"}
    assert len(store.all_versions(ANIME, 1, Block.MUSIC_RELEASES)) == 2  # 과거 버전 불변


def test_emptying_the_catalog_clears_the_block() -> None:
    store = InMemoryDeltaStore()
    appender = _appender(store)
    appender.append(ANIME, (_song("A", start=1),))

    appender.append(ANIME, ())

    assert _active(store, 1).facts == ()  # 명시적으로 빈 버전(append-only 안에서의 철회)
    assert appender.is_current(ANIME, ()) is True


def test_retitled_song_replaces_the_old_key_instead_of_duplicating() -> None:
    """오타 교정이 교체가 아니라 추가가 되면 같은 곡이 뷰에 두 줄로 실린다."""
    store = InMemoryDeltaStore()
    appender = _appender(store)
    appender.append(ANIME, (_song("Wi Ar!", start=1),))

    appender.append(ANIME, (_song("We Are!", start=1),))

    titles = [fact.payload["music"][0]["title"] for fact in _active(store, 1).facts]
    assert titles == ["We Are!"]


def test_moving_a_song_to_a_later_episode_clears_the_earlier_chain() -> None:
    """좌표 교정은 **게이팅 방향** 사고다 — 옛 회차 체인이 남으면 미방영 곡이 경계 이전에 노출된다."""
    store = InMemoryDeltaStore()
    appender = _appender(store)
    appender.append(ANIME, (_song("Bink's Sake", start=1),))

    appender.append(ANIME, (_song("Bink's Sake", start=377),))

    assert _active(store, 1).facts == ()  # 1화 뷰에서 사라진다
    expected_key = f"{ANIME}:music-releases:" + normalize_slug("Bink's Sake")
    assert [f.fold_key for f in _active(store, 377).facts] == [expected_key]
    # 카탈로그도 옮겨간 체인 하나만 본다(링크 행의 delta_id ↔ 뷰 delta 어긋남 차단).
    catalog = DeltaSongCatalog(delta_store=store, ordinals=lambda _a: list(range(1, 400)))
    assert [(s.episode, s.delta_id.split(":")[1]) for s in catalog.songs(ANIME)] == [(377, "377")]


def test_foreign_facts_on_the_same_chain_are_never_dropped() -> None:
    """다른 경로(추출·보강)가 만든 버전의 사실은 결정론 경로가 지우지 않는다."""
    store = InMemoryDeltaStore()
    foreign = DeltaFact(
        block=Block.MUSIC_RELEASES,
        kind=DeltaKind.NEW,
        fold_key=f"{ANIME}:music-releases:from-llm",
        payload={"music": [{"title": "From LLM"}]},
        citations=(),
    )
    store.append_version(
        anime_id=ANIME,
        episode_ordinal=1,
        block=Block.MUSIC_RELEASES,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[foreign],
        provenance="extracted",
    )

    _appender(store).append(ANIME, (_song("A", start=1),))

    keys = {fact.fold_key for fact in _active(store, 1).facts}
    assert keys == {f"{ANIME}:music-releases:from-llm", f"{ANIME}:music-releases:a"}


def test_plan_order_does_not_depend_on_the_store_iteration_order() -> None:
    """자산 정렬 콜레이션이 어댑터마다 달라도 fold 키 선점(= 게시되는 곡)은 같아야 한다."""
    store = InMemoryDeltaStore()
    appender = _appender(store)
    rows = (_song("Zero", start=1, artist="Kanjani"), _song("zero", start=1, artist="W-inds"))

    forward, _ = appender.plan(ANIME, rows)
    backward, _ = appender.plan(ANIME, tuple(reversed(rows)))

    assert [f.payload for f in forward[1]] == [f.payload for f in backward[1]]
    assert forward[1][0].payload["music"][0]["artist"] == "Kanjani"  # 코드포인트 순 선점
