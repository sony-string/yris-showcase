"""채점 함수 순수성·파싱 실패 —(DB 접근 0)·(파싱 실패 K+1 → 무판정, needs-human).

대상: `harness.scoring.HybridScorer`. 실 LLM 0(경계 뒤 고정 판정 픽스처).
"""

from __future__ import annotations

import inspect
import pathlib

import harness.scoring
from harness.quality_review import InMemoryQualityReviewRecorder, build_record
from harness.scoring import HybridScorer
from harness.vocab import Layer, Mode
from llm.prompts_harness import HarnessPromptStore

from tests.support.harness_builders import (
    MALFORMED,
    PASS_JUDGE,
    batch,
    card,
    jf,
    judge_json,
    make_scorer,
    run_reference_delta_loop,
    sequenced_regenerate,
)


# ──: DB 접근 0(in-memory — 4계약 ①), 종료 후에만 영속 ─────────────
def test_scorer_constructor_takes_no_store_dependency() -> None:
    params = set(inspect.signature(HybridScorer.__init__).parameters)
    assert "store" not in params
    assert "recorder" not in params
    assert "dsn" not in params


def test_scoring_module_has_zero_static_db_dependency() -> None:
    src = pathlib.Path(harness.scoring.__file__).read_text(encoding="utf-8")
    for forbidden in ("psycopg", "orchestration.store", "store_pg", "InMemoryJobStore"):
        assert forbidden not in src, f"채점 함수 모듈에 DB 의존 유입: {forbidden}"


def test_reference_loop_persists_only_after_termination_not_during() -> None:
    recorder = InMemoryQualityReviewRecorder()
    scorer = make_scorer([judge_json(findings=[jf("topicality", "k1")]), PASS_JUDGE])
    outcome = run_reference_delta_loop(
        round0=batch(card("k1", "c0", reveal=3)),
        regenerate=sequenced_regenerate(batch(card("k1", "c1", reveal=3))),
        scorer=scorer,
        context={"anime_id": 1, "boundary_n": 3},
    )
    assert recorder.records == []  # 루프는 영속하지 않는다(순수 — 4계약 ①).
    recorder.record(
        build_record(
            anime_id=1,
            layer=Layer.DELTA,
            block="episode-summary",
            target_kind="card",
            target_key="k1",
            target_content_id="k1-v3",
            episode_ordinal=3,
            decision=outcome.decision,
            confidence=outcome.confidence,
            stop_reason=outcome.stop_reason.value,
            rubric_hash="rh",
            rounds=outcome.rounds,
        )
    )
    assert len(recorder.records) == 1  # 종료 후에만 영속(지휘자 몫).


# ──: 파싱 실패(K+1 연속) → K회 재호출 후 무판정(needs-human) ───────
def test_score_total_parse_failure_marks_parse_failed_after_k_retries() -> None:
    scorer = make_scorer([MALFORMED, MALFORMED, MALFORMED], retry_k=2)
    verdict = scorer.score(layer="delta", mode="per_card", target=batch(card("k1", "content")), context={})
    assert verdict.parse_failed is True
    assert verdict.decision.value == "fail"  # 무판정 통과 0(fail-open 금지).


def test_score_parse_failure_invokes_llm_exactly_k_plus_one_times() -> None:
    scorer = make_scorer([MALFORMED, MALFORMED, MALFORMED], retry_k=2)
    scorer.score(layer="delta", mode="per_card", target=batch(card("k1", "content")), context={})
    assert scorer._llm.call_count == 3  # 1 초기 + K(2) 재호출.


def test_score_recovers_when_retry_succeeds_within_k() -> None:
    scorer = make_scorer([MALFORMED, PASS_JUDGE], retry_k=2)
    verdict = scorer.score(layer="delta", mode="per_card", target=batch(card("k1", "content")), context={})
    assert verdict.parse_failed is False
    assert verdict.passed is True


