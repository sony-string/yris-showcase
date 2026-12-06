"""뷰 저장 슬롯 — 인메모리 구현의 왕복·전 컬럼 교체·후보 모수 표면(브리지 위임 포함).

대상: `pipeline.store_bridge.InMemoryViewStore` + `MaterializeRepositoryBridge`의 슬롯 위임.
같은 표면의 PG 구현(`pipeline.materialize.store_pg.PostgresViewStore`) 왕복은 `-m pg` 적합성
스위트가 실 스키마 위에서 본다(`tests/contract/test_pg_pipeline_stores.py`).
"""

from __future__ import annotations

from dataclasses import replace

from pipeline.materialize.models import (
    BLOCK_CHARACTER_GRAPH,
    BLOCK_EPISODE_SUMMARY,
    LANG_EN,
    LANG_KO,
    STACKED,
    MaterializedView,
    ViewKey,
    ViewStatus,
)
from pipeline.store_bridge import InMemoryViewStore, MaterializeRepositoryBridge

_ANIME = 42


def _key(boundary: int = 1, lang: str = LANG_EN, block: str = BLOCK_EPISODE_SUMMARY) -> ViewKey:
    return ViewKey(anime_id=_ANIME, boundary_n=boundary, lang=lang, block_type=block)


def _view(key: ViewKey, *, input_hash: str = "h1", **kw) -> MaterializedView:
    return MaterializedView(
        key=key,
        status=ViewStatus.DRAFT.value,
        input_hash=input_hash,
        prose_input_hash=f"prose-{input_hash}",
        # 입력이 다르면 산출도 다르다 — 같은 산출은 새 판을 쌓지 않으므로(write_view no-op) 판 축을 보는
        # 테스트가 재물질화를 흉내 내려면 본문이 입력 해시를 따라 달라져야 한다.
        payload={"view": {"blockType": key.block_type, "rev": input_hash}},
        **kw,
    )


def _bridge(store: InMemoryViewStore) -> MaterializeRepositoryBridge:
    from pipeline.collect.store import InMemoryCollectStore
    from pipeline.extract.store import InMemoryDeltaStore
    from pipeline.store_bridge import ProcessTables
    from pipeline.subtitle.store_memory import InMemorySubtitleStore
    from registry.store import InMemoryRegistryStore

    return MaterializeRepositoryBridge(
        delta_store=InMemoryDeltaStore(),
        registry=InMemoryRegistryStore(),
        collect=InMemoryCollectStore(),
        process=ProcessTables(),
        subtitle=InMemorySubtitleStore(),
        ordinals=lambda _a: [1, 2],
        blocks=(),
        view_store=store,
    )


def test_written_view_round_trips_with_every_field() -> None:
    store = InMemoryViewStore()
    key = _key()
    view = _view(key, signal_forward_bleed=True, gate2_passed=True, isolation_marker="quarantine")
    store.write_view(view)

    stored = store.get_view(key)
    assert stored == view


def test_absent_key_reads_as_none_without_inventing_a_row() -> None:
    store = InMemoryViewStore()
    assert store.get_view(_key(boundary=9)) is None
    assert store.stored_input_hash(_key(boundary=9)) is None


def test_second_write_of_the_same_key_replaces_materialize_owned_columns() -> None:
    """재쓰기 = 물질화 소유 컬럼 교체 — 옛 신호·격리 마커가 남지 않는다(PG upsert와 같은 의미론)."""
    store = InMemoryViewStore()
    key = _key()
    store.write_view(_view(key, signal_isolation=True, isolation_marker="materialize_fail"))
    store.write_view(_view(key, input_hash="h2"))

    stored = store.get_view(key)
    assert stored.input_hash == "h2"
    assert stored.isolation_marker is None
    assert stored.signal_isolation is False
    assert len(store.markers()) == 1


