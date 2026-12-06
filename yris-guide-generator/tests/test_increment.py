"""케이스 15·16·17·18·19·29 — 증분 실행 모드: mapping_correct 선행 소화·시작점 산출·실패 구간
자연 포섭·신규 회차 0·command_scope 디스패치·succeeded 0 거부 + 재생성 명령의 회차 편입.

대상: `orchestration.increment` + lifecycle 증분 경로. 시작점은 succeeded 실효 구간 기준,
mapping_correct는 잡 유형 불문 ②′ 진입 전 선행 소화, 명령 소화는 유형별 디스패치.

회차 편입은 실효 구간 **밖** 경계를 가리키는 블록 재생성 명령이 그 회차를 이번 잡의 계획으로
끌어오는 경로다 — 뷰만 다시 접어서는 복원되지 않는 재료(delta) 소실을 같은 잡에서 되살린다.
"""

from __future__ import annotations

import uuid
from dataclasses import replace

import pytest
from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.dag import COLLECT, DAG, EXTRACT, MAPPING_VALIDATE, MATERIALIZE
from orchestration.hashing import unit_key
from orchestration.increment import compute_increment_start
from orchestration.job import EpisodeRange, JobRecord, JobStatus, JobType
from orchestration.lifecycle import submit_and_run
from orchestration.nodes import TerminationCharacter, Unit, Verdict
from orchestration.runner import DagRunner
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import (
    FixtureNode,
    MutableClock,
    OutputStore,
    config_snapshot,
    episode_units,
    full_registry,
    make_deps,
    make_spec,
    mark_digester,
    onboarding_config,
    passing_verdict,
    place_running_job,
    review_command,
    seed_completed_unit,
    seq_id_gen,
    write_config,
)


def _uuid(n: int) -> uuid.UUID:
    return uuid.UUID(int=n)


def _terminal_job(store, job_id, anime_id, status: JobStatus, rng: EpisodeRange) -> None:
    """작품에 종단 잡(succeeded/failed 등, 실효 구간 보유)을 심는다."""
    spec = make_spec(job_id=job_id, job_type=JobType.INCREMENTAL, anime_id=anime_id)
    now = MutableClock()()
    store.create_queued(
        JobRecord(spec=spec, status=status, created_at=now, updated_at=now, effective_range=rng)
    )


def _succeeded_job(store, job_id, anime_id, rng: EpisodeRange) -> None:
    _terminal_job(store, job_id, anime_id, JobStatus.SUCCEEDED, rng)


# ── 시작점 산출(순수) ────────────────────────────────────────────────
def test_increment_start_is_max_succeeded_effective_end_plus_one() -> None:
    # 케이스 16 — 마지막 succeeded 실효 구간 끝=120 → 시작점 121.
    store = InMemoryJobStore()
    _succeeded_job(store, _uuid(1), 42, EpisodeRange(1, 79))
    _succeeded_job(store, _uuid(2), 42, EpisodeRange(80, 120))
    assert compute_increment_start(store, 42) == 121


def test_increment_start_ignores_failed_jobs_using_only_succeeded_history() -> None:
    # 케이스 17(시작점 축) — 선행 succeeded ~79 + 실패 잡 80~120(실효구간 보유) → 시작점 80(121 아님).
    store = InMemoryJobStore()
    _succeeded_job(store, _uuid(1), 42, EpisodeRange(1, 79))
    # 실패 잡이 (80,120) 실효구간을 실제로 들고 존재해야 '무시' 단정이 공허하지 않다(회귀 시 121 반환).
    _terminal_job(store, _uuid(2), 42, JobStatus.FAILED, EpisodeRange(80, 120))
    assert compute_increment_start(store, 42) == 80  # 실패 잡 (80,120) 무시 — succeeded 79+1


