"""자막 줄거리 노드 — 계획·검사·독립 검증·재작성/폐기 루프·격리·재시도 차단·고정·저장.

대상: `pipeline.subtitle.synopsis.node`. LLM은 용도별 고정 응답 대역이다(실 LLM 0·외부 API 0·DB 0). 자막 줄과
인물은 전부 합성이다(실제 작품 자막을 레포에 넣지 않는다). 검증 안 된 서술이 저장되거나, 같은 입력으로 매 잡
돈을 다시 쓰거나, 한 번 만든 판이 조용히 바뀌는 것이 이 노드가 막는 실패다.
"""

from __future__ import annotations

import json
import re
from dataclasses import dataclass, field, replace

import pytest
from adapters.subs import SubsSourceError
from llm.prompts_synopsis import (
    PURPOSE_REWRITE,
    PURPOSE_SYNOPSIS,
    PURPOSE_VERIFY,
    SynopsisPromptStore,
)
from orchestration.job import EpisodeRange
from orchestration.nodes import TerminationCharacter
from pipeline.collect.plot_basis import (
    PLOT_BASIS_SUBTITLE,
    PLOT_BASIS_WIKI,
    REASON_THIN_WIKI_PLOT,
    REASON_WIKI_PLOT_SUFFICIENT,
    PlotBasisDecision,
)
from pipeline.collect.store import InMemoryCollectStore
from pipeline.subtitle.synopsis.config import SynopsisConfig
from pipeline.subtitle.synopsis.names import RegisteredName
from pipeline.subtitle.synopsis.node import SubtitleSynopsisNode
from pipeline.subtitle.synopsis.store import (
    ISOLATION_SUBTITLE_FETCH_FAILED,
    ISOLATION_SUBTITLE_MISSING,
    ISOLATION_SYNOPSIS_CALL_FAILED,
    ISOLATION_TOO_FEW_SENTENCES,
    ISOLATION_VERIFIER_UNAVAILABLE,
    SENTENCE_ACCEPTED,
    SENTENCE_DROPPED,
    STATUS_ACCEPTED,
    STATUS_ISOLATED,
)
from pipeline.subtitle.synopsis.store_memory import InMemorySynopsisStore

from tests.support.builders import config_snapshot, make_spec
from tests.support.subtitle_support import FakeEpisodeAxis, node_context, subtitle_doc

ANIME = 42
SYNOPSIS_MODEL = "gpt-6.1-sol"
VERIFY_MODEL = "gemini-3.8-flash"


@dataclass(frozen=True)
class _Cast:
    entity_ref: str
    name_full: str
    name_native: str | None
    role: str = "SUPPORTING"
    alt_names: tuple[str, ...] = ()
    alt_spoiler_names: tuple[str, ...] = ()
    name_first: str | None = None
    name_last: str | None = None


TARO = _Cast(f"{ANIME}:character:taro", "Tarou Kawanami", "川波タロウ", "MAIN", name_first="Tarou",
             name_last="Kawanami")
HANAKO = _Cast(f"{ANIME}:character:hanako", "Hanako Mori", "森ハナコ", name_first="Hanako", name_last="Mori")
GORO = _Cast(f"{ANIME}:character:goro", "Gorou Ishida", "石田ゴロウ", name_first="Gorou", name_last="Ishida")
CAST = [TARO, HANAKO, GORO]


def _filler(count: int, tag: str) -> list[str]:
    return [f"大事な話がある{tag}{n}" for n in range(count)]


def _episode(n: int) -> list[str]:
    """1화는 타로·하나코가 불리고 타로 화자 표시가 두 줄, 3화에는 고로가 처음 불린다."""
    if n == 1:
        return ["タロウ 行くぞ", "ハナコ 待ってくれ", "（タロウ）急げ", "（タロウ）門が閉まる", "みんな走れ",
                *_filler(15, "a")]
    if n == 3:
        return ["ゴロウ 遅いぞ", "（謎の男）誰だ", "門の外へ出た", *_filler(17, "c")]
    return ["タロウ 今日も行く", "ハナコ 気をつけて", *_filler(18, f"e{n}")]


