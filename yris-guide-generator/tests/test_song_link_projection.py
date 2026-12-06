"""삽입곡 링크 프로젝션 — 승인 URL 우선·fallback 검색 URL 결정 생성(FR-19·QC-6).

값 규칙의 정본은 계약 스키마(`contracts/fe-view/06-music-releases.schema.json`)의 description이다 —
구현이 그 문면과 갈리면 FE가 기대하는 URL과 다른 값이 게시된다. 그래서 여기서 **스키마 문면과 생성
규칙을 직접 대조**한다(문면이 바뀌면 이 테스트가 먼저 깨진다).
"""

from __future__ import annotations

import json
from pathlib import Path

from pipeline.materialize.config import MaterializeConfig
from pipeline.materialize.links import (
    SPOTIFY_SEARCH_BASE,
    YOUTUBE_SEARCH_BASE,
    SongLinkIndex,
    link_state_components,
    resolve_song_urls,
    spotify_fallback_url,
    youtube_fallback_url,
)
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import BLOCK_MUSIC_RELEASES, LANG_KO, ViewKey
from pipeline.materialize.node import RenderPrompts, assemble_view
from pipeline.materialize.project import ProjectionContext, project

from tests.support.materialize import FixtureLlm, InMemoryMaterializeRepo, delta, song_link

_SCHEMA = json.loads(
    (
        Path(__file__).resolve().parents[1]
        / "contracts"
        / "fe-view"
        / "06-music-releases.schema.json"
    ).read_text(encoding="utf-8")
)
_ITEM = _SCHEMA["properties"]["music"]["items"]["properties"]


def _music_core(title: str = "Kaikai Kitan"):
    return {
        "music": [
            {
                "title": title,
                "type": "OP",
            }
        ]
    }


def _project(core, links=None):
    return project(
        BLOCK_MUSIC_RELEASES,
        core,
        boundary_n=12,
        ctx=ProjectionContext(season_id=1, episode_id=12),
        song_links=links,
    )


# ── 값 규칙 ↔ 계약 description 정합 ──────────────────────────────────
def test_fallback_url_bases_match_the_contract_description():
    """생성 URL 기저가 계약 문면과 같다 — 갈리면 FE가 기대한 검색 화면이 열리지 않는다."""
    assert "youtube.com/results?search_query=" in _ITEM["youtubeLink"]["description"]
    assert YOUTUBE_SEARCH_BASE.endswith("youtube.com/results?search_query=")
    assert "open.spotify.com/search/" in _ITEM["spotifyLink"]["description"]
    assert SPOTIFY_SEARCH_BASE.endswith("open.spotify.com/search/")


def test_both_link_fields_are_required_by_the_contract():
    """두 필드는 required — '부재 = 미노출' 규칙이 폐기됐다는 계약측 근거(스키마 개정 ②)."""
    required = _SCHEMA["properties"]["music"]["items"]["required"]
    assert {"youtubeLink", "spotifyLink"} <= set(required)


def test_platform_space_encoding_follows_the_contract():
    """공백 결합자 = YouTube `+` · Spotify `%20`(계약 description 고정 — 플랫폼별 인코딩)."""
    assert youtube_fallback_url("Kaikai Kitan", "Eve") == (
        YOUTUBE_SEARCH_BASE + "Eve+Kaikai+Kitan"
    )
    assert spotify_fallback_url("Kaikai Kitan", "Eve") == (
        SPOTIFY_SEARCH_BASE + "Eve%20Kaikai%20Kitan"
    )


def test_unknown_artist_query_is_the_title_alone():
    """: 가수 미상이면 곡명만으로 질의한다(빈 가수 자리가 URL에 남지 않는다)."""
    assert youtube_fallback_url("勇者", None) == YOUTUBE_SEARCH_BASE + "勇者"
    assert spotify_fallback_url("勇者", "") == SPOTIFY_SEARCH_BASE + "勇者"


