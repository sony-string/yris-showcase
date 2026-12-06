"""PostgresJobStore — 프로덕션 psycopg 어댑터(raw SQL — migrations/의 DDL·가드).

불변식을 SQL 수준에서 강제한다:
  - 작품당 활성 잡 1 = 부분 유니크 인덱스(`... WHERE status='running'`).
  - 조건부 전이 = `UPDATE ... WHERE status = <expected>`(불법 전이 0행).
  - stale 치유 + 새 잡 running = 단일 트랜잭션(동시 제출은 부분 유니크가 한쪽만 통과 — UniqueViolation).
  - fencing = step upsert를 `pipeline_job.status='running'` 가드 하위 쿼리로 조건부 쓰기.

psycopg는 optional-dependency(`pg` extra)라 **지연 import**한다. 이 어댑터는 실 PG 접속이
있어야 동작하며(YRIS_TEST_PG_DSN), 결정적 테스트 기판은 InMemoryJobStore다.

⚠️ 본 세션에는 로컬 PG가 없어 이 어댑터는 라이브 실행으로 검증되지 않았다(판단 지점·보고). 스키마는
migrations/0001·0002와 정합하며, 라이브 적합성 테스트는 `-m pg` 마커(DSN 주입 시)로 돌린다.
"""

from __future__ import annotations

import threading
from typing import TYPE_CHECKING, Any
from uuid import UUID

from orchestration.block_prereq import normalize_music_source
from orchestration.job import (
    ALLOWED_JOB_TRANSITIONS,
    EpisodeRange,
    JobRecord,
    JobSpec,
    JobStatus,
    JobType,
    is_terminal,
)
from orchestration.store import (
    STAGE_VERDICT_UNIT_KEY,
    CancelRequest,
    OnboardingConfig,
    ReviewCommand,
    SeasonMediaId,
    StageState,
    StartResult,
    StepRow,
    StepStatus,
)

if TYPE_CHECKING:
    from datetime import datetime


