"""뷰 4튜플 대상 명령 3종의 소화 — `block_regen`·`retranslate`·`delta_correct`.

세 유형은 어휘·적재 계약·DDL 검증까지 완비였는데 소화기가 프로덕션 배선에 없었다(실검수 진단
「delta_correct 미배선」). 어드민이 적재하면 영구 미소화로 남는다 — 이 스위트가 그 왕복을 닫는다:
쓰기 계약 ②로 적재 → 잡 소화 → **효과**(재생성 예약·번역 무효화·교정판 delta) → 멱등 재소화.

효과 단정은 「소화기가 True를 돌려줬다」가 아니라 **다음 잡이 실제로 다시 만드는가**까지 본다 —
소화 성공이 곧 재생성은 아니고, 그 사이에 판별 ②와 러너 2단 검증이 있다(둘 다 스킵하면 어드민에게는
명령이 처리된 것처럼 보이는데 뷰는 그대로다).
"""

from __future__ import annotations

import uuid
from dataclasses import replace

import pytest
from observability.trace import CollectingAlertSink, MarkerKind, RunObserver
from orchestration.dag import COLLECT, EXTRACT, MATERIALIZE, TRANSLATE
from orchestration.increment import digest_commands
from orchestration.job import EpisodeRange, JobSpec, JobType
from orchestration.nodes import NodeContext
from orchestration.runner import DagRunner
from orchestration.store import ReviewCommand
from orchestration.store_memory import InMemoryJobStore
from pipeline.assembly import build_pipeline
from pipeline.materialize.commands import (
    BLOCK_REGEN,
    CORRECTED_PROVENANCE,
    DELTA_CORRECT,
    RETRANSLATE,
)
from pipeline.materialize.localize import translation_namespace
from pipeline.materialize.models import LANG_EN, LANG_KO, STACKED, ViewKey
from pipeline.materialize.view_patch import patch_payload

from tests.support.assembly_support import E2E_ANIME, E2E_BLOCK, build_e2e_deps
from tests.support.builders import MutableClock, config_snapshot, make_spec, place_running_job

_CONFIG = {"ratios": {"default": 1.0}}
_BOUNDARY = 2


def _completed_pipeline():
    """온보딩 1회 완주 — 반환 (assembly, handles, store, clock). 뷰·delta·번역 캐시가 실물로 선다."""
    deps, handles = build_e2e_deps()
    assembly = build_pipeline(deps)
    store = InMemoryJobStore()
    clock = MutableClock()
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange(start=1, end=_BOUNDARY))
    place_running_job(store, spec, clock)
    DagRunner(store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock).run(
        spec, config_snapshot(**_CONFIG), RunObserver.for_job(spec.job_id, CollectingAlertSink())
    )
    return assembly, deps, handles, store, clock


def _view_key(lang: str = LANG_KO, boundary: int = _BOUNDARY) -> ViewKey:
    return ViewKey(
        anime_id=E2E_ANIME, boundary_n=boundary, lang=lang, block_type=E2E_BLOCK.value
    )


def _command(
    command_type: str,
    *,
    target: dict,
    correction: dict | None = None,
    instruction: str | None = None,
) -> ReviewCommand:
    return ReviewCommand(
        command_id=uuid.uuid4(),
        anime_id=E2E_ANIME,
        command_type=command_type,
        target_key=target,
        correction=correction,
        instruction=instruction,
    )


def _digest(assembly, store, command: ReviewCommand) -> tuple[list, CollectingAlertSink]:
    """명령 1건을 소화 디스패치에 태운다 — 반환 (소화 완료 목록, 경보 sink)."""
    store.put_command(command)
    spec = JobSpec(
        job_id=uuid.uuid4(),
        job_type=JobType.INCREMENTAL,
        anime_id=E2E_ANIME,
        episode_range=EpisodeRange.empty(),
        command_scope=(command.command_id,),
    )
    sink = CollectingAlertSink()
    observer = RunObserver.for_job(spec.job_id, sink)
    ctx = NodeContext(job=spec, config=config_snapshot(**_CONFIG), observer=observer)
    fulfilled = digest_commands(
        store, ctx, assembly.digesters, observer, MutableClock()(), scope=(command.command_id,)
    )
    return list(fulfilled), sink


def _digest_only_job(assembly, store, clock, sink: CollectingAlertSink | None = None):
    """신규 회차 0 증분 잡 1회 완주 — 소화 표식이 그 잡의 물질화에 실리는 경로 전체를 태운다.

    반환은 그 런의 `RunOutcome`이다(노드별 계획·실행 수 — 회차 편입이 계획에 닿았는지의 관측점).
    """
    spec = JobSpec(
        job_id=uuid.uuid4(),
        job_type=JobType.INCREMENTAL,
        anime_id=E2E_ANIME,
        episode_range=EpisodeRange.empty(),
        command_scope=None,
    )
    place_running_job(store, spec, clock)
    return DagRunner(
        store=store, nodes=assembly.nodes, digesters=assembly.digesters, clock=clock
    ).run(
        spec,
        config_snapshot(**_CONFIG),
        RunObserver.for_job(spec.job_id, sink or CollectingAlertSink()),
    )


def _trace(outcome, node_id: str):
    return next(t for t in outcome.traces if t.node == node_id)


def _planned_keys(assembly) -> list[ViewKey]:
    """두 물질화 노드(원어 확정·번역)의 계획 합 — 예약·판별 승격이 어느 언어 축이든 여기 잡힌다."""
    spec = make_spec(anime_id=E2E_ANIME, episode_range=EpisodeRange.empty())
    return assembly.nodes[MATERIALIZE].planned_keys(spec) + assembly.nodes[TRANSLATE].planned_keys(spec)


def _digest_failure_markers(sink: CollectingAlertSink) -> list[str]:
    return [m.detail for m in sink.markers if m.kind is MarkerKind.ISOLATION and "소화 실패" in m.detail]


