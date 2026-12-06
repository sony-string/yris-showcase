"""`-m pg` 공개 회차 교정 규모 시험 — 진격의 거인 규모 합성 작품(케이스 54).

93화 × 블록 10 × 언어 2 = 활성 판 1,860장(판마다 이름이 든 본문 약 4KB, 가림 토큰·가림 기록), 정책 줄 1,000개
(레지스트리 300·명단 500·자막 200, 레지스트리 줄마다 글로서리 한국어 표기), 활성 delta 사실 약 2,800개(첫 등장
재료), 다른 이름의 기록표 행 500·변경 기록 2,000. 같은 표를 쓰는 다른 작품(30화)도 싣는다 — 작품 조건이 실제로
걸러야 하는 행이다.

조회 모양은 미리보기 최악(묶음 표기 4개·1화 → 끝까지 가림·두 언어 전 구간) · 앞당김(끝까지 가림 → 1화) ·
저장(같은 최악, 되돌림) · 이름 줄 뷰 작품 조회(가린 곳 수 포함) · 다시 만들어질 뷰 수 · 검수 큐 작품 조회이고
각 1초 안에 끝나야 한다. PR CI에는 DB가 없어 로컬에서만 돈다(`-m pg`, YRIS_TEST_PG_DSN 미설정 시 skip).
"""

from __future__ import annotations

import json
import os
import random
import time
import uuid
from datetime import UTC, datetime, timedelta

import pytest

from tests.support.recall_views import reset_and_apply

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
_ROLES = ("admin_api", "chatbot_api", "yris_admin_api")

WORK = 950001
NEIGHBOR = 950002
EPISODES = {WORK: 93, NEIGHBOR: 30}
BLOCKS = (
    "episode-summary", "character-graph", "season-summary", "clue-board", "timeline",
    "music-releases", "world-memo", "battle-record", "deduction-board", "ability-table",
)
POLICY_ROWS = {"registry": 300, "roster": 500, "subtitle": 200}
LIMIT_SECONDS = 1.0
REPEAT = 3
BASE_TIME = datetime(2026, 1, 1, tzinfo=UTC)
ZEKE = f"{WORK}:character:zeke"
GROUP = "zeke"
GROUP_ROWS = (
    ("Zeke", "subtitle", ("Zeke",)),
    ("Zeke Yeager", "roster", ("Zeke Yeager",)),
    ("지크", "roster", ("지크",)),
    (ZEKE, "registry", ("Zeke Jaeger",)),
)

_SENTENCE = (
    "During the expedition beyond the wall the scouts regroup at the forest edge; {a} argues with {b} that "
    "the titan's movement means the enemy already knows the route, and the squad changes formation. "
)


def _names(anime: int) -> list[tuple[str, str, str]]:
    """(이름 키, 출처, 대표 표면) — 레지스트리·명단·자막 줄."""
    out = []
    for i in range(POLICY_ROWS["registry"]):
        out.append((f"{anime}:character:c{i:03d}", "registry", f"Person{i:03d} Surname"))
    for i in range(POLICY_ROWS["roster"]):
        out.append((f"명단{i:03d}", "roster", f"명단인물{i:03d}"))
    for i in range(POLICY_ROWS["subtitle"]):
        out.append((f"Sub{i:03d}", "subtitle", f"Sub{i:03d}"))
    return out


def build_scale_fixture(cur) -> None:
    """두 작품의 정책 줄·글로서리·엔티티·delta·활성 판·기록표·변경 기록을 싣는다(결정적 — 고정 시드)."""
    rng = random.Random(364)
    for anime, episodes in EPISODES.items():
        names = _names(anime)
        surfaces = [surface for _key, _source, surface in names]
        policy = [
            (anime, key, surface, rng.randint(1, episodes + 10) if rng.random() < 0.9 else None, source,
             [surface], "subtitle" if source != "registry" else "registry", key, source)
            for key, source, surface in names
        ]
        if anime == WORK:
            policy += [
                (anime, key, surfaces_[0], 1, source, list(surfaces_), _basis(source), GROUP, source)
                for key, source, surfaces_ in GROUP_ROWS
            ]
        cur.executemany(
            "INSERT INTO name_exposure_policy (anime_id, name_key, surface, reveal_start, source, surfaces,"
            " reveal_basis, group_key, name_role) VALUES (%s, %s, %s, %s, %s, %s::text[], %s, %s, %s)",
            policy,
        )
        registry = [key for key, source, _surface in names if source == "registry"]
        if anime == WORK:
            registry.append(ZEKE)
        cur.executemany(
            "INSERT INTO glossary_entry (anime_id, entity_id, surface_en, display_ko, is_person, provenance,"
            " match_stage) VALUES (%s, %s, %s, %s, true, 'exact-match', 'exact-key')",
            [(anime, key, key.rsplit(":", 1)[-1], "지크 예거" if key == ZEKE else f"한국어{key[-3:]}")
             for key in registry],
        )
        cur.executemany(
            "INSERT INTO entity (entity_id, anime_id, kind, origin_lane)"
            " VALUES (%s, %s, 'character', 'canon')",
            [(key, anime) for key in registry],
        )
        _deltas(cur, anime, episodes, registry, rng)
        group_spellings = ["Zeke", "Zeke Yeager", "지크", "지크 예거"] if anime == WORK else []
        _views(cur, anime, episodes, surfaces + group_spellings, rng)
        if anime == WORK:
            _records(cur, anime, episodes, [key for key, _s, _f in names], rng)


