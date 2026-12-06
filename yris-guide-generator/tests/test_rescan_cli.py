"""`rescan-subtitle` 진입점 — 기본 dry-run·명시 쓰기·잡 대기 중 쓰기 거부·인자 검증·JSON 출력.

대상: `pipeline.rescan_cli`. 의존은 전부 주입(인메모리 저장소·페이크 소스) — DB·자격 증명·LLM 0.
"""

from __future__ import annotations

import json
from dataclasses import dataclass, replace

import pytest
from pipeline.rescan_cli import RescanDeps, main, parse_episode_range
from pipeline.store_bridge import ProcessTables
from pipeline.subtitle.name_surface import surface_language
from pipeline.subtitle.records import EpisodeDeriveRecord, SubtitleFact
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.subtitle_support import FakeNameSurfaces, FakeSubtitleSource, subtitle_doc

ANIME = 42
_LINES = ["静かな夜だ", "（ゼクス）まだ来ないのか", "ミナミが来たぞ", "風が強い"]


@dataclass(frozen=True)
class _Cast:
    entity_ref: str
    name_full: str
    name_native: str | None
    role: str = "SUPPORTING"
    alt_names: tuple[str, ...] = ()
    alt_spoiler_names: tuple[str, ...] = ()


def _fact(surface, line, *, evidence) -> SubtitleFact:
    return SubtitleFact(
        anime_id=ANIME,
        episode_ordinal=1,
        fact_type="name_reveal" if surface else "event",
        content=f"자막이 「{surface}」 표기로 이름을 부른다" if surface else "밤에 누군가를 기다린다",
        track="cc",
        max_episode_touched=1,
        version_hash="old",
        line_anchors=(line,),
        name_surface=surface,
        name_lang=surface_language(surface),
        evidence=evidence,
    )


def _deps(*, job_active=False):
    store = InMemorySubtitleStore()
    store.put_episode_derive(
        EpisodeDeriveRecord(
            anime_id=ANIME, episode_ordinal=1, status="ok", fact_count=3, track="cc",
            dialogue_line_count=len(_LINES),
        )
    )
    facts = [
        _fact("", 4, evidence="model"),
        _fact("ゼクス", 2, evidence="scan_mention"),  # 옛 규칙이 화자 표기 한 줄로 연 이름
        _fact("ミナミ", 3, evidence="scan_mention"),
    ]
    store.put_facts(ANIME, 1, "cc", facts, "old")
    names = FakeNameSurfaces(
        ["ゼクス", "ミナミ"],
        cast=[_Cast("c:zex", "Zex", "ゼクス"), _Cast("c:minami", "Minami Kawa", "カワ・ミナミ")],
    )
    deps = RescanDeps(
        store=store,
        source=FakeSubtitleSource(docs={1: subtitle_doc(_LINES, track="cc")}),
        names=names,
        policies=ProcessTables(),
        job_active=lambda anime: job_active,
    )
    return deps, store


def _json_after_marker(out: str, marker: str = "--- json ---") -> dict:
    # 쓰기 모드는 보고 JSON 뒤에 진행 줄과 쓰기 결과가 이어진다 — 표지 뒤 첫 JSON 값만 읽는다.
    return json.JSONDecoder().raw_decode(out.split(f"{marker}\n", 1)[1])[0]


def test_the_default_run_is_a_dry_run_that_writes_nothing(capsys) -> None:
    deps, store = _deps()

    code = main(["--anime-id", str(ANIME), "--episode-range", "1-2"], deps=deps)

    out = capsys.readouterr().out
    assert code == 0
    assert {f.version_hash for f in store.active_facts(ANIME, 1)} == {"old"}
    report = _json_after_marker(out)
    assert report["mode"] == "dry-run"
    assert report["counts"] == {"changed": 1, "unchanged": 0, "skipped": 1}
    assert "자막 재처리 dry-run(쓰기 없음)" in out
    assert all(line not in out for line in _LINES)  # 자막 원문은 출력에 없다


