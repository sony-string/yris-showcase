"""②′ subtitle_derive — 산출량 신호·부재 확정·격리·버퍼·그라운딩·마스킹.

대상: `pipeline.subtitle.derive`. structured output·CoT 라인 인용·K회 재호출·격리 경로·회차 코드
스탬프·원문 비저장. 실 LLM 0(FakeLlm 고정 응답).
"""

from __future__ import annotations

import re
from dataclasses import dataclass

import pytest
from adapters.subs import SubsSourceError
from llm.openai_schema import to_strict_schema
from llm.prompts_subtitle import DERIVE_SCHEMA, KOREAN_PROSE_PATTERN, SubtitlePromptStore
from observability.trace import MarkerKind
from orchestration.job import EpisodeRange
from pipeline.subtitle.derive import SubtitleDeriveNode, recall_signal, spoken_in
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.builders import config_snapshot, make_spec
from tests.support.subtitle_support import (
    BROKEN_JSON,
    FakeEpisodeAxis,
    FakeLlm,
    FakeNameSurfaces,
    FakeSubtitleSource,
    confirm_absence,
    derive_response,
    dialogue_rows,
    run_node_units,
    subtitle_config,
    subtitle_doc,
    timed_rows,
)

_PROMPTS = SubtitlePromptStore()


def _node(store, source, axis, llm, *, cfg=None, names=None):
    return SubtitleDeriveNode(
        store=store,
        adapter=source,
        axis=axis,
        llm=llm,
        prompts=_PROMPTS,
        subtitle_config=cfg or subtitle_config(derive_retry_k=2, buffer_k=2),
        names=names,
    )


def test_derive_grounded_facts_persist_with_code_stamped_ordinal() -> None:
    # subtitle_fact 회차·max_episode_touched 값은 코드 스탬프(LLM 출력 회차 미사용).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[5])
    doc = subtitle_doc(["교장이 회의를 소집했다", "미나가 검을 뽑았다"], track="sdh")
    source = FakeSubtitleSource(docs={5: doc})
    llm = FakeLlm(
        [
            derive_response(
                [
                    ("event", "교장이 회의 소집", [(1, "교장이 회의를 소집했다")]),
                    ("event", "미나 검 뽑음", [(2, "미나가 검을 뽑았다")]),
                ]
            )
        ]
    )
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(5, 5))

    run_node_units(node, spec, config_snapshot())

    facts = store.active_facts(spec.anime_id, 5)
    assert len(facts) == 2
    assert all(f.episode_ordinal == 5 for f in facts)  # 코드 스탬프
    assert all(f.max_episode_touched == 5 for f in facts)
    assert facts[0].line_anchors  # 줄 번호 앵커(원문 비저장 무저촉)
    assert facts[0].track == "sdh"  # 트랙 provenance


def test_derive_ungrounded_fact_is_isolated_keeping_grounded_ones() -> None:
    # 사전지식 유도(입력에 없는 라인) = 그 사실만 드롭(부분 오염, 나머지 유지).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["교장이 회의를 소집했다"], track="plain")
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm(
        [
            derive_response(
                [
                    ("event", "교장 회의", [(1, "교장이 회의를 소집했다")]),  # 그라운딩
                    ("death", "유명 캐릭터 사망", [(9, "입력에 없는 라인")]),  # 사전지식 — 드롭
                ]
            )
        ]
    )
    node = _node(store, source, axis, llm, cfg=subtitle_config(derive_retry_k=1))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    run_node_units(node, spec, config_snapshot())

    facts = store.active_facts(spec.anime_id, 1)
    assert [f.content for f in facts] == ["교장 회의"]  # 사전지식 사실 격리(promote 유입 0)


def test_derive_keeps_a_korean_fact_whose_quote_copies_the_japanese_line() -> None:
    """운영 모양 — 일본어 자막·한국어 서술·원문 그대로의 인용. 서술은 대조 대상이 아니다.

    실측 재발 방지: 인용에 한국어 번역이 붙던 동안 모델 사실이 전량(315/315) 인용 검증에서 떨어졌다.
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["今日から調査兵団に入る", "巨人が壁を壊した"], track="cc")
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm(
        [
            derive_response(
                [
                    ("event", "주인공이 오늘부터 조사병단에 들어간다", [(1, "今日から調査兵団に入る")]),
                    ("event", "거인이 벽을 부순다", [(2, "거인이 벽을 부쉈다")]),  # 번역 인용 — 드롭
                ]
            )
        ]
    )
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    run_node_units(node, spec, config_snapshot())

    facts = store.active_facts(spec.anime_id, 1)
    assert [f.content for f in facts] == ["주인공이 오늘부터 조사병단에 들어간다"]
    assert facts[0].line_anchors == (1,)


def test_derive_records_model_fact_count_drops_and_drop_reasons() -> None:
    """모델이 낸 사실 수·적재 전 탈락 수·사유가 기록 행과 진단에 남는다.

    이 기록이 없던 동안 인용 검증이 모델 사실을 전량 버려도 「산출량 부족」 신호로만 보였다 — 모델이 덜
    뽑은 것과 검증이 다 버린 것이 갈리지 않았다.
    """
    import json

    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["今日から調査兵団に入る", "巨人が壁を壊した"], track="cc")
    source = FakeSubtitleSource(docs={1: doc})
    raw = json.dumps(
        {
            "reasoning": "근거",
            "facts": [
                {"citations": [{"line": 1, "quote": "今日から調査兵団に入る"}], "fact_type": "event",
                 "content": "조사병단 입단"},
                # 번역 인용
                {"citations": [{"line": 2, "quote": "거인이 벽을 부쉈다"}], "fact_type": "event",
                 "content": "벽 붕괴"},
                # 없는 줄
                {"citations": [{"line": 9, "quote": "巨人"}], "fact_type": "death", "content": "사망"},
                # 형식 깨짐(어휘 밖 유형)
                {"citations": [{"line": 1, "quote": "今日から"}], "fact_type": "rumor", "content": "x"},
            ],
        }
    )
    node = _node(store, source, axis, FakeLlm([raw]))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    results, _, sink = run_node_units(node, spec, config_snapshot())

    rec = store.episode_derive(spec.anime_id, 1)
    assert (rec.model_fact_count, rec.dropped_fact_count) == (4, 3)
    assert rec.drop_reasons == (("line_missing", 1), ("malformed", 1), ("quote_mismatch", 1))
    assert rec.fact_count == 1
    detail = results[0].detail
    assert (detail["model_facts"], detail["dropped_facts"]) == (4, 3)
    assert detail["drop_reasons"] == {"line_missing": 1, "malformed": 1, "quote_mismatch": 1}
    assert not any("전량" in m.detail for m in sink.markers)  # 일부는 적재됐다


def test_derive_marks_an_episode_whose_model_facts_were_all_dropped() -> None:
    # 모델은 냈는데 적재 0 — 계약 어긋남 신호라 흔적을 남긴다(사유 이름·건수만, 원문 없음).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["今日から調査兵団に入る", "巨人が壁を壊した"], track="cc")
    source = FakeSubtitleSource(docs={1: doc})
    translated = derive_response(
        [
            ("event", "조사병단 입단", [(1, "오늘부터 조사병단에 들어간다")]),
            ("event", "벽 붕괴", [(2, "거인이 벽을 부쉈다")]),
        ]
    )
    node = _node(store, source, axis, FakeLlm([translated]))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    _results, verdict, sink = run_node_units(node, spec, config_snapshot())

    rec = store.episode_derive(spec.anime_id, 1)
    assert (rec.status, rec.model_fact_count, rec.dropped_fact_count) == ("ok", 2, 2)
    assert rec.drop_reasons == (("quote_mismatch", 2),)
    (marker,) = [m for m in sink.markers if "전량" in m.detail]
    assert marker.kind is MarkerKind.ISOLATION
    assert "quote_mismatch 2" in marker.detail
    assert "調査兵団" not in marker.detail
    assert verdict.isolated_count == 0  # 격리가 아니다 — 회차는 정상 기록이다


def test_a_take_whose_facts_copy_the_dialogue_counts_as_barren_for_the_recall_retry() -> None:
    # 재추출의 판 비교는 저장 단계와 같은 술어다 — 저장에서 떨어질 사실이 많은 판이 이기면 안 된다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    lines = ["今日から調査兵団に入るんだ", "巨人が壁を壊したんだよ"]
    source = FakeSubtitleSource(docs={1: subtitle_doc(lines, track="cc")})
    copied = derive_response(
        [("event", f"「{line}」", [(n, line)]) for n, line in enumerate(lines, start=1)]
    )
    clean = derive_response([("event", "조사병단 입단", [(1, lines[0])])])
    llm = FakeLlm([copied, clean])
    cfg = subtitle_config(recall_signal_ratio=0.5, derive_recall_retry_k=1)
    node = _node(store, source, axis, llm, cfg=cfg)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    run_node_units(node, spec, config_snapshot())

    assert len(llm.calls) == 2  # 첫 판의 적재될 사실은 0건 — 미달로 다시 뽑았다
    assert [f.content for f in store.active_facts(spec.anime_id, 1)] == ["조사병단 입단"]


def test_derive_never_persists_citation_quotes() -> None:
    """인용 원문(quote)은 자막 원문 그 자체라 대조에만 쓰고 버린다 — 사실 레코드에 자리가 없고, 저장된 어떤
    값에도 실리지 않는다(사실 필드·파생 기록·마커·진단)."""
    from dataclasses import asdict, fields

    from pipeline.subtitle.records import SubtitleFact

    assert not {f.name for f in fields(SubtitleFact)} & {"quote", "quotes", "citations"}
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    quote = "調査兵団に入るんだ"
    doc = subtitle_doc([f"（エレン）今日から{quote}", "風が強い"], track="cc")
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm([derive_response([("event", "에렌이 조사병단에 들어간다", [(1, quote)])])])
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    results, _, sink = run_node_units(node, spec, config_snapshot())

    facts = store.active_facts(spec.anime_id, 1)
    assert [f.content for f in facts] == ["에렌이 조사병단에 들어간다"]
    stored = [repr(asdict(f)) for f in facts]
    stored.append(repr(asdict(store.episode_derive(spec.anime_id, 1))))
    stored += [m.detail for m in sink.markers]
    stored.append(repr(results[0].detail))
    assert all(quote not in text for text in stored)


def test_derive_drop_counts_stay_unmeasured_on_fallback_and_isolated_episodes() -> None:
    # 모델 응답을 채택하지 않은 회차는 잰 적이 없다 — 0으로 적으면 「모델이 0건을 냈다」와 같아진다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2])
    source = FakeSubtitleSource(docs={2: subtitle_doc(["교장이 회의를 소집했다"])})
    node = _node(store, source, axis, FakeLlm([BROKEN_JSON]), cfg=subtitle_config(buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(1, 2))
    confirm_absence(store, spec.anime_id, 1)

    run_node_units(node, spec, config_snapshot())

    fallback, isolated = store.episode_derive(spec.anime_id, 1), store.episode_derive(spec.anime_id, 2)
    assert (fallback.status, isolated.status) == ("fallback", "isolated")
    for rec in (fallback, isolated):
        assert (rec.model_fact_count, rec.dropped_fact_count, rec.drop_reasons) == (None, None, None)


# ── 산출량 참고 신호(비차단) ──────────────────────────────────────────
def test_recall_signal_is_relative_to_subtitle_volume() -> None:
    """같은 산출 개수라도 자막이 길면 부족이고 짧으면 정상이다 — 절대 개수는 회차 길이를 못 나눈다."""
    long_episode = recall_signal(fact_count=5, dialogue_lines=400, floor_ratio=0.02)
    short_episode = recall_signal(fact_count=5, dialogue_lines=40, floor_ratio=0.02)
    assert long_episode.below_floor is True
    assert short_episode.below_floor is False
    assert abs(long_episode.ratio - 0.0125) < 1e-9


def test_recall_signal_undefined_for_empty_subtitle() -> None:
    # 줄 수 0이면 비율이 정의되지 않는다 — 판정하지 않는다(빈 자막은 부재·소스 실패 축이 잡는다).
    signal = recall_signal(fact_count=0, dialogue_lines=0, floor_ratio=0.5)
    assert signal.ratio is None
    assert signal.below_floor is False


def test_derive_underproduction_signals_without_discarding_facts() -> None:
    """산출량이 적어도 인용 검증을 통과한 사실은 그대로 쓰인다 — 신호만 남고 잡은 계속 간다.

    종전에는 하한 미달이 강등이라 그 회차 사실을 통째로 비활성화했다. 적게 나온 이유가 모델의
    과소추출인지 자막이 원래 짧은 것인지 결과만으로 갈리지 않는데, 갈리지도 않는 판정으로 개별
    신뢰할 수 있는 근거까지 버린 셈이었다.
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["교장이 회의를 소집했다", "미나가 등장했다", "폭풍이 몰아쳤다"], track="plain")
    source = FakeSubtitleSource(docs={1: doc})
    under = derive_response([("event", "회의 소집", [(1, "교장이 회의를 소집했다")])])
    llm = FakeLlm([under])
    node = _node(store, source, axis, llm, cfg=subtitle_config(recall_signal_ratio=0.5))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    rec = store.episode_derive(spec.anime_id, 1)
    assert rec.status == "ok"  # 강등 없음
    assert rec.recall_signal is True
    assert rec.dialogue_line_count == 3
    assert abs(rec.recall_ratio - 1 / 3) < 1e-9
    assert rec.recall_signal_ratio == 0.5  # 판정 시 기준(감사)
    assert rec.marker  # 참고 신호 문면(조용한 통과 0)
    assert [f.content for f in store.active_facts(spec.anime_id, 1)] == ["회의 소집"]  # 사실 유지
    assert verdict.isolated_count == 0  # 차단 전환 비율에 들어가지 않는다
    assert verdict.detail["recall_signals"] == 1
    # 재현율 강화 재호출은 설정이 켤 때만 붙는다(기본·운영 0) — 파싱 실패 재호출 K(2)를 빌려 쓰지 않는다.
    assert len(llm.calls) == 1


