"""③″ enrich — 수용 조건 5종·자동 promote·자동 반려·사람 큐·T 잠금·명령 소화(규칙분).

대상: `pipeline.subtitle.enrich`. LLM 출력이 사람 없이 delta로 삽입되는 유일 경로 — 5종 전부 통과분만
enriched-auto. ① 실패 = 자동 반려(rejected 직행), 그 외 미통과 = 사람 큐(비차단). 실 LLM 0.
구조화 입력은 자막 전문이 아니라 그 회차 파생 사실 목록(1-기반 번호)이고, ①은 닫힌 목록 번호 대조다.
"""

from __future__ import annotations

from dataclasses import dataclass

import pytest
from llm.prompts_subtitle import SubtitlePromptStore
from observability.trace import MarkerKind
from orchestration.dag import ENRICH
from orchestration.hashing import input_hash, unit_key
from orchestration.job import EpisodeRange
from orchestration.nodes import Unit
from orchestration.store import ReviewCommand
from pipeline.subtitle.enrich import (
    EnrichNode,
    candidate_id_for,
    make_enrich_promote_digester,
    make_enrich_reject_digester,
)
from pipeline.subtitle.ports import ScoringVerdict
from pipeline.subtitle.records import EpisodeDeriveRecord, ReliabilityScore
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.builders import config_snapshot, make_spec
from tests.support.subtitle_support import (
    BROKEN_JSON,
    FakeDeltaPort,
    FakeEpisodeAxis,
    FakeLlm,
    FakeRegistry,
    FixedDeltaScorer,
    PayloadAwareScorer,
    delta_ref,
    enrich_response,
    finding,
    node_context,
    run_node_units,
    score_response,
    seed_subtitle_fact,
    subtitle_config,
)

_PROMPTS = SubtitlePromptStore()
_FACT = "교장이 회의를 소집했다"  # 회차 5의 파생 사실 본문(목록 번호 1)
# 그 사실의 안정 키(회차:배치지문:앵커:본문지문 — 본문 지문이 있어야 같은 줄 유래 사실이 갈린다).
_FACT_KEY = f"5:seed-42-5-5:1:{input_hash(_FACT)[:12]}"
_ENTITY = "42:character:e1"  # 레지스트리 엔티티 id 형식(표면 문자열 금지)


def _setup(*, coverage_gap=True, known_entities=(), scorer=None, seed_fact=True):
    store = InMemorySubtitleStore()
    store.put_reliability_score(
        ReliabilityScore(
            anime_id=42, delta_id="d1", target_kind="delta",
            confidence_score=0.5, coverage_gap=coverage_gap,
        )
    )
    delta_port = FakeDeltaPort([delta_ref("d1", 42, 5, content="gap 원인 delta")])
    axis = FakeEpisodeAxis(aired=[5])
    registry = FakeRegistry(known=known_entities)
    if seed_fact:
        seed_subtitle_fact(store, 42, 5, _FACT, line_anchors=(1,))
    return store, delta_port, axis, registry, scorer or FixedDeltaScorer()


def _node(store, delta_port, axis, registry, scorer, llm, *, cfg=None):
    return EnrichNode(
        store=store, delta_port=delta_port, axis=axis, registry=registry, scorer=scorer,
        llm=llm, prompts=_PROMPTS,
        subtitle_config=cfg or subtitle_config(enrich_repair_k=2),
    )


def test_a_coverage_gap_on_a_subtitle_basis_episode_is_not_enriched_and_is_counted() -> None:
    """자막 원천 회차의 delta는 같은 자막의 줄거리에서 나왔다 — 같은 자막의 파생 사실로 보강·확인하면 자기
    확인이고, 이 경로가 사람 없이 delta를 넣는 유일한 길이다."""
    store, delta_port, axis, registry, scorer = _setup()
    llm = FakeLlm([_cand()])
    node = EnrichNode(
        store=store, delta_port=delta_port, axis=axis, registry=registry, scorer=scorer, llm=llm,
        prompts=_PROMPTS, subtitle_config=subtitle_config(enrich_repair_k=2),
        subtitle_basis=lambda anime: {5},
    )
    job = make_spec(anime_id=42, episode_range=EpisodeRange(start=5, end=5))

    units = node.plan(job, config_snapshot())

    assert units == []
    assert llm.calls == []
    assert node.verdict(job).detail["subtitle_basis_skipped"] == 1


def test_a_coverage_gap_on_a_wiki_basis_episode_is_still_enriched() -> None:
    store, delta_port, axis, registry, scorer = _setup()
    node = EnrichNode(
        store=store, delta_port=delta_port, axis=axis, registry=registry, scorer=scorer,
        llm=FakeLlm([_cand()]), prompts=_PROMPTS, subtitle_config=subtitle_config(enrich_repair_k=2),
        subtitle_basis=lambda anime: {7},
    )
    job = make_spec(anime_id=42, episode_range=EpisodeRange(start=5, end=5))

    assert len(node.plan(job, config_snapshot())) == 1
    assert node.verdict(job).detail["subtitle_basis_skipped"] == 0


def test_a_review_only_job_plans_no_enrichment_and_leaves_the_gap_for_the_next_job() -> None:
    """검수 전용 잡은 보강을 미룬다 — 승격된 새 delta에 임베딩을 못 붙이기 때문이다."""
    store, delta_port, axis, registry, scorer = _setup()
    llm = FakeLlm([_cand()])
    node = EnrichNode(
        store=store, delta_port=delta_port, axis=axis, registry=registry, scorer=scorer,
        llm=llm, prompts=_PROMPTS, subtitle_config=subtitle_config(enrich_repair_k=2),
    )
    job = make_spec(anime_id=42, episode_range=EpisodeRange(start=5, end=5))

    assert node.plan(job, config_snapshot(review_only=True)) == []
    assert store.candidates(42) == []  # 후보도 만들지 않는다
    assert len(node.plan(job, config_snapshot())) == 1  # 기본 잡이 같은 공백을 그대로 이어 받는다


def test_a_work_without_subtitle_basis_episodes_does_not_read_its_deltas_for_the_filter() -> None:
    """자막 사용이 꺼진 작품(자막 원천 회차 0)은 coverage-gap마다 판정을 묻지도, delta 전량을 읽지도
    않는다."""
    store, delta_port, axis, registry, scorer = _setup()
    reads: list[int] = []

    class _CountingDeltas:
        def __getattr__(self, name):
            return getattr(delta_port, name)

        def deltas(self, anime_id):
            reads.append(anime_id)
            return delta_port.deltas(anime_id)

    node = EnrichNode(
        store=store, delta_port=_CountingDeltas(), axis=axis, registry=registry, scorer=scorer,
        llm=FakeLlm([_cand()]), prompts=_PROMPTS, subtitle_config=subtitle_config(enrich_repair_k=2),
        subtitle_basis=lambda anime: frozenset(),
    )
    job = make_spec(anime_id=42, episode_range=EpisodeRange(start=5, end=5))

    assert len(node.plan(job, config_snapshot())) == 1
    assert reads == []
    assert node.verdict(job).detail["subtitle_basis_skipped"] == 0


def _cand(content="Supplement", refs=(_ENTITY,)):
    """유효 사실 참조(번호 1) 보강 후보 응답(공통). `refs`는 entity_refs다."""
    return enrich_response(
        block_type="episode-summary", content=content,
        refs=[1], entity_refs=list(refs),
    )


def _no_refs(content="Supplement"):
    """사실 참조를 하나도 안 낸 응답 — 실측 89건의 형태(반려가 아니라 생성 실패로 갈릴 대상)."""
    return enrich_response(block_type="episode-summary", content=content, refs=[])


def _fail(*names):
    """하네스 fail 판정(findings = 지정 criterion들, 대상 c)."""
    return ScoringVerdict(passed=False, confidence=0.5, findings=tuple(finding(n, "c") for n in names))


def test_enrich_fabricated_fact_ref_auto_rejects_without_human_queue() -> None:
    # — 목록 밖 번호 참조(조작) → 수용 조건 ① 실패 → 자동 반려(rejected 직행, 사람 큐 미적재).
    store, delta_port, axis, registry, scorer = _setup()
    fabricated = enrich_response(block_type="episode-summary", content="Supplement", refs=[9])
    llm = FakeLlm([fabricated])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.state == "rejected"  # 자동 반려
    assert cand.condition_line_cite is False
    assert len(llm.calls) == 1  # ① 실패 즉시 반려(추가 채점 콜 없음)
    assert delta_port.appended == []  # delta 삽입 0
    # 참조를 안 낸 것과 없는 번호를 지어낸 것이 사유에서 갈린다(옛 계약은 한 문장으로 뭉갰다).
    assert "참조 부재" in cand.reject_reason
    assert cand.reject_reason.startswith("수용 조건 ①")


