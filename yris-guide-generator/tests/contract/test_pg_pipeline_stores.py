"""`-m pg` 적합성 — 파이프라인 스테이징 스토어 7슬롯의 실 PostgreSQL 왕복·멱등·경계.

대상: `pipeline.collect.store_pg` · `pipeline.extract.store_pg` · `registry.store_pg` ·
`pipeline.subtitle.store_pg` · `pipeline.process.store_pg` · `pipeline.process.song_store_pg` ·
`pipeline.materialize.store_pg`.

결정적 스위트가 검증하는 것은 **노드의 결정 경로**(인메모리 기판)이고, 여기서 검증하는 것은 그
경로가 실 스키마 위에서도 같은 값을 돌려주는가다. 인메모리와 갈리기 쉬운 지점을 골라 담는다:
축↔수집 상태 분리 · 멱등 쓰기 · append-only 트리거 · 정규화 dedup · 승인 부분 유니크 · pgvector 왕복 ·
잡을 넘는 번역 재사용.

YRIS_TEST_PG_DSN 미설정 시 전량 skip.
"""

from __future__ import annotations

import os
import uuid
from dataclasses import replace as dc_replace
from datetime import UTC, datetime

import pytest
from adapters.base import Provenance
from observability.trace import set_current_run_trace
from pipeline.collect.assets import (
    ASSET_COLLECTED,
    REVEAL_FIRST_SEEN,
    CharacterCast,
    CharacterName,
    EpisodeTitle,
    ImageAsset,
)
from pipeline.collect.filler import (
    CLASS_CANON,
    CLASS_FILLER,
    PROVENANCE_AUTO,
    SIGNAL_MISMATCH,
    FillerList,
    FillerVerdict,
)
from pipeline.collect.meta import AnimeMeta, AnimeMetaEpisode
from pipeline.collect.profile import WikiProfile
from pipeline.collect.store import (
    ChunkWriteOutcome,
    CollectionStatus,
    EpisodeCollectionState,
    SourceChunk,
    SourceMapping,
)
from pipeline.collect.store_pg import PostgresCollectStore
from pipeline.collect.types import EXCLUDE_SPECIAL, AxisEntry, ExcludedPage
from pipeline.extract.delta import DeltaFact, LineCitation, SourceRef
from pipeline.extract.store_pg import PostgresDeltaStore
from pipeline.extract.vocab import Block, DeltaKind, EntityKind, Lane
from pipeline.materialize.card_target import CardTarget
from pipeline.materialize.localize import translation_namespace
from pipeline.materialize.models import STACKED, MaterializedView, RegenRequest, ViewKey, ViewStatus
from pipeline.materialize.store_pg import PostgresTranslationCacheStore, PostgresViewStore
from pipeline.process.song_link import LinkPlatform, LinkStatus, SongLink, SongSearchAttempt
from pipeline.process.song_store_pg import PostgresSongLinkStore
from pipeline.process.store_pg import PostgresProcessTables
from pipeline.store_pg_base import PgDatabase
from pipeline.subtitle.records import (
    AbsenceIssue,
    EnrichmentCandidate,
    EpisodeDeriveRecord,
    ForwardBleedEvidence,
    HarnessFinding,
    MappingIssue,
    ReliabilityScore,
    SourceEntry,
    SubtitleFact,
)
from pipeline.subtitle.store_pg import PostgresSubtitleStore
from registry.entity import EntityName, EntityRecord
from registry.store_pg import PostgresRegistryStore

from pipeline.process import models as proc_models
from tests.support.pg_store_fixtures import (
    create_store_database,
    drop_store_database,
    live_precondition,
    truncate_all,
)

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
ANIME = 101
NOW = datetime(2026, 7, 29, 12, 0, tzinfo=UTC)
LATER = datetime(2026, 7, 29, 13, 0, tzinfo=UTC)
# 0011의 컬럼은 vector(3072) 고정이라 적합성 벡터도 그 차원이어야 한다(차원 어긋남 = PG 거부).
EMBED_DIM = 3072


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


# ── 빌더 ─────────────────────────────────────────────────────────────
def _prov(source: str = "fandom", revision: str = "r1") -> Provenance:
    return Provenance(source=source, revision=revision)


def _axis(ordinal: int, *, title: str | None = None, revision: str = "r1") -> AxisEntry:
    return AxisEntry(
        ordinal=ordinal,
        season=1,
        in_season_no=ordinal,
        title=title or f"Episode {ordinal}",
        provenance=_prov(revision=revision),
        classification=CLASS_CANON,
        filler_arc_id=None,
        air_date=f"2026-01-0{ordinal}",
        episode_title=f"원제 {ordinal}",  # 0042 — 페이지 제목과 별도 축(TMDB 매핑 2순위 키)
    )


def _chunk(revision: str, *, ordinal: int = 1) -> SourceChunk:
    return SourceChunk(
        anime_id=ANIME,
        episode_ordinal=ordinal,
        source_revision=revision,
        sanitized_text="살균된 줄거리",
        anchors=(1, 2),
        dropped_markers=((3, "future_reference", "ep5"),),
        provenance=_prov(revision=revision),
    )


def _fact(*, kind: DeltaKind = DeltaKind.NEW, fold_key: str = "101:character:sukuna") -> DeltaFact:
    return DeltaFact(
        block=Block.EPISODE_SUMMARY,
        kind=kind,
        fold_key=fold_key,
        payload={"synopsisText": "Sukuna speaks."},
        citations=(LineCitation(line=1),),
    )


def _entity(slug: str = "sukuna", *, isolated: bool = False) -> EntityRecord:
    return EntityRecord(
        entity_id=f"{ANIME}:character:{slug}",
        kind=EntityKind.CHARACTER,
        anime_id=ANIME,
        origin_lane=Lane.CANON,
        origin_filler_arc_id=None,
        isolated=isolated,
    )


def _subtitle_fact(content: str, *, ordinal: int = 1, version: str = "v1") -> SubtitleFact:
    return SubtitleFact(
        anime_id=ANIME,
        episode_ordinal=ordinal,
        fact_type="event",
        content=content,
        track="plain",
        max_episode_touched=ordinal,
        version_hash=version,
        line_anchors=(1,),
    )


def _embedding(key: str, *, source_id: str = "d1") -> proc_models.EmbeddingChunk:
    return proc_models.EmbeddingChunk(
        chunk_key=key,
        anime_id=ANIME,
        source_kind="delta",
        source_id=source_id,
        max_episode_touched=1,
        ordinal=0,
        text="청크 프로즈",
        model="gemini-embedding-001",
        dimension=EMBED_DIM,
        vector=tuple(float(i % 7) for i in range(EMBED_DIM)),
    )


def _glossary(display_ko: str | None = "스쿠나") -> proc_models.GlossaryEntry:
    return proc_models.GlossaryEntry(
        entity_id=f"{ANIME}:character:sukuna",
        anime_id=ANIME,
        surface_en="Sukuna",
        is_person=True,
        provenance=proc_models.Provenance.LLM_GENERATED,
        match_stage=proc_models.MatchStage.TRANSLITERATION,
        exposure_count=3,
        display_ko=display_ko,
    )


def _view_key(
    *, boundary: int = 1, lang: str = "en", block: str = "episode-summary"
) -> ViewKey:
    return ViewKey(anime_id=ANIME, boundary_n=boundary, lang=lang, block_type=block)


def _materialized_view(
    *, key: ViewKey | None = None, input_hash: str = "h1", **kw
) -> MaterializedView:
    resolved = key or _view_key()
    return MaterializedView(
        key=resolved,
        status=ViewStatus.DRAFT.value,
        input_hash=input_hash,
        prose_input_hash=f"prose-{input_hash}",
        # 입력이 다르면 산출도 다르다 — 같은 산출은 새 판을 쌓지 않으므로(write_view no-op) 판 축을
        # 보는 테스트가 재물질화를 흉내 내려면 본문이 입력 해시를 따라 달라져야 한다.
        payload={"view": {"blockType": resolved.block_type, "rev": input_hash}},
        **kw,
    )


def _song_link(status: LinkStatus, *, link_id: uuid.UUID | None = None) -> SongLink:
    return SongLink(
        link_id=link_id or uuid.uuid4(),
        anime_id=ANIME,
        song_key="op1",
        song_title="Kaikai Kitan",
        platform=LinkPlatform.YOUTUBE,
        last_verified_at=NOW,
        verify_due_at=LATER,
        artist="Eve",
        external_id="vid-1",
        url="https://www.youtube.com/watch?v=vid-1",
        match_score=7.5,
        status=status,
    )


# ── collect ──────────────────────────────────────────────────────────
def test_collect_axis_round_trips_and_upsert_is_idempotent(db) -> None:
    store = PostgresCollectStore(db)
    store.put_axis(ANIME, (_axis(1), _axis(2)))
    store.put_axis(ANIME, (_axis(1, title="교정된 제목", revision="r2"),))

    axis = store.get_axis(ANIME)
    assert [e.ordinal for e in axis] == [1, 2]
    assert axis[0].title == "교정된 제목"
    assert axis[0].provenance.revision == "r2"
    assert axis[0].air_date == "2026-01-01"
    # 0042 — 원제 컬럼이 없으면 PG 왕복에서 매핑 2순위 키가 조용히 사라진다(이번 결함과 같은 형태).
    assert axis[0].episode_title == "원제 1"


def test_collect_axis_exclusion_round_trips_with_reason_and_ordinal(db) -> None:
    """제외 목록은 "왜 빠졌는지"의 유일 기록이다 — 0051 사유·좌표가 PG 왕복에서 살아야 한다."""
    store = PostgresCollectStore(db)
    store.put_axis_exclusions(
        ANIME,
        (
            ExcludedPage(title="총집편", reason="no_number", raw_number=None),
            ExcludedPage(
                title="One Piece Film: Strong World - Episode 0",
                reason=EXCLUDE_SPECIAL,
                raw_number="0",
                ordinal=0,
            ),
        ),
    )
    rows = {x.title: x for x in store.get_axis_exclusions(ANIME)}
    assert rows["총집편"].ordinal is None
    special = rows["One Piece Film: Strong World - Episode 0"]
    assert (special.reason, special.raw_number, special.ordinal) == (EXCLUDE_SPECIAL, "0", 0)


def test_collect_purge_episode_removes_the_axis_row_and_its_derivatives(db) -> None:
    """특별편 소급 정리 — 축만 지우고 파생이 남으면 유령 회차가 계약 표면에 계속 뜬다."""
    store = PostgresCollectStore(db)
    store.put_axis(ANIME, (_axis(1), _axis(2)))
    store.put_episode_title(
        ANIME,
        EpisodeTitle(ordinal=2, title_en="EN", title_ko=None, provenance=Provenance("tmdb", "r1")),
    )
    store.upsert_anime_meta_episode(
        AnimeMetaEpisode(
            anime_id=ANIME,
            episode_ordinal=2,
            episode_title_en="EN",
            episode_title_en_provenance="collected",
        )
    )

    store.purge_episode(ANIME, 2)

    assert [e.ordinal for e in store.get_axis(ANIME)] == [1]
    assert [t.ordinal for t in store.get_episode_titles(ANIME)] == []
    assert store.get_anime_meta_episode(ANIME, 2) is None


def test_collect_state_and_axis_stay_separate_surfaces(db) -> None:
    # 같은 테이블이라 좁히지 않으면 빈-plot 비율의 모수가 부풀어 판정이 fail-open으로 흐른다.
    store = PostgresCollectStore(db)
    store.put_axis(ANIME, (_axis(1), _axis(2)))
    store.set_state(
        EpisodeCollectionState(
            anime_id=ANIME,
            episode_ordinal=2,
            status=CollectionStatus.EMPTY_PLOT,
            source_revision="r9",
        )
    )

    assert [s.episode_ordinal for s in store.get_states(ANIME)] == [2]  # 상태 기록분만
    assert [e.ordinal for e in store.get_axis(ANIME)] == [1, 2]  # 축은 그대로
    assert store.get_states(ANIME)[0].source_revision == "r9"


def test_collect_state_before_axis_creates_a_state_only_row(db) -> None:
    store = PostgresCollectStore(db)
    store.set_state(
        EpisodeCollectionState(
            anime_id=ANIME, episode_ordinal=7, status=CollectionStatus.FAILED, source_revision=None
        )
    )

    assert [s.status for s in store.get_states(ANIME)] == [CollectionStatus.FAILED]
    assert store.get_axis(ANIME) == []  # 축 적재분이 아니다


def test_collect_source_chunk_write_skip_overwrite_outcomes(db) -> None:
    store = PostgresCollectStore(db)
    assert store.write_source_chunk(_chunk("r1")) is ChunkWriteOutcome.WRITTEN
    assert store.write_source_chunk(_chunk("r1")) is ChunkWriteOutcome.SKIPPED
    assert store.write_source_chunk(_chunk("r2")) is ChunkWriteOutcome.OVERWRITTEN

    chunk = store.get_source_chunk(ANIME, 1)
    assert chunk.source_revision == "r2"
    assert chunk.needs_reextract is True  # 리비전 변경 → 하류 재추출 표시
    assert chunk.anchors == (1, 2)
    assert chunk.dropped_markers == ((3, "future_reference", "ep5"),)
    assert store.has_source_chunk(ANIME, 1, "r2") is True
    assert store.has_source_chunk(ANIME, 1, "r1") is False


def test_collect_filler_list_replace_is_authoritative(db) -> None:
    store = PostgresCollectStore(db)
    first = FillerList(
        verdicts=(
            FillerVerdict(1, CLASS_FILLER, "arc-1", PROVENANCE_AUTO, False, None),
            FillerVerdict(2, CLASS_CANON, None, PROVENANCE_AUTO, True, SIGNAL_MISMATCH),
        ),
        no_filler=False,
        marker=None,
    )
    store.put_filler_list(ANIME, first)
    store.put_filler_list(
        ANIME,
        FillerList(
            verdicts=(FillerVerdict(1, CLASS_CANON, None, PROVENANCE_AUTO, False, None),),
            no_filler=True,
            marker="no_filler_confirmed",
        ),
    )

    reloaded = store.get_filler_list(ANIME)
    assert [v.ordinal for v in reloaded.verdicts] == [1]  # 재분류가 옛 판정을 남기지 않는다
    assert reloaded.verdicts[0].classification == CLASS_CANON
    assert reloaded.no_filler is True
    assert reloaded.marker == "no_filler_confirmed"


def test_collect_filler_queue_signal_round_trips_with_queued_flag(db) -> None:
    store = PostgresCollectStore(db)
    store.put_filler_list(
        ANIME,
        FillerList(
            verdicts=(FillerVerdict(3, CLASS_CANON, None, PROVENANCE_AUTO, True, SIGNAL_MISMATCH),),
        ),
    )
    verdict = store.get_filler_list(ANIME).verdicts[0]
    assert verdict.queue_signal == SIGNAL_MISMATCH
    assert verdict.queued is True


def test_collect_profile_and_assets_round_trip(db) -> None:
    store = PostgresCollectStore(db)
    store.put_profile(
        WikiProfile(anime_id=ANIME, plot_headings=("Plot", "Summary"), human_reviewed=True)
    )
    store.put_episode_title(
        ANIME,
        EpisodeTitle(
            ordinal=1,
            title_en="Ryomen Sukuna",
            title_ko="료멘 스쿠나",
            provenance=_prov("tmdb", "rev-t"),
        ),
    )
    store.put_image_asset(
        ANIME,
        ImageAsset(
            entity_ref=f"{ANIME}:character:sukuna",
            s3_key="images/sukuna.png",
            reveal=REVEAL_FIRST_SEEN,
            first_seen_ordinal=1,
            provenance=_prov("anilist", "rev-a"),
            identity_suspect=False,
            state=ASSET_COLLECTED,
        ),
    )

    profile = store.get_profile(ANIME)
    assert profile.plot_headings == ("Plot", "Summary")
    assert profile.human_reviewed is True
    assert store.get_episode_titles(ANIME)[0].title_ko == "료멘 스쿠나"
    assert store.get_episode_titles(ANIME)[0].provenance.revision == "rev-t"
    assert store.get_image_assets(ANIME)[0].s3_key == "images/sukuna.png"


def test_collect_character_name_round_trip_and_upsert(db) -> None:
    """이름 2표기 왕복 + 같은 키 재수집 덮어쓰기(멱등) — 이름 노출 정책의 표기 연결 축."""
    store = PostgresCollectStore(db)
    ref = f"{ANIME}:character:gojo"
    store.put_character_name(
        ANIME,
        CharacterName(
            entity_ref=ref, name_full="Satoru Gojo", name_native="五条悟", provenance=_prov("anilist", "r1")
        ),
    )
    store.put_character_name(
        ANIME,
        CharacterName(
            entity_ref=ref, name_full="Satoru Gojo", name_native="五条 悟", provenance=_prov("anilist", "r2")
        ),
    )
    names = store.get_character_names(ANIME)
    assert [(n.name_full, n.name_native, n.provenance.revision) for n in names] == [
        ("Satoru Gojo", "五条 悟", "r2")
    ]


