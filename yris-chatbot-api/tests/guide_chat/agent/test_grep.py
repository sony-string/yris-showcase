"""grep(SPEC-FDH-12-chatbot-core §4.2 T-17) — 불리언 술어 · 거부 · 측당 상한 · N 게이트."""

from __future__ import annotations

import pytest
from app.guide_chat.agent import grep

from tests.guide_chat.agent.corpus_data import AOT


@pytest.mark.case(17)
def test_match_predicate_is_and_of_or_groups_plus_any_of_minus_none_of() -> None:
    cases = [
        grep.match("Eren went to Trost", [["eren"]], [], []),
        not grep.match("Eren went to Trost", [["eren"], ["wall maria"]], [], []),
        grep.match("Eren went to Trost", [], ["karanes", "trost"], []),
        not grep.match("Eren went to Trost", [["eren"]], [], ["trost"]),
        grep.match("에렌이 카라네스 구를 출발", [["에렌"]], ["카라네스", "시간시나"], []),
        grep.match("Eren went to Trost", [["eren", "에렌"], ["trost"]], [], []),
        not grep.match("Eren went", [["x", "y"]], [], []),
    ]
    assert cases == [True] * 7


@pytest.mark.pg
@pytest.mark.case(17)
@pytest.mark.parametrize(
    ("args", "message"),
    [
        ({"korean_all_of": ["에렌"]}, "give terms in BOTH languages"),
        ({"english_any_of": ["Eren"]}, "give terms in BOTH languages"),
        ({"korean_all_of": ["에렌"], "english_all_of": ["x"] * 9}, "all_of: at most 8 terms"),
        ({"korean_all_of": ["에렌"], "english_any_of": ["y" * 61]}, "any_of: a term is longer than 60 chars"),
        ({"korean_all_of": ["에렌"], "english_all_of": ["Eren"], "sources": ["nope"]}, "unknown sources"),
    ],
    ids=["korean-only", "english-only", "nine-terms", "61-chars", "unknown-source"],
)
def test_grep_bilingual_refuses_one_sided_or_oversized_input(corpus, args: dict, message: str) -> None:
    with pytest.raises(ValueError, match=message):
        grep.grep_bilingual(corpus.work(AOT), 37, **args)


@pytest.mark.pg
@pytest.mark.case(17)
def test_grep_bilingual_shows_at_most_twenty_hits_per_side_and_reports_the_total(corpus) -> None:
    res = grep.grep_bilingual(corpus.work(AOT), 37, korean_any_of=["거인"], english_any_of=["Titan"])
    text = grep.render_bilingual(
        res,
        37,
        korean_all_of=None,
        korean_any_of=["거인"],
        english_all_of=None,
        english_any_of=["Titan"],
        none_of=None,
    )
    assert (res["en"]["shown"], res["en"]["total"] > 20) == (20, True)  # 1화 원문 30줄이 전부 맞는다
    assert 1 <= res["ko"]["shown"] <= 20
    assert f"-> {res['en']['total']} hit(s), showing 20:" in text


@pytest.mark.pg
def test_grep_corpus_holds_nothing_past_the_boundary_and_expands_glossary_pairs(corpus) -> None:
    work = corpus.work(AOT)
    early, late = grep.grep(work, 5, any_of=["Female Titan"]), grep.grep(work, 37, any_of=["Female Titan"])
    kinds = {h["kind"] for h in late["hits"]}
    assert max(ep for _, ep, _, _ in grep.corpus(work, 5)) == 5
    assert (early["total"], late["total"] > 0) == (0, True)
    assert {"glossary", "graph"} <= kinds  # 「Female Titan = 여성형 거인」 용어집 행과 17화 그래프 이벤트
    assert grep.expand(work, ["erwin smith"], 37) == [["erwin smith", "에르빈 스미스"]]
    assert grep.expand(work, ["erwin smith"], 5) == [["erwin smith"]]  # 9화에 공개되는 짝은 5화에 펴지 않는다
