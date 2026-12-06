"""자막 도메인 저장소 포트 — 소유 4테이블의 읽기/쓰기 표면(JobStore 패턴 미러).

노드는 이 포트에만 의존한다(영속 구현 무관). 두 어댑터: `store_memory.InMemorySubtitleStore`
(결정적 테스트)·`store_pg.PostgresSubtitleStore`(프로덕션 raw SQL). DDL 정본 = migrations/0017~0021.

⚠️ 러너의 `NodeContext`는 이 저장소를 담지 않는다 — 노드가 생성자 주입으로 보유한다(FixtureNode가
`outputs`를 보유하는 것과 동형). 원문 비저장: 저장 값에 자막 원문 유입 금지(records.py 참조).
"""

from __future__ import annotations

from typing import TYPE_CHECKING, Protocol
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


class SubtitleStore(Protocol):
    """자막 트랙 소유 4테이블 포트."""

    # ── subtitle_fact + 회차별 derive 결과 ──────────────────────────
    def put_facts(
        self,
        anime_id: int,
        episode_ordinal: int,
        track: str,
        facts: list[SubtitleFact],
        version_hash: str,
    ) -> None:
        """derive 산출 배치를 새 버전으로 append + 활성 포인터 전환(이전 버전 비활성)."""
        ...

    def active_facts(self, anime_id: int, episode_ordinal: int) -> list[SubtitleFact]:
        """그 회차의 활성 버전 사실(전 트랙 — 그라운딩된 것만 활성)."""
        ...

    def deactivate_facts(self, anime_id: int, episode_ordinal: int) -> None:
        """그 회차의 활성 사실을 전부 내린다(버전은 감사용 잔존 — 포인터만 내린다).

        ⚠️ **현재 구동하는 호출자가 없다.** 이 연산을 부르던 유일한 경로는 산출량 미달 강등이었고,
        그 규율이 폐지되면서 사라졌다(인용 검증을 통과한 사실은 폐기하지 않는다). 자막 유래분을
        비활성화하는 재생성 옵션이 이 연산의 예정된 소비처라 표면에 남겨 둔다 — 그때까지는 사용처
        없음이 정상이고, 새 호출자를 붙일 때는 「왜 사실을 내리는가」가 먼저 서야 한다."""
        ...

    def facts_after(self, anime_id: int, after_ordinal: int) -> list[SubtitleFact]:
        """`after_ordinal` 초과 회차의 활성 사실(forward-bleed 미래 증거 조회)."""
        ...

    def facts_version_exists(
        self, anime_id: int, episode_ordinal: int, track: str, version_hash: str
    ) -> bool:
        """content-addressed 버전 존재 검사(멱등 스킵 — node.exists 뒷단)."""
        ...

    # ── episode_presence(회차 등장 인물 근거 — 화자 표기·이름 언급) ──────────
    def put_presence(
        self, anime_id: int, episode_ordinal: int, track: str, rows: list[EpisodePresence]
    ) -> None:
        """그 (회차×트랙)의 등장 근거를 통째로 교체한다(결정적 산출 — 버전 이력 없음)."""
        ...

    def presence_for(self, anime_id: int) -> list[EpisodePresence]:
        """작품의 등장 근거 전량(소비처가 회차로 묶는다)."""
        ...

    # ── subtitle_name_fragment(자막이 확인해 준 이름 조각) ──────────────────
    def put_name_fragments(
        self, anime_id: int, episode_ordinal: int, rows: list[NameFragmentConfirmation]
    ) -> None:
        """그 회차가 확인해 준 이름 조각을 통째로 교체한다(결정적 산출 — 버전 이력 없음)."""
        ...

    def name_fragments(self, anime_id: int) -> list[NameFragmentConfirmation]:
        """작품의 확인된 이름 조각 전량(회차·조각 순 — 소비처가 회차로 거른다)."""
        ...

    def put_episode_derive(self, record: EpisodeDeriveRecord) -> None:
        """회차별 derive 결과(폴백·격리·산출량 신호 마커)를 기록한다."""
        ...

    def episode_derive(self, anime_id: int, episode_ordinal: int) -> EpisodeDeriveRecord | None: ...

    def episode_derive_records(self, anime_id: int) -> list[EpisodeDeriveRecord]:
        """작품의 전 회차 derive 결과(종료 조건·격리율 모수 — 버퍼 제외는 호출측)."""
        ...

    # ── reliability_score ───────────────────────────────────────────
    def put_reliability_score(self, score: ReliabilityScore) -> None: ...

    def reliability_score(self, anime_id: int, delta_id: str) -> ReliabilityScore | None: ...

    def reliability_scores(self, anime_id: int) -> list[ReliabilityScore]: ...

    def prune_reliability_scores(self, anime_id: int, valid_delta_ids: set[str]) -> int:
        """유효 delta 밖 채점 행 제거 — 반환 = 제거 행 수(호출측이 관측에 싣는다).

        delta 단위 id에 본문 해시가 들어 있어 재추출로 본문이 바뀌면 **새 키의 행이 하나 더** 생긴다.
        옛 행에는 소멸 경로가 없어, 그대로 두면 격리율 분모(채점 미완 비율)와 보강 후보 모수가 실재하지
        않는 delta로 부풀어 러너의 차단 전환 판정이 흔들린다.

        `target_kind='candidate'` 행은 delta 축이 아니므로 대상이 아니다(후보 id로 키잉된다).
        """
        ...

    # ── enrichment_candidate ────────────────────────────────────────
    def put_candidate(self, candidate: EnrichmentCandidate) -> None: ...

    def get_candidate(self, candidate_id: UUID) -> EnrichmentCandidate | None: ...

    def candidates(self, anime_id: int) -> list[EnrichmentCandidate]: ...

    def update_candidate(self, candidate: EnrichmentCandidate) -> None:
        """상태 전이·판정 기록 갱신(F5). candidate_id로 덮어쓴다."""
        ...

    def prune_candidates(self, anime_id: int, keep_ids: set[UUID]) -> int:
        """`keep_ids` 밖 후보 행 제거 — 반환 = 제거 행 수(호출측이 관측에 싣는다).

        후보 id는 출처 delta id에서 결정적으로 파생되므로 delta 키가 갈리면 같은 보강 대상에 대해
        후보 행이 하나 더 생긴다. 실재하지 않는 delta를 가리키는 후보는 사람 큐에 유령 항목으로 뜨고
        비통과 모수를 부풀린다.

        **무엇을 남길지는 호출측이 정한다**(id 파생 규칙·상태 보호 정책의 소유가 enrich 노드다) —
        저장소는 받은 집합 밖을 지울 뿐이다.
        """
        ...

    # ── subtitle_mapping_issue(v_subtitle_mapping 검수 대상 갈래 백킹) ──
    def put_mapping_issue(self, issue: MappingIssue) -> None:
        """미해소 매핑 항목 upsert((anime,source,entry,file) 키 — 중복 적재 흡수)."""
        ...

    def mapping_issues(self, anime_id: int, *, unresolved_only: bool = False) -> list[MappingIssue]: ...

    def resolve_mapping_issue(self, anime_id: int, source: str, entry: str, file: str) -> bool:
        """mapping_correct 소화 시 `is_resolved=true`. 반환 = 해당 항목 존재 여부."""
        ...

    # ── subtitle_absence_issue(자막 부재 후보 큐 백킹) ───────────────
    def put_absence_issue(self, issue: AbsenceIssue) -> None:
        """자막 부재 후보 upsert((anime,source,episode) 키). 이미 확정된 회차는 확정을 유지한다."""
        ...

    def absence_issue(self, anime_id: int, source: str, episode_ordinal: int) -> AbsenceIssue | None:
        ...

    def absence_issues(self, anime_id: int, *, unconfirmed_only: bool = False) -> list[AbsenceIssue]:
        ...

    def confirm_absence_issue(self, anime_id: int, source: str, episode_ordinal: int) -> bool:
        """어드민 부재 확정. 반환 = 해당 후보 존재 여부(없는 회차의 확정은 실패로 돌려준다)."""
        ...

    def discard_absence_issue(self, anime_id: int, source: str, episode_ordinal: int) -> bool:
        """미확정 부재 후보 철회(그 회차에 자막이 배정돼 후보가 무의미해진 경우). 확정분은 남긴다."""
        ...

    def invalidate_absence_confirmation(
        self, anime_id: int, source: str, episode_ordinal: int
    ) -> bool:
        """확정 전제가 깨진 회차의 승인을 거둔다(그 회차를 주장하는 파일이 새로 올라온 경우).

        행은 미확정으로 되돌리고 남긴다 — 어드민이 다시 판단할 대상이라 큐에 있어야 한다."""
        ...

    # ── subtitle_source_entry(작품↔소스 엔트리 대응) ─────────────────
    def put_source_entry(self, entry: SourceEntry) -> None:
        """엔트리 대응 upsert((anime,source,entry) 키). 재발견분이 링크·시즌·파일 수를 갱신한다."""
        ...

    def source_entries(self, anime_id: int) -> list[SourceEntry]:
        """그 작품의 소스 엔트리 대응 전량(어드민 진입 링크의 원천)."""
        ...
