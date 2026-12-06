"""구조 E2E — fake LLM·fake transport + **라이브 오케스트레이션 영속** 위의 다중 잡 시퀀스(A-3).

mini E2E(`test_pipeline_assembly.py` — 단일 잡 전 노드 완주)가 조립·계약 정합을 본다면, 이 스위트는
**한 작품에 잡을 여섯 번 돌려** 잡 사이에 걸친 성질을 본다:

  잡① 온보딩(범위 생략 = 열린 구간) → 잡② 증분(신규 회차 유입·auto 시작점) → 잡③ⓐ `glossary_correct`
  소화(이미 물질화된 뷰 갱신) → 잡④ 신규 회차 0·명령 0(케이스 18) → 잡③ⓑ `enrich_promote` 소화
  (설계 공백 → 비차단 실패) → 잡⑤ 로스터 2차 확보(이름 정책 강화가 기존 뷰에 도달).

잡 상태·단계 상태·명령은 실 PostgreSQL(신규 DB + `migrations/` 0001~0028)에 영속하고, 진입은 전부
`lifecycle.submit_and_run`이다(파라미터 파싱·증분 시작점 산출·config 로드·running 전환 포함).
파이프라인 소유 저장은 인메모리다 — PG 어댑터가 Phase B라 그렇고, 그 등가성 한계는
`tests/support/structural_e2e.py` 모듈 docstring이 명시한다.

`YRIS_TEST_PG_DSN` 미설정 시 전량 skip(기존 라이브 스위트와 같은 규약 — 결정적 스위트 영향 0).
"""

from __future__ import annotations

import os

import pytest
from gates.name_exposure import MASK_TOKEN
from observability.trace import MarkerKind, trace_id_for
from orchestration.config import REQUIRED_MODEL_ROLES
from orchestration.dag import (
    COLLECT,
    ENRICH,
    EXTRACT,
    MATERIALIZE,
    PROCESS,
    SUBTITLE_DERIVE,
    TRANSLATE,
    topological_order,
)
from orchestration.job import JobStatus
from pipeline.subtitle.enums import CandidateState

from tests.support.builders import write_config
from tests.support.structural_e2e import (
    A3_ANIME,
    A3_BLOCK,
    CORRECTED_DISPLAY_KO,
    IN_SEASON_NO,
    INCREMENT_EPISODES,
    LATE_ROSTER_DISPLAY_KO,
    LATE_ROSTER_SURFACE,
    ONBOARDING_EPISODES,
    RECORRECTED_DISPLAY_KO,
    ROSTER_SURFACE,
    SEASON_OF,
    drop_scenario_database,
    live_precondition,
    query,
    run_structural_scenario,
)

pytestmark = pytest.mark.pg

_DSN = os.environ.get("YRIS_TEST_PG_DSN")
_LANGS = ("en", "ko")


@pytest.fixture(scope="module")
def scenario(tmp_path_factory):
    """잡 시퀀스를 **한 번** 완주시키고 그 기록을 전 테스트가 읽는다(라이브 DB 1회 구축).

    각 테스트는 읽기 전용 단정이라 순서 독립이다 — 시나리오 자체가 순서를 이미 고정한다.
    """
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 구조 E2E(라이브 오케스트레이션 영속) skip")
    pytest.importorskip("psycopg")
    missing = live_precondition(_DSN)
    if missing:  # 이 스위트만의 추가 전제(pgvector·관리 DB·CREATEDB) — 27건 ERROR 대신 명시 skip.
        pytest.skip(f"구조 E2E 전제 미충족 — {missing}")
    # 격리율 전환 임계 1.0 = 이 시나리오는 **격리 자체**가 관심사가 아니라 잡 시퀀스 관통이 관심사다
    # (격리율 전환 판정은 `test_runner.py`가 픽스처 노드로 덮는다).
    config_path = write_config(tmp_path_factory.mktemp("a3-config"), default_ratio=1.0)
    result = run_structural_scenario(_DSN, config_path)
    yield result
    drop_scenario_database(_DSN)


def _key(boundary_n: int, lang: str) -> tuple[int, int, str, str]:
    return (A3_ANIME, boundary_n, lang, A3_BLOCK.value)


def _job_row(scenario, job_id) -> tuple:
    rows = query(
        scenario.dsn,
        "SELECT job_type, status, requested_start, requested_end, requested_is_empty,"
        " effective_start, effective_end, effective_is_empty, failure_reason"
        " FROM pipeline_job WHERE job_id = %s",
        [str(job_id)],
    )
    assert len(rows) == 1
    return rows[0]


