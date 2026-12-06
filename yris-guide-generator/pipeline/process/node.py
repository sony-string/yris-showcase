"""process(④ 가공) 노드 — 러너↔노드 계약 구현(`orchestration.nodes.Node`).

④ 가공은 **격리-진행형** — 임베딩·글로서리·요약·이름정책의 개별 실패는 격리(마커 + 어드민
큐)하고 나머지는 진행하되, 격리율이 전환 임계(공통 기반 `JobConfigSnapshot.transition_ratio_for`)를
넘으면 러너가 차단 전환한다. **종료 조건 4종**: 임베딩 커버리지 100% · KO 이름 커버리지 ≥ 임계
(값 🔴 config 주입) · 요약 유닛 최신 · 이름 노출 정책 자동 활성 완료.

노드는 러너에게 **서브스테이지 단위**(meta → roster_resolution → glossary → name_policy → summary
→ embed)를 낸다. 세부
content-addressed 멱등(임베딩 청크·글로서리 엔티티·요약 유닛 키)은 각 서브스테이지 run 내부에서
저장소의 멱등 쓰기·`existing_embedding_keys` 스킵으로 보장한다(내용 주소 식별자 규율). 순서 제어·종료 조건은
결정적 코드
(엣지에 LLM 판단 금지). 실 LLM·실 임베딩은 경계 뒤(테스트 픽스처).

⚠️ 블록요약 compaction의 **뷰별 열거**(작품×N×언어×블록 4튜플)는 물질화 소관이라 노드 자동
run에서 전수 구동하지 않는다 — process는 `summary.compact_block`을 **동일 관련도 호출로 재현 가능하게**
제공하고(divergence 0), materialize가 뷰 목록으로 구동한다. season-summary·recap은 delta에서
결정적으로 파생되므로 노드가 산출한다.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from dataclasses import replace as dc_replace
from typing import TYPE_CHECKING, Any

from gates.name_exposure import NameExposurePolicyTable
from llm import prompts_process
from observability.trace import MarkerKind
from orchestration.hashing import input_hash, unit_key
from orchestration.job import JobType
from orchestration.nodes import RunResult, TerminationCharacter, Unit, Verdict
from registry.name_class import NON_PERSON_CLASSES

from pipeline.cast import (
    PERSON_AS_ALIAS_TERM,
    CastGate,
    CastIndex,
    build_cast_gate,
    is_confident_person_id,
    members_from_rows,
    person_disposition,
    token_equivalents,
)
from pipeline.process import embedding as embedding_mod
from pipeline.process import glossary as glossary_mod
from pipeline.process import summary as summary_mod
from pipeline.process.embedding import build_embeddings
from pipeline.process.entrypoint import entrypoint_candidates
from pipeline.process.models import (
    PROVENANCE_COLLECTED,
    MatchStage,
    NameRevealChange,
    SummaryIsolation,
    SummaryKind,
    UnitKind,
    season_unit_id,
)
from pipeline.process.name_policy import (
    BASIS_MANUAL,
    RosterName,
    build_policy,
    effective_policy_rows,
    merge_with_stored,
    normalize_name_key,
    pinned_surface_changes,
    promotable_aliases,
    promotable_surfaces,
    prose_all_caps_first_seen,
    prose_first_seen,
    prose_single_name_first_seen,
    retired_registry_keys,
    sentinel_rows,
    single_word_latin_names,
    superseded_roster_keys,
)
from pipeline.process.ports import RosterResolution
from pipeline.process.romanize import matches_phonetically
from pipeline.process.topic_audit import audit_topic_keys

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping, Sequence

    from orchestration.config import JobConfigSnapshot
    from orchestration.job import JobSpec
    from orchestration.nodes import NodeContext

    from pipeline.process.config import ProcessConfig
    from pipeline.process.glossary import GlossaryLlm
    from pipeline.process.models import (
        DeltaRecord,
        EntityName,
        GlossaryEntry,
        NamePolicyRow,
        ReadingSummary,
    )
    from pipeline.process.ports import (
        AnimeTitles,
        CharacterName,
        EmbeddingClient,
        MetaCorrection,
        ProcessRepository,
        Relevance,
        RosterEntry,
        RosterSource,
    )
    from pipeline.process.summary import SummaryLlm

NODE_ID = "process"
EMBED_MODEL_ROLE = "embedding"
# 요약 서브스테이지가 소유·산출하는 요약 종류(권위적 교체 범위). block-summary는 materialize 뷰별
# 구동이라 제외(노드 자동 run 밖).
_MANAGED_SUMMARY_KINDS = frozenset({SummaryKind.SEASON.value, SummaryKind.RECAP.value})

# 글로서리 완결도 마커의 축 구분자(로스터 축 · 비인물 KO 소스 축). `input_hash` 산출값에
# 나타나지 않는 문자여야 쪼개기가 모호해지지 않는다.
_MARKER_SEPARATOR = ":"


def _split_glossary_marker(
    stored: str | None,
) -> tuple[str | None, str | None, str | None, str | None, str | None]:
    """저장된 마커를 (로스터 축, 사전 축, 용어 후보 축, 출연 축, 규칙·레지스트리 축)으로 되쪼갠다 —
    결손 축은 None(미지).

    레거시를 "미지"로 보는 이유: 값이 없다고 재실행을 걸면 로스터 공집합 작품에서 확보된 표기가
    음차로 강등된다(파괴 방향). 미지는 통과시키고, 그 축은 다음 산출이 새 형태 마커를 쓰는 순간부터
    감지된다. 축이 늘어도(단일 → 2축 → … → 5축) 옛 마커의 의미론은 그대로 유지된다.
    """
    if stored is None:
        return (None, None, None, None, None)
    parts = stored.split(_MARKER_SEPARATOR)
    padded = (*parts, None, None, None, None)
    return (padded[0], padded[1], padded[2], padded[3], padded[4])


def _policy_identity(
    row: NamePolicyRow,
) -> tuple[str, int | None, tuple[str, ...], tuple[str, ...], bool, str | None, str | None, str | None]:
    """이름 정책 행의 **완결도 비교 단위** — 키 + 렌더/게이트/스캔에 실제로 쓰이는 값.

    `reveal_start`(노출 허용 시작 회차)와 `all_surfaces`(누출 검사 다표면)가 중앙 union의 판정
    입력이다. `readings`(원어 병기)도 축에 든다 — 자막 derive의 결정적 이름 스캔 우주가 저장
    행에서 읽는 값이라, 병기만 새로 붙은 로스터 재fetch가 완결로 스킵되면 스캔 우주가 영영
    넓어지지 않는다. `source`는 어디에서도 읽지 않으므로 완결도에 넣지 않는다 — 넣으면 출처만
    바뀐 동일 정책에도 재진입한다.

    ⚠️ `auto_activated`는 **진단 축이 아니다**(문면 정정): `materialize/signals._name_auto`가 읽어
    `signal_name_auto`를 뷰 행에 스탬프한다(검수 라우팅). 축 밖에 두는 근거는 현 배선에 같은
    키에서 이 값을 뒤집는 경로가 없다는 것이다(`build_policy` ④ 수동 등록이 유일한데 `manual=`은
    미배선 — `_policy_rows` 참조). **축 확장은 docs 결정**이라 문면만 바로잡는다.
    """
    return (
        row.name_key,
        row.reveal_start,
        row.all_surfaces(),
        tuple(sorted(row.readings)),
        # 가림 여부 — 집단·서술 지칭 분류는 이 값만 바꾼다(회차·표면 그대로). 축에 없으면 그 변경이
        # 완결로 판정돼 영영 저장되지 않는다.
        row.masks_surfaces,
        # 근거 — 옛 행(근거 열 없음)에 근거를 한 번 적어 두는 재진입(렌더 무관 — 재물질화 알림 축 밖).
        row.reveal_basis,
        # 묶음 키·줄 역할 — 옛 행에 두 값을 한 번 채우는 재진입(렌더 무관 — 재물질화 알림·입력 지문 밖).
        row.group_key,
        row.name_role,
    )


def _pin_released(row: NamePolicyRow, previous: NamePolicyRow, ctx: NodeContext) -> NameRevealChange:
    """정책 단계가 사람이 고정한 값을 버린 일(늘어난 표면에 고정 회차가 이번 계산보다 이름) — 기록 1행."""
    before = {normalize_name_key(s) for s in previous.all_surfaces() if s}
    return NameRevealChange(
        anime_id=row.anime_id,
        name_key=row.name_key,
        group_key=row.group_key or row.name_key,
        change_kind="pin_released",
        before_reveal_start=previous.reveal_start,
        after_reveal_start=row.reveal_start,
        before_basis=previous.reveal_basis,
        after_basis=row.reveal_basis,
        added_surfaces=tuple(s for s in row.all_surfaces() if s and normalize_name_key(s) not in before),
        actor_name="pipeline",
        job_id=str(ctx.job.job_id),
    )


def _native_by_latin_key(names: Sequence[CharacterName]) -> dict[str, str]:
    """수집된 캐릭터 이름을 **정규화 라틴 키 → 원어 표기** 맵으로 접는다(로스터 병기와 잇는 축).

    라틴 표기가 로스터 병기와 만나는 자리이고, 원어 표기는 자막이 내는 표면과 만나는 자리다. 두
    표기가 한 인물의 것이라는 사실이 이 맵의 전부다 — 한쪽만 있는 항목은 이을 것이 없어 버린다.

    **같은 라틴 키에 서로 다른 원어 표기가 오면 그 키를 통째로 버린다**: 동명이인의 원어 표기를
    한쪽으로 골라 주면 그 순간 다른 인물의 자막 언급이 이 인물의 노출 근거가 된다(미래 이름 노출).
    어느 쪽이 옳은지 결정적으로 알 수 없으므로 승자를 발명하지 않는다 — 못 이으면 종전대로
    sentinel이고, 그 방향은 과차단(안전)이다.
    """
    natives: dict[str, str] = {}
    ambiguous: set[str] = set()
    for name in names:
        if not name.name_full or not name.name_native:
            continue
        for key in _latin_keys(name.name_full):
            known = natives.get(key)
            if known is not None and normalize_name_key(known) != normalize_name_key(
                name.name_native
            ):
                ambiguous.add(key)
            natives.setdefault(key, name.name_native)
    for key in ambiguous:
        del natives[key]
    return natives


def _latin_keys(name_full: str) -> tuple[str, ...]:
    """라틴 표기 → 대조 키들. **어순 이형을 함께 낸다**.

    소스가 이름을 성·이름 순서로 뒤집어 주는 일이 흔하다(실측: `Zoro Roronoa`·`Luffy Monkey`·
    `Chopper Tony Tony`). 로스터 병기는 작중 표기 순서(`Roronoa Zoro`)라 정규화해도 영영 안 만난다.
    두 표기를 못 이으면 그 인물의 가나 자막 언급이 노출 근거가 되지 못하고, 공개된 이름이 전
    회차 마스킹으로 남는다(실측: 로스터 309행 중 308행이 미확정이었고 조로가 그 안에 있었다).

    토큰이 둘일 때만 뒤집는다 — 셋 이상은 어느 조각이 성인지 결정적으로 알 수 없고, 임의 조합을
    키로 늘리면 동명이인 충돌만 키운다(`Chopper Tony Tony`처럼 3토큰인 경우는 원 순서로만 잇는다).
    """
    key = normalize_name_key(name_full)
    if not key:
        return ()
    tokens = name_full.split()
    if len(tokens) != 2:
        return (key,)
    swapped = normalize_name_key(f"{tokens[1]} {tokens[0]}")
    return (key,) if swapped == key else (key, swapped)


def _latin_by_native_key(names: Sequence[CharacterName]) -> dict[str, tuple[str, ...]]:
    """수집된 캐릭터 이름을 **정규화 원어 키 → 라틴 표기들** 맵으로 접는다(위 맵의 역방향).

    있는 방향만으로는 라틴 표기가 로스터 행에 닿지 못한다. 문서가 로마자 병기를 실어 준 엔트리는
    스스로 라틴 표기를 갖지만, 가나 병기만 실은 엔트리는 라틴 표기를 얻을 길이 없어 **표시명 하나로
    남는다**(실측: 노출 미확정 로스터 307행 중 286행). 그 행은 두 가지를 동시에 잃는다 — 라틴
    표면이 없으니 추출 언어 원문에서 그 이름을 찾아볼 수 없고(근거 조회 불능), 레지스트리 표면과
    대조할 것도 없어 이미 등장한 인물의 노출 회차를 못 물어온다(전 회차 마스킹 유지).

    **같은 원어 키에 서로 다른 라틴 표기가 오면 그 키를 통째로 버린다** — 정방향 맵과 같은 규약이다.
    동명이인의 라틴 표기를 한쪽으로 골라 주면 다른 인물의 등장이 이 인물의 노출 근거가 된다.
    """
    latins: dict[str, tuple[str, ...]] = {}
    ambiguous: set[str] = set()
    for name in names:
        if not name.name_full or not name.name_native:
            continue
        key = normalize_name_key(name.name_native)
        if not key:
            continue
        known = latins.get(key)
        if known is not None and normalize_name_key(known[0]) != normalize_name_key(name.name_full):
            ambiguous.add(key)
        latins.setdefault(key, _latin_surface_variants(name.name_full))
    for key in ambiguous:
        del latins[key]
    return latins


def _latin_surface_variants(name_full: str) -> tuple[str, ...]:
    """라틴 표기 → 마스킹 표면들. `_latin_keys`와 같은 규칙의 **표시 형태** 판이다.

    키가 아니라 표면이라 정규화하지 않는다 — 게이트 매처가 접어서 대조하므로 원 표기 그대로 두는
    편이 사람이 읽는 진단에도 낫다. 소스가 어순을 뒤집어 주므로(`Zoro Roronoa`) 작중 순서
    (`Roronoa Zoro`)도 함께 낸다. 셋 이상 토큰은 어느 조각이 성인지 모르니 뒤집지 않는다.
    """
    tokens = name_full.split()
    if len(tokens) != 2:
        return (name_full,)
    swapped = f"{tokens[1]} {tokens[0]}"
    return (name_full,) if swapped == name_full else (name_full, swapped)


def _linked_latin_surfaces(entry: RosterEntry, latins: Mapping[str, tuple[str, ...]]) -> tuple[str, ...]:
    """이 로스터 엔트리에 이을 **수집 라틴 표기** — 원어 병기가 잇는 축.

    대조 집합은 엔트리가 스스로 선언한 이름 표기(표시명·병기)뿐이고 별칭은 넣지 않는다 —
    이명·가면 표기는 다른 인물과 겹칠 수 있어, 그 일치로 끌어온 라틴 표기를 표시명 행의 표면으로
    쓰면 아직 안 밝혀진 본명의 노출 시점이 앞당겨진다(증거 축들과 같은 규약).
    """
    out: list[str] = []
    for surface in (entry.display_ko, *entry.original_readings):
        if not surface:
            continue
        out.extend(latins.get(normalize_name_key(surface), ()))
    return tuple(dict.fromkeys(out))


def _readings_with_natives(entry: RosterEntry, natives: Mapping[str, str]) -> tuple[str, ...]:
    """로스터 엔트리의 증거 연결 표기 = 문서 병기 + **그 병기와 같은 이름의 수집된 원어 표기**.

    대조 집합은 엔트리가 스스로 선언한 **이름 표기**(표시명·병기)뿐이고 **별칭은 넣지 않는다**:
    이명·가면 표기는 다른 인물의 이름과 겹칠 수 있어, 그 일치로 끌어온 원어 표기를 표시명 행의
    근거로 쓰면 아직 안 밝혀진 본명의 노출 시점이 앞당겨진다(별칭 표면 자신의 근거는 별칭 행이
    따로 받는다 — 표면 단위 판정).
    """
    linked = [
        native
        for surface in (entry.display_ko, *entry.original_readings)
        if surface and (native := natives.get(normalize_name_key(surface))) is not None
    ]
    return tuple(dict.fromkeys((*entry.original_readings, *linked)))


def _fact_apply_verdict(target_ids: set[str], uncovered: set[str]) -> Verdict:
    """사실만 반영 잡의 가공 판정 — 임베딩이 하나라도 빠지면 차단(격리 후 진행이 아니다).

    소화가 새 묶음을 쌓는 순간 옛 묶음의 임베딩은 챗봇 근거에서 빠진다(활성 묶음 × 임베딩 조인). 빠진 채
    성공으로 닫으면 고친 사실이 다음 증분 잡까지 챗봇에서 사라진다 — 잡을 실패로 닫아 명령을 미완료로 남기고
    다시 발주하게 한다. 요약 최신·이름 정책은 보지 않는다: 이 잡은 그 서브스테이지를 돌지 않는다.
    """
    return Verdict(
        character=TerminationCharacter.BLOCKING,
        satisfied=not uncovered,
        isolated_count=len(uncovered),
        isolation_denominator=len(target_ids),
        detail={"embedding_coverage_complete": not uncovered, "embedding_uncovered": len(uncovered)},
    )


@dataclass
class ProcessNode:
    """④ 가공 노드. 협력자는 생성 시 주입(프로덕션 = 실 어댑터 / 테스트 = 픽스처)."""

    repository: ProcessRepository
    embedding_client: EmbeddingClient
    glossary_llm: GlossaryLlm
    summary_llm: SummaryLlm
    roster_source: RosterSource
    relevance: Relevance
    process_config: ProcessConfig
    node_id: str = NODE_ID
    # 회차명 수기 교정의 재물질화 트리거 신호(delta 축 없는 렌더 입력 변경 — 판별은).
    # 미주입이면 트리거 없이 마커만 소화한다(배선 전 상태).
    meta_correction_sink: Callable[[MetaCorrection], None] | None = None
    _roster_cache: dict[int, tuple[RosterEntry, ...]] = field(default_factory=dict)
    # 이번 인스턴스가 유도한 해소 결과 — 완결도 판정(기록 축)과 기록 쓰기가 같은 값을 본다.
    # 기록 쓰기는 전용 단위(`UnitKind.ROSTER_RESOLUTION`)의 run만 한다 — exists는 이 캐시를
    # 저장 기록과 비교만 하고 저장소를 변이하지 않는다(순수성 불변식).
    _resolution_cache: dict[int, RosterResolution] = field(default_factory=dict)
    # 이번 잡이 임베딩을 미루는가(plan이 config에서 받아 둔다) — 그때는 임베딩 단위를 계획하지 않고, 미커버
    # 임베딩을 격리로 세지 않는다. 임베딩 모델은 프로파일이 바뀌어도 같아, 미루지 않는 다음 잡이 그대로
    # 채운다(exists가 미커버를 보고 다시 계획한다).
    _defer_embedding: bool = False
    # 사실만 반영 잡에서 요약을 돌릴지 — 이번 잡의 명령 소화가 회차 요약 체인을 건드렸는가(작품 id → 참/거짓).
    # 미주입이면 그 잡은 요약을 돌지 않는다.
    fact_summary_needed: Callable[[int], bool] | None = None

    # ── Node Protocol ──────────────────────────────────────────────
    def plan(self, job: JobSpec, config: JobConfigSnapshot) -> Sequence[Unit]:
        """서브스테이지 단위(의존 순서). 각 단위 내부에서 세부 항목 content-addressed 멱등."""
        anime_id = job.anime_id
        if job.job_type is JobType.FACT_APPLY:
            return self._fact_apply_plan(job, config)
        # meta 선행 — 수기 교정(KO 타이틀) 소화가 진입점 재유도를 일으키고, 그 로스터가 아래 두
        # 서브스테이지의 입력이다. 뒤에 두면 이번 잡은 옛 진입점으로 돌고 교정 반영이 한 잡 밀린다.
        # glossary 선행 — 이름 정책의 '레지스트리 표면 밖 로스터명' 판별이 글로서리 KO 표기에 의존
        # (로스터 KO명이 레지스트리 엔티티에 대응하면 REGISTRY 행이 권위, 중복 sentinel 방지).
        # 유도 기록은 meta 소화(재유도) 뒤·글로서리 앞이다 — 이번 잡이 실제로 쓴 진입점이 그대로
        # 기록되고, 뒤따르는 서브스테이지가 같은 로스터 캐시를 본다.
        self._defer_embedding = config.defer_embedding
        units = [
            self._unit(UnitKind.META, anime_id),
            self._unit(UnitKind.ROSTER_RESOLUTION, anime_id),
            self._unit(UnitKind.GLOSSARY, anime_id),
            self._unit(UnitKind.NAME_POLICY, anime_id),
            self._unit(UnitKind.SUMMARY, anime_id),
        ]
        if not self._defer_embedding:  # 임베딩 provider 키를 못 쓰는 잡 — 다음 잡이 채운다
            units.append(self._unit(UnitKind.EMBED, anime_id))
        return units

    def _fact_apply_plan(self, job: JobSpec, config: JobConfigSnapshot) -> list[Unit]:
        """사실만 반영 잡 — 새 묶음의 임베딩만, 회차 요약 사실을 바꿨을 때만 요약을 그 앞에.

        요약을 그 경우에만 돌리는 이유: 회차 요약 사실이 바뀌면 시즌 요약이 바뀌는데, 이 잡에서 갱신하지
        않으면 다음 증분 잡이 요약을 다시 만들며 그 변화를 기계 원인으로 남겨 그 잡이 다시 만드는 뷰 전부의
        승인이 풀린다. 그 밖의 교정은 요약 입력 해시를 쓰지 않고 지나가 회고 요약은 다음 증분 잡이 만든다.
        메타·로스터·글로서리·이름 정책은 돌지 않는다 — 사실 교정은 그 입력(엔티티·이름 행)을 바꾸지 않는다.
        """
        self._defer_embedding = config.defer_embedding
        units: list[Unit] = []
        if self.fact_summary_needed is not None and self.fact_summary_needed(job.anime_id):
            units.append(self._unit(UnitKind.SUMMARY, job.anime_id))
        units.append(self._unit(UnitKind.EMBED, job.anime_id))
        return units

    def run(self, unit: Unit, ctx: NodeContext) -> RunResult:
        kind = unit.coords.get("kind")
        anime_id = int(unit.coords["anime"])
        if kind == UnitKind.META.value:
            return self._run_meta(anime_id, ctx)
        if kind == UnitKind.ROSTER_RESOLUTION.value:
            return self._run_roster_resolution(anime_id, ctx)
        if kind == UnitKind.NAME_POLICY.value:
            return self._run_name_policy(anime_id, ctx)
        if kind == UnitKind.GLOSSARY.value:
            return self._run_glossary(anime_id, ctx)
        if kind == UnitKind.SUMMARY.value:
            return self._run_summary(anime_id, ctx)
        if kind == UnitKind.EMBED.value:
            return self._run_embed(anime_id, ctx)
        msg = f"process 노드 미지원 단위 종류: {kind!r}"
        raise ValueError(msg)

    def exists(self, unit: Unit) -> bool:
        """서브스테이지 **완결도** 판정(2단 검증 ②). '산출물 존재'가 아니라 현 활성 입력을 전부

        반영했는지를 본다 — 증분 잡에서 신규 회차 delta가 들어오면 미완결로 판정돼 run이 재진입하고
        내부 content-addressed 멱등이 신규분만 처리한다(신규 회차가 임베딩·글로서리·요약·이름정책에서
        조용히 누락되는 것을 방지). 완전 완결 시에만 True로 스킵(불필요 재실행 억제).
        """
        kind = unit.coords.get("kind")
        anime_id = int(unit.coords["anime"])
        if kind == UnitKind.META.value:
            # 미소화 교정 마커가 없으면 완결(소화할 것이 없다). 마커가 남아 있으면 재진입해
            # 재유도·재물질화 트리거를 수행한다 — 마커는 소화 완료 시에만 클리어된다.
            return not self.repository.pending_meta_corrections(anime_id)
        if kind == UnitKind.ROSTER_RESOLUTION.value:
            # **기록 축** — 저장된 유도 기록이 이번 잡의 해소 결과와 같으면 완결. 다르면(최초 유도·
            # 수기 KO 교정 재유도·진입점 변경) 재진입해 기록을 갱신한다.
            #
            # ⚠️ 쓰기 없음: 완결도 판정이 저장소를 변이하면 러너 2단 검증 ②가 부작용을 갖는다
            # (스킵 판정만 하려는 호출이 기록을 남긴다 — exists 순수성 불변식).
            return self.repository.roster_resolution(anime_id) == self._current_resolution(anime_id)
        entities = self.repository.entity_names(anime_id)
        if kind == UnitKind.GLOSSARY.value:
            covered = {e.entity_id for e in self.repository.glossary_entries(anime_id)}
            # 커버리지 모수 = 생성과 같은 술어(`glossary_required`) — 생성이 제외한 표면(기능어-뿐
            # 비인물)을 여기서 요구하면 그 작품의 글로서리가 영구 미완결(매 잡 재실행·DRIFT 경보)이
            # 된다. 출연 처분은 모수를 가르지 않는다: 본명·무매칭은 인물 행, 별칭은 같은 entity_id의
            # 용어 행으로 전부 덮인다.
            if not all(
                e.entity_id in covered for e in entities if glossary_mod.glossary_required(e)
            ):
                return False
            # **로스터 축**(입력 해시 — SUMMARY와 같은 자리) — 엔티티 커버리지만 보면 진입점이 새로
            # 해소돼도(수기 KO 교정 재유도·최초 유도 성공) 이미 만들어진 음차 엔트리 때문에 완결로
            # 판정돼 표기가 영영 갱신되지 않는다(3단 매칭 1순위 '정확 원어 키'의 유일한 원천이 로스터
            # 병기다).
            #
            # ⚠️ **로스터 공집합은 로스터 축을 미완결로 보지 않는다**: 일시 실패로 재진입하면 확보돼
            # 있던 정확 매칭 표기가 음차로 강등된다(파괴 방향). 이름 정책의 upsert·⊆ fail-safe와 같은
            # 방향으로, 실패는 기존 산출을 건드리지 않고 지나간다.
            #
            # **비인물 KO 소스 축은 로스터와 독립으로 본다**: 수기 사전이 가장 필요한 작품이
            # 바로 로스터 없는 작품("실패는 대개 로스터가 없는 작품 → 음차 유지 + 수기 사전")인데,
            # 공집합 단축이 두 축을 함께 삼키면 그 작품에서는 등재가 영영 재실행을 발화하지 못한다.
            #
            # **용어 후보 축은 두 축과 또 독립이다**: 엔티티 커버리지는 레지스트리 키만 보므로,
            # 신규 회차가 엔티티는 안 늘리고 용어만 새로 들여오면(지명·설정어는 이후 민팅되지
            # 않는다) 완결로 판정돼 그 용어의 KO 표기가 영영 등재되지 않는다 — 이번 수술이 뚫은 파이프가
            # 증분에서 다시 막힌다. 축을 **후보 집합 내용**으로 잡는 이유는 표기 미확보 후보가 행을 만들지
            # 않기 때문이다(`glossary.build_sweep_term_entries` ⚠️) — 행 존재를 요구하면 그 작품이 영구
            # 미완결로 굳어 매 잡 재실행 + LLM 콜이 된다.
            stored = self.repository.glossary_input_hash(anime_id)
            roster_hash, term_hash, candidate_hash, cast_hash, rules_hash = _split_glossary_marker(
                stored
            )
            # 규칙·레지스트리 축 — 인물 표기 규칙·병합 간선·이름 분류가 바뀌면 1회 재진입한다(새 회차가
            # 없는 완결작도 규칙 변경을 받는다). 결손(4축 마커)도 재진입이다(출연 축과 같은 근거). 이
            # 축·출연 축만 바뀐 재진입은 LLM 표기를 저장분에서 재사용한다(`_glossary_reuse`).
            if rules_hash is None or rules_hash != self._rules_axis_hash(anime_id):
                return False
            if term_hash is not None and term_hash != self._term_source_hash(anime_id):
                return False
            if candidate_hash is not None and candidate_hash != self._term_candidate_hash(anime_id):
                return False
            # 출연 축 — 처분 전이는 행 생성·회수 양방향이라 커버리지(행 존재)만으로 못 잡는다
            # (본명 강등·별칭 신설이 같은 엔티티 위에서 일어난다). 결손(레거시 3축 마커)은
            # 「미지 통과」가 아니라 **1회 재진입**이다 — 로스터 축의 결손 관용은 재진입이 확보된
            # 표기를 음차로 강등할 수 있어서인데(파괴 방향), 출연 축 재진입은 upsert·수기 보호·철회
            # 존중 위에서 처분만 다시 정하므로 강등이 없고, 통과시키면 기존 작품의 게이트가
            # 다른 축이 우연히 흔들릴 때까지 영영 발동하지 않는다.
            if cast_hash is None or cast_hash != self._cast_axis_hash(anime_id):
                return False
            if not self._roster(anime_id):
                return True  # 로스터 축 판정 보류(강등 방지) — 사전·용어 후보·출연 축은 위에서 이미 봤다.
            return roster_hash is not None and roster_hash == self._roster_hash(anime_id)
        if kind == UnitKind.NAME_POLICY.value:
            # **부분집합(⊆)** — 현 입력의 정책 행이 전부 반영됐으면 완결. orphan(과차단·안전)은
            # 흡수하고, 미반영분이 있으면 재진입. `==`(권위적 교체 전제)는 로스터 일시 실패 시
            # sentinel 삭제→누출(게이팅 회귀 금지)이라 금지 — upsert + ⊆ 로 fail-safe 유지.
            #
            # ⚠️ 비교 단위는 `name_key`가 아니라 **행 값**(name_key + reveal_start + 다표면)이다.
            # 키만 보면 "같은 이름의 정책이 강화된" 부류 — 로스터 재fetch로 로마자 병기가 붙어
            # `surfaces`가 확장되거나 reveal_episode 교정으로 `reveal_start`가 내려간 경우 — 가
            # 완결로 판정돼 run이 스킵되고, 저장 union이 옛 표면 그대로 남아 EN 프로즈의 로마자
            # 형태가 영영 마스킹되지 않는다(게이팅 회귀 누출 + 재물질화 트리거도 0 — 적대 검토 confirmed).
            # 형제 서브스테이지 SUMMARY가 같은 시나리오를 입력 해시로 처리하는 것과 같은 축이다.
            # 비교는 **저장분과 합친 결과**로 한다 — 자막 근거 행은 저장분이 더 이르면 그 값이 남으므로,
            # 이번 산출만 보면 매 잡 「미반영」으로 판정돼 재진입만 반복한다. 레지스트리 행은 합쳐도 이번
            # 값 그대로라 이 비교가 곧 등식이다. 이름 행이 사라진 레지스트리 키가 남아 있어도 미완결이다
            # (그 행이 사라진 엔티티의 옛 회차로 같은 이름을 계속 가린다 — 지우는 재진입이 필요하다).
            stored = self.repository.name_policy_rows(anime_id)
            fresh = self._policy_rows(anime_id)
            expected = {_policy_identity(r) for r in merge_with_stored(fresh, stored)}
            actual = {_policy_identity(r) for r in stored}
            return (
                expected <= actual
                and not retired_registry_keys(fresh, stored)
                and not superseded_roster_keys(
                    fresh, stored, registry_surfaces=self._registry_surfaces(anime_id)
                )
            )
        if kind == UnitKind.SUMMARY.value:
            # **입력 해시** — 요약이 반영한 활성 delta 집합이 그대로면 완결(롤링 체인 내부·중간 누출
            # 폐기 여부와 무관 — 미완결 판정이 누출로 영구 재실행되던 회귀 차단, #1·#3). 입력이 바뀌면
            # (신규·supersede·순증) 해시 불일치 → 재진입.
            stored = self.repository.summary_input_hash(anime_id)
            if stored is None:
                return False
            fresh = self._policy_rows(anime_id)
            saved = self.repository.name_policy_rows(anime_id)
            if stored == self._summary_hash(anime_id, effective_policy_rows(fresh, saved)):
                return True
            # 옛 해시식(이번 계산과 저장분을 따로 실은 합집합)으로 적힌 마커도 받는다 — 해시식을 바꾼 배포
            # 직후, 아무것도 안 바뀌었는데 저장 행이 이번 계산보다 이른(단조 병합이 잡아 둔) 작품이 요약을
            # 한 번 더 돌며 폐기됐던 경계를 다시 생성하지 않게. 안전한 까닭: 이 판정은 이름 정책
            # 서브스테이지 뒤라 저장 행이 이미 합친 값이고, 실효 행의 가림은 합집합 가림 안에 든다.
            # 합집합이 마커 때와 같으면 저장 요약은 그때 그 더 넓은 게이트를 통과한 것이다.
            return stored == self._summary_hash(anime_id, [*fresh, *saved])
        if kind == UnitKind.EMBED.value:
            deltas = self.repository.active_deltas(anime_id)
            recaps = [
                s for s in self.repository.reading_summaries(anime_id) if s.kind is SummaryKind.RECAP
            ]
            # 대상 술어 = embeddable(프로즈 보유만). 전 delta로 넓히면 빈 delta가 임베딩될 수
            # 없어 영구 미완결(매 잡 재진입·매번 400)이 된다.
            targets = {d.delta_id for d in deltas if embedding_mod.embeddable(d)} | {
                embedding_mod.recap_embed_source_id(r) for r in recaps
            }
            # **동등(==)** — 스테일 임베딩(폐기 recap·구버전) 잔존도 미완결로 봐야 정리 재진입한다
            # (⊆면 잉여 임베딩을 못 잡아 벡터 코퍼스에 stale 누출 잔존, #2·#4).
            return targets == self.repository.embedded_source_ids(anime_id)
        return False

    def _summary_input_hash(self, anime_id: int) -> str:
        """요약 입력 해시 — 활성 delta (id·레인·아크·시즌) + **이름 노출 정책(다표면) + 프롬프트 버전**.

        요약(season 롤링·recap)이 소비하는 것은 활성 delta이고, 생성 게이트는 이름 노출 정책의 **실효 행**
        (`effective_policy_rows` — 뷰가 쓰는 것과 같은 값)이다. 해시도 게이트와 **같은 실효 행**으로 매기고
        **surfaces(다표면·로마자 병기)를 전부 포함**해야, delta 변화 없이 로스터 재fetch로 표면만 확장돼도
        (같은 name_key) 기존 요약이 재-게이트돼 stale 누출을 막는다(게이팅 회귀 금지). 이번 계산 행만
        늦어지고 실효 행은 그대로인 경우(재처리로 자막 근거가 늦어졌는데 저장된 이른 회차가 남은 이름)에는
        해시가 움직이지 않는다 — 뷰가 그대로인데 요약만 다시 돌 이유가 없다. 프롬프트 버전 포함(프롬프트 편집
        시 재생성).
        delta는 id만으로 부족하다 — 필러 재분류(lane·filler_arc_id)·시즌 재매핑(season)은 **같은
        delta_id 위에서** 바뀌는데 롤링 투입 여부·recap 창·체인 분리를 전부 좌우하므로, id만 담으면
        재분류 후에도 exists가 참이 되어 낡은 요약이 뷰에 잔존한다.
        모델 정체성은 exists가 ctx 부재라 담지 못한다 — 모델 교체는 릴리즈 이벤트 전면 재실행 경로
        (승계 불가)로 처리한다(증분 exists-스킵 대상 아님).
        """
        return self._summary_hash(
            anime_id,
            effective_policy_rows(self._policy_rows(anime_id), self.repository.name_policy_rows(anime_id)),
        )

    def _summary_hash(self, anime_id: int, policy_rows: Sequence[NamePolicyRow]) -> str:
        """`_summary_input_hash`의 본체 — 정책 행을 받아 매긴다(실효 행과 옛 합집합이 같은 식을 쓴다).

        정책 성분은 행 값의 **집합**이라, 이번 계산과 저장분이 같은 작품에서는 실효 행과 옛 합집합이 같은
        해시를 낸다(해시식을 바꿔도 그런 작품의 마커는 그대로 맞는다).
        """
        deltas = sorted(
            [d.delta_id, d.lane, d.filler_arc_id or "", str(d.season)]
            for d in self.repository.active_deltas(anime_id)
        )
        policy = sorted(
            {
                (
                    r.name_key,
                    str(r.reveal_start),
                    tuple(sorted(r.surfaces or (r.surface,))),
                    # 가림 여부 — 풀린 집단 이름 때문에 폐기됐던 요약이 다시 만들어지게.
                    r.masks_surfaces,
                )
                for r in policy_rows
            }
        )
        return input_hash(
            {"deltas": deltas, "policy": policy, "salt": self._summary_salt()}
        )

    def _summary_salt(self) -> str:
        """요약 **생성 정체성** — 같은 입력에 다른 산출을 내게 하는 것(프롬프트·운영 설정).

        경계별 재사용 키가 이 값을 함께 문다. 프롬프트를 고치거나 길이 상한을 바꾸면 저장분이 낡은
        것이므로 재사용이 풀려야 한다.

        ⚠️ **이름 정책은 여기 없다.** 정책은 회차가 늘 때마다 커지므로 키에 넣으면 소금이 매 잡
        바뀌어 재사용이 전건 미스된다(실측: 정책 351행 · 재사용 0건). 정책은 키가 아니라 **검사**로
        다룬다 — 승계 시점에 게이트를 다시 걸면(`summary.roll_season`) 콜 없이 정확히 판정된다.
        완결도 판정(`_summary_input_hash`)에는 정책이 그대로 든다: 정책이 바뀌면 서브스테이지가
        다시 들어와 승계분을 재-게이트해야 하기 때문이다.
        """
        prompts = sorted(p.version for p in prompts_process.SUMMARY_PROMPTS.values())
        # 요약 산출을 바꾸는 운영 config(창·재통합 주기·**길이 상한**)도 성분 — config-only 재튜닝 시
        # 스테일 방지. 길이 상한은 프롬프트 문면에 렌더되는 값이자 검증 임계라, 값만 바꿔도
        # 산출이 달라진다(프롬프트 해시는 템플릿만 담으므로 그쪽으로는 안 잡힌다).
        config = (
            self.process_config.recap_window_k,
            self.process_config.rollup_interval_k,
            self.process_config.season_summary_max_sentences,
            self.process_config.season_summary_max_chars,
        )
        return input_hash({"prompts": prompts, "config": list(config)})

    def verdict(self, job: JobSpec) -> Verdict:
        """④ 가공 종료 조건 4종 판정(격리-진행형). 격리 = 미커버 임베딩 + 스테일/폐기 요약."""
        anime_id = job.anime_id
        deltas = self.repository.active_deltas(anime_id)
        active_ids = frozenset(d.delta_id for d in deltas)
        recaps = [s for s in self.repository.reading_summaries(anime_id) if s.kind is SummaryKind.RECAP]

        # 커버리지 분모도 embeddable 술어 — 빈 프로즈 delta를 세면 커버리지 100%가 원리적으로
        # 불가능해져 스퓨리어스 격리·차단 전환을 만든다(exists의 targets와 같은 식).
        target_ids = {d.delta_id for d in deltas if embedding_mod.embeddable(d)} | {
            embedding_mod.recap_embed_source_id(r) for r in recaps
        }
        embedded = self.repository.embedded_source_ids(anime_id)
        uncovered = target_ids - embedded
        if job.job_type is JobType.FACT_APPLY:
            return _fact_apply_verdict(target_ids, uncovered)

        # process가 재조정 가능한 요약(season·recap)만 격리율에 계상 — block-summary(materialize 소유)의
        # 스테일은 process가 못 고치므로 여기서 세면 격리율을 부풀려 스퓨리어스 차단 전환 유발.
        summaries = [
            s
            for s in self.repository.reading_summaries(anime_id)
            if s.kind.value in _MANAGED_SUMMARY_KINDS
        ]
        stale = [s for s in summaries if summary_mod.is_stale(s, active_ids)]
        # 폐기(누출→원문 폴백) 격리 — 영속 기록에서 집계(실행부 RunResult.isolated와 일치).
        discarded = self.repository.summary_isolations(anime_id)

        persons = [e for e in self.repository.glossary_entries(anime_id) if e.is_person]
        resolved = sum(1 for e in persons if e.display_ko is not None)
        ko_coverage = (resolved / len(persons)) if persons else 1.0

        policy_rows = self.repository.name_policy_rows(anime_id)

        # 임베딩을 미룬 잡은 미커버를 격리로 세지 않는다 — 세면 격리율로 막혀 명령이 소화되지 않는다.
        # 미룬 수는 기록에 남긴다.
        deferred = uncovered if self._defer_embedding else frozenset()
        counted = uncovered - deferred
        isolated_count = len(counted) + len(stale) + len(discarded)
        denominator = len(target_ids) + len(summaries) + len(discarded)
        conditions_met = (
            not uncovered
            and ko_coverage >= self.process_config.ko_name_coverage_threshold
            and not stale
            and bool(policy_rows or not self.repository.entity_names(anime_id))
        )
        detail: dict[str, Any] = {
            "embedding_coverage_complete": not uncovered,
            "ko_name_coverage": round(ko_coverage, 4),
            "ko_name_coverage_threshold": self.process_config.ko_name_coverage_threshold,
            "summaries_fresh": not stale,
            "name_policy_activated": bool(policy_rows),
            "conditions_met": conditions_met,
        }
        if deferred:
            detail["embedding_deferred"] = len(deferred)
        return Verdict(
            character=TerminationCharacter.ISOLATE_PROCEED,
            satisfied=True,  # 격리-진행형: 차단 전환은 러너가 격리율로 판정
            isolated_count=isolated_count,
            isolation_denominator=denominator,
            detail=detail,
        )

    # ── 서브스테이지 ────────────────────────────────────────────────
    def _run_meta(self, anime_id: int, ctx: NodeContext) -> RunResult:
        """메타 수기 교정 마커 소화 — 재유도(작품 KO)·재물질화 트리거(회차명) → 마커 클리어.

        계약 ④는 교정을 **즉시 저장**하고 파급은 다음 증분 잡에 맡긴다. 이 서브스테이지가
        그 파급이다:
          - 작품 KO 타이틀 교정 → 진입점 **재유도**(수기값이 1순위 후보). 유도 결과가 로스터를 바꾸면
            이름 정책 행이 바뀌고, 그 실변경이 재물질화 트리거를 낸다(기존 policy_change 경로).
          - 회차명 교정 → delta 축이 없는 렌더 입력 변경이라 **트리거 신호만** 남긴다(대상 판별은
            — 회차명이 뷰 입력에 걸리는 경우에 한함).
        마커 클리어는 **파급 수행 뒤**다 — 먼저 지우면 중단된 잡에서 교정이 영영 미반영된다.
        """
        corrections = self.repository.pending_meta_corrections(anime_id)
        if not corrections:
            return RunResult(output_hash=input_hash({"meta": anime_id, "digested": []}), isolated=False)

        if any(c.episode_ordinal is None for c in corrections):
            # 수기 KO 우선 재유도 — 옛 진입점으로 만든 캐시·기록을 함께 무효화한다(기록만 남으면
            # 완결도의 로스터 축이 옛 값과 비교돼 글로서리 재산출이 스킵된다).
            self._roster_cache.pop(anime_id, None)
            self._resolution_cache.pop(anime_id, None)
            self._roster(anime_id)

        digested: list[str] = []
        retained = 0
        for correction in corrections:
            if correction.episode_ordinal is not None and self.meta_correction_sink is not None:
                self.meta_correction_sink(correction)
            # **compare-and-clear** — 소화 시작 시 읽은 교정 시각으로만 지운다. 소화 중 새
            # 교정이 도착했으면 지워지지 않고 남아 다음 잡이 재처리한다(조용한 유실 0).
            cleared = self.repository.clear_meta_correction(
                anime_id, correction.episode_ordinal, correction.corrected_at
            )
            if cleared:
                digested.append(f"{correction.field}:{correction.episode_ordinal}")
            else:
                retained += 1
        return RunResult(
            output_hash=input_hash({"meta": anime_id, "digested": digested}),
            detail={"digested": len(digested), "retained": retained},
            isolated=False,
        )

    def _run_roster_resolution(self, anime_id: int, ctx: NodeContext) -> RunResult:
        """로스터 진입점 유도 기록 영속(크로스 슬라이스 접점 — DDL은).

        기록의 소유 단위가 이것이다. 형제 서브스테이지의 run에 얹혀 있던 시절에는 그 단위들이 전부
        완결로 스킵되는 잡(입력 불변 증분)에서 기록이 갱신되지 않았고, 완결도 축도 기록이 아니라
        **다른 산출물**(글로서리 커버리지·정책 행)이라 누락이 무증상이었다.

        해소 실패(후보 0·문서 미발견)도 기록한다 — 수기 강등 진단의 갈림길이다.
        """
        resolution = self._current_resolution(anime_id)
        self.repository.write_roster_resolution(anime_id, resolution)
        if not resolution.resolved:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:roster-resolution:{anime_id}",
                detail=(
                    "로스터 진입점 유도 실패(비차단 — 음차 유지·수기 사전 폴백): "
                    f"시도 후보 {len(resolution.attempted)}종"
                ),
            )
        return RunResult(
            output_hash=input_hash(resolution.as_record()),
            detail={"resolved": resolution.resolved, "attempted": len(resolution.attempted)},
            isolated=False,  # 유도 실패는 격리율 축이 아니다(④ 종료 조건 4종 밖 — 음차 폴백 존재).
        )

    def _current_resolution(self, anime_id: int) -> RosterResolution:
        """이번 잡의 유도 결과(캐시 경유 — 인스턴스당 1회 유도). 저장소를 건드리지 않는다."""
        self._roster(anime_id)
        return self._resolution_cache.get(anime_id) or RosterResolution(resolved=False)

    def _run_name_policy(self, anime_id: int, ctx: NodeContext) -> RunResult:
        # 저장분과 병합해 **노출 근거를 단조로** 만든다 — 더 이른 근거가 이기고, 확정된 회차가
        # 미확정으로 되돌아가지 않는다. 근거 원천 하나가 비결정적(자막 파생 사실은 LLM 산출)이라
        # 이 규약이 없으면 이미 공개된 인물이 다음 실행에서 다시 가려지고, 그 마스킹이 심판 지적 →
        # 재번역 → 재마스킹의 정체 루프로 번진다.
        fresh = self._policy_rows(anime_id)
        stored = self.repository.name_policy_rows(anime_id)
        rows = merge_with_stored(fresh, stored)
        # upsert — 로스터 일시 실패에도 기존 sentinel 보존(fail-safe). 지우는 것은 이름 행이 사라진
        # 레지스트리 키뿐이다(`retired_registry_keys` — 대량 삭제는 거부한다). 줄마다 이번 단계가 읽은 저장
        # 값을 기대값으로 넘긴다 — 그 사이 사람이 저장·되돌린 줄은 쓰지 않고(알림·기록도 없이) 다음 잡이
        # 이어서 합친다.
        stored_by_key = {row.name_key: row for row in stored}
        skipped: list[str] = []
        for row in rows:
            previous = stored_by_key.get(row.name_key)
            expected = None if previous is None else (previous.reveal_start, previous.reveal_basis)
            if not self.repository.write_name_policy(row, expected):
                skipped.append(row.name_key)
                continue
            released = previous is not None and previous.reveal_basis == BASIS_MANUAL
            if released and row.reveal_basis != BASIS_MANUAL:
                self.repository.record_name_reveal_change(_pin_released(row, previous, ctx))
        written = [row for row in rows if row.name_key not in set(skipped)]
        pin_changes = pinned_surface_changes(written, stored)
        if pin_changes:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:name_policy-pin:{anime_id}",
                detail=(
                    f"사람이 고정한 정책 행의 표면이 바뀜 {len(pin_changes)}건({', '.join(pin_changes)})"
                    " — 늘어난 이름에도 고정 회차가 맞는지 다시 확인"
                ),
                alerting=True,
            )
        if skipped:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:name_policy-skipped:{anime_id}",
                detail=(
                    f"정책 단계가 읽은 뒤 바뀐 줄 {len(skipped)}건을 쓰지 않음({', '.join(sorted(skipped))})"
                    " — 다음 잡이 이어서 합친다"
                ),
                alerting=False,
            )
        retired = retired_registry_keys(fresh, stored)
        for name_key in retired:
            self.repository.delete_name_policy(anime_id, name_key)
        if retired:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:name_policy-retired:{anime_id}",
                detail=f"이름 행이 없는 레지스트리 정책 행 {len(retired)}건 삭제(옛 병합 잔재)",
                alerting=False,
            )
        # 레지스트리 이름이 맡게 된 표기의 옛 로스터 행 — 새 계산은 그 행을 만들지 않는데 upsert는 옛 행을
        # 지우지 않아, 이미 공개된 이름을 전 회차 가림으로 남긴다(`superseded_roster_keys`).
        superseded = superseded_roster_keys(
            fresh, stored, registry_surfaces=self._registry_surfaces(anime_id)
        )
        for name_key in superseded:
            self.repository.delete_name_policy(anime_id, name_key)
        if superseded:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:name_policy-superseded:{anime_id}",
                detail=(
                    f"레지스트리 이름이 맡게 된 로스터 정책 행 {len(superseded)}건 삭제"
                    f"({', '.join(superseded)})"
                ),
                alerting=False,
            )
        # 노출 시작 회차가 확정되지 않은 행 수를 드러낸다 — sentinel은 정상(아직 안 밝혀진 이름)일
        # 수도, 근거가 있는데 표기 차이로 못 잡은 결함일 수도 있는데 둘은 데이터만으론 갈리지 않는다.
        # 세지 않으면 이미 공개된 인물이 계속 가려지는 상태가 조용한 성공으로 지나간다.
        sentinels = sentinel_rows(rows)
        if sentinels:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:name_policy:{anime_id}",
                detail=f"노출 시작 회차 미확정 {len(sentinels)}행(전 회차 마스킹 유지)",
            )
        return RunResult(
            output_hash=input_hash([r.name_key for r in rows]),
            isolated=False,
            detail={"policy_rows": len(rows), "sentinel_rows": len(sentinels), "skipped_rows": len(skipped)},
        )

    def _cast_gate(self, anime_id: int) -> CastGate:
        """출연 표출 게이트(글로서리 인물 등재 축) — 생성·완결도 판정이 같은 함수로 같은 값.

        대조 표면은 레지스트리 EN 표면(`surface_en`)이다 — materialize 쪽 게이트와 같은 언어 무관
        축이라, 두 노드의 처분이 같은 엔티티에서 갈리지 않는다(임계값만 각 절 소유).
        """
        surfaces: dict[str, list[str]] = {}
        redirects: dict[str, str] = {}
        non_persons: set[str] = set()
        # 대조는 사람 단위(병합 대표)로 한다 — 무리의 이름이 한 사람의 대조 표면으로 모인다.
        for entity in self.repository.entity_names(anime_id):
            if entity.person_id != entity.entity_id:
                redirects[entity.entity_id] = entity.person_id
            if not is_confident_person_id(entity.person_id):
                continue
            if entity.is_person:
                surfaces.setdefault(entity.person_id, []).append(entity.surface_en)
            else:
                non_persons.add(entity.person_id)
        # 사람이 정한 출연 목록 짝(FDH-355) — 물질화 게이트와 같은 값이라야 두 노드의 처분이 갈리지 않는다.
        designations = getattr(self.repository, "cast_designations", None)
        return build_cast_gate(
            self.repository.character_cast(anime_id),
            surfaces,
            min_match_ratio=self.process_config.cast_match_ratio_min,
            redirects=redirects,
            non_persons=non_persons - set(surfaces),
            designations=designations(anime_id) if designations is not None else None,
        )

    def _promote_cast_persons(
        self,
        anime_id: int,
        person: list,
        candidates: list,
        roster,
        ctx: NodeContext,
        *,
        reuse=None,
    ) -> tuple[list, list, dict[str, str]]:
        """출연 대장에 실린 용어 후보를 인물 등재로 올린다 — (인물 목록, 남은 후보, 정본 지도).

        실측: 스쿠나는 AniList 출연 목록에 있는데 추출이 인물로 민팅하지 않아 용어 레인에 앉았고,
        인물 장치(3단 매칭·정본 강제·표기 씨앗)가 전부 그를 비껴가 복합 용어가 그의 이름을 의미역으로
        풀었다(「양면 스쿠나」). 종전 구조에서 출연 목록은 추출이 만든 인물을 **검증만** 해서 놓친
        인물을 되찾을 길이 없었다 — 이 자리가 그 한 방향을 연다.

        승격분은 용어 스윕 모수에서 뺀다(같은 표면이 인물 행과 용어 행으로 둘 다 서면 gate② 표기
        교체가 두 축에서 다툰다). 정본 지도에는 대표가 아닌 이름 표면도 실린다 — 행은 인물당
        하나뿐이라 짧은 이름만 남으면 복합 용어의 정본 강제가 약해진다. 신원이 이미 인물 행으로
        선 ref는 행을 다시 만들지 않는다(PK upsert 덮어쓰기 차단 — 표면은 지도·스윕 제외로만).
        """
        cast_person, promoted, cast_canon = glossary_mod.build_cast_person_entries(
            anime_id,
            candidates,
            CastIndex.build(members_from_rows(self.repository.character_cast(anime_id))),
            roster,
            self.glossary_llm,
            registered=frozenset(
                glossary_mod.normalize_surface_key(e.surface_en) for e in person
            ),
            registered_refs=frozenset(e.entity_id for e in person),
            cast_tokens=self._cast_token_census(anime_id),
            reuse=reuse,
        )
        for entry in cast_person:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:cast-person:{entry.entity_id}",
                detail=(
                    f"출연 대장 인물 승격 — 표면 {entry.surface_en!r}"
                    f"(추출 미민팅 · 표기 {entry.display_ko or '미확보'})"
                ),
                alerting=False,
            )
        promoted_keys = {glossary_mod.normalize_surface_key(s) for s in promoted}
        remaining = [
            c
            for c in candidates
            if glossary_mod.normalize_surface_key(c.surface_en) not in promoted_keys
        ]
        return [*person, *cast_person], remaining, cast_canon

    def _swept_with_person_canon(self, swept, person_display, ctx: NodeContext):
        """스윕 행에도 인물 정본 강제 — 위반 행은 비우는 대신 **버린다**(스윕 불변식 유지).

        스윕은 표기 미확보 후보의 행을 애초에 만들지 않는다(표기 없는 행은 렌더에 안 실리는데 뷰
        입력 해시에는 세어져 무증상 스테일을 만든다). 가드가 비운 행을 그대로 두면 그 불변식이
        뒤로 깨지므로 행을 거두고 관측만 남긴다 — 등재 채널은 안 끊긴다(어드민이 수기 사전에
        등재하면 다음 잡이 행을 만든다). 종전에는 스윕 행이 이 가드를 아예 안 지나, 인물 이름이
        박힌 스윕 표면의 오표기가 그대로 정본석에 앉을 수 있었다.
        """
        checked = glossary_mod.enforce_person_canon(list(swept), person_display)
        for entry in (e for e in checked if not e.display_ko):
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                # 후보 마커(process:term-candidate:*)와 subject를 가른다 — 같은 키로 두 detail이
                # 나가면 subject를 키로 접는 소비자가 구체 사유(인물 오표기)를 잃는다.
                subject=f"process:term-person-canon:{entry.surface_en}",
                detail="용어 표기 속 인물 오표기 — 스윕 행 미생성(표기 미확보·검수 대상)",
            )
        return [e for e in checked if e.display_ko]

    @staticmethod
    def _keeps_prior_display(entry, previous, ctx: NodeContext) -> bool:
        """LLM 경계가 죽어 못 정한 결과(`transient`)로 기존 표기를 지우지 않는다 — 다음 잡이 다시 판정.

        실측(진격거 38~94): 용어 콜 13건이 429·타임아웃으로 죽자 그 표기가 비었고, 한국어 뷰 375장이
        「정본 미확보」 검수 사유를 달았다. 미확보(모델이 못 정함)와 일시 실패는 다른 사건이다.
        """
        if not (entry.transient and previous is not None and previous.display_ko):
            return False
        ctx.observer.mark(
            MarkerKind.ISOLATION,
            subject=f"process:glossary-transient:{entry.entity_id}",
            detail="표기 산출 호출 실패 — 기존 표기 유지(다음 잡 재시도)",
            alerting=False,
        )
        return True

    def _converge_term_canon(
        self, groups, person_display, stored, ctx: NodeContext, *, promoted=(), revoked=frozenset()
    ):
        """비인물 등재 세 묶음(엔티티 용어·별칭 용어·스윕)을 한 정본 지도로 수렴 — 수렴분은 관측에 남긴다.

        지도는 **이번 잡이 끝났을 때 저장돼 있을 표기**로 짓는다 — 인물 정본 → 사람 권위 표기(수기
        교정·수기 사전·ko.wiki — 이번에 쓰일 산출이 먼저, 그다음 이번에 덮이지 않는 저장 행) → 실제로
        쓰일 이번 기계 산출 → 덮이지 않는 기계 저장 행. 이 순서를 어기면 어드민이 고친 표기(「시간시나
        구」) 대신 이번 LLM 산출(「시간시나구」)로 파생 행이 되돌아가고, 사전 값을 바꾸거나 물렸을 때는
        거꾸로 **덮이기 직전의** 사람 값이 파생 행을 옛 표기로 끌고 간다.

        쓰이지 않을 산출(철회 행·수기 보호 행·일시 실패로 기존 표기를 지키는 행)은 정본이 못 되고,
        이번 산출이 덮는 저장 행과 이번 잡이 회수할 용어 행(`revoked`)도 정본이 못 된다 — 잡이 끝나면
        그 값은 없다. 수기 사전 승격분(`promoted`)은 수렴 대상이 아니지만 이번에 쓰이는 사람 권위
        표기라 지도에는 싣는다. 사람 권위 행 자체는 수렴 대상이 아니다(글로서리 함수가 거른다).
        """
        stored_by_id = {row.entity_id: row for row in stored}
        human = (glossary_mod.Provenance.MANUAL, glossary_mod.Provenance.EXACT_MATCH)
        written = [
            entry
            for entry in (*(e for group in groups for e in group), *promoted)
            if _will_persist(entry, stored_by_id.get(entry.entity_id))
        ]
        overwritten = {entry.entity_id for entry in written}
        kept = [
            row
            for row in stored
            if not row.is_person
            and not row.is_withdrawn
            and row.entity_id not in overwritten
            and row.entity_id not in revoked
        ]
        canon: dict[str, str] = dict(person_display)
        for tier in (
            [e for e in written if e.provenance in human],
            [r for r in kept if r.provenance in human],
            [e for e in written if e.provenance not in human],
            [r for r in kept if r.provenance not in human],
        ):
            for item in tier:
                if item.display_ko:
                    canon.setdefault(item.surface_en, item.display_ko)
        converged = tuple(glossary_mod.converge_derived_displays(group, canon) for group in groups)
        for before, after in zip(
            (e for group in groups for e in group), (e for group in converged for e in group), strict=True
        ):
            if before.display_ko != after.display_ko:
                ctx.observer.mark(
                    MarkerKind.ISOLATION,
                    subject=f"process:term-canon-converged:{after.entity_id}",
                    detail=f"파생 표기 정본 수렴 — 「{before.display_ko}」→「{after.display_ko}」",
                    alerting=False,
                )
        return converged

    def _settled_additions(self, anime_id: int, built, stored, entities, deltas):
        """수기 사전 승격분·코퍼스 색인·이번 잡이 회수할 용어 행 id — 수렴 정본 지도가 잡 끝 상태를 보려면
        셋 다 수렴 **앞에** 있어야 한다.

        승격분은 어드민이 등재했는데 네 빌더 어느 것도 다루지 않은 표면이다. 후보 자격 심사가 원리적으로
        못 잡는 축(직함 등)이라 사람이 넣는 채널이 정답인데, 사전 값을 읽는 자리가 후보·엔티티 루프
        안에만 있어 조회조차 닿지 않았다. 수렴 뒤에 붙이면 방금 등재된 사전 표기가 같은 잡의 파생 행
        정본이 못 되고, 사전 변경이 글로서리를 다시 돌리는 건 그 한 번뿐이라 어긋남이 굳는다.
        """
        promoted = glossary_mod.build_manual_dict_entries(
            anime_id, self.repository.manual_term_rows(anime_id), built, deltas
        )
        index = glossary_mod.scan_corpus(deltas)
        this_run = {e.entity_id for e in (*built, *promoted)}
        revoked = frozenset(
            revocation.entry.entity_id
            for revocation in self._term_revocations(
                [row for row in stored if row.entity_id not in this_run], entities, index
            )
            if not revocation.protected
        )
        return promoted, index, revoked

    def _term_revocations(self, rows, entities, index) -> list[glossary_mod.TermRevocation]:
        """레지스트리와 충돌하는 잔존 용어 행 판정 — 정본 지도(잡 앞)와 회수(쓰기 뒤)가 같은 판정을 본다."""
        return glossary_mod.revoke_conflicting_term_entries(
            rows,
            registry_surfaces=frozenset(e.surface_en for e in entities),
            registry_person_surfaces=_character_kind_surfaces(entities),
            index=index,
        )

    def _cast_token_census(self, anime_id: int) -> glossary_mod.CastTokenCensus | None:
        """출연 목록의 이름 토큰 조사 — 한 토큰짜리 표면(성·이름만) 승급과 철자 변형 닻의 모호성 근거.

        목록이 비면 None을 돌려 한 토큰 승급을 막는다(판정 근거가 없으면 LLM 심판·검수 큐가 맡는다).
        """
        rows = self.repository.character_cast(anime_id)
        return glossary_mod.cast_token_census(members_from_rows(rows)) if rows else None

    def _run_glossary(self, anime_id: int, ctx: NodeContext) -> RunResult:
        roster = self._roster(anime_id)
        deltas = self.repository.active_deltas(anime_id)
        entities = self.repository.entity_names(anime_id)
        ko_wiki, manual = self.repository.term_ko_sources(anime_id)
        # 출연 게이트 — 인물 등재를 출연 목록 교집합으로 제한(별칭은 용어 축, 무매칭은 미등재).
        cast_gate = self._cast_gate(anime_id)
        _mark_inactive_cast_gate(anime_id, cast_gate, ctx)
        stored = self.repository.glossary_entries(anime_id)
        # 모델 입력이 그대로인 재진입(병합·분류·표기 규칙만 바뀜)이면 저장 LLM 표기를 재사용한다.
        reuse = self._glossary_reuse(anime_id, stored)
        # 인물 = 3단 매칭 / 비인물 레지스트리 키(능력·전투 슬러그) = KO 소스 계층.
        person = glossary_mod.build_person_entries(
            entities,
            deltas,
            roster,
            self.glossary_llm,
            cast_gate=cast_gate,
            cast_tokens=self._cast_token_census(anime_id),
            reuse=reuse,
            manual_displays={
                row.entity_id: row.display_ko
                for row in stored
                if row.provenance is glossary_mod.Provenance.MANUAL and row.display_ko
            },
        )
        # 추출이 놓친 인물을 출연 대장이 되찾는다 — 후보 계산을 여기까지 끌어올린 이유가 이것이다.
        # 승격분의 표기가 **용어 번역보다 먼저** 확정돼야 그 이름이 씨앗·정본 강제에 실린다.
        candidates = self._term_candidates(anime_id, deltas, entities)
        person, candidates, cast_canon = self._promote_cast_persons(
            anime_id, person, candidates, roster, ctx, reuse=reuse
        )
        # 이미 확정된 표기는 다음 용어의 판단 재료가 된다 — 낱말 하나만 보고 옮기면 같은 코퍼스인데도
        # 실행마다 답이 갈리고(실측: `Marine`이 해군↔해병으로 뒤집혔다), 그 흔들림이 뷰 프로즈 전량의
        # 표기를 바꾼다. 저장분을 씨앗으로 두면 잡을 넘어서도 표기가 한 벌로 유지된다.
        # 작품명은 **비인물 용어 채널에만** 간다(인물 표기 채널은 정체-금지라 그대로 둔다).
        # 한국어 제목을 앞에 두고 원제를 병기한다 — 공식 표기 관례를 찾는 축은 한국어 쪽이고,
        # 원제는 같은 이름의 다른 작품과 갈리는 축이다.
        work = _work_label(self.repository.anime_titles(anime_id))
        confirmed = {
            row.surface_en: row.display_ko
            for row in stored
            if row.display_ko and not row.is_withdrawn
        }
        # 이번 런에서 방금 확정된 인물 표기도 씨앗에 합류한다 — 능력명 등 용어에 인물 이름이 박히는
        # 경우가 흔한데(실측: 스쿠나 표기가 「양면/료멘」으로 갈린 채 용어 두 건에 각각 박제), 저장분만
        # 씨앗이면 온보딩 첫 런의 용어가 같은 런의 인물 표기를 모른 채 제각기 옮긴다. 저장분이
        # 이긴다(검수 교정 반영 가능성) — 신규 인물 표기는 빈자리만 채운다.
        for person_entry in person:
            if person_entry.display_ko and person_entry.surface_en not in confirmed:
                confirmed[person_entry.surface_en] = person_entry.display_ko
        # 인물 정본 맵은 용어 번역 **앞에** 조립한다 — 생성측 주입(용어가 품은 이름의 확정 철자)과
        # 사후 강제가 같은 맵을 본다. 사후 강제는 비울 수만 있어 표기가 확보되지 않았다(실측:
        # 「Ryomen Sukuna Incarnation」이 「양면 스쿠나 수육」으로 와서 행이 비었고, 수리 루프는
        # 주입할 정본이 없어 같은 지적만 반복했다).
        person_display = _person_display_map(stored, person, cast_canon)
        term = glossary_mod.build_term_entries(
            entities,
            deltas,
            self.glossary_llm,
            work=work,
            resolved=confirmed,
            ko_wiki_exact=ko_wiki,
            manual=manual,
            person_display=person_display,
            reuse=reuse,
        )
        # 용어 표기 속 인물 이름을 인물 정본에 강제 — 변형은 치환, 불일치 잔존은 미확보(None).
        # 실측: 오표기 정본(「고조/료면」)이 결정적 치환을 타고 본문 여러 뷰로 복제됐다.
        term = glossary_mod.enforce_person_canon(term, person_display)
        confirmed.update({e.surface_en: e.display_ko for e in term if e.display_ko})
        # 별칭 처분 인물(정체 표기·통칭) → 용어 축 등재(의미역 — 「여성형 거인」류 표기 고정).
        # 무매칭 처분은 등재하지 않는다 — 행이 없으면 프로즈 일반 번역 경로가 의미역으로 옮긴다.
        alias_entities = [
            e
            for e in entities
            if e.is_person
            and glossary_mod.glossary_required(e)
            and person_disposition(e.entity_id, cast_gate) == PERSON_AS_ALIAS_TERM
        ]
        alias_terms = glossary_mod.enforce_person_canon(
            glossary_mod.build_alias_term_entries(
                alias_entities,
                deltas,
                self.glossary_llm,
                work=work,
                resolved=confirmed,
                ko_wiki_exact=ko_wiki,
                manual=manual,
                reuse=reuse,
            ),
            person_display,
        )
        confirmed.update({e.surface_en: e.display_ko for e in alias_terms if e.display_ko})
        for entry in alias_terms:
            # 별칭 라우팅은 비경보 관측 — 정상 동작이지만, 정체 표기가 어느 인물의 별칭으로
            # 붙었는지가 데이터에 남아야 오링크 해제(어드민)가 근거를 갖는다.
            alias = cast_gate.alias_match(entry.entity_id)
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:cast-alias:{entry.entity_id}",
                detail=(
                    f"별칭 용어 등재(출연 게이트) — {alias.member.name_full}의 "
                    f"{'정체 별칭' if alias.spoiler else '통칭'}"
                    if alias
                    else "별칭 용어 등재(출연 게이트)"
                ),
                alerting=False,
            )
        # 스윕·주제어 후보 → **엔티티 비의존 용어 행**. 종전에는 마커 신호에서 끝나 지명·설정어의
        # KO 표기가 뷰마다 번역기 재량이었다 — 행이 생기면 gate② 결정적 교체·검수 큐·수기 사전 최우선
        # 계층이 전부 자동으로 걸린다. 후보 목록은 `exists`와 **같은 술어**를 쓴다(생성·판정 단일화).
        swept = self._swept_with_person_canon(
            glossary_mod.build_sweep_term_entries(
                anime_id,
                candidates,
                deltas,
                self.glossary_llm,
                work=work,
                resolved=confirmed,
                ko_wiki_exact=ko_wiki,
                manual=manual,
                person_display=person_display,
                reuse=reuse,
            ),
            person_display,
            ctx,
        )
        dict_rows, index, revoked = self._settled_additions(
            anime_id, [*person, *term, *alias_terms, *swept], stored, entities, deltas
        )
        # 비인물 표기끼리의 어긋남을 정본으로 수렴한다 — 전투·능력 같은 파생 등재가 용어 행과 다른
        # 적기(「시간시나구」 vs 「시간시나 구」)로 앉으면 그 한 쌍이 뷰마다 정본 충돌 신호가 된다.
        term, alias_terms, swept = self._converge_term_canon(
            (term, alias_terms, swept), person_display, stored, ctx, promoted=dict_rows, revoked=revoked
        )
        entries = [*person, *term, *alias_terms, *swept, *dict_rows]
        # 수기 교정(manual) 행은 재생성이 덮지 않는다 — 로스터 축 재진입이 교정을 유실시키는
        # 경로 차단(보호 재료는 값 비교가 아니라 provenance — 정당한 표기 갱신 경로는 유지).
        # **예외 = 수기 사전 등재분**: 사전 값은 기계 산출이 아니라 사람이 등재한 값이라 보호의
        # 취지(기계가 사람 입력을 지우는 것 차단) 밖이고, 넘어서지 않으면 이미 교정된 엔티티에 등재가
        # 영영 닿지 못해 표기 권위가 갈린다(판정 정본 = `glossary.overrides_manual_protection`).
        self._write_glossary_entries(entries, stored, ctx)

        # 레지스트리와 충돌하는 잔존 용어 행 회수 — 뒤늦게 민팅된 엔티티가 옛 용어 행을 흡수한다.
        # 이번 잡의 산출(`entries`)에는 이미 없는 표면이라 재기록만으로는 사라지지 않는다.
        self._revoke_conflicting_terms(anime_id, entities, entries, index, ctx)
        # 출연 목록과 못 이은 인물 — 등재는 유지되지만(무매칭 처분 = 인물 등재) 그 사실은 사람이
        # 봐야 한다. 실측 원인이 철자 체계 차이·호칭 민팅이었고, 조용한 skip이 주인공을 글로서리와
        # 관계도에서 지웠다. 표기 검수는 글로서리 큐(needs_review)가, 「왜 못 이었나」는 이 마커와
        # 게이트 결과 표가 답한다.
        for entity_id in cast_gate.unmatched(e.person_id for e in entities if e.is_person):
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:cast-unmatched:{entity_id}",
                detail="출연 목록 대조 실패 — 인물 등재 유지·표기 비움(수기 등재 대기)",
                alerting=False,
            )

        # KO 이름 커버리지 미달 경보(종료 조건 — 무경고 폴백 0).
        persons = [e for e in entries if e.is_person]
        if persons:
            resolved = sum(1 for e in persons if e.display_ko is not None)
            if resolved / len(persons) < self.process_config.ko_name_coverage_threshold:
                ctx.observer.mark(
                    MarkerKind.ISOLATION,
                    subject=f"process:ko-coverage:{anime_id}",
                    detail=f"KO 이름 커버리지 {resolved}/{len(persons)} < 임계",
                )
            self._mark_glossary_stage_health(anime_id, persons, roster, ctx)
        self._mark_term_stage_health(
            anime_id, [e for e in entries if not e.is_person], ko_wiki, manual, ctx
        )

        # 이번 산출이 반영한 로스터를 기록한다(완결도 축 — 진입점 재유도로 로스터가 바뀌면 재진입).
        self.repository.set_glossary_input_hash(anime_id, self._glossary_input_hash(anime_id))

        # 승격 후에도 이 마커를 남긴다 — subject는 운영 대시보드가 잡는 키라 그대로 두고, detail은
        # **행 생성 여부로 갈라 쓴다**: 표기 미확보 후보는 행이 없으므로(위 ⚠️) 이 마커가 여전히 유일한
        # 신호인데, 그 문면이 행 존재를 주장하면 수기 사전 등재를 유도해야 할 바로 그 지점에서 검수가
        # 오독한다. alerting은 유지한다 — 표기 축 신규 등재는 검수가 실제로 봐야 하는 사건이고, 행이
        # 생겼다고 조용해지면 이번 수술이 관측을 줄이는 방향이 된다(축소 판단은 운영 튜닝 몫).
        promoted = {glossary_mod.normalize_surface_key(e.surface_en) for e in swept}
        for candidate in candidates:
            secured = glossary_mod.normalize_surface_key(candidate.surface_en) in promoted
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:term-candidate:{candidate.surface_en}",
                detail=(
                    f"용어 등재(글로서리 행·빈도 {candidate.exposure_count})"
                    if secured
                    else f"용어 후보(표기 미확보 — 행 없음·수기 사전 대기·빈도 {candidate.exposure_count})"
                ),
            )
        return RunResult(output_hash=input_hash([e.entity_id for e in entries]), isolated=False)

    def _write_glossary_entries(self, entries, stored, ctx: NodeContext) -> None:
        """산출 행 기록 — 철회·수기 교정 보호, 일시 실패 시 기존 표기 유지, 폐용·은퇴 표기 승계."""
        existing = {e.entity_id: e for e in stored}
        for entry in entries:
            previous = existing.get(entry.entity_id)
            if previous is not None and previous.is_withdrawn:
                # 철회 행은 재산출이 되살리지 않는다(0121). 철회는 「이 표기를 쓰지 말라」는 어드민
                # 판정이라 소비에서 빼는 것만으로는 부족하다 — 다음 잡이 같은 표면에 같은 표기를 다시
                # 쓰면 그 판정은 한 바퀴짜리가 되고, 표기가 흔들리는 행일수록 매 잡 되살아난다.
                # 해제 경로는 어드민 판정 하나뿐이라 여기에 자동 복원 갈래를 두지 않는다.
                #
                # 커버리지(`exists`)는 이 행을 **있는 것으로** 센다(행이 남아 있다) — 건너뛰기가
                # 영구 미완결이 되지 않는다.
                ctx.observer.mark(
                    MarkerKind.ISOLATION,
                    subject=f"process:glossary-withdrawn:{entry.entity_id}",
                    detail="철회된 등재 — 재산출 건너뜀(어드민 판정 유지)",
                    alerting=False,
                )
                continue
            if (
                previous is not None
                and previous.provenance is glossary_mod.Provenance.MANUAL
                and not glossary_mod.overrides_manual_protection(entry)
            ):
                # 수기 교정 행의 표기는 지키되 **인물/용어 축은 따라간다** — 이름 분류가 집단·서술
                # 지칭을 인물 축에서 뺐는데 교정 행이 인물로 남으면 인물 표기 지도·출연 커버리지에 계속
                # 선다(실측: 「Scout Regiment」 수기 교정 행 「조사병단」이 인물 행으로 남았다).
                if previous.is_person != entry.is_person:
                    self.repository.write_glossary_entry(
                        dc_replace(previous, is_person=entry.is_person)
                    )
                continue
            if self._keeps_prior_display(entry, previous, ctx):
                continue
            # 폐용 표기 이력 승계(0034 — 재생성이 목록을 비우면 옛 렌더가 gate② 교체 대상에서 사라진다)
            # + 은퇴 표기 승계(인물 기계 표기가 바뀌면 캐시에 굳은 옛 표기를 가려낼 재료).
            self.repository.write_glossary_entry(
                glossary_mod.carry_retired(
                    glossary_mod.carry_superseded(entry, previous), previous
                )
            )
            if entry.provenance.value == "llm-generated":
                # 위험 신호 ④(비차단) — 노출 빈도순 검수 큐 도달. 격리 아님(게시됨).
                ctx.observer.mark(
                    MarkerKind.ISOLATION,
                    subject=f"process:glossary:{entry.entity_id}",
                    detail="llm-generated 표기(검수 큐)",
                    alerting=False,
                )


    def _revoke_conflicting_terms(
        self,
        anime_id: int,
        entities: Sequence[EntityName],
        entries: Sequence[GlossaryEntry],
        index: glossary_mod.ScanIndex,
        ctx: NodeContext,
    ) -> None:
        """엔티티 민팅·고유명 필터와 어긋난 `:term:` 잔존 행을 무효화한다(판정 정본 = glossary).

        회수는 이번 잡이 방금 쓴 행에는 걸지 않는다 — 필터가 이미 그 표면을 후보에서 뺐으므로
        `entries`에 남아 있다면 그건 다른 축(엔티티 행 자신)이다.
        """
        written = {entry.entity_id for entry in entries}
        revocations = self._term_revocations(
            [e for e in self.repository.glossary_entries(anime_id) if e.entity_id not in written],
            entities,
            index,
        )
        for revocation in revocations:
            if revocation.protected:
                # 사람 교정 표기는 기계가 지우지 않는다 — 승계 판단을 검수에 올린다.
                ctx.observer.mark(
                    MarkerKind.ISOLATION,
                    subject=f"process:term-conflict:{revocation.entry.entity_id}",
                    detail=(
                        "레지스트리 표면과 충돌하는 수기 교정 용어 행(자동 회수 보류 — 승계 판단 필요)"
                    ),
                )
                continue
            if revocation.entry.display_ko is None:
                continue  # 이미 무효(멱등 — 재기록으로 재물질화를 발화시키지 않는다)
            self.repository.write_glossary_entry(glossary_mod.revoked_entry(revocation.entry))
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:term-revoked:{revocation.entry.entity_id}",
                detail="엔티티 민팅 표면과 중복된 용어 행 회수(등재 표기 무효화)",
                alerting=False,
            )

    def _term_candidates(
        self, anime_id: int, deltas: Sequence[DeltaRecord], entities: Sequence[EntityName]
    ) -> list[glossary_mod.TermCandidate]:
        """용어 행 승격 대상(스윕 ∪ 주제어) — **생성과 완결도가 공유하는 단일 술어**.

        두 호출부가 다른 목록을 세면 둘 중 하나가 무증상 파손이다: 판정이 더 많이 요구하면 그 작품의
        글로서리가 영구 미완결(매 잡 재실행·DRIFT), 덜 요구하면 새 용어가 등재되지 않은 채 완결로
        판정돼 표기 분열이 그대로 남는다(`glossary_required`가 생성·판정을 묶은 것과 같은 근거).

        기존 등재 표면(철회분 포함)을 굴절 수렴 모수로 넘긴다 — 같은 대상이 단수·복수로 갈려 행이
        둘이 되면 표기 교정이 한 행만 잡는 실측 결함의 차단이다. 이 조회를 여기(단일 술어) 안에
        두므로 생성과 완결도 판정이 같은 수렴을 본다.
        """
        return glossary_mod.collect_term_candidates(
            deltas,
            registry_surfaces=frozenset(e.surface_en for e in entities),
            registry_entity_ids=frozenset(e.entity_id for e in entities),
            min_episodes=self.process_config.sweep_min_episodes,
            min_frequency=self.process_config.sweep_min_frequency,
            # 인물 표면은 이름 토큰까지 넓혀 제외한다 — 부분명(`Zoro`·`Morgan`)이 비인물 용어 행이
            # 되면 이름 노출 정책 축에서 빠진 채 gate② 표기 교체를 인물 축과 다툰다. 인물 종류로 민팅된
            # 집단·서술 지칭의 토막(`Regiment`·`King`)도 종전처럼 뺀다 — 분류가 이 모수를 바꾸면 용어 후보
            # 축이 움직여 글로서리 전체가 모델을 다시 부른다(분류는 표기 규칙 축이지 후보 축이 아니다).
            registry_person_surfaces=_character_kind_surfaces(entities),
            fold_surfaces=frozenset(
                e.surface_en for e in self.repository.glossary_entries(anime_id)
            ),
        )

    def _mark_glossary_stage_health(
        self,
        anime_id: int,
        persons: Sequence[GlossaryEntry],
        roster: Sequence[RosterEntry],
        ctx: NodeContext,
    ) -> None:
        """결정적 단계 승급률·모순 상태 표면화(전부 비차단 마커).

        KO 커버리지만으로는 원천 고장이 안 보인다: 음차가 커버리지를 채우므로 로스터 파서·병기 축이
        통째로 죽어도 「인물 0.72 ≥ 0.7 통과」로 무경보였다(실측). 두 축을 따로 본다 —

        ⓐ **승급률**: 결정적 단계(정확 키+퍼지) 비율이 임계 미만이면 표기 원천이 사실상 LLM이다.
        ⓑ **모순**: 로스터 해소는 성공(resolved=True·엔트리 존재)인데 정확 키가 0건이면 로스터를
           받아오고도 한 건도 못 맞춘 것이다 — 파서 형식·병기 스크립트·union 우선순위 고장의 직접
           신호라 진단 가치가 가장 높다(실검수에서 이 조합이 무경보로 통과했다).

        차단하지 않는 이유: 음차 폴백은 정상 경로다 — 게이트로 올리면 로스터 없는 작품이 통째로
        막힌다. 검수·운영이 보게만 한다.
        """
        resolved = bool(roster) and self._current_resolution(anime_id).resolved
        deterministic_stages = (MatchStage.EXACT_KEY, MatchStage.FUZZY)
        promoted = sum(1 for e in persons if e.match_stage in deterministic_stages)
        # 승급률 경보의 전제 = **로스터가 실제로 있을 것**. 로스터 부재 작품은 정의상 전건 음차라
        # promoted=0이고, 운영 실값(0.5)에서 매 실행 경보를 낸다 — 정상 경로가 채널을 채우면
        # 이 축의 진단력(무경고 폴백 0)이 죽는다. 분모(`len(persons)`)는 그대로 둔다.
        if resolved and promoted / len(persons) < self.process_config.person_deterministic_stage_threshold:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:glossary-stage:{anime_id}",
                detail=f"인물 결정적 단계 승급 {promoted}/{len(persons)} < 임계",
            )
        exact = sum(1 for e in persons if e.match_stage is MatchStage.EXACT_KEY)
        # 모순 경보의 전제 = **병기를 가진 엔트리가 하나라도 있을 것**. 병기 0인 로스터는 설계상 전건이
        # 2순위 퍼지로 해소되므로(ports.RosterEntry — 병기 없으면 퍼지 대상) 정확 키 0건이 정상이다.
        if exact == 0 and resolved and any(e.original_readings for e in roster):
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:glossary-contradiction:{anime_id}",
                detail=(
                    f"로스터 해소 성공(엔트리 {len(roster)}종)인데 정확 키 0건 "
                    "— 파서·병기·매칭 축 점검"
                ),
            )

    def _mark_term_stage_health(
        self,
        anime_id: int,
        terms: Sequence[GlossaryEntry],
        ko_wiki: Mapping[str, str],
        manual: Mapping[str, str],
        ctx: NodeContext,
    ) -> None:
        """비인물 결정적 원천 배선 경보(모순형·비차단) — 인물 축(위 함수)의 쌍둥이.

        인물은 게이트+승급률 경보로 이중 감시인데 비인물은 행 큐(llm-generated 노출)뿐이라, 결정적
        원천(수기 사전·ko위키 정확 키)이 통째로 죽어도 무경보로 통과했다. 비율 임계는 쓰지 않는다 —
        비인물은 의미역이 정상 경로라 비율 축은 사전에 1건 등재되는 순간 상시 경보로 굳고(교정
        채널을 쓸수록 경보가 켜지는 역인센티브 — 반증 확인), 사전 키가 이번 용어와 무관한 것도
        정상이다(무관 = 배선 판정 불가 — 침묵).

        판정 가능한 유일한 사실만 경보한다: **원천 키가 이 표면과 정규화 일치하는데 결정적 승급이
        안 됐다** — 정규화·배선 고장의 직접 신호이고, 결정적·무임계라 정상 경로가 채널을 채울 수
        없다. 대조 정규화는 사전 조회와 같은 함수를 쓴다(둘이 갈리면 이 경보 자체가 오탐이 된다).
        """
        if not terms or (not ko_wiki and not manual):
            return
        source_keys = {glossary_mod.normalize_term_key(s) for s in (*manual, *ko_wiki)}
        applicable = [e for e in terms if glossary_mod.normalize_term_key(e.surface_en) in source_keys]
        if not applicable:
            return  # 원천이 이번 용어 집합과 무관 — 정상(배선 판정 불가).
        deterministic = (MatchStage.MANUAL_DICT, MatchStage.EXACT_KEY)
        missed = [e for e in applicable if e.match_stage not in deterministic]
        if missed:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:term-source-miss:{anime_id}",
                detail=(
                    f"결정적 원천 키가 맞는 비인물 표면 {len(applicable)}건 중 "
                    f"{len(missed)}건 미승급 — 사전 배선·정규화 점검"
                ),
            )

    def _run_summary(self, anime_id: int, ctx: NodeContext) -> RunResult:
        policy = self._policy_table(anime_id)
        deltas = self.repository.active_deltas(anime_id)
        episode_deltas = [d for d in deltas if d.block == "episode-summary"]
        # 저장분을 버전으로 색인해 넘긴다 — 입력이 그대로인 경계는 다시 만들지 않는다.
        salt = self._summary_salt()
        reuse = {
            s.version: s
            for s in self.repository.reading_summaries(anime_id)
            if s.kind is SummaryKind.SEASON and s.version
        }
        discards: list[SummaryIsolation] = []
        produced: list[ReadingSummary] = []  # 이번 실행의 성공 요약(권위적 교체 대상)
        # season-summary 유닛 = 위키 방영 시즌 — 시즌 경계에서 롤링 체인 분리(전 작품 시즌 단위).
        seasons = sorted({d.season for d in episode_deltas})
        for season in seasons:
            in_season = sorted(
                (d for d in episode_deltas if d.season == season),
                key=lambda d: (d.max_episode_touched, d.delta_id),
            )
            outcomes = summary_mod.roll_season_series(
                anime_id=anime_id,
                unit_id=season_unit_id(anime_id, season),
                episode_deltas=in_season,
                llm=self.summary_llm,
                name_policy=policy,
                rollup_interval_k=self.process_config.rollup_interval_k,
                limits=self._season_length_limits(),
                salt=salt,
                reuse=reuse,
                # 뒤 시즌의 회차 요약이 있으면 이 시즌은 완결이다 — 마지막 회차를 재통합으로 닫아
                # 뒤 시즌에서 보는 앞 시즌 카드가 마지막 회차 이야기가 아니라 시즌 전체가 되게 한다.
                # 진행 중인 마지막 시즌은 종전대로(회차 축 없이도 delta만으로 판정 — 뒤 시즌 첫 delta가
                # 들어오는 잡에서 입력 해시가 움직여 그때 닫힌다).
                close_unit=season < seasons[-1],
            )
            for outcome in outcomes:
                if outcome.discarded:
                    discards.append(self._discard(anime_id, SummaryKind.SEASON, outcome, ctx))
                elif outcome.summary is not None:
                    produced.append(outcome.summary)

        for recap in self._recap_outcomes(anime_id, deltas, policy):
            if recap.discarded:
                discards.append(self._discard(anime_id, SummaryKind.RECAP, recap, ctx))
            elif recap.summary is not None:
                produced.append(recap.summary)

        # **권위적 교체**(이번 실행의 성공 요약만) — 누출로 폐기됐거나 사라진 경계의 이전 clean 행 제거
        # (recap→챗 stale 누출 차단, #2·#4). 격리·입력 해시도 교체·기록.
        self.repository.replace_reading_summaries(anime_id, produced, _MANAGED_SUMMARY_KINDS)
        self.repository.replace_summary_isolations(anime_id, discards)
        self.repository.set_summary_input_hash(anime_id, self._summary_input_hash(anime_id))
        return RunResult(output_hash=input_hash(f"summary:{anime_id}"), isolated=bool(discards))

    def _season_length_limits(self) -> summary_mod.SeasonLengthLimits:
        """시즌 요약 길이 상한 — 값은 config 하나에서 오고 프롬프트·검증이 그것을 공유한다."""
        return summary_mod.SeasonLengthLimits(
            max_sentences=self.process_config.season_summary_max_sentences,
            max_chars=self.process_config.season_summary_max_chars,
            retry_k=self.process_config.season_summary_retry_k,
        )

    def _discard(
        self, anime_id: int, kind: SummaryKind, outcome: summary_mod.SummaryOutcome, ctx: NodeContext
    ) -> SummaryIsolation:
        """폐기(누출·길이 위반 → 원문 폴백) 격리 레코드 생성 + 경보(영속은 호출측 권위적 교체).

        길이 위반과 누출은 **원인이 다르다**(편집 품질 vs 스포일러). 경보 문면과 격리 행이 **같은
        갈래 값**을 쓴다 — 행에 사유가 없으면 검수 화면에서 둘이 같은 모양으로 쌓이고, 누출 이름
        목록이 비었다는 사실로 갈래를 되짚는 것은 「누출 아님」과 「이름 미확보」를 구분하지 못한다.
        """
        detail = (
            # 실측 위반을 그대로 싣는다 — 「상한이 빡빡한가, 모델이 재작성을 못 했는가」는 값을 봐야
            # 갈리는데, 갈래만 남기면 그 물음마다 실행을 다시 해야 한다.
            f"요약 길이 상한 초과(재호출 소진) — 격리: {outcome.violation or '사유 미상'}"
            if outcome.reason == summary_mod.DISCARD_OVER_LENGTH
            else f"요약 누출 폐기(원문 폴백): {','.join(outcome.leaked_names)}"
        )
        ctx.observer.mark(
            MarkerKind.ISOLATION,
            subject=f"process:{kind.value}:{anime_id}:{outcome.unit_id}",
            detail=detail,
        )
        return SummaryIsolation(
            anime_id=anime_id,
            kind=kind,
            unit_id=outcome.unit_id,
            boundary_n=outcome.boundary_n,
            leaked_names=outcome.leaked_names,
            reason=outcome.reason,
        )

    def _run_embed(self, anime_id: int, ctx: NodeContext) -> RunResult:
        deltas = self.repository.active_deltas(anime_id)
        recaps = [
            s for s in self.repository.reading_summaries(anime_id) if s.kind is SummaryKind.RECAP
        ]
        model = self._embed_model(ctx)
        result = build_embeddings(
            anime_id=anime_id,
            deltas=deltas,
            recaps=recaps,
            client=self.embedding_client,
            model=model,
            dimension=self.process_config.embedding_dimension,
            char_cap=self.process_config.embedding_char_cap,
            existing_keys=frozenset(self.repository.existing_embedding_keys(anime_id)),
        )
        for chunk in result.chunks:
            self.repository.write_embedding(chunk)
        # **스테일 임베딩 정리** — 폐기 recap·비활성 delta·구버전 recap의 임베딩을 벡터 코퍼스에서
        # 제거(recap→챗 stale 서빙 차단, #2·#4). 유효 원천 = 활성 delta + 현 recap 버전 source_id.
        valid = {d.delta_id for d in deltas} | {
            embedding_mod.recap_embed_source_id(r) for r in recaps
        }
        self.repository.prune_embeddings(anime_id, valid, model=model)
        for source_id in sorted(result.uncovered_target_ids):
            # 커버리지 100% 미달 = 마커 + 경보(무경고 폴백 0).
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:embed:{source_id}",
                detail="임베딩 커버리지 결손",
            )
        self._audit_topic_keys(anime_id, deltas, ctx)
        return RunResult(
            output_hash=input_hash([c.chunk_key for c in result.chunks]),
            isolated=bool(result.uncovered_target_ids),
        )

    def _audit_topic_keys(
        self, anime_id: int, deltas: Sequence[DeltaRecord], ctx: NodeContext
    ) -> None:
        """주제 키 근접 중복 계측 — 「후보를 놓쳐 갈라진 항목」이 몇 건인가(비차단·비수정).

        임베딩이 방금 쓰였으므로 여기가 이 판정을 할 수 있는 가장 이른 자리다. 추출 시점에는 같은
        잡의 앞선 회차 임베딩이 아직 없다(추출은 임베딩보다 앞선 단계다) — 그래서 후보 뽑기는
        표면 매칭이 맡고 이 감사만 벡터를 쓴다.

        세기만 한다. 갈라진 키를 합치는 것은 접기 이력을 되쓰는 일이라 계측의 권한 밖이고,
        수가 회차와 함께 오르는지가 「후보 축에 의미 검색을 더할 것인가」를 정하는 재료다.

        계측이 파이프라인을 죽이지 않게 실패는 흡수한다 — 이 값은 다음 설계 결정의 재료일 뿐이라
        못 재는 것이 잡을 세울 이유가 되지 않는다. 대신 조용히 지나가지도 않는다(마커를 남긴다).
        """
        try:
            entries, vectors = self._topic_vectors(anime_id, deltas)
            collisions = audit_topic_keys(
                entries=entries,
                vectors=vectors,
                threshold=self.process_config.topic_collision_threshold,
            )
        except Exception as exc:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:topic-audit:{anime_id}",
                detail=f"주제 키 계측 실패({type(exc).__name__}) — 파이프라인 비차단",
            )
            return
        if collisions:
            ctx.observer.mark(
                MarkerKind.ISOLATION,
                subject=f"process:topic-audit:{anime_id}",
                detail=f"주제 키 근접 중복 {len(collisions)}쌍(계측 — 차단·수정 없음)",
            )

    def _topic_vectors(
        self, anime_id: int, deltas: Sequence[DeltaRecord]
    ) -> tuple[tuple[tuple[str, str, int], ...], dict[str, Sequence[float]]]:
        """fold 키별 (블록, 키, 첫 등장 회차)와 대표 벡터 — 계측 입력을 결정적으로 세운다."""
        by_key: dict[str, tuple[int, str]] = {}
        blocks: dict[str, str] = {}
        for delta in deltas:
            if not delta.entity_ids:
                continue
            fold_key = delta.entity_ids[0]
            candidate = (delta.max_episode_touched, delta.delta_id)
            current = by_key.get(fold_key)
            if current is None or candidate < current:
                by_key[fold_key] = candidate
                blocks[fold_key] = delta.block
        # 대표 벡터 = 그 원천의 첫 청크. 긴 산문은 여러 청크로 갈리지만 주제 동일성 판정에는 앞
        # 청크가 그 항목을 대표한다 — 평균을 내면 분할 여부가 판정에 섞인다.
        first_chunk: dict[str, Sequence[float]] = {}
        for chunk in self.repository.embeddings_of(anime_id):
            if chunk.vector is not None and chunk.ordinal == 0:
                first_chunk[chunk.source_id] = chunk.vector
        entries = tuple(
            sorted((blocks[key], key, episode) for key, (episode, _) in by_key.items())
        )
        vectors = {
            key: vector
            for key, (_, delta_id) in by_key.items()
            if (vector := first_chunk.get(delta_id)) is not None
        }
        return entries, vectors

    # ── 공유 계산(결정적·메모이즈) ─────────────────────────────────
    def _registry_surfaces(self, anime_id: int) -> list[str]:
        """옛 로스터 행 정리의 대조 모수 — `build_policy`가 로스터 행을 억제하는 레지스트리 표면과 같은 집합.

        레지스트리 엔티티의 EN 표면(`_registry_rows`가 모으는 것)과 레지스트리 인물의 KO 표기
        (`_registry_person_ko`)다. 두 집합이 갈리면 새 계산이 만들지 않는 행을 정리가 남기거나, 새 계산이
        만드는 행의 짝을 정리가 지운다.
        """
        entities = [e for e in self.repository.entity_names(anime_id) if e.anime_id == anime_id]
        registry_ko = _registry_person_ko(
            self.repository.glossary_entries(anime_id), frozenset(e.entity_id for e in entities)
        )
        return [*registry_ko, *(e.surface_en for e in entities)]

    def _policy_rows(self, anime_id: int):
        # 로스터 KO명 중 레지스트리 엔티티에 대응하는 것은 REGISTRY 행이 권위 → 그 KO 표기로는
        # **sentinel 행을 만들지 않는다**(근거가 있으면 그 회차를 실은 행으로 나간다).
        # 대응 = 글로서리가 그 KO를 레지스트리 엔티티 display_ko로 산출했는지(로스터↔엔티티 매칭 결과).
        # 대조는 `build_policy`가 정규화해서 수행한다(KO 축 확장 — 표기 흔들림에 안 뚫리도록).
        glossary_entries = self.repository.glossary_entries(anime_id)
        entities = {e.entity_id: e for e in self.repository.entity_names(anime_id)}
        registry_ko = _registry_person_ko(glossary_entries, frozenset(entities))
        # 로스터 행의 reveal 상속 축 ⓐ — 글로서리 매칭 결과(엔트리의 표시명이 그 엔티티의
        # display_ko로 산출됐다는 뜻). 같은 KO를 여러 엔티티가 쓰면 **가장 이른 등장 회차**를
        # 상속한다(증거 min). 이 축이 비어도 `build_policy`가 축 ⓑ(엔트리가 선언한 표기와 레지스트리
        # 표면의 일치)로 한 번 더 잇는다 — 글로서리 연결이 어긋나도 같은 인물의 행이 갈리지 않도록.
        #
        # 조회 키는 **정규화 이름 키**다(문자열 정확 조회 금지): 글로서리가 낸 표기와 로스터 표시명은
        # 같은 이름이어도 띄어쓰기·가운뎃점 폭이 갈릴 수 있고, 그 미세 이형 하나에 이 축이 통째로
        # 비어 이미 공개된 이름이 다시 전 회차 마스킹으로 돌아간다.
        #
        # 연결 표기는 **맞은 로스터 엔트리의 전체 표시명**이다(`roster_display_ko`) — 짧게 부른 이름의
        # 표기가 이름 토막으로 줄어도(「리바이」) 로스터 행(「리바이 아커만」)과의 연결은 그대로다. 다만
        # 표면이 부르지 않은 토막이 출연 목록의 **정체 별칭**이면 상속하지 않는다: 「Levi」가 4화에 불렸다고
        # 「리바이 아커만」(아커만 가문 정체)이 4화에 공개된 것은 아니다(`_spoiler_linked`).
        cast_gate = self._cast_gate(anime_id)
        reveal_by_ko: dict[str, int] = {}
        # 같은 대조가 묶음 키의 재료(엔티티 병합 대표 id)도 남긴다 — 등장 회차가 없는 엔티티도 남긴다(공개
        # 근거는 아니어도 같은 인물이다). 같은 표기를 여러 엔티티가 쓰면 등장 회차가 이른 쪽 → id 사전순이다.
        entity_by_ko: dict[str, tuple[bool, int, str]] = {}
        for entry in glossary_entries:
            link = entry.roster_display_ko or entry.display_ko
            entity = entities.get(entry.entity_id) if link else None
            if entity is None:
                continue
            if link != entry.display_ko and _spoiler_linked(
                link, entry.display_ko, cast_gate.match_of(entry.entity_id)
            ):
                continue
            key = normalize_name_key(link)
            rank = (entity.reveal_episode is None, entity.reveal_episode or 0, entity.person_id)
            if key not in entity_by_ko or rank < entity_by_ko[key]:
                entity_by_ko[key] = rank
            if entity.reveal_episode is None:
                continue
            previous = reveal_by_ko.get(key)
            reveal_by_ko[key] = (
                entity.reveal_episode if previous is None else min(previous, entity.reveal_episode)
            )
        registry_entries = [e for e in glossary_entries if e.entity_id in entities]
        reveal_by_ko.update(
            _epithet_reveals(self._roster(anime_id), registry_entries, reveal_by_ko, cast_gate)
        )
        character_names = self.repository.character_names(anime_id)
        natives = _native_by_latin_key(character_names)
        # 역방향 — 가나 병기만 실은 엔트리에 수집 라틴 표기를 되돌려 준다. 이 축이 없으면 그 행은
        # 표시명 하나로 남아, 추출 언어 원문에서 자기 이름을 찾아볼 수도 레지스트리 표면과 대조할
        # 수도 없다(근거 조회 불능 + 노출 회차 상속 불가).
        latins = _latin_by_native_key(character_names)
        # 로스터 이름 = KO display + **승격 적격 보조 표면**(로마자 병기 — EN-base 프로즈 누출 검사,
        # 게이팅 회귀 축). 마크업 잔여·가나 병기는 승격에서 배제한다(프로즈 치환 오폭 원천). 별칭은
        # 표시명 행에 얹지 않고 독자 행으로 나간다(표면 단위 등장 증거).
        off_registry = [
            RosterName(
                display=e.display_ko,
                surfaces=promotable_surfaces(
                    e.display_ko, (*e.original_readings, *_linked_latin_surfaces(e, latins))
                ),
                aliases=promotable_aliases(e.aliases),
                entity_reveal=reveal_by_ko.get(normalize_name_key(e.display_ko)),
                # 원어 병기 원본(가나 포함) — 마스킹 표면이 아니라 자막 근거를 잇는 축이다. 승격
                # 필터를 거친 `surfaces`만 넘기면 일본어 자막이 낸 표면과 영영 만나지 못한다.
                readings=_readings_with_natives(e, natives),
                entity_key=(
                    linked[2] if (linked := entity_by_ko.get(normalize_name_key(e.display_ko))) else None
                ),
            )
            for e in self._roster(anime_id)
        ]
        term_reveals = _term_reveals(glossary_entries)
        # 회차 줄거리 원문 축 — 로스터 전체 표기와 용어 표면이 원문에 처음 나온 회차(레지스트리 이름을
        # 정합에서 내리는 것과 같은 원천·같은 매처). 저장소가 원문을 못 주면 축이 빈다(종전 동작).
        prose = tuple(self.repository.source_prose(anime_id))
        prose_seen = (
            prose_first_seen(
                [
                    *(s for r in off_registry for s in (r.display, *r.surfaces, *r.readings)),
                    *term_reveals,
                ],
                prose,
                token_equivalents(self.repository.character_cast(anime_id)),
            )
            if prose
            else {}
        )
        # 한 낱말 이름 꼴 축 — 선언 라틴 표기가 전부 한 낱말인 명단 행의 그 표기만 넘긴다(용어 표면은 넘기지
        # 않는다: 용어는 마스킹 행이 아니고, 한 낱말 용어의 대문자 등장은 이름 증거가 아니다).
        single_seen = (
            prose_single_name_first_seen(
                [s for r in off_registry for s in single_word_latin_names(r)], prose
            )
            if prose
            else {}
        )
        derive_facts = self.repository.name_exposure_facts(anime_id)
        # 전부 대문자 한 낱말 축 — 자막이 낸 이름 표면과 한 낱말 명단 표기 가운데 전부 대문자인 것(「ORDER」).
        caps_seen = (
            prose_all_caps_first_seen(
                [
                    *(f.surface for f in derive_facts if f.is_name_exposure),
                    *(s for r in off_registry for s in single_word_latin_names(r)),
                ],
                prose,
            )
            if prose
            else {}
        )
        return build_policy(
            anime_id,
            entity_names=self.repository.entity_names(anime_id),
            derive_facts=derive_facts,
            roster_names=off_registry,
            registry_ko_surfaces=registry_ko,
            term_reveals=term_reveals,
            prose_reveals=prose_seen,
            single_name_reveals=single_seen,
            caps_reveals=caps_seen,
        )

    def _policy_table(self, anime_id: int) -> NameExposurePolicyTable:
        """요약·recap 생성 게이트의 이름 정책 — **뷰와 같은 실효 행**(`effective_policy_rows`).

        이번 계산을 저장분과 합친 값(자막 근거는 이른 쪽을 지키는 단조 병합)에 저장분에만 있는 행을 더한다.
        저장분에만 있는 행을 빼면 로스터 일시 실패로 표면 밖 이름이 이번 계산에서 사라질 때 재생성 요약이 그
        이름을 언마스킹하는 게이팅 회귀 누출이 된다(저장 행 upsert 보존을 게이트가 우회). 반대로 이번 계산과
        저장분을 따로 실어 둘 중 하나라도 가리면 누출로 보면, 재처리 뒤 이번 계산이 늦어진 이름이 뷰에서는
        저장된 이른 회차로 열려 있는데 요약만 그 사이 구간에서 다시 가려진다(과차단 — 기존 요약 재생성·폐기).
        """
        rows = effective_policy_rows(self._policy_rows(anime_id), self.repository.name_policy_rows(anime_id))
        return NameExposurePolicyTable.from_rows(rows)

    def _roster(self, anime_id: int) -> tuple[RosterEntry, ...]:
        """로스터 확보 — **진입점 자동 유도 체인**(KO→romaji→english).

        운영자 등록 문자열을 진입점으로 재사용하지 않는다(진입점은 운영자 입력 항목이 아니다).
        후보는 수집된 작품 타이틀에서 나오고, 각 후보는 어댑터의 기구현 체인(접미 변형·정체 2검사·
        위임 union·우아한 강등)을 그대로 탄다. **첫 해소 후보를 채택**하고 나머지는 조회하지 않는다
        (불필요한 외부 호출 0). 전 후보 실패 = 빈 로스터 → 음차 유지 + 수기 사전 강등(경로).

        유도 기록은 여기서 쓰지 않고 보류했다가 `run` 경로가 flush한다 — `exists`(완결도 판정)가
        저장소를 변이하지 않게 하기 위해서다.
        """
        if anime_id in self._roster_cache:
            return self._roster_cache[anime_id]
        titles = self.repository.anime_titles(anime_id)
        entries: tuple[RosterEntry, ...] = ()
        attempted: list[str] = []
        resolution: RosterResolution | None = None
        for candidate in entrypoint_candidates(titles):
            attempted.append(candidate.field)
            result = self.roster_source.fetch_roster(anime_id, candidate.value)
            if not result.resolved:
                continue
            entries = result.entries
            resolution = RosterResolution(
                resolved=True,
                candidate_field=candidate.field,
                entrypoint=candidate.value,
                document_title=result.source_title,
                attempted=tuple(attempted),
            )
            break
        self._roster_cache[anime_id] = entries
        # 실패도 기록한다 — "후보가 없었는지 / 있었는데 문서가 안 나왔는지"가 수기 강등 진단의 갈림길.
        self._resolution_cache[anime_id] = resolution or RosterResolution(
            resolved=False, attempted=tuple(attempted)
        )
        return entries

    def _glossary_input_hash(self, anime_id: int) -> str:
        """글로서리가 소비한 **표기 원천 내용**의 완결도 마커 — 로스터·비인물 KO 소스·용어 후보 3성분.

        축을 한 값으로 접지 않고 구분자로 이어 붙인다(`_split_glossary_marker`가 되쪼갠다): 로스터
        공집합에서는 로스터 축 판정을 보류해야 하는데(일시 실패 재진입 = 표기 강등, 파괴 방향) 단일
        해시면 그 보류가 나머지 축까지 함께 삼킨다 — 로스터 없는 작품이 바로 수기 사전의 주 사용처라
 그 조합에서 등재가 영영 재실행을 발화하지 못한다.

        레거시(구분자 없는 단일 값·2축 형태)는 결손 축을 "미지"로 본다 — 판정이 종전 의미론을 그대로
        유지하고, 강등 방향 재실행을 만들지 않는다.
        """
        return _MARKER_SEPARATOR.join(
            (
                self._roster_hash(anime_id),
                self._term_source_hash(anime_id),
                self._term_candidate_hash(anime_id),
                self._cast_axis_hash(anime_id),
                self._rules_axis_hash(anime_id),
            )
        )

    def _rules_axis_hash(self, anime_id: int) -> str:
        """규칙·레지스트리 축 — 인물 표기 규칙 판 + 병합 간선 + 이름 분류.

        셋 다 모델 입력이 아니다(표기를 정하는 결정적 규칙과 누가 누구인가의 기록). 이 축만 움직인
        재진입은 저장된 LLM 표기를 재사용한다.
        """
        entities = self.repository.entity_names(anime_id)
        return input_hash(
            {
                "rules": glossary_mod.GLOSSARY_RULES_VERSION,
                "edges": sorted(
                    [e.entity_id, e.person_id] for e in entities if e.person_id != e.entity_id
                ),
                "classes": sorted([e.entity_id, e.name_class] for e in entities if e.name_class),
            }
        )

    def _glossary_reuse(self, anime_id: int, stored) -> dict | None:
        """저장 LLM 표기 재사용 지도 — 모델 입력 축(로스터·사전·용어 후보)이 그대로인 재진입에서만.

        출연 축·규칙·레지스트리 축만 움직였으면 같은 용어를 다시 부를 이유가 없다(표기가 흔들려 무관한
        뷰까지 재물질화된다). 저장 마커가 없으면(최초 산출) 재사용하지 않는다.
        """
        roster_hash, term_hash, candidate_hash, _cast, _rules = _split_glossary_marker(
            self.repository.glossary_input_hash(anime_id)
        )
        if roster_hash is None or term_hash is None or candidate_hash is None:
            return None
        if (
            (self._roster(anime_id) and roster_hash != self._roster_hash(anime_id))
            or term_hash != self._term_source_hash(anime_id)
            or candidate_hash != self._term_candidate_hash(anime_id)
        ):
            return None
        return {row.entity_id: row for row in stored}

    def _cast_axis_hash(self, anime_id: int) -> str:
        """출연 축 — 행이 아니라 **게이트 산출(발동 + 처분 벡터)**을 해시한다.

        처분은 출연 행만의 함수가 아니다: 레지스트리 쪽 변화(민팅 증가·병합)만으로도 대조율이
        임계를 넘나들어 발동이 뒤집히고 개별 처분이 넘어간다(본명 강등 = 인물 행 회수 필요 /
        별칭 신설 = 용어 행 필요). 행 내용을 해시하면 그 전이가 안 잡혀 글로서리만 옛 처분에
        남는다. 임계값(`cast_match_ratio_min`) 자체의 변경은 이 축 밖이다 — 설정만 바꾼 경우의
        반영은 어드민 전면 재처리 명령 경로다(모델 교체와 같은 축).
        """
        gate = self._cast_gate(anime_id)
        dispositions = sorted(
            (entity_id, person_disposition(entity_id, gate)) for entity_id in gate.confident_ids
        )
        matched = sorted(
            (entity_id, m.kind, m.spoiler, m.member.entity_ref, m.member.role)
            for entity_id, m in gate.matched.items()
        )
        return input_hash(
            {
                "active": gate.active,
                "dispositions": [list(d) for d in dispositions],
                "matched": [list(m) for m in matched],
            }
        )

    def _roster_hash(self, anime_id: int) -> str:
        """로스터 내용 축 — 3단 매칭 1순위(정확 원어 키)의 유일한 원천.

        진입점 유도가 다른 문서를 잡으면 같은 엔티티라도 표기가 달라진다. 엔티티 집합 변화는 커버리지
        판정이 이미 잡으므로 여기 넣지 않는다(축 중복 회피).
        """
        roster = sorted(
            (e.display_ko, tuple(e.original_readings), tuple(e.aliases))
            for e in self._roster(anime_id)
        )
        return input_hash({"roster": [list(item) for item in roster]})

    def _term_source_hash(self, anime_id: int) -> str:
        """비인물 KO 소스 축(수기 사전·ko.wikipedia 정확 키) — 잡 **밖에서** 바뀌는 입력.

        어드민이 사전을 등재·교정해도 이 축이 안 움직이면 `exists`가 완결로 보고 건너뛰어 등재가
        다음 잡에서 아무 일도 일으키지 않는다(등록 채널이 무증상 무효). delta·로스터 어느 축도 이
        변화를 대신 잡아주지 못한다.
        """
        ko_wiki, manual = self.repository.term_ko_sources(anime_id)
        return input_hash(
            {"term_ko_wiki": sorted(ko_wiki.items()), "term_manual": sorted(manual.items())}
        )

    def _term_candidate_hash(self, anime_id: int) -> str:
        """용어 후보 집합 축 — 승격 대상이 바뀌면 재진입한다.

        엔티티 축(커버리지)·사전 축(잡 밖 입력) 어느 쪽도 이 변화를 대신 잡지 못한다: 지명·설정어는
        이후 엔티티로 민팅되지 않으므로 신규 회차가 새 용어만 들여오면 두 축 모두 정지 상태다.
        """
        deltas = self.repository.active_deltas(anime_id)
        entities = self.repository.entity_names(anime_id)
        return input_hash(
            {"terms": sorted(c.surface_en for c in self._term_candidates(anime_id, deltas, entities))}
        )

    def _recap_outcomes(
        self, anime_id: int, deltas: Sequence[DeltaRecord], policy: NameExposurePolicyTable
    ) -> list[summary_mod.SummaryOutcome]:
        outcomes: list[summary_mod.SummaryOutcome] = []
        for start, end, group in self._recap_windows(anime_id):
            outcomes.append(
                summary_mod.build_recap(
                    anime_id=anime_id,
                    unit_id=f"window:{start}-{end}",
                    unit_deltas=group,
                    boundary_n=end,  # 창 끝 = 다 본 시점(off-by-one 없음)
                    llm=self.summary_llm,
                    name_policy=policy,
                )
            )
        return outcomes

    def _recap_windows(self, anime_id: int) -> list[tuple[int, int, list[DeltaRecord]]]:
        """완결된 K화 고정 창만 산출('유닛을 다 본 시점에만 노출' — 미완결 프런티어 창 제외).

        창 [w_start, w_end] 은 최신 캐논 회차가 w_end 이상일 때 완결(내용 안정 — 이후 회차가 과거 창을
        바꾸지 않아 recap 임베딩 스테일 없음). 회차 번호 기준(delta 개수 아님), 1화 앵커.

        ⚠️ **결정론 수집 delta는 시청 진행 증거가 아니다**. 곡 자산 유래 delta(provenance
        `collected`)는 회차를 수집하지 않아도 카탈로그 표만으로 깔린다 — 그 좌표를 "다 본 시점"으로
        읽으면 1화만 수집한 잡에서 창이 1156화까지 열려 **미시청 구간 recap이 생성된다**(실측 37건 +
        LLM 콜 낭비: "window:25-36 = RUN! RUN! RUN!이 ED다"). 창 모수와 창 내용 양쪽에서 뺀다:
        모수만 빼면 수집 delta 하나로도 창이 서고 그 창의 내용이 곡 한 줄뿐인 빈 recap이 된다.
        """
        canon = [
            d
            for d in self.repository.active_deltas(anime_id)
            if d.is_canon and d.active and d.provenance != PROVENANCE_COLLECTED
        ]
        if not canon:
            return []
        window = self.process_config.recap_window_k
        max_n = max(d.max_episode_touched for d in canon)
        windows: list[tuple[int, int, list[DeltaRecord]]] = []
        w_start = 1
        while w_start <= max_n:
            w_end = w_start + window - 1
            if max_n >= w_end:  # 창 완결(다 본 시점 지남)
                group = [d for d in canon if w_start <= d.max_episode_touched <= w_end]
                if group:
                    windows.append((w_start, w_end, group))
            w_start += window
        return windows

    def _embed_model(self, ctx: NodeContext) -> str:
        """임베딩 모델 = 잡 설정 주입(코드 기본값 금지). 결손이면 명시 실패."""
        model = ctx.config.models.get(EMBED_MODEL_ROLE)
        if not model:
            msg = "임베딩 모델 배정 결손(잡 설정 주입 필수 — 코드 기본값 금지)"
            raise ValueError(msg)
        return model

    @staticmethod
    def _unit(kind: UnitKind, anime_id: int) -> Unit:
        return Unit(
            node=NODE_ID,
            key=unit_key(NODE_ID, kind.value, anime=anime_id),
            coords={"kind": kind.value, "anime": anime_id},
        )


def _mark_inactive_cast_gate(anime_id: int, cast_gate, ctx: NodeContext) -> None:
    """목록은 있는데 대조율이 임계 미만 — 게이트가 꺼진 채 종전 동작으로 진행 중이라는 사실은 사람이
    봐야 한다(목록 부실 또는 민팅 표면 이상 — 어느 쪽이든 조사 대상)."""
    if cast_gate.confident_total and not cast_gate.active and cast_gate.match_ratio < 1.0:
        ctx.observer.mark(
            MarkerKind.ISOLATION,
            subject=f"process:cast-gate:{anime_id}",
            detail=(
                f"출연 대조율 {cast_gate.match_ratio:.2f} < 임계 — 표출 게이트 비활성"
                f"(확신 인물 {cast_gate.confident_total})"
            ),
        )


def _person_display_map(stored, person, cast_canon) -> dict[str, str]:
    """용어 주입·사후 강제가 함께 보는 인물 정본 맵 — **이번 잡이 끝났을 때 저장돼 있을 인물 표기**.

    수기 교정(manual) 저장 행이 먼저다 — 종전에 이번 런 산출이 저장분을 덮던 동안 어드민이 교정한 인물
    표기가 용어 축에서 조용히 되돌아갔다. 그 밖의 행은 실제로 저장될 이번 런 산출이 이긴다: 기계 산출
    저장 행은 이번 런이 덮어쓰므로, 저장분을 정본으로 두면 같은 잡에서 용어 행이 곧 사라질 옛 표기로
    검사돼 옳은 번역이 비워지거나 옛 표기로 박힌다(결정적 매칭이 인물을 LLM 음차에서 로스터 표기로
    옮기는 첫 잡에서 그대로 일어난다). 이번 런에 표기가 없는 인물(일시 실패·미확보)만 저장분이 채운다.

    철회된 인물 표면과 **수기 교정 행의 표면**에는 이번 산출을 세우지 않는다. 표기를 비운 수기 교정
    행도 「이 인물은 표기를 두지 않는다」는 사람 판정이라, 쓰기 루프가 그 행을 지키는 동안 이번 산출이
    정본으로 서면 어드민이 물린 철자가 용어 주입·사후 강제로 되살아난다.

    대표가 아닌 이름 표면(행 없음)도 합류한다 — 행은 인물당 하나뿐이라, 짧은 이름만 남으면
    복합 용어의 정본 강제가 약해진다(실측: 행이 「Sukuna」라 「양면 스쿠나의 수육」이 통과했다).
    """
    stored_by_id = {row.entity_id: row for row in stored}
    display = {
        row.surface_en: row.display_ko
        for row in stored
        if row.is_person
        and row.display_ko
        and not row.is_withdrawn
        and row.provenance is glossary_mod.Provenance.MANUAL
    }
    blocked = {
        row.surface_en
        for row in stored
        if row.is_person and (row.is_withdrawn or row.provenance is glossary_mod.Provenance.MANUAL)
    }
    fresh = {
        e.surface_en: e.display_ko
        for e in person
        if e.display_ko and _will_persist(e, stored_by_id.get(e.entity_id))
    }
    for surface, value in {**fresh, **cast_canon}.items():
        if surface not in blocked:
            display.setdefault(surface, value)
    for row in stored:
        if row.is_person and row.display_ko and not row.is_withdrawn:
            display.setdefault(row.surface_en, row.display_ko)
    return display


def _will_persist(entry, previous) -> bool:
    """이번 산출이 실제로 저장되는가 — 쓰기 루프의 건너뛰기 규칙과 같은 판정(수렴 정본 지도가 쓴다)."""
    if previous is None:
        return True
    if previous.is_withdrawn:
        return False
    manual = previous.provenance is glossary_mod.Provenance.MANUAL
    if manual and not glossary_mod.overrides_manual_protection(entry):
        return False
    return not (entry.transient and previous.display_ko)


def _term_reveals(glossary_entries) -> dict[str, int]:
    """용어 행의 등장 회차 — 이름 정책의 로스터 근거 축 입력({EN 표면 → 회차}, 철회분 제외).

    엔티티 행은 이 축이 아니다(그쪽은 `entity_names`의 reveal이 권위). 회차 없는 용어 행(0168 이전
    등재분)은 근거가 아니다 — 다음 재산출이 채운다.
    """
    return {
        e.surface_en: e.first_episode
        for e in glossary_entries
        if not e.is_person and e.first_episode is not None and not e.is_withdrawn
    }


def _character_kind_surfaces(entities: Sequence[EntityName]) -> frozenset[str]:
    """인물 종류로 민팅된 표면 전부(집단·서술 분류 포함) — 용어 후보·회수의 인물 토큰 모수."""
    return frozenset(
        e.surface_en for e in entities if e.is_person or e.name_class in NON_PERSON_CLASSES
    )


def _spoiler_linked(roster_display: str, short_display: str | None, cast_match) -> bool:
    """짧은 이름에서 로스터 전체 이름으로 공개 회차를 물려주면 안 되는가 — 전체 이름이 **정체 별칭**이다.

    출연 목록이 스포일러로 표시한 이름(「Levi Ackerman」·「Zeke Yeager」)의 성은 공개 시점을 따로 갖는다 —
    짧은 이름 「Levi」가 4화에 불렸다고 「리바이 아커만」이 4화에 공개된 것은 아니다. 판정은 한국어 전체
    표기와 정체 별칭 전체 이름의 발음 대조다(`glossary.member_spoiler_names` — 공개 이름에 없는 토막을
    가진 별칭만). 로스터 병기의 철자(「Ackermann」)·문자(가나)와 무관하게 같은 답이 나온다. 짧은 표기가
    전체 표기와 같으면(줄지 않았으면) 물려줄 것이 없다.
    """
    if cast_match is None or not short_display or short_display == roster_display:
        return False
    return any(
        matches_phonetically(roster_display, name)
        for name in glossary_mod.member_spoiler_names(cast_match.member)
    )


def _epithet_reveals(roster, registry_entries, reveal_by_ko: dict[str, int], cast_gate) -> dict[str, int]:
    """「수식어의 몸통」 로스터 표시명 → 몸통 인물의 공개 회차(정규화 이름 키 → 회차). 결정적.

    한국어 위키 명단은 이명을 병기 없이 싣는다(「단두대의 아우라」·「전지의 슐라흐트」). 원어가 없어 자막·
    레지스트리·줄거리 어느 축과도 대조되지 않고, 글로서리 연결도 몸통(「아우라」)에만 붙는다 — 발음 대조가
    번역된 수식어 때문에 전체 표기를 기각한다. 그래서 그 행은 영원히 전 회차 가림으로 남아, 원천이
    「Aura the Guillotine」이라 불러도 한국어 뷰에서만 [???]가 된다(운영 프리렌). 짧은 이름의 공개 회차를
    전체 이름에 물려주는 기존 연결(「리바이」→「리바이 아커만」)을 이 꼴까지 넓힌다.

    몸통은 **레지스트리 인물** 글로서리 행(`registry_entries` — 호출자가 레지스트리 엔티티 행만 넘긴다)의
    한국어 표기와 같아야 한다 — 용어 몸통(「시조의 거인」의 「거인」)으로는 잇지 않는다. 전체 표기가 출연
    목록의 **정체 별칭**이면 잇지 않는다(`_spoiler_linked` — 몸통 이름이 불렸다고 정체를 드러내는 이명까지
    공개된 것은 아니다). 이미 공개 회차가 있는 표기는 그대로다.
    """
    persons = {
        normalize_name_key(e.display_ko): e
        for e in registry_entries
        if e.is_person and e.display_ko and not e.is_withdrawn
    }
    out: dict[str, int] = {}
    for entry in roster:
        head, sep, body = entry.display_ko.rpartition(" ")
        if not sep or not head.endswith("의") or len(body) < 2:
            continue
        key = normalize_name_key(entry.display_ko)
        body_key = normalize_name_key(body)
        person = persons.get(body_key)
        reveal = reveal_by_ko.get(body_key)
        if key in reveal_by_ko or person is None or reveal is None:
            continue
        if _spoiler_linked(entry.display_ko, body, cast_gate.match_of(person.entity_id)):
            continue
        out[key] = reveal
    return out


def _registry_person_ko(glossary_entries, registry_entity_ids) -> list[str]:
    """sentinel 억제 축의 모수 — **레지스트리 인물 행**의 KO 표기만(철회 제외).

    글로서리 표에는 인물 아닌 행 4계열(용어·별칭 용어·스윕·수기 사전)이 함께 산다. 전 행의
    display를 억제 축에 넣으면 로스터 이름과 우연히 같은 용어 표기 하나가 그 이름의 sentinel 행
    (전 회차 마스킹 유지)을 통째로 지운다 — 노출 근거 없는 이름이 마스킹 없이 나가는 방향
    (게이팅 회귀). 철회 행도 뺀다 — 무른 등재는 억제 근거가 아니다.

    인물 행이어도 **레지스트리 밖이면 뺀다** — 출연 승격 행은 추출이 민팅하지 않은 인물이라
    「같은 인물의 레지스트리 행이 권위로 남는다」는 억제의 전제가 성립하지 않는다. 넣으면 그
    표기와 같은 로스터 이름의 sentinel 행이 사라져, 정책 행이 하나도 없는 이름이 전 경계에서
    마스킹 없이 나간다(같은 게이팅 회귀 — 억제는 권위 행이 실재할 때만 정당하다).
    """
    return [
        e.display_ko
        for e in glossary_entries
        if e.is_person
        and e.display_ko
        and not e.is_withdrawn
        and e.entity_id in registry_entity_ids
    ]


def _work_label(titles: AnimeTitles | None) -> str:
    """용어 번역에 실을 작품 표시명 — 한국어 제목 + (다르면) 원제 병기. 미확보면 빈 문자열.

    한국어를 앞에 두는 이유는 찾는 것이 **공식 한국어 표기 관례**이기 때문이고, 원제를 병기하는 이유는
    같은 한국어 제목을 쓰는 다른 작품과 갈리기 때문이다. 둘 다 없으면 비워서 호출부가 「미상」으로
    채우게 둔다 — 없는 작품명을 지어 주면 모델이 엉뚱한 작품의 표기 관례를 가져온다.
    """
    if titles is None:
        return ""
    ko = (titles.title_ko or "").strip()
    original = (titles.title_english or titles.title_romaji or "").strip()
    if ko and original and ko != original:
        return f"{ko}({original})"
    return ko or original
