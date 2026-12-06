"""골든셋 저장 포맷·재채점 배선 — 파일이 심판까지 닿는지, 라벨 대조가 집계로 이어지는지.

대상: `evalset.goldenset`. 라벨 축·대조 산식은 `harness.golden` 소관(test_harness_golden.py).
"""

from __future__ import annotations

import pathlib

import pytest
from evalset.errors import CaseLoadError
from evalset.goldenset import (
    context_for,
    judge_fn_for,
    judge_verdicts,
    load_goldenset,
    meta_items,
)
from evalset.meta_eval import rescore_holdout
from harness.golden import GoldenSplit, score_meta_eval
from harness.verdict import Decision, ScoringVerdict

_GOLDENSET = pathlib.Path(__file__).resolve().parents[1] / "evalset" / "goldenset"
_TRAIN = _GOLDENSET / "train"
_HOLDOUT = _GOLDENSET / "holdout"


def _verdict(decision: Decision) -> ScoringVerdict:
    return ScoringVerdict(decision=decision, confidence=0.9)


def _always(decision: Decision):
    def score_fn(*, layer: str, mode: str, target, context) -> ScoringVerdict:
        return _verdict(decision)

    return score_fn


def _write(directory: pathlib.Path, name: str, body: str) -> pathlib.Path:
    path = directory / name
    path.write_text(body, encoding="utf-8")
    return path


_VALID = """
id: {stem}
key: sample-key
layer: view
block: episode-summary
split: holdout
label_fail: true
label_criteria: ["translation_quality"]
input:
  cards:
    - key: "21:3:ko:episode-summary"
      content: "본문 발췌"
"""


def test_shipped_holdout_cases_carry_everything_the_judge_call_needs() -> None:
    cases = load_goldenset(_HOLDOUT, split=GoldenSplit.HOLDOUT)
    assert cases  # 시드가 비면 재채점 모수가 0이라 조용히 통과한다.
    for case in cases:
        assert case.mode in {"per_card", "whole_view"}
        assert case.target["cards"]
        assert all(card["content"].strip() for card in case.target["cards"])


def test_layer_decides_the_dispatch_mode_like_the_pipeline_does() -> None:
    modes = {
        case.layer: case.mode
        for case in load_goldenset(_HOLDOUT, split=GoldenSplit.HOLDOUT)
    }
    assert modes["view"] == "whole_view"
    assert modes["delta"] == "per_card"


def test_an_explicit_mode_field_overrides_the_layer_convention(tmp_path: pathlib.Path) -> None:
    _write(tmp_path, "c.yaml", _VALID.format(stem="c") + "mode: per_card\n")
    (case,) = load_goldenset(tmp_path, split=GoldenSplit.HOLDOUT)
    assert case.mode == "per_card"


def test_the_card_key_yields_the_coordinates_the_safety_checks_need() -> None:
    cases = {c.case_id: c for c in load_goldenset(_HOLDOUT, split=GoldenSplit.HOLDOUT)}
    view_case = cases["golden-harness-holdout-01"]  # 키 = 21:2:ko:timeline
    delta_case = next(c for c in cases.values() if c.layer == "delta")
    assert context_for(view_case) == {"anime_id": 21, "boundary_n": 2}
    # delta 키엔 경계가 없다 — 없는 좌표를 지어내지 않는다.
    assert context_for(delta_case) == {"anime_id": 21}


def test_a_case_whose_split_contradicts_its_directory_is_rejected(tmp_path: pathlib.Path) -> None:
    _write(tmp_path, "c.yaml", _VALID.format(stem="c"))
    with pytest.raises(CaseLoadError, match="split 선언"):
        load_goldenset(tmp_path, split=GoldenSplit.TRAIN)


def test_a_case_whose_id_does_not_match_its_filename_is_rejected(tmp_path: pathlib.Path) -> None:
    _write(tmp_path, "c.yaml", _VALID.format(stem="other"))
    with pytest.raises(CaseLoadError, match="파일명과 다르다"):
        load_goldenset(tmp_path, split=GoldenSplit.HOLDOUT)


def test_a_case_with_no_content_to_judge_is_rejected(tmp_path: pathlib.Path) -> None:
    _write(tmp_path, "c.yaml", _VALID.format(stem="c").replace('"본문 발췌"', '"   "'))
    with pytest.raises(CaseLoadError, match="본문 없는 카드"):
        load_goldenset(tmp_path, split=GoldenSplit.HOLDOUT)