def test_fallback_urls_are_deterministic_for_the_same_input():
    """: 동일 입력 = 동일 URL(무작위·시각 성분 0 — 재물질화가 URL을 흔들지 않는다)."""
    assert youtube_fallback_url("春を告げる", "yama") == youtube_fallback_url("春を告げる", "yama")
    assert spotify_fallback_url("春を告げる", "yama") == spotify_fallback_url("春を告げる", "yama")


def test_url_structural_characters_are_percent_encoded():
    """`&`·`?`·`#`가 든 곡명이 질의를 자르지 않는다(비ASCII는 계약 샘플대로 원문 유지)."""
    url = youtube_fallback_url("Rock & Roll #1", None)
    assert "&" not in url.removeprefix(YOUTUBE_SEARCH_BASE)
    assert "#" not in url.removeprefix(YOUTUBE_SEARCH_BASE)
    assert url == YOUTUBE_SEARCH_BASE + "Rock+%26+Roll+%231"


# ── 승인 우선·fallback 복귀 ──────────────────────────────────────────
def test_approved_link_wins_over_fallback_per_platform():
    """승인(approved|manual) 링크가 있으면 그 URL, 없는 플랫폼만 fallback(플랫폼 독립)."""
    index = SongLinkIndex.build(
        [song_link("op1", "Kaikai Kitan", artist="Eve", youtube_url="https://youtu.be/vid")]
    )
    youtube, spotify = resolve_song_urls("Kaikai Kitan", index)
    assert youtube == "https://youtu.be/vid"
    assert spotify == spotify_fallback_url("Kaikai Kitan", "Eve")


def test_removed_link_falls_back_to_search_url():
    """: 재검증 사멸(`removed` — 식별자·URL 파기)은 승인 URL 부재 = fallback 복귀.

    브리지가 승인 행의 URL만 싣기 때문에 사멸·수기 대기·반려는 전부 `None`으로 도착한다 — 죽은
    링크가 게시에 잔존할 경로가 없다.
    """
    index = SongLinkIndex.build([song_link("op1", "Kaikai Kitan", artist="Eve")])
    youtube, spotify = resolve_song_urls("Kaikai Kitan", index)
    assert youtube == youtube_fallback_url("Kaikai Kitan", "Eve")
    assert spotify == spotify_fallback_url("Kaikai Kitan", "Eve")


def test_unlinked_song_still_gets_both_fields_from_the_row_title():
    """링크 트랙 미배선(index None)이어도 두 필드가 채워진다 — 부재 케이스 없음."""
    youtube, spotify = resolve_song_urls("Kaikai Kitan", None)
    assert youtube == youtube_fallback_url("Kaikai Kitan", None)
    assert spotify == spotify_fallback_url("Kaikai Kitan", None)


def test_song_lookup_matches_on_normalized_title_and_song_key():
    """곡 대조는 정규화 곡명·곡 논리 키 양쪽 — 전각/대소문자 차이로 승인 링크를 놓치지 않는다."""
    index = SongLinkIndex.build(
        [song_link("op1", "Kaikai Kitan", youtube_url="https://youtu.be/vid")]
    )
    assert resolve_song_urls("KAIKAI  KITAN", index)[0] == "https://youtu.be/vid"
    assert resolve_song_urls("op1", index)[0] == "https://youtu.be/vid"


# ── 프로젝션 통합 ────────────────────────────────────────────────────
def test_projection_fills_both_link_fields_and_passes_the_contract_schema():
    """: 06 프로젝션이 두 필드를 채우고 계약 스키마를 통과한다(불통과 = 격리)."""
    index = SongLinkIndex.build(
        [song_link("op1", "Kaikai Kitan", artist="Eve", spotify_url="https://open.spotify.com/track/1")]
    )
    result = _project(_music_core(), index)
    assert result.ok is True
    item = result.view["music"][0]
    assert item["spotifyLink"] == "https://open.spotify.com/track/1"
    assert item["youtubeLink"] == youtube_fallback_url("Kaikai Kitan", "Eve")


