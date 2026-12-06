"""자막 부재 확인 채널 + 무자막 생성 신호 표면.

수술 전 자막 부재는 **자동 판정 + 조용한 폴백**이었고, 그 회차가 자막 없이 생성됐다는 사실은
기록에만 있고 읽는 곳이 없었다(쓰기 전용 필드). 여기 테스트는 세 조각이 한 줄로 이어지는지를 본다:
부재 후보가 큐에 뜬다 → 확정 명령이 자기 형태로 적재된다 → 소화가 그 회차를 열어 폴백이 진행되고,
무자막으로 만든 회차가 읽기 표면에 남는다.

자막 매핑 큐(파일 단위)와 이 표면(회차 단위)은 별개다 — 그 단정도 여기 있다.
"""

from __future__ import annotations

from datetime import UTC, datetime

import pytest
from contracts import enums
from contracts.enums import ContractEnumError
from orchestration.increment import SUBTITLE_ABSENCE_CONFIRM
from pipeline.subtitle.records import AbsenceIssue, EpisodeDeriveRecord
from pipeline.subtitle.store_memory import InMemorySubtitleStore

from tests.support.publish_fixtures import make_contract_store

_AT = datetime(2026, 8, 2, 12, 0, 0, tzinfo=UTC)
_ANIME = 104
_ACTOR = "김검수"
_SOURCE = "subs"


def _seeded(*ordinals: int):
    subtitle = InMemorySubtitleStore()
    for n in ordinals:
        subtitle.put_absence_issue(
            AbsenceIssue(
                anime_id=_ANIME, episode_ordinal=n, source=_SOURCE,
                candidate_count=1, marker="배정 자막 0건",
            )
        )
    store, job_store = make_contract_store(subtitle_status_source=subtitle)
    return store, job_store, subtitle


# ── 읽기 표면 ────────────────────────────────────────────────────────
def test_absence_queue_exposes_unconfirmed_episodes_with_their_candidate_count() -> None:
    """후보 수가 함께 실려야 어드민이 「부재 확정 전에 후보 파일부터 본다」를 알 수 있다."""
    store, _, _ = _seeded(3, 7)
    rows = store.subtitle_absence_queue(_ANIME)
    assert [(r.source, r.episode_ordinal) for r in rows] == [("subs", 3), ("subs", 7)]
    assert all(r.candidate_count == 1 for r in rows)
    assert all(r.marker for r in rows)
    assert all(r.is_confirmed is False for r in rows)  # 이 표면의 술어 = 미확정분만


def test_confirmed_episodes_leave_the_queue() -> None:
    store, _, subtitle = _seeded(3)
    assert subtitle.confirm_absence_issue(_ANIME, _SOURCE, 3) is True
    assert store.subtitle_absence_queue(_ANIME) == []


def test_surfaces_are_empty_when_the_producer_store_is_not_wired() -> None:
    """생산자 스토어 미배선 = 그 표면 미제공(픽스처 쌍둥이를 두지 않는다)."""
    store, _ = make_contract_store()
    assert store.subtitle_absence_queue(_ANIME) == []
    assert store.subtitle_derive_signals(_ANIME) == []


def test_subtitle_mapping_surface_contract_is_untouched() -> None:
    """자막 매핑 표면 계약 불변 — 부재 확인은 그 표면을 일반화하지 않고 별도 뷰·별도 명령으로 낸다."""
    store, _, _ = _seeded(3)
    assert store.subtitle_mapping(_ANIME) == []  # 같은 작품이라도 파일 단위 표면은 별개 모수


# ── 무자막 생성 신호 표면 ────────────────────────────────────────────
def _derive(ordinal: int, **kwargs) -> EpisodeDeriveRecord:
    base = {
        "anime_id": _ANIME, "episode_ordinal": ordinal, "status": "ok", "fact_count": 3,
        "track": "plain",
    }
    base.update(kwargs)
    return EpisodeDeriveRecord(**base)


def test_derive_signal_surface_carries_subtitleless_episodes() -> None:
    """자막 없이 만든 회차가 화면에 도달한다 — 종전에는 기록만 있고 소비처가 0이었다."""
    subtitle = InMemorySubtitleStore()
    subtitle.put_episode_derive(
        _derive(4, status="fallback", fact_count=0, track=None, is_fallback=True,
                sentinel_names_masked=True, marker="부재 확정 후 위키-only 진행")
    )
    store, _ = make_contract_store(subtitle_status_source=subtitle)

    rows = store.subtitle_derive_signals(_ANIME)
    assert [r.episode_ordinal for r in rows] == [4]
    assert rows[0].is_fallback is True
    assert rows[0].track is None
    assert rows[0].marker


