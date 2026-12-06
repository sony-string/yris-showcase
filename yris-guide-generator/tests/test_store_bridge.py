"""크로스 슬라이스 저장소 브리지 — 포트별 접속 계약(mini E2E가 관통하지 않는 표면 포함).

E2E는 페이크 자막 소스가 회차→doc을 직접 주다 보니 subs 매핑 행 경로를 지나지 않는다. 그 표면은
실 어댑터(mapping_validate·derive)가 쓰는 계약이라 여기서 따로 못 박는다.
"""

from __future__ import annotations

from datetime import UTC, datetime

import pytest
from adapters.base import Provenance
from orchestration.job import EpisodeRange
from pipeline.collect.store import InMemoryCollectStore, SourceChunk
from pipeline.collect.types import AxisEntry
from pipeline.extract.grounding import number_lines
from pipeline.extract.vocab import Lane
from pipeline.store_bridge import (
    CollectAxisProvider,
    CollectSourceProvider,
    CollectSubtitleAxis,
    MaterializeRepositoryBridge,
    SubtitleRevealEvidence,
)
from pipeline.subtitle.enums import SubtitleFactType
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.builders import make_spec
from tests.support.subtitle_support import seed_subtitle_fact

_ANIME = 7
_PROV = Provenance(source="fandom", revision="r1")
# 철회 스탬프는 곁가지 기록이 아니라 상태 그 자체라(`withdrawn_at IS NULL` = 유효) 주입값이 필요하다.
_WITHDRAW_AT = datetime(2026, 8, 4, 12, 0, 0, tzinfo=UTC)


def _axis_entry(ordinal: int, *, classification: str = "canon", arc: str | None = None) -> AxisEntry:
    return AxisEntry(
        ordinal=ordinal,
        season=1,
        in_season_no=ordinal,
        title=f"에피소드 {ordinal}",
        provenance=_PROV,
        classification=classification,
        filler_arc_id=arc,
    )


def _collect_store() -> InMemoryCollectStore:
    store = InMemoryCollectStore()
    store.put_axis(
        _ANIME,
        (
            _axis_entry(1),
            _axis_entry(2, classification="filler", arc="filler-arc-2-2"),
            _axis_entry(3),
        ),
    )
    return store


def _put_chunk(store: InMemoryCollectStore, ordinal: int, text: str) -> None:
    store.write_source_chunk(
        SourceChunk(
            anime_id=_ANIME,
            episode_ordinal=ordinal,
            source_revision="rev-1",
            sanitized_text=text,
            anchors=(1,),
            dropped_markers=(),
            provenance=_PROV,
        )
    )


# ── collect → extract ────────────────────────────────────────────────
def test_source_provider_splits_lines_identically_to_grounding_anchor() -> None:
    """줄 분해가 그라운딩 앵커 산식(`number_lines`)과 동형이어야 라인 인용이 정합한다(모델 사전지식 근거
    금지)."""
    store = _collect_store()
    text = "첫 줄 문장.\n둘째 줄 문장.\n\n넷째 줄."
    _put_chunk(store, 1, text)
    provider = CollectSourceProvider(store)
    assert list(provider.lines(_ANIME, 1)) == number_lines(text)


def test_source_provider_returns_empty_for_uncollected_episode() -> None:
    """청크 미수집 회차는 빈 줄 집합 — 추출은 근거 0으로 격리된다(빈 데이터 성공 금지 P9의 앞단)."""
    assert CollectSourceProvider(_collect_store()).lines(_ANIME, 99) == ()


def test_axis_provider_limits_to_requested_range_and_carries_lane_stamp() -> None:
    """요청 구간 회차만·레인/필러 구간 스탬프 상속(코드 스탬프)."""
    provider = CollectAxisProvider(_collect_store())
    job = make_spec(anime_id=_ANIME, episode_range=EpisodeRange(start=1, end=2))
    episodes = provider.episodes(job)
    assert [e.episode_ordinal for e in episodes] == [1, 2]
    assert episodes[0].lane is Lane.CANON
    assert episodes[1].lane is Lane.FILLER
    assert episodes[1].filler_arc_id == "filler-arc-2-2"


# ── collect → subtitle(NameSurfacePort) ──────────────────────────────
def test_name_surfaces_supply_both_latin_and_native_forms() -> None:
    """어느 표기가 자막과 만나는지는 작품·트랙마다 갈린다 — 한쪽만 내면 그 조합에서 스캔이 0이 된다."""
    from pipeline.collect.assets import CharacterName
    from pipeline.store_bridge import CollectNameSurfaces

    store = InMemoryCollectStore()
    store.put_character_name(
        _ANIME,
        CharacterName(
            entity_ref="c1", name_full="Roronoa Zoro", name_native="ロロノア・ゾロ", provenance=_PROV
        ),
    )
    store.put_character_name(
        _ANIME,
        CharacterName(entity_ref="c2", name_full="Nami", name_native=None, provenance=_PROV),
    )

    surfaces = CollectNameSurfaces(store).known_name_surfaces(_ANIME)

    assert surfaces == ["Roronoa Zoro", "ロロノア・ゾロ", "Nami"]


def test_name_surfaces_are_empty_without_collected_names() -> None:
    """미수집 구간은 빈 목록 — 스캔 축이 없을 뿐 종전 근거(모델 산출)는 그대로다."""
    from pipeline.store_bridge import CollectNameSurfaces

    assert CollectNameSurfaces(InMemoryCollectStore()).known_name_surfaces(_ANIME) == []


# ── collect → subtitle(EpisodeAxisPort) ──────────────────────────────
def test_subtitle_axis_reads_aired_ordinals_from_collect_authority() -> None:
    axis = CollectSubtitleAxis(_collect_store())
    assert axis.aired_ordinals(_ANIME) == [1, 2, 3]
    assert axis.max_aired_ordinal(_ANIME) == 3


def test_subtitle_axis_max_aired_is_none_without_axis_rows() -> None:
    """축 미확보 = None(버퍼 대상 부재 판정의 단일 출처 — 0으로 붕괴하지 않는다)."""
    assert CollectSubtitleAxis(InMemoryCollectStore()).max_aired_ordinal(_ANIME) is None


def test_subs_mapping_round_trips_entry_file_pair_with_provenance() -> None:
    """(엔트리,파일)→통산화 매핑 왕복 — 확정 매핑 조회·역방향 파일 해소·provenance 보존(계약 ⓔ)."""
    store = _collect_store()
    axis = CollectSubtitleAxis(store)
    axis.record_subs_mapping(_ANIME, "Season 1", "[Grp] Show - 01.srt", 1, "auto")
    axis.record_subs_mapping(_ANIME, "Season 1", "[Grp] Show - 02.ass", 2, "manual")

    assert axis.subs_ordinal(_ANIME, "Season 1", "[Grp] Show - 01.srt") == 1
    assert axis.subs_ordinal(_ANIME, "Season 1", "[Grp] Show - 02.ass") == 2
    assert axis.subs_files_for(_ANIME, 1) == [("Season 1", "[Grp] Show - 01.srt")]
    assert axis.subs_files_for(_ANIME, 2) == [("Season 1", "[Grp] Show - 02.ass")]
    provenances = {m.provenance.revision for m in store.get_source_mappings(_ANIME)}
    assert provenances == {"auto", "manual"}


def test_subs_ordinal_is_none_for_unrecorded_pair() -> None:
    """미확정 매핑은 None — mapping_validate가 교정 큐로 보낼 대상(조용한 통과 0)."""
    axis = CollectSubtitleAxis(_collect_store())
    axis.record_subs_mapping(_ANIME, "Season 1", "known.srt", 1, "auto")
    assert axis.subs_ordinal(_ANIME, "Season 1", "unknown.srt") is None
    assert axis.subs_files_for(_ANIME, 3) == []


