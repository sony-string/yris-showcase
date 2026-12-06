"""캐릭터 그래프(SPEC-FDH-12-chatbot-core §4.2 T-16) — PoC `test_graph_store.py`의 단언 묶음."""

from __future__ import annotations

import pytest
from app.guide_chat.agent.character_graph import graph_query, render, snapshot

from tests.guide_chat.agent.corpus_data import AOT, OTHER, eid

pytestmark = pytest.mark.pg


def _slugs(rows: list[dict]) -> dict[str, str]:
    return {r["id"].split(":")[-1]: r["basis"] for r in rows}


@pytest.mark.case(16)
def test_snapshot_37_roster_has_tagged_members_and_recovers_untagged_ones_from_battle_evidence(
    corpus,
) -> None:
    scouts = _slugs(snapshot(corpus.work(AOT), 37).members("Scout Regiment"))
    assert {"eren-jaeger", "erwin-smith", "armin-arlelt", "petra-ral"} <= set(scouts)
    assert scouts["eren-jaeger"].startswith("tag@")
    assert scouts["armin-arlelt"].startswith("evidence@")  # 합류 델타가 없다 — 전투 기록으로 복구
    assert "superseded" in scouts["petra-ral"]  # 하위 소속의 옛 태그도 나열한다


@pytest.mark.case(16)
def test_snapshot_37_surfaces_an_undissipated_death_as_a_stale_tag_with_the_latest_note(corpus) -> None:
    s = snapshot(corpus.work(AOT), 37)
    petra = s.character("Petra")
    squad = _slugs(s.members("Special Operations Squad"))
    assert (petra["last"], petra["gone"], "killed" in petra["desc"]) == (21, None, True)
    assert squad["petra-ral"] == "tag@ep15 (superseded ep21: Fallen soldiers)"


@pytest.mark.case(16)
def test_snapshot_37_edge_keeps_its_change_history_and_reports_the_current_state(corpus) -> None:
    edges = snapshot(corpus.work(AOT), 37).edges_of("Eren", with_="Mikasa")
    assert [(e["src"], e["dst"], e["types"], e["since"], e["updated"], e["changes"]) for e in edges] == [
        ("Eren Jaeger", "Mikasa Ackerman", ["comrade"], 1, 9, 3)
    ]


@pytest.mark.case(16)
def test_snapshot_ambiguous_name_returns_candidates_and_unknown_name_returns_an_error(corpus) -> None:
    s = snapshot(corpus.work(AOT), 37)
    assert sorted(c["alias"] for c in s.character("Titan")["ambiguous"]) == ["Colossal Titan", "Female Titan"]
    assert s.character("zzz") == {"error": "no character matches 'zzz'"}


@pytest.mark.case(16)
def test_snapshot_5_has_no_event_roster_entry_or_name_from_later_episodes(corpus) -> None:
    work = corpus.work(AOT)
    s5, s37 = snapshot(work, 5), snapshot(work, 37)
    assert max(e.ep for e in s5.events) == 5
    assert s5.character("Armin")["tags"] == ["104th Cadet Corps"]
    assert s5.members("Scout Regiment") == []  # 태그도 전투 증거도 5화 뒤의 것이다
    assert (s5.resolve("Female Titan"), s37.resolve("Female Titan")) == ([], [eid("female-titan")])
    assert (s5.resolve("Historia"), s37.resolve("Historia")) == ([], [eid("christa-lenz")])
    assert s5.resolve("Christa") == [eid("christa-lenz")]  # 가면 이름은 3화부터 알려져 있다
    assert s5.resolve("에렌") == [eid("eren-jaeger")]  # 자막 name_reveal에서 온 한국어 구어명


@pytest.mark.case(16)
def test_graph_query_batch_keeps_order_and_isolates_a_bad_call_in_place(corpus) -> None:
    batch = graph_query(
        corpus.work(AOT),
        12,
        [{"op": "members", "group": "Scout Regiment"}, {"op": "nope"}, {"op": "episode", "n": 13}],
    )
    assert [b["op"] for b in batch] == ["members", "nope", "episode"]
    assert len(batch[0]["result"]) == 2
    assert batch[1]["result"] == {"error": "unknown op 'nope'"}
    assert batch[2]["result"] == {"error": "episode 13 is beyond the user's boundary (ep12)"}


def test_render_never_calls_the_roster_authoritative_and_marks_stale_tags(corpus) -> None:
    work = corpus.work(AOT)
    text = render(37, graph_query(work, 37, [{"op": "members", "group": "Scout Regiment"}]))
    assert "may be outdated" in text
    assert "authoritative" not in text.lower()
    assert "no graph update since ep21; last note: Petra is killed" in text


def test_work_without_a_normalization_table_uses_affiliation_tags_as_written(corpus) -> None:
    aot, other = snapshot(corpus.work(AOT), 37), snapshot(corpus.work(OTHER), 2)
    assert other.group_names() == [
        "Scouts"
    ]  # 진격의 거인 표에서는 「Scouts」가 「Scout Regiment」의 별칭이다
    assert [r["alias"] for r in other.members("Scouts")] == ["Hero"]
    assert other.members("Scout Regiment") == []
    assert aot.group_names()[:2] == ["Scout Regiment", "104th Cadet Corps"]
