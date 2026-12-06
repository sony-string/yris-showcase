"""`-m pg` 적합성 — 뷰 4튜플 명령 3종의 소화가 **실 스키마 위에서도 같은 효과**를 내는가.

결정적 스위트(`tests/test_view_command_digesters.py`)는 소화기의 결정 경로를 인메모리 기판으로
검증한다. 여기서 보는 것은 그 경로가 PG 어댑터에 붙었을 때도 같은 값을 남기는가다 — 세 유형의
효과가 전부 **저장 슬롯 상태**라(재생성 예약·번역 캐시 행·delta 버전 체인) 어댑터가 갈리면 결정적
게이트는 전량 초록인 채 프로덕션만 아무 일도 일어나지 않는다.

YRIS_TEST_PG_DSN 미설정 시 전량 skip.
"""

from __future__ import annotations

import os
import uuid
from dataclasses import replace as dc_replace
from datetime import UTC, datetime

import pytest
from observability.trace import CollectingAlertSink, RunObserver
from orchestration.job import EpisodeRange, JobSpec, JobType
from orchestration.nodes import NodeContext
from orchestration.store import ReviewCommand
from pipeline.extract.delta import DeltaFact, LineCitation
from pipeline.extract.store_pg import PostgresDeltaStore
from pipeline.extract.vocab import Block, DeltaKind, Lane
from pipeline.materialize.commands import (
    CORRECTED_PROVENANCE,
    make_block_regen_digester,
    make_delta_correct_digester,
    make_retranslate_digester,
)
from pipeline.materialize.localize import translation_namespace
from pipeline.materialize.models import MaterializedView, ViewKey, ViewStatus
from pipeline.materialize.store_pg import PostgresTranslationCacheStore, PostgresViewStore
from pipeline.store_pg_base import PgDatabase

from tests.support.builders import config_snapshot
from tests.support.pg_store_fixtures import (
    create_store_database,
    drop_store_database,
    live_precondition,
    truncate_all,
)

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")

ANIME = 101
BOUNDARY = 2
BLOCK = Block.EPISODE_SUMMARY
FOLD_KEY = f"{ANIME}:character:sukuna"
NOW = datetime(2026, 8, 4, 12, 0, tzinfo=UTC)


@pytest.fixture(scope="module")
def store_dsn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    pytest.importorskip("psycopg")
    reason = live_precondition(_DSN)
    if reason:
        pytest.skip(reason)
    dsn = create_store_database(_DSN)
    yield dsn
    drop_store_database(_DSN)


@pytest.fixture
def db(store_dsn):
    truncate_all(store_dsn)
    database = PgDatabase(dsn=store_dsn)
    yield database
    database.close()


class _Ledger:
    """장부 대역 — 소화기가 남기는 트리거 선언만 받는다(후보 산술은 결정적 스위트가 검증)."""

    def __init__(self) -> None:
        self.sweeps: list[str] = []
        self.reprocess: list[str] = []
        self.causes: list[str] = []
        self.view_causes: dict[ViewKey, list[str]] = {}

    def request_full_sweep(self, reason: str) -> None:
        self.sweeps.append(reason)

    def request_full_reprocess(self, reason: str) -> None:
        self.reprocess.append(reason)

    def record_cause(self, kind: str) -> None:
        if kind not in self.causes:
            self.causes.append(kind)

    def record_view_cause(self, key: ViewKey, kind: str) -> None:
        # 뷰 직접 교정은 소화기가 **자기 쓰기 전에** 원인을 그 뷰에만 귀속시킨다(승계 판정이 그 시점의
        # 원인을 읽는다). 대역이 이 표면을 안 들면 그 순서를 검증할 수 없다.
        self.view_causes.setdefault(key, [])
        if kind not in self.view_causes[key]:
            self.view_causes[key].append(kind)


def _key(lang: str = "ko") -> ViewKey:
    return ViewKey(anime_id=ANIME, boundary_n=BOUNDARY, lang=lang, block_type=BLOCK.value)


def _view(*, key: ViewKey | None = None, input_hash: str = "h1") -> MaterializedView:
    resolved = key or _key()
    return MaterializedView(
        key=resolved,
        status=ViewStatus.DRAFT.value,
        input_hash=input_hash,
        prose_input_hash=f"prose-{input_hash}",
        payload={"view": {"synopsisText": "스쿠나가 말한다."}},
    )


def _ctx() -> NodeContext:
    spec = JobSpec(
        job_id=uuid.uuid4(),
        job_type=JobType.INCREMENTAL,
        anime_id=ANIME,
        episode_range=EpisodeRange.empty(),
        command_scope=None,
    )
    return NodeContext(
        job=spec,
        config=config_snapshot(ratios={"default": 1.0}),
        observer=RunObserver.for_job(spec.job_id, CollectingAlertSink()),
    )


