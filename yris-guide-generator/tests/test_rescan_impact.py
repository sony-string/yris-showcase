"""자막 재처리의 작품 단위 영향 — 이름 첫 공개 이동·이름 정책 모의·끊길 보강 참조·확인 SQL·보고 렌더.

대상: `pipeline.rescan_impact`. DB 쓰기 0·실 LLM 0. 사실·정책 행·후보는 전부 합성이다.
"""

from __future__ import annotations

import json
import uuid
from dataclasses import replace

from pipeline.process.models import NamePolicyRow, NameSource
from pipeline.rescan_impact import (
    PolicyMoveKind,
    RevealMove,
    build_report,
    candidate_breakage,
    facts_after_rescan,
    registry_sensitive_surfaces,
    render_summary,
    reveal_moves,
    simulate_policy,
)
from pipeline.subtitle.name_surface import surface_language
from pipeline.subtitle.records import EnrichmentCandidate, SubtitleFact
from pipeline.subtitle.rescan import EpisodeRescan, EpisodeStatus, FactRow, RescanOptions, SkipReason

ANIME = 42


def _fact(surface, episode, *, preview=False, track="cc", version="v", content=None) -> SubtitleFact:
    return SubtitleFact(
        anime_id=ANIME,
        episode_ordinal=episode,
        fact_type="name_reveal" if surface else "event",
        content=content or (f"자막이 「{surface}」 표기로 이름을 부른다" if surface else "사건"),
        track=track,
        max_episode_touched=episode,
        version_hash=version,
        line_anchors=(1,),
        name_surface=surface,
        name_lang=surface_language(surface),
        is_preview=preview,
        evidence="scan_mention" if surface else "model",
    )


def _row(name_key, *, reveal, basis, source=NameSource.ROSTER, surfaces=(), readings=()) -> NamePolicyRow:
    return NamePolicyRow(
        anime_id=ANIME,
        name_key=name_key,
        surface=name_key,
        reveal_start=reveal,
        source=source,
        auto_activated=True,
        surfaces=surfaces,
        readings=readings,
        reveal_basis=basis,
    )


def _changed(episode, *, old_version="v", new_facts=(), added=(), removed=(), track="cc"):
    return EpisodeRescan(
        anime_id=ANIME,
        episode=episode,
        status=EpisodeStatus.CHANGED,
        track=track,
        old_version=old_version,
        new_version=f"new-{episode}",
        added=tuple(added),
        removed=tuple(removed),
        new_facts=tuple(new_facts),
    )


# ── 쓴 뒤의 사실·이름 첫 공개 이동 ────────────────────────────────────
def test_facts_after_rescan_swaps_only_the_old_batch_of_changed_episodes() -> None:
    before = [_fact("ゼクス", 2), _fact("ミナミ", 3), _fact("ゼクス", 2, track="plain", version="p")]
    new = replace(_fact("ミナミ", 2), version_hash="new-2")
    results = [_changed(2, new_facts=[new]), EpisodeRescan(ANIME, 3, EpisodeStatus.UNCHANGED)]

    after = facts_after_rescan(before, results)

    assert sorted((f.name_surface, f.episode_ordinal, f.track) for f in after) == [
        ("ゼクス", 2, "plain"),  # 다른 트랙은 그대로
        ("ミナミ", 2, "cc"),
        ("ミナミ", 3, "cc"),
    ]


def test_reveal_moves_classify_earlier_later_new_and_gone_with_previews_counted_next_episode() -> None:
    before = [_fact("ゼクス", 2), _fact("ミナミ", 5), _fact("ヨルダ", 4)]
    after = [_fact("ゼクス", 6), _fact("ミナミ", 3), _fact("カワナミ", 2, preview=True)]

    moves = reveal_moves(ANIME, before, after)

    assert moves == (
        RevealMove("ミナミ", 5, 3),
        RevealMove("ゼクス", 2, 6),
        RevealMove("カワナミ", None, 3),  # 예고 사실은 다음 화로 센다
        RevealMove("ヨルダ", 4, None),
    )
    assert [m.kind for m in moves] == ["earlier", "later", "new", "gone"]


