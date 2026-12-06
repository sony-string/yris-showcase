"""process LLM 경계 프로덕션 바인딩 — 프롬프트 스토어 렌더·티어 배정·실패 접기(실 LLM 0).

고정하는 규율: ① 프롬프트 원문을 바인딩이 만들지 않는다(중앙 버전드 자산 렌더) ② 심판은 상위 추론
티어·생성은 경량 티어(생성과 검증 분리) ③ 심판이 후보 목록 밖 값을 만들면 미확정으로 접는다(정체-금지 가드
우회
차단) ④ 글로서리 실패는 미확보(음차 유지)로, 요약 실패는 예외로 올린다(빈 요약 영속 금지)
⑤ **두 바인딩에 산문 채널이 없다** — 게시되는 문자열을 내는 콜은 전부 `{reasoning, text}` 구조화
채널을 타고, 소비자는 게시 필드만 읽는다(모델의 편집 라벨·숙고가 요약 본문에 실린 실측 2건).
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field, fields

import pytest
from llm import prompts_process
from llm.block_catalog import EPISODE_SCOPE_RULE
from llm.prose_channel import PROSE_TEXT_SCHEMA, prose_hygiene_rule
from pipeline.process.glossary import TermContext
from pipeline.process.llm_bindings import PromptedGlossaryLlm, PromptedSummaryLlm

# 모델이 본문 대신 담아야 할 것 — 픽스처는 모든 산문 콜의 `reasoning`에 이것을 싣는다.
_LEAK = '후보는 "이별"·"각자의 길로"였다. "이별"로 간다 — 제목에 더 맞는다.'


def _prose(text: str) -> str:
    """산문 채널 응답 1건(게시 본문 + 숙고)."""
    return json.dumps({"reasoning": _LEAK, "text": text}, ensure_ascii=False)


@dataclass
class _RecordingStructured:
    """structured 경계 대역 — 호출(모델·system·user·스키마)을 기록하고 고정 응답을 돌려준다."""

    reply: str = '{"reasoning": "r", "display_ko": "영역전개", "is_semantic": true}'
    fail: bool = False
    calls: list[tuple[str, str, str, dict]] = field(default_factory=list)

    def complete_structured(self, *, model: str, system: str, user: str, schema, purpose: str = "") -> str:
        self.calls.append((model, system, user, dict(schema)))
        if self.fail:
            msg = "boom"
            raise RuntimeError(msg)
        return self.reply


class _ProseOnlyClient:
    """산문 채널만 가진 클라이언트 — structured 소비처가 붙잡으면 AttributeError.

    실 클라이언트(`llm.gemini.GeminiClient`)는 두 메서드를 다 갖고 있어 타입으로는 회귀가 안 잡힌다.
    """

    def complete(self, *, model: str, system: str, user: str, purpose: str = "") -> str:
        msg = "산문 채널 호출 — structured 소비처의 회귀"  # pragma: no cover - 미도달 기대
        raise AssertionError(msg)


def _glossary(structured=None) -> PromptedGlossaryLlm:
    return PromptedGlossaryLlm(
        generation_model="gen-model",
        scoring_model="score-model",
        extraction=structured or _RecordingStructured(),
    )


def test_judge_uses_the_scoring_tier_and_the_central_prompt() -> None:
    structured = _RecordingStructured(reply='"에렌"')
    assert _glossary(structured=structured).judge_person("Eren", ["에렌", "이런"]) == "에렌"
    model, system, _user, _schema = structured.calls[0]
    assert model == "score-model"
    assert system == prompts_process.GLOSSARY_JUDGE.system


def test_judge_closes_the_answer_vocabulary_over_the_shortlist() -> None:
    """택1의 값 집합을 문면으로만 두면 실 모델이 설명을 덧붙여 전건이 미확정으로 접힌다.

    미확정 자리는 **센티널**이다 — 빈 값을 어휘에 넣으면 provider가 요청을 400으로 거부해서
    택1이 통째로 성립하지 않는다(실측).
    """
    structured = _RecordingStructured(reply='"에렌"')
    _glossary(structured=structured).judge_person("Eren", ["에렌", "이런"])
    assert structured.calls[0][3] == {"type": "string", "enum": ["에렌", "이런", "NONE"]}


def test_judge_rejects_an_answer_outside_the_shortlist() -> None:
    """목록 밖 표기를 받으면 그건 심판이 아니라 생성이다 — 미확정(None)으로 접는다."""
    structured = _RecordingStructured(reply='"지어낸표기"')
    assert _glossary(structured=structured).judge_person("Eren", ["에렌"]) is None


def test_judge_reads_the_sentinel_as_no_match() -> None:
    """센티널은 「매칭 없음」이다 — 어휘에 들되 결과는 미확정이다."""
    assert _glossary(structured=_RecordingStructured(reply='"NONE"')).judge_person("Eren", ["에렌"]) is None


def test_judge_still_reads_a_bare_empty_answer_as_no_match() -> None:
    """센티널로 바꿔도 빈 응답은 여전히 미확정이다 — 모델이 규약 밖 값을 낼 여지는 남는다."""
    assert _glossary(structured=_RecordingStructured(reply='""')).judge_person("Eren", ["에렌"]) is None


def test_judge_without_candidates_never_calls_the_model() -> None:
    structured = _RecordingStructured()
    assert _glossary(structured=structured).judge_person("Eren", []) is None
    assert structured.calls == []


def test_transliteration_uses_the_generation_tier() -> None:
    structured = _RecordingStructured(reply=_prose(" 에렌 "))
    assert _glossary(structured).transliterate("Eren") == "에렌"
    assert structured.calls[0][0] == "gen-model"


def test_transliteration_rides_the_prose_hygiene_channel() -> None:
    """1값 응답도 같은 채널이다 — 실측 유출 하나가 정확히 「짧은 낱말 하나 + 후보 나열」이었다.

    이 값은 글로서리 표기가 되어 뷰 프로즈 전량에 정본 치환으로 되박히므로, 오염 1건의 반경이
    문자열 하나가 아니라 그 표기를 쓰는 모든 뷰다.
    """
    structured = _RecordingStructured(reply=_prose("에렌"))

    assert _glossary(structured).transliterate("Eren") == "에렌"

    assert structured.calls[0][3] == PROSE_TEXT_SCHEMA
    assert _LEAK not in structured.calls[0][1]  # 숙고는 프롬프트가 아니라 응답 쪽 이야기다


def test_a_transliteration_that_ignores_the_channel_yields_no_display_form() -> None:
    """계약을 벗어난 응답을 표기로 앉히면 그 산문이 글로서리 정본이 되어 전 뷰에 치환된다."""
    structured = _RecordingStructured(reply='"에렌"(또는 "이런") 중 에렌으로 한다')
    assert _glossary(structured).transliterate("Eren") is None


def test_blank_output_is_treated_as_unavailable() -> None:
    """빈 산출을 표기로 받으면 빈 문자열이 표시명으로 영속된다(미확보는 None이다)."""
    assert _glossary(_RecordingStructured(reply=_prose("   "))).transliterate("Eren") is None


def test_glossary_call_failure_is_a_transient_verdict_not_an_unresolved_answer() -> None:
    """경계 실패는 「판정 불가」로 갈라 올린다 — 미확보(None)와 같은 모양이면 기존 표기가 지워진다.

    실측(진격거 38~94): 용어 콜 13건이 429·타임아웃으로 죽자 표기가 비었고 한국어 뷰 375장이
    「정본 미확보」 검수 사유를 달았다. 호출측(`match_person`·`match_term`)이 이 갈래를 받아
    일시 실패 결과로 접는다 — 가공 단계는 여전히 죽지 않는다.
    """
    from pipeline.process.glossary import GlossaryLlmUnavailable

    with pytest.raises(GlossaryLlmUnavailable):
        _glossary(_RecordingStructured(fail=True)).transliterate("Eren")
    with pytest.raises(GlossaryLlmUnavailable):
        _glossary(_RecordingStructured(fail=True)).judge_person("Eren", ["에렌"])
    failed = _glossary(_RecordingStructured(fail=True)).translate_term("Coordinate", TermContext())
    assert failed.display_ko is None and failed.failed is True


def test_term_translation_uses_schema_enforced_output() -> None:
    """의미역/음차 구분이 역로마자화 사후검사 적용 여부를 가른다 — 자유 서식 파싱 금지."""
    structured = _RecordingStructured()
    result = _glossary(structured=structured).translate_term("Domain Expansion", TermContext())
    assert result.display_ko == "영역전개"
    assert result.is_semantic is True
    assert structured.calls[0][1] == prompts_process.GLOSSARY_TRANSLATE_TERM.system


def test_term_translation_discards_the_reasoning_field() -> None:
    """표기 자리에 숙고가 앉으면 그 문자열이 정본 표기로 전 뷰에 치환된다."""
    structured = _RecordingStructured(
        reply=json.dumps(
            {"reasoning": _LEAK, "display_ko": "영역전개", "is_semantic": True}, ensure_ascii=False
        )
    )
    translated = _glossary(structured=structured).translate_term("Domain Expansion", TermContext())
    assert translated.display_ko == "영역전개"


def test_term_translation_failure_yields_unavailable_not_a_guess() -> None:
    binding = _glossary(structured=_RecordingStructured(fail=True))
    assert binding.translate_term("X", TermContext()).display_ko is None


def test_the_glossary_binding_holds_no_prose_channel_at_all() -> None:
    """산문 폴백은 응답 전문을 표기 자리에 앉히고 의미역 판정을 잃는다 — 그 자리를 없앤다.

    메서드 하나를 안 부르는 것으로는 부족하다: 클라이언트를 붙들고 있으면 다음 콜이 그것을 쓰고,
    그 배선 한 줄이 곧 차단 해제다. 바인딩이 structured 경계만 갖는 것이 계약이다.
    """
    assert {f.name for f in fields(PromptedGlossaryLlm)} == {
        "generation_model",
        "scoring_model",
        "extraction",
    }


def test_term_translation_has_no_prose_channel_to_fall_back_to() -> None:
    """경계를 못 받은 조립은 여기서 즉시 드러난다(조립 결손과 채널 사망이 구별되지 않는 것을 막는다)."""
    binding = PromptedGlossaryLlm(
        generation_model="gen-model",
        scoring_model="score-model",
        extraction=_ProseOnlyClient(),
    )

    assert binding.translate_term("Domain Expansion", TermContext()).display_ko is None  # 미확보 — 추측 없음


def _summary(structured=None) -> PromptedSummaryLlm:
    return PromptedSummaryLlm(
        model="gen-model",
        season_max_sentences=3,
        season_max_chars=600,
        extraction=structured or _RecordingStructured(),
    )


def test_summary_binding_renders_central_prompts_on_the_generation_tier() -> None:
    structured = _RecordingStructured(reply=_prose("요약"))
    summary = _summary(structured)
    summary.roll("이전", "이번 회차")
    summary.reintegrate(["a", "b"])
    summary.compact(["c"])

    assert [call[0] for call in structured.calls] == ["gen-model"] * 3
    assert structured.calls[0][1] == prompts_process.SUMMARY_ROLLING.system
    assert "1. a" in structured.calls[1][2] and "2. b" in structured.calls[1][2]


def test_season_prompts_carry_the_configured_length_cap() -> None:
    """상한 값은 config에서 와 프롬프트 문면에 렌더된다 — 코드 상수가 아니다."""
    structured = _RecordingStructured(reply=_prose("요약"))
    _summary(structured).roll("이전", "이번 회차")
    _summary(structured).reintegrate(["a"])
    assert all("3문장" in call[2] and "600자" in call[2] for call in structured.calls)


def test_season_retry_call_carries_the_violation_and_the_first_call_does_not() -> None:
    """재호출 문면은 **위반이 있을 때만** 실린다 — 첫 콜에 재작성 지시가 붙으면 아직 있지도 않은
    산출을 고치라는 말이 되고, 재호출에 안 붙으면 모델이 같은 길이를 다시 낸다."""
    structured = _RecordingStructured(reply=_prose("요약"))
    summary = _summary(structured)
    summary.roll("이전", "이번 회차")
    summary.roll("이전", "이번 회차", violation="sentences 5 > 3")
    summary.reintegrate(["a"], violation="chars 812 > 600")

    assert "[재작성]" not in structured.calls[0][2]
    assert "sentences 5 > 3" in structured.calls[1][2]
    assert "chars 812 > 600" in structured.calls[2][2]


def test_every_summary_body_call_rides_the_prose_hygiene_schema() -> None:
    """요약 본문 3종은 게시 표면이다 — 산문 채널로 두면 모델이 덧붙인 것이 곧 게시분이었다."""
    structured = _RecordingStructured(reply=_prose("요약"))
    summary = _summary(structured)
    summary.roll("이전", "이번 회차")
    summary.reintegrate(["a"])
    summary.compact(["b"])

    assert [call[3] for call in structured.calls] == [PROSE_TEXT_SCHEMA] * 3


def test_summary_bodies_carry_only_the_published_text() -> None:
    """편집 라벨·숙고는 reasoning에 남고 본문에는 오지 않는다(실측 유출 2건이 닫히는 자리)."""
    structured = _RecordingStructured(reply=_prose("The crew sets sail."))
    summary = _summary(structured)

    assert summary.roll("이전", "이번") == "The crew sets sail."
    assert summary.reintegrate(["a"]) == "The crew sets sail."
    assert summary.compact(["a"]) == "The crew sets sail."


def test_a_summary_response_outside_the_channel_contract_is_not_published() -> None:
    """계약 밖 응답을 본문으로 되돌리면 그것이 곧 산문 채널의 복원이다 — 예외로 끊는다."""
    structured = _RecordingStructured(reply="[갱신된 요약]\nThe crew sets sail.")
    with pytest.raises(RuntimeError):
        _summary(structured).roll("이전", "이번")


def test_the_summary_binding_holds_no_prose_channel_at_all() -> None:
    """네 콜 전부 structured다 — 산문 클라이언트를 붙들고 있으면 그것이 다음 폴백 자리다."""
    assert {f.name for f in fields(PromptedSummaryLlm)} == {
        "model",
        "season_max_sentences",
        "season_max_chars",
        "extraction",
    }


def test_compact_cards_uses_the_structured_boundary_and_keeps_group_order() -> None:
    """카드 개수 = 그룹 수 계약이라 자유 서식이 아니라 스키마 강제로 받는다."""
    structured = _RecordingStructured(
        reply=(
            '{"reasoning": "r", "cards": {"group_1": {"title": "A", "description": "a"}, '
            '"group_2": {"title": "B", "description": "b"}}}'
        )
    )
    cards = _summary(structured).compact_cards([["a1"], ["b1"]])
    assert [card["title"] for card in cards] == ["A", "B"]
    # 칸 번호가 그룹 번호로 되돌아와야 한다 — 빠지면 호출측 순서 검증이 전량 폐기로 떨어진다.
    assert [card["group"] for card in cards] == [1, 2]
    assert "[그룹 1]" in structured.calls[0][2] and "[그룹 2]" in structured.calls[0][2]


def test_compact_card_reasoning_never_becomes_a_card() -> None:
    """카드 제목·설명은 그대로 게시되는 뷰 본문이다 — 최상단 reasoning은 카드가 되지 않는다."""
    structured = _RecordingStructured(
        reply=json.dumps(
            {"reasoning": _LEAK, "cards": {"group_1": {"title": "A", "description": "a"}}},
            ensure_ascii=False,
        )
    )
    cards = _summary(structured).compact_cards([["a1"]])
    assert [card["title"] for card in cards] == ["A"]


def test_compact_cards_call_carries_the_block_meaning_definition() -> None:
    """압축 콜이 블록 성격을 모르면 설정을 사건 서사로 다듬는다(실측) — 카탈로그 정의를 실어 보낸다."""
    from llm.block_catalog import render_definition

    structured = _RecordingStructured(reply='{"reasoning": "r", "cards": []}')
    _summary(structured).compact_cards([["a1"]], block="world-memo")
    assert render_definition("world-memo") in structured.calls[0][2]


def test_compact_cards_language_retry_names_the_offending_cards() -> None:
    structured = _RecordingStructured(reply='{"reasoning": "r", "cards": []}')
    _summary(structured).compact_cards([["a1"]], language_violation="카드 1")
    assert prompts_process.language_correction("카드 1") in structured.calls[0][2]


def test_malformed_card_response_yields_no_cards_instead_of_a_guess() -> None:
    """파싱 실패는 압축 실패다 — 빈 산출로 raw 항목 배열 폴백을 부른다(정보 소실 없는 방향)."""
    structured = _RecordingStructured(reply="카드가 아닌 산문")
    assert _summary(structured).compact_cards([["a"]]) == []


def test_compact_cards_has_no_prose_channel_to_fall_back_to() -> None:
    """산문 폴백을 두면 그 경로의 파싱이 늘 실패해 압축이 통째로 raw 폴백으로 굳는다.

    조립 결손(경계 미주입)과 모델 산출 문제가 같은 빈 목록으로 보이던 자리다.
    """
    with pytest.raises(AttributeError):
        _summary(_ProseOnlyClient()).compact_cards([["a"]])


def test_summary_failure_is_not_swallowed_into_an_empty_summary() -> None:
    """빈 요약이 정상 산출로 영속되면 폐기·격리 경로가 통째로 우회된다."""
    with pytest.raises(RuntimeError):
        _summary(_RecordingStructured(fail=True)).compact(["a"])


# ── 산문 위생 규율 문면(정본 1곳 · 채널마다 게시 필드 이름만 갈린다) ─────
@pytest.mark.parametrize(
    "prompt",
    [
        prompts_process.SUMMARY_ROLLING,
        prompts_process.SUMMARY_REINTEGRATE,
        prompts_process.SUMMARY_COMPACT,
    ],
    ids=["roll", "reintegrate", "compact"],
)
def test_summary_user_templates_no_longer_end_with_an_output_label(prompt) -> None:
    """실측 유출 1건이 그 표지 문자열(`[갱신된 요약]`)이 본문 선두에 복사된 형태였다.

    구조화 채널에서는 스키마 필드가 「여기에 쓰라」는 표지라 표지가 이중이다.
    """
    assert not prompt.user_template.rstrip().endswith("]")


@pytest.mark.parametrize(
    "prompt",
    [
        prompts_process.SUMMARY_ROLLING,
        prompts_process.SUMMARY_REINTEGRATE,
        prompts_process.SUMMARY_COMPACT,
    ],
    ids=["roll", "reintegrate", "compact"],
)
def test_summary_prompts_carry_the_episode_scope_rule(prompt) -> None:
    """예고를 막는 가장 상류는 추출 콜(블록 카탈로그)이지만 요약도 같은 규율을 받는다.

    delta 하나가 예고를 실어 왔을 때 그것을 시즌 줄기로 승격시키는 자리가 여기라서다. 문면은
    카탈로그 상수를 그대로 가져다 쓴다 — 복사하면 두 벌이 갈리고 어느 쪽이 정본인지 사라진다.
    """
    assert EPISODE_SCOPE_RULE in prompt.system


def test_the_person_pick_never_puts_an_empty_value_in_its_enum() -> None:
    """미확정을 빈 문자열로 표현하면 provider가 요청을 통째로 거부한다(실측 400).

    종전엔 그렇게 보내서 이 콜이 한 번도 성공하지 못했고, 실패가 미확정으로 접히는 바람에 인물
    표면이 전량 음차 단계로 흘렀다 — 조용한 실패가 아니라 조용한 우회였다.
    """
    seen: list[dict] = []

    class _Client:
        def complete_structured(self, *, model, system, user, schema, purpose=""):
            seen.append(dict(schema))
            return '"NONE"'

    llm = PromptedGlossaryLlm(
        extraction=_Client(), generation_model="flash", scoring_model="pro"
    )
    llm.judge_person("Luffy", ["몽키 D. 루피", "코비"])

    assert "" not in seen[0]["enum"]
    assert "NONE" in seen[0]["enum"]


def test_the_person_pick_reads_the_sentinel_as_undecided() -> None:
    """센티널은 후보가 아니다 — 「고른 값」과 「못 고름」이 같은 타입으로 섞이면 안 된다."""

    class _Client:
        def complete_structured(self, *, model, system, user, schema, purpose=""):
            return '"NONE"'

    llm = PromptedGlossaryLlm(
        extraction=_Client(), generation_model="flash", scoring_model="pro"
    )

    assert llm.judge_person("a girl", ["몽키 D. 루피"]) is None


@dataclass
class _BlockedStructured:
    """모든 호출이 계정 차단으로 끝나는 구조화 클라이언트."""

    calls: int = 0

    def complete_structured(self, *, model, system, user, schema, purpose=""):
        from llm.transport import LlmAccountBlocked

        self.calls += 1
        raise LlmAccountBlocked(model, 429, 1, provider_code="enforced_spend_limit_reached")


@pytest.mark.parametrize("call", ["judge", "transliterate", "term"], ids=["judge", "transliterate", "term"])
def test_a_run_abort_passes_through_every_glossary_boundary(call) -> None:
    """런 중단 사유는 「이 표면은 일시 실패」로 접히지 않는다 — 접히면 남은 표면 전부가 같은 차단을 맞는다."""
    from llm.transport import LlmAccountBlocked

    glossary = _glossary(structured=_BlockedStructured())
    with pytest.raises(LlmAccountBlocked):
        if call == "judge":
            glossary.judge_person("Eren", ["에렌", "이런"])
        elif call == "transliterate":
            glossary.transliterate("Eren")
        else:
            glossary.translate_term("Wall Maria", TermContext(work="AoT"))
