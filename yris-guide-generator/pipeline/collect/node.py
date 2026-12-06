"""collect 노드 — `Node` 인터페이스(plan/run/exists/verdict) 구현.

러너는 이 노드를 인터페이스로만 안다. collect는 결정론 노드(LLM 0)로 종료 조건이 **차단형**이다
(회차 갭 0 + 빈-plot 비율 < 임계 — DAG ① 수집).

⚠️ **회차 스코프 단위의 `coords["n"] = <통산 회차 int>`는 계약**(nodes.Unit)이다 — 러너가
collect 단위의 `coords["n"]`로 실효 구간→증분 시작점을 산출한다. 생략·개명하면 증분이 무증상 파손된다.

plan은 작품 단위 준비(discover→axis→filler 스탬프→profile→assets)를 idempotent하게 수행하고 회차별
단위를 낸다. run은 회차별 살균·source_chunk 쓰기·수집 상태 기록. verdict는 갭·빈-plot 판정.
"""

from __future__ import annotations

from collections.abc import Callable, Iterable, Sequence
from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING, Protocol

from adapters.base import AXIS_AUTHORITY, AdapterError, Provenance, resolve_active
from adapters.fandom import FandomAdapter
from observability.trace import MarkerKind
from orchestration.block_prereq import MUSIC_SOURCE_EPISODE_INFOBOX, normalize_music_source
from orchestration.hashing import input_hash, unit_key
from orchestration.job import EpisodeRange
from orchestration.nodes import (
    NodeContext,
    RangeNarrowing,
    RunResult,
    TerminationCharacter,
    Unit,
    Verdict,
)

from pipeline.collect import airing as airing_mod
from pipeline.collect import assets as assets_mod
from pipeline.collect import axis as axis_mod
from pipeline.collect import filler as filler_mod
from pipeline.collect import leading_zero as leading_zero_mod
from pipeline.collect import meta as meta_mod
from pipeline.collect import music as music_mod
from pipeline.collect import plot_basis as plot_basis_mod
from pipeline.collect import season_fill as season_fill_mod
from pipeline.collect import series_select as series_mod
from pipeline.collect import state as state_mod
from pipeline.collect import thin_skip as thin_skip_mod
from pipeline.collect.profile import WikiProfile, merge_profile
from pipeline.collect.sanitize import sanitize
from pipeline.collect.settings import CollectSettings
from pipeline.collect.store import (
    CHANNEL_MANUAL,
    ChunkWriteOutcome,
    CollectionStatus,
    InMemoryCollectStore,
    SourceChunk,
    SourceMapping,
)
from pipeline.collect.types import AxisEntry, AxisResult, DiscoveredPage, ExcludedPage

if TYPE_CHECKING:
    from adapters.anilist import AniListAdapter, AniListSeasonMedia
    from adapters.tmdb import TmdbAdapter
    from orchestration.job import JobSpec

    from pipeline.subtitle.ports import MappingCandidate

NODE_ID = "collect"

# `episode_source_mapping.source_id` 값(Fandom 아님 — 매핑 경유. 큐 뷰·확정 명령의 `source`와 같은 축).
TMDB_SOURCE = "tmdb"


def _count_by_reason(excluded: tuple[ExcludedPage, ...]) -> dict[str, int]:
    """축 제외 목록을 사유별 건수로 접는다(verdict 관측용 — 목록 전량은 저장소가 갖는다)."""
    counts: dict[str, int] = {}
    for page in excluded:
        counts[page.reason] = counts.get(page.reason, 0) + 1
    return counts


class _SeasonMediaOnce:
    """등록 시즌별 AniList 회차 수·시작일 — 준비 한 번에 많아야 한 번 묻는다(작품 선택·시즌 채움 공용).

    둘 다 필요할 때만 묻는다: 한 위키 한 작품이고 위키가 시즌을 준 작품(운영 대부분)은 질의 0이다.
    위키 0화를 AniList가 1화로 센 항목은 그 한 화를 빼고 돌려준다(`leading_zero` 모듈 문면) — 작품 선택·시즌
    채움·방영 중 경로가 같은 값을 본다.
    """

    def __init__(self, anilist: AniListAdapter | None, pages: Sequence[DiscoveredPage] = ()) -> None:
        self._anilist = anilist
        self._pages = tuple(pages)
        self._media: list[AniListSeasonMedia] | None = None
        self.leading_zero: tuple[leading_zero_mod.LeadingZero, ...] = ()

    def get(self) -> list[AniListSeasonMedia]:
        if self._anilist is None:
            return []
        if self._media is None:
            self._media, self.leading_zero = leading_zero_mod.discount(
                self._anilist.fetch_season_media(), self._pages
            )
        return self._media

    @property
    def asked(self) -> bool:
        """이번 준비가 이미 물었는가 — 다시 읽어도 질의가 늘지 않는다."""
        return self._media is not None


@dataclass(frozen=True)
class _ThinSkipMemo:
    """한 잡·한 요청 구간의 위키 줄거리 부실 판정과 그때 읽은 추출 이력.

    추출 이력을 판정과 같이 묶어 두는 이유: 빈-plot 게이트가 같은 잡에서 「이미 만든 회차」를 다시 가를 때
    계획이 본 것과 같은 집합을 봐야 한다(추출은 수집 뒤라 한 잡 안에서 바뀌지 않지만 다시 묻지 않는다).
    """

    key: tuple[object, EpisodeRange]  # (잡, 요청 구간)
    skip: thin_skip_mod.ThinPlotSkip | None
    extracted: frozenset[int]


class SubtitleListing(Protocol):
    """자막 소스의 파일 목록 조회(메타데이터만) — 시즌 채움의 파일명 대조 재료."""

    def list_mappings(self, anime_id: int) -> Sequence[MappingCandidate]: ...


@dataclass
class CollectAdapters:
    """collect 노드가 쓰는 소스 어댑터 묶음(주입 — 테스트는 픽스처 트랜스포트 어댑터)."""

    fandom: FandomAdapter
    tmdb: TmdbAdapter | None = None
    anilist: AniListAdapter | None = None
    # 자막 파일 목록(선택) — 시즌 없는 위키에 AniList 회차 수로 시즌을 채울 때만 읽는다. 채운 경계가
    # 자막 파일명의 시즌 표기와 맞는지 보는 재료다. 자막 매핑 단계도 같은 목록을 다시 받지만, 그때는
    # 축이 이미 적재된 뒤라 틀린 경계를 되돌릴 수 없다.
    subtitle: SubtitleListing | None = None


