"""자막 줄거리 저장소 — PostgreSQL 어댑터(0191 두 표). 인메모리 어댑터와 같은 의미론.

판 넣기는 판 행과 문장 행을 한 트랜잭션으로 쓴다 — 판만 있고 문장이 없는 상태가 남으면 읽는 쪽이 빈
줄거리를 정상 판으로 본다. accepted 넣기는 직전 활성 내리기와 새 판 활성을 같은 트랜잭션에서 한다(활성
부분 유일 색인이 둘이 동시에 서는 것을 막는다). 판 번호는 그 회차의 최대 판 + 1이고, 동시에 같은 회차를
넣는 경쟁은 기본 키 위반으로 드러난다(러너는 회차 단위를 한 워커만 돈다).
"""

from __future__ import annotations

from typing import TYPE_CHECKING, Any

from pipeline.store_pg_base import json_value
from pipeline.subtitle.synopsis.store import (
    STATUS_ACCEPTED,
    STATUS_ISOLATED,
    NameTableEntry,
    SynopsisRecord,
    SynopsisSentence,
)

if TYPE_CHECKING:
    from pipeline.store_pg_base import PgDatabase

_COLUMNS = (
    "anime_id, episode_ordinal, version, status, is_active, isolation_reason, input_hash, attempt_count, "
    "track, subtitle_digest, line_count, cut_line, ending_source, preview_start, "
    "recap_lines, opaque_speakers, name_table, overview_digest, basis_decided_at, model, prompt_version, "
    "rewrite_prompt_version, verifier_model, verifier_prompt_version, rule_version, rewrite_rounds, stats, "
    "generated_trace_id, created_at"
)
_SENTENCE_COLUMNS = (
    "episode_ordinal, version, seq, text, line_anchors, state, rewritten, defects, verdict, verifier_reason"
)


