"""구조 E2E 기판 — **라이브 오케스트레이션 영속** + 인메모리 파이프라인 스토어(A-3).

mini E2E(`assembly_support` — 단일 잡 전 노드 완주)의 확장이다. 다른 점 셋:

  1. 잡 상태·단계 상태·명령은 **실 PostgreSQL**(`orchestration.store_pg.PostgresJobStore`)에 영속한다
     — 신규 데이터베이스에 `migrations/` 전량(0001~0028)을 순차 적용한 위에서 돈다.
  2. 진입 표면이 러너가 아니라 **라이프사이클**(`orchestration.lifecycle.submit_and_run`)이다 —
     파라미터 파싱·의미 검증(온보딩 config·증분 시작점 산출)·config 로드·동시성 전환까지 탄다.
  3. 한 작품에 **잡을 여러 번** 돌린다(온보딩 → 증분 → 명령 소화 → 케이스 18 → 정책 강화).

실 LLM 0·실 HTTP 0은 그대로다(LLM·추출·임베딩·소스는 전부 페이크).

**등가성 한계(의도적·프로덕션과 다른 지점)**

  - 파이프라인 소유 테이블(delta·후보·정책·글로서리·뷰 등)은 PG 어댑터가 아직 없다(Phase B). 그래서
    파이프라인 스토어는 인메모리이고, **한 프로세스 안에서 잡 사이에 공유**한다 — 프로덕션의
    "잡당 프로세스 + PG 영속"의 등가물이다. 노드·소화기·재물질화 장부는 잡마다 새로 조립해
    (`build_pipeline` 재호출) 잡당 프로세스를 흉내내고, 저장소만 이어 붙인다.
  - `materialized_view` 등가물 = `MaterializeRepositoryBridge.views` dict를 잡 사이에 **같은 객체로**
    물려준다(새 조립이 빈 뷰 테이블로 시작하면 다중 잡 시퀀스 자체가 성립하지 않는다).
  - `ExtractDeltaPort.dedup_index`(promote 멱등 색인)는 조립 스코프라 잡 경계에서 소실된다 —
    PG 치환 시 `(anime_id, dedup_key)` 유니크 인덱스가 그 자리를 받는다(store_bridge docstring).
  - `onboarding_config`는 실 테이블(0025)을 탄다. 행은 어드민 온보딩 폼이 부르는 **등록 계약 함수를
    그대로** 통과해 들어간다(`seed_onboarding_config`) — 폼 호출자만 대역이다.
  - 잡 설정은 `models`·`thresholds`만 실 config 파일에서 로드한다(`builders.write_config`). 노드가 쓰는
    운영 파라미터(process·materialize·subtitle)는 `build_e2e_deps`의 파이썬 픽스처다 — "config 로드까지
    탄다"는 그 두 절까지만 참이다.
  - 격리율 전환 임계는 1.0으로 돌린다(배포 기본 프로파일은 0.2). 이 시퀀스가 전 잡 succeeded인 것은
    그 조건부다 — 기본 프로파일에서의 전환 판정은 `test_runner.py`가 픽스처 노드로 덮는다.

**실행 전제**: 이 스위트는 DSN 인스턴스에 ⓐ pgvector(0011이 `CREATE EXTENSION vector`) ⓑ 관리 DB
(`postgres`) 접속 + CREATEDB를 요구한다 — 기존 `-m pg` 스위트가 요구한 적 없는 전제라 미충족을 에러가
아니라 **명시 skip**으로 환산한다(`live_precondition`). 시나리오 DB 이름은 고정이라 **같은 스위트를
동시에 두 번 돌릴 수 없다**(뒤 세션이 앞 세션 DB를 FORCE 드롭한다) — 레포의 기존 `-m pg` 관례(배타적
접근 전제)와 같은 계열이고, 고정 이름이라 직렬 재실행은 앞 실행의 잔여를 스스로 청소한다.
"""

from __future__ import annotations

import copy
import pathlib
import uuid
from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING, Any

from adapters.fandom import FandomAdapter
from observability.trace import CollectingAlertSink
from orchestration.lifecycle import OrchestrationDeps, submit_and_run
from orchestration.store import OnboardingConfig, SeasonMediaId
from orchestration.store_pg import PostgresJobStore
from pipeline.assembly import PipelineSources, build_pipeline
from pipeline.process.ports import RosterEntry
from pipeline.store_bridge import InMemoryViewStore