# ── block_regen ──────────────────────────────────────────────────────
def test_block_regen_digest_reserves_the_view_and_the_next_plan_regenerates_it() -> None:
    """소화 = 그 뷰의 재생성 예약. 입력이 그대로여도 판별 ②·2단 검증이 재생성으로 갈린다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    key = _view_key()
    repo = assembly.view_repository
    assert repo.get_view(key) is not None
    assert _planned_keys(assembly) == []  # 트리거 0 = 후보 0(입력 불변)

    fulfilled, _sink = _digest(assembly, store, _command(BLOCK_REGEN, target=key.as_dict()))

    assert len(fulfilled) == 1
    source = _view_key(lang=LANG_EN)
    assert repo.stored_input_hash(source) is None  # 예약 = 저장 해시 미상(판별·2단 검증 공통 축)
    assert repo.stored_input_hash(key) is None  # 번역 뷰도 동반 예약(EN-first — 새 원문을 옮긴다)
    # 원어 뷰(물질화 노드) → 번역 뷰(번역 노드) 순으로 그 좌표만 승격(전 뷰 sweep은 ②가 좁힌다)
    assert _planned_keys(assembly) == [source, key]


def test_block_regen_reservation_is_released_when_the_view_is_written_again() -> None:
    """예약 수명 = 재생성 1회. 재산출이 착지하면 풀려 다음 잡이 같은 뷰를 다시 돌리지 않는다."""
    assembly, _deps, _handles, store, clock = _completed_pipeline()
    key = _view_key()
    _digest(assembly, store, _command(BLOCK_REGEN, target=key.as_dict()))

    _digest_only_job(assembly, store, clock)

    assert assembly.view_repository.stored_input_hash(key) is not None  # 예약 해제
    assert _planned_keys(assembly) == []  # 다음 계획에 남지 않는다(무한 재생성 방지)


def test_block_regen_digest_blocks_succession_so_the_reroll_is_reviewed_again() -> None:
    """재추첨 산출은 사람이 보지 않은 기계 산출 — 승인 승계를 열지 않는다(과차단 방향)."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    assert assembly.ledger.succession_causes().full_reprocess is False

    _digest(assembly, store, _command(BLOCK_REGEN, target=_view_key().as_dict()))

    assert assembly.ledger.succession_causes().full_reprocess is True


def test_block_regen_digest_is_idempotent_on_redelivery() -> None:
    """재전달 소화는 같은 예약을 다시 넣을 뿐 — 계획도 같은 뷰 하나다(중복 단위 0)."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    key = _view_key()
    command = _command(BLOCK_REGEN, target=key.as_dict())

    _digest(assembly, store, command)
    first = _planned_keys(assembly)
    _digest(assembly, store, _command(BLOCK_REGEN, target=key.as_dict()))

    assert _planned_keys(assembly) == first == [_view_key(lang=LANG_EN), key]


def test_block_regen_digest_rejects_a_view_that_was_never_materialized() -> None:
    """산출된 적 없는 뷰는 재생성 대상이 아니다 — 조용한 성공 대신 미소화 잔존 + 거부 마커."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    target = _view_key(boundary=99).as_dict()

    fulfilled, sink = _digest(assembly, store, _command(BLOCK_REGEN, target=target))

    assert fulfilled == []  # 비차단 잔존(다음 증분 잡 재시도)
    assert any("RegenTargetMissing" in detail for detail in _digest_failure_markers(sink))


def test_block_regen_digest_rejects_a_target_from_another_anime() -> None:
    """그 잡이 만들 수 없는 뷰의 예약은 영영 풀리지 않는다 — 작품 불일치는 명시 거부."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    target = {**_view_key().as_dict(), "anime_id": E2E_ANIME + 1}

    fulfilled, sink = _digest(assembly, store, _command(BLOCK_REGEN, target=target))

    assert fulfilled == []
    assert any("CommandShapeRejected" in detail for detail in _digest_failure_markers(sink))


def test_out_of_range_block_regen_admits_that_episode_into_the_collect_and_extract_plan() -> None:
    """구간 밖 경계의 재생성은 그 회차를 이번 잡의 **수집·추출 계획**으로 끌어온다(재료 복구 경로).

    뷰층만 다시 접는 반경 규율은 그 뷰의 재료(delta)가 있을 때 성립한다 — 추출 격리로 delta가
    저장되지 않은 경계에서는 같은 빈 뷰가 다시 나올 뿐이다(실측 사고). 편입이 서면 같은 잡이 그
    회차의 추출까지 닿고, delta가 살아 있으면 러너 2단 검증이 스킵해 비용이 붙지 않는다.
    """
    assembly, _deps, _handles, store, clock = _completed_pipeline()
    baseline = _digest_only_job(assembly, store, clock)  # 명령 0 = 편입 없는 신규 회차 0 잡
    command = _command(BLOCK_REGEN, target=_view_key(boundary=1).as_dict())
    store.put_command(command)
    sink = CollectingAlertSink()

    admitted = _digest_only_job(assembly, store, clock, sink)

    assert _trace(admitted, COLLECT).planned == _trace(baseline, COLLECT).planned + 1
    assert _trace(admitted, EXTRACT).planned == _trace(baseline, EXTRACT).planned + 1
    assert _trace(admitted, EXTRACT).ran == _trace(baseline, EXTRACT).ran  # 재추출 0(멱등 스킵)
    assert [m.detail for m in sink.of_kind(MarkerKind.COMMAND_EPISODE_ADMITTED)] == [
        f"실효 구간 밖 회차 편입: 1화←{BLOCK_REGEN}:{command.command_id}"
    ]


# ── retranslate ──────────────────────────────────────────────────────
def _ko_cache(deps, handles):
    """조립이 쓰는 ko 네임스페이스 캐시 — 무효화 축(언어·번역 세대)을 그대로 재구성한다."""
    return handles["stores"].translation.cache_for(translation_namespace(lang=LANG_KO))


def test_retranslate_digest_evicts_only_the_strings_carried_by_that_view() -> None:
    """반경 = 그 뷰. 네임스페이스를 비우지 않고 그 뷰가 실은 문자열만 캐시에서 걷는다."""
    assembly, deps, handles, store, _clock = _completed_pipeline()
    cache = _ko_cache(deps, handles)
    cache.put("문자열이 아닌 다른 뷰의 원문", "다른 뷰 번역")
    before = dict(cache.entries)
    assert len(before) > 1  # 실 번역분이 있어야 무효화 반경을 말할 수 있다

    fulfilled, _sink = _digest(assembly, store, _command(RETRANSLATE, target=_view_key().as_dict()))

    assert len(fulfilled) == 1
    assert cache.entries != before  # 그 뷰의 문자열은 걷혔다
    assert cache.get("문자열이 아닌 다른 뷰의 원문") == "다른 뷰 번역"  # 무관한 항목은 남는다


def test_retranslate_digest_also_reserves_the_view_so_the_eviction_reaches_it() -> None:
    """무효화만으로는 뷰가 안 바뀐다 — 재생성 예약이 함께 서야 그 잡이 다시 번역한다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    key = _view_key()

    _digest(assembly, store, _command(RETRANSLATE, target=key.as_dict()))

    assert assembly.view_repository.stored_input_hash(key) is None
    assert key in _planned_keys(assembly)


