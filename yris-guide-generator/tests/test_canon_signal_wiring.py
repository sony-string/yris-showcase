"""정본 신호 배선 — 현지화 정본 규율의 관측이 산출 자리에서 사라지지 않고 사유 행까지 닿는가.

종전 상태: `localize_payload`가 미수렴·복수 후보·문체를 냈는데 레인 산출이 그것을 받지 않아
호출이 끝나는 순간 사라졌다. 등재끼리의 모순은 함수만 있고 부르는 곳이 없었다. 저장이 없으니
계약 뷰도 없고, 어드민 화면에서는 그 축이 통째로 빈자리였다.

여기 테스트는 ① 번역 경로가 네 축을 전부 내는가 ② 사유 코드가 「먼저 손댈 곳」을 가리키는가
③ 뷰 조립이 위험 신호 없이도 그 관측을 사유 행으로 남기는가 ④ 수렴하면 그 행이 사라지는가를 본다.
"""

from __future__ import annotations

import pytest
from pipeline.materialize.config import MaterializeConfig
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import BLOCK_CLUE_BOARD, GlossaryRow, ViewKey
from pipeline.materialize.node import RenderPrompts, assemble_view
from pipeline.materialize.review_reason import (
    CANON_AMBIGUOUS,
    CANON_MISS,
    CANON_REGISTRY_CONFLICT,
    CANON_STYLE,
    CANON_UNRESOLVED,
    REASON_CANON,
    CanonSignals,
    InMemoryViewReviewReasonSink,
    canon_reason,
)

from tests.support.materialize import FixtureLlm, InMemoryMaterializeRepo, delta

_MODEL_ID = (("generation", "gemini-3.5-flash"), ("scoring", "gemini-3.1-pro"))
_KEY = ViewKey(21, 5, "ko", BLOCK_CLUE_BOARD)


def _row(entity_id: str, surface_en: str, display_ko: str | None) -> GlossaryRow:
    return GlossaryRow(
        entity_id=entity_id, anime_id=21, lang="ko", surface_en=surface_en, display_ko=display_ko
    )


_SHELLS_TOWN = _row("21:term:shellstown", "Shells Town", "셸즈 타운")
_BATTLE = _row("21:battle:skirmish", "Skirmish at Shells Town", "쉘즈 타운 해군 기지에서의 충돌")
_PISTOL = _row("21:ability:gomu-gomu-no-pistol", "Gomu Gomu no Pistol", "고무고무 피스톨")
_HELMEPPO = _row("21:character:helmeppo", "Helmeppo", "헤르메포")
_HELMEFO = _row("21:character:helmefo", "Helmefo", "헬메포")
_UNRESOLVED = _row("21:term:grandline", "Grand Line", None)


def _config() -> MaterializeConfig:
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


def _clue_repo(*, title: str, description: str, glossary_rows: list[GlossaryRow]):
    payload = {"clue": [{"title": title, "description": description}]}
    return InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CLUE_BOARD, n=3, anime_id=21, payload=payload)],
        glossary_rows=glossary_rows,
    )


def _assemble(repo, sink, *, llm):
    localizer = Localizer(llm, model="gemini-3.5-flash")
    return assemble_view(
        _KEY,
        repo=repo,
        config=_config(),
        localizer=localizer,
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
        reason_sink=sink,
    )


# ── ① 번역 경로가 네 축을 전부 낸다 ────────────────────────────────
def test_localize_reports_registry_conflicts_alongside_the_prose_signals() -> None:
    """등재끼리의 모순은 프로즈가 아니라 **글로서리 행**을 고쳐야 하는 축 — 함수만 있고 부르는 곳이 없었다."""
    llm = FixtureLlm(table={"a": "충돌이 있었다."})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    result = localizer.localize_payload(
        {"text": "a"}, block=BLOCK_CLUE_BOARD, glossary_rows=[_SHELLS_TOWN, _BATTLE]
    )
    assert result.canon_conflicts == (
        ("쉘즈 타운 해군 기지에서의 충돌", "셸즈 타운 해군 기지에서의 충돌"),
    )
    assert result.ok is True  # 편집 품질 축 — 게시를 막지 않는다.


def test_localize_leaves_the_conflict_axis_empty_when_the_registry_agrees_with_itself() -> None:
    """모순이 없으면 낼 것이 없다 — 빈 관측을 신호로 위장하지 않는다."""
    llm = FixtureLlm(table={"a": "충돌이 있었다."})
    localizer = Localizer(llm, model="gemini-3.5-flash")
    result = localizer.localize_payload(
        {"text": "a"}, block=BLOCK_CLUE_BOARD, glossary_rows=[_SHELLS_TOWN, _HELMEPPO]
    )
    assert result.canon_conflicts == ()


