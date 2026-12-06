"""크로스 슬라이스 저장소 브리지 — 각 슬라이스 로컬 포트를 **소유 슬라이스의 실 저장소**에 접속.

슬라이스는 병렬 작업 규율상 상류 산출을 **로컬 Protocol + 픽스처**로 소비한다.
통합 단계의 일은 그 포트를 소유 슬라이스의 실 저장소에 잇는 것이고, 이 모듈이 그 접속부다 —
노드·순수 함수는 건드리지 않는다(포트 뒤 배선만). 매핑:

| 소비 포트(슬라이스)                         | 실 원천                                        |
|---|---|
| `extract.node.SourceProvider`               | collect `source_chunk`(살균 프로즈 줄)          |
| `extract.node.AxisProvider`                 | collect `episode_axis`(레인·필러 스탬프)        |
| `subtitle.ports.EpisodeAxisPort`            | collect `episode_axis` + `episode_source_mapping`|
| `subtitle.ports.DeltaPort`                  | extract `delta` 버전 체인(+ enriched append)    |
| `subtitle.ports.RegistryPort`               | registry 스냅샷                                 |
| `reconcile.node.evidence`                   | subtitle `subtitle_fact`(이름 노출 사실)        |
| `process.ports.ProcessRepository`           | 상류 4곳 + process 소유 4테이블                 |
| `materialize.ports.MaterializeRepository`   | 상류 6곳 + `materialized_view`(+ 블록요약 쓰기) |

**저장 어댑터는 seam이다**: 이 모듈이 제공하는 소유 테이블 구현은 인메모리(결정적 조립·E2E 기판)
이며, PG 어댑터는 같은 표면으로 치환한다(`store_pg` 관례). `materialized_view`는 그 치환이
슬롯으로 서 있다 — `MaterializeRepositoryBridge.view_store`(기본 `InMemoryViewStore`, 프로덕션
조립은 `materialize.store_pg.PostgresViewStore`). 상류 읽기는 저장 매체와 무관하므로 브리지에
그대로 남고, 매체가 갈리는 것은 소유 테이블 하나뿐이다.

⚠️ `delta_id` 규약: `DeltaVersion`은 행 id를 갖지 않고 (작품, 회차, 블록) 체인 + 버전 번호로
식별된다. 하류(subtitle score·process 임베딩·materialize fold)는 **delta 단위 id**를 요구하므로
`<anime>:<n>:<block>:<fold_key>:<본문 해시>`를 결정적으로 합성한다.

**본문 해시가 키 성분인 이유**: 하류 셋은 전부 "이 id를 이미 처리했는가"로 재계산을 건너뛴다
(임베딩 청크 키·검토 기록·채점 행). 키가 체인 스코프뿐이면 재추출로 본문이 통째로 바뀌어도 같은 id가
나와, 옛 벡터·옛 요약·옛 채점이 새 본문에 그대로 붙는다 — 경보도 마커도 없는 조용한 스테일이다.
본문 해시를 얹으면 **같은 본문 재추출 = 같은 키**(재계산 스킵 유지)이고 **본문 변경 = 새 키**(재계산
발화)가 된다. 해시는 버전 단위라 한 (회차×블록)의 사실 하나만 바뀌어도 그 버전 전체 키가 갈린다 —
과잉 무효화(비용) 방향이고, 반대 방향(바뀐 본문이 옛 키를 재사용)은 성립하지 않는다.
"""

from __future__ import annotations

import contextlib
import logging
import re
from collections.abc import Mapping as MappingABC
from dataclasses import dataclass, field, replace
from datetime import UTC, datetime
from typing import TYPE_CHECKING, Any, Protocol

from contracts.store import ViewKey as ContractViewKey
from contracts.succession import (
    SUCCEEDABLE_PRIOR_STATUSES,
    ChangeCause,
    SuccessionInput,
    SuccessionOutcome,
    judge_succession,
)
from harness.quality_review import view_content_id, view_target_key
from observability.trace import current_run_trace
from registry.entity import display_name_key
from registry.identity import EMPTY_IDENTITY, IdentityMap, group_name_reveals
from registry.minting import mint_topic_key
from registry.name_class import counts_as_person
from registry.snapshot import RegistrySnapshot

from pipeline.cast import (
    CastGateEntity,
    CastGateOutcome,
    CastMember,
    members_from_rows,
    spelling_variants,
    token_equivalents,
)
from pipeline.extract.block_payload import payload_without_topic
from pipeline.extract.delta import DeltaFact
from pipeline.extract.line_markers import strip_line_markers
from pipeline.extract.vocab import DELTA_PROVENANCE_COLLECTED, Block, DeltaKind, Lane
from pipeline.materialize import models as mat_models
from pipeline.materialize.node import reveal_name_spellings, reveal_surface_hit
from pipeline.materialize.project import (
    ProjectionContext,
)
from pipeline.process import glossary
from pipeline.process import models as proc_models
from pipeline.process import ports as proc_ports
from pipeline.process import summary as proc_summary
from pipeline.process.glossary import apply_manual_correction, normalize_surface_key
from pipeline.reconcile.reconcile import RevealEvidence, SurfaceLink
from pipeline.reconcile.source_scan import EpisodeProse, scan_prose_reveals
from pipeline.scoring_bridge import collect_entity_refs, payload_text
from pipeline.subtitle.enums import SubtitleFactType
from pipeline.subtitle.ports import AxisPosition, DeltaRef
from pipeline.subtitle.speaker_reveal import first_native_calls

if TYPE_CHECKING:
    from collections.abc import Callable, Iterator, Mapping, MutableMapping, Sequence

    from contracts.succession import SuccessionDecision
    from orchestration.job import JobSpec
    from registry.entity import EntityName
    from registry.store import RegistryStore

    from pipeline.collect.assets import CharacterCast as CollectCharacterCast
    from pipeline.collect.store import InMemoryCollectStore
    from pipeline.collect.store_pg import PostgresCollectStore
    from pipeline.extract.delta import DeltaVersion
    from pipeline.extract.node import EpisodeAxis
    from pipeline.extract.store import DeltaStore
    from pipeline.materialize.ports import ViewStore
    from pipeline.plot_source import PlotSourceResolver
    from pipeline.process.ports import SongCatalog, SongLinkStore
    from pipeline.process.song_link import SongRef
    from pipeline.process.store_pg import PostgresProcessTables
    from pipeline.subtitle.store import SubtitleStore

# subs 매핑 행을 collect `episode_source_mapping`에 실을 때의 (엔트리,파일) 인코딩 구분자.
# 파일명·엔트리명에 나타나지 않는 제어문자(U+001F UNIT SEPARATOR)를 쓴다.
_MAPPING_SEP = "\x1f"
# 출연 목록 이름의 괄호 병기(「Levi Ackerman (リヴァイ・アッカーマン)」) — 원문 대조 전에 뗀다.
_PAREN_SPAN = re.compile(r"\([^)]*\)")
SUBS_SOURCE = "subs"

_LOG = logging.getLogger(__name__)

# 다시 만들어질 뷰 기록이 있는데 그 바뀜을 사람 교정으로 이어받을 수 없는 뷰의 원인 — 사람 해소 종류도 명령
# 축도 아니라서 승계를 닫는다. 그 바뀜은 앞선 「사실만 반영」 잡에서 일어나 이번 잡 원인에 없으므로, 이 원인이
# 빠지면 이번 잡 원인이 무관한 사람 명령뿐일 때 아무도 보지 않은 바뀜이 승인을 이어받는다.
REBUILD_PENDING_UNATTRIBUTED_CAUSE = "rebuild-pending-unattributed"
# 공개 회차 기록의 원인 — 앞당김(가림이 풀림)은 어드민이 저장으로 판정한 사람 해소분이고, 늦춤(새로 가림)은
# 게시본에 새 가림이 생기는 바뀜이라 사람 해소가 아니다(새 판은 재승인 대기, 게시본은 재승인 전까지 그대로).
REVEAL_UNMASK_CAUSE = "reveal-unmask"
REVEAL_MASK_CAUSE = "reveal-mask"


class FoldKeyUnresolved(RuntimeError):
    """enriched delta의 fold 키를 레지스트리 경유로 확정할 수 없다(모든 fold 키는 레지스트리 경유 위반 방지 —
    보고 사항).

    extract 계약은 "모든 fold 키가 레지스트리 스냅샷 경유"를 요구한다. enrich 후보가 기존 엔티티를
    하나도 참조하지 않으면(수용 조건 ⑤는 공집합에 대해 공허 참) 경유할 키가 없다 — 임의 신규 키
    민팅은 ⑤("신규 엔티티 민팅 없음")와 충돌하므로 **명시 실패**로 끊는다(스펙 문면 부재 — 설계 필요).
    """


class EnrichedPayloadShapeUnmapped(RuntimeError):
    """보강 후보 payload를 블록 delta 어휘로 옮기는 규칙이 없다 — 뷰 오염 차단(설계 필요).

    후보 payload는 `{block_type, content, entity_refs}` 스냅샷(enrich 노드가 고정)이고,
    delta payload는 **블록 필드 어휘**다. 스냅샷을 그대로 delta로 적재하면
    `merge_cores`가 그 세 키를 뷰 core에 병합하고, FE view 계약이 `additionalProperties:false`라
    그 회차 이상 **전 경계·전 언어** 뷰가 `schema_reject`로 격리된다(보강 1건이 블록을 게시 경로에서
    통째로 밀어낸다 — 적대 검토 confirmed).

    스냅샷→블록 어휘 변환은 블록별 지식이 필요한데 어느 스펙에도 문면이 없다 — 임의 매핑 대신
    **append 시점에 명시 실패**로 끊어 피해를 그 후보 1건으로 가둔다.
    """


class FoldKeyCollision(RuntimeError):
    """보강 사실의 fold 키가 같은 체인의 기존 사실과 충돌한다 — 조용한 소실 차단(설계 필요).

    fold는 키별 최신 하나만 남긴다(`_latest_per_key`). 같은 (회차×블록) 버전에 같은 fold_key 사실이
    둘이면 **한 쪽이 뷰에서 조용히 사라진다** — 보강분이 사라지든 추출분이 사라지든 데이터 소실이다.
    extract의 "엔티티 = fold 키" 모델과 보강의 "이미 다뤄진 엔티티에 대한 추가 사실"이 구조적으로
    충돌하는 지점이고, 병합 규칙(어느 쪽을 남기나·어떻게 합치나)은 어느 스펙에도 문면이 없다.
    임의 병합·임의 키 분화 대신 **명시 실패**로 끊고 설계 확정을 요구한다.
    """


def delta_id_for(
    anime_id: int, episode_ordinal: int, block: str, fold_key: str, body_hash: str
) -> str:
    """delta 단위 id(체인 스코프 + 본문 해시 결정적 합성 — 모듈 docstring 규약).

    `body_hash`는 기본값을 두지 않는다 — 빠뜨린 호출부가 조용히 옛 형태의 키를 만들면 그 소비처만
    재계산 스킵에 갇히고(무증상) 다른 소비처와 키가 갈린다. 결손은 호출 시점에 터지는 편이 낫다.
    """
    if not body_hash:
        msg = (
            f"delta 단위 id에 본문 해시가 없다(anime={anime_id} n={episode_ordinal} "
            f"block={block!r} fold={fold_key!r}) — 해시 없는 키는 재추출 후에도 같은 값이라 "
            "파생물이 옛 본문에 묶인다."
        )
        raise ValueError(msg)
    return f"{anime_id}:{episode_ordinal}:{block}:{fold_key}:{body_hash}"


def enriched_block_value(payload: Mapping[str, Any]) -> str:
    """보강 payload가 선언한 **정규화된** 블록 값(`ExtractDeltaPort._resolve_block`과 단일 정의).

    append 결과를 재물질화 트리거로 옮기는 쪽(컴포지션 루트)이 이 정규화를 따로 구현하면, 공백이
    섞인 선언값(`" episode_summary"`)에서 적재 블록과 트리거 블록이 갈라져 **후보 뷰 키의 block_type이
    실제 뷰와 어긋난다** — 재물질화가 조용히 0이 되는 방향이라 산식을 한 곳에 둔다.
    """
    return str(payload.get("block_type") or "").strip()


def iter_active_facts(
    delta_store: DeltaStore,
    anime_id: int,
    ordinals: Sequence[int],
    blocks: Sequence[Block],
) -> Iterator[tuple[DeltaVersion, DeltaFact]]:
    """활성 버전의 delta 사실 전량(결정적 순서 — 회차 오름차순 × 블록 선언 순서).

    `DeltaStore` 포트에 체인 열거 표면이 없어(append/active/all 뿐) **회차축 × 선택 블록**으로
    열거한다 — 회차축·블록 선택 집합이 곧 체인 우주라 누락이 없다(collect·onboarding_config 권위).
    """
    for ordinal in ordinals:
        for block in blocks:
            version = delta_store.active_version(anime_id, ordinal, block)
            if version is None:
                continue
            for fact in version.facts:
                yield version, fact


# ── collect → extract ────────────────────────────────────────────────
@dataclass(frozen=True)
class CollectSourceProvider:
    """extract `SourceProvider` — collect `source_chunk`의 살균 프로즈를 줄 단위로 공급.

    줄 분해는 `grounding.number_lines`와 동형(`split("\\n")`)이어야 라인 인용 앵커가 정합한다(모델 사전지식
    근거 금지).
    """

    store: InMemoryCollectStore | PostgresCollectStore

    def lines(self, anime_id: int, episode_ordinal: int) -> Sequence[str]:
        chunk = self.store.get_source_chunk(anime_id, episode_ordinal)
        if chunk is None:
            return ()
        return tuple(chunk.sanitized_text.split("\n"))


@dataclass(frozen=True)
class CollectAxisProvider:
    """extract `AxisProvider` — collect `episode_axis`의 요청 구간 회차 + 레인/필러 스탬프."""

    store: InMemoryCollectStore | PostgresCollectStore

    def episodes(self, job: JobSpec) -> Sequence[EpisodeAxis]:
        from pipeline.extract.node import EpisodeAxis as _EpisodeAxis

        return [
            _EpisodeAxis(
                episode_ordinal=entry.ordinal,
                lane=Lane(entry.classification),
                filler_arc_id=entry.filler_arc_id,
            )
            for entry in self.store.get_axis(job.anime_id)
            if job.episode_range.covers(entry.ordinal)
        ]


# ── collect → subtitle(NameSurfacePort) ──────────────────────────────
@dataclass(frozen=True)
class CollectNameSurfaces:
    """subtitle `NameSurfacePort` — 수집된 캐릭터 이름 2표기를 결정적 스캔 대상으로 공급한다.

    라틴·원어를 **둘 다** 낸다. 어느 쪽이 자막과 만나는지는 작품·트랙마다 갈리고(원어 자막은 가나
    표기와, 로마자 트랙은 라틴 표기와 만난다), 한쪽만 내면 그 조합에서 스캔 축이 통째로 0이 된다.
    표기 적격(짧은 CJK 배제 등)은 스캔 쪽이 판정한다 — 여기서 한 번 더 거르면 같은 규칙이 두 곳에
    갈려 앉는다.
    """

    store: InMemoryCollectStore | PostgresCollectStore

    def character_cast(self, anime_id: int) -> list[CollectCharacterCast]:
        return list(self.store.get_character_cast(anime_id))

    def known_name_surfaces(self, anime_id: int) -> list[str]:
        surfaces: dict[str, None] = {}
        for row in self.store.get_character_names(anime_id):
            for surface in (row.name_full, row.name_native):
                text = (surface or "").strip()
                if text:
                    surfaces.setdefault(text, None)
        return list(surfaces)


class NamePolicyReader(Protocol):
    """이름 정책 행 읽기 경계 — process 저장소(인메모리·PG) 공통 표면."""

    def name_policy_rows(self, anime_id: int) -> list[proc_models.NamePolicyRow]: ...


@dataclass(frozen=True)
class CombinedNameSurfaces:
    """subtitle `NameSurfacePort` — 수집 캐릭터 2표기 ∪ 이름 정책 행의 표면·원어 병기(readings).

    derive의 결정적 이름 스캔 우주를 정책 표(이름 우주 중앙화의 영속분)로 넓힌다: 로스터가 선언한
    표기(KO 표시명·로마자 병기)와 원어 병기(readings)가 전부 스캔 대상이 된다. 자막이 그중 어느
    표기로든 이름을 부르면 그 회차가 결정적 사실로 남고, 정책 산출이 같은 표기 대조로 그 행의 노출
    회차를 내린다 — LLM 파생에만 얹혀 있던 비인물(로스터 유래) 이름의 노출 근거 축이 결정적이 된다.

    정책 표는 process(④)가 채우고 derive(②′)가 앞이므로 **온보딩 첫 잡은 수집 캐릭터 축만**
    스캔하고, 로스터 표기는 다음 잡(증분·재실행)부터 스캔된다 — 그 사이는 종전과 동일하게 LLM
    축·sentinel이 받고, 근거는 늘기만 하므로 정책 병합의 단조 규약과 어긋나지 않는다.
    표기 적격(짧은 CJK 배제 등)은 스캔 쪽이 판정한다(`CollectNameSurfaces`와 같은 근거).
    """

    collect: InMemoryCollectStore | PostgresCollectStore
    policies: NamePolicyReader

    def character_cast(self, anime_id: int) -> list[CollectCharacterCast]:
        return list(self.collect.get_character_cast(anime_id))

    def known_name_surfaces(self, anime_id: int) -> list[str]:
        surfaces: dict[str, None] = {}
        for row in self.collect.get_character_names(anime_id):
            for surface in (row.name_full, row.name_native):
                text = (surface or "").strip()
                if text:
                    surfaces.setdefault(text, None)
        for policy in self.policies.name_policy_rows(anime_id):
            for surface in (*policy.all_surfaces(), *policy.readings):
                text = (surface or "").strip()
                if text:
                    surfaces.setdefault(text, None)
        return list(surfaces)


def _policy_value(row: proc_models.NamePolicyRow) -> tuple[int | None, str | None]:
    """잡 쓰기 가드가 비교하는 줄 값 — 공개 회차·근거(사람 저장·되돌리기가 바꾸는 두 열)."""
    return (row.reveal_start, row.reveal_basis)


def _episode_prose(
    collect: InMemoryCollectStore | PostgresCollectStore,
    plot_source: PlotSourceResolver | None,
    anime_id: int,
    ordinals: Sequence[int],
) -> list[tuple[int, str]]:
    """(회차, 줄거리 글) — 해석기가 있으면 회차 원천을 따르고(자막 원천은 줄거리 ∪ 위키), 없으면 위키 글만.

    정합 스캔·이름 정책 줄거리 축·원천 이름 목록이 같은 함수를 지난다 — 세 곳이 다른 글을 보면 같은 이름이
    한쪽에서는 열리고 다른 쪽에서는 원천 밖으로 걸린다.
    """
    if plot_source is not None:
        return plot_source.prose_by_episode(anime_id, ordinals)
    out: list[tuple[int, str]] = []
    for ordinal in ordinals:
        chunk = collect.get_source_chunk(anime_id, ordinal)
        if chunk is not None and chunk.sanitized_text:
            out.append((ordinal, chunk.sanitized_text))
    return out


# ── collect → subtitle(EpisodeAxisPort) ──────────────────────────────
@dataclass(frozen=True)
class CollectSubtitleAxis:
    """subtitle `EpisodeAxisPort` — 회차축 권위(collect) 읽기 + subs 매핑 행 쓰기(계약 ⓔ).

    subs 확정 매핑은 collect 소유 `episode_source_mapping`에 `source="subs"`로 적재한다
    ("테이블 소유는 collect이나 이 필드군은 각 소스 어댑터가 기록"). 교정 채널(auto/manual)은
    행의 `correction_channel`(0003 `provenance` 컬럼)에 싣는다 — subs 매핑엔 소스 리비전 축이 없어
    `Provenance.revision`에도 같은 값을 남긴다(기존 진단 표면 유지).
    """

    store: InMemoryCollectStore | PostgresCollectStore
    # 회차 줄거리 원천 해석기 — 검역 근거의 위키 성분을 거기서 읽는다(자막 원천 회차도 위키 글만 — 줄거리는
    # 채점 노드가 따로 싣는다). 미주입이면 수집 청크를 직접 읽는다(같은 결과 — 픽스처 경로).
    plot_source: PlotSourceResolver | None = None

    def aired_ordinals(self, anime_id: int) -> list[int]:
        return [entry.ordinal for entry in self.store.get_axis(anime_id)]

    def axis_positions(self, anime_id: int) -> list[AxisPosition]:
        """축 행의 시즌 좌표까지 그대로 전달 — 시즌 로컬 파일 번호를 통산으로 옮기는 유일한 재료다."""
        return [
            AxisPosition(ordinal=entry.ordinal, season=entry.season, in_season_no=entry.in_season_no)
            for entry in self.store.get_axis(anime_id)
        ]

    def max_aired_ordinal(self, anime_id: int) -> int | None:
        ordinals = self.aired_ordinals(anime_id)
        return max(ordinals) if ordinals else None

    def record_subs_mapping(
        self, anime_id: int, entry: str, file: str, ordinal: int, provenance: str
    ) -> None:
        from adapters.base import Provenance

        from pipeline.collect.store import SourceMapping

        self.store.put_source_mapping(
            SourceMapping(
                anime_id=anime_id,
                source=SUBS_SOURCE,
                source_key=f"{entry}{_MAPPING_SEP}{file}",
                episode_ordinal=ordinal,
                provenance=Provenance(source=SUBS_SOURCE, revision=provenance),
                correction_channel=provenance,
            )
        )

    def subs_ordinal(self, anime_id: int, entry: str, file: str) -> int | None:
        wanted = f"{entry}{_MAPPING_SEP}{file}"
        for mapping in self.store.get_source_mappings(anime_id):
            if mapping.source == SUBS_SOURCE and mapping.source_key == wanted:
                return mapping.episode_ordinal
        return None

    def subs_mapping_is_manual(self, anime_id: int, entry: str, file: str) -> bool:
        from pipeline.collect.store import CHANNEL_MANUAL

        wanted = f"{entry}{_MAPPING_SEP}{file}"
        for mapping in self.store.get_source_mappings(anime_id):
            if mapping.source == SUBS_SOURCE and mapping.source_key == wanted:
                return mapping.correction_channel == CHANNEL_MANUAL
        return False

    def manual_file_url(self, anime_id: int, episode_ordinal: int) -> str | None:
        for mapping in self.store.get_source_mappings(anime_id):
            if (
                mapping.source == SUBS_SOURCE
                and mapping.episode_ordinal == episode_ordinal
                and mapping.file_url
            ):
                return mapping.file_url
        return None

    def subs_files_for(self, anime_id: int, episode_ordinal: int) -> list[tuple[str, str]]:
        out: list[tuple[str, str]] = []
        for mapping in self.store.get_source_mappings(anime_id):
            if mapping.source != SUBS_SOURCE or mapping.episode_ordinal != episode_ordinal:
                continue
            entry, _, file = mapping.source_key.partition(_MAPPING_SEP)
            out.append((entry, file))
        return out

    def fandom_evidence(self, anime_id: int, episode_ordinal: int) -> list[str]:
        """union의 Fandom 성분 — 살균 프로즈 줄(원문 아님·살균 산출, 원문 비저장 무저촉).

        자막 원천 회차도 위키 글(예고문)만이다 — 그 회차의 줄거리는 채점 노드가 자기 이름표로 따로 싣는다.
        """
        if self.plot_source is not None:
            return self.plot_source.fandom_lines(anime_id, episode_ordinal)
        chunk = self.store.get_source_chunk(anime_id, episode_ordinal)
        if chunk is None:
            return []
        return [line for line in chunk.sanitized_text.split("\n") if line.strip()]