def test_rematerialize_preserves_publish_history_and_demotes_status_to_draft() -> None:
    """재물질화 = 게시 이력(승인·게시·검역 확인) 보존 + draft 강등.

    물질화 레코드는 게시 컬럼을 기본값으로 들고 오므로, 전 컬럼 교체면 어드민이 쓴 이력이
    조용히 지워진다 — 강등은 하되 감사 기록은 남긴다(자동 승계 판정은 게시 슬라이스 소관).
    """
    store = InMemoryViewStore()
    key = _key()
    approved = replace(
        _view(key),
        status="approved",
        approved_at="2026-07-30T00:00:00Z",
        published_at="2026-07-30T01:00:00Z",
        is_succession=True,
        released_by=7,
        released_at="2026-07-30T02:00:00Z",
        quarantine_confirmed_by=8,
        quarantine_confirmed_at="2026-07-30T03:00:00Z",
    )
    store.write_view(approved)
    store.write_view(_view(key, input_hash="h2"))  # 재물질화 산출 — 게시 컬럼은 기본값

    stored = store.get_view(key)
    assert stored.input_hash == "h2"
    assert stored.status == ViewStatus.DRAFT.value  # 내용이 바뀐 뷰는 재검토 대상
    assert stored.approved_at == "2026-07-30T00:00:00Z"
    assert stored.published_at == "2026-07-30T01:00:00Z"
    assert stored.is_succession is True
    assert stored.released_by == 7
    assert stored.released_at == "2026-07-30T02:00:00Z"
    assert stored.quarantine_confirmed_by == 8
    assert stored.quarantine_confirmed_at == "2026-07-30T03:00:00Z"


def test_stored_input_hash_reads_the_full_input_hash_of_the_stored_row() -> None:
    store = InMemoryViewStore()
    store.write_view(_view(_key(), input_hash="full-hash"))
    assert store.stored_input_hash(_key()) == "full-hash"


def test_markers_list_the_key_tuple_of_every_stored_view() -> None:
    store = InMemoryViewStore()
    keys = [_key(), _key(lang=LANG_KO), _key(boundary=2, block=BLOCK_CHARACTER_GRAPH)]
    for key in keys:
        store.write_view(_view(key))

    assert sorted(store.markers()) == sorted(
        (k.anime_id, k.boundary_n, k.lang, k.block_type) for k in keys
    )


def test_bridge_delegates_the_owned_table_surface_to_its_slot() -> None:
    """브리지의 뷰 4표면은 슬롯 위임 — 상류 읽기는 그대로 두고 저장 매체만 갈린다."""
    store = InMemoryViewStore()
    bridge = _bridge(store)
    key = _key()
    bridge.write_view(_view(key, input_hash="via-bridge"))

    assert store.get_view(key) is not None  # 슬롯에 실제로 들어갔다
    assert bridge.get_view(key) == store.get_view(key)
    assert bridge.stored_input_hash(key) == "via-bridge"
    assert bridge.view_markers() == store.markers()


def test_bridge_without_an_injected_slot_still_stores_in_memory() -> None:
    """슬롯 미주입 = 인메모리 기본(결정적 조립·구조 E2E 기판이 그대로 선다)."""
    store = InMemoryViewStore()
    bridge = replace(_bridge(store), view_store=InMemoryViewStore())
    bridge.write_view(_view(_key()))

    assert bridge.view_markers() == [(_ANIME, 1, LANG_EN, BLOCK_EPISODE_SUMMARY)]
    assert store.markers() == []  # 주입한 슬롯이 아니라 자기 기본 슬롯에 썼다


def _card_row(episode: int = 4) -> dict:
    return {
        "view_path": "worldMemo.0",
        "fold_key": "k",
        "fact_path": "worldMemo.0",
        "episode_ordinal": episode,
        "sources": [{"fold_key": "k", "episode_ordinal": 1, "fact_path": "worldMemo.0", "fields": {}}],
    }


