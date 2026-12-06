"""자막 재처리의 작품 단위 영향 — 이름 첫 공개 이동·이름 정책 모의·끊길 보강 참조(DB 쓰기 0).

회차별 결과(`pipeline.subtitle.rescan`)만으로는 운영에서 무엇이 움직이는지 보이지 않는다. 사실이 바뀐 뒤의
반영은 다음 넓은 범위 잡이 한다 — 이름 정책이 자막 사실을 다시 읽어 공개 회차를 정하고, 물질화가 그 회차가
바뀐 뷰를 다시 만든다. 쓰기 전에 그 결과를 미리 본다:

  - **이름 첫 공개 이동**: 작품 전체 활성 사실에서 표기별 가장 이른 공개 회차가 어떻게 바뀌나(예고 사실은
    다음 화로 센다 — 정책 입력과 같은 변환).
  - **이름 정책 모의**: 저장된 정책 행을 기준으로 자막 축만 다시 계산한다(정책 계산과 같은 함수 —
    `name_policy.subtitle_first_seen`). 앞당겨질 행은 다음 잡이 내리고 그 사이 경계의 뷰가 다시 만들어진다.
    늦어질 행은 저장값이 자막 근거면 단조 병합이 저장값을 지켜 움직이지 않는다 — 근거 초기화 대상이다.
    다만 자막 근거가 아예 사라진 자막 단독 행은 다음 잡이 다시 계산하지 않는다(정책 행은 그 잡이 계산한
    행만 덮어쓴다) — 근거를 비워도 그대로라 따로 갈라 보인다. 사람이 공개 회차를 고정한 행(근거 manual)은
    어느 쪽으로도 움직이지 않는다 — 고정으로 갈라 보인다. 자막 근거는 정책 계산처럼 레지스트리 표면을 뺀다.
    로스터 재조회·레지스트리·줄거리·연결 근거는 다시 계산하지 않는다(저장 행에 남은 값을 그대로 둔다) —
    이 모의가 답하는 것은 「자막 사실 교체가 무엇을 움직이나」뿐이다.
  - **끊길 보강 참조**: 보강 후보의 사실 참조 키에 버전 지문이 들어 있어, 새 버전이 되면 그 회차를 참조한
    후보의 자동 재판정 연결이 끊긴다.
  - **레지스트리 민감 표기**: 레지스트리 공개 회차는 영어 표시명·한국어 글로서리 표기로만 내려간다. 바뀐
    표기에 라틴·한글이 없으면 레지스트리는 움직이지 않는다 — 있으면 확인 SQL을 싣는다.

보고는 표기·회차·줄 번호만 담는다(자막 원문 없음).
"""

from __future__ import annotations

import re
import shlex
from dataclasses import dataclass
from enum import Enum
from typing import TYPE_CHECKING, Any

from pipeline.process.models import NameSource
from pipeline.process.name_policy import BASIS_MANUAL, BASIS_SUBTITLE, normalize_name_key, subtitle_first_seen
from pipeline.store_bridge import name_exposure_derive_facts
from pipeline.subtitle.enrich import _UNSAFE_STOP_REASONS
from pipeline.subtitle.enums import CandidateState
from pipeline.subtitle.rescan import SKIP_DESCRIPTIONS, EpisodeRescan, EpisodeStatus, RescanOptions

if TYPE_CHECKING:
    from collections.abc import Iterable, Mapping, Sequence

    from pipeline.process.models import NamePolicyRow
    from pipeline.subtitle.records import EnrichmentCandidate, SubtitleFact
    from pipeline.subtitle.rescan import FactRow

# 레지스트리 하향은 영어·한국어 표기로만 닿는다 — 이 문자가 든 표기가 바뀌었을 때만 확인이 필요하다.
_REGISTRY_SCRIPT = re.compile(r"[A-Za-z가-힣]")


@dataclass(frozen=True)
class RevealMove:
    """표기 하나의 가장 이른 공개 회차 변화(None = 근거 없음)."""

    surface: str
    before: int | None
    after: int | None

    @property
    def kind(self) -> str:
        if self.before is None:
            return "new"
        if self.after is None:
            return "gone"
        return "earlier" if self.after < self.before else "later"


