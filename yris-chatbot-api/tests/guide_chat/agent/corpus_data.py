"""합성 코퍼스 — 파이프라인(`yris-guide-generator/migrations/`)의 테이블 중 답변 엔진이 읽는 것만,
읽는 컬럼만.

앱 마이그레이션이 아니다 — 코퍼스는 파이프라인 소유이고 여기는 시험 전용 DB(`YRIS_TEST_CORPUS_DSN`)에 최소
스키마와 작은 행을 넣는 시험 지원 코드다. 원본 정의: 0003(episode_axis) · 0006(source_chunk) ·
0009(entity_name) · 0010(delta_*) · 0011(embedding) · 0012 · 0121(glossary_entry) ·
0013 · 0028 · 0174(name_exposure_policy) · 0017 · 0094(subtitle_fact) · 0026(anime_meta*) ·
0146(character_cast).
FK · 트리거 · 쓰기 쪽 컬럼은 옮기지 않았다.

작품 둘: `AOT`(3 — 소속 정규화 표가 있는 작품, PoC 검사 질문의 모양을 본뜬 줄거리)와
`OTHER`(7 — 표가 없는 작품).
벡터는 3072차원이고 축 하나만 1인 단위 벡터다 — `unit(i)`끼리의 코사인은 같은 축이면 1, 아니면 0이다.
"""

from __future__ import annotations

import json
import uuid
from typing import Any

import psycopg

AOT = 3
OTHER = 7
EMBED_MODEL = "test-embed-model"
DIM = 3072
HASH = "a" * 64  # `source_id` 끝의 내용 해시 자리

SCHEMA = """
DROP SCHEMA public CASCADE;
CREATE SCHEMA public;
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE episode_axis (
    anime_id BIGINT NOT NULL, episode_ordinal INTEGER NOT NULL, season INTEGER, in_season_no INTEGER,
    air_date DATE, classification TEXT NOT NULL DEFAULT 'canon',
    PRIMARY KEY (anime_id, episode_ordinal)
);
CREATE TABLE source_chunk (
    anime_id BIGINT NOT NULL, episode_ordinal INTEGER NOT NULL, sanitized_text TEXT NOT NULL,
    PRIMARY KEY (anime_id, episode_ordinal)
);
CREATE TABLE entity_name (
    entity_id TEXT NOT NULL, display_name TEXT NOT NULL, reveal_episode INTEGER NOT NULL,
    PRIMARY KEY (entity_id, display_name)
);
CREATE TABLE delta_version (
    delta_version_id BIGSERIAL PRIMARY KEY, anime_id BIGINT NOT NULL, episode_ordinal INTEGER NOT NULL,
    block TEXT NOT NULL, version INTEGER NOT NULL, max_episode_touched INTEGER NOT NULL,
    UNIQUE (anime_id, episode_ordinal, block, version)
);
CREATE TABLE delta_fact (
    delta_fact_id BIGSERIAL PRIMARY KEY, delta_version_id BIGINT NOT NULL, fold_key TEXT NOT NULL,
    kind TEXT NOT NULL, payload JSONB NOT NULL DEFAULT '{}', citations JSONB NOT NULL DEFAULT '[]'
);
CREATE TABLE delta_active_pointer (
    anime_id BIGINT NOT NULL, episode_ordinal INTEGER NOT NULL, block TEXT NOT NULL,
    active_version INTEGER NOT NULL, PRIMARY KEY (anime_id, episode_ordinal, block)
);
CREATE TABLE embedding (
    chunk_key TEXT PRIMARY KEY, anime_id BIGINT NOT NULL, source_kind TEXT NOT NULL, source_id TEXT NOT NULL,
    max_episode_touched INTEGER NOT NULL, chunk_text TEXT NOT NULL, model TEXT NOT NULL,
    embedding vector(3072)
);
CREATE TABLE glossary_entry (
    anime_id BIGINT NOT NULL, entity_id TEXT NOT NULL, surface_en TEXT NOT NULL, display_ko TEXT,
    is_person BOOLEAN NOT NULL, exposure_count INTEGER NOT NULL DEFAULT 0, withdrawn_at TIMESTAMPTZ,
    PRIMARY KEY (anime_id, entity_id)
);
CREATE TABLE name_exposure_policy (
    anime_id BIGINT NOT NULL, name_key TEXT NOT NULL, reveal_start INTEGER,
    surfaces TEXT[] NOT NULL DEFAULT '{}', masks_surfaces BOOLEAN NOT NULL DEFAULT true,
    PRIMARY KEY (anime_id, name_key)
);
CREATE TABLE subtitle_fact (
    fact_id UUID PRIMARY KEY, anime_id BIGINT NOT NULL, episode_ordinal INTEGER NOT NULL,
    fact_type TEXT NOT NULL, content TEXT NOT NULL, version_hash TEXT NOT NULL,
    line_anchors INTEGER[] NOT NULL DEFAULT '{}', is_active BOOLEAN NOT NULL DEFAULT true,
    name_surface TEXT NOT NULL DEFAULT '', name_lang TEXT NOT NULL DEFAULT ''
);
CREATE TABLE anime_meta (
    anime_id BIGINT PRIMARY KEY, title_native TEXT, title_romaji TEXT, title_english TEXT, title_ko TEXT
);
CREATE TABLE anime_meta_episode (
    anime_id BIGINT NOT NULL, episode_ordinal INTEGER NOT NULL, episode_title_en TEXT,
    episode_title_ko TEXT, PRIMARY KEY (anime_id, episode_ordinal)
);
CREATE TABLE character_cast (
    anime_id BIGINT NOT NULL, entity_ref TEXT NOT NULL, name_full TEXT NOT NULL, name_native TEXT,
    alt_names JSONB NOT NULL DEFAULT '[]', PRIMARY KEY (anime_id, entity_ref)
);
"""

