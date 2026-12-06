"""③′ score 검역 judge — forward-bleed 판정 규칙·fail-safe·채점 미완 격리(ⓑ 규칙분).

대상: `pipeline.subtitle.score`. forward-bleed = 검역(코드·프롬프트 이중 강제)·인용 검증 실패 시 플래그
유지+마커(fail-safe, 코드가 해제 안 함)·채점 미완 격리(fold 제외 fail-open 차단). 실 LLM 0.
"""

from __future__ import annotations

import hashlib

import pytest
from llm.prompts_subtitle import SCORE_RECHECK_SCHEMA, SubtitlePromptStore
from observability.trace import MarkerKind
from orchestration.job import EpisodeRange
from pipeline.subtitle.records import ReliabilityScore
from pipeline.subtitle.score import ScoreNode
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.builders import config_snapshot, make_spec
from tests.support.subtitle_support import (
    BROKEN_JSON,
    FakeDeltaPort,
    FakeEpisodeAxis,
    FakeLlm,
    FakeRegistry,
    delta_ref,
    node_context,
    recheck_response,
    run_node_units,
    score_response,
    seed_subtitle_fact,
    subtitle_config,
)

_PROMPTS = SubtitlePromptStore()


def _node(store, delta_port, axis, llm, *, cfg=None, synopsis=None, registry=None):
    return ScoreNode(
        store=store,
        delta_port=delta_port,
        axis=axis,
        llm=llm,
        prompts=_PROMPTS,
        subtitle_config=cfg or subtitle_config(derive_retry_k=2, buffer_k=2),
        registry=registry,
        synopsis=synopsis,
    )


def test_score_forward_bleed_with_valid_future_evidence_flags_and_no_quality_marker() -> None:
    # — 자막 근거 미래 사건 delta → forward-bleed 플래그 + 유효 번호 인용(품질 마커·재호출 없음).
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미나가 배신자로 밝혀짐", line_anchors=(2,))  # 미래(회차 7) 증거
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="미나가 배신자다")])
    llm = FakeLlm([score_response(confidence=0.9, forward_bleed=True, evidence=[1])])
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True  # 검역 플래그 발화
    assert score.scoring_quality_marker is False  # 유효 인용 → 품질 마커 없음
    assert score.evidence[0].future_ordinal == 7
    assert len(llm.calls) == 1  # 유효 인용 — 지적 재호출 없음


def test_score_evidence_coordinates_are_code_derived_from_the_resolved_fact() -> None:
    """judge는 번호만 인용한다 — 영속 좌표(회차·라인)와 감사 필드는 코드가 해석 사실에서 파생한다."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 9, "미나가 배신자로 밝혀짐", line_anchors=(5, 9))
    axis = FakeEpisodeAxis(aired=[5, 9])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="미나가 배신자다")])
    llm = FakeLlm(
        [score_response(confidence=0.9, forward_bleed=True, evidence=[1], claim="미나가 배신자다")]
    )
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    ev = store.reliability_score(42, "d1").evidence[0]
    assert (ev.future_ordinal, ev.line) == (9, 5)  # 좌표 = 해석 사실의 회차 + 첫 앵커(코드 파생)
    assert ev.evidence_no == 1  # 그 회차 뭉치에서의 일련번호(감사 가산 필드)
    assert ev.version_hash == "seed-42-9-9"  # 배치 지문(감사 가산 필드)
    assert ev.delta_claim == "미나가 배신자다"  # 무근거 지목 인용(가산 — 검수 상세까지 관통)


def test_score_flag_on_an_empty_evidence_universe_marks_without_a_recall() -> None:
    # — 증거 목록이 공집합인 회차의 플래그 = 무효(플래그 유지 + 마커) + 재호출 생략(인용할 번호
    #   자체가 없어 회복 확률 0인 콜은 태우지 않는다).
    store = InMemorySubtitleStore()  # 미래 사실 미시드 = 증거 목록 공집합
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm([score_response(confidence=0.8, forward_bleed=True, evidence=[1])])
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    _r, _v, sink = run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True  # 유지 — 과소검출=누출이라 코드가 해제하지 않는다
    assert score.scoring_quality_marker is True  # 채점 품질 마커
    assert any(m.kind is MarkerKind.ISOLATION for m in sink.markers)
    assert len(llm.calls) == 1  # 공집합 우주 — 지적 재호출 생략


def test_score_out_of_range_evidence_number_retains_flag_and_marks_quality() -> None:
    # — 목록 밖 번호 인용(1건 우주에 번호 9) = 무효 → 재호출 1회 후에도 실패 → 플래그 유지 + 마커.
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미래 사건", line_anchors=(1,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm([score_response(confidence=0.8, forward_bleed=True, evidence=[9])])
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    _r, _v, sink = run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True  # 유지 — 과소검출=누출이라 코드가 해제하지 않는다
    assert score.scoring_quality_marker is True  # 채점 품질 마커
    assert any(m.kind is MarkerKind.ISOLATION for m in sink.markers)
    assert len(llm.calls) == 2  # 첫 콜 + 지적 재호출 정확히 1회(반복 응답도 무효)


def test_score_duplicate_and_zero_evidence_numbers_are_invalid_citations() -> None:
    """중복 번호·0 번호는 해석 실패다 — 좌표 시절의 「지어낸 인용」과 같은 자리에서 마커가 선다."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미나가 배신자로 밝혀짐", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm([score_response(confidence=0.8, forward_bleed=True, evidence=[1, 1, 0])])
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True
    assert score.scoring_quality_marker is True  # 중복·범위 밖이 섞이면 무효 인용


def test_score_duplicate_numbers_alone_are_an_invalid_citation() -> None:
    """중복 **단독**도 해석 실패다 — 범위 밖과 섞인 케이스만 있으면 중복 분기를 지워도 초록이라
    이 규칙(검역은 중복 무효 — 보강의 접기와 다른 축)이 잠기지 않는다."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미나가 배신자로 밝혀짐", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm([score_response(confidence=0.8, forward_bleed=True, evidence=[1, 1])])
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    assert store.reliability_score(42, "d1").scoring_quality_marker is True


def test_score_citing_an_anchorless_fact_is_invalid_instead_of_fabricating_a_line() -> None:
    """앵커 없는 사실 인용은 무효다 — line=1을 지어내 FE 계약 필드에 영속하는 폴백을 두지 않는다
    (좌표 날조를 없애려는 번호 계약의 목적 그 자체·보강 FACT_ANCHORLESS와 동형 fail-safe)."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "앵커 없는 사실", line_anchors=())
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm([score_response(confidence=0.8, forward_bleed=True, evidence=[1])])
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True
    assert score.scoring_quality_marker is True  # 무효 인용 — 유지 + 마커
    assert score.evidence == ()  # 지어낸 좌표가 영속되지 않는다


def test_score_non_array_evidence_payload_still_leaves_a_score_row() -> None:
    """forward_bleed_evidence가 배열이 아닌 응답도 행이 남는다 — 여기서 던지면 채점 행이 안 남아
    fold 무검사 통과(fail-open)로 되돌아간다(전송 실패를 막은 것과 같은 계열)."""
    import json

    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미래 사건", line_anchors=(1,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    malformed = json.dumps(
        {
            "reasoning": "r",
            "confidence_score": 0.8,
            "forward_bleed": True,
            "hallucination": False,
            "coverage_gap": False,
            "forward_bleed_evidence": 3,  # 배열이 아닌 참값 스칼라
        }
    )
    node = _node(store, delta_port, axis, FakeLlm([malformed]))
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    results, _v, _s = run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score is not None  # 행이 반드시 남는다
    assert score.forward_bleed is True
    assert score.scoring_quality_marker is True  # 인용 0건 취급 — 무효
    assert results[0].isolated is False


def test_score_forward_bleed_empty_evidence_retains_flag_and_marks_quality() -> None:
    # — 플래그 True인데 증거 0건("이번 화 자막 부재" 단독류) = 유효 아님 → 플래그 유지 + 품질 마커.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[5, 6])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm([score_response(confidence=0.7, forward_bleed=True, evidence=[])])
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True
    assert score.scoring_quality_marker is True


def test_score_screen_only_delta_not_flagged_forward_bleed() -> None:
    # — 화면-전용 delta(이번 화 자막 부재·Fandom 근거·미래 증거 없음) → 플래그 미발화(과대검출 방지).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[5], fandom={(42, 5): ["Fandom: 배경 설정 설명"]})
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="화면-전용 연출 묘사")])
    llm = FakeLlm([score_response(confidence=0.9, forward_bleed=False, coverage_gap=False)])
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is False  # 코드가 부재 단독으로 플래그를 덧붙이지 않는다
    assert score.scoring_quality_marker is False


def test_score_hallucination_when_no_union_evidence() -> None:
    # Q(자문) — 양 소스 무근거 delta = hallucination 축(비차단 자문, forward-bleed와 축 구분).
    # 인용 관문 도입 후에는 무근거 서술 인용이 delta 본문에 실재해야 플래그가 선다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[5])  # Fandom 근거 없음
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="근거 없는 단언")])
    llm = FakeLlm(
        [score_response(confidence=0.3, hallucination=True, hallucination_claims=["근거 없는 단언"])]
    )
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.hallucination is True
    assert score.hallucination_claims == ("근거 없는 단언",)  # 검산 통과 인용 영속(자문 상세 재료)
    assert score.forward_bleed is False  # 축 혼동 금지


def test_score_hallucination_without_a_claim_is_dropped() -> None:
    """인용 없는 환각 플래그는 세우지 않는다 — delta의 무엇이 무근거인지 말하지 못한 판정이다.

    자문 축이라 실패 방향이 전방 누출과 반대다(저쪽은 유지+마커, 이쪽은 강하+비경보 관측). 실측:
    단서·추론 보드 자문 8행의 지목 delta 본문이 전부 원작 근거 있는 문장이었는데 불리언 하나라
    반증할 길이 없었다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[5])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="근거 없는 단언")])
    llm = FakeLlm([score_response(confidence=0.3, hallucination=True)])  # 인용 필드 자체가 없음
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    dropped = store.reliability_score(42, "d1")
    assert dropped.hallucination is False
    assert dropped.hallucination_claims == ()


def test_score_hallucination_claim_absent_from_the_delta_is_dropped() -> None:
    """인용이 delta 본문에 없으면 무효 — 어느 서술을 가리키는지 말하지 못한 것과 같다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[5])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="근거 없는 단언")])
    llm = FakeLlm(
        [score_response(confidence=0.3, hallucination=True, hallucination_claims=["본문에 없는 소리"])]
    )
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    assert store.reliability_score(42, "d1").hallucination is False