# ── ② 사유 코드는 먼저 손댈 곳을 가리킨다 ──────────────────────────
@pytest.mark.parametrize(
    ("signals", "expected"),
    [
        (CanonSignals(misses=(("Gomu Gomu no Pistol", "고무고무 피스톨"),)), CANON_MISS),
        (CanonSignals(misses=(("Grand Line", ""),)), CANON_UNRESOLVED),
        (CanonSignals(ambiguous=("헤르메포", "헬메포")), CANON_AMBIGUOUS),
        (CanonSignals(conflicts=(("쉘즈 타운", "셸즈 타운"),)), CANON_REGISTRY_CONFLICT),
        (CanonSignals(style_endings=("습니다",)), CANON_STYLE),
    ],
    ids=["miss", "unresolved", "ambiguous", "registry-conflict", "style"],
)
def test_the_canon_code_names_the_axis_the_reviewer_touches_first(
    signals: CanonSignals, expected: str
) -> None:
    reason = canon_reason(_KEY, signals)
    assert reason is not None
    assert (reason.kind, reason.code) == (REASON_CANON, expected)


def test_an_unfollowed_canon_outranks_every_other_axis() -> None:
    """정본이 있는데 안 따른 표기가 먼저다 — 그것만이 재번역으로 수렴하는 축이다."""
    signals = CanonSignals(
        misses=(("Gomu Gomu no Pistol", "고무고무 피스톨"), ("Grand Line", "")),
        ambiguous=("헤르메포",),
        style_endings=("습니다",),
        conflicts=(("쉘즈 타운", "셸즈 타운"),),
    )
    reason = canon_reason(_KEY, signals)
    assert reason is not None
    assert reason.code == CANON_MISS


def test_a_clean_localization_leaves_no_canon_reason() -> None:
    """정본대로 나갔다는 사실은 사유 없음이다 — 빈 행으로 큐를 채우지 않는다."""
    assert canon_reason(_KEY, CanonSignals()) is None


def test_the_canon_detail_keeps_every_axis_and_the_readable_lines() -> None:
    """코드 하나로 접느라 나머지 축을 버리면 화면에서 그 축이 통째로 사라진다."""
    reason = canon_reason(
        _KEY,
        CanonSignals(
            misses=(("Gomu Gomu no Pistol", "고무고무 피스톨"), ("Grand Line", "")),
            ambiguous=("헤르메포",),
            style_endings=("습니다",),
            conflicts=(("쉘즈 타운 해군 기지에서의 충돌", "셸즈 타운 해군 기지에서의 충돌"),),
        ),
    )
    assert reason is not None
    assert reason.detail["misses"] == [
        {"surface_en": "Gomu Gomu no Pistol", "canon": "고무고무 피스톨"},
        {"surface_en": "Grand Line", "canon": ""},
    ]
    assert reason.detail["ambiguous"] == ["헤르메포"]
    assert reason.detail["style_endings"] == ["습니다"]
    assert reason.detail["conflicts"] == [
        {"canon": "쉘즈 타운 해군 기지에서의 충돌", "converged": "셸즈 타운 해군 기지에서의 충돌"}
    ]
    assert reason.detail["lines"] == [
        "미수렴 Gomu Gomu no Pistol → 고무고무 피스톨",
        "정본 미확보 Grand Line",
        "복수 후보 헤르메포",
    ]


# ── ③ 뷰 조립이 관측을 사유 행으로 남긴다 ──────────────────────────
def test_the_view_records_a_canon_reason_without_any_risk_signal() -> None:
    """정본 관측에 대응하는 위험 신호 칸이 없다(게시를 막지 않으므로) — 사유 행이 유일한 표면이다."""
    repo = _clue_repo(
        title="Gomu Gomu no Pistol",
        description="He used Gomu Gomu no Pistol.",
        glossary_rows=[_PISTOL],
    )
    llm = FixtureLlm(
        table={
            "Gomu Gomu no Pistol": "고무고무 총",
            "He used Gomu Gomu no Pistol.": "그는 고무고무 총을 썼습니다.",
        }
    )
    sink = InMemoryViewReviewReasonSink()
    outcome = _assemble(repo, sink, llm=llm)

    reason = sink.reason_of(_KEY, REASON_CANON)
    assert reason is not None
    assert reason.code == CANON_MISS
    assert reason.detail["misses"] == [
        {"surface_en": "Gomu Gomu no Pistol", "canon": "고무고무 피스톨"}
    ]
    assert reason.detail["style_endings"] == ["습니다"]
    # 참고 축이다 — 뷰 행의 위험 신호도 격리 마커도 이 관측 때문에 서지 않는다.
    assert outcome.record.signal_isolation is False
    assert outcome.record.isolation_marker is None


