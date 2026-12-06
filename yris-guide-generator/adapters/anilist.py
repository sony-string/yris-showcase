"""AniList 어댑터 — 캐릭터 canonical 이미지(단일 엔트리) + 정체 노출형 판별 힌트.

계약 ⓐ·ⓓ: 이미지 **바이트는 S3 적재**(예외 — DB 비저장), 어댑터는 저작권 토글 뒤에 격리
(비활성 시 산출·S3 적재 정지). `alternativeSpoiler`·`alternative` 이름은 **정체 노출형 의심**
판별 힌트(assets.py가 소비). 캐릭터당 단일 canonical 이미지(PRD 실측 한계).
"""

from __future__ import annotations

from collections.abc import Mapping
from dataclasses import dataclass
from typing import Any

from adapters.base import Backoff, Transport, fetch

SOURCE_ID = "anilist_image"  # 이미지 어댑터 토글 키(RunTask source_toggles / onboarding 기본)

# 작품 타이틀 조회의 소스 식별(provenance·예외 메시지). **이미지 토글과 별개 축**이다 — 타이틀은
# 저작권 격리 대상(이미지 바이트)이 아니라 로스터 진입점 자동 유도의 입력이라, 이미지 토글이
# 꺼져도 수집돼야 한다. 같은 상수를 쓰면 토글 off 작품에서 진입점 유도가 통째로 죽는다.
TITLE_SOURCE_ID = "anilist"

# 방영 상태 어휘(AniList MediaStatus) — 방영된 회차 수를 세는 갈래.
STATUS_FINISHED = "FINISHED"
STATUS_RELEASING = "RELEASING"
STATUS_NOT_YET_RELEASED = "NOT_YET_RELEASED"
STATUS_CANCELLED = "CANCELLED"
STATUS_HIATUS = "HIATUS"


@dataclass(frozen=True)
class AniListTitles:
    """AniList 작품 타이틀 3종 — 어드민 노출 + 로스터 진입점 후보 체인의 입력.

    `native`(일어 원제)는 영속·노출 대상이지만 **진입점 체인에서는 제외**된다(ko.wikipedia 리다이렉트
    실효가 낮아 API 호출만 늘린다). 체인 순서 판단은 process 소관이고 이
    어댑터는 3종을 그대로 산출한다.
    """

    native: str | None
    romaji: str | None
    english: str | None
    revision: str


@dataclass(frozen=True)
class CharacterImage:
    """AniList 캐릭터 소스 엔트리 — 이미지 참조 + 이름 2표기 + 정체 노출형 판별 힌트.

    `image_url`은 S3 적재 원천 URL(적재 후 산출 레코드엔 S3 키만 — assets.py). `has_alt_spoiler`·
    `has_mask_realname_link`는 정체 노출형 의심 판별의 결정적 힌트다.

    `name_full`·`name_native`는 소스가 선언한 **같은 인물의 두 표기**다. 이미지와 같은 응답에서
    오지만 저작권 격리 축이 아니다(격리 대상은 이미지 바이트다 — 타이틀과 같은 갈래). 이름 노출
    정책이 로스터 병기(로마자)와 자막 표면(가나)을 한 인물로 잇는 유일한 축이라, 이미지 토글과
    무관하게 수집한다.
    """

    entity_ref: str  # 캐릭터 엔티티 참조(작품 네임스페이스 slug 힌트)
    image_url: str
    first_seen_ordinal: int | None
    has_alt_spoiler: bool  # alternativeSpoiler 보유
    has_mask_realname_link: bool  # 가면↔본명 링크 보유
    revision: str
    name_full: str = ""  # 라틴 표기(name.full)
    name_native: str | None = None  # 원어 표기(name.native — 가나·한자)
    # 출연 목록 축(민팅·표출 대조의 재료) — 비중 분류는 시즌 간 최고 등급으로 병합된 값이고,
    # 별칭 두 배열은 원문 그대로다(괄호 병기 분리는 대조 사전 몫). 결측 role은 빈 문자열.
    role: str = ""
    alt_names: tuple[str, ...] = ()  # 일반 별칭(표기 변형·통칭)
    alt_spoiler_names: tuple[str, ...] = ()  # 정체 별칭(가면 후보 — 노출 전 본명과 분리)
    # 이름·성 조각(name.first·name.last — 라틴). 소스가 비워 둔 인물은 None이다(지어내지 않는다).
    name_first: str | None = None
    name_last: str | None = None


