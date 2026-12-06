"""자막 소유 4테이블의 PostgreSQL 어댑터 — DDL 정본 = migrations/0017~0021.

포트(`store.SubtitleStore`)의 의미론을 그대로 옮긴다. 옮기면서 결정한 세 지점:

  ① **`fact_id`는 결정적 파생**(uuid5)이다. DDL은 `fact_id UUID PRIMARY KEY`인데 도메인 타입
     (`SubtitleFact`)에는 id가 없다 — 랜덤 UUID를 쓰면 같은 버전을 두 번 적재할 때 행이 두 배가 된다
     (재개·멱등 재실행이 정확히 그 경로다). (작품, 회차, 트랙, 버전 해시, 배치 인덱스)에서 민팅한다.
  ② **버전 전환은 한 트랜잭션**(옛 행 비활성 → 새 행 삽입). 두 문장을 나누면 그 사이의 읽기가
     활성 사실 0건을 본다 — score의 union 근거가 잠깐 비는 것이라 검역 판정이 흔들린다.
  ③ **`facts_version_exists`는 행 존재로 판정**한다. `subtitle_fact`에 버전 헤더 행이 없어서
     **사실 0건 버전은 흔적을 남기지 못한다**(인메모리는 남긴다) — 그 경우 이 메서드가 False다.
     현행 배선에 이 메서드의 소비처가 없어(멱등 스킵은 `subtitle_derive_status`가 담당) 헤더
     테이블을 신설하지 않았다. **DDL 공백으로 보고**한다.
"""

from __future__ import annotations

import uuid
from typing import TYPE_CHECKING, Any
from uuid import UUID

from pipeline.store_pg_base import PgDatabase, as_float, json_value
from pipeline.subtitle.records import (
    AbsenceIssue,
    EnrichmentCandidate,
    EpisodeDeriveRecord,
    EpisodePresence,
    ForwardBleedEvidence,
    HarnessFinding,
    MappingIssue,
    NameFragmentConfirmation,
    ReliabilityScore,
    SourceEntry,
    SubtitleFact,
)

if TYPE_CHECKING:
    from collections.abc import Sequence

# 사실 행 id 민팅 네임스페이스 — 같은 버전 재적재가 같은 행에 수렴하게(멱등 재실행).
_FACT_NS = uuid.UUID("3f2b7c14-9d0a-4e6b-8f31-1c7a5d2e9b40")


def fact_id_for(anime_id: int, ordinal: int, track: str, version_hash: str, index: int) -> UUID:
    return uuid.uuid5(_FACT_NS, f"{anime_id}:{ordinal}:{track}:{version_hash}:{index}")