class PolicyMoveKind(str, Enum):
    """정책 모의의 판정 — 다음 잡에서 그 행이 어떻게 되나."""

    EARLIER = "earlier"  # 공개 회차가 앞당겨진다(그 사이 경계의 뷰가 다시 만들어진다)
    LATER_BLOCKED = "later_blocked"  # 자막 근거가 늦어졌지만 저장값이 자막 근거라 단조 병합에 막힌다
    LATER_RECOMPUTED = "later_recomputed"  # 저장값이 자막 근거가 아니라 다음 잡이 다시 계산한다
    # 자막 근거가 사라진 자막 단독 행 — 다음 잡이 이 행을 다시 계산하지 않아 근거를 비워도 늦춰지지 않는다
    STRANDED = "stranded"
    # 사람이 공개 회차를 고정한 행(근거 manual) — 자막 근거가 어느 쪽으로 움직여도 다음 잡이 바꾸지 않는다
    PINNED = "pinned"


@dataclass(frozen=True)
class PolicyMove:
    name_key: str
    kind: PolicyMoveKind
    stored_reveal: int | None
    reveal_basis: str | None
    subtitle_before: int | None
    subtitle_after: int | None


@dataclass(frozen=True)
class PolicySimulation:
    """정책 모의 결과 — 움직이는 저장 행과, 어느 저장 행에도 걸리지 않아 새 자막 행이 될 표기."""

    moves: tuple[PolicyMove, ...]
    new_rows: tuple[RevealMove, ...]


@dataclass(frozen=True)
class CandidateBreakage:
    """새 버전으로 참조가 끊길 보강 후보 — 전체 수와 그중 안전 재판정 대기 수, 회차별 수."""

    broken: int
    rejudge_blocked: int
    by_episode: Mapping[int, int]


def facts_after_rescan(
    all_facts: Sequence[SubtitleFact], results: Iterable[EpisodeRescan]
) -> list[SubtitleFact]:
    """작품 전체 활성 사실에서 바뀐 회차의 옛 배치를 새 배치로 바꾼 것(쓰기 없이 쓴 뒤를 본다)."""
    changed = [r for r in results if r.status is EpisodeStatus.CHANGED]
    replaced = {(r.episode, r.track, r.old_version) for r in changed}
    kept = [f for f in all_facts if (f.episode_ordinal, f.track, f.version_hash) not in replaced]
    return [*kept, *(fact for r in changed for fact in r.new_facts)]


def reveal_moves(
    anime: int, before: Sequence[SubtitleFact], after: Sequence[SubtitleFact]
) -> tuple[RevealMove, ...]:
    """표기별 가장 이른 공개 회차의 변화 — 정규화 키로 묶는다(정책 대조와 같은 키)."""
    first_before, first_after = _first_reveals(anime, before), _first_reveals(anime, after)
    moves = [
        RevealMove(
            surface=(first_after.get(key) or first_before[key])[0],
            before=first_before[key][1] if key in first_before else None,
            after=first_after[key][1] if key in first_after else None,
        )
        for key in sorted({*first_before, *first_after})
        if first_before.get(key, (None, None))[1] != first_after.get(key, (None, None))[1]
    ]
    order = {"earlier": 0, "later": 1, "new": 2, "gone": 3}
    return tuple(sorted(moves, key=lambda m: (order[m.kind], m.surface)))


def simulate_policy(
    anime: int,
    stored: Sequence[NamePolicyRow],
    before: Sequence[SubtitleFact],
    after: Sequence[SubtitleFact],
) -> PolicySimulation:
    """저장 정책 행 기준으로 자막 축만 다시 계산한다 — 레지스트리·수동 행은 자막 사실로 움직이지 않는다."""
    automatic = [row for row in stored if row.source not in (NameSource.REGISTRY, NameSource.MANUAL)]
    declared = [surface for row in automatic for surface in _row_surfaces(row)]
    registry = registry_surface_keys(stored)
    seen_before = subtitle_first_seen(anime, name_exposure_derive_facts(anime, before), declared, registry)
    seen_after = subtitle_first_seen(anime, name_exposure_derive_facts(anime, after), declared, registry)
    moves: list[PolicyMove] = []
    for row in automatic:
        sub_before, sub_after = _earliest(row, seen_before), _earliest(row, seen_after)
        if sub_before == sub_after:
            continue
        kind = _classify(row, sub_before, sub_after)
        if kind is not None and row.reveal_basis == BASIS_MANUAL:
            kind = PolicyMoveKind.PINNED
        elif kind in (
            PolicyMoveKind.LATER_BLOCKED,
            PolicyMoveKind.LATER_RECOMPUTED,
        ) and stranded_subtitle_row(row, sub_after):
            kind = PolicyMoveKind.STRANDED
        if kind is not None:
            moves.append(
                PolicyMove(
                    name_key=row.name_key,
                    kind=kind,
                    stored_reveal=row.reveal_start,
                    reveal_basis=row.reveal_basis,
                    subtitle_before=sub_before,
                    subtitle_after=sub_after,
                )
            )
    covered = {
        normalize_name_key(surface)
        for row in stored
        for surface in (row.name_key, *_row_surfaces(row))
        if surface
    }
    new_rows = tuple(
        RevealMove(surface=surface, before=None, after=episode)
        for key, (surface, episode) in sorted(seen_after.items())
        if key not in covered and key not in seen_before
    )
    return PolicySimulation(
        moves=tuple(sorted(moves, key=lambda m: (m.kind.value, m.name_key))), new_rows=new_rows
    )


