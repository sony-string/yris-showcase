"""코드 소유 필드의 번역 보호 — 계약 유도 필드 경로가 번역기 입력에서 빠지는지 전 블록 전수 대조.

값 집합이 아니라 **필드**로 판별하는 층위를 본다(값 층위 = `test_localize.py`). 대조 재료는 계약
예시(`contracts/fe-view/samples/`)다 — 블록마다 실제 뷰 모양이 다 들어 있어, 보호 누락(코드 소유
값이 번역기로 감)과 과보호(프로즈가 무번역 잔존) 양쪽을 같은 데이터로 잰다.
"""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

import pytest
from pipeline.materialize.config import MaterializeConfig
from pipeline.materialize.gates import apply_gate1, apply_gate2
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import BLOCK_CHARACTER_GRAPH, BLOCK_MUSIC_RELEASES, ViewKey
from pipeline.materialize.node import (
    RenderPrompts,
    assemble_translated_view,
    assemble_view,
    machine_paths,
)
from pipeline.materialize.schema_registry import (
    block_types,
    fe_view_schema,
    is_valid_view,
    non_translatable_paths,
    schema_declared_code_owned_paths,
)

from tests.support.materialize import FixtureLlm, InMemoryMaterializeRepo, delta, glossary

_BLOCKS = sorted(block_types())

# 번역 대상이 아닌 값 모양(구조 접두) — 프로즈 기대 집합에서 뺀다. localize의 접두 규칙과 같은 축이다.
_STRUCTURAL_PREFIXES = ("#", "https://", "http://")

# 계약이 스스로 코드 소유임을 선언한 필드(열거·정규식). 계약 파일이 정본이고 이 표는 그 유도 결과의
# 골든이다 — 계약을 고치면 여기가 먼저 빨개진다.
_SCHEMA_DERIVED_GOLDEN: dict[str, frozenset[str]] = {
    "character-graph": frozenset(
        {
            "imageMode",
            "characters.image",
            "characters.color",
            "relationType.color",
            "relationLine.type",
            "relationLine.name",
        }
    ),
    "episode-summary": frozenset(),
    "season-summary": frozenset(),
    "clue-board": frozenset(),
    "timeline": frozenset(),
    "music-releases": frozenset(),
    "world-memo": frozenset(),
    "battle-record": frozenset(),
    "deduction-board": frozenset(),
    "ability-table": frozenset(),
}

# 계약이 값 모양을 선언하지 않아 유도로는 잡히지 않는 잔여(수동 등재). 항목별 근거는 등재 지점의 주석.
_MANUAL_GOLDEN: dict[str, frozenset[str]] = {
    "character-graph": frozenset(
        {
            "characters.name",
            "characters.relations.characterName",
            "characters.relations.lineTag",
            "characters.relations.typeTag",
            "characters.relations.tag",
        }
    ),
    "music-releases": frozenset(
        {
            "music.title",
            "music.type",
            "music.artist",
            "music.youtubeLink",
            "music.spotifyLink",
        }
    ),
    "ability-table": frozenset({"rows.user", "block", "rangeLabel", "caption"}),
    "episode-summary": frozenset(),
    # 시즌 카드 제목은 코드 결정값("Season N"/"시즌 N")이다 — EN-first에서 번역 레인 입력에
    # 원어 제목이 실리므로 번역 제외 + 프로젝션 재스탬프로 언어를 맞춘다.
    "season-summary": frozenset({"season.summaryTitle"}),
    "clue-board": frozenset(),
    "timeline": frozenset(),
    "world-memo": frozenset(),
    "battle-record": frozenset(),
    # scope는 보드 대상 축(fold 주제어) — 프로젝션이 뷰에서 제거하므로 번역 콜이 낭비다.
    "deduction-board": frozenset({"scope"}),
}