def test_retranslate_digest_reserves_every_view_that_shared_the_evicted_strings() -> None:
    """축출은 **공유 자산**에 거는 일이다 — 같은 원문을 쓰던 뷰도 함께 재생성돼야 게시본이 안 갈린다.

    번역 캐시의 키는 원문 문자열이라 뷰 축이 없다. 축출 전에는 그 뷰들이 캐시 적중으로 같은 번역을
    싣고 있었고, 축출 뒤 처음 물질화되는 순간 새 번역이 실린다 — 지금 게시본과 다음 게시본이 갈리는데
    그 사실이 어느 해시에도 없다(입력 해시가 번역 프롬프트 주입 맵을 빼는 근거가 「캐시가 적중하는 한
    게시본이 안 바뀐다」이고, 그 근거는 축출이 자기 트리거를 갖는다는 조건 위에 선다).

    반경은 **같은 언어**다 — 캐시 네임스페이스가 언어별이라 다른 언어 뷰는 이 축출에 걸리지 않는다.
    """
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    key = _view_key()

    _digest(assembly, store, _command(RETRANSLATE, target=key.as_dict()))

    sharers = [planned for planned in _planned_keys(assembly) if planned != key]
    assert sharers, "픽스처에 같은 원문을 쓰는 다른 뷰가 없다 — 이 테스트가 재는 것이 없다"
    assert all(planned.lang == key.lang for planned in sharers)
    assert all(assembly.view_repository.stored_input_hash(k) is None for k in sharers)


def test_retranslate_digest_rejects_the_source_language_view() -> None:
    """원어 뷰에는 무효화할 번역이 없다 — 조용히 성공시키면 없는 효과가 보고된다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()

    fulfilled, sink = _digest(
        assembly, store, _command(RETRANSLATE, target=_view_key(lang=LANG_EN).as_dict())
    )

    assert fulfilled == []
    assert any("RetranslateSourceLang" in detail for detail in _digest_failure_markers(sink))


def test_retranslate_digest_is_idempotent_on_redelivery() -> None:
    """이미 걷힌 문자열의 재전달은 0건 무효화 + 같은 예약 — 실패로 떨어지지 않는다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    key = _view_key()

    first, _ = _digest(assembly, store, _command(RETRANSLATE, target=key.as_dict()))
    planned_once = _planned_keys(assembly)
    second, _ = _digest(assembly, store, _command(RETRANSLATE, target=key.as_dict()))

    assert len(first) == len(second) == 1
    assert key in planned_once
    assert _planned_keys(assembly) == planned_once  # 재전달이 예약 반경을 넓히지 않는다


# ── delta_correct ────────────────────────────────────────────────────
def _fold_key(assembly) -> str:
    records = assembly.view_repository.active_deltas(E2E_ANIME, E2E_BLOCK.value)
    assert records  # 교정 대상이 없으면 이 스위트가 검증할 것이 없다
    return records[0].fold_key


def _correction(assembly, **overrides) -> dict:
    base = {
        "fold_key": _fold_key(assembly),
        "corrected_fields": {"synopsisText": "어드민이 고쳐 쓴 회차 요약."},
    }
    base.update(overrides)
    return base


def test_delta_correct_digest_appends_a_corrected_version_that_wins_the_fold() -> None:
    """교정은 물리 수정이 아니라 **교정판 delta 적재**다 — 활성 포인터가 곧 우선 규율이다."""
    assembly, _deps, handles, store, _clock = _completed_pipeline()
    fold_key = _fold_key(assembly)
    before = handles["stores"].delta.all_versions(E2E_ANIME, 1, E2E_BLOCK)

    fulfilled, _sink = _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=_view_key().as_dict(),
            correction=_correction(assembly, episode_ordinal=1),
        ),
    )

    assert len(fulfilled) == 1
    after = handles["stores"].delta.all_versions(E2E_ANIME, 1, E2E_BLOCK)
    assert len(after) == len(before) + 1  # append-only — 과거 버전은 그대로
    assert after[-1].provenance == CORRECTED_PROVENANCE
    active = handles["stores"].delta.active_version(E2E_ANIME, 1, E2E_BLOCK)
    corrected = next(f for f in active.facts if f.fold_key == fold_key)
    assert corrected.payload["synopsisText"] == "어드민이 고쳐 쓴 회차 요약."
    assert corrected.citations == before[-1].facts[0].citations  # 근거는 원본 그대로


def test_delta_correct_digest_strips_the_reopened_key_suffix_before_the_store_lookup() -> None:
    """재개전 카드의 접미 키(`원키#2`)로 온 교정도 원 키의 사실에 앉는다 — 저장소는 원 키만 안다."""
    assembly, _deps, handles, store, _clock = _completed_pipeline()
    fold_key = _fold_key(assembly)

    fulfilled, _sink = _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=_view_key().as_dict(),
            correction=_correction(assembly, fold_key=f"{fold_key}#2", episode_ordinal=1),
        ),
    )

    assert len(fulfilled) == 1
    active = handles["stores"].delta.active_version(E2E_ANIME, 1, E2E_BLOCK)
    corrected = next(f for f in active.facts if f.fold_key == fold_key)
    assert corrected.payload["synopsisText"] == "어드민이 고쳐 쓴 회차 요약."