def _stage_rows(scenario, job_id) -> dict[str, str]:
    rows = query(
        scenario.dsn,
        "SELECT node, status FROM pipeline_step_state WHERE job_id = %s AND unit_key = '__stage__'",
        [str(job_id)],
    )
    return dict(rows)


def _unit_rows(scenario, job_id, node: str) -> list[tuple]:
    return query(
        scenario.dsn,
        "SELECT unit_key, status, isolated FROM pipeline_step_state"
        " WHERE job_id = %s AND node = %s AND unit_key <> '__stage__' ORDER BY unit_key",
        [str(job_id), node],
    )


# ── 잡① 온보딩(범위 생략 — 열린 구간 경로) ────────────────────────────
def test_onboarding_job_persists_a_succeeded_row_with_the_data_derived_effective_range(
    scenario,
) -> None:
    """범위 생략 온보딩이 라이브 PG에 succeeded로 남고, 실효 구간이 **실 회차 축**에서 산출된다.

    요청 구간은 NULL-NULL(생략 = 전체)로 남고 실효 구간은 collect가 실제로 처리한 회차다 — 이 값이
    다음 잡의 증분 시작점 모수라 열린 구간 잡이 0단위로 끝나면 그 작품은 영원히 전진하지 못한다.
    """
    run = scenario.run("job1_onboarding")
    assert run.exit.exit_code == 0
    assert run.exit.status is JobStatus.SUCCEEDED
    assert run.exit.healed_job_ids == []

    row = _job_row(scenario, run.exit.job_id)
    assert row[:5] == ("onboarding", "succeeded", None, None, False)
    assert (row[5], row[6], row[7]) == (min(ONBOARDING_EPISODES), max(ONBOARDING_EPISODES), False)
    assert row[8] is None  # failure_reason


def test_onboarding_job_persists_a_stage_verdict_row_for_every_dag_node(scenario) -> None:
    """DAG 노드 전부가 `pipeline_step_state`에 단계 판정 행을 남긴다(stage_states 생산측 의무).

    행 존재만이 아니라 **어댑터의 집계 표면**(`PostgresJobStore.stage_states`)도 함께 본다 — 그
    메서드는 `v_job_status.stage_states`의 파이썬측 정본인데 러너가 실제로 채운 행 위에서 돌아본 적이
    없다(결정적 스위트는 인메모리 어댑터, 계약 스위트는 SQL 뷰를 직접 조회).
    """
    run = scenario.run("job1_onboarding")
    stages = _stage_rows(scenario, run.exit.job_id)
    assert sorted(stages) == sorted(topological_order())
    assert set(stages.values()) == {"done"}

    aggregated = scenario.store.stage_states(run.exit.job_id)
    assert sorted(aggregated) == sorted(topological_order())
    assert {state.status.value for state in aggregated.values()} == {"done"}


def test_onboarding_job_persists_the_config_snapshot_and_run_trace_id(scenario) -> None:
    """잡 설정 스냅샷(코드 기본값 금지 감사)·결정적 trace_id가 라이브 잡 행에 실린다(케이스 20·22).

    둘 다 `start_running`이 단일 트랜잭션에서 쓰는 값이라, 라이브 어댑터로 돌지 않으면 JSONB 왕복도
    trace_id 유래도 검증되지 않는다.
    """
    run = scenario.run("job1_onboarding")
    rows = query(
        scenario.dsn,
        "SELECT trace_id, config_snapshot FROM pipeline_job WHERE job_id = %s",
        [str(run.exit.job_id)],
    )
    trace_id, snapshot = rows[0]
    assert trace_id == trace_id_for(run.exit.job_id)
    assert snapshot["profile"] == "default"
    assert sorted(snapshot["models"]) == sorted(REQUIRED_MODEL_ROLES)
    assert snapshot["isolation_transition_ratio"]["default"] == 1.0


def test_onboarding_job_persists_one_materialize_unit_row_per_view(scenario) -> None:
    """산출 뷰 수 == materialize 단위 행 수(라이브 단계 상태 ↔ 인메모리 산출물 대사)."""
    run = scenario.run("job1_onboarding")
    expected = len(ONBOARDING_EPISODES) * len(_LANGS)
    assert len(run.views) == expected
    # EN-first: 언어 축이 노드로 갈린다 — 원어 확정(materialize) 행 + 번역(translate) 행의 합이
    # 산출 뷰 수와 같아야 대사가 맞는다.
    en_rows = _unit_rows(scenario, run.exit.job_id, MATERIALIZE)
    ko_rows = _unit_rows(scenario, run.exit.job_id, TRANSLATE)
    assert len(en_rows) + len(ko_rows) == expected
    assert {status for _key, status, _iso in (*en_rows, *ko_rows)} == {"done"}
    assert run.traces[MATERIALIZE].planned == len(ONBOARDING_EPISODES)
    assert run.traces[TRANSLATE].planned == len(ONBOARDING_EPISODES)