def test_score_partial_parse_skips_malformed_finding_keeps_valid() -> None:
    # 부분 실패 — criterion 결손 finding은 스킵, 유효 finding은 유지.
    raw = '{"confidence": 0.4, "findings": [{"criterion": "topicality", "target": "k1"}, {"target": "k2"}]}'
    scorer = make_scorer([raw])
    verdict = scorer.score(layer="delta", mode="per_card", target=batch(card("k1", "content")), context={})
    assert verdict.parse_failed is False
    assert [f.criterion for f in verdict.findings] == ["topicality"]


def test_score_llm_call_failure_retries_k_times_then_marks_parse_failed() -> None:
    # "호출 실패 잔여" — complete 예외도 결정적 재호출 K회 후 무판정(fail-open 금지).
    scorer = make_scorer(
        [RuntimeError("boom"), RuntimeError("boom"), RuntimeError("boom")], retry_k=2
    )
    verdict = scorer.score(layer="delta", mode="per_card", target=batch(card("k1", "c")), context={})
    assert verdict.parse_failed is True
    assert scorer._llm.call_count == 3  # 1 초기 + K(2) 재호출.


def test_score_recovers_when_call_failure_then_success() -> None:
    scorer = make_scorer([RuntimeError("transient"), PASS_JUDGE], retry_k=2)
    verdict = scorer.score(layer="delta", mode="per_card", target=batch(card("k1", "c")), context={})
    assert verdict.parse_failed is False
    assert verdict.passed is True


def test_score_drops_judge_finding_carrying_deterministic_criterion() -> None:
    # 심판이 결정적 criterion(near_duplicate)을 참칭해도 드롭 — 심판은 judge criterion만.
    scorer = make_scorer([judge_json(findings=[jf("near_duplicate", "k1")])])
    verdict = scorer.score(layer="delta", mode="per_card", target=batch(card("k1", "content")), context={})
    assert all(f.criterion != "near_duplicate" for f in verdict.findings)


def test_a_judgeless_verdict_says_why_each_attempt_failed() -> None:
    """무판정에 이유가 없으면 전송 실패와 형식 위반이 같은 얼굴을 한다 — 처방이 다른데도.

    실측에서 심판 콜의 40%가 전송 실패(응답 지연 → 서버 연결 종료)였는데, 재호출 루프가 예외를
    통째로 삼켜서 그 사실이 판정 기록에 남지 않았다. 「수리했는데 진전이 없다」만 보였다.
    """
    scorer = make_scorer([TimeoutError("closed"), TimeoutError("closed")], retry_k=1)

    verdict = scorer.score(
        layer="delta", mode="per_card", target=batch(card("k1", "content")), context={}
    )

    assert verdict.parse_failed is True
    assert verdict.judge_failures == ("call:TimeoutError", "call:TimeoutError")


def test_a_malformed_judgement_is_recorded_as_a_format_failure_not_a_transport_one() -> None:
    """형식 위반과 전송 실패는 갈라 적는다 — 재호출로 풀리는 쪽과 아닌 쪽이 다르다."""
    scorer = make_scorer([MALFORMED, MALFORMED], retry_k=1)

    verdict = scorer.score(
        layer="delta", mode="per_card", target=batch(card("k1", "content")), context={}
    )

    assert all(reason.startswith("parse:") for reason in verdict.judge_failures)


def test_an_empty_view_is_never_sent_to_the_judge() -> None:
    """빈 입력으로는 심판을 부르지 않는다 — 판정할 것이 없어서만이 아니다.

    빈 user 메시지는 provider가 요청 자체를 거부한다(실측 400). 그 거부는 호출 실패로 접혀
    재호출 예산을 그대로 소진하므로, 빈 뷰 하나가 심판 콜 세 번과 무판정을 만든다. 실측에서
    심판 실패 20건 중 12건이 정확히 이 경로였다.
    """
    scorer = make_scorer([PASS_JUDGE], retry_k=2)

    verdict = scorer.score(
        layer="view", mode="whole_view", target=batch(card("k1", "")), context={"rendered_input": ""}
    )

    assert scorer._llm.call_count == 0  # 부르지 않는다 — 거부될 요청을 세 번 보내지 않는다
    assert verdict.parse_failed is True  # 판정 없음은 통과가 아니다(fail-open 금지)
    assert verdict.judge_failures == ("skip:empty_input",)


