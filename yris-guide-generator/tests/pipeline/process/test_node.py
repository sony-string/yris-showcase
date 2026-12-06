"""process 노드 — 서브스테이지 run·멱등·격리·종료 조건 verdict·관측(작업 6).

러너↔노드 계약 통합. 실 LLM·실 임베딩 0(픽스처).
"""

from __future__ import annotations

from datetime import UTC, datetime

import pytest
from gates.name_exposure import NameExposurePolicyTable
from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.nodes import NodeContext, TerminationCharacter
from pipeline.materialize.relevance import SharedRelevance
from pipeline.process.config import ProcessConfig
from pipeline.process.glossary import TermTranslation
from pipeline.process.models import (
    FILLER,
    MatchStage,
    NamePolicyRow,
    NameSource,
    Provenance,
    SummaryKind,
    UnitKind,
)
from pipeline.process.node import ProcessNode
from pipeline.process.ports import (
    AnimeTitles,
    CharacterName,
    MetaCorrection,
    RosterEntry,
    RosterResult,
)

from tests.support.builders import config_snapshot, make_spec
from tests.support.process_builders import (
    FakeEmbeddingClient,
    FakeGlossaryLlm,
    FakeRosterSource,
    FakeSummaryLlm,
    InMemoryProcessRepository,
    make_delta,
    make_derive_fact,
    make_entity,
    roster,
)

# 교정 시각(주입값) — compare-and-clear 판별값이라 테스트는 고정 시각을 쓴다.
T_CORRECT = datetime(2026, 7, 28, 10, 0, tzinfo=UTC)
T_LATER = datetime(2026, 7, 28, 12, 0, tzinfo=UTC)


def _cfg(**kw) -> ProcessConfig:
    base = dict(
        embedding_dimension=8, embedding_char_cap=1000, ko_name_coverage_threshold=0.8,
        person_deterministic_stage_threshold=0.0,
        recap_window_k=2,
        rollup_interval_k=12, sweep_min_episodes=2, sweep_min_frequency=2,
            season_summary_max_sentences=3, season_summary_max_chars=600,
            season_summary_retry_k=2,
            topic_collision_threshold=0.7,
            cast_match_ratio_min=0.5,
    )
    base.update(kw)
    return ProcessConfig(**base)


def _ctx(sink: CollectingAlertSink):
    spec = make_spec(anime_id=42)
    observer = RunObserver.for_job(spec.job_id, sink)
    return NodeContext(job=spec, config=config_snapshot(), observer=observer), spec


def _repo() -> InMemoryProcessRepository:
    repo = InMemoryProcessRepository()
    # 로스터 진입점은 수집된 작품 타이틀에서 유도한다 — 운영자 등록 문자열이 아니다.
    repo.titles[42] = AnimeTitles(title_ko="진격의 거인", title_ko_provenance="collected")
    repo.entities[42] = [make_entity("a:eren", "Eren", reveal_episode=1)]
    repo.deltas[42] = [
        make_delta("d1", block="episode-summary", text="Eren trains.", n=1, entity_ids=("a:eren",)),
        make_delta("d2", block="episode-summary", text="Eren fights.", n=2, entity_ids=("a:eren",)),
    ]
    repo.facts[42] = []
    return repo


def _node(repo, *, embed_fail=frozenset(), glossary_llm=None, summary_llm=None, cfg=None) -> ProcessNode:
    return ProcessNode(
        repository=repo,
        embedding_client=FakeEmbeddingClient(fail_texts=embed_fail),
        glossary_llm=glossary_llm or FakeGlossaryLlm(),
        summary_llm=summary_llm or FakeSummaryLlm(),
        roster_source=FakeRosterSource(rosters={42: roster(RosterEntry(display_ko="에렌"))}),
        relevance=SharedRelevance(),
        process_config=cfg or _cfg(),
    )


def _run_all(node: ProcessNode, ctx, spec) -> None:
    for unit in node.plan(spec, ctx.config):
        node.run(unit, ctx)


def test_node_plans_substage_units_with_meta_first_in_order() -> None:
    node = _node(_repo())
    units = node.plan(make_spec(anime_id=42), config_snapshot())
    kinds = [u.coords["kind"] for u in units]
    assert kinds == [
        UnitKind.META.value,  # 교정 소화·재유도가 로스터 소비 서브스테이지에 선행
        UnitKind.ROSTER_RESOLUTION.value,  # 유도 기록 = 전용 단위(기록 자체가 완결도 축)
        UnitKind.GLOSSARY.value,
        UnitKind.NAME_POLICY.value,
        UnitKind.SUMMARY.value,
        UnitKind.EMBED.value,
    ]


def test_node_full_run_writes_all_owned_outputs() -> None:
    repo = _repo()
    node = _node(repo)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    # 대상 = delta 2(d1·d2) + compacted memory recap 1(window 1-2) = 3(두 종).
    assert repo.embedding_chunk_count(42) == 3
    assert len(repo.glossary_entries(42)) == 1  # Eren → 에렌
    assert repo.glossary_entries(42)[0].display_ko == "에렌"
    # 로스터 KO(에렌)는 레지스트리 엔티티(Eren)에 대응 → 두 행이 **같은 노출 회차**를 쥔다
    # (중복 sentinel 없음 — 로스터 유래 행이 공개된 이름을 다시 가리지 않는다).
    rows = {r.name_key: r for r in repo.name_policy_rows(42)}
    assert set(rows) == {"a:eren", "에렌"}
    assert {r.reveal_start for r in rows.values()} == {1}
    assert any(s.kind is SummaryKind.SEASON for s in repo.reading_summaries(42))


def test_node_policy_links_an_epithet_roster_row_to_its_registry_person_body() -> None:
    """명단 「단두대의 아우라」(병기 없음)는 레지스트리 인물 Aura(7화 공개)의 한국어 표기 「아우라」를
    몸통으로 가져 7화에 공개된다. 몸통이 레지스트리 인물이 아닌 이명(「옥좌의 바자르트」)은 전 회차 가림
    그대로다."""
    repo = InMemoryProcessRepository()
    repo.titles[42] = AnimeTitles(title_ko="장송의 프리렌", title_ko_provenance="collected")
    repo.entities[42] = [make_entity("a:aura", "Aura", reveal_episode=7)]
    repo.deltas[42] = [
        make_delta("d1", block="episode-summary", text="Aura attacks.", n=7, entity_ids=("a:aura",))
    ]
    repo.facts[42] = []
    node = ProcessNode(
        repository=repo,
        embedding_client=FakeEmbeddingClient(),
        glossary_llm=FakeGlossaryLlm(transliterations={"Aura": "아우라"}),
        summary_llm=FakeSummaryLlm(),
        roster_source=FakeRosterSource(
            rosters={
                42: roster(
                    RosterEntry(display_ko="단두대의 아우라"), RosterEntry(display_ko="옥좌의 바자르트")
                )
            }
        ),
        relevance=SharedRelevance(),
        process_config=_cfg(),
    )
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)

    rows = {r.name_key: r for r in repo.name_policy_rows(42)}
    assert (rows["단두대의 아우라"].reveal_start, rows["단두대의 아우라"].reveal_basis) == (7, "link")
    assert rows["옥좌의 바자르트"].reveal_start is None


def test_node_verdict_isolate_proceed_and_conditions_met_on_happy_path() -> None:
    repo = _repo()
    node = _node(repo)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    verdict = node.verdict(spec)
    assert verdict.character is TerminationCharacter.ISOLATE_PROCEED
    assert verdict.detail["conditions_met"] is True
    assert verdict.isolated_count == 0


def test_node_embed_coverage_gap_isolates_and_alerts() -> None:
    # 통합: 임베딩 결손 → 격리 + 경보(무경고 폴백 0).
    repo = _repo()
    sink = CollectingAlertSink()
    node = _node(repo, embed_fail=frozenset({"Eren fights."}))
    ctx, spec = _ctx(sink)
    _run_all(node, ctx, spec)
    verdict = node.verdict(spec)
    assert verdict.isolated_count >= 1
    assert verdict.detail["embedding_coverage_complete"] is False
    assert any(m.kind is MarkerKind.ISOLATION for m in sink.markers)


def test_node_embed_is_idempotent_on_rerun() -> None:
    repo = _repo()
    node = _node(repo)
    ctx, _spec = _ctx(CollectingAlertSink())
    embed_unit = node._unit(UnitKind.EMBED, 42)
    node.run(embed_unit, ctx)
    before = repo.embedding_chunk_count(42)
    node.run(embed_unit, ctx)  # 재실행 — content-addressed 멱등
    assert repo.embedding_chunk_count(42) == before


def test_node_verdict_flags_low_ko_coverage() -> None:
    # KO 이름 커버리지 < 임계 → 종료 조건 미충족(음차 미확보 인물).
    repo = _repo()
    repo.entities[42] = [make_entity("a:mystery", "Zzq", reveal_episode=1)]
    repo.deltas[42] = [make_delta("d1", block="episode-summary", text="Zzq appears.", n=1)]
    glossary_llm = FakeGlossaryLlm(judgments={"Zzq": None}, transliterations={"Zzq": None})
    node = _node(repo, glossary_llm=glossary_llm, cfg=_cfg(ko_name_coverage_threshold=0.9))
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    verdict = node.verdict(spec)
    assert verdict.detail["ko_name_coverage"] == 0.0
    assert verdict.detail["conditions_met"] is False


def test_node_produces_non_person_glossary_entries() -> None:
    # 작업3 배선: 비인물 레지스트리 키가 glossary_entry(is_person=False)로 산출된다.
    from pipeline.process.glossary import TermTranslation

    repo = _repo()
    repo.entities[42] = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        make_entity("a:domain", "Domain Expansion", is_person=False, reveal_episode=1),
    ]
    glossary_llm = FakeGlossaryLlm(
        term_translations={"Domain Expansion": TermTranslation("영역전개", is_semantic=True)}
    )
    node = _node(repo, glossary_llm=glossary_llm)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    non_person = [e for e in repo.glossary_entries(42) if not e.is_person]
    assert len(non_person) == 1
    assert non_person[0].display_ko == "영역전개"


def test_derived_entry_display_converges_to_the_stored_term_canon() -> None:
    """전투 표기가 저장된 용어 행과 띄어쓰기만 다른 적기로 오면 저장 전에 용어 정본으로 수렴한다."""
    from pipeline.process.glossary import TermTranslation
    from pipeline.process.models import GlossaryEntry, MatchStage, Provenance

    repo = _repo()
    repo.entities[42] = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        make_entity("42:battle:shiganshina", "Battle of Shiganshina", is_person=False, reveal_episode=1),
    ]
    repo.deltas[42] = [
        make_delta("d1", text="Eren fights in the Battle of Shiganshina.", n=1, entity_ids=("a:eren",)),
    ]
    repo.glossary.append(
        GlossaryEntry(
            entity_id="42:term:shiganshinadistrict",
            anime_id=42,
            surface_en="Shiganshina District",
            is_person=False,
            provenance=Provenance.LLM_GENERATED,
            match_stage=MatchStage.SEMANTIC,
            exposure_count=5,
            display_ko="시간시나 구",
        )
    )
    glossary_llm = FakeGlossaryLlm(
        term_translations={"Battle of Shiganshina": TermTranslation("시간시나구 공방전")}
    )
    sink = CollectingAlertSink()
    node = _node(repo, glossary_llm=glossary_llm)
    ctx, spec = _ctx(sink)
    _run_all(node, ctx, spec)
    battle = next(e for e in repo.glossary_entries(42) if e.entity_id == "42:battle:shiganshina")
    assert battle.display_ko == "시간시나 구 공방전"


def test_convergence_canon_prefers_what_will_be_persisted() -> None:
    """수렴 정본 지도 = 잡이 끝났을 때 저장돼 있을 표기. 어드민이 고친 용어(수기)가 이번 LLM 산출을 이기고,
    철회 행의 재산출은 정본이 못 되며, 이번 런이 표기를 비우는 행의 저장분도 정본이 못 된다."""
    from dataclasses import replace as dc_replace

    from pipeline.process.models import GlossaryEntry, MatchStage, Provenance

    def term(eid, surface, display, provenance=Provenance.LLM_GENERATED, withdrawn=False):
        entry = GlossaryEntry(
            entity_id=eid, anime_id=42, surface_en=surface, is_person=False, provenance=provenance,
            match_stage=MatchStage.SEMANTIC, exposure_count=3, display_ko=display,
        )
        if withdrawn:
            from datetime import UTC, datetime

            entry = dc_replace(entry, withdrawn_at=datetime(2026, 9, 1, tzinfo=UTC), withdrawn_by="admin")
        return entry

    stored = [
        term("42:term:district", "Shiganshina District", "시간시나 구", Provenance.MANUAL),
        term("42:term:walls", "Walls of Paradis", "파라디 섬의 방벽", withdrawn=True),
        term("42:term:trost", "Trost District", "트로스트 구"),
    ]
    this_run = [
        term("42:term:district", "Shiganshina District", "시간시나구"),  # 수기 보호 — 안 쓰인다
        term("42:term:walls", "Walls of Paradis", "파라디 섬의 방벽"),  # 철회 — 안 쓰인다
        term("42:term:trost", "Trost District", None),  # 이번 런이 비운다
        term("42:battle:a", "Battle of Shiganshina District", "시간시나구 전투"),
        term("42:battle:b", "Fall of the Walls", "파라디섬의 방벽 붕괴"),
        term("42:battle:c", "Trost District Defense", "트로스트 구 방어전"),
    ]
    node = _node(_repo())
    ctx, _spec = _ctx(CollectingAlertSink())
    (converged,) = node._converge_term_canon((this_run,), {}, stored, ctx)
    got = {e.entity_id: e.display_ko for e in converged}
    assert got["42:battle:a"] == "시간시나 구 전투"
    assert got["42:battle:b"] == "파라디섬의 방벽 붕괴"
    assert got["42:battle:c"] == "트로스트 구 방어전"


def _canon_term(eid, surface, display, provenance=None, stage=None):
    from pipeline.process.models import GlossaryEntry, MatchStage, Provenance

    return GlossaryEntry(
        entity_id=eid, anime_id=42, surface_en=surface, is_person=False,
        provenance=provenance or Provenance.LLM_GENERATED, match_stage=stage or MatchStage.SEMANTIC,
        exposure_count=3, display_ko=display,
    )


def _converge_battle(stored, district, *, promoted=(), revoked=frozenset()):
    """구 행(이번 산출 `district`, 없으면 None)과 LLM 전투 행 「시간시나구 전투」를 수렴한 전투 표기."""
    battle = _canon_term("42:battle:a", "Battle of Shiganshina District", "시간시나구 전투")
    node = _node(_repo())
    ctx, _spec = _ctx(CollectingAlertSink())
    (converged,) = node._converge_term_canon(
        ((*([district] if district else []), battle),), {}, stored, ctx,
        promoted=promoted, revoked=revoked,
    )
    return next(e.display_ko for e in converged if e.entity_id == "42:battle:a")


def test_convergence_canon_follows_the_human_value_stored_after_the_job() -> None:
    """사람 권위 값이 바뀌거나 물린 잡에서는 **덮이기 직전의** 사람 값이 아니라 잡 끝에 저장될 값이 정본이다.

    사전 값 변경(「시간시나구」→「시간시나 구」)·수기 교정 행을 넘어서는 사전 등재·사전 철회(기계 산출로
    돌아감) 모두, 옛 사람 값으로 파생 행을 끌고 가면 곧바로 폐용 표기가 된 철자가 전투 표기에 박힌다."""
    from pipeline.process.models import MatchStage, Provenance

    surface, eid = "Shiganshina District", "42:term:district"
    old_dict = _canon_term(eid, surface, "시간시나구", Provenance.EXACT_MATCH, MatchStage.MANUAL_DICT)
    new_dict = _canon_term(eid, surface, "시간시나 구", Provenance.EXACT_MATCH, MatchStage.MANUAL_DICT)
    # 사전 값 변경
    assert _converge_battle([old_dict], new_dict) == "시간시나 구 전투"
    # 수기 교정 행을 넘어서는 사전 등재
    manual = _canon_term(eid, surface, "시간시나구", Provenance.MANUAL)
    assert _converge_battle([manual], new_dict) == "시간시나 구 전투"
    # 사전 철회 — 이번 산출(기계)이 저장되므로 그 값이 정본이다
    llm = _canon_term(eid, surface, "시간시나 구")
    assert _converge_battle([old_dict], llm) == "시간시나 구 전투"


def test_a_dict_promotion_is_canon_in_the_run_that_writes_it() -> None:
    """빌더가 안 다루는 표면을 사전에 등재한 잡에서 그 표기가 곧바로 정본이다 — 사전 변경이 글로서리를
    다시 돌리는 건 그 한 번뿐이라, 그때 놓치면 파생 행의 어긋남이 굳는다."""
    from pipeline.process.models import MatchStage, Provenance

    promoted = _canon_term(
        "42:term:shiganshinadistrict", "Shiganshina District", "시간시나 구",
        Provenance.EXACT_MATCH, MatchStage.MANUAL_DICT,
    )
    assert _converge_battle([], None, promoted=(promoted,)) == "시간시나 구 전투"


def test_a_term_row_revoked_this_run_is_not_canon() -> None:
    """이번 잡이 회수할 용어 행(뒤늦게 민팅된 엔티티와 겹침)은 잡 끝에 표기가 없다 — 정본이 되면 다음 잡
    에서 파생 행이 한 번 더 뒤집힌다."""
    stored = [_canon_term("42:term:shiganshinadistrict", "Shiganshina District", "시간시나 구")]
    revoked = frozenset({"42:term:shiganshinadistrict"})
    assert _converge_battle(stored, None, revoked=revoked) == "시간시나구 전투"
    assert _converge_battle(stored, None) == "시간시나 구 전투"


def test_sweep_rows_pass_the_person_canon_guard_and_violations_are_dropped() -> None:
    """스윕 행도 인물 정본 강제를 지난다 — 위반 행은 비우는 대신 버린다(스윕 불변식: 표기 없는 행
    금지)와 관측 마커. 종전에는 스윕 행이 가드를 아예 안 지나 오표기가 정본석에 앉을 수 있었다."""
    from pipeline.process.models import GlossaryEntry, MatchStage, Provenance

    def swept_row(surface, display):
        return GlossaryEntry(
            entity_id=f"42:term:{surface}", anime_id=42, surface_en=surface, is_person=False,
            provenance=Provenance.LLM_GENERATED, match_stage=MatchStage.SEMANTIC,
            exposure_count=2, display_ko=display,
        )

    sink = CollectingAlertSink()
    node = _node(_repo())
    ctx, _spec = _ctx(sink)
    rows = [swept_row("Eren Strike", "이렌 일격"), swept_row("Domain Gate", "영역 관문")]

    manual_row = swept_row("Eren Slash", "이렌 참격")
    manual_row = __import__("dataclasses").replace(manual_row, provenance=Provenance.EXACT_MATCH)
    kept = node._swept_with_person_canon([*rows, manual_row], {"Eren": "에렌"}, ctx)

    # 위반 LLM 행은 행 자체가 안 남고, 수기·정본 권위 행은 면제로 살아남는다.
    assert [e.surface_en for e in kept] == ["Domain Gate", "Eren Slash"]
    assert any("term-person-canon:Eren Strike" in m.subject for m in sink.markers)


