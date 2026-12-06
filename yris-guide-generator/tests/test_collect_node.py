"""collect 노드 통합 — Node 인터페이스(plan/run/exists/verdict) 배선.

케이스 17(API 에러 예외 승격 + 상태 마커·경보)·25(산출 계약 ⓐ·ⓑ — 원문 비저장 + 스탬프·provenance).
+ coords['n'] 계약·차단형 verdict(갭 0·빈-plot) 통합. 실 소스 호출 0(픽스처 트랜스포트).
"""

from __future__ import annotations

import re
import uuid
from dataclasses import dataclass, fields, replace
from datetime import UTC, datetime
from types import SimpleNamespace

import pytest
from adapters.anilist import AniListAdapter
from adapters.base import AdapterError
from adapters.fandom import FandomAdapter
from adapters.http_fandom import FandomTransport
from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.job import EpisodeRange, JobSpec, JobType
from orchestration.nodes import NodeContext, TerminationCharacter
from pipeline.collect.node import CollectAdapters, CollectNode
from pipeline.collect.plot_basis import (
    ISOLATION_SUBTITLE_SYNOPSIS_UNAVAILABLE,
    PLOT_BASIS_SUBTITLE,
    PLOT_BASIS_WIKI,
    REASON_ALREADY_EXTRACTED,
    REASON_FORCED_SUBTITLE,
    REASON_THIN_WIKI_PLOT,
    REASON_WIKI_PLOT_SUFFICIENT,
    THIN_WIKI_PLOT_CHARS,
    PlotBasisDecision,
)
from pipeline.collect.settings import CollectSettings
from pipeline.collect.store import CollectionStatus, InMemoryCollectStore, SourceChunk
from pipeline.subtitle.ports import MappingCandidate

from tests.support.builders import config_snapshot
from tests.support.shared_wiki import PAGES as SHARED_WIKI_PAGES
from tests.support.shared_wiki import SharedWikiClient, shared_wiki_session
from tests.support.wiki_fixtures import (
    ANIME_JJK,
    SHORT_PLOT_SETTINGS,
    FakeTransport,
    build_fandom_jjk,
    error_plot_transport,
    no_sleep,
)

_CORRECTED_AT = datetime(2026, 7, 28, 10, 0, tzinfo=UTC)  # 교정 시각(주입값)


def _job(anime_id: int, *, toggles: dict[str, bool] | None = None) -> JobSpec:
    return JobSpec(
        job_id=uuid.UUID(int=anime_id),
        job_type=JobType.ONBOARDING,
        anime_id=anime_id,
        episode_range=EpisodeRange(),  # 전체(온보딩 기본)
        source_toggles=toggles or {},
    )


def _ctx(job: JobSpec) -> tuple[NodeContext, CollectingAlertSink]:
    sink = CollectingAlertSink()
    observer = RunObserver.for_job(job.job_id, sink)
    return NodeContext(job=job, config=config_snapshot(), observer=observer), sink


def _run_all(node: CollectNode, job: JobSpec, ctx: NodeContext) -> None:
    for unit in node.plan(job, ctx.config):
        node.run(unit, ctx)


def _single_ep_page() -> dict[str, object]:
    return {"title": "Episode 1", "raw_number": 1, "season": 1, "is_redirect": False, "revision": "r1"}


def test_plan_emits_units_with_ordinal_coords_contract() -> None:
    """coords['n'] = 통산 회차 int 계약(증분 시작점 산출의 축 — 생략·개명 시 무증상 파손)."""
    node = CollectNode(settings=SHORT_PLOT_SETTINGS, adapters=CollectAdapters(fandom=build_fandom_jjk()))
    job = _job(ANIME_JJK)
    units = node.plan(job, config_snapshot())
    assert [u.coords["n"] for u in units] == [1, 2, 3, 4, 5, 6]
    assert all(isinstance(u.coords["n"], int) for u in units)  # coords['n']=통산 회차 int 계약
    assert units[0].key == "collect:episode:n=1,rev=jjk-r1"  # content-addressed by 리비전
    assert units[0].coords["rev"] == "jjk-r1"


def test_plan_filters_units_to_requested_episode_range() -> None:
    """plan은 편입 회차 중 요청 구간에 든 것만 단위로 낸다(구간 파라미터 소비)."""
    node = CollectNode(settings=SHORT_PLOT_SETTINGS, adapters=CollectAdapters(fandom=build_fandom_jjk()))
    job = JobSpec(
        job_id=uuid.UUID(int=1),
        job_type=JobType.ONBOARDING,
        anime_id=ANIME_JJK,
        episode_range=EpisodeRange(start=2, end=4),
    )
    units = node.plan(job, config_snapshot())
    assert [u.coords["n"] for u in units] == [2, 3, 4]


def test_run_persists_sanitized_chunk_with_stamp_and_provenance() -> None:
    """케이스 25(ⓑ) — 전 산출 레코드에 episode_ordinal·provenance{source,revision} 존재."""
    store = InMemoryCollectStore()
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk()),
        store=store,
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)
    _run_all(node, job, ctx)
    chunk = store.get_source_chunk(ANIME_JJK, 3)
    assert chunk is not None
    assert chunk.episode_ordinal == 3
    assert chunk.provenance.source == "fandom"
    assert chunk.provenance.revision == "jjk-r3"


def test_source_chunk_record_has_no_raw_prose_field() -> None:
    """케이스 25(ⓐ) — source_chunk는 살균 산출만 담고 원문(raw) 필드가 구조적으로 없다(원문 비저장)."""
    field_names = {f.name for f in fields(SourceChunk)}
    assert "sanitized_text" in field_names
    assert not (field_names & {"raw", "raw_prose", "prose", "raw_text", "subtitle"})


def test_run_stores_sanitized_not_raw_when_future_reference_present() -> None:
    """케이스 25(ⓐ) — 미래 참조 문장이 있으면 원문 그대로가 아니라 드롭된 살균본이 저장된다."""
    transport = FakeTransport(
        responses={
            "episodes_category": {"pages": [_single_ep_page()]},
            "allpages": {"pages": [_single_ep_page()]},
            "profile": {"headings": []},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        plots={1: ("Present event happens.\nBut in Episode 99 the hero dies.", "r1")},
    )
    store = InMemoryCollectStore()
    fandom = FandomAdapter(transport, backoff=no_sleep())
    node = CollectNode(settings=SHORT_PLOT_SETTINGS, adapters=CollectAdapters(fandom=fandom), store=store)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)
    _run_all(node, job, ctx)
    chunk = store.get_source_chunk(ANIME_JJK, 1)
    assert chunk is not None
    assert "Episode 99" not in chunk.sanitized_text  # 미래 참조 문장 드롭(원문 그대로 저장 아님)
    assert len(chunk.dropped_markers) == 1  # 드롭 마커 존재(조용한 드롭 금지)


def test_run_promotes_api_error_and_records_failed_state_and_alert() -> None:
    """케이스 17 — 수집 API 에러 예외 승격(빈 데이터 성공 금지) + 상태 마커(failed)·경보 존재."""
    store = InMemoryCollectStore()
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=FandomAdapter(error_plot_transport(500), backoff=no_sleep())),
        store=store,
    )
    job = _job(ANIME_JJK)
    ctx, sink = _ctx(job)
    units = node.plan(job, ctx.config)
    with pytest.raises(AdapterError):  # 예외 승격 — 빈 데이터로 성공 처리하지 않음
        node.run(units[0], ctx)
    states = {s.episode_ordinal: s.status for s in store.get_states(ANIME_JJK)}
    assert states[1] == CollectionStatus.FAILED  # 상태 마커
    assert sink.of_kind(MarkerKind.NODE_EXCEPTION)  # 집계 경보


def test_verdict_is_blocking_and_satisfied_for_contiguous_axis() -> None:
    """통합 — 연속 축·빈-plot 없음이면 차단형 종료 조건 충족(다음 단계 진입 허용)."""
    node = CollectNode(settings=SHORT_PLOT_SETTINGS, adapters=CollectAdapters(fandom=build_fandom_jjk()))
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)
    _run_all(node, job, ctx)
    verdict = node.verdict(job)
    assert verdict.character == TerminationCharacter.BLOCKING
    assert verdict.satisfied
    assert verdict.detail["gaps"] == []


