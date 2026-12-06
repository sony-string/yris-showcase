"""(규칙분) — 그라운딩: 라인 인용 실재 검증·근거 없는 delta 격리(task 2).

대상: `pipeline.extract.grounding`. 라인 인용이 입력에 실재하면 통과(라인 번호만 영속 — quote 버림 —
원문 비저장), 부재/불일치면 근거 없는 생성으로 격리한다. 결정적(LLM 무관여).
사람층(신규 실패 패턴)은 제외 — 규칙분(인용 대조)만 여기서 단정.
"""

from __future__ import annotations

import json

from pipeline.extract.grounding import citation_supported, number_lines, validate_grounding
from pipeline.extract.schema import parse_extraction
from pipeline.extract.vocab import Block

from tests.support.extract_builders import (
    SAMPLE_LINES,
    cite,
    extraction_json,
    filled_payload,
    raw_delta,
)


def _parse(**kwargs):
    return parse_extraction(json.loads(extraction_json(**kwargs)), Block.CHARACTER_GRAPH)


def test_citation_supported_true_when_quote_in_cited_line() -> None:
    from pipeline.extract.delta import RawCitation

    assert citation_supported(RawCitation(line=1, quote="guild leader"), SAMPLE_LINES) is True


def test_citation_supported_false_when_quote_absent_from_line() -> None:
    from pipeline.extract.delta import RawCitation

    # 입력에 없는 사실(모델 사전지식) — 인용 불일치로 탐지(규칙분).
    assert citation_supported(RawCitation(line=1, quote="dragon awakens"), SAMPLE_LINES) is False


def test_citation_supported_false_when_line_out_of_range() -> None:
    from pipeline.extract.delta import RawCitation

    assert citation_supported(RawCitation(line=99, quote="Reg"), SAMPLE_LINES) is False


def test_validate_grounding_keeps_delta_with_real_citation() -> None:
    # — 라인 인용이 입력에 실재, delta가 인용 근거.
    extraction = _parse(
        deltas=[raw_delta(name="Reg", citations=[cite(1, "guild leader")])],
        reasoning_citations=[cite(1, "northern gate")],
    )
    outcome = validate_grounding(extraction, SAMPLE_LINES)
    assert len(outcome.grounded) == 1
    assert outcome.grounded[0].citations[0].line == 1
    assert not outcome.ungrounded


def test_validate_grounding_isolates_ungrounded_delta() -> None:
    #(규칙분) — 입력에 없는 사실 단언 → 인용 불일치 → 격리.
    extraction = _parse(
        deltas=[
            raw_delta(name="Reg", citations=[cite(1, "guild leader")]),
            raw_delta(name="Phantom", citations=[cite(2, "ancient prophecy")]),  # 근거 없음
        ],
    )
    outcome = validate_grounding(extraction, SAMPLE_LINES)
    assert [g.delta.name for g in outcome.grounded] == ["Reg"]
    assert [u.name for u in outcome.ungrounded] == ["Phantom"]


def test_validate_grounding_is_barren_when_all_ungrounded() -> None:
    # 근거 있는 delta 0 = barren → 재호출/격리 트리거(빈 delta '성공' 금지).
    extraction = _parse(
        deltas=[raw_delta(name="Phantom", citations=[cite(1, "nonexistent quote")])],
    )
    outcome = validate_grounding(extraction, SAMPLE_LINES)
    assert outcome.is_barren is True


def test_number_lines_preserves_one_based_anchor() -> None:
    lines = number_lines("first\nsecond\nthird")
    assert lines[0] == "first"  # 라인 1 = lines[0]
    assert len(lines) == 3


def test_citation_supported_matches_across_nfc_nfd_korean() -> None:
    # 그라운딩 회귀 — NFD 입력 라인 + NFC 인용이 시각적으로 같으면 매칭(허위 격리 0).
    import unicodedata

    from pipeline.extract.delta import RawCitation

    name = "은하"
    line_nfd = "주인공 " + unicodedata.normalize("NFD", name) + " 등장."
    quote_nfc = unicodedata.normalize("NFC", name)
    assert unicodedata.normalize("NFD", name) != unicodedata.normalize("NFC", name)  # 전제.
    assert citation_supported(RawCitation(line=1, quote=quote_nfc), [line_nfd]) is True


def test_citation_supported_matches_across_nfc_nfd_japanese() -> None:
    # 그라운딩 회귀 — 탁점 결합 가나(NFD) 라인 + NFC 인용 매칭.
    import unicodedata

    from pipeline.extract.delta import RawCitation

    name = "ガ"  # U+30AC(NFC) vs U+30AB U+3099(NFD)
    line_nfd = "音 " + unicodedata.normalize("NFD", name) + " 響く"
    quote_nfc = unicodedata.normalize("NFC", name)
    assert unicodedata.normalize("NFD", name) != unicodedata.normalize("NFC", name)
    assert citation_supported(RawCitation(line=1, quote=quote_nfc), [line_nfd]) is True


