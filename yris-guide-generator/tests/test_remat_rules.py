"""비-delta 후보 산출 규칙표 — 원천 변경 종류별 뷰 반경 결정성(~24).

①단계의 스탬프 산술은 변경 delta를 축으로 쓴다. delta 축이 없는 변경(링크 승인·곡 카탈로그 교정·
회차명 교정·요약 재생성·계약 개정·표기 교정)은 종류마다 자기 반경이 있고, 그 반경이 넓으면 비용
폭발·좁으면 낡은 뷰 잔존이다. 여기서 **좁은 쪽 오류**(타 블록·타 뷰 0)와 **넓은 쪽 안전**(축 미상 = 전 뷰)을
같이 고정한다.
"""

from __future__ import annotations

from pipeline.materialize.input_hash import (
    CHANGE_BLOCK_CONTRACT,
    CHANGE_DELTA_VERSION,
    CHANGE_ENTITY,
    CHANGE_EPISODE_STAMP,
    CHANGE_EPISODE_TITLE,
    CHANGE_GLOBAL,
    CHANGE_SONG_APPEARANCE,
    CHANGE_SONG_CATALOG,
    CHANGE_SUMMARY_UNIT,
    SUMMARY_KIND_BLOCK,
    SUMMARY_KIND_RECAP,
    SUMMARY_KIND_SEASON,
    SourceChange,
    source_candidate_views,
)
from pipeline.materialize.models import (
    BLOCK_CLUE_BOARD,
    BLOCK_EPISODE_SUMMARY,
    BLOCK_MUSIC_RELEASES,
    BLOCK_SEASON_SUMMARY,
)

from tests.support.materialize import delta

ANIME = 42
_BLOCKS = (BLOCK_MUSIC_RELEASES, BLOCK_EPISODE_SUMMARY, BLOCK_SEASON_SUMMARY, BLOCK_CLUE_BOARD)


def _views(boundaries=(1, 2, 3, 4), langs=("ko", "en"), blocks=_BLOCKS):
    return {(ANIME, n, lang, block) for n in boundaries for lang in langs for block in blocks}


def _deltas(entity_ids=("luffy",), episode=2):
    return {
        BLOCK_CLUE_BOARD: [
            delta("d1", block=BLOCK_CLUE_BOARD, n=episode, entity_ids=entity_ids),
        ],
        BLOCK_MUSIC_RELEASES: [],
        BLOCK_EPISODE_SUMMARY: [],
        BLOCK_SEASON_SUMMARY: [],
    }


def _keys(changes, *, views=None, deltas=None):
    candidates = source_candidate_views(
        changes,
        existing_views=views if views is not None else _views(),
        deltas_by_block=deltas if deltas is not None else _deltas(),
        anime_id=ANIME,
    )
    return {(c.key.boundary_n, c.key.lang, c.key.block_type) for c in candidates}


def test_song_link_change_restages_only_the_music_views_at_or_after_the_song_boundary():
    """: 링크 상태 변경 → 해당 삽입곡 뷰만(06 × N ≥ 곡 등장 경계 × 언어). 타 블록·타 뷰 0."""
    keys = _keys([SourceChange(kind=CHANGE_SONG_APPEARANCE, episode=3)])
    assert keys == {(3, "ko", BLOCK_MUSIC_RELEASES), (3, "en", BLOCK_MUSIC_RELEASES),
                    (4, "ko", BLOCK_MUSIC_RELEASES), (4, "en", BLOCK_MUSIC_RELEASES)}


def test_song_catalog_change_restages_every_music_view_regardless_of_boundary():
    """곡 제목·가수 교정 → **06 전 뷰**. 링크 상태와 반경이 다르다.

    링크는 곡별 승인 URL이라 그 곡 등장 경계부터가 반경이지만, 카탈로그 제목·가수는 승인 URL이 없는
    곡의 fallback 검색 URL 문자열을 정한다. 뷰 곡 행과 카탈로그 행을 잇는 축이 곡명뿐이라 어느 경계의
    뷰가 어느 회차 행에 걸리는지를 후보 산출 시점에 알 수 없다 — 좁히면 옛 검색 URL이 남는다.
    """
    keys = _keys([SourceChange(kind=CHANGE_SONG_CATALOG, block=BLOCK_MUSIC_RELEASES)])
    assert {block for _n, _lang, block in keys} == {BLOCK_MUSIC_RELEASES}
    assert {n for n, _lang, _block in keys} == {1, 2, 3, 4}


def test_episode_title_correction_restages_only_episode_summary_from_that_episode():
    """: 회차명 교정 → episode-summary × N ≥ 해당 회차 × 언어만(타 블록 0·N<k 0)."""
    keys = _keys([SourceChange(kind=CHANGE_EPISODE_TITLE, episode=3)])
    assert {block for _n, _lang, block in keys} == {BLOCK_EPISODE_SUMMARY}
    assert {n for n, _lang, _block in keys} == {3, 4}


