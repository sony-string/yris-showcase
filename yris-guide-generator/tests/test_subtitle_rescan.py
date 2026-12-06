"""파생이 끝난 회차의 결정적 사실 재처리 — 같은 파일 증명·결정적 축만 교체·모델 사실 불변·멱등.

대상: `pipeline.subtitle.rescan`. 실 LLM 0·실 DB 0(인메모리 저장소·페이크 소스). 자막 줄과 인물은 전부
합성이다. 「옛 배치」는 화자 표기가 붙은 줄을 통째로 훑던 옛 규칙이 남긴 모양 그대로 시드한다.
"""

from __future__ import annotations

from dataclasses import dataclass, replace

import pytest
from adapters.subs import SubsSourceError
from llm.prompts_subtitle import SubtitlePromptStore
from orchestration.job import EpisodeRange
from pipeline.subtitle.derive import SubtitleDeriveNode
from pipeline.subtitle.name_surface import surface_language
from pipeline.subtitle.records import EpisodeDeriveRecord, EpisodePresence, SubtitleFact
from pipeline.subtitle.rescan import (
    EpisodeStatus,
    FactRow,
    RescanOptions,
    SkipReason,
    WriteOutcome,
    rescan_episode,
    rescan_episodes,
    write_rescans,
)
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.builders import config_snapshot, make_spec
from tests.support.subtitle_support import (
    FakeEpisodeAxis,
    FakeLlm,
    FakeNameSurfaces,
    FakeSubtitleSource,
    derive_response,
    dialogue_rows,
    run_node_units,
    subtitle_config,
    subtitle_doc,
    timed_rows,
)

ANIME = 42
OLD = "old-version"


@dataclass(frozen=True)
class _Cast:
    entity_ref: str
    name_full: str
    name_native: str | None
    role: str = "SUPPORTING"
    alt_names: tuple[str, ...] = ()
    alt_spoiler_names: tuple[str, ...] = ()


_ZEX = _Cast("c:zex", "Zex", "ゼクス")
_MINA = _Cast("c:minami", "Minami Kawa", "カワ・ミナミ")
_NAMES = FakeNameSurfaces(["ゼクス", "カワ・ミナミ", "ミナミ"], cast=[_ZEX, _MINA])

# 표기 한 줄로만 ゼクス가 나오는 회차 — 옛 규칙은 그 표기를 대사로 훑어 이름을 열었다.
_LINES = ["静かな夜だ", "（ゼクス）まだ来ないのか", "ミナミが来たぞ", "風が強い"]


def _model(content, anchors, *, surface="", preview=False, ordinal=1, track="cc") -> SubtitleFact:
    return SubtitleFact(
        anime_id=ANIME,
        episode_ordinal=ordinal,
        fact_type="name_reveal" if surface else "event",
        content=content,
        track=track,
        max_episode_touched=ordinal,
        version_hash="",
        line_anchors=tuple(anchors),
        name_surface=surface,
        name_lang=surface_language(surface),
        is_preview=preview,
        evidence="model",
    )


def _old_scan(surface, line, *, preview=False, ordinal=1, track="cc", evidence="scan_mention"):
    return SubtitleFact(
        anime_id=ANIME,
        episode_ordinal=ordinal,
        fact_type="name_reveal",
        content=f"자막이 「{surface}」 표기로 이름을 부른다",
        track=track,
        max_episode_touched=ordinal,
        version_hash="",
        line_anchors=(line,),
        name_surface=surface,
        name_lang=surface_language(surface),
        is_preview=preview,
        evidence=evidence,
    )


def _seed(store, facts, *, ordinal=1, track="cc", line_count=4, status="ok", version=OLD):
    store.put_episode_derive(
        EpisodeDeriveRecord(
            anime_id=ANIME, episode_ordinal=ordinal, status=status, fact_count=len(facts),
            track=track, dialogue_line_count=line_count,
        )
    )
    store.put_facts(ANIME, ordinal, track, [replace(f, version_hash=version) for f in facts], version)


def _old_batch():
    return [
        _model("밤에 누군가를 기다린다", [4]),
        _old_scan("ゼクス", 2),
        _old_scan("ミナミ", 3),
    ]


def _source(lines=_LINES, *, track="cc", ordinal=1):
    return FakeSubtitleSource(docs={ordinal: subtitle_doc(lines, track=track)})


def _rescan(store, source=None, *, names=_NAMES, options=None, ordinal=1):
    return rescan_episode(
        ANIME, ordinal, store=store, source=source or _source(), names=names, options=options
    )


def _active(store, ordinal=1):
    return store.active_facts(ANIME, ordinal)


def _strip_version(facts):
    return sorted((replace(f, version_hash="") for f in facts), key=repr)


