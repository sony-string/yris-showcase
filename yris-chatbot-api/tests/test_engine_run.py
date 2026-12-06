"""엔진 한 턴(①~⑥) — 가짜 OpenAI·메모리 근거로 SPEC-FDH-112-engine §4.3 케이스를 시험한다."""

from __future__ import annotations

import dataclasses
import json

import pytest
from app.episode_recall.engine import telemetry as t
from app.episode_recall.engine.db import SQL_ANIME, AnimeTitles
from app.episode_recall.engine.glossary import GlossaryRow
from app.episode_recall.engine.openai import FormatViolation
from app.episode_recall.engine.prompts import TOPIC, VERIFY, prompt_hash
from app.episode_recall.engine_port import CorpusUnavailable
from app.episode_recall.recall import check_outcome
from app.episode_recall.trace import OBSERVATION_KINDS

from tests.support.engine_fakes import (
    ANIME,
    CLUE_MARK,
    FakeOpenAI,
    MemChunk,
    Reply,
    build_rig,
    by_episode,
    chunk,
    responses_body,
    small_source,
    topic_reply,
    verify_reply,
)


async def _run(rig, inp=None, tracer=None):
    tracer = tracer or rig.tracer()
    try:
        return await rig.engine.run(inp or rig.input(), tracer)
    finally:
        await rig.aclose()


def _searched_order(outcome) -> list[int]:
    return [e.episode_ordinal for e in outcome.searched]


# ── ⑤ 선택 규칙·순서 ────────────────────────────────────────────────


@pytest.mark.engine_case(1)
@pytest.mark.parametrize(
    ("table", "expected_ordinals"),
    [
        ({1: "supported", 5: "supported", 3: "partial"}, {1, 5}),
        ({1: "partial", 5: "partial", 3: "partial", 2: "partial"}, None),  # partial만 최대 3
        ({1: "contradicted", 5: "insufficient"}, set()),
    ],
    ids=["supported-only", "partial-up-to-three", "none"],
)
async def test_run_selection_rule_supported_first_then_partial(table, expected_ordinals) -> None:
    source = small_source()
    rig = build_rig(source=source, openai=FakeOpenAI(verify_default=by_episode(source, table)))
    outcome = await _run(rig)
    by_pair = {(c.season, c.in_season_no): c.episode_ordinal for c in source.chunks}
    chosen = {by_pair[pair] for pair in outcome.candidates}
    if expected_ordinals is None:
        partial_sent = [o for o in _searched_order(outcome) if table.get(o) == "partial"]
        assert chosen == set(partial_sent[:3]) and len(chosen) == 3
    else:
        assert chosen == expected_ordinals


@pytest.mark.engine_case(2)
async def test_run_candidates_follow_episode_score_not_llm_response_order() -> None:
    source = small_source()
    openai = FakeOpenAI()
    rig = build_rig(source=source, openai=openai)

    def reversed_supported(data):
        return [(c["label"], "supported") for c in reversed(data["candidates"])]

    openai.verify_default = reversed_supported
    outcome = await _run(rig)
    by_pair = {(c.season, c.in_season_no): c.episode_ordinal for c in source.chunks}
    assert [by_pair[p] for p in outcome.candidates] == _searched_order(outcome)[:3]


# ── ④ 응답 해석 ─────────────────────────────────────────────────────


@pytest.mark.engine_case(3)
async def test_run_drops_unknown_labels_and_verdicts() -> None:
    openai = FakeOpenAI().script(
        "verify",
        verify_reply(("C1", "supported"), ("C99", "supported"), ("C2", "maybe"), ("C3", "partial")),
    )
    rig = build_rig(openai=openai)
    tracer = rig.tracer()
    outcome = await _run(rig, tracer=tracer)
    verdicts = {v.episode_ordinal: v.verdict for v in outcome.verdicts}
    order = _searched_order(outcome)
    assert verdicts[order[0]] == "supported"
    assert verdicts[order[1]] == "insufficient"  # 모르는 판정은 버림 → 빠진 판정
    assert len(outcome.candidates) == 1  # C99는 후보가 될 수 없다
    verify_obs = next(o for o in tracer.observations if o["body"]["name"] == "recall:verify")
    assert verify_obs["body"]["output"]["dropped"] == 2