def test_onboarding_job_materializes_a_view_for_every_axis_boundary_and_language(scenario) -> None:
    """뷰 좌표 = 회차 축 × 언어 — 열린 구간이 실 데이터 경계로 해소됐다는 산출물 증거."""
    run = scenario.run("job1_onboarding")
    assert sorted(run.views) == sorted(
        _key(n, lang) for n in ONBOARDING_EPISODES for lang in _LANGS
    )


def test_onboarding_views_mask_unrevealed_roster_names_in_every_language(scenario) -> None:
    """미해금 이름(레지스트리 표면 밖 로스터명)은 전 뷰에서 `[???]`다 — 게이팅의 산출물 실측.

    로마자 병기(`Yuji`)는 EN 프로즈에 실제로 등장하는 형태다. sentinel 정책(reveal 근거 없음)이라
    전 경계에서 마스킹돼야 하고, 한 뷰라도 원형이 남으면 그게 곧 미래 이름 노출이다.
    """
    run = scenario.run("job1_onboarding")
    assert len(run.views) == len(ONBOARDING_EPISODES) * len(_LANGS)  # 공허 참 방지
    for marker, view in run.views.items():
        rendered = str(view.payload)
        assert ROSTER_SURFACE not in rendered, marker
        assert MASK_TOKEN in rendered, marker


def test_onboarding_views_pass_the_fe_view_contract_without_isolation(scenario) -> None:
    """draft 뷰 전량이 FE view 계약을 통과한다(격리 마커 0·게이트 통과 — 프로젝션 경로 정합)."""
    run = scenario.run("job1_onboarding")
    assert run.views  # 공허 참 방지 — 아래 루프가 실제로 돈다.
    for marker, view in run.views.items():
        # 이 시나리오에서 판별력을 갖는 항은 `isolation_marker`다(프로젝션·oversize·번역 실패의
        # 유일 관측점). status·gate 플래그는 제품 리터럴 재확인 — 게시 레코드 형상을 못박는 값싼
        # 회귀 가드이고, 그 변조는 결정적 스위트(test_materialize_node.py)가 잡는다.
        assert view.status == "draft", marker
        assert view.isolation_marker is None, marker
        assert view.gate1_passed and view.gate2_passed, marker
        rendered_view = view.payload["view"]
        assert rendered_view["epTitle"]
        assert rendered_view["synopsisText"]


def test_view_axis_stamps_carry_in_season_numbering_not_the_absolute_ordinal(scenario) -> None:
    """뷰 축 스탬프(`epNum`)는 **시즌 내 표시 회차**다 — 통산 회차를 그 자리에 실으면 FE 표기가 어긋난다.

    두 축은 단일 시즌 작품에서 값이 같아 구분되지 않으므로, 이 시나리오는 시즌 경계를 잡① 구간 안에
    둔다(`SEASON_OF`). 그 결과 경계 3 이후의 뷰에서 `epNum != boundary_n`이 되고, 축을 바꿔 스탬프하는
    회귀가 실제로 갈린다 — 이 경로(collect 축 → `projection_context.in_season_no`)를 타는 테스트는
    레포에 이것뿐이다(다른 스위트는 프로젝션 컨텍스트를 고정 페이크로 준다).

    ⚠️ `episode-summary` 블록의 FE view 계약에는 축 필드가 `epNum`·`epTitle`뿐이다(`seasonId`·
    `episodeAbsolute`는 이 블록 스키마 밖이라 프로젝션이 싣지 않는다) — 그래서 시즌 축의 관측점도
    `epNum` 하나다.
    """
    assert any(rank != ordinal for ordinal, rank in IN_SEASON_NO.items())  # 두 축이 갈린 픽스처인가
    assert len(set(SEASON_OF.values())) > 1  # 시즌 경계가 실재하는 픽스처인가
    views = scenario.run("job5_policy_strengthening").views
    assert views
    for marker, view in views.items():
        assert view.payload["view"]["epNum"] == IN_SEASON_NO[marker[1]], marker


