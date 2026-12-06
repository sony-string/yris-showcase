"""병합 간선(`entity.merged_into`)을 읽는 쪽 — 사실·이름·게이트·가림이 같은 사람을 한 명으로 본다.

병합은 행을 지우지 않는 간선이고, 읽는 쪽이 대표 id로 풀어 읽는다. 여기서 지키는 것:
  - 사실 fold 키·payload 참조는 대표 id로 접히되 delta 단위 id는 저장 키 그대로(채점·임베딩이 묶여 있다).
  - 이름마다 제 공개 회차·제 한국어 표기 — 무리의 같은 이름만 한 회차로 맞춘다(본명 표시 행 우선).
  - 가면↔본명 무리는 병합되지 않는다.
  - 노드 이름은 출연 목록 본명에 가까운 표기를 고르고, 두 언어가 같은 이름을 고른다.
"""

from __future__ import annotations

from pipeline.cast import CastMember, build_cast_gate, person_disposition
from pipeline.extract.delta import DeltaFact, LineCitation
from pipeline.extract.store import InMemoryDeltaStore
from pipeline.extract.vocab import Block, DeltaKind, Lane
from pipeline.materialize.gates import masked_name_surfaces
from pipeline.materialize.models import LANG_EN, LANG_KO, AssetRow, EntityNameRow
from pipeline.materialize.resolve import Resolver
from pipeline.process.models import GlossaryEntry, MatchStage, NamePolicyRow, NameSource, Provenance
from pipeline.store_bridge import MaterializeRepositoryBridge, ProcessRepositoryBridge, ProcessTables
from pipeline.subtitle.store_memory import InMemorySubtitleStore
from registry.identity import EMPTY_IDENTITY, group_name_reveals, identity_from_edges
from registry.store import InMemoryRegistryStore

from tests.support.extract_builders import entity_name, entity_record

_ANIME = 42


def _cid(slug: str) -> str:
    return f"{_ANIME}:character:{slug}"


def _registry(*rows: tuple[str, str, int], isolated: frozenset[str] = frozenset(), **flags):
    registry = InMemoryRegistryStore()
    for slug, display, reveal in rows:
        entity_id = _cid(slug)
        if registry.get_entity(entity_id) is None:
            registry.upsert_entity(entity_record(entity_id, isolated=slug in isolated))
        registry.upsert_name(entity_name(entity_id, display, reveal, **flags.get(slug, {})))
    return registry


def _view_bridge(registry, *, process=None, delta_store=None, collect=None) -> MaterializeRepositoryBridge:
    from pipeline.collect.store import InMemoryCollectStore

    return MaterializeRepositoryBridge(
        delta_store=delta_store or InMemoryDeltaStore(),
        registry=registry,
        collect=collect or InMemoryCollectStore(),
        process=process or ProcessTables(),
        subtitle=InMemorySubtitleStore(),
        ordinals=lambda _a: list(range(1, 11)),
        blocks=(Block.CHARACTER_GRAPH, Block.ABILITY_TABLE),
    )


# ── 지도 ─────────────────────────────────────────────────────────────
def test_chains_resolve_to_the_final_root_and_cycles_stay_unmerged() -> None:
    identity = identity_from_edges({"a": "b", "b": "c", "x": "y", "y": "x"})

    assert identity.canonical("a") == "c"
    assert identity.canonical("b") == "c"
    assert identity.members("c") == ("c", "a", "b")
    # 순환은 잘못 접는 것보다 갈린 채 두는 편이 되돌리기 쉽다.
    assert identity.canonical("x") == "x"
    assert identity.broken == frozenset({"x", "y"})


def test_payload_refs_fold_to_the_root_without_touching_the_original() -> None:
    identity = identity_from_edges({_cid("colt"): _cid("colt-grice")})
    payload = {"characters": [{"entityId": _cid("colt"), "relations": [{"characterEntityId": _cid("colt")}]}]}

    folded = identity.canonical_payload(payload)

    assert folded["characters"][0]["entityId"] == _cid("colt-grice")
    assert folded["characters"][0]["relations"][0]["characterEntityId"] == _cid("colt-grice")
    assert payload["characters"][0]["entityId"] == _cid("colt")  # 원본 불변
    assert EMPTY_IDENTITY.canonical_payload(payload) is payload


