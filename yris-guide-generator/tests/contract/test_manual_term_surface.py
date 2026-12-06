"""비인물 수기 사전 계약 표면 — 등재·교정(0044·0045)과 그 역방향인 철회(0103).

표면은 **생산자 스토어 위에 선다**(`glossary_manual_term` = process 소유) — 여기 테스트는 그
위임이 실제로 서 있는지(픽스처 쌍둥이가 아닌지)와 계약이 고정한 거부 규칙(actor 필수·비공백)이
SQL 함수와 같은지를 본다. 라이브 왕복은 이 파일의 `-m pg` 절이 담당한다.

철회 쪽에서 보는 것은 표시가 **소비까지 닿는가**다. 사전은 비인물 KO 표기의 계층 최우선 채널이라
어떤 후속 판정으로도 밀려나지 않는다 — 화면에만 「철회됨」이 뜨고 맵이 그대로면, 물렀다고 믿는
표기가 다음 잡에서 그대로 나온다. 반대로 어드민 읽기 표면에서는 철회분이 보여야 한다(재등재가
곧 해제라 「무엇을 물렀나」가 그 화면의 판단 재료다).
"""

from __future__ import annotations

import os
import pathlib
from datetime import UTC, datetime

import pytest
from contracts import enums
from pipeline.store_bridge import ProcessTables

from tests.support.publish_fixtures import make_contract_store

_AT = datetime(2026, 7, 30, 12, 0, 0, tzinfo=UTC)
_LATER = datetime(2026, 7, 30, 18, 0, 0, tzinfo=UTC)
_ACTOR = "김검수"
_OTHER_ACTOR = "박검수"
_ANIME = 42


def _store(*, wired: bool = True):
    source = ProcessTables() if wired else None
    store, _jobs = make_contract_store(manual_term_source=source)
    return store, source


def test_register_manual_term_upserts_through_the_producer_store() -> None:
    """등재가 생산자 스토어에 그대로 저장된다 — 계약 표면이 자기 사본을 들지 않는다.

    사본을 들면 어드민이 본 등재와 파이프라인이 읽는 사전이 갈린다(표기 권위 2개).
    """
    store, source = _store()

    assert store.register_manual_term(_ANIME, "Grand Line", "위대한 항로", actor_name=_ACTOR, at=_AT)

    assert source.manual_terms(_ANIME) == {"grandline": "위대한 항로"}


def test_reregistering_the_same_surface_is_the_correction_path() -> None:
    # 교정 = 같은 표면 재등록(대상 존재 여부로 갈리는 표면 분기를 만들지 않는다 — 계약 ⑤).
    store, source = _store()
    store.register_manual_term(_ANIME, "Red Line", "레드라인", actor_name=_ACTOR, at=_AT)

    store.register_manual_term(_ANIME, "Red Line", "레드 라인", actor_name=_ACTOR, at=_AT)

    assert source.manual_terms(_ANIME) == {"redline": "레드 라인"}


@pytest.mark.parametrize(
    ("surface_en", "display_ko"),
    [("", "위대한 항로"), ("   ", "위대한 항로"), ("Grand Line", ""), ("Grand Line", "  ")],
    ids=["empty-surface", "blank-surface", "empty-display", "blank-display"],
)
def test_register_manual_term_rejects_empty_inputs(surface_en: str, display_ko: str) -> None:
    # 공백 등재는 "등재됐는데 아무것도 지정하지 않은" 행 — 계약 표면이 적재 시점에 거부한다(0045 동형).
    store, _source = _store()
    with pytest.raises(enums.ContractEnumError):
        store.register_manual_term(_ANIME, surface_en, display_ko, actor_name=_ACTOR, at=_AT)


def test_register_manual_term_requires_an_actor_for_audit() -> None:
    # 판정자 감사(쓰기 계약 공통) — SQL 함수도 같은 거부다.
    store, _source = _store()
    with pytest.raises(enums.ContractEnumError):
        store.register_manual_term(_ANIME, "Grand Line", "위대한 항로", actor_name=None, at=_AT)


def test_register_manual_term_refuses_when_the_backing_surface_is_unwired() -> None:
    # 미배선은 조용한 성공이 아니라 명시 거부다(등재가 어디에도 안 남는 경로 차단 — 미주입 관례).
    store, _source = _store(wired=False)
    with pytest.raises(enums.ContractEnumError):
        store.register_manual_term(_ANIME, "Grand Line", "위대한 항로", actor_name=_ACTOR, at=_AT)


