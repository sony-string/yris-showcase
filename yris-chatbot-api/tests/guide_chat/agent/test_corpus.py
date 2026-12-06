"""코퍼스 읽기와 작품 캐시(SPEC-FDH-12-chatbot-core §3.4 · §4.2 T-15 · T-28)."""

from __future__ import annotations

import pytest
from app.guide_chat.agent import episodes, grep, search
from app.guide_chat.agent.character_graph import snapshot
from app.guide_chat.agent.corpus import CACHE_TTL_S, Corpus

from tests.guide_chat.agent.corpus_data import AOT, OTHER, unit


@pytest.mark.pg
@pytest.mark.case(15)
def test_glossary_leaves_out_a_term_revealed_after_the_boundary_and_withdrawn_terms(corpus) -> None:
    work = corpus.work(AOT)
    at_12 = {g["en"] for g in work.glossary(12)}
    at_13 = {g["en"] for g in work.glossary(13)}
    assert ("Sawney" in at_12, "Sawney" in at_13) == (False, True)  # `reveal_start = 13`
    assert at_12 == {
        "Eren Jaeger",
        "Erwin Smith",
        "Wall Rose",
        "Section Commander Hange",
    }  # 정책 행 없는 용어는 늘 보인다
    assert "Withdrawn Term" not in at_13


@pytest.mark.pg
@pytest.mark.case(15)
def test_glossary_dates_a_person_row_without_a_policy_row_by_the_same_name_in_the_policy(corpus) -> None:
    work = corpus.work(AOT)
    shown = {n: {g["en"] for g in work.glossary(n)} for n in (3, 4, 38, 39)}
    hange, rod = "Section Commander Hange", "Rod Reiss"
    assert [(hange in shown[n], rod in shown[n]) for n in (3, 4, 38, 39)] == [
        (False, False),  # 한지 = 직함을 뗀 로스터 행 「한지 조에」 4화
        (True, False),
        (True, False),  # 로드 레이스 = 출연진 원어 이름 → 자막 행 「ロッド・レイス」 39화
        (True, True),
    ]
    assert all(
        "Mystery Man" not in names for names in shown.values()
    )  # 정책표에 같은 이름이 없으면 넣지 않는다


@pytest.mark.pg
@pytest.mark.case(28)
def test_two_works_do_not_share_queries_or_caches(corpus) -> None:
    aot, other = corpus.work(AOT), corpus.work(OTHER)
    # 같은 캐시 키(회차 1 · 기준 2)를 두 작품에서 번갈아 채운다
    lines = (aot.source_lines(1)[0], other.source_lines(1), aot.source_lines(1)[0])
    vector = [h["chunk_key"] for h in search.retrieve_vector(other, unit(0), "q", 2, 8)]
    subtitle = [h["text"] for h in search.retrieve_subtitle(other, unit(2), "q", 2, 8)]
    nodes = (set(snapshot(other, 2).nodes), {n.split(":")[0] for n in snapshot(aot, 2).nodes})
    texts = " ".join(text for _, _, _, text in grep.corpus(other, 2))
    assert lines == (
        "Line 1: the Colossal Titan appears above the Wall.",
        ["OTHER-WORK source line."],
        "Line 1: the Colossal Titan appears above the Wall.",
    )
    assert vector == ["o-hero-1"]
    assert subtitle == ["[ep1] OTHER-WORK 용사가 출발한다."]
    assert nodes == ({"7:character:hero"}, {"3"})
    assert ("Titan" in texts, "OTHER-WORK" in texts) == (False, True)
    assert ([g["en"] for g in other.glossary(2)], other.title(), aot.title()) == (
        ["Hero"],
        "Other Work",
        "진격의 거인",
    )
    assert episodes.episode(other, 1)["lines"] == [{"line": 1, "text": "OTHER-WORK source line."}]


def test_corpus_keeps_one_work_per_anime_and_rebuilds_it_after_sixty_minutes() -> None:
    now = [0.0]
    corpus = Corpus(None, None, clock=lambda: now[0])  # type: ignore[arg-type]
    first = corpus.work(AOT)
    first.memo("k", lambda: "cached")
    now[0] = CACHE_TTL_S - 1
    same = corpus.work(AOT)
    now[0] = CACHE_TTL_S
    rebuilt = corpus.work(AOT)
    assert (same is first, rebuilt is first, corpus.work(OTHER) is first) == (True, False, False)
    assert (first.memo("k", lambda: "new"), rebuilt.memo("k", lambda: "new")) == ("cached", "new")


@pytest.mark.pg
def test_work_axis_and_episode_list_cover_only_what_the_corpus_holds(corpus) -> None:
    work = corpus.work(AOT)
    assert (work.axis()[25], work.axis()[26], len(work.axis())) == ((1, 25), (2, 1), 40)
    assert [e["ordinal"] for e in work.episodes()] == [1, 2, 3, 5, 6, 9, 15, 17, 20, 21, 23]
    assert work.episodes()[0] == {"ordinal": 1, "season": 1, "no": 1, "title": "제목 1"}