SEASON_1 = 25  # AOT: 시즌 1 = 통산 1~25, 시즌 2 = 26~40
EPISODES = 40


def unit(axis: int) -> str:
    """축 하나만 1인 벡터 리터럴."""
    values = ["0"] * DIM
    values[axis] = "1"
    return "[" + ",".join(values) + "]"


def fact_id(name: str) -> uuid.UUID:
    return uuid.uuid5(uuid.NAMESPACE_URL, name)


def eid(slug: str, anime_id: int = AOT, kind: str = "character") -> str:
    return f"{anime_id}:{kind}:{slug}"


# 6화의 원문 줄 — 1번 줄은 80자를 넘는다(축자 검사), 2번 줄은 짧다.
LONG_LINE = (
    "SOURCE-L1 [비공개] synthetic stand-in for a raw plot line of episode 6, deliberately longer than"
    " eighty characters for the verbatim check."
)
EP6_LINES = [LONG_LINE, "Two test Titans are found dead.", "The culprit is unknown."]
EP1_LINES = [f"Line {i}: the Colossal Titan appears above the Wall." for i in range(1, 31)]

# (회차, 블록, 버전, 활성인가, [(fold_key, kind, payload, 인용 줄)])
_DELTAS: list[tuple[int, str, int, bool, list[tuple[str, str, dict[str, Any], list[int]]]]] = []


def _character(
    slug: str,
    alias: str | None = None,
    tags: list[str] | None = None,
    desc: str | None = None,
    relations: list[tuple[str, str, list[str], str]] | None = None,
) -> dict[str, Any]:
    out: dict[str, Any] = {"entityId": eid(slug)}
    if alias:
        out["alias"] = alias
    if tags:
        out["groupTag"] = tags
    if desc:
        out["description"] = desc
    if relations:
        out["relations"] = [
            {"characterEntityId": eid(dst), "lineTag": line, "typeTag": types, "description": text}
            for dst, line, types, text in relations
        ]
    return out


