"""삽입곡 링크 프로젝션 — `youtubeLink`·`spotifyLink` 값 규칙(FR-19·QC-6· 스키마 개정 ②).

**두 필드는 항상 채워진다**(부재 케이스 없음 — 종전 "필드 부재 = 미노출" 규칙 폐기). 값은 둘 중
하나다:
  - **승인 링크 URL**: `song_link` 상태가 `approved`|`manual`인 유일 행의 URL(곡·플랫폼당 승인 ≤ 1을
    부분 유니크가 구조 강제 —. 물질화는 그 유일 행만 소비하고 선택 규칙을 두지 않는다).
  - **fallback 검색 URL**: 승인 링크 부재(운영자 미입력·검수 미승인·재검증 사멸 `removed`·차단 수기
    대기 `manual_pending` 포함) 시 **결정적으로 생성**한다. 같은 입력 = 같은 URL.

fallback 질의 = `<가수> <곡명>`(가수 미상이면 곡명만 — 링크 수집 질의 `SongRef.query`와 같은 축).
플랫폼별 인코딩 고정: YouTube는 공백을 `+`로 결합한 `search_query` 파라미터, Spotify는 공백을
`%20`으로 결합한 검색 경로다(계약 `contracts/fe-view/06-music-releases.schema.json` description 정본).

⚠️ **비ASCII는 그대로 둔다**(계약 샘플 정합 — `search_query=YOASOBI+勇者`). 다만 URL 구조를 깨는
문자(`% & # ? + /`)만 percent-encoding한다: 곡명에 `&`가 있으면 질의가 잘려 **다른 곡을 검색하는
URL**이 나가는데, 계약 description은 공백 규칙만 정하고 이 경우를 정하지 않는다(스펙 공백 — 보고).
"""

from __future__ import annotations

import unicodedata
from dataclasses import dataclass
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence

    from pipeline.materialize.models import SongLinkRow

# 검색 URL 기저(계약 description 정본 문자열 — 값 규칙 테스트가 스키마 문면과 대조한다).
YOUTUBE_SEARCH_BASE = "https://www.youtube.com/results?search_query="
SPOTIFY_SEARCH_BASE = "https://open.spotify.com/search/"

# 플랫폼별 공백 결합자(계약 description: YouTube `+` · Spotify percent-encoding `%20`).
YOUTUBE_SPACE = "+"
SPOTIFY_SPACE = "%20"

# URL 구조 문자만 percent-encoding(비ASCII는 계약 샘플대로 원문 유지). `%`가 먼저여야 이중 인코딩이
# 되지 않는다(치환 순서가 곧 결정성 — dict 순서 고정).
_ESCAPES: tuple[tuple[str, str], ...] = (
    ("%", "%25"),
    ("&", "%26"),
    ("#", "%23"),
    ("?", "%3F"),
    ("+", "%2B"),
    ("/", "%2F"),
)


def search_query(title: str, artist: str | None) -> str:
    """fallback 검색 질의 — `<가수> <곡명>`, 가수 미상이면 곡명만(공백 단일화·양끝 절단).

    링크 수집이 쓰는 질의(`pipeline.process.song_link.SongRef.query`)와 같은 축이다 — 검수 화면과
    게시 fallback이 같은 검색 결과를 가리키게.
    """
    parts = [p for p in ((artist or "").strip(), (title or "").strip()) if p]
    return " ".join(" ".join(parts).split())


def _escape(text: str) -> str:
    for raw, encoded in _ESCAPES:
        text = text.replace(raw, encoded)
    return text


def youtube_fallback_url(title: str, artist: str | None = None) -> str:
    """YouTube 검색 URL — `results?search_query=<질의>`(공백 `+` 결합)."""
    return YOUTUBE_SEARCH_BASE + _escape(search_query(title, artist)).replace(" ", YOUTUBE_SPACE)


def spotify_fallback_url(title: str, artist: str | None = None) -> str:
    """Spotify 검색 URL — `search/<질의>`(공백 `%20` 결합)."""
    return SPOTIFY_SEARCH_BASE + _escape(search_query(title, artist)).replace(" ", SPOTIFY_SPACE)