def test_the_registry_conflict_rides_along_on_every_view_of_that_anime() -> None:
    """등재 모순은 등재 집합만 보고 나오는 값이라 뷰마다 같다 — 고칠 자리는 등재 검수 큐다."""
    repo = _clue_repo(
        title="Skirmish at Shells Town",
        description="It happened at Shells Town.",
        glossary_rows=[_SHELLS_TOWN, _BATTLE],
    )
    llm = FixtureLlm(
        table={
            "Skirmish at Shells Town": "셸즈 타운 해군 기지에서의 충돌",
            "It happened at Shells Town.": "셸즈 타운에서 벌어졌다.",
        }
    )
    sink = InMemoryViewReviewReasonSink()
    _assemble(repo, sink, llm=llm)

    reason = sink.reason_of(_KEY, REASON_CANON)
    assert reason is not None
    assert reason.detail["conflicts"] == [
        {"canon": "쉘즈 타운 해군 기지에서의 충돌", "converged": "셸즈 타운 해군 기지에서의 충돌"}
    ]


def test_a_converged_view_carries_no_canon_reason() -> None:
    """번역이 정본대로 나가고 등재가 자기모순이 없으면 남길 것이 없다."""
    repo = _clue_repo(
        title="Helmeppo",
        description="Helmeppo fled.",
        glossary_rows=[_HELMEPPO],
    )
    llm = FixtureLlm(table={"Helmeppo": "헤르메포", "Helmeppo fled.": "헤르메포가 달아났다."})
    sink = InMemoryViewReviewReasonSink()
    _assemble(repo, sink, llm=llm)
    assert sink.reason_of(_KEY, REASON_CANON) is None


def test_a_reconverged_view_drops_the_stale_canon_reason() -> None:
    """사유는 뷰 행과 같은 수명이다 — 수렴한 뒤에도 옛 관측이 남으면 화면이 거짓말을 한다."""
    sink = InMemoryViewReviewReasonSink()
    drifted = _clue_repo(
        title="Helmeppo", description="Helmeppo fled.", glossary_rows=[_HELMEPPO]
    )
    _assemble(
        drifted,
        sink,
        llm=FixtureLlm(table={"Helmeppo": "헬메포", "Helmeppo fled.": "헬메포가 달아났습니다."}),
    )
    assert sink.reason_of(_KEY, REASON_CANON) is not None

    _assemble(
        drifted,
        sink,
        llm=FixtureLlm(
            table={"Helmeppo": "헤르메포", "Helmeppo fled.": "헤르메포가 달아났다."}
        ),
    )
    assert sink.reason_of(_KEY, REASON_CANON) is None


def test_an_english_view_records_no_canon_reason() -> None:
    """정본 규율은 한국어 표기 축이다 — en 레인에는 관측 자체가 없다(빈 값을 지어내지 않는다)."""
    repo = _clue_repo(
        title="Gomu Gomu no Pistol",
        description="He used Gomu Gomu no Pistol.",
        glossary_rows=[_PISTOL],
    )
    sink = InMemoryViewReviewReasonSink()
    localizer = Localizer(FixtureLlm(), model="gemini-3.5-flash")
    en_key = ViewKey(21, 5, "en", BLOCK_CLUE_BOARD)
    assemble_view(
        en_key,
        repo=repo,
        config=_config(),
        localizer=localizer,
        model_identity=_MODEL_ID,
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
        reason_sink=sink,
    )
    assert sink.reason_of(en_key, REASON_CANON) is None


def test_colliding_canons_are_reported_without_choosing_one() -> None:
    """골격이 같은 정본이 둘이면 치환 자격을 잃는다 — 조용히 한쪽으로 모으지 않고 관측으로 낸다."""
    repo = _clue_repo(
        title="Helmeppo",
        description="Helmeppo fled.",
        glossary_rows=[_HELMEPPO, _HELMEFO],
    )
    llm = FixtureLlm(table={"Helmeppo": "헤르메포", "Helmeppo fled.": "헤르메포가 달아났다."})
    sink = InMemoryViewReviewReasonSink()
    _assemble(repo, sink, llm=llm)

    reason = sink.reason_of(_KEY, REASON_CANON)
    assert reason is not None
    assert reason.detail["ambiguous"] == ["헤르메포", "헬메포"]


def test_a_registered_term_without_a_canon_is_told_apart_from_an_unfollowed_one() -> None:
    """「정본이 없다」와 「정본을 안 따랐다」는 검수자가 손대는 곳이 다르다."""
    repo = _clue_repo(
        title="Grand Line",
        description="They entered the Grand Line.",
        glossary_rows=[_UNRESOLVED],
    )
    llm = FixtureLlm(
        table={"Grand Line": "그랜드 라인", "They entered the Grand Line.": "그들은 위대한 항로에 들어섰다."}
    )
    sink = InMemoryViewReviewReasonSink()
    _assemble(repo, sink, llm=llm)

    reason = sink.reason_of(_KEY, REASON_CANON)
    assert reason is not None
    assert reason.code == CANON_UNRESOLVED
    assert reason.detail["misses"] == [{"surface_en": "Grand Line", "canon": ""}]
