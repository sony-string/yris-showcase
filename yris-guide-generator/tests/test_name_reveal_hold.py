"""사람 수정본 대표 위 공개 회차 저장 — 잡은 새 판을 이력에만 쌓고 기록 행을 「사람 확인 대기」로 붙든다.

대표 판이 사람 수정본이면 잡은 그 판의 이름을 고치지 못한다(새 판은 대표 자리 밖에 쌓인다). 그때 잡이 읽은
기록 행을 지우면 대표(승인·게시일 수 있다)가 늦춘 이름을 계속 보이는데 신호가 사라진다 — 그래서 저장소는 그
행을 지우지 않고 그때의 대표 판 번호로 붙든다. 붙든 행은 다음 잡의 후보가 아니고(비용 0), 새 저장·잡 끝 대조
기록이 붙듦을 풀며, 대표 판이 바뀌면 다음 잡의 계획이 지운다.

기판은 `tests/test_fact_apply_assembly.py`의 조립 세계(회차 요약 블록, 경계 1·2 뷰가 「Sukuna」를 싣는다 — 실
LLM 0)다. 사람 수정본은 뷰 직접 교정 명령으로, 어드민 저장은 `tests/test_name_reveal_job_race.py`의 계약 함수
흉내로 세운다.
"""

from __future__ import annotations

import uuid
from datetime import timedelta

from orchestration.job import JobStatus
from orchestration.store import ReviewCommand
from pipeline.materialize.models import LANG_EN, LANG_KO, REVEAL_MASK, NameRevealPendingRow, ViewKey

from tests.support.assembly_support import E2E_ANIME, TAG_HARNESS_VIEW, TAG_LOCALIZE
from tests.test_fact_apply_assembly import World, _key, _world
from tests.test_name_reveal_job_race import T0, _inner, _save, _synopsis

_CARD = "summaryBase.0"


def _marker(key: ViewKey) -> tuple[int, int, str, str]:
    return (key.anime_id, key.boundary_n, key.lang, key.block_type)


def _edit(world: World, key: ViewKey, title: str) -> None:
    """뷰 직접 교정 — 잡이 소화하면 그 뷰의 대표 판이 사람 수정본이 된다."""
    world.store.put_command(
        ReviewCommand(
            command_id=uuid.uuid4(),
            anime_id=E2E_ANIME,
            command_type="delta_correct",
            target_key=key.as_dict(),
            correction={"view_path": _CARD, "corrected_fields": {"title": title}},
            created_at=world.clock(),
        )
    )
    world.incremental()
    assert world.repo.get_view(key).admin_edited is True


def _holds(world: World) -> dict[tuple[int, str], NameRevealPendingRow]:
    return {(r.key.boundary_n, r.key.lang): r for r in _inner(world).name_reveal_holds(E2E_ANIME)}


def _pending(world: World) -> dict[tuple[int, str], NameRevealPendingRow]:
    return {(r.key.boundary_n, r.key.lang): r for r in _inner(world).name_reveal_pending(E2E_ANIME)}


def _versions(world: World, key: ViewKey) -> int:
    return len(_inner(world).version_log[_marker(key)])


def _view_llm_calls(world: World) -> int:
    return sum(
        1
        for _model, system, _user in world.handles["llm"].calls
        if TAG_LOCALIZE in system or TAG_HARNESS_VIEW in system
    )


def _edited_world() -> World:
    """온보딩 → 경계 2 원어 뷰를 사람이 고쳐 대표로 세우고 승인한다."""
    world = _world()
    _edit(world, _key(2), "사람이 고친 제목")
    world.approve(_key(2))
    return world


def test_a_later_reveal_over_a_human_edit_stacks_a_version_and_holds_the_row() -> None:
    """스쿠나를 1화 → 3화로 늦췄다 — 경계 2 원어 뷰는 대표가 사람 수정본이라 가린 새 판이 이력에만 쌓이고 대표
    판은 이름을 그대로 보인다. 그 뷰의 기록 행은 지워지지 않고 그 대표 판 번호로 붙든다. 대표가 기계 판인 뷰의
    행은 종전대로 다시 만들어지며 지워진다."""
    world = _edited_world()
    en2 = _key(2)
    edit_version = _inner(world).active_version(en2)
    _save(world, 3, at=T0)
    assert _pending(world)[(2, LANG_EN)].surface_hit is True

    world.incremental()

    log = _inner(world).version_log[_marker(en2)]
    assert _inner(world).active_version(en2) == edit_version  # 대표 판 그대로
    assert world.repo.get_view(en2).admin_edited is True
    assert "Sukuna" in _synopsis(world, 2)  # 대표 판은 이름을 그대로 보인다
    assert log[-1].admin_edited is False and "Sukuna" not in log[-1].payload["view"]["synopsisText"]
    held = _holds(world)
    assert set(held) == {(2, LANG_EN)}
    assert held[(2, LANG_EN)].held_version == edit_version
    assert (held[(2, LANG_EN)].direction, held[(2, LANG_EN)].baseline_reveal_start) == (REVEAL_MASK, 1)
    assert _pending(world) == {}  # 대표가 기계 판인 뷰의 행은 다시 만들어지며 지워졌다
    assert "Sukuna" not in _synopsis(world, 1)


def test_a_held_row_is_not_a_candidate_of_the_next_job() -> None:
    """붙든 행은 반영 대기가 아니다 — 다음 잡은 그 뷰를 다시 조립하지 않는다(판·뷰층 LLM 콜 그대로)."""
    world = _edited_world()
    en2 = _key(2)
    _save(world, 3, at=T0)
    world.incremental()
    versions, calls = _versions(world, en2), _view_llm_calls(world)

    world.incremental()

    assert _versions(world, en2) == versions
    assert _view_llm_calls(world) == calls
    assert set(_holds(world)) == {(2, LANG_EN)}