def test_node_alerts_on_low_ko_coverage() -> None:
    # 종료 조건 — KO 커버리지 미달 시 집계 경보(무경고 폴백 0).
    repo = _repo()
    repo.entities[42] = [make_entity("a:mystery", "Zzq", reveal_episode=1)]
    repo.deltas[42] = [make_delta("d1", block="episode-summary", text="Zzq appears.", n=1)]
    glossary_llm = FakeGlossaryLlm(judgments={"Zzq": None}, transliterations={"Zzq": None})
    sink = CollectingAlertSink()
    node = _node(repo, glossary_llm=glossary_llm, cfg=_cfg(ko_name_coverage_threshold=0.9))
    ctx, spec = _ctx(sink)
    _run_all(node, ctx, spec)
    assert any("ko-coverage" in m.subject for m in sink.markers)


def test_node_exists_false_when_new_deltas_pending() -> None:
    # 증분 잡 재진입: 신규 회차 delta가 미반영이면 exists=False → run 재진입(누락 방지).
    repo = _repo()
    node = _node(repo)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    embed_unit = node._unit(UnitKind.EMBED, 42)
    assert node.exists(embed_unit) is True  # 온보딩 완결
    # 증분 — 신규 회차 delta 도착.
    repo.deltas[42].append(
        make_delta("d3", block="episode-summary", text="Eren evolves.", n=3, entity_ids=("a:eren",))
    )
    assert node.exists(embed_unit) is False  # 미반영 → 재진입
    node.run(embed_unit, ctx)
    assert node.exists(embed_unit) is True  # 재실행이 신규분 처리


def test_node_rolls_season_summary_per_season() -> None:
    # season-summary 유닛 = 위키 방영 시즌 — 시즌 경계에서 체인 분리.
    repo = _repo()
    repo.deltas[42] = [
        make_delta("s1e1", block="episode-summary", text="S1E1.", n=1, season=1),
        make_delta("s1e2", block="episode-summary", text="S1E2.", n=2, season=1),
        make_delta("s2e1", block="episode-summary", text="S2E1.", n=3, season=2),
    ]
    node = _node(repo)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    season_units = {
        s.unit_id for s in repo.reading_summaries(42) if s.kind is SummaryKind.SEASON
    }
    assert season_units == {"season:42:1", "season:42:2"}  # 시즌별 분리 체인


def test_node_recap_only_for_complete_windows() -> None:
    # recap은 유닛(창)을 다 본 시점에만 — 미완결 프런티어 창은 recap 없음(off-by-one 방지).
    repo = _repo()
    repo.deltas[42] = [
        make_delta("d1", block="episode-summary", text="E1.", n=1),
        make_delta("d2", block="episode-summary", text="E2.", n=2),
    ]
    node = _node(repo, cfg=_cfg(recap_window_k=3))  # 창 [1,3] — 아직 미완결(max_n=2)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    assert not [s for s in repo.reading_summaries(42) if s.kind is SummaryKind.RECAP]
    # 3화 도착 → 창 [1,3] 완결 → recap 산출.
    repo.deltas[42].append(make_delta("d3", block="episode-summary", text="E3.", n=3))
    _run_all(node, ctx, spec)
    recaps = [s for s in repo.reading_summaries(42) if s.kind is SummaryKind.RECAP]
    assert [s.unit_id for s in recaps] == ["window:1-3"]
    assert recaps[0].boundary_n == 3  # 창 끝 = 다 본 시점


def test_node_exists_name_policy_false_on_new_off_registry_subtitle_name() -> None:
    # #5(게이팅 회귀 금지): 신규 표면 밖 subtitle 이름은 엔티티 커버리지엔 안 잡히지만 정책 재진입해야 함
    # (미등재 이름은 gate①·누출검사가 마스킹 못 함).
    repo = _repo()
    node = _node(repo)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    np_unit = node._unit(UnitKind.NAME_POLICY, 42)
    assert node.exists(np_unit) is True
    repo.facts[42].append(make_derive_fact("Ymir", 40))  # 표면 밖 신규 이름(엔티티 아님)
    assert node.exists(np_unit) is False  # 재진입 → run이 Ymir sentinel 등재
    node.run(np_unit, ctx)
    assert any(r.name_key == "Ymir" for r in repo.name_policy_rows(42))
    assert node.exists(np_unit) is True


def test_node_exists_summary_false_on_new_recap_affecting_delta() -> None:
    # #3: recap은 전 블록 캐논 요약 — 신규 비-episode-summary 캐논 delta도 요약 재진입 유발.
    repo = _repo()
    node = _node(repo, cfg=_cfg(recap_window_k=2))
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    summary_unit = node._unit(UnitKind.SUMMARY, 42)
    assert node.exists(summary_unit) is True
    # 완결 창 [1,2]에 신규 캐논 ability delta append → recap 재생성 필요.
    repo.deltas[42].append(make_delta("a1", block="ability-table", text="New ability.", n=2))
    assert node.exists(summary_unit) is False


def test_node_exists_summary_not_stuck_when_latest_episode_is_filler() -> None:
    # #4: 전역 최신이 필러(선행 캐논 없는 시즌)여도 exists=False 영구고착·무한 재실행 없음.
    repo = _repo()
    repo.deltas[42] = [
        make_delta("s1e1", block="episode-summary", text="S1E1.", n=1, season=1),
        make_delta("s1e2", block="episode-summary", text="S1E2.", n=2, season=1),
        make_delta("s2e3", block="episode-summary", text="S2 filler.", n=3, season=2, lane=FILLER),
    ]
    node = _node(repo, cfg=_cfg(recap_window_k=2))
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    assert node.exists(node._unit(UnitKind.SUMMARY, 42)) is True  # 필러가 완결을 막지 않음


def test_node_sweep_candidate_marker_is_emitted() -> None:
    # #2: 스윕 후보는 유일한 검수 큐 신호 — alerting으로 실제 발행(조용한 소실 0).
    repo = _repo()
    repo.deltas[42] = [
        make_delta("d1", block="episode-summary", text="They reached Shibuya.", n=1),
        make_delta("d2", block="episode-summary", text="Back in Shibuya again.", n=2),
    ]
    sink = CollectingAlertSink()
    node = _node(repo)
    ctx, spec = _ctx(sink)
    _run_all(node, ctx, spec)
    assert any("term-candidate:Shibuya" in m.subject for m in sink.markers)


def test_node_recap_masks_romaji_of_ko_roster_name_end_to_end() -> None:
    # 게이팅 회귀(#1) 프로덕션 동형: KO display + 로마자 병기 로스터 이름(sentinel)이 EN-base recap 프로즈에서
    # 마스킹돼 폐기·격리된다(영어 표면 픽스처로 우회하지 않음).
    repo = _repo()
    repo.deltas[42] = [
        make_delta("d1", block="episode-summary", text="Eren trains.", n=1, entity_ids=("a:eren",)),
        make_delta("d2", block="episode-summary", text="Eren fights.", n=2, entity_ids=("a:eren",)),
    ]
    roster_src = FakeRosterSource(
        rosters={42: roster(
            RosterEntry(display_ko="에렌", original_readings=("Eren",)),
            RosterEntry(display_ko="히스토리아", original_readings=("Historia",)),  # 표면 밖·sentinel
        )}
    )
    # EN recap 프로즈에 미래 본명 로마자(Historia) 출현 → 다표면 정책이 잡아 폐기.
    summary_llm = FakeSummaryLlm(compact_fn=lambda texts: "Later, Historia claims the throne.")
    node = ProcessNode(
        repository=repo, embedding_client=FakeEmbeddingClient(), glossary_llm=FakeGlossaryLlm(),
        summary_llm=summary_llm, roster_source=roster_src, relevance=SharedRelevance(),
        process_config=_cfg(recap_window_k=2),
    )
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    recaps = [s for s in repo.reading_summaries(42) if s.kind is SummaryKind.RECAP]
    assert recaps == []  # 로마자 누출 → recap 폐기(원문 폴백)
    assert any(iso.kind is SummaryKind.RECAP for iso in repo.summary_isolations(42))


def _roster_node(repo, roster_result, **kw):
    return ProcessNode(
        repository=repo, embedding_client=FakeEmbeddingClient(),
        glossary_llm=kw.get("glossary_llm", FakeGlossaryLlm()),
        summary_llm=kw.get("summary_llm", FakeSummaryLlm()),
        roster_source=FakeRosterSource(rosters={42: roster_result}),
        relevance=SharedRelevance(), process_config=kw.get("cfg", _cfg()),
    )


def test_node_summary_gate_preserves_masking_on_transient_roster_failure() -> None:
    # 게이팅 회귀(critical): 로스터 일시 실패로 fresh 정책에서 이름이 사라져도, 요약 게이트가 stored(upsert
    # 보존분)에만 있는 행을 그대로 실어 마스킹이 축소되지 않는다 — 재생성 요약이 미래 이름을 언마스킹하지
    # 않음.
    repo = _repo()
    repo.deltas[42] = [
        make_delta("d1", block="episode-summary", text="A.", n=1, entity_ids=("a:eren",)),
        make_delta("d2", block="episode-summary", text="B.", n=2, entity_ids=("a:eren",)),
    ]
    compact = lambda texts: "Historia appears here."  # noqa: E731
    eren = RosterEntry(display_ko="에렌", original_readings=("Eren",))
    historia = RosterEntry(display_ko="히스토리아", original_readings=("Historia",))
    node1 = _roster_node(
        repo, roster(eren, historia), summary_llm=FakeSummaryLlm(compact_fn=compact),
        cfg=_cfg(recap_window_k=2),
    )
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node1, ctx, spec)
    # Historia 마스킹 → recap 폐기.
    assert [s for s in repo.reading_summaries(42) if s.kind is SummaryKind.RECAP] == []
    assert any(r.name_key == "히스토리아" for r in repo.name_policy_rows(42))  # stored 보존

    # 로스터 일시 실패(resolved=False) — fresh 정책에 Historia 없음.
    node2 = _roster_node(
        repo, RosterResult(entries=(), resolved=False), summary_llm=FakeSummaryLlm(compact_fn=compact),
        cfg=_cfg(recap_window_k=2),
    )
    _run_all(node2, ctx, spec)
    # 저장분에만 있는 행을 싣는 게이트로 Historia 여전히 마스킹 → recap 폐기 유지(언마스킹 누출 없음).
    assert [s for s in repo.reading_summaries(42) if s.kind is SummaryKind.RECAP] == []


def test_node_verdict_excludes_block_summary_staleness() -> None:
    # #3/#6: materialize 소유 block-summary의 스테일은 process 격리율/최신성 판정을 오염시키지 않는다.
    from pipeline.process.models import ReadingSummary

    repo = _repo()
    node = _node(repo)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    # materialize가 쓴 스테일 block-summary 주입(원본 delta 비활성).
    repo.summaries["block:42:v"] = ReadingSummary(
        summary_key="block:42:v", anime_id=42, kind=SummaryKind.BLOCK, unit_id="v",
        boundary_n=1, text="x", source_delta_ids=("gone",),
    )
    verdict = node.verdict(spec)
    assert verdict.detail["summaries_fresh"] is True  # block 스테일 무시(materialize 소관)


def test_node_summary_input_hash_includes_recap_config() -> None:
    # #2/#7: 요약 산출을 바꾸는 config(recap_window_k) 재튜닝 시 입력 해시가 달라진다.
    repo = _repo()
    node12 = _node(repo, cfg=_cfg(recap_window_k=12))
    node6 = _node(repo, cfg=_cfg(recap_window_k=6))
    assert node12._summary_input_hash(42) != node6._summary_input_hash(42)


def test_summary_input_hash_moves_on_filler_or_season_reclassification() -> None:
    # 필러 재분류·시즌 재매핑은 **같은 delta_id 위에서** lane/arc/season만
    # 바뀐다 — id만 해시에 담으면 재분류 후에도 exists가 참이라 낡은 요약이 뷰에 잔존한다.
    repo = _repo()
    node = _node(repo)
    repo.deltas[42] = [make_delta("d1", text="A.", n=1)]
    canon = node._summary_input_hash(42)
    repo.deltas[42] = [make_delta("d1", text="A.", n=1, lane=FILLER, filler_arc_id="arc:1")]
    refilled = node._summary_input_hash(42)
    assert refilled != canon
    repo.deltas[42] = [make_delta("d1", text="A.", n=1, season=2)]
    assert node._summary_input_hash(42) not in (canon, refilled)


def test_node_discarded_recap_removes_stale_row_and_embedding() -> None:
    # 게이팅 회귀(#2/#4, critical): 이전 clean recap이 정책 변경 후 재-gen에서 폐기되면 stale reading_summary
    # 행·임베딩이 제거된다(recap→챗 stale 누출 차단 — upsert만으로는 구 행이 영생).
    repo = _repo()
    repo.deltas[42] = [
        make_delta("d1", block="episode-summary", text="A.", n=1, entity_ids=("a:eren",)),
        make_delta("d2", block="episode-summary", text="B.", n=2, entity_ids=("a:eren",)),
    ]
    compact = lambda texts: "Recap mentions Charlie here."  # noqa: E731
    eren = RosterEntry(display_ko="에렌", original_readings=("Eren",))
    node1 = _roster_node(
        repo, roster(eren), summary_llm=FakeSummaryLlm(compact_fn=compact), cfg=_cfg(recap_window_k=2)
    )
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node1, ctx, spec)
    recap_rows = [s for s in repo.reading_summaries(42) if s.kind is SummaryKind.RECAP]
    assert recap_rows  # Charlie 미등재 → recap clean 게시
    assert any("window" in c.source_id for c in repo.embeddings.values())  # 임베딩됨

    # 로스터 복구 — Charlie가 sentinel로 등재(정책 변경, delta 불변).
    charlie = RosterEntry(display_ko="찰리", original_readings=("Charlie",))
    node2 = _roster_node(
        repo, roster(eren, charlie), summary_llm=FakeSummaryLlm(compact_fn=compact),
        cfg=_cfg(recap_window_k=2),
    )
    assert node2.exists(node2._unit(UnitKind.SUMMARY, 42)) is False  # 정책 표면 확장 감지
    _run_all(node2, ctx, spec)
    # Charlie 마스킹 → recap 폐기 → stale 행·임베딩 제거(권위적 정리).
    assert [s for s in repo.reading_summaries(42) if s.kind is SummaryKind.RECAP] == []
    assert not any("window" in c.source_id for c in repo.embeddings.values())
    assert any(iso.kind is SummaryKind.RECAP for iso in repo.summary_isolations(42))


def test_node_summary_regates_on_roster_surface_expansion() -> None:
    # #1: 같은 name_key에 로마자 표면이 추가돼도(로스터 재fetch) 요약이 재-게이트된다(surfaces 해시 포함).
    repo = _repo()
    ko_only = RosterEntry(display_ko="히스토리아")  # 병기 없음 → 표면 KO뿐
    node1 = _roster_node(repo, roster(ko_only))
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node1, ctx, spec)
    summary_unit = node1._unit(UnitKind.SUMMARY, 42)
    # 로스터 재fetch — 같은 이름에 로마자 병기 추가(name_key 불변, surfaces 확장).
    with_romaji = RosterEntry(display_ko="히스토리아", original_readings=("Historia",))
    node2 = _roster_node(repo, roster(with_romaji))
    assert node2.exists(summary_unit) is False  # 표면 확장 → 재-게이트 필요(게이팅 회귀 금지)


def test_summary_input_hash_includes_prompt_version(monkeypatch) -> None:
    # #3(프롬프트는 중앙 버전드 자산): 요약 프롬프트 편집 시 입력 해시가 바뀌어 재생성된다(침묵 스테일 차단).
    from dataclasses import replace as dc_replace

    from llm import prompts_process

    repo = _repo()
    node = _node(repo)
    before = node._summary_input_hash(42)
    edited = dc_replace(prompts_process.SUMMARY_ROLLING, system="EDITED PROMPT")
    monkeypatch.setitem(prompts_process.SUMMARY_PROMPTS, "summary_rolling", edited)
    assert node._summary_input_hash(42) != before


def test_summary_input_hash_ignores_prompts_that_cannot_change_a_summary(monkeypatch) -> None:
    """글로서리 프롬프트는 요약 본문을 바꿀 경로가 없다 — 요약은 원어로 생성되고 표기 치환은 물질화
    localize·gate② 소관이다. 종전에는 레지스트리 전량을 담아서 용어 번역 프롬프트 한 줄 편집이
    전 작품 요약 재실행을 불렀다."""
    from dataclasses import replace as dc_replace

    from llm import prompts_process

    node = _node(_repo())
    before = node._summary_input_hash(42)
    edited = dc_replace(prompts_process.GLOSSARY_TRANSLATE_TERM, system="EDITED PROMPT")
    monkeypatch.setitem(prompts_process.GLOSSARY_PROMPTS, "glossary_translate_term", edited)

    assert node._summary_input_hash(42) == before


def test_node_verdict_aggregates_persisted_summary_discards() -> None:
    # 조용한 성공 금지(#2): 폐기 요약/recap은 write 자체가 없으므로 영속 격리 기록을 verdict가 집계해야
    # 실행부와 일치
    # (격리율 전환 임계가 요약 폐기 폭주를 잡음).
    repo = _repo()
    repo.entities[42] = [make_entity("a:historia", "Historia", reveal_episode=52)]
    repo.deltas[42] = [
        make_delta("d1", block="episode-summary", text="E1.", n=1),
        make_delta("d2", block="episode-summary", text="E2.", n=2),
    ]
    # 매 롤링 버전이 미래 본명 누출 → 전부 폐기.
    summary_llm = FakeSummaryLlm(roll_fn=lambda p, d: "Historia is the queen.")
    node = _node(repo, summary_llm=summary_llm, cfg=_cfg(recap_window_k=2))
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    isolations = repo.summary_isolations(42)
    assert isolations  # 폐기가 영속됨
    verdict = node.verdict(spec)
    assert verdict.isolated_count >= len(isolations)  # 판정부가 집계
    assert verdict.isolation_ratio > 0  # 격리율 전환 판정 가능


