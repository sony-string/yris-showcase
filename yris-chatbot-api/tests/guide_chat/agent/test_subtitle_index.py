"""자막 사실 색인 배치(SPEC-FDH-12-chatbot-core §6, T-29~T-31) — 멱등 · 갱신 · 한글화 대상.

합성 코퍼스의 자막 사실: 활성 event · death 5건(그중 `sub-12-ja`에 일본어가 섞였다) · 비활성 1건 ·
name_reveal 1건.
"""

from __future__ import annotations

import json
from collections.abc import Iterator
from typing import Any

import psycopg
import pytest
from app.guide_chat.agent import subtitle_index
from app.guide_chat.agent.prompts import load_prompts

from tests.guide_chat.agent.corpus_data import AOT, OTHER, fact_id
from tests.guide_chat.agent.support import CONFIG_PATH, FakeOpenAI, OpenAIServer, engine_config
from tests.guide_chat.support import CHAT_ENV, database_env

pytestmark = pytest.mark.pg
VECTOR = [1.0] + [0.0] * 3071
JA_SOURCE = "[ep12] エレン은 지하실로 향한다."
JA_KOREAN = "[ep12] 에렌은 지하실로 향한다."


def translate(body: dict[str, Any]) -> str:
    """한글화 콜 대역 — 일본어 이름만 한국어로 바꾼다."""
    items = json.loads(body["messages"][1]["content"])["items"]
    done = [{"id": item["id"], "ko": item["text"].replace("エレン", "에렌")} for item in items]
    return json.dumps({"items": done}, ensure_ascii=False)


@pytest.fixture
def index(index_dsn: str) -> Iterator[psycopg.Connection]:
    """빈 자막 색인에 붙은 쓰기 연결."""
    with psycopg.connect(index_dsn) as conn:
        conn.execute("TRUNCATE subtitle_embedding")
        conn.commit()
        yield conn


def batch(corpus: Any, index: psycopg.Connection, fake: FakeOpenAI, **overrides: Any) -> dict[str, int]:
    return subtitle_index.run(
        corpus.work(AOT), index, fake.sync_client(), engine_config(**overrides), load_prompts()
    )


def indexed(index: psycopg.Connection, anime_id: int = AOT) -> dict[Any, tuple]:
    rows = index.execute(
        "select fact_id, episode, fact_type, text, text_src, version_hash, model from subtitle_embedding"
        " where anime_id = %s",
        (anime_id,),
    ).fetchall()
    return {row[0]: row[1:] for row in rows}


@pytest.mark.case(29)
def test_batch_run_twice_makes_no_embedding_or_translation_call_the_second_time(corpus, index) -> None:
    fake = FakeOpenAI(translate, embedding=lambda text: VECTOR)
    first = batch(corpus, index, fake)
    calls = fake.paths()
    second = batch(corpus, index, fake)
    assert first == {"facts": 5, "deleted": 0, "embedded": 5, "koreanized": 1}
    assert calls == ["/embeddings", "/chat/completions", "/embeddings"]
    assert (second, fake.paths()) == ({"facts": 5, "deleted": 0, "embedded": 0, "koreanized": 0}, calls)
    assert len(fake.requests[0][1]["input"]) == 5  # 임베딩은 묶어서 한 번에


@pytest.mark.case(29)
def test_batch_indexes_only_active_event_and_death_facts_of_the_work(corpus, index) -> None:
    batch(corpus, index, FakeOpenAI(translate, embedding=lambda text: VECTOR))
    rows = indexed(index)
    assert sorted(rows) == sorted(
        fact_id(n) for n in ("sub-4", "sub-4-death", "sub-8", "sub-12-ja", "sub-12-ko")
    )
    assert rows[fact_id("sub-4-death")] == (
        4,
        "death",
        "[ep4] 한 병사가 거인에게 죽는다.",
        None,
        "hash-sub-4-death",
        "test-embed-model",
    )
    assert indexed(index, OTHER) == {}  # 다른 작품은 건드리지 않는다


@pytest.mark.case(29)
def test_batch_embeds_everything_again_when_the_embedding_model_changes(corpus, index) -> None:
    fake = FakeOpenAI(translate, embedding=lambda text: VECTOR)
    batch(corpus, index, fake)
    again = batch(corpus, index, fake, embed_model="test-embed-model-2")
    models = {row[-1] for row in indexed(index).values()}
    assert (again["embedded"], models) == (5, {"test-embed-model-2"})


