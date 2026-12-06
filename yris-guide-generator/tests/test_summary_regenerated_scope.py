"""요약 재생성 원인의 범위 — 기계 원인은 다시 만든 요약을 실제로 싣는 뷰에만 붙는다.

대상: `pipeline.assembly.RematerializeLedger`(다시 만든 요약 기록·뷰별 원인)와 `serves_summary`(조립과 같은
소비 규칙 — 블록요약은 그 뷰의 압축 카드 행 키, 시즌 요약은 시즌 카드가 싣는 경계 이하 최신 판). 잡 원인으로
두면 같은 잡에서 다른 이유로 다시 만든 뷰까지 승인이 풀렸다 — 이름 공개를 앞당겨 누출로 버려졌던 시즌 요약이
다시 만들어지면, 그 이름만 풀린 회차 요약 뷰들이 함께 재승인으로 떨어졌다.

통합 기판은 `tests/test_fact_apply_assembly.py`의 조립 세계에 시즌 요약 블록을 더한 것이다(실 LLM 0).
"""

from __future__ import annotations

from dataclasses import replace
from datetime import UTC, datetime

from pipeline.assembly import (
    SUMMARY_REGENERATED_CAUSE,
    RegeneratedSummary,
    RematerializeLedger,
    serves_summary,
)
from pipeline.extract.vocab import Block
from pipeline.materialize.models import (
    BLOCK_EPISODE_SUMMARY,
    BLOCK_SEASON_SUMMARY,
    LANG_EN,
    LANG_KO,
    REVEAL_MASK,
    REVEAL_UNMASK,
    NameRevealPendingRow,
    SummaryRow,
    ViewKey,
)
from pipeline.process.models import season_unit_id
from pipeline.process.name_policy import BASIS_MANUAL
from pipeline.process.summary import block_summary_key

from tests.support.assembly_support import E2E_ANIME, E2E_ENTITY, build_e2e_deps
from tests.support.builders import MutableClock
from tests.test_fact_apply_assembly import World

_UNIT = season_unit_id(E2E_ANIME, 1)


def _key(boundary: int, block: str, lang: str = LANG_EN) -> ViewKey:
    return ViewKey(anime_id=E2E_ANIME, boundary_n=boundary, lang=lang, block_type=block)


def _season(boundary: int, version: str = "v") -> SummaryRow:
    return SummaryRow(
        summary_key=f"season:{E2E_ANIME}:{_UNIT}:n={boundary}", anime_id=E2E_ANIME, kind="season-summary",
        unit_id=_UNIT, boundary_n=boundary, text="t", version=version,
    )


def _regenerated(row: SummaryRow) -> RegeneratedSummary:
    return RegeneratedSummary(
        anime_id=row.anime_id, kind=row.kind, unit_id=row.unit_id, boundary_n=row.boundary_n,
        summary_key=row.summary_key,
    )


# ── 소비 규칙(단위) ───────────────────────────────────────────────────
def test_a_season_summary_is_served_by_the_season_views_that_show_it_as_the_latest_version() -> None:
    """경계 2 요약을 다시 만들었다 — 시즌 카드가 그 판을 싣는 경계 2·3 시즌 요약 뷰만이고, 경계 4부터는 그
    뒤 판(경계 4)을 싣는다. 경계 1 뷰와 다른 블록 뷰는 싣지 않는다."""
    rows = (_season(1), _season(2), _season(4))
    regenerated = _regenerated(rows[1])

    served = {n: serves_summary(_key(n, BLOCK_SEASON_SUMMARY), regenerated, rows) for n in (1, 2, 3, 4, 5)}

    assert served == {1: False, 2: True, 3: True, 4: False, 5: False}
    assert serves_summary(_key(2, BLOCK_SEASON_SUMMARY, LANG_KO), regenerated, rows) is True
    assert serves_summary(_key(2, BLOCK_EPISODE_SUMMARY), regenerated, rows) is False


