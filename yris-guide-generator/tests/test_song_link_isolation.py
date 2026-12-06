"""(PRD) — 링크 트랙의 AI 격리·최소 저장(준수 설계의 코드 경계 검증).

두 가지를 정적으로 못 박는다:
  ① **AI 격리** — 링크 어댑터·매칭 모듈에서 `llm/`으로 가는 경로가 0이다. 정적 import(AST)와
     **전이 import**(별도 인터프리터에서 `sys.modules` 확인) 둘 다 본다: 검색 응답이 프롬프트·임베딩
     경로로 흐르는 것은 약관 위반이라 "지금은 안 부른다"로는 부족하고 경계 자체가 없어야 한다.
  ② **최소 저장** — 영속 레코드(`SongLink`)의 필드가 `song_link` DDL 컬럼을 벗어나지 않고, 검색 응답
     사본(제목·채널·썸네일·ISRC·앨범 등)이 레코드에 들어오지 않는다.
"""

from __future__ import annotations

import ast
import re
import subprocess
import sys
from dataclasses import fields
from pathlib import Path

import pytest
from pipeline.process.song_link import SongLink

_ROOT = Path(__file__).resolve().parents[1]

# 링크 트랙 모듈 전량(어댑터 2종 + 그 HTTP 전송 + 매칭·레코드·설정·저장).
_LINK_MODULES = (
    "adapters/youtube.py",
    "adapters/spotify.py",
    "adapters/http_links.py",
    "pipeline/process/song_link.py",
    "pipeline/process/song_matching.py",
    "pipeline/process/song_config.py",
    "pipeline/process/song_store.py",
)

_DDL = (_ROOT / "migrations" / "0027_process_song_link.sql").read_text(encoding="utf-8")
# 0030이 얹은 확장 컬럼(`verify_due_at`)까지 포함해야 레코드 ↔ DDL 대조가 성립한다.
_DDL_EXT = (
    _ROOT / "migrations" / "0030_process_song_link_verify_due.sql"
).read_text(encoding="utf-8")

# 검색 응답 사본으로 새어 들어오면 안 되는 필드 이름(0027 DDL 테스트와 같은 축).
_RESPONSE_COPY_FIELDS = (
    "snippet",
    "thumbnail",
    "raw_response",
    "channel_title",
    "duration",
    "isrc",
    "album",
    "description",
)

# DDL이 갖고 코드 레코드는 갖지 않는 컬럼 — DB DEFAULT 감사 컬럼 2종뿐이어야 한다.
_DB_MANAGED_COLUMNS = {"created_at", "updated_at"}


def _llm_imports(source: str) -> list[str]:
    tree = ast.parse(source)
    hits: list[str] = []
    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            hits += [a.name for a in node.names if a.name == "llm" or a.name.startswith("llm.")]
        elif (
            isinstance(node, ast.ImportFrom)
            and node.module
            and (node.module == "llm" or node.module.startswith("llm."))
        ):
            hits.append(node.module)
    return hits


@pytest.mark.parametrize("module", _LINK_MODULES, ids=[m.split("/")[-1] for m in _LINK_MODULES])
def test_link_modules_have_zero_static_llm_dependency(module: str) -> None:
    """링크 어댑터·매칭 모듈은 `llm/`을 import하지 않는다(코드 경계)."""
    hits = _llm_imports((_ROOT / module).read_text(encoding="utf-8"))
    assert hits == [], f"{module} → llm/ 정적 의존 검출(AI 격리 위반): {hits}"


def test_importing_the_link_track_never_pulls_in_the_llm_package() -> None:
    """전이 import까지 0 — 어댑터·매칭이 끌어오는 어떤 모듈도 `llm/`에 닿지 않는다.

    같은 프로세스에서는 다른 테스트가 이미 llm을 로드해 회귀를 못 잡으므로 깨끗한 인터프리터로 본다
    (`test_dependencies.py`의 import 순서 종속 검사와 같은 방식).
    """
    code = (
        "import sys;"
        "import pipeline.process.song_matching;"
        "leaked=[m for m in sys.modules if m=='llm' or m.startswith('llm.')];"
        "print(leaked);"
        "sys.exit(1 if leaked else 0)"
    )
    result = subprocess.run(
        [sys.executable, "-c", code], cwd=str(_ROOT), capture_output=True, text=True, check=False
    )
    assert result.returncode == 0, f"링크 트랙 import가 llm/을 끌어온다: {result.stdout.strip()}"


def test_persisted_record_fields_stay_inside_the_ddl_columns() -> None:
    """영속 레코드가 DDL 컬럼을 벗어나지 않는다 — 응답 사본 필드가 붙으면 저장 규정 위반이다."""
    column_pattern = r"^\s{4}([a-z_]+)\s+(?:UUID|BIGINT|TEXT|NUMERIC|BOOLEAN|TIMESTAMPTZ)"
    added_pattern = r"ADD COLUMN IF NOT EXISTS ([a-z_]+)\s"
    columns = set(re.findall(column_pattern, _DDL, re.M)) | set(
        re.findall(added_pattern, _DDL_EXT)
    )
    record_fields = {f.name for f in fields(SongLink)}
    assert record_fields <= columns, f"DDL에 없는 영속 필드: {sorted(record_fields - columns)}"
    assert columns - record_fields == _DB_MANAGED_COLUMNS


def test_persisted_record_carries_no_search_response_copy() -> None:
    """최소 식별자 외 비영속 — 점수 입력 신호는 배치 종료와 함께 사라진다."""
    record_fields = {f.name for f in fields(SongLink)}
    leaked = [name for name in _RESPONSE_COPY_FIELDS if any(name in field for field in record_fields)]
    assert leaked == [], f"검색 응답 사본 필드가 레코드에 있다: {leaked}"