@pytest.mark.case(30)
def test_batch_re_embeds_a_changed_fact_resets_its_source_text_and_deletes_inactive_ones(
    corpus, corpus_dsn, index
) -> None:
    fake = FakeOpenAI(translate, embedding=lambda text: VECTOR)
    batch(corpus, index, fake)
    changed, dropped = fact_id("sub-12-ja"), fact_id("sub-8")
    with psycopg.connect(corpus_dsn, autocommit=True) as source:
        source.execute(
            "UPDATE subtitle_fact SET version_hash = 'hash-2', content = 'エレン은 지하실 문을 연다.'"
            " WHERE fact_id = %s",
            (changed,),
        )
        source.execute("UPDATE subtitle_fact SET is_active = false WHERE fact_id = %s", (dropped,))
        try:
            before = len(fake.requests)
            synced = subtitle_index.sync_embeddings(
                corpus.work(AOT), index, fake.sync_client(), engine_config()
            )
            after_sync = indexed(index)[changed]
            koreanized = subtitle_index.koreanize(
                corpus.work(AOT), index, fake.sync_client(), engine_config(), load_prompts()
            )
        finally:
            source.execute(
                "UPDATE subtitle_fact SET version_hash = 'hash-sub-12-ja',"
                " content = 'エレン은 지하실로 향한다.' WHERE fact_id = %s",
                (changed,),
            )
            source.execute("UPDATE subtitle_fact SET is_active = true WHERE fact_id = %s", (dropped,))
    rows = indexed(index)
    assert synced == {"facts": 4, "deleted": 1, "embedded": 1}
    assert after_sync[2:5] == ("[ep12] エレン은 지하실 문을 연다.", None, "hash-2")  # `text_src`가 비워졌다
    assert (koreanized, dropped in rows) == (1, False)
    assert rows[changed][2:5] == (
        "[ep12] 에렌은 지하실 문을 연다.",
        "[ep12] エレン은 지하실 문을 연다.",
        "hash-2",
    )
    assert [len(body["input"]) for path, body in fake.requests[before:] if path == "/embeddings"] == [1, 1]


@pytest.mark.case(31)
def test_batch_koreanizes_only_rows_with_japanese_and_keeps_the_original_in_text_src(corpus, index) -> None:
    fake = FakeOpenAI(translate, embedding=lambda text: VECTOR)
    batch(corpus, index, fake)
    rows = indexed(index)
    request = next(body for path, body in fake.requests if path == "/chat/completions")
    system, sent = request["messages"][0]["content"], json.loads(request["messages"][1]["content"])
    assert (rows[fact_id("sub-12-ja")][2], rows[fact_id("sub-12-ja")][3]) == (JA_KOREAN, JA_SOURCE)
    assert {row[3] for key, row in rows.items() if key != fact_id("sub-12-ja")} == {None}
    assert sent == {"items": [{"id": 0, "text": "エレン은 지하실로 향한다."}]}  # 섞인 행만 보낸다
    assert request["model"] == "test-translate-model"
    assert "- 미카사가 엘런을 뒤쫓는다." in system  # 같은 회차의 한국어 사실이 참고로 간다
    assert ("Eren Jaeger = 엘런 예거" in system, "Female Titan" in system) == (True, False)  # 그 회차까지


@pytest.mark.case(31)
def test_batch_leaves_the_episode_untouched_when_the_translation_misses_an_item(corpus, index) -> None:
    fake = FakeOpenAI('{"items": []}', embedding=lambda text: VECTOR)
    with pytest.raises(RuntimeError):
        batch(corpus, index, fake)
    index.rollback()
    assert indexed(index)[fact_id("sub-12-ja")][2:4] == (JA_SOURCE, None)  # 다음 실행이 다시 한다


def test_main_without_the_required_environment_exits_with_one_and_logs_names_only(logs) -> None:
    code = subtitle_index.main(
        ["--anime-id", "3"], {"OPENAI_API_KEY": "sk-secret-value"}, configure_logs=False
    )
    record = next(line for line in logs.lines() if line["message"].startswith("필수 설정"))
    missing = [*subtitle_index.ENV[:-1]]  # `OPENAI_API_KEY`만 줬다
    assert (code, record["missing"]) == (1, str(missing))
    assert missing[:4] == ["DB_HOST", "DB_PORT", "DB_USERNAME", "DB_PASSWORD"]
    assert "sk-secret-value" not in logs.text()


def test_main_runs_the_batch_for_one_work_over_real_connections(
    corpus_dsn, index_dsn, index, logs, monkeypatch: pytest.MonkeyPatch
) -> None:
    env = CHAT_ENV | database_env(index_dsn, corpus_dsn) | {"YRIS_CHAT_CONFIG_PATH": str(CONFIG_PATH)}
    with OpenAIServer([], FakeOpenAI(translate, embedding=lambda text: VECTOR)) as server:
        monkeypatch.setenv("OPENAI_BASE_URL", server.url)
        code = subtitle_index.main(["--anime-id", str(AOT)], env, configure_logs=False)
    record = next(line for line in logs.lines() if line["message"] == "자막 색인 배치")
    counts = {key: record[key] for key in ("anime_id", "facts", "deleted", "embedded", "koreanized")}
    assert (code, counts) == (0, {"anime_id": AOT, "facts": 5, "deleted": 0, "embedded": 5, "koreanized": 1})
    assert (len(indexed(index)), "지하실" in logs.text()) == (5, False)  # 로그에 사실 본문이 없다