def test_node_name_policy_transient_roster_failure_does_not_unmask() -> None:
    # 게이팅 회귀(#4): 로스터 일시 실패(resolved=False) 시 기존 sentinel 행을 삭제하지 않는다 —
    # upsert(삭제 없음)라 마스킹 유지(실패 방향 = 과차단, 절대 누출 금지). 권위적 교체는 여기서
    # sentinel을 지워 미래 본명 로마자를 언마스킹하는 게이팅 회귀 누출이라 채택 안 함.
    repo = _repo()
    roster_ok = FakeRosterSource(
        rosters={42: roster(RosterEntry(display_ko="히스토리아", original_readings=("Historia",)))}
    )
    node_ok = ProcessNode(
        repository=repo, embedding_client=FakeEmbeddingClient(), glossary_llm=FakeGlossaryLlm(),
        summary_llm=FakeSummaryLlm(), roster_source=roster_ok, relevance=SharedRelevance(),
        process_config=_cfg(),
    )
    ctx, _spec = _ctx(CollectingAlertSink())
    node_ok.run(node_ok._unit(UnitKind.GLOSSARY, 42), ctx)
    node_ok.run(node_ok._unit(UnitKind.NAME_POLICY, 42), ctx)
    assert any(r.name_key == "히스토리아" for r in repo.name_policy_rows(42))  # sentinel 등재

    # 로스터 일시 실패(42 미등록 → resolved=False) — 새 노드(캐시 없음), 같은 repo.
    node_fail = ProcessNode(
        repository=repo, embedding_client=FakeEmbeddingClient(), glossary_llm=FakeGlossaryLlm(),
        summary_llm=FakeSummaryLlm(), roster_source=FakeRosterSource(rosters={}),
        relevance=SharedRelevance(), process_config=_cfg(),
    )
    node_fail.run(node_fail._unit(UnitKind.NAME_POLICY, 42), ctx)
    # sentinel 보존(upsert 삭제 없음) → 마스킹 유지.
    assert any(r.name_key == "히스토리아" for r in repo.name_policy_rows(42))
    policy = NameExposurePolicyTable.from_rows(repo.name_policy_rows(42))
    assert policy.prose_leaks("Later Historia claims the throne.", 42, boundary_n=5) == ["Historia"]


def test_node_retires_a_registry_policy_row_whose_entity_lost_its_name() -> None:
    """이름 행이 사라진 레지스트리 키(옛 파괴형 병합의 잔재)는 지운다 — 남으면 사라진 엔티티의 옛 회차로
    같은 이름을 계속 가린다(대상 엔티티 쪽에서는 이미 공개된 이름이 [???]). 로스터 행은 남는다."""
    repo = _repo()
    repo.entities[42] = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        make_entity("a:mikasa", "Mikasa", reveal_episode=1),
    ]
    node = _node(repo)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    repo.entities[42] = [make_entity("a:eren", "Eren", reveal_episode=1)]  # Mikasa 제거
    np_unit = node._unit(UnitKind.NAME_POLICY, 42)

    assert node.exists(np_unit) is False  # 은퇴 행이 남아 있다 — 지우는 재진입이 필요하다.
    node.run(np_unit, ctx)

    assert node.exists(np_unit) is True
    # 로스터 KO(에렌)는 대응 엔티티의 회차를 실은 행으로 함께 남는다.
    assert {r.name_key for r in repo.name_policy_rows(42)} == {"a:eren", "에렌"}


def test_node_refuses_to_retire_registry_rows_when_the_name_read_comes_back_empty() -> None:
    """이름 행 읽기가 비면(부분 실패) 레지스트리 가림 행을 지우지 않는다 — 풀리는 쪽 실패는 누출이다."""
    repo = _repo()
    repo.entities[42] = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        make_entity("a:mikasa", "Mikasa", reveal_episode=3),
    ]
    node = _node(repo)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    repo.entities[42] = []

    node.run(node._unit(UnitKind.NAME_POLICY, 42), ctx)

    assert {"a:eren", "a:mikasa"} <= {r.name_key for r in repo.name_policy_rows(42)}


def test_node_exists_name_policy_false_when_roster_surfaces_expand_under_same_key() -> None:
    """같은 name_key로 **표면만 확장**돼도 미완결이다 — 키 집합만 보면 게이팅 회귀 누출이 영구화된다.

    적대 검토 confirmed: 로스터 재fetch로 로마자 병기가 붙어 `surfaces`가 넓어지면 마스킹 대상이
    늘어난다. exists가 `name_key`만 비교하면 run이 스킵돼 (a) 저장 union이 옛 표면 그대로라
    EN 프로즈의 로마자 형태가 영영 마스킹되지 않고 (b) 재물질화 트리거도 남지 않는다. 형제
    서브스테이지 SUMMARY가 입력 해시로 같은 시나리오를 처리하는 것과 동일한 축이다.
    """
    repo = _repo()
    ctx, _spec = _ctx(CollectingAlertSink())
    thin = FakeRosterSource(rosters={42: roster(RosterEntry(display_ko="히스토리아"))})
    node_thin = ProcessNode(
        repository=repo, embedding_client=FakeEmbeddingClient(), glossary_llm=FakeGlossaryLlm(),
        summary_llm=FakeSummaryLlm(), roster_source=thin, relevance=SharedRelevance(),
        process_config=_cfg(),
    )
    node_thin.run(node_thin._unit(UnitKind.GLOSSARY, 42), ctx)
    node_thin.run(node_thin._unit(UnitKind.NAME_POLICY, 42), ctx)
    stored = next(r for r in repo.name_policy_rows(42) if r.name_key == "히스토리아")
    assert stored.all_surfaces() == ("히스토리아",)

    # 2차 확보 — 같은 이름에 로마자 병기가 붙는다(name_key 불변, 표면만 확장).
    node_wide = ProcessNode(
        repository=repo, embedding_client=FakeEmbeddingClient(), glossary_llm=FakeGlossaryLlm(),
        summary_llm=FakeSummaryLlm(),
        roster_source=FakeRosterSource(
            rosters={42: roster(RosterEntry(display_ko="히스토리아", original_readings=("Historia",)))}
        ),
        relevance=SharedRelevance(), process_config=_cfg(),
    )
    np_unit = node_wide._unit(UnitKind.NAME_POLICY, 42)
    assert node_wide.exists(np_unit) is False  # 미완결 → 재진입
    node_wide.run(np_unit, ctx)
    policy = NameExposurePolicyTable.from_rows(repo.name_policy_rows(42))
    assert policy.prose_leaks("Later Historia claims the throne.", 42, boundary_n=5) == ["Historia"]


def test_node_summary_exists_stable_after_mid_boundary_leak() -> None:
    # #1·#3: 중간 경계 요약 누출(폐기)이 있어도 입력이 그대로면 exists(SUMMARY)=True — 무한 재실행 없음
    # (입력 해시 판정 — 롤링 체인 내부 폐기와 무관).
    repo = _repo()
    repo.entities[42] = [make_entity("a:historia", "Historia", reveal_episode=52)]
    repo.deltas[42] = [
        make_delta("d1", block="episode-summary", text="E1.", n=1),
        make_delta("d2", block="episode-summary", text="E2.", n=2),
    ]
    # n=1만 누출(중간 경계 폐기), n=2는 정상.
    def _roll(prev: str, delta: str) -> str:
        return "Historia appears." if "E1." in delta else f"{prev} {delta}".strip()

    node = _node(repo, summary_llm=FakeSummaryLlm(roll_fn=_roll), cfg=_cfg(recap_window_k=99))
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    summary_unit = node._unit(UnitKind.SUMMARY, 42)
    assert node.exists(summary_unit) is True  # 폐기 있어도 입력 불변 → 완결(재실행 없음)
    assert node.exists(summary_unit) is True  # 2회 확인 — 결정적 안정


def test_node_summary_isolation_rows_carry_the_discard_reason() -> None:
    # 길이 위반과 누출은 원인이 다르다(편집 품질 vs 스포일러). 행에 사유가 없으면 검수 화면에서 둘이
    # 같은 모양으로 쌓이고, 누출 이름 목록이 비었다는 사실만으로는 「누출 아님」과 「이름 미확보」를
    # 구분할 수 없다.
    repo = _repo()
    repo.entities[42] = [make_entity("a:historia", "Historia", reveal_episode=52)]
    repo.deltas[42] = [
        make_delta("d1", block="episode-summary", text="E1.", n=1),
        make_delta("d2", block="episode-summary", text="E2.", n=2),
    ]

    def _roll(prev: str, delta: str) -> str:
        # n=1은 누출 폐기, n=2는 상한 초과 폐기(같은 실행에 두 갈래를 함께 낸다).
        return "Historia appears." if "E1." in delta else "One. Two. Three. Four."

    node = _node(
        repo,
        summary_llm=FakeSummaryLlm(roll_fn=_roll),
        cfg=_cfg(recap_window_k=99, season_summary_max_sentences=3, season_summary_retry_k=0),
    )
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    reasons = {iso.boundary_n: iso.reason for iso in repo.summary_isolations(42)}
    assert reasons == {1: "leak", 2: "over-length"}


def test_node_summary_isolations_pruned_on_input_change() -> None:
    # #2: 사라진 경계의 스테일 격리가 재실행 시 권위적 교체로 제거(verdict 격리율 부풀림 방지).
    repo = _repo()
    repo.entities[42] = [make_entity("a:historia", "Historia", reveal_episode=52)]
    repo.deltas[42] = [make_delta("d1", block="episode-summary", text="E1.", n=1)]
    node = _node(
        repo, summary_llm=FakeSummaryLlm(roll_fn=lambda p, d: "Historia here."),
        cfg=_cfg(recap_window_k=99),
    )
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    assert repo.summary_isolations(42)  # n=1 폐기 격리
    # 재추출로 d1 비활성(경계 소멸) → 요약 재실행 → 스테일 격리 제거.
    repo.deltas[42] = [make_delta("d1", block="episode-summary", text="E1 v2.", n=1, active=False)]
    node.run(node._unit(UnitKind.SUMMARY, 42), ctx)
    assert repo.summary_isolations(42) == []  # 권위적 교체로 스테일 격리 제거


def test_node_summary_regates_on_policy_change_without_delta_change() -> None:
    # 게이팅 회귀: delta 불변인데 새 마스킹 이름만 등재(수동/로스터 복구) → 요약 재-게이트(stale 누출 방지).
    repo = _repo()
    node = _node(repo)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    summary_unit = node._unit(UnitKind.SUMMARY, 42)
    assert node.exists(summary_unit) is True
    # 표면 밖 신규 이름 등재(정책 변경, delta 집합 불변).
    repo.facts[42].append(make_derive_fact("Ymir", 1))
    node.run(node._unit(UnitKind.NAME_POLICY, 42), ctx)  # 정책에 Ymir 추가
    assert node.exists(summary_unit) is False  # 정책 해시 변경 → 요약 재실행 필요


# ── 요약 게이트 = 뷰와 같은 실효 정책 행 ──
def _ymir_repo() -> InMemoryProcessRepository:
    """두 회차 요약이 모두 「Ymir」를 쓰는 작품(기본 요약 LLM은 delta 에코)."""
    repo = _repo()
    repo.deltas[42] = [
        make_delta("d1", block="episode-summary", text="Ymir trains.", n=1, entity_ids=("a:eren",)),
        make_delta("d2", block="episode-summary", text="Ymir fights.", n=2, entity_ids=("a:eren",)),
    ]
    return repo


def test_node_rescan_later_subtitle_reveal_does_not_regate_an_existing_summary() -> None:
    # 재처리로 자막 근거가 늦어져도(1화 → 3화) 저장된 이른 회차가 단조 병합으로 남아 뷰는 1화부터 연다.
    # 요약 게이트가 이번 계산 행(3화)까지 따로 보면 1·2화 요약이 다시 만들어져 폐기된다(과차단).
    repo = _ymir_repo()
    repo.facts[42] = [make_derive_fact("Ymir", 1)]
    node1 = _node(repo, cfg=_cfg(recap_window_k=99))
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node1, ctx, spec)
    before = {s.boundary_n: s.text for s in repo.reading_summaries(42) if s.kind is SummaryKind.SEASON}
    assert before == {1: "Ymir trains.", 2: "Ymir trains. Ymir fights."}

    repo.facts[42] = [make_derive_fact("Ymir", 3)]  # 재처리 쓰기 뒤의 사실 — 이번 계산 행은 3화
    llm = FakeSummaryLlm()
    node2 = _node(repo, summary_llm=llm, cfg=_cfg(recap_window_k=99))
    assert node2.exists(node2._unit(UnitKind.NAME_POLICY, 42)) is True  # 저장 행은 1화 그대로
    assert {r.name_key: r.reveal_start for r in repo.name_policy_rows(42)}["Ymir"] == 1
    assert node2.exists(node2._unit(UnitKind.SUMMARY, 42)) is True  # 실효 행이 그대로라 해시도 그대로

    node2.run(node2._unit(UnitKind.SUMMARY, 42), ctx)  # 강제로 돌려도 승계분이 게이트를 통과한다
    assert llm.roll_calls == []
    assert repo.summary_isolations(42) == []
    after = {s.boundary_n: s.text for s in repo.reading_summaries(42) if s.kind is SummaryKind.SEASON}
    assert after == before


def test_node_summary_gate_keeps_masking_a_stored_only_policy_row() -> None:
    # 이번 계산에 없는 저장 행(로스터 일시 실패 등으로 빠진 이름)도 계속 가린다 — 뷰 쪽 upsert 보존과 같은 값.
    repo = _ymir_repo()
    repo.write_name_policy(
        NamePolicyRow(
            anime_id=42, name_key="유미르", surface="유미르", reveal_start=None,
            source=NameSource.ROSTER, auto_activated=True, surfaces=("유미르", "Ymir"),
        )
    )
    node = _node(repo, cfg=_cfg(recap_window_k=99))
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    assert "유미르" not in {r.name_key for r in node._policy_rows(42)}  # 이번 계산에는 없다
    assert [s for s in repo.reading_summaries(42) if s.kind is SummaryKind.SEASON] == []
    assert {iso.boundary_n for iso in repo.summary_isolations(42)} == {1, 2}


def test_node_summary_gate_masks_a_genuinely_new_later_reveal() -> None:
    # 저장 행이 없던 이름이 3화에서 처음 열리면(이번 계산에만 있는 행) 1·2화 요약은 다시 걸려 폐기된다.
    repo = _ymir_repo()
    node = _node(repo, cfg=_cfg(recap_window_k=99))
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    summary_unit = node._unit(UnitKind.SUMMARY, 42)
    assert len([s for s in repo.reading_summaries(42) if s.kind is SummaryKind.SEASON]) == 2

    repo.facts[42] = [make_derive_fact("Ymir", 3)]
    node.run(node._unit(UnitKind.NAME_POLICY, 42), ctx)
    assert node.exists(summary_unit) is False
    node.run(summary_unit, ctx)
    assert [s for s in repo.reading_summaries(42) if s.kind is SummaryKind.SEASON] == []
    assert {iso.boundary_n for iso in repo.summary_isolations(42)} == {1, 2}


def test_node_summary_gate_follows_a_registry_reveal_moved_later() -> None:
    # 레지스트리 행은 단조가 아니다 — 권위 회차가 늦어지면 뷰도 늦게 열고 요약 게이트도 같은 회차로 가린다.
    repo = _ymir_repo()
    repo.entities[42] = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        make_entity("a:ymir", "Ymir", reveal_episode=1),
    ]
    node = _node(repo, cfg=_cfg(recap_window_k=99))
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    assert len([s for s in repo.reading_summaries(42) if s.kind is SummaryKind.SEASON]) == 2

    repo.entities[42][1] = make_entity("a:ymir", "Ymir", reveal_episode=3)
    _run_all(node, ctx, spec)
    assert {r.name_key: r.reveal_start for r in repo.name_policy_rows(42)}["a:ymir"] == 3
    assert [s for s in repo.reading_summaries(42) if s.kind is SummaryKind.SEASON] == []


def test_summary_input_hash_keeps_the_legacy_value_when_fresh_matches_stored() -> None:
    # 이번 계산과 저장분이 같은 작품은 해시식을 바꿔도 마커가 그대로 맞는다(배포 뒤 헛재실행 없음).
    repo = _ymir_repo()
    repo.facts[42] = [make_derive_fact("Ymir", 1)]
    node = _node(repo, cfg=_cfg(recap_window_k=99))
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    legacy = node._summary_hash(42, [*node._policy_rows(42), *repo.name_policy_rows(42)])
    assert node._summary_input_hash(42) == legacy


def test_node_summary_accepts_a_legacy_union_marker_while_the_monotone_hold_differs() -> None:
    # 저장 행이 이번 계산보다 이른 작품(단조 병합이 잡아 둔 행)은 옛 합집합 해시가 새 해시와 다르다. 옛 식으로
    # 적힌 마커는 그대로 받아 배포 직후 요약을 다시 돌지 않는다 — 다른 마커는 받지 않는다.
    repo = _ymir_repo()
    repo.facts[42] = [make_derive_fact("Ymir", 1)]
    node = _node(repo, cfg=_cfg(recap_window_k=99))
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    repo.facts[42] = [make_derive_fact("Ymir", 3)]
    summary_unit = node._unit(UnitKind.SUMMARY, 42)
    legacy = node._summary_hash(42, [*node._policy_rows(42), *repo.name_policy_rows(42)])
    assert legacy != node._summary_input_hash(42)

    repo.set_summary_input_hash(42, legacy)
    assert node.exists(summary_unit) is True
    repo.set_summary_input_hash(42, "stale")
    assert node.exists(summary_unit) is False


def test_node_exists_summary_false_on_non_superseding_past_delta() -> None:
    #(#4): supersession 없는 과거 회차 delta 순증(enriched-manual promote reveal=k<max_n)이
    # 스테일·버전존재 검사를 모두 통과 → content-addressed 집합 검사로 잡는다.
    repo = _repo()
    repo.deltas[42] = [
        make_delta("d1", block="episode-summary", text="E1.", n=1),
        make_delta("d2", block="episode-summary", text="E2.", n=2),
    ]
    node = _node(repo, cfg=_cfg(recap_window_k=99))  # recap 창 미완결 — season만 검증
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    summary_unit = node._unit(UnitKind.SUMMARY, 42)
    assert node.exists(summary_unit) is True
    # 과거 회차 1에 신규 캐논 delta append(supersede 아님 — 별도 id, d1은 여전히 활성).
    repo.deltas[42].append(
        make_delta("d1b", block="episode-summary", text="E1 addendum.", n=1, provenance="enriched-manual")
    )
    assert node.exists(summary_unit) is False  # season 요약 source 집합 불일치 감지


