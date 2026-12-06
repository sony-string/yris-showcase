"""곡 목록 원천 배선 — 수집 노드 프로파일 소비 · 저장 병합 · 가드 · 계약 ⑥.

대상: `pipeline.collect.node`(프로파일 설정 작품만 카탈로그 수집·마커)·`InMemoryCollectStore`
(수기 우선 upsert)·`orchestration.lifecycle` 블록 선택 가드·`contracts.store_memory`의 계약 ⑥
(곡 수기 등록). 실 소스 호출 0(픽스처 트랜스포트).
"""

from __future__ import annotations

import dataclasses
import uuid
from datetime import UTC, datetime

import pytest
from adapters.fandom import FandomAdapter
from contracts import enums
from contracts.store_memory import InMemoryContractStore
from orchestration.block_prereq import MUSIC_SOURCE_MANUAL, MUSIC_SOURCE_WIKI_CATALOG
from orchestration.job import EpisodeRange, JobSpec, JobStatus, JobType
from orchestration.lifecycle import submit_and_run
from orchestration.store_memory import InMemoryJobStore
from pipeline.collect.music import (
    MARKER_EMPTY_TABLE,
    MARKER_UNPARSED_RANGE,
    SONG_KIND_INSERT,
    SONG_KIND_OPENING,
    SONG_SOURCE_COLLECTED,
    SONG_SOURCE_MANUAL,
    AnimeSong,
    EpisodeSpan,
)
from pipeline.collect.node import CollectAdapters, CollectNode
from pipeline.collect.profile import WikiProfile, merge_profile
from pipeline.collect.store import InMemoryCollectStore

from tests.support.builders import onboarding_config, seq_id_gen
from tests.support.wiki_fixtures import ANIME_JJK, SHORT_PLOT_SETTINGS, FakeTransport, no_sleep
from tests.test_lifecycle import _deps

_MUSIC = "music-releases"
_NOW = datetime(2026, 7, 30, 12, 0, tzinfo=UTC)

_PROFILE = WikiProfile(
    anime_id=ANIME_JJK,
    plot_headings=("Plot",),
    music_page="JJK Music",
    music_sections=(("OP", "Openings"),),
)

_MUSIC_BODY = {
    "page": "JJK Music",
    "revision": "r9",
    "rows": [
        {"kind": "OP", "title": "Kaikai Kitan", "artist": "Eve", "episodes": "1-13"},
        {"kind": "OP", "title": "Vivid Vice", "artist": "Who-ya Extended", "episodes": "14-24"},
    ],
    "missing_sections": [],
}


def _job(anime_id: int = ANIME_JJK) -> JobSpec:
    return JobSpec(
        job_id=uuid.UUID(int=anime_id),
        job_type=JobType.ONBOARDING,
        anime_id=anime_id,
        episode_range=EpisodeRange(),
    )


def _node(
    store: InMemoryCollectStore, *, music_body: dict | None = _MUSIC_BODY
) -> tuple[CollectNode, FakeTransport]:
    transport = FakeTransport(
        responses={
            "episodes_category": {
                "pages": [
                    {"title": f"Episode {n}", "raw_number": n, "season": 1, "revision": "r1"}
                    for n in range(1, 25)
                ]
            },
            "allpages": {"pages": []},
            "profile": {"headings": ["Plot"]},
            "filler_category": {"tree": {}, "roots": []},
            "filler_infobox": {"ordinals": []},
            **({"music_catalog": music_body} if music_body is not None else {}),
        },
        plots=dict.fromkeys(range(1, 25), ("line", "r1")),
    )
    node = CollectNode(
        settings=SHORT_PLOT_SETTINGS,
        adapters=CollectAdapters(fandom=FandomAdapter(transport, backoff=no_sleep())), store=store
    )
    return node, transport


# ── 프로파일 소비 ────────────────────────────────────────────────────
def test_catalog_is_collected_only_for_works_with_a_music_profile() -> None:
    store = InMemoryCollectStore()
    store.put_profile(_PROFILE)
    node, _ = _node(store)
    node.prepare(_job())

    songs = store.get_songs(ANIME_JJK)
    assert [(s.title, s.span.start, s.provenance) for s in songs] == [
        ("Kaikai Kitan", 1, SONG_SOURCE_COLLECTED),
        ("Vivid Vice", 14, SONG_SOURCE_COLLECTED),
    ]
    assert node.music_markers(ANIME_JJK) == ()


