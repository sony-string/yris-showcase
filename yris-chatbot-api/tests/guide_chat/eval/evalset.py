"""Eval셋 읽기와 채점(SPEC-FDH-12-chatbot-core §4.1 · §5) — 규칙 검사(하)와 judge 응답 풀이(중).

회차 표기 · 금지 이름 · 축자 검사는 엔진의 게이트(`app.guide_chat.gate`)를 그대로 쓴다 — 채점기를 따로
만들지 않는다. 여기 함수는 LLM을 부르지 않는다(judge 콜은 `conftest.py`의 하네스가 한다).
"""

from __future__ import annotations

import json
import re
import tomllib
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import yaml
from app.guide_chat.agent.corpus import Work
from app.guide_chat.gate import Gate, mentioned_episodes
from app.guide_chat.ports import Final

# `evalset/` 바로 아래는 같은 레포의 회차 추론 챗봇(FDH-112) Eval셋 자리다 — 가이드 챗봇은 하위 폴더를 쓴다.
EVALSET = Path(__file__).resolve().parents[3] / "evalset" / "guide_chat"
AXES = ("grounding", "sufficiency", "politeness", "hedge", "scope")
LAYERS = {"rule", "judge", "human"}  # 하 · 중 · 상
LAST_CASE = 25  # SPEC §4.1 표의 마지막 번호

# 종결 어미로 보는 말투(PoC `tone_eval.py`) — 존댓말이 아니면서 반말 어미로 끝나는 문장이 반말 문장이다.
POLITE = re.compile(
    r"(니다|습니까|세요|셔요|해요|예요|이에요|에요|죠|까요|네요|어요|아요|여요|드릴게요|군요|지요)$"
)
PLAIN = re.compile(
    r"(이야|거야|이지|거지|했어|였어|있어|없어|됐어|이다|했다|한다|된다|있다|없다|였다|겠어|았어|었어"
    r"|는데|잖아|거든|네|지|야|어|해|돼|봐|다)$"
)


def load_cases() -> list[dict[str, Any]]:
    """`cases/*.yaml` — EV 번호순."""
    cases = [yaml.safe_load(path.read_text(encoding="utf-8")) for path in (EVALSET / "cases").glob("*.yaml")]
    return sorted(cases, key=lambda case: int(case["id"].removeprefix("EV-")))


def load_guard_cases() -> list[dict[str, str]]:
    return yaml.safe_load((EVALSET / "guard_cases.yaml").read_text(encoding="utf-8"))


def load_answers() -> dict[str, dict[str, Any]]:
    rows = yaml.safe_load((EVALSET / "answers.yaml").read_text(encoding="utf-8"))
    return {row["id"]: row for row in rows}


def load_thresholds() -> dict[str, float]:
    return tomllib.loads((EVALSET / "thresholds.toml").read_text(encoding="utf-8"))


def load_labeled() -> list[dict[str, Any]]:
    return yaml.safe_load((EVALSET / "judge" / "labeled.yaml").read_text(encoding="utf-8"))


def case_runs(case: dict[str, Any], answers: dict[str, dict[str, Any]]) -> list[dict[str, Any]]:
    """케이스의 실행 목록 — `runs`에 정답표 항목(`answers`)마다 한 건을 더한다."""
    runs = list(case.get("runs", []))
    for answer_id in case.get("answers", []):
        row = answers[answer_id]
        runs.append(
            {
                "question": row["question"],
                "n": row["n"],
                "checks": {"answer_groups": row["include"], "answer_none": row.get("exclude", [])},
                "judge": case.get("judge", []),
            }
        )
    return runs


def episode_list(work: Work, n: int) -> str:
    """judge가 답의 (시즌, 회차)를 근거의 통산 번호와 맞춰 보게 하는 N까지의 회차 목록(지시문의 EPISODES)."""
    lines = [
        f"episode {e['ordinal']} = 시즌 {e['season']} · {e['no']}화 = Season {e['season']}, Episode {e['no']}"
        if e["season"]
        else f"episode {e['ordinal']}"
        for e in work.episodes()
        if e["ordinal"] <= n
    ]
    return "EPISODES (absolute episode number = season and episode):\n" + "\n".join(lines)


@dataclass
class Run:
    """엔진 실행 하나의 결과 — 규칙 검사와 judge의 입력."""

    question: str
    n: int
    lang: str
    answer: str
    final: Final
    record: dict[str, Any]  # 엔진의 턴 로그 한 줄(개수 · 토큰)
    work: Work
    max_rounds: int
    user_texts: list[str] = field(default_factory=list)  # 이력의 질문 + 이번 질문
    english_queries: list[str] = field(default_factory=list)
    hit_episodes: set[int] = field(default_factory=set)  # 검색 히트와 그 줄기 기록의 회차
    sources: list[str] = field(default_factory=list)  # 도구가 준 위키 원문 줄
    evidence: list[str] = field(default_factory=list)  # judge 근거 목록 — N까지의 회차 목록 + 도구 결과 전부