def test_a_worse_retry_never_replaces_the_first_take() -> None:
    """재호출이 더 적게 나오면 첫 판을 지킨다 — 그러지 않으면 고치려던 손실이 재호출 안에서 재발한다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["교장이 회의를 소집했다", "미나가 등장했다", "폭풍이 몰아쳤다"], track="plain")
    source = FakeSubtitleSource(docs={1: doc})
    first = derive_response([("event", "회의 소집", [(1, "교장이 회의를 소집했다")])])
    emptier = derive_response([])
    llm = FakeLlm([first, emptier, emptier])
    cfg = subtitle_config(recall_signal_ratio=0.5, derive_recall_retry_k=2)
    node = _node(store, source, axis, llm, cfg=cfg)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    run_node_units(node, spec, config_snapshot())

    assert [f.content for f in store.active_facts(spec.anime_id, 1)] == ["회의 소집"]
    assert store.episode_derive(spec.anime_id, 1).recall_signal is True  # 신호는 그대로 남는다
    assert len(llm.calls) == 3  # 켜 둔 횟수만큼 다시 뽑았다
    assert store.episode_derive(spec.anime_id, 1).retry_count == 2


def test_recall_retries_and_parse_failure_retries_are_separate_budgets() -> None:
    """파싱 실패 재호출 K와 산출량 미달 재호출은 따로다 — 운영은 앞쪽만 켠다(형식 실패 대비 K=2, 미달 0)."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["교장이 회의를 소집했다", "미나가 등장했다", "폭풍이 몰아쳤다"], track="plain")
    source = FakeSubtitleSource(docs={1: doc})
    barren = derive_response([("event", "회의 소집", [(1, "교장이 회의를 소집했다")])])
    llm = FakeLlm([BROKEN_JSON, barren, barren])
    cfg = subtitle_config(recall_signal_ratio=0.5, derive_retry_k=2, derive_recall_retry_k=0)
    node = _node(store, source, axis, llm, cfg=cfg)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    run_node_units(node, spec, config_snapshot())

    rec = store.episode_derive(spec.anime_id, 1)
    assert len(llm.calls) == 2  # 파싱 실패 1회 재호출 뒤 미달이어도 더 부르지 않는다
    assert (rec.status, rec.retry_count, rec.recall_signal) == ("ok", 1, True)


def test_a_sufficient_first_take_is_not_retried() -> None:
    """기준을 넘는 회차는 종전대로 1콜이다 — 재호출은 미달일 때만 붙는 비용이다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["교장이 회의를 소집했다", "미나가 등장했다"], track="plain")
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm(
        [
            derive_response(
                [
                    ("event", "회의 소집", [(1, "교장이 회의를 소집했다")]),
                    ("event", "미나 등장", [(2, "미나가 등장했다")]),
                ]
            )
        ]
    )
    node = _node(store, source, axis, llm, cfg=subtitle_config(recall_signal_ratio=0.5))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    run_node_units(node, spec, config_snapshot())

    assert len(llm.calls) == 1


def test_derive_sufficient_production_raises_no_signal() -> None:
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["교장이 회의를 소집했다", "미나가 등장했다", "폭풍이 몰아쳤다"], track="plain")
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm(
        [
            derive_response(
                [
                    ("event", "회의 소집", [(1, "교장이 회의를 소집했다")]),
                    ("event", "미나 등장", [(2, "미나가 등장했다")]),
                ]
            )
        ]
    )
    node = _node(store, source, axis, llm, cfg=subtitle_config(recall_signal_ratio=0.5))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    run_node_units(node, spec, config_snapshot())

    rec = store.episode_derive(spec.anime_id, 1)
    assert rec.recall_signal is False
    assert rec.marker == ""


def test_derive_signal_does_not_flip_a_small_job_into_a_block() -> None:
    """증분 2회차 잡에서 신호 1건이 곧 잡 정지가 되던 경로의 폐지 — 격리율은 실행 실패만 센다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2])
    docs = {
        1: subtitle_doc(["교장이 회의를 소집했다", "미나가 등장했다", "폭풍이 몰아쳤다"], track="plain"),
        2: subtitle_doc(["항구에 배가 닿았다", "선장이 명령했다", "돛이 올라갔다"], track="plain"),
    }
    source = FakeSubtitleSource(docs=docs)
    llm = FakeLlm(
        [
            derive_response(
                [
                    ("event", "회의 소집", [(1, "교장이 회의를 소집했다")]),
                    ("event", "미나 등장", [(2, "미나가 등장했다")]),
                ]
            ),  # 2/3 ≥ 0.5 → 신호 없음
            derive_response([("event", "입항", [(1, "항구에 배가 닿았다")])]),  # 1/3 < 0.5 → 신호
        ]
    )
    node = _node(store, source, axis, llm, cfg=subtitle_config(recall_signal_ratio=0.5, buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(1, 2))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.isolation_denominator == 2
    assert verdict.isolated_count == 0  # 신호는 격리가 아니다
    assert verdict.isolation_ratio == 0.0
    assert store.episode_derive(spec.anime_id, 1).recall_signal is False
    assert store.episode_derive(spec.anime_id, 2).recall_signal is True


# ── 자막 부재(어드민 확정 전제) ───────────────────────────────────────
def test_derive_falls_back_only_after_absence_is_confirmed() -> None:
    # 부재 확정을 거친 회차만 위키-only로 진행한다 + 폴백 마커 + 이름 sentinel.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    source = FakeSubtitleSource(docs={})  # 자막 부재
    llm = FakeLlm([derive_response([])])
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(1, 1))
    confirm_absence(store, spec.anime_id, 1)

    _results, verdict, sink = run_node_units(node, spec, config_snapshot())

    rec = store.episode_derive(spec.anime_id, 1)
    assert rec.status == "fallback"
    assert rec.is_fallback is True
    assert rec.sentinel_names_masked is True
    assert rec.marker  # 폴백 마커(검역 예외)
    assert verdict.isolated_count == 0  # 사람이 승인한 정상 경로 — 격리 아님
    assert len(llm.calls) == 0  # 무자막이면 LLM 호출 0
    assert any(m.kind is MarkerKind.ISOLATION for m in sink.markers)


def test_derive_unconfirmed_absence_isolates_instead_of_silent_fallback() -> None:
    """확정 없는 무자막은 조용히 폴백하지 않는다 — 무자막 생성은 사람이 승인한 뒤에만 일어난다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    source = FakeSubtitleSource(docs={})
    llm = FakeLlm([derive_response([])])
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    rec = store.episode_derive(spec.anime_id, 1)
    assert rec.status == "isolated"
    assert rec.is_fallback is False
    assert verdict.isolated_count == 1


def test_derive_buffer_absence_needs_no_confirmation() -> None:
    # 버퍼는 검역 증거 공급용이라 확보 실패가 정상 범위다 — 확인 없이 진행하고 격리로 세지 않는다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2])
    source = FakeSubtitleSource(docs={1: subtitle_doc(["a", "b"], track="plain")})
    llm = FakeLlm([derive_response([("event", "x", [(1, "a")]), ("event", "y", [(2, "b")])])])
    node = _node(store, source, axis, llm, cfg=subtitle_config(buffer_k=1))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    buffer_rec = store.episode_derive(spec.anime_id, 2)
    assert buffer_rec.status == "fallback"
    assert buffer_rec.is_buffer is True
    assert verdict.isolated_count == 0
    assert verdict.isolation_denominator == 1  # 버퍼는 모수 밖


# ── 실행 실패 축 ──────────────────────────────────────────────────────
def test_derive_total_failure_isolates_after_k_retries() -> None:
    # 전체 실패(연속 파싱 깨짐) = K회 재호출 후 그 회차 격리 + 마커 + 경보(빈-성공 0).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["교장이 회의를 소집했다"], track="plain")
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm([BROKEN_JSON])  # 매 호출 파싱 깨짐
    node = _node(store, source, axis, llm, cfg=subtitle_config(derive_retry_k=2))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    _results, verdict, sink = run_node_units(node, spec, config_snapshot())

    rec = store.episode_derive(spec.anime_id, 1)
    assert rec.status == "isolated"
    assert rec.isolated is True
    assert rec.marker
    assert verdict.isolated_count == 1
    assert len(llm.calls) == 3  # 1 + K(2)
    assert any(m.kind is MarkerKind.ISOLATION for m in sink.markers)


def test_derive_transport_failure_isolates_after_k_retries() -> None:
    """전송 실패도 파생 실패다 — 예외가 흐르면 이 회차 기록이 안 남아 종료 모수에서 사라진다.

    채점 쪽에서 이미 닫은 fail-open(전송 실패 통과)이 파생에는 남아 있었다 — 같은 규율로 K 재호출
    후 「전체 실패」 격리."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["교장이 회의를 소집했다"], track="plain")
    source = FakeSubtitleSource(docs={1: doc})

    class _Dying:
        def __init__(self) -> None:
            self.calls = 0

        def complete_structured(self, *, model, system, user, schema, purpose=""):
            self.calls += 1
            msg = "connection closed"
            raise TimeoutError(msg)

    llm = _Dying()
    node = _node(store, source, axis, llm, cfg=subtitle_config(derive_retry_k=2))

    _results, verdict, _sink = run_node_units(
        node, make_spec(episode_range=EpisodeRange(1, 1)), config_snapshot()
    )

    rec = store.episode_derive(42, 1)
    assert rec.status == "isolated" and rec.isolated is True
    assert verdict.isolated_count == 1
    assert llm.calls == 3  # 1 + K(2) — 파싱 실패와 같은 재호출 예산


