"""E2E — 러너 경유 자막 확정 흐름 2갈래(매핑 교정 / 부재 확정) 후 재제출.

실 SubsAdapter(axis 주입)·MappingValidateNode·SubtitleDeriveNode를 DagRunner로 구동한다. 두 갈래
모두 「잡이 서고 → 어드민이 확정하고 → 재제출이 그 확정을 읽어 진행」이 한 줄로 이어지는지를 본다:
파서-미확정 파일은 매핑 교정 후 **무자막 폴백이 아니라 실제 자막으로** 파생되고, 자막이 아예 없는
회차는 부재 확정 후에만 위키-only로 진행된다(확정 전에는 서 있다).

실 LLM 0(FakeLlm)·외부 API 0(FakeSubsFetcher).
"""

from __future__ import annotations

import uuid

from adapters.subs import SubsAdapter
from llm.prompts_subtitle import SubtitlePromptStore
from observability.trace import CollectingAlertSink, RunObserver
from orchestration.dag import MAPPING_VALIDATE, SUBTITLE_DERIVE
from orchestration.increment import MAPPING_CORRECT, SUBTITLE_ABSENCE_CONFIRM
from orchestration.job import EpisodeRange, JobStatus, JobType
from orchestration.runner import DagRunner
from orchestration.store import ReviewCommand
from orchestration.store_memory import InMemoryJobStore
from pipeline.subtitle.derive import SubtitleDeriveNode
from pipeline.subtitle.mapping import (
    MappingValidateNode,
    make_absence_confirm_digester,
    make_mapping_correct_digester,
)
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.builders import (
    MutableClock,
    OutputStore,
    config_snapshot,
    full_registry,
    make_spec,
    place_running_job,
)
from tests.support.subtitle_support import (
    FakeEpisodeAxis,
    FakeSubsFetcher,
    FakeLlm,
    derive_response,
    entry_file,
    subtitle_config,
)

_FILE = "Show S02E01.ass"  # 시즌내화 — 파서 미확정(자동 매핑 불가) → 차단 대상


def _run_job(job_store, registry, digesters, spec, clock):
    place_running_job(job_store, spec, clock, snapshot=config_snapshot().as_snapshot())
    observer = RunObserver.for_job(spec.job_id, CollectingAlertSink())
    runner = DagRunner(store=job_store, nodes=registry, digesters=digesters, clock=clock)
    return runner.run(spec, config_snapshot(), observer)


def test_a_block_correct_resubmit_derive_uses_confirmed_subtitle_via_axis() -> None:
    job_store = InMemoryJobStore()
    sub_store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[13])  # 2기 통산화 13(시즌내화 1 ≠ 13)
    rf = entry_file("s2", _FILE)
    fetcher = FakeSubsFetcher([rf], lines={rf.file_url: ["교장이 회의를 소집했다", "미나가 등장했다"]})
    adapter = SubsAdapter(fetcher, axis=axis)  # A 수정: axis 주입 → 확정 매핑 우선 해소
    cfg = subtitle_config(derive_retry_k=1, buffer_k=1)
    llm = FakeLlm([derive_response([("event", "회의 소집", [(1, "교장이 회의를 소집했다")])])])

    mv = MappingValidateNode(store=sub_store, adapter=adapter, axis=axis, subtitle_config=cfg)
    derive = SubtitleDeriveNode(
        store=sub_store, adapter=adapter, axis=axis, llm=llm,
        prompts=SubtitlePromptStore(), subtitle_config=cfg,
    )
    registry = full_registry(
        episodes=[13], outputs=OutputStore(), overrides={MAPPING_VALIDATE: mv, SUBTITLE_DERIVE: derive}
    )
    digesters = {MAPPING_CORRECT: make_mapping_correct_digester(sub_store, axis)}
    clock = MutableClock()

    # 1차 온보딩: SxxEyy 파일 → ②′ 진입 전 매핑 차단(fail-loud, LLM 선지출 0).
    spec1 = make_spec(job_id=uuid.UUID(int=1), job_type=JobType.ONBOARDING,
                      episode_range=EpisodeRange(13, 13))
    outcome1 = _run_job(job_store, registry, digesters, spec1, clock)
    assert outcome1.final_status is JobStatus.FAILED
    assert outcome1.blocked_node == MAPPING_VALIDATE
    assert derive._llm.calls == []  # ②′ 진입 전 정지 — 자막 derive 미실행

    # 어드민 확정: mapping_correct 큐잉(잡 유형 불문 ②′ 진입 전 선행 소화 대상).
    job_store.put_command(
        ReviewCommand(
            command_id=uuid.UUID(int=99), anime_id=spec1.anime_id, command_type=MAPPING_CORRECT,
            target_key={"anime_id": spec1.anime_id, "source": "subs", "entry": "s2", "file": _FILE},
            correction={"ordinal": 13},
        )
    )

    # 2차 재제출: 선행 소화 → episode_axis manual → 매핑 통과 → derive가 확정 자막으로 파생.
    spec2 = make_spec(job_id=uuid.UUID(int=2), job_type=JobType.ONBOARDING,
                      episode_range=EpisodeRange(13, 13))
    outcome2 = _run_job(job_store, registry, digesters, spec2, clock)
    assert outcome2.final_status is JobStatus.SUCCEEDED

    rec = sub_store.episode_derive(spec2.anime_id, 13)
    assert rec is not None
    assert rec.status == "ok"  # ★ 무자막 폴백이 아니라 실제 자막 derive(A 수정의 핵심)
    assert rec.is_fallback is False
    assert len(sub_store.active_facts(spec2.anime_id, 13)) == 1  # 확정 자막에서 파생된 사실
    assert job_store.unfulfilled_commands(spec2.anime_id) == []  # mapping_correct 소화됨


