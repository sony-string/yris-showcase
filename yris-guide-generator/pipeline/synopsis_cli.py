"""`retract-synopsis` — 받아들인 자막 줄거리 판을 사람이 거둔다(활성만 내리고 판은 남긴다, LLM 0).

자막 줄거리는 한 번 받아들이면 고정이고, 그 문장이 이름 정책 줄거리 축·정합 원문 스캔·원천 이름 목록의
근거가 된다. 그래서 받아들인 뒤에 문제가 드러나면 — 이름 검사 규칙을 고쳤다, AniList가 별칭을 정체 별칭으로
옮겼다, 화자 표기 재처리로 이름 근거가 늦어졌다, 줄거리에 이른 이름이 섞인 것을 나중에 찾았다 — 그 판이
잡마다 같은 이름을 다시 연다. 이 명령이 그 판의 활성을 내리면:

  - 다음 잡부터 그 회차 줄거리를 읽는 자리(이름 정책 줄거리 축·정합 스캔·원천 이름 목록)가 그 판을 읽지
    않는다. 줄거리 축이 준 공개 회차는 결정적 근거라 다음 잡이 새로 계산한다(단조로 굳지 않는다).
  - 다음 잡의 줄거리 단계가 그 회차를 다시 계획해 지금 규칙으로 새 판을 만든다(회차당 줄거리·검증 콜 —
    유료).
  - 판과 문장은 지우지 않는다(무엇을 읽었는지 남는다 — 추가 전용).

거두지 **않는** 것: 그 판에서 이미 뽑은 delta와 레지스트리 이름. 추출은 존재 기반이라 다시 돌지 않는다 —
문장이 delta로 굳었으면 그 회차 재추출이 따로 필요하다(지금은 재추출 명령이 없다).

고르는 법(겹치면 모두 만족하는 판만): 회차 구간의 활성 판 전부 · `--stale-rules`는 지금 규칙 세대와 다른
판만 · `--word`는 받아들인 문장에 그 낱말(대소문자 무시, 낱말 경계)이 든 판만.

기본은 dry-run이다 — 고른 판과 이유만 보인다. `--write`는 그 작품의 잡이 대기·실행 중이면 쓰지 않고, 판마다
「아직 그 판이 활성일 때만」 내린다(그사이 다른 판이 활성이 됐으면 건드리지 않는다).

  uv run retract-synopsis --anime-id 9 --episode-range 1-24
  uv run retract-synopsis --anime-id 9 --episode-range 1-24 --stale-rules
  uv run retract-synopsis --anime-id 9 --episode-range 3-5 --word Slur --write

환경: `YRIS_GUIDE_GEN_DSN`. 줄거리 표(마이그레이션 0191)가 있는 DB여야 한다. 출력은 회차·판 번호·규칙 세대·
문장 순번뿐이다(자막 원문 없음).

종료 코드: 0 = 끝까지 돌았다(고른 판이 없어도) · 1 = 조립 실패·그사이 바뀐 판이 있어 일부를 못 내림 ·
2 = 인자 오류 · 3 = 잡 대기·실행 중이라 쓰지 않음.
"""

from __future__ import annotations

import argparse
import os
import re
import sys
from dataclasses import dataclass
from typing import TYPE_CHECKING

from pipeline.rescan_cli import parse_episode_range
from pipeline.subtitle.synopsis.node import RULE_VERSION

if TYPE_CHECKING:
    from collections.abc import Callable, Sequence

    from pipeline.subtitle.synopsis.store import SynopsisRecord, SynopsisStore

EXIT_FAILED = 1
EXIT_USAGE = 2
EXIT_JOB_ACTIVE = 3


@dataclass(frozen=True)
class RetractDeps:
    """철회 명령의 의존 — 줄거리 저장소·잡 확인(외부 소스·LLM 없음)."""

    store: SynopsisStore
    job_active: Callable[[int], bool]


@dataclass(frozen=True)
class Target:
    """철회 후보 판 하나 — 회차·판·규칙 세대·이유(고른 조건)·낱말이 든 문장 순번."""

    episode: int
    version: int
    rule_version: str
    reasons: tuple[str, ...]
    word_sentences: tuple[int, ...] = ()