# ── 잡② 증분(범위 생략 — auto 시작점) ─────────────────────────────────
def test_incremental_start_point_comes_from_the_preceding_succeeded_effective_range(
    scenario,
) -> None:
    """증분 시작점 = 잡① succeeded 실효 구간 끝 + 1 — 라이브 PG 행이 그 산출의 유일 근거다."""
    first = _job_row(scenario, scenario.run("job1_onboarding").exit.job_id)
    second = _job_row(scenario, scenario.run("job2_incremental").exit.job_id)
    assert second[0] == "incremental"
    assert second[2] == first[6] + 1  # requested_start == 잡① effective_end + 1
    assert second[3] is None  # 끝점 생략 = 소스 최신(collect가 절단)


def test_incremental_job_plans_only_the_newly_arrived_episodes(scenario) -> None:
    """신규 회차만 계획·산출한다 — 기존 회차 재수집·재추출 0(콜 예산·LLM 재지출 0)."""
    run = scenario.run("job2_incremental")
    assert run.exit.status is JobStatus.SUCCEEDED
    for node_id in (COLLECT, SUBTITLE_DERIVE, EXTRACT):
        assert run.traces[node_id].planned == len(INCREMENT_EPISODES), node_id
        assert run.traces[node_id].ran == len(INCREMENT_EPISODES), node_id
    assert run.traces[MATERIALIZE].planned == len(INCREMENT_EPISODES)  # 원어 축만
    assert run.traces[TRANSLATE].planned == len(INCREMENT_EPISODES)  # 번역 동반은 translate 몫
    row = _job_row(scenario, run.exit.job_id)
    assert (row[5], row[6], row[7]) == (min(INCREMENT_EPISODES), max(INCREMENT_EPISODES), False)


def test_incremental_job_adds_views_only_for_the_new_boundaries(scenario) -> None:
    before = scenario.run("job1_onboarding").views
    after = scenario.run("job2_incremental").views
    assert sorted(set(after) - set(before)) == sorted(
        _key(n, lang) for n in INCREMENT_EPISODES for lang in _LANGS
    )


def test_incremental_job_leaves_already_materialized_views_byte_identical(scenario) -> None:
    """기존 뷰는 입력 해시·payload 둘 다 불변이다 — 신규 회차 유입은 과거 경계 렌더를 바꾸지 않는다.

    ①단계 후보 산술의 트리거가 0이므로 그 뷰들은 계획조차 되지 않고, 계획됐더라도 ②단계 프리픽스
    해시 비교가 재생성을 거른다. 여기가 흔들리면 매 증분 잡이 전 회차 뷰를 다시 만든다(비용 폭발).
    """
    before = scenario.run("job1_onboarding").views
    after = scenario.run("job2_incremental").views
    for marker, view in before.items():
        assert after[marker].input_hash == view.input_hash, marker
        assert after[marker].payload == view.payload, marker
    incremental = scenario.run("job2_incremental")
    assert not incremental.full_sweep_reasons
    # 성분 트리거가 나더라도 **신규 회차 축**(요약 유닛·이름 노출 하향 전부 N ≥ 신규 경계)이라
    # 과거 뷰 반경 밖이다 — 결정적 이름 스캔이 신규 회차에서 첫 근거를 찾으면 회차 축 성분
    # 트리거(name_reveal)가 남고, 그 반경은 해제 회차 이후뿐이다.
    assert all(
        component in ("summary_unit", "name_reveal")
        and (episode is None or episode >= min(INCREMENT_EPISODES))
        for component, _entity, episode in incremental.ledger_components
    )


# ── 잡③ⓐ `glossary_correct` 소화 → 기존 뷰 갱신 ───────────────────────
def test_glossary_correction_command_is_digested_and_marked_fulfilled_in_live_postgres(
    scenario,
) -> None:
    """소화 성공은 `review_command.fulfilled` 마킹까지다(같은 명령의 재소화 0)."""
    run = scenario.run("job3a_glossary_correct")
    command_id = scenario.commands["glossary_correct"]
    assert str(command_id) in run.digested
    rows = query(
        scenario.dsn,
        "SELECT fulfilled, fulfilled_at IS NOT NULL FROM review_command WHERE command_id = %s",
        [str(command_id)],
    )
    assert rows == [(True, True)]
    assert run.full_sweep_reasons == ("glossary_correction",)