def test_write_records_the_fragment_confirmations_of_the_episode(capsys) -> None:
    # 1화 읽기 병기가 확인해 준 이름 조각은 사실 쓰기와 별개로 남는다 — 뒤 회차 파생·재처리가 읽는다.
    lines = ["（白鳥(しらとり)星子(せいこ)）こんにちは", *_LINES[1:]]
    deps, store = _deps()
    seiko = _Cast("c:seiko", "Seiko Shiratori", "白鳥星子")
    deps = replace(
        deps,
        source=FakeSubtitleSource(docs={1: subtitle_doc(lines, track="cc")}),
        names=FakeNameSurfaces(["ゼクス", "ミナミ"], cast=[*deps.names.character_cast(ANIME), seiko]),
    )

    code = main(["--anime-id", str(ANIME), "--episode-range", "1-1", "--write"], deps=deps)

    out = capsys.readouterr().out
    writes = _json_after_marker(out, "--- writes ---")
    assert code == 0
    assert (writes["planned_confirmations"], writes["confirmations_written"]) == ([1], [1])
    assert {(c.episode_ordinal, c.surface) for c in store.name_fragments(ANIME)} == {(1, "白鳥"), (1, "星子")}
    assert "이름 조각 확인이 바뀐 회차" in out


def test_an_explicit_dry_run_flag_is_the_same_as_the_default(capsys) -> None:
    deps, store = _deps()

    assert main(["--anime-id", str(ANIME), "--episode-range", "1-1", "--dry-run"], deps=deps) == 0
    assert {f.version_hash for f in store.active_facts(ANIME, 1)} == {"old"}


def test_write_replaces_the_changed_episode(capsys) -> None:
    deps, store = _deps()

    code = main(["--anime-id", str(ANIME), "--episode-range", "1-1", "--write"], deps=deps)

    out = capsys.readouterr().out
    report = _json_after_marker(out)
    assert code == 0 and report["mode"] == "write"
    (episode,) = report["episodes"]
    assert {f.version_hash for f in store.active_facts(ANIME, 1)} == {episode["new_version"]}
    assert [f.name_surface for f in store.active_facts(ANIME, 1) if f.name_surface] == ["ミナミ"]
    # 보고는 쓰기 전에 계획으로 먼저 나오고, 쓴 결과는 그 뒤에 따로 나온다.
    assert report["writes"] == {
        "planned": [1], "written": [], "stale": [], "stopped_at": None, "stale_blocker": None,
        "finished": False, "planned_confirmations": [], "confirmations_written": [],
    }
    assert out.index("--- json ---") < out.index("썼다 1화")
    writes = _json_after_marker(out, "--- writes ---")
    assert (writes["written"], writes["finished"]) == ([1], True)


def test_dry_run_and_write_cannot_be_combined() -> None:
    deps, _ = _deps()

    with pytest.raises(SystemExit) as raised:
        main(["--anime-id", str(ANIME), "--episode-range", "1-1", "--dry-run", "--write"], deps=deps)

    assert raised.value.code == 2


def test_write_is_refused_while_a_job_of_the_anime_is_queued_or_running(capsys) -> None:
    deps, store = _deps(job_active=True)

    code = main(["--anime-id", str(ANIME), "--episode-range", "1-1", "--write"], deps=deps)

    assert code == 3
    assert "쓰지 않는다" in capsys.readouterr().err
    assert {f.version_hash for f in store.active_facts(ANIME, 1)} == {"old"}


def test_write_stops_and_says_why_when_an_earlier_episode_changed_its_confirmations(
    capsys, monkeypatch
) -> None:
    # 계산 뒤 다른 쓰기가 앞 회차의 이름 조각 확인을 바꿨다 — 뒤 회차부터 멈추고, 잡 탓이 아니라고 알린다.
    import pipeline.rescan_cli as cli
    from pipeline.subtitle.rescan import WriteOutcome

    deps, _ = _deps()
    outcome = WriteOutcome(written=(), stale=(1,), stopped_at=2, stale_blocker=1)
    monkeypatch.setattr(cli, "write_rescans", lambda *args, **kwargs: outcome)

    code = main(["--anime-id", str(ANIME), "--episode-range", "1-1", "--write"], deps=deps)

    captured = capsys.readouterr()
    assert code == 3
    assert "1화가 계산 뒤 다른 쓰기로 바뀌어" in captured.err
    assert "2화부터 쓰지 않았다" in captured.err
    writes = _json_after_marker(captured.out, "--- writes ---")
    assert (writes["stale_blocker"], writes["stopped_at"], writes["finished"]) == (1, 2, False)


