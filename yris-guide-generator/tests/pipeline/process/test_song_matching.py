"""삽입곡 링크 실행부 — 후보 수집·재검증·명령 소화(FR-19).

(재검증 사멸 전이·마커·재수집 큐·재물질화 트리거) ·(Spotify 차단 → 수기 강등) ·
(쿼터 소진 → 미수집 마커·다음 잡 이월) ·(`videos.list` 보강 콜 배선)의 규칙 검증분.
실 API 0·LLM 0 — 전부 픽스처 어댑터다.
"""

from __future__ import annotations

import uuid
from dataclasses import replace
from datetime import UTC, datetime, timedelta

from adapters.spotify import SpotifyCandidate
from adapters.youtube import YoutubeCandidate, YoutubeVideoDetail
from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.nodes import NodeContext
from orchestration.store import ReviewCommand
from pipeline.process.song_link import (
    SUPERSEDED_REASON,
    LinkPlatform,
    LinkStatus,
    SongLink,
    SongRef,
    link_id_for,
    pending_link_id,
)
from pipeline.process.song_matching import (
    SongLinkDeps,
    collect_song_links,
    has_pending_collection,
    make_song_link_confirm_digester,
    make_song_link_reject_digester,
    revalidate_song_links,
)
from pipeline.process.song_store import InMemorySongLinkStore

from tests.support.builders import config_snapshot, make_spec
from tests.support.process_builders import (
    FakeSongCatalog,
    FakeSpotifySource,
    FakeYoutubeSource,
    song_link_config,
)

ANIME = 42
NOW = datetime(2026, 7, 28, 12, 0, tzinfo=UTC)

OP1 = SongRef(
    anime_id=ANIME,
    song_key="op1",
    title="Kaikai Kitan",
    artist="Eve",
    delta_id="delta-op1",
    episode=1,
)
ED1 = SongRef(
    anime_id=ANIME,
    song_key="ed1",
    title="Lost in Paradise",
    artist="ALI",
    delta_id="delta-ed1",
    episode=1,
)


def _ctx(sink: CollectingAlertSink) -> NodeContext:
    spec = make_spec(anime_id=ANIME)
    return NodeContext(
        job=spec, config=config_snapshot(), observer=RunObserver.for_job(spec.job_id, sink)
    )


def _detail(video_id: str, *, music: bool = True) -> YoutubeVideoDetail:
    return YoutubeVideoDetail(
        video_id=video_id,
        category_id="10" if music else "22",
        licensed_content=music,
        channel_title="Eve - Topic",
    )


def _deps(
    *,
    songs: tuple[SongRef, ...] = (OP1,),
    youtube: FakeYoutubeSource | None = None,
    spotify: FakeSpotifySource | None = None,
    store: InMemorySongLinkStore | None = None,
    now: datetime = NOW,
    triggers: list[SongRef] | None = None,
    **config_overrides,
) -> SongLinkDeps:
    return SongLinkDeps(
        store=store or InMemorySongLinkStore(),
        catalog=FakeSongCatalog({ANIME: songs}),
        config=song_link_config(**config_overrides),
        clock=lambda: now,
        youtube=youtube,
        spotify=spotify,
        anime_title_of=lambda _anime_id: "Jujutsu Kaisen",
        rematerialize=(triggers.append if triggers is not None else None),
    )


def _youtube_source(**overrides) -> FakeYoutubeSource:
    base = {
        "responses": {
            OP1.query: [
                YoutubeCandidate(video_id="vid-exact", title="Kaikai Kitan", channel_title="Eve - Topic"),
                YoutubeCandidate(video_id="vid-cover", title="Kaikai Kitan (Cover)", channel_title="fan"),
            ]
        },
        "details": {"vid-exact": _detail("vid-exact"), "vid-cover": _detail("vid-cover")},
    }
    base.update(overrides)
    return FakeYoutubeSource(**base)


def _markers(sink: CollectingAlertSink) -> list[str]:
    return [m.detail for m in sink.of_kind(MarkerKind.ISOLATION)]


# ── 후보 수집 ────────────────────────────────────────────────────────
def test_collection_persists_ranked_candidates_with_minimal_identifiers() -> None:
    sink = CollectingAlertSink()
    deps = _deps(youtube=_youtube_source())
    outcome = collect_song_links(ANIME, deps, _ctx(sink))
    rows = deps.store.links(ANIME)
    assert outcome.persisted == 2
    assert {row.external_id for row in rows} == {"vid-exact", "vid-cover"}
    top = max(rows, key=lambda r: r.match_score or 0)
    assert top.external_id == "vid-exact"  # 완전일치가 cover를 이긴다
    assert top.status is LinkStatus.CANDIDATE
    assert top.url == "https://www.youtube.com/watch?v=vid-exact"
    assert top.song_title == OP1.title and top.artist == OP1.artist


def test_collection_stamps_verification_time_from_the_enrichment_call() -> None:
    """수집 콜 자체가 생존 확인이다 — 방금 확인한 링크를 곧바로 due로 만들지 않는다."""
    deps = _deps(youtube=_youtube_source())
    collect_song_links(ANIME, deps, _ctx(CollectingAlertSink()))
    assert all(row.last_verified_at == NOW for row in deps.store.links(ANIME))