def test_subs_mapping_key_survives_separator_like_filenames() -> None:
    """엔트리·파일명이 콜론·슬래시를 담아도 (엔트리,파일) 경계가 무너지지 않는다(키 인코딩)."""
    axis = CollectSubtitleAxis(_collect_store())
    axis.record_subs_mapping(_ANIME, "S1: Part 2/3", "Show - 01 [x264] (v2).srt", 1, "auto")
    assert axis.subs_ordinal(_ANIME, "S1: Part 2/3", "Show - 01 [x264] (v2).srt") == 1
    assert axis.subs_files_for(_ANIME, 1) == [("S1: Part 2/3", "Show - 01 [x264] (v2).srt")]


def test_fandom_evidence_supplies_sanitized_lines_without_blank_padding() -> None:
    """union의 Fandom 성분 = 살균 프로즈 줄(빈 줄 제외 — 원문 아님·원문 비저장 무저촉)."""
    store = _collect_store()
    _put_chunk(store, 1, "살균된 첫 줄.\n\n살균된 셋째 줄.")
    axis = CollectSubtitleAxis(store)
    assert axis.fandom_evidence(_ANIME, 1) == ["살균된 첫 줄.", "살균된 셋째 줄."]
    assert axis.fandom_evidence(_ANIME, 2) == []


# ── subtitle → reconcile ─────────────────────────────────────────────
def test_reveal_evidence_selects_only_name_exposure_facts() -> None:
    """reveal 하향 근거 = 이름 노출 사실의 **표면 필드**만(사건·사망 사실은 근거 아님 — 선행 입력)."""
    subtitle = InMemorySubtitleStore()
    seed_subtitle_fact(subtitle, _ANIME, 1, "전투가 벌어졌다", fact_type=SubtitleFactType.EVENT.value)
    seed_subtitle_fact(
        subtitle,
        _ANIME,
        2,
        "카이토의 이름이 밝혀진다",
        fact_type=SubtitleFactType.NAME_REVEAL.value,
        name_surface="카이토",
    )
    evidence = SubtitleRevealEvidence(subtitle, lambda _anime: [1, 2, 3])
    result = list(evidence(make_spec(anime_id=_ANIME)))
    assert [(e.token, e.reveal_episode) for e in result] == [("카이토", 2)]


def test_cast_native_calls_read_the_name_facts_the_name_policy_reads() -> None:
    """출연 인물 → 원어 이름 첫 호출 회차. 근거는 이름 정책 자막 축과 같은 이름 공개 사실이다 — 모델 사실도
    받는다(결정적 스캔은 같은 회차 같은 표기의 모델 사실이 있으면 적재되지 않아, 모델 사실을 빼면 그 회차의
    첫 호출을 놓친다). 대사 스캔·화자 표기 근거·구분자 조각 호출도 같고, 예고 사실은 다음 화다."""
    from pipeline.collect.assets import CharacterCast
    from pipeline.extract.store import InMemoryDeltaStore
    from pipeline.store_bridge import ProcessTables
    from registry.store import InMemoryRegistryStore

    collect = _collect_store()
    for ref, full, native in (
        ("c:bat", "Koumori no Akuma", "コウモリの悪魔"),
        ("c:future", "Mirai no Akuma", "未来の悪魔"),
        ("c:beru", "Beru", "ベル"),
        ("c:zeke", "Zeke Yeager", "ジーク・イェーガー"),
    ):
        collect.put_character_cast(
            _ANIME,
            CharacterCast(
                entity_ref=ref, name_full=full, name_native=native, role="SUPPORTING",
                alt_names=(), alt_spoiler_names=(), provenance=Provenance(source="anilist", revision="r1"),
            ),
        )
    subtitle = InMemorySubtitleStore()
    name = SubtitleFactType.NAME_REVEAL.value
    seed_subtitle_fact(subtitle, _ANIME, 3, "호출", fact_type=name, name_surface="コウモリの悪魔",
                       evidence="scan_mention")
    seed_subtitle_fact(subtitle, _ANIME, 9, "호출", fact_type=name, name_surface="未来の悪魔",
                       evidence="scan_mention", is_preview=True, track="cc")
    seed_subtitle_fact(subtitle, _ANIME, 23, "호출", fact_type=name, name_surface="ベル", evidence="model")
    seed_subtitle_fact(subtitle, _ANIME, 30, "호출", fact_type=name, name_surface="ジーク",
                       evidence="scan_speaker", track="sdh")
    seed_subtitle_fact(subtitle, _ANIME, 2, "사건", fact_type=SubtitleFactType.EVENT.value)
    bridge = MaterializeRepositoryBridge(
        delta_store=InMemoryDeltaStore(),
        registry=InMemoryRegistryStore(),
        collect=collect,
        process=ProcessTables(),
        subtitle=subtitle,
        ordinals=lambda _a: [2, 3, 9, 23, 30],
        blocks=(),
    )

    assert bridge.cast_native_calls(_ANIME) == {"c:bat": 3, "c:future": 10, "c:beru": 23, "c:zeke": 30}


# ── collect·process → materialize(회차명 정본·삽입곡 링크) ────────────
def _view_bridge(**kw) -> MaterializeRepositoryBridge:
    from pipeline.extract.store import InMemoryDeltaStore
    from pipeline.store_bridge import ProcessTables
    from registry.store import InMemoryRegistryStore

    store = kw.pop("collect", None) or _collect_store()
    return MaterializeRepositoryBridge(
        delta_store=InMemoryDeltaStore(),
        registry=InMemoryRegistryStore(),
        collect=store,
        process=kw.pop("process", None) or ProcessTables(),
        subtitle=InMemorySubtitleStore(),
        ordinals=lambda _a: [1, 2, 3],
        blocks=kw.pop("blocks", ()),
        **kw,
    )


def _meta_episode(store: InMemoryCollectStore, ordinal: int, *, en=None, ko=None) -> None:
    from pipeline.collect.meta import AnimeMetaEpisode

    store.upsert_anime_meta_episode(
        AnimeMetaEpisode(
            anime_id=_ANIME,
            episode_ordinal=ordinal,
            episode_title_en=en,
            episode_title_en_provenance="collected" if en else None,
            episode_title_ko=ko,
            episode_title_ko_provenance="collected" if ko else None,
        )
    )


# ── 압축 카드 행 ↔ 판 대조(입력 해시가 못 보는 낡음) ─────────────────
def _compacted_view(bridge, *, boundary_n: int, lang: str, digest: str) -> None:
    """카드를 실은 판 하나 — 지문만 다르고 나머지는 이 대조에 무관하다."""
    from pipeline.materialize.models import BLOCK_CLUE_BOARD, MaterializedView, ViewKey

    bridge.write_view(
        MaterializedView(
            key=ViewKey(_ANIME, boundary_n, lang, BLOCK_CLUE_BOARD),
            status="draft",
            input_hash=f"h-{boundary_n}-{lang}",
            compaction_body_digest=digest,
        )
    )


def _block_summary(bridge, *, boundary_n: int, text: str) -> None:
    from pipeline.materialize.models import BLOCK_CLUE_BOARD
    from pipeline.materialize.node import block_view_key
    from pipeline.process.models import ReadingSummary, SummaryKind
    from pipeline.process.summary import block_summary_key

    view_key = block_view_key(boundary_n)
    bridge.write_block_summary(
        ReadingSummary(
            summary_key=block_summary_key(_ANIME, BLOCK_CLUE_BOARD, view_key),
            anime_id=_ANIME,
            kind=SummaryKind.BLOCK,
            unit_id=view_key,
            boundary_n=boundary_n,
            text=text,
            version="v1",
        )
    )


