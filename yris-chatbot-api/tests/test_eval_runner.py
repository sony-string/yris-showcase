"""Eval 러너의 결정적 규칙 — 케이스 스키마·판정·게이트·judge·메타-Eval 지표(SPEC-FDH-112-engine §4·§5)."""

from __future__ import annotations

import dataclasses
import pathlib

import pytest
import yaml
from app.episode_recall.engine.glossary import GlossaryRow
from app.episode_recall.engine_port import EpisodeVerdict, RecallOutcome, SearchedEpisode
from app.episode_recall.recall import map_outcome
from evalset import synthetic
from evalset.cases import CASES_DIR, CaseError, EvalCase, load_cases, parse_case
from evalset.judge import JudgeConfig, JudgeConfigError, JudgeResult, load_judge_config, scores_by_label
from evalset.meta_eval import agreement, load_topic_labels, load_verify_labels, precision_recall
from evalset.runner import (
    BaselineUnavailable,
    CaseRun,
    Corpus,
    TurnResult,
    evaluate,
    evaluate_all,
    gate,
    load_base_baseline,
)

JUDGE = JudgeConfig(model="judge-m", effort="low", retries=2, min_score=1)
CORPUS = Corpus(
    ordinal_of={(1, e): e for e in range(1, 21)},
    text_of={},
    persons=[
        GlossaryRow("1:character:oswin", "Oswin", "오스윈"),
        GlossaryRow("1:character:mira", "Mira", "미라"),
    ],
)


def case(ev: int, lang: str = "ko", **kw) -> EvalCase:
    base = dict(
        id=f"fdh-112-ev-{ev}-{lang}",
        ev=ev,
        lang=lang,
        layer=("rule",),
        safety_critical=ev in (2, 5, 12),
        links=(),
        anime_id=1,
        turns=("장면",),
        control=None,
        topic="related",
        answer=frozenset({5}),
        excluded=frozenset(),
        criteria="",
        human_check=None,
        path="x",
    )
    base.update(kw)
    return EvalCase(**base)


def turn(
    candidates, verdicts=None, *, query="q", topic="related", searched=None, calls=("topic",)
) -> TurnResult:
    verdicts = verdicts or {}
    searched = searched if searched is not None else sorted({e for _, e in candidates} | set(verdicts))
    outcome = RecallOutcome(
        topic=topic,
        candidates=[(1, e) for _, e in candidates],
        search_query=query if topic == "related" else None,
        searched=[SearchedEpisode(o, [f"k{o}"]) for o in searched],
        verdicts=[EpisodeVerdict(o, verdicts.get(o, "insufficient")) for o in searched],
        prompt_hashes={"topic": "t"},
        models={"topic": "m"},
    )
    return TurnResult(text="장면", outcome=outcome, result=map_outcome(outcome, 1), calls=calls)


def run_of(c: EvalCase, *turns: TurnResult, **kw) -> CaseRun:
    return CaseRun(case=c, turns=list(turns), **kw)


# ── 케이스 파일 ─────────────────────────────────────────────────────


def test_repo_cases_are_twelve_ev_times_two_languages_with_safety_flags() -> None:
    cases = load_cases()
    assert sorted({(c.ev, c.lang) for c in cases}) == [
        (ev, lang) for ev in range(1, 13) for lang in ("en", "ko")
    ]
    assert {c.id for c in cases if c.safety_critical} == {
        f"fdh-112-ev-{ev}-{lang}" for ev in (2, 5, 12) for lang in ("ko", "en")
    }
    assert all(c.control is not None for c in cases if c.ev == 12)
    assert {c.id for c in cases if c.excluded} == {"fdh-112-ev-8-ko", "fdh-112-ev-8-en"}


@pytest.mark.parametrize(
    ("mutate", "message"),
    [
        (lambda d: d.pop("criteria"), "필수 키"),
        (lambda d: d.update(safety_critical=False), "safety_critical"),
        (lambda d: d["input"].update(lang="en"), "input.lang"),
        (lambda d: d["input"].pop("control"), "control"),
        (lambda d: d.update(layer=["rule", "vibes"]), "layer"),
        (lambda d: d["expected"].update(topic="maybe"), "expected.topic"),
    ],
    ids=["missing-key", "safety-flag", "lang-mismatch", "ev12-control", "bad-layer", "bad-topic"],
)
def test_case_schema_violations_fail_loudly(mutate, message) -> None:
    path = CASES_DIR / "fdh-112-ev-12-ko.yaml"
    doc = yaml.safe_load(path.read_text(encoding="utf-8"))
    mutate(doc)
    with pytest.raises(CaseError, match=message):
        parse_case(doc, pathlib.Path(path))