# 계약 밖 등재 — `music.artist`는 추출 전용 필드다(프로젝션이 뷰에서 제거한다). 뷰에 실리지 않으니
# 계약이 선언할 자리가 없지만, 링크 fallback 검색 질의 재료라 번역되면 그 URL이 변조된다.
# 곡 해설 슬롯 2종도 같은 부류다: 한국어 원문(`descriptionKo`)과 그 영어 자동 번역본
# (`descriptionEn`)이 뷰 계약에는 자리가 없고(프로젝션이 뷰 언어를 보고 `description`으로 옮긴 뒤
# 제거한다), 앞엣것은 원문이 곧 그 언어의 정답이라, 뒤엣것은 이미 영어라 ko 레인 번역기를 태우면
# 각각 사람 문장이 옮겨지고 번역 콜이 낭비된다.
_EXTRACTION_ONLY_GUARDED: dict[str, frozenset[str]] = {
    "music-releases": frozenset(
        {"music.artist", "music.descriptionKo", "music.descriptionEn"}
    ),
    # 간선 감정 축·관계 종류 축의 정본 값 — 추출 어휘에만 있고(둘 다 닫힌 열거) 프로젝션이 뷰
    # 언어 라벨 표로 바꿔 담는다(계약엔 없다).
    "character-graph": frozenset(
        {"characters.relations.lineTag", "characters.relations.typeTag"}
    ),
}

# 반드시 번역돼야 하는 프로즈 필드 경로. 계약의 문자열 필드에서 코드 소유분을 뺀 값이지만 **보호
# 집합과 독립인 리터럴**로 둔다 — 보호 집합에서 유도하면 과보호가 기대까지 같이 줄여 안 잡힌다.
# 문자열 배열 필드(`groupTag`·`tag`·`members`·`aftermath`)도 항목이 프로즈라 같은 경로로 든다.
_PROSE_PATHS_GOLDEN: dict[str, frozenset[str]] = {
    "episode-summary": frozenset(
        {"epTitle", "synopsisText", "summaryBase.title", "summaryBase.description"}
    ),
    "character-graph": frozenset(
        {
            "animeTitle",
            "characters.alias",
            "characters.groupTag",
            "characters.description",
            "characters.subDescription.title",
            "characters.subDescription.content",
            # 간선 태그는 프로젝션이 합성하는 배열이라 완성 뷰에서는 번역 대상이 아니다 —
            # 종류 라벨의 번역은 합성 전 추출 축(`typeTag`)에서 끝난다(test_projection.py가 덮는다).
            "characters.relations.description",
            "relationType.name",
        }
    ),
    "season-summary": frozenset({"season.summaryDescription"}),
    "clue-board": frozenset({"clue.title", "clue.description"}),
    "timeline": frozenset({"timeline.title", "timeline.description"}),
    # 곡명은 프로즈가 아니다 — 카탈로그 원제(고유명)라 번역 제외 경로에 있다(`_MANUAL_GOLDEN`).
    # 곡 해설이 뷰 계약에서 내려가 음악 블록에는 번역 대상 프로즈가 없다(곡명은 고유명 — 원제 유지).
    "music-releases": frozenset(),
    "world-memo": frozenset({"worldMemo.title", "worldMemo.description"}),
    "battle-record": frozenset(
        {
            "note",
            "battle.title",
            "battle.titleSub",
            "battle.place",
            "battle.cause",
            "battle.sidesLabel",
            "battle.sides.name",
            "battle.sides.forces.role",
            "battle.sides.forces.members",
            "battle.result",
            "battle.aftermath",
        }
    ),
    # 헤더 스칼라(eyebrow·title·sub)와 scopeKind는 계약에서 내려갔다 — FE 고정 라벨이 헤더를 맡고
    # 대상 축은 scope 하나만 남는다. 남은 프로즈는 대상 이름과 4열 항목이다.
    "deduction-board": frozenset(
        {
            "columns.fact.title",
            "columns.fact.detail",
            "columns.evidence.title",
            "columns.evidence.detail",
            "columns.inference.title",
            "columns.inference.detail",
            "columns.suspicion.title",
            "columns.suspicion.detail",
        }
    ),
    "ability-table": frozenset({"rows.ability", "rows.description"}),
}


