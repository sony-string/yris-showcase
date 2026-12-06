"""InMemoryContractStore — 계약 표면·게시 상태 머신의 결정적 충실 구현(InMemoryJobStore 동형).

프로덕션 PG의 SQL 강제를 in-process로 재현한다:
  - 조건부 전이(WHERE 가드)      → state_machine.can_transition(가드 단일 정본) 통과분만 전이.
  - 일괄 승인 전체 원자           → RLock 임계 구역에서 요청 수 ≠ 전이 수면 롤백(빈 목록).
  - 반려 = 강등 + INSERT 단일 txn → RLock 안에서 둘 다 성공해야 커밋(판정 유실 방지).
  - review_command 원본 = 공유 명령 스토어(InMemoryJobStore)에 INSERT — 디스패치·소화가
    같은 스토어를 읽는다(프로덕션 단일 PG 테이블 정합).

외부 의존 0. materialized_view·glossary·enrichment·mapping_issue 행은 테스트가 주입한다(타 슬라이스
소유 — 픽스처). id_gen은 주입(결정적 command_id).
"""

from __future__ import annotations

import json
import threading
import uuid
from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING, Any

from harness.quality_review import view_content_id
from orchestration.job import is_terminal
from orchestration.store import CancelRequest
from pipeline.collect.music import build_manual_song

from contracts import enums, state_machine
from contracts.enums import (
    ACTIVITY_CANCELED,
    ACTIVITY_FULFILLED,
    ACTIVITY_OPEN,
    ACTIVITY_STATES,
)
from contracts.store import (
    AdminActivityRow,
    AnimeMetaRow,
    CanonReviewRow,
    EnrichmentQueueRow,
    GlossaryEntryRow,
    ManualTermRow,
    MaterializedViewRow,
    PromoteResult,
    PromotionQueueRow,
    RegistrationRow,
    ReviewQueueRow,
    SongLinkRow,
    SongReviewRow,
    SourceMappingRow,
    SubtitleAbsenceQueueRow,
    SubtitleDeriveSignalRow,
    SubtitleMappingRow,
    SummaryIsolationRow,
    ViewKey,
    ViewTransitionRow,
    ViewVersionRow,
)
from contracts.succession import SuccessionDecision, SuccessionInput, SuccessionOutcome, judge_succession

if TYPE_CHECKING:
    from collections.abc import Callable, Sequence
    from datetime import datetime

    from orchestration.store import JobStore

    from contracts.store import (
        AnimeMetaSource,
        ManualTermSource,
        QualityReviewSource,
        RebuildPendingSource,
        SongCatalogSource,
        SongLinkSource,
        SourceMappingSource,
        SubtitleStatusSource,
        SummaryIsolationSource,
        ViewReviewReasonSource,
    )


# 자막 축 소스 + (엔트리,파일) 인코딩 구분자 — 생산자가 매핑 행을 적재할 때 쓰는 것과 같은 값이다
# (U+001F UNIT SEPARATOR — 파일명·엔트리명에 나타날 수 없다). PG 표면은 뷰 SQL이 같은 구분자로
# 되가른다. 두 벌이 갈리면 확정 명령 키가 그 행에 닿지 않으므로, 왕복 테스트가 생산자 경로로 쓴
# 행을 이 표면에서 되읽어 대조한다.
_SUBTITLE_SOURCE = "subs"
_SUBTITLE_KEY_SEP = "\x1f"

# 원어 뷰 언어(전역 EN 고정 — 이름 원천 EN 종속과 같은 축). 동반 승인의 형제 탐색 축이다.
_SOURCE_VIEW_LANG = "en"


def _companion_source_keys(keys: Sequence[ViewKey]) -> list[ViewKey]:
    """요청된 번역 키들의 원어 형제 키(중복 접기·요청에 직접 든 원어 키 제외).

    요청에 이미 든 원어 키는 본 전이가 처리한다 — 여기서도 만지면 이중 전이로 원자성 산식이
    어긋난다(부적격이면 본 전이의 재검이 잡는다).
    """
    requested = set(keys)
    out: list[ViewKey] = []
    seen: set[ViewKey] = set()
    for key in keys:
        if key.lang == _SOURCE_VIEW_LANG:
            continue
        sibling = ViewKey(
            anime_id=key.anime_id,
            boundary_n=key.boundary_n,
            lang=_SOURCE_VIEW_LANG,
            block_type=key.block_type,
        )
        if sibling in requested or sibling in seen:
            continue
        seen.add(sibling)
        out.append(sibling)
    return out


def payload_len(payload: dict[str, Any]) -> int:
    """게시본 본문 길이 — 직렬화 텍스트의 **문자 수**(계약 뷰 `length(payload::text)` 대응).

    저장 열이 아니라 조회 시 산출이다: 길이는 payload에서 항상 다시 나오는 값이라 열로 두면 payload와
    갈릴 수 있는 두 번째 사실이 된다.

    바이트가 아니라 문자로 세는 이유는 이 값의 용도가 화면의 분량 감각이라서다(한국어 본문은 바이트가
    글자 수의 세 배다). 400KB 격리 판정은 여전히 바이트 축이고 그쪽은 격리 마커가 답한다.
    구분자는 저장 엔진의 렌더링과 같게 둔다(키·값 사이 공백 1) — 두 어댑터가 같은 수를 내야 한다.
    """
    return len(json.dumps(payload, ensure_ascii=False))


def _split_subtitle_key(source_key: str) -> tuple[str, str]:
    """자막 매핑 행의 `source_key` → (엔트리, 파일). 확정 명령 target_key의 두 성분이다."""
    entry, _, file = source_key.partition(_SUBTITLE_KEY_SEP)
    return entry, file


@dataclass
class RollbackRecord:
    """되돌림 장부 1행 — 판 하나에서 다른 판으로의 이동(`view_rollback` 동형).

    되돌리기는 반복될 수 있고 매번 대상 판이 다르므로 **행이 사건**이다: 열로 두면 두 번째
    되돌리기가 첫 번째 기록을 덮어, 「누가 언제 무엇을 물렸나」가 마지막 호출로 줄어든다.
    """

    key: ViewKey
    from_version: int
    to_version: int
    rolled_back_at: datetime
    actor_name: str
    reason: str | None = None


@dataclass
class SuppressionRecord:
    """억제 장부 1행 — 내림 스탬프 위에 해제 스탬프가 얹힌다(`view_suppression` 동형).

    해제는 행 삭제가 아니다: 「누가 언제 내렸고 누가 언제 풀었나」가 한 행에 남아야 게시 판단의
    감사가 성립한다. 재억제는 새 행이고, 활성 행(해제 시각 없음)은 뷰당 하나뿐이다(PG는 부분 유니크
    색인이 강제하고 여기서는 기록 경로가 먼저 대조한다).
    """

    key: ViewKey
    suppressed_at: datetime
    suppressed_by: int
    suppress_reason: str | None = None
    released_at: datetime | None = None
    released_by: int | None = None
    release_reason: str | None = None

    @property
    def is_active(self) -> bool:
        return self.released_at is None


