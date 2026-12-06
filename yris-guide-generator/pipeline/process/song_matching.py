"""삽입곡 링크 실행부 — 후보 수집·재검증·명령 소화(결정론 전용, LLM 호출 0).

세 진입이 있고 전부 **비차단**이다(격리-진행형 — 링크는 게시를 막는 자산이 아니다):

  - `collect_song_links`     : 곡별 후보 수집(가공 단계). 쿼터 소진·플랫폼 차단은 런을 죽이지 않고
                               마커 + 다음 증분 잡 이월/수기 강등으로 흡수한다.
  - `revalidate_song_links`  : due(`now >= verify_due_at`) 링크 생존 확인(증분 잡 실행
                               모드). 사멸 = `removed` 전이 + 식별자 파기 + 마커 + 재물질화 트리거
                               (게시는 fallback으로 복귀). 확인 실패는 `verify_failed`로 남는다.
  - `make_song_link_*_digester` : 검수 명령 소화(승인·반려·수기 입력). 소화기 계약은 bool이다
                               (True=소화 완료 / False=비차단 잔존 — 다음 증분 잡 재시도).

**AI 격리**: 이 모듈은 `llm/`을 import하지 않는다. 검색 응답은 점수 함수와 최소 식별자
영속에만 닿고 프롬프트·임베딩 경로로 흐르지 않는다.
"""

from __future__ import annotations

from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING
from uuid import UUID

from adapters.base import AdapterError
from adapters.spotify import SpotifyAccessDenied, track_id_from_url, track_url
from adapters.youtube import (
    VIDEOS_BATCH_SIZE,
    YoutubeQuotaExceeded,
    video_id_from_url,
    video_url,
)
from observability.trace import MarkerKind

from pipeline.process.song_link import (
    SUPERSEDED_REASON,
    LinkPlatform,
    LinkStatus,
    ScoredCandidate,
    SongLink,
    SongRef,
    is_due,
    is_verifiable,
    link_id_for,
    mark_removed,
    mark_verified,
    mark_verify_failed,
    next_due_at,
    pending_link_id,
    rank,
    record_search_failure,
    score_spotify,
    score_youtube,
)

if TYPE_CHECKING:
    from collections.abc import Callable, Sequence
    from datetime import datetime

    from orchestration.nodes import NodeContext
    from orchestration.store import ReviewCommand

    from pipeline.process.ports import (
        SongCatalog,
        SongLinkStore,
        SpotifyLinkSource,
        YoutubeLinkSource,
    )
    from pipeline.process.song_config import SongLinkConfig
    from pipeline.process.song_link import SongSearchAttempt

# review_command 유형(링크 2종). **어휘 정본(`contracts.enums.COMMAND_TYPES`)의 확장은
# 소유**라 여기서는 소화기 등록 키로만 쓴다 — 적재 경로(계약 함수·CHECK)는 그 슬라이스 몫.
SONG_LINK_CONFIRM = "song_link_confirm"
SONG_LINK_REJECT = "song_link_reject"

# 마커 subject 접두(관측 집계 축 — MON-7 외부 링크 건전성).
_MARKER_PREFIX = "process:song-link"

# 사멸 사유(진단 문자열 — `removed_reason` 컬럼에 남는다).
REASON_DELETED_OR_PRIVATE = "삭제·비공개 감지(재검증)"


@dataclass(frozen=True)
class SongLinkDeps:
    """링크 트랙 협력자 — 실 API·실 저장은 전부 이 경계 뒤(테스트는 픽스처 주입).

    `rematerialize`는 재물질화 장부에 트리거를 남기는 sink다(링크 상태 변경 → 해당 삽입곡 뷰만
    재물질화 — 물질화의 비-delta 후보 산출 축). 장부 자체는 컴포지션 루트 소유라 여기서는
    **곡 참조를 넘기는 것까지**가 몫이다.
    """

    store: SongLinkStore
    catalog: SongCatalog
    config: SongLinkConfig
    clock: Callable[[], datetime]
    youtube: YoutubeLinkSource | None = None
    spotify: SpotifyLinkSource | None = None
    # 작품 표시명 조회 — 수집이 남긴 작품 메타가 원천이라 조립 시점엔 아직 값이 없다(수집이 이
    # 트랙보다 앞선다). 그래서 문자열이 아니라 조회 함수를 쥔다. 미확보(빈 문자열)는 앨범명 대조
    # 가산점이 발화하지 않을 뿐이라 트랙을 세우지 않는다.
    anime_title_of: Callable[[int], str] = lambda _anime_id: ""
    rematerialize: Callable[[SongRef], None] | None = None

    def source_for(self, platform: LinkPlatform):
        return self.youtube if platform is LinkPlatform.YOUTUBE else self.spotify

    def reverify_days(self, platform: LinkPlatform) -> int:
        return (
            self.config.youtube_reverify_days
            if platform is LinkPlatform.YOUTUBE
            else self.config.spotify_reverify_days
        )


@dataclass
class CollectOutcome:
    """수집 결과 — MON-7(곡별 링크 미확보 잔량·차단 이벤트) 산출 근거."""

    persisted: int = 0
    uncollected: list[str] = field(default_factory=list)  # "song_key/platform"
    quota_exhausted: bool = False
    degraded_platforms: list[str] = field(default_factory=list)


@dataclass
class RevalidateOutcome:
    """재검증 결과 — 확인·사멸·검증 불가 건수(조용한 방치 0의 관측 축)."""

    verified: int = 0
    removed: int = 0
    unverifiable: list[str] = field(default_factory=list)
    degraded_platforms: list[str] = field(default_factory=list)


