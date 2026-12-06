"""`-m pg` 적합성 — 계약 표면 어댑터(`contracts.store_pg`)의 실 PostgreSQL 왕복.

결정적 스위트가 검증하는 것은 상태 머신·승계 판정의 **결정 경로**(인메모리 기판)이고, 여기서
검증하는 것은 그 경로가 실 스키마·실 계약 함수 위에서도 같은 값을 돌려주는가다. 특히 재물질화
쓰기(`PostgresViewStore`)와 게시 상태 쓰기가 **같은 행**을 다루므로, 두 어댑터를 한 DB에서 이어
붙였을 때만 드러나는 것이 있다:

  - 데이터-only 재물질화가 승인 이력을 보존한 채 draft로 내려놓고, 승계 판정이 그 뷰를 재승인 없이
    승격 큐로 되돌리는가(이 배선이 없으면 링크 승인·회차명 교정마다 전건 재승인이 붙는다).
  - 재수리 스탬프가 살아남아 하네스 재채점을 강제하고, 그 재채점이 낸 신호가 승계 판정의 입력이
    되는가(두 축이 끊기면 수리로 지운 결함이 clean 신호를 달고 다시 게시된다).

YRIS_TEST_PG_DSN 미설정 시 전량 skip.
"""

from __future__ import annotations

import os
from dataclasses import replace as dc_replace
from datetime import UTC, datetime

import pytest
from contracts.store import ViewKey as ContractViewKey
from contracts.store_pg import PostgresContractStore
from contracts.succession import ChangeCause, SuccessionInput, SuccessionOutcome, command_cause
from pipeline.materialize.models import STACKED, MaterializedView, ViewStatus
from pipeline.materialize.models import ViewKey as MaterializeViewKey
from pipeline.materialize.store_pg import PostgresViewStore
from pipeline.store_pg_base import PgDatabase

from tests.support.pg_store_fixtures import (
    create_store_database,
    drop_store_database,
    live_precondition,
    truncate_all,
)

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")

ANIME = 42
BOUNDARY = 5
LANG = "ko"
BLOCK = "episode-summary"
ACTOR = "김검수"
NOW = datetime(2026, 8, 3, 12, 0, tzinfo=UTC)
LATER = datetime(2026, 8, 3, 13, 0, tzinfo=UTC)


@pytest.fixture(scope="module")
def store_dsn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    pytest.importorskip("psycopg")
    reason = live_precondition(_DSN)
    if reason:
        pytest.skip(reason)
    dsn = create_store_database(_DSN)
    yield dsn
    drop_store_database(_DSN)


@pytest.fixture
def db(store_dsn):
    truncate_all(store_dsn)
    database = PgDatabase(dsn=store_dsn)
    yield database
    database.close()


def _key() -> dict[str, object]:
    return {"anime_id": ANIME, "boundary_n": BOUNDARY, "lang": LANG, "block_type": BLOCK}


def _contract_key() -> ContractViewKey:
    return ContractViewKey(ANIME, BOUNDARY, LANG, BLOCK)


def _view(*, input_hash: str = "h1", **kw) -> MaterializedView:
    """물질화 산출 뷰 — 게이트 통과분(0016 기본값이 fail-closed라 명시 지정이 전제)."""
    return MaterializedView(
        key=MaterializeViewKey(anime_id=ANIME, boundary_n=BOUNDARY, lang=LANG, block_type=BLOCK),
        status=ViewStatus.DRAFT.value,
        input_hash=input_hash,
        prose_input_hash="prose-h1",  # 프로즈 불변 = 데이터-only 변경 경로
        payload={"view": {"blockType": BLOCK}},
        gate1_passed=True,
        gate2_passed=True,
        **kw,
    )


def _approve(views: PostgresViewStore, store: PostgresContractStore, view: MaterializedView) -> None:
    """산출 → 게이트 통과 전이 → 사람 승인까지(승계 시나리오의 공통 선행).

    원어(EN) 형제는 승인 계열로 세운다 — ko 승인의 동반 가드(0156)가 요구한다. approved_at은
    비워 둬 승격 큐 단정에 끼지 않는다(큐는 스탬프 필수).
    """
    views.write_view(view)
    store.db.execute(
        "INSERT INTO materialized_view (anime_id, boundary_n, lang, block_type, status, payload,"
        " input_hash, gate1_passed, gate2_passed)"
        " VALUES (%s, %s, 'en', %s, 'approved', %s::jsonb, %s, true, true)",
        (ANIME, BOUNDARY, BLOCK, '{"view": {"body": "src"}}', "h1-src"),
    )
    assert store.validate_view(_key(), at=NOW) is True
    assert store.promote_views([_key()], "approved", ACTOR, at=NOW).transitioned == (_contract_key(),)


