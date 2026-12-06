"""프로덕션 provider 조립 — 필수 재료 거부·선택 자산 미배선 기록(실 HTTP 0·실 LLM 0).

`build_pipeline`이 **구조**를 검증한다면 이 스위트는 **실물 조립 규율**을 본다: ① 필수 재료 결손은
빈 어댑터가 아니라 `AssemblyIncomplete` ② 선택 자산 미배선은 조립 결과에 사실로 남는다 ③ 블록 선택은
`onboarding_config`에서 오고 결손·어휘 밖 값은 명시 거부다(조용한 0 금지).
"""

from __future__ import annotations

from dataclasses import dataclass, replace

import pytest
from orchestration.dag import COLLECT, DAG
from orchestration.store import OnboardingConfig, SeasonMediaId
from pipeline.assembly import AssemblyIncomplete, build_pipeline
from pipeline.extract.vocab import Block

from pipeline import production

_CONFIG = """
[profiles.default.models]
generation = "gemini-3.5-flash"
scoring = "gemini-3.1-pro-preview"
subtitle_derive = "gemini-3.1-pro-preview"
embedding = "gemini-embedding-001"

[profiles.default.providers]
generation = "google"
scoring = "google"
subtitle_derive = "google"
embedding = "google"

[profiles.default.llm]
call_budget = 100
call_budget_per_episode = 10
timeout_seconds = 30.0
max_retries = 2
retry_base_seconds = 0.5
min_interval_seconds = 0.0

[profiles.default.llm.thinking]
default = 512

[profiles.default.runner]
unit_workers = 6

[profiles.default.thresholds]
stale_seconds = 3600
enrich_threshold_t = 0.85

[profiles.default.thresholds.isolation_transition_ratio]
default = 0.2

[profiles.default.process]
embedding_dimension = 3072
embedding_char_cap = 2000
ko_name_coverage_threshold = 0.7
person_deterministic_stage_threshold = 0.5
recap_window_k = 12
rollup_interval_k = 12
sweep_min_episodes = 2
sweep_min_frequency = 2
season_summary_max_sentences = 3
season_summary_max_chars = 600
season_summary_retry_k = 2
topic_collision_threshold = 0.7
cast_match_ratio_min = 0.5     # 출연 대조율 fail-safe 임계(글로서리 인물 등재 게이트, 값 🔴)

[profiles.default.materialize]
relevance_k = 8
relevance_similarity_threshold = 0.6
relevance_recent_window = 2
relevance_item_cap = 12
relevance_episode_item_cap = 2
relevance_similarity_reserve = 4
timeline_window_episodes = 4
compaction_min_items = 6
ability_description_max_chars = 400
compaction_max_cards = 5
compaction_cards_per_episode = 2
battle_recent_limit = 3
deduction_column_total = 12
strengthen_merge_cap = 4
relation_node_target = 14
music_release_limit = 20
k_view = 2
semantic_clean_sample_rate = 0.1
semantic_enabled = true
compaction_semantic_threshold = 0.75
compaction_semantic_max_group = 4
compaction_semantic_max_chars = 1000
compaction_card_max_chars = 600
compaction_card_target_chars = 480
ability_row_limit = 12
battle_open_window_episodes = 4
cast_match_ratio_min = 0.5    # 출연 대조율 fail-safe 임계(미만이면 표출 게이트 비활성, 값 🔴)

[profiles.default.subtitle]
recall_signal_ratio = 0.02
derive_retry_k = 2
buffer_k = 2
enrich_repair_k = 2

[profiles.default.gates]
forward_vocab = ["훗날"]

[profiles.default.song_link]
youtube_search_call_budget = 100
search_result_limit = 5
candidate_limit = 3
youtube_reverify_days = 21
spotify_reverify_days = 30
search_failure_limit = 3
search_backoff_days = 7
weight_exact_match = 3.0
weight_title_contains = 1.0
weight_artist_match = 1.5
weight_negative_token = 2.0
weight_isrc_match = 2.0
weight_album_title_match = 1.0
weight_music_category = 1.0
weight_licensed_content = 1.0
weight_topic_channel = 1.0
"""


@dataclass
class _FakeJobStore:
    config: OnboardingConfig | None

    def __init__(self, _dsn: str) -> None:
        self.config = _FakeJobStore.next_config

    next_config: OnboardingConfig | None = None

    def onboarding_config(self, _anime_id: int) -> OnboardingConfig | None:
        return self.config


@pytest.fixture
def config_path(tmp_path):
    path = tmp_path / "pipeline.toml"
    path.write_text(_CONFIG, encoding="utf-8")
    return str(path)


_REAL_SCHEMA_CHECK = production._require_subtitle_schema
_REAL_SYNOPSIS_SCHEMA_CHECK = production._require_synopsis_schema


@pytest.fixture(autouse=True)
def _schema_is_current(monkeypatch):
    """스키마 점검(마이그레이션 0178 열·0179 표·0191 표·0186 열)만 대역으로 — 실 PG 접속 없이 조립 규율을
    본다."""
    monkeypatch.setattr(production, "_require_subtitle_schema", lambda database: None)
    monkeypatch.setattr(production, "_require_synopsis_schema", lambda database: None)