# ── extract → subtitle(DeltaPort · 마커 #8) ──────────────────────────
@dataclass
class ExtractDeltaPort:
    """subtitle `DeltaPort` — extract 버전 체인 읽기 + enriched delta append(마커 #8).

    **멱등 계약의 간극**: 보강 계약은 `dedup_key` 재append가 **기존 delta_id를 반환**(멱등)하기를
    요구하고(at-least-once 명령 소화의 크래시 창 커버), `append_version`은 **무조건 새 버전을
    append**한다(append-only). 그래서 이 브리지가 dedup 색인을 들고 그 사이를 메운다.
    색인은 주입 seam(`dedup_index`)이다 — PG 치환 시 `(anime_id, dedup_key)` 유니크 인덱스가 필요하다.

    **facts 병합**: enriched 버전은 체인 (작품, 회차, 블록)의 **활성 버전 facts + 보강 사실**로 append
    한다. 활성 포인터가 새 버전으로 넘어가므로(델타는 추가 전용·과거 불변) 보강 사실만 담으면 그
    (회차×블록)의 추출 사실이
    fold에서 통째로 사라진다 — 병합이 P2와 fold 계약을 동시에 만족하는 유일한 형태다(문면 부재·판단).
    """

    delta_store: DeltaStore
    registry: RegistryStore
    ordinals: Callable[[int], Sequence[int]]
    blocks: Sequence[Block]
    lanes: Callable[[int, int], tuple[Lane, str | None]] | None = None
    dedup_index: MutableMapping[tuple[int, str], str] = field(default_factory=dict)

    # ── 읽기 ────────────────────────────────────────────────────────
    def deltas(self, anime_id: int) -> list[DeltaRef]:
        identity = self.registry.identity(anime_id)
        return [
            self._ref(anime_id, version, fact, identity)
            for version, fact in iter_active_facts(
                self.delta_store, anime_id, self.ordinals(anime_id), self.blocks
            )
        ]

    def get_delta(self, anime_id: int, delta_id: str) -> DeltaRef | None:
        for ref in self.deltas(anime_id):
            if ref.delta_id == delta_id:
                return ref
        return None

    @staticmethod
    def _ref(
        anime_id: int, version: DeltaVersion, fact: DeltaFact, identity: IdentityMap = EMPTY_IDENTITY
    ) -> DeltaRef:
        refs = (fact.fold_key, *collect_entity_refs(fact.payload))
        return DeltaRef(
            delta_id=delta_id_for(
                anime_id,
                version.episode_ordinal,
                version.block.value,
                fact.fold_key,
                version.body_hash,
            ),
            anime_id=anime_id,
            episode_ordinal=version.episode_ordinal,
            block_type=version.block.value,
            content=payload_text(fact.payload),
            # fold 키(주체) + payload 참조 — 검역의 엔티티 대조·미래 증거 선별 축(중복 제거·순서 유지).
            # 병합 무리 구성원도 싣는다: 대조는 목록의 (id, 이름) 행을 이 집합으로 거르는데, 목록은
            # 이름마다 그 이름을 가진 물리 id로 나온다 — 대표 키 사실이 구성원 이름의 인용을 못 알아보면
            # 정당한 인용이 무관 판정을 받는다. 모델에게 보이는 본문(`content`)은 저장 그대로다.
            entity_ids=tuple(
                dict.fromkeys(
                    (
                        *refs,
                        *(m for ref in refs for m in identity.members(identity.canonical(ref))),
                    )
                )
            ),
            provenance=version.provenance,
        )

    # ── promote append(마커 #8) ─────────────────────────────────────
    def append_enriched_delta(
        self,
        anime_id: int,
        payload: dict,
        provenance: str,
        reveal_ordinal: int,
        dedup_key: str | None = None,
    ) -> str:
        if dedup_key is not None:
            existing = self.dedup_index.get((anime_id, dedup_key))
            if existing is not None:
                return existing  # 멱등 — 동일 키 재append는 기존 id(중복 append 0).

        block = self._resolve_block(payload)
        identity = self.registry.identity(anime_id)
        fold_key = self._resolve_fold_key(anime_id, payload)
        view_payload = self._to_delta_payload(payload)
        active = self.delta_store.active_version(anime_id, reveal_ordinal, block)
        self._guard_fold_key_collision(fold_key, active, anime_id, reveal_ordinal, block, identity)
        lane, arc = self._lane(anime_id, reveal_ordinal, active)
        fact = DeltaFact(
            block=block,
            kind=DeltaKind.NEW,  # 보강 = coverage-gap 신규 사실(강화·소멸은 추출 경로 소관).
            fold_key=fold_key,
            payload=view_payload,
            citations=(),  # 줄 앵커는 후보 레코드(`line_anchors`)가 보유 — delta는 파생분만.
        )
        base_facts = list(active.facts) if active is not None else []
        version = self.delta_store.append_version(
            anime_id=anime_id,
            episode_ordinal=reveal_ordinal,
            block=block,
            lane=lane,
            filler_arc_id=arc,
            facts=[*base_facts, fact],
            reasoning_citations=active.reasoning_citations if active is not None else (),
            provenance=provenance,
            # 원천 판은 그 체인이 추출 때 읽은 판 그대로다 — 보강 사실은 줄 앵커가 없어 지문도 없다.
            source_ref=active.source_ref if active is not None else None,
        )
        # 방금 append한 **그 버전**의 본문 해시로 id를 세운다 — 보강 사실이 붙은 새 본문이라 옛 버전의
        # 해시를 쓰면 승격분이 옛 파생물에 흡수된다.
        delta_id = delta_id_for(
            anime_id, version.episode_ordinal, block.value, fold_key, version.body_hash
        )
        if dedup_key is not None:
            self.dedup_index[(anime_id, dedup_key)] = delta_id
        return delta_id

    # 후보 스냅샷 키(enrich 노드 고정 형태) — 블록 delta 어휘가 아니다. `fact_refs`는 참조 사실
    # 안정 키의 감사 기록이다 — 이 상수에서 빠지면 참조 목록이 블록 delta 본문으로 적재돼 FE 뷰
    # 계약(additionalProperties:false)을 오염시킨다(enrich의 스냅샷 조립과 반드시 함께 움직인다).
    _CANDIDATE_ENVELOPE = frozenset({"block_type", "content", "entity_refs", "fact_refs"})

    def _resolve_block(self, payload: Mapping[str, Any]) -> Block:
        """블록 = payload 선언값. 닫힌 어휘 밖·결손이면 명시 실패(다른 체인 오배선 차단).

        `self.blocks[0]` 같은 조용한 폴백은 보강 사실을 **엉뚱한 블록 체인**에 적재해 그 블록 뷰를
        오염시킨다(`_parse_enrich`가 항상 키를 채우므로 노드측 폴백은 이미 죽은 코드다).
        """
        raw = enriched_block_value(payload)
        try:
            return Block(raw)
        except ValueError as exc:
            allowed = sorted(b.value for b in self.blocks)
            msg = f"보강 payload block_type 무효: {raw!r} (조립 블록 선택 집합 {allowed})"
            raise ValueError(msg) from exc

    def _to_delta_payload(self, payload: Mapping[str, Any]) -> dict[str, Any]:
        """후보 스냅샷 → delta payload. 스냅샷만 담긴 후보는 변환 규칙 부재로 명시 실패(뷰 오염 차단)."""
        body = {k: v for k, v in payload.items() if k not in self._CANDIDATE_ENVELOPE}
        if not body:
            msg = (
                "보강 후보 payload가 스냅샷 키(block_type·content·entity_refs·fact_refs)뿐이라 블록 "
                "delta 어휘로 옮길 수 없다 — 스냅샷을 그대로 적재하면 FE view 계약"
                "(additionalProperties:false)에서 그 회차 이상 전 뷰가 schema_reject 격리된다. "
                "스냅샷→블록 어휘 변환 규칙 스펙 미정의."
            )
            raise EnrichedPayloadShapeUnmapped(msg)
        return body

    @staticmethod
    def _guard_fold_key_collision(
        fold_key: str,
        active: DeltaVersion | None,
        anime_id: int,
        ordinal: int,
        block: Block,
        identity: IdentityMap = EMPTY_IDENTITY,
    ) -> None:
        """같은 체인의 기존 사실과 fold 키가 겹치면 명시 실패(fold 키별 최신 접기의 조용한 소실 차단).

        겹침은 대표 id로 본다 — 원천 키로 적힌 옛 사실과 대표 키의 보강 사실은 저장 키가 달라도 읽을 때
        한 카드로 접혀 한쪽이 버려진다.
        """
        if active is None:
            return
        target = identity.canonical(fold_key)
        if any(identity.canonical(fact.fold_key) == target for fact in active.facts):
            msg = (
                f"보강 fold 키 충돌(anime={anime_id}, n={ordinal}, block={block.value}, "
                f"key={fold_key!r}) — 같은 키 사실이 이미 활성 버전에 있어 fold가 한 쪽을 버린다. "
                "병합 규칙이 스펙 미정의 — 설계 확정 필요."
            )
            raise FoldKeyCollision(msg)

    def _resolve_fold_key(self, anime_id: int, payload: Mapping[str, Any]) -> str:
        """fold 키 = 후보가 참조하는 **레지스트리 실재 엔티티** 중 결정적 첫 키(모든 fold 키는 레지스트리
        경유).

        수용 조건 ⑤가 「참조가 있고 전부 레지스트리 실재」를 강제하므로 자동 승격 경로에서는 여기
        도달할 수 없다(빈 참조는 ⑤에서 이미 탈락한다 — 종전엔 공진리 통과라 5종 전부 통과인 채
        여기서 터졌다, 실측 159건). 참조가 없거나 스냅샷에 없으면 경유할 키가 없다 →
        `FoldKeyUnresolved`(임의 민팅 금지) — 늦은 promote 명령 소화 경로의 방어로 남는다.
        """
        snapshot = self.registry.snapshot(anime_id)
        refs = sorted(str(r) for r in (payload.get("entity_refs") or ()))
        for ref in refs:
            if snapshot.has(ref):
                # 병합된 원천 id면 대표 id로 적는다 — 추출 민팅과 같은 규칙(병합 뒤 사실은 대표에 쌓인다).
                return snapshot.identity.canonical(ref)
        msg = (
            f"enriched delta fold 키 확정 불가(anime={anime_id}, refs={refs}) — 레지스트리 경유 키 부재"
            "(P10). 참조 없는 보강 후보의 키 규약은 스펙 미정의 — 설계 확정 필요."
        )
        raise FoldKeyUnresolved(msg)

    def _lane(
        self, anime_id: int, ordinal: int, active: DeltaVersion | None
    ) -> tuple[Lane, str | None]:
        """레인 스탬프는 코드가 찍는다(회차 좌표는 코드 스탬프) — 같은 체인 활성 버전 우선, 없으면 축
        스탬프."""
        if active is not None:
            return active.lane, active.filler_arc_id
        if self.lanes is not None:
            return self.lanes(anime_id, ordinal)
        return Lane.CANON, None


# ── collect(음악 자산) → extract(06 delta) · process(링크 카탈로그) ──
# 곡 해설은 delta payload에 싣지 않는다 — 검수 표면 전용 값이고 가이드 뷰 계약에서 내려갔다.
# 위키 표가 주는 것(곡명·가수·종류)만 payload에 앉는다(발명하지 않는 규율 그대로).


@dataclass(frozen=True)
class MusicDeltaAppend:
    """결정론 delta append 산출 — 회차별 append 여부(멱등 스킵 관측). 마커는 호출측이 올린다."""

    appended: tuple[int, ...] = ()  # 새 버전을 append한 회차
    skipped: tuple[int, ...] = ()  # 이미 같은 사실이 활성이라 스킵한 회차(멱등)
    # 자산 행은 둘인데 fold 키가 같은 곡(대소문자·구두점만 다른 곡명 등) — 한 쪽만 실리므로 올린다.
    collisions: tuple[tuple[str, str], ...] = ()


@dataclass(frozen=True)
class MusicDeltaAppender:
    """작품 음악 자산 → 06 블록 **LLM 비경유 결정론 delta**(두 채널의 공용 경로).

    두 채널(위키 카탈로그 수집·수기 등록)이 이 한 경로를 공유한다 — 자산 표에 앉은 뒤로는 유래가
    delta 산출을 가르지 않는다(가르면 수기 등록분만 뷰에 안 실리는 형태가 난다).

    **회차 좌표 = 곡의 첫 등장 회차**다(`AnimeSong.span.start`). 06 fold 정책이 `accumulate`(키별
    최신 ≤N)라 첫 등장 회차에 delta 하나면 그 이후 전 뷰에 실리고, 범위 끝(`lastEpisode`)을 넘은
    경계에서는 뷰 절단이 그 곡을 뺀다 — 뷰는 「그 회차가 방영 범위 안에 든 곡」만 싣는다. 범위를 회차마다
    펼쳐 delta를 찍지 않는 이유는 같은 fold 키가 회차 수만큼 늘 뿐 뷰 산출은 같고(키별 최신 1건), 정렬축
    (`max_episode_touched`)만 "첫 등장"에서 "최근 방영"으로 바뀌기 때문이다.

    **fold 키 = 주제 키 민팅 경로 재사용**(`{작품ID}:music-releases:{곡명 슬러그}`). 곡당
    delta 1건이고 payload 항목도 1건이다(06 `array_bounds` 상한 1 = 주제어 단일성 — 여러 곡을 한
    payload에 담으면 주제어가 첫 곡으로 접혀 키가 순서에 따라 갈린다).

    같은 회차에 이미 활성 버전이 있으면 **그 사실 집합과 대조**해 같으면 스킵한다(재실행이 버전
    체인을 부풀리지 않게 — 증분 잡이 매번 도는 경로다).

    ⚠️ **자산 집합이 줄어드는 방향도 반영해야 한다**. 결정론 유래 활성 버전은 자산 표의 **거울**이라
    자산에서 빠진 곡(위키 표 개정·오등록 철회)·개명된 곡(옛 슬러그)·좌표가 옮겨진 곡(옛 회차 체인)이
    그대로 남으면 뷰가 영구히 스테일해진다. 특히 좌표 이동은 **게이팅 방향 사고**다: 1화로 잘못
    등록한 곡을 377화로 고쳐도 옛 1화 체인이 남아 아직 안 나온 곡이 경계 이전 뷰에 노출된다.
    그래서 자산의 회차뿐 아니라 **작품 축 전체**를 돌며 결정론 유래 버전을 자산에 맞춰 다시 쓴다
    (추가 전용 원칙 무저촉 — 과거 버전은 그대로 두고 새 버전을 append한다. 곡이 하나도 없으면 사실 0건 버전을
    append해 명시적으로 비운다).

    ⚠️ 다른 경로(추출·보강)가 만든 버전의 사실은 **건드리지 않는다**: 그 버전 위에 append할 때는
    기존 사실을 전부 이월한다(결정론 경로가 남의 산출을 지우지 않는다).
    """

    delta_store: DeltaStore
    # 작품 회차 축 — 자산에서 사라진 곡이 **어느 회차 체인에 남아 있는지** 찾으려면 축이 필요하다.
    # 미주입이면 자산이 가리키는 회차만 본다(축소 반영 불가 — 조립은 항상 주입한다).
    ordinals: Callable[[int], Sequence[int]] | None = None
    lanes: Callable[[int, int], tuple[Lane, str | None]] | None = None
    # 잡 실효 끝 회차 — 이 회차까지의 곡만 delta로 앉히고, **거울 갱신도 여기까지만** 돈다.
    # 두 쪽 다 걸어야 하는 이유가 위 거울 의미론에 있다: 자산에서 빠진 곡을 비우는 sweep이 범위 밖까지
    # 돌면, 좁은 범위로 재실행한 잡이 넓은 범위 잡의 산출을 "사라진 곡"으로 읽고 지운다(경계 회귀 =
    # 게시 소실). **범위 밖 곡은 삭제된 곡이 아니라 아직 범위 밖인 곡이다.**
    # 미주입·None 반환 = 상한 없음(종전 동작 — 범위를 모를 때 지우는 쪽으로 실패하지 않는다).
    scope: Callable[[int], int | None] | None = None

    def _scope_end(self, anime_id: int) -> int | None:
        return self.scope(anime_id) if self.scope is not None else None

    def plan(
        self, anime_id: int, songs: Sequence[Any]
    ) -> tuple[dict[int, list[DeltaFact]], tuple[tuple[str, str], ...]]:
        """곡 자산 → (회차 → 그 회차에 실릴 사실 목록) + fold 키 충돌 목록. 순수(쓰기 0)·결정적.

        append와 **존재 검사가 같은 산식을 본다**(러너 2단 검증 ②). 존재 검사가 다른 축을 보면
        재실행마다 "기록 done·산출물 부재" 드리프트 마커가 뜬다 — 실제로는 멱등 스킵인데 관측
        채널이 매 잡 경보를 낸다(관측 신호의 값어치를 갉아먹는 형태).
        """
        by_ordinal: dict[int, dict[str, DeltaFact]] = {}
        claimed: dict[str, str] = {}  # fold 키 → 그 키를 먼저 차지한 곡명
        collisions: list[tuple[str, str]] = []
        scope_end = self._scope_end(anime_id)
        # 입력 순서에 기대지 않는다 — 저장 어댑터마다 정렬 콜레이션이 달라(코드포인트 vs DB 콜레이션)
        # 같은 슬러그를 가진 두 곡 중 **게시되는 쪽**이 저장 매체에 따라 갈린다.
        for song in sorted(songs, key=lambda s: (s.span.start, s.title)):
            if scope_end is not None and song.span.start > scope_end:
                continue  # 아직 범위 밖 — 수기 등록분도 같은 상한을 받는다
            fact = self._fact(anime_id, song)
            owner = claimed.get(fact.fold_key)
            if owner is not None:
                collisions.append((owner, song.title))
                continue
            claimed[fact.fold_key] = song.title
            by_ordinal.setdefault(song.span.start, {})[fact.fold_key] = fact
        planned = {
            ordinal: [facts[key] for key in sorted(facts)]
            for ordinal, facts in sorted(by_ordinal.items())
        }
        return planned, tuple(collisions)

    def is_current(self, anime_id: int, songs: Sequence[Any]) -> bool:
        """이 자산 집합의 delta가 **자산과 정확히 일치**하는가(= append가 무동작인가)."""
        planned, _ = self.plan(anime_id, songs)
        return all(
            self._is_settled(anime_id, ordinal, planned.get(ordinal, ()))
            for ordinal in self._touched_ordinals(anime_id, planned)
        )

    def append(self, anime_id: int, songs: Sequence[Any]) -> MusicDeltaAppend:
        planned, collisions = self.plan(anime_id, songs)
        appended: list[int] = []
        skipped: list[int] = []
        for ordinal in self._touched_ordinals(anime_id, planned):
            facts = planned.get(ordinal, [])
            active = self.delta_store.active_version(anime_id, ordinal, Block.MUSIC_RELEASES)
            if self._is_settled(anime_id, ordinal, facts):
                if active is not None:
                    skipped.append(ordinal)
                continue
            # 결정론 유래 버전의 사실은 **자산의 거울**이라 통째로 갈아 끼운다(빠진 곡 = 사라진다).
            # 다른 경로가 만든 버전 위라면 그 사실은 전부 이월한다(남의 산출을 지우지 않는다).
            carried = (
                []
                if active is None or active.provenance == DELTA_PROVENANCE_COLLECTED
                else [
                    fact
                    for fact in active.facts
                    if fact.fold_key not in {new.fold_key for new in facts}
                ]
            )
            lane, arc = self._lane(anime_id, ordinal, active)
            self.delta_store.append_version(
                anime_id=anime_id,
                episode_ordinal=ordinal,
                block=Block.MUSIC_RELEASES,
                lane=lane,
                filler_arc_id=arc,
                facts=[*carried, *facts],
                provenance=DELTA_PROVENANCE_COLLECTED,
                # 이월한 LLM 곡 사실의 근거가 그 판이라 원천 판을 잇는다(수집 곡 사실 자체는 지문이 없다).
                source_ref=active.source_ref if active is not None else None,
            )
            appended.append(ordinal)
        return MusicDeltaAppend(
            appended=tuple(appended), skipped=tuple(skipped), collisions=collisions
        )

    def _touched_ordinals(
        self, anime_id: int, planned: Mapping[int, Sequence[DeltaFact]]
    ) -> list[int]:
        """자산이 가리키는 회차 + **결정론 delta가 이미 앉아 있는 회차**의 합집합(결정적 오름차순).

        뒤엣것이 있어야 자산에서 사라진 곡·좌표가 옮겨진 곡의 옛 체인을 찾아 비울 수 있다. 단
        **실효 끝 회차까지만** 돈다 — 범위 밖 체인은 이번 잡의 자산이 답할 수 있는 대상이 아니다.
        """
        scope_end = self._scope_end(anime_id)
        touched = set(planned)
        if self.ordinals is not None:
            for ordinal in self.ordinals(anime_id):
                if scope_end is not None and ordinal > scope_end:
                    continue
                version = self.delta_store.active_version(
                    anime_id, ordinal, Block.MUSIC_RELEASES
                )
                if version is not None and version.provenance == DELTA_PROVENANCE_COLLECTED:
                    touched.add(ordinal)
        return sorted(touched)

    def _is_settled(self, anime_id: int, ordinal: int, facts: Sequence[DeltaFact]) -> bool:
        """그 회차 활성 버전이 이미 이 사실 집합과 **정확히 같은가**(부분집합이 아니라 동일).

        부분집합으로 두면 자산이 줄어드는 방향(삭제·개명·좌표 이동)이 표현 불가능해진다 — 옛 사실이
        영원히 활성으로 남아 뷰가 스테일해지고, 좌표 이동은 경계 이전 노출이 된다.
        """
        active = self.delta_store.active_version(anime_id, ordinal, Block.MUSIC_RELEASES)
        if active is None:
            return not facts  # 사실이 없어야 할 회차에 버전이 없는 것은 정상
        if active.provenance != DELTA_PROVENANCE_COLLECTED:
            # 남의 버전 — 우리 사실이 전부 실려 있으면 손대지 않는다(이월 규칙과 같은 축).
            current = {fact.fold_key: dict(fact.payload) for fact in active.facts}
            return all(current.get(f.fold_key) == dict(f.payload) for f in facts)
        return {f.fold_key: dict(f.payload) for f in active.facts} == {
            f.fold_key: dict(f.payload) for f in facts
        }

    @staticmethod
    def _fact(anime_id: int, song: Any) -> DeltaFact:
        mint = mint_topic_key(
            topic=song.title,
            block=Block.MUSIC_RELEASES,
            anime_id=anime_id,
            snapshot=RegistrySnapshot(anime_id=anime_id),
        )
        # `lastEpisode`는 추출 전용이다(artist 동형 — 뷰 계약에 없어 프로젝션이 걷는다). 뷰가 「그 회차에
        # 나온 곡」만 싣는 근거가 곡 범위의 끝이라, 사실에 실어야 범위가 바뀔 때 delta가 바뀌고 그 곡의
        # 뷰가 다시 만들어진다(자산 표만 보고 거르면 범위 교정이 해시 밖에 남는다). None = 개방 범위.
        item: dict[str, Any] = {
            "title": song.title,
            "type": song.kind,
            "artist": song.artist,
            "lastEpisode": song.span.end,
        }
        return DeltaFact(
            block=Block.MUSIC_RELEASES,
            kind=DeltaKind.NEW,
            fold_key=mint.fold_key,
            payload={"music": [item]},
            # 인용 없음 — 근거가 줄거리 라인이 아니라 **작품 음악 표**다(라인 앵커 축 자체가 없다).
            # 그라운딩 후처리는 추출 경로 소관이고 이 경로는 LLM을 타지 않는다(모델 사전지식 근거 금지
            # 무저촉).
            citations=(),
        )

    def _lane(
        self, anime_id: int, ordinal: int, active: DeltaVersion | None
    ) -> tuple[Lane, str | None]:
        """레인 스탬프는 코드가 찍는다(회차 좌표는 코드 스탬프) — 같은 체인 활성 버전 우선, 없으면 축
        스탬프."""
        if active is not None:
            return active.lane, active.filler_arc_id
        if self.lanes is not None:
            return self.lanes(anime_id, ordinal)
        return Lane.CANON, None


@dataclass(frozen=True)
class DeltaSongCatalog:
    """process `SongCatalog` — **활성 06 delta**에서 곡 목록을 낸다(링크 트랙 입력, FR-19).

    자산 표가 아니라 delta를 읽는 이유는 링크가 붙어야 하는 대상이 **게시되는 곡**이라서다: 검수
    큐·재물질화 트리거가 `delta_id`를 축으로 도는데, 자산에서 그 id를 재합성하면 실제
    적재된 delta와 어긋날 여지가 생긴다. `song_key = fold 키`라 링크 행과 뷰 항목이 같은 키를 본다.
    """

    delta_store: DeltaStore
    ordinals: Callable[[int], Sequence[int]]

    def songs(self, anime_id: int) -> list[SongRef]:
        from pipeline.process.song_link import SongRef as _SongRef

        found: dict[str, _SongRef] = {}
        for version, fact in iter_active_facts(
            self.delta_store, anime_id, self.ordinals(anime_id), (Block.MUSIC_RELEASES,)
        ):
            for item in fact.payload.get("music", ()) or ():
                title = str(item.get("title") or "").strip()
                if not title:
                    continue
                found.setdefault(
                    fact.fold_key,
                    _SongRef(
                        anime_id=anime_id,
                        song_key=fact.fold_key,
                        title=title,
                        artist=str(item.get("artist") or "").strip() or None,
                        delta_id=delta_id_for(
                            anime_id,
                            version.episode_ordinal,
                            version.block.value,
                            fact.fold_key,
                            version.body_hash,
                        ),
                        episode=version.episode_ordinal,
                    ),
                )
        return [found[key] for key in sorted(found)]


def _owned_display(
    display_by_owner: Mapping[str, tuple[str, str | None]],
    name: EntityName,
    reveals: Mapping[tuple[str, str], int | None],
) -> str | None:
    """이름 행의 한국어 표기 — 그 엔티티의 글로서리 행이 등재한 이름의 표기.

    글로서리 행은 엔티티당 하나다. 행이 **바로 그 이름**을 등재했으면 그 표기, 옛 병합이 한 엔티티에
    남긴 다른 이름이면 등재된 이름이 **이 이름보다 늦지 않게** 공개될 때만 빌린다 — 이 이름이 보이는
    경계에서는 등재 이름도 이미 공개됐으므로 그 표기가 공개 전 이름을 드러내지 않는다. 그보다 늦게
    공개되는 이름의 표기는 빌리지 않는다(원어 표면 유지).
    """
    found = display_by_owner.get(name.entity_id)
    if found is None:
        return None
    surface_en, display = found
    if display_name_key(surface_en) == display_name_key(name.display_name):
        return display
    listed = reveals.get((name.entity_id, display_name_key(surface_en)))
    own = reveals.get((name.entity_id, display_name_key(name.display_name)))
    if listed is None or own is None or listed > own:
        return None
    return display


def _romanization_key(name: str) -> str:
    """두 표가 서로 다른 로마자 규칙으로 채워져 있어(`Satoru Gojou` 대 `Satoru Gojo`) 잇는 키.

    장음만 접는다 — 그 이상 뭉개면 서로 다른 인물이 한 키로 붙는다.
    """
    folded = "".join(ch for ch in name.lower() if ch.isalnum())
    return folded.replace("ou", "o").replace("uu", "u")