def _human_data_only_change() -> SuccessionInput:
    """링크 확정 소화발 재물질화 — 변경 원인 전부 사람 판정분, 새 신호 0."""
    return SuccessionInput(
        prior_status="approved",
        change_causes=(command_cause("song_link_confirm"),),
        new_signals=frozenset(),
    )


def test_data_only_regeneration_returns_to_the_promotion_queue_without_reapproval(db) -> None:
    views, store = PostgresViewStore(db), PostgresContractStore(db)
    _approve(views, store, _view())

    # 데이터-only 재물질화 — 승인 이력 보존·draft 강등(산출이 달라야 새 판이 선다).
    views.write_view(dc_replace(_view(input_hash="h2"), payload={"view": {"rev": "h2"}}))
    assert [r.status for r in store.review_queue(ANIME) if r.lang == "ko"] == ["draft"]
    assert store.promotion_queue(ANIME) == []  # 승계 적용 전에는 승격 대상이 아니다.

    decision = store.apply_succession(_key(), _human_data_only_change(), at=LATER)

    assert decision.outcome is SuccessionOutcome.SUCCEED
    queue = store.promotion_queue(ANIME)
    assert [(r.input_hash, r.is_succession, r.approved_at) for r in queue] == [("h2", True, LATER)]


def test_a_published_view_survives_a_data_only_regeneration_without_reapproval(db) -> None:
    # 정상 운영에서 뷰 대다수는 approved가 아니라 published에 머문다 — 그 상태를 승계에서 빼면
    # 데이터-only 변경마다 전건 재승인이 붙는다(자동 승계가 없애려던 부담 그 자체).
    views, store = PostgresViewStore(db), PostgresContractStore(db)
    _approve(views, store, _view())
    assert store.promote_views([_key()], "published", ACTOR, at=NOW).transitioned == (_contract_key(),)

    views.write_view(_view(input_hash="h2"))
    decision = store.apply_succession(
        _key(),
        SuccessionInput(
            prior_status="published",
            change_causes=(ChangeCause.from_kind("meta-correction"),),
            new_signals=frozenset(),
        ),
        at=LATER,
    )

    assert decision.outcome is SuccessionOutcome.SUCCEED
    # 재게시 대기 = approved. 새 payload가 올라갈 때까지 직전 게시본이 계속 서빙된다.
    assert [r.is_succession for r in store.promotion_queue(ANIME)] == [True]


def test_a_machine_retranslation_marks_the_source_derived_succession_on_the_row(db) -> None:
    # A-2 실 스키마 왕복 — 원천 상태 갈래 승계가 approved 착지 + 기계 승계 표식(0155 raw)을 남긴다.
    views, store = PostgresViewStore(db), PostgresContractStore(db)
    _approve(views, store, _view())

    views.write_view(_view(input_hash="h2"))
    decision = store.apply_succession(
        _key(),
        SuccessionInput(
            prior_status="approved",
            change_causes=(ChangeCause.from_kind("extracted"),),  # 기계 원인 — A-2 없이는 재승인 요구
            new_signals=frozenset(),
            source_status="approved",
        ),
        at=LATER,
    )

    assert decision.outcome is SuccessionOutcome.SUCCEED
    assert decision.from_source is True
    row = db.fetchone(
        "SELECT status, is_succession, succession_from_source FROM materialized_view"
        " WHERE lang = 'ko' ORDER BY version DESC LIMIT 1"
    )
    assert (row["status"], row["is_succession"], row["succession_from_source"]) == (
        "approved", True, True,
    )

    # 표식은 is_succession과 짝으로 다음 판에 승계된다(따로 놀면 「승계인데 유래 미상」 행이 선다).
    views.write_view(_view(input_hash="h3"))
    inherited = db.fetchone(
        "SELECT is_succession, succession_from_source FROM materialized_view"
        " WHERE lang = 'ko' ORDER BY version DESC LIMIT 1"
    )
    assert (inherited["is_succession"], inherited["succession_from_source"]) == (True, True)

    # 사람 해소분 승계는 같은 행 위에서 표식을 **끈다** — from_source를 무시하고 succeeded만 보면
    # 여기서 true가 남아 감사 축이 죽는다(공진리 방지: 같은 좌표에 두 갈래를 잇달아 태운다).
    human = store.apply_succession(_key(), _human_data_only_change(), at=LATER)
    assert human.outcome is SuccessionOutcome.SUCCEED
    assert human.from_source is False
    row3 = db.fetchone(
        "SELECT status, is_succession, succession_from_source FROM materialized_view"
        " WHERE lang = 'ko' ORDER BY version DESC LIMIT 1"
    )
    assert (row3["status"], row3["is_succession"], row3["succession_from_source"]) == (
        "approved", True, False,
    )


