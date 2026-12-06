"""사람 수정본 보존 — 명령 없는 재조립은 판만 쌓고, 뷰 직접 교정의 원인은 그 판에만 붙는다.

운영에서 실측된 두 모양을 결정적 조립(실 LLM 0) 위에 그대로 세운다.

① 대표 판이 전부 사람 수정본인 경계들에서, 한 인물의 초상이 바뀌어 그 인물이 실린 원어 뷰들의 입력 해시가
   달라졌다. 그 잡이 원어 뷰를 다시 만들자 기계 판이 대표 자리를 차지해 교정이 사라졌고, 같은 잡에서 다른 뷰에
   건 직접 교정이 잡 원인(`command:delta_correct`) 하나로 남아 그 기계 판들이 「전부 사람 해소분」으로 승인을
   이어받았다.
② 판 선택으로 교정본을 되돌려 둔 번역 뷰(옛 입력 해시를 든 채)가 다음 명령 잡에서 원어 기계 스냅샷으로 다시
   옮겨져, 원어가 승인 계열이라는 이유(원천 상태 갈래)로 대표·승인 상태가 됐다.

초상 변화는 「장부에 원인이 남지 않는 입력 변화」의 대표다 — 여기서는 저장된 판을 직접 낡게 만들어(교정의
바탕 판 본문을 바꾸고 교정본의 입력 해시를 옛 값으로) 같은 상태를 세운다.
"""

from __future__ import annotations

import uuid
from dataclasses import dataclass, replace

from contracts.store import MaterializedViewRow
from contracts.store import ViewKey as ContractViewKey
from contracts.store_memory import InMemoryContractStore
from contracts.succession import SuccessionOutcome
from observability.trace import CollectingAlertSink, RunObserver
from orchestration.job import EpisodeRange, JobSpec, JobType
from orchestration.runner import DagRunner
from orchestration.store import ReviewCommand
from orchestration.store_memory import InMemoryJobStore
from pipeline.assembly import build_pipeline
from pipeline.materialize.commands import BLOCK_REGEN, DELTA_CORRECT, RETRANSLATE
from pipeline.materialize.models import LANG_EN, LANG_KO, ViewKey

from tests.support.assembly_support import (
    E2E_ANIME,
    E2E_BLOCK,
    TAG_HARNESS_VIEW,
    TAG_LOCALIZE,
    build_e2e_deps,
)
from tests.support.builders import MutableClock, config_snapshot, place_running_job

_CONFIG = {"ratios": {"default": 1.0}}
_CARD = "summaryBase.0"


@dataclass
class _World:
    assembly: object
    handles: dict
    contract: InMemoryContractStore
    jobs: InMemoryJobStore
    clock: MutableClock

    @property
    def slot(self):
        """물질화 저장 슬롯(승계 데코레이터 안쪽 — 판 이력·포인터를 직접 본다)."""
        store = self.assembly.view_repository.view_store
        return getattr(store, "inner", store)

    @property
    def succession(self):
        return self.assembly.view_repository.view_store


def _key(lang: str, boundary: int) -> ViewKey:
    return ViewKey(anime_id=E2E_ANIME, boundary_n=boundary, lang=lang, block_type=E2E_BLOCK.value)


def _marker(key: ViewKey) -> tuple[int, int, str, str]:
    return (key.anime_id, key.boundary_n, key.lang, key.block_type)


def _onboarded() -> _World:
    """계약 표면을 꽂은 조립 + 온보딩 1회(회차 1~2, 원어·번역 뷰 4장)."""
    deps, handles = build_e2e_deps()
    contract = InMemoryContractStore()
    deps = replace(deps, stores=replace(deps.stores, contract=contract))
    world = _World(
        assembly=build_pipeline(deps),
        handles=handles,
        contract=contract,
        jobs=InMemoryJobStore(),
        clock=MutableClock(),
    )
    _run_job(world, job_type=JobType.ONBOARDING, episode_range=EpisodeRange(start=1, end=2))
    return world