# ── 같은 이름의 공개 회차 ────────────────────────────────────────────
def test_an_isolated_duplicate_never_pulls_a_real_name_reveal_earlier() -> None:
    """격리분이 본명과 같은 표시명을 들고 병합돼도 본명 행의 회차가 이긴다(정체 공개를 앞당기지 않는다)."""
    registry = _registry(
        ("real", "TrueName", 20),
        ("iso-t", "TrueName", 5),
        isolated=frozenset({"iso-t"}),
        real={"is_real_name": True, "mask_of": _cid("mask")},
    )
    assert registry.set_redirect(_cid("iso-t"), _cid("real"), origin="reconcile_iso")

    rows = _view_bridge(registry).entity_names(_ANIME, LANG_EN)

    assert {row.reveal_episode for row in rows if row.surface == "TrueName"} == {20}


def test_the_same_name_on_a_later_member_row_is_revealed_with_the_stamped_row() -> None:
    """실측(그리샤): 같은 「Grisha Yeager」가 1화 행과 48화 행으로 갈려 1~47화 본문 전부 [???]였다."""
    registry = _registry(
        ("dr-jaeger", "Grisha Yeager", 1),
        ("grisha-jaeger", "Grisha Jaeger", 3),
        ("grisha-yeager", "Grisha Yeager", 48),
        **{"dr-jaeger": {"is_real_name": True}},
    )
    for source in ("grisha-jaeger", "grisha-yeager"):
        assert registry.set_redirect(_cid(source), _cid("dr-jaeger"), origin="reconcile_cast")

    overrides = group_name_reveals(registry.all_names(_ANIME), registry.identity(_ANIME))

    assert overrides == {(_cid("grisha-yeager"), "Grisha Yeager"): 1}
    names = ProcessRepositoryBridge(
        tables=ProcessTables(), registry=registry, delta_store=InMemoryDeltaStore(),
        collect=None, subtitle=None, ordinals=lambda _a: [], blocks=(),
    ).entity_names(_ANIME)
    by_owner = {(n.entity_id, n.surface_en): n for n in names}
    assert by_owner[(_cid("grisha-yeager"), "Grisha Yeager")].reveal_episode == 1
    assert {n.person_id for n in names} == {_cid("dr-jaeger")}


def _grisha_registry():
    registry = _registry(
        ("dr-jaeger", "Grisha Yeager", 1),
        ("grisha-jaeger", "Grisha Jaeger", 3),
        ("grisha-yeager", "Grisha Yeager", 48),
        **{"dr-jaeger": {"is_real_name": True}},
    )
    for source in ("grisha-jaeger", "grisha-yeager"):
        assert registry.set_redirect(_cid(source), _cid("dr-jaeger"), origin="reconcile_cast")
    return registry


_YEAGER_JAEGER = {"yeager": frozenset({"jaeger"}), "jaeger": frozenset({"yeager"})}


def test_a_spelling_the_cast_attests_shares_the_reveal_of_the_same_name() -> None:
    """위키 철자 「Grisha Jaeger」(3화)와 목록 철자 「Grisha Yeager」(1화)는 같은 이름이다 — 두 행의
    한국어 표기가 같은 「그리샤 예거」라, 늦은 행이 따로 읽히면 1~2화 한국어 뷰의 그리샤가 가려졌다(실측)."""
    registry = _grisha_registry()

    overrides = group_name_reveals(
        registry.all_names(_ANIME), registry.identity(_ANIME), equivalents=_YEAGER_JAEGER
    )

    assert overrides == {
        (_cid("grisha-jaeger"), "Grisha Jaeger"): 1,
        (_cid("grisha-yeager"), "Grisha Yeager"): 1,
    }


