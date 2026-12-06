"""삽입곡 링크 — 레코드형·결정론 점수제·재검증 판정(순수 함수만).

**LLM·임베딩이 관여하지 않는다**(AI 격리 — 이 모듈은 `llm/`을 import하지 않으며, 판별·매칭은
전부 결정적 규칙이다). 같은 입력이면 같은 점수·같은 순위가 나온다(동일 입력 = 동일 순위).

축은 셋이다:
  - **레코드**(`SongLink`) — `song_link` DDL(0027 + 0030 확장)의 컬럼·상태 어휘와 1:1. 저장은 최소
    식별자만이고, `removed`(사멸)·`manual_pending`(수기 대기)은 식별자를 갖지 않는다(스키마 CHECK와
    같은 규칙을 `__post_init__`이 코드 레이어에서 병행 검증).
  - **점수제** — 정규화 완전일치 가점 · cover/remix/live류 감점 · ISRC·앨범명·음악 카테고리·
    licensedContent·topic 채널 가점. **가중치 수치는 잡 설정 주입**(코드 기본값 금지 — 실측 캘리브
    레이션 전까지 값은 🔴). 이 모듈은 축과 산식만 소유한다.
  - **재검증 판정** — due(`now ≥ verify_due_at` — 기한 영속) · 사멸 전이 · 확인 스탬프.
"""

from __future__ import annotations

import unicodedata
import uuid
from dataclasses import dataclass, replace
from datetime import datetime, timedelta
from enum import Enum
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from collections.abc import Sequence

# link_id 파생 네임스페이스(결정적 — 같은 (작품, 곡, 플랫폼, 식별자)는 같은 행). 값은 임의 상수.
_LINK_NAMESPACE = uuid.UUID("6f2b9c41-9d3e-5a77-8c14-0b6a1f5d2e93")

# `match_score` 컬럼 표현 범위 = NUMERIC(5,3). 설정 오타가 삽입 실패로 번지지 않게 산출을 가둔다
# (정책이 아니라 스키마에서 나온 경계다).
SCORE_SCALE = 3
SCORE_ABS_LIMIT = 99.999


class LinkPlatform(str, Enum):
    """`song_link.platform` CHECK와 1:1 — 공식 API 2종만(비공식 소스 없음)."""

    YOUTUBE = "youtube"
    SPOTIFY = "spotify"


class LinkStatus(str, Enum):
    """`song_link.status` CHECK와 1:1(6종 — 0030 확장).

    `candidate` 자동 후보 → `approved`(검수 승인)|`rejected`(검수 반려) · `manual` 수기 입력 ·
    `manual_pending` 차단 중 발견된 곡의 수기 대기(식별자 없는 작업 항목) ·
    `removed` 재검증 사멸(식별자·URL 파기 — 행은 재수집·수기 후보 추적을 위해 남는다).
    """

    CANDIDATE = "candidate"
    APPROVED = "approved"
    REJECTED = "rejected"
    MANUAL = "manual"
    MANUAL_PENDING = "manual_pending"
    REMOVED = "removed"


# 게시 자산화 자격이 있는 상태(검수 통과분만 — FR-19 "승인분만 게시"). 곡·플랫폼당 **최대 1행**
# (승인 단일화 — 부분 유니크가 구조 봉인, 소화기가 기존 승인을 자동 기각한다).
PUBLISHABLE_STATUSES = frozenset({LinkStatus.APPROVED, LinkStatus.MANUAL})

# 식별자를 갖지 않는 상태(사멸은 파기 귀결, 수기 대기는 아직 아무것도 매칭하지 않은 작업 항목).
# ⚠️ 재검증 모수 판정에 **이 집합을 쓰지 않는다** — `is_verifiable` 주석 참조.
IDENTIFIER_FREE_STATUSES = frozenset({LinkStatus.REMOVED, LinkStatus.MANUAL_PENDING})

