"""계약 뷰 권한 완결성 — 어드민 롤이 읽지 못하는 표면이 남지 않는지.

계약 스키마의 일괄 부여는 그 시점에 있던 객체에만 걸리고 이후 신설분에 소급되지 않는다
(기본 권한 설정도 두지 않는다). DROP 후 재창조도 부여를 함께 잃는다. 그래서 뷰를 세우는
마이그레이션은 자기 부여를 스스로 달아야 하는데, 빠뜨려도 결정적 테스트는 롤 없이 도는
자리라 전량 초록이고 실 배포에서만 그 화면이 빈다 — 그 자리를 문면으로 막는다.
"""

from __future__ import annotations

import pathlib
import re

_MIGRATIONS = sorted(
    (pathlib.Path(__file__).resolve().parents[2] / "migrations").glob("[0-9][0-9][0-9][0-9]_*.sql")
)

# 계약 스키마 일괄 부여가 선 마이그레이션 — 이 번호까지 살아 있던 뷰는 그 부여가 덮는다.
_BLANKET_GRANT_MIGRATION = 23

_CREATE = re.compile(r"CREATE\s+(?:OR\s+REPLACE\s+)?VIEW\s+contract\.(\w+)", re.IGNORECASE)
_DROP = re.compile(r"DROP\s+VIEW\s+(?:IF\s+EXISTS\s+)?contract\.(\w+)", re.IGNORECASE)
_GRANT = re.compile(r"GRANT\s+SELECT\s+ON\s+contract\.(\w+)", re.IGNORECASE)


def _strip_comments(sql: str) -> str:
    return "\n".join(line for line in sql.splitlines() if not line.lstrip().startswith("--"))


def _replay() -> tuple[dict[str, int], dict[str, int]]:
    """마이그레이션을 순서대로 재생해 (살아있는 뷰 → 부여를 잃은 시점, 뷰 → 마지막 명시 부여)."""
    needs_grant_since: dict[str, int] = {}
    granted_at: dict[str, int] = {}
    alive: set[str] = set()

    for path in _MIGRATIONS:
        number = int(path.name[:4])
        body = _strip_comments(path.read_text(encoding="utf-8"))
        # 파일 안에서도 등장 순서를 지킨다 — 같은 파일이 DROP 후 재창조하는 형태가 흔하다.
        for match in re.finditer(
            r"CREATE\s+(?:OR\s+REPLACE\s+)?VIEW\s+contract\.\w+|DROP\s+VIEW\s+(?:IF\s+EXISTS\s+)?contract\.\w+",
            body,
            re.IGNORECASE,
        ):
            statement = match.group(0)
            if dropped := _DROP.match(statement):
                alive.discard(dropped.group(1))
            elif created := _CREATE.match(statement):
                name = created.group(1)
                if name not in alive:  # 신설 또는 DROP 뒤 재창조 — 부여가 없는 상태다.
                    needs_grant_since[name] = number
                    alive.add(name)
        for grant in _GRANT.finditer(body):
            granted_at[grant.group(1)] = number

    return {name: needs_grant_since[name] for name in alive}, granted_at


def test_every_contract_view_is_readable_by_the_admin_role() -> None:
    living, granted_at = _replay()
    ungranted = sorted(
        name
        for name, since in living.items()
        if since > _BLANKET_GRANT_MIGRATION and granted_at.get(name, -1) < since
    )
    assert ungranted == [], f"계약 뷰에 SELECT 부여가 없다(어드민 롤에서 권한 오류): {ungranted}"


def test_the_replay_sees_the_expected_contract_view_surface() -> None:
    """재생 자체가 망가지면 위 검사가 조용히 빈 집합을 통과한다 — 표면 규모를 함께 못 박는다."""
    living, _ = _replay()
    # 0201 사실 필드 규칙 뷰 · 0203 사실 목록 뷰 4종 · 0207 줄거리 원천 뷰 · 0211 공개 회차 뷰 3종 ·
    # 0215 등장인물 뷰 2종 가산
    assert len(living) == 39


_GRANT_ANY = re.compile(r"GRANT\s+(?:SELECT|EXECUTE)\s+ON\s+(?:FUNCTION\s+)?contract\.", re.IGNORECASE)
_GRANT_EXECUTE = re.compile(r"GRANT\s+EXECUTE\s+ON\s+FUNCTION\s+contract\.(\w+)", re.IGNORECASE)
_CREATE_FN = re.compile(r"CREATE\s+(?:OR\s+REPLACE\s+)?FUNCTION\s+contract\.(\w+)", re.IGNORECASE)
_DROP_FN = re.compile(r"DROP\s+FUNCTION\s+(?:IF\s+EXISTS\s+)?contract\.(\w+)", re.IGNORECASE)


def _guard_depth_at(body: str, index: int) -> int:
    """그 지점이 `DO $$ ... END $$;` 블록 안인가 — 롤 존재 가드 안쪽인지의 판정."""
    before = body[:index]
    return before.count("DO $$") - before.count("END $$")