def test_failed_range_naturally_subsumed_completed_units_skipped_incomplete_run() -> None:
    # 케이스 17(재개 축) — 시작점 80, 80~100 멱등 스킵·101~120 실행(이중 작업 0).
    store = InMemoryJobStore()
    outputs = OutputStore()
    episodes = list(range(80, 121))
    nodes = full_registry(episodes=episodes, outputs=outputs)
    # 실패 잡(job 80)이 80~100 완료 + 산출물 존재(2단 검증 통과 대상).
    for n in range(80, 101):
        key = f"collect:episode:n={n}"
        seed_completed_unit(store, job_id=_uuid(80), anime_id=42, node=COLLECT, key=key)
        outputs.write(COLLECT, key)

    spec = make_spec(job_id=_uuid(1), job_type=JobType.INCREMENTAL, episode_range=EpisodeRange(80, 120))
    clock = MutableClock()
    place_running_job(store, spec, clock, snapshot=config_snapshot().as_snapshot())
    observer = RunObserver.for_job(spec.job_id, CollectingAlertSink())
    DagRunner(store=store, nodes=nodes, digesters={}, clock=clock).run(spec, config_snapshot(), observer)

    ran = set(nodes[COLLECT].run_calls)
    assert all(f"collect:episode:n={n}" not in ran for n in range(80, 101))  # 80~100 스킵
    assert all(f"collect:episode:n={n}" in ran for n in range(101, 121))  # 101~120 실행


def test_mapping_correct_digested_before_mapping_validate_regardless_of_job_type(tmp_path) -> None:
    # 케이스 15 — 온보딩 재제출 + 미소화 mapping_correct → 검증 전 선행 소화 → 같은 차단 반복 0.
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    store.put_command(review_command(42, "mapping_correct", target={"file": "s01e02.ass"}))
    outputs = OutputStore()
    mapping_state = {"fixed": False}

    def _digest(_command, _ctx):
        mapping_state["fixed"] = True  # 소화 = episode_axis subs 매핑 교정 모사
        return True

    def _mv_verdict(_job):
        # 매핑 검증(차단형) — 소화 전이면 차단, 소화 후면 통과(같은 차단 반복 0).
        return Verdict(character=TerminationCharacter.BLOCKING, satisfied=mapping_state["fixed"])

    mv = FixtureNode(
        node_id=MAPPING_VALIDATE,
        units=episode_units(MAPPING_VALIDATE, [1]),
        verdict_value=_mv_verdict,
        outputs=outputs,
    )
    nodes = full_registry(episodes=[1, 2], outputs=outputs, overrides={MAPPING_VALIDATE: mv})
    result = submit_and_run(
        make_deps(
            store, write_config(tmp_path), nodes=nodes,
            digesters={"mapping_correct": _digest}, clock=MutableClock(), id_gen=seq_id_gen(),
        ),
        ["--job-type", "onboarding", "--anime-id", "42"],
        {},
    )
    assert result.status is JobStatus.SUCCEEDED  # 선행 소화로 차단 해소
    assert store.unfulfilled_commands(42) == []  # mapping_correct 소화됨
    assert mapping_state["fixed"] is True


def test_command_only_increment_digests_commands_and_records_empty_effective_range(tmp_path) -> None:
    # 케이스 18 — 명령만 있는 증분 잡 → 명령 소화·부분 재물질화 실행(빈 잡 아님), 실효 구간 공집합.
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    _succeeded_job(store, _uuid(5), 42, EpisodeRange(1, 120))  # 온보딩 이력
    store.put_command(review_command(42, "block_regen", target={"n": 50}))
    outputs = OutputStore()
    nodes = full_registry(episodes=[], outputs=outputs)  # 신규 회차 0 — 전 노드 0 단위
    # 부분 재물질화: 명령 영향 뷰만 재물질화(신규 회차와 무관).
    nodes[MATERIALIZE] = FixtureNode(
        node_id=MATERIALIZE,
        units=[Unit(node=MATERIALIZE, key="materialize:view:n=50", coords={"n": 50})],
        verdict_value=Verdict(character=TerminationCharacter.ISOLATE_PROCEED),
        outputs=outputs,
    )
    digested: list[str] = []

    def _digest(command, _ctx):
        digested.append(command.command_type)
        return True

    result = submit_and_run(
        make_deps(
            store, write_config(tmp_path), nodes=nodes,
            digesters={"block_regen": _digest}, clock=MutableClock(), id_gen=seq_id_gen(start=100),
        ),
        ["--job-type", "incremental", "--anime-id", "42"],
        {},
    )
    assert result.status is JobStatus.SUCCEEDED
    assert digested == ["block_regen"]  # 명령 소화 실행(빈 잡 아님)
    assert nodes[MATERIALIZE].run_calls == ["materialize:view:n=50"]  # 부분 재물질화 실행
    assert store.get_job(result.job_id).effective_range.is_empty is True  # 신규 회차 0 공집합