def test_payload_artist_narrows_the_fallback_query_when_the_catalog_has_no_row():
    """: 카탈로그 곡 행이 없으면 추출 가수가 질의를 좁힌다 — 곡명만이면 동명 곡을 가리킨다."""
    core = _music_core()
    core["music"][0]["artist"] = "Eve"
    result = _project(core, None)
    item = result.view["music"][0]
    assert result.ok is True
    assert item["youtubeLink"] == youtube_fallback_url("Kaikai Kitan", "Eve")
    assert "artist" not in item  # 질의 재료일 뿐 — 뷰 계약 어휘가 아니다.


def test_catalog_artist_wins_over_the_payload_artist():
    """운영 정본은 카탈로그다 — 추출 가수는 카탈로그가 비었을 때만 쓰인다."""
    core = _music_core()
    core["music"][0]["artist"] = "오기재"
    index = SongLinkIndex.build([song_link("op1", "Kaikai Kitan", artist="Eve")])
    result = _project(core, index)
    assert result.view["music"][0]["youtubeLink"] == youtube_fallback_url("Kaikai Kitan", "Eve")


def test_projection_overwrites_stale_link_values_carried_in_the_delta_payload():
    """delta payload에 남은 옛 URL은 프로젝션 값으로 덮인다 — 죽은 링크 잔존 0."""
    core = _music_core()
    core["music"][0]["youtubeLink"] = "https://youtu.be/dead"
    result = _project(core, SongLinkIndex.build([song_link("op1", "Kaikai Kitan")]))
    assert result.view["music"][0]["youtubeLink"] == youtube_fallback_url("Kaikai Kitan", None)


# ── 해시 성분 ────────────────────────────────────────────────────────
def test_link_hash_component_covers_only_songs_at_or_before_the_boundary():
    """성분과 후보 규칙이 1:1 — N < 곡 등장 경계인 뷰는 그 곡의 링크 상태를 담지 않는다."""
    rows = [
        song_link("op1", "곡1", episode=1, youtube_url="https://youtu.be/a"),
        song_link("ed9", "곡9", episode=9, youtube_url="https://youtu.be/b"),
    ]
    assert [row[0] for row in link_state_components(rows, boundary_n=5)] == ["op1"]
    assert [row[0] for row in link_state_components(rows, boundary_n=9)] == ["ed9", "op1"]


def test_link_hash_component_changes_when_the_approved_url_changes():
    """: 승인·기각·수기 변경·사멸이 전부 승인 URL 값을 바꿔 해시 성분이 달라진다."""
    approved = [song_link("op1", "곡1", youtube_url="https://youtu.be/a")]
    revoked = [song_link("op1", "곡1")]
    assert link_state_components(approved, boundary_n=3) != link_state_components(
        revoked, boundary_n=3
    )


# ── 곡명 축 보전 — 승인 링크가 한국어 뷰에도 도달하는 조건 ────────────
def test_lookup_axis_is_the_catalog_original_title_so_a_translated_title_misses():
    """대조 축이 카탈로그 원제라, 곡명이 번역된 뷰는 링크 행 자체를 못 찾는다(승인해도 미반영).

    이 관측이 곡명을 번역 제외 경로에 둔 근거다 — 색인은 원제·곡 키만 알고 번역·음차를 하지 않는다
    (`_match_key`). 반대로 원제가 보전되면 아래 테스트처럼 승인 URL이 그대로 실린다.
    """
    index = SongLinkIndex.build(
        [song_link("op1", "Memories", artist="Maki Otsuki", youtube_url="https://youtu.be/vid")]
    )
    assert index.lookup("추억") is None
    youtube, _ = resolve_song_urls("추억", index, payload_artist="Maki Otsuki")
    assert youtube == youtube_fallback_url("추억", "Maki Otsuki")  # 원곡을 가리키지 않는 질의