# ── 철회 표시(0103) ───────────────────────────────────────────────────
def test_withdrawal_drops_the_entry_from_the_pipeline_map_while_the_row_stays() -> None:
    """소비 맵에서 빠지고 행은 남는다 — 표시만 하고 소비가 그대로면 철회는 화면 라벨일 뿐이다."""
    store, source = _store()
    store.register_manual_term(_ANIME, "Grand Line", "위대한 항로", actor_name=_ACTOR, at=_AT)

    assert store.withdraw_manual_term(_ANIME, "Grand Line", "오등재", actor_name=_ACTOR, at=_LATER)

    assert source.manual_terms(_ANIME) == {}
    assert [r.surface_key for r in source.manual_term_rows(_ANIME)] == ["grandline"]


def test_the_read_surface_shows_who_withdrew_the_entry_and_why() -> None:
    # 「누가 언제 왜 물렀나」가 없으면 재등재 판단의 감사가 서지 않는다(등록 철회와 같은 규율).
    store, _source = _store()
    store.register_manual_term(_ANIME, "Grand Line", "위대한 항로", actor_name=_ACTOR, at=_AT)
    store.withdraw_manual_term(_ANIME, "Grand Line", "오등재", actor_name=_OTHER_ACTOR, at=_LATER)

    row = store.glossary_manual_terms(_ANIME)[0]

    assert row.is_withdrawn
    assert (row.withdrawn_at, row.withdrawn_by, row.withdraw_reason) == (
        _LATER,
        _OTHER_ACTOR,
        "오등재",
    )
    assert row.display_ko == "위대한 항로"  # 등재 내용은 그대로 남는다(삭제가 아니라 표시).


def test_reregistering_a_withdrawn_surface_is_the_release_path() -> None:
    """재등재가 곧 철회 해제다 — 별도 해제 표면을 두면 「해제만 하고 표기는 옛것」 상태가 생긴다."""
    store, source = _store()
    store.register_manual_term(_ANIME, "Grand Line", "위대한 항로", actor_name=_ACTOR, at=_AT)
    store.withdraw_manual_term(_ANIME, "Grand Line", "오등재", actor_name=_ACTOR, at=_LATER)

    store.register_manual_term(_ANIME, "Grand Line", "그랜드 라인", actor_name=_ACTOR, at=_LATER)

    assert source.manual_terms(_ANIME) == {"grandline": "그랜드 라인"}
    row = store.glossary_manual_terms(_ANIME)[0]
    assert not row.is_withdrawn
    assert (row.withdrawn_at, row.withdrawn_by, row.withdraw_reason) == (None, None, None)


def test_withdrawal_targets_the_normalized_surface_not_the_raw_one() -> None:
    # 「Red Line」과 「Red-Line」은 같은 행이다 — 원 표면 대조면 어드민이 철회할 수 없는 등재가 생긴다.
    store, source = _store()
    store.register_manual_term(_ANIME, "Red Line", "레드라인", actor_name=_ACTOR, at=_AT)

    assert store.withdraw_manual_term(_ANIME, "Red-Line", actor_name=_ACTOR, at=_LATER)

    assert source.manual_terms(_ANIME) == {}


def test_withdrawing_twice_is_a_success_that_keeps_the_first_stamp() -> None:
    """반환은 「이 등재가 철회 상태인가」다 — 재시도를 오류로 돌리면 정합 재수행이 매번 실패한다."""
    store, _source = _store()
    store.register_manual_term(_ANIME, "Grand Line", "위대한 항로", actor_name=_ACTOR, at=_AT)
    store.withdraw_manual_term(_ANIME, "Grand Line", "오등재", actor_name=_ACTOR, at=_AT)

    assert store.withdraw_manual_term(
        _ANIME, "Grand Line", "다시 물러본다", actor_name=_OTHER_ACTOR, at=_LATER
    )

    row = store.glossary_manual_terms(_ANIME)[0]
    assert (row.withdrawn_at, row.withdrawn_by, row.withdraw_reason) == (_AT, _ACTOR, "오등재")


def test_withdrawing_a_surface_that_was_never_registered_is_refused() -> None:
    # 위장 성공 금지 — 오타로 친 표면에도 성공을 돌려주면 어드민은 물러졌다고 믿는다.
    store, _source = _store()
    with pytest.raises(enums.ContractEnumError):
        store.withdraw_manual_term(_ANIME, "Grand Line", actor_name=_ACTOR, at=_AT)


def test_withdraw_manual_term_requires_an_actor_for_audit() -> None:
    # 철회자 감사(쓰기 계약 공통) — SQL 함수도 같은 거부다.
    store, _source = _store()
    store.register_manual_term(_ANIME, "Grand Line", "위대한 항로", actor_name=_ACTOR, at=_AT)
    with pytest.raises(enums.ContractEnumError):
        store.withdraw_manual_term(_ANIME, "Grand Line", actor_name=None, at=_AT)