def test_collect_character_cast_round_trip_and_upsert(db) -> None:
    """출연 목록 왕복 + 재수집 덮어쓰기(멱등) — 표출 게이트·가면 링크의 대조 정본 축."""
    store = PostgresCollectStore(db)
    ref = f"{ANIME}:character:annie-leonhart"
    store.put_character_cast(
        ANIME,
        CharacterCast(
            entity_ref=ref,
            name_full="Annie Leonhart",
            name_native=None,
            role="SUPPORTING",
            alt_names=(),
            alt_spoiler_names=("Female Titan",),
            provenance=_prov("anilist", "r1"),
        ),
    )
    store.put_character_cast(
        ANIME,
        CharacterCast(
            entity_ref=ref,
            name_full="Annie Leonhart",
            name_native="アニ・レオンハート",
            role="MAIN",
            alt_names=("Annie Leonhardt",),
            alt_spoiler_names=("Female Titan",),
            provenance=_prov("anilist", "r2"),
        ),
    )
    rows = store.get_character_cast(ANIME)
    assert [
        (c.role, c.name_native, c.alt_names, c.alt_spoiler_names, c.provenance.revision) for c in rows
    ] == [("MAIN", "アニ・レオンハート", ("Annie Leonhardt",), ("Female Titan",), "r2")]

    # 수렴(prune) — 이번 수집에 없는 행은 회수된다(이름 교정의 유령 행이 사전을 오염시키지 않게).
    store.put_character_cast(
        ANIME,
        CharacterCast(
            entity_ref=f"{ANIME}:character:old-typo",
            name_full="Old Typo",
            name_native=None,
            role="SUPPORTING",
            alt_names=(),
            alt_spoiler_names=(),
            provenance=_prov("anilist", "r1"),
        ),
    )
    removed = store.prune_character_cast(ANIME, [ref])
    assert [c.entity_ref for c in removed] == [f"{ANIME}:character:old-typo"]
    assert [c.entity_ref for c in store.get_character_cast(ANIME)] == [ref]


def test_collect_character_cast_round_trips_the_name_parts(db) -> None:
    """이름·성 조각(0190) 왕복 — 비어 있는 조각은 NULL로 남고, 재수집이 채우면 덮어쓴다."""
    store = PostgresCollectStore(db)
    ref = f"{ANIME}:character:kafka-hibino"
    base = CharacterCast(
        entity_ref=ref,
        name_full="Kafka Hibino",
        name_native="日比野カフカ",
        role="MAIN",
        alt_names=(),
        alt_spoiler_names=(),
        provenance=_prov("anilist", "r1"),
    )
    store.put_character_cast(ANIME, base)
    (row,) = [c for c in store.get_character_cast(ANIME) if c.entity_ref == ref]
    assert (row.name_first, row.name_last) == (None, None)

    store.put_character_cast(ANIME, dc_replace(base, name_first="Kafka", name_last="Hibino"))
    (row,) = [c for c in store.get_character_cast(ANIME) if c.entity_ref == ref]
    assert (row.name_first, row.name_last) == ("Kafka", "Hibino")


def test_collect_source_mapping_keeps_revision_and_failloud_marker(db) -> None:
    # 0038 이전에는 리비전·마커를 담을 컬럼이 없어 매핑 불가 큐가 근거를 잃었다(조용한 성공 금지).
    store = PostgresCollectStore(db)
    store.put_source_mapping(
        SourceMapping(
            anime_id=ANIME,
            source="tmdb",
            source_key="s1e13",
            episode_ordinal=None,
            provenance=_prov("tmdb", "rev-42"),
            marker="tmdb 회차 매핑 불가(수동 교정 큐)",
        )
    )

    queued = store.unmapped_source_queue(ANIME)
    assert len(queued) == 1
    assert queued[0].provenance.revision == "rev-42"
    assert queued[0].marker == "tmdb 회차 매핑 불가(수동 교정 큐)"
    # 두 축 분리(0003 provenance = 교정 채널 · 0038 provenance_revision = 소스 리비전).
    assert queued[0].correction_channel == "auto"


def test_collect_source_mapping_confirmation_survives_recollection(db) -> None:
    # — 어드민 확정(manual)이 auto 재수집에 덮이면 확정한 회차가 매 런 큐로 복귀한다.
    store = PostgresCollectStore(db)
    store.put_axis(ANIME, (_axis(1), _axis(2)))  # 확정 대상 회차의 실재 근거(축 밖 확정은 0행)
    unmapped = SourceMapping(
        anime_id=ANIME,
        source="tmdb",
        source_key="s2e9",
        episode_ordinal=None,
        provenance=_prov("tmdb", "rev-42"),
        marker="tmdb_mapping_unresolved",
    )
    store.put_source_mapping(unmapped)
    # 축 밖 통산 확정은 0행(큐에서만 빠지고 결합할 회차가 없는 조용한 구멍 차단 — 계약 ④와 같은 규율).
    assert store.confirm_source_mapping(ANIME, "tmdb", "s2e9", 9999) is False
    assert store.unmapped_source_queue(ANIME)[0].episode_ordinal is None
    assert store.confirm_source_mapping(ANIME, "tmdb", "s2e9", 2) is True

    store.put_source_mapping(unmapped)  # 재수집의 auto 재산출
    rows = store.get_source_mappings(ANIME)
    assert [(r.episode_ordinal, r.correction_channel, r.marker) for r in rows] == [
        (2, "manual", None)
    ]
    assert store.unmapped_source_queue(ANIME) == []
    # 큐에 없는 키의 확정은 0행(조용히 새 행을 만들지 않는다).
    assert store.confirm_source_mapping(ANIME, "tmdb", "s9e9", 1) is False
    assert len(store.get_source_mappings(ANIME)) == 1


def test_collect_anime_meta_manual_priority_survives_recollection(db) -> None:
    store = PostgresCollectStore(db)
    store.upsert_anime_meta(
        AnimeMeta(anime_id=ANIME, title_ko="수기 제목", title_ko_provenance="manual")
    )
    merged = store.upsert_anime_meta(
        AnimeMeta(
            anime_id=ANIME,
            title_romaji="Jujutsu Kaisen",
            title_ko="수집 제목",
            title_ko_provenance="collected",
        )
    )

    assert merged.title_ko == "수기 제목"  # 수기 우선
    assert merged.title_romaji == "Jujutsu Kaisen"
    assert store.get_anime_meta(ANIME).title_ko == "수기 제목"


def test_collect_meta_correction_marker_clears_only_on_matching_timestamp(db) -> None:
    store = PostgresCollectStore(db)
    store.put_axis(ANIME, (_axis(1),))
    store.upsert_anime_meta_episode(AnimeMetaEpisode(anime_id=ANIME, episode_ordinal=1))
    store.correct_anime_meta(ANIME, "episode_title_ko", "교정 회차명", 1, at=NOW)

    pending = store.pending_meta_corrections(ANIME)
    assert [(p.field, p.episode_ordinal) for p in pending] == [("episode_title_ko", 1)]
    assert store.clear_meta_correction(ANIME, 1, LATER) is False  # 그 사이 새 교정 가정 → 유지
    assert store.clear_meta_correction(ANIME, 1, NOW) is True
    assert store.pending_meta_corrections(ANIME) == []


def test_collect_roster_resolution_writes_even_without_a_meta_row(db) -> None:
    store = PostgresCollectStore(db)
    assert store.set_roster_resolution(ANIME, {"entrypoint": "주술회전"}) is True
    assert store.get_anime_meta(ANIME).roster_resolution == {"entrypoint": "주술회전"}


# ── extract(delta) ───────────────────────────────────────────────────
def test_delta_append_switches_the_active_pointer_and_keeps_history(db) -> None:
    store = PostgresDeltaStore(db)
    first = store.append_version(
        anime_id=ANIME, episode_ordinal=1, block=Block.EPISODE_SUMMARY, lane=Lane.CANON,
        filler_arc_id=None, facts=[_fact()], reasoning_citations=[LineCitation(line=1)],
    )
    second = store.append_version(
        anime_id=ANIME, episode_ordinal=1, block=Block.EPISODE_SUMMARY, lane=Lane.CANON,
        filler_arc_id=None, facts=[_fact(kind=DeltaKind.STRENGTHEN)],
    )

    assert (first.version, second.version) == (1, 2)
    active = store.active_version(ANIME, 1, Block.EPISODE_SUMMARY)
    assert active.version == 2
    assert active.facts[0].kind is DeltaKind.STRENGTHEN
    history = store.all_versions(ANIME, 1, Block.EPISODE_SUMMARY)
    assert [v.version for v in history] == [1, 2]
    assert history[0].facts[0].kind is DeltaKind.NEW  # 과거 버전 불변(델타는 추가 전용·과거 불변)
    assert history[0].reasoning_citations == (LineCitation(line=1),)


@pytest.mark.parametrize(
    "ref",
    [
        SourceRef(basis="wiki", revision="4021"),
        SourceRef(basis="wiki", revision="r0"),
        SourceRef(basis="subtitle", synopsis_version=3),
        None,
    ],
    ids=["wiki", "wiki-r0", "subtitle", "unrecorded"],
)
def test_delta_source_ref_and_cited_digest_round_trip(db, ref) -> None:
    store = PostgresDeltaStore(db)
    fact = dc_replace(_fact(), cited_digest="e" * 64)
    store.append_version(
        anime_id=ANIME, episode_ordinal=1, block=Block.EPISODE_SUMMARY, lane=Lane.CANON,
        filler_arc_id=None, facts=[fact, _fact()], source_ref=ref,
    )

    active = store.active_version(ANIME, 1, Block.EPISODE_SUMMARY)

    assert active.source_ref == ref
    assert [f.cited_digest for f in active.facts] == ["e" * 64, None]


def test_delta_source_command_id_round_trips_and_defaults_to_none(db) -> None:
    store = PostgresDeltaStore(db)
    command_id = uuid.uuid4()
    store.append_version(
        anime_id=ANIME, episode_ordinal=1, block=Block.EPISODE_SUMMARY, lane=Lane.CANON,
        filler_arc_id=None, facts=[_fact()],
    )
    written = store.append_version(
        anime_id=ANIME, episode_ordinal=1, block=Block.EPISODE_SUMMARY, lane=Lane.CANON,
        filler_arc_id=None, facts=[_fact()], provenance="corrected", source_command_id=command_id,
    )

    versions = store.all_versions(ANIME, 1, Block.EPISODE_SUMMARY)

    assert written.source_command_id == command_id
    assert [v.source_command_id for v in versions] == [None, command_id]
    assert store.active_version(ANIME, 1, Block.EPISODE_SUMMARY).source_command_id == command_id


def test_reapplying_the_source_ref_migration_keeps_the_rows(db) -> None:
    store = PostgresDeltaStore(db)
    command_id = uuid.uuid4()
    store.append_version(
        anime_id=ANIME, episode_ordinal=1, block=Block.EPISODE_SUMMARY, lane=Lane.CANON,
        filler_arc_id=None, facts=[_fact()], source_command_id=command_id,
    )

    import pathlib

    migrations = pathlib.Path(__file__).resolve().parents[2] / "migrations"
    db.execute((migrations / "0199_extract_delta_source_ref.sql").read_text(encoding="utf-8"))

    assert store.active_version(ANIME, 1, Block.EPISODE_SUMMARY).source_command_id == command_id


def test_delta_source_ref_check_rejects_a_mixed_pair(db) -> None:
    psycopg = pytest.importorskip("psycopg")
    for basis, revision, version in (("wiki", None, None), ("subtitle", "1", 2), ("subtitle", None, None)):
        with pytest.raises(psycopg.errors.CheckViolation):
            db.execute(
                "INSERT INTO delta_version (anime_id, episode_ordinal, block, lane, version,"
                " max_episode_touched, source_basis, source_revision, source_synopsis_version)"
                " VALUES (%s, 9, 'episode-summary', 'canon', 1, 9, %s, %s, %s)",
                (ANIME, basis, revision, version),
            )


def test_delta_active_episodes_span_the_anime_axis_per_block(db) -> None:
    # known_topics 모수 전환의 저장소 축 — 잡 회차 범위와 무관하게 작품×블록의 활성 회차 전부.
    store = PostgresDeltaStore(db)
    for episode in (2, 1):
        store.append_version(
            anime_id=ANIME, episode_ordinal=episode, block=Block.CLUE_BOARD, lane=Lane.CANON,
            filler_arc_id=None, facts=[_fact()],
        )
    store.append_version(
        anime_id=ANIME, episode_ordinal=5, block=Block.WORLD_MEMO, lane=Lane.CANON,
        filler_arc_id=None, facts=[_fact()],
    )

    assert store.active_episodes(ANIME, Block.CLUE_BOARD) == [1, 2]
    assert store.active_episodes(ANIME, Block.WORLD_MEMO) == [5]


def test_delta_past_version_cannot_be_mutated(db) -> None:
    # 0010의 append-only 트리거가 P2를 스키마 수준에서 강제한다 — 어댑터에 수정 경로가 없는 근거다.
    psycopg = pytest.importorskip("psycopg")
    store = PostgresDeltaStore(db)
    store.append_version(
        anime_id=ANIME, episode_ordinal=1, block=Block.EPISODE_SUMMARY, lane=Lane.CANON,
        filler_arc_id=None, facts=[_fact()],
    )
    with pytest.raises(psycopg.errors.RaiseException):
        db.execute("UPDATE delta_version SET provenance = 'corrected' WHERE anime_id = %s", (ANIME,))


def test_delta_version_row_persists_the_body_hash_it_was_minted_with(db) -> None:
    """본문 해시는 행에 남고 읽기가 그 값을 되살린다 — JSONB 왕복이 표기를 흔들어도 키가 갈리지 않게."""
    store = PostgresDeltaStore(db)
    appended = store.append_version(
        anime_id=ANIME, episode_ordinal=1, block=Block.EPISODE_SUMMARY, lane=Lane.CANON,
        filler_arc_id=None, facts=[_fact()],
    )
    row = db.fetchone(
        "SELECT body_hash FROM delta_version WHERE anime_id = %s AND version = 1", (ANIME,)
    )
    assert row["body_hash"] == appended.body_hash
    assert store.active_version(ANIME, 1, Block.EPISODE_SUMMARY).body_hash == appended.body_hash


def test_delta_reextraction_of_a_changed_body_mints_a_different_row_hash(db) -> None:
    store = PostgresDeltaStore(db)
    kwargs = dict(
        anime_id=ANIME, episode_ordinal=1, block=Block.EPISODE_SUMMARY, lane=Lane.CANON,
        filler_arc_id=None,
    )
    same = [
        store.append_version(**kwargs, facts=[_fact()]).body_hash,
        store.append_version(**kwargs, facts=[_fact()]).body_hash,
    ]
    changed = store.append_version(
        **kwargs, facts=[dc_replace(_fact(), payload={"synopsisText": "Sukuna leaves."})]
    ).body_hash
    assert same[0] == same[1]
    assert changed not in same


def test_delta_chains_of_different_blocks_are_independent(db) -> None:
    store = PostgresDeltaStore(db)
    store.append_version(
        anime_id=ANIME, episode_ordinal=1, block=Block.EPISODE_SUMMARY, lane=Lane.CANON,
        filler_arc_id=None, facts=[_fact()],
    )
    other = store.append_version(
        anime_id=ANIME, episode_ordinal=1, block=Block.CHARACTER_GRAPH, lane=Lane.CANON,
        filler_arc_id=None, facts=[_fact(fold_key=f"{ANIME}:character:yuji")],
    )
    assert other.version == 1
    assert store.active_version(ANIME, 1, Block.EPISODE_SUMMARY).version == 1


# ── registry ─────────────────────────────────────────────────────────
def test_registry_entity_and_name_round_trip_with_snapshot(db) -> None:
    store = PostgresRegistryStore(db)
    store.upsert_entity(_entity())
    store.upsert_name(
        EntityName(entity_id=f"{ANIME}:character:sukuna", display_name="Sukuna", reveal_episode=3)
    )

    assert store.get_entity(f"{ANIME}:character:sukuna").kind is EntityKind.CHARACTER
    assert [n.reveal_episode for n in store.names_of(f"{ANIME}:character:sukuna")] == [3]
    assert set(store.snapshot(ANIME).entities) == {f"{ANIME}:character:sukuna"}
    assert [n.display_name for n in store.all_names(ANIME)] == ["Sukuna"]


def test_registry_redirect_keeps_both_rows_and_their_names(db) -> None:
    """병합은 간선이다 — 원천 엔티티·이름 행이 남아 그 id를 가리키는 추출 사실이 고아가 되지 않는다."""
    store = PostgresRegistryStore(db)
    store.upsert_entity(_entity("sukuna"))
    store.upsert_entity(_entity("iso-sukuna", isolated=True))
    store.upsert_name(
        EntityName(
            entity_id=f"{ANIME}:character:sukuna", display_name="Sukuna",
            reveal_episode=9, is_real_name=True,
        )
    )
    store.upsert_name(
        EntityName(entity_id=f"{ANIME}:character:iso-sukuna", display_name="Ryomen", reveal_episode=4)
    )

    applied = store.set_redirect(
        f"{ANIME}:character:iso-sukuna", f"{ANIME}:character:sukuna", origin="reconcile_iso"
    )

    assert applied is True
    assert store.get_entity(f"{ANIME}:character:iso-sukuna") is not None
    assert [n.display_name for n in store.names_of(f"{ANIME}:character:iso-sukuna")] == ["Ryomen"]
    identity = store.identity(ANIME)
    assert identity.canonical(f"{ANIME}:character:iso-sukuna") == f"{ANIME}:character:sukuna"
    # 두 번째 적용은 아무것도 바꾸지 않는다(이미 간선이 있다).
    assert (
        store.set_redirect(
            f"{ANIME}:character:iso-sukuna", f"{ANIME}:character:sukuna", origin="reconcile_iso"
        )
        is False
    )