def test_spelling_pairs_join_through_a_shared_spelling() -> None:
    # 목록 증언 쌍은 닫혀 있지 않다(실측 진격거: yeager≡jaeger·yeager≡jager, jaeger≡jager 없음) —
    # 셋 중 어느 철자로 등재돼도 같은 이름으로 모인다.
    registry = _registry(("a", "Eren Jaeger", 1), ("b", "Eren Jager", 5), **{"a": {"is_real_name": True}})
    assert registry.set_redirect(_cid("b"), _cid("a"), origin="admin")
    equivalents = {
        "yeager": frozenset({"jaeger", "jager"}),
        "jaeger": frozenset({"yeager"}),
        "jager": frozenset({"yeager"}),
    }

    assert group_name_reveals(
        registry.all_names(_ANIME), registry.identity(_ANIME), equivalents=equivalents
    ) == {(_cid("b"), "Eren Jager"): 1}


def test_a_different_name_is_not_joined_by_a_spelling_pair() -> None:
    # 철자 쌍은 토큰 수가 같은 이름의 자리별 차이만 잇는다 — 늦게 공개되는 성(「Kenny Ackermann」)은
    # 먼저 공개된 별칭(「Kenny the Ripper」)의 회차를 받지 않는다.
    registry = _registry(
        ("kenny-the-ripper", "Kenny the Ripper", 38),
        ("kenny-ackermann", "Kenny Ackermann", 40),
        **{"kenny-the-ripper": {"is_real_name": True}},
    )
    assert registry.set_redirect(_cid("kenny-ackermann"), _cid("kenny-the-ripper"), origin="admin")
    equivalents = {"ackermann": frozenset({"ackerman"}), "ackerman": frozenset({"ackermann"})}

    assert group_name_reveals(
        registry.all_names(_ANIME), registry.identity(_ANIME), equivalents=equivalents
    ) == {}


def test_both_bridges_read_the_cast_spelling_pairs_so_policy_and_names_agree() -> None:
    """정책 행(process 이름 행)과 물질화 이름 행이 같은 철자 쌍을 봐야 한다 — 한쪽만 알면 가림 표면과
    표시 이름의 공개 회차가 갈린다. 쌍의 출처는 출연 목록(에렌의 별칭 「Eren Jaeger」)이다."""
    from adapters.base import Provenance as CollectProvenance
    from pipeline.collect.assets import CharacterCast
    from pipeline.collect.store import InMemoryCollectStore

    collect = InMemoryCollectStore()
    collect.put_character_cast(
        _ANIME,
        CharacterCast(
            entity_ref="c:eren", name_full="Eren Yeager", name_native=None, role="MAIN",
            alt_names=("Eren Jaeger",), alt_spoiler_names=(),
            provenance=CollectProvenance(source="anilist", revision="r1"),
        ),
    )
    registry = _grisha_registry()
    process_names = ProcessRepositoryBridge(
        tables=ProcessTables(), registry=registry, delta_store=InMemoryDeltaStore(),
        collect=collect, subtitle=None, ordinals=lambda _a: [], blocks=(),
    ).entity_names(_ANIME)
    view_names = _view_bridge(registry, collect=collect).entity_names(_ANIME, LANG_EN)

    jaeger = _cid("grisha-jaeger")
    assert {n.reveal_episode for n in process_names if n.entity_id == jaeger} == {1}
    assert {n.reveal_episode for n in view_names if n.name_key == jaeger} == {1}