def test_youtube_enrichment_runs_as_one_batched_videos_call() -> None:
    """ — search 후보를 모아 `videos.list` 배치로 보강한다(곡마다 따로 부르지 않는다)."""
    source = _youtube_source(
        responses={
            OP1.query: [YoutubeCandidate(video_id="vid-a", title="Kaikai Kitan")],
            ED1.query: [YoutubeCandidate(video_id="vid-b", title="Lost in Paradise")],
        },
        details={"vid-a": _detail("vid-a"), "vid-b": _detail("vid-b")},
    )
    deps = _deps(songs=(OP1, ED1), youtube=source)
    collect_song_links(ANIME, deps, _ctx(CollectingAlertSink()))
    assert source.video_batches == [("vid-a", "vid-b")]
    assert len(source.search_calls) == 2


def test_candidates_missing_from_the_enrichment_response_are_dropped() -> None:
    """보강 응답 부재 = 삭제·비공개 — 수집 시점 사멸분을 후보로 올리지 않는다."""
    source = _youtube_source(details={"vid-exact": _detail("vid-exact")})
    deps = _deps(youtube=source)
    collect_song_links(ANIME, deps, _ctx(CollectingAlertSink()))
    assert [row.external_id for row in deps.store.links(ANIME)] == ["vid-exact"]


def test_quota_exhaustion_marks_remaining_songs_and_carries_them_over() -> None:
    """ — 쿼터 소진은 런을 죽이지 않는다: 확보분 유지 + 잔여 곡 미수집 마커(다음 잡 이월)."""
    sink = CollectingAlertSink()
    source = _youtube_source(
        responses={OP1.query: [YoutubeCandidate(video_id="vid-a", title="Kaikai Kitan")]},
        details={"vid-a": _detail("vid-a")},
        quota_after=1,
    )
    deps = _deps(songs=(OP1, ED1), youtube=source)
    outcome = collect_song_links(ANIME, deps, _ctx(sink))
    assert outcome.quota_exhausted is True
    assert outcome.uncollected == ["ed1/youtube"]
    assert [row.external_id for row in deps.store.links(ANIME)] == ["vid-a"]
    assert any("쿼터 소진" in detail for detail in _markers(sink))


def test_carried_over_song_is_collected_on_the_next_run() -> None:
    """이월에 별도 상태가 필요 없다 — 행이 없으니 다음 잡이 그 곡을 다시 대상으로 잡는다."""
    store = InMemorySongLinkStore()
    responses = {
        OP1.query: [YoutubeCandidate(video_id="vid-a", title="Kaikai Kitan")],
        ED1.query: [YoutubeCandidate(video_id="vid-b", title="Lost in Paradise")],
    }
    details = {"vid-a": _detail("vid-a"), "vid-b": _detail("vid-b")}
    first = _deps(
        songs=(OP1, ED1),
        store=store,
        youtube=_youtube_source(responses=responses, details=details, quota_after=1),
    )
    collect_song_links(ANIME, first, _ctx(CollectingAlertSink()))
    second = _deps(
        songs=(OP1, ED1),
        store=store,
        youtube=_youtube_source(responses=responses, details=details),
    )
    collect_song_links(ANIME, second, _ctx(CollectingAlertSink()))
    assert {row.external_id for row in store.links(ANIME)} == {"vid-a", "vid-b"}


def test_spotify_access_denial_degrades_to_manual_mode_without_silence() -> None:
    """ — 접근 차단: 수집 스킵 + 강등 마커(행 마커 영속) + 잔여 곡 미수집."""
    sink = CollectingAlertSink()
    store = InMemorySongLinkStore()
    store.upsert_link(replace(_spotify_link("track-old"), status=LinkStatus.REJECTED))
    deps = _deps(songs=(OP1, ED1), store=store, spotify=FakeSpotifySource(deny_after=0))
    outcome = collect_song_links(ANIME, deps, _ctx(sink))
    assert outcome.degraded_platforms == ["spotify"]
    assert outcome.uncollected == ["op1/spotify", "ed1/spotify"]
    assert all(row.platform_degraded for row in store.links(ANIME))
    assert any("수기 입력 강등" in detail for detail in _markers(sink))


def test_songs_found_while_blocked_get_a_manual_pending_row() -> None:
    """ — 차단 중 발견된 곡은 행 기반 검수 큐에 보이도록 수기 대기 행으로 남는다."""
    store = InMemorySongLinkStore()
    deps = _deps(songs=(OP1, ED1), store=store, spotify=FakeSpotifySource(deny_after=0))
    collect_song_links(ANIME, deps, _ctx(CollectingAlertSink()))
    pending = [r for r in store.links(ANIME) if r.status is LinkStatus.MANUAL_PENDING]
    assert {r.song_key for r in pending} == {"op1", "ed1"}
    assert all(r.external_id is None and r.url is None and r.match_score is None for r in pending)
    assert all(r.song_title and r.platform_degraded for r in pending)  # 곡명은 delta 조달
    assert all(r.verify_due_at is not None for r in pending)  # 기한 없는 행 0


def test_manual_pending_row_is_created_once_while_the_block_persists() -> None:
    """차단이 몇 잡을 가도 대기 항목은 곡·플랫폼당 1행이다(큐 오염 0)."""
    store = InMemorySongLinkStore()
    for _ in range(3):
        deps = _deps(songs=(OP1,), store=store, spotify=FakeSpotifySource(deny_after=0))
        collect_song_links(ANIME, deps, _ctx(CollectingAlertSink()))
    assert len(store.links(ANIME)) == 1