@pytest.mark.parametrize(
    ("command_type", "correction", "defer_embedding", "deferred"),
    [
        pytest.param(
            "delta_correct", {"fold_key": "k", "value": "v"}, True, True, id="fact-correct-deferred"
        ),
        pytest.param("enrich_promote", None, True, True, id="enrich-promote-deferred"),
        pytest.param(
            "delta_correct", {"view_path": "p", "value": "v"}, True, False, id="view-correct-digested"
        ),
        pytest.param("block_regen", None, True, False, id="regen-digested"),
        pytest.param(
            "delta_correct", {"fold_key": "k", "value": "v"}, False, False, id="fact-correct-embedding-on"
        ),
        pytest.param("enrich_promote", None, False, False, id="enrich-promote-embedding-on"),
    ],
)
def test_review_only_job_defers_source_fact_commands_only_while_embedding_is_deferred(
    tmp_path, command_type, correction, defer_embedding, deferred
) -> None:
    """임베딩을 미루는 검수 전용 잡만 원천 사실 명령을 미소화로 남긴다 — 새 delta에 임베딩을 못 붙인다.

    임베딩을 미루지 않으면 검수 전용 잡도 원천 사실 명령을 소화한다(대체 프로파일 + OpenAI 키 있음).
    """
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    _succeeded_job(store, _uuid(5), 42, EpisodeRange(1, 120))
    command = replace(review_command(42, command_type, target={"n": 50}), correction=correction)
    store.put_command(command)
    digested: list[str] = []
    sink = CollectingAlertSink()

    result = submit_and_run(
        make_deps(
            store, write_config(tmp_path, review_only=True, defer_embedding=defer_embedding),
            nodes=full_registry(episodes=[], outputs=OutputStore()),
            digesters={command_type: mark_digester(digested)},
            clock=MutableClock(), id_gen=seq_id_gen(start=100), alert_sink=sink,
        ),
        ["--job-type", "incremental", "--anime-id", "42"],
        {},
    )

    assert result.status is JobStatus.SUCCEEDED
    assert digested == ([] if deferred else [command_type])
    left = [c.command_id for c in store.unfulfilled_commands(42)]
    assert left == ([command.command_id] if deferred else [])
    deferrals = [m for m in sink.of_kind(MarkerKind.COMMAND_DIGEST_FAILED) if "임베딩 미룸" in m.detail]
    assert len(deferrals) == (1 if deferred else 0)  # 미룬 명령은 잊히지 않게 경보로 남는다


def test_raising_digester_is_contained_as_nonblocking_unfulfilled_command(tmp_path) -> None:
    """소화기 예외는 잡 밖으로 관통하지 않는다 — 그 명령만 미소화 잔존 + 관측 마커(비차단 백스톱).

    소화기 계약은 bool(True=완료/False=비차단 잔존)이지만 소유 슬라이스가 스펙 미확정 지점을 명시
    실패로 끊는 일이 실제로 있다(promote → `EnrichedPayloadShapeUnmapped`). 그 예외가 러너 밖으로
    나가면 잡이 `running`에 고착하고(failure_reason None·마커 0) 작품당 활성 잡 1 부분 유니크 때문에
    stale-heal 창까지 후속 잡이 전부 거부된다 — 적대 검토 confirmed.
    """
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    _succeeded_job(store, _uuid(5), 42, EpisodeRange(1, 120))
    boom = review_command(42, "block_regen", target={"n": 50})
    ok = review_command(42, "delta_correct", target={"n": 51})
    store.put_command(boom)
    store.put_command(ok)
    sink = CollectingAlertSink()

    def _raises(_command, _ctx):
        msg = "설계 미확정 지점 — 명시 실패"
        raise RuntimeError(msg)

    result = submit_and_run(
        make_deps(
            store, write_config(tmp_path), nodes=full_registry(episodes=[], outputs=OutputStore()),
            digesters={"block_regen": _raises, "delta_correct": lambda _c, _ctx: True},
            clock=MutableClock(), id_gen=seq_id_gen(start=100), alert_sink=sink,
        ),
        ["--job-type", "incremental", "--anime-id", "42"],
        {},
    )
    assert result.status is JobStatus.SUCCEEDED  # 전체 잡 실패로 승격하지 않는다
    unfulfilled = {c.command_id for c in store.unfulfilled_commands(42)}
    assert unfulfilled == {boom.command_id}  # 실패 명령만 잔존(나머지는 정상 소화)
    details = [m.detail for m in sink.of_kind(MarkerKind.COMMAND_DIGEST_FAILED)]
    assert details == ["소화기 예외(비차단): block_regen/RuntimeError"]


