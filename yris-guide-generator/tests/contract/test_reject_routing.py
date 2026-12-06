"""반려 라우팅 + 글로서리 교정 계약 — 쓰기 계약 ②(케이스 12·13·16).

반려 = draft 강등 UPDATE + review_command INSERT 단일 트랜잭션(판정 유실 방지). 스포일러 의심은
즉시 published→hidden(soft-hide). 글로서리 교정은 이름·용어 교정 명령 적재 → 부분 재물질화.
"""

from __future__ import annotations

from datetime import UTC, datetime

from tests.support.publish_fixtures import (
    glossary_row,
    make_contract_store,
    view_row,
)

_AT = datetime(2026, 7, 22, 17, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"


def test_reject_demotes_to_draft_and_enqueues_review_command_in_one_transaction() -> None:
    # 케이스 12: admin 반려(유형=번역 재실행) → draft 강등 + review_command 적재(후속 잡이 소화).
    store, job_store = make_contract_store()
    row = view_row(boundary_n=2, status="validated")
    store.put_view(row)

    command_id, demoted = store.reject_views(
        [row.key.as_dict()], "retranslate", _ACTOR, target_key=row.key.as_dict(), at=_AT
    )

    assert demoted == (row.key,)
    assert store.get_view(row.key).status == "draft"  # 강등.
    # review_command 적재(단일 트랜잭션 — 강등과 함께) — 파이프라인이 후속 증분 잡에서 소화.
    unfulfilled = job_store.unfulfilled_commands(row.key.anime_id)
    assert [c.command_id for c in unfulfilled] == [command_id]
    assert unfulfilled[0].command_type == "retranslate"


def test_spoiler_reject_soft_hides_published_view_immediately() -> None:
    # 케이스 13: published 뷰 스포일러 의심 → 즉시 published→hidden(soft-hide).
    store, job_store = make_contract_store()
    row = view_row(boundary_n=2, status="published")
    store.put_view(row)

    command_id, demoted = store.reject_views(
        [row.key.as_dict()], "soft_hide", _ACTOR, target_key=row.key.as_dict(), at=_AT
    )

    assert demoted == (row.key,)
    assert store.get_view(row.key).status == "hidden"
    assert job_store.unfulfilled_commands(row.key.anime_id)[0].command_type == "soft_hide"
    assert command_id is not None


def test_spoiler_reject_soft_hides_a_regenerated_view_whose_row_fell_back_to_draft() -> None:
    # 재생성 뒤 도착한 스포일러 반려도 게시본을 내린다 — 종전에는 published 행이 없어 0행 거부였다.
    store, job_store = make_contract_store()
    row = view_row(boundary_n=3, status="draft", input_hash="hash-v2", published_at=_AT)
    store.put_view(row)

    command_id, demoted = store.reject_views(
        [row.key.as_dict()], "soft_hide", _ACTOR, target_key=row.key.as_dict(), at=_AT
    )

    assert demoted == (row.key,)
    assert store.get_view(row.key).status == "hidden"
    assert job_store.unfulfilled_commands(row.key.anime_id)[0].command_type == "soft_hide"
    assert command_id is not None


def test_glossary_correction_enqueues_name_term_command_with_display_ko_correction() -> None:
    # 케이스 16: admin이 v_glossary에서 표기 교정 INSERT → review_command(이름·용어 교정) 적재.
    store, job_store = make_contract_store()
    gl = glossary_row(entity_id="jjk:gojo", lang="ko", anime_id=42, provenance="llm-generated")
    store.put_glossary(gl)

    command_id = store.enqueue_review_command(
        "glossary_correct",
        target_key={"entity_id": "jjk:gojo", "lang": "ko"},
        actor_name=_ACTOR,
        correction={"display_ko": "고죠 사토루"},  # 수기 사전 교정값(FR-8).
        at=_AT,
    )

    # anime_id는 glossary 행에서 해소되어 review_command에 적재(부분 재물질화로 반영).
    unfulfilled = job_store.unfulfilled_commands(42)
    assert [c.command_id for c in unfulfilled] == [command_id]
    cmd = unfulfilled[0]
    assert cmd.command_type == "glossary_correct"
    assert cmd.target_key == {"entity_id": "jjk:gojo", "lang": "ko"}
    assert cmd.correction == {"display_ko": "고죠 사토루"}