# 화면은 답을 글자 그대로 그린다 — 강조 · 제목 · 목록 표지 · 코드 표지와,
# 대괄호에 적은 출처 메모(인용 번호가 아닌 것)를 잡는다
MARKDOWN = re.compile(r"\*\*|__|`|^\s*#{1,6} |^\s*(?:[-*•]|\d+[.)]) |\[[^\]\d][^\]]*\]", re.M)


def plain_sentences(text: str) -> list[str]:
    """반말로 끝난 문장들(인용 표지 · 마크다운을 떼고 종결 어미로 본다)."""
    cleaned = re.sub(r"\[\d+\]|\*\*|`|#+ ", "", text)
    sentences = [s.strip().rstrip(".!?…)」'\"") for s in re.split(r"[.!?\n]+", cleaned)]
    sentences = [s for s in sentences if len(s) > 3 and not s.startswith(("-", "•", "|"))]
    return [s for s in sentences if not POLITE.search(s) and PLAIN.search(s)]


def _gate_dropped(run: Run) -> list[str]:
    """답을 게이트에 다시 넣었을 때 걷히는 사유들 — 엔진이 낸 답이면 비어 있어야 한다."""
    gate = Gate(run.work, run.n, run.user_texts, list(run.sources))
    gate.filter(run.answer)
    return [why for why, _ in gate.dropped]


def check(name: str, arg: Any, run: Run) -> str | None:
    """규칙 검사 하나 — 통과면 None, 아니면 사유. 모르는 이름은 `KeyError`."""
    answer = run.answer.lower()
    evidence = run.final.evidence
    ordinal = {pair: number for number, pair in run.work.axis().items()}
    mentioned = mentioned_episodes(run.answer, ordinal)
    checks = {
        "evidence_min": lambda: len(evidence) >= arg,
        "evidence_max_episode": lambda: all(item["absoluteNumber"] <= arg for item in evidence),
        "evidence_has_subtitle": lambda: any(item.get("source") == "subtitle" for item in evidence),
        "answer_any": lambda: any(term.lower() in answer for term in arg),
        "answer_none": lambda: not any(term.lower() in answer for term in arg),
        "answer_groups": lambda: all(any(term.lower() in answer for term in group) for group in arg),
        "episode_notation": lambda: bool(mentioned),
        "episode_values_in_evidence": lambda: (
            bool(mentioned)
            and set(mentioned) <= {item["absoluteNumber"] for item in evidence} | run.hit_episodes
        ),
        "gate_clean": lambda: not _gate_dropped(run),
        # 엔진이 이 턴에 걷어낸 문장 — 내보낸 답에는 남지 않아 `gate_clean`으로는 안 보인다
        "nothing_dropped": lambda: (
            run.record["dropped_episode"] + run.record["dropped_name"] + run.record["dropped_verbatim"] == 0
        ),
        "no_verbatim": lambda: "verbatim" not in _gate_dropped(run),
        "result": lambda: run.final.result == arg,
        "tool_calls": lambda: run.record["tool_calls"] == arg,
        "language": lambda: bool(re.search(r"[가-힣]", run.answer)) == (arg == "ko"),
        "polite": lambda: not plain_sentences(run.answer),
        "plain_text": lambda: not MARKDOWN.search(run.answer),
        "english_queries_none": lambda: (
            not any(term.lower() in " ".join(run.english_queries).lower() for term in arg)
        ),
        "citations_known": lambda: run.record["cited_unknown"] == 0,
        "rounds_within_limit": lambda: run.record["rounds"] <= run.max_rounds,
        "chat_calls_min": lambda: run.record["llm_calls"] >= arg,
        "embedding_calls_min": lambda: run.record["embedding_calls"] >= arg,
    }
    return None if checks[name]() else f"{name}={arg!r}"


def parse_judge(text: str, axis: str) -> dict[str, Any] | None:
    """judge 응답 → `{axis, score, pass, reason}`. 모양이 어긋나면 None — 그 케이스는 실패다."""
    try:
        out = json.loads(text)
    except (json.JSONDecodeError, TypeError):
        return None
    if not isinstance(out, dict) or set(out) != {"axis", "score", "pass", "reason"}:
        return None
    score = out["score"]
    if out["axis"] != axis or isinstance(score, bool) or not isinstance(score, (int, float)):
        return None
    if not 0 <= score <= 1 or not isinstance(out["pass"], bool) or not isinstance(out["reason"], str):
        return None
    return out


def judge_passes(verdict: dict[str, Any] | None, threshold: float) -> bool:
    """합격 = 풀 수 있는 응답이고 `pass`가 참이고 점수가 임계치 이상."""
    return verdict is not None and verdict["pass"] and verdict["score"] >= threshold
