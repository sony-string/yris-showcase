"""YouTube Data API v3 어댑터 — 삽입곡 링크 후보 검색 + `videos.list` 보강·생존 확인.

공식 API 단독(yt-dlp 등 비공식 스크래핑 병행 금지: 공식 API 채택 시 병행 자체가 정책 위반).
호출은 2종뿐이다:

  - `search.list`  : 곡명+아티스트 질의로 후보 videoId 확보. **자체 쿼터 버킷은 런 단위 예산**이다
                     (일 단위 아님 — 값 산정의 참고 축이 API 일 쿼터 10,000유닛 ÷ 콜당 100유닛
                     = 일 100콜일 뿐이다). 어댑터가 스스로 세고, 소진되면 호출 전에
                     `YoutubeQuotaExceeded`로 끊는다(호출해 보고 403을 받는 낭비 방지). 하루 여러
                     런이 돌면 API 쪽 일 쿼터가 먼저 소진될 수 있고, 그 403(quotaExceeded)은 같은
                     이월 경로로 흡수된다 — 일 단위 영속 회계는 두지 않는다(확정 설계).
  - `videos.list`  : 50개 ID 배치·콜당 1유닛. **두 용도 공용** — ① 후보 보강(search 응답엔 없는
                     음악 카테고리·licensedContent 확보) ② 재검증 생존 확인(응답에 없는 ID =
                     삭제·비공개). 같은 호출을 재사용하는 것이 스펙 문면이다.

산출은 **최소 식별자 + 점수 입력 신호**뿐이고 응답 본문은 어디에도 영속되지 않는다(저장
규정 — 영속 필드는 `song_link` DDL이 스키마로 강제). 이 모듈은 `llm/`을 import하지 않는다(AI 격리
— 검색 응답의 LLM·임베딩·프롬프트 투입 금지, 코드 경계로 강제).
"""

from __future__ import annotations

from collections.abc import Mapping
from dataclasses import dataclass
from typing import TYPE_CHECKING, Any

from adapters.base import AdapterError, Backoff, SourceApiError, Transport, fetch

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence

SOURCE_ID = "youtube"

# 트랜스포트 논리 질의 종류(실 HTTP 엔드포인트 매핑은 프로덕션 트랜스포트 몫).
KIND_SEARCH = "youtube_search"
KIND_VIDEOS = "youtube_videos"

# `videos.list` 배치 상한 — API 규격(콜당 50 ID·1유닛). 쿼터 산식의 근거값이라 설정이 아니다.
VIDEOS_BATCH_SIZE = 50

# 음악 카테고리 id(YouTube 고정 카테고리 — 점수 입력 신호 ①). 가중치 수치만 잡 설정이다.
MUSIC_CATEGORY_ID = "10"

# 쿼터 소진 사유 코드(403 + 이 사유 = 이월 대상, 그 외 403 = 키·권한 문제라 실패).
QUOTA_EXCEEDED_REASON = "quotaExceeded"

# topic 채널 표기(YouTube 자동 생성 아티스트 채널 — 점수 입력 신호 ③).
TOPIC_CHANNEL_SUFFIX = " - Topic"

_WATCH_URL = "https://www.youtube.com/watch?v="


class YoutubeQuotaExceeded(AdapterError):
    """search 쿼터 소진(자체 버킷 소진 또는 403 quotaExceeded) — 런 비차단·다음 증분 잡 이월.

    ⚠️ 실패가 아니라 **격리-진행**이다: 잔여 곡은 링크-미수집 마커를 받고 다음 잡이 다시 시도한다
    (미수집 = 행 부재라 이월에 별도 상태가 필요 없다).
    """

    def __init__(self, spent: int, budget: int) -> None:
        super().__init__(f"youtube search 쿼터 소진: {spent}/{budget}콜")
        self.spent = spent
        self.budget = budget


@dataclass(frozen=True)
class YoutubeCandidate:
    """search 후보 — **비영속**(점수 계산 입력). 영속되는 것은 videoId·URL뿐이다."""

    video_id: str
    title: str
    channel_title: str = ""

    @property
    def url(self) -> str:
        """식별자 유래 URL(결정적 파생 — 응답의 URL 문자열을 저장하지 않는다)."""
        return video_url(self.video_id)


@dataclass(frozen=True)
class YoutubeVideoDetail:
    """`videos.list` 보강 응답 — 점수 입력 신호 2종. 재검증에서는 존재 자체가 생존 신호다."""

    video_id: str
    category_id: str = ""
    licensed_content: bool = False
    channel_title: str = ""

    @property
    def is_music_category(self) -> bool:
        return self.category_id == MUSIC_CATEGORY_ID

    @property
    def is_topic_channel(self) -> bool:
        return self.channel_title.endswith(TOPIC_CHANNEL_SUFFIX)


def video_url(video_id: str) -> str:
    return f"{_WATCH_URL}{video_id}"