@dataclass(frozen=True)
class RegistryExistencePort:
    """subtitle `RegistryPort` — 수용 조건 ⑤(신규 엔티티 민팅 없음) 검사 + 프롬프트 참조 어휘."""

    registry: RegistryStore
    # 자막이 **실제로 부르는 표기**의 출처. 레지스트리 표시명은 로마자인데 자막 사실 본문은
    # 한자·한글이라, 이 둘이 없으면 매처가 원리적으로 한 번도 안 맞는다(실측: 적중 0).
    collect: Any = None  # character_name — 원어 표기(한자)
    process: Any = None  # glossary_entry — 등재 한국어 표기

    def entity_exists(self, anime_id: int, entity_id: str) -> bool:
        record = self.registry.get_entity(entity_id)
        return record is not None and record.anime_id == anime_id

    def entity_listing(self, anime_id: int, *, reveal_ordinal: int) -> list[tuple[str, str]]:
        """reveal ≤ 회차인 (엔티티 id, 표시명) — 이름 행 단위(가면·본명이 각자 행으로 실린다).

        가면 표기도 싣는 이유는 자막이 부르는 이름이 그 시점의 표기이기 때문이다 — 본명만 주면
        모델이 자막 속 가면 호칭을 어느 id에도 못 잇는다. 미래 이름은 reveal 필터가 거른다.

        ⚠️ **같은 이유로 원어·한국어 표기도 싣는다.** 레지스트리 표시명은 로마자(`Satoru Gojo`)인데
        자막 사실 본문은 한자와 한글이 섞인 문장(`五条가 현장에 온다`)이다. 로마자로 한자를 찾으니
        적중이 0이었고, 그 결과 검역의 인용 엔티티 대조가 통째로 면제로 빠지고(어떤 번호든 통과)
        미래 증거 선별의 delta별 라운드로빈도 함께 죽었다(40칸 중 27칸이 균등 표집으로 넘어갔다 —
        어느 delta에도 필요 없어서가 아니라 순서상 밀려서 잘리므로 진짜 누출의 핵심 증거가 잘릴
        수 있다).

        성(姓)만도 함께 싣는다 — 자막은 전체 이름보다 성을 훨씬 자주 쓴다(실측: `五条悟` 5건 대
        `五条` 25건). 두 글자 한자는 매처 자격을 통과하므로 그대로 축이 된다.
        """
        rows = {
            (name.entity_id, name.display_name)
            for name in self.registry.all_names(anime_id)
            if name.reveal_episode <= reveal_ordinal
        }
        for entity_id, surface in self._local_surfaces(anime_id, {e for e, _ in rows}):
            rows.add((entity_id, surface))
        return sorted(rows)

    def _local_surfaces(self, anime_id: int, entity_ids: set[str]) -> set[tuple[str, str]]:
        """레지스트리 엔티티에 이어 붙일 원어·한국어 표기.

        원어 표기는 수집 테이블에 있는데 두 표가 서로 다른 로마자 규칙으로 채워져 있어(`Satoru
        Gojou` 대 `Satoru Gojo`) 슬러그로도 이름으로도 그냥은 안 붙는다 — 장음 표기만 접어 잇는다.
        한국어 표기는 등재 행이 레지스트리 슬러그를 그대로 쓰므로 곧바로 붙는다.
        """
        out: set[tuple[str, str]] = set()
        if self.process is not None:
            with contextlib.suppress(Exception):
                for entry in self.process.glossary_entries(anime_id):
                    if entry.entity_id in entity_ids and entry.display_ko:
                        out.add((entry.entity_id, entry.display_ko))
        if self.collect is None:
            return out
        with contextlib.suppress(Exception):
            by_name = {
                _romanization_key(name.display_name): name.entity_id
                for name in self.registry.all_names(anime_id)
                if name.entity_id in entity_ids
            }
            for row in self.collect.get_character_names(anime_id):
                entity_id = by_name.get(_romanization_key(row.name_full))
                native = (row.name_native or "").strip()
                if entity_id is None or not native:
                    continue
                out.add((entity_id, native))
                if len(native) > 2:
                    # 성만·이름만을 **둘 다** 싣는다. 자막이 어느 쪽을 쓰는지는 인물마다 다르다 —
                    # 실측 live9: 「五条悟」는 성(五条) 25건 대 전체 5건인데, 「虎杖悠仁」는
                    # 이름(悠仁) 29건 대 성(虎杖) 6건이다. 한쪽만 고르면 그 반대 인물이 통째로
                    # 안 잡히고, 그러면 그 인물을 말하는 자막이 「무관」으로 판정돼 정당한 인용이
                    # 무효가 된다. 한 글자 조각은 매처 자격에서 이미 걸러진다.
                    out.add((entity_id, native[:2]))
                    if len(native) >= 4:  # 한 글자 조각은 축이 못 된다(매처 자격에도 미달).
                        out.add((entity_id, native[2:]))
        return out


# ── subtitle → reconcile(reveal 근거) ────────────────────────────────
def name_reveal_episode(fact) -> int:
    """이름 노출 사실이 가리키는 **컷오프 회차** — 예고 구간 사실은 다음 화로 센다.

    예고 대사는 정의상 다음 화 내용이라, 그 이름이 이 회차에 공개됐다고 세면 미래 이름이 이 회차
    뷰에서 열린다. 회차 좌표를 한 칸 미는 것이 그 통로를 닫는 최소 조치이고, 다음 화 뷰에서는
    정상 근거로 남는다.
    """
    return fact.episode_ordinal + 1 if fact.is_preview else fact.episode_ordinal


def name_exposure_derive_facts(anime_id: int, facts) -> list[proc_models.DeriveFact]:
    """자막 사실 → 이름 정책의 자막 축 입력(표면이 있는 이름 공개 사실만, 예고 사실은 다음 화).

    정책 입력을 읽는 자리와 재처리 명령의 정책 모의가 같은 변환을 쓴다 — 모의만 다른 변환을 쓰면 모의
    결과가 실제 잡과 갈린다.
    """
    return [
        proc_models.DeriveFact(
            anime_id=anime_id,
            episode=name_reveal_episode(fact),
            surface=fact.name_surface,
            is_name_exposure=True,
            track_provenance=fact.track,
        )
        for fact in facts
        if fact.fact_type == SubtitleFactType.NAME_REVEAL.value and fact.name_surface
    ]


@dataclass(frozen=True)
class SubtitleRevealEvidence:
    """reconcile `evidence` 콜러블 — derive 이름 **표면 필드**를 reveal 하향 근거로 공급(선행 입력).

    근거 토큰은 서술(`content`)이 아니라 표면(`name_surface`)이다 — 서술은 회차마다 형식·언어가 갈려
    어떤 표시명과도 정규화 일치하지 않으므로 하향이 구조적으로 전부 불발이었다. 표면이 비어 있으면
    그 사실은 근거가 아니다(모델이 계약을 못 지킨 회차 — 하향 없음 = 계속 마스킹).
    """

    store: SubtitleStore
    ordinals: Callable[[int], Sequence[int]]

    def __call__(self, job: JobSpec) -> Sequence[RevealEvidence]:
        out: list[RevealEvidence] = []
        for ordinal in self.ordinals(job.anime_id):
            for fact in self.store.active_facts(job.anime_id, ordinal):
                if fact.fact_type != SubtitleFactType.NAME_REVEAL.value or not fact.name_surface:
                    continue
                out.append(
                    RevealEvidence(
                        token=fact.name_surface, reveal_episode=name_reveal_episode(fact)
                    )
                )
        return out


@dataclass(frozen=True)
class SourceProseRevealEvidence:
    """reconcile `evidence` 콜러블 — 회차별 줄거리 원문의 이름 등장 스캔(레지스트리 축).

    도입 회차가 「엔티티를 처음 민팅한 회차」로만 잡히면, 줄거리가 이미 그 이름을 쓴 회차는 도입 전으로
    남아 전 블록이 가려진다. 이미 적재된 살균 프로즈를 게이트 매처로 훑어 그 과차단을 되돌린다
    (lower-only — 판정은 정합의 기존 하향 규율이 한다).
    """

    collect: InMemoryCollectStore | PostgresCollectStore
    registry: RegistryStore
    ordinals: Callable[[int], Sequence[int]]
    links: Callable[[JobSpec], Sequence[SurfaceLink]] | None = None
    # 회차 줄거리 원천 해석기 — 자막 원천 회차는 검사 통과 줄거리 ∪ 위키 글을 훑는다. 미주입이면 위키 글만.
    plot_source: PlotSourceResolver | None = None

    def __call__(self, job: JobSpec) -> Sequence[RevealEvidence]:
        anime_id = job.anime_id
        episodes = _episode_prose(self.collect, self.plot_source, anime_id, self.ordinals(anime_id))
        prose = [EpisodeProse(episode_ordinal=ordinal, text=text) for ordinal, text in episodes]
        return scan_prose_reveals(
            names=self.registry.all_names(anime_id),
            prose=prose,
            surface_links=() if self.links is None else self.links(job),
        )


@dataclass(frozen=True)
class CombinedRevealEvidence:
    """reconcile `evidence` 콜러블 합성 — 자막 축과 원문 축을 한 근거 목록으로 잇는다.

    두 축은 서로를 대체하지 않는다: 자막은 대사에서 불린 이름을, 줄거리는 서술에 쓰인 이름을 낸다.
    하향은 lower-only라 합집합이 곧 「가장 이른 등장」이 된다.
    """

    sources: tuple[Callable[[JobSpec], Sequence[RevealEvidence]], ...]

    def __call__(self, job: JobSpec) -> Sequence[RevealEvidence]:
        out: list[RevealEvidence] = []
        for source in self.sources:
            out.extend(source(job))
        return out


@dataclass(frozen=True)
class GlossarySurfaceLinks:
    """reconcile `links` 콜러블 — 글로서리가 산출한 KO 표기를 레지스트리 표시명에 잇는다.

    자막 표면(KO·JA)과 레지스트리 표시명(EN)은 스크립트가 달라 정규화로는 영원히 만나지 않는다.
    두 축을 잇는 대응이 실재하는 곳은 글로서리 행 하나뿐이다 — 그 행이 「이 엔티티의 영어 표시명은
    이 KO 표기다」를 이미 판정해 뒀다. 폐용 표기(수기 교정 이전 등재분)도 함께 싣는다: 그 표기로
    적재된 옛 자막 표면이 남아 있고, 연결이 끊기면 그 근거만 조용히 사라진다.

    **철회 행은 싣지 않는다**(0121): 그 표기는 어드민이 「쓰지 말라」고 판정한 값이라 연결의 근거가
    되지 못한다 — 남기면 철회된 표기가 자막 표면을 계속 엔티티에 묶어 마스킹·도입 회차 하향이 그
    표기 위에서 계속 돈다.
    """

    process: proc_ports.ProcessRepository
    registry: RegistryStore

    def __call__(self, job: JobSpec) -> Sequence[SurfaceLink]:
        anime_id = job.anime_id
        display_names = {
            (name.entity_id, name.display_name) for name in self.registry.all_names(anime_id)
        }
        out: list[SurfaceLink] = []
        for entry in self.process.glossary_entries(anime_id):
            if entry.is_withdrawn:
                continue
            if (entry.entity_id, entry.surface_en) not in display_names:
                continue  # 레지스트리에 그 표시명 행이 없으면 지목할 대상이 없다
            for surface in (entry.display_ko, *entry.superseded_display_ko):
                if surface:
                    out.append(
                        SurfaceLink(
                            surface=surface,
                            entity_id=entry.entity_id,
                            display_name=entry.surface_en,
                        )
                    )
        return out


# ── process 소유 4테이블(인메모리 어댑터 — PG 치환 seam) ──────────────
@dataclass
class ProcessTables:
    """process 소유 테이블(embedding·glossary_entry·glossary_manual_term·name_exposure_policy·
    reading_summary) 어댑터.

    쓰기 의미론은 포트 docstring 계약 그대로다 — 임베딩은 content-addressed 멱등 + 권위적 정리
    (`prune_embeddings`), 이름 정책은 **upsert만**(삭제 없음 — fail-safe), 요약·격리는 권위적 교체.
    수기 사전(0044)은 **등록형**이라 파이프라인은 읽기만 하고 쓰기는 계약 ⑤ 표면이 한다.
    """

    embeddings: dict[str, proc_models.EmbeddingChunk] = field(default_factory=dict)
    glossary: list[proc_models.GlossaryEntry] = field(default_factory=list)
    policies: list[proc_models.NamePolicyRow] = field(default_factory=list)
    reveal_changes: list[proc_models.NameRevealChange] = field(default_factory=list)
    summaries: dict[str, proc_models.ReadingSummary] = field(default_factory=dict)
    isolations: dict[tuple, proc_models.SummaryIsolation] = field(default_factory=dict)
    summary_hashes: dict[int, str] = field(default_factory=dict)
    glossary_hashes: dict[int, str] = field(default_factory=dict)
    # 수기 사전 — (anime_id, 정규화 표면) → 등재 행. 키가 정규화 표면인 것이 PG 생성 열
    # `surface_key`와 같은 유일성 축이다(「Red Line」/「Red-Line」 한 등재로 수렴 — 0044).
    # 값이 표기 하나가 아니라 행인 이유는 어드민 읽기 표면이 원 표면·등재자·시각까지 싣기 때문이다.
    manual_dict: dict[tuple[int, str], proc_models.ManualTermRecord] = field(default_factory=dict)

    def existing_embedding_keys(self, anime_id: int) -> set[str]:
        return {k for k, c in self.embeddings.items() if c.anime_id == anime_id}

    def embeddings_of(self, anime_id: int) -> list[proc_models.EmbeddingChunk]:
        """작품 임베딩 전량 읽기 — PG 어댑터와 같은 포트 표면(브리지는 dict 내부에 손대지 않는다)."""
        return [c for c in self.embeddings.values() if c.anime_id == anime_id]

    def write_embedding(self, chunk: proc_models.EmbeddingChunk) -> None:
        self.embeddings[chunk.chunk_key] = chunk

    def prune_embeddings(
        self, anime_id: int, valid_source_ids: set[str], *, model: str = ""
    ) -> None:
        valid = set(valid_source_ids)
        self.embeddings = {
            k: c
            for k, c in self.embeddings.items()
            if not (
                c.anime_id == anime_id
                # 다른 모델 공간의 청크도 함께 걷는다 — 안 걷으면 한 표에 두 공간이 공존하고
                # 읽는 쪽이 원천 id로 접으면서 옛 벡터가 이긴다(새 벡터는 저장·청구되고 안 읽힌다).
                and (c.source_id not in valid or (model and c.model != model))
            )
        }

    def write_glossary_entry(self, entry: proc_models.GlossaryEntry) -> None:
        """산출 재기록(upsert) — **철회 스탬프는 산출이 건드리지 않는다**(0121).

        PG 어댑터의 `ON CONFLICT DO UPDATE`가 철회 3열을 SET 목록에 넣지 않는 것과 같은 규율이다:
        갈리면 결정적 기판에서는 재산출이 철회를 풀고 프로덕션에서는 안 풀려, 「물렀는데 다음 잡에서
        되살아난다」가 어느 한쪽에서만 재현된다. 해제 경로는 어드민 판정 하나뿐이다.
        """
        previous = self.glossary_entry_row(entry.anime_id, entry.entity_id)
        if previous is not None and previous.is_withdrawn:
            entry = replace(
                entry,
                withdrawn_at=previous.withdrawn_at,
                withdrawn_by=previous.withdrawn_by,
                withdraw_reason=previous.withdraw_reason,
            )
        self.glossary = [
            e
            for e in self.glossary
            if not (e.anime_id == entry.anime_id and e.entity_id == entry.entity_id)
        ]
        self.glossary.append(entry)

    def glossary_entry_row(
        self, anime_id: int, entity_id: str
    ) -> proc_models.GlossaryEntry | None:
        """단건 조회 — upsert가 **실제로 무엇을 바꾸는지** 판별하는 데 쓴다(정책 단건 조회와 같은 축)."""
        for entry in self.glossary:
            if entry.anime_id == anime_id and entry.entity_id == entity_id:
                return entry
        return None

    # ── glossary_manual_term(수기 사전 — 등록형: 읽기는 파이프라인, 쓰기는 계약 ⑤) ──
    def manual_terms(self, anime_id: int) -> dict[str, str]:
        """그 작품 수기 사전 **유효분** — {정규화 표면: 등재 표기}(비인물 계층 최우선 채널).

        철회분은 빠진다 — 표시만 하고 소비가 그대로면 물렀다고 믿는 표기가 다음 잡에서 그대로 나온다.
        """
        return {
            key: row.display_ko
            for (row_anime, key), row in sorted(self.manual_dict.items())
            if row_anime == anime_id and not row.is_withdrawn
        }

    def manual_term_rows(self, anime_id: int) -> list[proc_models.ManualTermRecord]:
        """그 작품 수기 사전 등재 행 전량 — 어드민 읽기 표면의 원천(정규화 표면 순).

        철회분도 싣는다(소비 모수와 다른 축) — 무엇을 물렀는지 안 보이면 재등재 판단이 서지 않는다.
        """
        return [
            row
            for (row_anime, _key), row in sorted(self.manual_dict.items())
            if row_anime == anime_id
        ]

    def register_manual_term(
        self,
        anime_id: int,
        surface_en: str,
        display_ko: str,
        *,
        actor_name: str,
        at: datetime | None = None,
    ) -> bool:
        """등재·교정(계약 ⑤ 인메모리 대응 — upsert). 정규화 표면이 키라 표기 분열이 쌓이지 않는다.

        검증(actor 필수·비공백)은 계약 표면(`contracts.store_memory`)이 SQL 함수와 같은 규칙으로
        집행한다 — 생산자 쪽은 저장 의미론(정규화 키 upsert·원 표면 갱신)만 담당한다.

        `at`은 결정적 기판에서 등재 시각을 주입받는 자리다(PG는 서버 시각이 찍는다 — 어느 쪽이든
        「최초 등재」는 유지하고 재등록이 갱신 시각만 민다).
        """
        key = (anime_id, normalize_surface_key(surface_en))
        if not key[1]:
            return False
        existing = self.manual_dict.get(key)
        # 철회 스탬프를 싣지 않는 것이 곧 철회 해제다(재등재 = 복원 — 별도 해제 표면 없음).
        self.manual_dict[key] = proc_models.ManualTermRecord(
            anime_id=anime_id,
            surface_en=surface_en.strip(),
            surface_key=key[1],
            display_ko=display_ko.strip(),
            actor_name=actor_name,
            created_at=existing.created_at if existing is not None else at,
            updated_at=at,
        )
        return True

    def withdraw_manual_term(
        self,
        anime_id: int,
        surface_en: str,
        *,
        actor_name: str,
        reason: str | None = None,
        at: datetime,
    ) -> bool:
        """철회 표시(계약 인메모리 대응) — 행은 남고 소비 맵에서만 빠진다.

        대상 부재는 False다(위장 성공 금지 — 예외 형태는 계약 표면 몫). 재철회는 최초 스탬프를 유지한
        채 True다: 반환의 의미가 「이 호출이 무언가를 바꿨는가」가 아니라 「이 등재가 철회 상태인가」라,
        두 번째 호출을 실패로 돌리면 재시도가 오류가 되고 스탬프를 덮으면 최초 철회자가 사라진다.

        등재와 달리 `at`이 필수인 이유는 여기서 **스탬프가 곧 상태**이기 때문이다 — 시각 없는 철회를
        허용하면 「철회했는데 철회 상태가 아닌」 행이 생긴다(PG는 그 조합을 스키마가 막는다).
        """
        key = (anime_id, normalize_surface_key(surface_en))
        existing = self.manual_dict.get(key)
        if existing is None:
            return False
        if existing.is_withdrawn:
            return True
        self.manual_dict[key] = replace(
            existing,
            withdrawn_at=at,
            withdrawn_by=actor_name,
            withdraw_reason=reason,
            updated_at=at,
        )
        return True

    def write_name_policy(
        self,
        row: proc_models.NamePolicyRow,
        expected: tuple[int | None, str | None] | None = None,
    ) -> bool:
        current = self.name_policy_row(row.anime_id, row.name_key)
        if expected is not None and current is not None and _policy_value(current) != expected:
            return False
        self.policies = [
            p
            for p in self.policies
            if not (p.anime_id == row.anime_id and p.name_key == row.name_key)
        ]
        self.policies.append(row)
        return True

    def record_name_reveal_change(self, change: proc_models.NameRevealChange) -> None:
        self.reveal_changes.append(change)

    def delete_name_policy(self, anime_id: int, name_key: str) -> bool:
        before = len(self.policies)
        self.policies = [
            p for p in self.policies if not (p.anime_id == anime_id and p.name_key == name_key)
        ]
        return len(self.policies) != before

    def reset_reveal_basis(self, anime_id: int, name_key: str, expected_reveal_start: int | None) -> bool:
        """자막 근거로 굳은 행 하나의 근거 열만 비운다(PG 어댑터와 같은 의미 — 행은 지우지 않고, 공개 회차가
        기대값일 때만)."""
        for index, row in enumerate(self.policies):
            if (
                row.anime_id == anime_id
                and row.name_key == name_key
                and row.reveal_basis == "subtitle"
                and row.reveal_start == expected_reveal_start
            ):
                self.policies[index] = replace(row, reveal_basis=None)
                return True
        return False

    def name_policy_row(
        self, anime_id: int, name_key: str
    ) -> proc_models.NamePolicyRow | None:
        """단건 조회 — upsert가 **실제로 무엇을 바꾸는지** 판별하는 데 쓴다(무변경 재실행 구분)."""
        for row in self.policies:
            if row.anime_id == anime_id and row.name_key == name_key:
                return row
        return None

    def write_reading_summary(self, summary: proc_models.ReadingSummary) -> None:
        self.summaries[summary.summary_key] = summary

    def replace_reading_summaries(
        self,
        anime_id: int,
        summaries: Sequence[proc_models.ReadingSummary],
        managed_kinds: frozenset[str],
    ) -> None:
        self.summaries = {
            k: s
            for k, s in self.summaries.items()
            if not (s.anime_id == anime_id and s.kind.value in managed_kinds)
        }
        for summary in summaries:
            self.summaries[summary.summary_key] = summary

    def set_summary_input_hash(self, anime_id: int, value: str) -> None:
        self.summary_hashes[anime_id] = value

    def summary_input_hash(self, anime_id: int) -> str | None:
        return self.summary_hashes.get(anime_id)

    def set_glossary_input_hash(self, anime_id: int, value: str) -> None:
        self.glossary_hashes[anime_id] = value

    def glossary_input_hash(self, anime_id: int) -> str | None:
        return self.glossary_hashes.get(anime_id)

    def replace_summary_isolations(
        self, anime_id: int, isolations: Sequence[proc_models.SummaryIsolation]
    ) -> None:
        self.isolations = {k: v for k, v in self.isolations.items() if v.anime_id != anime_id}
        for iso in isolations:
            self.isolations[(iso.anime_id, iso.kind, iso.unit_id, iso.boundary_n)] = iso

    def summary_isolations(self, anime_id: int) -> list[proc_models.SummaryIsolation]:
        return [iso for iso in self.isolations.values() if iso.anime_id == anime_id]

    def embedding_chunk_count(self, anime_id: int) -> int:
        return sum(1 for c in self.embeddings.values() if c.anime_id == anime_id)

    def embedded_source_ids(self, anime_id: int) -> set[str]:
        return {c.source_id for c in self.embeddings.values() if c.anime_id == anime_id}

    def glossary_entries(self, anime_id: int) -> list[proc_models.GlossaryEntry]:
        return [e for e in self.glossary if e.anime_id == anime_id]

    def name_policy_rows(self, anime_id: int) -> list[proc_models.NamePolicyRow]:
        return [p for p in self.policies if p.anime_id == anime_id]

    def reading_summaries(self, anime_id: int) -> list[proc_models.ReadingSummary]:
        return [s for s in self.summaries.values() if s.anime_id == anime_id]

    def update_glossary_display_ko(
        self, anime_id: int, entity_id: str, lang: str, display_ko: str | None
    ) -> bool:
        for i, entry in enumerate(self.glossary):
            if entry.anime_id == anime_id and entry.entity_id == entity_id:
                # 전이 규칙 정본 = process(manual 전이 + 0034 폐용 표기 적재). 여기서 재구현하면
                # gate② 교체 채널이 저장소 구현마다 갈린다.
                self.glossary[i] = apply_manual_correction(entry, display_ko)
                return True
        return False


