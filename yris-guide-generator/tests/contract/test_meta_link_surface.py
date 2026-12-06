"""메타·링크 계약 표면 — `v_anime_meta`·`v_song_link`·쓰기 계약 ④(케이스 27~30).

두 뷰와 교정 함수는 **생산자 스토어 위의 표면**이다(anime_meta = collect · song_link =
process) — 여기 테스트는 그 위임이 실제로 서 있는지(픽스처 쌍둥이가 아닌지)와 계약 문면이
고정한 산출식(`title_ko_missing`·`verify_state`)이 문면대로인지를 본다.
"""

from __future__ import annotations

import uuid
from dataclasses import replace
from datetime import UTC, datetime, timedelta

import pytest
from adapters.base import Provenance
from adapters.tmdb import TmdbShowMeta
from contracts import enums
from contracts.store_memory import verify_state_of
from pipeline.collect.assets import EpisodeTitle
from pipeline.collect.meta import build_anime_meta, build_episode_meta
from pipeline.collect.store import InMemoryCollectStore
from pipeline.collect.types import AxisEntry
from pipeline.process.song_link import LinkPlatform, LinkStatus, SongLink, is_due, is_verifiable
from pipeline.process.song_store import InMemorySongLinkStore

from tests.support.publish_fixtures import make_contract_store

