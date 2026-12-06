"""글로서리 인물 등재 × 출연 게이트 — 무매칭 등재 유지·호칭 약어 stopword·주제어 라벨 비실증.

실측(진격의 거인 1~37화 프로드 런): 1화 위키가 「Dr. Jaeger」라고만 불러 그 이름으로 민팅된 그리샤와,
위키·AniList 철자가 다른 미카사·베르톨트 등 확신 인물 46명 중 17명이 출연 게이트 무매칭으로 글로서리에서
조용히 사라졌고, 「Dr」 토막은 용어 행 「의사」가 됐다. 추론 보드 대상 「The Walls of Paradis」는 라벨
리프 하나로 주제어 채널의 실증 조건을 스스로 채워 글로서리에 올랐다.
"""

from __future__ import annotations

from pipeline.cast import CastMember, build_cast_gate
from pipeline.extract.block_payload import payload_without_topic
from pipeline.extract.vocab import Block
from pipeline.process.glossary import (
    build_person_entries,
    glossary_required,
    is_stopword_surface,
    scan_leaves,
    sweep_terms,
    sweep_topic_terms,
)

from pipeline.process import glossary as glossary_mod
from tests.support.process_builders import FakeGlossaryLlm, make_delta, make_entity

ANIME = 42


def _gate(*names: str, surfaces: dict[str, tuple[str, ...]]):
    members = [
        CastMember(entity_ref=f"{ANIME}:character:{n.lower().replace(' ', '-')}", name_full=n, role="MAIN")
        for n in names
    ]
    return build_cast_gate(members, surfaces, min_match_ratio=0.5)


def test_an_unmatched_person_is_still_registered_as_a_person_row() -> None:
    """무매칭 처분은 등재 유지다 — 표기는 비워 둔다(음차 채널 미경유, 검수 큐가 채운다).

    본명 매칭 인물(Mina)은 종전대로 3단 매칭(여기서는 음차)으로 표기를 얻고, 무매칭 인물(Dhalis)은
    행만 서고 표기가 None이다 — 조직·일반명이 인물로 민팅돼 음차가 강제되던 사고의 차단 지점.
    """
    entities = [
        make_entity(f"{ANIME}:character:mina-carolina", "Mina Carolina"),
        make_entity(f"{ANIME}:character:dhalis-zachary", "Dhalis Zachary"),
    ]
    gate = _gate(
        "Mina Carolina",
        surfaces={
            f"{ANIME}:character:mina-carolina": ("Mina Carolina",),
            f"{ANIME}:character:dhalis-zachary": ("Dhalis Zachary",),
        },
    )
    assert gate.active is True
    llm = FakeGlossaryLlm(
        transliterations={"Mina Carolina": "미나 카롤리나", "Dhalis Zachary": "다리스 자카리"}
    )
    entries = build_person_entries(entities, [], [], llm, cast_gate=gate)
    assert {e.entity_id: e.display_ko for e in entries} == {
        f"{ANIME}:character:mina-carolina": "미나 카롤리나",
        f"{ANIME}:character:dhalis-zachary": None,
    }
    assert all(e.is_person for e in entries)
    assert llm.transliterate_calls == ["Mina Carolina"]  # 무매칭 인물은 음차 콜 자체가 없다


def test_honorific_abbreviations_are_stopwords_but_the_titled_person_still_needs_a_row() -> None:
    """「Dr」 단독은 용어가 아니다(스윕 제외) — 「Dr. Jaeger」 인물은 여전히 등재 대상이다."""
    assert is_stopword_surface("Dr") is True
    assert is_stopword_surface("Mrs") is True
    assert glossary_required(make_entity(f"{ANIME}:character:dr-jaeger", "Dr. Jaeger")) is True
    assert glossary_required(make_entity(f"{ANIME}:term:dr", "Dr", is_person=False)) is False