def test_a_dry_run_is_allowed_while_a_job_is_running(capsys) -> None:
    deps, _ = _deps(job_active=True)

    assert main(["--anime-id", str(ANIME), "--episode-range", "1-1"], deps=deps) == 0


def test_the_universe_is_frozen_unless_growth_is_asked_for(capsys) -> None:
    deps, _ = _deps()

    main(["--anime-id", str(ANIME), "--episode-range", "1-1"], deps=deps)

    assert _json_after_marker(capsys.readouterr().out)["options"]["frozen_universe"] is True


def test_write_stops_when_a_job_appears_after_the_computation(capsys) -> None:
    deps, store = _deps()
    answers = iter([False, True])  # 시작 확인 때는 잡이 없고, 1화를 쓰기 직전에 잡이 들어온다
    deps = replace(deps, job_active=lambda anime: next(answers))

    code = main(["--anime-id", str(ANIME), "--episode-range", "1-1", "--write"], deps=deps)

    captured = capsys.readouterr()
    assert code == 3
    assert "1화부터 쓰지 않았다" in captured.err
    assert {f.version_hash for f in store.active_facts(ANIME, 1)} == {"old"}
    writes = _json_after_marker(captured.out, "--- writes ---")
    assert (writes["written"], writes["stopped_at"], writes["finished"]) == ([], 1, False)


class _BreakingStore(InMemorySubtitleStore):
    def put_facts(self, *args, **kwargs):
        raise RuntimeError("모사 DB 오류")


def test_a_crash_while_writing_still_leaves_the_planned_report(tmp_path, capsys) -> None:
    # 쓰기 도중 끊겨도 무엇을 쓰려 했는지(쓰기 전 기준의 이동·막힌 행 포함)가 이미 남아 있다.
    deps, store = _deps()
    breaking = _BreakingStore()
    breaking.put_episode_derive(store.episode_derive(ANIME, 1))
    InMemorySubtitleStore.put_facts(breaking, ANIME, 1, "cc", store.active_facts(ANIME, 1), "old")
    deps = replace(deps, store=breaking)
    target = tmp_path / "rescan.json"

    with pytest.raises(RuntimeError):
        main(
            ["--anime-id", str(ANIME), "--episode-range", "1-1", "--write", "--json-out", str(target)],
            deps=deps,
        )

    report = json.loads(target.read_text(encoding="utf-8"))
    assert report["writes"]["planned"] == [1] and report["writes"]["written"] == []
    assert report["reveal_moves"]  # 쓰기 전 기준의 이동이 보고에 있다
    assert "자막 재처리 쓰기" in capsys.readouterr().out


def test_json_out_in_write_mode_records_each_written_episode(tmp_path, capsys) -> None:
    deps, _ = _deps()
    target = tmp_path / "rescan.json"

    code = main(
        ["--anime-id", str(ANIME), "--episode-range", "1-1", "--write", "--json-out", str(target)],
        deps=deps,
    )

    assert code == 0
    writes = json.loads(target.read_text(encoding="utf-8"))["writes"]
    assert (writes["planned"], writes["written"], writes["finished"]) == ([1], [1], True)


@pytest.mark.parametrize("value", ["5-3", "0-2", "abc", "1-", "1-2-3"], ids=lambda v: v)
def test_a_malformed_episode_range_is_rejected(value: str, capsys) -> None:
    deps, _ = _deps()

    assert main(["--anime-id", str(ANIME), "--episode-range", value], deps=deps) == 2
    assert "회차 구간" in capsys.readouterr().err


def test_parse_episode_range_reads_both_ends_inclusive() -> None:
    assert parse_episode_range("37-47") == (37, 47)
    assert parse_episode_range(" 5-5 ") == (5, 5)


def test_json_out_writes_the_report_to_a_file(tmp_path, capsys) -> None:
    deps, _ = _deps()
    target = tmp_path / "rescan.json"

    code = main(
        ["--anime-id", str(ANIME), "--episode-range", "1-1", "--json-out", str(target)], deps=deps
    )

    out = capsys.readouterr().out
    assert code == 0
    assert "--- json ---" not in out and f"JSON: {target}" in out
    assert json.loads(target.read_text(encoding="utf-8"))["anime_id"] == ANIME


