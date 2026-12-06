"""DAG 정의 — 노드 순서·선행 관계·종료 조건 성격(표의 코드화).

러너는 이 표의 선행 관계를 준수하고(② 추출은 ① 수집과 ②″ 자막 줄거리 뒤, ②′ derive와 ②″는 매핑
검증 뒤 병렬 가능, ③ 정합은 ②·②′ 완료 후), 병렬 가능 구간은 단위 수준으로 병렬 실행한다. 종료 조건
성격(차단형/격리-진행형)은 노드 소유 SPEC이 판정 함수로 구현하나, DAG 위상의 성격 표기는 여기에 둔다.

⚠️ 성격의 최종 권위는 노드 `verdict(job).character`다 — 이 표의 성격은 위상 문서화·기대치이며
러너는 실제 집행 시 `verdict`의 반환 성격을 따른다(격리-진행형이 격리율>임계로 차단 전환되는
경우 포함, "차단형으로 전환").
"""

from __future__ import annotations

from dataclasses import dataclass

from orchestration.nodes import TerminationCharacter

# 노드 id — v_job_status.stage_states 키·current_stage 값과 동일 어휘(생산측 의무).
# `boundary_n`류 명명 규약과 무관한 파이프라인 단계 식별자다.
COLLECT = "collect"
MAPPING_VALIDATE = "mapping_validate"  # ②′ 진입 전 매핑 검증(무LLM·생성 구간 회차 한정, 차단형)
SUBTITLE_DERIVE = "subtitle_derive"  # ②′
SUBTITLE_SYNOPSIS = "subtitle_synopsis"  # ②″ 자막 원천 회차의 영어 줄거리(자막 사용 작품만 — 추출의 입력)
EXTRACT = "extract"  # ②
RECONCILE = "reconcile"  # ③
SCORE = "score"  # ③′
ENRICH = "enrich"  # ③″
PROCESS = "process"  # ④
MATERIALIZE = "materialize"  # ⑤ 원어(EN) 뷰 확정 — 내용 판단(조립·압축·수리) 전부
TRANSLATE = "translate"  # ⑤′ 번역 뷰 물질화 — 원어 확정본(원천 스냅샷)의 번역 + 언어별 부착

DONE = "done"  # current_stage 종단(translate 후 직행 — 게시 승격은 잡 종료 후 워커 소관)


@dataclass(frozen=True)
class DagNode:
    node_id: str
    predecessors: tuple[str, ...]
    character: TerminationCharacter  # 위상 성격(기대치 — 실제 집행은 verdict.character)


