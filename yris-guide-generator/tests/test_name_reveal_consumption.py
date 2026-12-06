"""공개 회차 기록 × 잡 — 다음 잡의 후보 소비·지우기 지점·한국어 새 가림 검사·요약 재판단.

대상: `pipeline.assembly.RematerializingMaterializeNode`(원어 후보·지우기)·`TranslateNode`(번역 지우기·
`published_mask_added`)·정책 고정이 요약 완결도에 닿는 경로. 어드민 저장은 계약 함수가 하는 일을 인메모리로
흉내 낸다 — 정책 줄에 새 공개 회차·근거 `manual`을 쓰고, 그 저장이 고른 뷰마다 기록 행을 넣는다.

원어 쪽 기판은 `tests/support/assembly_support.py`(실 LLM 0 — 회차 요약 블록, 경계 1·2 뷰가 모두 「Sukuna」를
싣는다). 번역 쪽은 `tests/support/materialize.py`의 인메모리 저장소로 번역 노드만 돈다.
"""

from __future__ import annotations

import uuid
from dataclasses import dataclass, replace
from datetime import UTC, datetime, timedelta

from observability.trace import CollectingAlertSink, RunObserver
from orchestration.job import EpisodeRange, JobType
from orchestration.runner import DagRunner
from pipeline.assembly import build_pipeline
from pipeline.materialize.models import (
    BLOCK_CLUE_BOARD,
    LANG_EN,
    LANG_KO,
    REVEAL_MASK,
    REVEAL_UNMASK,
    NameRevealPendingRow,
    NameSource,
    ViewKey,
)
from pipeline.process.models import NamePolicyRow, UnitKind
from pipeline.process.name_policy import BASIS_MANUAL

from tests.support.assembly_support import E2E_ANIME, E2E_BLOCK, E2E_ENTITY, TAG_LOCALIZE, build_e2e_deps
from tests.support.builders import MutableClock, config_snapshot, make_spec, place_running_job

_CONFIG = config_snapshot(ratios={"default": 1.0})
T0 = datetime(2026, 10, 27, 9, 0, tzinfo=UTC)


@dataclass
class World:
    assembly: object
    handles: dict
    store: object
    clock: MutableClock

    @property
    def repo(self):
        return self.assembly.view_repository

    @property
    def view_store(self):
        store = self.repo.view_store
        return getattr(store, "inner", store)

    @property
    def tables(self):
        return self.handles["stores"].process

    def run(self, job_type: JobType, episode_range: EpisodeRange):
        self.assembly.ledger.clear()
        spec = make_spec(
            job_id=uuid.uuid4(), job_type=job_type, anime_id=E2E_ANIME, episode_range=episode_range
        )
        place_running_job(self.store, spec, self.clock)
        self.clock.advance(60)
        outcome = DagRunner(
            store=self.store, nodes=self.assembly.nodes, digesters=self.assembly.digesters, clock=self.clock
        ).run(spec, _CONFIG, RunObserver.for_job(spec.job_id, CollectingAlertSink()))
        self.clock.advance(60)
        return outcome

    def incremental(self, episode_range: EpisodeRange | None = None):
        return self.run(JobType.INCREMENTAL, episode_range or EpisodeRange.empty())

    def save(self, name_key: str, reveal: int | None, rows, *, at: datetime = T0) -> None:
        """어드민 저장 — 정책 줄 고정 + 고른 뷰마다 기록 행(경계, 언어, 방향, 기준값)."""
        current = self.tables.name_policy_row(E2E_ANIME, name_key)
        self.tables.write_name_policy(replace(current, reveal_start=reveal, reveal_basis=BASIS_MANUAL))
        for boundary, lang, direction, baseline in rows:
            row = NameRevealPendingRow(
                key=_key(boundary, lang), name_key=name_key, direction=direction,
                baseline_reveal_start=baseline, surface_hit=True, change_id=1, recorded_at=at,
            )
            self.view_store.name_reveal_rows[(*_marker(row.key), name_key)] = row

    def reveal_rows(self) -> set[tuple[int, str, str]]:
        rows = self.view_store.name_reveal_pending(E2E_ANIME)
        return {(r.key.boundary_n, r.key.lang, r.name_key) for r in rows}

    def versions(self, key: ViewKey) -> int:
        return len(self.view_store.version_log[_marker(key)])

    def localize_calls(self) -> int:
        return sum(1 for _model, system, _user in self.handles["llm"].calls if TAG_LOCALIZE in system)


def _key(boundary: int, lang: str = LANG_EN) -> ViewKey:
    return ViewKey(anime_id=E2E_ANIME, boundary_n=boundary, lang=lang, block_type=E2E_BLOCK.value)


def _marker(key: ViewKey) -> tuple[int, int, str, str]:
    return (key.anime_id, key.boundary_n, key.lang, key.block_type)