from tests.support.assembly_support import E2E_ANIME, E2E_BLOCK, E2E_ENTITY, build_e2e_deps
from tests.support.builders import MutableClock, seq_id_gen
from tests.support.extract_builders import FakeStructuredClient, cite, extraction_json, raw_delta
from tests.support.process_builders import FakeRosterSource, roster
from tests.support.subtitle_support import FakeSubtitleSource, subtitle_doc
from tests.support.wiki_fixtures import anilist_transport, no_sleep, tmdb_transport

if TYPE_CHECKING:
    from collections.abc import Sequence

    from orchestration.lifecycle import ExitOutcome
    from orchestration.runner import NodeTrace
    from pipeline.assembly import PipelineAssembly, PipelineDeps

# ── 시나리오 상수 ────────────────────────────────────────────────────
A3_ANIME = E2E_ANIME
A3_BLOCK = E2E_BLOCK
A3_ENTITY = E2E_ENTITY
A3_TITLE_ENTRYPOINT = "jujutsukaisen.fandom.com"  # onboarding_config 위키(Fandom) 호스트
A3_ANILIST_MEDIA_ID = 113415  # 등록 필수 재료 — 자막·캐릭터 이미지 축의 검색 키
# 수집 메타 — ko.wikipedia 로스터 진입점 후보 체인(KO→romaji)의 원천.
A3_TITLE_KO = "주술회전"
A3_TITLE_ROMAJI = "Jujutsu Kaisen"

SCENARIO_DATABASE = "yris_a3_structural_e2e"
_ADMIN_DATABASE = "postgres"  # 시나리오 DB를 만들고 지우기 위해 접속하는 관리 DB
_REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
MIGRATIONS_DIR = _REPO_ROOT / "migrations"

ONBOARDING_EPISODES = (1, 2, 3)  # 잡① 시점의 소스 발견 집합
INCREMENT_EPISODES = (4, 5, 6)  # 잡② 직전 유입되는 신규 회차

# 시즌 경계는 **잡① 구간 안**에 둔다 — 단일 시즌이면 `in_season_no == 통산 회차`가 되어 뷰 축
# 스탬프(`epNum` = 시즌 내 표시 회차)가 통산 회차와 구분되지 않는다(두 축 혼동 회귀가 무증상).
SEASON_OF: dict[int, int] = {1: 1, 2: 1, 3: 2, 4: 2, 5: 2, 6: 2}
# 시즌 내 오름차순 순위(축 정규화가 산출하는 값 — 통산 회차와 다른 것이 이 픽스처의 요점).
IN_SEASON_NO: dict[int, int] = {1: 1, 2: 2, 3: 1, 4: 2, 5: 3, 6: 4}

# 레지스트리 표면 **밖** 로스터 이름 — reveal 근거가 없어 sentinel(전 회차 마스킹)로 자동 활성된다.
# 로마자 병기가 뷰 프로즈에 실제로 등장하므로 gate①이 `[???]`로 치환한다(게이팅 회귀 금지 관측점).
ROSTER_DISPLAY_KO = "유지"
ROSTER_SURFACE = "Yuji"
# 잡⑤(로스터 2차 확보)에서 **뒤늦게** 등장하는 이름 — 이미 물질화된 뷰까지 마스킹이 닿아야 한다.
LATE_ROSTER_DISPLAY_KO = "메구미"
LATE_ROSTER_SURFACE = "Megumi"

# glossary_correct 교정 표기 — 기존 음차("스쿠나")의 부분문자열이 아니어야 갱신을 실측할 수 있다.
CORRECTED_DISPLAY_KO = "정정표기"
# 잡⑤ 혼합 소화 패스의 두 번째 교정(실패 명령과 같은 패스에서 성공해야 한다).
RECORRECTED_DISPLAY_KO = "재교정표기"

SYNOPSIS_TEXT = f"Sukuna speaks and {ROSTER_SURFACE} reacts while {LATE_ROSTER_SURFACE} watches."
SUMMARY_TITLE = "Sukuna speaks"
SUMMARY_DESCRIPTION = f"The curse addresses {ROSTER_SURFACE} directly."

_PLOT_QUOTE = "Nothing spoilery here"


