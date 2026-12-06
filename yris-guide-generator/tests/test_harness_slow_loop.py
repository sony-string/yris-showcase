"""느린 루프 —(루브릭 해시 변경 → 무효화·재채점 트리거)·(롤백)·(드리프트 경보).

대상: `harness.slow_loop`·`harness.rubric`·`llm.prompts_harness`.
"""

from __future__ import annotations

from harness.quality_review import build_record
from harness.slow_loop import (
    RegressionGate,
    detect_drift,
    holdout_rescore_required,
    stale_scorings,
)
from harness.verdict import Decision
from harness.vocab import Layer
from llm.prompts_harness import HarnessPromptStore


def _record(rubric_hash: str, target_key: str):
    return build_record(
        anime_id=1,
        layer=Layer.DELTA,
        block="episode-summary",
        target_kind="card",
        target_key=target_key,
        target_content_id=f"{target_key}-content",
        episode_ordinal=3,
        decision=Decision.PASS,
        confidence=0.9,
        stop_reason="pass",
        rubric_hash=rubric_hash,
    )


# ──: 퓨샷/루브릭 편집 → 루브릭 해시 변경 → 무효화 + 홀드아웃 재채점 ──
def test_fewshot_edit_changes_rubric_hash_and_triggers_holdout_rescore() -> None:
    base = HarnessPromptStore().version("delta", "per_card")
    edited = HarnessPromptStore(fewshot={("delta", "per_card"): ["예시 1"]}).version("delta", "per_card")
    assert base != edited
    assert holdout_rescore_required(base, edited) is True


def test_rubric_change_invalidates_old_scorings() -> None:
    records = [_record("old-hash", "k1"), _record("new-hash", "k2")]
    stale = stale_scorings(records, current_rubric_hash="new-hash")
    assert [r.rubric_hash for r in stale] == ["old-hash"]


def test_same_rubric_does_not_trigger_rescore() -> None:
    assert holdout_rescore_required("h1", "h1") is False


def test_version_changes_when_judge_output_schema_changes(monkeypatch) -> None:
    # 결함 2: version이 조립 프롬프트 전문 기준이면 JUDGE_OUTPUT_SCHEMA 변경 시 해시가 바뀐다.
    import llm.prompts_harness as ph

    base = ph.HarnessPromptStore().version("delta", "per_card")
    monkeypatch.setattr(ph, "JUDGE_OUTPUT_SCHEMA", {"confidence": "schema-changed"})
    assert ph.HarnessPromptStore().version("delta", "per_card") != base


def test_version_changes_when_judge_criteria_change(monkeypatch) -> None:
    # 결함 2: criterion 화이트리스트(vocab 파생)도 해시에 포함 — 변경 시 무효화·재채점 트리거.
    import llm.prompts_harness as ph

    base = ph.HarnessPromptStore().version("delta", "per_card")
    monkeypatch.setattr(ph, "judge_criteria_for", lambda _layer: frozenset({"totally_different"}))
    assert ph.HarnessPromptStore().version("delta", "per_card") != base


# ──: 홀드아웃 일치율 하락 → 롤백 신호 ────────────────────────────
def test_regression_gate_signals_rollback_on_agreement_drop() -> None:
    gate = RegressionGate(baseline_agreement=0.9)
    assert gate.rolled_back(0.8) is True
    assert gate.rolled_back(0.9) is False  # 동률은 통과.
    assert gate.rolled_back(0.95) is False


# ──: 블록별 pass율 급변 → 드리프트 경보(임계 = 운영 🔴) ─────────────
def test_detect_drift_flags_block_with_sudden_pass_rate_change() -> None:
    alerts = detect_drift(
        {"episode-summary": 0.9, "battle-record": 0.8},
        {"episode-summary": 0.5, "battle-record": 0.82},
        threshold=0.2,
    )
    assert {a.block for a in alerts} == {"episode-summary"}


def test_detect_drift_silent_within_threshold() -> None:
    alerts = detect_drift({"episode-summary": 0.9}, {"episode-summary": 0.85}, threshold=0.2)
    assert alerts == []
