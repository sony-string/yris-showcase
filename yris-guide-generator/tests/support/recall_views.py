"""챗봇 근거 뷰(0184·0185, FDH-254) `-m pg` 시험 공용 — 스키마 적재·운영 이름 role·원천 행 빌더.

권한 시험은 운영과 같은 이름의 role(`chatbot_api`·`admin_api`)을 쓴다. superuser로 보면 조건부
GRANT가 건너뛰어진 것이 보이지 않기 때문이다(`backend/cross-database.md` §9). 그래서 적재와 원천
픽스처 주입은 superuser 커넥션이 하고, 조회만 `SET ROLE chatbot_api`로 돈다 — 적재가 그 role로 돌면
GRANT를 거는 쪽과 받는 쪽이 같아져 검증이 무의미해지고, 원천 테이블 쓰기 권한은 의도적으로 없다.

role은 적재 **전에** 만든다. 0136(`admin_api`)·0184·0185(`chatbot_api`)의 부여가 role 존재 조건부라, 적재
뒤에 만들면 부여가 조용히 빠진 상태를 시험하게 된다. role은 클러스터 전역이라 지우지 않고 재사용한다.
「계정 없음」 갈래는 `chatbot_role_hidden`이 role 이름을 잠시 바꿔 재현한다.
"""

from __future__ import annotations

import contextlib
import pathlib
import random
from collections.abc import Iterator
from typing import Any

from pipeline.store_bridge import delta_id_for

from tests.support.pg_fixtures import DROP_TABLES, MIGRATION_FILES

MIGRATIONS_DIR = pathlib.Path(__file__).resolve().parents[2] / "migrations"
RECALL_MIGRATION = "0184_publish_contract_recall_views.sql"
# 0184 부여 블록 재실행 — 운영에서 0184가 계정 생성 전에 적용돼 건너뛴 부여(FDH-254).
RECALL_GRANT_MIGRATION = "0185_publish_contract_recall_views_grant.sql"
RECALL_VIEWS = ("v_recall_chunk", "v_recall_glossary", "v_recall_anime")
ROLES = ("admin_api", "chatbot_api")
HIDDEN_CHATBOT_ROLE = "chatbot_api_fdh254_hidden"

EMBED_MODEL = "gemini-embedding-001"
EMBED_DIM = 3072

# SPEC §3.4 코퍼스 지문 — engine이 캐시 무효화에 쓰는 모양 그대로. 정렬은 `COLLATE "C"`(바이트 순)라
# DB 기본 정렬 규칙과 무관하게 같은 해시를 낸다(케이스 21b).
FINGERPRINT_SQL = (
    "SELECT count(*), md5(string_agg(concat_ws(':', chunk_key, season, in_season_no), ','"
    ' ORDER BY chunk_key COLLATE "C")) FROM contract.v_recall_chunk'
    " WHERE anime_id = %s AND model = %s AND dimension = %s"
)


def ensure_roles(cur: Any, roles: tuple[str, ...] = ROLES) -> None:
    """운영과 같은 이름의 role을 없으면 만든다(NOLOGIN — 시험은 superuser 세션의 SET ROLE로 쓴다)."""
    for role in roles:
        cur.execute(
            "DO $$ BEGIN"
            f" IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = '{role}') THEN"
            f"  CREATE ROLE {role} NOLOGIN;"
            " END IF; END $$;"
        )


def reset_and_apply(cur: Any, *, through: str | None = None, roles: tuple[str, ...] = ROLES) -> None:
    """계약 스키마·원천 테이블을 비우고 픽스처 목록(0184·0185 포함)을 순번대로 다시 적용한다.

    `through`를 주면 그 파일까지만 적용한다. `roles`는 적재 전에 만들 role이다 — 「계정 없음」을
    재현할 때는 `chatbot_role_hidden` 안에서 `chatbot_api`를 빼고 부른다(넣으면 새로 만들어진다).
    """
    cur.execute("DROP SCHEMA IF EXISTS contract CASCADE;")
    cur.execute(f"DROP TABLE IF EXISTS {', '.join(DROP_TABLES)} CASCADE;")
    ensure_roles(cur, roles)
    names = MIGRATION_FILES if through is None else MIGRATION_FILES[: MIGRATION_FILES.index(through) + 1]
    for name in names:
        cur.execute((MIGRATIONS_DIR / name).read_text(encoding="utf-8"))


@contextlib.contextmanager
def chatbot_role_hidden(cur: Any) -> Iterator[None]:
    """`chatbot_api`를 잠시 다른 이름으로 숨긴다 — role 조건부 부여가 「계정 없음」 갈래를 탄다.

    role은 클러스터 전역이라 지우지 않는다(다른 DB의 부여가 있어도 안전하고, 되돌리면 원래 role과
    그 권한이 그대로 돌아온다). 블록을 빠져나온 시점이 운영의 「계정을 뒤늦게 만든」 시점이다.
    """
    ensure_roles(cur, ("chatbot_api",))
    cur.execute(f"ALTER ROLE chatbot_api RENAME TO {HIDDEN_CHATBOT_ROLE};")
    try:
        yield
    finally:
        cur.execute(f"ALTER ROLE {HIDDEN_CHATBOT_ROLE} RENAME TO chatbot_api;")