# ── 라이브 저장소 ────────────────────────────────────────────────────
def seed_onboarding_config(dsn: str, config: OnboardingConfig, *, actor_name: str = "구조검증") -> None:
    """`onboarding_config` 행 적재 — **어드민 온보딩 폼이 부르는 계약 함수를 그대로 부른다**.

    종전에는 계약 표면이 없어 테이블에 직접 INSERT했고, 그래서 시나리오가 검증한 것은 「폼이 넣었을
    법한 행」이지 실제 등록 경로가 아니었다(등록 함수의 거부 규칙을 아무도 밟지 않았다). 읽기는
    픽스처로 덮지 않고 `PostgresJobStore.onboarding_config`가 실 테이블을 그대로 탄다.
    """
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


def migration_files() -> list[pathlib.Path]:
    """`migrations/` 전량(번호 오름차순 — 전역 단조)."""
    return sorted(MIGRATIONS_DIR.glob("[0-9][0-9][0-9][0-9]_*.sql"))


def live_precondition(dsn: str) -> str | None:
    """이 스위트만의 추가 전제를 선검사한다 — 미충족 사유(→ skip) 또는 None.

    기존 `-m pg` 스위트는 `pg_fixtures.MIGRATION_FILES`(8개 선별)만 적용해 pgvector를 요구한 적이
    없고, 자기 DSN의 DB 밖으로 접속하지도 않는다. 이 스위트는 0001~0028 전량을 신규 DB에 적용하므로
    ⓐ 서버측 pgvector(0011) ⓑ 관리 DB 접속 + CREATEDB가 추가로 필요하다. 미충족을 27건 ERROR로
    터뜨리면 환경 결손이 제품 결함처럼 읽히므로 명시 skip으로 환산한다.

    ⚠️ DSN 자체의 접속 실패는 여기서 삼키지 않는다 — 그건 라이브 스위트 전체의 전제라 다른 `-m pg`
    스위트와 같은 방식으로 실패해야 한다(환경 고장을 skip으로 위장 금지).
    """
    import psycopg
    from psycopg.conninfo import conninfo_to_dict, make_conninfo

    with psycopg.connect(dsn, autocommit=True) as conn, conn.cursor() as cur:
        cur.execute("SELECT 1 FROM pg_available_extensions WHERE name = 'vector'")
        if cur.fetchone() is None:
            return "pgvector 미설치 — migrations 0011이 CREATE EXTENSION vector를 요구한다"

    info = conninfo_to_dict(dsn)
    admin = make_conninfo(**{**info, "dbname": _ADMIN_DATABASE})
    try:
        with psycopg.connect(admin, autocommit=True) as conn, conn.cursor() as cur:
            cur.execute("SELECT rolsuper OR rolcreatedb FROM pg_roles WHERE rolname = current_user")
            row = cur.fetchone()
    except psycopg.OperationalError as exc:
        return f"관리 DB({_ADMIN_DATABASE}) 접속 불가 — 시나리오 전용 DB 생성 불가: {type(exc).__name__}"
    if not row or not row[0]:
        return "CREATEDB 권한 부재 — 시나리오 전용 DB 생성 불가"
    return None


def create_scenario_database(dsn: str) -> str:
    """시나리오 전용 신규 DB를 만들고 마이그레이션 전량을 적용한다. 반환 = 그 DB의 DSN.

    별도 데이터베이스인 이유: 0023이 **전역** `contract` 스키마를 만들고 그 쓰기 함수가
    `SET search_path = public, contract`로 고정돼 있어, 같은 DB의 다른 스키마로는 격리가 성립하지
    않는다(다른 라이브 스위트의 `contract` 재적용과 서로를 덮어쓴다).
    """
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