def _world() -> World:
    deps, handles = build_e2e_deps()
    world = World(build_pipeline(deps), handles, _job_store(), MutableClock())
    world.run(JobType.ONBOARDING, EpisodeRange(start=1, end=2))
    return world


def _job_store():
    from orchestration.store_memory import InMemoryJobStore

    return InMemoryJobStore()


def _absent_name(world: World) -> str:
    """본문 어디에도 없는 이름의 정책 줄(자막 출처 — 정책 단계가 지우지 않는다)."""
    world.tables.write_name_policy(
        NamePolicyRow(
            anime_id=E2E_ANIME, name_key="Gojo", surface="Gojo", reveal_start=1, source=NameSource.SUBTITLE,
            surfaces=("Gojo",), reveal_basis="subtitle", group_key="Gojo", name_role="subtitle",
        )
    )
    return "Gojo"


_ALL_FOUR = [(n, lang) for n in (1, 2) for lang in (LANG_EN, LANG_KO)]


# ── 원어 소비 ─────────────────────────────────────────────────────────
def test_a_later_reveal_rebuilds_the_views_that_show_the_name_and_clears_their_rows() -> None:
    """스쿠나 1화 → 3화 저장 뒤 구간 밖 새 회차 잡 — 그 이름이 나오는 경계 1·2 뷰가 다시 만들어져 가려지고,
    두 언어 기록 행이 지워진다(케이스 32)."""
    world = _world()
    before = {key: world.versions(key) for key in (_key(1), _key(2))}
    world.save(E2E_ENTITY, 3, [(n, lang, REVEAL_MASK, 1) for n, lang in _ALL_FOUR])

    world.incremental(EpisodeRange(start=3, end=3))

    assert {key: world.versions(key) for key in before} == {key: n + 1 for key, n in before.items()}
    # 회차 제목(「Ryomen Sukuna」)은 축 데이터라 게이트 밖이다 — 본문만 본다.
    assert world.repo.get_view(_key(1)).payload["view"]["synopsisText"].startswith("[???] speaks")
    assert world.reveal_rows() == set()


def test_rows_of_a_name_absent_from_the_views_are_cleared_without_a_rebuild() -> None:
    """본문에 없는 이름의 기록 — 후보로 올라 지문이 같다고 판정되고, 행만 지워진다. 뷰는 새 판도 번역 콜도
    없다(케이스 32)."""
    world = _world()
    name = _absent_name(world)
    world.incremental()  # 새 정책 줄을 지문에 싣는 잡 — 그 뒤를 기준으로 본다
    before = {key: world.versions(key) for key in (_key(n, lang) for n, lang in _ALL_FOUR)}
    calls = world.localize_calls()
    world.save(name, 5, [(n, lang, REVEAL_MASK, 1) for n, lang in _ALL_FOUR])

    world.incremental()

    assert {key: world.versions(key) for key in before} == before
    assert world.localize_calls() == calls
    assert world.reveal_rows() == set()


def test_a_row_saved_again_after_the_job_read_it_survives_the_rebuild() -> None:
    """잡이 기록을 읽은 뒤 같은 이름을 다시 저장했다 — 잡이 그 뷰를 써도 새 행은 남는다(케이스 33)."""
    world = _world()
    world.save(E2E_ENTITY, 3, [(1, LANG_EN, REVEAL_MASK, 1)])
    inner = world.view_store
    original = inner.write_view
    resaved: list[ViewKey] = []

    def write_then_resave(view, **kwargs):
        wrote = original(view, **kwargs)
        if view.key == _key(1) and not resaved:
            resaved.append(view.key)  # 잡이 행을 읽은 뒤, 그 뷰를 쓰는 사이에 어드민이 다시 저장했다
            world.save(E2E_ENTITY, 4, [(1, LANG_EN, REVEAL_MASK, 1)], at=T0 + timedelta(minutes=5))
        return wrote

    inner.write_view = write_then_resave

    world.incremental()

    assert resaved == [_key(1)]
    (row,) = inner.name_reveal_pending(E2E_ANIME)
    assert (row.key, row.recorded_at) == (_key(1), T0 + timedelta(minutes=5))


def test_rows_whose_view_is_gone_are_cleared_when_candidates_are_built() -> None:
    """기록 행의 뷰가 사라졌다(축 정리) — 원어·번역 행 모두 후보를 만들 때 지운다(케이스 36)."""
    world = _world()
    world.save(E2E_ENTITY, 1, [(9, LANG_EN, REVEAL_MASK, 1), (9, LANG_KO, REVEAL_MASK, 1)])

    world.incremental()

    assert world.reveal_rows() == set()