# 승인 자동 대체 사유 — 반려 이력에 남는 진단 문자열.
SUPERSEDED_REASON = "대체됨"

# 감점 토큰(열거 그대로) — 원곡이 아닌 파생 업로드·축약본 신호. **감점 폭만 잡 설정**이다.
NEGATIVE_TOKENS: tuple[str, ...] = (
    "cover",
    "remix",
    "live",
    "nightcore",
    "karaoke",
    "instrumental",
    "piano",
    "tv size",
)


class SongLinkError(ValueError):
    """링크 레코드 계약 위반(상태 어휘·파기 규칙) — 코드 레이어 검증(DDL CHECK 병행)."""


@dataclass(frozen=True)
class SongRef:
    """삽입곡 1건 — 후보 검색 질의·검수 표시·재물질화 트리거의 축.

    `song_key` = 곡 논리 키(삽입곡 delta 참조) · `delta_id`/`episode` = 그 곡이 실린 delta와 등장
    경계(재물질화 후보 산출이 "해당 곡 delta의 06 블록 × N ≥ 곡 등장 경계"이므로 링크 변경을 뷰
    축으로 옮기려면 둘이 필요하다) · `isrc` = 대조용 기준 ISRC(있을 때만 — 상류 미제공이면 빈 값).
    """

    anime_id: int
    song_key: str
    title: str
    artist: str | None = None
    delta_id: str = ""
    episode: int = 1
    isrc: str = ""

    @property
    def query(self) -> str:
        """검색 질의 — 가수+곡명, 가수 미상이면 곡명만(FR-19 fallback URL 질의와 같은 축)."""
        return f"{self.artist} {self.title}".strip() if self.artist else self.title


@dataclass(frozen=True)
class SongLink:
    """`song_link` 행 — 컬럼·의미는 DDL(0027 + 0030)이 정본이고 여기서 재서술하지 않는다.

    ⚠️ 필드는 **최소 식별자 + 검수·재검증 축**뿐이다(저장 규정): 검색 응답의 제목·채널·
    썸네일·ISRC·앨범 따위 사본 필드를 여기에 추가하면 그 순간 저장 규정 위반이다(점수 계산 입력은
    어댑터 산출물로만 흐르고 배치 종료와 함께 사라진다).
    """

    link_id: uuid.UUID
    anime_id: int
    song_key: str
    song_title: str
    platform: LinkPlatform
    # 확인 시각·다음 기한은 **모든 행이 보유**한다(생성 시각 = 첫 확인). 기본값을 두지 않는
    # 이유: 기한 산출은 플랫폼별 임계를 아는 코드의 몫이라 누락이 조용한 기본값이 되면 안 된다.
    last_verified_at: datetime
    verify_due_at: datetime
    artist: str | None = None
    external_id: str | None = None
    url: str | None = None
    match_score: float | None = None
    status: LinkStatus = LinkStatus.CANDIDATE
    verify_failed: bool = False
    removed_reason: str | None = None
    platform_degraded: bool = False

    def __post_init__(self) -> None:
        # `song_link_removed_purged_ck`와 같은 규칙 — 파기 누락 행을 코드에서도 만들지 못하게.
        if self.status is LinkStatus.REMOVED and (
            self.external_id is not None or self.url is not None
        ):
            msg = (
                f"removed 행은 식별자·URL 파기가 강제된다(플랫폼 약관의 최소 저장·사멸 시 파기 규정): "
                f"link_id={self.link_id} "
                f"external_id={self.external_id!r}"
            )
            raise SongLinkError(msg)
        # `song_link_pending_empty_ck`와 같은 규칙 — 수기 대기는 아직 아무것도 매칭하지 않았다.
        if self.status is LinkStatus.MANUAL_PENDING and (
            self.external_id is not None or self.url is not None or self.match_score is not None
        ):
            msg = (
                f"manual_pending 행은 식별자·URL·점수를 갖지 않는다"
                f"(차단 중 발견한 곡의 수기 대기 행 — 아직 아무것도 매칭하지 않았다): link_id={self.link_id}"
            )
            raise SongLinkError(msg)

    @property
    def is_publishable(self) -> bool:
        """게시 자산화 자격(승인 링크) — 물질화 프로젝션이 이 판정으로 fallback 여부를 가른다."""
        return self.status in PUBLISHABLE_STATUSES


