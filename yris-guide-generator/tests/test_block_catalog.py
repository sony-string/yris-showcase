"""블록 의미 카탈로그 — 정의 실재·배타 문면·콜 주입.

대상: `llm.block_catalog`와 그것을 소비하는 두 콜(추출 `pipeline.extract.call`, 압축
`pipeline.process.llm_bindings`). 정의가 모듈 안에만 있고 콜에 실리지 않으면 지시가 죽으므로
(호출 지점 복사·변형 금지 규약과 같은 축) **문면 실재**와 **주입**을 함께 고정한다.

발화 억제 자체는 실 LLM 영역이라 여기서 잴 수 없다 — 이 스위트가 지키는 것은 "그 지시가
프롬프트에 실려 나간다"까지다.
"""

from __future__ import annotations

import pytest
from llm.block_catalog import (
    BLOCK_BOUNDARY_RULE,
    BLOCK_DEFINITIONS,
    CATALOG_VERSION,
    EPISODE_SCOPE_RULE,
    ROW_SUBJECT_RULE,
    definition_for,
    render_definition,
)
from pipeline.extract.block_payload import block_is_code_owned
from pipeline.extract.call import ExtractionInput, generate_grounded
from pipeline.extract.vocab import BLOCK_ENTITY_KIND, Block

from tests.support.extract_builders import (
    SAMPLE_LINES,
    FakeStructuredClient,
    cite,
    extraction_json,
    filled_payload,
    raw_delta,
)

_BLOCK_IDS = [b.value for b in Block]
# 카드 전량을 코드가 만드는 블록은 추출 콜이 없다 — 추출 경로를 도는 표의 모수에서 뺀다.
EXTRACTED_BLOCKS = [b for b in Block if not block_is_code_owned(b)]
_EXTRACTED_IDS = [b.value for b in EXTRACTED_BLOCKS]
# 인물 필수 3블록은 종류가 블록에서 결정된다(그 외는 주제 키 블록이라 종류가 키에 무관여).
ENTITY_KIND_FOR_BLOCK = {block: kind.value for block, kind in BLOCK_ENTITY_KIND.items()}


@pytest.mark.parametrize("block", list(Block), ids=_BLOCK_IDS)
def test_every_block_has_a_meaning_definition(block: Block) -> None:
    """10블록 전부 정의가 있다 — 하나라도 비면 그 블록은 슬러그 한 줄만 들고 콜에 나간다."""
    definition = definition_for(block.value)
    assert definition.includes, "담는 것이 없는 정의는 지시가 아니다"
    assert definition.excludes, "담지 않는 것이 없으면 다른 블록 내용의 유입을 막을 근거가 없다"


def test_unregistered_block_slug_is_an_error_not_an_empty_definition() -> None:
    """정의 없이 도는 블록을 만들지 않는다 — 빈 문면으로 조용히 진행하면 지시 부재가 은폐된다."""
    with pytest.raises(KeyError):
        definition_for("no-such-block")


@pytest.mark.parametrize("block", list(Block), ids=_BLOCK_IDS)
def test_rendered_definition_carries_both_sides_and_the_boundary_rule(block: Block) -> None:
    """렌더 문면 = 담는 것 + 담지 않는 것 + 블록 경계(어디로 보내야 하는지)."""
    text = render_definition(block.value)
    assert "[이 블록이 담는 것]" in text
    assert "[이 블록이 담지 않는 것]" in text
    assert BLOCK_BOUNDARY_RULE in text


@pytest.mark.parametrize("block", list(Block), ids=_BLOCK_IDS)
def test_rendered_definition_carries_the_catalog_wide_generation_rules(block: Block) -> None:
    """회차 범위·행 주체 규율은 블록을 가리지 않는다 — 전 정의에 같은 문면으로 실린다.

    원천 문서는 본편 뒤에 예고·쿠키 문단을 이어 붙이고 그 문단에 회차 경계 표시가 없다. 어느
    블록의 콜이든 같은 줄거리를 읽으므로, 범위 규율을 블록별로 달면 안 붙인 블록이 그대로 통로다.
    """
    text = render_definition(block.value)
    assert EPISODE_SCOPE_RULE in text
    assert ROW_SUBJECT_RULE in text


def test_catalog_version_is_derived_from_the_definition_text() -> None:
    """버전 = 콘텐츠 해시(수동 상수 금지) — 정의를 고치면 값이 따라 움직인다."""
    import hashlib

    expected = hashlib.sha256(
        "\n\n".join(
            BLOCK_DEFINITIONS[slug].render() for slug in sorted(BLOCK_DEFINITIONS)
        ).encode("utf-8")
    ).hexdigest()
    assert expected == CATALOG_VERSION


# ── 추출 콜 주입 ──────────────────────────────────────────────────
def _response(block: Block = Block.CHARACTER_GRAPH) -> str:
    """그 블록 어휘로 성립하는 최소 응답(계약 유도 픽스처 — 어휘를 손으로 적지 않는다)."""
    return extraction_json(
        deltas=[
            raw_delta(
                entity_kind=ENTITY_KIND_FOR_BLOCK.get(block, "setting"),
                name="Reg",
                payload=filled_payload(block),
                citations=[cite(1, "guild leader")],
                block=block,
            )
        ],
        reasoning_citations=[cite(1, "northern gate")],
    )


@pytest.mark.parametrize("block", EXTRACTED_BLOCKS, ids=_EXTRACTED_IDS)
def test_extraction_user_message_carries_the_block_definition(block: Block) -> None:
    """블록 신호가 슬러그 한 줄이던 자리를 정의가 대신한다 — 정의가 콜에 없으면 지시가 죽는다."""
    client = FakeStructuredClient(responses=[_response(block)])
    inp = ExtractionInput(block=block, lines=SAMPLE_LINES)
    generate_grounded(client, model="m", inp=inp, retries=0)
    assert render_definition(block.value) in client.calls[0]["user"]


def test_block_definition_precedes_the_plot_lines_in_the_user_message() -> None:
    """정의가 줄거리보다 먼저 온다 — 무엇을 뽑는지 알고 원문을 읽게 하는 순서다."""
    client = FakeStructuredClient(responses=[_response()])
    generate_grounded(
        client,
        model="m",
        inp=ExtractionInput(block=Block.CHARACTER_GRAPH, lines=SAMPLE_LINES),
        retries=0,
    )
    user = client.calls[0]["user"]
    assert user.index("[이 블록이 담는 것]") < user.index("[줄거리 — 줄 번호 근거]")


def test_minting_strips_a_pasted_fold_key_prefix() -> None:
    """모델이 fold 키 전문을 이름 자리에 되돌려줘도 민팅은 같은 키로 접힌다(멱등 백스톱)."""
    from registry.entity import EntityKind
    from registry.minting import mint_fold_key
    from registry.snapshot import RegistrySnapshot

    common = dict(
        kind=EntityKind.BATTLE, anime_id=21,
        snapshot=RegistrySnapshot(anime_id=21), confident=True, lane=None,
    )
    clean, _ = mint_fold_key(name="Confrontation at Shells Town Marine Base", **common)
    pasted, _ = mint_fold_key(
        name="21:battle:confrontation-at-shells-town-marine-base", **common
    )
    assert pasted.fold_key == clean.fold_key
