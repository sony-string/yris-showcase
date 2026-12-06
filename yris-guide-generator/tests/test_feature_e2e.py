"""신규 구현부 관통 E2E — 메타·링크·물질화 3종·재검증·해시 2층을 한 작품 시퀀스로 잇는다.

구조 E2E(`test_structural_e2e.py`)가 잡 시퀀스 관통 자체를 보는 스위트라면, 이 스위트는 그 위에서
**이번 라운드 신규 구현부만** 6잡으로 잇는다(전체 E2E 재작성이 아니다 — 겹치는 성질은 재단정하지
않는다):

  잡① 온보딩(작품·회차 메타 수집 · KO 작품명 미확보 폴백 · 링크 후보 수집) → 잡② 증분(신규 회차 +
  KO 작품명 확보) → 잡③ 검수 소화 3종(승인·반려·수기 입력) → 잡④ 재검증(승인 영상 사멸 → fallback
  복귀) → 잡⑤ 회차명 수기 교정 소화 → 잡⑥ 글로서리 표기 교정 소화(프로즈 영향).

잡·단계·명령은 전용 라이브 PostgreSQL(`yris_impl_e2e` — `migrations/` 전량)에 영속하고 진입은 전부
`lifecycle.submit_and_run`이다. 기판·등가성 한계는 `tests/support/feature_e2e.py` 모듈 docstring.

`YRIS_TEST_PG_DSN` 미설정 시 전량 skip(기존 라이브 스위트와 같은 규약 — 결정적 스위트 영향 0).
"""

from __future__ import annotations

import os
from dataclasses import replace

import pytest
from gates.name_exposure import MASK_TOKEN
from llm.prompts_materialize import SEMANTIC_PROMPT_VERSION
from observability.trace import MarkerKind
from orchestration.dag import MATERIALIZE, TRANSLATE, topological_order
from orchestration.job import JobStatus
from pipeline.materialize import input_hash as input_hash_mod
from pipeline.materialize import node as materialize_node
from pipeline.materialize.input_hash import (
    CHANGE_EPISODE_TITLE,
    CHANGE_SONG_APPEARANCE,
    RULE_EPISODE_TITLE,
    RULE_SONG_APPEARANCE,
    SourceChange,
    compute_prose_hash,
    source_candidate_views,
)
from pipeline.materialize.links import youtube_fallback_url
from pipeline.materialize.models import ViewKey
from pipeline.materialize.project import ABILITY_COLUMNS
from pipeline.materialize.semantic import SemanticCandidate, review_key, select_semantic_batch
from pipeline.materialize.signals import RiskSignals
from pipeline.process.song_link import LinkStatus

from tests.support.builders import write_config
from tests.support.feature_e2e import (
    ABILITY_NAMED,
    ABILITY_UNDESCRIBED,
    ALL_EPISODES,
    ANIME,
    BLOCK_ABILITY,
    BLOCK_MUSIC,
    BLOCK_SUMMARY,
    CORRECTED_DISPLAY_KO,
    CORRECTED_EPISODE,
    CORRECTED_EPISODE_TITLE_KO,
    INCREMENT_EPISODES,
    LANGS,
    MANUAL_SPOTIFY_TRACK,
    MANUAL_SPOTIFY_URL,
    ONBOARDING_EPISODES,
    OP_EPISODE,
    SONG_ED,
    SONG_OP,
    TITLE_ENGLISH,
    TITLE_KO,
    TITLE_NATIVE,
    TITLE_ROMAJI,
    VIDEO_COVER,
    VIDEO_OFFICIAL,
    drop_scenario_database,
    live_precondition,
    probe_prefix_hash,
    query,
    run_feature_scenario,
)

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
_BLOCKS = (BLOCK_SUMMARY, BLOCK_ABILITY, BLOCK_MUSIC)
_MUSIC_REMAT_KEYS = frozenset(
    (ANIME, n, lang, BLOCK_MUSIC)
    for n in range(OP_EPISODE, max(ALL_EPISODES) + 1)
    for lang in LANGS
)


@pytest.fixture(scope="module")
def scenario(tmp_path_factory):
    """6잡 시퀀스를 **한 번** 완주시키고 그 기록을 전 테스트가 읽는다(라이브 DB 1회 구축).

    각 테스트는 잡 종료 시점 스냅샷(뷰·링크·메타)을 읽는 순서 독립 단정이다 — 시퀀스가 이미 순서를
    고정한다. 저장소를 실제로 건드리는 것은 파일 끝의 변조 프로브뿐이고, 그 프로브는 자기가 바꾼
    값을 되돌린다.
    """
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 신규 구현부 E2E(라이브 오케스트레이션 영속) skip")
    pytest.importorskip("psycopg")
    missing = live_precondition(_DSN)
    if missing:
        pytest.skip(f"신규 구현부 E2E 전제 미충족 — {missing}")
    config_path = write_config(tmp_path_factory.mktemp("impl-e2e-config"), default_ratio=1.0)
    result = run_feature_scenario(_DSN, config_path)
    yield result
    drop_scenario_database(_DSN)


def _key(boundary_n: int, lang: str, block: str) -> tuple[int, int, str, str]:
    return (ANIME, boundary_n, lang, block)


def _changed(before, after, *, layer: str) -> set[tuple[int, int, str, str]]:
    """두 잡 스냅샷에 **모두 있는** 뷰 중 해당 해시층이 바뀐 것(신규 산출 뷰는 재물질화가 아니다)."""
    field = "input_hash" if layer == "full" else "prose_input_hash"
    return {
        marker
        for marker, view in before.views.items()
        if getattr(view, field) != getattr(after.views[marker], field)
    }