def _graph(ep: int, *characters: dict[str, Any], kind: str = "new") -> None:
    facts = [(f"{AOT}:character-graph:{c['entityId']}", kind, {"characters": [c]}, []) for c in characters]
    _DELTAS.append((ep, "character-graph", 1, True, facts))


_CADET = ["104th Cadet Corps"]
_graph(
    1,
    _character(
        "eren-jaeger",
        "Eren Jaeger",
        _CADET,
        "A cadet from Shiganshina.",
        [("mikasa-ackerman", "solid", ["family"], "Grew up together.")],
    ),
    _character("mikasa-ackerman", "Mikasa Ackerman", _CADET, "Top of her class."),
    _character("armin-arlelt", "Armin Arlelt", _CADET, "A strategist."),
    _character("colossal-titan", "Colossal Titan", None, "Breached the Wall."),
)
_graph(3, _character("christa-lenz", "Christa Lenz", _CADET, "A kind cadet."))
_graph(
    5,
    _character("eren-jaeger", relations=[("mikasa-ackerman", "solid", ["protects"], "Mikasa guards Eren.")]),
)
_graph(
    9,
    _character(
        "eren-jaeger",
        tags=["Scout Regiment"],
        relations=[("mikasa-ackerman", "solid", ["comrade"], "They join the same regiment.")],
    ),
    _character("erwin-smith", "Erwin Smith", ["Scout Regiment"], "Commander of the Scout Regiment."),
)
_graph(15, _character("petra-ral", "Petra Ral", ["Special Operations Squad"], "A member of Levi's squad."))
_graph(17, _character("female-titan", "Female Titan", None, "An intelligent Titan that hunts the Scouts."))
_graph(
    21,
    _character(
        "petra-ral", tags=["Fallen soldiers"], desc="Petra is killed by the Female Titan in the forest."
    ),
)
_DELTAS.append(
    (
        20,
        "battle-record",
        1,
        True,
        [
            (
                f"{AOT}:battle-record:forest",
                "new",
                {
                    "battle": [
                        {
                            "title": "Forest of Giant Trees",
                            "sides": [
                                {
                                    "name": "Scout Regiment",
                                    "forces": [{"members": ["Armin Arlelt", "Eren Jaeger", "Titan"]}],
                                },
                                {"name": "Titans", "forces": [{"members": ["Female Titan"]}]},
                            ],
                        }
                    ]
                },
                [],
            )
        ],
    )
)
_DELTAS.append(
    (
        17,
        "ability-table",
        1,
        True,
        [
            (
                f"{AOT}:ability-table:scream",
                "new",
                {
                    "rows": [
                        {
                            "userEntityId": eid("female-titan"),
                            "ability": "Scream",
                            "description": "Summons nearby Titans.",
                        }
                    ]
                },
                [],
            )
        ],
    )
)
# 단서판 줄기 `test-titans`: 6화 「범인 미상」(버전 둘 — 2가 활성) → 23화 「밝혀짐」
_CLUE = f"{AOT}:clue-board:test-titans"
_DELTAS += [
    (
        6,
        "clue-board",
        1,
        False,
        [(_CLUE, "new", {"clue": [{"title": "Test Titans", "description": "STALE-V1 text"}]}, [1])],
    ),
    (
        6,
        "clue-board",
        2,
        True,
        [
            (
                _CLUE,
                "new",
                {"clue": [{"title": "Test Titans", "description": "Killed, culprit unknown"}]},
                [2, 3],
            )
        ],
    ),
    (
        23,
        "clue-board",
        1,
        True,
        [(_CLUE, "strengthen", {"clue": [{"title": "Test Titans", "description": "Annie did it"}]}, [])],
    ),
    (2, "episode-summary", 1, True, [(f"{AOT}:episode-summary:2", "new", {"synopsisText": "SUMMARY"}, [])]),
]