def test_a_block_summary_is_served_by_the_views_whose_card_row_key_it_is() -> None:
    """블록요약은 그 뷰의 압축 카드 행 키(두 언어가 같은 행을 공유한다)로 가른다."""
    key = _key(3, "clue-board")
    regenerated = RegeneratedSummary(
        anime_id=E2E_ANIME, kind="block-summary", unit_id="n=3", boundary_n=3,
        summary_key=block_summary_key(E2E_ANIME, "clue-board", "n=3"),
    )

    assert serves_summary(key, regenerated, ()) is True
    assert serves_summary(replace(key, lang=LANG_KO), regenerated, ()) is True
    assert serves_summary(replace(key, boundary_n=4), regenerated, ()) is False
    assert serves_summary(replace(key, block_type="timeline"), regenerated, ()) is False


def test_the_ledger_puts_the_cause_on_serving_views_only_and_on_every_view_when_it_cannot_read() -> None:
    """원인은 잡 원인이 아니라 뷰별이다 — 요약 행을 못 읽으면(또는 읽기 표면이 없으면) 그 작품 뷰 전부에
    붙인다(닫는 쪽)."""
    ledger = RematerializeLedger()
    rows = (_season(1), _season(2))
    ledger.record_regenerated_summary(
        replace(_season(2), kind=_SeasonKind(), text="t")  # ReadingSummary와 같은 모양(종류가 열거형)
    )
    ledger.summary_rows = lambda _anime: rows

    def kinds(key: ViewKey) -> set[str]:
        return {c.kind for c in ledger.view_causes_for(key)}

    assert ledger.succession_causes().causes == ()
    assert kinds(_key(2, BLOCK_SEASON_SUMMARY)) == {SUMMARY_REGENERATED_CAUSE}
    assert kinds(_key(1, BLOCK_SEASON_SUMMARY)) == set()
    assert kinds(_key(2, BLOCK_EPISODE_SUMMARY)) == set()

    def broken(_anime):
        raise RuntimeError("summary read failed")

    ledger._summary_rows_memo.clear()
    ledger.summary_rows = broken
    assert kinds(_key(2, BLOCK_EPISODE_SUMMARY)) == {SUMMARY_REGENERATED_CAUSE}

    ledger.summary_rows = None
    assert kinds(_key(1, BLOCK_SEASON_SUMMARY)) == {SUMMARY_REGENERATED_CAUSE}
    assert kinds(ViewKey(anime_id=E2E_ANIME + 1, boundary_n=1, lang=LANG_EN, block_type="timeline")) == set()


class _SeasonKind:
    value = "season-summary"


# ── 통합 — 앞당김·사실 교정 ────────────────────────────────────────────
def _season_world(*, roll=None) -> World:
    """회차 요약 + 시즌 요약 블록 세계. `roll`을 주면 롤링 요약 문장을 그 함수로 만든다."""
    from contracts.store_memory import InMemoryContractStore
    from orchestration.job import EpisodeRange, JobType
    from orchestration.store_memory import InMemoryJobStore
    from pipeline.assembly import build_pipeline

    deps, handles = build_e2e_deps(blocks=(Block.EPISODE_SUMMARY, Block.SEASON_SUMMARY))
    if roll is not None:
        handles["clients"].summary_llm.roll_fn = roll
    contract = InMemoryContractStore()
    deps = replace(deps, stores=replace(deps.stores, contract=contract))
    world = World(build_pipeline(deps), handles, contract, InMemoryJobStore(), MutableClock())
    world.run(JobType.ONBOARDING, EpisodeRange(start=1, end=2))
    return world


_ALL = [(n, block, lang) for n in (1, 2) for block in (BLOCK_EPISODE_SUMMARY, BLOCK_SEASON_SUMMARY)
        for lang in (LANG_EN, LANG_KO)]


def _approve(world: World) -> None:
    for n, block, lang in _ALL:
        world.approve(_key(n, block, lang))


def _status(world: World, n: int, block: str, lang: str = LANG_EN) -> str:
    return world.status(_key(n, block, lang)).status


