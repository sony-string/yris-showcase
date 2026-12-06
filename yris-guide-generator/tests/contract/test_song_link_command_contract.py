"""링크 명령 2종 적재 계약 — `song_link_confirm|reject`(케이스 30 명령 형태분).

두 형태(후보 승인 `{link_id}` / 수기 신규 `{anime_id,song_key,platform}` + `correction.url`)가
**적재 시점에** 갈리는지를 본다. 소화·상태 반영은 소관이라 여기선 계약 표면까지다.
"""

from __future__ import annotations

import uuid
from datetime import UTC, datetime, timedelta

import pytest
from contracts import enums
from pipeline.process.song_link import LinkPlatform, LinkStatus, SongLink
from pipeline.process.song_store import InMemorySongLinkStore

from tests.support.publish_fixtures import make_contract_store

_AT = datetime(2026, 7, 28, 12, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_ANIME = 42
_LINK_ID = uuid.UUID(int=77)


def _store():
    links = InMemorySongLinkStore()
    links.upsert_link(
        SongLink(
            link_id=_LINK_ID,
            anime_id=_ANIME,
            song_key="op1",
            song_title="Kaikai Kitan",
            platform=LinkPlatform.YOUTUBE,
            last_verified_at=_AT,
            verify_due_at=_AT + timedelta(days=30),
            external_id="vid-a",
            url="https://www.youtube.com/watch?v=vid-a",
            status=LinkStatus.CANDIDATE,
        )
    )
    return make_contract_store(link_source=links)


def test_candidate_confirm_resolves_anime_id_from_the_link_row() -> None:
    # `{link_id}` 형태엔 anime_id가 없다 — 백킹 행에서 역산해야 명령이 그 작품 큐에 잡힌다.
    store, job_store = _store()

    command_id = store.enqueue_review_command(
        "song_link_confirm", {"link_id": str(_LINK_ID)}, actor_name=_ACTOR, at=_AT
    )

    commands = job_store.unfulfilled_commands(_ANIME)
    assert [c.command_id for c in commands] == [command_id]
    assert commands[0].command_type == "song_link_confirm"


def test_manual_confirm_requires_a_url_correction() -> None:
    # 수기 신규는 소화 시점에 URL에서 최소 식별자를 뽑는다 — url 없으면 **적재 시점에** 거부한다.
    store, _ = _store()
    target = {"anime_id": _ANIME, "song_key": "ed1", "platform": "spotify"}

    with pytest.raises(enums.ContractEnumError):
        store.enqueue_review_command("song_link_confirm", target, actor_name=_ACTOR, at=_AT)

    command_id = store.enqueue_review_command(
        "song_link_confirm",
        target,
        {"url": "https://open.spotify.com/track/t1"},
        actor_name=_ACTOR,
        at=_AT,
    )
    assert command_id is not None


def test_candidate_confirm_rejects_a_correction_payload() -> None:
    """후보 승인은 상태 전이뿐이라 교정값을 갖지 않는다 — 형태별 규칙이 유형 단독 규칙을 이긴다."""
    store, _ = _store()

    with pytest.raises(enums.ContractEnumError):
        store.enqueue_review_command(
            "song_link_confirm",
            {"link_id": str(_LINK_ID)},
            {"url": "https://www.youtube.com/watch?v=vid-b"},
            actor_name=_ACTOR,
            at=_AT,
        )


def test_link_command_with_neither_shape_is_rejected() -> None:
    store, _ = _store()

    with pytest.raises(enums.ContractEnumError):
        store.enqueue_review_command(
            "song_link_confirm", {"song_key": "op1"}, actor_name=_ACTOR, at=_AT
        )


def test_manual_confirm_platform_is_validated_against_the_enum() -> None:
    store, _ = _store()

    with pytest.raises(enums.ContractEnumError):
        store.enqueue_review_command(
            "song_link_confirm",
            {"anime_id": _ANIME, "song_key": "ed1", "platform": "niconico"},
            {"url": "https://example.test/x"},
            actor_name=_ACTOR,
            at=_AT,
        )


def test_reject_takes_link_id_only_and_carries_no_correction() -> None:
    store, _ = _store()

    store.enqueue_review_command(
        "song_link_reject", {"link_id": str(_LINK_ID)}, actor_name=_ACTOR, at=_AT
    )

    with pytest.raises(enums.ContractEnumError):
        store.enqueue_review_command(
            "song_link_reject",
            {"link_id": str(_LINK_ID)},
            {"url": "https://example.test/x"},
            actor_name=_ACTOR,
            at=_AT,
        )


def test_command_for_an_absent_link_is_rejected_rather_than_orphaned() -> None:
    store, _ = _store()

    with pytest.raises(enums.ContractEnumError):
        store.enqueue_review_command(
            "song_link_reject", {"link_id": str(uuid.UUID(int=999))}, actor_name=_ACTOR, at=_AT
        )
