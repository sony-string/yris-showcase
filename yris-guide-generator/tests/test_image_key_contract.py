"""이미지 참조 계약 — 뷰 payload가 싣는 값은 **S3 객체 키**다(완성 URL 아님).

배포 도메인은 데이터가 아니라 구성값이라, 저장 계층 어디에도 완성 URL을 담지 않는다 — 도메인·CDN을
갈아도 저장값 백필이 없어야 하기 때문이다. 키에 도메인을 붙여 브라우저가 부를 URL로 만드는 주체는
백엔드 서빙 계층(어드민·코어)이고 이 레포 밖이다.

종전 계약은 이미지 필드에 `^https://`를 강제했는데 자산 브리지는 처음부터 키를 실었다 — 이미지가
붙은 인물이 하나라도 있으면 인물 관계도 뷰 전량이 스키마 위반으로 격리되는 기지 결함이었다. 여기서는
개정된 계약(키 형식)이 실제 조립 산출을 통과시키고 완성 URL은 거부한다는 두 방향을 함께 고정한다.
"""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

import pytest
from jsonschema import Draft202012Validator
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import BLOCK_CHARACTER_GRAPH, ViewKey, ViewStatus
from pipeline.materialize.node import RenderPrompts, assemble_view
from pipeline.materialize.project import ProjectionContext, project
from pipeline.materialize.resolve import Resolver
from pipeline.materialize.schema_registry import (
    block_types,
    fe_view_schema,
    is_valid_view,
    validate_view,
)

from tests.support.materialize import (
    FixtureLlm,
    InMemoryMaterializeRepo,
    asset,
    delta,
    entity_name,
)

_FE_VIEW_DIR = Path(__file__).resolve().parents[1] / "contracts" / "fe-view"
# 실제 민팅 키 모양 — `character/{작품ID}/{엔티티 참조}.img`, 엔티티 참조는 콜론 구분 3성분.
_MINTED_KEY = "character/21/21:character:frieren.img"
_MODEL_ID = (("generation", "gemini-3.5-flash"), ("scoring", "gemini-3.1-pro"))


def _image_validator() -> Draft202012Validator:
    schema = fe_view_schema(BLOCK_CHARACTER_GRAPH)
    return Draft202012Validator(schema["properties"]["characters"]["items"]["properties"]["image"])


# ── 계약 형식 ────────────────────────────────────────────────────────
@pytest.mark.parametrize(
    "value",
    [
        "https://d1a2b3c4.cloudfront.net/anime/frieren/characters/frieren.webp",
        "http://cdn.test/a.webp",
        "s3://content-images/character/21/a.img",
        "//cdn.test/a.webp",
    ],
    ids=["cloudfront_https", "plain_http", "s3_scheme", "protocol_relative"],
)
def test_character_graph_image_field_rejects_assembled_urls(value: str) -> None:
    """완성 URL은 계약 위반 — 파이프라인이 서빙 관심사를 넘겨받는 회귀를 계약이 잡는다."""
    assert not _image_validator().is_valid(value)


@pytest.mark.parametrize(
    "value",
    ["/character/21/a.img", "character/21/a b.img", ""],
    ids=["leading_slash", "inner_space", "empty"],
)
def test_character_graph_image_field_rejects_malformed_keys(value: str) -> None:
    """키 형식 자체의 하한 — 절대 경로·공백·빈 값은 S3 키가 아니다."""
    assert not _image_validator().is_valid(value)


def test_character_graph_image_field_accepts_the_minted_s3_key() -> None:
    """수집이 실제로 만드는 키(콜론 포함 엔티티 참조)가 계약을 통과해야 한다."""
    assert _image_validator().is_valid(_MINTED_KEY)


# ── 자산 브리지 ──────────────────────────────────────────────────────
def test_asset_bridge_carries_the_s3_key_verbatim() -> None:
    """브리지는 키를 그대로 넘긴다 — URL 조립을 파이프라인이 대신하지 않는다."""
    from adapters.base import Provenance
    from pipeline.collect.assets import ASSET_COLLECTED, REVEAL_FIRST_SEEN, ImageAsset
    from pipeline.collect.store import InMemoryCollectStore
    from pipeline.extract.store import InMemoryDeltaStore
    from pipeline.store_bridge import MaterializeRepositoryBridge, ProcessTables
    from pipeline.subtitle.store_memory import InMemorySubtitleStore
    from registry.store import InMemoryRegistryStore

    collect = InMemoryCollectStore()
    collect.put_image_asset(
        21,
        ImageAsset(
            entity_ref="21:character:frieren",
            s3_key="character/21/21:character:frieren.img",
            reveal=REVEAL_FIRST_SEEN,
            first_seen_ordinal=1,
            provenance=Provenance(source="anilist", revision="r1"),
            identity_suspect=False,
            state=ASSET_COLLECTED,
        ),
    )
    bridge = MaterializeRepositoryBridge(
        delta_store=InMemoryDeltaStore(),
        registry=InMemoryRegistryStore(),
        collect=collect,
        process=ProcessTables(),
        subtitle=InMemorySubtitleStore(),
        ordinals=lambda _a: [1],
        blocks=(),
    )
    rows = bridge.assets(21)
    assert [r.s3_key for r in rows] == ["character/21/21:character:frieren.img"]
    assert "://" not in rows[0].s3_key