def _run_job(
    world: _World,
    *,
    job_type: JobType = JobType.INCREMENTAL,
    episode_range: EpisodeRange,
    commands: tuple[ReviewCommand, ...] = (),
) -> None:
    # 운영은 잡 하나가 프로세스 하나다(장부 수명 = 잡) — 같은 조립으로 잡을 이어 돌리면 앞 잡의 원인이
    # 남으므로 잡마다 비운다.
    world.assembly.ledger.clear()
    for command in commands:
        world.jobs.put_command(command)
    spec = JobSpec(
        job_id=uuid.uuid4(),
        job_type=job_type,
        anime_id=E2E_ANIME,
        episode_range=episode_range,
        command_scope=tuple(c.command_id for c in commands) if commands else None,
    )
    place_running_job(world.jobs, spec, world.clock)
    DagRunner(
        store=world.jobs,
        nodes=world.assembly.nodes,
        digesters=world.assembly.digesters,
        clock=world.clock,
    ).run(spec, config_snapshot(**_CONFIG), RunObserver.for_job(spec.job_id, CollectingAlertSink()))


def _approve(world: _World, key: ViewKey, status: str) -> None:
    """물질화 산출을 계약 표면에 **사람이 승인한 상태**로 세운다(어드민 승인·게시 후 상태 재현)."""
    view = world.slot.get_view(key)
    world.contract.put_view(
        MaterializedViewRow(
            key=ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type),
            status=status,
            input_hash=view.input_hash,
            payload=dict(view.payload),
            admin_edited=view.admin_edited,
        )
    )


def _row(world: _World, key: ViewKey):
    return world.contract.get_view(
        ContractViewKey(key.anime_id, key.boundary_n, key.lang, key.block_type)
    )


def _patch(key: ViewKey, title: str) -> ReviewCommand:
    return ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=E2E_ANIME,
        command_type=DELTA_CORRECT,
        target_key=key.as_dict(),
        correction={"view_path": _CARD, "corrected_fields": {"title": title}},
    )


def _command(command_type: str, key: ViewKey) -> ReviewCommand:
    return ReviewCommand(
        command_id=uuid.uuid4(), anime_id=E2E_ANIME, command_type=command_type, target_key=key.as_dict()
    )


def _age_inputs(world: _World, key: ViewKey) -> None:
    """초상이 바뀐 상태 — 대표 판의 입력 해시를 옛 값으로, 사람 수정본이 아닌 판들의 본문을 옛 산출로.

    그러면 다음 조립이 이 뷰를 다시 만들고, 그 산출은 교정의 바탕 판과도 대표 판과도 다르다.
    """
    slot = world.slot
    marker = _marker(key)
    log = slot.version_log[marker]
    for index, version in enumerate(log):
        if not version.admin_edited:
            log[index] = replace(version, payload={**dict(version.payload), "aged": True})
    active_no = slot.active_version(key)
    active = replace(log[active_no - 1], input_hash=f"stale-{key.lang}-{key.boundary_n}")
    log[active_no - 1] = active
    slot.views[marker] = active


def _applied(world: _World, key: ViewKey, since: int) -> list:
    return [a.decision for a in world.succession.applied[since:] if a.key == key]


def _view_llm_calls(world: _World) -> int:
    """뷰층 LLM 콜(번역·뷰 심판) 누계 — 재조립이 실제로 돌았는가의 관측점."""
    return sum(
        1
        for _model, system, _user in world.handles["llm"].calls
        if TAG_LOCALIZE in system or TAG_HARNESS_VIEW in system
    )


# ── ① 다른 뷰의 직접 교정이 낀 잡 + 원인 없는 입력 변화 ─────────────────
def test_input_change_over_admin_edits_stacks_versions_and_keeps_every_edit_active() -> None:
    """교정본이 대표 자리에 남고 기계 산출은 판으로만 쌓인다 — 같은 잡 다른 뷰의 교정이 승인을 열지 않는다."""
    world = _onboarded()
    keys = [_key(lang, n) for n in (1, 2) for lang in (LANG_EN, LANG_KO)]
    for key in keys:
        _approve(world, key, "published")
    _run_job(
        world,
        episode_range=EpisodeRange.empty(),
        commands=tuple(_patch(key, f"사람이 고친 {key.lang}-{key.boundary_n}") for key in keys),
    )
    edits = {key: world.slot.get_view(key) for key in keys}
    assert all(edit.admin_edited for edit in edits.values())
    en1, en2, ko1 = _key(LANG_EN, 1), _key(LANG_EN, 2), _key(LANG_KO, 1)
    for key in (en1, en2):
        _age_inputs(world, key)
    statuses = {key: _row(world, key).status for key in keys}
    applied_before = len(world.succession.applied)

    _run_job(
        world, episode_range=EpisodeRange(start=1, end=2), commands=(_patch(ko1, "다시 고친 제목"),)
    )

    for key in (en1, en2):
        log = world.slot.version_log[_marker(key)]
        active = world.slot.get_view(key)
        assert active.admin_edited is True
        assert active.payload == edits[key].payload  # 사람 문장 그대로
        assert world.slot.active_version(key) == len(log) - 1  # 새 판은 대표 자리 밖에 쌓였다
        assert log[-1].admin_edited is False
        assert log[-1].status in ("validated", "draft")  # 승인을 이어받지 않는다
        assert _applied(world, key, applied_before) == []  # 대표 판에 승계 판정이 걸리지 않았다
        assert _row(world, key).status == statuses[key]
    assert world.slot.get_view(ko1).admin_edited is True  # 같은 잡의 재교정은 종전대로 대표가 된다
    assert _row(world, ko1).status == "approved"