def test_derive_source_error_is_recorded_not_swallowed() -> None:
    """자막 조회 실패가 기록 없이 예외로만 빠지면 그 회차가 종료 판정 모수에서 통째로 사라진다.

    자막이 있는데 못 받은 회차와 자막이 없는 회차는 다른 사실이다 — 전자는 실행 실패라 격리로 세고,
    후자는 사람 확인을 거친다. 예외를 흘려보내면 둘 다 아무 흔적 없이 지나간다.
    """

    class _FailingSource:
        def list_mappings(self, anime_id: int):
            return []

        def fetch_subtitle(self, anime_id: int, episode_ordinal: int):
            raise SubsSourceError("모사 소스 에러")

    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    node = _node(store, _FailingSource(), axis, FakeLlm([derive_response([])]))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    _results, verdict, sink = run_node_units(node, spec, config_snapshot())

    rec = store.episode_derive(spec.anime_id, 1)
    assert rec.status == "isolated"
    assert rec.is_fallback is False  # 무자막 폴백과 섞지 않는다
    assert verdict.isolated_count == 1
    assert any(m.kind is MarkerKind.ISOLATION for m in sink.markers)


def test_derive_isolation_denominator_excludes_buffer() -> None:
    # 격리율 모수 = 생성 구간 회차만(버퍼 제외). verdict 격리율이 그 비율.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2, 3, 4])  # gen 1~2, buffer 3~4
    docs = {
        1: subtitle_doc(["교장이 회의를 소집했다", "미나가 등장했다"], track="plain"),
        2: subtitle_doc(["폭풍이 몰아쳤다"], track="plain"),
        3: subtitle_doc(["미래 사건 갑", "미래 사건 을"], track="plain"),
        4: subtitle_doc(["미래 사건 병", "미래 사건 정"], track="plain"),
    }
    source = FakeSubtitleSource(docs=docs)
    ok1 = derive_response(
        [
            ("event", "회의 소집", [(1, "교장이 회의를 소집했다")]),
            ("event", "미나 등장", [(2, "미나가 등장했다")]),
        ]
    )
    ok3 = derive_response(
        [("event", "미래 갑", [(1, "미래 사건 갑")]), ("event", "미래 을", [(2, "미래 사건 을")])]
    )
    ok4 = derive_response(
        [("event", "미래 병", [(1, "미래 사건 병")]), ("event", "미래 정", [(2, "미래 사건 정")])]
    )
    # 호출 순서: 1(ok)·2(파싱 깨짐 1+2K → 격리)·3버퍼·4버퍼.
    llm = FakeLlm([ok1, BROKEN_JSON, BROKEN_JSON, BROKEN_JSON, ok3, ok4])
    node = _node(store, source, axis, llm, cfg=subtitle_config(derive_retry_k=2, buffer_k=2))
    spec = make_spec(episode_range=EpisodeRange(1, 2))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    assert verdict.isolation_denominator == 2  # 생성 구간 1~2만(버퍼 3~4 제외)
    assert verdict.isolated_count == 1  # 회차 2 격리
    assert abs(verdict.isolation_ratio - 0.5) < 1e-9


def test_derive_buffer_absent_frontier_plans_no_buffer_units() -> None:
    # 구간 끝 ≥ 최대 방영 통산화(진짜 프런티어) = 버퍼 대상 부재(정합적 공백, 마커 0).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2])  # max=2, gen 1~2 → 버퍼 없음
    source = FakeSubtitleSource(docs={1: subtitle_doc(["a", "b"]), 2: subtitle_doc(["c", "d"])})
    llm = FakeLlm([derive_response([("event", "x", [(1, "a")]), ("event", "y", [(2, "b")])])])
    node = _node(store, source, axis, llm, cfg=subtitle_config(buffer_k=2))
    spec = make_spec(episode_range=EpisodeRange(1, 2))

    units = list(node.plan(spec, config_snapshot()))
    assert all(not u.coords.get("buffer") for u in units)  # 버퍼 단위 0(정합적 공백)


def test_derive_buffer_success_supplies_future_evidence() -> None:
    # 버퍼 성공 = 미래 회차 사실 공급(forward-bleed 증거원). facts_after가 반환.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2, 3])  # gen 1, buffer 2~3
    docs = {
        1: subtitle_doc(["a"], track="plain"),
        2: subtitle_doc(["미래 사건 b"], track="plain"),
        3: subtitle_doc(["미래 사건 c"], track="plain"),
    }
    source = FakeSubtitleSource(docs=docs)
    llm = FakeLlm(
        [
            derive_response([("event", "현재", [(1, "a")])]),
            derive_response([("event", "미래사건", [(1, "미래 사건 b")])]),
            derive_response([("event", "미래사건2", [(1, "미래 사건 c")])]),
        ]
    )
    node = _node(store, source, axis, llm, cfg=subtitle_config(buffer_k=2))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    run_node_units(node, spec, config_snapshot())

    future = store.facts_after(spec.anime_id, 1)  # 회차 1 초과 = 버퍼 2·3 사실
    assert {f.episode_ordinal for f in future} == {2, 3}  # 미래 증거 공급


def test_derive_buffer_episode_carries_no_recall_signal() -> None:
    # 버퍼는 증거 공급용 1콜이라 산출량 판정 대상이 아니다(참고 배지가 붙으면 표면이 시끄러워진다).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2])
    docs = {
        1: subtitle_doc(["교장이 회의를 소집했다", "미나가 등장했다"], track="plain"),
        2: subtitle_doc(["항구에 배가 닿았다", "선장이 명령했다", "돛이 올라갔다"], track="plain"),
    }
    source = FakeSubtitleSource(docs=docs)
    llm = FakeLlm(
        [
            derive_response(
                [
                    ("event", "회의 소집", [(1, "교장이 회의를 소집했다")]),
                    ("event", "미나 등장", [(2, "미나가 등장했다")]),
                ]
            ),
            derive_response([("event", "입항", [(1, "항구에 배가 닿았다")])]),  # 1/3 < 0.5
        ]
    )
    node = _node(store, source, axis, llm, cfg=subtitle_config(recall_signal_ratio=0.5, buffer_k=1))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    run_node_units(node, spec, config_snapshot())

    assert store.episode_derive(spec.anime_id, 2).recall_signal is False


def test_derive_original_subtitle_text_not_persisted() -> None:
    # 자막 원문은 테이블·마커에 영속 0(파생 사실·줄 번호 앵커만).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    secret = "비밀요원 카이토가 정체를 드러냈다"
    doc = subtitle_doc([secret], track="plain")
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm([derive_response([("name_reveal", "카이토 정체 노출", [(1, "카이토가 정체를")])])])
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    _results, _verdict, sink = run_node_units(node, spec, config_snapshot())

    # 저장된 사실 내용·마커 어디에도 원문 verbatim 부재.
    rec = store.episode_derive(spec.anime_id, 1)
    stored_strings = [f.content for f in store.active_facts(spec.anime_id, 1)]
    stored_strings += [rec.marker if rec else ""]
    stored_strings += [m.detail for m in sink.markers]
    assert all(secret not in s for s in stored_strings)
    # 줄 번호 앵커는 정수(원문 아님).
    facts = store.active_facts(spec.anime_id, 1)
    assert facts[0].line_anchors == (1,)


def test_derive_idempotent_skip_when_already_derived() -> None:
    # 완료된 회차는 node.exists=True(러너 2단 스킵 → 재호출 0) + 콜 예산 1콜/회차.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["교장이 회의를 소집했다", "미나가 검을 뽑았다"], track="plain")
    source = FakeSubtitleSource(docs={1: doc})
    facts = [("event", "x", [(1, "교장이 회의를 소집했다")]), ("event", "y", [(2, "미나가 검을 뽑았다")])]
    llm = FakeLlm([derive_response(facts)])
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    run_node_units(node, spec, config_snapshot())

    unit = next(u for u in node.plan(spec, config_snapshot()) if u.coords["n"] == 1)
    assert node.exists(unit) is True  # 러너 2단 스킵 조건(재호출 0 — 콜 예산 보존)
    assert len(llm.calls) == 1  # derive 회차당 1콜(콜 예산)