def subtitle_reveal_of(
    anime: int,
    row: NamePolicyRow,
    facts: Sequence[SubtitleFact],
    registry: frozenset[str] = frozenset(),
) -> int | None:
    """정책 행 하나가 지금 활성 자막 사실로 받는 자막 근거 회차(정책 계산과 같은 대조 — 없으면 None).

    `registry`는 레지스트리 표면의 정규화 키다(`registry_surface_keys`) — 정책 계산은 그 표면의 자막 근거를
    자막 축에 넣지 않는다(레지스트리 행이 권위).
    """
    seen = subtitle_first_seen(
        anime, name_exposure_derive_facts(anime, facts), _row_surfaces(row), registry
    )
    return _earliest(row, seen)


def registry_surface_keys(stored: Iterable[NamePolicyRow]) -> frozenset[str]:
    """저장된 레지스트리 행의 표면 키 — 정책 계산이 자막 축에서 빼는 레지스트리 표면(영어 표면)과 같다.

    정책 계산은 레지스트리 인물의 한국어 글로서리 표기도 빼는데, 그 표기는 정책 행에 남지 않아 여기서는 못
    뺀다. 일본어 트랙의 자막 표기는 한국어가 아니므로 모의가 실제와 갈리는 것은 한국어 트랙뿐이고, 그때도
    더 많이 움직인다고 보이는 쪽이다.
    """
    return frozenset(
        normalize_name_key(surface)
        for row in stored
        if row.source is NameSource.REGISTRY
        for surface in (row.surface, *row.surfaces)
        if surface
    )


def stranded_subtitle_row(row: NamePolicyRow, subtitle_reveal: int | None) -> bool:
    """자막 근거가 사라진 자막 단독 행인가 — 다음 잡이 다시 계산하지 않는 행.

    정책 노드는 그 잡이 계산한 행만 덮어쓰고 나머지 저장 행은 그대로 둔다(행을 지우면 가림이 사라진다). 자막
    단독 행은 자막 사실에서만 계산되므로, 근거가 사라지면 계산에서 빠져 저장값이 그대로 남는다 — 근거 열을
    비워도 공개 회차는 움직이지 않는다. 로스터에서 나온 행은 로스터가 있는 한 매 잡 다시 계산된다.

    저장 행에는 어디서 나왔는지가 없어 모양으로 가른다: 출처가 자막이고, 병기가 없고, 표면이 이름 키
    하나뿐이다. 로스터 별칭 행도 이 모양일 수 있다 — 그래서 근거 초기화 명령은 이런 행을 거부하되 로스터
    행임을 확인했다는 명시 옵션으로는 진행시킨다.
    """
    if row.source is not NameSource.SUBTITLE or subtitle_reveal is not None or row.readings:
        return False
    key = normalize_name_key(row.name_key)
    return all(normalize_name_key(surface) == key for surface in _row_surfaces(row))


