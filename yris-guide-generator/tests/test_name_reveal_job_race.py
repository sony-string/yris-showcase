"""잡 도중 공개 회차 저장 — 잡 정책 스냅숏·저장의 행 보존·잡 끝 대조가 누출을 다음 잡에서 가리고 재승인에
둔다.

물질화가 쓰는 이름 정책은 물질화 계획 때 한 번 읽어 그 잡 끝까지 같은 값이다(조립·판별·기준값 지문·번역 판별).
어드민 저장은 기록 행을 지우지 않는다(지우는 것은 지문을 비교한 잡뿐). 잡 끝(번역 판정)에는 지금 정책과
스냅숏을 대조해, 공개 회차가 옮겨진 이름의 바뀐 구간에서 이번 잡이 쓴 뷰를 기록표에 적는다(기준값 = 스냅숏
값).

기판은 `tests/test_fact_apply_assembly.py`의 조립 세계(회차 요약 블록, 경계 1·2 뷰가 「Sukuna」를 싣는다 — 실
LLM 0)다. 저장은 계약 함수의 대상 뷰 규칙을 인메모리로 흉내 내고, 잡 도중 훅으로 끼워 넣는다.
"""

from __future__ import annotations

from dataclasses import replace
from datetime import UTC, datetime, timedelta

from orchestration.dag import MATERIALIZE
from orchestration.job import EpisodeRange
from pipeline.materialize.models import (
    LANG_EN,
    LANG_KO,
    REVEAL_MASK,
    REVEAL_UNMASK,
    NameRevealPendingRow,
    ViewKey,
)
from pipeline.materialize.node import reveal_surface_hit
from pipeline.process.name_policy import BASIS_MANUAL

from tests.support.assembly_support import E2E_ANIME, E2E_ENTITY
from tests.test_fact_apply_assembly import World, _key, _world

T0 = datetime(2026, 10, 27, 9, 0, tzinfo=UTC)
_SPELLINGS = {"Sukuna", "스쿠나"}


def _inner(world: World):
    store = world.repo.view_store
    return getattr(store, "inner", store)


def _save(world: World, after: int | None, *, at: datetime) -> None:
    """어드민 저장 흉내 — 정책 줄 고정 + 계약 함수의 대상 뷰 규칙(기존 행은 지우지 않고 기준값을 지킨다)."""
    tables = world.assembly.process_repository.tables
    current = tables.name_policy_row(E2E_ANIME, E2E_ENTITY)
    before = current.reveal_start
    tables.write_name_policy(replace(current, reveal_start=after, reveal_basis=BASIS_MANUAL))
    inner = _inner(world)
    existing = {marker[:4]: row for marker, row in inner.name_reveal_rows.items() if marker[4] == E2E_ENTITY}
    markers = [m for m in world.repo.view_markers() if m[0] == E2E_ANIME]
    last = max(m[1] for m in markers)
    values = [before, after, *(row.baseline_reveal_start for row in existing.values())]
    lo = min(v for v in values if v is not None)
    hi = max(last + 1 if v is None else v for v in values) - 1
    for marker in sorted({m for m in markers if lo <= m[1] <= hi} | set(existing)):
        view = world.repo.get_view(ViewKey(*marker))
        if view is None:
            continue
        n = marker[1]
        row = existing.get(marker)
        baseline = row.baseline_reveal_start if row is not None else before
        masked_before = baseline is None or baseline > n
        masked_after = after is None or after > n
        if row is None:
            if masked_before == masked_after:
                continue
            if not masked_after and view.mask_token_count == 0 and not _SPELLINGS & set(view.masked_surfaces):
                continue
        hit = masked_before != masked_after and reveal_surface_hit(view, _SPELLINGS, masked=masked_after)
        inner.name_reveal_rows[(*marker, E2E_ENTITY)] = NameRevealPendingRow(
            key=ViewKey(*marker),
            name_key=E2E_ENTITY,
            direction=REVEAL_MASK if masked_after else REVEAL_UNMASK,
            baseline_reveal_start=baseline, surface_hit=hit, change_id=1, recorded_at=at,
        )


def _during_materialize(world: World, action) -> None:
    """이번 잡의 물질화 계획(스냅숏·기록 읽기) 뒤, 첫 조립 전에 `action`을 한 번 끼워 넣는다."""
    node = world.assembly.nodes[MATERIALIZE]
    original = node.run
    fired: list[bool] = []

    def run(unit, ctx):
        if not fired:
            fired.append(True)
            action()
        return original(unit, ctx)

    node.run = run


def _approve_all(world: World, boundaries=(1, 2)) -> None:
    for n in boundaries:
        for lang in (LANG_EN, LANG_KO):
            world.approve(_key(n, lang))


def _synopsis(world: World, n: int, lang: str = LANG_EN) -> str:
    return world.repo.get_view(_key(n, lang)).payload["view"]["synopsisText"]


def _status(world: World, n: int, lang: str = LANG_EN) -> str:
    return world.status(_key(n, lang)).status


def _reveal_rows(world: World) -> dict[tuple[int, str], NameRevealPendingRow]:
    return {(r.key.boundary_n, r.key.lang): r for r in _inner(world).name_reveal_pending(E2E_ANIME)}


