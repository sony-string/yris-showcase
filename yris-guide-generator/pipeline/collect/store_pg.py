"""collect 소유 테이블의 PostgreSQL 어댑터 — `InMemoryCollectStore`와 같은 포트·같은 의미론.

DDL 정본은 migrations/0003~0007·0026·0029(+0038)다. 이 모듈은 **그 위에 얹기만** 한다(로컬 DDL 신설
0 — 스키마 소유는 슬라이스 마이그레이션).

인메모리 어댑터와 갈리기 쉬운 두 지점을 명시한다:

  ① **축(`put_axis`)과 수집 상태(`set_state`)가 한 테이블**이다(`episode_axis`). 인메모리는 두 dict라
     "축에 있는 회차"와 "상태가 기록된 회차"가 자연히 갈리는데, PG에서는 같은 행이다. 그래서
     `get_axis`는 `title IS NOT NULL`(축 적재분 — `AxisEntry.title`은 비-optional)로, `get_states`는
     `collection_status <> 'pending'`(실제로 기록된 상태 — 코드가 쓰는 값은 success·failed·empty_plot
     뿐이고 pending은 DDL 기본값)로 좁힌다. 좁히지 않으면 `empty_plot_verdict`의 **모수가 부풀어**
     빈-plot 비율이 임계를 넘지 못한다(프로파일 오학습이 조용히 통과 — fail-open 방향).
  ② **`source_chunk`는 비버전 최신본**이라 멱등 판정(스킵/덮어쓰기/신규)을 쓰기 SQL 하나로 낼 수
     없다. 기존 리비전을 읽고 분기하는 것이 인메모리와 같은 계약이며, 두 문장을 트랜잭션으로 묶어
     동시 실행이 서로의 판정을 뒤집지 못하게 한다.
"""

from __future__ import annotations

from typing import TYPE_CHECKING, Any

from adapters.base import Provenance

from pipeline.collect.assets import (
    CharacterCast,
    CharacterName,
    EpisodeTitle,
    ImageAsset,
    PortraitRevealOverride,
)
from pipeline.collect.filler import FillerList, FillerVerdict
from pipeline.collect.meta import (
    ANIME_CORRECTION_FIELDS,
    EPISODE_CORRECTION_FIELDS,
    AnimeMeta,
    AnimeMetaEpisode,
    MetaCorrection,
    MetaCorrectionRejected,
    apply_anime_correction,
    apply_episode_correction,
    clear_anime_correction,
    clear_episode_correction,
    merge_anime_meta,
    merge_episode_meta,
)
from pipeline.collect.music import (
    AnimeSong,
    EpisodeSpan,
    SongIssue,
    merge_song,
)
from pipeline.collect.plot_basis import PlotBasisDecision
from pipeline.collect.profile import WikiProfile, normalize_music_sections
from pipeline.collect.store import (
    CHANNEL_AUTO,
    CHANNEL_MANUAL,
    ChunkWriteOutcome,
    CollectionStatus,
    EpisodeCollectionState,
    SourceChunk,
    SourceMapping,
)
from pipeline.collect.types import AxisEntry, ExcludedPage
from pipeline.store_pg_base import PgDatabase, json_value

if TYPE_CHECKING:
    from datetime import datetime

# `episode_source_mapping.provenance` 어휘(0003 CHECK) — 교정 채널 표시다. 소스 리비전은 별개
# 컬럼(0038 `provenance_revision`)이라 두 축을 따로 싣는다(`SourceMapping.correction_channel`).
_MAPPING_CHANNELS = frozenset({CHANNEL_AUTO, CHANNEL_MANUAL})