def test_recovered_collection_clears_the_manual_pending_row() -> None:
    """복구 후 자동 후보가 적재되면 수기 대기 행은 기각 정리된다."""
    store = InMemorySongLinkStore()
    blocked = _deps(songs=(OP1,), store=store, spotify=FakeSpotifySource(deny_after=0))
    collect_song_links(ANIME, blocked, _ctx(CollectingAlertSink()))
    recovered = _deps(
        songs=(OP1,),
        store=store,
        spotify=FakeSpotifySource(
            responses={
                OP1.query: [
                    SpotifyCandidate(track_id="track-a", name="Kaikai Kitan", artists=("Eve",))
                ]
            }
        ),
    )
    collect_song_links(ANIME, recovered, _ctx(CollectingAlertSink()))
    pending = store.get_link(pending_link_id(ANIME, "op1", LinkPlatform.SPOTIFY))
    assert pending.status is LinkStatus.REJECTED
    assert any(r.status is LinkStatus.CANDIDATE for r in store.links(ANIME))


def test_degradation_clears_when_calls_succeed_again() -> None:
    """강등 해제 = 이후 호출 성공 시 자동(영구 강등 아님)."""
    store = InMemorySongLinkStore()
    denied = _deps(songs=(OP1,), store=store, spotify=FakeSpotifySource(deny_after=0))
    collect_song_links(ANIME, denied, _ctx(CollectingAlertSink()))
    store.upsert_link(
        replace(_spotify_link("track-x"), status=LinkStatus.REJECTED, platform_degraded=True)
    )
    healthy = _deps(
        songs=(OP1,),
        store=store,
        spotify=FakeSpotifySource(
            responses={
                OP1.query: [
                    SpotifyCandidate(
                        track_id="track-a",
                        name="Kaikai Kitan",
                        artists=("Eve",),
                        album_name="Jujutsu Kaisen Opening",
                        isrc="JPX1",
                    )
                ]
            }
        ),
    )
    collect_song_links(ANIME, healthy, _ctx(CollectingAlertSink()))
    assert not any(row.platform_degraded for row in store.links(ANIME))


def test_songs_with_a_pending_or_approved_link_are_not_recollected() -> None:
    """쿼터·검수 큐 보호 — 이미 후보가 있거나 승인된 (곡, 플랫폼)은 다시 긁지 않는다."""
    source = _youtube_source()
    deps = _deps(youtube=source)
    collect_song_links(ANIME, deps, _ctx(CollectingAlertSink()))
    calls = len(source.search_calls)
    collect_song_links(ANIME, deps, _ctx(CollectingAlertSink()))
    assert len(source.search_calls) == calls
    assert len(deps.store.links(ANIME)) == 2  # 재실행이 후보를 부풀리지 않는다(멱등)


def test_rejected_identifier_is_not_resurrected_as_a_new_candidate() -> None:
    """반려 이력 유지 — 같은 영상이 다시 검색돼도 후보로 되살리지 않는다."""
    store = InMemorySongLinkStore()
    deps = _deps(store=store, youtube=_youtube_source())
    collect_song_links(ANIME, deps, _ctx(CollectingAlertSink()))
    for row in store.links(ANIME):
        store.upsert_link(replace(row, status=LinkStatus.REJECTED))
    collect_song_links(ANIME, _deps(store=store, youtube=_youtube_source()), _ctx(CollectingAlertSink()))
    assert all(row.status is LinkStatus.REJECTED for row in store.links(ANIME))


def test_song_without_any_candidate_leaves_an_uncollected_marker() -> None:
    """곡별 링크 미확보 잔량(MON-7) — 조용히 0건으로 끝내지 않는다."""
    sink = CollectingAlertSink()
    deps = _deps(youtube=FakeYoutubeSource())
    outcome = collect_song_links(ANIME, deps, _ctx(sink))
    assert outcome.uncollected == ["op1/youtube"]
    assert any("미수집" in detail for detail in _markers(sink))


# ── 후보 0 재검색 종료 조건 ───────────────────────────────────
def test_zero_result_song_is_not_researched_during_backoff() -> None:
    """: 후보 0 곡은 백오프 기한 전까지 다시 검색하지 않는다(무한 쿼터 누수 차단)."""
    store = InMemorySongLinkStore()
    source = FakeYoutubeSource()
    collect_song_links(ANIME, _deps(store=store, youtube=source), _ctx(CollectingAlertSink()))
    calls_after_first = len(source.search_calls)

    collect_song_links(ANIME, _deps(store=store, youtube=source), _ctx(CollectingAlertSink()))
    assert len(source.search_calls) == calls_after_first


def test_zero_result_song_is_researched_once_the_backoff_expires() -> None:
    """기한이 지나면 다시 대상이 된다 — 정지가 아니라 이월이다(상한 전까지)."""
    store = InMemorySongLinkStore()
    source = FakeYoutubeSource()
    collect_song_links(ANIME, _deps(store=store, youtube=source), _ctx(CollectingAlertSink()))
    calls_after_first = len(source.search_calls)

    later = NOW + timedelta(days=8)  # search_backoff_days=7 경과
    collect_song_links(ANIME, _deps(store=store, youtube=source, now=later), _ctx(CollectingAlertSink()))
    assert len(source.search_calls) > calls_after_first