def test_a_korean_notation_shared_with_a_revealed_spelling_is_not_masked() -> None:
    # 공개 회차가 맞춰지면 두 행의 한국어 표기가 1화부터 함께 풀린다(가림 표면 계산 쪽 확인).
    policy = [
        NamePolicyRow(anime_id=_ANIME, name_key=_cid("dr-jaeger"), surface="Grisha Yeager",
                      reveal_start=1, source=NameSource.REGISTRY),
        NamePolicyRow(anime_id=_ANIME, name_key=_cid("grisha-jaeger"), surface="Grisha Jaeger",
                      reveal_start=1, source=NameSource.REGISTRY),
    ]
    names = [
        EntityNameRow(entity_id=_cid("dr-jaeger"), anime_id=_ANIME, lang=LANG_KO,
                      surface="그리샤 예거", reveal_episode=1, surface_en="Grisha Yeager"),
        EntityNameRow(entity_id=_cid("dr-jaeger"), anime_id=_ANIME, lang=LANG_KO,
                      surface="그리샤 예거", reveal_episode=1, name_key=_cid("grisha-jaeger"),
                      surface_en="Grisha Jaeger"),
    ]

    assert "그리샤 예거" not in set(masked_name_surfaces(policy, 1, entity_names=names).prose)


def test_unstamped_confident_duplicates_take_the_earliest_and_isolated_only_take_the_latest() -> None:
    confident = _registry(("a", "Colt", 60), ("b", "Colt", 64))
    confident.set_redirect(_cid("b"), _cid("a"), origin="admin")
    isolated = _registry(
        ("iso:x", "Pieck", 60), ("iso:y", "Pieck", 55), isolated=frozenset({"iso:x", "iso:y"})
    )
    isolated.set_redirect(_cid("iso:y"), _cid("iso:x"), origin="admin")

    assert group_name_reveals(confident.all_names(_ANIME), confident.identity(_ANIME)) == {
        (_cid("b"), "Colt"): 60
    }
    assert group_name_reveals(isolated.all_names(_ANIME), isolated.identity(_ANIME)) == {
        (_cid("iso:y"), "Pieck"): 60
    }


# ── 저장소 간선 규칙 ─────────────────────────────────────────────────
def test_the_store_refuses_locked_rows_cycles_other_kinds_and_mask_pairs() -> None:
    registry = _registry(("colt", "Colt", 60), ("colt-grice", "Colt Grice", 61), ("falco", "Falco", 60))
    registry.upsert_entity(entity_record(f"{_ANIME}:ability:armor", kind="ability"))
    registry.upsert_entity(entity_record(_cid("female-titan")))
    registry.upsert_entity(entity_record(_cid("annie")))
    registry.upsert_name(
        entity_name(_cid("annie"), "Annie Leonhart", 24, is_real_name=True, mask_of=_cid("female-titan"))
    )
    registry.locked.add(_cid("falco"))

    assert registry.set_redirect(_cid("colt-grice"), _cid("colt"), origin="reconcile_cast")
    assert not registry.set_redirect(_cid("colt"), _cid("colt-grice"), origin="admin")  # 순환
    assert not registry.set_redirect(_cid("falco"), _cid("colt"), origin="reconcile_cast")  # 잠금
    assert not registry.set_redirect(f"{_ANIME}:ability:armor", _cid("colt"), origin="admin")
    assert not registry.set_redirect(_cid("female-titan"), _cid("annie"), origin="admin")  # 가면↔본명


# ── 사실 읽기 ────────────────────────────────────────────────────────
def test_facts_fold_on_the_root_but_keep_the_stored_key_for_ids_and_card_marks() -> None:
    registry = _registry(("colt", "Colt", 60), ("colt-grice", "Colt Grice", 61))
    registry.set_redirect(_cid("colt-grice"), _cid("colt"), origin="reconcile_cast")
    store = InMemoryDeltaStore()
    store.append_version(
        anime_id=_ANIME,
        episode_ordinal=5,
        block=Block.CHARACTER_GRAPH,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[
            DeltaFact(
                block=Block.CHARACTER_GRAPH,
                kind=DeltaKind.NEW,
                fold_key=_cid("colt-grice"),
                payload={"characters": [{"entityId": _cid("colt-grice"), "relations": []}]},
                citations=(LineCitation(1),),
            )
        ],
    )

    record = _view_bridge(registry, delta_store=store).active_deltas(_ANIME, Block.CHARACTER_GRAPH.value)[0]

    assert record.fold_key == _cid("colt")
    assert record.raw_fold_key == _cid("colt-grice")
    assert f":{_cid('colt-grice')}:" in record.delta_id  # 채점·임베딩이 묶인 저장 키 그대로
    assert record.payload["characters"][0]["entityId"] == _cid("colt")
    assert set(record.entity_ids) == {_cid("colt"), _cid("colt-grice")}
    assert _cid("colt-grice") in record.text  # 요약 모델에 보이는 본문은 저장 그대로


