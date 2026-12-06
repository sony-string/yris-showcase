"""`retract-synopsis` — 받아들인 자막 줄거리 판의 활성을 사람이 내린다(판은 남기고, 다음 잡이 다시 만든다).

대상: `pipeline.synopsis_cli`. 인메모리 줄거리 저장소·수집 저장소만 쓴다(DB 0·LLM 0). 문장은 합성 영어다.
한 번 받아들인 줄거리가 이름 근거로 굳어 규칙 수정·정체 별칭 이동·뒤늦게 찾은 누출로도 거둘 수 없던 것이 이
명령이 막는 실패다.
"""

from __future__ import annotations

from dataclasses import replace

import pytest
from pipeline.collect.plot_basis import PLOT_BASIS_SUBTITLE, REASON_THIN_WIKI_PLOT, PlotBasisDecision
from pipeline.collect.store import InMemoryCollectStore
from pipeline.plot_source import PlotSourceResolver
from pipeline.subtitle.synopsis.node import RULE_VERSION
from pipeline.subtitle.synopsis.store_memory import InMemorySynopsisStore
from pipeline.synopsis_cli import EXIT_FAILED, EXIT_JOB_ACTIVE, EXIT_USAGE, RetractDeps, main, select_targets

from tests.support.synopsis_records import ANIME, accepted_record


def _store(*records) -> InMemorySynopsisStore:
    store = InMemorySynopsisStore()
    for record in records:
        store.put_accepted(record)
    return store


def _texts(record, texts: tuple[str, ...]):
    sentences = tuple(replace(s, text=t) for s, t in zip(record.accepted_sentences, texts, strict=False))
    return replace(record, sentences=sentences)


def _record(ordinal: int, *, rule: str = RULE_VERSION, texts: tuple[str, ...] = ()):
    record = accepted_record(ordinal, rule_version=rule)
    return _texts(record, texts) if texts else record


def _deps(store, *, active: bool = False) -> RetractDeps:
    return RetractDeps(store=store, job_active=lambda anime: active)


def test_dry_run_lists_the_active_versions_in_the_range_and_writes_nothing(capsys) -> None:
    store = _store(_record(3), _record(4), _record(9))

    code = main(["--anime-id", str(ANIME), "--episode-range", "3-4"], deps=_deps(store))

    out = capsys.readouterr().out
    assert code == 0
    assert "3화 판 1" in out and "4화 판 1" in out and "9화" not in out
    assert "dry-run" in out
    assert sorted(store.actives(ANIME)) == [3, 4, 9]


def test_write_lowers_the_chosen_versions_and_keeps_them_stored(capsys) -> None:
    store = _store(_record(3), _record(4))

    code = main(["--anime-id", str(ANIME), "--episode-range", "3-3", "--write"], deps=_deps(store))

    assert code == 0
    assert store.active(ANIME, 3) is None
    assert store.latest(ANIME, 3).version == 1  # 판은 남는다
    assert store.active(ANIME, 4) is not None
    assert "3화 판 1 활성을 내렸다" in capsys.readouterr().out


def test_stale_rules_picks_only_versions_made_under_an_older_rule_generation() -> None:
    actives = _store(_record(3, rule="synopsis-rules-1"), _record(4)).actives(ANIME)

    targets = select_targets(actives, (1, 10), stale_rules=True)

    assert [(t.episode, t.version) for t in targets] == [(3, 1)]
    assert any("synopsis-rules-1" in reason for reason in targets[0].reasons)


def test_word_picks_only_versions_whose_accepted_sentences_carry_the_word() -> None:
    leaked = _record(3, texts=("Shin learned that Slur had put a bounty on him.", "The shop reopened."))
    clean = _record(4, texts=("Slurred speech was heard.", "The shop closed."))
    actives = _store(leaked, clean).actives(ANIME)

    targets = select_targets(actives, (1, 10), words=["slur"])

    assert [(t.episode, t.word_sentences) for t in targets] == [(3, (1,))]


def test_a_queued_or_running_job_refuses_the_write(capsys) -> None:
    store = _store(_record(3))

    args = ["--anime-id", str(ANIME), "--episode-range", "3-3", "--write"]

    code = main(args, deps=_deps(store, active=True))

    assert code == EXIT_JOB_ACTIVE
    assert store.active(ANIME, 3) is not None


def test_a_version_replaced_in_the_meantime_is_not_touched() -> None:
    store = _store(_record(3))

    class _Racing:
        """고른 뒤·쓰기 전에 다른 판이 활성이 된 저장소."""

        def actives(self, anime_id):
            chosen = store.actives(anime_id)
            store.put_accepted(_record(3))
            return chosen

        def deactivate(self, anime_id, episode_ordinal, version):
            return store.deactivate(anime_id, episode_ordinal, version)

    code = main(
        ["--anime-id", str(ANIME), "--episode-range", "3-3", "--write"],
        deps=RetractDeps(store=_Racing(), job_active=lambda anime: False),
    )

    assert code == EXIT_FAILED
    assert store.active(ANIME, 3).version == 2


def test_nothing_chosen_is_not_an_error(capsys) -> None:
    code = main(["--anime-id", str(ANIME), "--episode-range", "1-2"], deps=_deps(_store(_record(3))))

    assert code == 0
    assert "없다" in capsys.readouterr().out


@pytest.mark.parametrize("value", ["5", "4-2", "0-3", "a-b"], ids=["single", "reversed", "zero", "letters"])
def test_a_broken_episode_range_is_a_usage_error(value: str) -> None:
    assert main(["--anime-id", "1", "--episode-range", value], deps=_deps(_store())) == EXIT_USAGE


def test_after_retraction_the_prose_axes_stop_reading_the_version() -> None:
    collect = InMemoryCollectStore()
    collect.record_plot_basis(
        PlotBasisDecision(
            anime_id=ANIME, episode_ordinal=3, basis=PLOT_BASIS_SUBTITLE, reason=REASON_THIN_WIKI_PLOT,
            wiki_english_chars=300, threshold_chars=1500,
        )
    )
    record = replace(
        _record(3, texts=("Shin learned that Slur had put a bounty on him.",)),
        basis_decided_at=collect.get_plot_basis(ANIME, 3).decided_at,
    )
    store = _store(record)
    resolver = PlotSourceResolver(collect=collect, synopsis=store)
    assert "Slur" in resolver.prose_by_episode(ANIME, (3,))[0][1]

    assert main(["--anime-id", str(ANIME), "--episode-range", "3-3", "--write"], deps=_deps(store)) == 0

    # 이름 정책 줄거리 축·정합 스캔·원천 이름 목록이 읽는 합집합에서 거둔 판이 빠진다.
    assert resolver.prose_by_episode(ANIME, (3,)) == []
    assert resolver.current_synopsis(ANIME, 3) is None