def _strings_by_path(value: Any, path: str = "") -> dict[str, set[str]]:
    """점 경로 → 그 경로에 실린 문자열 전부(배열은 경로를 늘리지 않는다 — localize와 같은 표기)."""
    found: dict[str, set[str]] = {}
    if isinstance(value, str):
        found.setdefault(path, set()).add(value)
    elif isinstance(value, dict):
        for key, sub in value.items():
            for sub_path, values in _strings_by_path(sub, f"{path}.{key}" if path else key).items():
                found.setdefault(sub_path, set()).update(values)
    elif isinstance(value, list):
        for item in value:
            for sub_path, values in _strings_by_path(item, path).items():
                found.setdefault(sub_path, set()).update(values)
    return found


def _guarded_values(payload: Any, paths: frozenset[str]) -> set[str]:
    by_path = _strings_by_path(payload)
    return {v for path, values in by_path.items() if path in paths for v in values}


def _prose_values(payload: Any, paths: frozenset[str]) -> set[str]:
    """번역기가 **받아야 하는** 문자열 — 보호 경로 밖의 비어 있지 않은 비구조 문자열."""
    by_path = _strings_by_path(payload)
    return {
        v
        for path, values in by_path.items()
        if path not in paths
        for v in values
        if v and not v.startswith(_STRUCTURAL_PREFIXES)
    }


def _sources_sent(llm: FixtureLlm) -> set[str]:
    """번역기가 실제로 받은 원문(프롬프트에서 원문만 떼어낸다 — 픽스처와 같은 규약)."""
    return {call.split("[text] ", 1)[-1] for call in llm.calls}


def test_assembled_music_view_keeps_the_song_type_and_query_material() -> None:
    """실배선 — 조립을 관통해도 곡 유형·질의 재료가 원값으로 남는다(직접 호출이 아니라 `assemble_view`).

    보호 경로는 프로젝션 뒤 뷰가 아니라 **번역기가 실제로 받는 게이트 앞 core**에 걸려야 한다. 두
    어휘가 갈리면 단위 대조는 초록인데 프로덕션만 뚫린다. `artist`는 뷰에서 제거되지만 그 값이
    링크 fallback 검색 URL의 질의라, 번역되면 URL로 드러난다.
    """
    llm = FixtureLlm(default="XX-")
    core = {
        "music": [
            {
                "title": "Kaikai Kitan",
                "artist": "Eve",
                "type": "OP",
                # 구 계약 잔재(폐지 슬롯) — 옛 delta payload가 그대로 들어와도 뷰에서 걷힌다.
                "summaryDescription": "1기 오프닝",
                "description": "질주감 있는 곡.",
            }
        ]
    }
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_MUSIC_RELEASES, n=3, payload=core)]
    )
    localizer = Localizer(llm, model="fixture-model")
    outcome = assemble_view(
        ViewKey(42, 5, "ko", BLOCK_MUSIC_RELEASES),
        repo=repo,
        config=_assembly_config(),
        localizer=localizer,
        model_identity=(("generation", "fixture-model"),),
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
    )
    song = outcome.record.payload["view"]["music"][0]
    assert song["type"] == "OP"
    assert song["title"] == "Kaikai Kitan"  # 곡명은 원제 그대로다(질의·색인 대조 축).
    assert "description" not in song and "summaryDescription" not in song  # 폐지 슬롯이 걷혔다.
    assert "Eve" in song["youtubeLink"]  # 질의 재료가 원값이라 fallback URL이 온전하다.
    # 질의의 나머지 절반(곡명)도 원값이라 fallback URL 전체가 원곡을 가리킨다.
    assert "Kaikai+Kitan" in song["youtubeLink"]
    assert is_valid_view(BLOCK_MUSIC_RELEASES, outcome.record.payload["view"])