def _music_item(view, title: str) -> dict:
    return next(item for item in view.payload["view"]["music"] if item["title"] == title)


# ── 요구 ① 작품·회차 메타 수집과 진입점 유도 체인 ─────────────────────
def test_onboarding_collects_three_titles_while_the_korean_title_stays_unresolved(
    scenario,
) -> None:
    """타이틀 3종(AniList)은 확보되고 KO 작품명(TMDB)은 **미확보인 채 잡이 성공**한다(케이스 31).

    KO 미확보를 차단으로 올리면 한국어 메타가 늦게 붙는 작품이 온보딩 자체를 못 한다 — 비차단이
    계약이고, `title_ko`는 값·provenance 둘 다 null로 남아 '무엇이 미확보인지'가 보인다.
    """
    meta = scenario.run("job1_onboarding").anime_meta
    assert (meta.title_native, meta.title_romaji, meta.title_english) == (
        TITLE_NATIVE,
        TITLE_ROMAJI,
        TITLE_ENGLISH,
    )
    assert meta.title_ko is None
    assert meta.title_ko_provenance is None
    assert scenario.run("job1_onboarding").exit.status is JobStatus.SUCCEEDED


def test_unresolved_korean_title_makes_the_chain_fall_back_to_the_romaji_entrypoint(
    scenario,
) -> None:
    """진입점 유도 체인이 **실제로 발화**하고, KO 결측분은 romaji 후보로 해소된다.

    운영자 등록 문자열(위키 진입점)을 재사용했다면 이 기록은 남지 않는다 — `attempted`가 타이틀 축
    이름이라는 것이 "타이틀에서 유도했다"의 관측 증거다.
    """
    resolution = scenario.run("job1_onboarding").anime_meta.roster_resolution
    assert resolution["resolved"] is True
    assert resolution["candidate_field"] == "title_romaji"
    assert resolution["entrypoint"] == TITLE_ROMAJI
    # KO 후보가 아예 없었으므로 시도 목록에 title_ko가 없다(없는 후보를 조회하지 않는다).
    assert resolution["attempted"] == ["title_romaji"]


def test_collected_korean_title_takes_the_first_slot_of_the_entrypoint_chain(scenario) -> None:
    """KO 작품명이 확보되면 그 다음 잡부터 **1순위가 KO**다 — 체인 순서가 고정 상수가 아니다.

    조회된 진입점 문자열의 순서가 유일한 관측점이다(로스터 내용이 같으면 산출물은 구분되지 않는다).
    """
    calls = scenario.handles["roster"].calls
    assert calls[0] == TITLE_ROMAJI  # 잡① — KO 미확보라 romaji가 1순위
    assert set(calls[1:]) == {TITLE_KO}  # 잡② 이후 — KO 확보 후에는 KO만 조회(첫 해소로 중단)


def test_collected_korean_title_is_merged_without_overwriting_the_other_axes(scenario) -> None:
    """재수집 병합 — KO는 채워지고 3종은 그대로다(결측 비파괴·확보분 비파괴)."""
    meta = scenario.run("job2_incremental").anime_meta
    assert (meta.title_ko, meta.title_ko_provenance) == (TITLE_KO, "collected")
    assert (meta.title_native, meta.title_romaji, meta.title_english) == (
        TITLE_NATIVE,
        TITLE_ROMAJI,
        TITLE_ENGLISH,
    )


def test_every_axis_episode_gets_a_meta_row_with_both_language_titles(scenario) -> None:
    """축의 전 회차에 회차명 행이 선다 — 회차명 영속의 정본은 `anime_meta_episode` 한 곳이다."""
    rows = scenario.run("job2_incremental").episode_meta
    assert sorted(rows) == sorted(ALL_EPISODES)
    for ordinal, row in rows.items():
        assert row.episode_title_en == f"Episode {ordinal}", ordinal
        assert row.episode_title_ko == f"{ordinal}화 한국어 제목", ordinal
        assert row.episode_title_en_provenance == "collected", ordinal
        assert row.episode_title_ko_provenance == "collected", ordinal


# ── 요구 ② 링크 수집·결정론 점수제 → 검수 → 게시 상태 전이 ───────────
def test_link_collection_persists_scored_candidates_in_deterministic_rank_order(scenario) -> None:
    """후보 2건이 점수 내림차순으로 남는다 — 원곡 > 커버(감점 토큰)라는 순위가 결정론 점수제의 산출.

    점수 절대값은 잡 설정 가중치(🔴 미캘리브레이션)라 단정하지 않는다. 단정 대상은 **순서와 부호**다.
    """
    rows = sorted(
        scenario.run("job1_onboarding").links.values(), key=lambda r: -(r.match_score or 0)
    )
    assert [row.external_id for row in rows] == [VIDEO_OFFICIAL, VIDEO_COVER]
    assert [row.status for row in rows] == [LinkStatus.CANDIDATE, LinkStatus.CANDIDATE]
    assert rows[0].match_score > 0 > rows[1].match_score  # 감점 토큰이 실제로 순위를 뒤집는다


def test_song_without_any_candidate_is_reported_instead_of_silently_skipped(scenario) -> None:
    """후보 0인 곡은 마커로 드러난다(조용한 0 금지) — 그 곡은 게시에서 fallback URL로 남는다."""
    details = scenario.run("job1_onboarding").marker_details(MarkerKind.ISOLATION)
    assert any("링크 미수집 — 후보 0(미확보)" in detail for detail in details)
    assert not [
        row for row in scenario.run("job1_onboarding").links.values() if row.song_key == SONG_ED.song_key
    ]