def test_a_view_is_not_stale_while_its_card_row_still_holds_the_same_body() -> None:
    """정상 상태에서 후보가 0이어야 한다 — 아니면 카드 실은 뷰가 매 잡 재생성된다."""
    from pipeline.process.summary import compaction_body_digest

    bridge = _view_bridge()
    _block_summary(bridge, boundary_n=2, text="[[카드 본문]]")
    _compacted_view(
        bridge, boundary_n=2, lang="ko", digest=compaction_body_digest("[[카드 본문]]")
    )
    assert bridge.stale_compaction_views(_ANIME) == []


def test_a_view_whose_card_row_vanished_or_changed_body_is_stale() -> None:
    """행 소실·본문 교체는 입력 해시가 원리적으로 못 본다 — 성분이 (행 키, 버전)뿐이기 때문이다.

    행이 지워지면 다음 물질화가 같은 버전으로 카드를 다시 만드는데 산출이 LLM이라 직전 본문과 같지
    않고, 카드 행에는 언어 축이 없어 두 언어 뷰가 그 행을 공유한다 — 한쪽이 새 본문을 세워도 다른
    쪽 해시는 그대로라 두 언어가 다른 카드를 실은 채 남는다.
    """
    from pipeline.materialize.models import BLOCK_CLUE_BOARD, ViewKey
    from pipeline.process.summary import compaction_body_digest

    bridge = _view_bridge()
    _compacted_view(bridge, boundary_n=2, lang="ko", digest=compaction_body_digest("옛 본문"))
    assert bridge.stale_compaction_views(_ANIME) == [
        ViewKey(_ANIME, 2, "ko", BLOCK_CLUE_BOARD)
    ]  # 행 부재

    _block_summary(bridge, boundary_n=2, text="새 본문")
    assert bridge.stale_compaction_views(_ANIME) == [
        ViewKey(_ANIME, 2, "ko", BLOCK_CLUE_BOARD)
    ]  # 같은 키·다른 본문


def test_a_view_that_carries_no_card_is_never_stale_for_a_missing_row() -> None:
    """지문이 빈 판은 대조 대상이 아니다 — 압축 임계 미만 뷰는 행 부재가 정상이다.

    담으면 그 뷰가 매 잡 후보로 올라 예약까지 서고, 재생성해도 지문이 여전히 비어 다음 잡에서 다시
    잡힌다(끝나지 않는 재생성).
    """
    bridge = _view_bridge()
    _compacted_view(bridge, boundary_n=2, lang="ko", digest="")
    assert bridge.stale_compaction_views(_ANIME) == []


def test_projection_context_reads_the_episode_title_from_anime_meta_per_language() -> None:
    """회차명 렌더 정본 = `anime_meta_episode` — 뷰 언어로 고른다."""
    from pipeline.materialize.models import BLOCK_EPISODE_SUMMARY, ViewKey

    store = _collect_store()
    _meta_episode(store, 3, en="The Journey", ko="여정")
    bridge = _view_bridge(collect=store)
    ko_ctx = bridge.projection_context(ViewKey(_ANIME, 3, "ko", BLOCK_EPISODE_SUMMARY))
    en_ctx = bridge.projection_context(ViewKey(_ANIME, 3, "en", BLOCK_EPISODE_SUMMARY))
    assert (ko_ctx.episode_title, en_ctx.episode_title) == ("여정", "The Journey")


def test_projection_context_carries_the_view_language() -> None:
    """뷰 언어가 프로젝션까지 간다 — 언어별 본문을 고르는 축(삽입곡 설명)이 이 값을 본다."""
    from pipeline.materialize.models import BLOCK_MUSIC_RELEASES, ViewKey

    bridge = _view_bridge(collect=_collect_store())
    for lang in ("ko", "en"):
        assert bridge.projection_context(ViewKey(_ANIME, 3, lang, BLOCK_MUSIC_RELEASES)).lang == lang


def test_projection_context_falls_back_to_english_when_the_korean_title_is_missing() -> None:
    """KO 미확보는 비차단 — EN 표기로 폴백하고 제목을 지어내지 않는다."""
    from pipeline.materialize.models import BLOCK_EPISODE_SUMMARY, ViewKey

    store = _collect_store()
    _meta_episode(store, 3, en="The Journey")
    bridge = _view_bridge(collect=store)
    ctx = bridge.projection_context(ViewKey(_ANIME, 3, "ko", BLOCK_EPISODE_SUMMARY))
    assert ctx.episode_title == "The Journey"


def test_projection_context_prefers_meta_over_the_axis_snapshot_title() -> None:
    """수기 교정은 메타 행에만 반영된다 — 축 제목을 렌더하면 교정이 게시에 도달하지 못한다."""
    from pipeline.materialize.models import BLOCK_EPISODE_SUMMARY, ViewKey

    store = _collect_store()
    _meta_episode(store, 3, ko="고친 3화 제목")
    bridge = _view_bridge(collect=store)
    ctx = bridge.projection_context(ViewKey(_ANIME, 3, "ko", BLOCK_EPISODE_SUMMARY))
    assert ctx.episode_title == "고친 3화 제목"  # 축 스냅샷은 "에피소드 3"


# ── 작품 표시명 — 수집 산출이 원천(등록 입력도 환경변수도 아니다) ─────
def _anime_meta(store: InMemoryCollectStore, **titles) -> None:
    from pipeline.collect.meta import AnimeMeta

    store.upsert_anime_meta(
        AnimeMeta(
            anime_id=_ANIME,
            title_ko_provenance="collected" if titles.get("title_ko") else None,
            **titles,
        )
    )


def test_anime_display_title_prefers_korean_then_english_then_romaji() -> None:
    """한국어 서비스의 표시명이라 한국어가 먼저다 — 로마자는 마지막 수단이고 원제는 후보가 아니다."""
    from pipeline.store_bridge import anime_display_title

    store = _collect_store()
    _anime_meta(store, title_native="呪術廻戦", title_romaji="Jujutsu Kaisen")
    assert anime_display_title(store, _ANIME) == "Jujutsu Kaisen"

    _anime_meta(store, title_romaji="Jujutsu Kaisen", title_english="Jujutsu Kaisen (TV)")
    assert anime_display_title(store, _ANIME) == "Jujutsu Kaisen (TV)"

    _anime_meta(
        store,
        title_romaji="Jujutsu Kaisen",
        title_english="Jujutsu Kaisen (TV)",
        title_ko="주술회전",
    )
    assert anime_display_title(store, _ANIME) == "주술회전"


def test_anime_display_title_is_missing_rather_than_empty_when_nothing_was_collected() -> None:
    """미확보와 빈 이름은 다르다 — 빈 문자열로 접으면 소비측이 둘을 구분하지 못한다."""
    from pipeline.store_bridge import anime_display_title

    store = _collect_store()
    assert anime_display_title(store, _ANIME) is None
    _anime_meta(store, title_romaji="   ")
    assert anime_display_title(store, _ANIME) is None


def test_only_the_block_that_renders_the_work_title_receives_it() -> None:
    """렌더에 안 쓰이는 값이 해시에 들어가면 작품명이 뒤늦게 확보되는 것만으로 전 블록이 재물질화된다."""
    from pipeline.materialize.models import BLOCK_CHARACTER_GRAPH, BLOCK_EPISODE_SUMMARY, ViewKey

    store = _collect_store()
    _anime_meta(store, title_ko="주술회전")
    bridge = _view_bridge(collect=store)

    graph = bridge.projection_context(ViewKey(_ANIME, 3, "ko", BLOCK_CHARACTER_GRAPH))
    summary = bridge.projection_context(ViewKey(_ANIME, 3, "ko", BLOCK_EPISODE_SUMMARY))
    assert graph.anime_title == "주술회전"
    assert summary.anime_title == ""