@pytest.fixture(autouse=True)
def _stub_job_store(monkeypatch):
    """`onboarding_config` 읽기만 대역으로 — 실 PG 접속 없이 조립 규율을 본다."""
    from orchestration import store_pg

    _FakeJobStore.next_config = OnboardingConfig(
        anime_id=101922,
        wiki_entrypoint="kimetsu-no-yaiba.fandom.com",
        block_selection=("episode-summary", "music-releases"),
        source_toggles={},
        anilist_media_ids=(SeasonMediaId(season=1, media_id=101922),),
        tmdb_series_id=85937,
    )
    monkeypatch.setattr(store_pg, "PostgresJobStore", _FakeJobStore)
    yield
    _FakeJobStore.next_config = None


def _env(config_path: str, **overrides) -> dict[str, str]:
    base = {
        "YRIS_ANIME_ID": "101922",
        "YRIS_GUIDE_GEN_DSN": "postgresql://x/y",
        "YRIS_PIPELINE_CONFIG": config_path,
        "YRIS_PIPELINE_PROFILE": "default",
        "GOOGLE_CLOUD_PROJECT": "proj",
        "GOOGLE_API_KEY": "gkey",
        "TMDB_API_KEY": "tmdb",
        "SUBS_API_KEY": "subs",
    }
    base.update(overrides)
    return {k: v for k, v in base.items() if v is not None}


def test_provider_assembles_a_complete_dag(config_path) -> None:
    """조립 산출이 실제로 러너 레지스트리가 된다 — 구조 계약(DAG 노드 전량)까지 관통한다."""
    deps = production.build_production_deps(_env(config_path))
    assembly = build_pipeline(deps)
    assert len(assembly.nodes) == len(DAG)


def test_production_collect_skips_thin_wiki_plots_with_the_extraction_history_wired(config_path) -> None:
    """운영 수집은 위키 줄거리 부실 건너뛰기가 켜진 채(1,500자) 조립되고, 「이미 추출된 회차는 재지
    않는다」의 재료(추출 이력)가 배선된다 — 이력이 빠지면 운영 재발주가 이미 만든 회차를 잃는다."""
    deps = production.build_production_deps(_env(config_path))
    assert deps.settings.collect.thin_plot_skip_chars == 1500
    collect = build_pipeline(deps).nodes[COLLECT].base
    assert collect.extracted_episodes is not None


def test_block_selection_comes_from_onboarding_config(config_path) -> None:
    """ — 블록 선택은 등록형 설정의 소비다(env·코드 기본값이 아니다)."""
    deps = production.build_production_deps(_env(config_path))
    assert deps.settings.blocks == (Block.EPISODE_SUMMARY, Block.MUSIC_RELEASES)


def test_assembly_refuses_a_database_without_the_fact_evidence_column(config_path, monkeypatch) -> None:
    """열이 없는 DB면 모델을 부르기 전에 끊는다 — 적재에서 깨지면 회차가 격리되고 호출을 다시 산다."""
    from pipeline.store_pg_base import PgDatabase

    monkeypatch.setattr(production, "_require_subtitle_schema", _REAL_SCHEMA_CHECK)
    monkeypatch.setattr(PgDatabase, "fetchone", lambda self, sql, args=(): None)

    with pytest.raises(AssemblyIncomplete, match="0178"):
        production.build_production_deps(_env(config_path))


def test_assembly_refuses_a_database_without_the_name_fragment_table(config_path, monkeypatch) -> None:
    """확인된 이름 조각 표가 없는 DB도 모델을 부르기 전에 끊는다 — 파생이 회차마다 그 표에 쓴다."""
    from pipeline.store_pg_base import PgDatabase

    monkeypatch.setattr(production, "_require_subtitle_schema", _REAL_SCHEMA_CHECK)
    monkeypatch.setattr(
        PgDatabase,
        "fetchone",
        lambda self, sql, args=(): None if "subtitle_name_fragment" in sql else {"ok": 1},
    )

    with pytest.raises(AssemblyIncomplete, match="0179"):
        production.build_production_deps(_env(config_path))


def test_assembly_refuses_a_database_without_the_derive_drop_diagnostics(config_path, monkeypatch) -> None:
    """파생 기록의 탈락 진단 열이 없는 DB도 모델을 부르기 전에 끊는다 — 파생이 회차마다 그 열에 쓴다."""
    from pipeline.store_pg_base import PgDatabase

    monkeypatch.setattr(production, "_require_subtitle_schema", _REAL_SCHEMA_CHECK)
    monkeypatch.setattr(
        PgDatabase,
        "fetchone",
        lambda self, sql, args=(): None if "drop_reasons" in sql else {"ok": 1},
    )

    with pytest.raises(AssemblyIncomplete, match="0186"):
        production.build_production_deps(_env(config_path))


def test_incomplete_onboarding_config_is_rejected(config_path) -> None:
    """결손 상태로 조립하면 뷰 0행인 채 잡이 성공한다(조용한 0)."""
    _FakeJobStore.next_config = OnboardingConfig(
        anime_id=101922, wiki_entrypoint=None, block_selection=()
    )
    with pytest.raises(AssemblyIncomplete):
        production.build_production_deps(_env(config_path))