def test_delta_correct_digest_promotes_the_touched_views_into_the_next_plan() -> None:
    """교정판 적재는 입력 해시를 실제로 바꾼다 — 예약 없이도 판별 ②가 통과한다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()

    _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=_view_key().as_dict(),
            correction=_correction(assembly, episode_ordinal=1),
        ),
    )

    planned = _planned_keys(assembly)
    assert planned  # 그 회차 이상 경계 × 언어(이미 산출된 뷰)
    assert all(key.block_type == E2E_BLOCK.value for key in planned)
    assert all(key.boundary_n >= 1 for key in planned)


def test_delta_correct_digest_records_a_human_resolved_change_cause() -> None:
    """교정 내용은 사람이 쓴 값이다 — `corrected` provenance가 사람 해소분으로 잡힌다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    assembly.ledger.causes.clear()

    _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=_view_key().as_dict(),
            correction=_correction(assembly, episode_ordinal=1),
        ),
    )

    causes = assembly.ledger.succession_causes()
    assert causes.full_reprocess is False  # 재추첨과 다르다 — 승계를 막지 않는다
    assert any(c.kind == CORRECTED_PROVENANCE and c.human_resolved for c in causes.causes)


def test_delta_correct_digest_is_a_noop_when_the_correction_is_already_active() -> None:
    """같은 교정의 재전달은 버전을 쌓지 않는다(멱등) — 병합 결과가 활성 payload와 같다."""
    assembly, _deps, handles, store, _clock = _completed_pipeline()
    correction = _correction(assembly, episode_ordinal=1)

    _digest(assembly, store, _command(DELTA_CORRECT, target=_view_key().as_dict(), correction=correction))
    after_first = len(handles["stores"].delta.all_versions(E2E_ANIME, 1, E2E_BLOCK))
    fulfilled, _sink = _digest(
        assembly, store, _command(DELTA_CORRECT, target=_view_key().as_dict(), correction=correction)
    )

    assert len(fulfilled) == 1  # 소화는 성공(재전달 no-op)
    assert len(handles["stores"].delta.all_versions(E2E_ANIME, 1, E2E_BLOCK)) == after_first