def test_glossary_correction_restages_only_the_localized_views_of_earlier_jobs(scenario) -> None:
    """KO 표기 교정은 **이미 물질화된 ko 뷰**만 재물질화한다 — EN 뷰는 그 값을 렌더에 쓰지 않는다.

    부분 재물질화가 성립하는 유일 경로(신규 회차 0 잡의 단위는 재물질화 판별이 낸다)를 잡 경계
    너머에서 실측한다: 잡①·잡②가 만든 뷰가 잡③의 소화로 갱신돼야 한다.
    """
    before = scenario.run("job2_incremental").views
    after = scenario.run("job3a_glossary_correct").views
    changed = {marker for marker, view in after.items() if view.input_hash != before[marker].input_hash}
    assert changed == {_key(n, "ko") for n in (*ONBOARDING_EPISODES, *INCREMENT_EPISODES)}
    rerun = scenario.run("job3a_glossary_correct")
    assert rerun.traces[MATERIALIZE].planned == 0  # 원어 뷰는 KO 표기를 렌더에 쓰지 않는다
    assert rerun.traces[TRANSLATE].planned == len(changed)


def test_glossary_correction_reaches_the_rendered_prose_of_an_earlier_boundary(scenario) -> None:
    """교정 표기가 잡① 시점에 만들어진 뷰의 **본문**에 실제로 반영된다(갱신 실측 — 상태 플래그 아님)."""
    boundary = min(ONBOARDING_EPISODES)
    before = scenario.run("job2_incremental").views[_key(boundary, "ko")]
    after = scenario.run("job3a_glossary_correct").views[_key(boundary, "ko")]
    assert CORRECTED_DISPLAY_KO not in str(before.payload)
    assert CORRECTED_DISPLAY_KO in str(after.payload)
    # 영문 뷰는 KO 표기를 싣지 않는다(언어 격리 — gate② 표기 교체가 EN 본문을 오염시키지 않는다).
    assert CORRECTED_DISPLAY_KO not in str(
        scenario.run("job3a_glossary_correct").views[_key(boundary, "en")].payload
    )


# ── 잡④ 신규 회차 0·명령 0(케이스 18) ─────────────────────────────────
def test_command_only_incremental_job_plans_zero_materialize_units_and_succeeds(scenario) -> None:
    """소화할 명령도 신규 회차도 없는 증분 잡은 0단위로 succeeded한다(경계 추정 금지·빈 실행 아님)."""
    run = scenario.run("job4_empty_increment")
    assert run.exit.exit_code == 0
    assert run.exit.status is JobStatus.SUCCEEDED
    assert run.digested == ()
    assert run.traces[MATERIALIZE].planned == 0
    assert run.traces[COLLECT].planned == 0
    assert not _unit_rows(scenario, run.exit.job_id, MATERIALIZE)


def test_command_only_incremental_job_records_an_empty_effective_range(scenario) -> None:
    """공집합 실효 구간으로 기록돼 증분 시작점 모수에서 빠진다(케이스 18 — 시작점 오전진 금지)."""
    run = scenario.run("job4_empty_increment")
    row = _job_row(scenario, run.exit.job_id)
    assert (row[5], row[6], row[7]) == (None, None, True)
    # 시작점 산출 모수에는 회차를 실제로 처리한 두 잡만 남는다(공집합 잡 4건은 제외).
    ranges = scenario.store.succeeded_effective_ranges(A3_ANIME)
    assert {(r.start, r.end) for r in ranges} == {
        (min(ONBOARDING_EPISODES), max(ONBOARDING_EPISODES)),
        (min(INCREMENT_EPISODES), max(INCREMENT_EPISODES)),
    }


def test_start_point_stays_fixed_across_every_later_empty_increment(scenario) -> None:
    """공집합 잡이 넷 이어져도 증분 시작점은 그대로다 — 오전진하면 그 회차가 통째로 건너뛰어진다.

    케이스 18의 실질은 기록(공집합 표기)이 아니라 **소비**(다음 잡의 시작점)다. 공집합 잡이 모수에
    섞이면 `max(end)+1`이 흔들리고, 그 결과는 회차 누락이라는 무증상 파손이다.
    """
    expected_start = max(INCREMENT_EPISODES) + 1
    for label in ("job3a_glossary_correct", "job4_empty_increment", "job3b_enrich_promote",
                  "job5_policy_strengthening"):
        row = _job_row(scenario, scenario.run(label).exit.job_id)
        assert (row[2], row[3]) == (expected_start, None), label


def test_command_only_incremental_job_leaves_every_stored_view_untouched(scenario) -> None:
    before = scenario.run("job3a_glossary_correct").views
    after = scenario.run("job4_empty_increment").views
    assert {m: v.input_hash for m, v in after.items()} == {
        m: v.input_hash for m, v in before.items()
    }


