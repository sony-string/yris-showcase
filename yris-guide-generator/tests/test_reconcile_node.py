"""정합 노드 통합 — 독립 실행·병합/하향 반영·의심 surface·차단형 verdict.

대상: `pipeline.reconcile.node.ReconcileNode`. 순수 `reconcile` 결과를 레지스트리에 반영하고 의심을
surface 큐에 낸다. reveal 근거(자막 derive)는 주입. LLM 무관여(결정적).
"""

from __future__ import annotations

import unicodedata

from orchestration.nodes import TerminationCharacter
from pipeline.reconcile.node import InMemorySuspicionSink, ReconcileNode
from pipeline.reconcile.reconcile import RevealEvidence
from registry.store import InMemoryRegistryStore

from tests.support.builders import make_spec
from tests.support.extract_builders import entity_name, entity_record, node_context


def _registry_with(*, entities, names) -> InMemoryRegistryStore:
    store = InMemoryRegistryStore()
    for e in entities:
        store.upsert_entity(e)
    for n in names:
        store.upsert_name(n)
    return store


def test_reconcile_node_applies_merge_to_registry() -> None:
    registry = _registry_with(
        entities=[
            entity_record("42:character:reg"),
            entity_record("42:character:iso:d", isolated=True),
        ],
        names=[
            entity_name("42:character:reg", "Reg", 1),
            entity_name("42:character:iso:d", "Reg", 1),
        ],
    )
    sink = InMemorySuspicionSink()
    node = ReconcileNode(registry=registry, evidence=lambda _job: (), suspicions=sink)
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    # 병합은 간선이다 — 격리 행은 남고 대표 id로 풀린다(원천 사실이 가리키는 id가 고아가 되지 않는다).
    assert registry.get_entity("42:character:iso:d") is not None
    assert registry.identity(42).canonical("42:character:iso:d") == "42:character:reg"
    # 두 번째 실행은 같은 간선을 다시 쓰지 않는다(멱등).
    node.run(node.plan(job, None)[0], ctx)
    assert registry.redirects(42) == {"42:character:iso:d": "42:character:reg"}


def test_reconcile_node_merge_preserves_real_name_reveal_flags_and_link() -> None:
    # 게이팅 회귀 방어 — 격리 중복이 본명과 표시명을 공유해도 병합이 본명 메타를 바꾸지 않는다(조기 노출 0).
    registry = _registry_with(
        entities=[
            entity_record("42:character:real"),
            entity_record("42:character:iso:t", isolated=True),
        ],
        names=[
            entity_name(
                "42:character:real", "TrueName", 20,
                is_real_name=True, mask_of="42:character:mask",
            ),
            entity_name("42:character:iso:t", "TrueName", 5),  # 격리분 — 플래그 없음·이른 reveal.
        ],
    )
    node = ReconcileNode(
        registry=registry, evidence=lambda _job: (), suspicions=InMemorySuspicionSink()
    )
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    truename = next(n for n in registry.names_of("42:character:real") if n.display_name == "TrueName")
    assert truename.reveal_episode == 20  # 격리분 reveal=5로 교체 안 됨(boundary N=5 조기 노출 차단).
    assert truename.is_real_name is True
    assert truename.mask_of == "42:character:mask"
    # 격리 행은 간선으로 접히고 그 이름 행은 격리 행에 그대로 남는다(대표의 본명 행에 이관되지 않는다).
    assert registry.identity(42).canonical("42:character:iso:t") == "42:character:real"