class PostgresCollectStore:
    """`InMemoryCollectStore` 포트의 PostgreSQL 구현(raw SQL)."""

    def __init__(self, db: PgDatabase) -> None:
        self._db = db

    # ── episode_axis ────────────────────────────────────────────────
    def put_axis(self, anime_id: int, entries: tuple[AxisEntry, ...]) -> None:
        """축 upsert — 수집 상태 컬럼은 **건드리지 않는다**(재수집이 상태를 pending으로 되돌리지 않게)."""
        self._db.executemany(
            """
            INSERT INTO episode_axis (
                anime_id, episode_ordinal, season, in_season_no, title, episode_title, air_date,
                classification, filler_arc_id, source_id, source_revision, season_source, axis_rule
            ) VALUES (%s,%s,%s,%s,%s,%s,%s::date,%s,%s,%s,%s,%s,%s)
            ON CONFLICT (anime_id, episode_ordinal) DO UPDATE SET
                season = EXCLUDED.season,
                in_season_no = EXCLUDED.in_season_no,
                season_source = EXCLUDED.season_source,
                axis_rule = EXCLUDED.axis_rule,
                title = EXCLUDED.title,
                episode_title = EXCLUDED.episode_title,
                air_date = EXCLUDED.air_date,
                classification = EXCLUDED.classification,
                filler_arc_id = EXCLUDED.filler_arc_id,
                source_id = EXCLUDED.source_id,
                source_revision = EXCLUDED.source_revision
            """,
            [
                (
                    anime_id,
                    e.ordinal,
                    e.season,
                    e.in_season_no,
                    e.title,
                    e.episode_title,
                    e.air_date,
                    e.classification,
                    e.filler_arc_id,
                    e.provenance.source,
                    e.provenance.revision,
                    e.season_source,
                    e.axis_rule,
                )
                for e in entries
            ],
        )

    def get_axis(self, anime_id: int) -> list[AxisEntry]:
        rows = self._db.fetchall(
            """
            SELECT episode_ordinal, season, in_season_no, title, episode_title, air_date,
                   classification, filler_arc_id, source_id, source_revision, season_source, axis_rule
              FROM episode_axis
             WHERE anime_id = %s AND title IS NOT NULL
             ORDER BY episode_ordinal
            """,
            (anime_id,),
        )
        return [
            AxisEntry(
                ordinal=r["episode_ordinal"],
                season=r["season"],
                in_season_no=r["in_season_no"],
                title=r["title"],
                provenance=Provenance(source=r["source_id"], revision=r["source_revision"]),
                classification=r["classification"],
                filler_arc_id=r["filler_arc_id"],
                air_date=r["air_date"].isoformat() if r["air_date"] is not None else None,
                episode_title=r["episode_title"],
                season_source=r["season_source"],
                axis_rule=r["axis_rule"],
            )
            for r in rows
        ]

    # ── episode_axis_exclusion(축 제외 목록 — 0003·0051) ─────────────
    def put_axis_exclusions(self, anime_id: int, excluded: tuple[ExcludedPage, ...]) -> None:
        """축 제외 목록 — 작품 단위 **집합 교체**(덧붙이지 않는다).

        축 정규화는 매 실행이 그 작품의 제외 집합 전체를 다시 낸다. 덧붙이면 원인이 교정돼 더는
        제외되지 않는 페이지가 목록에 영구히 남아, 어드민이 보는 것이 「지금 제외된 것」이 아니라
        「한 번이라도 제외됐던 것」이 된다(정합 의심 큐가 같은 이유로 교체를 쓴다). 실측: 번호 축
        판별이 들어가기 전 진격의 거인 110페이지 중 74건이 제외였는데, 판별 뒤에는 16건이다 —
        덧붙이기면 나머지 58건이 사라지지 않은 채 축에도 있고 제외 목록에도 있다.

        빈 집합도 교체다. `if not excluded: return`이면 마지막 남은 제외가 영영 안 지워진다.
        삭제와 삽입을 한 트랜잭션에 묶어 어드민이 중간의 빈 목록을 보지 않게 한다.
        """
        with self._db.transaction():
            self._db.execute("DELETE FROM episode_axis_exclusion WHERE anime_id = %s", (anime_id,))
            if excluded:
                self._db.executemany(
                    """
                    INSERT INTO episode_axis_exclusion
                        (anime_id, title, raw_number, reason, episode_ordinal)
                    VALUES (%s,%s,%s,%s,%s)
                    ON CONFLICT (anime_id, title) DO UPDATE SET
                        raw_number = EXCLUDED.raw_number,
                        reason = EXCLUDED.reason,
                        episode_ordinal = EXCLUDED.episode_ordinal
                    """,
                    [(anime_id, p.title, p.raw_number, p.reason, p.ordinal) for p in excluded],
                )

    def get_axis_exclusions(self, anime_id: int) -> list[ExcludedPage]:
        rows = self._db.fetchall(
            """
            SELECT title, raw_number, reason, episode_ordinal
              FROM episode_axis_exclusion WHERE anime_id = %s ORDER BY title
            """,
            (anime_id,),
        )
        return [
            ExcludedPage(
                title=r["title"],
                reason=r["reason"],
                raw_number=r["raw_number"],
                ordinal=r["episode_ordinal"],
            )
            for r in rows
        ]

    def purge_episode(self, anime_id: int, ordinal: int) -> None:
        """축 제외 소급 정리 — 그 통산 좌표의 축·제목 자산·회차 메타·청크·매핑을 지운다.

        인메모리와 같은 의미론이다. 한 트랜잭션으로 묶어 절반만 지워진 상태(축은 빠졌는데 메타 행은
        남은 유령 회차)가 남지 않게 한다.
        """
        with self._db.transaction():
            self._db.execute(
                "DELETE FROM asset_episode_title WHERE anime_id = %s AND episode_ordinal = %s",
                (anime_id, ordinal),
            )
            self._db.execute(
                "DELETE FROM anime_meta_episode WHERE anime_id = %s AND episode_ordinal = %s",
                (anime_id, ordinal),
            )
            self._db.execute(
                "DELETE FROM source_chunk WHERE anime_id = %s AND episode_ordinal = %s",
                (anime_id, ordinal),
            )
            self._db.execute(
                "DELETE FROM episode_plot_basis WHERE anime_id = %s AND episode_ordinal = %s",
                (anime_id, ordinal),
            )
            self._db.execute(
                "DELETE FROM episode_source_mapping WHERE anime_id = %s AND episode_ordinal = %s",
                (anime_id, ordinal),
            )
            self._db.execute(
                "DELETE FROM episode_axis WHERE anime_id = %s AND episode_ordinal = %s",
                (anime_id, ordinal),
            )

    # ── 수집 상태(같은 테이블의 상태 컬럼) ───────────────────────────
    def set_state(self, state: EpisodeCollectionState) -> None:
        """상태 기록 — 축 행이 아직 없으면 상태만 가진 행을 만든다(축 적재 전 실패도 남게)."""
        self._db.execute(
            """
            INSERT INTO episode_axis (
                anime_id, episode_ordinal, source_revision, collection_status
            ) VALUES (%s,%s,%s,%s)
            ON CONFLICT (anime_id, episode_ordinal) DO UPDATE SET
                collection_status = EXCLUDED.collection_status,
                source_revision = COALESCE(
                    NULLIF(EXCLUDED.source_revision, ''), episode_axis.source_revision
                )
            """,
            (
                state.anime_id,
                state.episode_ordinal,
                state.source_revision or "",
                state.status.value,
            ),
        )

    def get_states(self, anime_id: int) -> list[EpisodeCollectionState]:
        rows = self._db.fetchall(
            """
            SELECT episode_ordinal, collection_status, source_revision
              FROM episode_axis
             WHERE anime_id = %s AND collection_status <> 'pending'
             ORDER BY episode_ordinal
            """,
            (anime_id,),
        )
        return [
            EpisodeCollectionState(
                anime_id=anime_id,
                episode_ordinal=r["episode_ordinal"],
                status=CollectionStatus(r["collection_status"]),
                source_revision=r["source_revision"] or None,
            )
            for r in rows
        ]

    # ── filler_list / filler_summary ────────────────────────────────
    def put_filler_list(self, anime_id: int, filler_list: FillerList) -> None:
        with self._db.transaction():
            # 권위적 교체 — 재분류가 옛 판정을 남기면 필러 레인이 두 값으로 갈린다.
            self._db.execute("DELETE FROM filler_list WHERE anime_id = %s", (anime_id,))
            self._db.executemany(
                """
                INSERT INTO filler_list (
                    anime_id, episode_ordinal, classification, filler_arc_id,
                    provenance, queue_signal
                ) VALUES (%s,%s,%s,%s,%s,%s)
                """,
                [
                    (
                        anime_id,
                        v.ordinal,
                        v.classification,
                        v.filler_arc_id,
                        v.provenance,
                        v.queue_signal,
                    )
                    for v in filler_list.verdicts
                ],
            )
            self._db.execute(
                """
                INSERT INTO filler_summary (anime_id, no_filler, marker) VALUES (%s,%s,%s)
                ON CONFLICT (anime_id) DO UPDATE SET
                    no_filler = EXCLUDED.no_filler, marker = EXCLUDED.marker
                """,
                (anime_id, filler_list.no_filler, filler_list.marker),
            )

    def get_filler_list(self, anime_id: int) -> FillerList | None:
        summary = self._db.fetchone(
            "SELECT no_filler, marker FROM filler_summary WHERE anime_id = %s", (anime_id,)
        )
        if summary is None:
            return None
        rows = self._db.fetchall(
            """
            SELECT episode_ordinal, classification, filler_arc_id, provenance, queue_signal
              FROM filler_list WHERE anime_id = %s ORDER BY episode_ordinal
            """,
            (anime_id,),
        )
        verdicts = tuple(
            FillerVerdict(
                ordinal=r["episode_ordinal"],
                classification=r["classification"],
                filler_arc_id=r["filler_arc_id"],
                provenance=r["provenance"],
                queued=r["queue_signal"] is not None,
                queue_signal=r["queue_signal"],
            )
            for r in rows
        )
        return FillerList(
            verdicts=verdicts,
            no_filler=summary["no_filler"],
            marker=summary["marker"],
            by_ordinal={v.ordinal: v for v in verdicts},
        )

    # ── wiki_profile ────────────────────────────────────────────────
    def put_profile(self, profile: WikiProfile) -> None:
        self._db.execute(
            """
            INSERT INTO wiki_profile (
                anime_id, plot_headings, human_reviewed, music_page, music_sections, updated_at
            ) VALUES (%s,%s,%s,%s,%s, now())
            ON CONFLICT (anime_id) DO UPDATE SET
                plot_headings = EXCLUDED.plot_headings,
                human_reviewed = EXCLUDED.human_reviewed,
                music_page = EXCLUDED.music_page,
                music_sections = EXCLUDED.music_sections,
                updated_at = now()
            """,
            (
                profile.anime_id,
                json_value(list(profile.plot_headings)),
                profile.human_reviewed,
                profile.music_page,
                json_value(dict(profile.music_sections)),
            ),
        )

    def get_profile(self, anime_id: int) -> WikiProfile | None:
        row = self._db.fetchone(
            """
            SELECT plot_headings, human_reviewed, music_page, music_sections
              FROM wiki_profile WHERE anime_id = %s
            """,
            (anime_id,),
        )
        if row is None:
            return None
        # 절 매핑은 JSONB 객체다 — 파이썬에서는 **정렬된 튜플 쌍**으로 굳힌다(프로파일이 해시·비교
        # 대상이라 dict 순서 흔들림이 값 변경으로 보이지 않게).
        sections = row["music_sections"] or {}
        return WikiProfile(
            anime_id=anime_id,
            plot_headings=tuple(row["plot_headings"] or ()),
            human_reviewed=row["human_reviewed"],
            music_page=row["music_page"] or "",
            music_sections=normalize_music_sections(
                (str(k), str(v)) for k, v in sections.items()
            ),
        )

    # ── source_chunk (비버전 최신본 · 멱등) ─────────────────────────
    def write_source_chunk(self, chunk: SourceChunk) -> ChunkWriteOutcome:
        """읽고-분기-쓰기를 한 트랜잭션으로 — 판정과 쓰기 사이에 남이 끼면 결과가 갈린다."""
        with self._db.transaction():
            existing = self._db.fetchone(
                """
                SELECT source_revision FROM source_chunk
                 WHERE anime_id = %s AND episode_ordinal = %s
                   FOR UPDATE
                """,
                (chunk.anime_id, chunk.episode_ordinal),
            )
            if existing is not None and existing["source_revision"] == chunk.source_revision:
                return ChunkWriteOutcome.SKIPPED
            needs_reextract = existing is not None  # 리비전 변경 덮어쓰기 → 하류 재추출 표시
            self._db.execute(
                """
                INSERT INTO source_chunk (
                    anime_id, episode_ordinal, source_revision, sanitized_text,
                    anchors, dropped_markers, provenance_source, needs_reextract
                ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s)
                ON CONFLICT (anime_id, episode_ordinal) DO UPDATE SET
                    source_revision = EXCLUDED.source_revision,
                    sanitized_text = EXCLUDED.sanitized_text,
                    anchors = EXCLUDED.anchors,
                    dropped_markers = EXCLUDED.dropped_markers,
                    provenance_source = EXCLUDED.provenance_source,
                    needs_reextract = EXCLUDED.needs_reextract
                """,
                (
                    chunk.anime_id,
                    chunk.episode_ordinal,
                    chunk.source_revision,
                    chunk.sanitized_text,
                    json_value(list(chunk.anchors)),
                    json_value([list(m) for m in chunk.dropped_markers]),
                    chunk.provenance.source,
                    needs_reextract,
                ),
            )
        return ChunkWriteOutcome.OVERWRITTEN if needs_reextract else ChunkWriteOutcome.WRITTEN

    def get_source_chunk(self, anime_id: int, ordinal: int) -> SourceChunk | None:
        row = self._db.fetchone(
            """
            SELECT source_revision, sanitized_text, anchors, dropped_markers,
                   provenance_source, needs_reextract
              FROM source_chunk WHERE anime_id = %s AND episode_ordinal = %s
            """,
            (anime_id, ordinal),
        )
        if row is None:
            return None
        return SourceChunk(
            anime_id=anime_id,
            episode_ordinal=ordinal,
            source_revision=row["source_revision"],
            sanitized_text=row["sanitized_text"],
            anchors=tuple(row["anchors"] or ()),
            dropped_markers=tuple(tuple(m) for m in (row["dropped_markers"] or ())),
            # 리비전 컬럼이 하나뿐이라(`source_revision` = 멱등 키의 축) provenance는 그것으로
            # 복원한다 — 두 값이 갈리는 생산 경로가 없다(수집이 같은 리비전으로 둘 다 채운다).
            provenance=Provenance(source=row["provenance_source"], revision=row["source_revision"]),
            needs_reextract=row["needs_reextract"],
        )

    def has_source_chunk(self, anime_id: int, ordinal: int, source_revision: str) -> bool:
        row = self._db.fetchone(
            """
            SELECT 1 AS ok FROM source_chunk
             WHERE anime_id = %s AND episode_ordinal = %s AND source_revision = %s
            """,
            (anime_id, ordinal, source_revision),
        )
        return row is not None

    # ── episode_plot_basis(회차 줄거리 원천 판정 — 행이 곧 고정, 0189) ──
    def record_plot_basis(self, decision: PlotBasisDecision) -> PlotBasisDecision:
        """없을 때만 쓰고 저장된 판정을 돌려준다 — 동시 판정은 먼저 앉은 행이 이긴다(인메모리와 같은 계약)."""
        with self._db.transaction():
            self._db.execute(
                """
                INSERT INTO episode_plot_basis (
                    anime_id, episode_ordinal, basis, reason, wiki_english_chars, threshold_chars,
                    source_revision, decided_job_id
                ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s)
                ON CONFLICT (anime_id, episode_ordinal) DO NOTHING
                """,
                (
                    decision.anime_id,
                    decision.episode_ordinal,
                    decision.basis,
                    decision.reason,
                    decision.wiki_english_chars,
                    decision.threshold_chars,
                    decision.source_revision,
                    decision.decided_job_id,
                ),
            )
            stored = self.get_plot_basis(decision.anime_id, decision.episode_ordinal)
        if stored is None:  # 같은 트랜잭션 안의 재조회라 없을 수 없다 — 생기면 스키마가 어긋난 것이다.
            raise RuntimeError(
                f"줄거리 원천 판정이 저장되지 않았다: {decision.anime_id}/{decision.episode_ordinal}"
            )
        return stored

    def get_plot_basis(self, anime_id: int, ordinal: int) -> PlotBasisDecision | None:
        row = self._db.fetchone(
            f"SELECT {_PLOT_BASIS_COLUMNS} FROM episode_plot_basis"
            " WHERE anime_id = %s AND episode_ordinal = %s",
            (anime_id, ordinal),
        )
        return None if row is None else _plot_basis_of(anime_id, row)

    def plot_basis_decisions(self, anime_id: int) -> list[PlotBasisDecision]:
        rows = self._db.fetchall(
            f"SELECT {_PLOT_BASIS_COLUMNS} FROM episode_plot_basis"
            " WHERE anime_id = %s ORDER BY episode_ordinal",
            (anime_id,),
        )
        return [_plot_basis_of(anime_id, r) for r in rows]

    def plot_basis(self, anime_id: int) -> dict[int, str]:
        """회차 → 줄거리 원천(판정이 있는 회차만 — 없는 회차는 위키 원천이다)."""
        rows = self._db.fetchall(
            "SELECT episode_ordinal, basis FROM episode_plot_basis WHERE anime_id = %s",
            (anime_id,),
        )
        return {r["episode_ordinal"]: r["basis"] for r in rows}

    # ── asset (이미지·제목) ─────────────────────────────────────────
    def put_image_asset(self, anime_id: int, asset: ImageAsset) -> None:
        self._db.execute(
            """
            INSERT INTO asset_character_image (
                anime_id, entity_ref, s3_key, reveal, first_seen_ordinal,
                provenance_source, provenance_revision, identity_suspect, state
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)
            ON CONFLICT (anime_id, entity_ref) DO UPDATE SET
                s3_key = EXCLUDED.s3_key,
                reveal = EXCLUDED.reveal,
                first_seen_ordinal = EXCLUDED.first_seen_ordinal,
                provenance_source = EXCLUDED.provenance_source,
                provenance_revision = EXCLUDED.provenance_revision,
                identity_suspect = EXCLUDED.identity_suspect,
                state = EXCLUDED.state
            """,
            (
                anime_id,
                asset.entity_ref,
                asset.s3_key,
                asset.reveal,
                asset.first_seen_ordinal,
                asset.provenance.source,
                asset.provenance.revision,
                asset.identity_suspect,
                asset.state,
            ),
        )

    def get_image_assets(self, anime_id: int) -> list[ImageAsset]:
        rows = self._db.fetchall(
            """
            SELECT entity_ref, s3_key, reveal, first_seen_ordinal, provenance_source,
                   provenance_revision, identity_suspect, state
              FROM asset_character_image WHERE anime_id = %s ORDER BY entity_ref
            """,
            (anime_id,),
        )
        return [
            ImageAsset(
                entity_ref=r["entity_ref"],
                s3_key=r["s3_key"],
                reveal=r["reveal"],
                first_seen_ordinal=r["first_seen_ordinal"],
                provenance=Provenance(
                    source=r["provenance_source"], revision=r["provenance_revision"]
                ),
                identity_suspect=r["identity_suspect"],
                state=r["state"],
            )
            for r in rows
        ]

    # ── 사람이 정한 초상 공개 회차(0213 — 수집이 덮지 않는 자리) ─────────────
    def portrait_overrides(self, anime_id: int) -> dict[str, PortraitRevealOverride]:
        rows = self._db.fetchall(
            """
            SELECT cast_id, reveal_from, hidden FROM portrait_reveal_override
             WHERE anime_id = %s ORDER BY cast_id
            """,
            (anime_id,),
        )
        return {
            r["cast_id"]: PortraitRevealOverride(
                cast_id=r["cast_id"], reveal_from=r["reveal_from"], hidden=r["hidden"]
            )
            for r in rows
        }

    def put_portrait_override(self, anime_id: int, override: PortraitRevealOverride) -> None:
        self._db.execute(
            """
            INSERT INTO portrait_reveal_override (anime_id, cast_id, reveal_from, hidden, updated_at)
            VALUES (%s, %s, %s, %s, now())
            ON CONFLICT (anime_id, cast_id) DO UPDATE SET
                reveal_from = EXCLUDED.reveal_from,
                hidden = EXCLUDED.hidden,
                updated_at = EXCLUDED.updated_at
            """,
            (anime_id, override.cast_id, override.reveal_from, override.hidden),
        )

    def delete_portrait_override(self, anime_id: int, cast_id: str) -> bool:
        deleted = self._db.execute(
            "DELETE FROM portrait_reveal_override WHERE anime_id = %s AND cast_id = %s",
            (anime_id, cast_id),
        )
        return bool(deleted)

    def put_character_name(self, anime_id: int, name: CharacterName) -> None:
        self._db.execute(
            """
            INSERT INTO character_name (
                anime_id, entity_ref, name_full, name_native,
                provenance_source, provenance_revision
            ) VALUES (%s,%s,%s,%s,%s,%s)
            ON CONFLICT (anime_id, entity_ref) DO UPDATE SET
                name_full = EXCLUDED.name_full,
                name_native = EXCLUDED.name_native,
                provenance_source = EXCLUDED.provenance_source,
                provenance_revision = EXCLUDED.provenance_revision
            """,
            (
                anime_id,
                name.entity_ref,
                name.name_full,
                name.name_native,
                name.provenance.source,
                name.provenance.revision,
            ),
        )

    def get_character_names(self, anime_id: int) -> list[CharacterName]:
        rows = self._db.fetchall(
            """
            SELECT entity_ref, name_full, name_native, provenance_source, provenance_revision
              FROM character_name WHERE anime_id = %s ORDER BY entity_ref
            """,
            (anime_id,),
        )
        return [
            CharacterName(
                entity_ref=r["entity_ref"],
                name_full=r["name_full"],
                name_native=r["name_native"],
                provenance=Provenance(
                    source=r["provenance_source"], revision=r["provenance_revision"]
                ),
            )
            for r in rows
        ]

    def put_character_cast(self, anime_id: int, cast: CharacterCast) -> None:
        self._db.execute(
            """
            INSERT INTO character_cast (
                anime_id, entity_ref, name_full, name_native, role,
                alt_names, alt_spoiler_names, provenance_source, provenance_revision,
                name_first, name_last
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
            ON CONFLICT (anime_id, entity_ref) DO UPDATE SET
                name_full = EXCLUDED.name_full,
                name_native = EXCLUDED.name_native,
                role = EXCLUDED.role,
                alt_names = EXCLUDED.alt_names,
                alt_spoiler_names = EXCLUDED.alt_spoiler_names,
                provenance_source = EXCLUDED.provenance_source,
                provenance_revision = EXCLUDED.provenance_revision,
                name_first = EXCLUDED.name_first,
                name_last = EXCLUDED.name_last
            """,
            (
                anime_id,
                cast.entity_ref,
                cast.name_full,
                cast.name_native,
                cast.role,
                json_value(list(cast.alt_names)),
                json_value(list(cast.alt_spoiler_names)),
                cast.provenance.source,
                cast.provenance.revision,
                cast.name_first,
                cast.name_last,
            ),
        )

    def get_character_cast(self, anime_id: int) -> list[CharacterCast]:
        rows = self._db.fetchall(
            """
            SELECT entity_ref, name_full, name_native, role, alt_names, alt_spoiler_names,
                   provenance_source, provenance_revision, name_first, name_last
              FROM character_cast WHERE anime_id = %s ORDER BY entity_ref
            """,
            (anime_id,),
        )
        return [
            CharacterCast(
                entity_ref=r["entity_ref"],
                name_full=r["name_full"],
                name_native=r["name_native"],
                role=r["role"],
                alt_names=tuple(str(s) for s in (r["alt_names"] or ())),
                alt_spoiler_names=tuple(str(s) for s in (r["alt_spoiler_names"] or ())),
                provenance=Provenance(
                    source=r["provenance_source"], revision=r["provenance_revision"]
                ),
                name_first=r["name_first"],
                name_last=r["name_last"],
            )
            for r in rows
        ]

    def prune_character_cast(self, anime_id: int, keep_refs) -> list[CharacterCast]:
        """이번 수집에 없는 출연 행 회수 — 인메모리와 같은 의미론(반환 = 지운 행)."""
        keep = set(keep_refs)
        removed = [c for c in self.get_character_cast(anime_id) if c.entity_ref not in keep]
        for cast in removed:
            self._db.execute(
                "DELETE FROM character_cast WHERE anime_id = %s AND entity_ref = %s",
                (anime_id, cast.entity_ref),
            )
        return removed

    def put_episode_title(self, anime_id: int, title: EpisodeTitle) -> None:
        self._db.execute(
            """
            INSERT INTO asset_episode_title (
                anime_id, episode_ordinal, title_en, title_ko,
                provenance_source, provenance_revision, exposure
            ) VALUES (%s,%s,%s,%s,%s,%s,%s)
            ON CONFLICT (anime_id, episode_ordinal) DO UPDATE SET
                title_en = EXCLUDED.title_en,
                title_ko = EXCLUDED.title_ko,
                provenance_source = EXCLUDED.provenance_source,
                provenance_revision = EXCLUDED.provenance_revision,
                exposure = EXCLUDED.exposure
            """,
            (
                anime_id,
                title.ordinal,
                title.title_en,
                title.title_ko,
                title.provenance.source,
                title.provenance.revision,
                title.exposure,
            ),
        )

    def get_episode_titles(self, anime_id: int) -> list[EpisodeTitle]:
        rows = self._db.fetchall(
            """
            SELECT episode_ordinal, title_en, title_ko, provenance_source,
                   provenance_revision, exposure
              FROM asset_episode_title WHERE anime_id = %s ORDER BY episode_ordinal
            """,
            (anime_id,),
        )
        return [
            EpisodeTitle(
                ordinal=r["episode_ordinal"],
                title_en=r["title_en"],
                title_ko=r["title_ko"],
                provenance=Provenance(
                    source=r["provenance_source"], revision=r["provenance_revision"]
                ),
                exposure=r["exposure"],
            )
            for r in rows
        ]

    # ── episode_source_mapping ──────────────────────────────────────
    def put_source_mapping(self, mapping: SourceMapping) -> None:
        """매핑 upsert — **수기 우선**(WHERE 가드로 manual 행 보호 — 인메모리와 같은 의미론)."""
        channel = mapping.correction_channel
        if channel not in _MAPPING_CHANNELS:
            # 어휘 밖 값은 auto로 떨어뜨린다(0003 CHECK 위반으로 배치 전체를 죽이지 않는다).
            channel = CHANNEL_AUTO
        self._db.execute(
            """
            INSERT INTO episode_source_mapping (
                anime_id, source_id, episode_ordinal, source_key,
                provenance, provenance_revision, marker,
                source_title_en, source_title_ko, source_air_date
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)
            ON CONFLICT (anime_id, source_id, source_key) DO UPDATE SET
                episode_ordinal = EXCLUDED.episode_ordinal,
                provenance = EXCLUDED.provenance,
                provenance_revision = EXCLUDED.provenance_revision,
                marker = EXCLUDED.marker,
                source_title_en = EXCLUDED.source_title_en,
                source_title_ko = EXCLUDED.source_title_ko,
                source_air_date = EXCLUDED.source_air_date
            WHERE episode_source_mapping.provenance <> 'manual'
               OR EXCLUDED.provenance = 'manual'
            """,
            (
                mapping.anime_id,
                mapping.source,
                mapping.episode_ordinal,
                mapping.source_key,
                channel,
                mapping.provenance.revision,
                mapping.marker,
                mapping.source_title_en,
                mapping.source_title_ko,
                mapping.source_air_date,
            ),
        )

    def get_source_mappings(self, anime_id: int) -> list[SourceMapping]:
        rows = self._db.fetchall(
            """
            SELECT source_id, episode_ordinal, source_key, provenance,
                   provenance_revision, marker,
                   source_title_en, source_title_ko, source_air_date, file_url
              FROM episode_source_mapping WHERE anime_id = %s
             ORDER BY source_id, source_key
            """,
            (anime_id,),
        )
        return [
            SourceMapping(
                anime_id=anime_id,
                source=r["source_id"],
                source_key=r["source_key"],
                episode_ordinal=r["episode_ordinal"],
                provenance=Provenance(
                    source=r["source_id"], revision=r["provenance_revision"] or ""
                ),
                marker=r["marker"],
                correction_channel=r["provenance"],
                source_title_en=r["source_title_en"],
                source_title_ko=r["source_title_ko"],
                source_air_date=r["source_air_date"],
                file_url=r["file_url"],
            )
            for r in rows
        ]

    def unmapped_source_queue(self, anime_id: int) -> list[SourceMapping]:
        return [m for m in self.get_source_mappings(anime_id) if m.episode_ordinal is None]

    def confirm_source_mapping(
        self, anime_id: int, source: str, source_key: str, episode_ordinal: int
    ) -> bool:
        """어드민 확정 소화 — 실재 행 + **축 내 실재 회차**만 UPDATE(0행 = 계약 밖).

        가드 2종의 근거는 인메모리 어댑터 docstring에 있다(같은 의미론). EXISTS 가드가 WHERE 안에
        있어야 축 밖 확정이 0행으로 떨어진다 — 뒤에서 검사하면 이미 커밋된 UPDATE를 되돌려야 한다.
        """
        rows = self._db.fetchall(
            """
            UPDATE episode_source_mapping esm
               SET episode_ordinal = %s, provenance = 'manual', marker = NULL
             WHERE esm.anime_id = %s AND esm.source_id = %s AND esm.source_key = %s
               AND EXISTS (
                   SELECT 1 FROM episode_axis ea
                    WHERE ea.anime_id = esm.anime_id AND ea.episode_ordinal = %s
                      AND ea.title IS NOT NULL
               )
            RETURNING esm.source_key
            """,
            (episode_ordinal, anime_id, source, source_key, episode_ordinal),
        )
        return bool(rows)

    # ── anime_meta / anime_meta_episode ─────────────────────────────
    def upsert_anime_meta(self, meta: AnimeMeta) -> AnimeMeta:
        """수기 우선 병합은 **읽고-병합-쓰기**다 — 병합 규칙 정본이 `meta.py`이기 때문.

        SQL COALESCE로 흉내 내면 provenance 조합별 규칙이 두 곳(파이썬·SQL)으로 갈린다.
        """
        with self._db.transaction():
            current = self._get_anime_meta_locked(meta.anime_id)
            merged = merge_anime_meta(current, meta)
            self._write_anime_meta(merged)
        return merged

    def get_anime_meta(self, anime_id: int) -> AnimeMeta | None:
        return self._read_anime_meta(anime_id, lock=False)

    def upsert_anime_meta_episode(
        self, row: AnimeMetaEpisode, *, authoritative: bool = False
    ) -> AnimeMetaEpisode:
        with self._db.transaction():
            current = self._read_anime_meta_episode(row.anime_id, row.episode_ordinal, lock=True)
            merged = merge_episode_meta(current, row, authoritative=authoritative)
            self._write_anime_meta_episode(merged)
        return merged

    def get_anime_meta_episode(self, anime_id: int, ordinal: int) -> AnimeMetaEpisode | None:
        return self._read_anime_meta_episode(anime_id, ordinal, lock=False)

    def get_anime_meta_episodes(self, anime_id: int) -> list[AnimeMetaEpisode]:
        rows = self._db.fetchall(
            """
            SELECT * FROM anime_meta_episode WHERE anime_id = %s ORDER BY episode_ordinal
            """,
            (anime_id,),
        )
        return [_episode_meta_of(r) for r in rows]

    def correct_anime_meta(
        self,
        anime_id: int,
        field: str,
        value: str,
        episode_ordinal: int | None = None,
        *,
        at: datetime,
    ) -> bool:
        """수기 교정 — 검증·전이 규칙은 `meta.py` 정본을 그대로 탄다(SQL 재구현 금지)."""
        if field in ANIME_CORRECTION_FIELDS:
            with self._db.transaction():
                current = self._get_anime_meta_locked(anime_id) or AnimeMeta(anime_id=anime_id)
                self._write_anime_meta(apply_anime_correction(current, field, value, at=at))
            return True
        if field not in EPISODE_CORRECTION_FIELDS:
            raise MetaCorrectionRejected(f"교정 대상 필드 어휘 밖: {field!r}")
        if episode_ordinal is None:
            raise MetaCorrectionRejected(f"{field} 교정은 episode_ordinal 필수(계약 ④ 검증)")
        with self._db.transaction():
            in_axis = self._db.fetchone(
                "SELECT 1 AS ok FROM episode_axis WHERE anime_id = %s AND episode_ordinal = %s",
                (anime_id, episode_ordinal),
            )
            if in_axis is None:
                raise MetaCorrectionRejected(f"축에 없는 회차 교정 요청: {episode_ordinal}")
            current_row = self._read_anime_meta_episode(
                anime_id, episode_ordinal, lock=True
            ) or AnimeMetaEpisode(anime_id=anime_id, episode_ordinal=episode_ordinal)
            self._write_anime_meta_episode(
                apply_episode_correction(current_row, field, value, at=at)
            )
        return True

    def pending_meta_corrections(self, anime_id: int) -> list[MetaCorrection]:
        pending: list[MetaCorrection] = []
        meta = self.get_anime_meta(anime_id)
        if meta is not None and meta.correction_field is not None:
            pending.append(
                MetaCorrection(
                    anime_id=anime_id, field=meta.correction_field, corrected_at=meta.corrected_at
                )
            )
        for row in self.get_anime_meta_episodes(anime_id):
            if row.correction_field is not None:
                pending.append(
                    MetaCorrection(
                        anime_id=anime_id,
                        field=row.correction_field,
                        corrected_at=row.corrected_at,
                        episode_ordinal=row.episode_ordinal,
                    )
                )
        return pending

    def clear_meta_correction(
        self, anime_id: int, episode_ordinal: int | None, corrected_at: datetime
    ) -> bool:
        """compare-and-clear — 읽은 교정 시각이 그대로일 때만 지운다(새 교정 유실 0)."""
        with self._db.transaction():
            if episode_ordinal is None:
                meta = self._get_anime_meta_locked(anime_id)
                if meta is None:
                    return False
                updated, cleared = clear_anime_correction(meta, corrected_at=corrected_at)
                self._write_anime_meta(updated)
                return cleared
            row = self._read_anime_meta_episode(anime_id, episode_ordinal, lock=True)
            if row is None:
                return False
            updated_row, cleared = clear_episode_correction(row, corrected_at=corrected_at)
            self._write_anime_meta_episode(updated_row)
            return cleared

    def set_roster_resolution(self, anime_id: int, resolution: dict | None) -> bool:
        """로스터 해소 기록(크로스 슬라이스 쓰기 접점) — 작품 행이 없으면 빈 행을 만든다."""
        self._db.execute(
            """
            INSERT INTO anime_meta (anime_id, roster_resolution, updated_at)
            VALUES (%s,%s, now())
            ON CONFLICT (anime_id) DO UPDATE SET
                roster_resolution = EXCLUDED.roster_resolution, updated_at = now()
            """,
            (anime_id, json_value(resolution)),
        )
        return True

    # ── anime_song (작품 음악 자산 — 0047) ───────────────────────────
    def upsert_song(self, song: AnimeSong, *, authoritative: bool = False) -> AnimeSong:
        """곡 자산 upsert — 인메모리와 **같은 병합 규칙**(수기 우선·이른 첫 등장 유지, `merge_song`).

        병합 판정을 SQL `ON CONFLICT` 식으로 옮겨 적지 않는다: 규칙이 두 벌이 되면 어느 채널이 이겼는지
        어댑터마다 갈린다. 행 잠금 뒤 파이썬 규칙으로 접고 그 결과를 쓴다(`put_source_mapping`이 SQL
        가드로 푼 것과 달리 여기 규칙은 3분기라 식으로 접히지 않는다).
        """
        with self._db.transaction():
            current = self._read_song(song.anime_id, song.title, lock=True)
            merged = merge_song(current, song, authoritative=authoritative)
            if merged == current:
                # 병합 무동작(재수집이 사람 판정을 못 덮은 경로) — 쓰지 않는다. 쓰면 `updated_at`이
                # 밀려 "재등록(교정) 시각"이라는 컬럼 의미가 매 잡마다 오염된다(감사 축).
                return merged
            self._db.execute(
                """
                INSERT INTO anime_song (
                    anime_id, title, kind, artist,
                    start_ordinal, end_ordinal, episode_range, provenance, actor_name, updated_at
                ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s, now())
                ON CONFLICT (anime_id, title) DO UPDATE SET
                    kind = EXCLUDED.kind,
                    artist = EXCLUDED.artist,
                    start_ordinal = EXCLUDED.start_ordinal,
                    end_ordinal = EXCLUDED.end_ordinal,
                    episode_range = EXCLUDED.episode_range,
                    provenance = EXCLUDED.provenance,
                    actor_name = EXCLUDED.actor_name,
                    updated_at = now()
                """,
                (
                    merged.anime_id,
                    merged.title,
                    merged.kind,
                    merged.artist,
                    merged.span.start,
                    merged.span.end,
                    merged.episode_range,
                    merged.provenance,
                    merged.actor_name,
                ),
            )
            return merged

    def get_songs(self, anime_id: int) -> list[AnimeSong]:
        """작품 곡 자산 전량 — 정렬은 인메모리와 **같은 축**이어야 한다(`COLLATE "C"` = 코드포인트).

        DB 콜레이션(en_US.utf8)은 대소문자·구두점을 접어 파이썬 정렬과 다른 순서를 낸다. 이 순서가
        곧 결정론 delta의 **fold 키 선점 순서**라(`MusicDeltaAppender.plan`), 어댑터마다 다르면 같은
        슬러그를 가진 두 곡 중 게시되는 쪽이 저장 매체에 따라 달라진다.
        """
        rows = self._db.fetchall(
            """
            SELECT kind, title, artist, start_ordinal, end_ordinal,
                   episode_range, provenance, actor_name
              FROM anime_song WHERE anime_id = %s
             ORDER BY start_ordinal, title COLLATE "C"
            """,
            (anime_id,),
        )
        return [_song_of(anime_id, row) for row in rows]

    # ── anime_song_issue (카탈로그 미해석 줄 — 0090) ────────────────
    def replace_song_issues(self, anime_id: int, issues: tuple[SongIssue, ...]) -> None:
        """작품의 미해석 줄 집합을 **권위적으로 교체**한다(인메모리와 같은 규율).

        지우고 다시 넣는다 — upsert만 하면 위키가 고쳐져 해소된 줄이 표에 영원히 남는다(행 수명 =
        마지막 카탈로그 수집). 삭제·삽입을 한 트랜잭션에 묶어 그 사이에 읽는 쪽이 빈 목록을 보지
        않게 한다.
        """
        with self._db.transaction():
            self._db.execute("DELETE FROM anime_song_issue WHERE anime_id = %s", (anime_id,))
            for issue in issues:
                self._db.execute(
                    """
                    INSERT INTO anime_song_issue (
                        anime_id, title, kind, artist, episode_range, reason, recorded_at
                    ) VALUES (%s,%s,%s,%s,%s,%s, now())
                    ON CONFLICT (anime_id, title, kind, episode_range) DO UPDATE SET
                        artist = EXCLUDED.artist,
                        reason = EXCLUDED.reason,
                        recorded_at = now()
                    """,
                    (
                        issue.anime_id,
                        issue.title,
                        issue.kind,
                        issue.artist,
                        issue.episode_range,
                        issue.reason,
                    ),
                )

    def song_issues(self, anime_id: int) -> list[SongIssue]:
        """작품의 미해석 줄 — 정렬 축은 인메모리와 같다(`COLLATE "C"` = 코드포인트).

        DB 콜레이션은 대소문자·구두점을 접어 파이썬 정렬과 다른 순서를 내고, 그 순서가 검수 화면의
        행 순서라 어댑터마다 다르면 같은 작품이 저장 매체에 따라 다르게 보인다.
        """
        rows = self._db.fetchall(
            """
            SELECT title, kind, artist, episode_range, reason
              FROM anime_song_issue WHERE anime_id = %s
             ORDER BY title COLLATE "C", kind COLLATE "C"
            """,
            (anime_id,),
        )
        return [
            SongIssue(
                anime_id=anime_id,
                title=row["title"],
                kind=row["kind"],
                artist=row["artist"],
                episode_range=row["episode_range"],
                reason=row["reason"],
            )
            for row in rows
        ]

    def _read_song(self, anime_id: int, title: str, *, lock: bool) -> AnimeSong | None:
        row = self._db.fetchone(
            """
            SELECT kind, title, artist, start_ordinal, end_ordinal,
                   episode_range, provenance, actor_name
              FROM anime_song WHERE anime_id = %s AND title = %s
            """
            + (" FOR UPDATE" if lock else ""),
            (anime_id, title),
        )
        return None if row is None else _song_of(anime_id, row)

    # ── 내부 ─────────────────────────────────────────────────────────
    def _get_anime_meta_locked(self, anime_id: int) -> AnimeMeta | None:
        return self._read_anime_meta(anime_id, lock=True)

    def _read_anime_meta(self, anime_id: int, *, lock: bool) -> AnimeMeta | None:
        row = self._db.fetchone(
            "SELECT * FROM anime_meta WHERE anime_id = %s" + (" FOR UPDATE" if lock else ""),
            (anime_id,),
        )
        if row is None:
            return None
        return AnimeMeta(
            anime_id=row["anime_id"],
            title_native=row["title_native"],
            title_romaji=row["title_romaji"],
            title_english=row["title_english"],
            title_ko=row["title_ko"],
            title_ko_provenance=row["title_ko_provenance"],
            roster_resolution=row["roster_resolution"],
            correction_field=row["correction_field"],
            corrected_at=row["corrected_at"],
        )

    def _write_anime_meta(self, meta: AnimeMeta) -> None:
        self._db.execute(
            """
            INSERT INTO anime_meta (
                anime_id, title_native, title_romaji, title_english, title_ko,
                title_ko_provenance, roster_resolution, correction_field, corrected_at, updated_at
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s, now())
            ON CONFLICT (anime_id) DO UPDATE SET
                title_native = EXCLUDED.title_native,
                title_romaji = EXCLUDED.title_romaji,
                title_english = EXCLUDED.title_english,
                title_ko = EXCLUDED.title_ko,
                title_ko_provenance = EXCLUDED.title_ko_provenance,
                roster_resolution = EXCLUDED.roster_resolution,
                correction_field = EXCLUDED.correction_field,
                corrected_at = EXCLUDED.corrected_at,
                updated_at = now()
            """,
            (
                meta.anime_id,
                meta.title_native,
                meta.title_romaji,
                meta.title_english,
                meta.title_ko,
                meta.title_ko_provenance,
                json_value(dict(meta.roster_resolution) if meta.roster_resolution else None),
                meta.correction_field,
                meta.corrected_at,
            ),
        )

    def _read_anime_meta_episode(
        self, anime_id: int, ordinal: int, *, lock: bool
    ) -> AnimeMetaEpisode | None:
        row = self._db.fetchone(
            "SELECT * FROM anime_meta_episode WHERE anime_id = %s AND episode_ordinal = %s"
            + (" FOR UPDATE" if lock else ""),
            (anime_id, ordinal),
        )
        return None if row is None else _episode_meta_of(row)

    def _write_anime_meta_episode(self, row: AnimeMetaEpisode) -> None:
        self._db.execute(
            """
            INSERT INTO anime_meta_episode (
                anime_id, episode_ordinal, episode_title_en, episode_title_en_provenance,
                episode_title_ko, episode_title_ko_provenance,
                correction_field, corrected_at, updated_at
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s, now())
            ON CONFLICT (anime_id, episode_ordinal) DO UPDATE SET
                episode_title_en = EXCLUDED.episode_title_en,
                episode_title_en_provenance = EXCLUDED.episode_title_en_provenance,
                episode_title_ko = EXCLUDED.episode_title_ko,
                episode_title_ko_provenance = EXCLUDED.episode_title_ko_provenance,
                correction_field = EXCLUDED.correction_field,
                corrected_at = EXCLUDED.corrected_at,
                updated_at = now()
            """,
            (
                row.anime_id,
                row.episode_ordinal,
                row.episode_title_en,
                row.episode_title_en_provenance,
                row.episode_title_ko,
                row.episode_title_ko_provenance,
                row.correction_field,
                row.corrected_at,
            ),
        )


