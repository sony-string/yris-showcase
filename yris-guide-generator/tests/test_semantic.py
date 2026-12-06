"""semantic 자문 결정적 테스트 — 배치(신호 전수 + clean 샘플)·비차단 기록."""

from __future__ import annotations

from llm.prompts_materialize import SEMANTIC_PROMPT_VERSION, SEMANTIC_SCHEMA
from pipeline.materialize.models import BLOCK_CLUE_BOARD, ViewKey
from pipeline.materialize.semantic import (
    SemanticCandidate,
    review_key,
    run_semantic,
    select_semantic_batch,
)
from pipeline.materialize.signals import RiskSignals

from tests.support.materialize import FixtureLlm, FixtureSemanticLlm


def _cand(n: int, *, signal: bool) -> SemanticCandidate:
    signals = RiskSignals(signal_forward_bleed=signal)
    return SemanticCandidate(
        key=ViewKey(42, n, "ko", BLOCK_CLUE_BOARD), signals=signals
    )


def test_semantic_batch_includes_all_signal_views():
    """: 위험 신호 붙은 뷰는 비율 무관 전수 배치(실검수 대상)."""
    cands = [_cand(1, signal=True), _cand(2, signal=True)]
    batch = select_semantic_batch(cands, clean_sample_rate=0.0)
    assert {c.key.boundary_n for c in batch} == {1, 2}


def test_semantic_batch_samples_clean_views_not_all():
    """: clean 뷰는 결정적 샘플(전 뷰 아님) — 비율 0이면 clean 0개."""
    cands = [_cand(n, signal=False) for n in range(1, 21)]
    none_batch = select_semantic_batch(cands, clean_sample_rate=0.0)
    assert none_batch == []
    partial = select_semantic_batch(cands, clean_sample_rate=0.5)
    assert 0 < len(partial) < len(cands)  # 전수 아님


def test_semantic_batch_is_deterministic():
    """같은 입력·비율 → 같은 배치(Math.random 없음 — 재현)."""
    cands = [_cand(n, signal=False) for n in range(1, 21)]
    first = select_semantic_batch(cands, clean_sample_rate=0.5)
    second = select_semantic_batch(cands, clean_sample_rate=0.5)
    assert [c.key.boundary_n for c in first] == [c.key.boundary_n for c in second]


def test_semantic_flags_leak_suspicion_non_blocking():
    """: 규칙 미탐(gate 미발화) 의미 암시 프로즈 → semantic 비차단 자문 플래그(기록만)."""
    llm = FixtureSemanticLlm(
        leak=True,
        severity="high",
        evidence=[{"location": "clue[0].description", "reason": "5화 사실 선행", "future_ordinal": 5}],
    )
    batch = [_cand(3, signal=False)]
    payloads = {(42, 3, "ko", BLOCK_CLUE_BOARD): "암시적 미래 프로즈"}
    reviews = run_semantic(batch, payloads, llm=llm, model="gemini-3.1-pro")
    assert reviews[0].leak_suspected is True  # 자문 플래그 — 게시를 막지 않음(비차단).
    assert reviews[0].severity == "high"
    assert [(e.location, e.future_ordinal) for e in reviews[0].evidence] == [
        ("clue[0].description", 5)
    ]


def test_semantic_failure_recorded_with_marker():
    """자문 호출 실패는 마커와 함께 기록(비차단·fail-open 금지)."""
    llm = FixtureSemanticLlm(fail=True)
    batch = [_cand(3, signal=True)]
    payloads = {(42, 3, "ko", BLOCK_CLUE_BOARD): "x"}
    reviews = run_semantic(batch, payloads, llm=llm, model="gemini-3.1-pro")
    assert reviews[0].failed is True
    assert reviews[0].leak_suspected is False


def test_semantic_call_forces_the_schema_on_the_structured_channel():
    """자문은 판정 JSON을 파싱해 쓰므로 형식이 프롬프트 문면에 좌우되면 안 된다.

    종전에는 클라이언트가 structured를 갖고 있으면 쓰고 없으면 산문으로 떨어졌다 — 그 폴백이
    「전 행 무판정」 실측의 통로다.
    """
    llm = FixtureSemanticLlm()
    run_semantic(
        [_cand(3, signal=True)],
        {(42, 3, "ko", BLOCK_CLUE_BOARD): "본문"},
        llm=llm,
        model="gemini-3.1-pro",
    )
    assert llm.schemas == [SEMANTIC_SCHEMA]


