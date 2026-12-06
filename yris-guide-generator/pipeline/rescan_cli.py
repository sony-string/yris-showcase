"""`rescan-subtitle` — 이미 파생된 운영 회차의 결정적 자막 사실을 지금 규칙으로 다시 만든다(LLM 0).

기본은 dry-run이다 — 아무것도 쓰지 않고 회차별 변화·이름 첫 공개 이동·이름 정책 모의·끊길 보강 참조를
보인다. 쓰려면 `--write`를 명시해야 하고, 그 작품의 잡이 대기·실행 중이면 쓰지 않는다(잡이 같은 회차를 다시
쓰면 어느 쪽이 남을지 정해지지 않는다). 무엇을 다시 만들고 무엇을 건드리지 않는지는
`pipeline.subtitle.rescan` 정본.

쓰기 모드도 전 회차를 먼저 계산하고 보고(요약·JSON)를 남긴 **다음에** 쓴다. 쓰는 동안에는 회차마다 쓴 줄을
바로 찍고(`--json-out`이면 파일의 `writes`도 그때그때 고친다), 쓰기 직전마다 잡을 다시 확인해 잡이 들어오면
그 회차부터 멈춘다 — 도중에 끊겨도 무엇을 쓰려 했고 어디까지 썼는지가 남는다. 대사 스캔 표기 우주는
기본으로 옛 결정적 사실의 표기로 묶는다(규칙 변경분만). 지금 우주로 넓히려면 `--include-universe-growth`.

  uv run rescan-subtitle --anime-id 3 --episode-range 1-94
  uv run rescan-subtitle --anime-id 3 --episode-range 37-47 --json-out rescan-3.json
  uv run rescan-subtitle --anime-id 3 --episode-range 1-94 --write

환경: `YRIS_GUIDE_GEN_DSN`·`SUBS_API_KEY`. 사실 근거 축 열(마이그레이션 0178)·이름 조각 확인 표(0179)·
파생 기록의 탈락 진단 열(0186)이 적용된 DB여야 한다. 이름 조각 스캔은 앞 회차가 확인해 준 조각을 읽으므로,
다시 계산한 회차의 확인은 앞에서 뒤로 차례로 넘기고(건너뛴 회차·범위 밖 회차는 저장된 확인), 쓰기 모드는
사실이 그대로여도 확인이 바뀐 회차의 확인을 바꿔 쓴다.
출력은 사람이 읽는 요약과 같은 내용의 JSON이다(`--json-out`이 없으면 요약 뒤에 이어서 찍는다). 둘 다
표기·회차·줄 번호만 담는다(자막 원문 없음).

종료 코드: 0 = 끝까지 돌았다(건너뛴 회차가 있어도) · 1 = 조립 실패(설정·스키마 결손) · 2 = 인자 오류 ·
3 = 쓰기 거부·중단(잡 대기·실행 중 — 시작 전이면 아무것도, 도중이면 그 회차부터 쓰지 않았다. 계산 뒤 다른
쓰기가 앞 회차를 바꿔 그 회차의 이름 조각 확인이 달라졌을 때도 그 뒤 회차부터 쓰지 않는다).

`reset-reveal-basis` — 이름 정책 행 **하나**의 근거 열(`reveal_basis`)만 비운다. 재처리로 자막 근거가 늦어져도
저장 행이 자막 근거로 더 이르면 이름 정책이 그 회차를 지키므로(단조 병합), 틀리게 이른 행은 사실을 고친 뒤
이 명령으로 한 번 풀어야 다음 넓은 범위 잡이 늦은 회차로 다시 계산한다. 행 이름을 명시해야 하고, 기본은
dry-run이며, 행·회차·표면은 그대로 둔다(지우지 않는다). 쓰려면 dry-run이 보인 저장 공개 회차를
`--expect-reveal-start`로 함께 줘야 하고, 쓰기 문장이 그 값을 다시 확인한다. 순서: 재처리 쓰기 → 이 명령 →
넓은 범위 잡.

자막 근거가 사라진 자막 단독 행은 거부한다 — 다음 잡은 자기가 계산한 정책 행만 덮어쓰고, 자막 단독 행은 자막
근거가 없으면 계산되지 않으므로 근거 열을 비워도 공개 회차가 그대로 남는다(비웠다는 출력만 남고 아무것도
안 고쳐진다). 그런 행은 수동 등록으로 공개 회차를 정해야 한다. 같은 모양의 로스터 별칭 행이라 다음 잡이 다시
계산한다는 것을 확인했으면 `--confirm-roster-row`로 진행한다.

  uv run reset-reveal-basis --anime-id 3 --name-key ジーク
  uv run reset-reveal-basis --anime-id 3 --name-key ジーク --expect-reveal-start 37 --write

환경: `YRIS_GUIDE_GEN_DSN`. 종료 코드: 0 = 비웠다·비울 것 없음(이미 자막 근거가 아니다)·dry-run ·
1 = 거부(행 없음·레지스트리/수동 행·사람이 고정한 행·근거가 사라진 자막 단독 행·기대 회차 불일치·
그사이 바뀜) · 2 = 인자 오류
(쓰기에 기대 회차 없음 포함) · 3 = 잡 대기·실행 중.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import TYPE_CHECKING, Protocol

from pipeline.process.models import NameSource
from pipeline.process.name_policy import BASIS_MANUAL, BASIS_SUBTITLE
from pipeline.rescan_impact import (
    build_report,
    registry_surface_keys,
    render_summary,
    stranded_subtitle_row,
    subtitle_reveal_of,
)
from pipeline.subtitle.rescan import EpisodeStatus, RescanOptions, rescan_episodes, write_rescans

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping, Sequence

    from pipeline.process.models import NamePolicyRow
    from pipeline.store_bridge import NamePolicyReader
    from pipeline.subtitle.ports import NameSurfacePort, SubtitleSource
    from pipeline.subtitle.rescan import EpisodeRescan, WriteOutcome
    from pipeline.subtitle.store import SubtitleStore

EXIT_ASSEMBLY = 1
EXIT_REFUSED = 1
EXIT_USAGE = 2
EXIT_JOB_ACTIVE = 3


@dataclass(frozen=True)
class RescanDeps:
    """재처리 명령의 의존 — 자막 저장소·자막 어댑터·이름 포트·정책 행 읽기(없으면 모의 생략)·잡 확인."""

    store: SubtitleStore
    source: SubtitleSource
    names: NameSurfacePort | None
    policies: NamePolicyReader | None
    job_active: Callable[[int], bool]


def main(argv: Sequence[str] | None = None, *, deps: RescanDeps | None = None) -> int:
    parser = _parser()
    args = parser.parse_args(argv)
    try:
        start, end = parse_episode_range(args.episode_range)
    except ValueError as exc:
        parser.print_usage(sys.stderr)
        print(f"rescan-subtitle: {exc}", file=sys.stderr)
        return EXIT_USAGE
    if deps is None:
        try:
            deps = _production_deps(os.environ, args.anime_id)
        except Exception as exc:  # 조립 결손은 사유 한 줄로 끊는다(돌다 말지 않게)
            print(f"rescan-subtitle: 조립 실패 — {exc}", file=sys.stderr)
            return EXIT_ASSEMBLY
    anime = args.anime_id
    if args.write and deps.job_active(anime):
        print(
            f"rescan-subtitle: 작품 {anime}의 잡이 대기·실행 중이다 — 쓰지 않는다"
            "(잡이 같은 회차 사실을 다시 쓸 수 있다). 잡이 끝난 뒤 다시 실행한다.",
            file=sys.stderr,
        )
        return EXIT_JOB_ACTIVE

    options = RescanOptions(
        frozen_universe=not args.include_universe_growth,
        strip_label_only_model_surfaces=args.strip_label_only_model_surfaces,
    )
    # 작품 단위 영향은 쓰기 전 상태를 기준으로 잰다 — 쓰기 모드에서도 무엇이 바뀌었나를 같은 식으로 보인다.
    before = list(deps.store.facts_after(anime, 0))
    stored_policy = deps.policies.name_policy_rows(anime) if deps.policies is not None else None
    candidates = deps.store.candidates(anime)
    # 계산은 쓰기 전에 전 회차를 끝낸다 — 여기서 끊기면 아무것도 쓰이지 않는다.
    results = rescan_episodes(
        anime,
        range(start, end + 1),
        store=deps.store,
        source=deps.source,
        names=deps.names,
        options=options,
    )
    report = build_report(
        anime,
        results,
        all_facts=before,
        stored_policy=stored_policy,
        candidates=candidates,
        options=options,
        episode_range=(start, end),
        write=args.write,
    )
    if args.write:
        report["writes"] = _writes_json(results, None, written=())
    print(render_summary(report))
    payload = json.dumps(report, ensure_ascii=False, indent=2)
    if args.json_out is not None:
        args.json_out.write_text(payload + "\n", encoding="utf-8")
        print(f"JSON: {args.json_out}")
    else:
        print("--- json ---")
        print(payload)
    if not args.write:
        return 0
    return _write_pass(deps, anime, results, report, args.json_out)


def _write_pass(
    deps: RescanDeps,
    anime: int,
    results: Sequence[EpisodeRescan],
    report: dict,
    json_out: Path | None,
) -> int:
    """보고를 남긴 뒤 바뀐 회차를 쓴다 — 쓴 회차는 그때그때 찍고, 잡이 들어오면 그 회차부터 멈춘다."""
    planned = [r.episode for r in results if r.status is EpisodeStatus.CHANGED]
    confirming = [r.episode for r in results if r.confirmations_changed]
    print(
        f"쓰기 시작 — 바뀐 회차 {len(planned)}개를 차례로 쓴다(쓰기 직전마다 잡을 다시 본다)."
        f" 이름 조각 확인만 바꿔 쓸 회차 포함 {len(set(planned) | set(confirming))}개.",
        flush=True,
    )
    written: list[int] = []

    def wrote(result: EpisodeRescan) -> None:
        written.append(result.episode)
        print(
            f"  썼다 {result.episode}화 [{result.track}] {result.old_version} → {result.new_version}",
            flush=True,
        )
        if json_out is not None:
            report["writes"] = _writes_json(results, None, written=written)
            json_out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    outcome = write_rescans(
        deps.store, results, proceed=lambda: not deps.job_active(anime), on_written=wrote
    )
    report["writes"] = _writes_json(results, outcome, written=outcome.written)
    if json_out is not None:
        json_out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    else:
        print("--- writes ---")
        print(json.dumps(report["writes"], ensure_ascii=False, indent=2))
    if outcome.stale:
        print(
            "건너뜀(계산 뒤 활성 버전이 바뀜 — 다시 실행해 새로 계산한다): "
            + ", ".join(f"{episode}화" for episode in outcome.stale)
        )
    if outcome.stopped_at is not None and outcome.stale_blocker is not None:
        print(
            f"rescan-subtitle: {outcome.stale_blocker}화가 계산 뒤 다른 쓰기로 바뀌어 "
            "그 회차의 이름 조각 확인이 계산 때와 다르다 — 그 확인을 읽고 계산한 뒤 회차는 "
            f"{outcome.stopped_at}화부터 쓰지 않았다(쓴 회차 {len(outcome.written)}개). "
            "다시 실행하면 지금 저장된 확인으로 새로 계산한다.",
            file=sys.stderr,
        )
        return EXIT_JOB_ACTIVE
    if outcome.stopped_at is not None:
        print(
            f"rescan-subtitle: 작품 {anime}의 잡이 대기·실행 중이 됐다 — "
            f"{outcome.stopped_at}화부터 쓰지 않았다(쓴 회차 {len(outcome.written)}개). "
            "잡이 끝난 뒤 다시 실행하면 남은 회차만 바뀐다.",
            file=sys.stderr,
        )
        return EXIT_JOB_ACTIVE
    print(f"쓰기 끝 — {len(outcome.written)}/{len(planned)}회차를 썼다.")
    return 0


def _writes_json(
    results: Sequence[EpisodeRescan], outcome: WriteOutcome | None, *, written: Sequence[int]
) -> dict:
    """쓰기 진행 — 계획(바뀐 회차)·쓴 회차·건너뛴 회차·멈춘 회차·끝났는가."""
    return {
        "planned": [r.episode for r in results if r.status is EpisodeStatus.CHANGED],
        "written": list(written),
        "stale": list(outcome.stale) if outcome is not None else [],
        "stopped_at": outcome.stopped_at if outcome is not None else None,
        "stale_blocker": outcome.stale_blocker if outcome is not None else None,
        "finished": outcome is not None and outcome.stopped_at is None,
        # 이름 조각 확인 — 사실이 그대로여도 바꿔 쓰는 회차(뒤 회차 파생·재처리가 읽는다).
        "planned_confirmations": [r.episode for r in results if r.confirmations_changed],
        "confirmations_written": list(outcome.confirmed) if outcome is not None else [],
    }


def parse_episode_range(value: str) -> tuple[int, int]:
    """`시작-끝`(통산 회차, 양끝 포함) — 둘 다 1 이상 정수이고 시작 ≤ 끝."""
    parts = (value or "").strip().split("-")
    if len(parts) != 2 or not all(part.strip().isdigit() for part in parts):
        raise ValueError(f"회차 구간 형식은 시작-끝(정수)이다: {value!r}")
    start, end = (int(part) for part in parts)
    if start < 1 or start > end:
        raise ValueError(f"회차 구간은 1 이상이고 시작 ≤ 끝이어야 한다: {value!r}")
    return start, end


def _parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="rescan-subtitle",
        description="이미 파생된 회차의 결정적 자막 사실을 지금 규칙으로 다시 만든다(LLM 0, 기본 dry-run).",
    )
    parser.add_argument("--anime-id", type=int, required=True, help="작품 id")
    parser.add_argument("--episode-range", required=True, help="통산 회차 구간 시작-끝(예: 1-94)")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument(
        "--dry-run", action="store_true", help="쓰지 않고 보고만 한다(기본값 — 명시해도 같다)"
    )
    mode.add_argument("--write", action="store_true", help="바뀐 회차를 새 버전으로 쓴다")
    parser.add_argument(
        "--include-universe-growth",
        action="store_true",
        help="대사 스캔 표기 우주를 지금 우주로 넓힌다(기본은 옛 결정적 사실의 표기로 묶어 규칙 변경분만)",
    )
    parser.add_argument(
        "--strip-label-only-model-surfaces",
        action="store_true",
        help="화자 표기에만 이름이 있는 모델 사실의 표기를 비운다(따로 승인받은 뒤에만)",
    )
    parser.add_argument("--json-out", type=Path, help="JSON 보고를 이 파일에 쓴다")
    return parser


def _production_deps(env: Mapping[str, str], anime_id: int) -> RescanDeps:
    # 조립은 여기서 한다 — import 시점에 하면 이 모듈을 읽는 것만으로 DB·자격 증명을 요구한다.
    from pipeline.production import build_rescan_deps

    return build_rescan_deps(env, anime_id)


# ── reset-reveal-basis ───────────────────────────────────────────────
class PolicyBasisStore(Protocol):
    """정책 행 읽기 + 근거 열 비우기(process 저장소 — 인메모리·PG 공통)."""

    def name_policy_row(self, anime_id: int, name_key: str) -> NamePolicyRow | None: ...

    def name_policy_rows(self, anime_id: int) -> list[NamePolicyRow]: ...

    def reset_reveal_basis(
        self, anime_id: int, name_key: str, expected_reveal_start: int | None
    ) -> bool: ...


@dataclass(frozen=True)
class ResetDeps:
    """근거 초기화 명령의 의존 — 정책 행·자막 사실 읽기(지금 자막 근거 확인)·잡 확인."""

    policies: PolicyBasisStore
    store: SubtitleStore
    job_active: Callable[[int], bool]


def reset_main(argv: Sequence[str] | None = None, *, deps: ResetDeps | None = None) -> int:
    parser = _reset_parser()
    args = parser.parse_args(argv)
    if args.write and args.expect_reveal_start is None:
        parser.print_usage(sys.stderr)
        print(
            "reset-reveal-basis: --write에는 --expect-reveal-start가 필요하다 — dry-run이 보인 저장 공개"
            " 회차를 그대로 준다(그 값일 때만 비운다)",
            file=sys.stderr,
        )
        return EXIT_USAGE
    if deps is None:
        try:
            from pipeline.production import build_reveal_reset_deps

            deps = build_reveal_reset_deps(os.environ)
        except Exception as exc:  # 조립 결손은 사유 한 줄로 끊는다
            print(f"reset-reveal-basis: 조립 실패 — {exc}", file=sys.stderr)
            return EXIT_ASSEMBLY
    anime, name_key = args.anime_id, args.name_key
    row = deps.policies.name_policy_row(anime, name_key)
    if row is None:
        print(f"reset-reveal-basis: 작품 {anime}에 정책 행 {name_key!r}이 없다", file=sys.stderr)
        return EXIT_REFUSED
    print(_row_text(row))
    registry = registry_surface_keys(deps.policies.name_policy_rows(anime))
    current = subtitle_reveal_of(anime, row, deps.store.facts_after(anime, 0), registry)
    print(f"지금 활성 자막 사실로 다시 계산한 자막 근거: {_episode_text(current)}")
    if row.source in (NameSource.REGISTRY, NameSource.MANUAL):
        print(
            "reset-reveal-basis: 레지스트리·수동 행은 단조 병합을 타지 않는다 — 비울 이유가 없다",
            file=sys.stderr,
        )
        return EXIT_REFUSED
    if row.reveal_basis == BASIS_MANUAL:
        print(
            "reset-reveal-basis: 사람이 공개 회차를 고정한 행이다(근거 manual) — 이 도구로 풀지 않는다."
            " 고정을 풀려면 근거 열을 직접 고친다.",
            file=sys.stderr,
        )
        return EXIT_REFUSED
    if row.reveal_basis != BASIS_SUBTITLE:
        print("근거가 자막이 아니다 — 다음 잡이 이미 새 계산값을 쓴다(비울 것이 없다).")
        return 0
    if stranded_subtitle_row(row, current) and not args.confirm_roster_row:
        print(
            "reset-reveal-basis: 지금 활성 자막 사실에 이 행의 근거가 없고, 행 모양이 자막 단독 행이다"
            " — 다음 잡은 자기가 계산한 정책 행만 덮어쓰는데 자막 단독 행은 근거가 없으면 계산되지 않아,"
            " 근거 열을 비워도 공개 회차가 그대로 남는다. 늦추려면 수동 등록으로 공개 회차를 정한다."
            " 로스터 별칭 행이라 다음 잡이 다시 계산한다는 것을 확인했으면 --confirm-roster-row로 진행한다.",
            file=sys.stderr,
        )
        return EXIT_REFUSED
    if args.expect_reveal_start is not None and row.reveal_start != args.expect_reveal_start:
        print(
            f"reset-reveal-basis: 저장 공개 회차가 {_episode_text(row.reveal_start)}라 기대값 "
            f"{args.expect_reveal_start}화와 다르다 — 행이 그사이 바뀌었다",
            file=sys.stderr,
        )
        return EXIT_REFUSED
    if current is not None and row.reveal_start is not None and current <= row.reveal_start:
        print(
            "주의: 지금 자막 근거도 저장값보다 늦지 않다 — 비워도 다음 잡이 같은 회차를 다시 적는다"
            "(자막 재처리를 먼저 쓴다)."
        )
    if not args.write:
        print("dry-run — 쓰지 않았다. 근거 열을 비우려면 --write.")
        return 0
    if deps.job_active(anime):
        print(
            f"reset-reveal-basis: 작품 {anime}의 잡이 대기·실행 중이다 — 쓰지 않는다"
            "(잡이 같은 행을 다시 쓸 수 있다).",
            file=sys.stderr,
        )
        return EXIT_JOB_ACTIVE
    if not deps.policies.reset_reveal_basis(anime, name_key, args.expect_reveal_start):
        print(
            "reset-reveal-basis: 그사이 행이 바뀌었다(자막 근거가 아니거나 공개 회차가 기대값이 아니다)"
            " — 비우지 않았다",
            file=sys.stderr,
        )
        return EXIT_REFUSED
    print("근거 열을 비웠다 — 다음 넓은 범위 잡이 이 행의 공개 회차를 새로 계산한다.")
    return 0


def _reset_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="reset-reveal-basis",
        description="정책 행 하나의 근거 열을 비워 다음 잡이 공개 회차를 새로 계산하게 한다(기본 dry-run).",
    )
    parser.add_argument("--anime-id", type=int, required=True, help="작품 id")
    parser.add_argument("--name-key", required=True, help="정책 행 이름 키(표기 그대로)")
    parser.add_argument(
        "--expect-reveal-start",
        type=int,
        help="저장 공개 회차가 이 값일 때만 진행한다(다른 값이면 거부) — --write에는 필수",
    )
    parser.add_argument(
        "--confirm-roster-row",
        action="store_true",
        help="자막 근거가 사라진 자막 단독 모양의 행이 실은 로스터 별칭 행임을 확인했다(다음 잡이 다시 계산)",
    )
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true", help="쓰지 않고 보여 주기만 한다(기본값)")
    mode.add_argument("--write", action="store_true", help="근거 열을 비운다")
    return parser


def _row_text(row: NamePolicyRow) -> str:
    readings = ", ".join(row.readings) or "-"
    return (
        f"정책 행 {row.name_key} (작품 {row.anime_id}): 공개 {_episode_text(row.reveal_start)} · "
        f"출처 {row.source.value} · 근거 {row.reveal_basis or '-'} · "
        f"표면 {', '.join(row.all_surfaces())} · 병기 {readings}"
    )


def _episode_text(value: int | None) -> str:
    return "없음" if value is None else f"{value}화"


if __name__ == "__main__":  # pragma: no cover - 콘솔 진입
    raise SystemExit(main())