def link_id_for(anime_id: int, song_key: str, platform: LinkPlatform, external_id: str) -> uuid.UUID:
    """행 식별자 = (작품, 곡, 플랫폼, 최소 식별자) content-addressed.

    재수집이 같은 영상을 다시 찾아도 같은 행이라 후보가 부풀지 않고, **반려·사멸 이력이 새 후보로
    되살아나지 않는다**(같은 키를 재검사할 수 있다 — "반려 이력 유지·의심 링크 존치 금지").
    """
    return uuid.uuid5(_LINK_NAMESPACE, f"{anime_id}|{song_key}|{platform.value}|{external_id}")


# 수기 대기 행의 식별자 자리 — 아직 아무것도 매칭하지 않았다는 사실 자체가 빈 값이다.
PENDING_IDENTIFIER = ""


def pending_link_id(anime_id: int, song_key: str, platform: LinkPlatform) -> uuid.UUID:
    """수기 대기 행의 id — (작품, 곡, 플랫폼)당 1행. 차단이 몇 잡을 가도 행이 부풀지 않는다."""
    return link_id_for(anime_id, song_key, platform, PENDING_IDENTIFIER)


# ── 정규화·문자열 신호 ────────────────────────────────────────────────
def normalize(text: str) -> str:
    """비교용 정규화 — NFKC + casefold + 구두점 제거 + 공백 단일화(결정적).

    전각/반각·대소문자·구두점 차이로 완전일치가 깨지는 것만 흡수한다. 언어 변환·번역·음차는 하지
    않는다(그 순간 결정성이 사라지고 AI 격리 경계도 흐려진다).
    """
    folded = unicodedata.normalize("NFKC", text).casefold()
    chars = [c if (c.isalnum() or c.isspace()) else " " for c in folded]
    return " ".join("".join(chars).split())


def contains_phrase(haystack: str, needle: str) -> bool:
    """정규화 토큰열 기준 연속 부분열 포함 판정(빈 needle = False)."""
    hay_tokens = normalize(haystack).split()
    needle_tokens = normalize(needle).split()
    if not needle_tokens or len(needle_tokens) > len(hay_tokens):
        return False
    span = len(needle_tokens)
    return any(
        hay_tokens[i : i + span] == needle_tokens for i in range(len(hay_tokens) - span + 1)
    )


def negative_token_hits(text: str) -> tuple[str, ...]:
    """감점 토큰 적중 목록(중복 없이·열거 순서 유지) — cover/remix/live/…."""
    normalized = normalize(text)
    tokens = set(normalized.split())
    hits = []
    for token in NEGATIVE_TOKENS:
        parts = token.split()
        matched = parts[0] in tokens if len(parts) == 1 else contains_phrase(normalized, token)
        if matched:
            hits.append(token)
    return tuple(hits)


# ── 점수제 ───────────────────────────────────────────────────────────
@dataclass(frozen=True)
class ScoreWeights:
    """점수 가중치 — **전부 잡 설정 주입**(수치는 🔴 Phase B 실측 캘리브레이션, 코드 기본값 금지).

    축은 열거와 1:1이다: 완전일치 · 부분 포함 · 아티스트 일치 · 감점 토큰 · ISRC 대조 ·
    앨범명-작품 타이틀 포함 · 음악 카테고리 · licensedContent · topic 채널.
    """

    exact_match: float
    title_contains: float
    artist_match: float
    negative_token: float
    isrc_match: float
    album_title_match: float
    music_category: float
    licensed_content: float
    topic_channel: float