def test_verdict_fails_when_empty_plot_ratio_exceeds_threshold() -> None:
    """케이스 19(통합) — 빈-plot 비율 초과 시 차단형 종료 조건 미달(런 실패 판정)."""
    # 전 회차 빈 줄거리 → 빈-plot 비율 100% > 임계.
    transport = build_fandom_jjk()
    for ordinal in (1, 2, 3, 4, 5, 6):
        transport._transport.plots[ordinal] = ("", f"jjk-r{ordinal}")
    node = CollectNode(settings=SHORT_PLOT_SETTINGS, adapters=CollectAdapters(fandom=transport))
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)
    _run_all(node, job, ctx)
    verdict = node.verdict(job)
    assert not verdict.satisfied
    assert verdict.detail["empty_plot_exceeded"]


def test_exists_reports_chunk_presence_after_run() -> None:
    """2단 검증 ② — run 후 해당 회차 source_chunk 존재를 exists가 보고(재개 스킵 재료)."""
    node = CollectNode(settings=SHORT_PLOT_SETTINGS, adapters=CollectAdapters(fandom=build_fandom_jjk()))
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)
    units = node.plan(job, ctx.config)
    assert not node.exists(units[0])  # run 전 미존재
    node.run(units[0], ctx)
    assert node.exists(units[0])  # run 후 존재


def test_rerun_same_revision_is_idempotent_skip() -> None:
    """케이스 26(통합) — 같은 리비전 재실행은 멱등 스킵(source_chunk 덮어쓰기 아님)."""
    store = InMemoryCollectStore()
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk()),
        store=store,
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)
    unit = node.plan(job, ctx.config)[0]
    first = node.run(unit, ctx)
    second = node.run(unit, ctx)
    assert first.detail["write"] == "written"
    assert second.detail["write"] == "skipped"  # 멱등 — 중복 산출 0


def test_node_persists_title_asset_for_every_axis_entry_without_tmdb() -> None:
    """케이스 21(통합) — TMDB 어댑터 부재여도 전 회차 제목 자산이 축 전체에 산출된다(end-to-end)."""
    store = InMemoryCollectStore()
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk()),
        store=store,
    )  # tmdb=None
    job = _job(ANIME_JJK)
    node.prepare(job)
    titles = store.get_episode_titles(ANIME_JJK)
    assert [t.ordinal for t in titles] == [1, 2, 3, 4, 5, 6]  # 전 회차(제목 미확보라도 항목 존재)
    assert all(t.exposure == "all" for t in titles)


def test_node_isolates_unmapped_tmdb_into_correction_queue_with_marker() -> None:
    """케이스 28(통합) — 노드가 TMDB 매핑 불가를 수동 교정 큐(episode_source_mapping)로 격리 + fail-loud
    마커 영속. Fandom 축·나머지 진행(런 미차단) — 조용한 드롭 금지."""
    from tests.support.wiki_fixtures import tmdb_transport

    store = InMemoryCollectStore()
    tmdb_eps = [
        # 방영일 일치(JJK ep1 = 2020-10-03) → 결합
        {"title_en": "Ryomen Sukuna", "air_date": "2020-10-03", "season": 1, "number": 1, "revision": "t1"},
        # 스페셜(축에 없는 방영일) → 매핑 불가
        {"title_en": "Special", "air_date": "2099-01-01", "season": 2, "number": 9, "revision": "t1"},
    ]
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk(), tmdb=tmdb_transport(tmdb_eps)),
        store=store,
    )
    job = _job(ANIME_JJK)
    node.prepare(job)
    queue = store.unmapped_source_queue(ANIME_JJK)
    assert len(queue) == 1  # 미매핑 격리(축 미결합)
    assert queue[0].episode_ordinal is None
    assert queue[0].marker == "tmdb_mapping_unresolved"  # fail-loud 마커 영속
    assert [e.ordinal for e in store.get_axis(ANIME_JJK)] == [1, 2, 3, 4, 5, 6]  # Fandom 축 미차단


def test_unmapped_row_keeps_the_source_title_and_air_date_for_the_admin_queue() -> None:
    """실패분은 축에 결합되지 않아 그 항목의 제목·방영일이 어디에도 남지 않았다.

    남기지 않으면 교정 큐의 행은 내부 식별 코드와 실패 사유만 들고 있고, 어드민은 「이 항목이 무슨
    회차인가」를 확인하러 소스 사이트를 따로 열어야 한다(확정 UX가 성립하지 않는다).
    """
    from tests.support.wiki_fixtures import tmdb_transport

    store = InMemoryCollectStore()
    tmdb_eps = [
        {
            "title_en": "Nightmare Luffy",
            "title_ko": "악몽의 루피",
            "air_date": "2099-01-01",
            "season": 2,
            "number": 13,
            "revision": "t1",
        }
    ]
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk(), tmdb=tmdb_transport(tmdb_eps)),
        store=store,
    )
    node.prepare(_job(ANIME_JJK))

    row = store.unmapped_source_queue(ANIME_JJK)[0]
    assert (row.source_title_en, row.source_title_ko, row.source_air_date) == (
        "Nightmare Luffy",
        "악몽의 루피",
        "2099-01-01",
    )


def test_node_binds_the_confirmed_source_mapping_into_the_episode_title_asset() -> None:
    """(통합) — 어드민 확정이 **회차 제목 자산까지** 닿는다(기록만 남기면 큐만 비고 제목은 NULL).

    결정적 키로는 영영 안 붙는 스페셜을 확정하면, 다음 수집이 그 확정을 매칭 0순위로 되싣어 TMDB
    제목이 그 통산에 결합된다. 확정분이 재수집에서 미해소로 되돌아가지도 않는다(수기 우선).
    """
    from pipeline.collect.commands import make_source_mapping_correct_digester

    from tests.support.wiki_fixtures import tmdb_transport

    store = InMemoryCollectStore()
    tmdb_eps = [
        {"title_en": "Special", "title_ko": "스페셜", "air_date": "2099-01-01",
         "season": 2, "number": 9, "revision": "t1"},
    ]
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk(), tmdb=tmdb_transport(tmdb_eps)),
        store=store,
    )
    job = _job(ANIME_JJK)
    node.prepare(job)
    assert [q.source_key for q in store.unmapped_source_queue(ANIME_JJK)] == ["s2e9"]
    titles = {t.ordinal: t.title_en for t in store.get_episode_titles(ANIME_JJK)}
    assert titles[3] is None  # 확정 전 — 회차명 재료 0

    # 어드민 확정 소화(러너의 명령 소화 경계 = 증분 잡 노드 루프 앞).
    command = SimpleNamespace(
        target_key={"anime_id": ANIME_JJK, "source": "tmdb", "source_key": "s2e9"},
        correction={"ordinal": 3},
    )
    assert make_source_mapping_correct_digester(store)(command, None) is True

    node._axis_results.clear()  # 다음 잡의 재수집(같은 노드 인스턴스의 캐시 무효화)
    node.prepare(job)
    assert store.unmapped_source_queue(ANIME_JJK) == []  # 확정분이 큐로 되돌아오지 않는다
    titles = {t.ordinal: t.title_en for t in store.get_episode_titles(ANIME_JJK)}
    assert titles[3] == "Special"  # 확정한 통산에 TMDB 제목이 결합


def test_verdict_blocks_when_axis_has_ordinal_gap() -> None:
    """케이스 9(통합) — 통산 축 갭이 있으면 차단형 verdict 미충족(다음 단계 진입 차단, fail-loud)."""
    pages = [
        _single_ep_page() | {"title": "Episode 1", "raw_number": 1},
        _single_ep_page() | {"title": "Episode 2", "raw_number": 2},
        _single_ep_page() | {"title": "Episode 4", "raw_number": 4},  # 통산 3 누락 → 갭
    ]
    transport = FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "profile": {"headings": []},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        plots={n: (f"Ep {n} plot.", f"r{n}") for n in (1, 2, 4)},
    )
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=FandomAdapter(transport, backoff=no_sleep())),
        store=InMemoryCollectStore(),
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)
    _run_all(node, job, ctx)
    verdict = node.verdict(job)
    assert verdict.character == TerminationCharacter.BLOCKING
    assert not verdict.satisfied  # 갭 → 차단형 종료 조건 미달
    assert verdict.detail["gaps"] == [3]


def test_image_toggle_off_skips_s3_load_in_node() -> None:
    """케이스 24(통합) — anilist_image 토글 off면 노드가 이미지 fetch·S3 적재를 건너뛴다."""
    from pipeline.collect.assets import LocalImageStore

    from tests.support.wiki_fixtures import anilist_transport

    image_store = LocalImageStore()
    characters = [{"entity_ref": "jjk:gojo", "image_url": "u", "first_seen_ordinal": 1}]
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(
            fandom=build_fandom_jjk(),
            anilist=anilist_transport(characters),
        ),
        store=InMemoryCollectStore(),
        image_store=image_store,
    )
    job = _job(ANIME_JJK, toggles={"anilist_image": False})
    node.prepare(job)
    assert image_store.loaded == {}  # 토글 off → S3 적재 0


