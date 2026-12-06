"""위키 원천 회차 골든 — 해석기 이전 트리에서 뜬 읽기 출력과 지금 트리의 해석기 경로 출력이 바이트까지 같다.

대상: 위키 줄거리를 읽는 자리 전부(추출 입력 줄·추출 콜 인자·검역 근거의 위키 성분·정합 원문 스캔·이름 정책
줄거리 축·원천 이름 목록 — `tests/support/plot_golden.py`). 골든
(`tests/golden/plot_source_wiki_readers.json`)은 해석기가 들어오기 전 트리(직접 읽기)에서 같은 합성 작품으로
뜬 값이다. 합성 위키 글만 싣는다(DB 0·LLM 0).

같은 트리 안의 「해석기 유무 비교」(`test_plot_source.py`)는 해석기 없는 경로가 옛 동작을 지킨다는 전제 위에
선다. 골든은 그 전제 없이 옛 트리의 실제 출력과 잇는다 — 운영 작품 전부가 위키 원천이라 여기가 한 바이트라도
바뀌면 추출·이름 공개·검역이 바뀐다.

골든을 다시 뜰 때: 해석기 이전 커밋(`captured_at_commit`)의 임시 워크트리에 `tests/support/plot_golden.py`를
복사하고 `reads(build_collect(), build_registry(), source=CollectSourceProvider(collect))`를 같은 JSON
모양으로 쓴다. 읽는 자리의 동작을 일부러 바꾼 경우에만 다시 뜬다.
"""

from __future__ import annotations

import json
from dataclasses import replace
from pathlib import Path

import pytest
from pipeline.collect.plot_basis import (
    PLOT_BASIS_SUBTITLE,
    PLOT_BASIS_WIKI,
    REASON_THIN_WIKI_PLOT,
    REASON_WIKI_PLOT_SUFFICIENT,
    PlotBasisDecision,
)
from pipeline.plot_source import PlotSourceResolver, SynopsisSourceGate
from pipeline.subtitle.synopsis.store_memory import InMemorySynopsisStore

from tests.support import plot_golden as golden
from tests.support.synopsis_records import accepted_record

GOLDEN = Path(__file__).parent / "golden" / "plot_source_wiki_readers.json"
SYNOPSIS = ("Kenta argued with Aya at the gate", "Aya told Kenta that the order was coming.")

# 상태 → (회차 → 원천 판정). 판정이 없는 회차는 위키 원천이다.
STATES = {
    "use_subtitle_off": {},
    "all_wiki": dict.fromkeys(golden.EPISODES, PLOT_BASIS_WIKI),
    "mixed": {1: PLOT_BASIS_WIKI, 2: PLOT_BASIS_WIKI, 3: PLOT_BASIS_WIKI, 4: PLOT_BASIS_SUBTITLE},
}


def _golden() -> dict:
    return json.loads(GOLDEN.read_text(encoding="utf-8"))["readers"]


def _resolved(state: str) -> tuple[dict, set[int]]:
    collect = golden.build_collect()
    bases = STATES[state]
    for n, basis in bases.items():
        subtitle = basis == PLOT_BASIS_SUBTITLE
        collect.record_plot_basis(
            PlotBasisDecision(
                anime_id=golden.ANIME, episode_ordinal=n, basis=basis,
                reason=REASON_THIN_WIKI_PLOT if subtitle else REASON_WIKI_PLOT_SUFFICIENT,
                wiki_english_chars=len(golden.WIKI[n]), threshold_chars=1500,
            )
        )
    synopsis = InMemorySynopsisStore()
    for n in (n for n, basis in bases.items() if basis == PLOT_BASIS_SUBTITLE):
        base = accepted_record(
            n, anime_id=golden.ANIME, basis_decided_at=collect.get_plot_basis(golden.ANIME, n).decided_at
        )
        pairs = zip(base.sentences, SYNOPSIS, strict=False)  # 앞 문장들만 남긴다(accepted)
        sentences = tuple(replace(s, seq=i, text=t) for i, (s, t) in enumerate(pairs, start=1))
        synopsis.put_accepted(replace(base, sentences=sentences))
    resolver = PlotSourceResolver(collect=collect, synopsis=synopsis)
    registry = golden.build_registry()
    readings = golden.reads(
        collect, registry, source=resolver, plot_source=resolver, gate=SynopsisSourceGate(resolver)
    )
    wiki = {n for n in golden.EPISODES if bases.get(n) != PLOT_BASIS_SUBTITLE}
    return readings, wiki


@pytest.mark.parametrize("state", list(STATES), ids=list(STATES))
def test_wiki_episode_readers_match_the_pre_resolver_golden(state: str) -> None:
    readings, wiki = _resolved(state)

    assert golden.wiki_only(readings, wiki) == golden.wiki_only(_golden(), wiki)


def test_the_mixed_golden_comparison_is_not_vacuous() -> None:
    """혼합 작품의 자막 원천 회차는 골든과 달라야 한다 — 비교가 위키 회차만 골라 보고 있다는 증거."""
    readings, wiki = _resolved("mixed")
    old = _golden()

    assert wiki == {1, 2, 3}
    assert readings["extract_lines"]["4"] == list(SYNOPSIS) != old["extract_lines"]["4"]
    assert readings["extract_call"]["4"]["lines"] == list(SYNOPSIS)
    assert readings["fandom_evidence"]["4"] == old["fandom_evidence"]["4"]  # 검역 근거는 예고문 그대로
    assert dict(readings["process_source_prose"])[4].startswith(SYNOPSIS[0] + ".")


def test_the_golden_carries_only_the_synthetic_fixture_text() -> None:
    old = _golden()
    wiki_lines = {line for text in golden.WIKI.values() for line in text.split("\n")}

    assert {line for lines in old["extract_lines"].values() for line in lines} <= wiki_lines
    assert {text for _n, text in old["process_source_prose"]} <= set(golden.WIKI.values())
    assert old["reveal_evidence"] == [["Sato", 2], ["Silver Order", 3]]