@pytest.mark.engine_case(4)
async def test_run_missing_verdicts_are_insufficient() -> None:
    openai = FakeOpenAI().script("verify", verify_reply(("C2", "supported")))
    rig = build_rig(openai=openai)
    outcome = await _run(rig)
    verdicts = [v.verdict for v in outcome.verdicts]
    assert len(verdicts) >= 3
    assert verdicts[1] == "supported"
    assert all(v == "insufficient" for i, v in enumerate(verdicts) if i != 1)


@pytest.mark.engine_case(27)
@pytest.mark.parametrize(
    ("pairs", "expected"),
    [
        ((("C1", "supported"), ("C1", "contradicted")), "insufficient"),
        ((("C1", "partial"), ("C1", "partial")), "partial"),
    ],
    ids=["conflicting", "same-twice"],
)
async def test_run_duplicate_label_resolves_only_when_verdicts_agree(pairs, expected) -> None:
    openai = FakeOpenAI().script("verify", verify_reply(*pairs))
    rig = build_rig(openai=openai)
    outcome = await _run(rig)
    assert outcome.verdicts[0].verdict == expected


@pytest.mark.engine_case(5)
async def test_run_verify_request_has_labels_from_c1_and_no_numbers_titles_or_keys() -> None:
    source = small_source()
    openai = FakeOpenAI()
    rig = build_rig(source=source, openai=openai)
    outcome = await _run(rig)
    data = openai.verify_data()
    labels = [c["label"] for c in data["candidates"]]
    assert labels == [f"C{i}" for i in range(1, len(outcome.searched) + 1)]
    assert set(data) == {"messages", "searchQuery", "candidates"}
    assert all(set(c) == {"label", "evidence"} for c in data["candidates"])
    body_text = json.dumps(openai.calls("verify")[-1], ensure_ascii=False)
    for c in source.chunks:
        assert c.chunk_key not in body_text
    for title in ("태엽 과수원", "The Clockwork Orchard"):
        assert title not in body_text
    for key in ("episodeOrdinal", "episode_ordinal", "season", "inSeasonNo", "chunkKey", "chunk_key"):
        assert key not in body_text


@pytest.mark.engine_case(6)
async def test_run_candidates_are_view_season_and_in_season_numbers() -> None:
    source = small_source()
    rig = build_rig(source=source, openai=FakeOpenAI(verify_default=by_episode(source, {5: "supported"})))
    outcome = await _run(rig)
    assert outcome.candidates == [(2, 2)]  # 통산 5화 = 시즌 2의 2화(뷰의 회차 축)


# ── ① 주제 밖·발화 순서 ─────────────────────────────────────────────


@pytest.mark.engine_case(7)
async def test_run_off_topic_stops_after_topic() -> None:
    openai = FakeOpenAI().script("topic", topic_reply("off_topic"))
    rig = build_rig(openai=openai)
    outcome = await _run(rig, rig.input("How do I cook ramen?"))
    assert (openai.count("embed"), openai.count("verify")) == (0, 0)
    assert rig.source.calls["vector"] == 0 and rig.source.calls["corpus"] == 0
    assert outcome.topic == "off_topic"
    assert outcome.candidates == [] and outcome.searched == [] and outcome.verdicts == []
    assert outcome.search_query is None
    assert outcome.prompt_hashes == {"topic": prompt_hash(TOPIC)}
    assert set(outcome.models) == {"topic"}


@pytest.mark.engine_case(8)
async def test_run_previous_utterances_oldest_first_then_current() -> None:
    openai = FakeOpenAI()
    rig = build_rig(openai=openai)
    inp = rig.input("she fixes the gate", utterances=["first memory", "second memory"])
    await _run(rig, inp)
    topic = openai.topic_data()
    assert topic["previousMessages"] == ["first memory", "second memory"]
    assert topic["currentMessage"] == "she fixes the gate"
    assert openai.verify_data()["messages"] == ["first memory", "second memory", "she fixes the gate"]


# ── 형식 위반·거부 ─────────────────────────────────────────────────


@pytest.mark.engine_case(9)
async def test_run_related_with_empty_query_retries_once_then_raises() -> None:
    openai = FakeOpenAI().script("topic", topic_reply("related", "  "), topic_reply("related", ""))
    rig = build_rig(openai=openai)
    with pytest.raises(FormatViolation):
        await _run(rig)
    assert openai.count("topic") == 2
    assert openai.count("embed") == 0