def test_node_summary_leak_isolates() -> None:
    # 통합: 요약 누출 → 격리 마커(원문 폴백).
    repo = _repo()
    repo.entities[42] = [make_entity("a:historia", "Historia", reveal_episode=52)]
    repo.deltas[42] = [make_delta("d1", block="episode-summary", text="Ep1.", n=1)]
    summary_llm = FakeSummaryLlm(roll_fn=lambda p, d: "Historia is the queen.")
    node = _node(repo, summary_llm=summary_llm)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    marks = [m for m in ctx.observer.sink.markers if "summary" in m.subject]
    assert marks  # 누출 폐기 마커


# ── 로스터 진입점 자동 유도 체인 · 메타 교정 소화 ──
def _chain_node(repo, source, **kw) -> ProcessNode:
    return ProcessNode(
        repository=repo,
        embedding_client=FakeEmbeddingClient(),
        glossary_llm=FakeGlossaryLlm(),
        summary_llm=FakeSummaryLlm(),
        roster_source=source,
        relevance=SharedRelevance(),
        process_config=_cfg(),
        meta_correction_sink=kw.get("sink"),
    )


def test_node_derives_roster_entrypoint_from_ko_title_and_records_resolution() -> None:
    """유도 체인 — KO 작품명으로 문서가 해소되면 그 후보를 채택하고 기록을 남긴다.

    운영자 등록 문자열이 아니라 **수집된 작품 타이틀**이 진입점의 원천이다.
    """
    repo = _repo()
    source = FakeRosterSource(by_entrypoint={"진격의 거인": roster(RosterEntry(display_ko="에렌"))})
    node = _chain_node(repo, source)
    ctx, spec = _ctx(CollectingAlertSink())

    _run_all(node, ctx, spec)

    assert source.calls == ["진격의 거인"]  # 첫 후보 해소 → 뒤 후보는 조회하지 않는다
    resolution = repo.resolutions[42]
    assert resolution.resolved is True
    assert resolution.candidate_field == "title_ko"
    assert resolution.entrypoint == "진격의 거인"


def test_node_falls_back_to_romaji_when_ko_title_is_missing() -> None:
    """ — KO 미확보 작품은 romaji 후보로 문서를 해소하고, 유도 기록에 그 후보·문서명을 남긴다."""
    repo = _repo()
    repo.titles[42] = AnimeTitles(title_romaji="Shingeki no Kyojin", title_english="Attack on Titan")
    source = FakeRosterSource(
        by_entrypoint={
            "Shingeki no Kyojin": roster(
                RosterEntry(display_ko="히스토리아", original_readings=("Historia",)),
                source_title="진격의 거인",
            )
        }
    )
    node = _chain_node(repo, source)
    ctx, spec = _ctx(CollectingAlertSink())

    _run_all(node, ctx, spec)

    resolution = repo.resolutions[42]
    assert (resolution.candidate_field, resolution.document_title) == ("title_romaji", "진격의 거인")
    assert resolution.attempted == ("title_romaji",)  # KO 후보 자체가 없어 시도 목록에도 없다
    # 유도된 로스터가 실제로 하류에 닿는다 — 레지스트리 표면 밖 이름이 마스킹 행으로 선다(게이팅 회귀 금지).
    assert any(r.name_key == "히스토리아" for r in repo.name_policy_rows(42))


def test_node_records_failed_resolution_with_attempted_candidates() -> None:
    """전 후보 실패 = 빈 로스터(음차 유지·수기 강등) + **시도 기록**.

    "후보가 없었는지 / 있었는데 문서가 안 나왔는지"가 갈려야 수기 강등 진단이 성립한다.
    """
    repo = _repo()
    repo.titles[42] = AnimeTitles(title_ko="없는 작품", title_english="Nothing")
    source = FakeRosterSource(by_entrypoint={"다른 문서": roster(RosterEntry(display_ko="아무개"))})
    node = _chain_node(repo, source)
    ctx, spec = _ctx(CollectingAlertSink())

    _run_all(node, ctx, spec)

    assert source.calls == ["없는 작품", "Nothing"]  # 실패한 후보는 다음 후보로 넘어간다
    resolution = repo.resolutions[42]
    assert resolution.resolved is False
    assert resolution.attempted == ("title_ko", "title_english")


def test_node_meta_unit_redirects_roster_after_manual_ko_correction() -> None:
    """ — 수기 KO 교정 마커를 감지하면 그 값으로 **재유도**하고 소화 후 마커를 클리어한다."""
    repo = _repo()
    repo.titles[42] = AnimeTitles(title_ko="수기 교정 제목", title_ko_provenance="manual")
    repo.corrections[42] = [MetaCorrection(field="title_ko", corrected_at=T_CORRECT)]
    source = FakeRosterSource(
        by_entrypoint={"수기 교정 제목": roster(RosterEntry(display_ko="에렌"), source_title="교정 문서")}
    )
    node = _chain_node(repo, source)
    ctx, spec = _ctx(CollectingAlertSink())

    _run_all(node, ctx, spec)

    assert source.calls[0] == "수기 교정 제목"  # 수기값이 1순위 후보로 재유도
    assert repo.resolutions[42].document_title == "교정 문서"
    assert repo.pending_meta_corrections(42) == []  # 소화 완료 → 마커 클리어(영구 재감지 방지)


def test_node_meta_unit_signals_rematerialize_for_episode_title_correction() -> None:
    """회차명 교정은 delta 축 없는 렌더 입력 변경 — 트리거 신호만 남기고 마커를 소화한다."""
    repo = _repo()
    repo.corrections[42] = [
        MetaCorrection(field="episode_title_ko", corrected_at=T_CORRECT, episode_ordinal=3)
    ]
    signals: list[MetaCorrection] = []
    node = _chain_node(repo, FakeRosterSource(rosters={42: roster(RosterEntry(display_ko="에렌"))}),
                       sink=signals.append)
    ctx, spec = _ctx(CollectingAlertSink())

    _run_all(node, ctx, spec)

    assert [(s.field, s.episode_ordinal) for s in signals] == [("episode_title_ko", 3)]
    assert repo.pending_meta_corrections(42) == []


def test_node_meta_unit_exists_is_true_without_pending_corrections() -> None:
    """소화할 마커가 없으면 완결 — 매 잡 재진입 없이 스킵된다(불필요 재실행 억제)."""
    repo = _repo()
    node = _chain_node(repo, FakeRosterSource(rosters={42: roster(RosterEntry(display_ko="에렌"))}))
    unit = node.plan(make_spec(anime_id=42), config_snapshot())[0]

    assert unit.coords["kind"] == UnitKind.META.value
    assert node.exists(unit) is True

    repo.corrections[42] = [MetaCorrection(field="title_ko", corrected_at=T_CORRECT)]
    assert node.exists(unit) is False  # 미소화 마커 = 미완결 → 재진입


def test_node_exists_does_not_write_roster_resolution() -> None:
    """완결도 판정(`exists`)은 저장소를 변이하지 않는다 — 기록은 run 경로에서만 flush한다."""
    repo = _repo()
    node = _chain_node(repo, FakeRosterSource(rosters={42: roster(RosterEntry(display_ko="에렌"))}))
    for unit in node.plan(make_spec(anime_id=42), config_snapshot()):
        node.exists(unit)

    assert repo.resolutions == {}


def test_roster_resolution_unit_is_incomplete_until_the_record_matches() -> None:
    """전용 단위의 완결도 축 = **기록 자체**(형제 산출물이 아니다) — 기록 전이면 미완결이다."""
    repo = _repo()
    node = _chain_node(repo, FakeRosterSource(rosters={42: roster(RosterEntry(display_ko="에렌"))}))
    unit = node._unit(UnitKind.ROSTER_RESOLUTION, 42)
    assert node.exists(unit) is False

    ctx, _spec = _ctx(CollectingAlertSink())
    node.run(unit, ctx)
    assert repo.resolutions[42].resolved is True
    assert node.exists(unit) is True  # 기록 == 현재 해소 → 재실행 억제


def test_roster_resolution_unit_reenters_when_the_stored_record_is_stale() -> None:
    """진입점이 새로 해소되면(수기 KO 교정·최초 유도 성공) 기록이 어긋나 재진입한다."""
    repo = _repo()
    repo.titles[42] = AnimeTitles(title_ko="옛 제목", title_ko_provenance="collected")
    source = FakeRosterSource(
        by_entrypoint={"수기 제목": roster(RosterEntry(display_ko="에렌"), source_title="교정 문서")}
    )
    node = _chain_node(repo, source)
    unit = node._unit(UnitKind.ROSTER_RESOLUTION, 42)
    ctx, _spec = _ctx(CollectingAlertSink())
    node.run(unit, ctx)  # 미해소 기록 영속
    assert repo.resolutions[42].resolved is False

    repo.titles[42] = AnimeTitles(title_ko="수기 제목", title_ko_provenance="manual")
    fresh = _chain_node(repo, source)  # 새 잡 = 새 인스턴스(캐시 없음)
    assert fresh.exists(unit) is False
    fresh.run(unit, ctx)
    assert repo.resolutions[42].document_title == "교정 문서"


def test_roster_resolution_failure_is_recorded_and_marked_without_blocking() -> None:
    """유도 실패도 기록·마커로 남는다(수기 강등 진단) — 격리율 축은 아니다(음차 폴백 존재)."""
    repo = _repo()
    repo.titles[42] = AnimeTitles(title_ko="없는 제목", title_ko_provenance="collected")
    node = _chain_node(repo, FakeRosterSource(by_entrypoint={}))
    sink = CollectingAlertSink()
    ctx, _spec = _ctx(sink)
    result = node.run(node._unit(UnitKind.ROSTER_RESOLUTION, 42), ctx)

    assert result.isolated is False
    assert repo.resolutions[42].resolved is False
    assert any("로스터 진입점 유도 실패" in m.detail for m in sink.of_kind(MarkerKind.ISOLATION))


def _run_with_runner_skip(node: ProcessNode, ctx, spec) -> list[str]:
    """러너의 2단 검증 스킵 의미론(`exists`면 run 없이 넘어감)을 그대로 흉내낸다.

    `_run_all`은 exists를 우회해 전 단위를 돌리므로, **증분 잡에서 무엇이 스킵되는가**에 걸린
    성질(완결도 판정)은 이 헬퍼로만 드러난다.
    """
    ran: list[str] = []
    for unit in node.plan(spec, ctx.config):
        if node.exists(unit):
            continue
        node.run(unit, ctx)
        ran.append(unit.coords["kind"])
    return ran


def test_node_glossary_rederives_ko_display_after_manual_title_correction_under_runner_skip() -> None:
    """수기 KO 교정 재유도가 **글로서리 표기까지** 도달한다(수기 교정 전파가 노리는 산출물).

    엔티티 커버리지만 완결도로 보면 옛 음차 엔트리 때문에 GLOSSARY가 영구 스킵돼, 재유도는
    성공했는데 표시명이 음차로 고착된다 — 완결도의 로스터 축이 그 경로를 막는다.
    """
    repo = _repo()
    repo.titles[42] = AnimeTitles(title_ko="잘못된 제목", title_ko_provenance="collected")
    source = FakeRosterSource(
        by_entrypoint={
            "진격의 거인": roster(
                RosterEntry(display_ko="에렌 예거", original_readings=("Eren",)),
                source_title="진격의 거인 (애니메이션)",
            )
        }
    )
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(_chain_node(repo, source), ctx, spec)  # 잡① — 진입점 미해소 → 음차 엔트리
    assert repo.glossary_entries(42)[0].display_ko != "에렌 예거"

    # 어드민 수기 교정(계약 ④) — 값·provenance·마커가 저장된 상태로 다음 증분 잡이 돈다.
    repo.titles[42] = AnimeTitles(title_ko="진격의 거인", title_ko_provenance="manual")
    repo.corrections[42] = [MetaCorrection(field="title_ko", corrected_at=T_CORRECT)]

    ran = _run_with_runner_skip(_chain_node(repo, source), ctx, spec)  # 잡②

    assert UnitKind.GLOSSARY.value in ran  # 로스터가 바뀌었으므로 표기 재산출에 재진입
    # 표면이 이름만 불렀으므로 표기도 이름 토막이다(짧게 부른 이름은 한국어도 짧게).
    assert repo.glossary_entries(42)[0].display_ko == "에렌"
    assert repo.glossary_entries(42)[0].roster_display_ko == "에렌 예거"
    assert repo.pending_meta_corrections(42) == []


def test_node_glossary_is_skipped_when_resolution_is_unchanged() -> None:
    """대조군 — 유도 결과가 그대로면 글로서리는 스킵된다(매 잡 재산출 = LLM 재지출)."""
    repo = _repo()
    source = FakeRosterSource(by_entrypoint={"진격의 거인": roster(RosterEntry(display_ko="에렌"))})
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(_chain_node(repo, source), ctx, spec)

    ran = _run_with_runner_skip(_chain_node(repo, source), ctx, spec)

    assert UnitKind.GLOSSARY.value not in ran


def test_node_glossary_regeneration_preserves_manual_corrected_entries() -> None:
    """수기 표기 교정(provenance=manual)은 재생성이 덮지 않는다.

    로스터 갱신으로 글로서리가 재진입해도 교정 행은 살아남아야 한다 — 보호 재료가 값 비교가
    아니라 provenance 축이라, 나머지 행의 정당한 표기 갱신 경로는 그대로다(교정 유실 회귀 고정).
    """
    from dataclasses import replace as dc_replace

    repo = _repo()
    source = FakeRosterSource(
        by_entrypoint={
            "진격의 거인": roster(RosterEntry(display_ko="에렌 예거", original_readings=("Eren",)))
        }
    )
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(_chain_node(repo, source), ctx, spec)
    assert repo.glossary_entries(42)[0].display_ko == "에렌"

    # 표기 교정 소화의 저장 효과 — display_ko 교체 + provenance=manual 전이.
    repo.glossary[0] = dc_replace(
        repo.glossary[0], display_ko="교정표기", provenance=Provenance.MANUAL
    )
    # 로스터 병기 확장 → 글로서리 입력 해시 변경 → 재진입(보호가 스킵으로 둔갑하면 안 된다).
    source.by_entrypoint["진격의 거인"] = roster(
        RosterEntry(display_ko="에렌 예거", original_readings=("Eren", "Eren Yeager"))
    )

    ran = _run_with_runner_skip(_chain_node(repo, source), ctx, spec)

    assert UnitKind.GLOSSARY.value in ran
    entry = repo.glossary_entries(42)[0]
    assert (entry.display_ko, entry.provenance) == ("교정표기", Provenance.MANUAL)


def test_node_transient_roster_failure_does_not_rerun_glossary_and_downgrade_display() -> None:
    """로스터 일시 실패는 완결도를 깨지 않는다 — 재진입하면 확보된 정확 매칭 표기가 음차로 강등된다."""
    repo = _repo()
    eren = RosterEntry(display_ko="에렌 예거", original_readings=("Eren",))
    resolved = FakeRosterSource(by_entrypoint={"진격의 거인": roster(eren)})
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(_chain_node(repo, resolved), ctx, spec)
    assert repo.glossary_entries(42)[0].display_ko == "에렌"

    down = FakeRosterSource(by_entrypoint={"다른 문서": roster(RosterEntry(display_ko="아무개"))})
    ran = _run_with_runner_skip(_chain_node(repo, down), ctx, spec)

    assert UnitKind.GLOSSARY.value not in ran
    assert repo.glossary_entries(42)[0].display_ko == "에렌"  # 강등 0


def test_node_adopts_the_first_resolvable_candidate_and_stops_querying() -> None:
    """체인 우선순위 — 전 후보가 해소 가능해도 **KO 후보를 채택**하고 나머지는 조회하지 않는다.

    후보를 하나만 둔 배치로는 순서·조기 종료 어느 쪽도 검증되지 않는다(후보가 1개면 어떤 구현이든
    같은 결과다).
    """
    repo = _repo()
    repo.titles[42] = AnimeTitles(
        title_ko="진격의 거인", title_romaji="Shingeki no Kyojin", title_english="Attack on Titan"
    )
    source = FakeRosterSource(
        by_entrypoint={
            "진격의 거인": roster(RosterEntry(display_ko="에렌"), source_title="KO 문서"),
            "Shingeki no Kyojin": roster(RosterEntry(display_ko="로마자"), source_title="romaji 문서"),
            "Attack on Titan": roster(RosterEntry(display_ko="영문"), source_title="english 문서"),
        }
    )
    node = _chain_node(repo, source)
    ctx, spec = _ctx(CollectingAlertSink())

    _run_all(node, ctx, spec)

    assert source.calls == ["진격의 거인"]  # 뒤 후보 조회 0(불필요 외부 호출·429 축)
    assert repo.resolutions[42].candidate_field == "title_ko"
    assert repo.resolutions[42].document_title == "KO 문서"


def test_node_meta_unit_invalidates_a_warm_roster_cache_before_rederiving() -> None:
    """같은 노드 인스턴스가 이미 옛 진입점으로 로스터를 잡아 둔 상태에서도 재유도가 성립한다.

    새 인스턴스로만 검증하면 캐시가 비어 있어 재유도 블록을 지워도 최초 유도가 대신 통과한다.
    """
    repo = _repo()
    repo.titles[42] = AnimeTitles(title_ko="옛 제목", title_ko_provenance="collected")
    source = FakeRosterSource(
        by_entrypoint={"수기 제목": roster(RosterEntry(display_ko="에렌"), source_title="교정 문서")}
    )
    node = _chain_node(repo, source)
    node._roster(42)  # 캐시 예열 — 옛 진입점으로 1회 유도(미해소)
    assert source.calls == ["옛 제목"]

    repo.titles[42] = AnimeTitles(title_ko="수기 제목", title_ko_provenance="manual")
    repo.corrections[42] = [MetaCorrection(field="title_ko", corrected_at=T_CORRECT)]
    ctx, _spec = _ctx(CollectingAlertSink())
    node.run(node._unit(UnitKind.META, 42), ctx)

    assert source.calls == ["옛 제목", "수기 제목"]  # 옛 캐시를 버리고 다시 유도했다
    # 기록은 전용 단위가 쓴다(같은 잡의 다음 단위) — 재유도 결과가 그대로 기록에 실린다.
    node.run(node._unit(UnitKind.ROSTER_RESOLUTION, 42), ctx)
    assert repo.resolutions[42].document_title == "교정 문서"