def _deltas(cur, anime: int, episodes: int, registry: list[str], rng: random.Random) -> None:
    for episode in range(1, episodes + 1):
        for block in BLOCKS:
            cur.execute(
                "INSERT INTO delta_version (anime_id, episode_ordinal, block, lane, version,"
                " max_episode_touched, provenance, body_hash)"
                " VALUES (%s, %s, %s, 'canon', 1, %s, 'extracted', 'bh') RETURNING delta_version_id",
                (anime, episode, block, episode),
            )
            version_id = cur.fetchone()[0]
            cur.executemany(
                "INSERT INTO delta_fact (delta_version_id, fold_key, kind, payload, citations)"
                " VALUES (%s, %s, 'new', '{}'::jsonb, '[]'::jsonb)",
                [(version_id, rng.choice(registry)) for _ in range(3)],
            )
            cur.execute(
                "INSERT INTO delta_active_pointer (anime_id, episode_ordinal, block, active_version)"
                " VALUES (%s, %s, %s, 1)",
                (anime, episode, block),
            )


def _views(cur, anime: int, episodes: int, surfaces: list[str], rng: random.Random) -> None:
    rows = []
    for n in range(1, episodes + 1):
        for block in BLOCKS:
            for lang in ("en", "ko"):
                cast = rng.sample(surfaces, 36)
                text = "".join(_SENTENCE.format(a=cast[i], b=cast[i + 1]) for i in range(0, 36, 2))
                masked = rng.sample(cast, rng.randint(0, 4))
                payload = {"view": {"items": [{"text": text, "n": n}], "episodeAbsolute": n}}
                body = json.dumps(payload, ensure_ascii=False)
                rows.append((anime, n, lang, block, body, len(masked), masked))
    cur.executemany(
        "INSERT INTO materialized_view (anime_id, boundary_n, lang, block_type, status, input_hash, payload,"
        " mask_token_count, masked_surfaces)"
        " VALUES (%s, %s, %s, %s, 'published', 'h', %s::jsonb, %s, %s::text[])",
        rows,
    )


def _records(cur, anime: int, episodes: int, keys: list[str], rng: random.Random) -> None:
    pending = set()
    while len(pending) < 500:
        n, lang = rng.randint(1, episodes), rng.choice(("en", "ko"))
        pending.add((n, lang, rng.choice(BLOCKS), rng.choice(keys)))
    cur.executemany(
        "INSERT INTO name_reveal_rebuild_pending (anime_id, boundary_n, lang, block_type, name_key,"
        " direction, baseline_reveal_start, surface_hit, change_id)"
        " VALUES (%s, %s, %s, %s, %s, 'mask', 1, %s, 1)",
        [(anime, n, lang, block, key, rng.random() < 0.5) for n, lang, block, key in sorted(pending)],
    )
    cur.executemany(
        "INSERT INTO name_reveal_change (anime_id, name_key, group_key, change_kind, before_reveal_start,"
        " after_reveal_start, actor_name, reason, created_at)"
        " VALUES (%s, %s, %s, 'save', 1, 2, 'kim', '규모', %s)",
        [
            (anime, key, key, BASE_TIME + timedelta(seconds=i))
            for i, key in enumerate(rng.choices(keys, k=2000))
        ],
    )
    cur.executemany(
        "INSERT INTO view_rebuild_pending (anime_id, boundary_n, lang, block_type, recorded_job_id)"
        " VALUES (%s, %s, 'en', %s, %s)",
        [(anime, n, block, str(uuid.uuid4())) for n in range(1, episodes + 1, 7) for block in BLOCKS[:3]],
    )


def _basis(source: str) -> str:
    return "registry" if source == "registry" else "subtitle"