def test_korean_music_view_keeps_the_song_title_out_of_glossary_notation() -> None:
    """실측 — 사건명 용어 행(「Rumbling → 땅울림」)이 곡명 「The Rumbling」을 「The 땅울림」으로 바꿨다.

    번역기만 곡명을 피하고 번역 뒤 표기 통일은 곡명을 훑었다. 바뀐 제목으로 검색 링크가 만들어져
    원곡을 못 찾았고(진격거 한국어 76~94화), 승인 링크도 원제로만 찾으므로 그 뷰에 붙지 않았다.
    """
    llm = FixtureLlm(default="XX-")
    core = {"music": [{"title": "The Rumbling", "artist": "SiM", "type": "OP", "lastEpisode": 86}]}
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_MUSIC_RELEASES, n=76, payload=core)],
        glossary_rows=[glossary("3:term:rumbling", "Rumbling", display_ko="땅울림", is_person=False)],
    )
    localizer = Localizer(llm, model="fixture-model")
    outcome = assemble_view(
        ViewKey(42, 76, "ko", BLOCK_MUSIC_RELEASES),
        repo=repo,
        config=_assembly_config(),
        localizer=localizer,
        model_identity=(("generation", "fixture-model"),),
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
    )
    song = outcome.record.payload["view"]["music"][0]
    assert song["title"] == "The Rumbling"
    assert "The+Rumbling" in song["youtubeLink"] and "땅울림" not in song["youtubeLink"]
    assert "땅울림" not in song["spotifyLink"]


def test_translated_korean_music_view_keeps_the_original_title_on_the_production_path() -> None:
    """운영 한국어 경로(원어 판 스냅샷 → 번역 뷰)에서도 곡명·링크가 원제 그대로다."""
    core = {"music": [{"title": "The Rumbling", "artist": "SiM", "type": "OP", "lastEpisode": 86}]}
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_MUSIC_RELEASES, n=76, payload=core)],
        glossary_rows=[glossary("3:term:rumbling", "Rumbling", display_ko="땅울림", is_person=False)],
    )
    localizer = Localizer(FixtureLlm(default="XX-"), model="fixture-model")
    kw = {
        "repo": repo,
        "config": _assembly_config(),
        "localizer": localizer,
        "model_identity": (("generation", "fixture-model"),),
        "render_prompts": RenderPrompts(localize=localizer.prompt_version),
    }
    source = assemble_view(ViewKey(42, 80, "en", BLOCK_MUSIC_RELEASES), **kw)
    repo.write_view(source.record)
    ko = assemble_translated_view(ViewKey(42, 80, "ko", BLOCK_MUSIC_RELEASES), **kw)
    song = ko.record.payload["view"]["music"][0]
    assert song["title"] == "The Rumbling"
    assert "땅울림" not in song["youtubeLink"] and "땅울림" not in song["spotifyLink"]


def test_song_fields_are_skipped_by_both_gates() -> None:
    """곡명·가수는 표기 통일(gate②)도 이름 가림(gate①·②)도 받지 않는다 — 카탈로그 값이고, 뷰에는 그
    회차가 방영 범위에 든 곡만 실려 곡명은 그 회차 크레딧에 이미 나온 공개 정보다."""
    payload = {"music": [{"title": "The Rumbling", "artist": "SiM", "type": "OP"}]}
    skip = machine_paths(BLOCK_MUSIC_RELEASES)
    assert {"music.title", "music.artist"} <= skip
    rows = [glossary("3:term:rumbling", "Rumbling", display_ko="땅울림", is_person=False)]
    g2 = apply_gate2(
        payload, masked_surfaces=["Rumbling"], glossary_rows=rows, source_text="", skip_paths=skip
    )
    assert g2.payload["music"][0]["title"] == "The Rumbling"
    g1 = apply_gate1(payload, masked_surfaces=["Rumbling", "SiM"], skip_paths=skip)
    assert g1.payload["music"][0] == payload["music"][0]


def test_name_fields_outside_music_still_go_through_the_gates() -> None:
    """곡 블록만 원문 통과다 — 관계도 인물 이름처럼 가려야 하는 이름 필드는 그대로 게이트를 탄다."""
    skip = machine_paths(BLOCK_CHARACTER_GRAPH)
    assert "characters.name" not in skip
    assert "characters.relations.characterName" not in skip


def _assembly_config() -> MaterializeConfig:
    """조립 배선 확인용 운영 파라미터(코드 기본값 금지 규약대로 전 항목 명시)."""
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