def test_three_signal_axes_stay_separate_within_one_job() -> None:
    """세 축이 서로 섞이지 않는다 — 참고 배지 · 사람 승인을 거친 폴백 · 실행 실패 격리.

    섞이면 두 방향 모두로 틀린다: 참고 신호가 격리로 새면 정상 잡이 서고, 실행 실패가 참고 신호로
    새면 자막을 못 받은 회차가 「조금 덜 뽑혔다」로 읽혀 아무도 손대지 않는다.
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2, 3])
    docs = {
        1: subtitle_doc(["교장이 회의를 소집했다", "미나가 등장했다", "폭풍이 몰아쳤다"], track="plain"),
        3: subtitle_doc(["항구에 배가 닿았다", "선장이 명령했다", "돛이 올라갔다"], track="plain"),
    }
    source = FakeSubtitleSource(docs=docs)
    llm = FakeLlm(
        [
            derive_response(
                [
                    ("event", "회의 소집", [(1, "교장이 회의를 소집했다")]),
                    ("event", "미나 등장", [(2, "미나가 등장했다")]),
                ]
            ),  # 2/3 ≥ 0.5 → 신호 없음
            derive_response([("event", "입항", [(1, "항구에 배가 닿았다")])]),  # 1/3 < 0.5 → 신호
        ]
    )
    node = _node(store, source, axis, llm, cfg=subtitle_config(recall_signal_ratio=0.5, buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(1, 3))
    confirm_absence(store, spec.anime_id, 2)  # 2화만 부재 확정(자막 없음)

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    normal, absent, signalled = (store.episode_derive(spec.anime_id, n) for n in (1, 2, 3))
    assert (normal.status, normal.recall_signal, normal.isolated) == ("ok", False, False)
    assert (absent.status, absent.is_fallback, absent.recall_signal) == ("fallback", True, False)
    assert (signalled.status, signalled.recall_signal, signalled.isolated) == ("ok", True, False)
    # 차단 전환 비율은 실행 실패만 센다 — 신호도 승인된 폴백도 들어가지 않는다.
    assert verdict.isolated_count == 0
    assert verdict.detail["recall_signals"] == 1
    assert verdict.isolation_denominator == 3


def test_disabled_source_proceeds_wiki_only_without_asking_for_confirmation() -> None:
    """소스를 끈 잡은 자막 없이 가는 것이 그 설정의 의미다 — 회차마다 부재 확인을 요구하지 않는다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    source = FakeSubtitleSource(docs={}, enabled=False)
    llm = FakeLlm([derive_response([])])
    node = _node(store, source, axis, llm, cfg=subtitle_config(buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    _results, verdict, _sink = run_node_units(node, spec, config_snapshot())

    rec = store.episode_derive(spec.anime_id, 1)
    assert rec.status == "fallback"
    assert rec.is_fallback is True
    assert rec.sentinel_names_masked is True  # 무자막이면 이름은 여전히 보수적으로 가린다
    assert verdict.isolated_count == 0  # 격리 아님(의도된 정상 경로)
    assert llm.calls == []


def test_recall_signal_is_not_pushed_onto_the_alert_channel() -> None:
    """참고 신호는 잡을 세우지도 사람 조치를 요구하지도 않는다 — 경보로 흘리면 실제로 잡을 세우는
    마커들 사이에 섞여 채널이 무뎌진다. 도달 경로는 기록 행과 그 위의 읽기 표면이다.
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["교장이 회의를 소집했다", "미나가 등장했다", "폭풍이 몰아쳤다"], track="plain")
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm([derive_response([("event", "회의 소집", [(1, "교장이 회의를 소집했다")])])])
    node = _node(store, source, axis, llm, cfg=subtitle_config(recall_signal_ratio=0.5, buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    _results, _verdict, sink = run_node_units(node, spec, config_snapshot())

    assert store.episode_derive(spec.anime_id, 1).recall_signal is True
    assert sink.markers == []  # 경보 0 — 신호는 행과 표면으로만 도달한다


# ── 이름 표면 분리 + 예고 구간 ────────────────────────────────
def test_derive_persists_the_name_surface_apart_from_the_narration() -> None:
    # 서술과 표면이 자리를 나눠야 이름 정책 키·하향 근거가 문장으로 오염되지 않는다. 표면은 인용 줄의
    # 대사에 게이트 치환 축으로 실재해야 사는데, 그 축은 한국어 서술격(「조로다」)을 이름 경계로 보지 않아
    # 조사가 붙은 줄을 쓴다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[2])
    doc = subtitle_doc(["해적 사냥꾼 롤로노아 조로가 나타났다"], track="plain")
    source = FakeSubtitleSource(docs={2: doc})
    llm = FakeLlm(
        [
            derive_response(
                [
                    (
                        "name_reveal",
                        "롤로노아 조로의 이름이 등장한다.",
                        [(1, "롤로노아 조로")],
                        "롤로노아 조로",
                    )
                ]
            )
        ]
    )
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(2, 2))

    run_node_units(node, spec, config_snapshot())

    (fact,) = store.active_facts(spec.anime_id, 2)
    assert fact.content == "롤로노아 조로의 이름이 등장한다."
    assert fact.name_surface == "롤로노아 조로"
    assert fact.name_lang == "ko"
    assert fact.is_preview is False


def test_derive_rejects_a_narration_in_the_surface_slot_and_marks_it() -> None:
    # 서술이 표면 자리에 오면 그 값만 버린다(사실은 서술로 유지) — 하향 근거가 없어져 계속 마스킹된다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["코비의 이름이 불린다"], track="plain")
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm(
        [
            derive_response(
                [("name_reveal", "코비 이름 노출", [(1, "코비의 이름")], "コビーの名前が判明する")]
            )
        ]
    )
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    _results, _verdict, sink = run_node_units(node, spec, config_snapshot())

    (fact,) = store.active_facts(spec.anime_id, 1)
    assert fact.name_surface == ""  # 문장은 정책 키가 되지 못한다
    assert any("이름 표면 거부" in m.detail for m in sink.markers)


def test_derive_flags_facts_grounded_in_the_next_episode_preview() -> None:
    # 예고 대사는 정의상 다음 화 내용이라, 이 회차 근거로 두면 미래 이름이 컷오프를 통과한다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[3])
    lines = [f"본편 대사 {i}" for i in range(1, 41)] + ["次回予告 붉은 머리 샹크스"]
    doc = subtitle_doc(lines, track="plain")
    source = FakeSubtitleSource(docs={3: doc})
    llm = FakeLlm(
        [
            derive_response(
                [
                    ("event", "본편 사건", [(1, "본편 대사 1")], ""),
                    ("name_reveal", "다음 회차 예고", [(41, "붉은 머리 샹크스")], "샹크스"),
                ]
            )
        ]
    )
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(3, 3))

    run_node_units(node, spec, config_snapshot())

    facts = {f.content: f for f in store.active_facts(spec.anime_id, 3)}
    assert facts["본편 사건"].is_preview is False
    assert facts["다음 회차 예고"].is_preview is True


def test_derive_japanese_preview_episode_keeps_preview_facts_flagged_for_the_next_episode() -> None:
    """예고 회차 — 원문 인용이 통과하게 된 뒤에도 예고 줄 근거 사실은 예고(다음 화 취급)로 남는다.

    인용이 전량 떨어지던 동안에는 예고 줄 근거 사실도 같이 떨어져 이 판정이 시험된 적이 없었다. 본편 끝
    줄과 예고 줄을 이어야만 맞는 원문은 예고 근거를 본편으로 끌어오는 길이라 떨어진다.
    """
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[3])
    body = [f"本編の台詞その{n}" for n in range(1, 40)] + ["最後に扉が閉まる"]
    lines = [*body, "次回予告", "シャンクスが現れる"]  # 예고 시작 = 41줄
    source = FakeSubtitleSource(docs={3: subtitle_doc(lines, track="plain")})
    bridge = "最後に扉が閉まる次回予告"
    llm = FakeLlm(
        [
            derive_response(
                [
                    ("event", "본편 사건", [(1, "本編の台詞その1")]),
                    ("name_reveal", "다음 화 예고에 샹크스", [(42, "シャンクスが現れる")], "シャンクス"),
                    ("event", "경계를 넘은 인용", [(40, bridge), (41, bridge)]),
                ]
            )
        ]
    )
    node = _node(store, source, axis, llm, cfg=subtitle_config(buffer_k=0))
    spec = make_spec(episode_range=EpisodeRange(3, 3))

    results, _, _ = run_node_units(node, spec, config_snapshot())

    facts = {f.content: f for f in store.active_facts(spec.anime_id, 3)}
    assert results[0].detail["preview_start"] == 41
    assert facts["본편 사건"].is_preview is False
    assert facts["다음 화 예고에 샹크스"].is_preview is True
    assert facts["다음 화 예고에 샹크스"].name_surface == "シャンクス"
    assert "경계를 넘은 인용" not in facts


def test_derive_drops_a_fact_quoting_across_the_cut_ending_tail() -> None:
    # 줄 목록으로 잡은 엔딩의 뒤 구간은 모델에 보내지 않는다 — 그 줄을 이어 붙인 인용은 줄 부재로 떨어진다.
    lines = _ending_episode()
    lines[378] = "最後の台詞を言う"  # 379줄(엔딩 직전 본편)
    lines[383] = "おまけの台詞"  # 384줄(엔딩 뒤 구간 — 잘림)
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    source = FakeSubtitleSource(docs={1: subtitle_doc(lines, track="cc")})
    bridge = "最後の台詞を言うおまけの台詞"
    llm = FakeLlm(
        [
            derive_response(
                [
                    ("event", "본편 끝", [(379, "最後の台詞を言う")]),
                    ("event", "엔딩 뒤를 이은 인용", [(379, bridge), (384, bridge)]),
                ]
            )
        ]
    )
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    results, _, _ = run_node_units(node, spec, config_snapshot())

    assert results[0].detail["post_ending_start"] == 383
    assert [f.content for f in store.active_facts(spec.anime_id, 1)] == ["본편 끝"]


# ── 회차 경계(엔딩 기준점·예고 시작) ─────────────────────────────────────
def _ending_episode(*, with_song: bool = True) -> list[str]:
    """400줄 합성 자막 — 꼬리 안 본편 대사가 표지 낱말을 품고(345줄), 엔딩(380~382줄) 뒤에 예고가 온다."""
    placed = {345: "犯人から予告状が届いた", 383: "次回予告"}
    if with_song:
        placed |= {380: "♪～", 382: "～♪"}
    return [placed.get(n, f"本編の台詞その{n}") for n in range(1, 401)]


def _run_bounds(lines, *, track):
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    source = FakeSubtitleSource(docs={1: subtitle_doc(lines, track=track)})
    llm = FakeLlm([derive_response([("event", "예고장 사건", [(345, "犯人から予告状が届いた")])])])
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(1, 1))
    results, _, _ = run_node_units(node, spec, config_snapshot())
    return store.active_facts(spec.anime_id, 1), results[0]


def test_derive_keeps_a_dialogue_marker_far_before_the_ending_out_of_the_preview_on_sdh_cc_tracks() -> None:
    # SDH/CC 트랙은 예고를 엔딩 위치에 맞춰 가른다 — 꼬리 안이라도 엔딩보다 한참 앞선 표지는 본편 대사다.
    facts, result = _run_bounds(_ending_episode(), track="cc")

    (fact,) = facts
    assert fact.is_preview is False
    assert result.detail["preview_start"] == 383


def test_derive_on_a_plain_track_keeps_the_tail_preview_rule() -> None:
    facts, result = _run_bounds(_ending_episode(), track="plain")

    (fact,) = facts
    assert fact.is_preview is True  # 기준점을 걸지 않는 트랙은 종전 그대로
    assert result.detail["preview_start"] == 345


def test_derive_records_the_episode_bounds_in_its_diagnostics() -> None:
    _, anchored = _run_bounds(_ending_episode(), track="sdh")
    _, unanchored = _run_bounds(_ending_episode(), track="plain")

    bounds = ("ending_start", "ending_end", "ending_interrupted", "preview_start")
    assert [anchored.detail[key] for key in bounds] == [380, 382, False, 383]
    assert [unanchored.detail[key] for key in bounds] == [None, None, None, 345]


def test_derive_version_changes_when_only_the_episode_bounds_change() -> None:
    # 모델 산출·스캔이 그대로여도 경계가 움직이면 같은 사실의 예고 판정이 갈린다 — 버전에 실려야 하류가 본다.
    _, with_song = _run_bounds(_ending_episode(), track="cc")
    _, without_song = _run_bounds(_ending_episode(with_song=False), track="cc")

    assert with_song.detail["preview_start"] != without_song.detail["preview_start"]
    assert with_song.output_hash != without_song.output_hash


def test_derive_marks_the_subtitle_block_for_the_observation_copy() -> None:
    """자막 계열이라 본문은 애초에 안 실리지만 표시는 따로 단다.

    반출 표는 purpose 하나로 판정한다 — 이 콜이 언젠가 반출 계열로 옮겨졌을 때 표시가 없는 쪽이 곧
    유출이다. 표시가 **발신 프롬프트에 실재하는 블록**을 가리키는지도 같이 고정한다(렌더와 표시가
    갈리면 마스킹은 조용히 아무것도 안 가린다).
    """
    from llm.observation import current_redactions
    from pipeline.subtitle.derive import derive_once

    seen: list[tuple] = []

    class _MarkSpy:
        def complete_structured(self, *, model, system, user, schema, purpose=""):
            seen.append((purpose, current_redactions(), user))
            return derive_response([("event", "사건", [(1, "대사")])])

    derive_once(
        doc=subtitle_doc(["첫 줄 대사", "둘째 줄 대사"]),
        model="m",
        llm=_MarkSpy(),
        prompts=_PROMPTS,
    )

    purpose, marks, user = seen[0]
    assert purpose == "subtitle:derive"
    assert len(marks) == 1
    assert marks[0].text in user  # 표시가 실제로 나간 블록을 가리킨다
    assert "자막 2줄 마스킹" in marks[0].placeholder
    assert current_redactions() == ()  # 콜이 끝나면 표시도 걷힌다


# ── 결정적 이름 스캔(비LLM 노출 근거 축) ─────────────────────────────
def test_derive_adds_scanned_name_facts_beside_the_model_facts() -> None:
    # 알려진 표기가 자막에 실재하면 모델이 그 사실을 못 냈어도 노출 근거가 남는다 — 두 축은 더하는
    # 관계이고, 이 축은 같은 자막이면 실행마다 같은 답을 낸다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["잔잔한 아침이었다", "로로노아 조로가 검을 뽑았다"])
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm([derive_response([("event", "검을 뽑음", [(2, "로로노아 조로가 검을 뽑았다")])])])
    node = _node(store, source, axis, llm, names=FakeNameSurfaces(["로로노아 조로"]))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    results, _, _ = run_node_units(node, spec, config_snapshot())

    facts = store.active_facts(spec.anime_id, 1)
    scanned = [f for f in facts if f.name_surface == "로로노아 조로"]
    assert len(scanned) == 1
    assert scanned[0].fact_type == "name_reveal"
    assert scanned[0].line_anchors == (2,)
    assert scanned[0].grounded is True
    assert scanned[0].episode_ordinal == 1  # 코드 스탬프
    assert results[0].detail["scanned_names"] == 1  # 출처가 갈려 보인다


def test_derive_scan_skips_a_surface_the_model_already_reported() -> None:
    # 모델은 표기 이형(가운뎃점 폭)을 내므로 문자열 정확 비교로는 같은 이름이 두 사실로 남는다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["おれはロロノア･ゾロだ"])
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm(
        [
            derive_response(
                [("name_reveal", "이름을 밝힌다", [(1, "おれはロロノア･ゾロだ")], "ロロノア･ゾロ")]
            )
        ]
    )
    node = _node(store, source, axis, llm, names=FakeNameSurfaces(["ロロノア・ゾロ"]))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    results, _, _ = run_node_units(node, spec, config_snapshot())

    assert len(store.active_facts(spec.anime_id, 1)) == 1
    assert results[0].detail["scanned_names"] == 0


def test_derive_scanned_name_in_the_preview_section_is_flagged_as_preview() -> None:
    # 예고 대사는 정의상 다음 화 내용이다 — 스캔분도 모델 산출과 같은 규율을 탄다(컷오프 N+1).
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    body = [f"본편 {n}번째 대사입니다" for n in range(1, 20)]
    doc = subtitle_doc([*body, "다음 화 예고", "로로노아 조로가 등장한다"])
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm([derive_response([("event", "사건", [(1, "본편 1번째 대사입니다")])])])
    node = _node(store, source, axis, llm, names=FakeNameSurfaces(["로로노아 조로"]))
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    run_node_units(node, spec, config_snapshot())

    scanned = [f for f in store.active_facts(spec.anime_id, 1) if f.name_surface]
    assert [f.is_preview for f in scanned] == [True]


def test_derive_recall_signal_counts_model_facts_only() -> None:
    # 스캔분이 모수에 섞이면 로스터가 큰 작품에서 비율이 늘 기준을 넘어, 모델이 그 회차에서 사실을
    # 거의 못 뽑은 것이 신호로 드러나지 않는다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["로로노아 조로가 왔다", "몽키 D. 루피가 웃었다"])
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm([derive_response([])])  # 모델 산출 0
    node = _node(
        store, source, axis, llm,
        cfg=subtitle_config(recall_signal_ratio=0.5),
        names=FakeNameSurfaces(["로로노아 조로", "몽키 D. 루피"]),
    )
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    run_node_units(node, spec, config_snapshot())

    rec = store.episode_derive(spec.anime_id, 1)
    assert rec.recall_ratio == 0.0  # 모델 축만 센다
    assert rec.recall_signal is True
    assert rec.fact_count == 2  # 적재된 사실은 스캔분까지 전부


def test_derive_without_the_name_port_persists_only_model_facts() -> None:
    # 포트 미배선은 스캔 없이 종전 동작이다 — 근거가 주는 방향이라 마스킹이 느슨해지지 않는다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["로로노아 조로가 검을 뽑았다"])
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm([derive_response([("event", "검을 뽑음", [(1, "로로노아 조로가 검을 뽑았다")])])])
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    results, _, _ = run_node_units(node, spec, config_snapshot())

    assert [f.name_surface for f in store.active_facts(spec.anime_id, 1)] == [""]
    assert results[0].detail["scanned_names"] == 0


def test_derive_scan_result_is_stable_across_reruns_of_the_same_subtitle() -> None:
    # 이 축을 넣은 이유 자체 — 같은 자막·같은 범위면 노출 근거가 실행마다 같아야 한다.
    def _run(model_facts):
        store = InMemorySubtitleStore()
        axis = FakeEpisodeAxis(aired=[1])
        doc = subtitle_doc(["잔잔한 아침이었다", "로로노아 조로가 검을 뽑았다"])
        source = FakeSubtitleSource(docs={1: doc})
        llm = FakeLlm([derive_response(model_facts)])
        node = _node(store, source, axis, llm, names=FakeNameSurfaces(["로로노아 조로"]))
        spec = make_spec(episode_range=EpisodeRange(1, 1))
        run_node_units(node, spec, config_snapshot())
        return {
            (f.name_surface, f.episode_ordinal)
            for f in store.active_facts(spec.anime_id, 1)
            if f.name_surface
        }

    rich = _run([("event", "검을 뽑음", [(2, "로로노아 조로가 검을 뽑았다")])])
    barren = _run([])  # 모델이 아무것도 못 낸 실행

    assert rich == barren == {("로로노아 조로", 1)}


# ── 화자 표기 근거(같은 회차 규칙)·대사 스캔은 표기를 뗀 줄·모델 표기 사후 검사 ──────────────
@dataclass(frozen=True)
class _Cast:
    entity_ref: str
    name_full: str
    name_native: str | None
    role: str = "SUPPORTING"
    alt_names: tuple[str, ...] = ()
    alt_spoiler_names: tuple[str, ...] = ()


_ZEX = _Cast("c:zex", "Zex", "ゼクス")
_HANAKO = _Cast("c:hanako", "Hanako Sakurai", "桜井花子")


def _run_one(lines, *, names=None, model_facts=(), ordinal=1):
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[ordinal])
    source = FakeSubtitleSource(docs={ordinal: subtitle_doc(lines, track="cc")})
    llm = FakeLlm([derive_response(list(model_facts) or [("event", "사건", [(len(lines), lines[-1])])])])
    node = _node(store, source, axis, llm, names=names)
    spec = make_spec(episode_range=EpisodeRange(ordinal, ordinal))
    results, _, _ = run_node_units(node, spec, config_snapshot())
    return store.active_facts(spec.anime_id, ordinal), results[0]


def test_derive_does_not_open_a_name_from_a_single_speaker_label_line() -> None:
    # 뒷이야기를 아는 제작자의 표기 한 줄은 근거가 아니다 — 대사 스캔도 그 표기를 대사로 세지 않는다.
    lines = ["静かな夜だ", "（ゼクス）まだ来ないのか", "風が強い"]

    facts, result = _run_one(lines, names=FakeNameSurfaces(["ゼクス"], cast=[_ZEX]))

    assert [f.name_surface for f in facts if f.name_surface] == []
    assert result.detail["scanned_names"] == 0
    assert result.detail["speaker_names"] == 0


def test_derive_persists_two_speaker_label_lines_as_speaker_evidence() -> None:
    lines = ["（ゼクス）来たか", "風が強い", "（ゼクス）始めよう"]

    facts, result = _run_one(lines, names=FakeNameSurfaces(["ゼクス"], cast=[_ZEX]))

    (speaker,) = [f for f in facts if f.name_surface]
    assert speaker.name_surface == "ゼクス"
    assert speaker.evidence == "scan_speaker"
    assert speaker.fact_type == "name_reveal"
    assert speaker.line_anchors == (1, 3)
    assert speaker.is_preview is False
    assert speaker.name_lang == "ja"
    assert "風が強い" not in speaker.content  # 서술에는 표기 하나만, 대사 원문은 없다
    assert [f.evidence for f in facts if not f.name_surface] == ["model"]
    assert (result.detail["speaker_names"], result.detail["scanned_names"]) == (1, 0)


def test_derive_dialogue_mention_supersedes_the_speaker_label_for_the_same_name() -> None:
    lines = ["（ゼクス）来たか", "ゼクスが来たぞ", "（ゼクス）始めよう"]

    facts, result = _run_one(lines, names=FakeNameSurfaces(["ゼクス"], cast=[_ZEX]))

    named = [(f.name_surface, f.evidence, f.line_anchors) for f in facts if f.name_surface]
    assert named == [("ゼクス", "scan_mention", (2,))]
    assert result.detail["speaker_names"] == 0


def test_derive_keeps_body_speaker_evidence_when_the_spoken_name_is_only_in_the_preview() -> None:
    # 예고 구간의 대사 근거는 다음 화로 밀린다 — 본편에서 규칙을 채운 표기를 그 때문에 버리면 한 화 늦어진다.
    body = ["（ゼクス）来たか", "（ゼクス）始めよう", *[f"本編の台詞その{n}" for n in range(17)]]
    lines = [*body, "次回予告", "ゼクスが現れる"]

    facts, _ = _run_one(lines, names=FakeNameSurfaces(["ゼクス"], cast=[_ZEX]))

    named = sorted((f.evidence, f.is_preview, f.line_anchors) for f in facts if f.name_surface)
    assert named == [("scan_mention", True, (21,)), ("scan_speaker", False, (1, 2))]


def test_derive_does_not_count_speaker_labels_inside_the_preview() -> None:
    body = [f"本編の台詞その{n}" for n in range(19)]
    lines = [*body, "次回予告", "（ゼクス）来たか", "（ゼクス）始めよう"]

    facts, result = _run_one(lines, names=FakeNameSurfaces(["ゼクス"], cast=[_ZEX]))

    assert [f.name_surface for f in facts if f.name_surface] == []
    assert result.detail["speaker_names"] == 0


def test_derive_speaker_labels_do_not_carry_over_to_the_next_episode() -> None:
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2])
    docs = {
        1: subtitle_doc(["静かな夜だ", "（ゼクス）まだ来ないのか"], track="cc"),
        2: subtitle_doc(["（ゼクス）遅かったな", "風が強い"], track="cc"),
    }
    llm = FakeLlm([derive_response([("event", "사건", [(1, "静かな夜だ")])])])
    names = FakeNameSurfaces(["ゼクス"], cast=[_ZEX])
    node = _node(store, FakeSubtitleSource(docs=docs), axis, llm, names=names)
    spec = make_spec(episode_range=EpisodeRange(1, 2))

    run_node_units(node, spec, config_snapshot())

    for ordinal in (1, 2):
        assert [f.name_surface for f in store.active_facts(spec.anime_id, ordinal) if f.name_surface] == []


def test_derive_presence_ignores_the_next_episode_preview() -> None:
    # 예고에 나오는 인물은 다음 화 인물이다 — 그 줄의 화자 표기·이름 언급을 이 회차 등장으로 남기지 않는다.
    body = ["（ゼクス）来たか", *[f"本編の台詞その{n}" for n in range(18)]]
    lines = [*body, "次回予告", "（桜井花子）どうも", "桜井花子が現れる"]
    store = InMemorySubtitleStore()
    source = FakeSubtitleSource(docs={1: subtitle_doc(lines, track="plain")})
    llm = FakeLlm([derive_response([("event", "사건", [(2, lines[1])])])])
    names = FakeNameSurfaces(["ゼクス", "桜井花子"], cast=[_ZEX, _HANAKO])
    node = _node(store, source, FakeEpisodeAxis(aired=[1]), llm, names=names)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    results, _, _ = run_node_units(node, spec, config_snapshot())

    assert results[0].detail["preview_start"] == 20
    rows = store.presence_for(spec.anime_id)
    assert [(row.surface, row.evidence, row.line) for row in rows] == [("ゼクス", "speaker", 1)]


def test_derive_counts_a_furigana_full_name_label_on_a_single_line() -> None:
    lines = ["（桜井花子(さくらいはなこ)）はじめまして", "よろしく"]

    facts, _ = _run_one(lines, names=FakeNameSurfaces(["桜井花子"], cast=[_HANAKO]))

    named = [(f.name_surface, f.evidence, f.line_anchors) for f in facts if f.name_surface]
    assert named == [("桜井花子", "scan_speaker", (1,))]


def test_derive_does_not_scan_a_label_behind_ass_residue_as_dialogue() -> None:
    lines = ["{\\an8}（ゼクス）来たか", "風が強い"]

    facts, result = _run_one(lines, names=FakeNameSurfaces(["ゼクス"], cast=[_ZEX]))

    assert [f.name_surface for f in facts if f.name_surface] == []
    assert result.detail["scanned_names"] == 0


def test_derive_does_not_scan_names_inside_reading_colon_or_broken_labels_as_dialogue() -> None:
    # 읽기가 여러 군데 낀 표기·콜론형 표기·두 줄로 끊긴 표기를 못 읽으면 표기가 대사로 남아, 표기 속 이름이
    # 대사 스캔에 걸린다 — 표기 한 줄이 대사보다 먼저 이름을 여는 경로와 같은 길이다.
    lines = [
        "（桜井(さくらい)ハナコ）はじめまして", "((ｾﾞｸｽ:来たか", "（カワナミ･", "タロウ）行くぞ", "風が強い"
    ]
    names = FakeNameSurfaces(["ハナコ", "ゼクス", "タロウ"])

    facts, result = _run_one(lines, names=names)

    assert [f.name_surface for f in facts if f.name_surface] == []
    assert result.detail["scanned_names"] == 0


def test_derive_strips_a_model_surface_named_only_in_the_closing_half_of_a_broken_label() -> None:
    lines = ["（カワナミ･", "タロウ）行くぞ", "風が強い"]
    model = [("name_reveal", "タロウ의 이름이 나온다", [(2, "タロウ）行くぞ")], "タロウ")]

    facts, result = _run_one(lines, model_facts=model)

    (fact,) = facts
    assert (fact.name_surface, fact.evidence) == ("", "model")
    assert result.detail["label_only_surfaces"] == 1


def test_derive_strips_the_surface_of_a_model_fact_named_only_in_a_speaker_label() -> None:
    # 대사를 옮긴 인용(표기 이름을 괄호 없이 앞에 붙였다)은 통과하지만, 이름은 그 줄의 화자 표기에만 있다 —
    # 대사 부분에 그 표기가 없으면 표기만 비운다(서술은 남는다 — 과차단 방향).
    lines = ["（ゼクス）まだ来ないのか", "風が強い"]
    model = [("name_reveal", "ゼクス의 이름이 나온다", [(1, "ゼクス まだ来ないのか")], "ゼクス")]

    facts, result = _run_one(lines, model_facts=model)

    (fact,) = facts
    assert fact.content == "ゼクス의 이름이 나온다"
    assert (fact.name_surface, fact.name_lang, fact.evidence) == ("", "", "model")
    assert result.detail["label_only_surfaces"] == 1


def test_derive_strips_a_model_surface_cited_only_inside_a_longer_word() -> None:
    # 결정적 스캔이 세지 않는 줄(흔한 가타카나 낱말인 이름 앞에 한자가 붙은 합성어)을 모델이 근거로 들어도 그
    # 표기로는 이름이 열리지 않는다 — 스캔과 같은 판정이다.
    lines = ["上腕二頭キング!", "風が強い"]
    model = [("name_reveal", "キング의 이름이 나온다", [(1, "上腕二頭キング!")], "キング")]

    facts, result = _run_one(lines, model_facts=model)

    (fact,) = facts
    assert fact.content == "キング의 이름이 나온다"
    assert (fact.name_surface, fact.evidence) == ("", "model")
    assert result.detail["label_only_surfaces"] == 1


@pytest.mark.parametrize(
    ("line", "surface", "expected"),
    [
        ("上腕二頭キング!", "キング", False),
        ("リン800グラム", "リン", False),
        ("キングさん S級", "キング", True),
        ("上腕二頭キング! キングだ", "キング", True),
        ("（キング）上腕二頭キング!", "キング", False),
    ],
    ids=["kanji-compound", "measure", "plain-call", "compound-then-call", "label-plus-compound"],
)
def test_spoken_in_matches_the_deterministic_scan_on_compound_words(
    line: str, surface: str, expected: bool
) -> None:
    assert spoken_in(surface, [1], [line]) is expected


def test_derive_drops_a_model_fact_whose_quote_is_only_the_speaker_label() -> None:
    # 표기만 옮긴 인용은 대사 근거가 없다 — 사실째 떨어진다(이름 공개 근거가 되지 못한다).
    lines = ["（ゼクス）まだ来ないのか", "風が強い"]
    model = [
        ("name_reveal", "ゼクス가 나온다", [(1, "（ゼクス）")], "ゼクス"),
        ("event", "바람이 강하다", [(2, "風が強い")]),
    ]

    facts, _ = _run_one(lines, model_facts=model)

    assert [f.content for f in facts] == ["바람이 강하다"]


def test_derive_keeps_a_fact_whose_extra_citation_is_a_sound_effect_line() -> None:
    # 실측 재발 방지 — 대사 인용이 다 맞은 사실이 소리 묘사 줄 인용 한 건 때문에 떨어졌다(탈락 19건 중 8건).
    lines = ["（ミカサ）エレン！", "（刺す音）", "（エレン）うっ…"]
    model = [("event", "에렌이 칼에 찔린다", [(2, "（刺す音）"), (3, "うっ…")])]

    facts, result = _run_one(lines, model_facts=model)

    (fact,) = facts
    assert fact.line_anchors == (2, 3)  # 빠진 인용의 줄도 앵커에 남는다
    assert (result.detail["dropped_facts"], result.detail["drop_reasons"]) == (0, {})


def test_derive_drops_a_fact_whose_sound_effect_citation_quotes_text_from_nowhere() -> None:
    # 대사 없는 줄 번호에 입력에 없는 원문을 붙인 인용은 판정에서 빠지지 않는다 — 지어낸 원문은 사전지식
    # 신호라 맞는 대사 인용이 하나 더 있어도 그 사실은 떨어진다.
    lines = ["（ミカサ）エレン！", "（刺す音）", "（エレン）うっ…"]
    model = [
        ("death", "에렌의 어머니가 죽는다", [(2, "お前の母親は死んだ"), (3, "うっ…")]),
        ("event", "에렌이 칼에 찔린다", [(2, "（刺す音）"), (3, "うっ…")]),
    ]

    facts, result = _run_one(lines, model_facts=model)

    assert [f.content for f in facts] == ["에렌이 칼에 찔린다"]
    assert result.detail["drop_reasons"] == {"quote_mismatch": 1}


def test_derive_a_sound_effect_citation_inside_the_preview_still_flags_the_fact_as_preview() -> None:
    # 판정에서 빠진 인용의 줄도 실재하는 줄이라 앵커에 남는다 — 예고 쪽 근거를 놓치지 않는다.
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[3])
    lines = [f"本編の台詞{i}だ" for i in range(1, 41)] + ["次回予告", "（爆発音）"]
    source = FakeSubtitleSource(docs={3: subtitle_doc(lines, track="plain")})
    cites = [(40, "本編の台詞40だ"), (42, "（爆発音）")]
    llm = FakeLlm([derive_response([("event", "폭발이 일어난다", cites)])])
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(3, 3))

    run_node_units(node, spec, config_snapshot())

    (fact,) = store.active_facts(spec.anime_id, 3)
    assert (fact.line_anchors, fact.is_preview) == ((40, 42), True)


def test_derive_drops_a_fact_citing_only_non_dialogue_lines() -> None:
    lines = ["（刺す音）", "（エレン）", "風が強い"]
    model = [
        ("event", "누군가 찔린다", [(1, "（刺す音）"), (2, "（エレン）")]),
        ("event", "바람이 강하다", [(3, "風が強い")]),
    ]

    facts, result = _run_one(lines, model_facts=model)

    assert [f.content for f in facts] == ["바람이 강하다"]
    assert result.detail["drop_reasons"] == {"non_dialogue_only": 1}


def test_derive_a_label_only_line_citation_never_supports_a_name_reveal() -> None:
    # 표기 줄·소리 묘사 줄 인용은 판정에서 빠질 뿐 이름 공개의 근거가 되지 않는다 — 사실은 대사 인용으로
    # 서고, 이름 표기는 원문이 맞은 대사 줄에서만 찾으니 비운다(소리 묘사 안의 이름도 근거가 아니다). 표기
    # 줄만 인용한 이름 공개 사실은 떨어진다.
    lines = ["（ゼクス）", "まだ来ないのか", "（ミカサ）（ゼクスの叫び声）", "風が強い"]
    model = [
        ("name_reveal", "ゼクス가 기다린다", [(1, "（ゼクス）"), (2, "まだ来ないのか")], "ゼクス"),
        ("name_reveal", "ゼクス가 비명을 지른다", [(3, "ゼクスの叫び声"), (4, "風が強い")], "ゼクス"),
        ("name_reveal", "ゼクス가 나온다", [(1, "ゼクス")], "ゼクス"),
    ]

    facts, result = _run_one(lines, model_facts=model)

    assert [f.content for f in facts] == ["ゼクス가 기다린다", "ゼクス가 비명을 지른다"]
    assert all((f.name_surface, f.evidence) == ("", "model") for f in facts)
    assert facts[1].line_anchors == (3, 4)
    assert result.detail["label_only_surfaces"] == 2
    assert result.detail["drop_reasons"] == {"non_dialogue_only": 1}


def test_derive_keeps_the_surface_of_a_model_fact_named_in_the_dialogue() -> None:
    lines = ["（タロウ）ゼクスが来たぞ", "風が強い"]
    model = [("name_reveal", "ゼクス의 이름이 불린다", [(1, "ゼクスが来たぞ")], "ゼクス")]

    facts, result = _run_one(lines, model_facts=model)

    (fact,) = facts
    assert (fact.name_surface, fact.evidence) == ("ゼクス", "model")
    assert result.detail["label_only_surfaces"] == 0


def test_derive_version_changes_when_only_the_speaker_evidence_changes() -> None:
    # 출연 목록이 늘어 화자 근거만 생겨도 버전이 바뀌어야 하류가 그 변화를 본다.
    lines = ["（ゼクス）来たか", "風が強い", "（ゼクス）始めよう"]

    _, without = _run_one(lines, names=FakeNameSurfaces([], cast=[]))
    _, with_cast = _run_one(lines, names=FakeNameSurfaces([], cast=[_ZEX]))

    assert without.detail["speaker_names"] == 0
    assert with_cast.detail["speaker_names"] == 1
    assert without.output_hash != with_cast.output_hash


def test_derive_skips_speaker_evidence_when_the_name_port_has_no_cast_reader() -> None:
    # 출연 목록을 못 주는 포트(옛 페이크)는 화자 근거 없이 종전대로 돈다 — 깨지지도, 표기를 세지도 않는다.
    class _SurfacesOnly:
        def known_name_surfaces(self, anime_id: int) -> list[str]:
            return ["ゼクス"]

    lines = ["（ゼクス）来たか", "風が強い", "（ゼクス）始めよう"]

    facts, result = _run_one(lines, names=_SurfacesOnly())

    assert [f.name_surface for f in facts if f.name_surface] == []
    assert result.detail["speaker_names"] == 0


# ── 대사 이름 조각(성·이름 한쪽 호명) — 경계 검사·전체 표기 스캔 제외·앞 회차 확인 ──────────────
_PIX = _Cast("c:pix", "Dot Pixis", "ドット・ピクシス")
_VOLL = _Cast("c:voll", "Old Man Voll", "フォル爺")
_SEIKO = _Cast("c:seiko", "Seiko Shiratori", "白鳥星子")


def test_derive_persists_a_name_fragment_called_in_the_dialogue_as_scan_evidence() -> None:
    # 대사는 성이나 이름 한쪽으로 부른다 — 전체 표기 스캔만으로는 이 회차를 놓쳐 이름이 늦게 열린다.
    lines = ["ピクシス司令だ", "風が強い"]

    facts, result = _run_one(lines, names=FakeNameSurfaces(["ドット・ピクシス"], cast=[_PIX]))

    named = [(f.name_surface, f.evidence, f.line_anchors) for f in facts if f.name_surface]
    assert named == [("ピクシス", "scan_mention", (1,))]
    assert (result.detail["scanned_names"], result.detail["fragment_names"]) == (1, 1)


def test_derive_does_not_open_a_name_fragment_inside_a_longer_word() -> None:
    lines = ["ピクシスターが来た", "風が強い"]

    facts, result = _run_one(lines, names=FakeNameSurfaces(["ドット・ピクシス"], cast=[_PIX]))

    assert [f.name_surface for f in facts if f.name_surface] == []
    assert result.detail["fragment_names"] == 0


def test_derive_scans_a_policy_surface_equal_to_a_fragment_only_with_the_boundary_check() -> None:
    # 조각 사실이 정책 행 표면으로 다시 들어와도 전체 표기 스캔(가타카나 경계만 보는 엄격 매처)에 넣지
    # 않는다 — 넣으면 「フォル盆地」에서 「フォル」가 열린다.
    names = FakeNameSurfaces(["フォル爺", "フォル"], cast=[_VOLL])

    blocked, _ = _run_one(["フォル盆地に行く", "風が強い"], names=names)
    called, _ = _run_one(["フォルさん、待って", "風が強い"], names=names)

    assert [f.name_surface for f in blocked if f.name_surface] == []
    assert [(f.name_surface, f.line_anchors) for f in called if f.name_surface] == [("フォル", (1,))]


def test_derive_uses_a_fragment_confirmed_by_a_reading_in_an_earlier_episode() -> None:
    # 읽기 병기는 첫 등장 표기에만 있고 뒤 회차 대사는 성만 부른다 — 확인을 회차별로 남겨 다음 회차가 읽는다.
    docs = {
        1: subtitle_doc(["（白鳥(しらとり)星子(せいこ)）こんにちは", "風が強い"], track="cc"),
        2: subtitle_doc(["白鳥が来た", "風が強い"], track="cc"),
    }
    names = FakeNameSurfaces(["白鳥星子"], cast=[_SEIKO])

    def run(ordinals):
        store = InMemorySubtitleStore()
        axis = FakeEpisodeAxis(aired=list(ordinals))
        source = FakeSubtitleSource(docs={n: docs[n] for n in ordinals})
        llm = FakeLlm([derive_response([("event", "사건", [(2, "風が強い")])])])
        node = _node(store, source, axis, llm, names=names)
        spec = make_spec(episode_range=EpisodeRange(min(ordinals), max(ordinals)))
        results, _, _ = run_node_units(node, spec, config_snapshot())
        named = {(f.name_surface, f.evidence) for f in store.active_facts(spec.anime_id, 2) if f.name_surface}
        return store, named, results

    store, named, results = run([1, 2])
    _, alone, _ = run([2])

    assert named == {("白鳥", "scan_mention")}
    assert alone == set()  # 앞 회차 확인이 없으면 성 두 글자는 조각이 아니다
    stored = store.name_fragments(make_spec().anime_id)
    assert {(r.episode_ordinal, r.surface, r.entity_ref) for r in stored} == {
        (1, "白鳥", "c:seiko"),
        (1, "星子", "c:seiko"),
    }
    assert [r.detail["fragment_confirmations"] for r in results] == [2, 0]


def test_derive_version_changes_when_only_a_fragment_sighting_changes() -> None:
    lines = ["ピクシス司令だ", "風が強い"]

    _, without = _run_one(lines, names=FakeNameSurfaces(["ドット・ピクシス"], cast=[]))
    _, with_cast = _run_one(lines, names=FakeNameSurfaces(["ドット・ピクシス"], cast=[_PIX]))

    assert (without.detail["fragment_names"], with_cast.detail["fragment_names"]) == (0, 1)
    assert without.output_hash != with_cast.output_hash


# ── 엔딩 뒤 구간 제외(모델 입력·인용·대사 스캔·화자 표기·후리가나 예외·등장 근거) ──────────────
def _post_ending_episode(placed: dict[int, str]) -> list[str]:
    """200줄 합성 자막 — 엔딩 150~152줄(151줄은 곡 위로 깔린 본편 대사), 153줄부터 엔딩 뒤 구간."""
    merged = {150: "♪～", 151: "見送る台詞", 152: "～♪", **placed}
    return [merged.get(n, f"本編の台詞その{n}") for n in range(1, 201)]


def _run_post_ending(lines, *, track="cc", model_facts=None):
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    source = FakeSubtitleSource(docs={1: subtitle_doc(lines, track=track)})
    llm = FakeLlm([derive_response(model_facts or [("event", "사건", [(1, "本編の台詞その1")])])])
    names = FakeNameSurfaces(["ゼクス", "桜井花子"], cast=[_ZEX, _HANAKO])
    node = _node(store, source, axis, llm, names=names)
    spec = make_spec(episode_range=EpisodeRange(1, 1))
    results, _, _ = run_node_units(node, spec, config_snapshot())
    named = [f for f in store.active_facts(spec.anime_id, 1) if f.name_surface]
    return store, named, llm.calls[0][2], results[0]


def test_derive_does_not_feed_the_post_ending_tail_to_the_model() -> None:
    store, _, prompt, result = _run_post_ending(_post_ending_episode({}))

    assert "152: ～♪" in prompt  # 줄 번호는 원래 그대로
    assert "153: " not in prompt
    rec = store.episode_derive(make_spec().anime_id, 1)
    assert rec.dialogue_line_count == 152  # 산출량 분모는 모델이 본 줄만
    assert (result.detail["post_ending_start"], result.detail["post_ending_lines"]) == (153, 48)


def test_derive_drops_a_model_fact_cited_from_the_post_ending_tail() -> None:
    lines = _post_ending_episode({170: "おまけの台詞"})
    model = [
        ("event", "엔딩 위 장면", [(151, "見送る台詞")]),
        ("event", "덤 코너", [(170, "おまけの台詞")]),
    ]

    store, _, _, _ = _run_post_ending(lines, model_facts=model)

    assert [f.content for f in store.active_facts(make_spec().anime_id, 1)] == ["엔딩 위 장면"]


def test_derive_does_not_scan_a_name_spoken_only_after_the_ending() -> None:
    # 엔딩 뒤에서만 불린 이름은 이 회차 근거도, 다음 화로 미룬 예고 근거도 아니다.
    _, named, _, _ = _run_post_ending(_post_ending_episode({170: "次回予告", 171: "ゼクスが来る"}))

    assert named == []


def test_derive_scans_a_name_spoken_over_the_ending_song() -> None:
    _, named, _, _ = _run_post_ending(_post_ending_episode({151: "ゼクスを見送る"}))

    assert [(f.name_surface, f.evidence, f.line_anchors) for f in named] == [
        ("ゼクス", "scan_mention", (151,))
    ]


def test_derive_does_not_count_speaker_labels_after_the_ending() -> None:
    # 본편 1줄 + 엔딩 뒤 2줄 — 본편 안에서는 1줄뿐이라 같은 회차 2줄 조건을 못 채운다.
    labels = {100: "（ゼクス）来たか", 170: "（ゼクス）始めよう", 171: "（ゼクス）行くぞ"}
    lines = _post_ending_episode(labels)

    _, named, _, result = _run_post_ending(lines)

    assert named == []
    assert result.detail["speaker_names"] == 0


def test_derive_does_not_apply_the_furigana_exception_after_the_ending() -> None:
    _, named, _, _ = _run_post_ending(_post_ending_episode({170: "（桜井花子(さくらいはなこ)）どうも"}))

    assert named == []


def test_derive_presence_ignores_the_post_ending_tail() -> None:
    lines = _post_ending_episode({100: "（ゼクス）来たか", 170: "（桜井花子）どうも"})

    store, _, _, _ = _run_post_ending(lines)

    rows = store.presence_for(make_spec().anime_id)
    assert [(row.surface, row.line) for row in rows] == [("ゼクス", 100)]


def test_derive_excludes_an_interrupted_ending_from_its_start() -> None:
    # 끊긴 엔딩 사이의 티저 대사는 몇 화 뒤 내용이다 — 엔딩 시작부터 잘라 이 회차에도 다음 화에도 넣지 않는다.
    placed = {150: "♪～", 154: "ゼクスが来るぞ", 159: "♪～", 161: "～♪"}
    lines = [placed.get(n, f"本編の台詞その{n}") for n in range(1, 201)]

    _, named, prompt, result = _run_post_ending(lines)

    assert named == []
    assert "149: " in prompt and "150: " not in prompt
    assert (result.detail["ending_interrupted"], result.detail["post_ending_start"]) == (True, 150)


def test_derive_keeps_the_post_ending_tail_when_no_ending_is_anchored() -> None:
    _, named, _, result = _run_post_ending(_post_ending_episode({171: "ゼクスが来る"}), track="plain")

    assert [(f.name_surface, f.line_anchors) for f in named] == [("ゼクス", (171,))]
    assert (result.detail["post_ending_start"], result.detail["post_ending_lines"]) == (None, 0)


# ── 시각으로 잡은 엔딩 — 뒤 블록은 잘라내지 않고 예고처럼 다음 화로 미룬다(모든 근거 축이 같이) ────────────
def _timed_episode(placed: dict[int, str], tail: list[str]):
    """plain 트랙 합성 자막 — 본편 300줄(0–1199초, placed로 줄 교체)·대사 공백 90초·뒤 블록(301줄부터)."""
    rows = [
        (start, end, placed.get(number, text))
        for number, (start, end, text) in enumerate(dialogue_rows(0.0, 300), start=1)
    ]
    rows += [(1289.0 + 1.5 * k, 1290.0 + 1.5 * k, text) for k, text in enumerate(tail)]
    return timed_rows(rows)


def _run_timed(placed, tail, *, model_facts=None):
    lines, cues = _timed_episode(placed, tail)
    store = InMemorySubtitleStore()
    source = FakeSubtitleSource(docs={1: subtitle_doc(lines, track="plain", cues=cues)})
    llm = FakeLlm([derive_response(model_facts or [("event", "사건", [(1, "本編の台詞0")])])])
    names = FakeNameSurfaces(["ゼクス", "桜井花子"], cast=[_ZEX, _HANAKO])
    node = _node(store, source, FakeEpisodeAxis(aired=[1]), llm, names=names)
    spec = make_spec(episode_range=EpisodeRange(1, 1))
    results, _, _ = run_node_units(node, spec, config_snapshot())
    named = [f for f in store.active_facts(spec.anime_id, 1) if f.name_surface]
    return store, named, llm.calls[0][2], results[0]


def test_derive_defers_a_name_spoken_after_a_timed_ending_to_the_next_episode() -> None:
    store, named, prompt, result = _run_timed({}, ["次の話の台詞", "ゼクスが来る"])

    assert [(f.name_surface, f.line_anchors, f.is_preview) for f in named] == [("ゼクス", (302,), True)]
    assert "302: ゼクスが来る" in prompt  # 잘라내지 않는다 — 모델은 그 줄을 본다
    assert store.episode_derive(make_spec().anime_id, 1).dialogue_line_count == 302
    detail = result.detail
    assert (detail["ending_source"], detail["ending_start"], detail["ending_end"]) == ("timing", 301, 300)
    assert (detail["preview_start"], detail["post_ending_start"]) == (301, None)
    assert detail["post_ending_lines"] == 0


def test_derive_marks_a_model_fact_cited_from_a_deferred_timed_tail_as_preview() -> None:
    model = [("event", "본편 사건", [(1, "本編の台詞0")]), ("event", "예고 장면", [(301, "次の話の台詞")])]

    store, _, _, _ = _run_timed({}, ["次の話の台詞"], model_facts=model)

    facts = store.active_facts(make_spec().anime_id, 1)
    assert [(f.content, f.is_preview) for f in facts] == [("본편 사건", False), ("예고 장면", True)]


def test_derive_does_not_count_speaker_labels_in_a_deferred_timed_tail() -> None:
    # 본편 1줄 + 뒤 블록 2줄 — 뒤 블록은 화자 표기 집계에서 빠져 같은 회차 2줄 조건을 못 채운다.
    _, named, _, result = _run_timed({100: "（ゼクス）来たか"}, ["（ゼクス）始めよう", "（ゼクス）行くぞ"])

    assert named == []
    assert result.detail["speaker_names"] == 0


def test_derive_presence_ignores_a_deferred_timed_tail() -> None:
    store, _, _, _ = _run_timed({100: "（ゼクス）来たか"}, ["（桜井花子）どうも"])

    rows = store.presence_for(make_spec().anime_id)
    assert [(row.surface, row.line) for row in rows] == [("ゼクス", 100)]


def test_derive_without_cues_keeps_the_tail_of_the_same_plain_file_as_this_episode() -> None:
    lines, _ = _timed_episode({}, ["次の話の台詞", "ゼクスが来る"])
    store = InMemorySubtitleStore()
    source = FakeSubtitleSource(docs={1: subtitle_doc(lines, track="plain")})
    llm = FakeLlm([derive_response([("event", "사건", [(1, "本編の台詞0")])])])
    names = FakeNameSurfaces(["ゼクス"], cast=[_ZEX])
    node = _node(store, source, FakeEpisodeAxis(aired=[1]), llm, names=names)
    results, _, _ = run_node_units(node, make_spec(episode_range=EpisodeRange(1, 1)), config_snapshot())

    named = [f for f in store.active_facts(make_spec().anime_id, 1) if f.name_surface]
    assert [(f.name_surface, f.is_preview) for f in named] == [("ゼクス", False)]
    assert results[0].detail["ending_source"] is None


def test_derive_review_only_job_plans_no_units() -> None:
    """검수 전용 잡(OpenAI 대체)은 자막 derive를 돌리지 않는다 — 새 회차 재료라 대체 중에는 만들지 않는다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1, 2, 3])
    source = FakeSubtitleSource(docs={1: subtitle_doc(["a"]), 2: subtitle_doc(["b"])})
    node = _node(store, source, axis, FakeLlm([]), cfg=subtitle_config(buffer_k=1))

    spec = make_spec(episode_range=EpisodeRange(1, 2))
    assert list(node.plan(spec, config_snapshot(review_only=True))) == []
    assert list(node.plan(spec, config_snapshot()))  # 기본 프로파일이면 그대로 계획한다