def test_score_hallucination_with_one_valid_claim_among_invalid_ones_stands() -> None:
    """유효 인용이 하나라도 실재하면 플래그는 선다 — 무효 인용 혼입이 판정을 죽이지 않는다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[5])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="근거 없는 단언")])
    llm = FakeLlm(
        [
            score_response(
                confidence=0.3, hallucination=True,
                hallucination_claims=["본문에 없는 소리", "근거 없는 단언"],
            )
        ]
    )
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    mixed = store.reliability_score(42, "d1")
    assert mixed.hallucination is True
    assert mixed.hallucination_claims == ("근거 없는 단언",)  # 무효 인용은 영속에서도 빠진다


def test_score_incomplete_after_k_retries_isolates_and_marks_fold_exclusion() -> None:
    # — 채점 실패(K 소진) delta → 채점 미완 격리 마커 + fold 제외 대상(무검사 통과 0 fail-open 차단).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[5])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm([BROKEN_JSON])  # 매 호출 파싱 깨짐
    node = _node(store, delta_port, axis, llm, cfg=subtitle_config(derive_retry_k=2))
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    results, verdict, sink = run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.scoring_incomplete_isolated is True  # fold 제외 대상
    assert score.stop_reason == "k_reached"
    assert results[0].isolated is True
    assert verdict.isolated_count == 1
    assert len(llm.calls) == 3  # 1 + K(2)
    assert any(m.kind is MarkerKind.ISOLATION for m in sink.markers)


def test_score_buffer_fetch_failure_marks_boundary_delta_evidence_reduced() -> None:
    #ⓑ — 버퍼 대상 존재 + 확보 실패 → 구간 말단 delta 검역 증거 축소 마커(조용한 소실 금지).
    store = InMemorySubtitleStore()  # 버퍼(회차 3·4) 자막 사실 미시드 = 확보 실패
    axis = FakeEpisodeAxis(aired=[1, 2, 3, 4])  # gen 1~2, buffer 3~4
    delta_port = FakeDeltaPort([delta_ref("d_boundary", 42, 2)])  # 구간 말단(gen_end=2)
    llm = FakeLlm([score_response(confidence=0.9)])
    node = _node(store, delta_port, axis, llm, cfg=subtitle_config(buffer_k=2))
    spec = make_spec(episode_range=EpisodeRange(1, 2))

    run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d_boundary")
    assert score.quarantine_evidence_reduced is True  # 검역 증거 축소 마커(ⓑ)


def test_score_union_includes_future_facts_for_forward_bleed_evidence() -> None:
    # C — union에 미래/버퍼 회차 자막 사실 포함(검역 미래 증거 인용의 정보원 — 누락 시 검역 무력화).
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미나가 배신자로 밝혀짐", line_anchors=(2,))  # 미래 회차 7
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm([score_response(confidence=0.9, forward_bleed=True, evidence=[1])])
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    user_prompt = llm.calls[0][2]  # judge에 전달된 union
    assert "미나가 배신자로 밝혀짐" in user_prompt  # 미래 사실이 실렸다
    assert "[증거 1] [자막 미래 회차7]" in user_prompt  # 인용 가능한 일련번호가 실렸다


def test_score_evidence_numbering_is_shared_across_deltas_of_the_episode() -> None:
    """같은 회차 두 delta의 프롬프트 접두(공유 근거)가 동일하다 — 번호는 회차 단위 계약이다.

    번호가 delta별로 갈리면 provider 접두 캐시가 죽고, 번호→사실 해석도 delta마다 다른 우주를
    본다(같은 번호가 다른 사실을 가리키는 비결정).
    """
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미나가 배신자로 밝혀짐", line_anchors=(2,))
    seed_subtitle_fact(store, 42, 9, "왕국이 몰락한다", line_anchors=(4,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7, 8, 9])
    delta_port = FakeDeltaPort(
        [delta_ref("d1", 42, 5, content="본문 하나"), delta_ref("d2", 42, 5, content="본문 둘")]
    )
    llm = FakeLlm([score_response(confidence=0.9), score_response(confidence=0.9)])
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    first, second = llm.calls[0][2], llm.calls[1][2]
    prefix_first = first.split("[delta]")[0]
    prefix_second = second.split("[delta]")[0]
    assert prefix_first == prefix_second  # 공유 근거 접두 동일(접두 캐시 계약)
    assert "[증거 1]" in prefix_first
    assert "[증거 2]" in prefix_first


def test_score_buffer_reduced_marks_last_actual_delta_on_discontinuous_airing() -> None:
    # E — gen_end에 delta 없어도(불연속 방영) 생성 구간 실제 말단 delta에 검역 증거 축소 마커 발화(소실 0).
    store = InMemorySubtitleStore()  # 버퍼 자막 미시드 = 확보 실패
    axis = FakeEpisodeAxis(aired=[1, 2, 4, 6, 7])  # 요청 gen 1~5, 실제 방영 1·2·4; 버퍼 6·7
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 1), delta_ref("d4", 42, 4)])  # gen_end=5, 최대 delta=4
    llm = FakeLlm([score_response(confidence=0.9)])
    node = _node(store, delta_port, axis, llm, cfg=subtitle_config(buffer_k=2))
    spec = make_spec(episode_range=EpisodeRange(1, 5))

    run_node_units(node, spec, config_snapshot())

    assert store.reliability_score(42, "d4").quarantine_evidence_reduced is True  # 실제 말단(회차 4)
    assert store.reliability_score(42, "d1").quarantine_evidence_reduced is False  # 말단 아님


def test_score_boundary_delta_not_marked_when_buffer_evidence_present() -> None:
    # ⓒ 대비 — 버퍼 증거 공급 시 말단 delta 검역 증거 축소 마커 없음(오탐 방지).
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 3, "미래 사건", line_anchors=(1,))  # 버퍼 증거 공급
    axis = FakeEpisodeAxis(aired=[1, 2, 3, 4])
    delta_port = FakeDeltaPort([delta_ref("d_boundary", 42, 2)])
    llm = FakeLlm([score_response(confidence=0.9)])
    node = _node(store, delta_port, axis, llm, cfg=subtitle_config(buffer_k=2))
    spec = make_spec(episode_range=EpisodeRange(1, 2))

    run_node_units(node, spec, config_snapshot())

    assert store.reliability_score(42, "d_boundary").quarantine_evidence_reduced is False


# ── 옛 채점 행 정리(본문 해시가 키에 들어가며 생긴 축) ────────────────
def _seed_score(store, delta_id: str, *, kind: str = "delta", incomplete: bool = False) -> None:
    store.put_reliability_score(
        ReliabilityScore(
            anime_id=42,
            delta_id=delta_id,
            target_kind=kind,
            confidence_score=0.5,
            scoring_incomplete_isolated=incomplete,
        )
    )


def test_score_input_assembly_failure_records_an_incomplete_row() -> None:
    """채점 입력 조립(union 렌더의 축 조회)이 죽어도 **행은 남는다** — 행 없음은 fold가 격리로
    읽지 않아 그 delta가 무검사로 뷰까지 간다(전송 실패와 같은 fail-open 계열). 격리 행 기록은
    관측 계산(증거 축소 조회)보다 우선이라, 그 조회가 함께 죽어도 행이 남아야 한다."""
    store = InMemorySubtitleStore()

    class _BrokenAxis(FakeEpisodeAxis):
        def fandom_evidence(self, anime_id, episode_ordinal):
            msg = "fandom axis down"
            raise RuntimeError(msg)

    class _FlakyDeltas(FakeDeltaPort):
        def __init__(self, deltas) -> None:
            super().__init__(deltas)
            self._reads = 0

        def deltas(self, anime_id):
            self._reads += 1
            if self._reads > 1:  # 계획 1회는 성공 — 이후 조회(선별·축소 관측)는 전부 죽는다
                msg = "delta port down"
                raise RuntimeError(msg)
            return super().deltas(anime_id)

    port = _FlakyDeltas([delta_ref("d1", 42, 5)])
    node = _node(store, port, _BrokenAxis(aired=[5]), FakeLlm([]))

    run_node_units(node, make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    row = store.reliability_score(42, "d1")
    assert row is not None
    assert row.scoring_incomplete_isolated is True


def test_score_plan_drops_scores_of_deltas_that_no_longer_exist() -> None:
    """재추출로 본문이 바뀌면 옛 키의 채점 행이 남는다 — 계획 시점에 그 행을 거둔다."""
    store = InMemorySubtitleStore()
    _seed_score(store, "d1:old-body")
    delta_port = FakeDeltaPort([delta_ref("d1:new-body", 42, 5)])
    node = _node(store, delta_port, FakeEpisodeAxis(aired=[5]), FakeLlm([]))

    node.plan(make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    assert [s.delta_id for s in store.reliability_scores(42)] == []


def test_score_plan_keeps_scores_of_deltas_still_in_the_plan() -> None:
    store = InMemorySubtitleStore()
    _seed_score(store, "d1:same-body")
    delta_port = FakeDeltaPort([delta_ref("d1:same-body", 42, 5)])
    node = _node(store, delta_port, FakeEpisodeAxis(aired=[5]), FakeLlm([]))

    node.plan(make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    assert [s.delta_id for s in store.reliability_scores(42)] == ["d1:same-body"]


def test_score_plan_leaves_candidate_axis_rows_untouched() -> None:
    """후보 축 행은 delta id로 키잉되지 않는다 — delta 유효 집합으로 지울 대상이 아니다."""
    store = InMemorySubtitleStore()
    _seed_score(store, "cand-1", kind="candidate")
    delta_port = FakeDeltaPort([delta_ref("d1:body", 42, 5)])
    node = _node(store, delta_port, FakeEpisodeAxis(aired=[5]), FakeLlm([]))

    node.plan(make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    assert [s.delta_id for s in store.reliability_scores(42)] == ["cand-1"]


def test_score_plan_prunes_nothing_when_no_delta_is_planned() -> None:
    """상류가 아직 비어 있는 구간과 "전부 스테일"은 겉보기가 같다 — 검역 플래그를 그 오판에 걸지 않는다."""
    store = InMemorySubtitleStore()
    _seed_score(store, "d1:body")
    node = _node(store, FakeDeltaPort([]), FakeEpisodeAxis(aired=[5]), FakeLlm([]))

    node.plan(make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    assert [s.delta_id for s in store.reliability_scores(42)] == ["d1:body"]


def test_score_verdict_denominator_excludes_pruned_rows_and_reports_the_count() -> None:
    """격리율 분모가 실재 delta 수로 서고, 삭제 건수는 판정 detail에 남는다(조용한 삭제 금지)."""
    store = InMemorySubtitleStore()
    _seed_score(store, "d1:old-body", incomplete=True)
    _seed_score(store, "d1:new-body")
    delta_port = FakeDeltaPort([delta_ref("d1:new-body", 42, 5)])
    node = _node(store, delta_port, FakeEpisodeAxis(aired=[5]), FakeLlm([]))
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    node.plan(spec, config_snapshot())
    verdict = node.verdict(spec)

    assert (verdict.isolation_denominator, verdict.isolated_count) == (1, 0)
    assert verdict.detail["pruned_scores"] == 1


def test_score_transport_failure_isolates_the_delta_like_a_broken_answer() -> None:
    """전송 실패도 「채점을 못 받았다」다 — 행을 안 남기면 fold가 그 사실을 알 방법이 없다.

    종전엔 예외가 그대로 노드 밖으로 나가 채점 행이 아예 안 생겼고, fold는 「행 없음」을 격리로
    읽지 않으므로 그 delta가 무검사로 뷰까지 갔다(실측: 추출 26건 중 4건). 파싱 실패는 격리하는데
    전송 실패는 통과시키는, 같은 실패 계열의 정반대 처리였고 통과 쪽이 fail-open 방향이다.
    """
    store = InMemorySubtitleStore()
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])

    class _Dying:
        def __init__(self) -> None:
            self.calls: list[str] = []

        def complete_structured(self, *, model, system, user, schema, purpose=""):
            self.calls.append(purpose)
            msg = "connection closed"
            raise TimeoutError(msg)

    llm = _Dying()
    node = _node(store, delta_port, FakeEpisodeAxis(aired=[5]), llm,
                 cfg=subtitle_config(derive_retry_k=2))

    results, verdict, _sink = run_node_units(
        node, make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot()
    )

    score = store.reliability_score(42, "d1")
    assert score.scoring_incomplete_isolated is True  # fold 제외 — 무검사 통과 0
    assert score.stop_reason == "k_reached"
    assert results[0].isolated is True
    assert verdict.isolated_count == 1
    assert len(llm.calls) == 3  # 전송 실패도 재호출 예산을 그대로 쓴다


# ── 인용 검증 엔티티 대조(좌표 실재 + 무관 줄 차단) ──────────────────
def _entity_node(store, delta_port, axis, llm, *, listing, cfg=None):
    from tests.support.subtitle_support import FakeRegistry

    return ScoreNode(
        store=store,
        delta_port=delta_port,
        axis=axis,
        llm=llm,
        prompts=_PROMPTS,
        subtitle_config=cfg or subtitle_config(derive_retry_k=2, buffer_k=2),
        registry=FakeRegistry(listing=listing),
    )


def test_score_citation_of_another_deltas_fact_marks_quality() -> None:
    """다른 delta의 관련 사실을 이 delta의 증거로 인용 — 플래그 유지 + 품질 마커(교차 오귀속 차단).

    번호 실재만 보면 무관한 사실이면 통과한다 — 인용된 사실이 **이** delta의 엔티티 표면을
    언급해야 유효다. 엔티티 축이 빈 사실은 「보라고 넣은」 예약 증거라 면제되므로(비대칭 해소
    후 상한 미발동 경로 포함), 무관 판정이 서는 자리는 다른 delta의 엔티티에 붙은 사실이다.
    효력은 종전과 같다: 해제가 아니라 마커(fail-safe). 사실 본문을 매처와 같은 스크립트(라틴)로
    두는 이유: 스크립트가 갈리면 대조 불가 = 판정 제외라 무관 판정이 서지 않는다.
    """
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "Boss attacks the city", line_anchors=(2,))  # d2의 관련 사실
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort(
        [
            delta_ref("d1", 42, 5, content="미나가 배신자다", entity_ids=("42:character:mina",)),
            delta_ref("d2", 42, 5, content="보스가 나타났다", entity_ids=("42:character:boss",)),
        ]
    )
    llm = FakeLlm(
        [
            score_response(confidence=0.9, forward_bleed=True, evidence=[1]),  # d1 — 오귀속 인용
            score_response(confidence=0.9, forward_bleed=True, evidence=[1]),  # d1 지적 재호출 — 동일
            score_response(confidence=0.9, forward_bleed=False),  # d2 — 무관
        ]
    )
    node = _entity_node(
        store, delta_port, axis, llm,
        listing=[("42:character:mina", "Mina"), ("42:character:boss", "Boss")],
    )
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    assert len(llm.calls) == 3  # d1(1콜 + 지적 재호출 1콜) + d2(1콜) — 픽스처와 소비 순서 일치
    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True  # 플래그는 코드가 해제하지 않는다
    assert score.scoring_quality_marker is True  # 다른 delta 소속 사실 인용 — 품질 마커
    assert store.reliability_score(42, "d2").scoring_quality_marker is False


def test_score_citing_an_entityless_fact_under_the_cap_is_exempt_from_matching() -> None:
    """엔티티 축 빈 사실은 상한 미발동(전량 통과)에서도 대조 면제다 — 비대칭 해소의 잠금."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "A mysterious ritual is described", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort(
        [delta_ref("d1", 42, 5, content="미나가 배신자다", entity_ids=("42:character:mina",))]
    )
    llm = FakeLlm([score_response(confidence=0.9, forward_bleed=True, evidence=[1])])
    node = _entity_node(store, delta_port, axis, llm, listing=[("42:character:mina", "Mina")])
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True
    assert score.scoring_quality_marker is False  # 보라고 넣은(예약 축) 증거 — 처벌 없음