def test_registry_redirect_refuses_locked_rows_and_cycles(db) -> None:
    store = PostgresRegistryStore(db)
    for slug in ("colt", "colt-grice", "falco"):
        store.upsert_entity(_entity(slug))
    db.execute(
        "UPDATE entity SET merge_locked = true WHERE entity_id = %s", (f"{ANIME}:character:falco",)
    )

    assert store.set_redirect(
        f"{ANIME}:character:colt-grice", f"{ANIME}:character:colt", origin="reconcile_cast"
    )
    # 잠긴 행(어드민이 되돌린 병합)은 다시 잇지 않는다.
    assert not store.set_redirect(
        f"{ANIME}:character:falco", f"{ANIME}:character:colt", origin="reconcile_cast"
    )
    # 순환은 저장소가 거절한다.
    assert not store.set_redirect(
        f"{ANIME}:character:colt", f"{ANIME}:character:colt-grice", origin="admin"
    )


def test_registry_redirect_trigger_rejects_a_sql_cycle_and_a_cross_kind_target(db) -> None:
    """어드민 SQL 교정이 순환·다른 종류 간선을 만들면 쓰는 순간 막힌다(잡 전체가 흔들리지 않게)."""
    import psycopg

    store = PostgresRegistryStore(db)
    store.upsert_entity(_entity("a"))
    store.upsert_entity(_entity("b"))
    store.upsert_entity(
        EntityRecord(
            entity_id=f"{ANIME}:ability:rasengan",
            kind=EntityKind.ABILITY,
            anime_id=ANIME,
            origin_lane=Lane.CANON,
            origin_filler_arc_id=None,
            isolated=False,
        )
    )
    db.execute(
        "UPDATE entity SET merged_into = %s WHERE entity_id = %s",
        (f"{ANIME}:character:b", f"{ANIME}:character:a"),
    )

    with pytest.raises(psycopg.Error):
        db.execute(
            "UPDATE entity SET merged_into = %s WHERE entity_id = %s",
            (f"{ANIME}:character:a", f"{ANIME}:character:b"),
        )
    with pytest.raises(psycopg.Error):
        db.execute(
            "UPDATE entity SET merged_into = %s WHERE entity_id = %s",
            (f"{ANIME}:ability:rasengan", f"{ANIME}:character:b"),
        )


def test_registry_redirect_never_merges_a_mask_into_its_real_name(db) -> None:
    """가면 노드에 본명 인물의 이른 카드·얼굴이 모이면 정체가 공개 전에 드러난다 — SQL로도 막힌다."""
    import psycopg

    store = PostgresRegistryStore(db)
    store.upsert_entity(_entity("female-titan"))
    store.upsert_entity(_entity("annie"))
    store.upsert_name(
        EntityName(
            entity_id=f"{ANIME}:character:annie", display_name="Annie Leonhart", reveal_episode=24,
            is_real_name=True, mask_of=f"{ANIME}:character:female-titan",
        )
    )

    assert not store.set_redirect(
        f"{ANIME}:character:female-titan", f"{ANIME}:character:annie", origin="admin"
    )
    with pytest.raises(psycopg.Error):
        db.execute(
            "UPDATE entity SET merged_into = %s WHERE entity_id = %s",
            (f"{ANIME}:character:annie", f"{ANIME}:character:female-titan"),
        )


# ── subtitle ─────────────────────────────────────────────────────────
def test_subtitle_new_fact_version_deactivates_the_previous_one(db) -> None:
    store = PostgresSubtitleStore(db)
    store.put_facts(ANIME, 1, "plain", [_subtitle_fact("첫 파생", version="v1")], "v1")
    store.put_facts(ANIME, 1, "plain", [_subtitle_fact("재파생", version="v2")], "v2")

    active = store.active_facts(ANIME, 1)
    assert [f.content for f in active] == ["재파생"]
    assert store.facts_version_exists(ANIME, 1, "plain", "v1") is True  # 감사용 잔존


def test_subtitle_put_facts_is_idempotent_on_the_same_version(db) -> None:
    store = PostgresSubtitleStore(db)
    for _ in range(3):
        store.put_facts(ANIME, 1, "plain", [_subtitle_fact("같은 사실")], "v1")
    assert len(store.active_facts(ANIME, 1)) == 1  # 재개 재실행이 행을 늘리지 않는다


def test_subtitle_name_surface_and_preview_flag_round_trip(db) -> None:
    """이름 표면·언어 태그·예고 플래그는 하류(이름 정책·reveal 하향)의 유일한 입력이라 왕복해야 한다."""
    store = PostgresSubtitleStore(db)
    fact = SubtitleFact(
        anime_id=ANIME,
        episode_ordinal=3,
        fact_type="name_reveal",
        content="다음 회차 예고에서 이름이 언급된다",
        track="plain",
        max_episode_touched=3,
        version_hash="v1",
        line_anchors=(509,),
        name_surface="샹크스",
        name_lang="ko",
        is_preview=True,
    )
    store.put_facts(ANIME, 3, "plain", [fact], "v1")
    (stored,) = store.active_facts(ANIME, 3)
    assert (stored.name_surface, stored.name_lang, stored.is_preview) == ("샹크스", "ko", True)


def test_subtitle_fact_evidence_round_trips_and_defaults_to_model(db) -> None:
    """근거 축은 재처리·진단이 사실을 고르는 열이라 왕복해야 하고, 명시 안 한 옛 경로는 모델로 남는다."""
    store = PostgresSubtitleStore(db)
    speaker = SubtitleFact(
        anime_id=ANIME,
        episode_ordinal=4,
        fact_type="name_reveal",
        content="자막이 화자 표기 「ミカサ」로 이름을 부른다",
        track="cc",
        max_episode_touched=4,
        version_hash="v1",
        line_anchors=(3, 9),
        name_surface="ミカサ",
        name_lang="ja",
        evidence="scan_speaker",
    )
    model = _subtitle_fact("모델 사실", ordinal=4)
    store.put_facts(ANIME, 4, "cc", [model, speaker], "v1")
    by_content = {fact.content: fact.evidence for fact in store.active_facts(ANIME, 4)}
    assert by_content == {"모델 사실": "model", "자막이 화자 표기 「ミカサ」로 이름을 부른다": "scan_speaker"}


def test_subtitle_fact_evidence_backfill_marks_only_rows_whose_phrase_names_their_own_surface(db) -> None:
    """0178 일괄 표시는 문구 안 표기가 그 행의 이름 표기와 같은 옛 스캔 행만 고른다 — 재처리 판정과 같다."""
    import pathlib

    migration = pathlib.Path(__file__).resolve().parents[2] / "migrations" / "0178_subtitle_fact_evidence.sql"
    sql = migration.read_text(encoding="utf-8")
    backfill = sql[sql.index("UPDATE subtitle_fact") :]
    store = PostgresSubtitleStore(db)
    rows = [
        ("자막이 「ゼクス」 표기로 이름을 부른다", "ゼクス"),  # 옛 스캔 행
        ("자막이 「ゼクス」 표기로 이름을 부른다", "ミナミ"),  # 문구 안 표기가 행의 표기와 다르다
        ("자막이 「」 표기로 이름을 부른다", ""),  # 표기가 없다
    ]
    facts = [
        dc_replace(
            _subtitle_fact(content, ordinal=6), fact_type="name_reveal", name_surface=surface, track="cc"
        )
        for content, surface in rows
    ]
    store.put_facts(ANIME, 6, "cc", facts, "v1")

    db.execute(backfill)

    by_surface = {fact.name_surface: fact.evidence for fact in store.active_facts(ANIME, 6)}
    assert by_surface == {"ゼクス": "scan_mention", "ミナミ": "model", "": "model"}


def test_subtitle_fact_rejects_an_unknown_evidence_kind(db) -> None:
    """근거 축은 닫힌 어휘 — 코드 enum 밖 값이 실리면 재처리가 그 행을 어느 축으로도 못 고른다."""
    psycopg = pytest.importorskip("psycopg")
    with pytest.raises(psycopg.errors.CheckViolation):
        db.execute(
            "INSERT INTO subtitle_fact(fact_id, anime_id, episode_ordinal, track, fact_type,"
            " content, max_episode_touched, version_hash, evidence)"
            " VALUES (%s, %s, 1, 'plain', 'name_reveal', 'x', 1, 'v1', 'llm')",
            (str(uuid.uuid4()), ANIME),
        )


def test_subtitle_fact_rejects_an_unknown_name_language_tag(db) -> None:
    """언어 태그는 닫힌 어휘 — 코드 스탬프가 아닌 값이 실리면 교차 스크립트 연결이 엇나간다."""
    psycopg = pytest.importorskip("psycopg")
    with pytest.raises(psycopg.errors.CheckViolation):
        db.execute(
            "INSERT INTO subtitle_fact(fact_id, anime_id, episode_ordinal, track, fact_type,"
            " content, max_episode_touched, version_hash, name_lang)"
            " VALUES (%s, %s, 1, 'plain', 'name_reveal', 'x', 1, 'v1', 'zz')",
            (str(uuid.uuid4()), ANIME),
        )


def test_subtitle_deactivate_and_future_facts_query(db) -> None:
    store = PostgresSubtitleStore(db)
    store.put_facts(ANIME, 1, "plain", [_subtitle_fact("현재", ordinal=1)], "v1")
    store.put_facts(ANIME, 5, "plain", [_subtitle_fact("미래", ordinal=5)], "v5")

    assert [f.content for f in store.facts_after(ANIME, 1)] == ["미래"]
    store.deactivate_facts(ANIME, 5)
    assert store.facts_after(ANIME, 1) == []  # 강등 회차의 부분 사실은 근거로 소비되지 않는다


def test_subtitle_derive_status_round_trips_every_marker(db) -> None:
    store = PostgresSubtitleStore(db)
    store.put_episode_derive(
        EpisodeDeriveRecord(
            anime_id=ANIME, episode_ordinal=2, status="ok", fact_count=1,
            track="cc", retry_count=2, sentinel_names_masked=True,
            marker="모델이 이 회차 자막에서 충분한 사실을 못 뽑았을 가능성",
            dialogue_line_count=120, recall_ratio=0.00833, recall_signal_ratio=0.02,
            recall_signal=True, model_fact_count=5, dropped_fact_count=4,
            drop_reasons=(("quote_mismatch", 3), ("segment_cross", 1)),
        )
    )
    store.put_episode_derive(
        EpisodeDeriveRecord(anime_id=ANIME, episode_ordinal=3, status="fallback", fact_count=0)
    )
    record = store.episode_derive(ANIME, 2)
    assert (record.model_fact_count, record.dropped_fact_count) == (5, 4)
    assert record.drop_reasons == (("quote_mismatch", 3), ("segment_cross", 1))
    # 잰 적 없는 행은 NULL 그대로다 — 0·빈 객체로 바뀌면 「모델이 0건을 냈다」와 같아진다.
    unmeasured = store.episode_derive(ANIME, 3)
    assert (unmeasured.model_fact_count, unmeasured.dropped_fact_count, unmeasured.drop_reasons) == (
        None, None, None,
    )
    assert (record.status, record.retry_count) == ("ok", 2)
    assert record.sentinel_names_masked is True
    # 비율은 NUMERIC이라 Decimal로 돌아온다 — 비교·산술이 float 경로와 섞이지 않아야 한다.
    assert record.recall_signal is True
    assert record.recall_ratio == pytest.approx(0.00833)
    assert record.recall_signal_ratio == pytest.approx(0.02)
    assert record.dialogue_line_count == 120
    assert [r.episode_ordinal for r in store.episode_derive_records(ANIME)] == [2, 3]


def test_subtitle_derive_status_rejects_more_drops_than_model_facts(db) -> None:
    """탈락 수는 모델 사실 수를 넘을 수 없다 — 일부만 잰 행도 거부한다(잰 값과 안 잰 값이 섞인 행)."""
    import psycopg

    for model, dropped, reasons in ((2, 3, "{}"), (2, None, "{}"), (2, 1, None)):
        with pytest.raises(psycopg.errors.CheckViolation):
            db.execute(
                "INSERT INTO subtitle_derive_status(anime_id, episode_ordinal, status, fact_count,"
                " model_fact_count, dropped_fact_count, drop_reasons)"
                " VALUES (%s, 8, 'ok', 0, %s, %s, %s::jsonb)",
                (ANIME, model, dropped, reasons),
            )


def test_subtitle_derive_status_rejects_the_retired_downgraded_state(db) -> None:
    """강등은 폐지된 상태다 — 어휘에 남겨 두면 회귀로 다시 쓰여도 제약이 막지 못한다."""
    import psycopg

    with pytest.raises(psycopg.errors.CheckViolation):
        db.execute(
            "INSERT INTO subtitle_derive_status(anime_id, episode_ordinal, status, fact_count)"
            " VALUES (%s, 9, 'downgraded', 0)",
            (ANIME,),
        )


def test_subtitle_absence_issue_confirmation_survives_revalidation(db) -> None:
    """부재 확정은 사람 판단이라 재검증이 덮지 않는다 — 덮으면 확정 클릭이 매번 무효가 된다."""
    store = PostgresSubtitleStore(db)
    store.put_absence_issue(
        AbsenceIssue(anime_id=ANIME, episode_ordinal=3, source="subs", candidate_count=2,
                     marker="배정 자막 0건")
    )
    assert len(store.absence_issues(ANIME, unconfirmed_only=True)) == 1
    assert store.confirm_absence_issue(ANIME, "subs", 3) is True

    # 재검증이 같은 회차를 다시 올린다(후보 수만 갱신) — 확정은 유지돼야 한다.
    store.put_absence_issue(
        AbsenceIssue(anime_id=ANIME, episode_ordinal=3, source="subs", candidate_count=5,
                     marker="배정 자막 0건")
    )
    issue = store.absence_issue(ANIME, "subs", 3)
    assert issue.is_confirmed is True
    assert issue.candidate_count == 5
    assert store.absence_issues(ANIME, unconfirmed_only=True) == []


def test_subtitle_absence_issue_discard_spares_confirmed_rows(db) -> None:
    # 자막이 붙은 회차의 미확정 후보는 철회한다. 확정분은 기록이라 남긴다(왜 자막이 없었는지의 답).
    store = PostgresSubtitleStore(db)
    store.put_absence_issue(AbsenceIssue(anime_id=ANIME, episode_ordinal=4, source="subs"))
    store.put_absence_issue(AbsenceIssue(anime_id=ANIME, episode_ordinal=5, source="subs"))
    store.confirm_absence_issue(ANIME, "subs", 5)

    assert store.discard_absence_issue(ANIME, "subs", 4) is True
    assert store.discard_absence_issue(ANIME, "subs", 5) is False  # 확정분은 철회 대상 아님
    remaining = {i.episode_ordinal for i in store.absence_issues(ANIME)}
    assert 4 not in remaining
    assert 5 in remaining


def test_subtitle_absence_confirm_of_an_unknown_episode_fails(db) -> None:
    # 큐에 없는 회차의 확정이 조용히 성공하면 오타 회차가 영구 면제로 남는다.
    store = PostgresSubtitleStore(db)
    assert store.confirm_absence_issue(ANIME, "subs", 404) is False


def test_subtitle_source_entry_upsert_refreshes_the_link_and_keeps_first_seen(db) -> None:
    """재발견이 링크·시즌·파일 수를 갱신한다 — 반영되지 않으면 어드민이 낡은 링크를 연다."""
    store = PostgresSubtitleStore(db)
    store.put_source_entry(
        SourceEntry(
            anime_id=ANIME, source="subs", entry="Show 2nd Season",
            entry_url="https://subs.example/entry/100", season=2, file_count=3,
        )
    )
    store.put_source_entry(
        SourceEntry(
            anime_id=ANIME, source="subs", entry="Show 2nd Season",
            entry_url="https://subs.example/entry/101", season=2, file_count=12,
        )
    )

    entries = store.source_entries(ANIME)
    assert [(e.entry, e.entry_url, e.file_count) for e in entries] == [
        ("Show 2nd Season", "https://subs.example/entry/101", 12)
    ]
    row = db.fetchone(
        "SELECT first_seen_at, last_seen_at FROM subtitle_source_entry"
        " WHERE anime_id = %s AND source = 'subs' AND entry = %s",
        (ANIME, "Show 2nd Season"),
    )
    assert row["first_seen_at"] <= row["last_seen_at"]  # 최초 발견은 보존, 재발견만 갱신


def test_subtitle_absence_issue_round_trips_its_entry_link(db) -> None:
    """회차마다 열어야 할 엔트리 — 재검증이 확정을 유지하면서도 링크는 최신으로 끌어올린다."""
    store = PostgresSubtitleStore(db)
    store.put_absence_issue(
        AbsenceIssue(anime_id=ANIME, episode_ordinal=13, source="subs", entry="Show 2nd Season")
    )
    assert store.absence_issue(ANIME, "subs", 13).entry == "Show 2nd Season"

    assert store.confirm_absence_issue(ANIME, "subs", 13) is True
    store.put_absence_issue(
        AbsenceIssue(anime_id=ANIME, episode_ordinal=13, source="subs", entry="Show S2 (renamed)")
    )
    confirmed = store.absence_issue(ANIME, "subs", 13)
    assert confirmed.is_confirmed is True
    assert confirmed.entry == "Show S2 (renamed)"