def test_image_adapter_defaults_off_when_toggle_unspecified() -> None:
    """결함 7 — 저작권 격리 이미지 어댑터는 설정 침묵 시 **기본 비활성**(명시 활성만, fail-safe).

    source_toggles에 anilist_image가 없으면 이미지 미수집·S3 미적재 — 저작권 미확정 이미지 침묵 적재 방지.
    """
    from pipeline.collect.assets import LocalImageStore

    from tests.support.wiki_fixtures import anilist_transport

    image_store = LocalImageStore()
    characters = [{"entity_ref": "jjk:gojo", "image_url": "u", "first_seen_ordinal": 1}]
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk(), anilist=anilist_transport(characters)),
        store=InMemoryCollectStore(),
        image_store=image_store,
    )
    node.prepare(_job(ANIME_JJK, toggles={}))  # 토글 미지정 → 기본 비활성
    assert image_store.loaded == {}  # S3 적재 0(명시 활성 없이는 적재 안 함)


def test_image_adapter_collects_when_explicitly_enabled() -> None:
    """결함 7(경계) — 명시 활성(anilist_image=True) 시에만 이미지 수집·S3 적재."""
    from pipeline.collect.assets import LocalImageStore

    from tests.support.wiki_fixtures import anilist_transport

    image_store = LocalImageStore()
    characters = [{"entity_ref": "jjk:gojo", "image_url": "u", "first_seen_ordinal": 1}]
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk(), anilist=anilist_transport(characters)),
        store=InMemoryCollectStore(),
        image_store=image_store,
    )
    node.prepare(_job(ANIME_JJK, toggles={"anilist_image": True}))  # 명시 활성
    import hashlib

    pseudo_hash = hashlib.sha256(b"u").hexdigest()[:16]
    assert image_store.loaded == {f"character/101/jjk:gojo.{pseudo_hash}.img": "u"}  # 명시 활성 → S3 적재


# ── 작품·회차 메타(케이스 30~32) ─────────────────
def test_node_persists_anime_meta_titles_and_episode_names() -> None:
    """케이스 30(통합) — 노드가 AniList 3종 + TMDB KO를 `anime_meta`에, 회차명을 회차 축에 영속한다."""
    from tests.support.wiki_fixtures import anilist_transport, tmdb_transport

    store = InMemoryCollectStore()
    tmdb_eps = [
        {"title_en": "Ryomen Sukuna", "title_ko": "1화", "air_date": "2020-10-03", "revision": "t1"}
    ]
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(
            fandom=build_fandom_jjk(),
            tmdb=tmdb_transport(tmdb_eps, title_ko="주술회전"),
            anilist=anilist_transport([], titles={"native": "呪術廻戦", "romaji": "Jujutsu Kaisen"}),
        ),
        store=store,
    )
    node.prepare(_job(ANIME_JJK))

    meta = store.get_anime_meta(ANIME_JJK)
    assert meta is not None
    assert (meta.title_native, meta.title_romaji, meta.title_ko) == ("呪術廻戦", "Jujutsu Kaisen", "주술회전")
    assert meta.title_ko_provenance == "collected"
    episodes = store.get_anime_meta_episodes(ANIME_JJK)
    assert [r.episode_ordinal for r in episodes] == [1, 2, 3, 4, 5, 6]  # 전 회차 행(교정 대상·목록 표면)
    assert episodes[0].episode_title_ko == "1화"  # 방영일 매칭된 회차만 제목 확보


def test_node_collects_titles_even_when_image_toggle_is_off() -> None:
    """작품 타이틀은 **저작권 토글 축이 아니다** — 이미지 토글 off에서도 수집된다(유도 체인 입력).

    같은 어댑터라는 이유로 토글에 묶으면 이미지 미확정 작품에서 로스터 진입점 유도가 통째로 죽는다.
    """
    from tests.support.wiki_fixtures import anilist_transport

    store = InMemoryCollectStore()
    characters = [{"entity_ref": "jjk:gojo", "image_url": "u", "first_seen_ordinal": 1}]
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(
            fandom=build_fandom_jjk(),
            anilist=anilist_transport(characters, titles={"romaji": "Jujutsu Kaisen"}),
        ),
        store=store,
    )
    node.prepare(_job(ANIME_JJK, toggles={"anilist_image": False}))  # 이미지 비활성

    meta = store.get_anime_meta(ANIME_JJK)
    assert meta is not None and meta.title_romaji == "Jujutsu Kaisen"
    assert store.get_image_assets(ANIME_JJK) == []  # 이미지는 토글대로 미수집(ⓓ)


def test_node_collects_character_names_even_when_image_toggle_is_off() -> None:
    """캐릭터 이름 2표기도 **저작권 토글 축이 아니다** — 이미지 비활성에서도 수집된다.

    이름을 이미지 토글에 묶으면 이미지 미확정 작품에서 로마자 병기와 가나 자막을 잇는 유일한 축이
    사라져, 원문이 이미 부른 이름이 전 회차 마스킹으로 남는다(작품 타이틀과 같은 갈래).
    """
    from tests.support.wiki_fixtures import anilist_transport

    store = InMemoryCollectStore()
    characters = [
        {
            "entity_ref": "jjk:gojo",
            "image_url": "u",
            "first_seen_ordinal": 1,
            "name_full": "Satoru Gojo",
            "name_native": "五条悟",
        }
    ]
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk(), anilist=anilist_transport(characters)),
        store=store,
    )
    node.prepare(_job(ANIME_JJK, toggles={"anilist_image": False}))  # 이미지 비활성

    names = store.get_character_names(ANIME_JJK)
    assert [(n.name_full, n.name_native) for n in names] == [("Satoru Gojo", "五条悟")]
    assert store.get_image_assets(ANIME_JJK) == []  # 이미지는 토글대로 미수집(ⓓ)


def test_node_meta_is_non_blocking_without_title_sources() -> None:
    """케이스 31(통합) — 메타 소스 부재도 비차단: 미확보 행만 남고 축 수집은 정상 완주한다."""
    store = InMemoryCollectStore()
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk()),
        store=store,
    )
    node.prepare(_job(ANIME_JJK))

    meta = store.get_anime_meta(ANIME_JJK)
    assert meta is not None and meta.title_ko is None  # KO 미확보 = null(잡 실패 아님)
    assert len(store.get_anime_meta_episodes(ANIME_JJK)) == 6


def test_node_recollection_preserves_manual_meta_corrections() -> None:
    """케이스 32(통합) — 재수집(prepare 재실행)이 수기 교정값을 덮지 않는다."""
    from tests.support.wiki_fixtures import tmdb_transport

    store = InMemoryCollectStore()
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk(), tmdb=tmdb_transport([], title_ko="옛 제목")),
        store=store,
    )
    job = _job(ANIME_JJK)
    node.prepare(job)
    store.correct_anime_meta(ANIME_JJK, "title_ko", "사람이 고친 제목", at=_CORRECTED_AT)

    node.prepare(job)  # 재수집

    assert store.get_anime_meta(ANIME_JJK).title_ko == "사람이 고친 제목"


def test_node_meta_is_non_blocking_when_tmdb_response_has_no_ko_title() -> None:
    """케이스 31(실경로) — TMDB가 응답하되 ko-KR 작품명이 없는 작품.

    어댑터 부재 경로(`show=None`)만 검증하면 `fetch_show_meta`가 실제로 호출돼 결측을 돌려주는
    경로가 통째로 비검증으로 남는다 — 케이스의 입력은 "ko-KR 부재 작품"이지 "TMDB 미배선"이 아니다.
    """
    from tests.support.wiki_fixtures import tmdb_transport

    store = InMemoryCollectStore()
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk(), tmdb=tmdb_transport([], title_ko=None)),
        store=store,
    )
    node.prepare(_job(ANIME_JJK))  # 예외·차단 없이 완주

    meta = store.get_anime_meta(ANIME_JJK)
    assert meta is not None
    assert meta.title_ko is None and meta.title_ko_provenance is None
    assert len(store.get_anime_meta_episodes(ANIME_JJK)) == 6  # 회차 축 수집은 정상 진행


def test_verdict_blocks_when_no_episode_was_discovered() -> None:
    """회차를 하나도 못 찾은 수집은 실패다 — 갭·빈-plot이 잴 것이 없어 종전에는 0회차로 통과했다."""
    transport = FakeTransport(
        responses={
            "episodes_category": {"pages": []},
            "allpages": {"pages": []},
            "profile": {"headings": []},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
    )
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=FandomAdapter(transport, backoff=no_sleep())),
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert verdict.character is TerminationCharacter.BLOCKING
    assert verdict.satisfied is False
    assert verdict.detail["axis_empty"] is True