# ── 출력 언어 고정 가드 ────────────────────────────────────────
def _character_payload(description: str) -> dict:
    payload = filled_payload(Block.CHARACTER_GRAPH)
    payload["characters"][0]["description"] = description
    return payload


def test_validate_grounding_isolates_delta_whose_payload_carries_korean() -> None:
    """en 뷰 한국어 혼입의 원류는 delta 층이다 — 근거가 있어도 언어 드리프트면 싣지 않는다."""
    extraction = _parse(
        deltas=[
            raw_delta(
                name="Reg",
                payload=_character_payload("고무고무 열매를 먹은 소년."),
                citations=[cite(1, "guild leader")],
            )
        ]
    )
    outcome = validate_grounding(extraction, SAMPLE_LINES)
    assert outcome.grounded == ()
    assert [d.name for d in outcome.language_drift] == ["Reg"]
    assert outcome.ungrounded == ()  # 근거 부재와 사유를 섞지 않는다(관측 축 분리).
    assert outcome.is_barren is True  # 전량 드리프트 → 재호출 K회 → 격리(기존 실패 정책 경로).


def test_validate_grounding_isolates_korean_annotation_beside_the_original_name() -> None:
    # 실측 혼입 형태 — 원어 표기 옆 괄호 한국어 병기(시즌 요약이 그대로 승계했다).
    extraction = _parse(
        deltas=[
            raw_delta(
                name="Reg",
                payload=_character_payload("Gomu Gomu no Mi (고무고무 열매)"),
                citations=[cite(1, "guild leader")],
            )
        ]
    )
    assert validate_grounding(extraction, SAMPLE_LINES).grounded == ()


def test_validate_grounding_keeps_english_payload_with_non_korean_scripts() -> None:
    """영어 본문은 통과한다 — 가나·한자 원어 표기도 드리프트가 아니다(막는 건 한국어 번역·병기)."""
    extraction = _parse(
        deltas=[
            raw_delta(
                name="Reg",
                payload=_character_payload("The boy who ate the ゴムゴムの実 fruit."),
                citations=[cite(1, "guild leader")],
            )
        ]
    )
    outcome = validate_grounding(extraction, SAMPLE_LINES)
    assert len(outcome.grounded) == 1
    assert outcome.language_drift == ()


def test_validate_grounding_ignores_korean_in_reasoning() -> None:
    # reasoning은 게시 스키마 밖(사용자에게 닿는 모든 바이트가 게이팅 대상)이고 프롬프트가 한국어다 — 추론
    # 언어는 판정 대상이 아니다.
    extraction = _parse(
        deltas=[raw_delta(name="Reg", citations=[cite(1, "guild leader")])],
        reasoning_citations=[cite(1, "guild leader")],
        note="1번 라인 근거로 신규 인물을 낸다",
    )
    assert len(validate_grounding(extraction, SAMPLE_LINES).grounded) == 1


def test_validate_grounding_drops_only_the_drifted_delta_when_others_are_clean() -> None:
    """부분 드리프트는 그 delta만 뺀다 — 나머지 사실까지 태우지 않는다(실패 방향은 품질)."""
    extraction = _parse(
        deltas=[
            raw_delta(name="Reg", citations=[cite(1, "guild leader")]),
            raw_delta(
                name="Sable",
                payload=_character_payload("그림자 속의 경쟁자."),
                citations=[cite(4, "rival named Sable")],
            ),
        ]
    )
    outcome = validate_grounding(extraction, SAMPLE_LINES)
    assert [g.delta.name for g in outcome.grounded] == ["Reg"]
    assert [d.name for d in outcome.language_drift] == ["Sable"]