@dataclass
class _Names:
    cast: list = field(default_factory=lambda: list(CAST))
    registered: list = field(default_factory=list)
    surfaces: list = field(default_factory=list)
    forward: frozenset[str] = frozenset()
    title: str = "Test Work"

    def character_cast(self, anime_id: int) -> list:
        return list(self.cast)

    def registered_names(self, anime_id: int) -> list:
        return list(self.registered)

    def policy_surfaces(self, anime_id: int) -> list:
        return list(self.surfaces)

    def is_forward_vocab(self, term: str) -> bool:
        return term in self.forward

    def work_title(self, anime_id: int) -> str:
        return self.title


class _Source:
    """회차별 자막 대역 — 없는 회차는 부재, `failing` 회차는 조회 에러. 조회 횟수를 센다."""

    def __init__(self, docs: dict, *, failing: frozenset[int] = frozenset()) -> None:
        self._docs = docs
        self._failing = failing
        self.fetches: list[int] = []

    @property
    def enabled(self) -> bool:
        return True

    def list_mappings(self, anime_id: int) -> list:
        return []

    def fetch_subtitle(self, anime_id: int, episode_ordinal: int):
        self.fetches.append(episode_ordinal)
        if episode_ordinal in self._failing:
            raise SubsSourceError("모사 조회 에러")
        return self._docs.get(episode_ordinal)


class _Llm:
    """용도별 고정 응답 — 소진 시 마지막 응답 반복. 응답이 함수면 사용자 메시지로 만든다, 예외면 던진다."""

    def __init__(self, **scripts: list) -> None:
        self._scripts = {_PURPOSES[key]: list(value) for key, value in scripts.items()}
        self.calls: list[tuple[str, str, str]] = []  # (용도, 모델, 사용자 메시지)

    def complete_structured(self, *, model: str, system: str, user: str, schema, purpose: str = "") -> str:
        assert schema, "구조화 호출에는 스키마가 있다"
        self.calls.append((purpose, model, user))
        seq = self._scripts[purpose]
        item = seq[min(sum(1 for call in self.calls if call[0] == purpose) - 1, len(seq) - 1)]
        if isinstance(item, Exception):
            raise item
        return item(user) if callable(item) else item

    def purposes(self) -> list[str]:
        return [call[0] for call in self.calls]


_PURPOSES = {"synopsis": PURPOSE_SYNOPSIS, "rewrite": PURPOSE_REWRITE, "verify": PURPOSE_VERIFY}


def _synopsis(*sentences: tuple[str, list[int]]) -> str:
    return json.dumps({"sentences": [{"text": text, "lines": lines} for text, lines in sentences]})


def _ids(user: str) -> list[str]:
    return re.findall(r"^### (s\d+)$", user, flags=re.MULTILINE)


def _support_all(user: str) -> str:
    verdicts = [{"id": i, "verdict": "supported", "reason": "the cited lines show it"} for i in _ids(user)]
    return json.dumps({"verdicts": verdicts})


def _verdicts(unsupported: set[str]):
    def answer(user: str) -> str:
        return json.dumps(
            {
                "verdicts": [
                    {
                        "id": i,
                        "verdict": "unsupported" if i in unsupported else "supported",
                        "reason": "not in the lines" if i in unsupported else "shown",
                    }
                    for i in _ids(user)
                ]
            }
        )

    return answer


def _fixes(*fixes: tuple[str, str, str, list[int]]) -> str:
    return json.dumps(
        {"fixes": [{"id": i, "action": a, "text": t, "lines": ln} for i, a, t, ln in fixes]}
    )


CLEAN = (
    ("Taro called out to Hanako as he set off.", [1]),
    ("Hanako asked him to wait for her.", [2]),
    ("Taro urged everyone to hurry.", [3]),
    ("Taro warned that the gate was closing.", [4]),
    ("Someone told the group to run.", [5]),
    ("A long talk began between them.", [6, 7]),
)


def _config(**overrides) -> SynopsisConfig:
    base = SynopsisConfig(
        rewrite_rounds=2,
        min_sentences=5,
        drop_signal_ratio=0.3,
        max_attempts_per_input=2,
        call_retry_k=1,
        context_rows=2,
    )
    return replace(base, **overrides)