class PostgresJobStore:
    """JobStore 포트의 PostgreSQL 구현(psycopg3)."""

    def __init__(self, dsn: str) -> None:
        self._dsn = dsn
        self._local = threading.local()

    def _connection(self) -> Any:
        # ⚠️ psycopg3의 `with conn:` 은 블록 종료 시 커넥션을 **닫는다**(psycopg2와 다름). 이 어댑터는
        # 커넥션을 캐시·재사용하므로 메서드에서 `with self._connection` 을 쓰지 않는다(커서만 with).
        # 닫힘/None이면 재연결한다.
        #
        # 커넥션은 **스레드-로컬**이다: 이 어댑터는 autocommit=False + 메서드 끝 `commit` 이라
        # 커넥션을 공유하면 러너 유닛 워커의 단계 기록이 남의 스레드 트랜잭션에 얹혀 함께
        # 커밋·롤백된다(fencing 조건부 쓰기의 성패가 다른 단위의 결과에 좌우된다). 세션 수는
        # 이 스토어를 만지는 스레드 수(유닛 워커 + 메인)로 유계다.
        conn = getattr(self._local, "conn", None)
        if conn is None or getattr(conn, "closed", False):
            import psycopg  # 지연 import — optional dep.

            conn = psycopg.connect(self._dsn, autocommit=False)
            self._local.conn = conn
        return conn

    @staticmethod
    def _end_read(conn: Any) -> None:
        """읽기 메서드 꼬리 — autocommit=False 커넥션의 열린 트랜잭션을 닫는다.

        읽기가 트랜잭션을 열어둔 채 반환하면 다음 쓰기 commit까지 idle-in-transaction으로 남는다.
        순차 경로에선 단위마다 `upsert_step` commit이 곧바로 닫아줬지만, 병렬 디스패치의 메인
        스레드는 노드 구간 내내 읽기(`get_job` 경계 확인)만 하므로 그 길이가 노드 실행 시간
        전체가 된다 — 서버에 idle 타임아웃이 있으면 세션이 끊겨 다음 문장이 죽는다. 읽기엔
        커밋할 것이 없어 rollback이 정확하다.
        """
        conn.rollback()

    # ── 잡 라이프사이클 ──────────────────────────────────────────────
    def create_queued(self, record: JobRecord) -> None:
        spec = record.spec
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute(
                """
                INSERT INTO pipeline_job (
                    job_id, anime_id, job_type, status,
                    requested_start, requested_end, requested_is_empty,
                    source_toggles, command_scope, requested_by, created_at, updated_at
                ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
                """,
                (
                    str(spec.job_id),
                    spec.anime_id,
                    spec.job_type.value if spec.job_type is not None else None,
                    record.status.value,
                    spec.episode_range.start,
                    spec.episode_range.end,
                    spec.episode_range.is_empty,
                    _json(dict(spec.source_toggles)),
                    [str(c) for c in spec.command_scope] if spec.command_scope else None,
                    spec.requested_by,
                    record.created_at,
                    record.updated_at,
                ),
            )
            conn.commit()

    def get_job(self, job_id: UUID) -> JobRecord | None:
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute("SELECT * FROM pipeline_job WHERE job_id = %s", (str(job_id),))
            row = cur.fetchone()
            cols = [d.name for d in cur.description] if cur.description else []
        self._end_read(conn)
        return _row_to_record(dict(zip(cols, row, strict=True))) if row else None

    def jobs_for_anime(self, anime_id: int) -> list[JobRecord]:
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute("SELECT * FROM pipeline_job WHERE anime_id = %s", (anime_id,))
            rows = cur.fetchall()
            cols = [d.name for d in cur.description] if cur.description else []
        self._end_read(conn)
        return [_row_to_record(dict(zip(cols, r, strict=True))) for r in rows]

    def transition_job(
        self,
        job_id: UUID,
        *,
        expected: JobStatus,
        to: JobStatus,
        at: datetime,
        failure_reason: str | None = None,
        effective_range: EpisodeRange | None = None,
        finished: bool = False,
    ) -> bool:
        conn = self._connection()
        ok = self._transition(conn, job_id, expected, to, at, failure_reason, effective_range, finished)
        conn.commit()
        return ok

    def _transition(
        self,
        conn: Any,
        job_id: UUID,
        expected: JobStatus,
        to: JobStatus,
        at: datetime,
        failure_reason: str | None,
        effective_range: EpisodeRange | None,
        finished: bool,
    ) -> bool:
        if to not in ALLOWED_JOB_TRANSITIONS[expected]:
            return False  # 불법 전이 — SQL 이전에 거부.
        sets = ["status = %s", "updated_at = %s"]
        args: list[Any] = [to.value, at]
        if to == JobStatus.RUNNING:
            sets.append("started_at = COALESCE(started_at, %s)")
            args.append(at)
        if failure_reason is not None:
            sets.append("failure_reason = %s")
            args.append(failure_reason)
        if effective_range is not None:
            sets += ["effective_start = %s", "effective_end = %s", "effective_is_empty = %s"]
            args += [effective_range.start, effective_range.end, effective_range.is_empty]
        if finished or is_terminal(to):
            sets.append("finished_at = %s")
            args.append(at)
        # 부분 유니크는 인덱스가 강제 — running 전이 시 다른 running이 있으면 UniqueViolation.
        args += [str(job_id), expected.value]
        with conn.cursor() as cur:
            cur.execute(
                f"UPDATE pipeline_job SET {', '.join(sets)} "
                "WHERE job_id = %s AND status = %s",
                args,
            )
            return cur.rowcount == 1

    def start_running(
        self,
        job_id: UUID,
        *,
        anime_id: int,
        stale_before: datetime,
        at: datetime,
        trace_id: str,
        config_snapshot: dict[str, Any],
    ) -> StartResult:
        import psycopg

        conn = self._connection()
        healed: list[UUID] = []
        try:
            with conn.cursor() as cur:
                # (1) 고아 queued 치유(기준시각 = 생성 시각).
                cur.execute(
                    """
                    UPDATE pipeline_job SET status='failed', failure_reason='stale 고아 queued 자기 치유',
                        updated_at=%s, finished_at=%s
                    WHERE anime_id=%s AND job_id<>%s AND status='queued' AND created_at <= %s
                    RETURNING job_id
                    """,
                    (at, at, anime_id, str(job_id), stale_before),
                )
                # psycopg는 uuid 컬럼을 이미 UUID 객체로 돌려준다 — str 경유 없이 UUID(...)로 감싸면
                # 치유 경로가 즉사해 잡 행이 고착된다(레포 관용구 UUID(str(...)) 준수).
                healed += [UUID(str(r[0])) for r in cur.fetchall()]

                # (2) 기존 running 판정 — 기준시각 = max(마지막 step 갱신, started_at).
                cur.execute(
                    """
                    SELECT j.job_id,
                        GREATEST(COALESCE(MAX(s.updated_at), j.started_at, j.created_at),
                                 COALESCE(j.started_at, j.created_at)) AS basis
                    FROM pipeline_job j
                    LEFT JOIN pipeline_step_state s ON s.job_id = j.job_id
                    WHERE j.anime_id=%s AND j.job_id<>%s AND j.status='running'
                    GROUP BY j.job_id, j.started_at, j.created_at
                    """,
                    (anime_id, str(job_id)),
                )
                existing = cur.fetchone()
                if existing is not None:
                    if existing[1] > stale_before:
                        conn.commit()
                        return StartResult(
                            started=False,
                            healed_job_ids=tuple(healed),
                            reject_reason="작품당 활성 잡 1 — 기존 running 잡 진행 중",
                        )
                    cur.execute(
                        """
                        UPDATE pipeline_job SET status='failed', failure_reason='stale running 자기 치유',
                            updated_at=%s, finished_at=%s WHERE job_id=%s AND status='running'
                        """,
                        (at, at, existing[0]),
                    )
                    healed.append(UUID(str(existing[0])))

                # (3) 새 잡 running 전환(부분 유니크 — 위 치유 후 running 0에서만 통과).
                cur.execute(
                    """
                    UPDATE pipeline_job
                    SET status='running', started_at=COALESCE(started_at,%s), updated_at=%s,
                        trace_id=%s, config_snapshot=%s
                    WHERE job_id=%s AND status='queued'
                    """,
                    (at, at, trace_id, _json(config_snapshot), str(job_id)),
                )
                started = cur.rowcount == 1
            conn.commit()
            reason = None if started else "잡 행 부재/비queued"
            return StartResult(started=started, healed_job_ids=tuple(healed), reject_reason=reason)
        except psycopg.errors.UniqueViolation:
            conn.rollback()
            return StartResult(
                started=False,
                healed_job_ids=tuple(healed),
                reject_reason="부분 유니크 충돌(동시 제출 레이스 패배)",
            )

    # ── 취소 요청(잡 행의 취소 3열 — 쓰기 주체는 어드민 쓰기 계약) ──────
    def cancel_request(self, job_id: UUID) -> CancelRequest | None:
        """취소 요청 스탬프 조회 — 단위 경계마다 도는 폴링이라 필요한 세 열만 읽는다.

        스탬프 짝(시각·요청자)은 스키마 CHECK가 강제하지만, 우회 경로가 시각만 남긴 행을 요청 없음으로
        접지 않는다 — 판정 축은 시각 하나다(요청자 결손은 감사 공백이지 취소 취소가 아니다).
        """
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute(
                "SELECT cancel_requested_at, cancel_requested_by, cancel_reason"
                " FROM pipeline_job WHERE job_id=%s",
                (str(job_id),),
            )
            row = cur.fetchone()
        self._end_read(conn)
        if row is None or row[0] is None:
            return None
        return CancelRequest(requested_at=row[0], requested_by=row[1], reason=row[2])

    # ── 단계 상태 ───────────────────────────────────────────────────
    def upsert_step(
        self,
        *,
        job_id: UUID,
        anime_id: int,
        node: str,
        unit_key: str,
        status: StepStatus,
        at: datetime,
        output_hash: str | None = None,
        isolated: bool = False,
        verdict_json: dict[str, Any] | None = None,
        isolated_count: int = 0,
        detail: dict[str, Any] | None = None,
        require_running: bool = True,
    ) -> bool:
        # fencing: 잡이 running일 때만 쓴다(조건부 — 하위 쿼리 가드).
        guard = "AND (SELECT status FROM pipeline_job WHERE job_id = %(job_id)s) = 'running'"
        params = {
            "job_id": str(job_id),
            "anime_id": anime_id,
            "node": node,
            "unit_key": unit_key,
            "status": status.value,
            "output_hash": output_hash,
            "isolated": isolated,
            "verdict": _json(verdict_json) if verdict_json is not None else None,
            "isolated_count": isolated_count,
            # None = 기존 행 값 유지(포트 계약) — INSERT는 기본값, UPDATE는 CASE가 가른다.
            "detail": _json(dict(detail)) if detail is not None else None,
            "at": at,
        }
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute(
                f"""
                INSERT INTO pipeline_step_state (
                    job_id, anime_id, node, unit_key, status, output_hash, isolated,
                    verdict, isolated_count, detail, updated_at
                )
                SELECT %(job_id)s,%(anime_id)s,%(node)s,%(unit_key)s,%(status)s,%(output_hash)s,
                    %(isolated)s,%(verdict)s,%(isolated_count)s,
                    COALESCE(%(detail)s::jsonb, '{{}}'::jsonb),%(at)s
                WHERE true {guard if require_running else ""}
                ON CONFLICT (job_id, node, unit_key) DO UPDATE SET
                    status=EXCLUDED.status, output_hash=EXCLUDED.output_hash,
                    isolated=EXCLUDED.isolated, verdict=EXCLUDED.verdict,
                    isolated_count=EXCLUDED.isolated_count,
                    detail=CASE WHEN %(detail)s::jsonb IS NULL
                                THEN pipeline_step_state.detail ELSE EXCLUDED.detail END,
                    updated_at=EXCLUDED.updated_at
                """,
                params,
            )
            written = cur.rowcount == 1
            conn.commit()
            return written

    def get_step(self, job_id: UUID, node: str, unit_key: str) -> StepRow | None:
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute(
                "SELECT * FROM pipeline_step_state WHERE job_id=%s AND node=%s AND unit_key=%s",
                (str(job_id), node, unit_key),
            )
            row = cur.fetchone()
            cols = [d.name for d in cur.description] if cur.description else []
        self._end_read(conn)
        return _row_to_step(dict(zip(cols, row, strict=True))) if row else None

    def latest_completed_unit(self, anime_id: int, node: str, unit_key: str) -> StepRow | None:
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute(
                """
                SELECT * FROM pipeline_step_state
                WHERE anime_id=%s AND node=%s AND unit_key=%s AND status='done'
                ORDER BY updated_at DESC LIMIT 1
                """,
                (anime_id, node, unit_key),
            )
            row = cur.fetchone()
            cols = [d.name for d in cur.description] if cur.description else []
        self._end_read(conn)
        return _row_to_step(dict(zip(cols, row, strict=True))) if row else None

    def last_step_update(self, job_id: UUID) -> datetime | None:
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute(
                "SELECT MAX(updated_at) FROM pipeline_step_state WHERE job_id=%s", (str(job_id),)
            )
            row = cur.fetchone()
        self._end_read(conn)
        return row[0] if row else None

    def stage_states(self, job_id: UUID) -> dict[str, StageState]:
        from orchestration.dag import DAG

        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute(
                "SELECT node, unit_key, status, isolated, isolated_count "
                "FROM pipeline_step_state WHERE job_id=%s",
                (str(job_id),),
            )
            rows = cur.fetchall()
        self._end_read(conn)
        by_node: dict[str, list[tuple]] = {}
        for node, unit_key, status, isolated, isolated_count in rows:
            by_node.setdefault(node, []).append((unit_key, status, isolated, isolated_count))
        result: dict[str, StageState] = {}
        for node in DAG:
            entries = by_node.get(node, [])
            result[node] = _aggregate_stage(entries)
        return result

    # ── 읽기 표면 ───────────────────────────────────────────────────
    def onboarding_config(self, anime_id: int) -> OnboardingConfig | None:
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute(
                "SELECT anime_id, wiki_entrypoint, block_selection, source_toggles, "
                "anilist_media_ids, tmdb_series_id, music_source, withdrawn_at, "
                "actor_name, updated_at, withdrawn_by, withdraw_reason, use_subtitle, "
                "subtitle_basis_ordinals, subtitle_basis_from "
                "FROM onboarding_config WHERE anime_id=%s",
                (anime_id,),
            )
            row = cur.fetchone()
        self._end_read(conn)
        if row is None:
            return None
        return OnboardingConfig(
            anime_id=row[0],
            wiki_entrypoint=row[1],
            block_selection=tuple(row[2] or ()),
            # JSONB `{"<source_id>": bool}` — 어댑터 게이트가 RunTask 미지정분의 기본으로 소비.
            source_toggles=_source_toggles(row[3]),
            anilist_media_ids=_anilist_media_ids(row[4]),
            tmdb_series_id=row[5],
            music_source=normalize_music_source(row[6]),
            withdrawn=row[7] is not None,
            withdrawn_at=row[7],
            actor_name=row[8],
            updated_at=row[9],
            withdrawn_by=row[10],
            withdraw_reason=row[11],
            use_subtitle=bool(row[12]),
            subtitle_basis_ordinals=tuple(row[13] or ()),
            subtitle_basis_from=row[14],
        )

    def succeeded_effective_ranges(self, anime_id: int) -> list[EpisodeRange]:
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute(
                """
                SELECT effective_start, effective_end, COALESCE(effective_is_empty,false)
                FROM pipeline_job WHERE anime_id=%s AND status='succeeded'
                """,
                (anime_id,),
            )
            rows = cur.fetchall()
        self._end_read(conn)
        return [
            EpisodeRange(start=s, end=e, is_empty=empty)
            for (s, e, empty) in rows
            if not empty
        ]

    def unfulfilled_commands(
        self,
        anime_id: int,
        *,
        scope: tuple[UUID, ...] | None = None,
        types: tuple[str, ...] | None = None,
    ) -> list[ReviewCommand]:
        # 취소분 제외 — 취소는 「이 명령을 소화하지 말라」는 판정이라 모수에서 빠지는 것이 그 실효다
        # (0089 부분 인덱스와 같은 술어).
        clauses = ["anime_id=%s", "NOT fulfilled", "canceled_at IS NULL"]
        args: list[Any] = [anime_id]
        if scope is not None:
            clauses.append("command_id = ANY(%s)")
            args.append([str(c) for c in scope])
        if types is not None:
            clauses.append("command_type = ANY(%s)")
            args.append(list(types))
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute(
                "SELECT command_id, anime_id, command_type, target_key, correction, fulfilled, "
                "canceled_at, fulfilled_at, instruction, created_at, last_digest_failure, "
                "last_digest_failed_at "
                f"FROM review_command WHERE {' AND '.join(clauses)} ORDER BY created_at, command_id",
                args,
            )
            rows = cur.fetchall()
        self._end_read(conn)
        return [
            ReviewCommand(
                command_id=UUID(str(r[0])),
                anime_id=r[1],
                command_type=r[2],
                target_key=r[3] or {},
                correction=r[4],
                fulfilled=r[5],
                canceled=r[6] is not None,
                fulfilled_at=r[7],
                instruction=r[8],
                created_at=r[9],
                last_digest_failure=r[10],
                last_digest_failed_at=r[11],
            )
            for r in rows
        ]

    def record_digest_failure(self, command_id: UUID, kind: str, at: datetime) -> None:
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute(
                "UPDATE review_command SET last_digest_failure=%s, last_digest_failed_at=%s"
                " WHERE command_id=%s",
                (kind, at, str(command_id)),
            )
            conn.commit()

    def clear_digest_failure(self, command_id: UUID) -> None:
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute(
                "UPDATE review_command SET last_digest_failure=NULL, last_digest_failed_at=NULL"
                " WHERE command_id=%s AND last_digest_failure IS NOT NULL",
                (str(command_id),),
            )
            conn.commit()

    def mark_command_fulfilled(self, command_id: UUID, at: datetime) -> bool:
        """소화 마킹 — 취소되지 않은 미소화 명령만(조건부 UPDATE). 0행 = 취소가 먼저 커밋된 창.

        가드 없이 쓰면 스키마 CHECK(소화·취소 동시 금지)에 걸려 psycopg 예외가 러너를 관통한다 —
        경쟁의 한쪽 방향이 오류가 되면 잡이 그 자리에서 죽는다. 0행 판정으로 환산해 호출자가
        관측으로 올리게 한다.
        """
        conn = self._connection()
        with conn.cursor() as cur:
            cur.execute(
                "UPDATE review_command SET fulfilled=true, fulfilled_at=%s"
                " WHERE command_id=%s AND canceled_at IS NULL",
                (at, str(command_id)),
            )
            marked = cur.rowcount == 1
            conn.commit()
        return marked