def test_review_commands_are_digested_and_marked_fulfilled_in_live_postgres(scenario) -> None:
    """승인·반려·수기 3건이 한 패스에서 소화되고 `review_command.fulfilled`까지 간다(재소화 0)."""
    run = scenario.run("job3_link_review")
    expected = [
        str(scenario.commands[name]) for name in ("link_confirm", "link_reject", "link_manual")
    ]
    assert list(run.digested) == expected  # `ORDER BY command_id` — 발급 순서 그대로
    rows = query(
        scenario.dsn,
        "SELECT command_id::text, fulfilled, fulfilled_at IS NOT NULL FROM review_command"
        " WHERE command_id = ANY(%s)",
        [expected],
    )
    assert sorted(rows) == sorted((cid, True, True) for cid in expected)


def test_review_decisions_move_the_links_into_their_publishable_states(scenario) -> None:
    """승인 → approved(게시 자격) · 반려 → rejected(이력 잔존) — 반려 행을 지우지 않는다."""
    links = scenario.run("job3_link_review").links
    approved = links[scenario.link_ids["youtube_official"]]
    rejected = links[scenario.link_ids["youtube_cover"]]
    assert (approved.status, approved.is_publishable) == (LinkStatus.APPROVED, True)
    assert (rejected.status, rejected.is_publishable) == (LinkStatus.REJECTED, False)
    assert rejected.external_id == VIDEO_COVER  # 반려는 파기가 아니다(재검사 가능)


def test_manual_url_entry_stores_only_the_minimal_identifier(scenario) -> None:
    """수기 입력은 **URL에서 최소 식별자만** 뽑아 새 행을 만든다 — 입력 문자열 원형을 싣지 않는다.

    어댑터가 배선되지 않은 플랫폼(Spotify)에서도 성립한다(플랫폼 토글은 수집을 막을 뿐 사람 입력을
    막지 않는다). 곡명·아티스트는 카탈로그(삽입곡 delta) 정본에서 조달한다.
    """
    manual = next(
        row
        for row in scenario.run("job3_link_review").links.values()
        if row.status is LinkStatus.MANUAL
    )
    assert manual.platform.value == "spotify"
    assert manual.external_id == MANUAL_SPOTIFY_TRACK
    assert manual.url == MANUAL_SPOTIFY_URL
    assert manual.match_score is None  # 결정론 매칭을 거치지 않은 행
    assert (manual.song_title, manual.artist) == (SONG_OP.title, SONG_OP.artist)


# ── 요구 ③ 물질화 — 3열 프로젝션·링크 프로젝션·회차명 렌더 ────────────
def test_ability_table_projection_fixes_exactly_three_columns(scenario) -> None:
    """능력정리는 (사용자·능력·설명) **3열 고정**이다 — 실 경로 산출물이 3열인지 가른다.

    자유 열은 두 층에서 막힌다: 추출이 계약 유도 어휘로 강제돼 애초에 들어오지 못하고
    (`test_extract_schema`), 다른 경로로 들어와도 3열 프로젝션이 떨군다(`test_projection`). 여기서는
    그 두 층을 지난 **실제 게시 뷰**가 3열이고 격리되지 않았다는 것만 단정한다.
    """
    view = scenario.run("job2_incremental").view(2, "en", BLOCK_ABILITY)
    rows = view.payload["view"]["rows"]
    assert rows  # 공허 참 방지 — 행이 실제로 산출됐다
    for row in rows:
        assert tuple(row) == ABILITY_COLUMNS, row
    assert view.isolation_marker is None


def test_ability_row_without_evidence_keeps_an_empty_description_and_survives(scenario) -> None:
    """근거 없는 설명은 **빈칸으로 두고 행은 유지**한다 — 모델 지식으로 채우지 않는다."""
    rows = {
        row["ability"]: row
        for row in scenario.run("job2_incremental").view(2, "en", BLOCK_ABILITY).payload["view"]["rows"]
    }
    assert rows[ABILITY_UNDESCRIBED]["description"] == ""
    assert rows[ABILITY_NAMED]["description"]  # 근거 있는 행은 채워진다(빈칸이 전역 기본값이 아니다)


def test_ability_user_column_carries_the_resolved_display_name_per_language(scenario) -> None:
    """사용자 열 = 엔티티 resolve 표시명(언어별) — 내부 슬러그(`userEntityId`)는 게시에 실리지 않는다."""
    run = scenario.run("job2_incremental")
    en_rows = run.view(2, "en", BLOCK_ABILITY).payload["view"]["rows"]
    ko_rows = run.view(2, "ko", BLOCK_ABILITY).payload["view"]["rows"]
    assert {row["user"] for row in en_rows} == {"Sukuna"}
    assert {row["user"] for row in ko_rows} == {"스쿠나"}  # 글로서리 KO 표기
    assert "userEntityId" not in str(run.view(2, "en", BLOCK_ABILITY).payload)


