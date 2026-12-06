"""케이스 20·21 — 잡 설정 주입·스냅샷 / config 부재 거부(코드 기본값 금지).

대상: `orchestration.config` 로더 + lifecycle의 스냅샷 기록. 필수 배정 결손·활성 프로파일 부재는
명시 거부(빈 실행 금지)이며 코드 기본값을 쓰지 않는다.
"""

from __future__ import annotations

import pathlib

import pytest
from orchestration.config import build_snapshot, load_active_profile
from orchestration.errors import JobRejected
from orchestration.job import JobStatus, JobType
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

_VALID_DOC = {
    "profiles": {
        "default": {
            "models": {
                "generation": "gemini-3.5-flash",
                "scoring": "gemini-3.1-pro",
                "subtitle_derive": "gemini-3.1-pro",
                "embedding": "gemini-embedding-001",
            },
            "providers": {
                "generation": "google",
                "scoring": "openai",
                "subtitle_derive": "openai",
                "embedding": "google",
            },
            "runner": {"unit_workers": 4},
            "thresholds": {
                "stale_seconds": 3600,
                "enrich_threshold_t": 0.85,
                "isolation_transition_ratio": {"default": 0.2},
            },
        }
    }
}


def test_load_active_profile_returns_full_snapshot_when_complete() -> None:
    snap = build_snapshot(_VALID_DOC, "default")
    assert snap.models["subtitle_derive"] == "gemini-3.1-pro"
    assert snap.providers["subtitle_derive"] == "openai"
    assert snap.stale_seconds == 3600
    assert snap.enrich_threshold_t == 0.85
    assert snap.transition_ratio_for("materialize") == 0.2
    assert snap.unit_workers == 4


@pytest.mark.parametrize(
    "mutate",
    [
        pytest.param(lambda d: d["profiles"].pop("default"), id="profile-absent"),
        pytest.param(
            lambda d: d["profiles"]["default"]["models"].pop("subtitle_derive"),
            id="model-role-missing",
        ),
        pytest.param(
            lambda d: d["profiles"]["default"]["thresholds"].pop("stale_seconds"),
            id="stale-seconds-missing",
        ),
        pytest.param(
            lambda d: d["profiles"]["default"]["thresholds"].pop("isolation_transition_ratio"),
            id="transition-ratio-missing",
        ),
        pytest.param(
            lambda d: d["profiles"]["default"].pop("providers"), id="providers-section-missing"
        ),
        pytest.param(
            lambda d: d["profiles"]["default"]["providers"].pop("scoring"),
            id="provider-role-missing",
        ),
        pytest.param(
            lambda d: d["profiles"]["default"]["providers"].update({"scoring": "mistral"}),
            id="provider-unsupported",
        ),
        pytest.param(
            lambda d: d["profiles"]["default"]["providers"].update({"subtitle_derive": "google"}),
            id="same-model-two-providers",
        ),
        pytest.param(lambda d: d["profiles"]["default"].pop("runner"), id="runner-section-missing"),
        pytest.param(
            lambda d: d["profiles"]["default"]["runner"].pop("unit_workers"),
            id="unit-workers-missing",
        ),
        pytest.param(
            lambda d: d["profiles"]["default"]["runner"].update({"unit_workers": 0}),
            id="unit-workers-zero",
        ),
    ],
)
def test_build_snapshot_rejects_when_required_assignment_missing(mutate) -> None:
    import copy

    doc = copy.deepcopy(_VALID_DOC)
    mutate(doc)
    with pytest.raises(JobRejected):
        build_snapshot(doc, "default")


def _with_optional_roles(**overrides):
    import copy

    doc = copy.deepcopy(_VALID_DOC)
    body = doc["profiles"]["default"]
    body["models"].update({"subtitle_synopsis": "gpt-6.1-sol", "subtitle_verify": "gemini-3.8-flash"})
    body["providers"].update({"subtitle_synopsis": "openai", "subtitle_verify": "google"})
    for path, value in overrides.items():
        section, role = path.split(".")
        if value is None:
            body[section].pop(role)
        else:
            body[section][role] = value
    return doc