def test_verdict_blocks_when_every_discovered_page_is_excluded() -> None:
    """페이지는 찾았는데 번호를 하나도 못 읽은 경우도 빈 축이다(엣지러너 실측 — 10페이지 전부 무번호)."""
    pages = [
        {"title": "Let You Down", "raw_number": None, "season": None, "is_redirect": False, "revision": "r"}
    ]
    transport = FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": []},
            "profile": {"headings": []},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
    )
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=FandomAdapter(transport, backoff=no_sleep())),
    )
    job = _job(ANIME_JJK)

    node.prepare(job)
    verdict = node.verdict(job)

    assert verdict.satisfied is False
    assert verdict.detail["axis_empty"] is True
    assert verdict.detail["axis_excluded"] == {"no_number": 1}
    assert verdict.detail["axis_excluded_sample"] == [["Let You Down", "no_number"]]


def test_verdict_does_not_report_an_empty_axis_for_a_collected_work() -> None:
    node = CollectNode(settings=SHORT_PLOT_SETTINGS, adapters=CollectAdapters(fandom=build_fandom_jjk()))
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)
    _run_all(node, job, ctx)
    assert "axis_empty" not in node.verdict(job).detail


# ── 시즌 채움(시즌 없는 위키 — AniList 시즌별 회차 수) ─────────────────
_SEASONLESS_AIR = ("2024-04-13", "2024-04-20", "2025-07-19", "2025-07-26")


def _seasonless_fandom() -> FandomAdapter:
    """회차마다 시즌을 싣지 않는 위키(괴수 8호 유형) — 통산 1~4, 방영일만 있다."""
    pages = [
        {"title": f"Episode {n}", "raw_number": n, "season": None, "air_date": air,
         "is_redirect": False, "revision": f"r{n}"}
        for n, air in enumerate(_SEASONLESS_AIR, start=1)
    ]
    transport = FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "profile": {"headings": ["Plot"]},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        plots={n: (f"Episode {n} plot.", f"r{n}") for n in range(1, 5)},
    )
    return FandomAdapter(transport, backoff=no_sleep())


def _anilist_seasons(*media: tuple[int, int, int | None, str | None]) -> tuple[AniListAdapter, FakeTransport]:
    transport = FakeTransport(
        responses={
            "anilist_season_media": {
                "media": [
                    {"season": s, "media_id": m, "episodes": n, "start_date": d} for s, m, n, d in media
                ]
            },
        }
    )
    return AniListAdapter(transport, backoff=no_sleep()), transport


@dataclass
class _Listing:
    candidates: list[MappingCandidate]

    def list_mappings(self, anime_id: int) -> list[MappingCandidate]:
        return self.candidates


def test_prepare_fills_seasons_from_anilist_counts_when_the_wiki_has_none() -> None:
    store = InMemoryCollectStore()
    anilist, _ = _anilist_seasons((1, 101, 2, "2024-04-13"), (2, 202, 2, "2025-07-19"))
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=_seasonless_fandom(), anilist=anilist),
        store=store,
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)

    axis = store.get_axis(ANIME_JJK)
    assert [(e.season, e.in_season_no) for e in axis] == [(1, 1), (1, 2), (2, 1), (2, 2)]
    assert {e.season_source for e in axis} == {"anilist"}
    verdict = node.verdict(job)
    assert verdict.satisfied is True
    assert verdict.detail["season_fill"] == {"status": "applied", "season_lengths": {"1": 2, "2": 2}}


def test_verdict_blocks_when_the_anilist_cut_does_not_match_the_axis() -> None:
    """AniList 회차 수 합이 축과 다르면 채우지 않고 수집을 세운다 — 시즌 없는 축을 하류로 보내지 않는다."""
    store = InMemoryCollectStore()
    anilist, _ = _anilist_seasons((1, 101, 2, "2024-04-13"), (2, 202, 3, "2025-07-19"))
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=_seasonless_fandom(), anilist=anilist),
        store=store,
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert verdict.character is TerminationCharacter.BLOCKING
    assert verdict.satisfied is False
    assert verdict.detail["season_fill"]["status"] == "blocked"
    assert verdict.detail["season_fill"]["reason"] == "episode_count_mismatch"
    assert {e.season for e in store.get_axis(ANIME_JJK)} == {None}  # 축은 시즌 없이 그대로


def test_prepare_blocks_season_fill_when_a_subtitle_marker_disagrees() -> None:
    """1기 폴더에 S01E03 — 파일 세트는 1기가 3화 이상이라 말한다(우리 경계는 2화). 경계를 믿지 않는다."""
    anilist, _ = _anilist_seasons((1, 101, 2, "2024-04-13"), (2, 202, 2, "2025-07-19"))
    listing = _Listing(
        [
            MappingCandidate(
                source="subs",
                entry="s1",
                file="Show.S01E03.srt",
                entry_url="https://subs.test/entry/1",
                file_url="https://subs.test/f",
                placement_estimates=(3,),
                entry_season=1,
                season_pair=(1, 3),
            )
        ]
    )
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=_seasonless_fandom(), anilist=anilist, subtitle=listing)
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert verdict.satisfied is False
    assert verdict.detail["season_fill"]["reason"] == "subtitle_season_disagree"
    assert "Show.S01E03.srt" in verdict.detail["season_fill"]["detail"]


def _fandom_with_seasons(seasons: tuple[int | None, ...]) -> FandomAdapter:
    """`_seasonless_fandom`과 같은 축에 회차별 시즌만 바꿔 단 위키(Fandom이 나중에 시즌을 단 경우)."""
    pages = [
        {"title": f"Episode {n}", "raw_number": n, "season": season, "air_date": air,
         "is_redirect": False, "revision": f"r{n}"}
        for n, (air, season) in enumerate(zip(_SEASONLESS_AIR, seasons, strict=True), start=1)
    ]
    transport = FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "profile": {"headings": ["Plot"]},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        plots={n: (f"Episode {n} plot.", f"r{n}") for n in range(1, 5)},
    )
    return FandomAdapter(transport, backoff=no_sleep())


def _filled_store(*media: tuple[int, int, int | None, str | None]) -> InMemoryCollectStore:
    """첫 잡이 AniList 회차 수로 시즌을 채워 적재해 둔 저장소(기본 = 2기 괴수 8호 유형)."""
    store = InMemoryCollectStore()
    anilist, _ = _anilist_seasons(*(media or ((1, 101, 2, "2024-04-13"), (2, 202, 2, "2025-07-19"))))
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=_seasonless_fandom(), anilist=anilist),
        store=store,
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)
    _run_all(node, job, ctx)
    assert {e.season_source for e in store.get_axis(ANIME_JJK)} == {"anilist"}
    return store


def test_blocked_fill_keeps_the_anilist_seasons_an_earlier_job_stored() -> None:
    """방영 중 3기를 새로 등록해 회차 수가 비면 채움이 멈춘다 — 앞서 채운 1·2기 좌표는 그대로 남는다.

    축 저장은 덮어쓰기라 그대로 두면 시즌이 NULL로 바뀌고, 게시된 좌표가 무너진다.
    """
    store = _filled_store()
    anilist, _ = _anilist_seasons(
        (1, 101, 2, "2024-04-13"), (2, 202, 2, "2025-07-19"), (3, 303, None, "2026-07-04")
    )
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=_seasonless_fandom(), anilist=anilist),
        store=store,
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    axis = store.get_axis(ANIME_JJK)
    assert [(e.season, e.in_season_no) for e in axis] == [(1, 1), (1, 2), (2, 1), (2, 2)]
    assert {e.season_source for e in axis} == {"anilist"}
    assert verdict.satisfied is False
    assert verdict.detail["season_fill"]["reason"] == "anilist_episodes_unknown"


def test_skipped_single_season_fill_keeps_the_season_an_earlier_job_stored() -> None:
    """단일 시즌 작품(체인소 맨 유형)도 같다 — 앞 잡이 1기로 채운 뒤 AniList 회차 수를 모르게 되면, 건너뛰는
    대신 저장된 1기를 되살리고 멈춘다(그대로 두면 전 회차 시즌이 NULL로 저장되고 수집은 통과한다)."""
    store = _filled_store((1, 101, 4, "2024-04-13"))
    anilist, _ = _anilist_seasons((1, 101, None, "2024-04-13"))
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=_seasonless_fandom(), anilist=anilist),
        store=store,
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    axis = store.get_axis(ANIME_JJK)
    assert [(e.season, e.in_season_no, e.season_source) for e in axis] == [
        (1, n, "anilist") for n in range(1, 5)
    ]
    assert verdict.satisfied is False
    assert verdict.detail["season_fill"]["reason"] == "anilist_seasons_would_be_lost"