def enqueue_review_command(
    dsn: str,
    command_id: uuid.UUID,
    *,
    command_type: str,
    target_key: dict[str, Any],
    correction: dict[str, Any] | None = None,
) -> uuid.UUID:
    """`review_command` 행 적재(어드민 판정 명령의 실 원본 테이블 — 0022).

    `contract.enqueue_review_command`(0023 쓰기 계약)를 **못 쓰는** 이유는 둘이고, 둘 다 이 시나리오
    고유다(search_path는 이유가 아니다 — 0023이 이 DB에도 전량 적용돼 있어 그 함수는 여기서 정상
    동작한다):
      ① 그 함수는 `target_key`에서 anime_id를 **역산**하는데, 이 시나리오의 두 유형은 각각
         `glossary_entry`·`enrichment_candidate` PG 행을 요구한다. 파이프라인 소유 저장이 전부
         인메모리(Phase B)라 두 테이블이 0행이고 `anime_id 해소 불가`로 RAISE된다.
      ② 그 함수는 command_id를 자체 발급하므로 결정적 `_command_id`를 주입할 수 없다 — 소화 순서가
         `ORDER BY command_id`(store_pg)라 이 스위트는 id 순서를 고정해야 한다.
    계약 함수 자체의 라이브 검증은 `tests/contract/test_pg_conformance.py` 소관이다.
    """
    import psycopg
    from psycopg.types.json import Jsonb

    with psycopg.connect(dsn, autocommit=True) as conn, conn.cursor() as cur:
        cur.execute(
            "INSERT INTO review_command(command_id, anime_id, command_type, target_key, correction,"
            " actor_name, created_at) VALUES (%s, %s, %s, %s, %s, %s, now())",
            (
                str(command_id),
                A3_ANIME,
                command_type,
                Jsonb(target_key),
                Jsonb(correction) if correction is not None else None,
                "구조검증",
            ),
        )
    return command_id


def query(dsn: str, sql: str, args: Sequence[Any] = ()) -> list[tuple]:
    """단발 조회(라이브 영속 실측용)."""
    import psycopg

    with psycopg.connect(dsn, autocommit=True) as conn, conn.cursor() as cur:
        cur.execute(sql, list(args))
        return cur.fetchall()


# ── 성장하는 소스(신규 회차 유입) ─────────────────────────────────────
def _episode_page(ordinal: int) -> dict[str, Any]:
    return {
        "title": f"Episode {ordinal}",
        "raw_number": ordinal,
        "season": SEASON_OF[ordinal],
        "air_date": None,
        "is_redirect": False,
        "revision": f"a3-r{ordinal}",
    }


def growing_transport(ordinals: Sequence[int]):
    """회차를 **나중에 더 붙일 수 있는** 픽스처 트랜스포트(신규 회차 유입 재현)."""
    from tests.support.wiki_fixtures import FakeTransport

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


def add_episode(transport, ordinal: int) -> None:
    """소스에 회차 1건 추가 — 다음 잡의 `discover_episodes`가 이 회차를 새로 본다."""
    page = _episode_page(ordinal)
    transport.responses["episodes_category"]["pages"].append(page)
    transport.responses["allpages"]["pages"].append(page)
    # 라인 인용 대조 앵커는 mini E2E와 같은 문장(추출 픽스처의 citation quote와 정합).
    transport.plots[ordinal] = (f"Episode {ordinal} plot. {_PLOT_QUOTE}.", page["revision"])


def _subtitle_lines(ordinal: int) -> tuple[str, ...]:
    return (
        f"Sukuna speaks in episode {ordinal}.",
        f"{ROSTER_SURFACE} reacts to the curse in episode {ordinal}.",
    )


def _extraction_client() -> FakeStructuredClient:
    """모든 (회차×블록) 호출에 같은 delta를 돌려주는 추출 클라이언트(응답 큐 마지막 반복)."""
    payload = {
        "synopsisText": SYNOPSIS_TEXT,
        "summaryBase": [{"title": SUMMARY_TITLE, "description": SUMMARY_DESCRIPTION}],
    }
    response = extraction_json(
        deltas=[
            raw_delta(
                entity_kind="character",
                name="Sukuna",
                payload=payload,
                citations=[cite(2, _PLOT_QUOTE)],
                block=A3_BLOCK,
            )
        ],
        reasoning_citations=[cite(2, _PLOT_QUOTE)],
    )
    return FakeStructuredClient(responses=[response])