def test_repeated_zero_results_stop_research_and_open_a_manual_pending_row() -> None:
    """실패 상한 초과 = 자동 재검색 정지 + 수기 대기 행(관례 — 곡이 큐에서 사라지지 않는다)."""
    store = InMemorySongLinkStore()
    source = FakeYoutubeSource()
    sink = CollectingAlertSink()
    at = NOW
    for _ in range(4):  # search_failure_limit=3 — 4회째에 상한 초과
        collect_song_links(ANIME, _deps(store=store, youtube=source, now=at), _ctx(sink))
        at += timedelta(days=365)  # 백오프는 항상 지난 상태로 둬 상한만 시험한다
    calls_at_limit = len(source.search_calls)

    pending = store.get_link(pending_link_id(ANIME, OP1.song_key, LinkPlatform.YOUTUBE))
    assert pending is not None
    assert pending.status is LinkStatus.MANUAL_PENDING
    assert any("재검색 정지" in detail for detail in _markers(sink))

    collect_song_links(ANIME, _deps(store=store, youtube=source, now=at), _ctx(sink))
    assert len(source.search_calls) == calls_at_limit  # 정지 후에는 콜이 늘지 않는다


def test_stopped_song_is_not_reported_as_incomplete_collection() -> None:
    """정지 곡이 완결도를 영구 미완결로 만들면 매 잡이 가공 단계에 재진입한다(같은 술어 공유)."""
    store = InMemorySongLinkStore()
    source = FakeYoutubeSource()
    at = NOW
    for _ in range(4):
        collect_song_links(ANIME, _deps(store=store, youtube=source, now=at), _ctx(CollectingAlertSink()))
        at += timedelta(days=365)
    assert not has_pending_collection(ANIME, _deps(store=store, youtube=source, now=at))


def test_backoff_is_cleared_once_a_candidate_is_finally_collected() -> None:
    """확보 성공은 실패 이력을 파기한다 — 다음 재수집(반려·사멸 후)이 백오프를 물려받지 않는다."""
    store = InMemorySongLinkStore()
    collect_song_links(ANIME, _deps(store=store, youtube=FakeYoutubeSource()), _ctx(CollectingAlertSink()))
    assert store.search_attempts(ANIME)

    later = NOW + timedelta(days=8)
    collect_song_links(
        ANIME, _deps(store=store, youtube=_youtube_source(), now=later), _ctx(CollectingAlertSink())
    )
    assert store.search_attempts(ANIME) == []


def test_quota_exhaustion_is_not_counted_as_a_zero_result_failure() -> None:
    """쿼터 소진은 이월이지 0 결과가 아니다 — 외부 장애가 곡을 수기 대기로 밀어내면 안 된다."""
    store = InMemorySongLinkStore()
    source = _youtube_source(quota_after=0)
    collect_song_links(ANIME, _deps(store=store, youtube=source), _ctx(CollectingAlertSink()))
    assert store.search_attempts(ANIME) == []
    assert store.get_link(pending_link_id(ANIME, OP1.song_key, LinkPlatform.YOUTUBE)) is None


def test_enrichment_failure_is_not_counted_as_a_zero_result_failure() -> None:
    """보강 콜 실패도 신호 미확보(이월)다 — 후보 자체가 없었던 경우와 구별한다."""
    from adapters.base import SourceApiError

    store = InMemorySongLinkStore()
    source = _youtube_source(videos_error=SourceApiError("youtube", 503, "youtube_videos"))
    collect_song_links(ANIME, _deps(store=store, youtube=source), _ctx(CollectingAlertSink()))
    assert store.search_attempts(ANIME) == []


def test_pending_collection_reports_completion_for_the_process_unit() -> None:
    """가공 단계 완결도 판정 — 신규 곡이 들어오면 다시 미완결이 된다."""
    deps = _deps(youtube=_youtube_source())
    assert has_pending_collection(ANIME, deps)
    collect_song_links(ANIME, deps, _ctx(CollectingAlertSink()))
    assert not has_pending_collection(ANIME, deps)
    grown = _deps(songs=(OP1, ED1), store=deps.store, youtube=_youtube_source())
    assert has_pending_collection(ANIME, grown)


# ── 재검증 ───────────────────────────────────────────────────────────
def _approved(video_id: str = "vid-a", *, due_at: datetime = NOW + timedelta(days=21)) -> SongLink:
    return SongLink(
        link_id=link_id_for(ANIME, "op1", LinkPlatform.YOUTUBE, video_id),
        anime_id=ANIME,
        song_key="op1",
        song_title=OP1.title,
        artist=OP1.artist,
        platform=LinkPlatform.YOUTUBE,
        external_id=video_id,
        url=f"https://www.youtube.com/watch?v={video_id}",
        status=LinkStatus.APPROVED,
        last_verified_at=NOW - timedelta(days=21),
        verify_due_at=due_at,
    )


_DUE = NOW - timedelta(seconds=1)  # 기한 도래(`now >= verify_due_at`)


def test_due_youtube_links_are_verified_in_one_batched_call() -> None:
    store = InMemorySongLinkStore()
    store.upsert_link(_approved("vid-a", due_at=_DUE))
    store.upsert_link(_approved("vid-b", due_at=_DUE))
    source = _youtube_source(details={"vid-a": _detail("vid-a"), "vid-b": _detail("vid-b")})
    deps = _deps(store=store, youtube=source)
    outcome = revalidate_song_links(ANIME, deps, _ctx(CollectingAlertSink()))
    assert outcome.verified == 2
    assert source.video_batches == [("vid-a", "vid-b")]
    assert all(row.last_verified_at == NOW for row in store.links(ANIME))


