"""process 소유 테이블의 PostgreSQL 어댑터 — `store_bridge.ProcessTables`와 같은 표면.

DDL 정본 = migrations/0011~0015·0028·0031·0034 + 0036(완결도 마커 — 아래) + 0044(수기 사전
`glossary_manual_term` — 어드민 등록형 입력이라 파이프라인은 읽기 소비가 본류, 쓰기는 계약 ⑤ 표면).
쓰기 의미론은 포트 docstring 계약 그대로다: 임베딩은 content-addressed 멱등 + 권위적 정리
(`prune_embeddings`), 이름 정책은 **upsert만**(삭제 없음 — fail-safe), 요약·격리는 권위적 교체.

**pgvector 취급**: pgvector 파이썬 어댑터를 의존에 넣지 않고 `%s::vector` 리터럴로 넘긴다(읽기는
`embedding::text`). 의존 하나를 아끼려는 것이 아니라, 이 경계가 다루는 것이 벡터 연산이 아니라
왕복뿐이기 때문이다(유사도 검색은 파이썬 쪽 `relevance`가 한다). ⚠️ 0011의 컬럼은 `vector(3072)`
고정인데 `dimension`은 잡 설정 주입값(코드 기본값 금지)이라, 차원이 어긋나면 **PG가 거부**한다 — 조용히 NULL로
떨어뜨리지 않는다(그 순간 검색이 통째로 빈다). 0011 주석의 "🔴 실측 확정 시 차원 정합"이 이 지점이다.

**완결도 마커**(`summary_input_hash`·`glossary_input_hash`)는 0001~0035에 **테이블이 없었다** —
`process/node.exists`가 이 값으로 재실행을 건너뛰므로, 영속되지 않으면 매 증분 잡이 글로서리·요약을
전량 재생성한다(LLM 비용이 그대로 반복). 0036으로 신설했다(소유).
"""

from __future__ import annotations

from typing import TYPE_CHECKING, Any

from pipeline.process import models as proc_models
from pipeline.process.glossary import apply_manual_correction, normalize_surface_key
from pipeline.store_pg_base import PgDatabase

if TYPE_CHECKING:
    from collections.abc import Sequence
    from datetime import datetime

# 완결도 마커 종류(0036 CHECK와 1:1).
HASH_KIND_SUMMARY = "summary"
HASH_KIND_GLOSSARY = "glossary"