def test_a_new_risk_signal_after_regeneration_keeps_the_view_out_of_the_queue(db) -> None:
    views, store = PostgresViewStore(db), PostgresContractStore(db)
    _approve(views, store, _view())

    views.write_view(_view(input_hash="h2", signal_harness=True))
    decision = store.apply_succession(
        _key(),
        SuccessionInput(
            prior_status="approved",
            change_causes=(command_cause("song_link_confirm"),),
            new_signals=frozenset({"signal_harness"}),
        ),
        at=LATER,
    )

    assert decision.outcome is SuccessionOutcome.DEMOTE
    assert [r.status for r in store.review_queue(ANIME) if r.lang == "ko"] == ["draft"]
    assert store.promotion_queue(ANIME) == []  # 사람 미검토분 게시 0.


def test_a_repaired_view_that_fails_rescoring_is_denied_the_approval_succession(db) -> None:
    # 재수리 스탬프는 하네스 재채점을 강제하는 축이고(물질화 소유), 그 재채점이 낸 신호는 승인 승계
    # 판정의 입력이다. 두 축이 실 행 위에서 이어져야 수리로 지운 결함이 clean 신호로 되살아나지 않는다.
    views, store = PostgresViewStore(db), PostgresContractStore(db)
    _approve(views, store, _view(harness_repair_rounds=1))

    views.write_view(_view(input_hash="h2", harness_repair_rounds=1, signal_harness=True))
    decision = store.apply_succession(
        _key(),
        SuccessionInput(
            prior_status="approved",
            change_causes=(command_cause("song_link_confirm"),),
            new_signals=frozenset({"signal_harness"}),
        ),
        at=LATER,
    )

    assert decision.outcome is SuccessionOutcome.DEMOTE
    assert views.get_view(_view().key).harness_repair_rounds == 1  # 스탬프는 재물질화를 넘어 남는다.
    assert store.promotion_queue(ANIME) == []


def test_soft_hide_reaches_a_regenerated_view_whose_row_fell_back_to_draft(db) -> None:
    # 게시본은 서빙 중인데 행만 draft로 내려앉은 구간 — 스포일러 반려가 이 구간에서 0행이면 안 된다.
    views, store = PostgresViewStore(db), PostgresContractStore(db)
    _approve(views, store, _view())
    store.promote_views([_key()], "published", ACTOR, at=NOW)
    views.write_view(_view(input_hash="h2"))

    command_id, demoted = store.reject_views(
        [_key()], "soft_hide", ACTOR, target_key=_key(), at=LATER
    )

    assert demoted == (_contract_key(),)
    assert [r.status for r in store.review_queue(ANIME) if r.lang == "ko"] == ["hidden"]
    assert command_id is not None


def test_reject_demotes_and_enqueues_the_command_in_one_transaction(db) -> None:
    views, store = PostgresViewStore(db), PostgresContractStore(db)
    _approve(views, store, _view())

    command_id, demoted = store.reject_views(
        [_key()], "retranslate", ACTOR, target_key=_key(), reason="오역", at=NOW
    )

    assert demoted == (_contract_key(),)
    assert [r.status for r in store.review_queue(ANIME) if r.lang == "ko"] == ["draft"]
    row = db.fetchone(
        "SELECT command_type, anime_id FROM review_command WHERE command_id = %s", (command_id,)
    )
    assert (row["command_type"], row["anime_id"]) == ("retranslate", ANIME)


def test_publish_ceiling_reads_the_published_boundary_and_drops_when_the_view_is_hidden(db) -> None:
    views, store = PostgresViewStore(db), PostgresContractStore(db)
    _approve(views, store, _view())
    store.promote_views([_key()], "published", ACTOR, at=NOW)

    assert store.max_published_boundary(ANIME) == BOUNDARY

    store.promote_views([_key()], "hidden", ACTOR, at=LATER)

    assert store.max_published_boundary(ANIME) is None  # 게시분 0 = 상한 없음.


