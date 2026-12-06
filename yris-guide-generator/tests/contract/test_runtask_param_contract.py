"""RunTask 파라미터 계약 검증 — 필수·형식(케이스 18~19).

계약(무엇을·어떤 형식으로·필수 여부)은 정본이고, 파싱·잡 구성 실행부는 오케스트레이션 소관이다.
이 테스트는 실행부(submit_and_run·parse_request)가 계약을 만족하는지 검증한다:
  - job_type 누락(유효 anime_id) = pipeline_job failed 행 + 사유(v_job_status 가시, 센티넬 'invalid').
  - anime_id 무효·누락 = 행 없이 관측 경보 + 비0 종료(v_job_status.anime_id NOT NULL 정합).
  - episode_range 역순·비정수 / 없는 anime_id = 거부.
"""

from __future__ import annotations

import pytest
from contracts.views import job_status_rows
from observability.trace import CollectingAlertSink, MarkerKind
from orchestration.job import JobStatus
from orchestration.lifecycle import submit_and_run

from tests.support.builders import make_deps, seq_id_gen, write_config

_ANIME = 42


def _deps(tmp_path: object, store: object, sink: CollectingAlertSink) -> object:
    config_path = write_config(tmp_path)
    return make_deps(store, config_path, alert_sink=sink, id_gen=seq_id_gen())


def test_missing_job_type_with_valid_anime_records_failed_row_visible_as_invalid_sentinel(
    tmp_path: object,
) -> None:
    # 케이스 18(a): job_type 누락(유효 anime_id) → failed 행 + 사유, v_job_status에 job_type='invalid'.
    from orchestration.store_memory import InMemoryJobStore

    store = InMemoryJobStore()
    sink = CollectingAlertSink()
    outcome = submit_and_run(_deps(tmp_path, store, sink), ["--anime-id", str(_ANIME)], {})

    assert outcome.exit_code == 1
    assert outcome.status is JobStatus.FAILED
    rows = job_status_rows(store, _ANIME)
    assert len(rows) == 1
    assert rows[0].status == "failed"
    assert rows[0].job_type == "invalid"  # NOT NULL 계약 유지(센티넬 노출).


def test_invalid_anime_id_records_no_row_and_alerts_with_nonzero_exit(tmp_path: object) -> None:
    # 케이스 18(b): anime_id 무효·누락 → 행 없이 관측 경보 + 비0 종료(빈 실행 금지).
    from orchestration.store_memory import InMemoryJobStore

    store = InMemoryJobStore()
    sink = CollectingAlertSink()
    outcome = submit_and_run(_deps(tmp_path, store, sink), ["--job-type", "onboarding"], {})

    assert outcome.exit_code == 1
    assert outcome.status is None  # 행 없음(v_job_status.anime_id NOT NULL 정합).
    assert outcome.job_id is None
    assert any(m.kind is MarkerKind.EMPTY_RUN_REJECTED for m in sink.markers)  # 관측 경보.


@pytest.mark.parametrize(
    ("argv", "expected_job_type"),
    [
        (["--job-type", "onboarding", "--anime-id", "42", "--episode-range", "5-2"], "onboarding"),
        (["--job-type", "onboarding", "--anime-id", "42", "--episode-range", "a-b"], "onboarding"),
        (["--job-type", "onboarding", "--anime-id", "999"], "onboarding"),  # 없는 작품(config 부재)
    ],
    ids=["episode_range_reversed", "episode_range_noninteger", "nonexistent_anime"],
)
def test_format_or_existence_violation_is_rejected_with_failed_row(
    tmp_path: object, argv: list[str], expected_job_type: str
) -> None:
    # 케이스 19: episode_range 역순·비정수 / 없는 anime_id → 거부(유효 anime_id면 failed 행).
    from orchestration.store_memory import InMemoryJobStore

    store = InMemoryJobStore()
    sink = CollectingAlertSink()
    anime_id = int(argv[argv.index("--anime-id") + 1])
    outcome = submit_and_run(_deps(tmp_path, store, sink), argv, {})

    assert outcome.exit_code == 1
    assert outcome.status is JobStatus.FAILED
    rows = job_status_rows(store, anime_id)
    assert len(rows) == 1
    assert rows[0].status == "failed"
    assert rows[0].job_type == expected_job_type


def test_the_requester_lands_on_the_job_status_row(tmp_path: object) -> None:
    """어드민 쓰기 계약은 전부 행위자를 남기는데 잡 실행만 그 축이 없었다(운영 책임 추적의 구멍).

    지금 원천은 발주 파라미터이고 어드민 서버로 이관되면 값의 출처만 바뀐다 — 열과 표면은 그대로다.
    """
    from orchestration.store_memory import InMemoryJobStore

    store = InMemoryJobStore()
    sink = CollectingAlertSink()
    submit_and_run(
        _deps(tmp_path, store, sink),
        ["--job-type", "onboarding", "--anime-id", "999", "--requested-by", "  김발주  "],
        {},
    )

    rows = job_status_rows(store, 999)
    assert [r.requested_by for r in rows] == ["김발주"]  # 거부된 제출도 발주자를 남긴다


def test_a_blank_requester_is_recorded_as_unspecified(tmp_path: object) -> None:
    """빈 이름은 「적었다」와 「안 적었다」를 구분하지 못한다 — 미지정으로 접는다."""
    from orchestration.store_memory import InMemoryJobStore

    store = InMemoryJobStore()
    sink = CollectingAlertSink()
    submit_and_run(
        _deps(tmp_path, store, sink),
        ["--job-type", "onboarding", "--anime-id", "999", "--requested-by", "   "],
        {},
    )

    assert [r.requested_by for r in job_status_rows(store, 999)] == [None]


def test_the_requester_can_come_from_the_environment(tmp_path: object) -> None:
    """발주 경로가 명령줄 하나가 아니다 — env 폴백이 없으면 러너 배치가 그 값을 못 싣는다."""
    from orchestration.store_memory import InMemoryJobStore

    store = InMemoryJobStore()
    sink = CollectingAlertSink()
    submit_and_run(
        _deps(tmp_path, store, sink),
        ["--job-type", "onboarding", "--anime-id", "999"],
        {"YRIS_REQUESTED_BY": "박발주"},
    )

    assert [r.requested_by for r in job_status_rows(store, 999)] == ["박발주"]
