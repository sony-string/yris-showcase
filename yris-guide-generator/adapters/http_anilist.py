"""AniList 실 트랜스포트 — 작품 타이틀 3종·캐릭터 이미지·시즌별 회차 수의 논리 질의 구현(GraphQL).

키가 필요 없는 공개 API지만 **레이트리밋이 엄격하다**(분당 90회) — 세션의 최소 호출 간격으로 지킨다
(호출측 규율이 아니라 구조로). GraphQL은 POST지만 **읽기 전용 질의**라 429/503 재시도를 opt-in한다.

`has_mask_realname_link`(가면↔본명 링크)는 AniList 응답에 대응 필드가 없다 — **False 고정**이다.
판별의 다른 축(`alternativeSpoiler` 보유)은 그대로 살아 있고, 없는 신호를 추정으로 채우면
"의심 아님"을 지어내는 방향(누출 방향)이라 채우지 않는다.
"""

from __future__ import annotations

import time
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
from typing import TYPE_CHECKING, Any

from adapters.base import ApiResponse
from adapters.text import strip_invisible

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping

    from adapters.http import HttpSession

SOURCE_ID = "anilist"
GRAPHQL_URL = "https://graphql.anilist.co"

# 최소 간격 = 실제 한도의 역수. **응답 헤더 실측이 분당 30회**다(`x-ratelimit-limit: 30`) —
# 종전 값은 공식 문서의 90회를 그대로 믿어 0.67초였고, 실제 한도의 세 배로 쏘고 있었다.
# 캐릭터 순회가 10페이지에 묶여 있던 동안엔 작품당 호출이 열 번 남짓이라 한도에 안 닿아
# 이 어긋남이 드러나지 않았는데, 순회를 늘리자 곧바로 429가 나고 재시도가 소진돼 수집이
# 통째로 죽었다(실측 10차: 호출 0건·`plan:SourceUnavailable`).
MIN_INTERVAL_SECONDS = 60.0 / 30.0

# 일본 표준시 — 방영 일정(epoch 초)을 방영 날짜로 자르는 기준.
_JST = timezone(timedelta(hours=9))

_TITLES_QUERY = """
query ($id: Int) {
  Media(id: $id, type: ANIME) {
    id
    title { native romaji english }
  }
}
"""

_CHARACTERS_QUERY = """
query ($id: Int, $page: Int) {
  Media(id: $id, type: ANIME) {
    characters(page: $page, perPage: 50, sort: [ROLE, RELEVANCE]) {
      pageInfo { hasNextPage }
      edges {
        role
        node {
          id
          name { first last full native alternative alternativeSpoiler }
          image { large }
        }
      }
    }
  }
}
"""

# 시즌 채움 재료 — 등록된 항목 전부를 한 번에 묻는다(id_in). 항목 수가 한 페이지(50)를 넘는
# 작품은 없다(실측 최대 진격의 거인 8항목). 방영 상태·회차 일정은 방영 중인 신작의 회차 축 재료다. 일정에는
# 방영 예정 회차도 함께 온다(`notYetAired: false`로도 걸러지지 않는다 — 실측) — 방영된 회차는 전송이 현재
# 시각으로 자른다. 일정은 한 번에 한 쪽(실측 25노드)만 오므로 다음 쪽이 있으면 넘겨 받는다
# (`_SCHEDULE_PAGE_QUERY`). 긴 작품은 AniList에 앞 회차 일정이 아예 없다(실측 원피스 — 1123화부터) — 그 회차
# 방영일은 모름으로 남는다.
_SEASON_MEDIA_QUERY = """
query ($ids: [Int]) {
  Page(perPage: 50) {
    media(id_in: $ids, type: ANIME) {
      id
      episodes
      status
      startDate { year month day }
      nextAiringEpisode { episode }
      airingSchedule(perPage: 50) { pageInfo { hasNextPage } nodes { episode airingAt } }
    }
  }
}
"""

_SCHEDULE_PAGE_QUERY = """
query ($id: Int, $page: Int) {
  Media(id: $id, type: ANIME) {
    airingSchedule(page: $page, perPage: 50) { pageInfo { hasNextPage } nodes { episode airingAt } }
  }
}
"""

# 일정 쪽 넘김 상한(폭주 가드) — AniList가 한 항목에 싣는 일정은 최대 500노드(실측)라 그 안이다.
_SCHEDULE_PAGE_CAP = 40