# (chunk_key, 종류, source_id, 회차, 글, 벡터 축) — 축 0 = 「실험용 거인」 질의, 축 1 = 「조사단장」 질의
_EMBEDDINGS = [
    (
        "d-clue-6",
        "delta",
        f"{AOT}:6:clue-board:{_CLUE}:{HASH}",
        6,
        "Two test Titans were killed; culprit unknown.",
        0,
    ),
    ("d-clue-23", "delta", f"{AOT}:23:clue-board:{_CLUE}:{HASH}", 23, "Annie killed the test Titans.", 0),
    (
        "d-erwin-9",
        "delta",
        f"{AOT}:9:character-graph:x:{HASH}",
        9,
        "Erwin Smith commands the Scout Regiment.",
        1,
    ),
    ("d-eren-1", "delta", f"{AOT}:1:character-graph:y:{HASH}", 1, "Eren Jaeger is a cadet.", 1),
    ("d-armin-3", "delta", f"{AOT}:3:timeline:z:{HASH}", 3, "Armin proposes a plan.", 0),
    ("s-summary-2", "delta", f"{AOT}:2:episode-summary:2:{HASH}", 2, "SUMMARY of episode 2.", 0),
    ("m-recap-2", "compacted-memory", f"{AOT}:recap:2", 2, "RECAP through episode 2.", 0),
]

# (이름, 회차, 종류, 글, 활성, name_surface, name_lang)
SUBTITLE_FACTS = [
    ("sub-4", 4, "event", "훈련병들이 해산식을 치른다.", True, "", ""),
    ("sub-4-death", 4, "death", "한 병사가 거인에게 죽는다.", True, "", ""),
    ("sub-8", 8, "event", "조사병단이 카라네스 구에서 출발한다.", True, "", ""),
    ("sub-12-ja", 12, "event", "エレン은 지하실로 향한다.", True, "", ""),
    ("sub-12-ko", 12, "event", "미카사가 엘런을 뒤쫓는다.", True, "", ""),
    ("sub-old", 4, "event", "비활성 사실.", False, "", ""),
    ("sub-name", 1, "name_reveal", "에렌이라는 이름이 불린다.", True, "エレン", "ja"),
]

# (entity_id, 영어 표면, 한국어 표기, 인물인가, 공개 회차 — None이면 정책 행 없음)
_GLOSSARY = [
    (eid("eren-jaeger"), "Eren Jaeger", "엘런 예거", True, 1),
    (eid("erwin-smith"), "Erwin Smith", "에르빈 스미스", True, 9),
    (eid("female-titan"), "Female Titan", "여성형 거인", True, 17),
    (eid("christa-lenz"), "Historia Reiss", "히스토리아 레이스", True, 29),
    (eid("sawney", kind="term"), "Sawney", "소니", False, 13),
    (eid("attack-titan", kind="term"), "Attack Titan", "진격의 거인", False, 40),
    (eid("unknown-soldier"), "Unknown Soldier", None, True, 30),
    (eid("walls", kind="term"), "Wall Rose", "월 로제", False, None),
    # 노출 정책 행이 없는 인물 — 정책표의 같은 이름(출연진 원어 이름 · 직함을 뗀 한국어)에서 회차를 찾는다
    (eid("rod-reiss"), "Rod Reiss", "로드 레이스", True, None),
    (eid("hange-zoe"), "Section Commander Hange", "한지 조에 분대장", True, None),
    (eid("mystery-man"), "Mystery Man", "미스터리 맨", True, None),
]
_POLICY_ONLY = [  # 용어집 행과 키가 다른 정책 행 — 자막(일본어 표면) · 로스터(한국어 표면)
    ("ロッド・レイス", ["ロッド・レイス"], 39),
    ("한지 조에", ["Hanji Zoe", "한지 조에"], 4),
]
_ENTITY_NAMES = [
    (eid("eren-jaeger"), "Eren Jaeger", 1),
    (eid("mikasa-ackerman"), "Mikasa Ackerman", 1),
    (eid("armin-arlelt"), "Armin Arlelt", 1),
    (eid("christa-lenz"), "Christa Lenz", 3),
    (eid("christa-lenz"), "Historia Reiss", 29),
    (eid("female-titan"), "Female Titan", 17),
]