@pytest.mark.parametrize(
    ("scope_arg", "expect_c2_fulfilled"),
    [
        pytest.param(None, True, id="scope-unspecified-digests-all"),
        pytest.param("c1", False, id="scope-narrows-to-one"),
    ],
)
def test_command_scope_dispatch_all_or_narrowed(tmp_path, scope_arg, expect_c2_fulfilled) -> None:
    # 케이스 19 — command_scope 미지정=전부·지정=좁히기, 소화 상태 마킹.
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    _succeeded_job(store, _uuid(5), 42, EpisodeRange(1, 120))
    c1 = review_command(42, "block_regen", target={"n": 1})
    c2 = review_command(42, "delta_correct", target={"n": 2})
    store.put_command(c1)
    store.put_command(c2)
    outputs = OutputStore()
    nodes = full_registry(episodes=[121], outputs=outputs)

    def _digest(_command, _ctx):
        return True

    argv = ["--job-type", "incremental", "--anime-id", "42"]
    if scope_arg == "c1":
        argv += ["--command-scope", str(c1.command_id)]
    result = submit_and_run(
        make_deps(
            store, write_config(tmp_path), nodes=nodes,
            digesters={"block_regen": _digest, "delta_correct": _digest},
            clock=MutableClock(), id_gen=seq_id_gen(start=100),
        ),
        argv,
        {},
    )
    assert result.status is JobStatus.SUCCEEDED
    unfulfilled = {c.command_id for c in store.unfulfilled_commands(42)}
    assert c1.command_id not in unfulfilled  # c1은 항상 소화(미지정=전부, 지정=c1)
    assert (c2.command_id not in unfulfilled) is expect_c2_fulfilled


def test_incremental_rejected_when_no_succeeded_onboarding_history(tmp_path) -> None:
    # 케이스 29 — 온보딩 succeeded 이력 없는 작품 + incremental → 명시 거부("온보딩 미완...").
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))  # config는 있으나 succeeded 잡 0
    result = submit_and_run(
        make_deps(
            store, write_config(tmp_path),
            nodes=full_registry(episodes=[1], outputs=OutputStore()),
            clock=MutableClock(), id_gen=seq_id_gen(),
        ),
        ["--job-type", "incremental", "--anime-id", "42"],
        {},
    )
    assert result.exit_code != 0
    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED
    assert "온보딩 미완" in job.failure_reason


# ── 재생성 명령의 회차 편입 ─────────────────────────────────────────
_ANIME = 42
_ADMIT_BLOCK = "episode-summary"


def _axis_registry(axis: list[int], outputs: OutputStore) -> dict[str, FixtureNode]:
    """회차 축을 `episode_range.covers`로 거르는 픽스처 레지스트리 — 실 수집·추출과 같은 술어다.

    `full_registry`는 회차 목록을 고정으로 실어 구간을 보지 않는다. 편입은 「계획이 명세를 읽는가」의
    문제라 그 기판에서는 아무것도 갈리지 않는다(편입해도 계획이 그대로다).
    """
    return {
        node_id: FixtureNode(
            node_id=node_id,
            units=lambda job, _config, nid=node_id: episode_units(
                nid, [n for n in axis if job.episode_range.covers(n)]
            ),
            verdict_value=passing_verdict(node.character),
            outputs=outputs,
        )
        for node_id, node in DAG.items()
    }


def _regen_command(boundary: int):
    """어드민 블록 재생성 명령 — 대상은 뷰 4튜플이고 그중 경계 회차가 편입 좌표다."""
    return review_command(
        _ANIME,
        "block_regen",
        target={
            "anime_id": _ANIME,
            "boundary_n": boundary,
            "lang": "ko",
            "block_type": _ADMIT_BLOCK,
        },
    )


def _true_digest(_command, _ctx) -> bool:
    return True