@pytest.mark.parametrize(
    ("overrides", "expected"),
    [
        ({"fold_key": None}, "CorrectionShapeInvalid"),
        ({"corrected_fields": {}}, "CorrectionShapeInvalid"),
        ({"corrected_fields": "문자열"}, "CorrectionShapeInvalid"),
        ({"corrected_field": {"a": 1}}, "CorrectionShapeInvalid"),
        ({"episode_ordinal": "1"}, "CorrectionShapeInvalid"),
        ({"episode_ordinal": _BOUNDARY + 5}, "CorrectionShapeInvalid"),
        ({"fold_key": "없는-키"}, "CorrectionTargetUnresolved"),
    ],
    ids=[
        "fold-key-missing",
        "empty-fields",
        "fields-not-a-mapping",
        "unknown-key",
        "episode-not-an-int",
        "episode-beyond-boundary",
        "fold-key-not-found",
    ],
)
def test_delta_correct_digest_rejects_a_malformed_correction(overrides, expected) -> None:
    """형태 위반은 **명시 거부**다 — 조용히 무시하면 어드민에게는 반영된 것처럼 보인다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    correction = _correction(assembly)
    correction.update(overrides)
    if correction.get("fold_key") is None:
        correction.pop("fold_key", None)

    fulfilled, sink = _digest(
        assembly, store, _command(DELTA_CORRECT, target=_view_key().as_dict(), correction=correction)
    )

    assert fulfilled == []  # 비차단 잔존 — 잡은 계속 돈다
    assert any(expected in detail for detail in _digest_failure_markers(sink))


def test_delta_correct_without_an_episode_corrects_the_fact_the_view_actually_folds() -> None:
    """회차 미지정 = 그 뷰가 접은 회차. 어드민이 화면에서 본 카드가 곧 교정 대상이다.

    E2E 픽스처는 회차마다 같은 fold 키의 delta를 낸다 — 경계 2 뷰가 보여 주는 것은 2화분이고,
    1화분을 고치면 화면의 카드는 그대로 남는다(어드민에게는 교정이 사라진 것으로 보인다).
    """
    assembly, _deps, handles, store, _clock = _completed_pipeline()
    fold_key = _fold_key(assembly)

    fulfilled, _sink = _digest(
        assembly,
        store,
        _command(DELTA_CORRECT, target=_view_key().as_dict(), correction=_correction(assembly)),
    )

    assert len(fulfilled) == 1
    corrected = handles["stores"].delta.active_version(E2E_ANIME, _BOUNDARY, E2E_BLOCK)
    assert corrected.provenance == CORRECTED_PROVENANCE  # 경계 회차(2화) 체인이 대상
    assert next(f for f in corrected.facts if f.fold_key == fold_key).payload["synopsisText"] == (
        "어드민이 고쳐 쓴 회차 요약."
    )
    # 1화 체인은 손대지 않았다 — 반경이 넓어지면 어드민이 보지 않은 사실이 바뀐다.
    assert handles["stores"].delta.active_version(E2E_ANIME, 1, E2E_BLOCK).provenance != (
        CORRECTED_PROVENANCE
    )


def test_delta_correct_digest_rejects_a_fold_key_duplicated_inside_one_version() -> None:
    """한 버전에 같은 fold 키가 둘이면 고칠 쪽을 정할 근거가 없다 — 명시 거부(fold가 한 쪽을 버린다).

    둘 다 고치면 버려지는 사실까지 사람 값이 되고, 하나만 고르면 화면의 카드가 안 바뀔 수 있다.
    """
    from pipeline.extract.delta import DeltaFact, LineCitation
    from pipeline.extract.vocab import DeltaKind, Lane

    assembly, _deps, handles, store, _clock = _completed_pipeline()
    fold_key = _fold_key(assembly)
    twin = DeltaFact(
        block=E2E_BLOCK,
        kind=DeltaKind.NEW,
        fold_key=fold_key,
        payload={"synopsisText": "쌍둥이 사실", "summaryBase": []},
        citations=(LineCitation(line=1),),
    )
    active = handles["stores"].delta.active_version(E2E_ANIME, _BOUNDARY, E2E_BLOCK)
    handles["stores"].delta.append_version(
        anime_id=E2E_ANIME,
        episode_ordinal=_BOUNDARY,
        block=E2E_BLOCK,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[*active.facts, twin],
    )

    fulfilled, sink = _digest(
        assembly,
        store,
        _command(DELTA_CORRECT, target=_view_key().as_dict(), correction=_correction(assembly)),
    )

    assert fulfilled == []
    assert any("CorrectionTargetAmbiguous" in detail for detail in _digest_failure_markers(sink))


def test_delta_correct_digest_keeps_untouched_fields_of_the_payload() -> None:
    """교정은 필드 단위 얕은 덮어쓰기 — 손대지 않은 필드를 다시 적어 보내지 않아도 된다."""
    assembly, _deps, handles, store, _clock = _completed_pipeline()
    fold_key = _fold_key(assembly)
    original = dict(
        next(
            f
            for f in handles["stores"].delta.active_version(E2E_ANIME, 1, E2E_BLOCK).facts
            if f.fold_key == fold_key
        ).payload
    )
    assert len(original) > 1  # 남는 필드가 있어야 「손대지 않은 필드」를 말할 수 있다

    _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=_view_key().as_dict(),
            correction=_correction(assembly, episode_ordinal=1),
        ),
    )

    merged = next(
        f
        for f in handles["stores"].delta.active_version(E2E_ANIME, 1, E2E_BLOCK).facts
        if f.fold_key == fold_key
    ).payload
    untouched = {k: v for k, v in original.items() if k != "synopsisText"}
    assert all(merged[name] == value for name, value in untouched.items())


def test_delta_correct_with_a_fact_path_corrects_only_the_named_card() -> None:
    """사실 하나가 카드 여럿을 싣는 블록에서 **그 카드 한 장만** 고친다.

    회차 요약이 그 자리다 — 사실 하나가 요약 카드 네댓 장을 통째로 든다. 경로가 없으면 고칠 수 있는
    단위가 배열 통째뿐이라 어드민이 안 고칠 카드까지 다시 적어 보내야 하고, 그 재입력이 오기 경로다.
    """
    from pipeline.extract.vocab import Lane

    assembly, _deps, handles, store, _clock = _completed_pipeline()
    fold_key = _fold_key(assembly)
    active = handles["stores"].delta.active_version(E2E_ANIME, 1, E2E_BLOCK)
    target = next(f for f in active.facts if f.fold_key == fold_key)
    cards = [
        {"title": "첫 카드", "description": "원문 하나"},
        {"title": "둘째 카드", "description": "원문 둘"},
    ]
    handles["stores"].delta.append_version(
        anime_id=E2E_ANIME,
        episode_ordinal=1,
        block=E2E_BLOCK,
        lane=Lane.CANON,
        filler_arc_id=None,
        facts=[
            replace(f, payload={**dict(f.payload), "summaryBase": cards}) if f is target else f
            for f in active.facts
        ],
    )

    _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=_view_key().as_dict(),
            correction={
                "fold_key": fold_key,
                "fact_path": "summaryBase.1",
                "corrected_fields": {"description": "어드민이 고친 둘째 카드"},
                "episode_ordinal": 1,
            },
        ),
    )

    merged = next(
        f
        for f in handles["stores"].delta.active_version(E2E_ANIME, 1, E2E_BLOCK).facts
        if f.fold_key == fold_key
    ).payload
    assert merged["summaryBase"][1]["description"] == "어드민이 고친 둘째 카드"
    assert merged["summaryBase"][1]["title"] == "둘째 카드"  # 같은 카드의 다른 필드는 그대로
    assert merged["summaryBase"][0] == cards[0]  # 옆 카드는 손대지 않는다


def test_delta_correct_rejects_a_fact_path_absent_from_the_fact() -> None:
    """없는 경로는 **명시 거부**다 — 조용히 지나가면 어드민 화면엔 교정된 것처럼 보인다.

    경로가 낡는 경우가 실제로 있다: 표면이 준 경로를 들고 있는 사이 재추출이 항목 수를 바꾸면 그
    인덱스는 다른 카드를 가리키거나 아예 없다.
    """
    assembly, _deps, _handles, store, _clock = _completed_pipeline()

    fulfilled, sink = _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=_view_key().as_dict(),
            correction=_correction(assembly, episode_ordinal=1, fact_path="summaryBase.99"),
        ),
    )

    assert fulfilled == []  # 비차단 잔존 — 잡은 계속 돈다
    assert any("CorrectionShapeInvalid" in detail for detail in _digest_failure_markers(sink))


# ── delta_correct(카드 삭제) ─────────────────────────────────────────
def _removal(assembly, **overrides) -> dict:
    base = {"fold_key": _fold_key(assembly), "remove": True}
    base.update(overrides)
    return base


def test_delta_correct_remove_drops_the_key_from_every_chain_upto_the_boundary() -> None:
    """삭제 단위는 키 전량이다 — 최신 체인에서만 빼면 카드가 이전 회차 내용으로 되살아난다.

    E2E 픽스처는 회차마다 같은 fold 키의 delta를 내므로, 경계 2 삭제는 1·2화 체인 둘 다에 그 키를
    뺀 교정판을 얹어야 한다. 원본 버전은 감사용으로 남는다(append-only).
    """
    assembly, _deps, handles, store, _clock = _completed_pipeline()
    fold_key = _fold_key(assembly)
    before = {n: len(handles["stores"].delta.all_versions(E2E_ANIME, n, E2E_BLOCK)) for n in (1, 2)}

    fulfilled, _sink = _digest(
        assembly, store, _command(DELTA_CORRECT, target=_view_key().as_dict(), correction=_removal(assembly))
    )

    assert len(fulfilled) == 1
    for n in (1, 2):
        versions = handles["stores"].delta.all_versions(E2E_ANIME, n, E2E_BLOCK)
        assert len(versions) == before[n] + 1  # append-only — 과거 버전은 그대로
        assert versions[-1].provenance == CORRECTED_PROVENANCE
        active = handles["stores"].delta.active_version(E2E_ANIME, n, E2E_BLOCK)
        assert all(f.fold_key != fold_key for f in active.facts)
        assert any(f.fold_key == fold_key for v in versions[:-1] for f in v.facts)  # 감사 경로 보존


def test_delta_correct_remove_is_a_noop_on_redelivery() -> None:
    """삭제 재전달은 버전을 쌓지 않는다 — 있다가 없어진 키는 이미 삭제된 것이다(오기와 구분)."""
    assembly, _deps, handles, store, _clock = _completed_pipeline()
    removal = _removal(assembly)

    _digest(assembly, store, _command(DELTA_CORRECT, target=_view_key().as_dict(), correction=removal))
    after_first = {n: len(handles["stores"].delta.all_versions(E2E_ANIME, n, E2E_BLOCK)) for n in (1, 2)}
    fulfilled, _sink = _digest(
        assembly, store, _command(DELTA_CORRECT, target=_view_key().as_dict(), correction=removal)
    )

    assert len(fulfilled) == 1  # 소화는 성공(재전달 no-op)
    assert {
        n: len(handles["stores"].delta.all_versions(E2E_ANIME, n, E2E_BLOCK)) for n in (1, 2)
    } == after_first


def test_delta_correct_remove_rejects_a_key_that_never_existed() -> None:
    """어느 버전에도 없던 키의 삭제는 오기다 — 조용히 성공으로 닫으면 어드민은 지웠다고 믿는다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()

    fulfilled, sink = _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=_view_key().as_dict(),
            correction=_removal(assembly, fold_key="없던-키"),
        ),
    )

    assert fulfilled == []  # 비차단 잔존 — 잡은 계속 돈다
    assert any("CorrectionTargetUnresolved" in detail for detail in _digest_failure_markers(sink))