def _aggregate_stage(entries: list[tuple]) -> StageState:
    stage_rows = [e for e in entries if e[0] == STAGE_VERDICT_UNIT_KEY]
    unit_rows = [e for e in entries if e[0] != STAGE_VERDICT_UNIT_KEY]
    # 단위 수는 판정 행 유무와 무관하게 단위 행에서만 센다(판정 행은 단계 축 스냅샷이라 단위가 없다).
    unit_count = len(unit_rows)
    succeeded = sum(1 for e in unit_rows if e[1] == StepStatus.DONE.value)
    if stage_rows:
        _, status, _, isolated_count = stage_rows[0]
        return StageState(
            status=StepStatus(status),
            isolated_count=isolated_count,
            unit_count=unit_count,
            succeeded_count=succeeded,
        )
    if not unit_rows:
        return StageState(status=StepStatus.PENDING, isolated_count=0)
    isolated = sum(1 for e in unit_rows if e[2])
    statuses = {e[1] for e in unit_rows}
    if "running" in statuses:
        agg = StepStatus.RUNNING
    elif "failed" in statuses:
        agg = StepStatus.FAILED
    elif statuses == {"done"}:
        agg = StepStatus.RUNNING  # 단위 완료·단계 판정 전 = 진행 중.
    else:
        agg = StepStatus.PENDING
    return StageState(
        status=agg,
        isolated_count=isolated,
        unit_count=unit_count,
        succeeded_count=succeeded,
    )