def test_card_sources_are_pinned_to_the_active_version_and_copied_to_the_translation() -> None:
    """PG 곁표와 같은 거동 — 쓰는 순간의 활성 판에 묶이고, 번역은 원어 활성 판의 행만 옮겨 싣는다."""
    store = InMemoryViewStore()
    en, ko = _key(lang=LANG_EN), _key(lang=LANG_KO)
    store.put_card_sources(en, [_card_row()])
    assert store.card_sources(en) == []  # 활성 판이 없으면 묶을 판도 없다

    store.write_view(_view(en))
    store.write_view(_view(ko))
    store.write_view(_view(ko, input_hash="h-ko-2"))
    _bridge(store).put_card_sources(en, [_card_row()])
    _bridge(store).copy_card_sources(en, ko)

    assert store.card_sources(en)[0]["view_version"] == 1
    assert store.card_sources(ko)[0]["view_version"] == 2

    store.write_view(_view(en, input_hash="h2"))  # 원어가 다시 만들어졌고 그 판의 출처는 아직 없다
    store.copy_card_sources(en, ko)

    assert store.card_sources(ko)[0]["view_version"] == 2  # 번역 행은 자기 판에 맞는 채로 남는다


# ── 같은 산출은 새 판을 쌓지 않는다(재승인·대표 판 변경 폐색) ─────────────────
def test_write_view_with_the_same_output_keeps_the_active_version_and_refreshes_its_recipe() -> None:
    """입력 해시·제조 기록만 다르고 산출이 같으면 판도 상태도 그대로 — 제조 축만 제자리 갱신.

    판이 쌓이면 승계 판정이 다시 돌고 대표 판이 바뀌어, 바뀐 것 없는 뷰를 어드민이 다시 승인한다
    (10-13 체인소 맨: 번역 재조립 102장 중 85장이 본문·해시 전부 그대로인데 새 판).
    """
    store = InMemoryViewStore()
    key = _key(lang=LANG_KO)
    first = replace(_view(key), status="approved", approved_at="2026-10-13T00:00:00Z")
    assert store.write_view(first) is True
    again = replace(
        _view(key, input_hash="h1-next"),
        payload=dict(first.payload),
        build_recipe={"rubric": "claude-sonnet-5|r1"},
        judge_input_digest="jid-2",
    )

    assert store.write_view(again) is False
    assert store.active_version(key) == 1
    stored = store.get_view(key)
    assert stored.status == "approved"
    assert stored.approved_at == "2026-10-13T00:00:00Z"
    assert stored.input_hash == "h1-next"  # 다음 잡 판별이 같은 불일치를 다시 보지 않는다
    assert stored.build_recipe == {"rubric": "claude-sonnet-5|r1"}
    assert stored.judge_input_digest == "jid-2"


def test_write_view_with_a_new_signal_lands_as_a_new_version() -> None:
    """본문이 같아도 검수가 보는 신호가 바뀌면 다른 산출이다 — 새 판·draft 강등(과차단 방향)."""
    store = InMemoryViewStore()
    key = _key()
    store.write_view(replace(_view(key), status="approved"))

    assert store.write_view(replace(_view(key), signal_forward_bleed=True)) is True
    assert store.active_version(key) == 2
    assert store.get_view(key).status == ViewStatus.DRAFT.value


def test_write_view_over_an_admin_edit_keeps_the_edit_when_the_output_matches_its_base() -> None:
    """교정본 위 재조립이 교정 직전 기계 산출과 같으면 교정을 남긴다(원천 그대로 — 사람 문장 보존)."""
    store = InMemoryViewStore()
    key = _key(lang=LANG_KO)
    machine = _view(key)
    store.write_view(machine)
    edited = replace(
        machine, payload={"view": {"blockType": key.block_type, "rev": "사람"}}, admin_edited=True
    )
    store.write_view(edited)

    assert store.write_view(replace(machine, input_hash="h1", judge_input_digest="jid-9")) is False
    assert store.active_version(key) == 2
    assert store.get_view(key).payload == edited.payload
    assert store.get_view(key).admin_edited is True
    assert store.get_view(key).judge_input_digest == "jid-9"