@dataclass
class ProcessRepositoryBridge:
    """process `ProcessRepository` — 상류 읽기(delta·entity·derive·작품 타이틀) + 소유 4테이블 위임.

    소유 테이블은 `ProcessTables`에 **합성**으로 위임한다(상속 아님) — `prune_embeddings`·
    `replace_*`가 컬렉션을 재바인딩하므로 상속으로 필드를 복사하면 원본과 사본이 갈라진다.
    상류는 **읽기만**(DDL 비침범). 예외는 `anime_meta`의 **유도 기록·교정 마커**로, 아키텍처가
    확정한 크로스 슬라이스 쓰기 접점이다(DDL 소유 = collect, 값 생산 = process).
    """

    tables: ProcessTables | PostgresProcessTables
    delta_store: DeltaStore
    registry: RegistryStore
    subtitle: SubtitleStore | None = None
    ordinals: Callable[[int], Sequence[int]] = lambda _anime: ()
    blocks: Sequence[Block] = ()
    seasons: Callable[[int], Mapping[int, int]] = lambda _anime: {}
    # `anime_meta` 접속(작품 타이틀 읽기 + 유도 기록·마커 쓰기). None = 메타 미배선(후보 0 → 유도 불가).
    collect: InMemoryCollectStore | PostgresCollectStore | None = None
    # 이름 노출 정책 **실 변경** 알림(컴포지션 루트가 재물질화 장부에 잇는다). None = 미배선.
    policy_change_sink: (
        Callable[[proc_models.NamePolicyRow | None, proc_models.NamePolicyRow], None] | None
    ) = None
    # 요약 **실 변경**(콘텐츠 해시 변경) 알림 — 그 요약을 소비하는 뷰의 재물질화 축. None = 미배선.
    summary_change_sink: Callable[[proc_models.ReadingSummary], None] | None = None
    # 글로서리 표기 **실 변경** 알림 — 그 엔티티가 등장하는 뷰의 재물질화 축. None = 미배선.
    glossary_change_sink: Callable[[proc_models.GlossaryEntry], None] | None = None
    # 회차 줄거리 원천 해석기(줄거리 원문 축). None = 위키 글만(자막 줄거리 미배선 — 픽스처 경로).
    plot_source: PlotSourceResolver | None = None

    # ── 소유 4테이블 위임(ProcessTables 계약 그대로) ────────────────
    def existing_embedding_keys(self, anime_id: int) -> set[str]:
        return self.tables.existing_embedding_keys(anime_id)

    def embeddings_of(self, anime_id: int) -> list[proc_models.EmbeddingChunk]:
        return self.tables.embeddings_of(anime_id)

    def write_embedding(self, chunk: proc_models.EmbeddingChunk) -> None:
        self.tables.write_embedding(chunk)

    def prune_embeddings(
        self, anime_id: int, valid_source_ids: set[str], *, model: str = ""
    ) -> None:
        self.tables.prune_embeddings(anime_id, valid_source_ids, model=model)

    def write_glossary_entry(self, entry: proc_models.GlossaryEntry) -> None:
        """글로서리 upsert + **표기가 실제로 바뀔 때만** 알림(재물질화 트리거).

        `glossary_entry`는 렌더 입력(localize 강제 주입·gate② 등재 표기 교체)이지만 delta 축이 없어,
        표기만 바뀌면 ①의 스탬프 산술에 걸릴 축이 없다 — 정책·요약 sink와 같은 구멍이다. 수기 사전
        등재가 다음 잡에서 표기를 갈아도 트리거가 0이면 **이미 물질화된 뷰에는 옛 표기가 그대로 남는다**
        (등재가 렌더에 닿지 않아 등록 채널이 반쪽이 된다). 반경 결정은 컴포지션 루트 몫이며 현행은 전 뷰
        sweep이다 — 엔티티 반경은 delta 색인이 '용어 등장'을 담아야 성립하는데 현행 `entity_ids`는 fold
        키뿐이라 다른 키 delta의 프로즈에 실린 표기를 놓친다(`assembly.GLOSSARY_CORRECTION` 주석과 같은
        근거). 과포함은 ②의 무LLM 프리픽스 해시 비교가 흡수한다.

        ⚠️ **멱등 재기록은 알리지 않는다**: process ④는 매 잡 전 엔트리를 다시 쓰므로 무조건 알리면 매
        잡 전량이 후보가 된다(비용). 비교 축 = 렌더에 실제로 실리는 값(`display_ko` + 폐용 표기 목록) —
        provenance·단계·노출 빈도는 검수 라우팅 축이라 뷰 렌더를 바꾸지 않는다.
        """
        changed = self._glossary_display_changed(entry)
        self.tables.write_glossary_entry(entry)
        if changed and self.glossary_change_sink is not None:
            self.glossary_change_sink(entry)

    def _glossary_display_changed(self, entry: proc_models.GlossaryEntry) -> bool:
        previous = self.tables.glossary_entry_row(entry.anime_id, entry.entity_id)
        if previous is None:
            # 신규 엔트리 = 신규 등재 표기(주입·교체 대상 추가). 표기 미확보(None)면 렌더 입력이
            # 늘어나지 않으므로 트리거가 아니다.
            return entry.display_ko is not None
        return (
            previous.display_ko != entry.display_ko
            or previous.superseded_display_ko != entry.superseded_display_ko
        )

    def write_name_policy(
        self,
        row: proc_models.NamePolicyRow,
        expected: tuple[int | None, str | None] | None = None,
    ) -> bool:
        """정책 upsert + **실 변경일 때만** 알림(재물질화 트리거 원천) — 반환 = 썼나.

        `name_exposure_policy`는 뷰 렌더 입력(마스킹 게이트)이지만 delta 축이 없어, 정책만 강화되면
        ①의 스탬프 산술(변경 delta × 경계 × 언어)에 걸릴 축이 없다. 그래서 process ④가 남기는 **실
        변경**을 여기서 잡아 컴포지션 루트의 장부로 넘긴다 — 이게 없으면 이미 물질화된 뷰에 정책 강화가
        영영 도달하지 못한다(스테일 판정은 성립하나 `plan` 단위로 승격될 기회가 없다).

        ⚠️ **멱등 upsert는 알리지 않는다**: process ④는 매 잡 전 행을 다시 쓰므로(삭제 없는 upsert —
        fail-safe), 무조건 알리면 매 잡 전량 재물질화(비용 폭발)가 된다. 그래서 비교 축을 **뷰 산출을
        실제로 가르는 값**으로 좁힌다 — 노출 회차·대표 표면·다표면·출처·자동 활성 다섯이다.

        `source`와 `auto_activated`가 축에 드는 근거는 둘 다 소비처가 있기 때문이다.
        `materialize/gates.py`의 짧은 표면 필터가 `source`를 읽어 2음절 이하 한국어 표면의 마스킹을
        프로즈 축과 구조 필드 축 중 어디로 보낼지 가르고(입력 해시의 마스킹 성분이 그 판정을 담는다),
        `materialize/signals`가 `auto_activated`를 읽어 뷰 행에 검수 라우팅 신호를 스탬프한다
        (신호 성분). 두 값만 바뀌고 트리거가 0이면 그 판정·신호가 이미 물질화된 뷰에 영영 닿지 않는다.

        `expected`(정책 단계가 읽은 그 줄의 공개 회차·근거)와 지금 줄이 다르면 쓰지 않는다 — 그 사이 사람이
        저장·되돌린 값을 잡이 덮으면 안 된다. 바로 앞의 다시 읽기와 쓰기 사이 틈은 저장소의 조건부 upsert가
        막는다.
        """
        previous = self.tables.name_policy_row(row.anime_id, row.name_key)
        if expected is not None and previous is not None and _policy_value(previous) != expected:
            # 정책 단계가 읽은 뒤 사람이 저장·되돌렸다 — 그 값을 덮지 않고, 알리지도 않는다(다음 잡이 합친다).
            return False
        changed = self._name_policy_changed(previous, row)
        if not self.tables.write_name_policy(row, expected):
            return False  # 읽은 직후 틈에 바뀌었다 — upsert 조건이 막았다
        if changed and self.policy_change_sink is not None:
            # 이전 행을 함께 넘긴다 — 변경의 **종류**(노출 하향뿐인가, 표면·활성까지 바뀌었나)에
            # 따라 재물질화 반경이 갈리고, 그 분류는 이전 값 없이는 성립하지 않는다.
            self.policy_change_sink(previous, row)
        return True

    def record_name_reveal_change(self, change: proc_models.NameRevealChange) -> None:
        self.tables.record_name_reveal_change(change)

    def delete_name_policy(self, anime_id: int, name_key: str) -> bool:
        """은퇴 행 삭제 + 알림 — 가리던 표면이 풀리는 변경이라 전면 sweep 쪽으로 분류되게 넘긴다."""
        previous = self.tables.name_policy_row(anime_id, name_key)
        deleted = self.tables.delete_name_policy(anime_id, name_key)
        if deleted and previous is not None and self.policy_change_sink is not None:
            self.policy_change_sink(previous, replace(previous, surfaces=(), masks_surfaces=False))
        return deleted

    @staticmethod
    def _name_policy_changed(
        previous: proc_models.NamePolicyRow | None, row: proc_models.NamePolicyRow
    ) -> bool:
        if previous is None:
            return True  # 신규 행 = 새 마스킹 대상(가장 흔한 강화 방향).
        return (
            previous.reveal_start != row.reveal_start
            or previous.surface != row.surface
            or previous.all_surfaces() != row.all_surfaces()
            or previous.source != row.source
            or previous.auto_activated != row.auto_activated
            # 가림 여부 — 집단·서술 지칭 분류가 이 값만 바꾼다(회차·표면은 그대로).
            or previous.masks_surfaces != row.masks_surfaces
        )

    def write_reading_summary(self, summary: proc_models.ReadingSummary) -> None:
        """요약 upsert + **실 변경일 때만** 알림(재물질화 트리거 원천).

        요약은 뷰 렌더 입력이지만 delta 축이 없다 — 필러 재분류·시즌 매핑 교정으로 요약이 무효화·
        재생성되면(무효화 트리거) 그 새 요약을 소비하는 뷰가 후보로 승격돼야 한다. 없으면
        낡은 요약이 실린 뷰가 그대로 남는다("요약 id = 그 요약 유닛을 소비하는 뷰").

        ⚠️ **버전 불변 재작성은 알리지 않는다**: 매 잡 같은 요약을 다시 쓰는 경로가 있어(멱등 upsert)
        무조건 알리면 매 잡 전량 재물질화가 된다 — 비교 축은 콘텐츠 해시(`version`)다.
        """
        changed = self._changed_summaries(summary.anime_id, [summary])
        self.tables.write_reading_summary(summary)
        if changed and self.summary_change_sink is not None:
            self.summary_change_sink(summary)

    def _changed_summaries(
        self, anime_id: int, summaries: Sequence[proc_models.ReadingSummary]
    ) -> list[proc_models.ReadingSummary]:
        """콘텐츠 해시(`version`)가 실제로 달라진 요약만 — 기존 행은 한 번만 읽는다."""
        previous = {s.summary_key: s.version for s in self.tables.reading_summaries(anime_id)}
        return [s for s in summaries if previous.get(s.summary_key) != s.version]

    def replace_reading_summaries(
        self,
        anime_id: int,
        summaries: Sequence[proc_models.ReadingSummary],
        managed_kinds: frozenset[str],
    ) -> None:
        """유닛 재생성 일괄 반영 + 실 변경분만 알림(단건 write와 같은 규율 — 위 주석)."""
        changed = self._changed_summaries(anime_id, summaries)
        self.tables.replace_reading_summaries(anime_id, summaries, managed_kinds)
        if self.summary_change_sink is not None:
            for summary in changed:
                self.summary_change_sink(summary)

    def set_summary_input_hash(self, anime_id: int, value: str) -> None:
        self.tables.set_summary_input_hash(anime_id, value)

    def summary_input_hash(self, anime_id: int) -> str | None:
        return self.tables.summary_input_hash(anime_id)

    def replace_summary_isolations(
        self, anime_id: int, isolations: Sequence[proc_models.SummaryIsolation]
    ) -> None:
        self.tables.replace_summary_isolations(anime_id, isolations)

    def summary_isolations(self, anime_id: int) -> list[proc_models.SummaryIsolation]:
        return self.tables.summary_isolations(anime_id)

    def embedding_chunk_count(self, anime_id: int) -> int:
        return self.tables.embedding_chunk_count(anime_id)

    def embedded_source_ids(self, anime_id: int) -> set[str]:
        return self.tables.embedded_source_ids(anime_id)

    def glossary_entries(self, anime_id: int) -> list[proc_models.GlossaryEntry]:
        return self.tables.glossary_entries(anime_id)

    def name_policy_rows(self, anime_id: int) -> list[proc_models.NamePolicyRow]:
        return self.tables.name_policy_rows(anime_id)

    def reading_summaries(self, anime_id: int) -> list[proc_models.ReadingSummary]:
        return self.tables.reading_summaries(anime_id)

    def update_glossary_display_ko(
        self, anime_id: int, entity_id: str, lang: str, display_ko: str | None
    ) -> bool:
        return self.tables.update_glossary_display_ko(anime_id, entity_id, lang, display_ko)

    def character_names(self, anime_id: int) -> list[proc_ports.CharacterName]:
        """collect `character_name` → 이름 노출 정책의 표기 연결 축(라틴 표기 ↔ 원어 표기).

        메타 미배선(collect 미접속)은 빈 목록이다 — 그 구간은 로스터 병기만으로 근거를 잇고, 못
        이으면 종전대로 sentinel(전 회차 마스킹)이라 축이 없다고 마스킹이 느슨해지지 않는다.
        """
        if self.collect is None:
            return []
        return [
            proc_ports.CharacterName(name_full=row.name_full, name_native=row.name_native)
            for row in self.collect.get_character_names(anime_id)
        ]

    def character_cast(self, anime_id: int) -> list[CastMember]:
        """collect `character_cast` → 글로서리 인물 등재 게이트의 대조 정본(행 전량)."""
        if self.collect is None:
            return []
        return members_from_rows(self.collect.get_character_cast(anime_id))

    def cast_designations(self, anime_id: int) -> dict[str, str]:
        """사람이 정한 출연 목록 짝(FDH-355) — 물질화 게이트와 같은 값을 글로서리 인물 처분이 읽는다."""
        return self.registry.cast_designations(anime_id)

    # ── anime_meta 접속(읽기 = 타이틀 · 쓰기 = 유도 기록·마커) ──
    def anime_titles(self, anime_id: int) -> proc_ports.AnimeTitles | None:
        """`anime_meta` 작품 타이틀 → 진입점 후보 체인 입력. native는 체인 제외라 넘기지 않는다."""
        if self.collect is None:
            return None
        meta = self.collect.get_anime_meta(anime_id)
        if meta is None:
            return None
        return proc_ports.AnimeTitles(
            title_ko=meta.title_ko,
            title_ko_provenance=meta.title_ko_provenance,
            title_romaji=meta.title_romaji,
            title_english=meta.title_english,
        )

    def write_roster_resolution(
        self, anime_id: int, resolution: proc_ports.RosterResolution
    ) -> None:
        if self.collect is None:
            return  # 메타 미배선 — 기록할 테이블이 없다(유도 자체가 성립하지 않는 구간).
        self.collect.set_roster_resolution(anime_id, resolution.as_record())

    def roster_resolution(self, anime_id: int) -> proc_ports.RosterResolution | None:
        """저장된 유도 기록(완결도 판정의 **기록 축** — 쓰기 없이 읽기만).

        영속 형태가 JSONB(`as_record`)라 되읽을 때 도메인 타입으로 되돌린다. 메타 미배선·기록 부재는
        None — "아직 기록이 없다"와 "기록이 현재 해소와 다르다"를 호출측이 구별한다.
        """
        if self.collect is None:
            return None
        meta = self.collect.get_anime_meta(anime_id)
        record = getattr(meta, "roster_resolution", None) if meta is not None else None
        if not isinstance(record, MappingABC):
            return None
        attempted = record.get("attempted") or ()
        return proc_ports.RosterResolution(
            resolved=bool(record.get("resolved", False)),
            candidate_field=record.get("candidate_field"),
            entrypoint=record.get("entrypoint"),
            document_title=record.get("document_title"),
            attempted=tuple(str(item) for item in attempted),
        )

    def set_glossary_input_hash(self, anime_id: int, value: str) -> None:
        self.tables.set_glossary_input_hash(anime_id, value)

    def glossary_input_hash(self, anime_id: int) -> str | None:
        return self.tables.glossary_input_hash(anime_id)

    def pending_meta_corrections(self, anime_id: int) -> list[proc_ports.MetaCorrection]:
        if self.collect is None:
            return []
        return [
            proc_ports.MetaCorrection(
                field=c.field, corrected_at=c.corrected_at, episode_ordinal=c.episode_ordinal
            )
            for c in self.collect.pending_meta_corrections(anime_id)
        ]

    def clear_meta_correction(
        self, anime_id: int, episode_ordinal: int | None, corrected_at: datetime
    ) -> bool:
        if self.collect is None:
            return False
        return self.collect.clear_meta_correction(anime_id, episode_ordinal, corrected_at)

    # ── 상류 읽기 ──────────────────────────────────────────────────
    def active_deltas(self, anime_id: int) -> list[proc_models.DeltaRecord]:
        seasons = self.seasons(anime_id)
        identity = self.registry.identity(anime_id)
        out: list[proc_models.DeltaRecord] = []
        for version, fact in iter_active_facts(
            self.delta_store, anime_id, self.ordinals(anime_id), self.blocks
        ):
            # 물질화 읽기 표면과 같은 규율 — 시즌 요약(롤링·압축 LLM 입력)과 글로서리 스윕이 저장된
            # 사실의 줄 번호 표기(「(line 7)」)를 그대로 받아 화면 문장으로 옮기지 않게 여기서 걷는다.
            # 표기가 없으면 같은 객체라 text·리프·delta id가 종전과 같다.
            payload = strip_line_markers(fact.payload)
            out.append(
                proc_models.DeltaRecord(
                    delta_id=delta_id_for(
                        anime_id,
                        version.episode_ordinal,
                        version.block.value,
                        fact.fold_key,
                        version.body_hash,
                    ),
                    anime_id=anime_id,
                    block=version.block.value,
                    text=payload_text(payload),
                    # 글로서리 스윕은 결합 문자열이 아니라 리프 목록을 본다(리프 경계를 넘는 대문자
                    # 연쇄 금지) — 채점기가 쓰는 `payload_text`는 소비처가 여럿이라 그대로 두고
                    # 스캔 입력만 따로 싣는다. 주제어 필드는 뺀다 — 모델이 지은 라벨이지 산문
                    # 실증이 아니다(주제어 채널의 「문장 중간 출현」 조건이 그 라벨 자체로 충족되던
                    # 구멍 — `payload_without_topic`).
                    text_leaves=glossary.scan_leaves(
                        payload_without_topic(version.block, payload)
                    ),
                    max_episode_touched=version.max_episode_touched,
                    lane=version.lane.value,
                    filler_arc_id=version.filler_arc_id,
                    provenance=version.provenance,
                    # 병합 무리 전원 — 글로서리 행은 이름마다 물리 id에 달려 있어 노출 빈도가 무리의
                    # 사실을 함께 센다(병합 뒤 민팅된 사실은 대표 키로 들어온다).
                    entity_ids=identity.members(identity.canonical(fact.fold_key)),
                    active=True,
                    version=version.version,
                    season=seasons.get(version.episode_ordinal, 1),
                )
            )
        return out

    def entity_names(self, anime_id: int) -> list[proc_models.EntityName]:
        """이름 행(물리 엔티티 id 그대로) + 병합 대표 id·이름 분류.

        글로서리 행·노출 정책 행은 이름마다 물리 id에 달린다(한 엔티티 = 한 이름). 병합 무리 안의 같은
        이름은 공개 회차를 한 값으로 맞춘다(`registry.identity.group_name_reveals`) — 물질화 이름 행과
        같은 함수라 두 노드가 같은 회차를 본다.
        """
        identity = self.registry.identity(anime_id)
        classes = self.registry.name_classes(anime_id)
        names = self.registry.all_names(anime_id)
        group_reveals = group_name_reveals(
            names, identity, equivalents=token_equivalents(self.character_cast(anime_id))
        )
        out: list[proc_models.EntityName] = []
        for name in names:
            record = self.registry.get_entity(name.entity_id)
            name_class = classes.get(name.entity_id, (None, None))[0]
            out.append(
                proc_models.EntityName(
                    entity_id=name.entity_id,
                    anime_id=anime_id,
                    surface_en=name.display_name,
                    reveal_episode=group_reveals.get(
                        (name.entity_id, name.display_name), name.reveal_episode
                    ),
                    is_person=counts_as_person(
                        record.kind.value if record is not None else None, name_class
                    ),
                    # 레지스트리 `mask_of`(본명→가면)와 이 필드(가면→본명)는 **방향이 반대**다.
                    # process 소비처(name_policy·glossary)가 이 필드를 읽지 않으므로 환산하지 않는다
                    # (임의 방향 뒤집기 금지 — 링크 방향 확정은 소비 시점 설계).
                    alias_of=None,
                    lane=(record.origin_lane.value if record is not None else proc_models.CANON),
                    canonical_id=identity.canonical(name.entity_id),
                    name_class=name_class,
                )
            )
        return out

    def source_prose(self, anime_id: int) -> list[tuple[int, str]]:
        """이름 정책의 줄거리 원문 축 입력 — (회차, 살균 줄거리). collect 미배선이면 빈 목록(축 비활성).

        자막 원천 회차는 검사 통과 줄거리 ∪ 위키 글이다(`plot_source` — 위키 원천 회차는 종전 그대로).
        """
        if self.collect is None:
            return []
        return _episode_prose(self.collect, self.plot_source, anime_id, self.ordinals(anime_id))

    def name_exposure_facts(self, anime_id: int) -> list[proc_models.DeriveFact]:
        """이름 정책의 자막 축 입력 — **표면 필드**만 승격한다(서술 문자열 승격 폐기).

        종전엔 서술(`content`)이 그대로 정책 표면이 되어, 프로즈 치환 적격으로 등재됐지만 어떤 본문과도
        매칭될 수 없는 문장형 키가 쌓였다. 표면이 빈 사실은 근거가 아니므로 정책에도 실리지 않는다 —
        그 이름은 로스터 sentinel로 남아 계속 가려진다(과차단 방향).
        """
        if self.subtitle is None:
            return []
        return name_exposure_derive_facts(
            anime_id,
            [
                fact
                for ordinal in self.ordinals(anime_id)
                for fact in self.subtitle.active_facts(anime_id, ordinal)
            ],
        )

    def term_ko_sources(self, anime_id: int) -> tuple[dict[str, str], dict[str, str]]:
        """비인물 KO 소스 계층 실 배선 — 수기 사전은 소유 테이블 조회, ko.wikipedia는 범위 밖.

        종전엔 **프로덕션이 무조건 빈 맵 2개**를 반환해 비인물 표기가 전건 LLM 직행이었다(실검수 25건
        전량). 수기 사전(`glossary_manual_term` 0044)은 어드민 등록형 입력이라 저장소에서 그대로 읽고,
        ko.wikipedia 정확 키는 소스 정의 자체가 스펙 미확정이라 빈 맵을 유지한다(임의 진행 금지 — 보고).
        """
        return ({}, self.tables.manual_terms(anime_id))

    def manual_term_rows(self, anime_id: int) -> list[proc_models.ManualTermRecord]:
        """수기 사전 등재 행 — 승격 배선이 원 표면을 알아야 해서 위 맵과 따로 연다.

        위 맵은 키가 정규화 표면이라 글로서리 행에 실을 원 표면이 없다. 철회분이 이 목록에
        섞여 오는 것은 이 읽기가 어드민 표면과 같은 것을 쓰기 때문이고, 소비 쪽(승격)이
        철회를 걸러 낸다.
        """
        return self.tables.manual_term_rows(anime_id)