@pytest.mark.parametrize("surface_en", ["", "   "], ids=["empty-surface", "blank-surface"])
def test_withdraw_manual_term_rejects_an_empty_surface(surface_en: str) -> None:
    # 빈 표면은 어떤 등재도 지목하지 못한다 — 「대상 없음」이 아니라 입력 위반으로 거른다.
    store, _source = _store()
    with pytest.raises(enums.ContractEnumError):
        store.withdraw_manual_term(_ANIME, surface_en, actor_name=_ACTOR, at=_AT)


def test_withdraw_manual_term_refuses_when_the_backing_surface_is_unwired() -> None:
    # 미배선 철회가 성공을 돌려주면 어드민은 아무 데도 안 남은 표시를 남았다고 믿는다.
    store, _source = _store(wired=False)
    with pytest.raises(enums.ContractEnumError):
        store.withdraw_manual_term(_ANIME, "Grand Line", actor_name=_ACTOR, at=_AT)


# ── `-m pg` 라이브 왕복(DSN 미설정 시 skip) ────────────────────────────
_DSN = os.environ.get("YRIS_TEST_PG_DSN")
_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"


@pytest.fixture
def pg_conn():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    from tests.support.pg_fixtures import DROP_TABLES, MIGRATION_FILES

    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as cur:
        cur.execute("DROP SCHEMA IF EXISTS contract CASCADE;")
        cur.execute("DROP ROLE IF EXISTS yris_admin_api_probe;")
        cur.execute(f"DROP TABLE IF EXISTS {', '.join(DROP_TABLES)} CASCADE;")
        for name in MIGRATION_FILES:
            cur.execute((_MIGRATIONS / name).read_text(encoding="utf-8"))
    yield conn
    conn.close()


@pytest.mark.pg
def test_contract_function_registers_and_corrects_in_one_surface(pg_conn) -> None:
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_manual_term(%s, %s, %s, %s)",
            (_ANIME, " Grand Line ", " 그랜드 라인 ", _ACTOR),
        )
        cur.execute(
            "SELECT contract.register_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Grand-Line", "위대한 항로", _ACTOR),  # 분리자 변형 = 같은 등재의 교정
        )
        cur.execute(
            "SELECT surface_en, surface_key, display_ko, actor_name,"
            " (updated_at >= created_at) AS touched"
            " FROM glossary_manual_term WHERE anime_id = %s",
            (_ANIME,),
        )
        rows = cur.fetchall()
    assert rows == [("Grand-Line", "grandline", "위대한 항로", _ACTOR, True)]  # 1행(수렴) + 공백 절단


@pytest.mark.pg
def test_generated_surface_key_matches_the_python_normalization(pg_conn) -> None:
    """생성 열과 파이썬 정규화가 같은 키를 낸다 — 갈리면 등재를 조회로 찾지 못한다(무증상 무효).

    PG 쪽이 유일성 축이고 파이썬 쪽이 조회 축이라, 이 정합이 사전 채널의 성립 조건이다.
    """
    from pipeline.process.glossary import normalize_surface_key

    surfaces = ["Grand Line", "Red-Line", "Mt. Corvo", "Sh·ells", "D'Artagnan", "ONE  PIECE"]
    with pg_conn.cursor() as cur:
        for ordinal, surface in enumerate(surfaces):
            cur.execute(
                "SELECT contract.register_manual_term(%s, %s, %s, %s)",
                (_ANIME + ordinal, surface, "표기", _ACTOR),
            )
        cur.execute(
            "SELECT surface_en, surface_key FROM glossary_manual_term ORDER BY anime_id"
        )
        rows = cur.fetchall()
    assert [(s, normalize_surface_key(s)) for s in surfaces] == list(rows)


@pytest.mark.pg
@pytest.mark.parametrize(
    ("surface_en", "display_ko", "actor_name"),
    [("Grand Line", "위대한 항로", None), ("  ", "위대한 항로", _ACTOR), ("Grand Line", " ", _ACTOR)],
    ids=["no-actor", "blank-surface", "blank-display"],
)
def test_contract_function_rejects_contract_violations_at_sql(
    pg_conn, surface_en: str, display_ko: str, actor_name: str | None
) -> None:
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        cur.execute(
            "SELECT contract.register_manual_term(%s, %s, %s, %s)",
            (_ANIME, surface_en, display_ko, actor_name),
        )