def test_a_topic_label_alone_does_not_attest_a_term_candidate() -> None:
    """주제어 라벨은 산문 실증이 아니다 — 스캔 리프에서 빠지면 「Walls of Paradis」는 문장 중간 출현이
    0이라 주제어 채널을 못 탄다. 산문이 실제로 쓴 「Wall Sina」는 여전히 후보다."""
    payload = {
        "scope": "The Walls of Paradis",
        "columns": {"fact": [{"title": "Titan inside Wall Sina", "detail": "A Titan sleeps in Wall Sina."}]},
    }
    leaves = scan_leaves(payload_without_topic(Block.DEDUCTION_BOARD, payload))
    assert not any("Paradis" in leaf for leaf in leaves)
    deltas = [
        make_delta(
            "d1",
            block="deduction-board",
            n=25,
            entity_ids=(f"{ANIME}:deduction-board:the-walls-of-paradis",),
            leaves=leaves,
        ),
        make_delta(
            "d2",
            block="deduction-board",
            n=26,
            entity_ids=(f"{ANIME}:deduction-board:wall-sina",),
            leaves=("Reiner stares at Wall Sina.", "The breach in Wall Sina widens."),
        ),
    ]
    picked = sweep_topic_terms(
        deltas, registry_surfaces=frozenset(), registry_entity_ids=frozenset()
    )
    assert [c.surface_en for c in picked] == ["Wall Sina"]
    # 라벨을 리프에 실으면(종전 스캔) 주 스윕이 회차 2·빈도 2로 「Walls of Paradis」를 집는다 —
    # 프로드에서 실제로 탄 경로가 이것이다(25~28화 4 delta의 scope 리프). 이 대비가 수정의 근거다.
    def _labelled(n: int, leaves):
        return make_delta(
            f"l{n}",
            block="deduction-board",
            n=n,
            entity_ids=(f"{ANIME}:deduction-board:the-walls-of-paradis",),
            leaves=leaves,
        )

    kwargs = dict(
        registry_surfaces=frozenset(),
        existing_surfaces=frozenset(),
        min_episodes=2,
        min_frequency=2,
    )
    # 26~28화 scope는 「The true composition and secrets of the Walls of Paradis」처럼 문장형이었다
    # — 라벨 자체가 문장 중간 출현·회차 수·빈도를 스스로 만든다.
    later = [
        {**payload, "scope": "The true composition and secrets of the Walls of Paradis"},
        {**payload, "scope": "New evidence about the Walls of Paradis"},
    ]
    with_label = [
        _labelled(25, scan_leaves(payload)),
        _labelled(26, scan_leaves(later[0])),
        _labelled(27, scan_leaves(later[1])),
    ]
    assert "Walls of Paradis" in [c.surface_en for c in sweep_terms(with_label, **kwargs)]
    without = [
        _labelled(25, leaves),
        *(
            _labelled(26 + i, scan_leaves(payload_without_topic(Block.DEDUCTION_BOARD, p)))
            for i, p in enumerate(later)
        ),
    ]
    # 라벨이 빠지면 산문이 실제로 쓴 표면(Titan·Wall Sina)만 남는다.
    assert "Walls of Paradis" not in [c.surface_en for c in sweep_terms(without, **kwargs)]


def test_payload_without_topic_strips_only_the_topic_field() -> None:
    payload = {"scope": "The Walls of Paradis", "columns": {"fact": []}}
    stripped = payload_without_topic(Block.DEDUCTION_BOARD, payload)
    assert stripped == {"columns": {"fact": []}}
    assert payload["scope"] == "The Walls of Paradis"  # 원본 불변
    music = {"music": [{"title": "Song", "artist": "A"}]}
    assert payload_without_topic(Block.MUSIC_RELEASES, music) == {"music": [{"artist": "A"}]}
    assert payload_without_topic(Block.EPISODE_SUMMARY, {"synopsisText": "x"}) == {"synopsisText": "x"}
    assert glossary_mod is not None