def _command(command_type: str, *, correction: dict | None = None) -> ReviewCommand:
    return ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=ANIME,
        command_type=command_type,
        target_key=_key().as_dict(),
        correction=correction,
    )


def _seed_delta(store: PostgresDeltaStore, ordinal: int, text: str) -> None:
    store.append_version(
        anime_id=ANIME,
        episode_ordinal=ordinal,
        block=BLOCK,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[
            DeltaFact(
                block=BLOCK,
                kind=DeltaKind.NEW,
                fold_key=FOLD_KEY,
                payload={"synopsisText": text, "summaryBase": []},
                citations=(LineCitation(line=2),),
            )
        ],
        reasoning_citations=(LineCitation(line=2),),
    )


# ── block_regen ──────────────────────────────────────────────────────
def test_block_regen_digest_reserves_the_source_and_translated_views_on_postgres(db) -> None:
    """한국어 뷰를 지목해도 원어 뷰부터 예약되고(EN-first) 번역 뷰가 동반 예약된다."""
    store = PostgresViewStore(db)
    store.write_view(_view(key=_key("en")))
    store.write_view(_view())
    ledger = _Ledger()

    assert make_block_regen_digester(_repo(store), ledger)(_command("block_regen"), _ctx()) is True

    assert store.stored_input_hash(_key("en")) is None  # 판별 ②·2단 검증이 재생성으로 갈린다
    assert store.stored_input_hash(_key()) is None  # 번역 뷰 동반 예약
    assert ledger.sweeps and ledger.reprocess  # 후보 진입 + 승계 불가(재추첨은 사람 미검토 산출)


# ── retranslate ──────────────────────────────────────────────────────
def test_retranslate_digest_evicts_that_views_strings_from_the_persisted_cache(db) -> None:
    store = PostgresViewStore(db)
    store.write_view(_view())
    cache_store = PostgresTranslationCacheStore(db)
    namespace = translation_namespace(lang="ko")
    cache = cache_store.cache_for(namespace)
    cache.put("Sukuna speaks.", "스쿠나가 말한다.")  # 그 뷰가 실은 번역
    cache.put("Yuji reacts.", "유지가 반응한다.")  # 다른 뷰의 번역

    digester = make_retranslate_digester(
        _repo(store), _Ledger(), cache_store=cache_store, model="m1", prompt_version="p1"
    )
    assert digester(_command("retranslate"), _ctx()) is True

    reloaded = PostgresTranslationCacheStore(db).cache_for(namespace)
    assert reloaded.get("Sukuna speaks.") is None  # 잡을 넘어 무효화된다
    assert reloaded.get("Yuji reacts.") == "유지가 반응한다."  # 반경 = 그 뷰
    assert store.stored_input_hash(_key()) is None  # 재생성 예약이 함께 선다


# ── delta_correct ────────────────────────────────────────────────────
def test_delta_correct_digest_appends_a_corrected_version_on_postgres(db) -> None:
    store = PostgresDeltaStore(db)
    _seed_delta(store, 1, "Sukuna speaks in episode 1.")
    _seed_delta(store, BOUNDARY, "Sukuna speaks in episode 2.")
    digester = make_delta_correct_digester(
        store, repo=_repo(PostgresViewStore(db)), ledger=_Ledger(), blocks=(BLOCK,)
    )

    ok = digester(
        _command(
            "delta_correct",
            correction={
                "fold_key": FOLD_KEY,
                "corrected_fields": {"synopsisText": "어드민이 고쳐 쓴 회차 요약."},
            },
        ),
        _ctx(),
    )

    assert ok is True
    versions = store.all_versions(ANIME, BOUNDARY, BLOCK)
    assert len(versions) == 2  # append-only — 원본 버전은 그대로 남는다
    active = store.active_version(ANIME, BOUNDARY, BLOCK)
    assert active.provenance == CORRECTED_PROVENANCE
    assert active.facts[0].payload["synopsisText"] == "어드민이 고쳐 쓴 회차 요약."
    assert active.facts[0].payload["summaryBase"] == []  # 손대지 않은 필드는 유지
    # 그 뷰가 접지 않는 1화 체인은 손대지 않는다(어드민이 보지 않은 사실 보호).
    assert store.active_version(ANIME, 1, BLOCK).provenance != CORRECTED_PROVENANCE


