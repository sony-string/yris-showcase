"""자막 줄거리 프롬프트 — 시스템 문면 규칙·스키마 모양·사용자 메시지 조립·검증 사유 정리.

문면 자체의 품질은 A/B 하네스와 파일럿이 잰다. 여기서는 결정적으로 지켜져야 하는 것만 고정한다:
A/B 보고서가 짚은 규칙이 문면에 있다, 스키마가 측정한 형태(reasoning 없음)다, 재작성 메시지의 앞부분이
줄거리 메시지와 바이트까지 같다(접두 캐시), 검증 발췌는 인용 줄 ± 창만 싣는다, 저장될 사유에 긴 원문이
남지 않는다. 테스트 줄은 합성 문장이다(실제 작품 자막을 레포에 넣지 않는다).
"""

from __future__ import annotations

import pytest
from llm.prompts_synopsis import (
    DEFECT_HINTS,
    PURPOSE_REWRITE,
    PURPOSE_SYNOPSIS,
    PURPOSE_VERIFY,
    REWRITE_SCHEMA,
    REWRITE_SYSTEM,
    SYNOPSIS_SCHEMA,
    SYNOPSIS_SYSTEM,
    VERDICT_SCHEMA,
    VERIFY_SYSTEM,
    NameForm,
    NameTableRow,
    RenderedLine,
    SentenceToFix,
    SynopsisInput,
    SynopsisPromptStore,
    VerifyItem,
    clip_verifier_reason,
    defect_hint,
    excerpt,
    rewrite_user,
    user_message,
    verifier_user,
)

_SPEAKERS = {12: "Kafka", 14: "Voice 1"}


def _input() -> SynopsisInput:
    return SynopsisInput(
        work_title="Test Work",
        episode=3,
        name_table=(
            NameTableRow(forms=(NameForm("Kafka", "カフカ"), NameForm("Hibino", "日比野"))),
            NameTableRow(forms=(NameForm("Shinomiya", "四ノ宮"),), shared=True),
        ),
        lines=tuple(
            RenderedLine(n=n, speaker=_SPEAKERS.get(n, ""), text=f"台詞{n}") for n in range(10, 21)
        ),
    )


def test_synopsis_schema_is_the_measured_shape_without_a_reasoning_field() -> None:
    """A/B가 잰 형태 — 관례(추론 필드 선행)와 다르지만 측정하지 않은 형태로 바꾸지 않는다."""
    assert SYNOPSIS_SCHEMA["required"] == ["sentences"]
    item = SYNOPSIS_SCHEMA["properties"]["sentences"]["items"]
    assert item["required"] == ["text", "lines"]
    assert "reasoning" not in SYNOPSIS_SCHEMA["properties"]


@pytest.mark.parametrize(
    "schema", [SYNOPSIS_SCHEMA, REWRITE_SCHEMA, VERDICT_SCHEMA], ids=["synopsis", "rewrite", "verdict"]
)
def test_every_schema_object_is_closed_and_requires_every_property(schema: dict) -> None:
    """OpenAI 엄격 모드는 모든 객체가 닫히고 모든 속성이 필수여야 받는다."""

    def walk(node: dict) -> None:
        if node.get("type") == "object":
            assert node["additionalProperties"] is False
            assert sorted(node["required"]) == sorted(node["properties"])
            for child in node["properties"].values():
                walk(child)
        elif node.get("type") == "array":
            walk(node["items"])

    walk(schema)


def test_user_message_sections_are_episode_name_table_and_rendered_lines_in_order() -> None:
    text = user_message(_input())
    sections = [line for line in text.splitlines() if line.startswith("[")]
    assert sections[:3] == [
        "[Episode]",
        "[Name table] (one person per line unless marked shared; allowed forms separated by '; ')",
        "[Subtitle lines]",
    ]
    assert "Kafka — カフカ; Hibino — 日比野" in text
    assert "Shinomiya — 四ノ宮 (not tied to a specific person)" in text
    assert "12: [Kafka] 台詞12" in text
    assert "11: 台詞11" in text


def test_user_message_empty_name_table_is_marked_none() -> None:
    inp = SynopsisInput(work_title="W", episode=1, name_table=(), lines=())
    text = user_message(inp)
    assert "allowed forms separated by '; ')\n(none)" in text