def test_node_meta_marker_survives_when_rematerialize_signal_fails() -> None:
    """마커 클리어는 **파급 뒤**다 — 트리거 발신이 실패하면 마커가 남아 다음 잡이 재시도한다."""
    repo = _repo()
    repo.corrections[42] = [
        MetaCorrection(field="episode_title_ko", corrected_at=T_CORRECT, episode_ordinal=3)
    ]

    def _boom(_correction):
        raise RuntimeError("장부 적재 실패")

    source = FakeRosterSource(rosters={42: roster(RosterEntry(display_ko="에렌"))})
    node = _chain_node(repo, source, sink=_boom)
    ctx, _spec = _ctx(CollectingAlertSink())

    with pytest.raises(RuntimeError):
        node.run(node._unit(UnitKind.META, 42), ctx)

    assert repo.pending_meta_corrections(42)  # 미소화 잔존(조용한 소실 0)


def test_node_meta_retains_marker_when_a_new_correction_lands_mid_digestion() -> None:
    """ — 소화 중 새 교정이 도착하면 마커가 남아 다음 잡이 재처리한다(조용한 유실 0).

    노드는 소화 시작 시 읽은 시각으로만 클리어를 시도한다 — 파급(sink) 도중 도착한 교정은 시각이
    달라 지워지지 않는다. 무조건 클리어였다면 그 교정이 조용히 사라진다.
    """
    repo = _repo()
    repo.corrections[42] = [
        MetaCorrection(field="episode_title_ko", corrected_at=T_CORRECT, episode_ordinal=3)
    ]

    def _late_arrival(_correction):
        # 파급 수행 중 어드민이 같은 회차를 다시 교정했다(계약 ④는 잡과 무관하게 즉시 쓴다).
        repo.corrections[42] = [
            MetaCorrection(field="episode_title_ko", corrected_at=T_LATER, episode_ordinal=3)
        ]

    source = FakeRosterSource(rosters={42: roster(RosterEntry(display_ko="에렌"))})
    node = _chain_node(repo, source, sink=_late_arrival)
    ctx, _spec = _ctx(CollectingAlertSink())

    result = node.run(node._unit(UnitKind.META, 42), ctx)

    assert result.detail == {"digested": 0, "retained": 1}
    assert [c.corrected_at for c in repo.pending_meta_corrections(42)] == [T_LATER]


# ── 글로서리 단계 건강도 경보 ─────────────────────────────────


def _glossary_node(repo, source, cfg) -> ProcessNode:
    return ProcessNode(
        repository=repo, embedding_client=FakeEmbeddingClient(), glossary_llm=FakeGlossaryLlm(),
        summary_llm=FakeSummaryLlm(), roster_source=source, relevance=SharedRelevance(),
        process_config=cfg,
    )


def test_node_alerts_when_person_deterministic_promotion_is_below_threshold() -> None:
    """음차가 커버리지를 채워도 승급률은 원천 고장을 드러낸다(ⓐ).

    실검수에서 인물 KO 커버리지 0.72 ≥ 0.7로 통과했지만 표기는 전량 LLM 음차였다 — 커버리지 축만으로는
    로스터·병기 원천이 죽은 것이 구조적으로 안 보인다.
    """
    repo = _repo()
    sink = CollectingAlertSink()
    source = FakeRosterSource(rosters={42: roster(RosterEntry(display_ko="무관한이름"))})
    node = _glossary_node(repo, source, _cfg(person_deterministic_stage_threshold=0.5))
    ctx, _spec = _ctx(sink)
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    assert any("glossary-stage" in m.subject for m in sink.markers)


def test_node_no_stage_alert_when_exact_key_carries_the_names() -> None:
    repo = _repo()
    sink = CollectingAlertSink()
    source = FakeRosterSource(
        rosters={42: roster(RosterEntry(display_ko="에렌", original_readings=("Eren",)))}
    )
    node = _glossary_node(repo, source, _cfg(person_deterministic_stage_threshold=0.5))
    ctx, _spec = _ctx(sink)
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    assert not any("glossary-stage" in m.subject for m in sink.markers)
    assert not any("glossary-contradiction" in m.subject for m in sink.markers)


def test_node_alerts_on_resolved_roster_with_zero_exact_keys() -> None:
    """모순 경보(ⓑ) — 로스터를 받아왔는데 정확 키가 한 건도 없다.

    파서 형식·병기 스크립트·union 우선순위 고장의 직접 신호다(실검수 상태와 정확히 같은 조합).
    병기를 가진 엔트리가 있어야 성립하는 신호다 — 병기 0인 로스터는 전건 퍼지가 정상이라 대상이 아니다.
    """
    repo = _repo()
    sink = CollectingAlertSink()
    source = FakeRosterSource(
        rosters={
            42: roster(RosterEntry(display_ko="무관한이름", original_readings=("Unrelated Name",)))
        }
    )
    node = _glossary_node(repo, source, _cfg(person_deterministic_stage_threshold=0.0))
    ctx, _spec = _ctx(sink)
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    assert any("glossary-contradiction" in m.subject for m in sink.markers)


def test_node_no_contradiction_alert_when_roster_is_unresolved() -> None:
    # 로스터 부재는 정상 경로다(음차 폴백) — 모순이 아니라 결손이라 이 마커 대상이 아니다.
    repo = _repo()
    sink = CollectingAlertSink()
    node = _glossary_node(repo, FakeRosterSource(rosters={}), _cfg(
        person_deterministic_stage_threshold=0.0
    ))
    ctx, _spec = _ctx(sink)
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    assert not any("glossary-contradiction" in m.subject for m in sink.markers)


def test_node_stage_alert_does_not_isolate_the_unit() -> None:
    # 비차단 — 음차 폴백은 정상 경로라 경보는 격리율 축을 건드리지 않는다.
    repo = _repo()
    source = FakeRosterSource(rosters={42: roster(RosterEntry(display_ko="무관한이름"))})
    node = _glossary_node(repo, source, _cfg(person_deterministic_stage_threshold=1.0))
    ctx, _spec = _ctx(CollectingAlertSink())
    result = node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    assert result.isolated is False


# ── 마스킹 표면 승격 필터 배선(②) ────────────────────────────


def test_node_promotes_only_latin_roster_surfaces_to_policy_rows() -> None:
    # 표시명 행의 보조 표면은 로마자 병기만이다 — 별칭은 이 행에 얹히지 않고 자기 행으로 나간다.
    repo = _repo()
    source = FakeRosterSource(
        rosters={
            42: roster(
                RosterEntry(
                    display_ko="몽키 D. 루피",
                    original_readings=("Monkey D. Luffy",),
                    aliases=("밀짚모자",),
                )
            )
        }
    )
    node = _glossary_node(repo, source, _cfg())
    ctx, _spec = _ctx(CollectingAlertSink())
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    node.run(node._unit(UnitKind.NAME_POLICY, 42), ctx)
    row = next(r for r in repo.name_policy_rows(42) if r.name_key == "몽키 D. 루피")
    assert row.all_surfaces() == ("Monkey D. Luffy", "몽키 D. 루피")


def test_node_roster_row_of_a_registry_linked_name_carries_the_entity_reveal() -> None:
    """글로서리가 레지스트리 엔티티의 KO 표기로 낸 이름은 그 엔티티의 노출 회차를 그대로 쥔다.

    행을 지우지 않는 이유는 재실행 치유다: 엔티티가 나중에 민팅되면 그 전 실행이 남긴 같은 키의
    sentinel 행이 고아로 남는데, 산출에서 키가 사라지면 upsert가 그 행에 닿지 못해 이미 공개된
    이름이 영구 과차단된다. 금지되는 것은 **sentinel 중복**이지 근거를 실은 행이 아니다.
    """
    repo = _repo()
    source = FakeRosterSource(
        rosters={42: roster(RosterEntry(display_ko="에렌", original_readings=("Eren",)))}
    )
    node = _glossary_node(repo, source, _cfg())
    ctx, _spec = _ctx(CollectingAlertSink())
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    node.run(node._unit(UnitKind.NAME_POLICY, 42), ctx)
    rows = {r.name_key: r for r in repo.name_policy_rows(42)}
    assert rows["a:eren"].source is NameSource.REGISTRY
    assert rows["에렌"].reveal_start == 1  # sentinel 아님 — 공개된 이름이 다시 가려지지 않는다
    assert NameExposurePolicyTable.from_rows(rows.values()).masked_surfaces_at(42, 1) == []


def test_node_rerun_heals_a_stored_sentinel_row_that_split_from_its_entity() -> None:
    """기존 기판 치유 — 파이프라인 재실행이 갈린 행을 스스로 수렴시킨다(데이터 수술 없이).

    실측 상태를 그대로 심는다: 같은 인물이 레지스트리 행(노출 확정)과 로스터 유래 행(sentinel)으로
    갈려 있고, 그 sentinel이 KO 표기·로마자 병기를 전 회차 가린다. 재실행은 ⓐ 미완결로 판정해
    재진입하고 ⓑ 같은 키에 upsert해 근거를 실으며 ⓒ 두 번째 실행에서는 완결로 멎는다(멱등).
    """
    repo = _repo()
    stale = NamePolicyRow(
        anime_id=42,
        name_key="에렌",
        surface="에렌",
        reveal_start=None,  # sentinel — 엔티티가 나중에 민팅돼 고아가 된 행
        source=NameSource.ROSTER,
        auto_activated=True,
        surfaces=("에렌", "Eren"),
    )
    repo.write_name_policy(stale)
    source = FakeRosterSource(
        rosters={42: roster(RosterEntry(display_ko="에렌", original_readings=("Eren",)))}
    )
    node = _glossary_node(repo, source, _cfg())
    ctx, _spec = _ctx(CollectingAlertSink())
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    np_unit = node._unit(UnitKind.NAME_POLICY, 42)

    before = NameExposurePolicyTable.from_rows(repo.name_policy_rows(42))
    assert set(before.masked_surfaces_at(42, 1)) == {"에렌", "Eren"}  # 갈린 행이 두 표기를 가린다
    assert node.exists(np_unit) is False  # 미완결 → 재진입
    node.run(np_unit, ctx)

    healed = next(r for r in repo.name_policy_rows(42) if r.name_key == "에렌")
    assert healed.reveal_start == 1  # 같은 키에 덮어써 근거가 실린다(행 삭제·마이그레이션 없이)
    after = NameExposurePolicyTable.from_rows(repo.name_policy_rows(42))
    assert after.masked_surfaces_at(42, 1) == []
    assert node.exists(np_unit) is True  # 수렴 — 다음 잡은 재진입하지 않는다
    node.run(np_unit, ctx)
    assert [r.reveal_start for r in repo.name_policy_rows(42) if r.name_key == "에렌"] == [1]


# ── 가나 자막 표면 ↔ KO 로스터 표기 — 수집된 원어 표기가 잇는다 ──────


def _name_axis_node(repo, *entries: RosterEntry) -> ProcessNode:
    return _glossary_node(repo, FakeRosterSource(rosters={42: roster(*entries)}), _cfg())


def _policy(repo, *entries: RosterEntry) -> dict[str, NamePolicyRow]:
    node = _name_axis_node(repo, *entries)
    ctx, _spec = _ctx(CollectingAlertSink())
    node.run(node._unit(UnitKind.NAME_POLICY, 42), ctx)
    return {r.name_key: r for r in repo.name_policy_rows(42)}


def test_node_collected_native_links_a_kana_subtitle_reveal_to_the_korean_roster_name() -> None:
    """실측 재현: 자막이 1화에 이름을 부른 인물의 KO 표기가 3화 시점에도 마스킹이었다.

    자막이 낸 표면은 가나인데 로스터 병기는 로마자뿐이라(문서마다 갈린다) 두 표기를 잇는 축이
    없었다. 수집된 원어 표기가 그 축이다 — 근거는 이미 있었고 표기가 갈려서 못 썼을 뿐이다.
    """
    repo = _repo()
    repo.facts[42] = [make_derive_fact("ナミ", 1)]
    repo.characters[42] = [CharacterName(name_full="Nami", name_native="ナミ")]
    rows = _policy(repo, RosterEntry(display_ko="나미", original_readings=("Nami",)))
    assert rows["나미"].reveal_start == 1
    assert NameExposurePolicyTable.from_rows(rows.values()).masked_surfaces_at(42, 3) == []


def test_node_native_reading_does_not_become_a_masking_surface() -> None:
    # 원어 표기는 증거 연결 축이지 프로즈 치환 목록이 아니다 — 가나 표면의 부분문자열 치환은 본문을 갉는다.
    repo = _repo()
    repo.facts[42] = [make_derive_fact("ナミ", 1)]
    repo.characters[42] = [CharacterName(name_full="Nami", name_native="ナミ")]
    rows = _policy(repo, RosterEntry(display_ko="나미", original_readings=("Nami",)))
    assert rows["나미"].all_surfaces() == ("Nami", "나미")


def test_node_keeps_masking_the_roster_name_when_no_collected_native_links_it() -> None:
    """대조군 — 이을 원어 표기가 없으면 종전대로 sentinel(전 회차 마스킹)이다.

    이 수정이 마스킹 축 자체를 느슨하게 만들지 않았다는 확인이다: 근거가 없는 표면은 계속 가린다.
    """
    repo = _repo()
    repo.facts[42] = [make_derive_fact("ナミ", 1)]
    rows = _policy(repo, RosterEntry(display_ko="나미", original_readings=("Nami",)))
    assert rows["나미"].reveal_start is None
    masked = NameExposurePolicyTable.from_rows(rows.values()).masked_surfaces_at(42, 3)
    assert set(masked) == {"나미", "Nami"}


def test_node_does_not_link_a_native_that_two_characters_claim_under_one_latin_name() -> None:
    """동명이인의 원어 표기는 한쪽을 골라 주지 않는다 — 승자를 발명하면 남의 언급이 근거가 된다.

    못 이으면 sentinel이고 그 방향은 과차단(안전)이다.
    """
    repo = _repo()
    repo.facts[42] = [make_derive_fact("ナミ", 1)]
    repo.characters[42] = [
        CharacterName(name_full="Nami", name_native="ナミ"),
        CharacterName(name_full="Nami", name_native="奈美"),
    ]
    rows = _policy(repo, RosterEntry(display_ko="나미", original_readings=("Nami",)))
    assert rows["나미"].reveal_start is None


def test_node_does_not_open_a_real_name_through_the_native_of_its_alias() -> None:
    """가면 표기의 원어가 자막에 불려도 본명 표기는 열리지 않는다 — 별칭은 연결 대조 집합 밖이다.

    별칭까지 대조 집합에 넣으면 이명으로 끌어온 원어 표기가 표시명 행의 근거가 되어, 아직 안
    밝혀진 본명의 노출 시점이 앞당겨진다(미래 이름 노출 = 게이팅 회귀).
    """
    repo = _repo()
    repo.facts[42] = [make_derive_fact("クリスタ", 1)]
    repo.characters[42] = [CharacterName(name_full="Krista", name_native="クリスタ")]
    rows = _policy(
        repo,
        RosterEntry(display_ko="히스토리아", original_readings=("Historia",), aliases=("Krista",)),
    )
    assert rows["히스토리아"].reveal_start is None
    assert "히스토리아" in NameExposurePolicyTable.from_rows(rows.values()).masked_surfaces_at(42, 3)


def test_node_inherits_the_glossary_reveal_across_a_spacing_variant_of_the_same_name() -> None:
    """상속 축의 조회 키는 정규화 이름 키다 — 띄어쓰기 이형 하나에 그 축이 비면 안 된다.

    글로서리에 남은 표기(수기 교정분)와 로스터 표시명은 같은 이름이어도 띄어쓰기·가운뎃점 폭이
    갈릴 수 있는데, 문자열 정확 조회는 그 순간 근거를 통째로 버리고 공개된 이름을 다시 가린다.
    """
    from pipeline.process.models import GlossaryEntry

    repo = _repo()
    repo.entities[42] = [make_entity("a:luffy", "Monkey D. Luffy", reveal_episode=2)]
    repo.glossary = [
        GlossaryEntry(
            entity_id="a:luffy",
            anime_id=42,
            surface_en="Monkey D. Luffy",
            is_person=True,
            provenance=Provenance.MANUAL,
            match_stage=MatchStage.EXACT_KEY,
            exposure_count=1,
            display_ko="몽키 D.루피",  # 수기 교정분 — 로스터 표시명과 띄어쓰기가 갈렸다
        )
    ]
    rows = _policy(repo, RosterEntry(display_ko="몽키 D. 루피"))
    assert rows["몽키 D. 루피"].reveal_start == 2


def test_node_rerun_heals_a_stored_sentinel_row_that_the_native_axis_now_links() -> None:
    """기존 기판 치유 — 원어 표기가 수집된 뒤의 재실행이 갈린 sentinel을 스스로 수렴시킨다.

    실측 상태를 그대로 심는다: 1화에 이름이 불린 인물의 KO 표기·로마자 병기가 sentinel 행 하나로
    전 회차 가려져 있다. 재실행은 ⓐ 미완결로 판정해 재진입하고 ⓑ 같은 키에 upsert해 근거를 실으며
    ⓒ 두 번째 실행에서는 완결로 멎는다(데이터 수술·마이그레이션 없이).
    """
    repo = _repo()
    repo.facts[42] = [make_derive_fact("ナミ", 1)]
    repo.write_name_policy(
        NamePolicyRow(
            anime_id=42,
            name_key="나미",
            surface="나미",
            reveal_start=None,  # sentinel — 가나 자막과 로마자 병기를 잇는 축이 없던 실행의 산출
            source=NameSource.ROSTER,
            auto_activated=True,
            surfaces=("나미", "Nami"),
        )
    )
    repo.characters[42] = [CharacterName(name_full="Nami", name_native="ナミ")]
    node = _name_axis_node(repo, RosterEntry(display_ko="나미", original_readings=("Nami",)))
    ctx, _spec = _ctx(CollectingAlertSink())
    np_unit = node._unit(UnitKind.NAME_POLICY, 42)

    before = NameExposurePolicyTable.from_rows(repo.name_policy_rows(42))
    assert set(before.masked_surfaces_at(42, 3)) == {"나미", "Nami"}
    assert node.exists(np_unit) is False  # 미완결 → 재진입
    node.run(np_unit, ctx)

    healed = next(r for r in repo.name_policy_rows(42) if r.name_key == "나미")
    assert healed.reveal_start == 1
    assert NameExposurePolicyTable.from_rows(repo.name_policy_rows(42)).masked_surfaces_at(42, 3) == []
    assert node.exists(np_unit) is True  # 수렴 — 다음 잡은 재진입하지 않는다
    node.run(np_unit, ctx)
    assert [r.reveal_start for r in repo.name_policy_rows(42) if r.name_key == "나미"] == [1]


