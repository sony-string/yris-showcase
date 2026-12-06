"""자막 사실 색인 배치 — `yris_guide_gen.subtitle_fact` → `yris_chatbot.subtitle_embedding`
(SPEC-FDH-12-chatbot-core §6, 구조 문서 §4 · PoC `build_subtitle_index.py` + `translate_subtitle_index.py`).

    python -m app.guide_chat.agent.subtitle_index --anime-id <id>

작품 하나를 돈다. 다시 돌려도 같은 결과다(멱등).
  1. 원본에서 사라졌거나 비활성이 된 사실을 색인에서 지운다.
  2. 색인에 없거나 `version_hash` · 임베딩 모델이 달라진 사실(event · death)을 임베딩한다 — `text_src`는
     비운다(다시 한글화 대상이 된다). 같으면 건너뛴다.
  3. 일본어가 섞인 행(`text_src`가 빈 것만)을 회차 단위로 한글화하고 다시 임베딩한다 — 원문은 `text_src`.
환경변수: `DB_*` 넷 · `YRIS_CHAT_CORPUS_DB_NAME`(읽기) · `YRIS_CHAT_DB_NAME`(쓰기) ·
`YRIS_CHAT_CONFIG_PATH` · `OPENAI_API_KEY` — 서비스와 같은 이름이라 운영에서는 서비스 태스크 정의를 그대로 쓴
일회성 태스크로 돌린다.
로그에는 개수만 남긴다 — 사실 본문은 넣지 않는다.
"""

from __future__ import annotations

import argparse
import json
import logging
import os
from collections.abc import Mapping, Sequence
from typing import Any

import psycopg
from openai import OpenAI

from app.episode_recall.obs.logging import configure_logging
from app.episode_recall.settings import SettingsError
from app.guide_chat.agent.config import EngineConfig, load_engine_config
from app.guide_chat.agent.corpus import Work
from app.guide_chat.agent.episodes import INDEX_PREFIX
from app.guide_chat.agent.prompts import Prompts, load_prompts
from app.guide_chat.settings import CORPUS_DB_NAME_ENV, DB_ENV, DB_NAME_ENV, dsn
from app.guide_chat.store import build_read_pool

logger = logging.getLogger(__name__)

EMBED_BATCH = 64
REFERENCE_MAX = 30  # 한글화 콜에 참고로 주는 같은 회차의 한국어 사실 수
JA = r"[ぁ-んァ-ン一-龥]"  # 일본어(가나 · 한자)가 섞였는가 — PostgreSQL 정규식으로도 쓴다
ENV = (*DB_ENV, CORPUS_DB_NAME_ENV, DB_NAME_ENV, "YRIS_CHAT_CONFIG_PATH", "OPENAI_API_KEY")

UPSERT = """
    insert into subtitle_embedding
        (fact_id, anime_id, episode, fact_type, text, text_src, line_anchors, version_hash, model, embedding)
    values (%s, %s, %s, %s, %s, null, %s, %s, %s, %s::vector)
    on conflict (fact_id) do update set
        episode = excluded.episode, fact_type = excluded.fact_type, text = excluded.text, text_src = null,
        line_anchors = excluded.line_anchors, version_hash = excluded.version_hash, model = excluded.model,
        embedding = excluded.embedding
"""


def _embed(client: OpenAI, model: str, texts: Sequence[str]) -> list[str]:
    """글 묶음 → 벡터 리터럴들(같은 순서)."""
    data = client.embeddings.create(model=model, input=list(texts)).data
    return [str(item.embedding) for item in sorted(data, key=lambda item: item.index)]


def sync_embeddings(work: Work, index: psycopg.Connection, client: OpenAI, config: EngineConfig) -> dict:
    """원본과 색인을 맞춘다 — 지울 것은 지우고, 없거나 달라진 것만 임베딩한다."""
    facts = work.q(
        """
        select fact_id, episode_ordinal, fact_type, content, line_anchors, version_hash
        from subtitle_fact
        where anime_id = %s and is_active and fact_type in ('event', 'death')
        order by episode_ordinal, fact_id
        """,
        (work.anime_id,),
    )
    indexed = {
        fact_id: (version_hash, model)
        for fact_id, version_hash, model in index.execute(
            "select fact_id, version_hash, model from subtitle_embedding where anime_id = %s",
            (work.anime_id,),
        )
    }
    gone = sorted(set(indexed) - {fact[0] for fact in facts})
    if gone:
        index.execute(
            "delete from subtitle_embedding where anime_id = %s and fact_id = any(%s)", (work.anime_id, gone)
        )
        index.commit()
    stale = [fact for fact in facts if indexed.get(fact[0]) != (fact[5], config.embed_model)]
    for start in range(0, len(stale), EMBED_BATCH):
        batch = stale[start : start + EMBED_BATCH]
        texts = [f"[ep{episode}] {content}" for _, episode, _, content, _, _ in batch]
        vectors = _embed(client, config.embed_model, texts)
        for (fact_id, episode, fact_type, _, anchors, version_hash), text, vector in zip(
            batch, texts, vectors, strict=True
        ):
            index.execute(
                UPSERT,
                (
                    fact_id,
                    work.anime_id,
                    episode,
                    fact_type,
                    text,
                    list(anchors or []),
                    version_hash,
                    config.embed_model,
                    vector,
                ),
            )
        index.commit()  # 묶음마다 — 도중에 끊겨도 다음 실행이 남은 것만 한다
    return {"facts": len(facts), "deleted": len(gone), "embedded": len(stale)}


