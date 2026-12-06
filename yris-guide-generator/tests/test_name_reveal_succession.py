"""공개 회차 기록 × 승인 승계 — 앞당김은 승인을 잇고, 늦춤·다른 바뀜·되돌리기 뒤 자동값은 재승인이다.

대상: `pipeline.store_bridge.SuccessionApplyingViewStore`의 기록 원인 판정표(원어·번역)와 그 재료(원어·번역
노드가 읽은 기록 행·기준값 지문·원어 판정 기억), 번역 「원어 따라 승인」 갈래를 닫는 늦춤 원인. 기판은
`tests/test_fact_apply_assembly.py`의 조립 세계(회차 요약 블록, 경계 1·2 뷰가 모두 「Sukuna」를 싣는다 — 실
LLM 0)다. 어드민 저장은 계약 함수가 하는 일을 인메모리로 흉내 낸다 — 정책 줄에 새 공개 회차·근거 `manual`을
쓰고, 고른 뷰마다 기록 행을 넣는다.

재승인 착지는 지금 규칙(`reapproval_landing`) 그대로다 — 게이트가 깨끗하면 승인 대기(validated)에 선다. 게시
승격은 승인된 판에서만 일어나므로 그동안 게시본은 그대로다.
"""

from __future__ import annotations

from dataclasses import replace
from datetime import UTC, datetime
from types import SimpleNamespace

from contracts.succession import (
    HUMAN_RESOLVED_KINDS,
    ChangeCause,
    SuccessionInput,
    SuccessionOutcome,
    judge_succession,
)
from pipeline.materialize.models import (
    LANG_EN,
    LANG_KO,
    PROV_CORRECTED,
    REVEAL_MASK,
    REVEAL_UNMASK,
    NameRevealPendingRow,
    RebuildPendingRow,
    ViewKey,
)
from pipeline.process.name_policy import BASIS_MANUAL
from pipeline.store_bridge import (
    REBUILD_PENDING_UNATTRIBUTED_CAUSE,
    REVEAL_MASK_CAUSE,
    REVEAL_UNMASK_CAUSE,
    SuccessionApplyingViewStore,
    SuccessionCauses,
)

from tests.support.assembly_support import E2E_ANIME, E2E_ENTITY
from tests.test_fact_apply_assembly import World, _key, _world

T0 = datetime(2026, 10, 27, 9, 0, tzinfo=UTC)
_VIEWS = [(n, lang) for n in (1, 2) for lang in (LANG_EN, LANG_KO)]
_CORRECTION = "Corrected synopsis: Sukuna speaks for episode two."


def _inner(world: World):
    store = world.repo.view_store
    return getattr(store, "inner", store)


def _save(world: World, reveal: int | None, rows, *, basis: str | None = BASIS_MANUAL) -> None:
    """어드민 저장 — 스쿠나 줄 공개 회차 + 고른 뷰마다 기록 행(경계, 언어, 방향, 기준값)."""
    tables = world.assembly.process_repository.tables
    current = tables.name_policy_row(E2E_ANIME, E2E_ENTITY)
    tables.write_name_policy(replace(current, reveal_start=reveal, reveal_basis=basis))
    for boundary, lang, direction, baseline in rows:
        key = _key(boundary, lang)
        _inner(world).name_reveal_rows[(E2E_ANIME, boundary, lang, key.block_type, E2E_ENTITY)] = (
            NameRevealPendingRow(
                key=key, name_key=E2E_ENTITY, direction=direction, baseline_reveal_start=baseline,
                surface_hit=True, change_id=1, recorded_at=T0,
            )
        )


def _approve_all(world: World, status: str = "approved") -> None:
    for n, lang in _VIEWS:
        world.approve(_key(n, lang), status)


def _masked_and_approved(world: World) -> None:
    """스쿠나를 3화까지 가린 판이 승인된 상태 — 앞당김 시나리오의 출발점."""
    _save(world, 3, [(n, lang, REVEAL_MASK, 1) for n, lang in _VIEWS])
    world.incremental()
    assert world.repo.get_view(_key(1)).payload["view"]["synopsisText"].startswith("[???]")
    _approve_all(world)


def _unmask_rows(langs=(LANG_EN, LANG_KO)):
    return [(n, lang, REVEAL_UNMASK, 3) for n in (1, 2) for lang in langs]