# ── 바뀌는 것과 안 바뀌는 것 ──────────────────────────────────────────
def test_dry_run_reports_the_label_only_name_and_writes_nothing() -> None:
    store = InMemorySubtitleStore()
    _seed(store, _old_batch())
    before = _active(store)

    (result,) = rescan_episodes(ANIME, [1], store=store, source=_source(), names=_NAMES)

    assert result.status is EpisodeStatus.CHANGED
    assert result.removed == (FactRow(surface="ゼクス", evidence="scan_mention", lines=(2,), preview=False),)
    assert result.added == ()
    assert result.old_version == OLD and result.new_version not in ("", OLD)
    assert _active(store) == before  # dry-run은 저장소를 건드리지 않는다


def test_write_replaces_only_the_deterministic_facts_and_keeps_model_facts_identical() -> None:
    store = InMemorySubtitleStore()
    _seed(store, _old_batch())
    (old_model,) = [f for f in _active(store) if f.evidence == "model"]

    (result,) = rescan_episodes(ANIME, [1], store=store, source=_source(), names=_NAMES, write=True)

    after = _active(store)
    assert {f.version_hash for f in after} == {result.new_version}
    (new_model,) = [f for f in after if f.evidence == "model"]
    assert new_model == replace(old_model, version_hash=result.new_version)  # 버전 지문 말고 전부 그대로
    assert [(f.name_surface, f.evidence, f.line_anchors) for f in after if f.name_surface] == [
        ("ミナミ", "scan_mention", (3,))
    ]


def test_a_second_run_changes_nothing_and_writes_nothing() -> None:
    store = InMemorySubtitleStore()
    _seed(store, _old_batch())
    (first,) = rescan_episodes(ANIME, [1], store=store, source=_source(), names=_NAMES, write=True)

    (second,) = rescan_episodes(ANIME, [1], store=store, source=_source(), names=_NAMES, write=True)

    assert second.status is EpisodeStatus.UNCHANGED
    assert (second.added, second.removed, second.new_version) == ((), (), "")
    assert {f.version_hash for f in _active(store)} == {first.new_version}


def test_write_leaves_the_derive_record_and_the_presence_rows_alone() -> None:
    store = InMemorySubtitleStore()
    _seed(store, _old_batch())
    presence = [EpisodePresence(ANIME, 1, "cc", "ゼクス", "speaker", "c:zex", 2)]
    store.put_presence(ANIME, 1, "cc", presence)
    record = store.episode_derive(ANIME, 1)

    rescan_episodes(ANIME, [1], store=store, source=_source(), names=_NAMES, write=True)

    assert store.episode_derive(ANIME, 1) == record  # 대사 줄 수는 다음 재처리의 지문이다
    assert store.presence_for(ANIME) == presence


def test_two_label_lines_become_speaker_evidence_in_place_of_the_old_scan() -> None:
    lines = ["（ゼクス）来たか", "風が強い", "（ゼクス）始めよう", "ミナミが来たぞ"]
    store = InMemorySubtitleStore()
    _seed(store, [_model("만남", [2]), _old_scan("ゼクス", 1), _old_scan("ミナミ", 4)])

    result = _rescan(store, _source(lines))

    assert result.removed == (FactRow("ゼクス", "scan_mention", (1,), False),)
    assert result.added == (FactRow("ゼクス", "scan_speaker", (1, 3), False),)


def test_a_speaker_name_new_to_the_episode_is_not_flagged_as_universe_growth() -> None:
    # 화자 표기 근거는 출연 목록에서 나온다 — 옛 사실에 없던 표기여도 표기 우주가 커진 몫이 아니다.
    lines = ["（ゼクス）来たか", "風が強い", "（ゼクス）始めよう", "ミナミが来たぞ"]
    store = InMemorySubtitleStore()
    _seed(store, [_model("만남", [2]), _old_scan("ミナミ", 4)])

    result = _rescan(store, _source(lines))

    assert result.added == (FactRow("ゼクス", "scan_speaker", (1, 3), False, growth=False),)


def test_rescanning_a_freshly_derived_episode_changes_nothing() -> None:
    # 재처리는 파생 노드와 같은 함수로 계산한다 — 지금 규칙으로 막 파생된 회차는 그대로여야 한다.
    store = InMemorySubtitleStore()
    source = _source()
    llm = FakeLlm([derive_response([("event", "밤에 누군가를 기다린다", [(4, "風が強い")])])])
    node = SubtitleDeriveNode(
        store=store, adapter=source, axis=FakeEpisodeAxis(aired=[1]), llm=llm,
        prompts=SubtitlePromptStore(), subtitle_config=subtitle_config(), names=_NAMES,
    )
    run_node_units(node, make_spec(anime_id=ANIME, episode_range=EpisodeRange(1, 1)), config_snapshot())
    derived = _active(store)

    result = _rescan(store, source)

    assert result.status is EpisodeStatus.UNCHANGED
    assert _strip_version(result.new_facts) == _strip_version(derived)