def test_score_citation_mentioning_the_delta_entity_passes_validation() -> None:
    """인용된 미래 사실이 delta 엔티티 표면을 언급 — 유효(품질 마커 없음)."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "Mina is revealed as the traitor", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort(
        [delta_ref("d1", 42, 5, content="미나가 배신자다", entity_ids=("42:character:mina",))]
    )
    llm = FakeLlm([score_response(confidence=0.9, forward_bleed=True, evidence=[1])])
    node = _entity_node(store, delta_port, axis, llm, listing=[("42:character:mina", "Mina")])
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True
    assert score.scoring_quality_marker is False  # 엔티티 대조 통과


def test_score_entity_axis_absent_falls_back_to_coordinate_validation() -> None:
    """대조 축 재료 없음(레지스트리 미배선·엔티티 무등재) — 번호 실재만으로 판정(종전 동작)."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "마을 축제가 열렸다", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="미나가 배신자다")])  # 엔티티 없음
    llm = FakeLlm([score_response(confidence=0.9, forward_bleed=True, evidence=[1])])
    node = _node(store, delta_port, axis, llm)  # 레지스트리 미배선
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    assert store.reliability_score(42, "d1").scoring_quality_marker is False


def test_a_battle_delta_is_validated_by_coordinates_only() -> None:
    """전투·사건 delta는 인용 대조를 안 받는다 — 자막이 그 이름을 부르지 않아 통과가 원리적으로 불가했다.

    live9: 전투 delta 셋이 판정가능 증거 전량 무적중 → 지적 재호출 1콜 + 품질 마커 + 게시 차단.
    레지스트리에 전투 이름이 실려 매처는 서지만 그 종류는 축 재료로 세지 않고, 엔티티 축 부재와
    같은 좌표 실재 검증으로 후퇴한다(재호출 0·마커 없음).

    인용 사실은 **인물 delta에 붙어 판정가능한** 사실이어야 한다 — 어느 엔티티에도 안 붙은 사실은
    예약 축으로 면제라 종류 제외가 없어도 통과한다. live9에서 전투 delta가 걸린 자리가 정확히
    이것이다(전투 이름은 안 잡히고 인물 이름은 잡히는 사실). 본문을 라틴으로 두는 이유는 스크립트
    관문이 아니라 종류 제외가 통과를 만든다는 것을 보이기 위해서다.
    """
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "Yuji swallows the finger at the school", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    battle, yuji = "42:battle:sugisawa-high-curse-incident", "42:character:yuji"
    delta_port = FakeDeltaPort(
        [
            delta_ref(
                "d1", 42, 5, block_type="battle-record", content="학교에서 저주와 싸운다",
                entity_ids=(battle,),
            ),
            delta_ref("d2", 42, 5, content="유지가 손가락을 삼킨다", entity_ids=(yuji,)),
        ]
    )
    llm = FakeLlm(
        [
            score_response(confidence=0.9, forward_bleed=True, evidence=[1]),  # d1 — 인물 사실 인용
            score_response(confidence=0.9, forward_bleed=False),  # d2
        ]
    )
    node = _entity_node(
        store, delta_port, axis, llm,
        # 실 목록처럼 이름만 행도 싣는다 — 자막은 전체 이름보다 성·이름 한쪽을 훨씬 자주 쓴다.
        listing=[(battle, "Sugisawa High Curse Incident"), (yuji, "Yuji Itadori"), (yuji, "Yuji")],
    )
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    assert len(llm.calls) == 2  # d1 지적 재호출 없음 + d2
    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True
    assert score.scoring_quality_marker is False


