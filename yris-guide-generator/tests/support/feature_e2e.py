"""신규 구현부 관통 시퀀스 기판 — 라이브 오케스트레이션 영속 + 인메모리 파이프라인 스토어.

구조 E2E(`structural_e2e`)가 **잡 시퀀스 관통**을 보는 기판이라면, 이 기판은 그 위에서 **이번 라운드에
새로 들어온 구현부만** 한 작품 시퀀스로 잇는다: 작품·회차 메타 수집(타이틀 3종+KO·회차명·KO 미확보
폴백) → 로스터 진입점 유도 체인 → 삽입곡 링크 수집·결정론 점수제 → 검수 승인/반려/수기 → 게시 전이 →
물질화 3종(능력정리 3열·삽입곡 링크·회차명 렌더) → 재검증 사멸·fallback 복귀 → 입력 해시 2층 멱등.

기판 규약은 구조 E2E와 같다(그 모듈 docstring의 **등가성 한계**가 여기에도 그대로 적용된다):
잡·단계·명령은 실 PostgreSQL(전용 신규 DB + `migrations/` 전량), 파이프라인 소유 저장은 인메모리이고
뷰 dict를 잡 사이에 물려준다. 진입은 전부 `lifecycle.submit_and_run`이다. 다른 점 둘:

  1. **전용 DB가 별도**다(`yris_impl_e2e`) — 0023이 전역 `contract` 스키마를 만들어 같은 DB 안에서는
     두 라이브 시나리오가 서로를 덮는다(구조 E2E와 같은 이유, 이름만 다르다).
  2. 블록이 셋이다(`episode-summary`·`ability-table`·`music-releases`) — 3열 프로젝션·링크 프로젝션이
     각각 자기 블록에서만 발화하므로 단일 블록 기판으로는 그 경로가 아예 돌지 않는다. 그래서 추출
     fake도 **블록×회차 라우팅**이다(응답 큐 하나로는 세 블록을 못 덮는다).

실 LLM 0·실 HTTP 0은 그대로다(LLM·추출·임베딩·소스·링크 어댑터가 전부 페이크).
"""

from __future__ import annotations

import copy
import re
import uuid
from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING, Any

from adapters.anilist import AniListAdapter
from adapters.fandom import FandomAdapter
from adapters.tmdb import TmdbAdapter
from adapters.youtube import YoutubeCandidate, YoutubeVideoDetail
from observability.trace import CollectingAlertSink
from orchestration.block_prereq import MUSIC_SOURCE_WIKI_CATALOG
from orchestration.dag import MATERIALIZE
from orchestration.lifecycle import OrchestrationDeps, submit_and_run
from orchestration.store import OnboardingConfig, SeasonMediaId
from orchestration.store_pg import PostgresJobStore
from pipeline.assembly import PipelineSources, build_pipeline
from pipeline.collect.music import (
    SONG_KIND_ENDING,
    SONG_KIND_OPENING,
    SONG_SOURCE_COLLECTED,
    AnimeSong,
    EpisodeSpan,
)
from pipeline.extract.vocab import Block
from pipeline.process.ports import RosterEntry
from pipeline.process.song_link import SongRef
from pipeline.store_bridge import InMemoryViewStore, delta_id_for

from tests.support.assembly_support import (
    E2E_ANIME,
    E2E_ENTITY,
    TAG_HARNESS_VIEW,
    TAG_LOCALIZE,
    build_e2e_deps,
)
from tests.support.builders import MutableClock, seq_id_gen
from tests.support.extract_builders import cite, extraction_json, raw_delta
from tests.support.process_builders import (
    FakeRosterSource,
    FakeSongCatalog,
    FakeYoutubeSource,
    roster,
    song_link_config,
)
from tests.support.structural_e2e import live_precondition, migration_files
from tests.support.subtitle_support import FakeSubtitleSource, subtitle_doc
from tests.support.wiki_fixtures import FakeTransport, no_sleep

if TYPE_CHECKING:
    from collections.abc import Sequence

    from orchestration.lifecycle import ExitOutcome
    from orchestration.runner import NodeTrace
    from pipeline.assembly import PipelineAssembly, PipelineDeps

# ── 시나리오 상수 ────────────────────────────────────────────────────
ANIME = E2E_ANIME
ENTITY_CHARACTER = E2E_ENTITY  # `{anime}:character:sukuna`
BLOCK_SUMMARY = Block.EPISODE_SUMMARY.value
BLOCK_ABILITY = Block.ABILITY_TABLE.value
BLOCK_MUSIC = Block.MUSIC_RELEASES.value
BLOCKS = (Block.EPISODE_SUMMARY, Block.ABILITY_TABLE, Block.MUSIC_RELEASES)
LANGS = ("en", "ko")

SCENARIO_DATABASE = "yris_impl_e2e"
_ADMIN_DATABASE = "postgres"