def test_a_fresh_speaker_fact_from_a_broken_label_is_proven_and_unchanged() -> None:
    # 끊긴 표기의 화자 근거는 앞 줄 번호에 앵커가 선다 — 같은 파일 증명이 그 줄을 줄 단위로만 읽으면 다음
    # 재처리가 표기 불일치로 그 회차를 건너뛴다.
    lines = ["（カワ･", "ミナミ）来たか", "（カワ・ミナミ）行こう", "風が強い"]
    store = InMemorySubtitleStore()
    source = _source(lines)
    llm = FakeLlm([derive_response([("event", "만남", [(4, "風が強い")])])])
    node = SubtitleDeriveNode(
        store=store, adapter=source, axis=FakeEpisodeAxis(aired=[1]), llm=llm,
        prompts=SubtitlePromptStore(), subtitle_config=subtitle_config(), names=_NAMES,
    )
    run_node_units(node, make_spec(anime_id=ANIME, episode_range=EpisodeRange(1, 1)), config_snapshot())
    speaker = [f for f in _active(store) if f.evidence == "scan_speaker"]

    result = _rescan(store, source)

    assert [(f.name_surface, f.line_anchors) for f in speaker] == [("カワ･ミナミ", (1, 3))]
    assert result.status is EpisodeStatus.UNCHANGED


def test_an_old_batch_converges_on_what_a_fresh_derive_produces() -> None:
    old = InMemorySubtitleStore()
    _seed(old, _old_batch())
    (result,) = rescan_episodes(ANIME, [1], store=old, source=_source(), names=_NAMES, write=True)

    fresh = InMemorySubtitleStore()
    llm = FakeLlm([derive_response([("event", "밤에 누군가를 기다린다", [(4, "風が強い")])])])
    node = SubtitleDeriveNode(
        store=fresh, adapter=_source(), axis=FakeEpisodeAxis(aired=[1]), llm=llm,
        prompts=SubtitlePromptStore(), subtitle_config=subtitle_config(), names=_NAMES,
    )
    run_node_units(node, make_spec(anime_id=ANIME, episode_range=EpisodeRange(1, 1)), config_snapshot())

    assert result.status is EpisodeStatus.CHANGED
    assert _strip_version(_active(old)) == _strip_version(_active(fresh))


# ── 대사 이름 조각 — 규칙 변경분 표시·앞 회차 확인 전달·확인 쓰기 ─────────────────────
_SEIKO = _Cast("c:seiko", "Seiko Shiratori", "白鳥星子")
_SEIKO_NAMES = FakeNameSurfaces(["ゼクス", "カワ・ミナミ", "ミナミ", "白鳥星子"], cast=[_ZEX, _MINA, _SEIKO])


def test_a_fragment_found_by_the_new_rule_is_marked_as_a_fragment_not_universe_growth() -> None:
    lines = ["静かな夜だ", "（ゼクス）まだ来ないのか", "ミナミが来たぞ", "カワさん、風が強い"]
    store = InMemorySubtitleStore()
    _seed(store, _old_batch())

    result = _rescan(store, _source(lines))

    assert FactRow("カワ", "scan_mention", (4,), False, growth=False, fragment=True) in result.added
    assert all(not row.growth for row in result.added)


def test_a_stored_fragment_fact_inside_a_whole_katakana_name_still_proves_the_same_file() -> None:
    # 조각 스캔은 전체명 안에서 불린 조각도 센다 — 구분자 없는 가타카나 전체명 안의 조각은 엄격 매처가 못
    # 잡으므로, 앵커 확인이 같은 판정을 쓰지 않으면 같은 파일을 「표기가 그 줄에 없다」로 건너뛴다.
    ruri = _Cast("c:ruri", "Rurika Ruriru", "ルリカルリル")
    names = FakeNameSurfaces(["ゼクス", "ミナミ", "ルリカルリル"], cast=[_ZEX, _MINA, ruri])
    lines = ["静かな夜だ", "ルリカルリルです", "ミナミが来たぞ", "風が強い"]
    store = InMemorySubtitleStore()
    _seed(store, [_model("밤", [4]), _old_scan("ルリカ", 2), _old_scan("ミナミ", 3)])

    result = _rescan(store, _source(lines), names=names)

    assert result.reason is not SkipReason.ANCHOR_MISMATCH
    assert result.status is not EpisodeStatus.SKIPPED


def _two_episode_reading_store():
    docs = {
        1: ["（白鳥(しらとり)星子(せいこ)）こんにちは", "ミナミが来たぞ", "静かだ", "風が強い"],
        2: ["白鳥が来た", "ミナミが来たぞ", "静かだ", "風が強い"],
    }
    store = InMemorySubtitleStore()
    for ordinal in (1, 2):
        batch = [_model("만남", [4], ordinal=ordinal), _old_scan("ミナミ", 2, ordinal=ordinal)]
        _seed(store, batch, ordinal=ordinal)
    source = FakeSubtitleSource(docs={n: subtitle_doc(lines, track="cc") for n, lines in docs.items()})
    return store, source