def candidate_breakage(
    candidates: Iterable[EnrichmentCandidate], results: Iterable[EpisodeRescan]
) -> CandidateBreakage:
    """바뀐 회차의 옛 버전을 참조한 보강 후보 — 참조 키는 `회차:버전:…` 꼴이다(`fact_refs.fact_key`)."""
    prefixes = {
        f"{r.episode}:{r.old_version}:": r.episode
        for r in results
        if r.status is EpisodeStatus.CHANGED
    }
    broken = blocked = 0
    by_episode: dict[int, int] = {}
    for candidate in candidates:
        keys = [str(key) for key in (candidate.delta_payload or {}).get("fact_refs") or []]
        episodes = {ep for key in keys for prefix, ep in prefixes.items() if key.startswith(prefix)}
        if not episodes:
            continue
        broken += 1
        for episode in episodes:
            by_episode[episode] = by_episode.get(episode, 0) + 1
        if (
            candidate.state == CandidateState.PENDING_HUMAN.value
            and candidate.harness_stop_reason in _UNSAFE_STOP_REASONS
            and not candidate.condition_harness
        ):
            blocked += 1
    return CandidateBreakage(
        broken=broken, rejudge_blocked=blocked, by_episode=dict(sorted(by_episode.items()))
    )


def registry_sensitive_surfaces(results: Iterable[EpisodeRescan]) -> tuple[str, ...]:
    """바뀐 결정적 사실 가운데 라틴·한글이 든 표기 — 레지스트리 공개 회차에 닿을 수 있는 유일한 갈래."""
    return tuple(
        sorted(
            {
                row.surface
                for r in results
                for row in (*r.added, *r.removed)
                if _REGISTRY_SCRIPT.search(row.surface)
            }
        )
    )


def build_report(
    anime: int,
    results: Sequence[EpisodeRescan],
    *,
    all_facts: Sequence[SubtitleFact],
    stored_policy: Sequence[NamePolicyRow] | None,
    candidates: Sequence[EnrichmentCandidate],
    options: RescanOptions,
    episode_range: tuple[int, int],
    write: bool,
) -> dict[str, Any]:
    """작품 하나의 재처리 보고(JSON 직렬화 가능) — 회차별 결과 + 작품 단위 영향 + 확인 SQL."""
    after = facts_after_rescan(all_facts, results)
    moves = reveal_moves(anime, all_facts, after)
    simulation = (
        simulate_policy(anime, stored_policy, all_facts, after) if stored_policy is not None else None
    )
    breakage = candidate_breakage(candidates, results)
    sensitive = registry_sensitive_surfaces(results)
    counts = {status.value: 0 for status in EpisodeStatus}
    for result in results:
        counts[result.status.value] += 1
    return {
        "anime_id": anime,
        "mode": "write" if write else "dry-run",
        "episode_range": f"{episode_range[0]}-{episode_range[1]}",
        "options": {
            "frozen_universe": options.frozen_universe,
            "strip_label_only_model_surfaces": options.strip_label_only_model_surfaces,
        },
        "counts": counts,
        "model_facts": _model_totals(results),
        "episodes": [_episode_json(result) for result in results],
        "reveal_moves": [
            {"surface": m.surface, "kind": m.kind, "before": m.before, "after": m.after} for m in moves
        ],
        "policy_simulation": _simulation_json(simulation),
        "enrichment": {
            "broken_candidates": breakage.broken,
            "rejudge_blocked": breakage.rejudge_blocked,
            "by_episode": {str(ep): n for ep, n in breakage.by_episode.items()},
        },
        "registry_sensitive_surfaces": list(sensitive),
        "sql_checks": _sql_checks(anime, results, simulation, sensitive),
    }