def test_absent_subtitle_blocks_until_the_admin_confirms_then_falls_back() -> None:
    """자막이 아예 없는 회차는 확정 전까지 서 있고, 확정 뒤에만 위키-only로 진행한다.

    수술 전에는 이 자리에서 자동 폴백이 일어났다 — 소스에 정말 없는 것인지 우리가 못 붙인 것인지
    가리지 않은 채 자막 없는 생성이 게시 표면까지 갔고, 어드민은 그 사실을 알 수 없었다.
    """
    job_store = InMemoryJobStore()
    sub_store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[7])
    fetcher = FakeSubsFetcher([])  # 엔트리에 파일이 하나도 없다(소스는 정상)
    adapter = SubsAdapter(fetcher, axis=axis)
    cfg = subtitle_config(derive_retry_k=1, buffer_k=1)
    llm = FakeLlm([derive_response([])])

    mv = MappingValidateNode(store=sub_store, adapter=adapter, axis=axis, subtitle_config=cfg)
    derive = SubtitleDeriveNode(
        store=sub_store, adapter=adapter, axis=axis, llm=llm,
        prompts=SubtitlePromptStore(), subtitle_config=cfg,
    )
    registry = full_registry(
        episodes=[7], outputs=OutputStore(), overrides={MAPPING_VALIDATE: mv, SUBTITLE_DERIVE: derive}
    )
    digesters = {
        MAPPING_CORRECT: make_mapping_correct_digester(sub_store, axis),
        SUBTITLE_ABSENCE_CONFIRM: make_absence_confirm_digester(sub_store),
    }
    clock = MutableClock()

    # 1차: 배정 자막 0건 → 부재 후보로 정지(LLM 선지출 0).
    spec1 = make_spec(job_id=uuid.UUID(int=11), job_type=JobType.ONBOARDING,
                      episode_range=EpisodeRange(7, 7))
    outcome1 = _run_job(job_store, registry, digesters, spec1, clock)
    assert outcome1.final_status is JobStatus.FAILED
    assert outcome1.blocked_node == MAPPING_VALIDATE
    assert llm.calls == []
    queued = sub_store.absence_issues(spec1.anime_id, unconfirmed_only=True)
    assert [i.episode_ordinal for i in queued] == [7]
    assert queued[0].candidate_count == 0  # 후보 파일조차 없다는 사실이 큐에 실린다

    # 어드민 확정: 부재 확정 명령(②′ 진입 전 선행 소화 대상).
    job_store.put_command(
        ReviewCommand(
            command_id=uuid.UUID(int=98), anime_id=spec1.anime_id,
            command_type=SUBTITLE_ABSENCE_CONFIRM,
            target_key={"anime_id": spec1.anime_id, "source": "subs", "episode_ordinal": 7},
            correction=None,
        )
    )

    # 2차 재제출: 선행 소화 → 그 회차만 열림 → 위키-only 폴백으로 진행.
    spec2 = make_spec(job_id=uuid.UUID(int=12), job_type=JobType.ONBOARDING,
                      episode_range=EpisodeRange(7, 7))
    outcome2 = _run_job(job_store, registry, digesters, spec2, clock)
    assert outcome2.final_status is JobStatus.SUCCEEDED

    rec = sub_store.episode_derive(spec2.anime_id, 7)
    assert rec is not None
    assert rec.status == "fallback"
    assert rec.is_fallback is True
    assert rec.sentinel_names_masked is True  # 무자막이면 이름은 보수적으로 가린다
    assert llm.calls == []  # 자막이 없으니 파생 호출 0
    assert job_store.unfulfilled_commands(spec2.anime_id) == []  # 부재 확정 소화됨