@pytest.mark.parametrize(
    "overrides",
    [
        {"remove": False},
        {"remove": "true"},
        {"corrected_fields": {"synopsisText": "값"}},
        {"fact_path": "summaryBase.0"},
        {"fact_path": "summaryBase.0", "episode_ordinal": 1},
        {"fact_path": "summaryBase", "episode_ordinal": 1, "item_digest": "a" * 64},
        {"fact_path": "summaryBase.0", "episode_ordinal": 1, "item_digest": "A" * 64},
        {"item_digest": "a" * 64, "episode_ordinal": 1},
        {"episode_ordinal": True},
        {"episode_ordinal": 0},
        {"fold_key": "21:battle:raid#2"},
        {"fold_key": "21:battle:raid#2", "episode_ordinal": 1},
    ],
    ids=[
        "remove-false",
        "remove-not-a-bool",
        "mixed-with-fields",
        "fact-path-without-episode-and-digest",
        "fact-path-without-digest",
        "item-path-not-an-index",
        "digest-not-lowercase-hex",
        "digest-without-fact-path",
        "episode-bool",
        "episode-zero",
        "reopened-suffix-key",
        "reopened-suffix-key-with-episode",
    ],
)
def test_delta_correct_remove_rejects_a_malformed_removal(overrides) -> None:
    """삭제 형태 위반은 명시 거부다 — remove는 true뿐, 값 교정 전용 키·재개전 접미 키와 섞이지 않고, 항목
    삭제는 회차·경로(끝 마디가 번호)·지문을 함께 싣는다(회차만 있는 삭제는 회차 사실 삭제로 유효)."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    correction = _removal(assembly)
    correction.update(overrides)

    fulfilled, sink = _digest(
        assembly, store, _command(DELTA_CORRECT, target=_view_key().as_dict(), correction=correction)
    )

    assert fulfilled == []
    assert any("CorrectionShapeInvalid" in detail for detail in _digest_failure_markers(sink))


# ── 왕복(적재 계약 → 소화 → 효과) ────────────────────────────────────
def test_enqueued_view_commands_are_all_digested_by_a_command_only_incremental_job() -> None:
    """어휘 3종이 적재되면 신규 회차 0 증분 잡이 **전부** 소화한다(영구 미소화 0).

    이 단정이 곧 이번 수술의 이유다: 등록 전에는 세 유형이 큐에 남아 잡마다 소화 실패 마커만 쌓았다.
    """
    assembly, _deps, _handles, store, clock = _completed_pipeline()
    key = _view_key()
    commands = [
        _command(BLOCK_REGEN, target=key.as_dict()),
        _command(RETRANSLATE, target=key.as_dict()),
        _command(
            DELTA_CORRECT,
            target=key.as_dict(),
            correction=_correction(assembly, episode_ordinal=1),
        ),
    ]
    for command in commands:
        store.put_command(command)

    _digest_only_job(assembly, store, clock)

    assert store.unfulfilled_commands(E2E_ANIME) == []
    view = assembly.view_repository.get_view(_view_key(boundary=1))
    assert view is not None  # 재생성이 실제로 착지했다(예약이 풀린 뒤의 행)
    assert "어드민이 고쳐 쓴 회차 요약." in str(view.payload)  # 교정판이 fold를 이겼다


def test_view_command_digesters_are_registered_for_every_view_tuple_command_type() -> None:
    """어휘 3종 전부 등록 — 하나만 빠져도 그 유형은 적재되는 순간 영구 미소화다."""
    assembly = build_pipeline(build_e2e_deps()[0])
    assert {BLOCK_REGEN, RETRANSLATE, DELTA_CORRECT} <= set(assembly.digesters)


def test_regen_reservation_survives_a_view_rewrite_only_once() -> None:
    """예약은 뷰 쓰기 1회분이다 — 재산출 실패로 쓰기가 없으면 예약이 그대로 남아 다음 잡이 받는다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    key = _view_key()
    repo = assembly.view_repository
    _digest(assembly, store, _command(BLOCK_REGEN, target=key.as_dict()))
    assert repo.stored_input_hash(key) is None

    stored = repo.get_view(key)
    repo.write_view(replace(stored, input_hash="regenerated-hash"))

    assert repo.stored_input_hash(key) == "regenerated-hash"


# ── delta_correct(뷰 직접 교정) ──────────────────────────────────────
def _card_path(assembly, key: ViewKey | None = None) -> str:
    """어드민 화면이 카드를 지목하는 경로 — 그 값을 그대로 명령에 되돌려 싣는다."""
    view = assembly.view_repository.get_view(key or _view_key())
    assert view is not None and view.card_targets  # 지목할 카드가 없으면 검증할 것이 없다
    return view.card_targets[0].view_path


def _view_body(assembly, key: ViewKey | None = None) -> dict:
    view = assembly.view_repository.get_view(key or _view_key())
    return dict(view.payload.get("view", {}))


def _card_at(assembly, path: str, key: ViewKey | None = None) -> dict:
    node = _view_body(assembly, key)
    for part in path.split("."):
        node = node[int(part)] if isinstance(node, list) else node[part]
    return node