def test_block_vocabulary_violation_is_rejected(config_path) -> None:
    _FakeJobStore.next_config = OnboardingConfig(
        anime_id=101922,
        wiki_entrypoint="w",
        block_selection=("episode-summary", "made-up"),
        anilist_media_ids=(SeasonMediaId(season=1, media_id=101922),),
    )
    with pytest.raises(AssemblyIncomplete):
        production.build_production_deps(_env(config_path))


@pytest.mark.parametrize(
    "missing",
    ["YRIS_ANIME_ID", "GOOGLE_API_KEY", "SUBS_API_KEY"],
    ids=str,
)
def test_missing_required_material_fails_instead_of_faking(config_path, missing) -> None:
    """부분 등록 위장 금지 — 빈 어댑터·페이크로 대신 돌지 않는다(조용한 성공 금지)."""
    env = _env(config_path)
    env.pop(missing)
    with pytest.raises(AssemblyIncomplete):
        production.build_production_deps(env)


def test_missing_anilist_id_blocks_the_subtitle_track(config_path) -> None:
    """자막 검색 축이 없으면 derive가 0건을 '성공'으로 보고한다 — 조립에서 끊는다."""
    _FakeJobStore.next_config = OnboardingConfig(
        anime_id=101922,
        wiki_entrypoint="kimetsu-no-yaiba.fandom.com",
        block_selection=("episode-summary",),
        anilist_media_ids=(),
    )
    with pytest.raises(AssemblyIncomplete):
        production.build_production_deps(_env(config_path))


def test_every_registered_season_reaches_the_subtitle_and_image_axes(config_path) -> None:
    """시즌마다 AniList 항목이 갈린다 — 하나만 쥐면 뒤 시즌은 자막·이미지가 없는 것처럼 보인다."""
    _FakeJobStore.next_config = OnboardingConfig(
        anime_id=101922,
        wiki_entrypoint="kimetsu-no-yaiba.fandom.com",
        block_selection=("episode-summary",),
        anilist_media_ids=(
            SeasonMediaId(season=1, media_id=16498),
            SeasonMediaId(season=2, media_id=25777),
            SeasonMediaId(season=3, media_id=99147),
        ),
    )
    deps = production.build_production_deps(_env(config_path))

    fetcher = deps.sources.subtitle._fetcher
    assert fetcher.anilist_ids_by_anime == {101922: ((1, 16498), (2, 25777), (3, 99147))}
    assert deps.sources.anilist._transport.media_ids == (16498, 25777, 99147)


def test_a_season_split_across_two_media_reaches_both_axes_in_full(config_path) -> None:
    """3기 Part 1·Part 2 — 같은 시즌의 두 항목이 자막 검색 맵과 캐릭터 수집 목록에 둘 다 실린다."""
    _FakeJobStore.next_config = OnboardingConfig(
        anime_id=101922,
        wiki_entrypoint="attackontitan.fandom.com",
        block_selection=("episode-summary",),
        anilist_media_ids=(
            SeasonMediaId(season=2, media_id=20958),
            SeasonMediaId(season=3, media_id=99147),
            SeasonMediaId(season=3, media_id=104578),
        ),
    )
    deps = production.build_production_deps(_env(config_path))

    fetcher = deps.sources.subtitle._fetcher
    assert fetcher.anilist_ids_by_anime == {101922: ((2, 20958), (3, 99147), (3, 104578))}
    assert deps.sources.anilist._transport.media_ids == (20958, 99147, 104578)


def test_external_identifiers_come_from_registration_not_the_environment(config_path) -> None:
    """등록이 유일한 유입 경로다 — 환경변수로 손 주입하면 실행하는 사람마다 값이 달라진다."""
    _FakeJobStore.next_config = OnboardingConfig(
        anime_id=101922,
        wiki_entrypoint="onepiece.fandom.com",
        block_selection=("episode-summary",),
        anilist_media_ids=(SeasonMediaId(season=1, media_id=21),),
        tmdb_series_id=37854,
    )
    env = _env(
        config_path,
        YRIS_FANDOM_HOST="wrong.fandom.com",
        YRIS_ANILIST_MEDIA_ID="999",
        YRIS_TMDB_SERIES_ID="999",
        YRIS_ANIME_TITLE="틀린제목",
    )
    deps = production.build_production_deps(env)

    assert deps.sources.fandom._transport.wiki_host == "onepiece.fandom.com"
    assert deps.sources.anilist._transport.media_ids == (21,)
    assert deps.sources.tmdb._transport.series_id == 37854


# 자막 줄거리 배정·절 — 자막 사용 작품의 조립이 요구한다(구글 키만 있는 픽스처 환경이라 구글 모델로 단다).
_SYNOPSIS_MODELS = 'subtitle_synopsis = "gemini-3.1-pro-preview"\nsubtitle_verify = "gemini-3.5-flash"\n'
_SYNOPSIS_PROVIDERS = 'subtitle_synopsis = "google"\nsubtitle_verify = "google"\n'
_SYNOPSIS_SECTION = """
[profiles.default.subtitle_synopsis]
rewrite_rounds = 2
min_sentences = 5
drop_signal_ratio = 0.3
max_attempts_per_input = 2
call_retry_k = 2
context_rows = 2
"""