@dataclass
class CollectNode:
    """수집 노드 — 결정론·차단형 종료 조건(회차 갭 0 + 빈-plot < 임계)."""

    node_id: str = NODE_ID
    adapters: CollectAdapters = field(default=None)  # type: ignore[assignment]
    store: InMemoryCollectStore = field(default_factory=InMemoryCollectStore)
    image_store: assets_mod.ImageStore = field(default_factory=assets_mod.LocalImageStore)
    settings: CollectSettings = field(default_factory=CollectSettings)
    # 실효 회차 수 통지(선택) — plan이 실효 범위를 못 박는 순간 그 수를 조립 루트에 알린다.
    # 소비처는 콜 예산 상향이다(범위 미지정·열린 끝 발주의 예산이 기본값에 멈추는 결손의 해소).
    # 이 노드가 쏘는 이유는 실효 범위의 유일한 소유자가 여기라서다 — 다른 곳에서 다시 세면 갈린다.
    rescale_call_budget: Callable[[int], None] | None = None
    # 이미 추출된 회차 공급(선택 — 작품 → 통산). 두 규칙이 「이미 추출된 회차」를 같은 집합으로 본다:
    # 자막 사용이 꺼진 작품의 위키 줄거리 부실 건너뛰기는 그 회차를 재지 않고(운영 재발주에서 이미 만든
    # 회차가 분량 기준으로 실효 범위에서 사라지지 않게), 자막 사용 작품의 줄거리 원천 판정은 그 회차를
    # 위키 원천으로 고정한다(자막 사용을 나중에 켠 작품에서 앞 회차가 자막 원천이 되면 그 delta와 하류
    # 근거가 갈린다). 미주입 = 추출 이력 없음(픽스처 경로). 추출은 수집 뒤라 한 잡 안에서는 바뀌지 않는다.
    extracted_episodes: Callable[[int], Iterable[int]] | None = None
    _axis_results: dict[int, AxisResult] = field(default_factory=dict, init=False)
    _current_anime_id: int | None = field(default=None, init=False)  # exists의 작품 컨텍스트
    # 잡 실효 범위(작품 → 그 범위에 든 축 회차). 러너가 잡 종료 시 기록하는 `effective_range`와
    # **같은 산식**이다(`increment.effective_range_from_units` = plan 단위의 min·max, plan은 아래와
    # 같은 술어로 단위를 낸다). 실효 범위는 잡 종료 시점 값이라 준비 단계에서는 읽을 수 없어, 여기서
    # 같은 술어로 미리 산출해 수집·산출 전반에 전파한다.
    _scope: dict[int, tuple[int, ...]] = field(default_factory=dict, init=False)
    _scope_stats: dict[int, dict[str, object]] = field(default_factory=dict, init=False)
    # 음악 카탈로그 관측 마커(작품 → (사유, 대상)). 관측 싱크는 노드 밖(러너 컨텍스트)이라 준비 단계는
    # 사실만 남기고 마킹은 단위 실행이 한다(prepare가 ctx를 받지 않는 기존 형태 유지).
    _music_markers: dict[int, tuple[tuple[str, str], ...]] = field(default_factory=dict, init=False)
    # 시즌 채움 판정(작품 → 판정). 멈춤 판정은 verdict가 읽어 수집을 세운다 — 준비 단계는 ctx가 없어
    # 마커를 못 올리고, 종료 조건이 이 노드의 유일한 차단 통로다(갭·축 축소와 같은 자리).
    _season_fill: dict[int, season_fill_mod.SeasonFill] = field(default_factory=dict, init=False)
    # 작품 선택 판정(작품 → 판정) — 한 위키에 여러 작품이 같은 번호를 쓸 때. 멈춤이면 축을 비우고
    # verdict가 수집을 세운다(시즌 채움 멈춤과 같은 통로).
    _series_selection: dict[int, series_mod.SeriesSelection] = field(default_factory=dict, init=False)
    # 위키 줄거리 부실 건너뛰기(작품 → 판정 기록). 판정은 위키 줄거리를 읽으므로 같은 잡·같은 구간이면
    # 준비와 계획이 한 번만 잰다. 키에 구간을 싣는 이유: 한 프로세스가 같은 잡 명세의 구간만 바꿔 다시
    # 계획하는 경로(테스트·명령 편입)에서 앞 구간의 판정을 재사용하면 안 된다.
    _thin_skips: dict[int, _ThinSkipMemo] = field(default_factory=dict, init=False)
    # 방영 중 경로 판정(작품 → 판정) — 이 경로가 끼어든 작품만 남는다. 멈춤이면 축을 비우고 verdict가
    # 수집을 세운다(작품 선택 멈춤과 같은 통로).
    _airing: dict[int, airing_mod.AiringAxis] = field(default_factory=dict, init=False)
    # 직전 준비가 읽은 등록 AniList 항목(작품 → 묻기 한 번 묶음) — 위키 0화를 뺀 항목을 verdict 상세에 싣는다.
    _season_media: dict[int, _SeasonMediaOnce] = field(default_factory=dict, init=False)

    # ── 작품 단위 준비(idempotent) ──────────────────────────────────
    def prepare(self, job: JobSpec) -> AxisResult:
        """discover→axis→필러 스탬프→profile 병합→titles/tmdb→캐릭터 이미지·이름→작품·회차 메타. idempotent.

        축 3튜플·필러 스탬프·프로파일·자산·메타를 collect 소유 테이블에 영속하고 정규화 축을 반환한다.

        **축은 전 회차, 산출은 실효 범위**다. 축(3튜플·갭 판정)은 작품 전체를 봐야 통산 연속성을
        잴 수 있어 전량 정규화하지만, 회차 메타·제목 자산·매핑 큐·곡 자산은 잡이 실제로 수집하는 회차
        것만 영속한다 — 1화를 요청한 잡이 1,173행을 적재하던 것이 이번 결함이다.
        """
        self._thin_skips.pop(job.anime_id, None)
        result = self._resolve_axis(job)
        if not result.entries:
            return self._hold_on_empty_axis(job, result)

        # 필러 2채널 → 목록 + 축 스탬프(캐논성 판정에 LLM·season 미사용).
        signals = filler_mod.ChannelSignals(
            category=self.adapters.fandom.filler_category_ordinals(),
            infobox=self.adapters.fandom.filler_infobox_ordinals(),
        )
        all_ordinals = [e.ordinal for e in result.entries]
        # 큐 신호 ⑴⑵(불일치·한쪽만)는 2채널로 산출. ⑶ 방영중 태깅 지연 의심은 `airing_ordinals`가
        # 필요하나 그 유입 채널이 현재 소비 계약에 없다 — "방영 중" 판정은 yris_core.anime 완결 여부
        # 종속(NFR-3로 collect 미접근)이고 RunTask 파라미터·onboarding_config 노출 표면에도
        # 없다. build_filler_list는 `airing_ordinals`를 받는 자리를 열어 뒀고(⑶ 산출 준비 완료),
        # 유입 채널 확정 시 여기서 주입한다. [통합 시 치환 — airing status 유입 경로 미확정, 보고 사항]
        filler_list = filler_mod.build_filler_list(all_ordinals, signals)
        stamped = filler_mod.stamp_axis(result.entries, filler_list)
        result = AxisResult(
            entries=stamped,
            excluded=result.excluded,
            season_fallback_ordinals=result.season_fallback_ordinals,
            gaps=result.gaps,
            ordinals_by_season=result.ordinals_by_season,
        )

        self.store.put_axis(job.anime_id, result.entries)
        self.store.put_axis_exclusions(job.anime_id, result.excluded)
        # 특별편 소급 정리 — 이전 잡이 통산 0번을 축에 올려 뒀으면 그 좌표의 산출을 전부 지운다.
        # 제외 규칙만으로는 기존 오염 행이 남아 시즌 파생을 계속 한 칸씩 민다(재수집 upsert가 못 덮는다).
        for page in result.excluded:
            if page.ordinal is not None:
                self.store.purge_episode(job.anime_id, page.ordinal)
        self.store.put_filler_list(job.anime_id, filler_list)

        # 프로파일 학습·병합(사람 검수분 보호 — 재수집이 파괴 못 함). 실효 범위 산출보다 앞이다 — 줄거리
        # 부실 판정이 회차 단위 수집과 **같은 헤딩 후보**로 줄거리를 읽어야 두 곳이 같은 글을 본다.
        learned = self.adapters.fandom.learn_profile()
        merged = merge_profile(
            self.store.get_profile(job.anime_id), learned.headings, anime_id=job.anime_id
        )
        self.store.put_profile(merged)

        scoped, out_of_scope = self._scope_for(job, result)
        self._scope[job.anime_id] = tuple(e.ordinal for e in scoped)

        tmdb_titles, contested, mapping_stats = self._collect_assets(job, scoped, out_of_scope)
        self._collect_meta(job, scoped, tmdb_titles, contested=contested)
        self._collect_music_catalog(job, merged, result, scoped)
        self._scope_stats[job.anime_id] = {
            "axis_total": len(result.entries),
            "scoped": len(scoped),
            "scope_start": scoped[0].ordinal if scoped else None,
            "scope_end": scoped[-1].ordinal if scoped else None,
            "axis_excluded": _count_by_reason(result.excluded),
            **{k: v for k, v in mapping_stats.items() if k != "queried"},
        }
        self._axis_results[job.anime_id] = result
        self._current_anime_id = job.anime_id
        return result

    def _resolve_axis(self, job: JobSpec) -> AxisResult:
        """이번 잡의 회차 축 — 발견→작품 선택→정규화, 그다음 방영 중 경로(열거 축·꼬리) 또는 시즌 채움.

        멈춤 판정(작품 선택·방영 중 경로)이면 회차 없는 축을 돌려준다 — 호출측이 저장된 산출을 건드리지 않고
        돌아간다(빈 축과 같은 통로).
        """
        self._airing.pop(job.anime_id, None)
        stored = self.store.get_axis(job.anime_id)
        rule = airing_mod.stored_rule(stored)
        pages = self.adapters.fandom.discover_episodes()
        season_media = _SeasonMediaOnce(self.adapters.anilist, pages)
        self._season_media[job.anime_id] = season_media
        pages, selection = self._select_series(pages, season_media)
        self._series_selection[job.anime_id] = selection
        result = axis_mod.normalize_axis(pages)
        if selection.blocked and rule == airing_mod.AXIS_RULE_AIRING:
            # 꼬리 표지 작품인데 이번 잡에 작품 선택이 막혔다 — 위키 축이 비어 꼬리를 세우면 저장된 문서 행을
            # 문서 없는 행으로 덮는다. 아무것도 쓰지 않고 멈춘다(작품 선택 멈춤과 같은 통로).
            return AxisResult(entries=(), excluded=result.excluded)
        airing = self._enumerated_axis(result, selection, season_media, rule=rule, stored=stored)
        date_signal_only = not stored and not selection.blocked
        if (
            airing is not None
            and airing.applied
            and date_signal_only
            and not airing.assigned
            and not airing_mod.wiki_ends_before(result.entries, airing_mod.earliest_start(season_media.get()))
        ):
            # 날짜 신호 하나로 들어온 처음 온보딩인데 열거 축에 붙은 위키 문서가 하나도 없고, 위키가 등록 창
            # 앞에서 끝나지도 않았다(선행 공개로 회차마다 이른 위키 등) — 위키 문서를 통째로 무시한 문서 없는
            # 열거 축을 세우지 않는다(아래에서 종전 경로로 돌아가거나 멈춘다). 위키 문서가 전부 창보다 이르면
            # 위키가 새 부를 아직 안 만든 것이라 문서 없는 열거 축을 둔다. 작품 선택이 막혀 들어온 경우는
            # 종전 경로도 막혔으니 문서 없는 열거 축이 유일한 길이다.
            airing = replace(
                airing,
                status=airing_mod.STATUS_BLOCKED,
                reason=airing_mod.REASON_NO_PAGES,
                result=None,
                assigned=(),
                docless=(),
            )
        abandoned = None
        if (
            airing is not None
            and airing.blocked
            and not stored
            and not selection.blocked
            and not airing_mod.wiki_has_unregistered_seasons(result.entries, self.settings.registered_seasons)
        ):
            # 위키 1화가 이르다는 날짜 신호 하나로 들어왔다가 열거가 멈췄다(선행 상영 등) — 종전 경로는 막히지
            # 않았고 위키 시즌도 전부 등록에 있으니 그 결과로 돌아간다. 멈춘 사유는 판정 상세에만 남긴다.
            # 위키에 등록에 없는 시즌이 있으면 돌아가지 않는다 — 앞 부까지 센 위키 축(통산 191화·시즌 6 꼴)이
            # 그대로 온보딩되고, 그 뒤로는 표지가 없어 영영 종전 경로가 된다.
            abandoned = airing_mod.abandoned(airing)
            airing = None
        if airing is None:
            # 꼬리가 서면 좌표는 등록 열거에서 온다 — 종전 시즌 채움(과 저장 시즌 보존 대조)을 타지 않는다.
            tail = self._airing_tail(result, season_media, rule=rule, stored=stored)
            if tail is not None and tail.result is not None:
                airing = tail
                self._season_fill[job.anime_id] = season_fill_mod.NOT_NEEDED
            else:
                if result.entries:
                    result, fill = self._fill_seasons(job, result, season_media)
                    self._season_fill[job.anime_id] = fill
                airing = tail if tail is not None else abandoned
        else:
            self._season_fill[job.anime_id] = season_fill_mod.NOT_NEEDED
        if airing is None:
            return result
        airing = self._guard_coordinates(airing, stored)
        self._airing[job.anime_id] = airing
        if airing.blocked:
            return AxisResult(entries=(), excluded=result.excluded)
        return airing.result if airing.result is not None else result

    def _hold_on_empty_axis(self, job: JobSpec, result: AxisResult) -> AxisResult:
        """빈 축 — 저장된 수집 산출을 하나도 건드리지 않고 돌아간다(verdict가 빈 축으로 수집을 세운다).

        빈 축은 이 런이 스스로 풀 수 없는 상태다(작품 선택 멈춤·발견 0·전량 제외). 그대로 적재 단계를
        지나면 집합 교체형 쓰기(축 제외 목록·필러 목록·곡 미해석 줄)가 앞 잡의 기록을 빈 집합으로 덮고,
        곡 표는 빈 축에 대조돼 전 곡이 미해석 줄로 앉는다. 다음 정상 잡이 되돌리긴 하지만 그 사이 어드민이
        보는 기록이 거짓이다. 무엇이 왜 빠졌는지는 verdict 상세(제외 사유별 건수·일부 문서명·작품 선택
        판정)에 남는다.
        """
        self._season_fill[job.anime_id] = season_fill_mod.NOT_NEEDED
        self._music_markers.pop(job.anime_id, None)
        self._scope[job.anime_id] = ()
        self._scope_stats[job.anime_id] = {
            "axis_total": 0,
            "scoped": 0,
            "scope_start": None,
            "scope_end": None,
            "axis_excluded": _count_by_reason(result.excluded),
            "axis_excluded_sample": [[page.title, page.reason] for page in result.excluded[:5]],
        }
        self._axis_results[job.anime_id] = result
        self._current_anime_id = job.anime_id
        return result

    def _select_series(
        self, pages: list[DiscoveredPage], season_media: _SeasonMediaOnce
    ) -> tuple[list[DiscoveredPage], series_mod.SeriesSelection]:
        """한 위키에 여러 작품이 같은 번호를 쓰면 등록 작품의 문서만 남긴다(맞는 작품이 하나일 때만).

        끼어드는 조건·고르는 규칙·조용히 틀릴 수 없는 이유는 `series_select` 모듈 문면. 고르면 전송의
        회차↔문서 대응도 그 작품으로 좁힌다 — 줄거리·회차곡·필러·프로파일 채널은 번호로 문서를 찾기
        때문에 축만 좁히면 같은 번호의 남의 문서를 집는다. 못 고르면 빈 축으로 두고(남의 줄거리를 한 줄도
        받지 않는다) verdict가 수집을 세운다.
        """
        if not series_mod.needs_selection(pages):
            return pages, series_mod.NOT_NEEDED
        if self.adapters.anilist is None:
            selection = series_mod.unwired()
        else:
            selection = series_mod.select_series(pages, season_media.get())
        kept = list(selection.pages) if selection.status == series_mod.STATUS_APPLIED else []
        self.adapters.fandom.restrict_discovery(kept)
        return kept, selection

    def series_selection(self, anime_id: int) -> series_mod.SeriesSelection | None:
        """직전 준비의 작품 선택 판정(준비 전이면 None) — 관측·수동 점검이 읽는다."""
        return self._series_selection.get(anime_id)

    def _enumerated_axis(
        self,
        result: AxisResult,
        selection: series_mod.SeriesSelection,
        season_media: _SeasonMediaOnce,
        *,
        rule: str | None,
        stored: Sequence[AxisEntry],
    ) -> airing_mod.AiringAxis | None:
        """등록 열거 축(None이면 이 경로가 아니다) — 켜지는 때·멈추는 조건은 `airing` 모듈 문면.

        세우면 전송의 회차↔문서 대응을 다시 매긴 번호로 정한다 — 줄거리·회차곡·필러·프로파일 채널은 번호로
        문서를 찾으므로, 위키 번호를 두면 다시 매긴 1화 자리에서 앞 부의 1화 문서를 집는다. 열거 표지 작품인데
        이번 잡이 열거를 못 하면(AniList 방영분 모름 등) 저장된 축을 그대로 쓴다 — 새 방영분만 붙지 않는다.
        """
        sticky = rule == airing_mod.AXIS_RULE_ENUMERATED
        if not sticky and not (
            not stored and rule is None and self._wiki_holds_earlier_parts(result, selection, season_media)
        ):
            return None
        planned = self._plan_enumerated_axis(season_media, stored)
        if planned.blocked and sticky and planned.reason in airing_mod.ENUMERATION_UNAVAILABLE:
            planned = airing_mod.stored_enumerated_axis(stored, reason=planned.reason, detail=planned.detail)
        if planned.result is not None:
            self.adapters.fandom.assign_episodes(planned.assigned)
        return planned

    def _plan_enumerated_axis(
        self, season_media: _SeasonMediaOnce, stored: Sequence[AxisEntry]
    ) -> airing_mod.AiringAxis:
        """열거 축 — 처음 온보딩이면 위키가 열거와 깔끔하게 맞을 때만 서고, 표지 작품은 맞는 문서만 붙는다."""
        rule = airing_mod.AXIS_RULE_ENUMERATED
        if self.adapters.anilist is None:
            return airing_mod.blocked(
                airing_mod.REASON_ANILIST_UNWIRED,
                "AniList 어댑터가 없어 등록 항목의 방영분을 모른다",
                rule=rule,
            )
        media = season_media.get()
        enumeration = airing_mod.enumerate_aired(media)
        if enumeration.refused:
            return airing_mod.blocked(enumeration.reason, enumeration.detail, rule=rule)
        start = airing_mod.earliest_start(media)
        if start is None:
            return airing_mod.blocked(
                airing_mod.REASON_START_UNKNOWN, "등록 항목 중 방영 시작일을 모르는 것이 있다", rule=rule
            )
        pages = self.adapters.fandom.discover_infobox_template_pages()
        if not stored and len(airing_mod.window_seasons(pages, start=start)) > 1:
            # 처음 온보딩은 등록 창의 위키 문서가 한 위키 시즌일 때만 이 경로로 간다 — 여러 시즌을 등록 시즌에
            # 대응시키는 것은 표지 작품이 다음 부를 맞는 자리다(처음부터 그렇게 세우는 작품을 늘리지 않는다).
            return airing_mod.blocked(
                airing_mod.REASON_SEVERAL_SEASONS,
                "등록 창의 위키 문서가 여러 위키 시즌에 걸친다",
                rule=rule,
            )
        candidates, unattached = airing_mod.enumerated_candidates(
            pages, enumeration.episodes, start=start, stored=stored
        )
        planned = airing_mod.place(
            rule,
            enumeration.episodes,
            candidates,
            strict_dates=True,
            allow_docless=self.settings.use_subtitle,
            stored=stored,
            unattached=unattached,
        )
        if stored:
            return planned
        refusal = planned.refusal(airing_mod.FRESH_ENUMERATED_REFUSALS)
        if refusal is None and planned.result is not None and not planned.result.entries:
            refusal = airing_mod.REASON_NO_PAGES
        if refusal is None:
            return planned
        return replace(
            planned, status=airing_mod.STATUS_BLOCKED, reason=refusal, result=None, assigned=(), docless=()
        )

    def _wiki_holds_earlier_parts(
        self,
        result: AxisResult,
        selection: series_mod.SeriesSelection,
        season_media: _SeasonMediaOnce,
    ) -> bool:
        """처음 온보딩 작품의 위키가 등록보다 앞 부를 담고 있는가(열거 축으로 넘어갈 신호).

        작품 선택에서 막혔으면 그렇다고 본다. 아니면 위키 축 1화 방영일이 등록 최초 시작일보다 허용 오차를
        넘게 이른가다 — 시작일은 AniList에 물어야 해서, 종전 경로가 이미 물었거나(작품 선택·시즌 채움)
        위키 축에 등록에 없는 시즌이 있거나 자막 사용 작품(방영 중 꼬리가 어차피 묻는다)일 때만 묻는다. 시즌을
        준 한 작품 위키에 자막을 쓰지 않는 작품(운영 대부분)은 질의 0이다.
        """
        if selection.blocked:
            return True
        if self.adapters.anilist is None or not result.entries:
            return False
        asks = (
            season_media.asked
            or season_fill_mod.fandom_gave_no_season(result.entries)
            or airing_mod.wiki_has_unregistered_seasons(result.entries, self.settings.registered_seasons)
            or self.settings.use_subtitle
        )
        return asks and airing_mod.wiki_starts_early(
            result.entries, airing_mod.earliest_start(season_media.get())
        )

    def _airing_tail(
        self,
        result: AxisResult,
        season_media: _SeasonMediaOnce,
        *,
        rule: str | None,
        stored: Sequence[AxisEntry],
    ) -> airing_mod.AiringAxis | None:
        """종전 위키 축 + 방영 중 꼬리(None이면 이 경로가 아니다) — 규칙은 `airing` 모듈 문면.

        처음 온보딩이면 자막을 쓰고 등록 항목 중 방영 중인 것이 있을 때만 끼어들고, 방영분 안의 위키 회차가
        전부 붙지 않으면 표지를 붙이지 않는다(그 작품은 종전 경로다). 꼬리 표지 작품은 매 잡 등록 열거로
        좌표를 매기고 붙는 문서만 붙인다. AniList 방영분을 모르면 저장된 좌표를 그대로 쓴다.
        """
        if rule == airing_mod.AXIS_RULE_AIRING:
            if self.adapters.anilist is None:
                return airing_mod.frozen_tail(
                    result,
                    stored,
                    reason=airing_mod.REASON_ANILIST_UNWIRED,
                    detail="AniList 어댑터가 없어 방영분을 모른다",
                )
            enumeration = airing_mod.enumerate_aired(season_media.get())
            if enumeration.refused:
                return airing_mod.frozen_tail(
                    result, stored, reason=enumeration.reason, detail=enumeration.detail
                )
            return self._place_tail(result, enumeration, stored)
        if stored or rule is not None:
            return None
        if not (self.settings.use_subtitle and self.adapters.anilist is not None):
            return None
        media = season_media.get()
        if not any(item.releasing for item in media):
            return None
        enumeration = airing_mod.enumerate_aired(media)
        if enumeration.refused:
            return airing_mod.AiringAxis(
                airing_mod.STATUS_SKIPPED,
                rule=airing_mod.AXIS_RULE_AIRING,
                reason=enumeration.reason,
                detail=enumeration.detail,
            )
        planned = self._place_tail(result, enumeration, stored)
        refusal = planned.refusal(airing_mod.FRESH_TAIL_REFUSALS)
        if refusal is None:
            return planned
        return replace(planned, status=airing_mod.STATUS_SKIPPED, reason=refusal, result=None, docless=())

    def _place_tail(
        self, result: AxisResult, enumeration: airing_mod.Enumeration, stored: Sequence[AxisEntry]
    ) -> airing_mod.AiringAxis:
        return airing_mod.place(
            airing_mod.AXIS_RULE_AIRING,
            enumeration.episodes,
            airing_mod.tail_candidates(result),
            strict_dates=False,
            allow_docless=self.settings.use_subtitle,
            stored=stored,
            excluded=result.excluded,
        )

    @staticmethod
    def _guard_coordinates(
        airing: airing_mod.AiringAxis, stored: Sequence[AxisEntry]
    ) -> airing_mod.AiringAxis:
        """이 경로의 축이 지켜야 할 좌표 불변식 — 어기면 축을 세우지 않는다(종전 위키 축은 종전 그대로).

        한 축 안에서 두 회차가 같은 (시즌, 시즌 안 번호)를 갖지 않는다 — 남긴 저장 행까지 포함해 본다. 저장된
        행의 좌표를 바꾸지 않는다 — 게시한 좌표를 다시 매기면 메타 게시가 작품째 거부된다.
        """
        if airing.result is None:
            return airing
        duplicated = airing_mod.duplicate_coordinates(airing.result.entries)
        if duplicated:
            return airing_mod.blocked(
                airing_mod.REASON_DUPLICATE_COORDINATES,
                f"한 축에 같은 (시즌, 시즌 안 번호)가 둘 이상이다: {duplicated[:10]}",
                rule=airing.rule,
            )
        moved = airing_mod.moved_rows(stored, airing.result.entries)
        if not moved:
            return airing
        return airing_mod.blocked(
            airing_mod.REASON_STORED_MOVED,
            f"저장된 회차의 시즌 좌표가 바뀐다: {moved[:10]}",
            rule=airing.rule,
        )

    def airing_axis(self, anime_id: int) -> airing_mod.AiringAxis | None:
        """직전 준비의 방영 중 경로 판정(끼어들지 않았으면 None) — 관측·수동 점검이 읽는다."""
        return self._airing.get(anime_id)

    def _fill_seasons(
        self, job: JobSpec, result: AxisResult, season_media: _SeasonMediaOnce
    ) -> tuple[AxisResult, season_fill_mod.SeasonFill]:
        """Fandom이 시즌을 하나도 안 준 축에 AniList 시즌별 회차 수로 시즌을 채운다(조건 전부일 때만).

        조회는 필요할 때만 한다 — Fandom이 시즌을 준 작품(운영 대부분)은 AniList·자막 목록을 추가로
        부르지 않는다. 조건과 그 근거는 `season_fill` 모듈 문면. 멈춤 판정이면 축은 시즌 없이 그대로
        적재되고 verdict가 수집을 세운다 — 다만 앞서 AniList로 채워 둔 시즌이 있으면 그 시즌은 지우지
        않고 되살린다(축 저장이 덮어쓰기라 그대로 두면 게시된 좌표가 무너진다).

        저장된 축은 이번 축에 시즌이 빈 회차가 있을 때만 읽는다 — Fandom이 전 회차에 시즌을 준 작품은
        지울 시즌이 없어 조회도 하지 않는다.
        """
        planned, fill = self._plan_seasons(job, result, season_media)
        if fill.status == season_fill_mod.FILL_APPLIED or all(
            entry.season is not None for entry in planned.entries
        ):
            return planned, fill
        return season_fill_mod.keep_stored_anilist_seasons(
            planned, fill, self.store.get_axis(job.anime_id)
        )

    def _plan_seasons(
        self, job: JobSpec, result: AxisResult, season_media: _SeasonMediaOnce
    ) -> tuple[AxisResult, season_fill_mod.SeasonFill]:
        """이번 축만 보고 낸 시즌 채움 판정(저장본 대조 전)."""
        if not season_fill_mod.fandom_gave_no_season(result.entries):
            return result, season_fill_mod.NOT_NEEDED
        if self.adapters.anilist is None:
            return result, season_fill_mod.SeasonFill(
                season_fill_mod.FILL_SKIPPED,
                season_fill_mod.REASON_ANILIST_UNWIRED,
                "AniList 어댑터가 없어 시즌별 회차 수를 모른다",
            )
        fill = season_fill_mod.plan_fill(result.entries, season_media.get())
        if fill.status != season_fill_mod.FILL_APPLIED:
            return result, fill
        if self.adapters.subtitle is not None:
            disagreeing = season_fill_mod.subtitle_disagreements(
                fill, self.adapters.subtitle.list_mappings(job.anime_id)
            )
            if disagreeing:
                return result, season_fill_mod.refuse_on_subtitles(fill, disagreeing)
        return season_fill_mod.apply_fill(result, fill), fill

    def season_fill(self, anime_id: int) -> season_fill_mod.SeasonFill | None:
        """직전 준비의 시즌 채움 판정(준비 전이면 None) — 관측·수동 점검이 읽는다."""
        return self._season_fill.get(anime_id)

    def _split_scope(
        self, job: JobSpec, result: AxisResult
    ) -> tuple[tuple[AxisEntry, ...], tuple[AxisEntry, ...]]:
        """축을 (실효 범위 안, 밖)으로 가른다 — 술어는 `plan`의 단위 산출과 **같은 것**이다.

        같아야 하는 이유: 러너가 잡 종료 시 기록하는 실효 구간이 plan 단위의 min·max라, 여기서 다른
        술어를 쓰면 "수집했다고 기록된 구간"과 "실제로 메타·자산을 적재한 구간"이 갈린다. 그 어긋남은
        증분 시작점 산출로 흘러 회차 결손이 된다.
        """
        scoped = tuple(e for e in result.entries if job.episode_range.covers(e.ordinal))
        outside = tuple(e for e in result.entries if not job.episode_range.covers(e.ordinal))
        return scoped, outside

    def _scope_for(
        self, job: JobSpec, result: AxisResult
    ) -> tuple[tuple[AxisEntry, ...], tuple[AxisEntry, ...]]:
        """잡 실효 범위 (안, 밖) — 요청 구간 술어에서 위키 줄거리 부실로 건너뛴 회차를 뺀다.

        준비(메타·자산 적재)와 계획(수집 단위·콜 예산 통지)이 **이 하나**를 본다. 건너뛴 회차는 밖으로
        보낸다 — 매핑 판별에는 축 전체가 들어야 그 회차의 TMDB 항목이 미해소 큐가 아니라 범위 밖으로 잡힌다.
        처음 부실한 회차 뒤라도 이미 추출된 회차는 안에 남는다(재발주가 그 회차를 다시 수집·추출한다).
        """
        scoped, outside = self._split_scope(job, result)
        skip = self._thin_skip_for(job, scoped)
        if skip is None:
            return scoped, outside
        skipped = frozenset(skip.ordinals)
        remaining = tuple(e for e in scoped if e.ordinal not in skipped)
        dropped = tuple(e for e in scoped if e.ordinal in skipped)
        return remaining, tuple(sorted((*outside, *dropped), key=lambda e: e.ordinal))

    def _thin_skip_for(
        self, job: JobSpec, scoped: Sequence[AxisEntry]
    ) -> thin_skip_mod.ThinPlotSkip | None:
        """요청 구간에서 처음 위키 줄거리가 부실한 회차부터 끝까지(없으면 None) — 같은 잡·구간은 한 번만.

        후보는 **요청 구간 자체**에 든 회차다. 명령이 끌어온 편입 회차는 재지 않는다 — 어드민이 지목한
        기존 회차의 재생성이 분량 기준으로 사라지면 명령이 아무것도 못 한다.

        자막 사용 작품은 건너뛰지 않는다. 부실한 회차는 회차 단위 수집이 자막 원천으로 판정해 그대로 이번
        잡에 남는다 — 같은 회차를 건너뛰면 자막으로 만들 기회가 사라지고, 건너뛰기를 그대로 두면 두 규칙이
        같은 회차를 서로 다르게 처리한다. 추출 이력은 그 판정의 「이미 추출된 회차는 위키 고정」 재료라 함께
        기록해 둔다.
        """
        memo = self._thin_memo(job)
        if memo is not None:
            return memo.skip
        extracted = self._extracted_ordinals(job.anime_id)
        requested = replace(job.episode_range, admitted=())
        candidates = [e.ordinal for e in scoped if requested.covers(e.ordinal)]
        skip = None
        if candidates and not self.settings.use_subtitle:
            skip = thin_skip_mod.find_thin_skip(
                candidates,
                extracted=extracted,
                read=self._plot_reader(job.anime_id),
                threshold=self.settings.thin_plot_skip_chars,
            )
        self._thin_skips[job.anime_id] = _ThinSkipMemo(
            key=(job.job_id, job.episode_range), skip=skip, extracted=extracted
        )
        return skip

    def _thin_memo(self, job: JobSpec) -> _ThinSkipMemo | None:
        """이 잡·이 요청 구간의 판정 기록(없으면 None — 다른 잡·다른 구간의 기록은 쓰지 않는다)."""
        memo = self._thin_skips.get(job.anime_id)
        if memo is None or memo.key != (job.job_id, job.episode_range):
            return None
        return memo

    def _extracted_ordinals(self, anime_id: int) -> frozenset[int]:
        source = self.extracted_episodes
        return frozenset(source(anime_id)) if source is not None else frozenset()

    def _plot_reader(self, anime_id: int) -> Callable[[int], str | None]:
        """회차 → 위키 줄거리 본문. 회차 단위 수집(`run`)과 같은 호출·같은 헤딩 후보로 읽는다.

        못 읽은 회차는 None이다(판정 보류) — 여기서 실패를 올리면 소스 오류 하나가 계획 예외로 잡 전체를
        세운다. 그 회차의 실패는 종전대로 그 회차 단위가 올린다. 위키 문서는 발견 단계가 이미 적재해 두어
        여기서 다시 받지 않는다(전송의 런 수명 캐시).
        """
        profile = self.store.get_profile(anime_id)
        headings = profile.plot_headings if profile is not None else ()

        def read(ordinal: int) -> str | None:
            try:
                return self.adapters.fandom.fetch_plot(ordinal, extra_headings=headings).prose
            except AdapterError:
                return None

        return read

    def thin_plot_skip(self, job: JobSpec) -> thin_skip_mod.ThinPlotSkip | None:
        """이 잡이 위키 줄거리 부실로 건너뛴 회차(준비·계획 전이거나 없으면 None)."""
        memo = self._thin_memo(job)
        return memo.skip if memo is not None else None

    def narrowed_range(self, job: JobSpec) -> RangeNarrowing | None:
        """러너에 넘기는 좁힌 처리 구간(`nodes.RangeNarrowing`) — 건너뛴 회차가 없으면 None.

        좁힌 구간 = 요청 시작 ~ 처음 부실한 회차 직전. 그 앞에 남는 요청 구간 회차가 없으면 공집합이다.
        구간 밖 낱개로는 명령 편입 회차와, 처음 부실한 회차 뒤인데 이미 추출된 회차를 싣는다 — 하류가
        그 회차들을 마저 처리하되, 러너가 기록하는 실효 구간에는 들지 않는다(실효 끝이 부실 회차 직전에
        머물러 다음 증분이 그 회차부터 다시 잰다). 공집합이어도 러너는 하류를 돌린다 — 신규 회차 0인
        명령 소화 전용 잡과 같은 경로라, 명령 소화의 파급(재물질화)이 그 잡 안에서 끝난다.
        """
        skip = self.thin_plot_skip(job)
        if skip is None:
            return None
        episode_range = job.episode_range
        admitted = tuple(sorted({*episode_range.admitted, *skip.kept}))
        requested = replace(episode_range, admitted=())
        before = any(
            requested.covers(ordinal) and ordinal < skip.first
            for ordinal in self._scope.get(job.anime_id, ())
        )
        if before:
            narrowed = replace(episode_range, end=skip.first - 1, admitted=admitted)
        else:
            narrowed = replace(EpisodeRange.empty(), admitted=admitted)
        return RangeNarrowing(episode_range=narrowed, notice=skip.notice)

    def effective_end(self, anime_id: int) -> int | None:
        """이 잡의 실효 끝 회차(범위 밖 산출을 막는 상한). 준비 전이면 None = 상한 없음.

        None을 "상한 없음"으로 두는 것은 실패 방향 선택이다: 준비를 안 거친 호출자에게 0을 주면 이미
        게시된 산출이 범위 밖으로 밀려 사라진다(경계 회귀 = 게시 소실). 반대 방향은 종전 동작이다.
        """
        scope = self._scope.get(anime_id)
        if scope is None:
            return None
        return scope[-1] if scope else 0  # 공집합 범위(명령 소화 전용 잡)는 상한 0 = 산출 없음

    def _collect_music_catalog(
        self,
        job: JobSpec,
        profile: WikiProfile,
        result: AxisResult,
        scoped: Sequence[AxisEntry],
    ) -> None:
        """작품 음악 카탈로그 수집 — 프로파일 설정 작품만. 곡 자산 upsert까지.

        **프로파일 미설정 = 무마커 정상 스킵**이다: 위키에 그 표가 없는 작품이 정상 형태이고(실측
        귀멸 위키), 그 작품의 곡 목록은 수기 등록 채널이 채운다. 반대로 **설정됐는데 못
        읽으면 마커**다 — 페이지·표 파싱 실패를 곡 0건으로 흘리면 그게 이번 결함의 형태다(조용한 성공 금지).

        전개 검증은 회차 축 대비다(축 밖 회차로 delta를 찍으면 어느 뷰에도 못 실린다). 소스 장애는
        승격한다(계약 ⓒ — 빈 데이터 성공 금지).

        **영속은 실효 범위까지**다: 표는 전량 파싱하되 첫 등장이 실효 끝 회차보다 뒤인 곡은
        자산으로 앉히지 않는다. 축 검증(축 밖)은 전 축 대비 그대로다 — 범위 밖은 "틀린 값"이 아니라
        "아직 이르다"라서 두 판정을 섞으면 안 된다.
        """
        if normalize_music_source(self.settings.music_source) == MUSIC_SOURCE_EPISODE_INFOBOX:
            self._collect_episode_songs(job, scoped)
            return
        if not profile.has_music_catalog:
            return
        catalog = self.adapters.fandom.fetch_music_catalog(
            profile.music_page, dict(profile.music_sections)
        )
        axis_ordinals = frozenset(entry.ordinal for entry in result.entries)
        normalized = music_mod.normalize_catalog(
            job.anime_id,
            catalog.rows,
            axis_ordinals=axis_ordinals,
            scope_end=self.effective_end(job.anime_id),
        )
        for song in normalized.songs:
            # 표 전체를 읽은 수집이라 그 곡의 범위를 다 안다 — 저장된 수집 행을 갈아 끼운다(범위 좁히기·
            # 방영 중 곡 닫기 반영. 범위 끝이 06 뷰의 노출 기준이다).
            self.store.upsert_song(song, authoritative=True)
        # 자산이 되지 못한 줄은 표에 남긴다 — 마커는 이 실행의 진단이라 잡이 끝나면 사라지고,
        # 어드민은 그때 「무엇을 고쳐야 이 곡이 들어오나」를 볼 곳이 없다. 집합은 권위적 교체라
        # 표기가 고쳐져 파싱이 성공하면 다음 수집에서 그 줄이 사라진다.
        self.store.replace_song_issues(job.anime_id, normalized.issues)
        self._music_markers[job.anime_id] = tuple(
            [(music_mod.MARKER_EMPTY_TABLE, section) for section in catalog.missing_sections]
            + list(normalized.markers)
            + (
                []
                if normalized.songs
                else [(music_mod.MARKER_EMPTY_TABLE, f"{catalog.page}: 곡 0건")]
            )
        )

    def _collect_episode_songs(self, job: JobSpec, scoped: Sequence[AxisEntry]) -> None:
        """회차 인포박스 곡 수집 — 선행 설정 없이 회차 문서에서 그 회차의 오프닝·엔딩을 읽는다.

        모수는 **이 실행의 실효 범위 회차**다(`scoped`). 축 전량을 돌면 안 돌린 회차까지 문서를
        긁는다 — 원피스 축이 1174화라 실측에서 2화짜리 잡이 1174번 렌더 조회로 번졌다. 회차 문서
        하나에 왕복 하나가 붙는 채널이라 모수를 잘못 잡으면 그대로 위키를 두들긴다.

        회차 하나가 실패해도 나머지를 버리지 않는다(격리-진행형): 그 회차만 마커로 올리고 계속
        간다. 전량 실패면 곡 0건이 되는데 그건 아래 빈 산출 마커가 잡는다.

        빈 산출은 **정상일 수 있다**(그 위키에 곡 칸이 없다) — 그래서 마커는 올리되 경보는 아니다.
        그 작품의 곡은 수기 등록 채널이 채운다.
        """
        per_episode: dict[int, tuple] = {}
        failures: list[tuple[str, str]] = []
        for entry in scoped:
            if airing_mod.is_docless(entry):
                continue  # 위키 문서가 없는 회차 — 읽을 인포박스가 없다(곡은 문서가 생긴 뒤 수집이 읽는다)
            try:
                per_episode[entry.ordinal] = self.adapters.fandom.fetch_episode_songs(entry.ordinal)
            except Exception as exc:  # 회차 1건 실패 = 그 회차만 미수집(계속 진행).
                failures.append((music_mod.MARKER_EMPTY_TABLE, f"{entry.ordinal}화: {type(exc).__name__}"))
        songs = music_mod.songs_from_episode_infobox(job.anime_id, per_episode)
        for song in songs:
            self.store.upsert_song(song)
        self.store.replace_song_issues(job.anime_id, ())
        self._music_markers[job.anime_id] = tuple(
            failures
            + ([] if songs else [(music_mod.MARKER_EMPTY_TABLE, "회차 인포박스에 곡 칸 없음")])
        )

    def music_markers(self, anime_id: int) -> tuple[tuple[str, str], ...]:
        """직전 준비의 음악 카탈로그 관측 마커(사유, 대상) — 관측을 올리는 쪽이 읽는다."""
        return self._music_markers.get(anime_id, ())

    def _collect_assets(
        self,
        job: JobSpec,
        scoped: tuple[AxisEntry, ...],
        out_of_scope: tuple[AxisEntry, ...],
    ) -> tuple[dict[int, assets_mod.EpisodeTitle], frozenset[int], dict[str, int]]:
        """게이팅 자산 — 범위 내 회차 제목(TMDB 매핑 + 미확보 포함) + 매핑 큐 + 캐릭터 이미지.

        반환 = (TMDB 매핑된 회차 제목, 방영일 다중 후보 통산 집합, 매핑 집계). 메타 수집
        (`_collect_meta`)이 **같은 매핑 결과를 재사용**한다 — 같은 회차 제목을 두 번 조회하지 않는다
        (쿼터·정합).

        결합 대상 축은 **실효 범위 내 회차만**이다. 범위 밖 축은 판별용으로만 넘긴다 —
        거기 걸리는 TMDB 항목은 미해소가 아니라 이번 범위 밖이고, 모호 그룹 판정에도 그 축이 든다.
        """
        tmdb_titles: dict[int, assets_mod.EpisodeTitle] = {}
        contested: frozenset[int] = frozenset()
        stats = {
            "mapping_queued": 0,
            "mapping_out_of_scope": 0,
            "mapping_out_of_range": 0,
            "mapping_contested": 0,
            "mapping_title_over_air_date": 0,
            "mapping_air_date_adjacent": 0,
        }
        if self.adapters.tmdb is not None:
            # 어드민 확정분(provenance=manual — 소화 결과)을 매칭 0순위로 되싣는다. 이게 없으면
            # 확정한 회차가 다음 잡의 결정적 재산출에서 다시 미해소 큐로 떨어진다(교정 무용).
            confirmed = {
                m.source_key: m.episode_ordinal
                for m in self.store.get_source_mappings(job.anime_id)
                if m.source == TMDB_SOURCE
                and m.correction_channel == CHANNEL_MANUAL
                and m.episode_ordinal is not None
            }
            mapping = assets_mod.map_tmdb_titles(
                scoped,
                self.adapters.tmdb.fetch_episodes(),
                confirmed_ordinals=confirmed,
                out_of_scope_axis=out_of_scope,
            )
            tmdb_titles = {t.ordinal: t for t in mapping.titles}
            contested = mapping.contested_ordinals
            # 매핑 불가 → fail-loud 마커 + 수동 교정 큐(격리-진행, Fandom 축 미차단 — 케이스 28).
            # 큐 행은 어드민 읽기 뷰 `v_source_mapping`의 원천이다. 마커는 **건별 사유**다
            # — 「방영일 중복으로 판정 불가」와 「후보 0」은 어드민이 할 일이 다르다.
            for unmapped in mapping.unmapped:
                self.store.put_source_mapping(
                    SourceMapping(
                        anime_id=job.anime_id,
                        source=TMDB_SOURCE,
                        source_key=assets_mod.tmdb_source_key(unmapped.episode),
                        episode_ordinal=None,  # 매핑 불가 — 축 미결합, 교정 큐 격리
                        provenance=Provenance(
                            source=TMDB_SOURCE, revision=unmapped.episode.revision
                        ),
                        marker=unmapped.marker,
                        # 소스가 보여 준 제목·방영일을 함께 남긴다 — 실패분은 축에 결합되지 않아
                        # 이 값들이 어디에도 남지 않았고, 그래서 교정 큐의 행은 내부 식별 코드만
                        # 들고 있었다(어드민이 소스 사이트를 따로 열어야 확정할 수 있었다).
                        source_title_en=unmapped.episode.title_en,
                        source_title_ko=unmapped.episode.title_ko,
                        source_air_date=unmapped.episode.air_date,
                    )
                )
            stats["mapping_queued"] = len(mapping.unmapped)
            stats["mapping_out_of_scope"] = len(mapping.out_of_scope)
            # 요청 구간 대응 근거가 없어 큐에 올리지 않은 잔여(시즌 0 스페셜·미방영분 등). 드롭은
            # 조용하지 않다 — 건수가 관측에 남아야 큐가 0인 것과 소스가 침묵한 것이 구별된다.
            stats["mapping_out_of_range"] = len(mapping.out_of_range)
            stats["mapping_contested"] = len(contested)
            # 방영일 단독 후보를 제목 정확·유일 일치가 이긴 건수 — 소스 방영일 오기의 관측 흔적.
            stats["mapping_title_over_air_date"] = len(mapping.title_over_air_date)
            stats["mapping_air_date_adjacent"] = len(mapping.air_date_adjacent)

        # 범위 내 회차 제목 자산 산출·영속(진행도 무관, 케이스 21). TMDB 부재·부분 커버리지에서도
        # 범위 전 회차에 1행(미확보도 행을 남긴다 — 어드민이 무엇이 비었는지 봐야 한다).
        for title in assets_mod.collect_episode_titles(scoped, tmdb_titles):
            self.store.put_episode_title(job.anime_id, title)

        # 이미지 어댑터 토글 — 저작권 격리 어댑터라 **명시 활성만**(default=False, fail-safe).
        # 설정 침묵 시 저작권 미확정 이미지가 S3에 적재되는 사고를 막는다(안전한 쪽이 기본 — Backoff와 동형).
        # 비활성이면 이미지 산출·S3 적재가 0이다(ⓓ 텍스트 폴백). `job.source_toggles`는 잡 구성
        # 시점에 굳힌 등록 설정 스냅샷이다(잡 단위 덮어쓰기 폐지) — 조립의 이미지 스토어 선택
        # 가드와 같은 값을 본다.
        if self.adapters.anilist is not None:
            active = resolve_active(self.adapters.anilist.source_id, job.source_toggles, default=False)
            # 이름 2표기는 **이미지 토글 축이 아니다**(작품 타이틀과 같은 근거 — 격리 대상은 이미지
            # 바이트다). 토글에 묶으면 이미지 미확정 작품에서 로마자 병기↔가나 자막을 잇는 유일한
            # 축이 사라져, 이미 공개된 이름이 전 회차 마스킹으로 남는다. 질의는 이 응답 하나이므로
            # 토글이 꺼진 잡도 캐릭터 목록은 받아 둔다(이미지 산출·S3 적재는 종전대로 정지).
            characters = self.adapters.anilist.fetch_characters()
            for name in assets_mod.collect_character_names(characters):
                self.store.put_character_name(job.anime_id, name)
            # 출연 목록도 토글 무관이다 — 표출 게이트·가면 링크의 대조 정본이라, 이미지 토글에
            # 묶으면 토글 off 작품에서 게이트가 「로스터 부재」로 통째로 꺼진다. 수집 후 이번
            # 목록에 없는 행을 회수한다(작품 단위 수렴) — 키가 이름 슬러그 파생이라 소스 이름
            # 교정이 유령 행을 남기고, 그 행이 대조 사전을 애매로 오염시킨다.
            cast_rows = assets_mod.collect_character_cast(characters)
            for cast in cast_rows:
                self.store.put_character_cast(job.anime_id, cast)
            self.store.prune_character_cast(job.anime_id, [c.entity_ref for c in cast_rows])
            if active:
                for asset in assets_mod.collect_character_images(
                    job.anime_id, characters, self.image_store
                ):
                    self.store.put_image_asset(job.anime_id, asset)
        return tmdb_titles, contested, stats

    def _collect_meta(
        self,
        job: JobSpec,
        scoped: tuple[AxisEntry, ...],
        tmdb_titles: dict[int, assets_mod.EpisodeTitle],
        *,
        contested: frozenset[int],
    ) -> None:
        """작품·회차 메타 — 타이틀 3종(AniList)+KO(TMDB)·회차명 en/ko를 `anime_meta`에 영속.

        - **KO 미확보는 비차단**(케이스 31): 응답에 ko-KR 작품명이 없으면 `title_ko`를 null로 두고
          진행한다(잡 실패 아님 — 미확보 표시는 계약 표면 산출값이고 수기 입력 대상이다). 소스 API
          **에러**는 계약 ⓒ대로 예외 승격이라 여기서 삼키지 않는다(빈 데이터 성공 금지).
        - **AniList 타이틀은 이미지 토글과 무관**하게 수집한다 — 저작권 격리 축은 이미지
          바이트지 작품명이 아니고, 타이틀은 로스터 진입점 자동 유도의 입력이다.
        - **회차명은 여기 단일 영속**이다 — 자산 경로(0007)에 이중으로 쓰지 않는다(meta.py 모듈 주석).
        - 재수집은 수기(`manual`) 값을 덮지 않는다(케이스 32) — 병합 규칙은 store upsert가 집행.
        - **회차 행은 실효 범위 내만**.
        - **권위적 결측은 `contested` 좌표에만** 적용한다 — 방영일 다중 후보 그룹에 든 범위 내
          회차다. 종전 오결합이 정확히 그 집합에서만 났으므로 이미 적재된 제목을 지워도 되는 좌표도
          거기까지다. 잡 전역 플래그로 두면 소스가 잠깐 부실한 런 하나가(또는 위키 축이 방영일을
          잃은 런 하나가) 멀쩡한 제목을 전부 지운다 — 실측으로 재현되는 반대 방향 사고다.
        """
        titles = self.adapters.anilist.fetch_titles() if self.adapters.anilist is not None else None
        show = self.adapters.tmdb.fetch_show_meta() if self.adapters.tmdb is not None else None
        self.store.upsert_anime_meta(
            meta_mod.build_anime_meta(job.anime_id, titles=titles, show=show)
        )
        for row in meta_mod.build_episode_meta(job.anime_id, scoped, tmdb_titles):
            self.store.upsert_anime_meta_episode(
                row, authoritative=row.episode_ordinal in contested
            )

    # ── Node 인터페이스 ─────────────────────────────────────────────
    def plan(self, job: JobSpec, config) -> Sequence[Unit]:
        """회차별 단위(결정적) — 편입 회차 중 요청 구간에 든 것에서 위키 줄거리 부실로 건너뛴 회차를 뺀 것.

        멱등 단위는 **content-addressed by `(anime_id, episode_ordinal, source_revision)`** —
        키에 소스 리비전을 실어 원본 리비전이 바뀌면 러너의 2단 스킵(`latest_completed_unit`가 키 단위)이
        새 단위로 보고 `run`에 도달한다(덮어쓰기+재추출 경로가 통합 경로에서 도달 가능 — 케이스 27).
        ⚠️ `coords['n']`(통산 회차 int)은 증분 시작점 산출 계약(불변) — `rev`는 그 옆에 병기한다.
        """
        result = self._axis_results.get(job.anime_id) or self.prepare(job)
        # 축이 캐시에 있으면 prepare를 건너뛰므로 실효 범위를 **여기서 다시 못 박는다**(순수 계산).
        # 한 프로세스가 같은 작품의 두 잡을 돌면 `_scope`가 앞 잡의 상한에 멈춰 있고, 러너가 기록하는
        # 실효 구간(이 단위 목록의 min·max)과 곡 delta 상한이 갈린다 — docstring이 불가능하다고
        # 못 박은 바로 그 어긋남이다. 지금은 잡당 프로세스라 잠재 결함이지만 배선 하나로 실현된다.
        scoped, _ = self._scope_for(job, result)
        self._scope[job.anime_id] = tuple(e.ordinal for e in scoped)
        if self.rescale_call_budget is not None:
            # 실효 수 확정 즉시 통지 — LLM 소비 노드는 전부 collect 하류라 소비 시작 전에 닿는다.
            self.rescale_call_budget(len(scoped))
        units: list[Unit] = []
        for entry in scoped:
            rev = entry.provenance.revision  # 페이지(원본) 리비전 — 멱등 키의 축
            units.append(
                Unit(
                    node=NODE_ID,
                    key=unit_key(NODE_ID, "episode", n=entry.ordinal, rev=rev),
                    coords={"n": entry.ordinal, "rev": rev},  # n=통산 회차 int(계약) · rev=리비전
                )
            )
        return units

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        """회차 수집 — 줄거리 조회·살균·source_chunk 쓰기·수집 상태 기록. 예외는 승격(빈 데이터 금지)."""
        anime_id = ctx.job.anime_id
        self._current_anime_id = anime_id
        ordinal = int(unit.coords["n"])
        # 소스 리비전은 plan이 키에 실은 값(멱등 키의 축) — 키·exists·chunk가 같은 리비전으로 정합.
        revision = str(unit.coords.get("rev") or "")
        result = self._axis_results.get(anime_id) or self.prepare(ctx.job)
        axis_map = axis_mod.build_sanitize_axis(result)

        # 프로파일 학습 헤딩을 선택 후보에 합류 — plan의 학습·병합이 선행돼 있다.
        profile = self.store.get_profile(anime_id)
        extra_headings = profile.plot_headings if profile is not None else ()
        if revision == airing_mod.DOCLESS_REVISION:
            # 위키 문서 없이 방영 일정으로 세운 회차 — 읽을 줄거리가 없어 빈 줄거리로 원천 판정(자막)을
            # 남긴다.
            prose, plot_revision = "", revision
        else:
            try:
                plot = self.adapters.fandom.fetch_plot(ordinal, extra_headings=extra_headings)
            except AdapterError as exc:  # ⓒ — 예외 승격 + 상태 마커·경보(빈 데이터 성공 금지, 케이스 17)
                state_mod.record_collection(
                    self.store, anime_id=anime_id, ordinal=ordinal, status=CollectionStatus.FAILED
                )
                ctx.observer.mark(
                    MarkerKind.NODE_EXCEPTION, subject=unit.key, detail=f"collect fetch 실패: {exc}"
                )
                raise
            prose, plot_revision = plot.prose, plot.revision

        basis_detail = self._decide_plot_basis(ctx.job, ordinal, prose, plot_revision)
        if not prose.strip():  # 빈-plot → 상태 기록(비율은 verdict가 집계 — 케이스 19)
            state_mod.record_collection(
                self.store,
                anime_id=anime_id,
                ordinal=ordinal,
                status=CollectionStatus.EMPTY_PLOT,
                source_revision=revision,
            )
            return RunResult(
                output_hash=input_hash({"collect": unit.key, "empty": True}),
                detail={"empty_plot": True, **basis_detail},
            )

        sanitized = sanitize(prose, ordinal, axis_map)
        chunk = SourceChunk(
            anime_id=anime_id,
            episode_ordinal=ordinal,
            source_revision=revision,
            sanitized_text=sanitized.text,
            anchors=sanitized.anchors,
            dropped_markers=tuple((d.line, d.reason, d.ref) for d in sanitized.dropped),
            # ⓑ — 산출 provenance는 이 회차 리비전(멱등 키의 축). 축 권위 소스 = Fandom(ⓔ).
            provenance=Provenance(source=AXIS_AUTHORITY, revision=revision),
        )
        outcome = self.store.write_source_chunk(chunk)
        state_mod.record_collection(
            self.store,
            anime_id=anime_id,
            ordinal=ordinal,
            status=CollectionStatus.SUCCESS,
            source_revision=plot_revision,
        )
        if outcome is ChunkWriteOutcome.OVERWRITTEN:  # 리비전 변경 → 재추출 표시(드리프트류)
            ctx.observer.mark(
                MarkerKind.DRIFT,
                subject=unit.key,
                detail="source revision changed — 재추출 표시",
                alerting=False,
            )
        return RunResult(
            output_hash=input_hash({"collect": unit.key, "rev": plot_revision}),
            detail={"write": outcome.value, "dropped": len(sanitized.dropped), **basis_detail},
        )

    def _decide_plot_basis(
        self, job: JobSpec, ordinal: int, prose: str, revision: str
    ) -> dict[str, object]:
        """회차 줄거리 원천 판정(자막 사용 작품만, 없을 때만) — 단위 진단에 실을 값을 돌려준다.

        이미 판정이 있으면 그대로 쓴다(고정 — 자막 사용을 나중에 꺼도 이미 정한 회차는 그대로다: 그
        회차의 delta가 어느 글에서 나왔는지는 스위치와 무관한 사실이다). 판정은 줄거리 쓰기보다 먼저
        남긴다 — 빈 줄거리 회차도 판정 대상이고(0자 → 자막 원천), 그 회차는 청크를 쓰지 않는다.
        영어 글자 수는 자막 사용과 무관하게 진단에 싣는다(단위 진단이 회차마다 남는 유일한 자리라, 켤지
        말지 정할 근거가 된다).
        """
        chars = plot_basis_mod.english_chars(prose)
        detail: dict[str, object] = {"wiki_english_chars": chars}
        decision = self.store.get_plot_basis(job.anime_id, ordinal)
        if decision is None and self.settings.use_subtitle:
            memo = self._thin_memo(job)
            extracted = memo.extracted if memo is not None else self._extracted_ordinals(job.anime_id)
            basis, reason, measured = plot_basis_mod.decide(
                prose,
                already_extracted=ordinal in extracted,
                forced=self._forced_subtitle(ordinal),
            )
            decision = self.store.record_plot_basis(
                plot_basis_mod.PlotBasisDecision(
                    anime_id=job.anime_id,
                    episode_ordinal=ordinal,
                    basis=basis,
                    reason=reason,
                    wiki_english_chars=measured,
                    threshold_chars=plot_basis_mod.THIN_WIKI_PLOT_CHARS,
                    source_revision=revision,
                    decided_job_id=str(job.job_id),
                )
            )
        if decision is not None:
            detail["plot_basis"] = decision.basis
        return detail

    def _forced_subtitle(self, ordinal: int) -> bool:
        """사람이 자막 원천으로 지정한 회차인가 — 지정 목록에 있거나 「N화 이후」 시작점 이상."""
        start = self.settings.force_subtitle_from
        return ordinal in self.settings.force_subtitle_ordinals or (start is not None and ordinal >= start)

    def exists(self, unit: Unit) -> bool:
        """산출물 존재 검사(2단 검증 ②) — 해당 회차 source_chunk 존재. 리비전 판정은 run 내부 멱등.

        작품 컨텍스트는 직전 plan/run이 설정(러너는 한 잡=한 작품을 처리). 러너의 재개 스킵은
        step_state(작품 스코프) AND exists라 컨텍스트 미설정 시에도 오작동하지 않는다.
        """
        if self._current_anime_id is None:
            return False
        ordinal = int(unit.coords["n"])
        revision = str(unit.coords.get("rev") or "")
        if revision == airing_mod.DOCLESS_REVISION:
            # 위키 문서 없는 회차는 청크가 없다 — 이 단위의 산출은 줄거리 원천 판정이다.
            return self.store.get_plot_basis(self._current_anime_id, ordinal) is not None
        # content-addressed 존재 — 이 리비전의 청크가 있어야 존재(리비전 변경 = 미존재 → 재실행).
        if not self.store.has_source_chunk(self._current_anime_id, ordinal, revision):
            return False
        # 자막 사용 작품에서는 줄거리 원천 판정도 이 단위의 산출이다. 자막 사용을 켜기 전에 수집된 회차는
        # 청크가 있어도 판정이 없다 — 그대로 건너뛰면 리비전이 바뀔 때까지 판정이 영영 안 생긴다.
        return not (
            self.settings.use_subtitle
            and self.store.get_plot_basis(self._current_anime_id, ordinal) is None
        )

    def artifact_missing(self, unit: Unit) -> bool:
        """기록된 산출물이 아예 없는가(드리프트 판정) — 청크만 본다.

        판정이 없어 다시 도는 단위(자막 사용을 막 켠 작품)는 이중 상태가 아니라 정상 재실행이다 —
        `exists`와 같은 물음으로 답하면 회차마다 드리프트 경보가 뜬다.
        """
        if self._current_anime_id is None:
            return True
        ordinal = int(unit.coords["n"])
        revision = str(unit.coords.get("rev") or "")
        if revision == airing_mod.DOCLESS_REVISION:
            return self.store.get_plot_basis(self._current_anime_id, ordinal) is None
        return not self.store.has_source_chunk(self._current_anime_id, ordinal, revision)

    def verdict(self, job: JobSpec) -> Verdict:
        """차단형 종료 조건 — 회차 갭 0(3튜플 연속성) + 빈-plot 비율 ≤ 임계 + 축 축소 없음 + 빈 축 아님.

        갭만 보면 **축이 쪼그라든 런이 성공으로 통과한다**. 갭은 이번에 만든 축 안에서만 재므로, 축이
        1행으로 줄면 잴 갭이 없어 조건을 만족한다 — 실측(진격의 거인 운영 발주)에서 축이 1행이 됐는데도
        collect가 통과했고, `put_axis`가 upsert라 종전 좌표 35개가 그대로 남아 하류가 옛 좌표를 읽었다.
        """
        result = self._axis_results.get(job.anime_id)
        gaps = (
            result.gaps
            if result is not None
            else axis_mod.detect_gaps([e.ordinal for e in self.store.get_axis(job.anime_id)])
        )
        skip = self.thin_plot_skip(job)
        bases = self.store.plot_basis(job.anime_id)
        subtitle_basis = plot_basis_mod.subtitle_ordinals(bases)
        # 빈 줄거리 게이트는 위키 원천 회차만 센다 — 자막 원천 회차의 위키 줄거리는 비어 있어도 정상이다.
        empty = state_mod.empty_plot_verdict(
            self.store,
            job.anime_id,
            threshold=self.settings.empty_plot_ratio_threshold,
            excluded=self._outside_empty_plot_gate(job, skip) | subtitle_basis,
        )
        uncovered = self._stored_ordinals_the_new_axis_dropped(job.anime_id, result)
        # 시즌 채움 멈춤 — 시즌 없는 위키인데 AniList 회차 수로 끊은 경계를 믿을 수 없다. 시즌 없이
        # 하류로 보내면 자막 매핑이 2기부터 통째로 큐에 떨어지고, 사람은 그 이유를 볼 곳이 없다.
        fill = self._season_fill.get(job.anime_id)
        season_blocked = fill is not None and fill.blocked
        # 빈 축 — 이번 잡이 만든 축에 회차가 하나도 없다. 갭도 빈-plot도 잴 것이 없어 종전에는 통과했다
        # (실측 엣지러너: 회차 카테고리·번호 표기를 못 읽어 축 0행인 채 수집 성공). 회차 없는 작품을
        # 「수집 완료」로 넘기면 하류는 0건을 성공으로 보고하고 사람은 이유를 볼 곳이 없다.
        axis_empty = result is not None and not result.entries
        # 방영 중 경로 — 등록 열거 축이 섰으면 작품 선택 멈춤은 그 축이 대신 풀었다. 이 경로가 멈추면
        # 축을 비운다.
        airing = self._airing.get(job.anime_id)
        airing_blocked = airing is not None and airing.blocked
        enumerated = (
            airing is not None
            and airing.rule == airing_mod.AXIS_RULE_ENUMERATED
            and airing.result is not None
            and not airing.blocked
        )
        # 작품 선택 멈춤 — 한 위키 여러 작품 중 등록 작품을 가리지 못했다(축은 비어 있다).
        selection = self._series_selection.get(job.anime_id)
        series_blocked = selection is not None and selection.blocked and not enumerated
        plot_detail, synopsis_blocked = self._plot_basis_detail(job.anime_id, bases, subtitle_basis)
        satisfied = (
            (len(gaps) == 0)
            and (not empty.exceeded)
            and not uncovered
            and not season_blocked
            and not axis_empty
            and not series_blocked
            and not airing_blocked
            and not synopsis_blocked
        )
        return Verdict(
            character=TerminationCharacter.BLOCKING,
            satisfied=satisfied,
            detail={
                "gaps": list(gaps),
                "empty_plot_ratio": round(empty.ratio, 4),
                "empty_plot_exceeded": empty.exceeded,
                "axis_dropped_stored_ordinals": uncovered,
                **({"axis_empty": True} if axis_empty else {}),
                # 위키 줄거리 부실 건너뛰기 — 안내문까지 싣는다(잡 메시지 칸과 같은 문장).
                **({"thin_plot_skip": skip.as_detail()} if skip is not None else {}),
                **self._series_selection_detail(selection),
                **self._leading_zero_detail(job.anime_id),
                **({"airing": airing.as_detail()} if airing is not None else {}),
                # 열거를 못 해 저장된 축으로 간 잡 — 통과는 하지만 등록이 바뀌었다는 신호일 수 있다.
                **({"axis_frozen_reason": airing.reason} if airing is not None and airing.frozen else {}),
                **self._season_fill_detail(fill),
                **plot_detail,
                # 범위 축소·특별편 제외·매핑 미판정의 관측 채널(조용한 성공 금지). 준비 단계는
                # ctx가 없어 마커를 못 올리고, verdict는 매 잡 반드시 산출되는 유일한 통로다.
                **self._scope_stats.get(job.anime_id, {}),
            },
        )

    def _outside_empty_plot_gate(
        self, job: JobSpec, skip: thin_skip_mod.ThinPlotSkip | None
    ) -> frozenset[int]:
        """빈-plot 게이트가 세지 않을 회차 — 건너뛴 회차 + 이번 잡 실효 범위 밖에서 아직 안 만든 회차의 상태.

        범위 밖이어도 이미 추출된 회차의 상태는 센다 — 그 회차들이 이 작품의 만든 몫이고, 빼면 한 회차만
        다시 수집하는 잡(증분·명령 편입만 있는 잡)에서 그 회차 하나가 비는 순간 비율이 100%가 돼 종전
        누적 모수보다 오히려 엄격해진다. 빼는 것은 앞선 잡이 남기고 만들지 못한 회차의 상태뿐이다(괴수 8호를
        규칙 없이 1~23화로 수집해 6~23화가 빈 채 남으면, 그 뒤 1~5화 발주가 그 상태에 막혔다).

        실효 범위를 모르면(준비 없이 판정만 부른 경로) 범위 밖 제외 없이 건너뛴 회차만 뺀다 — 종전 누적
        모수로 돌아가는 쪽이 덜 관대하다.
        """
        skipped = frozenset(skip.ordinals) if skip is not None else frozenset()
        scope = self._scope.get(job.anime_id)
        if scope is None:
            return skipped
        in_scope = set(scope)
        memo = self._thin_memo(job)
        extracted = memo.extracted if memo is not None else self._extracted_ordinals(job.anime_id)
        stale = {
            s.episode_ordinal
            for s in self.store.get_states(job.anime_id)
            if s.episode_ordinal not in in_scope and s.episode_ordinal not in extracted
        }
        return skipped | frozenset(stale)

    def _leading_zero_detail(self, anime_id: int) -> dict[str, object]:
        """위키 0화를 AniList 1화로 세어 한 화를 뺀 등록 항목 — 뺀 작품만 싣는다."""
        season_media = self._season_media.get(anime_id)
        if season_media is None or not season_media.leading_zero:
            return {}
        return {"anilist_leading_zero": [hit.as_detail() for hit in season_media.leading_zero]}

    @staticmethod
    def _series_selection_detail(selection: series_mod.SeriesSelection | None) -> dict[str, object]:
        """작품 선택 관측 — 끼어든 작품만 싣는다(한 위키 한 작품이면 잡음이라 뺀다)."""
        if selection is None or selection.status == series_mod.STATUS_NOT_NEEDED:
            return {}
        return {"series_select": selection.as_detail()}

    def _plot_basis_detail(
        self, anime_id: int, bases: dict[int, str], subtitle_basis: frozenset[int]
    ) -> tuple[dict[str, object], bool]:
        """줄거리 원천 관측 + 자막 줄거리 단계 부재 차단 여부.

        상세는 규칙이 끼어든 작품만 싣는다 — 판정이 하나도 없고 자막 사용도 꺼진 작품(운영 작품 전부)은
        잡음이라 뺀다. 자막 사용이 꺼진 작품의 얇은 위키 줄거리는 부실 건너뛰기 상세가 이미 싣는다.

        차단은 **실효 범위 안의** 자막 원천 회차가 있고 자막 줄거리 단계가 아직 조립되지 않았을 때다.
        범위 밖 자막 원천 회차는 이 잡이 만들 산출이 없어 막을 이유가 없다.
        """
        if not bases and not self.settings.use_subtitle:
            return {}, False
        scope = self._scope.get(anime_id)
        in_scope = set(scope) if scope is not None else set(bases)
        subtitle = sorted(subtitle_basis & in_scope)
        blocked = bool(subtitle) and not self.settings.subtitle_synopsis_stage
        detail: dict[str, object] = {
            "use_subtitle": self.settings.use_subtitle,
            "subtitle": subtitle,
            "wiki": sum(
                1 for o, b in bases.items() if o in in_scope and b == plot_basis_mod.PLOT_BASIS_WIKI
            ),
        }
        if blocked:
            detail["blocked"] = plot_basis_mod.ISOLATION_SUBTITLE_SYNOPSIS_UNAVAILABLE
        return {"plot_basis": detail}, blocked

    @staticmethod
    def _season_fill_detail(fill: season_fill_mod.SeasonFill | None) -> dict[str, object]:
        """시즌 채움 관측 — 규칙이 끼어든 작품만 싣는다(Fandom이 시즌을 준 작품은 잡음이라 뺀다)."""
        if fill is None or fill.status == season_fill_mod.FILL_NOT_NEEDED:
            return {}
        return {"season_fill": fill.as_detail()}

    def _stored_ordinals_the_new_axis_dropped(
        self, anime_id: int, result: AxisResult | None
    ) -> list[int]:
        """저장된 좌표 중 이번 축이 덮지 못한 것 — 이 런이 스스로 풀 수 없는 모순이다.

        정상 런에서는 `put_axis`가 방금 전량을 쓰고 갔으니 빈 목록이다. 비어 있지 않다는 건 위키가
        회차를 지웠거나(사람 확인 필요) 조회가 부실했다는 것인데(`_load_pages`는 실패한 배치를 조용히
        건너뛴다), 둘 다 이 런이 판정할 수 없다. 여기서 지우지 않는 이유가 그것이다 — 부실 조회 한 번이
        축과 파생을 통째로 날린다. 대신 세우고 무엇이 빠졌는지 남긴다.
        """
        if result is None:
            return []  # 이번 잡이 축을 만들지 않았다(재개·명령 전용) — 비교 기준이 없다.
        built = {entry.ordinal for entry in result.entries}
        return sorted(entry.ordinal for entry in self.store.get_axis(anime_id) if entry.ordinal not in built)