# ── 이름 정책 모의 ────────────────────────────────────────────────────
def test_policy_simulation_sorts_rows_by_what_the_next_job_does_with_them() -> None:
    stored = [
        # 자막 근거로 굳은 행 — 자막 근거가 늦어져도 단조 병합이 저장값을 지킨다.
        _row("ゼクス", reveal=2, basis="subtitle", source=NameSource.SUBTITLE),
        # 아직 가려진 명단 행 — 병기가 자막 표기와 맞아 새 근거로 열린다.
        _row("미나미", reveal=None, basis=None, readings=("カワ・ミナミ", "ミナミ")),
        # 연결 근거 행 — 저장값이 자막 근거가 아니라 다음 잡이 다시 계산한다.
        _row("요르다", reveal=4, basis="link", readings=("ヨルダ",)),
        # 다른 근거가 이미 더 이르다 — 자막 근거가 늦어져도 아무 일 없다.
        _row("카와나미", reveal=1, basis="link", readings=("カワナミ",)),
        # 레지스트리·수동 행은 자막 사실로 움직이지 않는다.
        _row("Zex", reveal=2, basis="registry", source=NameSource.REGISTRY, readings=("ゼクス",)),
        _row("ナギ", reveal=9, basis="manual", source=NameSource.MANUAL),
    ]
    before = [_fact("ゼクス", 2), _fact("ヨルダ", 4), _fact("カワナミ", 3), _fact("ナギ", 1)]
    after = [
        _fact("ゼクス", 5),
        _fact("ミナミ", 3),
        _fact("ヨルダ", 6),
        _fact("カワナミ", 5),
        _fact("ナギ", 1),
        _fact("トオル", 7),
    ]

    simulation = simulate_policy(ANIME, stored, before, after)

    assert [(m.name_key, m.kind, m.subtitle_before, m.subtitle_after) for m in simulation.moves] == [
        ("미나미", PolicyMoveKind.EARLIER, None, 3),
        ("ゼクス", PolicyMoveKind.LATER_BLOCKED, 2, 5),
        ("요르다", PolicyMoveKind.LATER_RECOMPUTED, 4, 6),
    ]
    assert simulation.new_rows == (RevealMove("トオル", None, 7),)


def test_policy_simulation_does_not_lower_a_row_already_earlier_than_the_new_evidence() -> None:
    stored = [_row("미나미", reveal=2, basis="link", readings=("ミナミ",))]

    simulation = simulate_policy(ANIME, stored, [_fact("ミナミ", 6)], [_fact("ミナミ", 4)])

    assert simulation.moves == ()


def test_policy_simulation_marks_a_standalone_subtitle_row_left_without_evidence_as_stranded() -> None:
    # 자막 근거가 사라진 자막 단독 행은 다음 잡이 다시 계산하지 않는다 — 근거 초기화로도 안 늦춰진다.
    stored = [
        _row("ゼクス", reveal=2, basis="subtitle", source=NameSource.SUBTITLE),
        _row("미나미", reveal=3, basis="subtitle", source=NameSource.SUBTITLE, readings=("ミナミ",)),
    ]

    simulation = simulate_policy(ANIME, stored, [_fact("ゼクス", 2), _fact("ミナミ", 3)], [])

    assert [(m.name_key, m.kind) for m in simulation.moves] == [
        ("미나미", PolicyMoveKind.LATER_BLOCKED),  # 로스터 모양 — 다음 잡이 다시 계산한다
        ("ゼクス", PolicyMoveKind.STRANDED),
    ]


def test_policy_simulation_leaves_subtitle_evidence_on_a_registry_surface_out() -> None:
    # 정책 계산은 레지스트리 표면의 자막 근거를 자막 축에 넣지 않는다 — 모의도 같아야 실제보다 부풀지 않는다.
    stored = [
        _row("e:zex", reveal=4, basis="registry", source=NameSource.REGISTRY, surfaces=("Zex Yaeger",)),
        _row("제크스", reveal=None, basis=None, readings=("Zex Yaeger",)),
    ]

    simulation = simulate_policy(ANIME, stored, [], [_fact("Zex Yaeger", 2)])

    assert simulation.moves == ()
    assert simulation.new_rows == ()


# ── 끊길 보강 참조 ────────────────────────────────────────────────────
def _candidate(n, refs, *, state="pending_human", stop="round0_unsafe", harness=False):
    return EnrichmentCandidate(
        candidate_id=uuid.UUID(int=n),
        anime_id=ANIME,
        episode_ordinal=2,
        block_type="episode-summary",
        delta_payload={"fact_refs": list(refs)},
        state=state,
        harness_stop_reason=stop,
        condition_harness=harness,
    )


