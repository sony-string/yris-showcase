"""보강 사실 참조(fact_refs.py) — 정렬·번호 렌더·닫힌 목록 검증의 규칙(하) 단정.

대상: `pipeline.subtitle.fact_refs`. 보강 수용 조건 ①의 술어 — 참조 번호가 프롬프트에 실린 목록
우주 안인지의 결정적 대조. 번호의 전순서가 계약이라(저장소 어댑터는 순서를 보장하지 않는다) 정렬
결정성이 이 스위트의 핵심 축이다. 판정은 규칙층 — LLM 미사용.
"""

from __future__ import annotations

from pipeline.subtitle.fact_refs import (
    FactRef,
    FactRefDefect,
    eligible_facts,
    fact_key,
    numbered_facts,
    resolved_keys,
    verify_fact_refs,
)
from pipeline.subtitle.records import SubtitleFact


def _fact(
    content,
    *,
    ordinal=5,
    anchors=(1,),
    fact_type="event",
    is_preview=False,
    version="v1",
):
    return SubtitleFact(
        anime_id=42,
        episode_ordinal=ordinal,
        fact_type=fact_type,
        content=content,
        track="plain",
        max_episode_touched=ordinal,
        version_hash=version,
        line_anchors=tuple(anchors),
        grounded=True,
        is_preview=is_preview,
    )


# ── 정렬·렌더(번호 우주의 결정성) ─────────────────────────────────────
def test_eligible_facts_order_is_independent_of_input_order() -> None:
    """입력(어댑터) 순서가 어떻든 같은 번호가 선다 — PG(uuid5 순)와 인메모리(삽입 순)가 같은
    데이터에 다른 번호를 매기면 운영과 테스트가 다른 우주를 본다."""
    a = _fact("이른 줄의 사실", anchors=(2,))
    b = _fact("나중 줄의 사실", anchors=(8,))
    assert eligible_facts([b, a]) == eligible_facts([a, b]) == (a, b)


def test_eligible_facts_breaks_anchor_ties_by_type_then_content() -> None:
    # 동앵커 동률도 결정적이어야 한다 — 유형(사전순), 그다음 본문.
    event = _fact("사건 서술", anchors=(3,), fact_type="event")
    reveal = _fact("이름이 불렸다", anchors=(3,), fact_type="name_reveal")
    death = _fact("사망 서술", anchors=(3,), fact_type="death")
    assert eligible_facts([reveal, event, death]) == (death, event, reveal)


def test_eligible_facts_excludes_preview_facts() -> None:
    # 예고 대사는 정의상 다음 화 내용 — 목록에 실리면 보강이 다음 화 근거를 쓰는 통로가 된다.
    normal = _fact("본편 사실", anchors=(1,))
    preview = _fact("다음 화 예고", anchors=(9,), is_preview=True)
    assert eligible_facts([preview, normal]) == (normal,)


def test_numbered_facts_renders_one_based_numbers_with_type_labels() -> None:
    facts = (
        _fact("사건 서술", anchors=(1,)),
        _fact("이름이 불렸다", anchors=(2,), fact_type="name_reveal"),
        _fact("사망 서술", anchors=(3,), fact_type="death"),
    )
    lines = numbered_facts(facts).splitlines()
    assert lines[0] == "1: [사건] 사건 서술"
    assert lines[1] == "2: [이름] 이름이 불렸다"
    assert lines[2] == "3: [사망] 사망 서술"


# ── 검증(닫힌 목록 대조 — 수용 조건 ①의 술어) ─────────────────────────
def test_verify_fact_refs_in_range_refs_ground_with_anchor_union() -> None:
    facts = (_fact("첫 사실", anchors=(2, 4)), _fact("둘째 사실", anchors=(4, 7)))
    check = verify_fact_refs([FactRef(ref=1), FactRef(ref=2)], facts)
    assert check.all_grounded is True
    assert check.line_anchors == (2, 4, 7)  # 앵커 합집합(정렬·중복 제거)


def test_verify_fact_refs_out_of_range_ref_is_a_fact_absent_defect() -> None:
    # 목록 밖 번호 = 조작 — 자동 반려 사유(생성 실패와 갈린다).
    check = verify_fact_refs([FactRef(ref=9)], (_fact("사실"),))
    assert check.all_grounded is False
    assert check.dominant_defect() is FactRefDefect.FACT_ABSENT
    assert check.line_anchors == ()


def test_verify_fact_refs_duplicates_fold_without_counting_as_fabrication() -> None:
    # 같은 근거를 두 번 든 것은 조작이 아니다 — 접어서 세고 판정은 1건으로 남긴다.
    check = verify_fact_refs([FactRef(ref=1), FactRef(ref=1)], (_fact("사실"),))
    assert check.all_grounded is True
    assert len(check.verdicts) == 1


def test_verify_fact_refs_duplicate_folding_is_order_independent_and_conservative() -> None:
    """같은 번호의 여러 항목은 전부 판정하고 결함이 있으면 그 결함이 대표다 — 첫 항목만 보면
    어긋난 서술이 배열 뒤에 있을 때 감사 없이 통과한다(순서만 달라도 판정이 갈리는 비결정)."""
    facts = (_fact("교장이 회의를 소집했다"),)
    clean_first = [FactRef(ref=1, claim=""), FactRef(ref=1, claim="용이 도시를 불태웠다")]
    dirty_first = [FactRef(ref=1, claim="용이 도시를 불태웠다"), FactRef(ref=1, claim="")]

    for refs in (clean_first, dirty_first):
        check = verify_fact_refs(refs, facts)
        assert check.all_grounded is False  # 순서 무관 — 어긋난 서술이 하나라도 있으면 불성립
        assert check.dominant_defect() is FactRefDefect.CLAIM_MISMATCH
        assert len(check.verdicts) == 1  # 접기는 유지(참조 1건으로 센다)