@pytest.mark.parametrize(
    "system", [SYNOPSIS_SYSTEM, REWRITE_SYSTEM, VERIFY_SYSTEM], ids=["synopsis", "rewrite", "verify"]
)
def test_synopsis_systems_any_call_never_mention_an_overview(system: str) -> None:
    """TMDB 회차 개요는 AI 입력으로 쓰지 않는다(TMDB 약관) — 문면에 개요 칸도, 개요를 가리키는 규칙도 없다."""
    assert "overview" not in system.casefold()


def test_user_message_any_input_has_no_overview_section() -> None:
    assert "overview" not in user_message(_input()).casefold()


def test_rewrite_user_keeps_the_synopsis_message_as_its_exact_prefix() -> None:
    """앞부분이 바이트까지 같아야 접두 캐시가 걸린다 — 같은 회차 자막을 두 번 읽지 않는다."""
    inp = _input()
    fix = SentenceToFix(id="s03", text="Kafka ran.", lines=(12,), problems=("uncited", "quote_mark"))
    text = rewrite_user(inp, [fix])
    assert text.startswith(user_message(inp) + "\n\n[Sentences to fix]\n")
    assert "### s03" in text
    assert defect_hint("uncited") in text and defect_hint("quote_mark") in text


def test_rewrite_user_clips_the_verifier_note_before_sending_it_back() -> None:
    long_run = "あ" * 20
    fix = SentenceToFix(
        id="s01", text="X.", lines=(), problems=("unsupported",), verifier_reason=f"line says {long_run}"
    )
    text = rewrite_user(_input(), [fix])
    assert long_run not in text
    assert "(check note: line says […])" in text
    assert "Cited lines: (none)" in text


def test_rewrite_user_rejects_an_unknown_defect_code_and_an_empty_list() -> None:
    with pytest.raises(ValueError, match="결함 코드"):
        rewrite_user(_input(), [SentenceToFix(id="s01", text="X.", lines=(1,), problems=("mystery",))])
    with pytest.raises(ValueError):
        rewrite_user(_input(), [])


def test_defect_hints_are_english_instructions() -> None:
    for code, hint in DEFECT_HINTS.items():
        assert code.isascii() and hint.isascii() and hint


def test_excerpt_shows_cited_lines_with_context_and_gap_markers() -> None:
    rows = excerpt(_input().lines, [11, 19], context_rows=1)
    assert rows == [
        "  10: 台詞10",
        "> 11: 台詞11",
        "  12: [Kafka] 台詞12",
        "  …",
        "  18: 台詞18",
        "> 19: 台詞19",
        "  20: 台詞20",
    ]


def test_excerpt_names_cited_numbers_that_are_not_rendered() -> None:
    rows = excerpt(_input().lines, [12, 99], context_rows=0)
    assert rows == ["> 12: [Kafka] 台詞12", "  (cited but not in the subtitle lines: 99)"]


def test_verifier_user_carries_items_terms_and_excerpts_but_not_the_whole_episode() -> None:
    inp = _input()
    items = [
        VerifyItem(id="s01", text="Kafka spoke.", lines=(12,), terms=("Kaiju",)),
        VerifyItem(id="s02", text="Someone answered.", lines=(14,)),
    ]
    text = verifier_user(inp, items, context_rows=1)
    assert "Proper nouns to confirm: Kaiju" in text
    assert text.count("Proper nouns to confirm") == 1
    assert "> 12: [Kafka] 台詞12" in text and "> 14: [Voice 1] 台詞14" in text
    assert "台詞20" not in text  # 창 밖 줄은 싣지 않는다
    assert "[Official overview" not in text


def test_verifier_user_refuses_an_empty_item_list() -> None:
    with pytest.raises(ValueError):
        verifier_user(_input(), [])


def test_clip_verifier_reason_cuts_long_japanese_runs_and_caps_the_length() -> None:
    assert clip_verifier_reason("ok " + "漢" * 15) == "ok " + "漢" * 15  # 15자는 남긴다
    assert clip_verifier_reason("x " + "漢" * 16) == "x […]"
    assert len(clip_verifier_reason("a" * 500)) == 200
    assert clip_verifier_reason("") == ""


def test_prompt_store_versions_are_content_hashes_per_purpose() -> None:
    store = SynopsisPromptStore()
    versions = store.versions()
    assert set(versions) == {PURPOSE_SYNOPSIS, PURPOSE_REWRITE, PURPOSE_VERIFY}
    assert len(set(versions.values())) == 3
    assert versions[PURPOSE_SYNOPSIS] == store.synopsis_system().version
    assert SynopsisPromptStore().versions() == versions