# ── 후보 수집 ────────────────────────────────────────────────────────
def collect_song_links(anime_id: int, deps: SongLinkDeps, ctx: NodeContext) -> CollectOutcome:
    """곡별 링크 후보를 수집·점수화해 `song_link`(candidate)로 영속한다.

    수집 대상 = **검수 대기·승인 링크가 없는 (곡, 플랫폼)**. 이미 후보가 큐에 있거나 승인된 곡을
    다시 긁으면 쿼터를 태우고 검수 큐를 오염시킨다. 반려·사멸만 있는 곡은 다시 대상이 된다
    (재수집 경로 — 사멸 링크의 회복은 이 경로로만 일어난다).
    """
    outcome = CollectOutcome()
    songs = list(deps.catalog.songs(anime_id))
    if not songs:
        return outcome
    existing = _index(deps.store.links(anime_id))
    attempts = _attempt_index(deps.store.search_attempts(anime_id))
    now = deps.clock()
    for platform in (LinkPlatform.YOUTUBE, LinkPlatform.SPOTIFY):
        source = deps.source_for(platform)
        if source is None:
            continue  # 어댑터 미배선(플랫폼 토글) — 수집 없음, 다른 플랫폼은 그대로 진행.
        targets = [
            ref
            for ref in songs
            if _needs_collection(existing, ref, platform, attempts=attempts, deps=deps, now=now)
        ]
        if not targets:
            continue
        if platform is LinkPlatform.YOUTUBE:
            _collect_youtube(anime_id, source, targets, deps, ctx, outcome)
        else:
            _collect_spotify(anime_id, source, targets, deps, ctx, outcome)
    return outcome


def _collect_youtube(
    anime_id: int,
    source: YoutubeLinkSource,
    targets: Sequence[SongRef],
    deps: SongLinkDeps,
    ctx: NodeContext,
    outcome: CollectOutcome,
) -> None:
    """search(곡당 1콜·쿼터 버킷) → `videos.list` 배치 보강 → 점수 → 상위 후보 영속.

    보강을 **검색 전량을 모은 뒤** 한 번에 돌린다(50개 ID/콜 — 곡마다 따로 부르면 콜 수가 곡 수만큼
    늘어난다). 쿼터 소진은 그 지점에서 중단하고 잔여 곡을 미수집 마커로 남긴다 — 이미 확보한
    후보까지 버리지 않는다(격리-진행).
    """
    found: list[tuple[SongRef, list]] = []
    for ref in targets:
        try:
            candidates = list(source.search(ref.query, limit=deps.config.search_result_limit))
        except YoutubeQuotaExceeded:
            outcome.quota_exhausted = True
            _uncollected(outcome, ctx, ref, LinkPlatform.YOUTUBE, "search 쿼터 소진(다음 잡 이월)")
            continue
        found.append((ref, candidates))

    video_ids = sorted({c.video_id for _, candidates in found for c in candidates})
    details, unenriched = _video_details(source, video_ids, ctx)
    now = deps.clock()
    for ref, candidates in found:
        scored: list[ScoredCandidate] = []
        for candidate in candidates:
            detail = details.get(candidate.video_id)
            if detail is None:
                # 보강 응답 부재 = 삭제·비공개 / 보강 콜 실패 = 신호 미확보. 어느 쪽이든 후보로
                # 올리지 않는다 — 신호 2종을 0으로 두고 점수를 내면 그건 축소지 중립이 아니다.
                continue
            score, signals = score_youtube(
                ref,
                title=candidate.title,
                channel_title=candidate.channel_title,
                is_music_category=detail.is_music_category,
                licensed_content=detail.licensed_content,
                is_topic_channel=detail.is_topic_channel,
                weights=deps.config.weights,
            )
            scored.append(
                ScoredCandidate(
                    external_id=candidate.video_id,
                    url=video_url(candidate.video_id),
                    score=score,
                    signals=signals,
                )
            )
        if not scored and any(c.video_id in unenriched for c in candidates):
            # 후보는 찾았는데 보강이 불발한 곡 — "후보 0"과 구별해 사유를 남긴다(조용한 0 금지).
            _uncollected(outcome, ctx, ref, LinkPlatform.YOUTUBE, "보강 콜 실패 — 신호 미확보")
            continue
        _persist_candidates(anime_id, ref, LinkPlatform.YOUTUBE, scored, deps, ctx, outcome, now)


def _video_details(
    source: YoutubeLinkSource, video_ids: Sequence[str], ctx: NodeContext
) -> tuple[dict, set[str]]:
    """`videos.list` 배치 조회 — **배치 단위로 실패를 가둔다**(부분 성공 보존).

    어댑터는 50개씩 나눠 부르지만 예외는 호출 전체를 무산시킨다: 한 번에 다 넘기면 두 번째 배치의
    5xx가 첫 배치에서 이미 확인한 결과까지 통째로 버린다. 여기서 배치를 쪼개 호출하면 실패는 그
    배치의 ID만 "판정 없음"으로 남고 나머지는 살아남는다. 반환 = (상세 맵, 조회 불발 ID 집합).
    """
    details: dict = {}
    unresolved: set[str] = set()
    for chunk in _chunks(video_ids, VIDEOS_BATCH_SIZE):
        try:
            details.update(source.videos(chunk))
        except AdapterError as exc:
            unresolved.update(chunk)
            # 원문 금지(원문 비저장) — 예외 종류와 건수만.
            _mark(ctx, "youtube:videos", f"보강·생존 확인 배치 실패(비차단): {type(exc).__name__}")
    return details, unresolved