# ── 잡③ⓑ `enrich_promote` 소화 — 비차단 실패가 정상 ────────────────────
def test_enrich_promote_command_failure_does_not_block_the_job(scenario) -> None:
    """스냅샷→블록 어휘 변환 규칙이 없어 소화가 실패해도 **그 명령만** 실패다(비차단).

    소화기 예외가 러너를 관통하면 잡이 `running`에 고착하고, 작품당 활성 잡 1 부분 유니크 때문에
    stale-heal 창까지 후속 잡이 전부 거부된다 — 라이브 PG의 부분 유니크가 실제로 그 제약을 건다.
    """
    run = scenario.run("job3b_enrich_promote")
    assert run.exit.exit_code == 0
    assert run.exit.status is JobStatus.SUCCEEDED
    assert _job_row(scenario, run.exit.job_id)[1] == "succeeded"  # running 고착 아님


def test_enrich_promote_command_stays_unfulfilled_for_the_next_incremental_job(scenario) -> None:
    """실패 명령은 미소화로 **PG에 잔존**한다(다음 증분 잡 재시도 — 소화 근거 소실 0)."""
    run = scenario.run("job3b_enrich_promote")
    command_id = scenario.commands["enrich_promote"]
    assert str(command_id) not in run.digested
    rows = query(
        scenario.dsn,
        "SELECT fulfilled, fulfilled_at FROM review_command WHERE command_id = %s",
        [str(command_id)],
    )
    assert rows == [(False, None)]
    # 실제로 다음 잡이 그 명령을 다시 집어 든다(재시도 근거 유지 — 미소화 잔존의 목적).
    later = scenario.run("job5_policy_strengthening")
    assert [m.subject for m in later.sink.of_kind(MarkerKind.COMMAND_DIGEST_FAILED)] == [
        str(command_id)
    ]


def test_enrich_promote_failure_names_the_design_gap_in_a_marker(scenario) -> None:
    """비차단 환산이 사유를 지우지 않는다 — 어느 설계 공백에 걸렸는지(예외 종류)를 남긴다(조용한 성공
    금지·원문 비저장)."""
    run = scenario.run("job3b_enrich_promote")
    assert len(run.sink.of_kind(MarkerKind.COMMAND_DIGEST_FAILED)) == 1
    details = run.marker_details(MarkerKind.ISOLATION)
    assert any("EnrichedPayloadShapeUnmapped" in d and "enrich_promote" in d for d in details)


def test_enrich_promote_failure_leaves_the_candidate_unchanged_and_retryable(scenario) -> None:
    """실패한 promote는 후보 상태를 **바꾸지 않는다** — 소화 시도 전 스냅샷과 값이 같아야 한다.

    소화가 실패했는데 상태만 앞서 옮겨지면(예: promote 표시 후 append에서 죽는 순서) 그 후보는
    러너 2단 스킵으로 재실행 대상에서 빠져 사람 큐에서 영영 사라진다 — 명령은 미소화 잔존인데
    후보는 소비된 것처럼 보이는 이중 상태다. `before`는 소화 시도 **이전** 값 스냅샷이다(인메모리
    스토어는 같은 객체를 돌려주므로 스냅샷 없이는 전후 대조가 성립하지 않는다).
    """
    before = scenario.handles["promote_candidate"]
    after = scenario.handles["stores"].subtitle.get_candidate(before.candidate_id)
    assert before.state == CandidateState.PENDING_HUMAN.value  # 대조군(소화 시도 전)
    assert after.state == before.state
    # 정지 사유는 시나리오가 정하는 값이 아니라 **전후 동일**이 계약이다 — 종전엔 정책 행 부재가
    # 첫 판정 안전 정지를 만들었지만 안전 union이 레지스트리 회차로 폴백한 뒤로는 심판이 돈다.
    assert after.harness_stop_reason == before.harness_stop_reason
    assert not after.promoted_delta_id
    # 그 후보를 겨냥한 소화가 **실제로 시도됐다**(마커가 그 명령을 지목) — 시도 0과 구별한다.
    subjects = [
        m.subject
        for m in scenario.run("job3b_enrich_promote").sink.of_kind(MarkerKind.ISOLATION)
    ]
    assert str(scenario.commands["enrich_promote"]) in subjects


# ── 잡⑤ 로스터 2차 확보 — 정책 강화가 기존 뷰에 도달 ──────────────────
def test_late_roster_entry_registers_a_sentinel_masking_policy(scenario) -> None:
    """뒤늦게 확보된 로스터명은 sentinel(전 회차 마스킹)로 등재된다 — 실패 방향이 과차단(게이팅 회귀 금지)."""
    rows = scenario.handles["stores"].process.name_policy_rows(A3_ANIME)
    late = next(r for r in rows if r.name_key == LATE_ROSTER_DISPLAY_KO)
    assert late.reveal_start is None
    assert LATE_ROSTER_SURFACE in late.all_surfaces()
    # 같은 잡이 명령 소화(글로서리 교정)와 정책 강화 두 축을 모두 트리거로 남긴다.
    assert sorted(scenario.run("job5_policy_strengthening").full_sweep_reasons) == [
        "glossary_correction",
        "name_policy_change",
    ]