def test_catalog_recollection_replaces_the_stored_range_of_a_collected_song() -> None:
    """표가 곡 범위를 좁히거나 닫으면 다음 수집에 그대로 반영된다 — 범위 끝이 06 뷰의 노출 기준이다."""
    store = InMemoryCollectStore()
    store.put_profile(_PROFILE)
    store.upsert_song(
        AnimeSong(
            anime_id=ANIME_JJK, kind="OP", title="Vivid Vice", artist="Who-ya Extended",
            span=EpisodeSpan(14, None), episode_range="14-", provenance=SONG_SOURCE_COLLECTED,
        )
    )
    node, _ = _node(store)
    node.prepare(_job())
    vivid = next(s for s in store.get_songs(ANIME_JJK) if s.title == "Vivid Vice")
    assert vivid.span == EpisodeSpan(14, 24)


def test_work_without_a_music_profile_skips_collection_without_a_marker() -> None:
    """프로파일 미설정은 **정상 형태**다(위키에 그 표가 없는 작품 — 수기 채널이 폴백)."""
    store = InMemoryCollectStore()
    node, transport = _node(store)
    node.prepare(_job())

    assert store.get_songs(ANIME_JJK) == []
    assert node.music_markers(ANIME_JJK) == ()
    assert [kind for kind, _ in transport.calls if kind == "music_catalog"] == []


def test_configured_profile_that_yields_nothing_raises_a_marker() -> None:
    """설정됐는데 못 읽으면 곡 0건으로 흘리지 않는다(조용한 성공 금지)."""
    store = InMemoryCollectStore()
    store.put_profile(_PROFILE)
    node, _ = _node(
        store,
        music_body={"page": "JJK Music", "revision": "r9", "rows": [], "missing_sections": ["OP"]},
    )
    node.prepare(_job())

    reasons = [reason for reason, _ in node.music_markers(ANIME_JJK)]
    assert reasons.count(MARKER_EMPTY_TABLE) == 2  # 절 결손 + 곡 0건


def test_unparsable_row_is_isolated_with_a_marker_and_the_rest_survives() -> None:
    store = InMemoryCollectStore()
    store.put_profile(_PROFILE)
    node, _ = _node(
        store,
        music_body={
            "page": "JJK Music",
            "revision": "r9",
            "rows": [
                {"kind": "OP", "title": "Good", "artist": "A", "episodes": "1-13"},
                {"kind": "OP", "title": "Bad", "artist": "B", "episodes": "TBA"},
            ],
            "missing_sections": [],
        },
    )
    node.prepare(_job())

    assert [s.title for s in store.get_songs(ANIME_JJK)] == ["Good"]
    assert [reason for reason, _ in node.music_markers(ANIME_JJK)] == [MARKER_UNPARSED_RANGE]
    # 마커는 이 실행의 진단이라 잡이 끝나면 사라진다 — 그 줄은 표에도 남아 검수 표면에 실린다.
    assert [(i.title, i.episode_range, i.reason) for i in store.song_issues(ANIME_JJK)] == [
        ("Bad", "TBA", MARKER_UNPARSED_RANGE)
    ]


def test_relearning_the_plot_profile_does_not_clear_the_music_setting() -> None:
    """재학습은 헤딩 축만 건드린다 — 음악 설정까지 비우면 그 작품 06이 조용히 0으로 회귀한다."""
    relearned = merge_profile(_PROFILE, ("Summary",), anime_id=ANIME_JJK, relearn=True)
    assert relearned.plot_headings == ("Summary",)
    assert relearned.has_music_catalog


# ── 저장 병합 ────────────────────────────────────────────────────────
def _song(title: str, provenance: str, start: int, artist: str = "") -> AnimeSong:
    return AnimeSong(
        anime_id=ANIME_JJK,
        kind=SONG_KIND_OPENING,
        title=title,
        artist=artist,
        span=EpisodeSpan(start, start),
        episode_range=str(start),
        provenance=provenance,
    )


def test_store_upsert_is_idempotent_and_keeps_manual_rows() -> None:
    store = InMemoryCollectStore()
    store.upsert_song(_song("Kaikai Kitan", SONG_SOURCE_MANUAL, 1, artist="Eve"))
    store.upsert_song(_song("Kaikai Kitan", SONG_SOURCE_COLLECTED, 3, artist="wrong"))

    rows = store.get_songs(ANIME_JJK)
    assert len(rows) == 1  # 재수집이 곡 수를 부풀리지 않는다
    assert rows[0].provenance == SONG_SOURCE_MANUAL
    assert rows[0].artist == "Eve"  # 사람 판정 보존(동형)


