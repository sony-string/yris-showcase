"""payload 프로젝션 — 완성 뷰 → FE view 계약(`contracts/fe-view/`)으로 결정적 프로젝션·검증.

delta payload 어휘가 곧 뷰 계약 어휘이므로(추출이 계약 유도 스키마로 강제된다) **봉투→블록 변환은
항등**이다: 병합·축 스탬프·resolve·링크 주입·strip만 하고 필드를 옮겨 담는 매핑표는 없다. 코드가
채우는 자리는 세 종류뿐이다 — 축 스탬프(회차 좌표는 코드 스탬프)·resolve 산출(게이팅 회귀 금지)·결정적
산출(링크 URL·집계·필수
컨테이너).

delta→view(strip): 완성 뷰에서 **reasoning·provenance·coverage·내부 슬러그 부재**(진단 필드는
view에 넣지 않음 — 게시 스키마 필드만). `additionalProperties:false` 스키마로 결정적 검증 —
**불통과 = 격리**(조용한 성공 금지). **400KB**(compaction 생산 시점 보장) · **4튜플 정규화**.
`episodeAbsolute` =
물질화 시점 회차 축 매핑으로 payload에 직접 스탬프(FE·서빙은 환산 없이 읽기만).

character-graph의 `image`(S3 URL)는 **resolve의 reveal ≤ N 게이팅 통과분만**(미확보·N<reveal =
필드 부재 fail-safe). `imageMode` = 이미지 하나라도 있으면 image, 아니면 부재(텍스트 모드).
관계 종류·관계선 범례도 여기서 나온다 — 간선 태그 집합에서 도출하는 결정적 산출이다.

스키마 개정 2종의 프로젝션: ① ability-table = **(사용자·능력·설명) 3열 고정** — 사용자는 엔티티
resolve 표시명, 설명은 근거-우선 **빈칸 허용(행 유지)**. ② music-releases = `youtubeLink`·
`spotifyLink` **상시 채움**(승인 URL 우선·부재 시 fallback 검색 URL — `links` 모듈).
"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass
from functools import cache
from typing import TYPE_CHECKING, Any

from pipeline.materialize.links import resolve_song_urls
from pipeline.materialize.models import (
    BLOCK_ABILITY_TABLE,
    BLOCK_BATTLE_RECORD,
    BLOCK_CHARACTER_GRAPH,
    BLOCK_CLUE_BOARD,
    BLOCK_DEDUCTION_BOARD,
    BLOCK_EPISODE_SUMMARY,
    BLOCK_MUSIC_RELEASES,
    BLOCK_SEASON_SUMMARY,
    BLOCK_TIMELINE,
    BLOCK_WORLD_MEMO,
    CLOSED_AT_SLOT,
    LANG_KO,
)
from pipeline.materialize.schema_registry import fe_view_schema, validate_view
from pipeline.process.models import SummaryKind, season_unit_id

if TYPE_CHECKING:
    from collections.abc import Sequence

    from pipeline.materialize.links import SongLinkIndex
    from pipeline.materialize.models import SummaryRow
    from pipeline.materialize.resolve import Resolver

# 게시 payload 400KB 한도. DynamoDB 아이템 상한.
MAX_PAYLOAD_BYTES = 400 * 1024

# episodeAbsolute 필수 5종(FE view README — 카드·항목마다 회차 앵커).
AXIS_STAMP_BLOCKS = frozenset(
    {
        BLOCK_CHARACTER_GRAPH,
        BLOCK_CLUE_BOARD,
        BLOCK_TIMELINE,
        BLOCK_MUSIC_RELEASES,
        BLOCK_WORLD_MEMO,
    }
)

# 게시 대상 밖 진단·내부 필드 denylist(스키마 additionalProperties:false가 최종 권위지만, 프로젝션이 생산 시점
# 분리를 강제 — 이 키들은 view에 실리기 전에 제거). reasoning·provenance·coverage·내부 슬러그류.
_DIAGNOSTIC_KEYS = frozenset(
    {
        "reasoning",
        "cot",
        "provenance",
        "coverage",
        "slug",
        "internal_slug",
        "source_delta_ids",
        "delta_id",
        "confidence",
        "confidence_score",
        "rubric_hash",
        "score",
        "_debug",
        "_internal",
        # fold가 종료 전이로 남긴 내부 슬롯. 축 스탬프가 계약 필드로 옮기며 이미 걷어내지만,
        # 그 경로를 타지 않는 payload가 생겨도 뷰에 새지 않도록 여기서도 막는다.
        CLOSED_AT_SLOT,
    }
)


@dataclass(frozen=True)
class ProjectionContext:
    """프로젝션 축 컨텍스트 — 물질화 시점 스탬프값(FE·서빙은 환산 없이 읽기만).

    `episode_axis`는 회차 축 매핑(통산 회차 → 시즌·시즌 내 회차)이다. 경계 N 하나만으로는 **항목마다
    붙는 회차 좌표**(단서·타임라인 카드의 `seasonNumber`/`episodeNumber`, 시즌 카드 구간)를 찍을 수
    없어 축 전체를 받는다. 미확보 회차는 통산 회차로 폴백한다(제목·번호를 지어내지 않는다).

    `lang`은 **뷰 언어**다(뷰 4튜플의 언어 성분 — 컨텍스트가 레인마다 만들어진다). 지금 프로젝션에
    언어별 본문 선택 소비자는 없다 — 축 자체는 뷰 정체의 성분이라 남긴다(미상 '' = 번역 축을 모르는 호출).
    """

    anime_title: str = ""
    season_id: int = 1
    episode_id: int = 1  # 시즌-로컬 표시 회차(episodeAbsolute와 별개)
    episode_title: str = ""
    episode_axis: tuple[tuple[int, int, int], ...] = ()  # (통산 회차, 시즌, 시즌 내 회차)
    lang: str = ""  # 뷰 언어(ko|en) — 언어별 본문 선택 축. 입력 해시 성분은 아니다(뷰 키가 이미 가른다).

    def _entry(self, ordinal: int) -> tuple[int, int, int] | None:
        return next((e for e in self.episode_axis if e[0] == ordinal), None)

    def season_of(self, ordinal: int, default: int) -> int:
        entry = self._entry(ordinal)
        return entry[1] if entry is not None else default

    def in_season_of(self, ordinal: int) -> int:
        """시즌 내 표시 회차 — 축 미확보면 통산 회차(두 축이 같은 단일 시즌 작품과 같은 값)."""
        entry = self._entry(ordinal)
        return entry[2] if entry is not None else ordinal

    def season_span(self, season: int, boundary_n: int) -> tuple[int, int] | None:
        """그 시즌의 노출 구간(통산 회차 min·max ≤ N) — 축 미확보면 None(호출측이 delta로 폴백)."""
        ordinals = [e[0] for e in self.episode_axis if e[1] == season and e[0] <= boundary_n]
        return (min(ordinals), max(ordinals)) if ordinals else None

    def axis_signature(self, boundary_n: int) -> tuple[tuple[int, int, int], ...]:
        """입력 해시용 축 서명 — 이 뷰가 렌더하는 구간(≤ N)만(축 교정이 해시 밖이면 stale)."""
        return tuple(sorted(e for e in self.episode_axis if e[0] <= boundary_n))


@dataclass(frozen=True)
class ProjectionResult:
    """프로젝션 산출 — 검증된 view + 오류(비면 격리)·크기 초과 여부."""

    view: dict[str, Any]
    errors: tuple[str, ...] = ()
    oversize: bool = False

    @property
    def ok(self) -> bool:
        return not self.errors and not self.oversize


def _strip_diagnostics(value: Any) -> Any:
    """진단·내부 키를 재귀 제거(view에 실리기 전 생산 시점 분리)."""
    if isinstance(value, dict):
        return {
            k: _strip_diagnostics(v) for k, v in value.items() if k not in _DIAGNOSTIC_KEYS
        }
    if isinstance(value, list):
        return [_strip_diagnostics(v) for v in value]
    return value


# 전투 항목의 추출 전용 표시 — 뷰 계약에 없다(교전 유무·회차 끝 시점 종료 여부는 fold의 재료).
_BATTLE_EXTRACTION_ONLY: frozenset[str] = frozenset({"concluded", "fought"})

# 항목마다 회차 좌표가 붙는 블록 — (블록, 항목 배열 키). 값은 delta 좌표에서 코드가 찍는다(회차 좌표는 코드
# 스탬프).
_ITEM_AXIS_ARRAYS: dict[str, str] = {
    BLOCK_CLUE_BOARD: "clue",
    BLOCK_TIMELINE: "timeline",
}


@dataclass(frozen=True)
class DeltaAxes:
    """delta 한 건의 회차 좌표 — 항목 축 스탬프 재료(LLM 출력 회차 숫자 미사용).

    `first_ordinal`은 그 fold 키가 **처음 접힌 통산 회차**다. 키별 최신 delta만 뷰에 실리므로
    시작 회차는 최신 delta 자신이 아니라 그 키의 delta 이력에서 온다(전투 시작 회차 — 08).
    """

    season: int
    episode_ordinal: int
    in_season_episode: int
    first_ordinal: int


def stamp_delta_axes(block_type: str, payload: Any, axes: DeltaAxes) -> dict[str, Any]:
    """delta payload 항목에 회차 좌표를 찍는다(**병합 전** — 병합 후엔 항목의 출처 회차가 사라진다).

    - 단서·타임라인 항목: (시즌, 시즌 내 회차) — 카드마다 '몇 화 정보'가 붙는 블록.
    - 전투 항목: 시작 통산 회차 + **종료 회차**. 종료는 fold의 판정이다 — 그 전투 키에 소멸 delta가
      접히면 fold가 종료 회차를 내부 슬롯에 남기고, 여기서 계약 필드로 옮긴다. 판정이 없으면 null
      (계약 허용 — 진행 중 표기)이고, 슬롯은 어느 경우에도 뷰로 나가지 않는다.
    """
    out = dict(payload) if isinstance(payload, dict) else {}
    closed_at = out.pop(CLOSED_AT_SLOT, None)
    array_key = _ITEM_AXIS_ARRAYS.get(block_type)
    if array_key is not None:
        out[array_key] = [
            {**item, "seasonNumber": axes.season, "episodeNumber": axes.in_season_episode}
            for item in out.get(array_key, [])
            if isinstance(item, dict)
        ]
    if block_type == BLOCK_BATTLE_RECORD:
        end_ep = closed_at if isinstance(closed_at, int) and not isinstance(closed_at, bool) else None
        out["battle"] = [
            {
                **{k: v for k, v in item.items() if k not in _BATTLE_EXTRACTION_ONLY},
                "startEp": axes.first_ordinal,
                "endEp": end_ep,
            }
            for item in out.get("battle", [])
            if isinstance(item, dict)
        ]
    return out


def build_season_cards(
    *,
    anime_id: int,
    summaries: Sequence[SummaryRow],
    ctx: ProjectionContext,
    boundary_n: int,
) -> dict[str, Any]:
    """03 시즌 카드 조립 — 카드 전량을 **코드가 만든다**(LLM delta가 없는 블록이다).

    시즌 목록·구간은 회차 축, 제목은 시즌 번호에서 만든 표기, 본문은 process 롤링 요약
    (`reading_summary`)의 ≤ N 최신 버전이다. 요약 미확보는 빈 본문으로 두고 카드는 남긴다 —
    없는 요약을 지어내지 않는다.

    제목을 추출 어휘에서 뺀 이유: 이 블록에서 모델이 뽑던 값은 시즌 제목 하나뿐인데 그건 회차마다
    생기는 값이 아니다. 그래서 모델은 「이 회차엔 새 시즌이 없다」는 사실상 옳은 판단으로 0건을
    돌려주고, 요약 계열은 부재 선언이 금지돼 있어 그 0건이 실패로 잡혀 격리됐다(실측). 반대로 모델이
    값을 낼 때는 회차 사건을 시즌 제목 자리에 적었고, fold 키가 상수라 회차마다 같은 카드의 제목이
    덮어써졌다. 어느 쪽이든 원천이 잘못된 자리였다.

    외부 원천(TMDB) 이름을 끌어오지 않는 이유: 시즌 축의 권위는 Fandom 회차 인포박스 하나이고,
    TMDB의 시즌 분할은 그것과 다르다(전 화를 한 시즌으로 묶어 둔 작품이 있다). 분할이 다른 표에서
    이름만 가져오면 엉뚱한 구간에 그럴듯한 제목이 붙는다.
    """
    season_rows: list[dict[str, Any]] = []
    for season, span in _season_spans(ctx, boundary_n):
        season_rows.append(
            {
                "seasonNum": season,
                "summaryTitle": _season_title(season, ctx.lang),
                "startEpNum": span[0],
                "endEpNum": span[1],
                "summaryDescription": _season_summary_text(
                    summaries, anime_id=anime_id, season=season, boundary_n=boundary_n
                ),
            }
        )
    return {"season": season_rows}


def _season_spans(ctx: ProjectionContext, boundary_n: int) -> list[tuple[int, tuple[int, int]]]:
    """≤ N 구간의 (시즌, 노출 구간) 오름차순. 축 미확보면 전 구간을 뷰의 시즌 스탬프 하나로 본다.

    폴백이 필요한 이유는 축 매핑이 없는 작품에서도 이 블록은 나와야 해서다 — 시즌 구분이 없으면
    통산 회차 축이 곧 시즌 내 축이고(`in_season_of`와 같은 규율), 그때 시즌은 하나다.
    """
    seasons = sorted({entry[1] for entry in ctx.episode_axis if entry[0] <= boundary_n})
    if not seasons:
        return [(ctx.season_id, (1, boundary_n))]
    spans: list[tuple[int, tuple[int, int]]] = []
    for season in seasons:
        span = ctx.season_span(season, boundary_n)
        if span is not None:
            spans.append((season, span))
    return spans


def _season_title(season: int, lang: str) -> str:
    """시즌 표기 — 번호에서 만든다(원천 표를 믿지 않는다). 언어 미상은 en 표기."""
    return f"시즌 {season}" if lang == LANG_KO else f"Season {season}"


def _restamp_season_titles(view: dict[str, Any], *, lang: str) -> None:
    """시즌 카드 제목을 뷰 언어로 재스탬프 — 코드 결정값이라 번역을 기다리지 않는다(EN-first).

    카드 골격은 원어 조립이 확정하므로 번역 레인의 입력에는 원어 제목("Season N")이 실린다.
    번역기에 맡기면 호출마다 문면이 흔들린다("시즌 1"/"1기") — 결정 표를 쓰는 원래 규율대로
    프로젝션이 언어별 값을 다시 찍는다. 양 레인 모두 지나며 멱등이다(원어 레인은 같은 값 재기록).
    """
    for card in view.get("season") or ():
        if isinstance(card, dict) and isinstance(card.get("seasonNum"), int):
            card["summaryTitle"] = _season_title(card["seasonNum"], lang)


def _season_summary_text(
    summaries: Sequence[SummaryRow], *, anime_id: int, season: int, boundary_n: int
) -> str:
    """그 시즌 유닛의 ≤ N 최신 롤링 요약 본문(유닛 id 규약은 생산·소비가 공유)."""
    row = season_summary_row(summaries, unit_id=season_unit_id(anime_id, season), boundary_n=boundary_n)
    return row.text if row is not None else ""


def season_summary_row(
    summaries: Sequence[SummaryRow], *, unit_id: str, boundary_n: int
) -> SummaryRow | None:
    """경계 N 시즌 카드가 그 시즌 유닛에서 싣는 롤링 요약 — ≤ N 최신 판(없으면 None).

    카드 조립과 승계 원인(다시 만든 요약을 그 뷰가 싣는가)이 같은 선택을 쓴다 — 둘이 갈리면 카드에 실린
    요약이 바뀌었는데 원인이 안 붙거나, 안 실린 요약 때문에 승인이 풀린다.
    """
    candidates = [
        s
        for s in summaries
        if s.unit_id == unit_id and s.kind == SummaryKind.SEASON.value and s.boundary_n <= boundary_n
    ]
    if not candidates:
        return None
    return max(candidates, key=lambda s: (s.boundary_n, s.summary_key))


def _stamp_axes(block_type: str, view: dict[str, Any], *, boundary_n: int, ctx: ProjectionContext) -> None:
    """축 필드 스탬프 — episodeAbsolute(= 경계 N)·seasonId·episodeId·animeTitle(스키마 요구분만)."""
    if block_type in AXIS_STAMP_BLOCKS:
        view.setdefault("seasonId", ctx.season_id)
        view.setdefault("episodeId", ctx.episode_id)
        view["episodeAbsolute"] = boundary_n  # 물질화 시점 직접 스탬프(조회 시점 계산 없음).
    if block_type == BLOCK_CHARACTER_GRAPH:
        view.setdefault("animeTitle", ctx.anime_title)
    if block_type == BLOCK_EPISODE_SUMMARY:
        view.setdefault("epNum", ctx.episode_id)
        view.setdefault("epTitle", ctx.episode_title)


def resolve_characters(
    view: dict[str, Any], resolver: Resolver, *, moves: dict[str, str | None] | None = None
) -> set[str]:
    """character-graph — entityId 참조를 reveal ≤ N 표시명·이미지로 resolve. 미해소 캐릭터 드롭.

    **gate 이전에 호출**해야 안전(resolve된 이름이 이름 노출 정책 union의 gate를 통과 — union이
    entity_name보다 보수적일 수 있음, 예: 수동 과차단·자동 활성). 반환 = resolve된 표시명 집합
    (localize 보호 대상). 이미 resolve된 캐릭터(entityId 부재)는 통과(멱등). 이미지 미확보/N<reveal =
    `image` 필드 부재(fail-safe). imageMode = 이미지 있으면 image. 관계 대상도 resolve(미노출 엣지 드롭).

    **출연 표출 게이트**(`resolver.cast_allows`)가 reveal보다 먼저다 — 출연 목록 밖 인물(정체
    별칭·무명 서술구·단역)은 노드도 엣지 대상도 되지 않는다. 별칭 인물의 관계 사실은 레지스트리·
    프로즈에 남고, 관계도에서만 빠진다(같은 인물의 중복 노드·정체 노드 차단).

    `moves`를 받으면 항목 자리 이동을 적는다 — {옛 경로: 새 경로 | None(드롭)}(노드·관계선 전부).
    드롭 뒤에는 뒤 노드가 한 칸씩 당겨지므로, resolve 앞 core에서 뽑은 카드 지목 좌표를 이 대응으로
    옮기지 않으면 카드가 이웃 노드를 가리킨다(`card_target.remap_targets`).
    """
    characters = view.get("characters")
    if not isinstance(characters, list):
        return set()
    resolved_chars: list[dict[str, Any]] = []
    resolved_names: dict[str, str] = {}
    name_surfaces: set[str] = set()
    any_image = False

    # 1차 패스 — 노출 가능 캐릭터의 표시명 확보(관계 대상 resolve 근거). 게이트에 걸린 인물은
    # 엣지 대상으로도 남기지 않는다(노드 없는 이름이 간선 끝에 남는 것도 표출이다).
    for ch in characters:
        entity_id = ch.get("entityId")
        if not entity_id or not resolver.cast_allows(entity_id):
            continue
        resolved = resolver.resolve(entity_id)
        if resolved is not None:
            resolved_names[entity_id] = resolved.display_name

    for index, ch in enumerate(characters):
        old_path, new_path = f"characters.{index}", f"characters.{len(resolved_chars)}"
        if "entityId" not in ch:
            resolved_chars.append(dict(ch))  # 이미 resolve됨(멱등 — 재resolve 안 함).
            _record_move(moves, old_path, new_path)
            continue
        entity_id = ch.get("entityId")
        if entity_id and not resolver.cast_allows(entity_id):
            _record_move(moves, old_path, None)
            continue  # 출연 목록 밖 — 표출 게이트 드롭(resolver가 기록).
        resolved = resolver.resolve(entity_id) if entity_id else None
        if resolved is None:
            _record_move(moves, old_path, None)
            continue  # 미해소(≤N 이름 없음) — 미노출 fail-safe.
        out = {k: v for k, v in ch.items() if k != "entityId"}
        out["name"] = resolved.display_name
        name_surfaces.add(resolved.display_name)
        if resolved.image_key is not None:
            out["image"] = resolved.image_key
            any_image = True
        _record_move(moves, old_path, new_path)
        out["relations"] = _resolve_relations(
            ch.get("relations", []),
            resolved_names,
            subject=entity_id,
            moves=moves,
            paths=(f"{old_path}.relations", f"{new_path}.relations"),
        )
        resolved_chars.append(out)

    view["characters"] = resolved_chars
    if any_image:
        view["imageMode"] = "image"
    return name_surfaces


# 관계선 범례(감정 축) — 선 스타일과 의미 키의 대응은 계약이 닫아 둔 열거값 4종이다. 다만 범례의
# name은 화면에 그대로 실리는 라벨이라 **뷰 언어를 따른다** — 언어 무분기 고정 표는 영어 뷰에
# 한국어 범례를 남겼다(실측). 태그 제외 판정은 두 언어 라벨의 합집합으로 한다.
RELATION_LINE_LEGENDS: dict[str, tuple[tuple[str, str], ...]] = {
    "ko": (("solid", "호감"), ("zigzag", "적대"), ("dotted", "중립"), ("dashed", "복합")),
    "en": (
        ("solid", "Affinity"),
        ("zigzag", "Hostility"),
        ("dotted", "Neutral"),
        ("dashed", "Mixed"),
    ),
}
_EMOTION_KEYS = frozenset(
    name for legend in RELATION_LINE_LEGENDS.values() for _, name in legend
)

# 관계 종류 닫힌 어휘(추출 열거 — 사회적 관계 8종)의 뷰 언어 라벨. 감정 축 라벨과 같은 원리다:
# 정본 값에서 결정적으로 만들어야 같은 관계가 언어·회차 불변으로 같은 낱말·같은 색이 된다.
# 표에 없는 값(어휘 신설 이전 자유 태그)은 종전대로 번역 경로 산출을 그대로 둔다.
RELATION_TYPE_LABELS: dict[str, dict[str, str]] = {
    "ko": {
        "family": "가족",
        "friend": "친구",
        "mentor": "사제",
        "colleague": "동료",
        "hierarchy": "상하",
        "pact": "계약",
        "guardian": "보호",
        "other": "기타",
    },
    "en": {
        "family": "Family",
        "friend": "Friend",
        "mentor": "Mentor",
        "colleague": "Colleague",
        "hierarchy": "Hierarchy",
        "pact": "Pact",
        "guardian": "Guardian",
        "other": "Other",
    },
}
# 감정 축 정본 값(추출 열거 = 영어 표기) → 선 스타일. 스타일이 언어를 건너는 축이라 여기를 거쳐
# 뷰 언어 라벨로 간다. 대응이 어긋나면 간선 태그와 범례 이름이 달라져 FE가 선을 못 그린다.
_EMOTION_STYLE = {name: style for style, name in RELATION_LINE_LEGENDS["en"]}

# 관계 종류 범례의 색 팔레트. 배정은 **태그 문자열에서 결정적으로** 파생한다 — 렌더 순서·등장 순서로
# 나눠 주면 같은 관계가 회차마다 다른 색이 되고(인물 노드 색을 표시명에서 파생하는 계약과 같은 이유),
# 재조회마다 범례가 흔들린다.
_RELATION_TYPE_COLORS: tuple[str, ...] = (
    "#2563eb",
    "#dc2626",
    "#9333ea",
    "#0f766e",
    "#c2410c",
    "#4338ca",
    "#0369a1",
    "#a16207",
)


def compose_relation_tags(view: dict[str, Any], lang: str = "ko") -> None:
    """02 — 간선의 두 추출 축(관계 종류·감정)을 계약 배열 `tag` 하나로 합친다.

    추출은 종류(`typeTag`, 최소 1개)와 감정(`lineTag`, 닫힌 4종 중 하나)을 갈라 받는다. 한 배열을
    자유롭게 채우게 두면 모델이 둘 중 한 축만 내고(실측), 그러면 FE가 간선 색과 선 모양 중 하나를
    정하지 못한다. 합성은 코드가 하므로 **두 축이 다 실린 배열**만 뷰로 나간다.

    감정 라벨은 번역이 아니라 **정본 값에서 결정적으로** 만든다(추출 열거 → 선 스타일 → 뷰 언어
    라벨). 번역기에 맡기면 같은 뜻이 회차마다 다른 낱말이 되어 범례 이름과 대응이 끊긴다.

    감정 낱말이 종류 쪽에 섞여 들어오면 걷어낸다 — 그 값의 자리는 감정 축 하나뿐인데 종류로도
    세면 관계 종류 범례에 감정이 항목으로 뜬다.

    두 축이 없는 간선은 손대지 않는다(축 신설 이전에 뽑힌 delta). 그 간선은 계약 검증이 잡아
    격리하므로 여기서 지어내지 않는다 — 없는 감정을 코드가 고르면 그건 사실이 아니다.
    """
    # 미지 언어 폴백은 원어(en)다 — 라벨 표가 없는 언어에 한국어를 심으면 그 언어 화면이 KO로
    # 오염된다(회차명 폴백과 같은 방향). 그 언어의 표가 서기 전까지 원어 라벨로 나간다.
    labels = dict(RELATION_LINE_LEGENDS.get(lang, RELATION_LINE_LEGENDS["en"]))
    characters = view.get("characters")
    for ch in characters if isinstance(characters, list) else ():
        relations = ch.get("relations") if isinstance(ch, dict) else None
        for rel in relations if isinstance(relations, list) else ():
            if not isinstance(rel, dict):
                continue
            kinds = rel.pop("typeTag", None)
            emotion = rel.pop("lineTag", None)
            # 표시용 자유 라벨은 실측 품질이 낮아 철거됐다(사용자 확정) — 어휘 신설기 delta에
            # 남은 값이 계약 검증(additionalProperties=false)에 걸리지 않게 여기서 걷어낸다.
            rel.pop("label", None)
            if not isinstance(kinds, list) or not isinstance(emotion, str):
                continue  # 축 이전 delta — 있는 tag를 그대로 둔다.
            style = _EMOTION_STYLE.get(emotion)
            if style is None:
                continue  # 열거 밖 값 — 계약 검증이 잡는다(임의 보정 금지).
            type_labels = RELATION_TYPE_LABELS.get(lang, RELATION_TYPE_LABELS["en"])
            types = [
                type_labels.get(kind, kind)
                for kind in kinds
                if isinstance(kind, str) and kind and kind not in _EMOTION_KEYS
            ]
            rel["tag"] = [*dict.fromkeys(types), labels[style]]


def build_relation_legend(view: dict[str, Any], lang: str = "ko") -> None:
    """02 — 관계 종류·관계선 범례를 간선 태그에서 결정적으로 도출한다(코드 소유 필드).

    두 필드는 계약 필수인데 채우는 코드가 없어 전 뷰에서 빈 배열이었다(범례 렌더 불가 — 실측).
    관계 종류는 간선 태그 집합이 곧 정의라 뷰에 실린 태그에서 그대로 뽑고, 감정 축 4종은 태그가
    아니라 계약 열거값이라 고정 표로 싣는다(그 4종은 종류 범례에서 뺀다 — 선 범례의 몫이다).

    **resolve·번역 이후**에 부른다: 범례 이름은 간선 태그와 **같은 문자열**이어야 FE가 간선에 색을
    붙인다. 번역 전에 만들면 ko 뷰에서 범례만 원어로 남아 대응이 끊긴다.
    """
    tags: list[str] = []
    characters = view.get("characters")
    for ch in characters if isinstance(characters, list) else ():
        relations = ch.get("relations") if isinstance(ch, dict) else None
        for rel in relations if isinstance(relations, list) else ():
            values = rel.get("tag") if isinstance(rel, dict) else None
            for tag in values if isinstance(values, list) else ():
                if isinstance(tag, str) and tag and tag not in _EMOTION_KEYS:
                    tags.append(tag)
    view["relationType"] = [
        {"color": _relation_type_color(tag), "name": tag} for tag in dict.fromkeys(tags)
    ]
    legend = RELATION_LINE_LEGENDS.get(lang, RELATION_LINE_LEGENDS["en"])
    view["relationLine"] = [{"type": style, "name": name} for style, name in legend]


def _relation_type_color(tag: str) -> str:
    """관계 종류 색 — 태그 문자열 유래 결정적 배정(같은 문자열은 회차와 무관하게 같은 색).

    언어 간 동색은 이 함수의 몫이 아니다 — 같은 관계라도 언어마다 태그 문자열이 달라 해시가
    갈린다. 번역 판이 원어 범례의 배정을 원천 스냅샷으로 상속해 덮는다(node의 관계 색 상속).
    """
    digest = hashlib.sha1(tag.encode("utf-8")).hexdigest()
    return _RELATION_TYPE_COLORS[int(digest[:8], 16) % len(_RELATION_TYPE_COLORS)]


def _resolve_relations(
    relations: Any,
    resolved_names: dict[str, str],
    *,
    subject: str | None = None,
    moves: dict[str, str | None] | None = None,
    paths: tuple[str, str] = ("", ""),
) -> list[dict[str, Any]]:
    """관계 엣지의 대상을 resolve — 미노출 인물로의 엣지는 드롭(미래 이름 누출 차단).

    자기 자신을 가리키는 엣지도 드롭한다 — 같은 사람이 표기별로 갈려 있던 두 엔티티가 병합되면 둘
    사이의 관계(추출이 다른 사람으로 보고 적은 것)가 한 노드의 자기 관계로 남는다.

    `paths` = (이 관계 배열의 resolve 앞 경로, 뒤 경로) — `moves`에 관계선 자리 이동을 적는 축.
    """
    if not isinstance(relations, list):
        return []
    old_base, new_base = paths
    out: list[dict[str, Any]] = []
    for index, rel in enumerate(relations):
        old_path, new_path = f"{old_base}.{index}", f"{new_base}.{len(out)}"
        target_id = rel.get("characterEntityId")
        if target_id is not None and target_id == subject:
            _record_move(moves, old_path, None)
            continue
        if target_id is not None:
            name = resolved_names.get(target_id)
            if name is None:
                _record_move(moves, old_path, None)
                continue  # 대상 미노출 — 엣지 드롭.
            edge = {k: v for k, v in rel.items() if k != "characterEntityId"}
            edge["characterName"] = name
            out.append(edge)
        else:
            out.append(dict(rel))
        _record_move(moves, old_path, new_path)
    return out


def _record_move(moves: dict[str, str | None] | None, old: str, new: str | None) -> None:
    """항목 자리 이동 한 건 기록 — 받을 표가 없으면(프로젝션 경로) 아무 일도 없다."""
    if moves is not None:
        moves[old] = new


# 능력정리 3열 고정(자동 열 폐지). 엔티티 참조 필드는 resolve 후 사라진다(내부 슬러그).
ABILITY_COLUMNS: tuple[str, ...] = ("user", "ability", "description")
_ABILITY_ENTITY_KEYS: tuple[str, ...] = ("userEntityId", "entityId")


def resolve_ability_users(
    view: dict[str, Any], resolver: Resolver, *, moves: dict[str, str | None] | None = None
) -> set[str]:
    """ability-table — 행을 **(사용자·능력·설명) 3열 고정**으로 프로젝션(QC-3).

    **gate 이전에 호출**한다(character-graph와 같은 이유 — resolve된 이름이 이름 노출 정책 union의
    gate를 통과해야 union 과차단분이 마스킹된다). 반환 = resolve된 표시명 집합(localize 보호 대상).

    - `user` = 엔티티 resolve 표시명. 엔티티 참조가 있는데 **≤N 이름이 없으면 행을 드롭**한다
      (미노출 fail-safe — 이름 없는 능력 행은 미래 인물의 존재를 흘린다). 참조 없이 이미 표시명이
      실린 행은 그대로 통과(멱등 — 재resolve 안 함).
    - `description` = **근거 있는 범위만**. 값이 없으면 **빈 문자열로 두고 행은 유지**한다 — 모델
      지식으로 채우지 않는다. 빈 설명은 결손이 아니라 계약된 상태다.
    - 3열 밖 필드는 싣지 않는다(자동 열 0) — 상류가 작품별 열을 만들어도 게시 계약은 3열이다.

    `moves`는 인물관계도와 같은 행 자리 이동 기록이다(드롭 뒤 행이 당겨진다).
    """
    rows = view.get("rows")
    if not isinstance(rows, list):
        return set()
    projected: list[dict[str, Any]] = []
    surfaces: set[str] = set()
    for index, row in enumerate(rows):
        old_path = f"rows.{index}"
        if not isinstance(row, dict):
            _record_move(moves, old_path, None)
            continue
        entity_id = next((row[k] for k in _ABILITY_ENTITY_KEYS if row.get(k)), None)
        user = row.get("user", "")
        if entity_id is not None:
            resolved = resolver.resolve(str(entity_id))
            if resolved is None:
                _record_move(moves, old_path, None)
                continue  # ≤N 표시명 없음 — 미노출 fail-safe(행 드롭).
            user = resolved.display_name
            surfaces.add(user)
        _record_move(moves, old_path, f"rows.{len(projected)}")
        projected.append(
            {
                "user": field_text(user),
                "ability": field_text(row.get("ability")),
                # 근거 없는 설명은 빈칸 유지(행 보존) — 채우지 않는다.
                "description": field_text(row.get("description")),
            }
        )
    view["rows"] = projected
    return surfaces


def field_text(value: Any) -> str:
    """계약 필드 값 정규화 — None·결측은 빈 문자열(행 보존), 그 외는 원값 유지."""
    return value if isinstance(value, str) else ("" if value is None else str(value))


# 곡 해설의 언어별 슬롯(계약 밖 내부 필드 — 번역 제외 경로에 등재돼 있고 이 함수가 뷰에서
# 제거한다). 생산 지점은 결정론 06 delta 조립(`pipeline.store_bridge`)이다.
#
# ko 슬롯은 **한국어로 입력된 원문**이고, en 슬롯은 그 원문의 **자동 번역본**이다(가공 단계의 곡
# 해설 번역 레인 산출). 두 값의 유래가 달라도 이 함수가 하는 일은 같다 — 뷰 언어에 맞는 쪽을
# 계약 필드에 옮기고 나머지는 버린다. 영어로 입력된 원문은 애초에 계약 필드로 오므로 여기 자리가
# 없다(ko 레인 번역기가 그 값을 그대로 탄다).
# 곡 항목의 폐지 슬롯 — 옛 delta payload에 남아 있는 계약 밖 필드(해설 계열은 뷰 계약에서
# 내려갔고, artist는 원래부터 질의 재료였다). 걷지 않으면 재물질화에서 선언되지 않은 필드로
# 스키마 불통과가 된다.
_SONG_RETIRED_SLOTS: tuple[str, ...] = (
    "summaryDescription",
    "description",
    "descriptionKo",
    "descriptionEn",
)


def apply_song_links(view: dict[str, Any], links: SongLinkIndex | None) -> None:
    """music-releases — 곡별 `youtubeLink`·`spotifyLink`를 **상시 채운다**.

    승인(`approved`|`manual`) 링크 URL이 있으면 그 값, 없으면 fallback 검색 URL을 결정적으로 생성한다
    (`links.resolve_song_urls`). 링크 트랙 미배선(`links=None`)이어도 곡명만으로 fallback이 나오므로
    두 필드가 비는 경로는 없다 — 계약이 두 필드를 required로 두는 근거다.

    추출 payload의 `artist`는 **질의 재료**다: 카탈로그에 곡 행이 없거나 가수가 비어 있을 때
    fallback 검색 질의를 `<가수> <곡명>`으로 만들어 준다. 뷰 계약에는 없는 필드라 여기서 제거한다 —
    남기면 선언되지 않은 필드로 스키마 불통과가 된다. 곡 범위 끝(`lastEpisode`)도 같은 이유로 걷는다
    (절단이 이미 썼다). 해설 계열 폐지 슬롯도 같은 결로 걷는다
    (옛 delta payload 잔재 — 곡 해설은 검수 표면 전용이고 가이드 뷰에 실리지 않는다).

    ⚠️ **localize·gate 이후**(프로젝션 시점)에 채운다: URL은 번역·마스킹 대상이 아니고, 게이트를
    통과한 프로즈만 번역기에 들어가야 하는 순서를 URL 주입이 흔들지 않게.
    """
    music = view.get("music")
    if not isinstance(music, list):
        return
    for item in music:
        if not isinstance(item, dict):
            continue
        payload_artist = item.pop("artist", None)
        item.pop("lastEpisode", None)  # 추출 전용(절단의 범위 축) — 계약에 없는 필드
        for slot in _SONG_RETIRED_SLOTS:
            item.pop(slot, None)
        youtube, spotify = resolve_song_urls(
            field_text(item.get("title")), links, payload_artist=field_text(payload_artist) or None
        )
        item["youtubeLink"] = youtube
        item["spotifyLink"] = spotify


@cache
def _container_defaults(block_type: str) -> dict[str, Any]:
    """계약 필수 **컨테이너**의 기본값(계약에서 기계 유도 — 배열은 `[]`, 객체는 하위 필수까지).

    항목이 하나도 접히지 않은 뷰도 '빈 카드'로 결정적으로 성립해야 한다: 컨테이너 부재로 격리하면
    그 블록은 회차마다 검수 큐에 쌓이면서도 고칠 상류가 없다. 값이 있어야 의미가 생기는 스칼라
    (줄거리·안내문)는 채우지 않는다 — 빈 문자열은 내용의 부재가 아니라 내용의 위조다.
    예외는 `_EMPTY_STATE_SCALARS` 하나다(빈 상태가 계약상 정상인 블록의 안내문).
    """
    return _defaults_of(fe_view_schema(block_type)) or {}


# 빈 상태가 계약상 정상인 블록의 필수 안내문 — 항목 배열이 비었을 때만 빈 문자열로 둔다.
# 전투 기록은 이번 경계에 새로 생긴 전투가 없으면 비는 것이 정상인데(계약 README·블록별 공백 허용 정책),
# 루트 `note`가 필수이고 그 값은 전투 delta의 추출 산출에서만 온다. 그래서 전투가 아직 없는 회차(운영
# 프리렌 1·2화)는 안내문을 채울 길이 없어 계약 위반으로 격리됐고, 한국어 판까지 원천 없음으로 따라 막혔다.
# 빈 `note`는 위조가 아니라 빈 상태 신호다 — 어드민·서빙 렌더러가 빈 안내문을 고정 문구로 바꿔 보인다.
# 항목이 있는데 안내문이 빠졌으면 상류 결함이므로 채우지 않는다(계약 위반으로 격리된다).
_EMPTY_STATE_SCALARS: dict[str, tuple[str, dict[str, str]]] = {
    BLOCK_BATTLE_RECORD: ("battle", {"note": ""}),
}


def _apply_empty_state_scalars(block_type: str, view: dict[str, Any]) -> None:
    rule = _EMPTY_STATE_SCALARS.get(block_type)
    if rule is None:
        return
    items, scalars = rule
    if view.get(items):
        return
    for name, value in scalars.items():
        view.setdefault(name, value)


def _defaults_of(schema: dict[str, Any], root: dict[str, Any] | None = None) -> dict[str, Any] | None:
    root = schema if root is None else root
    required = set(schema.get("required", ()))
    if schema.get("type") != "object" or not required:
        return None
    defaults: dict[str, Any] = {}
    for name, prop in (schema.get("properties") or {}).items():
        if name not in required:
            continue
        sub = _deref(prop, root)
        if sub.get("type") == "array":
            defaults[name] = []
        elif sub.get("type") == "object":
            defaults[name] = _defaults_of(sub, root) or {}
    return defaults


def _deref(sub: dict[str, Any], root: dict[str, Any]) -> dict[str, Any]:
    """문서 안 `$ref`(`#/$defs/...`)를 따라간다 — 추리판 열은 `$ref`로만 정의돼 형(type)이 거기 있다."""
    ref = sub.get("$ref")
    if not isinstance(ref, str) or not ref.startswith("#/"):
        return sub
    node: Any = root
    for part in ref[2:].split("/"):
        node = node.get(part) if isinstance(node, dict) else None
    return node if isinstance(node, dict) else sub


def _apply_container_defaults(view: dict[str, Any], defaults: dict[str, Any]) -> None:
    for name, value in defaults.items():
        if isinstance(value, dict):
            target = view.setdefault(name, {})
            if isinstance(target, dict):
                _apply_container_defaults(target, value)
        else:
            view.setdefault(name, list(value))


def strip_board_scope(view: dict[str, Any]) -> None:
    """09 — 보드 대상(`scope`)은 **추출 전용 축**이라 뷰에서 걷어낸다(삽입곡 `artist` 선례).

    scope는 그 delta가 어느 대상에 귀속되는지를 정하는 주제 키의 재료다. 그런데 한 뷰의 보드는
    여러 delta를 열별로 합친 집계 표면이라, 마지막 delta의 대상이 보드 전체의 대상인 것처럼 남는다
    (병합이 스칼라를 last-wins로 덮는다). 헤더 라벨은 이미 FE 고정 라벨로 넘어가 있어 뷰에 대상
    문구가 필요하지도 않다.
    """
    view.pop("scope", None)


def _stamp_deduction_meta(view: dict[str, Any]) -> None:
    """09 — 열별 카운트는 열 길이 집계(코드 소유). 열이 비어 있어도 0으로 결정적으로 찍는다."""
    columns = view.get("columns")
    if not isinstance(columns, dict):
        return
    view["meta"] = {
        name: len(items) if isinstance(items, list) else 0 for name, items in columns.items()
    }


def payload_bytes(view: dict[str, Any]) -> int:
    """payload 직렬화 바이트 수(400KB 한도 판정 — DynamoDB 아이템 크기 근사)."""
    import json

    return len(json.dumps(view, ensure_ascii=False, separators=(",", ":")).encode("utf-8"))


def project(
    block_type: str,
    core: dict[str, Any],
    *,
    boundary_n: int,
    ctx: ProjectionContext,
    resolver: Resolver | None = None,
    song_links: SongLinkIndex | None = None,
) -> ProjectionResult:
    """완성 뷰 core → FE view 계약 프로젝션·검증. 불통과/초과 = 격리(errors/oversize).

    순서: 축 스탬프 → 필수 컨테이너 → resolve(character·ability) → 범례 도출 → 링크 주입 →
    추출 전용 축 제거 → 집계 → 진단 필드 strip → 400KB → 스키마 검증.
    """
    view = dict(core)
    _stamp_axes(block_type, view, boundary_n=boundary_n, ctx=ctx)
    _apply_container_defaults(view, _container_defaults(block_type))
    _apply_empty_state_scalars(block_type, view)
    if resolver is not None:
        if block_type == BLOCK_CHARACTER_GRAPH:
            resolve_characters(view, resolver)
        elif block_type == BLOCK_ABILITY_TABLE:
            resolve_ability_users(view, resolver)
    if block_type == BLOCK_CHARACTER_GRAPH:
        # 태그 합성이 범례보다 먼저다 — 범례는 간선 태그에서 도출되므로 합성 전에 뽑으면 관계
        # 종류만 실리고 감정 축 라벨이 빠진다.
        compose_relation_tags(view, lang=ctx.lang)
        # 범례는 **간선이 확정된 뒤**에 뽑는다(미노출 인물로의 엣지가 드롭된 결과가 최종 태그 집합).
        build_relation_legend(view, lang=ctx.lang)
    if block_type == BLOCK_MUSIC_RELEASES:
        apply_song_links(view, song_links)
    if block_type == BLOCK_SEASON_SUMMARY:
        _restamp_season_titles(view, lang=ctx.lang)
    if block_type == BLOCK_DEDUCTION_BOARD:
        strip_board_scope(view)
        _stamp_deduction_meta(view)
    view = _strip_diagnostics(view)

    oversize = payload_bytes(view) > MAX_PAYLOAD_BYTES
    errors = tuple(validate_view(block_type, view))
    return ProjectionResult(view=view, errors=errors, oversize=oversize)