def _statuses(world: World) -> dict[tuple[int, str], tuple[str, bool]]:
    out = {}
    for n, lang in _VIEWS:
        row = world.status(_key(n, lang))
        out[(n, lang)] = (row.status, row.is_succession)
    return out


# ── 원인 어휘 ─────────────────────────────────────────────────────────
def test_reveal_unmask_is_a_human_resolved_cause_and_reveal_mask_is_not() -> None:
    assert REVEAL_UNMASK_CAUSE in HUMAN_RESOLVED_KINDS
    assert ChangeCause.from_kind(REVEAL_UNMASK_CAUSE).human_resolved is True
    assert ChangeCause.from_kind(REVEAL_MASK_CAUSE).human_resolved is False


def test_a_reveal_mask_cause_closes_the_follow_the_source_branch_of_a_translation() -> None:
    """원어가 승인 계열이어도 그 번역 뷰 원인에 늦춤이 있으면 원어를 따라 잇지 않는다 — 다른 기계 원인은
    지금처럼 원어를 따른다."""
    def decide(kind: str):
        return judge_succession(
            SuccessionInput(
                prior_status="approved",
                change_causes=(ChangeCause.from_kind(kind),),
                new_signals=frozenset(),
                source_status="approved",
            )
        )

    closed = decide(REVEAL_MASK_CAUSE)
    assert (closed.outcome, closed.result_status) == (SuccessionOutcome.NO_SUCCESSION, "validated")
    followed = decide(REBUILD_PENDING_UNATTRIBUTED_CAUSE)
    assert (followed.outcome, followed.from_source) == (SuccessionOutcome.SUCCEED, True)


# ── 앞당김 — 승인을 잇는다 ─────────────────────────────────────────────
def test_an_earlier_reveal_keeps_the_approval_of_the_rebuilt_views_and_their_translations() -> None:
    """승인·게시 판, 앞당김 행만, 저장 지문이 기준값 지문 가운데 있다 — 새 판 approved(reveal-unmask), 번역도
    승인(케이스 38)."""
    world = _world()
    _masked_and_approved(world)
    _save(world, 1, _unmask_rows())

    world.incremental()

    assert "Sukuna speaks" in world.repo.get_view(_key(1)).payload["view"]["synopsisText"]
    statuses = _statuses(world)
    assert statuses[(1, LANG_EN)] == statuses[(2, LANG_EN)] == ("approved", True)
    assert statuses[(1, LANG_KO)][0] == statuses[(2, LANG_KO)][0] == "approved"
    assert world.pending() == {}


# ── 늦춤 — 재승인 ─────────────────────────────────────────────────────
def test_a_later_reveal_reopens_approval_in_both_languages() -> None:
    """늦춤 행 — 새 판은 재승인 대기, 승계 없음(케이스 39)."""
    world = _world()
    _approve_all(world, "published")
    _save(world, 3, [(n, lang, REVEAL_MASK, 1) for n, lang in _VIEWS])

    world.incremental()

    assert set(_statuses(world).values()) == {("validated", False)}


def test_a_translation_only_later_reveal_needs_reapproval_while_the_source_keeps_approval() -> None:
    """원어는 앞당김으로 승인을 잇고 번역에만 늦춤 행(한국어 표기만 가진 이름의 늦춤) — 번역은 원어를 따라
    잇지 않고 재승인 대기다(PRD SC-10)."""
    world = _world()
    _masked_and_approved(world)
    _save(world, 1, _unmask_rows(langs=(LANG_EN,)) + [(n, LANG_KO, REVEAL_MASK, 3) for n in (1, 2)])

    world.incremental()

    statuses = _statuses(world)
    assert statuses[(1, LANG_EN)] == statuses[(2, LANG_EN)] == ("approved", True)
    assert statuses[(1, LANG_KO)] == statuses[(2, LANG_KO)] == ("validated", False)