ANILIST_MEDIA_ID = 113415  # 등록 필수 재료 — 자막·캐릭터 이미지 축의 검색 키
WIKI_ENTRYPOINT = "jujutsukaisen.fandom.com"  # onboarding_config 위키 호스트(로스터 진입점과 무관)
TITLE_KO = "주술회전"
TITLE_ROMAJI = "Jujutsu Kaisen"
TITLE_ENGLISH = "Jujutsu Kaisen (TV)"
TITLE_NATIVE = "呪術廻戦"

ONBOARDING_EPISODES = (1, 2, 3)
INCREMENT_EPISODES = (4, 5, 6)
ALL_EPISODES = (*ONBOARDING_EPISODES, *INCREMENT_EPISODES)
SEASON_OF: dict[int, int] = {1: 1, 2: 1, 3: 2, 4: 2, 5: 2, 6: 2}

# 이름 노출 — 레지스트리 표면 밖 로스터명(sentinel 마스킹). 프로즈에 실제로 등장한다.
ROSTER_DISPLAY_KO = "유지"
ROSTER_SURFACE = "Yuji"

# 글로서리 교정 표기(기존 음차 "스쿠나"의 부분문자열이 아니어야 갱신을 실측할 수 있다).
CORRECTED_DISPLAY_KO = "정정표기"

SYNOPSIS_TEXT = f"Sukuna speaks and {ROSTER_SURFACE} reacts."
SUMMARY_TITLE = "Sukuna speaks"
SUMMARY_DESCRIPTION = f"The curse addresses {ROSTER_SURFACE} directly."
_PLOT_QUOTE = "Nothing spoilery here"

# ── 능력정리(3열 고정) ─────────────────────────────────────────
ABILITY_NAMED = "Malevolent Shrine"
ABILITY_UNDESCRIBED = "Dismantle"  # 근거 없는 설명 = 빈칸 유지(행 보존)
# 능력 사용자 = 작중 이름(추출 전용 슬롯). 코드가 민팅한 참조가 ENTITY_CHARACTER와 같은 키다.
ABILITY_USER = "Sukuna"

# ── 삽입곡(2곡 — 승인 1·fallback 1) ──────────────────────────────────
# 등장 경계를 갈라 둔다: 링크 상태 변경의 재물질화 반경("06 × N ≥ 곡 등장 경계")이 **경계 1 뷰를
# 건드리지 않는다**는 것이 그 규칙의 판별력이고, 두 곡이 같은 회차면 그 축이 축퇴한다.
ED_EPISODE = 1
OP_EPISODE = 2
# 이 시나리오 작품의 삽입곡 원천 선언 — 위키 음악 카탈로그 축.
MUSIC_SOURCE = MUSIC_SOURCE_WIKI_CATALOG
# 삽입곡 delta의 fold 키 = 블록 스코프 주제 키 — 주제어는 그 블록이 지정한 곡명 필드에서
# 나오고 슬러그는 레지스트리 정규화 유틸을 탄다("Lost in Paradise" → `lost-in-paradise`).
FOLD_KEY_ED = f"{ANIME}:{BLOCK_MUSIC}:lost-in-paradise"
FOLD_KEY_OP = f"{ANIME}:{BLOCK_MUSIC}:kaikai-kitan"
# 이 카탈로그는 페이크라 곡 행의 delta_id가 실 delta 행과 대응할 필요가 없다 — 재물질화 반경은
# (블록, 곡 등장 경계) 축으로 서고 이 값은 트리거 멱등 키로만 소비된다. 형태만 실물과 같게 두려고
# 본문 해시 자리에 픽스처 표지를 박는다(실 본문에서 뜬 해시가 아니라는 뜻이 이름에 드러나게).
FIXTURE_SONG_BODY_HASH = "fixture-song-body"

SONG_ED = SongRef(
    anime_id=ANIME,
    song_key="ed1",
    title="Lost in Paradise",
    artist="ALI",
    delta_id=delta_id_for(ANIME, ED_EPISODE, BLOCK_MUSIC, FOLD_KEY_ED, FIXTURE_SONG_BODY_HASH),
    episode=ED_EPISODE,
)
SONG_OP = SongRef(
    anime_id=ANIME,
    song_key="op1",
    title="Kaikai Kitan",
    artist="Eve",
    # 첫 등장 회차의 delta — 이후 회차가 같은 fold 키로 새 버전을 쌓아도 재물질화 반경의 축은 첫 등장이다.
    delta_id=delta_id_for(ANIME, OP_EPISODE, BLOCK_MUSIC, FOLD_KEY_OP, FIXTURE_SONG_BODY_HASH),
    episode=OP_EPISODE,
)

VIDEO_OFFICIAL = "op1-official"
VIDEO_COVER = "op1-cover"
MANUAL_SPOTIFY_TRACK = "op1manualtrack"
MANUAL_SPOTIFY_URL = f"https://open.spotify.com/track/{MANUAL_SPOTIFY_TRACK}"