def koreanize(
    work: Work, index: psycopg.Connection, client: OpenAI, config: EngineConfig, prompts: Prompts
) -> int:
    """일본어가 섞인 행을 회차 단위로 한글화한다 — 원문은 `text_src`에 두고 다시 임베딩한다."""
    rows = index.execute(
        "select fact_id, episode, text from subtitle_embedding"
        " where anime_id = %s and text_src is null and text ~ %s order by episode, fact_id",
        (work.anime_id, JA),
    ).fetchall()
    by_episode: dict[int, list[tuple[Any, str]]] = {}
    for fact_id, episode, text in rows:
        by_episode.setdefault(episode, []).append((fact_id, INDEX_PREFIX.sub("", text)))
    for episode, items in by_episode.items():
        reference = index.execute(
            "select text from subtitle_embedding where anime_id = %s and episode = %s and text !~ %s"
            " order by fact_id limit %s",
            (work.anime_id, episode, JA, REFERENCE_MAX),
        ).fetchall()
        names = [f"{g['en']} = {g['ko']}" for g in work.glossary(episode) if g["person"]]
        system = "\n\n".join(
            [
                prompts.subtitle_translate,
                "REFERENCE (Korean facts from the same episode):\n"
                + "\n".join(f"- {INDEX_PREFIX.sub('', text)}" for (text,) in reference),
                "GLOSSARY (English = Korean, up to this episode):\n" + "\n".join(names),
            ]
        )
        request = {"items": [{"id": i, "text": text} for i, (_, text) in enumerate(items)]}
        response = client.chat.completions.create(
            model=config.translate_model,
            response_format={"type": "json_object"},
            messages=[
                {"role": "system", "content": system},
                {"role": "user", "content": json.dumps(request, ensure_ascii=False)},
            ],
        )
        answer = json.loads(response.choices[0].message.content or "{}")
        korean = {item["id"]: str(item["ko"]).strip() for item in answer.get("items", [])}
        if any(not korean.get(i) for i in range(len(items))):
            # 빠진 것이 있으면 그 회차를 쓰지 않는다 — `text_src`가 비어 있어 다음 실행이 다시 한다
            raise RuntimeError(f"한글화 응답에 빠진 항목이 있다: episode {episode}")
        texts = [f"[ep{episode}] {korean[i]}" for i in range(len(items))]
        vectors = _embed(client, config.embed_model, texts)
        for (fact_id, _), text, vector in zip(items, texts, vectors, strict=True):
            index.execute(
                "update subtitle_embedding set text_src = text, text = %s, embedding = %s::vector"
                " where fact_id = %s",
                (text, vector, fact_id),
            )
        index.commit()
    return len(rows)


def run(
    work: Work, index: psycopg.Connection, client: OpenAI, config: EngineConfig, prompts: Prompts
) -> dict[str, int]:
    """작품 하나의 색인을 원본에 맞춘다 → 개수(`facts` · `deleted` · `embedded` · `koreanized`)."""
    counts = sync_embeddings(work, index, client, config)
    counts["koreanized"] = koreanize(work, index, client, config, prompts)
    logger.info("자막 색인 배치", extra={"anime_id": work.anime_id, **counts})
    return counts


def main(
    argv: Sequence[str] | None = None, env: Mapping[str, str] | None = None, *, configure_logs: bool = True
) -> int:
    parser = argparse.ArgumentParser(description="자막 사실 색인 배치(작품 단위)")
    parser.add_argument("--anime-id", type=int, required=True)
    args = parser.parse_args(argv)
    if configure_logs:
        configure_logging()
    source = os.environ if env is None else env
    try:
        missing = [name for name in ENV if not source.get(name, "").strip()]
        if missing:
            raise SettingsError(missing, [])
        config = load_engine_config(source["YRIS_CHAT_CONFIG_PATH"])
    except SettingsError as exc:
        logger.error("필수 설정이 없어 돌리지 않음", extra={"missing": exc.missing, "invalid": exc.invalid})
        return 1
    client = OpenAI(
        api_key=source["OPENAI_API_KEY"], timeout=config.call_timeout_s, max_retries=config.max_retries
    )
    corpus_pool = build_read_pool(dsn(source, CORPUS_DB_NAME_ENV), max_size=1)
    corpus_pool.open()
    try:
        # 색인 풀 자리는 비운다 — 배치는 색인을 쓰기 연결로 직접 읽고 쓴다
        work = Work(args.anime_id, corpus_pool, None)  # type: ignore[arg-type]
        with psycopg.connect(dsn(source, DB_NAME_ENV)) as index:
            run(work, index, client, config, load_prompts())
    finally:
        corpus_pool.close()
        client.close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