# ── 앞당김 + 다른 바뀜 ─────────────────────────────────────────────────
def test_an_earlier_reveal_with_another_change_in_between_releases_approval() -> None:
    """앞당김 행인데 그 사이 다른 바뀜이 끼어 저장 지문이 기준값 지문 가운데 없다 —
    rebuild-pending-unattributed, 승인 풀림(케이스 40)."""
    world = _world()
    _masked_and_approved(world)
    marker = (E2E_ANIME, 1, LANG_EN, _key(1).block_type)
    inner = _inner(world)
    inner.views[marker] = replace(inner.views[marker], input_hash="0" * 64)  # 되돌려도 안 나오는 지문
    _save(world, 1, _unmask_rows())

    world.incremental()

    assert world.status(_key(1)).status == "validated"
    assert world.status(_key(2)).status == "approved"  # 다른 뷰는 그대로 잇는다


# ── 앞당김 + 사실 교정 ─────────────────────────────────────────────────
def test_a_fact_record_made_before_the_earlier_reveal_keeps_approval_in_both_languages() -> None:
    """사실만 반영 기록(예상 지문 = 저장 전 정책) 뒤 앞당김 — 예상 지문이 기준값 지문 가운데 있어 교정 +
    앞당김, 원어·번역 모두 승인 유지(케이스 41)."""
    world = _world()
    _masked_and_approved(world)
    world.correct(2, _CORRECTION)
    world.fact_apply()
    assert world.pending()[_key(2)].cause == PROV_CORRECTED
    _save(world, 1, _unmask_rows())

    world.incremental()

    assert {status for status, _ in _statuses(world).values()} == {"approved"}
    assert "Corrected synopsis" in world.repo.get_view(_key(2)).payload["view"]["synopsisText"]


def test_a_fact_record_made_after_the_earlier_reveal_keeps_approval_of_corrected_and_other_views() -> None:
    """앞당김 저장 → 경계 2만 교정한 사실만 반영 → 증분 잡. 그 잡의 전체 비교가 경계 1에도 원인 없는 기록을
    남기지만 바뀜이 앞당김뿐이라 승인 유지, 경계 2(교정 + 앞당김, 지금 지문 = 예상 지문)도 승인 유지(케이스
    41)."""
    world = _world()
    _masked_and_approved(world)
    _save(world, 1, _unmask_rows())
    world.correct(2, _CORRECTION)
    world.fact_apply()
    records = world.pending()
    assert (records[_key(1)].cause, records[_key(2)].cause) == (None, PROV_CORRECTED)

    world.incremental()

    assert {status for status, _ in _statuses(world).values()} == {"approved"}


# ── 늦춤 + 사실 교정 ───────────────────────────────────────────────────
def test_a_later_reveal_with_a_fact_record_releases_approval() -> None:
    """같은 뷰에 늦춤 행·교정 기록 — reveal-mask, 승인 풀림(케이스 42)."""
    world = _world()
    _approve_all(world)
    world.correct(2, _CORRECTION)
    world.fact_apply()
    _save(world, 3, [(n, lang, REVEAL_MASK, 1) for n, lang in _VIEWS])

    world.incremental()

    assert world.status(_key(2)).status == "validated"
    assert world.status(_key(2, LANG_KO)).status == "validated"


# ── 사람 수정본 대표 ───────────────────────────────────────────────────
def test_a_human_edited_representative_with_rows_only_stacks_a_new_version() -> None:
    """기록 행이 있는 사람 수정본 대표 — 새 판만 쌓이고 대표는 교정본 그대로(케이스 43)."""
    world = _world()
    inner = _inner(world)
    machine = world.repo.get_view(_key(1))
    inner.write_view(replace(machine, payload={**dict(machine.payload), "edited": "사람"}, admin_edited=True))
    world.approve(_key(1))
    _save(world, 3, [(1, LANG_EN, REVEAL_MASK, 1)])

    world.incremental()

    assert world.repo.view_store.stacked.count(_key(1)) == 1
    assert world.repo.get_view(_key(1)).admin_edited is True
    assert world.status(_key(1)).status == "approved"


# ── 되돌리기 뒤 자동값 ─────────────────────────────────────────────────
def test_the_automatic_value_after_a_revert_rebuilds_with_a_machine_cause_and_needs_reapproval() -> None:
    """고정을 되돌린 줄(근거 NULL·값 3 유지) — 다음 잡이 자동값 1을 써 정책 변경 경로로 다시 만들고, 기계
    원인이라 재승인이다(케이스 44 — 케이스 19의 재물질화)."""
    world = _world()
    _masked_and_approved(world)
    _save(world, 3, [], basis=None)  # 자동값 되돌리기 — 값은 그대로, 기록표는 건드리지 않는다

    world.incremental()

    tables = world.assembly.process_repository.tables
    assert tables.name_policy_row(E2E_ANIME, E2E_ENTITY).reveal_start == 1
    assert "Sukuna speaks" in world.repo.get_view(_key(1)).payload["view"]["synopsisText"]
    assert world.status(_key(1)).status == "validated"