def test_a_battle_delta_still_reserves_selection_slots() -> None:
    """종류 제외는 인용 대조 전용이다 — 증거 선별(delta별 라운드로빈)은 전 종류 매처를 그대로 쓴다.

    선별에서도 빼면 전투 매처가 붙들던 사실이 엔티티 축 빈 사실(대조 면제)로 넘어가 차단 축이
    물러진다 — 제외의 반경은 「원리적으로 통과 불가한 검사」 하나여야 한다."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "The Sugisawa High Curse Incident continues", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    battle = "42:battle:sugisawa-high-curse-incident"
    delta_port = FakeDeltaPort(
        [delta_ref("d1", 42, 5, block_type="battle-record", entity_ids=(battle,))]
    )
    node = _entity_node(
        store, delta_port, axis, FakeLlm([]),
        listing=[(battle, "Sugisawa High Curse Incident")],
    )

    ordered = tuple(store.facts_after(42, 5))
    groups, entityless, ok = node._relevance_groups(42, 5, ordered)

    assert ok is True
    assert groups == [[0]]  # 전투 매처가 그 사실을 붙든다(선별 슬롯 예약)
    assert 0 not in entityless  # 면제 축으로 넘어가지 않는다


def test_digits_alone_do_not_make_a_fact_a_latin_script_haystack() -> None:
    """「10초 안에 끝난다」는 한글 서술이다 — 숫자 토큰 때문에 라틴 매처의 판정 대상이 되면 안 된다.

    토큰 정규식이 숫자도 토큰으로 세어, 라틴 표시명뿐인 엔티티(한국어 등재 없는 능력)의 매처가
    숫자 든 한글 사실에 「판정 가능」으로 붙고 원리적으로 안 잡혀 무관 판정이 섰다.
    """
    from pipeline.subtitle.records import SubtitleFact
    from pipeline.subtitle.score import _compatible_matchers, _surface_matcher

    def fact(content: str) -> SubtitleFact:
        return SubtitleFact(
            anime_id=42, episode_ordinal=7, fact_type="event", content=content, track="plain",
            max_episode_touched=7, version_hash="v", line_anchors=(1,),
        )

    latin = _surface_matcher("Ten Shadows Technique")
    assert latin is not None
    assert _compatible_matchers([latin], fact("10초 안에 승부가 난다")) == ()
    assert _compatible_matchers([latin], fact("Megumi uses the technique in 10 seconds")) == (latin,)


# ── 미래 증거 선별·상한(제곱 비용 차단) ───────────────────────────
def test_score_future_evidence_is_capped_with_entity_related_facts_first() -> None:
    """상한 초과 시 delta 엔티티 언급 사실이 슬롯을 확보하고 잔여는 분산 표집 — 절단 수 반환."""
    from tests.support.subtitle_support import FakeRegistry

    store = InMemorySubtitleStore()
    for ordinal in range(6, 16):  # 미래 10건(본문 전부 상이 — 접기 비발동) — 상한 3
        content = f"Mina appears in scene {ordinal}" if ordinal in (9, 12) else f"사건 {ordinal}"
        seed_subtitle_fact(store, 42, ordinal, content, line_anchors=(1,))
    axis = FakeEpisodeAxis(aired=list(range(5, 16)))
    delta = delta_ref("d1", 42, 5, content="미나가 떠났다", entity_ids=("42:character:mina",))
    node = ScoreNode(
        store=store,
        delta_port=FakeDeltaPort([delta]),
        axis=axis,
        llm=FakeLlm([]),
        prompts=_PROMPTS,
        subtitle_config=subtitle_config(derive_retry_k=2, buffer_k=2, score_future_evidence_cap=3),
        registry=FakeRegistry(listing=[("42:character:mina", "Mina")]),
    )

    selected, truncated, exempt = node._shared_future_evidence(42, 5)

    ordinals = [f.episode_ordinal for f in selected]
    assert set(ordinals) == {6, 9, 12}  # 관련(9·12) 슬롯 확보 + 잔여 분산 표집(6)
    assert ordinals == sorted(ordinals)  # 뭉치는 회차 오름차순(프롬프트 결정성)
    assert truncated == 7  # 절단 수 = 실제 선별이 잘라낸 값(조용한 상한 금지)
    # 면제는 선별 **일련번호** 단위 — ep6(엔티티 축 빈 사실)이 증거 1번이다.
    assert exempt == {1}


def test_score_future_evidence_under_the_cap_is_passed_through() -> None:
    """상한 이하면 전량 통과 — 선별이 판정 우주를 불필요하게 좁히지 않는다.

    면제 번호는 이 경로에서도 선다(선별분 ∩ 엔티티 축 빈 사실) — 종전엔 전량 통과가 빈 집합을
    돌려줘, 엔티티 축 빈 사실을 인용하면 상한 미발동일 때만 마커가 뜨는 비대칭이 있었다.
    """
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "사건", line_anchors=(1,))
    delta = delta_ref("d1", 42, 5, content="내용")
    node = _node(
        store,
        FakeDeltaPort([delta]),
        FakeEpisodeAxis(aired=[5, 6, 7]),
        FakeLlm([]),
        cfg=subtitle_config(derive_retry_k=2, buffer_k=2, score_future_evidence_cap=3),
    )
    selected, truncated, exempt = node._shared_future_evidence(42, 5)
    assert len(selected) == 1 and truncated == 0
    assert exempt == {1}  # 엔티티 축 빈 사실 — 전량 통과여도 면제 번호가 선다


def test_score_exemption_is_per_fact_not_per_batch() -> None:
    """면제 입자는 사실(선별 위치) 단위다 — 배치 지문 키면 빈 사실 1건이 같은 배치의 전 인용을
    면제시켜 교차 오귀속 차단이 회차 단위로 죽는다(반증 재현 잠금).

    같은 배치(같은 회차·같은 지문)에 d2 소속 사실과 엔티티 축 빈 사실이 함께 있어도, d1이 d2
    소속 사실을 오귀속 인용하면 마커가 선다.
    """

    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "Boss attacks the city", line_anchors=(2,))  # d2 소속
    seed_subtitle_fact(store, 42, 7, "성이 무너졌다", line_anchors=(3,))  # 같은 배치의 빈 사실
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort(
        [
            delta_ref("d1", 42, 5, content="미나가 배신자다", entity_ids=("42:character:mina",)),
            delta_ref("d2", 42, 5, content="보스가 나타났다", entity_ids=("42:character:boss",)),
        ]
    )
    llm = FakeLlm(
        [
            score_response(confidence=0.9, forward_bleed=True, evidence=[1]),  # d1 — Boss 사실 인용
            score_response(confidence=0.9, forward_bleed=True, evidence=[1]),  # d1 재호출 — 동일
            score_response(confidence=0.9, forward_bleed=False),  # d2
        ]
    )
    node = _entity_node(
        store, delta_port, axis, llm,
        listing=[("42:character:mina", "Mina"), ("42:character:boss", "Boss")],
    )
    spec = make_spec(episode_range=EpisodeRange(5, 5))
    selected, _t, exempt = node._shared_future_evidence(42, 5)
    assert selected[0].content == "Boss attacks the city"  # 증거 1 = d2 소속 사실
    assert exempt == {2}  # 면제는 빈 사실(증거 2)만 — 배치 전체가 아니다

    run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True
    assert score.scoring_quality_marker is True  # 같은 배치에 빈 사실이 있어도 오귀속은 잡힌다


def test_score_selection_is_deterministic_across_repeated_computation() -> None:
    """같은 입력 → 같은 선별·같은 번호(캐시 유무 무관) — 번호가 인용 계약이라 결정성이 전제다."""
    from tests.support.subtitle_support import FakeRegistry

    def _make():
        store = InMemorySubtitleStore()
        for ordinal in range(6, 16):
            seed_subtitle_fact(store, 42, ordinal, f"사건 {ordinal}", line_anchors=(1,))
        return ScoreNode(
            store=store,
            delta_port=FakeDeltaPort([delta_ref("d1", 42, 5, content="본문")]),
            axis=FakeEpisodeAxis(aired=list(range(5, 16))),
            llm=FakeLlm([]),
            prompts=_PROMPTS,
            subtitle_config=subtitle_config(
                derive_retry_k=2, buffer_k=2, score_future_evidence_cap=4
            ),
            registry=FakeRegistry(),
        )

    first = _make()._shared_future_evidence(42, 5)
    second = _make()._shared_future_evidence(42, 5)  # 새 노드 = 캐시 없음(재계산)
    assert first == second


def test_score_evidence_numbering_is_independent_of_store_insertion_order() -> None:
    """같은 회차 다건의 번호는 명시 전순서(앵커 순)다 — 삽입(어댑터) 순서가 번호를 정하면 운영과
    테스트가 같은 데이터에 다른 번호를 본다(회차 내부 동률이 운영의 기본 경우다)."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "나중 줄의 사실", line_anchors=(5,))  # 삽입은 먼저
    seed_subtitle_fact(store, 42, 7, "이른 줄의 사실", line_anchors=(2,))  # 삽입은 나중
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm([score_response(confidence=0.9)])
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    user = llm.calls[0][2]
    assert "[증거 1] [자막 미래 회차7] 이른 줄의 사실" in user  # 앵커 순 — 삽입 순이 아니다
    assert "[증거 2] [자막 미래 회차7] 나중 줄의 사실" in user