def test_a_view_patch_in_the_same_job_does_not_carry_approval_to_an_unattributed_change() -> None:
    """뷰 직접 교정의 원인은 그 판에만 — 같은 잡에서 원인 없이 바뀐 뷰는 승인 대기로 간다."""
    world = _onboarded()
    keys = [_key(lang, n) for n in (1, 2) for lang in (LANG_EN, LANG_KO)]
    for key in keys:
        _approve(world, key, "published")
    en1, en2 = _key(LANG_EN, 1), _key(LANG_EN, 2)
    _age_inputs(world, en1)  # 교정본이 아닌 뷰 — 원인 없이 산출이 바뀐다
    applied_before = len(world.succession.applied)

    _run_job(
        world, episode_range=EpisodeRange(start=1, end=2), commands=(_patch(en2, "사람이 고친 제목"),)
    )

    assert world.slot.get_view(en1).admin_edited is False  # 기계 판이 대표가 됐다(교정본이 아니었다)
    assert [d.outcome for d in _applied(world, en1, applied_before)] == [SuccessionOutcome.NO_SUCCESSION]
    assert _row(world, en1).status == "validated"
    assert _row(world, en1).is_succession is False
    # 교정한 뷰 자신은 종전대로 승인을 잇는다.
    assert [d.outcome for d in _applied(world, en2, applied_before)] == [SuccessionOutcome.SUCCEED]
    assert _row(world, en2).status == "approved"


def test_a_stacked_edit_is_not_rebuilt_again_by_the_next_job() -> None:
    """같은 입력의 다음 잡은 그 뷰를 다시 조립하지 않는다 — 판도 심판·번역 콜도 늘지 않는다."""
    world = _onboarded()
    en1 = _key(LANG_EN, 1)
    _approve(world, en1, "published")
    _run_job(world, episode_range=EpisodeRange.empty(), commands=(_patch(en1, "사람이 고친 제목"),))
    _age_inputs(world, en1)
    _run_job(world, episode_range=EpisodeRange(start=1, end=2))
    versions = len(world.slot.version_log[_marker(en1)])
    calls = _view_llm_calls(world)

    _run_job(world, episode_range=EpisodeRange(start=1, end=2))

    assert len(world.slot.version_log[_marker(en1)]) == versions
    assert _view_llm_calls(world) == calls
    assert world.slot.get_view(en1).admin_edited is True


# ── ② 판 선택으로 되돌린 번역 교정본 + 원어 기계 판 ─────────────────────
def _restored_translation_edit() -> tuple[_World, ViewKey, ViewKey]:
    """번역 교정본이 옛 입력 해시를 든 채 대표이고, 원어는 다른 원천 스냅샷의 기계 판이 승인 상태인 세계."""
    world = _onboarded()
    en1, ko1 = _key(LANG_EN, 1), _key(LANG_KO, 1)
    _approve(world, en1, "published")
    _approve(world, ko1, "published")
    _run_job(world, episode_range=EpisodeRange.empty(), commands=(_patch(ko1, "사람이 고친 번역 제목"),))
    machine = world.slot.get_view(en1)
    snapshot = dict(machine.source_snapshot)
    snapshot["view"] = {**dict(snapshot["view"]), "synopsisText": "Sukuna speaks again in this episode."}
    world.slot.write_view(
        replace(machine, source_snapshot=snapshot, payload={**dict(machine.payload), "rev": 2})
    )
    _approve(world, en1, "approved")
    return world, en1, ko1


