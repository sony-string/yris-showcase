"""삽입곡 링크 순수 로직 — 결정론 점수제·순위·due 판정·사멸 파기(FR-19).

(동일 입력 = 동일 순위·완전일치 우선·cover/remix 감점)의 규칙 검증분이다. 점수 **절대값**에는
단정을 걸지 않는다 — 가중치는 잡 설정이고 값은 실측 전까지 🔴이라, 여기서 고정하면 캘리브레이션이
테스트 수정 작업이 된다. 고정하는 것은 **축·순서·결정성**이다.
"""

from __future__ import annotations

from datetime import UTC, datetime, timedelta

import pytest
from pipeline.process.song_link import (
    LinkPlatform,
    LinkStatus,
    ScoredCandidate,
    SongLink,
    SongLinkError,
    SongRef,
    contains_phrase,
    is_due,
    is_verifiable,
    link_id_for,
    mark_removed,
    mark_verified,
    mark_verify_failed,
    negative_token_hits,
    next_due_at,
    normalize,
    pending_link_id,
    rank,
    score_spotify,
    score_youtube,
)

from tests.support.process_builders import song_link_config

_NOW = datetime(2026, 7, 28, 12, 0, tzinfo=UTC)
_WEIGHTS = song_link_config().weights
_REF = SongRef(
    anime_id=42,
    song_key="op1",
    title="Kaikai Kitan",
    artist="Eve",
    delta_id="delta-1",
    episode=1,
)


def _youtube(title: str, *, channel: str = "Eve", music: bool = True, licensed: bool = True):
    return score_youtube(
        _REF,
        title=title,
        channel_title=channel,
        is_music_category=music,
        licensed_content=licensed,
        is_topic_channel=channel.endswith(" - Topic"),
        weights=_WEIGHTS,
    )


def test_normalize_folds_case_width_and_punctuation() -> None:
    assert normalize("Kaikai  Kitan!") == "kaikai kitan"
    assert normalize("ＫＡＩＫＡＩ－ＫＩＴＡＮ") == "kaikai kitan"


def test_contains_phrase_matches_token_sequences_only() -> None:
    assert contains_phrase("Eve - Kaikai Kitan (Official)", "Kaikai Kitan")
    assert not contains_phrase("Kitan Kaikai", "Kaikai Kitan")  # 토큰 순서가 다르면 포함 아님


def test_negative_token_hits_cover_the_spec_enumeration() -> None:
    assert negative_token_hits("Kaikai Kitan (Cover)") == ("cover",)
    assert negative_token_hits("Kaikai Kitan TV Size Piano ver") == ("piano", "tv size")
    assert negative_token_hits("Kaikai Kitan") == ()


def test_exact_title_outranks_partial_and_cover_uploads() -> None:
    """완전일치 우선 · cover/remix 감점(PRD)."""
    exact, _ = _youtube("Kaikai Kitan")
    partial, _ = _youtube("Eve - Kaikai Kitan (Official Music Video)")
    cover, _ = _youtube("Kaikai Kitan (Cover)")
    assert exact > partial > cover


def test_enrichment_signals_move_the_score_only_when_present() -> None:
    """`videos.list` 보강 신호 2종이 점수 입력으로 실제 배선된다."""
    with_signals, signals = _youtube("Kaikai Kitan", music=True, licensed=True)
    without, bare = _youtube("Kaikai Kitan", music=False, licensed=False)
    assert with_signals > without
    assert "music_category" in signals and "licensed_content" in signals
    assert "music_category" not in bare and "licensed_content" not in bare


def test_topic_channel_is_scored_from_the_channel_title() -> None:
    topic, signals = _youtube("Kaikai Kitan", channel="Eve - Topic")
    plain, _ = _youtube("Kaikai Kitan", channel="random uploader")
    assert topic > plain
    assert "topic_channel" in signals


def test_same_input_yields_the_same_score_every_call() -> None:
    """동일 입력 = 동일 점수(결정적 재현 — LLM 무관여의 관측 가능한 귀결)."""
    assert [_youtube("Kaikai Kitan")[0] for _ in range(5)] == [_youtube("Kaikai Kitan")[0]] * 5