def test_character_graph_refuses_to_render_without_a_collected_work_title() -> None:
    """빈 이름으로 게시 뷰를 만들면 검수에서 「이름 없는 작품」이 그대로 승인될 수 있다."""
    from pipeline.materialize.models import BLOCK_CHARACTER_GRAPH, ViewKey

    bridge = _view_bridge(collect=_collect_store())
    with pytest.raises(ValueError, match="작품 표시명 미확보"):
        bridge.projection_context(ViewKey(_ANIME, 3, "ko", BLOCK_CHARACTER_GRAPH))


def test_song_links_carry_only_approved_urls_with_catalog_song_facts() -> None:
    """링크 프로젝션 입력 = 승인(approved|manual) 행 URL + 카탈로그 곡 정보(등장 경계·아티스트).

    반려·사멸·수기 대기 행은 URL 없이 도착한다 — 죽은 링크가 게시에 실릴 경로 자체가 없다.
    """
    from datetime import UTC, datetime

    from pipeline.process.song_link import LinkPlatform, LinkStatus, SongLink, SongRef
    from pipeline.process.song_store import InMemorySongLinkStore

    now = datetime(2026, 7, 1, tzinfo=UTC)
    store = InMemorySongLinkStore()
    for status, platform, url in (
        (LinkStatus.APPROVED, LinkPlatform.YOUTUBE, "https://youtu.be/ok"),
        (LinkStatus.REJECTED, LinkPlatform.SPOTIFY, "https://open.spotify.com/track/no"),
    ):
        store.upsert_link(
            SongLink(
                link_id=__import__("uuid").uuid4(),
                anime_id=_ANIME,
                song_key="op1",
                song_title="곡1",
                platform=platform,
                last_verified_at=now,
                verify_due_at=now,
                external_id="x",
                url=url,
                status=status,
            )
        )

    class _Catalog:
        def songs(self, anime_id):
            return [SongRef(anime_id=anime_id, song_key="op1", title="곡1", artist="가수", episode=2)]

    rows = _view_bridge(song_link_store=store, song_catalog=_Catalog()).song_links(_ANIME)
    assert [(r.song_key, r.artist, r.episode) for r in rows] == [("op1", "가수", 2)]
    assert rows[0].youtube_url == "https://youtu.be/ok"
    assert rows[0].spotify_url is None  # 반려 행은 게시 자산이 아니다


def test_song_links_are_empty_when_the_link_track_is_unwired() -> None:
    """링크 미배선은 빈 목록 — 프로젝션이 곡명만으로 fallback을 만들어 뷰는 그대로 산출된다."""
    assert _view_bridge().song_links(_ANIME) == []


# ── materialize → process `reading_summary`(block-summary 한정 쓰기) ──
def test_view_bridge_round_trips_a_block_summary() -> None:
    """블록요약 저장·조회 배선 — 생산·소비가 콘텐츠 버전을 볼 수 있어야 성립한다.

    조회 축이 작품 전량 읽기 하나인 이유는 소비자(무LLM 프리픽스)가 이미 그 목록을 읽기 때문이다 —
    단건 조회를 따로 두면 같은 물음에 답이 두 벌이 된다.
    """
    from pipeline.process.models import ReadingSummary, SummaryKind

    bridge = _view_bridge()
    bridge.write_block_summary(
        ReadingSummary(
            summary_key="block:7:timeline:n=5",
            anime_id=_ANIME,
            kind=SummaryKind.BLOCK,
            unit_id="n=5",
            boundary_n=5,
            text="compacted",
            source_delta_ids=("d1",),
            version="v-abc",
        )
    )

    (row,) = bridge.summaries(_ANIME)
    assert (row.summary_key, row.kind, row.version, row.text) == (
        "block:7:timeline:n=5", "block-summary", "v-abc", "compacted",
    )
    assert bridge.summaries(999) == []


def test_view_bridge_refuses_to_write_summary_kinds_it_does_not_own() -> None:
    """물질화가 시즌요약·recap을 덮는 경로를 표면에서 끊는다 — 소유 종류는 process다."""
    from pipeline.process.models import ReadingSummary, SummaryKind

    bridge = _view_bridge()
    with pytest.raises(ValueError, match="block-summary"):
        bridge.write_block_summary(
            ReadingSummary(
                summary_key="season:7:s1:n=5",
                anime_id=_ANIME,
                kind=SummaryKind.SEASON,
                unit_id="s1",
                boundary_n=5,
                text="시즌 요약",
            )
        )
# ── process → 비인물 수기 사전(0044 실 조회·등재 upsert·재물질화 알림) ──
def _process_bridge(**kw):
    from pipeline.extract.store import InMemoryDeltaStore
    from pipeline.store_bridge import ProcessRepositoryBridge, ProcessTables
    from registry.store import InMemoryRegistryStore

    tables = kw.pop("tables", None) or ProcessTables()
    bridge = ProcessRepositoryBridge(
        tables=tables,
        delta_store=InMemoryDeltaStore(),
        registry=kw.pop("registry", None) or InMemoryRegistryStore(),
        ordinals=lambda _a: [1, 2, 3],
        blocks=(),
        **kw,
    )
    return bridge, tables


def _glossary_entry(display_ko: str | None, **kw):
    from pipeline.process.models import GlossaryEntry, MatchStage, Provenance

    return GlossaryEntry(
        entity_id=kw.get("entity_id", "a:line"),
        anime_id=_ANIME,
        surface_en=kw.get("surface_en", "Grand Line"),
        is_person=False,
        provenance=kw.get("provenance", Provenance.EXACT_MATCH),
        match_stage=kw.get("match_stage", MatchStage.MANUAL_DICT),
        exposure_count=kw.get("exposure_count", 1),
        display_ko=display_ko,
        superseded_display_ko=kw.get("superseded", ()),
    )


def test_withdrawn_notations_carry_the_source_surface_with_the_notation() -> None:
    """무른 표기는 원어와 짝으로 나간다 — 원문이 그 원어를 부른 문장에서만 캐시 판정이 선다.

    표기 미확보 행과 원어 없는 행은 판정 재료가 못 되어 빠지고, 철회되지 않은 행은 당연히 안 실린다.
    """
    from dataclasses import replace

    from pipeline.store_bridge import ProcessTables

    at = datetime(2026, 10, 7, tzinfo=UTC)
    tables = ProcessTables(
        glossary=[
            replace(_glossary_entry("과", entity_id="a:division", surface_en="Division"), withdrawn_at=at),
            replace(_glossary_entry(None, entity_id="a:city", surface_en="City"), withdrawn_at=at),
            replace(_glossary_entry("급", entity_id="a:class", surface_en=""), withdrawn_at=at),
            _glossary_entry("공안", entity_id="a:public-safety", surface_en="Public Safety"),
        ]
    )

    assert _view_bridge(process=tables).withdrawn_notations(_ANIME) == frozenset({("Division", "과")})


def test_term_ko_sources_reads_the_registered_manual_dictionary() -> None:
    """수기 사전이 실 조회로 배선된다 — 종전엔 프로덕션이 빈 맵 2개를 항구 반환했다(실검수 25건 전량).

    ko.wikipedia 정확 키는 소스 정의가 스펙 미확정이라 빈 맵 유지(임의 진행 금지 — 범위 밖).
    """
    bridge, tables = _process_bridge()
    tables.register_manual_term(_ANIME, "Grand Line", "위대한 항로", actor_name="김검수")

    ko_wiki, manual = bridge.term_ko_sources(_ANIME)

    assert manual == {"grandline": "위대한 항로"}
    assert ko_wiki == {}


