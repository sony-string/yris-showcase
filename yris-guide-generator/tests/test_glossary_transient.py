"""글로서리 LLM 경계 실패 = 판정 불가(미확보와 다르다) — 기존 표기를 지우지 않는다."""

from __future__ import annotations

from dataclasses import replace

from pipeline.process.glossary import (
    GlossaryLlmUnavailable,
    MatchStage,
    Provenance,
    TermTranslation,
    match_person,
    match_term,
)
from pipeline.process.models import GlossaryEntry


class _DeadLlm:
    """경계가 죽은 LLM — 타임아웃·용량 거부."""

    def judge_person(self, surface_en, shortlist_ko):
        raise GlossaryLlmUnavailable("ReadTimeout")

    def transliterate(self, surface_en):
        raise GlossaryLlmUnavailable("ReadTimeout")

    def translate_term(self, surface_en, context=None):
        return TermTranslation(None, failed=True)


class _MuteLlm:
    """살아 있지만 못 정한 LLM — 미확보."""

    def judge_person(self, surface_en, shortlist_ko):
        return None

    def transliterate(self, surface_en):
        return None

    def translate_term(self, surface_en, context=None):
        return TermTranslation(None)


def test_a_dead_boundary_is_transient_but_an_unresolved_answer_is_not() -> None:
    dead = match_person("Zeke Yeager", [], _DeadLlm())
    assert dead.display_ko is None and dead.transient is True
    mute = match_person("Zeke Yeager", [], _MuteLlm())
    assert mute.display_ko is None and mute.transient is False
    assert match_term("Coordinate", _DeadLlm()).transient is True
    assert match_term("Coordinate", _MuteLlm()).transient is False
    # 결정적 단계로 끝난 결과·무매칭 인물(LLM 금지)은 경계를 안 타므로 일시 실패가 아니다.
    blocked = match_person("Scout Regiment", [], _DeadLlm(), llm_allowed=False)
    assert blocked.display_ko is None and blocked.transient is False


class _Observer:
    def __init__(self) -> None:
        self.marks: list[tuple[object, dict]] = []

    def mark(self, kind, **kw) -> None:
        self.marks.append((kind, kw))


class _Ctx:
    def __init__(self) -> None:
        self.observer = _Observer()


def test_a_transient_failure_keeps_the_previous_display() -> None:
    """실측(진격거 38~94): 용어 콜 13건이 429·타임아웃으로 죽자 표기가 비었고 한국어 뷰 375장이
    「정본 미확보」 검수 사유를 달았다 — 일시 실패로는 기존 표기를 지우지 않는다."""
    from pipeline.process.node import ProcessNode

    previous = GlossaryEntry(
        entity_id="42:term:coordinate",
        anime_id=42,
        surface_en="Coordinate",
        is_person=False,
        provenance=Provenance.LLM_GENERATED,
        match_stage=MatchStage.SEMANTIC,
        exposure_count=17,
        display_ko="좌표",
    )
    failed = replace(previous, display_ko=None, transient=True)
    ctx = _Ctx()
    assert ProcessNode._keeps_prior_display(failed, previous, ctx) is True
    assert ctx.observer.marks[0][1]["subject"] == "process:glossary-transient:42:term:coordinate"
    # 미확보(경계 정상)·이전 행 없음·이전 표기 없음은 종전대로 덮어쓴다.
    assert ProcessNode._keeps_prior_display(replace(failed, transient=False), previous, ctx) is False
    assert ProcessNode._keeps_prior_display(failed, None, ctx) is False
    assert ProcessNode._keeps_prior_display(failed, replace(previous, display_ko=None), ctx) is False