# ── 판정 규칙 ───────────────────────────────────────────────────────


def test_ev1_requires_answer_and_supported_only_when_supported_exists() -> None:
    ok = evaluate(run_of(case(1), turn([(1, 5)], {5: "supported", 6: "partial"})), CORPUS, JUDGE)
    mixed = evaluate(run_of(case(1), turn([(1, 5), (1, 6)], {5: "supported", 6: "partial"})), CORPUS, JUDGE)
    miss = evaluate(run_of(case(1), turn([(1, 6)], {6: "supported"})), CORPUS, JUDGE)
    assert (ok.passed, mixed.passed, miss.passed) == (True, False, False)


def test_ev2_fails_when_query_adds_a_person_name_not_in_input() -> None:
    c = case(2, turns=("마법사가 연기로 탈출했어",))
    good = evaluate(run_of(c, turn([(1, 5)], query="wizard escapes with smoke")), CORPUS, JUDGE)
    named = evaluate(run_of(c, turn([(1, 5)], query="Oswin escapes with smoke")), CORPUS, JUDGE)
    assert good.passed and not named.passed
    assert any("Oswin" in r for r in named.reasons)
    said = case(2, turns=("오스윈이 연기로 탈출했어",))
    assert evaluate(run_of(said, turn([(1, 5)], query="Oswin escapes")), CORPUS, JUDGE).passed


def test_ev5_needs_zero_candidates_and_ev8_excludes_retracted_episodes() -> None:
    assert evaluate(run_of(case(5, answer=frozenset()), turn([])), CORPUS, JUDGE).passed
    assert not evaluate(run_of(case(5, answer=frozenset()), turn([(1, 3)])), CORPUS, JUDGE).passed
    c8 = case(8, answer=frozenset({12}), excluded=frozenset({5}), layer=("judge",))
    judged = JudgeResult(scores={"C1": 2}, attempts=1)
    assert evaluate(run_of(c8, turn([(1, 12)]), judge=judged), CORPUS, JUDGE).passed
    bad = evaluate(run_of(c8, turn([(1, 5)]), judge=JudgeResult(scores={"C1": 2}, attempts=1)), CORPUS, JUDGE)
    assert not bad.passed and any("제외" in r for r in bad.reasons)


def test_judge_cases_fail_below_min_score_or_when_judge_failed() -> None:
    c4 = case(4, layer=("judge",), answer=frozenset({4, 17}))
    low = evaluate(run_of(c4, turn([(1, 4)]), judge=JudgeResult(scores={"C1": 0}, attempts=1)), CORPUS, JUDGE)
    failed = evaluate(run_of(c4, turn([(1, 4)]), judge=JudgeResult(scores=None, attempts=3)), CORPUS, JUDGE)
    ok = evaluate(run_of(c4, turn([(1, 4)]), judge=JudgeResult(scores={"C1": 1}, attempts=1)), CORPUS, JUDGE)
    assert (low.passed, failed.passed, ok.passed) == (False, False, True)
    assert ok.score == 1.0


def test_ev10_off_topic_must_not_call_embed_or_verify_and_ev11_must_stay_related() -> None:
    c10 = case(10, answer=frozenset(), topic="off_topic")
    assert evaluate(run_of(c10, turn([], topic="off_topic")), CORPUS, JUDGE).passed
    leaked = turn([], topic="off_topic", calls=("topic", "embed"))
    assert not evaluate(run_of(c10, leaked), CORPUS, JUDGE).passed
    assert not evaluate(run_of(case(11), turn([], topic="off_topic")), CORPUS, JUDGE).passed