_AT = datetime(2026, 7, 28, 12, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_ANIME = 42


def _axis_entry(ordinal: int) -> AxisEntry:
    return AxisEntry(
        ordinal=ordinal,
        season=1,
        in_season_no=ordinal,
        title=f"Ep {ordinal}",
        provenance=Provenance("fandom", "r1"),
    )


def _collect_store(*ordinals: int) -> InMemoryCollectStore:
    store = InMemoryCollectStore()
    store.put_axis(_ANIME, tuple(_axis_entry(n) for n in ordinals))
    return store


def _seeded_meta(*, title_ko: str | None = None, ordinals: tuple[int, ...] = (1, 2)):
    collect = _collect_store(*ordinals)
    show = TmdbShowMeta(title_ko=title_ko, revision="r1") if title_ko else None
    collect.upsert_anime_meta(build_anime_meta(_ANIME, show=show))
    titles = {n: EpisodeTitle(n, f"Ep {n}", None, Provenance("tmdb", "r1")) for n in ordinals}
    for row in build_episode_meta(_ANIME, [_axis_entry(n) for n in ordinals], titles):
        collect.upsert_anime_meta_episode(row)
    store, _ = make_contract_store(meta_source=collect)
    return store, collect


def _link(
    *,
    external_id: str | None = "vid-a",
    status: LinkStatus = LinkStatus.CANDIDATE,
    due_at: datetime = _AT + timedelta(days=30),
    verify_failed: bool = False,
) -> SongLink:
    return SongLink(
        link_id=uuid.uuid5(uuid.NAMESPACE_URL, f"link/{external_id}/{status.value}"),
        anime_id=_ANIME,
        song_key="op1",
        song_title="Kaikai Kitan",
        artist="Eve",
        platform=LinkPlatform.YOUTUBE,
        last_verified_at=_AT,
        verify_due_at=due_at,
        external_id=external_id,
        url=f"https://www.youtube.com/watch?v={external_id}" if external_id else None,
        match_score=1.5 if external_id else None,
        status=status,
        verify_failed=verify_failed,
    )


# ── 케이스 27 — v_anime_meta 노출(작품 대표 행 + 회차 행) ──────────────
def test_anime_meta_view_joins_show_axis_onto_episode_rows_with_one_leading_show_row() -> None:
    # 케이스 27: 작품 대표 행(episode_ordinal null) + 회차 행. 작품 축은 회차 행에 **조인**된다.
    store, _ = _seeded_meta(title_ko="주술회전")

    rows = store.anime_meta(_ANIME)

    assert [r.episode_ordinal for r in rows] == [None, 1, 2]
    assert {r.title_ko for r in rows} == {"주술회전"}  # 회차 행도 작품 타이틀을 갖는다(조인)
    assert [r.episode_title_en for r in rows] == [None, "Ep 1", "Ep 2"]
    assert rows[0].title_ko_provenance == enums.META_PROVENANCES[0]  # collected


def test_title_ko_missing_is_derived_from_null_and_clears_on_manual_correction() -> None:
    # 산출식 = `title_ko IS NULL`(영속 컬럼 아님 — 수기 입력 시 자동 해소, 잔량 오보 0).
    store, _ = _seeded_meta(title_ko=None)
    assert all(r.title_ko_missing for r in store.anime_meta(_ANIME))

    store.correct_anime_meta(_ANIME, "title_ko", "주술회전", actor_name=_ACTOR, at=_AT)

    assert not any(r.title_ko_missing for r in store.anime_meta(_ANIME))


def test_ko_missing_remainder_counts_show_rows_only_not_once_per_episode() -> None:
    """미확보 잔량(MON-5)은 **작품 대표 행만** 센다 — 회차 행까지 세면 회차 수만큼 부푼다.

    0026이 경고하는 순수 UNION 부풀림을 뷰 형태가 아니라 집계 쪽에서 다시 만드는 경로의 회귀 방어다.
    """
    store, _ = _seeded_meta(title_ko=None, ordinals=(1, 2, 3, 4, 5))

    assert len(store.anime_meta(_ANIME)) == 6  # 대표 1 + 회차 5
    assert store.title_ko_missing_count([_ANIME]) == 1


def test_episode_rows_survive_without_a_show_axis_row_and_report_ko_missing() -> None:
    """작품 축 미수집 + 회차 행만 있어도 회차 목록이 보이고 KO 미확보가 참이다(LEFT JOIN 의미)."""
    collect = _collect_store(1)
    titles = {1: EpisodeTitle(1, "Ep 1", "1화", Provenance("tmdb", "r1"))}
    for row in build_episode_meta(_ANIME, [_axis_entry(1)], titles):
        collect.upsert_anime_meta_episode(row)
    store, _ = make_contract_store(meta_source=collect)

    rows = store.anime_meta(_ANIME)

    assert [r.episode_ordinal for r in rows] == [None, 1]
    assert all(r.title_ko_missing for r in rows)
    assert rows[1].episode_title_ko == "1화"


# ── 케이스 28·29 — 쓰기 계약 ④(즉시 반영·검증 거부) ────────────────────
def test_meta_correction_applies_immediately_with_manual_provenance_and_marker() -> None:
    # 케이스 28: 즉시 UPDATE · provenance=manual · 교정 마커(잡 없이 반영, 파급은 다음 증분 잡).
    store, collect = _seeded_meta(title_ko="옛 제목")

    assert store.correct_anime_meta(_ANIME, "title_ko", "고친 제목", actor_name=_ACTOR, at=_AT) is True

    row = store.anime_meta(_ANIME)[0]
    assert (row.title_ko, row.title_ko_provenance) == ("고친 제목", "manual")
    pending = collect.pending_meta_corrections(_ANIME)
    assert [(p.field, p.corrected_at) for p in pending] == [("title_ko", _AT)]


def test_episode_meta_correction_targets_the_episode_row_only() -> None:
    store, _ = _seeded_meta(title_ko="주술회전")

    store.correct_anime_meta(
        _ANIME, "episode_title_ko", "1화 제목", episode_ordinal=1, actor_name=_ACTOR, at=_AT
    )

    rows = {r.episode_ordinal: r for r in store.anime_meta(_ANIME)}
    assert rows[1].episode_title_ko == "1화 제목"
    assert rows[2].episode_title_ko is None


@pytest.mark.parametrize(
    ("field", "value", "ordinal"),
    [
        ("title_ko", "  ", None),  # 값 비공백 위반
        ("title_en", "값", None),  # field enum 밖
        ("episode_title_ko", "값", None),  # episode_* 인데 ordinal 누락
    ],
    ids=["blank-value", "unknown-field", "missing-ordinal"],
)
def test_meta_correction_rejects_contract_violations_without_persisting(
    field: str, value: str, ordinal: int | None
) -> None:
    # 케이스 29: 빈 값·enum 밖 field·ordinal 누락 = 명시 거부(영속 0).
    store, collect = _seeded_meta(title_ko="옛 제목")

    with pytest.raises(enums.ContractEnumError):
        store.correct_anime_meta(_ANIME, field, value, ordinal, actor_name=_ACTOR, at=_AT)

    assert store.anime_meta(_ANIME)[0].title_ko == "옛 제목"
    assert collect.pending_meta_corrections(_ANIME) == []


def test_meta_correction_of_an_episode_outside_the_axis_is_rejected_by_the_producer() -> None:
    """축 밖 회차 교정은 **생산자 규칙**이 거부한다 — 계약 표면이 조용히 새 행을 만들지 않는다."""
    from pipeline.collect.meta import MetaCorrectionRejected

    store, collect = _seeded_meta(title_ko="주술회전", ordinals=(1,))

    with pytest.raises(MetaCorrectionRejected):
        store.correct_anime_meta(
            _ANIME, "episode_title_ko", "9화", episode_ordinal=9, actor_name=_ACTOR, at=_AT
        )

    assert collect.get_anime_meta_episode(_ANIME, 9) is None


# ── 케이스 30 — v_song_link(링크 전량·상태·재검증 상태) ────────────────
def test_song_link_surface_exposes_candidate_rows_with_score_and_verify_state() -> None:
    links = InMemorySongLinkStore()
    links.upsert_link(_link())
    store, _ = make_contract_store(link_source=links)

    rows = store.song_links(_ANIME, now=_AT)

    assert [(r.song_key, r.platform, r.status, r.verify_state) for r in rows] == [
        ("op1", "youtube", "candidate", "ok")
    ]
    assert rows[0].match_score == 1.5
    assert rows[0].verify_due_at == _AT + timedelta(days=30)


def test_verify_state_is_due_only_after_the_persisted_deadline() -> None:
    # — 판정식은 `now ≥ verify_due_at` 한 식이다(뷰는 플랫폼 임계를 모른다).
    links = InMemorySongLinkStore()
    links.upsert_link(_link(due_at=_AT))
    store, _ = make_contract_store(link_source=links)

    before = store.song_links(_ANIME, now=_AT - timedelta(seconds=1))
    at_deadline = store.song_links(_ANIME, now=_AT)

    assert before[0].verify_state == "ok"
    assert at_deadline[0].verify_state == "due"


def test_identifier_free_rows_never_report_due_or_failed() -> None:
    """수기 대기·사멸 행은 확인할 URL이 없다 — due/failed 모수에서 빠진다(0030 술어와 같은 식).

    이 술어가 없으면 정리된 곡일수록 준수 경보(`failed`)가 쌓이는 역방향 오보가 된다.
    """
    links = InMemorySongLinkStore()
    links.upsert_link(_link(external_id=None, status=LinkStatus.MANUAL_PENDING, due_at=_AT))
    links.upsert_link(
        replace(
            _link(external_id=None, status=LinkStatus.REMOVED, due_at=_AT, verify_failed=True),
            removed_reason="비공개",
        )
    )
    store, _ = make_contract_store(link_source=links)

    rows = store.song_links(_ANIME, now=_AT + timedelta(days=99))

    assert {r.status for r in rows} == {"manual_pending", "removed"}
    assert {r.verify_state for r in rows} == {"ok"}
    assert {r.url for r in rows} == {None}


def test_verify_failed_marker_wins_over_due_and_is_not_the_death_signal() -> None:
    # — `failed` = 기한 내 확인 실패·만료 초과. 죽음은 status='removed'가 표시한다.
    links = InMemorySongLinkStore()
    links.upsert_link(_link(due_at=_AT, verify_failed=True))
    store, _ = make_contract_store(link_source=links)

    row = store.song_links(_ANIME, now=_AT + timedelta(days=1))[0]

    assert (row.verify_state, row.status) == ("failed", "candidate")


@pytest.mark.parametrize(
    ("external_id", "status", "offset_days", "failed"),
    [
        ("vid-a", LinkStatus.CANDIDATE, -1, False),
        ("vid-a", LinkStatus.APPROVED, 1, False),
        ("vid-a", LinkStatus.REJECTED, 1, True),
        (None, LinkStatus.MANUAL_PENDING, 1, False),
        (None, LinkStatus.REMOVED, 1, True),
    ],
    ids=["cand-before", "approved-due", "rejected-due-failed", "pending", "removed"],
)
def test_contract_verify_state_agrees_with_the_pipeline_revalidation_predicate(
    external_id: str | None, status: LinkStatus, offset_days: int, failed: bool
) -> None:
    """계약 뷰 산출과 재검증 선정이 **같은 식**인지 대조한다(두 벌이 갈리면 준수 신호가 거짓).

    뷰는 SQL이라 판정 함수를 호출할 수 없다. 그래서 파이썬 쌍둥이(`_verify_state`)와 정본
    (`is_verifiable`·`is_due`)을 여기서 맞대어 드리프트를 잡는다.
    """
    link = _link(
        external_id=external_id,
        status=status,
        due_at=_AT + timedelta(days=offset_days),
        verify_failed=failed,
    )

    state = verify_state_of(link, now=_AT)
    selected = is_verifiable(link) and is_due(link, now=_AT)

    assert (state == "due") == (selected and not failed)
    assert (state == "failed") == (is_verifiable(link) and failed)


def test_song_link_filters_are_validated_against_the_contract_vocabulary() -> None:
    links = InMemorySongLinkStore()
    links.upsert_link(_link(status=LinkStatus.APPROVED))
    links.upsert_link(_link(external_id="vid-b", status=LinkStatus.CANDIDATE))
    store, _ = make_contract_store(link_source=links)

    approved = store.song_links(_ANIME, now=_AT, status="approved")

    assert [r.status for r in approved] == ["approved"]
    assert len(store.song_links(_ANIME, now=_AT)) == 2  # 필터 없으면 전량
    assert [r.verify_state for r in store.song_links(_ANIME, now=_AT, verify_state="due")] == []
    with pytest.raises(enums.ContractEnumError):
        store.song_links(_ANIME, now=_AT, status="확정")