def test_subtitle_reliability_score_round_trips_forward_bleed_evidence(db) -> None:
    store = PostgresSubtitleStore(db)
    store.put_reliability_score(
        ReliabilityScore(
            anime_id=ANIME, delta_id="d1", target_kind="delta", confidence_score=0.875,
            forward_bleed=True,
            hallucination=True, hallucination_claims=("무근거 지목 인용",),
            # 가산 감사 필드(evidence_no·version_hash)까지 왕복 — 좌표 2필드가 FE 계약 정본이고
            # 이 둘은 「어느 목록의 몇 번을 인용했나」의 사후 감사다.
            evidence=(
                ForwardBleedEvidence(
                    future_ordinal=7, line=2, evidence_no=3, version_hash="batch-a",
                    delta_claim="무근거로 지목된 서술",
                ),
            ),
            scoring_quality_marker=True, stop_reason="pass", scored_evidence_cap=40,
        )
    )
    score = store.reliability_score(ANIME, "d1")
    assert score.confidence_score == pytest.approx(0.875)
    assert score.evidence == (
        ForwardBleedEvidence(
            future_ordinal=7, line=2, evidence_no=3, version_hash="batch-a",
            delta_claim="무근거로 지목된 서술",
        ),
    )
    assert score.scoring_quality_marker is True
    assert score.hallucination_claims == ("무근거 지목 인용",)  # 0160 가산 열 왕복
    assert score.scored_evidence_cap == 40  # 재채점 축 스탬프(NULL = 레거시 1회 재진입)
    assert [s.delta_id for s in store.reliability_scores(ANIME)] == ["d1"]


def test_subtitle_reliability_score_reads_legacy_evidence_without_the_audit_fields(db) -> None:
    """구 행(evidence_no·version_hash 도입 전 JSONB)은 결손이 정상 — 리더가 기본값으로 접는다."""
    store = PostgresSubtitleStore(db)
    store.put_reliability_score(
        ReliabilityScore(
            anime_id=ANIME, delta_id="d-legacy", target_kind="delta", confidence_score=0.5,
            forward_bleed=True, evidence=(ForwardBleedEvidence(future_ordinal=7, line=2),),
        )
    )
    # 도입 전 형태로 강제 — 좌표 2키만 남긴다(구 행 재현).
    db.execute(
        "UPDATE reliability_score SET evidence = %s WHERE anime_id = %s AND delta_id = %s",
        ('[{"future_ordinal": 7, "line": 2}]', ANIME, "d-legacy"),
    )
    score = store.reliability_score(ANIME, "d-legacy")
    assert score.evidence == (ForwardBleedEvidence(future_ordinal=7, line=2),)
    assert score.evidence[0].evidence_no is None
    assert score.evidence[0].version_hash == ""


def test_subtitle_prune_scores_removes_stale_delta_rows_only(db) -> None:
    """정리 대상은 유효 집합 밖 **delta 축** 행뿐 — 후보 축 행은 delta id로 키잉되지 않는다."""
    store = PostgresSubtitleStore(db)
    for delta_id, kind in (("live", "delta"), ("stale", "delta"), ("cand-1", "candidate")):
        store.put_reliability_score(
            ReliabilityScore(
                anime_id=ANIME, delta_id=delta_id, target_kind=kind, confidence_score=0.5,
            )
        )

    assert store.prune_reliability_scores(ANIME, {"live"}) == 1
    assert sorted(s.delta_id for s in store.reliability_scores(ANIME)) == ["cand-1", "live"]


def test_subtitle_prune_candidates_keeps_exactly_the_requested_ids(db) -> None:
    store = PostgresSubtitleStore(db)
    kept, dropped = uuid.uuid5(uuid.NAMESPACE_URL, "keep"), uuid.uuid5(uuid.NAMESPACE_URL, "drop")
    for candidate_id in (kept, dropped):
        store.put_candidate(
            EnrichmentCandidate(
                candidate_id=candidate_id,
                anime_id=ANIME,
                episode_ordinal=5,
                block_type=Block.EPISODE_SUMMARY.value,
                delta_payload={"content": "보강"},
                state="inert",
            )
        )

    assert store.prune_candidates(ANIME, {kept}) == 1
    assert [c.candidate_id for c in store.candidates(ANIME)] == [kept]


def test_subtitle_candidate_state_transition_overwrites_in_place(db) -> None:
    store = PostgresSubtitleStore(db)
    candidate = EnrichmentCandidate(
        candidate_id=uuid.uuid5(uuid.NAMESPACE_URL, "c1"),
        anime_id=ANIME,
        episode_ordinal=5,
        block_type=Block.EPISODE_SUMMARY.value,
        delta_payload={"content": "보강"},
        state="inert",
        line_anchors=(1,),
        confidence_score=0.9,
        harness_findings=(HarnessFinding(criterion="specificity", target="c", reason="모호"),),
    )
    store.put_candidate(candidate)
    candidate.state = "auto_promoted"
    candidate.promoted_delta_id = "delta-9"
    store.update_candidate(candidate)

    stored = store.get_candidate(candidate.candidate_id)
    assert (stored.state, stored.promoted_delta_id) == ("auto_promoted", "delta-9")
    assert stored.harness_findings[0].criterion == "specificity"
    assert len(store.candidates(ANIME)) == 1


def test_subtitle_mapping_issue_upsert_and_resolution(db) -> None:
    store = PostgresSubtitleStore(db)
    issue = MappingIssue(
        anime_id=ANIME, source="subs", entry="e1", file="f1.srt",
        entry_url="https://subs/e1", file_url="https://subs/e1/f1.srt",
        parser_candidates=(12, 13),
    )
    store.put_mapping_issue(issue)
    store.put_mapping_issue(issue)  # 중복 적재 흡수

    assert len(store.mapping_issues(ANIME, unresolved_only=True)) == 1
    assert store.resolve_mapping_issue(ANIME, "subs", "e1", "f1.srt") is True
    assert store.mapping_issues(ANIME, unresolved_only=True) == []
    assert store.mapping_issues(ANIME)[0].parser_candidates == (12, 13)
    assert store.resolve_mapping_issue(ANIME, "subs", "e1", "없는 파일") is False


# ── process ──────────────────────────────────────────────────────────
def test_process_embedding_round_trips_the_pgvector_payload(db) -> None:
    tables = PostgresProcessTables(db)
    tables.write_embedding(_embedding("k1"))
    tables.write_embedding(_embedding("k1"))  # content-addressed 멱등

    chunks = tables.embeddings_of(ANIME)
    assert len(chunks) == 1
    assert chunks[0].dimension == EMBED_DIM
    assert len(chunks[0].vector) == EMBED_DIM
    assert chunks[0].vector[:3] == (0.0, 1.0, 2.0)
    assert tables.existing_embedding_keys(ANIME) == {"k1"}
    assert tables.embedding_chunk_count(ANIME) == 1


def test_process_prune_embeddings_drops_only_stale_sources(db) -> None:
    tables = PostgresProcessTables(db)
    tables.write_embedding(_embedding("k1", source_id="d1"))
    tables.write_embedding(_embedding("k2", source_id="d2"))

    tables.prune_embeddings(ANIME, {"d1"})
    assert tables.embedded_source_ids(ANIME) == {"d1"}
    tables.prune_embeddings(ANIME, set())
    assert tables.embedding_chunk_count(ANIME) == 0  # 유효 집합이 비면 전량 정리


def test_process_manual_glossary_correction_stacks_superseded_display(db) -> None:
    tables = PostgresProcessTables(db)
    tables.write_glossary_entry(_glossary("스쿠나"))

    assert tables.update_glossary_display_ko(ANIME, f"{ANIME}:character:sukuna", "ko", "료멘") is True
    assert tables.update_glossary_display_ko(ANIME, f"{ANIME}:character:sukuna", "ko", "량면") is True

    entry = tables.glossary_entries(ANIME)[0]
    assert entry.display_ko == "량면"
    assert entry.superseded_display_ko == ("스쿠나", "료멘")  # gate② 교체 채널(0034)
    assert entry.provenance is proc_models.Provenance.MANUAL
    assert tables.update_glossary_display_ko(ANIME, "없는 엔티티", "ko", "x") is False


def test_process_term_entry_round_trips_its_first_episode_into_the_glossary_surface(db) -> None:
    """용어 행의 등장 회차(0168)는 행에 남고, 등재 표면의 첫 등장 회차가 그 값으로 채워진다 — 용어
    행은 fold 키가 없어 종전 산출식이 항상 NULL이었다(실측: 진격의 거인 용어 40행 전부)."""
    tables = PostgresProcessTables(db)
    term = proc_models.GlossaryEntry(
        entity_id=f"{ANIME}:term:armoredtitan",
        anime_id=ANIME,
        surface_en="Armored Titan",
        is_person=False,
        provenance=proc_models.Provenance.LLM_GENERATED,
        match_stage=proc_models.MatchStage.SEMANTIC,
        exposure_count=27,
        display_ko="갑옷 거인",
        first_episode=2,
    )
    tables.write_glossary_entry(term)
    tables.write_glossary_entry(_glossary("스쿠나"))  # 엔티티 행은 회차 없이(종전 축 그대로)

    stored = {e.entity_id: e for e in tables.glossary_entries(ANIME)}
    assert stored[term.entity_id].first_episode == 2
    assert stored[f"{ANIME}:character:sukuna"].first_episode is None

    row = db.fetchone(
        "SELECT first_appearance_ordinal FROM contract.v_glossary"
        " WHERE anime_id = %s AND entity_id = %s",
        (ANIME, term.entity_id),
    )
    assert row["first_appearance_ordinal"] == 2


def test_process_name_policy_upsert_keeps_every_surface(db) -> None:
    tables = PostgresProcessTables(db)
    tables.write_name_policy(
        proc_models.NamePolicyRow(
            anime_id=ANIME, name_key="k1", surface="Sukuna", reveal_start=None,
            source=proc_models.NameSource.ROSTER, auto_activated=True,
            surfaces=("Sukuna", "스쿠나"),
        )
    )
    tables.write_name_policy(
        proc_models.NamePolicyRow(
            anime_id=ANIME, name_key="k1", surface="Sukuna", reveal_start=3,
            source=proc_models.NameSource.REGISTRY,
        )
    )

    row = tables.name_policy_row(ANIME, "k1")
    assert row.reveal_start == 3  # upsert(삭제 없음 — fail-safe)
    assert row.all_surfaces() == ("Sukuna",)
    assert [r.name_key for r in tables.name_policy_rows(ANIME)] == ["k1"]


def test_process_name_policy_readings_roundtrip(db) -> None:
    # 원어 병기(가나·한자 포함)는 마스킹 표면과 분리된 스캔·대조 축으로 영속된다(0165) — 정렬 저장(결정적).
    tables = PostgresProcessTables(db)
    tables.write_name_policy(
        proc_models.NamePolicyRow(
            anime_id=ANIME, name_key="갑주의 거인", surface="갑주의 거인", reveal_start=None,
            source=proc_models.NameSource.ROSTER, auto_activated=True,
            surfaces=("갑주의 거인", "Armored Titan"), readings=("鎧の巨人", "Armored Titan"),
        )
    )

    row = tables.name_policy_row(ANIME, "갑주의 거인")
    assert row.readings == ("Armored Titan", "鎧の巨人")
    assert "鎧の巨人" not in row.all_surfaces()


def test_process_name_policy_group_key_and_role_roundtrip(db) -> None:
    tables = PostgresProcessTables(db)
    tables.write_name_policy(
        proc_models.NamePolicyRow(
            anime_id=ANIME, name_key="에렌", surface="에렌", reveal_start=1,
            source=proc_models.NameSource.ROSTER, group_key="a:eren", name_role="roster",
        )
    )

    row = tables.name_policy_row(ANIME, "에렌")
    assert (row.group_key, row.name_role) == ("a:eren", "roster")


def test_process_name_policy_guarded_upsert_skips_a_row_changed_after_the_read(db) -> None:
    """잡 쓰기 가드 — 지금 줄의 (공개 회차, 근거)가 정책 단계가 읽은 값과 다르면 덮지 않는다(사람 저장)."""
    tables = PostgresProcessTables(db)
    human = proc_models.NamePolicyRow(
        anime_id=ANIME, name_key="조로", surface="조로", reveal_start=2,
        source=proc_models.NameSource.ROSTER, reveal_basis="manual",
    )
    tables.write_name_policy(human)
    computed = dc_replace(human, reveal_start=3, reveal_basis="subtitle")

    assert tables.write_name_policy(computed, expected=(3, "subtitle")) is False
    assert tables.name_policy_row(ANIME, "조로").reveal_start == 2
    assert tables.write_name_policy(computed, expected=(2, "manual")) is True
    assert tables.name_policy_row(ANIME, "조로").reveal_start == 3
    # 읽을 때 없던 줄(기대값 None)은 가드 없이 들어간다.
    assert tables.write_name_policy(dc_replace(human, name_key="상디"), expected=None) is True


def test_process_name_reveal_change_requires_a_reason_except_for_a_pin_release(db) -> None:
    tables = PostgresProcessTables(db)
    tables.record_name_reveal_change(
        proc_models.NameRevealChange(
            anime_id=ANIME, name_key="조로", group_key="조로", change_kind="pin_released",
            before_reveal_start=1, after_reveal_start=3, before_basis="manual", after_basis="subtitle",
            added_surfaces=("Zolo",), job_id=str(uuid.UUID(int=7)),
        )
    )
    with pytest.raises(Exception, match="name_reveal_change_reason_ck"):
        tables.record_name_reveal_change(
            proc_models.NameRevealChange(
                anime_id=ANIME, name_key="조로", group_key="조로", change_kind="save",
                before_reveal_start=3, after_reveal_start=1, before_basis="subtitle", after_basis="manual",
                actor_name="admin", reason="  ",
            )
        )

    row = db.fetchone("SELECT * FROM name_reveal_change WHERE anime_id = %s", (ANIME,))
    assert (row["change_kind"], row["actor_name"]) == ("pin_released", "pipeline")
    assert row["added_surfaces"] == ["Zolo"]
    assert str(row["job_id"]) == str(uuid.UUID(int=7))


def test_process_reading_summaries_replace_only_managed_kinds(db) -> None:
    tables = PostgresProcessTables(db)
    for kind, key in (
        (proc_models.SummaryKind.SEASON, "season:1"),
        (proc_models.SummaryKind.BLOCK, "block:1"),
    ):
        tables.write_reading_summary(
            proc_models.ReadingSummary(
                summary_key=key, anime_id=ANIME, kind=kind, unit_id="u1", boundary_n=1,
                text="요약", source_delta_ids=("d1",), version="h1",
            )
        )

    tables.replace_reading_summaries(
        ANIME,
        [
            proc_models.ReadingSummary(
                summary_key="season:2", anime_id=ANIME, kind=proc_models.SummaryKind.SEASON,
                unit_id="u1", boundary_n=2, text="새 요약", version="h2",
            )
        ],
        frozenset({proc_models.SummaryKind.SEASON.value}),
    )

    keys = {s.summary_key for s in tables.reading_summaries(ANIME)}
    assert keys == {"season:2", "block:1"}  # 관리 밖 종류는 남는다


def test_process_summary_isolations_replace_authoritatively(db) -> None:
    tables = PostgresProcessTables(db)
    tables.replace_summary_isolations(
        ANIME,
        [
            proc_models.SummaryIsolation(
                anime_id=ANIME, kind=proc_models.SummaryKind.RECAP, unit_id="w1",
                boundary_n=2, leaked_names=("Sukuna",), reason="leak",
            )
        ],
    )
    tables.replace_summary_isolations(ANIME, [])

    assert tables.summary_isolations(ANIME) == []


def test_process_summary_isolation_reason_round_trips_per_discard_branch(db) -> None:
    """폐기 갈래가 행에 남는다 — 길이 위반과 누출이 같은 모양으로 쌓이면 검수에서 갈래가 사라진다."""
    tables = PostgresProcessTables(db)
    tables.replace_summary_isolations(
        ANIME,
        [
            proc_models.SummaryIsolation(
                anime_id=ANIME, kind=proc_models.SummaryKind.SEASON, unit_id="s1",
                boundary_n=1, leaked_names=("Sukuna",), reason="leak",
            ),
            proc_models.SummaryIsolation(
                anime_id=ANIME, kind=proc_models.SummaryKind.SEASON, unit_id="s1",
                boundary_n=2, reason="over-length",
            ),
        ],
    )

    assert {i.boundary_n: i.reason for i in tables.summary_isolations(ANIME)} == {
        1: "leak",
        2: "over-length",
    }


def test_process_summary_isolation_rejects_a_reason_outside_the_discard_vocabulary(db) -> None:
    """사유 어휘는 코드의 폐기 갈래와 같은 집합이다 — 갈라지면 읽는 쪽이 없는 갈래를 만나게 된다."""
    import psycopg

    with pytest.raises(psycopg.errors.CheckViolation):
        db.execute(
            "INSERT INTO reading_summary_isolation"
            "(anime_id, kind, unit_id, boundary_n, reason) VALUES (%s,'recap','w1',2,'unknown')",
            (ANIME,),
        )


def test_process_summary_isolation_reason_is_nullable_for_rows_written_before_the_stamp(db) -> None:
    """기존 행은 NULL이다 — 사유를 지어내 채우면 실행 시점 판정이 아니라 마이그레이션의 추측이 된다."""
    db.execute(
        "INSERT INTO reading_summary_isolation"
        "(anime_id, kind, unit_id, boundary_n) VALUES (%s,'recap','w-legacy',7)",
        (ANIME,),
    )

    rows = PostgresProcessTables(db).summary_isolations(ANIME)
    assert [(r.unit_id, r.reason) for r in rows] == [("w-legacy", None)]