def build_structural_deps() -> tuple[PipelineDeps, dict[str, Any]]:
    """A-3 시나리오 의존 — mini E2E 기판 위에 성장 소스·로스터·프로즈 이름을 얹는다."""
    # 추출 fake는 조립 시점에 넣는다 — 구조화 채널이 하나(프로덕션 = Gemini 1개)라 나중에
    # `clients.extraction`을 통째로 갈아끼우면 자막·하네스 라우팅까지 함께 사라진다.
    deps, handles = build_e2e_deps(extraction=_extraction_client())
    transport = growing_transport(ONBOARDING_EPISODES)
    roster_source = FakeRosterSource(
        rosters={
            A3_ANIME: roster(
                RosterEntry(display_ko=ROSTER_DISPLAY_KO, original_readings=(ROSTER_SURFACE,))
            )
        }
    )
    sources = PipelineSources(
        fandom=FandomAdapter(transport, backoff=no_sleep()),
        # 생성 구간 + 버퍼 전 회차 자막(버퍼 k=2라 축 끝을 넘어서도 조회된다 — 부재는 무자막 폴백).
        subtitle=FakeSubtitleSource(docs={n: subtitle_doc(_subtitle_lines(n)) for n in range(1, 9)}),
        roster=roster_source,
        # 로스터 진입점은 운영자 등록 문자열이 아니라 수집된 작품 타이틀에서 유도된다 —
        # 메타 소스를 배선해야 시나리오의 유도 체인이 실경로로 돈다. TMDB 회차 목록은 비운다(이 축 무관).
        tmdb=tmdb_transport([], title_ko=A3_TITLE_KO),
        anilist=anilist_transport([], titles={"romaji": A3_TITLE_ROMAJI}),
    )
    deps = replace(deps, sources=sources)
    return deps, {
        "stores": deps.stores,
        "llm": handles["llm"],
        "transport": transport,
        "roster": roster_source,
    }


# ── 잡 실행 기록 ─────────────────────────────────────────────────────
@dataclass
class JobRun:
    """잡 1회 실행의 관측 전량 — 종료 결과·마커·그 시점 뷰 스냅샷·재물질화 장부."""

    label: str
    exit: ExitOutcome
    sink: CollectingAlertSink
    views: dict[tuple[int, int, str, str], Any]  # 잡 종료 시점 스냅샷(deepcopy)
    full_sweep_reasons: tuple[str, ...]
    ledger_changed: tuple[str, ...]
    # 비-delta 성분 트리거 (성분 키, 엔티티 축, 회차 축) — 후보 산출 규칙표의 입력.
    ledger_components: tuple[tuple[str, str, int | None], ...] = ()

    @property
    def traces(self) -> dict[str, NodeTrace]:
        run = self.exit.run
        return {} if run is None else {t.node: t for t in run.traces}

    @property
    def digested(self) -> tuple[str, ...]:
        run = self.exit.run
        return () if run is None else tuple(run.digested_commands)

    def marker_details(self, kind) -> list[str]:
        return [m.detail for m in self.sink.of_kind(kind)]


@dataclass
class Scenario:
    """시나리오 산출 — 잡 시퀀스 기록 + 라이브 DSN + 인메모리 스토어 핸들."""

    dsn: str
    store: PostgresJobStore
    deps: PipelineDeps
    handles: dict[str, Any]
    runs: dict[str, JobRun] = field(default_factory=dict)
    commands: dict[str, uuid.UUID] = field(default_factory=dict)
    views: dict[tuple[int, int, str, str], Any] = field(default_factory=dict)

    def run(self, label: str) -> JobRun:
        return self.runs[label]


def _command_id(index: int) -> uuid.UUID:
    """결정적 command_id(재현성 — 소화 순서는 `ORDER BY command_id`)."""
    return uuid.UUID(int=0xC0FFEE00 + index)