@pytest.mark.engine_case(9)
async def test_run_broken_verify_json_retries_once_then_raises_not_zero_candidates() -> None:
    broken = Reply(body=responses_body(text='{"episodes": [{"label": "C1", '))
    openai = FakeOpenAI().script("verify", broken, broken)
    rig = build_rig(openai=openai)
    with pytest.raises(FormatViolation):
        await _run(rig)
    assert openai.count("verify") == 2
    assert rig.metrics.count(t.RETRY, call="verify", reason="format") == 2


@pytest.mark.engine_case(9)
async def test_run_format_violation_then_valid_reply_succeeds() -> None:
    openai = FakeOpenAI().script("topic", topic_reply("related", ""), topic_reply("related", "gate repair"))
    rig = build_rig(openai=openai)
    outcome = await _run(rig)
    assert outcome.search_query == "gate repair"
    assert rig.clock.slept == [0.5]


@pytest.mark.engine_case(10)
async def test_run_refusal_is_treated_as_format_violation() -> None:
    refusal = Reply(body=responses_body(refusal=True))
    openai = FakeOpenAI().script("verify", refusal, refusal)
    rig = build_rig(openai=openai)
    with pytest.raises(FormatViolation) as info:
        await _run(rig)
    assert info.value.reason == "refusal"
    assert openai.count("verify") == 2


# ── 미지원 작품(SD-14) ──────────────────────────────────────────────


@pytest.mark.engine_case(14)
async def test_run_rows_only_for_other_model_is_corpus_unavailable_without_ai_calls() -> None:
    source = small_source()
    for c in source.chunks:
        c.model = "gemini-embedding-001"
    openai = FakeOpenAI()
    rig = build_rig(source=source, openai=openai)
    with pytest.raises(CorpusUnavailable):
        await _run(rig)
    assert openai.requests == []
    assert rig.metrics.count(t.CORPUS, event="unsupported") == 1
    assert rig.source.calls["glossary"] == 0


@pytest.mark.engine_case(15)
async def test_run_anime_without_rows_is_corpus_unavailable_without_ai_calls() -> None:
    openai = FakeOpenAI()
    rig = build_rig(openai=openai)
    with pytest.raises(CorpusUnavailable):
        await _run(rig, rig.input(anime_id=999))
    assert openai.requests == []


# ── 결과 모양·해시·트레이스 ──────────────────────────────────────────


@pytest.mark.engine_case(20)
@pytest.mark.parametrize(
    "path",
    ["off_topic", "supported", "partial", "none", "duplicate_tuple", "bad_axis"],
)
async def test_run_outcome_shape_on_every_path(path) -> None:
    source = small_source()
    table = {
        "supported": {1: "supported", 3: "supported", 5: "supported", 2: "supported"},
        "partial": {1: "partial", 3: "partial"},
        "none": {},
        "duplicate_tuple": {1: "supported", 5: "supported"},
        "bad_axis": {1: "supported", 5: "supported"},
        "off_topic": {},
    }[path]
    if path == "duplicate_tuple":  # 두 통산 회차가 같은 (시즌, 회차)로 변환되는 데이터 오류
        for c in source.chunks:
            if c.episode_ordinal == 5:
                c.season, c.in_season_no = 1, 1
    if path == "bad_axis":
        for c in source.chunks:
            if c.episode_ordinal == 5:
                c.season, c.in_season_no = 0, 2
    openai = FakeOpenAI(verify_default=by_episode(source, table))
    if path == "off_topic":
        openai.script("topic", topic_reply("off_topic"))
    rig = build_rig(source=source, openai=openai)
    tracer = rig.tracer()
    outcome = await _run(rig, tracer=tracer)
    assert check_outcome(outcome) is outcome
    assert len(outcome.candidates) <= 3
    assert len(set(outcome.candidates)) == len(outcome.candidates)
    assert all(s >= 1 and n >= 1 for s, n in outcome.candidates)
    assert CLUE_MARK not in json.dumps(dataclasses.asdict(outcome), ensure_ascii=False)
    assert "clueSummary" not in json.dumps(tracer.observations, ensure_ascii=False)
    assert CLUE_MARK not in json.dumps(tracer.observations, ensure_ascii=False)
    if path in ("duplicate_tuple", "bad_axis"):
        assert outcome.candidates == [(1, 1)]