def select_targets(
    actives: dict[int, SynopsisRecord],
    episodes: tuple[int, int],
    *,
    stale_rules: bool = False,
    words: Sequence[str] = (),
) -> list[Target]:
    """활성 판 가운데 철회할 것을 고른다 — 조건을 모두 만족하는 판만, 회차 오름차순."""
    start, end = episodes
    patterns = [re.compile(rf"\b{re.escape(word)}\b", re.IGNORECASE) for word in words if word.strip()]
    out: list[Target] = []
    for episode in sorted(actives):
        record = actives[episode]
        if not start <= episode <= end:
            continue
        reasons = ["구간"]
        if stale_rules:
            if record.rule_version == RULE_VERSION:
                continue
            reasons.append(f"규칙 세대 {record.rule_version} ≠ {RULE_VERSION}")
        hits: tuple[int, ...] = ()
        if patterns:
            hits = tuple(
                sentence.seq
                for sentence in record.accepted_sentences
                if any(pattern.search(sentence.text) for pattern in patterns)
            )
            if not hits:
                continue
            reasons.append(f"낱말 {', '.join(words)}")
        out.append(Target(episode, record.version, record.rule_version, tuple(reasons), hits))
    return out


def main(argv: Sequence[str] | None = None, *, deps: RetractDeps | None = None) -> int:
    parser = _parser()
    args = parser.parse_args(argv)
    try:
        episodes = parse_episode_range(args.episode_range)
    except ValueError as exc:
        parser.print_usage(sys.stderr)
        print(f"retract-synopsis: {exc}", file=sys.stderr)
        return EXIT_USAGE
    if deps is None:
        try:
            from pipeline.production import build_synopsis_retract_deps

            deps = build_synopsis_retract_deps(os.environ)
        except Exception as exc:  # 조립 결손은 사유 한 줄로 끊는다
            print(f"retract-synopsis: 조립 실패 — {exc}", file=sys.stderr)
            return EXIT_FAILED
    anime = args.anime_id
    targets = select_targets(
        deps.store.actives(anime), episodes, stale_rules=args.stale_rules, words=args.word or ()
    )
    if not targets:
        print(f"작품 {anime} {episodes[0]}–{episodes[1]}화에 고른 조건의 활성 줄거리 판이 없다.")
        return 0
    for target in targets:
        hits = f" · 낱말이 든 문장 {list(target.word_sentences)}" if target.word_sentences else ""
        print(
            f"{target.episode}화 판 {target.version} (규칙 {target.rule_version}) — "
            f"{' · '.join(target.reasons)}{hits}"
        )
    print(
        f"고른 판 {len(targets)}개. 거두면 다음 잡부터 줄거리 축·정합 스캔·원천 이름 목록이 읽지 않고 줄거리"
        " 단계가 새 판을 만든다(유료 콜). 이미 뽑은 delta·레지스트리 이름은 그대로다."
    )
    if not args.write:
        print("dry-run — 쓰지 않았다. 활성을 내리려면 --write.")
        return 0
    if deps.job_active(anime):
        print(
            f"retract-synopsis: 작품 {anime}의 잡이 대기·실행 중이다 — 쓰지 않는다"
            "(잡이 같은 회차를 읽거나 쓴다).",
            file=sys.stderr,
        )
        return EXIT_JOB_ACTIVE
    changed: list[Target] = []
    for target in targets:
        if deps.store.deactivate(anime, target.episode, target.version):
            print(f"{target.episode}화 판 {target.version} 활성을 내렸다.")
        else:
            changed.append(target)
            print(f"{target.episode}화 판 {target.version}은 그사이 활성이 아니다 — 건드리지 않았다.")
    if changed:
        print(f"retract-synopsis: 그사이 바뀐 판 {len(changed)}개는 내리지 않았다", file=sys.stderr)
        return EXIT_FAILED
    return 0


def _parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="retract-synopsis",
        description=(
            "받아들인 자막 줄거리 판의 활성을 내려 다음 잡이 지금 규칙으로 다시 만들게 한다(기본 dry-run)."
        ),
    )
    parser.add_argument("--anime-id", type=int, required=True, help="작품 id")
    parser.add_argument("--episode-range", required=True, help="통산 회차 구간 A-B")
    parser.add_argument(
        "--stale-rules", action="store_true", help="지금 규칙 세대와 다른 세대로 만든 판만 고른다"
    )
    parser.add_argument(
        "--word",
        action="append",
        help="받아들인 문장에 이 낱말이 든 판만 고른다(여러 번 줄 수 있다 — 하나라도 들면)",
    )
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true", help="쓰지 않고 보여 주기만 한다(기본값)")
    mode.add_argument("--write", action="store_true", help="고른 판의 활성을 내린다")
    return parser


if __name__ == "__main__":  # pragma: no cover - 콘솔 진입
    raise SystemExit(main())