# 재검증 기한을 넘기는 시간 전진(초). YouTube 임계 21일 < 25일 < Spotify 임계 30일 — 한 플랫폼만
# due로 만든다(미배선 플랫폼의 due가 섞이면 "사멸 1건"이 아니라 "미검증 다수"가 관측된다).
REVALIDATE_ADVANCE_SECONDS = 25 * 24 * 3600

# 회차명 수기 교정(계약 ④) — ko 축·회차 2.
CORRECTED_EPISODE = 2
CORRECTED_EPISODE_TITLE_KO = "고쳐 쓴 2화 제목"


# ── 라이브 저장소 ────────────────────────────────────────────────────
def create_scenario_database(dsn: str) -> str:
    """시나리오 전용 신규 DB 생성 + `migrations/` 전량 적용. 반환 = 그 DB의 DSN."""
    import psycopg
    from psycopg.conninfo import conninfo_to_dict, make_conninfo

    info = conninfo_to_dict(dsn)
    admin = make_conninfo(**{**info, "dbname": _ADMIN_DATABASE})
    with psycopg.connect(admin, autocommit=True) as conn, conn.cursor() as cur:
        cur.execute(f'DROP DATABASE IF EXISTS "{SCENARIO_DATABASE}" WITH (FORCE)')
        cur.execute(f'CREATE DATABASE "{SCENARIO_DATABASE}"')

    target = make_conninfo(**{**info, "dbname": SCENARIO_DATABASE})
    with psycopg.connect(target, autocommit=True) as conn, conn.cursor() as cur:
        for path in migration_files():
            cur.execute(path.read_text(encoding="utf-8"))
    return target


def drop_scenario_database(dsn: str) -> None:
    import psycopg
    from psycopg.conninfo import conninfo_to_dict, make_conninfo

    info = conninfo_to_dict(dsn)
    admin = make_conninfo(**{**info, "dbname": _ADMIN_DATABASE})
    with psycopg.connect(admin, autocommit=True) as conn, conn.cursor() as cur:
        cur.execute(f'DROP DATABASE IF EXISTS "{SCENARIO_DATABASE}" WITH (FORCE)')


def seed_onboarding_config(dsn: str, config: OnboardingConfig, *, actor_name: str = "기능검증") -> None:
    """`onboarding_config` 행 적재 — 어드민 온보딩 폼이 부르는 **등록 계약 함수를 그대로** 부른다."""
    import json

    import psycopg

    media_ids = [
        {"season": entry.season, "media_id": entry.media_id} for entry in config.anilist_media_ids
    ]
    with psycopg.connect(dsn, autocommit=True) as conn, conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_onboarding_config("
            "%s::bigint, %s::text, %s::text[], %s::jsonb, %s::bigint, %s::jsonb, %s::text, %s::text)",
            (
                config.anime_id,
                config.wiki_entrypoint,
                list(config.block_selection),
                json.dumps(media_ids),
                config.tmdb_series_id,
                json.dumps(dict(config.source_toggles)),
                config.music_source,
                actor_name,
            ),
        )


def enqueue_review_command(
    dsn: str,
    command_id: uuid.UUID,
    *,
    command_type: str,
    target_key: dict[str, Any],
    correction: dict[str, Any] | None = None,
) -> uuid.UUID:
    """`review_command` 행 적재(어드민 판정 명령의 실 원본 테이블 — 0022).

    `contract.enqueue_review_command`(0023)를 쓰지 않는 이유는 구조 E2E와 같다: 그 함수는 target_key로
    anime_id를 역산하는데 파이프라인 소유 저장이 전부 인메모리(Phase B)라 역산 대상 행이 0이고,
    command_id를 자체 발급해 소화 순서(`ORDER BY command_id`)를 고정할 수 없다. 계약 함수 자체의
    라이브 검증은 `tests/contract/test_pg_conformance.py` 소관이다.
    """
    import psycopg
    from psycopg.types.json import Jsonb

    with psycopg.connect(dsn, autocommit=True) as conn, conn.cursor() as cur:
        cur.execute(
            "INSERT INTO review_command(command_id, anime_id, command_type, target_key, correction,"
            " actor_name, created_at) VALUES (%s, %s, %s, %s, %s, %s, now())",
            (
                str(command_id),
                ANIME,
                command_type,
                Jsonb(target_key),
                Jsonb(correction) if correction is not None else None,
                "기능검증",
            ),
        )
    return command_id


def query(dsn: str, sql: str, args: Sequence[Any] = ()) -> list[tuple]:
    """단발 조회(라이브 영속 실측용)."""
    import psycopg

    with psycopg.connect(dsn, autocommit=True) as conn, conn.cursor() as cur:
        cur.execute(sql, list(args))
        return cur.fetchall()


