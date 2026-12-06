"""자막 운영 임계 config 주입 + T 운영(위치·S 자동화 잠금) — 태스크 6 검증.

대상: `pipeline.subtitle.config`. 운영 임계(재현율 하한·K·버퍼 k)는 잡 설정 주입(코드 기본값 금지).
T 위치 = 파이프라인 config(잡 설정) + pipeline_job 스냅샷. SC-1 온보딩 = 자동화 잠금(T=1.0).
"""

from __future__ import annotations

import pathlib

import pytest
from orchestration.config import load_active_profile
from orchestration.errors import JobRejected
from pipeline.subtitle.config import build_subtitle_config, load_subtitle_config

_CONFIG = pathlib.Path(__file__).resolve().parent.parent / "config" / "pipeline.example.toml"


def test_load_subtitle_config_reads_operating_thresholds_from_profile() -> None:
    # 자막 운영 임계는 config [profiles.<p>.subtitle]에서 주입(위치·채널 강제).
    cfg = load_subtitle_config(_CONFIG, "default")
    assert 0 < cfg.recall_signal_ratio < 1
    assert cfg.derive_retry_k > 0
    assert cfg.buffer_k > 0
    assert cfg.enrich_repair_k == 2  # 확정값
    assert cfg.enrich_retry_k > 0  # 보강 구조화 생성 실패 시 결정적 재호출 K
    assert 0 < cfg.enrich_reject_alert_ratio <= 1  # 반려율 경보선(관측 전용)


def test_enrich_observability_knobs_fall_back_without_breaking_existing_profiles() -> None:
    """이미 배포된 프로파일에 새 키가 없다 — 필수로 잡으면 기존 설정이 통째로 거부된다."""
    doc = {"profiles": {"p": {"subtitle": {"recall_signal_ratio": 0.02, "derive_retry_k": 2, "buffer_k": 2}}}}
    cfg = build_subtitle_config(doc, "p")
    assert (cfg.enrich_retry_k, cfg.enrich_reject_alert_ratio) == (2, 0.5)


_K_IDS = ("zero", "negative", "float", "string", "bool")


@pytest.mark.parametrize("value", [0, -1, 1.5, "2", True], ids=_K_IDS)
def test_invalid_enrich_retry_k_is_rejected(value) -> None:
    doc = {
        "profiles": {
            "p": {
                "subtitle": {
                    "recall_signal_ratio": 0.02, "derive_retry_k": 2, "buffer_k": 2,
                    "enrich_retry_k": value,
                }
            }
        }
    }
    with pytest.raises(JobRejected):
        build_subtitle_config(doc, "p")


def test_derive_recall_retry_k_defaults_to_off_and_accepts_zero() -> None:
    """산출량 미달 재호출은 파싱 실패 K와 따로이고, 키가 없으면 끈다 — 결손이 비용을 늘리는 쪽으로 읽히면
    안 된다(같은 K를 공유하던 동안 운영은 미달마다 두 번 더 불렀다)."""
    base = {"recall_signal_ratio": 0.02, "derive_retry_k": 2, "buffer_k": 2}
    absent = build_subtitle_config({"profiles": {"p": {"subtitle": base}}}, "p")
    explicit = build_subtitle_config(
        {"profiles": {"p": {"subtitle": {**base, "derive_recall_retry_k": 3}}}}, "p"
    )
    zero = build_subtitle_config({"profiles": {"p": {"subtitle": {**base, "derive_recall_retry_k": 0}}}}, "p")
    assert (absent.derive_recall_retry_k, absent.derive_retry_k) == (0, 2)
    assert explicit.derive_recall_retry_k == 3
    assert zero.derive_recall_retry_k == 0


@pytest.mark.parametrize("value", [-1, 1.5, "2", True], ids=("negative", "float", "string", "bool"))
def test_invalid_derive_recall_retry_k_is_rejected(value) -> None:
    doc = {
        "profiles": {
            "p": {
                "subtitle": {
                    "recall_signal_ratio": 0.02, "derive_retry_k": 2, "buffer_k": 2,
                    "derive_recall_retry_k": value,
                }
            }
        }
    }
    with pytest.raises(JobRejected):
        build_subtitle_config(doc, "p")


_ALERT_IDS = ("zero", "negative", "above_one", "string", "bool")


@pytest.mark.parametrize("value", [0, -0.1, 1.5, "0.5", True], ids=_ALERT_IDS)
def test_invalid_enrich_reject_alert_ratio_is_rejected(value) -> None:
    # 0이면 경보가 상시, 1 초과면 영영 안 뜬다 — 어느 쪽도 관측 채널로 못 쓴다.
    doc = {
        "profiles": {
            "p": {
                "subtitle": {
                    "recall_signal_ratio": 0.02, "derive_retry_k": 2, "buffer_k": 2,
                    "enrich_reject_alert_ratio": value,
                }
            }
        }
    }
    with pytest.raises(JobRejected):
        build_subtitle_config(doc, "p")


def test_sc1_onboarding_lock_profile_sets_unreachable_t() -> None:
    # SC-1 온보딩 자동화 잠금 = T 통과 불가 상한(1.0 — 자동 promote 0, 단계 ①).
    snapshot = load_active_profile(_CONFIG, "sc1_onboarding_lock")
    assert snapshot.enrich_threshold_t == 1.0  # 통과 불가 상한(코드 단락 T≥1.0)
    # pipeline_job 스냅샷에 T가 실려 잡 단위 감사 가능(F8 — 어떤 T로 판정했는지).
    assert snapshot.as_snapshot()["enrich_threshold_t"] == 1.0


def test_missing_subtitle_section_is_rejected_no_code_default() -> None:
    # 코드 기본값 금지 — [subtitle] 결손이면 명시 거부(빈 실행 금지).
    doc = {"profiles": {"p": {"models": {}, "thresholds": {}}}}  # subtitle 결손
    with pytest.raises(JobRejected):
        build_subtitle_config(doc, "p")


_RATIO_IDS = ("zero", "one", "above_one", "negative", "string", "bool")


def test_invalid_subtitle_threshold_is_rejected() -> None:
    # 필수 임계 무효(0 이하·비정수)면 거부.
    doc = {
        "profiles": {
            "p": {"subtitle": {"recall_signal_ratio": 0.02, "derive_retry_k": 0, "buffer_k": 2}}
        }
    }
    with pytest.raises(JobRejected):
        build_subtitle_config(doc, "p")


@pytest.mark.parametrize("ratio", [0, 1, 1.5, -0.1, "0.02", True], ids=_RATIO_IDS)
def test_recall_signal_ratio_outside_the_open_unit_interval_is_rejected(ratio) -> None:
    """비율이라 1 이상은 무의미하다 — 사실 수가 대사 줄 수를 넘으라는 요구가 된다.

    0 이하도 마찬가지로 신호가 영영 안 뜨는 설정이라, 조용히 받아 주면 「신호 0건」이 건강한 상태로
    읽힌다. 코드 기본값을 두지 않는 규율과 같은 이유로 명시 거부한다.
    """
    doc = {
        "profiles": {
            "p": {"subtitle": {"recall_signal_ratio": ratio, "derive_retry_k": 2, "buffer_k": 2}}
        }
    }
    with pytest.raises(JobRejected):
        build_subtitle_config(doc, "p")


def test_missing_recall_signal_ratio_is_rejected_no_code_default() -> None:
    doc = {"profiles": {"p": {"subtitle": {"derive_retry_k": 2, "buffer_k": 2}}}}
    with pytest.raises(JobRejected):
        build_subtitle_config(doc, "p")