def _snapshot():
    snap = config_snapshot()
    return replace(
        snap,
        models={**snap.models, "subtitle_synopsis": SYNOPSIS_MODEL, "subtitle_verify": VERIFY_MODEL},
        providers={**snap.providers, "subtitle_synopsis": "openai", "subtitle_verify": "google"},
    )


def _decide(collect: InMemoryCollectStore, ordinal: int, basis: str = PLOT_BASIS_SUBTITLE) -> None:
    collect.record_plot_basis(
        PlotBasisDecision(
            anime_id=ANIME,
            episode_ordinal=ordinal,
            basis=basis,
            reason=REASON_THIN_WIKI_PLOT if basis == PLOT_BASIS_SUBTITLE else REASON_WIKI_PLOT_SUFFICIENT,
            wiki_english_chars=400 if basis == PLOT_BASIS_SUBTITLE else 3000,
            threshold_chars=1500,
        )
    )


@dataclass
class _Rig:
    node: SubtitleSynopsisNode
    store: InMemorySynopsisStore
    collect: InMemoryCollectStore
    source: _Source
    llm: _Llm
    names: _Names


def _rig(
    llm: _Llm,
    *,
    episodes=(1, 2, 3),
    subtitle=(1, 2, 3),
    docs: dict | None = None,
    failing: frozenset[int] = frozenset(),
    names: _Names | None = None,
    config: SynopsisConfig | None = None,
) -> _Rig:
    collect = InMemoryCollectStore()
    for n in episodes:
        _decide(collect, n, PLOT_BASIS_SUBTITLE if n in subtitle else PLOT_BASIS_WIKI)
    store = InMemorySynopsisStore()
    source = _Source(
        docs if docs is not None else {n: subtitle_doc(_episode(n)) for n in episodes}, failing=failing
    )
    names = names or _Names()
    node = SubtitleSynopsisNode(
        store=store,
        plot_basis=collect,
        adapter=source,
        axis=FakeEpisodeAxis(list(episodes)),
        names=names,
        llm=llm,
        prompts=SynopsisPromptStore(),
        config=config or _config(),
    )
    return _Rig(node, store, collect, source, llm, names)


def _job(start: int = 1, end: int = 3):
    return make_spec(anime_id=ANIME, episode_range=EpisodeRange(start=start, end=end))


def _run(rig: _Rig, job=None, *, only: int | None = None):
    job = job or _job()
    ctx, sink = node_context(job, _snapshot())
    results = {}
    for unit in rig.node.plan(job, _snapshot()):
        if only is not None and unit.coords["n"] != only:
            continue
        if rig.node.exists(unit):
            continue
        results[unit.coords["n"]] = rig.node.run(unit, ctx)
    return results, rig.node.verdict(job), sink


# ── 계획 ───────────────────────────────────────────────────────────────
def test_plan_covers_only_subtitle_basis_episodes_in_the_job_range_ascending() -> None:
    rig = _rig(_Llm(synopsis=[_synopsis()]), episodes=(1, 2, 3, 4, 5), subtitle=(1, 3, 4, 5))

    units = rig.node.plan(_job(1, 4), _snapshot())

    assert [unit.coords["n"] for unit in units] == [1, 3, 4]
    assert all(unit.coords["anime"] == ANIME for unit in units)
    assert units[0].key == "subtitle_synopsis:synopsis:anime=42,n=1"


def test_plan_is_empty_for_a_work_without_subtitle_basis_episodes() -> None:
    rig = _rig(_Llm(synopsis=[_synopsis()]), subtitle=())

    assert rig.node.plan(_job(), _snapshot()) == []
    verdict = rig.node.verdict(_job())
    assert (verdict.isolated_count, verdict.isolation_denominator) == (0, 0)
    assert verdict.character is TerminationCharacter.ISOLATE_PROCEED