class PostgresSubtitleStore:
    """`SubtitleStore` 포트의 PostgreSQL 구현."""

    def __init__(self, db: PgDatabase) -> None:
        self._db = db

    # ── subtitle_fact ───────────────────────────────────────────────
    def put_presence(
        self, anime_id: int, episode_ordinal: int, track: str, rows: list[EpisodePresence]
    ) -> None:
        with self._db.transaction():
            self._db.execute(
                "DELETE FROM episode_presence"
                " WHERE anime_id = %s AND episode_ordinal = %s AND track = %s",
                (anime_id, episode_ordinal, track),
            )
            self._db.executemany(
                """
                INSERT INTO episode_presence (
                    anime_id, episode_ordinal, track, surface, evidence, entity_ref, line
                ) VALUES (%s,%s,%s,%s,%s,%s,%s)
                ON CONFLICT (anime_id, episode_ordinal, track, evidence, surface) DO UPDATE SET
                    entity_ref = EXCLUDED.entity_ref,
                    line = EXCLUDED.line
                """,
                [
                    (anime_id, episode_ordinal, track, r.surface, r.evidence, r.entity_ref, r.line)
                    for r in rows
                ],
            )

    def presence_for(self, anime_id: int) -> list[EpisodePresence]:
        rows = self._db.fetchall(
            """
            SELECT anime_id, episode_ordinal, track, surface, evidence, entity_ref, line
              FROM episode_presence WHERE anime_id = %s
             ORDER BY episode_ordinal, track, evidence, line, surface
            """,
            (anime_id,),
        )
        return [
            EpisodePresence(
                anime_id=int(row["anime_id"]),
                episode_ordinal=int(row["episode_ordinal"]),
                track=str(row["track"]),
                surface=str(row["surface"]),
                evidence=str(row["evidence"]),
                entity_ref=str(row["entity_ref"] or ""),
                line=int(row["line"] or 0),
            )
            for row in rows
        ]

    # ── subtitle_name_fragment ─────────────────────────────────────
    def put_name_fragments(
        self, anime_id: int, episode_ordinal: int, rows: list[NameFragmentConfirmation]
    ) -> None:
        with self._db.transaction():
            self._db.execute(
                "DELETE FROM subtitle_name_fragment WHERE anime_id = %s AND episode_ordinal = %s",
                (anime_id, episode_ordinal),
            )
            self._db.executemany(
                """
                INSERT INTO subtitle_name_fragment (anime_id, episode_ordinal, surface, entity_ref)
                VALUES (%s,%s,%s,%s)
                ON CONFLICT (anime_id, episode_ordinal, surface, entity_ref) DO NOTHING
                """,
                [(anime_id, episode_ordinal, r.surface, r.entity_ref) for r in rows],
            )

    def name_fragments(self, anime_id: int) -> list[NameFragmentConfirmation]:
        rows = self._db.fetchall(
            """
            SELECT anime_id, episode_ordinal, surface, entity_ref
              FROM subtitle_name_fragment WHERE anime_id = %s
             ORDER BY episode_ordinal, surface, entity_ref
            """,
            (anime_id,),
        )
        return [
            NameFragmentConfirmation(
                anime_id=int(row["anime_id"]),
                episode_ordinal=int(row["episode_ordinal"]),
                surface=str(row["surface"]),
                entity_ref=str(row["entity_ref"]),
            )
            for row in rows
        ]

    def put_facts(
        self,
        anime_id: int,
        episode_ordinal: int,
        track: str,
        facts: list[SubtitleFact],
        version_hash: str,
    ) -> None:
        with self._db.transaction():
            # 재파생 = 새 버전 append + 활성 포인터 전환(델타는 추가 전용·과거 불변). 옛 버전 행은 감사용으로
            # 잔존한다.
            self._db.execute(
                """
                UPDATE subtitle_fact SET is_active = false
                 WHERE anime_id = %s AND episode_ordinal = %s AND track = %s
                   AND version_hash <> %s
                """,
                (anime_id, episode_ordinal, track, version_hash),
            )
            self._db.executemany(
                """
                INSERT INTO subtitle_fact (
                    fact_id, anime_id, episode_ordinal, track, fact_type, content,
                    max_episode_touched, version_hash, line_anchors, grounded, is_active,
                    name_surface, name_lang, is_preview, evidence
                ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
                ON CONFLICT (fact_id) DO UPDATE SET
                    fact_type = EXCLUDED.fact_type,
                    content = EXCLUDED.content,
                    max_episode_touched = EXCLUDED.max_episode_touched,
                    line_anchors = EXCLUDED.line_anchors,
                    grounded = EXCLUDED.grounded,
                    is_active = EXCLUDED.is_active,
                    name_surface = EXCLUDED.name_surface,
                    name_lang = EXCLUDED.name_lang,
                    is_preview = EXCLUDED.is_preview,
                    evidence = EXCLUDED.evidence
                """,
                [
                    (
                        str(fact_id_for(anime_id, episode_ordinal, track, version_hash, index)),
                        anime_id,
                        episode_ordinal,
                        track,
                        fact.fact_type,
                        fact.content,
                        fact.max_episode_touched,
                        version_hash,
                        list(fact.line_anchors),
                        fact.grounded,
                        fact.is_active,
                        fact.name_surface,
                        fact.name_lang,
                        fact.is_preview,
                        fact.evidence,
                    )
                    for index, fact in enumerate(facts)
                ],
            )

    def active_facts(self, anime_id: int, episode_ordinal: int) -> list[SubtitleFact]:
        return self._facts(
            "anime_id = %s AND episode_ordinal = %s AND is_active AND grounded",
            (anime_id, episode_ordinal),
        )

    def deactivate_facts(self, anime_id: int, episode_ordinal: int) -> None:
        self._db.execute(
            """
            UPDATE subtitle_fact SET is_active = false
             WHERE anime_id = %s AND episode_ordinal = %s
            """,
            (anime_id, episode_ordinal),
        )

    def facts_after(self, anime_id: int, after_ordinal: int) -> list[SubtitleFact]:
        return self._facts(
            "anime_id = %s AND episode_ordinal > %s AND is_active AND grounded",
            (anime_id, after_ordinal),
        )

    def facts_version_exists(
        self, anime_id: int, episode_ordinal: int, track: str, version_hash: str
    ) -> bool:
        row = self._db.fetchone(
            """
            SELECT 1 AS ok FROM subtitle_fact
             WHERE anime_id = %s AND episode_ordinal = %s AND track = %s AND version_hash = %s
             LIMIT 1
            """,
            (anime_id, episode_ordinal, track, version_hash),
        )
        return row is not None

    def _facts(self, where: str, args: Sequence[Any]) -> list[SubtitleFact]:
        rows = self._db.fetchall(
            f"SELECT * FROM subtitle_fact WHERE {where} ORDER BY episode_ordinal, fact_id",
            args,
        )
        return [
            SubtitleFact(
                anime_id=r["anime_id"],
                episode_ordinal=r["episode_ordinal"],
                fact_type=r["fact_type"],
                content=r["content"],
                track=r["track"],
                max_episode_touched=r["max_episode_touched"],
                version_hash=r["version_hash"],
                line_anchors=tuple(r["line_anchors"] or ()),
                grounded=r["grounded"],
                is_active=r["is_active"],
                name_surface=r["name_surface"] or "",
                name_lang=r["name_lang"] or "",
                is_preview=r["is_preview"],
                evidence=r["evidence"],
            )
            for r in rows
        ]

    # ── subtitle_derive_status ──────────────────────────────────────
    def put_episode_derive(self, record: EpisodeDeriveRecord) -> None:
        self._db.execute(
            """
            INSERT INTO subtitle_derive_status (
                anime_id, episode_ordinal, status, fact_count, track, retry_count,
                is_fallback, isolated, is_buffer, sentinel_names_masked, marker,
                dialogue_line_count, recall_ratio, recall_signal_ratio, recall_signal,
                model_fact_count, dropped_fact_count, drop_reasons,
                updated_at
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s, now())
            ON CONFLICT (anime_id, episode_ordinal) DO UPDATE SET
                status = EXCLUDED.status,
                fact_count = EXCLUDED.fact_count,
                track = EXCLUDED.track,
                retry_count = EXCLUDED.retry_count,
                is_fallback = EXCLUDED.is_fallback,
                isolated = EXCLUDED.isolated,
                is_buffer = EXCLUDED.is_buffer,
                sentinel_names_masked = EXCLUDED.sentinel_names_masked,
                marker = EXCLUDED.marker,
                dialogue_line_count = EXCLUDED.dialogue_line_count,
                recall_ratio = EXCLUDED.recall_ratio,
                recall_signal_ratio = EXCLUDED.recall_signal_ratio,
                recall_signal = EXCLUDED.recall_signal,
                model_fact_count = EXCLUDED.model_fact_count,
                dropped_fact_count = EXCLUDED.dropped_fact_count,
                drop_reasons = EXCLUDED.drop_reasons,
                updated_at = now()
            """,
            (
                record.anime_id,
                record.episode_ordinal,
                record.status,
                record.fact_count,
                record.track,
                record.retry_count,
                record.is_fallback,
                record.isolated,
                record.is_buffer,
                record.sentinel_names_masked,
                record.marker,
                record.dialogue_line_count,
                record.recall_ratio,
                record.recall_signal_ratio,
                record.recall_signal,
                record.model_fact_count,
                record.dropped_fact_count,
                _drop_reasons_json(record.drop_reasons),
            ),
        )

    def episode_derive(self, anime_id: int, episode_ordinal: int) -> EpisodeDeriveRecord | None:
        row = self._db.fetchone(
            """
            SELECT * FROM subtitle_derive_status
             WHERE anime_id = %s AND episode_ordinal = %s
            """,
            (anime_id, episode_ordinal),
        )
        return None if row is None else _derive_of(row)

    def episode_derive_records(self, anime_id: int) -> list[EpisodeDeriveRecord]:
        rows = self._db.fetchall(
            "SELECT * FROM subtitle_derive_status WHERE anime_id = %s ORDER BY episode_ordinal",
            (anime_id,),
        )
        return [_derive_of(r) for r in rows]

    # ── reliability_score ───────────────────────────────────────────
    def put_reliability_score(self, score: ReliabilityScore) -> None:
        self._db.execute(
            """
            INSERT INTO reliability_score (
                anime_id, delta_id, target_kind, confidence_score, forward_bleed, hallucination,
                coverage_gap, evidence, scoring_quality_marker, quarantine_evidence_reduced,
                scoring_incomplete_isolated, stop_reason, scored_evidence_cap,
                hallucination_claims, updated_at
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s, now())
            ON CONFLICT (anime_id, delta_id) DO UPDATE SET
                target_kind = EXCLUDED.target_kind,
                confidence_score = EXCLUDED.confidence_score,
                forward_bleed = EXCLUDED.forward_bleed,
                hallucination = EXCLUDED.hallucination,
                coverage_gap = EXCLUDED.coverage_gap,
                evidence = EXCLUDED.evidence,
                scoring_quality_marker = EXCLUDED.scoring_quality_marker,
                quarantine_evidence_reduced = EXCLUDED.quarantine_evidence_reduced,
                scoring_incomplete_isolated = EXCLUDED.scoring_incomplete_isolated,
                stop_reason = EXCLUDED.stop_reason,
                scored_evidence_cap = EXCLUDED.scored_evidence_cap,
                hallucination_claims = EXCLUDED.hallucination_claims,
                updated_at = now()
            """,
            (
                score.anime_id,
                score.delta_id,
                score.target_kind,
                score.confidence_score,
                score.forward_bleed,
                score.hallucination,
                score.coverage_gap,
                # 좌표 2필드가 FE 계약의 정본이고 나머지는 **가산 감사 필드**다(evidence_no·
                # version_hash = 어느 목록의 몇 번을 인용했나, delta_claim = 무근거라 지목한 delta
                # 발췌 — 구 행·구 리더와 호환, 형태 교체 아님).
                json_value(
                    [
                        {
                            "future_ordinal": e.future_ordinal,
                            "line": e.line,
                            "evidence_no": e.evidence_no,
                            "version_hash": e.version_hash,
                            "delta_claim": e.delta_claim,
                        }
                        for e in score.evidence
                    ]
                ),
                score.scoring_quality_marker,
                score.quarantine_evidence_reduced,
                score.scoring_incomplete_isolated,
                score.stop_reason,
                score.scored_evidence_cap,
                json_value(list(score.hallucination_claims)),
            ),
        )

    def reliability_score(self, anime_id: int, delta_id: str) -> ReliabilityScore | None:
        row = self._db.fetchone(
            "SELECT * FROM reliability_score WHERE anime_id = %s AND delta_id = %s",
            (anime_id, delta_id),
        )
        return None if row is None else _score_of(row)

    def reliability_scores(self, anime_id: int) -> list[ReliabilityScore]:
        rows = self._db.fetchall(
            "SELECT * FROM reliability_score WHERE anime_id = %s ORDER BY delta_id", (anime_id,)
        )
        return [_score_of(r) for r in rows]

    def prune_reliability_scores(self, anime_id: int, valid_delta_ids: set[str]) -> int:
        return self._db.execute(
            """
            DELETE FROM reliability_score
             WHERE anime_id = %s AND target_kind = 'delta' AND delta_id <> ALL(%s)
            """,
            (anime_id, list(valid_delta_ids)),
        )

    # ── enrichment_candidate ────────────────────────────────────────
    def put_candidate(self, candidate: EnrichmentCandidate) -> None:
        self._db.execute(
            """
            INSERT INTO enrichment_candidate (
                candidate_id, anime_id, episode_ordinal, block_type, delta_payload, state,
                line_anchors, confidence_score, condition_line_cite, condition_confidence,
                condition_no_forward_bleed, condition_harness, condition_no_new_entity,
                harness_stop_reason, harness_findings, reject_reason, promoted_delta_id,
                t_snapshot, updated_at
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s, now())
            ON CONFLICT (candidate_id) DO UPDATE SET
                episode_ordinal = EXCLUDED.episode_ordinal,
                block_type = EXCLUDED.block_type,
                delta_payload = EXCLUDED.delta_payload,
                state = EXCLUDED.state,
                line_anchors = EXCLUDED.line_anchors,
                confidence_score = EXCLUDED.confidence_score,
                condition_line_cite = EXCLUDED.condition_line_cite,
                condition_confidence = EXCLUDED.condition_confidence,
                condition_no_forward_bleed = EXCLUDED.condition_no_forward_bleed,
                condition_harness = EXCLUDED.condition_harness,
                condition_no_new_entity = EXCLUDED.condition_no_new_entity,
                harness_stop_reason = EXCLUDED.harness_stop_reason,
                harness_findings = EXCLUDED.harness_findings,
                reject_reason = EXCLUDED.reject_reason,
                promoted_delta_id = EXCLUDED.promoted_delta_id,
                t_snapshot = EXCLUDED.t_snapshot,
                updated_at = now()
            """,
            (
                str(candidate.candidate_id),
                candidate.anime_id,
                candidate.episode_ordinal,
                candidate.block_type,
                json_value(dict(candidate.delta_payload)),
                candidate.state,
                list(candidate.line_anchors),
                candidate.confidence_score,
                candidate.condition_line_cite,
                candidate.condition_confidence,
                candidate.condition_no_forward_bleed,
                candidate.condition_harness,
                candidate.condition_no_new_entity,
                candidate.harness_stop_reason,
                json_value(
                    [
                        {
                            "criterion": f.criterion,
                            "target": f.target,
                            "reason": f.reason,
                            "evidence_line": f.evidence_line,
                        }
                        for f in candidate.harness_findings
                    ]
                ),
                candidate.reject_reason,
                candidate.promoted_delta_id,
                candidate.t_snapshot,
            ),
        )

    def get_candidate(self, candidate_id: UUID) -> EnrichmentCandidate | None:
        row = self._db.fetchone(
            "SELECT * FROM enrichment_candidate WHERE candidate_id = %s", (str(candidate_id),)
        )
        return None if row is None else _candidate_of(row)

    def candidates(self, anime_id: int) -> list[EnrichmentCandidate]:
        rows = self._db.fetchall(
            "SELECT * FROM enrichment_candidate WHERE anime_id = %s ORDER BY candidate_id",
            (anime_id,),
        )
        return [_candidate_of(r) for r in rows]

    def update_candidate(self, candidate: EnrichmentCandidate) -> None:
        # 포트 계약상 put과 같은 덮어쓰기다(candidate_id 키) — 분기를 두면 두 경로가 갈린다.
        self.put_candidate(candidate)

    def prune_candidates(self, anime_id: int, keep_ids: set[UUID]) -> int:
        return self._db.execute(
            "DELETE FROM enrichment_candidate WHERE anime_id = %s AND candidate_id <> ALL(%s)",
            (anime_id, [str(cid) for cid in keep_ids]),
        )

    # ── subtitle_mapping_issue ──────────────────────────────────────
    def put_mapping_issue(self, issue: MappingIssue) -> None:
        self._db.execute(
            """
            INSERT INTO subtitle_mapping_issue (
                anime_id, source, entry, file, entry_url, file_url, parser_candidates, is_resolved
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s)
            ON CONFLICT (anime_id, source, entry, file) DO UPDATE SET
                entry_url = EXCLUDED.entry_url,
                file_url = EXCLUDED.file_url,
                parser_candidates = EXCLUDED.parser_candidates,
                is_resolved = EXCLUDED.is_resolved
            """,
            (
                issue.anime_id,
                issue.source,
                issue.entry,
                issue.file,
                issue.entry_url,
                issue.file_url,
                json_value(list(issue.parser_candidates)),
                issue.is_resolved,
            ),
        )

    def mapping_issues(self, anime_id: int, *, unresolved_only: bool = False) -> list[MappingIssue]:
        clause = " AND NOT is_resolved" if unresolved_only else ""
        rows = self._db.fetchall(
            "SELECT * FROM subtitle_mapping_issue WHERE anime_id = %s"
            + clause
            + " ORDER BY source, entry, file",
            (anime_id,),
        )
        return [
            MappingIssue(
                anime_id=r["anime_id"],
                source=r["source"],
                entry=r["entry"],
                file=r["file"],
                entry_url=r["entry_url"],
                file_url=r["file_url"],
                parser_candidates=tuple(r["parser_candidates"] or ()),
                is_resolved=r["is_resolved"],
            )
            for r in rows
        ]

    def resolve_mapping_issue(self, anime_id: int, source: str, entry: str, file: str) -> bool:
        rowcount = self._db.execute(
            """
            UPDATE subtitle_mapping_issue SET is_resolved = true
             WHERE anime_id = %s AND source = %s AND entry = %s AND file = %s
            """,
            (anime_id, source, entry, file),
        )
        return rowcount > 0

    # ── subtitle_absence_issue ──────────────────────────────────────
    def put_absence_issue(self, issue: AbsenceIssue) -> None:
        # 재검증이 사람 판단을 덮지 않는다 — 덮으면 확정한 회차가 매번 다시 정지 대상이 된다.
        # 단 **후보 구성이 달라졌으면** 확정의 전제가 깨진 것이라 미확정으로 되돌린다(그러지 않으면
        # 나중에 자막이 올라온 회차가 영영 위키만으로 생성된다).
        self._db.execute(
            """
            INSERT INTO subtitle_absence_issue (
                anime_id, source, episode_ordinal, is_confirmed, candidate_count, evidence_key,
                marker, entry
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s)
            ON CONFLICT (anime_id, source, episode_ordinal) DO UPDATE SET
                candidate_count = EXCLUDED.candidate_count,
                marker = EXCLUDED.marker,
                evidence_key = EXCLUDED.evidence_key,
                entry = EXCLUDED.entry,
                is_confirmed = CASE
                    WHEN subtitle_absence_issue.evidence_key = EXCLUDED.evidence_key
                        THEN subtitle_absence_issue.is_confirmed
                    ELSE EXCLUDED.is_confirmed
                END,
                confirmed_at = CASE
                    WHEN subtitle_absence_issue.evidence_key = EXCLUDED.evidence_key
                        THEN subtitle_absence_issue.confirmed_at
                    ELSE NULL
                END
            """,
            (
                issue.anime_id,
                issue.source,
                issue.episode_ordinal,
                issue.is_confirmed,
                issue.candidate_count,
                issue.evidence_key,
                issue.marker,
                issue.entry,
            ),
        )

    def absence_issue(
        self, anime_id: int, source: str, episode_ordinal: int
    ) -> AbsenceIssue | None:
        row = self._db.fetchone(
            """
            SELECT * FROM subtitle_absence_issue
             WHERE anime_id = %s AND source = %s AND episode_ordinal = %s
            """,
            (anime_id, source, episode_ordinal),
        )
        return None if row is None else _absence_of(row)

    def absence_issues(
        self, anime_id: int, *, unconfirmed_only: bool = False
    ) -> list[AbsenceIssue]:
        clause = " AND NOT is_confirmed" if unconfirmed_only else ""
        rows = self._db.fetchall(
            "SELECT * FROM subtitle_absence_issue WHERE anime_id = %s"
            + clause
            + " ORDER BY source, episode_ordinal",
            (anime_id,),
        )
        return [_absence_of(r) for r in rows]

    def confirm_absence_issue(self, anime_id: int, source: str, episode_ordinal: int) -> bool:
        rowcount = self._db.execute(
            """
            UPDATE subtitle_absence_issue SET is_confirmed = true, confirmed_at = now()
             WHERE anime_id = %s AND source = %s AND episode_ordinal = %s
            """,
            (anime_id, source, episode_ordinal),
        )
        return rowcount > 0

    def discard_absence_issue(self, anime_id: int, source: str, episode_ordinal: int) -> bool:
        rowcount = self._db.execute(
            """
            DELETE FROM subtitle_absence_issue
             WHERE anime_id = %s AND source = %s AND episode_ordinal = %s AND NOT is_confirmed
            """,
            (anime_id, source, episode_ordinal),
        )
        return rowcount > 0

    def invalidate_absence_confirmation(
        self, anime_id: int, source: str, episode_ordinal: int
    ) -> bool:
        rowcount = self._db.execute(
            """
            UPDATE subtitle_absence_issue SET is_confirmed = false, confirmed_at = NULL
             WHERE anime_id = %s AND source = %s AND episode_ordinal = %s AND is_confirmed
            """,
            (anime_id, source, episode_ordinal),
        )
        return rowcount > 0

    # ── subtitle_source_entry ───────────────────────────────────────
    def put_source_entry(self, entry: SourceEntry) -> None:
        # 재발견분이 링크·시즌·파일 수를 갱신한다 — 엔트리가 옮겨 가거나 파일이 늘어난 사실이
        # 반영되지 않으면 어드민이 낡은 링크를 연다. 최초 발견 시각은 보존한다(감사).
        self._db.execute(
            """
            INSERT INTO subtitle_source_entry (
                anime_id, source, entry, entry_url, season, file_count
            ) VALUES (%s,%s,%s,%s,%s,%s)
            ON CONFLICT (anime_id, source, entry) DO UPDATE SET
                entry_url = EXCLUDED.entry_url,
                season = EXCLUDED.season,
                file_count = EXCLUDED.file_count,
                last_seen_at = now()
            """,
            (
                entry.anime_id,
                entry.source,
                entry.entry,
                entry.entry_url,
                entry.season,
                entry.file_count,
            ),
        )

    def source_entries(self, anime_id: int) -> list[SourceEntry]:
        rows = self._db.fetchall(
            "SELECT * FROM subtitle_source_entry WHERE anime_id = %s ORDER BY source, entry",
            (anime_id,),
        )
        return [_source_entry_of(r) for r in rows]