# DAG 표. 위상 순서·선행·성격.
#   ① collect(차단) → mapping_validate(차단) → { subtitle_derive(격리) ∥ subtitle_synopsis(격리) }
#   → extract(격리, 선행 collect·subtitle_synopsis)
#   → reconcile(차단, 선행 subtitle_derive·extract) → score(격리) → enrich(격리)
#   → process(격리) → materialize(격리) → translate(격리)
#
# subtitle_synopsis가 extract **앞에** 서는 이유: 자막 원천 회차의 추출 입력이 그 노드가 만든 줄거리다. 추출
# 단위는 (회차×블록)이라 그 안에서 만들면 한 회차의 여러 단위가 같은 줄거리를 동시에 만들려 들고, 자막 파생
# 단위는 회차별 독립이라 「N화 줄거리는 1..N화 이름표가 필요하다」를 순서로 걸 수 없다. 러너는 노드를 위상
# 순서대로 하나씩 돌므로 새 노드가 더하는 시간은 그 노드 자신의 실행뿐이고, 자막 원천 회차가 없는 작품(자막
# 사용이 꺼진 작품 전부)은 단위 0개로 바로 끝난다. 자막 사용 작품만 매핑 검증(자막 파일 확정)을 거친 뒤 돈다.
#
# translate가 materialize **뒤에** 서는 이유(EN-first): 번역 뷰의 유일한 입력이 원어 판의 소스
# 스냅샷이다. 노드 경계가 곧 실행 순서 계약이라, 같은 잡 안에서 번역이 항상 **이 잡이 확정한** 원어
# 판을 읽는다(언어 단위를 한 노드에 섞으면 병렬 디스패치가 순서를 보장하지 않아 번역이 옛 원어를
# 읽는 경합이 남는다). 압축 카드 생산은 원어 조립 안의 조건부 단계다 — 생산 주체가 원어 하나뿐이라
# 별도 노드 시절의 「두 언어가 같은 행을 동시에 만들어 덮는 경합」이 위상에서 소멸했다.
DAG: dict[str, DagNode] = {
    COLLECT: DagNode(COLLECT, (), TerminationCharacter.BLOCKING),
    MAPPING_VALIDATE: DagNode(MAPPING_VALIDATE, (COLLECT,), TerminationCharacter.BLOCKING),
    SUBTITLE_DERIVE: DagNode(
        SUBTITLE_DERIVE, (MAPPING_VALIDATE,), TerminationCharacter.ISOLATE_PROCEED
    ),
    SUBTITLE_SYNOPSIS: DagNode(
        SUBTITLE_SYNOPSIS, (MAPPING_VALIDATE,), TerminationCharacter.ISOLATE_PROCEED
    ),
    EXTRACT: DagNode(EXTRACT, (COLLECT, SUBTITLE_SYNOPSIS), TerminationCharacter.ISOLATE_PROCEED),
    RECONCILE: DagNode(RECONCILE, (SUBTITLE_DERIVE, EXTRACT), TerminationCharacter.BLOCKING),
    SCORE: DagNode(SCORE, (RECONCILE,), TerminationCharacter.ISOLATE_PROCEED),
    ENRICH: DagNode(ENRICH, (SCORE,), TerminationCharacter.ISOLATE_PROCEED),
    PROCESS: DagNode(PROCESS, (ENRICH,), TerminationCharacter.ISOLATE_PROCEED),
    MATERIALIZE: DagNode(MATERIALIZE, (PROCESS,), TerminationCharacter.ISOLATE_PROCEED),
    TRANSLATE: DagNode(TRANSLATE, (MATERIALIZE,), TerminationCharacter.ISOLATE_PROCEED),
}


# 잡 유형별로 실제로 도는 단계. 표에 없는 유형은 전 단계를 돈다.
#   fact_apply — 소화한 원천 사실의 새 묶음을 채점하고(score) 임베딩한 뒤(process) 다시 만들어질 뷰를
#   기록한다(materialize — 뷰는 쓰지 않는다). 나머지 단계는 실행 없이 완료 행만 남긴다: 행이 없으면 잡 상태
#   뷰가 그 단계를 미완으로 읽어 도는 잡의 현재 단계를 collect로 가리킨다.
_STAGES_BY_JOB_TYPE: dict[str, frozenset[str]] = {
    "fact_apply": frozenset({SCORE, PROCESS, MATERIALIZE}),
}


def stages_for(job_type: object) -> frozenset[str] | None:
    """그 잡 유형(`JobType` 또는 그 값)이 실행하는 단계 집합. None = 전 단계."""
    # 열거 멤버의 해시는 값이 아니라 이름 기준이라 값으로 바꿔 찾는다.
    value = getattr(job_type, "value", job_type)
    return _STAGES_BY_JOB_TYPE.get(value) if isinstance(value, str) else None


def topological_order() -> list[str]:
    """선행 관계를 만족하는 결정적 위상 정렬. 병렬 가능 노드는 삽입 순서로 안정 정렬한다."""
    order: list[str] = []
    visited: set[str] = set()

    def visit(node_id: str) -> None:
        if node_id in visited:
            return
        for pred in DAG[node_id].predecessors:
            visit(pred)
        visited.add(node_id)
        order.append(node_id)

    for node_id in DAG:
        visit(node_id)
    return order


def stage_sequence() -> list[str]:
    """current_stage 진행 순서(collect..materialize). `done`은 포함하지 않는다."""
    return topological_order()


def ready_nodes(completed: set[str]) -> list[str]:
    """선행이 모두 완료된, 아직 미완료인 노드들(병렬 디스패치 후보). 결정적 순서."""
    return [
        node_id
        for node_id, node in DAG.items()
        if node_id not in completed and all(pred in completed for pred in node.predecessors)
    ]