# 비중 분류 서열 — 시즌 병합에서 **최고 등급을 남기는** 근거 순서. 미지의 값(어휘 추가·결측)은
# 최하위로 두되 명시 값에 항상 진다 — 분류를 지어내지 않는다(출연 목록 게이트는 BACKGROUND만
# 제외하므로, 미지 값이 인물을 잘라내는 방향으로 작동하지 않는다).
_ROLE_RANK = {"MAIN": 3, "SUPPORTING": 2, "BACKGROUND": 1}

# 캐릭터 페이지 순회 상한 — 무한 순회 방지. 셈의 기준은 **이름 수집**이다: 이 응답이 나르는 것은
# 이미지만이 아니라 이름 노출 정책이 로스터를 잇는 두 표기이고, 장편은 등장인물이 수백이라 종전
# 상한(10페이지 = 500명)이 그 축을 잘랐다(실측: 수집 158명 대 로스터 308행). 페이지당 50이므로
# 40페이지 = 2000명이며, 그 위는 데이터 이상으로 본다.
MAX_CHARACTER_PAGES = 40


@dataclass
class AniListTransport:
    """`adapters.base.Transport` 구현 — 한 작품의 AniList 항목들(시즌 오름차순)에 붙는다.

    시즌제 작품은 시즌마다 AniList 항목이 따로 있다. 항목 하나만 보면 캐릭터 목록이 그 시즌에 나온
    인물로 좁아져, 뒤 시즌에서 처음 등장하는 인물은 이미지가 영영 없다. 그래서 목록을 받는다.

    **작품 타이틀은 첫 항목(가장 낮은 시즌)에서만 읽는다** — 뒤 시즌 항목의 english/romaji는
    「... Season 2」처럼 시즌이 붙은 이름이라 작품명 자리에 그대로 쓸 수 없다.
    """

    session: HttpSession
    media_ids: tuple[int, ...]
    anime_id: int  # 엔티티 참조 네임스페이스(작품 스코프 slug 힌트)
    # 등록 설정의 (시즌, 미디어 id) — 시즌 채움 질의만 쓴다. 시즌은 AniList에 없는 등록 축이라 id만
    # 쥐어서는 「어느 항목이 몇 기인가」를 알 수 없다. 비어 있으면 그 질의를 지원하지 않는다고
    # 답한다(빈 목록으로 답하면 「등록 시즌 0개」로 읽혀 채움 규칙이 조용히 건너뛴다).
    season_media_ids: tuple[tuple[int, int], ...] = ()
    # 현재 시각(epoch 초) — 방영 일정에서 이미 방영된 회차만 남기는 기준. 시험은 고정 시각을 넣는다.
    now: Callable[[], float] = field(default=time.time, repr=False)

    def __post_init__(self) -> None:
        if not self.media_ids:
            # 빈 목록으로 조립하면 타이틀 수집도 캐릭터 수집도 조용히 0건이 된다.
            msg = "AniList 미디어 id 목록이 비었다 — 작품 등록 설정에서 유입되어야 한다"
            raise ValueError(msg)

    def request(self, kind: str, params: Mapping[str, Any]) -> ApiResponse:
        if kind == "anilist_titles":
            return self._titles()
        if kind == "anilist_characters":
            return self._characters()
        if kind == "anilist_season_media" and self.season_media_ids:
            return self._season_media()
        return ApiResponse(status=501, body={"error": {"reason": "unsupported_kind"}})

    def _query(self, query: str, variables: Mapping[str, Any]) -> ApiResponse:
        response = self.session.post(
            GRAPHQL_URL,
            json_body={"query": query, "variables": dict(variables)},
            headers={"accept": "application/json"},
            retryable=True,  # 읽기 전용 질의 — 재전송에 부작용이 없다.
        )
        if response.status != 200:
            return response
        if response.body.get("errors"):
            # GraphQL은 오류도 200으로 돌려준다 — 빈 데이터를 성공으로 넘기지 않게 승격시킨다(ⓒ).
            return ApiResponse(status=502, body={"error": {"reason": "graphql_error"}})
        return response

    def _titles(self) -> ApiResponse:
        primary = self.media_ids[0]
        response = self._query(_TITLES_QUERY, {"id": primary})
        if response.status != 200:
            return response
        media = (response.body.get("data") or {}).get("Media") or {}
        title = media.get("title") or {}
        return ApiResponse(
            status=200,
            body={
                "title": {
                    "native": title.get("native"),
                    "romaji": title.get("romaji"),
                    "english": title.get("english"),
                },
                "revision": str(media.get("id") or primary),
            },
        )

    def _season_media(self) -> ApiResponse:
        """등록 (시즌, 항목)마다 회차 수·방영 시작일 — 등록 순서 그대로, 응답에 없는 항목은 결손으로."""
        ids = sorted({media_id for _season, media_id in self.season_media_ids})
        response = self._query(_SEASON_MEDIA_QUERY, {"ids": ids})
        if response.status != 200:
            return response
        page = (response.body.get("data") or {}).get("Page") or {}
        by_id = {int(m["id"]): m for m in page.get("media") or [] if m.get("id") is not None}
        now = self.now()
        # 일정 쪽 넘김이 실패한 항목 — 회차 수·시작일·상태는 첫 질의 그대로 살리고 일정만 「다 못 받음」으로
        # 표시한다. 일정은 방영 중 경로만 쓰는 재료라, 그 실패가 일정을 쓰지 않는 종전 경로(작품 선택·시즌
        # 채움)까지 실패시키면 안 된다. 다 못 받은 일정을 방영분으로 읽지 않는 것은 어댑터가 맡는다.
        incomplete = {
            media_id
            for media_id, media in by_id.items()
            if not self._complete_schedule(media_id, media, now)
        }
        return ApiResponse(
            status=200,
            body={
                "media": [
                    {
                        "season": season,
                        "media_id": media_id,
                        "episodes": (by_id.get(media_id) or {}).get("episodes"),
                        "start_date": _iso_date((by_id.get(media_id) or {}).get("startDate")),
                        "status": (by_id.get(media_id) or {}).get("status"),
                        "next_airing_episode": (
                            ((by_id.get(media_id) or {}).get("nextAiringEpisode") or {}).get("episode")
                        ),
                        "aired": _aired_schedule(by_id.get(media_id) or {}, aired_by=now),
                        "schedule_complete": media_id not in incomplete,
                    }
                    for season, media_id in self.season_media_ids
                ]
            },
        )

    def _complete_schedule(self, media_id: int, media: dict[str, Any], now: float) -> bool:
        """첫 쪽 뒤의 일정을 넘겨 받아 `media`의 일정 노드에 잇는다 — 다 받았으면 참.

        일정은 시각 순이라, 받은 쪽의 마지막 노드가 방영 전이면 더 받지 않는다(뒤 쪽은 더 늦다). 한 쪽이라도
        실패하면 거기서 멈추고 거짓을 돌려준다(받은 데까지만 노드에 남는다 — 호출측이 「다 못 받음」으로
        싣는다).
        """
        schedule = media.get("airingSchedule") or {}
        nodes = list(schedule.get("nodes") or [])
        has_next = bool((schedule.get("pageInfo") or {}).get("hasNextPage"))
        page = 1
        while has_next and page < _SCHEDULE_PAGE_CAP and not _all_after(nodes, now):
            page += 1
            response = self._query(_SCHEDULE_PAGE_QUERY, {"id": media_id, "page": page})
            if response.status != 200:
                media["airingSchedule"] = {"nodes": nodes}
                return False
            more = (((response.body.get("data") or {}).get("Media") or {}).get("airingSchedule")) or {}
            nodes.extend(more.get("nodes") or [])
            has_next = bool((more.get("pageInfo") or {}).get("hasNextPage"))
        media["airingSchedule"] = {"nodes": nodes}
        return True

    def _characters(self) -> ApiResponse:
        """전 시즌 항목의 캐릭터를 합친다 — 같은 인물이 여러 시즌에 나오므로 참조로 접는다.

        중복은 **먼저 만난 시즌 것**을 남긴다(같은 인물의 이미지가 시즌마다 갈리지 않게). 다만
        스포일러 이름 신호는 시즌 하나에만 달려 있어도 참으로 접는다 — 신호를 잃는 방향이 노출
        방향이라, 합치는 과정에서 의심을 지우지 않는다.

        원어 표기와 이름·성 조각은 **결측일 때만 뒤 시즌 값으로 채운다**(덮어쓰지 않는다). 이름은
        시즌 속성이 아니라 인물 속성이라, 먼저 만난 항목이 그 칸을 비워 뒀다는 사정으로 표기 연결 축을
        버릴 이유가 없다.

        **비중(role)은 시즌 간 최고 등급을 남긴다** — 시즌 항목마다 분류가 따로 온다(실측:
        라이너 S1 SUPPORTING → S2 MAIN, 닉 S1 SUPPORTING → S2 BACKGROUND). 첫 시즌 값으로 굳히면
        뒤 시즌에서 주역이 된 인물이 단역 분류로 남아 출연 목록 게이트에서 잘린다. 별칭 두 배열은
        합집합(등장 순서 유지) — 시즌마다 다른 별칭이 달릴 수 있고, 잃는 방향이 대조 실패 방향이다.
        """
        characters: dict[str, dict[str, Any]] = {}
        for media_id in self.media_ids:
            page = 1
            while page <= MAX_CHARACTER_PAGES:
                response = self._query(_CHARACTERS_QUERY, {"id": media_id, "page": page})
                if response.status != 200:
                    return response
                block = ((response.body.get("data") or {}).get("Media") or {}).get("characters") or {}
                for edge in block.get("edges") or []:
                    entry = self._character_entry(edge)
                    if entry is None:
                        continue
                    seen = characters.get(entry["entity_ref"])
                    if seen is None:
                        characters[entry["entity_ref"]] = entry
                        continue
                    if entry["has_alt_spoiler"]:
                        seen["has_alt_spoiler"] = True
                    for key in ("alt_names", "alt_spoiler_names"):
                        for surface in entry[key]:
                            if surface not in seen[key]:
                                seen[key].append(surface)
                    for key in ("name_native", "name_first", "name_last"):
                        if not seen.get(key) and entry.get(key):
                            seen[key] = entry[key]
                    if _ROLE_RANK.get(entry["role"], 0) > _ROLE_RANK.get(seen["role"], 0):
                        seen["role"] = entry["role"]
                if not (block.get("pageInfo") or {}).get("hasNextPage"):
                    break
                page += 1
        return ApiResponse(status=200, body={"characters": list(characters.values())})

    def _character_entry(self, edge: Mapping[str, Any]) -> dict[str, Any] | None:
        node = edge.get("node") or {}
        name = node.get("name") or {}
        # 이름 값의 보이지 않는 서식 문자는 입구에서 뗀다 — 엔티티 참조 slug와 이름 대조가 같은 문자열을 본다.
        full = strip_invisible(str(name.get("full") or "")).strip()
        if not full:
            return None  # 이름이 없으면 이 응답에서 쓸 것이 없다.
        # **이미지 유무로 인물을 버리지 않는다.** 이 응답은 이미지 자산과 **이름 2표기**를 함께
        # 나르는데, 종전엔 이미지가 없으면 인물째 버려 이름 축이 이미지 축에 종속돼 있었다.
        # 이미지가 없는 쪽은 대개 조연이고, 이름 노출 정책이 못 잇는 인물이 정확히 그 조연들이다
        # (실측: 수집 158명 대 로스터 308행, 노출 미확정 306행). 이미지 수집이 꺼진 실행에서도
        # 이름은 수집되므로, 쓰지도 않을 이미지의 유무가 이름 커버리지를 깎고 있었다.
        image = (node.get("image") or {}).get("large")
        native = strip_invisible(str(name.get("native") or "")).strip()
        alt_names = _clean_names(name.get("alternative"))
        alt_spoiler_names = _clean_names(name.get("alternativeSpoiler"))
        return {
            "entity_ref": f"{self.anime_id}:character:{_slug(full)}",
            "image_url": str(image) if image else "",
            # 같은 인물의 두 표기 — 로스터 병기(로마자)와 자막 표면(가나)을 잇는 축. 원어 표기가
            # 없는 인물은 None으로 남긴다(빈 문자열도 채우지 않는다 — 없는 표기는 없는 것이다).
            "name_full": full,
            "name_native": native or None,
            # 이름·성 조각(라틴) — 자막 줄거리 이름표가 「불린 조각」을 영문 낱말에 잇는 재료다. 비어 있으면
            # None(외자 이름·통칭만 있는 인물 — `name_full`을 갈라 채우면 한 덩어리 별칭이 둘로 갈린다).
            "name_first": strip_invisible(str(name.get("first") or "")).strip() or None,
            "name_last": strip_invisible(str(name.get("last") or "")).strip() or None,
            # 첫 등장 회차는 AniList에 없다 — 추정하지 않는다(reveal 스탬프는 자산 파이프라인이
            # 다른 축으로 채우고, 여기서 지어내면 게이팅 근거가 허구가 된다).
            "first_seen_ordinal": None,
            # 비중 분류(MAIN/SUPPORTING/BACKGROUND) — 간선(edge) 속성이라 node가 아닌 edge에서
            # 읽는다. 결측은 빈 문자열(분류를 지어내지 않는다 — 게이트는 BACKGROUND만 제외).
            "role": str(edge.get("role") or "").strip().upper(),
            # 별칭 두 배열은 **원문 그대로** 나른다(괄호 병기 분리는 대조 사전 몫 — 파싱 규칙이
            # 저장과 대조 두 곳에 갈리면 어긋난 쪽이 조용히 매칭을 놓친다).
            "alt_names": alt_names,
            "alt_spoiler_names": alt_spoiler_names,
            "has_alt_spoiler": bool(alt_spoiler_names),
            # 가면↔본명 링크에 대응하는 응답 필드가 없다 — 없는 신호를 채우지 않는다(위 문면).
            "has_mask_realname_link": False,
            "revision": str(node.get("id") or "r0"),
        }