def test_no_grant_sits_outside_the_role_existence_guard() -> None:
    """가드 밖 부여는 롤 없는 클러스터에서 예외를 내고, 적용기가 순차라 뒤 연번이 통째로 안 붙는다."""
    stray: list[str] = []
    for path in _MIGRATIONS:
        body = _strip_comments(path.read_text(encoding="utf-8"))
        stray += [
            f"{path.name}:{body[: m.start()].count(chr(10)) + 1}"
            for m in _GRANT_ANY.finditer(body)
            if _guard_depth_at(body, m.start()) <= 0
        ]
    assert stray == [], f"롤 존재 가드 밖 부여: {stray}"


def _replay_functions() -> tuple[dict[str, int], dict[str, int]]:
    """살아 있는 계약 함수 → 부여를 잃은 시점 · 함수 → 마지막 명시 실행 부여."""
    needs: dict[str, int] = {}
    granted: dict[str, int] = {}
    alive: set[str] = set()
    for path in _MIGRATIONS:
        number = int(path.name[:4])
        body = _strip_comments(path.read_text(encoding="utf-8"))
        for match in re.finditer(
            r"CREATE\s+(?:OR\s+REPLACE\s+)?FUNCTION\s+contract\.\w+"
            r"|DROP\s+FUNCTION\s+(?:IF\s+EXISTS\s+)?contract\.\w+",
            body,
            re.IGNORECASE,
        ):
            statement = match.group(0)
            if dropped := _DROP_FN.match(statement):
                alive.discard(dropped.group(1))
            elif created := _CREATE_FN.match(statement):
                name = created.group(1)
                if name not in alive:  # 신설 또는 DROP 뒤 재생성 — 부여가 없는 상태다.
                    needs[name] = number
                    alive.add(name)
        for grant in _GRANT_EXECUTE.finditer(body):
            granted[grant.group(1)] = number
    return {name: needs[name] for name in alive}, granted


def test_every_contract_function_is_executable_by_the_admin_role() -> None:
    """부여가 없으면 어드민이 그 쓰기 계약을 호출하지 못한다 — 테스트는 롤 없이 도니 초록이다."""
    living, granted = _replay_functions()
    ungranted = sorted(
        name
        for name, since in living.items()
        if since > _BLANKET_GRANT_MIGRATION and granted.get(name, -1) < since
    )
    assert ungranted == [], f"계약 함수에 EXECUTE 부여가 없다: {ungranted}"


def test_the_function_replay_sees_the_expected_write_surface() -> None:
    """재생이 망가지면 위 검사가 조용히 빈 집합을 통과한다 — 표면 규모를 함께 못박는다."""
    living, _ = _replay_functions()
    assert len(living) == 20  # 0211 공개 회차 미리보기·저장·자동값 되돌리기 가산


# ── 계약 함수 PUBLIC 실행 회수(SPEC-FDH-112-read-view §3.3 · 케이스 33, FDH-254) ──────────────
# `contract` USAGE를 가진 읽기 전용 계정(`chatbot_api`)이 생기면서, PUBLIC 실행이 남은 계약 함수는
# 그 계정이 부를 수 있는 쓰기 통로가 된다(SECURITY DEFINER라 원천 권한 없이도 쓴다). PG는 새 함수에
# PUBLIC 실행을 기본으로 주므로, 함수를 만드는 파일이 회수 문장을 빠뜨려도 결정적 테스트는 롤 없이
# 도는 자리라 전량 초록이다 — 그 자리를 문면 재생으로 막는다. 회수 문장은 §3.3의 두 형태만 읽는다.
_PUBLIC_EXECUTE_EVENT = re.compile(
    r"CREATE\s+(?:OR\s+REPLACE\s+)?FUNCTION\s+contract\.(?P<created>\w+)"
    r"|DROP\s+FUNCTION\s+(?:IF\s+EXISTS\s+)?contract\.(?P<dropped>\w+)"
    r"|REVOKE\s+EXECUTE\s+ON\s+ALL\s+FUNCTIONS\s+IN\s+SCHEMA\s+contract\s+FROM\s+PUBLIC\s*;(?P<every>)"
    r"|REVOKE\s+EXECUTE\s+ON\s+FUNCTION\s+contract\.(?P<revoked>\w+)\s*\([^)]*\)\s+FROM\s+PUBLIC\s*;",
    re.IGNORECASE,
)


_OWN_REVOKE = re.compile(
    r"REVOKE\s+EXECUTE\s+ON\s+FUNCTION\s+contract\.\w+\s*\([^)]*\)\s+FROM\s+PUBLIC\s*;", re.IGNORECASE
)


def _migration_bodies() -> list[tuple[str, str]]:
    return [(path.name, _strip_comments(path.read_text(encoding="utf-8"))) for path in _MIGRATIONS]


