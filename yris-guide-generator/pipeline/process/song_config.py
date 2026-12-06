"""삽입곡 링크 운영 파라미터 주입 — 잡 설정의 `[profiles.<p>.song_link]` 섹션 로더.

**코드 기본값 금지**: 점수 가중치는 실측 캘리브레이션 전까지 🔴이고, 쿼터
버킷·재검증 임계는 운영 자산이라 값을 코드에 박으면 조용한 정책이 된다. 필수 키가 하나라도 비면
`JobRejected`(빈 실행 금지 — `load_process_config`와 동형·같은 TOML 파일의 별개 섹션).

**YouTube 재검증 임계에는 상한이 있다**(30일 — 미인증 API Data 보유 규정). 운영 값이 상한을
넘으면 약관 위반이라 로더가 거부한다 — 설정 실수로 넘어갈 수 있는 종류의 규칙이 아니다.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any

from orchestration.errors import JobRejected

from pipeline.process.song_link import ScoreWeights

SONG_LINK_SECTION = "song_link"

# 약관 상한 — YouTube API Data 재검증 주기(30일). 설정 상한이지 튜닝 값이 아니다.
YOUTUBE_MAX_REVERIFY_DAYS = 30

_WEIGHT_KEYS: tuple[tuple[str, str], ...] = (
    ("exact_match", "weight_exact_match"),
    ("title_contains", "weight_title_contains"),
    ("artist_match", "weight_artist_match"),
    ("negative_token", "weight_negative_token"),
    ("isrc_match", "weight_isrc_match"),
    ("album_title_match", "weight_album_title_match"),
    ("music_category", "weight_music_category"),
    ("licensed_content", "weight_licensed_content"),
    ("topic_channel", "weight_topic_channel"),
)


@dataclass(frozen=True)
class SongLinkConfig:
    """링크 트랙 운영 파라미터 스냅샷(전부 잡 설정 주입 — 코드 기본값 없음).

    - `youtube_search_call_budget` : search 쿼터 버킷 — **런당** 예산(일 단위 아님 — 일 축
                                     초과분은 403 quotaExceeded 이월로 흡수. 참고 축: API 일
                                     10,000유닛 ÷ 콜당 100유닛 = 일 100콜).
    - `search_result_limit`        : 검색 응답 요청 개수(점수 계산 모수).
    - `candidate_limit`            : `song_link`에 영속할 상위 후보 수(검수 큐 유입량).
    - `youtube_reverify_days` / `spotify_reverify_days` : due 판정 임계(플랫폼별·초기 보수값).
    - `search_failure_limit`       : 후보 0 재검색 실패 상한(초과 = 수기 대기 전환·정지).
    - `search_backoff_days`        : 재검색 백오프 기준일(지수 — base × 2^(실패-1)).
    - `weights`                    : 점수 가중치 9축(🔴 Phase B 실측 캘리브레이션).
    """

    youtube_search_call_budget: int
    search_result_limit: int
    candidate_limit: int
    youtube_reverify_days: int
    spotify_reverify_days: int
    search_failure_limit: int
    search_backoff_days: int
    weights: ScoreWeights


def load_song_link_config(doc: dict[str, Any], profile: str) -> SongLinkConfig:
    """활성 프로파일의 `[profiles.<p>.song_link]`에서 링크 파라미터를 로드·검증한다."""
    profiles = doc.get("profiles")
    if not isinstance(profiles, dict) or profile not in profiles:
        raise JobRejected(f"활성 프로파일 부재: {profile!r}")
    body = profiles[profile]
    if not isinstance(body, dict):
        raise JobRejected(f"프로파일 형식 오류: {profile!r}")
    section = body.get(SONG_LINK_SECTION)
    if not isinstance(section, dict):
        raise JobRejected(
            f"프로파일 {profile!r} [song_link] 섹션 결손(코드 기본값 금지 — FR-19 운영 파라미터)"
        )

    youtube_days = _require_positive_int(section, "youtube_reverify_days", profile)
    if youtube_days > YOUTUBE_MAX_REVERIFY_DAYS:
        raise JobRejected(
            f"프로파일 {profile!r} song_link.youtube_reverify_days={youtube_days} — "
            f"약관 상한 {YOUTUBE_MAX_REVERIFY_DAYS}일 초과(미인증 API Data 보유 기한 규정)"
        )
    return SongLinkConfig(
        youtube_search_call_budget=_require_positive_int(
            section, "youtube_search_call_budget", profile
        ),
        search_result_limit=_require_positive_int(section, "search_result_limit", profile),
        candidate_limit=_require_positive_int(section, "candidate_limit", profile),
        youtube_reverify_days=youtube_days,
        spotify_reverify_days=_require_positive_int(section, "spotify_reverify_days", profile),
        search_failure_limit=_require_positive_int(section, "search_failure_limit", profile),
        search_backoff_days=_require_positive_int(section, "search_backoff_days", profile),
        weights=ScoreWeights(
            **{field: _require_weight(section, key, profile) for field, key in _WEIGHT_KEYS}
        ),
    )


def _require_positive_int(section: dict[str, Any], key: str, profile: str) -> int:
    value = section.get(key)
    # bool은 int 서브타입이라 명시 배제(True/False를 파라미터로 오해석 방지).
    if not isinstance(value, int) or isinstance(value, bool) or value <= 0:
        raise JobRejected(f"프로파일 {profile!r} song_link.{key} 결손/무효(양의 정수 필요)")
    return value


def _require_weight(section: dict[str, Any], key: str, profile: str) -> float:
    """가중치는 **크기**만 설정한다 — 가·감의 방향은 산식이 고정한다(부호 뒤집기 금지)."""
    value = section.get(key)
    if isinstance(value, bool) or not isinstance(value, (int, float)) or value < 0:
        raise JobRejected(f"프로파일 {profile!r} song_link.{key} 결손/무효(0 이상 실수 필요)")
    return float(value)