@dataclass(frozen=True)
class AniListSeasonMedia:
    """등록된 (시즌, AniList 항목) 하나의 회차 수·방영 시작일 — 시즌 없는 위키의 시즌 채움 재료.

    시즌은 AniList가 아니라 **등록 설정**이 준 값이다(AniList에는 「몇 기」라는 축이 없다). 회차 수와
    시작일은 AniList 값이고, 모르면 None이다 — 방영 중이라 회차 수가 비었거나 일자가 빠진 항목을
    추정으로 채우면 시즌 경계를 지어내는 셈이라 채우지 않는다.
    """

    season: int
    media_id: int
    episodes: int | None
    start_date: str | None  # ISO YYYY-MM-DD — 연·월·일이 다 있을 때만
    # 방영 상태(AniList 어휘 그대로 — FINISHED·RELEASING·NOT_YET_RELEASED·CANCELLED·HIATUS). 모르면 None.
    status: str | None = None
    # 방영된 회차 수 — 끝난 항목은 회차 수, 방영 중이면 다음 방영 회차 직전까지. 모르면 None(지어내지 않는다).
    aired_episodes: int | None = None
    # 방영된 회차의 방영일(일본 날짜, 1화부터 순서대로) — 일정을 모르는 회차는 None.
    aired_dates: tuple[str | None, ...] = ()

    @property
    def releasing(self) -> bool:
        """지금 방영 중인가(휴방 포함) — 회차가 더 나올 항목."""
        return self.status in (STATUS_RELEASING, STATUS_HIATUS)


class AniListAdapter:
    """AniList 캐릭터 이미지 어댑터 — 저작권 토글 뒤 격리(source_id=anilist_image)."""

    source_id = SOURCE_ID

    def __init__(self, transport: Transport, *, backoff: Backoff | None = None) -> None:
        self._transport = transport
        self._backoff = backoff or Backoff()

    def fetch_titles(self) -> AniListTitles:
        """작품 타이틀 3종(`title.native/romaji/english`). 에러는 예외 승격(ⓒ).

        **이미지 토글과 무관하게 호출된다**(TITLE_SOURCE_ID 주석) — 저작권 격리 축이 아니다.
        결측 타이틀은 None으로 남기고(비차단), KO 작품명은 TMDB 소관이라 여기서 다루지 않는다.
        """
        body: Mapping[str, Any] = fetch(
            self._transport, "anilist_titles", {}, source=TITLE_SOURCE_ID, backoff=self._backoff
        )
        title: Mapping[str, Any] = body.get("title", {})
        return AniListTitles(
            native=title.get("native"),
            romaji=title.get("romaji"),
            english=title.get("english"),
            revision=str(body.get("revision", "r0")),
        )

    def fetch_season_media(self) -> list[AniListSeasonMedia]:
        """등록된 시즌별 항목의 회차 수·방영 시작일(등록 순서). 에러는 예외 승격(ⓒ).

        이미지 토글과 무관하다(타이틀과 같은 근거 — 저작권 격리 축이 아니다). 응답에 없는 항목은
        회차 수·시작일을 None으로 남긴다 — 시즌 채움 규칙이 그 결손을 보고 멈춘다.
        """
        body: Mapping[str, Any] = fetch(
            self._transport, "anilist_season_media", {}, source=TITLE_SOURCE_ID, backoff=self._backoff
        )
        media: list[AniListSeasonMedia] = []
        for entry in body.get("media", []):
            episodes = entry.get("episodes")
            count = int(episodes) if isinstance(episodes, int) and episodes > 0 else None
            start = str(entry["start_date"]) if entry.get("start_date") else None
            status = str(entry["status"]) if entry.get("status") else None
            # 일정을 다 못 받은 항목(쪽 넘김 실패)은 방영분을 모름으로 둔다 — 덜 받은 일정으로 회차를 세거나
            # 방영일을 대조하지 않는다. 회차 수·시작일은 그대로라 일정을 쓰지 않는 종전 경로는 영향이 없다.
            aired = (
                _aired_count(status, count, entry.get("next_airing_episode"), entry.get("aired"))
                if entry.get("schedule_complete", True)
                else None
            )
            media.append(
                AniListSeasonMedia(
                    season=int(entry["season"]),
                    media_id=int(entry["media_id"]),
                    episodes=count,
                    start_date=start,
                    status=status,
                    aired_episodes=aired,
                    aired_dates=_aired_dates(aired, start, entry.get("aired")),
                )
            )
        return media

    def fetch_characters(self) -> list[CharacterImage]:
        """캐릭터 소스 목록(canonical 단일 이미지 + 이름 2표기 + 정체 노출형 힌트). 에러는 예외 승격(ⓒ)."""
        body: Mapping[str, Any] = fetch(
            self._transport, "anilist_characters", {}, source=SOURCE_ID, backoff=self._backoff
        )
        characters: list[CharacterImage] = []
        for entry in body.get("characters", []):
            characters.append(
                CharacterImage(
                    entity_ref=str(entry["entity_ref"]),
                    image_url=str(entry["image_url"]),
                    first_seen_ordinal=entry.get("first_seen_ordinal"),
                    has_alt_spoiler=bool(entry.get("has_alt_spoiler", False)),
                    has_mask_realname_link=bool(entry.get("has_mask_realname_link", False)),
                    revision=str(entry.get("revision", "r0")),
                    name_full=str(entry.get("name_full") or ""),
                    # 원어 표기가 없는 항목은 **채우지 않는다** — 없는 표기를 라틴 표기로 대신 채우면
                    # 자막 대조가 자기 자신과 맞는 시늉만 하고, 잇지 못한 사실이 지워진다.
                    name_native=(str(entry["name_native"]) if entry.get("name_native") else None),
                    role=str(entry.get("role") or ""),
                    alt_names=tuple(str(s) for s in entry.get("alt_names") or ()),
                    alt_spoiler_names=tuple(str(s) for s in entry.get("alt_spoiler_names") or ()),
                    name_first=(str(entry["name_first"]) if entry.get("name_first") else None),
                    name_last=(str(entry["name_last"]) if entry.get("name_last") else None),
                )
            )
        return characters