def _run_increment(tmp_path, *, axis, commands=(), processed=(), missing_outputs=()):
    """온보딩 이력(1~2 succeeded — 시작점 3)을 심고 증분 잡 1회. 반환 (result, nodes, store, sink).

    `processed`는 앞선 잡이 끝낸 회차(완료 기록 + 산출물)이고, `missing_outputs`는 그중 **기록만 남고
    산출물이 없는** (노드, 회차)다 — 추출 격리로 delta가 저장되지 않은 회차의 형태(드리프트 재실행).
    """
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(_ANIME))
    _succeeded_job(store, _uuid(5), _ANIME, EpisodeRange(1, 2))
    for command in commands:
        store.put_command(command)
    outputs = OutputStore()
    nodes = _axis_registry(list(axis), outputs)
    for node_id in DAG:
        for n in processed:
            key = unit_key(node_id, "episode", n=n)
            seed_completed_unit(store, job_id=_uuid(80), anime_id=_ANIME, node=node_id, key=key)
            if (node_id, n) not in missing_outputs:
                outputs.write(node_id, key)
    sink = CollectingAlertSink()
    result = submit_and_run(
        make_deps(
            store, write_config(tmp_path), nodes=nodes,
            digesters={"block_regen": _true_digest, "retranslate": _true_digest},
            clock=MutableClock(), id_gen=seq_id_gen(start=100), alert_sink=sink,
        ),
        ["--job-type", "incremental", "--anime-id", str(_ANIME)],
        {},
    )
    return result, nodes, store, sink


def _admissions(sink: CollectingAlertSink) -> list[str]:
    return [m.detail for m in sink.of_kind(MarkerKind.COMMAND_EPISODE_ADMITTED)]


def _ran(nodes, node_id: str, n: int) -> bool:
    return unit_key(node_id, "episode", n=n) in nodes[node_id].run_calls


def test_out_of_range_block_regen_admits_the_boundary_episode_and_reruns_the_lost_unit(
    tmp_path,
) -> None:
    """실측 사고 — 1화 delta 미저장 상태의 1화 재생성 명령. 편입이 없으면 그 회차는 영영 안 돈다.

    뷰층 재생성만으로는 재료가 돌아오지 않아 빈 뷰가 반복 산출됐다(어드민이 같은 구간 멱등 잡을
    손으로 다시 돌려야 복원됐다). 편입은 그 우회를 소화기가 대신하는 자리다.
    """
    command = _regen_command(1)
    result, nodes, _store, sink = _run_increment(
        tmp_path,
        axis=[1, 2, 3],
        commands=[command],
        processed=[1, 2],
        missing_outputs=[(EXTRACT, 1)],
    )

    assert result.status is JobStatus.SUCCEEDED
    assert _ran(nodes, EXTRACT, 1)  # 편입 → 소실분 재추출(복원)
    assert not _ran(nodes, COLLECT, 1)  # 살아 있는 단위는 멱등 스킵(재실행 0)
    assert _admissions(sink) == [
        f"실효 구간 밖 회차 편입: 1화←block_regen:{command.command_id}"
    ]


def test_admitted_episode_stays_out_of_the_effective_range_so_the_increment_start_holds(
    tmp_path,
) -> None:
    """편입 회차는 신규 회차가 아니다 — 실효 구간은 요청 구간분만이라 다음 시작점이 흔들리지 않는다."""
    result, _nodes, store, _sink = _run_increment(
        tmp_path, axis=[1, 2, 3], commands=[_regen_command(1)], processed=[1, 2]
    )

    effective = store.get_job(result.job_id).effective_range
    assert (effective.start, effective.end, effective.is_empty) == (3, 3, False)
    assert compute_increment_start(store, _ANIME) == 4


def test_command_only_job_admitting_an_episode_still_records_an_empty_effective_range(
    tmp_path,
) -> None:
    """신규 회차 0 잡의 공집합 계약(케이스 18)은 편입이 들어와도 그대로다 — 편입은 신규가 아니다."""
    result, nodes, store, sink = _run_increment(
        tmp_path,
        axis=[1, 2],
        commands=[_regen_command(1)],
        processed=[1, 2],
        missing_outputs=[(EXTRACT, 1)],
    )

    assert result.status is JobStatus.SUCCEEDED
    assert _ran(nodes, EXTRACT, 1)  # 신규 회차 0 잡에서도 편입은 실행에 닿는다
    assert store.get_job(result.job_id).effective_range.is_empty is True
    assert compute_increment_start(store, _ANIME) == 3  # 편입이 시작점을 전진시키지 않는다
    assert len(_admissions(sink)) == 1