def test_contract_version_change_restages_every_view_of_that_block_only():
    """: 계약(스키마) 개정 → 해당 블록 전 뷰 재물질화, 타 블록 0."""
    keys = _keys([SourceChange(kind=CHANGE_BLOCK_CONTRACT, block=BLOCK_MUSIC_RELEASES)])
    assert {block for _n, _lang, block in keys} == {BLOCK_MUSIC_RELEASES}
    assert {n for n, _lang, _block in keys} == {1, 2, 3, 4}


def test_season_summary_unit_change_restages_the_rolling_chain_after_k_only():
    """시즌요약 무효화 → **k 이후 롤링 체인만**(k 이전 유닛 재생성 0 — 반경)."""
    keys = _keys(
        [SourceChange(kind=CHANGE_SUMMARY_UNIT, episode=3, summary_kind=SUMMARY_KIND_SEASON)]
    )
    assert {block for _n, _lang, block in keys} == {BLOCK_SEASON_SUMMARY}
    assert {n for n, _lang, _block in keys} == {3, 4}


def test_block_summary_change_restages_only_that_view_boundary():
    """블록요약 = 해당 뷰 자신(경계 일치 — 그 블록·그 경계만)."""
    keys = _keys(
        [
            SourceChange(
                kind=CHANGE_SUMMARY_UNIT,
                episode=2,
                summary_kind=SUMMARY_KIND_BLOCK,
                block=BLOCK_CLUE_BOARD,
            )
        ]
    )
    assert keys == {(2, "ko", BLOCK_CLUE_BOARD), (2, "en", BLOCK_CLUE_BOARD)}


def test_recap_summary_change_produces_no_view_candidate():
    """recap(챗봇 아크·K화 유닛)은 가이드 뷰가 소비하지 않는다 — 후보 0이 정확한 반경이다."""
    assert _keys(
        [SourceChange(kind=CHANGE_SUMMARY_UNIT, episode=1, summary_kind=SUMMARY_KIND_RECAP)]
    ) == set()


def test_entity_axis_change_is_bounded_to_views_that_fold_that_entity():
    """글로서리·정책 교정 → 그 엔티티 등장 delta 보유 뷰(블록 × N ≥ 첫 등장 × 언어)."""
    keys = _keys([SourceChange(kind=CHANGE_ENTITY, entity_id="luffy")])
    assert {block for _n, _lang, block in keys} == {BLOCK_CLUE_BOARD}
    assert {n for n, _lang, _block in keys} == {2, 3, 4}  # 첫 등장 2화 이전 경계는 제외


def test_entity_axis_falls_back_to_every_view_when_the_delta_index_does_not_know_it():
    """표면 밖 이름(delta 색인 미보유)은 **넓은 쪽**으로 — 0 후보는 교정이 영영 도달 못 하는 길이다."""
    keys = _keys([SourceChange(kind=CHANGE_ENTITY, entity_id="유지")])
    assert keys == {(n, lang, block) for (_a, n, lang, block) in _views()}


def test_episode_stamp_change_is_bounded_to_blocks_holding_that_episode_delta():
    """시즌 매핑·필러 재분류 → 그 구간 회차 delta 보유 뷰만(다른 블록은 그 회차 delta가 없다)."""
    keys = _keys([SourceChange(kind=CHANGE_EPISODE_STAMP, episode=2)])
    assert {block for _n, _lang, block in keys} == {BLOCK_CLUE_BOARD}
    assert {n for n, _lang, _block in keys} == {2, 3, 4}


def test_global_source_change_restages_every_materialized_view():
    """프롬프트·모델·관련도 버전 교체 = 전면(PRD (c))."""
    assert _keys([SourceChange(kind=CHANGE_GLOBAL)]) == {
        (n, lang, block) for (_a, n, lang, block) in _views()
    }


def test_candidates_never_include_views_of_another_anime_or_unmaterialized_boundaries():
    """후보 모수는 **이미 산출된 뷰**뿐 — 신규 뷰 산출은 요청 구간 plan의 몫이다."""
    views = {(ANIME, 2, "ko", BLOCK_MUSIC_RELEASES), (99, 2, "ko", BLOCK_MUSIC_RELEASES)}
    candidates = source_candidate_views(
        [SourceChange(kind=CHANGE_SONG_APPEARANCE, episode=1)],
        existing_views=views,
        deltas_by_block=_deltas(),
        anime_id=ANIME,
    )
    assert [c.key.anime_id for c in candidates] == [ANIME]
    assert [c.key.boundary_n for c in candidates] == [2]


def test_no_source_change_means_no_candidate_and_no_delta_read():
    """트리거 0이면 후보 0(판별 비용 0) — 매 잡 헛돌이 방지."""
    assert source_candidate_views([], existing_views=_views(), deltas_by_block={}, anime_id=ANIME) == []


def test_delta_axis_changes_are_not_double_counted_by_the_source_rules():
    """delta 축이 덮는 종류는 종류 규칙이 중복 산출하지 않는다(②의 프리픽스 재계산 중복 방지)."""
    assert _keys([SourceChange(kind=CHANGE_DELTA_VERSION)]) == set()