# ── 정상 경로 ──────────────────────────────────────────────────────────
def test_clean_sentences_are_verified_once_and_stored_as_the_active_version() -> None:
    llm = _Llm(synopsis=[_synopsis(*CLEAN)], verify=[_support_all])
    rig = _rig(llm, subtitle=(1,))

    results, verdict, _ = _run(rig)

    record = rig.store.active(ANIME, 1)
    assert record is not None and record.status == STATUS_ACCEPTED
    assert record.accepted_texts == tuple(text for text, _ in CLEAN)
    assert [s.line_anchors for s in record.accepted_sentences] == [tuple(lines) for _, lines in CLEAN]
    assert llm.purposes() == [PURPOSE_SYNOPSIS, PURPOSE_VERIFY]
    assert [call[1] for call in llm.calls] == [SYNOPSIS_MODEL, VERIFY_MODEL]
    assert record.model == SYNOPSIS_MODEL and record.verifier_model == VERIFY_MODEL
    assert record.rewrite_rounds == 0 and record.stats["calls"] == {"synopsis": 1, "verify": 1}
    assert {(e.english, e.japanese) for e in record.name_table} == {("Taro", "タロウ"), ("Hanako", "ハナコ")}
    assert record.basis_decided_at == rig.collect.get_plot_basis(ANIME, 1).decided_at
    assert not results[1].isolated
    assert (verdict.isolated_count, verdict.isolation_denominator) == (0, 1)


def test_the_prompt_carries_the_name_table_rendered_speakers_and_work_title() -> None:
    llm = _Llm(synopsis=[_synopsis(*CLEAN)], verify=[_support_all])
    rig = _rig(llm, subtitle=(1,), names=_Names(title="Gate Story"))

    _run(rig)

    user = llm.calls[0][2]
    assert "Gate Story episode 1" in user
    assert "Taro — タロウ" in user and "Hanako — ハナコ" in user
    assert "3: [Taro] 急げ" in user  # 같은 회차 두 줄 화자 표시 → 이름표 영문으로 렌더
    assert "Goro" not in user  # 아직 불리지 않은 인물은 이름표에 없다


def test_an_unnamed_speaker_label_renders_as_an_opaque_voice_and_is_counted() -> None:
    llm = _Llm(
        synopsis=[_synopsis(*((f"Goro was told he was late in scene {k}.", [1]) for k in range(6)))],
        verify=[_support_all],
    )
    rig = _rig(llm, subtitle=(3,))

    _run(rig, only=3)

    user = llm.calls[0][2]
    assert "2: [Voice 1] 誰だ" in user
    record = rig.store.active(ANIME, 3)
    assert record.opaque_speakers == 1
    # 1·2화 본편도 이름표 근거라 3화 표에는 앞 회차에서 불린 이름이 함께 있다.
    assert {e.english for e in record.name_table} >= {"Taro", "Hanako", "Goro"}


def test_synopsis_and_rewrite_calls_any_episode_have_no_overview_section() -> None:
    """TMDB 회차 개요는 AI 입력으로 쓰지 않는다(TMDB 약관) — 어느 콜에도 개요 칸이 없고 다이제스트도 없다."""
    sentences = (*CLEAN[:5], ("Goro waited by the gate.", [5]), ("Taro cried for a while.", [1]))
    llm = _Llm(
        synopsis=[_synopsis(*sentences)],
        verify=[_verdicts({"s07"}), _support_all],
        rewrite=[_fixes(("s06", "rewrite", "A man waited by the gate.", [5]), ("s07", "drop", "", []))],
    )
    rig = _rig(llm, subtitle=(1,))

    _run(rig)

    assert PURPOSE_REWRITE in llm.purposes()
    assert all("overview" not in call[2].casefold() for call in llm.calls)
    assert rig.store.active(ANIME, 1).overview_digest is None


