"""블록 선택 전제 — 원천 선언이 없는 블록을 고른 온보딩은 명시 거부.

대상: `orchestration.block_prereq` + 그 판별식을 소비하는 온보딩 config 검증(`lifecycle`).
삽입곡 블록은 회차 줄거리에서 나오지 않는다(회차 페이지에 음악 정보 원리적 부재) — 원천이
선언되지 않은 작품에서 고르면 조용한 0이거나 전량 격리다. 결정적(LLM 무관여).

원천 선언은 **소스 토글이 아니라 등록 설정의 자기 축**이고 값이 어휘다 — 원천이 갈아 끼워질 때
값을 하나 더하는 것으로 끝나게 하기 위해서다.
"""

from __future__ import annotations

import dataclasses

from orchestration.block_prereq import (
    MUSIC_SOURCE_EPISODE_INFOBOX,
    MUSIC_SOURCE_MANUAL,
    MUSIC_SOURCE_NONE,
    MUSIC_SOURCE_WIKI_CATALOG,
    MUSIC_SOURCES,
    block_is_deterministic,
    block_is_wired,
    normalize_music_source,
    unwired_blocks,
)
from orchestration.job import JobStatus
from orchestration.lifecycle import submit_and_run
from orchestration.store_memory import InMemoryJobStore

from tests.support.builders import onboarding_config, seq_id_gen
from tests.test_lifecycle import _deps

_MUSIC = "music-releases"


def test_music_block_needs_a_declared_song_source() -> None:
    """곡 목록 원천 2채널 중 어느 하나로 선언돼 있으면 배선이다(선언 없음 = 미배선)."""
    assert block_is_wired(_MUSIC, MUSIC_SOURCE_NONE) is False
    assert block_is_wired(_MUSIC, MUSIC_SOURCE_WIKI_CATALOG) is True
    assert block_is_wired(_MUSIC, MUSIC_SOURCE_MANUAL) is True


def test_unknown_music_source_value_is_read_as_no_source() -> None:
    """모르는 값을 「원천 있음」으로 읽으면 가드가 무증상으로 꺼진다 — 읽기는 fail-safe로 접는다."""
    assert normalize_music_source("animethemes") == MUSIC_SOURCE_NONE
    assert normalize_music_source(None) == MUSIC_SOURCE_NONE
    assert block_is_wired(_MUSIC, "made-up") is False


def test_music_source_vocabulary_is_the_axis_not_a_boolean() -> None:
    """원천은 갈아 끼운다 — 값이 어휘라야 새 원천이 값 하나 추가로 끝난다.

    회차 인포박스가 그 예다: 작품 음악 표는 사람이 문서 이름과 절 이름을 먼저 등록해야 하는데,
    회차 문서는 이미 읽고 있으므로 그 렌더 결과에서 곡 칸만 더 보면 선행 설정이 사라진다.
    """
    assert MUSIC_SOURCES == (
        MUSIC_SOURCE_NONE,
        MUSIC_SOURCE_WIKI_CATALOG,
        MUSIC_SOURCE_MANUAL,
        MUSIC_SOURCE_EPISODE_INFOBOX,
    )


def test_music_block_is_deterministic_only_when_a_song_source_is_declared() -> None:
    """결정론 원천이 선 작품에서만 06이 LLM 추출 대상에서 빠진다(체인 충돌 차단)."""
    assert block_is_deterministic(_MUSIC, MUSIC_SOURCE_NONE) is False
    assert block_is_deterministic(_MUSIC, MUSIC_SOURCE_MANUAL) is True
    assert block_is_deterministic(_MUSIC, MUSIC_SOURCE_WIKI_CATALOG) is True
    assert block_is_deterministic(_MUSIC, MUSIC_SOURCE_EPISODE_INFOBOX) is True
    # 줄거리 추출로 완결되는 블록은 어떤 선언으로도 결정론 원천이 되지 않는다.
    assert block_is_deterministic("clue-board", MUSIC_SOURCE_WIKI_CATALOG) is False


def test_blocks_without_a_source_prerequisite_are_always_wired() -> None:
    # 줄거리 추출로 완결되는 블록은 전제가 없다(표 밖 = 통과).
    assert block_is_wired("episode-summary", MUSIC_SOURCE_NONE) is True


def test_unwired_blocks_reports_only_the_selected_ones_in_order() -> None:
    selection = ("character-graph", _MUSIC, "episode-summary")
    assert unwired_blocks(selection, MUSIC_SOURCE_NONE) == (_MUSIC,)
    assert unwired_blocks(("character-graph",), MUSIC_SOURCE_NONE) == ()


def test_onboarding_with_an_unwired_block_is_rejected_before_any_step_runs(tmp_path) -> None:
    """원천 선언 없는 06 선택 온보딩은 실행 0으로 거부된다(failed 행 + 사유)."""
    store = InMemoryJobStore()
    config = onboarding_config(42)
    store.put_onboarding_config(
        dataclasses.replace(config, block_selection=(*config.block_selection, _MUSIC))
    )
    result = submit_and_run(
        _deps(store, tmp_path), ["--job-type", "onboarding", "--anime-id", "42"], {}
    )
    assert result.exit_code != 0
    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED
    assert _MUSIC in job.failure_reason
    assert store.last_step_update(job.job_id) is None  # 실행 0(빈 산출 잡 방지)


def test_onboarding_without_the_unwired_block_still_runs(tmp_path) -> None:
    # 가드가 정상 선택 집합을 막지 않는다(거부 조건은 미배선 블록 선택 하나뿐).
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    result = submit_and_run(
        _deps(store, tmp_path), ["--job-type", "onboarding", "--anime-id", "42"], {}
    )
    assert result.status is JobStatus.SUCCEEDED


def test_increment_is_not_guarded_by_the_block_prerequisite(tmp_path) -> None:
    """가드는 **온보딩 시점**의 블록 선택에만 건다(문면) — 증분은 기존 선택을 상속한다.

    선택 집합을 정하는 자리가 온보딩이라 거부도 거기서 한다. 이미 06을 안고 온보딩된 작품의 증분을
    막을지는 문면 확정 대기다(보고 대상) — 지금은 막지 않는다는 것을 못 박아 둔다.
    """
    store = InMemoryJobStore()
    config = onboarding_config(42)
    store.put_onboarding_config(config)  # 온보딩은 전제 충족 상태로 통과시킨다.
    submit_and_run(
        _deps(store, tmp_path, id_gen=seq_id_gen(start=1)),
        ["--job-type", "onboarding", "--anime-id", "42"],
        {},
    )
    # 이후 그 작품 설정에 06이 들어온 상태(원천은 여전히 미배선).
    store.put_onboarding_config(
        dataclasses.replace(config, block_selection=(*config.block_selection, _MUSIC))
    )
    result = submit_and_run(
        _deps(store, tmp_path, id_gen=seq_id_gen(start=100)),
        ["--job-type", "incremental", "--anime-id", "42"],
        {},
    )
    assert _MUSIC not in (result.reason or "")
