"""이름 노출 정책의 묶음 키·줄 역할 — 같은 인물의 여러 줄을 한 묶음으로 잇는 계산과 그 값의 수명.

묶음 키는 어드민 공개 회차 탭이 줄을 모아 보이고 함께 잠그는 키다. 정책 변경 판정·입력 지문 밖이라 채워지는
것만으로 뷰를 다시 만들지 않는다.
"""

from __future__ import annotations

from dataclasses import replace

from observability.trace import CollectingAlertSink, RunObserver
from orchestration.nodes import NodeContext
from pipeline.materialize.relevance import SharedRelevance
from pipeline.process.models import (
    EntityName,
    GlossaryEntry,
    MatchStage,
    NamePolicyRow,
    NameSource,
    Provenance,
    UnitKind,
)
from pipeline.process.name_policy import (
    BASIS_MANUAL,
    RosterName,
    build_policy,
    merge_with_stored,
)
from pipeline.process.node import ProcessNode, _policy_identity
from pipeline.process.ports import RosterEntry
from pipeline.store_bridge import ProcessRepositoryBridge

from tests.pipeline.process.test_node import _cfg, _repo
from tests.support.builders import config_snapshot, make_spec
from tests.support.process_builders import (
    FakeEmbeddingClient,
    FakeGlossaryLlm,
    FakeRosterSource,
    FakeSummaryLlm,
    make_derive_fact,
    make_entity,
    roster,
)


def _rows(**kwargs) -> dict[str, NamePolicyRow]:
    kwargs.setdefault("derive_facts", [])
    return {row.name_key: row for row in build_policy(42, **kwargs)}


def test_registry_rows_of_a_merged_person_share_the_representative_key() -> None:
    """병합 원천 엔티티 「Eren Jaeger」의 줄도 대표 id로 묶인다(케이스 1)."""
    entities = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        EntityName(
            entity_id="a:eren-jaeger",
            anime_id=42,
            surface_en="Eren Jaeger",
            reveal_episode=3,
            canonical_id="a:eren",
        ),
    ]

    rows = _rows(entity_names=entities)

    assert {key: (row.group_key, row.name_role) for key, row in rows.items()} == {
        "a:eren": ("a:eren", "registry"),
        "a:eren-jaeger": ("a:eren", "registry"),
    }


def test_roster_display_and_alias_rows_follow_the_glossary_matched_entity() -> None:
    """글로서리가 이은 로스터 표시명과 그 별칭 줄은 그 인물의 묶음이다 — 별칭 출처가 자막이어도 역할은
    별칭(케이스 2)."""
    rows = _rows(
        entity_names=[make_entity("a:eren", "Eren", reveal_episode=1)],
        derive_facts=[make_derive_fact("진격의 거인", 4)],
        roster_names=[RosterName(display="에렌 예거", aliases=("진격의 거인",), entity_key="a:eren")],
    )

    display, alias = rows["에렌 예거"], rows["진격의 거인"]
    assert (display.group_key, display.name_role) == ("a:eren", "roster")
    assert (alias.group_key, alias.name_role, alias.source) == ("a:eren", "alias", NameSource.SUBTITLE)


def test_roster_display_matched_only_by_a_spelling_variant_joins_the_registry_group() -> None:
    """위키 로스터 철자 「Miche Zacharius」 ↔ 레지스트리 「Mike Zacharias」 — 같은 묶음(케이스 3)."""
    rows = _rows(
        entity_names=[make_entity("a:mike", "Mike Zacharias", reveal_episode=5)],
        roster_names=[RosterName(display="미케 자카리아스", surfaces=("Miche Zacharius",))],
    )

    assert rows["미케 자카리아스"].group_key == "a:mike"
    assert rows["미케 자카리아스"].reveal_start == 5


def test_a_spelling_variant_groups_with_an_entity_that_has_no_reveal_episode() -> None:
    """회차가 정해지지 않은 레지스트리 인물도 철자 변형으로 묶인다 — 공개 회차는 그대로(케이스 3)."""
    rows = _rows(
        entity_names=[make_entity("a:mike", "Mike Zacharias", reveal_episode=None)],
        roster_names=[RosterName(display="미케 자카리아스", surfaces=("Miche Zacharius",))],
    )

    assert rows["미케 자카리아스"].group_key == "a:mike"
    assert rows["미케 자카리아스"].reveal_start is None


def test_rows_without_a_linked_entity_keep_their_own_name_key() -> None:
    """자막 전용 이름·대응 없는 로스터 이름은 자기 이름 키다(케이스 4)."""
    rows = _rows(
        entity_names=[make_entity("a:eren", "Eren", reveal_episode=1)],
        derive_facts=[make_derive_fact("Zolo", 2)],
        roster_names=[RosterName(display="아무개")],
    )

    assert (rows["Zolo"].group_key, rows["Zolo"].name_role) == ("Zolo", "subtitle")
    assert (rows["아무개"].group_key, rows["아무개"].name_role) == ("아무개", "roster")