def test_partial_fandom_seasons_do_not_erase_the_anilist_seasons_an_earlier_job_stored() -> None:
    """Fandom이 1·4화에만 시즌을 달면 2·3화는 경계가 모호해 시즌이 빈다 — 채운 시즌을 지우지 않고 멈춘다."""
    store = _filled_store()
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=_fandom_with_seasons((1, None, None, 2))),
        store=store,
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    axis = store.get_axis(ANIME_JJK)
    assert [(e.season, e.in_season_no) for e in axis] == [(1, 1), (1, 2), (2, 1), (2, 2)]
    assert verdict.satisfied is False
    assert verdict.detail["season_fill"]["reason"] == "anilist_seasons_would_be_lost"


def test_fandom_labelling_every_episode_takes_over_the_anilist_seasons() -> None:
    """Fandom이 전 회차에 시즌을 달면 Fandom이 정본이 된다(멈추지 않는다)."""
    store = _filled_store()
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=_fandom_with_seasons((1, 1, 2, 2))),
        store=store,
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)

    assert {e.season_source for e in store.get_axis(ANIME_JJK)} == {"fandom"}
    assert "season_fill" not in node.verdict(job).detail


def test_prepare_fills_a_single_registered_season_when_the_count_matches() -> None:
    """등록 시즌이 1기 하나이고 회차 수·첫 화 방영일이 축과 맞으면 축 전체가 1기다."""
    store = InMemoryCollectStore()
    anilist, _ = _anilist_seasons((1, 101, 4, "2024-04-13"))
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=_seasonless_fandom(), anilist=anilist),
        store=store,
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)

    axis = store.get_axis(ANIME_JJK)
    assert [(e.season, e.in_season_no) for e in axis] == [(1, 1), (1, 2), (1, 3), (1, 4)]
    assert {e.season_source for e in axis} == {"anilist"}
    verdict = node.verdict(job)
    assert verdict.satisfied is True
    assert verdict.detail["season_fill"] == {"status": "applied", "season_lengths": {"1": 4}}


def test_verdict_passes_when_a_single_season_count_does_not_match() -> None:
    """단일 시즌 확인 실패는 수집을 세우지 않는다(종전 거동) — 축은 시즌 없이, 사유는 관측에."""
    store = InMemoryCollectStore()
    anilist, _ = _anilist_seasons((1, 101, 2, "2024-04-13"))  # 위키 축 4화(2기까지) · 1기만 등록
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=_seasonless_fandom(), anilist=anilist),
        store=store,
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert verdict.satisfied is True
    assert verdict.detail["season_fill"]["status"] == "skipped"
    assert verdict.detail["season_fill"]["reason"] == "episode_count_mismatch"
    assert {e.season for e in store.get_axis(ANIME_JJK)} == {None}


# ── 작품 선택(한 위키 여러 작품 — 슈타인즈 게이트 본편·제로) ─────────────
def _shared_wiki_node(
    anilist: AniListAdapter | None,
    store: InMemoryCollectStore,
    client: SharedWikiClient | None = None,
) -> CollectNode:
    fandom = FandomAdapter(
        FandomTransport(session=shared_wiki_session(client or SharedWikiClient()), wiki_host="sg.test"),
        backoff=no_sleep(),
    )
    return CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=fandom, anilist=anilist),
        store=store,
    )


def test_prepare_keeps_only_the_registered_series_and_reads_its_plots() -> None:
    """같은 번호를 제로 문서가 먼저 차지하는 위키 — 등록 작품(본편 3화)만 축에 앉고 줄거리도 본편 문서에서."""
    store = InMemoryCollectStore()
    anilist, _ = _anilist_seasons((1, 9253, 3, "2011-04-06"))
    node = _shared_wiki_node(anilist, store)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    axis = store.get_axis(ANIME_JJK)
    assert [(e.ordinal, e.title, e.season) for e in axis] == [
        (1, "S;G (anime) - Ep.01", 1),
        (2, "S;G (anime) - Ep.02", 1),
        (3, "S;G (anime) - Ep.03", 1),
    ]
    chunk = store.get_source_chunk(ANIME_JJK, 1)
    assert chunk is not None and "lecture on time travel" in chunk.sanitized_text
    excluded = {(x.title, x.reason, x.ordinal) for x in store.get_axis_exclusions(ANIME_JJK)}
    assert excluded == {
        ("S;G (anime) - Ep.02β", "special", None),
        ("S;G (anime) - Ep.04-SP", "special", None),
    }
    assert verdict.satisfied is True
    assert verdict.detail["series_select"]["status"] == "applied"
    assert verdict.detail["series_select"]["series"] == "steins;gate (anime)"
    assert verdict.detail["season_fill"]["status"] == "applied"


def test_prepare_reads_each_plot_from_its_axis_page_when_a_misnumbered_redirect_comes_first() -> None:
    """2화 문서를 3화라고 부르는 리다이렉트가 진짜 3화보다 먼저 나와도 3화 줄거리는 축의 3화 문서에서 온다.

    축은 그 별칭을 빼지만, 전송을 문서명으로만 좁히면 별칭이 남아 번호로 문서를 찾는 줄거리 조회가 2화
    문서를 집는다 — 축은 3화라고 말하고 수집은 통과하는 조용한 오결합이다(실측 강철의 연금술사 위키 형태).
    """
    client = SharedWikiClient(
        category=(
            "S;G0 (anime) - Ep.01",
            "S;G (anime) - Ep.01",
            "S;G0 (anime) - Ep.02",
            "S;G (anime) - Ep.02",
            "S;G (anime) - Ep.02β",
            "S;G (anime) - Episode 3",
            "S;G (anime) - Ep.03",
            "S;G (anime) - Ep.04-SP",
        ),
        redirects={"S;G (anime) - Episode 3": "S;G (anime) - Ep.02"},
    )
    store = InMemoryCollectStore()
    anilist, _ = _anilist_seasons((1, 9253, 3, "2011-04-06"))
    node = _shared_wiki_node(anilist, store, client)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)

    assert [(e.ordinal, e.title) for e in store.get_axis(ANIME_JJK)] == [
        (1, "S;G (anime) - Ep.01"),
        (2, "S;G (anime) - Ep.02"),
        (3, "S;G (anime) - Ep.03"),
    ]
    third = store.get_source_chunk(ANIME_JJK, 3)
    assert third is not None and "Kurisu joins the lab" in third.sanitized_text
    second = store.get_source_chunk(ANIME_JJK, 2)
    assert second is not None and "phone microwave" in second.sanitized_text
    assert node.verdict(job).satisfied is True


def _without_series_field(predicate) -> dict[str, str]:
    """시험 위키 문서 중 `predicate(문서명)`인 것의 인포박스 series 줄을 지운 사본."""
    return {
        title: (re.sub(r"\|series = [^\n]*\n", "", text) if predicate(title) else text)
        for title, text in SHARED_WIKI_PAGES.items()
    }


def test_prepare_keeps_the_registered_series_when_the_other_series_has_no_series_field() -> None:
    """제로 문서에 series 칸이 없어도 같은 번호를 7년 떨어져 방영했으니 다른 작품이다 — 본편만 축·줄거리에."""
    client = SharedWikiClient(pages=_without_series_field(lambda title: title.startswith("S;G0")))
    store = InMemoryCollectStore()
    anilist, _ = _anilist_seasons((1, 9253, 3, "2011-04-06"))
    node = _shared_wiki_node(anilist, store, client)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert [e.title for e in store.get_axis(ANIME_JJK)] == [
        "S;G (anime) - Ep.01",
        "S;G (anime) - Ep.02",
        "S;G (anime) - Ep.03",
    ]
    first = store.get_source_chunk(ANIME_JJK, 1)
    assert first is not None and "lecture on time travel" in first.sanitized_text
    assert verdict.satisfied is True
    assert verdict.detail["series_select"]["status"] == "applied"


def test_prepare_blocks_when_two_series_share_numbers_and_neither_names_itself() -> None:
    """series 칸이 어디에도 없는데 같은 번호를 방영일이 먼 문서들이 다툰다 — 문서명에도 「Episode N」 토큰이
    없어(「S;G (anime) - Ep.01」) 앞부분으로도 묶지 못한다. 첫 발견에 맡기지 않고 멈춘다."""
    client = SharedWikiClient(pages=_without_series_field(lambda _title: True))
    store = InMemoryCollectStore()
    anilist, _ = _anilist_seasons((1, 9253, 3, "2011-04-06"))
    node = _shared_wiki_node(anilist, store, client)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert store.get_axis(ANIME_JJK) == []
    assert verdict.satisfied is False
    assert verdict.detail["series_select"]["reason"] == "contested_without_series_field"


