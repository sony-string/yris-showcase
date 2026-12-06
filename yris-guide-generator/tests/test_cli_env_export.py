"""cli 진입의 argv → 프로세스 환경 승격 — 지연 조립이 읽는 바로 그 env를 검증한다.

실측 사고 2회의 회귀 고정: 프로덕션 조립은 지연 레지스트리 경로에서 `os.environ`을
**직접** 읽는다(`pipeline.assembly`의 provider 호출). 병합 뷰를 함수 인자로 전달한
1차 수정은 그 경로에 닿지 않아, argv 단일 채널(어드민 발주)의 작품 축이 여전히
조립에 안 보였다. 그래서 이 테스트는 뷰 함수가 아니라 **main() 실행 후의
os.environ**을 단정한다 — 승격이 빠지면 여기서 바로 무너진다.
"""

import os

from observability.trace import CollectingAlertSink
from orchestration.cli import main
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import (
    MutableClock,
    OutputStore,
    full_registry,
    make_deps,
    onboarding_config,
    seq_id_gen,
    write_config,
)

_PARAM_KEYS = ("YRIS_JOB_TYPE", "YRIS_ANIME_ID", "YRIS_EPISODE_RANGE")


def test_main_exports_argv_parameters_into_process_environment(tmp_path):
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    deps = make_deps(
        store,
        write_config(tmp_path),
        nodes=full_registry(episodes=[1, 2], outputs=OutputStore()),
        alert_sink=CollectingAlertSink(),
        clock=MutableClock(),
        id_gen=seq_id_gen(),
    )
    saved = {key: os.environ.get(key) for key in _PARAM_KEYS}
    try:
        exit_code = main(
            ["--job-type", "onboarding", "--anime-id", "42", "--episode-range", "1-2"],
            deps=deps,
        )
        # 지연 조립(os.environ 직독)이 보게 되는 값 — 함수 인자 뷰가 아니라 환경 실물.
        assert os.environ["YRIS_ANIME_ID"] == "42"
        assert os.environ["YRIS_JOB_TYPE"] == "onboarding"
        assert os.environ["YRIS_EPISODE_RANGE"] == "1-2"
        assert exit_code == 0  # 픽스처 노드 완주 — 승격이 파서·러너 경로를 깨지 않는다
    finally:
        for key, value in saved.items():
            if value is None:
                os.environ.pop(key, None)
            else:
                os.environ[key] = value


def test_main_with_malformed_argv_leaves_environment_untouched(tmp_path):
    """형식 오류 argv는 승격 없이 파서 거부 경로로 — 환경 오염 0."""
    store = InMemoryJobStore()
    deps = make_deps(
        store,
        write_config(tmp_path),
        nodes=full_registry(episodes=[1], outputs=OutputStore()),
        alert_sink=CollectingAlertSink(),
        clock=MutableClock(),
        id_gen=seq_id_gen(),
    )
    saved = {key: os.environ.get(key) for key in _PARAM_KEYS}
    try:
        exit_code = main(["--unknown-flag", "x"], deps=deps)
        assert exit_code != 0
        for key in _PARAM_KEYS:
            assert os.environ.get(key) == saved[key]
    finally:
        for key, value in saved.items():
            if value is None:
                os.environ.pop(key, None)
            else:
                os.environ[key] = value
