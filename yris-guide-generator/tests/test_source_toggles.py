"""소스 토글 소비 배선 — 등록 설정(`onboarding_config`)이 정본, 잡 단위 덮어쓰기는 폐지.

등록 토글이 잡 스냅샷을 거쳐 어댑터 게이트까지 닿는지, 그리고 RunTask 덮어쓰기 지정이 **명시
거부**되는지를 본다 — 조립(이미지 스토어 선택 가드)은 등록 설정을 직접 읽는데 덮어쓰기는 노드
런타임에만 닿아, 허용하면 같은 토글이 두 자리에서 다른 값을 보게 된다(가드 우회).
"""

from __future__ import annotations

from adapters.anilist import SOURCE_ID as ANILIST_IMAGE
from adapters.base import resolve_active
from adapters.subs import SOURCE as SUBS
from observability.trace import CollectingAlertSink
from orchestration.lifecycle import submit_and_run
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

_ANIME = 42


def _run(store, tmp_path, argv):
    deps = make_deps(
        store,
        write_config(tmp_path),
        nodes=full_registry(episodes=[1, 2], outputs=OutputStore()),
        alert_sink=CollectingAlertSink(),
        clock=MutableClock(),
        id_gen=seq_id_gen(),
    )
    result = submit_and_run(deps, argv, {})
    record = store.get_job(result.job_id)
    return record.spec.source_toggles


def _argv(*extra: str) -> list[str]:
    return ["--job-type", "onboarding", "--anime-id", str(_ANIME), *extra]


def test_onboarding_config_toggles_apply_when_runtask_omits_them(tmp_path) -> None:
    store = InMemoryJobStore()
    store.put_onboarding_config(
        onboarding_config(_ANIME, source_toggles={ANILIST_IMAGE: True})
    )

    toggles = _run(store, tmp_path, _argv())

    assert toggles == {ANILIST_IMAGE: True}
    # 어댑터 게이트가 그 값을 그대로 소비한다(이미지 어댑터 기본은 fail-safe 비활성).
    assert resolve_active(ANILIST_IMAGE, toggles, default=False) is True


def test_a_runtask_toggle_override_is_rejected_at_the_job_parameter(tmp_path) -> None:
    """잡 단위 덮어쓰기는 명시 거부다 — 받아서 무시하면 「껐다고 믿는 채로 켜져 있는」 상태가
    어디에도 드러나지 않고, 받아서 적용하면 조립의 이미지 스토어 선택 가드를 우회한다."""
    store = InMemoryJobStore()
    store.put_onboarding_config(
        onboarding_config(_ANIME, source_toggles={ANILIST_IMAGE: True, SUBS: True})
    )

    result = submit_and_run(
        make_deps(
            store,
            write_config(tmp_path),
            nodes=full_registry(episodes=[1, 2], outputs=OutputStore()),
            alert_sink=CollectingAlertSink(),
            clock=MutableClock(),
            id_gen=seq_id_gen(),
        ),
        _argv("--source-toggles", f"{ANILIST_IMAGE}=off"),
        {},
    )

    assert result.exit_code != 0
    assert "폐지" in store.get_job(result.job_id).failure_reason


def test_absent_config_toggles_fall_back_to_the_adapter_default(tmp_path) -> None:
    """설정에 토글이 없으면 어댑터별 코드 기본으로 떨어진다 — 이미지 어댑터는 비활성(저작권 fail-safe)."""
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(_ANIME))

    toggles = _run(store, tmp_path, _argv())

    assert toggles == {}
    assert resolve_active(ANILIST_IMAGE, toggles, default=False) is False


def test_a_toggle_name_outside_the_vocabulary_is_rejected_at_the_job_parameter(tmp_path) -> None:
    """어휘 밖 이름도 같은 폐지 거부로 떨어진다 — 지정 자체가 거부 사유라 오타 판별이 선행할
    이유가 없다(허용 지정이라는 것이 더는 없다)."""
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(_ANIME))

    result = submit_and_run(
        make_deps(
            store,
            write_config(tmp_path),
            nodes=full_registry(episodes=[1, 2], outputs=OutputStore()),
            alert_sink=CollectingAlertSink(),
            clock=MutableClock(),
            id_gen=seq_id_gen(),
        ),
        _argv("--source-toggles", "music_catalog=on"),
        {},
    )

    assert result.exit_code != 0
    assert "폐지" in store.get_job(result.job_id).failure_reason