def test_options_reach_the_rescan(capsys) -> None:
    deps, _ = _deps()
    model = replace(_fact("ゼクス", 2, evidence="model"), content="ゼクス라는 이름이 나온다")
    deps.store.put_facts(
        ANIME, 1, "cc", [model, _fact("ミナミ", 3, evidence="scan_mention")], "old"
    )

    main(
        [
            "--anime-id", str(ANIME), "--episode-range", "1-1",
            "--include-universe-growth", "--strip-label-only-model-surfaces",
        ],
        deps=deps,
    )

    report = _json_after_marker(capsys.readouterr().out)
    assert report["options"] == {"frozen_universe": False, "strip_label_only_model_surfaces": True}
    assert report["model_facts"]["label_only_stripped"] == 1


# ── reset-reveal-basis ───────────────────────────────────────────────
def _policy(name_key="ゼクス", *, reveal=2, basis="subtitle", source=None, readings=()):
    from pipeline.process.models import NamePolicyRow, NameSource

    return NamePolicyRow(
        anime_id=ANIME,
        name_key=name_key,
        surface=name_key,
        reveal_start=reveal,
        source=source or NameSource.SUBTITLE,
        auto_activated=True,
        surfaces=(name_key,),
        readings=readings,
        reveal_basis=basis,
    )


def _reset_deps(row, *, job_active=False, fact_episode=5, policies=None):
    from pipeline.rescan_cli import ResetDeps

    store = InMemorySubtitleStore()
    if fact_episode is not None:
        fact = replace(_fact("ゼクス", 3, evidence="scan_mention"), episode_ordinal=fact_episode)
        store.put_facts(ANIME, fact_episode, "cc", [fact], "v")
    policies = policies or ProcessTables(policies=[row])
    return ResetDeps(policies=policies, store=store, job_active=lambda anime: job_active), policies


def _reset(args, deps):
    from pipeline.rescan_cli import reset_main

    return reset_main(["--anime-id", str(ANIME), "--name-key", "ゼクス", *args], deps=deps)


def test_reset_dry_run_shows_the_row_and_the_current_subtitle_reveal_without_writing(capsys) -> None:
    deps, policies = _reset_deps(_policy())

    code = _reset([], deps)

    out = capsys.readouterr().out
    assert code == 0
    assert "정책 행 ゼクス (작품 42): 공개 2화 · 출처 subtitle · 근거 subtitle" in out
    assert "지금 활성 자막 사실로 다시 계산한 자막 근거: 5화" in out
    assert "dry-run" in out
    assert policies.name_policy_row(ANIME, "ゼクス").reveal_basis == "subtitle"


def test_reset_write_clears_only_the_basis_and_a_second_run_has_nothing_to_do(capsys) -> None:
    deps, policies = _reset_deps(_policy())

    assert _reset(["--expect-reveal-start", "2", "--write"], deps) == 0
    row = policies.name_policy_row(ANIME, "ゼクス")
    assert row == replace(_policy(), reveal_basis=None)  # 행·회차·표면은 그대로, 지우지 않는다

    assert _reset(["--expect-reveal-start", "2", "--write"], deps) == 0
    assert "비울 것이 없다" in capsys.readouterr().out


def test_reset_refuses_registry_and_manual_rows(capsys) -> None:
    from pipeline.process.models import NameSource

    for source in (NameSource.REGISTRY, NameSource.MANUAL):
        deps, policies = _reset_deps(_policy(source=source))

        assert _reset(["--expect-reveal-start", "2", "--write"], deps) == 1
        assert policies.name_policy_row(ANIME, "ゼクス").reveal_basis == "subtitle"


def test_reset_refuses_when_the_stored_reveal_is_not_the_expected_one(capsys) -> None:
    deps, policies = _reset_deps(_policy(reveal=3))

    assert _reset(["--expect-reveal-start", "2", "--write"], deps) == 1
    assert "기대값 2화와 다르다" in capsys.readouterr().err
    assert policies.name_policy_row(ANIME, "ゼクス").reveal_basis == "subtitle"


