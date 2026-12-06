"""자막 줄거리 콜 입력 준비 — 회차 본문 조립·이름 스캔·이름표·화자 렌더·검사 문맥을 한 순서로 묶는다.

줄거리 노드와 A/B 하네스(`evalset/ab/subtitle_synopsis`)가 같은 함수를 부른다. 하네스가 입력
조립·이름표 규칙을 따로 들고 있으면 하네스로 잰 수치가 운영 입력을 대표하지 않는다 — 규칙이 한쪽에서만
고쳐지는 순간 둘이 갈린다. 그래서 「1..N화 자막 → N화 콜 입력」의 순서와 재료는 여기 하나뿐이다.

  1. 회차마다 본문을 조립하고(`inputs.assemble_body` — 복습 대조는 직전 회차 본문들), 그 본문에서 이름표에
     들어올 표기를 훑는다(`names.NameUniverse.scan_episode` — 앞 회차가 확인한 이름 조각을 넘겨받는다).
  2. 1..N화 스캔으로 N화 이름표를 세우고, 화자 표시를 이름표 영문이나 불투명 표지로 렌더한다. 소리 설명
     줄에 남은 감춘 이름도 같은 표지(표시가 아닌 이름표 밖 인물은 「誰か」)로 바꾼다.
  3. 콜 입력(`SynopsisInput`)과 사후 검사 문맥(`checks.CheckContext`)을 같은 이름표·본문에서 만든다.

순수 함수(DB 무접근·LLM 0). 본문 줄은 원문이라 산출의 수명 안에서만 산다 — 저장·로깅 금지.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import TYPE_CHECKING

from llm.prompts_synopsis import SynopsisInput

from pipeline.subtitle.synopsis.checks import check_context
from pipeline.subtitle.synopsis.inputs import assemble_body, render_lines
from pipeline.subtitle.synopsis.names import mask_description

if TYPE_CHECKING:
    from collections.abc import Callable, Iterable, Mapping, Sequence

    from pipeline.subtitle.ports import SubtitleDoc
    from pipeline.subtitle.synopsis.checks import CheckContext
    from pipeline.subtitle.synopsis.inputs import EpisodeBody
    from pipeline.subtitle.synopsis.names import EpisodeNames, NameTable, NameUniverse, RegisteredName


@dataclass(frozen=True)
class EpisodeScan:
    """한 회차의 조립 본문과 그 본문이 이름표에 보탠 것."""

    body: EpisodeBody
    names: EpisodeNames


@dataclass(frozen=True)
class PreparedInput:
    """N화 콜 입력 묶음 — 본문·이름표·화자 렌더·콜 입력·검사 문맥."""

    body: EpisodeBody
    table: NameTable
    speakers: Mapping[str, str]
    inp: SynopsisInput
    check: CheckContext


def scan_next(
    universe: NameUniverse, episode: int, doc: SubtitleDoc, earlier: Sequence[EpisodeScan]
) -> EpisodeScan:
    """`earlier`(회차 오름차순, 자막이 있는 앞 회차만) 다음 회차를 조립하고 훑는다."""
    body = assemble_body(episode, doc, [scan.body for scan in earlier])
    confirmed = [item for scan in earlier for item in scan.names.confirmations]
    return EpisodeScan(body=body, names=universe.scan_episode(body, confirmed))


def prepare_input(
    universe: NameUniverse,
    scans: Sequence[EpisodeScan],
    *,
    work_title: str,
    registered: Iterable[RegisteredName] = (),
    policy_surfaces: Iterable[tuple[str, int | None]] = (),
    is_forward_vocab: Callable[[str], bool] | None = None,
) -> PreparedInput:
    """1..N화 스캔(마지막이 N화) → N화 콜 입력과 검사 문맥."""
    if not scans:
        raise ValueError("대상 회차 스캔 없이 줄거리 입력을 만들지 않는다")
    body = scans[-1].body
    names = list(registered)
    table = universe.build_table([scan.names for scan in scans], body.episode, registered=names)
    speakers = universe.decide_labels(body, table)
    masks = universe.description_masks(body, table, speakers)
    inp = SynopsisInput(
        work_title=work_title,
        episode=body.episode,
        name_table=table.prompt_rows(),
        lines=render_lines(body, speakers, lambda text: mask_description(text, masks)),
    )
    check = check_context(
        body,
        table,
        universe,
        registered=names,
        policy_surfaces=policy_surfaces,
        is_forward_vocab=is_forward_vocab,
    )
    return PreparedInput(body=body, table=table, speakers=speakers, inp=inp, check=check)