# ── 판정표 단위(번역 갈래·읽기 실패) ────────────────────────────────────
_EN = ViewKey(E2E_ANIME, 2, LANG_EN, "episode-summary")
_KO = ViewKey(E2E_ANIME, 2, LANG_KO, "episode-summary")


class _Records:
    """기록 재료 페이크 — 뷰별 행·기준값 지문과 원어 판정 기억."""

    def __init__(self, rows=None, baseline=frozenset(), *, fail: bool = False, card: bool = False) -> None:
        self.rows = rows or {}
        self.baseline = baseline
        self.fail = fail
        self.card = card
        self.verdicts: dict[ViewKey, tuple[str, ...]] = {}

    def reveal_rows(self, key):
        return self.rows.get(key, ())

    def baseline_hashes(self, key, rows):
        if self.fail:
            raise RuntimeError("baseline failed")
        return self.baseline

    def baseline_had_card(self, key, rows):
        return self.card

    def remember_reveal_verdict(self, key, kinds):
        self.verdicts[key] = kinds

    def reveal_verdict(self, key):
        return self.verdicts.get(key)


def _row(key: ViewKey, direction: str) -> NameRevealPendingRow:
    return NameRevealPendingRow(key=key, name_key=E2E_ENTITY, direction=direction, baseline_reveal_start=3)


def _store(*, source=None, translation=None, stored=None, fact=None) -> SuccessionApplyingViewStore:
    hashes = stored or {}
    return SuccessionApplyingViewStore(
        inner=SimpleNamespace(stored_input_hash=hashes.get),
        surface=None,
        prior=lambda _key: None,
        causes=SuccessionCauses,
        clock=lambda: T0,
        pending=lambda key: fact if key == _EN else None,
        prefix_hash=lambda _key: "c",
        reveal_source=source,
        reveal_translation=translation,
    )


def _kinds(store: SuccessionApplyingViewStore, key: ViewKey) -> set[str]:
    return {cause.kind for cause in store._causes_for(key).causes}


def test_a_translation_with_unmask_rows_and_a_source_fact_record_follows_the_source_verdict() -> None:
    """번역 자기 앞당김 행 + 원어 사실 교정 기록 — 원어가 이어받았으면 원인을 더하지 않고, 닫았으면 같은
    원인으로 닫는다(케이스 41의 번역 쪽)."""
    fact = RebuildPendingRow(key=_EN, cause=PROV_CORRECTED, expected_input_hash="e")
    source = _Records({_EN: (_row(_EN, REVEAL_UNMASK),)}, baseline=frozenset({"e"}))
    translation = _Records({_KO: (_row(_KO, REVEAL_UNMASK),)})
    store = _store(source=source, translation=translation, fact=fact)

    assert _kinds(store, _EN) == {PROV_CORRECTED, REVEAL_UNMASK_CAUSE}
    assert _kinds(store, _KO) == set()

    source.baseline = frozenset()  # 원어가 이어받지 못한다
    assert _kinds(store, _EN) == {REBUILD_PENDING_UNATTRIBUTED_CAUSE}
    assert _kinds(store, _KO) == {REBUILD_PENDING_UNATTRIBUTED_CAUSE}


def test_a_translation_mask_row_closes_even_when_the_source_carried() -> None:
    """번역 자기 행에 늦춤이 있으면 원어가 이어받았어도 reveal-mask다(표 첫 줄 우선)."""
    fact = RebuildPendingRow(key=_EN, cause=PROV_CORRECTED, expected_input_hash="e")
    source = _Records({_EN: (_row(_EN, REVEAL_UNMASK),)}, baseline=frozenset({"e"}))
    translation = _Records({_KO: (_row(_KO, REVEAL_MASK),)})
    store = _store(source=source, translation=translation, fact=fact)

    assert _kinds(store, _EN) == {PROV_CORRECTED, REVEAL_UNMASK_CAUSE}
    assert _kinds(store, _KO) == {REVEAL_MASK_CAUSE}


