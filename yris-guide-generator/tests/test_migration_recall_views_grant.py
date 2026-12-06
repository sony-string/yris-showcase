"""챗봇 근거 뷰 부여 재실행 DDL(0185) 정적 단정 — FDH-254.

0184가 운영에서 `chatbot_api` 생성 전에 적용돼 role 조건부 부여를 건너뛰었다. 0185는 그 부여 블록만
다시 낸다. 실 PG 동작(계정 없음·늦은 계정 생성·재적용)은 `tests/contract/test_pg_recall_views_grant.py`
(`-m pg`)가 본다. 여기서는 PR CI(DB 없음)에서 문면으로 지킬 수 있는 것만 묶는다.
"""

from __future__ import annotations

import re
from pathlib import Path

_MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"


def _flat(name: str) -> str:
    raw = (_MIGRATIONS / name).read_text(encoding="utf-8")
    return re.sub(r"\s+", " ", re.sub(r"--[^\n]*", "", raw)).strip()  # 주석 제거 + 줄바꿈 접기


_FLAT = _flat("0185_publish_contract_recall_views_grant.sql")
_GUARD = re.compile(
    r"DO \$\$ BEGIN IF EXISTS \(SELECT FROM pg_roles WHERE rolname = 'chatbot_api'\) THEN"
    r"(?P<grant>.*?) ELSE (?P<skip>.*?) END IF; END \$\$;"
)


def test_regrant_branch_is_the_0184_grant_branch_verbatim() -> None:
    """0184에서 건너뛴 부여를 그대로 다시 낸다 — 부여 갈래가 0184와 한 글자도 다르지 않다."""
    original = _GUARD.search(_flat("0184_publish_contract_recall_views.sql"))
    regrant = _GUARD.search(_FLAT)
    assert original is not None and regrant is not None
    assert regrant.group("grant") == original.group("grant")


def test_regrant_is_only_the_guarded_block() -> None:
    """파일 전체가 가드 블록 하나다 — 뷰·함수 정의, 회수, 기본 권한 설정이 없다."""
    assert _GUARD.fullmatch(_FLAT) is not None
    assert re.search(r"\b(CREATE|DROP|REVOKE|ALTER)\b", _FLAT) is None


def test_regrant_gives_the_chatbot_role_only_usage_and_the_three_views() -> None:
    """부여 4개뿐이고 전부 `chatbot_api`에 간다 — 원천 테이블·다른 계약 뷰·함수 실행 부여 0."""
    grants = re.findall(r"GRANT\s+(.+?)\s+TO\s+(\w+)\s*;", _FLAT)
    assert sorted(grants) == sorted(
        [
            ("USAGE ON SCHEMA contract", "chatbot_api"),
            ("SELECT ON contract.v_recall_chunk", "chatbot_api"),
            ("SELECT ON contract.v_recall_glossary", "chatbot_api"),
            ("SELECT ON contract.v_recall_anime", "chatbot_api"),
        ]
    )


def test_regrant_skips_with_its_own_notice_when_the_role_is_missing() -> None:
    """계정이 없으면 부여만 건너뛰고 0185 이름으로 NOTICE를 낸다(스킵을 조용히 두지 않는다)."""
    guard = _GUARD.search(_FLAT)
    assert guard is not None
    assert "RAISE NOTICE '0185: role chatbot_api" in guard.group("skip")
    assert re.search(r"GRANT\s+\S+\s+ON\s", guard.group("skip")) is None