def test_in_range_block_regen_admits_nothing_and_leaves_the_plan_at_the_requested_range(
    tmp_path,
) -> None:
    """구간 안 경계의 재생성은 종전 동작이다 — 편입 마커도, 옛 회차 계획도 서지 않는다."""
    result, nodes, _store, sink = _run_increment(
        tmp_path,
        axis=[1, 2, 3],
        commands=[_regen_command(3)],
        processed=[1, 2],
        missing_outputs=[(EXTRACT, 1)],
    )

    assert result.status is JobStatus.SUCCEEDED
    assert _admissions(sink) == []
    assert nodes[EXTRACT].run_calls == [unit_key(EXTRACT, "episode", n=3)]


def test_admitted_episode_with_live_output_is_planned_but_skipped_without_rerun(tmp_path) -> None:
    """재료가 살아 있는 회차의 편입은 계획까지다 — 재실행 0이라 비용이 소실분으로 수렴한다."""
    result, nodes, _store, sink = _run_increment(
        tmp_path, axis=[1, 2, 3], commands=[_regen_command(1)], processed=[1, 2]
    )

    assert len(_admissions(sink)) == 1
    trace = next(t for t in result.run.traces if t.node == EXTRACT)
    assert (trace.planned, trace.skipped) == (2, 1)  # 편입 1화 + 신규 3화, 편입분은 스킵
    assert not _ran(nodes, EXTRACT, 1)


def test_increment_without_commands_plans_only_the_requested_range_and_admits_nothing(
    tmp_path,
) -> None:
    """명령이 없으면 편입 경로가 통째로 서지 않는다 — 증분 잡은 신규 회차만 돈다(종전 계약)."""
    _result, nodes, _store, sink = _run_increment(
        tmp_path, axis=[1, 2, 3], processed=[1, 2], missing_outputs=[(EXTRACT, 1)]
    )

    assert _admissions(sink) == []
    assert nodes[COLLECT].run_calls == [unit_key(COLLECT, "episode", n=3)]
    assert not _ran(nodes, EXTRACT, 1)


@pytest.mark.parametrize(
    ("command_type", "target"),
    [
        pytest.param(
            "retranslate",
            {"anime_id": _ANIME, "boundary_n": 1, "lang": "ko", "block_type": _ADMIT_BLOCK},
            id="retranslate-stays-view-scoped",
        ),
        pytest.param("block_regen", {"n": 1}, id="target-without-boundary-key"),
        pytest.param(
            "block_regen",
            {"anime_id": _ANIME, "boundary_n": None, "lang": "ko", "block_type": _ADMIT_BLOCK},
            id="boundary-not-an-episode-number",
        ),
    ],
)
def test_commands_outside_the_admitting_contract_pull_no_episode_into_the_job(
    tmp_path, command_type, target
) -> None:
    """편입 유형·좌표 계약 밖 명령은 회차를 끌어오지 않는다 — 형태 거부는 소화기 몫이다."""
    result, nodes, _store, sink = _run_increment(
        tmp_path,
        axis=[1, 2, 3],
        commands=[review_command(_ANIME, command_type, target=target)],
        processed=[1, 2],
        missing_outputs=[(EXTRACT, 1)],
    )

    assert result.status is JobStatus.SUCCEEDED
    assert _admissions(sink) == []
    assert not _ran(nodes, EXTRACT, 1)


def test_admitting_ignores_episodes_already_inside_the_range() -> None:
    """편입은 구간 밖 회차만 싣는다 — 안쪽 회차까지 실으면 같은 사실이 두 축에 중복 기록된다."""
    rng = EpisodeRange(start=3, end=5)

    assert rng.admitting([4]) is rng  # 구간 안 = 편입할 것 없음(사본도 만들지 않는다)
    admitted = rng.admitting([7, 1, 1])
    assert admitted.admitted == (1, 7)
    assert admitted.covers(1) is True
    assert admitted.covers(4) is True
    assert admitted.covers(2) is False  # 편입은 낱개다 — 사이 회차를 함께 끌어오지 않는다
    assert EpisodeRange.empty().admitting([1]).covers(1) is True  # 공집합 잡도 편입은 참