def test_fresh_links_are_left_alone() -> None:
    """due 판정식(경과 ≥ 임계)을 넘지 않은 링크는 콜 대상이 아니다(쿼터 보호)."""
    store = InMemorySongLinkStore()
    store.upsert_link(_approved(due_at=NOW + timedelta(days=1)))
    source = _youtube_source()
    revalidate_song_links(ANIME, _deps(store=store, youtube=source), _ctx(CollectingAlertSink()))
    assert source.video_batches == []


def test_dead_link_is_removed_purged_marked_and_retriggers_materialization() -> None:
    """ — 사멸 4종 세트: 상태 전이·식별자 파기 · 마커 · 재수집 추적 · 재물질화 트리거."""
    sink = CollectingAlertSink()
    triggers: list[SongRef] = []
    store = InMemorySongLinkStore()
    store.upsert_link(_approved("vid-gone", due_at=_DUE))
    deps = _deps(store=store, youtube=FakeYoutubeSource(details={}), triggers=triggers)
    outcome = revalidate_song_links(ANIME, deps, _ctx(sink))
    row = store.links(ANIME)[0]
    assert outcome.removed == 1
    assert row.status is LinkStatus.REMOVED
    assert row.external_id is None and row.url is None
    # 확인 자체는 성공했다(죽었음을 확인) — 죽음 표시는 상태 컬럼이고 실패 마커는 꺼진다.
    assert row.verify_failed is False and row.removed_reason
    assert row.song_key == "op1"  # 재수집·수기 후보 추적 근거는 남는다
    assert [ref.song_key for ref in triggers] == ["op1"]
    assert any("사멸" in detail for detail in _markers(sink))


def test_removed_link_makes_the_song_collectable_again() -> None:
    """재수집 큐 적재 — 사멸 후 그 곡은 다시 수집 대상이 된다(fallback 영구 고착 방지)."""
    store = InMemorySongLinkStore()
    store.upsert_link(_approved("vid-gone", due_at=_DUE))
    deps = _deps(store=store, youtube=FakeYoutubeSource(details={}))
    revalidate_song_links(ANIME, deps, _ctx(CollectingAlertSink()))
    assert has_pending_collection(ANIME, _deps(store=store, youtube=_youtube_source()))


def test_spotify_denial_during_revalidation_never_purges_live_links() -> None:
    """확인 불발(차단)을 사멸로 오인하면 살아 있는 링크를 파기한다 — 상태를 건드리지 않는다."""
    sink = CollectingAlertSink()
    store = InMemorySongLinkStore()
    store.upsert_link(_spotify_link("track-a"))
    deps = _deps(store=store, spotify=FakeSpotifySource(deny_after=0))
    outcome = revalidate_song_links(ANIME, deps, _ctx(sink))
    row = store.links(ANIME)[0]
    assert outcome.removed == 0
    assert row.status is LinkStatus.APPROVED and row.external_id == "track-a"
    assert row.platform_degraded is True
    assert any("강등" in detail for detail in _markers(sink))


def test_due_manual_link_is_picked_up_by_revalidation() -> None:
    store = InMemorySongLinkStore()
    store.upsert_link(replace(_approved("vid-a", due_at=_DUE), status=LinkStatus.MANUAL))
    source = _youtube_source(details={"vid-a": _detail("vid-a")})
    deps = _deps(store=store, youtube=source)
    assert revalidate_song_links(ANIME, deps, _ctx(CollectingAlertSink())).verified == 1


def test_due_links_without_a_wired_adapter_are_reported_not_ignored() -> None:
    """만료 초과 무마커 = 불합격 — 어댑터 미배선도 조용히 넘기지 않는다."""
    sink = CollectingAlertSink()
    store = InMemorySongLinkStore()
    store.upsert_link(_approved(due_at=_DUE))
    outcome = revalidate_song_links(ANIME, _deps(store=store), _ctx(sink))
    assert outcome.unverifiable
    assert any("미배선" in detail for detail in _markers(sink))


# ── 명령 소화 ────────────────────────────────────────────────────────
def _command(command_type: str, target: dict, correction: dict | None = None) -> ReviewCommand:
    return ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=ANIME,
        command_type=command_type,
        target_key=target,
        correction=correction,
    )


def _candidate_row(store: InMemorySongLinkStore, video_id: str = "vid-a") -> SongLink:
    row = SongLink(
        link_id=link_id_for(ANIME, "op1", LinkPlatform.YOUTUBE, video_id),
        anime_id=ANIME,
        song_key="op1",
        song_title=OP1.title,
        artist=OP1.artist,
        platform=LinkPlatform.YOUTUBE,
        external_id=video_id,
        url=f"https://www.youtube.com/watch?v={video_id}",
        match_score=3.0,
        status=LinkStatus.CANDIDATE,
        last_verified_at=NOW,
        verify_due_at=NOW + timedelta(days=21),
    )
    store.upsert_link(row)
    return row


def test_confirm_approves_the_candidate_and_triggers_rematerialization() -> None:
    triggers: list[SongRef] = []
    store = InMemorySongLinkStore()
    row = _candidate_row(store)
    deps = _deps(store=store, triggers=triggers)
    digest = make_song_link_confirm_digester(deps)
    assert digest(_command("song_link_confirm", {"link_id": str(row.link_id)}), _ctx(CollectingAlertSink()))
    assert store.get_link(row.link_id).status is LinkStatus.APPROVED
    assert [ref.song_key for ref in triggers] == ["op1"]


