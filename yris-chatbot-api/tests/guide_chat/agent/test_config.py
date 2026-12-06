"""모델 · 상한 설정(SPEC-FDH-12-chatbot-core §3.3, T-27) — 기본값 없음 · 빠지면 이름만 알리고 멈춘다."""

from __future__ import annotations

import re
from pathlib import Path

import pytest
from app.episode_recall.settings import SettingsError
from app.guide_chat.agent.config import load_engine_config

from tests.guide_chat.agent.support import CONFIG_PATH
from tests.guide_chat.support import CHAT_ENV, production_app
from tests.test_settings import VALID

REPO_CONFIG = Path(__file__).resolve().parents[3] / "config" / "guide_chat.toml"
MODEL_KEYS = [f"[{table}] model" for table in ("loop", "guard", "summary", "translate", "judge", "embed")]


def edited(tmp_path: Path, old: str, new: str) -> Path:
    text = CONFIG_PATH.read_text(encoding="utf-8")
    assert old in text
    path = tmp_path / "guide_chat.toml"
    path.write_text(text.replace(old, new), encoding="utf-8")
    return path


def test_load_engine_config_reads_every_spec_key() -> None:
    config = load_engine_config(CONFIG_PATH)
    assert (config.loop_model, config.reasoning_effort, config.max_rounds, config.max_output_tokens) == (
        "test-loop-model",
        "medium",
        3,
        4000,
    )
    assert (config.max_result_chars, config.max_total_chars) == (12000, 60000)
    assert (config.top_k, config.min_subtitle, config.max_source_lines) == (8, 2, 6)
    assert (config.call_timeout_s, config.chunk_gap_s, config.max_retries) == (30, 20, 0)


@pytest.mark.case(27)
def test_repository_config_loads_and_judges_with_a_different_model() -> None:
    # 이미지에 실리는 파일이다 — 못 읽으면 서버가 뜨지 않는다. 모델 이름은 기대값에 적지 않는다.
    config = load_engine_config(REPO_CONFIG)
    assert config.judge_model != config.loop_model  # SPEC §5 — 채점은 루프와 다른 모델이 한다


def test_config_with_every_model_blank_names_each_missing_key(tmp_path: Path) -> None:
    text = re.sub(r'^model = "[^"]*"', 'model = ""', CONFIG_PATH.read_text(encoding="utf-8"), flags=re.M)
    path = tmp_path / "guide_chat.toml"
    path.write_text(text, encoding="utf-8")
    with pytest.raises(SettingsError) as info:
        load_engine_config(path)
    assert (info.value.missing, info.value.invalid) == (MODEL_KEYS, [])


@pytest.mark.case(27)
@pytest.mark.parametrize(
    ("old", "new", "name"),
    [
        ('model = "test-loop-model"', 'model = ""', "[loop] model"),
        ('model = "test-loop-model"', 'model = "   "', "[loop] model"),
        ('model = "test-loop-model"\n', "", "[loop] model"),
        ('reasoning_effort = "medium"', 'reasoning_effort = ""', "[loop] reasoning_effort"),
        ('reasoning_effort = "medium"\n', "", "[loop] reasoning_effort"),
        ('model = "test-embed-model"', 'model = ""', "[embed] model"),
    ],
    ids=["model-empty", "model-blank", "model-absent", "effort-empty", "effort-absent", "embed-empty"],
)
def test_load_engine_config_missing_or_blank_key_raises_with_name_only(
    tmp_path: Path, old: str, new: str, name: str
) -> None:
    with pytest.raises(SettingsError) as info:
        load_engine_config(edited(tmp_path, old, new))
    assert (info.value.missing, info.value.invalid) == ([name], [])


@pytest.mark.parametrize(
    ("old", "new", "name"),
    [
        ('reasoning_effort = "medium"', 'reasoning_effort = "strongest"', "[loop] reasoning_effort"),
        ("max_rounds = 3", "max_rounds = 0", "[loop] max_rounds"),
        ("max_output_tokens = 4000", 'max_output_tokens = "4000"', "[loop] max_output_tokens"),
        ("chunk_gap_s = 20", "chunk_gap_s = 0", "[llm] chunk_gap_s"),
        ("max_retries = 0", "max_retries = -1", "[llm] max_retries"),
    ],
    ids=["effort-unknown", "rounds-0", "tokens-text", "gap-0", "retries-negative"],
)
def test_load_engine_config_malformed_value_reported_as_invalid(
    tmp_path: Path, old: str, new: str, name: str
) -> None:
    with pytest.raises(SettingsError) as info:
        load_engine_config(edited(tmp_path, old, new))
    assert (info.value.missing, info.value.invalid) == ([], [name])


def test_load_engine_config_unreadable_file_reports_the_path_variable(tmp_path: Path) -> None:
    broken = tmp_path / "broken.toml"
    broken.write_text("[loop\nmodel = ", encoding="utf-8")
    failures = []
    for path in (tmp_path / "absent.toml", broken):
        with pytest.raises(SettingsError) as info:
            load_engine_config(path)
        failures.append((info.value.missing, info.value.invalid))
    assert failures == [([], ["YRIS_CHAT_CONFIG_PATH"])] * 2


@pytest.mark.case(27)
@pytest.mark.parametrize(
    ("old", "new", "name"),
    [
        ('model = "test-loop-model"', 'model = ""', "[loop] model"),
        ('reasoning_effort = "medium"', 'reasoning_effort = ""', "[loop] reasoning_effort"),
    ],
    ids=["model", "effort"],
)
def test_create_app_with_a_blank_model_or_effort_exits_and_logs_the_key_name_only(
    tmp_path: Path, logs, old: str, new: str, name: str
) -> None:
    env = dict(VALID, **CHAT_ENV | {"YRIS_CHAT_CONFIG_PATH": str(edited(tmp_path, old, new))})
    with pytest.raises(SystemExit) as info:
        production_app(env)
    record = next(line for line in logs.lines() if line["message"].startswith("필수 설정"))
    assert (info.value.code, record["missing"]) == (1, f"['{name}']")
    assert "test-guard-model" not in logs.text()  # 다른 값은 로그에 나가지 않는다
    assert CHAT_ENV["OPENAI_API_KEY"] not in logs.text()