def _plain_episode(number: str, air: str, plot: str) -> str:
    """series 칸 없는 회차 문서 위키텍스트."""
    return "{{Episode\n" f"|episodeNumber = {number}\n" f"|airDate = {air}\n" "}}\n==Plot==\n" f"{plot}\n"


def test_prepare_picks_the_main_series_by_title_prefix_when_no_page_names_its_series() -> None:
    """어둠의 실력자 위키 꼴 — 본편(「Episode N」, 2기가 4화부터 이어 센다)과 꼬마 단편
    (「Kagejitsu - Episode N」)이 1~3화를 다투고 작품 칸이 없다. 앞부분 묶음으로 본편만 축·줄거리에 앉고, 열거
    축으로 넘어가지 않는다."""
    pages = {
        "Episode 1": _plain_episode("1", "October 5, 2022", "Cid trains to become the shadow."),
        "Episode 2": _plain_episode("2", "October 12, 2022", "Shadow Garden is founded."),
        "Episode 3": _plain_episode("3", "October 19, 2022", "Cid enrolls at the academy."),
        "Episode 4": _plain_episode("4", "October 4, 2023", "The lawless city awaits."),
        "Episode 5": _plain_episode("5", "October 11, 2023", "The blood queen awakens."),
        "Kagejitsu - Episode 1": _plain_episode("1", "October 26, 2022", "Chibi Cid eats lunch."),
        "Kagejitsu - Episode 2": _plain_episode("2", "November 2, 2022", "Chibi Alpha cleans up."),
        "Kagejitsu - Episode 3": _plain_episode("3", "November 9, 2022", "Chibi Beta writes a novel."),
        "The Eminence in Shadow Movie: Lost Echoes": "A film.\n",
    }
    client = SharedWikiClient(
        pages=pages,
        category=(
            "Kagejitsu - Episode 1",
            "Episode 1",
            "Kagejitsu - Episode 2",
            "Episode 2",
            "Episode 3",
            "Episode 4",
            "Episode 5",
            "Kagejitsu - Episode 3",
            "The Eminence in Shadow Movie: Lost Echoes",
        ),
    )
    store = InMemoryCollectStore()
    anilist, _ = _anilist_seasons((1, 130298, 3, "2022-10-05"), (2, 161964, 2, "2023-10-04"))
    node = _shared_wiki_node(anilist, store, client)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert [(e.ordinal, e.title, e.season, e.in_season_no) for e in store.get_axis(ANIME_JJK)] == [
        (1, "Episode 1", 1, 1),
        (2, "Episode 2", 1, 2),
        (3, "Episode 3", 1, 3),
        (4, "Episode 4", 2, 1),
        (5, "Episode 5", 2, 2),
    ]
    first = store.get_source_chunk(ANIME_JJK, 1)
    assert first is not None and "shadow" in first.sanitized_text and "Chibi" not in first.sanitized_text
    assert verdict.satisfied is True
    assert verdict.detail["series_select"]["status"] == "applied"
    assert verdict.detail["series_select"]["basis"] == "title_prefix"
    assert verdict.detail["series_select"]["groups"] == {"": 5, "kagejitsu": 3}
    assert "airing" not in verdict.detail


def test_prepare_drops_the_anilist_episode_counted_from_the_wiki_episode_zero() -> None:
    """시원찮은 그녀를 위한 육성방법 위키 꼴 — 1기(0화 + 1~3화)와 ♭(0화 + 1~3화)가 1~3화를 다투고, 등록
    AniList 항목은 위키 0화를 1화로 세어 4화·시작이 0화 다음 날이다. 그 한 화를 빼고 대조해 1기 묶음이 뽑히고,
    1~3화가 1기로 앉고, 0화는 특별편으로 빠진다."""
    pages = {
        "Saekano Episode 0": _plain_episode("0", "January 8, 2015", "Utaha and Eriri argue at a hot spring."),
        "Saekano Episode 1": _plain_episode("1", "January 15, 2015", "Tomoya meets Megumi on the hill."),
        "Saekano Episode 2": _plain_episode("2", "January 22, 2015", "Tomoya recruits Eriri as the artist."),
        "Saekano Episode 3": _plain_episode("3", "January 29, 2015", "Utaha agrees to write the scenario."),
        "Saekano Flat Episode 0": _plain_episode("0", "April 6, 2017", "The circle holds a launch party."),
        "Saekano Flat Episode 1": _plain_episode("1", "April 14, 2017", "The circle starts its sequel."),
        "Saekano Flat Episode 2": _plain_episode("2", "April 21, 2017", "Eriri struggles with her drawings."),
        "Saekano Flat Episode 3": _plain_episode("3", "April 28, 2017", "Utaha leaves for a new project."),
    }
    client = SharedWikiClient(pages=pages, category=tuple(pages))
    aired = [[1, "2015-01-09"], [2, "2015-01-16"], [3, "2015-01-23"], [4, "2015-01-30"]]
    transport = FakeTransport(
        responses={
            "anilist_season_media": {
                "media": [
                    {
                        "season": 1,
                        "media_id": 20657,
                        "episodes": 4,
                        "start_date": "2015-01-09",
                        "status": "FINISHED",
                        "aired": aired,
                    }
                ]
            }
        }
    )
    store = InMemoryCollectStore()
    node = _shared_wiki_node(AniListAdapter(transport, backoff=no_sleep()), store, client)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert [(e.ordinal, e.title, e.season, e.in_season_no) for e in store.get_axis(ANIME_JJK)] == [
        (1, "Saekano Episode 1", 1, 1),
        (2, "Saekano Episode 2", 1, 2),
        (3, "Saekano Episode 3", 1, 3),
    ]
    excluded = {(x.title, x.reason) for x in store.get_axis_exclusions(ANIME_JJK)}
    assert excluded == {("Saekano Episode 0", "special")}
    first = store.get_source_chunk(ANIME_JJK, 1)
    assert first is not None and "Megumi" in first.sanitized_text
    assert verdict.satisfied is True
    assert verdict.detail["series_select"]["status"] == "applied"
    assert verdict.detail["series_select"]["series"] == "saekano"
    assert verdict.detail["anilist_leading_zero"] == [
        {
            "season": 1,
            "media_id": 20657,
            "page": "Saekano Episode 0",
            "episodes": [4, 3],
            "start_date": ["2015-01-09", "2015-01-16"],
        }
    ]
    assert verdict.detail["season_fill"] == {"status": "applied", "season_lengths": {"1": 3}}


@pytest.mark.parametrize(
    ("anilist_media", "reason"),
    [
        (((1, 9253, 24, "2011-04-06"),), "no_series_matches"),  # 등록 회차 수가 위키 어느 작품과도 다르다
        (None, "anilist_unwired"),
    ],
    ids=["no_match", "anilist_unwired"],
)
def test_prepare_blocks_with_an_empty_axis_when_the_series_cannot_be_chosen(
    anilist_media: tuple[tuple[int, int, int | None, str | None], ...] | None, reason: str
) -> None:
    """못 고르면 축을 비우고 수집을 세운다 — 남의 작품 줄거리를 한 줄도 받지 않는다."""
    store = InMemoryCollectStore()
    anilist = _anilist_seasons(*anilist_media)[0] if anilist_media is not None else None
    node = _shared_wiki_node(anilist, store)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert store.get_axis(ANIME_JJK) == []
    assert store.get_source_chunk(ANIME_JJK, 1) is None
    assert verdict.satisfied is False
    assert verdict.detail["series_select"]["status"] == "blocked"
    assert verdict.detail["series_select"]["reason"] == reason