def _with_synopsis(text: str, *, models: bool = True, section: bool = True) -> str:
    if models:
        text = text.replace(
            'embedding = "gemini-embedding-001"\n', 'embedding = "gemini-embedding-001"\n' + _SYNOPSIS_MODELS
        ).replace('embedding = "google"\n', 'embedding = "google"\n' + _SYNOPSIS_PROVIDERS, 1)
    if section:
        text += _SYNOPSIS_SECTION
    return text


def _subtitle_work(*, use_subtitle: bool = True) -> OnboardingConfig:
    return OnboardingConfig(
        anime_id=153288,
        wiki_entrypoint="kaiju-no-8.fandom.com",
        block_selection=("episode-summary",),
        anilist_media_ids=(SeasonMediaId(season=1, media_id=153288),),
        use_subtitle=use_subtitle,
    )


def test_registered_use_subtitle_reaches_the_collect_settings(tmp_path, config_path) -> None:
    """자막 사용은 등록이 정한다 — 조립이 그 값을 수집 설정에 싣지 않으면 스위치가 헛돈다."""
    path = tmp_path / "with_synopsis.toml"
    path.write_text(_with_synopsis(_CONFIG), encoding="utf-8")
    _FakeJobStore.next_config = _subtitle_work()
    deps = production.build_production_deps(_env(str(path)))
    assert deps.settings.collect.use_subtitle is True
    assert deps.settings.synopsis is not None
    assert deps.settings.synopsis.min_sentences == 5

    _FakeJobStore.next_config = OnboardingConfig(
        anime_id=153288,
        wiki_entrypoint="kaiju-no-8.fandom.com",
        block_selection=("episode-summary",),
        anilist_media_ids=(SeasonMediaId(season=1, media_id=153288),),
    )
    assert production.build_production_deps(_env(config_path)).settings.collect.use_subtitle is False


def test_registered_subtitle_designation_reaches_the_collect_settings(tmp_path) -> None:
    """자막 지정 회차는 등록 설정이 준다 — 회차 목록과 「N화 이후」 시작점이 수집 설정에 그대로 실린다."""
    path = tmp_path / "with_synopsis.toml"
    path.write_text(_with_synopsis(_CONFIG), encoding="utf-8")
    _FakeJobStore.next_config = replace(
        _subtitle_work(), subtitle_basis_ordinals=(3, 7), subtitle_basis_from=10
    )

    collect = production.build_production_deps(_env(str(path))).settings.collect

    assert (collect.force_subtitle_ordinals, collect.force_subtitle_from) == (frozenset({3, 7}), 10)
    _FakeJobStore.next_config = _subtitle_work()
    collect = production.build_production_deps(_env(str(path))).settings.collect
    assert (collect.force_subtitle_ordinals, collect.force_subtitle_from) == (frozenset(), None)


def test_a_designation_on_a_work_with_subtitle_mode_off_still_assembles(config_path) -> None:
    """자막 보충을 끄면 지정은 지워지지 않고 남는다 — 수집이 판정하지 않아 닿을 곳이 없을 뿐, 조립은 선다."""
    _FakeJobStore.next_config = replace(
        _subtitle_work(use_subtitle=False), subtitle_basis_ordinals=(1,), subtitle_basis_from=5
    )

    collect = production.build_production_deps(_env(config_path)).settings.collect

    assert collect.use_subtitle is False


@pytest.mark.parametrize(
    ("models", "section", "missing"),
    [
        (False, False, "models.subtitle_synopsis"),
        (False, True, "models.subtitle_verify"),
        (True, False, "[subtitle_synopsis]"),
    ],
    ids=["nothing", "section-only", "models-only"],
)
def test_a_subtitle_work_is_refused_without_the_synopsis_assignment(
    tmp_path, models: bool, section: bool, missing: str
) -> None:
    """자막 사용 작품은 두 모델 배정과 절이 다 있어야 조립한다 — 코드 기본값으로 대신 돌지 않는다."""
    path = tmp_path / "partial.toml"
    path.write_text(_with_synopsis(_CONFIG, models=models, section=section), encoding="utf-8")
    _FakeJobStore.next_config = _subtitle_work()
    with pytest.raises(AssemblyIncomplete, match="자막 줄거리 설정 결손") as raised:
        production.build_production_deps(_env(str(path)))
    assert missing in str(raised.value)


def test_a_subtitle_work_refuses_a_database_without_the_synopsis_tables(tmp_path, monkeypatch) -> None:
    """자막 사용 작품은 줄거리 표가 없는 DB면 모델을 부르기 전에 끊는다 — 꺼진 작품은 그 표를 묻지 않는다."""
    from pipeline.store_pg_base import PgDatabase

    real = _REAL_SYNOPSIS_SCHEMA_CHECK
    monkeypatch.setattr(production, "_require_synopsis_schema", real)
    asked: list[str] = []

    def fetchone(self, sql, args=()):
        asked.append(sql)
        return None if "subtitle_synopsis_sentence" in sql else {"ok": 1}

    monkeypatch.setattr(PgDatabase, "fetchone", fetchone)
    path = tmp_path / "with_synopsis.toml"
    path.write_text(_with_synopsis(_CONFIG), encoding="utf-8")

    _FakeJobStore.next_config = _subtitle_work()
    with pytest.raises(AssemblyIncomplete, match="0191"):
        production.build_production_deps(_env(str(path)))

    asked.clear()
    _FakeJobStore.next_config = _subtitle_work(use_subtitle=False)
    production.build_production_deps(_env(str(path)))
    assert not any("subtitle_synopsis" in sql for sql in asked)


