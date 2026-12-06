"""계약 표면 저장소의 PostgreSQL 어댑터 — 게시 상태 머신·승인 승계·계약 뷰의 프로덕션 구현.

`InMemoryContractStore`는 프로세스 수명이라 잡이 끝나면 판정이 사라진다. 이 어댑터가 그 슬롯의
프로덕션 구현이고, **의미론은 인메모리와 같다**. 다만 무엇을 어디서 집행하느냐가 다르다:

  - **전이 가드·형태 검증은 `contract` 스키마 함수가 집행한다**(마이그레이션 DDL이 정본). 여기서
    가드를 다시 쓰지 않는다 — 파이썬과 SQL에 같은 조건을 두 벌 두면 그중 하나가 조용히 낡는다.
    어드민이 직접 호출하는 것도 같은 함수라, 이 어댑터를 거친 쓰기와 어드민의 쓰기가 갈릴 수 없다.
  - **읽기도 계약 뷰를 그대로 읽는다**(raw 테이블 재조합 금지). 큐 모수·필터 술어가 두 벌이 되면
    파이프라인이 보는 큐와 어드민이 보는 큐가 달라진다.
  - **승계 판정만 파이썬이 소유한다**(`contracts.succession.judge_succession`). 판정은 쓰기 계약이
    아니라 파이프라인이 재물질화 직후에 내리는 결정이고, 결정 로직의 정본은 한 곳이어야 한다 —
    어댑터는 판정 결과를 행에 적용하는 일만 한다.

⚠️ **감사 시각의 출처가 다르다**: 계약 함수는 승인·게시·해제 시각을 서버 `now`로 찍는다(여러
어드민 세션이 같은 시계를 쓰게 하는 설계다). 그래서 포트가 받는 `at`은 이 경로에서 쓰이지 않는다 —
결정적 기판(인메모리)이 시계를 주입받기 위한 파라미터이고, 여기서 그 값을 서버 시각 대신 쓰면
어드민 직접 호출분과 시각 축이 갈린다. 승계 적용(이 어댑터가 직접 쓰는 유일한 UPDATE)만 `at`을
그대로 쓴다.

⚠️ 이 어댑터는 결손을 빈 값으로 위장하지 않는다: 없는 행은 `None`·빈 목록이고 제약 위반은 psycopg
예외 그대로 올라간다. 계약이 고정한 형태 검증은 SQL에 닿기 전에 파이썬 어휘로도 한 번 거른다 —
두 어댑터가 같은 입력에 같은 예외(`ContractEnumError`)를 내야 소비자가 어댑터를 갈아 끼울 수 있다.
"""

from __future__ import annotations

import uuid
from contextlib import contextmanager
from dataclasses import dataclass
from typing import TYPE_CHECKING, Any

from pipeline.process.glossary import normalize_surface_key
from pipeline.store_pg_base import PgDatabase, as_float, json_value

