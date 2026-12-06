"""엔진 설정(SPEC-FDH-112-engine §3.9)과 기동(§3.1, §4.3 케이스 32)."""

from __future__ import annotations

import socket

import httpx
import pytest
from app.episode_recall import engine as engine_pkg
from app.episode_recall.engine.config import (
    CONFIG_PATH,
    REQUIRED_ENV,
    REQUIRED_TOML_KEYS,
    EngineConfigError,
    load_engine_config,
    load_model_values,
)
from app.episode_recall.engine.db import connection_kwargs
from app.episode_recall.engine_port import create_engine
from app.episode_recall.trace import MemoryTraceRecorder

from tests.support.engine_fakes import API_KEY, DB_PASSWORD
from tests.support.fakes import RecordingMetrics
from tests.support.harness import engine_env


def test_repo_recall_toml_has_every_engine_key_with_spec_initial_values() -> None:
    values, missing, invalid = load_model_values(CONFIG_PATH.read_text(encoding="utf-8"))
    assert (missing, invalid) == ([], [])
    assert values == {
        "topic_model": "gpt-6-luna",
        "topic_effort": "low",
        "verify_model": "gpt-6-luna",
        "verify_effort": "low",
        "embed_model": "text-embedding-3-large",
        "embed_dimension": 3072,
    }


def test_load_config_reads_spec_values() -> None:
    config = load_engine_config(engine_env())
    assert config.search.fused_top_k == 40 and config.search.bm25_b == 0.75
    assert config.timeouts.verify_s == 25
    assert config.db.pool_size == 8 and config.db.statement_timeout_s == 5
    assert config.corpus_max_bytes == 201_326_592


def test_every_env_and_toml_key_is_required_without_code_defaults() -> None:
    with pytest.raises(EngineConfigError) as info:
        load_engine_config({}, toml_text="")
    assert info.value.missing == list(REQUIRED_TOML_KEYS) + list(REQUIRED_ENV)


@pytest.mark.parametrize(
    ("key", "value"),
    [
        ("YRIS_RECALL_VECTOR_TOP_K", "0"),
        ("YRIS_RECALL_BM25_B", "1.5"),
        ("YRIS_RECALL_TOPIC_TIMEOUT_S", "nan"),
        ("DB_PORT", "70000"),
        ("YRIS_RECALL_DB_POOL_SIZE", "eight"),
    ],
    ids=["zero-k", "b-over-one", "nan-timeout", "port-range", "pool-text"],
)
def test_invalid_values_are_reported_by_name_only(key, value) -> None:
    with pytest.raises(EngineConfigError) as info:
        load_engine_config(engine_env(**{key: value}))
    assert info.value.invalid == [key]
    assert value not in str(info.value)


def test_blank_value_counts_as_missing_and_secrets_never_in_error() -> None:
    with pytest.raises(EngineConfigError) as info:
        load_engine_config(engine_env(OPENAI_API_KEY="  ", DB_HOST=""))
    assert info.value.missing == ["OPENAI_API_KEY", "DB_HOST"]
    assert DB_PASSWORD not in str(info.value)


@pytest.mark.parametrize(
    ("toml_text", "missing", "invalid"),
    [
        (
            '[topic]\nmodel = "m"\n',
            ["topic.effort", "verify.model", "verify.effort", "embed.model", "embed.dimension"],
            [],
        ),
        (
            '[topic]\nmodel="m"\neffort="huge"\n[verify]\nmodel="m"\neffort="low"\n[embed]\nmodel="e"\ndimension=0\n',
            [],
            ["topic.effort", "embed.dimension"],
        ),
        ("not = [toml", [], list(REQUIRED_TOML_KEYS)),
    ],
    ids=["partial", "bad-values", "unparsable"],
)
def test_toml_validation_reports_key_names(toml_text, missing, invalid) -> None:
    with pytest.raises(EngineConfigError) as info:
        load_engine_config(engine_env(), toml_text=toml_text)
    assert (info.value.missing, info.value.invalid) == (missing, invalid)


def test_engine_ignores_judge_keys() -> None:
    toml = (
        '[topic]\nmodel="m"\neffort="low"\n[verify]\nmodel="m"\neffort="low"\n'
        '[embed]\nmodel="e"\ndimension=3\n'
    )
    config = load_engine_config(engine_env(), toml_text=toml)  # [judge] 없어도 엔진은 뜬다
    assert config.models.embed_dimension == 3


def test_config_repr_hides_secrets() -> None:
    config = load_engine_config(engine_env())
    assert API_KEY not in repr(config) and DB_PASSWORD not in repr(config)
    assert DB_PASSWORD not in repr(config.db)


def test_connection_options_require_tls_read_only_and_statement_timeout() -> None:
    kwargs = connection_kwargs(load_engine_config(engine_env()).db)
    assert kwargs["sslmode"] == "require"
    assert kwargs["options"] == "-c statement_timeout=5000 -c default_transaction_read_only=on"
    assert (kwargs["dbname"], kwargs["user"]) == ("yris_guide_gen", "chatbot_api")


async def test_create_engine_with_missing_config_raises_and_logs_names_only(logs) -> None:
    env = engine_env()
    del env["YRIS_RECALL_RRF_K"]
    with pytest.raises(EngineConfigError):
        await create_engine(env)
    record = next(r for r in logs.lines() if r.get("message") == "엔진 필수 설정이 없어 기동하지 않음")
    assert "YRIS_RECALL_RRF_K" in str(record["missing"])
    assert API_KEY not in logs.text() and DB_PASSWORD not in logs.text()


def _closed_port() -> int:
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


@pytest.mark.engine_case(32)
async def test_create_engine_succeeds_without_db_and_run_raises(monkeypatch) -> None:
    def forbid(request: httpx.Request) -> httpx.Response:
        raise AssertionError("DB 없이 LLM 호출이 나가면 안 된다")

    real_client = httpx.AsyncClient
    monkeypatch.setattr(
        engine_pkg.httpx, "AsyncClient", lambda: real_client(transport=httpx.MockTransport(forbid))
    )
    env = engine_env(DB_PORT=str(_closed_port()), YRIS_RECALL_DB_POOL_TIMEOUT_S="0.5")
    engine = await create_engine(env)
    from app.episode_recall.engine_port import RecallInput

    inp = RecallInput(anime_id=3, lang="ko", text="장면", utterances=[], turn=1, deadline_at=2**50)
    with pytest.raises(Exception) as info:
        await engine.run(inp, MemoryTraceRecorder(RecordingMetrics()))
    assert type(info.value).__name__ == "PoolTimeout"
    await engine.aclose()
