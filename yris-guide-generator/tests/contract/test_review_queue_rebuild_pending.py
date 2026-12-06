"""검수 큐의 다시 만들어질 뷰 두 열 — 결정적 기판(인메모리)이 계약 뷰의 4튜플 조인을 재현하는가.

PG 경로(계약 뷰 `v_review_queue` 말미 두 열)는 `tests/contract/test_pg_fact_list_views.py`가 본다. 여기서는
인메모리 계약 저장소가 물질화 저장소의 기록 행을 그대로 읽어 같은 값을 내는지만 본다.
"""

from __future__ import annotations

import uuid
from datetime import UTC, datetime

from contracts.store import MaterializedViewRow, ViewKey
from contracts.store_memory import InMemoryContractStore
from pipeline.materialize import models as mat_models
from pipeline.store_bridge import InMemoryViewStore

ANIME = 77
AT = datetime(2026, 10, 1, tzinfo=UTC)


def _store_with_views(source: InMemoryViewStore | None) -> InMemoryContractStore:
    store = InMemoryContractStore(rebuild_pending_source=source)
    for lang, block in (("en", "timeline"), ("ko", "timeline"), ("en", "clue-board")):
        row = MaterializedViewRow(key=ViewKey(ANIME, 7, lang, block), status="draft", input_hash="h")
        store.put_view(row)
    return store


def test_review_queue_flags_views_with_a_rebuild_record_and_its_time() -> None:
    views = InMemoryViewStore()
    en, ko = (mat_models.ViewKey(ANIME, 7, lang, "timeline") for lang in ("en", "ko"))
    views.replace_rebuild_pending(
        ANIME,
        [mat_models.RebuildPendingRow(key=en, cause="corrected"), mat_models.RebuildPendingRow(key=ko)],
        job_id=uuid.uuid4(),
        at=AT,
    )

    rows = _store_with_views(views).review_queue(ANIME)

    assert sorted((r.block_type, r.lang, r.rebuild_pending, r.rebuild_pending_at) for r in rows) == [
        ("clue-board", "en", False, None),
        ("timeline", "en", True, AT),
        ("timeline", "ko", True, AT),
    ]


def test_review_queue_without_a_rebuild_source_reports_no_record() -> None:
    rows = _store_with_views(None).review_queue(ANIME)

    assert {(r.rebuild_pending, r.rebuild_pending_at) for r in rows} == {(False, None)}