def _aired_count(
    status: str | None, episodes: int | None, next_episode: Any, aired: Any
) -> int | None:
    """방영된 회차 수 — 상태마다 근거가 다르다. 근거가 없으면 None이다(추정으로 회차를 세우지 않는다).

    끝난 항목은 회차 수가 곧 방영분이다. 중단된 항목은 방영된 일정의 마지막 회차까지다(회차 수는 계획 수다).
    방영 중이면 다음 방영 회차 직전까지다 — 다음 회차 번호가 있으면 일정보다 그것을 믿는다. 방영 전이면 0이다.
    """
    schedule = [row[0] for row in aired or () if isinstance(row, (list, tuple)) and row]
    if status == STATUS_FINISHED:
        return episodes if episodes is not None else (max(schedule) if schedule else None)
    if status == STATUS_CANCELLED:
        # 중단된 항목의 회차 수는 계획 수라 방영되지 않은 회차가 섞인다 — 방영된 일정으로만 센다.
        return max(schedule) if schedule else None
    if status in (STATUS_RELEASING, STATUS_HIATUS):
        if isinstance(next_episode, int) and next_episode > 0:
            return next_episode - 1
        return max(schedule) if schedule else None
    if status == STATUS_NOT_YET_RELEASED:
        return 0
    return None


def _aired_dates(aired_count: int | None, start: str | None, aired: Any) -> tuple[str | None, ...]:
    """방영된 회차마다의 방영일(1화부터) — 일정에 없는 회차는 None, 1화만은 시작일로 메운다."""
    if not aired_count:
        return ()
    by_episode = {
        int(row[0]): str(row[1])
        for row in aired or ()
        if isinstance(row, (list, tuple)) and len(row) == 2 and isinstance(row[0], int) and row[1]
    }
    dates = [by_episode.get(episode) for episode in range(1, aired_count + 1)]
    if dates and dates[0] is None:
        dates[0] = start
    return tuple(dates)