def test_music_projection_fills_the_approved_url_and_the_fallback_url_side_by_side(
    scenario,
) -> None:
    """승인 링크가 있는 곡은 그 URL, 없는 곡은 fallback 검색 URL — 두 필드는 **항상 채워진다**.

    같은 뷰 안에 두 경로가 동시에 있어야 "승인 우선"과 "부재 케이스 없음"이 한 번에 갈린다(한 곡짜리
    뷰는 두 규칙이 같은 관측을 낸다).
    """
    view = scenario.run("job3_link_review").view(OP_EPISODE, "en", BLOCK_MUSIC)
    approved = _music_item(view, SONG_OP.title)
    fallback = _music_item(view, SONG_ED.title)
    assert approved["youtubeLink"] == f"https://www.youtube.com/watch?v={VIDEO_OFFICIAL}"
    assert approved["spotifyLink"] == MANUAL_SPOTIFY_URL  # 수기 승인분(플랫폼 독립)
    assert fallback["youtubeLink"] == youtube_fallback_url(SONG_ED.title, SONG_ED.artist)
    assert fallback["spotifyLink"].startswith("https://open.spotify.com/search/")


def test_music_view_of_an_earlier_boundary_does_not_carry_the_later_song(scenario) -> None:
    """경계 N < 곡 등장 회차인 뷰는 그 곡을 싣지 않는다 — 링크 성분·후보 규칙의 반경 축과 같은 축이다."""
    titles = [
        item["title"]
        for item in scenario.run("job3_link_review")
        .view(1, "en", BLOCK_MUSIC)
        .payload["view"]["music"]
    ]
    assert titles == [SONG_ED.title]


def test_episode_summary_view_renders_the_meta_episode_title_per_language(scenario) -> None:
    """회차명 렌더 입력 = `anime_meta_episode`(언어별) — 수집 축 제목이 아니라 메타 행이 정본이다."""
    run = scenario.run("job2_incremental")
    assert run.view(2, "ko", BLOCK_SUMMARY).payload["view"]["epTitle"] == "2화 한국어 제목"
    assert run.view(2, "en", BLOCK_SUMMARY).payload["view"]["epTitle"] == "Episode 2"


def test_published_views_mask_unrevealed_roster_names_across_every_block(scenario) -> None:
    """레지스트리 표면 밖 로스터명 마스킹은 **결정적 스캔 근거가 닿기 전 경계**에서 유지된다.

    온보딩 첫 잡의 derive는 정책 표가 아직 비어 있어 로스터 표기를 스캔하지 못한다(수집 캐릭터
    축만 — 로스터 표기는 다음 잡부터). 증분 잡이 신규 회차에서 그 표기를 결정적으로 발견하면
    그 회차부터 노출이 풀린다 — 원문이 이미 쓴 이름은 스포일러가 아니다. 근거가 닿지 않은 과거
    경계는 과차단이 그대로 남는다(안전 방향).
    """
    run = scenario.run("job2_incremental")
    reveal_from = min(INCREMENT_EPISODES)  # 스캔 우주가 로스터 표기를 아는 첫 잡의 첫 회차
    leaking = [
        marker
        for marker, view in run.views.items()
        if "Yuji" in str(view.payload) and marker[1] < reveal_from
    ]
    assert leaking == []
    revealed = [
        marker
        for marker, view in run.views.items()
        if marker[3] == BLOCK_SUMMARY and marker[1] >= reveal_from and "Yuji" in str(view.payload)
    ]
    assert revealed  # 스캔 근거(신규 회차 발화)가 닿은 경계는 실제로 열린다
    summaries = [
        view
        for marker, view in run.views.items()
        # 마스킹 토큰이 실제로 들어간 블록(공허 참 방지) — 근거 이전 경계만
        if marker[3] == BLOCK_SUMMARY and marker[1] < reveal_from
    ]
    assert summaries and all(MASK_TOKEN in str(view.payload) for view in summaries)


# ── 요구 ④ 재검증 — 사멸·식별자 파기·fallback 복귀 ────────────────────
def test_revalidation_is_entered_as_an_incremental_run_mode(scenario) -> None:
    """케이스 35 — due 재검증은 증분 잡의 실행 모드다(온보딩 잡에는 없다·별도 파라미터 채널 없음)."""
    assert scenario.run("job1_onboarding").run_modes == ()
    for label in ("job2_incremental", "job3_link_review", "job4_revalidate"):
        # — 느린 루프 판정도 같은 증분 실행 축에 산다(LLM 콜 0).
        assert scenario.run(label).run_modes == (
            "harness_slow_loop",
            "song_link_revalidate",
        ), label


def test_dead_link_transitions_to_removed_with_its_identifier_purged(scenario) -> None:
    """삭제·비공개 감지 = `removed` + **식별자·URL 즉시 파기** + 사유 기록(행은 재수집 추적용으로 잔존)."""
    dead = scenario.run("job4_revalidate").links[scenario.link_ids["youtube_official"]]
    assert dead.status is LinkStatus.REMOVED
    assert dead.external_id is None
    assert dead.url is None
    assert dead.removed_reason
    assert dead.verify_failed is False  # 확인 자체는 성공했다(죽음의 표시는 상태 컬럼이다)
    details = scenario.run("job4_revalidate").marker_details(MarkerKind.ISOLATION)
    assert any("링크 사멸" in detail for detail in details)


def test_link_death_restages_only_the_music_views_of_that_song(scenario) -> None:
    """사멸이 재물질화하는 것은 **그 곡을 싣는 06 뷰**뿐이다 — 다른 블록·이전 경계는 건드리지 않는다."""
    changed = _changed(
        scenario.run("job3_link_review"), scenario.run("job4_revalidate"), layer="full"
    )
    assert changed == _MUSIC_REMAT_KEYS
    rerun = scenario.run("job4_revalidate")
    # EN-first: 언어 축이 노드로 갈린다 — 원어 재물질화 + 번역 동반의 합이 곧 재물질화 반경이다.
    assert rerun.traces[MATERIALIZE].ran + rerun.traces[TRANSLATE].ran == len(_MUSIC_REMAT_KEYS)