def test_registration_adapter_round_trips_through_the_named_argument_call(db) -> None:
    """등록 표면 왕복 — 어댑터의 명명 인자 호출이 실 함수에서 성립한다(음원 선언 생략·명시 양쪽).

    이 표면은 병렬 작업의 교차 공백으로 프로덕션 어댑터에서 통째로 빠져 있던 자리다(표면 일치
    테스트가 재발을 막고, 이 왕복이 호출 형태 자체를 못 박는다). 생략 호출은 함수 기본값('none')에
    떨어져야 한다 — 어댑터가 NULL을 지어내면 어휘 검증에 걸린다.
    """
    store = PostgresContractStore(db)
    ids = [{"season": 1, "media_id": 21}]
    assert store.register_onboarding_config(
        ANIME, "onepiece.fandom.com", ["episode-summary"], ids, actor_name=ACTOR, at=NOW
    )
    row = db.fetchone(
        "SELECT music_source, anilist_media_ids FROM onboarding_config WHERE anime_id = %s",
        (ANIME,),
    )
    assert row["music_source"] == "none"  # 생략 = 함수 기본값(어댑터가 값을 지어내지 않는다)
    assert row["anilist_media_ids"] == ids
    # 재등록(전체 덮어쓰기) + 명시 선언 — 같은 어댑터 경로로 어휘 값이 앉는다.
    assert store.register_onboarding_config(
        ANIME,
        "onepiece.fandom.com",
        ["episode-summary", "music-releases"],
        ids,
        tmdb_series_id=37854,
        source_toggles={"subs": True, "anilist_image": False},
        music_source="wiki_catalog",
        actor_name=ACTOR,
        at=LATER,
    )
    row = db.fetchone(
        "SELECT music_source, tmdb_series_id FROM onboarding_config WHERE anime_id = %s", (ANIME,)
    )
    assert row["music_source"] == "wiki_catalog"
    assert row["tmdb_series_id"] == 37854


def test_subtitle_surfaces_read_through_the_production_adapter(db) -> None:
    """부재 확인 큐·파생 신호 읽기 2종 — SQL 뷰만 있고 어댑터 메서드가 없던 교차 공백의 왕복."""
    store = PostgresContractStore(db)
    db.execute(
        "INSERT INTO subtitle_absence_issue (anime_id, source, episode_ordinal, candidate_count,"
        " marker, is_confirmed) VALUES (%s, 'subs', 2, 1, 'no_candidate_files', false)",
        (ANIME,),
    )
    db.execute(
        "INSERT INTO subtitle_derive_status (anime_id, episode_ordinal, status, is_fallback,"
        " is_buffer, sentinel_names_masked, isolated, recall_signal, recall_ratio,"
        " recall_signal_ratio, dialogue_line_count, fact_count, track, marker)"
        " VALUES (%s, 3, 'ok', false, false, false, false, true, 0.01, 0.02, 400, 4, 'sdh', "
        "'recall_signal')",
        (ANIME,),
    )
    absence = store.subtitle_absence_queue(ANIME)
    assert [(r.episode_ordinal, r.candidate_count, r.marker) for r in absence] == [
        (2, 1, "no_candidate_files")
    ]
    # 대응이 아직 없으면 링크만 빈다 — 행이 사라지면 확인 대기분을 볼 곳이 없어진다.
    assert (absence[0].source_entry, absence[0].source_entry_url) == ("", "")
    signals = store.subtitle_derive_signals(ANIME)
    assert [(r.episode_ordinal, r.recall_signal, r.dialogue_line_count) for r in signals] == [
        (3, True, 400)
    ]
    assert signals[0].recall_ratio == pytest.approx(0.01)


def test_absence_queue_joins_the_persisted_source_entry_link(db) -> None:
    """어드민이 부재를 확정하려면 소스를 열어야 한다 — 그 진입점이 큐 행에 실려 온다."""
    store = PostgresContractStore(db)
    db.execute(
        "INSERT INTO subtitle_source_entry (anime_id, source, entry, entry_url, season, file_count)"
        " VALUES (%s, 'subs', 'Show 2nd Season', 'https://subs.example/entry/101', 2, 11)",
        (ANIME,),
    )
    db.execute(
        "INSERT INTO subtitle_absence_issue (anime_id, source, episode_ordinal, candidate_count,"
        " marker, is_confirmed, entry)"
        " VALUES (%s, 'subs', 13, 0, 'no_candidate_files', false, 'Show 2nd Season')",
        (ANIME,),
    )

    row = store.subtitle_absence_queue(ANIME)[0]

    assert row.source_entry == "Show 2nd Season"
    assert row.source_entry_url == "https://subs.example/entry/101"


