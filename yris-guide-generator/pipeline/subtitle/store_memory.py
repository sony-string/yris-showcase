"""InMemorySubtitleStore — 결정적 테스트 기판(불변식을 파이썬에서 충실히 강제).

실 LLM 0·외부 API 0·실 DB 0. 프로덕션 PG 어댑터(store_pg.PostgresSubtitleStore)와 동일 포트를
구현해, 노드 결정 경로를 이 어댑터로 전량 검증한다(ai/).
"""

from __future__ import annotations

from typing import TYPE_CHECKING
from uuid import UUID

if TYPE_CHECKING:
    from pipeline.subtitle.records import (
        AbsenceIssue,
        EnrichmentCandidate,
        EpisodeDeriveRecord,
        EpisodePresence,
        MappingIssue,
        NameFragmentConfirmation,
        ReliabilityScore,
        SourceEntry,
        SubtitleFact,
    )


class InMemorySubtitleStore:
    """포트 `SubtitleStore` in-memory 구현."""

    def __init__(self) -> None:
        # (anime, episode, track) → {version_hash, facts, active}
        self._fact_versions: dict[tuple[int, int, str], dict] = {}
        self._presence: dict[tuple[int, int, str], list[EpisodePresence]] = {}
        self._fragments: dict[tuple[int, int], list[NameFragmentConfirmation]] = {}
        self._episode_derive: dict[tuple[int, int], EpisodeDeriveRecord] = {}
        self._scores: dict[tuple[int, str], ReliabilityScore] = {}
        self._candidates: dict[UUID, EnrichmentCandidate] = {}
        self._mapping: dict[tuple[int, str, str, str], MappingIssue] = {}
        self._absence: dict[tuple[int, str, int], AbsenceIssue] = {}
        self._source_entries: dict[tuple[int, str, str], SourceEntry] = {}

    # ── subtitle_fact ───────────────────────────────────────────────
    def put_presence(
        self, anime_id: int, episode_ordinal: int, track: str, rows: list[EpisodePresence]
    ) -> None:
        self._presence[(anime_id, episode_ordinal, track)] = list(rows)

    def presence_for(self, anime_id: int) -> list[EpisodePresence]:
        out: list[EpisodePresence] = []
        for (a, _ep, _track), rows in sorted(self._presence.items()):
            if a == anime_id:
                out.extend(rows)
        return out

    def put_name_fragments(
        self, anime_id: int, episode_ordinal: int, rows: list[NameFragmentConfirmation]
    ) -> None:
        self._fragments[(anime_id, episode_ordinal)] = sorted(
            set(rows), key=lambda row: (row.surface, row.entity_ref)
        )

    def name_fragments(self, anime_id: int) -> list[NameFragmentConfirmation]:
        out: list[NameFragmentConfirmation] = []
        for (a, _ep), rows in sorted(self._fragments.items()):
            if a == anime_id:
                out.extend(rows)
        return out

    def put_facts(
        self,
        anime_id: int,
        episode_ordinal: int,
        track: str,
        facts: list[SubtitleFact],
        version_hash: str,
    ) -> None:
        key = (anime_id, episode_ordinal, track)
        # 재파생 = 새 버전 append + 활성 포인터 전환(델타는 추가 전용·과거 불변). 동일 해시 재실행 =
        # 멱등(교체 무해).
        self._fact_versions[key] = {
            "version_hash": version_hash,
            "facts": list(facts),
            "active": True,
        }

    def active_facts(self, anime_id: int, episode_ordinal: int) -> list[SubtitleFact]:
        out: list[SubtitleFact] = []
        for (a, ep, _track), ver in self._fact_versions.items():
            if a == anime_id and ep == episode_ordinal and ver["active"]:
                out.extend(f for f in ver["facts"] if f.is_active and f.grounded)
        return out

    def deactivate_facts(self, anime_id: int, episode_ordinal: int) -> None:
        for (a, ep, _track), ver in self._fact_versions.items():
            if a == anime_id and ep == episode_ordinal:
                ver["active"] = False  # 버전 잔존(감사) · 활성 포인터만 내린다(델타는 추가 전용·과거 불변)

    def facts_after(self, anime_id: int, after_ordinal: int) -> list[SubtitleFact]:
        out: list[SubtitleFact] = []
        for (a, ep, _track), ver in self._fact_versions.items():
            if a == anime_id and ep > after_ordinal and ver["active"]:
                out.extend(f for f in ver["facts"] if f.is_active and f.grounded)
        return out

    def facts_version_exists(
        self, anime_id: int, episode_ordinal: int, track: str, version_hash: str
    ) -> bool:
        ver = self._fact_versions.get((anime_id, episode_ordinal, track))
        return ver is not None and ver["version_hash"] == version_hash

    def put_episode_derive(self, record: EpisodeDeriveRecord) -> None:
        self._episode_derive[(record.anime_id, record.episode_ordinal)] = record

    def episode_derive(self, anime_id: int, episode_ordinal: int) -> EpisodeDeriveRecord | None:
        return self._episode_derive.get((anime_id, episode_ordinal))

    def episode_derive_records(self, anime_id: int) -> list[EpisodeDeriveRecord]:
        return [r for (a, _ep), r in self._episode_derive.items() if a == anime_id]

    # ── reliability_score ───────────────────────────────────────────
    def put_reliability_score(self, score: ReliabilityScore) -> None:
        self._scores[(score.anime_id, score.delta_id)] = score

    def reliability_score(self, anime_id: int, delta_id: str) -> ReliabilityScore | None:
        return self._scores.get((anime_id, delta_id))

    def reliability_scores(self, anime_id: int) -> list[ReliabilityScore]:
        return [s for (a, _d), s in self._scores.items() if a == anime_id]

    def prune_reliability_scores(self, anime_id: int, valid_delta_ids: set[str]) -> int:
        stale = [
            key
            for key, score in self._scores.items()
            if key[0] == anime_id and score.target_kind == "delta" and key[1] not in valid_delta_ids
        ]
        for key in stale:
            del self._scores[key]
        return len(stale)

    # ── enrichment_candidate ────────────────────────────────────────
    def put_candidate(self, candidate: EnrichmentCandidate) -> None:
        self._candidates[candidate.candidate_id] = candidate

    def get_candidate(self, candidate_id: UUID) -> EnrichmentCandidate | None:
        return self._candidates.get(candidate_id)

    def candidates(self, anime_id: int) -> list[EnrichmentCandidate]:
        return [c for c in self._candidates.values() if c.anime_id == anime_id]

    def update_candidate(self, candidate: EnrichmentCandidate) -> None:
        self._candidates[candidate.candidate_id] = candidate

    def prune_candidates(self, anime_id: int, keep_ids: set[UUID]) -> int:
        stale = [
            cid
            for cid, candidate in self._candidates.items()
            if candidate.anime_id == anime_id and cid not in keep_ids
        ]
        for cid in stale:
            del self._candidates[cid]
        return len(stale)

    # ── subtitle_mapping_issue ──────────────────────────────────────
    def put_mapping_issue(self, issue: MappingIssue) -> None:
        self._mapping[(issue.anime_id, issue.source, issue.entry, issue.file)] = issue

    def mapping_issues(self, anime_id: int, *, unresolved_only: bool = False) -> list[MappingIssue]:
        out = [i for i in self._mapping.values() if i.anime_id == anime_id]
        if unresolved_only:
            out = [i for i in out if not i.is_resolved]
        return out

    def resolve_mapping_issue(self, anime_id: int, source: str, entry: str, file: str) -> bool:
        key = (anime_id, source, entry, file)
        issue = self._mapping.get(key)
        if issue is None:
            return False
        issue.is_resolved = True
        return True

    # ── subtitle_absence_issue ──────────────────────────────────────
    def put_absence_issue(self, issue: AbsenceIssue) -> None:
        key = (issue.anime_id, issue.source, issue.episode_ordinal)
        existing = self._absence.get(key)
        # 확정은 사람이 낸 판단이라 재검증이 덮지 않는다 — 덮으면 매 재제출마다 같은 회차가 다시
        # 정지 대상이 되고, 확정 클릭이 무의미해진다. 단 후보 구성이 달라졌으면 확정의 전제가 깨진
        # 것이라 새 상황을 미확정으로 다시 올린다.
        if existing is not None and existing.is_confirmed and existing.evidence_key == issue.evidence_key:
            existing.candidate_count = issue.candidate_count
            existing.marker = issue.marker
            existing.entry = issue.entry  # 진입 링크는 확정분에서도 최신이어야 한다
            return
        self._absence[key] = issue

    def invalidate_absence_confirmation(
        self, anime_id: int, source: str, episode_ordinal: int
    ) -> bool:
        issue = self._absence.get((anime_id, source, episode_ordinal))
        if issue is None or not issue.is_confirmed:
            return False
        issue.is_confirmed = False
        return True

    def absence_issue(
        self, anime_id: int, source: str, episode_ordinal: int
    ) -> AbsenceIssue | None:
        return self._absence.get((anime_id, source, episode_ordinal))

    def absence_issues(
        self, anime_id: int, *, unconfirmed_only: bool = False
    ) -> list[AbsenceIssue]:
        out = [i for i in self._absence.values() if i.anime_id == anime_id]
        if unconfirmed_only:
            out = [i for i in out if not i.is_confirmed]
        return sorted(out, key=lambda i: (i.source, i.episode_ordinal))

    def confirm_absence_issue(self, anime_id: int, source: str, episode_ordinal: int) -> bool:
        issue = self._absence.get((anime_id, source, episode_ordinal))
        if issue is None:
            return False
        issue.is_confirmed = True
        return True

    def discard_absence_issue(self, anime_id: int, source: str, episode_ordinal: int) -> bool:
        key = (anime_id, source, episode_ordinal)
        issue = self._absence.get(key)
        if issue is None or issue.is_confirmed:
            return False
        del self._absence[key]
        return True

    # ── subtitle_source_entry ───────────────────────────────────────
    def put_source_entry(self, entry: SourceEntry) -> None:
        self._source_entries[(entry.anime_id, entry.source, entry.entry)] = entry

    def source_entries(self, anime_id: int) -> list[SourceEntry]:
        return sorted(
            (e for e in self._source_entries.values() if e.anime_id == anime_id),
            key=lambda e: (e.source, e.entry),
        )