@pytest.mark.pg
def test_manual_term_table_rejects_a_surface_that_normalizes_to_nothing(pg_conn) -> None:
    # 정규화 결과가 빈 문자열인 표면(구두점·분리자뿐)은 어떤 표면과도 대조되지 않는 유령 행이다.
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.CheckViolation):
        cur.execute(
            "INSERT INTO glossary_manual_term (anime_id, surface_en, display_ko)"
            " VALUES (%s, %s, %s)",
            (_ANIME, "· - .", "무의미"),
        )


@pytest.mark.pg
def test_glossary_entry_accepts_the_two_new_match_stages(pg_conn) -> None:
    """match_stage CHECK 개정이 실제 적용된다 — 코드가 쓰는 값을 DB가 거부하면 산출이 통째로 실패한다."""
    with pg_conn.cursor() as cur:
        for ordinal, stage in enumerate(("semantic", "manual-dict")):
            cur.execute(
                "INSERT INTO glossary_entry (anime_id, entity_id, surface_en, display_ko,"
                " is_person, provenance, match_stage, exposure_count)"
                " VALUES (%s,%s,%s,%s,%s,%s,%s,%s)",
                (_ANIME, f"a:t{ordinal}", "Devil Fruit", "악마의 열매", False,
                 "llm-generated" if stage == "semantic" else "exact-match", stage, 1),
            )
        cur.execute(
            "SELECT match_stage FROM glossary_entry WHERE anime_id = %s ORDER BY entity_id",
            (_ANIME,),
        )
        assert [r[0] for r in cur.fetchall()] == ["semantic", "manual-dict"]


@pytest.mark.pg
def test_admin_role_executes_the_registration_without_raw_grant(pg_conn) -> None:
    """SECURITY DEFINER — admin 롤이 raw 테이블 GRANT 없이 계약 함수로 등재한다(anti-corruption)."""
    with pg_conn.cursor() as cur:
        cur.execute("CREATE ROLE yris_admin_api_probe;")
        cur.execute("GRANT USAGE ON SCHEMA contract TO yris_admin_api_probe;")
        cur.execute(
            "GRANT EXECUTE ON FUNCTION"
            " contract.register_manual_term(BIGINT, TEXT, TEXT, TEXT) TO yris_admin_api_probe;"
        )
        cur.execute("SET ROLE yris_admin_api_probe;")
        cur.execute(
            "SELECT contract.register_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Grand Line", "위대한 항로", _ACTOR),
        )
        assert cur.fetchone()[0] is True
        with pytest.raises(Exception, match="permission denied"):
            cur.execute("SELECT 1 FROM glossary_manual_term;")
        cur.execute("RESET ROLE;")


@pytest.mark.pg
def test_sql_withdrawal_stamps_the_row_instead_of_deleting_it(pg_conn) -> None:
    """행은 남고 스탬프만 붙는다 — 지우면 등재 이력이 사라지고 재등재가 최초 등재와 구분되지 않는다."""
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Grand Line", "위대한 항로", _ACTOR),
        )
        cur.execute(
            "SELECT contract.withdraw_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Grand Line", "박검수", "오등재"),
        )
        assert cur.fetchone()[0] is True
        cur.execute(
            "SELECT display_ko, is_withdrawn, withdrawn_by, withdraw_reason,"
            " (withdrawn_at IS NOT NULL) AS stamped"
            " FROM contract.v_glossary_manual_term WHERE anime_id = %s",
            (_ANIME,),
        )
        assert cur.fetchall() == [("위대한 항로", True, "박검수", "오등재", True)]


@pytest.mark.pg
def test_sql_withdrawal_takes_the_entry_out_of_the_pipeline_map(pg_conn) -> None:
    """소비 조회가 철회분을 뺀다 — 사전은 계층 최우선이라 남으면 어떤 후속 판정으로도 안 밀린다."""
    from pipeline.process.store_pg import PostgresProcessTables
    from pipeline.store_pg_base import PgDatabase

    with pg_conn.cursor() as cur:
        for surface, display in (("Grand Line", "위대한 항로"), ("Red Line", "레드라인")):
            cur.execute(
                "SELECT contract.register_manual_term(%s, %s, %s, %s)",
                (_ANIME, surface, display, _ACTOR),
            )
        cur.execute(
            "SELECT contract.withdraw_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Grand Line", _ACTOR, None),
        )

    database = PgDatabase(dsn=_DSN)
    try:
        tables = PostgresProcessTables(database)
        assert tables.manual_terms(_ANIME) == {"redline": "레드라인"}
        assert [r.surface_key for r in tables.manual_term_rows(_ANIME)] == ["grandline", "redline"]
    finally:
        database.close()


