"""0192 — `v_job_status` 단계 어휘에 자막 줄거리 단계를 편입한다(DDL 정적 단정, DSN 불요).

단계 집계 뷰가 DAG 노드를 모르면 그 노드의 step 행이 어느 단계에도 집히지 않아 어드민 화면에서 단계가 통째로
안 보인다. 순번이 DAG 위상 순서와 갈리면 current_stage(순번이 가장 낮은 미완 단계)가 진행 중 단계를 잘못
가리킨다. 그래서 뷰의 단계 목록·순번이 코드의 위상 순서·계약 어휘와 같아야 한다.
"""

from __future__ import annotations

import pathlib
import re

from contracts import enums
from orchestration.dag import stage_sequence

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[1] / "migrations"
_DDL = (_MIGRATIONS / "0192_orchestration_job_status_synopsis_stage.sql").read_text(encoding="utf-8")
_PREVIOUS = (_MIGRATIONS / "0145_orchestration_job_status_translate_stage.sql").read_text(encoding="utf-8")
_VALUES = re.compile(r"WITH stages\(node, ord\) AS \(\s*VALUES (.*?)\n\),", re.DOTALL)


def _stages(ddl: str) -> list[tuple[str, int]]:
    block = _VALUES.search(ddl)
    assert block is not None
    return [(node, int(ord_)) for node, ord_ in re.findall(r"\('([a-z_]+)', (\d+)\)", block.group(1))]


def _view_body(ddl: str) -> str:
    body = ddl[ddl.index("CREATE OR REPLACE VIEW contract.v_job_status") :]
    body = _VALUES.sub("WITH stages(node, ord) AS (VALUES …),", body)
    return "\n".join(line for line in body.splitlines() if not line.strip().startswith("--"))


def test_the_stage_list_follows_the_dag_order_and_the_contract_vocabulary() -> None:
    stages = _stages(_DDL)

    assert [node for node, _ in stages] == stage_sequence() == list(enums.STAGES)
    assert [ord_ for _, ord_ in stages] == list(range(1, len(stages) + 1))
    assert ("subtitle_synopsis", 4) in stages


def test_only_the_stage_list_changes_from_the_previous_definition() -> None:
    """컬럼 목록·집계 식은 0145 그대로다 — CREATE OR REPLACE는 컬럼 이름·순서 변경을 거부한다."""
    assert _view_body(_DDL) == _view_body(_PREVIOUS)
    assert re.sub(r"\s+", " ", _DDL).count("CREATE OR REPLACE VIEW") == 1


def test_no_later_migration_redefines_the_job_status_view() -> None:
    later = sorted(
        path.name
        for path in _MIGRATIONS.glob("*.sql")
        if path.name[:4] > "0192" and "VIEW contract.v_job_status" in path.read_text(encoding="utf-8")
    )
    assert later == []