@pytest.mark.engine_case(21)
async def test_run_prompt_hash_follows_prompt_body() -> None:
    rig = build_rig()
    outcome = await _run(rig)
    assert outcome.prompt_hashes == {"topic": prompt_hash(TOPIC), "verify": prompt_hash(VERIFY)}
    changed_topic = TOPIC[:-1] + ("!" if TOPIC[-1] != "!" else "?")
    changed = build_rig(topic_prompt=changed_topic, verify_prompt=VERIFY + " ")
    tracer = changed.tracer()
    outcome2 = await _run(changed, tracer=tracer)
    assert outcome2.prompt_hashes["topic"] == prompt_hash(changed_topic) != outcome.prompt_hashes["topic"]
    assert outcome2.prompt_hashes["verify"] != outcome.prompt_hashes["verify"]
    hashes = {
        o["body"]["name"]: o["body"]["metadata"]["promptHash"]
        for o in tracer.observations
        if "metadata" in o["body"]
    }
    assert hashes["recall:topic"] == outcome2.prompt_hashes["topic"]
    assert hashes["recall:verify"] == outcome2.prompt_hashes["verify"]
    assert changed.openai.calls("topic")[-1]["instructions"] == changed_topic


@pytest.mark.engine_case(23)
async def test_run_trace_uses_only_the_five_names_and_verify_input_has_labels_and_episodes() -> None:
    rig = build_rig()
    tracer = rig.tracer()
    outcome = await _run(rig, tracer=tracer)
    names = [o["body"]["name"] for o in tracer.observations]
    assert names == ["recall:topic", "recall:embed", "recall:search", "recall:verify", "recall:select"]
    assert set(names) == set(OBSERVATION_KINDS)
    assert rig.metrics.count("yris.recall.trace.failed") == 0
    verify = next(o for o in tracer.observations if o["body"]["name"] == "recall:verify")["body"]
    labels = verify["input"]["labels"]
    assert labels == {f"C{i}": e.episode_ordinal for i, e in enumerate(outcome.searched, start=1)}
    assert [c["label"] for c in verify["input"]["request"]["candidates"]] == list(labels)
    assert all("episodeOrdinal" in v for v in verify["output"]["verdicts"])
    search = next(o for o in tracer.observations if o["body"]["name"] == "recall:search")["body"]
    assert search["output"]["vector"]["hits"] > 0 and "statementMs" in search["output"]["vector"]
    assert search["output"]["episodes"][0]["chunkKeys"]


# ── 글로서리·빈 값·회차 축 ──────────────────────────────────────────


@pytest.mark.engine_case(19)
async def test_run_topic_input_carries_matched_glossary_hints_only() -> None:
    openai = FakeOpenAI()
    rig = build_rig(openai=openai)
    inp = rig.input("미라는 문을 고쳤어", utterances=["토빈이 봤어"], lang="ko")
    await _run(rig, inp)
    hints = openai.topic_data()["glossaryHints"]
    assert hints == [
        {"display_ko": "미라", "surface_en": "Mira"},
        {"display_ko": "토빈", "surface_en": "Tobin"},
    ]


@pytest.mark.engine_case(28)
@pytest.mark.parametrize(
    "titles",
    [None, AnimeTitles(title_english=None), AnimeTitles(title_english=""), AnimeTitles(title_english="  ")],
    ids=["no-row", "none", "empty", "blank"],
)
async def test_run_empty_title_passes_null_anime(titles: AnimeTitles | None) -> None:
    source = small_source()
    source.animes.pop(ANIME)
    if titles is not None:
        source.animes[ANIME] = titles
    openai = FakeOpenAI()
    rig = build_rig(source=source, openai=openai)
    await _run(rig)
    assert openai.topic_data()["anime"] is None


async def test_run_topic_anime_carries_english_title_only() -> None:
    openai = FakeOpenAI()
    rig = build_rig(openai=openai)
    await _run(rig)
    assert openai.topic_data()["anime"] == {"title_english": "The Clockwork Orchard"}


def test_anime_query_reads_english_title_only_not_tmdb_title_ko() -> None:
    assert SQL_ANIME.startswith("SELECT title_english FROM contract.v_recall_anime ")