def test_spotify_isrc_and_album_signals_require_their_reference() -> None:
    """ISRC 대조는 기준 ISRC가 있을 때만, 앨범 가점은 작품 타이틀이 있을 때만 발화한다."""
    ref = SongRef(anime_id=42, song_key="op1", title="Kaikai Kitan", artist="Eve", isrc="JPX1234")
    matched, signals = score_spotify(
        ref,
        name="Kaikai Kitan",
        artists=("Eve",),
        album_name="Jujutsu Kaisen Opening",
        isrc="JPX1234",
        anime_title="Jujutsu Kaisen",
        weights=_WEIGHTS,
    )
    bare, bare_signals = score_spotify(
        SongRef(anime_id=42, song_key="op1", title="Kaikai Kitan", artist="Eve"),
        name="Kaikai Kitan",
        artists=("Eve",),
        album_name="Single",
        isrc="JPX1234",
        anime_title="Jujutsu Kaisen",
        weights=_WEIGHTS,
    )
    assert matched > bare
    assert {"isrc_match", "album_title_match"} <= set(signals)
    assert not {"isrc_match", "album_title_match"} & set(bare_signals)


def test_rank_orders_by_score_then_identifier_for_stable_ties() -> None:
    """동점은 식별자 사전순 — 응답 순서가 바뀌어도 같은 순위(결정적 재현)."""
    candidates = [
        ScoredCandidate(external_id="vid-b", url="u", score=1.0),
        ScoredCandidate(external_id="vid-a", url="u", score=1.0),
        ScoredCandidate(external_id="vid-c", url="u", score=2.0),
    ]
    assert [c.external_id for c in rank(candidates, limit=3)] == ["vid-c", "vid-a", "vid-b"]
    assert rank(list(reversed(candidates)), limit=3) == rank(candidates, limit=3)


def test_rank_applies_the_candidate_limit() -> None:
    candidates = [ScoredCandidate(external_id=f"v{i}", url="u", score=float(i)) for i in range(5)]
    assert len(rank(candidates, limit=2)) == 2


def test_link_id_is_content_addressed_on_song_and_identifier() -> None:
    """같은 (작품, 곡, 플랫폼, 식별자) = 같은 행 — 재수집이 후보를 부풀리지 않는다."""
    first = link_id_for(42, "op1", LinkPlatform.YOUTUBE, "vid-a")
    assert first == link_id_for(42, "op1", LinkPlatform.YOUTUBE, "vid-a")
    assert first != link_id_for(42, "op1", LinkPlatform.SPOTIFY, "vid-a")
    assert first != link_id_for(42, "op2", LinkPlatform.YOUTUBE, "vid-a")


def _link(**overrides) -> SongLink:
    base = {
        "link_id": link_id_for(42, "op1", LinkPlatform.YOUTUBE, "vid-a"),
        "anime_id": 42,
        "song_key": "op1",
        "song_title": "Kaikai Kitan",
        "platform": LinkPlatform.YOUTUBE,
        "external_id": "vid-a",
        "url": "https://www.youtube.com/watch?v=vid-a",
        "last_verified_at": _NOW,
        "verify_due_at": _NOW + timedelta(days=21),
    }
    base.update(overrides)
    return SongLink(**base)


def test_due_is_the_single_deadline_expression() -> None:
    """ — 판정식은 `now >= verify_due_at` 하나(계약 뷰가 소비하는 것과 같은 식)."""
    assert is_due(_link(verify_due_at=_NOW), now=_NOW)
    assert is_due(_link(verify_due_at=_NOW - timedelta(seconds=1)), now=_NOW)
    assert not is_due(_link(verify_due_at=_NOW + timedelta(seconds=1)), now=_NOW)


def test_next_due_at_is_the_confirmation_time_plus_platform_threshold() -> None:
    """기한 산출은 임계를 아는 코드 한 곳의 몫이다(뷰는 임계를 모른 채 기한만 읽는다)."""
    assert next_due_at(_NOW, threshold_days=21) == _NOW + timedelta(days=21)


def test_rejected_links_stay_in_the_due_population() -> None:
    """due 판정식은 status를 보지 않는다 — 기각 행도 식별자를 쥐고 있으면 재검증 대상이다."""
    assert is_due(
        _link(status=LinkStatus.REJECTED, verify_due_at=_NOW - timedelta(days=10)), now=_NOW
    )