def _chunks(values: Sequence[str], size: int) -> list[tuple[str, ...]]:
    return [tuple(values[i : i + size]) for i in range(0, len(values), size)]


def _collect_spotify(
    anime_id: int,
    source: SpotifyLinkSource,
    targets: Sequence[SongRef],
    deps: SongLinkDeps,
    ctx: NodeContext,
    outcome: CollectOutcome,
) -> None:
    """곡 단위 search(추가 콜 0 — 앨범명·ISRC는 같은 응답에 실려 온다) → 점수 → 상위 후보 영속.

    접근 차단(401/403)은 **첫 발생에서 그 플랫폼 수집을 접고** 수기 강등 마커를 남긴다 — 차단된
    자격으로 남은 곡을 계속 두드리는 것은 회수 리스크만 키운다(조용한 수집 중단 금지의 반대편).
    """
    now = deps.clock()
    for index, ref in enumerate(targets):
        try:
            candidates = list(source.search(ref.query, limit=deps.config.search_result_limit))
        except SpotifyAccessDenied as exc:
            _degrade_platform(anime_id, LinkPlatform.SPOTIFY, deps, ctx, f"수집 차단(status={exc.status})")
            outcome.degraded_platforms.append(LinkPlatform.SPOTIFY.value)
            for pending in targets[index:]:
                # 차단 중 발견된 곡은 **행으로** 남긴다 — 행 기반 검수 큐에 안 뜨면 수기
                # 입력이 가장 필요한 곡이 은폐된다. 식별자·URL 없는 작업 항목이다.
                _open_pending(anime_id, pending, LinkPlatform.SPOTIFY, deps, now)
                _uncollected(outcome, ctx, pending, LinkPlatform.SPOTIFY, "접근 차단 — 수기 대기 행 생성")
            return
        scored = []
        for candidate in candidates:
            score, signals = score_spotify(
                ref,
                name=candidate.name,
                artists=candidate.artists,
                album_name=candidate.album_name,
                isrc=candidate.isrc,
                anime_title=deps.anime_title_of(anime_id),
                weights=deps.config.weights,
            )
            scored.append(
                ScoredCandidate(
                    external_id=candidate.track_id,
                    url=track_url(candidate.track_id),
                    score=score,
                    signals=signals,
                )
            )
        _persist_candidates(anime_id, ref, LinkPlatform.SPOTIFY, scored, deps, ctx, outcome, now)
    _clear_degradation(anime_id, LinkPlatform.SPOTIFY, deps)


def _persist_candidates(
    anime_id: int,
    ref: SongRef,
    platform: LinkPlatform,
    scored: Sequence[ScoredCandidate],
    deps: SongLinkDeps,
    ctx: NodeContext,
    outcome: CollectOutcome,
    now: datetime,
) -> None:
    """상위 후보를 `candidate`로 영속. 이미 판정된 식별자(반려·사멸)는 되살리지 않는다."""
    persisted = 0
    for candidate in rank(scored, limit=deps.config.candidate_limit):
        link_id = link_id_for(anime_id, ref.song_key, platform, candidate.external_id)
        if deps.store.get_link(link_id) is not None:
            # 같은 식별자의 행이 이미 있다 — 반려 이력·사멸 기록을 새 후보로 덮지 않는다.
            continue
        deps.store.upsert_link(
            SongLink(
                link_id=link_id,
                anime_id=anime_id,
                song_key=ref.song_key,
                song_title=ref.title,
                artist=ref.artist,
                platform=platform,
                external_id=candidate.external_id,
                url=candidate.url,
                match_score=candidate.score,
                status=LinkStatus.CANDIDATE,
                # 수집 콜 자체가 생존 확인이다(YouTube = 보강 응답 존재 · Spotify = 검색 응답 존재)
                # — 생성 시각 = 첫 확인으로 기한까지 초기화한다(기한 없는 행 0).
                last_verified_at=now,
                verify_due_at=next_due_at(now, threshold_days=deps.reverify_days(platform)),
            )
        )
        persisted += 1
    outcome.persisted += persisted
    if persisted == 0:
        _record_search_failure(anime_id, ref, platform, deps, ctx, now, outcome)
        return
    # 복구 후 자동 후보가 들어왔다 — 차단 중 만든 수기 대기 행은 기각 정리한다.
    _clear_pending(anime_id, ref.song_key, platform, deps, ctx)
    # 확보 성공 = 재검색 백오프 해제(다음 재수집이 옛 실패를 물려받지 않는다).
    deps.store.clear_search_attempt(anime_id, ref.song_key, platform)