def seed(dsn: str) -> None:
    """스키마를 바닥부터 다시 만들고 두 작품의 행을 넣는다."""
    with psycopg.connect(dsn, autocommit=True) as conn:
        conn.execute(SCHEMA)
        conn.execute(
            "INSERT INTO anime_meta VALUES"
            " (%s, '進撃の巨人', 'Shingeki no Kyojin', 'Attack on Titan', '진격의 거인'),"
            " (%s, NULL, 'Other Work', NULL, NULL)",
            (AOT, OTHER),
        )
        for n in range(1, EPISODES + 1):
            season, no = (1, n) if n <= SEASON_1 else (2, n - SEASON_1)
            conn.execute("INSERT INTO episode_axis VALUES (%s, %s, %s, %s)", (AOT, n, season, no))
            conn.execute(
                "INSERT INTO anime_meta_episode VALUES (%s, %s, %s, %s)", (AOT, n, f"Title {n}", f"제목 {n}")
            )
        conn.execute("INSERT INTO source_chunk VALUES (%s, 1, %s)", (AOT, "\n".join(EP1_LINES)))
        conn.execute("INSERT INTO source_chunk VALUES (%s, 6, %s)", (AOT, "\n".join(EP6_LINES)))
        conn.execute(
            "INSERT INTO source_chunk VALUES (%s, 23, %s)", (AOT, "Annie is exposed as the culprit.")
        )
        for delta in _DELTAS:
            _delta(conn, AOT, delta)
        for key, kind, source_id, ep, text, axis in _EMBEDDINGS:
            conn.execute(
                "INSERT INTO embedding VALUES (%s, %s, %s, %s, %s, %s, %s, %s::vector)",
                (key, AOT, kind, source_id, ep, text, EMBED_MODEL, unit(axis)),
            )
        for name, ep, fact_type, content, active, surface, lang in SUBTITLE_FACTS:
            conn.execute(
                "INSERT INTO subtitle_fact VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s)",
                (fact_id(name), AOT, ep, fact_type, content, f"hash-{name}", [1], active, surface, lang),
            )
        for entity_id, en, ko, person, reveal in _GLOSSARY:
            conn.execute(
                "INSERT INTO glossary_entry (anime_id, entity_id, surface_en, display_ko, is_person)"
                " VALUES (%s, %s, %s, %s, %s)",
                (AOT, entity_id, en, ko, person),
            )
            if reveal is not None:
                conn.execute(
                    "INSERT INTO name_exposure_policy (anime_id, name_key, reveal_start, surfaces)"
                    " VALUES (%s, %s, %s, %s)",
                    (AOT, entity_id, reveal, [en]),
                )
        conn.execute(
            "INSERT INTO glossary_entry VALUES (%s, %s, 'Withdrawn Term', '철회된 용어', false, 0, now())",
            (AOT, eid("withdrawn", kind="term")),
        )
        for name_key, surfaces, reveal in _POLICY_ONLY:
            conn.execute(
                "INSERT INTO name_exposure_policy (anime_id, name_key, reveal_start, surfaces)"
                " VALUES (%s, %s, %s, %s)",
                (AOT, name_key, reveal, surfaces),
            )
        for entity_id, name, reveal in _ENTITY_NAMES:
            conn.execute("INSERT INTO entity_name VALUES (%s, %s, %s)", (entity_id, name, reveal))
        conn.execute(
            "INSERT INTO character_cast VALUES (%s, 'eren', 'Eren Jaeger', 'エレン・イェーガー', '[]'),"
            " (%s, 'rod', 'Rod Reiss', 'ロッド・レイス', '[]')",
            (AOT, AOT),
        )
        _seed_other(conn)