@pytest.mark.parametrize("block", _BLOCKS, ids=_BLOCKS)
def test_schema_derived_paths_match_contract_declarations(block: str) -> None:
    """계약이 선언한 코드 소유 필드의 골든 표 — 계약이 개정되면 이 표가 먼저 움직인다."""
    assert schema_declared_code_owned_paths(block) == _SCHEMA_DERIVED_GOLDEN[block]


@pytest.mark.parametrize("block", _BLOCKS, ids=_BLOCKS)
def test_manual_registrations_stay_minimal(block: str) -> None:
    """수동 등재 잔여의 골든 표 — 계약이 선언하지 못한 필드만, 늘면 여기서 드러난다."""
    manual = non_translatable_paths(block) - schema_declared_code_owned_paths(block)
    assert manual == _MANUAL_GOLDEN[block]


@pytest.mark.parametrize("block", _BLOCKS, ids=_BLOCKS)
def test_code_owned_paths_exist_in_block_contract(block: str) -> None:
    """등재 경로는 그 블록 계약에 실재하는 필드다 — 오타·계약 개정 이탈이 조용히 남지 않는다."""
    allowed = _contract_paths(block) | _EXTRACTION_ONLY_GUARDED.get(block, frozenset())
    assert non_translatable_paths(block) <= allowed


def _contract_paths(block: str) -> set[str]:
    """그 블록 계약이 선언한 필드 경로 전부(배열은 경로를 늘리지 않는다)."""
    schema = fe_view_schema(block)
    acc: set[str] = set()
    _walk_contract(schema, schema, "", acc)
    return acc


def _walk_contract(node: Any, root: Any, path: str, acc: set[str]) -> None:
    if not isinstance(node, dict):
        return
    ref = node.get("$ref")
    if isinstance(ref, str) and ref.startswith("#/"):
        target: Any = root
        for segment in ref[2:].split("/"):
            target = target.get(segment)
        _walk_contract(target, root, path, acc)
        return
    for name, sub in (node.get("properties") or {}).items():
        child = f"{path}.{name}" if path else name
        acc.add(child)
        _walk_contract(sub, root, child, acc)
    _walk_contract(node.get("items"), root, path, acc)


def test_every_translated_prose_field_is_a_section_the_judge_can_cite():
    """번역되는데 지적은 못 거는 자리가 있으면 수리가 통째로 헛돈다.

    실측(live9): 전투기록의 `note`가 계약에서 그냥 문자열이라 섹션 어휘에서 빠졌는데, 오역이 난
    문장이 바로 거기 있었다. 심판은 어휘에 있는 유일한 값 `battle`을 적을 수밖에 없었고, 수리는
    그 값을 그릇 키로 조회해 인용을 못 찾은 뒤 그 섹션 문자열 46개를 통째로 캐시에서 비웠다 —
    지적은 어느 콜에도 안 실리고 무관한 40문장이 경량 모델로 다시 번역됐다(순손실).

    두 판정(번역 대상·지적 가능 섹션)을 한 축으로 묶어 두면 이 어긋남이 원리적으로 안 생긴다.
    """
    from pipeline.materialize.models import BLOCK_TYPES
    from pipeline.materialize.schema_registry import (
        _load_schema,
        non_translatable_paths,
        view_sections,
    )

    axis = {"animeTitle", "epNum", "epTitle", "episodeAbsolute", "episodeId", "meta", "seasonId"}
    for block in sorted(BLOCK_TYPES):
        code_owned = non_translatable_paths(block)
        sections = set(view_sections(block))
        for name, spec in (_load_schema(block).get("properties") or {}).items():
            if name in axis or name in code_owned or spec.get("type") != "string":
                continue
            assert name in sections, f"{block}: 번역되는 프로즈 `{name}`이 섹션 어휘에 없다"


def test_code_owned_scalars_stay_out_of_the_section_vocabulary():
    """열거값·코드 소유 스칼라를 어휘에 두면 지적이 갈 곳 없는 자리로 샌다."""
    from pipeline.materialize.schema_registry import view_sections

    assert "note" in view_sections("battle-record")  # 프로즈 — 들어간다
    assert "imageMode" not in view_sections("character-graph")  # 렌더 모드 열거값
    assert "scope" not in view_sections("deduction-board")
    assert "block" not in view_sections("ability-table")