def test_candidates_referencing_a_replaced_version_are_counted_with_the_blocked_rejudges() -> None:
    candidates = [
        _candidate(1, ["2:v:4:abc", "3:v:1:def"]),  # 안전 정지 대기 — 자동 재판정이 끊긴다
        _candidate(2, ["2:v:7:aaa"], state="auto_promoted", stop=None),  # 참조만 끊긴다
        _candidate(3, ["2:other:4:abc"]),  # 다른 버전 — 끊기지 않는다
        _candidate(4, ["2:v:4:abc"], harness=True),  # 하네스를 통과한 대기 — 재판정 대상이 아니다
        _candidate(5, []),
    ]

    breakage = candidate_breakage(candidates, [_changed(2), EpisodeRescan(ANIME, 3, EpisodeStatus.UNCHANGED)])

    assert (breakage.broken, breakage.rejudge_blocked) == (3, 1)
    assert breakage.by_episode == {2: 3}


def test_only_latin_or_hangul_surface_changes_are_registry_sensitive() -> None:
    results = [
        _changed(1, removed=[FactRow("ゼクス", "scan_mention", (2,), False)]),
        _changed(2, added=[FactRow("Zex", "scan_mention", (3,), False)]),
    ]

    assert registry_sensitive_surfaces(results) == ("Zex",)
    assert registry_sensitive_surfaces(results[:1]) == ()


# ── 보고 ──────────────────────────────────────────────────────────────
def _report(stored_policy):
    removed = FactRow("ゼクス", "scan_mention", (2,), False)
    results = [
        _changed(2, new_facts=[replace(_fact("ミナミ", 2), version_hash="new-2")], removed=[removed]),
        EpisodeRescan(ANIME, 3, EpisodeStatus.SKIPPED, reason=SkipReason.SOURCE_ABSENT),
    ]
    return build_report(
        ANIME,
        results,
        all_facts=[_fact("ゼクス", 2), _fact("ゼクス", 5), _fact("ミナミ", 2)],
        stored_policy=stored_policy,
        candidates=[_candidate(1, ["2:v:4:abc"])],
        options=RescanOptions(),
        episode_range=(2, 3),
        write=False,
    )


def test_the_report_is_json_with_counts_moves_simulation_and_breakage() -> None:
    stored = [_row("ゼクス", reveal=2, basis="subtitle", source=NameSource.SUBTITLE)]

    report = json.loads(json.dumps(_report(stored), ensure_ascii=False))

    assert report["mode"] == "dry-run" and report["episode_range"] == "2-3"
    assert report["counts"] == {"changed": 1, "unchanged": 0, "skipped": 1}
    assert report["reveal_moves"] == [{"surface": "ゼクス", "kind": "later", "before": 2, "after": 5}]
    assert report["policy_simulation"]["moves"][0]["kind"] == "later_blocked"
    assert report["enrichment"] == {"broken_candidates": 1, "rejudge_blocked": 1, "by_episode": {"2": 1}}
    assert report["episodes"][0]["removed"] == [
        {
            "surface": "ゼクス", "evidence": "scan_mention", "lines": [2], "preview": False, "growth": False,
            "fragment": False,
        }
    ]
    assert report["episodes"][0]["fragment_confirmations_changed"] is False
    blocked_check = report["sql_checks"][-1]["sql"]
    assert blocked_check.endswith("AND name_key = ANY(ARRAY['ゼクス']::text[]) ORDER BY name_key;")


def test_without_policy_rows_the_report_falls_back_to_a_read_only_sql_check() -> None:
    report = _report(None)

    assert report["policy_simulation"] == {"available": False, "moves": [], "new_rows": []}
    (check,) = report["sql_checks"]
    assert "surface = ANY(ARRAY['ゼクス']::text[])" in check["sql"]
    assert "정책 행을 읽지 못해 생략" in render_summary(report)


def test_the_summary_names_the_moves_in_korean() -> None:
    stored = [_row("ゼクス", reveal=2, basis="subtitle", source=NameSource.SUBTITLE)]

    summary = render_summary(_report(stored))

    assert "자막 재처리 dry-run(쓰기 없음) — 작품 42, 회차 2-3" in summary
    assert "회차: 바뀜 1 · 그대로 0 · 건너뜀 1" in summary
    assert "건너뜀 3화: 자막을 다시 받지 못했다(소스에 그 회차 파일이 없다)" in summary
    assert "늦춰짐: ゼクス 2화→5화" in summary
    assert "막힘 ゼクス: 저장 2화(자막 근거) · 자막 근거 2화→5화 — 근거 초기화 대상" in summary
    assert "참조가 끊길 후보 1(그중 안전 재판정 대기 1)" in summary