def test_a_later_reveal_saved_during_a_job_is_masked_and_reapproved_by_the_next_job() -> None:
    """2화 사실 교정을 소화하는 잡 J의 물질화 도중 스쿠나를 1화 → 3화로 늦췄다(가) — J는 스냅숏 정책(1화)으로
    한 정책만 쓰고, 잡 끝 대조가 J가 쓴 경계 2 판을 기준값 1로 적는다. 다음 잡은 두 경계를 가리고 재승인
    대기로 둔다(J가 새 정책으로 가린 판을 교정 원인으로 승인하고, 다음 잡이 지문이 같다며 행만 지우던
    경로)."""
    world = _world()
    _approve_all(world)
    world.correct(2, "Corrected synopsis: Sukuna speaks for episode two.")
    _during_materialize(world, lambda: _save(world, 3, at=T0))

    world.incremental()

    assert _synopsis(world, 2).startswith("Corrected synopsis: Sukuna")  # J는 스냅숏(1화)으로 만들었다
    rows = _reveal_rows(world)
    assert (rows[(2, LANG_EN)].baseline_reveal_start, rows[(2, LANG_EN)].direction) == (1, REVEAL_MASK)

    world.incremental()

    for n in (1, 2):
        assert "Sukuna" not in _synopsis(world, n)
        assert (_status(world, n), _status(world, n, LANG_KO)) == ("validated", "validated")
    assert _reveal_rows(world) == {}


def test_a_resave_back_to_the_baseline_during_a_job_does_not_let_the_revealed_view_stand() -> None:
    """3화 → 1화 앞당김 저장 뒤 잡 J가 1화로 판을 만드는 사이 어드민이 다시 3화로 되돌렸다(나) — 재저장은 행을
    지우지 않고(비일치·새 기록 시각), J는 자기가 읽은 행만 지우며, 잡 끝 대조가 J가 쓴 판을 기준값 1로 적는다.
    다음 잡은 가리고 재승인 대기로 둔다(정책은 3화인데 게시본에 이름이 남고 후보에도 안 오르던 경로)."""
    world = _world()
    _save(world, 3, at=T0)
    world.incremental()
    assert "Sukuna" not in _synopsis(world, 1)
    _approve_all(world)
    _save(world, 1, at=T0 + timedelta(minutes=1))
    inner = _inner(world)
    original = inner.write_view
    resaved: list[bool] = []

    def write_then_resave(view, **kwargs):
        if not resaved:
            resaved.append(True)  # J가 정책 1화로 판을 만든 뒤, 쓰기 직전에 어드민이 다시 3화로 저장했다
            _save(world, 3, at=T0 + timedelta(minutes=2))
        return original(view, **kwargs)

    inner.write_view = write_then_resave

    world.incremental()

    assert resaved and _synopsis(world, 1).startswith("Sukuna")  # J는 스냅숏(1화)으로 만들었다
    assert {key: row.baseline_reveal_start for key, row in _reveal_rows(world).items()} == {
        (n, lang): 1 for n in (1, 2) for lang in (LANG_EN, LANG_KO)
    }

    world.incremental()

    for n in (1, 2):
        assert "Sukuna" not in _synopsis(world, n)
        assert (_status(world, n), _status(world, n, LANG_KO)) == ("validated", "validated")


def test_a_new_boundary_view_built_during_a_save_is_recorded_and_masked_by_the_next_job() -> None:
    """새 회차 잡 J의 물질화 도중 스쿠나를 1화 → 5화로 늦췄다 — 저장은 그 시점 활성 판(경계 1·2)만 기록하고,
    J가 스냅숏 정책으로 새로 만든 경계 3 판은 잡 끝 대조가 기록한다. 다음 잡은 세 경계를 모두 가린다."""
    world = _world()
    _approve_all(world)
    _during_materialize(world, lambda: _save(world, 5, at=T0))

    world.incremental(EpisodeRange(start=3, end=3))

    assert _synopsis(world, 3).startswith("Sukuna")
    rows = _reveal_rows(world)
    assert {(3, LANG_EN), (3, LANG_KO)} <= set(rows)
    assert (rows[(3, LANG_EN)].baseline_reveal_start, rows[(3, LANG_EN)].direction) == (1, REVEAL_MASK)

    world.incremental()

    for n in (1, 2, 3):
        assert "Sukuna" not in _synopsis(world, n), n
    assert (_status(world, 1), _status(world, 2)) == ("validated", "validated")


class _RunAborted(RuntimeError):
    """런 중단 예외 — 러너가 단위 실패로 흡수하지 않고 잡을 세운다(콜 예산 소진·계정 차단과 같은 갈래)."""

    aborts_run = True


def test_a_job_that_aborts_after_writing_a_view_still_records_a_save_made_meanwhile() -> None:
    """새 회차 잡 J의 원어 물질화 도중 스쿠나를 1화 → 5화로 늦췄고, J는 경계 3 판 하나를 쓴 뒤 런 중단으로
    실패했다 — 번역 판정까지 못 갔어도 러너의 잡 마감 훅이 스냅숏을 대조해 그 판을 기록하고, 다음 잡이
    가린다(저장 때 없던 새 경계 뷰라 저장 기록도 없던 자리)."""
    from orchestration.job import JobStatus

    world = _world()
    _approve_all(world)
    node = world.assembly.nodes[MATERIALIZE]
    original = node.run

    def save_then_write_then_abort(unit, ctx):
        _save(world, 5, at=T0)
        result = original(unit, ctx)
        raise _RunAborted("call budget exhausted")
        return result  # pragma: no cover

    node.run = save_then_write_then_abort

    _spec, outcome = world.incremental(EpisodeRange(start=3, end=3))

    assert outcome.final_status is JobStatus.FAILED
    assert _synopsis(world, 3).startswith("Sukuna")  # 스냅숏(1화)으로 쓴 판
    assert (3, LANG_EN) in _reveal_rows(world)
    del node.run

    world.incremental()

    assert "Sukuna" not in _synopsis(world, 3)
    assert world.status(_key(3)) is None or _status(world, 3) != "approved"