def test_reject_marks_the_candidate_rejected_and_keeps_the_history_row() -> None:
    store = InMemorySongLinkStore()
    row = _candidate_row(store)
    digest = make_song_link_reject_digester(_deps(store=store))
    assert digest(_command("song_link_reject", {"link_id": str(row.link_id)}), _ctx(CollectingAlertSink()))
    stored = store.get_link(row.link_id)
    assert stored.status is LinkStatus.REJECTED
    assert stored.external_id == "vid-a"  # 반려 이력(식별자)은 남는다 — 재검증·재수집 판정 근거


def test_redelivered_confirm_is_idempotent() -> None:
    """at-least-once 소화 — 같은 명령 재전달이 상태를 흔들지 않는다."""
    store = InMemorySongLinkStore()
    row = _candidate_row(store)
    digest = make_song_link_confirm_digester(_deps(store=store))
    command = _command("song_link_confirm", {"link_id": str(row.link_id)})
    assert digest(command, _ctx(CollectingAlertSink()))
    assert digest(command, _ctx(CollectingAlertSink()))
    assert store.get_link(row.link_id).status is LinkStatus.APPROVED


def test_command_for_a_missing_row_stays_unfulfilled() -> None:
    """대상 부재 = 비차단 잔존(False) + 마커 — 다음 증분 잡이 재시도한다."""
    sink = CollectingAlertSink()
    digest = make_song_link_confirm_digester(_deps())
    assert not digest(_command("song_link_confirm", {"link_id": str(uuid.uuid4())}), _ctx(sink))
    assert any("대상 행 부재" in detail for detail in _markers(sink))


def test_command_targeting_another_anime_is_not_digested() -> None:
    store = InMemorySongLinkStore()
    row = _candidate_row(store)
    store.upsert_link(replace(row, anime_id=99))
    sink = CollectingAlertSink()
    digest = make_song_link_confirm_digester(_deps(store=store))
    assert not digest(_command("song_link_confirm", {"link_id": str(row.link_id)}), _ctx(sink))
    assert any("범위 밖" in detail for detail in _markers(sink))


def test_confirm_on_a_dead_link_is_consumed_with_a_marker() -> None:
    """사멸 링크는 URL 자체가 없어 승인이 성립하지 않는다 — 마커를 남기고 명령을 소비한다."""
    sink = CollectingAlertSink()
    store = InMemorySongLinkStore()
    row = _candidate_row(store)
    store.upsert_link(
        replace(row, status=LinkStatus.REMOVED, external_id=None, url=None, removed_reason="삭제")
    )
    digest = make_song_link_confirm_digester(_deps(store=store))
    assert digest(_command("song_link_confirm", {"link_id": str(row.link_id)}), _ctx(sink))
    assert store.get_link(row.link_id).status is LinkStatus.REMOVED
    assert any("사멸" in detail for detail in _markers(sink))


def test_manual_url_creates_a_manual_row_holding_only_the_identifier() -> None:
    """수기 입력 — URL에서 최소 식별자만 뽑아 영속하고 점수는 남기지 않는다."""
    triggers: list[SongRef] = []
    deps = _deps(triggers=triggers)
    digest = make_song_link_confirm_digester(deps)
    command = _command(
        "song_link_confirm",
        {"anime_id": ANIME, "song_key": "op1", "platform": "youtube"},
        {"url": "https://www.youtube.com/watch?v=vid-manual&t=42"},
    )
    assert digest(command, _ctx(CollectingAlertSink()))
    row = deps.store.links(ANIME)[0]
    assert row.status is LinkStatus.MANUAL
    assert row.external_id == "vid-manual"
    assert row.url == "https://www.youtube.com/watch?v=vid-manual"  # 입력 문자열 원형 비보존
    assert row.match_score is None
    assert row.last_verified_at == NOW  # 입력 시각 = 첫 확인
    assert row.verify_due_at == NOW + timedelta(days=21)  # 기한 초기화 — 기한 없는 행 0
    assert row.song_title == OP1.title  # 곡명은 자체 수집 데이터(카탈로그)에서 조달
    assert [ref.song_key for ref in triggers] == ["op1"]


def test_manual_url_without_an_extractable_identifier_stays_unfulfilled() -> None:
    sink = CollectingAlertSink()
    digest = make_song_link_confirm_digester(_deps())
    command = _command(
        "song_link_confirm",
        {"song_key": "op1", "platform": "spotify"},
        {"url": "https://open.spotify.com/search/eve"},
    )
    assert not digest(command, _ctx(sink))
    assert any("식별자 추출 실패" in detail for detail in _markers(sink))


def test_manual_command_for_an_unknown_song_stays_unfulfilled() -> None:
    """곡명 조달원(기존 행·카탈로그)이 없으면 지어내지 않는다 — 비차단 잔존 + 마커(스펙 공백)."""
    sink = CollectingAlertSink()
    digest = make_song_link_confirm_digester(_deps(songs=()))
    command = _command(
        "song_link_confirm",
        {"song_key": "ghost", "platform": "youtube"},
        {"url": "https://youtu.be/vid-manual"},
    )
    assert not digest(command, _ctx(sink))
    assert any("곡 delta 부재" in detail for detail in _markers(sink))