def _derive_of(row: dict[str, Any]) -> EpisodeDeriveRecord:
    ratio = row["recall_ratio"]
    floor_ratio = row["recall_signal_ratio"]
    return EpisodeDeriveRecord(
        anime_id=row["anime_id"],
        episode_ordinal=row["episode_ordinal"],
        status=row["status"],
        fact_count=row["fact_count"],
        track=row["track"],
        retry_count=row["retry_count"],
        is_fallback=row["is_fallback"],
        isolated=row["isolated"],
        is_buffer=row["is_buffer"],
        sentinel_names_masked=row["sentinel_names_masked"],
        marker=row["marker"],
        dialogue_line_count=row["dialogue_line_count"],
        # NUMERIC은 Decimal로 돌아온다 — 비교·산술이 float 경로와 섞이지 않게 여기서 맞춘다.
        recall_ratio=None if ratio is None else float(ratio),
        recall_signal_ratio=None if floor_ratio is None else float(floor_ratio),
        recall_signal=row["recall_signal"],
        model_fact_count=row["model_fact_count"],
        dropped_fact_count=row["dropped_fact_count"],
        drop_reasons=_drop_reasons_of(row["drop_reasons"]),
    )


def _drop_reasons_json(reasons: tuple[tuple[str, int], ...] | None) -> Any:
    """(사유, 건수) → JSONB 객체. 잰 적 없는 행(None)은 NULL로 둔다(빈 객체 = 탈락 0건과 갈린다)."""
    if reasons is None:
        return None
    from psycopg.types.json import Jsonb

    return Jsonb(dict(reasons))