def _record_search_failure(
    anime_id: int,
    ref: SongRef,
    platform: LinkPlatform,
    deps: SongLinkDeps,
    ctx: NodeContext,
    now: datetime,
    outcome: CollectOutcome,
) -> None:
    """후보 0 1회 적립 — 백오프 기한 갱신, 상한 초과면 수기 대기 전환·재검색 정지.

    ⚠️ 여기 오는 것은 **검색 자체는 성공했는데 영속할 후보가 없었던** 경우뿐이다: 쿼터 소진·보강 실패·
    접근 차단은 호출측이 이 경로 앞에서 끊는다(그것들은 "0 결과"가 아니라 이월이라, 실패로 적립하면
    외부 장애가 곡을 수기 대기로 밀어내는 오작동이 된다).

    상한 초과 시 만드는 수기 대기 행은 **차단 강등과 같은 형태**다 — 자동으로 못 구한 곡을
    행 기반 검수 큐에 남기는 것이 목적이고, 링크 자체는 여전히 fallback 검색 URL로 게시된다.
    """
    attempt = record_search_failure(
        _attempt_index(deps.store.search_attempts(anime_id)).get((ref.song_key, platform)),
        anime_id=anime_id,
        song_key=ref.song_key,
        platform=platform,
        at=now,
        base_days=deps.config.search_backoff_days,
    )
    deps.store.upsert_search_attempt(attempt)
    limit = deps.config.search_failure_limit
    if attempt.is_exhausted(failure_limit=limit):
        _open_pending(anime_id, ref, platform, deps, now)
        _uncollected(
            outcome,
            ctx,
            ref,
            platform,
            f"후보 0 재검색 정지({attempt.failure_count}/{limit} 초과) — 수기 대기 행 생성",
        )
        return
    _uncollected(
        outcome,
        ctx,
        ref,
        platform,
        f"후보 0(미확보) — 재시도 {attempt.failure_count}/{limit}, 다음 시도 기한 적립",
    )


def _attempt_index(
    attempts: Sequence[SongSearchAttempt],
) -> dict[tuple[str, LinkPlatform], SongSearchAttempt]:
    return {(attempt.song_key, attempt.platform): attempt for attempt in attempts}


def wired_platforms(deps: SongLinkDeps) -> tuple[LinkPlatform, ...]:
    """어댑터가 배선된 플랫폼만(플랫폼별 독립 토글 — 한쪽 미배선이 다른 쪽을 막지 않는다)."""
    return tuple(
        platform
        for platform in (LinkPlatform.YOUTUBE, LinkPlatform.SPOTIFY)
        if deps.source_for(platform) is not None
    )


def has_pending_collection(anime_id: int, deps: SongLinkDeps) -> bool:
    """수집 대상이 남았는가 — 가공 단계 **완결도 판정**(러너 2단 검증 ②의 링크 축).

    "산출물이 있는가"가 아니라 "현 곡 목록을 전부 덮었는가"를 본다 — 증분 잡에서 신규 곡 delta가
    들어오면 미완결로 판정돼 수집이 재진입한다(신규 곡이 조용히 링크 없이 남는 것을 막는다).
    """
    songs = list(deps.catalog.songs(anime_id))
    if not songs:
        return False
    existing = _index(deps.store.links(anime_id))
    attempts = _attempt_index(deps.store.search_attempts(anime_id))
    now = deps.clock()
    return any(
        _needs_collection(existing, ref, platform, attempts=attempts, deps=deps, now=now)
        for platform in wired_platforms(deps)
        for ref in songs
    )


def _needs_collection(
    existing: dict,
    ref: SongRef,
    platform: LinkPlatform,
    *,
    attempts: dict[tuple[str, LinkPlatform], SongSearchAttempt],
    deps: SongLinkDeps,
    now: datetime,
) -> bool:
    """수집 대상 판정 — 검수 대기·승인 행이 없고 **재검색 종료 조건에 걸리지 않은** (곡, 플랫폼).

    `manual_pending`(차단 수기 대기)은 **상태 축에서는 빼지 않는다**: 그 행의 존재 이유가 "자동 수집을
    못 했다"이므로 복구된 다음 잡이 다시 시도해야 한다(성공하면 대기 행은 기각 정리된다).

    — 그 재시도에 **종료 조건**이 붙는다. 후보 0인 곡은 살아 있는 행이 없어 상태 축만으로는
    영원히 대상이고(매 잡 검색 1콜 × 곡 수 = 무한 쿼터 누수), 백오프도 이월도 없었다:
      - **백오프 기간 중**(`now < next_attempt_at`) → 이번 잡은 건너뛴다(기한 판정과 같은 한 식).
      - **실패 상한 초과** → 자동 재검색 정지. 그 곡은 수기 대기 행으로 넘어가 검수 큐에 남는다
        (관례 — 조용히 사라지지 않는다).
    두 판정은 잡 설정을 읽는다(상한·기준일) — 행에 굳히지 않아야 설정 변경이 기존 곡에 닿는다.

    ⚠️ 이 술어는 **완결도 판정**(`has_pending_collection`)과 공유된다: 갈리면 백오프로 건너뛴 곡이
    가공 단계를 영구 미완결로 만들어 매 잡이 재진입한다(러너 2단 검증 ②).
    """
    rows = existing.get((ref.song_key, platform), ())
    live = {LinkStatus.CANDIDATE, LinkStatus.APPROVED, LinkStatus.MANUAL}
    if any(row.status in live for row in rows):
        return False
    attempt = attempts.get((ref.song_key, platform))
    if attempt is None:
        return True
    if attempt.is_exhausted(failure_limit=deps.config.search_failure_limit):
        return False
    return not attempt.is_backoff_active(now=now)


