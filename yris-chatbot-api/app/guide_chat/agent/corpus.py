"""코퍼스 읽기 — 층 2 `yris_guide_gen`(읽기 전용, ARCH §5.4)과 자막 색인 `yris_chatbot.subtitle_embedding`.

두 DB는 조인하지 않는다 — 따로 읽어 코드에서 합친다(SPEC-FDH-12-chatbot-core §3.4). 조회는 PoC의 동기 SQL
그대로이고 도구가 스레드에서 부른다.

작품 하나의 읽기와 프로세스 캐시는 `Work`가 갖는다. 캐시(회차 원문 · 캐릭터 그래프 · grep 코퍼스 ·
금지 표면 …)는 전부 그 `Work` 안에 있어 작품끼리 섞이지 않고, `Work`는 60분 뒤 통째로 새로 만든다.
"""

from __future__ import annotations

import re
import threading
import time
from collections import OrderedDict
from collections.abc import Callable
from typing import Any

from psycopg_pool import ConnectionPool

CACHE_TTL_S = 3600  # 회차 축 캐시와 같은 값
_MEMO_MAX = 256  # 작품 하나가 쥐는 캐시 항목 수(기준 회차마다 스냅샷 · grep 코퍼스가 하나씩 생긴다)

# 활성 버전의 델타 사실만 읽는다 — 재추출은 새 버전 append + 포인터 전환이라, 포인터 밖 버전은 낡은 사실이다.
ACTIVE_DELTA = """
    delta_fact f
    join delta_version v using (delta_version_id)
    join delta_active_pointer p on p.anime_id = v.anime_id and p.episode_ordinal = v.episode_ordinal
        and p.block = v.block and p.active_version = v.version
"""