def _save(world: World, before: int | None, after: int | None, *, at: int = 0) -> None:
    """어드민 저장 흉내 — 스쿠나 줄 고정 + 계약 함수의 대상 뷰 규칙대로 기록 행(늦춤은 구간 활성 판 전부,
    앞당김은 가림 토큰이 있거나 가림 기록이 그 이름 표기와 겹치는 판만)."""
    tables = world.assembly.process_repository.tables
    current = tables.name_policy_row(E2E_ANIME, E2E_ENTITY)
    tables.write_name_policy(replace(current, reveal_start=after, reveal_basis=BASIS_MANUAL))
    markers = [m for m in world.repo.view_markers() if m[0] == E2E_ANIME]
    last = max(m[1] for m in markers)
    lo = min(v for v in (before, after) if v is not None)
    hi = max(last + 1 if v is None else v for v in (before, after)) - 1
    spellings = {"Sukuna", "스쿠나"}
    store = world.repo.view_store
    inner = getattr(store, "inner", store)
    for marker in markers:
        n = marker[1]
        masked_before = before is None or before > n
        masked_after = after is None or after > n
        if not lo <= n <= hi or masked_before == masked_after:
            continue
        view = world.repo.get_view(ViewKey(*marker))
        if not masked_after and view.mask_token_count == 0 and not spellings & set(view.masked_surfaces):
            continue
        inner.name_reveal_rows[(*marker, E2E_ENTITY)] = NameRevealPendingRow(
            key=ViewKey(*marker),
            name_key=E2E_ENTITY,
            direction=REVEAL_MASK if masked_after else REVEAL_UNMASK,
            baseline_reveal_start=before, surface_hit=True, change_id=1,
            recorded_at=datetime(2026, 10, 27, 9, at, tzinfo=UTC),
        )


def test_an_earlier_reveal_that_regenerates_the_season_summary_closes_only_the_season_views() -> None:
    """요약 문장에 든 이름(스쿠나)을 3화 → 1화로 앞당겼다 — 누출로 버려졌던 시즌 요약이 다시 만들어져 그
    요약을 싣는 시즌 요약 뷰는 재승인, 그 요약을 싣지 않는 회차 요약 뷰는 앞당김으로 승인 유지(가)."""
    world = _season_world()
    _save(world, 1, 3)
    world.incremental()
    assert not [s for s in world.repo.summaries(E2E_ANIME) if s.kind == "season-summary"]  # 누출로 버려졌다
    _approve(world)
    _save(world, 3, 1, at=5)

    world.incremental()

    assert any("Sukuna" in s.text for s in world.repo.summaries(E2E_ANIME) if s.kind == "season-summary")
    for n in (1, 2):
        for lang in (LANG_EN, LANG_KO):
            assert _status(world, n, BLOCK_EPISODE_SUMMARY, lang) == "approved"
            assert _status(world, n, BLOCK_SEASON_SUMMARY, lang) == "validated"


def test_a_fact_correction_that_regenerates_the_season_summary_closes_only_the_views_that_show_it() -> None:
    """2화 사실 교정을 소화한 잡 — 고친 회차 요약 뷰는 교정으로 승인 유지, 경계 2 롤링 요약을 싣는 경계 2 시즌
    요약 뷰는 재승인, 그 판을 싣지 않는 경계 1 시즌 요약 뷰는 그대로(나)."""
    world = _season_world(roll=lambda _previous, delta: delta)
    _approve(world)
    world.correct(2, "Corrected synopsis for episode two.")

    world.incremental()

    season_two = [
        s for s in world.repo.summaries(E2E_ANIME) if s.kind == "season-summary" and s.boundary_n == 2
    ]
    assert season_two and "Corrected synopsis" in season_two[0].text
    assert (world.status(_key(2, BLOCK_EPISODE_SUMMARY)).status,
            world.status(_key(2, BLOCK_EPISODE_SUMMARY)).is_succession) == ("approved", True)
    assert _status(world, 2, BLOCK_SEASON_SUMMARY) == "validated"
    assert _status(world, 1, BLOCK_SEASON_SUMMARY) == "approved"
    assert _status(world, 1, BLOCK_EPISODE_SUMMARY) == "approved"