def test_a_translation_without_a_source_verdict_is_judged_by_its_own_rows() -> None:
    """그 잡에서 원어를 판정하지 않았다(원어는 같아 쓰지 않음) — 번역 자기 행으로 둘째 줄: 저장 지문이 기준값
    지문 가운데 있으면 reveal-unmask, 아니면 rebuild-pending-unattributed."""
    fact = RebuildPendingRow(key=_EN, cause=PROV_CORRECTED, expected_input_hash="e")
    translation = _Records({_KO: (_row(_KO, REVEAL_UNMASK),)}, baseline=frozenset({"s-ko"}))
    store = _store(source=_Records(), translation=translation, fact=fact, stored={_KO: "s-ko"})

    assert _kinds(store, _KO) == {REVEAL_UNMASK_CAUSE}

    translation.baseline = frozenset({"other"})
    assert _kinds(store, _KO) == {REBUILD_PENDING_UNATTRIBUTED_CAUSE}


def test_an_unmask_explained_by_the_reveal_alone_carries_despite_a_causeless_fact_record() -> None:
    """앞당김 행 + 원인 없는 사실 기록(저장 뒤 사실만 반영이 남긴 것) — 저장 지문이 기준값 지문 가운데 있으면
    바뀜은 앞당김뿐이라 reveal-unmask. 없으면 셋째 줄로도 못 이어 닫는다."""
    fact = RebuildPendingRow(key=_EN, cause=None, expected_input_hash="c")
    source = _Records({_EN: (_row(_EN, REVEAL_UNMASK),)}, baseline=frozenset({"s"}))
    store = _store(source=source, fact=fact, stored={_EN: "s"})

    assert _kinds(store, _EN) == {REVEAL_UNMASK_CAUSE}

    source.baseline = frozenset({"other"})
    assert _kinds(store, _EN) == {REBUILD_PENDING_UNATTRIBUTED_CAUSE}


def test_a_failing_baseline_computation_closes_and_the_translation_follows() -> None:
    """기준값 지문 계산이 실패하면 승계를 닫고, 같은 자리 번역도 그 판정을 따른다(판정표 넷째 줄)."""
    source = _Records({_EN: (_row(_EN, REVEAL_UNMASK),)}, fail=True)
    store = _store(source=source, translation=_Records(), stored={_EN: "s"})

    assert _kinds(store, _EN) == {REBUILD_PENDING_UNATTRIBUTED_CAUSE}
    assert _kinds(store, _KO) == {REBUILD_PENDING_UNATTRIBUTED_CAUSE}


def test_a_mask_row_keeps_the_fact_record_judgment_beside_it() -> None:
    """늦춤 행 + 사실 기록 — reveal-mask에 사실 기록 판정(이어받으면 교정)을 그대로 곁들인다."""
    fact = RebuildPendingRow(key=_EN, cause=PROV_CORRECTED, expected_input_hash="c")
    store = _store(source=_Records({_EN: (_row(_EN, REVEAL_MASK),)}), fact=fact)

    assert _kinds(store, _EN) == {REVEAL_MASK_CAUSE, PROV_CORRECTED}


def test_an_unmask_whose_card_fell_back_to_raw_items_does_not_carry_approval() -> None:
    """기준값 프리픽스는 압축 카드를 실었는데 지금 쓰는 판은 카드 없이 원문 나열이다(카드 재생성 전송 실패) —
    저장 지문이 기준값 지문 가운데 있어도 바뀜이 앞당김뿐이 아니라 닫는다. 카드가 실리면 종전대로 잇는다."""
    source = _Records({_EN: (_row(_EN, REVEAL_UNMASK),)}, baseline=frozenset({"s"}), card=True)
    store = _store(source=source, stored={_EN: "s"})

    def kinds(view) -> set[str]:
        return {cause.kind for cause in store._causes_for(_EN, view).causes}

    assert kinds(SimpleNamespace(compaction_body_digest="")) == {REBUILD_PENDING_UNATTRIBUTED_CAUSE}
    assert kinds(SimpleNamespace(compaction_body_digest="card")) == {REVEAL_UNMASK_CAUSE}
    source.card = False
    assert kinds(SimpleNamespace(compaction_body_digest="")) == {REVEAL_UNMASK_CAUSE}