def test_usage_marks_of_members_merge_onto_the_root() -> None:
    registry = _registry(("colt", "Colt", 60), ("colt-grice", "Colt Grice", 61))
    registry.set_redirect(_cid("colt-grice"), _cid("colt"), origin="reconcile_cast")
    store = InMemoryDeltaStore()
    store.record_usage_marks(_ANIME, 62, Block.ABILITY_TABLE, [_cid("colt")])
    store.record_usage_marks(_ANIME, 63, Block.ABILITY_TABLE, [_cid("colt-grice")])

    marks = _view_bridge(registry, delta_store=store).usage_marks(_ANIME, Block.ABILITY_TABLE.value)

    assert marks == {_cid("colt"): (62, 63)}


# ── 이름 행·표기 ─────────────────────────────────────────────────────
def test_each_name_keeps_its_own_korean_display_under_the_root_id() -> None:
    registry = _registry(("colt", "Colt", 60), ("colt-grice", "Colt Grice", 61))
    registry.set_redirect(_cid("colt-grice"), _cid("colt"), origin="reconcile_cast")
    tables = ProcessTables()
    for slug, surface, ko in (("colt", "Colt", "콜트"), ("colt-grice", "Colt Grice", "콜트 그라이스")):
        tables.write_glossary_entry(
            GlossaryEntry(
                entity_id=_cid(slug), anime_id=_ANIME, surface_en=surface, is_person=True,
                provenance=Provenance.EXACT_MATCH, match_stage=MatchStage.EXACT_KEY,
                exposure_count=1, display_ko=ko,
            )
        )

    rows = _view_bridge(registry, process=tables).entity_names(_ANIME, LANG_KO)

    assert {(r.entity_id, r.name_key, r.surface) for r in rows} == {
        (_cid("colt"), _cid("colt"), "콜트"),
        (_cid("colt"), _cid("colt-grice"), "콜트 그라이스"),
    }


def _names(lang: str, rows) -> list[EntityNameRow]:
    return [
        EntityNameRow(
            entity_id=_cid("dr-jaeger"), anime_id=_ANIME, lang=lang, surface=surface,
            reveal_episode=reveal, name_key=_cid(owner), surface_en=en,
        )
        for owner, en, surface, reveal in rows
    ]


def test_the_node_name_follows_the_cast_spelling_in_both_languages() -> None:
    """철자 변형 무리는 「늦게 공개된 쪽」 규칙이면 회차마다 철자가 뒤집힌다 — 출연 목록 본명 쪽을 고른다."""
    member = CastMember("c:grisha", "Grisha Yeager", "SUPPORTING", ("Grisha Jaeger",))
    gate = build_cast_gate(
        [member], {_cid("dr-jaeger"): ["Grisha Yeager", "Grisha Jaeger"]}, min_match_ratio=0.0
    )
    en = _names(LANG_EN, [("dr-jaeger", "Grisha Yeager", "Grisha Yeager", 1),
                          ("grisha-jaeger", "Grisha Jaeger", "Grisha Jaeger", 3)])
    ko = _names(LANG_KO, [("dr-jaeger", "Grisha Yeager", "그리샤 예거", 1),
                          ("grisha-jaeger", "Grisha Jaeger", "그리샤 예게르", 3)])

    for boundary in (3, 40):
        assert Resolver(boundary_n=boundary, lang=LANG_EN, names=en, cast_gate=gate).resolve(
            _cid("dr-jaeger")
        ).display_name == "Grisha Yeager"
        assert Resolver(boundary_n=boundary, lang=LANG_KO, names=ko, cast_gate=gate).resolve(
            _cid("dr-jaeger")
        ).display_name == "그리샤 예거"