def test_semantic_on_a_prose_only_client_is_recorded_as_a_failed_review():
    """산문 채널만 가진 클라이언트로는 자문이 성립하지 않는다 — 통과로 위장하지 않는다."""
    reviews = run_semantic(
        [_cand(3, signal=True)],
        {(42, 3, "ko", BLOCK_CLUE_BOARD): "본문"},
        llm=FixtureLlm(default=""),  # `complete_structured` 없음 = 채널 결손
        model="gemini-3.1-pro",
    )
    assert reviews[0].failed is True
    assert reviews[0].leak_suspected is False


# ── 구조화 판정 채널 ────────────────────────────────────────────────
def test_semantic_prose_response_is_recorded_as_a_failed_review_not_a_pass():
    """산문 보고서 응답 = **무판정**이다 — 실측(54행 전량 false + note에 보고서 전문)의 재발 방지.

    종전 파서는 응답 첫 낱말이 `LEAK`인지만 봤고, 실 모델의 보고서 산문은 전부 '누수 없음'으로
    기록됐다. 못 읽은 응답을 통과로 위장하지 않는다는 규율이 이 단정이다.
    """
    llm = FixtureSemanticLlm(raw="**Advisory Reviewer Report: Semantic Spoiler Leakage Audit** ...")
    reviews = run_semantic(
        [_cand(3, signal=True)],
        {(42, 3, "ko", BLOCK_CLUE_BOARD): "본문"},
        llm=llm,
        model="gemini-3.1-pro",
    )
    assert reviews[0].failed is True
    assert reviews[0].leak_suspected is False
    assert reviews[0].note.startswith("**Advisory Reviewer Report")  # 원문은 진단용으로 보관.


def test_semantic_leak_flag_comes_from_the_parsed_json_not_from_the_prose():
    """판정은 파싱값이 진다 — 산문에 'LEAK'가 있어도 JSON이 false면 false."""
    llm = FixtureSemanticLlm(leak=False, severity="none")
    reviews = run_semantic(
        [_cand(3, signal=True)],
        {(42, 3, "ko", BLOCK_CLUE_BOARD): "LEAK 이라는 낱말이 든 본문"},
        llm=llm,
        model="gemini-3.1-pro",
    )
    assert reviews[0].leak_suspected is False
    assert reviews[0].failed is False


def test_semantic_fenced_json_is_accepted():
    """```json 코드 펜스는 채널 형식 차이지 계약 위반이 아니다(파싱 성립)."""
    llm = FixtureSemanticLlm(
        raw='```json\n{"leak_suspected": true, "severity": "low", "evidence": '
        '[{"location": "clue[1].title", "reason": "미래 이름"}]}\n```'
    )
    reviews = run_semantic(
        [_cand(3, signal=True)],
        {(42, 3, "ko", BLOCK_CLUE_BOARD): "본문"},
        llm=llm,
        model="gemini-3.1-pro",
    )
    assert reviews[0].failed is False
    assert reviews[0].leak_suspected is True
    assert reviews[0].severity == "low"


def test_semantic_review_language_directive_follows_the_view_language():
    """자문 산출 언어 = 뷰 언어 — 같은 화면에 두 언어 심사가 섞이지 않게 지시가 실린다."""
    llm = FixtureSemanticLlm()
    en_key = ViewKey(42, 3, "en", BLOCK_CLUE_BOARD)
    run_semantic(
        [SemanticCandidate(key=en_key, signals=RiskSignals(signal_forward_bleed=True))],
        {(42, 3, "en", BLOCK_CLUE_BOARD): "body"},
        llm=llm,
        model="gemini-3.1-pro",
    )
    run_semantic(
        [_cand(3, signal=True)],
        {(42, 3, "ko", BLOCK_CLUE_BOARD): "본문"},
        llm=llm,
        model="gemini-3.1-pro",
    )
    assert llm.calls[0].startswith("[lang] en")
    assert llm.calls[1].startswith("[lang] ko")