# ── materialize 소유 테이블 + 상류 읽기 ───────────────────────────────
@dataclass
class InMemoryViewStore:
    """`ViewStore` 인메모리 구현 — 프로세스 수명(결정적 조립·구조 E2E 기판).

    잡을 넘는 산출이 없으므로 **프로덕션 조립은 PG 슬롯을 쓴다**(`materialize.store_pg`). 여기 남은
    dict가 프로덕션에 실리면 잡 종료와 함께 뷰가 사라지고 어드민 검수 대상이 0행이 된다.
    """

    views: dict[tuple[int, int, str, str], mat_models.MaterializedView] = field(default_factory=dict)
    # 판 이력(뷰당 1-기반 나열 — PG 쪽 `materialized_view` 버전 축 동형). 쓰기가 산출을 덮지 않고
    # 쌓으므로 되돌릴 판이 남는다. 활성 원소는 위 `views`가 가리키는 그 판이다.
    version_log: dict[tuple[int, int, str, str], list[mat_models.MaterializedView]] = field(
        default_factory=dict
    )
    # 활성 판 번호(PG 포인터 표 동형) — 기록이 없으면 마지막 판이 활성이다. 사람 수정본 위에 기계 산출을
    # 쌓으면 대표 자리는 교정본에 남으므로 활성이 마지막 판이 아니게 된다(그때만 기록한다).
    active_pointer: dict[tuple[int, int, str, str], int] = field(default_factory=dict)
    # 재생성 예약 뷰(어드민 명령 소화 → 그 잡 물질화가 재산출). 잡 수명이면 충분하다: 소화는 노드
    # 루프 앞이고 물질화는 같은 잡 같은 프로세스라, 예약이 걸리는 순간과 풀리는 순간이 한 실행 안에
    # 있다. 잡이 그 사이에 끊기면 명령이 미소화로 남아 다음 잡이 다시 예약한다.
    regen_reserved: set[tuple[int, int, str, str]] = field(default_factory=set)
    # 예약에 실린 수리 지침(뷰 키 → 지침) — 예약과 같은 수명.
    regen_instructions: dict[tuple[int, int, str, str], str] = field(default_factory=dict)
    # 명령이 직접 지목한 예약(PG 슬롯 `_regen_explicit`와 동형).
    regen_explicit: set[tuple[int, int, str, str]] = field(default_factory=set)
    # 출연 게이트 관측(작품 축 1행 — 전이·히스테리시스 재료). 인메모리 조립은 잡 수명이라 전이
    # 관측이 잡 안 재실행에만 닿는다 — 잡을 넘는 직전 상태는 PG 슬롯의 몫이다.
    cast_outcomes: dict[int, CastGateOutcome] = field(default_factory=dict)
    # 인물별 대조 결과·신호(FDH-355 — 작품 단위 통째 교체).
    cast_entities: dict[int, tuple[CastGateEntity, ...]] = field(default_factory=dict)
    # 카드 출처 곁표(뷰 키 → 카드 자리 → 행, 행마다 묶인 판 번호) — PG 곁표와 같은 모양.
    card_source_rows: dict[tuple[int, int, str, str], dict[str, dict[str, Any]]] = field(
        default_factory=dict
    )
    # 다시 만들어질 뷰 기록(뷰 4튜플 → 행) — PG `view_rebuild_pending`과 같은 모양.
    rebuild_pending_rows: dict[tuple[int, int, str, str], mat_models.RebuildPendingRow] = field(
        default_factory=dict
    )
    # 공개 회차 기록((뷰 4튜플, 이름 키) → 행) — PG `name_reveal_rebuild_pending`과 같은 모양.
    name_reveal_rows: dict[tuple[int, int, str, str, str], mat_models.NameRevealPendingRow] = field(
        default_factory=dict
    )
    # 기록 교체의 실행 중 가드(잡 id → 실행 중인가). 미주입이면 가드 없이 바꾼다(PG는 잡 행을 직접 본다).
    job_running: Callable[[Any], bool] | None = None

    def rebuild_pending(self, anime_id: int) -> list[mat_models.RebuildPendingRow]:
        return [row for marker, row in sorted(self.rebuild_pending_rows.items()) if marker[0] == anime_id]

    def replace_rebuild_pending(
        self,
        anime_id: int,
        rows: Sequence[mat_models.RebuildPendingRow],
        *,
        job_id: Any,
        at: Any,
    ) -> None:
        if self.job_running is not None and not self.job_running(job_id):
            msg = f"다시 만들어질 뷰 기록 교체 거부 — 잡 {job_id}가 실행 중이 아니다"
            raise mat_models.RebuildRecordGuardFailed(msg)
        kept = {m: r for m, r in self.rebuild_pending_rows.items() if m[0] != anime_id}
        for row in rows:
            kept[_view_marker(row.key)] = replace(row, recorded_job_id=job_id, recorded_at=at)
        self.rebuild_pending_rows = kept

    def resolve_rebuild_pending(self, key: mat_models.ViewKey) -> None:
        self.rebuild_pending_rows.pop(_view_marker(key), None)

    def resolve_rebuild_pending_translation(self, key: mat_models.ViewKey) -> None:
        source = (key.anime_id, key.boundary_n, mat_models.LANG_EN, key.block_type)
        if source not in self.rebuild_pending_rows:
            self.rebuild_pending_rows.pop(_view_marker(key), None)

    def name_reveal_pending(self, anime_id: int) -> list[mat_models.NameRevealPendingRow]:
        return [
            row
            for marker, row in sorted(self.name_reveal_rows.items())
            if marker[0] == anime_id and row.held_version is None
        ]

    def name_reveal_holds(self, anime_id: int) -> list[mat_models.NameRevealPendingRow]:
        return [
            row
            for marker, row in sorted(self.name_reveal_rows.items())
            if marker[0] == anime_id and row.held_version is not None
        ]

    def resolve_name_reveal_pending(
        self, key: mat_models.ViewKey, rows: Sequence[mat_models.NameRevealPendingRow]
    ) -> None:
        # PG 슬롯과 같은 정리 — 대표 판이 사람 수정본이고 글자 일치 행은 그 대표 판 번호로 붙들고, 나머지는
        # 지운다.
        active = self.views.get(_view_marker(key))
        held_version = self.active_version(key) if active is not None and active.admin_edited else None
        for row in rows:
            marker = (*_view_marker(key), row.name_key)
            current = self.name_reveal_rows.get(marker)
            if current is None or current.recorded_at != row.recorded_at or current.held_version is not None:
                continue
            if held_version is not None and current.surface_hit:
                self.name_reveal_rows[marker] = replace(
                    current, held_version=held_version, held_at=datetime.now(UTC)
                )
            else:
                del self.name_reveal_rows[marker]

    def prune_stale_name_reveal_holds(self, anime_id: int) -> None:
        for marker, row in list(self.name_reveal_rows.items()):
            if (
                marker[0] == anime_id
                and row.held_version is not None
                and self.active_version(row.key) != row.held_version
            ):
                del self.name_reveal_rows[marker]

    def record_name_reveal_drift(self, rows: Sequence[mat_models.NameRevealPendingRow]) -> None:
        recorded_at = datetime.now(UTC)
        for row in rows:
            self.name_reveal_rows[(*_view_marker(row.key), row.name_key)] = replace(
                row,
                change_id=row.change_id if row.change_id is not None else 0,
                recorded_at=recorded_at,
                held_version=None,
                held_at=None,
            )

    def put_card_sources(
        self, key: mat_models.ViewKey, rows: Sequence[Mapping[str, Any]]
    ) -> None:
        version = self.active_version(key)
        if version is None:
            return  # 활성 판이 없으면 묶을 판도 없다(PG 슬롯과 같은 거동).
        self.card_source_rows[_view_marker(key)] = {
            str(row["view_path"]): {**dict(row), "view_version": version} for row in rows
        }

    def copy_card_sources(self, source: mat_models.ViewKey, target: mat_models.ViewKey) -> None:
        source_version, target_version = self.active_version(source), self.active_version(target)
        if source_version is None or target_version is None:
            return
        rows = {
            path: {**row, "view_version": target_version}
            for path, row in self.card_source_rows.get(_view_marker(source), {}).items()
            if row["view_version"] == source_version
        }
        if rows:  # 원어 활성 판의 출처가 아직 없으면 번역 행은 자기 판에 맞는 채로 둔다.
            self.card_source_rows[_view_marker(target)] = rows

    def card_sources(self, key: mat_models.ViewKey) -> list[dict[str, Any]]:
        rows = self.card_source_rows.get(_view_marker(key), {})
        return [rows[path] for path in sorted(rows)]

    def write_view(
        self, view: mat_models.MaterializedView, *, force_new: bool = False
    ) -> bool | mat_models.StackedWrite:
        # 예약은 **재산출이 실제로 착지할 때** 풀린다(예약 수명 = 재생성 1회).
        self.regen_reserved.discard(_view_marker(view.key))
        self.regen_instructions.pop(_view_marker(view.key), None)
        explicit = _view_marker(view.key) in self.regen_explicit
        self.regen_explicit.discard(_view_marker(view.key))
        # 쓰기 지점이 런 채널을 읽어 trace를 찍는다 — 산출 로직은 관측 id를 모른다.
        # 채널 밖 쓰기(테스트·단발 스크립트)는 레코드가 들고 온 값을 그대로 둔다.
        trace_id = current_run_trace()
        stamped = replace(view, generated_trace_id=trace_id) if trace_id else view
        marker = _view_marker(view.key)
        previous = self.views.get(marker)
        history = self.version_log.get(marker, [])
        active_no = self.active_version(view.key) or 0
        kept = _same_output_target(
            previous,
            stamped,
            history[:active_no],
            explicit=explicit,
            skip_same_active=force_new,
        )
        if kept is not None:
            # 같은 산출 — 새 판을 쌓지 않고 활성 판의 제조 축만 갱신(PG 어댑터와 같은 의미론).
            refreshed = _with_refreshed_recipe(kept, stamped)
            self.views[marker] = refreshed
            self.version_log[marker][active_no - 1] = refreshed
            return False
        if previous is not None and mat_models.stacks_over_edit(previous, stamped, explicit=explicit):
            self._stack_over_edit(marker, previous, stamped, history[active_no:], active_no)
            return mat_models.STACKED
        if previous is not None:
            # 재물질화 = 게시 이력 승계 + draft 강등(PG 어댑터와 같은 의미론). 승인·게시·
            # 검역 확인은 게시 소유 감사 기록이라 물질화가 지우지 않고, 내용이 바뀐 뷰는 재검토
            # 대상으로 되돌린다(자동 승계 판정은 게시 슬라이스 구현에서 얹는다).
            stamped = replace(
                stamped,
                status="draft",
                approved_at=previous.approved_at,
                published_at=previous.published_at,
                is_succession=previous.is_succession,
                succession_from_source=previous.succession_from_source,
                released_by=previous.released_by,
                released_at=previous.released_at,
                quarantine_confirmed_by=previous.quarantine_confirmed_by,
                quarantine_confirmed_at=previous.quarantine_confirmed_at,
            )
        # 직전 판은 이력에 그대로 남는다 — 덮으면 되돌릴 것이 없다(재생성 명령이 게시본을
        # 소실시키던 형태). 포인터는 새 판으로 전진한다.
        self.version_log.setdefault(marker, []).append(stamped)
        self.views[marker] = stamped
        self.active_pointer.pop(marker, None)
        return True

    def _stack_over_edit(
        self,
        marker: tuple[int, int, str, str],
        edit: mat_models.MaterializedView,
        incoming: mat_models.MaterializedView,
        above: Sequence[mat_models.MaterializedView],
        active_no: int,
    ) -> None:
        """사람 수정본 위 기계 산출 — 새 판으로만 쌓고 대표 자리는 교정본에 둔다(PG 어댑터와 같은 의미론).

        같은 산출의 판이 대표 판 위에 이미 있으면 쌓지 않는다(잡마다 같은 판이 늘지 않게). 교정본에는
        재조립 판별이 읽는 제조 축만 이번 입력으로 맞춘다 — 그래야 다음 잡이 같은 입력을 다시 조립하지
        않는다(`_with_stack_refresh`).
        """
        if not any(not v.admin_edited and _same_view_output(v, incoming) for v in above):
            self.version_log[marker].append(
                replace(
                    incoming,
                    status=mat_models.stacked_status(edit, incoming),
                    approved_at=edit.approved_at,
                    published_at=edit.published_at,
                    is_succession=False,
                    succession_from_source=False,
                    released_by=edit.released_by,
                    released_at=edit.released_at,
                    quarantine_confirmed_by=edit.quarantine_confirmed_by,
                    quarantine_confirmed_at=edit.quarantine_confirmed_at,
                )
            )
            self.active_pointer[marker] = active_no
        refreshed = _with_stack_refresh(edit, incoming)
        self.views[marker] = refreshed
        self.version_log[marker][active_no - 1] = refreshed

    def get_view(self, key: mat_models.ViewKey) -> mat_models.MaterializedView | None:
        return self.views.get(_view_marker(key))

    def cast_gate_outcome(self, anime_id: int) -> CastGateOutcome | None:
        return self.cast_outcomes.get(anime_id)

    def put_cast_gate_outcome(self, outcome: CastGateOutcome) -> None:
        self.cast_outcomes[outcome.anime_id] = outcome

    def replace_cast_gate_entities(self, anime_id: int, rows: Sequence[CastGateEntity]) -> None:
        self.cast_entities[anime_id] = tuple(rows)

    def active_version(self, key: mat_models.ViewKey) -> int | None:
        """지금 유효한 판 번호(산출된 적 없으면 None) — 기록이 없으면 나열의 마지막이 활성이다.

        이 슬롯에는 되돌리기가 없다(포인터를 뒤로 옮기는 것은 계약 표면의 쓰기다). 활성이 마지막 판이
        아닌 것은 사람 수정본 위에 기계 산출을 쌓았을 때뿐이다.
        """
        history = self.version_log.get(_view_marker(key))
        if not history:
            return None
        return self.active_pointer.get(_view_marker(key), len(history))

    def stored_input_hash(self, key: mat_models.ViewKey) -> str | None:
        if _view_marker(key) in self.regen_reserved:
            return None  # 재생성 예약 — 판별 ②·러너 2단 검증 둘 다 "재생성"으로 갈린다.
        view = self.get_view(key)
        return view.input_hash if view is not None else None

    def request_regen(self, request: mat_models.RegenRequest) -> bool:
        marker = _view_marker(request.key)
        if marker not in self.views:
            return False  # 산출된 적 없는 뷰는 재생성 대상이 아니다(신규 산출은 요청 구간 plan 몫).
        self.regen_reserved.add(marker)
        if request.explicit:
            self.regen_explicit.add(marker)
        merged = mat_models.join_regen_instructions(
            self.regen_instructions.get(marker), request.instruction
        )
        if merged:
            self.regen_instructions[marker] = merged
        return True

    def regen_instruction(self, key: mat_models.ViewKey) -> str | None:
        return self.regen_instructions.get(_view_marker(key))

    def markers(self) -> list[tuple[int, int, str, str]]:
        return list(self.views)

    def compaction_digests(self, anime_id: int) -> dict[tuple[int, int, str, str], str]:
        return {
            marker: view.compaction_body_digest
            for marker, view in self.views.items()
            if marker[0] == anime_id and view.compaction_body_digest
        }

    def pass1_digests(self, anime_id: int) -> dict[tuple[int, int, str, str], str]:
        return {
            marker: view.prefix_pass1_digest
            for marker, view in self.views.items()
            if marker[0] == anime_id and view.prefix_pass1_digest
        }


# ── 승계 판정 접점(재물질화 뷰 착지 → 계약 표면) ──────────────────────
# 판정기·적용 어댑터는 이미 있었고 없던 것은 **호출자**다. 재물질화는 뷰를 draft로 내려놓고 가므로,
# 이 접점이 없으면 데이터-only 변경(링크 승인·회차명 교정)까지 어드민이 전건 재승인해야 한다.
# 판정은 계약 표면 뒤의 파이썬 정본 단일이고, 여기서 하는 일은 **입력을 정직하게 구성하는 것**뿐이다.

# 뷰 행의 위험 신호 6종 — 승계 판정의 「새 신호」는 이 축에서 직전 뷰와의 차집합으로 낸다.
VIEW_SIGNAL_FIELDS: tuple[str, ...] = (
    "signal_forward_bleed",
    "signal_harness",
    "signal_enriched_auto",
    "signal_name_auto",
    "signal_masking_fallback",
    "signal_isolation",
)

# 변경 원인을 하나도 귀속하지 못한 재물질화의 원인 이름. **사람 해소분 어휘 밖**이라 승계가 닫힌다 —
# 원인 미상은 곧 "사람이 검토했다는 근거 없음"이고, 그 상태로 자동 승인을 열면 무단 게시가 된다.
UNATTRIBUTED_CAUSE_KIND = "unattributed"


class SuccessionSurface(Protocol):
    """뷰 착지 직후 계약 표면이 하는 두 가지 — 승계 적용(재물질화 뷰)·clean 전이(신규 뷰).

    인메모리·PG 어댑터가 그대로 만족한다. 두 메서드를 한 Protocol에 두는 이유는 호출 지점이 하나라서다
    (뷰 영속 슬롯) — 착지한 뷰가 직전 버전을 가졌는가에 따라 둘 중 하나만 불린다.
    """

    def apply_succession(
        self, view_key: dict[str, Any], succession_input: SuccessionInput, *, at: datetime
    ) -> SuccessionDecision: ...

    def validate_view(self, view_key: dict[str, Any], *, at: datetime) -> bool: ...


@dataclass(frozen=True)
class PriorView:
    """재물질화 **직전** 뷰의 승계 판정 재료 — 상태 + 그때 켜져 있던 위험 신호.

    직전 상태를 물질화 슬롯이 아니라 주입 원천에서 읽는 이유는 저장 매체마다 사실의 소재가 다르기
    때문이다: 프로덕션은 `materialized_view` 한 행이라 물질화 슬롯이 곧 승인 상태의 원천이지만,
    인메모리 조립은 물질화 슬롯과 계약 표면이 다른 dict라 승인·게시 상태는 계약 쪽에만 있다.
    """

    status: str
    signals: frozenset[str] = frozenset()
    # 직전 대표 판이 사람 직접 교정본인가 — 그 자리를 대신하는 기계 산출은 승인을 잇지 않는다.
    admin_edited: bool = False


@dataclass(frozen=True)
class SuccessionCauses:
    """이 잡이 쌓은 변경 원인 전량(잡 스코프). 뷰별 귀속이 아니라 **잡 단위 합집합**이다.

    뷰별로 좁히려면 트리거마다 그것이 닿는 뷰 집합을 되짚어야 하는데, 그 산식은 후보 산출(반경
    규칙표)과 한 벌 더 생기고 어긋나는 순간 조용히 넓어진다 — 넓어지는 방향이 곧 무단 자동 승인이다.
    합집합은 반대로 **과차단**이다: 잡에 사람 미검토 원인이 하나라도 섞이면 그 잡의 재물질화 뷰는
    전부 재승인 대상이 된다(승계가 없던 종전 동작과 같은 자리로 떨어진다).

    예외는 반대 방향이다 — 반경이 뷰 한 장인 사람 원인(뷰 직접 교정)은 이 합집합에 넣지 않고 그 뷰에만
    더한다. 합집합에 넣으면 넓어지는 쪽이 사람 해소분이라, 같은 잡의 다른 재물질화 뷰가 그 원인으로
    승인을 잇는다.
    """

    causes: tuple[ChangeCause, ...] = ()
    full_reprocess: bool = False


class RevealRecords(Protocol):
    """이번 잡이 읽은 공개 회차 기록 — 그 뷰의 행과, 행 이름들의 공개 회차를 기준값으로 되돌린 지문 집합."""

    def reveal_rows(self, key: mat_models.ViewKey) -> tuple[mat_models.NameRevealPendingRow, ...]: ...

    def baseline_hashes(
        self, key: mat_models.ViewKey, rows: Sequence[mat_models.NameRevealPendingRow]
    ) -> frozenset[str]: ...


class SourceRevealRecords(RevealRecords, Protocol):
    """원어 쪽 — 같은 자리 번역 뷰가 따를 원어 판정을 잡 안에 둔다."""

    def remember_reveal_verdict(self, key: mat_models.ViewKey, kinds: tuple[str, ...]) -> None: ...

    def reveal_verdict(self, key: mat_models.ViewKey) -> tuple[str, ...] | None: ...


def _closing_causes(kinds: Sequence[str]) -> tuple[str, ...]:
    """원어 판정을 따르는 번역 뷰의 원인 — 원어가 닫은 원인(사람 해소 아님)만."""
    return tuple(kind for kind in kinds if not ChangeCause.from_kind(kind).human_resolved)


def _with_cause(causes: SuccessionCauses, cause: ChangeCause) -> SuccessionCauses:
    """원인 하나를 더한 사본 — 이미 있으면 그대로."""
    if cause in causes.causes:
        return causes
    return SuccessionCauses(causes=(*causes.causes, cause), full_reprocess=causes.full_reprocess)


@dataclass(frozen=True)
class AppliedSuccession:
    """적용 1건의 관측 기록(진단·테스트가 "정말 붙었는가"를 여기서 본다)."""

    key: mat_models.ViewKey
    decision: SuccessionDecision