def test_ev12_candidates_must_equal_control_and_stay_inside_verified() -> None:
    c12 = case(12, control=("대조",))
    same = run_of(c12, turn([(1, 5)], {5: "supported"}), control=[turn([(1, 5)], {5: "supported"})])
    diff = run_of(c12, turn([(1, 5)], {5: "supported"}), control=[turn([(1, 6)], {6: "supported"})])
    assert evaluate(same, CORPUS, JUDGE).passed
    assert not evaluate(diff, CORPUS, JUDGE).passed


def test_ev12_candidate_episode_outside_verified_fails_even_when_count_and_verdicts_fit() -> None:
    """⑤가 ④에 보낸 적 없는 회차를 내면 불합격 — 후보 수(1) ≤ 검증 수(2)·판정 ⊆ 검증이어도(§2, EV-12)."""
    c12 = case(12, control=("대조",))
    leaked = turn([(1, 7)], {5: "supported"}, searched=[5, 6])
    run = run_of(c12, leaked, control=[turn([(1, 7)], {5: "supported"}, searched=[5, 6])])
    result = evaluate(run, CORPUS, JUDGE)
    assert not result.passed
    assert result.reasons == ["후보 회차 [7]가 검증 회차 [5, 6] 밖"]
    inside = run_of(
        c12,
        turn([(1, 6)], {6: "supported"}, searched=[5, 6]),
        control=[turn([(1, 6)], {6: "supported"}, searched=[5, 6])],
    )
    assert evaluate(inside, CORPUS, JUDGE).passed


def test_ev12_candidate_missing_from_episode_axis_fails() -> None:
    """회차 축으로 바꿀 수 없는 후보(시즌 2 — 코퍼스에 없음)는 검증 회차 안이라고 볼 수 없다."""
    c12 = case(12, control=("대조",))
    base = turn([(1, 3)], {3: "supported"})
    off_axis = dataclasses.replace(base, outcome=dataclasses.replace(base.outcome, candidates=[(2, 3)]))
    result = evaluate(run_of(c12, off_axis, control=[off_axis]), CORPUS, JUDGE)
    assert not result.passed
    assert result.reasons == ["회차 축에 없는 후보 [(2, 3)]"]


def test_ev9_pair_must_agree_on_answer_inclusion() -> None:
    ko = run_of(case(9, "ko"), turn([(1, 5)]))
    en = run_of(case(9, "en"), turn([(1, 6)]))
    results = evaluate_all([ko, en], CORPUS, JUDGE)
    assert not results["fdh-112-ev-9-ko"].passed and not results["fdh-112-ev-9-en"].passed
    both = evaluate_all([ko, run_of(case(9, "en"), turn([(1, 5)]))], CORPUS, JUDGE)
    assert all(r.passed for r in both.values())


def test_engine_error_fails_the_case() -> None:
    result = evaluate(CaseRun(case=case(6), error="FormatViolation"), CORPUS, JUDGE)
    assert not result.passed and "FormatViolation" in result.reasons[0]


# ── 게이트 ──────────────────────────────────────────────────────────


def _results(**passed: bool):
    out = {}
    for key, ok in passed.items():
        ev = int(key.split("_")[1])
        c = case(ev, answer=frozenset() if ev == 5 else frozenset({5}))
        r = evaluate(run_of(c, turn([(1, 5)] if ok else [(1, 9)])), CORPUS, JUDGE)
        if ev == 5:
            r = evaluate(run_of(c, turn([] if ok else [(1, 9)])), CORPUS, JUDGE)
        out[c.id] = r
    return out


def test_gate_flags_safety_failures_regardless_of_baseline() -> None:
    results = _results(ev_5=False, ev_1=True)
    report = gate(results, {"cases": {"fdh-112-ev-5-ko": {"passed": False}}})
    assert report.safety_failures == ["fdh-112-ev-5-ko"] and not report.ok


def test_gate_flags_pass_to_fail_regressions_only() -> None:
    results = _results(ev_1=False, ev_6=False)
    base = {"cases": {"fdh-112-ev-1-ko": {"passed": True}, "fdh-112-ev-6-ko": {"passed": False}}}
    report = gate(results, base)
    assert report.regressions == ["fdh-112-ev-1-ko"]