def test_production_injects_the_postgres_synopsis_store(config_path) -> None:
    """줄거리 판은 잡을 넘어 남아야 한다 — 한 번 만든 줄거리는 고정이라는 규칙이 PG 슬롯에 기댄다."""
    from pipeline.subtitle.synopsis.store_pg import PostgresSynopsisStore

    deps = production.build_production_deps(_env(config_path))
    assert isinstance(deps.stores.synopsis, PostgresSynopsisStore)


def test_a_work_without_subtitle_mode_assembles_without_the_synopsis_assignment(config_path) -> None:
    """자막 사용이 꺼진 작품(운영 전부)은 절·배정이 없어도 종전대로 조립한다."""
    _FakeJobStore.next_config = _subtitle_work(use_subtitle=False)
    deps = production.build_production_deps(_env(config_path))
    assert deps.settings.synopsis is None
    assert "subtitle_synopsis" not in dict(deps.settings.model_identity)


def test_url_shaped_entrypoint_is_reduced_to_its_host(config_path) -> None:
    """등록 표면이 서기 전에 들어간 행은 전체 URL을 담고 있다 — 재발사가 거기서 막히면 안 된다."""
    _FakeJobStore.next_config = OnboardingConfig(
        anime_id=101922,
        wiki_entrypoint="https://onepiece.fandom.com/wiki/Main",
        block_selection=("episode-summary",),
        anilist_media_ids=(SeasonMediaId(season=1, media_id=21),),
    )
    deps = production.build_production_deps(_env(config_path))
    assert deps.sources.fandom._transport.wiki_host == "onepiece.fandom.com"


def test_optional_sources_are_recorded_as_unwired(config_path) -> None:
    """선택 자산 미배선은 조용히 넘어가지 않고 조립 결과에 사실로 남는다."""
    env = _env(config_path)
    env.pop("TMDB_API_KEY")
    production.build_production_deps(env)
    unwired = " ".join(production.HANDLES.unwired)
    assert "tmdb" in unwired
    assert "langfuse" in unwired
    # 카탈로그는 이제 배선된다(06 delta payload 형태가 결정론 경로로 고정).
    assert "song_catalog" not in unwired


def test_song_link_track_is_wired_from_the_delta_backed_catalog(config_path) -> None:
    """ — 곡 목록 원천이 서면서 링크 트랙이 실제로 선다(카탈로그·설정·저장소 3종 충족)."""
    deps = production.build_production_deps(_env(config_path))
    assert deps.sources.song_catalog is not None
    assert deps.settings.song_link is not None
    assert build_pipeline(deps).song_link is not None


def test_translation_cache_is_injected(config_path) -> None:
    """ — 실 번역 LLM 배선에서는 캐시 주입이 필수다(미주입 = 전량 재번역)."""
    deps = production.build_production_deps(_env(config_path))
    assert deps.stores.translation is not None


@pytest.fixture
def no_exit_flush(monkeypatch):
    """조립이 다는 종료 flush를 테스트에서는 등록하지 않는다 — 인터프리터 종료 시 실 HTTP 0."""
    import atexit

    monkeypatch.setattr(atexit, "register", lambda *args, **kwargs: None)


@pytest.fixture
def run_trace():
    """런 트레이스 채널 — 프로덕션에서는 라이프사이클이 잡 시작에 세팅한 뒤 조립이 일어난다.

    조립은 노드 레지스트리 첫 접근(러너 안)에서 지연 수행되므로, 실 실행에서 이 채널은 이미 서 있다.
    """
    from observability.trace import set_current_run_trace

    set_current_run_trace("run-job-derived")
    yield "run-job-derived"
    set_current_run_trace(None)


def _langfuse_env(config_path: str) -> dict[str, str]:
    return _env(
        config_path,
        LANGFUSE_BASE_URL="https://lf.test",
        LANGFUSE_PUBLIC_KEY="pk",
        LANGFUSE_SECRET_KEY="sk",
    )


def test_langfuse_is_wired_when_credentials_exist(config_path, run_trace, no_exit_flush) -> None:
    production.build_production_deps(_langfuse_env(config_path))
    assert production.HANDLES.langfuse is not None
    assert not any("langfuse" in item for item in production.HANDLES.unwired)


def test_the_export_binds_the_job_derived_run_trace(config_path, run_trace, no_exit_flush) -> None:
    """관측 스토어와 잡 행이 같은 id로 이어져야 어드민 딥링크가 성립한다(자체 발급이면 끊긴다)."""
    production.build_production_deps(_langfuse_env(config_path))
    exporter = production.HANDLES.langfuse
    assert exporter.trace_id() == run_trace
    assert exporter.self_issued_trace is False