# ── 성장하는 소스(Fandom 축 + TMDB 메타) ──────────────────────────────
def _episode_page(ordinal: int) -> dict[str, Any]:
    return {
        "title": f"Episode {ordinal}",
        "raw_number": ordinal,
        "season": SEASON_OF[ordinal],
        "air_date": None,
        "is_redirect": False,
        "revision": f"impl-r{ordinal}",
    }


def growing_transport(ordinals: Sequence[int]) -> FakeTransport:
    transport = FakeTransport(
        responses={
            "episodes_category": {"pages": []},
            "allpages": {"pages": []},
            "profile": {"headings": ["Plot", "Summary"]},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        plots={},
    )
    for ordinal in ordinals:
        add_episode(transport, ordinal)
    return transport


def add_episode(transport: FakeTransport, ordinal: int) -> None:
    """소스에 회차 1건 추가 — 다음 잡의 `discover_episodes`가 이 회차를 새로 본다."""
    page = _episode_page(ordinal)
    transport.responses["episodes_category"]["pages"].append(page)
    transport.responses["allpages"]["pages"].append(page)
    transport.plots[ordinal] = (f"Episode {ordinal} plot. {_PLOT_QUOTE}.", page["revision"])


def tmdb_episode(ordinal: int) -> dict[str, Any]:
    """TMDB 회차 1건 — 축과 **EN 제목 정규화**로 결합된다(방영일 미보유 픽스처)."""
    return {
        "title_en": f"Episode {ordinal}",
        "title_ko": f"{ordinal}화 한국어 제목",
        "air_date": None,
        "season": SEASON_OF[ordinal],
        "number": ordinal,
        "revision": f"tmdb-r{ordinal}",
    }


def build_meta_sources(ordinals: Sequence[int]) -> tuple[FakeTransport, FakeTransport]:
    """(TMDB, AniList) 픽스처 트랜스포트 — KO 작품명은 **미확보로 시작**한다(케이스 31 폴백 경로)."""
    tmdb = FakeTransport(
        responses={
            "tmdb_episodes": {"episodes": [tmdb_episode(n) for n in ordinals]},
            # `title_ko=None` = ko-KR 작품명 미확보(비차단) — 진입점 후보 체인이 romaji로 떨어진다.
            "tmdb_show": {"title_ko": None, "revision": "tmdb-show-r1"},
        }
    )
    anilist = FakeTransport(
        responses={
            "anilist_characters": {"characters": []},
            "anilist_titles": {
                "title": {
                    "native": TITLE_NATIVE,
                    "romaji": TITLE_ROMAJI,
                    "english": TITLE_ENGLISH,
                },
                "revision": "anilist-r1",
            },
        }
    )
    return tmdb, anilist


# ── 블록×회차 라우팅 추출 fake ────────────────────────────────────────
_BLOCK_PATTERN = re.compile(r"\[블록\]\s*(\S+)")
_ORDINAL_PATTERN = re.compile(r"Episode (\d+) plot")


def _block_of(user: str) -> str:
    match = _BLOCK_PATTERN.search(user)
    if match is None:  # 프롬프트 형식이 바뀌면 조용히 한 블록으로 몰리지 않게 명시 실패(조용한 성공 금지).
        msg = "추출 user 프롬프트에서 블록을 읽지 못했다 — 픽스처 라우팅 결손"
        raise KeyError(msg)
    return match.group(1)


def _ordinal_of(user: str) -> int:
    match = _ORDINAL_PATTERN.search(user)
    if match is None:
        msg = "추출 user 프롬프트에서 회차를 읽지 못했다 — 픽스처 라우팅 결손"
        raise KeyError(msg)
    return int(match.group(1))


def _summary_response(_ordinal: int) -> str:
    return extraction_json(
        deltas=[
            raw_delta(
                entity_kind="character",
                name="Sukuna",
                payload={
                    "synopsisText": SYNOPSIS_TEXT,
                    "summaryBase": [
                        {"title": SUMMARY_TITLE, "description": SUMMARY_DESCRIPTION}
                    ],
                },
                citations=[cite(2, _PLOT_QUOTE)],
                block=BLOCK_SUMMARY,
            )
        ],
        reasoning_citations=[cite(2, _PLOT_QUOTE)],
    )


def _ability_response(_ordinal: int) -> str:
    """능력정리 delta — 사용자는 **작중 이름**으로 낸다(코드가 민팅해 참조로 치환한다).

    근거 없는 설명은 빈칸으로 실어 보낸다(행 유지 규칙의 관측점 — 모델 지식으로 채우지 않는다).
    """
    return extraction_json(
        deltas=[
            raw_delta(
                entity_kind="ability",
                name=ABILITY_NAMED,
                payload={
                    "rows": [
                        {
                            "user": ABILITY_USER,
                            "ability": ABILITY_NAMED,
                            "description": "Domain of endless slashes.",
                        },
                        {
                            "user": ABILITY_USER,
                            "ability": ABILITY_UNDESCRIBED,
                            "description": "",
                        },
                    ]
                },
                citations=[cite(2, _PLOT_QUOTE)],
                block=BLOCK_ABILITY,
            )
        ],
        reasoning_citations=[cite(2, _PLOT_QUOTE)],
    )


def _music_response(ordinal: int) -> str:
    """삽입곡 delta — 회차 1은 ED, 회차 2 이상은 OP(서로 다른 fold 키라 경계별 노출 곡이 갈린다)."""
    if ordinal < OP_EPISODE:
        name, item = "Ending Theme", {
            "title": SONG_ED.title,
            "artist": SONG_ED.artist,
            "summaryDescription": "Season 1 ending",
            "type": "ED",
            "description": "Ending theme song.",
        }
    else:
        name, item = "Opening Theme", {
            "title": SONG_OP.title,
            "artist": SONG_OP.artist,
            "summaryDescription": "Season 1 opening",
            "type": "OP",
            "description": "Opening theme song.",
        }
    return extraction_json(
        deltas=[
            raw_delta(
                entity_kind="setting",
                name=name,
                payload={"music": [item]},
                citations=[cite(2, _PLOT_QUOTE)],
                block=BLOCK_MUSIC,
            )
        ],
        reasoning_citations=[cite(2, _PLOT_QUOTE)],
    )


_BLOCK_RESPONSES = {
    BLOCK_SUMMARY: _summary_response,
    BLOCK_ABILITY: _ability_response,
    BLOCK_MUSIC: _music_response,
}


@dataclass
class BlockRoutingExtractionClient:
    """`StructuredExtractionClient` fake — **블록×회차 라우팅**(순차 응답 큐로는 3블록을 못 덮는다).

    큐 방식(`FakeStructuredClient`)은 (회차×블록) 호출 순서에 응답이 종속돼, 블록마다 다른 view core를
    요구하는 이 시나리오에서는 계약 스키마 불통과(격리)로 떨어진다. 라우팅 축은 실 프롬프트가 싣는
    `[블록]` 헤더와 줄거리 줄이다(`pipeline.extract.call._build_user`).
    """

    calls: list[tuple[str, int]] = field(default_factory=list)

    def complete_structured(self, *, model: str, system: str, user: str, schema, purpose: str = "") -> str:
        block = _block_of(user)
        ordinal = _ordinal_of(user)
        self.calls.append((block, ordinal))
        builder = _BLOCK_RESPONSES.get(block)
        if builder is None:
            msg = f"추출 픽스처 미등록 블록: {block}"
            raise KeyError(msg)
        return builder(ordinal)


# ── 링크 소스 픽스처 ─────────────────────────────────────────────────
def build_youtube_source() -> FakeYoutubeSource:
    """OP 곡만 후보 2건(원곡·커버) — ED 곡은 응답 0이라 항상 fallback 검색 URL로 남는다.

    후보 둘의 신호가 갈려야 결정론 점수제의 순위가 판별력을 갖는다: 원곡은 완전일치+음악 카테고리+
    licensed+topic 채널, 커버는 부분 포함 + 감점 토큰(cover)이다.
    """
    return FakeYoutubeSource(
        responses={
            SONG_OP.query: [
                YoutubeCandidate(
                    video_id=VIDEO_OFFICIAL, title="Kaikai Kitan", channel_title="Eve - Topic"
                ),
                YoutubeCandidate(
                    video_id=VIDEO_COVER,
                    title="Kaikai Kitan (Cover)",
                    channel_title="Someone Sings",
                ),
            ]
        },
        details={
            VIDEO_OFFICIAL: YoutubeVideoDetail(
                video_id=VIDEO_OFFICIAL,
                category_id="10",
                licensed_content=True,
                channel_title="Eve - Topic",
            ),
            VIDEO_COVER: YoutubeVideoDetail(
                video_id=VIDEO_COVER,
                category_id="22",
                licensed_content=False,
                channel_title="Someone Sings",
            ),
        },
    )


def _subtitle_lines(ordinal: int) -> tuple[str, ...]:
    return (
        f"Sukuna speaks in episode {ordinal}.",
        f"{ROSTER_SURFACE} reacts to the curse in episode {ordinal}.",
    )


def build_feature_deps(clock: MutableClock) -> tuple[PipelineDeps, dict[str, Any]]:
    """시나리오 의존 — mini E2E 기판 위에 3블록 추출·성장 소스·메타·링크 픽스처를 얹는다."""
    deps, handles = build_e2e_deps(
        blocks=BLOCKS, langs=LANGS, clock=clock, extraction=BlockRoutingExtractionClient()
    )
    transport = growing_transport(ONBOARDING_EPISODES)
    tmdb_fake, anilist_fake = build_meta_sources(ONBOARDING_EPISODES)
    roster_source = FakeRosterSource(
        by_entrypoint={
            # 진입점 문자열별 성패 — 후보 체인(KO→romaji→english)의 순서를 실제로 가르는 유일한 축.
            TITLE_KO: roster(
                RosterEntry(display_ko=ROSTER_DISPLAY_KO, original_readings=(ROSTER_SURFACE,))
            ),
            TITLE_ROMAJI: roster(
                RosterEntry(display_ko=ROSTER_DISPLAY_KO, original_readings=(ROSTER_SURFACE,))
            ),
        }
    )
    youtube = build_youtube_source()
    sources = PipelineSources(
        fandom=FandomAdapter(transport, backoff=no_sleep()),
        subtitle=FakeSubtitleSource(docs={n: subtitle_doc(_subtitle_lines(n)) for n in range(1, 9)}),
        roster=roster_source,
        tmdb=TmdbAdapter(tmdb_fake, backoff=no_sleep()),
        anilist=AniListAdapter(anilist_fake, backoff=no_sleep()),
        youtube=youtube,
        # Spotify 어댑터는 **미배선**(플랫폼 토글) — 수기 입력은 어댑터 없이도 성립한다(URL 파싱만).
        song_catalog=FakeSongCatalog({ANIME: (SONG_ED, SONG_OP)}),
    )
    deps = replace(
        deps,
        sources=sources,
        settings=replace(deps.settings, music_source=MUSIC_SOURCE, song_link=song_link_config()),
    )
    handles.update(
        {
            "transport": transport,
            "tmdb": tmdb_fake,
            "anilist": anilist_fake,
            "roster": roster_source,
            "youtube": youtube,
            "extraction": handles["llm"].extraction,
        }
    )
    return deps, handles


# ── 잡 실행 기록 ─────────────────────────────────────────────────────
@dataclass
class JobRun:
    """잡 1회 실행의 관측 전량 — 종료 결과·마커·뷰 스냅샷·장부·LLM 콜 증분."""

    label: str
    exit: ExitOutcome
    sink: CollectingAlertSink
    views: dict[tuple[int, int, str, str], Any]
    links: dict[uuid.UUID, Any]
    # 그 잡 종료 시점의 `anime_meta`·`anime_meta_episode` 스냅샷(수집·교정의 전후 대조 축).
    anime_meta: Any
    episode_meta: dict[int, Any]
    full_sweep_reasons: tuple[str, ...]
    ledger_changed: tuple[tuple[str, str, int], ...]
    ledger_components: tuple[tuple[str, str, int | None], ...]
    # 이 잡이 실제로 지출한 상위 추론 티어 콜(뷰층 하네스 심판) · 번역 콜.
    judge_calls: int = 0
    localize_calls: int = 0

    @property
    def traces(self) -> dict[str, NodeTrace]:
        run = self.exit.run
        return {} if run is None else {t.node: t for t in run.traces}

    @property
    def digested(self) -> tuple[str, ...]:
        run = self.exit.run
        return () if run is None else tuple(run.digested_commands)

    @property
    def run_modes(self) -> tuple[str, ...]:
        run = self.exit.run
        return () if run is None else tuple(run.run_modes)

    def marker_details(self, kind) -> list[str]:
        return [m.detail for m in self.sink.of_kind(kind)]

    def view(self, boundary_n: int, lang: str, block: str):
        return self.views[(ANIME, boundary_n, lang, block)]


@dataclass
class Scenario:
    """시나리오 산출 — 잡 시퀀스 기록 + 라이브 DSN + 인메모리 스토어·뷰 핸들."""

    dsn: str
    store: PostgresJobStore
    deps: PipelineDeps
    handles: dict[str, Any]
    clock: MutableClock
    runs: dict[str, JobRun] = field(default_factory=dict)
    commands: dict[str, uuid.UUID] = field(default_factory=dict)
    views: dict[tuple[int, int, str, str], Any] = field(default_factory=dict)
    link_ids: dict[str, uuid.UUID] = field(default_factory=dict)

    def run(self, label: str) -> JobRun:
        return self.runs[label]

    def probe_assembly(self) -> PipelineAssembly:
        """시퀀스 종료 상태를 그대로 읽는 조립(프로브용) — 저장소·뷰를 공유하되 잡은 돌리지 않는다."""
        assembly = build_pipeline(self.deps)
        assembly.view_repository.view_store = InMemoryViewStore(views=self.views)
        return assembly


def probe_prefix_hash(assembly: PipelineAssembly, key) -> str:
    """후보 뷰의 무LLM 프리픽스 입력 해시 — **러너가 쓰는 그 산식**(프로브 전용 진입).

    상수(프롬프트 버전·모델 정체성)를 프로브가 복제하면 값이 실물과 갈려 프로브 자체가 거짓이 된다.
    그래서 조립이 이미 쥔 산식(`RematerializingMaterializeNode._prefix_hash`)을 그대로 부른다. 그 산식은
    받아들이는 값 목록(지금 정의[, v1.2.0 정의])을 내므로, 프로브는 **지금 정의** 값만 본다.
    """
    from pipeline.materialize.input_hash import RematCandidate

    return assembly.nodes[MATERIALIZE]._prefix_hash(RematCandidate(key=key, trigger_delta_id=""))[0]


def _command_id(index: int) -> uuid.UUID:
    """결정적 command_id(소화 순서는 `ORDER BY command_id`)."""
    return uuid.UUID(int=0xFEED0000 + index)


def _key(boundary_n: int, lang: str, block: str) -> tuple[int, int, str, str]:
    return (ANIME, boundary_n, lang, block)


def run_feature_scenario(dsn: str, config_path: str) -> Scenario:
    """신규 구현부를 잇는 6잡 시퀀스를 한 번 완주시킨다(삽입곡 원천 구성 전제 아래).

    잡① 온보딩(메타 수집·KO 미확보 폴백·링크 수집) → 잡② 증분(신규 회차 + KO 작품명 확보) →
    잡③ 검수 소화 3종(승인·반려·수기) → 잡④ 재검증(사멸 → fallback 복귀) → 잡⑤ 회차명 수기 교정
    소화 → 잡⑥ 글로서리 표기 교정 소화(프로즈 영향).
    """
    return _run_scenario(dsn, config_path)


def _seed_song_assets(deps: PipelineDeps) -> None:
    """작품 곡 자산을 앉힌다 — 위키 음악 카탈로그 수집이 남겼을 행의 자리다.

    06 블록 delta는 LLM 추출이 아니라 이 자산 표에서 결정론 경로로 나온다(원천이 선언된 작품에서는
    그 블록이 추출 대상에서 빠진다). 이 기판의 fake 위키는 음악 표를 내지 않으므로, 그 수집이
    끝난 상태를 여기서 만든다 — 이 시나리오가 보는 것은 링크 매칭·프로젝션이지 표 파싱이 아니다.

    두 곡 모두 첫 등장부터 마지막 회차까지 방영 범위로 둔다 — 06 뷰는 그 회차가 범위에 든 곡만 실으므로,
    링크 승인·소멸의 재물질화 반경(첫 등장 ~ 마지막 회차)과 두 곡이 한 뷰에 나란히 실리는 장면이 성립한다.
    """
    last = max(ALL_EPISODES)
    for song, kind in ((SONG_ED, SONG_KIND_ENDING), (SONG_OP, SONG_KIND_OPENING)):
        deps.stores.collect.upsert_song(
            AnimeSong(
                anime_id=ANIME,
                kind=kind,
                title=song.title,
                artist=song.artist,
                span=EpisodeSpan(song.episode, last),
                episode_range=f"{song.episode}-{last}",
                provenance=SONG_SOURCE_COLLECTED,
            )
        )


def _run_scenario(dsn: str, config_path: str) -> Scenario:
    target_dsn = create_scenario_database(dsn)
    seed_onboarding_config(
        target_dsn,
        OnboardingConfig(
            anime_id=ANIME,
            wiki_entrypoint=WIKI_ENTRYPOINT,
            block_selection=tuple(block.value for block in BLOCKS),
            anilist_media_ids=(SeasonMediaId(season=1, media_id=ANILIST_MEDIA_ID),),
            # 삽입곡 원천 선언 — 가드는 이 값이 `none`이 아닌 작품만 06 블록 선택으로 본다.
            music_source=MUSIC_SOURCE,
        ),
    )
    store = PostgresJobStore(target_dsn)
    clock = MutableClock()
    deps, handles = build_feature_deps(clock)
    _seed_song_assets(deps)
    scenario = Scenario(
        dsn=target_dsn, store=store, deps=deps, handles=handles, clock=clock
    )
    id_gen = seq_id_gen()
    llm = handles["llm"]

    def _tag_calls(tag: str) -> int:
        return sum(1 for _model, system, _user in llm.calls if tag in system)

    def _run(label: str, job_type: str) -> JobRun:
        assembly: PipelineAssembly = build_pipeline(deps)
        assembly.view_repository.view_store = InMemoryViewStore(views=scenario.views)
        sink = CollectingAlertSink()
        judge_before = _tag_calls(TAG_HARNESS_VIEW)
        localize_before = _tag_calls(TAG_LOCALIZE)
        orchestration = OrchestrationDeps(
            store=store,
            nodes=assembly.nodes,
            digesters=assembly.digesters,
            alert_sink=sink,
            clock=clock,
            id_gen=id_gen,
            config_path=config_path,
            profile="default",
            # 케이스 35 — due 링크 재검증 진입 채널(증분 잡 실행 모드).
            run_modes=assembly.run_modes,
        )
        outcome = submit_and_run(
            orchestration, ["--job-type", job_type, "--anime-id", str(ANIME)], {}
        )
        run = JobRun(
            label=label,
            exit=outcome,
            sink=sink,
            views=copy.deepcopy(scenario.views),
            links={row.link_id: row for row in handles["song_store"].links(ANIME)},
            anime_meta=handles["stores"].collect.get_anime_meta(ANIME),
            episode_meta={
                n: handles["stores"].collect.get_anime_meta_episode(ANIME, n) for n in ALL_EPISODES
            },
            full_sweep_reasons=tuple(assembly.ledger.full_sweep_reasons),
            ledger_changed=tuple(
                (c.delta_id, c.block, c.source_episode) for c in assembly.ledger.changed
            ),
            ledger_components=tuple(
                (c.kind, c.entity_id, c.episode) for c in assembly.ledger.changed_sources
            ),
            judge_calls=_tag_calls(TAG_HARNESS_VIEW) - judge_before,
            localize_calls=_tag_calls(TAG_LOCALIZE) - localize_before,
        )
        scenario.runs[label] = run
        clock.advance(60)  # 잡 경계 — 단계 상태 갱신 시각이 잡별로 단조 증가하게.
        return run

    # ── 잡① 온보딩 — 메타 수집(KO 미확보)·유도 체인·링크 수집 ────────
    _run("job1_onboarding", "onboarding")

    # 신규 회차 유입 + TMDB가 이번엔 KO 작품명을 준다(체인 1순위가 KO로 바뀌는 축).
    for ordinal in INCREMENT_EPISODES:
        add_episode(handles["transport"], ordinal)
        handles["tmdb"].responses["tmdb_episodes"]["episodes"].append(tmdb_episode(ordinal))
    handles["tmdb"].responses["tmdb_show"]["title_ko"] = TITLE_KO
    _run("job2_incremental", "incremental")

    # ── 잡③ 검수 소화 3종 — 승인·반려·수기 입력 ──────────────────────
    links = {row.external_id: row for row in handles["song_store"].links(ANIME)}
    scenario.link_ids["youtube_official"] = links[VIDEO_OFFICIAL].link_id
    scenario.link_ids["youtube_cover"] = links[VIDEO_COVER].link_id
    scenario.commands["link_confirm"] = enqueue_review_command(
        target_dsn,
        _command_id(1),
        command_type="song_link_confirm",
        target_key={"link_id": str(links[VIDEO_OFFICIAL].link_id)},
    )
    scenario.commands["link_reject"] = enqueue_review_command(
        target_dsn,
        _command_id(2),
        command_type="song_link_reject",
        target_key={"link_id": str(links[VIDEO_COVER].link_id)},
    )
    # 수기 입력 — 어댑터 미배선 플랫폼(Spotify)에도 사람이 URL을 넣을 수 있다(플랫폼 독립).
    scenario.commands["link_manual"] = enqueue_review_command(
        target_dsn,
        _command_id(3),
        command_type="song_link_confirm",
        target_key={"anime_id": ANIME, "song_key": SONG_OP.song_key, "platform": "spotify"},
        correction={"url": MANUAL_SPOTIFY_URL},
    )
    _run("job3_link_review", "incremental")

    # ── 잡④ 재검증 — 승인 영상이 삭제·비공개되어 사멸(식별자 파기) ────
    clock.advance(REVALIDATE_ADVANCE_SECONDS)  # YouTube 임계 초과(Spotify 임계 미만)
    handles["youtube"].details.clear()  # 영상 삭제·비공개(응답 부재 = 사멸 신호)
    handles["youtube"].responses.clear()  # 재수집이 죽은 영상을 곧바로 되살리지 않게
    _run("job4_revalidate", "incremental")

    # ── 잡⑤ 회차명 수기 교정 소화(데이터-only 축) ────────────────────
    scenario.handles["stores"].collect.correct_anime_meta(
        ANIME,
        "episode_title_ko",
        CORRECTED_EPISODE_TITLE_KO,
        episode_ordinal=CORRECTED_EPISODE,
        at=clock(),
    )
    _run("job5_episode_title_correction", "incremental")

    # ── 잡⑥ 글로서리 표기 교정 소화(프로즈 영향 축) ──────────────────
    scenario.commands["glossary_correct"] = enqueue_review_command(
        target_dsn,
        _command_id(4),
        command_type="glossary_correct",
        target_key={"entity_id": ENTITY_CHARACTER, "lang": "ko"},
        correction={"display_ko": CORRECTED_DISPLAY_KO},
    )
    _run("job6_glossary_correction", "incremental")
    return scenario


# 재노출(테스트가 전제 검사를 같은 이름으로 쓴다 — 구조 E2E와 같은 전제·같은 skip 사유).
__all__ = [
    "drop_scenario_database",
    "live_precondition",
    "probe_prefix_hash",
    "run_feature_scenario",
]