def test_sql_literals_escape_single_quotes() -> None:
    results = [_changed(1, added=[FactRow("O'Hara", "scan_mention", (3,), False)])]

    report = build_report(
        ANIME, results, all_facts=[], stored_policy=None, candidates=[],
        options=RescanOptions(), episode_range=(1, 1), write=True,
    )

    assert all("'O''Hara'" in check["sql"] for check in report["sql_checks"])
    assert report["mode"] == "write"


def test_a_blocked_row_comes_with_the_reset_command_line() -> None:
    stored = [_row("ゼクス", reveal=2, basis="subtitle", source=NameSource.SUBTITLE)]

    summary = render_summary(_report(stored))

    assert "reset-reveal-basis --anime-id 42 --name-key 'ゼクス' --expect-reveal-start 2" in summary


def test_a_stranded_row_gets_no_reset_command_line_and_a_name_key_is_shell_quoted() -> None:
    stored = [
        _row("ヨルダ", reveal=2, basis="subtitle", source=NameSource.SUBTITLE),
        _row("Zeke Yeager", reveal=2, basis="subtitle", source=NameSource.SUBTITLE, readings=("ゼクス",)),
    ]
    results = [_changed(2, new_facts=[replace(_fact("ゼクス", 5), version_hash="new-2")])]
    report = build_report(
        ANIME, results, all_facts=[_fact("ゼクス", 2), _fact("ヨルダ", 2)],
        stored_policy=stored, candidates=[], options=RescanOptions(), episode_range=(2, 2), write=False,
    )

    summary = render_summary(report)

    assert [m["kind"] for m in report["policy_simulation"]["moves"]] == ["later_blocked", "stranded"]
    assert "--name-key 'Zeke Yeager' --expect-reveal-start 2" in summary
    assert "그대로 남음 ヨルダ: 저장 2화 · 자막 근거 2화→없음" in summary
    assert "--name-key 'ヨルダ'" not in summary
    assert "ヨルダ" in report["sql_checks"][-1]["sql"]  # 수동 등록 전 현재 값 확인 SQL에 실린다


def test_subtitle_reveal_of_skips_a_registry_surface_like_the_policy_does() -> None:
    from pipeline.rescan_impact import registry_surface_keys, subtitle_reveal_of

    registry = registry_surface_keys(
        [_row("e:zex", reveal=4, basis="registry", source=NameSource.REGISTRY, surfaces=("Zex Yaeger",))]
    )
    row = _row("제크스", reveal=None, basis=None, readings=("Zex Yaeger",))

    assert subtitle_reveal_of(ANIME, row, [_fact("Zex Yaeger", 2)]) == 2
    assert subtitle_reveal_of(ANIME, row, [_fact("Zex Yaeger", 2)], registry) is None


def test_subtitle_reveal_of_reads_the_row_surfaces_like_the_policy_does() -> None:
    from pipeline.rescan_impact import subtitle_reveal_of

    row = _row("미나미", reveal=None, basis=None, readings=("カワ・ミナミ", "ミナミ"))

    assert subtitle_reveal_of(ANIME, row, [_fact("ミナミ", 4), _fact("カワ・ミナミ", 6)]) == 4
    assert subtitle_reveal_of(ANIME, row, [_fact("ゼクス", 1)]) is None


def test_policy_simulation_reports_a_pinned_row_as_not_moving_either_way() -> None:
    """근거 manual = 사람이 공개 회차를 고정한 행 — 자막 근거가 앞당겨지든 늦어지든 다음 잡이 안 바꾼다."""
    stored = [_row("미나미", reveal=10, basis="manual", readings=("ミナミ",)),
              _row("요르다", reveal=10, basis="manual", readings=("ヨルダ",))]

    simulation = simulate_policy(
        ANIME, stored, [_fact("ミナミ", 12), _fact("ヨルダ", 8)], [_fact("ミナミ", 5), _fact("ヨルダ", 20)]
    )

    assert sorted((m.name_key, m.kind) for m in simulation.moves) == [
        ("미나미", PolicyMoveKind.PINNED),
        ("요르다", PolicyMoveKind.PINNED),
    ]