def test_removed_link_falls_back_to_the_search_url_in_the_published_view(scenario) -> None:
    """죽은 링크는 게시에 잔존하지 않는다 — 승인 URL 자리가 fallback 검색 URL로 복귀한다.

    같은 곡의 다른 플랫폼(수기 승인분)은 그대로다 — 플랫폼은 서로를 막지 않는다.
    """
    before = _music_item(
        scenario.run("job3_link_review").view(OP_EPISODE, "en", BLOCK_MUSIC), SONG_OP.title
    )
    after = _music_item(
        scenario.run("job4_revalidate").view(OP_EPISODE, "en", BLOCK_MUSIC), SONG_OP.title
    )
    assert before["youtubeLink"] != after["youtubeLink"]  # 대조군 — 실제로 바뀌었다
    assert after["youtubeLink"] == youtube_fallback_url(SONG_OP.title, SONG_OP.artist)
    assert after["spotifyLink"] == before["spotifyLink"] == MANUAL_SPOTIFY_URL


# ── 요구 ⑤ 입력 해시 2층 멱등 ────────────────────────────────────────
@pytest.mark.parametrize(
    ("before_label", "after_label"),
    [
        ("job2_incremental", "job3_link_review"),
        ("job3_link_review", "job4_revalidate"),
    ],
    ids=["link_review", "link_death"],
)
def test_data_only_change_moves_the_full_hash_and_leaves_the_prose_hash_fixed(
    scenario, before_label, after_label
) -> None:
    """링크 상태 변경은 **전체 해시만** 바꾼다 — 프로즈 영향 해시 불변이 재채점 스킵의 구조적 근거다.

    두 층이 같은 성분을 쓰면 데이터-only 변경마다 상위 추론 티어가 다시 돈다(무효). 반대로
    전체 해시까지 불변이면 죽은 링크가 게시에 영원히 남는다.
    """
    before, after = scenario.run(before_label), scenario.run(after_label)
    assert _changed(before, after, layer="full") == _MUSIC_REMAT_KEYS
    assert _changed(before, after, layer="prose") == set()


@pytest.mark.parametrize(
    "label",
    ["job3_link_review", "job4_revalidate", "job5_episode_title_correction"],
    ids=["link_review", "link_death", "episode_title"],
)
def test_data_only_rematerialize_spends_no_view_layer_judge_call(scenario, label) -> None:
    """데이터-only 재물질화는 뷰층 하네스를 **한 번도** 부르지 않는다(직전 판정 스탬프 승계).

    분모를 함께 본다 — 재물질화 자체가 0이면 "콜 0"은 공허 참이다.
    """
    run = scenario.run(label)
    # 언어별 데이터 교정은 그 언어의 노드만 돈다(EN-first) — 합으로 분모를 확인한다.
    assert run.traces[MATERIALIZE].ran + run.traces[TRANSLATE].ran > 0
    assert run.judge_calls == 0


def test_episode_title_correction_is_data_only_and_restages_that_view_alone(scenario) -> None:
    """회차명 수기 교정 = 데이터-only 성분 — 그 회차·그 언어 뷰 하나만 재물질화한다.

    후보 규칙은 `episode-summary × N ≥ 교정 회차`로 넓게 잡지만, 성분이 **그 뷰 자신의 제목**뿐이라
    ②단계 해시 비교가 나머지를 거른다. 규칙만 보고 넓게 재생성하면 매 교정이 그 회차 이후 전 뷰를
    다시 만든다.
    """
    before, after = scenario.run("job4_revalidate"), scenario.run("job5_episode_title_correction")
    assert _changed(before, after, layer="full") == {_key(CORRECTED_EPISODE, "ko", BLOCK_SUMMARY)}
    assert _changed(before, after, layer="prose") == set()
    assert after.ledger_components == ((CHANGE_EPISODE_TITLE, "", CORRECTED_EPISODE),)
    assert (
        after.view(CORRECTED_EPISODE, "ko", BLOCK_SUMMARY).payload["view"]["epTitle"]
        == CORRECTED_EPISODE_TITLE_KO
    )
    # 교정하지 않은 축은 그대로다(en 회차명·다음 회차 ko 회차명).
    assert after.view(CORRECTED_EPISODE, "en", BLOCK_SUMMARY).payload["view"]["epTitle"] == (
        f"Episode {CORRECTED_EPISODE}"
    )
    assert after.view(CORRECTED_EPISODE + 1, "ko", BLOCK_SUMMARY).payload["view"]["epTitle"] == (
        f"{CORRECTED_EPISODE + 1}화 한국어 제목"
    )


# 교정된 등재 표기가 **닿을 수 있는** 뷰. 삽입곡 뷰는 곡 제목·가수뿐이라 그 표기가 본문에 없고,
# 등재 표기는 번역 주입과 정본 치환으로만 뷰에 닿으므로 산출이 바뀔 수 없다 — 거기까지 해시가
# 움직이면 그것이 과잉이다(새 회차에서 용어가 하나 등재될 때마다 과거 경계 뷰가 전부 재생성되던
# 축. 실측 3~4화 증분: 재생성 40장 중 32장이 payload 바이트 동일).
_UNREACHABLE_BY_GLOSSARY = "music-releases"


def _glossary_reachable_ko_views(run) -> set:
    return {m for m in run.views if m[2] == "ko" and m[3] != _UNREACHABLE_BY_GLOSSARY}


