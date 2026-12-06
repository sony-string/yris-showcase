"""소스 매핑 채널 — 매핑 상태 전체 표면 + 확정 명령 + collect 소화기.

수술 전 이 테이블의 미해소분은 **읽기 표면도 쓰기 명령도 없는 사서함**이었고, 그 뒤 세운 읽기 뷰는
반대로 미해소분만 담아 정상 매핑된 작품에서 화면이 비었다. 지금 표면은 상태 전체를 싣고 갈래를
`mapping_state` 한 축으로 낸다. 여기 테스트는 조각들이 한 줄로 이어지는지를 본다: 표면 노출 →
확정 명령 적재 → 소화가 그 행을 manual로 확정 → 다음 수집이 그 확정을 매칭 0순위로 되싣는다
(회차 제목이 통산에 결합).

자막 계약(`v_subtitle_mapping`·`mapping_correct`)은 불변이어야 한다 — 그 단정도 여기 있다.
"""

from __future__ import annotations

from datetime import UTC, datetime

import pytest
from adapters.base import Provenance
from contracts import enums
from contracts.enums import ContractEnumError
from pipeline.collect.commands import (
    SOURCE_MAPPING_CORRECT,
    make_source_mapping_correct_digester,
)
from pipeline.collect.store import CHANNEL_AUTO, CHANNEL_MANUAL, InMemoryCollectStore, SourceMapping
from pipeline.collect.types import AxisEntry

from tests.support.publish_fixtures import make_contract_store