def test_process_completion_markers_survive_a_new_store_instance(db) -> None:
    # 0036 신설의 근거 — 마커가 프로세스와 함께 사라지면 매 증분 잡이 글로서리·요약을 전량 재생성한다.
    PostgresProcessTables(db).set_glossary_input_hash(ANIME, "g-hash")
    PostgresProcessTables(db).set_summary_input_hash(ANIME, "s-hash")

    fresh = PostgresProcessTables(db)
    assert fresh.glossary_input_hash(ANIME) == "g-hash"
    assert fresh.summary_input_hash(ANIME) == "s-hash"
    assert fresh.summary_input_hash(999) is None


# ── song_link ────────────────────────────────────────────────────────
def test_song_link_upsert_round_trips_and_orders_deterministically(db) -> None:
    store = PostgresSongLinkStore(db)
    link = _song_link(LinkStatus.CANDIDATE)
    store.upsert_link(link)
    store.upsert_link(_song_link(LinkStatus.APPROVED, link_id=link.link_id))

    rows = store.links(ANIME)
    assert len(rows) == 1  # link_id 키 upsert(재수집이 후보를 부풀리지 않는다)
    assert rows[0].status is LinkStatus.APPROVED
    assert rows[0].match_score == pytest.approx(7.5)
    assert store.get_link(link.link_id).song_title == "Kaikai Kitan"


def test_song_link_second_approval_of_the_same_song_is_rejected(db) -> None:
    # 0030 승인 부분 유니크 — 게시 URL이 둘이 되는 상태를 스키마가 막는다(인메모리는 못 잡는다).
    psycopg = pytest.importorskip("psycopg")
    store = PostgresSongLinkStore(db)
    store.upsert_link(_song_link(LinkStatus.APPROVED))
    with pytest.raises(psycopg.errors.UniqueViolation):
        store.upsert_link(_song_link(LinkStatus.APPROVED))


def test_song_search_attempt_upsert_and_clear(db) -> None:
    store = PostgresSongLinkStore(db)
    store.upsert_search_attempt(
        SongSearchAttempt(
            anime_id=ANIME, song_key="op1", platform=LinkPlatform.YOUTUBE,
            failure_count=1, last_attempt_at=NOW, next_attempt_at=LATER,
        )
    )
    store.upsert_search_attempt(
        SongSearchAttempt(
            anime_id=ANIME, song_key="op1", platform=LinkPlatform.YOUTUBE,
            failure_count=2, last_attempt_at=LATER, next_attempt_at=LATER,
        )
    )

    attempts = store.search_attempts(ANIME)
    assert [a.failure_count for a in attempts] == [2]
    store.clear_search_attempt(ANIME, "op1", LinkPlatform.YOUTUBE)
    assert store.search_attempts(ANIME) == []


# ── translation cache ─────────────────────────────────────────
def test_translation_cache_is_shared_within_a_namespace_and_across_jobs(db) -> None:
    namespace = translation_namespace(lang="ko")
    store = PostgresTranslationCacheStore(db)
    cache = store.cache_for(namespace)
    cache.put("Sukuna speaks.", "스쿠나가 말한다.")

    assert store.cache_for(namespace) is cache  # 같은 네임스페이스 = 같은 인스턴스(쓰기 공유)
    # 새 프로세스(= 새 스토어)가 같은 번역을 재사용한다 — 인메모리 어댑터에는 없던 승격.
    reloaded = PostgresTranslationCacheStore(db).cache_for(namespace)
    assert reloaded.get("Sukuna speaks.") == "스쿠나가 말한다."


def test_translation_cache_generations_do_not_leak_into_each_other(db) -> None:
    store = PostgresTranslationCacheStore(db)
    store.cache_for(translation_namespace(lang="ko", generation=1)).put("A", "가")
    other = store.cache_for(translation_namespace(lang="ko", generation=2))

    assert other.get("A") is None  # 세대를 올리면 옛 번역을 재사용하지 않는다(산출 변경의 반경)


def test_translation_cache_rows_keep_their_origin_across_jobs(db) -> None:
    """같은 세대 안에서는 제조법이 다른 번역이 섞인다 — 행이 제 출처를 기억하고, 새로 옮기면 출처도 바뀐다."""
    namespace = translation_namespace(lang="ko")
    store = PostgresTranslationCacheStore(db)
    store.cache_for(namespace, recipe="m1|p1").put("A", "가")
    later = PostgresTranslationCacheStore(db).cache_for(namespace, recipe="m2|p2")

    assert later.get("A") == "가"  # 제조법이 바뀌어도 재사용한다
    assert later.origin_of("A") == "m1|p1"
    later.put("A", "가2")
    assert PostgresTranslationCacheStore(db).cache_for(namespace).origin_of("A") == "m2|p2"


def test_the_first_generation_namespace_reads_rows_written_before_the_swap(db) -> None:
    """정의 교체 이전 행(운영 네임스페이스 문자열 · 출처 빈 값)을 1세대가 그대로 읽는다(행을 안 옮긴다)."""
    db.execute(
        "INSERT INTO translation_cache (namespace, source_hash, source_text, translated_text)"
        " VALUES (%s, %s, %s, %s)",
        ("ko|gemini-3.5-flash|67517593c6a07945", "h-a", "Old line.", "옛 줄."),
    )
    cache = PostgresTranslationCacheStore(db).cache_for(translation_namespace(lang="ko"))

    assert cache.get("Old line.") == "옛 줄."
    assert cache.origin_of("Old line.") == ""  # 빈 출처 = v1.2.0 운영 번역


def test_translation_cache_key_survives_a_string_longer_than_the_index_limit(db) -> None:
    # 0037이 원문 대신 해시를 키로 쓰는 이유 — btree 엔트리 상한(~2704B)에 긴 문장이 걸린다.
    store = PostgresTranslationCacheStore(db)
    cache = store.cache_for(translation_namespace(lang="ko"))
    long_source = "Sukuna speaks at length. " * 300

    cache.put(long_source, "긴 번역")

    assert PostgresTranslationCacheStore(db).cache_for(
        translation_namespace(lang="ko")
    ).get(long_source) == "긴 번역"


# ── materialize(materialized_view 영속) ──────────────────────────────
def test_materialized_view_round_trips_every_column(db) -> None:
    # 모델 필드 ↔ 0016·0032·0039·0041 컬럼 전량 매핑 — 하나라도 빠지면 그 값이 조용히 기본값으로 남는다.
    store = PostgresViewStore(db)
    view = _materialized_view(
        mask_token_count=3,
        masked_surfaces=("카이도", "Historia"),
        card_targets=(
            CardTarget(
                view_path="clue.0",
                fold_key="21:clue-board:map",
                fact_path="clue.0",
                episode_ordinal=2,
                editable_fields=("title", "description"),
            ),
        ),
        prefix_grounded_entities=("21:c:luffy", "21:t:gomu"),
        prefix_grounded_surfaces=("Gomu Gomu", "Luffy"),
        signal_forward_bleed=True,
        signal_harness=True,
        signal_enriched_auto=True,
        signal_name_auto=True,
        signal_masking_fallback=True,
        signal_isolation=True,
        gate1_passed=True,
        gate2_passed=True,
        isolation_marker="quarantine",
        generated_trace_id="run-abc",
        approved_at=NOW,
        published_at=LATER,
        is_succession=True,
        released_by="김검수",
        released_at=NOW,
        quarantine_confirmed_by="박검수",
        quarantine_confirmed_at=LATER,
        build_recipe={
            "translation": ["gemini-3.5-flash|p1"],
            "compaction": "",
            "rubric": "gpt-5.6-terra|r1",
            "k_view": 2,
            "generations": {"translation": 1, "rubric": 1},
        },
        judge_input_digest="jid-1",
        repair_memo={"translations": {"A": {"text": "가", "origin": "gemini-3.5-flash|p1"}}},
    )
    store.write_view(view)

    assert PostgresViewStore(db).get_view(view.key) == view


def test_materialized_view_rewrite_replaces_materialize_owned_columns(db) -> None:
    # 재물질화 = 물질화 소유 컬럼 교체(인메모리와 같은 의미론) — 옛 신호·격리 마커가 활성 판에
    # 남지 않는다. 후보 모수는 뷰 단위라 판이 늘어도 키는 하나다.
    store = PostgresViewStore(db)
    store.write_view(_materialized_view(signal_isolation=True, isolation_marker="schema_reject"))
    store.write_view(_materialized_view(input_hash="h2"))

    stored = store.get_view(_view_key())
    assert stored.input_hash == "h2"
    assert stored.isolation_marker is None
    assert stored.signal_isolation is False
    assert len(store.markers()) == 1


def test_materialized_view_rewrite_appends_a_version_and_advances_the_pointer(db) -> None:
    # 산출을 덮으면 재생성 결과를 되돌릴 판이 남지 않는다 — 어드민 재생성 명령이 게시본을
    # 소실시키던 형태다. 쓰기는 쌓고, 포인터가 전진하며, 읽기는 여전히 활성 판을 답한다.
    store = PostgresViewStore(db)
    store.write_view(_materialized_view())
    store.write_view(_materialized_view(input_hash="h2"))

    rows = db.fetchall(
        "SELECT version, input_hash FROM materialized_view"
        " WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s"
        " ORDER BY version",
        (_view_key().anime_id, _view_key().boundary_n, _view_key().lang, _view_key().block_type),
    )
    assert [(r["version"], r["input_hash"]) for r in rows] == [(1, "h1"), (2, "h2")]
    assert store.active_version(_view_key()) == 2
    assert store.stored_input_hash(_view_key()) == "h2"


def _view_versions(db) -> list[tuple[int, bool]]:
    key = _view_key()
    rows = db.fetchall(
        "SELECT version, admin_edited FROM materialized_view"
        " WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s ORDER BY version",
        (key.anime_id, key.boundary_n, key.lang, key.block_type),
    )
    return [(r["version"], r["admin_edited"]) for r in rows]


def test_materialized_view_same_output_refreshes_the_active_version_in_place(db) -> None:
    # 산출(본문·신호·게이트·가림·카드)이 같으면 새 판 없이 제조 축만 갱신 — 승인 상태가 움직이지 않는다.
    store = PostgresViewStore(db)
    first = _materialized_view(card_targets=(), masked_surfaces=("카이도",), mask_token_count=1)
    assert store.write_view(first) is True
    db.execute(
        "UPDATE materialized_view SET status = 'approved', approved_at = now() WHERE anime_id = %s",
        (ANIME,),
    )
    again = dc_replace(
        first,
        input_hash="h1-next",
        build_recipe={"rubric": "claude-sonnet-5|r1"},
        judge_input_digest="jid-2",
        generated_trace_id=None,
    )

    assert store.write_view(again) is False
    assert _view_versions(db) == [(1, False)]
    stored = store.get_view(_view_key())
    assert stored.status == "approved"
    assert stored.input_hash == "h1-next"
    assert stored.build_recipe == {"rubric": "claude-sonnet-5|r1"}
    assert stored.judge_input_digest == "jid-2"


def test_materialized_view_new_signal_on_the_same_body_lands_as_a_new_version(db) -> None:
    store = PostgresViewStore(db)
    store.write_view(_materialized_view())

    assert store.write_view(_materialized_view(signal_forward_bleed=True)) is True
    assert _view_versions(db) == [(1, False), (2, False)]


def test_materialized_view_admin_edit_survives_a_rebuild_with_its_base_output(db) -> None:
    # 교정본 위 재조립이 교정 직전 기계 산출과 같으면 교정본이 활성으로 남는다(원천 그대로).
    store = PostgresViewStore(db)
    machine = _materialized_view()
    store.write_view(machine)
    edited = dc_replace(machine, payload={"view": {"rev": "사람"}}, admin_edited=True)
    store.write_view(edited)

    assert store.write_view(dc_replace(machine, judge_input_digest="jid-9")) is False
    assert _view_versions(db) == [(1, False), (2, True)]
    assert store.get_view(_view_key()).payload == {"view": {"rev": "사람"}}
    assert store.get_view(_view_key()).judge_input_digest == "jid-9"


def _published_edit(db, store: PostgresViewStore, **machine_kw) -> MaterializedView:
    """산출 판 1 위에 사람 교정본 판 2가 게시 중인 뷰 — 반환 = 산출 판."""
    machine = _materialized_view(**machine_kw)
    store.write_view(machine)
    store.write_view(dc_replace(machine, payload={"view": {"rev": "사람"}}, admin_edited=True))
    db.execute(
        "UPDATE materialized_view SET status = 'published', approved_at = now(), published_at = now()"
        " WHERE anime_id = %s AND version = 2",
        (ANIME,),
    )
    return machine


def _version_rows(db) -> list[dict]:
    key = _view_key()
    return db.fetchall(
        "SELECT version, status, admin_edited, is_succession, input_hash, published_at IS NOT NULL AS pub"
        " FROM materialized_view"
        " WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s ORDER BY version",
        (key.anime_id, key.boundary_n, key.lang, key.block_type),
    )


def test_materialized_view_admin_edit_stacks_a_new_version_and_keeps_the_pointer(db) -> None:
    # 원천이 바뀌어 산출이 교정 바탕과 달라도 교정본이 활성으로 남고 새 산출은 비활성 판으로만 쌓인다.
    store = PostgresViewStore(db)
    _published_edit(db, store)

    assert store.write_view(_materialized_view(input_hash="h2")) is STACKED
    assert _view_versions(db) == [(1, False), (2, True), (3, False)]
    assert store.active_version(_view_key()) == 2
    active = store.get_view(_view_key())
    assert (active.admin_edited, active.status) == (True, "published")
    assert active.payload == {"view": {"rev": "사람"}}
    stacked = _version_rows(db)[2]
    assert stacked["status"] == "draft"  # 게이트 미통과 산출 — 승인 계열은 없다
    assert stacked["is_succession"] is False
    assert stacked["pub"] is True  # 뷰 축 게시 이력은 종전 새 판처럼 승계한다
    assert store.stored_input_hash(_view_key()) == "h2"  # 다음 잡이 같은 입력을 다시 조립하지 않게


def test_materialized_view_stacked_output_lands_validated_and_is_not_stacked_twice(db) -> None:
    # 깨끗한 산출은 승인 대기로 착지하고, 같은 산출은 잡이 몇 번 돌아도 한 판만 쌓인다.
    store = PostgresViewStore(db)
    _published_edit(db, store, gate1_passed=True, gate2_passed=True)
    incoming = _materialized_view(input_hash="h2", gate1_passed=True, gate2_passed=True)

    for _ in range(3):
        assert store.write_view(incoming) is STACKED

    assert [r["status"] for r in _version_rows(db)] == ["draft", "published", "validated"]
    assert store.active_version(_view_key()) == 2


def test_materialized_view_stacked_isolated_output_leaves_the_edit_stale(db) -> None:
    # 격리 산출이면 교정본의 입력 해시를 맞추지 않는다 — 실패한 재조립은 다음 잡이 다시 시도한다.
    store = PostgresViewStore(db)
    _published_edit(db, store)

    failed = _materialized_view(input_hash="h2", isolation_marker="translation_fail")
    assert store.write_view(failed) is STACKED
    assert store.stored_input_hash(_view_key()) == "h1"


def test_materialized_view_explicit_regen_replaces_an_admin_edit_with_a_new_output(db) -> None:
    store = PostgresViewStore(db)
    _published_edit(db, store)
    store.request_regen(RegenRequest(key=_view_key(), explicit=True))

    assert store.write_view(_materialized_view(input_hash="h2")) is True
    assert store.active_version(_view_key()) == 3
    assert store.get_view(_view_key()).admin_edited is False


def test_materialized_view_stacked_version_records_its_own_transition_row(db) -> None:
    # 쌓인 판의 신설도 전이 이력에 남는다(그 판 번호로) — 교정본의 상태 전이는 없다.
    store = PostgresViewStore(db)
    _published_edit(db, store, gate1_passed=True, gate2_passed=True)
    before = db.fetchone("SELECT count(*) AS n FROM view_status_transition WHERE version = 2")["n"]

    store.write_view(_materialized_view(input_hash="h2", gate1_passed=True, gate2_passed=True))

    rows = db.fetchall(
        "SELECT version, from_status, to_status, cause FROM view_status_transition"
        " WHERE anime_id = %s AND version = 3",
        (ANIME,),
    )
    assert [(r["from_status"], r["to_status"], r["cause"]) for r in rows] == [
        (None, "validated", "rematerialize")
    ]
    assert db.fetchone("SELECT count(*) AS n FROM view_status_transition WHERE version = 2")["n"] == before


def test_materialized_view_explicit_regen_replaces_an_admin_edit_with_its_base_output(db) -> None:
    # 어드민이 직접 다시 만들라고 한 뷰는 산출이 교정 바탕과 같아도 교정을 대체한다(명령이 헛돌지 않게).
    store = PostgresViewStore(db)
    machine = _materialized_view()
    store.write_view(machine)
    store.write_view(dc_replace(machine, payload={"view": {"rev": "사람"}}, admin_edited=True))
    store.request_regen(RegenRequest(key=_view_key(), explicit=True))

    assert store.write_view(machine) is True
    assert _view_versions(db) == [(1, False), (2, True), (3, False)]


def test_materialized_view_same_output_without_a_run_trace_keeps_the_stamp(db) -> None:
    # 런 채널 밖 쓰기(trace 없음)는 기존 스탬프를 NULL로 지우지 않는다.
    store = PostgresViewStore(db)
    first = _materialized_view(generated_trace_id="run-a")
    store.write_view(first)

    assert store.write_view(dc_replace(first, generated_trace_id=None, judge_input_digest="j2")) is False
    assert store.get_view(_view_key()).generated_trace_id == "run-a"