def test_prose_affecting_change_moves_both_hash_layers_and_triggers_rescoring(scenario) -> None:
    """글로서리 표기 교정은 프로즈를 바꾼다 — 두 층이 **함께** 움직이고 뷰층 하네스가 다시 돈다.

    데이터-only 대조군(위 테스트들)과 짝이다: 프로즈가 바뀌었는데 재채점이 스킵되면 심판 판정이
    스테일인 채 검수 큐 신호가 굳는다.
    """
    before, after = scenario.run("job5_episode_title_correction"), scenario.run(
        "job6_glossary_correction"
    )
    reachable = _glossary_reachable_ko_views(after)
    assert _changed(before, after, layer="full") == reachable
    assert _changed(before, after, layer="prose") == reachable
    assert after.judge_calls > 0
    assert after.full_sweep_reasons == ("glossary_correction",)
    # 교정 표기가 실제 본문에 닿는다(상태 플래그가 아니라 산출물 실측).
    assert CORRECTED_DISPLAY_KO in str(after.view(2, "ko", BLOCK_SUMMARY).payload)
    assert CORRECTED_DISPLAY_KO not in str(after.view(2, "en", BLOCK_SUMMARY).payload)


def _semantic_batch(before, after, markers) -> list[SemanticCandidate]:
    """직전 잡의 자문 기록을 승계 모수로 두고 이번 잡 뷰의 semantic 배치를 낸다.

    `clean_sample_rate=1.0` — 표본 축을 열어 두고 **승계 축만** 남긴다(0.0이면 clean 뷰가 표본에서
    빠져 어느 쪽이든 빈 배치가 나와 공허 참이 된다).
    """
    reviewed = {
        review_key(_view_key(marker), before.views[marker].prose_input_hash, SEMANTIC_PROMPT_VERSION)
        for marker in before.views
    }
    candidates = [
        SemanticCandidate(
            key=_view_key(marker),
            signals=_signals(after.views[marker]),
            prose_hash=after.views[marker].prose_input_hash,
        )
        for marker in sorted(markers)
    ]
    return select_semantic_batch(candidates, clean_sample_rate=1.0, reviewed=reviewed)


def _view_key(marker: tuple[int, int, str, str]) -> ViewKey:
    return ViewKey(anime_id=marker[0], boundary_n=marker[1], lang=marker[2], block_type=marker[3])


def _signals(view) -> RiskSignals:
    return RiskSignals(
        signal_forward_bleed=view.signal_forward_bleed,
        signal_harness=view.signal_harness,
        signal_enriched_auto=view.signal_enriched_auto,
        signal_name_auto=view.signal_name_auto,
        signal_masking_fallback=view.signal_masking_fallback,
        signal_isolation=view.signal_isolation,
    )


def test_semantic_batch_skips_views_rematerialized_by_a_data_only_change(scenario) -> None:
    """데이터-only 재물질화 뷰는 semantic 배치에서 빠진다 — 직전 자문 기록을 승계한다(LLM 콜 0)."""
    batch = _semantic_batch(
        scenario.run("job3_link_review"), scenario.run("job4_revalidate"), _MUSIC_REMAT_KEYS
    )
    assert batch == []


def test_semantic_batch_recaptures_views_whose_prose_actually_changed(scenario) -> None:
    """프로즈가 바뀐 뷰는 다시 배치에 오른다 — 승계 규칙이 자문을 영구히 잠그지 않는다."""
    reachable = _glossary_reachable_ko_views(scenario.run("job6_glossary_correction"))
    batch = _semantic_batch(
        scenario.run("job5_episode_title_correction"),
        scenario.run("job6_glossary_correction"),
        reachable,
    )
    assert {(c.key.boundary_n, c.key.lang, c.key.block_type) for c in batch} == {
        (marker[1], marker[2], marker[3]) for marker in reachable
    }


# ── 시퀀스 전체 위생 ──────────────────────────────────────────────────
def test_every_job_of_the_sequence_terminates_succeeded_in_live_postgres(scenario) -> None:
    """여섯 잡 전부 종단 succeeded — 작품당 활성 잡 1(부분 유니크) 아래 순차 제출이 막히지 않는다."""
    rows = query(
        scenario.dsn, "SELECT status, count(*) FROM pipeline_job GROUP BY status ORDER BY status"
    )
    assert rows == [("succeeded", len(scenario.runs))]
    assert all(run.exit.exit_code == 0 for run in scenario.runs.values())
    assert all(run.exit.healed_job_ids == [] for run in scenario.runs.values())


def test_every_job_persists_a_stage_verdict_row_for_every_dag_node(scenario) -> None:
    """DAG 노드 전부가 매 잡 단계 판정 행을 남긴다(라이브 영속 — 신규 블록 추가가 단계 축을 흔들지 않는다)."""
    for label, run in scenario.runs.items():
        rows = query(
            scenario.dsn,
            "SELECT node, status FROM pipeline_step_state"
            " WHERE job_id = %s AND unit_key = '__stage__'",
            [str(run.exit.job_id)],
        )
        assert sorted(node for node, _status in rows) == sorted(topological_order()), label
        assert {status for _node, status in rows} == {"done"}, label