def _edited_store(**machine_kw) -> tuple[InMemoryViewStore, ViewKey, MaterializedView]:
    """산출 판 1 위에 사람 교정본(판 2)이 대표로 선 슬롯 — 반환 (슬롯, 키, 교정본)."""
    store = InMemoryViewStore()
    key = _key(lang=LANG_KO)
    machine = _view(key, **machine_kw)
    store.write_view(machine)
    edited = replace(
        machine, payload={"view": {"rev": "사람"}}, admin_edited=True, status="published"
    )
    store.write_view(edited)
    marker = (key.anime_id, key.boundary_n, key.lang, key.block_type)
    published = replace(store.views[marker], status="published", approved_at="t-approved")
    store.views[marker] = published  # 어드민 승인·게시(계약 표면의 쓰기)를 슬롯에 그대로 세운다
    store.version_log[marker][-1] = published
    return store, key, published


def test_write_view_over_an_admin_edit_stacks_a_new_version_and_keeps_the_edit_active() -> None:
    """원천이 바뀌어 산출이 교정 바탕과 달라도 교정본이 대표로 남고 새 산출은 판으로만 쌓인다."""
    store, key, edited = _edited_store()

    assert store.write_view(_view(key, input_hash="h2")) is STACKED
    assert store.active_version(key) == 2  # 대표 자리는 교정본 그대로
    active = store.get_view(key)
    assert active.payload == edited.payload
    assert active.admin_edited is True
    assert active.status == "published"  # 교정본의 게시 상태는 움직이지 않는다
    marker = (key.anime_id, key.boundary_n, key.lang, key.block_type)
    stacked = store.version_log[marker][2]
    assert stacked.payload == _view(key, input_hash="h2").payload
    assert stacked.admin_edited is False
    assert stacked.is_succession is False


def test_write_view_stacked_over_an_admin_edit_lands_validated_when_clean() -> None:
    """쌓인 판은 승인을 이어받지 않는다 — 깨끗하면 승인 대기, 새 신호·게이트 실패면 draft."""
    store, key, _edited = _edited_store(gate1_passed=True, gate2_passed=True)
    marker = (key.anime_id, key.boundary_n, key.lang, key.block_type)

    store.write_view(_view(key, input_hash="h2", gate1_passed=True, gate2_passed=True))
    store.write_view(
        _view(key, input_hash="h3", gate1_passed=True, gate2_passed=True, signal_harness=True)
    )

    assert [v.status for v in store.version_log[marker][2:]] == ["validated", "draft"]
    assert store.active_version(key) == 2


def test_write_view_with_an_already_stacked_output_does_not_stack_again() -> None:
    """같은 산출의 판이 대표 판 위에 이미 있으면 또 쌓지 않는다(잡마다 같은 판이 늘지 않게)."""
    store, key, _edited = _edited_store()
    marker = (key.anime_id, key.boundary_n, key.lang, key.block_type)
    store.write_view(_view(key, input_hash="h2"))

    for _ in range(3):
        assert store.write_view(_view(key, input_hash="h2")) is STACKED

    assert len(store.version_log[marker]) == 3
    assert store.active_version(key) == 2


def test_write_view_stacked_over_an_admin_edit_refreshes_only_the_rebuild_axes_of_the_edit() -> None:
    """교정본에는 재조립 판별이 읽는 제조 축만 맞춘다 — 다음 잡이 같은 입력을 다시 조립하지 않게."""
    store, key, edited = _edited_store()

    store.write_view(
        _view(
            key,
            input_hash="h2",
            prefix_pass1_digest="p1-new",
            build_recipe={"rubric": "r2"},
            judge_input_digest="jid-new",
            source_snapshot={"core": "new"},
        )
    )

    active = store.get_view(key)
    assert store.stored_input_hash(key) == "h2"
    assert active.prefix_pass1_digest == "p1-new"
    assert active.build_recipe == {"rubric": "r2"}
    assert active.judge_input_digest == edited.judge_input_digest  # 심판 스탬프는 교정본의 것
    assert active.source_snapshot == edited.source_snapshot  # 번역 원천도 교정본이 딛고 선 판의 것
    assert active.prose_input_hash == edited.prose_input_hash