def test_score_current_episode_union_excludes_preview_facts() -> None:
    """예고 사실은 「이번 회차 자막 근거」로 실리지 않는다 — 예고 대사는 정의상 다음 화 내용이라
    실리면 심판이 다음 화 내용을 이번 회차 정당 근거로 읽는 누설 통로가 된다."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 5, "본편 사건", line_anchors=(1,))
    seed_subtitle_fact(store, 42, 5, "다음 화 예고 내용", line_anchors=(9,), is_preview=True)
    axis = FakeEpisodeAxis(aired=[5])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm([score_response(confidence=0.9)])
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    user = llm.calls[0][2]
    assert "[자막 회차5] 본편 사건" in user
    assert "다음 화 예고 내용" not in user


def test_score_name_reveal_and_death_facts_win_tier_slots_over_bulk_events() -> None:
    """이름 공개·사망 사실은 관련성과 무관한 전역 우선 슬롯을 받는다 — 원거리라도 밀리지 않는다."""
    from tests.support.subtitle_support import FakeRegistry

    store = InMemorySubtitleStore()
    for ordinal in range(6, 26):  # 근거리 사건 20건
        seed_subtitle_fact(store, 42, ordinal, f"사건 {ordinal}", line_anchors=(1,))
    seed_subtitle_fact(store, 42, 30, "빌런이 사망한다", line_anchors=(1,), fact_type="death")
    node = ScoreNode(
        store=store,
        delta_port=FakeDeltaPort([delta_ref("d1", 42, 5, content="본문")]),
        axis=FakeEpisodeAxis(aired=list(range(5, 31))),
        llm=FakeLlm([]),
        prompts=_PROMPTS,
        subtitle_config=subtitle_config(derive_retry_k=2, buffer_k=2, score_future_evidence_cap=6),
        registry=FakeRegistry(),
    )

    selected, _t, _r = node._shared_future_evidence(42, 5)

    assert any(f.episode_ordinal == 30 for f in selected)  # 원거리 사망 사실이 티어로 생존


def test_score_tier_saturated_by_near_name_reveals_still_keeps_the_far_death() -> None:
    """티어 슬롯은 후보 구간 균등(양끝 포함) 표집이다 — 접두 절단이면 근거리 이름 스캔 사실이
    티어를 포화시켜, 티어의 존재 이유(원거리 결정적 증거의 생존)가 정확히 원거리에서 죽는다."""
    from tests.support.subtitle_support import FakeRegistry

    store = InMemorySubtitleStore()
    for i in range(13):  # 바로 다음 회차의 이름 스캔 사실 13건(티어 후보 다수)
        seed_subtitle_fact(
            store, 42, 6, f"자막이 「인물{i}」 표기로 이름을 부른다",
            line_anchors=(i + 1,), fact_type="name_reveal",
        )
    seed_subtitle_fact(store, 42, 30, "빌런이 사망한다", line_anchors=(1,), fact_type="death")
    node = ScoreNode(
        store=store,
        delta_port=FakeDeltaPort([delta_ref("d1", 42, 5, content="본문")]),
        axis=FakeEpisodeAxis(aired=list(range(5, 31))),
        llm=FakeLlm([]),
        prompts=_PROMPTS,
        subtitle_config=subtitle_config(derive_retry_k=2, buffer_k=2, score_future_evidence_cap=12),
        registry=FakeRegistry(),
    )

    selected, _t, _r = node._shared_future_evidence(42, 5)

    assert any(f.episode_ordinal == 30 for f in selected)  # 최원거리 티어 후보가 표집에 든다


def test_score_duplicate_normalized_facts_fold_without_tripping_the_reduced_flag() -> None:
    """정규화 완전 일치 중복은 접힌다 — 접기는 절단이 아니라 축소 플래그를 켜지 않는다."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 6, "Mina appears", line_anchors=(1,))
    seed_subtitle_fact(store, 42, 8, "mina  appears!", line_anchors=(2,))  # 정규화 동일 — 접힘
    seed_subtitle_fact(store, 42, 9, "MINA APPEARS", line_anchors=(3,))  # 정규화 동일 — 접힘
    seed_subtitle_fact(store, 42, 10, "다른 사건", line_anchors=(1,))
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="본문")])
    llm = FakeLlm([score_response(confidence=0.9)])
    node = _node(store, delta_port, axis=FakeEpisodeAxis(aired=list(range(5, 11))), llm=llm,
                 cfg=subtitle_config(derive_retry_k=2, buffer_k=2, score_future_evidence_cap=40))
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    selected, truncated, _r = node._shared_future_evidence(42, 5)
    assert [f.episode_ordinal for f in selected] == [6, 10]  # 대표 = 가장 이른 회차 1건
    assert truncated == 0  # 접기분은 절단 수 미계상

    run_node_units(node, spec, config_snapshot())
    assert store.reliability_score(42, "d1").quarantine_evidence_reduced is False


def test_score_similar_but_distinct_facts_are_not_folded() -> None:
    """부분 유사는 접지 않는다(보수성) — 완전 일치만 중복이다."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 6, "Mina appears", line_anchors=(1,))
    seed_subtitle_fact(store, 42, 8, "Mina appears again", line_anchors=(1,))
    node = _node(
        store,
        FakeDeltaPort([delta_ref("d1", 42, 5, content="본문")]),
        FakeEpisodeAxis(aired=[5, 6, 7, 8]),
        FakeLlm([]),
        cfg=subtitle_config(derive_retry_k=2, buffer_k=2, score_future_evidence_cap=40),
    )
    selected, _t, _r = node._shared_future_evidence(42, 5)
    assert [f.episode_ordinal for f in selected] == [6, 8]  # 둘 다 생존


def test_score_reserve_slots_survive_even_when_related_facts_could_fill_the_cap() -> None:
    """예약 상시화 — 관련 사실이 상한을 채울 수 있어도 엔티티 축 빈 사실의 슬롯이 남는다."""
    from tests.support.subtitle_support import FakeRegistry

    store = InMemorySubtitleStore()
    for ordinal in range(6, 26):  # 관련(Mina) 사실 20건 — 상한(8)을 혼자 채울 수 있다
        seed_subtitle_fact(store, 42, ordinal, f"Mina appears in scene {ordinal}", line_anchors=(1,))
    for ordinal in range(26, 30):  # 엔티티 축 빈 사실 4건(원거리)
        seed_subtitle_fact(store, 42, ordinal, f"의문의 의식 서술 {ordinal}", line_anchors=(2,))
    delta = delta_ref("d1", 42, 5, content="미나가 수상하다", entity_ids=("42:character:mina",))
    node = ScoreNode(
        store=store,
        delta_port=FakeDeltaPort([delta]),
        axis=FakeEpisodeAxis(aired=list(range(5, 30))),
        llm=FakeLlm([]),
        prompts=_PROMPTS,
        subtitle_config=subtitle_config(derive_retry_k=2, buffer_k=2, score_future_evidence_cap=8),
        registry=FakeRegistry(listing=[("42:character:mina", "Mina")]),
    )

    selected, _t, exempt = node._shared_future_evidence(42, 5)

    reserved = [no for no, f in enumerate(selected, start=1) if f.episode_ordinal >= 26]
    assert len(reserved) == 2  # cap//4 = 2 슬롯이 엔티티 축 빈 사실로 채워졌다
    assert exempt == set(reserved)  # 면제 = 그 예약분의 선별 일련번호


def test_score_cjk_display_names_are_matched_by_substring() -> None:
    """비라틴(한글·가나) 표시명도 대조가 성립한다 — 라틴 토큰화만 쓰면 조용히 대조 불가가 된다."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미나가 배신자로 밝혀진다", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort(
        [delta_ref("d1", 42, 5, content="미나가 배신자다", entity_ids=("42:character:mina",))]
    )
    llm = FakeLlm([score_response(confidence=0.9, forward_bleed=True, evidence=[1])])
    node = _entity_node(store, delta_port, axis, llm, listing=[("42:character:mina", "미나")])
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    assert store.reliability_score(42, "d1").scoring_quality_marker is False  # CJK 대조 성립