def test_late_roster_entry_masks_names_in_views_materialized_by_earlier_jobs(scenario) -> None:
    """정책 강화가 **이미 게시된 뷰**의 이름 누출을 마스킹으로 갱신한다(잡 경계 관통).

    "이름이 사라졌다"로는 부족하다 — 그 문장·필드가 통째로 폐기돼도 같은 관측이 나온다(요약 누출
    폐기가 설계된 경로다). 마스킹 토큰이 **늘었는지**까지 봐야 치환과 소실이 갈린다.
    """
    before = scenario.run("job3b_enrich_promote").views
    after = scenario.run("job5_policy_strengthening").views
    leaking = {m for m, view in before.items() if LATE_ROSTER_SURFACE in str(view.payload)}
    assert leaking == set(before)  # 대조군 — 강화 전에는 전 뷰가 그 이름을 노출한다
    for marker, view in after.items():
        rendered = str(view.payload)
        assert LATE_ROSTER_SURFACE not in rendered, marker
        # 드롭이 아니라 치환 — 그 뷰의 마스킹 토큰 수가 실제로 늘었다.
        assert rendered.count(MASK_TOKEN) > str(before[marker].payload).count(MASK_TOKEN), marker


def test_mixed_digest_pass_fulfills_the_healthy_command_and_keeps_the_failing_one(
    scenario,
) -> None:
    """한 소화 패스에 실패 1 + 성공 1이 들어와도 **실패한 명령만** 잔존한다(부분 실패 비차단).

    실패 명령이 `ORDER BY command_id`상 **앞**에 오므로, 실패 하나가 뒤 명령의 소화까지 끊어 먹는
    회귀(디스패치 루프의 `continue`가 `break`가 되는 부류)가 여기서 갈린다. 명령 1건짜리 축퇴 패스만
    있으면 두 구현이 등가라 판별력이 0이다.

    ⚠️ 여기서 발화하는 층은 **False 반환 경로**다 — `enrich_promote`의 설계 공백 예외는 조립 루트의
    비차단 래퍼가 먼저 False로 환산한다. 그 바깥의 `digest_commands` 예외 백스톱(소화기가 계약을 깨고
    예외를 관통시키는 경우)은 이 시퀀스가 도달하지 않으며 `test_increment.py`가 덮는다.
    """
    run = scenario.run("job5_policy_strengthening")
    failing = str(scenario.commands["enrich_promote"])
    healthy = str(scenario.commands["glossary_recorrect"])
    assert run.digested == (healthy,)
    rows = query(
        scenario.dsn,
        "SELECT command_id::text, fulfilled FROM review_command ORDER BY command_id",
    )
    assert dict(rows)[failing] is False
    assert dict(rows)[healthy] is True
    # 성공분이 실제로 렌더에 반영됐다(마킹만 하고 소화 내용이 유실되지 않았다).
    boundary = min(ONBOARDING_EPISODES)
    assert RECORRECTED_DISPLAY_KO in str(run.views[_key(boundary, "ko")].payload)


def test_policy_sweep_regenerates_stored_views_without_inventing_new_ones(scenario) -> None:
    """sweep 후보는 **이미 산출된 뷰**뿐 — 신규 뷰 산출은 요청 구간(base plan)의 몫이다."""
    before = scenario.run("job3b_enrich_promote").views
    run = scenario.run("job5_policy_strengthening")
    en_before = sum(1 for marker in before if marker[2] == "en")
    ko_before = len(before) - en_before
    assert run.traces[MATERIALIZE].planned == en_before  # sweep 모수 = 이미 산출된 원어 뷰
    assert run.traces[MATERIALIZE].ran == en_before
    assert run.traces[TRANSLATE].planned == ko_before  # 번역은 원천 지문 변화로 동반된다

    assert sorted(run.views) == sorted(before)


# ── 시퀀스 전체 위생 ──────────────────────────────────────────────────
def test_every_job_of_the_sequence_terminates_succeeded_in_live_postgres(scenario) -> None:
    """여섯 잡 전부 종단 succeeded — 작품당 활성 잡 1(부분 유니크) 아래 순차 제출이 막히지 않는다."""
    rows = query(
        scenario.dsn, "SELECT status, count(*) FROM pipeline_job GROUP BY status ORDER BY status"
    )
    assert rows == [("succeeded", len(scenario.runs))]
    assert all(run.exit.exit_code == 0 for run in scenario.runs.values())