@pytest.mark.engine_case(28)
async def test_run_display_ko_empty_row_matches_surface_en_only() -> None:
    source = small_source()
    source.glossaries[ANIME] = [GlossaryRow("7:character:hale", "Hale", "")]
    openai = FakeOpenAI()
    rig = build_rig(source=source, openai=openai)
    await _run(rig, rig.input("Hale 대장이 다리에서 싸웠어", lang="ko"))
    assert openai.topic_data()["glossaryHints"] == [{"display_ko": None, "surface_en": "Hale"}]


@pytest.mark.engine_case(28)
async def test_run_chunk_without_vector_is_bm25_only() -> None:
    source = small_source()
    lonely = chunk(ANIME, 9, 3, 1, 1, "EVIDENCE-BODY zeppelin zeppelin lighthouse keeper", embed=False)
    source.chunks.append(lonely)
    openai = FakeOpenAI(query="zeppelin lighthouse keeper")
    rig = build_rig(source=source, openai=openai)
    tracer = rig.tracer()
    outcome = await _run(rig, tracer=tracer)
    search = next(o for o in tracer.observations if o["body"]["name"] == "recall:search")["body"]["output"]
    fused_keys = [f["chunkKey"] for f in search["fused"]]
    assert lonely.chunk_key in fused_keys  # BM25 경로로 들어옴
    assert search["vector"]["hits"] == len(source.chunks) - 1  # 벡터 경로엔 없음
    assert 9 in _searched_order(outcome)


@pytest.mark.engine_case(26)
async def test_run_axis_change_with_same_keys_reloads_and_converts_with_new_value() -> None:
    source = small_source()
    openai = FakeOpenAI(verify_default=by_episode(source, {5: "supported"}))
    rig = build_rig(source=source, openai=openai)
    tracer = rig.tracer()
    first = await rig.engine.run(rig.input(), tracer)
    assert first.candidates == [(2, 2)]
    for c in source.chunks:
        if c.episode_ordinal == 5:
            c.in_season_no = 7
    second = await rig.engine.run(rig.input(), rig.tracer())
    await rig.aclose()
    assert second.candidates == [(2, 7)]
    assert rig.engine.cache.loads == 2
    assert rig.metrics.count(t.CORPUS, event="reload") == 2


@pytest.mark.engine_case(17)
async def test_run_same_fingerprint_reuses_cache_without_reload() -> None:
    rig = build_rig()
    await rig.engine.run(rig.input(), rig.tracer())
    await rig.engine.run(rig.input("the gate again"), rig.tracer())
    await rig.aclose()
    assert rig.engine.cache.loads == 1
    assert rig.source.calls["corpus"] == 1
    assert rig.source.calls["fingerprint"] == 2


# ── 지표 ────────────────────────────────────────────────────────────


async def test_run_emits_stage_topic_and_candidate_metrics_without_account_tags() -> None:
    source = small_source()
    rig = build_rig(source=source, openai=FakeOpenAI(verify_default=by_episode(source, {1: "supported"})))
    await _run(rig)
    stages = {e[3]["stage"] for e in rig.metrics.of(t.STAGE_DURATION)}
    assert stages == {"corpus", "context", "topic", "embed", "search", "verify", "select"}
    assert all(e[3]["status"] == "ok" for e in rig.metrics.of(t.STAGE_DURATION))
    assert rig.metrics.count(t.TOPIC, topic="related") == 1
    assert [e[2] for e in rig.metrics.of(t.CANDIDATES)] == [1]
    for _, _, _, tags in rig.metrics.events:
        assert not {"uid", "chatId", "chat_id", "userId"} & set(tags)


async def test_run_failed_stage_is_tagged_error() -> None:
    broken = Reply(status=400, body={"error": {"message": "bad"}})
    rig = build_rig(openai=FakeOpenAI().script("topic", broken))
    with pytest.raises(Exception):  # noqa: B017 — 비재시도 400
        await _run(rig)
    topic = [e for e in rig.metrics.of(t.STAGE_DURATION) if e[3]["stage"] == "topic"]
    assert topic[0][3]["status"] == "error"


async def test_run_closes_source_on_aclose() -> None:
    rig = build_rig()
    await rig.aclose()
    assert rig.source.closed


def test_memchunk_default_vector_has_configured_dimension() -> None:
    assert len(MemChunk(1, 1, 1, 1, "k", "text").vector) == 3072
