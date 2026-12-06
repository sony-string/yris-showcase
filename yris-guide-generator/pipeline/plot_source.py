"""회차 줄거리 원천 해석기 — 위키 줄거리를 읽던 자리가 회차의 원천 판정(위키·자막)에 따라 읽을 글을 고른다.

자막 사용 작품은 회차마다 줄거리 원천을 한 번 정한다(collect `episode_plot_basis` — 행이 곧 고정, 행이 없는
회차는 위키 원천). 자막 원천 회차의 위키 글은 예고문·소개문이거나 비어 있어, 그 회차의 줄거리는 자막 줄거리
노드가 만든 검사 통과 서술이다. 위키 줄거리를 읽던 다섯 곳(추출 입력·검역 근거의 위키 성분·정합 원문 스캔·이름
정책 줄거리 축·원천 이름 목록)과 추출 이름 어휘가 이 해석기 하나를 거친다.

  - 추출 입력·이름 어휘(`lines`): 위키 원천은 위키 살균 본문 줄, 자막 원천은 지금 판정에 맞는 활성
    줄거리의 accepted 문장(한 줄에 한 문장). 그 줄거리가 없으면 `SourceUnavailable`.
  - 정합 스캔·이름 정책·원천 이름 목록(`prose_by_episode`): 위키 원천은 위키 살균 본문, 자막 원천은 줄거리
    문장과 위키 살균 본문의 **합집합**.
  - 검역 근거의 위키 성분(`fandom_lines`): 어느 원천이든 위키 살균 본문 줄(자막 원천이면 예고문) — 줄거리는
    섞지 않는다(채점 노드가 줄거리를 자기 이름표로 따로 싣는다).

**위키 원천 회차는 해석기 이전과 바이트까지 같다** — 판정이 없거나 위키인 회차는 수집 청크를 종전 그대로
읽는다(자막 사용이 꺼진 작품 전부가 이 갈래다).

합집합인 이유: 위키가 나중에 채워지면 그 글도 이름 근거가 된다(글이 늘기만 하므로 공개 회차는 내려가는
방향으로만 움직인다). 줄거리 고유명은 전부 「N화까지 대사에서 불린 표기」로 검사를 통과한 것이라, 줄거리를
이름 근거로 읽어도 대사 목격보다 이른 공개가 생기지 않는다. 추출 입력은 합집합이 아니라 줄거리만이다 —
추출은 그 회차에서 고정이고, 위키 추가분은 따로 덧붙이는 경로(역보강)의 몫이다.

위키 성분에 줄거리를 섞지 않는 이유: 자막 원천 회차의 검역 근거에는 줄거리가 「[자막 줄거리 N]」으로 따로
실린다(위키 원천 회차의 위키 글처럼 추출 입력을 근거로 보는 자리 — `ScoreNode._union_evidence`). 위키 성분에
섞으면 예고문과 검증 통과 서술이 한 이름표 아래에서 구분되지 않는다.

이음은 줄 바꿈이고, 줄거리 문장은 끝에 문장 부호가 없으면 마침표를 붙여 싣는다. 이름 정책 줄거리 축과 정합
스캔은 공백(줄 바꿈 포함)을 사이에 둔 두 낱말을 한 이름으로 읽으므로, 부호 없는 문장 끝 이름과 다음 문장·위키
첫 낱말이 「Taro」+「Kawanami」 → 「Taro Kawanami」로 붙을 수 있다. 문장 부호가 그 경계를 끊는다.
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from typing import TYPE_CHECKING

from pipeline.collect.plot_basis import PLOT_BASIS_SUBTITLE, PLOT_BASIS_WIKI
from pipeline.extract.delta import SOURCE_BASIS_SUBTITLE, SOURCE_BASIS_WIKI, SourceRef
from pipeline.subtitle.synopsis.store import current_synopsis

if TYPE_CHECKING:
    from collections.abc import Iterable

    from pipeline.collect.plot_basis import PlotBasisDecision
    from pipeline.collect.store import InMemoryCollectStore
    from pipeline.collect.store_pg import PostgresCollectStore
    from pipeline.subtitle.synopsis.store import SynopsisRecord, SynopsisStore

# 자막 원천 회차인데 지금 판정에 맞는 활성 줄거리가 없다(줄거리 단계 격리·미실행) — 빈 입력으로 부르지 않는다.
SUBTITLE_SYNOPSIS_MISSING = "subtitle_synopsis_missing"


class SourceUnavailable(LookupError):
    """자막 원천 회차의 줄거리가 없다 — 호출측이 그 회차를 격리한다(빈 입력으로 부르면 「사건 없음」이 정상
    산출로 남는다). `LookupError`라 이름 어휘처럼 「원문 없는 회차는 건너뛴다」는 소비처는 그대로 건너뛴다."""

    def __init__(self, anime_id: int, episode_ordinal: int, reason: str = SUBTITLE_SYNOPSIS_MISSING) -> None:
        super().__init__(f"{reason}: anime={anime_id} n={episode_ordinal}")
        self.anime_id = anime_id
        self.episode_ordinal = episode_ordinal
        self.reason = reason


@dataclass(frozen=True)
class PlotInput:
    """추출 입력 — 줄과 그 줄을 읽은 원천 판(판을 모르면 None — 위키 청크 없음 등)."""

    lines: tuple[str, ...]
    ref: SourceRef | None


@dataclass(frozen=True)
class PlotSourceResolver:
    """회차 원천 판정 → 읽을 글. 상태가 없다(저장소 참조뿐) — 소비처마다 만들어도 같은 답을 낸다.

    `synopsis`가 None이면 자막 줄거리 미배선이다: 자막 원천 회차의 추출 입력은 없음(`SourceUnavailable`),
    합집합은 위키 글만이다.
    """

    collect: InMemoryCollectStore | PostgresCollectStore
    synopsis: SynopsisStore | None = None

    def basis(self, anime_id: int, episode_ordinal: int) -> str:
        decision = self.collect.get_plot_basis(anime_id, episode_ordinal)
        return PLOT_BASIS_SUBTITLE if _is_subtitle(decision) else PLOT_BASIS_WIKI

    def current_synopsis(self, anime_id: int, episode_ordinal: int) -> SynopsisRecord | None:
        """지금 판정에 맞는 활성 줄거리(자막 원천 회차가 아니거나 없으면 None)."""
        if self.synopsis is None:
            return None
        decision = self.collect.get_plot_basis(anime_id, episode_ordinal)
        if not _is_subtitle(decision):
            return None
        return current_synopsis(self.synopsis.active(anime_id, episode_ordinal), decision)

    # ── 추출 입력·이름 어휘(extract `SourceProvider`) ────────────────────
    def lines(self, anime_id: int, episode_ordinal: int) -> tuple[str, ...]:
        """추출 입력 줄 — 위키 원천은 살균 본문 줄(종전 그대로), 자막 원천은 줄거리 문장(없으면 예외)."""
        return self.read(anime_id, episode_ordinal).lines

    def read(self, anime_id: int, episode_ordinal: int) -> PlotInput:
        """추출 입력 줄 + 그 줄을 읽은 원천 판(위키 개정 번호·자막 줄거리 판 번호)."""
        decision = self.collect.get_plot_basis(anime_id, episode_ordinal)
        if not _is_subtitle(decision):
            chunk = self.collect.get_source_chunk(anime_id, episode_ordinal)
            if chunk is None:
                return PlotInput(lines=(), ref=None)
            return PlotInput(
                lines=tuple(chunk.sanitized_text.split("\n")),
                ref=SourceRef(basis=SOURCE_BASIS_WIKI, revision=chunk.source_revision),
            )
        record = (
            None
            if self.synopsis is None
            else current_synopsis(self.synopsis.active(anime_id, episode_ordinal), decision)
        )
        if record is None:
            raise SourceUnavailable(anime_id, episode_ordinal)
        return PlotInput(lines=record.accepted_texts, ref=_synopsis_ref(record))

    # ── 정합 스캔·이름 정책·원천 이름 목록 ─────────────────────────────
    def prose_by_episode(self, anime_id: int, ordinals: Iterable[int]) -> list[tuple[int, str]]:
        """(회차, 줄거리 글) — 글이 빈 회차는 뺀다. 자막 원천 회차는 줄거리 문장 + 위키 글의 합집합.

        판정·활성 줄거리는 작품당 한 번씩만 읽는다(회차마다 조회하지 않는다).
        """
        decisions = {d.episode_ordinal: d for d in self.collect.plot_basis_decisions(anime_id)}
        subtitle = {n for n, decision in decisions.items() if _is_subtitle(decision)}
        actives = self.synopsis.actives(anime_id) if self.synopsis is not None and subtitle else {}
        out: list[tuple[int, str]] = []
        for ordinal in ordinals:
            chunk = self.collect.get_source_chunk(anime_id, ordinal)
            wiki = chunk.sanitized_text if chunk is not None else ""
            if ordinal not in subtitle:
                if wiki:
                    out.append((ordinal, wiki))
                continue
            record = current_synopsis(actives.get(ordinal), decisions[ordinal])
            parts = [_terminated(text) for text in record.accepted_texts] if record is not None else []
            if wiki:
                parts.append(wiki)
            text = "\n".join(parts)
            if text:
                out.append((ordinal, text))
        return out

    # ── 검역 근거의 위키 성분 ─────────────────────────────────────────
    def fandom_lines(self, anime_id: int, episode_ordinal: int) -> list[str]:
        """위키 살균 본문의 빈 줄 아닌 줄 — 회차 원천과 무관하게 위키 글만(줄거리는 검역 근거가 아니다)."""
        chunk = self.collect.get_source_chunk(anime_id, episode_ordinal)
        if chunk is None:
            return []
        return [line for line in chunk.sanitized_text.split("\n") if line.strip()]


@dataclass(frozen=True)
class SynopsisSourceGate:
    """추출 원천 관문(줄거리 단계가 선 조립) — 자막 원천 회차에 지금 판정에 맞는 활성 줄거리가 없을 때만 사유.

    그 회차는 콜 없이 (회차×블록) 단위로 격리된다(`ExtractNode.source_gate`). 빈 입력으로 부르면 모델이
    「사건 없음」을 선언해 그 회차가 정상 0건으로 남는다 — 조용한 성공이다. 줄거리가 있으면 사유가 없고 추출은
    해석기의 줄거리 문장을 읽는다. 위키 원천 회차는 언제나 사유가 없다(종전 그대로).

    줄거리 단계가 서지 않은 조립은 수집 판정 관문(`collect.plot_basis.PlotBasisSourceGate` — 자막 원천 회차
    전부 「단계 없음」)을 쓴다.
    """

    resolver: PlotSourceResolver

    def unavailable_reason(self, anime_id: int, episode_ordinal: int) -> str | None:
        if self.resolver.basis(anime_id, episode_ordinal) != PLOT_BASIS_SUBTITLE:
            return None
        if self.resolver.current_synopsis(anime_id, episode_ordinal) is None:
            return SUBTITLE_SYNOPSIS_MISSING
        return None


_SENTENCE_END = re.compile(r"[.!?…][\"'’”)\]]*$")


def _terminated(sentence: str) -> str:
    """문장 끝에 문장 부호가 없으면 마침표를 붙인다 — 다음 줄의 첫 낱말과 한 이름으로 붙지 않게."""
    text = sentence.rstrip()
    return text if _SENTENCE_END.search(text) else text + "."


def _is_subtitle(decision: PlotBasisDecision | None) -> bool:
    return decision is not None and decision.basis == PLOT_BASIS_SUBTITLE


def _synopsis_ref(record: SynopsisRecord) -> SourceRef | None:
    """줄거리 판의 원천 판 — 판 번호가 매겨지지 않은 기록(저장 전)은 None."""
    version = getattr(record, "version", None)
    if not isinstance(version, int) or version < 1:
        return None
    return SourceRef(basis=SOURCE_BASIS_SUBTITLE, synopsis_version=version)