def test_confirmations_from_an_earlier_episode_are_passed_on_and_written() -> None:
    store, source = _two_episode_reading_store()

    first, second = rescan_episodes(ANIME, [1, 2], store=store, source=source, names=_SEIKO_NAMES, write=True)

    assert first.confirmations_changed is True
    assert {(c.surface, c.entity_ref) for c in first.confirmations} == {
        ("白鳥", "c:seiko"),
        ("星子", "c:seiko"),
    }
    assert FactRow("白鳥", "scan_mention", (1,), False, fragment=True) in second.added
    assert {(c.episode_ordinal, c.surface) for c in store.name_fragments(ANIME)} == {(1, "白鳥"), (1, "星子")}
    # 쓴 뒤에는 2화 하나만 다시 계산해도 저장된 1화 확인을 읽어 그대로다.
    assert _rescan(store, source, names=_SEIKO_NAMES, ordinal=2).status is EpisodeStatus.UNCHANGED


def test_a_dry_run_reports_changed_confirmations_without_writing_them() -> None:
    store, source = _two_episode_reading_store()

    first, _ = rescan_episodes(ANIME, [1, 2], store=store, source=source, names=_SEIKO_NAMES)

    assert first.confirmations_changed is True
    assert store.name_fragments(ANIME) == []


def test_confirmations_are_written_even_when_the_facts_of_that_episode_are_unchanged() -> None:
    # 사실은 그대로여도 확인만 바뀔 수 있다 — 뒤 회차의 조각 스캔이 그 확인을 읽는다.
    store, source = _two_episode_reading_store()
    rescan_episodes(ANIME, [1, 2], store=store, source=source, names=_SEIKO_NAMES, write=True)
    store.put_name_fragments(ANIME, 1, [])  # 확인만 잃은 상태

    first, second = rescan_episodes(ANIME, [1, 2], store=store, source=source, names=_SEIKO_NAMES)
    outcome = write_rescans(store, [first, second])

    assert (first.status, first.confirmations_changed) == (EpisodeStatus.UNCHANGED, True)
    assert second.status is EpisodeStatus.UNCHANGED  # 1화 확인은 이번 계산에서 넘겨받는다
    assert outcome == WriteOutcome(written=(), stale=(), confirmed=(1,))
    assert {c.surface for c in store.name_fragments(ANIME)} == {"白鳥", "星子"}


def test_confirmations_of_an_episode_rewritten_after_the_computation_are_not_overwritten() -> None:
    store, source = _two_episode_reading_store()
    results = rescan_episodes(ANIME, [1, 2], store=store, source=source, names=_SEIKO_NAMES)
    rewritten = [replace(f, version_hash="job-retry") for f in _active(store, 1)]
    store.put_facts(ANIME, 1, "cc", rewritten, "job-retry")  # 계산 뒤 잡이 1화를 다시 썼다

    outcome = write_rescans(store, results)

    assert 1 in outcome.stale
    assert 1 not in outcome.confirmed
    assert {c.episode_ordinal for c in store.name_fragments(ANIME)} == set()


def test_writing_stops_after_an_episode_whose_confirmations_changed_after_the_computation() -> None:
    # 2화는 계산 때 1화의 확인(「白鳥」)을 읽고 조각 사실을 만들었다. 그사이 잡이 1화를 다시 써서 1화의 확인이
    # 달라졌으면 2화를 쓰면 저장된 확인과 어긋난 사실이 남는다 — 2화부터 멈추고 다시 실행하면 새로 계산한다.
    store, source = _two_episode_reading_store()
    first, second = rescan_episodes(ANIME, [1, 2], store=store, source=source, names=_SEIKO_NAMES)
    rewritten = [replace(f, version_hash="job-retry") for f in _active(store, 1)]
    store.put_facts(ANIME, 1, "cc", rewritten, "job-retry")
    before = {f.version_hash for f in _active(store, 2)}

    outcome = write_rescans(store, [first, second])

    assert second.status is EpisodeStatus.CHANGED
    assert outcome == WriteOutcome(written=(), stale=(1,), stopped_at=2, stale_blocker=1)
    assert {f.version_hash for f in _active(store, 2)} == before


def test_writing_goes_on_after_a_rewritten_episode_whose_confirmations_are_the_same() -> None:
    # 다른 쓰기가 같은 확인을 남겼으면 뒤 회차의 계산은 그대로 맞다 — 멈출 까닭이 없다.
    store, source = _two_episode_reading_store()
    first, second = rescan_episodes(ANIME, [1, 2], store=store, source=source, names=_SEIKO_NAMES)
    rewritten = [replace(f, version_hash="job-retry") for f in _active(store, 1)]
    store.put_facts(ANIME, 1, "cc", rewritten, "job-retry")
    store.put_name_fragments(ANIME, 1, list(first.confirmations))

    outcome = write_rescans(store, [first, second])

    assert outcome == WriteOutcome(written=(2,), stale=(1,), stopped_at=None)