def render_summary(report: Mapping[str, Any]) -> str:
    """사람이 읽는 요약(한국어) — JSON의 같은 내용을 줄여서 보인다."""
    mode = "쓰기" if report["mode"] == "write" else "dry-run(쓰기 없음)"
    counts = report["counts"]
    lines = [
        f"자막 재처리 {mode} — 작품 {report['anime_id']}, 회차 {report['episode_range']}",
        f"회차: 바뀜 {counts['changed']} · 그대로 {counts['unchanged']} · 건너뜀 {counts['skipped']}",
    ]
    for episode in report["episodes"]:
        if episode["status"] == EpisodeStatus.SKIPPED.value:
            detail = f" ({episode['detail']})" if episode["detail"] else ""
            lines.append(f"  건너뜀 {episode['episode']}화: {episode['reason_text']}{detail}")
    changed = [e for e in report["episodes"] if e["status"] == EpisodeStatus.CHANGED.value]
    if changed:
        lines.append("결정적 사실 변화(회차별):")
        for episode in changed:
            parts = [f"+{_row_text(row)}" for row in episode["added"]]
            parts += [f"-{_row_text(row)}" for row in episode["removed"]]
            lines.append(f"  {episode['episode']}화 [{episode['track']}] " + " · ".join(parts))
    confirmed = [e["episode"] for e in report["episodes"] if e.get("fragment_confirmations_changed")]
    if confirmed:
        lines.append(
            "이름 조각 확인이 바뀐 회차(뒤 회차 조각 스캔이 읽는다): "
            + ", ".join(f"{episode}화" for episode in confirmed)
        )
    model = report["model_facts"]
    stripped = (
        f"표기 비움 {model['label_only_stripped']}"
        if report["options"]["strip_label_only_model_surfaces"]
        else "이번 실행은 손대지 않음"
    )
    lines.append(
        f"모델 사실: 유지 {model['kept']} · 화자 표기에만 이름 {model['label_only']}({stripped}) · "
        f"예고 판정 어긋남 {model['preview_drift']} · 엔딩 뒤 구간 줄 번호 {model['outside_view']}"
    )
    moves = report["reveal_moves"]
    by_kind = {kind: [m for m in moves if m["kind"] == kind] for kind in ("earlier", "later", "new", "gone")}
    lines.append(
        f"이름 첫 공개 이동: 앞당겨짐 {len(by_kind['earlier'])} · 늦춰짐 {len(by_kind['later'])} · "
        f"새로 생김 {len(by_kind['new'])} · 사라짐 {len(by_kind['gone'])}"
    )
    labels = {"earlier": "앞당겨짐", "later": "늦춰짐", "new": "새로 생김", "gone": "사라짐"}
    for kind, items in by_kind.items():
        if items:
            shown = ", ".join(f"{m['surface']} {_ep(m['before'])}→{_ep(m['after'])}" for m in items)
            lines.append(f"  {labels[kind]}: {shown}")
    lines.extend(_simulation_lines(report["policy_simulation"], report["anime_id"]))
    enrichment = report["enrichment"]
    lines.append(
        f"보강 후보: 참조가 끊길 후보 {enrichment['broken_candidates']}"
        f"(그중 안전 재판정 대기 {enrichment['rejudge_blocked']})"
    )
    sensitive = report["registry_sensitive_surfaces"]
    lines.append(
        "레지스트리 민감 표기: "
        + (", ".join(sensitive) if sensitive else "없음(일본어 표기만 바뀌어 레지스트리 공개 회차는 그대로)")
    )
    if report["sql_checks"]:
        lines.append(f"확인 SQL {len(report['sql_checks'])}건 — JSON의 sql_checks")
    return "\n".join(lines)


# ── 내부 ──────────────────────────────────────────────────────────────
def _first_reveals(anime: int, facts: Sequence[SubtitleFact]) -> dict[str, tuple[str, int]]:
    first: dict[str, tuple[str, int]] = {}
    for fact in name_exposure_derive_facts(anime, facts):
        key = normalize_name_key(fact.surface)
        if key and (key not in first or fact.episode < first[key][1]):
            first[key] = (fact.surface, fact.episode)
    return first


def _row_surfaces(row: NamePolicyRow) -> tuple[str, ...]:
    return tuple(s for s in (row.surface, *row.surfaces, *row.readings) if s)


def _earliest(row: NamePolicyRow, seen: Mapping[str, tuple[str, int]]) -> int | None:
    """그 행이 선언한 표기(표시·표면·병기) 가운데 자막이 가장 이르게 공개한 회차(정책 계산과 같은 대조)."""
    episodes = [
        seen[key][1] for surface in _row_surfaces(row) if (key := normalize_name_key(surface)) in seen
    ]
    return min(episodes) if episodes else None


def _classify(row: NamePolicyRow, before: int | None, after: int | None) -> PolicyMoveKind | None:
    """자막 근거의 변화가 그 행에 무엇을 하나 — 다른 근거가 이미 더 이르면 아무것도 하지 않는다."""
    stored = row.reveal_start
    if after is not None and (before is None or after < before):
        return PolicyMoveKind.EARLIER if stored is None or after < stored else None
    if stored is None or before is None or stored < before:
        return None
    if row.reveal_basis == BASIS_SUBTITLE:
        return PolicyMoveKind.LATER_BLOCKED
    return PolicyMoveKind.LATER_RECOMPUTED