class PostgresProcessTables:
    """`ProcessTables` 표면의 PostgreSQL 구현(process 소유 테이블 + 완결도 마커 + 수기 사전)."""

    def __init__(self, db: PgDatabase) -> None:
        self._db = db

    # ── embedding ────────────────────────────────────────────────────
    def existing_embedding_keys(self, anime_id: int) -> set[str]:
        rows = self._db.fetchall(
            "SELECT chunk_key FROM embedding WHERE anime_id = %s", (anime_id,)
        )
        return {r["chunk_key"] for r in rows}

    def write_embedding(self, chunk: proc_models.EmbeddingChunk) -> None:
        self._db.execute(
            """
            INSERT INTO embedding (
                chunk_key, anime_id, source_kind, source_id, max_episode_touched, ordinal,
                chunk_text, model, dimension, embedding
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s::vector)
            ON CONFLICT (chunk_key) DO UPDATE SET
                source_kind = EXCLUDED.source_kind,
                source_id = EXCLUDED.source_id,
                max_episode_touched = EXCLUDED.max_episode_touched,
                ordinal = EXCLUDED.ordinal,
                chunk_text = EXCLUDED.chunk_text,
                model = EXCLUDED.model,
                dimension = EXCLUDED.dimension,
                embedding = EXCLUDED.embedding
            """,
            (
                chunk.chunk_key,
                chunk.anime_id,
                chunk.source_kind,
                chunk.source_id,
                chunk.max_episode_touched,
                chunk.ordinal,
                chunk.text,
                chunk.model,
                chunk.dimension,
                _vector_literal(chunk.vector),
            ),
        )

    def prune_embeddings(
        self, anime_id: int, valid_source_ids: set[str], *, model: str = ""
    ) -> None:
        """권위적 정리 — 유효 source_id 밖 청크 + **다른 모델 공간의 청크** 삭제.

        모델 축이 없으면 제공자를 바꿔도 옛 벡터가 살아남는다. 청크 키에 모델이 들어가 재임베딩은
        일어나지만, 정리가 원천 id만 보므로 활성 delta의 옛 행은 유효 집합 안이라 안 지워진다 —
        한 표에 두 공간이 공존하고, 읽는 쪽이 원천 id로 접으면서 키 정렬상 옛 행이 이긴다. 새
        벡터는 저장되고 청구되고 안 읽힌다. 모델이 빈 값이면 그 축을 안 건다(종전 거동).
        """
        self._db.execute(
            "DELETE FROM embedding WHERE anime_id = %s AND source_id <> ALL(%s)",
            (anime_id, list(valid_source_ids)),
        )
        if model:
            self._db.execute(
                "DELETE FROM embedding WHERE anime_id = %s AND model <> %s", (anime_id, model)
            )

    def embedding_chunk_count(self, anime_id: int) -> int:
        row = self._db.fetchone(
            "SELECT count(*) AS n FROM embedding WHERE anime_id = %s", (anime_id,)
        )
        return int(row["n"]) if row else 0

    def embedded_source_ids(self, anime_id: int) -> set[str]:
        rows = self._db.fetchall(
            "SELECT DISTINCT source_id FROM embedding WHERE anime_id = %s", (anime_id,)
        )
        return {r["source_id"] for r in rows}

    def embeddings_of(self, anime_id: int) -> list[proc_models.EmbeddingChunk]:
        """진단·검색 입력용 전량 읽기(인메모리의 `embeddings` dict에 대응하는 표면)."""
        rows = self._db.fetchall(
            """
            SELECT chunk_key, anime_id, source_kind, source_id, max_episode_touched, ordinal,
                   chunk_text, model, dimension, embedding::text AS embedding_text
              FROM embedding WHERE anime_id = %s ORDER BY chunk_key
            """,
            (anime_id,),
        )
        return [
            proc_models.EmbeddingChunk(
                chunk_key=r["chunk_key"],
                anime_id=r["anime_id"],
                source_kind=r["source_kind"],
                source_id=r["source_id"],
                max_episode_touched=r["max_episode_touched"],
                ordinal=r["ordinal"],
                text=r["chunk_text"],
                model=r["model"],
                dimension=r["dimension"],
                vector=_vector_of(r["embedding_text"]),
            )
            for r in rows
        ]

    # ── glossary_entry ───────────────────────────────────────────────
    def write_glossary_entry(self, entry: proc_models.GlossaryEntry) -> None:
        """산출 재기록(upsert) — **철회 3열(0121)은 SET 목록에 없다**.

        산출 경로가 그 열을 만지면 어드민 판정이 다음 잡 한 바퀴에 풀린다. 해제는 사람의 새 판정
        (교정 = 재등재)만이 하고, 그 경로는 `update_glossary_display_ko`가 명시적으로 지운다.
        """
        self._db.execute(
            """
            INSERT INTO glossary_entry (
                anime_id, entity_id, surface_en, display_ko, is_person, provenance,
                match_stage, exposure_count, superseded_display_ko, first_episode,
                roster_display_ko, retired_display_ko, updated_at
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s, now())
            ON CONFLICT (anime_id, entity_id) DO UPDATE SET
                surface_en = EXCLUDED.surface_en,
                display_ko = EXCLUDED.display_ko,
                is_person = EXCLUDED.is_person,
                provenance = EXCLUDED.provenance,
                match_stage = EXCLUDED.match_stage,
                exposure_count = EXCLUDED.exposure_count,
                superseded_display_ko = EXCLUDED.superseded_display_ko,
                first_episode = EXCLUDED.first_episode,
                roster_display_ko = EXCLUDED.roster_display_ko,
                retired_display_ko = EXCLUDED.retired_display_ko,
                updated_at = now()
            """,
            (
                entry.anime_id,
                entry.entity_id,
                entry.surface_en,
                entry.display_ko,
                entry.is_person,
                entry.provenance.value,
                entry.match_stage.value,
                entry.exposure_count,
                list(entry.superseded_display_ko),
                entry.first_episode,
                entry.roster_display_ko,
                list(entry.retired_display_ko),
            ),
        )

    def glossary_entries(self, anime_id: int) -> list[proc_models.GlossaryEntry]:
        rows = self._db.fetchall(
            "SELECT * FROM glossary_entry WHERE anime_id = %s ORDER BY entity_id", (anime_id,)
        )
        return [_glossary_of(r) for r in rows]

    def glossary_entry_row(
        self, anime_id: int, entity_id: str
    ) -> proc_models.GlossaryEntry | None:
        row = self._db.fetchone(
            "SELECT * FROM glossary_entry WHERE anime_id = %s AND entity_id = %s",
            (anime_id, entity_id),
        )
        return None if row is None else _glossary_of(row)

    # ── glossary_manual_term(0044 — 등록형: 읽기는 파이프라인, 쓰기는 계약 ⑤) ──
    def manual_terms(self, anime_id: int) -> dict[str, str]:
        """그 작품 수기 사전 **유효분** — {정규화 표면(`surface_key`): 등재 표기}(최우선 채널).

        키를 원 표면이 아니라 생성 열 `surface_key`로 돌려주는 이유: 그것이 이 표의 유일성 축이고,
        매칭 쪽 정규화(`normalize_surface_key`)를 다시 통과해도 값이 변하지 않는다(멱등).

        철회분은 여기서 빠진다. 철회가 표시로만 남고 소비가 그대로면 물렀다고 믿는 표기가 다음 잡에서
        그대로 나오고, 그 표기는 계층 최우선이라 어떤 후속 판정으로도 밀려나지 않는다.
        """
        rows = self._db.fetchall(
            "SELECT surface_key, display_ko FROM glossary_manual_term"
            " WHERE anime_id = %s AND withdrawn_at IS NULL ORDER BY surface_key",
            (anime_id,),
        )
        return {r["surface_key"]: r["display_ko"] for r in rows}

    def manual_term_rows(self, anime_id: int) -> list[proc_models.ManualTermRecord]:
        """그 작품 수기 사전 등재 행 전량 — 어드민 읽기 표면의 원천(정규화 표면 순).

        맵 조회(`manual_terms`)와 **모수가 다르다**: 파이프라인은 유효분의 표기만 쓰고, 화면은 철회분
        까지 원 표면·등재자·시각·철회 스탬프와 함께 봐야 한다(무엇을 물렀는지 안 보이면 재등재 판단이
        서지 않는다 — 재등재가 곧 철회 해제다).
        """
        rows = self._db.fetchall(
            "SELECT anime_id, surface_en, surface_key, display_ko, actor_name, created_at,"
            " updated_at, withdrawn_at, withdrawn_by, withdraw_reason"
            " FROM glossary_manual_term WHERE anime_id = %s ORDER BY surface_key",
            (anime_id,),
        )
        return [
            proc_models.ManualTermRecord(
                anime_id=int(r["anime_id"]),
                surface_en=str(r["surface_en"]),
                surface_key=str(r["surface_key"]),
                display_ko=str(r["display_ko"]),
                actor_name=r["actor_name"],
                created_at=r["created_at"],
                updated_at=r["updated_at"],
                withdrawn_at=r["withdrawn_at"],
                withdrawn_by=r["withdrawn_by"],
                withdraw_reason=r["withdraw_reason"],
            )
            for r in rows
        ]

    def register_manual_term(
        self,
        anime_id: int,
        surface_en: str,
        display_ko: str,
        *,
        actor_name: str,
        at: datetime | None = None,
    ) -> bool:
        """등재·교정 upsert — 계약 ⑤(0045 `contract.register_manual_term`)와 **같은 저장 의미론**.

        프로덕션 유입은 어드민이 계약 함수를 직접 호출하는 경로다(SECURITY DEFINER). 이 메서드는 같은
        저장을 파이프라인 쪽 포트로도 재현해 두는 것으로(테스트·구조 E2E 왕복), 정규화 키는 DB 생성
        열이 매기므로 여기서 계산하지 않는다 — 두 벌 규칙이 갈릴 여지를 두지 않는다.

        `at`은 결정적 기판(인메모리)과 포트 표면을 맞추기 위한 자리이고 이 경로에서는 쓰이지 않는다:
        저장 시각은 서버 `now`가 찍는다(다른 쓰기 계약과 같은 규율 — 여러 어드민 세션이 같은 시계를
        쓰게 하려면 시각의 원천이 하나여야 한다).
        """
        surface, display = surface_en.strip(), display_ko.strip()
        if not surface or not display:
            return False
        self._db.execute(
            """
            INSERT INTO glossary_manual_term (anime_id, surface_en, display_ko, actor_name,
                                              created_at, updated_at)
            VALUES (%s,%s,%s,%s, now(), now())
            ON CONFLICT ON CONSTRAINT glossary_manual_term_pkey DO UPDATE SET
                surface_en = EXCLUDED.surface_en,
                display_ko = EXCLUDED.display_ko,
                actor_name = EXCLUDED.actor_name,
                withdrawn_at = NULL,
                withdrawn_by = NULL,
                withdraw_reason = NULL,
                updated_at = now()
            """,
            (anime_id, surface, display, actor_name),
        )
        return True

    def withdraw_manual_term(
        self,
        anime_id: int,
        surface_en: str,
        *,
        actor_name: str,
        reason: str | None = None,
        at: datetime,
    ) -> bool:
        """등재 철회 표시 — 계약 표면(0103 `contract.withdraw_manual_term`)과 같은 저장 의미론.

        행을 지우지 않는다: 「누가 언제 왜 물렀나」가 남아야 재등재 판단의 감사가 서고, 재등재가 곧
        해제다. 대상 지목은 등재와 같은 **원 표면**이고, 그것을 유일성 축으로 접는 규칙은 파이썬
        정본(`normalize_surface_key`)을 쓴다 — 생성 열 표현식과 같은 키를 낸다는 것이 사전 채널의
        성립 조건이라 이미 라이브 왕복이 고정하고 있는 정합이다.

        대상 부재는 False다(위장 성공 금지). 예외 형태로 올리는 것은 계약 표면 몫이고 이 포트는
        「대상이 철회 상태가 됐는가」를 답한다 — 재철회는 최초 스탬프를 유지한 채 True다(멱등).

        `at`은 결정적 기판이 스탬프를 주입받는 자리이고 이 경로에서는 쓰이지 않는다(저장 시각은 서버
        `now` — 여러 어드민 세션이 한 시계를 쓰게 하려면 시각의 원천이 하나여야 한다).
        """
        key = normalize_surface_key(surface_en)
        if not key:
            return False
        with self._db.transaction():
            row = self._db.fetchone(
                "SELECT withdrawn_at FROM glossary_manual_term"
                " WHERE anime_id = %s AND surface_key = %s FOR UPDATE",
                (anime_id, key),
            )
            if row is None:
                return False
            if row["withdrawn_at"] is not None:
                return True  # 이미 철회 상태 — 최초 스탬프 유지(멱등).
            self._db.execute(
                "UPDATE glossary_manual_term"
                " SET withdrawn_at = now(), withdrawn_by = %s, withdraw_reason = %s,"
                " updated_at = now()"
                " WHERE anime_id = %s AND surface_key = %s",
                (actor_name, reason, anime_id, key),
            )
            return True

    def update_glossary_display_ko(
        self, anime_id: int, entity_id: str, lang: str, display_ko: str | None
    ) -> bool:
        """수기 교정 반영 — 전이 규칙 정본은 `process.glossary.apply_manual_correction`이다.

        SQL로 다시 쓰면 폐용 표기 적재(0034)·provenance 전이가 저장소 구현마다 갈린다.

        **교정이 곧 철회 해제**라 스탬프 3열을 여기서 명시적으로 지운다(0121). upsert에 맡길 수 없다 —
        그쪽은 산출 경로와 공유하는 문장이고, 산출이 스탬프를 만지면 어드민 판정이 다음 잡에 풀린다.
        """
        with self._db.transaction():
            row = self._db.fetchone(
                """
                SELECT * FROM glossary_entry
                 WHERE anime_id = %s AND entity_id = %s FOR UPDATE
                """,
                (anime_id, entity_id),
            )
            if row is None:
                return False
            self.write_glossary_entry(apply_manual_correction(_glossary_of(row), display_ko))
            self._db.execute(
                "UPDATE glossary_entry"
                " SET withdrawn_at = NULL, withdrawn_by = NULL, withdraw_reason = NULL"
                " WHERE anime_id = %s AND entity_id = %s",
                (anime_id, entity_id),
            )
            return True

    # ── name_exposure_policy ─────────────────────────────────────────
    def write_name_policy(
        self,
        row: proc_models.NamePolicyRow,
        expected: tuple[int | None, str | None] | None = None,
    ) -> bool:
        """upsert — 반환 = 썼나. `expected`가 있으면 지금 줄의 (공개 회차, 근거)가 그 값일 때만 덮는다(행
        잠금 뒤 다시 평가되는 조건이라, 잡이 읽은 직후 사람이 저장한 틈도 막는다)."""
        surfaces = list(row.all_surfaces()) or [row.surface]
        guard = (
            ""
            if expected is None
            else " WHERE name_exposure_policy.reveal_start IS NOT DISTINCT FROM %s"
            " AND name_exposure_policy.reveal_basis IS NOT DISTINCT FROM %s"
        )
        written = self._db.execute(
            """
            INSERT INTO name_exposure_policy (
                anime_id, name_key, surface, reveal_start, source, auto_activated,
                surfaces, readings, masks_surfaces, reveal_basis, group_key, name_role, updated_at
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s, now())
            ON CONFLICT (anime_id, name_key) DO UPDATE SET
                surface = EXCLUDED.surface,
                reveal_start = EXCLUDED.reveal_start,
                source = EXCLUDED.source,
                auto_activated = EXCLUDED.auto_activated,
                surfaces = EXCLUDED.surfaces,
                readings = EXCLUDED.readings,
                masks_surfaces = EXCLUDED.masks_surfaces,
                reveal_basis = EXCLUDED.reveal_basis,
                group_key = EXCLUDED.group_key,
                name_role = EXCLUDED.name_role,
                updated_at = now()
            """
            + guard,
            (
                row.anime_id,
                row.name_key,
                row.surface,
                row.reveal_start,
                row.source.value,
                row.auto_activated,
                surfaces,
                sorted(set(row.readings)),
                row.masks_surfaces,
                row.reveal_basis,
                row.group_key,
                row.name_role,
                *(() if expected is None else expected),
            ),
        )
        return bool(written)

    def record_name_reveal_change(self, change: proc_models.NameRevealChange) -> None:
        self._db.execute(
            """
            INSERT INTO name_reveal_change (
                anime_id, name_key, group_key, change_kind, before_reveal_start, after_reveal_start,
                before_basis, after_basis, added_surfaces, actor_name, reason, job_id
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
            """,
            (
                change.anime_id,
                change.name_key,
                change.group_key,
                change.change_kind,
                change.before_reveal_start,
                change.after_reveal_start,
                change.before_basis,
                change.after_basis,
                list(change.added_surfaces),
                change.actor_name,
                change.reason,
                change.job_id,
            ),
        )

    def delete_name_policy(self, anime_id: int, name_key: str) -> bool:
        """은퇴한 레지스트리 행 하나를 지운다(이름 행이 사라진 엔티티 — 옛 파괴형 병합의 잔재)."""
        return bool(
            self._db.execute(
                "DELETE FROM name_exposure_policy WHERE anime_id = %s AND name_key = %s",
                (anime_id, name_key),
            )
        )

    def reset_reveal_basis(self, anime_id: int, name_key: str, expected_reveal_start: int | None) -> bool:
        """자막 근거로 굳은 정책 행 하나의 근거 열만 비운다 — 반환 = 비웠나(그 행이 지금도 자막 근거였나).

        이름 정책은 저장 행이 자막 근거로 더 이르면 그 회차를 지킨다(자막 사실이 실행마다 흔들려도 공개된
        이름이 다시 가려지지 않게). 그래서 틀린 자막 근거가 이르게 굳으면 사실을 고쳐도 늦춰지지 않는다.
        근거 열이 비면 다음 계산이 저장값 대신 새 값을 한 번 쓴다. 행·회차·표면은 그대로 둔다 — 행을 지우면
        다음 잡 전까지 그 이름의 가림이 사라진다.

        공개 회차가 사람이 확인한 값(`expected_reveal_start`)일 때만 비운다 — 확인과 쓰기 사이에 잡이 그 행을
        고쳤으면 같은 문장 안에서 걸러져 아무것도 바뀌지 않는다.
        """
        return bool(
            self._db.execute(
                "UPDATE name_exposure_policy SET reveal_basis = NULL, updated_at = now()"
                " WHERE anime_id = %s AND name_key = %s AND reveal_basis = 'subtitle'"
                " AND reveal_start IS NOT DISTINCT FROM %s",
                (anime_id, name_key, expected_reveal_start),
            )
        )

    def name_policy_row(self, anime_id: int, name_key: str) -> proc_models.NamePolicyRow | None:
        row = self._db.fetchone(
            "SELECT * FROM name_exposure_policy WHERE anime_id = %s AND name_key = %s",
            (anime_id, name_key),
        )
        return None if row is None else _policy_of(row)

    def name_policy_rows(self, anime_id: int) -> list[proc_models.NamePolicyRow]:
        rows = self._db.fetchall(
            "SELECT * FROM name_exposure_policy WHERE anime_id = %s ORDER BY name_key",
            (anime_id,),
        )
        return [_policy_of(r) for r in rows]

    # ── reading_summary / reading_summary_isolation ──────────────────
    def write_reading_summary(self, summary: proc_models.ReadingSummary) -> None:
        self._db.execute(
            """
            INSERT INTO reading_summary (
                summary_key, anime_id, kind, unit_id, boundary_n, summary_text,
                source_delta_ids, version
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s)
            ON CONFLICT (summary_key) DO UPDATE SET
                anime_id = EXCLUDED.anime_id,
                kind = EXCLUDED.kind,
                unit_id = EXCLUDED.unit_id,
                boundary_n = EXCLUDED.boundary_n,
                summary_text = EXCLUDED.summary_text,
                source_delta_ids = EXCLUDED.source_delta_ids,
                version = EXCLUDED.version
            """,
            (
                summary.summary_key,
                summary.anime_id,
                summary.kind.value,
                summary.unit_id,
                summary.boundary_n,
                summary.text,
                list(summary.source_delta_ids),
                summary.version,
            ),
        )

    def replace_reading_summaries(
        self,
        anime_id: int,
        summaries: Sequence[proc_models.ReadingSummary],
        managed_kinds: frozenset[str],
    ) -> None:
        """관리 종류만 권위적 교체 — 관리 밖 종류(예: 블록요약)는 그대로 둔다."""
        with self._db.transaction():
            self._db.execute(
                "DELETE FROM reading_summary WHERE anime_id = %s AND kind = ANY(%s)",
                (anime_id, sorted(managed_kinds)),
            )
            for summary in summaries:
                self.write_reading_summary(summary)

    def reading_summaries(self, anime_id: int) -> list[proc_models.ReadingSummary]:
        rows = self._db.fetchall(
            "SELECT * FROM reading_summary WHERE anime_id = %s ORDER BY summary_key", (anime_id,)
        )
        return [
            proc_models.ReadingSummary(
                summary_key=r["summary_key"],
                anime_id=r["anime_id"],
                kind=proc_models.SummaryKind(r["kind"]),
                unit_id=r["unit_id"],
                boundary_n=r["boundary_n"],
                text=r["summary_text"],
                source_delta_ids=tuple(r["source_delta_ids"] or ()),
                version=r["version"],
            )
            for r in rows
        ]

    def replace_summary_isolations(
        self, anime_id: int, isolations: Sequence[proc_models.SummaryIsolation]
    ) -> None:
        with self._db.transaction():
            self._db.execute(
                "DELETE FROM reading_summary_isolation WHERE anime_id = %s", (anime_id,)
            )
            self._db.executemany(
                """
                INSERT INTO reading_summary_isolation (
                    anime_id, kind, unit_id, boundary_n, leaked_names, reason
                ) VALUES (%s,%s,%s,%s,%s,%s)
                """,
                [
                    (
                        iso.anime_id,
                        iso.kind.value if hasattr(iso.kind, "value") else str(iso.kind),
                        iso.unit_id,
                        iso.boundary_n,
                        list(iso.leaked_names),
                        iso.reason,
                    )
                    for iso in isolations
                ],
            )

    def summary_isolations(self, anime_id: int) -> list[proc_models.SummaryIsolation]:
        rows = self._db.fetchall(
            """
            SELECT * FROM reading_summary_isolation WHERE anime_id = %s
             ORDER BY kind, unit_id, boundary_n
            """,
            (anime_id,),
        )
        return [
            proc_models.SummaryIsolation(
                anime_id=r["anime_id"],
                kind=proc_models.SummaryKind(r["kind"]),
                unit_id=r["unit_id"],
                boundary_n=r["boundary_n"],
                leaked_names=tuple(r["leaked_names"] or ()),
                # 사유 스탬프 이전 행은 NULL 그대로 읽는다(없는 값을 갈래 하나로 지어내지 않는다).
                reason=r["reason"],
            )
            for r in rows
        ]

    # ── 완결도 마커(0036) ─────────────────────────────────────────────
    def set_summary_input_hash(self, anime_id: int, value: str) -> None:
        self._set_hash(anime_id, HASH_KIND_SUMMARY, value)

    def summary_input_hash(self, anime_id: int) -> str | None:
        return self._get_hash(anime_id, HASH_KIND_SUMMARY)

    def set_glossary_input_hash(self, anime_id: int, value: str) -> None:
        self._set_hash(anime_id, HASH_KIND_GLOSSARY, value)

    def glossary_input_hash(self, anime_id: int) -> str | None:
        return self._get_hash(anime_id, HASH_KIND_GLOSSARY)

    def _set_hash(self, anime_id: int, kind: str, value: str) -> None:
        self._db.execute(
            """
            INSERT INTO process_input_hash (anime_id, kind, value, updated_at)
            VALUES (%s,%s,%s, now())
            ON CONFLICT (anime_id, kind) DO UPDATE SET
                value = EXCLUDED.value, updated_at = now()
            """,
            (anime_id, kind, value),
        )

    def _get_hash(self, anime_id: int, kind: str) -> str | None:
        row = self._db.fetchone(
            "SELECT value FROM process_input_hash WHERE anime_id = %s AND kind = %s",
            (anime_id, kind),
        )
        return None if row is None else row["value"]