def _json(value: dict[str, Any] | None) -> Any:
    """psycopg Jsonb 래핑(지연 import)."""
    if value is None:
        return None
    from psycopg.types.json import Jsonb

    return Jsonb(value)


def _source_toggles(value: Any) -> dict[str, bool]:
    """`onboarding_config.source_toggles` JSONB → `{source_id: bool}`.

    NULL·비객체는 **빈 기본**으로 접는다(어댑터별 코드 기본으로 떨어진다 — 이미지 어댑터는 fail-safe
    비활성). 값이 bool이 아닌 항목은 버린다: 계약 형태 밖 값을 `bool`로 강제하면 `"off"` 같은
    문자열이 참으로 읽혀 저작권 토글이 뒤집힌다(형태 위반은 조용한 활성이 아니라 미지정이어야 한다).
    """
    if not isinstance(value, dict):
        return {}
    return {str(k): v for k, v in value.items() if isinstance(v, bool)}


def _anilist_media_ids(value: Any) -> tuple[SeasonMediaId, ...]:
    """`onboarding_config.anilist_media_ids` JSONB → (시즌, 미디어 id) 오름차순 튜플.

    형태 밖 원소는 **버린다**(등록 함수와 스키마 제약이 이미 형태를 좁혔다 — 여기까지 온 이상값은
    수기 INSERT 잔재다). 버리고 빈 목록이 되면 조립이 명시 거부하므로 조용한 축소가 되지 않는다.
    같은 시즌의 항목 여럿은 **전부 남긴다** — 파트 분할 시즌은 항목마다 subs 엔트리와 캐릭터
    목록이 따로라, 둘째 항목을 버리면 그 시즌 뒷부분이 등록됐는데도 없는 것처럼 돈다. 접는 것은
    같은 (시즌, id) 쌍의 반복뿐이다.
    """
    if not isinstance(value, list):
        return ()
    seen: set[tuple[int, int]] = set()
    out: list[SeasonMediaId] = []
    for item in value:
        if not isinstance(item, dict):
            continue
        season, media_id = item.get("season"), item.get("media_id")
        if not isinstance(season, int) or not isinstance(media_id, int):
            continue  # bool은 int의 하위형이나 시즌·id로 들어올 경로가 없어 따로 걸러내지 않는다
        if season < 1 or media_id < 1 or (season, media_id) in seen:
            continue
        seen.add((season, media_id))
        out.append(SeasonMediaId(season=season, media_id=media_id))
    return tuple(sorted(out, key=lambda e: (e.season, e.media_id)))