# ── 경보 가드(정상 경로 무경보 — 운영 실값 0.5) ─────────────────────


def test_node_no_stage_alert_when_the_work_has_no_roster_at_operational_threshold() -> None:
    """로스터 부재 작품(음차 폴백)은 정의상 승급 0이다 — 정상 경로가 매 실행 경보를 채우면 안 된다.

    기존 테스트는 임계 0.0으로만 돌아 운영 실값(config/pipeline.example.toml = 0.5)을 검증한 적이 없다.
    """
    repo = _repo()
    sink = CollectingAlertSink()
    node = _node(
        repo,
        glossary_llm=FakeGlossaryLlm(transliterations={"Eren": "에렌"}),
        cfg=_cfg(person_deterministic_stage_threshold=0.5),
    )
    node.roster_source = FakeRosterSource(rosters={})
    ctx, _spec = _ctx(sink)
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    assert not any("glossary-stage" in m.subject for m in sink.markers)


def test_node_no_contradiction_alert_when_roster_has_no_readings_at_all() -> None:
    """병기 0인 로스터는 설계상 전건이 2순위 퍼지로 해소된다 — 정확 키 0건이 고장 신호가 아니다."""
    repo = _repo()
    sink = CollectingAlertSink()
    source = FakeRosterSource(rosters={42: roster(RosterEntry(display_ko="에렌"))})
    node = _glossary_node(repo, source, _cfg(person_deterministic_stage_threshold=0.5))
    ctx, _spec = _ctx(sink)
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    assert [e.match_stage for e in repo.glossary_entries(42)] == [MatchStage.FUZZY]
    assert not any("glossary-contradiction" in m.subject for m in sink.markers)


# ── 별칭 독자 정책 행 배선 ───────────────────────────────────


def test_node_emits_roster_aliases_as_their_own_policy_rows_with_inherited_reveal() -> None:
    """별칭은 표시명 행에 얹히지 않고 자기 행으로 나간다 — reveal은 대응 엔티티의 등장 회차를 상속.

    로스터 엔트리↔레지스트리 엔티티 대응은 글로서리 매칭 결과가 유일한 축이다(엔트리 표시명이 그
    엔티티의 display_ko로 산출됐다는 뜻).
    """
    repo = _repo()
    source = FakeRosterSource(
        rosters={42: roster(RosterEntry(display_ko="에렌", aliases=("진격의 거인",)))}
    )
    node = _glossary_node(repo, source, _cfg())
    ctx, _spec = _ctx(CollectingAlertSink())
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    node.run(node._unit(UnitKind.NAME_POLICY, 42), ctx)
    rows = {r.name_key: r for r in repo.name_policy_rows(42)}
    assert rows["진격의 거인"].source is NameSource.ROSTER
    assert rows["진격의 거인"].reveal_start == 1  # a:eren 의 reveal_episode 상속
    assert rows["진격의 거인"].all_surfaces() == ("진격의 거인",)


def test_node_emits_sentinel_alias_row_when_the_entry_matches_no_entity() -> None:
    # 대응 엔티티가 없으면 등장 증거가 없다 → sentinel(전 회차 차단). 실패 방향은 과차단이다.
    repo = _repo()
    source = FakeRosterSource(
        rosters={42: roster(RosterEntry(display_ko="무관한이름", aliases=("무관한별칭",)))}
    )
    node = _glossary_node(repo, source, _cfg())
    ctx, _spec = _ctx(CollectingAlertSink())
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    node.run(node._unit(UnitKind.NAME_POLICY, 42), ctx)
    rows = {r.name_key: r for r in repo.name_policy_rows(42)}
    assert rows["무관한별칭"].reveal_start is None


# ── 비인물 수기 사전 소비 ──────────────────────────────────────
def _term_llm() -> FakeGlossaryLlm:
    """비인물 용어 번역만 등록한 글로서리 LLM — 사전이 이 산출을 이기는지가 관심사다."""
    from pipeline.process.glossary import TermTranslation

    return FakeGlossaryLlm(term_translations={"Grand Line": TermTranslation("그랜드 라인")})


def test_node_glossary_consumes_the_manual_dictionary_ahead_of_the_llm() -> None:
    """등재 표기가 LLM 산출을 이긴다 — 프로덕션 배선(`term_ko_sources` 실 조회)의 소비 확인.

    종전엔 저장소가 빈 맵을 항구 반환해 비인물 표기가 전건 LLM 직행이었다(실검수 25건 전량).
    """
    repo = _repo()
    repo.entities[42] = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        make_entity("a:line", "Grand Line", reveal_episode=1, is_person=False),
    ]
    repo.term_manual[42] = {"grandline": "위대한 항로"}
    node = _node(repo, glossary_llm=_term_llm())
    ctx, spec = _ctx(CollectingAlertSink())

    _run_all(node, ctx, spec)

    term = next(e for e in repo.glossary_entries(42) if not e.is_person)
    assert term.display_ko == "위대한 항로"
    assert term.match_stage is MatchStage.MANUAL_DICT
    assert term.provenance is Provenance.EXACT_MATCH  # 검수 큐 제외(사람 권위)


def test_node_glossary_rerun_is_required_after_a_dictionary_registration() -> None:
    """사전 등재가 글로서리 완결도 해시를 움직인다 — 안 움직이면 등재가 무증상 무효다.

    사전은 잡 밖에서 바뀌는 입력이라 delta·로스터 어느 축도 그 변화를 대신 잡지 못한다:
    `exists`가 완결로 보고 건너뛰면 등록 채널이 다음 잡에서 아무 일도 일으키지 않는다.
    """
    repo = _repo()
    repo.entities[42] = [make_entity("a:line", "Grand Line", reveal_episode=1, is_person=False)]
    node = _node(repo, glossary_llm=_term_llm())
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    assert UnitKind.GLOSSARY.value not in _run_with_runner_skip(node, ctx, spec)  # 무변경 = 스킵

    repo.term_manual[42] = {"grandline": "위대한 항로"}

    assert UnitKind.GLOSSARY.value in _run_with_runner_skip(node, ctx, spec)
    assert repo.glossary_entries(42)[0].display_ko == "위대한 항로"


def test_node_dictionary_registration_reaches_an_already_corrected_entry() -> None:
    """사전 등재는 보호 행에도 닿고, 밀려난 표기는 폐용 목록에 실린다(gate② 교체 채널).

    보호가 사전까지 막으면 이미 교정된 엔티티만 옛 값에 고착돼 등재 표기의 단일 권위가 깨진다 —
    보호의 취지는 기계 재생성 차단이고 사전 값은 사람 입력이다.
    """
    from dataclasses import replace as dc_replace

    repo = _repo()
    repo.entities[42] = [make_entity("a:line", "Grand Line", reveal_episode=1, is_person=False)]
    node = _node(repo, glossary_llm=_term_llm())
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    repo.glossary[0] = dc_replace(
        repo.glossary[0], display_ko="교정표기", provenance=Provenance.MANUAL
    )
    repo.term_manual[42] = {"grandline": "위대한 항로"}

    _run_all(node, ctx, spec)

    entry = repo.glossary_entries(42)[0]
    assert entry.display_ko == "위대한 항로"
    assert entry.superseded_display_ko == ("교정표기",)  # 옛 표기 = gate② 결정적 교체 대상


def test_node_dictionary_registration_reruns_glossary_even_without_a_roster() -> None:
    """로스터 없는 작품에서도 사전 등재가 재실행을 발화한다 — 그 작품이 사전의 주 사용처다.

    완결도 마커를 단일 해시로 두면 로스터 공집합 단축(표기 강등 방지)이 사전 축까지 삼켜, 정작 사전이
    가장 필요한 작품에서 등재가 영영 반영되지 않는다.
    """
    repo = _repo()
    repo.entities[42] = [make_entity("a:line", "Grand Line", reveal_episode=1, is_person=False)]
    source = FakeRosterSource(by_entrypoint={})  # 로스터 부재(정상 경로)
    node = ProcessNode(
        repository=repo,
        embedding_client=FakeEmbeddingClient(),
        glossary_llm=_term_llm(),
        summary_llm=FakeSummaryLlm(),
        roster_source=source,
        relevance=SharedRelevance(),
        process_config=_cfg(),
    )
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    assert UnitKind.GLOSSARY.value not in _run_with_runner_skip(node, ctx, spec)

    repo.term_manual[42] = {"grandline": "위대한 항로"}

    assert UnitKind.GLOSSARY.value in _run_with_runner_skip(node, ctx, spec)
    assert repo.glossary_entries(42)[0].display_ko == "위대한 항로"


def test_node_legacy_glossary_marker_reenters_once_and_then_converges() -> None:
    """레거시 마커(출연 축 결손)는 **1회 재진입** 후 새 4축 마커로 수렴한다.

    사전·용어 후보 축 결손은 여전히 "미지" 통과다(재실행이 표기를 강등할 수 있는 축은 로스터뿐이라
    그쪽 보류 규율은 그대로). 출연 축만 재진입 사유인 이유: 통과시키면 배포 전 수렴한 작품의
    글로서리 게이트가 다른 축이 우연히 흔들릴 때까지 영영 발동하지 않고, 재진입 자체는 upsert·수기
    보호·철회 존중 위라 강등이 없다.
    """
    repo = _repo()
    node = _node(repo)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    legacy = repo.glossary_input_hash(42).split(":")[0]
    repo.set_glossary_input_hash(42, legacy)

    assert UnitKind.GLOSSARY.value in _run_with_runner_skip(node, ctx, spec)  # 1회 재진입
    assert ":" in repo.glossary_input_hash(42)  # 재진입이 4축 마커로 승격
    assert UnitKind.GLOSSARY.value not in _run_with_runner_skip(node, ctx, spec)  # 이후 수렴


# ── 용어 행 승격 ─────────────────────────────────────────────
def _term_repo() -> InMemoryProcessRepository:
    """지명·설정어가 산문에만 있고 레지스트리 엔티티는 인물 하나뿐인 기판(이후 실제 형상)."""
    repo = _repo()
    repo.deltas[42] = [
        make_delta(
            "d1",
            block="episode-summary",
            text="Eren reached the Grand Line.",
            n=1,
            entity_ids=("a:eren",),
        ),
        make_delta(
            "d2",
            block="episode-summary",
            text="Eren crossed the Grand Line.",
            n=2,
            entity_ids=("a:eren",),
        ),
    ]
    return repo


def test_node_glossary_promotes_a_swept_term_to_an_entity_independent_row() -> None:
    """: 스윕 후보가 마커에서 끝나지 않고 글로서리 행이 된다(파이프 끝 개방).

    종전에는 entity_id가 없어 행을 못 만들었고, 그래서 「Grand Line」류의 KO 표기가 뷰마다
    번역기 재량이었다(「위대한 항로」/「그랜드 라인」 요동).
    """
    repo = _term_repo()
    llm = FakeGlossaryLlm(term_translations={"Grand Line": TermTranslation("그랜드 라인")})
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(_node(repo, glossary_llm=llm), ctx, spec)

    row = next(e for e in repo.glossary_entries(42) if e.entity_id == "42:term:grandline")
    assert row.surface_en == "Grand Line"
    assert row.display_ko == "그랜드 라인"
    assert row.is_person is False
    assert row.provenance is Provenance.LLM_GENERATED  # 검수 큐(llm-generated) 도달


def test_node_glossary_term_row_prefers_the_registered_manual_dictionary() -> None:
    """: 표기 확보는 비인물 KO 계층 그대로 — 수기 사전이 LLM 산출을 이긴다(접점 해소)."""
    repo = _term_repo()
    repo.term_manual[42] = {"grandline": "위대한 항로"}
    llm = FakeGlossaryLlm(term_translations={"Grand Line": TermTranslation("그랜드 라인")})
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(_node(repo, glossary_llm=llm), ctx, spec)

    row = next(e for e in repo.glossary_entries(42) if e.entity_id == "42:term:grandline")
    assert row.display_ko == "위대한 항로"
    assert row.match_stage is MatchStage.MANUAL_DICT
    assert row.provenance is Provenance.EXACT_MATCH


def test_node_glossary_term_row_rerun_is_idempotent_and_keeps_the_manual_dictionary() -> None:
    """재실행 멱등 + 재수집이 수기를 덮지 않는다 — 키가 결정적이라 같은 행에 떨어진다."""
    repo = _term_repo()
    llm = FakeGlossaryLlm(term_translations={"Grand Line": TermTranslation("그랜드 라인")})
    node = _node(repo, glossary_llm=llm)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)

    # 어드민이 사전을 등재 → 다음 잡이 등재 표기로 갈아 끼우고 옛 표기를 gate② 교체 대상으로 남긴다.
    repo.term_manual[42] = {"grandline": "위대한 항로"}
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    rows = [e for e in repo.glossary_entries(42) if e.entity_id == "42:term:grandline"]
    assert len(rows) == 1  # 행 증식 없음(정규화 표면 키 = PK)
    assert rows[0].display_ko == "위대한 항로"
    assert rows[0].superseded_display_ko == ("그랜드 라인",)

    # 한 번 더 돌려도 사전 값이 그대로다(멱등 — 재수집·LLM 재생성이 사람 등재를 덮지 않는다).
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    again = [e for e in repo.glossary_entries(42) if e.entity_id == "42:term:grandline"]
    assert len(again) == 1
    assert again[0].display_ko == "위대한 항로"


def test_node_exists_glossary_false_on_a_new_term_without_a_new_entity() -> None:
    """증분 축: 엔티티는 안 늘고 용어만 새로 들어와도 재진입한다 — 안 그러면 파이프가 다시 막힌다.

    이후 지명·설정어는 엔티티로 민팅되지 않으므로 엔티티 커버리지 축이 이 변화를 대신 잡아
    주지 못한다. 등재 후에는 다시 참(수렴 — 매 잡 재실행이 되지 않는다).
    """
    repo = _term_repo()
    llm = FakeGlossaryLlm(
        term_translations={
            "Grand Line": TermTranslation("그랜드 라인"),
            "Red Line": TermTranslation("레드 라인"),
        }
    )
    node = _node(repo, glossary_llm=llm)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    glossary_unit = node._unit(UnitKind.GLOSSARY, 42)
    assert node.exists(glossary_unit) is True

    repo.deltas[42].extend(
        [
            make_delta("d3", text="Eren saw the Red Line.", n=3, entity_ids=("a:eren",)),
            make_delta("d4", text="Eren climbed the Red Line.", n=4, entity_ids=("a:eren",)),
        ]
    )
    assert node.exists(glossary_unit) is False
    node.run(glossary_unit, ctx)
    assert node.exists(glossary_unit) is True  # 수렴 — 매 잡 재실행이 되지 않는다
    assert any(e.entity_id == "42:term:redline" for e in repo.glossary_entries(42))


def test_node_exists_glossary_converges_even_when_the_spelling_stays_unsecured() -> None:
    """표기 미확보 후보는 행이 안 생긴다 — 완결도 축이 행 존재였다면 그 작품이 영구 미완결로 굳는다.

    축은 후보 집합 내용이라 후보가 그대로면 완결이다(매 잡 재실행 + LLM 콜 0).
    """
    repo = _term_repo()
    node = _node(repo)  # 번역 픽스처 없음 — 전 후보가 표기 미확보
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)

    assert not [e for e in repo.glossary_entries(42) if ":term:" in e.entity_id]
    assert node.exists(node._unit(UnitKind.GLOSSARY, 42)) is True


def test_node_term_marker_detail_distinguishes_promoted_from_unsecured_candidates() -> None:
    """행이 생긴 후보만 「등재」다 — 표기 미확보 후보의 마커가 행 존재를 주장하면, 이 마커가 유일한
    신호인 바로 그 지점(수기 사전 등재 유도)에서 검수가 오독한다. subject 키는 두 경우 동일하다."""
    repo = _term_repo()
    repo.deltas[42].extend(
        [
            make_delta("d3", text="they feared the Void Century.", n=3, entity_ids=("a:eren",)),
            make_delta("d4", text="records of the Void Century vanished.", n=4, entity_ids=("a:eren",)),
        ]
    )
    llm = FakeGlossaryLlm(term_translations={"Grand Line": TermTranslation("그랜드 라인")})
    sink = CollectingAlertSink()
    ctx, spec = _ctx(sink)
    _run_all(_node(repo, glossary_llm=llm), ctx, spec)

    details = {
        m.subject: m.detail for m in sink.markers if m.subject.startswith("process:term-candidate:")
    }
    assert "글로서리 행" in details["process:term-candidate:Grand Line"]
    assert "표기 미확보" in details["process:term-candidate:Void Century"]
    assert "글로서리 행" not in details["process:term-candidate:Void Century"]


def test_node_term_rows_leave_the_name_policy_surfaces_untouched() -> None:
    """용어 행은 표기 일관성 축이지 스포일러 축이 아니다 — 인물 경로·마스킹 표면 불변(구속)."""
    repo = _term_repo()
    llm = FakeGlossaryLlm(term_translations={"Grand Line": TermTranslation("그랜드 라인")})
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(_node(repo, glossary_llm=llm), ctx, spec)

    term_rows = [e for e in repo.glossary_entries(42) if ":term:" in e.entity_id]
    assert term_rows  # 공허 참 방지 — 용어 행이 실제로 생긴 상태에서 판정한다
    assert all(not e.is_person for e in term_rows)
    # 인물 글로서리·이름 정책은 레지스트리 인물 1건 그대로 — 용어 행이 어느 쪽에도 새지 않는다.
    assert [e.entity_id for e in repo.glossary_entries(42) if e.is_person] == ["a:eren"]
    assert [r.name_key for r in repo.name_policy_rows(42)] == ["a:eren", "에렌"]  # 인물 2표기뿐
    assert all(":term:" not in r.name_key for r in repo.name_policy_rows(42))
    assert all(
        all(":term:" not in surface for surface in r.all_surfaces())
        for r in repo.name_policy_rows(42)
    )


