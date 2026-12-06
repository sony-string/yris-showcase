"""프로젝션 결정적 테스트 — FE view 스키마 검증·진단 필드 부재·400KB·축 스탬프."""

from __future__ import annotations

from pipeline.cast import CastMember, build_cast_gate
from pipeline.materialize.models import (
    BLOCK_ABILITY_TABLE,
    BLOCK_BATTLE_RECORD,
    BLOCK_CHARACTER_GRAPH,
    BLOCK_CLUE_BOARD,
    BLOCK_DEDUCTION_BOARD,
    CLOSED_AT_SLOT,
)
from pipeline.materialize.project import (
    MAX_PAYLOAD_BYTES,
    RELATION_LINE_LEGENDS,
    DeltaAxes,
    ProjectionContext,
    project,
    stamp_delta_axes,
)
from pipeline.materialize.resolve import Resolver

from tests.support.materialize import asset, entity_name


def _clue_core():
    return {
        "clue": [
            {"title": "단서A", "seasonNumber": 1, "episodeNumber": 3, "description": "발견됨"},
        ]
    }


def _character_core():
    return {
        "characters": [
            {
                "entityId": "frieren",
                "alias": "장송의 프리렌",
                "groupTag": ["엘프"],
                "description": "마법사",
                "subDescription": [{"title": "목표", "content": "여정"}],
                "relations": [
                    {
                        "characterEntityId": "fern",
                        "typeTag": ["동료"],
                        "lineTag": "Affinity",
                        "description": "제자",
                    },
                ],
            },
            {
                "entityId": "fern",
                "alias": "제자",
                "groupTag": ["인간"],
                "description": "마법 수련생",
                "subDescription": [],
                "relations": [],
            },
        ],
        "relationType": [{"color": "#2563eb", "name": "동료"}],
        "relationLine": [{"type": "solid", "name": "호감"}],
    }


def test_project_clue_board_stamps_episode_absolute_and_validates():
    """: 프로즈 블록 프로젝션이 episodeAbsolute 스탬프 + 스키마 통과."""
    ctx = ProjectionContext(season_id=1, episode_id=3)
    result = project(BLOCK_CLUE_BOARD, _clue_core(), boundary_n=12, ctx=ctx)
    assert result.ok is True
    assert result.view["episodeAbsolute"] == 12
    assert result.view["seasonId"] == 1


def test_project_preserves_incoming_item_order_verbatim():
    """프로젝션은 항목 순서를 **재정렬하지 않는다** — 순서 권위는 상류(관련도 선별 후 재정렬).

    여기서 정렬을 한 번 더 하면 순서 규칙이 두 곳에 이중 구현되고, 노드 쪽 회귀가 프로젝션에 가려
    관측되지 않는다. 계약 순서 조항의 집행 지점은 노드 하나다.
    """
    core = {
        "clue": [
            {"title": "단서C", "seasonNumber": 1, "episodeNumber": 5, "description": "x"},
            {"title": "단서A", "seasonNumber": 1, "episodeNumber": 1, "description": "x"},
            {"title": "단서B", "seasonNumber": 1, "episodeNumber": 3, "description": "x"},
        ]
    }
    ctx = ProjectionContext(season_id=1, episode_id=3)
    result = project(BLOCK_CLUE_BOARD, core, boundary_n=12, ctx=ctx)
    assert result.ok is True
    assert [item["title"] for item in result.view["clue"]] == ["단서C", "단서A", "단서B"]


def test_project_strips_p8_diagnostic_fields():
    """: reasoning·provenance·내부 슬러그는 view에 부재(생산 시점 분리) → 스키마 통과."""
    core = _clue_core()
    core["reasoning"] = "chain of thought"  # 진단 — 실리면 additionalProperties:false 위반.
    core["clue"][0]["provenance"] = "extracted"
    core["clue"][0]["source_delta_ids"] = ["d1"]
    ctx = ProjectionContext(season_id=1, episode_id=3)
    result = project(BLOCK_CLUE_BOARD, core, boundary_n=12, ctx=ctx)
    assert result.ok is True
    assert "reasoning" not in result.view
    assert "provenance" not in result.view["clue"][0]
    assert "source_delta_ids" not in result.view["clue"][0]