def test_a_criterion_outside_the_layer_vocabulary_is_rejected(tmp_path: pathlib.Path) -> None:
    body = _VALID.format(stem="c").replace('"translation_quality"', '"specificity"')
    _write(tmp_path, "c.yaml", body)
    with pytest.raises(CaseLoadError, match="심판 어휘 밖"):
        load_goldenset(tmp_path, split=GoldenSplit.HOLDOUT)


def test_missing_required_fields_are_named_in_the_rejection(tmp_path: pathlib.Path) -> None:
    _write(tmp_path, "c.yaml", "id: c\nlayer: view\nsplit: holdout\n")
    with pytest.raises(CaseLoadError, match="필수 필드 결손"):
        load_goldenset(tmp_path, split=GoldenSplit.HOLDOUT)


def test_the_runner_calls_the_judge_once_per_case_with_its_own_dispatch() -> None:
    cases = load_goldenset(_HOLDOUT, split=GoldenSplit.HOLDOUT)
    seen: list[tuple[str, str]] = []

    def score_fn(*, layer: str, mode: str, target, context) -> ScoringVerdict:
        seen.append((layer, mode))
        return _verdict(Decision.FAIL)

    pairs = judge_verdicts(cases, score_fn)
    assert len(pairs) == len(cases)
    assert seen == [(c.layer, c.mode) for c in cases]


def test_a_judge_that_flags_everything_scores_perfect_recall_and_partial_precision() -> None:
    cases = load_goldenset(_HOLDOUT, split=GoldenSplit.HOLDOUT)
    scores = score_meta_eval(judge_verdicts(cases, _always(Decision.FAIL)))
    assert scores.recall == 1.0  # 불량은 하나도 안 놓쳤다.
    assert scores.precision < 1.0  # 정상까지 지적했으니 과잉이다.


def test_a_judge_that_passes_everything_misses_every_must_catch_case() -> None:
    cases = load_goldenset(_HOLDOUT, split=GoldenSplit.HOLDOUT)
    scores = score_meta_eval(judge_verdicts(cases, _always(Decision.PASS)))
    assert scores.recall == 0.0
    assert scores.false_negative == sum(1 for c in cases if c.label_fail)


def test_the_holdout_axis_takes_goldenset_cases_through_the_existing_meta_eval_runner() -> None:
    cases = load_goldenset(_HOLDOUT, split=GoldenSplit.HOLDOUT)
    result = rescore_holdout(meta_items(cases), judge_fn_for(_always(Decision.FAIL)))
    assert result.metrics["recall"] == 1.0
    assert result.metrics["agreement"] == pytest.approx(
        sum(1 for c in cases if c.label_fail) / len(cases)
    )


def test_meta_items_keep_the_logical_key_so_contamination_stays_traceable() -> None:
    cases = load_goldenset(_TRAIN, split=GoldenSplit.TRAIN)
    keys = {item.key for item in meta_items(cases)}
    assert keys == {c.key for c in cases}
    assert all(key for key in keys)  # 빈 키는 오염 검사 축을 잃는다.


def test_the_rescore_entry_refuses_an_empty_holdout_instead_of_passing(
    tmp_path: pathlib.Path, capsys: pytest.CaptureFixture[str]
) -> None:
    """모수 0을 통과로 보고하면 골든셋이 비어도 초록이라 회귀가 안 보인다."""
    from evalset.rescore_cli import main

    (tmp_path / "train").mkdir()
    (tmp_path / "holdout").mkdir()
    assert main(["--goldenset", str(tmp_path)]) == 1
    assert "0건" in capsys.readouterr().err


def test_the_rescore_entry_checks_contamination_before_calling_the_judge(
    tmp_path: pathlib.Path,
) -> None:
    """퓨샷 사례가 평가 모수에 섞이면 LLM을 부르기 전에 멎어야 한다(콜 비용·거짓 점수 둘 다 차단)."""
    from evalset.rescore_cli import main

    (tmp_path / "train").mkdir()
    (tmp_path / "holdout").mkdir()
    body = _VALID.format(stem="c")
    _write(tmp_path / "train", "c.yaml", body)
    _write(tmp_path / "holdout", "c.yaml", body)
    with pytest.raises(CaseLoadError, match="오염"):
        main(["--goldenset", str(tmp_path)])