# ── 사람 수정본 보존 — 승계 접점을 PG 위에 그대로 세운다 ─────────────────
def _succession_views(views: PostgresViewStore, store: PostgresContractStore, causes):
    from pipeline.store_bridge import SuccessionApplyingViewStore, view_store_prior_source

    return SuccessionApplyingViewStore(
        inner=views,
        surface=store,
        prior=view_store_prior_source(views),
        causes=lambda: causes,
        clock=lambda: LATER,
    )


def test_a_machine_rewrite_over_a_published_edit_stacks_without_touching_the_published_row(db) -> None:
    """잡 원인이 사람 명령뿐이어도(다른 뷰의 교정) 교정본 위 기계 산출은 비활성 판으로만 쌓인다 —
    게시 중인 교정본의 상태·승격 큐는 그대로고, 쌓인 판은 승인 대기로 판 목록에 보인다."""
    from pipeline.store_bridge import SuccessionCauses

    views, store = PostgresViewStore(db), PostgresContractStore(db)
    _approve(views, store, _view())
    assert store.promote_views([_key()], "published", ACTOR, at=NOW).transitioned == (_contract_key(),)
    edited = dc_replace(views.get_view(_view().key), payload={"view": {"rev": "사람"}}, admin_edited=True)
    decorated = _succession_views(views, store, SuccessionCauses(causes=(command_cause("delta_correct"),)))
    decorated.write_view(edited)  # 교정본 — 사람 원인으로 승인을 잇는다
    db.execute(
        "UPDATE materialized_view SET status = 'published' WHERE anime_id = %s AND lang = %s AND version = 2",
        (ANIME, LANG),
    )

    wrote = decorated.write_view(dc_replace(_view(input_hash="h2"), payload={"view": {"rev": "기계"}}))

    assert wrote is STACKED
    assert decorated.stacked == [_view().key]
    versions = [v for v in store.view_versions(ANIME) if v.lang == LANG]
    assert [(v.version, v.is_active, v.status, v.admin_edited) for v in versions] == [
        (1, False, "published", False),
        (2, True, "published", True),
        (3, False, "validated", False),
    ]
    assert store.promotion_queue(ANIME) == []  # 쌓인 판은 승격 큐에 오르지 않는다
    assert [r.status for r in store.review_queue(ANIME) if r.lang == LANG] == ["published"]


def test_a_retranslation_over_a_translation_edit_closes_the_source_branch_on_postgres(db) -> None:
    """원어가 승인 계열이어도 번역 대표 판이 사람 수정본이면 기계 재번역은 승인을 잇지 않는다."""
    from pipeline.store_bridge import SuccessionCauses

    views, store = PostgresViewStore(db), PostgresContractStore(db)
    _approve(views, store, _view())
    decorated = _succession_views(views, store, SuccessionCauses())
    decorated.write_view(
        dc_replace(views.get_view(_view().key), payload={"view": {"rev": "사람"}}, admin_edited=True)
    )
    applied_before = len(decorated.applied)

    machine = dc_replace(_view(input_hash="h2"), payload={"view": {"rev": "기계"}})
    assert decorated.write_view(machine) is STACKED

    versions = {v.version: v for v in store.view_versions(ANIME) if v.lang == LANG}
    assert versions[3].status == "validated"
    assert versions[3].is_active is False
    assert versions[2].status == "approved"  # 교정본은 원어 승인으로 이어받은 상태 그대로
    assert decorated.applied[applied_before:] == []


def test_a_retranslation_under_an_edited_source_awaits_reapproval_on_postgres(db) -> None:
    """원어 대표 판이 사람 수정본이면 기계 재번역은 원어 승인을 잇지 않는다 — 대표가 되되 승인 대기."""
    from pipeline.store_bridge import SuccessionCauses

    views, store = PostgresViewStore(db), PostgresContractStore(db)
    _approve(views, store, _view())
    db.execute(
        "UPDATE materialized_view SET admin_edited = true WHERE anime_id = %s AND lang = 'en'", (ANIME,)
    )
    decorated = _succession_views(views, store, SuccessionCauses())

    assert decorated.write_view(dc_replace(_view(input_hash="h2"), payload={"view": {"rev": "기계"}})) is True

    versions = {v.version: v for v in store.view_versions(ANIME) if v.lang == LANG}
    assert (versions[2].is_active, versions[2].status) == (True, "validated")
    assert [(a.decision.outcome, a.decision.from_source) for a in decorated.applied] == [
        (SuccessionOutcome.NO_SUCCESSION, False)
    ]
    assert store.promotion_queue(ANIME) == []