def test_score_unusable_display_names_fall_back_to_coordinate_validation() -> None:
    """정규화 후 잔여가 없는 표시명뿐이면 축 재료 없음 — 번호 실재만으로 판정(마커 오탐 금지)."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "무관한 사건", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort(
        [delta_ref("d1", 42, 5, content="미나가 배신자다", entity_ids=("42:character:mina",))]
    )
    llm = FakeLlm([score_response(confidence=0.9, forward_bleed=True, evidence=[1])])
    node = _entity_node(store, delta_port, axis, llm, listing=[("42:character:mina", "  ")])
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    assert store.reliability_score(42, "d1").scoring_quality_marker is False  # 후퇴 = 종전 동작


def test_score_shared_bundle_guarantees_slots_for_every_delta_of_the_episode() -> None:
    """한 delta의 대량 관련 사실이 다른 delta의 결정적 원거리 증거를 밀어내지 않는다(라운드로빈).

    회차 합집합 어휘 하나로 가까운 순 절단하면, 이 시나리오에서 d1의 유일한 누출 증거(ep30)가
    잘려 forward-bleed가 원리적으로 미검출이 된다(반증 재현 케이스의 역방향 잠금).
    """
    from tests.support.subtitle_support import FakeRegistry

    store = InMemorySubtitleStore()
    for ordinal in range(6, 26):  # Boss 관련 근거리 사실 20건(본문 상이 — 접기 비발동)
        seed_subtitle_fact(store, 42, ordinal, f"Boss attacks the city in ep {ordinal}", line_anchors=(1,))
    seed_subtitle_fact(store, 42, 30, "Mina is revealed as the traitor", line_anchors=(1,))
    deltas = [
        delta_ref("d1", 42, 5, content="미나가 수상하다", entity_ids=("42:character:mina",)),
        delta_ref("d2", 42, 5, content="보스가 나타났다", entity_ids=("42:character:boss",)),
    ]
    node = ScoreNode(
        store=store,
        delta_port=FakeDeltaPort(deltas),
        axis=FakeEpisodeAxis(aired=list(range(5, 31))),
        llm=FakeLlm([]),
        prompts=_PROMPTS,
        subtitle_config=subtitle_config(derive_retry_k=2, buffer_k=2, score_future_evidence_cap=8),
        registry=FakeRegistry(
            listing=[("42:character:mina", "Mina"), ("42:character:boss", "Boss")]
        ),
    )

    selected, _truncated, _rest = node._shared_future_evidence(42, 5)

    assert any(f.episode_ordinal == 30 for f in selected)  # d1의 결정적 증거가 살아 있다


def test_score_citing_a_reserved_entityless_fact_is_not_penalized() -> None:
    """예약분(엔티티 축 빈 사실 — 보라고 넣은 증거) 인용은 대조 면제 — 마커가 뜨면 예약이 사문화된다."""
    from tests.support.subtitle_support import FakeRegistry

    store = InMemorySubtitleStore()
    for ordinal in range(6, 15):  # 관련 사실 9건(본문 상이 — 접기 비발동)
        seed_subtitle_fact(store, 42, ordinal, f"Mina appears in scene {ordinal}", line_anchors=(1,))
    for ordinal in range(15, 21):  # 엔티티 축 빈 사실 6건
        seed_subtitle_fact(store, 42, ordinal, f"의문의 의식 서술 {ordinal}", line_anchors=(3,))
    delta = delta_ref("d1", 42, 5, content="미나가 수상하다", entity_ids=("42:character:mina",))
    def _node_with(llm):
        return ScoreNode(
            store=store,
            delta_port=FakeDeltaPort([delta]),
            axis=FakeEpisodeAxis(aired=list(range(5, 21))),
            llm=llm,
            prompts=_PROMPTS,
            subtitle_config=subtitle_config(
                derive_retry_k=2, buffer_k=2, score_future_evidence_cap=8
            ),
            registry=FakeRegistry(listing=[("42:character:mina", "Mina")]),
        )

    # 선별은 결정적이다 — 예약분(엔티티 축 빈 사실)의 일련번호를 찾아 그 번호를 인용시킨다.
    _selected, _t, exempt = _node_with(FakeLlm([]))._shared_future_evidence(42, 5)
    assert exempt  # 예약 슬롯이 실제로 주입됐다
    reserved_no = min(exempt)
    node = _node_with(
        FakeLlm([score_response(confidence=0.9, forward_bleed=True, evidence=[reserved_no])])
    )
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True
    assert score.scoring_quality_marker is False  # 보라고 넣은 증거의 인용 — 처벌 없음


def test_score_citing_a_number_beyond_the_shown_bundle_marks_quality() -> None:
    """선별 우주(1..N) 밖 번호 인용 — judge가 본 목록이 우주다(지어낸 인용 통로 차단).

    좌표 계약에서는 「선별 밖 실재 좌표」가 통과 구멍이었다 — 번호 계약에서는 그 자리가 원리적으로
    없고, 남은 조작 통로(N+1류 번호 발명)를 여기서 막는다.
    """
    from tests.support.subtitle_support import FakeRegistry

    store = InMemorySubtitleStore()
    for ordinal in range(6, 26):
        seed_subtitle_fact(store, 42, ordinal, f"Mina appears in scene {ordinal}", line_anchors=(1,))
    delta = delta_ref("d1", 42, 5, content="미나가 수상하다", entity_ids=("42:character:mina",))
    node = ScoreNode(
        store=store,
        delta_port=FakeDeltaPort([delta]),
        # 선별분은 5건(cap) — 6번은 프롬프트에 없던 번호다.
        llm=FakeLlm([score_response(confidence=0.9, forward_bleed=True, evidence=[6])]),
        axis=FakeEpisodeAxis(aired=list(range(5, 26))),
        prompts=_PROMPTS,
        subtitle_config=subtitle_config(derive_retry_k=2, buffer_k=2, score_future_evidence_cap=5),
        registry=FakeRegistry(listing=[("42:character:mina", "Mina")]),
    )
    spec = make_spec(episode_range=EpisodeRange(5, 5))
    selected, _t, _r = node._shared_future_evidence(42, 5)
    assert len(selected) == 5  # 우주 = 1..5

    run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True  # 플래그는 코드가 해제하지 않는다
    assert score.scoring_quality_marker is True  # 본 적 없는 번호 인용 — 품질 마커


def test_score_selection_vocabulary_includes_later_revealed_surfaces() -> None:
    """선별 어휘는 공개 축을 연다 — 후발 공개 표기(정체 공개형)가 핵심 검역 증거다."""
    from tests.support.subtitle_support import FakeRegistry

    store = InMemorySubtitleStore()
    for ordinal in range(6, 26):  # 무관 사실 20건
        seed_subtitle_fact(store, 42, ordinal, f"minor event {ordinal}", line_anchors=(1,))
    seed_subtitle_fact(store, 42, 30, "The Traitor Queen unmasks", line_anchors=(1,))
    delta = delta_ref("d1", 42, 5, content="미나가 수상하다", entity_ids=("42:character:mina",))
    node = ScoreNode(
        store=store,
        delta_port=FakeDeltaPort([delta]),
        axis=FakeEpisodeAxis(aired=list(range(5, 31))),
        llm=FakeLlm([]),
        prompts=_PROMPTS,
        subtitle_config=subtitle_config(derive_retry_k=2, buffer_k=2, score_future_evidence_cap=6),
        # 표기 「Traitor Queen」은 22화에야 공개 — delta 회차(5) 기준 어휘라면 못 잡는다.
        registry=FakeRegistry(
            listing=[
                ("42:character:mina", "Mina", 1),
                ("42:character:mina", "Traitor Queen", 22),
            ]
        ),
    )

    selected, _t, _r = node._shared_future_evidence(42, 5)

    assert any(f.episode_ordinal == 30 for f in selected)  # 후발 표기 언급 사실이 관련로 선별


def test_score_registry_failure_degrades_to_coordinate_validation_not_a_crash() -> None:
    """레지스트리 조회 실패 = 대조 축 후퇴 — 예외로 채점 행이 안 남으면 fold가 무검사 통과시킨다."""

    class _BrokenRegistry:
        def entity_exists(self, anime_id, entity_id):
            raise RuntimeError("registry down")

        def entity_listing(self, anime_id, *, reveal_ordinal):
            raise RuntimeError("registry down")

    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "Mina is revealed", line_anchors=(2,))
    delta = delta_ref("d1", 42, 5, content="미나가 수상하다", entity_ids=("42:character:mina",))
    node = ScoreNode(
        store=store,
        delta_port=FakeDeltaPort([delta]),
        axis=FakeEpisodeAxis(aired=[5, 6, 7]),
        llm=FakeLlm([score_response(confidence=0.9, forward_bleed=True, evidence=[1])]),
        prompts=_PROMPTS,
        subtitle_config=subtitle_config(derive_retry_k=2, buffer_k=2),
        registry=_BrokenRegistry(),
    )
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score is not None  # 행이 반드시 남는다(fail-open 차단)
    assert score.forward_bleed is True
    assert score.scoring_quality_marker is False  # 축 후퇴 = 좌표 검증만(종전 동작)


# ── 인용 지적 재호출(상수 1회 — 파싱·전송 실패 예산과 분리) ──────────
def test_score_citation_feedback_recall_recovers_a_valid_citation() -> None:
    """검증 실패 시 정확히 1회 재호출 — 지적은 꼬리에 붙고(공유 접두 불변) 회복분이 영속된다."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미나가 배신자로 밝혀짐", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm(
        [
            score_response(confidence=0.8, forward_bleed=True, evidence=[5]),  # 범위 밖 — 무효
            score_response(confidence=0.9, forward_bleed=True, evidence=[1]),  # 지적 후 회복
        ]
    )
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    assert len(llm.calls) == 2  # 첫 콜 + 지적 재호출 1회
    assert llm.calls[1][2].startswith(llm.calls[0][2])  # 지적은 꼬리 — 공유 접두 보존
    assert "[인용 지적]" in llm.calls[1][2]
    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True
    assert score.scoring_quality_marker is False  # 회복 — 마커 없음
    assert score.evidence[0].future_ordinal == 7  # 재호출 응답의 인용이 영속됐다


def test_score_recall_that_drops_the_flag_does_not_clear_it() -> None:
    """재호출 응답이 플래그를 내려도 보수 합집합이다 — 코드는 검역 플래그를 해제하지 않는다."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미래 사건", line_anchors=(1,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm(
        [
            score_response(confidence=0.8, forward_bleed=True, evidence=[9]),  # 무효 인용
            score_response(confidence=0.9, forward_bleed=False, evidence=[]),  # 재호출이 플래그를 내림
        ]
    )
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    _r, _v, sink = run_node_units(node, spec, config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True  # 합집합 — 한 번 켜진 플래그는 유지
    assert score.scoring_quality_marker is True  # 인용은 여전히 무효 — 마커
    assert any(m.kind is MarkerKind.ISOLATION for m in sink.markers)


def test_score_citation_recall_budget_is_separate_from_the_parse_retry_budget() -> None:
    """파싱 실패가 K 예산을 다 써도 인용 지적 재호출은 따로 1회 남는다(예산 분리)."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미나가 배신자로 밝혀짐", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm(
        [
            BROKEN_JSON,  # 파싱 실패 1
            BROKEN_JSON,  # 파싱 실패 2(K=2 소진)
            score_response(confidence=0.8, forward_bleed=True, evidence=[5]),  # 무효 인용
            score_response(confidence=0.9, forward_bleed=True, evidence=[1]),  # 지적 후 회복
        ]
    )
    node = _node(store, delta_port, axis, llm, cfg=subtitle_config(derive_retry_k=2))
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    assert len(llm.calls) == 4  # (1 + K) 파싱 예산 + 지적 재호출 1(별도 예산)
    score = store.reliability_score(42, "d1")
    assert score.scoring_quality_marker is False
    assert score.scoring_incomplete_isolated is False