def _aired_schedule(media: Mapping[str, Any], *, aired_by: float) -> list[list[Any]]:
    """회차 일정 중 `aired_by`(epoch 초)까지 방영된 회차 → [[회차, 방영일(일본 시각 날짜)], …] 회차 오름차순.

    AniList 일정에는 방영 예정 회차가 섞여 온다 — 방영 시각이 아직 오지 않은 노드는 버린다(방영 회차 수를
    일정으로 세는 갈래가 예정 회차까지 세지 않게). 형태가 어긋난 노드도 버린다. 일본 시각으로 자르는 이유:
    위키·TMDB 방영일이 일본 방영 날짜라, 협정시로 자르면 심야 방영분이 하루 앞 날짜가 되어 방영일 대조가
    하루씩 어긋난다.
    """
    nodes = ((media.get("airingSchedule") or {}).get("nodes")) or []
    aired: dict[int, str] = {}
    for node in nodes:
        episode, airing_at = (node or {}).get("episode"), (node or {}).get("airingAt")
        if isinstance(episode, int) and episode > 0 and isinstance(airing_at, int) and airing_at <= aired_by:
            aired[episode] = datetime.fromtimestamp(airing_at, _JST).date().isoformat()
    return [[episode, aired[episode]] for episode in sorted(aired)]