def test_manual_dictionary_key_converges_separator_variants_on_reregistration() -> None:
    # 정규화 표면이 키다(PG 생성 열 `surface_key`와 같은 축) — 분리자 변형이 별개 등재로 쌓이지 않는다.
    _bridge, tables = _process_bridge()
    tables.register_manual_term(_ANIME, "Red Line", "레드라인", actor_name="김검수")
    tables.register_manual_term(_ANIME, "Red-Line", "레드 라인", actor_name="김검수")  # 교정 = 재등록

    assert tables.manual_terms(_ANIME) == {"redline": "레드 라인"}


def test_manual_dictionary_rejects_a_surface_that_normalizes_to_nothing() -> None:
    # 정규화 결과가 빈 문자열인 표면(구두점뿐)은 어떤 표면과도 대조되지 않는 유령 등재다(0044 CHECK).
    _bridge, tables = _process_bridge()
    assert tables.register_manual_term(_ANIME, "· - .", "무의미", actor_name="김검수") is False
    assert tables.manual_terms(_ANIME) == {}


def test_term_ko_sources_drops_a_withdrawn_entry_while_the_row_survives() -> None:
    """철회가 소비까지 닿는다 — 사전은 계층 최우선이라 맵에 남으면 어떤 후속 판정으로도 안 밀린다.

    행 자체는 남는다(철회는 표시지 삭제가 아니다) — 어드민 읽기 표면이 「무엇을 물렀나」를 내야
    재등재 판단이 서기 때문이다.
    """
    bridge, tables = _process_bridge()
    tables.register_manual_term(_ANIME, "Grand Line", "위대한 항로", actor_name="김검수")

    assert tables.withdraw_manual_term(
        _ANIME, "Grand Line", actor_name="박검수", reason="오등재", at=_WITHDRAW_AT
    )

    _ko_wiki, manual = bridge.term_ko_sources(_ANIME)
    assert manual == {}
    assert [(r.surface_key, r.is_withdrawn) for r in tables.manual_term_rows(_ANIME)] == [
        ("grandline", True)
    ]


def test_reregistering_a_withdrawn_surface_puts_it_back_into_the_consumed_map() -> None:
    # 재등재가 곧 철회 해제다 — 별도 해제 표면 없이 사전 채널이 다시 열린다.
    bridge, tables = _process_bridge()
    tables.register_manual_term(_ANIME, "Grand Line", "위대한 항로", actor_name="김검수")
    tables.withdraw_manual_term(_ANIME, "Grand Line", actor_name="박검수", at=_WITHDRAW_AT)

    tables.register_manual_term(_ANIME, "Grand Line", "그랜드 라인", actor_name="김검수")

    _ko_wiki, manual = bridge.term_ko_sources(_ANIME)
    assert manual == {"grandline": "그랜드 라인"}


def test_withdrawing_an_entry_that_was_never_registered_reports_nothing_was_marked() -> None:
    # 생산자의 False가 「그런 등재가 없다」다 — 계약 표면이 그 결손을 명시 거부로 올린다.
    _bridge, tables = _process_bridge()
    assert (
        tables.withdraw_manual_term(_ANIME, "Grand Line", actor_name="김검수", at=_WITHDRAW_AT)
        is False
    )


def test_glossary_write_notifies_the_ledger_only_when_the_spelling_actually_changes() -> None:
    """표기 실 변경만 재물질화 트리거 — 멱등 재기록까지 알리면 매 잡 전량이 후보가 된다.

    알림이 아예 없으면 사전 등재가 다음 잡에서 표기를 갈아도 이미 물질화된 뷰에 옛 표기가 남는다
    (등재가 렌더에 닿지 않아 등록 채널이 반쪽이 된다).
    """
    notified: list[str] = []
    bridge, _tables = _process_bridge(glossary_change_sink=lambda e: notified.append(e.entity_id))

    bridge.write_glossary_entry(_glossary_entry("그랜드 라인"))
    bridge.write_glossary_entry(_glossary_entry("그랜드 라인"))  # 멱등 재기록 — 알림 없음
    bridge.write_glossary_entry(_glossary_entry("위대한 항로"))  # 표기 교체 — 알림
    bridge.write_glossary_entry(_glossary_entry("위대한 항로", superseded=("그랜드 라인",)))

    assert notified == ["a:line", "a:line", "a:line"]


def test_glossary_write_of_an_unresolved_spelling_is_not_a_trigger() -> None:
    # 표기 미확보(None) 신규 엔트리는 렌더 입력을 늘리지 않는다 — 음차 유지 뷰는 그대로다.
    notified: list[str] = []
    bridge, _tables = _process_bridge(glossary_change_sink=lambda e: notified.append(e.entity_id))

    bridge.write_glossary_entry(_glossary_entry(None))

    assert notified == []


def test_term_row_rides_the_gate_two_replacement_channel_on_the_ko_view_only() -> None:
    """: 용어 행이 생기면 기존 채널에 **자동 탑재**된다 — gate② 결정적 교체가 표기를 통일한다.

    저장 축이 열리기 전에는 「Grand Line」이 남은 렌더를 등재 표기로 바꿀 규칙이 아예 없어, 표기가
    번역 모델의 용어 준수에 달려 있었다(뷰마다 「위대한 항로」/「그랜드 라인」 요동의 기전).
    EN 뷰에는 KO 표기를 싣지 않는다(영문 본문 오염 차단 — 기존 규율 불변).
    """
    from pipeline.materialize.gates import enforce_term_consistency
    from pipeline.materialize.models import LANG_EN, LANG_KO
    from pipeline.store_bridge import ProcessTables

    tables = ProcessTables()
    tables.write_glossary_entry(
        _glossary_entry("위대한 항로", entity_id=f"{_ANIME}:term:grandline")
    )
    bridge = _view_bridge(process=tables)

    ko_rows = bridge.glossary(_ANIME, LANG_KO)
    fixed, replaced = enforce_term_consistency("그들은 Grand Line에 닿았다.", ko_rows)
    assert fixed == "그들은 위대한 항로에 닿았다."
    assert replaced == ["Grand Line"]

    en_rows = bridge.glossary(_ANIME, LANG_EN)
    kept, untouched = enforce_term_consistency("They reached the Grand Line.", en_rows)
    assert kept == "They reached the Grand Line."
    assert untouched == []


def test_term_row_superseded_spelling_also_rides_the_ko_replacement_channel() -> None:
    # 교정·사전 등재가 밀어낸 옛 KO 표기도 교체 대상이다(0034 채널 — 용어 행에도 같이 적용된다).
    from pipeline.materialize.gates import enforce_term_consistency
    from pipeline.materialize.models import LANG_KO
    from pipeline.store_bridge import ProcessTables

    tables = ProcessTables()
    tables.write_glossary_entry(
        _glossary_entry(
            "위대한 항로", entity_id=f"{_ANIME}:term:grandline", superseded=("그랜드 라인",)
        )
    )
    bridge = _view_bridge(process=tables)

    fixed, replaced = enforce_term_consistency(
        "그들은 그랜드 라인에 닿았다.", bridge.glossary(_ANIME, LANG_KO)
    )
    assert fixed == "그들은 위대한 항로에 닿았다."
    assert replaced == ["그랜드 라인"]