def test_rescanning_freshly_derived_episodes_with_fragments_changes_nothing() -> None:
    docs = {
        1: subtitle_doc(
            ["（白鳥(しらとり)星子(せいこ)）こんにちは", "ミナミが来たぞ", "静かだ", "風が強い"], track="cc"
        ),
        2: subtitle_doc(["白鳥が来た", "カワさん", "静かだ", "風が強い"], track="cc"),
    }
    store = InMemorySubtitleStore()
    source = FakeSubtitleSource(docs=docs)
    llm = FakeLlm([derive_response([("event", "만남", [(4, "風が強い")])])])
    node = SubtitleDeriveNode(
        store=store, adapter=source, axis=FakeEpisodeAxis(aired=[1, 2]), llm=llm,
        prompts=SubtitlePromptStore(), subtitle_config=subtitle_config(), names=_SEIKO_NAMES,
    )
    run_node_units(node, make_spec(anime_id=ANIME, episode_range=EpisodeRange(1, 2)), config_snapshot())

    results = rescan_episodes(ANIME, [1, 2], store=store, source=source, names=_SEIKO_NAMES)

    assert [(r.status, r.confirmations_changed) for r in results] == [
        (EpisodeStatus.UNCHANGED, False),
        (EpisodeStatus.UNCHANGED, False),
    ]
    assert {f.name_surface for f in _active(store, 2) if f.name_surface} == {"白鳥", "カワ"}


# ── 같은 파일 증명 — 하나라도 어긋나면 건너뛴다 ─────────────────────────
class _FailingSource(FakeSubtitleSource):
    def fetch_subtitle(self, anime_id, episode_ordinal):
        raise SubsSourceError("모사 조회 실패")


def _skip_case(case: str):
    store = InMemorySubtitleStore()
    source = _source()
    if case == "no_record":
        pass
    elif case == "not_derived":
        _seed(store, _old_batch(), status="fallback")
    elif case == "line_count_unrecorded":
        _seed(store, _old_batch(), line_count=0)  # 줄 수를 기록하기 전의 파생
    elif case == "no_facts":
        _seed(store, [])
    elif case == "multi_track":
        _seed(store, _old_batch())
        other = replace(_old_scan("ミナミ", 3, track="plain"), version_hash="p")
        store.put_facts(ANIME, 1, "plain", [other], "p")
    elif case == "source_absent":
        _seed(store, _old_batch())
        source = FakeSubtitleSource(docs={})
    elif case == "source_error":
        _seed(store, _old_batch())
        source = _FailingSource(docs={1: subtitle_doc(_LINES, track="cc")})
    elif case == "track_mismatch":
        _seed(store, _old_batch())
        source = _source(track="plain")
    elif case == "line_count_mismatch":
        _seed(store, _old_batch(), line_count=99)
    elif case == "anchor_mismatch":
        _seed(store, [_model("기다림", [4]), _old_scan("ミナミ", 1)])
    elif case == "unprovable":
        _seed(store, [_model("기다림", [4])])
    elif case == "model_anchor_out_of_range":
        _seed(store, [_model("기다림", [9]), _old_scan("ミナミ", 3)])
    return store, source


@pytest.mark.parametrize(
    "case",
    [
        "no_record",
        "not_derived",
        "line_count_unrecorded",
        "no_facts",
        "multi_track",
        "source_absent",
        "source_error",
        "track_mismatch",
        "line_count_mismatch",
        "anchor_mismatch",
        "unprovable",
        "model_anchor_out_of_range",
    ],
    ids=lambda case: case,
)
def test_an_episode_whose_file_cannot_be_proven_the_same_is_skipped_and_not_written(case: str) -> None:
    store, source = _skip_case(case)
    before = _active(store)

    (result,) = rescan_episodes(ANIME, [1], store=store, source=source, names=_NAMES, write=True)

    assert result.status is EpisodeStatus.SKIPPED
    assert result.reason is SkipReason(case)
    assert _active(store) == before


def test_the_skip_detail_names_the_mismatch_without_subtitle_text() -> None:
    store, source = _skip_case("anchor_mismatch")

    result = _rescan(store, source)

    assert result.detail == "ミナミ@[1]"
    assert all(line not in result.detail for line in _LINES)