def test_write_view_stacked_isolated_output_leaves_the_edit_stale_for_a_retry() -> None:
    """격리 산출이면 교정본의 입력 해시를 맞추지 않는다 — 실패한 재조립은 다음 잡이 다시 시도한다."""
    store, key, edited = _edited_store()

    assert store.write_view(_view(key, input_hash="h2", isolation_marker="translation_fail")) is STACKED

    assert store.stored_input_hash(key) == edited.input_hash


def test_write_view_explicit_regen_over_an_admin_edit_replaces_the_edit() -> None:
    """어드민이 그 뷰에 직접 건 재생성·재번역은 교정을 대체한다 — 새 판이 대표가 되고 표시가 꺼진다."""
    from pipeline.materialize.models import RegenRequest

    store, key, _edited = _edited_store()
    store.request_regen(RegenRequest(key=key, explicit=True))

    assert store.write_view(_view(key, input_hash="h2")) is True
    assert store.active_version(key) == 3
    assert store.get_view(key).admin_edited is False


def test_write_view_cache_sharer_regen_over_an_admin_edit_still_stacks() -> None:
    """같은 원문을 쓰던 뷰의 동반 재생성(명령이 지목하지 않은 뷰)은 명령 없는 재조립과 같다."""
    from pipeline.materialize.models import RegenRequest

    store, key, _edited = _edited_store()
    store.request_regen(RegenRequest(key=key))

    assert store.write_view(_view(key, input_hash="h2")) is STACKED
    assert store.active_version(key) == 2


def test_write_view_forced_over_an_admin_edit_with_a_new_output_stacks() -> None:
    """강제 새 판(`force_new`)도 교정본을 대표 자리에서 밀어내지 않는다."""
    store, key, _edited = _edited_store()

    assert store.write_view(_view(key, input_hash="h2"), force_new=True) is STACKED
    assert store.active_version(key) == 2


def test_write_view_second_patch_over_a_stacked_view_becomes_the_active_version() -> None:
    """교정본 위 재교정(사람 수정본)은 종전대로 대표 자리로 간다 — 쌓인 판 위 번호를 받는다."""
    store, key, edited = _edited_store()
    store.write_view(_view(key, input_hash="h2"))

    assert store.write_view(replace(edited, payload={"view": {"rev": "다시 고친 사람"}})) is True
    assert store.active_version(key) == 4
    assert store.get_view(key).payload == {"view": {"rev": "다시 고친 사람"}}


def test_write_view_over_a_released_quarantine_keeps_the_release_when_the_input_matches() -> None:
    """해제한 검역은 같은 입력으로 신호가 다시 켜져도 같은 산출이다 — 판·상태·해제가 그대로."""
    store = InMemoryViewStore()
    key = _key(lang=LANG_KO)
    store.write_view(
        replace(_view(key), status="validated", released_by="김검수", signal_forward_bleed=False)
    )

    assert store.write_view(replace(_view(key), signal_forward_bleed=True)) is False
    assert store.active_version(key) == 1
    assert store.get_view(key).signal_forward_bleed is False
    assert store.get_view(key).status == "validated"


def test_write_view_with_a_new_quarantine_after_release_lands_as_a_new_version() -> None:
    store = InMemoryViewStore()
    key = _key()
    store.write_view(replace(_view(key), status="validated", released_by="김검수"))

    assert store.write_view(replace(_view(key, input_hash="h2"), signal_forward_bleed=True)) is True
    assert store.active_version(key) == 2


def test_write_view_with_only_masked_surfaces_changed_refreshes_them_in_place() -> None:
    """가림 표면은 제조 축이다 — 본문·토큰 수가 같으면 새 판 없이 표면만 갱신(스탬프는 마지막 쓰기 런)."""
    store = InMemoryViewStore()
    key = _key(lang=LANG_KO)
    first = replace(
        _view(key), masked_surfaces=("카이도",), mask_token_count=1, generated_trace_id="run-a"
    )
    store.write_view(first)

    assert store.write_view(replace(first, masked_surfaces=("백수",), generated_trace_id="run-b")) is False
    assert store.get_view(key).masked_surfaces == ("백수",)
    assert store.get_view(key).generated_trace_id == "run-b"