def test_an_entity_without_a_reveal_episode_still_groups_its_roster_row() -> None:
    """회차가 없는 엔티티도 묶음 재료다 — 공개 회차는 끝까지 가림 그대로(케이스 5)."""
    rows = _rows(
        entity_names=[make_entity("a:ymir", "Ymir", reveal_episode=None)],
        roster_names=[RosterName(display="유미르", surfaces=("Ymir",))],
    )

    assert rows["유미르"].group_key == "a:ymir"
    assert rows["유미르"].reveal_start is None


def test_a_roster_row_matching_only_a_term_surface_keeps_its_own_key() -> None:
    """용어는 묶음 대상이 아니다 — 용어 영어 표면과 같은 로스터 표기는 공개 근거만 얻는다(케이스 6)."""
    rows = _rows(
        entity_names=[],
        roster_names=[RosterName(display="갑옷 거인", surfaces=("Armored Titan",))],
        term_reveals={"Armored Titan": 3},
    )

    assert rows["갑옷 거인"].group_key == "갑옷 거인"
    assert rows["갑옷 거인"].reveal_start == 3


def test_group_key_and_role_are_outside_the_policy_change_judgment() -> None:
    """두 값만 다른 줄은 정책 변경이 아니다 — 알림도 재물질화도 없다(케이스 7)."""
    previous = NamePolicyRow(
        anime_id=42, name_key="a:eren", surface="Eren", reveal_start=1, source=NameSource.REGISTRY
    )
    filled = replace(previous, group_key="a:eren", name_role="registry")

    assert ProcessRepositoryBridge._name_policy_changed(previous, filled) is False
    assert _policy_identity(previous) != _policy_identity(filled)  # 완결도 비교에는 든다(한 번 채운다)


def test_first_job_after_deploy_fills_the_keys_and_the_second_job_skips() -> None:
    """배포 뒤 첫 잡이 두 값을 채우고(재진입), 다음 잡은 완결로 건너뛴다(케이스 7)."""
    repo = _repo()
    node = ProcessNode(
        repository=repo,
        embedding_client=FakeEmbeddingClient(),
        glossary_llm=FakeGlossaryLlm(),
        summary_llm=FakeSummaryLlm(),
        roster_source=FakeRosterSource(rosters={42: roster(RosterEntry(display_ko="에렌"))}),
        relevance=SharedRelevance(),
        process_config=_cfg(),
    )
    sink = CollectingAlertSink()
    spec = make_spec(anime_id=42)
    ctx = NodeContext(job=spec, config=config_snapshot(), observer=RunObserver.for_job(spec.job_id, sink))
    for unit in node.plan(spec, ctx.config):
        node.run(unit, ctx)
    # 배포 전 저장분 모양 — 두 값이 비어 있다.
    repo.policies = [replace(row, group_key=None, name_role=None) for row in repo.policies]
    unit = node._unit(UnitKind.NAME_POLICY, 42)

    assert node.exists(unit) is False
    node.run(unit, ctx)

    rows = {row.name_key: row for row in repo.name_policy_rows(42)}
    assert (rows["a:eren"].group_key, rows["에렌"].group_key) == ("a:eren", "a:eren")
    assert node.exists(unit) is True


def test_a_reveal_none_entity_matched_by_the_glossary_groups_the_roster_row() -> None:
    """글로서리 대조는 등장 회차가 없는 엔티티도 묶음 재료로 남긴다(케이스 5 — 노드의 대조 경로)."""
    repo = _repo()
    repo.entities[42] = [make_entity("a:eren", "Eren", reveal_episode=None)]
    repo.glossary = [
        GlossaryEntry(
            entity_id="a:eren",
            anime_id=42,
            surface_en="Eren",
            is_person=True,
            provenance=Provenance.EXACT_MATCH,
            match_stage=MatchStage.EXACT_KEY,
            exposure_count=1,
            display_ko="에렌",
            roster_display_ko="에렌 예거",
        )
    ]
    node = ProcessNode(
        repository=repo,
        embedding_client=FakeEmbeddingClient(),
        glossary_llm=FakeGlossaryLlm(),
        summary_llm=FakeSummaryLlm(),
        roster_source=FakeRosterSource(rosters={42: roster(RosterEntry(display_ko="에렌 예거"))}),
        relevance=SharedRelevance(),
        process_config=_cfg(),
    )

    rows = {row.name_key: row for row in node._policy_rows(42)}

    assert rows["에렌 예거"].group_key == "a:eren"
    assert rows["에렌 예거"].reveal_start is None


def test_a_pinned_row_keeps_its_reveal_and_takes_this_runs_group_key() -> None:
    """고정 줄의 공개 회차·근거는 지켜지고 묶음 키·역할은 이번 계산 값이다(케이스 8)."""
    fresh = build_policy(
        42,
        entity_names=[make_entity("a:eren", "Eren", reveal_episode=1)],
        derive_facts=[],
        roster_names=[RosterName(display="에렌", entity_key="a:eren")],
    )
    stored_roster = next(row for row in fresh if row.name_key == "에렌")
    pinned = replace(stored_roster, reveal_start=7, reveal_basis=BASIS_MANUAL, group_key=None, name_role=None)

    merged = {row.name_key: row for row in merge_with_stored(fresh, [pinned])}

    row = merged["에렌"]
    assert (row.reveal_start, row.reveal_basis) == (7, BASIS_MANUAL)
    assert (row.group_key, row.name_role) == ("a:eren", "roster")