@dataclass(frozen=True)
class ScoredCandidate:
    """점수 산출 결과 — 영속 대상은 식별자·URL·점수뿐(나머지는 진단·정렬용 비영속)."""

    external_id: str
    url: str
    score: float
    signals: tuple[str, ...] = ()


def clamp_score(value: float) -> float:
    """`match_score` 컬럼(NUMERIC(5,3)) 표현 범위로 가둔 뒤 소수 3자리 반올림."""
    bounded = max(-SCORE_ABS_LIMIT, min(SCORE_ABS_LIMIT, value))
    return round(bounded, SCORE_SCALE)


def score_youtube(
    ref: SongRef,
    *,
    title: str,
    channel_title: str,
    is_music_category: bool,
    licensed_content: bool,
    is_topic_channel: bool,
    weights: ScoreWeights,
) -> tuple[float, tuple[str, ...]]:
    """YouTube 후보 점수 — 제목·채널 문자열 + `videos.list` 보강 신호 2종.

    보강 신호(음악 카테고리·licensedContent)는 search 응답에 없으므로 **보강 콜을 거친 값만** 들어
    온다. 보강을 생략하면 두 축이 조용히 0이 되는데, 그건 점수 축소지 중립이 아니라서 호출측이
    보강 콜을 건너뛰지 않는 것이 계약이다.
    """
    score = 0.0
    signals: list[str] = []
    haystack = f"{title} {channel_title}"
    if normalize(title) == normalize(ref.title):
        score += weights.exact_match
        signals.append("title_exact")
    elif contains_phrase(title, ref.title):
        score += weights.title_contains
        signals.append("title_contains")
    if ref.artist and contains_phrase(haystack, ref.artist):
        score += weights.artist_match
        signals.append("artist_match")
    hits = negative_token_hits(title)
    if hits:
        score -= weights.negative_token * len(hits)
        signals.extend(f"negative:{h}" for h in hits)
    if is_music_category:
        score += weights.music_category
        signals.append("music_category")
    if licensed_content:
        score += weights.licensed_content
        signals.append("licensed_content")
    if is_topic_channel:
        score += weights.topic_channel
        signals.append("topic_channel")
    return clamp_score(score), tuple(signals)


def score_spotify(
    ref: SongRef,
    *,
    name: str,
    artists: Sequence[str],
    album_name: str,
    isrc: str,
    anime_title: str,
    weights: ScoreWeights,
) -> tuple[float, tuple[str, ...]]:
    """Spotify 후보 점수 — 곡명·아티스트 + ISRC 대조 + 앨범명-작품 타이틀 포함(추가 콜 0).

    ISRC 대조는 **기준 ISRC가 있을 때만** 성립한다(`SongRef.isrc`). 상류가 기준값을 주지 않으면 이
    축은 발화하지 않는다 — 없는 근거를 다른 신호로 대체하지 않는다.
    """
    score = 0.0
    signals: list[str] = []
    if normalize(name) == normalize(ref.title):
        score += weights.exact_match
        signals.append("title_exact")
    elif contains_phrase(name, ref.title):
        score += weights.title_contains
        signals.append("title_contains")
    if ref.artist and any(normalize(a) == normalize(ref.artist) for a in artists):
        score += weights.artist_match
        signals.append("artist_match")
    hits = negative_token_hits(f"{name} {album_name}")
    if hits:
        score -= weights.negative_token * len(hits)
        signals.extend(f"negative:{h}" for h in hits)
    if ref.isrc and isrc and normalize(isrc) == normalize(ref.isrc):
        score += weights.isrc_match
        signals.append("isrc_match")
    if anime_title and album_name and contains_phrase(album_name, anime_title):
        score += weights.album_title_match
        signals.append("album_title_match")
    return clamp_score(score), tuple(signals)