def test_delta_correct_digest_is_a_noop_on_redelivery_over_postgres(db) -> None:
    store = PostgresDeltaStore(db)
    _seed_delta(store, BOUNDARY, "Sukuna speaks in episode 2.")
    digester = make_delta_correct_digester(
        store, repo=_repo(PostgresViewStore(db)), ledger=_Ledger(), blocks=(BLOCK,)
    )
    command = _command(
        "delta_correct",
        correction={"fold_key": FOLD_KEY, "corrected_fields": {"synopsisText": "교정본"}},
    )

    assert digester(command, _ctx()) is True
    assert digester(command, _ctx()) is True  # 재전달 — 병합 결과가 이미 활성이다

    assert len(store.all_versions(ANIME, BOUNDARY, BLOCK)) == 2  # 같은 본문의 버전이 쌓이지 않는다


def _repo(view_store: PostgresViewStore):
    """뷰 슬롯만 실 어댑터로 세운 최소 repo 대역 — 소화기가 쓰는 표면이 이 셋뿐이다.

    상류 읽기(delta·글로서리·요약 …)는 이 세 유형의 소화가 건드리지 않는다. 브리지 전량을 세우면
    이 스위트가 검증하려는 축(뷰 슬롯의 PG 왕복)이 다른 슬롯의 조립에 묻힌다.
    """

    class _Repo:
        def get_view(self, key: ViewKey):
            return view_store.get_view(key)

        def stored_input_hash(self, key: ViewKey):
            return view_store.stored_input_hash(key)

        def request_view_regen(self, request) -> bool:
            return view_store.request_regen(request)

        def view_markers(self):
            return view_store.markers()

        def write_view(self, view) -> None:
            view_store.write_view(view)

    return _Repo()


# ── delta_correct(뷰 직접 교정) ──────────────────────────────────────
def test_a_view_patch_stacks_a_marked_version_over_postgres(db) -> None:
    """교정본은 **표시가 붙은 새 판**이다 — 되돌릴 산출이 판 목록에 남고, 둘이 구별된다."""
    view_store = PostgresViewStore(db)
    view_store.write_view(_view())
    before = view_store.active_version(_key())
    digester = make_delta_correct_digester(
        PostgresDeltaStore(db), repo=_repo(view_store), ledger=_Ledger(), blocks=(BLOCK,)
    )

    ok = digester(
        _command(
            "delta_correct",
            correction={"view_path": "", "corrected_fields": {"synopsisText": "사람이 쓴 요약."}},
        ),
        _ctx(),
    )

    assert ok is True
    active = view_store.get_view(_key())
    assert active.payload["view"]["synopsisText"] == "사람이 쓴 요약."
    assert active.admin_edited is True
    assert view_store.active_version(_key()) == before + 1  # 산출 판은 그대로 남는다


def test_a_fresh_materialization_stacks_under_the_admin_edit_over_postgres(db) -> None:
    """원천이 바뀐 산출도 교정본을 대체하지 않는다 — 비활성 판으로만 쌓이고 표시는 대표에 남는다.

    교정 원인은 그 뷰에만 붙는다(잡 원인 장부에는 남지 않는다).
    """
    view_store = PostgresViewStore(db)
    view_store.write_view(_view())
    ledger = _Ledger()
    digester = make_delta_correct_digester(
        PostgresDeltaStore(db), repo=_repo(view_store), ledger=ledger, blocks=(BLOCK,)
    )
    digester(
        _command(
            "delta_correct",
            correction={"view_path": "", "corrected_fields": {"synopsisText": "교정본."}},
        ),
        _ctx(),
    )
    assert view_store.get_view(_key()).admin_edited is True
    assert ledger.causes == []
    assert ledger.view_causes == {_key(): ["command:delta_correct"]}
    edit_version = view_store.active_version(_key())

    # 물질화가 새 산출을 얹는다(원천이 바뀐 산출 — 같은 산출이면 교정본이 남는다)
    view_store.write_view(
        dc_replace(_view(input_hash="h2"), payload={"view": {"synopsisText": "스쿠나가 다시 말한다."}})
    )

    active = view_store.get_view(_key())
    assert active.admin_edited is True
    assert active.payload["view"]["synopsisText"] == "교정본."  # 사람 문장 그대로
    assert view_store.active_version(_key()) == edit_version


def test_redelivering_the_same_view_patch_stacks_nothing_over_postgres(db) -> None:
    """이미 그 값의 교정본이면 같은 본문의 새 판을 쌓지 않는다 — 되돌릴 판 목록이 부풀지 않는다."""
    view_store = PostgresViewStore(db)
    view_store.write_view(_view())
    digester = make_delta_correct_digester(
        PostgresDeltaStore(db), repo=_repo(view_store), ledger=_Ledger(), blocks=(BLOCK,)
    )
    command = _command(
        "delta_correct",
        correction={"view_path": "", "corrected_fields": {"synopsisText": "교정본."}},
    )
    digester(command, _ctx())
    version = view_store.active_version(_key())

    assert digester(command, _ctx()) is True  # 재전달

    assert view_store.active_version(_key()) == version