def _drop_reasons_of(value: Any) -> tuple[tuple[str, int], ...] | None:
    """JSONB 객체 → (사유, 건수) 사유 이름순. NULL은 None(잰 적 없음)."""
    if value is None:
        return None
    return tuple(sorted((str(reason), int(count)) for reason, count in dict(value).items()))


def _absence_of(row: dict[str, Any]) -> AbsenceIssue:
    return AbsenceIssue(
        anime_id=row["anime_id"],
        episode_ordinal=row["episode_ordinal"],
        source=row["source"],
        is_confirmed=row["is_confirmed"],
        candidate_count=row["candidate_count"],
        evidence_key=row["evidence_key"],
        marker=row["marker"],
        entry=row["entry"],
    )


def _source_entry_of(row: dict[str, Any]) -> SourceEntry:
    return SourceEntry(
        anime_id=row["anime_id"],
        source=row["source"],
        entry=row["entry"],
        entry_url=row["entry_url"],
        season=row["season"],
        file_count=row["file_count"],
    )


def _score_of(row: dict[str, Any]) -> ReliabilityScore:
    return ReliabilityScore(
        anime_id=row["anime_id"],
        delta_id=row["delta_id"],
        target_kind=row["target_kind"],
        confidence_score=as_float(row["confidence_score"]),
        forward_bleed=row["forward_bleed"],
        hallucination=row["hallucination"],
        coverage_gap=row["coverage_gap"],
        evidence=tuple(
            ForwardBleedEvidence(
                future_ordinal=int(e["future_ordinal"]),
                line=int(e["line"]),
                # 가산 필드 — 구 행(도입 전)은 결손이 정상이라 `.get`으로 읽는다(리더 호환).
                evidence_no=e.get("evidence_no"),
                version_hash=str(e.get("version_hash") or ""),
                delta_claim=str(e.get("delta_claim") or ""),
            )
            for e in row["evidence"] or ()
        ),
        # 가산 열(0160 이전 구 행·마이그레이션 전 SELECT 호환) — 결손은 빈 배열이 정상.
        hallucination_claims=tuple(str(c) for c in (row.get("hallucination_claims") or ())),
        scoring_quality_marker=row["scoring_quality_marker"],
        quarantine_evidence_reduced=row["quarantine_evidence_reduced"],
        scoring_incomplete_isolated=row["scoring_incomplete_isolated"],
        stop_reason=row["stop_reason"],
        scored_evidence_cap=row.get("scored_evidence_cap"),
    )