def test_a_later_full_name_takes_over_once_revealed_and_never_before() -> None:
    member = CastMember("c:kenny", "Kenny Ackerman", "SUPPORTING")
    gate = build_cast_gate([member], {_cid("kenny-the-ripper"): ["Kenny the Ripper", "Kenny Ackermann"]},
                           min_match_ratio=0.0)
    rows = [
        EntityNameRow(entity_id=_cid("kenny-the-ripper"), anime_id=_ANIME, lang=LANG_EN,
                      surface="Kenny the Ripper", reveal_episode=38),
        EntityNameRow(entity_id=_cid("kenny-the-ripper"), anime_id=_ANIME, lang=LANG_EN,
                      surface="Kenny Ackermann", reveal_episode=40, name_key=_cid("kenny-ackermann")),
    ]

    def name_at(n: int) -> str:
        return Resolver(boundary_n=n, lang=LANG_EN, names=rows, cast_gate=gate).resolve(
            _cid("kenny-the-ripper")
        ).display_name

    assert name_at(38) == "Kenny the Ripper"
    assert name_at(39) == "Kenny the Ripper"
    assert name_at(40) == "Kenny Ackermann"


def test_the_portrait_waits_for_a_name_that_carries_the_real_name_token() -> None:
    """무리에 이름 토큰을 공유하지 않는 지칭이 섞여 있으면 그 이른 회차에 얼굴이 붙어 정체가 앞서 드러난다."""
    member = CastMember("c:zeke", "Zeke", "MAIN")
    gate = build_cast_gate([member], {_cid("zeke"): ["Zeke", "Monkey"]}, min_match_ratio=0.0)
    rows = [
        EntityNameRow(entity_id=_cid("zeke"), anime_id=_ANIME, lang=LANG_EN, surface="Monkey",
                      reveal_episode=26, name_key=_cid("monkey")),
        EntityNameRow(entity_id=_cid("zeke"), anime_id=_ANIME, lang=LANG_EN, surface="Zeke",
                      reveal_episode=52),
    ]
    assets = [AssetRow(entity_id="c:zeke", anime_id=_ANIME, s3_key="zeke.png")]

    def image_at(n: int) -> str | None:
        return Resolver(boundary_n=n, lang=LANG_EN, names=rows, assets=assets, cast_gate=gate).resolve(
            _cid("zeke")
        ).image_key

    assert image_at(30) is None
    assert image_at(52) == "zeke.png"


def test_masking_follows_each_name_row_not_the_root() -> None:
    """무리의 늦은 이름(「Kenny Ackermann」 40화)은 제 회차까지 가리고, 먼저 공개된 이름은 가리지 않는다."""
    policy = [
        NamePolicyRow(anime_id=_ANIME, name_key=_cid("kenny-the-ripper"), surface="Kenny the Ripper",
                      reveal_start=38, source=NameSource.REGISTRY),
        NamePolicyRow(anime_id=_ANIME, name_key=_cid("kenny-ackermann"), surface="Kenny Ackermann",
                      reveal_start=40, source=NameSource.REGISTRY),
    ]
    names = [
        EntityNameRow(entity_id=_cid("kenny-the-ripper"), anime_id=_ANIME, lang=LANG_KO,
                      surface="리퍼 케니", reveal_episode=38, surface_en="Kenny the Ripper"),
        EntityNameRow(entity_id=_cid("kenny-the-ripper"), anime_id=_ANIME, lang=LANG_KO,
                      surface="케니 아커만", reveal_episode=40, name_key=_cid("kenny-ackermann"),
                      surface_en="Kenny Ackermann"),
    ]

    masked = set(masked_name_surfaces(policy, 39, entity_names=names).prose)

    assert "케니 아커만" in masked
    assert "Kenny Ackermann" in masked
    assert "리퍼 케니" not in masked
    assert not set(masked_name_surfaces(policy, 40, entity_names=names).prose)