_PLOT_BASIS_COLUMNS = (
    "episode_ordinal, basis, reason, wiki_english_chars, threshold_chars, source_revision,"
    " decided_job_id, decided_at"
)


def _plot_basis_of(anime_id: int, row: dict[str, Any]) -> PlotBasisDecision:
    return PlotBasisDecision(
        anime_id=anime_id,
        episode_ordinal=row["episode_ordinal"],
        basis=row["basis"],
        reason=row["reason"],
        wiki_english_chars=row["wiki_english_chars"],
        threshold_chars=row["threshold_chars"],
        source_revision=row["source_revision"],
        decided_job_id=row["decided_job_id"],
        decided_at=row["decided_at"],
    )


def _episode_meta_of(row: dict[str, Any]) -> AnimeMetaEpisode:
    return AnimeMetaEpisode(
        anime_id=row["anime_id"],
        episode_ordinal=row["episode_ordinal"],
        episode_title_en=row["episode_title_en"],
        episode_title_en_provenance=row["episode_title_en_provenance"],
        episode_title_ko=row["episode_title_ko"],
        episode_title_ko_provenance=row["episode_title_ko_provenance"],
        correction_field=row["correction_field"],
        corrected_at=row["corrected_at"],
    )


def _song_of(anime_id: int, row: dict[str, Any]) -> AnimeSong:
    return AnimeSong(
        anime_id=anime_id,
        kind=row["kind"],
        title=row["title"],
        artist=row["artist"],
        span=EpisodeSpan(start=row["start_ordinal"], end=row["end_ordinal"]),
        episode_range=row["episode_range"],
        provenance=row["provenance"],
        actor_name=row["actor_name"],
    )