# ── 쓰기 — 계산을 다 끝낸 뒤, 쓰기 직전마다 잡과 활성 버전을 다시 본다 ─────────────
def _two_changed_episodes():
    store = InMemorySubtitleStore()
    for ordinal in (1, 2):
        _seed(store, [replace(f, episode_ordinal=ordinal) for f in _old_batch()], ordinal=ordinal)
    source = FakeSubtitleSource(docs={n: subtitle_doc(_LINES, track="cc") for n in (1, 2)})
    results = rescan_episodes(ANIME, [1, 2], store=store, source=source, names=_NAMES)
    return store, results


def test_writing_stops_at_the_episode_where_a_job_appears() -> None:
    store, results = _two_changed_episodes()
    answers = iter([True, False])  # 1화를 쓰기 전에는 잡이 없고, 2화를 쓰기 전에 잡이 들어온다

    outcome = write_rescans(store, results, proceed=lambda: next(answers))

    assert outcome == WriteOutcome(written=(1,), stale=(), stopped_at=2)
    assert {f.version_hash for f in _active(store, 1)} == {results[0].new_version}
    assert {f.version_hash for f in _active(store, 2)} == {OLD}


def test_an_episode_changed_after_the_computation_is_not_overwritten() -> None:
    store, results = _two_changed_episodes()
    rewritten = [replace(f, version_hash="job-retry") for f in _active(store, 2)]
    store.put_facts(ANIME, 2, "cc", rewritten, "job-retry")  # 계산 뒤 잡이 2화를 다시 썼다
    seen: list[int] = []

    outcome = write_rescans(store, results, on_written=lambda result: seen.append(result.episode))

    assert outcome == WriteOutcome(written=(1,), stale=(2,), stopped_at=None)
    assert seen == [1]
    assert {f.version_hash for f in _active(store, 2)} == {"job-retry"}


class _BreakingSource(FakeSubtitleSource):
    def fetch_subtitle(self, anime_id, episode_ordinal):
        if episode_ordinal == 2:
            raise RuntimeError("모사 축 오류")
        return super().fetch_subtitle(anime_id, episode_ordinal)


def test_a_failure_while_computing_writes_nothing() -> None:
    # 계산을 다 끝낸 뒤에 쓴다 — 2화 계산이 깨지면 1화도 쓰이지 않는다.
    store = InMemorySubtitleStore()
    for ordinal in (1, 2):
        _seed(store, [replace(f, episode_ordinal=ordinal) for f in _old_batch()], ordinal=ordinal)
    source = _BreakingSource(docs={n: subtitle_doc(_LINES, track="cc") for n in (1, 2)})

    with pytest.raises(RuntimeError):
        rescan_episodes(ANIME, [1, 2], store=store, source=source, names=_NAMES, write=True)

    assert {f.version_hash for f in _active(store, 1)} == {OLD}


# ── 모델 사실 — 기본은 손대지 않고, 소급 검사는 옵션으로만 ─────────────────
def _label_only_batch():
    return [_model("ゼクス라는 이름이 나온다", [2], surface="ゼクス"), _old_scan("ミナミ", 3)]


def test_a_model_name_only_in_a_speaker_label_is_counted_but_kept_by_default() -> None:
    store = InMemorySubtitleStore()
    _seed(store, _label_only_batch())
    before = _active(store)

    (result,) = rescan_episodes(ANIME, [1], store=store, source=_source(), names=_NAMES, write=True)

    assert result.status is EpisodeStatus.UNCHANGED
    assert (result.model.label_only, result.model.label_only_stripped) == (1, 0)
    assert _active(store) == before


def test_the_label_only_check_strips_only_the_surface_when_enabled() -> None:
    store = InMemorySubtitleStore()
    _seed(store, _label_only_batch())
    options = RescanOptions(strip_label_only_model_surfaces=True)

    (result,) = rescan_episodes(
        ANIME, [1], store=store, source=_source(), names=_NAMES, options=options, write=True
    )

    assert result.status is EpisodeStatus.CHANGED
    assert result.model.label_only_stripped == 1
    (model,) = [f for f in _active(store) if f.evidence == "model"]
    assert (model.content, model.name_surface, model.name_lang) == ("ゼクス라는 이름이 나온다", "", "")
    assert model.line_anchors == (2,)


def test_a_model_name_cited_only_inside_a_longer_word_is_counted_like_a_label_only_name() -> None:
    # 「上腕二頭キング」은 결정적 스캔이 세지 않는 합성어다 — 그 줄을 근거로 든 옛 모델 사실도 같은 판정으로
    # 세고, 옵션을 켰을 때만 표기를 비운다.
    lines = ["静かな夜だ", "上腕二頭キング!", "ミナミが来たぞ", "風が強い"]
    store = InMemorySubtitleStore()
    _seed(store, [_model("キング이라는 이름이 나온다", [2], surface="キング"), _old_scan("ミナミ", 3)])
    options = RescanOptions(strip_label_only_model_surfaces=True)

    (result,) = rescan_episodes(
        ANIME, [1], store=store, source=_source(lines), names=_NAMES, options=options, write=True
    )

    assert (result.model.label_only, result.model.label_only_stripped) == (1, 1)
    (model,) = [f for f in _active(store) if f.evidence == "model"]
    assert (model.content, model.name_surface) == ("キング이라는 이름이 나온다", "")