def test_a_blocked_series_selection_leaves_the_stored_collection_untouched() -> None:
    """앞 잡이 정상 수집한 위키에서 작품 선택이 멈추면 저장된 축·제외 목록·필러 목록을 그대로 둔다.

    빈 축으로 적재 단계를 지나면 집합 교체형 쓰기가 앞 잡의 기록을 빈 집합으로 덮는다(다음 정상 잡까지 거짓).
    """
    store = InMemoryCollectStore()
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)
    first, _ = _anilist_seasons((1, 9253, 3, "2011-04-06"))
    _run_all(_shared_wiki_node(first, store), job, ctx)
    axis = store.get_axis(ANIME_JJK)
    exclusions = store.get_axis_exclusions(ANIME_JJK)
    filler = store.get_filler_list(ANIME_JJK)
    assert len(axis) == 3 and len(exclusions) == 2 and filler is not None

    changed, _ = _anilist_seasons((1, 9253, 24, "2011-04-06"))  # 등록 회차 수가 위키 어느 작품과도 다르다
    node = _shared_wiki_node(changed, store)
    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert store.get_axis(ANIME_JJK) == axis
    assert store.get_axis_exclusions(ANIME_JJK) == exclusions
    assert store.get_filler_list(ANIME_JJK) == filler
    assert verdict.satisfied is False
    assert verdict.detail["series_select"]["reason"] == "no_series_matches"
    assert verdict.detail["axis_dropped_stored_ordinals"] == [1, 2, 3]


def test_prepare_does_not_ask_anilist_for_a_single_series_wiki_with_seasons() -> None:
    """series 칸 없는 위키(운영 작품 형태)는 작품 선택이 끼어들지 않는다 — AniList 질의도 관측도 없다."""
    anilist, transport = _anilist_seasons((1, 101, 3, "2020-10-03"))
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk(), anilist=anilist),
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)

    assert "anilist_season_media" not in [kind for kind, _ in transport.calls]
    assert "series_select" not in node.verdict(job).detail


def test_prepare_leaves_wiki_seasons_alone_and_does_not_ask_anilist() -> None:
    """위키가 시즌을 준 작품(운영 대부분)은 AniList 시즌 질의를 부르지도 않고 관측에도 싣지 않는다."""
    store = InMemoryCollectStore()
    anilist, transport = _anilist_seasons((1, 101, 3, "2020-10-03"), (2, 202, 3, "2020-10-24"))
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=build_fandom_jjk(), anilist=anilist),
        store=store,
    )
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)

    assert "anilist_season_media" not in [kind for kind, _ in transport.calls]
    assert {e.season_source for e in store.get_axis(ANIME_JJK)} == {"fandom"}
    assert "season_fill" not in node.verdict(job).detail


# ── 줄거리 원천 판정(자막 사용 작품) ──────────────────────────────────
# 실 본문 형태: 문장이 여럿인 긴 산문(2,000자 이상). 예고문은 일본어 원문 + 짧은 영어 번역.
_FULL_PLOT = " ".join(
    f"Kafka and Reno clear sector {k} while the defense force watches the kaiju move." for k in range(30)
)
_TEASER = "次回予告「怪獣」\nNext time, Kafka faces a kaiju he cannot hide from."


def _plot_fandom(plots: dict[int, str], *, revision: str = "r1") -> tuple[FandomAdapter, FakeTransport]:
    pages = [
        {"title": f"Episode {n}", "raw_number": n, "season": 1, "is_redirect": False, "revision": revision}
        for n in sorted(plots)
    ]
    transport = FakeTransport(
        responses={
            "episodes_category": {"pages": pages},
            "allpages": {"pages": pages},
            "profile": {"headings": []},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
        },
        plots={n: (prose, revision) for n, prose in plots.items()},
    )
    return FandomAdapter(transport, backoff=no_sleep()), transport


def _plot_node(
    plots: dict[int, str],
    *,
    use_subtitle: bool = True,
    stage: bool = False,
    store: InMemoryCollectStore | None = None,
    extracted: set[int] | None = None,
    revision: str = "r1",
    thin_skip: bool = True,
) -> CollectNode:
    fandom, _ = _plot_fandom(plots, revision=revision)
    settings = CollectSettings(use_subtitle=use_subtitle, subtitle_synopsis_stage=stage)
    if not thin_skip:
        # 위키 줄거리 부실 건너뛰기가 생기기 전 상태(또는 그 규칙이 꺼진 조립)를 재현한다.
        settings = replace(settings, thin_plot_skip_chars=0)
    return CollectNode(
        adapters=CollectAdapters(fandom=fandom),
        store=store if store is not None else InMemoryCollectStore(),
        settings=settings,
        extracted_episodes=(lambda _anime: extracted) if extracted is not None else None,
    )


def _ranged_job(start: int, end: int, *, seed: int = 1) -> JobSpec:
    return JobSpec(
        job_id=uuid.UUID(int=seed),
        job_type=JobType.ONBOARDING,
        anime_id=ANIME_JJK,
        episode_range=EpisodeRange(start=start, end=end),
    )


def test_plot_basis_is_not_decided_while_subtitle_mode_is_off() -> None:
    """꺼진 작품(운영 전부)은 판정 행이 하나도 생기지 않는다 — 얇은 위키 줄거리는 부실 건너뛰기가 맡는다."""
    store = InMemoryCollectStore()
    node = _plot_node({1: _FULL_PLOT, 2: _TEASER}, use_subtitle=False, store=store)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    results = [node.run(unit, ctx) for unit in node.plan(job, ctx.config)]
    verdict = node.verdict(job)

    assert store.plot_basis(ANIME_JJK) == {}
    assert [r.detail["wiki_english_chars"] for r in results] == [len(_FULL_PLOT)]
    assert all("plot_basis" not in r.detail for r in results)
    assert verdict.satisfied is True
    assert verdict.detail["thin_plot_skip"]["from"] == 2
    assert "plot_basis" not in verdict.detail


def test_plot_basis_measures_a_teaser_by_its_english_only() -> None:
    """예고문은 일본어 줄을 빼고 영어 문장만 센다 — 단위 진단의 글자 수가 판정과 같은 척도다."""
    node = _plot_node({1: _FULL_PLOT, 2: _TEASER})
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    results = [node.run(unit, ctx) for unit in node.plan(job, ctx.config)]

    english_teaser = "Next time, Kafka faces a kaiju he cannot hide from."
    assert [r.detail["wiki_english_chars"] for r in results] == [len(_FULL_PLOT), len(english_teaser)]


def test_plot_basis_sends_a_thin_episode_to_subtitles_and_stamps_the_decision() -> None:
    store = InMemoryCollectStore()
    node = _plot_node({1: _FULL_PLOT, 2: _TEASER}, store=store, revision="r7")
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    results = [node.run(unit, ctx) for unit in node.plan(job, ctx.config)]

    wiki, subtitle = store.get_plot_basis(ANIME_JJK, 1), store.get_plot_basis(ANIME_JJK, 2)
    assert (wiki.basis, subtitle.basis) == (PLOT_BASIS_WIKI, PLOT_BASIS_SUBTITLE)
    assert subtitle.reason == REASON_THIN_WIKI_PLOT
    assert subtitle.wiki_english_chars < THIN_WIKI_PLOT_CHARS <= wiki.wiki_english_chars
    assert subtitle.threshold_chars == THIN_WIKI_PLOT_CHARS
    assert subtitle.source_revision == "r7"
    assert subtitle.decided_job_id == str(job.job_id)
    assert [r.detail["plot_basis"] for r in results] == [PLOT_BASIS_WIKI, PLOT_BASIS_SUBTITLE]
    # 자막 원천 회차도 위키 글(예고문)은 청크로 남는다 — 검역 근거·이름 근거의 위키 성분이다.
    assert store.get_source_chunk(ANIME_JJK, 2) is not None


def test_plot_basis_decision_is_fixed_across_recollection_and_toggle_changes() -> None:
    """위키가 나중에 채워져도, 자막 사용을 꺼도 이미 정한 회차는 그대로다(그 delta의 원천은 사실이다)."""
    store = InMemoryCollectStore()
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)
    first = _plot_node({1: _TEASER}, store=store, revision="r1")
    _run_all(first, job, ctx)

    filled = _plot_node({1: _FULL_PLOT}, store=store, revision="r2")  # 위키가 채워진 새 리비전
    _run_all(filled, job, ctx)
    switched_off = _plot_node({1: _FULL_PLOT}, store=store, use_subtitle=False, revision="r3")
    results = [switched_off.run(unit, ctx) for unit in switched_off.plan(job, ctx.config)]

    decision = store.get_plot_basis(ANIME_JJK, 1)
    assert (decision.basis, decision.source_revision) == (PLOT_BASIS_SUBTITLE, "r1")
    assert results[0].detail["plot_basis"] == PLOT_BASIS_SUBTITLE
    assert store.get_source_chunk(ANIME_JJK, 1).source_revision == "r3"  # 청크는 최신으로 덮인다