def test_reset_of_a_missing_row_is_refused(capsys) -> None:
    deps, _ = _reset_deps(_policy(name_key="ミナミ"))

    assert _reset([], deps) == 1
    assert "정책 행 'ゼクス'이 없다" in capsys.readouterr().err


def test_reset_write_is_refused_while_a_job_is_running(capsys) -> None:
    deps, policies = _reset_deps(_policy(), job_active=True)

    assert _reset(["--expect-reveal-start", "2", "--write"], deps) == 3
    assert policies.name_policy_row(ANIME, "ゼクス").reveal_basis == "subtitle"


def test_reset_warns_when_the_subtitle_evidence_would_not_move_the_row_later(capsys) -> None:
    deps, _ = _reset_deps(_policy(reveal=5), fact_episode=5)

    assert _reset([], deps) == 0
    assert "주의: 지금 자막 근거도 저장값보다 늦지 않다" in capsys.readouterr().out


def test_reset_write_needs_the_expected_reveal_start(capsys) -> None:
    deps, policies = _reset_deps(_policy())

    assert _reset(["--write"], deps) == 2
    assert "--expect-reveal-start가 필요하다" in capsys.readouterr().err
    assert policies.name_policy_row(ANIME, "ゼクス").reveal_basis == "subtitle"


def test_reset_refuses_a_standalone_subtitle_row_left_without_subtitle_evidence(capsys) -> None:
    # 다음 잡은 자막 근거가 없는 자막 단독 행을 다시 계산하지 않는다 — 비워도 공개 회차가 그대로 남는다.
    deps, policies = _reset_deps(_policy(), fact_episode=None)

    assert _reset(["--expect-reveal-start", "2", "--write"], deps) == 1
    assert "수동 등록으로 공개 회차를 정한다" in capsys.readouterr().err
    assert policies.name_policy_row(ANIME, "ゼクス").reveal_basis == "subtitle"

    assert _reset(["--expect-reveal-start", "2", "--write", "--confirm-roster-row"], deps) == 0
    assert policies.name_policy_row(ANIME, "ゼクス").reveal_basis is None


def test_reset_clears_a_roster_shaped_row_even_without_subtitle_evidence(capsys) -> None:
    # 병기가 있는 행은 로스터에서 나온 행이다 — 다음 잡이 다른 근거로 다시 계산한다.
    deps, policies = _reset_deps(_policy(readings=("ゼクス・ヤーガ",)), fact_episode=None)

    assert _reset(["--expect-reveal-start", "2", "--write"], deps) == 0
    assert policies.name_policy_row(ANIME, "ゼクス").reveal_basis is None


class _StaleReadTables(ProcessTables):
    """확인 때는 옛 행(공개 2화)을 보이지만 저장 행은 그사이 잡이 3화로 고쳤다."""

    def name_policy_row(self, anime_id, name_key):
        row = super().name_policy_row(anime_id, name_key)
        return None if row is None else replace(row, reveal_start=2)


def test_reset_write_rechecks_the_expected_reveal_in_the_update_itself(capsys) -> None:
    policies = _StaleReadTables(policies=[_policy(reveal=3)])
    deps, _ = _reset_deps(None, policies=policies)

    assert _reset(["--expect-reveal-start", "2", "--write"], deps) == 1
    assert "그사이 행이 바뀌었다" in capsys.readouterr().err
    assert ProcessTables.name_policy_row(policies, ANIME, "ゼクス").reveal_basis == "subtitle"


def test_reset_needs_an_explicit_name_key() -> None:
    from pipeline.rescan_cli import reset_main

    deps, _ = _reset_deps(_policy())

    with pytest.raises(SystemExit) as raised:
        reset_main(["--anime-id", str(ANIME)], deps=deps)

    assert raised.value.code == 2


def test_reset_refuses_a_row_whose_reveal_a_person_pinned(capsys) -> None:
    deps, policies = _reset_deps(_policy(basis="manual"))

    assert _reset(["--expect-reveal-start", "2", "--write"], deps) == 1
    assert policies.name_policy_row(ANIME, "ゼクス").reveal_basis == "manual"
    assert "고정" in capsys.readouterr().err