# ── 등재 철회(0121) — 표시가 소비까지 닿는가 ───────────────────────
def _withdrawn_tables():
    """등재 2행(철회 1 · 유효 1)을 든 생산자 스토어 — 소비 경로 단정의 공통 입력.

    철회 행은 실측 사고의 모양을 그대로 쓴다: 원작 문서가 이름 없는 인물을 부르는 서술구가 인물
    엔티티로 민팅돼 음차가 등재된 행이다(고쳐 쓸 표기가 없어 교정 채널로는 멈출 수 없는 부류).
    """
    from dataclasses import replace

    from pipeline.store_bridge import ProcessTables

    tables = ProcessTables()
    tables.write_glossary_entry(
        _glossary_entry("어 걸", entity_id="21:character:iso:d9d27", surface_en="a girl")
    )
    tables.write_glossary_entry(
        _glossary_entry("코비", entity_id="21:character:koby", surface_en="Koby")
    )
    stored = tables.glossary_entry_row(_ANIME, "21:character:iso:d9d27")
    tables.write_glossary_entry(
        replace(
            stored, withdrawn_at=_WITHDRAW_AT, withdrawn_by="김검수", withdraw_reason="이름이 아니다"
        )
    )
    return tables


def test_a_withdrawn_entry_leaves_the_view_input_channel_in_both_languages() -> None:
    """이 목록이 곧 강제 주입·gate② 교체·마스킹 표면의 입력이다 — 남으면 셋 다 그 표기를 계속 심는다."""
    from pipeline.materialize.models import LANG_EN, LANG_KO

    bridge = _view_bridge(process=_withdrawn_tables())

    assert [r.entity_id for r in bridge.glossary(_ANIME, LANG_KO)] == ["21:character:koby"]
    assert [r.entity_id for r in bridge.glossary(_ANIME, LANG_EN)] == ["21:character:koby"]


def test_a_withdrawn_surface_is_no_longer_replaced_by_gate_two() -> None:
    """철회 뒤 그 표면은 등재가 없는 자리로 돌아간다 — 결정적 교체가 걸리지 않고 원문이 남는다."""
    from pipeline.materialize.gates import enforce_term_consistency
    from pipeline.materialize.models import LANG_KO

    bridge = _view_bridge(process=_withdrawn_tables())

    kept, replaced = enforce_term_consistency(
        "Koby meets a girl.", bridge.glossary(_ANIME, LANG_KO)
    )
    assert kept == "코비 meets a girl."  # 살아 있는 등재만 교체된다
    assert replaced == ["Koby"]


def test_a_withdrawn_surface_flows_through_the_ordinary_translation_path() -> None:
    """등재가 사라지면 그 표면은 번역기가 낸 일반 표현으로 흐른다(「a girl」 → 「소녀」).

    등재가 살아 있는 동안에는 프롬프트에 「a girl => 어 걸」이 실려 번역이 그 음차를 강제받았다.
    """
    from pipeline.materialize.localize import Localizer
    from pipeline.materialize.models import BLOCK_WORLD_MEMO, LANG_KO

    from tests.support.materialize import FixtureLlm

    llm = FixtureLlm(table={"Koby meets a girl.": "코비는 소녀를 만난다."})
    bridge = _view_bridge(process=_withdrawn_tables())

    result = Localizer(llm, model="gemini-3.5-flash").localize_payload(
        {"text": "Koby meets a girl."},
        block=BLOCK_WORLD_MEMO,
        glossary_rows=bridge.glossary(_ANIME, LANG_KO),
    )

    assert result.payload["text"] == "코비는 소녀를 만난다."
    assert not any("a girl =>" in call for call in llm.calls)
    assert any("Koby => 코비" in call for call in llm.calls)


def test_the_resolved_display_name_treats_a_withdrawn_entry_as_unsecured() -> None:
    """소비 채널 중 이 자리만 판정을 모르면 철회된 표기가 뷰 본문에 그대로 남는다(원어 표면 유지)."""
    from pipeline.materialize.models import LANG_KO

    from tests.support.extract_builders import entity_name, entity_record

    bridge = _view_bridge(process=_withdrawn_tables())
    for entity_id, surface in (("21:character:iso:d9d27", "a girl"), ("21:character:koby", "Koby")):
        bridge.registry.upsert_entity(entity_record(entity_id, anime_id=_ANIME))
        bridge.registry.upsert_name(entity_name(entity_id, surface, 1))

    surfaces = {row.name_key: row.surface for row in bridge.entity_names(_ANIME, LANG_KO)}

    assert surfaces["21:character:iso:d9d27"] == "a girl"
    assert surfaces["21:character:koby"] == "코비"


def test_glossary_surface_links_skip_a_withdrawn_entry() -> None:
    """철회된 표기가 자막 표면을 계속 엔티티에 묶으면 마스킹·도입 회차 하향이 그 위에서 계속 돈다."""
    from pipeline.store_bridge import GlossarySurfaceLinks
    from registry.store import InMemoryRegistryStore

    from tests.support.extract_builders import entity_name, entity_record

    registry = InMemoryRegistryStore()
    for entity_id, surface in (("21:character:iso:d9d27", "a girl"), ("21:character:koby", "Koby")):
        registry.upsert_entity(entity_record(entity_id, anime_id=_ANIME))
        registry.upsert_name(entity_name(entity_id, surface, 1))

    links = GlossarySurfaceLinks(_withdrawn_tables(), registry)(make_spec(anime_id=_ANIME))

    assert [link.surface for link in links] == ["코비"]


def test_regeneration_never_clears_the_withdrawal_stamp() -> None:
    """산출 경로가 스탬프를 만지면 어드민 판정이 다음 잡 한 바퀴에 풀린다(실 어댑터 upsert와 같은 규율)."""
    from dataclasses import replace

    tables = _withdrawn_tables()
    stored = tables.glossary_entry_row(_ANIME, "21:character:iso:d9d27")

    tables.write_glossary_entry(replace(stored, display_ko="어 걸 재산출", withdrawn_at=None,
                                        withdrawn_by=None, withdraw_reason=None))

    again = tables.glossary_entry_row(_ANIME, "21:character:iso:d9d27")
    assert again.is_withdrawn
    assert (again.withdrawn_by, again.withdraw_reason) == ("김검수", "이름이 아니다")


# ── reveal 근거 두 축 + 정책 표면 위생 ────────────────────────
def test_reveal_evidence_skips_facts_without_a_name_surface() -> None:
    """표면이 빈 사실은 근거가 아니다 — 서술만 남은 회차는 하향 없이 계속 마스킹된다(과차단 방향)."""
    subtitle = InMemorySubtitleStore()
    seed_subtitle_fact(
        subtitle,
        _ANIME,
        2,
        "코비의 이름이 판명된다",
        fact_type=SubtitleFactType.NAME_REVEAL.value,
    )
    evidence = SubtitleRevealEvidence(subtitle, lambda _anime: [1, 2, 3])
    assert list(evidence(make_spec(anime_id=_ANIME))) == []


def test_reveal_evidence_counts_a_preview_fact_as_the_next_episode() -> None:
    """예고 대사는 다음 화 내용이라 이 회차 근거로 세면 미래 이름이 이 회차 뷰에서 열린다."""
    subtitle = InMemorySubtitleStore()
    seed_subtitle_fact(
        subtitle,
        _ANIME,
        3,
        "다음 회차 예고",
        fact_type=SubtitleFactType.NAME_REVEAL.value,
        name_surface="샹크스",
        is_preview=True,
    )
    evidence = SubtitleRevealEvidence(subtitle, lambda _anime: [1, 2, 3])
    result = list(evidence(make_spec(anime_id=_ANIME)))
    assert [(e.token, e.reveal_episode) for e in result] == [("샹크스", 4)]


