"""Eval 러너 결정적 테스트 기판(픽스처 규율) — 케이스 1~32용 페이크·빌더.

픽스처 규율: judge·LLM = 고정 판정 픽스처 · 파이프라인 검사기 = 페이크 채점 모듈(의존 방향
검증) · 기준선·베이스 브랜치 = 픽스처 파일 · Langfuse = 페이크 클라이언트 · 페이크 judge K+1회
연속 실패 픽스처(케이스 5) · DB = export 스크립트 테스트만 테스트 스키마(케이스 21).

⚠️ 이 페이크들의 `__module__`은 `tests.support.eval_builders`라 이중 채점기 금지 가드(러너 패키지
`evalset.` 내부 채점기 거부)를 자연 통과한다 — 채점 로직은 러너 밖(여기·파이프라인)에 있다.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import yaml
from evalset.errors import JudgeCallError
from evalset.export_confidence import ConfidenceRow
from evalset.langfuse import ScoreRecord
from evalset.meta_eval import MetaItem
from evalset.schema import CaseLayer, EvalCase
from evalset.scoring import CaseScore
from orchestration.config import JobConfigSnapshot


# ── 케이스 빌더 ──────────────────────────────────────────────────────
def make_case(
    case_id: str,
    *,
    slice_key: str | None = None,
    layer: tuple[CaseLayer, ...] = (CaseLayer.RULE,),
    safety_critical: bool = False,
    links: tuple[str, ...] = ("FR-3",),
    criteria: str | None = None,
    target: str | None = None,
    human_check: str | None = None,
    input_value: Any = "input",
) -> EvalCase:
    """검증된 EvalCase를 직접 만든다(로더 우회 — 러너 로직 단위 테스트용).

    criteria는 스칼라 서술 — 채점기 라우팅 키가 아니다. 채점기 바인딩은 케이스 키(id)로
    한다(`registry.bind_rule(case.id, ...)`), criteria 문자열은 러너가 파싱하지 않는다.
    """
    resolved_slice = slice_key or case_id.rsplit("-ev-", 1)[0]
    resolved_criteria = criteria or f"{case_id} 합격 기준(채점기 바인딩은 케이스 키로 — 서술 스칼라)"
    resolved_human = human_check or ("사람 확인 항목" if CaseLayer.HUMAN in layer else None)
    return EvalCase(
        id=case_id,
        slice=resolved_slice,
        layer=layer,
        safety_critical=safety_critical,
        links=links,
        input=input_value,
        expected="expected",
        criteria=resolved_criteria,
        source_path=f"<builder>/{case_id}.yaml",
        target=target,
        human_check=resolved_human,
    )


def config_snapshot(*, enrich_t: float = 0.85) -> JobConfigSnapshot:
    """테스트 활성 프로파일 스냅샷(모델·T 주입 — 코드 기본값 금지 검증용)."""
    return JobConfigSnapshot(
        profile="test",
        models={
            "generation": "gemini-3.5-flash",
            "scoring": "gemini-3.1-pro",
            "subtitle_derive": "gemini-3.1-pro",
            "embedding": "gemini-embedding-001",
        },
        providers={
            "generation": "google",
            "scoring": "google",
            "subtitle_derive": "google",
            "embedding": "google",
        },
        stale_seconds=3600,
        enrich_threshold_t=enrich_t,
        isolation_transition_ratio={"default": 0.2},
        unit_workers=1,
    )


# ── 페이크 채점기(파이프라인 검사기 대역 — 의존 방향 검증) ───────────
@dataclass
class FakeRuleChecker:
    """결정적 검사기 페이크 — 고정 합격 여부를 돌려준다."""

    passes: bool = True
    score: float | None = None

    def check(self, case: EvalCase, target_output: Any) -> CaseScore:
        return CaseScore(passed=self.passes, score=self.score, detail="fake-rule")


@dataclass
class FakeJudge:
    """judge 페이크(고정 판정) — 러너가 주입한 model·T를 기록한다(케이스 4)."""

    passes: bool = True
    value: float = 0.9
    seen_model: str | None = None
    seen_threshold: float | None = None

    def score(self, case: EvalCase, target_output: Any, *, model: str, threshold_t: float) -> CaseScore:
        self.seen_model = model
        self.seen_threshold = threshold_t
        return CaseScore(passed=self.passes and self.value >= threshold_t, score=self.value)


@dataclass
class FlakyNumberJudge:
    """수치는 미세 변동하되 합격 상태는 유지하는 judge(케이스 26 — flaky 방지)."""

    scores: list[float]
    _calls: int = 0

    def score(self, case: EvalCase, target_output: Any, *, model: str, threshold_t: float) -> CaseScore:
        value = self.scores[min(self._calls, len(self.scores) - 1)]
        self._calls += 1
        return CaseScore(passed=value >= threshold_t, score=value)


@dataclass
class AlwaysFailingJudge:
    """K+1회 연속 실패 픽스처(케이스 5) — 매 호출 JudgeCallError, 호출 수를 센다."""

    calls: int = 0

    def score(self, case: EvalCase, target_output: Any, *, model: str, threshold_t: float) -> CaseScore:
        self.calls += 1
        raise JudgeCallError(f"페이크 judge 연속 실패 #{self.calls}")


@dataclass
class EventuallyPassingJudge:
    """앞서 fail_times회 실패 후 통과하는 judge(재호출 회복 검증 — 케이스 5 대조)."""

    fail_times: int
    value: float = 0.9
    calls: int = 0

    def score(self, case: EvalCase, target_output: Any, *, model: str, threshold_t: float) -> CaseScore:
        self.calls += 1
        if self.calls <= self.fail_times:
            raise JudgeCallError(f"페이크 judge 일시 실패 #{self.calls}")
        return CaseScore(passed=self.value >= threshold_t, score=self.value)


@dataclass
class RecordingTarget:
    """생성 모듈 순수 호출 페이크(케이스 28) — 호출 여부·config를 기록하고 산출물을 만든다."""

    calls: list[str] = field(default_factory=list)
    output: Any = "derived-output"
    seen_model: str | None = None

    def generate(self, case: EvalCase, *, config: JobConfigSnapshot) -> Any:
        self.calls.append(case.id)
        self.seen_model = config.models["subtitle_derive"]
        return self.output


# ── Langfuse 페이크 ─────────────────────────────────────────────────
@dataclass
class RecordingLangfuse:
    """정상 기록 페이크 — 흘러온 레코드를 보관한다."""

    records: list[ScoreRecord] = field(default_factory=list)

    def record(self, record: ScoreRecord) -> None:
        self.records.append(record)


@dataclass
class FailingLangfuse:
    """기록 실패 페이크(케이스 24) — 항상 예외를 던진다(비차단 검증용)."""

    def record(self, record: ScoreRecord) -> None:
        raise RuntimeError(f"langfuse down: {record.case_id}")


# ── 신뢰도 축 export DB 페이크(테스트 스키마 — 케이스 21) ────────────
@dataclass
class FakeConfidenceReader:
    """스테이징 읽기 전용 페이크 — 운영 라벨 행을 돌려준다(export 경로 전용)."""

    rows: list[ConfidenceRow] = field(default_factory=list)

    def read_confidence_labels(self) -> list[ConfidenceRow]:
        return list(self.rows)


# ── 파일 픽스처 작성 ────────────────────────────────────────────────
def write_case_file(directory: Path, doc: dict[str, Any], *, name: str | None = None) -> Path:
    """케이스 YAML 파일을 쓴다(로더 테스트용)."""
    path = directory / (name or f"{doc.get('id', 'case')}.yaml")
    path.write_text(yaml.safe_dump(doc, allow_unicode=True, sort_keys=True), encoding="utf-8")
    return path


def valid_case_doc(case_id: str = "fdh-90-ev-1", **overrides: Any) -> dict[str, Any]:
    """유효 케이스 문서(스키마 통과) — 오버라이드로 위반 케이스 파생."""
    doc: dict[str, Any] = {
        "id": case_id,
        "slice": case_id.rsplit("-ev-", 1)[0],
        "layer": ["rule"],
        "safety_critical": False,
        "links": ["FR-3"],
        "input": "some input",
        "expected": "expected",
        "criteria": "line_citation_exists — 라인 인용 실재(rule 검사기, 서술 스칼라)",
    }
    doc.update(overrides)
    return doc


def write_yaml(path: Path, doc: Any) -> Path:
    path.write_text(yaml.safe_dump(doc, allow_unicode=True, sort_keys=True), encoding="utf-8")
    return path


def meta_item(key: str, *, gold: bool, t_snapshot: float | None = None, **payload: Any) -> MetaItem:
    return MetaItem(key=key, gold=gold, payload=dict(payload), t_snapshot=t_snapshot)
