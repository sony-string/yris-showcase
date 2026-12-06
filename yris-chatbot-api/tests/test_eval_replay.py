"""규칙 층 Eval — 녹화 재생으로 Eval 케이스 24개를 코퍼스 PG에서 돌린다(마커 `pg`, §4.3 케이스 24·35).

로컬 전용(PR CI·태그 배포 시험 제외, ARCH LD-13).
전제: `evalset.pgload --fixture evalset/fixtures/corpus.json`으로 픽스처가 적재된 PG(`YRIS_TEST_PG_DSN`).
비교 기준선은 `YRIS_EVAL_BASE_BASELINE` — 머지 대상 브랜치의 `evalset/baseline.json`을 꺼낸 파일
(그 브랜치에 아직 없으면 `{"initial": true}`). 없거나 작업 트리 기준선 자신이면 실패한다
(자기 비교 금지, `evalset.runner.load_base_baseline`).
"""

from __future__ import annotations

import dataclasses
import json
import os
import pathlib

import pytest
from app.episode_recall.engine.prompts import TOPIC, prompt_hash
from evalset.cases import SAFETY_CRITICAL_EV, load_cases
from evalset.corpuslock import LOCK_PATH, CorpusLockMismatch, load_lock
from evalset.judge import load_judge_config
from evalset.recordings import ReplayPort, StaleRecording, load_recording
from evalset.runner import gate, load_base_baseline, run_suite
from evalset.synthesize import repo_models

from tests.support.fakes import RecordingMetrics
from tests.support.pg import open_source

pytestmark = pytest.mark.pg
BASELINE = pathlib.Path(__file__).resolve().parents[1] / "evalset" / "baseline.json"


def _replay(recording_id: str) -> ReplayPort:
    return ReplayPort(load_recording(recording_id))


@pytest.mark.engine_case(24)
async def test_rule_layer_replay_passes_safety_cases_and_has_no_regression() -> None:
    base, where = load_base_baseline(os.environ, BASELINE)  # 케이스를 돌리기 전에 — 없으면 바로 실패
    cases = load_cases()
    assert len(cases) == 24 and {c.lang for c in cases} == {"ko", "en"}
    source = await open_source(RecordingMetrics())
    try:
        _, results = await run_suite(
            cases,
            lock=load_lock(),
            source=source,
            models=repo_models(),
            judge_config=load_judge_config(),
            port_for=_replay,
        )
    finally:
        await source.aclose()
    report = gate(results, base)
    safety = [r for r in results.values() if r.ev in SAFETY_CRITICAL_EV]
    assert len(safety) == 6  # EV-2·5·12 × ko·en
    assert report.safety_failures == [], {r.id: r.reasons for r in safety if not r.passed}
    assert report.regressions == [], (
        where,
        {cid: results[cid].reasons for cid in report.regressions if cid in results},
    )


@pytest.mark.engine_case(24)
async def test_replay_with_changed_prompt_fails_as_stale_recording() -> None:
    """프롬프트를 바꾸면 녹화를 다시 만들어야 한다 — 옛 녹화로 조용히 통과하지 않는다."""
    recording = load_recording("fdh-112-ev-1-ko")
    port = ReplayPort(recording)
    with pytest.raises(StaleRecording):
        await port.respond(
            call="topic",
            model=repo_models().topic_model,
            effort="low",
            instructions=TOPIC + " ",
            data={},
            schema_name="x",
            schema={},
            timeout_s=1,
            deadline_at_ms=0,
            validate=lambda raw: raw,
        )
    assert recording.find(1, "topic")["promptHash"] == prompt_hash(TOPIC)


@pytest.mark.engine_case(35)
@pytest.mark.parametrize("tamper", ["fingerprint", "fixture"], ids=["fingerprint", "fixture-sha"])
async def test_runner_fails_before_running_when_corpus_differs_from_lock(tamper, tmp_path) -> None:
    doc = json.loads(LOCK_PATH.read_text(encoding="utf-8"))
    if tamper == "fingerprint":
        doc["fingerprint"]["md5"] = "0" * 32
    else:
        doc["fixture"]["sha256"] = "0" * 64
    tampered = tmp_path / "corpus.lock"
    tampered.write_text(json.dumps(doc), encoding="utf-8")
    opened: list[str] = []

    def port_for(recording_id: str) -> ReplayPort:
        opened.append(recording_id)
        return _replay(recording_id)

    source = await open_source(RecordingMetrics())
    try:
        with pytest.raises(CorpusLockMismatch):
            await run_suite(
                load_cases(),
                lock=load_lock(tampered),
                source=source,
                models=repo_models(),
                judge_config=load_judge_config(),
                port_for=port_for,
            )
    finally:
        await source.aclose()
    assert opened == []  # 케이스를 하나도 돌리지 않음


async def test_committed_baseline_matches_current_replay() -> None:
    """작업 트리 기준선이 지금 재생 결과와 같은지(녹화·케이스를 바꾸고 기준선을 안 고친 PR을 잡는다)."""
    source = await open_source(RecordingMetrics())
    try:
        _, results = await run_suite(
            load_cases(),
            lock=load_lock(),
            source=source,
            models=repo_models(),
            judge_config=load_judge_config(),
            port_for=_replay,
        )
    finally:
        await source.aclose()
    committed = json.loads(BASELINE.read_text(encoding="utf-8"))["cases"]
    current = {cid: dataclasses.asdict(r) for cid, r in results.items()}
    assert {cid: v["passed"] for cid, v in committed.items()} == {
        cid: v["passed"] for cid, v in current.items()
    }


async def test_model_layer_path_records_real_style_entries_with_fake_openai(tmp_path) -> None:
    """모델 층 경로(RecordingPort + OpenAIClient)를 가짜 전송으로 한 번 돌린다 — 실 호출 없음."""
    import httpx
    from app.episode_recall.engine.openai import OpenAIClient
    from evalset.recordings import Recording, RecordingPort, save_recording

    from tests.support.engine_fakes import API_KEY, FakeOpenAI

    fake = FakeOpenAI(query="Vex steals the golden key")
    http = httpx.AsyncClient(transport=fake.transport())
    client = OpenAIClient(API_KEY, http=http, metrics=RecordingMetrics())
    ports: dict[str, RecordingPort] = {}

    def port_for(recording_id: str) -> RecordingPort:
        ports[recording_id] = RecordingPort(client, None, Recording(recording_id, synthetic=False))
        return ports[recording_id]

    cases = [c for c in load_cases() if c.id in ("fdh-112-ev-1-ko", "fdh-112-ev-4-en")]
    source = await open_source(RecordingMetrics())
    try:
        _, results = await run_suite(
            cases,
            lock=load_lock(),
            source=source,
            models=repo_models(),
            judge_config=load_judge_config(),
            port_for=port_for,
        )
    finally:
        await source.aclose()
        await http.aclose()
    assert set(results) == {"fdh-112-ev-1-ko", "fdh-112-ev-4-en"}
    entries = ports["fdh-112-ev-4-en"].recording.entries
    assert [e["call"] for e in entries] == [
        "topic",
        "embed",
        "verify",
    ]  # 가짜 ④가 전부 insufficient → judge 없음
    assert entries[0]["promptHash"] == prompt_hash(TOPIC)
    save_recording(ports["fdh-112-ev-1-ko"].recording, tmp_path)
    assert json.loads((tmp_path / "fdh-112-ev-1-ko.json").read_text(encoding="utf-8"))["synthetic"] is False