def test_score_valid_first_answer_never_triggers_the_feedback_recall() -> None:
    """첫 응답이 유효하면 재호출 0 — 지적 재호출은 실패 시에만 있는 회복 기회다."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미래 사건", line_anchors=(1,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5)])
    llm = FakeLlm([score_response(confidence=0.9, forward_bleed=True, evidence=[1])])
    node = _node(store, delta_port, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    assert len(llm.calls) == 1


def test_score_truncation_sets_the_persisted_evidence_reduced_flag() -> None:
    """상한 절단 = 검역 증거 축소 — 영속 플래그(quarantine_evidence_reduced)에 남는다."""
    from tests.support.subtitle_support import FakeRegistry

    store = InMemorySubtitleStore()
    for ordinal in range(6, 26):  # 본문 상이 — 접기 비발동(절단은 상한이 만든다)
        seed_subtitle_fact(store, 42, ordinal, f"Mina appears in scene {ordinal}", line_anchors=(1,))
    delta = delta_ref("d1", 42, 5, content="미나가 수상하다", entity_ids=("42:character:mina",))
    node = ScoreNode(
        store=store,
        delta_port=FakeDeltaPort([delta]),
        axis=FakeEpisodeAxis(aired=list(range(5, 26))),
        llm=FakeLlm([score_response(confidence=0.9, forward_bleed=False)]),
        prompts=_PROMPTS,
        subtitle_config=subtitle_config(derive_retry_k=2, buffer_k=2, score_future_evidence_cap=5),
        registry=FakeRegistry(listing=[("42:character:mina", "Mina")]),
    )
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    assert store.reliability_score(42, "d1").quarantine_evidence_reduced is True


def test_score_exists_reenters_when_the_evidence_cap_changes() -> None:
    """cap 변경 = 그 delta만 재진입(재채점) — 스탬프가 없으면 상한 재측정이 영영 무효다.

    반경이 cap 변경 순간으로 예측 가능한 것이 이 좁은 축의 요점이다(증거 집합을 축에 넣으면
    자막 수집마다 전량 재채점 — 비용 폭발이라 배제).
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[5])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="본문")])
    llm = FakeLlm([score_response(confidence=0.9)])
    node = _node(store, delta_port, axis, llm, cfg=subtitle_config(score_future_evidence_cap=40))
    ctx, _ = node_context(make_spec(anime_id=42), config_snapshot())
    unit = node.plan(ctx.job, ctx.config)[0]
    node.run(unit, ctx)

    assert node.exists(unit) is True  # 동일 cap — 완결(스킵).
    renode = _node(
        store, delta_port, axis, llm, cfg=subtitle_config(score_future_evidence_cap=80)
    )
    assert renode.exists(unit) is False  # cap 변경 — 재진입.


def test_score_exists_reenters_once_for_a_legacy_row_without_the_cap_stamp() -> None:
    """레거시 행(스탬프 None)은 미지 통과가 아니라 1회 재진입이다 — 출연 축 결손 재진입 선례.

    upsert·격리 위라 강등이 없고, 통과로 읽으면 스탬프가 영영 안 생겨 cap 재측정이 이 행들에
    발동하지 않는다.
    """
    store = InMemorySubtitleStore()
    store.put_reliability_score(
        ReliabilityScore(
            anime_id=42, delta_id="d1", target_kind="delta", confidence_score=0.9,
            stop_reason="pass",  # scored_evidence_cap 미지정 = 레거시 행.
        )
    )
    axis = FakeEpisodeAxis(aired=[5])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="본문")])
    node = _node(store, delta_port, axis, FakeLlm([score_response(confidence=0.9)]))
    ctx, _ = node_context(make_spec(anime_id=42), config_snapshot())
    unit = node.plan(ctx.job, ctx.config)[0]

    assert node.exists(unit) is False  # 재진입.
    node.run(unit, ctx)
    assert node.exists(unit) is True  # 재채점 후 스탬프가 생겨 다시 완결.


def test_a_collected_delta_is_not_judged_and_lands_a_deterministic_pass() -> None:
    """수집 유래는 채점 축이 원리적으로 성립하지 않는다 — 카탈로그에서 결정적으로 받아 적은
    메타데이터(주제가 제목 같은 것)라 자막에도 원작 산문에도 서사 근거가 없고, 회차 스탬프도
    수집의 결정적 매핑이라 LLM 추론이 한 번도 안 걸린다.

    그런데 환각 판정 기준이 「양 소스 무근거」라 이 갈래는 무근거가 **보장된다** — 실측으로
    live5·7·8·9 네 런 전부에서 예외 없이 켜졌고 검수 표면 20행 중 6행이 이것이었다.

    유닛을 계획에서 빼지 않고 결정적 통과 행을 쓰는 이유는, 행이 없으면 접기가 그 delta를
    무검사로 통과시키는 fail-open이 되살아나고 완결 판정이 매 잡 재진입 루프가 되기 때문이다.
    """
    from pipeline.extract.vocab import DELTA_PROVENANCE_COLLECTED

    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미나가 배신자로 밝혀짐", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort(
        [
            delta_ref(
                "d-music", 42, 5, block_type="music-releases",
                content="Kaikai Kitan OP", provenance=DELTA_PROVENANCE_COLLECTED,
            )
        ]
    )
    llm = FakeLlm([])
    node = _node(store, delta_port, axis, llm)

    run_node_units(node, make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    score = store.reliability_score(42, "d-music")
    assert score.hallucination is False
    assert score.forward_bleed is False
    assert llm.calls == []  # 심판을 아예 안 부른다


def test_a_forward_bleed_citation_must_name_a_claim_that_exists_in_the_delta() -> None:
    """무근거라고 지목한 서술이 delta 본문에 실재해야 한다.

    번호만 받던 동안은 「이 delta에 관련된 미래 증거가 있다」는 답이 곧 게시 차단이었고, 그 답은
    등장인물이 이어지는 작품에서 거의 항상 참이라 판정이 정보를 담지 못했다(실측: 1화 delta가
    2화에 고죠 얘기가 있다는 이유로 켜져 뷰 2장이 묶였는데, 그 서술은 전부 1화 근거에 있었다).
    """
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미나가 배신자로 밝혀짐", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="미나가 배신자다")])
    llm = FakeLlm(
        [
            score_response(confidence=0.9, forward_bleed=True, evidence=[1], claim="없는 서술"),
            score_response(confidence=0.9, forward_bleed=True, evidence=[1], claim="없는 서술"),
        ]
    )
    node = _node(store, delta_port, axis, llm)

    run_node_units(node, make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    assert store.reliability_score(42, "d1").scoring_quality_marker is True  # 인용 무효


def test_a_citation_quoting_the_delta_stays_valid() -> None:
    """심판이 본문을 그대로 옮기지 않아도(앞뒤 자름·줄바꿈) 공백을 접어 대조한다."""
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미나가 배신자로 밝혀짐", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 6, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="미나가 배신자다")])
    llm = FakeLlm(
        [score_response(confidence=0.9, forward_bleed=True, evidence=[1], claim="배신자다")]
    )
    node = _node(store, delta_port, axis, llm)

    run_node_units(node, make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.forward_bleed is True
    assert score.scoring_quality_marker is False
    assert len(llm.calls) == 1  # 유효 인용 — 지적 재호출 없음


# ── 자막 원천 회차의 채점 근거·환각 지목 재확인 ─────────────────────
# 자막 원천 회차의 채점은 그 회차 검증 통과 줄거리(추출 입력)를 근거로 받고, 남은 환각 지목은 재확인이
# 지목마다 근거 줄거리 문장 번호로 다시 본다 — 뒷받침된 지목만 내린다.
_SYNOPSIS = (
    "Dera explained that such paired beings went by many names and identified them as Yuru's Tsugai.",
    "Taro Sakamoto offered Shin shop work at an hourly wage.",
)
_DELTA_TEXT = (
    "Paired beings known by many names that bind to a master. "
    "Sakamoto recruits Shin to work at his convenience store."
)
_BACKED = "Paired beings known by many names"
_UNBACKED = "recruits Shin to work at his convenience store"


def _subtitle_episode(anime, ordinal):
    return _SYNOPSIS if (anime, ordinal) == (42, 5) else None


def _recheck_case(
    responses, *, synopsis=_subtitle_episode, content=_DELTA_TEXT, ordinal=5, registry=None
):
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, ordinal, "데라가 츠가이를 설명했다")
    axis = FakeEpisodeAxis(aired=[ordinal])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, ordinal, content=content)])
    llm = FakeLlm(responses)
    node = _node(store, delta_port, axis, llm, synopsis=synopsis, registry=registry)
    spec = make_spec(episode_range=EpisodeRange(ordinal, ordinal))
    _r, _v, sink = run_node_units(node, spec, config_snapshot())
    return store.reliability_score(42, "d1"), llm, sink


def _flagged(*claims, forward_bleed=False):
    return score_response(
        confidence=0.9, hallucination=True, hallucination_claims=list(claims), forward_bleed=forward_bleed
    )


def test_a_claim_the_synopsis_backs_is_lifted_and_the_flag_falls_when_none_remain() -> None:
    score, llm, sink = _recheck_case([_flagged(_BACKED), recheck_response([(1, True, [1])])])

    assert score.hallucination is False
    assert score.hallucination_claims == ()
    assert len(llm.calls) == 2  # 채점 + 재확인
    assert sink.markers == []  # 해제는 비경보 관측 — 경보 채널에 안 실린다


def test_only_the_backed_claim_is_lifted_and_the_rest_stays_as_the_advisory() -> None:
    score, _llm, _sink = _recheck_case(
        [_flagged(_BACKED, _UNBACKED), recheck_response([(1, True, [1]), (2, False, [])])]
    )

    assert score.hallucination is True
    assert score.hallucination_claims == (_UNBACKED,)


def test_the_scoring_prompt_of_a_subtitle_episode_carries_the_synopsis_and_its_clause() -> None:
    # 자막 원천 회차의 채점은 추출 입력(검증 통과 줄거리)을 위키 원천 회차의 위키 글 자리처럼 근거로 받고,
    # 줄거리 읽는 법(줄거리에 없는 구체화·규칙·전제·이름은 환각)을 덧붙인 문면을 받는다. 재확인 콜도 같은
    # 줄거리를 받는다.
    _score, llm, _sink = _recheck_case([_flagged(_BACKED), recheck_response([(1, True, [1])])])

    (_m1, score_system, score_user), (_m2, recheck_system, recheck_user) = llm.calls
    assert f"[자막 줄거리 1] {_SYNOPSIS[0]}" in score_user
    assert f"[자막 줄거리 2] {_SYNOPSIS[1]}" in score_user
    # 이번 회차 근거끼리 모인다 — 파생 사실 뒤, delta 앞
    assert score_user.index("데라가 츠가이를 설명했다") < score_user.index("[자막 줄거리 1]")
    assert score_user.index("[자막 줄거리 2]") < score_user.index("[delta]")
    assert score_system == _PROMPTS.score_system(synopsis=True).text
    base = _PROMPTS.score_system().text
    assert score_system.startswith(base) and score_system != base
    assert f"[1] {_SYNOPSIS[0]}" in recheck_user
    assert f"[1] {_BACKED}" in recheck_user
    assert "데라가 츠가이를 설명했다" in recheck_user  # 파생 사실도 함께
    assert recheck_system == _PROMPTS.score_recheck_system().text != score_system
    assert llm.schemas[1] is SCORE_RECHECK_SCHEMA


