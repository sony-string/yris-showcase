"""①·④·⑤·⑥의 입출력 모양(SPEC-FDH-112-engine §3.2·§3.5·§3.6, ARCH §5 단계 출력 계약).

I/O가 없는 순수 함수만 둔다 — 호출·트레이스·지표는 `engine.py`가 맡는다.
"""

from __future__ import annotations

from collections import defaultdict
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from typing import Any

from app.episode_recall.engine.db import AnimeTitles
from app.episode_recall.engine.openai import FormatViolation
from app.episode_recall.engine.prompts import TOPICS, VERDICTS
from app.episode_recall.engine.search import EpisodeEvidence

MAX_CANDIDATES = 3
INSUFFICIENT = "insufficient"


# ── ① 주제 판정·검색문 ──────────────────────────────────────────────


@dataclass(frozen=True)
class TopicDecision:
    topic: str  # related | off_topic
    search_query: str | None  # off_topic이면 None


def anime_field(titles: AnimeTitles | None) -> dict[str, str] | None:
    """① 입력 `anime` — 영어 제목 하나만 싣는다. 행이 없거나 영어 제목이 비면 null."""
    if titles is None or not titles.title_english or not titles.title_english.strip():
        return None
    return {"title_english": titles.title_english}


def topic_payload(
    *,
    language: str,
    anime: dict[str, str] | None,
    previous: Sequence[str],
    current: str,
    hints: Sequence[Mapping[str, str | None]],
) -> dict[str, Any]:
    """① 입력 — JSON 데이터 필드로만 넘긴다(§3.2). 이전 발화는 오래된 순."""
    return {
        "language": language,
        "anime": anime,
        "previousMessages": list(previous),
        "currentMessage": current,
        "glossaryHints": [dict(h) for h in hints],
    }


def parse_topic(raw: Any) -> TopicDecision:
    """① 출력 검증. `related`인데 검색문이 비면 형식 위반(§3.2)."""
    if not isinstance(raw, Mapping):
        raise FormatViolation
    topic = raw.get("topic")
    query = raw.get("searchQuery")
    summary = raw.get("clueSummary")
    if topic not in TOPICS or not isinstance(query, str) or not isinstance(summary, str):
        raise FormatViolation
    if topic == "off_topic":
        return TopicDecision(topic="off_topic", search_query=None)
    query = query.strip()
    if not query:
        raise FormatViolation
    return TopicDecision(topic="related", search_query=query)


# ── ④ 근거 검증 ─────────────────────────────────────────────────────


def label_for(position: int) -> str:
    return f"C{position}"


def verify_payload(
    *, messages: Sequence[str], search_query: str, episodes: Sequence[EpisodeEvidence]
) -> tuple[dict[str, Any], dict[str, int]]:
    """④ 입력과 라벨 → 통산 회차 표. 라벨은 회차 점수 순으로 C1부터(§3.5).

    회차 번호·제목·`chunk_key`는 넣지 않는다 — 근거 본문만.
    """
    labels: dict[str, int] = {}
    candidates = []
    for position, episode in enumerate(episodes, start=1):
        label = label_for(position)
        labels[label] = episode.episode_ordinal
        candidates.append({"label": label, "evidence": list(episode.texts)})
    payload = {"messages": list(messages), "searchQuery": search_query, "candidates": candidates}
    return payload, labels


def parse_verify(raw: Any) -> list[Any]:
    """④ 출력의 겉모양만 검증(`episodes` 목록). 항목 단위 값은 `resolve_verdicts`가 거른다."""
    if not isinstance(raw, Mapping):
        raise FormatViolation
    episodes = raw.get("episodes")
    if not isinstance(episodes, list):
        raise FormatViolation
    return episodes


@dataclass(frozen=True)
class VerdictResolution:
    by_label: dict[str, str]  # 보낸 라벨 전부의 판정
    dropped: int  # 버린 항목 수(목록 밖 라벨·모르는 판정·모양 틀림)


def resolve_verdicts(items: Sequence[Any], labels: Sequence[str]) -> VerdictResolution:
    """라벨별 판정(§3.5).

    - 보낸 적 없는 라벨·모르는 판정은 버린다(P11, 케이스 3).
    - 판정이 빠진 라벨은 `insufficient`(케이스 4).
    - 같은 라벨이 여러 번이면 판정이 모두 같을 때만 그 값, 하나라도 다르면 `insufficient`(케이스 27).
    """
    allowed = set(labels)
    votes: dict[str, set[str]] = defaultdict(set)
    dropped = 0
    for item in items:
        if not isinstance(item, Mapping):
            dropped += 1
            continue
        label, verdict = item.get("label"), item.get("verdict")
        if label not in allowed or verdict not in VERDICTS:
            dropped += 1
            continue
        votes[label].add(verdict)
    by_label = {}
    for label in labels:
        seen = votes.get(label)
        by_label[label] = next(iter(seen)) if seen and len(seen) == 1 else INSUFFICIENT
    return VerdictResolution(by_label=by_label, dropped=dropped)


# ── ⑤ 선택·⑥ 변환 ─────────────────────────────────────────────────


@dataclass(frozen=True)
class Selection:
    rule: str  # supported | partial | none
    episodes: list[EpisodeEvidence]  # 고른 회차, 회차 점수 순
    candidates: list[tuple[int, int]]  # (시즌, 시즌 내 회차)


def select(episodes: Sequence[EpisodeEvidence], verdict_of: Mapping[int, str]) -> Selection:
    """SD-12: `supported`가 있으면 그것만, 없으면 `partial`만. 최대 3개, 회차 점수 순(=`episodes` 순).

    검증에 보낸 회차(`episodes`) 밖은 볼 수 없다 — 후보 ⊆ 검증 회차(ARCH §4 불변식).
    변환(⑥)은 그 회차 청크의 시즌·시즌 내 회차(LD-8). 같은 튜플은 한 번만, 1 미만은 버린다.
    """
    supported = [e for e in episodes if verdict_of.get(e.episode_ordinal) == "supported"]
    partial = [e for e in episodes if verdict_of.get(e.episode_ordinal) == "partial"]
    rule, pool = (
        ("supported", supported) if supported else (("partial", partial) if partial else ("none", []))
    )
    chosen: list[EpisodeEvidence] = []
    candidates: list[tuple[int, int]] = []
    for episode in pool:
        pair = (int(episode.season), int(episode.in_season_no))
        if pair[0] < 1 or pair[1] < 1 or pair in candidates:
            continue
        chosen.append(episode)
        candidates.append(pair)
        if len(candidates) == MAX_CANDIDATES:
            break
    return Selection(rule=rule, episodes=chosen, candidates=candidates)