def _content_field(schema: dict) -> dict:
    return schema["properties"]["facts"]["items"]["properties"]["content"]


def test_the_derive_schema_binds_fact_content_to_korean_prose_and_the_openai_dialect_keeps_it() -> None:
    """서술 언어는 생성 단계에서 묶는다 — 패턴이 스키마에 있고, OpenAI 엄격 방언 변환이 그 키를
    떼지 않는다."""
    assert _content_field(DERIVE_SCHEMA)["pattern"] == KOREAN_PROSE_PATTERN
    assert _content_field(to_strict_schema(DERIVE_SCHEMA))["pattern"] == KOREAN_PROSE_PATTERN


@pytest.mark.parametrize(
    ("content", "accepted"),
    [
        ("에렌이 조사병단에 들어간다", True),
        ("リヴァイ・アッカーマン이 도착한다", True),  # 가타카나로 적은 원문 이름은 남는다
        ("猫猫가 독을 알아챈다", True),  # 한자로 적은 원문 이름도 남는다
        ("Levi가 3화에서 처음 나온다", True),
        ("エレンが調査兵団に入る", False),  # 문장째 일본어
        ("에렌이 「調査兵団に入る」라고 말한다", False),  # 대사 토막(히라가나)
        ("Eren joins the Survey Corps", False),  # 한글 없음
        ("", False),
    ],
    ids=[
        "korean",
        "katakana-name",
        "kanji-name",
        "latin-name",
        "japanese",
        "hiragana-clause",
        "english",
        "empty",
    ],
)
def test_the_korean_prose_pattern_needs_hangul_and_rejects_hiragana(content: str, accepted: bool) -> None:
    assert (re.fullmatch(KOREAN_PROSE_PATTERN, content) is not None) == accepted


