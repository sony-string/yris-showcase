"""모델 층 Eval — 실 OpenAI로 케이스 24개·메타-Eval을 돌린다(마커 `eval`, 로컬 전용, ARCH LD-13).

PR CI·태그 배포 시험(`-m "not eval and not redis and not pg"`)에서는 돌지 않는다.
프롬프트·`config/recall.toml`을 바꾼 PR은 이 결과를 PR에 붙인다.

    OPENAI_API_KEY=... YRIS_TEST_PG_DSN=... YRIS_EVAL_BASE_BASELINE=<기준선> uv run pytest -m eval -s
    # 녹화·기준선을 이 실행으로 다시 쓴다(같은 PR에 커밋): YRIS_EVAL_RECORD=1
    # 결과 요약 파일: YRIS_EVAL_REPORT=<경로>
    # Langfuse 점수: LANGFUSE_EVAL_{BASE_URL,PUBLIC_KEY,SECRET_KEY}

- 코퍼스는 `corpus.lock` 판(대조 뒤 실행). 합성 판(`embedder`)이면 ②는 합성 임베더(코퍼스 벡터와 같은 공간),
  운영 덤프 판이면 ②도 실 임베딩 호출이다.
- 녹화는 `synthetic: false`로 남는다(합성 녹화를 덮어씀).
- 비교 기준선은 규칙 층과 같다(`tests/test_eval_replay.py` 머리말). 없으면 실 호출 전에 실패한다.
"""

from __future__ import annotations

import json
import os
import pathlib

import httpx
import pytest
from app.episode_recall.engine.openai import OpenAIClient
from evalset.cases import load_cases
from evalset.corpuslock import load_lock
from evalset.judge import load_judge_config
from evalset.langfuse_scores import push_scores
from evalset.meta_eval import load_topic_labels, load_verify_labels, run_topic_meta, run_verify_meta
from evalset.recordings import Recording, RecordingPort, save_recording
from evalset.runner import NullMetrics, baseline_doc, gate, load_base_baseline, run_suite, wall_ms
from evalset.synthesize import repo_models

from tests.support.pg import open_source

pytestmark = pytest.mark.eval
BASELINE = pathlib.Path(__file__).resolve().parents[1] / "evalset" / "baseline.json"


def _deadline() -> int:
    return wall_ms() + 45_000


async def test_model_layer_eval_cases_and_meta_eval() -> None:
    key = os.environ.get("OPENAI_API_KEY")
    if not key or not os.environ.get("YRIS_TEST_PG_DSN"):
        pytest.fail("모델 층 Eval은 OPENAI_API_KEY와 YRIS_TEST_PG_DSN(픽스처 적재 PG)이 필요하다")
    base, where = load_base_baseline(os.environ, BASELINE)  # 비용이 드는 실 호출 전에 — 없으면 바로 실패
    lock, models, judge = load_lock(), repo_models(), load_judge_config()
    http = httpx.AsyncClient()
    client = OpenAIClient(key, http=http, metrics=NullMetrics())
    embedder = None if lock.synthetic_vectors else client
    ports: dict[str, RecordingPort] = {}

    def port_for(recording_id: str) -> RecordingPort:
        ports[recording_id] = RecordingPort(
            client,
            embedder,
            Recording(recording_id, synthetic=False, generator="model layer (pytest -m eval)"),
        )
        return ports[recording_id]

    source = await open_source(NullMetrics())
    try:
        _, results = await run_suite(
            load_cases(), lock=lock, source=source, models=models, judge_config=judge, port_for=port_for
        )
        titles = await source.anime(lock.anime_id)
        glossary = await source.glossary(lock.anime_id)
        _, topic_metrics = await run_topic_meta(
            client, models, load_topic_labels(), titles=titles, glossary=glossary, deadline_at_ms=_deadline
        )
        verify_meta = await run_verify_meta(
            client, models, judge, load_verify_labels(), deadline_at_ms=_deadline
        )
    finally:
        await source.aclose()
        await http.aclose()
    meta = {"topic": topic_metrics, **verify_meta}
    doc = baseline_doc(
        results, models=models, judge_config=judge, synthetic=False, meta=meta, note="모델 층 실행(-m eval)"
    )
    report = gate(results, base)
    summary = {
        "base": where,
        "gate": {
            "safety": report.safety_failures,
            "regressions": report.regressions,
            "new": report.new_cases,
        },
        **{k: doc[k] for k in ("promptHashes", "models", "rates", "meta", "cases")},
    }
    text = json.dumps(summary, ensure_ascii=False, indent=1)
    report_path = os.environ.get("YRIS_EVAL_REPORT")
    if report_path:
        pathlib.Path(report_path).write_text(text + "\n", encoding="utf-8")
    print(text)
    print(await push_scores(results, baseline=doc, env=os.environ))
    if os.environ.get("YRIS_EVAL_RECORD") == "1":
        for port in ports.values():
            save_recording(port.recording)
        BASELINE.write_text(json.dumps(doc, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    assert report.ok, summary["gate"]