class PostgresSynopsisStore:
    def __init__(self, db: PgDatabase) -> None:
        self._db = db

    # ── 읽기 ──
    def active(self, anime_id: int, episode_ordinal: int) -> SynopsisRecord | None:
        rows = self._db.fetchall(
            f"SELECT {_COLUMNS} FROM subtitle_synopsis"
            " WHERE anime_id = %s AND episode_ordinal = %s AND is_active",
            (anime_id, episode_ordinal),
        )
        return self._with_sentences(anime_id, rows)[0] if rows else None

    def actives(self, anime_id: int) -> dict[int, SynopsisRecord]:
        rows = self._db.fetchall(
            f"SELECT {_COLUMNS} FROM subtitle_synopsis WHERE anime_id = %s AND is_active"
            " ORDER BY episode_ordinal",
            (anime_id,),
        )
        return {record.episode_ordinal: record for record in self._with_sentences(anime_id, rows)}

    def latest(self, anime_id: int, episode_ordinal: int) -> SynopsisRecord | None:
        rows = self._db.fetchall(
            f"SELECT {_COLUMNS} FROM subtitle_synopsis WHERE anime_id = %s AND episode_ordinal = %s"
            " ORDER BY version DESC LIMIT 1",
            (anime_id, episode_ordinal),
        )
        return self._with_sentences(anime_id, rows)[0] if rows else None

    # ── 쓰기 ──
    def put_accepted(self, record: SynopsisRecord) -> SynopsisRecord:
        if record.status != STATUS_ACCEPTED:
            raise ValueError(f"put_accepted에 {record.status} 판")
        return self._insert(record, active=True)

    def put_isolated(self, record: SynopsisRecord) -> SynopsisRecord:
        if record.status != STATUS_ISOLATED:
            raise ValueError(f"put_isolated에 {record.status} 판")
        return self._insert(record, active=False)

    def bump_attempt(self, anime_id: int, episode_ordinal: int, version: int) -> int:
        row = self._db.fetchone(
            "UPDATE subtitle_synopsis SET attempt_count = attempt_count + 1"
            " WHERE anime_id = %s AND episode_ordinal = %s AND version = %s RETURNING attempt_count",
            (anime_id, episode_ordinal, version),
        )
        if row is None:
            raise LookupError(f"판 없음: {anime_id}/{episode_ordinal}/v{version}")
        return int(row["attempt_count"])

    def deactivate(self, anime_id: int, episode_ordinal: int, version: int) -> bool:
        row = self._db.fetchone(
            "UPDATE subtitle_synopsis SET is_active = false"
            " WHERE anime_id = %s AND episode_ordinal = %s AND version = %s AND is_active RETURNING version",
            (anime_id, episode_ordinal, version),
        )
        return row is not None

    def _insert(self, record: SynopsisRecord, *, active: bool) -> SynopsisRecord:
        key = (record.anime_id, record.episode_ordinal)
        with self._db.transaction():
            if active:
                self._db.execute(
                    "UPDATE subtitle_synopsis SET is_active = false"
                    " WHERE anime_id = %s AND episode_ordinal = %s AND is_active",
                    key,
                )
            row = self._db.fetchone(
                """
                INSERT INTO subtitle_synopsis (
                    anime_id, episode_ordinal, version, status, is_active, isolation_reason, input_hash,
                    track, subtitle_digest, line_count, cut_line, ending_source, preview_start,
                    recap_lines, opaque_speakers, name_table, overview_digest,
                    basis_decided_at, model, prompt_version, rewrite_prompt_version, verifier_model,
                    verifier_prompt_version, rule_version, rewrite_rounds, stats, generated_trace_id
                )
                SELECT %s, %s, COALESCE(MAX(version), 0) + 1, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s,
                       %s::integer[], %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s
                  FROM subtitle_synopsis WHERE anime_id = %s AND episode_ordinal = %s
                RETURNING version, created_at
                """,
                (
                    record.anime_id,
                    record.episode_ordinal,
                    record.status,
                    active,
                    record.isolation_reason,
                    record.input_hash,
                    record.track,
                    record.subtitle_digest,
                    record.line_count,
                    record.cut_line,
                    record.ending_source,
                    record.preview_start,
                    list(record.recap_lines),
                    record.opaque_speakers,
                    json_value([entry.as_json() for entry in record.name_table]),
                    record.overview_digest,
                    record.basis_decided_at,
                    record.model,
                    record.prompt_version,
                    record.rewrite_prompt_version,
                    record.verifier_model,
                    record.verifier_prompt_version,
                    record.rule_version,
                    record.rewrite_rounds,
                    json_value(dict(record.stats)),
                    record.generated_trace_id,
                    *key,
                ),
            )
            if row is None:  # INSERT … SELECT 집계는 언제나 한 행이다 — 없으면 쓰기가 일어나지 않은 것
                raise RuntimeError(f"줄거리 판 적재가 행을 돌려주지 않았다: {key}")
            version = int(row["version"])
            self._db.executemany(
                """
                INSERT INTO subtitle_synopsis_sentence (
                    anime_id, episode_ordinal, version, seq, text, line_anchors, state, rewritten,
                    defects, verdict, verifier_reason
                ) VALUES (%s, %s, %s, %s, %s, %s::integer[], %s, %s, %s::text[], %s, %s)
                """,
                [
                    (
                        record.anime_id,
                        record.episode_ordinal,
                        version,
                        s.seq,
                        s.text,
                        list(s.line_anchors),
                        s.state,
                        s.rewritten,
                        list(s.defects),
                        s.verdict,
                        s.verifier_reason,
                    )
                    for s in record.sentences
                ],
            )
        stored = self.latest(record.anime_id, record.episode_ordinal)
        if stored is None or stored.version != version:
            raise RuntimeError(f"방금 넣은 줄거리 판을 다시 읽지 못했다: {key} v{version}")
        return stored

    # ── 행 매핑 ──
    def _with_sentences(self, anime_id: int, rows: list[dict[str, Any]]) -> list[SynopsisRecord]:
        if not rows:
            return []
        keys = [(int(r["episode_ordinal"]), int(r["version"])) for r in rows]
        sentence_rows = self._db.fetchall(
            f"SELECT {_SENTENCE_COLUMNS} FROM subtitle_synopsis_sentence"
            " WHERE anime_id = %s AND (episode_ordinal, version) IN"
            " (SELECT * FROM unnest(%s::integer[], %s::integer[])) ORDER BY episode_ordinal, version, seq",
            (anime_id, [k[0] for k in keys], [k[1] for k in keys]),
        )
        by_key: dict[tuple[int, int], list[SynopsisSentence]] = {}
        for s in sentence_rows:
            by_key.setdefault((int(s["episode_ordinal"]), int(s["version"])), []).append(
                SynopsisSentence(
                    seq=int(s["seq"]),
                    text=s["text"],
                    line_anchors=tuple(int(n) for n in s["line_anchors"]),
                    state=s["state"],
                    rewritten=bool(s["rewritten"]),
                    defects=tuple(s["defects"] or ()),
                    verdict=s["verdict"],
                    verifier_reason=s["verifier_reason"],
                )
            )
        return [_record(r, tuple(by_key.get(key, ()))) for r, key in zip(rows, keys, strict=True)]


def _record(r: dict[str, Any], sentences: tuple[SynopsisSentence, ...]) -> SynopsisRecord:
    return SynopsisRecord(
        anime_id=int(r["anime_id"]),
        episode_ordinal=int(r["episode_ordinal"]),
        status=r["status"],
        input_hash=r["input_hash"],
        model=r["model"],
        prompt_version=r["prompt_version"],
        rewrite_prompt_version=r["rewrite_prompt_version"],
        verifier_model=r["verifier_model"],
        verifier_prompt_version=r["verifier_prompt_version"],
        rule_version=r["rule_version"],
        isolation_reason=r["isolation_reason"],
        track=r["track"],
        subtitle_digest=r["subtitle_digest"],
        line_count=int(r["line_count"]),
        cut_line=r["cut_line"],
        ending_source=r["ending_source"],
        preview_start=r["preview_start"],
        recap_lines=tuple(int(n) for n in r["recap_lines"] or ()),
        opaque_speakers=int(r["opaque_speakers"]),
        name_table=tuple(NameTableEntry.from_json(e) for e in r["name_table"] or ()),
        overview_digest=r["overview_digest"],
        basis_decided_at=r["basis_decided_at"],
        rewrite_rounds=int(r["rewrite_rounds"]),
        stats=dict(r["stats"] or {}),
        generated_trace_id=r["generated_trace_id"],
        sentences=sentences,
        version=int(r["version"]),
        attempt_count=int(r["attempt_count"]),
        is_active=bool(r["is_active"]),
        created_at=r["created_at"],
    )
