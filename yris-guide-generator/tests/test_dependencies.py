"""케이스 23 — 엣지 무LLM: `orchestration/` → `llm/` 정적 의존 0(결정적 게이트가 권위) + 패키지 import 건전성.

DAG 엣지·종료 조건 판정은 결정론 코드만이며 러너 코드 경로에 `llm/` 정적 의존이 0이어야 한다.
AST로 orchestration 패키지 전 모듈의 import를 훑어 `llm` 의존을 검출한다.

두 번째 축은 **import 순서 종속 방지**다 — 컴포지션 루트가 여러 패키지를 한 모듈에서 끌어오므로,
어느 하나가 먼저 로드됐다는 이유로 다른 하나가 죽으면 조립 자체가 성립하지 않는다.
"""

from __future__ import annotations

import ast
import subprocess
import sys
from pathlib import Path

import orchestration

_PKG_DIR = Path(orchestration.__file__).parent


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


def test_orchestration_package_has_zero_static_llm_dependency() -> None:
    offenders: dict[str, list[str]] = {}
    for path in sorted(_PKG_DIR.glob("*.py")):
        imports = _llm_imports(path.read_text(encoding="utf-8"))
        if imports:
            offenders[path.name] = imports
    assert offenders == {}, f"orchestration/ → llm/ 정적 의존 검출(P6 위반): {offenders}"


def test_llm_prompt_store_imports_without_harness_preloaded() -> None:
    """`llm.prompts_harness` 단독 import가 순환으로 죽지 않는다(import 순서 종속 회귀 방어).

    `llm.prompts_harness` → `harness.rubric` → `harness/__init__` → `harness.scoring`이 다시
    `llm.prompts_harness`(부분 초기화)를 런타임 import하면 **먼저 harness를 import한 프로세스에서만**
    성공한다 — 컴포지션 루트처럼 llm 쪽을 먼저 끌어오는 모듈에서 죽는다. 별도 인터프리터에서
    깨끗한 sys.modules로 확인한다(같은 프로세스는 이미 로드돼 있어 회귀를 못 잡는다).
    """
    result = subprocess.run(
        [sys.executable, "-c", "import llm.prompts_harness"],
        cwd=str(Path(orchestration.__file__).parent.parent),
        capture_output=True,
        text=True,
        check=False,
    )
    assert result.returncode == 0, result.stderr