def test_verify_fact_refs_empty_set_is_ref_missing_not_a_rejection_defect() -> None:
    # 참조 0건 = 생성측 사건(재호출 대상) — 「참조가 틀렸다」와 사유가 갈린다.
    check = verify_fact_refs([], (_fact("사실"),))
    assert check.all_grounded is False
    assert check.ref_missing is True
    assert check.dominant_defect() is FactRefDefect.REF_MISSING


def test_verify_fact_refs_anchorless_fact_fails_the_fail_safe_check() -> None:
    # 현 데이터에선 발생하지 않는 경로 — 승계할 앵커가 없으면 ①의 산출물(앵커)이 설 수 없다.
    check = verify_fact_refs([FactRef(ref=1)], (_fact("무앵커 사실", anchors=()),))
    assert check.all_grounded is False
    assert check.dominant_defect() is FactRefDefect.FACT_ANCHORLESS


def test_verify_fact_refs_same_script_claim_mismatch_is_a_defect() -> None:
    # 같은 문자 계열 서술이 사실 본문과 겹치지 않으면 무관 주장 — 반려 사유.
    check = verify_fact_refs(
        [FactRef(ref=1, claim="용이 도시를 불태웠다")], (_fact("교장이 회의를 소집했다"),)
    )
    assert check.all_grounded is False
    assert check.dominant_defect() is FactRefDefect.CLAIM_MISMATCH
    assert check.line_anchors == (1,)  # 참조는 목록 안 — 앵커는 남는다(반려 원인 추적)


def test_verify_fact_refs_skips_the_claim_check_across_scripts() -> None:
    # 영어 서술 ↔ 일본어 사실은 겹칠 수 없다 — 대조를 걸면 정당 참조가 전건 탈락한다(번역 경유
    # 대조 금지).
    check = verify_fact_refs(
        [FactRef(ref=1, claim="Gold Roger is named.")],
        (_fact("海賊王ゴールド・ロジャーの名前が語られる"),),
    )
    assert check.all_grounded is True


def test_verify_fact_refs_empty_claim_skips_the_auxiliary_check() -> None:
    # 서술을 안 낸 참조는 보조 대조 생략 — 닫힌 목록 대조(번호 실재)가 ①의 본체다.
    check = verify_fact_refs([FactRef(ref=1, claim="")], (_fact("교장이 회의를 소집했다"),))
    assert check.all_grounded is True


def test_verify_fact_refs_counts_each_defect_for_the_record() -> None:
    # 「전건 자동 반려」의 관측 불능을 닫는 축 — 무엇이 몇 건인지가 남아야 원인을 되짚을 수 있다.
    facts = (_fact("교장이 회의를 소집했다"), _fact("무앵커", anchors=()))
    check = verify_fact_refs(
        [
            FactRef(ref=9, claim="absent"),
            FactRef(ref=2, claim=""),
            FactRef(ref=1, claim="용이 도시를 불태웠다"),
        ],
        facts,
    )
    assert check.defect_counts() == {
        FactRefDefect.FACT_ABSENT: 1,
        FactRefDefect.FACT_ANCHORLESS: 1,
        FactRefDefect.CLAIM_MISMATCH: 1,
    }
    # 대표 사유는 고정 severity 순 — 같은 입력이면 같은 사유가 기록된다(반려 문면 재현성).
    assert check.dominant_defect() is FactRefDefect.FACT_ABSENT


def test_fact_key_carries_episode_version_anchors_and_a_content_digest() -> None:
    """안정 키 = 회차:배치지문:앵커들:본문지문 — 재파생으로 사실 표가 갈려도 「무엇을 근거로
    했나」가 payload 감사 기록에서 복원된다."""
    from orchestration.hashing import input_hash

    fact = _fact("사실", ordinal=7, anchors=(3, 9), version="batch-x")
    assert fact_key(fact) == f"7:batch-x:3-9:{input_hash('사실')[:12]}"


def test_fact_key_distinguishes_same_anchor_facts_of_one_batch() -> None:
    """같은 배치·같은 앵커의 서로 다른 사실은 키가 갈린다 — 회차·배치 지문은 배치 공유값이라
    본문 지문 없이는 같은 줄의 사건 사실과 이름 스캔 사실이 한 키로 접혀 감사 건수가 사라진다."""
    event = _fact("미나가 정체를 밝힌다", anchors=(12,), version="b1")
    scan = _fact("자막이 「Mina」 표기로 이름을 부른다", anchors=(12,), version="b1",
                 fact_type="name_reveal")
    assert fact_key(event) != fact_key(scan)
    keys = resolved_keys([FactRef(ref=1), FactRef(ref=2)], (event, scan))
    assert len(keys) == 2  # 두 참조가 각각 감사에 남는다


def test_resolved_keys_keep_response_order_and_fold_duplicates() -> None:
    facts = (_fact("첫", anchors=(1,)), _fact("둘", anchors=(2,)))
    keys = resolved_keys(
        [FactRef(ref=2), FactRef(ref=1), FactRef(ref=2), FactRef(ref=9)], facts
    )
    assert keys == (fact_key(facts[1]), fact_key(facts[0]))  # 응답 순서 유지·중복 접기·범위 밖 제외
