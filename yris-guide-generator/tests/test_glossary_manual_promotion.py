"""수기 사전 승격 — 어드민이 등재한 표면이 실제로 글로서리 행이 되는가.

행이 되는 입구는 넷인데(레지스트리 인물·비인물 엔티티·별칭·스윕 후보) 전부 엔티티이거나 후보를
도는 루프다. 사전 값을 읽는 자리도 그 루프 안에만 있어서, 둘 중 어느 것도 아닌 표면은 등재해도
조회조차 닿지 않았다 — 사전 테이블에 행만 앉고 글로서리는 그대로였다. 그 문을 여는 자리를 여기서
잠근다(문은 하나뿐이어야 한다 — 기계 추출이 이 경로를 쓰면 후보 자격 심사를 우회하는 뒷문이 된다).
"""

from __future__ import annotations

from pipeline.process.glossary import (
    MatchStage,
    Provenance,
    build_manual_dict_entries,
    term_entity_id,
)
from pipeline.process.models import GlossaryEntry, ManualTermRecord

_ANIME = 113415


def _row(surface: str, ko: str, *, withdrawn: bool = False) -> ManualTermRecord:
    from datetime import UTC, datetime

    return ManualTermRecord(
        anime_id=_ANIME,
        surface_en=surface,
        surface_key=surface.lower().replace(" ", ""),
        display_ko=ko,
        withdrawn_at=datetime(2026, 8, 28, tzinfo=UTC) if withdrawn else None,
        withdrawn_by="김민우" if withdrawn else None,
    )


def _entry(surface: str, ko: str) -> GlossaryEntry:
    return GlossaryEntry(
        entity_id=term_entity_id(_ANIME, surface),
        anime_id=_ANIME,
        surface_en=surface,
        is_person=False,
        provenance=Provenance.LLM_GENERATED,
        match_stage=MatchStage.SEMANTIC,
        exposure_count=1,
        display_ko=ko,
    )


def test_a_registered_surface_becomes_a_row_without_passing_candidate_screening():
    """후보 자격을 묻지 않는다 — 그 심사는 기계 추출용이고 사람이 타이핑한 표면은 대상이 아니다.

    실측: 직함 「Principal」은 문장 중간 대문자 실증이 0건이고(영어 산문은 직함을 이름에 붙일 때만
    대문자로 쓴다) 소문자 비율이 일반어 임계에 걸리며 등장 회차도 하나라, 세 축 전부로 떨어져
    후보가 되지 못한다. 기계가 원리적으로 못 잡는 축이다.
    """
    (entry,) = build_manual_dict_entries(_ANIME, [_row("Principal", "학장")], [], [])

    assert entry.surface_en == "Principal"
    assert entry.display_ko == "학장"
    assert entry.is_person is False  # 용어 행 — 이름 노출 정책 축이 아니다
    assert entry.match_stage is MatchStage.MANUAL_DICT
    assert entry.provenance is Provenance.EXACT_MATCH
    assert entry.entity_id == term_entity_id(_ANIME, "Principal")


def test_a_surface_another_builder_already_covered_is_not_promoted_twice():
    """행은 엔티티당 하나가 저장 쪽 유일성 축이다 — 중복 승격은 그 축을 깨뜨린다."""
    covered = [_entry("Ryomen Sukuna", "료멘 스쿠나")]
    rows = [_row("Ryomen Sukuna", "양면 스쿠나"), _row("Principal", "학장")]

    promoted = build_manual_dict_entries(_ANIME, rows, covered, [])

    assert [e.surface_en for e in promoted] == ["Principal"]


def test_a_withdrawn_registration_is_not_promoted():
    """사전 읽기는 어드민 표면과 같은 것이라 물린 행도 싣는다 — 소비 쪽이 걸러야 한다.

    안 거르면 어드민이 무른 표기가 다음 잡에서 그대로 되살아나고, 그 표기는 계층 최우선이라 어떤
    후속 판정으로도 밀려나지 않는다.
    """
    rows = [_row("Principal", "학장", withdrawn=True), _row("Jujutsu Tech", "주술고전")]

    promoted = build_manual_dict_entries(_ANIME, rows, [], [])

    assert [e.surface_en for e in promoted] == ["Jujutsu Tech"]