def test_name_exposure_facts_promote_only_the_surface_field() -> None:
    """정책 표면 승격은 표면 필드만 — 서술 문자열이 정책 키가 되던 경로를 닫는다."""
    subtitle = InMemorySubtitleStore()
    seed_subtitle_fact(
        subtitle,
        _ANIME,
        2,
        "롤로노아 조로의 이름이 등장한다.",
        fact_type=SubtitleFactType.NAME_REVEAL.value,
        name_surface="롤로노아 조로",
    )
    seed_subtitle_fact(
        subtitle,
        _ANIME,
        3,
        "'로로노아 조로'가 등장하여 나미를 구출한다.",
        fact_type=SubtitleFactType.NAME_REVEAL.value,
    )
    bridge, _tables = _process_bridge(subtitle=subtitle)
    facts = bridge.name_exposure_facts(_ANIME)
    assert [(f.surface, f.episode) for f in facts] == [("롤로노아 조로", 2)]


def test_regenerated_facts_yield_policy_rows_without_sentence_keys_or_duplicates() -> None:
    """재발사 청소 입증 — 새 계약으로 재생성하면 문장형 표면·중복 행이 남지 않는다.

    실검수 실측은 한 작품 자막 출처 정책 행 56건 중 25건이 문장형 표면이고 같은 이름이 '이름'과
    '이름 노출' 두 행으로 갈려 있었다. 데이터 마이그레이션 없이 재생성만으로 그 상태가 사라지는지를
    본다(마이그레이션 불요 판단의 근거).
    """
    from pipeline.process.name_policy import build_policy

    subtitle = InMemorySubtitleStore()
    seed_subtitle_fact(
        subtitle,
        _ANIME,
        2,
        "코비의 이름이 판명된다",
        fact_type=SubtitleFactType.NAME_REVEAL.value,
        name_surface="코비",
    )
    seed_subtitle_fact(
        subtitle,
        _ANIME,
        3,
        "코비의 이름이 다시 불린다",
        fact_type=SubtitleFactType.NAME_REVEAL.value,
        name_surface="코비",
    )
    bridge, _tables = _process_bridge(subtitle=subtitle)
    rows = build_policy(_ANIME, entity_names=[], derive_facts=bridge.name_exposure_facts(_ANIME))
    assert [(r.surface, r.reveal_start) for r in rows] == [("코비", 2)]
    assert all(len(r.surface) <= 12 for r in rows)


def test_glossary_surface_links_bridge_ko_display_to_the_registry_display_name() -> None:
    """교차 스크립트 연결의 원천 — 글로서리 행이 이미 「이 엔티티의 영어 표시명 ↔ KO 표기」를 판정해 뒀다."""
    from pipeline.store_bridge import GlossarySurfaceLinks
    from registry.store import InMemoryRegistryStore

    from tests.support.extract_builders import entity_name, entity_record

    registry = InMemoryRegistryStore()
    registry.upsert_entity(entity_record("a:line", anime_id=_ANIME))
    registry.upsert_name(entity_name("a:line", "Grand Line", 3))
    bridge, tables = _process_bridge(registry=registry)
    tables.glossary.append(_glossary_entry("그랜드 라인", superseded=("위대한 항로",)))

    links = list(GlossarySurfaceLinks(bridge, registry)(make_spec(anime_id=_ANIME)))
    assert [(link.surface, link.display_name) for link in links] == [
        ("그랜드 라인", "Grand Line"),
        ("위대한 항로", "Grand Line"),
    ]


def test_glossary_surface_links_skip_entries_without_a_registry_display_name() -> None:
    """지목할 표시명 행이 없으면 연결도 없다 — 존재하지 않는 행을 내리는 링크는 만들지 않는다."""
    from pipeline.store_bridge import GlossarySurfaceLinks
    from registry.store import InMemoryRegistryStore

    registry = InMemoryRegistryStore()
    bridge, tables = _process_bridge(registry=registry)
    tables.glossary.append(_glossary_entry("그랜드 라인"))

    assert list(GlossarySurfaceLinks(bridge, registry)(make_spec(anime_id=_ANIME))) == []


def test_projection_context_falls_back_to_the_source_title_for_an_unknown_language() -> None:
    """미지 언어의 회차명 폴백 축은 원어(EN)다 — KO 표기 축은 ko 하나뿐이라 한국어 폴백은 오염이다.

    새 번역 언어는 자기 표기 열이 서기 전까지 원어 제목으로 나간다(범례 폴백과 같은 방향).
    """
    from pipeline.materialize.models import BLOCK_EPISODE_SUMMARY, ViewKey

    store = _collect_store()
    _meta_episode(store, 3, en="The Journey", ko="여정")
    bridge = _view_bridge(collect=store)
    ctx = bridge.projection_context(ViewKey(_ANIME, 3, "ja", BLOCK_EPISODE_SUMMARY))
    assert ctx.episode_title == "The Journey"


def test_term_leak_replacement_respects_word_boundaries() -> None:
    """원어 유출 교체는 어절 경계다 — 짧은 등재 표면이 긴 딴 낱말 안쪽을 깨지 않는다."""
    from pipeline.materialize.gates import enforce_term_consistency
    from pipeline.materialize.models import GlossaryRow

    rows = [
        GlossaryRow(
            entity_id="t-mi", anime_id=42, surface_en="Mi", display_ko="미",
            is_person=False, lang="ko",
        ),
        GlossaryRow(
            entity_id="t-tech", anime_id=42, surface_en="Jujutsu Tech", display_ko="주술고전",
            is_person=False, lang="ko",
        ),
    ]

    text, fixed = enforce_term_consistency("Mixed feelings at Jujutsu Tech.", rows)

    assert "Mixed" in text  # 「Mi」가 Mixed 안쪽을 갈아 끼우지 않는다
    assert "주술고전" in text and "Jujutsu Tech" not in text
    assert fixed == ["Jujutsu Tech"]


def test_a_single_letter_surface_is_not_replacement_material() -> None:
    """한 글자 표면은 경계가 있어도 우연 일치가 많다 — 교체 재료 미달."""
    from pipeline.materialize.gates import enforce_term_consistency
    from pipeline.materialize.models import GlossaryRow

    rows = [
        GlossaryRow(
            entity_id="t-a", anime_id=42, surface_en="A", display_ko="에이",
            is_person=False, lang="ko",
        )
    ]

    text, fixed = enforce_term_consistency("A quiet day.", rows)

    assert text == "A quiet day."
    assert fixed == []


def test_combined_name_surfaces_union_policy_surfaces_and_readings() -> None:
    """정책 표(이름 우주의 영속분)가 스캔 우주에 합류한다 — 로스터 표기·원어 병기까지 결정적 스캔.

    정책 표는 process(④)가 채우고 derive(②′)가 앞이라, 로스터 표기는 이 영속분 경유로만 스캔
    우주에 도달한다(온보딩 첫 잡은 수집 캐릭터 축만 — 근거가 늘기만 하는 방향).
    """
    from pipeline.collect.assets import CharacterName
    from pipeline.store_bridge import CombinedNameSurfaces, ProcessTables

    from pipeline.process import models as proc_models

    store = InMemoryCollectStore()
    store.put_character_name(
        _ANIME,
        CharacterName(entity_ref="c1", name_full="Eren Yeager", name_native=None, provenance=_PROV),
    )
    process = ProcessTables()
    process.write_name_policy(
        proc_models.NamePolicyRow(
            anime_id=_ANIME, name_key="갑주의 거인", surface="갑주의 거인", reveal_start=None,
            source=proc_models.NameSource.ROSTER, auto_activated=True,
            surfaces=("갑주의 거인", "Armored Titan"), readings=("鎧の巨人",),
        )
    )

    surfaces = CombinedNameSurfaces(store, process).known_name_surfaces(_ANIME)

    assert "Eren Yeager" in surfaces  # 수집 캐릭터 축 유지
    assert "갑주의 거인" in surfaces and "Armored Titan" in surfaces  # 정책 다표면
    assert "鎧の巨人" in surfaces  # 원어 병기 — 자막(원어)과 만나는 축