def test_no_view_of_the_sequence_is_isolated_in_any_block(scenario) -> None:
    """신규 3블록 전량이 FE view 계약을 통과한다(격리 0) — 3열·링크 프로젝션이 계약과 정합이다."""
    run = scenario.run("job6_glossary_correction")
    assert len(run.views) == len(ALL_EPISODES) * len(LANGS) * len(_BLOCKS)
    assert {marker[3] for marker in run.views} == set(_BLOCKS)
    assert [marker for marker, view in run.views.items() if view.isolation_marker] == []


def test_new_episode_intake_leaves_the_earlier_views_byte_identical(scenario) -> None:
    """신규 회차 유입이 과거 경계 뷰를 다시 만들지 않는다(비용 폭발 차단 — 신규 블록 포함)."""
    before, after = scenario.run("job1_onboarding"), scenario.run("job2_incremental")
    assert _changed(before, after, layer="full") == set()
    assert set(after.views) - set(before.views) == {
        _key(n, lang, block)
        for n in INCREMENT_EPISODES
        for lang in LANGS
        for block in _BLOCKS
    }
    assert len(before.views) == len(ONBOARDING_EPISODES) * len(LANGS) * len(_BLOCKS)


# ── 변조 프로브 — 위 단정이 공허하지 않음을 보인다 ────────────────────
_PROBE_MUSIC_KEY = ViewKey(
    anime_id=ANIME, boundary_n=OP_EPISODE, lang="en", block_type=BLOCK_MUSIC
)
_PROBE_SUMMARY_KEY = ViewKey(
    anime_id=ANIME, boundary_n=OP_EPISODE, lang="ko", block_type=BLOCK_SUMMARY
)


def _hash_pair(assembly, key, toggle) -> tuple[str, str]:
    """렌더 입력 1축을 껐다 켠 뒤의 (변경 전, 변경 후) 프리픽스 해시.

    프로브는 **저장 해시와 비교하지 않는다**: 성분을 빼면 저장 해시와는 무조건 달라지므로, 그 비교로는
    '성분 제거로 stale이 안 잡힌다'와 '해시가 그냥 달라졌다'가 구분되지 않는다. 같은 변조 아래에서
    입력 변경 **전후 두 값을 비교**해야 탐지력 소멸이 드러난다.
    """
    toggle(False)
    before = probe_prefix_hash(assembly, key)
    toggle(True)
    after = probe_prefix_hash(assembly, key)
    toggle(False)
    return before, after


def _link_toggle(scenario):
    """수기 승인 행을 기각으로 뒤집었다 되돌리는 토글(게시 URL 소멸 = 렌더 영향 변경)."""
    store = scenario.handles["song_store"]
    original = next(row for row in store.links(ANIME) if row.status is LinkStatus.MANUAL)

    def _toggle(changed: bool) -> None:
        store.upsert_link(replace(original, status=LinkStatus.REJECTED) if changed else original)

    return _toggle


def _episode_title_toggle(assembly, monkeypatch):
    """회차명 조회 결과를 갈아끼우는 토글 — 수기 교정과 같은 렌더 입력 변경을 저장소 변이 없이 낸다."""
    bridge = type(assembly.view_repository)
    real = bridge._episode_title
    state = {"changed": False}
    monkeypatch.setattr(
        bridge,
        "_episode_title",
        lambda self, key, *, fallback="": (
            "프로브 회차명" if state["changed"] else real(self, key, fallback=fallback)
        ),
    )

    def _toggle(changed: bool) -> None:
        state["changed"] = changed

    return _toggle


def _glossary_toggle(assembly, monkeypatch):
    """글로서리 KO 표기를 갈아끼우는 토글 — 표기 교정과 같은 **프로즈 영향** 변경."""
    bridge = type(assembly.view_repository)
    real = bridge.glossary
    state = {"changed": False}
    monkeypatch.setattr(
        bridge,
        "glossary",
        lambda self, anime_id, lang: [
            replace(row, display_ko=f"{row.display_ko}-프로브")
            if state["changed"] and row.display_ko
            else row
            for row in real(self, anime_id, lang)
        ],
    )

    def _toggle(changed: bool) -> None:
        state["changed"] = changed

    return _toggle


def test_probe_removing_the_link_hash_component_hides_a_stale_view(scenario, monkeypatch) -> None:
    """프로브 ① — 링크 성분을 해시에서 빼면 승인 취소가 **전체 해시에 잡히지 않는다**(재현).

    링크 상태 변경이 재물질화를 부르는 경로는 전체 입력 해시 하나뿐이다. 성분을 빼면 같은 변경에서
    해시가 불변이 되고, 러너의 2단 검증이 그 뷰를 스킵해 죽은 링크가 게시에 영구히 남는다.
    """
    assembly = scenario.probe_assembly()
    toggle = _link_toggle(scenario)

    before, after = _hash_pair(assembly, _PROBE_MUSIC_KEY, toggle)
    assert before != after  # 실물 — 승인 취소가 stale로 잡힌다

    # 성분 제거 — 링크는 이제 **렌더될 URL 문자열**로 프로젝션 입력 성분에 실린다. URL 산출을
    # 상수로 눌러 그 축을 성분에서 지운다.
    monkeypatch.setattr(materialize_node, "resolve_song_urls", lambda *_a, **_kw: ("", ""))
    before, after = _hash_pair(assembly, _PROBE_MUSIC_KEY, toggle)
    assert before == after  # 변조 — 같은 변경이 무증상