from contracts import enums, state_machine
from contracts.store import (
    AdminActivityRow,
    AnimeMetaRow,
    CanonReviewRow,
    EnrichmentQueueRow,
    GlossaryEntryRow,
    ManualTermRow,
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
from contracts.store_memory import verify_state_of
from contracts.succession import SuccessionDecision, SuccessionInput, SuccessionOutcome, judge_succession

if TYPE_CHECKING:
    from collections.abc import Iterator, Sequence
    from datetime import datetime

# 위험 신호 6종 — 계약 뷰 컬럼명과 1:1. 목록이 갈리면 clean 판정이 신호 하나를 조용히 빠뜨린다.
_SIGNAL_COLUMNS: tuple[str, ...] = (
    "signal_forward_bleed",
    "signal_harness",
    "signal_enriched_auto",
    "signal_name_auto",
    "signal_masking_fallback",
    "signal_isolation",
)


@dataclass
class PostgresContractStore:
    """`ContractStore` 포트의 PostgreSQL 구현 — 잡을 넘어 남는 게시 상태·승계 이력."""

    db: PgDatabase

    # ── 전이 이력 귀속(0111 포착 트리거가 읽는 세션 변수) ────────────────
    @contextmanager
    def _attributed(self, cause: str, actor: str = enums.PIPELINE_ACTOR) -> Iterator[None]:
        """이 트랜잭션의 전이 귀속(행위자·원인)을 세션 변수에 심는다.

        표는 행만 보므로 「누가 왜」를 트리거가 알 방법이 없다. 어드민 쓰기 계약은 계약 함수가
        자기 이름을 심지만, 이 어댑터가 직접 쓰는 두 UPDATE(clean 전이·승계 적용)는 함수를 거치지
        않아 여기서 심는다. 심지 않으면 그 전이는 `unattributed`로 남는다.

        심기와 UPDATE를 **한 트랜잭션에 묶는다**: 커넥션이 autocommit이라 따로 보내면 심은 값이
        그 문장의 커밋과 함께 사라진다(`set_config`의 트랜잭션 스코프). 세션 스코프로 심어 그
        문제를 피하지 않는 이유는 반대 방향의 사고 때문이다 — 커넥션에 남은 값이 이후의 무관한
        전이를 그 원인으로 귀속시킨다.
        """
        with self.db.transaction():
            self.db.execute(
                "SELECT set_config('yris.actor', %s, true), set_config('yris.cause', %s, true)",
                (actor, cause),
            )
            yield

    # ── 파이프라인 clean 전이(draft→validated — 어드민 쓰기 계약 아님) ──
    def validate_view(self, view_key: dict[str, Any], *, at: datetime) -> bool:
        """게이트 통과 + 검역 무플래그면 draft→validated. 검역 뷰는 거부(격리 유지).

        이 전이만 계약 함수를 거치지 않는다 — 어드민 표면이 아니라 파이프라인 전담이라 `contract`
        스키마에 함수가 없다. 조건은 가드 정본(`state_machine.can_validate_clean`)과 같은 식이고,
        전이 여부는 UPDATE가 몇 행을 잡았느냐로 판정한다(조건부 UPDATE = 0행이 곧 거부).

        사람의 검역 해제와 착지 상태가 같아서(둘 다 draft→validated) 원인을 함께 심는다 — 적지
        않으면 이력에서 자동 전이와 사람 판정이 뭉개진다.
        """
        key = ViewKey.from_dict(view_key)
        with self._attributed("validate"):
            affected = self.db.execute(
                """
                UPDATE materialized_view mv SET status = 'validated'
                  FROM materialized_view_active ap
                 WHERE mv.anime_id = %s AND mv.boundary_n = %s AND mv.lang = %s AND mv.block_type = %s
                   AND ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
                   AND ap.lang = mv.lang AND ap.block_type = mv.block_type
                   AND ap.active_version = mv.version
                   AND mv.status = 'draft'
                   AND mv.gate1_passed AND mv.gate2_passed AND NOT mv.signal_forward_bleed
                """,
                (key.anime_id, key.boundary_n, key.lang, key.block_type),
            )
        return affected == 1

    # ── 쓰기 계약 ① 상태 전이 조건부 UPDATE ──────────────────────────
    def promote_views(
        self,
        view_keys: Sequence[dict[str, Any]],
        target_status: str,
        actor_name: str,
        reason: str | None = None,
        *,
        at: datetime,
    ) -> PromoteResult:
        """조건부 전이 — 가드·전체 원자성은 `contract.promote_views`가 집행한다.

        일괄 승인의 중복 4튜플 거부·전이 수 재검도 함수 본문 몫이다(요청 수 ≠ 전이 수 → 빈 배열).
        여기서 미리 거르면 거부 근거가 두 곳으로 갈린다 — 어휘 검증만 하고 나머지는 넘긴다.
        예외 하나만 번역한다: 동반 승인 거부(0156 — 원어 형제가 승인 가능 상태가 아님)는 상태
        유래 거부라 파이썬 선행 검증으로 맞출 수 없으므로, SQL RAISE를 받아 인메모리와 같은
        `ContractEnumError`로 되던진다(어댑터 교체 시 예외 처리 동형 — 모듈 규약).
        """
        enums.require(target_status, tuple(state_machine.FROM_STATUS), "target_status")
        actor_name = enums.require_actor_name(actor_name, "판정자 이름")
        try:
            rows = self.db.fetchall(
                "SELECT anime_id, boundary_n, lang, block_type"
                " FROM contract.promote_views(%s, %s, %s, %s)",
                (json_value(list(view_keys)), target_status, actor_name, reason),
            )
        except Exception as exc:
            import psycopg  # 지연 import — 이 예외가 났다는 것은 psycopg가 이미 로드됐다는 뜻이다.

            if isinstance(exc, psycopg.errors.RaiseException) and "동반 승인 불가" in str(exc):
                raise enums.ContractEnumError(str(exc.diag.message_primary or exc)) from exc
            raise
        return PromoteResult(transitioned=tuple(_view_key_of(r) for r in rows))

    def confirm_quarantine_hold(
        self, view_keys: Sequence[dict[str, Any]], actor_name: str, *, at: datetime
    ) -> tuple[ViewKey, ...]:
        """검역 유지 확인 — 상태 전이 없이 확인자·시각만 남긴다(정탐 라벨 수확 채널)."""
        actor_name = enums.require_actor_name(actor_name, "확인자 이름")
        rows = self.db.fetchall(
            "SELECT anime_id, boundary_n, lang, block_type"
            " FROM contract.confirm_quarantine_hold(%s, %s)",
            (json_value(list(view_keys)), actor_name),
        )
        return tuple(_view_key_of(r) for r in rows)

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
        """반려 = 강등 전이 + 명령 적재를 **한 트랜잭션**으로 커밋(판정 유실 방지).

        스토어의 커넥션은 스레드당 하나라 두 문장이 같은 트랜잭션에 든다 — 명령 적재가 형태 검증에
        걸려 터지면 강등도 함께 롤백된다(강등만 남고 무엇을 고쳐야 하는지가 사라지는 상태 방지).
        스포일러 의심은 강등 대신 즉시 내림이다.
        """
        demote_target = "hidden" if command_type == "soft_hide" else "draft"
        with self.db.transaction():
            demoted = self.promote_views(view_keys, demote_target, actor_name, reason, at=at)
            command_id = self.enqueue_review_command(
                command_type,
                target_key,
                correction,
                reason,
                actor_name=actor_name,
                at=at,
                instruction=instruction,
            )
        return command_id, demoted.transitioned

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
        """명령 적재 — 형태 검증·작품 해소·INSERT는 `contract.enqueue_review_command`가 집행한다.

        파이썬 어휘 검증을 먼저 한 번 거치는 이유는 거부 형태를 어댑터 간에 맞추기 위해서다: 같은
        잘못된 입력에 인메모리는 `ContractEnumError`, PG는 psycopg 예외를 내면 소비자가 어댑터를
        갈아 끼울 때 예외 처리를 다시 써야 한다. SQL 검증은 그대로 최후 방어선으로 남는다
        (어드민은 이 어댑터를 거치지 않고 함수를 직접 부른다).
        """
        actor_name = enums.require_actor_name(actor_name, "판정자 이름")
        enums.validate_target_key(command_type, target_key)
        enums.validate_correction(command_type, correction, target_key)
        clean_instruction = enums.validate_instruction(command_type, instruction)
        row = self.db.fetchone(
            "SELECT contract.enqueue_review_command(%s, %s, %s, %s, %s, %s) AS command_id",
            (
                command_type,
                json_value(dict(target_key)),
                json_value(dict(correction)) if correction is not None else None,
                reason,
                actor_name,
                clean_instruction,
            ),
        )
        if row is None:  # pragma: no cover - 함수는 항상 1행을 낸다(방어).
            msg = f"명령 적재가 id를 돌려주지 않았다: {command_type}"
            raise enums.ContractEnumError(msg)
        return _as_uuid(row["command_id"])

    def cancel_review_command(
        self,
        command_id: uuid.UUID,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """적재 취소 — 원자적 조건부 갱신은 `contract.cancel_review_command`가 집행한다.

        거부 갈래를 파이썬에서 한 번 먼저 거르는 이유는 거부 **형태**를 어댑터 간에 맞추기 위해서다:
        같은 입력에 인메모리는 `ContractEnumError`, PG는 psycopg 예외를 내면 소비자가 어댑터를 갈아
        끼울 때 예외 처리를 다시 써야 한다(적재 계약과 같은 관례). 판정의 권위는 그대로 SQL이다 —
        선행 조회와 갱신 사이에 소화가 끼면 함수의 행 잠금 판정이 최후 방어선으로 남는다.
        """
        actor_name = enums.require_actor_name(actor_name, "취소자 이름")
        row = self.db.fetchone(
            "SELECT fulfilled, canceled_at FROM review_command WHERE command_id = %s",
            (str(command_id),),
        )
        if row is None:
            msg = f"취소 대상 명령이 없다: {command_id}"
            raise enums.ContractEnumError(msg)
        if row["fulfilled"]:
            msg = (
                "이미 소화된 명령은 취소 대상이 아니다(회수는 역방향 명령 적재로 한다): "
                f"{command_id}"
            )
            raise enums.ContractEnumError(msg)
        return self._call_bool(
            "SELECT contract.cancel_review_command(%s, %s, %s) AS ok",
            (str(command_id), reason, actor_name),
        )

    # ── 잡 취소 요청(비종단 한정 — 상태 전이가 아니라 스탬프) ───────────
    def request_job_cancel(
        self,
        job_id: uuid.UUID,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """잡 취소 요청 — 원자적 조건부 스탬프는 `contract.request_job_cancel`이 집행한다.

        거부 갈래를 파이썬에서 먼저 한 번 거르는 이유는 거부 **형태**를 어댑터 간에 맞추기 위해서다
        (적재 취소와 같은 관례). 판정의 권위는 그대로 SQL이다 — 선행 조회와 갱신 사이에 러너의 종단
        전이가 끼면 함수의 행 잠금 판정이 최후 방어선으로 남는다.
        """
        actor_name = enums.require_actor_name(actor_name, "취소 요청자 이름")
        row = self.db.fetchone(
            "SELECT status FROM pipeline_job WHERE job_id = %s", (str(job_id),)
        )
        if row is None:
            msg = f"취소 요청 대상 잡이 없다: {job_id}"
            raise enums.ContractEnumError(msg)
        if row["status"] in enums.TERMINAL_JOB_STATUSES:
            msg = f"종단 잡은 취소 대상이 아니다(이미 {row['status']}로 끝났다): {job_id}"
            raise enums.ContractEnumError(msg)
        return self._call_bool(
            "SELECT contract.request_job_cancel(%s, %s, %s) AS ok",
            (str(job_id), actor_name, reason),
        )

    # ── 게시 억제 장부(내림의 영속·해제) ──────────────────────────────
    def suppressed_views(self, anime_id: int) -> tuple[ViewKey, ...]:
        """억제 중인 뷰 키 — 계약 뷰를 그대로 읽는다(raw 표 재조합 금지 규율).

        기록 자체는 내림 전이(`contract.promote_views`)가 남긴다. 어드민이 이 어댑터를 거치지 않고
        함수를 직접 불러도 장부가 서는 이유가 그것이다.
        """
        rows = self.db.fetchall(
            "SELECT anime_id, boundary_n, lang, block_type FROM contract.v_view_suppression"
            " WHERE anime_id = %s ORDER BY boundary_n, lang, block_type",
            (anime_id,),
        )
        return tuple(_view_key_of(r) for r in rows)

    def is_view_suppressed(self, view_key: dict[str, Any]) -> bool:
        """이 뷰가 억제 중인가 — 활성 억제의 부분 유니크 색인이 이 조회의 접근 경로다."""
        key = ViewKey.from_dict(view_key)
        row = self.db.fetchone(
            "SELECT 1 AS hit FROM contract.v_view_suppression"
            " WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s",
            (key.anime_id, key.boundary_n, key.lang, key.block_type),
        )
        return row is not None

    def release_suppression(
        self, view_key: dict[str, Any], actor_name: str, reason: str | None = None, *, at: datetime
    ) -> tuple[uuid.UUID, bool]:
        """해제 = 장부 해제 + 명령 적재를 **한 트랜잭션**으로 커밋(반려의 대칭 — 판단 유실 방지).

        스토어의 커넥션은 스레드당 하나라 두 문장이 같은 트랜잭션에 든다. 형태 검증을 먼저 거치는
        이유는 거부 형태를 어댑터 간에 맞추기 위해서다(다른 쓰기 계약과 같은 관례).
        """
        actor_name = enums.require_actor_name(actor_name, "해제자 이름")
        enums.validate_target_key("soft_hide_release", view_key)
        with self.db.transaction():
            row = self.db.fetchone(
                "SELECT contract.release_suppression(%s, %s, %s) AS released",
                (json_value(dict(view_key)), actor_name, reason),
            )
            command_id = self.enqueue_review_command(
                "soft_hide_release", view_key, None, reason, actor_name=actor_name, at=at
            )
        return command_id, bool(row is not None and row["released"])

    # ── 뷰 판(버전) 축 — 보관과 되돌리기 ──────────────────────────────
    def view_versions(self, anime_id: int) -> list[ViewVersionRow]:
        """그 작품의 뷰 판 전량 — 계약 뷰를 그대로 읽는다(raw 재조합 금지)."""
        rows = self.db.fetchall(
            "SELECT * FROM contract.v_view_versions WHERE anime_id = %s"
            " ORDER BY boundary_n, lang, block_type, version",
            (anime_id,),
        )
        return [
            ViewVersionRow(
                anime_id=int(r["anime_id"]),
                boundary_n=int(r["boundary_n"]),
                lang=str(r["lang"]),
                block_type=str(r["block_type"]),
                version=int(r["version"]),
                is_active=bool(r["is_active"]),
                status=str(r["status"]),
                input_hash=str(r["input_hash"]),
                generated_trace_id=r["generated_trace_id"],
                created_at=r["created_at"],
                approved_at=r["approved_at"],
                published_at=r["published_at"],
                version_published_at=r["version_published_at"],
                rolled_back_at=r["rolled_back_at"],
                rolled_back_by=r["rolled_back_by"],
                rollback_reason=r["rollback_reason"],
                payload=r["payload"],
                admin_edited=bool(r["admin_edited"]),
            )
            for r in rows
        ]

    def rollback_view(
        self,
        view_key: dict[str, Any],
        target_version: int,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """되돌리기 — 포인터 이동·즉시 게시·장부 기록은 `contract.rollback_view`가 한 문장으로 한다.

        거부 갈래를 파이썬에서 한 번 먼저 거르는 이유는 거부 **형태**를 어댑터 간에 맞추기 위해서다:
        같은 입력에 인메모리는 `ContractEnumError`, PG는 psycopg 예외를 내면 소비자가 어댑터를 갈아
        끼울 때 예외 처리를 다시 써야 한다(적재 취소 계약과 같은 관례). 판정의 권위는 그대로 SQL이다 —
        선행 조회와 이동 사이에 재물질화가 끼면 함수의 포인터 잠금 판정이 최후 방어선으로 남는다.
        """
        actor_name = enums.require_actor_name(actor_name, "되돌린 사람 이름")
        enums.validate_view_key(view_key, "rollback_view")
        if not isinstance(target_version, int) or isinstance(target_version, bool) or target_version < 1:
            msg = f"rollback_view 대상 판 번호는 1 이상의 정수다: {target_version!r}"
            raise enums.ContractEnumError(msg)
        self._reject_ineligible_rollback(view_key, target_version)
        return self._call_bool(
            "SELECT contract.rollback_view(%s, %s, %s, %s) AS ok",
            (json_value(dict(view_key)), target_version, actor_name, reason),
        )

    def _reject_ineligible_rollback(self, view_key: dict[str, Any], target_version: int) -> None:
        """자격 갈래를 SQL 함수와 **같은 문면**으로 먼저 거른다(거부 형태 정합)."""
        key = ViewKey.from_dict(view_key)
        rows = self.db.fetchall(
            "SELECT version, is_active, version_published_at FROM contract.v_view_versions"
            " WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s",
            (key.anime_id, key.boundary_n, key.lang, key.block_type),
        )
        if not rows:
            msg = f"되돌릴 뷰가 없다(산출된 적 없는 뷰): {view_key}"
            raise enums.ContractEnumError(msg)
        target = next((r for r in rows if int(r["version"]) == target_version), None)
        if any(r["is_active"] and int(r["version"]) == target_version for r in rows):
            msg = f"이미 활성인 판으로는 되돌릴 수 없다(판 {target_version} — 바뀌는 것이 없다)"
            raise enums.ContractEnumError(msg)
        if self.is_view_suppressed(view_key):
            msg = f"억제 중인 뷰는 되돌릴 수 없다(먼저 억제를 해제한다): {view_key}"
            raise enums.ContractEnumError(msg)
        if target is None:
            msg = f"그런 판이 없다: {view_key} 판 {target_version}"
            raise enums.ContractEnumError(msg)
        if target["version_published_at"] is None:
            msg = (
                f"게시를 거친 적 없는 판으로는 되돌릴 수 없다(판 {target_version} — 되돌리기는 "
                "그 즉시 게시본이 되므로 승인 절차를 우회하게 된다)"
            )
            raise enums.ContractEnumError(msg)

    def select_view_version(
        self,
        view_key: dict[str, Any],
        target_version: int,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """검수 대상 판 선택 — 포인터 이동과 이력 귀속은 `contract.select_view_version`이 한 문장으로 한다.

        되돌리기와 같은 이유로 거부 갈래를 파이썬에서 한 번 먼저 거른다(어댑터 간 거부 **형태**
        정합). 판정의 권위는 그대로 SQL이다 — 선행 조회와 이동 사이에 재물질화가 끼면 함수의 포인터
        잠금 판정이 최후 방어선으로 남는다.
        """
        actor_name = enums.require_actor_name(actor_name, "판을 고른 사람 이름")
        enums.validate_view_key(view_key, "select_view_version")
        if not isinstance(target_version, int) or isinstance(target_version, bool) or target_version < 1:
            msg = f"select_view_version 대상 판 번호는 1 이상의 정수다: {target_version!r}"
            raise enums.ContractEnumError(msg)
        self._reject_ineligible_selection(view_key, target_version)
        return self._call_bool(
            "SELECT contract.select_view_version(%s, %s, %s, %s) AS ok",
            (json_value(dict(view_key)), target_version, actor_name, reason),
        )

    def _reject_ineligible_selection(self, view_key: dict[str, Any], target_version: int) -> None:
        """자격 갈래를 SQL 함수와 **같은 문면·같은 순서**로 먼저 거른다(거부 형태 정합)."""
        key = ViewKey.from_dict(view_key)
        rows = self.db.fetchall(
            "SELECT version, is_active, status FROM contract.v_view_versions"
            " WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s",
            (key.anime_id, key.boundary_n, key.lang, key.block_type),
        )
        if not rows:
            msg = f"판을 고를 뷰가 없다(산출된 적 없는 뷰): {view_key}"
            raise enums.ContractEnumError(msg)
        active = next((r for r in rows if r["is_active"]), None)
        if active is not None and int(active["version"]) == target_version:
            msg = f"이미 활성인 판은 고를 수 없다(판 {target_version} — 바뀌는 것이 없다)"
            raise enums.ContractEnumError(msg)
        if self.is_view_suppressed(view_key):
            msg = f"억제 중인 뷰는 판을 고를 수 없다(먼저 억제를 해제한다): {view_key}"
            raise enums.ContractEnumError(msg)
        if active is not None and str(active["status"]) == "published":
            msg = (
                f"게시 중인 뷰는 판을 고를 수 없다(판 {int(active['version'])}이 나가는 중 — "
                f"되돌리기·내림 경로로 간다): {view_key}"
            )
            raise enums.ContractEnumError(msg)
        if not any(int(r["version"]) == target_version for r in rows):
            msg = f"그런 판이 없다: {view_key} 판 {target_version}"
            raise enums.ContractEnumError(msg)

    # ── 뷰 상태 전이 이력(자동 전이 포함 — 명령 장부와 다른 축) ────────
    def view_transitions(self, anime_id: int) -> list[ViewTransitionRow]:
        """그 작품의 전이 전량 — 계약 뷰를 그대로 읽는다(raw 재조합 금지).

        기록 자체는 표에 붙은 포착 트리거(0111)가 남긴다. 어드민이 이 어댑터를 거치지 않고 계약
        함수를 직접 불러도 이력이 서는 이유가 그것이다(억제 장부와 같은 계보).

        정렬 축은 시각이 아니라 번호다 — 한 트랜잭션 안의 여러 전이는 `now()`가 전부 같다.
        """
        rows = self.db.fetchall(
            "SELECT * FROM contract.v_view_transition WHERE anime_id = %s ORDER BY transition_id",
            (anime_id,),
        )
        return [
            ViewTransitionRow(
                transition_id=int(r["transition_id"]),
                anime_id=int(r["anime_id"]),
                boundary_n=int(r["boundary_n"]),
                lang=str(r["lang"]),
                block_type=str(r["block_type"]),
                version=int(r["version"]),
                to_status=str(r["to_status"]),
                actor=str(r["actor"]),
                cause=str(r["cause"]),
                from_status=r["from_status"],
                reason=r["reason"],
                occurred_at=r["occurred_at"],
            )
            for r in rows
        ]

    # ── 승인 승계 판정(재물질화 뷰 — 파이프라인) ──────────────────────
    def apply_succession(
        self, view_key: dict[str, Any], succession_input: SuccessionInput, *, at: datetime
    ) -> SuccessionDecision:
        """승계 판정을 행에 적용한다 — 판정 자체는 파이썬 정본(`judge_succession`)이 내린다.

        재물질화는 뷰를 draft로 내려놓고 가므로, 이 적용이 없으면 데이터-only 변경(링크 승인·회차명
        교정)까지 전건 재승인을 부른다. 승계 성립분만 승인 시각을 새로 찍는다 — 그 값이 승격 큐의
        노출 조건이고, 강등·재승인 대기분은 큐에 들어가면 안 된다.

        대상 행이 없으면 판정만 돌려준다(위장 성공 금지 — 없는 뷰에 승계를 적용했다고 말하지 않는다).
        """
        decision = judge_succession(succession_input)
        if decision.outcome is SuccessionOutcome.NOT_APPLICABLE:
            return decision
        key = ViewKey.from_dict(view_key)
        succeeded = decision.outcome is SuccessionOutcome.SUCCEED
        with self._attributed("succession"):
            self.db.execute(
                """
                UPDATE materialized_view mv
                   SET status = %s,
                       is_succession = %s,
                       succession_from_source = %s,
                       approved_at = CASE WHEN %s THEN %s ELSE mv.approved_at END
                  FROM materialized_view_active ap
                 WHERE mv.anime_id = %s AND mv.boundary_n = %s AND mv.lang = %s AND mv.block_type = %s
                   AND ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
                   AND ap.lang = mv.lang AND ap.block_type = mv.block_type
                   AND ap.active_version = mv.version
                """,
                (
                    decision.result_status,
                    succeeded,
                    # 기계 승계(원천 상태 유래) 표식 — raw 전용(노출 컬럼 연기). 사람 해소분 승계와
                    # 감사에서 갈린다(사람이 이 번역 문장을 직접 본 적이 없다는 뜻).
                    succeeded and decision.from_source,
                    succeeded,
                    at,
                    key.anime_id,
                    key.boundary_n,
                    key.lang,
                    key.block_type,
                ),
            )
        return decision

    # ── 읽기 뷰 ─────────────────────────────────────────────────────
    def review_queue(
        self, anime_id: int, *, status: str | None = None, signals_only: bool = False
    ) -> list[ReviewQueueRow]:
        clauses = ["anime_id = %s"]
        args: list[Any] = [anime_id]
        if status is not None:
            clauses.append("status = %s")
            args.append(status)
        if signals_only:  # 신호 붙은 뷰만(clean 제외) — 뷰 컬럼 목록과 같은 6종.
            clauses.append("(" + " OR ".join(_SIGNAL_COLUMNS) + ")")
        rows = self.db.fetchall(
            f"SELECT * FROM contract.v_review_queue WHERE {' AND '.join(clauses)}"
            " ORDER BY boundary_n, lang, block_type",
            args,
        )
        return [
            ReviewQueueRow(
                anime_id=int(r["anime_id"]),
                boundary_n=int(r["boundary_n"]),
                lang=str(r["lang"]),
                block_type=str(r["block_type"]),
                status=str(r["status"]),
                payload_preview=dict(r["payload_preview"] or {}),
                mask_token_count=int(r["mask_token_count"]),
                masked_surfaces=tuple(r["masked_surfaces"] or ()),
                released_by=r["released_by"],
                released_at=r["released_at"],
                quarantine_confirmed_by=r["quarantine_confirmed_by"],
                quarantine_confirmed_at=r["quarantine_confirmed_at"],
                quality_decision=r["quality_decision"],
                quality_stop_reason=r["quality_stop_reason"],
                quality_findings=tuple(r["quality_findings"] or ()),
                harness_reason_code=r["harness_reason_code"],
                harness_reason_detail=r["harness_reason_detail"],
                forward_bleed_reason_code=r["forward_bleed_reason_code"],
                forward_bleed_reason_detail=r["forward_bleed_reason_detail"],
                advisory_score_reason_code=r["advisory_score_reason_code"],
                advisory_score_reason_detail=r["advisory_score_reason_detail"],
                # 0158·0159 가산 4열 — 선언만 있고 리더가 안 채워 파이썬 소비자가 항상 None을
                # 보던 죽은 배선(실런 점검 발견). 어드민(자바)은 뷰를 직접 읽어 무영향이었다.
                forward_bleed_evidence_facts=tuple(r["forward_bleed_evidence_facts"] or ()),
                source_quality_decision=r["source_quality_decision"],
                source_quality_stop_reason=r["source_quality_stop_reason"],
                source_quality_findings=tuple(r["source_quality_findings"] or ()),
                isolation_reason_code=r["isolation_reason_code"],
                isolation_reason_detail=r["isolation_reason_detail"],
                generated_trace_id=r["generated_trace_id"],
                payload_len=int(r["payload_len"] or 0),
                version=int(r["version"]),
                admin_edited=bool(r["admin_edited"]),
                rebuild_pending=bool(r["rebuild_pending"]),
                rebuild_pending_at=r["rebuild_pending_at"],
                **{col: bool(r[col]) for col in _SIGNAL_COLUMNS},
            )
            for r in rows
        ]

    def promotion_queue(self, anime_id: int | None = None) -> list[PromotionQueueRow]:
        where = "" if anime_id is None else " WHERE anime_id = %s"
        args: tuple[Any, ...] = () if anime_id is None else (anime_id,)
        rows = self.db.fetchall(
            f"SELECT * FROM contract.v_promotion_queue{where}"
            " ORDER BY anime_id, boundary_n, lang, block_type",
            args,
        )
        return [
            PromotionQueueRow(
                anime_id=int(r["anime_id"]),
                boundary_n=int(r["boundary_n"]),
                lang=str(r["lang"]),
                block_type=str(r["block_type"]),
                payload=dict(r["payload"] or {}),  # 무변환 복사 대상(승격 시점 필터링 없음)
                input_hash=str(r["input_hash"]),
                approved_at=r["approved_at"],
                is_succession=bool(r["is_succession"]),
            )
            for r in rows
        ]

    def glossary_entries(self, anime_id: int) -> list[GlossaryEntryRow]:
        rows = self.db.fetchall(
            "SELECT * FROM contract.v_glossary WHERE anime_id = %s"
            " ORDER BY exposure_count DESC, entity_id",  # 동률 안정 정렬(뷰엔 lang 컬럼이 없다)
            (anime_id,),
        )
        return [
            GlossaryEntryRow(
                entity_id=str(r["entity_id"]),
                anime_id=int(r["anime_id"]),
                surface_en=str(r["surface_en"]),
                display_ko=r["display_ko"],
                is_person=bool(r["is_person"]),
                provenance=str(r["provenance"]),
                match_stage=str(r["match_stage"]),
                exposure_count=int(r["exposure_count"]),
                # 검수 필요 여부는 뷰가 낸 값을 그대로 나른다 — 여기서 술어를 다시 쓰면 화면과 SQL의
                # 판정이 두 벌이 되고, 그 순간 「봐야 할 등재」의 수가 읽는 경로마다 갈린다.
                needs_review=bool(r["needs_review"]),
                # 집계라 NULL이 정상값이다 — 참조가 없는 엔트리를 0으로 접으면 "0화 등장"이 된다.
                first_appearance_ordinal=(
                    None
                    if r["first_appearance_ordinal"] is None
                    else int(r["first_appearance_ordinal"])
                ),
                canon_conflict=r["canon_conflict"],
                # 철회 갈래도 뷰가 낸 산출값을 그대로 나른다(스탬프 조합을 여기서 다시 하지 않는다).
                is_withdrawn=bool(r["is_withdrawn"]),
                withdrawn_at=r["withdrawn_at"],
                withdrawn_by=r["withdrawn_by"],
                withdraw_reason=r["withdraw_reason"],
            )
            for r in rows
        ]

    def canon_review_queue(self, anime_id: int) -> list[CanonReviewRow]:
        rows = self.db.fetchall(
            "SELECT * FROM contract.v_canon_review_queue WHERE anime_id = %s"
            " ORDER BY boundary_n, block_type, lang",  # 뷰 정렬과 같은 축(작품 안에서 안정).
            (anime_id,),
        )
        return [
            CanonReviewRow(
                anime_id=int(r["anime_id"]),
                boundary_n=int(r["boundary_n"]),
                lang=str(r["lang"]),
                block_type=str(r["block_type"]),
                status=str(r["status"]),
                canon_reason_code=str(r["canon_reason_code"]),
                # JSONB 목록은 그대로 나른다 — 여기서 형태를 바꾸면 기록한 관측과 화면이 갈린다.
                canon_misses=list(r["canon_misses"] or []),
                canon_ambiguous=list(r["canon_ambiguous"] or []),
                canon_style_endings=list(r["canon_style_endings"] or []),
                canon_conflicts=list(r["canon_conflicts"] or []),
                canon_lines=list(r["canon_lines"] or []),
                observed_at=r["observed_at"],
            )
            for r in rows
        ]

    def enrichment_queue(self, anime_id: int) -> list[EnrichmentQueueRow]:
        rows = self.db.fetchall(
            "SELECT * FROM contract.v_enrichment_queue WHERE anime_id = %s ORDER BY candidate_id",
            (anime_id,),
        )
        return [
            EnrichmentQueueRow(
                candidate_id=_as_uuid(r["candidate_id"]),
                anime_id=int(r["anime_id"]),
                episode_n=int(r["episode_n"]),
                block_type=str(r["block_type"]),
                confidence_score=as_float(r["confidence_score"]),
                condition_line_cite=bool(r["condition_line_cite"]),
                condition_confidence=bool(r["condition_confidence"]),
                condition_no_forward_bleed=bool(r["condition_no_forward_bleed"]),
                condition_harness=bool(r["condition_harness"]),
                condition_no_new_entity=bool(r["condition_no_new_entity"]),
                # 내용 축은 뷰가 실어 주는 그대로 나른다 — 여기서 다듬으면 저장된 후보와 화면이 갈린다.
                candidate_content=str(r["candidate_content"]),
                candidate_payload=dict(r["candidate_payload"] or {}),
                citation_lines=[int(line) for line in r["citation_lines"] or []],
                entity_refs=[str(ref) for ref in r["entity_refs"] or []],
                threshold_t=as_float(r["threshold_t"]),
                harness_stop_reason=r["harness_stop_reason"],
                harness_findings=list(r["harness_findings"] or []),
                target_label=r["target_label"],
            )
            for r in rows
        ]

    def source_mappings(self, anime_id: int) -> list[SourceMappingRow]:
        rows = self.db.fetchall(
            "SELECT * FROM contract.v_source_mapping WHERE anime_id = %s"
            " ORDER BY source, source_key",
            (anime_id,),
        )
        return [
            SourceMappingRow(
                anime_id=int(r["anime_id"]),
                source=str(r["source"]),
                source_key=str(r["source_key"]),
                # 붙었는지·어디에 붙었는지·누가 붙였는지는 전부 뷰가 낸 값이다(판정 재구현 금지).
                episode_ordinal=(
                    None if r["episode_ordinal"] is None else int(r["episode_ordinal"])
                ),
                mapping_state=str(r["mapping_state"]),
                correction_channel=r["correction_channel"],
                marker=r["marker"],
                source_revision=r["source_revision"],
                # 뷰가 싣는 소스측 제목·방영일은 어드민이 「이 항목이 무슨 회차인가」를 판단하는
                # 유일한 재료다 — 여기서 안 실으면 프로덕션 화면만 내부 식별 코드로 되돌아간다.
                source_title_en=r["source_title_en"],
                source_title_ko=r["source_title_ko"],
                source_air_date=r["source_air_date"],
                command_type=str(r["command_type"]),
            )
            for r in rows
        ]

    def subtitle_mapping(self, anime_id: int) -> list[SubtitleMappingRow]:
        """v_subtitle_mapping — 붙은 매핑 + 검수 대상 한 표면(갈래는 status 한 축)."""
        rows = self.db.fetchall(
            "SELECT * FROM contract.v_subtitle_mapping WHERE anime_id = %s"
            " ORDER BY source, entry, file",
            (anime_id,),
        )
        return [
            SubtitleMappingRow(
                anime_id=int(r["anime_id"]),
                source=str(r["source"]),
                entry=str(r["entry"]),
                file=str(r["file"]),
                episode_ordinal=None if r["episode_ordinal"] is None else int(r["episode_ordinal"]),
                mapping_state=str(r["mapping_state"]),
                correction_channel=r["correction_channel"],
                parser_candidates=list(r["parser_candidates"]) if r["parser_candidates"] else None,
                entry_url=r["entry_url"],
                file_url=r["file_url"],
                command_type=str(r["command_type"]),
            )
            for r in rows
        ]

    def subtitle_absence_queue(self, anime_id: int) -> list[SubtitleAbsenceQueueRow]:
        rows = self.db.fetchall(
            "SELECT * FROM contract.v_subtitle_absence_queue WHERE anime_id = %s"
            " ORDER BY source, episode_ordinal",
            (anime_id,),
        )
        return [
            SubtitleAbsenceQueueRow(
                anime_id=int(r["anime_id"]),
                source=str(r["source"]),
                episode_ordinal=int(r["episode_ordinal"]),
                candidate_count=int(r["candidate_count"]),
                marker=str(r["marker"]),
                is_confirmed=bool(r["is_confirmed"]),
                source_entry=str(r["source_entry"]),
                source_entry_url=str(r["source_entry_url"]),
            )
            for r in rows
        ]

    def subtitle_derive_signals(self, anime_id: int) -> list[SubtitleDeriveSignalRow]:
        rows = self.db.fetchall(
            "SELECT * FROM contract.v_subtitle_derive_signal WHERE anime_id = %s"
            " ORDER BY episode_ordinal",
            (anime_id,),
        )
        return [
            SubtitleDeriveSignalRow(
                anime_id=int(r["anime_id"]),
                episode_ordinal=int(r["episode_ordinal"]),
                status=str(r["status"]),
                is_fallback=bool(r["is_fallback"]),
                isolated=bool(r["isolated"]),
                recall_signal=bool(r["recall_signal"]),
                recall_ratio=as_float(r["recall_ratio"]),
                recall_signal_ratio=as_float(r["recall_signal_ratio"]),
                dialogue_line_count=int(r["dialogue_line_count"]),
                fact_count=int(r["fact_count"]),
                track=r["track"],
                marker=str(r["marker"]),
            )
            for r in rows
        ]

    def anime_meta(self, anime_id: int) -> list[AnimeMetaRow]:
        """작품 대표 행(회차 없음) + 회차 행 — 대표 행이 먼저, 회차는 통산 순(소비자 페이지네이션 안정)."""
        rows = self.db.fetchall(
            "SELECT * FROM contract.v_anime_meta WHERE anime_id = %s"
            " ORDER BY episode_ordinal NULLS FIRST",
            (anime_id,),
        )
        return [
            AnimeMetaRow(
                anime_id=int(r["anime_id"]),
                title_native=r["title_native"],
                title_romaji=r["title_romaji"],
                title_english=r["title_english"],
                title_ko=r["title_ko"],
                title_ko_provenance=r["title_ko_provenance"],
                title_ko_missing=bool(r["title_ko_missing"]),
                roster_resolution=dict(r["roster_resolution"]) if r["roster_resolution"] else None,
                episode_ordinal=None if r["episode_ordinal"] is None else int(r["episode_ordinal"]),
                episode_title_en=r["episode_title_en"],
                episode_title_en_provenance=r["episode_title_en_provenance"],
                episode_title_ko=r["episode_title_ko"],
                episode_title_ko_provenance=r["episode_title_ko_provenance"],
            )
            for r in rows
        ]

    def title_ko_missing_count(self, anime_ids: Sequence[int]) -> int:
        """KO 타이틀 미확보 잔량 — **작품 대표 행만** 센다(회차 수만큼 부풀지 않게)."""
        ids = [int(a) for a in anime_ids]
        if not ids:
            return 0
        row = self.db.fetchone(
            "SELECT count(*) AS n FROM contract.v_anime_meta"
            " WHERE anime_id = ANY(%s) AND episode_ordinal IS NULL AND title_ko_missing",
            (ids,),
        )
        return 0 if row is None else int(row["n"])

    def song_links(
        self,
        anime_id: int,
        *,
        now: datetime,
        status: str | None = None,
        verify_state: str | None = None,
    ) -> list[SongLinkRow]:
        """곡별 링크 전량·상태·재검증 상태. 필터: status·verify_state.

        재검증 상태만 뷰 산출값을 쓰지 않고 주입 시각으로 다시 낸다 — 뷰의 CASE는 서버 `now`를
        보므로 호출자가 넘긴 시각을 반영할 길이 없고, 그 값을 조용히 버리면 판정 시점이 호출자가
        믿는 것과 달라진다. 판정식 자체는 인메모리와 같은 함수를 쓴다(식을 새로 쓰지 않는다).
        """
        if status is not None:
            enums.require(status, enums.LINK_STATUSES, "status")
        if verify_state is not None:
            enums.require(verify_state, enums.LINK_VERIFY_STATES, "verify_state")
        rows = self.db.fetchall(
            """
            SELECT q.*, sl.external_id, sl.verify_failed
              FROM contract.v_song_link q
              JOIN song_link sl ON sl.link_id = q.link_id
             WHERE q.anime_id = %s
            """,
            (anime_id,),
        )
        queue = [
            SongLinkRow(
                link_id=_as_uuid(r["link_id"]),
                anime_id=int(r["anime_id"]),
                song_key=str(r["song_key"]),
                song_title=str(r["song_title"]),
                artist=r["artist"],
                platform=str(r["platform"]),
                url=r["url"],
                match_score=as_float(r["match_score"]),
                status=str(r["status"]),
                last_verified_at=r["last_verified_at"],
                verify_due_at=r["verify_due_at"],
                verify_state=verify_state_of(_VerifyProbe(r), now=now),
                platform_degraded=bool(r["platform_degraded"]),
            )
            for r in rows
        ]
        if status is not None:
            queue = [r for r in queue if r.status == status]
        if verify_state is not None:
            queue = [r for r in queue if r.verify_state == verify_state]
        return queue

    def song_review_queue(self, anime_id: int) -> list[SongReviewRow]:
        """v_song_review_queue — 곡 목록 + 카탈로그 미해석 줄.

        정렬 축은 인메모리와 같다: 자산이 첫 등장 순으로 먼저, 미해석 줄이 뒤. 곡명 비교는
        `COLLATE "C"`(코드포인트)여야 파이썬 정렬과 같은 순서가 된다 — DB 콜레이션은 대소문자·
        구두점을 접어 검수 화면의 행 순서가 저장 매체에 따라 달라진다.
        """
        rows = self.db.fetchall(
            """
            SELECT * FROM contract.v_song_review_queue
             WHERE anime_id = %s
             ORDER BY (issue IS NOT NULL), start_ordinal, title COLLATE "C", kind COLLATE "C"
            """,
            (anime_id,),
        )
        return [
            SongReviewRow(
                anime_id=int(r["anime_id"]),
                title=str(r["title"]),
                kind=str(r["kind"]),
                artist=str(r["artist"]),
                start_ordinal=None if r["start_ordinal"] is None else int(r["start_ordinal"]),
                end_ordinal=None if r["end_ordinal"] is None else int(r["end_ordinal"]),
                episode_range=str(r["episode_range"]),
                provenance=str(r["provenance"]),
                issue=r["issue"],
                actor_name=r["actor_name"],
            )
            for r in rows
        ]

    def summary_isolations(self, anime_id: int) -> list[SummaryIsolationRow]:
        """v_summary_isolation — 폐기된 요약의 경계와 갈래. 정렬은 생산자 조회와 같은 축."""
        rows = self.db.fetchall(
            "SELECT * FROM contract.v_summary_isolation WHERE anime_id = %s"
            " ORDER BY kind, unit_id, boundary_n",
            (anime_id,),
        )
        return [
            SummaryIsolationRow(
                anime_id=int(r["anime_id"]),
                kind=str(r["kind"]),
                unit_id=str(r["unit_id"]),
                boundary_n=int(r["boundary_n"]),
                reason=r["reason"],
                leaked_names=tuple(r["leaked_names"] or ()),
            )
            for r in rows
        ]

    def glossary_manual_terms(self, anime_id: int) -> list[ManualTermRow]:
        """v_glossary_manual_term — 등재 현황(정규화 표면 순 — 같은 표면의 변형이 붙어 보인다).

        철회분도 스탬프와 함께 실린다(파이프라인 소비 모수와 다른 축) — 재등재가 곧 철회 해제라
        「무엇을 물렀나」가 이 화면의 판단 재료다.
        """
        rows = self.db.fetchall(
            "SELECT * FROM contract.v_glossary_manual_term WHERE anime_id = %s ORDER BY surface_key",
            (anime_id,),
        )
        return [
            ManualTermRow(
                anime_id=int(r["anime_id"]),
                surface_en=str(r["surface_en"]),
                surface_key=str(r["surface_key"]),
                display_ko=str(r["display_ko"]),
                actor_name=r["actor_name"],
                created_at=r["created_at"],
                updated_at=r["updated_at"],
                is_withdrawn=bool(r["is_withdrawn"]),
                withdrawn_at=r["withdrawn_at"],
                withdrawn_by=r["withdrawn_by"],
                withdraw_reason=r["withdraw_reason"],
            )
            for r in rows
        ]

    def admin_activity(self, anime_id: int, *, state: str | None = None) -> list[AdminActivityRow]:
        """v_admin_activity — 어드민 명령 활동 기록(최신 적재 순).

        갈래 필터는 뷰의 산출 컬럼을 그대로 쓴다(파이썬에서 다시 계산하지 않는다 — 두 벌이 갈리면
        같은 명령이 어댑터마다 다른 갈래로 보인다). 동률 정렬 축은 명령 id다(화면 행 순서 안정).
        """
        clauses = ["anime_id = %s"]
        args: list[Any] = [anime_id]
        if state is not None:
            enums.require(state, enums.ACTIVITY_STATES, "activity_state")
            clauses.append("activity_state = %s")
            args.append(state)
        rows = self.db.fetchall(
            f"SELECT * FROM contract.v_admin_activity WHERE {' AND '.join(clauses)}"
            " ORDER BY created_at DESC, command_id DESC",
            args,
        )
        return [
            AdminActivityRow(
                command_id=_as_uuid(r["command_id"]),
                anime_id=int(r["anime_id"]),
                command_type=str(r["command_type"]),
                target_key=dict(r["target_key"] or {}),
                correction=dict(r["correction"]) if r["correction"] else None,
                prior=dict(r["prior"]) if r["prior"] else None,
                instruction=r["instruction"],
                reason=r["reason"],
                actor_name=str(r["actor_name"]),
                created_at=r["created_at"],
                fulfilled=bool(r["fulfilled"]),
                fulfilled_at=r["fulfilled_at"],
                canceled_at=r["canceled_at"],
                canceled_by=r["canceled_by"],
                cancel_reason=r["cancel_reason"],
                activity_state=str(r["activity_state"]),
                last_digest_failure=r["last_digest_failure"],
                last_digest_failed_at=r["last_digest_failed_at"],
            )
            for r in rows
        ]

    def onboarding_registration(self, anime_id: int) -> RegistrationRow | None:
        """v_onboarding_registration — 등록 설정·등록자·철회 스탬프(미등록이면 None)."""
        row = self.db.fetchone(
            "SELECT * FROM contract.v_onboarding_registration WHERE anime_id = %s", (anime_id,)
        )
        if row is None:
            return None
        return RegistrationRow(
            anime_id=int(row["anime_id"]),
            wiki_entrypoint=str(row["wiki_entrypoint"] or ""),
            block_selection=tuple(row["block_selection"] or ()),
            source_toggles=dict(row["source_toggles"] or {}),
            anilist_media_ids=tuple(row["anilist_media_ids"] or ()),
            tmdb_series_id=None if row["tmdb_series_id"] is None else int(row["tmdb_series_id"]),
            music_source=str(row["music_source"]),
            actor_name=row["actor_name"],
            updated_at=row["updated_at"],
            is_withdrawn=bool(row["is_withdrawn"]),
            withdrawn_at=row["withdrawn_at"],
            withdrawn_by=row["withdrawn_by"],
            withdraw_reason=row["withdraw_reason"],
            use_subtitle=bool(row["use_subtitle"]),
            subtitle_basis_ordinals=tuple(row["subtitle_basis_ordinals"] or ()),
            subtitle_basis_from=row["subtitle_basis_from"],
        )

    # ── 쓰기 계약 ④⑤⑥ 즉시 반영 표면 ────────────────────────────────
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
        """메타 수기 교정 — 즉시 UPDATE + 수기 출처 + 교정 마커. 파급은 다음 증분 잡 몫이다."""
        actor_name = enums.require_actor_name(actor_name, "판정자 이름")
        enums.require(field, enums.META_CORRECTION_FIELDS, "correct_anime_meta.field")
        if not value or not value.strip():
            msg = f"교정 값이 비었다(계약 ④ 검증): field={field}"
            raise enums.ContractEnumError(msg)
        if field in enums.META_EPISODE_CORRECTION_FIELDS and episode_ordinal is None:
            msg = f"{field} 교정은 episode_ordinal 필수(계약 ④ 검증)"
            raise enums.ContractEnumError(msg)
        return self._call_bool(
            "SELECT contract.correct_anime_meta(%s, %s, %s, %s, %s) AS ok",
            (anime_id, field, value, episode_ordinal, actor_name),
        )

    def register_manual_term(
        self, anime_id: int, surface_en: str, display_ko: str, *, actor_name: str, at: datetime
    ) -> bool:
        """비인물 KO 표기 수기 등재·교정 — 즉시 upsert(교정 = 같은 표면 재등록)."""
        actor_name = enums.require_actor_name(actor_name, "등재자 이름")
        if not surface_en or not surface_en.strip():
            msg = "등재 표면이 비었다(계약 ⑤ 검증)"
            raise enums.ContractEnumError(msg)
        if not display_ko or not display_ko.strip():
            msg = f"등재 표기가 비었다(계약 ⑤ 검증): surface_en={surface_en}"
            raise enums.ContractEnumError(msg)
        return self._call_bool(
            "SELECT contract.register_manual_term(%s, %s, %s, %s) AS ok",
            (anime_id, surface_en, display_ko, actor_name),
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
        """수기 사전 등재 철회 — 표시·거부 규칙은 철회 함수(0103)가 집행한다.

        미등재 표면의 거부 형태를 어댑터 간에 맞추려고 대상 존재만 먼저 본다(등록 철회와 같은 관례).
        대조 축은 원 표면이 아니라 정규화 표면이다 — 어드민이 「Red-Line」으로 물러도 「Red Line」
        등재를 지목해야 하고, 그 접기 규칙의 정본은 저장 쪽(생성 열)과 같은 파이썬 정규화다.

        `at`은 결정적 기판 전용이고 PG 경로는 서버 now가 시각을 찍는다(다른 쓰기 계약과 동일).
        """
        actor_name = enums.require_actor_name(actor_name, "철회자 이름")
        if not surface_en or not surface_en.strip():
            msg = "철회 표면이 비었다(계약 ⑤ 검증)"
            raise enums.ContractEnumError(msg)
        row = self.db.fetchone(
            "SELECT 1 AS hit FROM glossary_manual_term"
            " WHERE anime_id = %s AND surface_key = %s",
            (anime_id, normalize_surface_key(surface_en)),
        )
        if row is None:
            msg = f"등재되지 않은 표면은 철회할 수 없다: anime_id={anime_id}, surface_en={surface_en}"
            raise enums.ContractEnumError(msg)
        return self._call_bool(
            "SELECT contract.withdraw_manual_term(%s, %s, %s, %s) AS ok",
            (anime_id, surface_en, actor_name, reason),
        )

    def withdraw_glossary_entry(
        self,
        anime_id: int,
        entity_id: str,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """글로서리 등재 철회 — 표시·거부 규칙은 철회 함수(0121)가 집행한다.

        미등재 대상의 거부 형태를 어댑터 간에 맞추려고 대상 존재만 먼저 본다(수기 사전 철회와 같은
        관례). 대조 축은 raw 표가 아니라 계약 뷰다 — 어드민이 화면에서 고른 행이 그 표면의 행이고,
        raw를 여기서 읽으면 이 어댑터만 부패 방지 계층을 우회한다.

        `at`은 결정적 기판 전용이고 PG 경로는 서버 now가 시각을 찍는다(다른 쓰기 계약과 동일).
        """
        actor_name = enums.require_actor_name(actor_name, "철회자 이름")
        if not entity_id or not entity_id.strip():
            msg = "철회 대상 키가 비었다(계약 검증)"
            raise enums.ContractEnumError(msg)
        row = self.db.fetchone(
            "SELECT 1 AS hit FROM contract.v_glossary WHERE anime_id = %s AND entity_id = %s",
            (anime_id, entity_id.strip()),
        )
        if row is None:
            msg = f"등재되지 않은 대상은 철회할 수 없다: anime_id={anime_id}, entity_id={entity_id}"
            raise enums.ContractEnumError(msg)
        return self._call_bool(
            "SELECT contract.withdraw_glossary_entry(%s, %s, %s, %s) AS ok",
            (anime_id, entity_id, actor_name, reason),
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
        at: datetime,
    ) -> bool:
        """작품 등록·재등록 — 즉시 upsert. 거부 18종·형태 검증은 등록 함수(0069)가 집행한다.

        `at`은 결정적 기판 전용이고 PG 경로는 서버 now가 시각을 찍는다(다른 쓰기 계약과 동일).
        `music_source` 미지정은 **명명 인자 생략**으로 함수 기본값('none')에 맡긴다 — 어댑터가 값을
        지어내면(NULL 전달 포함) 기본값의 정본이 함수와 어댑터 두 곳으로 갈라진다. `use_subtitle`·
        `subtitle_basis` 미지정도 같은 이유로 생략한다(함수가 저장값을 유지한다).
        """
        actor_name = enums.require_actor_name(actor_name, "등록자 이름")
        named = {
            "anime_id": (anime_id, "%s"),
            "wiki_entrypoint": (wiki_entrypoint, "%s"),
            "block_selection": (list(block_selection), "%s"),
            "anilist_media_ids": (json_value(list(anilist_media_ids)), "%s::jsonb"),
            "tmdb_series_id": (tmdb_series_id, "%s"),
            "source_toggles": (json_value(source_toggles), "%s::jsonb"),
            "actor_name": (actor_name, "%s"),
        }
        if music_source is not None:
            named["music_source"] = (music_source, "%s")
        if enums.validate_use_subtitle(use_subtitle) is not None:
            named["use_subtitle"] = (use_subtitle, "%s")
        if (basis := enums.validate_subtitle_basis(subtitle_basis)) is not None:
            named["subtitle_basis"] = (
                json_value({"ordinals": list(basis.ordinals), "from": basis.from_ordinal}),
                "%s::jsonb",
            )
        args = ", ".join(f"{name} => {ph}" for name, (_, ph) in named.items())
        return self._call_bool(
            f"SELECT contract.register_onboarding_config({args}) AS ok",
            tuple(value for value, _ in named.values()),
        )

    def withdraw_onboarding_config(
        self,
        anime_id: int,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """작품 등록 철회 — 표시·거부 규칙은 철회 함수(0088)가 집행한다.

        미등록·실행 중 잡 보유의 거부 형태를 어댑터 간에 맞추려고 대상 존재만 먼저 본다(적재 취소와
        같은 관례). 실행 중 잡 판정은 파이썬으로 당기지 않는다 — 그 판정은 행 잠금 안에서만 참이라
        선행 조회로 옮기면 잠금 밖의 낡은 답이 된다.

        `at`은 결정적 기판 전용이고 PG 경로는 서버 now가 시각을 찍는다(다른 쓰기 계약과 동일).
        """
        actor_name = enums.require_actor_name(actor_name, "철회자 이름")
        row = self.db.fetchone(
            "SELECT 1 AS hit FROM onboarding_config WHERE anime_id = %s", (anime_id,)
        )
        if row is None:
            msg = f"등록되지 않은 작품은 철회할 수 없다: {anime_id}"
            raise enums.ContractEnumError(msg)
        return self._call_bool(
            "SELECT contract.withdraw_onboarding_config(%s, %s, %s) AS ok",
            (anime_id, reason, actor_name),
        )

    def is_registration_withdrawn(self, anime_id: int) -> bool:
        """등록 철회 상태 — 서빙 정리 패스의 진입 판정. 미등록은 철회가 아니다(False)."""
        row = self.db.fetchone(
            "SELECT withdrawn_at FROM onboarding_config WHERE anime_id = %s", (anime_id,)
        )
        return row is not None and row["withdrawn_at"] is not None

    def register_song(
        self,
        anime_id: int,
        title: str,
        artist: str,
        kind: str,
        episode_range: str,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """삽입곡 수기 등재·교정 — 즉시 upsert. 곡명·종류·범위 해석은 등록 함수가 집행한다."""
        actor_name = enums.require_actor_name(actor_name, "등재자 이름")
        return self._call_bool(
            "SELECT contract.register_song(%s, %s, %s, %s, %s, %s) AS ok",
            (anime_id, title, artist, kind, episode_range, actor_name),
        )

    def max_published_boundary(self, anime_id: int) -> int | None:
        """그 작품 게시 뷰의 최대 경계 N — 게시 상한 재계산의 원천. 게시분이 없으면 None.

        활성 판만 센다: 되돌리기로 물린 판은 `published` 상태를 그대로 들고 남으므로(그 판이 나간
        적 있다는 사실이라 지우지 않는다), 포인터를 통과하지 않으면 이미 내려간 회차가 상한을
        계속 떠받친다.
        """
        row = self.db.fetchone(
            "SELECT max(mv.boundary_n) AS n FROM materialized_view mv"
            " JOIN materialized_view_active ap"
            "   ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n"
            "  AND ap.lang = mv.lang AND ap.block_type = mv.block_type"
            "  AND ap.active_version = mv.version"
            " WHERE mv.anime_id = %s AND mv.status = 'published'",
            (anime_id,),
        )
        return None if row is None or row["n"] is None else int(row["n"])

    def _call_bool(self, sql: str, args: Sequence[Any]) -> bool:
        row = self.db.fetchone(sql, args)
        return bool(row is not None and row["ok"])


@dataclass(frozen=True)
class _VerifyProbe:
    """재검증 판정 함수가 읽는 필드만 담은 행 어댑터(같은 판정식을 행 표현 차이 없이 재사용)."""

    row: dict[str, Any]

    @property
    def external_id(self) -> Any:
        return self.row["external_id"]

    @property
    def verify_failed(self) -> bool:
        return bool(self.row["verify_failed"])

    @property
    def verify_due_at(self) -> Any:
        return self.row["verify_due_at"]


def _view_key_of(row: dict[str, Any]) -> ViewKey:
    return ViewKey(
        anime_id=int(row["anime_id"]),
        boundary_n=int(row["boundary_n"]),
        lang=str(row["lang"]),
        block_type=str(row["block_type"]),
    )


def _as_uuid(value: Any) -> uuid.UUID:
    return value if isinstance(value, uuid.UUID) else uuid.UUID(str(value))