def rank(candidates: Sequence[ScoredCandidate], *, limit: int) -> list[ScoredCandidate]:
    """상위 후보 선정 — 점수 내림차순, 동점은 **식별자 사전순**으로 결정적 고정.

    동점 tie-break가 없으면 같은 입력에서 응답 순서만 바뀌어도 순위가 흔들려 "동일 입력 = 동일 순위"가
    깨진다(재현 불가 = 결정론 점수제의 실패).
    """
    ordered = sorted(candidates, key=lambda c: (-c.score, c.external_id))
    return ordered[:limit]


# ── 재검증 판정·상태 전이 ─────────────────────────────────────────────
def next_due_at(at: datetime, *, threshold_days: int) -> datetime:
    """다음 재검증 기한 = 확인 시각 + 플랫폼별 임계(YouTube는 30일 상한 안).

    **임계를 아는 주체는 이 코드 한 곳**이다: 계약 뷰는 잡 설정을 읽을 채널이 없으므로 기한을
    행에 영속해야 뷰의 `verify_state` 산출과 재검증 대상 선정이 같은 식(`now ≥ verify_due_at`)을
    공유한다.
    """
    return at + timedelta(days=threshold_days)


def is_verifiable(link: SongLink) -> bool:
    """재검증 모수 판정 — **최소 식별자를 쥔 행만** 확인 대상이다(0030 due 인덱스 술어와 같은 식).

    상태 집합(사멸·수기 대기)으로 좁히면 안 된다: 수기 대기 행이 해소되며 남기는 **식별자 없는 기각
    행**이 그 그물을 빠져나가 영원히 due 모수에 남고, 확인할 대상이 없으니 매 잡 "확인 실패"로 계상돼
    `verify_failed`(= 약관 준수 신호)에 해소 불가능한 거짓 양성을 쌓는다. 판정을 식별자 유무로
    두면 그 부류가 자연히 빠지고, 스키마 술어와도 한 식으로 맞는다.
    """
    return link.external_id is not None


def is_due(link: SongLink, *, now: datetime) -> bool:
    """due 판정식 — `now ≥ verify_due_at` **한 식**(. 계약 뷰가 소비하는 것과 같은 식).

    `status`를 보지 않는다: 기각 행도 식별자를 쥔 채 남으므로 재검증 또는 삭제 대상이다(0027·0030
    due 인덱스 주석과 같은 규칙). 확인할 식별자 자체가 없는 상태(사멸·수기 대기)를 모수에서 빼는
    것은 판정식이 아니라 **선정 술어**의 몫이라 호출측(`선정 = IDENTIFIER_FREE_STATUSES 제외`)에 둔다.
    """
    return now >= link.verify_due_at


def mark_verified(link: SongLink, *, at: datetime, threshold_days: int) -> SongLink:
    """생존 확인 성공 — 확인 시각·다음 기한 갱신 + 실패 마커 해제."""
    return replace(
        link,
        last_verified_at=at,
        verify_due_at=next_due_at(at, threshold_days=threshold_days),
        verify_failed=False,
    )


def mark_verify_failed(link: SongLink) -> SongLink:
    """기한 내 확인 실패·만료 초과 마커(약관 준수 신호·관측 경보 재료).

    ⚠️ 죽음(삭제·비공개)을 표시하는 값이 아니다 — 그건 `status=removed`가 표시한다. 기한을 늘리지
    않는 것이 핵심이다: 실패해도 그 행은 계속 due로 남아 다음 잡이 다시 확인한다.
    """
    return replace(link, verify_failed=True)