def test_only_rows_with_an_identifier_enter_the_verification_population() -> None:
    """선정 술어 = 식별자 유무(0030 인덱스와 같은 식) — 상태 열거로 좁히면 새는 부류가 생긴다.

    식별자 없는 기각 행(수기 대기 해소분)이 대표적이다: 상태만 보면 모수에 남아 영원히 확인 실패로
    계상되고 `verify_failed`(약관 준수 신호)에 해소 불가능한 거짓 양성을 쌓는다.
    """
    assert is_verifiable(_link())
    assert not is_verifiable(_link(status=LinkStatus.MANUAL_PENDING, external_id=None, url=None))
    assert not is_verifiable(mark_removed(_link(), at=_NOW, reason="삭제", threshold_days=21))
    assert not is_verifiable(_link(status=LinkStatus.REJECTED, external_id=None, url=None))


def test_removal_purges_identifier_and_url_and_keeps_a_deadline() -> None:
    """사멸 = 최소 식별자·URL 즉시 파기 + 사유. 죽음 표시는 상태 컬럼이다."""
    removed = mark_removed(
        _link(status=LinkStatus.APPROVED, verify_failed=True),
        at=_NOW,
        reason="삭제·비공개 감지",
        threshold_days=21,
    )
    assert removed.status is LinkStatus.REMOVED
    assert removed.external_id is None and removed.url is None
    assert removed.removed_reason == "삭제·비공개 감지"
    # 확인 자체는 성공했다(죽었음을 확인) — 실패 마커는 끈다(뷰 `failed`와 의미 중복 제거).
    assert removed.verify_failed is False
    assert removed.verify_due_at == _NOW + timedelta(days=21)  # 기한 없는 행 0
    assert removed.song_key == "op1" and removed.song_title == "Kaikai Kitan"  # 추적 근거는 잔존


def test_verify_failure_marker_does_not_extend_the_deadline() -> None:
    """ — 확인 실패는 기한을 늘리지 않는다: 그 행은 계속 due로 남아 다음 잡이 다시 시도한다."""
    link = _link(verify_due_at=_NOW - timedelta(days=1))
    failed = mark_verify_failed(link)
    assert failed.verify_failed is True
    assert failed.verify_due_at == link.verify_due_at
    assert is_due(failed, now=_NOW)


def test_pending_row_id_is_one_per_song_and_platform() -> None:
    """수기 대기 행은 (작품, 곡, 플랫폼)당 1행 — 차단이 이어져도 행이 부풀지 않는다."""
    first = pending_link_id(42, "op1", LinkPlatform.YOUTUBE)
    assert first == pending_link_id(42, "op1", LinkPlatform.YOUTUBE)
    assert first != pending_link_id(42, "op1", LinkPlatform.SPOTIFY)


def test_pending_row_cannot_carry_an_identifier() -> None:
    """`song_link_pending_empty_ck`와 같은 규칙 — 수기 대기는 아직 아무것도 매칭하지 않았다."""
    with pytest.raises(SongLinkError):
        _link(status=LinkStatus.MANUAL_PENDING)


def test_removed_row_with_surviving_identifier_is_rejected_in_code_too() -> None:
    """스키마 CHECK(`song_link_removed_purged_ck`)와 같은 규칙을 코드에서도 강제한다."""
    with pytest.raises(SongLinkError):
        _link(status=LinkStatus.REMOVED)


def test_successful_verification_stamps_the_next_deadline_and_clears_the_marker() -> None:
    healed = mark_verified(
        _link(verify_failed=True, verify_due_at=_NOW - timedelta(days=1)),
        at=_NOW,
        threshold_days=21,
    )
    assert healed.last_verified_at == _NOW
    assert healed.verify_due_at == _NOW + timedelta(days=21)
    assert healed.verify_failed is False
    assert not is_due(healed, now=_NOW)


def test_publishable_statuses_are_approved_and_manual_only() -> None:
    """게시 자산화 자격 = 검수 승인분만(후보·기각·사멸은 fallback 대상)."""
    assert _link(status=LinkStatus.APPROVED).is_publishable
    assert _link(status=LinkStatus.MANUAL).is_publishable
    assert not _link(status=LinkStatus.CANDIDATE).is_publishable
    assert not _link(status=LinkStatus.REJECTED).is_publishable
    assert not mark_removed(_link(), at=_NOW, reason="삭제", threshold_days=21).is_publishable


def test_search_query_drops_the_artist_when_unknown() -> None:
    """가수 미상이면 곡명만(FR-19 fallback URL 질의와 같은 축)."""
    assert _REF.query == "Eve Kaikai Kitan"
    assert SongRef(anime_id=42, song_key="op1", title="Kaikai Kitan").query == "Kaikai Kitan"