@pytest.mark.parametrize(
    "content",
    [
        "보강 후보: 교장이 회의를 소집한 사실을 추가한다.",
        "Principal (교장) calls a meeting.",
        "校長が会議を招集する。",
    ],
    ids=["korean_memo", "korean_annotation", "japanese_body"],
)
def test_enrich_non_english_body_auto_rejects_before_harness_and_scoring(content) -> None:
    """영어 우선 delta에 실릴 본문이 한국어·일본어면 하네스·채점 콜 없이 자동 반려한다.

    생성기에 출력 언어 지시가 없어 후보 본문이 한국어 작업 메모로 나왔다(로컬 사본 진격거 84·주술 21·
    체인소 20건·운영 체인소 10건 전부, 운영 3건은 일본어 섞임). 하네스·채점은 충실성만 봐 신뢰도 0.9
    넘게 통과했다.
    """
    store, delta_port, axis, registry, scorer = _setup(known_entities=[_ENTITY])
    llm = FakeLlm([_cand(content), score_response(confidence=0.95, forward_bleed=False)])
    node = _node(store, delta_port, axis, registry, scorer, llm)

    run_node_units(node, make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.state == "rejected"
    assert cand.reject_reason == "본문 언어 위반(영어 아닌 본문) — 자동 반려"
    assert len(llm.calls) == 1  # 구조화 1콜뿐 — 하네스 재작성·신뢰도 채점 콜 0
    assert cand.harness_stop_reason is None  # 하네스를 돌지 않았다
    assert delta_port.appended == []


def test_enrich_english_body_with_an_original_script_annotation_is_judged_as_usual() -> None:
    """영어 본문 안의 짧은 원어 병기(가나·한자)는 언어 위반이 아니다.

    본문 대부분이 그 문자일 때만 반려한다.
    """
    store, delta_port, axis, registry, scorer = _setup(known_entities=[_ENTITY])
    llm = FakeLlm(
        [
            _cand("The principal calls a meeting about the Domain Expansion (領域展開)."),
            score_response(confidence=0.9, forward_bleed=False),
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)

    run_node_units(node, make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.state == "auto_promoted"
    assert cand.reject_reason == ""


def test_enrich_skips_llm_when_no_derived_facts() -> None:
    # 보강 근거(파생 사실) 부재 = 후보 미생성·LLM 콜 0 — 근거 없는 호출은 모델이 placeholder 후보를
    # 지어내고(계약 밖 block_type 발명 실측) 수용 조건 ①이 원리적으로 불통과라 콜 자체가 낭비다.
    store, delta_port, axis, registry, scorer = _setup(seed_fact=False)
    llm = FakeLlm([_cand()])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    assert llm.calls == []  # 근거 0 → LLM 콜 0
    assert store.get_candidate(candidate_id_for(42, "d1")) is None  # 후보 미생성(placeholder 차단)
    assert delta_port.appended == []


def test_enrich_zero_fact_marker_cites_the_derive_status_to_split_the_cause() -> None:
    """사실 0건의 원인은 세 갈래다 — 무자막 폴백(자막 확보)·격리(재실행)·ok인데 0건(프롬프트).

    조치가 전부 다른데 한 문장으로 뭉치면 「보강이 전건 안 도는」 상태의 원인이 실측 없이 안
    갈린다. 마커는 derive 기록의 status·fact_count를 인용만 하고 배지·비율을 새로 찍지 않는다
    (산출량 신호는 derive 축 소관 — 같은 원인을 두 번 말하지 않는다).
    """
    for status, expected in (
        ("fallback", "derive fallback"),
        ("isolated", "derive isolated"),
        ("ok", "derive ok"),
    ):
        store, delta_port, axis, registry, scorer = _setup(seed_fact=False)
        store.put_episode_derive(
            EpisodeDeriveRecord(anime_id=42, episode_ordinal=5, status=status, fact_count=0)
        )
        node = _node(store, delta_port, axis, registry, scorer, FakeLlm([]))
        spec = make_spec(episode_range=EpisodeRange(5, 5))

        _r, _v, sink = run_node_units(node, spec, config_snapshot())

        details = [m.detail for m in sink.markers if "보강 근거 부재" in m.detail]
        assert len(details) == 1
        assert expected in details[0]


def test_enrich_preview_only_facts_leave_no_evidence() -> None:
    """예고 구간 사실만 있는 회차 — 보강 근거 0(예고 대사는 정의상 다음 화 내용이라 제외)."""
    store, delta_port, axis, registry, scorer = _setup(seed_fact=False)
    seed_subtitle_fact(store, 42, 5, "다음 화 예고 대사", line_anchors=(9,), is_preview=True)
    llm = FakeLlm([_cand()])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    assert llm.calls == []  # 예고 제외 후 근거 0 → LLM 콜 0
    assert store.get_candidate(candidate_id_for(42, "d1")) is None


def test_enrich_all_five_conditions_pass_auto_promotes() -> None:
    # — 수용 조건 5종 전부 통과 → enriched-auto delta append + provenance.
    store, delta_port, axis, registry, scorer = _setup(known_entities=[_ENTITY])
    llm = FakeLlm(
        [
            enrich_response(block_type="episode-summary", content="Supplement detail",
                            refs=[(1, "회의를 소집")], entity_refs=[_ENTITY]),
            score_response(confidence=0.9, forward_bleed=False),  # ② 0.9≥0.85 · ③ 무플래그
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)  # scorer 기본 pass(④)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.state == "auto_promoted"
    assert all([cand.condition_line_cite, cand.condition_confidence, cand.condition_no_forward_bleed,
                cand.condition_harness, cand.condition_no_new_entity])
    assert cand.delta_payload["fact_refs"] == [_FACT_KEY]  # 참조 사실의 안정 키가 감사로 남는다
    assert len(delta_port.appended) == 1
    assert delta_port.appended[0].delta_id.startswith("enriched:enriched-auto")
    assert delta_port.appended[0].episode_ordinal == 5  # reveal = 출처 회차


class _FailingAppendProbe(FakeDeltaPort):
    """append를 실패시키며 **그 시점의 후보 영속 상태**를 기록하는 포트(선영속 순서 고정용).

    최종 상태만 단정하면 append 선행 + except 안 사후 영속 구현도 통과한다 — 정본이 요구하는 건
    순서라, append 호출 시점에 후보가 이미 저장소에 있었는지를 봐야 한다.
    """

    def __init__(self) -> None:
        super().__init__([delta_ref("d1", 42, 5, content="gap 원인 delta")])
        self.state_at_append = None  # 미영속이면 None(저장 레코드는 가변이라 값으로 스냅샷)

    def bind(self, store) -> _FailingAppendProbe:
        self._store = store
        return self

    def append_enriched_delta(self, *args, **kwargs) -> str:
        stored = self._store.get_candidate(candidate_id_for(42, "d1"))
        self.state_at_append = stored.state if stored is not None else None
        raise RuntimeError("delta 제약 위반")


def test_enrich_append_failure_demotes_candidate_to_human_queue_without_losing_it() -> None:
    # — 5종 전부 통과 후보의 append 실패 → 후보 증발 0 · pending_human 강등 + 마커 · 큐 잔존.
    store, _port, axis, registry, scorer = _setup(known_entities=[_ENTITY])
    delta_port = _FailingAppendProbe().bind(store)
    llm = FakeLlm(
        [
            enrich_response(block_type="episode-summary", content="Supplement detail",
                            refs=[(1, "회의를 소집")], entity_refs=[_ENTITY]),
            score_response(confidence=0.9, forward_bleed=False),
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    results, _verdict, sink = run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    # 선영속 순서 — append를 시도하는 시점에 후보가 이미 저장소에 있었다(판정 대기 상태로).
    assert delta_port.state_at_append == "inert"

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand is not None  # 무상태 유실 0 — 저장소 잔존(선영속)
    assert cand.state == "pending_human"  # append 실패 강등 → 사람 큐
    assert cand.promoted_delta_id is None
    assert delta_port.appended == []  # delta 삽입 0
    # 5종 판정 기록은 보존 — 큐에서 이 경로를 수용 조건 미통과 유입과 구별하는 식별자.
    assert all([cand.condition_line_cite, cand.condition_confidence, cand.condition_no_forward_bleed,
                cand.condition_harness, cand.condition_no_new_entity])
    marks = [m for m in sink.markers if m.kind is MarkerKind.ISOLATION]
    assert len(marks) == 1 and "append 실패" in marks[0].detail  # 관측 마커(경보)
    assert results[0].isolated is False  # 비차단 — 격리로 세지 않는다


def test_enrich_new_entity_needed_goes_to_human_queue_non_blocking() -> None:
    # — 조건 ⑤ 미통과(신규 엔티티 필요) → 자동 삽입 0 · 사람 큐 적재(비차단).
    store, delta_port, axis, registry, scorer = _setup(known_entities=[])  # 레지스트리 비어있음
    llm = FakeLlm(
        [
            enrich_response(block_type="episode-summary", content="Supplement",
                            refs=[(1, "회의를 소집")], entity_refs=["42:character:new-entity"]),
            score_response(confidence=0.9, forward_bleed=False),
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    _r, verdict, _s = run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.state == "pending_human"  # 사람 큐(비차단)
    assert cand.condition_no_new_entity is False
    assert delta_port.appended == []  # 자동 삽입 0
    assert verdict.isolated_count == 0  # enrich 비차단(격리 아님)


def test_enrich_automation_lock_promotes_zero_all_to_human_queue() -> None:
    # — 잠금 기간(T=1.0 통과 불가 상한) → 자동 promote 0 · 전건 사람 큐(고신뢰도여도).
    store, delta_port, axis, registry, scorer = _setup(known_entities=[_ENTITY])
    llm = FakeLlm(
        [
            enrich_response(block_type="episode-summary", content="Supplement",
                            refs=[(1, "회의를 소집")], entity_refs=[_ENTITY]),
            score_response(confidence=1.0, forward_bleed=False),  # 완벽 신뢰도여도
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=1.0))  # 자동화 잠금

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.state == "pending_human"  # 자동 promote 0
    assert cand.condition_confidence is False  # T≥1.0 단락(자동화 잠금)
    assert cand.t_snapshot == 1.0  # 판정 시 T 스냅샷(감사)
    assert delta_port.appended == []


def test_enrich_forward_bleed_candidate_not_auto_promoted() -> None:
    # ③ — forward-bleed 플래그 후보는 자동 아님(검역 = 사람) → 사람 큐.
    store, delta_port, axis, registry, scorer = _setup(known_entities=[_ENTITY])
    llm = FakeLlm(
        [
            enrich_response(block_type="episode-summary", content="Supplement",
                            refs=[(1, "회의를 소집")], entity_refs=[_ENTITY]),
            score_response(confidence=0.95, forward_bleed=True),  # 검역 플래그
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.condition_no_forward_bleed is False
    assert cand.state == "pending_human"


def test_enrich_harness_repair_loop_passes_then_auto_promotes() -> None:
    # ④ 수리 루프 K=2 — 초기 fail → 재작성 후 pass → 조건 ④ 통과(다른 조건 통과 시 auto).
    scorer = FixedDeltaScorer(
        verdicts_by_key={"d1": [_fail("specificity"), ScoringVerdict(passed=True, confidence=0.9)]}
    )
    store, delta_port, axis, registry, _s = _setup(known_entities=[_ENTITY], scorer=scorer)
    # 호출 순서: 구조화 → (하네스 재작성) → 최종 score judge(②③).
    llm = FakeLlm(
        [_cand("Supplement"), _cand("Repair rewrite"), score_response(confidence=0.9, forward_bleed=False)]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.condition_harness is True
    assert cand.harness_stop_reason == "pass"
    assert cand.state == "auto_promoted"


def test_enrich_harness_repair_rescores_rewritten_payload_not_stale() -> None:
    # F2 회귀 방지 — 수리 루프는 재작성된 payload로 재채점해야 pass(stale target이면 영영 pass 못 함).
    scorer = PayloadAwareScorer(pass_marker="RepairDone")
    store, delta_port, axis, registry, _s = _setup(known_entities=[_ENTITY], scorer=scorer)
    # 원본 content엔 마커 없음 → 라운드0 fail → 재작성 content에 마커 → 재구성 target으로 재채점 pass.
    llm = FakeLlm([_cand("Original supplement"), _cand("RepairDone rewrite"), score_response(confidence=0.9)])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.condition_harness is True  # stale target이면 여기서 False가 됨
    assert cand.harness_stop_reason == "pass"
    assert cand.state == "auto_promoted"
    assert any("RepairDone" in c for c in scorer.calls)  # 채점기가 재작성 content를 실제로 봤다


def test_enrich_harness_k_reached_goes_to_human_queue() -> None:
    # ④ 수리 루프 상한 소진(k_reached) → 조건 ④ 미통과 → 사람 큐(비차단).
    scorer = FixedDeltaScorer(
        verdicts_by_key={"d1": [_fail("a", "b", "d"), _fail("a", "b"), _fail("a")]}
    )
    store, delta_port, axis, registry, _s = _setup(known_entities=[_ENTITY], scorer=scorer)
    # 호출 순서: 구조화 → 재작성1 → 재작성2 → 최종 score judge(②③, 하네스 실패해도 5종 기록 위해 채점).
    llm = FakeLlm(
        [_cand("Supplement"), _cand("Rewrite one"), _cand("Rewrite two"), score_response(confidence=0.9)]
    )
    cfg = subtitle_config(enrich_repair_k=2)
    node = _node(store, delta_port, axis, registry, scorer, llm, cfg=cfg)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.condition_harness is False
    assert cand.harness_stop_reason == "k_reached"
    assert cand.state == "pending_human"


def test_enrich_promote_command_appends_manual_delta_with_reveal_k() -> None:
    # — enrich_promote(늦은 promote) → enriched-manual delta append(reveal=k) + 후속 트리거 마커.
    store, delta_port, axis, registry, scorer = _setup()
    llm = FakeLlm([_cand("Supplement"), score_response(confidence=0.5, forward_bleed=False)])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))
    run_node_units(node, spec, config_snapshot(enrich_t=0.85))  # pending_human 후보 생성(신뢰도 미달)
    cid = candidate_id_for(42, "d1")
    assert store.get_candidate(cid).state == "pending_human"

    ctx, sink = node_context(spec, config_snapshot())
    digest = make_enrich_promote_digester(store, delta_port)
    cmd = ReviewCommand(command_id=candidate_id_for(0, "cmd"), anime_id=42,
                        command_type="enrich_promote", target_key={"candidate_id": str(cid)})
    assert digest(cmd, ctx) is True

    cand = store.get_candidate(cid)
    assert cand.state == "manual_promoted"
    assert cand.promoted_delta_id is not None
    assert delta_port.appended[-1].delta_id.startswith("enriched:enriched-manual")
    assert delta_port.appended[-1].episode_ordinal == 5  # reveal = max = 출처 회차 k
    assert any(m.kind is MarkerKind.ISOLATION for m in sink.markers)  # 후속 트리거 마커


def test_enrich_promote_redigest_is_idempotent_no_duplicate_delta() -> None:
    # B — at-least-once 재소화(append 후·마킹 전 크래시) → 상태 가드·dedup로 중복 delta 0.
    store, delta_port, axis, registry, scorer = _setup()
    node = _node(store, delta_port, axis, registry, scorer,
                 FakeLlm([_cand("Supplement"), score_response(confidence=0.5)]))
    spec = make_spec(episode_range=EpisodeRange(5, 5))
    run_node_units(node, spec, config_snapshot(enrich_t=0.85))  # pending_human 생성
    cid = candidate_id_for(42, "d1")

    ctx, _s = node_context(spec, config_snapshot())
    digest = make_enrich_promote_digester(store, delta_port)
    cmd = ReviewCommand(command_id=candidate_id_for(0, "c"), anime_id=42,
                        command_type="enrich_promote", target_key={"candidate_id": str(cid)})
    assert digest(cmd, ctx) is True
    assert digest(cmd, ctx) is True  # 재소화 = 멱등 no-op
    assert len(delta_port.appended) == 1  # 중복 append 0
    assert store.get_candidate(cid).state == "manual_promoted"


def test_enrich_promote_rejected_candidate_is_noop_grounding_guard() -> None:
    # B — 자동 반려(rejected = 그라운딩 가드) 후보는 promote 불가(상태 가드 no-op·delta 0).
    store, delta_port, axis, registry, scorer = _setup()
    fabricated = enrich_response(block_type="episode-summary", content="Supplement", refs=[9])
    node = _node(store, delta_port, axis, registry, scorer, FakeLlm([fabricated]))
    spec = make_spec(episode_range=EpisodeRange(5, 5))
    run_node_units(node, spec, config_snapshot())
    cid = candidate_id_for(42, "d1")
    assert store.get_candidate(cid).state == "rejected"

    ctx, _s = node_context(spec, config_snapshot())
    digest = make_enrich_promote_digester(store, delta_port)
    cmd = ReviewCommand(command_id=candidate_id_for(0, "c"), anime_id=42,
                        command_type="enrich_promote", target_key={"candidate_id": str(cid)})
    assert digest(cmd, ctx) is True  # 멱등 no-op
    assert delta_port.appended == []  # rejected 후보 삽입 0(그라운딩 가드 우회 차단)
    assert store.get_candidate(cid).state == "rejected"  # 상태 불변


def test_enrich_reject_command_transitions_to_rejected_for_label_harvest() -> None:
    # 사람 기각(enrich_reject) → rejected 전이 + 신뢰도 축 부정 라벨(T 단계적 개방 근거).
    store, delta_port, axis, registry, scorer = _setup()
    llm = FakeLlm([_cand("Supplement"), score_response(confidence=0.5, forward_bleed=False)])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))
    run_node_units(node, spec, config_snapshot(enrich_t=0.85))
    cid = candidate_id_for(42, "d1")

    ctx, _s = node_context(spec, config_snapshot())
    digest = make_enrich_reject_digester(store)
    cmd = ReviewCommand(command_id=candidate_id_for(0, "cmd2"), anime_id=42,
                        command_type="enrich_reject", target_key={"candidate_id": str(cid)})
    assert digest(cmd, ctx) is True
    assert store.get_candidate(cid).state == "rejected"


def test_enrich_idempotent_recompute_does_not_duplicate_candidate() -> None:
    #(enrich 축) — 결정적 후보 id로 재판정 = 후보 중복 0(멱등).
    store, delta_port, axis, registry, scorer = _setup(known_entities=[_ENTITY])
    resp = [_cand("Supplement"), score_response(confidence=0.9, forward_bleed=False)]
    node = _node(store, delta_port, axis, registry, scorer, FakeLlm(resp))
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))
    unit = next(iter(node.plan(spec, config_snapshot())))
    assert node.exists(unit) is True  # 러너 2단 스킵 조건(재판정 0)
    assert len(store.candidates(42)) == 1  # 후보 중복 없음


# ── 참조 필수화 — 미산출은 반려가 아니라 생성 실패 ────────────────────
def test_enrich_response_without_fact_refs_is_a_generation_failure_not_a_rejection() -> None:
    """실측 89건의 형태 — 참조가 하나도 없는 응답. 조작 반려와 같은 칸에 넣지 않는다."""
    store, delta_port, axis, registry, scorer = _setup()
    llm = FakeLlm([_no_refs()])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.state == "inert"  # 반려도 사람 큐도 아니다 — 판정 대기
    assert cand.reject_reason.startswith("생성 실패")
    assert "사실 참조 부재" in cand.reject_reason
    assert cand.line_anchors == ()
    assert delta_port.appended == []
    # 결정적 재호출을 실제로 돌린다(최초 1콜 + K회) — 채점 콜은 없다.
    assert len(llm.calls) == 3


def test_enrich_generation_failure_stays_a_retry_target_on_the_next_run() -> None:
    """생성 실패를 rejected로 박으면 재판정 스킵에 걸려 영영 다시 시도되지 않는다."""
    store, delta_port, axis, registry, scorer = _setup()
    node = _node(store, delta_port, axis, registry, scorer, FakeLlm([_no_refs()]))
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    unit = next(iter(node.plan(spec, config_snapshot())))
    assert node.exists(unit) is False  # 다음 실행이 이 단위를 다시 집는다


def test_enrich_broken_json_is_a_generation_failure_named_apart_from_ref_absence() -> None:
    # 조치는 같은 재호출이라도 사유는 갈라 적는다 — 프롬프트를 고칠 문제인지 채널이 깨진 문제인지가 갈린다.
    store, delta_port, axis, registry, scorer = _setup()
    node = _node(store, delta_port, axis, registry, scorer, FakeLlm([BROKEN_JSON]))
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.state == "inert"
    assert "파싱 불가" in cand.reject_reason
    assert "사실 참조 부재" not in cand.reject_reason


def test_enrich_retry_recovers_when_a_later_call_produces_refs() -> None:
    # 모델의 일시적 미산출은 재호출로 흡수한다 — 한 번 걸렀다고 후보를 버리지 않는다.
    store, delta_port, axis, registry, scorer = _setup(known_entities=[_ENTITY])
    llm = FakeLlm([_no_refs(), _cand("Supplement"), score_response(confidence=0.9, forward_bleed=False)])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.state == "auto_promoted"  # 재호출 산출로 판정이 정상 진행
    assert cand.line_anchors == (1,)


def test_enrich_repair_that_loses_its_refs_keeps_the_previous_candidate() -> None:
    """수리 재작성이 참조 없이 돌아와도 후보를 파괴하지 않는다(수리 시도가 반려 사유가 되지 않게)."""
    scorer = FixedDeltaScorer(
        verdicts_by_key={"d1": [_fail("specificity"), ScoringVerdict(passed=True, confidence=0.9)]}
    )
    store, delta_port, axis, registry, _s = _setup(known_entities=[_ENTITY], scorer=scorer)
    # 구조화(정상) → 재작성(참조 부재 · 재호출 K회까지 동일) → 최종 채점.
    llm = FakeLlm([_cand("Supplement"), _no_refs(), _no_refs(), _no_refs(), score_response(confidence=0.9)])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.condition_line_cite is True  # 직전 참조가 살아 있다
    assert cand.line_anchors == (1,)
    assert cand.delta_payload["content"] == "Supplement"  # 못 쓸 재작성으로 payload를 갈아끼우지 않는다
    assert cand.delta_payload["fact_refs"] == [_FACT_KEY]  # 감사 기록도 직전분 유지


# ── 닫힌 목록 참조 검증(이 수술의 본체) ────────────────────────────────
_JA_FACT = "海賊王ゴールド・ロジャーの名前が語られる"


def _ja_setup(*, known_entities=()):
    """파생 사실 일본어 · 보강 본문 영어 — 실측 실행의 언어 축을 그대로 옮긴 배치."""
    parts = _setup(known_entities=known_entities, seed_fact=False)
    seed_subtitle_fact(parts[0], 42, 5, _JA_FACT, line_anchors=(1,))
    return parts


def test_enrich_english_claim_on_a_japanese_fact_passes_without_translation_matching() -> None:
    """언어 축이 갈리면 서술 보조 대조를 걸지 않는다 — 닫힌 목록 번호 대조만으로 ①이 성립한다.

    옛 발췌 계약이 풀던 문제(교차언어 그라운딩)를 참조 계약은 구조적으로 우회한다 — 사실은 이미
    derive에서 그라운딩 증서를 받았고, 보강은 그 목록의 번호만 인용한다.
    """
    store, delta_port, axis, registry, scorer = _ja_setup(known_entities=[_ENTITY])
    llm = FakeLlm(
        [
            enrich_response(
                block_type="episode-summary",
                content="The name of the Pirate King Gold Roger is spoken.",
                refs=[(1, "Gold Roger is named in this line.")],
                entity_refs=[_ENTITY],
            ),
            score_response(confidence=0.9, forward_bleed=False),
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.condition_line_cite is True
    assert cand.line_anchors == (1,)
    assert cand.state == "auto_promoted"
    assert len(delta_port.appended) == 1


def test_enrich_same_script_claim_mismatch_is_rejected() -> None:
    # 같은 문자 계열 서술이 참조 사실과 겹치지 않으면 여전히 반려다 — 언어 축을 우회한 것이지
    # 그라운딩을 푼 것이 아니다(아무 번호나 대고 무관한 주장을 다는 통로 차단).
    store, delta_port, axis, registry, scorer = _setup()
    llm = FakeLlm(
        [
            enrich_response(
                block_type="episode-summary", content="A dragon appears.",
                refs=[(1, "용이 도시를 불태웠다")],  # 사실: 교장이 회의를 소집했다
            )
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.state == "rejected"
    assert "서술 불일치" in cand.reject_reason
    assert cand.line_anchors == (1,)  # 참조는 목록 안이었다 — 앵커 공백과 구별된다


def test_enrich_same_script_claim_that_matches_passes_the_auxiliary_check() -> None:
    # 같은 문자 계열이면 토큰 겹침 보조 대조가 걸리고, 부합하면 통과한다.
    store, delta_port, axis, registry, scorer = _setup()
    llm = FakeLlm(
        [
            enrich_response(block_type="episode-summary", content="Meeting called",
                            refs=[(1, "교장이 회의를 소집")]),
            score_response(confidence=0.5, forward_bleed=False),
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    assert store.get_candidate(candidate_id_for(42, "d1")).condition_line_cite is True


def test_enrich_reject_reason_carries_the_defect_tally() -> None:
    """사유가 하나뿐이면 「전건 반려」가 정상 동작과 구별되지 않는다 — 무엇이 몇 건인지가 남는다."""
    store, delta_port, axis, registry, scorer = _setup()
    llm = FakeLlm(
        [
            enrich_response(
                block_type="episode-summary", content="Mixed.",
                refs=[9, (1, "용이 도시를 불태웠다")],  # 목록 밖 1 + 같은 계열 서술 불일치 1
            )
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert "참조 2건" in cand.reject_reason
    for defect in ("fact_absent 1", "claim_mismatch 1"):
        assert defect in cand.reject_reason
    # 대표 사유는 고정 severity 순 — 같은 입력이면 같은 문면이 저장된다(사유별 집계가 성립).
    assert cand.reject_reason.startswith("수용 조건 ① 참조 부재")


# ── entity_refs 형식(수용 조건 ⑤가 형식 때문에 상시 실패하지 않게) ─────
def test_enrich_surface_string_entity_ref_fails_condition_five_as_a_format_violation() -> None:
    """실측 형태 — 모델이 'Koby'·'ナミ' 같은 표면 문자열을 낸다. 조건은 떨어지되 사유가 갈린다."""
    store, delta_port, axis, registry, scorer = _setup(known_entities=[_ENTITY])
    llm = FakeLlm(
        [_cand("Supplement", refs=(_ENTITY, "Koby", "ナミ")), score_response(confidence=0.9)]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.condition_no_new_entity is False  # 형식 위반분을 조용히 버리지 않는다
    assert cand.state == "pending_human"
    assert delta_port.appended == []
    # ⑤ 미통과가 「진짜 신규 엔티티」가 아니라 「참조 표기 형식」 때문임이 판정 detail에서 갈린다.
    assert node.verdict(spec).detail["entity_ref_format_violations"] == 1


def test_enrich_well_formed_registered_entity_refs_pass_condition_five() -> None:
    store, delta_port, axis, registry, scorer = _setup(
        known_entities=[_ENTITY, "42:setting:grand-line", "42:character:iso:0123456789ab"]
    )
    llm = FakeLlm(
        [
            _cand("Supplement", refs=(_ENTITY, "42:setting:grand-line", "42:character:iso:0123456789ab")),
            score_response(confidence=0.9, forward_bleed=False),
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.condition_no_new_entity is True
    assert cand.state == "auto_promoted"


def test_enrich_empty_entity_refs_fail_condition_five_instead_of_exploding_at_append() -> None:
    """: 참조 0개 후보는 ⑤에서 정직하게 탈락한다 — 공진리 통과 금지.

    참조 없는 후보는 fold 키를 세울 수 없어 승격이 원리적으로 불가한데, 종전엔 `all([])`이 참이
    되어 5종 전부 통과인 채 append에서 터지고 사람 큐로 강등됐다(실측 159건 전량 — 큐에서 append
    실패 유입과 구별되지 않는 위장).
    """
    store, delta_port, axis, registry, scorer = _setup(known_entities=[_ENTITY])
    llm = FakeLlm([_cand("Supplement", refs=()), score_response(confidence=0.9, forward_bleed=False)])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.condition_no_new_entity is False  # 빈 참조는 공진리 통과가 아니다
    assert cand.state == "pending_human"
    assert delta_port.appended == []  # append 시도 자체가 없다(FoldKeyUnresolved 도달 불가)


def test_enrich_prompt_carries_the_fact_list_and_registry_listing() -> None:
    """: 구조화·수리 프롬프트에 번호 붙은 파생 사실 목록과 (id — 표시명) 참조 어휘가 실린다.

    목록 없이 id 형식만 강제하면 모델의 유일한 순응 답이 빈 배열이다(실측: 후보 165건 전량 참조
    0개 → 자동 승격 0). 주입은 구조화와 수리 재작성이 같은 목록을 받는다.
    """
    store, delta_port, axis, registry, scorer = _setup(known_entities=[_ENTITY])
    llm = FakeLlm([_cand(), score_response(confidence=0.9, forward_bleed=False)])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    _model, _system, user = llm.calls[0]
    assert "[회차 파생 사실 — 번호]" in user
    assert f"1: [사건] {_FACT}" in user  # 인용 가능한 번호가 실렸다
    assert "[레지스트리 엔티티]" in user
    assert _ENTITY in user  # 모델이 고를 실제 id가 문면에 있다


def test_entity_ref_pattern_accepts_every_registry_entity_kind() -> None:
    """스키마 정규식과 레지스트리 종류 어휘의 드리프트 차단(둘이 갈리면 ⑤가 상시 실패한다)."""
    from pipeline.extract.vocab import EntityKind
    from pipeline.subtitle.enrich import split_entity_refs

    refs = [f"21:{kind.value}:some-slug" for kind in EntityKind]
    well_formed, malformed = split_entity_refs(refs)
    assert malformed == ()
    assert len(well_formed) == len(refs)


# ── 반려율 관측(전건 반려가 정상처럼 보이던 관측 불능) ────────────────
def test_enrich_verdict_reports_the_outcome_split_and_flags_a_high_reject_ratio() -> None:
    store, delta_port, axis, registry, scorer = _setup()
    llm = FakeLlm([enrich_response(block_type="episode-summary", content="Supplement", refs=[9])])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    detail = node.verdict(spec).detail
    assert (detail["rejected"], detail["generation_failed"]) == (1, 0)
    assert detail["reject_ratio"] == 1.0
    assert detail["reject_ratio_alert"] is True  # 「전건 반려」가 숫자로 드러난다


def test_enrich_verdict_keeps_generation_failures_out_of_the_reject_ratio() -> None:
    """생성 실패분은 아직 판정을 안 받았다 — 반려율에 섞으면 실제 반려 강도가 흔들린다."""
    store, delta_port, axis, registry, scorer = _setup()
    node = _node(store, delta_port, axis, registry, scorer, FakeLlm([_no_refs()]))
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    detail = node.verdict(spec).detail
    assert (detail["generation_failed"], detail["rejected"]) == (1, 0)
    assert detail["reject_ratio"] == 0.0
    assert detail["reject_ratio_alert"] is False


def _multi_gap_setup(count: int):
    """coverage-gap delta를 여러 건 세운 배치(반려율은 여러 건이 있어야 의미를 가진다)."""
    store = InMemorySubtitleStore()
    refs = []
    for i in range(count):
        did = f"d{i}"
        store.put_reliability_score(
            ReliabilityScore(
                anime_id=42, delta_id=did, target_kind="delta",
                confidence_score=0.5, coverage_gap=True,
            )
        )
        refs.append(delta_ref(did, 42, 5, content="gap 원인 delta"))
    seed_subtitle_fact(store, 42, 5, _JA_FACT, line_anchors=(1,))
    return store, FakeDeltaPort(refs), FakeEpisodeAxis(aired=[5]), FakeRegistry()


def test_enrich_alerts_once_when_the_reject_ratio_crosses_the_alert_line() -> None:
    """전건 반려가 경보 없이 지나가던 지점 — 실행당 한 번 경보로 드러난다(후보마다가 아니라)."""
    store, delta_port, axis, registry = _multi_gap_setup(4)
    bad = enrich_response(block_type="episode-summary", content="Supplement", refs=[9])
    node = _node(store, delta_port, axis, registry, FixedDeltaScorer(), FakeLlm([bad]))
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    _r, _v, sink = run_node_units(node, spec, config_snapshot())

    alerts = [m for m in sink.markers if "반려율" in m.detail]
    assert len(alerts) == 1  # 후보 4건이 전부 반려돼도 경보는 한 번
    assert "반려 4/판정 4" in alerts[0].detail
    assert node.verdict(spec).detail["reject_ratio"] == 1.0


def test_enrich_does_not_alert_when_candidates_are_being_accepted() -> None:
    # 반려 자체는 정상 동작일 수 있다 — 경보선 아래에서는 조용해야 채널이 잡음으로 덮이지 않는다.
    store, delta_port, axis, registry = _multi_gap_setup(4)
    good = enrich_response(
        block_type="episode-summary", content="The Pirate King is named.",
        refs=[(1, "Gold Roger is named.")],
    )
    llm = FakeLlm([good, score_response(confidence=0.5, forward_bleed=False)] * 4)
    node = _node(store, delta_port, axis, registry, FixedDeltaScorer(), llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    _r, _v, sink = run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    assert [m for m in sink.markers if "반려율" in m.detail] == []
    detail = node.verdict(spec).detail
    assert (detail["rejected"], detail["pending_human"]) == (0, 4)


# ── 실측 반려 89건의 재판정(픽스처 왕복 — 실 LLM 재실행 없이) ─────────
def test_live_refless_rejections_become_retryable_generation_failures() -> None:
    """실측 89건은 전부 `line_anchors={}`(근거 미산출)였다 — 새 계약에서 반려가 아니라 재호출 대상.

    옛 계약에서 이 89건은 '수용 조건 ① 라인 인용 조작/불일치'로 rejected 직행했고, 그래서 ⓐ 사람
    promote가 막히고 ⓑ 재판정 스킵에 걸려 영영 다시 시도되지 않았다. 둘 다 원인이 조작이 아니라
    미산출인데 조작으로 처리한 결과다.
    """
    store, delta_port, axis, registry = _multi_gap_setup(3)
    node = _node(store, delta_port, axis, registry, FixedDeltaScorer(), FakeLlm([_no_refs()]))
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    cands = store.candidates(42)
    assert len(cands) == 3
    assert {c.state for c in cands} == {"inert"}  # 옛 계약이라면 전건 'rejected'
    assert all(c.reject_reason.startswith("생성 실패") for c in cands)
    assert all(node.exists(u) is False for u in node.plan(spec, config_snapshot()))
    detail = node.verdict(spec).detail
    assert (detail["generation_failed"], detail["rejected"]) == (3, 0)


def test_live_english_boost_on_japanese_facts_splits_grounded_from_fabricated() -> None:
    """실측 실행의 언어 축(사실 일본어 · 보강 영어)에서 정당 반려와 통과가 갈린다.

    같은 배치에서 ⓐ 목록 안 번호를 참조한 후보는 판정을 받고 ⓑ 목록 밖 번호를 지어낸 후보만
    반려된다 — 옛 계약은 ⓐ·ⓑ를 같은 사유로 전건 반려해 채널을 무산출로 만들었다.
    """
    store, delta_port, axis, registry = _multi_gap_setup(2)
    grounded = enrich_response(
        block_type="episode-summary",
        content="The name of the Pirate King Gold Roger is spoken.",
        refs=[(1, "Gold Roger is named in this line.")],
        entity_refs=["42:character:gold-roger"],
    )
    fabricated = enrich_response(
        block_type="episode-summary", content="Luffy eats a Devil Fruit.",
        refs=[7],
    )
    llm = FakeLlm([grounded, score_response(confidence=0.9, forward_bleed=False), fabricated])
    node = _node(store, delta_port, axis, registry, FixedDeltaScorer(), llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    states = {c.state for c in store.candidates(42)}
    assert states == {"pending_human", "rejected"}  # 전건 반려가 아니다
    passed = next(c for c in store.candidates(42) if c.state == "pending_human")
    assert passed.condition_line_cite is True  # 교차언어에서 ①이 성립한다
    assert passed.line_anchors == (1,)
    rejected = next(c for c in store.candidates(42) if c.state == "rejected")
    assert "참조 부재" in rejected.reject_reason  # 반려는 조작에만 남는다


def test_live_pending_candidate_surface_entity_refs_are_now_a_named_format_failure() -> None:
    """실측 `pending_human` 1건의 entity_refs는 ['Koby','Alvida Pirates','Marines'] 표면 문자열이었다.

    레지스트리 조회는 엔티티 id를 기대하므로 이 후보의 ⑤는 내용과 무관하게 실패했는데, 그 사실이
    저장값 어디에도 남지 않아 「신규 엔티티가 필요한 보강」과 구별되지 않았다.
    """
    store, delta_port, axis, registry, scorer = _ja_setup()
    llm = FakeLlm(
        [
            enrich_response(
                block_type="episode-summary", content="Koby is introduced.",
                refs=[(1, "The Pirate King is named.")],
                entity_refs=["Koby", "Alvida Pirates", "Marines"],
            ),
            score_response(confidence=0.9, forward_bleed=False),
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    cand = store.get_candidate(candidate_id_for(42, "d1"))
    assert cand.state == "pending_human"
    assert cand.condition_line_cite is True  # ①은 통과(실측도 그랬다)
    assert cand.condition_no_new_entity is False
    assert node.verdict(spec).detail["entity_ref_format_violations"] == 1


# ── 옛 후보 행 정리(본문 해시가 키에 들어가며 생긴 축) ────────────────
def _stale_candidate(store, delta_id: str, *, state: str) -> None:
    from pipeline.subtitle.records import EnrichmentCandidate

    store.put_candidate(
        EnrichmentCandidate(
            candidate_id=candidate_id_for(42, delta_id),
            anime_id=42,
            episode_ordinal=5,
            block_type="episode-summary",
            delta_payload={"block_type": "episode-summary", "content": "옛 본문"},
            state=state,
        )
    )


def _plan_only(store):
    """계획만 돌린다 — 정리는 계획 시점 동작이라 단위 실행 없이 관측한다."""
    _s, delta_port, axis, registry, scorer = _setup()
    node = _node(store, delta_port, axis, registry, scorer, FakeLlm([]))
    node.plan(make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())
    return node


def test_enrich_plan_drops_machine_judged_candidates_of_vanished_deltas() -> None:
    """재추출로 delta 키가 갈리면 옛 후보가 남는다 — 사람 손이 닿지 않은 행만 거둔다."""
    store = InMemorySubtitleStore()
    store.put_reliability_score(
        ReliabilityScore(anime_id=42, delta_id="d1", target_kind="delta", confidence_score=0.5)
    )
    _stale_candidate(store, "d1:old-body", state="inert")
    _stale_candidate(store, "d1:older-body", state="rejected")

    _plan_only(store)

    assert store.candidates(42) == []


def test_enrich_plan_keeps_human_queued_and_promoted_candidates() -> None:
    """사람 큐 대기분은 어드민 명령이 그 id로 찾아오고, 승격분은 삽입된 delta의 감사 기록이다."""
    store = InMemorySubtitleStore()
    store.put_reliability_score(
        ReliabilityScore(anime_id=42, delta_id="d1", target_kind="delta", confidence_score=0.5)
    )
    _stale_candidate(store, "d1:queued", state="pending_human")
    _stale_candidate(store, "d1:promoted", state="manual_promoted")
    _stale_candidate(store, "d1:auto", state="auto_promoted")

    _plan_only(store)

    assert len(store.candidates(42)) == 3


def test_enrich_plan_keeps_candidates_of_deltas_that_are_still_scored() -> None:
    store = InMemorySubtitleStore()
    store.put_reliability_score(
        ReliabilityScore(anime_id=42, delta_id="d1:live", target_kind="delta", confidence_score=0.5)
    )
    _stale_candidate(store, "d1:live", state="inert")

    _plan_only(store)

    assert [c.candidate_id for c in store.candidates(42)] == [candidate_id_for(42, "d1:live")]


def test_enrich_plan_prunes_nothing_when_the_score_table_is_empty() -> None:
    """채점 행 0은 "상류가 아직 비었다"와 구분되지 않는다 — 그 오판으로 후보를 지우지 않는다."""
    store = InMemorySubtitleStore()
    _stale_candidate(store, "d1:old-body", state="inert")

    node = _plan_only(store)

    assert len(store.candidates(42)) == 1
    assert node.verdict(make_spec(episode_range=EpisodeRange(5, 5))).detail["pruned_candidates"] == 0


def test_enrich_verdict_reports_the_pruned_candidate_count() -> None:
    """삭제 건수는 판정 detail로 단계 상태에 남는다(조용한 삭제 금지)."""
    store = InMemorySubtitleStore()
    store.put_reliability_score(
        ReliabilityScore(anime_id=42, delta_id="d1", target_kind="delta", confidence_score=0.5)
    )
    _stale_candidate(store, "d1:old-body", state="inert")

    node = _plan_only(store)

    detail = node.verdict(make_spec(episode_range=EpisodeRange(5, 5))).detail
    assert (detail["pruned_candidates"], detail["candidates"]) == (1, 0)


# ── 관측 축 — 자막 원문이 보강 콜에 애초에 실리지 않는다 ─────────────
def test_enrich_call_carries_derived_facts_only_and_traces_without_masking() -> None:
    """보강 콜의 발신 프롬프트에 자막 원문이 애초에 없다 — 마스킹이 필요 없는 이유의 회귀 방지.

    입력이 파생 사실 목록(저장 가능한 값)이라 트레이스에 그대로 남아도 원문 비저장 규율과
    무저촉이다. 이 테스트가 뒤집히면(원문이 실리기 시작하면) 마스킹 없는 현 상태가 즉시 유출이
    되므로, 전환의 전제를 여기서 못 박는다.
    """
    from llm.observation import CollectingLlmObserver

    observer = CollectingLlmObserver()
    store, delta_port, axis, registry, scorer = _setup(known_entities=(_ENTITY,))
    llm = FakeLlm([_cand()], observer=observer)
    node = _node(store, delta_port, axis, registry, scorer, llm)

    run_node_units(node, make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    sent_user = llm.calls[0][2]
    assert "[회차 파생 사실 — 번호]" in sent_user  # 입력 = 사실 목록
    assert _FACT in sent_user  # 사실 본문은 실린다(저장 가능한 파생분)
    structure_call = next(c for c in observer.calls if c.purpose == "enrich:structure")
    assert structure_call.redacted_blocks == 0  # 가릴 자막 구간 자체가 없다
    assert _FACT in structure_call.user_body  # 트레이스에 사실 본문 그대로 — 규율 무저촉


def test_enrich_repair_call_reuses_the_same_fact_numbering() -> None:
    """수리 재작성은 (가)에서 만든 번호 블록을 그대로 재사용한다 — 번호 우주가 흔들리면 수리
    응답의 참조가 첫 응답과 다른 사실을 가리킨다."""
    from llm.observation import CollectingLlmObserver

    observer = CollectingLlmObserver()
    store, delta_port, axis, registry, _ = _setup(known_entities=(_ENTITY,))
    scorer = PayloadAwareScorer(pass_marker="Repaired")
    llm = FakeLlm([_cand(), _cand(content="Repaired")], observer=observer)
    node = _node(store, delta_port, axis, registry, scorer, llm)

    run_node_units(node, make_spec(episode_range=EpisodeRange(5, 5)), config_snapshot())

    restructure = [c for c in observer.calls if c.purpose == "enrich:restructure"]
    assert restructure  # 수리 재작성이 실제로 돌았다
    first_block = llm.calls[0][2].split("\n\n[")[0]  # [회차 파생 사실 — 번호] 섹션
    assert all(call.user_body.startswith(first_block) for call in restructure)
    assert all(call.redacted_blocks == 0 for call in restructure)


# ── 사실 목록·앵커 승계(닫힌 목록 계약의 세부) ────────────────────────
def test_enrich_line_anchors_are_the_union_of_referenced_fact_anchors() -> None:
    """후보 앵커 = 참조 사실들의 line_anchors 합집합(정렬·중복 제거) — 계약 뷰의 「자막 줄 번호」
    의미가 불변이라 어드민 소스 확인 경로가 그대로 산다."""
    store, delta_port, axis, registry, scorer = _setup(seed_fact=False)
    seed_subtitle_fact(store, 42, 5, "첫 사실", line_anchors=(2, 4))
    seed_subtitle_fact(store, 42, 5, "둘째 사실", line_anchors=(4, 7))
    llm = FakeLlm(
        [
            enrich_response(block_type="episode-summary", content="Supplement", refs=[1, 2]),
            score_response(confidence=0.5, forward_bleed=False),
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    assert store.get_candidate(candidate_id_for(42, "d1")).line_anchors == (2, 4, 7)


def test_enrich_candidate_scoring_union_excludes_preview_facts() -> None:
    """후보 채점 union의 「이번 회차 자막 근거」에 예고 사실이 실리지 않는다 — 구조화 입력에서
    닫은 다음 화 근거 통로가 채점 입력(②③ 심판)에서 다시 열리면 안 된다."""
    store, delta_port, axis, registry, scorer = _setup(known_entities=[_ENTITY])
    seed_subtitle_fact(store, 42, 5, "다음 화 예고 내용", line_anchors=(9,), is_preview=True)
    llm = FakeLlm([_cand("Supplement"), score_response(confidence=0.9, forward_bleed=False)])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    scoring_user = llm.calls[1][2]  # 두 번째 콜 = 후보 채점(enrich:score)
    assert f"[자막] {_FACT}" in scoring_user
    assert "다음 화 예고 내용" not in scoring_user


def test_enrich_fact_numbering_follows_anchor_order_not_store_order() -> None:
    """번호는 코드의 전순서(첫 앵커 기준)다 — 저장소 어댑터 순서에 위임하면 운영과 테스트가 같은
    데이터에 다른 번호를 본다."""
    store, delta_port, axis, registry, scorer = _setup(seed_fact=False)
    seed_subtitle_fact(store, 42, 5, "나중 줄의 사실", line_anchors=(8,))  # 삽입은 먼저
    seed_subtitle_fact(store, 42, 5, "이른 줄의 사실", line_anchors=(2,))  # 삽입은 나중
    llm = FakeLlm([_no_refs()])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    user = llm.calls[0][2]
    assert "1: [사건] 이른 줄의 사실" in user  # 앵커 순 — 삽입 순이 아니다
    assert "2: [사건] 나중 줄의 사실" in user


def test_enrich_harness_target_carries_the_resolvable_universe_from_the_listing() -> None:
    """하네스 채점 target에 해소 우주(resolvable_refs)가 프롬프트 참조 어휘와 같은 목록에서
    파생돼 실린다 — 목록 밖(등재됐지만 reveal이 미래인) id를 실은 후보만 자기완결성에 걸린다
    (조기 누설 방향 차단). payload가 아니라 target top-level이다(봉투는 닫힌 키 집합).

    수리 루프를 강제로 한 바퀴 돌려 **재채점 호출도 같은 우주를 받는지**까지 잠근다 — 첫 채점만
    보면 수리 재채점 쪽 인자를 되돌려도 스위트가 초록이다(반증 확인).
    """

    class _RecordingScorer:
        def __init__(self) -> None:
            self.targets: list[dict] = []

        def score(self, *, layer, mode, target, context):
            self.targets.append(target)
            if len(self.targets) == 1:  # 라운드0 fail → 수리 재작성 → 재채점 경로 강제
                return ScoringVerdict(
                    passed=False, confidence=0.5,
                    findings=(finding("specificity", "c"),),
                )
            return ScoringVerdict(passed=True, confidence=0.9)

    scorer = _RecordingScorer()
    store, delta_port, axis, registry, _s = _setup(known_entities=[_ENTITY], scorer=scorer)
    llm = FakeLlm(
        [_cand("Supplement"), _cand("Repair rewrite"), score_response(confidence=0.9, forward_bleed=False)]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    assert len(scorer.targets) >= 2  # 라운드0 채점 + 수리 후 재채점
    assert all(t["resolvable_refs"] == [_ENTITY] for t in scorer.targets)
    assert all("resolvable_refs" not in t["payload"] for t in scorer.targets)  # 봉투 무오염


def test_enrich_harness_target_matches_only_well_formed_refs_against_the_universe() -> None:
    """대조 축(entity_refs)에는 형식 적합 참조만 싣는다 — 표면 문자열(형식 위반)은 ⑤의 소관이라,
    여기서도 잡으면 같은 원인이 두 조건을 동시에 꺼 큐의 원인 진단이 흐려지고 수리 루프가 고칠 수
    없는 지적으로 라운드를 태운다(반증 확인 — 이중 처벌 차단)."""

    class _RecordingScorer:
        def __init__(self) -> None:
            self.targets: list[dict] = []

        def score(self, *, layer, mode, target, context):
            self.targets.append(target)
            return ScoringVerdict(passed=True, confidence=0.9)

    scorer = _RecordingScorer()
    store, delta_port, axis, registry, _s = _setup(known_entities=[_ENTITY], scorer=scorer)
    llm = FakeLlm(
        [
            _cand("Supplement", refs=(_ENTITY, "Koby", "ナミ")),  # 표면 문자열 혼입(실측 형태)
            score_response(confidence=0.9),
        ]
    )
    node = _node(store, delta_port, axis, registry, scorer, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot(enrich_t=0.85))

    assert scorer.targets
    assert all(t["entity_refs"] == [_ENTITY] for t in scorer.targets)  # 형식 위반은 대조 밖
    # payload 자체는 원형 유지 — ⑤가 형식 위반을 자기 사유로 잡는 재료다.
    assert scorer.targets[0]["payload"]["entity_refs"] == [_ENTITY, "Koby", "ナミ"]


# ── 안전 사유로 멈춘 대기 후보의 재판정 ──────────────────────────────
@dataclass
class _SafetyAwareScorer(FixedDeltaScorer):
    """안전 재검사 표면을 가진 채점기 대역 — `clears`가 그 답(None = union 미장착)."""

    clears: bool | None = None

    def safety_verdict(self, *, target, context):
        return self.clears


def _unsafe_pending(store, *, stop_reason: str = "round0_unsafe", fact_refs=None) -> None:
    from pipeline.subtitle.fact_refs import eligible_facts, fact_key
    from pipeline.subtitle.records import EnrichmentCandidate

    if fact_refs is None:
        fact_refs = [fact_key(f) for f in eligible_facts(store.active_facts(42, 5))]
    store.put_candidate(
        EnrichmentCandidate(
            candidate_id=candidate_id_for(42, "d1"),
            anime_id=42,
            episode_ordinal=5,
            block_type="episode-summary",
            delta_payload={
                "block_type": "episode-summary",
                "content": "Body.",
                "entity_refs": [_ENTITY],
                "fact_refs": list(fact_refs),
            },
            state="pending_human",
            harness_stop_reason=stop_reason,
            condition_harness=False,
        )
    )


def _d1_unit():
    return Unit(
        node=ENRICH,
        key=unit_key(ENRICH, "candidate", anime=42, delta="d1"),
        coords={"anime": 42, "delta": "d1"},
    )


def test_unsafe_pending_candidate_is_replanned_only_when_the_union_now_clears_it() -> None:
    """실측(진격거 38~94): 이번 잡이 민팅한 인물을 참조한 후보 90건이 정책 행 부재로 첫 판정에서
    멈췄고, 대기 상태가 재실행 스킵에 걸려 그 뒤 어느 잡도 다시 보지 않았다. 지금 union으로 안전한
    것만 산출물이 아닌 것으로 본다 — 진짜 미래 참조는 그대로 대기(매 잡 같은 실패를 되풀이하지 않는다)."""
    store, delta_port, axis, registry, _scorer = _setup()
    _unsafe_pending(store)
    cleared = _node(store, delta_port, axis, registry, _SafetyAwareScorer(clears=True), FakeLlm([]))
    assert cleared.exists(_d1_unit()) is False  # 재판정 대상
    blocked = _node(store, delta_port, axis, registry, _SafetyAwareScorer(clears=False), FakeLlm([]))
    assert blocked.exists(_d1_unit()) is True
    unarmed = _node(store, delta_port, axis, registry, FixedDeltaScorer(), FakeLlm([]))
    assert unarmed.exists(_d1_unit()) is True  # 안전 축 없는 채점기 — 종전 동작
    # 심판이 실제로 판정한 대기 후보(no_progress 등)는 재판정 대상이 아니다.
    _unsafe_pending(store, stop_reason="no_progress")
    assert cleared.exists(_d1_unit()) is True
    # 재파생으로 사실 세대가 갈려 저장 근거를 다시 댈 수 없으면 대기로 둔다(매 잡 재계획 방지).
    _unsafe_pending(store, fact_refs=["gone:fact"])
    assert cleared.exists(_d1_unit()) is True
    # 다시 도는 후보는 산출물이 있는 것이다 — 러너가 드리프트 경보를 띄우지 않는다.
    assert cleared.artifact_missing(_d1_unit()) is False


def test_rejudge_keeps_the_stored_payload_and_makes_no_structure_call() -> None:
    """재판정은 저장된 후보를 그대로 다시 판정한다 — 어드민이 본 내용 위에서 결정이 소화되게(새 생성 0).

    조건을 전부 통과해도 자동 승격하지 않는다. 사람 큐에 앉은 후보라, 같은 창에 어드민이 눌러 둔
    기각이 상태 가드에서 조용한 무동작이 되면 기각한 내용이 delta 사슬에 남는다."""
    store, delta_port, axis, registry, _scorer = _setup(known_entities=[_ENTITY])
    _unsafe_pending(store)
    llm = FakeLlm([score_response(confidence=0.95)])  # 판정의 신뢰도 채점 1콜뿐 — 구조화 응답 없음
    node = _node(store, delta_port, axis, registry, _SafetyAwareScorer(clears=True), llm)
    ctx, _sink = node_context(make_spec(anime_id=42), config_snapshot(enrich_t=0.85))
    node.run(_d1_unit(), ctx)
    after = store.get_candidate(candidate_id_for(42, "d1"))
    assert after.delta_payload["content"] == "Body."
    assert after.harness_stop_reason == "pass"
    assert after.state == "pending_human"
    assert delta_port.appended == []
    assert len(llm.calls) == 1  # 채점만 — 구조화(재생성) 콜 0
    assert node.exists(_d1_unit()) is True  # 판정이 채워졌으니 다음 잡은 다시 보지 않는다

    # 대기 중이던 어드민 기각은 그대로 소화된다.
    reject = ReviewCommand(
        command_id=candidate_id_for(0, "cmd"), anime_id=42, command_type="enrich_reject",
        target_key={"candidate_id": str(candidate_id_for(42, "d1"))},
    )
    make_enrich_reject_digester(store)(reject, ctx)
    assert store.get_candidate(candidate_id_for(42, "d1")).state == "rejected"


def test_rejudge_does_not_repair_a_failing_stored_payload() -> None:
    """심판이 저장 payload를 불합격시켜도 재작성하지 않는다 — 수리본이 저장되면 대기 중인 승격 명령(후보
    id만 싣는다)이 어드민이 본 적 없는 내용 위에서 소화된다. 지적과 상한 소진 사유만 남기고 사람 큐에 둔다."""
    store, delta_port, axis, registry, _scorer = _setup(known_entities=[_ENTITY])
    _unsafe_pending(store)
    scorer = _SafetyAwareScorer(clears=True, verdicts_by_key={"d1": [_fail("specificity")]})
    llm = FakeLlm([score_response(confidence=0.5)])
    node = _node(store, delta_port, axis, registry, scorer, llm)
    ctx, _sink = node_context(make_spec(anime_id=42), config_snapshot(enrich_t=0.85))
    node.run(_d1_unit(), ctx)
    after = store.get_candidate(candidate_id_for(42, "d1"))
    assert after.delta_payload["content"] == "Body."
    assert after.state == "pending_human"
    assert after.harness_stop_reason == "k_reached"
    assert [f.criterion for f in after.harness_findings] == ["specificity"]
    assert len(scorer.calls) == 1  # 채점 한 번 — 수리 라운드 없음
    assert len(llm.calls) == 1  # 신뢰도 채점뿐 — 재작성 콜 0

    promote = ReviewCommand(
        command_id=candidate_id_for(0, "cmd"), anime_id=42, command_type="enrich_promote",
        target_key={"candidate_id": str(candidate_id_for(42, "d1"))},
    )
    make_enrich_promote_digester(store, delta_port)(promote, ctx)
    assert [d.content for d in delta_port.appended] == ["Body."]