def test_reconcile_node_merge_dedups_nfc_nfd_variant_and_preserves_real_name_meta() -> None:
    # 게이팅 회귀 방어(결함1) — 격리 중복이 본명과 **정규화만 같은**(NFC↔NFD) 표시명을 공유해도, 병합이 그
    # 격리분 미마스킹·낮은 reveal 행을 target에 신규 이름 행으로 이관하지 않는다(raw 바이트 dedup 갭
    # 폐쇄 — 정규 키 dedup, macOS/CJK NFD 유입 대비).
    nfc = unicodedata.normalize("NFC", "은하")
    nfd = unicodedata.normalize("NFD", "은하")
    assert nfc != nfd  # raw 바이트로는 서로 다름(정규화해야 동일).
    registry = _registry_with(
        entities=[
            entity_record("42:character:real"),
            entity_record("42:character:iso:h", isolated=True),
        ],
        names=[
            entity_name(
                "42:character:real", nfc, 20, is_real_name=True, mask_of="42:character:mask"
            ),
            entity_name("42:character:iso:h", nfd, 5),  # 정규화-동일 변이·이른 reveal·플래그 없음.
        ],
    )
    node = ReconcileNode(
        registry=registry, evidence=lambda _job: (), suspicions=InMemorySuspicionSink()
    )
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    names = registry.names_of("42:character:real")
    assert not any(n.reveal_episode == 5 for n in names)  # 격리분 reveal=5 신규 행 이관 없음.
    real = next(n for n in names if n.is_real_name)
    assert real.reveal_episode == 20  # 본명 메타 불변.
    assert real.mask_of == "42:character:mask"
    # 격리 행은 간선으로 접히고 그 이름 행은 격리 행에 그대로 남는다(대표의 본명 행에 이관되지 않는다).
    assert registry.identity(42).canonical("42:character:iso:h") == "42:character:real"


def test_reconcile_node_merge_dedups_casefold_variant_display_name() -> None:
    # 게이팅 회귀 방어(결함1) — 대소문자만 다른 표시명(Emma↔emma)도 정규 키 동일로 dedup(신규 행 이관 0).
    registry = _registry_with(
        entities=[
            entity_record("42:character:real"),
            entity_record("42:character:iso:e", isolated=True),
        ],
        names=[
            entity_name(
                "42:character:real", "Emma", 20, is_real_name=True, mask_of="42:character:m"
            ),
            entity_name("42:character:iso:e", "emma", 5),  # casefold 변이·이른 reveal·플래그 없음.
        ],
    )
    node = ReconcileNode(
        registry=registry, evidence=lambda _job: (), suspicions=InMemorySuspicionSink()
    )
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    names = registry.names_of("42:character:real")
    assert not any(n.reveal_episode == 5 for n in names)  # casefold 변이 신규 행 이관 없음.
    assert next(n for n in names if n.is_real_name).reveal_episode == 20
    # 격리 행은 간선으로 접히고 그 이름 행은 격리 행에 그대로 남는다(대표의 본명 행에 이관되지 않는다).
    assert registry.identity(42).canonical("42:character:iso:e") == "42:character:real"


def test_reconcile_node_applies_reveal_down_to_registry() -> None:
    registry = _registry_with(
        entities=[entity_record("42:character:reg")],
        names=[entity_name("42:character:reg", "Reg", 10)],
    )
    node = ReconcileNode(
        registry=registry,
        evidence=lambda _job: [RevealEvidence(token="Reg", reveal_episode=4)],
        suspicions=InMemorySuspicionSink(),
    )
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    names = registry.names_of("42:character:reg")
    assert names[0].reveal_episode == 4  # 하향 반영(10 → 4).


def test_reconcile_node_surfaces_suspicions() -> None:
    registry = _registry_with(
        entities=[entity_record("42:character:iso:g", isolated=True)],
        names=[entity_name("42:character:iso:g", "Ghost", 1)],
    )
    sink = InMemorySuspicionSink()
    node = ReconcileNode(registry=registry, evidence=lambda _job: (), suspicions=sink)
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    assert sink.of_reason("floating_reference")  # 의심 surface 큐 산출.


def test_reconcile_node_verdict_is_blocking() -> None:
    node = ReconcileNode(
        registry=InMemoryRegistryStore(), evidence=lambda _job: (), suspicions=InMemorySuspicionSink()
    )
    verdict = node.verdict(make_spec(anime_id=42))
    assert verdict.character is TerminationCharacter.BLOCKING
    assert verdict.satisfied is True


def test_reconcile_node_plans_single_independent_unit() -> None:
    node = ReconcileNode(
        registry=InMemoryRegistryStore(), evidence=lambda _job: (), suspicions=InMemorySuspicionSink()
    )
    units = node.plan(make_spec(anime_id=42), None)
    assert len(units) == 1  # 작품 단위 정합 1단위(독립 재실행 가능).