def _open_pending(
    anime_id: int, ref: SongRef, platform: LinkPlatform, deps: SongLinkDeps, now: datetime
) -> None:
    """수기 대기 행 생성 — 곡 키·곡명(delta 조달)·강등 마커만. 멱등(곡·플랫폼당 1행).

    이미 그 곡에 살아 있는 행(후보·승인·수기)이 있으면 만들지 않는다 — 대기 행은 "자동으로도 못
    구했고 수기 입력도 아직 없다"는 상태의 표현이다.
    """
    rows = [row for row in deps.store.links(anime_id) if row.song_key == ref.song_key]
    if any(
        row.platform is platform
        and row.status in {LinkStatus.CANDIDATE, LinkStatus.APPROVED, LinkStatus.MANUAL}
        for row in rows
    ):
        return
    link_id = pending_link_id(anime_id, ref.song_key, platform)
    existing = deps.store.get_link(link_id)
    if existing is not None and existing.status is LinkStatus.MANUAL_PENDING:
        return  # 차단이 이어져도 같은 대기 항목을 다시 만들지 않는다.
    deps.store.upsert_link(
        SongLink(
            link_id=link_id,
            anime_id=anime_id,
            song_key=ref.song_key,
            song_title=ref.title,
            artist=ref.artist,
            platform=platform,
            status=LinkStatus.MANUAL_PENDING,
            # 확인할 식별자가 없어도 기한은 갖는다(기한 없는 행 0). 재검증 모수에는 들지
            # 않는다(`IDENTIFIER_FREE_STATUSES`).
            last_verified_at=now,
            verify_due_at=next_due_at(now, threshold_days=deps.reverify_days(platform)),
            platform_degraded=True,
        )
    )


def _clear_pending(
    anime_id: int, song_key: str, platform: LinkPlatform, deps: SongLinkDeps, ctx: NodeContext
) -> None:
    """수기 대기 해소 — 자동 후보·수기 입력이 들어오면 대기 행을 기각으로 정리한다."""
    link_id = pending_link_id(anime_id, song_key, platform)
    pending = deps.store.get_link(link_id)
    if pending is None or pending.status is not LinkStatus.MANUAL_PENDING:
        return
    deps.store.upsert_link(replace(pending, status=LinkStatus.REJECTED, platform_degraded=False))
    _mark(ctx, str(link_id), f"수기 대기 해소({song_key}/{platform.value}) — 대기 행 기각 정리")


def _index(links: Sequence[SongLink]) -> dict[tuple[str, LinkPlatform], list[SongLink]]:
    index: dict[tuple[str, LinkPlatform], list[SongLink]] = {}
    for link in links:
        index.setdefault((link.song_key, link.platform), []).append(link)
    return index


# ── 재검증(증분 잡 실행 모드) ─────────────────────────────────────────
def revalidate_song_links(anime_id: int, deps: SongLinkDeps, ctx: NodeContext) -> RevalidateOutcome:
    """due 링크의 생존을 확인하고 사멸분을 `removed`로 전이한다(식별자 파기 동반).

    사멸 처리는 넷을 한 묶음으로 한다 — ① 상태 전이 + 식별자·URL 파기 ② 관측 마커(조용한 방치 0)
    ③ 재수집·수기 후보 큐 적재(행이 남아 다음 수집·검수 큐에 다시 오른다) ④ 재물질화 트리거(그
    삽입곡 뷰가 fallback 검색 URL로 복귀 — 죽은 링크 게시 잔존 0).

    ⚠️ **플랫폼은 서로를 막지 않는다**: 한쪽 소스 장애(키 회수·쿼터·5xx)가 루프를 관통하면 뒤에 오는
    플랫폼의 due 링크는 조회조차 되지 않고, 남는 것은 실행 모드 단위 예외 마커 한 줄뿐이라 어느
    링크가 미검증인지도 사라진다(장애가 지속되면 주기 재검증 미이행). 그래서 플랫폼 단위로
    장애를 가두고, 판정을 못 받은 링크는 전부 `unverifiable` + 링크별 마커로 남긴다.
    """
    outcome = RevalidateOutcome()
    now = deps.clock()
    links = deps.store.links(anime_id)
    catalog = {ref.song_key: ref for ref in deps.catalog.songs(anime_id)}

    for platform in (LinkPlatform.YOUTUBE, LinkPlatform.SPOTIFY):
        # 판정식은 기한 하나(`now >= verify_due_at` — 계약 뷰와 같은 식). 선정 술어는 **식별자
        # 유무**다(0030 due 인덱스 술어와 같은 식) — 상태로 좁히면 수기 대기 해소가 남긴 식별자 없는
        # 기각 행이 영원히 모수에 남아 매 잡 확인 실패로 계상된다(준수 신호 거짓 양성).
        due = [
            link
            for link in links
            if link.platform is platform and is_verifiable(link) and is_due(link, now=now)
        ]
        if not due:
            continue
        try:
            _revalidate_platform(platform, due, anime_id, catalog, deps, ctx, outcome, now)
        except AdapterError as exc:
            # 그 플랫폼만 미검증으로 남기고 다음 플랫폼은 그대로 진행한다(격리-진행).
            _unverifiable(
                outcome,
                ctx,
                due,
                f"{platform.value} 재검증 소스 장애(비차단): {type(exc).__name__}",
                deps,
            )
    return outcome