def test_view_patch_lands_in_the_published_payload_without_calling_any_llm() -> None:
    """이 경로의 존재 이유 — 사람이 쓴 값이 게시본에 그대로 앉고 LLM은 한 번도 돌지 않는다."""
    assembly, _deps, handles, store, _clock = _completed_pipeline()
    path = _card_path(assembly)
    calls_before = len(handles["llm"].calls)

    fulfilled, _sink = _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=_view_key().as_dict(),
            correction={"view_path": path, "corrected_fields": {"title": "사람이 고친 제목"}},
        ),
    )

    assert len(fulfilled) == 1
    assert _card_at(assembly, path)["title"] == "사람이 고친 제목"
    assert len(handles["llm"].calls) == calls_before  # 번역도 심판도 돌지 않았다


def test_view_patch_touches_only_the_named_field_of_the_named_card() -> None:
    """반경은 그 카드 그 필드다 — 옆 카드도, 같은 카드의 다른 필드도 산출 그대로 남는다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    path = _card_path(assembly)
    before = _view_body(assembly)

    _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=_view_key().as_dict(),
            correction={"view_path": path, "corrected_fields": {"title": "고친 제목"}},
        ),
    )

    after = _view_body(assembly)
    assert _card_at(assembly, path)["description"] == _card_at_in(before, path)["description"]
    assert {k: v for k, v in after.items() if k != "summaryBase"} == {
        k: v for k, v in before.items() if k != "summaryBase"
    }


def _card_at_in(body: dict, path: str) -> dict:
    node: object = body
    for part in path.split("."):
        node = node[int(part)] if isinstance(node, list) else node[part]
    return node  # type: ignore[return-value]


def test_view_patch_does_not_touch_the_source_fact() -> None:
    """근원은 그대로다 — 다른 경계·반대 언어·다음 회차 뷰에는 옛 값이 남는 것이 이 경로의 대가다."""
    assembly, _deps, handles, store, _clock = _completed_pipeline()
    before = handles["stores"].delta.all_versions(E2E_ANIME, _BOUNDARY, E2E_BLOCK)

    _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=_view_key().as_dict(),
            correction={
                "view_path": _card_path(assembly),
                "corrected_fields": {"title": "뷰만 고친다"},
            },
        ),
    )

    after = handles["stores"].delta.all_versions(E2E_ANIME, _BOUNDARY, E2E_BLOCK)
    assert len(after) == len(before)  # 교정판 delta는 서지 않는다
    assert _view_body(assembly, _view_key(lang=LANG_EN))["summaryBase"][0]["title"] != "뷰만 고친다"


def test_a_rematerialization_with_a_new_output_stacks_a_version_and_keeps_the_patch() -> None:
    """원천이 바뀌어 다음 산출이 달라져도 교정본이 대표로 남고 새 산출은 판으로만 쌓인다.

    사람 문장이 기계 문장으로 조용히 바뀌면 고친 내용이 사라진 것을 검수자가 알 수 없다. 근원이
    개선된 경우도 쌓인 판으로 보이므로 개선이 가려지지 않는다 — 대표로 올리는 주체가 사람일 뿐이다.
    """
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    key, path = _view_key(), _card_path(assembly)
    machine = assembly.view_repository.get_view(key)
    _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=key.as_dict(),
            correction={"view_path": path, "corrected_fields": {"title": "교정본 제목"}},
        ),
    )
    assert _card_at(assembly, path)["title"] == "교정본 제목"
    slot = assembly.view_repository.view_store
    edit_version = slot.active_version(key)

    improved = patch_payload(machine.payload, path, {"title": "개선된 산출 제목"})
    assert assembly.view_repository.write_view(replace(machine, payload=improved)) is STACKED

    assert _card_at(assembly, path)["title"] == "교정본 제목"  # 대표는 교정본 그대로
    assert assembly.view_repository.get_view(key).admin_edited is True
    assert slot.active_version(key) == edit_version
    inner = getattr(slot, "inner", slot)
    marker = (key.anime_id, key.boundary_n, key.lang, key.block_type)
    assert inner.version_log[marker][-1].payload == improved  # 개선은 판 이력에 보인다


def test_a_rematerialization_with_the_same_output_keeps_the_patch() -> None:
    """원천이 그대로라 산출이 교정 직전 판과 같으면 교정본을 남긴다 — 새 판도 쌓지 않는다.

    같은 기계 문장을 다시 내놓으면서 사람 문장을 지우면, 어드민은 아무것도 바뀌지 않은 뷰를 매 잡마다
    다시 고쳐야 한다(10-13 체인소 맨 5화 타임라인 실측 — 명령 없는 번역 재조립). 개선이 가려지는
    함정은 없다 — 산출이 같다.
    """
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    key, path = _view_key(), _card_path(assembly)
    machine = assembly.view_repository.get_view(key)
    _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=key.as_dict(),
            correction={"view_path": path, "corrected_fields": {"title": "교정본 제목"}},
        ),
    )
    assert _card_at(assembly, path)["title"] == "교정본 제목"

    # 명령 없는 재조립(계획 단계 재판별) — 산출이 교정 바탕과 같다.
    assembly.view_repository.write_view(replace(machine, judge_input_digest="re-judged"))

    assert _card_at(assembly, path)["title"] == "교정본 제목"  # 같은 산출 — 교정 유지
    assert assembly.view_repository.get_view(key).admin_edited is True


def test_an_explicit_regen_replaces_the_patch_even_with_the_same_output() -> None:
    """어드민이 직접 「다시 만들라」고 한 뷰는 산출이 교정 바탕과 같아도 교정을 대체한다.

    교정을 지키면 명령이 소화됐는데 화면은 그대로다 — 게시된 사람 수정본을 기계 산출로 되돌릴
    마지막 길(바탕 판이 게시된 적 없으면 되돌리기·판 선택이 막힌다)이 사라진다.
    """
    assembly, _deps, _handles, store, clock = _completed_pipeline()
    key, path = _view_key(), _card_path(assembly)
    machine_title = _card_at(assembly, path)["title"]
    _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=key.as_dict(),
            correction={"view_path": path, "corrected_fields": {"title": "교정본 제목"}},
        ),
    )

    _digest(assembly, store, _command(BLOCK_REGEN, target=key.as_dict()))
    _digest_only_job(assembly, store, clock)

    assert _card_at(assembly, path)["title"] == machine_title
    assert assembly.view_repository.get_view(key).admin_edited is False


def test_a_patched_version_is_marked_so_the_version_list_can_tell_them_apart() -> None:
    """표시가 없으면 판 목록에서 「파이프라인 산출」과 「사람 수정본」이 구별되지 않는다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    key, path = _view_key(), _card_path(assembly)
    assert assembly.view_repository.get_view(key).admin_edited is False  # 산출 판

    _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=key.as_dict(),
            correction={"view_path": path, "corrected_fields": {"title": "사람 수정본"}},
        ),
    )

    assert assembly.view_repository.get_view(key).admin_edited is True