def test_an_assembly_outside_a_job_says_the_trace_is_not_job_derived(
    config_path, no_exit_flush
) -> None:
    """잡 밖 조립(단발 스크립트·수동 진단)은 폴백이 정당하다 — 대신 그 사실이 조립 결과에 남는다."""
    production.build_production_deps(_langfuse_env(config_path))
    exporter = production.HANDLES.langfuse
    assert any("run trace" in item for item in production.HANDLES.unwired)
    assert exporter.trace_id().startswith("run-")
    assert exporter.self_issued_trace is True


def test_an_unwired_observation_sink_is_rejected_at_assembly(config_path, monkeypatch) -> None:
    """관측 층은 예외를 삼킨다 — 배선이 빠지면 그 축이 조용히 사라지고 런타임에는 신호가 0이다.

    새 조립 경로가 sink 인자를 빠뜨리는 상황을 그대로 만든다: 전송이 관측을 안 쥔 채 서면 재시도·
    타임아웃이 한 건도 없었던 것처럼 보이는 런이 나온다(청구서와 트레이스가 갈린 채 침묵).
    """
    real_transport = production.HttpLlmTransport
    monkeypatch.setattr(
        production,
        "HttpLlmTransport",
        lambda **kwargs: real_transport(**{**kwargs, "observer": None}),
    )
    with pytest.raises(AssemblyIncomplete, match="관측 sink 미배선"):
        production.build_production_deps(_env(config_path))


def test_the_wired_assembly_carries_the_same_sink_on_every_llm_boundary(config_path) -> None:
    """콜 축과 시도 축이 다른 sink로 갈리면 한 런의 관측이 두 군데로 흩어진다.

    provider가 둘이 되면서 경계 수가 늘었다 — **라우팅표의 전 클라이언트**를 돌아야 한 provider만
    sink를 물고 다른 쪽은 안 문 상태를 잡는다.
    """
    deps = production.build_production_deps(_env(config_path))
    clients = list(deps.clients.extraction.client_by_model.values())
    assert clients
    sink = clients[0].observer
    assert sink is not None
    for client in clients:
        assert client.observer is sink
        assert client.transport.observer is sink
    assert deps.clients.embedding.observer is sink


# ── provider 배정(모델 이름으로 추측하지 않는다) ──────────────────
def _mixed_config_path(tmp_path) -> str:
    """상위 티어 두 자리만 OpenAI로 옮긴 배정 — 실제로 가려는 형태."""
    doc = _CONFIG.replace(
        'scoring = "gemini-3.1-pro-preview"\nsubtitle_derive = "gemini-3.1-pro-preview"',
        'scoring = "gpt-5.6-terra"\nsubtitle_derive = "gpt-5.6-terra"',
    ).replace(
        "[profiles.default.providers]\ngeneration = \"google\"\nscoring = \"google\"\n"
        "subtitle_derive = \"google\"\nembedding = \"google\"",
        "[profiles.default.providers]\ngeneration = \"google\"\nscoring = \"openai\"\n"
        "subtitle_derive = \"openai\"\nembedding = \"google\"",
    )
    path = tmp_path / "mixed.toml"
    path.write_text(doc, encoding="utf-8")
    return str(path)


def test_each_role_is_routed_to_the_provider_the_config_assigned(tmp_path) -> None:
    """배정표가 라우팅표가 된다 — 경량은 구글에, 상위 티어는 OpenAI에 붙는다."""
    from llm.gemini import GeminiClient
    from llm.openai import OpenAiClient

    path = _mixed_config_path(tmp_path)
    deps = production.build_production_deps(_env(path, OPENAI_API_KEY="sk-test"))
    routed = deps.clients.extraction.client_by_model

    assert isinstance(routed["gemini-3.5-flash"], GeminiClient)
    assert isinstance(routed["gpt-5.6-terra"], OpenAiClient)


def test_both_providers_share_one_call_budget(tmp_path) -> None:
    """상한이 묻는 것은 「이 런이 얼마를 태웠나」다 — provider마다 두면 합계가 두 배여도 통과한다."""
    path = _mixed_config_path(tmp_path)
    deps = production.build_production_deps(_env(path, OPENAI_API_KEY="sk-test"))
    budgets = {
        id(client.transport.budget) for client in deps.clients.extraction.client_by_model.values()
    }
    assert len(budgets) == 1
    assert id(production.HANDLES.llm_budget) in budgets


def test_an_assigned_provider_without_its_credential_refuses_to_assemble(tmp_path) -> None:
    """빈 클라이언트로 대신 돌지 않는다 — 키가 없으면 조립이 거부다(조용한 성공 금지)."""
    path = _mixed_config_path(tmp_path)
    with pytest.raises(AssemblyIncomplete, match="OPENAI_API_KEY"):
        production.build_production_deps(_env(path))


def test_an_unused_provider_credential_is_not_demanded(config_path) -> None:
    """배정표에 없는 provider의 키까지 요구하면 안 쓰는 키가 실행을 막는다."""
    deps = production.build_production_deps(_env(config_path))
    assert deps.clients.extraction.client_by_model