def test_node_revokes_term_rows_that_collide_with_registry_entities() -> None:
    """뒤늦게 민팅된 엔티티가 기존 용어 행을 흡수한다 — 회수 단계가 없어 중복이 남던 자리.

    사람 교정(manual) 행은 회수하지 않는다(승계 판단은 검수 몫 — 보호 방향 유지).
    """
    from pipeline.process.models import GlossaryEntry, MatchStage, Provenance

    def _stale(entity_id: str, surface: str, provenance: Provenance) -> GlossaryEntry:
        return GlossaryEntry(
            entity_id=entity_id,
            anime_id=42,
            surface_en=surface,
            is_person=False,
            provenance=provenance,
            match_stage=MatchStage.TRANSLITERATION,
            exposure_count=3,
            display_ko="에렌",
        )

    repo = _repo()
    repo.glossary = [
        _stale("42:term:eren", "Eren", Provenance.LLM_GENERATED),
        _stale("42:term:eren-corrected", "Eren", Provenance.MANUAL),
    ]
    node = _node(repo)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    rows = {e.entity_id: e for e in repo.glossary_entries(42)}
    assert rows["42:term:eren"].display_ko is None  # 회수 = 등재 표기 무효화
    assert rows["42:term:eren-corrected"].display_ko == "에렌"  # 사람 교정은 보존


def test_work_label_pairs_the_korean_title_with_the_original() -> None:
    """한국어를 앞에 두는 이유는 찾는 것이 공식 한국어 표기 관례라서고, 원제를 병기하는 이유는 같은
    한국어 제목을 쓰는 다른 작품과 갈리기 때문이다."""
    from pipeline.process.node import _work_label
    from pipeline.process.ports import AnimeTitles

    assert _work_label(AnimeTitles(title_ko="원피스", title_english="One Piece")) == "원피스(One Piece)"
    assert _work_label(AnimeTitles(title_ko="원피스")) == "원피스"
    assert _work_label(AnimeTitles(title_english="One Piece")) == "One Piece"


def test_work_label_is_empty_when_no_title_was_collected() -> None:
    """없는 작품명을 지어 주면 모델이 엉뚱한 작품의 표기 관례를 가져온다 — 비워서 「미상」으로 간다."""
    from pipeline.process.node import _work_label
    from pipeline.process.ports import AnimeTitles

    assert _work_label(None) == ""
    assert _work_label(AnimeTitles()) == ""


# ── 출연 게이트(글로서리 인물 등재 축) ────────────────────────────
def test_node_glossary_cast_gate_routes_alias_to_term_and_stays_complete() -> None:
    """출연 게이트 — 별칭 인물은 용어 행(의미역), 무매칭은 인물 행 유지, exists는 완결로 본다.

    처분 함수를 생성·완결도가 공유하므로 걸러진 인물이 커버리지를 영구 미완결로 만들지 않는다
    (생성·판정 단일 술어 — 기능어 필터와 같은 규율).
    """
    from pipeline.cast import CastMember

    repo = _repo()
    repo.entities[42] = [
        make_entity("42:character:annie-leonhart", "Annie Leonhart"),
        make_entity("42:character:female-titan", "Female Titan"),
        make_entity("42:character:random-soldier", "Random Soldier"),
    ]
    repo.cast[42] = [
        CastMember(
            entity_ref="42:character:annie-leonhart",
            name_full="Annie Leonhart",
            role="MAIN",
            alt_spoiler_names=("Female Titan",),
        )
    ]
    llm = FakeGlossaryLlm(
        transliterations={"Annie Leonhart": "애니 레온하트"},
        term_translations={"Female Titan": TermTranslation("여성형 거인", is_semantic=True)},
    )
    node = _node(repo, glossary_llm=llm)
    sink = CollectingAlertSink()
    ctx, _spec = _ctx(sink)

    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)

    rows = {e.entity_id: e for e in repo.glossary_entries(42)}
    assert rows["42:character:annie-leonhart"].is_person is True
    alias_row = rows["42:character:female-titan"]
    assert alias_row.is_person is False  # 용어 축 — 이름 노출 정책 비오염
    assert alias_row.display_ko == "여성형 거인"  # 의미역(음차 「피메일 타이탄」 차단)
    # 무매칭 — 인물 행 유지(표기는 음차 미확보라 None·검수 대상). 종전의 미등재가 철자 차이로
    # 무매칭이 된 주인공들을 지웠다.
    assert rows["42:character:random-soldier"].is_person is True
    # 별칭 라우팅 마커(process:cast-alias:*)는 비경보라 현행 sink에 닿지 않는다 — 비경보 채널
    # 부재는 알려진 관측 공백(관측 라운드 대상)이라 여기서는 행 상태만 단정한다.
    assert node.exists(node._unit(UnitKind.GLOSSARY, 42)) is True


def test_node_glossary_cast_gate_alerts_and_stays_open_below_the_ratio_threshold() -> None:
    """목록은 있는데 대조율 임계 미달 — 게이트를 끄고(종전 동작) 경보를 세운다(목록 부실 조사)."""
    from pipeline.cast import CastMember

    repo = _repo()
    repo.entities[42] = [
        make_entity("42:character:eren-yeager", "Eren Yeager"),
        make_entity("42:character:mikasa-ackerman", "Mikasa Ackerman"),
        make_entity("42:character:armin-arlert", "Armin Arlert"),
    ]
    repo.cast[42] = [
        CastMember(entity_ref="42:character:somebody", name_full="Somebody Else", role="MAIN")
    ]
    llm = FakeGlossaryLlm(
        transliterations={
            "Eren Yeager": "에렌 예거",
            "Mikasa Ackerman": "미카사 아커만",
            "Armin Arlert": "아르민 알레르트",
        }
    )
    node = _node(repo, glossary_llm=llm)
    sink = CollectingAlertSink()
    ctx, _spec = _ctx(sink)

    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)

    rows = {e.entity_id for e in repo.glossary_entries(42)}
    # 게이트 비활성 = 전 인물 등재(종전 동작 — 화면을 목록 품질의 인질로 잡지 않는다).
    assert {
        "42:character:eren-yeager",
        "42:character:mikasa-ackerman",
        "42:character:armin-arlert",
    } <= rows
    assert any(m.subject == "process:cast-gate:42" for m in sink.markers)  # 사람 확인 경보


def test_node_glossary_cast_gate_keeps_rows_of_unmatched_persons() -> None:
    """게이트가 켜져도 무매칭 인물의 행은 유지된다 — 무매칭은 폐기가 아니라 검수다.

    행은 남되 **음차 표기는 비운다**: 무매칭에는 조직·일반명이 인물로 민팅된 것이 섞이고(「Scout
    Regiment」→「스카우트 레지먼트」가 한국어 뷰 236장에 강제된 실측), 음차 채널은 정체 지식을 막아
    공식 역어를 알아도 발음만 옮기므로 그 표기를 강제하지 않는다. 비운 행은 검수 큐·게이트 결과의
    무매칭 목록으로 사람에게 가고, 수기 등재가 결정적 치환이 된다. 본명 매칭 인물의 표기는 그대로다.
    """
    from pipeline.cast import CastMember

    repo = _repo()
    repo.entities[42] = [
        make_entity("42:character:annie-leonhart", "Annie Leonhart"),
        make_entity("42:character:female-burglar", "Female Burglar"),
    ]
    llm = FakeGlossaryLlm(
        transliterations={"Annie Leonhart": "애니 레온하트", "Female Burglar": "피메일 버글러"}
    )
    node = _node(repo, glossary_llm=llm)
    ctx, _spec = _ctx(CollectingAlertSink())

    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)  # 출연 목록 이전 — 음차 행이 생긴다.
    rows = {e.entity_id: e for e in repo.glossary_entries(42)}
    assert rows["42:character:female-burglar"].display_ko == "피메일 버글러"

    repo.cast[42] = [
        CastMember(entity_ref="42:character:annie-leonhart", name_full="Annie Leonhart", role="MAIN")
    ]
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)  # 게이트 발동 — 무매칭 행은 남고 표기만 비운다.
    rows = {e.entity_id: e for e in repo.glossary_entries(42)}
    assert rows["42:character:female-burglar"].display_ko is None
    assert rows["42:character:female-burglar"].is_person is True
    assert rows["42:character:annie-leonhart"].display_ko == "애니 레온하트"


def test_node_glossary_exists_reenters_once_for_a_legacy_marker_without_the_cast_axis() -> None:
    """레거시 3축 마커(출연 축 결손) — 미지 통과가 아니라 1회 재진입.

    통과시키면 배포 전 수렴한 작품의 글로서리 게이트가 다른 축이 우연히 흔들릴 때까지 영영
    발동하지 않는다(적대 검증 발견). 재진입은 upsert·수기 보호·철회 존중 위라 강등이 없다.
    """
    repo = _repo()
    node = _node(repo)
    ctx, _spec = _ctx(CollectingAlertSink())
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    assert node.exists(node._unit(UnitKind.GLOSSARY, 42)) is True

    stored = repo.glossary_input_hash(42)
    repo.set_glossary_input_hash(42, ":".join(stored.split(":")[:3]))  # 배포 전 3축 마커 재현
    assert node.exists(node._unit(UnitKind.GLOSSARY, 42)) is False


def test_node_alerts_when_a_source_key_matches_but_promotion_was_not_deterministic() -> None:
    """비인물 배선 경보 — 원천 키가 표면과 정규화 일치하는데 결정적 승급이 안 됐다(고장 신호).

    실경로 픽스처로는 재현이 안 되는 상태(정상 배선은 반드시 승급한다)라 판정 함수를 직접
    찌른다 — 이 조합이 실DB에서 생기면 정규화·사전 배선 고장의 직접 신호다.
    """
    from pipeline.process.models import GlossaryEntry

    repo = _repo()
    sink = CollectingAlertSink()
    node = _node(repo)
    ctx, _spec = _ctx(sink)
    broken = GlossaryEntry(
        entity_id="a:line", anime_id=42, surface_en="Grand Line", is_person=False,
        provenance=Provenance.LLM_GENERATED, match_stage=MatchStage.SEMANTIC,
        exposure_count=1, display_ko="그랜드 라인",
    )
    node._mark_term_stage_health(42, [broken], {}, {"grandline": "위대한 항로"}, ctx)
    assert any("term-source-miss" in m.subject for m in sink.markers)


def test_node_stays_silent_when_sources_are_unrelated_to_the_terms() -> None:
    """원천 키가 이번 용어 집합과 무관 = 정상(배선 판정 불가) — 침묵.

    무관 등재를 고장으로 읽으면 사전을 쓸수록 경보가 켜지는 역인센티브가 된다(반증 확인).
    """
    repo = _repo()
    repo.entities[42] = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        make_entity("a:line", "Grand Line", reveal_episode=1, is_person=False),
    ]
    repo.term_manual[42] = {"unrelatedkey": "무관 표기"}
    sink = CollectingAlertSink()
    node = _node(repo, glossary_llm=_term_llm())
    ctx, _spec = _ctx(sink)
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    assert not any("term-source-miss" in m.subject for m in sink.markers)


def test_node_stays_silent_on_terms_when_no_deterministic_source_exists() -> None:
    """원천 0 작품은 정의상 전건 LLM(의미역이 정상 경로) — 재지 않는다(채널 보호)."""
    repo = _repo()
    repo.entities[42] = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        make_entity("a:line", "Grand Line", reveal_episode=1, is_person=False),
    ]
    sink = CollectingAlertSink()
    node = _node(repo, glossary_llm=_term_llm())
    ctx, _spec = _ctx(sink)
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    assert not any("term-source-miss" in m.subject for m in sink.markers)


def test_node_no_term_alert_when_the_dictionary_carries_the_terms() -> None:
    """원천 키가 맞고 실제로 결정적 승급됐다 — 침묵(경보는 고장에만 선다)."""
    repo = _repo()
    repo.entities[42] = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        make_entity("a:line", "Grand Line", reveal_episode=1, is_person=False),
    ]
    repo.term_manual[42] = {"grandline": "위대한 항로"}
    sink = CollectingAlertSink()
    node = _node(repo, glossary_llm=_term_llm())
    ctx, _spec = _ctx(sink)
    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)
    assert not any("term-source-miss" in m.subject for m in sink.markers)


def test_sentinel_suppression_only_counts_registry_person_notations() -> None:
    """이름 정책 sentinel 억제 축은 레지스트리 인물 행만 센다 — 용어·별칭·스윕·수기 행의 표기가
    로스터 이름과 우연히 같으면 그 이름의 마스킹 유지 행이 통째로 사라진다(게이팅 회귀 방향).
    출연 승격 행(레지스트리 밖 인물)도 모수 밖이다 — 억제의 전제(같은 인물의 레지스트리 행이
    권위로 남는다)가 그 행에는 성립하지 않는다."""
    from types import SimpleNamespace

    from pipeline.process.node import _registry_person_ko

    def row(display, *, person, entity_id="a:eren", withdrawn=False):
        return SimpleNamespace(
            display_ko=display, is_person=person, entity_id=entity_id, is_withdrawn=withdrawn
        )

    rows = [
        row("에렌", person=True),
        row("주술고전", person=False),  # 용어 행 — 억제 근거가 아니다
        row("여성형 거인", person=False),  # 별칭 용어 행
        row("미카사", person=True, entity_id="a:mikasa", withdrawn=True),  # 철회 — 억제 근거 아님
        row(None, person=True),
        row("료멘스쿠나", person=True, entity_id="21:character:sukuna"),  # 출연 승격 — 레지스트리 밖
    ]

    assert _registry_person_ko(rows, frozenset({"a:eren", "a:mikasa"})) == ["에렌"]


def test_a_promoted_person_row_does_not_suppress_the_roster_sentinel() -> None:
    """출연 승격 행(레지스트리 밖 인물)의 표기는 sentinel 억제 근거가 아니다 — 승격 인물에게는
    권위로 남을 레지스트리 행이 없어서, 억제되면 그 이름의 정책 행이 0개가 되어 전 경계에서
    마스킹 없이 나간다(게이팅 회귀). GLOSSARY가 NAME_POLICY보다 먼저 돌아 빈 DB 첫 런에도
    승격 행이 저장된 상태로 이 축이 계산된다 — 노출 근거 없는 로스터 이름은 sentinel로 남아야 한다."""
    from pipeline.process.models import GlossaryEntry

    repo = _repo()
    repo.write_glossary_entry(
        GlossaryEntry(
            entity_id="21:character:sukuna",  # 출연 대장 ref — 레지스트리(a:eren)에 없다
            anime_id=42,
            surface_en="Ryomen Sukuna",
            is_person=True,
            provenance=Provenance.EXACT_MATCH,
            match_stage=MatchStage.EXACT_KEY,
            exposure_count=3,
            display_ko="료멘스쿠나",
        )
    )
    node = ProcessNode(
        repository=repo, embedding_client=FakeEmbeddingClient(), glossary_llm=FakeGlossaryLlm(),
        summary_llm=FakeSummaryLlm(),
        roster_source=FakeRosterSource(
            rosters={42: roster(RosterEntry(display_ko="에렌"), RosterEntry(display_ko="료멘스쿠나"))}
        ),
        relevance=SharedRelevance(), process_config=_cfg(),
    )
    ctx, _spec = _ctx(CollectingAlertSink())
    node.run(node._unit(UnitKind.NAME_POLICY, 42), ctx)
    assert "료멘스쿠나" in {r.name_key for r in repo.name_policy_rows(42)}  # 행이 살아 있다


def test_person_display_map_keeps_stored_authority_and_withdrawals() -> None:
    """인물 정본 맵 = 잡이 끝났을 때 저장돼 있을 인물 표기 — 수기 교정 저장 행이 이기고, 기계 산출
    저장 행은 이번 런 산출에 진다(이번 런이 덮어쓰므로). 이번 런에 없는 인물만 저장분이 채우고, 철회된
    표면은 되살리지 않는다. 종전(저장분이 늘 이김)에는 결정적 매칭이 인물 표기를 바꾸는 첫 잡에서 용어
    행이 곧 사라질 옛 표기로 검사돼 비워졌다."""
    from types import SimpleNamespace

    from pipeline.process.models import Provenance
    from pipeline.process.node import _person_display_map

    def row(surface, display, provenance=Provenance.LLM_GENERATED, *, person=True, withdrawn=False):
        return SimpleNamespace(
            entity_id=f"42:character:{surface.lower()}",
            surface_en=surface,
            display_ko=display,
            is_person=person,
            is_withdrawn=withdrawn,
            provenance=provenance,
        )

    def fresh(surface, display):
        return SimpleNamespace(
            entity_id=f"42:character:{surface.lower()}",
            surface_en=surface,
            display_ko=display,
            match_stage=None,
            transient=False,
        )

    stored = [
        row("Eren", "에렌(교정)", Provenance.MANUAL),
        row("Mikasa", "미카사 아커맨"),  # 기계 산출 — 이번 런 로스터 표기에 진다
        row("Levi", "리바이"),  # 이번 런에 없다 — 저장분이 채운다
        row("Ymir", None, withdrawn=True),
        # 어드민이 표기를 비운 수기 교정 — 「표기를 두지 않는다」는 판정이라 이번 산출도 정본이 못 된다.
        row("Titan", None, Provenance.MANUAL),
        row("Jujutsu Tech", "주술고전", person=False),
    ]
    fresh_person = [
        fresh("Eren", "이렌"),  # 수기 교정을 덮으면 안 된다
        fresh("Mikasa", "미카사 아커만"),
        fresh("Armin", "아르민"),
        fresh("Titan", "미스테리어스 타이탄"),
    ]
    cast_canon = {"Ymir": "유미르"}  # 철회 표면 — 되살리지 않는다

    display = _person_display_map(stored, fresh_person, cast_canon)

    assert display == {"Eren": "에렌(교정)", "Mikasa": "미카사 아커만", "Armin": "아르민", "Levi": "리바이"}


def test_node_closes_a_finished_season_with_a_reintegration_and_leaves_the_open_one_rolling() -> None:
    """뒤 시즌의 회차 요약이 있는 시즌은 완결 — 마지막 회차가 재통합으로 닫힌다. 진행 중인 마지막
    시즌은 종전대로 롤링이다(회차 축 없이 delta만으로 판정)."""
    repo = _repo()
    repo.deltas[42] = [
        make_delta("s1e1", block="episode-summary", text="S1E1.", n=1, season=1),
        make_delta("s1e2", block="episode-summary", text="S1E2.", n=2, season=1),
        make_delta("s2e1", block="episode-summary", text="S2E1.", n=3, season=2),
    ]
    llm = FakeSummaryLlm(
        roll_fn=lambda _prev, delta: delta, reintegrate_fn=" | ".join
    )
    node = _node(repo, summary_llm=llm)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    by_key = {
        (s.unit_id, s.boundary_n): s.text
        for s in repo.reading_summaries(42)
        if s.kind is SummaryKind.SEASON
    }
    assert by_key[("season:42:1", 2)] == "S1E1. | S1E2."
    assert by_key[("season:42:2", 3)] == "S2E1."