@pytest.mark.pg
def test_sql_reregistration_clears_the_withdrawal(pg_conn) -> None:
    # 재등재가 곧 해제다(별도 복원 표면 없음) — 스탬프 3열이 함께 비워져야 산출 불리언이 풀린다.
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Grand Line", "위대한 항로", _ACTOR),
        )
        cur.execute(
            "SELECT contract.withdraw_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Grand Line", _ACTOR, "오등재"),
        )
        cur.execute(
            "SELECT contract.register_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Grand Line", "그랜드 라인", _ACTOR),
        )
        cur.execute(
            "SELECT display_ko, is_withdrawn, withdrawn_at, withdrawn_by, withdraw_reason"
            " FROM contract.v_glossary_manual_term WHERE anime_id = %s",
            (_ANIME,),
        )
        assert cur.fetchall() == [("그랜드 라인", False, None, None, None)]


@pytest.mark.pg
def test_sql_withdrawal_matches_the_registration_through_the_normalized_surface(pg_conn) -> None:
    """대조 축이 생성 열과 갈리면 등재는 서 있는데 철회가 「그런 등재가 없다」고 답한다."""
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Red Line", "레드라인", _ACTOR),
        )
        cur.execute(
            "SELECT contract.withdraw_manual_term(%s, %s, %s)",
            (_ANIME, " Red-Line ", _ACTOR),
        )
        assert cur.fetchone()[0] is True


@pytest.mark.pg
def test_sql_withdrawal_is_idempotent_and_keeps_the_first_stamp(pg_conn) -> None:
    # 최초 철회자·시각이 감사의 값이다 — 두 번째 호출이 그것을 덮으면 누가 처음 물렀는지가 사라진다.
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Grand Line", "위대한 항로", _ACTOR),
        )
        cur.execute(
            "SELECT contract.withdraw_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Grand Line", _ACTOR, "오등재"),
        )
        cur.execute("SELECT withdrawn_at FROM glossary_manual_term WHERE anime_id = %s", (_ANIME,))
        first_stamp = cur.fetchone()[0]
        cur.execute(
            "SELECT contract.withdraw_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Grand Line", "박검수", "다시"),
        )
        assert cur.fetchone()[0] is True
        cur.execute(
            "SELECT withdrawn_at, withdrawn_by, withdraw_reason FROM glossary_manual_term"
            " WHERE anime_id = %s",
            (_ANIME,),
        )
        assert cur.fetchall() == [(first_stamp, _ACTOR, "오등재")]


@pytest.mark.pg
@pytest.mark.parametrize(
    ("surface_en", "actor_name"),
    [("Grand Line", None), ("Grand Line", "  "), ("  ", _ACTOR), ("Never Registered", _ACTOR)],
    ids=["no-actor", "blank-actor", "blank-surface", "unregistered-surface"],
)
def test_sql_withdrawal_rejects_the_same_violations_as_python(
    pg_conn, surface_en: str, actor_name: str | None
) -> None:
    psycopg = pytest.importorskip("psycopg")
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Grand Line", "위대한 항로", _ACTOR),
        )
    with pg_conn.cursor() as cur, pytest.raises(psycopg.errors.RaiseException):
        cur.execute(
            "SELECT contract.withdraw_manual_term(%s, %s, %s)",
            (_ANIME, surface_en, actor_name),
        )


@pytest.mark.pg
def test_admin_role_executes_the_withdrawal_without_raw_grant(pg_conn) -> None:
    """SECURITY DEFINER — admin 롤이 raw 테이블 GRANT 없이 계약 함수로 철회한다(anti-corruption)."""
    with pg_conn.cursor() as cur:
        cur.execute(
            "SELECT contract.register_manual_term(%s, %s, %s, %s)",
            (_ANIME, "Grand Line", "위대한 항로", _ACTOR),
        )
        cur.execute("CREATE ROLE yris_admin_api_probe;")
        cur.execute("GRANT USAGE ON SCHEMA contract TO yris_admin_api_probe;")
        cur.execute(
            "GRANT EXECUTE ON FUNCTION"
            " contract.withdraw_manual_term(BIGINT, TEXT, TEXT, TEXT) TO yris_admin_api_probe;"
        )
        cur.execute("SET ROLE yris_admin_api_probe;")
        cur.execute(
            "SELECT contract.withdraw_manual_term(%s, %s, %s)",
            (_ANIME, "Grand Line", _ACTOR),
        )
        assert cur.fetchone()[0] is True
        cur.execute("RESET ROLE;")