def _vector_literal(vector: tuple[float, ...] | None) -> str | None:
    """pgvector 입력 리터럴 — `[a,b,c]`. None은 NULL(임베딩 미확보 행)."""
    if vector is None:
        return None
    return "[" + ",".join(repr(float(v)) for v in vector) + "]"


def _vector_of(text: str | None) -> tuple[float, ...] | None:
    if not text:
        return None
    return tuple(float(part) for part in text.strip("[]").split(",") if part.strip())


def _glossary_of(row: dict[str, Any]) -> proc_models.GlossaryEntry:
    return proc_models.GlossaryEntry(
        entity_id=row["entity_id"],
        anime_id=row["anime_id"],
        surface_en=row["surface_en"],
        is_person=row["is_person"],
        provenance=proc_models.Provenance(row["provenance"]),
        match_stage=proc_models.MatchStage(row["match_stage"]),
        exposure_count=row["exposure_count"],
        display_ko=row["display_ko"],
        superseded_display_ko=tuple(row["superseded_display_ko"] or ()),
        withdrawn_at=row["withdrawn_at"],
        withdrawn_by=row["withdrawn_by"],
        withdraw_reason=row["withdraw_reason"],
        first_episode=row.get("first_episode"),
        roster_display_ko=row.get("roster_display_ko"),
        retired_display_ko=tuple(row.get("retired_display_ko") or ()),
    )


def _policy_of(row: dict[str, Any]) -> proc_models.NamePolicyRow:
    return proc_models.NamePolicyRow(
        anime_id=row["anime_id"],
        name_key=row["name_key"],
        surface=row["surface"],
        reveal_start=row["reveal_start"],
        source=proc_models.NameSource(row["source"]),
        auto_activated=row["auto_activated"],
        surfaces=tuple(row["surfaces"] or ()),
        readings=tuple(row.get("readings") or ()),
        masks_surfaces=row.get("masks_surfaces", True) is not False,
        reveal_basis=row.get("reveal_basis"),
        group_key=row.get("group_key"),
        name_role=row.get("name_role"),
    )