def test_build_snapshot_carries_optional_roles_only_when_written() -> None:
    """선택 용도는 적혀 있으면 스냅샷에 실리고, 없으면 스냅샷에도 없다(코드 기본값으로 채우지 않는다)."""
    with_roles = build_snapshot(_with_optional_roles(), "default")
    assert with_roles.models["subtitle_synopsis"] == "gpt-6.1-sol"
    assert with_roles.providers["subtitle_verify"] == "google"
    assert with_roles.as_snapshot()["models"]["subtitle_verify"] == "gemini-3.8-flash"

    without = build_snapshot(_VALID_DOC, "default")
    assert "subtitle_synopsis" not in without.models
    assert set(without.providers) == set(without.models)


@pytest.mark.parametrize(
    "overrides",
    [
        pytest.param({"models.subtitle_synopsis": "  "}, id="optional-model-blank"),
        pytest.param({"providers.subtitle_verify": None}, id="optional-provider-missing"),
        pytest.param({"providers.subtitle_verify": "mistral"}, id="optional-provider-unsupported"),
        pytest.param({"models.subtitle_verify": None}, id="provider-without-model"),
        pytest.param(
            {"models.subtitle_verify": "gemini-3.5-flash", "providers.subtitle_verify": "openai"},
            id="optional-shares-a-model-with-another-provider",
        ),
    ],
)
def test_build_snapshot_rejects_a_broken_optional_role(overrides) -> None:
    """선택 용도도 필수 용도와 같은 규율 — 빈 값·짝 없는 provider·한 모델 두 provider는 거부."""
    with pytest.raises(JobRejected):
        build_snapshot(_with_optional_roles(**overrides), "default")


def test_load_active_profile_rejects_when_file_absent(tmp_path) -> None:
    with pytest.raises(JobRejected):
        load_active_profile(str(tmp_path / "no-such.toml"), "default")


def test_submit_records_model_and_threshold_snapshot_on_pipeline_job(tmp_path) -> None:
    # 케이스 20 — 정상 config → 모델·임계·T가 pipeline_job 스냅샷에 기록.
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    outputs = OutputStore()
    deps = make_deps(
        store,
        write_config(tmp_path),
        nodes=full_registry(episodes=[1, 2], outputs=outputs),
        clock=MutableClock(),
        id_gen=seq_id_gen(),
    )
    result = submit_and_run(deps, ["--job-type", "onboarding", "--anime-id", "42"], {})

    assert result.status is JobStatus.SUCCEEDED
    snapshot = store.get_job(result.job_id).config_snapshot
    assert snapshot["models"]["subtitle_derive"] == "gemini-3.1-pro"
    assert snapshot["enrich_threshold_t"] == 0.85
    assert snapshot["isolation_transition_ratio"]["default"] == 0.2
    assert snapshot["unit_workers"] == 1  # 러너 유닛 워커 수도 스냅샷 축이다(감사·재현)


def test_submit_rejects_and_records_failed_row_when_profile_absent(tmp_path) -> None:
    # 케이스 21 — 활성 프로파일 없음 → 잡 거부(코드 기본값 사용 0), failed 행 기록.
    store = InMemoryJobStore()
    store.put_onboarding_config(onboarding_config(42))
    config_path = write_config(tmp_path, profile="other")  # 'default' 프로파일 부재
    deps = make_deps(
        store,
        config_path,
        nodes=full_registry(episodes=[1], outputs=OutputStore()),
        clock=MutableClock(),
        id_gen=seq_id_gen(),
    )
    result = submit_and_run(deps, ["--job-type", "onboarding", "--anime-id", "42"], {})

    assert result.exit_code != 0
    job = store.get_job(result.job_id)
    assert job.status is JobStatus.FAILED
    assert job.job_type is JobType.ONBOARDING
    assert job.config_snapshot is None  # 코드 기본값 사용 0 — 실행 진입 자체가 없다.
    assert store.stage_states(job.job_id)  # 단계 맵은 있으나 전부 pending.
    assert all(s.status.value == "pending" for s in store.stage_states(job.job_id).values())


def test_review_only_defaults_to_false_when_runner_omits_it(tmp_path) -> None:
    snapshot = load_active_profile(write_config(tmp_path), "default")
    assert snapshot.review_only is False
    assert snapshot.as_snapshot()["review_only"] is False


