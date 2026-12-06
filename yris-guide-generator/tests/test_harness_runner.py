"""전 블록 러너 —(미등록 블록 채점 → 블록 인자화 동작, 하드코딩 분기 0).

대상: `harness.checkers`·`harness.scoring`·`harness.quality_review`. 블록 하드코딩 = 느린 루프 데이터
편중(리뷰 지적) — 검사기·채점 함수는 블록을 하드코딩하지 않는다.
"""

from __future__ import annotations

import pathlib

import harness.checkers
import harness.scoring
from harness.quality_review import build_record
from harness.verdict import Decision
from harness.vocab import Layer

from tests.support.harness_builders import PASS_JUDGE, batch, card, jf, judge_json, make_scorer

# 10 블록 타입(contracts.enums.BLOCK_TYPES) — 검사기·채점 함수에 이 이름이 나오면 하드코딩.
_BLOCK_NAMES = (
    "episode-summary",
    "character-graph",
    "season-summary",
    "clue-board",
    "timeline",
    "music-releases",
    "world-memo",
    "battle-record",
    "deduction-board",
    "ability-table",
)


def test_scoring_handles_unregistered_block_without_hardcoded_branch() -> None:
    scorer = make_scorer([judge_json(findings=[jf("topicality", "k1")])])
    verdict = scorer.score(
        layer="delta", mode="per_card", target=batch(card("k1", "content")), context={}
    )
    # 블록 타입을 전혀 모른 채 채점 — 블록 인자화 동작(하드코딩 분기 0).
    assert any(f.criterion == "topicality" for f in verdict.findings)


def test_scoring_passes_novel_block_target() -> None:
    scorer = make_scorer([PASS_JUDGE])
    verdict = scorer.score(
        layer="delta", mode="per_card", target=batch(card("k1", "content")), context={}
    )
    assert verdict.passed is True


def test_build_record_accepts_arbitrary_block_type() -> None:
    record = build_record(
        anime_id=1,
        layer=Layer.DELTA,
        block="some-novel-block-type",
        target_kind="card",
        target_key="k1",
        target_content_id="k1-novel",
        episode_ordinal=3,
        decision=Decision.PASS,
        confidence=0.9,
        stop_reason="pass",
        rubric_hash="rh",
    )
    assert record.block == "some-novel-block-type"


def test_checkers_and_scoring_have_no_hardcoded_block_names() -> None:
    for module in (harness.checkers, harness.scoring):
        source = pathlib.Path(module.__file__).read_text(encoding="utf-8")
        for block in _BLOCK_NAMES:
            assert block not in source, f"{module.__name__}에 블록 하드코딩: {block}"