def test_derive_signal_surface_carries_the_recall_badge_with_its_basis() -> None:
    # 비율과 판정 기준을 함께 실어야 「짧은 회차라 적은 것」과 「모델이 덜 뽑은 것」을 사람이 가른다.
    subtitle = InMemorySubtitleStore()
    subtitle.put_episode_derive(
        _derive(5, fact_count=1, dialogue_line_count=300, recall_ratio=0.0033,
                recall_signal_ratio=0.02, recall_signal=True, marker="참고 신호")
    )
    store, _ = make_contract_store(subtitle_status_source=subtitle)

    row = store.subtitle_derive_signals(_ANIME)[0]
    assert row.recall_signal is True
    assert row.recall_ratio == pytest.approx(0.0033)
    assert row.recall_signal_ratio == pytest.approx(0.02)
    assert row.dialogue_line_count == 300


def test_derive_signal_surface_skips_normal_and_buffer_episodes() -> None:
    """봐 둘 것이 있는 회차의 목록이지 전 회차 상태표가 아니다 — 정상·버퍼는 실리지 않는다."""
    subtitle = InMemorySubtitleStore()
    subtitle.put_episode_derive(_derive(1))  # 정상
    subtitle.put_episode_derive(_derive(2, status="fallback", is_fallback=True, is_buffer=True))
    subtitle.put_episode_derive(_derive(3, status="isolated", isolated=True, marker="전체 실패"))
    store, _ = make_contract_store(subtitle_status_source=subtitle)

    assert [r.episode_ordinal for r in store.subtitle_derive_signals(_ANIME)] == [3]


# ── 쓰기 명령 계약 ───────────────────────────────────────────────────
def test_absence_confirm_command_is_enqueued_with_its_own_target_shape() -> None:
    """확정 명령 계약 — target `{anime_id, source, episode_ordinal}` · correction 없음."""
    store, job_store, _ = _seeded(3)
    command_id = store.enqueue_review_command(
        SUBTITLE_ABSENCE_CONFIRM,
        {"anime_id": _ANIME, "source": _SOURCE, "episode_ordinal": 3},
        actor_name=_ACTOR,
        at=_AT,
    )
    command = next(c for c in job_store.unfulfilled_commands(_ANIME) if c.command_id == command_id)
    assert command.command_type == SUBTITLE_ABSENCE_CONFIRM
    assert command.target_key["episode_ordinal"] == 3
    assert command.correction is None


def test_absence_confirm_rejects_the_file_shaped_target_of_the_mapping_queue() -> None:
    """파일 단위 키로는 확정할 수 없다 — 두 큐의 해소 수단이 섞이면 어느 쪽도 신뢰할 수 없다."""
    store, _, _ = _seeded(3)
    with pytest.raises(ContractEnumError):
        store.enqueue_review_command(
            SUBTITLE_ABSENCE_CONFIRM,
            {"anime_id": _ANIME, "source": _SOURCE, "entry": "e1", "file": "f1.srt"},
            actor_name=_ACTOR,
            at=_AT,
        )


def test_absence_confirm_carries_no_correction_payload() -> None:
    # 값을 고치는 명령이 아니라 상태를 승인하는 명령이다.
    store, _, _ = _seeded(3)
    with pytest.raises(ContractEnumError):
        store.enqueue_review_command(
            SUBTITLE_ABSENCE_CONFIRM,
            {"anime_id": _ANIME, "source": _SOURCE, "episode_ordinal": 3},
            correction={"ordinal": 3},
            actor_name=_ACTOR,
            at=_AT,
        )


def test_absence_confirm_is_in_the_code_layer_vocabulary() -> None:
    assert SUBTITLE_ABSENCE_CONFIRM in enums.COMMAND_TYPES
    assert enums.COMMAND_TARGET_KEY_FIELDS[SUBTITLE_ABSENCE_CONFIRM] == (
        ("anime_id", "source", "episode_ordinal"),
    )
    assert SUBTITLE_ABSENCE_CONFIRM in enums.COMMAND_CORRECTION_FORBIDDEN


def test_empty_correction_object_is_rejected_like_the_sql_contract_does() -> None:
    """빈 객체도 계약 위반이다 — SQL은 NULL 여부로 보므로, 파이썬만 참/거짓으로 보면 `{}`가 코드
    검증을 통과했다가 실 함수에서 거부된다(인메모리 테스트는 초록인 채 프로덕션만 깨진다).
    """
    store, _, _ = _seeded(3)
    with pytest.raises(ContractEnumError):
        store.enqueue_review_command(
            SUBTITLE_ABSENCE_CONFIRM,
            {"anime_id": _ANIME, "source": _SOURCE, "episode_ordinal": 3},
            correction={},
            actor_name=_ACTOR,
            at=_AT,
        )