def _match_key(text: str) -> str:
    """곡 대조 키 — NFKC + casefold + 공백 단일화(결정적). 번역·음차는 하지 않는다."""
    return " ".join(unicodedata.normalize("NFKC", text or "").casefold().split())


@dataclass(frozen=True)
class SongLinkIndex:
    """뷰의 곡 행 → 링크 상태 조회 인덱스(결정적).

    ⚠️ 06 블록 delta payload의 **곡 식별자 필드가 계약에 없어**(곡명·설명만 — 블록 필드 스키마는
    ai/ 재량) 뷰 행과 링크 행을 이을 축은 곡명뿐이다. 그래서 카탈로그 곡명·곡 논리 키 둘 다를 대조
    키로 색인하고, 어느 쪽과도 맞지 않는 행은 **곡명만으로 fallback**(가수 미상 취급)한다 — 링크가
    누락돼도 두 필드는 채워진다.
    """

    by_key: dict[str, SongLinkRow]

    @classmethod
    def build(cls, rows: Iterable[SongLinkRow]) -> SongLinkIndex:
        index: dict[str, SongLinkRow] = {}
        # 곡명 충돌 시 결정적으로 첫 행(song_key 사전순)만 남긴다 — 순서 의존 방지.
        for row in sorted(rows, key=lambda r: (r.song_key, r.title)):
            for candidate in (_match_key(row.title), _match_key(row.song_key)):
                if candidate and candidate not in index:
                    index[candidate] = row
        return cls(by_key=index)

    def lookup(self, title: str) -> SongLinkRow | None:
        return self.by_key.get(_match_key(title))


EMPTY_SONG_LINKS = SongLinkIndex(by_key={})


def resolve_song_urls(
    title: str, index: SongLinkIndex | None, *, payload_artist: str | None = None
) -> tuple[str, str]:
    """뷰 곡 행의 (youtubeLink, spotifyLink) — 승인 URL 우선, 부재 시 fallback 검색 URL.

    승인 링크가 있는 플랫폼만 그 URL을 쓰고 **나머지는 fallback**이다(플랫폼은 서로를 막지 않는다).
    링크 행 자체가 없으면 뷰 행의 곡명으로 fallback을 만든다. 가수는 **카탈로그 우선·추출 폴백**
    이다: 카탈로그 곡 행이 운영 정본이고, 그 행이 없거나 가수가 비었을 때만 추출 payload가
    실은 가수로 질의를 좁힌다 — 곡명만으로는 동명 곡을 가리키는 검색 URL이 나간다.
    """
    row = index.lookup(title) if index is not None else None
    query_title = row.title if row is not None and row.title else title
    artist = (row.artist if row is not None else None) or payload_artist
    youtube = row.youtube_url if row is not None and row.youtube_url else None
    spotify = row.spotify_url if row is not None and row.spotify_url else None
    return (
        youtube or youtube_fallback_url(query_title, artist),
        spotify or spotify_fallback_url(query_title, artist),
    )


def link_state_components(rows: Sequence[SongLinkRow], *, boundary_n: int) -> tuple[tuple[str, ...], ...]:
    """입력 해시의 삽입곡 링크 성분 — **경계 N에 실리는 곡**(등장 경계 ≤ N)의 승인 URL 상태.

    성분은 **렌더 영향 값**(플랫폼별 승인 URL 유무·값)이다: 승인·기각·수기 변경·재검증 사멸이 전부
    이 값을 바꾸므로 그 전이가 해시 변경으로 잡힌다. 반대로 후보 수집처럼 게시에 닿지
    않는 상태 변화는 값을 바꾸지 않아 매 잡 전량 재물질화가 되지 않는다(렌더 진실 정렬).

    N < 곡 등장 경계인 뷰는 그 곡을 싣지 않으므로 성분에서 빠진다 — 후보 산출 규칙("06 블록 ×
    N ≥ 곡 등장 경계")과 1:1이다.
    """
    return tuple(
        sorted(
            (row.song_key, row.youtube_url or "", row.spotify_url or "")
            for row in rows
            if row.episode <= boundary_n
        )
    )