class InMemoryContractStore:
    """ContractStore 포트의 in-memory 충실 구현(결정적).

    `job_store`는 review_command 원본 스토어 겸용 — enqueue가 그 스토어에 INSERT하고 소화
    디스패치(digest_commands)가 같은 스토어를 읽는다(프로덕션 단일 review_command 테이블 정합).
    glossary/enrichment 행으로 enqueue의 anime_id 해소도 여기서 한다.
    """

    def __init__(
        self,
        *,
        job_store: JobStore | None = None,
        id_gen: Callable[[], uuid.UUID] | None = None,
        meta_source: AnimeMetaSource | None = None,
        link_source: SongLinkSource | None = None,
        source_mapping_source: SourceMappingSource | None = None,
        manual_term_source: ManualTermSource | None = None,
        song_catalog_source: SongCatalogSource | None = None,
        subtitle_status_source: SubtitleStatusSource | None = None,
        summary_isolation_source: SummaryIsolationSource | None = None,
        quality_source: QualityReviewSource | None = None,
        reason_source: ViewReviewReasonSource | None = None,
        rebuild_pending_source: RebuildPendingSource | None = None,
    ) -> None:
        self._lock = threading.RLock()
        # 활성 판 — 다른 모든 표면이 읽는 행이다(계약 뷰가 포인터를 통과해 활성 판만 내는 것과 같은
        # 자리). 아래 판 이력의 활성 원소와 **같은 객체**라 상태 전이가 두 곳에 갈리지 않는다.
        self._views: dict[ViewKey, MaterializedViewRow] = {}
        # 판 이력(뷰당 1-기반 나열, `materialized_view` 버전 축 동형) + 활성 포인터.
        # 물질화가 산출을 덮지 않고 쌓으므로 되돌릴 판이 남는다 — 그 나열이 이것이다.
        self._view_history: dict[ViewKey, list[MaterializedViewRow]] = {}
        self._active_version: dict[ViewKey, int] = {}
        # 되돌림 장부(`view_rollback` 동형) — 되돌리기는 대상 행 상태로는 감사가 되지 않는다.
        self._rollbacks: list[RollbackRecord] = []
        # 상태 전이 이력(`view_status_transition` 동형 — 추가 전용). PG는 표에 붙은 트리거가
        # 어느 경로로 들어와도 잡지만, 여기서는 상태를 옮기는 코드가 소수라 그 지점들이 직접
        # 적는다. 지점이 늘면 여기도 함께 늘어야 한다 — 빠진 지점은 이력의 구멍이 된다.
        self._transitions: list[ViewTransitionRow] = []
        self._glossary: dict[tuple[str, str], GlossaryRow] = {}  # (entity_id, lang) → row
        self._enrichment: dict[uuid.UUID, EnrichmentRow] = {}  # candidate_id → row
        self._mapping: dict[tuple[int, str, str, str], MappingIssueRow] = {}  # 4키 → row
        self._job_store = job_store
        self._id_gen = id_gen or uuid.uuid4
        # `anime_meta`·`song_link`은 **픽스처 행이 아니라 생산자 스토어**를 그대로 읽는다(타 슬라이스
        # 소유). 뷰가 저장·검증 의미론을 재구현하면 계약 표면과 파이프라인이 갈린다.
        # 미배선(None) = 그 표면 미제공(빈 목록 / 명시 거부).
        self._meta_source = meta_source
        self._link_source = link_source
        # `episode_source_mapping`도 생산자 스토어(collect)를 그대로 읽는다 — 미해소 판정식이
        # 두 벌이 되지 않게. 미배선(None) = 그 표면 미제공(빈 목록).
        self._source_mapping_source = source_mapping_source
        # 수기 사전(0044)도 생산자 스토어를 그대로 읽고 쓴다(정규화 키 upsert 의미론 위임).
        self._manual_term_source = manual_term_source
        # 곡 자산(0047)도 생산자 스토어(collect)를 그대로 쓴다 — 수기 우선 병합·범위 전개
        # 의미론 위임. 미배선(None) = 그 표면 미제공(명시 거부).
        self._song_catalog_source = song_catalog_source
        # 자막 부재 후보·파생 신호도 생산자 스토어(subtitle)를 그대로 읽는다 — 부재 판정과 신호
        # 판정은 파이프라인이 이미 행에 적었고, 표면이 다시 계산하면 두 벌이 갈린다.
        self._subtitle_status_source = subtitle_status_source
        # 요약 격리(0015·0085)도 생산자 스토어를 그대로 읽는다 — 폐기 갈래 판정은 요약 실행이 이미
        # 행에 적었다. 미배선(None) = 그 표면 미제공(빈 목록).
        self._summary_isolation_source = summary_isolation_source
        # 하네스 품질 판정(0024)도 생산자 기록부를 그대로 읽는다 — PG 경로에서 계약 뷰가 SQL 조인으로
        # 하는 결합을 여기서 in-process로 재현한다. 미배선(None) = 판정 열 전부 None(미채점과 같은 모양).
        self._quality_source = quality_source
        # 뷰 검수 사유(0101)도 생산자 기록부를 그대로 읽는다 — 정본 관측은 물질화가 이미 사유 행에
        # 적었다. 미배선(None) = 관측 표면 빈 목록 + 등재 큐의 모순 열 None(관측 없음과 같은 모양).
        self._reason_source = reason_source
        # 다시 만들어질 뷰 기록(0200)도 생산자 저장소를 그대로 읽는다 — 기록·정리는 물질화가 한다.
        # 미배선(None) = 검수 큐 두 열이 늘 거짓·None(기록 없음과 같은 모양).
        self._rebuild_pending_source = rebuild_pending_source
        # review_command 감사 필드(actor_name·reason·at) — 원본 명령은 job_store 공유(디스패치 대상).
        self._command_audit: dict[uuid.UUID, dict[str, Any]] = {}
        # 적재 취소 감사(취소자·사유·시각) — 명령 행에는 취소 여부만 있고(파이프라인이 읽는 축),
        # 누가 왜 물렸는지는 PG 쪽 명령 행 컬럼이 진다. 결정적 기판에서는 여기 남긴다.
        self._cancel_audit: dict[uuid.UUID, dict[str, Any]] = {}
        # 게시 억제 장부(`view_suppression` 동형) — 내림의 영속 주체. 뷰 행 상태가 아니라 여기에
        # 남으므로 재물질화가 행을 새 버전 draft로 되돌려도 내림이 유지된다. 이력이라 덧붙이기만 한다.
        self._suppressions: list[SuppressionRecord] = []

    # ── 테스트 주입 표면(타 슬라이스 소유 행 — 픽스처) ─────────────────
    def put_view(self, row: MaterializedViewRow, *, at: datetime | None = None) -> None:
        """이 뷰의 **활성 판을 이렇게 둔다**(판 수는 늘지 않는다).

        재물질화가 판을 얹는 것과 다른 행위라 갈라 둔다: 이 표면은 상태를 세팅하는 픽스처고,
        새 판이 얹힌 상태는 `append_view_version`이 만든다. 하나로 합치면 픽스처가 두 번 부를 때마다
        판이 늘어, 판 축을 안 보는 기존 테스트의 모수가 조용히 달라진다.

        전이 이력에는 PG의 raw 쓰기와 **같은 모양**으로 남는다: 첫 적재는 신설(`materialize`)이고,
        같은 판의 상태를 갈아 끼우는 재호출은 원인을 신고하지 않은 전이(`unattributed`)다.
        """
        with self._lock:
            history = self._view_history.setdefault(row.key, [])
            if not history:
                history.append(row)
                self._active_version[row.key] = 1
                self._record_transition(
                    row.key,
                    version=1,
                    from_status=None,
                    to_status=row.status,
                    actor=enums.PIPELINE_ACTOR,
                    cause="materialize",
                    at=at or row.created_at,
                )
            else:
                version = self._active_version[row.key]
                previous = history[version - 1]
                history[version - 1] = row
                if previous.status != row.status:
                    self._record_transition(
                        row.key,
                        version=version,
                        from_status=previous.status,
                        to_status=row.status,
                        actor=enums.PIPELINE_ACTOR,
                        cause=enums.TRANSITION_CAUSE_UNATTRIBUTED,
                        at=at or row.created_at,
                    )
            self._views[row.key] = row

    def append_view_version(self, row: MaterializedViewRow, *, at: datetime | None = None) -> int:
        """재물질화가 새 판을 얹은 상태(픽스처) — 활성 포인터가 그 판으로 전진한다. 반환 = 판 번호.

        판 축 감사(`version_published_at`)는 **승계하지 않는다**: 새 판은 아직 나간 적이 없다.
        뷰 축 게시 이력(`published_at`)의 승계 여부는 호출자가 정한다(물질화 저장 슬롯이 그렇게 한다).
        """
        with self._lock:
            history = self._view_history.setdefault(row.key, [])
            history.append(row)
            version = len(history)
            self._active_version[row.key] = version
            self._views[row.key] = row
            # 신설 레인의 원인은 판 수가 말한다(PG는 트리거가 같은 판별을 한다) — 앞선 판이 있으면
            # 재물질화고 없으면 첫 산출이다.
            self._record_transition(
                row.key,
                version=version,
                from_status=None,
                to_status=row.status,
                actor=enums.PIPELINE_ACTOR,
                cause="rematerialize" if version > 1 else "materialize",
                at=at or row.created_at,
            )
            return version

    def _record_transition(
        self,
        key: ViewKey,
        *,
        version: int,
        from_status: str | None,
        to_status: str,
        actor: str,
        cause: str,
        at: datetime | None,
        reason: str | None = None,
    ) -> None:
        """전이 이력 1행 추가(호출자는 이미 임계 구역 안이다).

        번호는 나열 위치다 — 한 트랜잭션 안의 여러 전이가 같은 시각을 갖는 PG와 같은 이유로,
        순서를 시각이 아니라 번호가 진다.
        """
        enums.require(cause, enums.VIEW_TRANSITION_CAUSES, "view_transition.cause")
        self._transitions.append(
            ViewTransitionRow(
                transition_id=len(self._transitions) + 1,
                anime_id=key.anime_id,
                boundary_n=key.boundary_n,
                lang=key.lang,
                block_type=key.block_type,
                version=version,
                to_status=to_status,
                actor=actor,
                cause=cause,
                from_status=from_status,
                reason=reason,
                occurred_at=at,
            )
        )

    def view_transitions(self, anime_id: int) -> list[ViewTransitionRow]:
        """그 작품의 상태 전이 전량(일어난 순서 — 번호 축)."""
        with self._lock:
            return [r for r in self._transitions if r.anime_id == anime_id]

    def get_view(self, key: ViewKey) -> MaterializedViewRow | None:
        with self._lock:
            return self._views.get(key)

    def put_glossary(self, row: GlossaryRow) -> None:
        with self._lock:
            self._glossary[(row.entity_id, row.lang)] = row

    def put_enrichment(self, row: EnrichmentRow) -> None:
        with self._lock:
            self._enrichment[row.candidate_id] = row

    def get_enrichment(self, candidate_id: uuid.UUID) -> EnrichmentRow | None:
        with self._lock:
            return self._enrichment.get(candidate_id)

    def put_mapping_issue(self, row: MappingIssueRow) -> None:
        with self._lock:
            self._mapping[(row.anime_id, row.source, row.entry, row.file)] = row

    def get_mapping_issue(self, key: tuple[int, str, str, str]) -> MappingIssueRow | None:
        with self._lock:
            return self._mapping.get(key)

    # ── 파이프라인 clean 전이(draft→validated) ───────────────────────
    def validate_view(self, view_key: dict[str, Any], *, at: datetime) -> bool:
        key = ViewKey.from_dict(view_key)
        with self._lock:
            row = self._views.get(key)
            if row is None or not state_machine.can_validate_clean(row):
                return False  # 검역 플래그·게이트 미통과·비draft = 거부(격리 유지, 케이스 2).
            previous = row.status
            row.status = "validated"
            # 사람의 검역 해제와 착지 상태가 같다 — 원인이 갈라야 이력에서 둘이 구분된다.
            self._record_transition(
                key,
                version=self._active_version[key],
                from_status=previous,
                to_status="validated",
                actor=enums.PIPELINE_ACTOR,
                cause="validate",
                at=at,
            )
            return True

    # ── 쓰기 계약 ① 상태 전이 조건부 UPDATE(가드 SQL 내장·RETURNING) ──
    def promote_views(
        self,
        view_keys: Sequence[dict[str, Any]],
        target_status: str,
        actor_name: str,
        reason: str | None = None,
        *,
        at: datetime,
    ) -> PromoteResult:
        enums.require(target_status, tuple(state_machine.FROM_STATUS), "target_status")
        actor_name = enums.require_actor_name(actor_name, "판정자 이름")
        keys = [ViewKey.from_dict(k) for k in view_keys]
        # 중복 4튜플 명시 거부("요청 뷰 수 = 배열 길이" — SQL promote_views 전체 원자 재검과 의미 동등):
        # 일괄 승인에서 중복은 전이 수 < 요청 수라 부분 승인 위험 → 전량 실패(빈 목록).
        if target_status in state_machine.BATCH_ATOMIC_TARGETS and len(set(keys)) != len(keys):
            return PromoteResult(transitioned=())
        with self._lock:
            transitioned: list[ViewKey] = []
            companions: list[ViewKey] = []
            # 전체 원자 롤백이 이력까지 되돌리는 지점 — 롤백된 승인은 일어나지 않은 일이라 이력에
            # 남으면 안 된다(PG는 서브트랜잭션이 트리거 행까지 함께 지운다). 승인 스탬프도 같은
            # 규율이다 — SQL 롤백은 UPDATE 이전 이미지를 되살리므로, 여기도 전이 전 값을 떠 둔다
            # (무조건 None으로 밀면 직전 판에서 승계된 승인 이력이 거부 한 번에 소실된다).
            ledger_mark = len(self._transitions)
            prior_stamps: dict[ViewKey, datetime | None] = {}
            if target_status == "approved":
                # **동반 전이(KO→EN 단방향)** — 요청된 번역 키의 원어 형제 중 요청에 직접 없고
                # 전이 가능한 행을 함께 승인한다(SQL promote_views와 동형). 원자성 산식에는 세지
                # 않는다 — 이미 승인·게시된 형제는 no-op이다. 호출 계약은 불변이다(어드민은 KO
                # 키만 보낸다 — 형제 탐색은 파이프라인 몫).
                for sibling_key in _companion_source_keys(keys):
                    sibling = self._views.get(sibling_key)
                    if sibling is not None and state_machine.can_transition(sibling, "approved"):
                        prior_stamps[sibling_key] = sibling.approved_at
                        self._apply_transition(sibling, "approved", actor_name, at, reason)
                        companions.append(sibling_key)
            for key in keys:
                row = self._views.get(key)
                if row is None or not state_machine.can_transition(row, target_status):
                    continue  # 불법 전이·행 부재 = 0행(거부).
                if target_status == "published" and self._active_suppression(key) is not None:
                    # 억제 중인 뷰는 게시 마킹도 받지 않는다(SQL 가드와 같은 술어). 가드 정본에 두지
                    # 않는 이유는 그 술어가 행 하나만 보는데 이 판정은 장부를 읽기 때문이다 —
                    # 억제는 뷰 행의 성질이 아니라 게시 표면의 성질이다.
                    continue
                prior_stamps[key] = row.approved_at
                self._apply_transition(row, target_status, actor_name, at, reason)
                transitioned.append(key)
            # 일괄 승인만 전체 원자: 요청 수 ≠ 전이 수 → 전체 롤백(빈 목록·동반 전이 포함).
            if target_status in state_machine.BATCH_ATOMIC_TARGETS and len(transitioned) != len(keys):
                self._rollback_transition([*transitioned, *companions], prior_stamps)
                del self._transitions[ledger_mark:]
                return PromoteResult(transitioned=())
            if target_status == "approved":
                # **동반 가드** — 요청된 번역 키마다 원어 형제가 승인 계열이어야 한다. 아니면
                # 전량 롤백 + 사유와 함께 거부한다(사람 승인이 KO 한 곳뿐이라, EN이 전이 불가인
                # 채 KO만 승인되면 원어가 미승인인 번역이 게시된다 — 해지 후 재승인이 자연 작동).
                blocked = [
                    key
                    for key in keys
                    if key.lang != _SOURCE_VIEW_LANG
                    and not self._source_sibling_approved(key)
                ]
                if blocked:
                    self._rollback_transition([*transitioned, *companions], prior_stamps)
                    del self._transitions[ledger_mark:]
                    labels = ", ".join(
                        f"{k.anime_id}:{k.boundary_n}:{k.block_type}" for k in blocked
                    )
                    msg = f"동반 승인 불가 — 원어(EN) 형제 뷰가 승인 가능 상태가 아니다: {labels}"
                    raise enums.ContractEnumError(msg)
            if target_status == "validated":
                # **동반 해제(delta 축)** — 검역의 원인은 delta라, 요청 뷰 사유의 delta와 겹치는
                # 사유를 가진 다른 draft 활성 판도 같은 가드로 함께 해제한다(0157 SQL과 동형 —
                # 반환은 요청 키만). 사유 delta 맵은 `bleed_reason_deltas`(ViewKey → delta id 튜플)
                # 주입분이다 — 미주입 픽스처는 종전 동작(요청 뷰만 해제) 그대로다.
                reason_map: dict[ViewKey, tuple[str, ...]] = getattr(
                    self, "bleed_reason_deltas", {}
                )
                released_deltas = {
                    d for k in transitioned for d in reason_map.get(k, ())
                }
                if released_deltas:
                    for sibling_key, sibling in self._views.items():
                        if sibling_key in transitioned:
                            continue
                        if not (
                            sibling.status == "draft"
                            and sibling.signal_forward_bleed
                            and sibling.gate1_passed
                            and sibling.gate2_passed
                        ):
                            continue
                        if released_deltas & set(reason_map.get(sibling_key, ())):
                            self._apply_transition(sibling, "validated", actor_name, at, reason)
            return PromoteResult(transitioned=tuple(transitioned))

    def _source_sibling_approved(self, key: ViewKey) -> bool:
        """번역 키의 원어 형제가 승인 계열(approved·published)인가 — 동반 가드 술어."""
        sibling = self._views.get(
            ViewKey(
                anime_id=key.anime_id,
                boundary_n=key.boundary_n,
                lang=_SOURCE_VIEW_LANG,
                block_type=key.block_type,
            )
        )
        return sibling is not None and sibling.status in ("approved", "published")

    def _apply_transition(
        self,
        row: MaterializedViewRow,
        target_status: str,
        actor_name: str,
        at: datetime,
        reason: str | None = None,
    ) -> None:
        """전이 부수효과 적용(가드 통과 후). 상태·감사 필드·신호 갱신·억제 장부·전이 이력 기록."""
        previous = row.status
        row.status = target_status
        if target_status == "approved":
            row.approved_at = at
        elif target_status == "published":
            row.published_at = at
            # 판 축 게시 스탬프 — 승계되지 않는 값이라 되돌리기 자격이 여기 선다. 이미 찍힌 판은
            # 최초 스탬프를 유지한다(재게시가 「언제 처음 나갔나」를 덮지 않는다).
            if row.version_published_at is None:
                row.version_published_at = at
        elif target_status == "validated":
            # 검역 해제 — 해제와 동시 전이 + 해제자 기록 + 검역 플래그 해소(승인 가드 통과 가능화).
            row.signal_forward_bleed = False
            row.released_by = actor_name
            row.released_at = at
        elif target_status == "hidden":
            # 내림의 실효는 뷰 행이 아니라 장부가 진다 — 전이와 기록이 같은 임계 구역이라, 전이한
            # 행만 장부에 오른다(SQL 계약 함수의 데이터 변경 CTE와 같은 묶음).
            self._record_suppression(row.key, actor_name, reason, at)
        # draft는 상태 전이만.
        # 원인은 target_status에서 갈린다 — 같은 함수의 다섯 갈래가 각각 다른 사건이다(특히
        # validated는 파이프라인 clean 전이와 착지 상태가 같다). 표는 SQL의 CASE와 공유한다.
        self._record_transition(
            row.key,
            version=self._active_version[row.key],
            from_status=previous,
            to_status=target_status,
            actor=actor_name,
            cause=enums.PROMOTE_TRANSITION_CAUSES[target_status],
            at=at,
            reason=reason,
        )

    def _record_suppression(
        self, key: ViewKey, actor_name: str, reason: str | None, at: datetime
    ) -> None:
        """억제 장부 기록 — 이미 억제 중이면 최초 스탬프를 유지한다.

        재물질화로 draft가 된 게시본을 다시 내리는 경로가 실재하므로 같은 뷰에 내림이 두 번 올 수
        있다. 그때 새 스탬프로 덮으면 「누가 언제 처음 내렸나」가 마지막 호출로 바뀐다.
        """
        if self._active_suppression(key) is not None:
            return
        self._suppressions.append(
            SuppressionRecord(
                key=key, suppressed_at=at, suppressed_by=actor_name, suppress_reason=reason
            )
        )

    def _active_suppression(self, key: ViewKey) -> SuppressionRecord | None:
        """그 뷰의 활성 억제 행(없으면 None). 호출자는 이미 임계 구역 안이다."""
        for record in reversed(self._suppressions):  # 최신 행이 활성일 가능성이 높다.
            if record.key == key and record.is_active:
                return record
        return None

    def _rollback_transition(
        self, keys: list[ViewKey], prior_stamps: dict[ViewKey, datetime | None]
    ) -> None:
        """전체 원자 롤백 — 이번에 전이한 뷰를 이전 상태로 되돌린다(일괄 승인 실패).

        승인 스탬프는 전이 전 값으로 **복원**한다(SQL 롤백과 동형) — None으로 밀면 직전 판에서
        승계돼 있던 승인 이력이 거부 한 번에 소실돼 두 어댑터의 관측이 갈린다(반증 확인).
        """
        for key in keys:
            row = self._views[key]
            # 'approved' 롤백 대상은 전부 validated에서 왔다(가드 from-status). 감사 필드도 되돌림.
            row.status = "validated"
            row.approved_at = prior_stamps.get(key)

    def confirm_quarantine_hold(
        self, view_keys: Sequence[dict[str, Any]], actor_name: str, *, at: datetime
    ) -> tuple[ViewKey, ...]:
        """검역 유지 확인 — 상태 전이 없음, 격리 유지 + 확인자 기록(정탐 라벨 수확)."""
        actor_name = enums.require_actor_name(actor_name, "확인자 이름")
        keys = [ViewKey.from_dict(k) for k in view_keys]
        with self._lock:
            confirmed: list[ViewKey] = []
            for key in keys:
                row = self._views.get(key)
                if row is None or not row.signal_forward_bleed:
                    continue  # 검역 뷰가 아니면 확인 대상 아님.
                row.quarantine_confirmed_by = actor_name
                row.quarantine_confirmed_at = at
                confirmed.append(key)
            return tuple(confirmed)

    def reject_views(
        self,
        view_keys: Sequence[dict[str, Any]],
        command_type: str,
        actor_name: str,
        *,
        target_key: dict[str, Any],
        correction: dict[str, Any] | None = None,
        reason: str | None = None,
        at: datetime,
        instruction: str | None = None,
    ) -> tuple[uuid.UUID, tuple[ViewKey, ...]]:
        """반려 = draft 강등 + review_command INSERT **단일 트랜잭션**(판정 유실 방지·케이스 12).

        스포일러 의심(command_type='soft_hide')은 published→hidden 즉시 전이(케이스 13).
        """
        actor_name = enums.require_actor_name(actor_name, "판정자 이름")
        keys = [ViewKey.from_dict(k) for k in view_keys]
        demote_target = "hidden" if command_type == "soft_hide" else "draft"
        with self._lock:
            demoted: list[ViewKey] = []
            for key in keys:
                row = self._views.get(key)
                if row is None or not state_machine.can_transition(row, demote_target):
                    continue
                self._apply_transition(row, demote_target, actor_name, at, reason)
                demoted.append(key)
            # 강등과 명령 적재를 한 임계 구역에서 커밋(둘 다 또는 둘 다 아님 — 판정 유실 방지).
            command_id = self._insert_command(
                command_type, target_key, correction, reason, actor_name, at, instruction
            )
            return command_id, tuple(demoted)

    # ── 쓰기 계약 ② review_command INSERT ────────────────────────────
    def enqueue_review_command(
        self,
        command_type: str,
        target_key: dict[str, Any],
        correction: dict[str, Any] | None = None,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
        instruction: str | None = None,
    ) -> uuid.UUID:
        # 시그니처 순서 = 계약 고정(행위자 필수 → keyword-only로 앞 4개 위치 보존, SQL 정합).
        with self._lock:
            return self._insert_command(
                command_type, target_key, correction, reason, actor_name, at, instruction
            )

    def _insert_command(
        self,
        command_type: str,
        target_key: dict[str, Any],
        correction: dict[str, Any] | None,
        reason: str | None,
        actor_name: str,
        at: datetime,
        instruction: str | None = None,
    ) -> uuid.UUID:
        """review_command 원본 INSERT — 형태 검증 + anime_id 해소 + 공유 명령 스토어 적재."""
        actor_name = enums.require_actor_name(actor_name, "판정자 이름")
        enums.require(command_type, enums.COMMAND_TYPES, "command_type")
        if command_type in enums.IDENTITY_COMMAND_FAMILIES:
            enums.validate_identity_reason(reason)
        enums.validate_target_key(command_type, target_key)
        # correction 규칙이 target_key 형태에 달린 유형(song_link_confirm)이 있어 형태를 함께 넘긴다.
        enums.validate_correction(command_type, correction, target_key)
        clean_instruction = enums.validate_instruction(command_type, instruction)
        anime_id = self._resolve_anime_id(command_type, target_key)
        if command_type in enums.IDENTITY_COMMAND_FAMILIES:
            # 대상 상태(순환·가면↔본명·대표 여부·출연 목록 행)는 SQL 적재 함수만 본다 — 이 기판엔 레지스트리가
            # 없다. 같은 대상·같은 계열의 대기 결정은 명령 장부만으로 판정되므로 여기서도 막는다(PRD SD-9).
            self._refuse_pending_identity(command_type, target_key, anime_id)
        command_id = self._id_gen()
        self._command_audit[command_id] = {
            "actor_name": actor_name,
            "reason": reason,
            "created_at": at,
            # 수정 전 값 스냅샷 — 적재 시점 포착·감사 전용(소화는 여전히 correction만 읽는다).
            "prior": self._prior_snapshot(command_type, target_key, anime_id),
        }
        if self._job_store is not None:
            from orchestration.store import ReviewCommand

            self._job_store.put_command(  # type: ignore[attr-defined]
                ReviewCommand(
                    command_id=command_id,
                    anime_id=anime_id,
                    command_type=command_type,
                    target_key=dict(target_key),
                    correction=dict(correction) if correction is not None else None,
                    instruction=clean_instruction,
                    created_at=at,
                )
            )
        return command_id

    def _prior_snapshot(
        self, command_type: str, target_key: dict[str, Any], anime_id: int
    ) -> dict[str, Any] | None:
        """적재 시점의 「지금 값」(SQL 계약 함수의 스냅샷과 같은 원천·같은 형태).

        대상 행이 없으면 None이다(위장 금지 — 「없었다」를 빈 객체로 적으면 조회 실패와 구분되지
        않는다). 값 교정이 아닌 명령(재생성·재번역·내림·해제·부재 확정)도 None이다.

        `delta_correct`는 None이다: 「어느 사실인가」의 해소가 fold 규칙(경계 이하 최신 회차·fold 키
        생존)을 요구하는데 그 정본은 물질화 슬라이스라, 여기서 다시 쓰면 스냅샷이 어드민이 고친
        사실과 다른 사실을 가리킬 수 있다.
        """
        if command_type == "glossary_correct":
            row = self._glossary.get((str(target_key["entity_id"]), str(target_key["lang"])))
            if row is None:
                return None
            return {
                "display_ko": row.display_ko,
                "match_stage": row.match_stage,
                "provenance": row.provenance,
            }
        if command_type == "mapping_correct":
            source = str(target_key["source"])
            source_key = f"{target_key['entry']}{_SUBTITLE_KEY_SEP}{target_key['file']}"
            mapped = self._source_mapping_of(anime_id, source, source_key)
            if mapped is not None:
                return mapped
            issue = self._mapping.get(
                (anime_id, source, str(target_key["entry"]), str(target_key["file"]))
            )
            if issue is None:
                return None
            # 아직 아무 통산도 안 붙은 검수 대상 — 그 사실 자체가 전 값이다(못 붙였음).
            return {"episode_ordinal": None, "is_resolved": issue.is_resolved}
        if command_type == "source_mapping_correct":
            return self._source_mapping_of(
                anime_id, str(target_key["source"]), str(target_key["source_key"])
            )
        if command_type in ("enrich_promote", "enrich_reject"):
            cand = self._enrichment.get(_as_uuid(target_key["candidate_id"]))
            return None if cand is None else {"state": cand.status}
        if command_type in ("song_link_confirm", "song_link_reject"):
            return self._link_prior(target_key)
        return None

    def _source_mapping_of(
        self, anime_id: int, source: str, source_key: str
    ) -> dict[str, Any] | None:
        """소스 매핑 1행의 현재 통산·교정 채널(생산자 스토어 미배선이면 None).

        `provenance` 키가 나르는 값은 **교정 채널**(auto|manual)이다 — SQL 쪽 같은 이름의 컬럼과 같은
        축이다(생산자 모델에서는 `correction_channel`이 그 자리이고 `provenance`는 소스·리비전이다).
        """
        if self._source_mapping_source is None:
            return None
        for row in self._source_mapping_source.get_source_mappings(anime_id):
            if row.source == source and row.source_key == source_key:
                return {
                    "episode_ordinal": row.episode_ordinal,
                    "provenance": row.correction_channel,
                }
        return None

    def _link_prior(self, target_key: dict[str, Any]) -> dict[str, Any] | None:
        """링크 명령의 전 값 — 후보 승인·기각은 그 행, 수기 신규는 그 곡·플랫폼에 서 있던 행."""
        if self._link_source is None:
            return None
        if "link_id" in target_key:
            link = self._link_source.get_link(_as_uuid(target_key["link_id"]))
            return None if link is None else _link_snapshot(link)
        rows = [
            link
            for link in self._link_source.links(int(target_key["anime_id"]))
            if link.song_key == str(target_key["song_key"])
            and _enum_value(link.platform) == str(target_key["platform"])
        ]
        return _link_snapshot(rows[-1]) if rows else None

    def _resolve_anime_id(self, command_type: str, target_key: dict[str, Any]) -> int:
        """target_key에서 anime_id 해소(enqueue 시그니처에 anime_id 파라미터 없음 — 계약 시그니처에서 역산).

        4튜플·mapping_correct·수기 링크 = target_key에 anime_id 존재. glossary_correct = glossary 행
        조회. enrich_* = enrichment 행 조회. 링크 `{link_id}` = song_link 행 조회.
        조회 실패 = ContractEnumError(무효 대상 명령 거부).
        """
        if "anime_id" in target_key:
            return int(target_key["anime_id"])
        if command_type in enums.IDENTITY_COMMAND_FAMILIES:
            return int(str(target_key["entity_id"]).split(":", 1)[0])  # 형태 검사가 숫자를 보장한다
        if command_type in ("song_link_confirm", "song_link_reject"):
            return self._resolve_link_anime_id(command_type, target_key)
        if command_type == "glossary_correct":
            gl = self._glossary.get((str(target_key["entity_id"]), str(target_key["lang"])))
            if gl is None:
                msg = f"glossary_correct 대상 부재: {target_key}"
                raise enums.ContractEnumError(msg)
            return gl.anime_id
        if command_type in ("enrich_promote", "enrich_reject"):
            cand = self._enrichment.get(_as_uuid(target_key["candidate_id"]))
            if cand is None:
                msg = f"{command_type} 대상 후보 부재: {target_key}"
                raise enums.ContractEnumError(msg)
            return cand.anime_id
        msg = f"anime_id 해소 불가: {command_type} {target_key}"
        raise enums.ContractEnumError(msg)

    def _refuse_pending_identity(
        self, command_type: str, target_key: dict[str, Any], anime_id: int
    ) -> None:
        if self._job_store is None:
            return
        family = enums.IDENTITY_COMMAND_FAMILIES[command_type]
        target = enums.identity_target(command_type, target_key)
        for command in self._job_store.unfulfilled_commands(  # type: ignore[attr-defined]
            anime_id, scope=None, types=family
        ):
            if enums.identity_target(command.command_type, command.target_key or {}) == target:
                msg = f"{enums.IDENTITY_PENDING_PREFIX} {command.command_id}"
                raise enums.ContractEnumError(msg)

    def command_audit(self, command_id: uuid.UUID) -> dict[str, Any] | None:
        """enqueue 감사 필드(actor_name·reason·created_at) 조회(테스트 검증용)."""
        with self._lock:
            return self._command_audit.get(command_id)

    # ── 적재 취소(미소화 한정 — SQL 조건부 갱신과 같은 판정) ────────────
    def cancel_review_command(
        self,
        command_id: uuid.UUID,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """미소화 명령의 적재 취소 — 대상 부재·소화분은 명시 거부, 재취소는 멱등 성공.

        거부 갈래를 사유별로 갈라 던진다: 하나로 뭉치면 운영자는 「명령 번호를 잘못 적었나, 늦었나」를
        구분할 수 없고, 늦은 경우에 필요한 다음 행동(역방향 명령 적재)이 안내되지 않는다.
        """
        actor_name = enums.require_actor_name(actor_name, "취소자 이름")
        if self._job_store is None:
            msg = "명령 취소 불가 — review_command 표면 미배선"
            raise enums.ContractEnumError(msg)
        with self._lock:
            command = self._job_store.get_command(command_id)  # type: ignore[attr-defined]
            if command is None:
                msg = f"취소 대상 명령이 없다: {command_id}"
                raise enums.ContractEnumError(msg)
            if command.command_type in enums.IDENTITY_COMMAND_FAMILIES:
                # 등장인물 결정은 취소에도 사유가 필수고, 반영된 결정의 회수는 반대 결정이다(SQL 0215와
                # 같은 판정).
                if command.fulfilled:
                    msg = (
                        f"{enums.IDENTITY_REJECT_PREFIX} 이미 반영된 결정은 취소할 수 없다 — 반대 결정"
                        f"(풀기 · 지정 해제 · 공개 회차 해제 · 나누기 해제)을 내린다: {command_id}"
                    )
                    raise enums.ContractEnumError(msg)
                if not command.canceled:
                    reason = enums.validate_identity_reason(reason)
            if command.fulfilled:
                msg = (
                    "이미 소화된 명령은 취소 대상이 아니다(회수는 역방향 명령 적재로 한다): "
                    f"{command_id}"
                )
                raise enums.ContractEnumError(msg)
            if command.canceled:
                return True  # 이미 취소 상태 — 최초 스탬프 유지(멱등).
            self._job_store.put_command(replace(command, canceled=True))  # type: ignore[attr-defined]
            self._cancel_audit[command_id] = {
                "actor_name": actor_name,
                "reason": reason,
                "canceled_at": at,
            }
            return True

    def cancel_audit(self, command_id: uuid.UUID) -> dict[str, Any] | None:
        """취소 감사 필드(actor_name·reason·canceled_at) 조회(`command_audit`와 같은 계보)."""
        with self._lock:
            return self._cancel_audit.get(command_id)

    # ── 잡 취소 요청(비종단 한정 — 상태 전이가 아니라 스탬프) ───────────
    def request_job_cancel(
        self,
        job_id: uuid.UUID,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """잡 취소 요청 — 대상 부재·종단 잡은 명시 거부, 재요청은 멱등 성공.

        거부 갈래를 갈라 던지는 이유는 운영자가 「잡 번호를 잘못 적었나, 늦었나」를 구분해야 다음
        행동이 갈리기 때문이다(늦었으면 취소가 아니라 결과를 되돌리는 일이 남는다).
        """
        actor_name = enums.require_actor_name(actor_name, "취소 요청자 이름")
        if self._job_store is None:
            msg = "잡 취소 요청 불가 — pipeline_job 표면 미배선"
            raise enums.ContractEnumError(msg)
        with self._lock:
            record = self._job_store.get_job(job_id)
            if record is None:
                msg = f"취소 요청 대상 잡이 없다: {job_id}"
                raise enums.ContractEnumError(msg)
            if is_terminal(record.status):
                msg = f"종단 잡은 취소 대상이 아니다(이미 {record.status.value}로 끝났다): {job_id}"
                raise enums.ContractEnumError(msg)
            # 조건부 스탬프가 최후 판정이다 — 위 조회와 이 갱신 사이에 러너의 종단 전이가 끼는 창이
            # 실재하고, 재요청(0행)은 「이미 요청 상태」라 성공으로 접힌다.
            self._job_store.request_cancel(  # type: ignore[attr-defined]
                job_id,
                CancelRequest(requested_at=at, requested_by=actor_name, reason=reason),
            )
            return True

    # ── 게시 억제 장부(내림의 영속·해제) ──────────────────────────────
    def suppressed_views(self, anime_id: int) -> tuple[ViewKey, ...]:
        """그 작품의 억제 중인 뷰 키(해제분 제외). 정렬은 큐 표면과 같은 축."""
        with self._lock:
            keys = [
                r.key for r in self._suppressions if r.is_active and r.key.anime_id == anime_id
            ]
        return tuple(sorted(keys, key=lambda k: (k.boundary_n, k.lang, k.block_type)))

    def is_view_suppressed(self, view_key: dict[str, Any]) -> bool:
        """이 뷰가 억제 중인가 — 게시 직전 대조."""
        key = ViewKey.from_dict(view_key)
        with self._lock:
            return self._active_suppression(key) is not None

    def release_suppression(
        self, view_key: dict[str, Any], actor_name: str, reason: str | None = None, *, at: datetime
    ) -> tuple[uuid.UUID, bool]:
        """억제 해제 + 해제 명령 적재를 한 임계 구역에서 커밋(둘 다 또는 둘 다 아님).

        억제 중이 아니면 해제 여부는 False다 — 그래도 명령은 남는다(판단 기록).

        형태 검증을 키를 풀기 **전에** 한 번 거치는 이유는 거부 형태를 어댑터 간에 맞추기 위해서다:
        키가 빠진 입력에 한쪽은 `KeyError`, 다른 쪽은 `ContractEnumError`가 나면 소비자가 어댑터를
        갈아 끼울 때 예외 처리를 다시 써야 한다(다른 쓰기 계약과 같은 관례).
        """
        actor_name = enums.require_actor_name(actor_name, "해제자 이름")
        enums.validate_target_key("soft_hide_release", view_key)
        key = ViewKey.from_dict(view_key)
        with self._lock:
            record = self._active_suppression(key)
            if record is not None:
                record.released_at = at
                record.released_by = actor_name
                record.release_reason = reason
            command_id = self._insert_command(
                "soft_hide_release", key.as_dict(), None, reason, actor_name, at
            )
            return command_id, record is not None

    def suppression_log(self, anime_id: int) -> tuple[SuppressionRecord, ...]:
        """억제 이력 전량(해제분 포함) 조회 — 감사 축 검증용(`command_audit`와 같은 계보)."""
        with self._lock:
            return tuple(r for r in self._suppressions if r.key.anime_id == anime_id)

    # ── 뷰 판(버전) 축 — 보관과 되돌리기 ──────────────────────────────
    def view_versions(self, anime_id: int) -> list[ViewVersionRow]:
        """그 작품의 뷰 판 전량(뷰별 번호순). 지나간 판도 전부 — 그것이 이 표면의 존재 이유다."""
        with self._lock:
            rows: list[ViewVersionRow] = []
            for key, history in self._view_history.items():
                if key.anime_id != anime_id:
                    continue
                active = self._active_version.get(key, len(history))
                for version, row in enumerate(history, start=1):
                    log = self._last_rollback_to(key, version)
                    rows.append(
                        ViewVersionRow(
                            anime_id=key.anime_id,
                            boundary_n=key.boundary_n,
                            lang=key.lang,
                            block_type=key.block_type,
                            version=version,
                            is_active=version == active,
                            status=row.status,
                            input_hash=row.input_hash,
                            generated_trace_id=row.generated_trace_id,
                            created_at=row.created_at,
                            approved_at=row.approved_at,
                            published_at=row.published_at,
                            version_published_at=row.version_published_at,
                            rolled_back_at=None if log is None else log.rolled_back_at,
                            rolled_back_by=None if log is None else log.actor_name,
                            rollback_reason=None if log is None else log.reason,
                            payload=row.payload,
                            admin_edited=row.admin_edited,
                        )
                    )
            return sorted(rows, key=lambda r: (r.boundary_n, r.lang, r.block_type, r.version))

    def _last_rollback_to(self, key: ViewKey, version: int) -> RollbackRecord | None:
        """이 판으로 되돌린 마지막 기록(없으면 None). 호출자는 이미 임계 구역 안이다."""
        for record in reversed(self._rollbacks):
            if record.key == key and record.to_version == version:
                return record
        return None

    def rollback_view(
        self,
        view_key: dict[str, Any],
        target_version: int,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """되돌리기 — 포인터를 지정한 판으로 옮기고 그 판을 즉시 게시본으로 만든다(재승인 없음).

        거부 갈래를 사유별로 갈라 던진다(SQL 계약 함수와 같은 문면): 대상 뷰 부재 / 판 부재 /
        이미 활성 / 게시 이력 없음. 새 판은 지우지 않는다 — 되돌리기는 포인터 이동이지 파기가 아니다.
        """
        actor_name = enums.require_actor_name(actor_name, "되돌린 사람 이름")
        enums.validate_view_key(view_key, "rollback_view")
        if not isinstance(target_version, int) or isinstance(target_version, bool) or target_version < 1:
            msg = f"rollback_view 대상 판 번호는 1 이상의 정수다: {target_version!r}"
            raise enums.ContractEnumError(msg)
        key = ViewKey.from_dict(view_key)
        with self._lock:
            history = self._view_history.get(key)
            if not history:
                msg = f"되돌릴 뷰가 없다(산출된 적 없는 뷰): {view_key}"
                raise enums.ContractEnumError(msg)
            current = self._active_version[key]
            if current == target_version:
                msg = f"이미 활성인 판으로는 되돌릴 수 없다(판 {target_version} — 바뀌는 것이 없다)"
                raise enums.ContractEnumError(msg)
            if self._active_suppression(key) is not None:
                # 되돌리기는 그 즉시 게시 마킹이다 — 억제 중에 통과시키면 장부는 「내려짐」인데
                # 행은 published가 된다(내림 마킹이 억제 대조를 받는 것과 같은 자리).
                msg = f"억제 중인 뷰는 되돌릴 수 없다(먼저 억제를 해제한다): {view_key}"
                raise enums.ContractEnumError(msg)
            if target_version > len(history):
                msg = f"그런 판이 없다: {view_key} 판 {target_version}"
                raise enums.ContractEnumError(msg)
            target = history[target_version - 1]
            if target.version_published_at is None:
                msg = (
                    f"게시를 거친 적 없는 판으로는 되돌릴 수 없다(판 {target_version} — 되돌리기는 "
                    "그 즉시 게시본이 되므로 승인 절차를 우회하게 된다)"
                )
                raise enums.ContractEnumError(msg)
            previous = target.status
            target.status = "published"
            self._active_version[key] = target_version
            self._views[key] = target
            # 상태 델타가 0이어도 적는다(되돌아간 판은 대개 이미 published다) — 사건은 상태가
            # 아니라 **지금 나가는 것이 이 판으로 바뀌었다**는 사실이다. 델타만 보면 되돌리기가
            # 통째로 이력에서 빠진다(PG 포착 트리거가 이 원인 하나만 델타 없이 적는 이유).
            self._record_transition(
                key,
                version=target_version,
                from_status=previous,
                to_status="published",
                actor=actor_name,
                cause="rollback",
                at=at,
                reason=reason,
            )
            self._rollbacks.append(
                RollbackRecord(
                    key=key,
                    from_version=current,
                    to_version=target_version,
                    rolled_back_at=at,
                    actor_name=actor_name,
                    reason=reason,
                )
            )
            return True

    def select_view_version(
        self,
        view_key: dict[str, Any],
        target_version: int,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """검수 대상 판 선택 — 포인터를 고른 판으로 옮기고 **어느 판의 상태도 바꾸지 않는다**.

        되돌리기와 같은 포인터를 움직이지만 성격이 다르다: 그쪽은 나갔던 게시본으로의 즉시 복귀라
        대상이 좁고 착지가 `published`고, 이쪽은 아직 나가지 않은 판들 사이의 비교·선택이라 고른
        판의 검수 상태가 그대로 유효해진다. 거부 갈래는 SQL 계약 함수와 같은 문면이다.
        """
        actor_name = enums.require_actor_name(actor_name, "판을 고른 사람 이름")
        enums.validate_view_key(view_key, "select_view_version")
        if not isinstance(target_version, int) or isinstance(target_version, bool) or target_version < 1:
            msg = f"select_view_version 대상 판 번호는 1 이상의 정수다: {target_version!r}"
            raise enums.ContractEnumError(msg)
        key = ViewKey.from_dict(view_key)
        with self._lock:
            history = self._view_history.get(key)
            if not history:
                msg = f"판을 고를 뷰가 없다(산출된 적 없는 뷰): {view_key}"
                raise enums.ContractEnumError(msg)
            current = self._active_version[key]
            if current == target_version:
                msg = f"이미 활성인 판은 고를 수 없다(판 {target_version} — 바뀌는 것이 없다)"
                raise enums.ContractEnumError(msg)
            if self._active_suppression(key) is not None:
                # 억제는 「지금 나가면 안 된다」는 명시 판정이다 — 그 아래에서 포인터를 옮기면
                # 해제 시점에 무엇이 나갈지가 어드민 모르게 달라진다.
                msg = f"억제 중인 뷰는 판을 고를 수 없다(먼저 억제를 해제한다): {view_key}"
                raise enums.ContractEnumError(msg)
            if history[current - 1].status == "published":
                # 게시 상한·승격 큐가 활성 판만 세므로, 게시 중인 판에서 포인터를 떼면 사용자에게
                # 열려 있던 회차가 검수 화면의 비교 조작 하나로 닫힌다.
                msg = (
                    f"게시 중인 뷰는 판을 고를 수 없다(판 {current}이 나가는 중 — 되돌리기·내림 "
                    f"경로로 간다): {view_key}"
                )
                raise enums.ContractEnumError(msg)
            if target_version > len(history):
                msg = f"그런 판이 없다: {view_key} 판 {target_version}"
                raise enums.ContractEnumError(msg)
            target = history[target_version - 1]
            self._active_version[key] = target_version
            self._views[key] = target
            # 상태 델타가 0이다(선택은 상태를 만들지 않는다) — 사건은 「지금 유효한 판이 이 판으로
            # 바뀌었다」는 사실이라, 델타만 보면 선택이 통째로 이력에서 빠진다(PG 포착 트리거가
            # 되돌리기와 이 원인 둘만 델타 없이 적는 이유).
            self._record_transition(
                key,
                version=target_version,
                from_status=target.status,
                to_status=target.status,
                actor=actor_name,
                cause="select",
                at=at,
                reason=reason,
            )
            return True

    def rollback_log(self, anime_id: int) -> tuple[RollbackRecord, ...]:
        """되돌림 이력 전량 조회 — 감사 축 검증용(`suppression_log`와 같은 계보)."""
        with self._lock:
            return tuple(r for r in self._rollbacks if r.key.anime_id == anime_id)

    # ── 승인 승계 판정 ───────────────────────────────────────────────
    def apply_succession(
        self, view_key: dict[str, Any], succession_input: SuccessionInput, *, at: datetime
    ) -> SuccessionDecision:
        key = ViewKey.from_dict(view_key)
        decision = judge_succession(succession_input)
        with self._lock:
            row = self._views.get(key)
            if row is None or decision.outcome is SuccessionOutcome.NOT_APPLICABLE:
                return decision
            previous = row.status
            row.status = decision.result_status
            if previous != decision.result_status:
                # 판정이 상태를 옮겼을 때만 사건이다 — 같은 상태로의 재적용은 이력에 볼 것이 없다
                # (PG 트리거의 `IS DISTINCT FROM` 술어와 같은 규칙).
                self._record_transition(
                    key,
                    version=self._active_version[key],
                    from_status=previous,
                    to_status=decision.result_status,
                    actor=enums.PIPELINE_ACTOR,
                    cause="succession",
                    at=at,
                )
            row.is_succession = decision.outcome is SuccessionOutcome.SUCCEED
            # 기계 승계(원천 상태 유래) 표식 — PG 어댑터의 succession_from_source와 동형(raw 전용).
            row.succession_from_source = (
                decision.outcome is SuccessionOutcome.SUCCEED and decision.from_source
            )
            if decision.outcome is SuccessionOutcome.SUCCEED:
                # 자동 승계 — 재승인 없이 게시 승격 대상(approved_at 갱신 → v_promotion_queue).
                row.approved_at = at
            return decision

    # ── 읽기 뷰 ─────────────────────────────────────────────────
    def review_queue(
        self, anime_id: int, *, status: str | None = None, signals_only: bool = False
    ) -> list[ReviewQueueRow]:
        quality = self._quality_by_content(anime_id)
        pending = self._rebuild_pending_at(anime_id)
        with self._lock:
            rows: list[ReviewQueueRow] = []
            for row in self._views.values():
                if row.key.anime_id != anime_id:
                    continue
                if status is not None and row.status != status:
                    continue
                judged = (
                    quality.get(view_content_id(row.key, row.prose_input_hash))
                    if row.prose_input_hash
                    else None
                )
                queue_row = ReviewQueueRow(
                    anime_id=row.key.anime_id,
                    boundary_n=row.key.boundary_n,
                    lang=row.key.lang,
                    block_type=row.key.block_type,
                    status=row.status,
                    signal_forward_bleed=row.signal_forward_bleed,
                    signal_harness=row.signal_harness,
                    signal_enriched_auto=row.signal_enriched_auto,
                    signal_name_auto=row.signal_name_auto,
                    signal_masking_fallback=row.signal_masking_fallback,
                    signal_isolation=row.signal_isolation,
                    payload_preview=dict(row.payload),
                    mask_token_count=row.mask_token_count,
                    masked_surfaces=tuple(row.masked_surfaces),
                    released_by=row.released_by,
                    released_at=row.released_at,
                    quarantine_confirmed_by=row.quarantine_confirmed_by,
                    quarantine_confirmed_at=row.quarantine_confirmed_at,
                    # 판정·정지 사유의 원천은 뷰 행의 스탬프다(조인 아님) — 형태가 갈려도 판정
                    # 유무는 산다. 조인이 나르는 것은 지적 목록뿐이고, 「판정은 있는데 지적은
                    # 없는」 행은 정상 상태다(옛 세대 해시·기록부 지연). 무판정(judge_unavailable)
                    # 은 판정이 아니라 None이다 — 인프라 장애를 품질 불합격으로 읽지 않는다.
                    quality_decision=(
                        None
                        if row.harness_stop_reason in ("", "judge_unavailable")
                        else ("pass" if row.harness_stop_reason == "pass" else "fail")
                    ),
                    quality_stop_reason=row.harness_stop_reason or None,
                    quality_findings=(
                        () if judged is None else tuple(judged.findings_json())
                    ),
                    generated_trace_id=row.generated_trace_id,
                    payload_len=payload_len(row.payload),
                    version=self._active_version.get(row.key, 1),
                    admin_edited=row.admin_edited,
                    rebuild_pending=row.key in pending,
                    rebuild_pending_at=pending.get(row.key),
                )
                if signals_only and queue_row.is_clean():
                    continue  # 위험 신호 필터 뷰(신호 붙은 뷰만).
                rows.append(queue_row)
            return sorted(rows, key=_review_sort_key)  # 정렬: 회차.

    def _rebuild_pending_at(self, anime_id: int) -> dict[ViewKey, Any]:
        """뷰 키 → 다시 만들어질 뷰 기록 시각(계약 뷰의 4튜플 조인과 같은 결합)."""
        if self._rebuild_pending_source is None:
            return {}
        return {
            ViewKey(r.key.anime_id, r.key.boundary_n, r.key.lang, r.key.block_type): r.recorded_at
            for r in self._rebuild_pending_source.rebuild_pending(anime_id)
        }

    def _quality_by_content(self, anime_id: int) -> dict[str, Any]:
        """`view_content_id`(뷰 키#프로즈 해시) → 그 내용의 **최신** 뷰층 판정.

        결합 키는 기록 측과 같은 조립 함수(`harness.quality_review.view_content_id`)다 — PG 계약
        뷰의 LATERAL 조인과 같은 결합이며, 맨 프로즈 해시로 붙이면 기록 형태와 갈려 상시 미스다
        (실측 — 반년간 화면 전량 미채점).

        루브릭이 갱신되면 같은 내용에 판정이 여러 개 선다 — 옛 루브릭 결과가 화면에 남으면 검수자가
        이미 무효화된 지적을 본다. 시각이 없는 기록(결정적 기판에서 시계를 안 주입한 경우)은 기록 순서를
        시간 축으로 삼는다(기록부가 재채점을 제자리에 덮으므로 뒤가 최신이다).
        """
        if self._quality_source is None:
            return {}
        latest: dict[str, Any] = {}
        for record in self._quality_source.records_for(anime_id):
            if record.layer != "view" or not record.target_content_id:
                continue
            seen = latest.get(record.target_content_id)
            # 기본은 기록 순서(뒤가 최신 — 기록부가 재채점을 말미로 옮긴다)이고, 양쪽에 시각이
            # 있을 때만 시각이 이긴다. 시각 없는 기록이 유시각 기록을 절대 못 이기는 규칙은
            # PG(재채점마다 now() 갱신 — 항상 벽시계 최신)와 갈려, 무시각 재채점 뒤 옛 루브릭
            # 지적이 화면에 남았다.
            if (
                seen is None
                or record.created_at is None
                or seen.created_at is None
                or record.created_at >= seen.created_at
            ):
                latest[record.target_content_id] = record
        return latest

    def promotion_queue(self, anime_id: int | None = None) -> list[PromotionQueueRow]:
        withdrawn = self._withdrawn_anime_ids(anime_id)
        with self._lock:
            rows: list[PromotionQueueRow] = []
            for row in self._views.values():
                if anime_id is not None and row.key.anime_id != anime_id:
                    continue
                if row.key.anime_id in withdrawn:
                    # 철회된 작품은 뷰 상태와 무관하게 승격 대상이 아니다. 이 술어가 없으면 철회가
                    # 지운 게시본을 다음 워커 한 바퀴가 그대로 다시 올린다(철회 시점에 approved로
                    # 남아 있던 뷰가 큐에 그대로 있다 — 억제가 큐 술어로 재게시를 막은 것과 같은 자리).
                    continue
                # approved(및 승계 대기) + 격리 마커 없음(케이스 14 배제). approved_at 필수.
                if row.status != "approved" or row.is_isolated() or row.approved_at is None:
                    continue
                if self._active_suppression(row.key) is not None:
                    # 억제 중인 뷰는 승격 대상이 아니다 — 재물질화·재승인이 몇 번 돌아도 이 술어가
                    # 큐 입구에서 걸러 게시본이 도로 올라가지 않는다(승계 자동 승인분도 같은 큐다).
                    continue
                rows.append(
                    PromotionQueueRow(
                        anime_id=row.key.anime_id,
                        boundary_n=row.key.boundary_n,
                        lang=row.key.lang,
                        block_type=row.key.block_type,
                        payload=row.payload,  # 무변환 복사(같은 참조 — PutItem이 그대로 나른다).
                        input_hash=row.input_hash,
                        approved_at=row.approved_at,
                        is_succession=row.is_succession,
                    )
                )
            return sorted(rows, key=_promo_sort_key)

    def glossary_entries(self, anime_id: int) -> list[GlossaryEntryRow]:
        """v_glossary — 그 작품의 등재 전체. 유래로 거르지 않는다(그것은 검수 표시의 재료다)."""
        conflicts = self._canon_conflicts(anime_id)
        with self._lock:
            rows = [
                GlossaryEntryRow(
                    entity_id=g.entity_id,
                    anime_id=g.anime_id,
                    surface_en=g.surface_en,
                    display_ko=g.display_ko,
                    is_person=g.is_person,
                    provenance=g.provenance,
                    match_stage=g.match_stage,
                    exposure_count=g.exposure_count,
                    # 검수 표시 트리거는 둘이다: 유래가 자동 산출이거나, 그 표기가 다른 정본과
                    # 어긋났거나. 후자는 사람이 등재한 표기에도 생긴다.
                    needs_review=(
                        g.provenance == "llm-generated" or (g.display_ko or "") in conflicts
                    ),
                    first_appearance_ordinal=g.first_appearance_ordinal,
                    canon_conflict=conflicts.get(g.display_ko or ""),
                    # 철회분도 모수에 남는다(0121) — 무엇을 물렀는지 안 보이면 재등재 판단이 서지
                    # 않는다. 갈래는 산출 불리언이 답한다(화면이 스탬프를 조합해 재판정하지 않게).
                    is_withdrawn=g.withdrawn_at is not None,
                    withdrawn_at=g.withdrawn_at,
                    withdrawn_by=g.withdrawn_by,
                    withdraw_reason=g.withdraw_reason,
                )
                for g in self._glossary.values()
                if g.anime_id == anime_id
            ]
            # 정렬: exposure_count DESC. 동률은 entity_id로 안정 정렬(v_glossary엔 lang 컬럼 없음).
            return sorted(rows, key=lambda r: (-r.exposure_count, r.entity_id))

    def _canon_conflicts(self, anime_id: int) -> dict[str, str]:
        """그 작품에서 관측된 등재 모순 (정본 → 수렴본). PG 경로의 JSONB 조인과 같은 결합.

        관측은 뷰마다 기록되지만 값은 등재 집합만 보고 나오므로 뷰 전체에서 같다 — 한 건이 전부를
        말한다(PG 뷰가 `LIMIT 1`로 고르는 것과 같은 이유).
        """
        if self._reason_source is None:
            return {}
        with self._lock:
            keys = [key for key in self._views if key.anime_id == anime_id]
        found: dict[str, str] = {}
        for key in keys:
            for reason in self._reason_source.reasons_for(key):
                if reason.kind != "canon":
                    continue
                for pair in reason.detail.get("conflicts", ()):
                    found.setdefault(str(pair["canon"]), str(pair["converged"]))
        return found

    def canon_review_queue(self, anime_id: int) -> list[CanonReviewRow]:
        if self._reason_source is None:
            return []  # 미배선 = 관측 표면 미제공(빈 목록) — 관측 0건과 같은 모양이다.
        with self._lock:
            views = [(key, row.status) for key, row in self._views.items() if key.anime_id == anime_id]
        rows: list[CanonReviewRow] = []
        for key, status in views:
            for reason in self._reason_source.reasons_for(key):
                if reason.kind != "canon":
                    continue
                detail = reason.detail
                rows.append(
                    CanonReviewRow(
                        anime_id=key.anime_id,
                        boundary_n=key.boundary_n,
                        lang=key.lang,
                        block_type=key.block_type,
                        status=status,
                        canon_reason_code=reason.code,
                        canon_misses=list(detail.get("misses", ())),
                        canon_ambiguous=list(detail.get("ambiguous", ())),
                        canon_style_endings=list(detail.get("style_endings", ())),
                        canon_conflicts=list(detail.get("conflicts", ())),
                        canon_lines=list(detail.get("lines", ())),
                    )
                )
        # 정렬: 회차 → 블록 → 언어(PG 뷰와 같은 축).
        return sorted(rows, key=lambda r: (r.boundary_n, r.block_type, r.lang))

    def enrichment_queue(self, anime_id: int) -> list[EnrichmentQueueRow]:
        """v_enrichment_queue — 미통과 후보 + 승격·반려를 판단할 내용.

        내용 축은 후보 행에서 그대로 꺼낸다(SQL이 `delta_payload`를 풀어 싣는 것과 같은 형태).
        회차 제목만 다른 표에서 온다 — 생산자 스토어의 회차 메타를 읽고, 미배선·미확보는 None이다
        (SQL도 조인이 비면 NULL이다 — 없는 제목을 빈 문자열로 지어내면 화면이 「제목 없음」을 그린다).
        """
        with self._lock:
            rows: list[EnrichmentQueueRow] = []
            for c in self._enrichment.values():
                if c.anime_id != anime_id or c.status != "pending_human":
                    continue  # 미통과·비차단 사람 큐만(auto_promoted·rejected 제외).
                payload = dict(c.delta_payload)
                queue_row = EnrichmentQueueRow(
                    candidate_id=c.candidate_id,
                    anime_id=c.anime_id,
                    episode_n=c.episode_n,
                    block_type=c.block_type,
                    confidence_score=c.confidence_score,
                    condition_line_cite=c.condition_line_cite,
                    condition_confidence=c.condition_confidence,
                    condition_no_forward_bleed=c.condition_no_forward_bleed,
                    condition_harness=c.condition_harness,
                    condition_no_new_entity=c.condition_no_new_entity,
                    candidate_content=str(payload.get("content", "")),
                    candidate_payload=payload,
                    citation_lines=[int(line) for line in c.line_anchors],
                    entity_refs=[str(ref) for ref in payload.get("entity_refs", ())],
                    threshold_t=c.t_snapshot,
                    harness_stop_reason=c.harness_stop_reason,
                    harness_findings=[dict(f) for f in c.harness_findings],
                    target_label=self._episode_label(anime_id, c.episode_n),
                )
                rows.append(queue_row)
            return sorted(rows, key=lambda r: str(r.candidate_id))

    def _episode_label(self, anime_id: int, episode_ordinal: int) -> str | None:
        """대상 회차의 사람-읽기 제목(KO 우선·EN 차선). 회차 메타가 없으면 None."""
        if self._meta_source is None:
            return None
        for episode in self._meta_source.get_anime_meta_episodes(anime_id):
            if episode.episode_ordinal != episode_ordinal:
                continue
            return getattr(episode, "episode_title_ko", None) or getattr(
                episode, "episode_title_en", None
            )
        return None

    def source_mappings(self, anime_id: int) -> list[SourceMappingRow]:
        """v_source_mapping — 소스 매핑 **상태 전체**. 붙었는지 여부는 통산 값의 유무가 이미 말한다.

        판정을 여기서 다시 하지 않는다(자막 통합 표면과 같은 규율): 붙었는지는 `episode_ordinal`이,
        누가 붙였는지는 교정 채널이 생산자 스토어 행에 이미 적혀 있다. 자막 축은 키 형태·확정 명령이
        달라 자기 표면이 전량을 싣는다 — 여기 실으면 같은 행이 두 표면에 뜬다.
        """
        if self._source_mapping_source is None:
            return []
        rows = [
            SourceMappingRow(
                anime_id=m.anime_id,
                source=m.source,
                source_key=m.source_key,
                episode_ordinal=m.episode_ordinal,
                mapping_state=(
                    enums.MAPPING_STATES[1] if m.episode_ordinal is None else enums.MAPPING_STATES[0]
                ),
                # 미해소 행의 교정 채널은 없다 — 백킹 기본값(auto)을 그대로 실으면 파서가 붙인
                # 것처럼 읽힌다.
                correction_channel=(None if m.episode_ordinal is None else m.correction_channel),
                marker=m.marker,
                source_revision=m.provenance.revision or None,
                source_title_en=m.source_title_en,
                source_title_ko=m.source_title_ko,
                source_air_date=m.source_air_date,
            )
            for m in self._source_mapping_source.get_source_mappings(anime_id)
            if m.source != _SUBTITLE_SOURCE  # 자막 축은 자기 표면이 전량 싣는다(중복 금지)
        ]
        return sorted(rows, key=lambda r: (r.source, r.source_key))

    def subtitle_mapping(self, anime_id: int) -> list[SubtitleMappingRow]:
        """v_subtitle_mapping — 붙은 매핑 + 검수 대상을 한 표면에.

        붙은 매핑의 원천은 생산자 스토어(collect `episode_source_mapping`)고, 검수 대상은 자막
        슬라이스의 매핑 이슈 행이다. 두 갈래를 여기서 합치되 **판정은 어느 쪽도 다시 하지 않는다** —
        붙었는지 여부는 통산 값의 유무가, 사람이 붙였는지는 교정 채널이 이미 말하고 있다.
        """
        with self._lock:
            rows = [
                SubtitleMappingRow(
                    anime_id=m.anime_id,
                    source=m.source,
                    entry=entry,
                    file=file,
                    episode_ordinal=m.episode_ordinal,
                    mapping_state=enums.MAPPING_STATES[0],  # 붙었다(비차단 사실)
                    correction_channel=m.correction_channel,  # auto|manual — 누가 붙였나
                    parser_candidates=None,  # 붙은 매핑에 추정 후보는 없다(추정할 것이 남지 않았다)
                    entry_url=self._subtitle_entry_urls(anime_id).get((m.source, entry)),
                    file_url=None,  # 내려받기 링크는 미해소 항목 육안 확인용 — 붙은 행엔 미영속
                )
                for m in self._resolved_subtitle_mappings(anime_id)
                for entry, file in (_split_subtitle_key(m.source_key),)
            ]
            rows += [
                SubtitleMappingRow(
                    anime_id=m.anime_id,
                    source=m.source,
                    entry=m.entry,
                    file=m.file,
                    episode_ordinal=None,  # 못 붙였다는 것이 이 행의 내용이다
                    mapping_state=enums.MAPPING_STATES[1],  # 차단 의미는 이 값에만
                    correction_channel=None,  # 아직 아무도 안 붙였다
                    parser_candidates=list(m.parser_candidates) if m.parser_candidates else None,
                    entry_url=m.entry_url,
                    file_url=m.file_url,
                )
                for m in self._mapping.values()
                if m.anime_id == anime_id and not m.is_resolved  # 해소분은 위 갈래가 이미 싣는다
            ]
            return sorted(rows, key=lambda r: (r.source, r.entry, r.file))

    def _resolved_subtitle_mappings(self, anime_id: int) -> list[Any]:
        """생산자 스토어의 자막 축 해소 매핑 행(소스가 미배선이면 그 갈래는 빈 목록)."""
        if self._source_mapping_source is None:
            return []
        return [
            m
            for m in self._source_mapping_source.get_source_mappings(anime_id)
            if m.source == _SUBTITLE_SOURCE and m.episode_ordinal is not None
        ]

    def _subtitle_entry_urls(self, anime_id: int) -> dict[tuple[str, str], str]:
        """(소스, 엔트리) → 진입 링크. 대응 표가 미배선이면 링크 없이 행만 낸다(부재 큐와 같은 규율)."""
        if self._subtitle_status_source is None:
            return {}
        return {
            (e.source, e.entry): e.entry_url
            for e in self._subtitle_status_source.source_entries(anime_id)
        }

    def subtitle_absence_queue(self, anime_id: int) -> list[SubtitleAbsenceQueueRow]:
        """v_subtitle_absence_queue — 미확정 부재 후보 + 소스 진입 링크.

        미확정 판정도 회차별 진입 엔트리 판정도 생산자 스토어 몫이다 — 여기서는 그 엔트리의 링크를
        붙이기만 한다(어느 엔트리인지를 표면이 다시 고르면 판정이 두 벌이 갈린다). 대응이 아직 없으면
        링크는 빈 문자열이고 행 자체는 남는다.
        """
        if self._subtitle_status_source is None:
            return []
        links = {
            (e.source, e.entry): e.entry_url
            for e in self._subtitle_status_source.source_entries(anime_id)
        }
        rows = [
            SubtitleAbsenceQueueRow(
                anime_id=a.anime_id,
                source=a.source,
                episode_ordinal=a.episode_ordinal,
                candidate_count=a.candidate_count,
                marker=a.marker,
                is_confirmed=a.is_confirmed,  # 미확정만 오므로 항상 false
                source_entry=a.entry,
                source_entry_url=links.get((a.source, a.entry), ""),
            )
            for a in self._subtitle_status_source.absence_issues(anime_id, unconfirmed_only=True)
        ]
        return sorted(rows, key=lambda r: (r.source, r.episode_ordinal))

    def subtitle_derive_signals(self, anime_id: int) -> list[SubtitleDeriveSignalRow]:
        """v_subtitle_derive_signal — 봐 둘 것이 있는 회차만(무자막 생성·참고 신호·격리).

        버퍼 회차는 뺀다 — 생성 대상이 아니라 검역 증거 공급용이라, 그 회차의 확보 실패는 어드민이
        판단할 일이 아니다(구간 말단 delta의 증거 축소 마커가 따로 그 사실을 나른다).
        """
        if self._subtitle_status_source is None:
            return []
        rows = [
            SubtitleDeriveSignalRow(
                anime_id=r.anime_id,
                episode_ordinal=r.episode_ordinal,
                status=r.status,
                is_fallback=r.is_fallback,
                isolated=r.isolated,
                recall_signal=r.recall_signal,
                recall_ratio=r.recall_ratio,
                recall_signal_ratio=r.recall_signal_ratio,
                dialogue_line_count=r.dialogue_line_count,
                fact_count=r.fact_count,
                track=r.track,
                marker=r.marker,
            )
            for r in self._subtitle_status_source.episode_derive_records(anime_id)
            if not r.is_buffer and (r.is_fallback or r.isolated or r.recall_signal)
        ]
        return sorted(rows, key=lambda r: r.episode_ordinal)

    def anime_meta(self, anime_id: int) -> list[AnimeMetaRow]:
        """v_anime_meta — **작품 축 조인 + 작품 대표 행 UNION**(0026 노트·케이스 27).

        회차 행에도 작품 타이틀이 조인으로 채워진다. 대표 행(`episode_ordinal=None`)이 먼저 오고
        회차 행이 통산 순으로 뒤따른다(결정적 정렬 — 소비자 페이지네이션 안정).

        대표 행의 모수는 **두 축의 합집합**이다(0033 SQL과 같은 형태): 회차 행만 있고 작품 축이 아직
        없는 작품에서도 대표 행이 나와야 KO 미확보 잔량이 그 작품을 빠뜨리지 않는다.
        """
        if self._meta_source is None:
            return []
        meta = self._meta_source.get_anime_meta(anime_id)
        episodes = self._meta_source.get_anime_meta_episodes(anime_id)
        if meta is None and not episodes:
            return []
        rows = [self._meta_row(anime_id, meta, None)]
        rows.extend(
            self._meta_row(anime_id, meta, ep)
            for ep in sorted(episodes, key=lambda e: e.episode_ordinal)
        )
        return rows

    @staticmethod
    def _meta_row(anime_id: int, meta: Any | None, episode: Any | None) -> AnimeMetaRow:
        """작품 축(meta) × 회차 축(episode) 한 행 — episode=None이 작품 대표 행이다.

        `title_ko_missing`은 **산출값**(`title_ko IS NULL`)이라 회차 행에서도 작품 축 값을 본다 —
        순수 UNION이었다면 여기서 전 회차가 미확보로 계상돼 잔량이 부푼다(0026 노트).
        """
        title_ko = getattr(meta, "title_ko", None)
        roster = getattr(meta, "roster_resolution", None)
        return AnimeMetaRow(
            anime_id=anime_id,
            title_native=getattr(meta, "title_native", None),
            title_romaji=getattr(meta, "title_romaji", None),
            title_english=getattr(meta, "title_english", None),
            title_ko=title_ko,
            title_ko_provenance=getattr(meta, "title_ko_provenance", None),
            title_ko_missing=title_ko is None,
            roster_resolution=dict(roster) if roster is not None else None,
            episode_ordinal=getattr(episode, "episode_ordinal", None),
            episode_title_en=getattr(episode, "episode_title_en", None),
            episode_title_en_provenance=getattr(episode, "episode_title_en_provenance", None),
            episode_title_ko=getattr(episode, "episode_title_ko", None),
            episode_title_ko_provenance=getattr(episode, "episode_title_ko_provenance", None),
        )

    def title_ko_missing_count(self, anime_ids: Sequence[int]) -> int:
        """KO 타이틀 미확보 잔량(MON-5). **작품 대표 행만** 센다.

        회차 행까지 세면 같은 작품이 회차 수만큼 중복 계상된다(0026이 경고하는 부풀림을 뷰 형태가
        아니라 집계 쪽에서 다시 만드는 경로).
        """
        return sum(
            1
            for anime_id in anime_ids
            for row in self.anime_meta(anime_id)
            if row.episode_ordinal is None and row.title_ko_missing
        )

    def song_links(
        self,
        anime_id: int,
        *,
        now: datetime,
        status: str | None = None,
        verify_state: str | None = None,
    ) -> list[SongLinkRow]:
        """v_song_link — 곡별 링크 전량·상태·재검증 상태(케이스 30). 필터: status·verify_state."""
        if self._link_source is None:
            return []
        if status is not None:
            enums.require(status, enums.LINK_STATUSES, "status")
        if verify_state is not None:
            enums.require(verify_state, enums.LINK_VERIFY_STATES, "verify_state")
        rows = [
            SongLinkRow(
                link_id=link.link_id,
                anime_id=link.anime_id,
                song_key=link.song_key,
                song_title=link.song_title,
                artist=link.artist,
                platform=link.platform.value,
                url=link.url,
                match_score=link.match_score,
                status=link.status.value,
                last_verified_at=link.last_verified_at,
                verify_due_at=link.verify_due_at,
                verify_state=verify_state_of(link, now=now),
                platform_degraded=link.platform_degraded,
            )
            for link in self._link_source.links(anime_id)
        ]
        if status is not None:
            rows = [r for r in rows if r.status == status]
        if verify_state is not None:
            rows = [r for r in rows if r.verify_state == verify_state]
        return rows

    def song_review_queue(self, anime_id: int) -> list[SongReviewRow]:
        """v_song_review_queue — 곡 목록 + 카탈로그 미해석 줄(한 표면).

        자산 행이 첫 등장 순으로 먼저 오고 미해석 줄이 뒤따른다 — 어드민이 「여기까지가 곡 목록,
        아래가 못 읽은 줄」로 읽는다. 미해석 줄에 회차 좌표를 지어 넣지 않는다(좌표가 없다는 것이
        그 줄이 자산이 되지 못한 이유다).
        """
        if self._song_catalog_source is None:
            return []
        rows = [
            SongReviewRow(
                anime_id=song.anime_id,
                title=song.title,
                kind=song.kind,
                artist=song.artist,
                start_ordinal=song.span.start,
                end_ordinal=song.span.end,
                episode_range=song.episode_range,
                provenance=song.provenance,
                issue=None,
                actor_name=song.actor_name,
            )
            for song in self._song_catalog_source.get_songs(anime_id)
        ]
        rows.extend(
            SongReviewRow(
                anime_id=issue.anime_id,
                title=issue.title,
                kind=issue.kind,
                artist=issue.artist,
                start_ordinal=None,
                end_ordinal=None,
                episode_range=issue.episode_range,
                # 수기 등재는 범위 해석 실패를 적재 시점에 거부하므로 이 갈래는 언제나 수집분이다.
                provenance="collected",
                issue=issue.reason,
            )
            for issue in self._song_catalog_source.song_issues(anime_id)
        )
        return sorted(rows, key=_song_review_sort_key)

    def summary_isolations(self, anime_id: int) -> list[SummaryIsolationRow]:
        """v_summary_isolation — 폐기된 요약의 경계와 갈래. 정렬은 생산자 조회와 같은 축."""
        if self._summary_isolation_source is None:
            return []
        rows = [
            SummaryIsolationRow(
                anime_id=iso.anime_id,
                kind=iso.kind.value if hasattr(iso.kind, "value") else str(iso.kind),
                unit_id=iso.unit_id,
                boundary_n=iso.boundary_n,
                reason=iso.reason,
                leaked_names=tuple(iso.leaked_names),
            )
            for iso in self._summary_isolation_source.summary_isolations(anime_id)
        ]
        return sorted(rows, key=lambda r: (r.kind, r.unit_id, r.boundary_n))

    def glossary_manual_terms(self, anime_id: int) -> list[ManualTermRow]:
        """v_glossary_manual_term — 등재 현황(정규화 표면 순). 미배선이면 빈 목록.

        철회분도 스탬프와 함께 실린다(소비 맵과 다른 모수) — 재등재가 곧 철회 해제라 「무엇을 물렀나」가
        이 표면의 판단 재료다.
        """
        if self._manual_term_source is None:
            return []
        rows = [
            ManualTermRow(
                anime_id=row.anime_id,
                surface_en=row.surface_en,
                surface_key=row.surface_key,
                display_ko=row.display_ko,
                actor_name=row.actor_name,
                created_at=row.created_at,
                updated_at=row.updated_at,
                is_withdrawn=row.withdrawn_at is not None,
                withdrawn_at=row.withdrawn_at,
                withdrawn_by=row.withdrawn_by,
                withdraw_reason=row.withdraw_reason,
            )
            for row in self._manual_term_source.manual_term_rows(anime_id)
        ]
        return sorted(rows, key=lambda r: r.surface_key)

    def admin_activity(self, anime_id: int, *, state: str | None = None) -> list[AdminActivityRow]:
        """v_admin_activity — 어드민 명령 활동 기록(최신 적재 순). 명령 표면 미배선이면 빈 목록.

        적재·취소 감사는 계약 스토어가, 소화 여부는 공유 명령 스토어가 들고 있다 — 한 행으로 합치는
        것이 이 표면이 하는 일이다(PG는 같은 합침을 한 표에서 컬럼으로 한다).
        """
        if state is not None:
            enums.require(state, ACTIVITY_STATES, "activity_state")
        if self._job_store is None:
            return []
        rows: list[AdminActivityRow] = []
        with self._lock:
            for command_id, audit in self._command_audit.items():
                command = self._job_store.get_command(command_id)  # type: ignore[attr-defined]
                if command is None or command.anime_id != anime_id:
                    continue
                cancel = self._cancel_audit.get(command_id)
                row = AdminActivityRow(
                    command_id=command_id,
                    anime_id=command.anime_id,
                    command_type=command.command_type,
                    target_key=dict(command.target_key),
                    correction=dict(command.correction) if command.correction else None,
                    prior=dict(audit["prior"]) if audit.get("prior") else None,
                    instruction=command.instruction,
                    reason=audit.get("reason"),
                    actor_name=audit["actor_name"],
                    created_at=audit["created_at"],
                    fulfilled=command.fulfilled,
                    fulfilled_at=command.fulfilled_at,
                    canceled_at=None if cancel is None else cancel["canceled_at"],
                    canceled_by=None if cancel is None else cancel["actor_name"],
                    cancel_reason=None if cancel is None else cancel.get("reason"),
                    activity_state=_activity_state(command, cancel is not None),
                    last_digest_failure=command.last_digest_failure,
                    last_digest_failed_at=command.last_digest_failed_at,
                )
                if state is not None and row.activity_state != state:
                    continue
                rows.append(row)
        # 최신 적재가 먼저. 같은 시각의 동률은 명령 id로 안정 정렬(화면 행 순서가 흔들리지 않게).
        return sorted(rows, key=lambda r: (r.created_at, str(r.command_id)), reverse=True)

    def onboarding_registration(self, anime_id: int) -> RegistrationRow | None:
        """v_onboarding_registration — 등록 설정·등록자·철회 스탬프(미등록이면 None)."""
        if self._job_store is None:
            return None
        config = self._job_store.onboarding_config(anime_id)
        if config is None:
            return None
        return RegistrationRow(
            anime_id=config.anime_id,
            wiki_entrypoint=config.wiki_entrypoint or "",
            block_selection=tuple(config.block_selection),
            source_toggles=dict(config.source_toggles),
            anilist_media_ids=tuple(
                {"season": e.season, "media_id": e.media_id} for e in config.anilist_media_ids
            ),
            tmdb_series_id=config.tmdb_series_id,
            music_source=config.music_source,
            actor_name=config.actor_name,
            updated_at=config.updated_at,
            is_withdrawn=config.withdrawn,
            withdrawn_at=config.withdrawn_at,
            withdrawn_by=config.withdrawn_by,
            withdraw_reason=config.withdraw_reason,
            use_subtitle=config.use_subtitle,
            subtitle_basis_ordinals=config.subtitle_basis_ordinals,
            subtitle_basis_from=config.subtitle_basis_from,
        )

    def _resolve_link_anime_id(self, command_type: str, target_key: dict[str, Any]) -> int:
        """링크 명령 `{link_id}` 형태의 anime_id 역산(enqueue 시그니처에 anime_id 없음)."""
        if self._link_source is None:
            msg = f"{command_type} 대상 해소 불가 — song_link 표면 미배선"
            raise enums.ContractEnumError(msg)
        link = self._link_source.get_link(_as_uuid(target_key["link_id"]))
        if link is None:
            msg = f"{command_type} 대상 링크 부재: {target_key}"
            raise enums.ContractEnumError(msg)
        return int(link.anime_id)

    # ── 쓰기 계약 ④ 메타 수기 교정(케이스 28·29) ───────────────
    def correct_anime_meta(
        self,
        anime_id: int,
        field: str,
        value: str,
        episode_ordinal: int | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """즉시 UPDATE + provenance=manual + 교정 마커(잡 불요 — 파급은 다음 증분 잡).

        검증은 **계약 표면 몫과 생산자 몫으로 갈린다**: 여기서는 계약이 고정한 것(actor 필수 · field
        enum · 값 비공백 · `episode_*`의 ordinal 동반)만 보고, **축 내 회차 실재**·수기 우선 병합은
        생산자(store)가 집행한다 — 두 벌로 두면 계약 표면과 파이프라인의 판정이 갈린다.
        """
        actor_name = enums.require_actor_name(actor_name, "행위자 이름")
        enums.require(field, enums.META_CORRECTION_FIELDS, "correct_anime_meta.field")
        if not value or not value.strip():
            msg = f"교정 값이 비었다(계약 ④ 검증): field={field}"
            raise enums.ContractEnumError(msg)
        if field in enums.META_EPISODE_CORRECTION_FIELDS and episode_ordinal is None:
            msg = f"{field} 교정은 episode_ordinal 필수(계약 ④ 검증)"
            raise enums.ContractEnumError(msg)
        if self._meta_source is None:
            msg = "메타 교정 불가 — anime_meta 표면 미배선"
            raise enums.ContractEnumError(msg)
        return self._meta_source.correct_anime_meta(
            anime_id, field, value, episode_ordinal, at=at
        )

    def register_manual_term(
        self,
        anime_id: int,
        surface_en: str,
        display_ko: str,
        *,
        actor_name: str,
        at: datetime,  # 계약 대칭용 — 즉시 upsert의 저장 시각은 생산자(now)가 매긴다.
    ) -> bool:
        """비인물 수기 사전 등재·교정 — 즉시 upsert(계약 ⑤ · SQL 함수 0045와 같은 거부 규칙).

        계약 표면 몫의 검증만 한다(actor 필수 · 표면·표기 비공백) — 정규화 키 upsert는 생산자
        (`ProcessTables`·`PostgresProcessTables`)가 집행한다. 두 벌로 두면 「Red Line」/「Red-Line」의
        수렴 여부가 계약 표면과 파이프라인에서 갈린다.
        """
        actor_name = enums.require_actor_name(actor_name, "행위자 이름")
        if not surface_en or not surface_en.strip():
            msg = "등재 표면이 비었다(계약 ⑤ 검증)"
            raise enums.ContractEnumError(msg)
        if not display_ko or not display_ko.strip():
            msg = f"등재 표기가 비었다(계약 ⑤ 검증): surface_en={surface_en}"
            raise enums.ContractEnumError(msg)
        if self._manual_term_source is None:
            msg = "수기 사전 등재 불가 — glossary_manual_term 표면 미배선"
            raise enums.ContractEnumError(msg)
        return self._manual_term_source.register_manual_term(
            anime_id, surface_en, display_ko, actor_name=actor_name, at=at
        )

    def withdraw_manual_term(
        self,
        anime_id: int,
        surface_en: str,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """수기 사전 등재 철회 — 표시만 붙인다(SQL 함수 0103과 같은 거부 규칙).

        계약 표면 몫의 검증만 한다(actor 필수 · 표면 비공백 · 미등재 거부) — 정규화 키로 행을 찾고
        스탬프를 남기는 저장 의미론은 생산자가 집행한다. 생산자의 False는 「그런 등재가 없다」이고,
        그 결손을 여기서 예외로 올린다: 없는 등재를 물렀다고 성공을 돌려주면 오타로 친 표면에도
        「철회했다」가 돌아가 어드민은 물러졌다고 믿는다.
        """
        actor_name = enums.require_actor_name(actor_name, "철회자 이름")
        if not surface_en or not surface_en.strip():
            msg = "철회 표면이 비었다(계약 ⑤ 검증)"
            raise enums.ContractEnumError(msg)
        if self._manual_term_source is None:
            msg = "수기 사전 철회 불가 — glossary_manual_term 표면 미배선"
            raise enums.ContractEnumError(msg)
        marked = self._manual_term_source.withdraw_manual_term(
            anime_id, surface_en, actor_name=actor_name, reason=reason, at=at
        )
        if not marked:
            msg = f"등재되지 않은 표면은 철회할 수 없다: anime_id={anime_id}, surface_en={surface_en}"
            raise enums.ContractEnumError(msg)
        return True

    def withdraw_glossary_entry(
        self,
        anime_id: int,
        entity_id: str,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """글로서리 등재 철회 — 스탬프만 붙인다(SQL 함수 0121과 같은 거부 규칙).

        백킹은 이 스토어가 든 `glossary_entry` 행이다(`put_glossary` 주입분 — 읽기 표면
        `glossary_entries`와 같은 자리). 지우지 않는 이유가 감사 하나가 아니다: 파이프라인 완결도
        판정이 행 존재를 세므로 지우면 다음 잡이 같은 표기를 다시 산출한다.

        재철회는 최초 스탬프를 유지하고 True다 — 반환의 의미가 「이 등재가 철회 상태인가」라, 두 번째
        호출을 실패로 돌리면 정합 재수행이 오류가 되고 스탬프를 덮으면 누가 처음 물렀는지가 사라진다.
        """
        actor_name = enums.require_actor_name(actor_name, "철회자 이름")
        if not entity_id or not entity_id.strip():
            msg = "철회 대상 키가 비었다(계약 검증)"
            raise enums.ContractEnumError(msg)
        key = entity_id.strip()
        with self._lock:
            targets = [
                row
                for row in self._glossary.values()
                if row.anime_id == anime_id and row.entity_id == key
            ]
            if not targets:
                msg = f"등재되지 않은 대상은 철회할 수 없다: anime_id={anime_id}, entity_id={entity_id}"
                raise enums.ContractEnumError(msg)
            for row in targets:
                if row.withdrawn_at is not None:
                    continue  # 이미 철회 상태 — 최초 스탬프 유지(멱등).
                row.withdrawn_at = at
                row.withdrawn_by = actor_name
                row.withdraw_reason = reason
        return True

    def register_song(
        self,
        anime_id: int,
        title: str,
        artist: str,
        kind: str,
        episode_range: str,
        *,
        actor_name: str,
        at: datetime,  # 계약 대칭용 — 즉시 upsert의 저장 시각은 생산자(now)가 매긴다.
    ) -> bool:
        """삽입곡 수기 등재·교정 — 즉시 upsert(계약 ⑥ · SQL 함수 0050과 같은 거부 규칙).

        계약 표면 몫의 검증은 actor 필수까지고, 값 검증(곡명 비공백·종류 어휘·범위 해석)은 생산자
        도메인(`pipeline.collect.music.build_manual_song`)이 집행한다 — 범위 해석 규칙이 두 벌이 되면
        어드민이 등록한 곡이 재수집분과 다른 회차에 delta를 낸다.
        """
        actor_name = enums.require_actor_name(actor_name, "행위자 이름")
        if self._song_catalog_source is None:
            msg = "곡 수기 등재 불가 — anime_song 표면 미배선"
            raise enums.ContractEnumError(msg)
        song = build_manual_song(
            anime_id,
            title=title,
            artist=artist,
            kind=kind,
            episode_range=episode_range,
            actor_name=actor_name,
        )
        self._song_catalog_source.upsert_song(song)
        self._promote_music_source(anime_id, actor_name, at)
        return True

    def _promote_music_source(self, anime_id: int, actor_name: str, at: datetime) -> None:
        """원천 선언이 없던 작품의 수기 등재 = 원천 선언 — `manual` 승격 + 삽입곡 블록 합류.

        등재만 받고 선언을 그대로 두면 그 곡은 어디에도 나타나지 않는다: 삽입곡 블록은 원천 선언이
        있어야 고를 수 있어(등록 함수의 거부 규칙) 선언 없는 작품의 블록 선택에는 애초에 그 블록이
        없고, 곡은 자산 표에만 앉는다. 등재의 의도가 곧 그 원천을 쓰겠다는 선언이라 되물을 것이 없다.

        `wiki_catalog` 작품은 이미 원천이 서 있어 승격 대상이 아니고, 등록 자체가 없는 작품은 올릴
        설정 행이 없다(곡은 그대로 남아 등록 시점에 합류한다). 반영은 다음 잡부터다.

        감사 스탬프는 등록 설정의 기존 축을 쓴다(SQL 계약 함수와 같은 규칙): 등재자가 곧 이 설정을
        마지막으로 바꾼 사람이다 — 원천 선언을 올린 것이 이 호출이라 그 판단의 주체가 그 자리에 선다.
        """
        if self._job_store is None:
            return  # 등록 표면 미배선 — 올릴 설정이 없다.
        from orchestration.block_prereq import MUSIC_BLOCK, MUSIC_SOURCE_MANUAL, MUSIC_SOURCE_NONE

        config = self._job_store.onboarding_config(anime_id)
        if config is None or config.music_source != MUSIC_SOURCE_NONE:
            return
        blocks = config.block_selection
        if MUSIC_BLOCK not in blocks:
            blocks = (*blocks, MUSIC_BLOCK)
        self._job_store.put_onboarding_config(  # type: ignore[attr-defined]
            replace(
                config,
                music_source=MUSIC_SOURCE_MANUAL,
                block_selection=blocks,
                actor_name=actor_name,
                updated_at=at,
            )
        )

    def register_onboarding_config(
        self,
        anime_id: int,
        wiki_entrypoint: str,
        block_selection: Sequence[str],
        anilist_media_ids: Sequence[dict[str, int]],
        tmdb_series_id: int | None = None,
        source_toggles: dict[str, bool] | None = None,
        music_source: str | None = None,
        use_subtitle: bool | None = None,
        subtitle_basis: dict[str, Any] | None = None,
        *,
        actor_name: str,
        at: datetime,  # 계약 대칭용 — 즉시 upsert의 저장 시각은 생산자가 매긴다.
    ) -> bool:
        """작품 등록·재등록 — 즉시 upsert(SQL 함수와 같은 거부 규칙).

        결손 설정을 받아 두면 그 작품의 잡은 블록을 하나도 만들지 못한 채 성공하거나(생성 모수 공집합)
        조립 거부로 매번 죽는다(AniList id 부재) — 실패를 등록 시점으로 당긴다.
        """
        actor_name = enums.require_actor_name(actor_name, "등록자 이름")
        if self._job_store is None:
            msg = "작품 등록 불가 — onboarding_config 표면 미배선"
            raise enums.ContractEnumError(msg)
        from orchestration.block_prereq import MUSIC_BLOCK, MUSIC_SOURCE_NONE
        from orchestration.store import OnboardingConfig, SeasonMediaId

        blocks = enums.validate_block_selection(block_selection)
        toggles = enums.validate_source_toggles(source_toggles)
        previous = self._job_store.onboarding_config(anime_id)
        subtitle = enums.validate_use_subtitle(use_subtitle)
        if subtitle is None:
            # 생략 = 저장값 유지(SQL 함수의 COALESCE와 같은 규칙). 첫 등록이면 꺼짐이다.
            subtitle = previous.use_subtitle if previous is not None else False
        if enums.validate_music_source(music_source) == MUSIC_SOURCE_NONE and MUSIC_BLOCK in blocks:
            # 원천 없는 작품이 이 블록을 고르면 잡은 완주하면서 그 블록만 빈 채로 남는다.
            msg = "삽입곡 블록을 골랐으나 곡 목록 원천 선언이 없다(music_source = none)"
            raise enums.ContractEnumError(msg)
        if subtitle and toggles.get("subs") is False:
            # 자막이 없으면 자막으로 줄거리를 만들 회차가 빈 채로 남는다. 토글 키가 없으면 수집은 켜짐이다.
            msg = "자막으로 줄거리를 만드는 작품(use_subtitle)은 자막 수집(subs)을 끌 수 없다"
            raise enums.ContractEnumError(msg)
        basis = enums.validate_subtitle_basis(subtitle_basis)
        if basis is None:
            # 생략 = 두 칸 다 저장값 유지(SQL 함수와 같은 규칙). 첫 등록이면 지정 없음이다.
            basis = enums.SubtitleBasis(
                ordinals=previous.subtitle_basis_ordinals if previous is not None else (),
                from_ordinal=previous.subtitle_basis_from if previous is not None else None,
            )
        config = OnboardingConfig(
            anime_id=anime_id,
            wiki_entrypoint=enums.validate_wiki_entrypoint(wiki_entrypoint),
            block_selection=blocks,
            source_toggles=toggles,
            anilist_media_ids=tuple(
                SeasonMediaId(season=s, media_id=m)
                for s, m in enums.validate_anilist_media_ids(anilist_media_ids)
            ),
            tmdb_series_id=enums.validate_tmdb_series_id(tmdb_series_id),
            music_source=enums.validate_music_source(music_source),
            use_subtitle=subtitle,
            subtitle_basis_ordinals=basis.ordinals,
            subtitle_basis_from=basis.from_ordinal,
            # 등록 = 재등록(전체 덮어쓰기)이라 감사 스탬프도 이번 호출의 것이 된다. 철회 스탬프를
            # 비우는 것이 곧 철회 해제다(별도 복원 표면 없음 — SQL 함수와 같은 규칙).
            actor_name=actor_name,
            updated_at=at,
        )
        self._job_store.put_onboarding_config(config)  # type: ignore[attr-defined]
        return True

    def withdraw_onboarding_config(
        self,
        anime_id: int,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """작품 등록 철회 — 설정 행에 표시만 붙인다(SQL 함수와 같은 거부 규칙).

        게시본 제거는 여기서 하지 않는다: 파이프라인·계약 표면에는 게시본 스토어 자격 증명이 없어
        (억제 정합 패스와 같은 사정) 그 집행은 승격 워커 몫이다. 스테이징 생성물은 손대지 않는다 —
        재등록이 그대로 재사용하고, 완전 퍼지는 별도 명령의 몫이다.

        철회자·사유·시각은 설정 행에 함께 남는다(어드민 등록 표면이 읽는 값이다 — 파이프라인은 철회
        여부만 본다). PG 경로에서는 서버 시각이 찍고 여기서는 주입 시각을 쓴다.
        """
        actor_name = enums.require_actor_name(actor_name, "철회자 이름")
        if self._job_store is None:
            msg = "작품 철회 불가 — onboarding_config 표면 미배선"
            raise enums.ContractEnumError(msg)
        config = self._job_store.onboarding_config(anime_id)
        if config is None:
            msg = f"등록되지 않은 작품은 철회할 수 없다: {anime_id}"
            raise enums.ContractEnumError(msg)
        running = self._running_job_id(anime_id)
        if running is not None:
            # 잡은 시작 시점 설정을 굳혀 들고 돌기 때문에 철회 표시만으로는 멈추지 않는다. 자동
            # 취소를 발동하지 않는 이유는 취소가 별도 판단이라서다(돌고 있는 잡이 무엇을 쓰고
            # 있는지는 철회 명령이 알 수 없다).
            msg = f"실행 중인 잡이 있다 — 잡 취소 후 철회한다(job_id={running})"
            raise enums.ContractEnumError(msg)
        if config.withdrawn:
            return True  # 이미 철회 상태 — 최초 스탬프 유지(멱등).
        self._job_store.put_onboarding_config(  # type: ignore[attr-defined]
            replace(
                config,
                withdrawn=True,
                withdrawn_at=at,
                withdrawn_by=actor_name,
                withdraw_reason=reason,
            )
        )
        return True

    def is_registration_withdrawn(self, anime_id: int) -> bool:
        """등록 철회 상태 조회 — 서빙 정리 패스의 진입 판정. 미등록은 철회가 아니다(False)."""
        if self._job_store is None:
            return False
        config = self._job_store.onboarding_config(anime_id)
        return config is not None and config.withdrawn

    def _withdrawn_anime_ids(self, anime_id: int | None) -> frozenset[int]:
        """승격 큐가 배제할 작품 집합 — 큐 술어를 설정 행 한 곳에서 읽는다(SQL 뷰와 같은 식).

        큐 산출 **전에** 한 번 접는다: 뷰 행마다 설정을 되짚으면 잡 스토어 락을 계약 스토어 락
        안에서 잡게 된다(교착 방향).
        """
        if self._job_store is None:
            return frozenset()
        if anime_id is not None:
            candidates = {anime_id}
        else:
            with self._lock:
                candidates = {row.key.anime_id for row in self._views.values()}
        return frozenset(a for a in candidates if self.is_registration_withdrawn(a))

    def _running_job_id(self, anime_id: int) -> Any | None:
        """그 작품의 실행 중 잡 id(없으면 None) — 철회의 선행 조건 검사."""
        from orchestration.job import JobStatus

        for job in self._job_store.jobs_for_anime(anime_id):  # type: ignore[union-attr]
            if job.status is JobStatus.RUNNING:
                return job.job_id
        return None

    def max_published_boundary(self, anime_id: int) -> int | None:
        with self._lock:
            ns = [
                r.key.boundary_n
                for r in self._views.values()
                if r.key.anime_id == anime_id and r.status == "published"
            ]
            return max(ns) if ns else None


def _review_sort_key(r: ReviewQueueRow) -> tuple[int, str, str]:
    return (r.boundary_n, r.lang, r.block_type)


def _promo_sort_key(r: PromotionQueueRow) -> tuple[int, int, str, str]:
    return (r.anime_id, r.boundary_n, r.lang, r.block_type)


def _song_review_sort_key(r: SongReviewRow) -> tuple[bool, int, str, str]:
    """곡 검수 표면 정렬 — 자산(첫 등장 순) 먼저, 미해석 줄 뒤(SQL 뷰 정렬과 같은 축)."""
    return (r.issue is not None, r.start_ordinal or 0, r.title, r.kind)


def _as_uuid(value: Any) -> uuid.UUID:
    return value if isinstance(value, uuid.UUID) else uuid.UUID(str(value))


def _activity_state(command: Any, canceled: bool) -> str:
    """활동 기록의 산출 갈래 — 취소가 먼저다(취소분은 소화된 적이 없고 「취소됨」이 전부다)."""
    if canceled or command.canceled:
        return ACTIVITY_CANCELED
    return ACTIVITY_FULFILLED if command.fulfilled else ACTIVITY_OPEN


def _enum_value(value: Any) -> str:
    """enum이면 값, 아니면 문자열 — 생산자 모델이 enum을 쓰는 자리와 문자열을 쓰는 자리가 섞여 있다."""
    return value.value if hasattr(value, "value") else str(value)


def _link_snapshot(link: Any) -> dict[str, Any]:
    """링크 1행의 감사 스냅샷(SQL 계약 함수가 담는 두 값과 같은 형태)."""
    return {"status": _enum_value(link.status), "url": link.url}


def verify_state_of(link: Any, *, now: datetime) -> str:
    """`v_song_link.verify_state` 산출.

    **판정 모수는 최소 식별자를 쥔 행만**이다: 식별자 없는 행(수기 대기·사멸·해소 잔여)은 확인할 URL
    자체가 없어 재검증 선정(`is_verifiable` · 0030 due 인덱스 술어)에서 빠진다. 뷰가 그 술어를
    안 쓰면 정리된 곡일수록 준수 경보가 쌓이는 역방향 오보가 된다(같은 식을 구조로 공유).

    `failed` = **기한 내 확인 실패·만료 초과** 마커(`verify_failed`) — 죽음 감지는 이 값이 아니라
    `status='removed'`가 표시한다(같은 뷰 안의 의미 중복 제거).
    """
    if not _is_verifiable(link):
        return "ok"  # 확인 대상 아님 — 기한 도래를 준수 신호로 계상하지 않는다.
    if link.verify_failed:
        return "failed"
    return "due" if now >= link.verify_due_at else "ok"


def _is_verifiable(link: Any) -> bool:
    """재검증 모수 = 최소 식별자 보유(`is_verifiable`와 같은 식 — 상태 열거로 좁히지 않는다)."""
    return link.external_id is not None


# ── 픽스처 백킹 행(타 슬라이스 소유 — 로컬 스키마, 통합 시 치환) ─────────
# 정본 아님: glossary_entry= · enrichment_candidate= · subtitle_mapping_issue=.
# 여기 dataclass는 그 테이블의 in-memory 표현(픽스처 주입 대상)이다.


@dataclass
class GlossaryRow:
    """glossary_entry 행(정본 — 픽스처). v_glossary 백킹."""

    entity_id: str
    anime_id: int
    lang: str
    surface_en: str
    display_ko: str | None
    is_person: bool
    provenance: str  # exact-match|llm-generated
    # 6종(0044 — 비인물 2종 신설): exact-key|fuzzy|llm-judge|transliteration|semantic|manual-dict
    match_stage: str
    exposure_count: int
    # PG에선 활성 delta 체인의 최소 통산 회차 집계다. 결정적 기판엔 delta 축이 없으므로 픽스처가
    # 그 집계 결과를 직접 주입한다(뷰가 실어 나르는지만 이 기판의 몫).
    first_appearance_ordinal: int | None = None
    # 철회 스탬프 3열(0121) — 행은 남고 표시만 붙는다. 시각과 철회자는 함께만 의미가 있다(DDL CHECK).
    withdrawn_at: datetime | None = None
    withdrawn_by: str | None = None
    withdraw_reason: str | None = None


@dataclass
class EnrichmentRow:
    """enrichment_candidate 행(정본 — 픽스처). v_enrichment_queue 백킹.

    `status`(F5): inert → rejected|auto_promoted|pending_human → manual_promoted|rejected.
    v_enrichment_queue = pending_human만(미통과·비차단).

    내용 축(제안 본문·인용 앵커·임계값·하네스 지적)은 보강 노드가 후보를 적재할 때 이미 쓰는 값이다 —
    이 기판은 그 저장을 재현해 뷰가 실어 나르는지만 본다. 인용 원문 발췌는 여기에도 없다(원문 비저장).
    """

    candidate_id: uuid.UUID
    anime_id: int
    episode_n: int
    block_type: str
    confidence_score: float | None
    condition_line_cite: bool
    condition_confidence: bool
    condition_no_forward_bleed: bool
    condition_harness: bool
    condition_no_new_entity: bool
    status: str = "pending_human"
    delta_payload: dict[str, Any] = field(default_factory=dict)  # 보강 후보 delta 구조(inert)
    line_anchors: list[int] = field(default_factory=list)  # 줄 번호 앵커(원문 비저장 무저촉)
    t_snapshot: float | None = None  # 판정 시 임계값(조건 ② 비교 기준)
    harness_stop_reason: str | None = None
    harness_findings: list[dict[str, Any]] = field(default_factory=list)


@dataclass
class MappingIssueRow:
    """subtitle_mapping_issue 행(정본 소유 — 로컬 픽스처 스키마, 통합 시 치환).

    ⚠️ spec은 이 테이블을 정의하지 않고 백킹 계약을 publish에 위임한다 — 오케스트레이터 확정:
    백킹 테이블 정본 DDL 소유 = (생산자 소유), 컬럼은 그 위에 얹힌 계약 뷰에서 역산.
    실 마이그레이션은 subtitle 슬라이스가 등재(이 슬라이스는 뷰 + 로컬 픽스처만).
    is_resolved = mapping_correct 소화(episode_axis subs provenance=manual 기록) 시 true.
    """

    anime_id: int
    source: str
    entry: str
    file: str
    entry_url: str
    file_url: str
    parser_candidates: list[Any] | None = None
    is_resolved: bool = False