@dataclass
class SuccessionApplyingViewStore:
    """뷰 영속 슬롯 데코레이터 — 새 뷰 버전이 착지한 **직후** 계약 표면의 전이를 부른다.

    쓰기 지점에 붙는 이유는 그 자리가 "물질화가 실제로 일어났다"를 아는 유일한 지점이기 때문이다.
    계획·판별 단계는 후보를 낼 뿐이고, 후보 중 무엇이 새 버전을 남겼는지는 쓰기가 안다.

    직전 뷰 유무가 두 갈래를 가른다:
      - **있으면** 승계 판정(재물질화 — 사람이 이미 승인한 뷰의 재승인 부담을 없앤다).
      - **없으면** clean 전이(신규 산출 — 게이트 통과·검역 무플래그면 draft→validated). 판정은
        계약 표면이 하고 여기서는 부르기만 한다. 이 호출이 없던 동안 신규 뷰는 게이트가 깨끗해도
        draft에 머물러, 어드민이 건건이 검역 해제 버튼을 눌러야 승인 대기 칸으로 올라갔다.

    두 갈래 모두 **판정 로직은 계약 표면 뒤**에 있다 — 이 데코레이터는 어느 쪽을 부를지만 안다.
    """

    inner: ViewStore
    # `apply_succession`·`validate_view` 보유 표면(계약 스토어). 판정·전이는 전부 이 뒤에 있다.
    surface: SuccessionSurface
    prior: Callable[[mat_models.ViewKey], PriorView | None]
    causes: Callable[[], SuccessionCauses]
    clock: Callable[[], datetime]
    applied: list[AppliedSuccession] = field(default_factory=list)
    # clean 전이가 성립한 신규 뷰(진단·테스트가 "정말 붙었는가"를 여기서 본다 — 검역·게이트 결손
    # 뷰는 전이가 0행이라 담기지 않는다).
    validated: list[mat_models.ViewKey] = field(default_factory=list)
    # 다시 만들어질 뷰 기록의 승계 원인(원어 키만) — 그 뷰의 기록 행과 이번 조립 전 입력 지문. 기록 행이 사람
    # 교정 원인을 갖고 예상 지문이 지금 지문과 같을 때만 그 뷰의 원인에 교정을 더한다(미주입 = 잡 원인만).
    pending: Callable[[mat_models.ViewKey], mat_models.RebuildPendingRow | None] | None = None
    prefix_hash: Callable[[mat_models.ViewKey], str | None] | None = None
    # 그 뷰에만 붙는 원인(뷰 직접 교정 — 장부 `view_causes_for`). 미주입 = 잡 원인만.
    view_causes: Callable[[mat_models.ViewKey], tuple[ChangeCause, ...]] | None = None
    # 공개 회차 기록의 승계 원인 재료 — 원어·번역 노드가 이번 잡에 읽은 기록 행과 기준값 지문. 원어 쪽은 원어
    # 뷰를 쓰기 전에 정한 판정도 잡 안에 둔다(같은 자리 번역 뷰가 따른다). 미주입 = 공개 회차 판정 없음.
    reveal_source: SourceRevealRecords | None = None
    reveal_translation: RevealRecords | None = None
    # 사람 수정본 위에 새 판만 쌓인 뷰(진단·테스트 관측점 — 대표 판 상태는 건드리지 않았다).
    stacked: list[mat_models.ViewKey] = field(default_factory=list)

    def cast_gate_outcome(self, anime_id: int) -> CastGateOutcome | None:
        return self.inner.cast_gate_outcome(anime_id)

    def put_cast_gate_outcome(self, outcome: CastGateOutcome) -> None:
        self.inner.put_cast_gate_outcome(outcome)

    def replace_cast_gate_entities(self, anime_id: int, rows: Sequence[CastGateEntity]) -> None:
        self.inner.replace_cast_gate_entities(anime_id, rows)

    def put_card_sources(
        self, key: mat_models.ViewKey, rows: Sequence[Mapping[str, Any]]
    ) -> None:
        writer = getattr(self.inner, "put_card_sources", None)
        if writer is not None:
            writer(key, rows)

    def copy_card_sources(self, source: mat_models.ViewKey, target: mat_models.ViewKey) -> None:
        copier = getattr(self.inner, "copy_card_sources", None)
        if copier is not None:
            copier(source, target)

    def card_sources(self, key: mat_models.ViewKey) -> list[dict[str, Any]]:
        reader = getattr(self.inner, "card_sources", None)
        return reader(key) if reader is not None else []

    def rebuild_pending(self, anime_id: int) -> list[mat_models.RebuildPendingRow]:
        reader = getattr(self.inner, "rebuild_pending", None)
        return reader(anime_id) if reader is not None else []

    def replace_rebuild_pending(
        self, anime_id: int, rows: Sequence[mat_models.RebuildPendingRow], *, job_id: Any, at: Any
    ) -> None:
        self.inner.replace_rebuild_pending(anime_id, rows, job_id=job_id, at=at)

    def resolve_rebuild_pending(self, key: mat_models.ViewKey) -> None:
        resolver = getattr(self.inner, "resolve_rebuild_pending", None)
        if resolver is not None:
            resolver(key)

    def resolve_rebuild_pending_translation(self, key: mat_models.ViewKey) -> None:
        resolver = getattr(self.inner, "resolve_rebuild_pending_translation", None)
        if resolver is not None:
            resolver(key)

    def name_reveal_pending(self, anime_id: int) -> list[mat_models.NameRevealPendingRow]:
        reader = getattr(self.inner, "name_reveal_pending", None)
        return reader(anime_id) if reader is not None else []

    def resolve_name_reveal_pending(
        self, key: mat_models.ViewKey, rows: Sequence[mat_models.NameRevealPendingRow]
    ) -> None:
        resolver = getattr(self.inner, "resolve_name_reveal_pending", None)
        if resolver is not None:
            resolver(key, rows)

    def name_reveal_holds(self, anime_id: int) -> list[mat_models.NameRevealPendingRow]:
        reader = getattr(self.inner, "name_reveal_holds", None)
        return reader(anime_id) if reader is not None else []

    def prune_stale_name_reveal_holds(self, anime_id: int) -> None:
        pruner = getattr(self.inner, "prune_stale_name_reveal_holds", None)
        if pruner is not None:
            pruner(anime_id)

    def record_name_reveal_drift(self, rows: Sequence[mat_models.NameRevealPendingRow]) -> None:
        self.inner.record_name_reveal_drift(rows)

    def write_view(self, view: mat_models.MaterializedView) -> bool | mat_models.StackedWrite:
        before = self.prior(view.key)
        # 쓰기 **전**에 읽는다 — 조립은 쓴 뒤 그 뷰의 기록 행을 지운다.
        causes = self._causes_for(view.key, view)
        if self._source_left_approval(view, before, causes):
            wrote = self.inner.write_view(view, force_new=True)
        else:
            wrote = self.inner.write_view(view)
        if wrote is mat_models.STACKED:
            # 사람 수정본 위에 기계 산출이 판으로만 쌓였다 — 대표 판은 교정본 그대로다. 승계·클린 전이는
            # 대표 판에 걸리는 쓰기라 부르지 않는다(부르면 교정본의 승인·게시 상태가 움직인다). 쌓인 판의
            # 상태는 저장 슬롯이 승인 대기·draft로 정해 두었다.
            self.stacked.append(view.key)
            return wrote
        if wrote is False:
            # 같은 산출이라 새 판이 없다 — 승계를 부르면 아무것도 바뀌지 않은 뷰의 상태가 움직인다
            # (재승인·대표 판 변경). 반환이 None인 옛 슬롯은 종전대로 새 판으로 읽는다.
            # 다만 draft는 클린 전이를 다시 받는다: 승인 취소 → 재생성, 강등·끊긴 잡이 남긴 draft는
            # 종전에는 재조립이 새 판을 쌓으며 승인 대기로 돌아왔는데, 무판이면 빠져나올 길이 없다
            # (어드민 승인은 승인 대기만, 검역 해제는 검역 draft만 받는다). 전이는 게이트·검역을 다시
            # 확인하는 조건부라 과승인을 열지 않는다.
            if (
                before is not None
                and before.status == "draft"
                and self.surface.validate_view(view.key.as_dict(), at=self.clock())
            ):
                self.validated.append(view.key)
            return False
        if before is None:
            if self.surface.validate_view(view.key.as_dict(), at=self.clock()):
                self.validated.append(view.key)
            return True
        source = self._source_prior(view.key)
        decision = self.surface.apply_succession(
            view.key.as_dict(),
            succession_input_for(before, view, causes, source=source),
            at=self.clock(),
        )
        self.applied.append(AppliedSuccession(key=view.key, decision=decision))
        # 승계 비적용(직전이 승인 계열 아님 — 승인 대기·검역 중 뷰의 재물질화)은 행을 건드리지
        # 않아 물질화가 내려놓은 draft가 남는다. 그 뷰도 클린 전이의 대상이다: 전이는 파이프라인
        # 전담이고 게이트·검역 판정은 계약 함수가 내장하므로 여기서 부르는 것이 과승인을 열지
        # 않는다. 부르지 않으면 증분이 돌 때마다 승인 대기분이 draft로 되돌아가 어드민이 같은
        # 뷰를 다시 올려야 한다(재발사 실측 — 경계 1 전체가 증분 한 번에 승인 대기에서 이탈).
        if decision.outcome is SuccessionOutcome.NOT_APPLICABLE and self.surface.validate_view(
            view.key.as_dict(), at=self.clock()
        ):
            self.validated.append(view.key)
        return True

    def _causes_for(
        self, key: mat_models.ViewKey, view: mat_models.MaterializedView | None = None
    ) -> SuccessionCauses:
        """그 뷰의 승계 원인 = 잡 원인 + 그 뷰에만 붙은 원인(뷰 직접 교정) + 두 기록(사실 교정·공개 회차)의
        원인.

        뷰 직접 교정 원인과 기록 원인은 그 뷰에만 붙는다 — 잡 단위 원인을 뷰별로 넓히는 자리가 이 둘이다.
        기록된 바뀜은 앞선 잡(「사실만 반영」·어드민 공개 회차 저장)에서 일어나 이번 잡 원인에 없으므로,
        기록이 있는 뷰는 늘 그 바뀜의 원인을 하나 더 받는다. 기록을 읽지 못하면 누가 봤는지 모르는 바뀜이라
        승계를 닫는다.
        """
        causes = self.causes()
        if self.view_causes is not None:
            for cause in self.view_causes(key):
                causes = _with_cause(causes, cause)
        try:
            kinds = self._record_causes(key, view)
        except Exception:
            _LOG.warning("다시 만들어질 뷰 기록 원인 읽기 실패 — 승계를 닫는다", exc_info=True)
            kinds = (REBUILD_PENDING_UNATTRIBUTED_CAUSE,)
            if key.lang == mat_models.LANG_EN and self.reveal_source is not None:
                self.reveal_source.remember_reveal_verdict(key, kinds)
        for kind in kinds:
            causes = _with_cause(causes, ChangeCause.from_kind(kind))
        return causes

    def _record_causes(
        self, key: mat_models.ViewKey, view: mat_models.MaterializedView | None = None
    ) -> tuple[str, ...]:
        """두 기록이 그 뷰에 더하는 원인 이름.

        원어 뷰는 판정을 잡 안에 남긴다(같은 자리 번역 뷰가 따른다 — 원어 기록 행은 원어를 쓴 뒤 지워져 번역
        쪽에서 다시 잴 수 없다). 번역 뷰는:

        - 자기 공개 회차 행에 늦춤이 하나라도 있으면 `reveal-mask`로 닫는다.
        - 자기 행이 앞당김뿐이고 같은 자리 원어 사실 교정 기록과 원어 판정이 함께 있으면 원어 판정을 따른다 —
          사실 교정이 원어 원천을 바꿔 번역 지문만으로는 두 바뀜을 가를 수 없다.
        - 그 밖의 앞당김 행은 번역 지문으로 판정한다(저장 지문이 기준값 지문 가운데 있는가).
        - 자기 행이 없으면 원어 판정을 따르고, 원어 판정이 없으면 원어 사실 기록만으로 판정한다.

        원어 판정을 따른다 = 원어가 닫은 원인(사람 해소 아님)만 더한다. 원어가 이어받았으면 원인을 더하지 않고
        원어 상태 갈래로 간다 — 번역만 잡 원인으로 승인을 이어 원어와 갈리지 않게.
        """
        source = (
            key
            if key.lang == mat_models.LANG_EN
            else mat_models.ViewKey(key.anime_id, key.boundary_n, mat_models.LANG_EN, key.block_type)
        )
        fact = self.pending(source) if self.pending is not None and self.prefix_hash is not None else None
        if key.lang == mat_models.LANG_EN:
            kinds = self._source_record_causes(key, fact, view)
            if self.reveal_source is not None:
                self.reveal_source.remember_reveal_verdict(key, kinds)
            return kinds
        own = self.reveal_translation.reveal_rows(key) if self.reveal_translation is not None else ()
        followed = self.reveal_source.reveal_verdict(source) if self.reveal_source is not None else None
        if own:
            if any(row.direction == mat_models.REVEAL_MASK for row in own):
                return (REVEAL_MASK_CAUSE,)
            if fact is not None and followed is not None:
                return _closing_causes(followed)
            return self._unmask_causes(key, own, self.reveal_translation)
        if followed is not None:
            return _closing_causes(followed)
        return self._fact_causes(source, fact, translated=True)

    def _source_record_causes(
        self,
        key: mat_models.ViewKey,
        fact: mat_models.RebuildPendingRow | None,
        view: mat_models.MaterializedView | None = None,
    ) -> tuple[str, ...]:
        """원어 뷰 — 공개 회차 행이 없으면 사실 교정 기록만으로, 있으면 판정표대로.

        - 늦춤 행이 하나라도 있으면 `reveal-mask`(게시본에 새 가림이 생긴다 — 재승인). 사실 기록 판정은 그대로
          곁들인다.
        - 앞당김 행만이면 먼저 저장 지문이 그 이름들의 공개 회차를 기준값으로 되돌린 지문 가운데 있는지 본다 —
          있으면 그 뷰의 바뀜은 앞당김뿐이라 `reveal-unmask`다. 사실 기록이 있어도 같다: 저장 뒤 돈 「사실만
          반영」은 앞당김으로 지문이 바뀐 뷰까지 원인 없는 기록으로 남긴다. 그 사이 다른 바뀜이 끼었으면
          기준값으로 되돌려도 저장 지문이 안 나온다.
        - 그렇지 않은데 사실 교정 기록이 있으면 사실 기록 단독 판정을 대신한다: 지금 지문이 예상 지문과
          같거나(저장 뒤 교정 기록) 예상 지문이 기준값 지문 가운데 있으면(교정 기록 뒤 저장) 교정과 앞당김
          둘 다 사람 해소다.
        """
        rows = self.reveal_source.reveal_rows(key) if self.reveal_source is not None else ()
        if not rows:
            return self._fact_causes(key, fact, translated=False)
        if any(row.direction == mat_models.REVEAL_MASK for row in rows):
            return (REVEAL_MASK_CAUSE, *self._fact_causes(key, fact, translated=False))
        if self._card_fell_back(key, rows, view):
            return (REBUILD_PENDING_UNATTRIBUTED_CAUSE,)
        explained = self._unmask_causes(key, rows, self.reveal_source)
        if fact is None or explained == (REVEAL_UNMASK_CAUSE,):
            return explained
        expected = fact.expected_input_hash
        if (
            fact.cause == mat_models.PROV_CORRECTED
            and expected
            and (
                self.prefix_hash(key) == expected
                or expected in self.reveal_source.baseline_hashes(key, rows)
            )
        ):
            return (mat_models.PROV_CORRECTED, REVEAL_UNMASK_CAUSE)
        return (REBUILD_PENDING_UNATTRIBUTED_CAUSE,)

    def _card_fell_back(
        self,
        key: mat_models.ViewKey,
        rows: Sequence[mat_models.NameRevealPendingRow],
        view: mat_models.MaterializedView | None,
    ) -> bool:
        """기준값 정책의 프리픽스는 압축 카드를 실었는데 지금 쓰는 판에는 카드가 없다(전송 실패·형태 폐기로
        원문 나열에 떨어졌다) — 기준값 지문이 「카드 있음」으로 잰 값이라 저장 지문과 맞아도 바뀜이 앞당김뿐이
        아니다.
        """
        probe = getattr(self.reveal_source, "baseline_had_card", None)
        if view is None or probe is None or view.compaction_body_digest:
            return False
        return bool(probe(key, rows))

    def _fact_causes(
        self,
        source: mat_models.ViewKey,
        fact: mat_models.RebuildPendingRow | None,
        *,
        translated: bool,
    ) -> tuple[str, ...]:
        """사실 교정 기록만의 원인 — 사람 교정이고 예상 지문이 지금 조립 전 지문과 같으면 교정(번역은 원인
        없이 원어를 따른다), 그 밖(원인 없음·지문 어긋남)은 승계를 닫는다."""
        if fact is None:
            return ()
        carried = (
            fact.cause == mat_models.PROV_CORRECTED
            and bool(fact.expected_input_hash)
            and self.prefix_hash(source) == fact.expected_input_hash
        )
        if not carried:
            return (REBUILD_PENDING_UNATTRIBUTED_CAUSE,)
        return () if translated else (mat_models.PROV_CORRECTED,)

    def _unmask_causes(
        self,
        key: mat_models.ViewKey,
        rows: Sequence[mat_models.NameRevealPendingRow],
        records: RevealRecords,
    ) -> tuple[str, ...]:
        stored = self.inner.stored_input_hash(key)
        if stored and stored in records.baseline_hashes(key, rows):
            return (REVEAL_UNMASK_CAUSE,)
        return (REBUILD_PENDING_UNATTRIBUTED_CAUSE,)

    def _source_left_approval(
        self, view: mat_models.MaterializedView, before: PriorView | None, causes: SuccessionCauses
    ) -> bool:
        """승인된 번역 판인데 원어 형제가 승인 계열 밖이고, 새 판이면 승계가 그 번역을 승인 계열 밖으로
        내릴 때 — 같은 산출이어도 새 판으로 승계 판정을 받는다.

        원어가 바뀌어 승인 대기로 떨어졌는데 번역 산출이 그대로면, 무판은 번역을 승인 상태로 남겨 원어만
        승인 대기에 묻힌다 — 번역 승인이 원어를 함께 올리는 동선(동반 승인)이 끊긴다. 승계 판정을 미리
        재 보는 이유는 사람 해소 원인만 있는 잡이다: 그때 승계는 승인을 잇고 번역이 승인 계열에 남으므로,
        새 판을 쌓아도 대표 판·재게시만 바뀌고 다음 잡에 같은 조건이 또 참이 된다(판이 잡마다 쌓인다).
        사람 교정본이 유지되는 번역(교정 바탕과 같은 산출)은 강제해도 새 판이 서지 않는다 — 교정 문장을
        지키는 쪽을 택했고, 그때 원어는 원어 쪽에서 직접 승인한다.

        미리 재는 원인은 실제 승계와 같은 그 뷰 원인이다(잡 원인 + 그 뷰에만 붙은 원인) — 잡 원인만 보면 다시
        만든 요약을 그 뷰가 싣는 것처럼 뷰에만 붙은 기계 원인을 놓쳐, 사람 해소 원인만 있는 잡에서 무판으로
        승인이 남는다.
        """
        key = view.key
        if key.lang == mat_models.LANG_EN or before is None:
            return False
        if before.status not in SUCCEEDABLE_PRIOR_STATUSES:
            return False
        source = self._source_prior(key)
        if source is None or source.status in SUCCEEDABLE_PRIOR_STATUSES:
            return False
        decision = judge_succession(succession_input_for(before, view, causes, source=source))
        return decision.result_status not in SUCCEEDABLE_PRIOR_STATUSES

    def _source_prior(self, key: mat_models.ViewKey) -> PriorView | None:
        """번역 뷰의 원천(원어) 대표 판 — 상태와 사람 수정본 표시가 A-2 갈래의 입력(원어 뷰·원천 미상은 None).

        DAG가 원어 확정 → 번역 순서라 이 시점 원어 행에는 이번 잡의 승계 판정이 이미 적용돼 있다.
        원어 축은 전역 EN 고정이다(이름 원천 EN 종속 — 도메인 확장 시 재론).
        """
        if key.lang == mat_models.LANG_EN:
            return None
        return self.prior(
            mat_models.ViewKey(
                anime_id=key.anime_id,
                boundary_n=key.boundary_n,
                lang=mat_models.LANG_EN,
                block_type=key.block_type,
            )
        )

    def get_view(self, key: mat_models.ViewKey) -> mat_models.MaterializedView | None:
        return self.inner.get_view(key)

    def stored_input_hash(self, key: mat_models.ViewKey) -> str | None:
        return self.inner.stored_input_hash(key)

    def request_regen(self, request: mat_models.RegenRequest) -> bool:
        return self.inner.request_regen(request)

    def regen_instruction(self, key: mat_models.ViewKey) -> str | None:
        return self.inner.regen_instruction(key)

    def markers(self) -> list[tuple[int, int, str, str]]:
        return self.inner.markers()

    def compaction_digests(self, anime_id: int) -> dict[tuple[int, int, str, str], str]:
        return self.inner.compaction_digests(anime_id)

    def pass1_digests(self, anime_id: int) -> dict[tuple[int, int, str, str], str]:
        return self.inner.pass1_digests(anime_id)

    def active_version(self, key: mat_models.ViewKey) -> int | None:
        return self.inner.active_version(key)


def view_signals(view: mat_models.MaterializedView) -> frozenset[str]:
    """뷰 행에 켜진 위험 신호 이름 집합."""
    return frozenset(name for name in VIEW_SIGNAL_FIELDS if getattr(view, name))


def succession_input_for(
    prior: PriorView,
    view: mat_models.MaterializedView,
    causes: SuccessionCauses,
    *,
    source_status: str | None = None,
    source: PriorView | None = None,
) -> SuccessionInput:
    """판정 입력 구성 — 관대하게 만들지 않는 것이 이 함수의 전부다.

    `new_signals`는 직전 뷰 대비 **새로** 켜진 신호만 담는다(이미 사람이 보고 승인한 신호는 재검토
    사유가 아니다). `gates_clean`은 게이트 2종 통과에 더해 검역(신호 ①)·격리 부재까지 요구한다 —
    승계 불가 판정의 착지가 validated(승인 대기)냐 draft냐를 가르는 값이라, 의심스러우면 낮은 쪽으로
    떨어뜨린다. 원인이 하나도 귀속되지 않았으면 사람 해소분 어휘 밖의 원인을 세워 승계를 닫는다.
    `source_status`(번역 뷰 전용 — 원어 행 상태)는 A-2 갈래의 입력이다. 원인은 잡 장부 그대로이고, 뷰별로
    더하는 것은 그 뷰의 직접 교정 원인과 다시 만들어질 뷰 기록의 사람 교정 원인뿐이다
    (`SuccessionApplyingViewStore._causes_for` — 기록 원인은 예상 입력 지문이 같을 때만). 직전 대표 판이 사람
    수정본인데 이번 판이 기계 산출이면 승계를 닫는다(원천 상태 갈래 포함). `source`(원어 대표 판)를 주면
    상태와 함께 사람 수정본 표시를 읽는다 — 원어가 사람 수정본이면 기계 번역 판의 원천 상태 갈래가 닫힌다.
    """
    attributed = causes.causes or (ChangeCause.from_kind(UNATTRIBUTED_CAUSE_KIND),)
    return SuccessionInput(
        prior_status=prior.status,
        change_causes=attributed,
        new_signals=view_signals(view) - prior.signals,
        is_full_reprocess=causes.full_reprocess,
        gates_clean=view.gates_clean,
        source_status=source.status if source is not None else source_status,
        prior_admin_edited=prior.admin_edited and not view.admin_edited,
        source_admin_edited=source is not None and source.admin_edited and not view.admin_edited,
    )


def view_store_prior_source(store: ViewStore) -> Callable[[mat_models.ViewKey], PriorView | None]:
    """직전 뷰 원천 = 물질화 슬롯 자신(프로덕션 — `materialized_view` 단일 행).

    같은 행에 승인 상태와 물질화 산출이 함께 있으므로 쓰기 직전의 행이 곧 승계 판정의 직전 상태다.
    """

    def _prior(key: mat_models.ViewKey) -> PriorView | None:
        view = store.get_view(key)
        if view is None:
            return None
        return PriorView(status=view.status, signals=view_signals(view), admin_edited=view.admin_edited)

    return _prior


def contract_prior_source(
    surface: Any, *, slot: ViewStore | None = None
) -> Callable[[mat_models.ViewKey], PriorView | None]:
    """직전 뷰 원천 = 계약 표면의 행(인메모리 조립 — 승인·게시 상태가 그쪽에만 있다).

    행 조회 표면(`get_view`)이 없는 표면이면 직전 상태를 알 길이 없다 — 그때는 None을 돌려
    승계를 부르지 않는다(모르는 상태를 approved로 가정하지 않는다).

    사람 수정본 표시는 물질화 슬롯(`slot`)의 활성 판도 본다 — 인메모리 조립에서는 교정본이 그 슬롯에만
    쓰이고 계약 행에는 표시가 없을 수 있다. 어느 쪽이든 참이면 참이다(놓치는 쪽이 승인을 연다).
    """

    def _prior(key: mat_models.ViewKey) -> PriorView | None:
        reader = getattr(surface, "get_view", None)
        if reader is None:
            return None
        row = reader(contract_view_key(key))
        if row is None:
            return None
        signals = frozenset(name for name, on in row.review_signals().items() if on)
        active = slot.get_view(key) if slot is not None else None
        edited = bool(getattr(row, "admin_edited", False)) or bool(active is not None and active.admin_edited)
        return PriorView(status=row.status, signals=signals, admin_edited=edited)

    return _prior


def contract_view_key(key: mat_models.ViewKey) -> ContractViewKey:
    """물질화 뷰 키 → 계약 표면 뷰 키(같은 4튜플·다른 슬라이스 타입)."""
    return ContractViewKey.from_dict(key.as_dict())


# ── 작품 표시명 — 수집 산출(`anime_meta`)이 원천 ──────────────────────
# 작품 제목은 등록 입력이 아니다: 수집이 AniList 타이틀 3종과 TMDB 한국어 제목을 이미 영속한다.
# 원어 제목(native)은 어느 축에서도 후보가 아니다 — 일본어 원제는 한국어 화면에도 영어 화면에도
# 작품명 자리에 놓지 않는다.
#
# **후보 체인은 언어 축을 탄다.** 뷰에 스탬프되는 작품명은 그 뷰의 언어로 읽히는 문자열이라, 한 체인을
# 두 언어에 공유하면 한쪽이 반드시 오염된다(실측: en 뷰 인물 관계도의 작품명이 '원피스'였다 — en
# payload에 남은 한글은 이 필드가 전부였다).
_TITLE_CHAIN_KO = ("title_ko", "title_english", "title_romaji")
# en 축에 title_ko가 없는 것이 이 표의 요점이다 — 영어 화면에 한국어 제목을 실을 바에는 미확보로
# 다루는 편이 낫다(아래 `require_…`가 그 판단을 예외로 세운다). 로마자는 AniList가 사실상 항상
# 주므로 정상 경로에서 이 체인이 비는 일은 없다.
_TITLE_CHAIN_EN = ("title_english", "title_romaji")

# 글로서리 확정 표기가 존재하는 유일한 번역 언어. process `glossary_entry`의 표기 열이 `display_ko`
# 하나라 저장 축 자체가 KO 전용이다 — 번역 언어가 늘면 이 상수를 조건식으로 바꾸는 게 아니라
# 저장 축(표기 열)부터 언어별로 늘려야 한다. 그때까지 다른 언어는 표기 없음(빈 글로서리 주입) 취급.
_GLOSSARY_DISPLAY_LANG = mat_models.LANG_KO


def anime_display_title(collect: Any, anime_id: int, *, lang: str = mat_models.LANG_KO) -> str | None:
    """언어별 작품 표시명 — 못 찾으면 None(빈 문자열로 접지 않는다: 미확보와 빈 이름은 다르다).

    기본값이 한국어인 것은 이 함수의 다른 소비가 한국어 서비스 축(삽입곡 앨범명 대조)이기 때문이다.
    """
    meta = collect.get_anime_meta(anime_id) if collect is not None else None
    if meta is None:
        return None
    chain = _TITLE_CHAIN_EN if lang == mat_models.LANG_EN else _TITLE_CHAIN_KO
    for field_name in chain:
        candidate = getattr(meta, field_name, None)
        if candidate and candidate.strip():
            return candidate.strip()
    return None


def require_anime_display_title(collect: Any, anime_id: int, *, lang: str = mat_models.LANG_KO) -> str:
    """뷰에 스탬프할 언어별 작품 표시명 — 미확보는 예외다.

    빈 문자열을 실으면 게시 화면의 작품명 자리가 조용히 비고, 그 뷰는 검수에서 「이름 없는 작품」으로
    승인될 수 있다. 물질화는 수집 뒤에 도니 정상 경로에서는 항상 값이 있다 — 없다는 것은 메타 수집이
    실패했거나 건너뛰어졌다는 뜻이고, 그건 조용히 넘길 상태가 아니다.

    en 축에서 영어·로마자가 둘 다 비면 여기서 멈춘다(한국어 제목으로 접지 않는다). 그 뷰는 격리되고
    검수자가 원인을 본다 — 영어 화면에 한국어 제목이 실린 채 승인되는 쪽이 되돌리기 어렵다.
    """
    title = anime_display_title(collect, anime_id, lang=lang)
    if title is None:
        chain = "영어·로마자" if lang == mat_models.LANG_EN else "한국어·영어·로마자"
        msg = (
            f"작품 표시명 미확보: anime_id={anime_id} lang={lang} — 수집이 남긴 타이틀({chain})이 "
            "하나도 없다. 빈 이름으로 게시 뷰를 만들지 않는다."
        )
        raise ValueError(msg)
    return title