def test_manual_song_title_comes_from_the_delta_not_from_existing_rows() -> None:
    """ — 곡명 정본은 삽입곡 delta(활성 버전) 하나다. 기존 행이 있어도 delta가 없으면 실패한다."""
    sink = CollectingAlertSink()
    store = InMemorySongLinkStore()
    _candidate_row(store)  # 같은 곡의 기존 행(옛 곡명 보유) — 조달원이 아니다
    digest = make_song_link_confirm_digester(_deps(songs=(), store=store))
    command = _command(
        "song_link_confirm",
        {"song_key": "op1", "platform": "youtube"},
        {"url": "https://youtu.be/vid-manual"},
    )
    assert not digest(command, _ctx(sink))
    assert not any(row.status is LinkStatus.MANUAL for row in store.links(ANIME))
    assert any("곡 delta 부재" in detail for detail in _markers(sink))


def test_missing_url_in_a_manual_command_stays_unfulfilled() -> None:
    sink = CollectingAlertSink()
    digest = make_song_link_confirm_digester(_deps())
    assert not digest(
        _command("song_link_confirm", {"song_key": "op1", "platform": "youtube"}), _ctx(sink)
    )
    assert any("형태 위반" in detail for detail in _markers(sink))


def test_unknown_platform_in_a_manual_command_stays_unfulfilled() -> None:
    sink = CollectingAlertSink()
    digest = make_song_link_confirm_digester(_deps())
    command = _command(
        "song_link_confirm",
        {"song_key": "op1", "platform": "soundcloud"},
        {"url": "https://youtu.be/vid-manual"},
    )
    assert not digest(command, _ctx(sink))
    assert any("형태 위반" in detail for detail in _markers(sink))


def test_second_confirm_supersedes_the_previous_approval() -> None:
    """ — 곡·플랫폼당 승인 1행: 새 승인이 기존 승인을 자동 기각(사유 '대체됨')한다."""
    sink = CollectingAlertSink()
    store = InMemorySongLinkStore()
    first = _candidate_row(store, "vid-a")
    second = _candidate_row(store, "vid-b")
    digest = make_song_link_confirm_digester(_deps(store=store))
    digest(_command("song_link_confirm", {"link_id": str(first.link_id)}), _ctx(sink))
    digest(_command("song_link_confirm", {"link_id": str(second.link_id)}), _ctx(sink))
    assert store.get_link(second.link_id).status is LinkStatus.APPROVED
    superseded = store.get_link(first.link_id)
    assert superseded.status is LinkStatus.REJECTED  # 반려 이력은 행으로 잔존
    assert superseded.removed_reason == SUPERSEDED_REASON
    assert len([r for r in store.links(ANIME) if r.is_publishable]) == 1
    assert any("승인 대체" in detail for detail in _markers(sink))


def test_manual_url_supersedes_an_existing_approved_candidate() -> None:
    """수기 확정도 같은 규칙을 탄다 — 승인 자격 행은 언제나 하나다."""
    store = InMemorySongLinkStore()
    row = _candidate_row(store, "vid-a")
    deps = _deps(store=store)
    digest = make_song_link_confirm_digester(deps)
    digest(_command("song_link_confirm", {"link_id": str(row.link_id)}), _ctx(CollectingAlertSink()))
    digest(
        _command(
            "song_link_confirm",
            {"song_key": "op1", "platform": "youtube"},
            {"url": "https://youtu.be/vid-manual"},
        ),
        _ctx(CollectingAlertSink()),
    )
    publishable = [r for r in store.links(ANIME) if r.is_publishable]
    assert [r.external_id for r in publishable] == ["vid-manual"]
    assert store.get_link(row.link_id).removed_reason == SUPERSEDED_REASON


def test_confirm_targeting_a_pending_row_is_marked_and_consumed() -> None:
    """수기 대기 행은 승인할 URL이 없다 — 수기 신규 형태로 재제출해야 한다."""
    sink = CollectingAlertSink()
    store = InMemorySongLinkStore()
    blocked = _deps(songs=(OP1,), store=store, spotify=FakeSpotifySource(deny_after=0))
    collect_song_links(ANIME, blocked, _ctx(CollectingAlertSink()))
    pending_id = pending_link_id(ANIME, "op1", LinkPlatform.SPOTIFY)
    digest = make_song_link_confirm_digester(_deps(store=store))
    assert digest(_command("song_link_confirm", {"link_id": str(pending_id)}), _ctx(sink))
    assert store.get_link(pending_id).status is LinkStatus.MANUAL_PENDING
    assert any("수기 대기 행" in detail for detail in _markers(sink))


# ── 소스 장애 격리(플랫폼 독립·배치 부분 성공) ─────────────────────
def _spotify_link(track_id: str, *, song_key: str = "op1", due_at: datetime = _DUE) -> SongLink:
    return SongLink(
        link_id=link_id_for(ANIME, song_key, LinkPlatform.SPOTIFY, track_id),
        anime_id=ANIME,
        song_key=song_key,
        song_title=OP1.title,
        platform=LinkPlatform.SPOTIFY,
        external_id=track_id,
        url=f"https://open.spotify.com/track/{track_id}",
        status=LinkStatus.APPROVED,
        last_verified_at=NOW - timedelta(days=40),
        verify_due_at=due_at,
    )