# ── 요약 재판단 ───────────────────────────────────────────────────────
def _pinned_summary_world(name: str, episode: int):
    """두 회차 요약이 「Ymir」를 쓰는 작품에 이름 둘(Ymir 1화·Zoro 1화)을 실어 한 번 다 돈 상태."""
    from tests.pipeline.process.test_node import _cfg, _ctx, _node, _run_all, _ymir_repo
    from tests.support.process_builders import FakeSummaryLlm, make_derive_fact

    repo = _ymir_repo()
    repo.facts[42] = [make_derive_fact("Ymir", 1), make_derive_fact("Zoro", 1)]
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(_node(repo, cfg=_cfg(recap_window_k=99)), ctx, spec)
    # 어드민 저장 — 그 줄의 공개 회차를 고정한다.
    row = next(r for r in repo.name_policy_rows(42) if r.name_key == name)
    repo.write_name_policy(replace(row, reveal_start=episode, reveal_basis=BASIS_MANUAL))
    llm = FakeSummaryLlm()
    return repo, _node(repo, summary_llm=llm, cfg=_cfg(recap_window_k=99)), llm, ctx


def test_a_saved_reveal_reenters_the_summary_and_reuses_it_when_nothing_leaks() -> None:
    """요약에 없는 이름(Zoro)을 1화 → 5화로 저장 — 요약 입력 지문이 바뀌어 다시 들어오고, 누출이 없으니 콜
    없이 재사용한다(케이스 37)."""
    from pipeline.process.models import SummaryKind

    repo, node, llm, ctx = _pinned_summary_world("Zoro", 5)
    before = {s.boundary_n: s.text for s in repo.reading_summaries(42) if s.kind is SummaryKind.SEASON}
    unit = node._unit(UnitKind.SUMMARY, 42)

    assert node.exists(unit) is False
    node.run(unit, ctx)

    assert llm.roll_calls == []
    after = {s.boundary_n: s.text for s in repo.reading_summaries(42) if s.kind is SummaryKind.SEASON}
    assert after == before
    assert node.exists(unit) is True


def test_a_saved_later_reveal_of_a_name_in_the_summary_regates_it() -> None:
    """요약에 나오는 이름(Ymir)을 1화 → 3화로 늦췄다 — 다시 들어와 1·2화 요약을 다시 판단한다(누출이면 폐기)
    (케이스 37)."""
    from pipeline.process.models import SummaryKind

    repo, node, _llm, ctx = _pinned_summary_world("Ymir", 3)
    unit = node._unit(UnitKind.SUMMARY, 42)

    assert node.exists(unit) is False
    node.run(unit, ctx)

    assert [s for s in repo.reading_summaries(42) if s.kind is SummaryKind.SEASON] == []
    assert {iso.boundary_n for iso in repo.summary_isolations(42)} == {1, 2}


# ── 번역 쪽 — 한국어 새 가림·앞당김 회귀 ──────────────────────────────────
A = 42
_BIERBEL = "비어벨"
_WITH_NAME = f"{_BIERBEL}이 남긴 단서"