def test_found_row_restores_the_catalog_title_for_the_fallback_query():
    """링크 행을 찾으면 질의는 카탈로그 원제로 복원된다 — 승인 URL이 없어도 검색은 원곡을 연다."""
    index = SongLinkIndex.build([song_link("op1", "Memories", artist="Maki Otsuki")])
    youtube, spotify = resolve_song_urls("op1", index)
    assert youtube == youtube_fallback_url("Memories", "Maki Otsuki")
    assert spotify == spotify_fallback_url("Memories", "Maki Otsuki")


def test_approved_link_reaches_the_korean_view_because_the_title_stays_original():
    """조립 관통 — ko 레인이 곡명을 번역하지 않으므로 승인 URL이 한국어 뷰에도 실린다.

    Q9(곡명 번역)와 Q12(승인 표면)가 곱해지던 자리다: 곡명이 번역되면 색인 조회가 실패해 어드민이
    승인한 URL이 en 뷰에만 반영되고 ko 뷰는 영원히 fallback을 받았다.
    """
    llm = FixtureLlm(default="XX-")
    repo = InMemoryMaterializeRepo(
        deltas=[
            delta(
                "d1",
                block=BLOCK_MUSIC_RELEASES,
                n=1,
                payload={
                    "music": [
                        {
                            "title": "Memories",
                            "artist": "Maki Otsuki",
                            "type": "ED",
                        }
                    ]
                },
            )
        ],
        song_rows=[
            song_link(
                "op1",
                "Memories",
                artist="Maki Otsuki",
                youtube_url="https://youtu.be/approved",
                spotify_url="https://open.spotify.com/track/approved",
            )
        ],
    )
    localizer = Localizer(llm, model="fixture-model")
    outcome = assemble_view(
        ViewKey(42, 1, LANG_KO, BLOCK_MUSIC_RELEASES),
        repo=repo,
        config=_assembly_config(),
        localizer=localizer,
        model_identity=(("generation", "fixture-model"),),
        render_prompts=RenderPrompts(localize=localizer.prompt_version),
    )
    item = outcome.record.payload["view"]["music"][0]
    assert item["title"] == "Memories"
    assert item["youtubeLink"] == "https://youtu.be/approved"
    assert item["spotifyLink"] == "https://open.spotify.com/track/approved"


def _assembly_config() -> MaterializeConfig:
    """조립 배선 확인용 운영 파라미터(코드 기본값 금지 규약대로 전 항목 명시)."""
    return MaterializeConfig(
        relevance_k=10,
        relevance_similarity_threshold=0.0,
        relevance_recent_window=1,
        relevance_item_cap=12,
        relevance_episode_item_cap=2,
        relevance_similarity_reserve=4,
        timeline_window_episodes=4,
        strengthen_merge_cap=4,
        compaction_min_items=6,
        ability_description_max_chars=400,
        compaction_max_cards=5,
        compaction_cards_per_episode=2,
        battle_recent_limit=3,
        deduction_column_total=12,
        relation_node_target=14,
        music_release_limit=20,
        k_view=2,
        semantic_clean_sample_rate=0.1,
        semantic_enabled=False,
        cast_match_ratio_min=0.5,
        compaction_semantic_threshold=0.75,
        compaction_semantic_max_group=4,
        compaction_semantic_max_chars=1000,
        compaction_card_max_chars=600,
        compaction_card_target_chars=480,
        ability_row_limit=12,
        battle_open_window_episodes=4,
    )


def test_contract_text_is_the_authority_for_the_original_title_rule():
    """계약 문면이 원제 규칙의 정본이다 — 코드 표(번역 제외 경로)는 그 문면의 이행이다.

    이 description은 곧 **뷰 계약 버전**(블록 스키마 콘텐츠 해시 = 물질화 입력 해시 성분)이라,
    규칙이 개정되면 06 뷰가 다음 잡에서 자동 재물질화된다 — 번역된 곡명이 박힌 옛 ko 뷰가 별도
    백필 잡 없이 걷힌다.
    """
    assert "원제" in _ITEM["title"]["description"]
    assert "번역" in _ITEM["title"]["description"]