# ── 블록 선택 가드(구체화) ─────────────────────────────────────
def test_onboarding_with_music_block_passes_once_a_song_source_is_on(tmp_path) -> None:
    """가드 판별식 = 음악 원천 구성 존재. 토글이 켜지면 06 선택 온보딩이 통과한다(재발사 경로)."""
    store = InMemoryJobStore()
    config = onboarding_config(42)
    store.put_onboarding_config(
        dataclasses.replace(
            config,
            block_selection=(*config.block_selection, _MUSIC),
            music_source=MUSIC_SOURCE_WIKI_CATALOG,
        )
    )
    result = submit_and_run(
        _deps(store, tmp_path, id_gen=seq_id_gen(start=1)),
        ["--job-type", "onboarding", "--anime-id", "42"],
        {},
    )
    assert result.status is JobStatus.SUCCEEDED


def test_onboarding_with_music_block_is_still_rejected_without_any_song_source(tmp_path) -> None:
    store = InMemoryJobStore()
    config = onboarding_config(42)
    store.put_onboarding_config(
        dataclasses.replace(config, block_selection=(*config.block_selection, _MUSIC))
    )
    result = submit_and_run(
        _deps(store, tmp_path, id_gen=seq_id_gen(start=1)),
        ["--job-type", "onboarding", "--anime-id", "42"],
        {},
    )
    assert result.status is JobStatus.FAILED
    assert _MUSIC in store.get_job(result.job_id).failure_reason


# ── 쓰기 계약 ⑥ ──────────────────────────────────────────────────────
def _contract(store: InMemoryCollectStore) -> InMemoryContractStore:
    return InMemoryContractStore(song_catalog_source=store)


def test_contract_register_song_round_trips_into_the_asset_table() -> None:
    collect = InMemoryCollectStore()
    assert _contract(collect).register_song(
        ANIME_JJK,
        "Bink's Sake",
        "Brook",
        SONG_KIND_INSERT,
        "377-378",
        actor_name="김검수",
        at=_NOW,
    )
    rows = collect.get_songs(ANIME_JJK)
    assert [(r.title, r.kind, r.span, r.provenance, r.actor_name) for r in rows] == [
        ("Bink's Sake", SONG_KIND_INSERT, EpisodeSpan(377, 378), SONG_SOURCE_MANUAL, "김검수")
    ]


def test_contract_register_song_is_a_correction_when_called_again() -> None:
    collect = InMemoryCollectStore()
    contract = _contract(collect)
    contract.register_song(
        ANIME_JJK, "Bink's Sake", "wrong", SONG_KIND_INSERT, "377", actor_name="김검수", at=_NOW
    )
    contract.register_song(
        ANIME_JJK, "Bink's Sake", "Brook", SONG_KIND_INSERT, "377-378", actor_name="김검수", at=_NOW
    )

    rows = collect.get_songs(ANIME_JJK)
    assert len(rows) == 1  # 교정 = 같은 곡명 재등록(대상 존재로 갈리는 표면 분기 없음)
    assert rows[0].artist == "Brook"
    assert rows[0].span == EpisodeSpan(377, 378)


def test_contract_register_song_rejects_missing_actor_and_bad_values() -> None:
    contract = _contract(InMemoryCollectStore())
    with pytest.raises(enums.ContractEnumError):
        contract.register_song(ANIME_JJK, "X", "", SONG_KIND_INSERT, "1", actor_name=None, at=_NOW)
    with pytest.raises(ValueError, match="종류"):
        contract.register_song(ANIME_JJK, "X", "", "theme", "1", actor_name="김검수", at=_NOW)
    with pytest.raises(ValueError, match="범위"):
        contract.register_song(ANIME_JJK, "X", "", SONG_KIND_INSERT, "TBA", actor_name="김검수", at=_NOW)


def test_contract_register_song_is_refused_without_the_backing_surface() -> None:
    """미배선 표면은 빈 성공이 아니라 명시 거부다(계약 ④·⑤와 같은 규율)."""
    with pytest.raises(enums.ContractEnumError):
        InMemoryContractStore().register_song(
            ANIME_JJK, "X", "", SONG_KIND_INSERT, "1", actor_name="김검수", at=_NOW
        )