def mark_removed(link: SongLink, *, at: datetime, reason: str, threshold_days: int) -> SongLink:
    """사멸(삭제·비공개 감지) — 상태 `removed` + **식별자·URL 즉시 파기** + 사유.

    행을 지우지 않는 이유는 재수집·수기 후보 추적이다(0027 주석). 파기는 API Data 무기한 보유 0의
    이행이라 코드·스키마 양쪽에서 강제한다.

    ⚠️ `verify_failed`는 **끈다**: 확인 자체는 성공했고(죽었음을 확인했다) 죽음의 표시는 상태
    컬럼이다 — 여기서 실패 마커를 켜면 뷰의 `failed`(기한 내 확인 실패)와 의미가 겹친다. 기한은
    계속 갱신해 "기한 없는 행 0"을 유지한다.
    """
    return replace(
        link,
        external_id=None,
        url=None,
        status=LinkStatus.REMOVED,
        last_verified_at=at,
        verify_due_at=next_due_at(at, threshold_days=threshold_days),
        verify_failed=False,
        removed_reason=reason,
    )


# ── 검색 시도 이력(후보 0 곡의 재검색 종료 조건) ────────────────
@dataclass(frozen=True)
class SongSearchAttempt:
    """(작품, 곡, 플랫폼)당 검색 실패 이력 — 재검색 백오프·정지의 축(`song_search_attempt` DDL 1:1).

    후보 0인 곡은 **살아 있는 행이 없어** 매 잡이 다시 검색한다(백오프·이월 없음). 행이 없는
    상태로는 "몇 번 시도했는지"를 어디에도 적을 수 없으므로 시도 자체를 영속한다.

    기한 축은 재검증(`verify_due_at`)과 **동형**이다: 임계를 아는 주체(수집 코드)가 다음 시도
    시각을 행에 적고, 선정은 `now ≥ next_attempt_at` 한 식만 본다. 다른 점은 지수 백오프라는 것뿐
    (실패가 쌓일수록 간격이 벌어진다 — 곡별 무한 쿼터 누수 차단).

    ⚠️ `failure_count`만 적고 "정지 여부"는 적지 않는다 — 정지 판정은 잡 설정의 상한과 **읽는 시점에**
    비교한다(`is_exhausted`). 상한을 행에 굳히면 설정 변경이 기존 행에 닿지 않아 조용한 정책이 된다
    (코드·데이터 기본값 금지).
    """

    anime_id: int
    song_key: str
    platform: LinkPlatform
    failure_count: int
    last_attempt_at: datetime
    next_attempt_at: datetime

    def is_exhausted(self, *, failure_limit: int) -> bool:
        """상한 초과 = 자동 재검색 정지(수기 대기 행으로 넘긴 상태 — 관례)."""
        return self.failure_count > failure_limit

    def is_backoff_active(self, *, now: datetime) -> bool:
        """백오프 기간 중 = 이번 잡은 건너뛴다(`now ≥ next_attempt_at` 한 식 — 동형)."""
        return now < self.next_attempt_at


def next_attempt_at(at: datetime, *, base_days: int, failure_count: int) -> datetime:
    """다음 검색 시도 기한 — **지수 백오프**(base × 2^(실패-1)일).

    재검증 기한(`next_due_at`)이 고정 임계인 것과 달리 여기는 지수다: 후보 0은 "아직 업로드되지
    않았다"거나 "질의로는 못 찾는다"는 뜻이라 시간이 갈수록 재시도의 기대값이 떨어지는데, 고정 간격은
    곡 수 × 잡 수만큼 쿼터를 계속 태운다.
    """
    exponent = max(0, failure_count - 1)
    return at + timedelta(days=base_days * (2**exponent))


def record_search_failure(
    previous: SongSearchAttempt | None,
    *,
    anime_id: int,
    song_key: str,
    platform: LinkPlatform,
    at: datetime,
    base_days: int,
) -> SongSearchAttempt:
    """검색 실패(후보 0) 1회 적립 — 실패 수 +1 + 다음 시도 기한 재산출."""
    failure_count = (previous.failure_count if previous is not None else 0) + 1
    return SongSearchAttempt(
        anime_id=anime_id,
        song_key=song_key,
        platform=platform,
        failure_count=failure_count,
        last_attempt_at=at,
        next_attempt_at=next_attempt_at(at, base_days=base_days, failure_count=failure_count),
    )