def _revalidate_platform(
    platform: LinkPlatform,
    due: Sequence[SongLink],
    anime_id: int,
    catalog: dict[str, SongRef],
    deps: SongLinkDeps,
    ctx: NodeContext,
    outcome: RevalidateOutcome,
    now: datetime,
) -> None:
    """한 플랫폼의 due 링크 생존 확인 — 판정 없는 링크는 미검증으로 계상한다."""
    source = deps.source_for(platform)
    if source is None:
        # 어댑터 미배선인데 due가 쌓이는 상태를 조용히 두지 않는다(만료 초과 무마커 = 불합격).
        _unverifiable(outcome, ctx, due, f"{platform.value} 재검증 어댑터 미배선", deps)
        return
    verifiable = due  # 선정 술어가 이미 식별자 없는 행을 뺀다(`is_verifiable`).
    if platform is LinkPlatform.YOUTUBE:
        alive = _youtube_alive(source, verifiable, ctx)
    else:
        alive = _spotify_alive(source, verifiable, anime_id, deps, ctx, outcome)
    for link in verifiable:
        # 확인 도중 같은 행이 갱신될 수 있다(차단 강등·해제가 행 마커를 건드린다) — 전이는 **저장소의
        # 현재 행** 위에 얹는다. 계획 시점 스냅샷에 얹으면 그 사이 기록된 마커를 되돌려 쓴다.
        current = deps.store.get_link(link.link_id) or link
        if link.link_id not in alive:
            # 확인 자체가 불발(차단·배치 실패) — 상태를 바꾸지 않는다(사멸로 오인 금지). 다음 잡이
            # 다시 대상으로 잡되(기한은 그대로), 지금 미검증이라는 사실은 남긴다.
            _unverifiable(outcome, ctx, [current], f"{platform.value} 재검증 판정 불발", deps)
            continue
        if alive[link.link_id]:
            deps.store.upsert_link(
                mark_verified(current, at=now, threshold_days=deps.reverify_days(platform))
            )
            outcome.verified += 1
            continue
        _remove_dead_link(current, catalog, deps, ctx, now)
        outcome.removed += 1


def _unverifiable(
    outcome: RevalidateOutcome,
    ctx: NodeContext,
    links: Sequence[SongLink],
    detail: str,
    deps: SongLinkDeps | None = None,
) -> None:
    """판정을 못 받은 due 링크 — 계상 + 마커 + **행 실패 마커**(기한 내 확인 실패).

    기한(`verify_due_at`)은 건드리지 않는다: 확인을 못 했으니 그 행은 계속 due로 남아 다음 잡이 다시
    시도하고, `verify_failed`가 그 사실을 검수 뷰·관측 경보에 드러낸다(만료 초과 은폐 0).
    """
    for link in links:
        outcome.unverifiable.append(str(link.link_id))
        _mark(ctx, str(link.link_id), f"재검증 미완 — {detail}")
        if deps is None:
            continue
        current = deps.store.get_link(link.link_id) or link  # 강등 마커 등 그 사이 갱신분 보존.
        if not current.verify_failed:
            deps.store.upsert_link(mark_verify_failed(current))


def _youtube_alive(
    source: YoutubeLinkSource, links: Sequence[SongLink], ctx: NodeContext
) -> dict[UUID, bool]:
    """`videos.list` 배치(50개/콜) — 응답에 없는 ID = 삭제·비공개.

    배치 실패는 그 배치의 ID만 판정 없음으로 남긴다(앞 배치의 확인 결과 유실 0) — 반환 맵에 없는
    링크는 호출측이 미검증으로 계상한다.
    """
    ids = sorted({link.external_id for link in links if link.external_id})
    details, unresolved = _video_details(source, ids, ctx)
    return {
        link.link_id: link.external_id in details
        for link in links
        if link.external_id not in unresolved
    }


def _spotify_alive(
    source: SpotifyLinkSource,
    links: Sequence[SongLink],
    anime_id: int,
    deps: SongLinkDeps,
    ctx: NodeContext,
    outcome: RevalidateOutcome,
) -> dict[UUID, bool]:
    """단건 GET(곡 단위 경계). 접근 차단은 그 시점에 중단 + 수기 강등 — 미확인분은 판정 없음."""
    alive: dict[UUID, bool] = {}
    for link in links:
        if not link.external_id:
            continue
        try:
            alive[link.link_id] = source.track_alive(link.external_id)
        except SpotifyAccessDenied as exc:
            _degrade_platform(
                anime_id, LinkPlatform.SPOTIFY, deps, ctx, f"재검증 차단(status={exc.status})"
            )
            outcome.degraded_platforms.append(LinkPlatform.SPOTIFY.value)
            return alive
    if alive:
        _clear_degradation(anime_id, LinkPlatform.SPOTIFY, deps)
    return alive


def _remove_dead_link(
    link: SongLink,
    catalog: dict[str, SongRef],
    deps: SongLinkDeps,
    ctx: NodeContext,
    now: datetime,
) -> None:
    deps.store.upsert_link(
        mark_removed(
            link,
            at=now,
            reason=REASON_DELETED_OR_PRIVATE,
            threshold_days=deps.reverify_days(link.platform),
        )
    )
    _mark(
        ctx,
        str(link.link_id),
        f"{link.platform.value} 링크 사멸 — 식별자 파기·재수집 큐 적재({link.song_key})",
    )
    _trigger(deps, catalog.get(link.song_key), ctx, link.song_key)


# ── 명령 소화(승인·반려·수기 입력) ────────────────────────────────────
def make_song_link_confirm_digester(deps: SongLinkDeps):
    """`song_link_confirm` — 후보 승인(`{link_id}`) 또는 수기 URL 입력(`{anime_id,song_key,platform}`).

    두 형태는 계약 그대로다. 승인은 상태만 바꾸고, 수기 입력은 **URL에서 최소 식별자만**
    뽑아 새 행을 만든다(입력 문자열 원형 보존 금지 — 저장 규정).
    """

    def _digest(command: ReviewCommand, ctx: NodeContext) -> bool:
        target = dict(command.target_key or {})
        if "link_id" in target:
            return _approve(target, command, deps, ctx)
        return _manual(target, command, deps, ctx)

    return _digest


