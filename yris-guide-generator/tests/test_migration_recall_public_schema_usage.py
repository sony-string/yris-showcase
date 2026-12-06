"""챗봇 계정 `public` USAGE DDL(0194) 정적 단정 — FDH-254 · yris-chatbot-api#10.

운영 `public`은 RDS 마스터 소유에 PUBLIC USAGE가 없어 챗봇의 `::vector`가 42704로 실패했다. 0194는
`chatbot_api`에 그 USAGE 하나만 준다. 실 PG 동작(운영 ACL 재현·마스터 단계 유무·재적용)은
`tests/contract/test_pg_recall_public_schema_usage.py`(`-m pg`)가 본다. 여기서는 PR CI(DB 없음)에서
문면으로 지킬 수 있는 것만 묶는다.
"""

from __future__ import annotations

import re
from pathlib import Path

_ROOT = Path(__file__).resolve().parents[1]
_NAME = "0194_publish_recall_public_schema_usage.sql"


def _flat(name: str) -> str:
    raw = (_ROOT / "migrations" / name).read_text(encoding="utf-8")
    return re.sub(r"\s+", " ", re.sub(r"--[^\n]*", "", raw)).strip()  # 주석 제거 + 줄바꿈 접기


_FLAT = _flat(_NAME)
# 메시지 문자열 안의 SQL(마스터 단계 안내)을 문장으로 세지 않도록 리터럴을 비운 판.
_CODE = re.sub(r"'[^']*'", "''", _FLAT)
_GUARD = re.compile(
    r"DO \$\$ BEGIN IF EXISTS \(SELECT FROM pg_roles WHERE rolname = 'chatbot_api'\) THEN"
    r"(?P<grant>.*?) ELSE (?P<skip>.*?) END IF; END \$\$;"
)


def test_public_usage_is_only_the_guarded_block() -> None:
    """파일 전체가 role 존재 가드 블록 하나다 — 객체 정의·회수·기본 권한 설정이 없다."""
    assert _GUARD.fullmatch(_FLAT) is not None
    assert re.search(r"\b(CREATE|DROP|REVOKE|ALTER)\b", _CODE) is None


def test_public_usage_grants_only_schema_usage_to_the_chatbot_role() -> None:
    """부여는 `public` USAGE 하나, 받는 쪽은 `chatbot_api`뿐 — 테이블 SELECT·grant option·CREATE 0(SD-22)."""
    grants = re.findall(r"GRANT\s+(.+?)\s+TO\s+(\w+)\s*;", _CODE)
    assert grants == [("USAGE ON SCHEMA public", "chatbot_api")]
    assert "WITH GRANT OPTION" not in _CODE
    assert re.search(r"\bON\s+(ALL\s+TABLES|TABLE)\b", _CODE) is None


def test_public_usage_rechecks_the_privilege_and_warns_without_raising() -> None:
    """grant option 없는 적용 계정의 GRANT는 WARNING만 내고 지나간다 — 부여 뒤 다시 묻고 WARNING을 남긴다.

    예외는 내지 않는다(실패한 마이그레이션은 모든 파이프라인 잡의 기동을 막는다).
    """
    guard = _GUARD.search(_FLAT)
    assert guard is not None
    grant = guard.group("grant")
    recheck = "IF NOT has_schema_privilege('chatbot_api', 'public', 'USAGE') THEN RAISE WARNING '0194:"
    assert recheck in grant
    assert grant.index("GRANT USAGE ON SCHEMA public") < grant.index(recheck)
    assert "WITH GRANT OPTION" in grant  # 경고문이 빠진 마스터 단계를 그 문장으로 짚는다
    assert "RAISE EXCEPTION" not in _FLAT


def test_public_usage_skips_with_its_own_notice_when_the_role_is_missing() -> None:
    """계정이 없으면 부여만 건너뛰고 0194 이름으로 NOTICE를 낸다(0185와 같은 갈래)."""
    guard = _GUARD.search(_FLAT)
    assert guard is not None
    assert "RAISE NOTICE '0194: role chatbot_api" in guard.group("skip")
    assert re.search(r"GRANT\s+\S+\s+ON\s", guard.group("skip")) is None


def test_public_usage_migration_is_registered_in_the_ownership_table() -> None:
    readme = (_ROOT / "migrations" / "README.md").read_text(encoding="utf-8")
    assert f"`{_NAME}`" in readme
