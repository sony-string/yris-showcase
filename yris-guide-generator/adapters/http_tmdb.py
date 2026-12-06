"""TMDB 실 트랜스포트 — 쇼 메타(KO 작품명)·전 시즌 회차 목록의 논리 질의 구현.

**인증은 v4 Read Access Token**이다(프로브 실증 2026-07-29): 키 값이 v3 API key가 아니라 v4 토큰이라
`api_key=` 쿼리가 아니라 `Authorization: Bearer`로 보낸다(변수명은 `TMDB_API_KEY` 유지 — 값의 성격이
바뀐 것이지 설정 축이 바뀐 것이 아니다).

KO/EN 회차 제목은 **언어별 요청 2회**로 모은다. TMDB는 요청당 한 언어만 돌려주고, 미번역 항목은 원
언어 값으로 채워 보내므로 "KO 미확보"를 응답만으로는 구별할 수 없다 — EN 응답과 대조해 같은 값이면
KO 미확보로 본다. 이 판정이 어드민 수기 교정 큐의 유일한 근거다.

KO 회차 제목이 자리 채움(「에피소드 N」 — N은 그 회차 번호)인 것도 KO 미확보다. 한국어 번역이 없는 회차에
TMDB가 붙이는 꼴이라(실측 17작품 1,094회차 중 99건, 전부 공백 하나에 회차 번호와 같은 숫자) 그대로 실으면
사용자 화면에 「에피소드 12」가 제목으로 나간다. 「에피소드 #05 '부호촌'」처럼 그 말로 시작하는 진짜 제목이
있어 꼴 전체가 정확히 맞을 때만 거른다.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from adapters.base import ApiResponse
from adapters.text import strip_invisible

if TYPE_CHECKING:
    from collections.abc import Mapping

    from adapters.http import HttpSession

SOURCE_ID = "tmdb"
BASE_URL = "https://api.themoviedb.org/3"

LANG_KO = "ko-KR"
LANG_EN = "en-US"

# 한국어 미번역 회차의 자리 채움 제목 — 꼴 전체가 맞고 숫자가 그 회차 번호일 때만 자리 채움이다.
_KO_PLACEHOLDER = re.compile(r"에피소드 (\d+)")


@dataclass
class TmdbTransport:
    """`adapters.base.Transport` 구현 — TMDB TV 시리즈 1건(`series_id`)에 붙는다."""

    session: HttpSession
    series_id: int
    access_token: str
    _show: dict[str, Any] | None = field(default=None, repr=False)

    def request(self, kind: str, params: Mapping[str, Any]) -> ApiResponse:
        if kind == "tmdb_show":
            return self._show_meta(params)
        if kind == "tmdb_episodes":
            return self._episodes()
        return ApiResponse(status=501, body={"error": {"reason": "unsupported_kind"}})

    def _headers(self) -> dict[str, str]:
        return {"Authorization": f"Bearer {self.access_token}", "accept": "application/json"}

    def _get(self, path: str, language: str) -> ApiResponse:
        return self.session.get(
            f"{BASE_URL}{path}", params={"language": language}, headers=self._headers()
        )

    def _show_meta(self, params: Mapping[str, Any]) -> ApiResponse:
        """KO 작품명 — 미번역이면 `title_ko=None`(비차단 미확보)."""
        language = str(params.get("language", LANG_KO))
        ko = self._get(f"/tv/{self.series_id}", language)
        if ko.status != 200:
            return ko
        en = self._get(f"/tv/{self.series_id}", LANG_EN)
        ko_name = strip_invisible(str(ko.body.get("name") or "")).strip()
        en_name = strip_invisible(str(en.body.get("name") or "")).strip() if en.status == 200 else ""
        return ApiResponse(
            status=200,
            body={
                # KO 요청에 EN 값이 되돌아온 것 = KO 미확보다(TMDB는 미번역 시 원 언어로 채운다).
                "title_ko": ko_name if ko_name and ko_name != en_name else None,
                "revision": str(ko.body.get("last_air_date") or self.series_id),
            },
        )

    def _episodes(self) -> ApiResponse:
        """전 시즌 회차 — 시즌 목록은 쇼 메타에서 얻고 시즌별로 KO·EN 2회 조회한다."""
        show = self._load_show()
        if show is None:
            return ApiResponse(status=502, body={"error": {"reason": "show_meta_unavailable"}})
        episodes: list[dict[str, Any]] = []
        for season in show.get("seasons") or []:
            number = season.get("season_number")
            if number is None:
                continue
            ko = self._get(f"/tv/{self.series_id}/season/{number}", LANG_KO)
            if ko.status != 200:
                return ko  # 시즌 1건 실패도 승격 — 부분 축을 성공으로 넘기지 않는다(ⓒ).
            en = self._get(f"/tv/{self.series_id}/season/{number}", LANG_EN)
            en_episodes = (en.body.get("episodes") or []) if en.status == 200 else []
            # 제목의 보이지 않는 서식 문자는 입구에서 뗀다 — 위키 회차 제목 대조·표시가 같은 값을 본다.
            en_by_number = {
                e.get("episode_number"): strip_invisible(str(e.get("name") or "")) for e in en_episodes
            }
            for entry in ko.body.get("episodes") or []:
                ko_name = strip_invisible(str(entry.get("name") or "")).strip()
                en_name = en_by_number.get(entry.get("episode_number"), "").strip()
                episodes.append(
                    {
                        "title_ko": _translated_ko(ko_name, en_name, entry.get("episode_number")),
                        "title_en": en_name or None,
                        "air_date": entry.get("air_date") or None,
                        "season": entry.get("season_number"),
                        "number": entry.get("episode_number"),
                        "revision": str(entry.get("id") or "r0"),
                    }
                )
        return ApiResponse(status=200, body={"episodes": episodes})

    def _load_show(self) -> dict[str, Any] | None:
        if self._show is None:
            response = self._get(f"/tv/{self.series_id}", LANG_EN)
            if response.status != 200:
                return None
            self._show = dict(response.body)
        return self._show


def _translated_ko(ko_name: str, en_name: str, number: Any) -> str | None:
    """KO 회차 제목 — 비었거나 EN과 같거나(원 언어로 채움) 자리 채움(「에피소드 N」)이면 미확보(None)."""
    if not ko_name or ko_name == en_name:
        return None
    placeholder = _KO_PLACEHOLDER.fullmatch(ko_name)
    if placeholder is not None and isinstance(number, int) and int(placeholder.group(1)) == number:
        return None
    return ko_name