def test_materialized_view_forced_write_keeps_an_admin_edit_with_its_base_output(db) -> None:
    # 강제 새 판은 ①만 건너뛴다 — 교정 바탕과 같은 기계 산출은 여전히 교정본을 남긴다.
    store = PostgresViewStore(db)
    machine = _materialized_view()
    store.write_view(machine)
    store.write_view(dc_replace(machine, payload={"view": {"rev": "사람"}}, admin_edited=True))

    assert store.write_view(machine, force_new=True) is False
    assert _view_versions(db) == [(1, False), (2, True)]


def test_materialized_view_forced_write_with_the_same_output_lands_as_a_new_version(db) -> None:
    store = PostgresViewStore(db)
    store.write_view(_materialized_view())

    assert store.write_view(_materialized_view(), force_new=True) is True
    assert _view_versions(db) == [(1, False), (2, False)]


def test_materialized_view_explicit_regen_over_a_hidden_view_lands_as_a_new_version(db) -> None:
    # 내린 뷰(억제 해제 뒤)에 어드민이 직접 건 재생성은 같은 산출이어도 새 판 — hidden에서 나갈 유일한 길.
    store = PostgresViewStore(db)
    view = _materialized_view()
    store.write_view(view)
    db.execute("UPDATE materialized_view SET status = 'hidden' WHERE anime_id = %s", (ANIME,))
    store.request_regen(RegenRequest(key=_view_key(), explicit=True))

    assert store.write_view(view) is True
    assert _view_versions(db) == [(1, False), (2, False)]


def test_materialized_view_hidden_view_without_a_command_stays_put_on_the_same_output(db) -> None:
    store = PostgresViewStore(db)
    view = _materialized_view()
    store.write_view(view)
    db.execute("UPDATE materialized_view SET status = 'hidden' WHERE anime_id = %s", (ANIME,))

    assert store.write_view(dc_replace(view, judge_input_digest="j2")) is False
    assert _view_versions(db) == [(1, False)]


def test_materialized_view_released_edit_meets_a_new_quarantine_as_a_stacked_draft(db) -> None:
    # 해제된 교정본에 다른 입력의 검역이 오면 새 검역이다 — 본문이 교정 바탕과 같아도 ②로 흡수하지 않고,
    # 교정본 위에 draft 판으로 쌓는다(대표 자리는 교정본).
    store = PostgresViewStore(db)
    machine = _materialized_view(signal_forward_bleed=True)
    store.write_view(machine)
    store.write_view(dc_replace(machine, payload={"view": {"rev": "사람"}}, admin_edited=True))
    _release_quarantine(db)

    assert store.write_view(dc_replace(machine, input_hash="h2")) is STACKED
    assert _view_versions(db) == [(1, False), (2, True), (3, False)]
    assert store.active_version(_view_key()) == 2
    assert _version_rows(db)[2]["status"] == "draft"


def _release_quarantine(db) -> None:
    """어드민 검역 해제와 같은 흔적 — 신호를 내리고 해제 행위자를 남긴다(`promote_views`)."""
    db.execute(
        "UPDATE materialized_view SET status = 'validated', signal_forward_bleed = false,"
        " released_by = '김검수', released_at = now() WHERE anime_id = %s",
        (ANIME,),
    )


def test_materialized_view_released_quarantine_survives_a_rebuild_with_the_same_input(db) -> None:
    # 해제한 검역은 같은 입력(같은 검역 delta)으로 신호가 다시 켜져도 새 판·draft로 다시 묶이지 않는다.
    store = PostgresViewStore(db)
    store.write_view(_materialized_view(signal_forward_bleed=True))
    _release_quarantine(db)

    assert store.write_view(_materialized_view(signal_forward_bleed=True, judge_input_digest="j2")) is False
    assert _view_versions(db) == [(1, False)]
    stored = store.get_view(_view_key())
    assert stored.status == "validated"
    assert stored.signal_forward_bleed is False
    assert stored.judge_input_digest == "j2"


def test_materialized_view_new_quarantine_after_release_lands_as_a_new_version(db) -> None:
    # 입력이 달라지면(새 검역 delta가 끼면) 사람이 본 검역이 아니다 — 종전대로 새 판·draft.
    store = PostgresViewStore(db)
    first = _materialized_view(signal_forward_bleed=True)
    store.write_view(first)
    _release_quarantine(db)

    assert store.write_view(dc_replace(first, input_hash="h2")) is True
    assert _view_versions(db) == [(1, False), (2, False)]
    assert store.get_view(_view_key()).status == "draft"


def test_materialized_view_masked_surfaces_alone_refresh_in_place(db) -> None:
    # 본문·토큰 수가 같고 가림 표면만 다르면 게시본이 같다 — 새 판 없이 표면만 갱신(다음 가림 풀림 판정용).
    store = PostgresViewStore(db)
    first = _materialized_view(masked_surfaces=("카이도",), mask_token_count=1, generated_trace_id="run-a")
    store.write_view(first)

    again = dc_replace(first, masked_surfaces=("백수",), generated_trace_id="run-b")
    assert store.write_view(again) is False
    assert _view_versions(db) == [(1, False)]
    stored = store.get_view(_view_key())
    assert stored.masked_surfaces == ("백수",)
    assert stored.generated_trace_id == "run-b"  # 스탬프는 마지막 쓰기 런


def test_materialized_view_kept_edit_without_tokens_keeps_its_empty_masked_surfaces(db) -> None:
    # 토큰을 다 지운 교정본에는 기계의 가림 이유를 얹지 않는다(가린 것 0건·이유 N건 자기모순 방지).
    store = PostgresViewStore(db)
    machine = _materialized_view(masked_surfaces=("카이도",), mask_token_count=1)
    store.write_view(machine)
    store.write_view(
        dc_replace(
            machine,
            payload={"view": {"rev": "사람"}},
            admin_edited=True,
            mask_token_count=0,
            masked_surfaces=(),
        )
    )

    assert store.write_view(dc_replace(machine, masked_surfaces=("백수",))) is False
    assert _view_versions(db) == [(1, False), (2, True)]
    assert store.get_view(_view_key()).masked_surfaces == ()


def _card_source_row(*, view_path: str = "worldMemo.0", episode_ordinal: int = 4) -> dict:
    return {
        "view_path": view_path,
        "fold_key": "21:world-memo:devil-fruit",
        "fact_path": "worldMemo.0",
        "episode_ordinal": episode_ordinal,
        "sources": [
            {
                "fold_key": "21:world-memo:devil-fruit",
                "episode_ordinal": 1,
                "fact_path": "worldMemo.0",
                "fields": {"description": "A fruit that grants a power."},
            },
            {
                "fold_key": "21:world-memo:devil-fruit",
                "episode_ordinal": 4,
                "fact_path": "worldMemo.0",
                "fields": {"description": "Its users cannot swim."},
            },
        ],
    }


def _sourced_view(key: ViewKey, *, input_hash: str = "h1") -> MaterializedView:
    return _materialized_view(
        key=key,
        input_hash=input_hash,
        card_targets=(
            CardTarget(
                view_path="worldMemo.0",
                fold_key="21:world-memo:devil-fruit",
                fact_path="worldMemo.0",
                episode_ordinal=4,
                editable_fields=("title", "description"),
            ),
        ),
    )


def _surface_sources(db, *, boundary: int, lang: str) -> list:
    rows = db.fetchall(
        "SELECT sources FROM contract.v_review_card_target"
        " WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = 'world-memo'",
        (ANIME, boundary, lang),
    )
    return [r["sources"] for r in rows]


def test_card_sources_reach_the_review_surface_only_for_the_version_they_were_written_for(db) -> None:
    # 0195 — 행은 쓰는 순간의 활성 판에 묶인다. 판이 바뀌면(재조립·되돌리기) 다음 잡이 다시 실을
    # 때까지 그 카드의 출처는 NULL이다 — 좌표가 같아도 다른 판의 카드는 내용이 다를 수 있다.
    store = PostgresViewStore(db)
    key = _view_key(boundary=5, block="world-memo")
    store.write_view(_sourced_view(key))
    store.put_card_sources(key, [_card_source_row()])

    (sources,) = _surface_sources(db, boundary=5, lang="en")
    assert [s["episode_ordinal"] for s in sources] == [1, 4]
    assert store.card_sources(key)[0]["view_version"] == 1

    store.write_view(_sourced_view(key, input_hash="h2"))

    assert _surface_sources(db, boundary=5, lang="en") == [None]


def test_card_sources_copy_to_the_translation_pinned_to_its_own_version(db) -> None:
    # 번역 판은 원어 판의 카드 대응을 물려받는다 — 원어 활성 판에 묶인 행을 번역 활성 판에 묶어 옮긴다.
    store = PostgresViewStore(db)
    en, ko = _view_key(boundary=5, block="world-memo"), _view_key(boundary=5, lang="ko", block="world-memo")
    store.write_view(_sourced_view(en))
    store.write_view(_sourced_view(ko))
    store.write_view(_sourced_view(ko, input_hash="h-ko-2"))
    store.put_card_sources(en, [_card_source_row()])

    store.copy_card_sources(en, ko)

    (sources,) = _surface_sources(db, boundary=5, lang="ko")
    assert [s["episode_ordinal"] for s in sources] == [1, 4]
    assert store.card_sources(ko)[0]["view_version"] == 2


def test_card_sources_copy_keeps_the_translation_rows_when_the_source_rows_are_stale(db) -> None:
    # 원어가 다시 만들어졌는데 그 판의 출처를 아직 못 실었으면 옮길 것이 없다 — 번역 행은 자기 판에
    # 맞는 채로 남는다(지우면 아직 옛 원어와 같은 번역 판의 출처가 사라진다).
    store = PostgresViewStore(db)
    en, ko = _view_key(boundary=6, block="world-memo"), _view_key(boundary=6, lang="ko", block="world-memo")
    store.write_view(_sourced_view(en))
    store.write_view(_sourced_view(ko))
    store.put_card_sources(en, [_card_source_row()])
    store.copy_card_sources(en, ko)
    store.write_view(_sourced_view(en, input_hash="h2"))

    store.copy_card_sources(en, ko)

    (sources,) = _surface_sources(db, boundary=6, lang="ko")
    assert [s["episode_ordinal"] for s in sources] == [1, 4]


def test_card_sources_attach_only_when_every_card_coordinate_matches(db) -> None:
    # 뷰가 다시 만들어져 카드 자리가 바뀌었는데 곁표가 옛 카드를 들고 있으면 엉뚱한 카드에 출처가
    # 붙는다 — 좌표 하나라도 다르면 NULL이고, 어드민은 그 카드의 원천 교정을 닫는다.
    store = PostgresViewStore(db)
    key = _view_key(boundary=7, block="world-memo")
    store.write_view(_sourced_view(key))

    store.put_card_sources(key, [_card_source_row(episode_ordinal=3)])

    assert _surface_sources(db, boundary=7, lang="en") == [None]


def test_card_sources_rewrite_replaces_the_card_set_and_drops_vanished_cards(db) -> None:
    # 곁표는 그 뷰의 카드 집합으로 **맞춰진다** — 사라진 카드 자리의 출처가 남지 않는다. 활성 판이
    # 없는 뷰에는 쓰지 않는다(묶을 판이 없다).
    store = PostgresViewStore(db)
    key = _view_key(boundary=8, block="world-memo")
    store.put_card_sources(key, [_card_source_row()])
    assert store.card_sources(key) == []

    store.write_view(_sourced_view(key))
    store.put_card_sources(
        key, [_card_source_row(), _card_source_row(view_path="worldMemo.1", episode_ordinal=2)]
    )
    store.put_card_sources(key, [_card_source_row(view_path="worldMemo.1", episode_ordinal=2)])

    assert [r["view_path"] for r in store.card_sources(key)] == ["worldMemo.1"]
    store.put_card_sources(key, [])
    assert store.card_sources(key) == []


def test_materialized_view_active_version_is_none_before_the_first_write(db) -> None:
    store = PostgresViewStore(db)

    assert store.active_version(_view_key(boundary=99)) is None


def test_materialized_view_writes_land_in_the_status_transition_history(db) -> None:
    # 물질화 쓰기는 계약 함수를 거치지 않는다 — 이력을 지점 계측에 맡겼다면 이 경로가 통째로
    # 빠졌을 자리다(표에 붙은 포착 트리거라 어느 경로로 들어와도 남는다). 첫 산출과 재물질화는
    # 다른 사건이고, 행위자는 사람이 아니라 파이프라인이다.
    store = PostgresViewStore(db)
    store.write_view(_materialized_view())
    store.write_view(_materialized_view(input_hash="h2"))

    rows = db.fetchall(
        "SELECT version, from_status, to_status, actor, cause FROM contract.v_view_transition"
        " WHERE anime_id = %s AND boundary_n = %s ORDER BY transition_id",
        (_view_key().anime_id, _view_key().boundary_n),
    )
    assert [(r["version"], r["from_status"], r["to_status"], r["actor"], r["cause"]) for r in rows] == [
        (1, None, "draft", "pipeline", "materialize"),
        (2, None, "draft", "pipeline", "rematerialize"),
    ]


def test_materialized_view_rewrite_preserves_publish_history_and_demotes_to_draft(db) -> None:
    # — 재물질화가 승인·게시·검역 확인 이력을 지우면 어드민 감사 기록이 소실된다. 이력은
    # 보존하고 상태만 draft로 강등한다(내용이 바뀐 뷰 = 재검토 대상 — 자동 승계는 게시 슬라이스).
    store = PostgresViewStore(db)
    store.write_view(
        dc_replace(
            _materialized_view(
                approved_at=NOW,
                published_at=LATER,
                is_succession=True,
                released_by="김검수",
                released_at=NOW,
                quarantine_confirmed_by="박검수",
                quarantine_confirmed_at=LATER,
            ),
            status="published",
        )
    )
    store.write_view(_materialized_view(input_hash="h2"))  # 재물질화 산출 — 게시 컬럼은 기본값

    stored = store.get_view(_view_key())
    assert stored.input_hash == "h2"
    assert stored.status == "draft"
    assert stored.approved_at == NOW
    assert stored.published_at == LATER
    assert stored.is_succession is True
    assert stored.released_by == "김검수"
    assert stored.released_at == NOW
    assert stored.quarantine_confirmed_by == "박검수"
    assert stored.quarantine_confirmed_at == LATER


def test_materialized_view_absent_key_reads_as_none(db) -> None:
    store = PostgresViewStore(db)
    assert store.get_view(_view_key(boundary=99)) is None
    assert store.stored_input_hash(_view_key(boundary=99)) is None


def test_materialized_view_markers_list_every_stored_key(db) -> None:
    store = PostgresViewStore(db)
    keys = [_view_key(), _view_key(lang="ko"), _view_key(boundary=2, block="character-graph")]
    for key in keys:
        store.write_view(_materialized_view(key=key))

    assert store.markers() == sorted(
        (k.anime_id, k.boundary_n, k.lang, k.block_type) for k in keys
    )


def test_regen_reservation_hides_the_stored_hash_so_the_view_is_remade(db) -> None:
    # 어드민 재생성 명령(block_regen·retranslate)은 입력이 그대로라 해시가 같다 — 판별 ②와 러너
    # 2단 검증이 함께 읽는 값을 그 뷰에 한해 가리는 것이 예약이다(인메모리 슬롯과 같은 의미론).
    store = PostgresViewStore(db)
    store.write_view(_materialized_view())

    assert store.request_regen(RegenRequest(key=_view_key())) is True
    assert store.stored_input_hash(_view_key()) is None
    assert store.get_view(_view_key()) is not None  # 행은 그대로다 — 게시본을 지우지 않는다


def test_regen_reservation_is_released_when_the_view_is_written_again(db) -> None:
    # 예약 수명 = 재생성 1회. 풀리지 않으면 그 뷰가 매 잡 재생성돼 LLM 비용이 영구히 샌다.
    store = PostgresViewStore(db)
    store.write_view(_materialized_view())
    store.request_regen(RegenRequest(key=_view_key()))

    store.write_view(_materialized_view(input_hash="h2"))

    assert store.stored_input_hash(_view_key()) == "h2"


def test_regen_reservation_is_refused_for_a_view_that_was_never_stored(db) -> None:
    # 산출된 적 없는 뷰는 재생성 대상이 아니다 — 조용히 예약하면 영영 풀리지 않는 예약이 남는다.
    store = PostgresViewStore(db)

    assert store.request_regen(RegenRequest(key=_view_key(boundary=99))) is False


def test_translation_eviction_removes_the_row_so_a_new_process_retranslates(db) -> None:
    # 재번역 명령의 무효화는 「이 번역이 틀렸다」는 사람 판정이라 잡을 넘어야 한다 — 메모리에서만
    # 지우면 다음 프로세스가 DB에서 옛 번역을 되읽어 어드민 지적이 사라진다.
    namespace = translation_namespace(lang="ko")
    cache = PostgresTranslationCacheStore(db).cache_for(namespace)
    cache.put("Sukuna speaks.", "스쿠나가 말한다.")
    cache.put("Yuji reacts.", "유지가 반응한다.")

    assert cache.evict(["Sukuna speaks."]) == 1

    reloaded = PostgresTranslationCacheStore(db).cache_for(namespace)
    assert reloaded.get("Sukuna speaks.") is None
    assert reloaded.get("Yuji reacts.") == "유지가 반응한다."  # 반경 = 지목한 문자열뿐