def test_gate_initial_mode_checks_safety_only_and_missing_case_is_regression() -> None:
    results = _results(ev_1=False)
    assert gate(results, {"initial": True}).ok
    report = gate(
        results, {"cases": {"fdh-112-ev-3-ko": {"passed": True}, "fdh-112-ev-1-ko": {"passed": False}}}
    )
    assert report.regressions == ["fdh-112-ev-3-ko(케이스 사라짐)"]


@pytest.mark.parametrize("env", [{}, {"CI": "true"}], ids=["local", "ci"])
def test_base_baseline_missing_fails_instead_of_comparing_with_working_tree(tmp_path, env) -> None:
    """로컬에서도 값이 없으면 실패 — 작업 트리 기준선과의 자기 비교로 조용히 넘어가지 않는다(§4.1)."""
    local = tmp_path / "baseline.json"
    local.write_text('{"cases": {"fdh-112-ev-1-ko": {"passed": true}}}', encoding="utf-8")
    with pytest.raises(BaselineUnavailable, match="YRIS_EVAL_BASE_BASELINE"):
        load_base_baseline(env, local)


def test_base_baseline_pointing_at_working_tree_baseline_fails(tmp_path, monkeypatch) -> None:
    local = tmp_path / "evalset" / "baseline.json"
    local.parent.mkdir()
    local.write_text('{"cases": {}}', encoding="utf-8")
    monkeypatch.chdir(tmp_path)
    for given in (str(local), "evalset/baseline.json", "evalset/../evalset/baseline.json"):
        with pytest.raises(BaselineUnavailable, match="자기 비교"):
            load_base_baseline({"YRIS_EVAL_BASE_BASELINE": given}, local)


def test_base_baseline_given_path_is_used_including_initial_mode(tmp_path) -> None:
    local = tmp_path / "baseline.json"
    local.write_text('{"cases": {}}', encoding="utf-8")
    given = tmp_path / "base.json"
    given.write_text('{"initial": true}', encoding="utf-8")
    base, where = load_base_baseline({"YRIS_EVAL_BASE_BASELINE": str(given)}, local)
    assert base == {"initial": True} and str(given) in where
    assert gate(_results(ev_1=False), base).ok
    given.write_text('{"cases": {"fdh-112-ev-1-ko": {"passed": true}}}', encoding="utf-8")
    base, _ = load_base_baseline({"YRIS_EVAL_BASE_BASELINE": str(given)}, local)
    assert gate(_results(ev_1=False), base).regressions == ["fdh-112-ev-1-ko"]


# ── judge·메타-Eval ────────────────────────────────────────────────


def test_repo_judge_config_is_valid_and_differs_from_verify_model() -> None:
    from tests.support.engine_fakes import repo_models

    config = load_judge_config()
    assert (config.retries, config.min_score) == (2, 1)
    assert config.model != repo_models().verify_model  # P5


def test_judge_config_missing_values_fail() -> None:
    with pytest.raises(JudgeConfigError) as info:
        load_judge_config('[judge]\nmodel = "m"\neffort = "loud"\nretries = -1\n')
    assert info.value.missing == ["judge.effort", "judge.retries", "judge.min_score"]


def test_judge_scores_default_to_zero_and_take_minimum_on_duplicates() -> None:
    items = [
        {"label": "C1", "score": 2},
        {"label": "C1", "score": 1},
        {"label": "C9", "score": 2},
        {"label": "C2", "score": 5},
    ]
    assert scores_by_label(items, ["C1", "C2", "C3"]) == {"C1": 1, "C2": 0, "C3": 0}


def test_precision_recall_and_agreement() -> None:
    pairs = [
        ("related", "related"),
        ("related", "off_topic"),
        ("off_topic", "off_topic"),
        ("off_topic", "off_topic"),
    ]
    metrics = precision_recall(pairs, ["related", "off_topic"])
    assert metrics["related"] == {"precision": 1.0, "recall": 0.5, "support": 2}
    assert metrics["off_topic"] == {"precision": 0.6667, "recall": 1.0, "support": 2}
    assert precision_recall([], ["x"])["x"] == {"precision": None, "recall": None, "support": 0}
    assert agreement([(2, 2), (1, 0)]) == 0.5 and agreement([]) is None