def test_review_only_is_loaded_and_snapshotted_when_declared(tmp_path) -> None:
    snapshot = load_active_profile(write_config(tmp_path, review_only=True), "default")
    assert snapshot.review_only is True
    assert snapshot.as_snapshot()["review_only"] is True


@pytest.mark.parametrize("value", ['"yes"', "1"], ids=["string", "int"])
def test_review_only_rejects_non_boolean_values(tmp_path, value) -> None:
    path = tmp_path / "pipeline.toml"
    base = pathlib.Path(write_config(tmp_path)).read_text(encoding="utf-8")
    text = base.replace("unit_workers = 1\n", f"unit_workers = 1\nreview_only = {value}\n")
    path.write_text(text, encoding="utf-8")
    with pytest.raises(JobRejected, match="review_only"):
        load_active_profile(str(path), "default")


def test_defer_embedding_defaults_to_false_when_runner_omits_it(tmp_path) -> None:
    snapshot = load_active_profile(write_config(tmp_path, review_only=True), "default")
    assert snapshot.defer_embedding is False
    assert snapshot.as_snapshot()["defer_embedding"] is False


def test_defer_embedding_is_loaded_and_snapshotted_with_review_only(tmp_path) -> None:
    path = write_config(tmp_path, review_only=True, defer_embedding=True)
    snapshot = load_active_profile(path, "default")
    assert snapshot.defer_embedding is True
    assert snapshot.as_snapshot()["defer_embedding"] is True


def test_defer_embedding_without_review_only_is_rejected(tmp_path) -> None:
    """새 회차를 만드는 잡은 임베딩 없이 돌 수 없다 — 검수 전용이 아닌 프로파일에서 켜면 로드에서 거부한다."""
    with pytest.raises(JobRejected, match="defer_embedding"):
        load_active_profile(write_config(tmp_path, defer_embedding=True), "default")


@pytest.mark.parametrize("value", ['"yes"', "1"], ids=["string", "int"])
def test_defer_embedding_rejects_non_boolean_values(tmp_path, value) -> None:
    path = tmp_path / "pipeline.toml"
    base = pathlib.Path(write_config(tmp_path, review_only=True)).read_text(encoding="utf-8")
    text = base.replace("review_only = true\n", f"review_only = true\ndefer_embedding = {value}\n")
    path.write_text(text, encoding="utf-8")
    with pytest.raises(JobRejected, match="defer_embedding"):
        load_active_profile(str(path), "default")


# ── 거절 대체 배정 ────────────────────────────────────────────────────
def _with_fallback(model: str, provider: str) -> dict:
    import copy

    doc = copy.deepcopy(_VALID_DOC)
    body = doc["profiles"]["default"]
    body["models"]["generation_refusal_fallback"] = model
    body["providers"]["generation_refusal_fallback"] = provider
    return doc


def test_build_snapshot_accepts_a_refusal_fallback_on_the_generation_provider() -> None:
    doc = _with_fallback("fallback-model", _VALID_DOC["profiles"]["default"]["providers"]["generation"])
    snap = build_snapshot(doc, "default")
    assert snap.models["generation_refusal_fallback"] == "fallback-model"


@pytest.mark.parametrize(
    "role",
    ["generation", "scoring"],
    ids=["same-as-generation", "same-as-scoring"],
)
def test_build_snapshot_rejects_a_refusal_fallback_equal_to_the_generation_or_scoring_model(role) -> None:
    """채점 모델로 대체하면 만드는 쪽과 판정하는 쪽이 같은 모델이 된다 — 생성·채점 분리 위반."""
    body = _VALID_DOC["profiles"]["default"]
    doc = _with_fallback(body["models"][role], body["providers"][role])
    with pytest.raises(JobRejected, match="generation_refusal_fallback"):
        build_snapshot(doc, "default")


def test_build_snapshot_rejects_a_refusal_fallback_on_another_provider() -> None:
    body = _VALID_DOC["profiles"]["default"]
    other = next(p for p in ("google", "openai", "anthropic") if p != body["providers"]["generation"])
    with pytest.raises(JobRejected, match="generation_refusal_fallback"):
        build_snapshot(_with_fallback("fallback-model", other), "default")