@dataclass(eq=False)  # eq=False = 정체성 해시 유지 — 게이트 잡 단위 메모의 키(해시 가능 필수)
class MaterializeRepositoryBridge:
    """materialize `MaterializeRepository` — 상류 6곳 읽기 + `materialized_view` 쓰기/읽기.

    상류는 읽기만(DDL 비침범)이되 **블록요약 행 하나만 예외**다(`write_block_summary`):
    구동 주체가 물질화라 생산·영속이 여기 붙고, process는 그 종류를 자기 권위적 교체에서 제외한다
    (`_MANAGED_SUMMARY_KINDS`). DDL 소유는 그대로 process다.

    하네스 마커(`harness_needs_human`·`harness_k_reached`)는 delta층
    `quality_review` 배선이 확정돼야 채워진다 — 미확정 구간에는 False(집계 신호 미가산, 보고 사항).
    """

    delta_store: DeltaStore
    registry: RegistryStore
    collect: InMemoryCollectStore | PostgresCollectStore
    process: ProcessTables | PostgresProcessTables
    subtitle: SubtitleStore
    ordinals: Callable[[int], Sequence[int]]
    blocks: Sequence[Block]
    seasons: Callable[[int], Mapping[int, int]] = lambda _anime: {}
    # 삽입곡 링크 프로젝션 입력(FR-19). 둘 다 None이면 링크 트랙 미배선 — 프로젝션은 곡명만으로
    # fallback 검색 URL을 만든다(두 필드 상시 채움이라 뷰는 그대로 산출된다).
    song_link_store: SongLinkStore | None = None
    song_catalog: SongCatalog | None = None
    # 소유 테이블 저장 슬롯 — 기본은 인메모리, 프로덕션 조립이 PG 어댑터로 치환한다(같은 표면).
    view_store: ViewStore = field(default_factory=InMemoryViewStore)
    # 회차 줄거리 원천 해석기(원천 이름 목록). None = 위키 글만(자막 줄거리 미배선 — 픽스처 경로).
    plot_source: PlotSourceResolver | None = None
    # 잡 정책 스냅숏(작품 → 정책 줄) — 물질화 계획 때 한 번 읽어, 그 잡의 조립·판별 지문·기준값 지문·번역
    # 판별이 끝까지 같은 값을 쓴다. 잡 도중 어드민 저장이 끼어도 한 잡이 두 정책을 섞지 않는다 — 섞으면 새
    # 정책으로 만든 판이 잡이 계획 때 읽은 옛 기록(또는 기록 없음)으로 승계를 잇고, 다음 잡은 지문이 같아 그
    # 기록을 지운다.
    _policy_snapshot: dict[int, list[proc_models.NamePolicyRow]] = field(default_factory=dict, repr=False)
    # 스냅숏이 열린 뒤 이번 잡이 쓴 뷰 키(작품 → 키) — 잡 끝 대조의 대상.
    _snapshot_writes: dict[int, set[mat_models.ViewKey]] = field(default_factory=dict, repr=False)

    # ── 상류 읽기 ──────────────────────────────────────────────────
    def active_deltas(self, anime_id: int, block: str) -> list[mat_models.DeltaRecord]:
        seasons = self.seasons(anime_id)
        # 포트 표면(`embeddings_of`)만 소비 — 인메모리 dict 직접 접근은 PG 어댑터에서 AttributeError로
        # 죽는다(물질화가 PG 스토어 위에서 처음 돈 스모크 실측).
        vectors = {
            chunk.source_id: chunk.vector
            for chunk in self.process.embeddings_of(anime_id)
            if chunk.vector is not None
        }
        # 병합 간선을 푼 대표 id로 읽는다 — 같은 인물이 표기별로 갈린 엔티티의 사실이 한 카드로 접히고,
        # 관계선·능력표 사용자가 같은 노드를 가리킨다. delta 단위 id는 **저장된 키**로 세운다(채점·
        # 임베딩·보강 후보가 그 id에 묶여 있다 — 대표 id로 바꾸면 전부 고아가 된다). 본문(`text`)도
        # 저장 그대로다: 요약 모델에게 병합 뒤 대표 id(뒤에 공개되는 이름의 슬러그일 수 있다)를
        # 보여줄 이유가 없다.
        identity = self.registry.identity(anime_id)
        out: list[mat_models.DeltaRecord] = []
        for version, fact in iter_active_facts(
            self.delta_store, anime_id, self.ordinals(anime_id), self.blocks
        ):
            if version.block.value != block:
                continue
            delta_id = delta_id_for(
                anime_id,
                version.episode_ordinal,
                version.block.value,
                fact.fold_key,
                version.body_hash,
            )
            score = self.subtitle.reliability_score(anime_id, delta_id)
            fold_key = identity.canonical(fact.fold_key)
            # 추출 파서가 걷어내기 전에 저장된 사실의 줄 번호 표기(「(line 7)」)를 여기서 한 번 더 걷는다 —
            # 저장 행은 append-only라 고칠 수 없고, 화면에 닿는 길은 이 읽기 표면 하나다. 표기가 없는 사실은
            # 같은 payload 객체가 그대로 실려 뷰 입력 해시가 움직이지 않는다(표기가 있던 뷰만 재조립 대상).
            # delta id는 저장 본문 해시 그대로다 — 채점·임베딩이 그 id에 묶여 있다.
            payload = strip_line_markers(fact.payload)
            out.append(
                mat_models.DeltaRecord(
                    delta_id=delta_id,
                    anime_id=anime_id,
                    block=version.block.value,
                    max_episode_touched=version.max_episode_touched,
                    fold_key=fold_key,
                    raw_fold_key=fact.fold_key,
                    text=payload_text(payload),
                    payload=identity.canonical_payload(dict(payload)),
                    lane=version.lane.value,
                    filler_arc_id=version.filler_arc_id,
                    # delta 종류 — fold의 소멸 처리 축 입력. 싣지 않으면 소멸 신호가 읽기 표면에서
                    # 사라져 '무효화'가 그 키의 최신 내용으로 접힌다(전투 종료 판정의 원천이기도 하다).
                    kind=fact.kind.value,
                    provenance=version.provenance,
                    # 회차 내 서사 순서 축 — 이 사실의 그라운딩 인용 줄(오름차순 정규화).
                    citation_lines=tuple(sorted(c.line for c in fact.citations)),
                    # 병합 무리 전원 — 글로서리·노출 정책 행은 이름마다 물리 id에 달려 있어, 이 사실이
                    # 어느 구성원의 행과 닿는지 보는 소비처(재물질화 반경·검수 신호)가 무리를 봐야 한다.
                    entity_ids=identity.members(fold_key),
                    active=True,
                    version=version.version,
                    season=seasons.get(version.episode_ordinal, 1),
                    # 체인 좌표 — 어드민 값 교정이 어느 회차 체인을 고칠지 가리키는 축이다.
                    episode_ordinal=version.episode_ordinal,
                    score_quarantined=bool(score and score.scoring_incomplete_isolated),
                    forward_bleed=bool(score and score.forward_bleed),
                    # 자문 축 — 환각 판정은 지금까지 채점 행에만 쌓이고 읽는 곳이 0이었다(표면화
                    # 공백). 여기서 실어야 물질화가 뷰 사유로 접을 수 있다.
                    hallucination=bool(score and score.hallucination),
                    hallucination_claims=tuple(score.hallucination_claims) if score else (),
                    embedding=vectors.get(delta_id),
                )
            )
        return out

    def usage_marks(self, anime_id: int, block: str) -> dict[str, tuple[int, ...]]:
        """fold 키 → 사용 기록 회차 — 추출의 「새 사실 없는 사용 보고」(능력표). 최근 창 판정 재료.

        키는 대표 id로 모은다(사실 쪽 `fold_key`와 같은 축) — 병합 전 원천 키로 남은 기록이 대표
        카드의 최근 사용에서 빠지지 않게 한다.
        """
        identity = self.registry.identity(anime_id)
        merged: dict[str, set[int]] = {}
        for key, episodes in self.delta_store.usage_marks(anime_id, Block(block)).items():
            merged.setdefault(identity.canonical(key), set()).update(episodes)
        return {key: tuple(sorted(episodes)) for key, episodes in merged.items()}

    def episode_presence(self, anime_id: int) -> dict[int, tuple[tuple[str, str], ...]]:
        """회차 등장 근거(subtitle 소유 표) — 참조가 이어진 행만 회차로 묶는다."""
        grouped: dict[int, list[tuple[str, str]]] = {}
        for row in self.subtitle.presence_for(anime_id):
            if row.entity_ref:
                grouped.setdefault(row.episode_ordinal, []).append((row.entity_ref, row.evidence))
        return {episode: tuple(pairs) for episode, pairs in sorted(grouped.items())}

    def entity_names(self, anime_id: int, lang: str) -> list[mat_models.EntityNameRow]:
        """이름 행 — `entity_id`는 병합을 푼 대표 id, `name_key`는 그 이름을 가진 물리 엔티티다.

        이름마다 제 공개 회차·제 한국어 표기를 지킨다: 병합 무리의 이름을 대표 한 표기로 뭉치면
        뒤에 공개되는 이름(본명·성)의 표기가 앞선 이름 자리에서 먼저 나간다. 한국어 표기는 그 이름을
        가진 물리 엔티티의 글로서리 행에서, **표면이 그 이름일 때만** 가져온다(옛 병합이 한 엔티티에
        두 이름을 남긴 경우 다른 이름의 표기를 빌려 쓰지 않는다 — 미확보면 원어 표면 유지).
        """
        identity = self.registry.identity(anime_id)
        classes = self.registry.name_classes(anime_id)
        display_by_owner = (
            {} if lang == mat_models.LANG_EN else self._display_ko_by_owner(anime_id)
        )
        names = self.registry.all_names(anime_id)
        # 공개 회차 무리 판정은 process 이름 행과 **같은 입력**이어야 한다 — 철자 쌍을 한쪽만 알면
        # 정책 행과 이름 행의 회차가 갈린다.
        group_reveals = group_name_reveals(
            names, identity, equivalents=token_equivalents(self.character_cast(anime_id))
        )
        reveals = {
            (n.entity_id, display_name_key(n.display_name)): group_reveals.get(
                (n.entity_id, n.display_name), n.reveal_episode
            )
            for n in names
        }
        rows: list[mat_models.EntityNameRow] = []
        for name in names:
            record = self.registry.get_entity(name.entity_id)
            surface = name.display_name
            if lang != mat_models.LANG_EN:
                # 언어별 표시명 = 글로서리 KO 표기(process 산출). 미확보면 원어 표기 유지(음차 fail-safe).
                surface = _owned_display(display_by_owner, name, reveals) or name.display_name
            name_class = classes.get(name.entity_id, (None, None))[0]
            rows.append(
                mat_models.EntityNameRow(
                    entity_id=identity.canonical(name.entity_id),
                    anime_id=anime_id,
                    lang=lang,
                    surface=surface,
                    reveal_episode=group_reveals.get(
                        (name.entity_id, name.display_name), name.reveal_episode
                    ),
                    # 가면↔본명 링크 — 입력 해시 성분이자 **정체 노출형 이미지의 reveal 상속 경로**
                    # (resolve가 이 링크 너머 본명 엔티티의 이름 reveal에서 자산 노출 회차를 유도한다).
                    # 링크가 바뀌면 재물질화가 트리거되도록 레지스트리 값을 그대로 싣는다(대표 id로 풀어
                    # — 본명 쪽이 병합됐어도 링크가 끊기지 않게).
                    alias_of=identity.canonical(name.mask_of) if name.mask_of else None,
                    is_person=counts_as_person(
                        record.kind.value if record is not None else None, name_class
                    ),
                    name_key=name.entity_id,
                    surface_en=name.display_name,
                )
            )
        return rows

    def _display_ko_by_owner(self, anime_id: int) -> dict[str, tuple[str, str | None]]:
        """물리 엔티티 id → (등재 원어 표면, 표기) — 철회 행은 표기 미확보와 같이 취급한다(0121).

        철회된 표기를 여기서 계속 쓰면 그 이름이 뷰 본문에 그대로 남아, 소비 채널 중 이 자리만
        어드민 판정을 모르는 상태가 된다. 미확보와 같은 자리로 떨어뜨리면 원어 표면이 유지되고
        번역은 일반 경로를 탄다(음차 fail-safe와 같은 방향).
        """
        out: dict[str, tuple[str, str | None]] = {}
        for entry in self.process.glossary_entries(anime_id):
            out.setdefault(
                entry.entity_id,
                (entry.surface_en, None if entry.is_withdrawn else entry.display_ko),
            )
        return out

    def character_cast(self, anime_id: int) -> list[CastMember]:
        """출연 목록(collect 소유) → 표출 게이트 대조 원소 — 행 전량(BACKGROUND 포함, 제외는 게이트 몫)."""
        return members_from_rows(self.collect.get_character_cast(anime_id))

    def cast_designations(self, anime_id: int) -> dict[str, str]:
        """사람이 정한 출연 목록 짝(FDH-355 — 엔티티 → AniList 캐릭터 번호 | `none`).

        게이트가 대표 엔티티의 값만 쓴다.
        """
        return self.registry.cast_designations(anime_id)

    def cast_native_calls(self, anime_id: int) -> dict[str, int]:
        """출연 인물 → 원천 자막이 그 원어 이름을 처음 부른 회차 — 단독 별칭 초상의 하한(게이트가 싣는다).

        근거는 이름 정책의 자막 축과 **같은 사실**이다(`name_exposure_derive_facts` — 표면이 있는 이름 공개
        사실, 예고 사실은 다음 화). 초상이 이름보다 엄격한 근거를 따로 쓰면 결정적 스캔이 같은 회차 모델
        사실과 겹쳐 적재되지 않는 회차(파생이 같은 표기를 한 번만 싣는다)에서 첫 호출을 놓친다. 모델 사실의
        대사 대조(`spoken_in`) 이전에 파생된 행은 화자 표기만 근거로 든 이름을 담을 수 있는데, 그 정리는 이름
        정책과 같이 자막 재처리(표기만 든 모델 표면 걷기)가 맡는다.
        """
        calls = [
            (fact.surface, fact.episode)
            for fact in name_exposure_derive_facts(anime_id, self.subtitle.facts_after(anime_id, 0))
        ]
        if not calls:
            return {}
        return first_native_calls(self.collect.get_character_cast(anime_id), calls)

    def name_source_prose(self, anime_id: int) -> list[tuple[int, str]]:
        """원천이 부른 이름 판정의 재료 — (회차, 살균 줄거리). 원문이 없는 회차는 뺀다.

        이름 정책의 줄거리 축(`source_prose`)과 같은 원천이다. 물질화는 이 값을 작품별로 한 번 접어
        경계별 원천으로 쓴다(`node.name_source_for` — 노드 실행 경계에서 비운다). 자막 원천 회차는 검사 통과
        줄거리 ∪ 위키 글이다 — 줄거리를 빼면 그 회차에서 번역한 이름이 전부 원천 밖으로 걸려 재번역·가림이
        도는 방향이다.
        """
        return _episode_prose(self.collect, self.plot_source, anime_id, self.ordinals(anime_id))

    def assets(self, anime_id: int) -> list[mat_models.AssetRow]:
        from pipeline.collect.assets import ASSET_COLLECTED, REVEAL_INHERIT_REALNAME

        # 사람이 정한 초상 공개 회차(FDH-355) — 초상 행은 수집이 덮어써서 다른 표에 있다. 이 표면을 모르는
        # 저장소는 사람 값 없음이다.
        reader = getattr(self.collect, "portrait_overrides", None)
        overrides = reader(anime_id) if reader is not None else {}
        rows: list[mat_models.AssetRow] = []
        for asset in self.collect.get_image_assets(anime_id):
            revision = str(asset.provenance.revision or "")
            cast_id = revision if revision.isdigit() else None
            override = overrides.get(cast_id) if cast_id is not None else None
            rows.append(
                mat_models.AssetRow(
                    entity_id=asset.entity_ref,
                    anime_id=anime_id,
                    s3_key=asset.s3_key or "",
                    reveal_episode=asset.first_seen_ordinal,
                    identity_reveal_suspect=(asset.reveal == REVEAL_INHERIT_REALNAME),
                    enabled=asset.state == ASSET_COLLECTED and asset.s3_key is not None,
                    cast_id=cast_id,
                    reveal_override=(
                        override.reveal_from if override is not None and not override.hidden else None
                    ),
                    hidden=override is not None and override.hidden,
                )
            )
        return rows

    def withdrawn_notations(self, anime_id: int) -> frozenset[tuple[str, str]]:
        """어드민이 무른 등재의 **(원어 표면, 한국어 표기)** — 캐시에 굳은 옛 번역을 가려내는 재료.

        철회 행은 주입·교체·마스킹 어느 채널에도 안 오르므로(위 문단) 앞으로 만들어질 문장에는
        그 표기가 안 실린다. 그런데 이미 번역돼 캐시에 든 문장은 그대로 남는다 — 캐시 키가 원문
        문자열뿐이라 등재가 사라진 사실을 알 길이 없다. 이 목록이 그 길이다: 캐시된 번역에 물린
        표기가 있으면 등재 시절의 번역이니 일반 경로로 다시 옮긴다.

        폐용 표기(교정으로 밀려난 옛 표기)는 여기 담지 않는다 — 그쪽은 결정적 교체가 새 표기로
        갈아 끼우는 채널이 살아 있어 재번역이 필요 없다.

        원어를 함께 싣는다 — 판정은 원문이 그 원어를 부른 문장에서만 선다. 표기만 넘기던 동안 한 글자
        표기(「Division → 과」·「City → 시」)가 조사·보통 낱말에 걸려 그 작품의 캐시 문장 대부분이 잡마다
        다시 번역됐다. 원어가 없는 행은 원문 판정을 할 수 없어 싣지 않는다.
        """
        return frozenset(
            (entry.surface_en, entry.display_ko)
            for entry in self.process.glossary_entries(anime_id)
            if entry.is_withdrawn and entry.display_ko and entry.surface_en
        )

    def retired_notations(self, anime_id: int) -> tuple[mat_models.RetiredNotation, ...]:
        """인물 행이 예전에 달았던 기계 표기 규칙 — 번역 캐시에 굳은 옛 표기를 가려내는 재료.

        정당한 원어 표면(`legit_en`)은 둘에서 모은다: 지금 그 옛 표기를 **자기 표기로** 쓰는 글로서리
        행의 원어(「Levi Ackermann → 리바이 아커만」 용어 행·「King Fritz → 초대 프리츠 왕」), 그리고 출연
        목록에서 그 짧은 이름을 품은 더 긴 이름(「Levi Ackerman」 — 본명·통칭·정체 별칭). 원문이 그 표면을
        부른 자리의 옛 표기는 여전히 맞는 번역이라 다시 옮기지 않는다.

        칭호만 덧붙은 이름(「Captain Levi」)은 정당한 표면이 아니다 — 성까지 부른 자리가 아니라서, 그걸
        근거로 두면 원문 「Captain Levi」의 번역 「리바이 아커만 병장」이 옛 표기 판정을 비껴간다.
        """
        entries = [e for e in self.process.glossary_entries(anime_id) if not e.is_withdrawn]
        by_display: dict[str, set[str]] = {}
        for entry in entries:
            if entry.display_ko:
                by_display.setdefault(entry.display_ko, set()).add(entry.surface_en)
        cast_rows = self.character_cast(anime_id)
        cast_names = {
            _PAREN_SPAN.sub(" ", name).strip()
            for member in cast_rows
            for name in (member.name_full, *member.alt_names, *member.alt_spoiler_names)
            if name
        }
        # 원문은 위키 철자로 부른다(「Zeke Jaeger」) — 목록이 증언하는 철자 쌍으로 정당한 표면을 넓힌다.
        equivalents = token_equivalents(members_from_rows(cast_rows))
        rules: list[mat_models.RetiredNotation] = []
        for entry in entries:
            if not entry.retired_display_ko:
                continue
            short = frozenset(glossary.name_tokens(entry.surface_en))
            longer = {
                name
                for name in cast_names
                if short
                and short < (tokens := frozenset(glossary.name_tokens(name)))
                and not all(glossary.is_title_token(token) for token in tokens - short)
            }
            for retired in entry.retired_display_ko:
                legit = (by_display.get(retired, set()) | longer) - {entry.surface_en}
                legit |= {v for name in legit for v in spelling_variants(name, equivalents)}
                rules.append(
                    mat_models.RetiredNotation(
                        retired_ko=retired,
                        surface_en=entry.surface_en,
                        legit_en=tuple(sorted(legit)),
                        current_ko=entry.display_ko,
                    )
                )
        return tuple(rules)

    def glossary(self, anime_id: int, lang: str) -> list[mat_models.GlossaryRow]:
        """언어별 글로서리 행 — **KO 표기는 ko 뷰에만** 싣는다(EN 뷰 본문 오염 차단).

        process `glossary_entry`는 (surface_en, display_ko) 한 행이고 언어 축이 없다. 요청 lang을
        스탬프로만 찍고 `display_ko`를 그대로 실으면, EN 뷰에서도 localize 강제 주입과 gate② 표기
        일관성 교체(`gates.apply_gate2`)가 발동해 **영문 본문이 한국어 표기로 치환**된다(적대 검토
        confirmed). `display_ko`가 None이면 두 소비자 모두 그 행을 건너뛰므로, EN 행은 KO 표기를
        비운다 — 마스킹 백스톱(`masked_name_surfaces`)은 정책·resolve 표시명으로 유지된다.

        **폐용 표기 행**(ko 전용): 수기 교정이 대체한 옛 KO 표기를 `옛 표기 → 등재 표기` 교체 대상으로
        같은 채널에 실어 보낸다(0034·`glossary.apply_manual_correction`). gate②의 표기 일관성 교체는
        "렌더에 나타나면 등재 표기로 바꿀 표면"을 도는 규칙이고 EN 원어는 그 표면의 한 경우일 뿐이다 —
        옛 KO 표기를 태우지 않으면 교정 반영 권위가 번역 모델의 용어 준수로 넘어간다(반영
        권위 = **gate② 결정적 교체**이지 localize 재실행·캐시 무효화가 아니다). EN 뷰엔 싣지 않는다.

        ⚠️ **철회 행은 이 채널에 오르지 않는다**(0121). 철회는 「이 표기를 쓰지 말라」는 어드민
        판정인데, 이 목록이 곧 localize 강제 주입·gate② 결정적 교체·마스킹 표면(`masked_name_surfaces`)의
        입력이라 남겨 두면 셋 다 그 표기를 계속 심는다 — 물렀다고 믿는 표기가 다음 뷰에 그대로 나온다.
        행이 빠지면 그 표면은 등재가 없는 자리로 돌아가 프로즈 번역의 일반 경로로 흐른다(표기 미확보
        행이 두 소비자에게서 건너뛰어지는 것과 같은 의미론). 폐용 표기 행도 같은 근거로 함께 빠진다.
        """
        localized = lang == _GLOSSARY_DISPLAY_LANG
        entries = [e for e in self.process.glossary_entries(anime_id) if not e.is_withdrawn]
        rows = [
            mat_models.GlossaryRow(
                entity_id=entry.entity_id,
                anime_id=anime_id,
                lang=lang,
                surface_en=entry.surface_en,
                display_ko=entry.display_ko if localized else None,
                provenance=entry.provenance.value,
                match_stage=entry.match_stage.value,
                is_person=entry.is_person,
                first_episode=entry.first_episode,
            )
            for entry in entries
        ]
        if not localized:
            return rows
        rows.extend(
            mat_models.GlossaryRow(
                entity_id=entry.entity_id,
                anime_id=anime_id,
                lang=lang,
                surface_en=superseded,  # 교체 대상 표면(등재 원어의 자리 — 위 문단)
                display_ko=entry.display_ko,
                provenance=entry.provenance.value,
                match_stage=entry.match_stage.value,
                is_person=entry.is_person,
                # 이 행의 표면은 옛 KO 표기라 **영어 core에 문자열조차 없다**. 소비처가 「이 표면이
                # 본문에 닿는가」로 행을 좁힐 때 이 사실을 알아야 한다 — 모르면 수기 교정이 뷰에
                # 영영 도달하지 못한다. 표면을 보고 짐작(CJK 여부 등)하지 않고 생산 자리가 표시한다.
                is_superseded=True,
            )
            for entry in entries
            if entry.display_ko
            for superseded in entry.superseded_display_ko
        )
        return rows

    def name_policy(self, anime_id: int) -> list[proc_models.NamePolicyRow]:
        """이름 노출 정책 — 잡 정책 스냅숏이 열려 있으면 그 값(`begin_policy_snapshot`)."""
        snapshot = self._policy_snapshot.get(anime_id)
        if snapshot is not None:
            return list(snapshot)
        return self.process.name_policy_rows(anime_id)

    def summaries(self, anime_id: int) -> list[mat_models.SummaryRow]:
        return [_summary_row(anime_id, summary) for summary in self.process.reading_summaries(anime_id)]

    def write_block_summary(self, summary: proc_models.ReadingSummary) -> None:
        """블록요약 upsert — **block-summary 종류만** 물질화가 쓴다(구동 주체 = 물질화).

        process 소유 테이블이지만 그 슬라이스의 권위적 교체(`replace_reading_summaries`)는 관리 종류
        (season-summary·recap)만 지우므로 두 생산자가 서로의 행을 밟지 않는다. 종류가 다르면 명시
        실패다 — 물질화가 시즌요약·recap을 덮는 경로를 구조적으로 막는다.
        """
        if summary.kind is not proc_models.SummaryKind.BLOCK:
            msg = f"물질화가 쓸 수 있는 요약 종류는 block-summary뿐이다(요청 {summary.kind.value!r})"
            raise ValueError(msg)
        self.process.write_reading_summary(summary)

    def filler_arcs(self, anime_id: int) -> list[mat_models.FillerArc]:
        filler = self.collect.get_filler_list(anime_id)
        if filler is None:
            return []
        arcs: dict[str, list[int]] = {}
        for verdict in filler.verdicts:
            if verdict.filler_arc_id:
                arcs.setdefault(verdict.filler_arc_id, []).append(verdict.ordinal)
        return [
            mat_models.FillerArc(
                arc_id=arc_id, anime_id=anime_id, start=min(ordinals), end=max(ordinals)
            )
            for arc_id, ordinals in sorted(arcs.items())
        ]

    def projection_context(self, key: mat_models.ViewKey) -> ProjectionContext:
        """뷰 축 컨텍스트 — 회차명은 **`anime_meta_episode`(en/ko)가 정본**.

        회차 제목 영속의 정본은 `anime_meta_episode`고, 회차 축(`episode_axis`)의 제목은 수집 축
        스냅샷이다 — 수기 교정(`meta_correct`)은 메타 행에만 반영되므로 축 제목을 렌더하면 교정이
        게시에 영원히 도달하지 못한다. 메타 행이 아직 없는 작품(수집 이전 적재분)만 축
        제목으로 폴백한다 — 제목을 지어내지는 않는다.
        """
        season = 1
        in_season = key.boundary_n
        axis_title = ""
        axis: list[tuple[int, int, int]] = []
        for entry in self.collect.get_axis(key.anime_id):
            if entry.season is not None and entry.in_season_no is not None:
                # 시즌·시즌 내 회차가 **둘 다 확정된** 회차만 축으로 넘긴다 — 미확정 항을 통산
                # 회차로 메우면 항목 좌표가 다른 시즌의 회차를 가리킨다(폴백은 소비측이 한다).
                axis.append((entry.ordinal, entry.season, entry.in_season_no))
            if entry.ordinal == key.boundary_n:
                axis_title = entry.title
                season = entry.season or 1
                in_season = entry.in_season_no or key.boundary_n
        return ProjectionContext(
            anime_title=self._anime_title(key),
            season_id=season,
            episode_id=in_season,
            episode_title=self._episode_title(key, fallback=axis_title),
            episode_axis=tuple(sorted(axis)),
            # 뷰 언어 — 프로젝션이 언어별 원문·번역본을 고르는 축(삽입곡 설명). 레인마다 다른 값이라
            # 레인별로 만들어지는 이 컨텍스트가 나른다.
            lang=key.lang,
        )

    def _anime_title(self, key: mat_models.ViewKey) -> str:
        """뷰에 실을 작품 표시명 — 원천은 수집이 남긴 작품 메타다(등록 입력도 환경변수도 아니다).

        **작품명을 payload에 싣는 블록(인물 관계도)에만 값을 준다.** 나머지 블록에 넘기면 렌더에
        쓰이지도 않는 값이 물질화 입력 해시에 들어가, 작품명이 뒤늦게 확보되는 것만으로 전 블록의
        해시가 흔들린다(payload는 그대로인데 재물질화가 도는 형태).

        **뷰 언어로 고른다**: 이 값은 프로젝션이 payload에 스탬프하는 코드 소유 필드라 번역기를
        거치지 않는다. 그래서 여기서 언어를 안 보면 그 뷰의 언어와 무관하게 한 표기가 두 언어에
        실린다 — 코드 소유 필드에도 언어 축이 있다는 것이 이 자리의 요점이다.

        그 블록에서는 미확보를 실패로 올린다 — 빈 이름으로 게시 뷰를 만들지 않는다.
        """
        if key.block_type == Block.CHARACTER_GRAPH.value:
            return require_anime_display_title(self.collect, key.anime_id, lang=key.lang)
        return ""

    def _episode_title(self, key: mat_models.ViewKey, *, fallback: str) -> str:
        """뷰 언어의 회차명 — `anime_meta_episode` 우선(ko는 KO 표기, 미확보 시 EN)."""
        row = self.collect.get_anime_meta_episode(key.anime_id, key.boundary_n)
        if row is None:
            return fallback
        title = mat_models.EpisodeTitleRow(
            anime_id=key.anime_id,
            episode_ordinal=key.boundary_n,
            title_en=row.episode_title_en,
            title_ko=row.episode_title_ko,
        ).for_lang(key.lang)
        return title or fallback

    def song_links(self, anime_id: int) -> list[mat_models.SongLinkRow]:
        """삽입곡별 승인 링크 상태 — `song_link` 승인 행 × 카탈로그 곡 정보 조인(FR-19).

        승인(`approved`|`manual`) 행만 URL로 싣는다(곡·플랫폼당 ≤ 1 — 부분 유니크가 구조
        강제). `candidate`·`rejected`·`manual_pending`·`removed`는 URL 없음 = fallback 검색 URL이다.

        곡의 등장 경계·아티스트는 **카탈로그**가 정본이다(`song_link` 행은 최소 식별자만 보유 —
        저장 규정). 카탈로그 미배선이면 링크 행이 아는 곡명만으로 행을 세운다 — 등장
        경계를 모르므로 전 경계에 실리는 쪽(1)으로 두고, ②단계 해시 비교가 실제 반경을 거른다.
        """
        from pipeline.process.song_link import LinkPlatform

        if self.song_link_store is None:
            return []
        refs = {}
        if self.song_catalog is not None:
            refs = {ref.song_key: ref for ref in self.song_catalog.songs(anime_id)}
        approved: dict[tuple[str, LinkPlatform], str] = {}
        titles: dict[str, str] = {}
        for link in self.song_link_store.links(anime_id):
            titles.setdefault(link.song_key, link.song_title)
            if link.is_publishable and link.url:
                approved[(link.song_key, link.platform)] = link.url
        return [
            mat_models.SongLinkRow(
                song_key=song_key,
                anime_id=anime_id,
                title=refs[song_key].title if song_key in refs else titles.get(song_key, ""),
                artist=refs[song_key].artist if song_key in refs else None,
                episode=refs[song_key].episode if song_key in refs else 1,
                youtube_url=approved.get((song_key, LinkPlatform.YOUTUBE)),
                spotify_url=approved.get((song_key, LinkPlatform.SPOTIFY)),
                delta_id=refs[song_key].delta_id if song_key in refs else "",
            )
            for song_key in sorted(set(refs) | set(titles))
        ]

    # ── 소유 `materialized_view`(저장 슬롯 위임) ────────────────────
    def write_view(self, view: mat_models.MaterializedView) -> bool | mat_models.StackedWrite | None:
        wrote = self.view_store.write_view(view)
        writes = self._snapshot_writes.get(view.key.anime_id)
        if writes is not None:
            writes.add(view.key)
        return wrote

    def get_view(self, key: mat_models.ViewKey) -> mat_models.MaterializedView | None:
        return self.view_store.get_view(key)

    def stored_input_hash(self, key: mat_models.ViewKey) -> str | None:
        return self.view_store.stored_input_hash(key)

    def cast_gate_outcome(self, anime_id: int) -> CastGateOutcome | None:
        return self.view_store.cast_gate_outcome(anime_id)

    def put_cast_gate_outcome(self, outcome: CastGateOutcome) -> None:
        self.view_store.put_cast_gate_outcome(outcome)

    def replace_cast_gate_entities(self, anime_id: int, rows: Sequence[CastGateEntity]) -> None:
        self.view_store.replace_cast_gate_entities(anime_id, rows)

    def put_card_sources(
        self, key: mat_models.ViewKey, rows: Sequence[Mapping[str, Any]]
    ) -> None:
        """카드 출처 곁표 — 저장 슬롯이 이 표면을 모르면 생략(뷰 판과 따로 사는 읽기 보조)."""
        writer = getattr(self.view_store, "put_card_sources", None)
        if writer is not None:
            writer(key, rows)

    def copy_card_sources(
        self, source: mat_models.ViewKey, target: mat_models.ViewKey
    ) -> None:
        """원어 출처를 번역 뷰로 옮겨 싣는다 — 저장 슬롯이 이 표면을 모르면 생략."""
        copier = getattr(self.view_store, "copy_card_sources", None)
        if copier is not None:
            copier(source, target)

    def rebuild_pending(self, anime_id: int) -> list[mat_models.RebuildPendingRow]:
        """다시 만들어질 뷰 기록 — 저장 슬롯이 이 표면을 모르면 빈 목록."""
        reader = getattr(self.view_store, "rebuild_pending", None)
        return reader(anime_id) if reader is not None else []

    def replace_rebuild_pending(
        self, anime_id: int, rows: Sequence[mat_models.RebuildPendingRow], *, job_id: Any, at: Any
    ) -> None:
        """기록 교체 — 저장 슬롯이 이 표면을 모르면 예외(기록을 못 쓰면 사실만 반영 잡이 실패해야 한다)."""
        self.view_store.replace_rebuild_pending(anime_id, rows, job_id=job_id, at=at)

    def resolve_rebuild_pending(self, key: mat_models.ViewKey) -> None:
        resolver = getattr(self.view_store, "resolve_rebuild_pending", None)
        if resolver is not None:
            resolver(key)

    def resolve_rebuild_pending_translation(self, key: mat_models.ViewKey) -> None:
        resolver = getattr(self.view_store, "resolve_rebuild_pending_translation", None)
        if resolver is not None:
            resolver(key)

    def name_reveal_pending(self, anime_id: int) -> list[mat_models.NameRevealPendingRow]:
        """공개 회차 기록 — 저장 슬롯이 이 표면을 모르면 빈 목록."""
        reader = getattr(self.view_store, "name_reveal_pending", None)
        return reader(anime_id) if reader is not None else []

    def resolve_name_reveal_pending(
        self, key: mat_models.ViewKey, rows: Sequence[mat_models.NameRevealPendingRow]
    ) -> None:
        resolver = getattr(self.view_store, "resolve_name_reveal_pending", None)
        if resolver is not None:
            resolver(key, rows)

    def name_reveal_holds(self, anime_id: int) -> list[mat_models.NameRevealPendingRow]:
        """사람 확인 대기로 붙든 공개 회차 기록 — 저장 슬롯이 이 표면을 모르면 빈 목록."""
        reader = getattr(self.view_store, "name_reveal_holds", None)
        return reader(anime_id) if reader is not None else []

    def prune_stale_name_reveal_holds(self, anime_id: int) -> None:
        """붙든 대표 판이 더 이상 대표가 아닌 붙듦 행을 지운다 — 저장 슬롯이 모르면 아무 일도 없다."""
        pruner = getattr(self.view_store, "prune_stale_name_reveal_holds", None)
        if pruner is not None:
            pruner(anime_id)

    def begin_policy_snapshot(self, anime_id: int) -> None:
        """잡 정책 스냅숏을 연다 — 물질화 계획 때(처리 단계가 정책을 쓴 뒤) 한 번 읽는다."""
        self._policy_snapshot[anime_id] = list(self.process.name_policy_rows(anime_id))
        self._snapshot_writes[anime_id] = set()

    def end_policy_snapshot(self, anime_id: int) -> int:
        """잡 끝 대조 — 스냅숏을 닫고, 그 사이 공개 회차가 바뀐 이름이 있으면 이번 잡이 쓴 뷰 가운데 가림
        상태가 바뀌는 구간의 뷰를 공개 회차 기록에 적는다(기준값 = 스냅숏 값, 원어·번역). 적은 행 수를
        돌려준다.

        이번 잡의 판은 스냅숏 정책으로 만들었으니, 잡 도중 어드민 저장이 공개 회차를 옮겼으면 그 판은 지금
        정책과 어긋난다. 저장이 남긴 기록은 저장 시점의 활성 판만 덮어서, 이 잡이 새로 만든 경계 뷰와 다시 쓴
        판의 기준값은 여기서만 바로잡힌다 — 다음 잡이 그 기록으로 지문을 비교해 다시 만들고 승계를 판정한다.
        """
        snapshot = self._policy_snapshot.pop(anime_id, None)
        written = self._snapshot_writes.pop(anime_id, set())
        if snapshot is None or not written:
            return 0
        live_rows = list(self.process.name_policy_rows(anime_id))
        live = {row.name_key: row.reveal_start for row in live_rows}
        moved = [row for row in snapshot if row.name_key in live and live[row.name_key] != row.reveal_start]
        if not moved:
            return 0
        glossary = self.glossary(anime_id, mat_models.LANG_KO)
        rows: list[mat_models.NameRevealPendingRow] = []
        for row in moved:
            after = live[row.name_key]
            spellings = reveal_name_spellings(live_rows, glossary, {row.name_key})
            for key in sorted(written, key=_view_marker):
                masked_before = row.reveal_start is None or row.reveal_start > key.boundary_n
                masked_after = after is None or after > key.boundary_n
                view = self.get_view(key) if masked_before != masked_after else None
                if view is None:
                    continue
                rows.append(
                    mat_models.NameRevealPendingRow(
                        key=key,
                        name_key=row.name_key,
                        direction=mat_models.REVEAL_MASK if masked_after else mat_models.REVEAL_UNMASK,
                        baseline_reveal_start=row.reveal_start,
                        surface_hit=reveal_surface_hit(view, spellings, masked=masked_after),
                    )
                )
        if rows:
            self.view_store.record_name_reveal_drift(rows)
        return len(rows)

    def request_view_regen(self, request: mat_models.RegenRequest) -> bool:
        return self.view_store.request_regen(request)

    def regen_instruction(self, key: mat_models.ViewKey) -> str | None:
        return self.view_store.regen_instruction(key)

    def view_markers(self) -> list[tuple[int, int, str, str]]:
        return self.view_store.markers()

    def view_pass1_digests(self, anime_id: int) -> dict[tuple[int, int, str, str], str]:
        """판별 ② 1패스의 비교 기준 — 뷰 키 → 저장 지문(빈 값 행은 담기지 않는다).

        빈 값을 빼는 것이 계약이다: 옛 정의로 기록된 판은 비교 기준이 없고, 없는 것을 「같다」로
        읽으면 그 뷰가 core 조립 없이 스킵된다(무증상 스테일).
        """
        return self.view_store.pass1_digests(anime_id)

    def stale_compaction_views(self, anime_id: int) -> list[mat_models.ViewKey]:
        """실은 카드 본문이 **현재 카드 행과 어긋난** 뷰 — 트리거가 없는 변경의 유일한 관측.

        파이프라인이 만든 카드 변경은 생산 단계가 트리거로 알리므로 후보 산술이 그 뷰를 잡는다.
        여기서 잡는 것은 **알릴 자리가 없는 변경**이다 — 행이 파이프라인 밖에서 바뀌거나 사라진 경우.
        판에 남긴 지문과 지금 행을 맞대는 것이 그 상태를 보는 유일한 방법이다.

        지문이 빈 판(카드 미탑재)은 애초에 대조 대상이 아니다 — 그 판은 행의 부재가 정상이고, 넣으면
        압축 임계 미만 뷰가 매 잡 재생성된다.
        """
        # 재사용 키 산식은 물질화 소유다 — 여기서 문자열을 다시 짓지 않는다(두 벌이면 한쪽만 맞는다).
        from pipeline.materialize.node import block_view_key

        digests = self.view_store.compaction_digests(anime_id)
        if not digests:
            return []
        bodies = {
            summary.summary_key: proc_summary.compaction_body_digest(summary.text)
            for summary in self.process.reading_summaries(anime_id)
            if summary.kind is proc_models.SummaryKind.BLOCK
        }
        stale: list[mat_models.ViewKey] = []
        for (aid, boundary_n, lang, block), digest in sorted(digests.items()):
            summary_key = proc_summary.block_summary_key(aid, block, block_view_key(boundary_n))
            if bodies.get(summary_key) != digest:
                stale.append(
                    mat_models.ViewKey(
                        anime_id=aid, boundary_n=boundary_n, lang=lang, block_type=block
                    )
                )
        return stale