# ── 가면↔본명 대응 후보 보고(출연 정체 별칭 — 레지스트리 비변이) ─────────
def _annie_member():
    from pipeline.cast import CastMember

    return CastMember(
        entity_ref="42:character:annie-leonhart",
        name_full="Annie Leonhart",
        role="SUPPORTING",
        alt_spoiler_names=("Female Titan",),
    )


def test_reconcile_node_reports_mask_link_candidates_without_touching_the_registry() -> None:
    """정체 별칭 대조 — 후보를 의심 큐로 보고하되 레지스트리는 변이하지 않는다(스탬프 유보).

    스탬프를 유보한 근거: 하향 제외와의 순서(첫 실행에서 하향이 먼저라 보호가 늦는다)·공개 본명
    동결(과차단)·소비처 alias_of와의 방향 모순·해제 영속 축 부재 — 함께 정해질 때까지 대응은
    관측으로만 흐른다.
    """
    from pipeline.reconcile.node import MASK_LINK_CANDIDATE

    registry = _registry_with(
        entities=[
            entity_record("42:character:annie-leonhart"),
            entity_record("42:character:female-titan"),
        ],
        names=[
            entity_name("42:character:annie-leonhart", "Annie Leonhart", 4),
            entity_name("42:character:female-titan", "Female Titan", 17),
        ],
    )
    sink = InMemorySuspicionSink()
    node = ReconcileNode(
        registry=registry,
        evidence=lambda _job: (),
        suspicions=sink,
        cast=lambda _job: [_annie_member()],
    )
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)

    result = node.run(node.plan(job, None)[0], ctx)

    assert [s.subject for s in sink.of_reason(MASK_LINK_CANDIDATE)] == ["42:character:female-titan"]
    assert result.detail["mask_link_candidates"] == 1
    # 레지스트리 비변이 — 본명 행의 링크 필드는 그대로다(하향 제외 반경이 넓어지지 않는다).
    annie = next(
        n for n in registry.names_of("42:character:annie-leonhart") if n.display_name == "Annie Leonhart"
    )
    assert annie.is_real_name is False
    assert annie.mask_of is None


def test_reconcile_node_rereports_candidates_every_run_to_survive_queue_replacement() -> None:
    """후보는 매 실행 전량 재보고 — 의심 큐가 집합 교체라 신규만 내면 다음 실행이 큐를 비운다."""
    from pipeline.reconcile.node import MASK_LINK_CANDIDATE

    registry = _registry_with(
        entities=[
            entity_record("42:character:annie-leonhart"),
            entity_record("42:character:female-titan"),
        ],
        names=[
            entity_name("42:character:annie-leonhart", "Annie Leonhart", 4),
            entity_name("42:character:female-titan", "Female Titan", 17),
        ],
    )
    sink = InMemorySuspicionSink()
    node = ReconcileNode(
        registry=registry,
        evidence=lambda _job: (),
        suspicions=sink,
        cast=lambda _job: [_annie_member()],
    )
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    node.run(node.plan(job, None)[0], ctx)
    node.run(node.plan(job, None)[0], ctx)  # 교체 후에도 후보가 살아 있어야 한다.
    assert [s.subject for s in sink.of_reason(MASK_LINK_CANDIDATE)] == ["42:character:female-titan"]


def test_reconcile_node_mask_candidates_are_silent_without_a_cast() -> None:
    """출연 목록 미주입(소스 미등록 작품) — 후보 0·의심 큐 불변(종전 동작)."""
    from pipeline.reconcile.node import MASK_LINK_CANDIDATE

    registry = _registry_with(
        entities=[entity_record("42:character:female-titan")],
        names=[entity_name("42:character:female-titan", "Female Titan", 17)],
    )
    sink = InMemorySuspicionSink()
    node = ReconcileNode(registry=registry, evidence=lambda _job: (), suspicions=sink)
    job = make_spec(anime_id=42)
    ctx, _ = node_context(job)
    result = node.run(node.plan(job, None)[0], ctx)
    assert result.detail["mask_link_candidates"] == 0
    assert sink.of_reason(MASK_LINK_CANDIDATE) == []