def _group_rows(reveal_key: str) -> str:
    """묶음 줄 전부의 요청 — 표기 4개를 모두 `reveal_key` 값으로 바꾼다(seen은 지금 값)."""
    rows = []
    for key, source, _surfaces in GROUP_ROWS:
        row = {"name_key": key, "seen": {"reveal_start": 1, "basis": _basis(source)}}
        if reveal_key == "mask":
            row["reveal_start"] = None
        rows.append(row)
    return json.dumps(rows, ensure_ascii=False)


# 조회 모양 — (이름, SQL, 매개변수). 저장은 되돌리는 트랜잭션 안에서 잰다.
PREVIEW_MASK = (
    "preview_mask_worst",
    "SELECT contract.preview_name_reveal(%s, %s, %s::jsonb)",
    (WORK, GROUP, _group_rows("mask")),
)
NAME_VIEW = ("name_view_anime", "SELECT * FROM contract.v_name_reveal WHERE anime_id = %s", (WORK,))
PENDING_COUNT = (
    "rebuild_pending_count",
    "SELECT count(*) FROM contract.v_view_rebuild_pending WHERE anime_id = %s",
    (WORK,),
)
REVIEW_QUEUE = (
    "review_queue_anime",
    "SELECT anime_id, boundary_n, lang, block_type, rebuild_pending, rebuild_pending_at"
    " FROM contract.v_review_queue WHERE anime_id = %s",
    (WORK,),
)
SAVE_MASK = (
    "save_mask_worst",
    "SELECT contract.save_name_reveal(%s, %s, %s::jsonb, 'kim', '규모')",
    (WORK, GROUP, _group_rows("mask")),
)


def unmask_preview(cur) -> tuple[str, str, tuple]:
    """앞당김 — 끝까지 가림으로 둔 묶음을 1화로(지금 값을 seen으로)."""
    cur.execute(
        "UPDATE name_exposure_policy SET reveal_start = NULL WHERE anime_id = %s AND group_key = %s",
        (WORK, GROUP),
    )
    rows = [{"name_key": key, "seen": {"reveal_start": None, "basis": _basis(source)}, "reveal_start": 1}
            for key, source, _surfaces in GROUP_ROWS]
    return (
        "preview_unmask",
        "SELECT contract.preview_name_reveal(%s, %s, %s::jsonb)",
        (WORK, GROUP, json.dumps(rows, ensure_ascii=False)),
    )


@pytest.fixture(scope="module")
def scale_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        reset_and_apply(cur, roles=_ROLES)
        build_scale_fixture(cur)
        cur.execute("ANALYZE")
    yield conn
    conn.close()


def _best_seconds(conn, sql: str, params: tuple, *, rollback: bool = False) -> float:
    best = float("inf")
    for _ in range(REPEAT):
        with conn.cursor() as cur:
            started = time.perf_counter()
            if rollback:
                with conn.transaction(force_rollback=True):
                    cur.execute(sql, params)
                    cur.fetchall()
            else:
                cur.execute(sql, params)
                cur.fetchall()
            best = min(best, time.perf_counter() - started)
    return best


def test_scale_fixture_has_the_intended_size(scale_conn) -> None:
    with scale_conn.cursor() as cur:
        cur.execute("SELECT count(*) FROM materialized_view_active WHERE anime_id = %s", (WORK,))
        assert cur.fetchone()[0] == 93 * 10 * 2
        cur.execute("SELECT count(*) FROM name_exposure_policy WHERE anime_id = %s", (WORK,))
        assert cur.fetchone()[0] == sum(POLICY_ROWS.values()) + len(GROUP_ROWS)
        cur.execute("SELECT count(*) FROM materialized_view_active WHERE anime_id = %s", (NEIGHBOR,))
        assert cur.fetchone()[0] == 30 * 10 * 2


def test_scale_read_and_write_shapes_finish_within_a_second(scale_conn) -> None:
    timings = {}
    for name, sql, params in (PREVIEW_MASK, NAME_VIEW, PENDING_COUNT, REVIEW_QUEUE):
        timings[name] = _best_seconds(scale_conn, sql, params)
    name, sql, params = SAVE_MASK
    timings[name] = _best_seconds(scale_conn, sql, params, rollback=True)
    with scale_conn.cursor() as cur, scale_conn.transaction(force_rollback=True):
        name, sql, params = unmask_preview(cur)
        best = float("inf")
        for _ in range(REPEAT):
            started = time.perf_counter()
            cur.execute(sql, params)
            cur.fetchall()
            best = min(best, time.perf_counter() - started)
        timings[name] = best

    slow = {name: round(seconds, 3) for name, seconds in timings.items() if seconds >= LIMIT_SECONDS}
    assert slow == {}, timings