def test_the_rescoring_harness_uses_the_same_provider_assignment(tmp_path) -> None:
    """재채점은 별도 조립이다 — 여기만 provider가 박혀 있으면 배정을 바꾼 날 옛 provider로 나간다."""
    from llm.openai import OpenAiClient

    path = _mixed_config_path(tmp_path)
    scorer = production.build_judge_scorer(_env(path, OPENAI_API_KEY="sk-test"))
    routed = scorer._llm.client_by_model

    assert isinstance(routed[scorer._model], OpenAiClient)


def _claude_config_path(tmp_path, *, max_output_tokens: int | None = 4000) -> str:
    """경량 티어를 Anthropic으로 옮긴 배정 — 구글 키 없이 조립돼야 하는 형태(상위 티어는 OpenAI)."""
    doc = (
        _CONFIG.replace('generation = "gemini-3.5-flash"', 'generation = "claude-haiku-5-5"')
        .replace(
            'scoring = "gemini-3.1-pro-preview"\nsubtitle_derive = "gemini-3.1-pro-preview"\n'
            'embedding = "gemini-embedding-001"',
            'scoring = "gpt-5.6-terra"\nsubtitle_derive = "gpt-5.6-terra"\n'
            'embedding = "text-embedding-3-large"',
        )
        .replace(
            "[profiles.default.providers]\ngeneration = \"google\"\nscoring = \"google\"\n"
            "subtitle_derive = \"google\"\nembedding = \"google\"",
            "[profiles.default.providers]\ngeneration = \"anthropic\"\nscoring = \"openai\"\n"
            "subtitle_derive = \"openai\"\nembedding = \"openai\"",
        )
        .replace("default = 512\n", "default = 0\n")
    )
    if max_output_tokens is not None:
        doc = doc.replace(
            "min_interval_seconds = 0.0\n",
            f"min_interval_seconds = 0.0\nmax_output_tokens = {max_output_tokens}\n",
            1,
        )
    path = tmp_path / "claude.toml"
    path.write_text(doc, encoding="utf-8")
    return str(path)


def test_the_light_tier_can_be_routed_to_anthropic_without_a_google_key(tmp_path) -> None:
    """경량 티어를 Anthropic에 배정하면 그 모델은 Anthropic 클라이언트로 가고, 구글 키는 요구하지 않는다."""
    from llm.anthropic import AnthropicClient
    from llm.openai import OpenAiClient

    path = _claude_config_path(tmp_path)
    env = _env(path, GOOGLE_API_KEY=None, OPENAI_API_KEY="sk-test", ANTHROPIC_API_KEY="sk-ant")
    deps = production.build_production_deps(env)
    routed = deps.clients.extraction.client_by_model

    assert isinstance(routed["claude-haiku-5-5"], AnthropicClient)
    assert isinstance(routed["gpt-5.6-terra"], OpenAiClient)
    # 응답 길이 상한은 잡 설정 값 그대로 — 코드 값이 끼어들지 않는다.
    assert routed["claude-haiku-5-5"].max_tokens == 4000
    # 콜 예산은 provider를 가로질러 하나다.
    assert len({id(c.transport.budget) for c in routed.values()}) == 1


def test_an_anthropic_assignment_without_its_key_refuses_to_assemble(tmp_path) -> None:
    path = _claude_config_path(tmp_path)
    with pytest.raises(AssemblyIncomplete, match="ANTHROPIC_API_KEY"):
        production.build_production_deps(_env(path, OPENAI_API_KEY="sk-test"))


def test_an_anthropic_assignment_without_a_length_cap_refuses_to_assemble(tmp_path) -> None:
    """이 provider는 응답 길이 상한이 필수 요청 값이다 — 설정이 비면 코드 값으로 채우지 않고 거부한다."""
    path = _claude_config_path(tmp_path, max_output_tokens=None)
    env = _env(path, OPENAI_API_KEY="sk-test", ANTHROPIC_API_KEY="sk-ant")
    with pytest.raises(AssemblyIncomplete, match="max_output_tokens"):
        production.build_production_deps(env)


def test_call_budget_comes_from_the_job_config(config_path) -> None:
    """콜 상한은 과금 정책이다 — 코드 기본값이 아니라 잡 설정에서 온다."""
    production.build_production_deps(_env(config_path))
    assert production.HANDLES.llm_budget.budget == 100


def test_source_toggle_stops_the_subtitle_adapter(config_path) -> None:
    """ ⓓ — 작품 토글 OFF = 산출 정지. 어댑터 토글은 생성자 인자라 조립 시점에 읽는다."""
    _FakeJobStore.next_config = OnboardingConfig(
        anime_id=101922,
        wiki_entrypoint="w",
        block_selection=("episode-summary",),
        source_toggles={"subs": False},
        anilist_media_ids=(SeasonMediaId(season=1, media_id=101922),),
    )
    deps = production.build_production_deps(_env(config_path))
    assert deps.sources.subtitle.list_mappings(101922) == []
    assert any("subs" in item for item in production.HANDLES.unwired)