def _public_execute_left(bodies: list[tuple[str, str]]) -> dict[str, str]:
    """(파일명, 주석 제거 본문)을 순서대로 재생 → PUBLIC 실행이 남은 계약 함수 → 그것을 만든 파일.

    함수를 만드는 문장(`CREATE [OR REPLACE] FUNCTION`)은 그 함수를 「회수 필요」로 되돌린다. 같은
    시그니처의 교체는 권한을 보존하지만, 이름 단위 재생은 시그니처가 다른 교체(새 오버로드 = 새 함수
    객체 = PUBLIC 실행)와 구분하지 못하므로 둘 다 회수 문장을 요구한다 — 회수는 몇 번이고 멱등이다.
    파일 안에서도 등장 순서를 지킨다(회수 뒤에 만든 함수는 그 회수가 덮지 않는다).
    """
    pending: dict[str, str] = {}
    for name, body in bodies:
        for match in _PUBLIC_EXECUTE_EVENT.finditer(body):
            if created := match.group("created"):
                pending[created] = name
            elif dropped := match.group("dropped"):
                pending.pop(dropped, None)
            elif match.group("every") is not None:
                pending.clear()  # 그 시점에 살아 있는 계약 함수 전부
            elif revoked := match.group("revoked"):
                pending.pop(revoked, None)
    return pending


_PROBE_FUNCTION = (
    "CREATE OR REPLACE FUNCTION contract.fdh254_probe(target BIGINT)\n"
    "RETURNS BIGINT\nLANGUAGE plpgsql\nSECURITY DEFINER\n"
    "SET search_path = public, contract, pg_temp\nAS $$ BEGIN RETURN target; END; $$;\n"
)


def test_every_living_contract_function_has_public_execute_revoked() -> None:
    """케이스 33 ① — 마이그레이션 전부 재생: 살아 있는 함수마다 만든 파일 이후 §3.3 회수가 있다."""
    left = _public_execute_left(_migration_bodies())
    assert left == {}, f"PUBLIC 실행이 남은 계약 함수(만든 파일 이후 §3.3 회수 문장 없음): {left}"


def test_a_contract_function_added_without_a_revoke_fails_by_name() -> None:
    """케이스 33 ② — 회수 문장 없이 계약 함수를 만드는 본문을 더하면 그 함수 이름으로 실패한다."""
    left = _public_execute_left([*_migration_bodies(), ("9999_probe.sql", _PROBE_FUNCTION)])
    assert left == {"fdh254_probe": "9999_probe.sql"}


def test_a_contract_function_added_with_its_own_revoke_passes() -> None:
    """케이스 33 ② 대조 — §3.3 함수별 회수 문장을 두면 통과한다(다른 함수의 회수로는 안 된다)."""
    own = _PROBE_FUNCTION + "REVOKE EXECUTE ON FUNCTION contract.fdh254_probe(BIGINT) FROM PUBLIC;\n"
    other = _PROBE_FUNCTION + "REVOKE EXECUTE ON FUNCTION contract.promote_views(JSONB) FROM PUBLIC;\n"
    assert _public_execute_left([*_migration_bodies(), ("9999_probe.sql", own)]) == {}
    assert _public_execute_left([*_migration_bodies(), ("9999_probe.sql", other)]) == {
        "fdh254_probe": "9999_probe.sql"
    }


def test_a_revoke_before_the_function_is_created_does_not_cover_it() -> None:
    """케이스 33 ② 대조 — 회수가 만들기보다 앞서면 덮지 못한다(적용 시점의 함수만 대상이다)."""
    early = "REVOKE EXECUTE ON ALL FUNCTIONS IN SCHEMA contract FROM PUBLIC;\n" + _PROBE_FUNCTION
    assert _public_execute_left([*_migration_bodies(), ("9999_probe.sql", early)]) == {
        "fdh254_probe": "9999_probe.sql"
    }


def test_the_public_execute_replay_bites_without_the_blanket_revoke() -> None:
    """재생이 망가지면 위 검사가 조용히 빈 집합을 통과한다 — 0184를 빼면 살아 있는 함수 전부가 걸린다.

    0184 뒤에 함수를 다시 만든 파일은 자기 회수 문장을 두므로, 그 문장까지 빼야 전부가 걸린다.
    """
    without = [
        (name, _OWN_REVOKE.sub("", body))
        for name, body in _migration_bodies()
        if not name.startswith("0184_")
    ]
    living, _ = _replay_functions()
    assert set(_public_execute_left(without)) == set(living)


def test_the_pg_fixture_list_covers_every_contract_touching_migration() -> None:
    """계약 객체를 만드는 마이그레이션이 픽스처 목록에서 빠지면 실 PG 테스트가 옛 표면을 본다.

    실측 — 새 연번 둘이 목록에 없어, 등록 계약을 개정했는데 라이브 스위트는 옛 함수로 돌아
    「거부해야 할 값이 거부되지 않는다」를 냈다. 목록이 손으로 관리되는 자리라 여기서 못박는다.
    """
    from tests.support.pg_fixtures import MIGRATION_FILES

    touches = re.compile(
        r"(CREATE|DROP)\s+(OR\s+REPLACE\s+)?(VIEW|FUNCTION)\s+(IF\s+EXISTS\s+)?contract\.",
        re.IGNORECASE,
    )
    listed = set(MIGRATION_FILES)
    missing = sorted(
        path.name
        for path in _MIGRATIONS
        if path.name not in listed and touches.search(_strip_comments(path.read_text("utf-8")))
    )
    assert missing == [], f"픽스처 목록에 없는 계약 마이그레이션: {missing}"
