"""케이스 24 — Langfuse 기록 실패 비차단.

페이크 클라이언트 기록 실패 시 경고 마커만 남기고 게이트 판정을 바꾸지 않는다(권위 = 기준선 파일).
"""

from __future__ import annotations

from evalset.langfuse import record_scores
from evalset.schema import CaseLayer
from evalset.scoring import CaseOutcome

from tests.support.eval_builders import FailingLangfuse, RecordingLangfuse


def _outcomes() -> list[CaseOutcome]:
    return [
        CaseOutcome(
            case_id="fdh-90-ev-1",
            passed=True,
            score=0.9,
            errored=False,
            executed_layers=(CaseLayer.RULE,),
            checklist_deferred=False,
        )
    ]


def test_record_scores_records_to_langfuse_by_prompt_hash() -> None:
    """정상 경로 — 케이스별 점수를 프롬프트 해시별로 기록한다(음성 대조)."""
    recorder = RecordingLangfuse()
    result = record_scores(recorder, _outcomes(), prompt_hashes={"fdh-90-ev-1": "sha256:abc"})
    assert result.recorded == 1
    assert recorder.records[0].prompt_hash == "sha256:abc"
    assert not result.warnings


def test_record_scores_failure_is_non_blocking_warning_only() -> None:
    """기록 실패는 경고 마커만 — 예외를 던지지 않고 게이트에 영향 없다(케이스 24)."""
    result = record_scores(FailingLangfuse(), _outcomes())
    assert result.recorded == 0
    assert result.warnings  # 경고 마커만.
    assert "fdh-90-ev-1" in result.warnings[0]