# ── 병합·분류·표기 규칙만 바뀐 재진입 ───────────────────────────────────
def test_node_rules_only_reentry_reuses_stored_llm_displays(monkeypatch) -> None:
    """병합·이름 분류·표기 규칙만 바뀌면 글로서리는 한 번 다시 돌되, LLM 표기는 저장분을 쓴다.

    같은 입력에도 표기가 뒤집히는 행(실측 `Marine` 해군↔해병)을 다시 부르면 무관한 뷰까지 재물질화된다.
    """
    from pipeline.process import glossary as glossary_mod

    repo = _repo()
    repo.entities[42] = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        make_entity("a:mikasa", "Mikasa", reveal_episode=1),
    ]
    llm = FakeGlossaryLlm(transliterations={"Mikasa": "미카사"})
    node = _node(repo, glossary_llm=llm)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    assert llm.transliterate_calls == ["Mikasa"]
    unit = node._unit(UnitKind.GLOSSARY, 42)
    assert node.exists(unit) is True

    monkeypatch.setattr(glossary_mod, "GLOSSARY_RULES_VERSION", "names-test-bump")

    assert node.exists(unit) is False  # 규칙 축이 바뀌었다 — 완결작도 한 번 다시 돈다
    node.run(unit, ctx)
    assert llm.transliterate_calls == ["Mikasa"]  # 모델을 다시 부르지 않았다
    mikasa = next(e for e in repo.glossary_entries(42) if e.entity_id == "a:mikasa")
    assert mikasa.display_ko == "미카사"
    assert node.exists(unit) is True


def test_node_manual_row_follows_the_person_axis_without_losing_its_display() -> None:
    """이름 분류가 집단 지칭을 인물 축에서 빼면 수기 교정 행도 따라간다(표기·출처는 그대로)."""
    from dataclasses import replace as dc_replace

    from registry.name_class import NAME_CLASS_GROUP

    repo = _repo()
    repo.entities[42] = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        make_entity("a:scouts", "Scout Regiment", reveal_episode=1),
    ]
    node = _node(repo)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    index = next(i for i, e in enumerate(repo.glossary) if e.entity_id == "a:scouts")
    repo.glossary[index] = dc_replace(
        repo.glossary[index], display_ko="조사병단", provenance=Provenance.MANUAL
    )
    repo.entities[42] = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        dc_replace(
            make_entity("a:scouts", "Scout Regiment", reveal_episode=1, is_person=False),
            name_class=NAME_CLASS_GROUP,
        ),
    ]

    node.run(node._unit(UnitKind.GLOSSARY, 42), ctx)

    scouts = next(e for e in repo.glossary_entries(42) if e.entity_id == "a:scouts")
    assert (scouts.is_person, scouts.display_ko, scouts.provenance) == (
        False,
        "조사병단",
        Provenance.MANUAL,
    )


def test_node_policy_does_not_hand_a_short_names_reveal_to_its_spoiler_full_name() -> None:
    """「Levi」가 4화에 불렸다고 「리바이 아커만」(출연 목록의 정체 별칭)이 4화에 공개된 것은 아니다."""
    from pipeline.cast import CastMember

    repo = _repo()
    repo.entities[42] = [
        make_entity("42:character:eren", "Eren", reveal_episode=1),
        make_entity("42:character:levi", "Levi", reveal_episode=4),
        make_entity("42:character:carla", "Carla", reveal_episode=1),
    ]
    repo.cast[42] = [
        CastMember("c:eren", "Eren Yeager", "MAIN"),
        CastMember("c:levi", "Levi", "MAIN", alt_spoiler_names=("Levi Ackerman",)),
        CastMember("c:carla", "Carla Yeager", "SUPPORTING"),
    ]
    source = FakeRosterSource(
        rosters={
            42: roster(
                RosterEntry(display_ko="에렌 예거", original_readings=("Eren Yeager",)),
                RosterEntry(display_ko="리바이 아커만", original_readings=("Levi Ackerman",)),
                RosterEntry(display_ko="카를라 예거", original_readings=("Carla Yeager",)),
            )
        }
    )
    node = ProcessNode(
        repository=repo, embedding_client=FakeEmbeddingClient(), glossary_llm=FakeGlossaryLlm(),
        summary_llm=FakeSummaryLlm(), roster_source=source, relevance=SharedRelevance(),
        process_config=_cfg(),
    )
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)

    displays = {e.entity_id: e.display_ko for e in repo.glossary_entries(42)}
    assert displays["42:character:levi"] == "리바이"
    rows = {r.name_key: r for r in repo.name_policy_rows(42)}
    assert rows["리바이 아커만"].reveal_start is None  # 근거 없음 — 가린다
    assert rows["카를라 예거"].reveal_start == 1  # 정체 별칭이 아닌 전체 이름은 그대로 잇는다


def _cast_roster_node(repo, entries, glossary_llm) -> ProcessNode:
    return ProcessNode(
        repository=repo,
        embedding_client=FakeEmbeddingClient(),
        glossary_llm=glossary_llm,
        summary_llm=FakeSummaryLlm(),
        roster_source=FakeRosterSource(rosters={42: roster(*entries)}),
        relevance=SharedRelevance(),
        process_config=_cfg(),
    )


def test_node_policy_opens_a_one_word_roster_name_at_its_first_name_shaped_prose_episode() -> None:
    """명단 「이그리트」{Igris}는 레지스트리에 짧은 이름이 없고 글로서리 연결도 비어 있다. 줄거리가 11화에
    「Knight Commander Igris the Bloodred」로 이름 꼴로 쓰므로 11화에 공개된다. 같은 줄거리에 이름만 나온
    「Levi」는 라틴 전체 이름(「Levi Ackerman」)을 함께 선언한 행이라 열지 않는다."""
    repo = InMemoryProcessRepository()
    repo.titles[42] = AnimeTitles(title_ko="나 혼자만 레벨업", title_ko_provenance="collected")
    repo.entities[42] = [
        make_entity("42:character:knight-commander-igris", "Knight Commander Igris the Bloodred",
                    reveal_episode=11)
    ]
    repo.deltas[42] = [make_delta("d1", block="episode-summary", text="A knight kneels.", n=11)]
    repo.facts[42] = []
    repo.prose[42] = [
        (4, "the scouts march past while Levi watches"),
        (11, "he summons the Knight Commander Igris the Bloodred, who kneels"),
    ]
    entries = (
        RosterEntry(display_ko="이그리트", original_readings=("Igris",)),
        RosterEntry(display_ko="리바이 아커만", original_readings=("Levi", "Levi Ackerman")),
    )
    node = _cast_roster_node(repo, entries, FakeGlossaryLlm())
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)

    rows = {r.name_key: r for r in repo.name_policy_rows(42)}
    assert (rows["이그리트"].reveal_start, rows["이그리트"].reveal_basis) == (11, "link")
    assert rows["리바이 아커만"].reveal_start is None


def test_node_promoted_alias_keeps_its_notation_and_leaves_the_full_roster_name_masked() -> None:
    """츠가이 「Dera」 — 게이트가 별칭 일치를 본명으로 올려 인물 행이 되지만, 표기는 애칭 자신의 음차
    「데라」이고 로스터 「타데라 류」와 잇지 않는다. 그래서 「타데라 류」 행은 데라의 1화를 물려받지 않고
    자막이 전체 이름을 부른 3화에 공개된다."""
    from pipeline.cast import CastMember

    repo = InMemoryProcessRepository()
    repo.titles[42] = AnimeTitles(title_ko="츠가이", title_ko_provenance="collected")
    repo.entities[42] = [make_entity("42:character:dera", "Dera", reveal_episode=1)]
    repo.deltas[42] = [
        make_delta("d1", block="episode-summary", text="Dera jokes.", n=1,
                   entity_ids=("42:character:dera",))
    ]
    repo.facts[42] = [make_derive_fact("Ryuu Tadera", 3)]
    repo.cast[42] = [
        CastMember("42:character:ryuu-tadera", "Ryuu Tadera", "SUPPORTING", ("Dera (デラ)",)),
        CastMember("42:character:ken-tadera", "Ken Tadera", "SUPPORTING"),
    ]
    entries = (
        RosterEntry(display_ko="타데라 류", original_readings=("Ryuu Tadera", "Tadera Ryuu")),
        RosterEntry(display_ko="타데라 켄", original_readings=("Ken Tadera", "Tadera Ken")),
    )
    llm = FakeGlossaryLlm(judgments={"Dera": "타데라 류"}, transliterations={"Dera": "데라"})
    node = _cast_roster_node(repo, entries, llm)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)

    dera = next(e for e in repo.glossary_entries(42) if e.entity_id == "42:character:dera")
    assert (dera.is_person, dera.display_ko, dera.roster_display_ko) == (True, "데라", None)
    rows = {r.name_key: r for r in repo.name_policy_rows(42)}
    assert rows["타데라 류"].reveal_start == 3
    assert rows["타데라 켄"].reveal_start is None


def test_node_policy_opens_an_all_caps_subtitle_name_at_its_first_exact_case_prose_episode() -> None:
    """사카모토 데이즈 ORDER — 자막 근거는 8화지만 줄거리가 5화에 「belonged to ORDER」로 단체를 불렀다.
    관사·장소 전치사 뒤라 한 낱말 이름 꼴 축은 놓치지만, 대소문자까지 같은 등장이라 5화에 공개된다.
    보통 낱말 「order」(3화)는 세지 않는다. 출처는 그대로 자막이다."""
    repo = InMemoryProcessRepository()
    repo.titles[42] = AnimeTitles(title_ko="사카모토 데이즈", title_ko_provenance="collected")
    repo.entities[42] = []
    repo.deltas[42] = [make_delta("d1", block="episode-summary", text="Taro runs a store.", n=5)]
    repo.facts[42] = [make_derive_fact("ORDER", 8)]
    repo.prose[42] = [
        (3, "Taro refuses the order from his old boss."),
        (5, "Taro once belonged to ORDER before he retired."),
    ]
    node = _cast_roster_node(repo, (), FakeGlossaryLlm())
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)

    row = next(r for r in repo.name_policy_rows(42) if r.name_key == "ORDER")
    assert (row.reveal_start, row.source, row.reveal_basis) == (5, NameSource.SUBTITLE, "link")


def test_node_policy_keeps_reveals_a_person_pinned_through_a_full_run() -> None:
    """운영자가 근거 열 manual로 고정한 공개 회차 — 명단 sentinel 행(레이븐)과 레지스트리 행(크세르크세스의
    멸망) 모두 공정 끝까지 돌아도 고정값이 남고, 출처는 그대로다."""
    repo = InMemoryProcessRepository()
    repo.titles[42] = AnimeTitles(title_ko="강철의 연금술사", title_ko_provenance="collected")
    xerxes_id = "42:battle:destruction-of-xerxes"
    repo.entities[42] = [make_entity(xerxes_id, "Destruction of Xerxes", reveal_episode=40)]
    repo.deltas[42] = [make_delta("d1", block="episode-summary", text="Ed visits the ruins.", n=18)]
    repo.facts[42] = []
    repo.policies = [
        NamePolicyRow(anime_id=42, name_key="레이븐", surface="레이븐", reveal_start=24,
                      source=NameSource.ROSTER, auto_activated=True, surfaces=("레이븐",),
                      reveal_basis="manual"),
        NamePolicyRow(anime_id=42, name_key=xerxes_id, surface="Destruction of Xerxes",
                      reveal_start=18, source=NameSource.REGISTRY, auto_activated=False,
                      surfaces=("Destruction of Xerxes",), reveal_basis="manual"),
    ]
    node = _cast_roster_node(repo, (RosterEntry(display_ko="레이븐"),), FakeGlossaryLlm())
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)

    rows = {r.name_key: r for r in repo.name_policy_rows(42)}
    assert (rows["레이븐"].reveal_start, rows["레이븐"].reveal_basis, rows["레이븐"].source) == (
        24, "manual", NameSource.ROSTER
    )
    xerxes = rows[xerxes_id]
    assert (xerxes.reveal_start, xerxes.reveal_basis, xerxes.source) == (18, "manual", NameSource.REGISTRY)


def test_node_policy_raises_an_alert_when_a_pinned_row_gains_a_surface() -> None:
    """고정 행의 표면이 바뀌면 경보 표식을 남긴다 — 늘어난 이름에도 고정 회차가 맞는지 사람이 다시 본다."""
    repo = InMemoryProcessRepository()
    repo.titles[42] = AnimeTitles(title_ko="원펀맨", title_ko_provenance="collected")
    repo.entities[42] = [
        make_entity("42:character:king", "King", reveal_episode=5),
        make_entity("42:character:king", "S-Class Rank 7", reveal_episode=5),
    ]
    repo.deltas[42] = [make_delta("d1", block="episode-summary", text="King appears.", n=5)]
    repo.facts[42] = []
    repo.policies = [
        NamePolicyRow(anime_id=42, name_key="42:character:king", surface="King", reveal_start=13,
                      source=NameSource.REGISTRY, auto_activated=False, surfaces=("King",),
                      reveal_basis="manual"),
    ]
    node = _cast_roster_node(repo, (), FakeGlossaryLlm())
    sink = CollectingAlertSink()
    ctx, spec = _ctx(sink)
    _run_all(node, ctx, spec)

    row = next(r for r in repo.name_policy_rows(42) if r.name_key == "42:character:king")
    assert (row.reveal_start, row.reveal_basis) == (13, "manual")  # 공개를 늦춘 고정 — 표면이 늘어도 선다
    assert any(m.subject == "process:name_policy-pin:42" and m.alerting for m in sink.markers)



def test_node_deferring_embedding_plans_none_and_verdict_does_not_count_it() -> None:
    """임베딩을 미루는 잡(OpenAI 키 없음)은 임베딩 단위가 없다.

    미커버를 격리로 세지 않아 명령 소화가 막히지 않는다.
    """
    repo = _repo()
    node = _node(repo)
    spec = make_spec(anime_id=42)
    observer = RunObserver.for_job(spec.job_id, CollectingAlertSink())
    config = config_snapshot(review_only=True, defer_embedding=True)
    ctx = NodeContext(job=spec, config=config, observer=observer)

    units = node.plan(spec, ctx.config)
    for unit in units:
        node.run(unit, ctx)
    verdict = node.verdict(spec)

    assert UnitKind.EMBED.value not in [u.coords["kind"] for u in units]
    assert repo.embedding_chunk_count(42) == 0
    assert verdict.detail["embedding_coverage_complete"] is False
    assert verdict.detail["embedding_deferred"] >= 1
    assert verdict.isolated_count == 0


def test_node_review_only_without_deferral_still_embeds() -> None:
    """검수 전용이어도 임베딩을 미루지 않으면 임베딩 단위가 돈다 — 사실 교정이 새 사실에 임베딩을 붙인다."""
    repo = _repo()
    node = _node(repo)
    spec = make_spec(anime_id=42)
    observer = RunObserver.for_job(spec.job_id, CollectingAlertSink())
    ctx = NodeContext(job=spec, config=config_snapshot(review_only=True), observer=observer)

    units = node.plan(spec, ctx.config)
    for unit in units:
        node.run(unit, ctx)

    assert UnitKind.EMBED.value in [u.coords["kind"] for u in units]
    assert repo.embedding_chunk_count(42) > 0
    assert "embedding_deferred" not in node.verdict(spec).detail


# ── 사실만 반영 잡(fact_apply) ────────────────────────────────────────
def _fact_apply_spec():
    from orchestration.job import EpisodeRange, JobType

    return make_spec(anime_id=42, job_type=JobType.FACT_APPLY, episode_range=EpisodeRange.empty())


@pytest.mark.parametrize(
    ("summary_needed", "kinds"),
    [
        (True, [UnitKind.SUMMARY.value, UnitKind.EMBED.value]),
        (False, [UnitKind.EMBED.value]),
        (None, [UnitKind.EMBED.value]),
    ],
    ids=["episode-summary-touched", "other-block-only", "hook-unwired"],
)
def test_node_fact_apply_plans_embedding_and_summary_only_when_episode_summary_changed(
    summary_needed, kinds
) -> None:
    node = _node(_repo())
    if summary_needed is not None:
        node.fact_summary_needed = lambda _anime: summary_needed

    units = node.plan(_fact_apply_spec(), config_snapshot())

    assert [u.coords["kind"] for u in units] == kinds


def test_node_fact_apply_without_summary_keeps_the_summary_input_hash() -> None:
    repo = _repo()
    node = _node(repo)
    ctx, spec = _ctx(CollectingAlertSink())
    _run_all(node, ctx, spec)
    hash_before = repo.summary_input_hash(42)
    repo.deltas[42] = [
        make_delta("d1b", block="character-graph", text="Eren is angry.", n=1, entity_ids=("a:eren",)),
        *repo.deltas[42][1:],
    ]
    fa_spec = _fact_apply_spec()
    fa_ctx = NodeContext(job=fa_spec, config=config_snapshot(), observer=ctx.observer)
    node.fact_summary_needed = lambda _anime: False

    for unit in node.plan(fa_spec, fa_ctx.config):
        node.run(unit, fa_ctx)

    assert repo.summary_input_hash(42) == hash_before
    assert "d1b" in repo.embedded_source_ids(42)


def test_node_fact_apply_verdict_blocks_when_any_embedding_is_missing() -> None:
    repo = _repo()
    node = _node(repo, embed_fail=frozenset({"Eren fights."}))
    ctx, _spec = _ctx(CollectingAlertSink())
    fa_spec = _fact_apply_spec()
    fa_ctx = NodeContext(job=fa_spec, config=config_snapshot(), observer=ctx.observer)

    for unit in node.plan(fa_spec, fa_ctx.config):
        node.run(unit, fa_ctx)
    verdict = node.verdict(fa_spec)

    assert verdict.character is TerminationCharacter.BLOCKING
    assert verdict.satisfied is False
    assert verdict.detail["embedding_uncovered"] == 1


def test_node_fact_apply_verdict_passes_when_every_target_is_embedded() -> None:
    repo = _repo()
    node = _node(repo)
    ctx, _spec = _ctx(CollectingAlertSink())
    fa_spec = _fact_apply_spec()
    fa_ctx = NodeContext(job=fa_spec, config=config_snapshot(), observer=ctx.observer)

    for unit in node.plan(fa_spec, fa_ctx.config):
        node.run(unit, fa_ctx)
    verdict = node.verdict(fa_spec)

    assert verdict.character is TerminationCharacter.BLOCKING
    assert verdict.satisfied is True
    assert verdict.isolated_count == 0