def test_manual_registration_alone_wires_the_block_for_a_wiki_without_a_music_table(
    tmp_path,
) -> None:
    """위키에 OP/ED 표가 없는 작품(실측 귀멸)의 경로 — 수기 채널만으로 06 선택이 선다."""
    store = InMemoryJobStore()
    config = onboarding_config(42)
    store.put_onboarding_config(
        dataclasses.replace(
            config,
            block_selection=(*config.block_selection, _MUSIC),
            music_source=MUSIC_SOURCE_MANUAL,
        )
    )
    result = submit_and_run(
        _deps(store, tmp_path, id_gen=seq_id_gen(start=1)),
        ["--job-type", "onboarding", "--anime-id", "42"],
        {},
    )
    assert result.status is JobStatus.SUCCEEDED


def test_profile_sections_are_stored_in_a_canonical_shape() -> None:
    """프로파일은 비교 대상이라 저장 형태가 어댑터마다 다르면 같은 설정이 달라 보인다."""
    store = InMemoryCollectStore()
    store.put_profile(
        WikiProfile(
            anime_id=ANIME_JJK,
            plot_headings=(),
            music_page="P",
            music_sections=(("OP", "Openings"), ("ED", " Endings "), ("OP", "Openings (TV)")),
        )
    )
    assert store.get_profile(ANIME_JJK).music_sections == (("ED", "Endings"), ("OP", "Openings"))


def test_blank_section_name_is_not_a_configured_music_axis() -> None:
    """부분 설정 = 미설정 — 빈 절 이름을 통과시키면 곡 0건이 되면서 마커만 남는다."""
    profile = WikiProfile(anime_id=ANIME_JJK, plot_headings=(), music_page="P", music_sections=(("OP", " "),))
    assert profile.has_music_catalog is False
    assert WikiProfile(anime_id=ANIME_JJK, plot_headings=(), music_page=" ",
                       music_sections=(("OP", "Openings"),)).has_music_catalog is False


def test_existing_song_assets_keep_the_deterministic_path_on_when_the_source_is_withdrawn() -> None:
    """재등록이 원천 선언을 되돌릴 수 있다 — 자산이 있는 한 06은 결정론 소관이어야 한다."""
    from orchestration.block_prereq import MUSIC_SOURCE_NONE
    from pipeline.assembly import music_source_active

    store = InMemoryCollectStore()
    job = _job()
    assert music_source_active(store, job, MUSIC_SOURCE_NONE) is False  # 자산도 선언도 없다
    store.upsert_song(_song("Kaikai Kitan", SONG_SOURCE_COLLECTED, 1))
    # 선언이 `none`으로 되돌아가도 자산이 축을 세운다(LLM 추출이 같은 체인을 덮어쓰지 못하게).
    assert music_source_active(store, job, MUSIC_SOURCE_NONE) is True

# ── 회차 인포박스 원천 — 선행 설정 없는 채널 ─────────────────────────
def test_episode_infobox_source_reads_only_the_episodes_in_scope() -> None:
    """모수는 잡 실효 범위다 — 축 전량을 돌면 회차 문서 하나당 왕복 하나가 그대로 위키를 두들긴다.

    실측에서 이 자리를 축 전량으로 잡아 2화짜리 잡이 1174번 렌더 조회로 번졌다(원피스 축 규모).
    """
    store = InMemoryCollectStore()
    node, transport = _node(store)
    node.settings = dataclasses.replace(node.settings, music_source="episode_infobox")

    node.prepare(
        dataclasses.replace(_job(), episode_range=EpisodeRange(1, 2))
    )

    asked = [params["ordinal"] for kind, params in transport.calls if kind == "episode_songs"]
    assert asked == [1, 2]


def test_episode_infobox_source_needs_no_music_profile() -> None:
    """작품 음악 표는 사람이 문서·절 이름을 먼저 등록해야 하는데, 이 채널은 그 선행이 없다."""
    store = InMemoryCollectStore()  # 프로파일 미설정
    node, transport = _node(store)
    node.settings = dataclasses.replace(node.settings, music_source="episode_infobox")

    node.prepare(dataclasses.replace(_job(), episode_range=EpisodeRange(1, 2)))

    assert [kind for kind, _ in transport.calls if kind == "music_catalog"] == []
    assert [kind for kind, _ in transport.calls if kind == "episode_songs"] != []