def test_plot_basis_keeps_an_already_extracted_episode_on_the_wiki() -> None:
    """자막 사용을 나중에 켠 작품 — 앞 회차는 위키 줄거리로 이미 추출됐으니 분량과 무관하게 위키다."""
    store = InMemoryCollectStore()
    node = _plot_node({1: _TEASER, 2: _TEASER}, store=store, extracted={1})
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)

    extracted = store.get_plot_basis(ANIME_JJK, 1)
    assert (extracted.basis, extracted.reason) == (PLOT_BASIS_WIKI, REASON_ALREADY_EXTRACTED)
    assert store.get_plot_basis(ANIME_JJK, 2).basis == PLOT_BASIS_SUBTITLE


def test_forced_episodes_go_to_subtitles_only_without_a_decision_and_before_extraction() -> None:
    """파일럿 비교용 강제 지정 — 위키가 충분한 1·2화도 자막 원천이 되지만, 이미 추출된 3화와 이미 판정이
    있는 4화는 그대로다(고정·추출 원칙). 지정 밖 5화는 분량 규칙대로 위키다."""
    store = InMemoryCollectStore()
    store.record_plot_basis(
        PlotBasisDecision(
            anime_id=ANIME_JJK, episode_ordinal=4, basis=PLOT_BASIS_WIKI, reason=REASON_WIKI_PLOT_SUFFICIENT,
            wiki_english_chars=len(_FULL_PLOT), threshold_chars=THIN_WIKI_PLOT_CHARS,
        )
    )
    node = _plot_node({n: _FULL_PLOT for n in range(1, 6)}, store=store, extracted={3})
    node.settings = replace(node.settings, force_subtitle_ordinals=frozenset({1, 2, 3, 4}))
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)

    decisions = {n: store.get_plot_basis(ANIME_JJK, n) for n in range(1, 6)}
    reasons = {n: (d.basis, d.reason) for n, d in decisions.items()}
    assert reasons == {
        1: (PLOT_BASIS_SUBTITLE, REASON_FORCED_SUBTITLE),
        2: (PLOT_BASIS_SUBTITLE, REASON_FORCED_SUBTITLE),
        3: (PLOT_BASIS_WIKI, REASON_ALREADY_EXTRACTED),
        4: (PLOT_BASIS_WIKI, REASON_WIKI_PLOT_SUFFICIENT),
        5: (PLOT_BASIS_WIKI, REASON_WIKI_PLOT_SUFFICIENT),
    }


def test_episodes_from_the_open_start_go_to_subtitles_like_listed_ones() -> None:
    """「N화 이후」 지정 — 시작점 이상인 회차는 위키가 충분해도 자막 원천이고, 시작점 앞 회차는 분량
    규칙대로다. 이미 추출된 회차는 시작점 뒤여도 위키다(추출 원칙)."""
    store = InMemoryCollectStore()
    node = _plot_node({n: _FULL_PLOT for n in range(9, 13)}, store=store, extracted={12})
    node.settings = replace(node.settings, force_subtitle_from=10)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)

    reasons = {n: (d.basis, d.reason) for n in range(9, 13) if (d := store.get_plot_basis(ANIME_JJK, n))}
    assert reasons == {
        9: (PLOT_BASIS_WIKI, REASON_WIKI_PLOT_SUFFICIENT),
        10: (PLOT_BASIS_SUBTITLE, REASON_FORCED_SUBTITLE),
        11: (PLOT_BASIS_SUBTITLE, REASON_FORCED_SUBTITLE),
        12: (PLOT_BASIS_WIKI, REASON_ALREADY_EXTRACTED),
    }


def test_forced_episodes_are_ignored_while_subtitle_mode_is_off() -> None:
    store = InMemoryCollectStore()
    node = _plot_node({1: _FULL_PLOT}, store=store, use_subtitle=False)
    node.settings = replace(node.settings, force_subtitle_ordinals=frozenset({1}))
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)

    assert store.plot_basis(ANIME_JJK) == {}


def test_empty_plot_gate_counts_wiki_episodes_only() -> None:
    """괴수 8호 형태 — 위키가 13화부터 비어 있다. 자막 원천 회차의 빈 줄거리는 게이트 모수 밖이다."""
    plots = {1: _FULL_PLOT, 2: "", 3: "", 4: "", 5: ""}
    store = InMemoryCollectStore()
    node = _plot_node(plots, store=store, stage=True)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert store.plot_basis(ANIME_JJK) == {
        1: PLOT_BASIS_WIKI, 2: PLOT_BASIS_SUBTITLE, 3: PLOT_BASIS_SUBTITLE, 4: PLOT_BASIS_SUBTITLE,
        5: PLOT_BASIS_SUBTITLE,
    }
    assert verdict.detail["empty_plot_ratio"] == 0.0
    assert verdict.detail["empty_plot_exceeded"] is False
    assert verdict.satisfied is True


def test_empty_plot_gate_still_blocks_when_subtitle_mode_is_off() -> None:
    """회귀 — 꺼진 작품은 자막 원천 제외 없이 센다(건너뛰기를 끈 조립에서 빈 줄거리 4/5 > 임계)."""
    node = _plot_node({1: _FULL_PLOT, 2: "", 3: "", 4: "", 5: ""}, use_subtitle=False, thin_skip=False)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert verdict.detail["empty_plot_exceeded"] is True
    assert verdict.satisfied is False


def test_verdict_blocks_subtitle_episodes_in_scope_until_the_synopsis_stage_exists() -> None:
    """자막 줄거리 단계가 없으면 그 회차는 예고문으로 추출되거나 내용 없는 경계 뷰가 선다 — 수집이 세운다."""
    node = _plot_node({1: _FULL_PLOT, 2: _TEASER})
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert verdict.character is TerminationCharacter.BLOCKING
    assert verdict.satisfied is False
    assert verdict.detail["plot_basis"] == {
        "use_subtitle": True,
        "subtitle": [2],
        "wiki": 1,
        "blocked": ISOLATION_SUBTITLE_SYNOPSIS_UNAVAILABLE,
    }


def test_verdict_does_not_block_once_the_synopsis_stage_is_assembled() -> None:
    node = _plot_node({1: _FULL_PLOT, 2: _TEASER}, stage=True)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)

    _run_all(node, job, ctx)
    verdict = node.verdict(job)

    assert verdict.satisfied is True
    assert "blocked" not in verdict.detail["plot_basis"]


def test_verdict_ignores_subtitle_episodes_outside_the_job_range() -> None:
    """범위 밖 자막 원천 회차는 이 잡이 만들 산출이 없다 — 1화만 도는 잡은 서지 않는다."""
    store = InMemoryCollectStore()
    plots = {1: _FULL_PLOT, 2: _TEASER}
    whole = _ranged_job(1, 2, seed=1)
    ctx, _ = _ctx(whole)
    _run_all(_plot_node(plots, store=store), whole, ctx)

    first_only = _ranged_job(1, 1, seed=2)
    node = _plot_node(plots, store=store)
    ctx2, _ = _ctx(first_only)
    _run_all(node, first_only, ctx2)
    verdict = node.verdict(first_only)

    assert verdict.satisfied is True
    assert verdict.detail["plot_basis"]["subtitle"] == []


def test_exists_reruns_a_collected_episode_once_subtitle_mode_is_turned_on() -> None:
    """켜기 전에 수집된 회차는 청크가 있어도 판정이 없다 — 건너뛰면 리비전이 바뀔 때까지 판정이 안 생긴다.

    재실행은 드리프트가 아니다(청크는 그대로 있다) — 드리프트 판정은 청크만 본다.
    """
    store = InMemoryCollectStore()
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)
    # 켜기 전 수집 — 건너뛰기가 생기기 전에 모은 회차를 재현한다(꺼진 작품의 얇은 회차는 지금은 빠진다).
    _run_all(_plot_node({1: _TEASER}, store=store, use_subtitle=False, thin_skip=False), job, ctx)

    node = _plot_node({1: _TEASER}, store=store)
    (unit,) = node.plan(job, ctx.config)
    assert node.exists(unit) is False
    assert node.artifact_missing(unit) is False

    node.run(unit, ctx)
    assert node.exists(unit) is True
    assert store.get_plot_basis(ANIME_JJK, 1).basis == PLOT_BASIS_SUBTITLE


def test_exists_is_unchanged_for_works_with_subtitle_mode_off() -> None:
    """꺼진 작품은 종전 그대로 청크만 본다(운영 작품의 재개 스킵이 판정 부재로 흔들리지 않는다)."""
    store = InMemoryCollectStore()
    node = _plot_node({1: _FULL_PLOT}, store=store, use_subtitle=False)
    job = _job(ANIME_JJK)
    ctx, _ = _ctx(job)
    (unit,) = node.plan(job, ctx.config)
    assert node.exists(unit) is False
    assert node.artifact_missing(unit) is True

    node.run(unit, ctx)
    assert node.exists(unit) is True