def _model_totals(results: Sequence[EpisodeRescan]) -> dict[str, int]:
    keys = ("kept", "label_only", "label_only_stripped", "preview_drift", "outside_view")
    proven = [r for r in results if r.status is not EpisodeStatus.SKIPPED]
    return {key: sum(getattr(r.model, key) for r in proven) for key in keys}


def _episode_json(result: EpisodeRescan) -> dict[str, Any]:
    return {
        "episode": result.episode,
        "status": result.status.value,
        "reason": result.reason.value if result.reason is not None else None,
        "reason_text": SKIP_DESCRIPTIONS[result.reason] if result.reason is not None else "",
        "detail": result.detail,
        "track": result.track,
        "file": result.file_label,
        "old_version": result.old_version,
        "new_version": result.new_version,
        "line_count_basis": result.line_count_basis,
        "verified_anchors": result.verified_anchors,
        "bounds": result.bounds,
        "added": [_row_json(row) for row in result.added],
        "removed": [_row_json(row) for row in result.removed],
        "model_facts": {
            "kept": result.model.kept,
            "label_only": result.model.label_only,
            "label_only_stripped": result.model.label_only_stripped,
            "preview_drift": result.model.preview_drift,
            "outside_view": result.model.outside_view,
        },
        # 이 회차가 확인해 준 이름 조각과, 저장된 확인과 다른가(쓰기 모드면 사실과 별개로 바꿔 쓴다).
        "fragment_confirmations": [
            {"surface": item.surface, "entity_ref": item.entity_ref} for item in result.confirmations
        ],
        "fragment_confirmations_changed": result.confirmations_changed,
    }


def _row_json(row: FactRow) -> dict[str, Any]:
    return {
        "surface": row.surface,
        "evidence": row.evidence,
        "lines": list(row.lines),
        "preview": row.preview,
        "growth": row.growth,
        "fragment": row.fragment,
    }


def _simulation_json(simulation: PolicySimulation | None) -> dict[str, Any]:
    if simulation is None:
        return {"available": False, "moves": [], "new_rows": []}
    return {
        "available": True,
        "moves": [
            {
                "name_key": m.name_key,
                "kind": m.kind.value,
                "stored_reveal": m.stored_reveal,
                "reveal_basis": m.reveal_basis,
                "subtitle_before": m.subtitle_before,
                "subtitle_after": m.subtitle_after,
            }
            for m in simulation.moves
        ],
        "new_rows": [{"surface": r.surface, "after": r.after} for r in simulation.new_rows],
    }


def _simulation_lines(simulation: Mapping[str, Any], anime: int) -> list[str]:
    if not simulation["available"]:
        return ["이름 정책 모의: 정책 행을 읽지 못해 생략 — JSON의 sql_checks로 확인"]
    moves = simulation["moves"]
    by_kind = {kind.value: [m for m in moves if m["kind"] == kind.value] for kind in PolicyMoveKind}
    lines = [
        "이름 정책 모의(저장 행 기준, 자막 축만): "
        f"앞당겨질 행 {len(by_kind['earlier'])} · "
        f"단조 병합에 막혀 늦춰지지 않을 행 {len(by_kind['later_blocked'])} · "
        f"다음 잡이 다시 계산할 행 {len(by_kind['later_recomputed'])} · "
        f"근거가 사라져도 그대로 남을 행 {len(by_kind['stranded'])} · "
        f"고정돼 움직이지 않을 행 {len(by_kind['pinned'])} · "
        f"새 자막 행 {len(simulation['new_rows'])}"
    ]
    for move in by_kind["earlier"]:
        stored, after = _ep(move["stored_reveal"]), _ep(move["subtitle_after"])
        lines.append(
            f"  앞당겨짐 {move['name_key']}: 저장 {stored} → {after} (다시 만들어질 경계 [{after}, {stored}))"
        )
    for move in by_kind["later_blocked"]:
        lines.append(
            f"  막힘 {move['name_key']}: 저장 {_ep(move['stored_reveal'])}(자막 근거) · "
            f"자막 근거 {_ep(move['subtitle_before'])}→{_ep(move['subtitle_after'])} — 근거 초기화 대상"
        )
        lines.append(
            f"    reset-reveal-basis --anime-id {anime} --name-key {shlex.quote(move['name_key'])}"
            f" --expect-reveal-start {move['stored_reveal']}"
        )
    for move in by_kind["stranded"]:
        lines.append(
            f"  그대로 남음 {move['name_key']}: 저장 {_ep(move['stored_reveal'])} · 자막 근거 "
            f"{_ep(move['subtitle_before'])}→없음 — 자막 단독 행이라 다음 잡이 다시 계산하지 않는다"
            "(근거 초기화로 안 늦춰진다 — 수동 등록으로 공개 회차를 정할 대상)"
        )
    for move in by_kind["later_recomputed"]:
        lines.append(
            f"  다시 계산 {move['name_key']}: 저장 {_ep(move['stored_reveal'])}({move['reveal_basis']}) · "
            f"자막 근거 {_ep(move['subtitle_before'])}→{_ep(move['subtitle_after'])}"
        )
    for move in by_kind["pinned"]:
        lines.append(
            f"  고정 {move['name_key']}: 저장 {_ep(move['stored_reveal'])}(사람이 고정) · 자막 근거 "
            f"{_ep(move['subtitle_before'])}→{_ep(move['subtitle_after'])} — 다음 잡이 움직이지 않는다"
        )
    if simulation["new_rows"]:
        shown = ", ".join(f"{r['surface']} {_ep(r['after'])}" for r in simulation["new_rows"])
        lines.append(f"  새 자막 행: {shown}")
    return lines