# ── 재작성·폐기 루프 ───────────────────────────────────────────────────
def test_an_unsupported_sentence_resubmitted_unchanged_is_not_verified_again_and_is_dropped() -> None:
    # 재작성이 검증기가 부정한 문장을 그대로(대소문자·부호만 바꿔) 돌려준다 — 다시 검증하면 같은 주장에 판정을
    # 한 번 더 뽑는 추첨이 된다. 두 번째 검증은 무엇이든 통과시키는 대역이라, 다시 뽑으면 통과한다.
    sentences = (*CLEAN, ("Taro cried for a while.", [1]))
    llm = _Llm(
        synopsis=[_synopsis(*sentences)],
        verify=[_verdicts({"s07"}), _support_all],
        rewrite=[
            _fixes(("s07", "rewrite", "taro cried for a while", [1])),
            _fixes(("s07", "rewrite", "Taro cried for a while.", [1, 2])),
        ],
    )
    rig = _rig(llm, subtitle=(1,))

    _run(rig)

    record = rig.store.active(ANIME, 1)
    by_seq = {s.seq: s for s in record.sentences}
    assert by_seq[7].state == SENTENCE_DROPPED and "unsupported" in by_seq[7].defects
    assert by_seq[7].verdict == "unsupported"
    assert llm.purposes() == [PURPOSE_SYNOPSIS, PURPOSE_VERIFY, PURPOSE_REWRITE, PURPOSE_REWRITE]
    assert record.stats["resubmitted_unchanged"] == 2
    assert record.accepted_texts == tuple(text for text, _ in CLEAN)


def test_a_changed_rewrite_of_an_unsupported_sentence_is_verified_again() -> None:
    sentences = (*CLEAN, ("Taro cried for a while.", [1]))
    llm = _Llm(
        synopsis=[_synopsis(*sentences)],
        verify=[_verdicts({"s07"}), _support_all],
        rewrite=[_fixes(("s07", "rewrite", "Taro called out as he set off.", [1]))],
    )
    rig = _rig(llm, subtitle=(1,))

    _run(rig)

    record = rig.store.active(ANIME, 1)
    assert {s.seq: s.state for s in record.sentences}[7] == SENTENCE_ACCEPTED
    assert llm.purposes() == [PURPOSE_SYNOPSIS, PURPOSE_VERIFY, PURPOSE_REWRITE, PURPOSE_VERIFY]
    assert record.stats["resubmitted_unchanged"] == 0


def test_a_name_leak_is_rewritten_and_an_unsupported_sentence_is_dropped() -> None:
    sentences = (*CLEAN[:5], ("Goro waited by the gate.", [5]), ("Taro cried for a while.", [1]))
    llm = _Llm(
        synopsis=[_synopsis(*sentences)],
        verify=[_verdicts({"s07"}), _support_all],
        rewrite=[_fixes(("s06", "rewrite", "A man waited by the gate.", [5]), ("s07", "drop", "", []))],
    )
    rig = _rig(llm, subtitle=(1,))

    _run(rig)

    record = rig.store.active(ANIME, 1)
    by_seq = {s.seq: s for s in record.sentences}
    assert by_seq[6].state == SENTENCE_ACCEPTED and by_seq[6].rewritten
    assert by_seq[6].text == "A man waited by the gate."
    assert by_seq[7].state == SENTENCE_DROPPED and "unsupported" in by_seq[7].defects
    assert llm.purposes() == [PURPOSE_SYNOPSIS, PURPOSE_VERIFY, PURPOSE_REWRITE, PURPOSE_VERIFY]
    # 재작성 콜에는 고칠 문장만, 재검증에는 바뀐 문장만 실린다.
    assert _ids(llm.calls[2][2]) == ["s06", "s07"]
    assert _ids(llm.calls[3][2]) == ["s06"]
    assert record.stats["initial_defects"] == {"roster_name_leak": 1}
    assert record.rewrite_rounds == 1


def test_a_sentence_that_never_passes_is_dropped_after_the_round_limit() -> None:
    sentences = (*CLEAN, ("Goro waited by the gate.", [5]))
    llm = _Llm(
        synopsis=[_synopsis(*sentences)],
        verify=[_support_all],
        rewrite=[_fixes(("s07", "rewrite", "Goro still waited by the gate.", [5]))],
    )
    rig = _rig(llm, subtitle=(1,), config=_config(rewrite_rounds=2))

    _run(rig)

    record = rig.store.active(ANIME, 1)
    assert llm.purposes().count(PURPOSE_REWRITE) == 2
    last = record.sentences[-1]
    assert last.state == SENTENCE_DROPPED and last.defects == ("roster_name_leak",)
    assert record.rewrite_rounds == 2 and len(record.accepted_sentences) == 6