def test_project_schema_reject_yields_isolation_errors():
    """스키마 불통과(선언 안 된 필드 잔존·타입 위반) = 격리(errors 비지 않음)."""
    core = {"clue": [{"title": "x", "seasonNumber": 1, "episodeNumber": 1, "extraneous": "boom"}]}
    ctx = ProjectionContext(season_id=1, episode_id=1)
    result = project(BLOCK_CLUE_BOARD, core, boundary_n=5, ctx=ctx)
    assert result.ok is False
    assert result.errors


def test_project_character_graph_resolves_names_and_validates():
    """: character-graph가 entityId를 reveal ≤ N 표시명으로 resolve + 스키마 통과."""
    names = [entity_name("frieren", "프리렌", reveal=1), entity_name("fern", "페른", reveal=1)]
    resolver = Resolver(boundary_n=12, lang="ko", names=names)
    ctx = ProjectionContext(anime_title="프리렌", season_id=1, episode_id=12)
    result = project(BLOCK_CHARACTER_GRAPH, _character_core(), boundary_n=12, ctx=ctx, resolver=resolver)
    assert result.ok is True
    names_out = {c["name"] for c in result.view["characters"]}
    assert names_out == {"프리렌", "페른"}
    assert result.view["animeTitle"] == "프리렌"