def _sql_checks(
    anime: int,
    results: Sequence[EpisodeRescan],
    simulation: PolicySimulation | None,
    sensitive: Sequence[str],
) -> list[dict[str, str]]:
    """모의가 못 보는 것을 운영 DB에서 읽기 전용으로 확인하는 SQL(이 명령은 실행하지 않는다)."""
    checks: list[dict[str, str]] = []
    surfaces = sorted({row.surface for r in results for row in (*r.added, *r.removed)})
    if simulation is None and surfaces:
        checks.append(
            {
                "purpose": "바뀐 표기를 선언한 정책 행(정책 모의를 못 돌렸을 때 손으로 대조)",
                "sql": (
                    "SELECT name_key, surface, reveal_start, reveal_basis, source, readings"
                    " FROM name_exposure_policy"
                    f" WHERE anime_id = {anime} AND (surface = ANY({_array(surfaces)})"
                    f" OR surfaces && {_array(surfaces)} OR readings && {_array(surfaces)})"
                    " ORDER BY name_key;"
                ),
            }
        )
    if sensitive:
        checks.append(
            {
                "purpose": "라틴·한글 표기 변화가 닿을 수 있는 레지스트리 행",
                "sql": (
                    "SELECT name_key, surface, reveal_start, reveal_basis FROM name_exposure_policy"
                    f" WHERE anime_id = {anime} AND source = 'registry'"
                    f" AND (surface = ANY({_array(sensitive)}) OR surfaces && {_array(sensitive)})"
                    " ORDER BY name_key;"
                ),
            }
        )
    blocked = (
        [
            m.name_key
            for m in simulation.moves
            if m.kind
            in (PolicyMoveKind.LATER_BLOCKED, PolicyMoveKind.STRANDED, PolicyMoveKind.PINNED)
        ]
        if simulation is not None
        else []
    )
    if blocked:
        checks.append(
            {
                "purpose": "단조 병합·고정에 막히거나 근거가 사라져도 남을 행(초기화·수동 등록 전 값 확인)",
                "sql": (
                    "SELECT name_key, surface, reveal_start, reveal_basis, source, readings"
                    f" FROM name_exposure_policy WHERE anime_id = {anime}"
                    f" AND name_key = ANY({_array(blocked)}) ORDER BY name_key;"
                ),
            }
        )
    return checks


def _array(values: Sequence[str]) -> str:
    quoted = ", ".join("'" + value.replace("'", "''") + "'" for value in values)
    return f"ARRAY[{quoted}]::text[]"


def _row_text(row: Mapping[str, Any]) -> str:
    kind = {"scan_mention": "대사", "scan_speaker": "화자 표기"}.get(row["evidence"], row["evidence"])
    preview = "·예고" if row["preview"] else ""
    growth = "·우주 확대" if row["growth"] else ""
    fragment = "·이름 조각" if row.get("fragment") else ""
    lines = ",".join(str(n) for n in row["lines"])
    return f"{row['surface']}({kind}{fragment}{preview}{growth} {lines}줄)"


def _ep(value: int | None) -> str:
    return "없음" if value is None else f"{value}화"
