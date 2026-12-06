"""케이스 표 생성 — 마커를 읽어 SPEC 케이스 ↔ 시험 표를 만든다.

- `@pytest.mark.case(n)` → `tests/CASE_MAP.md`(SPEC-FDH-112-api §4)
- `@pytest.mark.engine_case(n)` → `tests/ENGINE_CASE_MAP.md`(SPEC-FDH-112-engine §4.3)

케이스 id는 정수(`case(92)`)나 번호 사이에 끼운 문자열(`case("92b")`)이다. 문자열 id는 표의
`extra`(api는 `EXTRA_CASES`)에 등록해야 표에 오른다 — 등록 안 된 id(오타)는 `--check`가 실패시킨다.

uv run python -m tests.support.case_map          # 두 표 다시 만들기
uv run python -m tests.support.case_map --check  # 빠진 케이스·모르는 id·낡은 표면 실패(비0)
"""

from __future__ import annotations

import ast
import sys
from collections import defaultdict
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LAST_CASE = 108  # SPEC-FDH-112-api §4 표의 마지막 번호
EXTRA_CASES: tuple[str, ...] = ("92b",)  # 번호 사이에 끼운 케이스(SPEC §4 표 순서대로)


def case_ids(last: int = LAST_CASE, extra: tuple[str, ...] = EXTRA_CASES) -> list[str]:
    """SPEC 표 순서의 케이스 id — `92` 다음에 `92b`가 온다."""
    ids: list[str] = []
    for number in range(1, last + 1):
        ids.append(str(number))
        ids.extend(e for e in extra if e.rstrip("abcdefghijklmnopqrstuvwxyz") == str(number))
    return ids


@dataclass(frozen=True)
class CaseTable:
    marker: str
    title: str
    last: int
    file: str
    extra: tuple[str, ...] = ()

    def ids(self) -> list[str]:
        return case_ids(self.last, self.extra)


API_TABLE = CaseTable("case", "SPEC-FDH-112-api §4", LAST_CASE, "CASE_MAP.md", EXTRA_CASES)
ENGINE_TABLE = CaseTable("engine_case", "SPEC-FDH-112-engine §4.3", 35, "ENGINE_CASE_MAP.md")
TABLES = (API_TABLE, ENGINE_TABLE)


def collect(marker: str = "case") -> dict[str, list[str]]:
    cases: dict[str, list[str]] = defaultdict(list)
    for path in sorted((ROOT / "tests").glob("test_*.py")):
        for node in ast.parse(path.read_text(encoding="utf-8")).body:
            if not isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
                continue
            for decorator in node.decorator_list:
                if isinstance(decorator, ast.Call) and getattr(decorator.func, "attr", None) == marker:
                    for arg in decorator.args:
                        value = arg.value if isinstance(arg, ast.Constant) else None
                        if isinstance(value, (int, str)) and not isinstance(value, bool):
                            cases[str(value)].append(f"`{path.name}::{node.name}`")
    return cases


def render(cases: dict[str, list[str]], table: CaseTable = API_TABLE) -> str:
    lines = [
        f"# {table.title} 케이스 ↔ 시험",
        "",
        f"`@pytest.mark.{table.marker}(n)`에서 뽑은 표다. 손으로 고치지 않는다:",
        "`uv run python -m tests.support.case_map`.",
        "",
        "| # | 시험 |",
        "|---|---|",
    ]
    for case_id in table.ids():
        tests = sorted(set(cases.get(case_id, [])))
        lines.append(f"| {case_id} | {'<br>'.join(tests) if tests else '**미구현**'} |")
    return "\n".join(lines) + "\n"


def main(argv: list[str]) -> int:
    status = 0
    for table in TABLES:
        cases = collect(table.marker)
        text = render(cases, table)
        target = ROOT / "tests" / table.file
        known = table.ids()
        missing = [c for c in known if c not in cases]
        unknown = sorted(set(cases) - set(known))
        if "--check" in argv:
            stale = not target.exists() or target.read_text(encoding="utf-8") != text
            if missing or unknown or stale:
                print(f"{table.file}: 빠진 케이스 {missing}, 모르는 id {unknown}, 표 낡음 {stale}")
                status = 1
            continue
        target.write_text(text, encoding="utf-8")
        covered = len(known) - len(missing)
        print(f"{table.file}: 케이스 {covered}/{len(known)}, 빠짐 {missing}, 모르는 id {unknown}")
    return status


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