class Work:
    """작품 하나의 코퍼스 읽기와 캐시. 모든 SQL에 `anime_id`가 걸린다."""

    def __init__(self, anime_id: int, corpus_pool: ConnectionPool, index_pool: ConnectionPool) -> None:
        self.anime_id = anime_id
        self._corpus_pool = corpus_pool
        self._index_pool = index_pool
        self._memo: OrderedDict[Any, Any] = OrderedDict()
        self._lock = threading.Lock()

    # ── DB ──────────────────────────────────────────────────────

    def q(self, sql: str, params: tuple | list = ()) -> list[tuple]:
        """`yris_guide_gen` 조회."""
        with self._corpus_pool.connection() as conn:
            return conn.execute(sql, params).fetchall()

    def q_index(self, sql: str, params: tuple | list = ()) -> list[tuple]:
        """`yris_chatbot.subtitle_embedding` 조회."""
        with self._index_pool.connection() as conn:
            return conn.execute(sql, params).fetchall()

    # ── 캐시 ────────────────────────────────────────────────────

    def memo(self, key: Any, build: Callable[[], Any]) -> Any:
        """이 작품의 캐시. 동시에 두 번 만들어질 수 있다(같은 값이다) — 만드는 동안 잠그지 않는다."""
        with self._lock:
            if key in self._memo:
                self._memo.move_to_end(key)
                return self._memo[key]
        value = build()
        with self._lock:
            self._memo[key] = value
            self._memo.move_to_end(key)
            while len(self._memo) > _MEMO_MAX:
                self._memo.popitem(last=False)
        return value

    # ── 지시문 · 게이트가 쓰는 조회 ─────────────────────────────

    def titles(self) -> tuple[str | None, str | None, str | None, str | None]:
        """(ko, english, romaji, native) — 없는 것은 None."""

        def load() -> tuple:
            rows = self.q(
                "select title_ko, title_english, title_romaji, title_native from anime_meta"
                " where anime_id=%s",
                (self.anime_id,),
            )
            return rows[0] if rows else (None, None, None, None)

        return self.memo("titles", load)

    def title(self, lang: str = "ko") -> str:
        """표시 언어의 작품 제목 — 없으면 다른 언어 제목으로 물러난다."""
        ko, english, romaji, _ = self.titles()
        ordered = (english, romaji, ko) if lang == "en" else (ko, english, romaji)
        return next((t for t in ordered if t), f"anime {self.anime_id}")

    def axis(self) -> dict[int, tuple[int, int]]:
        """통산 번호 → (시즌, 회차). 시즌이 정해지지 않은 회차는 없다."""

        def load() -> dict[int, tuple[int, int]]:
            rows = self.q(
                "select episode_ordinal, season, in_season_no from episode_axis"
                " where anime_id=%s and season is not null and in_season_no is not null",
                (self.anime_id,),
            )
            return {ordinal: (season, no) for ordinal, season, no in rows}

        return self.memo("axis", load)

    def episodes(self) -> list[dict[str, Any]]:
        """델타가 있는 회차 목록(통산 번호순) — `{ordinal, season, no, title}`."""

        def load() -> list[dict[str, Any]]:
            rows = self.q(
                """
                select a.episode_ordinal, a.season, a.in_season_no,
                       coalesce(m.episode_title_ko, m.episode_title_en, '')
                from episode_axis a
                left join anime_meta_episode m using (anime_id, episode_ordinal)
                where a.anime_id = %s
                  and exists (select 1 from delta_version d
                              where d.anime_id = a.anime_id and d.episode_ordinal = a.episode_ordinal)
                order by a.episode_ordinal
                """,
                (self.anime_id,),
            )
            return [{"ordinal": o, "season": s, "no": n, "title": t} for o, s, n, t in rows]

        return self.memo("episodes", load)

    def glossary(self, boundary: int) -> list[dict[str, Any]]:
        """영어 표면 → 한국어 표기. `reveal_start ≤ N`인 것만 — 노출 정책 행이 없는 용어 행은 항상 보인다.

        노출 정책 행이 없는 인물 행은 `unlisted_reveal`이 정책표에서 찾은 회차를 쓰고, 못 찾으면 넣지 않는다.
        """

        def load() -> list[dict[str, Any]]:
            rows = self.q(
                """
                select g.entity_id, g.surface_en, g.display_ko, g.is_person, p.reveal_start,
                       p.name_key is null
                from glossary_entry g
                left join name_exposure_policy p on p.anime_id = g.anime_id and p.name_key = g.entity_id
                where g.anime_id = %s and g.withdrawn_at is null and g.display_ko is not null
                  and (p.reveal_start is null or p.reveal_start <= %s)
                order by g.is_person desc, g.exposure_count desc
                """,
                (self.anime_id, boundary),
            )
            unlisted = self.unlisted_reveal()
            out = []
            for eid, en, ko, person, policy_reveal, missing in rows:
                reveal = unlisted.get(eid) if person and missing else policy_reveal
                if person and missing and (reveal is None or reveal > boundary):
                    continue
                out.append({"en": en, "ko": ko, "person": person, "reveal": reveal})
            return out

        return self.memo(("glossary", boundary), load)

    def unlisted_reveal(self) -> dict[str, int | None]:
        """노출 정책 행이 없는 인물 용어집 행 → 정책표의 같은 이름에서 찾은 공개 회차(못 찾으면 None).

        용어집과 정책표는 같은 인물을 다른 키 · 표기로 둔다 — `hange-zoe` ↔ `hange-zo`, 「한지 조에 분대장」 ↔
        「한지 조에」, 「Rod Reiss」 ↔ 자막 행 「ロッド・レイス」. 영어 표면이나 한국어 표기가 같거나,
        영어 어순만 다르거나, 출연진 원어 이름이 같으면 같은 이름으로 보고 가장 이른 회차를 쓴다.
        같은 이름이 없을 때만 한국어가 직함을 붙이거나 줄인 꼴(「한지 조에 분대장」 · 「미타비」)을 본다.
        """

        def key(s: str) -> str:
            return re.sub(r"[\s・･]", "", s.lower())

        def load() -> dict[str, int | None]:
            rows = self.q(
                """
                select g.entity_id, g.surface_en, g.display_ko
                from glossary_entry g
                left join name_exposure_policy p on p.anime_id = g.anime_id and p.name_key = g.entity_id
                where g.anime_id = %s and g.withdrawn_at is null and g.is_person and p.name_key is null
                """,
                (self.anime_id,),
            )
            if not rows:
                return {}
            policy = [
                (s.strip().lower(), ep)
                for s, ep in self.q(
                    "select s, p.reveal_start from name_exposure_policy p, unnest(p.surfaces) s"
                    " where p.anime_id = %s and p.masks_surfaces and p.reveal_start is not null",
                    (self.anime_id,),
                )
            ]
            cast = self.q(
                "select name_full, name_native, alt_names from character_cast where anime_id = %s",
                (self.anime_id,),
            )
            out: dict[str, int | None] = {}
            for eid, surface_en, display_ko in rows:
                en, ko = (surface_en or "").strip().lower(), (display_ko or "").strip().lower()
                natives = {
                    key(native)
                    for full, native, alts in cast
                    if native and en in {(full or "").lower(), *(a.lower() for a in alts or [])}
                }
                same = [
                    ep
                    for s, ep in policy
                    if s in (en, ko) or sorted(s.split()) == sorted(en.split()) or key(s) in natives
                ]
                # 직함 · 줄인 이름은 같은 이름이 없을 때만 — 「유미르 프리츠」가 다른 「유미르」에 붙지 않게
                near = [ep for s, ep in policy if ko and (ko.startswith(s + " ") or s.startswith(ko + " "))]
                out[eid] = min(same or near) if same or near else None
            return out

        return self.memo("unlisted-reveal", load)

    def exposure_policy(self) -> dict[str, int]:
        """이름 노출 정책표가 가리는 표면 → 공개 회차(작은 쪽). 한국어 표기는 용어집 짝에서 붙인다.

        가리지 않는 지칭(`masks_surfaces = false`)과 공개 회차가 없는 행(전 회차 가림)은 넣지 않는다.
        """

        def load() -> dict[str, int]:
            rows = self.q(
                """
                select s, p.reveal_start
                from name_exposure_policy p, unnest(p.surfaces) s
                where p.anime_id = %s and p.masks_surfaces and p.reveal_start is not null
                union all
                select g.display_ko, p.reveal_start
                from name_exposure_policy p
                join glossary_entry g on g.anime_id = p.anime_id and g.withdrawn_at is null
                  and coalesce(g.display_ko, '') <> ''
                  and (g.entity_id = p.name_key or lower(g.surface_en) = any (
                      select lower(x) from unnest(p.surfaces) x))
                where p.anime_id = %s and p.masks_surfaces and p.reveal_start is not null
                """,
                (self.anime_id, self.anime_id),
            )
            out: dict[str, int] = {}
            for surface, ep in rows:
                key = surface.strip().lower()  # 게이트 · 인물 그래프의 표면 키와 같은 정규화
                out[key] = min(ep, out.get(key, ep))
            return out

        return self.memo("exposure-policy", load)

    def source_lines(self, n: int) -> list[str]:
        """그 회차의 위키 원문 줄(살균된 줄거리) — 줄 번호는 1부터다."""

        def load() -> list[str]:
            rows = self.q(
                "select sanitized_text from source_chunk where anime_id=%s and episode_ordinal=%s",
                (self.anime_id, n),
            )
            return rows[0][0].split("\n") if rows else []

        return self.memo(("lines", n), load)


class Corpus:
    """작품 id → `Work`. 60분이 지난 `Work`는 버리고 새로 만든다(캐시가 통째로 비워진다)."""

    def __init__(
        self,
        corpus_pool: ConnectionPool,
        index_pool: ConnectionPool,
        *,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self._corpus_pool = corpus_pool
        self._index_pool = index_pool
        self._clock = clock
        self._works: dict[int, tuple[float, Work]] = {}
        self._lock = threading.Lock()

    def work(self, anime_id: int) -> Work:
        now = self._clock()
        with self._lock:
            entry = self._works.get(anime_id)
            if entry is None or now - entry[0] >= CACHE_TTL_S:
                entry = (now, Work(anime_id, self._corpus_pool, self._index_pool))
                self._works[anime_id] = entry
            return entry[1]