def test_a_sentence_the_verifier_does_not_answer_is_treated_as_unsupported() -> None:
    def skip_first(user: str) -> str:
        ids = _ids(user)
        return json.dumps({"verdicts": [{"id": i, "verdict": "supported", "reason": "ok"} for i in ids[1:]]})

    llm = _Llm(synopsis=[_synopsis(*CLEAN)], verify=[skip_first], rewrite=[_fixes()])
    rig = _rig(llm, subtitle=(1,), config=_config(rewrite_rounds=1))

    _run(rig)

    first = rig.store.active(ANIME, 1).sentences[0]
    assert first.state == SENTENCE_DROPPED and first.verdict == "unsupported"
    assert first.verifier_reason == "no verdict was returned for this sentence"


def test_a_failing_rewrite_call_ends_the_loop_and_drops_what_was_pending() -> None:
    sentences = (*CLEAN, ("Goro waited by the gate.", [5]))
    llm = _Llm(synopsis=[_synopsis(*sentences)], verify=[_support_all], rewrite=["{broken"])
    rig = _rig(llm, subtitle=(1,))

    results, _, _ = _run(rig)

    record = rig.store.active(ANIME, 1)
    assert not results[1].isolated and record.stats["rewrite_failed"] is True
    assert record.sentences[-1].state == SENTENCE_DROPPED
    assert llm.purposes().count(PURPOSE_REWRITE) == 2  # 1회 + 재호출 1회(call_retry_k)


def test_many_dropped_sentences_pass_with_a_thin_signal() -> None:
    sentences = (*CLEAN, *((f"Goro waited by the gate {k}.", [5]) for k in range(3)))
    llm = _Llm(synopsis=[_synopsis(*sentences)], verify=[_support_all], rewrite=[_fixes()])
    rig = _rig(llm, subtitle=(1,), config=_config(rewrite_rounds=1))

    results, _, _ = _run(rig)

    record = rig.store.active(ANIME, 1)
    assert record.status == STATUS_ACCEPTED and record.stats["thin"] is True
    assert results[1].detail["thin"] is True


# ── 격리 ───────────────────────────────────────────────────────────────
def test_too_few_surviving_sentences_isolates_the_episode_and_keeps_no_active_version() -> None:
    llm = _Llm(synopsis=[_synopsis(*CLEAN[:4])], verify=[_support_all])
    rig = _rig(llm, subtitle=(1,))

    results, verdict, sink = _run(rig)

    assert results[1].isolated and results[1].detail["reason"] == ISOLATION_TOO_FEW_SENTENCES
    assert rig.store.active(ANIME, 1) is None
    latest = rig.store.latest(ANIME, 1)
    assert latest.status == STATUS_ISOLATED and latest.isolation_reason == ISOLATION_TOO_FEW_SENTENCES
    assert all(s.state == SENTENCE_DROPPED for s in latest.sentences) and len(latest.sentences) == 4
    assert (verdict.isolated_count, verdict.isolation_denominator) == (1, 1)
    assert any(m.detail == ISOLATION_TOO_FEW_SENTENCES for m in sink.markers)


def test_a_broken_synopsis_response_is_retried_then_isolated() -> None:
    llm = _Llm(synopsis=["{not json"])
    rig = _rig(llm, subtitle=(1,))

    results, _, _ = _run(rig)

    assert results[1].detail["reason"] == ISOLATION_SYNOPSIS_CALL_FAILED
    assert llm.purposes() == [PURPOSE_SYNOPSIS, PURPOSE_SYNOPSIS]


def test_an_unavailable_verifier_isolates_instead_of_storing_unverified_text() -> None:
    llm = _Llm(synopsis=[_synopsis(*CLEAN)], verify=[RuntimeError("503")])
    rig = _rig(llm, subtitle=(1,))

    results, _, _ = _run(rig)

    assert results[1].detail["reason"] == ISOLATION_VERIFIER_UNAVAILABLE
    assert rig.store.active(ANIME, 1) is None
    assert llm.purposes() == [PURPOSE_SYNOPSIS, PURPOSE_VERIFY, PURPOSE_VERIFY]


def test_a_missing_subtitle_isolates_without_any_call() -> None:
    llm = _Llm(synopsis=[_synopsis(*CLEAN)], verify=[_support_all])
    rig = _rig(llm, subtitle=(2,), docs={1: subtitle_doc(_episode(1))})

    results, _, _ = _run(rig)

    assert results[2].detail["reason"] == ISOLATION_SUBTITLE_MISSING
    assert llm.calls == []
    assert rig.store.latest(ANIME, 2).track is None