def test_no_job_of_the_sequence_records_a_delta_axis_rematerialize_trigger(scenario) -> None:
    """이 시퀀스의 재물질화는 전부 비-delta 축이다 — delta 축(①단계 스탬프 산술)은 0회 발화한다.

    ①의 입력은 보강 delta append인데 두 promote 경로가 모두 스냅샷→블록 어휘 변환 규칙 부재로 끊긴다
    (자동 = `EnrichNode._auto_promote`, 수기 = `enrich_promote` 소화). 그래서 이 E2E가 잡 경계 너머로
    실측한 부분 재물질화는 delta 축 없는 성분 규칙뿐이다. 이 단정은 그 사실을 **명시적으로 고정**한다 —
    변환 규칙이 확정돼 delta 축이 살아나면 여기서 실패하며 E2E 확장을 요구한다(무증상 확장 금지).
    """
    for label, run in scenario.runs.items():
        assert run.ledger_changed == (), label


def test_no_job_of_the_sequence_is_fenced_healed_or_blocked(scenario) -> None:
    """잡 경계 위생 — 치유·fencing·차단 정지 0(앞 잡이 종단 상태로 정리됐다는 관측 증거).

    ⚠️ `DRIFT`는 일부러 뺐다 — 재물질화 정상 경로(입력 해시 변경)와 `exists`가 상시 False인 노드가
    같은 채널을 쓰므로 이 시퀀스에서 상시 발행된다(보고 사항: 정상 재실행과 진짜 드리프트를 가르는
    축이 없다). 여기서 0을 요구하면 그 보고 사항을 테스트가 은폐하게 된다.
    """
    for label, run in scenario.runs.items():
        assert run.sink.of_kind(MarkerKind.FENCING_ABORT) == [], label
        assert run.sink.of_kind(MarkerKind.STALE_HEAL) == [], label
        assert run.sink.of_kind(MarkerKind.BLOCKING_STOP) == [], label
        assert run.exit.healed_job_ids == [], label


def test_enrich_append_gap_demotes_candidates_without_unit_failure(scenario) -> None:
    """보강 append 공백은 예외 관통이 아니라 **강등**이다 — 후보 유실 0(라이브 영속 실측).

    스냅샷→블록 어휘 변환 규칙 부재(설계 공백)로 append는 여전히 실패하지만, 자동 승격이 후보를
    선영속한 뒤 시도하므로 실패는 pending_human 강등 + 경보 마커로 남는다. 종전엔 이 공백이 노드
    예외로 관통해 러너의 failed·isolated 영속을 실측하는 프로브였다 — 그 경로가 설계로 소멸했으므로
    이 테스트는 같은 지점에서 새 계약(무상태 증발 0·단위 실패 0)을 고정한다(러너의 예외 영속 계약
    자체는 결정적 스위트 test_runner가 덮는다).
    """
    run = scenario.run("job2_incremental")
    failed = [row for row in _unit_rows(scenario, run.exit.job_id, ENRICH) if row[1] == "failed"]
    assert failed == []
    assert run.sink.of_kind(MarkerKind.NODE_EXCEPTION) == []
    demotions = [
        m for m in run.sink.of_kind(MarkerKind.ISOLATION) if "pending_human 강등" in m.detail
    ]
    assert demotions  # 실패가 조용히 사라지지 않았다 — 사람 큐 도달의 관측 증거
    assert run.exit.status is JobStatus.SUCCEEDED  # 비차단(잡 차단 아님)


def test_process_substage_units_resume_by_completeness_not_by_row_presence(scenario) -> None:
    """process 서브스테이지는 완결도로 재개 판정한다 — 입력 불변 잡에서는 전량 스킵된다.

    잡④(신규 회차 0·명령 0)는 process 입력이 하나도 안 바뀐 잡이다. 여기서 재실행이 일어나면 매
    증분 잡이 임베딩·요약·글로서리를 다시 지출한다(LLM 재지출 0 규율 위반). 메타(교정 소화)·로스터
    유도 기록 서브스테이지 편입으로 단위는 6이다.
    """
    idle = scenario.run("job4_empty_increment").traces[PROCESS]
    assert idle.planned == 6
    assert idle.ran == 0
    assert idle.skipped == 6
    # 반대로 로스터가 확장된 잡⑤에서는 완결도가 깨져 재진입한다(정책·요약 축).
    assert scenario.run("job5_policy_strengthening").traces[PROCESS].ran > 0
