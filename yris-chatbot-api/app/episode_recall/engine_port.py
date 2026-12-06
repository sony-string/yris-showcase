"""엔진 포트 — api(FDH-256)와 engine(FDH-255)의 경계(SPEC-FDH-112-api §3.5).

api는 이 모듈의 타입만 안다. 엔진 구현은 `app/episode_recall/engine/` 패키지가 `create_engine`을
내보내고, 아래 `create_engine`이 그것을 적재한다(엔진 패키지 교체만으로 붙는다).

- 실패는 예외로 알린다. `CorpusUnavailable`만 `recall-unsupported`(SD-14), 그 밖은
  `recall-upstream-failed`(SPEC §2.4 8). 오류 코드는 api가 정한다.
- 기한 취소는 api가 태스크 취소로 보낸다. 엔진은 `CancelledError`를 삼키지 않고 올린다.
- api의 결과 모양 검사: 후보 3개 이하·중복 없음·`off_topic`이면 0개·시즌·회차 1 이상
  (`app.episode_recall.recall.check_outcome`).
"""

from __future__ import annotations

from collections.abc import Mapping
from dataclasses import dataclass
from typing import Literal, Protocol

from app.episode_recall.trace import TraceRecorder


@dataclass(frozen=True)
class RecallInput:
    anime_id: int
    lang: Literal["ko", "en"]
    text: str  # 앞뒤 공백을 뺀 이번 입력
    utterances: list[str]  # 이전 주제 안 발화, 오래된 순
    turn: int  # 이번 입력 순서 1~5
    deadline_at: int  # 작업 기한, epoch 밀리초


class CorpusUnavailable(Exception):
    """그 작품에 설정 모델·차원의 근거 청크가 0행."""


@dataclass(frozen=True)
class SearchedEpisode:
    episode_ordinal: int
    chunk_keys: list[str]


@dataclass(frozen=True)
class EpisodeVerdict:
    episode_ordinal: int
    verdict: Literal["supported", "partial", "contradicted", "insufficient"]


@dataclass(frozen=True)
class RecallOutcome:
    topic: Literal["related", "off_topic"]
    candidates: list[tuple[int, int]]  # (시즌, 시즌 내 회차), 검색 점수 순
    search_query: str | None  # off_topic이면 None
    searched: list[SearchedEpisode]  # ③ 회차별 근거 키
    verdicts: list[EpisodeVerdict]  # ④ 회차별 판정
    prompt_hashes: dict[str, str]  # "topic"·"verify"
    models: dict[str, str]  # "topic"·"embed"·"verify"


class RecallEngine(Protocol):
    async def run(self, inp: RecallInput, tracer: TraceRecorder) -> RecallOutcome: ...
    async def aclose(self) -> None: ...


async def create_engine(env: Mapping[str, str]) -> RecallEngine:
    """엔진 생성 — 구현은 engine 슬라이스(FDH-255)의 `app.episode_recall.engine.create_engine`.

    설정 검증·클라이언트·DB 풀·프롬프트 적재까지만 하고 DB에는 접속하지 않는다
    (SPEC-FDH-112-engine §3.1). 빠진 설정이 있으면 예외를 내 기동을 막는다.
    """
    from app.episode_recall.engine import create_engine as engine_factory

    return await engine_factory(env)