def test_a_view_with_content_still_reaches_the_judge() -> None:
    """가드가 정상 입력을 막지 않는다 — 조건은 「보낼 것이 없다」 하나뿐이다."""
    scorer = make_scorer([PASS_JUDGE], retry_k=2)

    verdict = scorer.score(
        layer="view", mode="whole_view", target=batch(card("k1", "본문")), context={}
    )

    assert scorer._llm.call_count == 1
    assert verdict.parse_failed is False


def test_the_judge_is_told_which_language_the_view_serves() -> None:
    """언어를 모르면 심판이 영어 뷰를 보고 「번역이 안 됐다」를 지적한다.

    실측에서 그 지적이 **전부** 영어 뷰였고, 한국어 게시본은 정상 번역돼 있었다. 없는 문제라
    수리가 고칠 것이 없고 재판정에서 같은 지적이 다시 나와 정체로 끝난다.
    """
    scorer = make_scorer([PASS_JUDGE])

    scorer.score(
        layer="view", mode="whole_view", target=batch(card("k1", "본문")), context={"lang": "en"}
    )

    assert "영어" in scorer._llm.calls[0]["user"]


def test_the_rubric_hash_does_not_split_per_language() -> None:
    """언어는 user에 싣는다 — system에 넣으면 같은 루브릭이 언어마다 두 버전이 되고 옛 채점이
    통째로 무효화된다(루브릭은 언어와 무관하다)."""
    store = HarnessPromptStore()

    ko = store.render(Layer.VIEW, Mode.WHOLE_VIEW, rendered_input="본문", lang="ko")
    en = store.render(Layer.VIEW, Mode.WHOLE_VIEW, rendered_input="본문", lang="en")

    assert ko.version == en.version
    assert ko.user != en.user


# ── 확정 표기 주입(역할에 재료를 준다) ────────────────────────────────
def test_the_rubric_hash_does_not_split_per_work() -> None:
    """확정 표기는 작품별 데이터다 — system에 실으면 작품 수만큼 루브릭 버전이 갈려 옛 채점이 통째로
    무효화된다(언어 라벨과 같은 규율)."""
    store = HarnessPromptStore()

    def _render(terms):
        return store.render(
            Layer.VIEW, Mode.WHOLE_VIEW, rendered_input="본문", context={"glossary": terms}
        )

    one, other = _render({"A": "가"}), _render({"B": "나"})

    assert one.version == other.version
    assert one.user != other.user


def test_self_containment_fires_through_the_enrich_target_shape() -> None:
    """자기완결성이 enrich target 형으로 실발화한다 — 파서·검사기 관통 잠금.

    top-level 해소 우주(코드 선언)와 payload 참조가 실린 카드에서 우주 밖 참조가
    SELF_CONTAINMENT finding을 내고 판정이 FAIL로 선다. 이 관통이 없으면 「점등했다」는 카드
    dict 단정만 남고, 우주를 target에 싣는 이음매를 지워도 스위트가 초록이다(반증 확인).
    """
    from harness.vocab import DeltaCriterion

    scorer = make_scorer([judge_json(confidence=0.9)])  # 심판은 무지적 — 결함은 결정적 검사 몫
    target = {
        "key": "cand-1",
        "payload": {"content": "A future ally appears.", "entity_refs": ["1:character:future"]},
        "reveal": 3,
        "entity_refs": ["1:character:future"],  # 형식 적합·우주 밖(reveal 미래) 참조
        "resolvable_refs": ["1:character:known"],  # 해소 우주 — reveal ≤ N 목록 파생
    }

    verdict = scorer.score(
        layer="delta", mode="per_card", target=target,
        context={"anime_id": 1, "boundary_n": 3},
    )

    assert verdict.passed is False
    assert any(f.criterion == DeltaCriterion.SELF_CONTAINMENT.value for f in verdict.findings)

    resolved = dict(target, entity_refs=["1:character:known"])
    clean = make_scorer([judge_json(confidence=0.9)]).score(
        layer="delta", mode="per_card", target=resolved,
        context={"anime_id": 1, "boundary_n": 3},
    )
    assert clean.passed is True  # 우주 안 참조는 자명 통과(프롬프트 어휘와 같은 목록)