def test_a_subtitle_fetch_error_on_any_needed_episode_isolates_as_transient() -> None:
    llm = _Llm(synopsis=[_synopsis(*CLEAN)], verify=[_support_all])
    rig = _rig(llm, subtitle=(3,), failing=frozenset({2}))

    results, _, _ = _run(rig)

    assert results[3].detail["reason"] == ISOLATION_SUBTITLE_FETCH_FAILED
    assert llm.calls == []


def test_a_previous_episode_without_subtitles_narrows_the_table_but_does_not_block() -> None:
    llm = _Llm(
        synopsis=[_synopsis(*((f"Goro was told he was late in scene {k}.", [1]) for k in range(6)))],
        verify=[_support_all],
    )
    docs = {2: subtitle_doc(_episode(2)), 3: subtitle_doc(_episode(3))}
    rig = _rig(llm, subtitle=(3,), docs=docs)

    results, _, _ = _run(rig)

    record = rig.store.active(ANIME, 3)
    assert not results[3].isolated and record.stats["missing_previous"] == [1]
    assert {e.first_episode for e in record.name_table} == {2, 3}


# ── 재지출 방지·고정 ───────────────────────────────────────────────────
def test_repeated_failures_with_the_same_input_stop_spending_at_the_attempt_cap() -> None:
    llm = _Llm(synopsis=[_synopsis(*CLEAN[:3])], verify=[_support_all])
    rig = _rig(llm, subtitle=(1,), config=_config(max_attempts_per_input=2))

    _run(rig)
    _run(rig)
    calls_after_two = len(llm.calls)
    results, _, _ = _run(rig)

    assert len(llm.calls) == calls_after_two  # 세 번째 잡은 콜 0
    assert results[1].detail["retry_blocked"] is True
    latest = rig.store.latest(ANIME, 1)
    assert latest.attempt_count == 2 and latest.version == 1  # 같은 입력 실패는 판을 쌓지 않는다


def test_a_changed_input_gets_a_new_attempt_after_the_cap() -> None:
    llm = _Llm(synopsis=[_synopsis(*CLEAN[:3])], verify=[_support_all])
    rig = _rig(llm, subtitle=(1,), config=_config(max_attempts_per_input=1))
    _run(rig)
    blocked_calls = len(llm.calls)

    rig.names.registered.append(RegisteredName(display="Gate", reveal_episode=1, person=False))
    _run(rig)

    assert len(llm.calls) > blocked_calls
    assert rig.store.latest(ANIME, 1).version == 2


def test_a_new_cast_alias_that_changes_only_the_name_checks_gets_a_new_attempt() -> None:
    # 출연 목록에 별칭이 늘면 이름표는 그대로여도 이름 검사가 달라진다 — 같은 입력으로 막힌 회차가 새로
    # 시도된다.
    llm = _Llm(synopsis=[_synopsis(*CLEAN[:3])], verify=[_support_all])
    rig = _rig(llm, subtitle=(1,), config=_config(max_attempts_per_input=1))
    _run(rig)
    blocked_calls = len(llm.calls)
    _run(rig)
    assert len(llm.calls) == blocked_calls  # 같은 입력 — 상한에서 콜 0

    rig.names.cast[2] = replace(GORO, alt_names=("Gorgon",))
    _run(rig)

    assert len(llm.calls) > blocked_calls
    assert rig.store.latest(ANIME, 1).version == 2


def test_an_active_version_is_fixed_and_never_regenerated() -> None:
    llm = _Llm(synopsis=[_synopsis(*CLEAN)], verify=[_support_all])
    rig = _rig(llm, subtitle=(1,))
    _run(rig)
    calls = len(llm.calls)
    unit = rig.node.plan(_job(), _snapshot())[0]

    # 이름표가 바뀌어도(레지스트리에 새 이름) 고정된 판은 다시 만들지 않는다.
    rig.names.registered.append(RegisteredName(display="Gate", reveal_episode=1, person=False))
    ctx, _ = node_context(_job(), _snapshot())
    result = rig.node.run(unit, ctx)

    assert rig.node.exists(unit)
    assert result.detail == {"reused": True} and len(llm.calls) == calls
    assert rig.store.latest(ANIME, 1).version == 1