# ── 이름·주제어 어휘 실재 — 사전지식이 이름 슬롯으로 들어오는 경로 ─────────────────────────
def test_validate_grounding_isolates_a_delta_whose_topic_word_is_outside_the_vocabulary() -> None:
    """인용은 실재해도 주제어(추론 보드 scope)에 어휘 밖 고유명이 있으면 세 번째 사유로 격리한다 —
    인용은 보관한다(수리 콜이 사실을 유지한 채 이름만 고치게)."""
    from pipeline.extract.grounding import name_vocabulary

    payload = filled_payload(Block.DEDUCTION_BOARD)
    payload["scope"] = "The Walls of Paradis"
    extraction = parse_extraction(
        json.loads(
            extraction_json(
                deltas=[
                    raw_delta(
                        entity_kind="setting",
                        name="The Wall Titan",
                        payload=payload,
                        citations=[cite(1, "guild leader")],
                        block=Block.DEDUCTION_BOARD,
                    ),
                    raw_delta(
                        entity_kind="setting",
                        name="The sealed contract",
                        payload={**filled_payload(Block.DEDUCTION_BOARD), "scope": "The contract"},
                        citations=[cite(2, "sealed contract")],
                        block=Block.DEDUCTION_BOARD,
                    ),
                ]
            )
        ),
        Block.DEDUCTION_BOARD,
    )
    outcome = validate_grounding(
        extraction,
        SAMPLE_LINES,
        name_vocabulary=name_vocabulary("Wall Titan"),
        block=Block.DEDUCTION_BOARD,
    )
    assert [g.delta.name for g in outcome.grounded] == ["The sealed contract"]
    assert len(outcome.unsupported_names) == 1
    hit = outcome.unsupported_names[0]
    assert (hit.slot, hit.tokens) == ("topic", ("Paradis",))
    assert [c.line for c in hit.citations] == [1]
    assert outcome.ungrounded == () and outcome.language_drift == ()


def test_validate_grounding_skips_the_name_check_without_a_vocabulary() -> None:
    """어휘를 안 주면 종전 동작 그대로 — 픽스처 경로(줄거리와 무관한 이름) 하위호환."""
    extraction = _parse(
        deltas=[raw_delta(name="Zeta Relic", citations=[cite(1, "guild leader")])]
    )
    outcome = validate_grounding(extraction, SAMPLE_LINES)
    assert [g.delta.name for g in outcome.grounded] == ["Zeta Relic"]
    assert outcome.unsupported_names == ()


def _vocabulary_outcome(block: Block, *, entity_kind: str, name: str, payload=None):
    from pipeline.extract.grounding import name_vocabulary

    extraction = parse_extraction(
        json.loads(
            extraction_json(
                deltas=[
                    raw_delta(
                        entity_kind=entity_kind,
                        name=name,
                        payload=payload,
                        citations=[cite(1, "guild leader")],
                        block=block,
                    )
                ]
            )
        ),
        block,
    )
    return validate_grounding(
        extraction, SAMPLE_LINES, name_vocabulary=name_vocabulary("Reg"), block=block
    )


def test_validate_grounding_skips_the_unused_name_slot_of_an_episode_summary() -> None:
    """회차 요약은 키가 상수라 delta 이름이 키에도 저장에도 안 쓰인다.

    그래서 이름 칸의 어휘 밖 낱말로 delta를 버리지 않는다.

    주술회전 29화 실측: 이름 「Jujutsu Kaisen Season 2 Episode 5 Synopsis」의 'Kaisen'이 줄거리에 없어
    유일한 delta가 버려졌고, 항상 나와야 하는 회차 요약이 격리됐다.
    """
    outcome = _vocabulary_outcome(
        Block.EPISODE_SUMMARY,
        entity_kind="setting",
        name="Jujutsu Kaisen Season 2 Episode 5 Synopsis",
    )
    assert [g.delta.name for g in outcome.grounded] == ["Jujutsu Kaisen Season 2 Episode 5 Synopsis"]
    assert outcome.unsupported_names == ()


def test_validate_grounding_still_checks_the_name_of_an_entity_keyed_block() -> None:
    """엔티티 키 블록(전투 기록)은 이름이 키를 만든다 — 이름 칸 어휘 검사는 그대로 걸린다."""
    outcome = _vocabulary_outcome(
        Block.BATTLE_RECORD, entity_kind="battle", name="Reg versus Kaisen"
    )
    assert outcome.grounded == ()
    assert [(u.slot, u.tokens) for u in outcome.unsupported_names] == [("name", ("Kaisen",))]


def test_validate_grounding_checks_a_topic_word_equal_to_the_delta_name() -> None:
    """주제어 필드가 있는 블록은 이름 칸을 빼도 주제어를 계속 본다.

    주제어가 이름과 같은 문자열이어도 검사에서 빠지지 않는다.
    """
    payload = filled_payload(Block.DEDUCTION_BOARD)
    payload["scope"] = "The Walls of Paradis"
    outcome = _vocabulary_outcome(
        Block.DEDUCTION_BOARD, entity_kind="setting", name="The Walls of Paradis", payload=payload
    )
    assert outcome.grounded == ()
    assert [(u.slot, u.tokens) for u in outcome.unsupported_names] == [("topic", ("Walls", "Paradis"))]