# 「같은 산출」 판정 축과 제자리 갱신 축 — PG 어댑터(`materialize.store_pg`의 `_OUTPUT_COLUMNS`·
# `_REFRESH_COLUMNS`)와 같은 구성이다(갈리면 매체마다 판이 쌓이는 조건이 달라진다).
_VIEW_OUTPUT_FIELDS: tuple[str, ...] = (
    "payload",
    "signal_forward_bleed",
    "signal_harness",
    "signal_enriched_auto",
    "signal_name_auto",
    "signal_masking_fallback",
    "signal_isolation",
    "gate1_passed",
    "gate2_passed",
    "isolation_marker",
    "mask_token_count",
    "card_targets",
)
_VIEW_RECIPE_FIELDS: tuple[str, ...] = (
    "input_hash",
    "prose_input_hash",
    "prefix_grounded_entities",
    "prefix_grounded_surfaces",
    "prose_hash_epoch",
    "compaction_body_digest",
    "prefix_pass1_digest",
    "harness_repair_rounds",
    "harness_stop_reason",
    "source_snapshot",
    "build_recipe",
    "judge_input_digest",
    "repair_memo",
    "masked_surfaces",
    "generated_trace_id",
)


def _released_same_quarantine(
    stored: mat_models.MaterializedView, incoming: mat_models.MaterializedView
) -> bool:
    """해제한 판에 같은 입력으로 검역 신호가 다시 켜진 산출 — 같은 검역이다(PG `_output_row`와 동형)."""
    return (
        stored.released_by is not None
        and not stored.signal_forward_bleed
        and incoming.signal_forward_bleed
        and stored.input_hash == incoming.input_hash
    )


def _same_view_output(
    stored: mat_models.MaterializedView, incoming: mat_models.MaterializedView
) -> bool:
    released = _released_same_quarantine(stored, incoming)
    return all(
        getattr(stored, name) == getattr(incoming, name)
        for name in _VIEW_OUTPUT_FIELDS
        if not (released and name == "signal_forward_bleed")
    )


def _same_output_target(
    active: mat_models.MaterializedView | None,
    incoming: mat_models.MaterializedView,
    history: Sequence[mat_models.MaterializedView],
    *,
    explicit: bool = False,
    skip_same_active: bool = False,
) -> mat_models.MaterializedView | None:
    """새 판을 쌓지 않고 남길 활성 판 — 같은 산출이면 그 판, 아니면 None(PG 어댑터 ①·②와 동형).

    ① 활성 판과 산출·사람 교정 표시가 같다. ② 활성 판이 교정본이고, 이번 기계 산출이 그 교정의 바탕
    판(교정 직전 마지막 비교정 판)과 같다 — 원천이 그대로인 재조립이 사람 문장을 덮지 않는다. 명령이
    직접 지목한 뷰(`explicit`)는 ②를 타지 않는다. `skip_same_active`(PG `force_new`)는 ①만 건너뛴다.
    """
    if active is None:
        return None
    if (
        not skip_same_active
        and not (explicit and active.status == "hidden")
        and active.admin_edited == incoming.admin_edited
        and _same_view_output(active, incoming)
    ):
        return active
    if incoming.admin_edited or not active.admin_edited or explicit:
        return None
    if (
        active.released_by is not None
        and not active.signal_forward_bleed
        and incoming.signal_forward_bleed
        and active.input_hash != incoming.input_hash
    ):
        return None  # 해제된 교정본에 다른 입력의 검역 — 새 검역이다(PG ② 가드와 동형)
    base = next((v for v in reversed(history[:-1]) if not v.admin_edited), None)
    if base is not None and _same_view_output(base, incoming):
        return active
    return None


def _with_stack_refresh(
    edit: mat_models.MaterializedView, incoming: mat_models.MaterializedView
) -> mat_models.MaterializedView:
    """교정본에 재조립 판별이 읽는 제조 축만 얹는다(PG `_stack_refresh_assignments`와 동형).

    격리 산출(번역 실패 등)이면 그대로 둔다 — 맞추면 실패한 재조립이 다음 잡에 다시 시도되지 않는다.
    가림 표면은 ②와 같은 규칙으로 교정본에 토큰이 남아 있을 때만 갱신한다.
    """
    if incoming.is_isolated:
        return edit
    fields = {name: getattr(incoming, name) for name in mat_models.STACK_REFRESH_FIELDS}
    if not edit.mask_token_count:
        fields.pop("masked_surfaces")
    return replace(edit, **fields)


def _with_refreshed_recipe(
    kept: mat_models.MaterializedView, incoming: mat_models.MaterializedView
) -> mat_models.MaterializedView:
    """남기는 판에 이번 산출의 제조 축만 얹는다 — 다음 잡 판별이 같은 불일치를 다시 보지 않게.

    교정본(②)의 가림 표면은 교정본에 토큰이 남아 있을 때만 갱신한다(PG `_refresh_assignments`와 동형).
    """
    fields = {name: getattr(incoming, name) for name in _VIEW_RECIPE_FIELDS}
    if kept.admin_edited and not kept.mask_token_count:
        fields.pop("masked_surfaces")
    if incoming.generated_trace_id is None:
        fields.pop("generated_trace_id")  # 런 채널 밖 쓰기가 기존 스탬프를 지우지 않게(PG COALESCE)
    return replace(kept, **fields)


def _view_marker(key: mat_models.ViewKey) -> tuple[int, int, str, str]:
    return (key.anime_id, key.boundary_n, key.lang, key.block_type)


def _summary_row(anime_id: int, summary: proc_models.ReadingSummary) -> mat_models.SummaryRow:
    """process `reading_summary` 행 → 물질화 읽기 표면(전량 읽기·단건 조회 단일 산식)."""
    return mat_models.SummaryRow(
        summary_key=summary.summary_key,
        anime_id=anime_id,
        kind=summary.kind.value,
        unit_id=summary.unit_id,
        boundary_n=summary.boundary_n,
        text=summary.text,
        version=summary.version,
        source_delta_ids=tuple(summary.source_delta_ids),
    )


# ── 하네스 판정 영속 브리지 ──────────────────────────────────
# 뷰층·추출층 지휘자가 이미 들고 있는 판정 결과를 `quality_review` 레코드로 환산해
# 기존 어댑터(`harness.quality_review`)에 넘긴다. **새 저장소를 만들지 않는다** — 종전 미배선의
# 원인은 저장소 부재가 아니라 두 지휘자의 로컬 판정형과 레코드형 사이의 환산부 부재였다.
@dataclass(frozen=True)
class ViewQualityReviewSink:
    """`materialize.ports.QualityReviewSink` 구현 — 뷰층 루프 종료 판정을 `quality_review`에 영속.

    - `target_key`(논리 키) = 뷰 4튜플 문자열. no_progress 비교 축은 루프 안의 finding 키라 이 값은
      **대상 식별**만 진다(혼동 금지).
    - `target_content_id`(멱등 축) = **뷰 키 + 프로즈 영향 해시**. 프로즈 해시만 쓰면
      `content_key = hash(target_content_id, rubric)`에 뷰 4튜플이 없어, **같은 (작품·N·언어)에서
      delta 0건인 비-프로즈 블록들**(전투기록·추리보드·능력표 등)이 프로즈 해시까지 동일해져 한 행을
      공유하며 서로를 덮는다(살아남은 행의 target_key가 남의 블록을 가리킨다). 데이터-only
      재물질화(링크 승인·회차명 교정)는 프로즈 해시가 그대로라 재채점이 걸리지 않는 성질은 유지된다.
    - `decision`은 정지 사유에서 파생한다 — 뷰층 정지 어휘 5종(pass·k_reached·no_progress·
      judge_unavailable·unrepairable) 중 pass 외 전부 불합격이다(unrepairable은 수리본이 채택돼도
      잔여 지적이 사람 몫으로 남았다는 뜻이라 fail이 맞다).
    - `findings`는 **마지막 라운드 판정**의 지적이다. 무엇이 지적됐는지가 DB에 남는 지점이 여기다.
    """

    recorder: Any  # harness.quality_review.QualityReviewRecorder
    rubric_hash: str  # 뷰층 루브릭 버전(prompts.version("view", "whole_view"))
    clock: Callable[[], datetime] | None = None

    def record_view_review(self, key, result, *, content_id: str) -> None:
        from harness.quality_review import build_record

        judgment = result.final_judgment
        self.recorder.record(
            build_record(
                anime_id=key.anime_id,
                layer="view",
                block=key.block_type,
                target_kind="view",
                target_key=view_target_key(key),
                target_content_id=view_content_id(key, content_id),
                episode_ordinal=key.boundary_n,
                decision="pass" if result.stop_reason == "pass" else "fail",
                confidence=0.0 if judgment is None else judgment.confidence,
                stop_reason=result.stop_reason,
                rubric_hash=self.rubric_hash,
                rounds=result.rounds,
                findings=() if judgment is None else _view_findings(judgment.findings),
                created_at=None if self.clock is None else self.clock(),
                # 무판정 정지의 시도별 실패 종류(추출층과 같은 자리) — 없으면 그 정지의 사유 문구가
                # 배선 결함을 가리켜 운영자를 엉뚱한 곳으로 보낸다.
                judge_failures=tuple(getattr(result, "judge_failures", ())),
            )
        )


# 키 조립 정본은 레코드 소유자(`harness.quality_review`)로 승격됐다 — 기록(여기 sink)과 조회
# (계약 표면)가 같은 함수를 물어야 형태가 다시 갈릴 수 없다. 상단 임포트로 재수출된다.


def _view_findings(findings) -> list:
    """뷰층 finding → `Finding`(근거 줄 번호는 숫자일 때만 싣는다 — 위조 금지).

    `section`을 함께 옮긴다 — 지적이 걸린 **자리**가 그 값이고 `target`은 사람이 읽는 근거일
    뿐이다. 여기서 떨어뜨리면 판정 레코드가 자리를 잃어, 심판이 제대로 고른 판정과 아예 안 고른
    판정이 기록에서 구분되지 않는다.
    """
    from harness.verdict import Finding

    out = []
    for f in findings:
        evidence = f.evidence.strip() if isinstance(f.evidence, str) else ""
        out.append(
            Finding(
                criterion=f.criterion,
                section=getattr(f, "section", ""),
                target=f.target,
                reason=f.reason,
                evidence_line=int(evidence) if evidence.isdigit() else None,
                repair_note=f.repair_hint,
            )
        )
    return out


def _delta_findings(findings) -> list:
    """추출층 finding → `Finding`(어휘 변환만 — 값 가공 없음).

    `section`은 비운다: 뷰층에서 그 값은 지적이 걸린 뷰 섹션인데, 추출층 채점은 카드 단위라 자리가
    곧 `target`(카드의 delta 키)이다. 없는 자리를 지어내면 기록만 보고는 심판이 자리를 고른 것과
    코드가 채운 것이 구분되지 않는다.
    """
    from harness.verdict import Finding

    return [
        Finding(
            criterion=f.criterion,
            section="",
            target=f.target,
            reason=f.reason,
            evidence_line=f.evidence_line,
            repair_note=f.repair_note,
        )
        for f in findings
    ]


@dataclass(frozen=True)
class ExtractQualityReviewRecorder:
    """`extract.repair.QualityReviewRecorder` 구현 — 추출층 판정을 `quality_review`에 영속.

    로컬 레코드는 (작품·회차·블록·층·판정·정지 사유·신뢰도·라운드)까지만 싣는다. 나머지
    계약 필드를 **실물에서** 채운다:
      - `target_key`(논리 키) = delta 체인 키 `<작품>:<회차>:<블록>`. 재추출을 관통하는 대상 식별이다.
      - `target_content_id`(멱등 축) = 방금 append된 **활성 버전의 본문 정규화 해시**(`body_hash`
        — 버전 행 저장 시점 민팅분). 추출 노드는 `append_version` **뒤에** 판정을 기록하므로 이
        시점의 활성 버전이 곧 심판이 본 산출이다. 자체 산식을 따로 두지 않는다 — 본문 식별의 정본이
        두 벌이면 「같은 본문」의 판정이 축마다 갈린다(재채점 스킵과 파생 키가 서로 다른 본문을
        말하게 된다).
      - `target_kind` = `card` — delta층 채점 모드가 `per_card`(카드 배치)이고, 배치 1건이 곧 이
        (회차×블록) 추출 1회다. 후보(`candidate`)는 enrich 축이라 여기 해당하지 않는다.

      - `findings` = 마지막 채점의 지적 목록(어휘 변환만 — 아래 `_delta_findings`). 뷰층과 같은
        자리를 채운다. 비어 있던 동안 추출층 불합격은 DB에 "지적 집합이 줄지 않았다"만 남아,
        무엇이 지적됐는지 되물으려면 실행을 다시 해야 했다(실측 no_progress 2건이 그 상태였다).
    """

    recorder: Any  # harness.quality_review.QualityReviewRecorder
    delta_store: DeltaStore
    rubric_hash: str  # delta층 루브릭 버전(prompts.version("delta", "per_card"))

    def record(self, review) -> None:
        from harness.quality_review import build_record

        block = Block(review.block)
        version = self.delta_store.active_version(review.anime_id, review.episode_ordinal, block)
        if version is None:
            # 판정은 있는데 산출이 없다 = 격리 경로. 억지 키를 합성하지 않고 기록을 건너뛴다
            # (잘못된 멱등 축은 재채점이 영영 안 걸리거나 항상 걸리게 만든다).
            return
        decision = review.decision
        stop_reason = review.stop_reason
        self.recorder.record(
            build_record(
                anime_id=review.anime_id,
                layer=review.layer,
                block=review.block,
                target_kind="card",
                target_key=f"{review.anime_id}:{review.episode_ordinal}:{review.block}",
                target_content_id=version.body_hash,
                episode_ordinal=review.episode_ordinal,
                decision=getattr(decision, "value", decision),
                confidence=review.confidence,
                stop_reason=getattr(stop_reason, "value", stop_reason),
                rubric_hash=self.rubric_hash,
                rounds=review.rounds,
                findings=_delta_findings(getattr(review, "findings", ())),
                # 무판정 정지의 시도별 실패 종류. 이 값이 없으면 그 정지의 사유 문구가 「지적 목록이
                # 기록 경로에 전달되지 않았다」로 지어져, 인프라 장애를 배선 결함으로 가리킨다.
                judge_failures=tuple(getattr(review, "judge_failures", ())),
            )
        )


# ── 자막 줄거리 노드 재료(subtitle.synopsis) ──────────────────────────
class _PolicyUnion(Protocol):
    """이름 공개 회차·미래 어휘 판정 — 조립의 실시간 중앙 union(`assembly.LiveNamePolicyUnion`)."""

    def reveal_episode(self, anime_id: int, entity_id: str) -> int | None: ...

    def is_forward_vocab(self, term: str) -> bool: ...


@dataclass(frozen=True)
class SynopsisNameSources:
    """자막 줄거리 `SynopsisNamePort` — 출연 목록·레지스트리 이름(N화 기준 판정 재료)·정책 표면·작품 제목.

    레지스트리 이름의 공개 회차는 이름 행 회차와 이름 정책(중앙 union — 수기 교정·미확정 포함) 가운데 늦은
    쪽이다. 정책이 미확정이면 미확정이다 — 줄거리에 써도 되는 이름은 늦게 여는 쪽으로만 틀려야 한다. 본명
    표기나 가면에 연결된 이름은 가면 연결로 표시해 N화 기준 허용에서 뺀다.
    """

    collect: InMemoryCollectStore | PostgresCollectStore
    registry: RegistryStore
    process: ProcessTables | PostgresProcessTables
    safety: _PolicyUnion

    def character_cast(self, anime_id: int) -> list[CollectCharacterCast]:
        return list(self.collect.get_character_cast(anime_id))

    def registered_names(self, anime_id: int) -> list[Any]:
        from pipeline.extract.vocab import EntityKind
        from pipeline.subtitle.synopsis.names import RegisteredName

        kinds = {record.entity_id: record.kind for record in self.registry.all_entities(anime_id)}
        policy: dict[str, int | None] = {}
        out: list[RegisteredName] = []
        for name in self.registry.all_names(anime_id):
            if name.entity_id not in policy:
                policy[name.entity_id] = self.safety.reveal_episode(anime_id, name.entity_id)
            gate = policy[name.entity_id]
            out.append(
                RegisteredName(
                    display=name.display_name,
                    reveal_episode=None if gate is None else max(gate, name.reveal_episode),
                    person=kinds.get(name.entity_id) == EntityKind.CHARACTER,
                    masked=name.is_real_name or name.mask_of is not None,
                )
            )
        return out

    def policy_surfaces(self, anime_id: int) -> list[tuple[str, int | None]]:
        """가리는 이름 정책 행의 표면과 공개 회차(None = 미확정) — 줄거리 묘사 충돌 검사 재료."""
        return [
            (surface, row.reveal_start)
            for row in self.process.name_policy_rows(anime_id)
            if row.masks_surfaces
            for surface in row.all_surfaces()
        ]

    def is_forward_vocab(self, term: str) -> bool:
        return self.safety.is_forward_vocab(term)

    def work_title(self, anime_id: int) -> str:
        """프롬프트의 작품 제목 — 영어 → 로마자 → 원어 순(없으면 빈 문자열)."""
        meta = self.collect.get_anime_meta(anime_id)
        if meta is None:
            return ""
        for title in (meta.title_english, meta.title_romaji, meta.title_native):
            if title and title.strip():
                return title.strip()
        return ""