# ── 표기 우주 — 커진 몫은 표시하고, 옵션이면 뺀다 ───────────────────────
_GROWN_LINES = ["静かな夜だ", "（ゼクス）まだ来ないのか", "ミナミが来たぞ", "カワナミが見ている"]


def test_a_name_found_only_because_the_universe_grew_is_flagged_as_growth() -> None:
    store = InMemorySubtitleStore()
    _seed(store, [_model("기다림", [1]), _old_scan("ミナミ", 3)])
    names = FakeNameSurfaces(["ミナミ", "カワナミ"], cast=[_MINA])

    result = _rescan(
        store, _source(_GROWN_LINES), names=names, options=RescanOptions(frozen_universe=False)
    )

    assert result.added == (FactRow("カワナミ", "scan_mention", (4,), False, growth=True),)


def test_the_universe_is_frozen_to_the_old_surfaces_by_default() -> None:
    # 커진 우주가 새로 잡는 대사 근거는 이름 공개를 앞당기고 다음 잡이 반영하면 되돌릴 수 없다 — 기본은 뺀다.
    store = InMemorySubtitleStore()
    _seed(store, [_model("기다림", [1]), _old_scan("ミナミ", 3)])
    names = FakeNameSurfaces(["ミナミ", "カワナミ"], cast=[_MINA])

    result = _rescan(store, _source(_GROWN_LINES), names=names)

    assert result.status is EpisodeStatus.UNCHANGED


# ── 회차 경계 — 결정적 사실의 예고 판정은 지금 경계로, 모델 사실은 그대로 ─────────
def _ending_lines() -> list[str]:
    """400줄 SDH/CC 트랙 — 꼬리 안 본편 대사가 표지 낱말을 품고(345줄), 엔딩(380~382줄) 뒤에 예고가 온다."""
    placed = {345: "犯人から予告状が届いた", 350: "ミナミが来たぞ", 380: "♪～", 382: "～♪", 383: "次回予告"}
    return [placed.get(n, f"本編の台詞その{n}") for n in range(1, 401)]


def test_deterministic_preview_flags_follow_the_ending_anchored_preview_start() -> None:
    # 옛 규칙은 꼬리 안 첫 표지(345줄)부터 예고로 잘랐다 — 엔딩 기준점이 있으면 예고는 383줄부터다.
    store = InMemorySubtitleStore()
    _seed(
        store,
        [_model("예고장 사건", [360], preview=True), _old_scan("ミナミ", 350, preview=True)],
        line_count=400,
    )

    (result,) = rescan_episodes(
        ANIME, [1], store=store, source=_source(_ending_lines()), names=_NAMES, write=True
    )

    assert result.removed == (FactRow("ミナミ", "scan_mention", (350,), True),)
    # 「ミナミ」는 カワ・ミナミ의 이름 조각이라 조각 스캔이 잡는다(전체 표기 스캔 대상에서 빠진다).
    assert result.added == (FactRow("ミナミ", "scan_mention", (350,), False, fragment=True),)
    assert result.bounds["preview_start"] == 383
    assert result.model.preview_drift == 1
    (model,) = [f for f in _active(store) if f.evidence == "model"]
    assert model.is_preview is True  # 모델 사실의 예고 판정은 이 명령이 바꾸지 않는다


def test_a_legacy_scan_row_left_as_model_evidence_is_treated_as_deterministic() -> None:
    # 근거 축 열이 생긴 뒤에도 옛 코드가 쓴 스캔 행은 기본값(모델)으로 들어간다 — 고정 문구로 알아본다.
    store = InMemorySubtitleStore()
    _seed(store, [_model("기다림", [4]), _old_scan("ミナミ", 3, evidence="model")])

    (result,) = rescan_episodes(ANIME, [1], store=store, source=_source(), names=_NAMES, write=True)

    assert result.status is EpisodeStatus.CHANGED
    assert result.model.kept == 1
    assert [(f.name_surface, f.evidence) for f in _active(store) if f.name_surface] == [
        ("ミナミ", "scan_mention")
    ]


def test_episodes_are_processed_in_order_and_only_changed_ones_are_written() -> None:
    store = InMemorySubtitleStore()
    _seed(store, _old_batch(), ordinal=1)
    _seed(store, [_model("기다림", [4], ordinal=2), _old_scan("ミナミ", 3, ordinal=2)], ordinal=2)
    source = FakeSubtitleSource(docs={n: subtitle_doc(_LINES, track="cc") for n in (1, 2)})

    results = rescan_episodes(ANIME, [1, 2, 3], store=store, source=source, names=_NAMES, write=True)

    assert [(r.episode, r.status) for r in results] == [
        (1, EpisodeStatus.CHANGED),
        (2, EpisodeStatus.UNCHANGED),
        (3, EpisodeStatus.SKIPPED),
    ]
    assert {f.version_hash for f in _active(store, 2)} == {OLD}