# ── 프로젝션·조립 ────────────────────────────────────────────────────
def _character_core() -> dict[str, Any]:
    return {
        "characters": [
            {
                "entityId": "frieren",
                "alias": "장송의 프리렌",
                "groupTag": ["엘프"],
                "description": "마법사",
                "subDescription": [],
                "relations": [],
            }
        ],
        "relationType": [],
        "relationLine": [],
    }


def _project_with_image(image_value: str):
    names = [entity_name("frieren", "프리렌", reveal=1)]
    resolver = Resolver(
        boundary_n=12,
        lang="ko",
        names=names,
        assets=[asset("frieren", image_value, reveal=1, anime_id=21)],
    )
    ctx = ProjectionContext(anime_title="장송의 프리렌", season_id=1, episode_id=12)
    return project(BLOCK_CHARACTER_GRAPH, _character_core(), boundary_n=12, ctx=ctx, resolver=resolver)


def test_projection_with_s3_key_passes_the_contract() -> None:
    """토글 ON 경로의 실제 값(키)이 격리되지 않는다 — 기지 결함의 직접 재현·해소."""
    result = _project_with_image(_MINTED_KEY)
    assert result.ok is True
    assert result.errors == ()
    assert result.view["characters"][0]["image"] == _MINTED_KEY
    assert result.view["imageMode"] == "image"


def test_projection_with_assembled_url_is_isolated() -> None:
    """반대 방향 — 완성 URL이 뷰에 실리면 격리된다(서빙 관심사 누수 차단)."""
    result = _project_with_image("https://cdn.test/character/21/frieren.webp")
    assert result.ok is False
    assert any("image" in message for message in result.errors)


def test_assembled_character_graph_view_with_image_is_a_clean_draft() -> None:
    """조립 관통 — 이미지 있는 인물 관계도가 격리 없이 draft로 나오고 키가 변조되지 않는다.

    번역기는 문자열 전수를 도는데 S3 키는 값 모양이 프로즈와 구분되지 않는다 — 여기 픽스처 LLM은
    받은 문자열마다 접두를 붙이므로, 키가 번역 경로로 새면 이 단정이 깨진다(스키마는 통과한다).
    """
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, payload=_character_core())],
        names=[entity_name("frieren", "프리렌", reveal=1, lang="ko")],
        asset_rows=[asset("frieren", _MINTED_KEY, reveal=1)],
        policy_rows=[],
    )
    localizer = Localizer(FixtureLlm(default="번역-"), model="gemini-3.5-flash")
    outcome = assemble_view(
        ViewKey(42, 5, "ko", BLOCK_CHARACTER_GRAPH),
        repo=repo,
        config=_materialize_config(),
        localizer=localizer,
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
    )
    view = outcome.record.payload["view"]
    assert outcome.record.status == ViewStatus.DRAFT.value
    assert outcome.record.isolation_marker is None
    assert is_valid_view(BLOCK_CHARACTER_GRAPH, view)
    assert view["characters"][0]["image"] == _MINTED_KEY


def _materialize_config():
    from pipeline.materialize.config import MaterializeConfig

    return MaterializeConfig(
        relevance_k=10,
        relevance_similarity_threshold=0.0,
        relevance_recent_window=1,
        relevance_item_cap=12,
        relevance_episode_item_cap=2,
        relevance_similarity_reserve=4,
        timeline_window_episodes=4,
        strengthen_merge_cap=4,
        compaction_min_items=6,
        ability_description_max_chars=400,
        compaction_max_cards=5,
        compaction_cards_per_episode=2,
        battle_recent_limit=3,
        deduction_column_total=12,
        relation_node_target=14,
        music_release_limit=20,
        k_view=2,
        semantic_clean_sample_rate=0.1,
        semantic_enabled=False,
        cast_match_ratio_min=0.5,
        compaction_semantic_threshold=0.75,
        compaction_semantic_max_group=4,
        compaction_semantic_max_chars=1000,
        compaction_card_max_chars=600,
        compaction_card_target_chars=480,
        ability_row_limit=12,
        battle_open_window_episodes=4,
    )