def test_youtube_source_failure_does_not_skip_spotify_revalidation() -> None:
    """한 플랫폼의 소스 장애가 다른 플랫폼의 due 재검증을 삼키면 그쪽은 무기한 미검증 보유가 된다."""
    from adapters.base import SourceApiError

    sink = CollectingAlertSink()
    store = InMemorySongLinkStore()
    store.upsert_link(_approved("vid-a", due_at=_DUE))
    store.upsert_link(_spotify_link("track-gone"))
    youtube = _youtube_source(videos_error=SourceApiError("youtube", 403, "youtube_videos", "forbidden"))
    spotify = FakeSpotifySource(alive={"track-gone": False})
    deps = _deps(store=store, youtube=youtube, spotify=spotify)

    outcome = revalidate_song_links(ANIME, deps, _ctx(sink))

    assert spotify.track_calls == ["track-gone"]  # YouTube 장애가 Spotify 조회를 막지 않는다
    assert outcome.removed == 1
    spotify_row = next(r for r in store.links(ANIME) if r.platform is LinkPlatform.SPOTIFY)
    assert spotify_row.status is LinkStatus.REMOVED
    youtube_row = next(r for r in store.links(ANIME) if r.platform is LinkPlatform.YOUTUBE)
    assert youtube_row.status is LinkStatus.APPROVED  # 판정 불발 — 상태 불변(사멸 오인 금지)
    assert str(youtube_row.link_id) in outcome.unverifiable
    assert any("재검증 미완" in detail for detail in _markers(sink))


def test_failed_enrichment_batch_keeps_the_verified_results_of_earlier_batches() -> None:
    """배치 실패가 앞 배치의 확인 결과까지 버리면 그 런의 재검증은 통째로 0이 된다."""
    from adapters.base import SourceApiError
    from adapters.youtube import VIDEOS_BATCH_SIZE

    sink = CollectingAlertSink()
    store = InMemorySongLinkStore()
    ids = [f"vid-{i:03d}" for i in range(VIDEOS_BATCH_SIZE + 1)]
    for video_id in ids:
        store.upsert_link(_approved(video_id, due_at=_DUE))
    youtube = _youtube_source(
        details={vid: _detail(vid) for vid in ids},
        videos_error=SourceApiError("youtube", 500, "youtube_videos"),
        videos_fail_after_batches=1,
    )
    deps = _deps(store=store, youtube=youtube)

    outcome = revalidate_song_links(ANIME, deps, _ctx(sink))

    assert len(youtube.video_batches) == 2
    assert outcome.verified == VIDEOS_BATCH_SIZE  # 첫 배치 결과는 살아남는다
    assert len(outcome.unverifiable) == 1  # 실패 배치의 1건만 미검증
    assert any("재검증 미완" in detail for detail in _markers(sink))


def test_enrichment_failure_during_collection_marks_the_song_uncollected() -> None:
    """보강 콜 실패는 '후보 0'과 다르다 — 신호 미확보 사유를 남기고 후보를 올리지 않는다."""
    from adapters.base import SourceApiError

    sink = CollectingAlertSink()
    deps = _deps(youtube=_youtube_source(videos_error=SourceApiError("youtube", 503, "youtube_videos")))
    outcome = collect_song_links(ANIME, deps, _ctx(sink))
    assert outcome.persisted == 0
    assert outcome.uncollected == ["op1/youtube"]
    assert deps.store.links(ANIME) == []
    assert any("보강 콜 실패" in detail for detail in _markers(sink))


def test_cleared_pending_row_never_reenters_the_verification_population() -> None:
    """수기 대기 해소가 남긴 식별자 없는 기각 행은 재검증 모수 밖이다.

    모수에 남으면 확인할 대상이 없는 채로 매 잡 "확인 실패"가 켜져 `verify_failed`(= 약관 준수 신호)에
    해소 불가능한 거짓 양성이 쌓인다 — 정리된 곡일수록 경보가 늘어나는 역방향 신호가 된다.
    """
    store = InMemorySongLinkStore()
    blocked = _deps(songs=(OP1,), store=store, spotify=FakeSpotifySource(deny_after=0))
    collect_song_links(ANIME, blocked, _ctx(CollectingAlertSink()))
    recovered = _deps(
        songs=(OP1,),
        store=store,
        spotify=FakeSpotifySource(
            responses={
                OP1.query: [
                    SpotifyCandidate(track_id="track-a", name="Kaikai Kitan", artists=("Eve",))
                ]
            }
        ),
    )
    collect_song_links(ANIME, recovered, _ctx(CollectingAlertSink()))

    cleared = store.get_link(pending_link_id(ANIME, "op1", LinkPlatform.SPOTIFY))
    assert cleared.status is LinkStatus.REJECTED and cleared.external_id is None

    # 기한을 한참 넘긴 시점에 재검증을 두 번 돌려도 그 행은 건드려지지 않는다.
    later = NOW + timedelta(days=400)
    for _ in range(2):
        deps = _deps(
            songs=(OP1,),
            store=store,
            now=later,
            spotify=FakeSpotifySource(alive={"track-a": True}),
        )
        outcome = revalidate_song_links(ANIME, deps, _ctx(CollectingAlertSink()))
        assert str(cleared.link_id) not in outcome.unverifiable
    assert store.get_link(cleared.link_id).verify_failed is False


def test_rejected_link_keeping_its_identifier_stays_in_the_population() -> None:
    """반대 방향 확인 — 식별자를 쥔 기각 행은 그대로 재검증 대상이다(재검증 또는 삭제)."""
    store = InMemorySongLinkStore()
    store.upsert_link(replace(_approved("vid-a", due_at=_DUE), status=LinkStatus.REJECTED))
    deps = _deps(store=store, youtube=_youtube_source(details={"vid-a": _detail("vid-a")}))
    assert revalidate_song_links(ANIME, deps, _ctx(CollectingAlertSink())).verified == 1