def run_structural_scenario(dsn: str, config_path: str) -> Scenario:
    """온보딩 → 증분 → 명령 소화 2종 → 케이스 18 → 정책 강화의 잡 시퀀스를 한 번 완주시킨다.

    잡마다 조립을 새로 만들되(잡당 프로세스 등가) 저장소·뷰 dict는 물려준다. 진입은 전부
    `submit_and_run`(파라미터 파싱·의미 검증·config 로드·running 전환 포함).
    """
    target_dsn = create_scenario_database(dsn)
    onboarding = OnboardingConfig(
        anime_id=A3_ANIME,
        wiki_entrypoint=A3_TITLE_ENTRYPOINT,
        block_selection=(A3_BLOCK.value,),
        anilist_media_ids=(SeasonMediaId(season=1, media_id=A3_ANILIST_MEDIA_ID),),
    )
    seed_onboarding_config(target_dsn, onboarding)
    store = PostgresJobStore(target_dsn)
    deps, handles = build_structural_deps()
    scenario = Scenario(dsn=target_dsn, store=store, deps=deps, handles=handles)

    clock = MutableClock()
    id_gen = seq_id_gen()

    def _run(label: str, job_type: str) -> JobRun:
        assembly: PipelineAssembly = build_pipeline(deps)
        # 잡당 새 조립이지만 `materialized_view` 등가물은 물려준다(모듈 docstring 등가성 한계).
        assembly.view_repository.view_store = InMemoryViewStore(views=scenario.views)
        sink = CollectingAlertSink()
        orchestration = OrchestrationDeps(
            store=store,
            nodes=assembly.nodes,
            digesters=assembly.digesters,
            alert_sink=sink,
            clock=clock,
            id_gen=id_gen,
            config_path=config_path,
            profile="default",
        )
        outcome = submit_and_run(
            orchestration, ["--job-type", job_type, "--anime-id", str(A3_ANIME)], {}
        )
        run = JobRun(
            label=label,
            exit=outcome,
            sink=sink,
            views=copy.deepcopy(scenario.views),
            full_sweep_reasons=tuple(assembly.ledger.full_sweep_reasons),
            ledger_changed=tuple(c.delta_id for c in assembly.ledger.changed),
            ledger_components=tuple(
                (c.kind, c.entity_id, c.episode) for c in assembly.ledger.changed_sources
            ),
        )
        scenario.runs[label] = run
        clock.advance(60)  # 잡 경계 — step_state 갱신 시각이 잡별로 단조 증가하게.
        return run

    # 잡① 온보딩(범위 생략 = 전체 — 열린 구간 경로).
    _run("job1_onboarding", "onboarding")

    # 신규 회차 유입 → 잡② 증분(범위 생략 = auto 시작점).
    for ordinal in INCREMENT_EPISODES:
        add_episode(handles["transport"], ordinal)
    _run("job2_incremental", "incremental")

    # 잡③ⓐ glossary_correct 소화 — 렌더 입력 교정이 **이미 물질화된 뷰**에 닿아야 한다.
    scenario.commands["glossary_correct"] = enqueue_review_command(
        target_dsn,
        _command_id(1),
        command_type="glossary_correct",
        target_key={"entity_id": A3_ENTITY, "lang": "ko"},
        correction={"display_ko": CORRECTED_DISPLAY_KO},
    )
    _run("job3a_glossary_correct", "incremental")

    # 잡④ 신규 회차 0·미소화 명령 0(케이스 18) — materialize 0단위·succeeded.
    _run("job4_empty_increment", "incremental")

    # 잡③ⓑ enrich_promote 소화 — 스냅샷→블록 어휘 변환 규칙 부재라 **비차단 실패**가 정상.
    candidate = handles["stores"].subtitle.candidates(A3_ANIME)[0]
    scenario.commands["enrich_promote"] = enqueue_review_command(
        target_dsn,
        _command_id(2),
        command_type="enrich_promote",
        target_key={"candidate_id": str(candidate.candidate_id)},
    )
    # 소화 **이전** 후보 상태를 값으로 고정한다 — 인메모리 스토어는 같은 객체를 돌려주므로 스냅샷
    # 없이 "소화 후" 상태를 읽으면 전후 대조가 성립하지 않는다(적대 검토 confirmed).
    scenario.handles["promote_candidate"] = copy.deepcopy(candidate)
    _run("job3b_enrich_promote", "incremental")

    # 잡⑤ 로스터 2차 확보(정책 강화) + **혼합 소화 패스**: 미소화 잔존한 enrich_promote(실패)와
    # 새 glossary_correct(성공)가 한 패스에 들어간다. id 순서상 실패가 먼저라 "실패 이후 명령까지
    # 계속 소화되는가"(부분 실패 비차단)가 실제로 판별된다.
    handles["roster"].rosters[A3_ANIME] = roster(
        RosterEntry(display_ko=ROSTER_DISPLAY_KO, original_readings=(ROSTER_SURFACE,)),
        RosterEntry(
            display_ko=LATE_ROSTER_DISPLAY_KO, original_readings=(LATE_ROSTER_SURFACE,)
        ),
    )
    scenario.commands["glossary_recorrect"] = enqueue_review_command(
        target_dsn,
        _command_id(3),  # > enrich_promote(2) — 실패 명령이 정렬상 **앞**에 온다.
        command_type="glossary_correct",
        target_key={"entity_id": A3_ENTITY, "lang": "ko"},
        correction={"display_ko": RECORRECTED_DISPLAY_KO},
    )
    _run("job5_policy_strengthening", "incremental")
    return scenario