def test_a_restored_translation_edit_is_not_replaced_by_a_retranslation_of_the_source() -> None:
    """번역 교정본은 대표에 남는다 — 원어가 승인 계열이어도 기계 재번역은 판으로만 쌓이고 승인을
    잇지 않는다."""
    world, _en1, ko1 = _restored_translation_edit()
    edit = world.slot.get_view(ko1)
    row_before = replace(_row(world, ko1))
    applied_before = len(world.succession.applied)

    _run_job(world, episode_range=EpisodeRange.empty())

    log = world.slot.version_log[_marker(ko1)]
    assert world.slot.get_view(ko1).payload == edit.payload
    assert world.slot.get_view(ko1).admin_edited is True
    assert world.slot.active_version(ko1) == len(log) - 1
    assert log[-1].admin_edited is False
    assert log[-1].status == "validated"  # 원천 상태 갈래가 닫혀 승인 대기로 착지
    assert _applied(world, ko1, applied_before) == []
    assert _row(world, ko1) == row_before  # 교정본의 승인 상태·승계 표식·승인 시각이 그대로
    assert world.succession.stacked[-1] == ko1


def test_a_stacked_translation_edit_is_a_no_op_in_the_next_command_job() -> None:
    """같은 산출의 판이 이미 쌓였으면 다음 잡은 판을 늘리지 않고 번역·심판도 다시 부르지 않는다."""
    world, _en1, ko1 = _restored_translation_edit()
    _run_job(world, episode_range=EpisodeRange.empty())
    versions = len(world.slot.version_log[_marker(ko1)])
    calls = _view_llm_calls(world)

    _run_job(world, episode_range=EpisodeRange.empty())

    assert len(world.slot.version_log[_marker(ko1)]) == versions
    assert _view_llm_calls(world) == calls


# ── 명시 재생성·재번역은 교정을 대체한다 ─────────────────────────────────
def test_an_explicit_retranslate_replaces_a_translation_edit_with_a_new_active_version() -> None:
    world, _en1, ko1 = _restored_translation_edit()

    _run_job(world, episode_range=EpisodeRange.empty(), commands=(_command(RETRANSLATE, ko1),))

    active = world.slot.get_view(ko1)
    assert active.admin_edited is False
    assert world.slot.active_version(ko1) == len(world.slot.version_log[_marker(ko1)])
    assert _row(world, ko1).status != "approved"  # 다시 뽑은 기계 산출은 사람이 다시 본다


def test_an_explicit_block_regen_replaces_both_language_edits() -> None:
    world = _onboarded()
    en1, ko1 = _key(LANG_EN, 1), _key(LANG_KO, 1)
    for key in (en1, ko1):
        _approve(world, key, "published")
    _run_job(
        world,
        episode_range=EpisodeRange.empty(),
        commands=(_patch(en1, "원어 교정"), _patch(ko1, "번역 교정")),
    )
    _age_inputs(world, en1)

    _run_job(world, episode_range=EpisodeRange.empty(), commands=(_command(BLOCK_REGEN, ko1),))

    for key in (en1, ko1):
        assert world.slot.get_view(key).admin_edited is False
        assert world.slot.active_version(key) == len(world.slot.version_log[_marker(key)])


# ── 원어만 사람 수정본 — 번역 재번역은 원어 승인을 잇지 않는다 ──────────────
def test_a_retranslation_under_an_edited_source_becomes_active_but_awaits_reapproval() -> None:
    """원어 대표 판이 사람 수정본(승인)이고 번역은 기계 판(승인)일 때, 명령 없는 재번역이 다른 산출을
    내면 번역 새 판이 대표가 되되 승인 대기다 — 원어 승인은 사람 문장에 내려진 것이라 원어 기계
    스냅샷을 옮긴 번역이 이어받지 않는다."""
    world = _onboarded()
    en1, ko1 = _key(LANG_EN, 1), _key(LANG_KO, 1)
    _approve(world, en1, "published")
    _approve(world, ko1, "published")
    _run_job(world, episode_range=EpisodeRange.empty(), commands=(_patch(en1, "사람이 고친 원어 제목"),))
    assert world.slot.get_view(en1).admin_edited is True
    _approve(world, ko1, "approved")
    _age_inputs(world, ko1)  # 번역 쪽 입력이 바뀐 상태(교정본 아님)
    applied_before = len(world.succession.applied)

    _run_job(world, episode_range=EpisodeRange.empty())

    active = world.slot.get_view(ko1)
    assert active.admin_edited is False
    assert world.slot.active_version(ko1) == len(world.slot.version_log[_marker(ko1)])
    decisions = _applied(world, ko1, applied_before)
    assert [(d.outcome, d.from_source) for d in decisions] == [(SuccessionOutcome.NO_SUCCESSION, False)]
    assert _row(world, ko1).status == "validated"
    assert world.slot.get_view(en1).admin_edited is True  # 원어 교정본은 그대로