# ── 엔딩 뒤 구간 — 결정적 사실에서 빠지고, 모델 사실은 세기만 한다 ─────────────
def _post_ending_lines(placed: dict[int, str]) -> list[str]:
    """200줄 SDH/CC 트랙 — 엔딩 150~152줄(151줄은 곡 위로 깔린 본편 대사), 153줄부터 엔딩 뒤 구간."""
    merged = {150: "♪～", 151: "見送る台詞", 152: "～♪", **placed}
    return [merged.get(n, f"本編の台詞その{n}") for n in range(1, 201)]


def test_the_post_ending_tail_leaves_the_deterministic_facts_and_is_counted_for_model_facts() -> None:
    lines = _post_ending_lines({100: "ゼクスが来たぞ", 170: "ミナミが来る"})
    store = InMemorySubtitleStore()
    tail_model = _model("덤 코너", [170])
    _seed(
        store,
        [_model("본편 사건", [1]), tail_model, _old_scan("ゼクス", 100), _old_scan("ミナミ", 170)],
        line_count=200,  # 옛 파생은 파일 전체를 셌다
    )

    (result,) = rescan_episodes(
        ANIME, [1], store=store, source=_source(lines), names=_NAMES, write=True
    )

    assert result.line_count_basis == "full"
    assert result.removed == (FactRow("ミナミ", "scan_mention", (170,), False),)
    assert result.bounds["post_ending_start"] == 153
    assert result.model.outside_view == 1
    assert replace(tail_model, version_hash=result.new_version) in _active(store)  # 모델 사실은 남긴다


def test_a_fresh_derive_that_cut_the_tail_is_proven_by_its_body_line_count() -> None:
    # 엔딩 뒤를 잘라 넘기는 파생은 남긴 앞부분의 줄 수를 기록한다 — 재처리는 그 수로도 같은 파일을 알아본다.
    lines = _post_ending_lines({100: "ゼクスが来たぞ"})
    store = InMemorySubtitleStore()
    source = _source(lines)
    llm = FakeLlm([derive_response([("event", "본편 사건", [(1, "本編の台詞その1")])])])
    node = SubtitleDeriveNode(
        store=store, adapter=source, axis=FakeEpisodeAxis(aired=[1]), llm=llm,
        prompts=SubtitlePromptStore(), subtitle_config=subtitle_config(), names=_NAMES,
    )
    run_node_units(node, make_spec(anime_id=ANIME, episode_range=EpisodeRange(1, 1)), config_snapshot())

    result = _rescan(store, source)

    assert store.episode_derive(ANIME, 1).dialogue_line_count == 152
    assert (result.status, result.line_count_basis) == (EpisodeStatus.UNCHANGED, "body")


# ── 시각으로 잡은 엔딩 — 재처리도 같은 경계 함수로 뒤 블록의 결정적 사실을 다음 화로 미룬다 ─────────────
def test_a_timed_ending_defers_the_tail_scan_facts_and_leaves_the_model_facts_as_they_were() -> None:
    body = dialogue_rows(0.0, 300)
    rows = [(a, b, "ゼクスが来たぞ" if n == 100 else t) for n, (a, b, t) in enumerate(body, start=1)]
    rows += [(1289.0, 1290.0, "次の話の台詞"), (1290.5, 1291.5, "ミナミが来る")]
    lines, cues = timed_rows(rows)
    store = InMemorySubtitleStore()
    old = [
        _model("본편 사건", [1], track="plain"),
        _model("예고 장면", [301], track="plain"),
        _old_scan("ゼクス", 100, track="plain"),
        _old_scan("ミナミ", 302, track="plain"),
    ]
    _seed(store, old, track="plain", line_count=302)
    source = FakeSubtitleSource(docs={1: subtitle_doc(lines, track="plain", cues=cues)})

    (result,) = rescan_episodes(ANIME, [1], store=store, source=source, names=_NAMES, write=True)

    assert result.line_count_basis == "full"  # 잘라내지 않으므로 파일 전체 줄 수 그대로다
    assert result.removed == (FactRow("ミナミ", "scan_mention", (302,), False),)
    assert result.added == (FactRow("ミナミ", "scan_mention", (302,), True, fragment=True),)
    bounds = result.bounds
    assert (bounds["ending_source"], bounds["preview_start"]) == ("timing", 301)
    assert bounds["post_ending_start"] is None
    assert (result.model.preview_drift, result.model.outside_view) == (1, 0)  # 모델 사실의 예고 판정은 그대로
