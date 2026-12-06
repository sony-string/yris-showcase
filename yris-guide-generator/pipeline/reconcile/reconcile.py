"""결정적 정합 — 보수 병합·정리→reveal 하향(lower-only)·가면↔본명 하향 제외·의심 surface.

**순수 함수**(DB 무접근): 엔티티·이름·자막 reveal 근거를 받아 병합·하향·의심 액션을 산출한다.
노드가 이 결과를 레지스트리 상태에 반영하고 의심 신호를 어드민 큐에 낸다(산출).

**내부 순서(코드 강제 — 되돌림 불가)**:
  1. **정리(coref)**: 격리 ID를 확신 엔티티로 보수 병합 — **단일 후보일 때만**(애매하면 미병합 +
     의심 surface). 재추출로 흔들린 중복/오배선의 수렴(멱등·보수적). 병합은 원천을 지우지 않는
     간선(`entity.merged_into`)이다 — 원천 사실이 가리키는 id가 고아가 되지 않는다.
  2. **이름 reveal 하향(lower-only)**: 자막 근거로 이름 노출 시작 회차를 앞당긴다 — **유일-후보
     매칭만**(성씨 단독 토큰의 동성 가족 오하향 차단). **가면↔본명 하향 제외**(본명을 앞당기면
     조기 누설 — 미래 본명 미노출). 하향은 되돌림 불가라 반드시 **정리 뒤에**(순서 강제).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import TYPE_CHECKING

from registry.entity import display_name_key
from registry.identity import EMPTY_IDENTITY, IdentityMap, identity_from_edges

if TYPE_CHECKING:
    from collections.abc import Sequence

    from registry.entity import EntityName, EntityRecord


@dataclass(frozen=True)
class RevealEvidence:
    """이름 등장 증거 — 그 표면이 어느 회차 원문에 이미 쓰였나(교정 근거, 선행 입력).

    두 갈래가 같은 형태로 들어온다: 자막 derive의 **이름 표면 필드**(서술문 아님)와 회차별 줄거리
    산문의 **결정적 표면 스캔**. 원문이 이미 쓴 호칭은 스포일러가 아니므로 둘 다 하향 근거다.
    """

    token: str
    reveal_episode: int


@dataclass(frozen=True)
class SurfaceLink:
    """다른 스크립트 표면 ↔ 레지스트리 표시명 연결(교차 스크립트 하향의 유일한 축).

    자막이 낸 표면은 일본어·한국어인데 레지스트리 표시명은 영어라, 정규화만으로는 두 문자열이 영원히
    만나지 않는다 — 스크립트가 다르면 접힘도 대소문자도 좁혀 주지 못한다. 그래서 「이 KO/JA 표면은 이
    엔티티의 이 표시명이다」라는 대응을 밖에서 받아 하향 판정에 태운다. 대응의 원천은 글로서리가
    산출한 KO 표기(레지스트리 엔티티↔KO 이름 매칭 결과)와 로스터 병기다.

    `display_name`을 함께 싣는 이유: 링크가 엔티티만 가리키면 그 엔티티의 **모든** 이름 행이 함께
    내려가 별명·이칭까지 조기 노출된다. 하향 대상을 표시명 한 행으로 못 박아 완전 표시명 일치 경로와
    같은 폭을 유지한다.
    """

    surface: str
    entity_id: str
    display_name: str


@dataclass(frozen=True)
class MergeAction:
    """병합 간선 — 원천을 대상으로 접는다(`entity.merged_into`). 원천 행·이름 행은 지우지 않는다.

    격리 엔티티의 보수 병합(coref 정리 — 단일 후보만, `reconcile_iso`)과 출연 목록 기반 자동 병합
    (`reconcile_cast` — `pipeline.reconcile.join`)이 같은 모양으로 나간다.
    """

    source: str
    target: str
    origin: str = "reconcile_iso"


@dataclass(frozen=True)
class RevealDown:
    """이름 reveal 하향(lower-only) — 노출 시작 회차를 앞당김."""

    entity_id: str
    display_name: str
    old_reveal: int
    new_reveal: int  # < old_reveal(하향만)


@dataclass(frozen=True)
class Suspicion:
    """의심 surface — 어드민 큐 신호(회귀 가시화, 가드)."""

    subject: str  # entity_id 또는 토큰
    reason: str  # ambiguous_merge|floating_reference|surname_family|mask_reveal_blocked


@dataclass(frozen=True)
class ReconcileResult:
    """정합 산출 — 병합·하향·의심(노드가 반영·신호)."""

    merges: tuple[MergeAction, ...] = field(default_factory=tuple)
    reveal_downs: tuple[RevealDown, ...] = field(default_factory=tuple)
    suspicions: tuple[Suspicion, ...] = field(default_factory=tuple)


def _norm(text: str) -> str:
    # 표시명 대조의 단일 정규 키(registry.entity.display_name_key) — 병합 매칭(_cleanup)과 추출
    # 스냅샷의 이름 묶음이 **동일 키**를 공유해야 NFC/NFD·대소문자 변이 표시명에서도 병합·하향 매칭이
    # 일치한다.
    return display_name_key(text)


def _tokens(text: str) -> set[str]:
    return set(_norm(text).split())


def reconcile(
    *,
    entities: Sequence[EntityRecord],
    names: Sequence[EntityName],
    reveal_evidence: Sequence[RevealEvidence] = (),
    surface_links: Sequence[SurfaceLink] = (),
    identity: IdentityMap = EMPTY_IDENTITY,
    joins: Sequence[MergeAction] = (),
    locked: frozenset[str] = frozenset(),
) -> ReconcileResult:
    """정합 실행 — 정리(병합 간선) → reveal 하향(lower-only) 순서 고정(~15).

    `identity` = 이미 저장된 병합 간선(대표 id 지도). `joins` = 출연 목록 기반 자동 병합 간선(노드가
    `pipeline.reconcile.join`으로 산출). 하향의 동명이인 판정은 이번 실행의 간선까지 반영한 대표 id로
    센다 — 같은 사람의 두 엔티티가 같은 이름을 들고 있으면 애매가 아니다. 그래서 여기로 오는 간선은
    **저장소가 받아 줄 것**만이어야 한다(잠금 행은 호출자가 걸러 `joins`에 싣지 않고, 격리 병합은
    `locked`로 건너뛴다) — 거절될 간선이 계산에 남으면 어드민이 떼어 놓은 두 엔티티가 여기서만 한
    사람으로 읽혀 엉뚱한 병합·하향이 나온다.
    """
    names_by_entity: dict[str, list[EntityName]] = {}
    for n in names:
        names_by_entity.setdefault(n.entity_id, []).append(n)

    # ── 1. 정리(coref 보수 병합 간선) — 단일 후보만 ─────────────────
    # 자동 병합을 먼저 반영한 대표 id로 격리 후보를 센다 — 같은 사람의 두 엔티티가 같은 이름을 들고
    # 있을 때 격리 id가 애매 처리되지 않게.
    joined = identity_from_edges({**identity.roots, **{j.source: j.target for j in joins}})
    iso_merges, merge_suspicions = _cleanup(entities, names_by_entity, joined, locked)
    merges = [*joins, *iso_merges]
    after = identity_from_edges({**joined.roots, **{m.source: m.target for m in iso_merges}})

    # ── 2. 이름 reveal 하향 — 병합 반영 대표 id 기준(순서 강제) ────
    downs, reveal_suspicions = _reveal_down(entities, names, reveal_evidence, surface_links, after)

    return ReconcileResult(
        merges=tuple(merges),
        reveal_downs=tuple(downs),
        suspicions=tuple(merge_suspicions + reveal_suspicions),
    )


def _cleanup(
    entities: Sequence[EntityRecord],
    names_by_entity: dict[str, list[EntityName]],
    identity: IdentityMap = EMPTY_IDENTITY,
    locked: frozenset[str] = frozenset(),
) -> tuple[list[MergeAction], list[Suspicion]]:
    """격리 ID를 확신 엔티티로 보수 병합 — 정규화 이름·종류 일치 확신 **대표**가 정확히 1개일 때만.

    후보는 대표 id 단위다: 병합된 원천의 이름도 대표의 이름으로 센다(원천을 따로 세면 같은 사람이
    후보 둘로 보여 애매 처리된다). 이미 간선이 있는 격리 id는 다시 제안하지 않는다 — 다만 레인 불일치
    의심은 매 실행 다시 낸다(의심 큐는 실행마다 통째로 교체된다).
    """
    records = {e.entity_id: e for e in entities}
    group_norms: dict[str, set[str]] = {}
    for eid, rows in names_by_entity.items():
        root = identity.canonical(eid)
        group_norms.setdefault(root, set()).update(_norm(n.display_name) for n in rows)
    confident_roots = [
        e for e in entities if not e.isolated and not identity.is_redirected(e.entity_id)
    ]
    merges: list[MergeAction] = []
    suspicions: list[Suspicion] = []
    for iso in (e for e in entities if e.isolated):
        if iso.entity_id in locked:
            continue  # 어드민이 되돌린 병합 — 다시 제안하지 않는다(저장소도 거절한다).
        if identity.is_redirected(iso.entity_id):
            target = records.get(identity.canonical(iso.entity_id))
            if target is not None and _lane_mismatch(iso, target):
                suspicions.append(Suspicion(subject=iso.entity_id, reason="filler_misclassification"))
            continue
        iso_norms = {_norm(n.display_name) for n in names_by_entity.get(iso.entity_id, [])}
        candidates = [
            c
            for c in confident_roots
            if c.kind is iso.kind and iso_norms & group_norms.get(c.entity_id, set())
        ]
        if len(candidates) == 1:
            target = candidates[0]
            merges.append(MergeAction(source=iso.entity_id, target=target.entity_id))
            if _lane_mismatch(iso, target):
                # 레인 불일치 병합(캐논 회차의 필러 표면 동명 등) — 필러 분류 오류 의심(line 437).
                suspicions.append(Suspicion(subject=iso.entity_id, reason="filler_misclassification"))
        elif len(candidates) > 1:
            suspicions.append(Suspicion(subject=iso.entity_id, reason="ambiguous_merge"))
        else:
            suspicions.append(Suspicion(subject=iso.entity_id, reason="floating_reference"))
    return merges, suspicions


def _lane_mismatch(source: EntityRecord, target: EntityRecord) -> bool:
    return source.origin_lane is not target.origin_lane or (
        source.origin_filler_arc_id != target.origin_filler_arc_id
    )


def _reveal_down(
    entities: Sequence[EntityRecord],
    names: Sequence[EntityName],
    reveal_evidence: Sequence[RevealEvidence],
    surface_links: Sequence[SurfaceLink] = (),
    identity: IdentityMap = EMPTY_IDENTITY,
) -> tuple[list[RevealDown], list[Suspicion]]:
    """등장 증거로 이름 reveal 하향 — **완전 표시명 유일 매칭만**·가면↔본명 제외·lower-only.

    하향 발동 = 근거 토큰이 어느 표시명과 **정규화 완전 일치**하고 그 매칭이 유일 엔티티일 때만.
    성분 토큰(성씨·이름 단독)은 유일 엔티티를 가리켜도 **하향 금지** — 완전 이름 전체를 앞당기면
    자막이 밝히지 않은 성-이름 바인딩을 조기 노출한다('완전 이름 유일 매칭만'). 성분 매칭은
    의심 큐로만 라우팅한다.

    완전 일치가 0일 때 **교차 스크립트 연결**을 한 번 더 본다: 자막이 낸 한국어·일본어 표면은 영어
    표시명과 정규화로는 절대 만나지 않아, 연결이 없으면 그 축의 하향이 구조적으로 전부 불발이다.
    연결은 표시명 한 행을 지목하므로 하향 폭은 완전 일치 경로와 같고, 유일 엔티티 조건도 같다.
    """
    downs: list[RevealDown] = []
    suspicions: list[Suspicion] = []
    links_by_surface: dict[str, list[SurfaceLink]] = {}
    for link in surface_links:
        links_by_surface.setdefault(_norm(link.surface), []).append(link)

    for ev in reveal_evidence:
        token_norm = _norm(ev.token)
        # 완전 표시명 일치(정규화)만 하향 후보 — 성분 부분일치는 후보 아님.
        full_matches = [n for n in names if _norm(n.display_name) == token_norm]
        # 동명이인 판정은 대표 id로 센다 — 병합된 두 엔티티가 같은 이름을 들고 있는 것은 한 사람이다.
        # 하향 자체는 각 물리 행에 걸린다(행마다 제 공개 회차가 있다).
        full_entities = {identity.canonical(n.entity_id) for n in full_matches}
        if len(full_entities) == 1:
            # 대표가 그 이름을 들고 있으면 대표 행만 내린다 — 병합된 원천의 같은 이름 행은 이름 정책에서
            # 대표 행에 가려진다(원천 행을 따로 내리면 가려질 행만 움직인다).
            owned = [n for n in full_matches if not identity.is_redirected(n.entity_id)]
            _apply_down(owned or full_matches, ev, downs, suspicions)
            continue
        if len(full_entities) > 1:
            # 완전 동명이인(같은 표시명 복수 엔티티) — 애매, 하향 금지 + 의심.
            suspicions.append(Suspicion(subject=ev.token, reason="ambiguous_name"))
            continue
        linked = links_by_surface.get(token_norm, ())
        if linked:
            targets = {(link.entity_id, _norm(link.display_name)) for link in linked}
            if len({identity.canonical(entity_id) for entity_id, _ in targets}) > 1:
                # 같은 표면이 여러 엔티티로 연결됨 — 애매, 하향 금지 + 의심(완전 동명이인과 동형).
                suspicions.append(Suspicion(subject=ev.token, reason="ambiguous_name"))
                continue
            linked_names = [
                n for n in names if (n.entity_id, _norm(n.display_name)) in targets
            ]
            if linked_names:
                _apply_down(linked_names, ev, downs, suspicions)
                continue
        # 완전 매칭 0 — 성분 토큰(성씨·이름 단독)이 표시명 성분에 있으면 의심만(오하향 차단).
        if any(token_norm in _tokens(n.display_name) for n in names):
            suspicions.append(Suspicion(subject=ev.token, reason="surname_family"))
    return downs, suspicions


def _apply_down(
    matches: Sequence[EntityName],
    ev: RevealEvidence,
    downs: list[RevealDown],
    suspicions: list[Suspicion],
) -> None:
    """지목된 이름 행들에 lower-only 하향을 적용한다 — 가면↔본명은 제외하고 의심으로만 낸다."""
    for name in matches:
        if name.is_real_name or name.mask_of is not None:
            # 가면↔본명 하향 제외 — 본명 앞당기면 조기 누설(미래 본명 미노출). 링크 유지.
            suspicions.append(Suspicion(subject=name.entity_id, reason="mask_reveal_blocked"))
            continue
        if ev.reveal_episode < name.reveal_episode:  # lower-only.
            downs.append(
                RevealDown(
                    entity_id=name.entity_id,
                    display_name=name.display_name,
                    old_reveal=name.reveal_episode,
                    new_reveal=ev.reveal_episode,
                )
            )