def _translate_world(*, published_reveal: int | None, policy_reveal: int | None, translation: str):
    """경계 5 단서판 한 장 — 한국어 표기만 가진 명단 줄 「비어벨」(영어 원문에는 없다)과, 번역이 그 표기를
    쓰는지(`translation`)를 고른다. 게시본은 `published_reveal` 정책으로 실제 조립하고, 정책을
    `policy_reveal`로 옮긴 뒤의 번역 노드를 돌려준다.

    저장소는 운영처럼 원천 줄거리 표면을 갖는다 — 영어 원문에 근거가 없는 한국어 표기는 번역 누출 검사가
    잡아 가리고, 그 검사는 원천 표면이 있어야 켜진다.
    """
    from dataclasses import dataclass

    from pipeline.materialize.localize import Localizer
    from pipeline.materialize.translate_node import TranslateNode

    from tests.support.materialize import FixtureLlm, InMemoryMaterializeRepo
    from tests.test_materialize_node import _config
    from tests.test_translate_view import _MODEL_ID, _PROMPTS, _assemble_en, _assemble_ko, _clue

    @dataclass
    class _SourcedRepo(InMemoryMaterializeRepo):
        def name_source_prose(self, anime_id: int) -> list[tuple[int, str]]:
            return [(n, f"Episode {n}: a clue is found near the walls.") for n in range(1, 11)]

    roster = NamePolicyRow(
        anime_id=A, name_key=_BIERBEL, surface=_BIERBEL, reveal_start=published_reveal,
        source=NameSource.ROSTER, surfaces=(_BIERBEL,),
    )
    repo = _SourcedRepo(
        deltas=[_clue("d1", n=3, items=[{"title": "First clue", "description": "Alpha"}])],
        policy_rows=[roster],
    )
    llm = FixtureLlm(table={"Alpha": translation, "First clue": "첫 단서"}, default="번역:")
    key = ViewKey(A, 5, LANG_KO, BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    _assemble_ko(repo, key, llm=llm)
    repo.policy_rows = [replace(roster, reveal_start=policy_reveal, reveal_basis=BASIS_MANUAL)]
    node = TranslateNode(
        repo,
        _config(),
        Localizer(llm, model="gemini-3.5-flash"),
        blocks=(BLOCK_CLUE_BOARD,),
        model_identity=_MODEL_ID,
        render_prompts=_PROMPTS,
    )
    return repo, node, key


def _reveal_row(
    key: ViewKey, direction: str, baseline: int | None, *, minute: int = 0
) -> NameRevealPendingRow:
    return NameRevealPendingRow(
        key=key, name_key=_BIERBEL, direction=direction, baseline_reveal_start=baseline,
        recorded_at=T0 + timedelta(minutes=minute),
    )


def _published(repo, key: ViewKey):
    return repo.views[(key.anime_id, key.boundary_n, key.lang, key.block_type)]


def _spec():
    from orchestration.job import EpisodeRange as Range

    return make_spec(anime_id=A, episode_range=Range(start=5, end=5))


def test_a_later_korean_only_spelling_left_in_the_published_view_is_masked_by_the_rebuild() -> None:
    """한국어 표기만 가진 명단 줄을 3화 → 10화로 늦췄고 경계 5 한국어 게시본에 그 표기가 드러나 있다 — 지문은
    그대로라도 다시 만들고, 새 판은 그 표기를 가리며(가림 토큰·가림 기록), 다음 잡은 다시 만들지 않는다
    (케이스 34 — 매 잡 재번역 고리 없음)."""
    from pipeline.materialize.translate_node import translated_view_unit

    repo, node, key = _translate_world(published_reveal=3, policy_reveal=10, translation=_WITH_NAME)
    assert _BIERBEL in str(_published(repo, key).payload)
    repo.reveal_rows = [_reveal_row(key, REVEAL_MASK, 3)]

    assert key in node.planned_keys(_spec())
    assert not node.exists(translated_view_unit(key))
    node.run(translated_view_unit(key), None)

    rebuilt = _published(repo, key)
    assert _BIERBEL not in str(rebuilt.payload)
    assert rebuilt.payload["view"]["clue"][0]["description"] == "[???]이 남긴 단서"
    assert (rebuilt.mask_token_count, rebuilt.masked_surfaces) == (1, (_BIERBEL,))
    assert repo.reveal_rows == []

    repo.reveal_rows = [_reveal_row(key, REVEAL_MASK, 3, minute=5)]  # 같은 이름을 다시 저장했다
    assert key not in node.planned_keys(_spec())
    assert repo.reveal_rows == []


def test_a_later_korean_only_spelling_absent_from_the_published_view_clears_the_row() -> None:
    """같은 늦춤인데 게시본에 그 표기가 없다 — 같음으로 판정되고 행만 지운다(케이스 34)."""
    repo, node, key = _translate_world(published_reveal=3, policy_reveal=10, translation="낡은 단서")
    repo.reveal_rows = [_reveal_row(key, REVEAL_MASK, 3)]

    assert key not in node.planned_keys(_spec())
    assert repo.reveal_rows == []


def test_an_unmask_row_does_not_trigger_the_new_mask_check() -> None:
    """앞당김 행만 있는 뷰는 새 가림 검사를 타지 않는다 — 게시본에 그 표기가 있어도 같음(무관한 재번역
    없음)."""
    repo, node, key = _translate_world(published_reveal=3, policy_reveal=3, translation=_WITH_NAME)
    repo.reveal_rows = [_reveal_row(key, REVEAL_UNMASK, 10)]

    assert key not in node.planned_keys(_spec())
    assert repo.reveal_rows == []


def test_an_earlier_korean_only_spelling_rebuilds_through_the_lifted_mask_check() -> None:
    """한국어 표기 가림을 10화 → 3화로 앞당겼다 — 기존 「게시본 가림 풀림」 검사로 다시 만들어 그 표기가
    나오고, 행을 지운다(케이스 35 — 회귀)."""
    from pipeline.materialize.translate_node import translated_view_unit

    repo, node, key = _translate_world(published_reveal=10, policy_reveal=3, translation=_WITH_NAME)
    assert _published(repo, key).masked_surfaces == (_BIERBEL,)
    repo.reveal_rows = [_reveal_row(key, REVEAL_UNMASK, 10)]

    assert key in node.planned_keys(_spec())
    node.run(translated_view_unit(key), None)

    assert _published(repo, key).payload["view"]["clue"][0]["description"] == _WITH_NAME
    assert repo.reveal_rows == []