# ── 출연 게이트 ──────────────────────────────────────────────────────
def test_the_gate_answers_member_ids_through_the_root_and_drops_non_persons() -> None:
    members = [CastMember("c:colt", "Colt Grice", "SUPPORTING")]
    gate = build_cast_gate(
        members,
        {_cid("colt"): ["Colt", "Colt Grice"], _cid("eren"): ["Eren"]},
        min_match_ratio=0.0,
        redirects={_cid("colt-grice"): _cid("colt")},
        non_persons={_cid("scout-regiment")},
    )

    assert person_disposition(_cid("colt-grice"), gate) == "person"
    assert gate.match_of(_cid("colt-grice")).member.entity_ref == "c:colt"
    assert gate.allows(_cid("scout-regiment")) is False
    assert gate.unmatched([_cid("scout-regiment"), _cid("eren"), _cid("colt-grice")]) == (_cid("eren"),)


def test_a_second_name_left_on_one_entity_borrows_the_korean_form_only_if_it_is_not_later() -> None:
    """옛 병합이 한 엔티티에 두 이름을 남긴 경우 — 등재 이름이 먼저(또는 같이) 공개됐으면 그 표기를 빌린다."""
    registry = _registry(("dr-jaeger", "Dr. Jaeger", 1), ("dr-jaeger", "Grisha Yeager", 3))
    tables = ProcessTables()
    tables.write_glossary_entry(
        GlossaryEntry(
            entity_id=_cid("dr-jaeger"), anime_id=_ANIME, surface_en="Dr. Jaeger", is_person=True,
            provenance=Provenance.EXACT_MATCH, match_stage=MatchStage.EXACT_KEY,
            exposure_count=1, display_ko="그리샤 예거",
        )
    )
    late = _registry(("x", "Christa Lenz", 3), ("x", "Historia Reiss", 38))
    late_tables = ProcessTables()
    late_tables.write_glossary_entry(
        GlossaryEntry(
            entity_id=_cid("x"), anime_id=_ANIME, surface_en="Historia Reiss", is_person=True,
            provenance=Provenance.EXACT_MATCH, match_stage=MatchStage.EXACT_KEY,
            exposure_count=1, display_ko="히스토리아 레이스",
        )
    )

    rows = {
        r.surface_en: r.surface
        for r in _view_bridge(registry, process=tables).entity_names(_ANIME, LANG_KO)
    }
    late_rows = {
        r.surface_en: r.surface
        for r in _view_bridge(late, process=late_tables).entity_names(_ANIME, LANG_KO)
    }

    assert rows == {"Dr. Jaeger": "그리샤 예거", "Grisha Yeager": "그리샤 예거"}
    # 늦게 공개되는 이름의 표기는 이른 이름에 빌려주지 않는다.
    assert late_rows == {"Christa Lenz": "Christa Lenz", "Historia Reiss": "히스토리아 레이스"}


def test_a_reopened_battle_card_keeps_its_suffix_on_the_stored_key() -> None:
    from dataclasses import replace

    from pipeline.materialize.models import DeltaRecord
    from pipeline.materialize.node import _card_key

    record = DeltaRecord(
        delta_id="d", anime_id=_ANIME, block="battle-record", max_episode_touched=5,
        fold_key=f"{_ANIME}:battle:siege", raw_fold_key=f"{_ANIME}:battle:siege",
    )

    assert _card_key(record) == f"{_ANIME}:battle:siege"
    assert _card_key(replace(record, fold_key=f"{_ANIME}:battle:siege#2")) == f"{_ANIME}:battle:siege#2"
    merged = replace(record, fold_key=_cid("colt"), raw_fold_key=_cid("colt-grice"))
    assert _card_key(merged) == _cid("colt-grice")