def test_semantic_evidence_without_a_location_is_dropped():
    """가리키는 곳 없는 근거는 근거가 아니다 — 판정 자체는 성립하고 그 항목만 빠진다."""
    llm = FixtureSemanticLlm(
        leak=True, severity="medium", evidence=[{"reason": "어딘가 수상"}, {"location": "note"}]
    )
    reviews = run_semantic(
        [_cand(3, signal=True)],
        {(42, 3, "ko", BLOCK_CLUE_BOARD): "본문"},
        llm=llm,
        model="gemini-3.1-pro",
    )
    assert [e.location for e in reviews[0].evidence] == ["note"]
    assert reviews[0].leak_suspected is True


def test_semantic_non_boolean_verdict_is_no_verdict():
    """`leak_suspected`가 불리언이 아니면 무판정 — 문자열 'false'를 참으로 읽지 않는다."""
    llm = FixtureSemanticLlm(raw='{"leak_suspected": "false", "severity": "none", "evidence": []}')
    reviews = run_semantic(
        [_cand(3, signal=True)],
        {(42, 3, "ko", BLOCK_CLUE_BOARD): "본문"},
        llm=llm,
        model="gemini-3.1-pro",
    )
    assert reviews[0].failed is True


# ── 프로즈 영향 해시 기반 배치 제외·자문 승계 ────────────
def test_semantic_batch_excludes_views_whose_prose_hash_already_has_a_review():
    """: 프로즈 영향 해시 불변 재물질화 뷰는 배치 제외 — 직전 자문을 승계한다(LLM 콜 0).

    자문 대상(프로즈·조립)이 불변이므로 데이터-only 변경(링크·회차명·계약 버전)은 재자문을 만들지
    않는다. 신호 뷰도 예외가 아니다 — 신호가 delta·gate 유래라 판정 근거가 같다.
    """
    cand = SemanticCandidate(
        key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
        signals=RiskSignals(signal_forward_bleed=True),
        prose_hash="prose-v1",
    )
    reviewed = {review_key(cand.key, "prose-v1", SEMANTIC_PROMPT_VERSION)}
    assert select_semantic_batch([cand], clean_sample_rate=1.0, reviewed=reviewed) == []


def test_semantic_batch_reincludes_a_view_when_its_prose_hash_changes():
    """프로즈가 바뀌면 승계가 풀린다 — 새 프로즈가 옛 자문 기록을 물려받지 않는다."""
    cand = SemanticCandidate(
        key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
        signals=RiskSignals(signal_forward_bleed=True),
        prose_hash="prose-v2",
    )
    reviewed = {review_key(cand.key, "prose-v1", SEMANTIC_PROMPT_VERSION)}
    assert select_semantic_batch([cand], clean_sample_rate=0.0, reviewed=reviewed) == [cand]


def test_semantic_batch_reincludes_a_view_when_the_prompt_version_changes():
    """자문 식별 키에 프롬프트 버전이 있다 — 프롬프트 교체는 옛 자문을 무효화한다(프롬프트는 중앙 버전드
    자산)."""
    cand = SemanticCandidate(
        key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
        signals=RiskSignals(signal_forward_bleed=True),
        prose_hash="prose-v1",
    )
    reviewed = {review_key(cand.key, "prose-v1", "old-prompt")}
    assert select_semantic_batch([cand], clean_sample_rate=0.0, reviewed=reviewed) == [cand]


def test_semantic_review_carries_the_prose_hash_as_its_identity_axis():
    """자문 기록 식별 키 = (뷰 4튜플, 프로즈 영향 해시, 프롬프트 버전) — 승계·재사용의 축."""
    cand = SemanticCandidate(
        key=ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD),
        signals=RiskSignals(signal_forward_bleed=True),
        prose_hash="prose-v1",
    )
    reviews = run_semantic(
        [cand],
        {(42, 5, "ko", BLOCK_CLUE_BOARD): "본문"},
        llm=FixtureSemanticLlm(),
        model="gemini-3.1-pro",
    )
    assert reviews[0].review_key() == review_key(cand.key, "prose-v1", SEMANTIC_PROMPT_VERSION)