def _candidate_of(row: dict[str, Any]) -> EnrichmentCandidate:
    return EnrichmentCandidate(
        candidate_id=UUID(str(row["candidate_id"])),
        anime_id=row["anime_id"],
        episode_ordinal=row["episode_ordinal"],
        block_type=row["block_type"],
        delta_payload=dict(row["delta_payload"] or {}),
        state=row["state"],
        line_anchors=tuple(row["line_anchors"] or ()),
        confidence_score=as_float(row["confidence_score"]),
        condition_line_cite=row["condition_line_cite"],
        condition_confidence=row["condition_confidence"],
        condition_no_forward_bleed=row["condition_no_forward_bleed"],
        condition_harness=row["condition_harness"],
        condition_no_new_entity=row["condition_no_new_entity"],
        harness_stop_reason=row["harness_stop_reason"],
        harness_findings=tuple(
            HarnessFinding(
                criterion=str(f.get("criterion", "")),
                target=str(f.get("target", "")),
                reason=str(f.get("reason", "")),
                evidence_line=f.get("evidence_line"),
            )
            for f in row["harness_findings"] or ()
        ),
        reject_reason=row["reject_reason"],
        promoted_delta_id=row["promoted_delta_id"],
        t_snapshot=as_float(row["t_snapshot"]),
    )