def test_materialized_view_write_stamps_the_current_run_trace(db) -> None:
    # — 쓰기 지점이 런 채널을 읽어 찍는다(어드민 뷰 행 → 관측 트레이스 딥링크).
    store = PostgresViewStore(db)
    set_current_run_trace("run-live-1")
    try:
        store.write_view(_materialized_view())
    finally:
        set_current_run_trace(None)

    assert store.get_view(_view_key()).generated_trace_id == "run-live-1"


def test_delta_version_insert_stamps_the_current_run_trace(db) -> None:
    # — delta는 append-only라 이 값이 곧 생성 런이다(버전마다 자기 런).
    store = PostgresDeltaStore(db)
    set_current_run_trace("run-live-2")
    try:
        store.append_version(
            anime_id=ANIME, episode_ordinal=1, block=Block.EPISODE_SUMMARY, lane=Lane.CANON,
            filler_arc_id=None, facts=[_fact()],
        )
    finally:
        set_current_run_trace(None)

    assert store.active_version(ANIME, 1, Block.EPISODE_SUMMARY).generated_trace_id == "run-live-2"


def _term_row(display_ko: str | None = "위대한 항로", **kw) -> proc_models.GlossaryEntry:
    """엔티티 비의존 용어 행(예약 네임스페이스 `{작품ID}:term:{정규화 표면}`)."""
    return proc_models.GlossaryEntry(
        entity_id=kw.get("entity_id", f"{ANIME}:term:grandline"),
        anime_id=ANIME,
        surface_en="Grand Line",
        is_person=kw.get("is_person", False),
        provenance=proc_models.Provenance.EXACT_MATCH,
        match_stage=proc_models.MatchStage.MANUAL_DICT,
        exposure_count=4,
        display_ko=display_ko,
    )


def test_process_entity_independent_term_row_round_trips_and_reaches_the_glossary_surface(db) -> None:
    """용어 행이 실 스키마에 그대로 앉고 계약 뷰가 별도 개정 없이 집어 간다(뷰 엔티티 조인 부재).

    인메모리 기판에서는 키가 그냥 문자열이라 PK·CHECK가 실제로 이 키를 받는지가 갈리는 지점이다.
    두 용어 행이 다 표면에 뜨고, 사람이 볼 행인지는 검수 표시가 가른다.
    """
    tables = PostgresProcessTables(db)
    tables.write_glossary_entry(_term_row())
    tables.write_glossary_entry(
        dc_replace(_term_row(display_ko=None), provenance=proc_models.Provenance.LLM_GENERATED,
                   entity_id=f"{ANIME}:term:redline")
    )

    rows = {e.entity_id: e for e in tables.glossary_entries(ANIME)}
    assert rows[f"{ANIME}:term:grandline"].display_ko == "위대한 항로"
    assert rows[f"{ANIME}:term:grandline"].is_person is False
    surfaced = {
        r["entity_id"]: r["needs_review"]
        for r in db.fetchall(
            "SELECT entity_id, needs_review FROM contract.v_glossary WHERE anime_id = %s", (ANIME,)
        )
    }
    assert surfaced == {f"{ANIME}:term:grandline": False, f"{ANIME}:term:redline": True}


def test_process_term_row_marked_as_person_is_rejected_by_the_schema(db) -> None:
    """용어 행은 절대 인물 행이 아니다 — 마스킹·이름 정책 축에 새면 게이팅 회귀 반경이 열린다(0048 CHECK)."""
    import psycopg

    tables = PostgresProcessTables(db)
    with pytest.raises(psycopg.errors.CheckViolation):
        tables.write_glossary_entry(_term_row(is_person=True))


def test_process_term_row_with_an_empty_surface_key_is_rejected_by_the_schema(db) -> None:
    # 정규화 결과가 빈 키(구두점뿐인 표면)는 어떤 표면과도 대조되지 않는 유령 행이다(0044와 같은 규칙).
    import psycopg

    tables = PostgresProcessTables(db)
    with pytest.raises(psycopg.errors.CheckViolation):
        tables.write_glossary_entry(_term_row(entity_id=f"{ANIME}:term:"))


def test_axis_exclusions_are_replaced_per_anime_not_appended(db) -> None:
    """제외 목록은 작품 단위 집합 교체다 — 덧붙이면 「한 번이라도 제외됐던 것」이 남는다.

    실측: 번호 축 판별 전 진격의 거인은 110페이지 중 74건이 제외였고 판별 뒤에는 16건이다.
    덧붙이기면 나머지 58건이 축에도 있고 제외 목록에도 있는 자기모순 상태가 된다.
    """
    store = PostgresCollectStore(db)
    store.put_axis_exclusions(
        7, (ExcludedPage(title="Beast Titan", reason="no_number", raw_number=None),
            ExcludedPage(title="OVA", reason="no_number", raw_number=None))
    )
    assert {p.title for p in store.get_axis_exclusions(7)} == {"Beast Titan", "OVA"}

    # 번호 축이 잡혀 「Beast Titan」이 축에 편입되면 제외 목록에서 사라져야 한다.
    store.put_axis_exclusions(7, (ExcludedPage(title="OVA", reason="no_number", raw_number=None),))
    assert {p.title for p in store.get_axis_exclusions(7)} == {"OVA"}

    # 빈 집합도 교체다 — 마지막 남은 제외가 영영 안 지워지면 안 된다.
    store.put_axis_exclusions(7, ())
    assert store.get_axis_exclusions(7) == []


def test_replacing_one_anime_exclusions_leaves_another_anime_alone(db) -> None:
    store = PostgresCollectStore(db)
    store.put_axis_exclusions(8, (ExcludedPage(title="Keep Me", reason="no_number", raw_number=None),))
    store.put_axis_exclusions(9, (ExcludedPage(title="Other", reason="no_number", raw_number=None),))
    store.put_axis_exclusions(9, ())
    assert {p.title for p in store.get_axis_exclusions(8)} == {"Keep Me"}
    assert store.get_axis_exclusions(9) == []


def test_cast_gate_outcome_round_trips_the_observation_row(db) -> None:
    """출연 게이트 관측(작품 축 1행 upsert) — 전이 관측·히스테리시스의 직전 상태 원천."""
    from pipeline.cast import CastGateOutcome
    from pipeline.materialize.store_pg import PostgresViewStore

    store = PostgresViewStore(db=db)
    assert store.cast_gate_outcome(ANIME) is None  # 지어내지 않는다.
    store.put_cast_gate_outcome(
        CastGateOutcome(
            anime_id=ANIME, active=True, match_ratio=0.75, confident_total=4, matched=3,
            dropped=("42:character:ghost",),
            unmatched=("42:character:stranger",),
        )
    )
    row = store.cast_gate_outcome(ANIME)
    assert (row.active, row.confident_total, row.matched) == (True, 4, 3)
    assert row.match_ratio == pytest.approx(0.75)
    assert row.dropped == ("42:character:ghost",)
    assert row.unmatched == ("42:character:stranger",)  # 0167 — 무매칭은 드롭과 다른 목록
    # upsert — 직전 상태를 덮는다(전이 판정은 쓰기 전 조회가 담당).
    store.put_cast_gate_outcome(
        CastGateOutcome(anime_id=ANIME, active=False, match_ratio=0.25, confident_total=4, matched=1)
    )
    assert store.cast_gate_outcome(ANIME).active is False


def test_cast_gate_outcome_keeps_the_registry_applied_digest(db) -> None:
    """병합·이름 분류의 뷰 반영 표식(0175) — 다음 잡이 지금 지문과 다르면 원어 뷰 전량을 해시 비교한다."""
    from pipeline.cast import CastGateOutcome
    from pipeline.materialize.store_pg import PostgresViewStore

    store = PostgresViewStore(db=db)
    store.put_cast_gate_outcome(
        CastGateOutcome(
            anime_id=ANIME, active=True, match_ratio=0.9, confident_total=10, matched=9,
            registry_digest="abc",
        )
    )
    assert store.cast_gate_outcome(ANIME).registry_digest == "abc"


def test_process_glossary_and_policy_round_trip_the_name_identity_columns(db) -> None:
    """로스터 연결 표기·은퇴 표기(0172)·가림 여부·근거(0174)가 저장·읽기에서 그대로다."""
    tables = PostgresProcessTables(db)
    tables.write_glossary_entry(
        dc_replace(
            _glossary("리바이"),
            roster_display_ko="리바이 아커만",
            retired_display_ko=("리바이 아커만",),
        )
    )
    tables.write_name_policy(
        proc_models.NamePolicyRow(
            anime_id=ANIME, name_key=f"{ANIME}:character:scouts", surface="Scout Regiment",
            reveal_start=1, source=proc_models.NameSource.REGISTRY, masks_surfaces=False,
            reveal_basis="registry",
        )
    )

    entry = tables.glossary_entries(ANIME)[0]
    assert (entry.roster_display_ko, entry.retired_display_ko) == ("리바이 아커만", ("리바이 아커만",))
    row = tables.name_policy_row(ANIME, f"{ANIME}:character:scouts")
    assert (row.masks_surfaces, row.reveal_basis) == (False, "registry")
    assert tables.delete_name_policy(ANIME, f"{ANIME}:character:scouts") is True
    assert tables.name_policy_row(ANIME, f"{ANIME}:character:scouts") is None


def test_the_glossary_surface_counts_first_appearance_over_the_merged_group(db) -> None:
    """병합 뒤 새 사실은 대표 id로, 옛 사실은 원천 id로 남는다 — 무리의 행마다 같은 첫 등장을 본다."""
    registry = PostgresRegistryStore(db)
    registry.upsert_entity(_entity("colt"))
    registry.upsert_entity(_entity("colt-grice"))
    assert registry.set_redirect(
        f"{ANIME}:character:colt-grice", f"{ANIME}:character:colt", origin="reconcile_cast"
    )
    deltas = PostgresDeltaStore(db)
    deltas.append_version(
        anime_id=ANIME, episode_ordinal=4, block=Block.CHARACTER_GRAPH, lane=Lane.CANON,
        filler_arc_id=None,
        facts=[
            DeltaFact(
                block=Block.CHARACTER_GRAPH, kind=DeltaKind.NEW,
                fold_key=f"{ANIME}:character:colt-grice", payload={"characters": []},
                citations=(LineCitation(1),),
            )
        ],
    )
    tables = PostgresProcessTables(db)
    tables.write_glossary_entry(
        dc_replace(_glossary("콜트"), entity_id=f"{ANIME}:character:colt", surface_en="Colt")
    )

    row = db.fetchone(
        "SELECT first_appearance_ordinal FROM contract.v_glossary"
        " WHERE anime_id = %s AND entity_id = %s",
        (ANIME, f"{ANIME}:character:colt"),
    )
    assert row["first_appearance_ordinal"] == 4


def test_registry_name_class_keeps_an_admin_value_and_extract_names_never_overwrite(db) -> None:
    store = PostgresRegistryStore(db)
    store.upsert_entity(_entity("the-king"))
    store.upsert_name(
        EntityName(entity_id=f"{ANIME}:character:the-king", display_name="the King", reveal_episode=24)
    )

    assert store.set_name_class(f"{ANIME}:character:the-king", "descriptive") is True
    db.execute(
        "UPDATE entity SET name_class = 'person', name_class_origin = 'admin' WHERE entity_id = %s",
        (f"{ANIME}:character:the-king",),
    )
    assert store.set_name_class(f"{ANIME}:character:the-king", "descriptive") is False
    assert store.name_classes(ANIME) == {f"{ANIME}:character:the-king": ("person", "admin")}
    # 추출의 이름 쓰기는 있으면 건드리지 않는다(재추출이 공개 회차·본명 표시를 되돌리지 않게).
    store.insert_name_if_absent(
        EntityName(entity_id=f"{ANIME}:character:the-king", display_name="the King", reveal_episode=30)
    )
    assert store.names_of(f"{ANIME}:character:the-king")[0].reveal_episode == 24


def test_stop_reason_checks_carry_the_unrepairable_vocabulary(db) -> None:
    """0153·0154 CHECK의 값 우주 잠금 — 뷰층 허용·delta층 금지·mv 스탬프 허용.

    제약 정의를 직접 읽는다(행 삽입 없이) — 마이그레이션에서 값 하나가 빠져도 인메모리 스위트는
    초록이라, 운영에서 뷰 스탬프 쓰기가 제약 위반으로 죽는 경로를 여기서만 잡을 수 있다.
    """
    def _constraint(name: str) -> str:
        row = db.fetchone(
            "SELECT pg_get_constraintdef(oid) AS def FROM pg_constraint WHERE conname = %s",
            (name,),
        )
        assert row is not None, name
        return row["def"]

    stop = _constraint("quality_review_stop_reason_check")
    assert "unrepairable" in stop
    view_no_safety = _constraint("quality_review_view_no_safety")
    assert "unrepairable" in view_no_safety  # 뷰층 허용 목록에 실재
    delta_forbid = _constraint("quality_review_delta_no_unrepairable")
    assert "delta" in delta_forbid and "unrepairable" in delta_forbid  # delta층 발급 금지
    mv_stamp = _constraint("materialized_view_harness_stop_reason_check")
    assert "unrepairable" in mv_stamp


# ── extract 사용 기록(0169) ──────────────────────────────────────────
def test_extract_usage_marks_round_trip_and_replace_per_episode(db) -> None:
    """능력 사용 기록이 PG를 왕복하고 (회차×블록) 단위로 통째 교체된다.

    옛 보고가 남으면 최근 창이 거짓을 말한다."""
    from pipeline.extract.store_pg import PostgresDeltaStore
    from pipeline.extract.vocab import Block

    store = PostgresDeltaStore(db)
    store.record_usage_marks(ANIME, 2, Block.ABILITY_TABLE, ["a:x", "a:y", "a:x"])
    store.record_usage_marks(ANIME, 3, Block.ABILITY_TABLE, ["a:x"])
    assert store.usage_marks(ANIME, Block.ABILITY_TABLE) == {"a:x": (2, 3), "a:y": (2,)}
    store.record_usage_marks(ANIME, 2, Block.ABILITY_TABLE, [])
    assert store.usage_marks(ANIME, Block.ABILITY_TABLE) == {"a:x": (3,)}
    assert store.usage_marks(ANIME, Block.BATTLE_RECORD) == {}


def test_subtitle_presence_round_trip_and_replace_per_episode_track(db) -> None:
    """회차 등장 근거가 PG를 왕복하고 (회차×트랙) 단위로 통째 교체된다 — 결정적 산출이라 버전 이력이 없다."""
    from pipeline.subtitle.records import EpisodePresence

    store = PostgresSubtitleStore(db)
    store.put_presence(
        ANIME,
        1,
        "cc",
        [
            EpisodePresence(ANIME, 1, "cc", "エレン", "speaker", f"{ANIME}:cast:eren", 3),
            EpisodePresence(ANIME, 1, "cc", "兵士", "speaker", "", 9),
            EpisodePresence(ANIME, 1, "cc", "ミカサ", "mention", f"{ANIME}:cast:mikasa", 12),
        ],
    )
    later = EpisodePresence(ANIME, 2, "cc", "ミカサ", "speaker", f"{ANIME}:cast:mikasa", 1)
    store.put_presence(ANIME, 2, "cc", [later])
    rows = store.presence_for(ANIME)
    assert [(r.episode_ordinal, r.evidence, r.surface, r.entity_ref, r.line) for r in rows] == [
        (1, "mention", "ミカサ", f"{ANIME}:cast:mikasa", 12),
        (1, "speaker", "エレン", f"{ANIME}:cast:eren", 3),
        (1, "speaker", "兵士", "", 9),
        (2, "speaker", "ミカサ", f"{ANIME}:cast:mikasa", 1),
    ]
    store.put_presence(ANIME, 1, "cc", [])  # 재파생 = 통째 교체
    assert [(r.episode_ordinal, r.surface) for r in store.presence_for(ANIME)] == [(2, "ミカサ")]
    assert store.presence_for(ANIME + 1) == []


def test_subtitle_name_fragments_round_trip_and_replace_per_episode(db) -> None:
    """확인된 이름 조각은 회차별로 통째 교체되고, 작품 전량이 회차·조각 순으로 읽힌다."""
    from pipeline.subtitle.records import NameFragmentConfirmation

    store = PostgresSubtitleStore(db)

    def row(episode: int, surface: str, ref: str = "c:1") -> NameFragmentConfirmation:
        return NameFragmentConfirmation(
            anime_id=ANIME, episode_ordinal=episode, surface=surface, entity_ref=ref
        )

    store.put_name_fragments(ANIME, 2, [row(2, "白鳥"), row(2, "アネモネ", "c:2")])
    store.put_name_fragments(ANIME, 1, [row(1, "桜井")])
    assert store.name_fragments(ANIME) == [row(1, "桜井"), row(2, "アネモネ", "c:2"), row(2, "白鳥")]

    store.put_name_fragments(ANIME, 2, [])  # 재파생 = 통째 교체
    assert store.name_fragments(ANIME) == [row(1, "桜井")]
    assert store.name_fragments(ANIME + 1) == []