def test_source_toggle_on_keeps_the_subtitle_adapter_wired(config_path) -> None:
    deps = production.build_production_deps(_env(config_path))
    assert not any("subs" in item for item in production.HANDLES.unwired)
    assert deps.sources.subtitle is not None


def test_forward_vocab_reaches_the_assembled_settings_and_union(config_path) -> None:
    """설정의 forward-vocab이 조립 settings를 지나 중앙 union 판정까지 닿는다 — 주입 인자 한 줄이
    빠지면 운영이 다시 상시 공집합(이 배선이 고친 바로 그 상태)인데 로더 테스트만으로는 못 잡는다."""
    deps = production.build_production_deps(_env(config_path))

    assert deps.settings.forward_vocab == ("훗날",)
    assembly = build_pipeline(deps)
    assert assembly.safety.is_forward_vocab("훗날") is True
    assert assembly.safety.is_forward_vocab("무관어휘") is False


def test_the_call_budget_scales_with_the_requested_episode_count():
    """콜 상한은 회차 수에 비례한다 — 고정값이면 회차가 늘 때 같은 자리에서 다시 막힌다.

    실측(진격의 거인 25화 온보딩): 완주에 9,227콜이 필요한데 고정 3,000에서 끊겨 물질화 번역이 전량
    거부됐고, 그 거부가 「번역 실패」로 위장돼 격리율 차단으로 나타났다.
    """
    from pipeline.production import _call_budget_for

    config = _llm_config_for_budget(base=3000, per_episode=550)
    assert _call_budget_for({"YRIS_EPISODE_RANGE": "1-25"}, config) == 3000 + 550 * 25
    assert _call_budget_for({"YRIS_EPISODE_RANGE": "3-4"}, config) == 3000 + 550 * 2
    assert _call_budget_for({"YRIS_EPISODE_RANGE": "7"}, config) == 3000 + 550


def test_the_call_budget_override_only_raises_the_computed_budget():
    """새 회차 없이 규칙·병합만 반영하는 잡은 요청 회차가 0이라 기본 예산에 멈춘다 — 예산만 올리는 채널.

    회차 구간을 넓혀 예산을 올리면 매핑 검증·수집 준비가 전 회차로 다시 돈다. 낮추는 채널은 아니다.
    """
    from pipeline.production import _call_budget_for

    config = _llm_config_for_budget(base=3000, per_episode=550)
    assert _call_budget_for({"YRIS_CALL_BUDGET": "8000"}, config) == 8000
    assert _call_budget_for({"YRIS_CALL_BUDGET": "100", "YRIS_EPISODE_RANGE": "7"}, config) == 3550
    assert _call_budget_for({"YRIS_CALL_BUDGET": "many"}, config) == 3000


def test_an_unreadable_episode_range_falls_back_to_the_base_budget():
    """범위를 못 읽으면 **조립 시점엔** 기본 예산이다 — 모르는 값으로 상한을 부풀리지 않는다.

    실효 수는 collect가 축을 확정하는 순간 같은 산식으로 상향한다(`_call_budget_rescaler`) —
    그때까지 기본값이 과금 가드로 남는다."""
    from pipeline.production import _call_budget_for

    config = _llm_config_for_budget(base=3000, per_episode=550)
    for raw in ("", "전체", "a-b"):
        assert _call_budget_for({"YRIS_EPISODE_RANGE": raw}, config) == 3000
    assert _call_budget_for({}, config) == 3000


def test_the_call_budget_can_only_be_raised_never_lowered():
    """상한 상향은 단조다 — 실측(collect 실효 수)이 조립 산정보다 작아도 줄이지 않는다.

    줄이면 같은 런에서 검사 시점에 따라 통과·거부가 갈린다(상한은 과금 가드지 계획표가 아니다)."""
    from llm.transport import LlmCallBudget

    budget = LlmCallBudget(budget=100)
    budget.raise_to(150)
    assert budget.budget == 150
    budget.raise_to(120)  # 감소 방향 — 무시
    assert budget.budget == 150


def test_the_rescaler_raises_the_budget_with_the_effective_count():
    """범위 미지정 발주의 해소 — collect가 확정한 실효 회차 수로 같은 산식(기본+계수×수)을 다시 세운다."""
    from llm.transport import LlmCallBudget
    from pipeline.production import _call_budget_rescaler

    config = _llm_config_for_budget(base=3000, per_episode=550)
    budget = LlmCallBudget(budget=3000)  # 범위 미지정 조립 = 기본 예산
    rescale = _call_budget_rescaler(budget, config)
    rescale(25)
    assert budget.budget == 3000 + 550 * 25
    rescale(2)  # 더 작은 실측이 뒤에 와도 줄지 않는다
    assert budget.budget == 3000 + 550 * 25
    rescale(0)
    assert budget.budget == 3000 + 550 * 25


def _llm_config_for_budget(*, base: int, per_episode: int):
    import tomllib

    from llm.config import load_llm_config

    doc = tomllib.loads(_CONFIG.replace(
        "call_budget = 100", f"call_budget = {base}"
    ).replace("call_budget_per_episode = 10", f"call_budget_per_episode = {per_episode}"))
    return load_llm_config(doc, "default")