def test_probe_removing_the_episode_title_component_hides_a_corrected_title(
    scenario, monkeypatch
) -> None:
    """프로브 ② — 회차명 성분을 빼면 수기 교정이 재물질화를 부르지 못한다(교정이 게시에 영영 미도달)."""
    assembly = scenario.probe_assembly()
    toggle = _episode_title_toggle(assembly, monkeypatch)

    before, after = _hash_pair(assembly, _PROBE_SUMMARY_KEY, toggle)
    assert before != after  # 실물 — 제목 교정이 stale로 잡힌다

    # 성분 제거 — `episode_titles`는 제목을 렌더하는 블록에서만 채워지므로 그 판정을 빗나가게 한다.
    monkeypatch.setattr(materialize_node, "BLOCK_EPISODE_SUMMARY", "__component-removed__")
    before, after = _hash_pair(assembly, _PROBE_SUMMARY_KEY, toggle)
    assert before == after  # 변조 — 제목이 바뀌어도 재물질화 후보가 되지 않는다


def test_probe_folding_data_only_components_into_the_prose_hash_refires_the_judge(
    scenario, monkeypatch
) -> None:
    """프로브 ③ — 데이터-only 3종을 프로즈 해시에 넣으면 링크 변경마다 뷰층 하네스가 다시 돈다.

    "데이터-only 재물질화는 심판 콜 0"이 성분 분리에서 나온 성질임을 보인다 — 분리를 지우면 같은
    변경에서 프로즈 해시가 움직이고 승계 조건(`previous.prose_input_hash == prose_hash`)이 깨진다.
    """
    assembly = scenario.probe_assembly()
    # 프리픽스 산식이 **프로즈 층**을 내도록 바꾼다(성분 구성·읽기 경로는 실물 그대로).
    monkeypatch.setattr(materialize_node, "compute_input_hash", compute_prose_hash)
    toggle = _link_toggle(scenario)

    before, after = _hash_pair(assembly, _PROBE_MUSIC_KEY, toggle)
    assert before == after  # 실물 — 링크는 프로즈 밖(재채점 스킵의 근거)

    monkeypatch.setattr(input_hash_mod, "PROSE_COMPONENT_KEYS", input_hash_mod.HASH_COMPONENT_KEYS)
    before, after = _hash_pair(assembly, _PROBE_MUSIC_KEY, toggle)
    assert before != after  # 변조 — 데이터-only 변경마다 상위 추론 티어가 재발화


def test_probe_dropping_glossary_from_the_prose_hash_skips_a_needed_rescore(
    scenario, monkeypatch
) -> None:
    """프로브 ④ — 프로즈 성분에서 글로서리를 빼면 표기 교정이 재채점을 부르지 못한다(심판 스테일).

    ③의 반대 방향이다: 데이터-only 목록을 넓히는 실수는 비용이 아니라 **안전** 쪽으로 샌다(프로즈가
    바뀐 뷰가 옛 판정 스탬프를 그대로 승계해 검수 큐 신호가 굳는다).
    """
    assembly = scenario.probe_assembly()
    monkeypatch.setattr(materialize_node, "compute_input_hash", compute_prose_hash)
    toggle = _glossary_toggle(assembly, monkeypatch)

    before, after = _hash_pair(assembly, _PROBE_SUMMARY_KEY, toggle)
    assert before != after  # 실물 — 표기 변경이 프로즈 해시로 잡힌다

    # 표기 치환 규칙은 이제 마스킹 성분이 담는다 — 그것을 프로즈 목록에서 빼면 같은 구멍이 난다.
    monkeypatch.setattr(
        input_hash_mod,
        "PROSE_COMPONENT_KEYS",
        tuple(k for k in input_hash_mod.PROSE_COMPONENT_KEYS if k != "prefix_masking"),
    )
    before, after = _hash_pair(assembly, _PROBE_SUMMARY_KEY, toggle)
    assert before == after  # 변조 — 프로즈가 바뀌었는데 재채점이 조용히 스킵된다


def test_probe_mismapping_the_song_component_rule_empties_the_music_candidates(
    scenario, monkeypatch
) -> None:
    """프로브 ⑤ — 링크 변경 종류의 반경 규칙을 회차명 규칙으로 바꾸면 06 뷰 후보가 0이 된다.

    변경 종류↔반경 대응이 어긋나면 "링크가 바뀐 곡의 뷰만 재물질화"가 **엉뚱한 블록**으로 간다 —
    죽은 링크가 게시에 남고, 관계없는 01 뷰가 매번 해시를 다시 계산한다. 규칙표가 장식이 아님을 보인다.
    """
    change = SourceChange(kind=CHANGE_SONG_APPEARANCE, episode=OP_EPISODE)
    assert change.rule == RULE_SONG_APPEARANCE
    markers = set(scenario.views)
    deltas_by_block = {
        block: scenario.probe_assembly().view_repository.active_deltas(ANIME, block)
        for block in _BLOCKS
    }

    def _candidates() -> set[tuple[int, int, str, str]]:
        return {
            (c.key.anime_id, c.key.boundary_n, c.key.lang, c.key.block_type)
            for c in source_candidate_views(
                [change],
                existing_views=markers,
                deltas_by_block=deltas_by_block,
                anime_id=ANIME,
            )
        }

    assert _candidates() == _MUSIC_REMAT_KEYS  # 실물 — 06 × N ≥ 곡 등장 경계

    monkeypatch.setitem(
        input_hash_mod.CHANGE_KIND_RULES, CHANGE_SONG_APPEARANCE, RULE_EPISODE_TITLE
    )
    mismapped = _candidates()
    assert not any(marker[3] == BLOCK_MUSIC for marker in mismapped)  # 음악 뷰 후보 0
    assert mismapped and all(marker[3] == BLOCK_SUMMARY for marker in mismapped)