def test_redelivering_the_same_view_patch_does_not_stack_a_new_version() -> None:
    """이미 그 값이면 같은 본문의 새 판을 쌓지 않는다(멱등) — 되돌릴 판 목록이 재전달로 부풀지 않는다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    key, path = _view_key(), _card_path(assembly)
    correction = {"view_path": path, "corrected_fields": {"title": "한 번만 쌓인다"}}
    _digest(assembly, store, _command(DELTA_CORRECT, target=key.as_dict(), correction=correction))
    version = assembly.view_repository.view_store.active_version(key)

    _digest(assembly, store, _command(DELTA_CORRECT, target=key.as_dict(), correction=correction))

    assert assembly.view_repository.view_store.active_version(key) == version


def test_a_view_patch_path_that_does_not_exist_is_rejected_not_silently_dropped() -> None:
    """조용히 성공으로 닫으면 어드민 화면에는 교정이 반영된 것처럼 보인다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()

    fulfilled, sink = _digest(
        assembly,
        store,
        _command(
            DELTA_CORRECT,
            target=_view_key().as_dict(),
            correction={"view_path": "summaryBase.99", "corrected_fields": {"title": "x"}},
        ),
    )

    assert fulfilled == []  # 비차단 잔존(다음 증분 잡 재시도)
    assert any("CorrectionShapeInvalid" in detail for detail in _digest_failure_markers(sink))


@pytest.mark.parametrize(
    "correction",
    [
        {"fold_key": "k", "view_path": "summaryBase.0", "corrected_fields": {"title": "x"}},
        {"corrected_fields": {"title": "x"}},
        {"view_path": "summaryBase.0", "corrected_fields": {"title": "x"}, "episode_ordinal": 1},
    ],
    ids=["both-mechanisms", "neither-mechanism", "delta-key-on-a-view-patch"],
)
def test_an_ambiguous_correction_shape_is_rejected(correction: dict) -> None:
    """어느 기전을 의도했는지 알 수 없는 형태는 한쪽을 골라 진행하지 않는다(명시 거부)."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()

    fulfilled, sink = _digest(
        assembly,
        store,
        _command(DELTA_CORRECT, target=_view_key().as_dict(), correction=correction),
    )

    assert fulfilled == []
    assert any("CorrectionShapeInvalid" in detail for detail in _digest_failure_markers(sink))


# ── 수리 지침(재생성형 명령) ──────────────────────────────────────────
def test_block_regen_digest_carries_the_repair_instruction_with_the_source_reservation() -> None:
    """지침은 예약과 한 몸이다 — 소화가 **원어 뷰** 예약에 싣고(번역 뷰는 새 원문을 옮길 뿐),
    재산출이 착지하면 예약과 함께 풀린다. 어느 언어 뷰에서 요청했든 같다(EN-first)."""
    assembly, _deps, _handles, store, clock = _completed_pipeline()
    key = _view_key()  # 한국어 뷰에서 요청
    source = _view_key(lang=LANG_EN)
    repo = assembly.view_repository

    _digest(
        assembly, store, _command(BLOCK_REGEN, target=key.as_dict(), instruction="  더 간결하게 쓴다  ")
    )
    assert repo.regen_instruction(source) == "더 간결하게 쓴다"  # 공백은 접는다
    assert repo.regen_instruction(key) is None  # 번역 뷰 예약에는 지침이 없다

    _digest_only_job(assembly, store, clock)

    assert repo.regen_instruction(source) is None  # 예약 수명 = 재생성 1회 — 지침도 같이 사라진다
    assert repo.stored_input_hash(source) is not None
    assert repo.stored_input_hash(key) is not None  # 번역 뷰도 같은 잡에서 다시 착지했다
    assert _planned_keys(assembly) == []


def test_retranslate_digest_carries_the_instruction_only_to_the_commanded_view() -> None:
    """재번역의 동반 재생성(같은 원문을 쓰던 뷰)에는 지침이 실리지 않는다 — 어드민이 지목한 뷰만."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    key = _view_key()
    repo = assembly.view_repository
    other = _view_key(boundary=1)

    _digest(assembly, store, _command(RETRANSLATE, target=key.as_dict(), instruction="제목은 명사구"))

    assert repo.regen_instruction(key) == "제목은 명사구"
    assert repo.regen_instruction(other) is None


def test_two_instructions_for_one_view_in_one_job_are_both_kept() -> None:
    """뒤에 온 명령이 앞의 지침을 지우지 않는다 — 둘 다 재생성 프롬프트에 실린다. 재생성 지침은
    원어 뷰 예약에, 재번역 지침은 번역 뷰 예약에 각각 쌓인다."""
    assembly, _deps, _handles, store, _clock = _completed_pipeline()
    key = _view_key()
    source = _view_key(lang=LANG_EN)
    repo = assembly.view_repository

    _digest(assembly, store, _command(BLOCK_REGEN, target=key.as_dict(), instruction="첫 지침"))
    _digest(assembly, store, _command(BLOCK_REGEN, target=source.as_dict(), instruction="둘째 지침"))
    _digest(assembly, store, _command(BLOCK_REGEN, target=key.as_dict()))  # 지침 없는 재전달
    _digest(assembly, store, _command(RETRANSLATE, target=key.as_dict(), instruction="번역 지침"))

    assert repo.regen_instruction(source) == "첫 지침\n둘째 지침"
    assert repo.regen_instruction(key) == "번역 지침"