@pytest.mark.parametrize(
    "synopsis",
    [lambda anime, ordinal: None, lambda anime, ordinal: ()],
    ids=["wiki-basis-episode", "empty-synopsis"],
)
def test_a_wiki_basis_episode_scoring_prompt_is_byte_identical_to_the_unwired_node(synopsis) -> None:
    # 위키 원천 회차(줄거리 읽기가 None·빈 값을 답함)의 채점 문면과 입력은 줄거리 미배선 노드와 바이트까지
    # 같다.
    _s1, wired, _k1 = _recheck_case([score_response(confidence=0.9)], synopsis=synopsis)
    _s2, unwired, _k2 = _recheck_case([score_response(confidence=0.9)], synopsis=None)

    assert wired.calls == unwired.calls
    (_m, system, user), = wired.calls
    assert system == _PROMPTS.score_system().text
    assert "[자막 줄거리" not in user and "[자막 줄거리" not in system


# 위키 원천 회차 채점 문면의 sha256 — 운영 작품 전부(자막 사용이 꺼져 있다)가 이 문면으로 채점된다.
_WIKI_SCORE_SYSTEM_SHA256 = "8bdd347dddedab8761b3b3a08b4265940f0242cedf159e196348d5b693f0052c"


def test_the_citation_recall_of_a_subtitle_episode_keeps_the_synopsis_clause() -> None:
    # 인용 지적 재호출도 첫 채점과 같은 문면·근거를 받는다 — 위키 문면으로 바뀌면 같은 근거를 다르게 읽는다.
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 5, "데라가 츠가이를 설명했다")
    seed_subtitle_fact(store, 42, 7, "미래 사건", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content=_DELTA_TEXT)])
    llm = FakeLlm(
        [
            score_response(confidence=0.9, forward_bleed=True, evidence=[9]),
            score_response(confidence=0.9, forward_bleed=True, evidence=[1]),
        ]
    )
    node = _node(store, delta_port, axis, llm, synopsis=_subtitle_episode)

    run_node_units(node, make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    (_m1, first_system, first_user), (_m2, recall_system, recall_user) = llm.calls
    assert first_system == recall_system == _PROMPTS.score_system(synopsis=True).text
    line = f"[자막 줄거리 1] {_SYNOPSIS[0]}"
    assert line in first_user and line in recall_user


@pytest.mark.parametrize(
    "synopsis",
    [None, lambda anime, ordinal: None, lambda anime, ordinal: ()],
    ids=["unwired", "wiki-basis-episode", "empty-synopsis"],
)
def test_a_wiki_basis_episode_keeps_the_scoring_verdict_without_a_recheck(synopsis) -> None:
    score, llm, _sink = _recheck_case([_flagged(_BACKED)], synopsis=synopsis)

    assert score.hallucination is True
    assert score.hallucination_claims == (_BACKED,)
    assert len(llm.calls) == 1  # 재확인 콜 없음 — 위키 원천 회차는 종전과 같다


def test_no_recheck_call_when_the_scoring_raised_no_hallucination() -> None:
    _score, llm, _sink = _recheck_case([score_response(confidence=0.9)])

    assert len(llm.calls) == 1


@pytest.mark.parametrize(
    "reply",
    [
        recheck_response([(1, True, [])]),
        recheck_response([(1, True, [3])]),
        recheck_response([(1, True, [0])]),
        recheck_response([(2, True, [1])]),
        recheck_response([(1, True, [1]), (1, False, [])]),
        recheck_response([]),
    ],
    ids=["no-sentence", "sentence-out-of-range", "sentence-zero", "claim-out-of-range", "repeated", "silent"],
)
def test_a_support_answer_the_code_cannot_verify_keeps_the_claim(reply) -> None:
    score, _llm, _sink = _recheck_case([_flagged(_BACKED), reply])

    assert score.hallucination is True
    assert score.hallucination_claims == (_BACKED,)


def test_a_name_missing_from_the_episode_synopsis_keeps_the_claim() -> None:
    # 「의역」이라며 줄거리에 없는 이름(모델 세계 지식)을 덮는 것이 이 콜의 가장 나쁜 실패다 — 회차 줄거리
    # 어디에도 없는 고유명은 받지 않는다. 줄거리에는 Hidari가 없다.
    claim = "Yuru names Hidari as his Tsugai"
    score, _llm, _sink = _recheck_case(
        [_flagged(claim), recheck_response([(1, True, [1])])], content=f"{claim}."
    )

    assert score.hallucination_claims == (claim,)


def test_a_name_from_another_synopsis_sentence_passes_the_name_guard() -> None:
    # 역할 요약은 카드 인물을 주어로 쓰는데 근거 문장은 그를 대명사로 받는 일이 흔하다 — 이름은 인용 문장이
    # 아니라 회차 줄거리 전체에서 찾는다(Shin은 2번 문장에만 있다). 소유격 꼬리는 뗀다.
    claim = "Dera explained Yuru's Tsugai to Shin"
    score, _llm, _sink = _recheck_case(
        [_flagged(claim), recheck_response([(1, True, [1])])], content=f"{claim}."
    )

    assert score.hallucination is False


def test_a_capitalized_first_word_is_grammar_not_a_name() -> None:
    # 첫 낱말은 대문자가 문법이라 고유명으로 세지 않는다(「Scolds …」·「Paired …」가 줄거리에 없어도 받는다).
    claim = "Paired beings known by many names"
    score, _llm, _sink = _recheck_case([_flagged(claim), recheck_response([(1, True, [1])])])

    assert score.hallucination is False


_CAST = FakeRegistry(
    listing=[
        ("42:character:dera", "Dera"),
        ("42:character:yuru", "Yuru"),
        ("42:character:hidari", "Hidari", 9),  # 뒤 회차에야 나오는 인물 — 공개 회차와 무관하게 이름으로 센다
        ("42:ability:paired-powers", "Paired Powers"),
    ]
)


@pytest.mark.parametrize(
    "claim",
    ["Hidari explained the paired beings to Yuru", "The paired beings were explained. Hidari bound them"],
    ids=["claim-opening", "after-sentence-stop"],
)
def test_a_cast_name_missing_from_the_synopsis_keeps_the_claim_even_where_capitals_are_grammar(
    claim,
) -> None:
    # 글머리·문장 부호 뒤 대문자는 문법이라 고유명으로 세지 않지만, 레지스트리 인물 이름이면 센다 — 지목은
    # 인물을 주어로 여는 일이 많아, 이 자리를 비우면 줄거리에 없는 인물에게 행동을 돌린 서술을 모델이
    # 「의역」이라 답할 때 관문이 그대로 지나간다. 줄거리에는 Hidari가 없다.
    score, _llm, _sink = _recheck_case(
        [_flagged(claim), recheck_response([(1, True, [1])])], content=f"{claim}.", registry=_CAST
    )

    assert score.hallucination_claims == (claim,)


def test_a_cast_name_the_synopsis_has_still_lifts_at_the_claim_opening() -> None:
    claim = "Dera explained the paired beings"
    score, _llm, _sink = _recheck_case(
        [_flagged(claim), recheck_response([(1, True, [1])])], content=f"{claim}.", registry=_CAST
    )

    assert score.hallucination is False


def test_a_non_character_registry_word_at_the_claim_opening_stays_grammar() -> None:
    # 능력·전투 표시명은 보통 낱말로 지은 것이 많다 — 그 낱말(Paired)이 글머리에 와도 이름으로 세지 않는다.
    score, _llm, _sink = _recheck_case(
        [_flagged(_BACKED), recheck_response([(1, True, [1])])], registry=_CAST
    )

    assert score.hallucination is False


def test_a_registry_read_failure_falls_back_to_the_mid_sentence_name_guard() -> None:
    class _BrokenRegistry:
        def entity_exists(self, anime_id, entity_id):
            raise RuntimeError("registry down")

        def entity_listing(self, anime_id, *, reveal_ordinal):
            raise RuntimeError("registry down")

    claim = "Dera explained Yuru's Tsugai to Shin"
    score, _llm, _sink = _recheck_case(
        [_flagged(claim), recheck_response([(1, True, [1])])],
        content=f"{claim}.",
        registry=_BrokenRegistry(),
    )

    assert score is not None and score.hallucination is False


def test_a_failed_recheck_keeps_every_claim_without_an_alert() -> None:
    score, llm, sink = _recheck_case([_flagged(_BACKED), BROKEN_JSON])

    assert score.hallucination_claims == (_BACKED,)
    assert len(llm.calls) == 1 + 3  # 채점 1 + 재확인 1 + 재호출 K(2)
    assert sink.markers == []  # 자문 축 재확인 실패는 경보가 아니다(지목 유지가 안전 방향)


def test_the_recheck_never_touches_the_forward_bleed_flag() -> None:
    store = InMemorySubtitleStore()
    seed_subtitle_fact(store, 42, 7, "미래 사건", line_anchors=(2,))
    axis = FakeEpisodeAxis(aired=[5, 7])
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content=_DELTA_TEXT)])
    llm = FakeLlm(
        [
            score_response(
                confidence=0.9, forward_bleed=True, evidence=[1],
                hallucination=True, hallucination_claims=[_BACKED],
            ),
            recheck_response([(1, True, [1])]),
        ]
    )
    node = _node(store, delta_port, axis, llm, synopsis=_subtitle_episode)

    run_node_units(node, make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    score = store.reliability_score(42, "d1")
    assert score.hallucination is False
    assert score.forward_bleed is True  # 검역 플래그는 그대로


def test_a_synopsis_read_failure_isolates_the_delta_as_scoring_incomplete() -> None:
    # 줄거리는 이제 채점 근거다 — 읽기가 던지면 채점 입력 조립 실패로 채점 미완 격리 행을 남긴다(행이 없으면
    # fold가 무검사로 통과시키고, 줄거리 없이 채점하면 줄거리를 옮긴 서술이 다시 환각·전방 누출로 짚힌다).
    def broken(anime, ordinal):
        raise RuntimeError("synopsis store down")

    score, llm, _sink = _recheck_case([_flagged(_BACKED)], synopsis=broken)

    assert score is not None and score.scoring_incomplete_isolated is True
    assert llm.calls == []