def make_song_link_reject_digester(deps: SongLinkDeps):
    """`song_link_reject` — 후보 반려(`{link_id}`). 반려 이력은 행으로 남는다(재수집 되살림 없음)."""

    def _digest(command: ReviewCommand, ctx: NodeContext) -> bool:
        link = _target_link(dict(command.target_key or {}), deps, ctx)
        if link is None:
            return False
        if link.status is LinkStatus.REMOVED:
            # 이미 사멸(식별자 파기) — 반려 의도는 이미 충족됐다. 명령을 영구 재시도로 남기지 않는다.
            _mark(ctx, str(link.link_id), "반려 대상이 이미 사멸 — 상태 변화 없이 소화")
            return True
        if link.status is LinkStatus.REJECTED:
            return True  # 멱등 재전달(at-least-once 소화).
        deps.store.upsert_link(replace(link, status=LinkStatus.REJECTED))
        _trigger(deps, _song_ref(deps, link.anime_id, link.song_key), ctx, link.song_key)
        return True

    return _digest


def _approve(target: dict, command: ReviewCommand, deps: SongLinkDeps, ctx: NodeContext) -> bool:
    link = _target_link(target, deps, ctx)
    if link is None:
        return False
    if link.status is LinkStatus.REMOVED:
        # 사멸 링크는 게시 자격을 회복할 수 없다(식별자가 파기돼 URL 자체가 없다). 재수집 후보를
        # 다시 승인해야 한다 — 명령을 잔존시키면 영원히 재시도되므로 마커를 남기고 소화한다.
        _mark(ctx, str(link.link_id), "승인 대상이 사멸 링크 — 재수집 후보 승인 필요")
        return True
    if link.status is LinkStatus.MANUAL_PENDING:
        # 수기 대기 행은 승인할 URL 자체가 없다(식별자 없는 작업 항목). 운영자는 수기 신규
        # 형태(`{anime_id, song_key, platform}` + `correction.url`)로 다시 보내야 한다.
        _mark(ctx, str(link.link_id), "승인 대상이 수기 대기 행 — 수기 URL 입력 형태로 재제출 필요")
        return True
    if link.status is LinkStatus.APPROVED:
        return True  # 멱등 재전달.
    # — 기존 승인을 먼저 기각하고(반려 이력 잔존) 새 승인을 확정한다. 부분 유니크 제약이
    # 곡·플랫폼당 승인 ≤ 1을 봉인하므로 순서를 뒤집으면 삽입 자체가 거부된다.
    _supersede_publishable(deps, link.anime_id, link.song_key, link.platform, link.link_id, ctx)
    deps.store.upsert_link(replace(link, status=LinkStatus.APPROVED))
    _clear_pending(link.anime_id, link.song_key, link.platform, deps, ctx)
    _trigger(deps, _song_ref(deps, link.anime_id, link.song_key), ctx, link.song_key)
    return True


def _manual(target: dict, command: ReviewCommand, deps: SongLinkDeps, ctx: NodeContext) -> bool:
    """수기 URL 입력 — `{anime_id, song_key, platform}` + `correction.url`."""
    anime_id = ctx.job.anime_id
    song_key = target.get("song_key")
    platform = _platform(target.get("platform"))
    url = (command.correction or {}).get("url")
    if song_key is None or platform is None or not url:
        _mark(ctx, str(command.command_id), "수기 링크 명령 형태 위반(song_key·platform·url 필수)")
        return False
    if target.get("anime_id") is not None and int(target["anime_id"]) != anime_id:
        _mark(ctx, str(command.command_id), "수기 링크 명령의 작품이 잡 범위 밖")
        return False

    external_id = (
        video_id_from_url(str(url))
        if platform is LinkPlatform.YOUTUBE
        else track_id_from_url(str(url))
    )
    if not external_id:
        _mark(ctx, str(command.command_id), f"{platform.value} URL에서 최소 식별자 추출 실패")
        return False

    # — 곡명·아티스트는 **삽입곡 delta(활성 버전)**에서 소화 시점에 조달한다. 곡명 정본이
    # 추출 산출물 한 곳이라 검수 화면 표기와 저장이 어긋나지 않는다. 활성 delta가 없으면(재추출로
    # 곡 소멸) 임의 곡명을 지어내지 않고 비차단 잔존시킨다.
    ref = _song_ref(deps, anime_id, str(song_key))
    if ref is None:
        _mark(ctx, str(command.command_id), f"수기 링크의 곡 delta 부재(song_key={song_key})")
        return False

    link_id = link_id_for(anime_id, str(song_key), platform, external_id)
    existing = deps.store.get_link(link_id)
    now = deps.clock()
    # — 기존 승인(다른 후보·다른 수기 행)을 먼저 기각한다.
    _supersede_publishable(deps, anime_id, str(song_key), platform, link_id, ctx)
    deps.store.upsert_link(
        SongLink(
            link_id=link_id,
            anime_id=anime_id,
            song_key=str(song_key),
            song_title=ref.title,
            artist=ref.artist,
            platform=platform,
            external_id=external_id,
            url=video_url(external_id)
            if platform is LinkPlatform.YOUTUBE
            else track_url(external_id),
            match_score=None,  # 수기 행은 점수 없음(결정론 매칭을 거치지 않았다).
            status=LinkStatus.MANUAL,
            # — 입력 시각을 첫 확인으로 간주해 기한까지 초기화한다(기한 없는 행 0).
            last_verified_at=now,
            verify_due_at=next_due_at(now, threshold_days=deps.reverify_days(platform)),
            platform_degraded=existing.platform_degraded if existing else False,
        )
    )
    _clear_pending(anime_id, str(song_key), platform, deps, ctx)
    _trigger(deps, ref, ctx, str(song_key))
    return True