def test_a_resave_reopens_the_held_row_and_the_job_holds_it_again_without_a_new_version() -> None:
    """붙든 뒤 같은 방향으로 다시 저장(3화 → 4화)했다 — 저장이 붙듦을 풀어 반영 대기가 되고, 잡은 같은 산출
    이라 새 판을 쌓지 않지만 대표 판은 여전히 이름을 보이므로 다시 붙든다(지우면 신호가 사라진다)."""
    world = _edited_world()
    en2 = _key(2)
    _save(world, 3, at=T0)
    world.incremental()
    versions = _versions(world, en2)

    _save(world, 4, at=T0 + timedelta(minutes=5))
    assert _holds(world) == {}
    assert _pending(world)[(2, LANG_EN)].held_version is None

    world.incremental()

    assert _versions(world, en2) == versions
    assert set(_holds(world)) == {(2, LANG_EN)}
    assert _pending(world) == {}


def test_a_resave_back_to_the_baseline_clears_the_held_row() -> None:
    """붙든 뒤 원래 값(1화)으로 되돌려 저장했다 — 대표 판의 이름이 다시 정책과 맞아 글자 일치가 아니다. 잡은
    그 행을 지운다(붙들지 않는다)."""
    world = _edited_world()
    _save(world, 3, at=T0)
    world.incremental()

    _save(world, 1, at=T0 + timedelta(minutes=5))
    world.incremental()

    assert _holds(world) == {}
    assert _pending(world) == {}
    assert world.repo.get_view(_key(2)).admin_edited is True


def test_an_earlier_reveal_over_a_human_edit_holds_the_row_too() -> None:
    """앞당김도 같다 — 3화로 늦춰 가린 판을 사람이 고쳐 대표로 세운 뒤 1화로 앞당겼다. 잡은 가림을 푼 새 판을
    이력에만 쌓고 대표 판은 가림을 그대로 둔다 — 행을 붙든다."""
    world = _world()
    _save(world, 3, at=T0)
    world.incremental()
    en2 = _key(2)
    _edit(world, en2, "사람이 고친 제목")
    edit_version = _inner(world).active_version(en2)
    _save(world, 1, at=T0 + timedelta(minutes=5))
    assert _pending(world)[(2, LANG_EN)].surface_hit is True

    world.incremental()

    assert _inner(world).active_version(en2) == edit_version
    assert "Sukuna" not in _synopsis(world, 2)
    held = _holds(world)
    assert (2, LANG_EN) in held and held[(2, LANG_EN)].held_version == edit_version


def test_a_translated_human_edit_holds_its_row() -> None:
    """번역 뷰도 같다 — 경계 2 한국어 뷰를 사람이 고쳐 대표로 세운 뒤 늦췄다. 번역 노드는 새 판을 이력에만
    쌓고 그 행을 붙든다."""
    world = _world()
    ko2 = _key(2, LANG_KO)
    _edit(world, ko2, "사람이 고친 한국어 제목")
    edit_version = _inner(world).active_version(ko2)
    _save(world, 3, at=T0)
    assert _pending(world)[(2, LANG_KO)].surface_hit is True

    world.incremental()

    assert _inner(world).active_version(ko2) == edit_version
    held = _holds(world)
    assert (2, LANG_KO) in held and held[(2, LANG_KO)].held_version == edit_version
    assert (2, LANG_EN) not in held  # 원어 뷰는 기계 판이라 다시 만들어지며 지워졌다


def test_a_drift_record_reopens_a_held_row() -> None:
    """잡 끝 대조 기록이 같은 (뷰, 이름)에 오면 붙듦이 풀린다(다시 반영 대기)."""
    world = _edited_world()
    _save(world, 3, at=T0)
    world.incremental()
    held = _holds(world)[(2, LANG_EN)]

    _inner(world).record_name_reveal_drift([held])

    assert _holds(world) == {}
    assert _pending(world)[(2, LANG_EN)].held_version is None


def test_a_held_row_is_pruned_once_its_version_is_no_longer_the_representative() -> None:
    """어드민이 쌓인 기계 판을 대표로 골랐다 — 붙든 판이 더 이상 대표가 아니라 표시가 꺼지고, 다음 잡의 계획이
    그 행을 지운다."""
    world = _edited_world()
    en2 = _key(2)
    _save(world, 3, at=T0)
    world.incremental()
    inner = _inner(world)
    log = inner.version_log[_marker(en2)]
    inner.active_pointer[_marker(en2)] = len(log)
    inner.views[_marker(en2)] = log[-1]

    world.incremental()

    assert _holds(world) == {}
    assert _pending(world) == {}


def test_a_failing_prune_does_not_stop_the_job() -> None:
    """낡은 붙듦 정리는 최선 노력이다 — 저장소가 실패해도 잡은 계획을 잇고 붙든 행은 그대로 남는다."""
    world = _edited_world()
    _save(world, 3, at=T0)
    world.incremental()
    inner = _inner(world)

    def _fail(_anime_id: int) -> None:
        raise RuntimeError("prune down")

    inner.prune_stale_name_reveal_holds = _fail

    _spec, outcome = world.incremental()

    assert outcome.final_status is JobStatus.SUCCEEDED
    assert set(_holds(world)) == {(2, LANG_EN)}