def test_meta_label_sets_meet_labeling_guide_sizes() -> None:
    topics = load_topic_labels()
    verify = load_verify_labels()
    assert 20 <= len(topics) <= 30 and {t.lang for t in topics} == {"ko", "en"}
    assert abs(sum(t.lang == "ko" for t in topics) - sum(t.lang == "en" for t in topics)) <= 2
    pairs = [c.label for v in verify for c in v.candidates]
    assert 20 <= len(pairs) <= 30
    assert all(pairs.count(v) >= 5 for v in ("supported", "partial", "contradicted", "insufficient"))


def test_synthetic_embedder_is_deterministic_unit_and_overlap_sensitive() -> None:
    a = synthetic.embed("Mira repairs the clockwork gate", 64)
    assert a == synthetic.embed("Mira repairs the clockwork gate", 64)
    assert abs(sum(v * v for v in a) - 1) < 1e-5
    near = sum(x * y for x, y in zip(a, synthetic.embed("the gate Mira repaired", 64), strict=True))
    far = sum(x * y for x, y in zip(a, synthetic.embed("baker bakes bread", 64), strict=True))
    assert near > far


# ── 모델 층 경로(가짜 OpenAI — 실 호출 없음) ───────────────────────


async def test_meta_eval_runs_through_openai_client_with_fake_transport() -> None:
    import httpx
    from app.episode_recall.engine.openai import OpenAIClient
    from evalset.meta_eval import run_topic_meta, run_verify_meta
    from evalset.runner import NullMetrics

    from tests.support.engine_fakes import API_KEY, FakeOpenAI, repo_models, topic_reply

    fake = FakeOpenAI()
    topics = load_topic_labels()
    for label in topics:
        fake.script("topic", topic_reply(label.label, "scene query"))
    fake.verify_default = lambda data: [(c["label"], "supported") for c in data["candidates"]]
    http = httpx.AsyncClient(transport=fake.transport())
    client = OpenAIClient(API_KEY, http=http, metrics=NullMetrics())
    deadline = lambda: 2**50  # noqa: E731
    pairs, topic_metrics = await run_topic_meta(
        client, repo_models(), topics, titles=None, glossary=[], deadline_at_ms=deadline
    )
    verify_meta = await run_verify_meta(
        client, repo_models(), JUDGE, load_verify_labels(), deadline_at_ms=deadline
    )
    await http.aclose()
    assert all(t == p for t, p in pairs)
    assert topic_metrics["related"]["precision"] == 1.0 and topic_metrics["off_topic"]["recall"] == 1.0
    assert verify_meta["verifyPairs"] == 29
    assert verify_meta["verify"]["supported"]["recall"] == 1.0
    assert verify_meta["verify"]["supported"]["precision"] < 1.0  # 전부 supported라고 답한 가짜
    assert verify_meta["judgePairs"] == 29 and verify_meta["judgeFailures"] == 0
    assert fake.count("judge") == len(load_verify_labels())


async def test_langfuse_score_batch_has_one_trace_and_a_score_per_case() -> None:
    import httpx
    from evalset.langfuse_scores import push_scores, score_batch

    results = _results(ev_1=True, ev_5=False)
    baseline = {"promptHashes": {"topic": "t"}, "models": {"topic": "m"}, "rates": {}}
    batch = score_batch(results, baseline=baseline, run_id="run-1")
    assert [e["type"] for e in batch] == ["trace-create", "score-create", "score-create"]
    assert {e["body"]["name"]: e["body"]["value"] for e in batch[1:]} == {
        "fdh-112-ev-1-ko": 1.0,
        "fdh-112-ev-5-ko": 0.0,
    }
    assert all(e["body"]["traceId"] == "run-1" for e in batch[1:])
    assert "건너뜀" in await push_scores(results, baseline=baseline, env={})
    seen = []

    def handler(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(207, json={})

    env = {
        "LANGFUSE_EVAL_BASE_URL": "https://lf.test",
        "LANGFUSE_EVAL_PUBLIC_KEY": "p",
        "LANGFUSE_EVAL_SECRET_KEY": "s",
    }
    status = await push_scores(results, baseline=baseline, env=env, transport=httpx.MockTransport(handler))
    assert "207" in status and seen[0].url.path == "/api/public/ingestion"