def recall_migration_sql() -> str:
    return (MIGRATIONS_DIR / RECALL_MIGRATION).read_text(encoding="utf-8")


def recall_grant_migration_sql() -> str:
    return (MIGRATIONS_DIR / RECALL_GRANT_MIGRATION).read_text(encoding="utf-8")


def vector_literal(seed: int, dimension: int = EMBED_DIM) -> str:
    """결정적 pgvector 리터럴(`[..]`) — 같은 seed면 같은 벡터."""
    rng = random.Random(seed)
    return "[" + ",".join(f"{rng.uniform(-1.0, 1.0):.6f}" for _ in range(dimension)) + "]"


def insert_axis(
    cur: Any, anime_id: int, episode_ordinal: int, season: int | None, in_season_no: int | None
) -> None:
    cur.execute(
        "INSERT INTO episode_axis (anime_id, episode_ordinal, season, in_season_no, source_revision)"
        " VALUES (%s, %s, %s, %s, 'rev-1')",
        (anime_id, episode_ordinal, season, in_season_no),
    )


def insert_version(
    cur: Any,
    anime_id: int,
    episode_ordinal: int,
    block: str,
    *,
    version: int,
    body_hash: str | None,
    fold_keys: tuple[str, ...],
    lane: str = "canon",
    max_episode_touched: int | None = None,
    activate: bool = True,
) -> None:
    """delta 판 1개와 그 사실들을 넣는다. `activate`면 활성 포인터를 이 판으로 옮긴다."""
    cur.execute(
        "INSERT INTO delta_version (anime_id, episode_ordinal, block, lane, version,"
        " max_episode_touched, body_hash) VALUES (%s, %s, %s, %s, %s, %s, %s)"
        " RETURNING delta_version_id",
        (
            anime_id,
            episode_ordinal,
            block,
            lane,
            version,
            max_episode_touched if max_episode_touched is not None else episode_ordinal,
            body_hash,
        ),
    )
    version_id = cur.fetchone()[0]
    for fold_key in fold_keys:
        cur.execute(
            "INSERT INTO delta_fact (delta_version_id, fold_key, kind) VALUES (%s, %s, 'new')",
            (version_id, fold_key),
        )
    if activate:
        point(cur, anime_id, episode_ordinal, block, version)


def point(cur: Any, anime_id: int, episode_ordinal: int, block: str, version: int) -> None:
    """활성 포인터를 그 판으로 옮긴다(포인터 전환 = append-only 위반이 아님)."""
    cur.execute(
        "INSERT INTO delta_active_pointer (anime_id, episode_ordinal, block, active_version)"
        " VALUES (%s, %s, %s, %s)"
        " ON CONFLICT (anime_id, episode_ordinal, block)"
        " DO UPDATE SET active_version = EXCLUDED.active_version, updated_at = now()",
        (anime_id, episode_ordinal, block, version),
    )


def delta_id(anime_id: int, episode_ordinal: int, block: str, fold_key: str, body_hash: str) -> str:
    """정본 규칙(`pipeline/store_bridge.py` `delta_id_for`) 그대로 — 뷰가 SQL로 다시 만드는 값."""
    return delta_id_for(anime_id, episode_ordinal, block, fold_key, body_hash)


def insert_embedding(
    cur: Any,
    chunk_key: str,
    *,
    anime_id: int,
    source_id: str,
    source_kind: str = "delta",
    ordinal: int = 0,
    chunk_text: str | None = None,
    model: str = EMBED_MODEL,
    dimension: int = EMBED_DIM,
    seed: int | None = None,
    max_episode_touched: int = 1,
) -> None:
    """임베딩 행 1개. `seed`가 없으면 벡터는 빈 값(원천이 허용)."""
    cur.execute(
        "INSERT INTO embedding (chunk_key, anime_id, source_kind, source_id, max_episode_touched,"
        " ordinal, chunk_text, model, dimension, embedding)"
        " VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s::vector)",
        (
            chunk_key,
            anime_id,
            source_kind,
            source_id,
            max_episode_touched,
            ordinal,
            chunk_text if chunk_text is not None else f"text of {chunk_key}",
            model,
            dimension,
            vector_literal(seed) if seed is not None else None,
        ),
    )


def insert_glossary(
    cur: Any,
    anime_id: int,
    entity_id: str,
    surface_en: str,
    display_ko: str | None,
    *,
    is_person: bool = True,
    withdrawn: bool = False,
) -> None:
    cur.execute(
        "INSERT INTO glossary_entry (anime_id, entity_id, surface_en, display_ko, is_person,"
        " provenance, match_stage, withdrawn_at, withdrawn_by)"
        " VALUES (%s, %s, %s, %s, %s, 'exact-match', 'exact-key', %s, %s)",
        (
            anime_id,
            entity_id,
            surface_en,
            display_ko,
            is_person,
            "2026-09-01T00:00:00Z" if withdrawn else None,
            "김검수" if withdrawn else None,
        ),
    )


def insert_anime(cur: Any, anime_id: int, title_ko: str | None, title_english: str | None) -> None:
    cur.execute(
        "INSERT INTO anime_meta (anime_id, title_ko, title_ko_provenance, title_english)"
        " VALUES (%s, %s, %s, %s)",
        (anime_id, title_ko, "collected" if title_ko is not None else None, title_english),
    )