def test_project_character_graph_image_present_when_reveal_below_boundary():
    """: reveal ≤ N 이미지만 실리고 imageMode=image로 스탬프."""
    names = [entity_name("frieren", "프리렌", reveal=1)]
    assets = [asset("frieren", "character/42/frieren.img", reveal=1)]
    resolver = Resolver(boundary_n=12, lang="ko", names=names, assets=assets)
    core = {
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
    ctx = ProjectionContext(anime_title="프리렌", season_id=1, episode_id=12)
    result = project(BLOCK_CHARACTER_GRAPH, core, boundary_n=12, ctx=ctx, resolver=resolver)
    assert result.ok is True
    assert result.view["imageMode"] == "image"
    assert result.view["characters"][0]["image"] == "character/42/frieren.img"


def test_project_character_graph_drops_unresolved_character():
    """미해소 캐릭터(≤N 이름 없음)는 view에서 드롭 — 미노출 fail-safe(미래 인물 누출 차단)."""
    names = [entity_name("frieren", "프리렌", reveal=1)]  # fern은 미확정
    resolver = Resolver(boundary_n=12, lang="ko", names=names)
    ctx = ProjectionContext(anime_title="프리렌", season_id=1, episode_id=12)
    result = project(BLOCK_CHARACTER_GRAPH, _character_core(), boundary_n=12, ctx=ctx, resolver=resolver)
    assert result.ok is True
    assert {c["name"] for c in result.view["characters"]} == {"프리렌"}
    # fern으로의 관계 엣지도 드롭(미노출 인물로의 엣지 차단).
    frieren = result.view["characters"][0]
    assert frieren["relations"] == []


def _cast_gated_resolver(boundary_n: int = 12) -> Resolver:
    """출연 게이트가 발동한 resolver — 애니(본명)와 「Female Titan」(정체 별칭) 두 엔티티."""
    names = [
        entity_name("42:character:annie-leonhart", "Annie Leonhart", reveal=1),
        entity_name("42:character:female-titan", "Female Titan", reveal=1),
    ]
    gate = build_cast_gate(
        [
            CastMember(
                entity_ref="42:character:annie-leonhart",
                name_full="Annie Leonhart",
                role="SUPPORTING",
                alt_spoiler_names=("Female Titan",),
            )
        ],
        {
            "42:character:annie-leonhart": ("Annie Leonhart",),
            "42:character:female-titan": ("Female Titan",),
        },
        min_match_ratio=0.5,
    )
    return Resolver(boundary_n=boundary_n, lang="ko", names=names, cast_gate=gate)


def _annie_core() -> dict:
    return {
        "characters": [
            {
                "entityId": "42:character:annie-leonhart",
                "alias": "훈련병",
                "groupTag": ["훈련병단"],
                "description": "격투 교관급",
                "subDescription": [],
                "relations": [
                    {
                        "characterEntityId": "42:character:female-titan",
                        "typeTag": ["추적"],
                        "lineTag": "Hostility",
                        "description": "추적 대상",
                    },
                ],
            },
            {
                "entityId": "42:character:female-titan",
                "alias": "정체불명",
                "groupTag": ["거인"],
                "description": "수수께끼의 거인",
                "subDescription": [],
                "relations": [],
            },
        ],
        "relationType": [],
        "relationLine": [],
    }


def test_project_character_graph_cast_gate_drops_out_of_cast_nodes_and_edges():
    """출연 게이트 — 정체 별칭 인물은 노드도 엣지 대상도 되지 않는다(중복·정체 노드 차단).

    별칭 인물의 사실은 레지스트리·프로즈에 남고 관계도에서만 빠진다 — reveal 게이팅(언제
    보이나)과 별개의 「누가 인물인가」 축이다.
    """
    resolver = _cast_gated_resolver()
    ctx = ProjectionContext(anime_title="진격의 거인", season_id=1, episode_id=12)
    result = project(BLOCK_CHARACTER_GRAPH, _annie_core(), boundary_n=12, ctx=ctx, resolver=resolver)
    assert result.ok is True
    assert {c["name"] for c in result.view["characters"]} == {"Annie Leonhart"}
    assert result.view["characters"][0]["relations"] == []  # 게이트 드롭 인물로의 엣지도 차단
    assert resolver.cast_drops == ("42:character:female-titan",)  # 조용한 드롭 금지(관측 기록)


def test_project_character_graph_cast_gate_off_keeps_previous_behavior():
    """게이트 미주입(출연 목록 없는 작품)은 종전 동작 그대로 — reveal 축만 걸린다."""
    names = [
        entity_name("42:character:annie-leonhart", "Annie Leonhart", reveal=1),
        entity_name("42:character:female-titan", "Female Titan", reveal=1),
    ]
    resolver = Resolver(boundary_n=12, lang="ko", names=names)
    ctx = ProjectionContext(anime_title="진격의 거인", season_id=1, episode_id=12)
    result = project(BLOCK_CHARACTER_GRAPH, _annie_core(), boundary_n=12, ctx=ctx, resolver=resolver)
    assert result.ok is True
    assert {c["name"] for c in result.view["characters"]} == {"Annie Leonhart", "Female Titan"}


def test_project_character_graph_no_image_mode_when_no_images():
    """이미지 하나도 없으면 imageMode 부재(텍스트 전용 모드)."""
    names = [entity_name("frieren", "프리렌", reveal=1), entity_name("fern", "페른", reveal=1)]
    resolver = Resolver(boundary_n=12, lang="ko", names=names)
    ctx = ProjectionContext(anime_title="프리렌", season_id=1, episode_id=12)
    result = project(BLOCK_CHARACTER_GRAPH, _character_core(), boundary_n=12, ctx=ctx, resolver=resolver)
    assert "imageMode" not in result.view


def test_project_oversize_payload_flags_isolation():
    """: 400KB 초과 payload는 oversize 격리(compaction 상한 초과)."""
    big = "가" * (MAX_PAYLOAD_BYTES)
    core = {"clue": [{"title": "x", "seasonNumber": 1, "episodeNumber": 1, "description": big}]}
    ctx = ProjectionContext(season_id=1, episode_id=1)
    result = project(BLOCK_CLUE_BOARD, core, boundary_n=5, ctx=ctx)
    assert result.oversize is True
    assert result.ok is False


# ── 능력정리 3열 고정(QC-3) ───────────────────────────────
def _ability_core():
    return {
        "block": "BLOCK · 능력 정리",
        "rows": [
            {"userEntityId": "frieren", "ability": "조르트라크", "description": "공격 마법."},
            {"userEntityId": "aura", "ability": "천칭 아우슈라겐"},  # 설명 근거 없음
        ],
    }


def test_project_ability_table_fixes_three_columns_and_resolves_the_user():
    """: (사용자·능력·설명) 3열 고정 — 사용자는 엔티티 resolve 표시명, 스키마 통과."""
    names = [entity_name("frieren", "프리렌", reveal=1), entity_name("aura", "아우라", reveal=1)]
    resolver = Resolver(boundary_n=12, lang="ko", names=names)
    ctx = ProjectionContext(season_id=1, episode_id=12)
    result = project(BLOCK_ABILITY_TABLE, _ability_core(), boundary_n=12, ctx=ctx, resolver=resolver)
    assert result.ok is True
    assert [row["user"] for row in result.view["rows"]] == ["프리렌", "아우라"]
    assert all(set(row) == {"user", "ability", "description"} for row in result.view["rows"])


def test_project_ability_table_keeps_rows_without_evidence_with_an_empty_description():
    """: 근거 없는 설명은 **빈칸 유지·행 보존** — 모델 지식으로 채우지 않는다(모델 사전지식 근거 금지)."""
    names = [entity_name("frieren", "프리렌", reveal=1), entity_name("aura", "아우라", reveal=1)]
    resolver = Resolver(boundary_n=12, lang="ko", names=names)
    ctx = ProjectionContext(season_id=1, episode_id=12)
    result = project(BLOCK_ABILITY_TABLE, _ability_core(), boundary_n=12, ctx=ctx, resolver=resolver)
    assert len(result.view["rows"]) == 2  # 설명 미확보 행이 사라지지 않는다
    assert result.view["rows"][1]["description"] == ""


def test_project_ability_table_drops_generated_columns():
    """: 자동 생성 열 0 — 작품별 가변 열이 상류에 실려도 게시 계약은 3열이다."""
    names = [entity_name("frieren", "프리렌", reveal=1)]
    resolver = Resolver(boundary_n=12, lang="ko", names=names)
    core = {"rows": [{"userEntityId": "frieren", "ability": "조르트라크", "속성": "공격", "등급": "S"}]}
    ctx = ProjectionContext(season_id=1, episode_id=12)
    result = project(BLOCK_ABILITY_TABLE, core, boundary_n=12, ctx=ctx, resolver=resolver)
    assert result.ok is True  # 가변 열이 남았으면 additionalProperties:false로 격리됐을 것
    assert set(result.view["rows"][0]) == {"user", "ability", "description"}


def test_project_ability_table_drops_rows_whose_user_is_not_yet_revealed():
    """미해소 사용자(≤N 이름 없음) 행은 드롭 — 이름 없는 능력 행이 미래 인물을 흘리지 않는다(게이팅 회귀
    금지)."""
    names = [entity_name("frieren", "프리렌", reveal=1)]  # aura는 미확정
    resolver = Resolver(boundary_n=12, lang="ko", names=names)
    ctx = ProjectionContext(season_id=1, episode_id=12)
    result = project(BLOCK_ABILITY_TABLE, _ability_core(), boundary_n=12, ctx=ctx, resolver=resolver)
    assert [row["user"] for row in result.view["rows"]] == ["프리렌"]


# ── 전투 종료 회차(fold 판정 소비) ────────────────────────────────────
def _battle_payload(**extra):
    item = {
        "title": "쉘즈 타운 전투",
        "titleSub": "해군 기지",
        "place": "쉘즈 타운",
        "cause": "처형 저지",
        "sidesLabel": "대치",
        "sides": [{"name": "조로", "forces": [{"role": "검사", "members": ["조로"]}]}],
        "result": "모건 패배",
        "aftermath": ["모건 체포"],
    }
    return {"note": "", "battle": [item], **extra}


def _axes(first_ordinal: int = 2) -> DeltaAxes:
    return DeltaAxes(season=1, episode_ordinal=3, in_season_episode=3, first_ordinal=first_ordinal)


def test_battle_end_episode_comes_from_the_fold_closure():
    """종료 회차는 fold 판정이다 — 종료 슬롯이 있으면 그 값이 계약 필드로 찍힌다."""
    stamped = stamp_delta_axes(
        BLOCK_BATTLE_RECORD, _battle_payload(**{CLOSED_AT_SLOT: 3}), _axes()
    )
    assert (stamped["battle"][0]["startEp"], stamped["battle"][0]["endEp"]) == (2, 3)


def test_battle_end_episode_stays_null_while_the_battle_is_open():
    """종료 판정이 없으면 null(계약 허용 — 진행 중 표기). 없는 종료를 지어내지 않는다."""
    stamped = stamp_delta_axes(BLOCK_BATTLE_RECORD, _battle_payload(), _axes())
    assert stamped["battle"][0]["endEp"] is None


def test_battle_closure_slot_never_reaches_the_view():
    """종료 슬롯은 내부 축이다 — 뷰에 남으면 계약 밖 필드로 격리된다."""
    ctx = ProjectionContext(season_id=1, episode_id=3)
    core = stamp_delta_axes(BLOCK_BATTLE_RECORD, _battle_payload(**{CLOSED_AT_SLOT: 3}), _axes())
    result = project(BLOCK_BATTLE_RECORD, core, boundary_n=3, ctx=ctx)
    assert result.ok is True
    assert CLOSED_AT_SLOT not in result.view
    assert result.view["battle"][0]["endEp"] == 3


def test_battle_closure_slot_is_stripped_even_when_it_bypasses_the_axis_stamp():
    """축 스탬프를 타지 않은 payload가 와도 슬롯은 뷰로 새지 않는다(생산 시점 분리 백스톱)."""
    ctx = ProjectionContext(season_id=1, episode_id=3)
    core = _battle_payload(**{CLOSED_AT_SLOT: 3})
    core["battle"][0].update({"startEp": 2, "endEp": 3})
    result = project(BLOCK_BATTLE_RECORD, core, boundary_n=3, ctx=ctx)
    assert result.ok is True
    assert CLOSED_AT_SLOT not in result.view


# ── 추론 보드 대상(scope) 제거 ────────────────────────────────────────
def _board_core(**extra):
    return {
        "columns": {
            "fact": [{"title": "조로가 붙잡혔다"}],
            "evidence": [{"title": "처형대"}],
            "suspicion": [],
        },
        **extra,
    }


def test_deduction_board_view_drops_the_extraction_only_scope():
    """보드 대상은 추출 전용 축 — 여러 delta를 합친 뷰에 마지막 대상만 남는 오도를 막는다."""
    ctx = ProjectionContext(season_id=1, episode_id=3)
    result = project(BLOCK_DEDUCTION_BOARD, _board_core(scope="조로"), boundary_n=3, ctx=ctx)
    assert result.ok is True
    assert "scope" not in result.view
    assert result.view["meta"] == {"fact": 1, "evidence": 1, "suspicion": 0}


def test_an_empty_deduction_board_fills_its_required_columns_through_the_schema_ref():
    """보드 열은 계약에서 `$ref`로 정의된다 — 접힌 항목이 0건인 경계(블리치 1화)도 빈 4열로 성립해야 한다.
    `$ref`를 못 따라가면 `columns`가 `{}`로 남아 schema_reject 격리 → 한국어 판까지 원천 없음으로 막힌다."""
    ctx = ProjectionContext(season_id=1, episode_id=1)
    empty = project(BLOCK_DEDUCTION_BOARD, {}, boundary_n=1, ctx=ctx)
    assert empty.ok is True
    assert empty.view["columns"] == {"fact": [], "evidence": [], "suspicion": []}
    assert empty.view["meta"] == {"fact": 0, "evidence": 0, "suspicion": 0}

    only_inference = {"columns": {"inference": [{"title": "추론"}]}}
    partial = project(BLOCK_DEDUCTION_BOARD, only_inference, boundary_n=1, ctx=ctx)
    assert partial.ok is True
    assert partial.view["columns"]["inference"] == [{"title": "추론"}]
    assert partial.view["columns"]["fact"] == []


# ── 관계선 범례 도출 ─────────────────────────────────────────────────
def _graph_core(*relations):
    return {
        "characters": [
            {
                "entityId": "frieren",
                "alias": "장송의 프리렌",
                "groupTag": ["엘프"],
                "description": "마법사",
                "subDescription": [],
                "relations": list(relations),
            },
            {
                "entityId": "fern",
                "alias": "제자",
                "groupTag": ["인간"],
                "description": "마법 수련생",
                "subDescription": [],
                "relations": [],
            },
        ]
    }


def _graph_result(*relations):
    names = [entity_name("frieren", "프리렌", reveal=1), entity_name("fern", "페른", reveal=1)]
    resolver = Resolver(boundary_n=12, lang="ko", names=names)
    # 레인이 만드는 실제 컨텍스트처럼 뷰 언어를 스탬프한다 — 미상('')의 범례 폴백은 원어(en)다.
    ctx = ProjectionContext(anime_title="프리렌", season_id=1, episode_id=12, lang="ko")
    return project(
        BLOCK_CHARACTER_GRAPH, _graph_core(*relations), boundary_n=12, ctx=ctx, resolver=resolver
    )


def test_relation_type_legend_is_derived_from_the_edge_tags():
    """관계 종류 범례는 간선 태그 집합이 곧 정의다 — 계약 필수인데 비어 있으면 범례가 못 그려진다."""
    result = _graph_result(
        {
            "characterEntityId": "fern",
            "typeTag": ["동료", "스승"],
            "lineTag": "Affinity",
            "description": "제자",
        }
    )
    assert result.ok is True
    assert [t["name"] for t in result.view["relationType"]] == ["동료", "스승"]
    assert all(t["color"].startswith("#") for t in result.view["relationType"])


def test_relation_type_legend_excludes_the_emotion_keys_owned_by_the_line_legend():
    """감정 축 4종은 선 범례의 몫이라 색 범례에서 뺀다(같은 뜻을 두 범례가 나눠 갖지 않게)."""
    result = _graph_result(
        {
            "characterEntityId": "fern",
            "typeTag": ["동료", "호감"],
            "lineTag": "Affinity",
            "description": "제자",
        }
    )
    assert [t["name"] for t in result.view["relationType"]] == ["동료"]


def test_relation_type_color_is_stable_for_the_same_tag_across_views():
    """같은 태그는 언제나 같은 색 — 등장 순서로 나눠 주면 회차마다 범례 색이 흔들린다."""
    first = _graph_result(
        {
            "characterEntityId": "fern",
            "typeTag": ["동료"],
            "lineTag": "Affinity",
            "description": "제자",
        }
    )
    second = _graph_result(
        {"characterEntityId": "fern", "tag": ["스승", "동료"], "description": "제자"}
    )
    assert _legend_color(first.view, "동료") == _legend_color(second.view, "동료")


def _legend_color(view, name: str) -> str:
    return next(t["color"] for t in view["relationType"] if t["name"] == name)


def test_relation_type_legend_drops_tags_of_edges_removed_by_the_reveal_gate():
    """범례는 뷰에 남은 간선만 반영한다 — 드롭된 엣지의 태그가 범례에 남으면 없는 선의 색이 뜬다."""
    names = [entity_name("frieren", "프리렌", reveal=1)]  # fern 미확정 → 그 엣지는 드롭
    resolver = Resolver(boundary_n=12, lang="ko", names=names)
    ctx = ProjectionContext(anime_title="프리렌", season_id=1, episode_id=12)
    core = _graph_core({"characterEntityId": "fern", "tag": ["동료"], "description": "제자"})
    result = project(BLOCK_CHARACTER_GRAPH, core, boundary_n=12, ctx=ctx, resolver=resolver)
    assert result.view["relationType"] == []


def test_relation_line_legend_is_the_fixed_emotion_table():
    """관계선 범례는 계약이 닫아 둔 열거값 4종의 고정 표다(간선마다 달라지는 값이 아니다)."""
    result = _graph_result(
        {
            "characterEntityId": "fern",
            "typeTag": ["동료"],
            "lineTag": "Affinity",
            "description": "제자",
        }
    )
    assert result.ok is True
    assert result.view["relationLine"] == [
        {"type": style, "name": name} for style, name in RELATION_LINE_LEGENDS["ko"]
    ]


# ── 간선 두 축(관계 종류·감정) 합성 ────────────────────────────────────
def _edge(*, types, emotion, target="fern"):
    return {
        "characterEntityId": target,
        "typeTag": list(types),
        "lineTag": emotion,
        "description": "제자",
    }


def test_an_edge_carries_both_the_relationship_kind_and_the_emotion():
    """두 축이 다 실려야 FE가 간선 색(종류)과 선 모양(감정)을 정한다 — 한 축만이면 못 그린다."""
    result = _graph_result(_edge(types=["동료"], emotion="Affinity"))
    assert result.ok is True
    assert result.view["characters"][0]["relations"][0]["tag"] == ["동료", "호감"]


def test_the_emotion_label_follows_the_view_language_not_the_translator():
    """감정 라벨은 정본 값에서 결정적으로 만든다 — 번역기가 만들면 범례 이름과 대응이 끊긴다."""
    names = [
        entity_name("frieren", "Frieren", reveal=1, lang="en"),
        entity_name("fern", "Fern", reveal=1, lang="en"),
    ]
    resolver = Resolver(boundary_n=12, lang="en", names=names)
    ctx = ProjectionContext(anime_title="Frieren", season_id=1, episode_id=12, lang="en")
    result = project(
        BLOCK_CHARACTER_GRAPH,
        _graph_core(_edge(types=["Companion"], emotion="Hostility")),
        boundary_n=12,
        ctx=ctx,
        resolver=resolver,
    )
    assert result.ok is True
    assert result.view["characters"][0]["relations"][0]["tag"] == ["Companion", "Hostility"]


def test_every_one_of_the_four_emotions_lands_on_its_own_legend_label():
    """네 값이 각자 다른 라벨로 간다 — 대응이 뭉치면 서로 다른 관계가 같은 선으로 그려진다."""
    seen = {}
    for emotion in ("Affinity", "Hostility", "Neutral", "Mixed"):
        result = _graph_result(_edge(types=["동료"], emotion=emotion))
        assert result.ok is True
        seen[emotion] = result.view["characters"][0]["relations"][0]["tag"][-1]
    assert seen == {
        "Affinity": "호감",
        "Hostility": "적대",
        "Neutral": "중립",
        "Mixed": "복합",
    }
    assert len(set(seen.values())) == 4


def test_an_emotion_word_written_into_the_kind_axis_is_moved_back_to_its_own_slot():
    """감정 낱말은 감정 축 하나로만 센다 — 종류로도 세면 색 범례에 감정이 항목으로 뜬다."""
    result = _graph_result(_edge(types=["적", "적대"], emotion="Hostility"))
    assert result.ok is True
    assert result.view["characters"][0]["relations"][0]["tag"] == ["적", "적대"]
    assert [t["name"] for t in result.view["relationType"]] == ["적"]


def test_an_edge_extracted_before_the_two_axes_existed_is_isolated_not_invented():
    """축 이전 delta는 감정을 지어내지 않고 격리한다 — 없는 사실을 코드가 고르면 그건 거짓이다."""
    result = _graph_result(
        {"characterEntityId": "fern", "tag": ["Enemy"], "description": "제자"}
    )
    assert result.ok is False
    assert any("tag" in error for error in result.errors)


def test_the_extraction_only_axes_never_reach_the_view():
    """두 축은 추출 어휘다 — 뷰에 남으면 계약의 additionalProperties가 그 뷰를 통째로 격리한다."""
    result = _graph_result(_edge(types=["동료"], emotion="Affinity"))
    edge = result.view["characters"][0]["relations"][0]
    assert "typeTag" not in edge
    assert "lineTag" not in edge


def test_relation_legends_fall_back_to_the_source_language_for_an_unknown_lang():
    """라벨 표가 없는 언어의 범례 폴백은 원어(en)다 — 한국어 폴백은 그 언어 화면의 KO 오염이다."""
    from pipeline.materialize.project import build_relation_legend, compose_relation_tags

    view = {
        "characters": [
            {"name": "Hero", "relations": [
                {"characterName": "Rival", "typeTag": ["Rival"], "lineTag": "Hostility",
                 "description": "foe"},
            ]},
        ],
    }
    compose_relation_tags(view, lang="ja")
    build_relation_legend(view, lang="ja")

    en_labels = {name for _, name in RELATION_LINE_LEGENDS["en"]}
    assert view["characters"][0]["relations"][0]["tag"] == ["Rival", "Hostility"]
    assert {e["name"] for e in view["relationLine"]} == en_labels


def test_closed_relation_types_map_to_language_labels_and_free_label_passes_through():
    """닫힌 관계 어휘는 뷰 언어 라벨로 결정적으로 옮겨지고(family→가족/Family), 철거된 자유
    라벨은 구 delta에 남아 있어도 걷어낸다(계약 additionalProperties=false 격리 방지)."""
    from pipeline.materialize.project import compose_relation_tags

    def _graph(lang):
        view = {
            "characters": [
                {
                    "name": "유지",
                    "relations": [
                        {
                            "characterName": "스쿠나",
                            "typeTag": ["pact"],
                            "lineTag": "Hostility",
                            "label": "vessel and the curse within",
                            "description": "d",
                        }
                    ],
                }
            ]
        }
        compose_relation_tags(view, lang)
        return view["characters"][0]["relations"][0]

    ko = _graph("ko")
    assert ko["tag"][0] == "계약"
    assert "label" not in ko  # 철거된 자유 라벨 — 구 delta 잔존분도 뷰로 나가지 않는다.
    en = _graph("en")
    assert en["tag"][0] == "Pact"


def test_an_empty_battle_record_gets_an_empty_note_but_a_filled_one_missing_its_note_is_rejected():
    """전투 기록 빈 상태(전투 0건)만 빈 안내문으로 성립한다 — 전투가 있는데 안내문이 빠졌으면 상류 결함이라
    채우지 않고 계약 위반으로 격리된다."""
    ctx = ProjectionContext(season_id=1, episode_id=1)
    empty = project(BLOCK_BATTLE_RECORD, {}, boundary_n=1, ctx=ctx)
    assert empty.ok is True
    assert empty.view == {"battle": [], "note": ""}

    battle = {
        "title": "Ambush",
        "titleSub": "",
        "place": "Forest",
        "cause": "",
        "sidesLabel": "",
        "sides": [],
        "result": "",
        "aftermath": [],
        "startEp": 3,
        "endEp": None,
    }
    filled = project(BLOCK_BATTLE_RECORD, {"battle": [battle]}, boundary_n=3, ctx=ctx)
    assert filled.ok is False
    assert any("note" in err for err in filled.errors)


def test_the_empty_state_note_does_not_spread_to_blocks_that_must_not_be_empty():
    """빈 상태 안내문은 전투 기록 한정이다 — 항상 나와야 하는 블록의 스칼라 결손은 그대로 격리 사유다."""
    from pipeline.materialize.models import BLOCK_EPISODE_SUMMARY

    ctx = ProjectionContext(season_id=1, episode_id=1)
    result = project(BLOCK_EPISODE_SUMMARY, {}, boundary_n=1, ctx=ctx)
    assert result.ok is False
    assert any("synopsisText" in err for err in result.errors)