def test_write_view_same_output_without_a_run_trace_keeps_the_stamp() -> None:
    """런 채널 밖 쓰기(trace 없음)는 기존 스탬프를 지우지 않는다(PG COALESCE와 동형)."""
    store = InMemoryViewStore()
    key = _key()
    store.write_view(replace(_view(key), generated_trace_id="run-a"))

    assert store.write_view(replace(_view(key), judge_input_digest="j2")) is False
    assert store.get_view(key).generated_trace_id == "run-a"


def test_write_view_kept_edit_without_tokens_keeps_its_empty_masked_surfaces() -> None:
    """토큰을 다 지운 교정본에는 기계의 가림 이유를 얹지 않는다(PG `_refresh_assignments`와 동형)."""
    store = InMemoryViewStore()
    key = _key(lang=LANG_KO)
    machine = replace(_view(key), masked_surfaces=("카이도",), mask_token_count=1)
    store.write_view(machine)
    store.write_view(
        replace(
            machine,
            payload={"view": {"rev": "사람"}},
            admin_edited=True,
            mask_token_count=0,
            masked_surfaces=(),
        )
    )

    assert store.write_view(replace(machine, masked_surfaces=("백수",))) is False
    assert store.get_view(key).masked_surfaces == ()


def test_write_view_forced_over_an_admin_edit_with_its_base_output_keeps_the_edit() -> None:
    """강제 새 판(`force_new`)은 ①만 건너뛴다 — 교정본 유지(②)는 그대로라 사람 문장이 남는다."""
    store = InMemoryViewStore()
    key = _key(lang=LANG_KO)
    machine = _view(key)
    store.write_view(machine)
    store.write_view(replace(machine, payload={"view": {"rev": "사람"}}, admin_edited=True))

    assert store.write_view(machine, force_new=True) is False
    assert store.active_version(key) == 2


def test_write_view_forced_with_the_same_output_lands_as_a_new_version() -> None:
    store = InMemoryViewStore()
    key = _key(lang=LANG_KO)
    store.write_view(_view(key))

    assert store.write_view(_view(key), force_new=True) is True
    assert store.active_version(key) == 2


def test_write_view_explicit_regen_over_a_hidden_view_lands_as_a_new_version() -> None:
    """내린 뷰에 어드민이 직접 건 재생성은 같은 산출이어도 새 판(PG 어댑터와 동형)."""
    from pipeline.materialize.models import RegenRequest

    store = InMemoryViewStore()
    key = _key()
    store.write_view(replace(_view(key), status="hidden"))
    store.request_regen(RegenRequest(key=key, explicit=True))

    assert store.write_view(replace(_view(key), status="hidden")) is True
    assert store.active_version(key) == 2


def test_write_view_released_edit_meets_a_new_quarantine_as_a_stacked_draft() -> None:
    """해제된 교정본에 다른 입력의 검역이 오면 새 검역이다 — 교정본 위에 draft 판으로 쌓인다."""
    store = InMemoryViewStore()
    key = _key(lang=LANG_KO)
    machine = replace(_view(key), signal_forward_bleed=True)
    store.write_view(machine)
    store.write_view(replace(machine, payload={"view": {"rev": "사람"}}, admin_edited=True))
    marker = (key.anime_id, key.boundary_n, key.lang, key.block_type)
    released = replace(store.views[marker], released_by="김검수", signal_forward_bleed=False)
    store.views[marker] = released  # 어드민 검역 해제(계약 표면의 쓰기)를 슬롯에 그대로 세운다
    store.version_log[marker][-1] = released

    assert store.write_view(replace(machine, input_hash="h2")) is STACKED
    assert store.active_version(key) == 2
    assert store.version_log[marker][2].status == ViewStatus.DRAFT.value