def video_id_from_url(url: str) -> str | None:
    """수기 입력 URL에서 **최소 식별자만** 추출(소화 시 식별자 추출·영속).

    `watch?v=`·`youtu.be/`·`/shorts/` 3형태만 받는다. 그 외(재생목록·채널·검색 URL)는 None —
    곡 단위 링크가 아니라서 임의 해석하지 않는다(수기 입력은 사람이 다시 넣으면 된다).
    """
    text = url.strip()
    for marker in ("watch?v=", "youtu.be/", "/shorts/"):
        if marker in text:
            tail = text.split(marker, 1)[1]
            token = tail.split("&", 1)[0].split("?", 1)[0].split("/", 1)[0]
            return token or None
    return None


class YoutubeAdapter:
    """YouTube Data API 어댑터 — search(쿼터 버킷) + videos.list(배치 보강·생존 확인).

    `search_call_budget`는 **잡 설정 주입**(코드 기본값 금지 — 쿼터는 운영 자산이다). 버킷은 이
    어댑터 인스턴스의 수명(= 한 런) 기준이 **확정 설계**다: 일 단위 영속 회계는 두지 않고 런
    예산으로 보수적으로 끊으며, 미수집분은 마커 + 다음 잡 이월로, API 쪽 일 쿼터 소진(403)은
    같은 이월 경로로 흡수한다. 온디맨드 배치라 하루 런 수가 고정되지 않아 일 축 회계는 영속
    없이는 거짓이 되는데, 그 영속을 세울 만큼 이 축이 위험하지 않다(최악 = 이월 지연).
    """

    source_id = SOURCE_ID

    def __init__(
        self,
        transport: Transport,
        *,
        search_call_budget: int,
        backoff: Backoff | None = None,
    ) -> None:
        self._transport = transport
        self._backoff = backoff or Backoff()
        self._budget = search_call_budget
        self._spent = 0

    @property
    def search_calls_spent(self) -> int:
        return self._spent

    @property
    def search_budget_left(self) -> int:
        return max(0, self._budget - self._spent)

    def search(self, query: str, *, limit: int) -> list[YoutubeCandidate]:
        """곡 1건의 후보 검색(콜 1회 = 버킷 1). 소진 시 `YoutubeQuotaExceeded`."""
        if self.search_budget_left <= 0:
            raise YoutubeQuotaExceeded(self._spent, self._budget)
        self._spent += 1
        body = self._fetch(KIND_SEARCH, {"q": query, "maxResults": limit, "type": "video"})
        candidates: list[YoutubeCandidate] = []
        for item in body.get("items", []):
            video_id = _video_id(item)
            if not video_id:
                continue  # id 없는 항목(채널·재생목록 혼입)은 곡 링크가 아니다.
            snippet = item.get("snippet") or {}
            candidates.append(
                YoutubeCandidate(
                    video_id=video_id,
                    title=str(snippet.get("title", "")),
                    channel_title=str(snippet.get("channelTitle", "")),
                )
            )
        return candidates

    def videos(self, video_ids: Sequence[str]) -> dict[str, YoutubeVideoDetail]:
        """ID 배치(50개/콜) 보강·생존 확인. **응답에 없는 ID = 삭제·비공개**(호출측 판정 근거).

        후보 보강과 재검증이 같은 호출을 공유한다(쿼터 영향 미미, 콜당 1유닛).
        """
        details: dict[str, YoutubeVideoDetail] = {}
        for batch in _batched(video_ids, VIDEOS_BATCH_SIZE):
            body = self._fetch(
                KIND_VIDEOS, {"id": ",".join(batch), "part": "snippet,contentDetails"}
            )
            for item in body.get("items", []):
                video_id = str(item.get("id", ""))
                if not video_id:
                    continue
                snippet = item.get("snippet") or {}
                content = item.get("contentDetails") or {}
                details[video_id] = YoutubeVideoDetail(
                    video_id=video_id,
                    category_id=str(snippet.get("categoryId", "")),
                    licensed_content=bool(content.get("licensedContent", False)),
                    channel_title=str(snippet.get("channelTitle", "")),
                )
        return details

    def _fetch(self, kind: str, params: Mapping[str, Any]) -> Mapping[str, Any]:
        """공통 계약 ⓒ 경유 + 쿼터 소진 분류(403 quotaExceeded → 이월 대상 예외)."""
        try:
            return fetch(self._transport, kind, params, source=SOURCE_ID, backoff=self._backoff)
        except SourceApiError as exc:
            if exc.reason == QUOTA_EXCEEDED_REASON:
                # 남은 버킷을 즉시 소진 처리 — 같은 런에서 이후 곡이 확정 실패할 콜을 더 쏘지 않는다.
                self._spent = max(self._spent, self._budget)
                raise YoutubeQuotaExceeded(self._spent, self._budget) from exc
            raise


def _video_id(item: Mapping[str, Any]) -> str:
    """search 응답의 videoId(`id.videoId`) — 문자열 id 형태(videos.list 응답)도 받는다."""
    raw = item.get("id")
    if isinstance(raw, Mapping):
        return str(raw.get("videoId", ""))
    return str(raw or "")


def _batched(values: Sequence[str], size: int) -> Iterable[tuple[str, ...]]:
    for start in range(0, len(values), size):
        yield tuple(values[start : start + size])