def _all_after(nodes: list[Any], now: float) -> bool:
    """받은 일정의 마지막 노드가 아직 방영 전인가(뒤 쪽은 더 늦으니 더 받을 필요가 없다)."""
    times = [
        node.get("airingAt")
        for node in nodes
        if isinstance(node, dict) and isinstance(node.get("airingAt"), int)
    ]
    return bool(times) and max(times) > now


def _iso_date(raw: Any) -> str | None:
    """AniList `{year, month, day}` → ISO 일자. 하나라도 비면 None(일자를 지어내지 않는다)."""
    if not isinstance(raw, dict):
        return None
    year, month, day = raw.get("year"), raw.get("month"), raw.get("day")
    if not (isinstance(year, int) and isinstance(month, int) and isinstance(day, int)):
        return None
    return f"{year:04d}-{month:02d}-{day:02d}"


def _slug(name: str) -> str:
    """엔티티 참조 slug — 소문자·공백/구두점 하이픈(결정적)."""
    lowered = "".join(ch.lower() if ch.isalnum() else "-" for ch in name)
    return "-".join(part for part in lowered.split("-") if part)


def _clean_names(raw: Any) -> list[str]:
    """별칭 배열 정리 — 공백 trim·빈 항목 제거·순서 유지(원문 보존, 중복만 접는다)."""
    if not isinstance(raw, list):
        return []
    cleaned: list[str] = []
    for item in raw:
        text = strip_invisible(str(item or "")).strip()
        if text and text not in cleaned:
            cleaned.append(text)
    return cleaned