def test_subtitle_rescan_write_switches_versions_in_pg_and_keeps_the_old_rows(db) -> None:
    """재처리 쓰기는 새 버전으로 바뀌고 옛 행은 비활성으로 남는다(지우지 않는다). 두 번째 실행은 안 쓴다."""
    from dataclasses import dataclass

    from pipeline.production import _require_subtitle_schema
    from pipeline.subtitle.records import EpisodeDeriveRecord
    from pipeline.subtitle.rescan import EpisodeStatus, rescan_episodes

    from tests.support.subtitle_support import FakeNameSurfaces, FakeSubtitleSource, subtitle_doc

    @dataclass(frozen=True)
    class _Cast:
        entity_ref: str
        name_full: str
        name_native: str | None
        role: str = "SUPPORTING"
        alt_names: tuple[str, ...] = ()
        alt_spoiler_names: tuple[str, ...] = ()

    _require_subtitle_schema(db)  # 조립 전 점검이 0178 열·0179 표를 찾는다
    lines = ["静かな夜だ", "（ゼクス）まだ来ないのか", "ミナミが来たぞ", "風が強い"]
    store = PostgresSubtitleStore(db)
    store.put_episode_derive(
        EpisodeDeriveRecord(
            anime_id=ANIME, episode_ordinal=1, status="ok", fact_count=3, track="cc",
            dialogue_line_count=len(lines),
        )
    )

    def scan(surface: str, line: int) -> SubtitleFact:
        return SubtitleFact(
            anime_id=ANIME, episode_ordinal=1, fact_type="name_reveal",
            content=f"자막이 「{surface}」 표기로 이름을 부른다", track="cc", max_episode_touched=1,
            version_hash="old", line_anchors=(line,), name_surface=surface, name_lang="ja",
            evidence="scan_mention",
        )

    model = dc_replace(_subtitle_fact("밤에 누군가를 기다린다", version="old"), track="cc", line_anchors=(4,))
    store.put_facts(ANIME, 1, "cc", [model, scan("ゼクス", 2), scan("ミナミ", 3)], "old")
    source = FakeSubtitleSource(docs={1: subtitle_doc(lines, track="cc")})
    names = FakeNameSurfaces(
        ["ゼクス", "ミナミ"],
        cast=[_Cast("c:zex", "Zex", "ゼクス"), _Cast("c:minami", "Minami Kawa", "カワ・ミナミ")],
    )

    (first,) = rescan_episodes(ANIME, [1], store=store, source=source, names=names, write=True)

    active = store.active_facts(ANIME, 1)
    assert first.status is EpisodeStatus.CHANGED
    assert {f.version_hash for f in active} == {first.new_version}
    assert [f for f in active if f.evidence == "model"] == [
        dc_replace(model, version_hash=first.new_version)
    ]
    old_rows = db.fetchone(
        "SELECT count(*) AS total, count(*) FILTER (WHERE is_active) AS active FROM subtitle_fact"
        " WHERE anime_id = %s AND version_hash = 'old'",
        (ANIME,),
    )
    assert (old_rows["total"], old_rows["active"]) == (3, 0)

    (second,) = rescan_episodes(ANIME, [1], store=store, source=source, names=names, write=True)

    assert second.status is EpisodeStatus.UNCHANGED
    assert {f.version_hash for f in store.active_facts(ANIME, 1)} == {first.new_version}


def test_process_reset_reveal_basis_clears_only_a_subtitle_basis_and_keeps_the_row(db) -> None:
    """근거 초기화는 공개 회차가 기대값인 자막 근거 행의 근거 열만 비운다 — 회차·표면은 그대로이고 다른 근거
    행은 손대지 않는다."""
    tables = PostgresProcessTables(db)
    subtitle = proc_models.NamePolicyRow(
        anime_id=ANIME, name_key="ジーク", surface="ジーク", reveal_start=37,
        source=proc_models.NameSource.SUBTITLE, auto_activated=True, surfaces=("ジーク",),
        reveal_basis="subtitle",
    )
    linked = dc_replace(subtitle, name_key="지크", surface="지크", surfaces=("지크",), reveal_basis="link")
    tables.write_name_policy(subtitle)
    tables.write_name_policy(linked)

    assert tables.reset_reveal_basis(ANIME, "ジーク", 52) is False  # 공개 회차가 기대값이 아니면 안 비운다
    assert tables.name_policy_row(ANIME, "ジーク").reveal_basis == "subtitle"
    assert tables.reset_reveal_basis(ANIME, "ジーク", 37) is True
    assert tables.reset_reveal_basis(ANIME, "ジーク", 37) is False  # 이미 비었다 — 두 번째는 아무것도 안 한다
    assert tables.reset_reveal_basis(ANIME, "지크", 37) is False

    row = tables.name_policy_row(ANIME, "ジーク")
    assert (row.reveal_start, row.reveal_basis, row.all_surfaces()) == (37, None, ("ジーク",))
    assert tables.name_policy_row(ANIME, "지크").reveal_basis == "link"


# ── 다시 만들어질 뷰 기록(0200) ──────────────────────────────────────
def _running_job(db) -> uuid.UUID:
    job_id = uuid.uuid4()
    db.execute(
        "INSERT INTO pipeline_job (job_id, anime_id, job_type, status, created_at, updated_at)"
        " VALUES (%s, %s, 'fact_apply', 'running', now(), now())",
        (str(job_id), ANIME),
    )
    return job_id


def _pending(boundary: int, lang: str = "en", **kw):
    from pipeline.materialize.models import RebuildPendingRow

    return RebuildPendingRow(
        key=ViewKey(anime_id=ANIME, boundary_n=boundary, lang=lang, block_type="character-graph"), **kw
    )


def test_rebuild_pending_replace_round_trips_and_replaces_the_whole_anime(db) -> None:
    store = PostgresViewStore(db)
    job = _running_job(db)
    store.replace_rebuild_pending(
        ANIME,
        [_pending(7, cause="corrected", expected_input_hash="e" * 64), _pending(7, "ko"), _pending(9)],
        job_id=job,
        at=NOW,
    )
    store.replace_rebuild_pending(ANIME, [_pending(9, expected_input_hash="f" * 64)], job_id=job, at=NOW)

    rows = store.rebuild_pending(ANIME)

    assert [(r.key.boundary_n, r.key.lang, r.cause, r.expected_input_hash) for r in rows] == [
        (9, "en", None, "f" * 64)
    ]
    assert (str(rows[0].recorded_job_id), rows[0].recorded_at) == (str(job), NOW)


def test_rebuild_pending_replace_by_a_job_not_running_is_refused_and_keeps_the_rows(db) -> None:
    from pipeline.materialize.models import RebuildRecordGuardFailed

    store = PostgresViewStore(db)
    job = _running_job(db)
    store.replace_rebuild_pending(ANIME, [_pending(7)], job_id=job, at=NOW)
    db.execute("UPDATE pipeline_job SET status = 'failed' WHERE job_id = %s", (str(job),))

    with pytest.raises(RebuildRecordGuardFailed):
        store.replace_rebuild_pending(ANIME, [_pending(8)], job_id=job, at=NOW)

    assert [r.key.boundary_n for r in store.rebuild_pending(ANIME)] == [7]


def test_rebuild_pending_replace_and_resolve_leave_the_name_reveal_rows_alone(db) -> None:
    """사실만 반영 잡이 사실 기록을 갈아 끼우고 지워도 공개 회차 기록표는 그대로다 — 두 기록은 다른 표다
    (케이스 31)."""
    store = PostgresViewStore(db)
    job = _running_job(db)
    db.execute(
        "INSERT INTO name_reveal_rebuild_pending (anime_id, boundary_n, lang, block_type, name_key,"
        " direction, baseline_reveal_start, surface_hit, change_id)"
        " VALUES (%s, 7, 'en', 'character-graph', 'Zeke', 'mask', 5, true, 1)",
        (ANIME,),
    )

    store.replace_rebuild_pending(ANIME, [_pending(7, cause="corrected", expected_input_hash="e" * 64)],
                                  job_id=job, at=NOW)
    store.replace_rebuild_pending(ANIME, [], job_id=job, at=NOW)
    store.resolve_rebuild_pending(_pending(7).key)

    rows = db.fetchall(
        "SELECT boundary_n, name_key, direction, baseline_reveal_start FROM name_reveal_rebuild_pending"
        " WHERE anime_id = %s",
        (ANIME,),
    )
    assert [tuple(r.values()) for r in rows] == [(7, "Zeke", "mask", 5)]


def test_name_reveal_pending_round_trips_and_resolves_only_the_rows_read(db) -> None:
    """공개 회차 기록 — 읽은 행(이름 키·기록 시각)만 지운다. 읽은 뒤 다시 저장된 행·다른 뷰 행은 남는다."""
    store = PostgresViewStore(db)
    for boundary, name, direction, baseline in ((7, "Zeke", "mask", 5), (7, "Eren", "unmask", None),
                                                (8, "Zeke", "mask", 5)):
        db.execute(
            "INSERT INTO name_reveal_rebuild_pending (anime_id, boundary_n, lang, block_type, name_key,"
            " direction, baseline_reveal_start, surface_hit, change_id, recorded_at)"
            " VALUES (%s, %s, 'en', 'character-graph', %s, %s, %s, true, 1, %s)",
            (ANIME, boundary, name, direction, baseline, NOW),
        )

    rows = store.name_reveal_pending(ANIME)

    assert [(r.key.boundary_n, r.name_key, r.direction, r.baseline_reveal_start, r.surface_hit)
            for r in rows] == [(7, "Eren", "unmask", None, True), (7, "Zeke", "mask", 5, True),
                               (8, "Zeke", "mask", 5, True)]
    assert {r.recorded_at for r in rows} == {NOW}
    read = [r for r in rows if r.key.boundary_n == 7]
    db.execute(
        "UPDATE name_reveal_rebuild_pending SET recorded_at = %s WHERE anime_id = %s AND name_key = 'Eren'",
        (LATER, ANIME),
    )
    store.resolve_name_reveal_pending(read[0].key, read)

    left = [(r.key.boundary_n, r.name_key) for r in store.name_reveal_pending(ANIME)]
    assert left == [(7, "Eren"), (8, "Zeke")]


def test_name_reveal_drift_rows_upsert_with_the_latest_change_and_a_fresh_time(db) -> None:
    """잡 끝 대조가 찾은 뷰 × 이름 — 있으면 덮어쓰고(기준값은 이번 잡이 그 판을 만든 값), 변경 번호는 그
    이름의 마지막 변경 기록(없으면 0), 기록 시각은 지금이라 이번 잡이 계획 때 읽은 행과 갈린다."""
    from pipeline.materialize.models import NameRevealPendingRow

    store = PostgresViewStore(db)
    for _ in range(2):
        db.execute(
            "INSERT INTO name_reveal_change (anime_id, name_key, group_key, change_kind, before_reveal_start,"
            " after_reveal_start, actor_name, reason)"
            " VALUES (%s, 'Zeke', 'Zeke', 'save', 1, 5, 'kim', '대조')",
            (ANIME,),
        )
    latest = db.fetchone("SELECT max(change_id) AS m FROM name_reveal_change")["m"]
    db.execute(
        "INSERT INTO name_reveal_rebuild_pending (anime_id, boundary_n, lang, block_type, name_key,"
        " direction, baseline_reveal_start, surface_hit, change_id, recorded_at)"
        " VALUES (%s, 7, 'en', 'character-graph', 'Zeke', 'unmask', 9, false, 1, %s)",
        (ANIME, NOW),
    )

    store.record_name_reveal_drift([
        NameRevealPendingRow(key=_pending(7).key, name_key="Zeke", direction="mask", baseline_reveal_start=3,
                             surface_hit=True),
        NameRevealPendingRow(key=_pending(8).key, name_key="Eren", direction="unmask",
                             baseline_reveal_start=None, surface_hit=False),
    ])

    rows = {(r.key.boundary_n, r.name_key): r for r in store.name_reveal_pending(ANIME)}
    zeke, eren = rows[(7, "Zeke")], rows[(8, "Eren")]
    def shape(row):
        return (row.direction, row.baseline_reveal_start, row.surface_hit, row.change_id)

    assert shape(zeke) == ("mask", 3, True, latest)
    assert zeke.recorded_at != NOW
    assert shape(eren) == ("unmask", None, False, 0)


def _reveal_row(boundary: int, name: str, *, surface_hit: bool = True, recorded_at=NOW) -> tuple[str, tuple]:
    """공개 회차 기록 행 하나를 넣는 문장 — 그 경계의 인물 관계도 원어 뷰 × 이름."""
    return (
        "INSERT INTO name_reveal_rebuild_pending (anime_id, boundary_n, lang, block_type, name_key,"
        " direction, baseline_reveal_start, surface_hit, change_id, recorded_at)"
        " VALUES (%s, %s, 'en', 'character-graph', %s, 'mask', 1, %s, 1, %s)",
        (ANIME, boundary, name, surface_hit, recorded_at),
    )


def _human_edited_graph(store: PostgresViewStore, boundary: int) -> ViewKey:
    """인물 관계도 원어 뷰 — 기계 판 1 위에 사람 수정본 판 2가 대표다."""
    machine = _materialized_view(key=_view_key(boundary=boundary, block="character-graph"))
    store.write_view(machine)
    store.write_view(dc_replace(machine, payload={"view": {"rev": "사람"}}, admin_edited=True))
    return machine.key


def test_name_reveal_resolve_holds_matching_rows_of_a_human_edited_representative(db) -> None:
    """대표 판이 사람 수정본인 뷰의 읽은 행 — 글자 일치 행은 그 대표 판 번호로 붙들고(반영 대기에서 빠진다),
    글자 일치가 아닌 행은 지운다. 대표가 기계 판인 뷰의 읽은 행은 종전대로 지운다. 읽은 뒤 다시 저장된
    행은 붙들지도 지우지도 않는다."""
    store = PostgresViewStore(db)
    edited = _human_edited_graph(store, 7)
    store.write_view(_materialized_view(key=_view_key(boundary=8, block="character-graph")))
    for boundary, name, hit in ((7, "Zeke", True), (7, "Eren", False), (7, "Levi", True), (8, "Zeke", True)):
        db.execute(*_reveal_row(boundary, name, surface_hit=hit))
    rows = store.name_reveal_pending(ANIME)
    db.execute(
        "UPDATE name_reveal_rebuild_pending SET recorded_at = %s WHERE anime_id = %s AND name_key = 'Levi'",
        (LATER, ANIME),
    )

    store.resolve_name_reveal_pending(edited, [r for r in rows if r.key.boundary_n == 7])
    store.resolve_name_reveal_pending(rows[-1].key, [r for r in rows if r.key.boundary_n == 8])

    assert [(r.key.boundary_n, r.name_key, r.held_version) for r in store.name_reveal_holds(ANIME)] == [
        (7, "Zeke", 2)
    ]
    assert store.name_reveal_holds(ANIME)[0].held_at is not None
    assert [(r.key.boundary_n, r.name_key) for r in store.name_reveal_pending(ANIME)] == [(7, "Levi")]


def test_name_reveal_drift_reopens_a_held_row(db) -> None:
    """잡 끝 대조 기록이 붙든 (뷰, 이름)에 오면 붙듦이 풀리고 다시 반영 대기다."""
    from pipeline.materialize.models import NameRevealPendingRow

    store = PostgresViewStore(db)
    edited = _human_edited_graph(store, 7)
    db.execute(*_reveal_row(7, "Zeke"))
    store.resolve_name_reveal_pending(edited, store.name_reveal_pending(ANIME))
    assert len(store.name_reveal_holds(ANIME)) == 1

    store.record_name_reveal_drift([
        NameRevealPendingRow(key=edited, name_key="Zeke", direction="mask", baseline_reveal_start=1,
                             surface_hit=True),
    ])

    assert store.name_reveal_holds(ANIME) == []
    assert [(r.name_key, r.held_version, r.held_at) for r in store.name_reveal_pending(ANIME)] == [
        ("Zeke", None, None)
    ]


def test_prune_stale_name_reveal_holds_drops_only_holds_whose_version_left_the_representative(db) -> None:
    """붙든 판이 아직 대표면 남고, 대표 자리가 다른 판으로 옮겨 가면 지운다. 반영 대기 행은 그대로다."""
    store = PostgresViewStore(db)
    edited = _human_edited_graph(store, 7)
    db.execute(*_reveal_row(7, "Zeke"))
    store.resolve_name_reveal_pending(edited, store.name_reveal_pending(ANIME))
    db.execute(*_reveal_row(7, "Eren"))

    store.prune_stale_name_reveal_holds(ANIME)
    assert [r.name_key for r in store.name_reveal_holds(ANIME)] == ["Zeke"]

    db.execute(
        "UPDATE materialized_view_active SET active_version = 1"
        " WHERE anime_id = %s AND boundary_n = 7 AND block_type = 'character-graph'",
        (ANIME,),
    )
    store.prune_stale_name_reveal_holds(ANIME)

    assert store.name_reveal_holds(ANIME) == []
    assert [r.name_key for r in store.name_reveal_pending(ANIME)] == ["Eren"]


def test_rebuild_pending_translation_row_waits_for_its_source_row(db) -> None:
    store = PostgresViewStore(db)
    job = _running_job(db)
    store.replace_rebuild_pending(ANIME, [_pending(7), _pending(7, "ko")], job_id=job, at=NOW)
    translated = _pending(7, "ko").key

    store.resolve_rebuild_pending_translation(translated)
    assert {r.key.lang for r in store.rebuild_pending(ANIME)} == {"en", "ko"}
    store.resolve_rebuild_pending(_pending(7).key)
    store.resolve_rebuild_pending_translation(translated)

    assert store.rebuild_pending(ANIME) == []


def test_rebuild_pending_checks_reject_a_cause_or_hash_on_a_translation_row(db) -> None:
    psycopg = pytest.importorskip("psycopg")
    job = _running_job(db)
    with pytest.raises(psycopg.errors.CheckViolation):
        db.execute(
            "INSERT INTO view_rebuild_pending"
            " (anime_id, boundary_n, lang, block_type, cause, recorded_job_id)"
            " VALUES (%s, 7, 'ko', 'character-graph', 'corrected', %s)",
            (ANIME, str(job)),
        )