def _target_link(target: dict, deps: SongLinkDeps, ctx: NodeContext) -> SongLink | None:
    raw = target.get("link_id")
    if raw is None:
        _mark(ctx, "target_key", "링크 명령 target_key에 link_id 없음")
        return None
    try:
        link_id = raw if isinstance(raw, UUID) else UUID(str(raw))
    except ValueError:
        _mark(ctx, str(raw), "링크 명령 target_key의 link_id 형식 위반")
        return None
    link = deps.store.get_link(link_id)
    if link is None:
        _mark(ctx, str(link_id), "링크 명령 대상 행 부재")
        return None
    if link.anime_id != ctx.job.anime_id:
        _mark(ctx, str(link_id), "링크 명령 대상이 잡 작품 범위 밖")
        return None
    return link


def _song_ref(deps: SongLinkDeps, anime_id: int, song_key: str) -> SongRef | None:
    for ref in deps.catalog.songs(anime_id):
        if ref.song_key == song_key:
            return ref
    return None


def _supersede_publishable(
    deps: SongLinkDeps,
    anime_id: int,
    song_key: str,
    platform: LinkPlatform,
    keep: UUID,
    ctx: NodeContext,
) -> None:
    """ 승인 단일화 — 같은 (작품, 곡, 플랫폼)의 기존 승인을 자동 기각(사유 '대체됨')한다.

    승인이 복수면 물질화가 어느 URL을 실을지 규칙이 없어 결정성과 충돌한다. 최신 대체가 검수 의도
    ("새 걸 승인했다 = 이걸 쓰겠다")와 일치하고, 기각 행은 남아 반려 이력이 유지된다. 부분 유니크
    인덱스(0030)가 같은 규칙을 구조로 봉인하므로 이 정리를 건너뛰면 삽입이 거부된다.
    """
    for row in deps.store.links(anime_id):
        if (
            row.song_key == song_key
            and row.platform is platform
            and row.is_publishable
            and row.link_id != keep
        ):
            deps.store.upsert_link(
                replace(row, status=LinkStatus.REJECTED, removed_reason=SUPERSEDED_REASON)
            )
            _mark(ctx, str(row.link_id), f"승인 대체({song_key}/{platform.value}) — 기존 승인 자동 기각")


def _trigger(
    deps: SongLinkDeps, ref: SongRef | None, ctx: NodeContext, song_key: str
) -> None:
    """재물질화 트리거 — 링크 상태 변경을 그 곡의 뷰 축으로 옮긴다(후보 산출 입력).

    곡의 delta 참조가 없으면(카탈로그 부재·delta 소실) 뷰 축을 만들 수 없다 — 조용히 넘기지 않고
    마커를 남긴다(트리거 소실도 무증상 스테일이다).
    """
    if deps.rematerialize is None:
        return
    if ref is None or not ref.delta_id:
        _mark(ctx, song_key, "링크 상태 변경의 재물질화 트리거 불가 — 곡 delta 참조 부재")
        return
    deps.rematerialize(ref)


def _degrade_platform(
    anime_id: int, platform: LinkPlatform, deps: SongLinkDeps, ctx: NodeContext, detail: str
) -> None:
    """플랫폼 접근 차단 강등 — 그 작품의 해당 플랫폼 행에 마커 영속 + 관측 경보(수기 모드 전환)."""
    for link in deps.store.links(anime_id):
        if link.platform is platform and not link.platform_degraded:
            deps.store.upsert_link(replace(link, platform_degraded=True))
    _mark(ctx, f"{platform.value}:{anime_id}", f"{detail} — 수기 입력 강등")


def _clear_degradation(anime_id: int, platform: LinkPlatform, deps: SongLinkDeps) -> None:
    """강등 해제 = 이후 호출 성공 시 자동(0027 주석 — 영구 강등 아님)."""
    for link in deps.store.links(anime_id):
        if link.platform is platform and link.platform_degraded:
            deps.store.upsert_link(replace(link, platform_degraded=False))


def _uncollected(
    outcome: CollectOutcome,
    ctx: NodeContext,
    ref: SongRef,
    platform: LinkPlatform,
    detail: str,
) -> None:
    outcome.uncollected.append(f"{ref.song_key}/{platform.value}")
    _mark(ctx, f"{ref.song_key}/{platform.value}", f"링크 미수집 — {detail}")


def _platform(value: object) -> LinkPlatform | None:
    """명령이 실어 온 platform 값 검증(DDL CHECK와 같은 어휘 — 코드 레이어 검증 병행)."""
    if isinstance(value, LinkPlatform):
        return value
    try:
        return LinkPlatform(str(value))
    except ValueError:
        return None


def _mark(ctx: NodeContext, subject: str, detail: str) -> None:
    """관측 마커(격리-진행) — 원문 금지(원문 비저장), 곡 키·플랫폼·사유 같은 진단 문자열만."""
    ctx.observer.mark(MarkerKind.ISOLATION, subject=f"{_MARKER_PREFIX}:{subject}", detail=detail)