def test_a_version_made_for_an_earlier_basis_decision_is_not_current() -> None:
    llm = _Llm(synopsis=[_synopsis(*CLEAN)], verify=[_support_all])
    rig = _rig(llm, subtitle=(1,))
    _run(rig)
    unit = rig.node.plan(_job(), _snapshot())[0]

    rig.collect.purge_episode(ANIME, 1)  # 축 소급 정리 — 같은 좌표가 다시 판정된다
    _decide(rig.collect, 1)

    assert not rig.node.exists(unit)
    _run(rig)
    assert rig.store.active(ANIME, 1).version == 2


def test_subtitles_are_fetched_once_per_episode_across_units() -> None:
    llm = _Llm(synopsis=[_synopsis(*CLEAN)], verify=[_support_all])
    rig = _rig(llm, subtitle=(1, 2, 3))

    _run(rig)

    assert sorted(rig.source.fetches) == [1, 2, 3]


# ── 원문 비저장 ────────────────────────────────────────────────────────
def test_a_dropped_sentence_with_a_long_japanese_run_is_stored_scrubbed() -> None:
    copied = "He said " + "あいうえおかきくけこさしすせそたち" + " loudly."
    llm = _Llm(
        synopsis=[_synopsis(*CLEAN, (copied, [1]))],
        verify=[_support_all],
        rewrite=[_fixes(("s07", "drop", "", []))],
    )
    rig = _rig(llm, subtitle=(1,))

    _run(rig)

    stored = rig.store.active(ANIME, 1).sentences[-1]
    assert stored.state == SENTENCE_DROPPED and "[…]" in stored.text
    assert "あいうえお" not in stored.text


@pytest.mark.parametrize("purpose", [PURPOSE_SYNOPSIS, PURPOSE_VERIFY], ids=["synopsis", "verify"])
def test_every_call_marks_the_rendered_subtitle_lines_for_masking(purpose: str) -> None:
    from llm.observation import current_redactions

    seen: dict[str, tuple] = {}

    class _Spy(_Llm):
        def complete_structured(self, **kwargs) -> str:
            seen[kwargs["purpose"]] = current_redactions()
            return super().complete_structured(**kwargs)

    rig = _rig(_Spy(synopsis=[_synopsis(*CLEAN)], verify=[_support_all]), subtitle=(1,))

    _run(rig)

    texts = {segment.text for segment in seen[purpose]}
    assert "1: タロウ 行くぞ" in texts and "3: [Taro] 急げ" in texts


def test_a_run_abort_on_the_verifier_stops_the_run_instead_of_isolating() -> None:
    """검증 콜의 계정 차단은 재호출로 흡수하지 않는다 — 흡수하면 검증 불가 격리로 남고 시도 횟수가 올라
    계정이 풀린 뒤에도 그 회차가 재시도 상한에 묶인다."""
    from llm.transport import LlmAccountBlocked

    blocked = LlmAccountBlocked("v", 429, 1, provider_code="enforced_spend_limit_reached")
    llm = _Llm(synopsis=[_synopsis(*CLEAN)], verify=[blocked])
    rig = _rig(llm, subtitle=(1,))

    with pytest.raises(LlmAccountBlocked):
        _run(rig)
    assert llm.purposes() == [PURPOSE_SYNOPSIS, PURPOSE_VERIFY]
    assert rig.store.latest(ANIME, 1) is None



def test_plan_review_only_job_is_empty_and_verdict_counts_nothing() -> None:
    """검수 전용 잡(OpenAI 대체)은 줄거리를 만들지 않는다 — 실패가 같은 입력 시도 횟수를 써 버리지 않게."""
    rig = _rig(_Llm(synopsis=[_synopsis()]), subtitle=(1, 2, 3))

    assert rig.node.plan(_job(), replace(_snapshot(), review_only=True)) == []
    verdict = rig.node.verdict(_job())
    assert (verdict.isolated_count, verdict.isolation_denominator) == (0, 0)