def test_retired_rules_ignore_title_only_aliases_and_accept_attested_spelling_pairs() -> None:
    """정당한 원어 표면은 성까지 부른 이름이다. 칭호만 붙은 별칭(「Captain Levi」)을 넣으면 원문 「Captain
    Levi」의 번역 「리바이 아커만 병장」이 옛 표기 판정을 비껴간다. 원문은 위키 철자(「Zeke Jaeger」)로
    부르므로 목록이 증언하는 철자 쌍(Yeager↔Jaeger — 에렌의 별칭)으로 넓힌다."""
    from pipeline.collect.assets import CharacterCast
    from pipeline.process.models import GlossaryEntry, MatchStage
    from pipeline.process.models import Provenance as GlossaryProvenance
    from pipeline.store_bridge import ProcessTables

    def _cast(ref: str, full: str, alt=(), spoiler=()) -> CharacterCast:
        return CharacterCast(
            entity_ref=f"{_ANIME}:character:{ref}",
            name_full=full,
            name_native=None,
            role="MAIN",
            alt_names=tuple(alt),
            alt_spoiler_names=tuple(spoiler),
            provenance=Provenance(source="anilist", revision="r1"),
        )

    def _person(slug: str, surface: str, display: str, retired: str) -> GlossaryEntry:
        return GlossaryEntry(
            entity_id=f"{_ANIME}:character:{slug}",
            anime_id=_ANIME,
            surface_en=surface,
            is_person=True,
            provenance=GlossaryProvenance.EXACT_MATCH,
            match_stage=MatchStage.EXACT_KEY,
            exposure_count=1,
            display_ko=display,
            retired_display_ko=(retired,),
        )

    collect = _collect_store()
    collect.put_character_cast(
        _ANIME, _cast("levi", "Levi", ("Captain Levi", "Levi Heichou"), ("Levi Ackerman",))
    )
    collect.put_character_cast(_ANIME, _cast("zeke", "Zeke", (), ("Zeke Yeager",)))
    collect.put_character_cast(_ANIME, _cast("eren", "Eren Yeager", ("Eren Jaeger",)))
    tables = ProcessTables()
    tables.write_glossary_entry(_person("levi", "Levi", "리바이", "리바이 아커만"))
    tables.write_glossary_entry(_person("zeke", "Zeke", "지크", "지크 예거"))

    rules = {r.surface_en: r for r in _view_bridge(collect=collect, process=tables).retired_notations(_ANIME)}

    assert "Captain Levi" not in rules["Levi"].legit_en
    assert "Levi Heichou" not in rules["Levi"].legit_en  # 직함 호칭(병장)도 칭호다
    assert "Levi Ackerman" in rules["Levi"].legit_en
    assert "zeke jaeger" in rules["Zeke"].legit_en
    assert rules["Levi"].current_ko == "리바이"


# ── extract → materialize(본문 속 줄 번호 표기) ──────────────────────────
def test_materialize_reads_a_stored_fact_without_inline_line_markers_and_keeps_its_ids() -> None:
    """파서가 표기를 걷기 전에 저장된 사실(append-only라 고칠 수 없다)도 물질화 읽기 표면에서 지운 본문으로
    읽힌다. delta id·인용 줄은 저장값 그대로이고, 표기 없는 사실의 payload는 저장값과 같다(뷰 해시 불변)."""
    from pipeline.extract.delta import DeltaFact, LineCitation
    from pipeline.extract.vocab import Block, DeltaKind
    from pipeline.scoring_bridge import payload_text
    from pipeline.store_bridge import delta_id_for

    def _board(scope: str, detail: str) -> dict:
        return {
            "scope": scope,
            "columns": {"fact": [{"title": scope, "detail": detail}], "evidence": [], "suspicion": []},
        }

    marked = _board("Guardians", "They answer to Yuru rather than Dera (line 4).")
    clean = _board("Twins", "Yuru and Asa are twins (the elder first).")
    bridge = _view_bridge(blocks=(Block.DEDUCTION_BOARD,))
    version = bridge.delta_store.append_version(
        anime_id=_ANIME,
        episode_ordinal=2,
        block=Block.DEDUCTION_BOARD,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[
            DeltaFact(Block.DEDUCTION_BOARD, DeltaKind.NEW, "7:board:guardians", marked, (LineCitation(4),)),
            DeltaFact(Block.DEDUCTION_BOARD, DeltaKind.NEW, "7:board:twins", clean, (LineCitation(1),)),
        ],
    )

    records = {r.raw_fold_key: r for r in bridge.active_deltas(_ANIME, Block.DEDUCTION_BOARD.value)}

    guardians = records["7:board:guardians"]
    assert guardians.payload == _board("Guardians", "They answer to Yuru rather than Dera.")
    assert guardians.text == payload_text(guardians.payload)
    assert guardians.citation_lines == (4,)
    assert guardians.delta_id == delta_id_for(
        _ANIME, 2, Block.DEDUCTION_BOARD.value, "7:board:guardians", version.body_hash
    )
    assert records["7:board:twins"].payload == clean
    assert records["7:board:twins"].text == payload_text(clean)
    # 저장 행은 그대로다(append-only — 읽기 표면만 지운다).
    stored = bridge.delta_store.active_version(_ANIME, 2, Block.DEDUCTION_BOARD).facts[0]
    assert stored.payload["columns"]["fact"][0]["detail"].endswith("(line 4).")


def test_process_reads_a_stored_fact_without_inline_line_markers_and_keeps_its_id() -> None:
    """시즌 요약·글로서리 스윕이 보는 process 읽기 표면도 같은 규율 — 저장된 사실의 줄 번호 표기가
    롤링·압축 LLM 입력과 스캔 리프로 새지 않는다. delta id는 저장 본문 해시 그대로, 표기 없는 사실의
    text는 종전과 같다."""
    from pipeline.extract.delta import DeltaFact, LineCitation
    from pipeline.extract.store import InMemoryDeltaStore
    from pipeline.extract.vocab import Block, DeltaKind
    from pipeline.scoring_bridge import payload_text
    from pipeline.store_bridge import ProcessRepositoryBridge, ProcessTables, delta_id_for
    from registry.store import InMemoryRegistryStore

    marked = {
        "summaryBase": [{"title": "Standoff", "description": "Gabby's group killed the villagers (line 7)."}]
    }
    clean = {"summaryBase": [{"title": "Escape", "description": "Dera and Hana escape by automobile."}]}
    store = InMemoryDeltaStore()
    version = store.append_version(
        anime_id=_ANIME,
        episode_ordinal=2,
        block=Block.EPISODE_SUMMARY,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[
            DeltaFact(Block.EPISODE_SUMMARY, DeltaKind.NEW, "7:summary:standoff", marked, (LineCitation(7),)),
            DeltaFact(Block.EPISODE_SUMMARY, DeltaKind.NEW, "7:summary:escape", clean, (LineCitation(9),)),
        ],
    )
    bridge = ProcessRepositoryBridge(
        tables=ProcessTables(),
        delta_store=store,
        registry=InMemoryRegistryStore(),
        ordinals=lambda _a: [2],
        blocks=(Block.EPISODE_SUMMARY,),
    )

    records = bridge.active_deltas(_ANIME)
    by_id = {r.delta_id: r for r in records}
    block = Block.EPISODE_SUMMARY.value
    standoff = by_id[delta_id_for(_ANIME, 2, block, "7:summary:standoff", version.body_hash)]
    escape = by_id[delta_id_for(_ANIME, 2, block, "7:summary:escape", version.body_hash)]

    assert "(line" not in standoff.text
    assert "killed the villagers." in standoff.text
    assert all("(line" not in leaf for leaf in standoff.text_leaves)
    assert escape.text == payload_text(clean)