_AT = datetime(2026, 7, 30, 12, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_ANIME = 104
_SOURCE = "tmdb"


def _unmapped(source_key: str, *, marker: str | None = "tmdb_mapping_unresolved") -> SourceMapping:
    return SourceMapping(
        anime_id=_ANIME,
        source=_SOURCE,
        source_key=source_key,
        episode_ordinal=None,
        provenance=Provenance(source=_SOURCE, revision="r7"),
        marker=marker,
    )


def _axis_entry(ordinal: int) -> AxisEntry:
    return AxisEntry(
        ordinal=ordinal,
        season=1,
        in_season_no=ordinal,
        title=f"Episode {ordinal}",
        provenance=Provenance("fandom", "r1"),
    )


def _seeded(*source_keys: str) -> tuple[object, object, InMemoryCollectStore]:
    """미해소 큐 행 + **축**(확정 대상 회차의 실재 근거 — 축 밖 확정은 계약 밖이다)."""
    collect = InMemoryCollectStore()
    collect.put_axis(_ANIME, tuple(_axis_entry(n) for n in (39, 42)))
    for key in source_keys:
        collect.put_source_mapping(_unmapped(key))
    store, job_store = make_contract_store(source_mapping_source=collect)
    return store, job_store, collect


# ── 읽기 뷰 ──────────────────────────────────────────────────────────
def test_pending_rows_are_exposed_with_their_failure_marker() -> None:
    """검수 대상 행이 어드민 읽기 표면에 뜬다 — 키·실패 사유·소스 리비전이 교정의 재료다."""
    store, _, _ = _seeded("s0e3", "s1e5")
    rows = store.source_mappings(_ANIME)
    assert [(r.source, r.source_key) for r in rows] == [("tmdb", "s0e3"), ("tmdb", "s1e5")]
    assert all(r.marker == "tmdb_mapping_unresolved" for r in rows)
    assert all(r.source_revision == "r7" for r in rows)
    assert all(r.mapping_state == "review_required" for r in rows)
    assert all(r.correction_channel is None for r in rows)  # 아직 아무도 안 붙였다


def test_a_confirmed_row_stays_on_the_surface_as_a_mapped_one() -> None:
    """해소분은 표면을 떠나지 않는다 — 「붙었다」를 볼 자리가 없으면 화면이 정상 작품에서 빈다."""
    store, _, collect = _seeded("s1e5")
    assert collect.confirm_source_mapping(_ANIME, _SOURCE, "s1e5", 42) is True

    rows = store.source_mappings(_ANIME)

    assert [(r.mapping_state, r.episode_ordinal, r.correction_channel) for r in rows] == [
        ("auto_mapped", 42, CHANNEL_MANUAL)  # 붙었다 + 어디에 + 누가
    ]


def test_the_surface_is_empty_when_the_producer_store_is_not_wired() -> None:
    """생산자 스토어 미배선 = 그 표면 미제공(빈 목록 — 픽스처 쌍둥이를 두지 않는다)."""
    store, _ = make_contract_store()
    assert store.source_mappings(_ANIME) == []


def test_subtitle_mapping_surface_contract_is_untouched() -> None:
    """자막 표면 계약 불변 — 소스 매핑 표면이 그 표면을 일반화하지 않는다."""
    store, _, _ = _seeded("s1e5")
    assert store.subtitle_mapping(_ANIME) == []  # 같은 작품이라도 자막 축은 별개 모수


def test_the_subtitle_axis_never_appears_on_the_source_mapping_surface() -> None:
    """같은 백킹을 쓰지만 자막 축은 자기 표면이 전량 싣는다 — 여기 실으면 행이 두 번 센다."""
    store, _, collect = _seeded("s0e3")
    collect.put_source_mapping(
        SourceMapping(
            anime_id=_ANIME,
            source="subs",
            source_key="anilist-21\x1fop-01.srt",
            episode_ordinal=1,
            provenance=Provenance(source="subs", revision="r1"),
        )
    )

    assert [r.source for r in store.source_mappings(_ANIME)] == ["tmdb"]


# ── 쓰기 명령 계약 ───────────────────────────────────────────────────
def test_source_mapping_correct_command_is_enqueued_with_its_own_target_shape() -> None:
    """확정 명령 계약 — target `{anime_id, source, source_key}` · correction `{ordinal}`."""
    store, job_store, _ = _seeded("s0e3")
    command_id = store.enqueue_review_command(
        SOURCE_MAPPING_CORRECT,
        {"anime_id": _ANIME, "source": _SOURCE, "source_key": "s0e3"},
        {"ordinal": 39},
        actor_name=_ACTOR,
        at=_AT,
    )
    commands = job_store.unfulfilled_commands(_ANIME)
    assert [(c.command_id, c.command_type) for c in commands] == [
        (command_id, SOURCE_MAPPING_CORRECT)
    ]
    assert commands[0].correction == {"ordinal": 39}


@pytest.mark.parametrize(
    ("target_key", "correction"),
    [
        ({"anime_id": _ANIME, "source": _SOURCE}, {"ordinal": 39}),  # source_key 결손
        ({"anime_id": _ANIME, "source": _SOURCE, "entry": "e", "file": "f"}, {"ordinal": 39}),
        ({"anime_id": _ANIME, "source": _SOURCE, "source_key": "s0e3"}, None),  # correction 결손
        ({"anime_id": _ANIME, "source": _SOURCE, "source_key": "s0e3"}, {"season": 2}),
    ],
    ids=["missing_source_key", "subtitle_shape", "no_correction", "wrong_correction_key"],
)
def test_malformed_source_mapping_correct_is_rejected_at_enqueue(target_key, correction) -> None:
    """형태 위반은 **적재 시점**에 끊는다(소화 시점 마커로만 드러나면 어드민은 반영됐다고 읽는다)."""
    store, _, _ = _seeded("s0e3")
    with pytest.raises(ContractEnumError):
        store.enqueue_review_command(
            SOURCE_MAPPING_CORRECT, target_key, correction, actor_name=_ACTOR, at=_AT
        )


def test_command_vocabulary_carries_both_mapping_types_separately() -> None:
    """자막 교정과 소스 매핑 확정은 **별개 유형**이다(형태·소화 슬라이스가 다르다)."""
    assert SOURCE_MAPPING_CORRECT in enums.COMMAND_TYPES
    assert enums.COMMAND_TARGET_KEY_FIELDS[SOURCE_MAPPING_CORRECT] != (
        enums.COMMAND_TARGET_KEY_FIELDS["mapping_correct"]
    )


# ── 소화기 ───────────────────────────────────────────────────────────
def test_digest_confirms_the_queued_row_as_manual() -> None:
    """소화 = 통산 확정 + provenance=manual + 실패 마커 소멸(큐에서 제외)."""
    store, _, collect = _seeded("s0e3")
    digest = make_source_mapping_correct_digester(collect)
    command = _command({"anime_id": _ANIME, "source": _SOURCE, "source_key": "s0e3"}, {"ordinal": 39})
    assert digest(command, None) is True
    row = collect.get_source_mappings(_ANIME)[0]
    assert (row.episode_ordinal, row.correction_channel, row.marker) == (39, CHANNEL_MANUAL, None)
    assert [r.mapping_state for r in store.source_mappings(_ANIME)] == ["auto_mapped"]


def test_digest_of_an_ordinal_outside_the_axis_fails_instead_of_emptying_the_queue() -> None:
    """축 밖 통산으로는 확정되지 않는다 — 큐에서만 빠지고 결합할 회차가 없으면 조용한 구멍이다.

    쓰기 계약 ④(메타 수기 교정)의 「축 내 실재 회차」 검증과 같은 규율이다.
    """
    store, _, collect = _seeded("s0e3")
    digest = make_source_mapping_correct_digester(collect)
    command = _command({"anime_id": _ANIME, "source": _SOURCE, "source_key": "s0e3"}, {"ordinal": 9999})
    assert digest(command, None) is False
    assert collect.get_source_mappings(_ANIME)[0].episode_ordinal is None
    # 확정되지 않았으므로 그 행은 검수 대상으로 그대로 남는다.
    assert [r.mapping_state for r in store.source_mappings(_ANIME)] == ["review_required"]


def test_digest_of_a_key_absent_from_the_queue_fails_instead_of_creating_a_row() -> None:
    """큐에 없는 키의 확정은 소화 실패다 — 조용히 행을 만들면 오타 키가 영구 매핑으로 남는다."""
    _, _, collect = _seeded("s0e3")
    digest = make_source_mapping_correct_digester(collect)
    command = _command({"anime_id": _ANIME, "source": _SOURCE, "source_key": "s9e9"}, {"ordinal": 39})
    assert digest(command, None) is False
    assert [m.source_key for m in collect.get_source_mappings(_ANIME)] == ["s0e3"]


@pytest.mark.parametrize(
    ("target_key", "correction"),
    [
        ({"source": _SOURCE, "source_key": "s0e3"}, {"ordinal": 39}),
        ({"anime_id": _ANIME, "source": _SOURCE, "source_key": "s0e3"}, {"ordinal": "39"}),
        ({"anime_id": _ANIME, "source": _SOURCE, "source_key": "s0e3"}, {"ordinal": True}),
        ({"anime_id": _ANIME, "source": _SOURCE, "source_key": ""}, {"ordinal": 39}),
    ],
    ids=["no_anime", "ordinal_string", "ordinal_bool", "blank_key"],
)
def test_digest_rejects_contract_violating_payloads_without_touching_the_store(
    target_key, correction
) -> None:
    """소화기 표면은 비차단이다 — 계약 위반 페이로드는 False(그 명령만 미소화 잔존)."""
    _, _, collect = _seeded("s0e3")
    digest = make_source_mapping_correct_digester(collect)
    assert digest(_command(target_key, correction), None) is False
    assert collect.get_source_mappings(_ANIME)[0].episode_ordinal is None


# ── 재수집 보호 ──────────────────────────────────────────────────────
def test_recollection_does_not_revert_a_confirmed_mapping() -> None:
    """수기 우선 — 확정분이 다음 잡의 결정적 재산출에서 미해소로 되돌아가지 않는다.

    이 보호가 없으면 확정한 회차가 매 런 큐로 복귀해 교정 채널 자체가 무용해진다.
    """
    store, _, collect = _seeded("s0e3")
    collect.confirm_source_mapping(_ANIME, _SOURCE, "s0e3", 39)
    collect.put_source_mapping(_unmapped("s0e3"))  # 재수집의 auto 재산출(다시 미해소로 적재 시도)
    row = collect.get_source_mappings(_ANIME)[0]
    assert (row.episode_ordinal, row.correction_channel) == (39, CHANNEL_MANUAL)
    assert [r.mapping_state for r in store.source_mappings(_ANIME)] == ["auto_mapped"]


def test_auto_rows_are_still_overwritten_by_recollection() -> None:
    """auto 행은 그대로 갱신된다(수기 우선이 재수집 전체를 얼리지 않는다)."""
    _, _, collect = _seeded("s0e3")
    collect.put_source_mapping(_unmapped("s0e3", marker="tmdb_mapping_unresolved_v2"))
    row = collect.get_source_mappings(_ANIME)[0]
    assert (row.marker, row.correction_channel) == ("tmdb_mapping_unresolved_v2", CHANNEL_AUTO)


def test_a_pending_row_carries_the_source_title_and_air_date_of_the_failed_item() -> None:
    """내부 식별 코드와 실패 사유만으로는 어드민이 「이 항목이 무슨 회차인가」를 알 수 없다."""
    collect = InMemoryCollectStore()
    collect.put_axis(_ANIME, (_axis_entry(39),))
    collect.put_source_mapping(
        SourceMapping(
            anime_id=_ANIME,
            source=_SOURCE,
            source_key="s2e13",
            episode_ordinal=None,
            provenance=Provenance(source=_SOURCE, revision="r7"),
            marker="tmdb_mapping_unresolved",
            source_title_en="Nightmare Luffy",
            source_title_ko="악몽의 루피",
            source_air_date="2008-01-06",
        )
    )
    store, _job_store = make_contract_store(source_mapping_source=collect)

    row = store.source_mappings(_ANIME)[0]
    assert (row.source_title_en, row.source_title_ko, row.source_air_date) == (
        "Nightmare Luffy",
        "악몽의 루피",
        "2008-01-06",
    )


def test_source_metadata_is_absent_rather_than_invented_when_the_source_omits_it() -> None:
    """소스가 주지 않은 값을 지어내면 어드민이 그 값으로 잘못 확정한다."""
    store, _, _collect = _seeded("s0e3")
    row = store.source_mappings(_ANIME)[0]
    assert (row.source_title_en, row.source_title_ko, row.source_air_date) == (None, None, None)


def _command(target_key: dict, correction: dict | None):
    """소화기 입력 명령(러너가 넘기는 `ReviewCommand`의 소화기 소비 필드만)."""
    from uuid import NAMESPACE_URL, uuid5

    from orchestration.store import ReviewCommand

    return ReviewCommand(
        command_id=uuid5(NAMESPACE_URL, f"cmd/{target_key}/{correction}"),
        anime_id=_ANIME,
        command_type=SOURCE_MAPPING_CORRECT,
        target_key=target_key,
        correction=correction,
    )