def test_derive_drops_a_fact_written_in_japanese_with_its_own_reason() -> None:
    """패턴을 강제하지 못하는 경로로 일본어 서술이 들어와도 저장되지 않는다 — 탈락 사유가 따로 남는다."""
    store = InMemorySubtitleStore()
    axis = FakeEpisodeAxis(aired=[1])
    doc = subtitle_doc(["（エレン）調査兵団に入る", "リヴァイが来た"], track="cc")
    source = FakeSubtitleSource(docs={1: doc})
    llm = FakeLlm(
        [
            derive_response(
                [
                    # 일본어 서술 — 드롭
                    ("event", "エレンは調査兵団に入ると決めた", [(1, "調査兵団に入る")]),
                    ("event", "리바이가 도착한다", [(2, "リヴァイが来た")]),
                ]
            )
        ]
    )
    node = _node(store, source, axis, llm)
    spec = make_spec(episode_range=EpisodeRange(1, 1))

    results, _, _ = run_node_units(node, spec, config_snapshot())

    assert [f.content for f in store.active_facts(spec.anime_id, 1)] == ["리바이가 도착한다"]
    rec = store.episode_derive(spec.anime_id, 1)
    assert (rec.model_fact_count, rec.dropped_fact_count) == (2, 1)
    assert rec.drop_reasons == (("content_not_korean", 1),)
    assert results[0].detail["drop_reasons"] == {"content_not_korean": 1}