def _delta(conn: Any, anime_id: int, delta: tuple) -> None:
    ep, block, version, active, facts = delta
    version_id = conn.execute(
        "INSERT INTO delta_version (anime_id, episode_ordinal, block, version, max_episode_touched)"
        " VALUES (%s, %s, %s, %s, %s) RETURNING delta_version_id",
        (anime_id, ep, block, version, ep),
    ).fetchone()[0]
    for fold_key, kind, payload, lines in facts:
        conn.execute(
            "INSERT INTO delta_fact (delta_version_id, fold_key, kind, payload, citations)"
            " VALUES (%s, %s, %s, %s, %s)",
            (version_id, fold_key, kind, json.dumps(payload), json.dumps([{"line": n} for n in lines])),
        )
    if active:
        conn.execute(
            "INSERT INTO delta_active_pointer VALUES (%s, %s, %s, %s)", (anime_id, ep, block, version)
        )


def _seed_other(conn: Any) -> None:
    """다른 작품(7) — 같은 회차 번호에 전혀 다른 내용. 소속 정규화 표가 없다."""
    for n in (1, 2):
        conn.execute("INSERT INTO episode_axis VALUES (%s, %s, 1, %s)", (OTHER, n, n))
    conn.execute("INSERT INTO source_chunk VALUES (%s, 1, 'OTHER-WORK source line.')", (OTHER,))
    hero = {
        "entityId": eid("hero", OTHER),
        "alias": "Hero",
        "groupTag": ["Scouts"],
        "description": "OTHER-WORK.",
    }
    fact = (f"{OTHER}:character-graph:hero", "new", {"characters": [hero]}, [])
    _delta(conn, OTHER, (1, "character-graph", 1, True, [fact]))
    conn.execute(
        "INSERT INTO embedding VALUES"
        " ('o-hero-1', %s, 'delta', %s, 1, 'OTHER-WORK hero fact.', %s, %s::vector)",
        (OTHER, f"{OTHER}:1:character-graph:h:{HASH}", EMBED_MODEL, unit(0)),
    )
    conn.execute(
        "INSERT INTO glossary_entry (anime_id, entity_id, surface_en, display_ko, is_person)"
        " VALUES (%s, %s, 'Hero', '용사', true)",
        (OTHER, eid("hero", OTHER)),
    )
    conn.execute(
        "INSERT INTO name_exposure_policy (anime_id, name_key, reveal_start, surfaces)"
        " VALUES (%s, %s, 1, %s)",
        (OTHER, eid("hero", OTHER), ["Hero"]),
    )


# 자막 색인(`yris_chatbot.subtitle_embedding`)에 넣을 행 — (이름, 작품, 회차, 종류, 글, 벡터 축).
# 축 2 = 한국어 질의.
SUBTITLE_INDEX = [
    ("sub-4", AOT, 4, "event", "[ep4] 훈련병들이 해산식을 치른다.", 2),
    ("sub-4-death", AOT, 4, "death", "[ep4] 한 병사가 거인에게 죽는다.", 2),
    ("sub-8", AOT, 8, "event", "[ep8] 조사병단이 카라네스 구에서 출발한다.", 2),
    ("sub-12-ja", AOT, 12, "event", "[ep12] 엘런은 지하실로 향한다.", 2),
    ("other-sub-1", OTHER, 1, "event", "[ep1] OTHER-WORK 용사가 출발한다.", 2),
]


def seed_index(conn: Any) -> None:
    """자막 색인을 비우고 `SUBTITLE_INDEX`를 넣는다(동기 연결 — `yris_chatbot` 시험 DB)."""
    conn.execute("TRUNCATE subtitle_embedding")
    for name, anime_id, ep, fact_type, text, axis in SUBTITLE_INDEX:
        conn.execute(
            "INSERT INTO subtitle_embedding"
            " (fact_id, anime_id, episode, fact_type, text, version_hash, model, embedding)"
            " VALUES (%s, %s, %s, %s, %s, %s, %s, %s::vector)",
            (fact_id(name), anime_id, ep, fact_type, text, f"hash-{name}", EMBED_MODEL, unit(axis)),
        )