def _row_to_record(row: dict[str, Any]) -> JobRecord:
    spec = JobSpec(
        job_id=UUID(str(row["job_id"])),
        job_type=JobType(row["job_type"]) if row["job_type"] is not None else None,
        anime_id=row["anime_id"],
        episode_range=EpisodeRange(
            start=row["requested_start"],
            end=row["requested_end"],
            is_empty=row["requested_is_empty"],
        ),
        source_toggles=row.get("source_toggles") or {},
        command_scope=(
            tuple(UUID(str(c)) for c in row["command_scope"]) if row.get("command_scope") else None
        ),
        requested_by=row.get("requested_by"),
    )
    effective = None
    if row.get("effective_is_empty") is not None:
        effective = EpisodeRange(
            start=row["effective_start"],
            end=row["effective_end"],
            is_empty=row["effective_is_empty"],
        )
    return JobRecord(
        spec=spec,
        status=JobStatus(row["status"]),
        created_at=row["created_at"],
        updated_at=row["updated_at"],
        trace_id=row.get("trace_id"),
        config_snapshot=row.get("config_snapshot"),
        effective_range=effective,
        started_at=row.get("started_at"),
        finished_at=row.get("finished_at"),
        failure_reason=row.get("failure_reason"),
    )


def _row_to_step(row: dict[str, Any]) -> StepRow:
    return StepRow(
        job_id=UUID(str(row["job_id"])),
        anime_id=row["anime_id"],
        node=row["node"],
        unit_key=row["unit_key"],
        status=StepStatus(row["status"]),
        updated_at=row["updated_at"],
        output_hash=row.get("output_hash"),
        isolated=row.get("isolated", False),
        verdict_json=row.get("verdict"),
        isolated_count=row.get("isolated_count", 0),
        detail=row.get("detail") or {},
    )
